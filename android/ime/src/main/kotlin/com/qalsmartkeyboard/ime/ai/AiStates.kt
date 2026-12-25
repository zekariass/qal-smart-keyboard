package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.theme.KeyboardTheme
import com.qalsmartkeyboard.ime.toolbar.ToolIcon
import java.text.DateFormat
import java.util.Date

/**
 * One button of a full-panel state (U2.1 E): its label, and either a link into the app, the panel's Retry or, with [dismiss],
 * "Not now": the panel closes and nothing else happens (U5.3).
 */
data class AiStateAction(val label: String, val primary: Boolean, val link: AiLink? = null, val retry: Boolean = false, val dismiss: Boolean = false)

/**
 * A full-panel state in plain words (U2.1 E, Figma 05 "Daily limit"): what happened ([title]), what it means ([body]: when
 * it renews, that typing is unaffected), and real buttons. The daily limit, signed out, offline and update needed share
 * this layout, each with its own message and action (Sign in · Retry · Update).
 */
data class AiStateCopy(val kind: Kind, val title: String, val body: String?, val actions: List<AiStateAction>) {
    enum class Kind { LIMIT, SIGNED_OUT, GUEST_PENDING, OFFLINE, UPDATE }

    /**
     * Signed out and offline are the keyboard's empty and error states (U5.3, Figma `35:605`): a glyph in a circle, what
     * happened, what still works and one next step, drawn by [com.qalsmartkeyboard.ime.toolbar.KeyboardEmptyState]. The
     * daily limit, the pending guest session and the update keep the U2.1 layout.
     */
    val emptyStyle: Boolean get() = kind == Kind.SIGNED_OUT || kind == Kind.OFFLINE

    /** The glyph of the empty-state layout: a person (signed out) or the retry arrow (offline). */
    val icon: ToolIcon get() = if (kind == Kind.OFFLINE) ToolIcon.REFRESH else ToolIcon.PERSON
}

object AiStates {
    /**
     * The state for a failure that is one of the shared states (the quota, sign-in, offline, update), or null for any other
     * failure (it keeps its message with Retry / Close). [availability] gives the daily figure and the plan; [offer] is
     * the rewarded-credits placement as the app reported it.
     */
    fun forFailure(c: Context, f: AiFailure, availability: AiAvailability?, offer: AiRewardedCredits.Offer? = AiRewardedCredits.current()): AiStateCopy? = when (f) {
        is AiFailure.QuotaExceeded -> limit(c, availability, f.resetAtMs, f.link, f.extraLink, offer)
        AiFailure.SignInRequired -> signedOut(c, pending = false)
        AiFailure.Offline -> offline(c)
        AiFailure.UpdateRequired -> update(c)
        else -> null
    }

    /** The state the Write panel opens on instead of its chips, or null when the chips are shown. */
    fun forPanel(c: Context, a: AiAvailability?, guestPending: Boolean, nowMs: Long, offer: AiRewardedCredits.Offer? = AiRewardedCredits.current()): AiStateCopy? {
        when (a?.block) {
            AiBlock.SIGNED_OUT -> return signedOut(c, guestPending)
            AiBlock.OFFLINE -> return offline(c)
            AiBlock.UPDATE_REQUIRED -> return update(c)
            AiBlock.NONE, null -> Unit
        }
        if (!AiUsage.exhausted(a, nowMs)) return null
        // A known paid plan has no plan to go to: its way on is credits. Free, guest or unknown: Get Pro.
        val premium = (a?.planRank ?: 0) > 0
        val link = if (premium) AiLink.BUY_CREDITS else AiLink.UPGRADE
        return limit(c, a, AiUsage.daily(a)?.resetsAtMs, link, null, offer)
    }

