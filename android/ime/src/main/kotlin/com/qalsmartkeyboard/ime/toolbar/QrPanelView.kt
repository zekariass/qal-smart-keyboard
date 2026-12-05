package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.share.ImageSender
import com.qalsmartkeyboard.ime.share.ImageShare
import com.qalsmartkeyboard.ime.share.ShareOutcome
import com.qalsmartkeyboard.ime.utilities.QrBitmap
import com.qalsmartkeyboard.ime.utilities.QrController
import com.qalsmartkeyboard.ime.utilities.QrKind
import com.qalsmartkeyboard.ime.utilities.QrState
import com.qalsmartkeyboard.ime.utilities.WifiSecurity

/**
 * The QR panel (T8.3), opened by the Tools grid's "QR code" tile: pick what the code carries (text, a link, a Wi-Fi
 * network), tap "Use text in field" or "Use clipboard" (the only moments text is read, both explicit), and the code shows.
 * A Wi-Fi code takes the network name from the first line and the password from the second (shown masked). "Copy text"
 * puts the encoded string on the clipboard.
 *
 * The code itself is drawn black on white with the standard quiet zone, not in theme colours: scanners need the contrast.
 * Everything is computed on the device. "Insert image" and "Share image" (T8.4) write the code as a PNG into the app-private
 * FileProvider directory and hand it to [imageShare]: `commitContent` where the field takes PNGs, else the share sheet.
 */
class QrPanelView(context: Context) : UtilityPanelView(context) {
    var controller: QrController = QrController()
        set(value) {
            field = value
            refresh()
        }

    /** The selection, else the text before the cursor; read only when "Use text in field" is tapped. */
    var fieldText: () -> String = { "" }

    /** The current clip; read only when "Use clipboard" is tapped. */
    var clipboardText: () -> String = { "" }

    var onCopy: (String) -> Unit = {}

    /** T8.4: how an image reaches another app; the two image buttons exist only when this is set. */
    var imageShare: ImageShare? = null

    /** Where the code's PNG is written before it is handed over (inside the FileProvider's `drawings/png/`). */
    var imageFile: File? = null

    /** The image was committed into the field: the service closes the panel. */
    var onImageInserted: () -> Unit = {}

    private var image: ImageView? = null
    private var contentButton: TextView? = null
    private var hint: TextView? = null
    private var bitmap: Bitmap? = null

    /** The state shown last (tests). */
    var shownState: QrState = QrState.Empty
        private set

    /** The text of the content field button (tests): the source, or the write-text hint when empty. */
    val sourceText: CharSequence get() = contentButton?.text ?: ""

