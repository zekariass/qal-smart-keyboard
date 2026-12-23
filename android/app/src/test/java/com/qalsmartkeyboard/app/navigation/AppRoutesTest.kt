package com.qalsmartkeyboard.app.navigation

import com.qalsmartkeyboard.app.link.DeepLinkAction
import com.qalsmartkeyboard.app.navigation.AppDestination.Create
import com.qalsmartkeyboard.app.navigation.AppDestination.CreativeStudio
import com.qalsmartkeyboard.app.navigation.AppDestination.EmailWriter
import com.qalsmartkeyboard.app.navigation.AppDestination.Home
import com.qalsmartkeyboard.app.navigation.AppDestination.PasswordManager
import com.qalsmartkeyboard.app.navigation.AppDestination.Plans
import com.qalsmartkeyboard.app.navigation.AppDestination.Privacy
import com.qalsmartkeyboard.app.navigation.AppDestination.Settings
import com.qalsmartkeyboard.app.navigation.AppDestination.SettingsPageRoute
import com.qalsmartkeyboard.app.navigation.AppDestination.SignIn
import com.qalsmartkeyboard.app.navigation.AppDestination.ThemePicker
import com.qalsmartkeyboard.app.navigation.AppDestination.Themes
import com.qalsmartkeyboard.app.navigation.AppDestination.WordArt
import com.qalsmartkeyboard.app.settings.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The route model (U3.1) without Android: link stacks, bar visibility, Back behaviour flags and gate priority. */
class AppRoutesTest {
    @Test fun everyKeyboardLinkHasAStackOnHome() {
        for (action in DeepLinkAction.entries) {
            val stack = AppLinkStacks.of(action)
            if (action == DeepLinkAction.NONE || action == DeepLinkAction.OPEN_STORE) {
                assertNull("$action navigates nowhere", stack)
                continue
            }
            requireNotNull(stack) { "$action has no stack" }
            assertEquals("$action starts on Home", Home, stack.first())
            // At most one tab root above Home, and it sits right above it.
            val roots = stack.drop(1).filter { it.tab != null }
            assertTrue("$action: ${stack}", roots.size <= 1 && (roots.isEmpty() || stack[1] == roots.single()))
        }
    }

    @Test fun eachKeyboardLinkLandsOnItsScreen() {
        val expected = mapOf(
            DeepLinkAction.SHOW_PRIVACY to listOf(Home, Settings(linked = true), Privacy),
            DeepLinkAction.SHOW_SIGN_IN to listOf(Home, Settings(fromKeyboard = true), SignIn(guestFirst = true)),
            DeepLinkAction.SHOW_PLANS to listOf(Home, Plans(fromKeyboard = true)),
            DeepLinkAction.SHOW_CREDITS to listOf(Home, Plans(fromKeyboard = true, focusCredits = true)),
            DeepLinkAction.SHOW_KEYBOARD_SETTINGS to listOf(Home, Settings(fromKeyboard = true)),
            DeepLinkAction.SHOW_KEYBOARD_LANGUAGES to listOf(Home, Settings(fromKeyboard = true), SettingsPageRoute(SettingsPage.LANGUAGES)),
            DeepLinkAction.SHOW_KEYBOARD_TRANSLATION to listOf(Home, Settings(fromKeyboard = true), SettingsPageRoute(SettingsPage.TRANSLATION)),
            DeepLinkAction.SHOW_KEYBOARD_THEMES to listOf(Home, Themes(fromKeyboard = true)),
            DeepLinkAction.SHOW_PASSWORD_MANAGER to listOf(Home, PasswordManager(fromKeyboard = true)),
            DeepLinkAction.SHOW_EMAIL_WRITER to listOf(Home, Create, EmailWriter(fromKeyboard = true)),
        )
        assertEquals(DeepLinkAction.entries.toSet() - setOf(DeepLinkAction.NONE, DeepLinkAction.OPEN_STORE), expected.keys)
        for ((action, stack) in expected) assertEquals(action.name, stack, AppLinkStacks.of(action))
    }

    @Test fun keyboardScreensReturnToTypingAndLinkedRootsLeaveTheApp() {
        for (d in listOf(Themes(true), Settings(fromKeyboard = true), Plans(fromKeyboard = true), PasswordManager(true), EmailWriter(true))) {
            assertTrue("$d", d.exitsOnBack)
            assertTrue("$d", d.returnsToTyping)
        }
        // A2.6: the privacy link's settings leave the app on Back, without "Back to typing".
        assertTrue(Settings(linked = true).exitsOnBack)
        assertFalse(Settings(linked = true).returnsToTyping)
        // Opened inside the app: Back pops.
        for (d in allDestinations().filterNot { it in setOf(Themes(true), Settings(fromKeyboard = true), Settings(linked = true), Plans(true), Plans(true, true), PasswordManager(true), EmailWriter(true)) }) {
            assertFalse("$d", d.exitsOnBack)
            assertFalse("$d", d.returnsToTyping)
        }
    }

