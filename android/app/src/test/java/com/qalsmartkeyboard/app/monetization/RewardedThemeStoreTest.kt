package com.qalsmartkeyboard.app.monetization

import com.qalsmartkeyboard.data.secure.AesGcmCipher
import com.qalsmartkeyboard.data.secure.EncryptedFileStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
/** Encrypted offline cache of backend-confirmed rewarded theme access. */
class RewardedThemeStoreTest {
    private lateinit var dir: File
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Before fun setUp() { dir = Files.createTempDirectory("qal-rewarded-themes").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    private var user: String? = "user-a"

    private fun store() = RewardedThemeStore(EncryptedFileStore(dir, AesGcmCipher { key })) { user }

    @Test fun permanentAndTemporaryEntitlementsSurviveAProcessRestart() {
        val future = System.currentTimeMillis() + 3_600_000
        store().replace("user-a", listOf<Pair<String, Long?>>("permanent_theme" to null, "temporary_theme" to future))
        val reloaded = store()
        assertTrue(reloaded.isAllowed("permanent_theme"))
        assertTrue(reloaded.isAllowed("temporary_theme"))
        assertFalse(reloaded.isAllowed("other_theme"))
    }

    @Test fun expiredTemporaryAccessDoesNotUnlockTheTheme() {
        store().replace("user-a", listOf<Pair<String, Long?>>("expired_theme" to System.currentTimeMillis() - 1))
        assertFalse(store().isAllowed("expired_theme"))
    }

    @Test fun oneVerifiedRewardCanBeAddedWithoutDroppingOtherCachedAccess() {
        val s = store()
        s.replace("user-a", listOf<Pair<String, Long?>>("first_theme" to null))
        s.put("user-a", "second_theme", System.currentTimeMillis() + 60_000)
        assertTrue(s.isAllowed("first_theme"))
        assertTrue(s.isAllowed("second_theme"))
        assertTrue(store().isAllowed("first_theme"))
        assertTrue(store().isAllowed("second_theme"))
    }

    @Test fun clearWipesMemoryAndDisk() {
        val s = store()
        s.replace("user-a", listOf<Pair<String, Long?>>("theme" to null))
        s.clear()
        assertFalse(s.isAllowed("theme"))
        assertFalse(store().isAllowed("theme"))
    }

    /** A2-10 / A5-04: the cache answers only for the account it was fetched for, also after a restart. */
    @Test fun anotherAccountOrASignOutNeverInheritsTheUnlocks() {
        val s = store()
        s.replace("user-a", listOf<Pair<String, Long?>>("theme" to null))
        user = null
        assertFalse(s.isAllowed("theme"))
        assertFalse(store().isAllowed("theme"))
        user = "user-b"
        assertFalse(s.isAllowed("theme"))
        assertFalse(store().isAllowed("theme"))
        s.replace("user-a", listOf<Pair<String, Long?>>("late_answer" to null)) // arrived after the switch
        assertFalse(s.isAllowed("late_answer"))
        s.put("user-b", "own_theme", null)
        assertTrue(s.isAllowed("own_theme"))
        assertFalse(s.isAllowed("theme"))
    }

    /** A5-04: access that only a premium plan gives is not cached as a permanent unlock. */
    @Test fun premiumDerivedAccessIsNotCached() {
        val rows = ThemeCatalogSync.rewardedRows(
            listOf(
                UserThemeAccess("premium_only", "REWARDED_AD", "PREMIUM_SUBSCRIPTION", null),
                UserThemeAccess("unlocked", "REWARDED_AD", "REWARDED_AD", null),
                UserThemeAccess("temporary", "REWARDED_AD", "REWARDED_AD", "2027-01-01T00:00:00Z"),
                UserThemeAccess("unreadable", "REWARDED_AD", "REWARDED_AD", "soon"),
                UserThemeAccess("paid", "PREMIUM", "PREMIUM_SUBSCRIPTION", null),
            ),
        )
        assertEquals(listOf("unlocked" to null, "temporary" to 1_798_761_600_000L), rows)
    }
}
