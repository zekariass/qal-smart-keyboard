package com.qalsmartkeyboard.ime

import android.graphics.Rect
import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.ime.toolbar.KeyboardMode
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * U2.9: the physical side a one-handed keyboard docks to. Physical, not "start" or "end": an Arabic (RTL) layout docks where
 * the person put it, the side never flips with the layout direction.
 */
enum class OneHandedSide {
    LEFT,
    RIGHT,
    ;

    val other: OneHandedSide get() = if (this == LEFT) RIGHT else LEFT

    companion object {
        /** Right: most people are right-handed (the default recorded for U2.9). */
        val DEFAULT = RIGHT

        fun fromName(name: String?): OneHandedSide = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/**
 * The keyboard's shape in one orientation (U2.9): the [mode], the side one-handed docks to and (U2.10) where the floating
 * keyboard sits. The side and the place are kept while the mode is something else, so One-handed comes back on the side last
 * used and Floating where it was left.
 */
data class KeyboardShape(
    val mode: KeyboardMode = KeyboardMode.FULL,
    val side: OneHandedSide = OneHandedSide.DEFAULT,
    val floating: FloatingPosition = FloatingPosition.DEFAULT,
) {
    /** Whether the keys are narrowed and docked with the rail beside them. */
    val oneHanded: Boolean get() = mode == KeyboardMode.ONE_HANDED

    /** U2.10: whether the whole keyboard is a card that floats over the app. */
    val isFloating: Boolean get() = mode == KeyboardMode.FLOATING

    companion object {
        val DEFAULT = KeyboardShape()

        /** Reads a stored shape (`KeyboardSettings` names); unknown names are full width, docked right, floating centred low. */
        fun of(mode: String?, side: String?, floatingX: Float = FloatingPosition.DEFAULT.x, floatingY: Float = FloatingPosition.DEFAULT.y): KeyboardShape =
            KeyboardShape(
                KeyboardMode.entries.firstOrNull { it.name == mode } ?: KeyboardMode.FULL,
                OneHandedSide.fromName(side),
                FloatingPosition.of(floatingX, floatingY),
            )
    }
}

/**
 * Where the one-handed keyboard's parts go (Figma `20:1484` "One-handed (right)", 410 dp wide): the bar stays full width above;
 * below it the key area keeps its height, the keys take 346/410 of the width (about 84 %, rounded to the nearest pixel) on the
 * docked side, and the rest is the rail on the other side, at least [MIN_RAIL_DP] wide. The rail holds two round [BUTTON_DP]
 * buttons centred across it: switch side over Full width, [BUTTON_GAP_DP] apart, the pair centred in the key area's height
 * (at the frame's 230 dp: tops at 63 and 123, left at 10 in the 64 dp rail, as drawn).
 *
 * Full width is the same rectangle for the keys and an empty rail. Pure arithmetic on pixels: the tests run it at 360, 411 and
 * 600 dp.
 */
object OneHandedGeometry {
    /** The frame's key area width over the keyboard width. */
    const val KEYS_RATIO = 346f / 410f
    const val BUTTON_DP = 44f
    const val BUTTON_GAP_DP = 16f

    /** The rail never gets narrower than a button and a margin on each side (narrow phones). */
    const val MIN_RAIL_DP = BUTTON_DP + 8f

    class Layout(
        /** The keys, in the key area's coordinates. */
        val keys: Rect,
        /** The rail; empty in full width. */
        val rail: Rect,
        /** The drawn circles of the two rail buttons (empty in full width). */
        val switchButton: Rect,
        val expandButton: Rect,
    )

    /** The parts of a key area [width] x [height] px in [shape], at [density] px per dp. */
    fun layout(width: Int, height: Int, shape: KeyboardShape, density: Float): Layout {
        if (!shape.oneHanded || width <= 0) return Layout(Rect(0, 0, width, height), Rect(), Rect(), Rect())
        val minRail = (MIN_RAIL_DP * density).roundToInt()
        val keysW = minOf((width * KEYS_RATIO).roundToInt(), max(0, width - minRail))
        val railW = width - keysW
        val keys: Rect
        val rail: Rect
        if (shape.side == OneHandedSide.RIGHT) {
            keys = Rect(railW, 0, width, height)
            rail = Rect(0, 0, railW, height)
        } else {
            keys = Rect(0, 0, keysW, height)
            rail = Rect(keysW, 0, width, height)
        }
        val b = (BUTTON_DP * density).roundToInt()
        val gap = (BUTTON_GAP_DP * density).roundToInt()
        val left = rail.left + (railW - b) / 2
        val top = (height - (2 * b + gap)) / 2
        return Layout(keys, rail, Rect(left, top, left + b, top + b), Rect(left, top + b + gap, left + b, top + 2 * b + gap))
    }
}

/**
 * The keyboard shape in force and its changes (U2.9), each orientation remembered on its own through [prefs] (the settings
 * store the Layout panel and the app's Keys & layout page write). Only [BUILT] modes take effect: a stored mode that is not
 * built yet (Split) is shown as full width. Free for everyone (plan Q3): no ad, no premium check.
 */
class KeyboardShapes(private val prefs: ModePreferences, private val landscape: () -> Boolean) {
    /** The shape the keyboard shows in the current orientation. */
    val current: KeyboardShape
        get() {
            val s = prefs.keyboardShape(landscape())
            return if (s.mode in BUILT) s else s.copy(mode = KeyboardMode.FULL)
        }

    /** A mode card was chosen: [mode] in this orientation; One-handed docks to the side last used here. Unbuilt modes are refused. */
    fun choose(mode: KeyboardMode): Boolean {
        if (mode !in BUILT) return false
        val now = prefs.keyboardShape(landscape())
        if (now.mode == mode) return false
        prefs.setKeyboardShape(landscape(), now.copy(mode = mode))
        return true
    }

    /** The rail's switch button: one-handed moves to the other side. */
    fun switchSide() {
        val now = current
        if (!now.oneHanded) return
        prefs.setKeyboardShape(landscape(), now.copy(side = now.side.other))
    }

    /** The rail's expand button, or the floating handle row's Full width button: back to full width (side and place are kept). */
    fun expand() {
        choose(KeyboardMode.FULL)
    }

    /** U2.10: the floating keyboard was dragged or moved by TalkBack to [position] (saved for this orientation). */
    fun moveFloating(position: FloatingPosition) {
        val now = prefs.keyboardShape(landscape())
        if (now.floating == position) return
        prefs.setKeyboardShape(landscape(), now.copy(floating = position))
    }

    companion object {
        /** The modes that exist so far (U2.9, U2.10); Split comes with U5.5 (tablets). */
        val BUILT: Set<KeyboardMode> = setOf(KeyboardMode.FULL, KeyboardMode.ONE_HANDED, KeyboardMode.FLOATING)

        /** The stored names of [shape] for `KeyboardSettings` (portrait or landscape fields). */
        fun KeyboardSettings.withShape(landscape: Boolean, shape: KeyboardShape): KeyboardSettings =
            if (landscape) {
                copy(
                    keyboardModeLandscape = shape.mode.name, oneHandedSideLandscape = shape.side.name,
                    floatingXLandscape = shape.floating.x, floatingYLandscape = shape.floating.y,
                )
            } else {
                copy(
                    keyboardModePortrait = shape.mode.name, oneHandedSidePortrait = shape.side.name,
                    floatingXPortrait = shape.floating.x, floatingYPortrait = shape.floating.y,
                )
            }

        fun KeyboardSettings.shape(landscape: Boolean): KeyboardShape =
            if (landscape) KeyboardShape.of(keyboardModeLandscape, oneHandedSideLandscape, floatingXLandscape, floatingYLandscape)
            else KeyboardShape.of(keyboardModePortrait, oneHandedSidePortrait, floatingXPortrait, floatingYPortrait)
    }
}
