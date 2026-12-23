package com.qalsmartkeyboard.app.passwordmanager

import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload

/**
 * What the list's security card says: how many logins have a weak password and how many share a password with another
 * login. Only counts leave this function; no password is kept, logged or compared outside it.
 */
internal data class VaultHealth(val weak: Int, val reused: Int) {
    val isHealthy: Boolean get() = weak == 0 && reused == 0

    companion object {
        fun of(entries: List<PasswordVaultRepository.EntryView>): VaultHealth {
            val logins = entries.map { it.payload }.filter { it.kind == VaultEntryPayload.Kind.LOGIN && it.password.isNotEmpty() }
            val weak = logins.count { VaultStrength.isWeak(it.password) }
            val reused = logins.groupBy { it.password }.values.filter { it.size > 1 }.sumOf { it.size }
            return VaultHealth(weak, reused)
        }
    }
}
