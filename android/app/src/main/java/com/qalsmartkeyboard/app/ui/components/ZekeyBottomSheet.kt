package com.qalsmartkeyboard.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

/**
 * The bottom sheet scaffold: a modal sheet (top corners 28) with a drag handle, a [title], a [content] slot and an
 * optional [actions] row (put [ZekeyButton]s there; they are laid out at the end). The title and content scroll when
 * the sheet is too short, for example at a large font scale; the actions stay pinned.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZekeyBottomSheet(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null,
    /** Something shown right after the title on the same line, for example a badge. */
    titleTrailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ZekeyTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = colors.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.borderDefault) },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = ZekeySpacing.s20),
                verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s8), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                    )
                    titleTrailing?.invoke()
                }
                content()
            }
            if (actions != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = ZekeySpacing.s20, vertical = ZekeySpacing.s16),
                    horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            } else {
                Spacer(Modifier.height(ZekeySpacing.s16))
            }
        }
    }
}
