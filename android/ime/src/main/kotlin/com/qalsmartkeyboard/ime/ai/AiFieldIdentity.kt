package com.qalsmartkeyboard.ime.ai

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import com.qalsmartkeyboard.ime.InputProfile

/**
 * Which text field the AI tasks belong to (ADR 0052 decision 5): their texts are private and must never follow the person
 * into another field. Holds only what the app says about the field, never its content.
 *
 * Android restarts the input both when one field restarts (the app set its text) and when a view that draws many fields
 * moves between them: a browser page, Jetpack Compose, Flutter. There the view, so the field id, is the same for every
 * field. [provenSameAs] therefore answers true only when the description matches **and** can tell one field from another;
 * when in doubt the tasks are dropped.
 */
internal data class AiFieldIdentity(
    val packageName: String?,
    val fieldId: Int,
    val fieldName: String?,
    val hint: String?,
    val label: String?,
    val inputType: Int,
    val profile: InputProfile,
) {
    /** The id names one field: a layout resource's id, or a generated id together with the field's own hint or label. */
    private val namesOneField: Boolean
        get() = when {
            fieldId == View.NO_ID || fieldId == 0 -> false
            isWebText(inputType) -> false // one view, one id, for every box of every page
            fieldId ushr RESOURCE_PACKAGE_SHIFT != 0 -> true
            else -> !hint.isNullOrBlank() || !label.isNullOrBlank()
        }

    fun provenSameAs(last: AiFieldIdentity?): Boolean = this == last && namesOneField

    companion object {
        /** Ids from `R.id` carry their package in the top byte; `View.generateViewId()` leaves it zero. */
        private const val RESOURCE_PACKAGE_SHIFT = 24

        fun of(info: EditorInfo, profile: InputProfile) = AiFieldIdentity(
            info.packageName, info.fieldId, info.fieldName, info.hintText?.toString(), info.label?.toString(), info.inputType, profile,
        )

        private fun isWebText(inputType: Int): Boolean =
            inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
                when (inputType and InputType.TYPE_MASK_VARIATION) {
                    InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT,
                    InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                    InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> true
                    else -> false
                }
    }
}
