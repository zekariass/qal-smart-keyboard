package com.qalsmartkeyboard.ime.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The custom theme: spec codec, and the derivation's readability contract over thousands of random color picks. */
class CustomThemeTest {

    @Test fun specRoundTripsThroughEncodeAndParse() {
        val spec = CustomThemeSpec(0xFF1A2B4A.toInt(), 0xFF0F1A2E.toInt(), 0xFF2E4468.toInt(), 0xFFFFB300.toInt())
        assertEquals("v1,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300", spec.encode())
        val parsed = CustomTheme.parse(spec.encode())
        assertEquals(spec, parsed)
    }

    @Test fun parseIsLenientLikeTheSettingsDecode() {
        assertNull(CustomTheme.parse(null))
        assertNull(CustomTheme.parse(""))
        assertNull(CustomTheme.parse("v1"))
        assertNull(CustomTheme.parse("v1,ff1a2b4a"))
        assertNull(CustomTheme.parse("v1,ff1a2b4a,ff0f1a2e,ff2e4468")) // one color short
        assertNull(CustomTheme.parse("v1,FF1A2B4A,ff0f1a2e,ff2e4468,ffffb300")) // uppercase is not the canonical form
        assertNull(CustomTheme.parse("v2,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300")) // v2 without its style and photo fields
        assertNull(CustomTheme.parse("v2,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300,3,00000000")) // no such key style
        assertNull(CustomTheme.parse("v2,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300,1,0")) // photo id is 8 digits
        assertNull(CustomTheme.parse("v3,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300,1,00000000"))
        assertNull(CustomTheme.parse("v1,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300,"))
        assertNull(CustomTheme.parse("garbage"))
    }

    @Test fun aSpecWithAStyleOrPhotoUsesV2AndRoundTrips() {
        val spec = CustomTheme.DEFAULT_SPEC.copy(keyStyle = CustomKeyStyle.OUTLINE, photoId = 0x1234abcd)
        assertEquals("v2,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300,1,1234abcd", spec.encode())
        assertEquals(spec, CustomTheme.parse(spec.encode()))
        val negative = CustomTheme.DEFAULT_SPEC.copy(photoId = 0xF0000001.toInt()) // a stamp with the top bit set
        assertEquals(negative, CustomTheme.parse(negative.encode()))
        assertTrue(CustomTheme.SPEC_PATTERN.matches(spec.encode()))
        assertTrue(CustomTheme.SPEC_PATTERN.matches(negative.encode()))
        assertEquals(CustomKeyStyle.NO_BORDER, CustomTheme.parse(CustomTheme.DEFAULT_SPEC.copy(keyStyle = CustomKeyStyle.NO_BORDER).encode())?.keyStyle)
    }

    @Test fun oldV1DataReadsWithTheDefaultStyleAndNoPhoto() {
        // What a device stored before key styles and photos existed.
        val old = CustomTheme.parse("v1,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300")!!
        assertEquals(CustomKeyStyle.FILLED, old.keyStyle)
        assertEquals(0, old.photoId)
        assertEquals("v1,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300", old.encode()) // and it is written back unchanged
        assertEquals(0, CustomTheme.build(old).backgroundImageId)
    }

    @Test fun theSpecShapeMatchesWhatDataValidates() {
        // :data drops anything that does not match exactly this; the codec must stay inside it.
        assertTrue(CustomTheme.SPEC_PATTERN.matches(CustomTheme.DEFAULT_SPEC.encode()))
    }

    @Test fun buildProducesAFreeCustomThemeWithTheUsersColors() {
        val spec = CustomThemeSpec(0xFF102030.toInt(), 0xFF203040.toInt(), 0xFF405060.toInt(), 0xFFFFCC00.toInt())
        val t = CustomTheme.build(spec)
        assertEquals(CustomTheme.ID, t.id)
        assertEquals(ThemeTier.FREE, t.tier)
        assertEquals(spec.bgTop, t.bgTop)
        assertEquals(spec.bgBottom, t.bgBottom)
        assertEquals(spec.key, t.key)
        assertEquals(spec.accent, t.accent)
        assertTrue(t.isGradient)
        assertEquals(t.bgTop, t.stripBg) // the strip follows the background, like the bundled themes
    }

