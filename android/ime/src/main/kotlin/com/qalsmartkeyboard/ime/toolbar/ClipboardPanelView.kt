package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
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

/**
 * The clipboard panel (ADR 0035, redesigned in U2.4 after the Figma frame `19:846`): replaces the key area at the keyboard's
 * current height. Under a note that states the real rules ("Kept for 1 hour, up to 20 items. Passwords are never kept.")
 * and a quiet Clear all, the pinned clips sit in full-width cards and the recent ones in two columns, each with how long
 * ago it was copied. A tap pastes the clip into the field, the × on a card removes it, a long press pins or unpins it
 * (TalkBack: custom actions), Clear all removes every one. With no clips an empty state says what will appear here (or
 * that the history is off). The bar above shows the back arrow and the title; the arrow and the system Back return to the keys.
 *
 * The clips' text is shown here and handed to [onPaste] only; nothing is logged. Colours: theme tokens only (card text on
 * the key fill, the note and the empty state in the strip and hint colours on the keyboard background).
 */
class ClipboardPanelView(context: Context) : FrameLayout(context) {
    var heightProvider: () -> Int = { 0 }

    /** The clips to show, newest first. */
    var entries: () -> List<Clip> = { emptyList() }

    /** The "Clipboard history" setting: off = only the current clip is offered, without delete buttons. */
    var historyOn: () -> Boolean = { true }

    var onPaste: (Clip) -> Unit = {}
    var onDelete: (Clip) -> Unit = {}
    var onClearAll: () -> Unit = {}
    var haptics: () -> Boolean = { true }

    /** Whether a clip is pinned (the history's pin set); pinned clips form the section above the recent ones. */
    var isPinned: (Clip) -> Boolean = { false }

    /** A long press (or the TalkBack action) on a clip: pin it or unpin it. Returns false when a pin was refused (the cap). */
    var onTogglePin: (Clip) -> Boolean = { false }

