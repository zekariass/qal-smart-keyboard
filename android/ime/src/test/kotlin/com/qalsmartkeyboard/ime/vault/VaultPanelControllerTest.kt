package com.qalsmartkeyboard.ime.vault

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.qalsmartkeyboard.ime.InputProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The vault panel's rules (ADR 0051), with a fake vault port and a fake keyboard service. */
class VaultPanelControllerTest {
    private class FakePort : VaultFillPort {
        var vault = VaultState.UNLOCKED
        val labels = mutableListOf<VaultLabel>()
        val linked = mutableMapOf<String, List<String>>()
        val secrets = mutableMapOf<Pair<String, FieldRole>, String>()
        val released = mutableListOf<CharArray>()
        val releases = mutableListOf<Triple<String, String, FieldRole>>()
        val confirmations = mutableListOf<Boolean>()
        var fromPlay = true
        val matchCalls = mutableListOf<String>()
        var unlockDone: ((Boolean) -> Unit)? = null
        var finished = 0
        var listener: (() -> Unit)? = null
        var failReads = false

        override fun state() = vault
        override fun requester(packageName: String) = when (packageName) {
            OWN -> VaultRequester.OWN_APP
            BROWSER -> VaultRequester.BROWSER
            else -> VaultRequester.APP
        }
        override fun identity(packageName: String) = RequesterIdentity("Label of $packageName", packageName, fromPlay)
        override fun matches(packageName: String): List<VaultLabel> {
            matchCalls += packageName
            if (failReads) error("read failed")
            if (vault != VaultState.UNLOCKED) return emptyList()
            val ids = linked[packageName].orEmpty()
            return labels.filter { it.id in ids }
        }
        override fun search(query: String): List<VaultLabel> {
            if (failReads) error("read failed")
            if (vault != VaultState.UNLOCKED) return emptyList()
            return labels.filter { query.isEmpty() || it.title.contains(query, true) }
        }
        override fun release(entryId: String, packageName: String, role: FieldRole, unlinkedConfirmed: Boolean): CharArray? {
            releases += Triple(entryId, packageName, role)
            confirmations += unlinkedConfirmed
            if (vault != VaultState.UNLOCKED || packageName == OWN) return null
            // Like the real port: an unlinked login's password only after the confirmation.
            if (role == FieldRole.PASSWORD && entryId !in linked[packageName].orEmpty() && !unlinkedConfirmed) return null
            return secrets[entryId to role]?.toCharArray()?.also { released += it }
        }
        override fun requestUnlock(onDone: (Boolean) -> Unit) {
            unlockDone = onDone
        }
        override fun addListener(listener: () -> Unit): AutoCloseable {
            this.listener = listener
            return AutoCloseable { this.listener = null }
        }
        override fun finished() {
            finished++
        }
    }

    private class FakeHost : VaultFillHost {
        var editor: VaultEditor? = null
        val committed = mutableListOf<String>()
        var accepts = true
        var nexts = 0
        var closes = 0
        var onClose: () -> Unit = {}

        override fun currentEditor() = editor
        override fun commitSecret(text: CharArray): Boolean {
            committed += String(text)
            return accepts
        }
        override fun nextField() {
            nexts++
        }
        override fun closePanel() {
            closes++
            onClose()
        }
    }

    private val port = FakePort()
    private var portOrNull: VaultFillPort? = port
    private val host = FakeHost()
    private val bg = ArrayDeque<Runnable>()
    private val main = ArrayDeque<Runnable>()
    private var now = 1_000L
    private var changes = 0
    private val c = VaultPanelController({ portOrNull }, host, { bg.addLast(it) }, { main.addLast(it) }, { now }) { changes++ }

    init {
        host.onClose = { c.close() } // the service's tools.close() closes the panel
    }

    private fun drain() {
        while (bg.isNotEmpty() || main.isNotEmpty()) {
            while (bg.isNotEmpty()) bg.removeFirst().run()
            while (main.isNotEmpty()) main.removeFirst().run()
        }
    }