    @Test fun aSolidSpecIsASolidTheme() {
        val solid = CustomThemeSpec(0xFF102030.toInt(), 0xFF102030.toInt(), 0xFF405060.toInt(), 0xFFFFCC00.toInt())
        val t = CustomTheme.build(solid)
        assertFalse(t.isGradient)
        assertEquals(1, t.backgroundStops.size)
    }

    @Test fun transparentInputColorsBecomeOpaque() {
        val t = CustomTheme.build(CustomThemeSpec(0x00102030, 0x00102030, 0x00405060, 0x00FFCC00))
        assertEquals(0xFF, t.bgTop ushr 24)
        assertEquals(0xFF, t.key ushr 24)
        assertEquals(0xFF, t.accent ushr 24)
    }

    @Test fun extremeChoicesStayReadable() {
        // Black keys on a black background, white keys on a white background, and the mid-luminance worst case.
        for (spec in listOf(
            CustomThemeSpec(0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF000000.toInt()),
            CustomThemeSpec(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt()),
            CustomThemeSpec(0xFF777777.toInt(), 0xFF888888.toInt(), 0xFF808080.toInt(), 0xFF7A7A7A.toInt()),
        )) {
            assertTrue(spec.encode(), failures(CustomTheme.build(spec)).isEmpty())
        }
    }

    @Test fun randomSpecsAlwaysMeetTheContrastContract() {
        val random = Random(42)
        val failures = ArrayList<String>()
        repeat(2000) {
            val spec = CustomThemeSpec(
                0xFF000000.toInt() or random.nextInt(0xFFFFFF),
                0xFF000000.toInt() or random.nextInt(0xFFFFFF),
                0xFF000000.toInt() or random.nextInt(0xFFFFFF),
                0xFF000000.toInt() or random.nextInt(0xFFFFFF),
                CustomKeyStyle.entries[random.nextInt(3)],
            )
            failures += failures(CustomTheme.build(spec))
        }
        assertTrue("contrast failures:\n" + failures.take(20).joinToString("\n"), failures.isEmpty())
    }

    @Test fun pressedAndSpecialStayVisiblyDistinctFromTheKeys() {
        // A repair that collapsed the fills onto the key color would make the keyboard flat and pressed-state invisible.
        val random = Random(7)
        repeat(200) {
            val spec = CustomThemeSpec(
                0xFF000000.toInt() or random.nextInt(0xFFFFFF),
                0xFF000000.toInt() or random.nextInt(0xFFFFFF),
                0xFF000000.toInt() or random.nextInt(0xFFFFFF),
                0xFF000000.toInt() or random.nextInt(0xFFFFFF),
            )
            val t = CustomTheme.build(spec)
            assertTrue("pressed too close to key in ${spec.encode()}", channelDistance(t.pressed, t.key) >= 12)
            assertTrue("special too close to key in ${spec.encode()}", channelDistance(t.special, t.key) >= 8)
        }
    }

    @Test fun keyStylesDrawTheirOwnBorderAndShadow() {
        val spec = CustomTheme.DEFAULT_SPEC
        val filled = CustomTheme.build(spec.copy(keyStyle = CustomKeyStyle.FILLED))
        assertEquals(spec.key, filled.key)
        assertTrue(filled.hasShadow)
        assertFalse(filled.hasBorder)

        val flat = CustomTheme.build(spec.copy(keyStyle = CustomKeyStyle.NO_BORDER))
        assertEquals(spec.key, flat.key)
        assertFalse(flat.hasShadow)
        assertFalse(flat.hasBorder)

        val outline = CustomTheme.build(spec.copy(keyStyle = CustomKeyStyle.OUTLINE))
        assertTrue(outline.hasBorder)
        assertFalse(outline.hasShadow)
        assertEquals(spec.key, outline.border) // the user's key color is the outline
        assertNotEquals(spec.key, outline.key) // the fill is only a faint tint of it
    }

    @Test fun anOutlineThatWouldVanishIntoTheBackgroundStaysVisible() {
        val bg = 0xFF223344.toInt()
        val t = CustomTheme.build(CustomThemeSpec(bg, bg, bg, 0xFFFFB300.toInt(), CustomKeyStyle.OUTLINE))
        assertTrue(t.hasBorder)
        assertTrue("outline ${Wcag.contrast(t.border, bg)}", Wcag.contrast(t.border, bg) >= 1.6)
    }

