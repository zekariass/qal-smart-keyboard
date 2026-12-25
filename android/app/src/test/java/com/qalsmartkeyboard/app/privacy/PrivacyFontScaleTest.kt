package com.qalsmartkeyboard.app.privacy

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import com.qalsmartkeyboard.app.a11y.sweepAt200
import com.qalsmartkeyboard.app.auth.AccountStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** U5.7: Privacy & data (dashboard, history, export, delete, consent history) at 200% font size. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp")
class PrivacyFontScaleTest {
    @get:Rule val compose = createComposeRule()

    private val registered = AccountStatus.Registered
    private val signedOut = AccountStatus.SignedOut(null)

    private fun granted(code: String, on: Boolean) = ConsentRecord(code, "1", on, 1_795_000_000_000L)

    @Test fun everyPrivacyScreenFits() {
        val all = ConsentsState(loaded = true, current = ConsentCatalog.all.associate { it.code to granted(it.code, true) })
        val export = DataExportInfo("e", ExportStatus.READY, 1_795_000_000_000L, 1L, 1_795_593_780_000L)
        val pending = DeletionState(DeletionPhase.PENDING, DeletionInfo("i", "SCHEDULED", 1L, 1_796_198_400_000L, 1))
        val screens: List<Pair<String, @Composable () -> Unit>> = listOf(
            "dashboard (registered)" to {
                PrivacyDashboardScreen(registered, all, DeletionState(), true, {}, {}, {}, crashReportsOn = true, onCrashReports = {}, onSet = { _, _ -> }, onDismissWithdrawn = {}, syncCard = {})
            },
            "dashboard (signed out)" to {
                PrivacyDashboardScreen(signedOut, ConsentsState(), DeletionState(), false, {}, {}, {}, crashReportsOn = true, onCrashReports = {}, onSet = { _, _ -> }, onDismissWithdrawn = {}, syncCard = {})
            },
            "AI history (plan without history)" to {
                HistoryScreen(registered, HistoryState(loaded = true, enabled = true, consentGranted = true, plan = PlanInfo("Free", false)), {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
            },
            "AI history (empty)" to { HistoryScreen(registered, HistoryState(loaded = true, retentionDays = 30), {}, {}, {}, {}, {}, {}, {}, {}, {}, {}) },
            "Download my data" to { ExportScreen(registered, ExportState(), {}, {}, {}, {}) },
            "Download my data (ready)" to { ExportScreen(registered, ExportState(ExportPhase.READY, export), {}, {}, {}, {}) },
            "Delete account" to { DeleteAccountScreen(registered, DeletionState(DeletionPhase.IDLE), {}, {}, {}, {}, {}, {}) },
            "Delete account (pending)" to { DeleteAccountScreen(registered, pending, {}, {}, {}, {}, {}, {}) },
            "Delete account (guest)" to { DeleteAccountScreen(AccountStatus.Guest, DeletionState(DeletionPhase.IDLE), {}, {}, {}, {}, {}, {}) },
            "Consent history" to {
                ConsentHistoryScreen(ConsentsState(historyLoaded = true, history = listOf(granted("ANALYTICS", true), granted("ANALYTICS", false)), historyNext = "c"), {}, {})
            },
        )
        compose.sweepAt200("Privacy & data", screens) { it() }
    }
}
