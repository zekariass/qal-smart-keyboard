package com.qalsmartkeyboard.app.a11y

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import com.qalsmartkeyboard.app.auth.OtpChallengeInfo
import com.qalsmartkeyboard.app.auth.AccountLinks
import com.qalsmartkeyboard.app.auth.AccountSection
import com.qalsmartkeyboard.app.auth.AccountStatus
import com.qalsmartkeyboard.app.auth.Busy
import com.qalsmartkeyboard.app.auth.EmailMode
import com.qalsmartkeyboard.app.auth.SignInActions
import com.qalsmartkeyboard.app.auth.SignInMessage
import com.qalsmartkeyboard.app.auth.SignInMethod
import com.qalsmartkeyboard.app.auth.SignInPane
import com.qalsmartkeyboard.app.auth.SignInState
import com.qalsmartkeyboard.app.auth.SignInStep
import com.qalsmartkeyboard.app.monetization.RewardedCreditsState
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.ai.AiPeriod
import com.qalsmartkeyboard.ime.ai.AiQuotaHint
import com.qalsmartkeyboard.ime.ai.AiTaskKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/** U5.7: Sign in (every step and a message) and the Account page at 200% font size. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h1200dp", application = Application::class)
class AccountSignInFontScaleTest {
    @get:Rule val compose = createComposeRule()

    private val free = AiAvailability(
        planLabel = "Basic", planRank = 0,
        quota = mapOf(AiTaskKind.REWRITE to AiQuotaHint(18, 20, AiPeriod.DAILY, null)), creditBalance = 40,
    )

    private class Acc(val status: AccountStatus, val availability: AiAvailability? = null, val rewarded: RewardedCreditsState? = null)

    @Test fun theAccountPageFits() {
        compose.sweepAt200(
            "Account",
            listOf(
                "registered" to Acc(AccountStatus.Registered, free, RewardedCreditsState(loading = false, enabled = true, credits = 5, remainingToday = 3, dailyLimit = 5)),
                "guest" to Acc(AccountStatus.Guest, free),
                "signed out" to Acc(AccountStatus.SignedOut(null)),
            ),
        ) { a ->
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AccountSection(
                    a.status, onSignIn = {}, onSignOut = {}, label = "selam.tadesse@mail.com", availability = a.availability,
                    rewarded = a.rewarded, onEarnCredits = {}, links = AccountLinks({}, {}, {}, {}, {}),
                )
            }
        }
    }

    private class Pane(val state: SignInState, val chooser: Boolean = false, val compact: Boolean = false)

    @Test fun signInFitsInEveryStepAndWithMessages() {
        val challenge = OtpChallengeInfo(UUID.randomUUID(), 6, 0, 0)
        val steps = listOf(SignInStep.CODE, SignInStep.EMAIL_CODE, SignInStep.RESET_REQUEST, SignInStep.RESET_CODE).map {
            "step $it" to Pane(SignInState(step = it, challenge = challenge, phoneE164 = "+251911000000", email = "selam.tadesse@mail.com"))
        }
        val messages = listOf(SignInMessage.Offline, SignInMessage.OtpInvalid, SignInMessage.PhoneNotEthiopianMobile, SignInMessage.AccountSuspended, SignInMessage.RateLimited(60), SignInMessage.AccountLocked(600))
            .map { "message $it" to Pane(SignInState(message = it, busy = Busy.PHONE)) }
        compose.sweepAt200(
            "Sign in",
            listOf("chooser" to Pane(SignInState(), chooser = true)) +
                SignInMethod.entries.map { "$it form" to Pane(SignInState(method = it), compact = true) } +
                listOf("create account" to Pane(SignInState(method = SignInMethod.EMAIL, emailMode = EmailMode.CREATE))) + steps + messages,
        ) { p ->
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SignInPane(p.state, SignInActions(), true, true, false, chooser = p.chooser, compactOptions = p.compact)
            }
        }
    }
}
