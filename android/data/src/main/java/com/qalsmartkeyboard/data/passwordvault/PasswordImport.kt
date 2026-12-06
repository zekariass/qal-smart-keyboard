package com.qalsmartkeyboard.data.passwordvault

import java.util.Locale

/** The files the import understands. */
enum class ImportFormat { CHROME, FIREFOX, APPLE, BITWARDEN, GENERIC_CSV, ZEKEY }

/** Why a file could not be read at all. Never carries any of the file's content. */
class ImportException(val reason: Reason) : Exception(reason.name) {
    enum class Reason {
        EMPTY, TOO_LARGE, TOO_MANY_ROWS, UNRECOGNISED,

        /** Zekey export: the password does not open it. */
        WRONG_PASSWORD,

        /** Zekey export: not valid, or altered after it was written. */
        DAMAGED,

        /** Zekey export written by a newer app version. */
        NEWER_VERSION,

        /** Zekey export with key-derivation settings outside what this app accepts. */
        UNSUPPORTED_PARAMETERS,

        /** The file could not be opened or read (permission, provider error). */
        UNREADABLE,
    }
}

/** One entry the file holds, ready to be stored. [tooLarge]: it exceeds [VaultLimits.MAX_PLAINTEXT_BYTES]. */
class ImportCandidate(
    val payload: VaultEntryPayload,
    /** The address is not an https site (http, IP, plain text, an app without a certificate): kept as text, never autofilled. */
    val noAutofill: Boolean,
    /** A one-time-code secret was copied into the notes (Zekey shows no codes). */
    val hasOtpSecret: Boolean,
    val tooLarge: Boolean,
)

/**
 * What reading a file produced. Every record of the file is accounted for: it is a candidate, counted in [invalid] (no
 * password, or nothing to name it by), in [unsupported] (a card or identity), or it was a blank line.
 */
class ParsedImport(
    val format: ImportFormat,
    candidates: List<ImportCandidate>,
    val invalid: Int,
    val unsupported: Int,
    /** A quoted field was never closed: the rest of the file became that field, so the last entry may be wrong. */
    val unterminatedQuote: Boolean,
) {
    private var list: List<ImportCandidate> = candidates
    val candidates: List<ImportCandidate> get() = list

    /** Drops every reference to the parsed passwords. Strings cannot be overwritten; this makes them collectable. */
    fun wipe() {
        list = emptyList()
    }
}

/** What to do with entries whose site and user name the vault (or an earlier row of the file) already has. */
enum class DuplicatePolicy { SKIP, KEEP_BOTH }

/** The numbers the preview shows. The four buckets (new, duplicates, tooLarge, and the file's own invalid/unsupported) are disjoint. */
data class ImportPreview(
    val format: ImportFormat,
    val newCount: Int,
    val duplicateCount: Int,
    val invalidCount: Int,
    val tooLargeCount: Int,
    val unsupportedCount: Int,
    val noAutofillCount: Int,
    val otpCount: Int,
    val unterminatedQuote: Boolean,
) {
    fun importCount(policy: DuplicatePolicy): Int = newCount + if (policy == DuplicatePolicy.KEEP_BOTH) duplicateCount else 0
}

/**
 * Brings passwords in from a browser or another manager (R3 section 2). Pure Kotlin: bytes in, entries out. Columns are
 * found by their header names, never by position, so a reordered or extended export still maps. Nothing here logs, stores
 * or keeps a file's content: the caller holds the result for as long as its screen needs it and calls [ParsedImport.wipe].
 */
object PasswordImport {
    /** CSV files above this size are refused (about 5 MB). */
    const val MAX_CSV_BYTES = 5 * 1024 * 1024

    /** Records after the header above this number refuse the whole file, so nothing is cut off silently. */
    const val MAX_ROWS = 5_000

    /** Reads a CSV export. Throws [ImportException] for a file that is empty, too large, or has no recognisable header. */
    fun parseCsv(bytes: ByteArray): ParsedImport {
        if (bytes.isEmpty()) throw ImportException(ImportException.Reason.EMPTY)
        if (bytes.size > MAX_CSV_BYTES) throw ImportException(ImportException.Reason.TOO_LARGE)
        val table = CsvCodec.parse(CsvCodec.decode(bytes), maxRows = MAX_ROWS + 1) // the header and MAX_ROWS records
        if (table.rows.isEmpty()) throw ImportException(ImportException.Reason.EMPTY)
        if (table.truncated) throw ImportException(ImportException.Reason.TOO_MANY_ROWS)
        return parseTable(table.rows, table.unterminatedQuote)
    }