    fun limit(c: Context, a: AiAvailability?, resetAtMs: Long?, link: AiLink?, extraLink: AiLink?, offer: AiRewardedCredits.Offer?): AiStateCopy {
        val daily = AiUsage.daily(a)
        val title = daily?.limit?.let { c.getString(R.string.ai_limit_title_daily, it) } ?: c.getString(R.string.ai_err_quota)
        val reset = resetAtMs ?: daily?.resetsAtMs
        val body = if (reset != null) {
            c.getString(R.string.ai_limit_body_reset, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(reset)))
        } else {
            c.getString(R.string.ai_state_typing_works)
        }
        val actions = ArrayList<AiStateAction>()
        if (offer != null) actions += AiStateAction(c.getString(R.string.ai_limit_watch_ad, offer.credits), primary = true, link = AiLink.EARN_CREDITS)
        if (link != null) actions += AiStateAction(linkLabel(c, link), primary = offer == null, link = link)
        if (extraLink != null) actions += AiStateAction(linkLabel(c, extraLink), primary = false, link = extraLink)
        return AiStateCopy(AiStateCopy.Kind.LIMIT, title, body, actions)
    }

    private fun signedOut(c: Context, pending: Boolean): AiStateCopy = if (pending) {
        AiStateCopy(AiStateCopy.Kind.GUEST_PENDING, c.getString(R.string.ai_status_guest_pending), c.getString(R.string.ai_state_typing_works), emptyList())
    } else {
        AiStateCopy(
            AiStateCopy.Kind.SIGNED_OUT, c.getString(R.string.empty_ai_signed_out_title), c.getString(R.string.empty_ai_signed_out_body),
            listOf(
                AiStateAction(c.getString(R.string.empty_ai_sign_in), primary = true, link = AiLink.SIGN_IN),
                AiStateAction(c.getString(R.string.empty_not_now), primary = false, dismiss = true),
            ),
        )
    }

    private fun offline(c: Context) = AiStateCopy(
        AiStateCopy.Kind.OFFLINE, c.getString(R.string.empty_offline_title), c.getString(R.string.empty_ai_offline_body),
        listOf(AiStateAction(c.getString(R.string.empty_try_again), primary = true, retry = true)),
    )

    private fun update(c: Context) = AiStateCopy(
        AiStateCopy.Kind.UPDATE, c.getString(R.string.ai_status_update), c.getString(R.string.ai_err_update),
        listOf(AiStateAction(AiMessages.link(c, AiLink.UPDATE_APP), primary = true, link = AiLink.UPDATE_APP)),
    )

    /** The daily limit's plan button reads "Get Pro" (the paywall it opens is the server-driven one, as before). */
    private fun linkLabel(c: Context, l: AiLink) = if (l == AiLink.UPGRADE) c.getString(R.string.ai_limit_get_pro) else AiMessages.link(c, l)
}

/**
 * The result text (U2.1 C): the result as it reads, or with "Show changes" the original and the result merged word by word
 * ([AiDiff]): removed words struck through in the hint colour, added words bold and underlined in the accent text colour
 * (theme tokens readable on the card, so every theme keeps its contrast; underline and strike-through carry the meaning
 * without colour).
 */
object AiResultText {
    fun build(theme: KeyboardTheme, original: String, result: String, showChanges: Boolean): CharSequence {
        if (!showChanges) return result
        val out = SpannableStringBuilder()
        val segments = AiDiff.diff(original, result)
        segments.forEachIndexed { i, s ->
            val start = out.length
            out.append(s.text)
            val end = out.length
            when (s.kind) {
                AiDiff.Kind.SAME -> Unit
                AiDiff.Kind.REMOVED -> {
                    out.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(ForegroundColorSpan(theme.hintText), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    // A removed run followed by its replacement reads "old new": a plain space between them.
                    val next = segments.getOrNull(i + 1)
                    if (next?.kind == AiDiff.Kind.ADDED && !s.text.last().isWhitespace() && !next.text.first().isWhitespace()) out.append(' ')
                }
                AiDiff.Kind.ADDED -> {
                    out.setSpan(ForegroundColorSpan(theme.accentText), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
        return out
    }

    /** What TalkBack reads for the changes view: how many words went and came, then the result. */
    fun description(c: Context, original: String, result: String): String {
        val (removed, added) = AiDiff.counts(AiDiff.diff(original, result))
        return c.getString(R.string.ai_changes_desc, removed, added) + " " + result
    }
}
