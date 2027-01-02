package com.qalsmartkeyboard.app.home

import android.app.Application
import android.provider.Settings
import com.qalsmartkeyboard.app.navigation.AppDestination
import com.qalsmartkeyboard.app.navigation.AppTab
import com.qalsmartkeyboard.app.settings.SettingsPage
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.ai.AiPeriod
import com.qalsmartkeyboard.ime.ai.AiQuotaHint
import com.qalsmartkeyboard.ime.ai.AiTaskKind
import com.qalsmartkeyboard.ime.voice.VoiceIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Home dashboard's decisions (U3.3): the status card's one issue at a time in priority order, the Fix actions (the
 * Android intents and targets), the tiles and where they lead, the AI card for Free, Premium and unknown plans.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeModelTest {
    private val allPacks = setOf("am-dictionary.pack", "ti-dictionary.pack", "om-dictionary.pack", "en-dictionary.pack")

    private fun facts(
        enabled: Boolean = true,
        selected: Boolean = true,
        languages: List<String> = listOf("am", "en", "om"),
        packs: Set<String>? = allPacks,
        voice: Boolean = true,
        mic: Boolean = true,
        asked: Boolean = true,
    ) = HomeFacts(enabled, selected, languages, packs, voice, mic, asked)

    // --- status detection -------------------------------------------------------------------------------------------

    @Test fun everythingInOrderIsReadyWithTheActiveLanguages() {
        assertEquals(HomeStatus.Ready(listOf("am", "en", "om")), HomeStatusModel.of(facts()))
    }

    @Test fun notEnabledIsReported() {
        assertEquals(HomeStatus.Needs(HomeIssue.NOT_ENABLED), HomeStatusModel.of(facts(enabled = false, selected = false)))
    }

    @Test fun enabledButNotSelectedIsReported() {
        assertEquals(HomeStatus.Needs(HomeIssue.NOT_SELECTED), HomeStatusModel.of(facts(selected = false)))
    }

    @Test fun aMissingLanguagePackNamesTheLanguages() {
        val status = HomeStatusModel.of(facts(packs = setOf("am-dictionary.pack", "ti-dictionary.pack")))
        assertEquals(HomeStatus.Needs(HomeIssue.LANGUAGE_PACK_MISSING, listOf("en", "om")), status)
    }

    @Test fun arabicNeedsNoPackAndAPackOfADisabledLanguageIsNotMissing() {
        assertEquals(HomeStatus.Ready(listOf("ar", "am")), HomeStatusModel.of(facts(languages = listOf("ar", "am"), packs = setOf("am-dictionary.pack"))))
        assertTrue(HomeStatusModel.of(facts(languages = listOf("am"), packs = setOf("am-dictionary.pack"))) is HomeStatus.Ready)
    }

    @Test fun packsNotReadYetReportNothing() {
        assertTrue(HomeStatusModel.of(facts(packs = null)) is HomeStatus.Ready)
    }

    @Test fun microphoneNotAllowedIsReportedOnlyWhenVoiceTypingIsOn() {
        assertEquals(HomeStatus.Needs(HomeIssue.MIC_PERMISSION), HomeStatusModel.of(facts(mic = false)))
        assertTrue(HomeStatusModel.of(facts(mic = false, voice = false)) is HomeStatus.Ready)
    }

    @Test fun noMicrophoneWarningBeforeTheKeyboardsMicEverAsked() {
        assertTrue(HomeStatusModel.of(facts(mic = false, asked = false)) is HomeStatus.Ready)
    }

    @Test fun microphoneWarningAfterAnAttemptWhileDeniedAndNoneOnceGranted() {
        assertEquals(HomeStatus.Needs(HomeIssue.MIC_PERMISSION), HomeStatusModel.of(facts(mic = false, asked = true)))
        assertTrue(HomeStatusModel.of(facts(mic = true, asked = true)) is HomeStatus.Ready)
    }

    @Test fun microphoneIsNotAskedForWhenNoActiveLanguageHasVoice() {
        assertTrue(HomeStatusModel.of(facts(languages = emptyList(), mic = false)) is HomeStatus.Ready)
    }

    @Test fun issuesComeOneAtATimeInPriorityOrder() {
        val everythingWrong = facts(enabled = false, selected = false, packs = emptySet(), mic = false)
        assertEquals(HomeIssue.NOT_ENABLED, (HomeStatusModel.of(everythingWrong) as HomeStatus.Needs).issue)
        assertEquals(HomeIssue.NOT_SELECTED, (HomeStatusModel.of(everythingWrong.copy(imeEnabled = true)) as HomeStatus.Needs).issue)
        assertEquals(HomeIssue.LANGUAGE_PACK_MISSING, (HomeStatusModel.of(everythingWrong.copy(imeEnabled = true, imeSelected = true)) as HomeStatus.Needs).issue)
        assertEquals(HomeIssue.MIC_PERMISSION, (HomeStatusModel.of(everythingWrong.copy(imeEnabled = true, imeSelected = true, packFiles = allPacks)) as HomeStatus.Needs).issue)
    }

    // --- the Fix actions --------------------------------------------------------------------------------------------

    @Test fun fixForNotEnabledOpensAndroidsKeyboardSettings() {
        val action = HomeFixes.of(HomeIssue.NOT_ENABLED, "com.zekeysmartkeyboard.app") as HomeFixAction.StartActivity
        assertEquals(Settings.ACTION_INPUT_METHOD_SETTINGS, action.intent.action)
        assertEquals(Settings.ACTION_SETTINGS, action.fallback?.action)
    }

    @Test fun fixForNotSelectedShowsTheKeyboardPicker() {
        assertEquals(HomeFixAction.ShowKeyboardPicker, HomeFixes.of(HomeIssue.NOT_SELECTED, "com.zekeysmartkeyboard.app"))
    }

    @Test fun fixForAMissingPackOpensTheLanguagesPage() {
        val action = HomeFixes.of(HomeIssue.LANGUAGE_PACK_MISSING, "com.zekeysmartkeyboard.app") as HomeFixAction.Open
        assertEquals(AppDestination.SettingsPageRoute(SettingsPage.LANGUAGES), action.destination)
    }

    @Test fun fixForTheMicrophoneOpensTheAppsPermissionScreenInOurPackageOnly() {
        val action = HomeFixes.of(HomeIssue.MIC_PERMISSION, "com.zekeysmartkeyboard.app") as HomeFixAction.StartActivity
        assertEquals(VoiceIntents.ACTION_VOICE_PERMISSION, action.intent.action)
        assertEquals("com.zekeysmartkeyboard.app", action.intent.`package`)
    }

    // --- tiles ------------------------------------------------------------------------------------------------------

    @Test fun tilesCarryCountsAndLeadToTheirScreens() {
        val tiles = HomeTiles.of(activeLanguages = 3, themeName = "Classic Light", dictionaryWords = 128, vaultLogins = 12)
        assertEquals(listOf(HomeTileKind.LANGUAGES, HomeTileKind.THEMES, HomeTileKind.DICTIONARY, HomeTileKind.PASSWORDS), tiles.map { it.kind })
        assertEquals(3, tiles[0].count)
        assertEquals("Classic Light", tiles[1].text)
        assertEquals(128, tiles[2].count)
        assertEquals(12, tiles[3].count)
        assertEquals(HomeTarget.Open(AppDestination.SettingsPageRoute(SettingsPage.LANGUAGES)), tiles[0].target)
        assertEquals(HomeTarget.Tab(AppTab.THEMES), tiles[1].target)
        assertEquals(HomeTarget.Open(AppDestination.SettingsPageRoute(SettingsPage.DICTIONARY)), tiles[2].target)
        assertEquals(HomeTarget.Open(AppDestination.PasswordManager()), tiles[3].target)
    }

    @Test fun aLockedVaultAndAnUnloadedDictionaryShowNoCount() {
        val tiles = HomeTiles.of(2, "System", dictionaryWords = null, vaultLogins = null)
        assertNull(tiles[2].count)
        assertNull(tiles[3].count)
        assertEquals(2, tiles[0].count)
    }

    // --- the AI card ------------------------------------------------------------------------------------------------

    private fun daily(remaining: Int?, limit: Int?) = AiQuotaHint(remaining, limit, AiPeriod.DAILY, null)

    private fun availability(rank: Int?, quota: Map<AiTaskKind, AiQuotaHint> = emptyMap(), label: String? = null) =
        AiAvailability(planRank = rank, quota = quota, planLabel = label)

    @Test fun freePlanShowsTheAllowanceAndGetPro() {
        val card = HomeAi.card(availability(0, mapOf(AiTaskKind.REWRITE to daily(18, 20))), signedIn = true)
        assertEquals(HomeAiCard(AiAllowance(18, 20), showGetPro = true), card)
    }

    @Test fun premiumHidesGetPro() {
        val card = HomeAi.card(availability(2, mapOf(AiTaskKind.REWRITE to daily(90, 100)), label = "Premium"), signedIn = true)
        assertEquals(HomeAiCard(AiAllowance(90, 100), showGetPro = false), card)
        assertEquals(HomePlan.PREMIUM, HomeAi.plan(availability(2), signedIn = true))
    }

    @Test fun signedOutIsFreeWithANeutralCard() {
        assertEquals(HomePlan.FREE, HomeAi.plan(null, signedIn = false))
        assertEquals(HomeAiCard(null, showGetPro = true), HomeAi.card(null, signedIn = false))
    }

    @Test fun signedInWithNoAnswerYetHidesTheCardAndNeverUpsells() {
        assertEquals(HomePlan.UNKNOWN, HomeAi.plan(null, signedIn = true))
        assertNull(HomeAi.card(null, signedIn = true))
        assertNull(HomeAi.card(availability(null), signedIn = true))
    }

    @Test fun unknownPlanWithAFigureShowsItWithoutGetPro() {
        val card = HomeAi.card(availability(null, mapOf(AiTaskKind.CHAT to daily(3, 5))), signedIn = true)
        assertEquals(HomeAiCard(AiAllowance(3, 5), showGetPro = false), card)
    }

    @Test fun theAllowanceIsTheLargestDailyFigureAndOnlyDailyOnes() {
        val quota = mapOf(
            AiTaskKind.TRANSLATE to daily(4, 10),
            AiTaskKind.REWRITE to daily(18, 20),
            AiTaskKind.EXPLAIN to AiQuotaHint(50, 100, AiPeriod.MONTHLY, null),
            AiTaskKind.CHAT to daily(null, 30),
        )
        assertEquals(AiAllowance(18, 20), HomeAi.allowance(quota))
        assertNull(HomeAi.allowance(mapOf(AiTaskKind.EXPLAIN to AiQuotaHint(50, 100, AiPeriod.MONTHLY, null))))
        assertNull(HomeAi.allowance(emptyMap()))
    }

    @Test fun anAllowanceNeverReadsAboveItsLimitOrBelowZero() {
        assertEquals(AiAllowance(20, 20), HomeAi.allowance(mapOf(AiTaskKind.REWRITE to daily(25, 20))))
        assertEquals(AiAllowance(0, 20), HomeAi.allowance(mapOf(AiTaskKind.REWRITE to daily(-1, 20))))
    }

    // --- the rest ---------------------------------------------------------------------------------------------------

    @Test fun theTipRotatesByTheDayAndStaysInTheSet() {
        assertEquals(HomeTips.TIPS.size, HomeTips.TIPS.toSet().size)
        assertEquals(HomeTips.TIPS[0], HomeTips.of(0))
        assertEquals(HomeTips.TIPS[1], HomeTips.of(1))
        assertEquals(HomeTips.TIPS[0], HomeTips.of(HomeTips.TIPS.size))
        assertTrue(HomeTips.of(366) in HomeTips.TIPS)
    }

    @Test fun theAvatarShowsTheFirstLetterOrNothingWithoutAName() {
        assertEquals("S", avatarInitial("selam"))
        assertEquals("አ", avatarInitial("  አበበ"))
        assertNull(avatarInitial(null))
        assertNull(avatarInitial("   "))
    }

    @Test fun theUiStateIsAssembledFromTheInputs() {
        val inputs = HomeInputs(
            facts = facts(), registered = true, hasSession = true,
            availability = availability(0, mapOf(AiTaskKind.REWRITE to daily(18, 20))),
            themeName = "Classic Light", dictionaryWords = 128, vaultLogins = null, dayOfYear = 0,
        )
        val state = HomeUiStates.of(inputs) { it.uppercase() }
        assertEquals(listOf("AM", "EN", "OM"), state.activeLanguageNames)
        assertEquals(HomePlan.FREE, state.plan)
        assertTrue(state.signedIn)
        assertEquals(3, state.tiles[0].count)
        assertNull(state.tiles[3].count)
        assertFalse(state.ai == null)
        assertEquals(HomeTips.of(0), state.tip)
    }
}
