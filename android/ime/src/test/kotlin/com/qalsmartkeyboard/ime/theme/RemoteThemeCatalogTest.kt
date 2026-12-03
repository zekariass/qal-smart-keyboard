package com.qalsmartkeyboard.ime.theme

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteThemeCatalogTest {
    @After fun clearRemote() = RemoteThemeCatalog.clear()

    @Test fun aValidBackendManifestBecomesAKeyboardTheme() {
        val theme = RemoteThemeParser.parse(
            "remote_reward", "Remote Reward", "REWARDED_AD", manifest(),
            rewardPermanent = false, rewardDurationSeconds = 3600, rewardEnabled = true, premiumAccessEnabled = true,
        )
        assertEquals("remote_reward", theme?.id)
        assertEquals("Remote Reward", theme?.name)
        assertEquals(ThemeTier.REWARDED_AD, theme?.tier)
        assertTrue(theme?.isRewardedAd == true)
        assertFalse(theme?.rewardPermanent ?: true)
        assertEquals(3600, theme?.rewardDurationSeconds)
        assertTrue(theme?.rewardEnabled == true)
        assertTrue(theme?.premiumAccessEnabled == true)
        assertEquals(0xFF112233.toInt(), theme?.bgTop)
        assertEquals(0xFFE0E0E0.toInt(), theme?.keyText)
    }

    @Test fun invalidOrExecutableLookingManifestsAreRejectedAsData() {
        assertNull(RemoteThemeParser.parse("bad", "Bad", "REWARDED_AD", "{}"))
        assertNull(RemoteThemeParser.parse("bad", "Bad", "REWARDED_AD", manifest().replace("\"schemaVersion\":1", "\"schemaVersion\":2")))
        assertNull(RemoteThemeParser.parse("bad", "Bad", "REWARDED_AD", manifest().replace("FF112233", "javascript:evil")))
        assertNull(RemoteThemeParser.parse("bad", "Bad", "REWARDED_AD", manifest().replace("\"cornerRadiusDp\":7", "\"cornerRadiusDp\":25")))
        assertNull(RemoteThemeParser.parse("bad", "Bad", "OWNER_DATA", manifest()))
    }

    @Test fun remoteThemesOverrideBundledIdsAndNotifyListeners() {
        val replacement = RemoteThemeParser.parse("classic_light", "Backend Classic", "FREE", manifest())!!
        var notified = 0
        val handle = RemoteThemeCatalog.addListener { notified++ }
        RemoteThemeCatalog.replace(listOf(replacement))
        assertSame(replacement, RemoteThemeCatalog.find("classic_light"))
        assertEquals("Backend Classic", (RemoteThemeCatalog.find("classic_light") ?: error("missing")).name)
        assertEquals(1, notified)
        handle.close()
        RemoteThemeCatalog.replace(emptyList())
        assertEquals(1, notified)
    }

    @Test fun resolverFallsBackUntilTheRewardedEntitlementIsCached() {
        val rewarded = RemoteThemeParser.parse("remote_reward", "Remote Reward", "REWARDED_AD", manifest())!!
        RemoteThemeCatalog.replace(listOf(rewarded))
        val denied = object : ThemeAccess {
            override val premium = PremiumThemeAccess.ALLOWED
            override fun rewardedThemeAllowed(themeId: String) = false
            override fun addListener(listener: () -> Unit) = AutoCloseable { }
        }
        val locked = ThemeResolver.resolve("remote_reward", false, denied.premium, denied)
        assertTrue(locked.lockedFallback)
        assertSame(ThemeCatalog.classicDark, locked.theme)
        val allowed = object : ThemeAccess {
            override val premium = PremiumThemeAccess.ALLOWED
            override fun rewardedThemeAllowed(themeId: String) = themeId == "remote_reward"
            override fun addListener(listener: () -> Unit) = AutoCloseable { }
        }
        assertSame(rewarded, ThemeResolver.resolve("remote_reward", false, allowed.premium, allowed).theme)
    }


    @Test fun premiumAccessCanSatisfyARewardedThemeOnlyWhenTheBackendAllowsIt() {
        val allowedByPremium = RemoteThemeParser.parse(
            "remote_reward", "Remote Reward", "REWARDED_AD", manifest(), premiumAccessEnabled = true,
        )!!
        RemoteThemeCatalog.replace(listOf(allowedByPremium))
        val premiumWithoutEntitlement = object : ThemeAccess {
            override val premium = PremiumThemeAccess.ALLOWED
            override fun rewardedThemeAllowed(themeId: String) = false
            override fun addListener(listener: () -> Unit) = AutoCloseable { }
        }
        assertSame(allowedByPremium, ThemeResolver.resolve("remote_reward", false, premiumWithoutEntitlement.premium, premiumWithoutEntitlement).theme)

        val noPremiumBypass = RemoteThemeParser.parse("remote_reward", "Remote Reward", "REWARDED_AD", manifest())!!
        RemoteThemeCatalog.replace(listOf(noPremiumBypass))
        assertTrue(ThemeResolver.resolve("remote_reward", false, premiumWithoutEntitlement.premium, premiumWithoutEntitlement).lockedFallback)
    }

    private fun manifest(): String = """
        {"schemaVersion":1,"tokens":{
          "isLight":false,"bgTop":"FF112233","bgBottom":"FF102030","key":"FF334455","special":"FF223344","pressed":"FF556677",
          "accent":"FF778899","onAccent":"FFFFFFFF","accentText":"FF778899","keyText":"FFE0E0E0","specialText":"FFE0E0E0",
          "hintText":"FFAAAAAA","border":"00000000","borderWidthDp":0,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":7,
          "stripBg":"FF112233","stripText":"FFE0E0E0","stripDivider":"FF223344","warn":"FFFFAA00","popupBg":"FF334455",
          "popupText":"FFFFFFFF","popupBorder":"FF556677"
        }}
    """.trimIndent()
}
