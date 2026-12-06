package com.qalsmartkeyboard.app.passwordmanager

/**
 * Rules for a NEW master password (create, change, recovery). The zero-knowledge design makes every server copy and
 * every encrypted export an offline guessing target, so the floor is real: at least [MIN_LENGTH] characters and not a
 * trivially guessable string. Unlocking never applies these rules: vaults created under the old 4-character minimum
 * keep opening with their existing password.
 */
object MasterPasswordPolicy {
    const val MIN_LENGTH = 10

    enum class Verdict { OK, TOO_SHORT, TOO_WEAK }

    fun check(password: String): Verdict = when {
        password.length < MIN_LENGTH -> Verdict.TOO_SHORT
        isTriviallyWeak(password) -> Verdict.TOO_WEAK
        else -> Verdict.OK
    }

    fun accepts(password: String): Boolean = check(password) == Verdict.OK

    private val KEYBOARD_ROWS = listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm", "qwertzuiop", "azertyuiop")
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz"

    /** Common passwords and their obvious variants at or above the minimum length (lower-case). */
    private val COMMON = setOf(
        "1234567890", "0987654321", "1q2w3e4r5t", "1qaz2wsx3edc", "qwertyuiop", "qwerty1234", "qwerty12345",
        "password12", "password123", "password1234", "passw0rd12", "p@ssw0rd12", "p@ssword123", "iloveyou12",
        "iloveyou123", "abcd123456", "abc1234567", "a123456789", "aa12345678", "1234qwer!@", "qwer1234!@",
        "letmein123", "welcome123", "football12", "baseball12", "princess12", "sunshine12", "superman12",
        "dragon1234", "monkey1234", "master1234", "zekey12345", "zekeypassword", "masterpassword",
        "mypassword", "mypassword1", "changeme12", "administrator", "admin12345", "computer12",
    )

    private fun isTriviallyWeak(password: String): Boolean {
        val p = password.lowercase()
        if (p in COMMON) return true
        if (p.toSet().size < 4) return true // "aaaaaaaaaa", "ababababab", "1212121212..."
        if (isRepeatedUnit(p)) return true // "abcabcabca", "pass1pass1"
        if (isRun(p)) return true // "abcdefghij", "9876543210"
        // Typed along one keyboard row or the alphabet, forwards or backwards ("qwertyuiop", "poiuytrewq").
        val sources = KEYBOARD_ROWS + ALPHABET
        return sources.any { row -> p in row || p in row.reversed() || p in (row + row) }
    }

    private fun isRepeatedUnit(p: String): Boolean =
        (1..p.length / 2).any { size -> p.indices.all { p[it] == p[it % size] } }

    /** Every character is the previous one plus or minus one ("12345678901" counts the 0 after 9 too). */
    private fun isRun(p: String): Boolean {
        val diffs = p.zipWithNext { a, b -> b - a }
        return diffs.all { it == 1 || it == -9 } || diffs.all { it == -1 || it == 9 }
    }
}
