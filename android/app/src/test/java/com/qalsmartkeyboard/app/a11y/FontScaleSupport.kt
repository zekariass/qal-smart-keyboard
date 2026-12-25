package com.qalsmartkeyboard.app.a11y

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertTrue

/** A paragraph may be a pixel or two shorter than its box (rounding of a fixed-size icon's letter) without being cut. */
private const val SQUEEZE_TOLERANCE_PX = 2

/** U5.7: the app follows Android's font size up to 200%; tests show screens through `showThemed(fontScale = FONT_SCALE_MAX)`. */
internal const val FONT_SCALE_MAX = 2.0f

/**
 * Every text drawn now that is cut: a line dropped by a line limit, a line ending in an ellipsis, or a paragraph squeezed below the
 * height it needs. Read from each text node's layout (unmerged tree, so a row's own texts count).
 * [allow] names texts that are cut on purpose (for example a long URL shown on one line beside its full text).
 */
internal fun ComposeTestRule.truncatedTexts(allow: (String) -> Boolean = { false }): List<String> {
    val problems = mutableListOf<String>()
    val nodes = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
    for (node in nodes) {
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: continue
        val results = mutableListOf<TextLayoutResult>()
        action.invoke(results)
        val layout = results.firstOrNull() ?: continue
        val text = layout.layoutInput.text.text
        if (text.isBlank() || allow(text)) continue
        val why = when {
            layout.multiParagraph.didExceedMaxLines -> "a line was dropped"
            (0 until layout.lineCount).any { layout.isLineEllipsized(it) } -> "ends in an ellipsis"
            layout.size.height < layout.multiParagraph.height.toInt() - SQUEEZE_TOLERANCE_PX -> "squeezed to ${layout.size.height}px of ${layout.multiParagraph.height.toInt()}px"
            else -> null
        }
        if (why != null) problems += "\"${text.take(60)}\": $why"
    }
    return problems
}

/** Fails with the list of cut texts. */
internal fun ComposeTestRule.assertNothingTruncated(where: String, allow: (String) -> Boolean = { false }) {
    waitForIdle()
    val problems = truncatedTexts(allow)
    assertTrue("$where at ${FONT_SCALE_MAX * 100}% font size: ${problems.joinToString("; ")}", problems.isEmpty())
}

/** Shows [content] at [scale] times the font size, inside whatever theme the content sets for itself. */
@androidx.compose.runtime.Composable
internal fun AtFontScale(scale: Float = FONT_SCALE_MAX, content: @androidx.compose.runtime.Composable () -> Unit) {
    val base = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(base.density, scale),
        content = content,
    )
}

/**
 * Shows each of [variants] in turn at 200% font size (one composition, the variant switched between checks, so a test may
 * look at many states) and fails once, naming every variant that has a cut text. [wrap] sets the theme the screen draws in.
 */
internal fun <T> ComposeContentTestRule.sweepAt200(
    what: String,
    variants: List<Pair<String, T>>,
    allow: (String) -> Boolean = { false },
    wrap: @Composable (@Composable () -> Unit) -> Unit = { c -> com.qalsmartkeyboard.app.ui.theme.QalSmartKeyboardTheme(darkTheme = false, content = c) },
    content: @Composable (T) -> Unit,
) {
    val current = mutableStateOf(0)
    setContent { AtFontScale { wrap { val i = current.value; key(i) { content(variants[i].second) } } } }
    val problems = mutableListOf<String>()
    for ((i, v) in variants.withIndex()) {
        runOnIdle { current.value = i }
        waitForIdle()
        val found = truncatedTexts(allow)
        if (found.isNotEmpty()) problems += "${v.first}: ${found.joinToString("; ")}"
    }
    assertTrue("$what at ${FONT_SCALE_MAX * 100}% font size:\n" + problems.joinToString("\n"), problems.isEmpty())
}