    /** Maps a table whose first row is the header. */
    fun parseTable(rows: List<List<String>>, unterminatedQuote: Boolean = false): ParsedImport {
        val header = rows.firstOrNull() ?: throw ImportException(ImportException.Reason.EMPTY)
        val columns = Columns.of(header) ?: throw ImportException(ImportException.Reason.UNRECOGNISED)
        val candidates = ArrayList<ImportCandidate>()
        var invalid = 0
        var unsupported = 0
        for (index in 1 until rows.size) {
            val row = rows[index]
            if (row.all { it.isBlank() }) continue
            when (val mapped = mapRow(columns, row)) {
                is Mapped.Entry -> candidates += mapped.candidate
                Mapped.Invalid -> invalid++
                Mapped.Unsupported -> unsupported++
            }
        }
        return ParsedImport(columns.format, candidates, invalid, unsupported, unterminatedQuote)
    }

    /** Entries of a Zekey export as import candidates (the export holds only valid entries; sizes are checked again). */
    fun fromZekeyExport(entries: List<VaultEntryPayload>): ParsedImport = ParsedImport(
        ImportFormat.ZEKEY,
        entries.map { ImportCandidate(it, noAutofill = it.kind == VaultEntryPayload.Kind.LOGIN && it.domains.isEmpty() && it.androidPackageNames.isEmpty(), hasOtpSecret = false, tooLarge = isTooLarge(it)) },
        invalid = 0, unsupported = 0, unterminatedQuote = false,
    )

    // ------------------------------------------------------------------------------------------ columns

    private class Columns(
        val format: ImportFormat,
        val names: List<String>,
        val name: Int, val url: Int, val username: Int, val email: Int, val password: Int, val notes: Int,
        val otp: List<Int>, val favourite: Int, val type: Int,
        /** Columns that are neither mapped nor technical noise: their values go into the notes under the header's own name. */
        val extra: List<Int>,
    ) {
        companion object {
            private val NAME = setOf("name", "title", "site", "sitename", "account", "accountname", "label")
            private val URL = setOf("url", "loginuri", "website", "web", "address", "uri", "link", "websiteurl")
            private val USERNAME = setOf("username", "loginusername", "user", "userid", "login", "loginname")
            private val EMAIL = setOf("email", "emailaddress")
            private val PASSWORD = setOf("password", "loginpassword", "pass", "pwd")
            private val NOTES = setOf("note", "notes", "extra", "comment", "comments", "memo")
            private val OTP = setOf("otpauth", "totp", "logintotp", "otp")
            private val FAVOURITE = setOf("favorite", "favourite", "fav")
            private val TYPE = setOf("type")

            /** Bookkeeping columns of the browsers' exports: no user content, so they are not copied into the notes. */
            private val NOISE = setOf(
                "httprealm", "formactionorigin", "guid", "timecreated", "timelastused", "timepasswordchanged", "reprompt", "id",
                "created", "modified", "lastmodified", "lastused", "passwordchanged", "usagecount",
            )

            private fun key(header: String) = header.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

            /** The first column whose key is in [wanted] (earlier columns win), or -1. */
            private fun find(keys: List<String>, wanted: Set<String>, taken: MutableSet<Int>): Int {
                val at = keys.indices.firstOrNull { it !in taken && keys[it] in wanted } ?: return -1
                taken += at
                return at
            }

            fun of(header: List<String>): Columns? {
                val keys = header.map(::key)
                val taken = HashSet<Int>()
                val password = find(keys, PASSWORD, taken)
                val url = find(keys, URL, taken)
                val name = find(keys, NAME, taken)
                if (password < 0 || (url < 0 && name < 0)) return null
                val username = find(keys, USERNAME, taken)
                val email = find(keys, EMAIL, taken)
                val notes = find(keys, NOTES, taken)
                val type = find(keys, TYPE, taken)
                val favourite = find(keys, FAVOURITE, taken)
                val otp = keys.indices.filter { it !in taken && keys[it] in OTP }.also { taken += it }
                val extra = keys.indices.filter { it !in taken && keys[it] !in NOISE && keys[it].isNotEmpty() }
                val format = when {
                    "loginuri" in keys || "loginpassword" in keys -> ImportFormat.BITWARDEN
                    "title" in keys && "url" in keys -> ImportFormat.APPLE
                    name < 0 && keys.any { it in setOf("httprealm", "formactionorigin", "guid", "timecreated") } -> ImportFormat.FIREFOX
                    "name" in keys && "url" in keys && keys.size <= 6 -> ImportFormat.CHROME
                    name < 0 && keys.size <= 12 && "url" in keys && "username" in keys -> ImportFormat.FIREFOX
                    else -> ImportFormat.GENERIC_CSV
                }
                return Columns(format, header, name, url, username, email, password, notes, otp, favourite, type, extra)
            }
        }
    }

