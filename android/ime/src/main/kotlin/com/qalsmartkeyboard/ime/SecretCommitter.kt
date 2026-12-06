package com.qalsmartkeyboard.ime

import java.nio.CharBuffer

/**
 * The one way a value from the password vault reaches the focused field (ADR 0051). It goes straight to the
 * InputConnection ([commit]): never through the composer, the [com.qalsmartkeyboard.ime.userdict.WordLearner], the
 * candidate strip, the clipboard or the clipboard history, and nothing keeps a copy. What the person typed before the tap
 * is committed first, as typed, so the value lands after it; afterwards the controller forgets the open word and the word
 * before it ([KeyboardController.onSecretCommitted]) and reads no text around the cursor, so the value is neither learned
 * nor used for suggestions. The characters are wrapped, not copied into a String of our own; the caller overwrites them.
 */
class SecretCommitter(
    private val controller: KeyboardController,
    /** Commits text through the current InputConnection; false when there is none or the editor refused it. */
    private val commit: (CharSequence) -> Boolean,
    /** The cursor the adapter expects is stale after an edit it did not make ([InputConnectionAdapter.editedExternally]). */
    private val afterCommit: () -> Unit,
) {
    fun commit(chars: CharArray): Boolean {
        if (chars.isEmpty()) return false
        controller.commitComposition()
        val ok = try {
            commit(CharBuffer.wrap(chars))
        } catch (e: RuntimeException) {
            false
        }
        afterCommit()
        controller.onSecretCommitted()
        return ok
    }
}
