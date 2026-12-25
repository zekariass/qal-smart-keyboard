package com.qalsmartkeyboard.app.themes

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qalsmartkeyboard.app.R
import com.qalsmartkeyboard.app.ui.components.ZekeyAppBar
import com.qalsmartkeyboard.app.ui.components.ZekeyButton
import com.qalsmartkeyboard.app.ui.components.ZekeyButtonVariant
import com.qalsmartkeyboard.app.ui.theme.ZekeySpacing
import com.qalsmartkeyboard.app.ui.theme.ZekeyTheme

internal const val CROP_USE_TAG = "photo_crop_use"
internal const val CROP_CANCEL_TAG = "photo_crop_cancel"
internal const val CROP_ZOOM_TAG = "photo_crop_zoom"
internal const val CROP_DIM_TAG = "photo_crop_dim"

/**
 * The crop-and-dim step after the system photo picker (Figma `31:1318`, "so keys stay readable"): the picked [photo] in a frame
 * with the keyboard preview's shape, moved by dragging and zoomed by pinching or by the slider, darkened by the Dim slider.
 * Nothing is stored here: [onConfirm] gets the crop and the dim and the editor renders the picture from them.
 */
@Composable
internal fun PhotoCropDialog(
    photo: Bitmap,
    onCancel: () -> Unit,
    onConfirm: (PhotoCrop, Float) -> Unit,
) {
    var crop by remember { mutableStateOf(PhotoCrop()) }
    var dim by remember { mutableStateOf(ThemePhotos.DEFAULT_DIM) }
    val image = remember(photo) { photo.asImageBitmap() }
    val colors = ZekeyTheme.colors
    val frameDescription = stringResource(R.string.custom_crop_frame_description)

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
            ZekeyAppBar(title = stringResource(R.string.custom_crop_title), onBack = onCancel)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = ZekeySpacing.s16),
                verticalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
            ) {
                Canvas(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(ThemePhotos.ASPECT)
                        .clip(RoundedCornerShape(16.dp))
                        .semantics { contentDescription = frameDescription }
                        .pointerInput(photo) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                crop = ThemePhotos.adjust(photo.width, photo.height, crop, pan.x / size.width, pan.y / size.height, zoom)
                            }
                        },
                ) {
                    val r = ThemePhotos.cropRect(photo.width, photo.height, crop)
                    drawImage(
                        image,
                        srcOffset = IntOffset(r.left, r.top),
                        srcSize = IntSize(r.width(), r.height()),
                        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    )
                    drawRect(Color.Black.copy(alpha = dim))
                }
                Text(stringResource(R.string.custom_crop_hint), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                SliderRow(stringResource(R.string.custom_crop_zoom), crop.zoom, 1f..ThemePhotos.MAX_ZOOM, CROP_ZOOM_TAG) { z ->
                    crop = ThemePhotos.adjust(photo.width, photo.height, crop, 0f, 0f, z / crop.zoom)
                }
                SliderRow(stringResource(R.string.custom_crop_dim), dim, 0f..ThemePhotos.MAX_DIM, CROP_DIM_TAG) { dim = it }
            }
            Row(
                Modifier.fillMaxWidth().padding(ZekeySpacing.s16),
                horizontalArrangement = Arrangement.spacedBy(ZekeySpacing.s12),
            ) {
                ZekeyButton(
                    stringResource(R.string.custom_picker_cancel), onCancel,
                    Modifier.weight(1f).testTag(CROP_CANCEL_TAG), variant = ZekeyButtonVariant.Secondary,
                )
                ZekeyButton(stringResource(R.string.custom_crop_use), { onConfirm(crop, dim) }, Modifier.weight(1f).testTag(CROP_USE_TAG))
            }
        }
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, tag: String, onChange: (Float) -> Unit) {
    val colors = ZekeyTheme.colors
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.testTag(tag).semantics { contentDescription = label },
        )
    }
}
