package com.qalsmartkeyboard.ime.ai

/** A clipboard whose description and content the test sets; counts every content read. */
class FakeClipboard(var state: ClipAvailability = ClipAvailability.NONE, var content: String? = null) : AiClipboard {
    var descriptionReads = 0
    var contentReads = 0
    val copies = ArrayList<String>()

    /** What was copied as an AI result (sensitive on the device); also in [copies]. */
    val resultCopies = ArrayList<String>()
    var copyWorks = true

    override fun availability(): ClipAvailability {
        descriptionReads++
        return state
    }

    override fun readText(): String? {
        contentReads++
        return if (state == ClipAvailability.TEXT) content else null
    }

    override fun copy(text: String): Boolean {
        if (copyWorks) copies += text
        return copyWorks
    }

    override fun copyResult(text: String): Boolean {
        if (copyWorks) resultCopies += text
        return copy(text)
    }
}

/** An [AiEditor] with a selection and a whole-field text, recording what was applied. */
class FakeAiEditor(var selection: String? = null, var fieldText: String = "") : AiEditor {
    /** False: the editor cannot prove it reports its whole text ([allText] answers null); the text before the cursor still works. */
    var wholeFieldKnown = true

    val inserted = ArrayList<String>()
    val replaced = ArrayList<Pair<String, String>>()
    var allTextReads = 0
    var commits = 0

    override fun commitComposition() { commits++ }
    override fun selectedText(): String? = selection
    override fun textBeforeCursor(n: Int): String? = fieldText.takeLast(n)
    override fun replaceSelection(expected: String, replacement: String): Boolean {
        if (selection != expected) return false
        replaced += expected to replacement
        selection = null
        return true
    }
    override fun replaceBeforeCursor(expected: String, replacement: String): Boolean {
        if (!fieldText.endsWith(expected)) return false
        replaced += expected to replacement
        fieldText = fieldText.dropLast(expected.length) + replacement
        return true
    }
    override fun insertAtCursor(text: String): Boolean {
        inserted += text
        return true
    }
    override fun allText(max: Int): String? {
        allTextReads++
        return if (wholeFieldKnown) fieldText.take(max) else null
    }
    override fun replaceAll(expected: String, replacement: String): Boolean {
        if (fieldText != expected) return false
        replaced += expected to replacement
        fieldText = replacement
        return true
    }
}
