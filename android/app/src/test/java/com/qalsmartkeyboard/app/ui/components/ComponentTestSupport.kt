package com.qalsmartkeyboard.app.ui.components

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import com.qalsmartkeyboard.app.ui.theme.QalSmartKeyboardTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull

/** Longer than a 360 dp line at 200% font scale, so it must wrap. */
internal const val LONG_TEXT = "A fairly long label that has to wrap onto several lines when the font is doubled"

internal fun context(): Context = ApplicationProvider.getApplicationContext()

/** Shows [content] in the companion theme at the given font scale (the density itself stays at the test device's). */
internal fun ComposeContentTestRule.showThemed(dark: Boolean = false, fontScale: Float = 1f, content: @Composable () -> Unit) {
    setContent {
        val base = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
            QalSmartKeyboardTheme(darkTheme = dark, content = content)
        }
    }
    waitForIdle()
}

/** Like [showThemed] with a font scale that the test can change after the first composition. */
internal fun ComposeContentTestRule.showScalable(scale: State<Float>, dark: Boolean = false, content: @Composable () -> Unit) {
    setContent {
        val base = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(base.density, scale.value)) {
            QalSmartKeyboardTheme(darkTheme = dark, content = content)
        }
    }
    waitForIdle()
}

internal fun SemanticsNodeInteraction.heightDp(): Float = getUnclippedBoundsInRoot().height.value
internal fun SemanticsNodeInteraction.widthDp(): Float = getUnclippedBoundsInRoot().width.value
internal fun SemanticsNodeInteraction.touchHeightDp(density: Float): Float = fetchSemanticsNode().touchBoundsInRoot.height / density

/**
 * The text node is laid out in full: no line was dropped, its height was not squeezed below what the paragraph needs,
 * and it was not cut off. (TextLayoutResult.hasVisualOverflow is not used: it compares against the paragraph's
 * constraint width and is always true for wrap-content text.)
 */
internal fun SemanticsNodeInteraction.assertTextNotClipped(): SemanticsNodeInteraction {
    val results = mutableListOf<TextLayoutResult>()
    val node = fetchSemanticsNode()
    val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
    assertNotNull("not a text node", action)
    action!!.invoke(results)
    val layout = results.first()
    val text = layout.layoutInput.text
    assertFalse("a line of \"$text\" was dropped", layout.multiParagraph.didExceedMaxLines)
    assertTrue("\"$text\" is squeezed: ${layout.size.height} < ${layout.multiParagraph.height}", layout.size.height >= layout.multiParagraph.height.toInt())
    return this
}

/** What a dark or light theme resolved inside a test's content. */
internal class TokenProbe {
    var isDark = false
    var accent = Color.Unspecified
    var surface = Color.Unspecified
}

@Composable
internal fun ProbeTokens(into: TokenProbe) {
    val zekey = ZekeyTheme.colors
    val scheme = MaterialTheme.colorScheme
    SideEffect {
        into.isDark = zekey.isDark
        into.accent = zekey.accent
        into.surface = scheme.surface
    }
}

internal fun TokenProbe.assertDark() {
    assertTrue(isDark)
    assertEquals(Color(0xFF7F56F5), accent)
    assertEquals(Color(0xFF1A1A20), surface)
}

internal fun isHeading() = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
