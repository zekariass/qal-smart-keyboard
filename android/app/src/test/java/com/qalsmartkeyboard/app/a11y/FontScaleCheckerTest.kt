package com.qalsmartkeyboard.app.a11y

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.ui.components.linesFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** U5.7: the cut-text check really sees a cut text, and `linesFor` lifts a line limit only at large font sizes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
class FontScaleCheckerTest {
    @get:Rule val compose = createComposeRule()

    private val long = "A fairly long label that has to wrap onto several lines when the font is doubled"

    @Test fun aLineLimitCutsTheTextAndTheCheckSaysSo() {
        var failed = false
        try {
            compose.sweepAt200("limit", listOf("one line" to 1)) { lines ->
                Column(Modifier.width(200.dp)) { Text(long, maxLines = lines, overflow = TextOverflow.Ellipsis) }
            }
        } catch (e: AssertionError) {
            failed = e.message.orEmpty().contains("one line")
        }
        assertTrue("a text cut to one line is reported", failed)
    }

    @Test fun linesForKeepsTheLimitAtNormalSizesAndLiftsItAtLargeOnes() {
        val seen = mutableListOf<Int>()
        compose.setContent {
            seen += linesFor(2)
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1f, 2f),
            ) { seen += linesFor(2) }
        }
        compose.waitForIdle()
        assertEquals(listOf(2, Int.MAX_VALUE), seen)
    }
}
