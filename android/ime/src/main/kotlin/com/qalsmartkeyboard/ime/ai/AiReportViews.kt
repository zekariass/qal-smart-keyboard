package com.qalsmartkeyboard.ime.ai

import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.toolbar.ToolIcon

/** The view tag of every "Report" button (tests). */
internal const val REPORT_TAG = "ai:report"

/**
 * The quiet "Report" action of a result: a flag and "Report" in the hint colour, no fill, so it does not compete with
 * Replace and Insert; "Reported" with a check once the server has it. [iconOnly]: the flag alone, where there is no room.
 */
internal fun AiUi.reportButton(reported: Boolean, iconOnly: Boolean = false, click: () -> Unit): TextView = TextView(context).apply {
    val glyph = if (reported) ToolIcon.CHECK else ToolIcon.FLAG
    val label = context.getString(if (reported) R.string.ai_report_done else R.string.ai_report)
    if (!iconOnly) text = label
    textSize = 13f
    setTextColor(theme.hintText)
    gravity = Gravity.CENTER
    maxLines = 1
    minHeight = dp(40f)
    minimumHeight = dp(40f)
    minWidth = dp(40f)
    minimumWidth = dp(40f)
    setPadding(dp(if (iconOnly) 12f else 8f), 0, dp(if (iconOnly) 12f else 8f), 0)
    compoundDrawablePadding = dp(if (iconOnly) 0f else 6f)
    setCompoundDrawables(icon(glyph, theme.hintText, 16f), null, null, null)
    contentDescription = if (reported) label else context.getString(R.string.ai_report_title)
    tag = REPORT_TAG
    isEnabled = !reported
    isClickable = !reported
    isFocusable = true
    if (!reported) setOnClickListener { click() }
    asButton(this, null)
    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
}

/**
 * The report sheet, shown inside a panel (a keyboard cannot open a dialog of its own over the app): the three reasons,
 * what is sent, and the answer. Goes on a card (its text uses the key colours). [compact]: without the line on what is
 * sent, for the short translate card in a wide window.
 */
internal fun AiUi.reportSheet(
    sheet: AiReportSheet,
    onReason: (AiReportReason) -> Unit,
    onDismiss: () -> Unit,
    compact: Boolean = false,
): LinearLayout = column().apply {
    val head = row()
    head.addView(
        onCard(context.getString(R.string.ai_report_title), 15f, bold = true).apply { ViewCompat.setAccessibilityHeading(this, true) },
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
    )
    val sent = sheet.stage == AiReportStage.SENT
    head.addView(chip(context.getString(if (sent) R.string.ai_close else R.string.ai_cancel)) { onDismiss() })
    addView(head)
    val status = when (sheet.stage) {
        AiReportStage.CHOOSING -> null
        AiReportStage.SENDING -> R.string.ai_report_sending
        AiReportStage.SENT -> R.string.ai_report_sent
        AiReportStage.FAILED -> R.string.ai_report_failed
    }
    if (status != null) {
        addView(
            onCard(context.getString(status), 14f, bold = sheet.stage == AiReportStage.FAILED)
                .apply { ViewCompat.setAccessibilityLiveRegion(this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE) },
        )
    }
    if (sent) return@apply
    val reasons = WrapRow(context)
    val enabled = sheet.stage != AiReportStage.SENDING
    listOf(
        AiReportReason.OFFENSIVE to R.string.ai_report_offensive,
        AiReportReason.WRONG to R.string.ai_report_wrong,
        AiReportReason.OTHER to R.string.ai_report_other,
    ).forEach { (reason, text) -> reasons.addView(chip(context.getString(text), enabled = enabled) { onReason(reason) }) }
    addView(reasons)
    if (!compact) addView(onCard(context.getString(R.string.ai_report_privacy), 12f, secondary = true))
}