    private fun profile(type: Int, action: Int = EditorInfo.IME_ACTION_DONE) = InputProfile.from(type, action, false, 0)

    private val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    private val email = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS

    private fun field(pkg: String = BANK, id: Int = 1, type: Int = password, action: Int = EditorInfo.IME_ACTION_DONE, hint: String? = null) =
        VaultEditor(pkg, id, type, InputProfile.from(type, action, false, 0, fieldHints = hint))

    private val visiblePassword = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    private val numberPassword = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD

    private fun login(id: String, title: String, login: Boolean = true, pw: Boolean = true) =
        VaultLabel(id, title, if (login) LoginMask.mask("$id@example.com") else "", login, pw)

    private fun withBankLogin() {
        port.labels += login("a", "Bank")
        port.labels += login("b", "Mail")
        port.linked[BANK] = listOf("a")
        port.secrets["a" to FieldRole.PASSWORD] = "pw-a"
        port.secrets["a" to FieldRole.USERNAME] = "a@example.com"
        port.secrets["b" to FieldRole.PASSWORD] = "pw-b"
        port.secrets["b" to FieldRole.USERNAME] = "b@example.com"
    }

    private fun openOn(f: VaultEditor) {
        host.editor = f
        c.open(f)
        drain()
    }

    private val ready get() = c.state as VaultPanelState.Ready

    @Test fun aPasswordFieldGetsOnlyThePasswordAndTheArrayIsOverwritten() {
        withBankLogin()
        openOn(field())
        assertEquals(ListMode.MATCHES, ready.mode)
        assertEquals(FieldRole.PASSWORD, ready.role)
        assertEquals(listOf("a"), ready.items.map { it.id })
        c.choose(ready.items.single())
        drain()
        assertEquals(listOf(Triple("a", BANK, FieldRole.PASSWORD)), port.releases)
        assertEquals(listOf("pw-a"), host.committed)
        assertTrue(port.released.single().all { it == '\u0000' })
        assertEquals(1, host.closes)
        assertFalse(c.isOpen)
        assertEquals(1, port.finished) // the keyboard's grace window ends after the password
    }

    @Test fun otherTextFieldsGetTheLoginNeverThePassword() {
        withBankLogin()
        openOn(field(type = email))
        assertEquals(FieldRole.USERNAME, ready.role)
        c.choose(ready.items.single())
        drain()
        assertEquals(listOf(FieldRole.USERNAME), port.releases.map { it.third })
        assertEquals(listOf("a@example.com"), host.committed)
    }

    @Test fun afterTheLoginTheNextPasswordFieldOpensThePanelOnTheSameLogin() {
        withBankLogin()
        openOn(field(id = 1, type = email, action = EditorInfo.IME_ACTION_NEXT))
        c.choose(ready.items.single())
        drain()
        assertEquals(1, host.nexts) // Enter is "Next" there: the keyboard moves on, nothing is submitted
        assertEquals(0, port.finished) // the grace window stays for the password
        val pw = field(id = 2)
        // Another app's field in between neither opens the panel nor ends the wait.
        assertFalse(c.onFieldStarted(field(pkg = "com.other", id = 9)))
        assertTrue(c.onFieldStarted(pw))
        openOn(pw)
        // One tap filled both fields: the login is linked to this app, so its password goes in as the field opens.
        assertEquals(listOf("a@example.com", "pw-a"), host.committed)
        assertEquals(listOf(FieldRole.USERNAME, FieldRole.PASSWORD), port.releases.map { it.third })
        assertFalse(c.isOpen)
        assertEquals(1, port.finished)
    }

    @Test fun theContinuedPasswordIsFilledOnceAndNeverWhileTheVaultIsLocked() {
        withBankLogin()
        openOn(field(id = 1, type = email, action = EditorInfo.IME_ACTION_NEXT))
        c.choose(ready.items.single())
        drain()
        port.vault = VaultState.LOCKED
        val pw = field(id = 2)
        assertTrue(c.onFieldStarted(pw))
        openOn(pw)
        assertEquals(VaultPanelState.Locked, c.state)
        assertEquals("a locked vault fills nothing", listOf("a@example.com"), host.committed)
    }

