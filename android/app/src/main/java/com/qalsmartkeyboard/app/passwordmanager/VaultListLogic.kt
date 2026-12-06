package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload

/** Which part of the vault the list shows (R3-12). */
internal sealed interface ListFilter {
    data object All : ListFilter
    data object Favourites : ListFilter
    data object Notes : ListFilter
    data class InCategory(val category: VaultEntryPayload.Category) : ListFilter
}

/**
 * What the list screen remembers while the person opens an entry and comes back: the search text, the chip and the scroll
 * position (R3-12). Held by the [VaultViewModel], so it survives navigation and rotation; it holds no entry content, and
 * [reset] clears it when the vault locks (a search can say what the person was looking for).
 */
internal class VaultListState {
    var query by mutableStateOf("")
    var filter by mutableStateOf<ListFilter>(ListFilter.All)
    val listState = LazyListState()

    fun reset() {
        query = ""
        filter = ListFilter.All
    }
}

/** The list's search, filter and order as pure functions. */
internal object VaultListLogic {
    /** Entries that are logins, as the list counts them (a note is not a "saved password"). */
    fun loginCount(entries: List<PasswordVaultRepository.EntryView>) = entries.count { it.payload.kind == VaultEntryPayload.Kind.LOGIN }

    fun noteCount(entries: List<PasswordVaultRepository.EntryView>) = entries.count { it.payload.kind == VaultEntryPayload.Kind.SECURE_NOTE }

    /** Categories that have at least one entry, in the declaration order. */
    fun usedCategories(entries: List<PasswordVaultRepository.EntryView>): List<VaultEntryPayload.Category> =
        VaultEntryPayload.Category.entries.filter { c -> entries.any { it.payload.category == c } }

    /**
     * The entries to show: filtered by [filter] and by [query] (the name, user name, email, website address, the domains it
     * is offered on, the category's name as the person reads it, and the plain notes; never the password or a secure
     * note), then ordered: favourites first, then by name, ignoring case. [categoryName] is the category's label in the
     * current language.
     */
    fun apply(
        entries: List<PasswordVaultRepository.EntryView>,
        query: String,
        filter: ListFilter,
        categoryName: (VaultEntryPayload.Category) -> String,
    ): List<PasswordVaultRepository.EntryView> {
        val needle = query.trim()
        return entries.asSequence()
            .filter { e ->
                when (filter) {
                    ListFilter.All -> true
                    ListFilter.Favourites -> e.payload.favourite
                    ListFilter.Notes -> e.payload.kind == VaultEntryPayload.Kind.SECURE_NOTE
                    is ListFilter.InCategory -> e.payload.category == filter.category
                }
            }
            .filter { e -> needle.isEmpty() || matches(e.payload, needle, categoryName) }
            .sortedWith(compareByDescending<PasswordVaultRepository.EntryView> { it.payload.favourite }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.payload.websiteName }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.payload.username.ifBlank { it.payload.email } })
            .toList()
    }

    private fun matches(p: VaultEntryPayload, needle: String, categoryName: (VaultEntryPayload.Category) -> String): Boolean =
        p.websiteName.contains(needle, true) || p.username.contains(needle, true) || p.email.contains(needle, true) ||
            p.websiteUrl.contains(needle, true) || p.domains.any { it.contains(needle, true) } ||
            categoryName(p.category).contains(needle, true) || p.notes.contains(needle, true)
}
