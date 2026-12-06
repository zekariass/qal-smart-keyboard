package com.qalsmartkeyboard.app.passwordmanager

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.qalsmartkeyboard.app.autofill.RequestOrigin
import com.qalsmartkeyboard.app.autofill.RequesterVerifier
import com.qalsmartkeyboard.data.passwordvault.CredentialMatcher
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.ime.vault.FieldRole
import com.qalsmartkeyboard.ime.vault.LoginMask
import com.qalsmartkeyboard.ime.vault.VaultFillPort
import com.qalsmartkeyboard.ime.vault.VaultLabel
import com.qalsmartkeyboard.ime.vault.VaultRequester
import com.qalsmartkeyboard.ime.vault.VaultState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The keyboard's vault panel over the process-shared [PasswordVaultRepository] (ADR 0051). It runs in the app's process
 * (the keyboard shares it) and makes no network call of its own; `:ime` sees only the [VaultFillPort] it defines.
 *
 * - Labels: name and masked login ([LoginMask]); a password never leaves here except through [release].
 * - [matches] uses the autofill rules ([RequestOrigin.matches]): a login linked to the app's package **and** signing
 *   certificate. A browser gets none: the keyboard is not told which site is open (R2 D10).
 * - [release] answers only while the vault is unlocked at that moment, only for a login, only the value of the role (the
 *   password for a password field, else the login), and never into Zekey's own package. Any login may be released for the
 *   field the person tapped it for, as in "Search Zekey"; the keyboard does not link logins (that stays in Search Zekey,
 *   where the requester is shown and confirmed).
 * - Unlock opens [KeyboardVaultUnlockActivity]. On success it opens one grace window ([PasswordVaultRepository.grantGrace])
 *   so an auto-lock of "Immediately" does not lock the vault as soon as that screen closes; this port owns that window and
 *   ends it in [finished] (the panel closed or a password was filled). Grace windows opened by others are left alone.
 *
 * Every call that decrypts runs on the caller's (background) thread; nothing is logged.
 */
internal class KeyboardVaultPort(
    private val repository: PasswordVaultRepository,
    private val ownPackage: String,
    /** The signing certificate (SHA-256 hex) of an installed package, or null when it cannot be read. */
    private val certificateOf: (String) -> String?,
    /** Opens the unlock screen; false when it could not be started. Main thread. */
    private val startUnlock: () -> Boolean,
    private val mainPost: (Runnable) -> Unit,
    private val isBrowser: (String) -> Boolean = CredentialMatcher::isKnownBrowser,
) : VaultFillPort {
    private val graceOwned = AtomicBoolean(false)

    override fun state(): VaultState = when {
        repository.isUnlocked() -> VaultState.UNLOCKED
        repository.canServeAutofill() -> VaultState.LOCKED
        else -> VaultState.NO_VAULT
    }

    override fun requester(packageName: String): VaultRequester = when {
        packageName == ownPackage -> VaultRequester.OWN_APP
        isBrowser(packageName) -> VaultRequester.BROWSER
        else -> VaultRequester.APP
    }

    private fun logins(): List<PasswordVaultRepository.EntryView> {
        if (!repository.isUnlocked()) return emptyList()
        return runBlocking { repository.entries() }.filter { it.payload.kind == VaultEntryPayload.Kind.LOGIN }
    }

    override fun matches(packageName: String): List<VaultLabel> {
        if (requester(packageName) != VaultRequester.APP) return emptyList()
        val certificate = certificateOf(packageName) ?: return emptyList()
        val origin = RequestOrigin(packageName, certificate, isBrowser = false, verifiedWebHost = null)
        return logins().filter { origin.matches(it.payload) }.map(::label)
    }

    override fun search(query: String): List<VaultLabel> {
        val needle = query.trim()
        return logins()
            .filter { needle.isEmpty() || found(it.payload, needle) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { titleOf(it.payload) })
            .map(::label)
    }

    /** Name, login, address and linked domains; never the password or the notes. */
    private fun found(p: VaultEntryPayload, needle: String): Boolean =
        p.websiteName.contains(needle, true) || p.username.contains(needle, true) || p.email.contains(needle, true) ||
            p.websiteUrl.contains(needle, true) || p.domains.any { it.contains(needle, true) }

    override fun release(entryId: String, packageName: String, role: FieldRole): CharArray? {
        if (packageName == ownPackage) return null
        if (!repository.isUnlocked()) return null
        val entry = logins().firstOrNull { it.id.toString() == entryId } ?: return null
        val p = entry.payload
        val value = when (role) {
            FieldRole.PASSWORD -> p.password
            FieldRole.USERNAME -> loginOf(p)
        }
        if (value.isEmpty()) return null
        // Checked again right before the hand-off: a lock while the entries were read wins.
        if (!repository.isUnlocked()) return null
        return value.toCharArray()
    }

    override fun requestUnlock(onDone: (Boolean) -> Unit) {
        KeyboardUnlockRelay.await { ok ->
            if (ok) graceOwned.set(true)
            onDone(ok)
        }
        val started = try {
            startUnlock()
        } catch (e: RuntimeException) {
            false
        }
        if (!started) mainPost(Runnable { KeyboardUnlockRelay.report(false) })
    }

    override fun addListener(listener: () -> Unit): AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        // Undispatched: subscribed before this returns, so a lock right after is not missed.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { repository.unlocked.drop(1).collect { listener() } }
        return AutoCloseable { scope.cancel() }
    }

    override fun finished() {
        if (graceOwned.compareAndSet(true, false)) repository.endGrace()
    }

    private fun label(e: PasswordVaultRepository.EntryView): VaultLabel {
        val p = e.payload
        val login = loginOf(p)
        return VaultLabel(e.id.toString(), titleOf(p), LoginMask.mask(login), login.isNotEmpty(), p.password.isNotEmpty())
    }

    private fun loginOf(p: VaultEntryPayload): String = p.username.trim().ifEmpty { p.email.trim() }

    private fun titleOf(p: VaultEntryPayload): String =
        p.websiteName.trim().ifEmpty { p.domains.firstOrNull()?.trim().orEmpty() }.ifEmpty { p.websiteUrl.trim() }

    companion object {
        /** The port the keyboard gets in this process ([com.qalsmartkeyboard.ime.vault.VaultFillPortHolder]). */
        fun create(context: Context): KeyboardVaultPort {
            val app = context.applicationContext
            val main = Handler(Looper.getMainLooper())
            return KeyboardVaultPort(
                repository = PasswordVaultRepositoryProvider.get(app),
                ownPackage = app.packageName,
                certificateOf = { pkg -> RequesterVerifier.signingCertificateSha256(app.packageManager, pkg) },
                startUnlock = {
                    app.startActivity(
                        Intent(app, KeyboardVaultUnlockActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
                    )
                    true
                },
                mainPost = { r -> main.post(r) },
            )
        }
    }
}

/**
 * Hands the result of [KeyboardVaultUnlockActivity] to the keyboard's waiting [KeyboardVaultPort.requestUnlock]. Main
 * thread only. It carries a yes or no, never a secret; a newer request answers an older one with no.
 */
internal object KeyboardUnlockRelay {
    private var pending: ((Boolean) -> Unit)? = null

    fun await(callback: (Boolean) -> Unit) {
        val old = pending
        pending = callback
        old?.invoke(false)
    }

    fun report(ok: Boolean) {
        val p = pending ?: return
        pending = null
        p(ok)
    }

    internal fun resetForTest() {
        pending = null
    }
}
