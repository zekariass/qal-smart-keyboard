package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VaultClipboardTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val clipboard get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private fun text() = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()

    @Test fun aCopiedPasswordIsFlaggedSensitiveAndClearedAfterTheTimeout() {
        copyToClipboard(context, "password", "hunter2-secret", sensitive = true)
        assertEquals("hunter2-secret", text())
        assertTrue(clipboard.primaryClipDescription!!.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
        ShadowLooper.idleMainLooper(VaultClipboard.CLEAR_AFTER_MS - 1_000, TimeUnit.MILLISECONDS)
        assertEquals("hunter2-secret", text())
        ShadowLooper.idleMainLooper(2_000, TimeUnit.MILLISECONDS)
        assertEquals("", text())
    }

    @Test fun somethingTheUserCopiedAfterwardsIsLeftAlone() {
        copyToClipboard(context, "password", "hunter2-secret", sensitive = true)
        clipboard.setPrimaryClip(ClipData.newPlainText("note", "shopping list"))
        ShadowLooper.idleMainLooper(VaultClipboard.CLEAR_AFTER_MS + 1_000, TimeUnit.MILLISECONDS)
        assertEquals("shopping list", text())
    }

    @Test fun aUsernameIsNotFlaggedNorCleared() {
        copyToClipboard(context, "username", "alice")
        assertFalse(clipboard.primaryClipDescription!!.extras?.getBoolean("android.content.extra.IS_SENSITIVE") ?: false)
        ShadowLooper.idleMainLooper(VaultClipboard.CLEAR_AFTER_MS + 1_000, TimeUnit.MILLISECONDS)
        assertEquals("alice", text())
    }
}
