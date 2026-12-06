package com.qalsmartkeyboard.app.autofill

import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import java.util.UUID

/** How a confirmed save ended. */
internal sealed interface SaveOutcome {
    /** The login was stored ([plan] says whether it is new or an update). */
    data class Saved(val id: UUID, val plan: SavePlan) : SaveOutcome

    /** The vault already holds exactly this login: nothing was written. */
    data class AlreadySaved(val id: UUID) : SaveOutcome

    /** The vault changed while the screen was open and the right action is now another one: nothing was written, show it. */
    data class PlanChanged(val plan: SavePlan) : SaveOutcome
}

/**
 * Writes a confirmed save. Shared by the autofill save screen, the generator screen and the Credential Manager create
 * screen, so all three merge the same way (P2, P3).
 *
 * The plan is worked out again against the vault as it is now, not the list the screen was built from: a sync or another
 * save may have changed it. If the action is no longer the one the person confirmed, nothing is written and the screen
 * shows the new one. Throws what the repository throws (vault locked, read-only, entry too large).
 */
internal object SaveActions {
    /** [updateWithoutUsername]: see [SaveMerge.plan]; true only for the autofill save prompt. */
    suspend fun plan(repository: PasswordVaultRepository, origin: RequestOrigin, username: String, password: String, updateWithoutUsername: Boolean = true): SavePlan =
        SaveMerge.plan(origin, username, password, repository.entries(), updateWithoutUsername)

    suspend fun commit(
        repository: PasswordVaultRepository,
        shown: SavePlan,
        origin: RequestOrigin,
        ownPackage: String,
        name: String,
        username: String,
        password: String,
        notes: String,
        now: Long = System.currentTimeMillis(),
        updateWithoutUsername: Boolean = true,
    ): SaveOutcome {
        val current = plan(repository, origin, username, password, updateWithoutUsername)
        if (current is SavePlan.AlreadySaved) return SaveOutcome.AlreadySaved(current.entry.id)
        if (!shown.sameAs(current)) return SaveOutcome.PlanChanged(current)
        val id = when (current) {
            is SavePlan.UpdatePassword -> current.entry.id.also {
                repository.saveEntry(SavePayloads.withPassword(current.entry.payload, username, password), it)
            }
            is SavePlan.AddUsername -> current.entry.id.also {
                repository.saveEntry(SavePayloads.withUsername(current.entry.payload, username), it)
            }
            SavePlan.Create -> {
                val payload = SavePayloads.newLogin(origin, ownPackage, name.ifBlank { SavePayloads.defaultName(origin, origin.packageName) }, username, password, notes, now)
                    ?: throw IllegalArgumentException("this requester cannot be saved")
                repository.saveEntry(payload)
            }
            is SavePlan.AlreadySaved -> current.entry.id
        }
        return SaveOutcome.Saved(id, current)
    }
}
