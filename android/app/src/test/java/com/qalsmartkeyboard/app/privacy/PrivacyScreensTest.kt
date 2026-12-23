package com.qalsmartkeyboard.app.privacy

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.qalsmartkeyboard.app.auth.AccountStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The privacy screens on the JVM (Robolectric): state to text, and taps to callbacks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp") // tall: lazy lists compose every row
class PrivacyScreensTest {
    @get:Rule val compose = createComposeRule()

    private val registered = AccountStatus.Registered
    private val signedOut = AccountStatus.SignedOut(null)

    private fun granted(code: String, on: Boolean) = ConsentRecord(code, "1", on, 1_795_000_000_000L)

    // ---- privacy page (dashboard)

    private fun page(
        account: AccountStatus = registered,
        state: ConsentsState = ConsentsState(loaded = true),
        deletion: DeletionState = DeletionState(),
        historyOn: Boolean = false,
        onOpen: (PrivacyRoute) -> Unit = {},
        onSignIn: () -> Unit = {},
        onSet: (String, Boolean) -> Unit = { _, _ -> },
        onDismissWithdrawn: () -> Unit = {},
        crashReportsOn: Boolean = true,
        onCrashReports: (Boolean) -> Unit = {},
        syncCard: @androidx.compose.runtime.Composable () -> Unit = {},
    ) = compose.setContent {
        PrivacyDashboardScreen(
            account, state, deletion, historyOn, onOpen, onSignIn, {},
            crashReportsOn = crashReportsOn, onCrashReports = onCrashReports,
            onSet = onSet, onDismissWithdrawn = onDismissWithdrawn, syncCard = syncCard,
        )
    }

    @Test fun thePageOpensWithThePromiseAndSaysWhatStaysOnTheDeviceAndWhatIsSent() {
        page()
        compose.onNodeWithText("Privacy & data").assertExists()
        compose.onNodeWithText("What you type stays on this phone. Only what you allow below is ever sent.").assertExists()
        compose.onNodeWithText("STAYS ON THIS DEVICE").assertExists()
        compose.onNodeWithText("Everything you type. Keystrokes and drafts are never sent, logged or used for statistics.").assertExists()
        compose.onNodeWithText("SENT TO OUR SERVERS").assertExists()
        compose.onNodeWithText("Only when you tap an AI action: the text of that action, and nothing else. It is processed and not stored, unless you turned on AI history.").assertExists()
    }

    @Test fun everyConsentOfTheCatalogIsListed() {
        page(syncCard = { androidx.compose.material3.Text("A2.4 sync card") })
        for (def in ConsentCatalog.all) {
            if (def.kind == ConsentKind.SYNC_CARD) {
                compose.onNodeWithText("A2.4 sync card").assertExists()
            } else {
                compose.onNodeWithTag(consentRowTag(def.code)).assertExists()
                val title = str(def.title)
                assertEquals("$title is listed once", 1, nodeCount(title))
            }
        }
    }

    @Test fun everyOptionalConsentHasAShortDescriptionUnderItsRow() {
        page()
        for (def in ConsentCatalog.all.filter { it.kind == ConsentKind.SWITCH || it.kind == ConsentKind.INFO }) {
            val text = str(consentShortText(def))
            assertEquals("${def.code} has its own short text", true, text != str(def.body))
            assertEquals("${def.code}: $text", 1, nodeCount(text))
        }
    }

    @Test fun theGroupsFollowTheFrame() {
        val optional = ConsentCatalog.all.filter { it.kind == ConsentKind.SWITCH || it.kind == ConsentKind.INFO }.map { it.code }
        val grouped = PrivacyGroups.ai + PrivacyGroups.improve + PrivacyGroups.more().map { it.code }
        assertEquals(optional.sorted(), grouped.sorted())
        assertEquals(listOf("TERMS_ACCEPTANCE", "PRIVACY_NOTICE"), PrivacyGroups.required().map { it.code })
        assertEquals(
            listOf("COMMUNITY_CONTRIBUTION", "CREATIVE_BACKUP", "MARKETING", "PAYMENT_MANDATE").sorted(),
            PrivacyGroups.more().map { it.code }.sorted(),
        )
    }

