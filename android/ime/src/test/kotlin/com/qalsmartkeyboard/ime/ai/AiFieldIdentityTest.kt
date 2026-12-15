package com.qalsmartkeyboard.ime.ai

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import com.qalsmartkeyboard.ime.InputProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** AI texts follow a restarted field, never another field of the same app (ADR 0052 decision 5). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiFieldIdentityTest {
    private val plain = InputType.TYPE_CLASS_TEXT
    private val web = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT

    private fun field(pkg: String = "com.chat", id: Int = 0x7f0a0012, hint: String? = null, name: String? = null, label: String? = null, type: Int = plain): AiFieldIdentity {
        val info = EditorInfo().apply {
            packageName = pkg; fieldId = id; hintText = hint; fieldName = name; this.label = label; inputType = type
        }
        return AiFieldIdentity.of(info, InputProfile.from(type, 0, false, 0))
    }

    @Test fun theSameLayoutFieldRestartedIsTheSameField() {
        assertTrue(field().provenSameAs(field()))
        assertTrue("a generated id with the field's own hint", field(id = 12, hint = "Message").provenSameAs(field(id = 12, hint = "Message")))
    }

    @Test fun anyDifferenceIsAnotherField() {
        assertFalse("the first field", field().provenSameAs(null))
        assertFalse(field(pkg = "com.other").provenSameAs(field()))
        assertFalse(field(id = 0x7f0a0013).provenSameAs(field()))
        assertFalse(field(hint = "To").provenSameAs(field(hint = "Message")))
        assertFalse(field(name = "subject").provenSameAs(field(name = "body")))
        assertFalse(field(label = "Subject").provenSameAs(field(label = "Body")))
        assertFalse(field(type = plain or InputType.TYPE_TEXT_FLAG_MULTI_LINE).provenSameAs(field()))
    }

    @Test fun aBrowserPageNeverProvesTheSameField() {
        // One view and one id for every box of every site.
        assertFalse(field(type = web).provenSameAs(field(type = web)))
        assertFalse(field(id = View.NO_ID, type = web).provenSameAs(field(id = View.NO_ID, type = web)))
    }

    @Test fun composeAndFlutterFieldsWithoutADescriptionAreNotProven() {
        assertFalse("Compose: no id", field(id = View.NO_ID).provenSameAs(field(id = View.NO_ID)))
        assertFalse("Compose: no id, even with a hint", field(id = View.NO_ID, hint = "Note").provenSameAs(field(id = View.NO_ID, hint = "Note")))
        assertFalse("Flutter: one generated id for the whole screen", field(id = 12).provenSameAs(field(id = 12)))
    }
}
