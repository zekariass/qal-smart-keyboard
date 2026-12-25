package com.qalsmartkeyboard.app.settings

import java.text.Normalizer
import java.util.Locale

/**
 * The matching of the settings search (U3.7), with no Android dependency.
 *
 * Latin text is compared without regard to case and accents ("Qindaa\u2019ina" finds "qindaa'ina", "cafe" finds "café").
 * Ge'ez text (and any other non-Latin script) is compared as plain NFC text: nothing is folded, so a Ge'ez combining mark
 * is never dropped. A query of several words matches when every word matches somewhere in the title, the extra words or
 * the language's name; the words need not be next to each other.
 */
internal object SettingsSearch {
    /** [text] folded for comparison; [start]/[end] map each folded char to the range of the original (NFC) text it came from. */
    class Folded(val text: String, val start: IntArray, val end: IntArray)

    private fun isLatinLetter(cp: Int) = Character.isLetter(cp) && Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN

    private fun isMark(cp: Int) = Character.getType(cp) == Character.NON_SPACING_MARK.toInt()

    fun fold(original: String): Folded {
        val nfc = Normalizer.normalize(original, Normalizer.Form.NFC)
        val text = StringBuilder()
        val start = ArrayList<Int>()
        val end = ArrayList<Int>()
        var i = 0
        var afterLatin = false
        while (i < nfc.length) {
            val cp = nfc.codePointAt(i)
            val next = i + Character.charCount(cp)
            if (isMark(cp) && afterLatin) { // an accent written as its own code point
                i = next
                continue
            }
            val latin = isLatinLetter(cp)
            val folded = when {
                latin -> Normalizer.normalize(String(Character.toChars(cp)).lowercase(Locale.ROOT), Normalizer.Form.NFD)
                    .filter { !isMark(it.code) }
                cp == '\u2019'.code || cp == '\u02BC'.code || cp == '\u2018'.code -> "'" // the Afaan Oromoo hudhaa, straight or curly
                else -> String(Character.toChars(cp)).lowercase(Locale.ROOT)
            }
            for (c in folded) {
                text.append(c)
                start += i
                end += next
            }
            afterLatin = latin
            i = next
        }
        return Folded(text.toString(), start.toIntArray(), end.toIntArray())
    }

    /** The words of a query, folded; empty for a blank query. */
    fun tokens(query: String): List<String> =
        Normalizer.normalize(query, Normalizer.Form.NFC).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { fold(it).text }.filter { it.isNotEmpty() }

    /** A searchable entry: its resolved [title], the extra words and the names of its language. */
    class Item(val title: String, val keywords: List<String>, val extras: List<String>) {
        val foldedTitle = fold(title)
        val foldedKeywords = keywords.map { fold(it) }
        val foldedExtras = extras.map { fold(it) }
    }

    /** [score] orders the hits (higher first); [titleRanges] are the ranges of [Item.title] to highlight, merged and sorted. */
    class Match(val score: Int, val titleRanges: List<IntRange>)

    private fun wordStart(text: String, index: Int) = index == 0 || !text[index - 1].isLetterOrDigit()

    /** How [item] matches [tokens]: null if any word is missing. */
    fun match(item: Item, tokens: List<String>): Match? {
        if (tokens.isEmpty()) return null
        var score = 0
        val ranges = ArrayList<IntRange>()
        for (token in tokens) {
            val inTitle = item.foldedTitle.text.indexOf(token)
            if (inTitle >= 0) {
                score += when {
                    inTitle == 0 -> 120
                    wordStart(item.foldedTitle.text, inTitle) -> 100
                    else -> 60
                }
                ranges += item.foldedTitle.start[inTitle] until item.foldedTitle.end[inTitle + token.length - 1]
                continue
            }
            val bestKeyword = item.foldedKeywords.maxOfOrNull { k ->
                val at = k.text.indexOf(token)
                when {
                    at < 0 -> 0
                    wordStart(k.text, at) -> 40
                    else -> 25
                }
            } ?: 0
            if (bestKeyword > 0) {
                score += bestKeyword
                continue
            }
            if (item.foldedExtras.any { it.text.contains(token) }) {
                score += 10
                continue
            }
            return null
        }
        return Match(score, merge(ranges))
    }

    private fun merge(ranges: List<IntRange>): List<IntRange> {
        val sorted = ranges.sortedBy { it.first }
        val out = ArrayList<IntRange>()
        for (r in sorted) {
            val last = out.lastOrNull()
            if (last != null && r.first <= last.last + 1) out[out.lastIndex] = last.first..maxOf(last.last, r.last) else out += r
        }
        return out
    }

    /** The indices of [items] that match [query], best first (ties keep the index order), with how they match. */
    fun search(items: List<Item>, query: String): List<Pair<Int, Match>> {
        val tokens = tokens(query)
        if (tokens.isEmpty()) return emptyList()
        return items.mapIndexedNotNull { index, item -> match(item, tokens)?.let { index to it } }
            .sortedWith(compareByDescending<Pair<Int, Match>> { it.second.score }.thenBy { it.first })
    }
}
