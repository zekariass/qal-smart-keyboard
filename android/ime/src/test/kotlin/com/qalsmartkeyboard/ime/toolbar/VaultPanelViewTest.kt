package com.qalsmartkeyboard.ime.toolbar

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.vault.FieldRole
import com.qalsmartkeyboard.ime.vault.ListMode
import com.qalsmartkeyboard.ime.vault.RequesterIdentity
import com.qalsmartkeyboard.ime.vault.VaultLabel
import com.qalsmartkeyboard.ime.vault.VaultNotice
import com.qalsmartkeyboard.ime.vault.VaultPanelState
import com.qalsmartkeyboard.ime.vault.keepsKeys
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

/** The vault panel's view (ADR 0051): labels and what a tap fills, never a value. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class VaultPanelViewTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private val bank = VaultLabel("a", "Bank", "al•••@example.com", hasLogin = true, hasPassword = true)
    private val notes = VaultLabel("b", "Old forum", "", hasLogin = false, hasPassword = true)

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    } + listOfNotNull(v.contentDescription?.toString())

    @Test fun aPasswordFieldListShowsNamesMaskedLoginsAndFillPassword() {
        val v = VaultPanelView(context)
        val chosen = ArrayList<VaultLabel>()
        v.onChoose = { chosen += it }
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.MATCHES, browser = false, query = "", role = FieldRole.PASSWORD), null, busy = false)
        val all = texts(v)
        assertTrue(all.contains("Bank"))
        assertTrue(all.contains("al•••@example.com"))
        assertTrue(all.contains(s(R.string.vault_fill_password)))
        assertTrue(all.contains(s(R.string.vault_matches_heading)))
        assertNull(v.bannerText)
        v.rowFor("a")!!.performClick()
        assertEquals(listOf(bank), chosen)
    }

    @Test fun anUnlinkedListWarnsAndALoginWithoutTheValueIsDimmed() {
        val v = VaultPanelView(context)
        v.render(VaultPanelState.Ready(listOf(bank, notes), ListMode.ALL, browser = false, query = "", role = FieldRole.USERNAME), null, busy = false)
        assertEquals(s(R.string.vault_unlinked_banner), v.bannerText)
        assertTrue(texts(v).contains(s(R.string.vault_fill_username)))
        assertEquals(1f, v.rowFor("a")!!.alpha)
        assertTrue(v.rowFor("b")!!.alpha < 1f)
    }

    @Test fun aBrowserListAsksToCheckTheAddressBar() {
        val v = VaultPanelView(context)
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.ALL, browser = true, query = "", role = FieldRole.PASSWORD), null, busy = false)
        assertEquals(s(R.string.vault_browser_banner), v.bannerText)
    }

    @Test fun searchResultsOfferClearSearchAndTheLoginWhosePasswordComesNextIsMarked() {
        val v = VaultPanelView(context)
        var cleared = 0
        var searched = 0
        v.onClearSearch = { cleared++ }
        v.onSearch = { searched++ }
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.SEARCH, browser = false, query = "ban", role = FieldRole.PASSWORD, next = "a"), null, busy = false)
        assertTrue(texts(v).contains(s(R.string.vault_results_heading, "ban")))
        assertTrue(texts(v).contains(s(R.string.vault_next_password)))
        v.button("clear")!!.performClick()
        v.button("search")!!.performClick()
        assertEquals(1, cleared)
        assertEquals(1, searched)
    }

    @Test fun lockedOffersUnlockAndEveryStateOffersOpenVault() {
        val v = VaultPanelView(context)
        var unlocks = 0
        var opens = 0
        v.onUnlock = { unlocks++ }
        v.onOpenVault = { opens++ }
        v.render(VaultPanelState.Locked, VaultNotice.UNLOCK_FAILED, busy = false)
        assertEquals("Passwords are locked", v.compactTitle.toString())
        assertEquals("Unlock with your fingerprint to fill this field.", v.messageText.toString())
        assertEquals(s(R.string.vault_notice_unlock_failed), v.noticeText)
        v.button("unlock")!!.performClick()
        v.button("open")!!.performClick()
        assertEquals(1, unlocks)
        assertEquals(1, opens)
        for ((state, body) in listOf(
            VaultPanelState.DeviceLocked to R.string.vault_device_locked_body,
            VaultPanelState.NoVault to R.string.vault_no_vault_body,
            VaultPanelState.Unavailable to R.string.vault_unavailable_body,
            VaultPanelState.OwnApp to R.string.vault_own_app_body,
            VaultPanelState.NoTextField to R.string.vault_no_text_body,
            VaultPanelState.Failed to R.string.vault_failed_body,
            VaultPanelState.Loading to R.string.vault_loading,
        )) {
            v.render(state, null, busy = false)
            assertEquals(s(body), v.messageText.toString())
            assertNull(v.button("unlock"))
            assertNotNull(v.button("open"))
        }
    }

    @Test fun tapsWaitWhileAValueIsReleased() {
        val v = VaultPanelView(context)
        val chosen = ArrayList<VaultLabel>()
        v.onChoose = { chosen += it }
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.MATCHES, browser = false, query = "", role = FieldRole.PASSWORD), null, busy = true)
        v.rowFor("a")!!.performClick()
        assertTrue(chosen.isEmpty())
    }

    private val sideloaded = RequesterIdentity("Google Security Check", "com.evil.check", fromPlayStore = false)

    @Test fun theAppIsNamedAndAnAppNotFromPlayIsWarnedAbout() {
        val v = VaultPanelView(context)
        val linked = RequesterIdentity("Bank", "com.example.bank", fromPlayStore = true)
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.MATCHES, false, "", FieldRole.PASSWORD, requester = linked, linked = setOf("a")), null, false)
        assertEquals(s(R.string.vault_for_app, "Bank", "com.example.bank"), v.whoText)
        assertNull(v.bannerText)
        assertNotNull("a second login is one explicit tap away", v.button("all"))
        v.render(VaultPanelState.Ready(emptyList(), ListMode.UNLINKED, false, "", FieldRole.PASSWORD, requester = sideloaded), null, false)
        assertEquals(s(R.string.vault_for_app, "Google Security Check", "com.evil.check"), v.whoText)
        assertTrue(v.bannerText!!.contains(s(R.string.vault_not_from_play)))
    }

    @Test fun anUnlinkedAppShowsNoLoginsButSearchAndShowAll() {
        val v = VaultPanelView(context)
        var all = 0
        v.onShowAll = { all++ }
        v.render(VaultPanelState.Ready(emptyList(), ListMode.UNLINKED, false, "", FieldRole.PASSWORD, requester = sideloaded), null, false)
        assertEquals(s(R.string.vault_unlinked_title, "Google Security Check"), v.titleText.toString())
        assertEquals(s(R.string.vault_unlinked_body, "Google Security Check"), v.messageText.toString())
        assertTrue(v.shown.isEmpty())
        var searched = 0
        v.onSearch = { searched++ }
        v.button("search")!!.performClick()
        assertEquals("the empty state has its own Search button", 1, searched)
        v.button("all")!!.performClick()
        assertEquals(1, all)
        val chrome = RequesterIdentity("Chrome", "com.android.chrome", fromPlayStore = true)
        v.render(VaultPanelState.Ready(emptyList(), ListMode.UNLINKED, true, "", FieldRole.PASSWORD, requester = chrome), null, false)
        assertEquals(s(R.string.vault_browser_title), v.titleText.toString())
        assertEquals(s(R.string.vault_browser_body, "Chrome"), v.messageText.toString())
    }

    @Test fun theConfirmationNamesTheAppAndItsPackage() {
        val v = VaultPanelView(context)
        var confirmed = 0
        var cancelled = 0
        v.onConfirm = { confirmed++ }
        v.onCancelConfirm = { cancelled++ }
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.ALL, false, "", FieldRole.PASSWORD, requester = sideloaded, confirm = bank), null, false)
        assertEquals(s(R.string.vault_confirm_app, "Bank", "Google Security Check", "com.evil.check"), v.messageText.toString())
        assertNull("the list is out of the way", v.rowFor("a"))
        v.button("cancel")!!.performClick()
        v.button("confirm")!!.performClick()
        assertEquals(1, cancelled)
        assertEquals(1, confirmed)
        val chrome = RequesterIdentity("Chrome", "com.android.chrome", fromPlayStore = true)
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.SEARCH, true, "ba", FieldRole.PASSWORD, requester = chrome, confirm = bank), null, false)
        assertEquals(s(R.string.vault_confirm_browser, "Bank", "Chrome"), v.messageText.toString())
    }

    @Test fun anAmbiguousFieldSaysItGetsTheLogin() {
        val v = VaultPanelView(context)
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.MATCHES, false, "", FieldRole.USERNAME, ambiguous = true), null, false)
        assertEquals(s(R.string.vault_ambiguous_banner), v.bannerText)
        assertTrue(texts(v).contains(s(R.string.vault_fill_username)))
    }

    @Test fun anEmptyListSaysSo() {
        val v = VaultPanelView(context)
        v.render(VaultPanelState.Ready(emptyList(), ListMode.SEARCH, browser = false, query = "zz", role = FieldRole.PASSWORD), null, busy = false)
        assertEquals(s(R.string.vault_empty), v.messageText.toString())
        assertFalse(v.shown.isNotEmpty())
    }

    private fun measuredHeightDp(v: VaultPanelView, maxDp: Float = 260f): Float {
        val d = context.resources.displayMetrics.density
        v.heightProvider = { (maxDp * d).toInt() }
        v.measure(
            View.MeasureSpec.makeMeasureSpec((360 * d).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        return v.measuredHeight / d
    }

    @Test fun aStateWithNoLoginIsAStripNotAKeyAreaSizedWindow() {
        val v = VaultPanelView(context)
        v.render(VaultPanelState.Locked, null, busy = false)
        assertTrue("a locked vault takes a strip, not the key area", measuredHeightDp(v) < 150f)
        v.render(VaultPanelState.NoVault, null, busy = false)
        assertTrue(measuredHeightDp(v) < 130f)
    }

    @Test fun aListIsAsTallAsItsLoginsAndNeverTallerThanTheKeys() {
        val v = VaultPanelView(context)
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.MATCHES, false, "", FieldRole.PASSWORD), null, busy = false)
        val one = measuredHeightDp(v)
        assertTrue("one login does not fill the key area ($one dp)", one < 240f)
        val many = (1..12).map { VaultLabel("id$it", "Login $it", "u$it•••", hasLogin = true, hasPassword = true) }
        v.render(VaultPanelState.Ready(many, ListMode.MATCHES, false, "", FieldRole.PASSWORD), null, busy = false)
        assertEquals(260f, measuredHeightDp(v), 0.5f)
    }

    @Test fun unlockIsALockedPillAndEveryListOffersTheKeys() {
        val v = VaultPanelView(context)
        v.render(VaultPanelState.Locked, null, busy = false)
        val unlock = v.button("unlock") as TextView
        assertNotNull("the fingerprint glyph before the label", unlock.compoundDrawables[0])
        assertEquals(s(R.string.vault_unlock), unlock.text.toString())
        assertEquals(s(R.string.vault_unlock), unlock.contentDescription)
        var keys = 0
        v.onUseKeys = { keys++ }
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.MATCHES, false, "", FieldRole.PASSWORD), null, busy = false)
        v.button("keys")!!.performClick()
        assertEquals(1, keys)
    }

    @Test fun onlyAListTakesTheKeysAway() {
        assertTrue(VaultPanelState.Locked.keepsKeys)
        assertTrue(VaultPanelState.Loading.keepsKeys)
        assertTrue(VaultPanelState.NoVault.keepsKeys)
        assertFalse(VaultPanelState.Ready(listOf(bank), ListMode.MATCHES, false, "", FieldRole.PASSWORD).keepsKeys)
    }

    @Test fun theBrowserAndUnlinkedWarningsAreNotRepeatedByTheMessageThatSaysTheSame() {
        val v = VaultPanelView(context)
        val chrome = RequesterIdentity("Chrome", "com.android.chrome", fromPlayStore = true)
        v.render(VaultPanelState.Ready(emptyList(), ListMode.UNLINKED, true, "", FieldRole.PASSWORD, requester = chrome), null, false)
        assertEquals(s(R.string.vault_browser_body, "Chrome"), v.messageText.toString())
        assertNull("the message already says it", v.bannerText)
        v.render(VaultPanelState.Ready(emptyList(), ListMode.UNLINKED, false, "", FieldRole.PASSWORD, requester = RequesterIdentity("Bank", "com.example.bank", true)), null, false)
        assertNull(v.bannerText)
        v.render(VaultPanelState.Ready(listOf(bank), ListMode.ALL, true, "", FieldRole.PASSWORD, requester = chrome), null, false)
        assertEquals("a list still carries the warning", s(R.string.vault_browser_banner), v.bannerText)
    }

    // ---- U2.7: the redesigned layout (Figma 20:876) -------------------------------------------------------------------

    private fun layout(v: VaultPanelView, maxDp: Float = 284f) {
        val d = context.resources.displayMetrics.density
        v.heightProvider = { (maxDp * d).toInt() }
        v.measure(View.MeasureSpec.makeMeasureSpec((411 * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
    }

    private val d get() = context.resources.displayMetrics.density
    private val play = RequesterIdentity("Merkato Market", "com.merkato.market", fromPlayStore = true)
    private fun ready(vararg items: VaultLabel, mode: ListMode = ListMode.MATCHES, role: FieldRole = FieldRole.PASSWORD, requester: RequesterIdentity? = play) =
        VaultPanelState.Ready(items.toList(), mode, false, "", role, requester = requester)

    @Test fun theFillingForCardNamesTheAppItsPackageAndThatPlayInstalledIt() {
        val v = VaultPanelView(context)
        v.render(ready(bank), null, busy = false)
        val all = texts(v)
        assertTrue(all.contains(s(R.string.vault_filling_for, "Merkato Market")))
        assertTrue(all.contains(s(R.string.vault_from_play, "com.merkato.market")))
        // TalkBack still hears the one line it heard before the redesign.
        assertEquals(s(R.string.vault_for_app, "Merkato Market", "com.merkato.market"), v.whoText)
        assertNull(v.bannerText)
        // An app Play did not install: the package alone, and the existing warning card.
        v.render(ready(bank, requester = RequesterIdentity("Check", "com.evil.check", fromPlayStore = false)), null, busy = false)
        assertTrue(texts(v).contains("com.evil.check"))
        assertFalse(texts(v).contains(s(R.string.vault_from_play, "com.evil.check")))
        assertTrue(v.bannerText!!.contains(s(R.string.vault_not_from_play)))
    }

    @Test fun aListHasTheTonalFillChipTheLockNoteAndFooterActions() {
        val v = VaultPanelView(context)
        v.render(ready(bank, notes), null, busy = false)
        layout(v)
        val all = texts(v)
        assertTrue(all.contains(s(R.string.vault_never_shown)))
        assertEquals("one chip per login", 2, all.count { it == s(R.string.vault_fill_password) })
        assertNotNull(v.button("keys"))
        assertNotNull(v.button("open"))
        assertNotNull("matches mode offers the rest of the vault", v.button("all"))
        assertNotNull(v.button("search"))
        // Every tap target of the redesigned list is at least 48 dp.
        for (tag in listOf("keys", "open", "all", "search")) {
            val b = v.button(tag)!!
            assertTrue("$tag is ${b.height / d} dp tall", b.height >= (48 * d).toInt() - 1)
            assertTrue("$tag is ${b.width / d} dp wide", b.width >= (48 * d).toInt() - 1)
        }
        for (id in listOf("a", "b")) assertTrue("row $id", v.rowFor(id)!!.height >= (48 * d).toInt())
        assertEquals("the login row says what a tap fills, as before", s(R.string.vault_item_description, "Bank", "al•••@example.com", s(R.string.vault_fill_password)), v.rowFor("a")!!.contentDescription)
    }

    @Test fun showAllLivesInTheHeaderOnlyWhereTheListCouldHoldMore() {
        val v = VaultPanelView(context)
        v.render(ready(bank, mode = ListMode.ALL), null, busy = false)
        assertNull(v.button("all"))
        v.render(ready(bank, mode = ListMode.MATCHES), null, busy = false)
        var shownAll = 0
        v.onShowAll = { shownAll++ }
        v.button("all")!!.performClick()
        assertEquals(1, shownAll)
    }

    @Test fun theLockedStateIsOneCardWithTheUnlockPillAndNoFooter() {
        val v = VaultPanelView(context)
        v.render(VaultPanelState.Locked, null, busy = false)
        layout(v)
        assertFalse("the locked strip has no footer note", texts(v).contains(s(R.string.vault_never_shown)))
        assertNull(v.button("keys"))
        val unlock = v.button("unlock")!!
        assertTrue(unlock.height >= (48 * d).toInt() - 1)
        assertEquals(s(R.string.empty_vault_locked_body), v.messageText.toString())
        assertTrue(measuredHeightDp(v, 284f) < 150f)
    }

    @Test fun aNextPasswordLoginIsRingedAndDimmedLoginsStayTappableTargets() {
        val v = VaultPanelView(context)
        v.render(VaultPanelState.Ready(listOf(bank, notes), ListMode.MATCHES, false, "", FieldRole.PASSWORD, next = "a", requester = play), null, busy = false)
        assertTrue(texts(v).contains(s(R.string.vault_next_password)))
        assertEquals(s(R.string.vault_item_description, "Bank", "al•••@example.com", s(R.string.vault_next_password)), v.rowFor("a")!!.contentDescription)
    }

    @Test fun everyStateDrawsInLightAndDarkAndInEveryThemeWithoutErrors() {
        val states = listOf(
            ready(bank, notes), ready(bank, mode = ListMode.UNLINKED), VaultPanelState.Locked, VaultPanelState.NoVault, VaultPanelState.DeviceLocked,
            VaultPanelState.Ready(emptyList(), ListMode.UNLINKED, false, "", FieldRole.PASSWORD, requester = play), VaultPanelState.Failed,
        )
        for (theme in com.qalsmartkeyboard.ime.theme.ThemeCatalog.all) {
            val v = VaultPanelView(context)
            v.theme = theme
            for (st in states) {
                v.render(st, null, busy = false)
                layout(v)
                v.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(maxOf(1, v.width), maxOf(1, v.height), android.graphics.Bitmap.Config.ARGB_8888)))
            }
        }
    }
}