    // ------------------------------------------------------------------------------------------ rows

    private sealed interface Mapped {
        class Entry(val candidate: ImportCandidate) : Mapped
        data object Invalid : Mapped
        data object Unsupported : Mapped
    }

    private fun cell(row: List<String>, index: Int): String = if (index in row.indices) row[index].replace("\u0000", "") else ""

    private fun mapRow(c: Columns, row: List<String>): Mapped {
        val type = cell(row, c.type).trim().lowercase(Locale.ROOT)
        val isNote = type == "note" || type == "securenote" || type == "secure note"
        if (type.isNotEmpty() && !isNote && type != "login") return Mapped.Unsupported

        val rawName = cell(row, c.name).trim()
        val rawUrl = cell(row, c.url)
        val urls = rawUrl.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val first = mapUrl(urls.firstOrNull().orEmpty())
        val name = rawName.ifEmpty { displayName(first, urls.firstOrNull().orEmpty()) }
        if (name.isEmpty()) return Mapped.Invalid

        val notes = cell(row, c.notes)
        val extraLines = ArrayList<String>()
        var hasOtp = false
        for (index in c.otp) {
            val value = cell(row, index).trim()
            if (value.isNotEmpty()) {
                extraLines += "${c.names[index].trim()}: $value"
                hasOtp = true
            }
        }
        for (index in c.extra) {
            val value = cell(row, index).trim()
            if (value.isNotEmpty()) extraLines += "${c.names[index].trim()}: $value"
        }
        // Fields beyond the header's width have no name, but they are data: keep them rather than lose them.
        for (index in c.names.size until row.size) {
            val value = cell(row, index).trim()
            if (value.isNotEmpty()) extraLines += "column ${index + 1}: $value"
        }
        val favourite = cell(row, c.favourite).trim().lowercase(Locale.ROOT).let { it == "1" || it == "true" || it == "yes" }

        if (isNote) return secureNote(name, notes, extraLines, favourite, hasOtp)

        val password = cell(row, c.password)
        if (password.isEmpty()) {
            // A row with only a name and text (how a note leaves a plain CSV export) is a secure note, not a broken login.
            val bare = urls.isEmpty() && cell(row, c.username).isBlank() && cell(row, c.email).isBlank() && rawName.isNotEmpty() && (notes.isNotEmpty() || extraLines.isNotEmpty())
            if (!bare) return Mapped.Invalid
            return secureNote(name, notes, extraLines, favourite, hasOtp)
        }
        val domains = ArrayList<String>(first.domains)
        val otherAddresses = ArrayList<String>()
        for (other in urls.drop(1)) {
            val mapped = mapUrl(other)
            if (mapped.domains.isNotEmpty() && domains.size < VaultLimits.MAX_LINKED_TARGETS) mapped.domains.filterTo(domains) { it !in domains } else otherAddresses += other
        }
        val allNotes = buildList {
            if (notes.isNotEmpty()) add(notes)
            addAll(otherAddresses)
            addAll(extraLines)
        }.joinToString("\n")
        var username = cell(row, c.username).trim()
        var email = cell(row, c.email).trim()
        if (username.isEmpty()) { username = email; email = "" } else if (email == username) email = ""
        val payload = VaultEntryPayload(
            kind = VaultEntryPayload.Kind.LOGIN,
            websiteName = name,
            websiteUrl = first.url,
            domains = domains,
            androidPackageNames = first.packages,
            username = username,
            email = email,
            password = password,
            notes = allNotes,
            favourite = favourite,
            customWebsite = true,
            createdAt = 0, updatedAt = 0,
        )
        return Mapped.Entry(ImportCandidate(payload, first.noAutofill, hasOtp, isTooLarge(payload)))
    }

    private fun secureNote(name: String, notes: String, extraLines: List<String>, favourite: Boolean, hasOtp: Boolean): Mapped {
        val payload = VaultEntryPayload(
            kind = VaultEntryPayload.Kind.SECURE_NOTE, websiteName = name,
            secureNote = (listOf(notes) + extraLines).filter { it.isNotEmpty() }.joinToString("\n"),
            favourite = favourite, customWebsite = true, createdAt = 0, updatedAt = 0,
        )
        return Mapped.Entry(ImportCandidate(payload, noAutofill = false, hasOtpSecret = hasOtp, tooLarge = isTooLarge(payload)))
    }