    @Test fun theBottomBarShowsOnTheFourTabRootsOnly() {
        val withBar = allDestinations().filter { it.showsBottomBar }
        assertEquals(setOf(Home, Themes(), Themes(true), Create, Settings(), Settings(fromKeyboard = true), Settings(linked = true)), withBar.toSet())
        assertEquals(AppTab.entries.toSet(), withBar.map { it.tab }.toSet())
        // Full-screen flows and settings pages (Figma 26:1083, 30:1066) have no bar.
        for (d in listOf(SignIn(), Plans(), Privacy, PasswordManager(), CreativeStudio(), WordArt, EmailWriter(), ThemePicker("x"), SettingsPageRoute(SettingsPage.ABOUT))) {
            assertFalse("$d", d.showsBottomBar)
        }
    }

    @Test fun argumentsReadBack() {
        assertEquals(Settings(fromKeyboard = true, linked = true), AppRoutes.destination(AppRoutes.SETTINGS) { "true" })
        assertEquals(Plans(fromKeyboard = false, focusCredits = true), AppRoutes.destination(AppRoutes.PLANS) { if (it == AppRoutes.ARG_FOCUS_CREDITS) "true" else null })
        assertEquals(SettingsPageRoute(SettingsPage.LANGUAGE, "am"), AppRoutes.destination(AppRoutes.SETTINGS_PAGE) { "LANGUAGE:am" })
        assertNull("an unknown settings page", AppRoutes.destination(AppRoutes.SETTINGS_PAGE) { "NO_SUCH_PAGE" })
        assertNull(AppRoutes.destination("nowhere") { null })
        assertEquals(CreativeStudio("annotator"), AppRoutes.destination(AppRoutes.CREATIVE) { "annotator" })
    }

    @Test fun argumentsAreEncodedForTheRoute() {
        assertEquals("settings/page/LANGUAGE%3Aam", SettingsPageRoute(SettingsPage.LANGUAGE, "am").route)
        assertEquals("themes/picker?preview=a%20b%2Fc%C3%A9", ThemePicker("a b/c\u00e9").route)
        assertEquals("abc-._~XYZ09", AppRoutes.encode("abc-._~XYZ09"))
        assertEquals("settings", Settings().route)
        assertEquals("themes", Themes().route)
    }

    @Test fun gatesKeepTheirPriority() {
        // The stored setup flag not read yet: nothing, whatever else is pending.
        assertEquals(AppGate.LOADING, AppGates.of(null, updateRequired = true, updateDismissed = false, showFlow = true))
        // Update required wins over setup and over every route (sign-in included).
        assertEquals(AppGate.UPDATE_REQUIRED, AppGates.of(true, updateRequired = true, updateDismissed = false, showFlow = true))
        assertEquals(AppGate.UPDATE_REQUIRED, AppGates.of(false, updateRequired = true, updateDismissed = false, showFlow = false))
        // Dismissed: setup next, then the navigation stack.
        assertEquals(AppGate.ONBOARDING, AppGates.of(false, updateRequired = true, updateDismissed = true, showFlow = true))
        assertEquals(AppGate.ONBOARDING, AppGates.of(true, updateRequired = false, updateDismissed = false, showFlow = true))
        assertEquals(AppGate.APP, AppGates.of(true, updateRequired = true, updateDismissed = true, showFlow = false))
        assertEquals(AppGate.APP, AppGates.of(true, updateRequired = false, updateDismissed = false, showFlow = false))
    }

    internal fun allDestinations(): List<AppDestination> = listOf(
        Home, Themes(), Themes(true), Create, Settings(), Settings(fromKeyboard = true), Settings(linked = true),
        SettingsPageRoute(SettingsPage.LANGUAGES), SettingsPageRoute(SettingsPage.LANGUAGE, "am"), ThemePicker(), ThemePicker("x"),
        SignIn(), SignIn(true), Plans(), Plans(true), Plans(true, true), Privacy, PasswordManager(), PasswordManager(true),
        CreativeStudio(), CreativeStudio("cards"), WordArt, EmailWriter(), EmailWriter(true),
    )
}
