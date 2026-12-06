package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.editor.EditorStrip
import com.qalsmartkeyboard.ime.vault.VaultPanelController

/**
 * Shown in the bar's place while the keys type the vault panel's search (ADR 0051, like [QrFieldBar]): the field's name
 * with how many logins it finds, the search text, and Done (Enter ends it too). No microphone and no clipboard actions:
 * the search runs over login names in the app, and nothing typed here goes to the host app.
 */
class VaultFieldBar(context: Context) : EditorStrip(context) {
    var controller: VaultPanelController? = null

    init {
        micShown = false
    }

    /** Re-reads the search being typed. Cheap: called on every key while typing. */
    fun render() {
        val c = controller ?: return
        val name = context.getString(R.string.vault_search_field)
        val e = field.editor
        e.buffer = c.searchField.buffer
        e.maxLines = 1
        e.hint = context.getString(R.string.vault_search_hint)
        e.describe = { t -> context.getString(R.string.ai_typing_field, name, t) }
        val count = c.searchCount
        field.label = if (count == null) name else context.getString(R.string.ai_typing_label, name, context.resources.getQuantityString(R.plurals.vault_search_count, count, count))
    }
}