    @Test fun aPhotoSpecCarriesItsIdToTheTheme() {
        val t = CustomTheme.build(CustomTheme.DEFAULT_SPEC.copy(photoId = 77))
        assertEquals(77, t.backgroundImageId)
    }

    @Test fun keyTextHas4Point5ToOneOnEveryGreyAndEveryHueForEveryStyle() {
        // Mid greys are where black and white are both close to the limit; sweep them all, then the hue wheel at several lightnesses.
        val keys = ArrayList<Int>()
        for (g in 0..255) keys += 0xFF000000.toInt() or (g shl 16) or (g shl 8) or g
        for (h in 0 until 360 step 15) for (l in listOf(0.2f, 0.4f, 0.5f, 0.6f, 0.8f)) keys += hslToArgb(h.toFloat(), 0.8f, l)
        val backgrounds = listOf(0xFF000000.toInt(), 0xFF777777.toInt(), 0xFFFFFFFF.toInt(), 0xFF1A2B4A.toInt(), 0xFFE8D5A0.toInt())
        val failures = ArrayList<String>()
        for (style in CustomKeyStyle.entries) for (bg in backgrounds) for (key in keys) {
            val t = CustomTheme.build(CustomThemeSpec(bg, bg, key, 0xFFFFB300.toInt(), style))
            val ratio = Wcag.contrast(t.keyText, t.key)
            if (ratio < 4.5) failures += "%s key %08x bg %08x -> %.2f".format(style, key, bg, ratio)
            val onPressed = Wcag.contrast(t.keyText, t.pressed)
            if (onPressed < 4.5) failures += "%s pressed of key %08x -> %.2f".format(style, key, onPressed)
        }
        assertTrue(failures.take(10).joinToString("\n"), failures.isEmpty())
    }

    private fun hslToArgb(h: Float, s: Float, l: Float): Int {
        val c = (1f - kotlin.math.abs(2f * l - 1f)) * s
        val x = c * (1f - kotlin.math.abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r, g, b) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun ch(f: Float) = ((f + m) * 255f).toInt().coerceIn(0, 255)
        return 0xFF000000.toInt() or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    @Test fun theDefaultSpecBuildsADarkTheme() {
        val t = CustomTheme.build(CustomTheme.DEFAULT_SPEC)
        assertFalse(t.isLight)
        assertTrue(t.isGradient)
    }

    private fun channelDistance(a: Int, b: Int): Int =
        listOf(16, 8, 0).sumOf { kotlin.math.abs(((a shr it) and 0xFF) - ((b shr it) and 0xFF)) }

    /** The guaranteed pairs, with the same thresholds as `ThemeContrastTest`. */
    private fun failures(t: KeyboardTheme): List<String> {
        val out = ArrayList<String>()
        fun check(what: String, fg: Int, bg: Int, min: Double) {
            val ratio = Wcag.contrast(fg, bg)
            if (ratio < min - 1e-6) out += "${t.id}: $what %.2f < $min".format(ratio)
        }
        check("key label / key", t.keyText, t.key, 4.5)
        check("key label / pressed", t.keyText, t.pressed, 4.5)
        check("special label / special", t.specialText, t.special, 4.5)
        check("special label / pressed", t.specialText, t.pressed, 4.5)
        check("enter text / accent", t.onAccent, t.accent, 4.5)
        check("candidate text / strip", t.stripText, t.stripBg, 4.5)
        check("popup text / popup", t.popupText, t.popupBg, 4.5)
        check("hint / key", t.hintText, t.key, 3.0)
        check("hint / special", t.hintText, t.special, 3.0)
        check("hint / pressed", t.hintText, t.pressed, 3.0)
        check("accent label / key", t.accentText, t.key, 3.0)
        check("accent label / popup", t.accentText, t.popupBg, 3.0)
        return out
    }

    @Test fun notEqualToDifferentSpec() {
        val a = CustomTheme.DEFAULT_SPEC
        assertNotEquals(a, a.copy(bgTop = a.bgTop + 1))
    }
}
