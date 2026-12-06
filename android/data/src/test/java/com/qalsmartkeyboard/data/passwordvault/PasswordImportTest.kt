package com.qalsmartkeyboard.data.passwordvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random

class PasswordImportTest {
    private fun fixture(name: String): ByteArray =
        checkNotNull(javaClass.classLoader!!.getResourceAsStream("passwordvault/$name")) { "missing fixture $name" }
            .readBytes().toString(Charsets.UTF_8).replace("\r\n", "\n").toByteArray(Charsets.UTF_8)

    private fun refusal(bytes: ByteArray): ImportException.Reason? = try {
        PasswordImport.parseCsv(bytes)
        null
    } catch (e: ImportException) {
        e.reason
    }

    private fun ParsedImport.byName(name: String) = candidates.first { it.payload.websiteName == name }.payload

    // ------------------------------------------------------------------ Chrome / Google

    @Test fun chromeFileMapsEveryRecord() {
        val parsed = PasswordImport.parseCsv(fixture("chrome.csv"))
        assertEquals(ImportFormat.CHROME, parsed.format)
        assertEquals(7 - 1, parsed.candidates.size)
        assertEquals(1, parsed.invalid) // the row without a password
        assertEquals(0, parsed.unsupported)

        val shop = parsed.byName("Example Shop")
        assertEquals("https://shop.example.com/login", shop.websiteUrl)
        assertEquals(listOf("shop.example.com"), shop.domains)
        assertEquals("ana@example.com", shop.username)
        assertEquals("pa,ss\"word", shop.password)
        assertEquals("Billing account", shop.notes)
        assertEquals(VaultEntryPayload.Kind.LOGIN, shop.kind)

        val multi = parsed.byName("Multi\nline")
        assertEquals("line one\nline two", multi.notes)
    }

    @Test fun chromeKeepsHttpIpAndAndroidAddressesWithoutDomains() {
        val parsed = PasswordImport.parseCsv(fixture("chrome.csv"))
        val router = parsed.byName("Router")
        assertEquals("http://192.168.1.1", router.websiteUrl)
        assertTrue(router.domains.isEmpty())
        val legacy = parsed.byName("Legacy site")
        assertEquals("http://old.example.net/", legacy.websiteUrl)
        assertTrue(legacy.domains.isEmpty())
        val app = parsed.byName("Android App")
        assertEquals(listOf("com.example.app"), app.androidPackageNames)
        assertTrue("no certificate, so no app matching", app.signingCertificates.isEmpty())
        assertTrue(app.domains.isEmpty())
        assertEquals(3, parsed.candidates.count { it.noAutofill })
        assertFalse(parsed.candidates.first { it.payload.websiteName == "Example Shop" }.noAutofill)
    }

    @Test fun aFragmentIsDroppedFromTheAddressButTheSiteStaysMatchable() {
        val frag = PasswordImport.parseCsv(fixture("chrome.csv")).byName("Fragment")
        assertEquals("https://frag.example.com/a", frag.websiteUrl)
        assertEquals(listOf("frag.example.com"), frag.domains)
    }

    // ------------------------------------------------------------------ Firefox

    @Test fun firefoxFileHasNoNameSoTheHostNamesTheEntry() {
        val parsed = PasswordImport.parseCsv(fixture("firefox.csv"))
        assertEquals(ImportFormat.FIREFOX, parsed.format)
        assertEquals(3, parsed.candidates.size)
        val example = parsed.byName("example.com")
        assertEquals("fran", example.username)
        assertEquals("f-pass", example.password)
        assertEquals(listOf("www.example.com"), example.domains)
        // The browser's bookkeeping columns are not copied into the notes.
        assertTrue(parsed.candidates.all { it.payload.notes.isEmpty() })
        val nas = parsed.candidates.first { it.payload.websiteUrl.startsWith("http://nas") }
        assertTrue(nas.noAutofill)
        assertEquals("http://nas.local:5000", nas.payload.websiteUrl)
    }

    // ------------------------------------------------------------------ Apple

