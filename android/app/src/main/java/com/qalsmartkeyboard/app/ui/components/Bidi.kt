package com.qalsmartkeyboard.app.ui.components

import android.text.BidiFormatter
import android.text.TextDirectionHeuristics

/**
 * [text] (a phone number, a masked account label) kept left to right inside a right-to-left sentence (ADR 0032, Arabic).
 * Unchanged in a left-to-right UI.
 */
internal fun ltr(text: String): String = BidiFormatter.getInstance().unicodeWrap(text, TextDirectionHeuristics.LTR)
