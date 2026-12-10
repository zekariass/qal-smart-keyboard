package com.qalsmartkeyboard.app.themes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.R
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure-Kotlin HSV conversions (unit-testable off-device): h in [0,360), s and v in [0,1]; the color is opaque. */
internal fun hsvToArgb(h: Float, s: Float, v: Float): Int {
    val hh = ((h % 360f) + 360f) % 360f
    val c = v * s
    val x = c * (1f - abs((hh / 60f) % 2f - 1f))
    val m = v - c
    val (r, g, b) = when {
        hh < 60f -> Triple(c, x, 0f)
        hh < 120f -> Triple(x, c, 0f)
        hh < 180f -> Triple(0f, c, x)
        hh < 240f -> Triple(0f, x, c)
        hh < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    fun ch(f: Float) = ((f + m) * 255f).roundToInt().coerceIn(0, 255)
    return 0xFF000000.toInt() or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
}

/** hue, saturation, value of an opaque color. */
internal fun argbToHsv(argb: Int): FloatArray {
    val r = ((argb shr 16) and 0xFF) / 255f
    val g = ((argb shr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val d = max - min
    val h = when {
        d == 0f -> 0f
        max == r -> 60f * (((g - b) / d) % 6f)
        max == g -> 60f * ((b - r) / d + 2f)
        else -> 60f * ((r - g) / d + 4f)
    }
    return floatArrayOf(((h % 360f) + 360f) % 360f, if (max == 0f) 0f else d / max, max)
}

/** Quick-pick swatches across the hue wheel, plus the achromatic column ends. */
private val PRESETS = listOf(
    0xFFFFFFFF, 0xFF9E9E9E, 0xFF424242, 0xFF000000,
    0xFFF44336, 0xFFFF9800, 0xFFFFC107, 0xFF8BC34A,
    0xFF009688, 0xFF03A9F4, 0xFF3F51B5, 0xFF9C27B0,
    0xFFE91E63, 0xFF795548, 0xFF1A237E, 0xFF004D40,
).map { it.toInt() }

/**
 * A color picker dialog: a saturation/value panel over a hue bar, a row of quick swatches, and the hex of the
 * current choice. Touches anywhere in the panels count (no drag slop), so small corrections are easy.
 */
@Composable
fun ColorPickerDialog(
    initialColor: Int,
    title: String,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val initial = remember { argbToHsv(initialColor) }
    var hue by remember { mutableStateOf(initial[0]) }
    var sat by remember { mutableStateOf(initial[1]) }
    var value by remember { mutableStateOf(initial[2]) }
    val color = hsvToArgb(hue, sat, value)

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onConfirm(color) }) { Text(stringResource(R.string.custom_picker_done)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.custom_picker_cancel)) }
        },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                SatValPanel(hue, sat, value, Modifier.fillMaxWidth().height(150.dp)) { s, v -> sat = s; value = v }
                HueBar(hue, Modifier.fillMaxWidth().height(22.dp)) { hue = it }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(Color(color))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    )
                    Text(
                        "#%08X".format(color),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Swatches(color) { picked ->
                    val hsv = argbToHsv(picked)
                    hue = hsv[0]; sat = hsv[1]; value = hsv[2]
                }
            }
        },
    )
}

/** The square: saturation left to right, value bottom to top, over the pure hue. */
@Composable
private fun SatValPanel(hue: Float, sat: Float, value: Float, modifier: Modifier, onChange: (Float, Float) -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val pureHue = Color(hsvToArgb(hue, 1f, 1f))
    Canvas(
        modifier.clip(shape)
            .background(Brush.horizontalGradient(listOf(Color.White, pureHue)))
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fun update(pos: Offset) {
                        onChange((pos.x / size.width).coerceIn(0f, 1f), 1f - (pos.y / size.height).coerceIn(0f, 1f))
                    }
                    update(down.position)
                    down.consume()
                    var dragging = true
                    while (dragging) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.pressed) {
                            update(change.position)
                            change.consume()
                        } else {
                            dragging = false
                        }
                    }
                }
            },
    ) {
        val cx = sat * size.width
        val cy = (1f - value) * size.height
        val r = 9.dp.toPx()
        drawCircle(Color.White, radius = r, center = Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(2.5f.dp.toPx()))
        drawCircle(Color.Black.copy(alpha = 0.35f), radius = r - 2.5f.dp.toPx(), center = Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(1f.dp.toPx()))
    }
}

/** The hue bar: the full wheel, with a thumb at the current hue. */
@Composable
private fun HueBar(hue: Float, modifier: Modifier, onChange: (Float) -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val rainbow = Brush.horizontalGradient(
        (0..6).map { Color(hsvToArgb(it * 60f, 1f, 1f)) },
    )
    Canvas(
        modifier.clip(shape)
            .background(rainbow)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    fun update(pos: Offset) {
                        onChange((pos.x / size.width).coerceIn(0f, 1f) * 360f)
                    }
                    update(down.position)
                    down.consume()
                    var dragging = true
                    while (dragging) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.pressed) {
                            update(change.position)
                            change.consume()
                        } else {
                            dragging = false
                        }
                    }
                }
            },
    ) {
        val cx = (hue / 360f).coerceIn(0f, 1f) * size.width
        val r = size.height / 2f - 1.dp.toPx()
        drawCircle(Color.White, radius = r, center = Offset(cx, size.height / 2f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.5f.dp.toPx()))
    }
}

@Composable
private fun Swatches(current: Int, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PRESETS.chunked(8).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                row.forEach { preset ->
                    val selected = preset == current
                    Box(
                        Modifier.size(26.dp).clip(CircleShape).background(Color(preset))
                            .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .clickable { onPick(preset) }
                            .semantics { contentDescription = "#%08X".format(preset) },
                    )
                }
            }
        }
    }
}
