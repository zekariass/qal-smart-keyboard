package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.data.passwordvault.PasswordGenerator
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * U5.1, the redesigned vault screens on their own: unlock (frame 33:330), the list (33:407), the login detail (33:582) and the
 * generator (33:698). The host flows around them are in the PasswordManagerHost tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2500dp", application = Application::class)
class VaultRedesignTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun plural(id: Int, n: Int) = compose.activity.resources.getQuantityString(id, n, n)
    private fun exists(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private val clipboard get() = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private fun clip() = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()

    private fun entry(
        name: String, username: String = "alice", password: String = "Xk9!mQ2#vLp4ZrT8", email: String = "", url: String = "",
        notes: String = "", kind: VaultEntryPayload.Kind = VaultEntryPayload.Kind.LOGIN, category: VaultEntryPayload.Category = VaultEntryPayload.Category.OTHER,
    ) = PasswordVaultRepository.EntryView(
        UUID.randomUUID(),
        VaultEntryPayload(kind = kind, websiteName = name, websiteUrl = url, username = username, email = email, password = password, notes = notes,
            category = category, createdAt = 1, updatedAt = 1_764_000_000_000),
        1,
    )

    // ------------------------------------------------------------------ the palette follows the app theme

    @Test fun theBackdropGivesTheDarkPaletteInDarkMode() {
        var seen: Boolean? = null
        compose.setContent { VaultBackdrop(dark = true) { seen = LocalVaultPalette.current.isDark; Text("x") } }
        compose.waitForIdle()
        assertEquals(true, seen)
    }

    @Test fun theBackdropGivesTheLightPaletteInLightMode() {
        var seen: Boolean? = null
        compose.setContent { VaultBackdrop(dark = false) { seen = LocalVaultPalette.current.isDark; Text("x") } }
        compose.waitForIdle()
        assertEquals(false, seen)
    }

    // ------------------------------------------------------------------ unlock

    private fun unlock(
        biometric: Boolean = true, busy: Boolean = false, error: String? = null, onBiometric: () -> Unit = {}, onUnlock: (String) -> Unit = {},
        onRecover: (String, String) -> Unit = { _, _ -> },
    ) {
        compose.setContent { UnlockVaultScreen(busy, biometric, false, 0, {}, onBiometric, onUnlock, onRecover, {}, passwordError = error) }
    }

    @Test fun theFingerprintIsTheBigActionAboveThePasswordField() {
        var prompted = 0
        unlock(onBiometric = { prompted++ })
        assertTrue(exists(str(R.string.pmu_unlock_promise)))
        val fingerprint = compose.onNodeWithText(str(R.string.pm_unlock_biometric))
        fingerprint.performClick()
        assertEquals(1, prompted)
        val fingerprintBottom = fingerprint.fetchSemanticsNode().boundsInRoot.bottom
        val fieldTop = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot.top
        assertTrue("the fingerprint ($fingerprintBottom) is above the field ($fieldTop)", fingerprintBottom <= fieldTop)
        assertTrue("the divider between them", exists(str(R.string.pmu_or)))
    }

    @Test fun withoutAFingerprintEnrolmentThereIsOnlyThePasswordAndNoDivider() {
        unlock(biometric = false)
        assertFalse(exists(str(R.string.pm_unlock_biometric)))
        assertFalse(exists(str(R.string.pmu_or)))
        compose.onNode(hasSetTextAction()).assertExists()
    }

    @Test fun theUnlockButtonNeedsAPasswordAndHandsItOver() {
        val typed = mutableListOf<String>()
        unlock(onUnlock = { typed += it })
        compose.onNodeWithText(str(R.string.pm_unlock)).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("hunter2-long-enough")
        compose.onNodeWithText(str(R.string.pm_unlock)).assertIsEnabled().performClick()
        assertEquals(listOf("hunter2-long-enough"), typed)
    }

    @Test fun aWrongPasswordShowsTheFieldInItsErrorStateWithTheMessageUnderIt() {
        unlock(error = str(R.string.pm_err_wrong_password))
        assertTrue(exists(str(R.string.pm_err_wrong_password)))
        compose.onNode(hasSetTextAction()).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
    }

    @Test fun withoutAProblemTheFieldIsNotInTheErrorState() {
        unlock(error = null)
        assertFalse(exists(str(R.string.pm_err_wrong_password)))
        compose.onNode(hasSetTextAction()).assert(!SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
    }

    @Test fun theRecoveryKeyIsBehindForgotAndBackLeavesIt() {
        unlock()
        assertFalse(exists(str(R.string.pm_recover_vault)))
        compose.onNodeWithText(str(R.string.pm_forgot_password)).performClick()
        assertTrue(exists(str(R.string.pm_recover_vault)))
        assertTrue(exists(str(R.string.pm_reset_vault)))
        compose.onNodeWithContentDescription(str(R.string.pm_back)).performClick()
        assertTrue("back on the unlock screen", exists(str(R.string.pm_unlock_title)))
    }

    // ------------------------------------------------------------------ the list

    private fun dashboard(entries: List<PasswordVaultRepository.EntryView>, onSecurity: () -> Unit = {}, state: VaultListState = VaultListState()) {
        compose.setContent {
            VaultDashboard(entries, state, false, false, emptySet(), false, {}, {}, {}, {}, {}, {}, onSecurity)
        }
    }

    @Test fun theTopBarHasTheLockAndTheSearchSaysHowManyLoginsThereAre() {
        dashboard(listOf(entry("Gmail"), entry("GitHub"), entry("Netflix")))
        compose.onNodeWithContentDescription(str(R.string.pm_lock)).assertExists()
        assertTrue(exists(str(R.string.pmu_title)))
        compose.onNode(hasSetTextAction()).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))
        assertTrue(exists(plural(R.plurals.pmu_search_logins, 3)))
    }

    @Test fun theSecurityCardNamesWhatNeedsFixingAndOpensSecurity() {
        var opened = 0
        // two logins share a weak password, one is strong and unique
        dashboard(listOf(entry("A", password = "abc"), entry("B", password = "abc"), entry("C")), onSecurity = { opened++ })
        val title = str(R.string.pmu_health_both, plural(R.plurals.pmu_health_weak, 2), plural(R.plurals.pmu_health_reused_short, 2))
        assertTrue("card says '$title'", exists(title))
        assertTrue(exists(str(R.string.pmu_health_fix)))
        compose.onNodeWithTag(VaultTestTags.SECURITY_CARD).performClick()
        assertEquals(1, opened)
    }

    @Test fun whenNothingNeedsFixingTheCardIsCalmAndStillOpensSecurity() {
        var opened = 0
        dashboard(listOf(entry("A"), entry("B", password = "Zr8#qLw2!nVb5TyU")), onSecurity = { opened++ })
        assertTrue(exists(str(R.string.pmu_health_ok_title)))
        assertTrue(exists(str(R.string.pmu_health_ok_body)))
        compose.onNodeWithTag(VaultTestTags.SECURITY_CARD).performClick()
        assertEquals(1, opened)
    }

    @Test fun anEmptyVaultStillHasTheSecurityCardSoSettingsAreReachable() {
        var opened = 0
        dashboard(emptyList(), onSecurity = { opened++ })
        compose.onNodeWithTag(VaultTestTags.SECURITY_CARD).performClick()
        assertEquals(1, opened)
    }

    @Test fun categoryChipsFollowTheCategoriesInUseAndFilter() {
        dashboard(listOf(
            entry("Telegram", category = VaultEntryPayload.Category.SOCIAL_MEDIA),
            entry("Amazon", category = VaultEntryPayload.Category.SHOPPING),
        ))
        compose.onNodeWithText(str(categoryLabel(VaultEntryPayload.Category.SOCIAL_MEDIA))).performClick()
        compose.waitForIdle()
        assertTrue(exists("Telegram"))
        assertFalse(exists("Amazon"))
        assertFalse("no chip for a category nothing is in", exists(str(categoryLabel(VaultEntryPayload.Category.EMAIL_AND_ACCOUNTS))))
    }

    @Test fun everyRowShowsAMonogramOfItsNameAndNoPictureIsLoaded() {
        dashboard(listOf(entry("Gmail"), entry("telebirr")))
        // The monogram is decoration (its semantics are cleared), so look for it in the unmerged tree.
        for (letter in listOf("G", "T")) {
            assertTrue(compose.onAllNodesWithText(letter, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
        assertEquals("G", LetterIcons.letterFor("Gmail"))
        assertEquals("T", LetterIcons.letterFor("telebirr"))
    }

    @Test fun theCopyButtonOfARowCopiesOnlyThePasswordAndMarksItSensitive() {
        val notices = mutableListOf<CopyNotice>()
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalCopyNotice provides { notices += it }) {
                VaultDashboard(listOf(entry("Gmail", password = "p4ss-Word!")), VaultListState(), false, false, emptySet(), false, {}, {}, {}, {}, {}, {}, {})
            }
        }
        compose.onNodeWithContentDescription(str(R.string.pm_copy_password_for, "Gmail")).performClick()
        assertEquals("p4ss-Word!", clip())
        assertTrue(clipboard.primaryClipDescription!!.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
        assertEquals(listOf(CopyNotice.SENSITIVE), notices)
    }

    // ------------------------------------------------------------------ the health summary and the strength levels

    @Test fun healthCountsWeakAndReusedLoginsAndIgnoresNotesAndEmptyPasswords() {
        val note = entry("Wi-Fi", kind = VaultEntryPayload.Kind.SECURE_NOTE, password = "abc", username = "")
        val noPassword = entry("Router", password = "")
        val health = VaultHealth.of(listOf(entry("A", password = "abc"), entry("B", password = "abc"), entry("C", password = "Zr8#qLw2!nVb5TyU"), note, noPassword))
        assertEquals(VaultHealth(weak = 2, reused = 2), health)
        assertFalse(health.isHealthy)
        assertTrue(VaultHealth.of(listOf(entry("A"), entry("B", password = "Zr8#qLw2!nVb5TyU"))).isHealthy)
        assertTrue(VaultHealth.of(emptyList()).isHealthy)
    }

    @Test fun theStrengthLevelsAreGradedAndAMasterPasswordBelowTheMinimumIsTooShort() {
        assertNull(VaultStrength.levelOf(""))
        assertEquals(VaultStrengthLevel.WEAK, VaultStrength.levelOf("abc"))
        assertEquals(VaultStrengthLevel.TOO_SHORT, VaultStrength.levelOf("Ab1!xy", minLength = 10))
        assertEquals(VaultStrengthLevel.STRONG, VaultStrength.levelOf("Xk9!mQ2#vLp4ZrT8"))
        assertTrue(VaultStrengthLevel.STRONG.segments > VaultStrengthLevel.FAIR.segments)
    }

    // ------------------------------------------------------------------ the login detail

    private fun detail(e: PasswordVaultRepository.EntryView, gate: VaultRevealGate = VaultRevealGate.Always, notices: MutableList<CopyNotice> = mutableListOf()) {
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalCopyNotice provides { notices += it }) {
                CredentialDetailScreen(e, {}, {}, {}, {}, revealGate = gate)
            }
        }
    }

    @Test fun everyFieldHasItsOwnCopyActionAndOnlySecretsAreMarkedSensitive() {
        val notices = mutableListOf<CopyNotice>()
        detail(entry("Telegram", username = "selam.t", email = "selam.t@mail.com", password = "s3cret-PW!", url = "https://web.telegram.org"), notices = notices)
        val copies = compose.onAllNodesWithContentDescription(str(R.string.pm_copy))
        copies.assertCountEquals(3) // user name, email, password; the website has "open" instead
        compose.onNodeWithContentDescription(str(R.string.pm_open_website)).assertExists()
        copies[0].performClick()
        assertEquals("selam.t", clip())
        copies[1].performClick()
        assertEquals("selam.t@mail.com", clip())
        copies[2].performClick()
        assertEquals("s3cret-PW!", clip())
        assertEquals(listOf(CopyNotice.PLAIN, CopyNotice.PLAIN, CopyNotice.SENSITIVE), notices)
        assertTrue(clipboard.primaryClipDescription!!.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
    }

    @Test fun thePasswordStaysHiddenAndShowsItsStrengthRightUnderIt() {
        detail(entry("Telegram", password = "Xk9!mQ2#vLp4ZrT8"))
        assertFalse(exists("Xk9!mQ2#vLp4ZrT8"))
        assertTrue(exists(str(R.string.pm_strength_strong)))
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_password)).performClick()
        assertTrue(exists("Xk9!mQ2#vLp4ZrT8"))
    }

    @Test fun aWeakPasswordSaysWeak() {
        detail(entry("Router", password = "abc"))
        assertTrue(exists(str(R.string.pm_strength_weak)))
    }

    @Test fun theNameIsOneHeadingAndTheCategoryAndFavouriteChipAreShown() {
        detail(entry("Telegram", category = VaultEntryPayload.Category.SOCIAL_MEDIA))
        compose.onAllNodesWithText("Telegram").assertCountEquals(1)
        assertTrue(exists(str(categoryLabel(VaultEntryPayload.Category.SOCIAL_MEDIA))))
        compose.onNodeWithContentDescription(str(R.string.pm_add_favourite)).assertExists()
    }

    @Test fun showingASecretGoesThroughTheRevealGateAndHidingDoesNot() {
        var asked = 0
        var allow = false
        val gate = VaultRevealGate { granted -> asked++; if (allow) granted() }
        detail(entry("Telegram", password = "Xk9!mQ2#vLp4ZrT8"), gate = gate)
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_password)).performClick()
        assertEquals(1, asked)
        assertFalse("a refused request keeps the value hidden", exists("Xk9!mQ2#vLp4ZrT8"))
        allow = true
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_password)).performClick()
        assertEquals(2, asked)
        assertTrue(exists("Xk9!mQ2#vLp4ZrT8"))
        compose.onNodeWithContentDescription(str(R.string.pm_hide_password)).performClick()
        assertEquals("hiding does not ask", 2, asked)
        assertFalse(exists("Xk9!mQ2#vLp4ZrT8"))
    }

    @Test fun notesAreGatedToo() {
        var asked = 0
        detail(entry("Bank", notes = "branch 4411"), gate = VaultRevealGate { asked++ })
        compose.onNodeWithContentDescription(str(R.string.pm_reveal_notes)).performClick()
        assertEquals(1, asked)
        assertFalse(exists("branch 4411"))
    }

    // ------------------------------------------------------------------ the generator

    @Test fun digitsAreBlueAndSymbolsVioletAndLettersPlain() {
        val letter = androidx.compose.ui.graphics.Color.Black
        val digit = androidx.compose.ui.graphics.Color.Blue
        val symbol = androidx.compose.ui.graphics.Color.Magenta
        val text = PasswordColouring.annotate("k7#Vq9!", letter, digit, symbol)
        assertEquals("k7#Vq9!", text.text)
        val colourAt = { i: Int -> text.spanStyles.single { it.start <= i && i < it.end }.item.color }
        assertEquals(listOf(letter, digit, symbol, letter, letter, digit, symbol), (0 until 7).map(colourAt))
        assertEquals(PasswordCharKind.DIGIT, PasswordColouring.kindOf('0'))
        assertEquals(PasswordCharKind.SYMBOL, PasswordColouring.kindOf('_'))
        assertEquals(PasswordCharKind.LETTER, PasswordColouring.kindOf('z'))
    }

    private fun generator(
        generated: MutableList<PasswordGenerator.Options> = mutableListOf(), saved: PasswordGenerator.Options = PasswordGenerator.Options(length = 16),
        used: MutableList<String> = mutableListOf(), options: MutableList<PasswordGenerator.Options> = mutableListOf(), password: String = "k7#Vq9!mTz2&Lp4R",
    ) {
        compose.setContent {
            PasswordGeneratorScreen({ generated += it; password }, saved, { options += it }, { used += it }, {})
        }
        compose.waitForIdle()
    }

    @Test fun theGeneratedPasswordIsShownLargeAndColourCoded() {
        generator()
        val node = compose.onNodeWithText("k7#Vq9!mTz2&Lp4R").fetchSemanticsNode()
        val shown = node.config[SemanticsProperties.Text].single()
        val palette = VaultPalette.Light
        assertEquals(palette.digit, shown.spanStyles.single { it.start <= 1 && 1 < it.end }.item.color)
        assertEquals(palette.symbol, shown.spanStyles.single { it.start <= 2 && 2 < it.end }.item.color)
        assertEquals(palette.textPrimary, shown.spanStyles.single { it.start <= 0 && 0 < it.end }.item.color)
        assertTrue(exists(str(R.string.pm_strength_strong)))
    }

    @Test fun theLengthSliderShowsItsNumberAndRedrawsWithTheNewLength() {
        val generated = mutableListOf<PasswordGenerator.Options>()
        val options = mutableListOf<PasswordGenerator.Options>()
        generator(generated, options = options)
        assertEquals(16, generated.first().length)
        assertTrue("the number is shown", exists("16"))
        compose.onNodeWithContentDescription(str(R.string.pmu_length)).performSemanticsAction(SemanticsActions.SetProgress) { it(30f) }
        compose.waitForIdle()
        assertEquals(30, generated.last().length)
        assertEquals(30, options.last().length)
        assertTrue(exists("30"))
    }

    @Test fun theTogglesChangeTheClassesAndAnEmptyChoiceLeavesNothingToUse() {
        val generated = mutableListOf<PasswordGenerator.Options>()
        val used = mutableListOf<String>()
        generator(generated, used = used)
        compose.onNodeWithText(str(R.string.pmu_gen_symbols)).performClick()
        compose.waitForIdle()
        assertFalse(generated.last().symbols)
        for (label in listOf(R.string.pmu_gen_uppercase, R.string.pmu_gen_lowercase, R.string.pmu_gen_numbers)) compose.onNodeWithText(str(label)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.pm_use_this_password)).assertIsNotEnabled()
        compose.onNodeWithText(str(R.string.pmu_gen_numbers)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.pm_use_this_password)).assertIsEnabled().performClick()
        assertEquals(listOf("k7#Vq9!mTz2&Lp4R"), used)
    }

    @Test fun regenerateDrawsAgainAndCopyMarksThePasswordSensitive() {
        val generated = mutableListOf<PasswordGenerator.Options>()
        generator(generated)
        val before = generated.size
        compose.onNodeWithText(str(R.string.pm_regenerate)).performClick()
        compose.waitForIdle()
        assertEquals(before + 1, generated.size)
        compose.onNodeWithText(str(R.string.pm_copy)).performClick()
        assertEquals("k7#Vq9!mTz2&Lp4R", clip())
        assertTrue(clipboard.primaryClipDescription!!.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
    }
}
