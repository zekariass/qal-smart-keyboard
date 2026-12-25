package com.qalsmartkeyboard.data.passwordvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random

class ZekeyExportTest {
    // Cheap settings so the suite stays fast; the default export settings are checked separately.
    private val fast = VaultCrypto.KdfParameters(memoryKiB = 8192, iterations = 1, parallelism = 1)

    private fun entries() = listOf(
        VaultEntryPayload(
            kind = VaultEntryPayload.Kind.LOGIN, websiteCatalogId = "cat-1", websiteName = "Example", websiteUrl = "https://example.com/login",
            domains = listOf("example.com", "login.example.com"), androidPackageNames = listOf("com.example.app"),
            signingCertificates = listOf("AB".repeat(32)), username = "ann", email = "ann@example.com", password = "p\"w,\u00e9ሰ\uD83D\uDD11",
            notes = "line1\nline2", category = VaultEntryPayload.Category.SHOPPING, favourite = true, customWebsite = false,
            createdAt = 1_700_000_000_000, updatedAt = 1_700_000_500_000,
            previousPasswords = listOf(PreviousPassword("old-1", 5), PreviousPassword("old-2", 4)),
        ),
        VaultEntryPayload(kind = VaultEntryPayload.Kind.SECURE_NOTE, websiteName = "Wi-Fi", secureNote = "code 1234\nsecond line", createdAt = 7, updatedAt = 8),
        VaultEntryPayload(kind = VaultEntryPayload.Kind.LOGIN, websiteName = "Router", websiteUrl = "http://192.168.1.1", username = "admin", password = "x", createdAt = 9, updatedAt = 10),
    )

    private fun refusal(bytes: ByteArray, password: String): ImportException.Reason? = try {
        ZekeyExport.decrypt(bytes, password.toCharArray())
        null
    } catch (e: ImportException) {
        e.reason
    }

    @Test fun exportThenImportReturnsIdenticalEntries() {
        val file = ZekeyExport.encrypt(entries(), "export password 1".toCharArray(), 123L, fast)
        assertTrue(ZekeyExport.looksLikeExport(file))
        assertEquals(entries(), ZekeyExport.decrypt(file, "export password 1".toCharArray()))
    }

    @Test fun anEmptyVaultExportsAndImportsEmpty() {
        val file = ZekeyExport.encrypt(emptyList(), "pw".toCharArray(), 1L, fast)
        assertEquals(emptyList<VaultEntryPayload>(), ZekeyExport.decrypt(file, "pw".toCharArray()))
    }

    @Test fun theEnvelopeNamesTheFormatAndHidesEverythingElse() {
        val file = ZekeyExport.encrypt(entries(), "pw".toCharArray(), 99L, fast)
        val text = file.toString(Charsets.UTF_8)
        assertTrue(text.contains("\"format\":\"zekey-vault-export\""))
        assertTrue(text.contains("\"version\":1"))
        assertTrue(text.contains("\"name\":\"argon2id\""))
        assertTrue(text.contains("\"name\":\"aes-256-gcm\""))
        // The salt, nonce and ciphertext are random base64, which can contain "ann" or "1234" by chance: check the rest.
        val readable = text.replace(Regex("\"[A-Za-z0-9+/=_-]{16,}\""), "\"\"")
        for (secret in listOf("Example", "example.com", "ann", "Wi-Fi", "1234", "old-1", "Router", "192.168")) assertFalse(secret, readable.contains(secret))
    }

    @Test fun twoExportsOfTheSameDataDiffer() {
        val a = ZekeyExport.encrypt(entries(), "pw".toCharArray(), 1L, fast)
        val b = ZekeyExport.encrypt(entries(), "pw".toCharArray(), 1L, fast)
        assertFalse(a.contentEquals(b))
    }

    @Test fun aWrongPasswordIsReportedAsSuch() {
        val file = ZekeyExport.encrypt(entries(), "right".toCharArray(), 1L, fast)
        assertEquals(ImportException.Reason.WRONG_PASSWORD, refusal(file, "wrong"))
        assertEquals(ImportException.Reason.WRONG_PASSWORD, refusal(file, ""))
    }

    @Test fun changingTheSettingsOrTheTimestampOrTheCiphertextFailsAuthentication() {
        val file = ZekeyExport.encrypt(entries(), "pw".toCharArray(), 1000L, fast).toString(Charsets.UTF_8)
        // Timestamp (part of the AAD).
        assertEquals(ImportException.Reason.WRONG_PASSWORD, refusal(file.replace("\"createdAt\":1000", "\"createdAt\":1001").toByteArray(), "pw"))
        // Iterations (also a different key, so authentication fails either way).
        assertEquals(ImportException.Reason.WRONG_PASSWORD, refusal(file.replace("\"iterations\":1", "\"iterations\":2").toByteArray(), "pw"))
        // One flipped character of the ciphertext.
        val marker = "\"ciphertext\":\""
        val at = file.indexOf(marker) + marker.length
        val flipped = file.substring(0, at) + (if (file[at] == 'A') 'B' else 'A') + file.substring(at + 1)
        assertEquals(ImportException.Reason.WRONG_PASSWORD, refusal(flipped.toByteArray(), "pw"))
    }