    @Test fun appleFileKeepsTheOneTimeSecretInTheNotes() {
        val parsed = PasswordImport.parseCsv(fixture("apple.csv"))
        assertEquals(ImportFormat.APPLE, parsed.format)
        val example = parsed.byName("Example")
        assertEquals("hal", example.username)
        assertTrue(example.notes.startsWith("Family plan"))
        assertTrue(example.notes.contains("OTPAuth: otpauth://totp/Example:hal?secret=JBSWY3DPEHPK3PXP"))
        assertTrue(parsed.candidates.first { it.payload.websiteName == "Example" }.hasOtpSecret)
        val bare = parsed.byName("Bare host")
        assertEquals("https://example.org", bare.websiteUrl.trimEnd('/'))
        assertEquals(listOf("example.org"), bare.domains)
        assertFalse(parsed.candidates.first { it.payload.websiteName == "Bare host" }.hasOtpSecret)
    }

    // ------------------------------------------------------------------ Bitwarden

    @Test fun bitwardenMapsLoginsNotesFavouritesAndExtraAddresses() {
        val parsed = PasswordImport.parseCsv(fixture("bitwarden.csv"))
        assertEquals(ImportFormat.BITWARDEN, parsed.format)
        assertEquals(1, parsed.unsupported) // the card
        assertEquals(0, parsed.invalid)
        assertEquals(3, parsed.candidates.size)

        val intranet = parsed.byName("Intranet")
        assertTrue(intranet.favourite)
        assertEquals("jack", intranet.username)
        assertTrue("the folder is kept in the notes", intranet.notes.contains("folder: Work"))
        assertTrue(intranet.notes.startsWith("Use VPN"))

        val note = parsed.byName("Wi-Fi codes")
        assertEquals(VaultEntryPayload.Kind.SECURE_NOTE, note.kind)
        assertEquals("Guest: abc\nOffice: def", note.secureNote)
        assertEquals("", note.password)

        val two = parsed.byName("Two sites")
        assertEquals(listOf("a.example.com", "b.example.com"), two.domains)
        assertEquals("https://a.example.com", two.websiteUrl)
        assertTrue(parsed.candidates.first { it.payload.websiteName == "Two sites" }.hasOtpSecret)
        assertTrue(two.notes.contains("login_totp: otpauth://totp/x?secret=ABC"))
    }

    // ------------------------------------------------------------------ header detection

    @Test fun columnsAreFoundByNameNotPosition() {
        val csv = "extra col,other,PASSWORD,Note,url,Name,USERNAME\nzzz,yyy,pw1,n1,https://site.example.com,Site,uu\n"
        val parsed = PasswordImport.parseCsv(csv.toByteArray())
        val p = parsed.byName("Site")
        assertEquals("pw1", p.password)
        assertEquals("uu", p.username)
        assertEquals("n1\nextra col: zzz\nother: yyy", p.notes)
        assertEquals(ImportFormat.GENERIC_CSV, parsed.format)
    }

    @Test fun semicolonFilesAndBomAndCrlfAreRead() {
        val csv = "\uFEFFname;url;username;password\r\nSite;https://s.example.com;u;p@ss;word\r\n"
        val parsed = PasswordImport.parseCsv(csv.toByteArray())
        assertEquals(1, parsed.candidates.size)
        assertEquals("p@ss", parsed.candidates[0].payload.password)
        // Four columns were declared, five fields given: the nameless one is kept in the notes, not lost.
        assertEquals("column 5: word", parsed.candidates[0].payload.notes)
    }

    @Test fun unknownColumnsGoIntoTheNotesUnderTheirOwnName() {
        val csv = "name,url,username,password,security question\nBank,https://bank.example.com,u,p,first pet: rex\n"
        assertEquals("security question: first pet: rex", PasswordImport.parseCsv(csv.toByteArray()).byName("Bank").notes)
    }

