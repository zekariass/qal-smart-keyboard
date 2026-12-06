package com.qalsmartkeyboard.data.passwordvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class CsvCodecTest {
    private fun rows(text: String, maxRows: Int = Int.MAX_VALUE) = CsvCodec.parse(text, maxRows).rows

    @Test fun plainRecordsAndHeader() {
        assertEquals(listOf(listOf("a", "b", "c"), listOf("1", "2", "3")), rows("a,b,c\n1,2,3\n"))
    }

    @Test fun quotedFieldsHoldCommasQuotesAndLineBreaks() {
        val text = "name,note\r\n\"Smith, J\",\"said \"\"hi\"\"\"\r\nx,\"line one\r\nline two\"\r\n"
        assertEquals(
            listOf(listOf("name", "note"), listOf("Smith, J", "said \"hi\""), listOf("x", "line one\r\nline two")),
            rows(text),
        )
    }

    @Test fun lineEndingsCrlfLfAndCrAreAllRecordEnds() {
        assertEquals(3, rows("a,b\r\nc,d\r\ne,f").size)
        assertEquals(3, rows("a,b\nc,d\ne,f").size)
        assertEquals(3, rows("a,b\rc,d\re,f").size)
    }

    @Test fun lastRecordNeedsNoLineBreakAndAnEmptyLastFieldSurvives() {
        assertEquals(listOf(listOf("a", "")), rows("a,"))
        assertEquals(listOf(listOf("a", "b")), rows("a,b"))
    }

    @Test fun blankLinesAreSkippedButRowsOfEmptyFieldsAreKept() {
        assertEquals(listOf(listOf("a", "b"), listOf("", ""), listOf("c", "d")), rows("a,b\n\n,\n\nc,d\n\n"))
    }

    @Test fun aBomIsDroppedInUtf8AndUtf16() {
        val utf8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "name,pw\nx,y\n".toByteArray()
        assertEquals("name", rows(CsvCodec.decode(utf8))[0][0])
        val le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "name,pw\n".toByteArray(Charsets.UTF_16LE)
        assertEquals("name", rows(CsvCodec.decode(le))[0][0])
        val be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "name,pw\n".toByteArray(Charsets.UTF_16BE)
        assertEquals("name", rows(CsvCodec.decode(be))[0][0])
    }

    @Test fun nonUtf8InputIsReadAsWindows1252NotReplaced() {
        val bytes = "name,pw\ncaf\u00e9,x\n".toByteArray(Charsets.ISO_8859_1)
        assertEquals("caf\u00e9", rows(CsvCodec.decode(bytes))[1][0])
        assertFalse(CsvCodec.decode(bytes).contains('\uFFFD'))
    }

    @Test fun amharicAndEmojiPassThrough() {
        val text = "name,pw\nሰላም,\uD83D\uDD11key\n"
        assertEquals(listOf("ሰላም", "\uD83D\uDD11key"), rows(CsvCodec.decode(text.toByteArray()))[1])
    }

    @Test fun semicolonAndTabDelimitersAreDetectedFromTheHeader() {
        assertEquals(';', CsvCodec.detectDelimiter("name;url;password\na;b;c\n"))
        assertEquals('\t', CsvCodec.detectDelimiter("name\turl\tpassword\na\tb\tc\n"))
        assertEquals(',', CsvCodec.detectDelimiter("name,url;x,password\n"))
        assertEquals(',', CsvCodec.detectDelimiter(""))
        assertEquals(listOf("a;b", "c"), rows("h1;h2\n\"a;b\";c\n")[1])
    }

    @Test fun aQuoteInsideAnUnquotedFieldAndTextAfterAClosingQuoteAreKept() {
        assertEquals(listOf(listOf("5\" pipe", "x")), rows("5\" pipe,x"))
        assertEquals(listOf(listOf("abcdef", "x")), rows("\"abc\"def,x"))
    }

    @Test fun anUnclosedQuoteKeepsTheRestAsThatFieldAndSaysSo() {
        val table = CsvCodec.parse("a,b\nc,\"never closed\nd,e\n")
        assertTrue(table.unterminatedQuote)
        assertEquals(2, table.rows.size)
        assertEquals("never closed\nd,e\n", table.rows[1][1])
    }

    @Test fun theRowLimitStopsReadingAndSaysSo() {
        val table = CsvCodec.parse("a\nb\nc\nd\n", maxRows = 2)
        assertEquals(2, table.rows.size)
        assertTrue(table.truncated)
        assertFalse(CsvCodec.parse("a\nb\n", maxRows = 2).truncated)
    }

    @Test fun writeQuotesWhatNeedsItAndParsesBackUnchanged() {
        val rows = listOf(
            listOf("name", "note"),
            listOf("a,b", "quote \" inside"),
            listOf(" lead", "trail "),
            listOf("two\nlines", "cr\r\nlf"),
            listOf("", "x"),
        )
        val bytes = CsvCodec.write(rows)
        assertEquals(rows, CsvCodec.parse(CsvCodec.decode(bytes)).rows)
    }

    // ------------------------------------------------------------------ fuzz-style

    private val alphabet = listOf("a", "b", "Z", "0", " ", ",", ";", "\t", "\"", "\"\"", "\n", "\r", "\r\n", "\u00e9", "ሰ", "\uD83D\uDD11", "=", "'", "\\", "\u0000")

    private fun randomText(random: Random, length: Int) = buildString { repeat(length) { append(alphabet[random.nextInt(alphabet.size)]) } }

    @Test fun garbageNeverThrowsAndNeverInventsOrLosesText() {
        val random = Random(20261206)
        repeat(3000) {
            val text = randomText(random, random.nextInt(0, 80))
            val table = CsvCodec.parse(text)
            // Every character of the input that is not structure ends up in some field: nothing is dropped silently.
            val payload = table.rows.flatten().joinToString("")
            val structural = setOf(table.delimiter, '\n', '\r', '"')
            val expectedLetters = text.filter { it !in structural }
            val gotLetters = payload.filter { it !in structural }
            assertEquals("input: ${text.map { it.code }}", expectedLetters.length, gotLetters.length)
        }
    }

    @Test fun anyTableWrittenReadsBackIdentically() {
        val random = Random(7)
        repeat(1500) {
            val width = random.nextInt(1, 6)
            val table = List(random.nextInt(1, 8)) { List(width) { randomText(random, random.nextInt(0, 12)).replace("\u0000", "") } }
                // A record that is one empty field is a blank line by definition.
                .filterNot { it.size == 1 && it[0].isEmpty() }
            if (table.isEmpty()) return@repeat
            val back = CsvCodec.parse(CsvCodec.decode(CsvCodec.write(table)), delimiter = ',').rows
            assertEquals(table, back)
        }
    }

    @Test fun randomBytesNeverCrashTheDecoderOrTheParser() {
        val random = Random(99)
        repeat(500) {
            val bytes = ByteArray(random.nextInt(0, 300)).also(random::nextBytes)
            CsvCodec.parse(CsvCodec.decode(bytes), maxRows = 50)
        }
    }

    @Test fun aHugeSingleFieldAndManyRowsStayBounded() {
        val big = "x".repeat(2_000_000)
        assertEquals(big.length, rows("a\n$big\n")[1][0].length)
        val many = buildString { repeat(100_000) { append("r$it\n") } }
        val table = CsvCodec.parse(many, maxRows = 1000)
        assertEquals(1000, table.rows.size)
        assertTrue(table.truncated)
    }
}
