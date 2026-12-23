package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
 * where the vault cannot serve the field. V2 H1: a line names the app the field belongs to (label and package, with a
 * warning when Play did not install it); an unlinked app or a browser gets no list until the person searches or taps
 * "Show all logins"; a password of an unlinked login asks once more on a line that names the app. The bar above shows a back arrow and the title. While the panel is open the
 * keyboard window is secure (no screenshots or recordings), set by the service.
 *
 * It draws the state the [com.qalsmartkeyboard.ime.vault.VaultPanelController] holds and reports taps; it never sees a
 * value and logs nothing.
 *
 * Layout (U2.7, after the Figma frame `20:876`): a "Filling for <app>" card (the app's initial in an accent squircle, its
 * package and, when Play installed it, "from Google Play", the shield) over the warnings card (a warn-tinted rounded
 * card, one per line), the section header with "Show all logins" and the search icon button, the login cards (the
 * login's initial in a muted circle, name and masked login, a tonal Fill chip saying what a tap fills; the card itself is
 * the tap target, with a ripple) and a footer: back to the keys, "Passwords are filled, never shown here." and Open
 * vault. States that cannot serve a login show a hero glyph in a key-coloured circle over the message and its buttons.
 * Colours: theme tokens only (the tonal tint is the accent at low alpha, as the lock badge's).
 */
class VaultPanelView(context: Context) : FrameLayout(context) {
    var heightProvider: () -> Int = { 0 }
    var onChoose: (VaultLabel) -> Unit = {}
    var onSearch: () -> Unit = {}
    var onClearSearch: () -> Unit = {}
    var onUnlock: () -> Unit = {}
    var onOpenVault: () -> Unit = {}
    var onShowAll: () -> Unit = {}
    var onConfirm: () -> Unit = {}
    var onCancelConfirm: () -> Unit = {}
    var onUseKeys: () -> Unit = {}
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

    /** Who the panel fills for (V2 H1): a card with the app's initial in a squircle, "Filling for <app>" and its package. */
    private val who = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
    }
    private val whoIcon = squircle(32f, 10f)
    private val whoTitle = text(15f, bold = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val whoSub = text(13f).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val whoShield = FrameLayout(context)

    /** What TalkBack and the tests read for the card: the same "In <app> · <package>" line as before the redesign. */
    private var whoDescription: String = ""
    private val bannerCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
    }
    private val bannerWrap = FrameLayout(context).apply {
        setPadding(dp(12f), dp(4f), dp(12f), 0)
    }
    private val banner = text(11.5f)
    private val heading = text(13f, bold = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16f), 0, dp(6f), 0)
    }
    private val noticeView = text(12f).apply { setPadding(dp(16f), 0, dp(16f), dp(2f)) }
    private val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(2f), 0, dp(4f))
    }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(20f))
        addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    private val hero = FrameLayout(context).apply {
        visibility = GONE
    }
    private val messageTitle = text(16f, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(28f), 0, dp(28f), dp(4f))
        visibility = GONE
    }
    private val message = text(14f).apply {
        gravity = Gravity.CENTER
        setPadding(dp(28f), 0, dp(28f), 0)
    }
    private val messageButtons = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }
    private val messageBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
    }
    private val messageScroll = ScrollView(context).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
    }
    /** The compact strip of the states that have no login to offer: a lock badge, the message and the one button that helps. */
    private val compactCard = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        visibility = GONE
    }
    private val compactText = text(13f)
    private val footer = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        setPadding(dp(4f), 0, dp(6f), 0)
    }

    private val panelColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    /** The labels shown by the last [render] (tests). */
    var shown: List<VaultLabel> = emptyList()
        private set

    init {
        who.addView(whoIcon, LinearLayout.LayoutParams(dp(32f), dp(32f)))
        val whoTexts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), 0, dp(8f), 0)
        }
        whoTexts.addView(whoTitle)
        whoTexts.addView(whoSub)
        who.addView(whoTexts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        who.addView(whoShield, LinearLayout.LayoutParams(dp(20f), dp(20f)))
        bannerCard.addView(banner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        header.addView(heading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        messageBox.addView(hero, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        (hero.layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(8f)
        messageBox.addView(messageTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        messageBox.addView(message, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        messageBox.addView(messageButtons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) })
        bannerWrap.addView(bannerCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val column = panelColumn
        column.addView(who, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(bannerWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)))
        column.addView(noticeView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // The message states sit in a scroll view that fills the middle: a small panel height or large text never
        // clips the buttons away.
        messageScroll.addView(messageBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val middle = FrameLayout(context)
        middle.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        middle.addView(messageScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        middle.addView(compactCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { setMargins(dp(8f), dp(6f), dp(8f), dp(6f)) })
        column.addView(middle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        column.addView(footer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        render(state, notice, busy)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // As tall as what it shows, never taller than the keys it replaces: a message or one login does not stretch
        // into an empty key-area-sized window.
        val max = heightProvider().takeIf { it > 0 } ?: dp(DEFAULT_HEIGHT_DP)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(minOf(measuredHeight, max), MeasureSpec.EXACTLY))
    }

    /** Draws [state]; called whenever the controller changes and when the theme changes. */
    fun render(state: VaultPanelState, notice: VaultNotice?, busy: Boolean) {
        this.state = state
        this.notice = notice
        this.busy = busy
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (theme.isGradient) theme.backgroundStops else intArrayOf(theme.bgTop, theme.bgTop))
        listOf(heading, message, messageTitle).forEach { it.setTextColor(theme.stripText) }
        whoIcon.setTextColor(theme.onAccent)
        (whoIcon.background as? GradientDrawable)?.setColor(theme.accent)
        whoTitle.setTextColor(theme.accentText)
        whoSub.setTextColor(theme.accentText)
        who.background = GradientDrawable().apply {
            cornerRadius = 14f * d
            setColor(withAlpha(theme.accent, 0.14f))
            if (theme.hasBorder) setStroke(dp(theme.borderWidthDp), theme.border)
        }
        banner.setTextColor(theme.warn)
        bannerCard.background = GradientDrawable().apply {
            cornerRadius = 10f * d
            setColor(withAlpha(theme.warn, 0.12f))
            setStroke(dp(1f), withAlpha(theme.warn, 0.35f))
        }
        noticeView.setTextColor(theme.warn)
        placeContext(inList = false)
        list.removeAllViews()
        messageButtons.removeAllViews()
        while (header.childCount > 1) header.removeViewAt(1)
        footer.removeAllViews()
        compactCard.removeAllViews() // a stale hidden strip must not answer button("open") for the visible footer
        compactCard.visibility = GONE
        footer.visibility = if (state is VaultPanelState.Ready) VISIBLE else GONE
        noticeView.text = notice?.let { context.getString(noticeText(it)) }.orEmpty()
        noticeView.visibility = if (notice == null) GONE else VISIBLE
        shown = emptyList()
        bannerWrap.visibility = GONE
        who.visibility = GONE
        header.visibility = GONE
        hero.visibility = GONE
        hero.removeAllViews()
        messageTitle.visibility = GONE
        when (state) {
            is VaultPanelState.Ready -> renderList(state)
            VaultPanelState.Locked -> showCompact(R.string.vault_locked_body, Primary.UNLOCK)
            VaultPanelState.DeviceLocked -> showCompact(R.string.vault_device_locked_body)
            VaultPanelState.NoVault -> showCompact(R.string.vault_no_vault_body, Primary.OPEN)
            VaultPanelState.Unavailable -> showCompact(R.string.vault_unavailable_body, Primary.OPEN)
            VaultPanelState.OwnApp -> showCompact(R.string.vault_own_app_body)
            VaultPanelState.NoTextField -> showCompact(R.string.vault_no_text_body)
            VaultPanelState.Failed -> showCompact(R.string.vault_failed_body, Primary.OPEN)
            VaultPanelState.Loading, VaultPanelState.Closed -> showCompact(R.string.vault_loading)
        }
    }

    private enum class Primary { UNLOCK, OPEN }

    /**
     * The states with no login to offer: one card that keeps the panel a strip (the keys stay under it, see
     * [com.qalsmartkeyboard.ime.vault.keepsKeys]): the lock badge, the message, and the button that helps. That is the
     * Unlock pill, or the Open vault pill where the vault has to be set up or reached in the app; otherwise Open vault is
     * a plain link under the message.
     */
    private fun showCompact(text: Int, primary: Primary? = null) {
        scroll.visibility = GONE
        messageScroll.visibility = GONE
        compactCard.visibility = VISIBLE
        compactCard.removeAllViews()
        compactCard.background = GradientDrawable().apply {
            cornerRadius = 16f * d
            setColor(theme.key)
            if (theme.hasBorder) setStroke(dp(theme.borderWidthDp), theme.border)
        }
        val badge = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(withAlpha(theme.accent, 0.16f))
            }
            addView(GlyphView(context, ToolIcon.LOCK, theme.accent, 22f), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        compactCard.addView(badge, LinearLayout.LayoutParams(dp(42f), dp(42f)))
        compactText.text = context.getString(text)
        compactText.setTextColor(theme.keyText)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), 0, dp(10f), 0)
        }
        (compactText.parent as? ViewGroup)?.removeView(compactText)
        column.addView(compactText)
        if (primary != Primary.OPEN) {
            val link = action(R.string.vault_open_app, "open", compact = true) { onOpenVault() } as TextView
            link.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            link.setPadding(0, 0, dp(10f), 0)
            link.minHeight = dp(30f)
            column.addView(link)
        }
        compactCard.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        when (primary) {
            Primary.UNLOCK -> compactCard.addView(pill(R.string.vault_unlock, "unlock", ToolIcon.LOCK) { onUnlock() })
            Primary.OPEN -> compactCard.addView(pill(R.string.vault_open_app, "open", null) { onOpenVault() })
            null -> Unit
        }
    }

    /**
     * Where the app line and the warnings sit: above the header while a message shows, at the top of the scrolling list
     * while logins are listed, so they scroll away and the logins get the panel's height instead of a sliver under them.
     */
    private fun placeContext(inList: Boolean) {
        val target = if (inList) list else panelColumn
        if (who.parent === target) return
        (who.parent as? ViewGroup)?.removeView(who)
        (bannerWrap.parent as? ViewGroup)?.removeView(bannerWrap)
        val lp = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        target.addView(who, 0, lp().apply { setMargins(dp(12f), dp(6f), dp(12f), dp(2f)) })
        target.addView(bannerWrap, 1, lp())
    }

    private fun showMessage(text: Int, icon: ToolIcon? = null) = showMessage(context.getString(text), icon)

    private fun showMessage(text: String, icon: ToolIcon? = null, title: String? = null) {
        if (icon != null) {
            hero.visibility = VISIBLE
            hero.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (title != null) withAlpha(theme.accent, 0.16f) else theme.key)
                if (title == null && theme.hasBorder) setStroke(dp(theme.borderWidthDp), theme.border)
            }
            hero.addView(GlyphView(context, icon, theme.accent, 22f), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        if (title != null) {
            messageTitle.text = title
            messageTitle.visibility = VISIBLE
            message.setTextColor(withAlpha(theme.stripText, 0.75f))
            message.textSize = 13.5f
        } else {
            message.textSize = 14f
        }
        message.text = text
        messageScroll.visibility = VISIBLE
        scroll.visibility = GONE
    }

    private fun renderList(s: VaultPanelState.Ready) {
        header.visibility = VISIBLE
        heading.text = when (s.mode) {
            ListMode.MATCHES -> context.getString(R.string.vault_matches_heading)
            ListMode.UNLINKED, ListMode.ALL -> context.getString(R.string.vault_all_heading)
            ListMode.SEARCH -> context.getString(R.string.vault_results_heading, s.query)
        }
        ViewCompat.setAccessibilityHeading(heading, true)
        if (s.mode == ListMode.SEARCH) header.addView(action(R.string.vault_clear_search, "clear", compact = true) { onClearSearch() })
        // "Show all logins" sits by the search button where a list could hold more (added below, before it is known).
        val showAllSlot = header.childCount
        header.addView(iconAction(ToolIcon.SEARCH, R.string.vault_search, "search") { onSearch() })
        footer.addView(iconAction(ToolIcon.KEYBOARD, R.string.emoji_back_to_keys, "keys") { onUseKeys() })
        footer.addView(lockNote(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        footer.addView(action(R.string.vault_open_app, "open", glyph = ToolIcon.EXTERNAL) { onOpenVault() })
        val app = s.requester
        // Who the field belongs to, before anything is filled (V2 H1).
        if (app != null) {
            whoDescription = context.getString(R.string.vault_for_app, app.label, app.packageName)
            whoTitle.text = context.getString(R.string.vault_filling_for, app.label)
            whoSub.text = if (app.fromPlayStore) context.getString(R.string.vault_from_play, app.packageName) else app.packageName
            whoIcon.text = app.label.firstOrNull()?.uppercase() ?: "?"
            whoShield.removeAllViews()
            whoShield.visibility = if (app.fromPlayStore) VISIBLE else GONE
            whoShield.addView(GlyphView(context, ToolIcon.SHIELD, theme.accentText, 20f), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            who.contentDescription = whoDescription
            who.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            whoIcon.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            whoTitle.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            whoSub.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            who.visibility = VISIBLE
        }
        // Not installed by Play; the keyboard cannot see the site in a browser; an unlinked login could belong to another
        // app; a field that may not be a password field gets the login (V2 M1).
        val warnings = buildList {
            if (app != null && !app.fromPlayStore) add(context.getString(R.string.vault_not_from_play))
            // With no list yet, the message below already says the same; the banner would repeat it.
            val messageSaysIt = s.mode == ListMode.UNLINKED && s.items.isEmpty() && s.confirm == null
            if (messageSaysIt) Unit
            else if (s.browser) add(context.getString(R.string.vault_browser_banner))
            else if (s.mode != ListMode.MATCHES) add(context.getString(R.string.vault_unlinked_banner))
            if (s.ambiguous) add(context.getString(R.string.vault_ambiguous_banner))
        }
        if (warnings.isNotEmpty()) {
            banner.text = warnings.joinToString("\n")
            bannerWrap.visibility = VISIBLE
        }
        val appName = app?.label.orEmpty()
        val confirm = s.confirm
        if (confirm != null) {
            // The second tap for a password of a login that is not linked to this app: a focused prompt — the list
            // header and the warnings it repeats step out of the way, the slim who-line stays.
            header.visibility = GONE
            bannerWrap.visibility = GONE
            showMessage(
                if (s.browser) context.getString(R.string.vault_confirm_browser, confirm.title, appName)
                else context.getString(R.string.vault_confirm_app, confirm.title, appName, app?.packageName.orEmpty()),
            )
            messageButtons.addView(action(R.string.vault_cancel, "cancel") { onCancelConfirm() })
            messageButtons.addView(pill(R.string.vault_fill_password, "confirm", null) { onConfirm() })
            return
        }
        shown = s.items
        if (s.mode == ListMode.MATCHES || (s.mode == ListMode.UNLINKED && s.items.isNotEmpty())) {
            header.addView(action(R.string.vault_show_all, "all", compact = true) { onShowAll() }, showAllSlot)
        }
        if (s.items.isEmpty()) {
            if (s.mode == ListMode.UNLINKED) {
                // Nothing to list yet: the heading and its search icon give way to a focused empty state with the two ways on.
                header.visibility = GONE
                showMessage(
                    context.getString(if (s.browser) R.string.vault_browser_body else R.string.vault_unlinked_body, appName),
                    ToolIcon.SEARCH,
                    context.getString(if (s.browser) R.string.vault_browser_title else R.string.vault_unlinked_title, appName),
                )
                messageButtons.addView(pill(R.string.vault_search, "search", ToolIcon.SEARCH) { onSearch() })
                messageButtons.addView(
                    outlinedPill(R.string.vault_show_all, "all") { onShowAll() },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8f) },
                )
            } else {
                showMessage(R.string.vault_empty, ToolIcon.SEARCH)
            }
            return
        }
        messageScroll.visibility = GONE
        scroll.visibility = VISIBLE
        placeContext(inList = true)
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
            minimumHeight = dp(56f)
            tag = label.id
            alpha = if (usable) 1f else 0.45f
            background = ripple(
                GradientDrawable().apply {
                    cornerRadius = 14f * d
                    setColor(theme.key)
                    if (next) setStroke(dp(2f), theme.accent) else if (theme.hasBorder) setStroke(dp(theme.borderWidthDp), theme.border)
                },
            )
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.vault_item_description, label.title, label.maskedLogin, actionText)
            setOnClickListener {
                tap(this)
                if (!busy) onChoose(label)
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(12f), dp(4f), dp(12f), dp(4f))
            }
        }
        asButton(row)
        val initial = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.keyText)
            text = label.title.firstOrNull()?.uppercase() ?: "?"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(withAlpha(theme.keyText, 0.08f))
            }
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.addView(initial, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginStart = dp(12f) })
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), 0, dp(6f), 0)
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
        // The tonal Fill chip (the accent at low alpha, accent text, the key glyph): it says what a tap fills; the row is the target.
        row.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(36f)
                setPadding(dp(12f), 0, dp(14f), 0)
                background = GradientDrawable().apply {
                    cornerRadius = 18f * d
                    setColor(withAlpha(theme.accent, 0.14f))
                }
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                addView(GlyphView(context, ToolIcon.KEY, theme.accentText, 16f), LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(6f) })
                addView(
                    text(13f, bold = true).apply {
                        text = actionText
                        setTextColor(theme.accentText)
                        maxLines = 1
                    },
                )
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) },
        )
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

    /** A header, message or footer button by its tag: "search", "clear", "unlock", "open", "all", "confirm", "cancel" (tests). */
    fun button(tag: String): View? = findViewWithTag("vault:$tag")

    /** The text of the current message, banner and notice (tests). */
    internal val titleText: CharSequence? get() = messageTitle.text.takeIf { messageTitle.visibility == VISIBLE }
    internal val messageText: CharSequence get() = if (compactCard.visibility == VISIBLE) compactText.text else message.text
    internal val bannerText: CharSequence? get() = banner.text.takeIf { bannerWrap.visibility == VISIBLE }
    internal val whoText: CharSequence? get() = whoDescription.takeIf { who.visibility == VISIBLE }
    internal val noticeText: CharSequence? get() = noticeView.text.takeIf { noticeView.visibility == VISIBLE }

    private fun action(text: Int, tag: String, compact: Boolean = false, glyph: ToolIcon? = null, click: () -> Unit): View = TextView(context).apply {
        this.text = context.getString(text)
        this.tag = "vault:$tag"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 12.5f else 13f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        minHeight = dp(48f)
        minWidth = dp(48f)
        setPadding(dp(if (compact) 10f else 12f), 0, dp(if (compact) 10f else 12f), 0)
        setTextColor(theme.accentText)
        if (glyph != null) {
            setCompoundDrawables(ToolIconDrawable(context, glyph, theme.accentText, dp(16f)).also { it.setBounds(0, 0, dp(16f), dp(16f)) }, null, null, null)
            compoundDrawablePadding = dp(6f)
        }
        isClickable = true
        isFocusable = true
        setOnClickListener {
            tap(this)
            if (!busy) click()
        }
        asButton(this)
    }

    /** The primary button: an accent pill, the glyph (if any) before a bold label; the whole pill is the tap target. */
    private fun pill(label: Int, tag: String, icon: ToolIcon?, click: () -> Unit): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        this.tag = "vault:$tag"
        minimumHeight = dp(48f)
        setPadding(dp(if (icon != null) 13f else 18f), 0, dp(18f), 0)
        background = ripple(GradientDrawable().apply { setColor(theme.accent); cornerRadius = 21f * d }, 21f)
        if (icon != null) addView(GlyphView(context, icon, theme.onAccent, 17f), LinearLayout.LayoutParams(dp(17f), dp(17f)).apply { marginEnd = dp(7f) })
        addView(
            text(14f, bold = true).apply {
                this.text = context.getString(label)
                setTextColor(theme.onAccent)
                maxLines = 1
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            },
        )
        contentDescription = context.getString(label)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            tap(this)
            if (!busy) click()
        }
        asButton(this)
    }

    /** The secondary button next to a [pill]: the same shape and height, an accent outline instead of the fill. */
    private fun outlinedPill(label: Int, tag: String, click: () -> Unit): View = TextView(context).apply {
        text = context.getString(label)
        this.tag = "vault:$tag"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(theme.accentText)
        gravity = Gravity.CENTER
        minHeight = dp(48f)
        setPadding(dp(16f), 0, dp(16f), 0)
        background = ripple(GradientDrawable().apply { cornerRadius = 21f * d; setStroke(dp(1.5f), withAlpha(theme.accentText, 0.6f)) }, 21f)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            tap(this)
            if (!busy) click()
        }
        asButton(this)
    }

    /** A header icon button: the glyph centred in a 48 dp target, the label spoken (and the tag the tests use). */
    private fun iconAction(icon: ToolIcon, label: Int, tag: String, click: () -> Unit): View {
        val v = GlyphView(context, icon, theme.stripText, 18f).apply {
            this.tag = "vault:$tag"
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = context.getString(label)
            isClickable = true
            isFocusable = true
            background = ripple(GradientDrawable().apply { cornerRadius = 24f * d }, 24f)
            setOnClickListener {
                tap(this)
                if (!busy) click()
            }
        }
        asButton(v)
        return v.also {
            it.layoutParams = LinearLayout.LayoutParams(dp(48f), dp(48f))
        }
    }

    /** The footer's reassurance: a lock and "Passwords are filled, never shown here." (the design's frame `20:876`). */
    private fun lockNote(): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4f), 0, dp(4f), 0)
        addView(GlyphView(context, ToolIcon.LOCK, theme.hintText, 14f), LinearLayout.LayoutParams(dp(14f), dp(14f)).apply { marginEnd = dp(6f) })
        addView(
            text(12f).apply {
                text = context.getString(R.string.vault_never_shown)
                setTextColor(theme.hintText)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
    }

    /** The site's or app's initial on an accent squircle. */
    private fun squircle(sizeDp: Float, radiusDp: Float) = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeDp * 0.42f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(theme.onAccent)
        maxLines = 1
        background = GradientDrawable().apply {
            cornerRadius = radiusDp * d
            setColor(theme.accent)
        }
    }

    /** A [ToolIcon] glyph drawn centred in the view's bounds (the hero icons and the header's search button). */
    private inner class GlyphView(context: Context, private val icon: ToolIcon, private val color: Int, private val sizeDp: Float) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            ToolIcons.draw(context, canvas, icon, width / 2f, height / 2f, sizeDp * d, color, paint)
        }
    }

    /** The key ripple of every tappable element: the fill or stroke drawable under a pressed-colour ripple. */
    private fun ripple(content: GradientDrawable, radiusDp: Float = 14f): RippleDrawable {
        val mask = GradientDrawable().apply {
            cornerRadius = radiusDp * d
            setColor(android.graphics.Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(withAlpha(theme.pressed, 0.55f)), content, mask)
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (android.graphics.Color.alpha(color) * alpha).toInt()
        return android.graphics.Color.argb(a, android.graphics.Color.red(color), android.graphics.Color.green(color), android.graphics.Color.blue(color))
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
