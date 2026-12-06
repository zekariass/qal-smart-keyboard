package com.qalsmartkeyboard.data.passwordvault

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * CSV for password import and export: RFC 4180 with the leniency real exports need, and no failure mode that drops data.
 *
 * Reading never throws and never discards a record silently: quoted fields may hold the delimiter, quotes (doubled) and line
 * breaks; CRLF, LF and CR all end a record; a quote inside an unquoted field is kept as text; text after a closing quote is
 * kept; a quote that is never closed keeps everything up to the end of the input as that field and is reported by
 * [Table.unterminatedQuote]. Only completely empty lines are skipped (they carry no data). The result is bounded by
 * `maxRows`, and [Table.truncated] says when more records were present.
 */
object CsvCodec {
    class Table(
        val rows: List<List<String>>,
        /** More records followed the `maxRows` that were returned. */
        val truncated: Boolean,
        /** A quoted field was still open at the end of the input. */
        val unterminatedQuote: Boolean,
        val delimiter: Char,
    )

    /**
     * Text of a CSV file's bytes. A byte-order mark (UTF-8 or UTF-16) is honoured and dropped. Input that is not valid UTF-8
     * is read as Windows-1252, which is what older spreadsheet exports use, instead of replacing characters.
     */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        val offset = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
        val text = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset)).toString()
        } catch (e: CharacterCodingException) {
            String(bytes, offset, bytes.size - offset, WINDOWS_1252)
        }
        return text.removePrefix(BYTE_ORDER_MARK)
    }

    /** U+FEFF, spelled by code so the source file holds no byte-order mark. */
    private val BYTE_ORDER_MARK = 0xFEFF.toChar().toString()

    private val WINDOWS_1252: Charset = Charset.forName("windows-1252")

    /** The delimiter of the first record: whichever of comma, semicolon and tab occurs most outside quotes (comma on a tie). */
    fun detectDelimiter(text: CharSequence): Char {
        var commas = 0
        var semicolons = 0
        var tabs = 0
        var inQuotes = false
        for (c in text) {
            if (c == '"') inQuotes = !inQuotes
            else if (!inQuotes) when (c) {
                ',' -> commas++
                ';' -> semicolons++
                '\t' -> tabs++
                '\n', '\r' -> return pick(commas, semicolons, tabs)
            }
        }
        return pick(commas, semicolons, tabs)
    }

    private fun pick(commas: Int, semicolons: Int, tabs: Int): Char = when {
        commas >= semicolons && commas >= tabs -> ','
        semicolons >= tabs -> ';'
        else -> '\t'
    }

    fun parse(text: CharSequence, maxRows: Int = Int.MAX_VALUE, delimiter: Char = detectDelimiter(text)): Table {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var afterQuote = false
        var truncated = false

        fun endField() {
            row.add(field.toString())
            field.setLength(0)
            afterQuote = false
        }

        // Returns false when the row limit is hit and reading must stop.
        fun endRecord(): Boolean {
            endField()
            val blank = row.size == 1 && row[0].isEmpty()
            val finished = row
            row = ArrayList()
            if (blank) return true
            if (rows.size >= maxRows) {
                truncated = true
                return false
            }
            rows.add(finished)
            return true
        }

        var i = 0
        val n = text.length
        loop@ while (i < n) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                        afterQuote = true
                    }
                } else {
                    field.append(c)
                }
            } else when {
                c == '"' && field.isEmpty() && !afterQuote -> inQuotes = true
                c == delimiter -> endField()
                c == '\r' -> {
                    if (i + 1 < n && text[i + 1] == '\n') i++
                    if (!endRecord()) break@loop
                }
                c == '\n' -> if (!endRecord()) break@loop
                else -> field.append(c)
            }
            i++
        }
        val open = inQuotes
        if (!truncated && (field.isNotEmpty() || row.isNotEmpty() || afterQuote || open)) endRecord()
        return Table(rows, truncated, open, delimiter)
    }

    /**
     * One CSV record per element, CRLF between them, UTF-8 without a byte-order mark (what Chrome writes). A field is quoted
     * when it holds a comma, semicolon, tab, quote, line break, or leading or trailing space, so [parse] returns it unchanged.
     */
    fun write(rows: List<List<String>>): ByteArray {
        val out = StringBuilder()
        for (row in rows) {
            row.forEachIndexed { index, value ->
                if (index > 0) out.append(',')
                out.append(quote(value))
            }
            out.append("\r\n")
        }
        return out.toString().toByteArray(Charsets.UTF_8)
    }

    private fun quote(value: String): String {
        val needs = value.any { it == ',' || it == ';' || it == '\t' || it == '"' || it == '\n' || it == '\r' } ||
            value.startsWith(' ') || value.endsWith(' ')
        return if (needs) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }
}
