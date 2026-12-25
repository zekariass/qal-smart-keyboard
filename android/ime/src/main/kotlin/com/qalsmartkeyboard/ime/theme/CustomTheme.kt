package com.qalsmartkeyboard.ime.theme

import kotlin.math.pow
import kotlin.math.roundToInt

/** How the character keys are drawn on the custom theme (the editor's "Key style"). */
enum class CustomKeyStyle(val code: Int) {
    /** The key color as a fill, with the keyboard's usual one-step shadow. */
    FILLED(0),

    /** A ghost key: the key color is the outline, the fill is a faint tint of it over the background. */
    OUTLINE(1),

    /** The key color as a flat fill: no outline and no shadow. */
    NO_BORDER(2),
    ;

    companion object {
        fun fromCode(code: Int): CustomKeyStyle = entries.firstOrNull { it.code == code } ?: FILLED
    }
}

/**
 * The user's own choices for the custom theme: the background (a vertical gradient when [bgBottom] differs
 * from [bgTop], a solid fill otherwise, or a photo), the character-key fill, the accent and the [keyStyle].
 * Everything else a theme needs (text, hints, pressed and special fills, the strip and the popup) is derived
 * by [CustomTheme.build] so the result stays readable (WCAG 2.x) whatever is picked. Colors are opaque ARGB ints.
 *
 * With a photo ([photoId] not 0) the background is the processed picture the editor stored under that id
 * ([ThemeBackgrounds]: already cropped and dimmed, so the keyboard only draws it); [bgTop] and [bgBottom] then hold
 * the picture's average colors at the top and bottom, which the panels and the strip use as their own background.
 */
data class CustomThemeSpec(
    val bgTop: Int,
    val bgBottom: Int,
    val key: Int,
    val accent: Int,
    val keyStyle: CustomKeyStyle = CustomKeyStyle.FILLED,
    val photoId: Int = 0,
) {
    /**
     * `v1,` then the four colors as lowercase 8-digit hex (AARRGGBB), comma-separated: the original format, still
     * written when nothing newer is in use. With a key style or a photo: `v2,` the same four colors, the style
     * code (0-2) and the photo id as 8 hex digits (`00000000` for none).
     */
    fun encode(): String {
        val colors = listOf(bgTop, bgBottom, key, accent)
        if (keyStyle == CustomKeyStyle.FILLED && photoId == 0) return colors.joinToString(",", prefix = "v1,") { "%08x".format(it) }
        return colors.joinToString(",", prefix = "v2,") { "%08x".format(it) } + ",${keyStyle.code},%08x".format(photoId)
    }

    val isGradient: Boolean get() = bgTop != bgBottom

    val hasPhoto: Boolean get() = photoId != 0
}

/**
 * The custom theme: id [ID], the spec codec, and the derivation of a full [KeyboardTheme] from the four
 * colors the user picks. The spec string lives in the settings (`customTheme`, device-local); `:data`
 * validates its shape with [SPEC_PATTERN] without knowing what it means, the same way it treats theme ids.
 *
 * The derivation's contract (held by `CustomThemeTest` over thousands of random specs):
 * key labels, Enter text, strip and popup text at 4.5:1 or better; hints and the accent-as-label at 3:1
 * or better. Text colors come out black or white by whichever reads better, and derived fills that would
 * fall short are blended away from the text color until they pass. The one best-effort token is [KeyboardTheme.warn]
 * (and hint legibility straight on the background gradient): no single color can contrast with two arbitrary
 * gradient stops at once, so they follow the background's lightness like the bundled themes do.
 */
object CustomTheme {
    const val ID = "custom"

    /** What the editor starts from, and what the card shows before the first customization. */
    val DEFAULT_SPEC = CustomThemeSpec(
        bgTop = 0xFF1A2B4A.toInt(),
        bgBottom = 0xFF0F1A2E.toInt(),
        key = 0xFF2E4468.toInt(),
        accent = 0xFFFFB300.toInt(),
    )

    /** Both stored shapes: `v1` (four colors) and `v2` (four colors, key style 0-2, photo id). `:data` keeps its own copy. */
    val SPEC_PATTERN = Regex("v1(?:,[0-9a-f]{8}){4}|v2(?:,[0-9a-f]{8}){4},[0-2],[0-9a-f]{8}")

    /** The spec encoded by [CustomThemeSpec.encode], or null for anything else (lenient, like the settings decode). */
    fun parse(raw: String?): CustomThemeSpec? {
        if (raw == null || !SPEC_PATTERN.matches(raw)) return null
        val parts = raw.split(",")
        val v2 = parts[0] == "v2"
        return CustomThemeSpec(
            bgTop = parts[1].toLong(16).toInt(),
            bgBottom = parts[2].toLong(16).toInt(),
            key = parts[3].toLong(16).toInt(),
            accent = parts[4].toLong(16).toInt(),
            keyStyle = if (v2) CustomKeyStyle.fromCode(parts[5].toInt()) else CustomKeyStyle.FILLED,
            photoId = if (v2) parts[6].toLong(16).toInt() else 0,
        )
    }

