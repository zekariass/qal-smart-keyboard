package com.qalsmartkeyboard.app.passwordmanager

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import com.qalsmartkeyboard.api.generated.apis.PasswordVaultApi
import com.qalsmartkeyboard.api.generated.apis.PasswordWebsiteCatalogApi
import com.qalsmartkeyboard.app.privacy.PrivacyRig
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Shared rig for repository tests: the repository against [FakeVaultServer] through the real generated client. Each
 * "device" is a repository with its own no-backup directory, so multi-device sync, a reinstall and account switches can
 * be played out in one JVM. By default a requested background sync runs synchronously, so a test sees its effect when
 * the call returns; [repo] with `syncInline = false` leaves syncing to explicit [PasswordVaultRepository.syncNow] calls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
abstract class VaultRepositoryTestBase {
    protected val rig = PrivacyRig()
    protected val server = FakeVaultServer()
    protected val app: Context get() = RuntimeEnvironment.getApplication()
    /** Wall clock (entry timestamps). */
    protected var now = 1_000_000L
    /** Monotonic clock (auto-lock); moves with [now] unless a test moves only one of them. */
    protected var elapsed = 5_000_000L
    protected var account: String? = "user-a"
    /** Runs before the server handles a request (to change state mid-call). */
    protected var beforeRequest: (RecordedRequest) -> Unit = {}

    protected val password: CharArray get() = "correct horse battery".toCharArray()

    @Before fun startRig() {
        rig.start()
        rig.route = { r: RecordedRequest -> beforeRequest(r); server.dispatch(r) }
    }

    @After fun stopRig() {
        rig.stop()
    }

    protected fun advance(millis: Long) {
        now += millis
        elapsed += millis
    }

    private fun deviceContext(name: String): Context = object : ContextWrapper(app) {
        override fun getNoBackupFilesDir(): File = File(app.filesDir, "devices/$name").also { it.mkdirs() }
    }

    protected fun repo(device: String = "phone-1", syncInline: Boolean = true) = PasswordVaultRepository(
        deviceContext(device),
        rig.clients.api { base, client -> PasswordVaultApi(base, offlineAware(client)) },
        rig.clients.api(::PasswordWebsiteCatalogApi),
        "Test $device",
        accountId = { account },
        clock = { now },
        elapsedClock = { elapsed },
        syncRequester = if (syncInline) { r -> runBlocking { r.syncNow() } } else { _ -> },
    )

    /** While [FakeVaultServer.offline], calls go to a closed local port: a real connection failure (ApiError.Unreachable). */
    private fun offlineAware(client: okhttp3.Call.Factory) = okhttp3.Call.Factory { request ->
        if (!server.offline) client.newCall(request)
        else client.newCall(request.newBuilder().url(request.url.newBuilder().host("127.0.0.1").port(1).build()).build())
    }

    protected fun vaultDir(device: String) = File(app.filesDir, "devices/$device/password-vault")
    protected fun wipe(device: String) = File(app.filesDir, "devices/$device").deleteRecursively()

    protected fun login(site: String, pw: String) = VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteName = site, username = "alice", password = pw,
        createdAt = now, updatedAt = now,
    )

    protected fun <T> blocking(block: suspend () -> T): T = runBlocking { block() }

    protected fun PasswordVaultRepository.passwords(): Map<String, String> =
        blocking { entries() }.associate { it.payload.websiteName to it.payload.password }
}
