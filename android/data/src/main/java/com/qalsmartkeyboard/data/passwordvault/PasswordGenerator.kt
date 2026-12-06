package com.qalsmartkeyboard.data.passwordvault

import java.security.SecureRandom

/** Cryptographically secure password generator. Generated passwords are never logged or transmitted by this class. */
object PasswordGenerator {
    private val random = SecureRandom()
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val UPPER_AMBIGUOUS = "IO"
    // 'l' and 'o' live only in LOWER_AMBIGUOUS: listing one in both made it twice as likely as any other letter.
    private const val LOWER = "abcdefghijkmnpqrstuvwxyz"
    private const val LOWER_AMBIGUOUS = "lo"
    private const val DIGITS = "23456789"
    private const val DIGITS_AMBIGUOUS = "01"
    private const val SYMBOLS = "!@#$%^&*()-_=+[]{};:,.?/"
    private const val SYMBOLS_AMBIGUOUS = "`'\"\\<>|"

    data class Options(
        val length: Int = 20,
        val uppercase: Boolean = true,
        val lowercase: Boolean = true,
        val numbers: Boolean = true,
        val symbols: Boolean = true,
        val excludeAmbiguous: Boolean = true,
    )

    fun generate(options: Options = Options()): String {
        require(options.length in 8..128) { "password length must be 8..128" }
        val classes = classes(options)
        require(classes.isNotEmpty()) { "at least one character class is required" }
        val all = classes.joinToString("")
        val chars = CharArray(options.length)
        // Guarantee one character of each selected class, then fill uniformly from the union.
        classes.forEachIndexed { index, cls -> chars[index] = cls[secureIndex(cls.length)] }
        for (i in classes.size until options.length) chars[i] = all[secureIndex(all.length)]
        // Fisher-Yates shuffle with SecureRandom; rejection sampling avoids modulo bias.
        for (i in chars.lastIndex downTo 1) {
            val j = secureIndex(i + 1)
            val t = chars[i]; chars[i] = chars[j]; chars[j] = t
        }
        return chars.concatToString()
    }

    /** The character classes [generate] draws from, after the ambiguity filter. */
    private fun classes(options: Options): List<String> {
        val classes = mutableListOf<String>()
        if (options.uppercase) classes += filter(UPPER + UPPER_AMBIGUOUS, UPPER_AMBIGUOUS, options.excludeAmbiguous)
        if (options.lowercase) classes += filter(LOWER + LOWER_AMBIGUOUS, LOWER_AMBIGUOUS, options.excludeAmbiguous)
        if (options.numbers) classes += filter(DIGITS + DIGITS_AMBIGUOUS, DIGITS_AMBIGUOUS, options.excludeAmbiguous)
        if (options.symbols) classes += filter(SYMBOLS + SYMBOLS_AMBIGUOUS, SYMBOLS_AMBIGUOUS, options.excludeAmbiguous)
        return classes
    }

    /** The distinct characters [generate] can produce with [options]. */
    fun alphabet(options: Options): Set<Char> = classes(options).joinToString("").toSet()

    private fun filter(chars: String, ambiguous: String, exclude: Boolean): String =
        if (!exclude) chars else chars.filterNot { it in ambiguous }

    private fun secureIndex(bound: Int): Int {
        val limit = Int.MAX_VALUE - (Int.MAX_VALUE % bound)
        while (true) {
            val value = random.nextInt() and Int.MAX_VALUE
            if (value < limit) return value % bound
        }
    }

    /**
     * Coarse user-facing strength estimate in bits: length * log2(size of the alphabet [generate] actually uses, after
     * the ambiguity filter and with the real symbol set). Slightly generous, since one character per class is forced.
     */
    fun estimatedEntropyBits(options: Options): Double {
        val alphabet = alphabet(options).size
        if (alphabet == 0) return 0.0
        return options.length * (kotlin.math.ln(alphabet.toDouble()) / kotlin.math.ln(2.0))
    }
}
