package com.qalsmartkeyboard.ime.toolbar

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.qalsmartkeyboard.ime.R

/**
 * The Tools hub (ADR 0035, U1.3, Figma "6 · Tools hub"): a [TileGridView] of the field's [Tool]s in four named groups, WRITE,
 * INSERT, UTILITIES and KEYBOARD & PRIVACY ([ToolGroup]), five tiles to a row. A group header is a small-caps heading (TalkBack
 * heading); a group a field offers nothing in has no header. Write (the AI entry) is the one gradient tile, as the bar's Write
 * pill. A tile on the smart bar carries a violet pin ([pinned], from the bar's own shortcut list) and a tool the plan does not
 * include carries a gold crown before the tap; a tool that is locked for another reason (sign-in, update) keeps the lock.
 * The panel takes the key area's height and scrolls, so the text field stays visible. No ABC button: the back arrow in the
 * bar and the system Back return to the keys.
 */
class ToolsPanelView(context: Context) : TileGridView<Tool>(context) {
    /** The sections to show (refreshed on every open). */
    var sections: () -> List<Pair<ToolGroup, List<ToolEntry>>> = { emptyList() }

    /** The tools the smart bar pins for a bar [widthDp] wide (read on every [render]). */
    var pinned: (widthDp: Float) -> Set<Tool> = { emptySet() }

    /** A tile was tapped. */
    var onTool: (Tool) -> Unit = {}

    /** The tools shown by the last [render], in order (tests and accessibility checks). */
    var shown: List<ToolEntry> = emptyList()
        private set

    /** The groups shown by the last [render], in order (tests). */
    var shownGroups: List<ToolGroup> = emptyList()
        private set

    private var lastRowGroup: ToolGroup? = null

    override val columns: Int get() = HUB_COLUMNS
    override val tileSizeDp: Float get() = HUB_TILE_DP
    override val tileMinHeightDp: Float get() = HUB_ROW_DP

    init {
        gridTiles = {
            val secs = sections()
            shown = secs.flatMap { it.second }
            shownGroups = secs.map { it.first }
            val wDp = (if (width > 0) width else resources.displayMetrics.widthPixels) / d
            val onBar = pinned(wDp)
            shown.map {
                val ai = it.tool == Tool.AI
                GridTile(
                    key = it.tool,
                    icon = if (ai) ToolIcon.SPARKLES else it.tool.icon,
                    label = if (ai) context.getString(R.string.top_bar_write) else toolLabel(context, it.tool),
                    locked = it.locked,
                    description = if (ai) context.getString(R.string.top_bar_write_with_ai) else toolLabel(context, it.tool),
                    pro = it.pro,
                    pinned = it.tool in onBar,
                    gradient = ai || it.tool == Tool.TRANSLATE, // Translate stands out like Write (owner, 2026-12-25)
                )
            }
        }
        onGridTile = { onTool(it) }
        render()
    }

    /** A row never mixes groups: each group starts a new row. */
    override fun rowsOf(tiles: List<GridTile<Tool>>): List<List<GridTile<Tool>>> =
        tiles.groupBy { it.key.group }.values.flatMap { it.chunked(columns) }

    /** The group header above the first row of each group (a TalkBack heading). */
    override fun sectionBefore(rowIndex: Int, tiles: List<GridTile<Tool>>): View? {
        val group = tiles.firstOrNull()?.key?.group ?: return null
        val previous = if (rowIndex == 0) null else lastRowGroup
        lastRowGroup = group
        if (previous == group) return null
        return TextView(context).apply {
            text = groupLabel(context, group)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(theme.hintText)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            isAllCaps = true
            letterSpacing = 0.04f
            setPadding(dp(8f), if (rowIndex == 0) dp(4f) else dp(10f), dp(8f), dp(2f))
            ViewCompat.setAccessibilityHeading(this, true)
        }
    }

    override fun render() {
        lastRowGroup = null
        super.render()
    }

    /** The tile view of [tool] in the current grid, or null. */
    fun tileFor(tool: Tool): View? = tileView(tool)

    companion object {
        /** Figma "6 · Tools hub": five tiles to a row, rows about 74 dp tall at 394 dp, icon squares of 44 dp. */
        const val HUB_COLUMNS = 5
        const val HUB_TILE_DP = 44f
        const val HUB_ROW_DP = 74f
    }
}
