package com.qalsmartkeyboard.app.passwordmanager

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

/** The name under which the add/edit form is sealed with the vault key ([PasswordVaultRepository.sealDraft]). */
internal const val ENTRY_DRAFT_NAME = "entry-editor"

/** A sealed draft older than this is not offered again: the person has long moved on. */
internal const val ENTRY_DRAFT_MAX_AGE_MS = 24L * 60 * 60 * 1000

/** Length caps that keep one entry far below the 48 KiB the vault accepts, even in a script that needs 3 bytes a letter. */
internal const val MAX_NOTES_CHARS = 4_000
internal const val MAX_SECURE_NOTE_CHARS = 8_000

/**
 * The add/edit form's fields, held outside composition (R3-04): a rotation or a language change keeps them, and a lock
 * or a process death restores them from the copy sealed with the vault key. It is plain memory: never saved instance
 * state, never an Intent. [wipe] drops it when the vault locks, and the sealed copy is the only one left.
 *
 * [initial] is the stored entry being edited (null for a new one); [newEntryId] is the id a new entry will get, kept with
 * the draft so a repeated Save rewrites the same entry (R3-07).
 */
internal class EditorDraftState(val initial: PasswordVaultRepository.EntryView?, val newEntryId: UUID = UUID.randomUUID()) {
    var selectedSite by mutableStateOf<CachedWebsite?>(null)
    var custom by mutableStateOf(initial?.payload?.customWebsite ?: false)
    var isNote by mutableStateOf(initial?.payload?.kind == VaultEntryPayload.Kind.SECURE_NOTE)
    var name by mutableStateOf(initial?.payload?.websiteName ?: "")
    var url by mutableStateOf(initial?.payload?.websiteUrl ?: "")
    var username by mutableStateOf(initial?.payload?.username ?: "")
    var email by mutableStateOf(initial?.payload?.email ?: "")
    var password by mutableStateOf(initial?.payload?.password ?: "")
    var notes by mutableStateOf(initial?.payload?.notes ?: "")
    var secureNote by mutableStateOf(initial?.payload?.secureNote ?: "")
    var favourite by mutableStateOf(initial?.payload?.favourite ?: false)
    var category by mutableStateOf(initial?.payload?.category ?: VaultEntryPayload.Category.OTHER)

    val isEditing: Boolean get() = initial != null

    /** The website picker (step 1) is showing: a new login that has no site, custom entry or note chosen yet. */
    val atPicker: Boolean get() = selectedSite == null && !custom && !isEditing && !isNote

    fun draft() = EntryDraft(isNote, custom, name, url, username, email, password, notes, secureNote, category, favourite)

    /** Picks a catalogue website: its name and address become the form's. */
    fun pick(site: CachedWebsite) {
        selectedSite = site; name = site.name; url = site.canonicalUrl
    }

    /** Starts a custom website, with [typedName] (what the person had searched for) as its name. */
    fun startCustom(typedName: String) {
        custom = true
        if (name.isBlank()) { name = typedName.trim(); seedName = name }
    }

    /** The name that was filled in from the search text; leaving it unchanged is not a change worth asking about. */
    private var seedName = ""

    /** Back from step 2 of a new entry: forget the site, custom flag and note switch, keep nothing typed (nothing was). */
    fun backToPicker() {
        selectedSite = null; custom = false; isNote = false; name = ""; url = ""; seedName = ""
    }

    /**
     * True when the person typed or changed something that Back would lose. A new entry that only has a site picked is not
     * dirty (going back to the picker loses nothing); an edit is dirty when any field differs from the stored entry.
     */
    fun isDirty(): Boolean {
        val p = initial?.payload
        if (p != null) {
            return isNote != (p.kind == VaultEntryPayload.Kind.SECURE_NOTE) || name != p.websiteName || url != p.websiteUrl ||
                username != p.username || email != p.email || password != p.password || notes != p.notes ||
                secureNote != p.secureNote || favourite != p.favourite || category != p.category
        }
        val siteName = selectedSite?.name
        val siteUrl = selectedSite?.canonicalUrl
        return username.isNotEmpty() || email.isNotEmpty() || password.isNotEmpty() || notes.isNotEmpty() || secureNote.isNotEmpty() ||
            favourite || category != VaultEntryPayload.Category.OTHER ||
            (name.isNotEmpty() && name != siteName && name != seedName) || (url.isNotEmpty() && url != siteUrl)
    }

    /** Overwrites the secret fields so a dropped draft leaves less behind (a hint to the garbage collector, no guarantee). */
    fun wipe() {
        password = ""; username = ""; email = ""; notes = ""; secureNote = ""
    }

    /** A cheap value that changes whenever the form does, for the autosave. */
    fun snapshot(): List<Any?> = listOf(selectedSite?.id, custom, isNote, name, url, username, email, password, notes, secureNote, favourite, category)

    /** The text sealed with the vault key; the password is inside, so only [PasswordVaultRepository.sealDraft] may store it. */
    fun toJson(): String = buildJsonObject {
        put("v", 1)
        initial?.let { put("editing", it.id.toString()) }
        put("newId", newEntryId.toString())
        selectedSite?.let { put("site", it.id) }
        put("custom", custom); put("note", isNote)
        put("name", name); put("url", url); put("username", username); put("email", email)
        put("password", password); put("notes", notes); put("secureNote", secureNote)
        put("favourite", favourite); put("category", category.name)
    }.toString()

    companion object {
        /**
         * The form sealed in [json], or null when it cannot be used: unreadable, an edit of an entry that no longer exists
         * ([entryFor] returns null), or an older format. A catalogue site that is gone is kept as a custom website.
         */
        fun fromJson(json: String, entryFor: (UUID) -> PasswordVaultRepository.EntryView?, siteFor: (String) -> CachedWebsite?): EditorDraftState? {
            val o = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
            fun str(key: String) = o[key]?.jsonPrimitive?.contentOrNull
            fun flag(key: String) = (o[key] as? JsonPrimitive)?.boolean ?: false
            if (str("v") != "1") return null
            val editingId = str("editing")?.let { runCatching { UUID.fromString(it) }.getOrNull() ?: return null }
            val initial = editingId?.let { entryFor(it) ?: return null }
            val newId = runCatching { UUID.fromString(str("newId")) }.getOrNull() ?: UUID.randomUUID()
            val state = EditorDraftState(initial, newId)
            state.selectedSite = str("site")?.let(siteFor)
            state.custom = flag("custom") || (str("site") != null && state.selectedSite == null)
            state.isNote = flag("note")
            state.name = str("name").orEmpty(); state.url = str("url").orEmpty()
            state.username = str("username").orEmpty(); state.email = str("email").orEmpty()
            state.password = str("password").orEmpty()
            // Not cut to the editor's typing limits: an imported entry can hold longer notes, and the draft is the user's
            // own text, already bounded by the repository's draft size (V1 M7).
            state.notes = str("notes").orEmpty(); state.secureNote = str("secureNote").orEmpty()
            state.favourite = flag("favourite")
            state.category = VaultEntryPayload.Category.entries.firstOrNull { it.name == str("category") } ?: VaultEntryPayload.Category.OTHER
            return state
        }
    }
}
