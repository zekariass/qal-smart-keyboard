package com.qalsmartkeyboard.ime.ai

import android.content.Context
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.editor.EditorStrip

/**
 * Shown in the bar's place while the keys type into an AI panel field ("Type it", ADR 0031 §4): the text as an editable
 * one-line field (ADR 0038: tap to move the cursor, long press or double tap to select, the keys write at the cursor, the
 * microphone dictates at the cursor; its hint is the field's name), a small count near the limit, and Done. Done, Enter
 * on a one-line field, the emoji key and Back return to the panel. ADR 0052: exactly the bar's own height (a compact
 * [EditorStrip]), so typing into an AI field never makes the keyboard taller than the typing keyboard; the full text
 * is in the panel, one tap back. No selection action row here (Paste is a chip of the panels).
 */
class AiFieldBar(context: Context) : EditorStrip(context, compact = true) {
    var workspace: AiWorkspace? = null

    /** Re-reads the field being typed into. Cheap: called on every key while typing (the editor redraws by itself). */
    fun render() {
        val w = workspace ?: return
        val f = w.typingField ?: return
        val name = fieldLabel(w)
        val e = field.editor
        e.buffer = f.buffer
        e.hint = name
        e.describe = { t -> context.getString(R.string.ai_typing_field, name, t) }
        e.contentDescription = context.getString(R.string.ai_typing_label, name, AiMessages.count(f.length, f.limit))
        // The count shows once it matters (80 % of the limit); over it, in the caution colour.
        countWarn = f.overLimit
        countText = if (f.length * 5 >= f.limit * 4) AiMessages.count(f.length, f.limit) else null
    }

    private fun fieldLabel(w: AiWorkspace): String = context.getString(
        when (w.screen) {
            AiScreen.ASSIST -> when (w.assist.typing) {
                AiAssistField.NOTE -> R.string.ai_reply_note_label
                else -> R.string.ai_source_typed
            }
            AiScreen.EMAIL -> when (w.email.typing) {
                AiEmailField.INSTRUCTIONS -> R.string.ai_email_instructions_new
                AiEmailField.ORIGINAL -> R.string.ai_email_original_label
                AiEmailField.DRAFT -> R.string.ai_email_draft_label
                AiEmailField.RECIPIENT -> R.string.ai_email_recipient
                AiEmailField.SENDER -> R.string.ai_email_sender
                AiEmailField.SUBJECT -> R.string.ai_email_subject
                AiEmailField.BODY, null -> R.string.ai_email_body
            }
            AiScreen.CHAT -> R.string.chat_message_label
            AiScreen.CLOSED -> R.string.ai_source_typed
        },
    )

    internal val textView: com.qalsmartkeyboard.ime.editor.EditorView get() = this.field.editor
}
