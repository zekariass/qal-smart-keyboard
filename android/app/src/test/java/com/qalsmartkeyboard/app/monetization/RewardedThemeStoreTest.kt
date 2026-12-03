package com.qalsmartkeyboard.app.monetization

import com.qalsmartkeyboard.data.secure.AesGcmCipher
import com.qalsmartkeyboard.data.secure.EncryptedFileStore
import org.junit.After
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

    private fun store() = RewardedThemeStore(EncryptedFileStore(dir, AesGcmCipher { key }))

    @Test fun permanentAndTemporaryEntitlementsSurviveAProcessRestart() {
        val future = System.currentTimeMillis() + 3_600_000
        store().replace(listOf<Pair<String, Long?>>("permanent_theme" to null, "temporary_theme" to future))
        val reloaded = store()
        assertTrue(reloaded.isAllowed("permanent_theme"))
        assertTrue(reloaded.isAllowed("temporary_theme"))
        assertFalse(reloaded.isAllowed("other_theme"))
    }

    @Test fun expiredTemporaryAccessDoesNotUnlockTheTheme() {
        store().replace(listOf<Pair<String, Long?>>("expired_theme" to System.currentTimeMillis() - 1))
        assertFalse(store().isAllowed("expired_theme"))
    }

    @Test fun oneVerifiedRewardCanBeAddedWithoutDroppingOtherCachedAccess() {
        val s = store()
        s.replace(listOf<Pair<String, Long?>>("first_theme" to null))
        s.put("second_theme", System.currentTimeMillis() + 60_000)
        assertTrue(s.isAllowed("first_theme"))
        assertTrue(s.isAllowed("second_theme"))
        assertTrue(store().isAllowed("first_theme"))
        assertTrue(store().isAllowed("second_theme"))
    }

    @Test fun clearWipesMemoryAndDisk() {
        val s = store()
        s.replace(listOf<Pair<String, Long?>>("theme" to null))
        s.clear()
        assertFalse(s.isAllowed("theme"))
        assertFalse(store().isAllowed("theme"))
    }
}
