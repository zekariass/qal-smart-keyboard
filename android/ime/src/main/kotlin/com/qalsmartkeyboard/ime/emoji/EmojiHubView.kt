package com.qalsmartkeyboard.ime.emoji

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.qalsmartkeyboard.ime.KeyboardController
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.sticker.StickerScreen
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.StickerPanelView
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolIconDrawable
import com.qalsmartkeyboard.ime.toolbar.ToolIcons
import com.qalsmartkeyboard.ime.wordart.WordArtPanelView

/**
 * The one Emoji · Stickers · Word Art panel (U2.5, Figma `19:1023`): a tab strip (the three tabs as a segmented control, and
 * the search button) over the body of the tab that is up. The bodies are the existing views, kept alive side by side and only
 * shown or hidden, so each tab keeps its own scroll position, and Word Art its text, while the tabs change; the search text
 * lives in [EmojiController.query]. Which tab is up is the controller's ([EmojiController.tab]); this view only draws it and
 * forwards the taps, so a tap on a tab and a call to [EmojiController.selectTab] are the same thing.
 *
 * The strip steps aside while the sticker maker is up (it has its own header and needs the whole height). The panel takes the
 * height the keyboard's key area has, the strip [STRIP_DP] of it. Colours: theme tokens only. The tabs are exposed as tabs:
 * a role of "Tab", the label, and the selected state.
 */
