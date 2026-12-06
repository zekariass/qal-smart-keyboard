package com.qalsmartkeyboard.app.passwordmanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Package H: the vault's words are used the same way everywhere. [com.qalsmartkeyboard.app.StringResourcesTest] already checks
 * that every locale has every key, the format arguments, the apostrophes and English copies; this adds the terminology:
 * English says "master password", "recovery key", "vault", "login" and "username" (not "credential", "User name" or
 * "Create Vault"), and the Ge'ez-script translations keep no stray Latin words, which is where an English term slips in.
 */
class VaultStringConsistencyTest {
    private val res = File("src/main/res")
    private val stringRe = Regex("""<string\s+name="(pm_[^"]+)"([^>]*)>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
    private val pluralsRe = Regex("""<plurals\s+name="(pm_[^"]+)"([^>]*)>(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL)

    private fun pmStrings(dir: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        File(res, dir).listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }.orEmpty().sortedBy { it.name }.forEach { f ->
            val text = f.readText()
            stringRe.findAll(text).forEach { out[it.groupValues[1]] = it.groupValues[3] }
            pluralsRe.findAll(text).forEach { out[it.groupValues[1]] = it.groupValues[3] }
        }
        return out
    }

    @Test fun englishUsesOneWordForEachVaultTerm() {
        val bad = listOf("User name", "Create Vault", "Master Password", "Recovery Key", "recovery code", "secret key", "master key", "credentials", "Credentials")
        val errors = ArrayList<String>()
        pmStrings("values").forEach { (k, v) -> bad.filter { it in v }.forEach { errors += "$k uses \"$it\"" } }
        assertEquals(errors.joinToString("\n"), 0, errors.size)
    }

    @Test fun theNewQuickAccessStringsExistInEveryLanguage() {
        val keys = pmStrings("values").keys.filter { it.startsWith("pm_qa_") }
        assertTrue("${keys.size} pm_qa_ keys", keys.size >= 40)
        for (locale in listOf("values-am", "values-ti", "values-om")) {
            val have = pmStrings(locale).keys
            assertEquals("$locale lacks ${keys - have}", emptyList<String>(), keys - have)
        }
    }

    /** Names and technical notation that stay in Latin letters in a Ge'ez-script sentence. */
    private val allowed = setOf(
        "Zekey", "CSV", "Chrome", "Google", "Firefox", "Apple", "Safari", "Bitwarden", "JSON", "Play", "Store", "Android", "Wi", "Fi",
        "PIN", "PINs", "MB", "Passwords", "Smart", "Keyboard", "Credential", "Manager", "iOS", "APK", "OTP", "HTTPS", "https", "URL",
        "IP", "Password", "zero", "knowledge", "Downloads", "AM", "PM", "SHA", "KDF", "ID", "QR",
    )

    @Test fun amharicAndTigrinyKeepNoStrayEnglishWordsInVaultStrings() {
        val errors = ArrayList<String>()
        for (locale in listOf("values-am", "values-ti")) {
            pmStrings(locale).forEach { (k, raw) ->
                val text = raw.replace(Regex("""<[^>]+>"""), " ").replace(Regex("""%\d?\$?[sd]"""), " ")
                val stray = Regex("""[A-Za-z]{2,}""").findAll(text).map { it.value }.filter { it !in allowed }.toList()
                if (stray.isNotEmpty()) errors += "$locale $k: $stray"
            }
        }
        assertEquals(errors.joinToString("\n"), 0, errors.size)
    }

    @Test fun theTranslatedGlossaryTermsAreUsedConsistently() {
        // The Amharic and Tigrinya word for "vault" is used instead of the Latin one in every vault string.
        for ((locale, word) in listOf("values-am" to "ካዝና", "values-ti" to "ካዝና")) {
            val all = pmStrings(locale)
            assertTrue("$locale: the word for vault is used", all.values.count { word in it } >= 10)
            val latin = all.filter { Regex("""\b[Vv]ault\b""").containsMatchIn(it.value) }.keys
            assertEquals("$locale still says vault in Latin: $latin", emptySet<String>(), latin)
        }
    }
}
