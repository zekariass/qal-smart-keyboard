package com.qalsmartkeyboard.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity

/** Above this font scale (130%) essential text is never cut: it wraps and its row grows (U5.7, Figma 36:948 "Text size"). */
const val LARGE_FONT_SCALE = 1.3f

/**
 * The line limit for a text that must stay whole at large font sizes: [normal] lines at the usual sizes (so phone layouts keep
 * their look), no limit once the user has enlarged the font past [LARGE_FONT_SCALE]. Use it for names, addresses and
 * descriptions, not for decorative text.
 */
@Composable
fun linesFor(normal: Int): Int = if (LocalDensity.current.fontScale > LARGE_FONT_SCALE) Int.MAX_VALUE else normal
