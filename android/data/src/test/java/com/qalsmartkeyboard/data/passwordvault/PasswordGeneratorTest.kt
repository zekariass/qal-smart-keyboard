package com.qalsmartkeyboard.data.passwordvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

/** R1-16: no letter is favoured, and the strength number follows the alphabet actually used. */
class PasswordGeneratorTest {
    private fun bits(size: Int, length: Int) = length * ln(size.toDouble()) / ln(2.0)

    @Test fun everyCharacterOfTheAlphabetIsListedOnce() {
        val withAmbiguous = PasswordGenerator.Options(uppercase = false, numbers = false, symbols = false, excludeAmbiguous = false)
        assertEquals(('a'..'z').toSet(), PasswordGenerator.alphabet(withAmbiguous))
        val without = withAmbiguous.copy(excludeAmbiguous = true)
        assertEquals(('a'..'z').toSet() - setOf('l', 'o'), PasswordGenerator.alphabet(without))
    }

    @Test fun lowerCaseLettersAreDrawnEvenly() {
        val options = PasswordGenerator.Options(length = 128, uppercase = false, numbers = false, symbols = false, excludeAmbiguous = false)
        val counts = HashMap<Char, Int>()
        repeat(400) { PasswordGenerator.generate(options).forEach { counts[it] = (counts[it] ?: 0) + 1 } }
        val expected = 400 * 128 / 26.0 // about 1969 each
        // Before the fix 'o' was twice as likely (about 3650); a fair letter stays well inside +-20 %.
        assertTrue("o drawn ${counts['o']} times", counts.getValue('o') < expected * 1.2)
        assertTrue(counts.values.all { it > expected * 0.8 && it < expected * 1.2 })
    }

    @Test fun theEntropyEstimateUsesTheRealAlphabet() {
        val all = PasswordGenerator.Options(length = 20, excludeAmbiguous = true)
        // 24 upper + 24 lower + 8 digits + 24 symbols = 80 characters.
        assertEquals(80, PasswordGenerator.alphabet(all).size)
        assertEquals(bits(80, 20), PasswordGenerator.estimatedEntropyBits(all), 1e-9)
        val digits = PasswordGenerator.Options(length = 12, uppercase = false, lowercase = false, symbols = false, excludeAmbiguous = false)
        assertEquals(bits(10, 12), PasswordGenerator.estimatedEntropyBits(digits), 1e-9)
        assertEquals(0.0, PasswordGenerator.estimatedEntropyBits(digits.copy(numbers = false)), 0.0)
    }
}