    private fun isTooLarge(payload: VaultEntryPayload) = VaultSession.encodedPayloadBytes(payload) > VaultLimits.MAX_PLAINTEXT_BYTES

    // ------------------------------------------------------------------------------------------ addresses

    private class Address(val url: String, val domains: List<String>, val packages: List<String>, val noAutofill: Boolean)

    private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

    /**
     * Never drops an address. An https site becomes the canonical URL plus its host as the autofill domain. `http://`, an IP
     * address, a name that does not parse, and anything else stay as typed text with no domain. `android://hash@package/`
     * gives the package only: the hash is not the signing-certificate format Zekey matches, so no app matching follows.
     */
    private fun mapUrl(raw: String): Address {
        val text = raw.trim()
        if (text.isEmpty()) return Address("", emptyList(), emptyList(), noAutofill = false)
        if (text.startsWith("android://", ignoreCase = true)) {
            val pkg = text.substringAfter('@', "").substringBefore('/').substringBefore('?')
            return if (PACKAGE_NAME.matches(pkg)) Address("", emptyList(), listOf(pkg), noAutofill = true) else Address(text, emptyList(), emptyList(), noAutofill = true)
        }
        val withScheme = if ("://" in text) text else "https://$text"
        val canonical = CredentialMatcher.normalizeHttpsUrl(withScheme.substringBefore('#'))
        val host = canonical?.let(CredentialMatcher::normalizeHost)
        if (canonical == null || host == null || IPV4.matches(host)) return Address(text, emptyList(), emptyList(), noAutofill = true)
        return Address(canonical, listOf(host), emptyList(), noAutofill = false)
    }

    private fun displayName(address: Address, raw: String): String {
        address.domains.firstOrNull()?.let { return it.removePrefix("www.") }
        address.packages.firstOrNull()?.let { return it }
        return raw.trim()
    }
}

/**
 * The preview of one import against the vault it goes into, and the entries to store for each choice. Built from a
 * [ParsedImport] and the payloads already in the vault.
 */
class ImportPlan private constructor(
    val preview: ImportPreview,
    private var fresh: List<VaultEntryPayload>,
    private var duplicates: List<VaultEntryPayload>,
) {
    /** The entries to store: the new ones, and the duplicates too when [policy] is [DuplicatePolicy.KEEP_BOTH]. */
    fun payloads(policy: DuplicatePolicy): List<VaultEntryPayload> =
        if (policy == DuplicatePolicy.KEEP_BOTH) fresh + duplicates else fresh

    /** Drops the held entries (the screen that owns the plan is closing, or the vault locked). */
    fun wipe() {
        fresh = emptyList()
        duplicates = emptyList()
    }

    companion object {
        /**
         * Same site, same user name (case-insensitive) and the same password; a secure note is the same when name and
         * text match. A login whose password differs is not a duplicate (V1 L10): skipping it would silently drop the
         * newer password, so it is imported next to the one already in the vault.
         */
        fun keyOf(p: VaultEntryPayload): String {
            if (p.kind == VaultEntryPayload.Kind.SECURE_NOTE) return "note|${p.websiteName.trim().lowercase(Locale.ROOT)}|${p.secureNote}"
            val site = CredentialMatcher.normalizeHost(p.websiteUrl)
                ?: p.androidPackageNames.firstOrNull()?.lowercase(Locale.ROOT)
                ?: p.websiteUrl.trim().lowercase(Locale.ROOT).ifEmpty { p.websiteName.trim().lowercase(Locale.ROOT) }
            val account = p.username.ifBlank { p.email }.trim().lowercase(Locale.ROOT)
            return "login|$site|$account|${p.password}"
        }

        fun build(parsed: ParsedImport, existing: List<VaultEntryPayload>): ImportPlan {
            val seen = HashSet<String>()
            existing.mapTo(seen, ::keyOf)
            val fresh = ArrayList<VaultEntryPayload>()
            val duplicates = ArrayList<VaultEntryPayload>()
            var tooLarge = 0
            var noAutofill = 0
            var otp = 0
            for (candidate in parsed.candidates) {
                if (candidate.tooLarge) {
                    tooLarge++
                    continue
                }
                if (candidate.noAutofill) noAutofill++
                if (candidate.hasOtpSecret) otp++
                if (seen.add(keyOf(candidate.payload))) fresh += candidate.payload else duplicates += candidate.payload
            }
            val preview = ImportPreview(parsed.format, fresh.size, duplicates.size, parsed.invalid, tooLarge, parsed.unsupported, noAutofill, otp, parsed.unterminatedQuote)
            return ImportPlan(preview, fresh, duplicates)
        }
    }
}
