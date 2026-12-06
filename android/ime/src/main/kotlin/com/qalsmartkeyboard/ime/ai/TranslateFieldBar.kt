package com.qalsmartkeyboard.ime.ai

import android.content.Context
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.editor.EditorStrip

/**
 * Shown in the bar's place while the keys type into the translate box or into a language list's search (ADR 0052, the
 * translate counterpart of [AiFieldBar]): the text as a one-line editable field, a small count near the limit, the
 * microphone, and one button that says what it does — **Translate** while the box has text to send (it sends and brings the
 * panel back with the output), **Done** otherwise (the box is empty, or the language search). Enter translates too; Back and
 * the emoji key return to the panel without sending. Exactly the bar's own height (a compact [EditorStrip]), so the
 * keyboard under it keeps the typing keyboard's height.
 */
class TranslateFieldBar(context: Context) : EditorStrip(context, compact = true) {
    var controller: TranslateController? = null

    /** Re-reads what is typed into. Cheap: called on every key while typing (the editor redraws by itself). */
    fun render() {
        val c = controller ?: return
        val e = field.editor
        if (c.searching) {
            val hint = context.getString(R.string.translate_search_languages)
            e.buffer = c.search.buffer
            e.hint = hint
            e.describe = { t -> if (t.isEmpty()) hint else context.getString(R.string.emoji_search_field, t) }
            countText = null
            countWarn = false
            doneText = context.getString(R.string.wordart_done)
            return
        }
        val hint = context.getString(R.string.translate_hint)
        e.buffer = c.input.buffer
        e.hint = hint
        e.describe = { t -> if (t.isEmpty()) hint else context.getString(R.string.translate_input_spoken, t) }
        countWarn = c.input.overLimit
        countText = if (c.input.length * 5 >= c.input.limit * 4) AiMessages.count(c.input.length, c.input.limit) else null
        doneText = context.getString(if (c.input.isBlank) R.string.wordart_done else R.string.ai_translate)
    }
}
