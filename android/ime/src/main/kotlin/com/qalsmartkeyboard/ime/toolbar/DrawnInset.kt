package com.qalsmartkeyboard.ime.toolbar

import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable

/**
 * An inset drawable that reports no padding: the inset is only how the pill is drawn (a 36 dp chip inside a 48 dp row),
 * the touch target and the text's box stay the whole view.
 */
class DrawnInset(drawable: Drawable, l: Int, t: Int, r: Int, b: Int) : InsetDrawable(drawable, l, t, r, b) {
    override fun getPadding(padding: Rect): Boolean = false
}