    @Test fun aFileWithoutAPasswordAndASiteColumnIsRefused() {
        assertEquals(ImportException.Reason.UNRECOGNISED, refusal("a,b,c\n1,2,3\n".toByteArray()))
        assertEquals(ImportException.Reason.UNRECOGNISED, refusal("name,username\nx,y\n".toByteArray()))
        assertEquals(ImportException.Reason.UNRECOGNISED, refusal("password\nsecret\n".toByteArray()))
    }

    @Test fun emptyAndOversizedFilesAreRefusedWithAReason() {
        assertEquals(ImportException.Reason.EMPTY, refusal(ByteArray(0)))
        assertEquals(ImportException.Reason.EMPTY, refusal("\n\n\n".toByteArray()))
        assertEquals(ImportException.Reason.TOO_LARGE, refusal(ByteArray(PasswordImport.MAX_CSV_BYTES + 1) { 'a'.code.toByte() }))
    }

    @Test fun moreRowsThanTheLimitRefuseTheWholeFileInsteadOfCuttingIt() {
        val csv = buildString {
            append("name,url,username,password\n")
            repeat(PasswordImport.MAX_ROWS + 1) { append("s$it,https://s$it.example.com,u,p$it\n") }
        }
        assertEquals(ImportException.Reason.TOO_MANY_ROWS, refusal(csv.toByteArray()))
        val exactly = csv.lines().take(PasswordImport.MAX_ROWS + 1).joinToString("\n") // the header and 5,000 data rows
        assertNull(refusal(exactly.toByteArray()))
        assertEquals(PasswordImport.MAX_ROWS, PasswordImport.parseCsv(exactly.toByteArray()).candidates.size)
    }

    @Test fun passwordsAreNeverTrimmedButNamesAre() {
        val csv = "name,url,username,password\n  Site  ,https://s.example.com, u , pw with spaces  \n"
        val p = PasswordImport.parseCsv(csv.toByteArray()).byName("Site")
        assertEquals(" pw with spaces  ", p.password)
        assertEquals("u", p.username)
    }

    @Test fun anEntryOverTheSizeLimitIsFlaggedNotDropped() {
        val csv = "name,url,username,password,note\nBig,https://big.example.com,u,p,\"${"x".repeat(VaultLimits.MAX_PLAINTEXT_BYTES)}\"\nSmall,https://small.example.com,u,p,\n"
        val parsed = PasswordImport.parseCsv(csv.toByteArray())
        assertEquals(2, parsed.candidates.size)
        assertTrue(parsed.candidates[0].tooLarge)
        assertFalse(parsed.candidates[1].tooLarge)
        val plan = ImportPlan.build(parsed, emptyList())
        assertEquals(1, plan.preview.tooLargeCount)
        assertEquals(1, plan.preview.newCount)
    }

    // ------------------------------------------------------------------ preview and duplicates