    @Test fun theContinuationEndsWhenItIsTooLate() {
        withBankLogin()
        openOn(field(type = email, action = EditorInfo.IME_ACTION_NEXT))
        c.choose(ready.items.single())
        drain()
        now += VaultPanelController.CONTINUE_MS + 1
        assertFalse(c.onFieldStarted(field(id = 2)))
        drain()
        assertEquals(1, port.finished)
    }

    @Test fun aFieldThatLostFocusIsNeverFilled() {
        withBankLogin()
        openOn(field())
        host.editor = field(id = 7)
        c.choose(ready.items.single())
        drain()
        assertTrue(port.releases.isEmpty())
        assertEquals(VaultNotice.FIELD_CHANGED, c.notice)
        assertTrue(host.committed.isEmpty())
    }

    @Test fun focusLostWhileTheValueWasReleasedDropsAndOverwritesIt() {
        withBankLogin()
        openOn(field())
        c.choose(ready.items.single())
        assertTrue(c.busy)
        host.editor = field(id = 7) // focus moves before the release arrives
        drain()
        assertEquals(1, port.releases.size)
        assertTrue(host.committed.isEmpty())
        assertTrue(port.released.single().all { it == '\u0000' })
        assertEquals(VaultNotice.FIELD_CHANGED, c.notice)
        assertTrue(c.isOpen)
    }

    @Test fun anEditorThatRefusesTheTextLeavesThePanelOpenWithANotice() {
        withBankLogin()
        openOn(field())
        host.accepts = false
        c.choose(ready.items.single())
        drain()
        assertEquals(VaultNotice.FAILED, c.notice)
        assertTrue(port.released.single().all { it == '\u0000' })
        assertTrue(c.isOpen)
    }

    @Test fun aLoginWithoutTheValueForTheFieldIsNotReleased() {
        port.labels += login("n", "No password", pw = false)
        port.linked[BANK] = listOf("n")
        openOn(field())
        c.choose(ready.items.single())
        drain()
        assertTrue(port.releases.isEmpty())
        assertEquals(VaultNotice.NOTHING_TO_FILL, c.notice)
    }

    @Test fun aLockBeforeTheTapShowsLockedAgain() {
        withBankLogin()
        openOn(field())
        port.vault = VaultState.LOCKED
        c.choose(ready.items.single())
        drain()
        assertTrue(host.committed.isEmpty())
        assertEquals(VaultNotice.LOCKED_AGAIN, c.notice)
        assertEquals(VaultPanelState.Locked, c.state)
    }

    @Test fun aLockWhileOpenDropsTheList() {
        withBankLogin()
        openOn(field())
        port.vault = VaultState.LOCKED
        port.listener!!.invoke()
        drain()
        assertEquals(VaultPanelState.Locked, c.state)
    }

    @Test fun unlockOpensTheAppScreenAndThePanelComesBackForTheSameField() {
        withBankLogin()
        port.vault = VaultState.LOCKED
        val f = field()
        openOn(f)
        assertEquals(VaultPanelState.Locked, c.state)
        c.unlock()
        drain()
        val done = port.unlockDone!!
        c.close() // the keyboard hides while Zekey's unlock screen is up
        drain()
        assertEquals(0, port.finished) // the wait keeps the grace window
        port.vault = VaultState.UNLOCKED
        done(true)
        drain()
        assertFalse(c.onFieldStarted(field(pkg = "com.qalsmartkeyboard.app.own", id = 3))) // the unlock screen's own field
        assertTrue(c.onFieldStarted(f))
        openOn(f)
        assertEquals(listOf("a"), ready.items.map { it.id })
    }

