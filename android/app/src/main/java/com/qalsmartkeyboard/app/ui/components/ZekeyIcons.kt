package com.qalsmartkeyboard.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.ime.R as ImeR

/**
 * A glyph the shared components draw themselves: one of the Zekey icon set's vector drawables (`zk_ic_*` in `:ime`,
 * U0.5), or a vector built in code where the set has no match. [autoMirror] flips it in right-to-left layouts (the set's
 * drawables are not marked auto-mirrored).
 */
internal class ZekeyIcon private constructor(
    @DrawableRes private val drawable: Int?,
    private val vector: ImageVector?,
    private val autoMirror: Boolean,
) {
    @Composable
    fun painter(): Painter {
        val base = if (drawable != null) painterResource(drawable) else rememberVectorPainter(vector!!)
        return if (autoMirror) remember(base) { RtlMirroredPainter(base) } else base
    }

    companion object {
        fun drawable(@DrawableRes id: Int, autoMirror: Boolean = false) = ZekeyIcon(id, null, autoMirror)

        fun vector(vector: ImageVector) = ZekeyIcon(null, vector, autoMirror = false)
    }
}

/**
 * The few glyphs the shared components draw by default (chevron, back arrow, check, warning, crown). Screens pass their
 * own icons to the components as [Painter]s; these are only the built-in defaults. All but the warning come from the
 * Zekey icon set; the set has no warning triangle, so that one stays a vector built in code.
 */
internal object ZekeyIcons {
    /** Points to the end of the line; mirrors in right-to-left layouts. */
    val Chevron: ZekeyIcon = ZekeyIcon.drawable(ImeR.drawable.zk_ic_chevron_right, autoMirror = true)
    val Back: ZekeyIcon = ZekeyIcon.drawable(ImeR.drawable.zk_ic_arrow_left, autoMirror = true)
    /** "Opens this": an arrow to the end of the line. */
    val Forward: ZekeyIcon = ZekeyIcon.drawable(ImeR.drawable.zk_ic_arrow_right, autoMirror = true)
    val Check: ZekeyIcon = ZekeyIcon.drawable(ImeR.drawable.zk_ic_check)
    val Warning: ZekeyIcon by lazy { ZekeyIcon.vector(glyph("Warning", "M1,21h22L12,2 1,21zM13,18h-2v-2h2v2zM13,14h-2v-4h2v4z")) }
    val Crown: ZekeyIcon = ZekeyIcon.drawable(ImeR.drawable.zk_ic_crown)

    private fun glyph(name: String, pathData: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(pathData = addPathNodes(pathData), fill = SolidColor(Color.Black)).build()
}

/** Draws [inner] mirrored horizontally in right-to-left layouts; tint and alpha pass through. */
private class RtlMirroredPainter(private val inner: Painter) : Painter() {
    private var alpha = 1f
    private var colorFilter: ColorFilter? = null

    override val intrinsicSize: Size get() = inner.intrinsicSize

    override fun applyAlpha(alpha: Float): Boolean {
        this.alpha = alpha
        return true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        this.colorFilter = colorFilter
        return true
    }

    override fun DrawScope.onDraw() {
        if (layoutDirection == LayoutDirection.Rtl) {
            scale(scaleX = -1f, scaleY = 1f) { with(inner) { draw(size, alpha, colorFilter) } }
        } else {
            with(inner) { draw(size, alpha, colorFilter) }
        }
    }
}