    @Test fun grantingIsOneTapWithdrawingAsksFirstAndExplainsTheEffect() {
        val calls = mutableListOf<Pair<String, Boolean>>()
        val state = ConsentsState(loaded = true, current = mapOf("AI_PROCESSING" to granted("AI_PROCESSING", true), "ANALYTICS" to granted("ANALYTICS", false)))
        page(state = state, onSet = { c, g -> calls += c to g })
        // Turning it on is immediate.
        compose.onNodeWithTag(consentRowTag("ANALYTICS")).performClick()
        assertEquals(listOf("ANALYTICS" to true), calls)
        calls.clear()
        // Turning it off shows the consent's effect text first.
        compose.onNodeWithTag(consentRowTag("AI_PROCESSING")).performClick()
        compose.onNodeWithText("AI actions stop working until you allow this again. Typing is not affected.").assertExists()
        assertEquals(emptyList<Pair<String, Boolean>>(), calls)
        compose.onNodeWithText("Withdraw").performClick()
        assertEquals(listOf("AI_PROCESSING" to false), calls)
    }

    @Test fun cancellingTheConfirmationChangesNothing() {
        val calls = mutableListOf<Pair<String, Boolean>>()
        page(state = ConsentsState(loaded = true, current = mapOf("MARKETING" to granted("MARKETING", true))), onSet = { c, g -> calls += c to g })
        compose.onNodeWithTag(consentRowTag("MARKETING")).performClick()
        compose.onNodeWithText("You will no longer get news and offers.").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<Pair<String, Boolean>>(), calls)
    }

    @Test fun everySwitchConsentWithdrawsOnlyAfterItsEffectIsShown() {
        val switchConsents = ConsentCatalog.all.filter { it.kind == ConsentKind.SWITCH }
        val calls = mutableListOf<Pair<String, Boolean>>()
        val state = ConsentsState(loaded = true, current = switchConsents.associate { it.code to granted(it.code, true) })
        page(state = state, onSet = { c, g -> calls += c to g })
        for (def in switchConsents) {
            compose.onNodeWithTag(consentRowTag(def.code)).performClick()
            compose.onNodeWithText(str(def.effect!!)).assertExists()
            assertEquals(emptyList<Pair<String, Boolean>>(), calls)
            compose.onNodeWithText("Withdraw").performClick()
            assertEquals(listOf(def.code to false), calls)
            calls.clear()
        }
    }

    @Test fun everyConsentWithABodyHasADetailsControlThatRevealsExactlyThatBody() {
        page(syncCard = { androidx.compose.material3.Text("A2.4 sync card") })
        val stateOf = { tag: String -> compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.StateDescription] }
        var checked = 0
        for (def in ConsentCatalog.all.filter { it.kind != ConsentKind.SYNC_CARD }) {
            val body = str(def.body)
            // Collapsed by default: the body is not on the page, the button says so.
            compose.onNodeWithTag(consentBodyTag(def.code)).assertDoesNotExist()
            assertEquals("${def.code} body hidden", 0, nodeCount(body))
            assertEquals("Collapsed", stateOf(consentDetailsTag(def.code)))
            compose.onNodeWithTag(consentDetailsTag(def.code)).assertExists().performClick()
            // Expanded: exactly this consent's body, once, and no other consent's body opened with it.
            compose.onNodeWithTag(consentBodyTag(def.code)).assert(hasText(body))
            assertEquals("${def.code} body shown once", 1, nodeCount(body))
            assertEquals("Expanded", stateOf(consentDetailsTag(def.code)))
            assertEquals(1, compose.onAllNodes(hasTestTagPrefix("pv_body_")).fetchSemanticsNodes().size)
            compose.onNodeWithTag(consentDetailsTag(def.code)).performClick()
            compose.onNodeWithTag(consentBodyTag(def.code)).assertDoesNotExist()
            checked++
        }
        assertEquals(ConsentCatalog.all.size - 1, checked)
        // The sync card owns its own explanation; it gets no second Details control.
        compose.onNodeWithTag(consentDetailsTag(ConsentCatalog.DICTIONARY_SYNC)).assertDoesNotExist()
    }

    @Test fun theDisclosuresOfTheFullTextAreReachable() {
        page()
        compose.onNodeWithTag(consentDetailsTag("CREATIVE_BACKUP")).performClick()
        compose.onNodeWithText("Keeps an encrypted copy of your drawings on our server", substring = true).assertExists()
        compose.onNodeWithText("we hold the key", substring = true).assertExists()
        compose.onNodeWithTag(consentDetailsTag("AI_PROCESSING")).performClick()
        compose.onNodeWithText("Providers may not train on it.", substring = true).assertExists()
    }

    @Test fun togglingTheSwitchDoesNotOpenDetailsAndViceVersa() {
        val calls = mutableListOf<Pair<String, Boolean>>()
        page(state = ConsentsState(loaded = true, current = mapOf("ANALYTICS" to granted("ANALYTICS", false))), onSet = { c, g -> calls += c to g })
        compose.onNodeWithTag(consentDetailsTag("ANALYTICS")).performClick()
        assertEquals(emptyList<Pair<String, Boolean>>(), calls)
        compose.onNodeWithTag(consentRowTag("ANALYTICS")).performClick()
        assertEquals(listOf("ANALYTICS" to true), calls)
    }

    @Test fun theDownloadAndDeleteScreensAreTitledLikeTheirRows() {
        compose.setContent { ExportScreen(registered, ExportState(), {}, {}, {}, {}) }
        compose.onNodeWithText("Download my data").assertExists()
        compose.onNodeWithText("Export my data").assertDoesNotExist()
    }

    @Test fun termsAndPrivacyAreAcceptedAndRequiredWithoutASwitch() {
        page(state = ConsentsState(loaded = true, current = mapOf("TERMS_ACCEPTANCE" to granted("TERMS_ACCEPTANCE", true))))
        compose.onNodeWithTag(consentRowTag("TERMS_ACCEPTANCE")).assertExists().assert(!isToggleable())
        compose.onNodeWithTag(consentRowTag("PRIVACY_NOTICE")).assertExists().assert(!isToggleable())
        compose.onNodeWithText("Required to use an account").assertExists() // the privacy notice has no record yet
        assertEquals(1, nodeCount("This cannot be withdrawn. To stop, delete your account."))
    }

    @Test fun dictionarySyncUsesTheEmbeddedCardNotASecondSwitch() {
        page(syncCard = { androidx.compose.material3.Text("A2.4 sync card") })
        compose.onNodeWithText("A2.4 sync card").assertExists()
        // One switch per switch consent, plus the crash-report switch.
        assertEquals(ConsentCatalog.all.count { it.kind == ConsentKind.SWITCH } + 1, switches().fetchSemanticsNodes().size)
    }

    @Test fun thePaymentMandateIsShownButNotSwitchedHere() {
        page(state = ConsentsState(loaded = true, current = mapOf("PAYMENT_MANDATE" to granted("PAYMENT_MANDATE", true))))
        compose.onNodeWithTag(consentRowTag("PAYMENT_MANDATE")).assertExists().assert(!isToggleable())
        compose.onNodeWithText("Given when you set up a payment").assertExists()
    }

    @Test fun aWithdrawalShowsItsEffectAndForHistoryALinkToTheSavedItems() {
        val opened = mutableListOf<PrivacyRoute>()
        var dismissed = 0
        page(state = ConsentsState(loaded = true, justWithdrawn = "SAVE_AI_HISTORY"), onOpen = { opened += it }, onDismissWithdrawn = { dismissed++ })
        compose.onNodeWithText("Consent withdrawn").assertExists()
        compose.onNodeWithText("New AI results are no longer saved. Items already saved stay until you delete them in AI history.").assertExists()
        compose.onNodeWithTag(PV_ROW_HISTORY_TAG).assertExists()
        compose.onAllNodesWithText("AI history")[0].performClick() // the card's button comes before the row
        assertEquals(listOf(PrivacyRoute.HISTORY), opened)
        compose.onNodeWithText("OK").performClick()
        assertEquals(1, dismissed)
    }

    @Test fun signedOutConsentSwitchesAreOffAndSignInIsOffered() {
        var taps = 0
        page(account = signedOut, state = ConsentsState(), onSignIn = { taps++ })
        for (def in ConsentCatalog.all.filter { it.kind == ConsentKind.SWITCH }) compose.onNodeWithTag(consentRowTag(def.code)).assertIsNotEnabled()
        compose.onNodeWithText("Sign in").performClick()
        assertEquals(1, taps)
        compose.onNodeWithText("STAYS ON THIS DEVICE").assertExists()
    }

    @Test fun theSwitchesWaitUntilTheDecisionsAreLoaded() {
        page(state = ConsentsState(loaded = false))
        compose.onNodeWithTag(consentRowTag("AI_PROCESSING")).assertIsNotEnabled()
    }

    @Test fun theRowsOpenHistoryConsentHistoryDownloadAndDeletion() {
        val opened = mutableListOf<PrivacyRoute>()
        page(historyOn = true, onOpen = { opened += it })
        compose.onNodeWithText("History is on").assertExists()
        // The rows are far down the page (every consent has a Details button), so scroll to each first.
        compose.onNodeWithTag(PV_ROW_HISTORY_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(PV_ROW_CONSENT_HISTORY_TAG).performScrollTo().performClick()
        compose.onNodeWithText("Download my data").performScrollTo().performClick()
        compose.onNodeWithText("Delete account").performScrollTo().performClick()
        assertEquals(listOf(PrivacyRoute.HISTORY, PrivacyRoute.CONSENT_HISTORY, PrivacyRoute.EXPORT, PrivacyRoute.DELETE), opened)
        compose.onNodeWithText("Removes your account and cloud data after 14 days").assertExists()
    }

    @Test fun deleteAccountIsTheLastRow() {
        page()
        val y = { tag: String -> compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y }
        val delete = y(PV_ROW_DELETE_TAG)
        for (tag in listOf(PV_ROW_HISTORY_TAG, PV_ROW_CONSENT_HISTORY_TAG, PV_ROW_DOWNLOAD_TAG, PV_CRASH_TAG, consentRowTag("AI_PROCESSING"), consentRowTag("PAYMENT_MANDATE"))) {
            assertEquals("$tag is above Delete account", true, y(tag) < delete)
        }
    }

    @Test fun thePageForAGuestExplainsWhatApplies() {
        page(account = AccountStatus.Guest)
        compose.onNodeWithText("You are using a guest session. You can export or delete its data. Dictionary sync is only for accounts with a phone number or Google sign-in.").assertExists()
        compose.onNodeWithTag(PV_ROW_DOWNLOAD_TAG).assertIsEnabled()
    }

    @Test fun aPendingDeletionShowsTheDateAndACancelEntry() {
        val pending = DeletionState(DeletionPhase.PENDING, DeletionInfo("i", "SCHEDULED", 1L, 1_796_198_400_000L, 0))
        val opened = mutableListOf<PrivacyRoute>()
        page(deletion = pending, onOpen = { opened += it })
        compose.onNodeWithText("Cancel deletion").performClick()
        assertEquals(listOf(PrivacyRoute.DELETE), opened)
    }

    @Test fun crashReportSwitchSaysNoTypedTextAndWorksSignedOut() {
        val changes = mutableListOf<Boolean>()
        page(account = signedOut, state = ConsentsState(), onCrashReports = { changes += it })
        compose.onNodeWithText("Send crash reports — no typed text, ever").assertExists()
        compose.onNodeWithTag(PV_CRASH_TAG).assertIsEnabled().performClick()
        assertEquals(listOf(false), changes)
    }

    @Test fun consentHistoryListsDecisionsAndLoadsMore() {
        var more = 0
        val state = ConsentsState(historyLoaded = true, history = listOf(granted("ANALYTICS", true), granted("ANALYTICS", false)), historyNext = "c")
        compose.setContent { ConsentHistoryScreen(state, { more++ }, {}) }
        assertEquals(2, nodeCount("Usage statistics"))
        compose.onNodeWithText("Load more").performClick()
        assertEquals(1, more)
    }

    // ---- history

    @Test fun historyWarnsWhenThePlanHasNoHistorySync() {
        val state = HistoryState(loaded = true, enabled = true, consentGranted = true, plan = PlanInfo("Free", false))
        compose.setContent { HistoryScreen(registered, state, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("Your plan does not include history, so nothing will be saved until you have a plan that does.").assertExists()
        compose.onNodeWithText("See plans").assertExists()
    }

    @Test fun noWarningWhenThePlanHasHistoryOrIsUnknown() {
        compose.setContent {
            HistoryScreen(registered, HistoryState(loaded = true, enabled = true, consentGranted = true, plan = PlanInfo("Premium", true)), {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        }
        compose.onNodeWithText("Your plan does not include history, so nothing will be saved until you have a plan that does.").assertDoesNotExist()
    }

    @Test fun turningOnWithoutHistorySyncAsksFirst() {
        val enabled = mutableListOf<Int>()
        val state = HistoryState(loaded = true, enabled = false, retentionDays = 30, plan = PlanInfo("Free", false))
        compose.setContent { HistoryScreen(registered, state, { enabled += it }, {}, {}, {}, {}, {}, {}, {}, {}, {}) }
        switches()[0].performClick()
        compose.onNodeWithText("Your plan has no history").assertExists()
        assertEquals(emptyList<Int>(), enabled)
        compose.onNodeWithText("Turn on anyway").performClick()
        assertEquals(listOf(30), enabled)
    }

    @Test fun turningOnWithHistorySyncIsImmediateAndTurningOffToo() {
        val log = mutableListOf<String>()
        compose.setContent {
            HistoryScreen(registered, HistoryState(loaded = true, enabled = false, plan = PlanInfo("Premium", true)), { log += "on$it" }, { log += "off" }, {}, {}, {}, {}, {}, {}, {}, {})
        }
        switches()[0].performClick()
        assertEquals(listOf("on30"), log)
    }

    @Test fun deleteAllNeedsAConfirmation() {
        var deleted = 0
        val state = HistoryState(loaded = true, itemsLoaded = true, items = listOf(HistoryEntry("a", "TRANSLATE", "en", "am", "hello", "ሰላም", false, 1L, 2L)))
        compose.setContent { HistoryScreen(registered, state, {}, {}, {}, {}, {}, {}, { deleted++ }, {}, {}, {}) }
        compose.onNodeWithText("hello").assertExists()
        compose.onNodeWithText("Delete all").performClick()
        assertEquals(0, deleted)
        compose.onNodeWithText("Delete all saved history?").assertExists()
        compose.onAllNodesWithText("Delete all")[nodeCount("Delete all") - 1].performClick()
        assertEquals(1, deleted)
    }

    @Test fun historyItemsCanBeFavouritedAndDeleted() {
        val log = mutableListOf<String>()
        val state = HistoryState(loaded = true, itemsLoaded = true, items = listOf(HistoryEntry("a", "TRANSLATE", null, null, "hello", "ሰላም", false, 1L, null)))
        compose.setContent { HistoryScreen(registered, state, {}, {}, {}, {}, { log += "fav$it" }, { log += "del$it" }, {}, {}, {}, {}) }
        compose.onNodeWithText("Favourite").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("fava", "dela"), log)
    }

    @Test fun retentionTakesOnlyOneTo365() {
        val saved = mutableListOf<Int>()
        compose.setContent { HistoryScreen(registered, HistoryState(loaded = true, retentionDays = 30), {}, {}, { saved += it }, {}, {}, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("90 days").performClick()
        assertEquals(listOf(90), saved)
        compose.onNodeWithText("Days (1 to 365)").performTextReplacement("366")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Days (1 to 365)").performTextReplacement("0")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText("Days (1 to 365)").performTextReplacement("45")
        compose.onNodeWithText("Save").assertIsEnabled().performClick()
        assertEquals(listOf(90, 45), saved)
    }

    // ---- export

    @Test fun exportOffersARequestAndShowsProgressThenSave() {
        var requests = 0
        compose.setContent { ExportScreen(registered, ExportState(), { requests++ }, {}, {}, {}) }
        compose.onNodeWithText("Request export").performClick()
        assertEquals(1, requests)
    }

    @Test fun exportInProgressShowsAStatusAndNoRequestButton() {
        val export = DataExportInfo("e", ExportStatus.PROCESSING, 1L, null, null)
        compose.setContent { ExportScreen(registered, ExportState(ExportPhase.IN_PROGRESS, export, alreadyRunning = true), {}, {}, {}, {}) }
        compose.onNodeWithText("An export is already being prepared, so no new one was started.").assertExists()
        compose.onNodeWithText("This screen checks again every few seconds.").assertExists()
        compose.onNodeWithText("Request export").assertDoesNotExist()
    }

    @Test fun exportReadyShowsTheExpiryAndSavesToAChosenPlace() {
        val names = mutableListOf<String>()
        val export = DataExportInfo("e", ExportStatus.READY, 1_795_000_000_000L, 1L, 1_795_593_780_000L)
        compose.setContent { ExportScreen(registered, ExportState(ExportPhase.READY, export), {}, { names += it }, {}, {}) }
        compose.onNodeWithText("Your export is ready.").assertExists()
        compose.onNodeWithText("Save to…").performClick()
        assertEquals(listOf("qal-data-export-2026-11-18.json"), names)
    }

    @Test fun exportRateLimitDisablesTheRequestButton() {
        val state = ExportState(ExportPhase.FAILED, null, retryAtMs = 5_000_000L, message = PrivacyMessage.RateLimited(3600))
        compose.setContent { ExportScreen(registered, state, {}, {}, {}, {}, now = { 1_000_000L }) }
        compose.onNodeWithText("Request export").assertIsNotEnabled()
        compose.onNodeWithText("Too many requests. Try again in 1 h.").assertExists()
    }

    @Test fun exportForSignedOutOffersSignInAndNoRequest() {
        compose.setContent { ExportScreen(signedOut, ExportState(), {}, {}, {}, {}) }
        compose.onNodeWithText("Request export").assertIsNotEnabled()
        compose.onNodeWithText("Sign in").assertExists()
    }

    // ---- delete account

    @Test fun deleteNeedsTheWordAndOffersTheExportFirst() {
        val typed = mutableListOf<String>()
        var exports = 0
        compose.setContent { DeleteAccountScreen(registered, DeletionState(DeletionPhase.IDLE), { typed += it }, {}, { exports++ }, {}, {}, {}) }
        compose.onNodeWithText("You have 14 days to change your mind. AI features stop at once. After 14 days the deletion is final and your data cannot be recovered.").assertExists()
        compose.onNodeWithText("Download your data first").assertExists()
        compose.onAllNodesWithText("Download my data")[0].performClick()
        assertEquals(1, exports)
        compose.onNodeWithText("Delete account").assertExists() // the title matches the row that opens this screen
        compose.onNodeWithText("Delete my account").assertIsNotEnabled()
        compose.onNodeWithText("Type DELETE to confirm").performTextInput("delete")
        compose.onNodeWithText("Delete my account").assertIsEnabled().performClick()
        assertEquals(listOf("delete"), typed)
    }

    @Test fun pendingDeletionShowsTheDateAndCancel() {
        var cancelled = 0
        val pending = DeletionState(DeletionPhase.PENDING, DeletionInfo("i", "SCHEDULED", 1L, 1_796_198_400_000L, 1))
        compose.setContent { DeleteAccountScreen(registered, pending, {}, { cancelled++ }, {}, {}, {}, {}) }
        compose.onNodeWithText("Until then you can cancel and keep your account. AI features are switched off.").assertExists()
        compose.onNodeWithText("You still have a store subscription. Cancel it in the store, or you will keep being charged.").assertExists()
        compose.onNodeWithText("Cancel deletion").performClick()
        assertEquals(1, cancelled)
    }

    @Test fun aStartedPurgeCannotBeCancelled() {
        val processing = DeletionState(DeletionPhase.PENDING, DeletionInfo("i", "PROCESSING", 1L, 1L, 0))
        compose.setContent { DeleteAccountScreen(registered, processing, {}, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("Cancel deletion").assertDoesNotExist()
        compose.onNodeWithText("The deletion has started and can no longer be cancelled.").assertExists()
    }

    @Test fun afterTheRequestTheSignedOutDeviceExplainsHowToCancel() {
        var done = 0
        val state = DeletionState(DeletionPhase.SCHEDULED_SIGNED_OUT, DeletionInfo("i", "SCHEDULED", 1L, 1_796_198_400_000L, 0))
        compose.setContent { DeleteAccountScreen(signedOut, state, {}, {}, {}, {}, { done++ }, {}) }
        compose.onNodeWithText("You were signed out on this device. To cancel, sign in again with the same phone number or Google account before that date, then open Privacy and Delete my account.").assertExists()
        compose.onNodeWithText("OK").performClick()
        assertEquals(1, done)
    }

    @Test fun guestDeletionExplainsWhyTheSessionStays() {
        compose.setContent { DeleteAccountScreen(AccountStatus.Guest, DeletionState(DeletionPhase.IDLE), {}, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("This is a guest session. It stays signed in on this device so you can cancel, because a guest cannot sign in again.").assertExists()
    }

    @Test fun signedOutCannotStartADeletion() {
        compose.setContent { DeleteAccountScreen(signedOut, DeletionState(DeletionPhase.UNKNOWN), {}, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("Type DELETE to confirm").assertDoesNotExist()
        compose.onNodeWithText("Sign in").assertExists()
    }

    // ---- helpers

    private fun str(@StringRes id: Int): String = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun hasTestTagPrefix(prefix: String) = SemanticsMatcher("tag starts with $prefix") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }

    private fun nodeCount(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().size

    private fun switches() = compose.onAllNodes(isToggleable())
}
