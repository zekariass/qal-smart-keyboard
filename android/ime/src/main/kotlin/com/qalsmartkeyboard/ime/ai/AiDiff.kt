package com.qalsmartkeyboard.ime.ai

/**
 * The word-level difference between the text sent and the result (U2.1 "Show changes"), computed on the device: nothing is
 * sent or logged. Words keep their punctuation ("friday" → "Friday?" is one change); whitespace runs and the Ethiopic
 * word and sentence marks (፡ ። ፣ ፤ ፥ ፦ ፧) are separators of their own, so Ge'ez text written with either spaces or
 * the traditional word mark diffs word by word. Pure Kotlin, JVM-testable.
 */
object AiDiff {
    enum class Kind { SAME, REMOVED, ADDED }

    /** One run of the merged text: [text] as it reads, and whether it was kept, removed from the original or added. */
    data class Segment(val kind: Kind, val text: String)

    /**
     * Above this many tokens on either side the longest-common-subsequence table is not built (it grows with the product
     * of both sizes); the whole original is then shown removed and the whole result added. A keyboard message is far
     * below it (5,000 characters is the request limit, about 1,000 words and as many separators).
     */
    const val MAX_TOKENS = 2_500

    /** The segments that turn [original] into [result], in reading order; adjacent runs of one kind are merged. */
    fun diff(original: String, result: String): List<Segment> {
        val a = tokens(original)
        val b = tokens(result)
        if (a.size > MAX_TOKENS || b.size > MAX_TOKENS) {
            return merge(listOf(Segment(Kind.REMOVED, original), Segment(Kind.ADDED, result)).filter { it.text.isNotEmpty() })
        }
        // Common prefix and suffix first: most AI edits touch a few words, so the table stays small.
        var start = 0
        while (start < a.size && start < b.size && a[start] == b[start]) start++
        var endA = a.size
        var endB = b.size
        while (endA > start && endB > start && a[endA - 1] == b[endB - 1]) {
            endA--
            endB--
        }
        val out = ArrayList<Segment>()
        for (i in 0 until start) out += Segment(Kind.SAME, a[i])
        val n = endA - start
        val m = endB - start
        // lcs[i][j]: the longest common subsequence of a[start+i ..] and b[start+j ..] (flattened).
        val w = m + 1
        val lcs = IntArray((n + 1) * w)
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                lcs[i * w + j] = if (a[start + i] == b[start + j]) lcs[(i + 1) * w + j + 1] + 1
                else maxOf(lcs[(i + 1) * w + j], lcs[i * w + j + 1])
            }
        }
        var i = 0
        var j = 0
        while (i < n && j < m) {
            val x = a[start + i]
            val y = b[start + j]
            when {
                x == y -> { out += Segment(Kind.SAME, x); i++; j++ }
                lcs[(i + 1) * w + j] >= lcs[i * w + j + 1] -> { out += Segment(Kind.REMOVED, x); i++ }
                else -> { out += Segment(Kind.ADDED, y); j++ }
            }
        }
        while (i < n) out += Segment(Kind.REMOVED, a[start + i++])
        while (j < m) out += Segment(Kind.ADDED, b[start + j++])
        for (k in endA until a.size) out += Segment(Kind.SAME, a[k])
        return merge(tidy(out))
    }

    /** Words removed and added (separators not counted), for the TalkBack summary. */
    fun counts(segments: List<Segment>): Pair<Int, Int> {
        fun words(kind: Kind) = segments.filter { it.kind == kind }.sumOf { s -> tokens(s.text).count { !isSeparator(it) } }
        return words(Kind.REMOVED) to words(Kind.ADDED)
    }

    /** Splits [text] into words and separators (whitespace runs, Ethiopic punctuation); concatenated they are [text]. */
    fun tokens(text: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val j = when {
                c.isWhitespace() -> { var k = i; while (k < text.length && text[k].isWhitespace()) k++; k }
                c in ETHIOPIC_MARKS -> i + 1
                else -> { var k = i; while (k < text.length && !text[k].isWhitespace() && text[k] !in ETHIOPIC_MARKS) k++; k }
            }
            out += text.substring(i, j)
            i = j
        }
        return out
    }

    private fun isSeparator(t: String) = t.isNotEmpty() && (t[0].isWhitespace() || t[0] in ETHIOPIC_MARKS)

    /**
     * A separator kept between a removed and an added word reads as part of the change: "hey can" → "Could" marks
     * "hey can" struck as one run, not "hey" struck, a kept space, "can" struck. A kept separator between two changes of
     * the same side becomes part of that side on both: removed and added.
     */
    private fun tidy(s: List<Segment>): List<Segment> {
        val out = ArrayList<Segment>(s.size)
        for (k in s.indices) {
            val seg = s[k]
            if (seg.kind == Kind.SAME && isSeparator(seg.text) && k > 0 && k < s.size - 1) {
                val before = s[k - 1].kind
                val after = s[k + 1].kind
                if (before != Kind.SAME && after != Kind.SAME) {
                    out += Segment(Kind.REMOVED, seg.text)
                    out += Segment(Kind.ADDED, seg.text)
                    continue
                }
            }
            out += seg
        }
        // Group: within a run of changes, all removals first, then all additions (reads "old new", not interleaved).
        val grouped = ArrayList<Segment>(out.size)
        var k = 0
        while (k < out.size) {
            if (out[k].kind == Kind.SAME) {
                grouped += out[k++]
                continue
            }
            val removed = StringBuilder()
            val added = StringBuilder()
            while (k < out.size && out[k].kind != Kind.SAME) {
                if (out[k].kind == Kind.REMOVED) removed.append(out[k].text) else added.append(out[k].text)
                k++
            }
            if (removed.isNotEmpty()) grouped += Segment(Kind.REMOVED, removed.toString())
            if (added.isNotEmpty()) grouped += Segment(Kind.ADDED, added.toString())
        }
        return grouped
    }

    private fun merge(s: List<Segment>): List<Segment> {
        val out = ArrayList<Segment>(s.size)
        for (seg in s) {
            val last = out.lastOrNull()
            if (last != null && last.kind == seg.kind) out[out.size - 1] = Segment(seg.kind, last.text + seg.text) else out += seg
        }
        return out
    }

    /** The Ethiopic word space and punctuation (U+1361..U+1368), separators like a space. */
    private val ETHIOPIC_MARKS = setOf('፡', '።', '፣', '፤', '፥', '፦', '፧', '፨')
}
