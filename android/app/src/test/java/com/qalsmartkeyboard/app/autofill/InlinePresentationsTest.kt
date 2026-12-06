package com.qalsmartkeyboard.app.autofill

import android.app.Application
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
import android.util.Size
import android.view.autofill.AutofillId
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.inline.InlinePresentationSpec
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.passwordmanager.PasswordVaultRepository
import com.qalsmartkeyboard.data.passwordvault.VaultEntryPayload
import com.qalsmartkeyboard.ime.InlineSuggestionsSupport
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Inline chips in the keyboard (ADR 0051, R2 P4): which datasets get one, what a chip says (never a password), the pinned
 * "Search Zekey" and "Unlock Zekey", and nothing inline when the keyboard did not ask.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InlinePresentationsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val cert = "AB".repeat(32)
    private val bank = RequestOrigin("com.example.bank", cert, isBrowser = false, verifiedWebHost = null)

    private fun aid(n: Int): AutofillId =
        AutofillId::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType).apply { isAccessible = true }.newInstance(n)

    private class Node(
        val id: AutofillId? = null,
        override val inputType: Int = TYPE_CLASS_TEXT,
        override val autofillHints: List<String> = emptyList(),
        override val children: List<FormNode> = emptyList(),
    ) : FormNode {
        override val htmlAttributes: Map<String, String> get() = emptyMap()
        override val autofillId: AutofillId? get() = id
        override val webDomain: String? get() = null
        override val webScheme: String? get() = null
        override val isVisible: Boolean get() = true
        override val isTextField: Boolean get() = id != null
        override val idEntry: String? get() = null
        override val hint: String? get() = null
    }

    private fun form(vararg fields: Node) = AutofillForm.parse("com.example.bank", listOf(Node(children = fields.toList())))
    private fun user(n: Int) = Node(aid(n), autofillHints = listOf("username"))
    private fun pw(n: Int, hint: String? = null) = Node(aid(n), TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD, listOfNotNull(hint))
    private val login get() = form(user(1), pw(2))
    private val signUp get() = form(user(1), pw(2, "newPassword"), pw(3, "newPassword"))

    private fun entry(name: String, pw: String, username: String = "alice@example.com") = PasswordVaultRepository.EntryView(UUID.randomUUID(), VaultEntryPayload(
        kind = VaultEntryPayload.Kind.LOGIN, websiteName = name, username = username, password = pw,
        androidPackageNames = listOf("com.example.bank"), signingCertificates = listOf(cert), createdAt = 1, updatedAt = 1,
    ), 1)

    private fun keyboardRequest(max: Int = InlineSuggestionsSupport.MAX_SUGGESTIONS): InlineSuggestionsRequest {
        val spec = InlineSuggestionsSupport.spec(app, ThemeCatalog.classic(true))
        return InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(max).build()
    }

    @Suppress("UNCHECKED_CAST")
    private fun datasets(r: FillResponse) = (r.javaClass.getMethod("getDatasets").invoke(r) as List<Dataset>?).orEmpty()

    private fun inlineOf(d: Dataset): InlinePresentation? =
        Dataset::class.java.getDeclaredField("mInlinePresentation").apply { isAccessible = true }.get(d) as InlinePresentation?

    private fun inlineOf(r: FillResponse): InlinePresentation? =
        r.javaClass.getMethod("getInlinePresentation").invoke(r) as InlinePresentation?

    private fun content(p: InlinePresentation) = InlineSuggestionUi.fromSlice(p.slice)!!

    // ------------------------------------------------------------------ the allotment (pure)

    @Test fun loginsComeFirstAndASlotEachIsKeptForTheGeneratorAndTheSearch() {
        assertEquals(InlineChipRules.Allotment(4, generator = true, search = true), InlineChipRules.allot(6, 20, generator = true, search = true))
        assertEquals(InlineChipRules.Allotment(2, generator = false, search = true), InlineChipRules.allot(6, 2, generator = false, search = true))
        assertEquals(InlineChipRules.Allotment(0, generator = true, search = true), InlineChipRules.allot(6, 0, generator = true, search = true))
        // Too few slots: the logins first, then the generator, then the search.
        assertEquals(InlineChipRules.Allotment(1, generator = false, search = false), InlineChipRules.allot(1, 3, generator = true, search = true))
        assertEquals(InlineChipRules.Allotment(2, generator = false, search = false), InlineChipRules.allot(2, 3, generator = true, search = true))
        assertEquals(InlineChipRules.Allotment(1, generator = true, search = true), InlineChipRules.allot(3, 3, generator = true, search = true))
        assertEquals(InlineChipRules.Allotment(0, generator = true, search = false), InlineChipRules.allot(1, 0, generator = true, search = true))
        assertEquals(InlineChipRules.Allotment(0, generator = false, search = false), InlineChipRules.allot(0, 3, generator = true, search = true))
        assertEquals(6, InlineChipRules.allot(6, 20, generator = true, search = true).total)
    }

    // ------------------------------------------------------------------ the responses

    @Test fun withoutTheKeyboardsRequestNoDatasetCarriesAChip() {
        val r = AutofillResponses.fillResponse(app, login, bank, listOf(entry("Bank", "pw-1")), 3, manual = false)!!
        assertTrue(datasets(r).all { inlineOf(it) == null })
        assertNull(inlineOf(AutofillResponses.authentication(app, login, 3, manual = false)))
    }

    @Test fun loginsGetChipsWithANameAndAMaskedLoginAndSearchIsPinnedLast() = checkLoginChips()

    @Test @Config(sdk = [30])
    fun loginsGetChipsOnAndroid11Too() = checkLoginChips()

    private fun checkLoginChips() {
        val entries = (1..8).map { entry("Bank $it", "secret-$it") }
        val r = AutofillResponses.fillResponse(app, login, bank, entries, 3, manual = false, inlineRequest = keyboardRequest())!!
        val all = datasets(r)
        assertEquals(9, all.size) // 8 logins and Search Zekey in the dropdown
        val chips = all.map { inlineOf(it) }
        // Max 6: five logins and the pinned search.
        assertEquals(5, chips.take(8).count { it != null })
        val search = chips.last()!!
        assertTrue(search.isPinned)
        assertEquals(app.getString(R.string.pm_search_zekey), content(search).contentDescription.toString())
        val first = chips.first()!!
        assertFalse(first.isPinned)
        val c = content(first)
        assertEquals("Bank 1", c.title.toString())
        assertEquals("al•••@example.com", c.subtitle.toString())
        // No chip carries a password, in its text or its description.
        for (p in chips.filterNotNull()) {
            val ct = content(p)
            val text = "${ct.title} ${ct.subtitle} ${ct.contentDescription}"
            assertFalse(text, text.contains("secret"))
        }
    }

    @Test fun aSignUpFormGetsTheGeneratorChipBeforeTheSearch() {
        val r = AutofillResponses.fillResponse(app, signUp, bank, emptyList(), 3, manual = true, inlineRequest = keyboardRequest())!!
        val chips = datasets(r).map { inlineOf(it) }
        val generator = chips.single { it != null && !it.isPinned }!!
        assertEquals(app.getString(R.string.pm_suggest_password), content(generator).title.toString())
    }

    @Test fun theLockedResponseShowsAPinnedUnlockChip() {
        val r = AutofillResponses.authentication(app, login, 3, manual = false, inlineRequest = keyboardRequest())
        val chip = inlineOf(r)
        assertNotNull(chip)
        assertTrue(chip!!.isPinned)
        assertEquals(app.getString(R.string.pm_unlock_zekey), content(chip).title.toString())
    }

    @Test fun aSpecWithoutTheV1StyleGetsNoChip() {
        val plain = InlinePresentationSpec.Builder(Size(10, 10), Size(100, 10)).build()
        val request = InlineSuggestionsRequest.Builder(listOf(plain)).setMaxSuggestionCount(6).build()
        val r = AutofillResponses.fillResponse(app, login, bank, listOf(entry("Bank", "pw")), 3, manual = false, inlineRequest = request)!!
        assertTrue(datasets(r).all { inlineOf(it) == null })
        assertNull(inlineOf(AutofillResponses.authentication(app, login, 3, manual = false, inlineRequest = request)))
    }

    @Test @Config(sdk = [26])
    fun beforeAndroid11TheRequestIsIgnored() {
        assertNull(inlineChipsFor(app, Any()))
        val r = AutofillResponses.fillResponse(app, login, bank, listOf(entry("Bank", "pw")), 3, manual = false, inlineRequest = Any())!!
        assertEquals(2, datasets(r).size)
    }
}
