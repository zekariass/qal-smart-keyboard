package com.qalsmartkeyboard.app.autofill

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.InlinePresentation
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.qalsmartkeyboard.app.MainActivity
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.ime.KeyboardImeService
import com.qalsmartkeyboard.ime.ai.AiLink

/**
 * How many datasets of one response get an inline chip, given the keyboard's [max] (ADR 0051, R2 P4). The keyboard shows
 * only datasets that carry an inline presentation, so this decides what the person sees in the bar: the logins first,
 * newest first, then "Suggest strong password", then "Search Zekey" (pinned at the end, the way to every other login).
 * When the keyboard's maximum leaves room, one slot each is kept for the generator and the search; otherwise the logins
 * come first.
 */
internal object InlineChipRules {
    data class Allotment(val logins: Int, val generator: Boolean, val search: Boolean) {
        val total: Int get() = logins + (if (generator) 1 else 0) + (if (search) 1 else 0)
    }

    fun allot(max: Int, logins: Int, generator: Boolean, search: Boolean): Allotment {
        if (max <= 0) return Allotment(0, generator = false, search = false)
        val extras = (if (generator) 1 else 0) + (if (search) 1 else 0)
        val loginSlots = when {
            logins <= 0 -> 0
            max > extras -> minOf(logins, max - extras)
            else -> minOf(logins, max)
        }
        var left = max - loginSlots
        val g = generator && left > 0
        if (g) left--
        val s = search && left > 0
        return Allotment(loginSlots, g, s)
    }
}

/**
 * The inline chips of one fill response (API 30+), built in the style the keyboard asked for ([InlineSuggestionsRequest]
 * from Zekey's keyboard or any other that supports inline suggestions). A chip shows a name and a masked login, never a
 * password: the value is written by the autofill framework only when the person taps the chip. Chip [index] takes the
 * request's spec at that position (the last spec repeats); a spec without the v1 inline UI style gets no chip.
 *
 * The attribution (shown on a long press) opens Zekey's password manager; it is immutable and carries no secret.
 */
// Content.getSlice() is the documented way to hand InlineSuggestionUi content to an InlinePresentation; lint flags it
// because it is declared on a base class restricted to androidx.autofill.
@SuppressLint("RestrictedApi")
@RequiresApi(Build.VERSION_CODES.R)
internal class InlineChips(private val context: Context, request: InlineSuggestionsRequest) {
    private val specs: List<InlinePresentationSpec> = request.inlinePresentationSpecs
    val max: Int = request.maxSuggestionCount

    fun allot(logins: Int, generator: Boolean, search: Boolean): InlineChipRules.Allotment =
        InlineChipRules.allot(if (specs.isEmpty()) 0 else max, logins, generator, search)

    private val attribution: PendingIntent by lazy {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(KeyboardImeService.EXTRA_OPEN_LINK, AiLink.PASSWORD_MANAGER.name)
        PendingIntent.getActivity(context, ATTRIBUTION_REQUEST, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun spec(index: Int): InlinePresentationSpec? {
        if (specs.isEmpty()) return null
        val spec = specs[minOf(index, specs.size - 1)]
        return spec.takeIf { UiVersions.getVersions(it.style).contains(UiVersions.INLINE_UI_VERSION_1) }
    }

    private fun icon(res: Int): Icon = Icon.createWithResource(context, res)

    /** A login: its name and masked login. */
    fun login(index: Int, title: String, maskedLogin: String): InlinePresentation? {
        val spec = spec(index) ?: return null
        val content = InlineSuggestionUi.newContentBuilder(attribution)
            .setTitle(title)
            .setStartIcon(icon(R.drawable.ic_inline_zekey_key))
            .setContentDescription(if (maskedLogin.isEmpty()) title else "$title, $maskedLogin")
        if (maskedLogin.isNotEmpty()) content.setSubtitle(maskedLogin)
        return InlinePresentation(content.build().slice, spec, false)
    }

    /** "Suggest strong password". */
    fun generator(index: Int): InlinePresentation? {
        val spec = spec(index) ?: return null
        val title = context.getString(R.string.pm_suggest_password)
        val content = InlineSuggestionUi.newContentBuilder(attribution)
            .setTitle(title)
            .setStartIcon(icon(R.drawable.ic_inline_zekey_key))
            .setContentDescription(title)
        return InlinePresentation(content.build().slice, spec, false)
    }

    /** "Search Zekey": an icon-only chip pinned at the end of the row. */
    fun search(index: Int): InlinePresentation? {
        val spec = spec(index) ?: return null
        val content = InlineSuggestionUi.newContentBuilder(attribution)
            .setStartIcon(icon(R.drawable.ic_inline_zekey_search))
            .setContentDescription(context.getString(R.string.pm_search_zekey))
        return InlinePresentation(content.build().slice, spec, true)
    }

    /** "Unlock Zekey" on the locked response: pinned, with its icon and title. */
    fun unlock(): InlinePresentation? {
        val spec = spec(0) ?: return null
        val title = context.getString(R.string.pm_unlock_zekey)
        val content = InlineSuggestionUi.newContentBuilder(attribution)
            .setTitle(title)
            .setStartIcon(icon(R.drawable.ic_inline_zekey_lock))
            .setContentDescription(title)
        return InlinePresentation(content.build().slice, spec, true)
    }

    @Suppress("DEPRECATION") // Dataset.Builder(RemoteViews) and setInlinePresentation are the builders that exist on API 30-32
    fun attach(dataset: Dataset.Builder, chip: InlinePresentation?) {
        if (chip != null) dataset.setInlinePresentation(chip)
    }

    private companion object {
        const val ATTRIBUTION_REQUEST = 0x1A71
    }
}

/**
 * The chips for [request] (an [InlineSuggestionsRequest], typed loosely so callers that run on API 26 need no version
 * check), or null when the keyboard asked for no inline suggestions or below API 30.
 */
internal fun inlineChipsFor(context: Context, request: Any?): InlineChips? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && request is InlineSuggestionsRequest) InlineChips(context, request) else null
