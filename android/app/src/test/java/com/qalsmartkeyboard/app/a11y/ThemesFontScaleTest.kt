package com.qalsmartkeyboard.app.a11y

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import com.qalsmartkeyboard.app.monetization.RewardedThemeState
import com.qalsmartkeyboard.app.themes.ThemesScreen
import com.qalsmartkeyboard.ime.theme.PremiumThemeAccess
import com.qalsmartkeyboard.ime.theme.RemoteThemeCatalog
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** U5.7: the Themes tab and its apply sheet (ad, loading, errors, Premium) at 200% font size. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h3000dp", application = Application::class)
class ThemesFontScaleTest {
    @get:Rule val compose = createComposeRule()

    @After fun clearRemoteThemes() = RemoteThemeCatalog.clear()

    private class Case(val applied: String = "system", val preview: String? = null, val access: PremiumThemeAccess = PremiumThemeAccess.NOT_ON_PLAN, val reward: RewardedThemeState? = null)

    @Test fun theGridAndTheApplySheetFit() {
        compose.sweepAt200(
            "Themes",
            listOf(
                "grid" to Case(),
                "grid (Premium)" to Case(applied = "aurora", access = PremiumThemeAccess.ALLOWED),
                "sheet (ad)" to Case(preview = "aurora"),
                "sheet (loading)" to Case(preview = "aurora", reward = RewardedThemeState(busy = true, message = "AD_LOADING")),
                "sheet (ad unavailable)" to Case(preview = "aurora", reward = RewardedThemeState(error = "AD_UNAVAILABLE")),
                "sheet (closed early)" to Case(preview = "aurora", reward = RewardedThemeState(error = "AD_CLOSED_EARLY")),
                "sheet (Premium)" to Case(preview = "aurora", access = PremiumThemeAccess.ALLOWED),
                "sheet (free theme)" to Case(preview = "classic_dark"),
            ),
        ) { c ->
            ThemesScreen(
                appliedId = c.applied, previewId = c.preview, access = c.access, systemDark = false,
                onPreview = {}, onClosePreview = {}, onApply = {}, onBack = null, rewardedState = c.reward, onWatchAd = {},
                onPremium = {}, onEditCustom = {},
            )
        }
    }
}