    override fun build() {
        fun s(id: Int) = context.getString(id)
        // Row 1: what the code carries, then (Wi-Fi) the network's security.
        val chips = ArrayList<View>()
        listOf(
            QrKind.TEXT to R.string.qr_kind_text,
            QrKind.URL to R.string.qr_kind_url,
            QrKind.WIFI to R.string.qr_kind_wifi,
        ).forEach { (k, id) -> chips += chip(s(id), s(id), controller.kind == k) { controller.selectKind(k); render() } }
        if (controller.kind == QrKind.WIFI) {
            listOf(
                WifiSecurity.WPA to R.string.qr_security_wpa,
                WifiSecurity.WEP to R.string.qr_security_wep,
                WifiSecurity.NONE to R.string.qr_security_none,
            ).forEach { (sec, id) -> chips += chip(s(id), s(id), controller.security == sec) { controller.selectSecurity(sec); render() } }
        }
        chipStrip(chips)

        // Row 2: the content field — tap it and write the text with the keys (the typing strip edits it above them) —
        // then the two quick fills, which read the field or the clipboard only on their explicit tap.
        contentButton = button("", s(R.string.qr_write_desc), PadStyle.KEY, sp = 13f) {
            controller.beginTyping()
        }.also {
            it.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            it.maxLines = 2
        }
        val useField = button(s(R.string.qr_use_field), s(R.string.qr_use_field), sp = 11f) { controller.setSource(fieldText()); refresh() }
        val useClip = button(s(R.string.qr_use_clipboard), s(R.string.qr_use_clipboard), sp = 11f) { controller.setSource(clipboardText()); refresh() }
        column.addView(
            hbox(contentButton!! to 1f, useField to 0.62f, useClip to 0.62f),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f) },
        )

        // Row 3: the code on the left; the output actions stacked one per row beside it, full width.
        val img = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = s(R.string.qr_image_description)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        image = img
        val copy = button(s(R.string.qr_copy_text), s(R.string.qr_copy_text), PadStyle.KEY, sp = 12f) {
            (controller.state() as? QrState.Ready)?.let { onCopy(it.payload) }
        }
        val actions = ArrayList<View>()
        actions += copy
        if (imageShare != null) {
            actions += button(s(R.string.draw_insert), s(R.string.qr_insert_image), PadStyle.ACCENT, sp = 12f) { sendImage(insert = true) }
            actions += button(s(R.string.draw_share), s(R.string.qr_share_image), sp = 12f) { sendImage(insert = false) }
        }
        val side = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            actions.forEachIndexed { i, b ->
                addView(
                    b,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { if (i > 0) topMargin = dp(4f) },
                )
            }
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            addView(img, LinearLayout.LayoutParams(dp(CODE_DP), dp(CODE_DP)))
            addView(side, LinearLayout.LayoutParams(0, dp(CODE_DP), 1f).apply { marginStart = dp(8f) })
        }
        column.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f) })

        hint = caption("", 11f, 1)
        column.addView(hint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        refresh()
    }

    /**
     * Re-encodes and shows the code for the controller's source. Not while the keys type into the source: the panel is
     * hidden then, and encoding on every key would slow typing; the end of the typing refreshes once.
     */
    fun refresh() {
        if (controller.typing) return
        val img = image ?: return
        val state = controller.state()
        shownState = state
        bitmap?.recycle()
        bitmap = null
        when (state) {
            is QrState.Ready -> {
                val px = dp(CODE_DP)
                bitmap = QrBitmap.render(state.matrix, px).also { img.setImageBitmap(it) }
                img.visibility = View.VISIBLE
            }
            else -> {
                img.setImageDrawable(null)
                img.visibility = View.VISIBLE // keeps the layout still; the white square is the empty code area
            }
        }
        val src = maskedSource()
        contentButton?.text = src.ifEmpty {
            context.getString(if (controller.kind == QrKind.WIFI) R.string.qr_write_hint_wifi else R.string.qr_write_hint)
        }
        hint?.text = when {
            state is QrState.TooLong -> context.getString(R.string.qr_too_long)
            else -> ""
        }
    }

    /** Writes the shown code as a 512 px PNG and inserts it (or opens the share sheet, [insert] false). */
    private fun sendImage(insert: Boolean) {
        val ready = controller.state() as? QrState.Ready
        val share = imageShare
        val file = imageFile
        if (ready == null || share == null || file == null) {
            hint?.text = context.getString(R.string.draw_status_nothing)
            return
        }
        val bmp = QrBitmap.render(ready.matrix, EXPORT_PX)
        val written = try {
            file.parentFile?.mkdirs()
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: java.io.IOException) {
            false
        } finally {
            bmp.recycle()
        }
        val title = context.getString(R.string.tool_qr)
        val outcome = if (!written) ShareOutcome.FAILED
        else if (insert) ImageSender.insertOrShare(share, file, title, context.getString(R.string.draw_share_title))
        else ImageSender.shareOnly(share, file, context.getString(R.string.draw_share_title))
        hint?.text = context.getString(
            when (outcome) {
                ShareOutcome.INSERTED -> R.string.draw_status_inserted
                ShareOutcome.SHARED -> R.string.draw_status_shared
                ShareOutcome.NO_IMAGE -> R.string.draw_status_nothing
                ShareOutcome.FAILED -> R.string.draw_status_failed
            },
        )
        if (outcome == ShareOutcome.INSERTED) onImageInserted()
    }

    /** The source line(s) for the preview; a Wi-Fi password (second line) is shown as dots. */
    private fun maskedSource(): String {
        val s = controller.source.trim()
        if (controller.kind != QrKind.WIFI || controller.security == WifiSecurity.NONE) return s
        val lines = s.lines()
        return if (lines.size > 1 && lines[1].isNotEmpty()) lines[0] + "\n" + "•".repeat(minOf(lines[1].length, 12)) else s
    }

    companion object {
        /** The code's square, in dp: sized so the three actions beside it are full 48dp rows (152 less the gaps). */
        const val CODE_DP = 154f

        /** The exported image's side, in pixels (whole pixels per module, so scanners read it). */
        const val EXPORT_PX = 512
    }
}