    @Test fun aCancelledUnlockSaysSoAndEndsTheWait() {
        port.vault = VaultState.LOCKED
        val f = field()
        openOn(f)
        c.unlock()
        drain()
        port.unlockDone!!(false)
        drain()
        assertEquals(VaultNotice.UNLOCK_FAILED, c.notice)
        assertFalse(c.busy)
        c.close()
        assertFalse(c.onFieldStarted(f))
    }

    @Test fun zekeysOwnScreensAreNeverFilled() {
        withBankLogin()
        openOn(field(pkg = OWN))
        assertEquals(VaultPanelState.OwnApp, c.state)
        assertTrue(port.matchCalls.isEmpty())
    }

    @Test fun aBrowserGetsNoAutomaticMatchAndNoListUntilTheSearch() {
        withBankLogin()
        port.linked[BROWSER] = listOf("a")
        openOn(field(pkg = BROWSER))
        assertTrue(port.matchCalls.isEmpty())
        assertEquals(ListMode.UNLINKED, ready.mode)
        assertTrue(ready.browser)
        assertTrue("V2 H1: never the whole vault by default", ready.items.isEmpty())
        assertEquals(BROWSER, ready.requester!!.packageName)
        c.beginTyping()
        c.searchField.set("bank")
        c.endTyping()
        drain()
        assertEquals(listOf("a"), ready.items.map { it.id })
        // Even in the results, a password goes in only after the line that names the browser.
        c.choose(ready.items.single())
        drain()
        assertEquals("a", ready.confirm!!.id)
        assertTrue(port.releases.isEmpty())
        c.confirmFill()
        drain()
        assertEquals(listOf(true), port.confirmations)
        assertEquals(listOf("pw-a"), host.committed)
    }

    @Test fun anUnlinkedAppIsNamedAndShownNoLoginUntilThePersonAsksForAll() {
        withBankLogin()
        port.fromPlay = false
        openOn(field(pkg = "com.unlinked"))
        assertEquals(ListMode.UNLINKED, ready.mode)
        assertFalse(ready.browser)
        assertTrue(ready.items.isEmpty())
        assertEquals(RequesterIdentity("Label of com.unlinked", "com.unlinked", false), ready.requester)
        c.showAll()
        drain()
        assertEquals(ListMode.ALL, ready.mode)
        assertEquals(listOf("a", "b"), ready.items.map { it.id })
        assertTrue(ready.linked.isEmpty())
        c.close()
        openOn(field(pkg = "com.unlinked"))
        assertEquals("a new opening starts without the whole list", ListMode.UNLINKED, ready.mode)
    }

    @Test fun aPasswordOfAnUnlinkedLoginNeedsASecondTapThatNamesTheApp() {
        // V2 H1: a sideloaded look-alike app asks for the Google password; one tap must not hand it over.
        withBankLogin()
        openOn(field(pkg = "com.evil.lookalike"))
        c.showAll()
        drain()
        c.choose(ready.items.first { it.id == "a" })
        drain()
        assertTrue("nothing released on the first tap", port.releases.isEmpty())
        assertEquals("a", ready.confirm!!.id)
        assertEquals("com.evil.lookalike", ready.requester!!.packageName)
        c.cancelConfirm()
        drain()
        assertNull(ready.confirm)
        assertTrue(host.committed.isEmpty())
        c.choose(ready.items.first { it.id == "a" })
        c.confirmFill()
        drain()
        assertEquals(listOf(Triple("a", "com.evil.lookalike", FieldRole.PASSWORD)), port.releases)
        assertEquals(listOf(true), port.confirmations)
        assertEquals(listOf("pw-a"), host.committed)
    }

    @Test fun aLinkedLoginInTheSameAppNeedsNoSecondTapButAnotherLoginDoes() {
        withBankLogin()
        openOn(field())
        c.showAll()
        drain()
        assertEquals(setOf("a"), ready.linked)
        c.choose(ready.items.first { it.id == "b" }) // Mail is not linked to the bank app
        drain()
        assertEquals("b", ready.confirm!!.id)
        c.cancelConfirm()
        c.choose(ready.items.first { it.id == "a" })
        drain()
        assertEquals(listOf(false), port.confirmations)
        assertEquals(listOf("pw-a"), host.committed)
    }

