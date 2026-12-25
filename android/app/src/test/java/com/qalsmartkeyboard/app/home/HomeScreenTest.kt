package com.qalsmartkeyboard.app.home

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.context
import com.qalsmartkeyboard.app.ui.components.showThemed
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Home dashboard drawn from a decided [HomeUiState] (U3.3): sections, texts, and what each control reports. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp", application = Application::class)
class HomeScreenTest {
    @get:Rule val compose = createComposeRule()

    /** The meter is one progress node whose state reads "18 of 20" (its texts are cleared from the merged tree). */
    private fun hasState(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    private fun string(id: Int, vararg args: Any) = context().getString(id, *args)

    private fun state(
        status: HomeStatus = HomeStatus.Ready(listOf("am", "en", "om")),
        plan: HomePlan = HomePlan.FREE,
        ai: HomeAiCard? = HomeAiCard(AiAllowance(18, 20), showGetPro = true),
        firstName: String? = null,
        signedIn: Boolean = false,
        vaultLogins: Int? = 12,
        planLabel: String? = null,
    ) = HomeUiState(
        firstName = firstName,
        signedIn = signedIn,
        plan = plan,
        planLabel = planLabel,
        status = status,
        activeLanguageNames = listOf("አማርኛ", "English", "Afaan Oromoo"),
        missingPackNames = listOf("English"),
        tiles = HomeTiles.of(3, "Classic Light", 128, vaultLogins),
        ai = ai,
        tip = R.string.home_tip_fidel,
    )

    @Test fun readyStateShowsTheGreetingThePlanTheLanguagesTheTilesTheAiCardAndATip() {
        compose.showThemed { HomeScreen(state(), HomeActions()) }
        compose.onNode(hasText("ሰላም")).assertIsDisplayed()
        compose.onNode(hasText("Free plan")).assertIsDisplayed()
        compose.onNodeWithTag(HOME_STATUS_TAG).assertIsDisplayed()
        compose.onNode(hasText("Zekey is your keyboard")).assertIsDisplayed()
        compose.onNode(hasText("አማርኛ · English · Afaan Oromoo")).assertIsDisplayed()
        compose.onNodeWithTag(HOME_TRY_FIELD_TAG).assertIsDisplayed()
        compose.onNode(hasText("3 active")).assertExists()
        compose.onNode(hasText("Classic Light")).assertExists()
        compose.onNode(hasText("128 words")).assertExists()
        compose.onNode(hasText("12 logins")).assertExists()
        compose.onNodeWithTag(HOME_AI_CARD_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(HOME_TIP_TAG).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(string(R.string.home_tip_format, string(R.string.home_tip_fidel)))).assertExists()
        compose.onAllNodesWithTag(HOME_STATUS_TAG).assertCountEquals(1)
    }

    // ---------------------------------------------------------------- the plan's name (U-R3: the server names it)

    @Test fun aFreePlanShowsTheServersLabel() {
        compose.showThemed { HomeScreen(state(plan = HomePlan.FREE, planLabel = "Basic"), HomeActions()) }
        compose.onNode(hasText("Basic")).assertIsDisplayed()
        compose.onAllNodes(hasText("Free plan")).assertCountEquals(0)
    }

    @Test fun aPaidPlanShowsTheServersLabel() {
        compose.showThemed { HomeScreen(state(plan = HomePlan.PREMIUM, planLabel = "Zekey Plus"), HomeActions()) }
        compose.onNode(hasText("Zekey Plus")).assertIsDisplayed()
        compose.onAllNodes(hasText("Premium")).assertCountEquals(0)
    }

    @Test fun withoutAServerLabelTheGenericWordsShow() {
        compose.showThemed { HomeScreen(state(plan = HomePlan.FREE, planLabel = "  "), HomeActions()) }
        compose.onNode(hasText("Free plan")).assertIsDisplayed()
    }

    @Test fun anUnknownPlanWithoutALabelShowsNoPlanLine() {
        compose.showThemed { HomeScreen(state(plan = HomePlan.UNKNOWN), HomeActions()) }
        compose.onAllNodes(hasText("Free plan")).assertCountEquals(0)
        compose.onAllNodes(hasText("Premium")).assertCountEquals(0)
    }

    @Test fun theGreetingCarriesTheFirstNameAndTheAvatarItsInitial() {
        compose.showThemed { HomeScreen(state(firstName = "Selam", signedIn = true), HomeActions()) }
        compose.onNode(hasText("ሰላም, Selam")).assertIsDisplayed()
        compose.onNode(hasText("S")).assertIsDisplayed()
    }

    @Test fun theAvatarOpensTheAccountOrSignIn() {
        var taps = 0
        compose.showThemed { HomeScreen(state(), HomeActions(onAvatar = { taps++ })) }
        compose.onNodeWithTag(HOME_AVATAR_TAG).performClick()
        assertEquals(1, taps)
    }

    @Test fun aWarningShowsOneIssueWithAFixButtonThatReportsIt() {
        val fixed = mutableListOf<HomeIssue>()
        compose.showThemed {
            HomeScreen(state(status = HomeStatus.Needs(HomeIssue.NOT_ENABLED)), HomeActions(onFix = { fixed += it }))
        }
        compose.onNode(hasText("Zekey is not turned on")).assertIsDisplayed()
        compose.onNode(hasText("Fix") and hasClickAction()).performClick()
        assertEquals(listOf(HomeIssue.NOT_ENABLED), fixed)
    }

    @Test fun missingPackIssueNamesTheLanguage() {
        compose.showThemed { HomeScreen(state(status = HomeStatus.Needs(HomeIssue.LANGUAGE_PACK_MISSING, listOf("en"))), HomeActions()) }
        compose.onNode(hasText(string(R.string.home_status_pack_title))).assertIsDisplayed()
        compose.onNode(hasText(string(R.string.home_status_pack_body, "English"))).assertIsDisplayed()
    }

    @Test fun microphoneIssueIsShownWithItsFix() {
        compose.showThemed { HomeScreen(state(status = HomeStatus.Needs(HomeIssue.MIC_PERMISSION)), HomeActions()) }
        compose.onNode(hasText(string(R.string.home_status_mic_title))).assertIsDisplayed()
        compose.onNode(hasText("Fix") and hasClickAction()).assertExists()
    }

    @Test fun notSelectedIssueIsShownWithItsFix() {
        compose.showThemed { HomeScreen(state(status = HomeStatus.Needs(HomeIssue.NOT_SELECTED)), HomeActions()) }
        compose.onNode(hasText(string(R.string.home_status_not_selected_title))).assertIsDisplayed()
        compose.onNode(hasText("Fix") and hasClickAction()).assertExists()
    }

    @Test fun readyStateHasNoFixButton() {
        compose.showThemed { HomeScreen(state(), HomeActions()) }
        compose.onAllNodes(hasText("Fix")).assertCountEquals(0)
    }

    @Test fun eachTileReportsItselfWhenTapped() {
        val tapped = mutableListOf<HomeTileKind>()
        compose.showThemed { HomeScreen(state(), HomeActions(onTile = { tapped += it.kind })) }
        for (kind in HomeTileKind.entries) compose.onNodeWithTag(homeTileTag(kind)).performScrollTo().performClick()
        assertEquals(HomeTileKind.entries.toList(), tapped)
    }

    @Test fun aLockedVaultShowsNoCountOnThePasswordsTile() {
        compose.showThemed { HomeScreen(state(vaultLogins = null), HomeActions()) }
        compose.onNodeWithTag(homeTileTag(HomeTileKind.PASSWORDS)).assertExists()
        compose.onAllNodes(hasText("logins", substring = true)).assertCountEquals(0)
        compose.onAllNodes(hasText("login", substring = true)).assertCountEquals(0)
    }

    @Test fun freeUsersSeeTheMeterAndGetProWhichOpensThePlans() {
        var pro = 0
        compose.showThemed { HomeScreen(state(), HomeActions(onGetPro = { pro++ })) }
        compose.onNodeWithTag(HOME_AI_CARD_TAG).performScrollTo()
        compose.onNode(hasState("18 of 20")).assertExists()
        compose.onNodeWithTag(HOME_GET_PRO_TAG).performScrollTo().performClick()
        assertEquals(1, pro)
    }

    @Test fun premiumUsersSeeTheMeterWithoutGetPro() {
        compose.showThemed { HomeScreen(state(plan = HomePlan.PREMIUM, ai = HomeAiCard(AiAllowance(90, 100), showGetPro = false)), HomeActions()) }
        compose.onNodeWithTag(HOME_AI_CARD_TAG).performScrollTo().assertIsDisplayed()
        compose.onNode(hasState("90 of 100")).assertExists()
        compose.onAllNodesWithTag(HOME_GET_PRO_TAG).assertCountEquals(0)
    }

    @Test fun withoutDataTheCardIsHiddenOrNeutral() {
        compose.showThemed { HomeScreen(state(plan = HomePlan.UNKNOWN, ai = null), HomeActions()) }
        compose.onAllNodesWithTag(HOME_AI_CARD_TAG).assertCountEquals(0)
    }

    @Test fun theNeutralCardHasNoMeterButKeepsGetPro() {
        compose.showThemed { HomeScreen(state(ai = HomeAiCard(null, showGetPro = true)), HomeActions()) }
        compose.onNodeWithTag(HOME_AI_CARD_TAG).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(string(R.string.home_ai_neutral))).assertExists()
        compose.onNodeWithTag(HOME_GET_PRO_TAG).assertExists()
    }

    @Test fun theTryFieldTakesText() {
        compose.showThemed { HomeScreen(state(), HomeActions()) }
        compose.onNodeWithTag(HOME_TRY_FIELD_TAG).performTextInput("selam")
        compose.onNode(hasText("selam")).assertExists()
    }

    @Test fun darkThemeDrawsTheSameDashboard() {
        compose.showThemed(dark = true) { HomeScreen(state(status = HomeStatus.Needs(HomeIssue.NOT_SELECTED)), HomeActions()) }
        compose.onNodeWithTag(HOME_STATUS_TAG).assertIsDisplayed()
    }

    @Test fun theDashboardLaysOutAt200PercentFontScale() {
        compose.showThemed(fontScale = 2f) { HomeScreen(state(status = HomeStatus.Needs(HomeIssue.NOT_ENABLED)), HomeActions()) }
        compose.onNode(hasText("Fix") and hasClickAction()).assertExists()
        compose.onNodeWithTag(HomeTileKind.PASSWORDS.let(::homeTileTag)).performScrollTo().assertIsDisplayed()
    }
}
