package com.qalsmartkeyboard.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.material3.MaterialTheme
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Drag-to-reorder for a short column of equally tall rows (the language lists of setup and Settings). The state keeps the
 * list's order stable while a row is dragged, shows the other rows moving aside, then reports the final position once
 * ([onCommit]: the dragged row's key and its new index). Rows share one height; [spacingPx] is the gap between them.
 *
 * TalkBack does not drag: put Move up / Move down custom actions on the row itself and hide the handle from the
 * accessibility tree ([ReorderHandle] does).
 */
@Stable
class ReorderState internal constructor(
    private val spacingPx: Float,
    private val onCommit: (key: String, target: Int) -> Unit,
) {
    /** The number of rows; set on every composition of the list (only read by drag handlers). */
    internal var itemCount = 0
    private var rowHeightPx by mutableIntStateOf(0)
    var draggingKey by mutableStateOf<String?>(null)
        private set
    var dragOffset by mutableFloatStateOf(0f)
        private set
    var settling by mutableStateOf(false)
        private set
    internal var settleToken by mutableIntStateOf(0)
        private set
    private var startIndex = 0
    private var targetIndex = 0
    private var pending: Pair<String, Int>? = null

    private val pitchPx: Float get() = rowHeightPx + spacingPx

    internal fun rowHeight(height: Int) {
        rowHeightPx = maxOf(rowHeightPx, height)
    }

    /** How far row [index] moves aside (in px) while another row is dragged. */
    fun shiftFor(index: Int): Float {
        if (draggingKey == null) return 0f
        return when {
            targetIndex > startIndex && index in (startIndex + 1)..targetIndex -> -pitchPx
            targetIndex < startIndex && index in targetIndex until startIndex -> pitchPx
            else -> 0f
        }
    }

    fun start(key: String, index: Int) {
        if (settling) return
        draggingKey = key
        startIndex = index
        targetIndex = index
        dragOffset = 0f
    }

    fun drag(key: String, amount: Float) {
        if (draggingKey != key || settling || pitchPx <= 0f) return
        val last = (itemCount - 1).coerceAtLeast(0)
        val maximumDown = (last - startIndex) * pitchPx
        val maximumUp = -startIndex * pitchPx
        val resistance = pitchPx * 0.25f
        dragOffset = (dragOffset + amount).coerceIn(maximumUp - resistance, maximumDown + resistance)
        targetIndex = (startIndex + (dragOffset / pitchPx).roundToInt()).coerceIn(0, last)
    }

    fun finish(key: String) {
        if (draggingKey != key || settling) return
        pending = if (targetIndex != startIndex) key to targetIndex else null
        dragOffset = (targetIndex - startIndex) * pitchPx
        settling = true
        settleToken += 1
    }

    internal suspend fun settle() {
        delay(SETTLE_MS.toLong())
        pending?.let { (key, target) -> onCommit(key, target) }
        draggingKey = null
        settling = false
        dragOffset = 0f
        pending = null
    }

    private companion object {
        const val SETTLE_MS = 180
    }
}

@Composable
fun rememberReorderState(spacing: Dp, itemCount: Int, onCommit: (key: String, target: Int) -> Unit): ReorderState {
    val spacingPx = with(LocalDensity.current) { spacing.toPx() }
    val commit = rememberUpdatedState(onCommit)
    val state = remember(spacingPx) { ReorderState(spacingPx) { key, target -> commit.value(key, target) } }
    state.itemCount = itemCount
    LaunchedEffect(state.settleToken) {
        if (state.settleToken != 0) state.settle()
    }
    return state
}

/** The modifier of one reorderable row: measures it, lifts it while dragged and moves it aside for another drag. */
@Composable
fun reorderRowModifier(state: ReorderState, key: String, index: Int): Modifier {
    val dragging = state.draggingKey == key
    val dragActive = state.draggingKey != null
    val shift by animateFloatAsState(
        targetValue = state.shiftFor(index),
        animationSpec = if (dragActive) tween(durationMillis = 160) else snap(),
        label = "reorder_shift",
    )
    val offset by animateFloatAsState(
        targetValue = if (dragging) state.dragOffset else 0f,
        animationSpec = if (dragging && state.settling) tween(durationMillis = 160) else snap(),
        label = "reorder_drag",
    )
    return Modifier
        .zIndex(if (dragging) 1f else 0f)
        .onSizeChanged { state.rowHeight(it.height) }
        .graphicsLayer {
            translationY = offset + shift
            scaleX = if (dragging) 1.02f else 1f
            scaleY = if (dragging) 1.02f else 1f
        }
}

/**
 * The three-line drag handle (48 dp square) of a reorderable row. It is hidden from TalkBack, which uses the row's own
 * Move up / Move down actions; a plain tap on it is swallowed so it does not open the row.
 */
@Composable
fun ReorderHandle(
    state: ReorderState,
    key: String,
    index: Int,
    modifier: Modifier = Modifier,
) {
    val colors = ZekeyTheme.colors
    val dragging = state.draggingKey == key
    Column(
        modifier
            .size(48.dp)
            .clearAndSetSemantics { }
            .pointerInput(key) { detectTapGestures(onTap = {}) }
            .pointerInput(key, index) {
                detectVerticalDragGestures(
                    onDragStart = { state.start(key, index) },
                    onDragEnd = { state.finish(key) },
                    onDragCancel = { state.finish(key) },
                    onVerticalDrag = { change, amount ->
                        change.consume()
                        state.drag(key, amount)
                    },
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        repeat(3) { line ->
            Box(
                Modifier
                    .size(width = 18.dp, height = 2.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(if (dragging) colors.accent else colors.iconMuted),
            )
            if (line < 2) Box(Modifier.size(4.dp))
        }
    }
}
