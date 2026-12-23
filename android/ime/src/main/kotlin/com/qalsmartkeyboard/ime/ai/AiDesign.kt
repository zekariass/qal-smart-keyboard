package com.qalsmartkeyboard.ime.ai

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.LinearInterpolator
import com.qalsmartkeyboard.ime.CandidateStripView
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.toolbar.Motion
import com.qalsmartkeyboard.ime.toolbar.TileGridView
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import com.qalsmartkeyboard.ime.toolbar.ToolIcons

/** The fixed brand colours of the AI surfaces (U-R2): the AI gradient, as on the bar's Write pill. */
object AiBrand {
    const val START: Int = CandidateStripView.WRITE_START
    const val END: Int = CandidateStripView.WRITE_END
    const val ON_GRADIENT: Int = 0xFFFFFFFF.toInt()
}

/**
 * The Pro marker of the tools hub (U1.3), reused on the AI action chips: a gold disc with a dark crown, the same fixed
 * brand colours ([TileGridView.GOLD] / [TileGridView.GOLD_ON]) in every theme, in a ring of [ring] (the chip's fill).
 */
class ProCrownDrawable(context: Context, private val ring: Int, private val sizePx: Int) : Drawable() {
    private val context = context.applicationContext ?: context
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val b = bounds
        val r = b.width() / 2f
        fill.color = ring
        canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), r, fill)
        fill.color = TileGridView.GOLD
        canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), r * 0.84f, fill)
        ToolIcons.draw(context, canvas, ToolIcon.CROWN, b.exactCenterX(), b.exactCenterY(), r * 1.15f, TileGridView.GOLD_ON, ink, strokeScale = 1.3f)
    }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx
    override fun setAlpha(alpha: Int) { fill.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { fill.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A small filled dot (a chip's kept-session mark, ADR 0052), drawn in [color]. */
class DotDrawable(private val color: Int, private val sizePx: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        paint.color = color
        canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), bounds.width() / 2f, paint)
    }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The AI mark of the panels' headers: the brand gradient disc with white sparkles (the Write pill's mark). */
class SparkleBadgeDrawable(context: Context, private val sizePx: Int) : Drawable() {
    private val context = context.applicationContext ?: context
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shaderFor = -1

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (shaderFor != b.width()) { // built once per size, not per frame
            fill.shader = LinearGradient(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), AiBrand.START, AiBrand.END, Shader.TileMode.CLAMP)
            shaderFor = b.width()
        }
        canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), b.width() / 2f, fill)
        ToolIcons.draw(context, canvas, ToolIcon.SPARKLES, b.exactCenterX(), b.exactCenterY(), b.width() * 0.6f, AiBrand.ON_GRADIENT, ink)
    }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx
    override fun setAlpha(alpha: Int) { fill.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { fill.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * The working state's placeholder (U2.1 B): three soft lines on the result card with the AI gradient sweeping across them,
 * in place of a spinner. With "Remove animations" (animator duration scale 0) the lines stand still ([animating] false).
 * Everything is allocated in [onSizeChanged]; [onDraw] only moves the shader's matrix.
 */
class AiShimmerView(context: Context, private val theme: KeyboardTheme) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val base = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val line = RectF()
    private var shader: Shader? = null
    private var phase = 0f
    private var animator: ValueAnimator? = null

    /** The sweep runs (false with "Remove animations", and before the view is attached). */
    val animating: Boolean get() = animator?.isRunning == true

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        minimumHeight = (LINES * LINE_DP + (LINES - 1) * GAP_DP).let { (it * d).toInt() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = ((LINES * LINE_DP + (LINES - 1) * GAP_DP) * d).toInt()
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // The two brand colours, softened, with the line colour around them: a band that sweeps across.
        val soft = fun(c: Int) = (c and 0x00FFFFFF) or (0x55 shl 24)
        val edge = (AiBrand.START and 0x00FFFFFF) or (0x26 shl 24)
        shader = LinearGradient(0f, 0f, w.toFloat().coerceAtLeast(1f), 0f, intArrayOf(edge, soft(AiBrand.START), soft(AiBrand.END), edge), null, Shader.TileMode.MIRROR)
        paint.shader = shader
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Motion.enabled(context)) {
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SWEEP_MS
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        base.color = theme.pressed
        matrix.setTranslate(phase * width * 2f, 0f)
        shader?.setLocalMatrix(matrix)
        val r = LINE_DP * d / 2f
        for (i in 0 until LINES) {
            val top = i * (LINE_DP + GAP_DP) * d
            val right = width * WIDTHS[i]
            line.set(0f, top, right, top + LINE_DP * d)
            canvas.drawRoundRect(line, r, r, base)
            canvas.drawRoundRect(line, r, r, paint)
        }
    }

    companion object {
        const val LINES = 3
        const val LINE_DP = 10f
        const val GAP_DP = 10f
        const val SWEEP_MS = 1_400L
        private val WIDTHS = floatArrayOf(0.94f, 0.82f, 0.6f)
    }
}

/**
 * The AI allowance the panels show ("18 left today", U2.1): the daily figure with the largest limit among the features that
 * report one, the same rule as the companion app's Home card (`HomeAi.allowance`), from the cached plan state only.
 */
object AiUsage {
    /** The main daily allowance hint, or null when no feature reports a daily figure with a limit. */
    fun daily(a: AiAvailability?): AiQuotaHint? = a?.quota.orEmpty().entries
        .sortedBy { it.key.ordinal }
        .map { it.value }
        .filter { it.period == AiPeriod.DAILY && it.remaining != null && (it.limit ?: 0) > 0 }
        .maxByOrNull { it.limit!! }

    /**
     * The cached state says today's allowance is used up and no prepaid credit is left to carry on, and its renewal time
     * (when known) has not passed. Only then the Write panel opens on the daily-limit state; the server still decides on
     * every call, so a stale hint at worst shows the state until the next refresh.
     */
    fun exhausted(a: AiAvailability?, nowMs: Long): Boolean {
        val q = daily(a) ?: return false
        if ((q.remaining ?: 1) > 0) return false
        if ((a?.creditBalance ?: 0) > 0) return false
        val reset = q.resetsAtMs
        return reset == null || reset > nowMs
    }
}

/**
 * What the companion app last learned about its rewarded-credits placement (process-wide, in memory; the keyboard and the
 * app share one process). The keyboard cannot show an ad (that needs an activity) or ask the server itself (`:ime` is
 * network-free), so it offers "Watch a short ad" only while the app reports the placement on and a reward left today,
 * and the button opens the app's watch-ads screen ([AiLink.EARN_CREDITS]). Unknown is never offered.
 */
object AiRewardedCredits {
    /** One reward the placement grants now: [credits] per ad. */
    data class Offer(val credits: Int)

    /** Set by the app; null (the default) hides the button. */
    @Volatile var offer: () -> Offer? = { null }

    fun current(): Offer? = try {
        offer()?.takeIf { it.credits > 0 }
    } catch (e: RuntimeException) {
        null
    }
}

/** The result view's "Show changes" toggle, remembered on the device (a view preference; no text is stored). */
object AiResultPrefs {
    private const val PREFS = "zekey_ai_panels"
    private const val SHOW_CHANGES = "show_changes"

    fun showChanges(c: Context): Boolean = prefs(c).getBoolean(SHOW_CHANGES, false)

    fun setShowChanges(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean(SHOW_CHANGES, on).apply()
    }

    private fun prefs(c: Context) = (c.applicationContext ?: c).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
