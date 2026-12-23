package com.qalsmartkeyboard.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp

/**
 * The few glyphs the shared components draw themselves (chevron, back arrow, check, warning, crown), as vectors built
 * in code so no drawable and no icon library is needed (ADR 0036). Screens pass their own icons to the components as
 * [Painter]s; these are only the built-in defaults.
 */
internal object ZekeyIcons {
    /** Points to the end of the line; mirrors in right-to-left layouts. */
    val Chevron: ImageVector by lazy { glyph("Chevron", "M8.59,16.59L13.17,12 8.59,7.41 10,6l6,6 -6,6z", autoMirror = true) }
    val Back: ImageVector by lazy { glyph("Back", "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z", autoMirror = true) }
    val Check: ImageVector by lazy { glyph("Check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z") }
    val Warning: ImageVector by lazy { glyph("Warning", "M1,21h22L12,2 1,21zM13,18h-2v-2h2v2zM13,14h-2v-4h2v4z") }
    val Crown: ImageVector by lazy { glyph("Crown", "M5,16L3,6l5.5,4L12,4l3.5,6L21,6l-2,10H5zM5,18h14v1.5c0,0.28 -0.22,0.5 -0.5,0.5h-13c-0.28,0 -0.5,-0.22 -0.5,-0.5V18z") }

    private fun glyph(name: String, pathData: String, autoMirror: Boolean = false): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
            autoMirror = autoMirror,
        ).addPath(pathData = addPathNodes(pathData), fill = SolidColor(Color.Black)).build()
}

@Composable
internal fun ImageVector.painter(): Painter = rememberVectorPainter(this)
