package com.qalsmartkeyboard.ime

import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.NumeralStyle
import com.qalsmartkeyboard.ime.KeyboardShapes.Companion.shape
import com.qalsmartkeyboard.ime.KeyboardShapes.Companion.withShape
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bridges the settings store (A1.5) to the controller: the enabled languages and every other
 * preference are read from [settings], a cached snapshot (never a disk read on the key path).
 */
class SettingsPreferences(
    private val settings: () -> KeyboardSettings,
    /** Saves a change of the settings made from the keyboard (ADR 0043: the Layout panel's choice). */
    private val saveSettings: (transform: (KeyboardSettings) -> KeyboardSettings) -> Unit = {},
) : EnabledLanguages, ModePreferences {

    override fun enabled(): List<String> = settings().enabledLanguages

    override fun showCandidates(language: String): Boolean =
        settings().language(language)?.showTransliterationCandidates ?: true

    override val nextWordPredictions: Boolean get() = settings().nextWordPredictions

    override fun autocorrect(language: String): Boolean = when (language) {
        "en" -> settings().autocorrectEnglish
        "om" -> settings().autocorrectOromo
        else -> false
    }

    override val learnWords: Boolean get() = settings().learnWords

    /** ADR 0043 / 0044: the effective style is ETHIOPIC only when the user picked it (Western first by default). */
    override val ethiopicNumerals: Boolean get() = settings().effectiveNumeralStyle == NumeralStyle.ETHIOPIC
    /**
     * Layout choices saved from the keyboard but not yet back from the store (value, and the stored value when it was
     * made): the keys use them at once, the store answers a moment later. Dropped as soon as the stored value changes
     * (our write landed, or the app changed it meanwhile). Main thread only, like every other read here.
     */
    private val pendingLatin = HashMap<String, Pair<String, String?>>()
    private val pendingFidel = HashMap<String, Pair<String, String?>>()

    private fun read(pending: HashMap<String, Pair<String, String?>>, stored: Map<String, String>, language: String): String? {
        val (value, base) = pending[language] ?: return stored[language]
        if (stored[language] != base) {
            pending.remove(language)
            return stored[language]
        }
        return value
    }

    override fun latinLayout(language: String): LatinLayout =
        LatinLayout.fromName(read(pendingLatin, settings().latinLayouts, language)) ?: LatinLayout.DEFAULT

    override fun setLatinLayout(language: String, layout: LatinLayout) {
        if (latinLayout(language) == layout) return
        pendingLatin[language] = layout.name to settings().latinLayouts[language]
        saveSettings { it.copy(latinLayouts = it.latinLayouts + (language to layout.name)) }
    }

    override fun fidelVariant(language: String): FidelVariant =
        FidelVariant.fromName(read(pendingFidel, settings().fidelLayouts, language)) ?: FidelVariant.DEFAULT

    override fun setFidelVariant(language: String, variant: FidelVariant) {
        if (fidelVariant(language) == variant) return
        pendingFidel[language] = variant.name to settings().fidelLayouts[language]
        saveSettings { it.copy(fidelLayouts = it.fidelLayouts + (language to variant.name)) }
    }

    /**
     * The number row and key height saved from the Layout & size panel (U2.8), like the layout choices above: the keys use the
     * new value at once, the store answers a moment later; dropped as soon as the stored value changes. Main thread only.
     */
    private var pendingNumberRow: Pair<Boolean, Boolean>? = null
    private var pendingKeyHeight: Pair<Int, Int>? = null

    override val numberRow: Boolean
        get() {
            val (value, base) = pendingNumberRow ?: return settings().numberRow
            if (settings().numberRow != base) {
                pendingNumberRow = null
                return settings().numberRow
            }
            return value
        }

    override fun setNumberRow(on: Boolean) {
        if (numberRow == on) return
        pendingNumberRow = on to settings().numberRow
        saveSettings { it.copy(numberRow = on) }
    }

    override val hapticsEnabled: Boolean get() = settings().hapticsEnabled
    override val keyPreviewEnabled: Boolean get() = settings().keyPreviewEnabled

    private val keyHeightPercent: Int
        get() {
            val (value, base) = pendingKeyHeight ?: return settings().keyHeightPercent
            if (settings().keyHeightPercent != base) {
                pendingKeyHeight = null
                return settings().keyHeightPercent
            }
            return value
        }

    override val keyHeightScale: Float get() = keyHeightPercent / 100f

    override fun setKeyHeightPercent(percent: Int) {
        val v = percent.coerceIn(KeyboardSettings.KEY_HEIGHT_MIN, KeyboardSettings.KEY_HEIGHT_MAX)
        if (keyHeightPercent == v) return
        pendingKeyHeight = v to settings().keyHeightPercent
        saveSettings { it.copy(keyHeightPercent = v) }
    }

    /**
     * U2.9: the keyboard shape per orientation, saved from the Layout panel and the one-handed rail like the values above: the
     * keyboard uses the new shape at once, the store answers a moment later. U5.5: several quick changes are all in flight
     * at once, and the store may run them in any order (they are launched on a thread pool). So each write saves the newest
     * shape at the moment it runs, not the one of its own tap: whichever runs last leaves the newest on disk. The newest stays
     * in force until every write has run and the store shows it; a store still showing an older write, or the value before
     * them, never shows over it (also when a tap goes back to that value: Floating, One-handed, Floating). Dropped early only
     * when the stored value becomes something none of them wrote (the app changed it meanwhile).
     */
    private class PendingShapes(val base: KeyboardShape) {
        /** Every shape chosen while pending (main thread only). */
        val writes = ArrayList<KeyboardShape>()

        /** The newest choice; read by the writes when they run, on the store's thread. */
        @Volatile var newest: KeyboardShape = base

        /** Writes launched but not yet run. */
        val unsaved = AtomicInteger()
    }

    private val pendingShape = HashMap<Boolean, PendingShapes>()

    override fun keyboardShape(landscape: Boolean): KeyboardShape {
        val stored = settings().shape(landscape)
        val pending = pendingShape[landscape] ?: return stored
        val saved = pending.unsaved.get() <= 0 && stored == pending.newest
        if (saved || (stored != pending.base && stored !in pending.writes)) {
            pendingShape.remove(landscape)
            return stored
        }
        return pending.newest
    }

    override fun setKeyboardShape(landscape: Boolean, shape: KeyboardShape) {
        if (keyboardShape(landscape) == shape) return
        val pending = pendingShape.getOrPut(landscape) { PendingShapes(settings().shape(landscape)) }
        pending.writes += shape
        pending.newest = shape
        pending.unsaved.incrementAndGet()
        saveSettings {
            pending.unsaved.decrementAndGet()
            it.withShape(landscape, pending.newest)
        }
    }
}
