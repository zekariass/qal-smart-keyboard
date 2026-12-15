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
 * The values of a stored entry the form can change, as they were when the form started (V2 M4). Save compares them with
 * the entry as it is then: a field the person did not touch takes the newer stored value, so a password changed elsewhere
 * (an autofill save, another device) while the form was open or sealed is not silently put back.
 */
internal data class EditorBase(
    val isNote: Boolean,
    val name: String,
    val url: String,
    val username: String,
    val email: String,
    val password: String,
    val notes: String,
    val secureNote: String,
    val favourite: Boolean,
    val category: VaultEntryPayload.Category,
) {
    companion object {
        fun of(p: VaultEntryPayload) = EditorBase(
            p.kind == VaultEntryPayload.Kind.SECURE_NOTE, p.websiteName, p.websiteUrl, p.username, p.email, p.password,
            p.notes, p.secureNote, p.favourite, p.category,
        )
    }
}

/**
 * The add/edit form's fields, held outside composition (R3-04): a rotation or a language change keeps them, and a lock
 * or a process death restores them from the copy sealed with the vault key. It is plain memory: never saved instance
 * state, never an Intent. [wipe] drops it when the vault locks, and the sealed copy is the only one left.
 *
 * [initial] is the stored entry being edited (null for a new one); [newEntryId] is the id a new entry will get, kept with
 * the draft so a repeated Save rewrites the same entry (R3-07). [base] is what the form started from (sealed with the
 * draft), which [payloadFor] compares with the entry as stored at Save (V2 M4).
 */
internal class EditorDraftState(
    val initial: PasswordVaultRepository.EntryView?,
    val newEntryId: UUID = UUID.randomUUID(),
    val base: EditorBase? = initial?.payload?.let(EditorBase::of),
) {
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

    /** This form was sealed at least once, so a sealed copy of it may exist. Not part of what the person typed. */
    var hasSealedCopy = false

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

    /** True when the stored entry [current] no longer holds what this form started from (a change made elsewhere). */
    fun changedElsewhere(current: VaultEntryPayload?): Boolean =
        current != null && base != null && EditorBase.of(current) != base

    /**
     * The form as Save should apply it to [current], the entry as stored now (V2 M4): a field the person changed keeps the
     * form's value; a field left as it was takes the stored value, which another device or an autofill save may have
     * changed meanwhile. Without a change elsewhere it is the form as typed.
     */
    fun rebasedDraft(current: VaultEntryPayload?): EntryDraft {
        val b = base
        if (current == null || b == null || !changedElsewhere(current)) return draft()
        val now = EditorBase.of(current)
        fun <T> pick(form: T, started: T, stored: T): T = if (form == started) stored else form
        return EntryDraft(
            isNote = pick(isNote, b.isNote, now.isNote),
            custom = custom,
            name = pick(name, b.name, now.name),
            url = pick(url, b.url, now.url),
            username = pick(username, b.username, now.username),
            email = pick(email, b.email, now.email),
            password = pick(password, b.password, now.password),
            notes = pick(notes, b.notes, now.notes),
            secureNote = pick(secureNote, b.secureNote, now.secureNote),
            category = pick(category, b.category, now.category),
            favourite = pick(favourite, b.favourite, now.favourite),
        )
    }

    /**
     * What Save stores for an edit: [rebasedDraft] built over [current], so links, domains and history added elsewhere
     * meanwhile stay too. [current] null (a new entry, or one deleted meanwhile) builds the form over [initial].
     */
    fun payloadFor(current: VaultEntryPayload?, now: Long): VaultEntryPayload {
        val rebased = rebasedDraft(current)
        val usable = if (EntryPayloadBuilder.problems(rebased).isEmpty()) rebased else draft()
        return EntryPayloadBuilder.build(usable, current ?: initial?.payload, selectedSite, now)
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
        base?.let { b ->
            put(
                "base",
                buildJsonObject {
                    put("note", b.isNote); put("name", b.name); put("url", b.url); put("username", b.username)
                    put("email", b.email); put("password", b.password); put("notes", b.notes); put("secureNote", b.secureNote)
                    put("favourite", b.favourite); put("category", b.category.name)
                },
            )
        }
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
            // What the form started from when it was sealed, not the entry as it is now (V2 M4). A draft without it (sealed
            // before this field existed) compares with the entry as it is now, as before.
            val sealedBase = (o["base"] as? JsonObject)?.let { b ->
                fun bs(key: String) = b[key]?.jsonPrimitive?.contentOrNull.orEmpty()
                fun bf(key: String) = (b[key] as? JsonPrimitive)?.boolean ?: false
                EditorBase(
                    bf("note"), bs("name"), bs("url"), bs("username"), bs("email"), bs("password"), bs("notes"), bs("secureNote"),
                    bf("favourite"), VaultEntryPayload.Category.entries.firstOrNull { it.name == bs("category") } ?: VaultEntryPayload.Category.OTHER,
                )
            }
            val state = EditorDraftState(initial, newId, if (initial == null) null else sealedBase ?: EditorBase.of(initial.payload))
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
