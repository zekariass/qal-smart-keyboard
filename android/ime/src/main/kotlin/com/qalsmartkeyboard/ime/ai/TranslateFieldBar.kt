package com.qalsmartkeyboard.ime.ai

import android.content.Context
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.editor.EditorStrip

/**
 * Shown in the bar's place while the keys type into a language list's search (ADR 0040, ADR 0052; the translate
 * counterpart of [AiFieldBar]): the query as a one-line editable field and Done. Enter and Done bring the (filtered) list
 * back; Back too. Exactly the bar's own height (a compact [EditorStrip]), so the keyboard under it keeps the typing
 * keyboard's height. (U2.2: translate mode has no text box of its own any more; the keys type into the app's field.)
 */
class TranslateFieldBar(context: Context) : EditorStrip(context, compact = true) {
    var controller: TranslateController? = null

    /** Re-reads the query. Cheap: called on every key while typing (the editor redraws by itself). */
    fun render() {
        val c = controller ?: return
        val e = field.editor
        val hint = context.getString(R.string.translate_search_languages)
        e.buffer = c.search.buffer
        e.hint = hint
        e.describe = { t -> if (t.isEmpty()) hint else context.getString(R.string.emoji_search_field, t) }
        countText = null
        countWarn = false
        doneText = context.getString(R.string.wordart_done)
    }
}
