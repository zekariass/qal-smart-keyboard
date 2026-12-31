package com.qalsmartkeyboard.app.ui

/**
 * Turns every decimal digit into its ASCII form (`٤٨٢` → `482`): Arabic-Indic `٠–٩`, the extended (Persian/Urdu) `۰–۹`
 * and any other Unicode decimal digit a keyboard may type. Fields that take codes and numbers keep only `0–9`, so without
 * this an Arabic keyboard's digits were dropped. Ethiopic numerals (`፩፪፫`) are not decimal digits (there is no zero and
 * `፲` is ten), so they are left as they are and the fields still drop them.
 */
fun String.toAsciiDigits(): String {
    if (all { it < '\u0080' }) return this
    return buildString(length) {
        for (c in this@toAsciiDigits) {
            append(if (c >= '\u0080' && Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER.toInt()) '0' + Character.digit(c, 10) else c)
        }
    }
}
