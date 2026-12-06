package com.qalsmartkeyboard.app.autofill

import android.os.SystemClock
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import java.security.SecureRandom

/**
 * A login someone typed in another app or site and Zekey was asked to save: where it came from, the username and the
 * password. It exists only in memory. The password is kept as characters and overwritten by [wipe]; [toString] shows
 * nothing.
 */
internal class PendingSave(
    val origin: RequestOrigin,
    /** The app label or the host, as shown to the person. */
    val label: String,
    val username: String,
    password: CharArray,
) {
    private var chars: CharArray? = password

    val isWiped: Boolean get() = chars == null

    /** The password, or null once wiped. */
    fun passwordText(): String? = chars?.let { String(it) }

    fun wipe() {
        chars?.fill('\u0000')
        chars = null
    }

    override fun toString() = "PendingSave(redacted)"
}

/**
 * The only way a typed password travels between the autofill or Credential Manager service and the confirmation screen
 * (R2 D2): memory in this process, never an Intent extra, a PendingIntent, a file or a log. The service [put]s a value
 * and passes the screen an opaque random token (128 bits); the screen [peek]s it while it is open (the same token works
 * again if the screen is recreated), and [consume]s it when the save is done or declined.
 *
 * A value is dropped when it is consumed, after [TTL_MILLIS], when more than [MAX_PENDING] wait (the oldest goes), and
 * whenever the vault locks ([bindTo] registers the lock listener): typing the master password never revives it.
 */
internal class PendingSecretHandoff(private val clock: () -> Long = SystemClock::elapsedRealtime) {
    private class Slot(val save: PendingSave, val expiresAt: Long)

    private val slots = LinkedHashMap<String, Slot>()
    private val random = SecureRandom()
    private var bound: Pair<PasswordVaultRepository, AutoCloseable>? = null

    val size: Int get() = synchronized(this) { slots.size }

    /** Stores [save] and returns the token that names it. */
    @Synchronized
    fun put(save: PendingSave): String {
        purgeExpired()
        while (slots.size >= MAX_PENDING) removeOldest()
        val bytes = ByteArray(16).also(random::nextBytes)
        val token = bytes.joinToString("") { "%02x".format(it) }
        slots[token] = Slot(save, clock() + TTL_MILLIS)
        return token
    }

    /** The value behind [token], or null when unknown, expired, wiped or already consumed. */
    @Synchronized
    fun peek(token: String?): PendingSave? {
        if (token == null) return null
        purgeExpired()
        return slots[token]?.save?.takeIf { !it.isWiped }
    }

    /** Removes and wipes the value behind [token]. */
    @Synchronized
    fun consume(token: String?) {
        if (token == null) return
        slots.remove(token)?.save?.wipe()
    }

    /** Wipes everything (the vault locked). */
    @Synchronized
    fun clear() {
        slots.values.forEach { it.save.wipe() }
        slots.clear()
    }

    /** Clears this hand-off on every lock of [repository]. Safe to call again; rebinding replaces the old listener. */
    @Synchronized
    fun bindTo(repository: PasswordVaultRepository) {
        if (bound?.first === repository) return
        bound?.second?.close()
        bound = repository to repository.addLockListener { clear() }
    }

    private fun purgeExpired() {
        val now = clock()
        val iterator = slots.entries.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (now >= e.value.expiresAt) {
                e.value.save.wipe()
                iterator.remove()
            }
        }
    }

    private fun removeOldest() {
        val first = slots.entries.iterator()
        if (first.hasNext()) {
            val e = first.next()
            e.value.save.wipe()
            first.remove()
        }
    }

    companion object {
        const val TTL_MILLIS = 5 * 60 * 1000L
        const val MAX_PENDING = 4

        /** The process-wide instance the services and activities share. */
        val shared = PendingSecretHandoff()
    }
}