class EmojiHubView(
    context: Context,
    val emojiBody: EmojiPanelView,
    val stickerBody: StickerPanelView,
    val wordArtBody: WordArtPanelView,
) : LinearLayout(context) {
    var controller: KeyboardController? = null

    /** The height to take: the key area's, so the keyboard does not change size. */
    var heightProvider: () -> Int = { 0 }

    /** Whether a tap gives haptic feedback (the keys' setting). */
    var haptics: () -> Boolean = { true }

    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            restyle()
        }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    private val tabs = EmojiTab.entries.associateWith { TabView(context, it) }
    private val segmented = LinearLayout(context).apply { orientation = HORIZONTAL }
    private val searchButton = SearchButton(context)
    private val strip = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8f), 0, dp(4f), 0)
    }
    private val body = FrameLayout(context)

    init {
        orientation = VERTICAL
        for (t in EmojiTab.entries) {
            segmented.addView(tabs.getValue(t), LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        strip.addView(segmented, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(6f) })
        strip.addView(searchButton, LayoutParams(dp(TARGET_DP), dp(TARGET_DP)))
        addView(strip, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(STRIP_DP)))
        for (v in listOf(emojiBody, stickerBody, wordArtBody)) {
            body.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        addView(body, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        for (v in listOf(emojiBody, stickerBody, wordArtBody)) v.visibility = GONE
        emojiBody.visibility = VISIBLE
        contentDescription = context.getString(R.string.key_emoji_description)
        restyle()
    }

    /** The height the body of the tab that is up gets: the panel's, less the strip while it is shown. */
    fun bodyHeightPx(): Int = (heightProvider().takeIf { it > 0 } ?: dp(DEFAULT_HEIGHT_DP)) - if (strip.visibility == VISIBLE) dp(STRIP_DP) else 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = heightProvider().takeIf { it > 0 } ?: dp(DEFAULT_HEIGHT_DP)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    /** Reads the tab and the query from the emoji state and shows the matching body, strip state and search button. */
    fun sync() {
        val e = controller?.emoji ?: return
        val tab = e.tab
        val making = tab == EmojiTab.STICKERS && stickerBody.controller?.screen == StickerScreen.MAKE
        strip.visibility = if (making) GONE else VISIBLE
        emojiBody.visibility = if (tab == EmojiTab.EMOJI) VISIBLE else GONE
        stickerBody.visibility = if (tab == EmojiTab.STICKERS) VISIBLE else GONE
        wordArtBody.visibility = if (tab == EmojiTab.WORD_ART) VISIBLE else GONE
        for ((t, v) in tabs) v.setSelectedTab(t == tab)
        // Word Art has no search: its text field is the thing typed.
        searchButton.visibility = if (tab == EmojiTab.WORD_ART) GONE else VISIBLE
        val query = e.query.trim()
        searchButton.active = query.isNotEmpty()
        searchButton.contentDescription = when {
            query.isNotEmpty() -> context.getString(R.string.emoji_search_active, query)
            tab == EmojiTab.STICKERS -> context.getString(R.string.sticker_search)
            else -> context.getString(R.string.emoji_search)
        }
        searchButton.invalidate()
    }

    private fun restyle() {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, if (theme.isGradient) theme.backgroundStops else intArrayOf(theme.bgTop, theme.bgTop))
        segmented.background = DrawnInset(
            GradientDrawable().apply { setColor(theme.special); cornerRadius = dp(18f).toFloat() },
            0, dp(6f), 0, dp(6f),
        )
        for (v in tabs.values) v.restyle()
        searchButton.invalidate()
    }

    private fun haptic() {
        if (haptics()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    // ------------------------------------------------------------------ tests

    /** The tab buttons in order (tests). */
    internal fun tabView(t: EmojiTab): TextView = tabs.getValue(t)

    internal val searchView: View get() = searchButton
    internal val stripView: View get() = strip

    // ------------------------------------------------------------------ the strip

    /** One tab of the segmented control: an icon and a label, the selected one on a raised pill. 48 dp high to touch. */
    /** An inset drawable that reports no padding: the inset is only how it is drawn, the touch target stays the whole view. */
    private class DrawnInset(drawable: android.graphics.drawable.Drawable, l: Int, t: Int, r: Int, b: Int) : InsetDrawable(drawable, l, t, r, b) {
        override fun getPadding(padding: android.graphics.Rect): Boolean = false
    }

    private inner class TabView(context: Context, private val tab: EmojiTab) : TextView(context) {
        private var chosen = false

        init {
            val label = context.getString(
                when (tab) {
                    EmojiTab.EMOJI -> R.string.key_emoji_description
                    EmojiTab.STICKERS -> R.string.tool_stickers
                    EmojiTab.WORD_ART -> R.string.wordart_tab
                },
            )
            text = label
            contentDescription = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            compoundDrawablePadding = dp(5f)
            setPadding(dp(8f), 0, dp(8f), 0)
            minimumHeight = dp(TARGET_DP)
            isClickable = true
            isFocusable = true
            // On a very large font the labels need the whole width: the icons give way, never the words.
            if (resources.configuration.fontScale >= 1.3f) compoundDrawablePadding = 0
            setOnClickListener {
                haptic()
                controller?.emoji?.selectTab(tab)
            }
            ViewCompat.setAccessibilityDelegate(
                this,
                object : AccessibilityDelegateCompat() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                        info.roleDescription = context.getString(R.string.emoji_tab_role)
                        info.isSelected = chosen
                    }
                },
            )
        }

        fun setSelectedTab(on: Boolean) {
            if (on == chosen && background != null) return
            chosen = on
            restyle()
            isSelected = on
        }

        fun restyle() {
            val ink = if (chosen) theme.keyText else theme.stripText
            setTextColor(ink)
            typeface = if (chosen) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
            if (resources.configuration.fontScale < 1.3f) {
                val icon = when (tab) {
                    EmojiTab.EMOJI -> ToolIcon.EMOJI
                    EmojiTab.STICKERS -> ToolIcon.STICKER
                    EmojiTab.WORD_ART -> ToolIcon.WORD_ART
                }
                val size = dp(16f)
                setCompoundDrawablesRelative(
                    ToolIconDrawable(context, icon, if (chosen) theme.accentText else theme.stripText, size).apply { setBounds(0, 0, size, size) },
                    null, null, null,
                )
            }
            // The visible pill is 30 dp inside the 36 dp track (Figma: 28 inside 34), the touch target the full 48 dp.
            background = if (chosen) {
                DrawnInset(
                    GradientDrawable().apply {
                        setColor(theme.key)
                        cornerRadius = dp(15f).toFloat()
                        if (theme.hasBorder) setStroke(theme.borderWidthDp.times(d).toInt().coerceAtLeast(1), theme.border)
                    },
                    dp(3f), dp(9f), dp(3f), dp(9f),
                )
            } else {
                null
            }
        }
    }

    /** The search button: a magnifier, in the accent colour while a search text is kept. 48 dp. */
    private inner class SearchButton(context: Context) : View(context) {
        var active = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.emoji_search)
            setOnClickListener {
                haptic()
                controller?.emoji?.openSearch()
            }
            ViewCompat.setAccessibilityDelegate(
                this,
                object : AccessibilityDelegateCompat() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = Button::class.java.name
                    }
                },
            )
        }

        override fun onDraw(canvas: Canvas) {
            ToolIcons.draw(context, canvas, ToolIcon.SEARCH, width / 2f, height / 2f, 22f * d, if (active) theme.accentText else theme.stripText, paint)
            if (active) {
                paint.style = Paint.Style.FILL
                paint.color = theme.accent
                canvas.drawCircle(width / 2f + 9f * d, height / 2f - 9f * d, 3.5f * d, paint)
            }
        }
    }

    companion object {
        /** The tab strip's height: 48 dp, the touch target (Figma draws a 46 dp strip with a 36 dp track). */
        const val STRIP_DP = 48f
        private const val TARGET_DP = 48f
        private const val DEFAULT_HEIGHT_DP = 250f
    }
}
