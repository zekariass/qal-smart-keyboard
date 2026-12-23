package com.qalsmartkeyboard.app.onboarding

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.languageName
import com.qalsmartkeyboard.app.settings.languageLine
import com.qalsmartkeyboard.app.settings.layoutLabel
import com.qalsmartkeyboard.app.settings.nativeLanguageName
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme
import com.qalsmartkeyboard.data.InputMode
import com.qalsmartkeyboard.ime.LatinLayout
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import com.qalsmartkeyboard.ime.R as ImeR

fun onbLanguageRowTag(code: String) = "onb_lang_$code"
const val ONB_DEFAULT_BADGE_TAG = "onb_lang_default_badge"
fun onbLanguageHandleTag(code: String) = "onb_lang_handle_$code"

private val LanguageRowSpacing = ZekeySpacing.s12

/**
 * Step 2 of 3, "Your languages" (Figma O3): every language as a row; the checked ones get the accent outline and a drag
 * handle, and the first checked one carries the Default badge (the keyboard opens in it). Nothing is saved until
 * Continue (see [OnboardingModel.next]); the same choice lives in Settings > Languages.
 */
@Composable
internal fun LanguagesStep(draft: LanguageDraft, onEdit: ((LanguageDraft) -> LanguageDraft) -> Unit) {
    val colors = ZekeyTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s16), modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s8)) {
            Text(
                stringResource(R.string.onb_lang_title),
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            Text(stringResource(R.string.onb_lang_body), style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
        }

        val spacingPx = with(LocalDensity.current) { LanguageRowSpacing.toPx() }
        var rowHeightPx by remember { mutableIntStateOf(0) }
        val pitchPx = rowHeightPx + spacingPx
        var draggingCode by remember { mutableStateOf<String?>(null) }
        var dragStartIndex by remember { mutableIntStateOf(0) }
        var dragTargetIndex by remember { mutableIntStateOf(0) }
        var dragOffset by remember { mutableStateOf(0f) }
        var settling by remember { mutableStateOf(false) }
        var settleToken by remember { mutableIntStateOf(0) }
        var pendingMove by remember { mutableStateOf<Pair<String, Int>?>(null) }

        // Keep the underlying order stable while dragging, then commit the final position atomically.
        val pending = pendingMove
        LaunchedEffect(settleToken) {
            if (settleToken == 0) return@LaunchedEffect
            delay(180)
            pending?.let { (code, target) -> onEdit { d -> d.moveTo(code, target) } }
            draggingCode = null
            settling = false
            dragOffset = 0f
            pendingMove = null
        }

        fun shiftForIndex(index: Int): Float {
            if (draggingCode == null) return 0f
            val start = dragStartIndex
            val target = dragTargetIndex
            return when {
                target > start && index in (start + 1)..target -> -pitchPx
                target < start && index in target until start -> pitchPx
                else -> 0f
            }
        }

        fun startDrag(code: String, index: Int) {
            if (settling) return
            draggingCode = code
            dragStartIndex = index
            dragTargetIndex = index
            dragOffset = 0f
        }

        fun applyDrag(code: String, amount: Float) {
            if (draggingCode != code || settling || pitchPx <= 0f) return
            val maximumDown = (draft.order.lastIndex - dragStartIndex) * pitchPx
            val maximumUp = -dragStartIndex * pitchPx
            val resistance = pitchPx * 0.25f
            dragOffset = (dragOffset + amount).coerceIn(maximumUp - resistance, maximumDown + resistance)
            dragTargetIndex = (dragStartIndex + (dragOffset / pitchPx).roundToInt()).coerceIn(0, draft.order.lastIndex)
        }

        fun finishDrag(code: String) {
            if (draggingCode != code || settling) return
            val target = dragTargetIndex
            pendingMove = if (target != dragStartIndex) code to target else null
            dragOffset = (target - dragStartIndex) * pitchPx
            settling = true
            settleToken += 1
        }

        Column(verticalArrangement = Arrangement.spacedBy(LanguageRowSpacing)) {
            draft.order.forEachIndexed { index, code ->
                key(code) {
                    val selected = code in draft.enabled
                    LanguageRow(
                        code = code,
                        mode = draft.modes[code],
                        selected = selected,
                        // The last checked language stays checked: the keyboard needs one.
                        selectionEnabled = !(selected && draft.enabled.size <= 1),
                        primary = code == draft.primary,
                        canMoveUp = index > 0,
                        canMoveDown = index < draft.order.lastIndex,
                        dragOffset = if (draggingCode == code) dragOffset else 0f,
                        targetShift = shiftForIndex(index),
                        dragActive = draggingCode != null,
                        dragging = draggingCode == code,
                        settling = settling,
                        onHeightChanged = { height -> rowHeightPx = maxOf(rowHeightPx, height) },
                        onToggle = { onEdit { d -> d.toggle(code) } },
                        onMove = { delta -> onEdit { d -> d.move(code, delta) } },
                        onDragStart = { startDrag(code, index) },
                        onDrag = { amount -> applyDrag(code, amount) },
                        onDragEnd = { finishDrag(code) },
                    )
                }
            }
        }
        Text(stringResource(R.string.onb_lang_footer), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
    }
}

@Composable
private fun LanguageRow(
    code: String,
    mode: InputMode?,
    selected: Boolean,
    selectionEnabled: Boolean,
    primary: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    dragOffset: Float,
    targetShift: Float,
    dragActive: Boolean,
    dragging: Boolean,
    settling: Boolean,
    onHeightChanged: (Int) -> Unit,
    onToggle: () -> Unit,
    onMove: (Int) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val colors = ZekeyTheme.colors
    val native = nativeLanguageName(code)
    val uiName = languageName(code)
    val subtitle = languageLine(native, uiName, mode?.let { layoutLabel(code, it, LatinLayout.DEFAULT) })
    val upDescription = stringResource(R.string.onb_lang_up_description, uiName)
    val downDescription = stringResource(R.string.onb_lang_down_description, uiName)
    val animatedShift by animateFloatAsState(
        targetValue = targetShift,
        animationSpec = if (dragActive) tween(durationMillis = 160) else snap(),
        label = "language_shift",
    )
    val visualDragOffset by animateFloatAsState(
        targetValue = if (dragging) dragOffset else 0f,
        animationSpec = if (dragging && settling) tween(durationMillis = 160) else snap(),
        label = "language_drag",
    )
    val borderColor = when {
        dragging || selected -> colors.accent
        else -> colors.borderSubtle
    }

    Surface(
        modifier = Modifier.fillMaxWidth()
            .zIndex(if (dragging) 1f else 0f)
            .onSizeChanged { onHeightChanged(it.height) }
            .graphicsLayer {
                translationY = visualDragOffset + animatedShift
                scaleX = if (dragging) 1.02f else 1f
                scaleY = if (dragging) 1.02f else 1f
            },
        shape = MaterialTheme.shapes.large,
        color = if (selected) colors.accentSoft else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
    ) {
        Row(
            Modifier
                .heightIn(min = 64.dp)
                .testTag(onbLanguageRowTag(code))
                .selectable(selected = selected, enabled = selectionEnabled, role = Role.Checkbox, onClick = onToggle)
                .semantics {
                    if (selected) {
                        val up = if (canMoveUp) CustomAccessibilityAction(upDescription) { onMove(-1); true } else null
                        val down = if (canMoveDown) CustomAccessibilityAction(downDescription) { onMove(1); true } else null
                        customActions = listOfNotNull(up, down)
                    }
                }
                .padding(start = ZekeySpacing.s16, end = ZekeySpacing.s4),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
        ) {
            CheckCircle(selected, selectionEnabled)
            Column(Modifier.weight(1f).padding(vertical = ZekeySpacing.s12), verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s2)) {
                Text(native, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
            }
            if (primary) DefaultBadge()
            if (selected) {
                ReorderHandle(
                    languageName = native,
                    code = code,
                    onDragStart = onDragStart,
                    onDrag = onDrag,
                    onDragEnd = onDragEnd,
                )
            } else {
                Box(Modifier.width(ZekeySpacing.s12))
            }
        }
    }
}

/** The check mark of a chosen language, drawn so the row can be one selectable node. */
@Composable
private fun CheckCircle(selected: Boolean, enabled: Boolean) {
    val colors = ZekeyTheme.colors
    Box(
        Modifier.size(24.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.background(colors.accent) else Modifier.border(2.dp, colors.borderDefault, CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                painterResource(ImeR.drawable.zk_ic_check),
                contentDescription = null,
                tint = colors.textOnAccent.copy(alpha = if (enabled) 1f else 0.7f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** The "Default" pill on the first chosen language. */
@Composable
private fun DefaultBadge() {
    val colors = ZekeyTheme.colors
    Box(
        Modifier.testTag(ONB_DEFAULT_BADGE_TAG)
            .clip(CircleShape)
            .background(colors.accent)
            .padding(horizontal = ZekeySpacing.s8, vertical = ZekeySpacing.s2),
    ) {
        Text(stringResource(R.string.onb_lang_default_badge), style = MaterialTheme.typography.labelSmall, color = colors.textOnAccent)
    }
}

/**
 * Drag reorder for touch users on a chosen row; TalkBack move-up/move-down actions live on the focusable row, so the
 * handle itself is hidden from the accessibility tree.
 */
@Composable
private fun ReorderHandle(
    languageName: String,
    code: String,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val colors = ZekeyTheme.colors
    var dragging by remember { mutableStateOf(false) }
    val currentOnDragStart = rememberUpdatedState(onDragStart)
    val currentOnDrag = rememberUpdatedState(onDrag)
    val currentOnDragEnd = rememberUpdatedState(onDragEnd)
    Column(
        Modifier.size(48.dp)
            .testTag(onbLanguageHandleTag(code))
            .clearAndSetSemantics { }
            // Consume plain taps in the handle so they do not fall through to the row.
            .pointerInput(languageName) { detectTapGestures(onTap = {}) }
            .pointerInput(languageName) {
                detectVerticalDragGestures(
                    onDragStart = {
                        dragging = true
                        currentOnDragStart.value()
                    },
                    onDragEnd = {
                        dragging = false
                        currentOnDragEnd.value()
                    },
                    onDragCancel = {
                        dragging = false
                        currentOnDragEnd.value()
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        currentOnDrag.value(dragAmount)
                    },
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        repeat(3) { line ->
            Box(
                Modifier.size(width = 18.dp, height = 2.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(if (dragging) colors.accent else colors.iconMuted),
            )
            if (line < 2) Box(Modifier.size(4.dp))
        }
    }
}