    @Test fun notAnExportIsDamagedAndTruncatedFilesNeverCrash() {
        val file = ZekeyExport.encrypt(entries(), "pw".toCharArray(), 1L, fast)
        assertFalse(ZekeyExport.looksLikeExport("name,url\nx,y\n".toByteArray()))
        assertFalse(ZekeyExport.looksLikeExport("{\"format\":\"something-else\"}".toByteArray()))
        assertEquals(ImportException.Reason.DAMAGED, refusal("name,url\n".toByteArray(), "pw"))
        assertEquals(ImportException.Reason.DAMAGED, refusal(ByteArray(0), "pw"))
        for (cut in listOf(1, 10, file.size / 2, file.size - 2)) assertEquals(ImportException.Reason.DAMAGED, refusal(file.copyOf(cut), "pw"))
    }

    @Test fun anExportFromANewerVersionAsksForAnUpdate() {
        val file = ZekeyExport.encrypt(entries(), "pw".toCharArray(), 1L, fast).toString(Charsets.UTF_8)
        assertEquals(ImportException.Reason.NEWER_VERSION, refusal(file.replace("\"version\":1", "\"version\":2").toByteArray(), "pw"))
    }

    @Test fun hostileKeyDerivationSettingsAreRefusedBeforeAnyWork() {
        val file = ZekeyExport.encrypt(entries(), "pw".toCharArray(), 1L, fast).toString(Charsets.UTF_8)
        val big = file.replace("\"memoryKiB\":8192", "\"memoryKiB\":4000000")
        assertEquals(ImportException.Reason.UNSUPPORTED_PARAMETERS, refusal(big.toByteArray(), "pw"))
        val many = file.replace("\"iterations\":1", "\"iterations\":1000")
        assertEquals(ImportException.Reason.UNSUPPORTED_PARAMETERS, refusal(many.toByteArray(), "pw"))
    }

    @Test fun theExportSettingsAreStrongerThanTheVaultDefaultAndWithinTheBounds() {
        assertTrue(ZekeyExport.EXPORT_KDF.isWithinClientBounds())
        assertTrue(ZekeyExport.EXPORT_KDF.memoryKiB >= VaultCrypto.KdfParameters().memoryKiB)
        val file = ZekeyExport.encrypt(entries().take(1), "pw".toCharArray(), 1L)
        assertEquals(entries().take(1), ZekeyExport.decrypt(file, "pw".toCharArray()))
    }

    @Test fun randomMutationsOfAnExportNeverCrashAndNeverYieldEntries() {
        val file = ZekeyExport.encrypt(entries(), "pw".toCharArray(), 1L, fast)
        val random = Random(5)
        repeat(300) {
            val mutated = file.copyOf()
            repeat(1 + random.nextInt(3)) { mutated[random.nextInt(mutated.size)] = random.nextInt(256).toByte() }
            if (mutated.contentEquals(file)) return@repeat
            try {
                ZekeyExport.decrypt(mutated, "pw".toCharArray())
                fail("a changed export must not open")
            } catch (_: ImportException) {
            }
        }
    }

    @Test fun anExportWrittenThroughTheImporterPathKeepsEveryEntryAsACandidate() {
        val file = ZekeyExport.encrypt(entries(), "pw".toCharArray(), 1L, fast)
        val parsed = PasswordImport.fromZekeyExport(ZekeyExport.decrypt(file, "pw".toCharArray()))
        assertEquals(ImportFormat.ZEKEY, parsed.format)
        assertEquals(entries(), parsed.candidates.map { it.payload })
        val plan = ImportPlan.build(parsed, emptyList())
        assertEquals(3, plan.preview.newCount)
        assertEquals(entries(), plan.payloads(DuplicatePolicy.SKIP))
        // Importing the same file again is all duplicates.
        val again = ImportPlan.build(parsed, entries())
        assertEquals(0, again.preview.newCount)
        assertEquals(3, again.preview.duplicateCount)
    }

    @Test fun plainCsvExportReadsBackThroughTheImporter() {
        val bytes = PlainCsvExport.write(entries())
        assertTrue(bytes.toString(Charsets.UTF_8).startsWith("name,url,username,password,note\r\n"))
        val parsed = PasswordImport.parseCsv(bytes)
        assertEquals(ImportFormat.CHROME, parsed.format)
        assertEquals(3, parsed.candidates.size)
        assertEquals(0, parsed.invalid)
        val example = parsed.candidates.first { it.payload.websiteName == "Example" }.payload
        assertEquals(entries()[0].password, example.password)
        assertEquals("ann", example.username)
        assertEquals("line1\nline2", example.notes)
        // A secure note leaves as a row with a name and text only, and comes back as a secure note.
        val note = parsed.candidates.first { it.payload.websiteName == "Wi-Fi" }.payload
        assertEquals(VaultEntryPayload.Kind.SECURE_NOTE, note.kind)
        assertEquals("code 1234\nsecond line", note.secureNote)
        assertEquals("http://192.168.1.1", parsed.candidates.first { it.payload.websiteName == "Router" }.payload.websiteUrl)
    }
}