    /** The time, for "2 min ago". */
    var now: () -> Long = System::currentTimeMillis

    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            render()
        }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    private val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14f), 0, dp(6f), 0)
    }
    private val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6f), 0, dp(6f), dp(6f))
    }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = true
        addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    private val emptyIcon = FrameLayout(context)
    private val emptyTitle = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(24f), dp(10f), dp(24f), 0)
    }
    private val emptyNote = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setPadding(dp(24f), dp(4f), dp(24f), 0)
    }
    private val empty = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
    }

    /** The clips shown by the last [render] (tests). */
    var shown: List<Clip> = emptyList()
        private set

    /** The pinned clips of the last [render] (tests). */
    var shownPinned: List<Clip> = emptyList()
        private set

    /** The Clear all button; null while there is nothing to clear or the history is off (tests). */
    var clearAllButton: View? = null
        private set

    /** The note under which the cards start (tests): null in the empty and history-off states. */
    var noteText: CharSequence? = null
        private set

    init {
        empty.addView(emptyIcon, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        empty.addView(emptyTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        empty.addView(emptyNote, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val middle = FrameLayout(context)
        middle.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        middle.addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        column.addView(middle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        render()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = heightProvider().takeIf { it > 0 } ?: dp(DEFAULT_HEIGHT_DP)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    /** Rebuilds from [entries]. Called on open, after a paste, delete, pin or clear, and when the theme changes. */
    fun render() {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (theme.isGradient) theme.backgroundStops else intArrayOf(theme.bgTop, theme.bgTop))
        val on = historyOn()
        shown = entries()
        val at = now()
        header.removeAllViews()
        list.removeAllViews()
        clearAllButton = null
        noteText = null
        val pinnedClips = if (on) shown.filter(isPinned) else emptyList()
        shownPinned = pinnedClips
        if (shown.isNotEmpty() && on) {
            header.visibility = VISIBLE
            header.addView(
                ToolIconDrawable(context, ToolIcon.CLOCK, theme.hintText, dp(14f)).let { drawable ->
                    View(context).apply {
                        background = drawable
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                },
                LinearLayout.LayoutParams(dp(14f), dp(14f)).apply { marginEnd = dp(6f) },
            )
            val note = context.getString(R.string.clip_note, ClipboardHistory.MAX_ITEMS)
            noteText = note
            header.addView(
                TextView(context).apply {
                    text = note
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(theme.hintText)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            clearAll().also {
                clearAllButton = it
                header.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)))
            }
        } else {
            header.visibility = GONE
        }
        pinnedClips.forEach { list.addView(pinnedCard(it, deletable = on, at)) }
        shown.filterNot { it in pinnedClips }.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { row.addView(card(it, deletable = on, at)) }
            if (pair.size == 1) row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        emptyIcon.removeAllViews()
        emptyIcon.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(theme.key)
            if (theme.hasBorder) setStroke(dp(theme.borderWidthDp), theme.border)
        }
        emptyIcon.addView(
            object : View(context) {
                private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                override fun onDraw(canvas: Canvas) {
                    ToolIcons.draw(context, canvas, ToolIcon.CLIPBOARD, width / 2f, height / 2f, 24f * d, theme.accentText, paint)
                }
            }.apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        emptyTitle.text = context.getString(if (on) R.string.clip_empty else R.string.clip_history_off)
        emptyTitle.setTextColor(theme.stripText)
        emptyNote.text = if (on) context.getString(R.string.clip_empty_note, ClipboardHistory.MAX_ITEMS) else ""
        emptyNote.setTextColor(theme.hintText)
        emptyNote.visibility = if (on) VISIBLE else GONE
        empty.visibility = if (shown.isEmpty()) VISIBLE else GONE
        scroll.visibility = if (shown.isEmpty()) GONE else VISIBLE
    }

    /** The card of clip [id] in the current list (tests). */
    fun cardFor(id: Long): View? = list.findViewWithTag(id)

    /** The delete button of clip [id] (tests). */
    fun deleteFor(id: Long): View? = list.findViewWithTag("delete:$id")

    /** The age line of clip [id]'s card: "2 min ago", "Pinned · tap to paste", or null when it shows none (tests). */
    fun metaFor(id: Long): CharSequence? = (list.findViewWithTag<View>("meta:$id") as? TextView)?.text

    private fun clearAll(): View = TextView(context).apply {
        text = context.getString(R.string.clip_clear_all)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(theme.accentText)
        gravity = Gravity.CENTER
        minHeight = dp(48f)
        minimumHeight = dp(48f)
        setPadding(dp(14f), 0, dp(14f), 0)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            tap(this)
            onClearAll()
        }
        asButton(this)
    }

    /** A recent clip: half the width, text over its age. */
    private fun card(c: Clip, deletable: Boolean, at: Long): View =
        cardView(c, deletable, pinned = false, meta = age(c, at)).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4f), dp(4f), dp(4f), dp(4f)) }
        }

    /** A pinned clip: the full width, a pin before the text, "Pinned · tap to paste" under it. */
    private fun pinnedCard(c: Clip, deletable: Boolean, at: Long): View =
        cardView(c, deletable, pinned = true, meta = context.getString(R.string.clip_pinned_meta)).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(4f), dp(4f), dp(4f), dp(4f)) }
        }

    /** How long ago [c] was copied; nothing for a clip with no time (the current clip with the history off) or one past the hour. */
    private fun age(c: Clip, at: Long): String? {
        if (c.id == 0L || c.atMs <= 0L) return null
        val ms = at - c.atMs
        if (ms < 0 || ms >= ClipboardHistory.TTL_MS) return null
        val minutes = (ms / 60_000L).toInt()
        return if (minutes < 1) context.getString(R.string.clip_age_now) else context.getString(R.string.clip_age_minutes, minutes)
    }

    private fun cardView(c: Clip, deletable: Boolean, pinned: Boolean, meta: String?): LinearLayout {
        val preview = if (c.text.length > PREVIEW_CHARS) c.text.substring(0, PREVIEW_CHARS) + "…" else c.text
        val canPin = deletable // the history is on: the current clip of the history-off mode is not kept, so it cannot be pinned
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(64f)
            tag = c.id
            background = GradientDrawable().apply {
                cornerRadius = 14f * d
                setColor(theme.key)
                if (theme.hasBorder) setStroke(dp(theme.borderWidthDp), theme.border)
            }
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(if (pinned) R.string.clip_paste_pinned_item else R.string.clip_paste_item, preview)
            setOnClickListener {
                tap(this)
                onPaste(c)
            }
            if (canPin) {
                isLongClickable = true
                setOnLongClickListener {
                    togglePin(this, c)
                    true
                }
            }
        }
        asButton(card, if (canPin) c else null, pinned)
        // The text row: the pin or link glyph, the text, the × (its own 40 dp target at the end).
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(12f), dp(10f), if (deletable) 0 else dp(10f), 0)
        }
        val glyph = when {
            pinned -> ToolIcon.PIN
            isLink(c.text) -> ToolIcon.LINK
            else -> null
        }
        if (glyph != null) {
            top.addView(
                View(context).apply {
                    background = ToolIconDrawable(context, glyph, if (pinned) theme.accentText else theme.hintText, dp(16f))
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { topMargin = dp(2f); marginEnd = dp(6f) },
            )
        }
        top.addView(
            TextView(context).apply {
                text = preview
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(theme.keyText)
                maxLines = if (pinned) 2 else 3
                ellipsize = TextUtils.TruncateAt.END
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = dp(0f) },
        )
        if (deletable) {
            top.addView(
                IconButton(context, ToolIcon.CLOSE, theme.hintText).apply {
                    tag = "delete:${c.id}"
                    contentDescription = context.getString(R.string.clip_delete_item)
                    setOnClickListener {
                        tap(this)
                        onDelete(c)
                    }
                    asButton(this, null, false)
                },
                LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { topMargin = -dp(8f) },
            )
        }
        card.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (meta != null) {
            card.addView(
                TextView(context).apply {
                    text = meta
                    tag = "meta:${c.id}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(theme.hintText)
                    maxLines = 1
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    setPadding(dp(12f), dp(4f), dp(12f), dp(10f))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        } else {
            top.setPadding(top.paddingLeft, top.paddingTop, top.paddingRight, dp(10f))
        }
        return card
    }

    /** Pins or unpins [c]; a refused pin (the cap) is said aloud, a change re-renders. */
    private fun togglePin(v: View, c: Clip) {
        if (haptics()) v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (onTogglePin(c)) render() else v.announceForAccessibility(context.getString(R.string.clip_pin_limit, ClipboardHistory.MAX_PINNED))
    }

    private fun isLink(text: String): Boolean {
        val t = text.trim()
        if (t.any { it.isWhitespace() }) return false
        return t.startsWith("http://", true) || t.startsWith("https://", true) || t.startsWith("www.", true)
    }

    private fun tap(v: View) {
        if (haptics()) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    /** The Button role; on a clip's card also the TalkBack "Pin" or "Unpin" action (the long press, for people who cannot use it). */
    private fun asButton(v: View, pinTarget: Clip?, pinned: Boolean) {
        ViewCompat.setAccessibilityDelegate(
            v,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                    if (pinTarget != null) {
                        info.addAction(
                            AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                                R.id.clip_action_pin,
                                host.context.getString(if (pinned) R.string.clip_unpin_item else R.string.clip_pin_item),
                            ),
                        )
                    }
                }

                override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
                    if (action == R.id.clip_action_pin && pinTarget != null) {
                        togglePin(host, pinTarget)
                        return true
                    }
                    return super.performAccessibilityAction(host, action, args)
                }
            },
        )
    }

    private fun asButton(v: View) = asButton(v, null, false)

    /** A small icon button (the card's ×), the icon centred in a 40 dp target. */
    internal class IconButton(context: Context, private val icon: ToolIcon, private val color: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
            isFocusable = true
        }

        override fun onDraw(canvas: Canvas) {
            ToolIcons.draw(context, canvas, icon, width / 2f, height / 2f, 18f * resources.displayMetrics.density, color, paint)
        }
    }

    companion object {
        /** A card shows at most this much of a clip (3 lines are drawn anyway); the whole clip is pasted. */
        const val PREVIEW_CHARS = 300
        private const val DEFAULT_HEIGHT_DP = 260f
    }
}
