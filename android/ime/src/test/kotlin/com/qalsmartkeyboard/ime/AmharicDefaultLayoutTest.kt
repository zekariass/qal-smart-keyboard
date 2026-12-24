package com.qalsmartkeyboard.ime

import com.qalsmartkeyboard.data.KeyboardSettings
import com.qalsmartkeyboard.data.TypingLanguageSetting
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Amharic opens in Phonetic the first time it is typed (fresh install, before and after the core loads, enabled later,
 * first switch to it) and every time after (owner, 2026-12-24); the other languages keep their defaults. Real core and
 * bundled packs.
 */
class AmharicDefaultLayoutTest {
    private val am = TypingMode("am", LayoutKind.PHONETIC)

    /** A settings store the app can change under the running keyboard. */
    private class Store(var s: KeyboardSettings) {
        val prefs = SettingsPreferences({ s })

        /** The app changed the settings (another process): the snapshot reloads and tells the controller. */
        fun app(c: KeyboardController, change: (KeyboardSettings) -> KeyboardSettings) {
            s = change(s)
            c.onPreferencesChanged()
        }
    }

    private fun session(store: Store) = CoreTestEnv.Session(languages = store.prefs, prefs = store.prefs)

    private fun order(vararg codes: String, disabled: Set<String> = emptySet()) =
        KeyboardSettings(languages = codes.map { TypingLanguageSetting(it, enabled = it !in disabled) }).sanitized()

    @Test fun freshInstallOpensAmharicPhoneticAndTransliterates() {
        val store = Store(KeyboardSettings.DEFAULT)
        val s = session(store)
        s.c.onPreferencesChanged() // the first settings load
        assertEquals(am, s.c.effectiveMode)
        s.type("selam ")
        assertEquals("ሰላም ", s.ed.text.toString())
    }

    @Test fun freshInstallWhileTheCoreLoadsStillOpensPhonetic() {
        // The service builds the controller before the core and the settings are loaded (ABC passthrough meanwhile).
        val store = Store(KeyboardSettings.DEFAULT)
        val ed = FakeEditor()
        val adapter = InputConnectionAdapter { ed }
        val c = KeyboardController(adapter, store.prefs, store.prefs) {}
        adapter.startSession(false, 0, 0)
        c.startField(InputProfile.DEFAULT)
        assertEquals(TypingMode.abc("am"), c.effectiveMode) // typing works, as ABC, until the core is there
        c.onPreferencesChanged()
        c.composer = CoreComposer(CoreTestEnv.engine)
        assertEquals(am, c.effectiveMode)
    }

    @Test fun enablingAmharicLaterOpensPhoneticOnTheFirstSwitch() {
        val store = Store(order("en", "om", "ti", "am", disabled = setOf("am")))
        val s = session(store)
        s.c.onPreferencesChanged()
        assertEquals(TypingMode("en", LayoutKind.ENGLISH), s.c.effectiveMode)
        store.app(s.c) { st -> st.copy(languages = st.languages.map { if (it.languageCode == "am") it.copy(enabled = true) else it }) }
        assertEquals("en", s.c.language) // enabling does not move the keyboard
        s.pick(s.key(KeyKind.SPACE).popup.first { it.language == "am" })
        assertEquals(am, s.c.effectiveMode)
        s.type("selam ")
        assertEquals("ሰላም ", s.ed.text.toString())
        // By the globe too: om -> ti -> am from a keyboard that never typed Amharic.
        val g = session(Store(order("en", "am", disabled = emptySet())))
        g.c.onPreferencesChanged()
        g.tap(g.key(KeyKind.GLOBE))
        assertEquals(am, g.c.effectiveMode)
    }

    @Test fun amharicMadePrimaryLaterOpensPhonetic() {
        val store = Store(order("am", "en", "om", "ti"))
        val s = session(store)
        s.c.onPreferencesChanged()
        assertEquals(am, s.c.effectiveMode)
    }

    @Test fun aFidelPickIsNotOverriddenByAnUnrelatedChangeAndIsGoneAfterARestart() {
        val store = Store(KeyboardSettings.DEFAULT)
        val s = session(store)
        s.c.onPreferencesChanged()
        s.c.selectWritingMode(LayoutKind.FIDEL)
        store.app(s.c) { it.copy(hapticsEnabled = false) }
        assertEquals(TypingMode("am", LayoutKind.FIDEL), s.c.effectiveMode)
        assertEquals(am, session(store).also { it.c.onPreferencesChanged() }.c.effectiveMode)
    }

    @Test fun otherLanguagesKeepTheirDefaults() {
        val store = Store(order("ti", "om", "en", "ar", "am"))
        val s = session(store)
        s.c.onPreferencesChanged()
        assertEquals(TypingMode("ti", LayoutKind.PHONETIC), s.c.effectiveMode)
        s.mode(TypingMode("om", LayoutKind.QUBEE))
        s.mode(TypingMode("en", LayoutKind.ENGLISH))
        s.mode(TypingMode("ar", LayoutKind.ARABIC))
        s.mode(am)
    }
}
