package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.vault.FieldRole
import com.qalsmartkeyboard.ime.vault.ListMode
import com.qalsmartkeyboard.ime.vault.VaultLabel
import com.qalsmartkeyboard.ime.vault.VaultNotice
import com.qalsmartkeyboard.ime.vault.VaultPanelState

/**
 * The vault panel (ADR 0051): replaces the key area at the keyboard's height, like the clipboard panel. It shows logins
 * as labels only (name and masked login, never a password), what a tap will fill ("Fill password" in a password field,
 * "Fill username" elsewhere), a Search button, the warnings for browsers and unlinked apps, and Unlock or Open vault
 * where the vault cannot serve the field. The bar above shows a back arrow and the title. While the panel is open the
 * keyboard window is secure (no screenshots or recordings), set by the service.
 *
 * It draws the state the [com.qalsmartkeyboard.ime.vault.VaultPanelController] holds and reports taps; it never sees a
 * value and logs nothing.
 */
class VaultPanelView(context: Context) : FrameLayout(context) {
    var heightProvider: () -> Int = { 0 }
    var onChoose: (VaultLabel) -> Unit = {}
    var onSearch: () -> Unit = {}
    var onClearSearch: () -> Unit = {}
    var onUnlock: () -> Unit = {}
    var onOpenVault: () -> Unit = {}
    var haptics: () -> Boolean = { true }

    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            render(state, notice, busy)
        }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    private var state: VaultPanelState = VaultPanelState.Closed
    private var notice: VaultNotice? = null
    private var busy = false

    private val banner = text(13f).apply { setPadding(dp(14f), dp(6f), dp(14f), 0) }
    private val heading = text(14f, bold = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14f), 0, dp(6f), 0)
    }
    private val noticeView = text(13f).apply { setPadding(dp(14f), 0, dp(14f), dp(4f)) }
    private val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8f), 0, dp(8f), dp(4f))
    }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = true
        addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    private val message = text(15f).apply {
        gravity = Gravity.CENTER
        setPadding(dp(24f), 0, dp(24f), dp(12f))
    }
    private val messageButtons = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }
    private val messageBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(message, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(messageButtons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    private val footer = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        setPadding(dp(8f), 0, dp(8f), 0)
    }

    /** The labels shown by the last [render] (tests). */
    var shown: List<VaultLabel> = emptyList()
        private set

    init {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        header.addView(heading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(banner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44f)))
        column.addView(noticeView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val middle = FrameLayout(context)
        middle.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        middle.addView(messageBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        column.addView(middle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        column.addView(footer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44f)))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        render(state, notice, busy)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = heightProvider().takeIf { it > 0 } ?: dp(DEFAULT_HEIGHT_DP)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    /** Draws [state]; called whenever the controller changes and when the theme changes. */
    fun render(state: VaultPanelState, notice: VaultNotice?, busy: Boolean) {
        this.state = state
        this.notice = notice
        this.busy = busy
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (theme.isGradient) theme.backgroundStops else intArrayOf(theme.bgTop, theme.bgTop))
        listOf(heading, message).forEach { it.setTextColor(theme.stripText) }
        banner.setTextColor(theme.warn)
        noticeView.setTextColor(theme.warn)
        list.removeAllViews()
        messageButtons.removeAllViews()
        while (header.childCount > 1) header.removeViewAt(1)
        footer.removeAllViews()
        footer.addView(action(R.string.vault_open_app, "open") { onOpenVault() })
        noticeView.text = notice?.let { context.getString(noticeText(it)) }.orEmpty()
        noticeView.visibility = if (notice == null) GONE else VISIBLE
        shown = emptyList()
        banner.visibility = GONE
        header.visibility = GONE
        when (state) {
            is VaultPanelState.Ready -> renderList(state)
            VaultPanelState.Locked -> showMessage(R.string.vault_locked_body).also {
                messageButtons.addView(action(R.string.vault_unlock, "unlock", accent = true) { onUnlock() })
            }
            VaultPanelState.NoVault -> showMessage(R.string.vault_no_vault_body)
            VaultPanelState.Unavailable -> showMessage(R.string.vault_unavailable_body)
            VaultPanelState.OwnApp -> showMessage(R.string.vault_own_app_body)
            VaultPanelState.NoTextField -> showMessage(R.string.vault_no_text_body)
            VaultPanelState.Failed -> showMessage(R.string.vault_failed_body)
            VaultPanelState.Loading, VaultPanelState.Closed -> showMessage(R.string.vault_loading)
        }
    }

    private fun showMessage(text: Int) {
        message.text = context.getString(text)
        messageBox.visibility = VISIBLE
        scroll.visibility = GONE
    }

    private fun renderList(s: VaultPanelState.Ready) {
        header.visibility = VISIBLE
        heading.text = when (s.mode) {
            ListMode.MATCHES -> context.getString(R.string.vault_matches_heading)
            ListMode.ALL -> context.getString(R.string.vault_all_heading)
            ListMode.SEARCH -> context.getString(R.string.vault_results_heading, s.query)
        }
        ViewCompat.setAccessibilityHeading(heading, true)
        if (s.mode == ListMode.SEARCH) header.addView(action(R.string.vault_clear_search, "clear") { onClearSearch() })
        header.addView(action(R.string.vault_search, "search") { onSearch() })
        // The keyboard cannot see the site in a browser; an unlinked login could belong to another app.
        if (s.browser) {
            banner.text = context.getString(R.string.vault_browser_banner)
            banner.visibility = VISIBLE
        } else if (s.mode != ListMode.MATCHES) {
            banner.text = context.getString(R.string.vault_unlinked_banner)
            banner.visibility = VISIBLE
        }
        shown = s.items
        if (s.items.isEmpty()) {
            showMessage(R.string.vault_empty)
            return
        }
        messageBox.visibility = GONE
        scroll.visibility = VISIBLE
        s.items.forEach { list.addView(row(it, s.role, it.id == s.next)) }
    }

    private fun row(label: VaultLabel, role: FieldRole, next: Boolean): View {
        val usable = if (role == FieldRole.PASSWORD) label.hasPassword else label.hasLogin
        val actionText = context.getString(
            when {
                next && role == FieldRole.PASSWORD -> R.string.vault_next_password
                role == FieldRole.PASSWORD -> R.string.vault_fill_password
                else -> R.string.vault_fill_username
            },
        )
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52f)
            tag = label.id
            alpha = if (usable) 1f else 0.45f
            background = GradientDrawable().apply {
                cornerRadius = 12f * d
                setColor(theme.key)
                if (next) setStroke(dp(2f), theme.accent) else if (theme.hasBorder) setStroke(dp(theme.borderWidthDp), theme.border)
            }
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.vault_item_description, label.title, label.maskedLogin, actionText)
            setOnClickListener {
                tap(this)
                if (!busy) onChoose(label)
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(4f), dp(3f), dp(4f), dp(3f))
            }
        }
        asButton(row)
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(6f), dp(8f), dp(6f))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        texts.addView(text(15f, bold = true).apply {
            text = label.title
            setTextColor(theme.keyText)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (label.maskedLogin.isNotEmpty()) {
            texts.addView(text(13f).apply {
                text = label.maskedLogin
                setTextColor(theme.hintText)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text(13f, bold = true).apply {
            text = actionText
            setTextColor(theme.accentText)
            setPadding(dp(8f), 0, dp(12f), 0)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        return row
    }

    private fun noticeText(n: VaultNotice): Int = when (n) {
        VaultNotice.FIELD_CHANGED -> R.string.vault_notice_field_changed
        VaultNotice.LOCKED_AGAIN -> R.string.vault_notice_locked
        VaultNotice.NOTHING_TO_FILL -> R.string.vault_notice_nothing
        VaultNotice.FAILED -> R.string.vault_notice_failed
        VaultNotice.UNLOCK_FAILED -> R.string.vault_notice_unlock_failed
    }

    /** The row of login [id] in the current list (tests). */
    fun rowFor(id: String): View? = list.findViewWithTag(id)

    /** A header, message or footer button by its tag: "search", "clear", "unlock", "open" (tests). */
    fun button(tag: String): View? = findViewWithTag("vault:$tag")

    /** The text of the current message, banner and notice (tests). */
    internal val messageText: CharSequence get() = message.text
    internal val bannerText: CharSequence? get() = banner.text.takeIf { banner.visibility == VISIBLE }
    internal val noticeText: CharSequence? get() = noticeView.text.takeIf { noticeView.visibility == VISIBLE }

    private fun action(text: Int, tag: String, accent: Boolean = false, click: () -> Unit): View = TextView(context).apply {
        this.text = context.getString(text)
        this.tag = "vault:$tag"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        minHeight = dp(40f)
        minWidth = dp(48f)
        setPadding(dp(14f), 0, dp(14f), 0)
        if (accent) {
            setTextColor(theme.onAccent)
            background = GradientDrawable().apply { setColor(theme.accent); cornerRadius = 20f * d }
        } else {
            setTextColor(theme.accentText)
        }
        isClickable = true
        isFocusable = true
        setOnClickListener {
            tap(this)
            if (!busy) click()
        }
        asButton(this)
    }

    private fun text(sp: Float, bold: Boolean = false) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun tap(v: View) {
        if (haptics()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun asButton(v: View) {
        ViewCompat.setAccessibilityDelegate(
            v,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            },
        )
    }

    companion object {
        private const val DEFAULT_HEIGHT_DP = 260f
    }
}