    private fun login(site: String, user: String, password: String = "p") = VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteName = site, websiteUrl = "https://$site", domains = listOf(site), username = user,
        password = password, createdAt = 1, updatedAt = 1,
    )

    @Test fun duplicatesAreCountedBySiteUserNameAndPasswordAgainstTheVaultAndWithinTheFile() {
        val csv = """
            name,url,username,password
            A,https://a.example.com/login,Ann,p
            A again,https://www.a.example.com/other,ann,2
            B,https://b.example.com,bob,3
            B same file,https://b.example.com,BOB,3
            C,https://c.example.com,cat,5
            broken,,,
        """.trimIndent()
        val plan = ImportPlan.build(PasswordImport.parseCsv(csv.toByteArray()), listOf(login("a.example.com", "ann")))
        val preview = plan.preview
        // "www.a.example.com" is another host: only the exact host a.example.com matches the vault's login.
        assertEquals(3, preview.newCount) // "A again" (other host), B, C
        assertEquals(2, preview.duplicateCount) // A (already in the vault), "B same file" (same file)
        assertEquals(1, preview.invalidCount)
        assertEquals(preview.newCount, plan.payloads(DuplicatePolicy.SKIP).size)
        assertEquals(preview.newCount + preview.duplicateCount, plan.payloads(DuplicatePolicy.KEEP_BOTH).size)
        assertEquals(preview.importCount(DuplicatePolicy.KEEP_BOTH), plan.payloads(DuplicatePolicy.KEEP_BOTH).size)
    }

    @Test fun aKnownLoginWithAChangedPasswordIsImportedNotSkipped() {
        val csv = "name,url,username,password\nA,https://a.example.com,ann,the-new-one\n"
        val plan = ImportPlan.build(PasswordImport.parseCsv(csv.toByteArray()), listOf(login("a.example.com", "ann", "the-old-one")))
        assertEquals(1, plan.preview.newCount)
        assertEquals(0, plan.preview.duplicateCount)
        assertEquals(listOf("the-new-one"), plan.payloads(DuplicatePolicy.SKIP).map { it.password })
    }

    @Test fun everyRecordIsAccountedForInThePreview() {
        val csv = fixture("bitwarden.csv")
        val parsed = PasswordImport.parseCsv(csv)
        val p = ImportPlan.build(parsed, emptyList()).preview
        assertEquals(4, p.newCount + p.duplicateCount + p.invalidCount + p.tooLargeCount + p.unsupportedCount)
    }

    @Test fun wipingThePlanAndTheParsedFileDropsTheEntries() {
        val parsed = PasswordImport.parseCsv(fixture("chrome.csv"))
        val plan = ImportPlan.build(parsed, emptyList())
        plan.wipe(); parsed.wipe()
        assertTrue(plan.payloads(DuplicatePolicy.KEEP_BOTH).isEmpty())
        assertTrue(parsed.candidates.isEmpty())
    }

    // ------------------------------------------------------------------ fuzz-style

    private val pieces = listOf("a", "B", "https://x.example.com", "http://1.2.3.4", "android://h@com.a.b/", "\"", ",", ";", "\n", "\r\n", " ", "=", "ሰላም", "otpauth://totp/x?secret=Y", "#", "%", "\u0000", "login", "note", "card", "1")

    private fun junk(random: Random) = buildString { repeat(random.nextInt(0, 8)) { append(pieces[random.nextInt(pieces.size)]) } }

    @Test fun malformedFilesNeverCrashAndEitherRefuseOrAccountForEveryRecord() {
        val random = Random(4242)
        val headers = listOf(
            "name,url,username,password,note", "url,username,password,httpRealm,guid", "Title,URL,Username,Password,Notes,OTPAuth",
            "type,name,notes,login_uri,login_username,login_password,login_totp", "name;url;password", "junk,password,more",
        )
        repeat(2000) {
            val header = headers[random.nextInt(headers.size)]
            val body = buildString { repeat(random.nextInt(0, 6)) { append(junk(random)); append(if (random.nextBoolean()) "," else "\n"); append(junk(random)); append("\n") } }
            val bytes = (header + "\n" + body).toByteArray()
            try {
                val parsed = PasswordImport.parseCsv(bytes)
                val table = CsvCodec.parse(CsvCodec.decode(bytes))
                val dataRecords = table.rows.drop(1).count { row -> row.any { it.isNotBlank() } }
                assertEquals(
                    "records are accounted for",
                    dataRecords, parsed.candidates.size + parsed.invalid + parsed.unsupported,
                )
            } catch (e: ImportException) {
                // Refusing is allowed; crashing is not.
            }
        }
    }

    @Test fun randomBytesAreEitherRefusedOrParsedNeverCrash() {
        val random = Random(1)
        repeat(500) {
            val bytes = ByteArray(random.nextInt(0, 400)).also(random::nextBytes)
            try { PasswordImport.parseCsv(bytes) } catch (_: ImportException) { }
        }
    }

    @Test fun noFailureReasonCarriesContent() {
        try {
            PasswordImport.parseCsv("secret-looking,header\nsecret-looking-password,x\n".toByteArray())
            fail("expected a refusal")
        } catch (e: ImportException) {
            assertFalse(e.message.orEmpty().contains("secret"))
        }
    }
}
