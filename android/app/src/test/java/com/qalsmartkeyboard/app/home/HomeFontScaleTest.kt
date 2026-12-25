package com.qalsmartkeyboard.app.home

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.a11y.sweepAt200
import com.qalsmartkeyboard.app.creative.CreateScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** U5.7: Home (ready and every "needs" state) and Create at 200% font size: rows grow, nothing is cut. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp", application = Application::class)
class HomeFontScaleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun state(status: HomeStatus, plan: HomePlan = HomePlan.FREE, signedIn: Boolean = false, ai: HomeAiCard? = HomeAiCard(AiAllowance(18, 20), showGetPro = true)) = HomeUiState(
        firstName = if (signedIn) "Selamawit" else null, signedIn = signedIn, plan = plan, status = status,
        activeLanguageNames = listOf("አማርኛ", "English", "Afaan Oromoo"), missingPackNames = listOf("English"),
        tiles = HomeTiles.of(3, "Classic Light", 128, 12), ai = ai, tip = R.string.home_tip_fidel,
    )

    @Test fun homeFitsInEveryStateAndCreateFits() {
        val states = buildList {
            add("ready" to state(HomeStatus.Ready(listOf("am", "en", "om"))))
            add("ready, signed in, no AI card" to state(HomeStatus.Ready(listOf("am")), signedIn = true, ai = null))
            for (issue in HomeIssue.entries) add("needs $issue" to state(HomeStatus.Needs(issue)))
        }
        compose.sweepAt200("Home and Create", states.map { it.first to (it.second as HomeUiState?) } + listOf("Create" to null)) { s ->
            if (s == null) CreateScreen(onOpen = {}) else HomeScreen(s, HomeActions())
        }
    }
}