    @Test fun aUsernameOfAnUnlinkedLoginNeedsNoConfirmationButItsPasswordDoes() {
        withBankLogin()
        openOn(field(pkg = "com.unlinked", type = email, action = EditorInfo.IME_ACTION_NEXT))
        c.showAll()
        drain()
        c.choose(ready.items.first { it.id == "b" })
        drain()
        assertEquals(listOf("b@example.com"), host.committed)
        val pw = field(pkg = "com.unlinked", id = 2)
        assertTrue(c.onFieldStarted(pw))
        openOn(pw)
        assertEquals("the login that comes next is shown", listOf("b"), ready.items.map { it.id })
        c.choose(ready.items.single())
        drain()
        assertEquals("b", ready.confirm!!.id)
        c.confirmFill()
        drain()
        assertEquals(listOf("b@example.com", "pw-b"), host.committed)
    }

    @Test fun inABrowserTheNextPasswordFieldDoesNotReopenThePanelByItself() {
        // V2 L3: every web field has the same id; the next one may be another site's.
        withBankLogin()
        openOn(field(pkg = BROWSER, type = email, action = EditorInfo.IME_ACTION_NEXT))
        c.showAll()
        drain()
        c.choose(ready.items.first { it.id == "a" })
        drain()
        assertEquals(listOf("a@example.com"), host.committed)
        assertEquals(1, host.nexts)
        drain()
        assertEquals("the grace window ends with the panel", 1, port.finished)
        assertFalse(c.onFieldStarted(field(pkg = BROWSER, id = 1)))
    }

    @Test fun aVisiblePasswordFieldWithoutAPasswordHintGetsTheLogin() {
        // V2 M1: "Customer ID" uses textVisiblePassword only to turn autocorrect off.
        withBankLogin()
        openOn(field(type = visiblePassword, hint = "Customer ID"))
        assertEquals(FieldRole.USERNAME, ready.role)
        assertTrue(ready.ambiguous)
        c.choose(ready.items.single())
        drain()
        assertEquals(listOf(FieldRole.USERNAME), port.releases.map { it.third })
        assertEquals(listOf("a@example.com"), host.committed)
        assertFalse("never the password in plain text", host.committed.contains("pw-a"))
    }

    @Test fun aNumberPasswordFieldWithoutAPasswordHintGetsTheLoginNotThePassword() {
        withBankLogin()
        openOn(field(type = numberPassword, hint = "PIN"))
        assertEquals(FieldRole.USERNAME, ready.role)
        assertTrue(ready.ambiguous)
    }

    @Test fun aVisiblePasswordFieldWithAPasswordHintOrAfterTheLoginGetsThePassword() {
        withBankLogin()
        openOn(field(type = visiblePassword, hint = "Password"))
        assertEquals(FieldRole.PASSWORD, ready.role)
        assertFalse(ready.ambiguous)
        c.close()
        // The field that follows the login the panel just filled: the classifier's "follows a username" signal.
        openOn(field(id = 1, type = email, action = EditorInfo.IME_ACTION_NEXT))
        c.choose(ready.items.single())
        drain()
        val next = field(id = 2, type = visiblePassword)
        assertTrue(c.onFieldStarted(next))
        openOn(next)
        assertEquals("shown as typed: never without a tap", listOf("a@example.com"), host.committed)
        assertEquals(FieldRole.PASSWORD, ready.role)
        assertEquals("the login comes first, one tap away", "a", ready.items.first().id)
        c.choose(ready.items.first())
        drain()
        assertEquals(listOf("a@example.com", "pw-a"), host.committed)
    }

