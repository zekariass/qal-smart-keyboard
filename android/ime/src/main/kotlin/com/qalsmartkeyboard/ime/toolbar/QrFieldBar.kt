package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.ai.AiMessages
import com.qalsmartkeyboard.ime.editor.EditorStrip
import com.qalsmartkeyboard.ime.utilities.QrController
import com.qalsmartkeyboard.ime.utilities.QrKind

/**
 * Shown in the bar's place while the keys type the QR code's text (like [StickerFieldBar]): the field's name and its
 * count against the limit, the text as an editable field (cursor, selection, Cut / Copy / Paste, dictation) and Done.
 * A Wi-Fi code's text is multi-line (network name, then password); other kinds end the typing on Enter. A fixed height,
 * above the keys, so typing never resizes the keyboard or hides the field.
 */
class QrFieldBar(context: Context) : EditorStrip(context) {
    var controller: QrController? = null

    /** Re-reads the field being typed into. Cheap: called on every key while typing. */
    fun render() {
        val c = controller ?: return
        val name = context.getString(R.string.qr_field_name)
        val e = field.editor
        e.buffer = c.sourceField.buffer
        e.maxLines = if (c.kind == QrKind.WIFI) 3 else 1
        e.hint = context.getString(if (c.kind == QrKind.WIFI) R.string.qr_write_hint_wifi else R.string.qr_write_hint)
        e.describe = { t -> context.getString(R.string.ai_typing_field, name, t) }
        field.label = context.getString(R.string.ai_typing_label, name, AiMessages.count(c.sourceField.length, c.sourceField.limit))
    }
}
