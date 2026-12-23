package com.qalsmartkeyboard.ime

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.theme.ThemeCatalog
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolIconDrawable

/** What the compact monetisation strip can truthfully say from the backend entitlement snapshot. */
enum class MonetisationBannerKind { CREDIT_BALANCE, NO_CREDITS }

/**
 * The banner decision, free of Android so it is JVM-testable. Unknown state is hidden rather than guessed; a positive
 * backend `planRank` is a premium-level plan (FREE is 0 and GUEST negative), and a positive whole-credit display
 * balance counts as available credit. Guest and registered accounts deliberately follow exactly the same checks.
 */
data class MonetisationBannerState(val kind: MonetisationBannerKind, val credits: Long) {
    companion object {
        fun of(availability: AiAvailability?): MonetisationBannerState? {
            val a = availability ?: return null
            val rank = a.planRank ?: return null // loading: no entitlement answer yet
            if (rank > 0) return null // every premium-level plan, including higher tiers
            val credits = (a.creditBalance ?: return null).coerceAtLeast(0) // stale/absent balance: do not guess
            return MonetisationBannerState(
                if (credits > 0) MonetisationBannerKind.CREDIT_BALANCE else MonetisationBannerKind.NO_CREDITS,
                credits,
            )
        }
    }
}

/**
 * The compact monetisation strip immediately above the keyboard tools bar. It is one 40 dp row with an inset card,
 * has no promotional animation, never overlaps the keys, and the whole row is the plans action (no store or
 * payment-provider call starts here). Unknown or premium state is GONE; a stale cached backend answer may keep
 * rendering while offline, which is preferable to flickering the keyboard height.
 */
class MonetisationBannerView(context: Context) : LinearLayout(context) {
    var theme: KeyboardTheme = ThemeCatalog.classic(
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_YES,
    )
        set(value) {
            if (field === value) return
            field = value
            restyle()
        }

    /** Opens the companion app's existing plans/paywall screen. */
    var onOpenPlans: () -> Unit = {}

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()
    private var rendered: MonetisationBannerState? = null

    private val icon = ImageView(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.CENTER_INSIDE
    }

    private val message = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
    }

    private val cta = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        gravity = Gravity.CENTER
        maxLines = 1
        minWidth = dp(72f)
        letterSpacing = 0.01f
        setPadding(dp(13f), 0, dp(13f), 0)
    }

    private val card = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        isDuplicateParentStateEnabled = true
        clipToOutline = true
        setPadding(dp(10f), 0, dp(5f), 0)
        addView(icon, LinearLayout.LayoutParams(dp(15f), dp(15f)).apply { marginEnd = dp(7f) })
        addView(message, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(8f) })
        addView(cta, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28f)))
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(7f), dp(4f), dp(7f), dp(4f))
        isClickable = true
        isFocusable = true
        accessibilityDelegate = ButtonRole
        setOnClickListener { onOpenPlans() }
        addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        restyle()
        visibility = GONE
    }

    /** Renders the backend entitlement snapshot, or hides when it is unknown or premium. Called on every key. */
    fun bind(availability: AiAvailability?) = bindState(MonetisationBannerState.of(availability))

    internal fun bindState(state: MonetisationBannerState?) {
        // Unchanged: no text is set again and no layout of the input view is requested. The initial view is GONE,
        // which is what an initial null state shows.
        if (state == rendered) return
        rendered = state
        if (state == null) {
            visibility = GONE
            return
        }
        visibility = VISIBLE
        message.text = when (state.kind) {
            MonetisationBannerKind.CREDIT_BALANCE -> context.getString(R.string.monetisation_credits_message, state.credits)
            MonetisationBannerKind.NO_CREDITS -> context.getString(R.string.monetisation_no_credits_message)
        }
        cta.text = context.getString(R.string.ai_link_upgrade)
        contentDescription = context.getString(R.string.monetisation_banner_description, message.text, cta.text)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(HEIGHT_DP), MeasureSpec.EXACTLY))
    }

    private fun restyle() {
        val t = theme
        val radius = 12f * d
        card.background = GradientDrawable().apply {
            cornerRadius = radius
            // The keyboard's card/key surface: visibly distinct from the strip, with checked text/icon contrast.
            setColor(t.key)
            if (t.hasBorder) setStroke(dp(1f), t.border)
        }
        card.foreground = ripple(t.keyText, radius)
        icon.setImageDrawable(ToolIconDrawable(context, ToolIcon.ASSIST, t.accentText, dp(15f)))
        message.setTextColor(t.keyText)
        cta.background = GradientDrawable().apply {
            cornerRadius = 14f * d
            setColor(t.accent)
        }
        cta.setTextColor(t.onAccent)
    }

    private fun ripple(color: Int, radius: Float): RippleDrawable {
        val pressed = Color.argb(36, Color.red(color), Color.green(color), Color.blue(color))
        val mask = GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(pressed), null, mask)
    }

    private object ButtonRole : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    }

    companion object {
        /**
         * The strip is offered above ordinary fields only: never in a sensitive one (password, or no personalised
         * learning) and never in landscape, where the screen has no room to spare.
         */
        fun allowedIn(profile: InputProfile, landscape: Boolean): Boolean =
            !landscape && profile.kind != FieldKind.PASSWORD && profile.learningAllowed

        /** Compact, but with enough room for real card/button padding. */
        const val HEIGHT_DP = 40f
    }
}