    @Test fun theNextPasswordGoesInByItselfOnlyInAHiddenFieldThatAsksForIt() {
        fun filledWithoutATap(type: Int, hint: String?): Boolean {
            host.committed.clear()
            openOn(field(id = 1, type = email, action = EditorInfo.IME_ACTION_NEXT))
            c.choose(ready.items.single())
            drain()
            val next = field(id = 2, type = type, hint = hint)
            assertTrue(c.onFieldStarted(next))
            openOn(next)
            return host.committed.contains("pw-a").also { c.close() }
        }
        withBankLogin()
        for (hint in listOf(null, "Password", "txtPassword", "Enter your password")) assertTrue("$hint", filledWithoutATap(password, hint))
        for (hint in listOf("PIN", "pin_code", "Enter OTP", "Verification code", "CVV", "newPassword", "New password", "Confirm password", "Passcode")) {
            assertFalse(hint, filledWithoutATap(password, hint))
        }
        for (hint in listOf(null, "PIN", "Password")) {
            assertFalse("number $hint", filledWithoutATap(numberPassword, hint))
            assertFalse("visible $hint", filledWithoutATap(visiblePassword, hint))
        }
    }

    @Test fun aLockedPhoneListsAndFillsNothing() {
        withBankLogin()
        port.vault = VaultState.DEVICE_LOCKED
        openOn(field())
        assertEquals(VaultPanelState.DeviceLocked, c.state)
        assertTrue(port.matchCalls.isEmpty())
    }

    @Test fun addressAndRawKeyFieldsTakeNoLogin() {
        withBankLogin()
        openOn(field(type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI))
        assertEquals(VaultPanelState.NoTextField, c.state)
        c.close()
        openOn(field(type = InputType.TYPE_NULL))
        assertEquals(VaultPanelState.NoTextField, c.state)
        assertNull(c.roleFor(profile(InputType.TYPE_NULL)))
    }

    @Test fun noVaultAndNoPortAndAFailedReadEachSaySo() {
        port.vault = VaultState.NO_VAULT
        openOn(field())
        assertEquals(VaultPanelState.NoVault, c.state)
        c.close()
        port.vault = VaultState.UNLOCKED
        port.failReads = true
        openOn(field())
        assertEquals(VaultPanelState.Failed, c.state)
        c.close()
        portOrNull = null
        openOn(field())
        assertEquals(VaultPanelState.Unavailable, c.state)
    }

    @Test fun theSearchNarrowsTheListAndClearingItGoesBack() {
        withBankLogin()
        openOn(field())
        c.beginTyping()
        assertTrue(c.typing)
        assertTrue(c.fieldTyping() != null)
        c.searchField.set("mai")
        drain()
        assertEquals(1, c.searchCount)
        c.endTyping()
        drain()
        assertFalse(c.typing)
        assertEquals(ListMode.SEARCH, ready.mode)
        assertEquals("mai", ready.query)
        assertEquals(listOf("b"), ready.items.map { it.id })
        c.clearSearch()
        drain()
        assertEquals(ListMode.MATCHES, ready.mode)
        c.close()
        assertEquals("", c.searchField.text) // the search is not kept
    }

    @Test fun closingDropsALateAnswerAndEndsTheGraceWindow() {
        withBankLogin()
        host.editor = field()
        c.open(field())
        c.close()
        drain()
        assertEquals(VaultPanelState.Closed, c.state)
        assertEquals(1, port.finished)
    }

    @Test fun theStateHoldsLabelsOnly() {
        withBankLogin()
        openOn(field())
        val text = c.state.toString() + ready.items.joinToString()
        assertFalse(text.contains("pw-a"))
        assertFalse(text.contains("a@example.com"))
    }

    @Test fun loginsAreMaskedForTheKeyboard() {
        assertEquals("al•••@example.com", LoginMask.mask("alice@example.com"))
        assertEquals("al•••_w", LoginMask.mask("alice_w"))
        assertEquals("•••", LoginMask.mask("bob"))
        assertEquals("", LoginMask.mask("  "))
        assertEquals("VaultLabel(redacted)", login("x", "Secret title").toString())
    }

    private companion object {
        const val BANK = "com.example.bank"
        const val BROWSER = "com.android.chrome"
        const val OWN = "com.zekeysmartkeyboard.app"
    }
}