    private fun channel(v: Int): Double {
        val c = v / 255.0
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    /** WCAG 2.x relative luminance. */
    internal fun luminance(argb: Int): Double =
        0.2126 * channel((argb shr 16) and 0xFF) + 0.7152 * channel((argb shr 8) and 0xFF) + 0.0722 * channel(argb and 0xFF)

    internal fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** [a] blended toward [b] by [t] (0 = a, 1 = b), per channel, opaque. */
    internal fun blend(a: Int, b: Int, t: Float): Int {
        fun mix(shift: Int): Int {
            val x = (a shr shift) and 0xFF
            val y = (b shr shift) and 0xFF
            return (x + (y - x) * t).roundToInt().coerceIn(0, 255)
        }
        return 0xFF000000.toInt() or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    /** How far the outline style's fill is blended from the key color toward the background (a faint tint of the key color). */
    private const val OUTLINE_FILL_TOWARD_BACKGROUND = 0.82f

    private val BLACK = 0xFF000000.toInt()
    private val WHITE = 0xFFFFFFFF.toInt()

    /** Black or white: for any single surface at least one of them reaches 4.5:1, so the better one always passes. */
    private fun bestText(surface: Int): Int = if (contrast(BLACK, surface) >= contrast(WHITE, surface)) BLACK else WHITE

    /**
     * A derived fill that must show [text]: blended away from it until [min] holds. Blending toward the
     * opposite extreme raises the contrast monotonically, so this converges (the extreme itself is 21:1).
     */
    private fun repairSurface(surface: Int, text: Int, min: Double = 4.5): Int {
        val away = if (text == BLACK) WHITE else BLACK
        var s = surface
        repeat(40) {
            if (contrast(text, s) >= min) return s
            s = blend(s, away, 0.10f)
        }
        return away
    }

    /** The full theme for [spec]; every fill and label the keyboard draws with, derived to stay readable. */
    fun build(spec: CustomThemeSpec): KeyboardTheme {
        val bgTop = opaque(spec.bgTop)
        val bgBottom = opaque(spec.bgBottom)
        val userKey = opaque(spec.key)
        val accent = opaque(spec.accent)
        val bgMid = blend(bgTop, bgBottom, 0.5f)

        // The key fill, outline and shadow by style. Text colors below come from the fill actually drawn, so the
        // 4.5:1 contract holds for every style; the outline is decoration and carries no text.
        val key = if (spec.keyStyle == CustomKeyStyle.OUTLINE) blend(userKey, bgMid, OUTLINE_FILL_TOWARD_BACKGROUND) else userKey
        val outline = when {
            spec.keyStyle != CustomKeyStyle.OUTLINE -> 0
            // The user's key color is the outline; when it would vanish into the background, a quiet contrasting line instead.
            contrast(userKey, bgMid) >= 1.6 -> userKey
            else -> blend(bestText(bgMid), bgMid, 0.4f)
        }
        val shadowed = spec.keyStyle == CustomKeyStyle.FILLED

        val keyText = bestText(key)
        // The platform's own direction (Classic Light/Dark): light keys darken when pressed, dark keys lighten.
        val lightKeys = luminance(key) >= 0.18
        val special = repairSurface(blend(key, BLACK, if (lightKeys) 0.12f else 0.18f), keyText)
        val pressed = repairSurface(blend(key, if (lightKeys) BLACK else WHITE, if (lightKeys) 0.25f else 0.22f), keyText)

        // Hints: as much of the key color mixed into the text as the 3:1 floor on every key fill allows.
        var hintText = keyText
        var ratio = 0.45f
        while (ratio >= 0f) {
            val candidate = blend(keyText, key, ratio)
            if (contrast(candidate, key) >= 3.0 && contrast(candidate, special) >= 3.0 && contrast(candidate, pressed) >= 3.0) {
                hintText = candidate
                break
            }
            ratio -= 0.05f
        }

        val onAccent = bestText(accent)
        // The accent as a label on the key fill (3:1): the accent itself when it reads, blended toward the
        // key's text color until it does (the text color passes 4.5:1, so this converges).
        var accentText = accent
        var blendSteps = 0
        while (contrast(accentText, key) < 3.0 && blendSteps < 40) {
            accentText = blend(accentText, keyText, 0.12f)
            blendSteps++
        }
        if (contrast(accentText, key) < 3.0) accentText = keyText

        val stripBg = bgTop
        val stripText = bestText(stripBg)
        val isLight = luminance(bgTop) >= 0.3

        return KeyboardTheme(
            id = ID,
            name = "Custom",
            tier = ThemeTier.FREE,
            isLight = isLight,
            bgTop = bgTop,
            bgBottom = bgBottom,
            key = key,
            special = special,
            pressed = pressed,
            accent = accent,
            onAccent = onAccent,
            accentText = accentText,
            keyText = keyText,
            specialText = keyText,
            hintText = hintText,
            border = outline,
            borderWidthDp = if (outline != 0) 1.5f else 0f,
            shadow = if (shadowed) 0x55000000 else 0,
            shadowDyDp = if (shadowed) 1f else 0f,
            cornerRadiusDp = 8f,
            stripBg = stripBg,
            stripText = stripText,
            stripDivider = blend(stripText, stripBg, 0.7f),
            warn = (if (isLight) 0xFF8A5100 else 0xFFFFB74D).toInt(),
            popupBg = key,
            popupText = keyText,
            popupBorder = pressed,
            backgroundImageId = spec.photoId,
        )
    }

    private fun opaque(argb: Int) = argb or 0xFF000000.toInt()
}
