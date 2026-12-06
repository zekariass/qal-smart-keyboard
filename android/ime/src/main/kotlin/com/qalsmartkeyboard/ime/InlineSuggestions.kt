package com.qalsmartkeyboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Size
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.qalsmartkeyboard.ime.theme.KeyboardTheme

/**
 * Inline autofill suggestions in the bar (ADR 0051, R2 P5 and D9), free of Views (JVM-tested). Any autofill service the
 * person chose (Zekey, Google, another password manager) may answer the keyboard's request with chips; the keyboard
 * never receives what they fill: each chip is drawn by the system for that service and a tap fills through the autofill
 * framework, so nothing typed or filled passes through the keys, the composer or the learner.
 *
 * - Each response replaces the last one ([onResponse]); an empty one, a new field and the keyboard hiding clear the row
 *   ([clear]). Chips are inflated asynchronously: an inflation that finishes after a newer response or a clear belongs to
 *   an old [generation] and is dropped ([accepts]), so no stale chip and no reference to it survive.
 * - The row shows in **every kind of field**, password, e-mail and number fields included, where the keyboard's own word
 *   candidates are never shown: it does not depend on the candidate strip's rules. It takes the bar's middle while it has
 *   chips, gives way to the word candidates while a word is being composed, and is hidden while a tool panel holds the bar
 *   (its title is shown there) or the bar itself is replaced by a typing strip.
 */
class InlineRowState {
    /** Increases with every response and clear; an inflation carries the generation it was started for. */
    var generation: Int = 0
        private set

    /** Chips of the current generation that inflated (a service may send chips the system cannot draw). */
    var shown: Int = 0
        private set

    /** A new response with [size] suggestions: the row is emptied and the returned generation tags their inflations. */
    fun onResponse(size: Int): Int {
        generation++
        shown = 0
        return generation
    }

    /** One chip of generation [gen] inflated. False when it is stale (drop the view). */
    fun onInflated(gen: Int): Boolean {
        if (!accepts(gen)) return false
        shown++
        return true
    }

    fun accepts(gen: Int): Boolean = gen == generation

    fun clear() {
        generation++
        shown = 0
    }

    /** Whether the row takes the bar's middle now. */
    fun visible(panelOpen: Boolean, composing: Boolean, barShown: Boolean): Boolean =
        shown > 0 && barShown && !panelOpen && !composing
}

/**
 * The keyboard's [InlineSuggestionsRequest] (API 30+): one presentation spec whose chips fit the bar's height and the
 * keyboard theme's colours, at most [MAX_SUGGESTIONS] chips. The style follows `androidx.autofill`'s v1 inline UI so any
 * service can render it.
 */
@RequiresApi(Build.VERSION_CODES.R)
object InlineSuggestionsSupport {
    const val MAX_SUGGESTIONS = 6

    /** Chip height (dp): inside the bar in its compact landscape height too. */
    const val CHIP_DP = 32f
    const val MIN_WIDTH_DP = 48f
    const val MAX_WIDTH_DP = 240f

    fun request(context: Context, theme: KeyboardTheme): InlineSuggestionsRequest {
        val spec = spec(context, theme)
        return InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(MAX_SUGGESTIONS).build()
    }

    // setBackground, setPadding and setLayoutMargin are the documented public builder methods of ViewStyle and
    // ImageViewStyle; lint flags them because they are declared on a base class restricted to androidx.autofill.
    @SuppressLint("RestrictedApi")
    fun spec(context: Context, theme: KeyboardTheme): InlinePresentationSpec {
        val d = context.resources.displayMetrics.density
        fun px(dp: Float) = (dp * d).toInt()
        val h = px(CHIP_DP)
        val chip = Icon.createWithResource(context, R.drawable.inline_chip_background).setTint(theme.key)
        val chipStyle = ViewStyle.Builder()
            .setBackground(chip)
            .setPadding(px(10f), 0, px(10f), 0)
            .setLayoutMargin(px(3f), 0, px(3f), 0)
            .build()
        val style = InlineSuggestionUi.newStyleBuilder()
            .setChipStyle(chipStyle)
            .setSingleIconChipStyle(chipStyle)
            .setStartIconStyle(ImageViewStyle.Builder().setLayoutMargin(0, 0, px(6f), 0).setMaxWidth(px(20f)).setMaxHeight(px(20f)).build())
            .setSingleIconChipIconStyle(ImageViewStyle.Builder().setMaxWidth(px(20f)).setMaxHeight(px(20f)).build())
            .setTitleStyle(TextViewStyle.Builder().setTextColor(theme.keyText).setTextSize(14f).build())
            .setSubtitleStyle(TextViewStyle.Builder().setTextColor(theme.hintText).setTextSize(12f).setLayoutMargin(px(6f), 0, 0, 0).build())
            .build()
        val styles = UiVersions.newStylesBuilder().addStyle(style).build()
        return InlinePresentationSpec.Builder(Size(px(MIN_WIDTH_DP), h), Size(px(MAX_WIDTH_DP), h)).setStyle(styles).build()
    }
}
