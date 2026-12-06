package com.qalsmartkeyboard.ime.ai

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.qalsmartkeyboard.ime.R
import com.qalsmartkeyboard.ime.toolbar.GridTile
import com.qalsmartkeyboard.ime.toolbar.TileGridView

/**
 * The AI tools grid (ADR 0041): opened by the "AI" entry (the bar's shortcut or the tools panel's tile), it takes exactly
 * the key area (ADR 0052; given by the service through [heightProvider]), the bar showing a back arrow and "AI tools". A
 * tile whose task holds a kept session carries a dot ([AiToolEntry.live]): tapping it resumes it.
 * One tile per AI feature that works today ([AiToolSet]); a tile the cached plan excludes carries the lock and still opens
 * so it can say why (ADR 0031). Signed out, offline or an update needed are one compact line with its action above the
 * tiles ([notice]); otherwise the remaining translation allowance, when the plan state knows it. Opening the grid reads only
 * the cached plan state; nothing here reads or sends text: a tile runs its flow through [onTool].
 */
class AiToolsPanelView(context: Context) : TileGridView<AiTool>(context) {
    /** The tiles to show (refreshed on every open and plan-state change). */
    var tiles: () -> List<AiToolEntry> = { emptyList() }

    /** The cached plan state (the notice line); null before the AI client is attached. */
    var availability: () -> AiAvailability? = { null }

    /** A tile was tapped. */
    var onTool: (AiTool) -> Unit = {}

    /** Open the companion app (sign in, update). */
    var onLink: (AiLink) -> Unit = {}

    /**
     * True while an automatic guest session is being created in the background. When true the
     * signed-out notice shows "Starting free AI session…" instead of the "Try now" action chip, so
     * the user does not tap an already-in-flight action. Set by [KeyboardImeService].
     */
    var autoGuestPending: () -> Boolean = { false }

    /** The tools shown by the last [render], in order (tests). */
    var shown: List<AiToolEntry> = emptyList()
        private set

    /** The notice line of the last [render] (tests), or null. */
    internal var noticeView: View? = null
        private set

    init {
        gridTiles = {
            tiles().also { shown = it }.map {
                GridTile(it.tool, it.tool.icon, AiMessages.tool(context, it.tool), it.locked, AiMessages.toolDescription(context, it.tool), AiSectionColors.tile(it.tool.section, theme), it.live)
            }
        }
        onGridTile = { onTool(it) }
    }

    /** The tile view of [tool] in the current grid, or null. */
    fun tileFor(tool: AiTool): View? = tileView(tool)

    override fun notice(): View? {
        val a = availability()
        val (text, link) = when (a?.block) {
            null -> null to null
            AiBlock.SIGNED_OUT -> if (autoGuestPending()) {
                context.getString(R.string.ai_status_guest_pending) to null
            } else {
                context.getString(R.string.ai_status_signed_out) to AiLink.SIGN_IN
            }
            AiBlock.UPDATE_REQUIRED -> context.getString(R.string.ai_status_update) to AiLink.UPDATE_APP
            AiBlock.OFFLINE -> context.getString(R.string.ai_grid_offline) to null
            AiBlock.NONE -> AiMessages.gridNotice(context, a) to upgradeLink(a)
        }
        if (text == null && link == null) return null.also { noticeView = null }
        val blocked = a?.block != AiBlock.NONE
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40f)
            setPadding(dp(8f), 0, dp(4f), dp(2f))
        }
        if (text != null) row.addView(
            TextView(context).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(if (blocked) theme.warn else theme.hintText)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                ViewCompat.setAccessibilityLiveRegion(this, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (link != null) row.addView(linkChip(link), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36f)).apply { marginStart = dp(8f) })
        noticeView = row
        return row
    }

    /**
     * Sections never share a row: a new row starts at every section boundary, so a coloured tile never sits under
     * another section's header (a partial row keeps its remaining slots empty — CHAT, the fifth understand tile,
     * gets a row of its own). A Write Email promoted to the front leads the fix block it precedes: it is packed
     * with it (in its own section's colour) rather than alone in the first row.
     */
    override fun rowsOf(tiles: List<GridTile<AiTool>>): List<List<GridTile<AiTool>>> {
        val firstFix = tiles.indexOfFirst { it.key.section == AiSection.FIX_TEXT }.coerceAtLeast(0)
        fun layoutSection(index: Int, tile: GridTile<AiTool>) = if (index < firstFix) AiSection.FIX_TEXT else tile.key.section
        val rows = mutableListOf<MutableList<GridTile<AiTool>>>()
        var row = mutableListOf<GridTile<AiTool>>()
        var rowSection: AiSection? = null
        tiles.forEachIndexed { index, tile ->
            val section = layoutSection(index, tile)
            if (row.isNotEmpty() && (row.size == COLUMNS || section != rowSection)) {
                rows += row
                row = mutableListOf()
                rowSection = null
            }
            if (rowSection == null) rowSection = section
            row += tile
        }
        if (row.isNotEmpty()) rows += row
        return rows
    }

    /**
     * Section headers above the first row of each conceptual group, in the section's colour.
     * - "Fix text" before the first tile (TRANSLATE, or EMAIL when email fields put it first — it leads the row
     *   either way, the group behind it is the fixes)
     * - "Understand & reply" before REPLY's row (the reply/email/explain/chat cluster)
     * - "Change tone" before PROFESSIONAL's row (the tone cluster)
     */
    override fun sectionBefore(rowIndex: Int, tiles: List<GridTile<AiTool>>): View? {
        val (labelRes, section) = when (tiles.firstOrNull()?.key) {
            AiTool.TRANSLATE, AiTool.EMAIL -> R.string.ai_grid_section_fix_text to AiSection.FIX_TEXT
            AiTool.REPLY -> R.string.ai_grid_section_understand to AiSection.UNDERSTAND_REPLY
            AiTool.PROFESSIONAL -> R.string.ai_grid_section_change_tone to AiSection.CHANGE_TONE
            else -> return null
        }
        return TextView(context).apply {
            text = context.getString(labelRes)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(AiSectionColors.header(section, theme))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            isAllCaps = true
            letterSpacing = 0.08f
            setPadding(dp(8f), if (rowIndex == 0) dp(4f) else dp(10f), dp(8f), dp(2f))
            ViewCompat.setAccessibilityHeading(this, true)
        }
    }

    /** The notice's action ("Sign in", "Update"): the accent fill, one line, never shortened. */
    private fun linkChip(link: AiLink) = TextView(context).apply {
        text = AiMessages.link(context, link)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(theme.onAccent)
        gravity = Gravity.CENTER
        maxLines = 1
        setPadding(dp(16f), 0, dp(16f), 0)
        minWidth = dp(48f)
        background = GradientDrawable().apply {
            cornerRadius = 18f * d
            setColor(theme.accent)
        }
        isClickable = true
        isFocusable = true
        contentDescription = text
        setOnClickListener { onLink(link) }
        asButton(this)
    }

    /**
     * The plans chip on the allowance line: only when the plan state is known to be below premium (free/guest
     * `planRank` ≤ 0 — premium ranks above 0). Unknown never upsells, matching the monetisation banner.
     */
    private fun upgradeLink(a: AiAvailability): AiLink? =
        a.planRank?.let { if (it <= 0) AiLink.UPGRADE else null }
}
