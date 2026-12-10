package com.qalsmartkeyboard.ime.toolbar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.vault.FieldRole
import com.qalsmartkeyboard.ime.vault.ListMode
import com.qalsmartkeyboard.ime.vault.RequesterIdentity
import com.qalsmartkeyboard.ime.vault.VaultLabel
import com.qalsmartkeyboard.ime.vault.VaultNotice
import com.qalsmartkeyboard.ime.vault.VaultPanelState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Throwsaway visual harness: renders the vault panel in its main states to PNG files under
 * `build/vault-renders/` so the design can be reviewed without a device (the real panel is
 * FLAG_SECURE). Not a verification test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VaultPanelRenderHarness {
    private val context get() = RuntimeEnvironment.getApplication()
    private val d get() = context.resources.displayMetrics.density

    private val bank = VaultLabel("a", "Bank of America", "al•••@example.com", hasLogin = true, hasPassword = true)
    private val github = VaultLabel("b", "GitHub", "tesfaye•••", hasLogin = true, hasPassword = true)
    private val email = VaultLabel("c", "Proton Mail", "tes•••@proton.me", hasLogin = true, hasPassword = true)
    private val forum = VaultLabel("d", "Old forum", "", hasLogin = false, hasPassword = true)
    private val streaming = VaultLabel("e", "Ethio Streaming Plus", "user•••", hasLogin = true, hasPassword = true)

    private fun render(name: String, state: VaultPanelState, notice: VaultNotice? = null, light: Boolean = true) {
        val v = VaultPanelView(context)
        v.theme = ThemeCatalog.classic(light)
        v.heightProvider = { (260 * d).toInt() }
        val w = (360 * d).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        v.render(state, notice, busy = false)
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val bmp = Bitmap.createBitmap(v.measuredWidth, v.measuredHeight, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File("build/vault-renders")
        dir.mkdirs()
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun renderStates() {
        val play = RequesterIdentity("Bank", "com.example.bank", fromPlayStore = true)
        render(
            "01-matches-password",
            VaultPanelState.Ready(
                listOf(bank, github, email, streaming), ListMode.MATCHES, browser = false, query = "",
                role = FieldRole.PASSWORD, requester = play, linked = setOf("a", "b", "c", "e"),
            ),
        )
        render(
            "02-matches-next",
            VaultPanelState.Ready(
                listOf(bank, github, forum), ListMode.MATCHES, browser = false, query = "",
                role = FieldRole.PASSWORD, next = "a", requester = play, linked = setOf("a", "b", "d"),
            ),
        )
        render(
            "03-all-unlinked-username",
            VaultPanelState.Ready(
                listOf(bank, github, email, forum), ListMode.ALL, browser = false, query = "",
                role = FieldRole.USERNAME, requester = RequesterIdentity("Google Security Check", "com.evil.check", fromPlayStore = false),
            ),
        )
        render(
            "04-browser-warning",
            VaultPanelState.Ready(
                listOf(bank, github), ListMode.ALL, browser = true, query = "",
                role = FieldRole.PASSWORD, requester = RequesterIdentity("Chrome", "com.android.chrome", fromPlayStore = true),
            ),
        )
        render(
            "05-confirm",
            VaultPanelState.Ready(
                listOf(bank), ListMode.ALL, browser = false, query = "",
                role = FieldRole.PASSWORD, requester = RequesterIdentity("Google Security Check", "com.evil.check", fromPlayStore = false), confirm = bank,
            ),
        )
        render("06-locked", VaultPanelState.Locked)
        render("07-empty-search", VaultPanelState.Ready(emptyList(), ListMode.SEARCH, browser = false, query = "pay", role = FieldRole.PASSWORD, requester = play))
        render(
            "08-search-results",
            VaultPanelState.Ready(
                listOf(bank, streaming), ListMode.SEARCH, browser = false, query = "pa",
                role = FieldRole.PASSWORD, requester = play,
            ),
        )
        render("09-no-vault", VaultPanelState.NoVault)
        render("16-unlinked-app", VaultPanelState.Ready(emptyList(), ListMode.UNLINKED, browser = false, query = "", role = FieldRole.PASSWORD, requester = play))
        render("17-unlinked-browser", VaultPanelState.Ready(emptyList(), ListMode.UNLINKED, browser = true, query = "", role = FieldRole.USERNAME, requester = RequesterIdentity("Samsung Internet", "com.sec.android.app.sbrowser", fromPlayStore = true)))
        render("18-unlinked-dark", VaultPanelState.Ready(emptyList(), ListMode.UNLINKED, browser = false, query = "", role = FieldRole.PASSWORD, requester = play), light = false)
        render("11-locked-failed-unlock", VaultPanelState.Locked, VaultNotice.UNLOCK_FAILED)
        render("12-locked-dark", VaultPanelState.Locked, light = false)
        render("13-device-locked", VaultPanelState.DeviceLocked)
        render("14-loading", VaultPanelState.Loading)
        render(
            "15-one-login",
            VaultPanelState.Ready(listOf(bank), ListMode.MATCHES, browser = false, query = "", role = FieldRole.PASSWORD, requester = play, linked = setOf("a")),
        )
        render(
            "10-matches-dark",
            VaultPanelState.Ready(
                listOf(bank, github, email, streaming), ListMode.MATCHES, browser = false, query = "",
                role = FieldRole.PASSWORD, requester = play, linked = setOf("a"),
            ),
            light = false,
        )
    }
}
