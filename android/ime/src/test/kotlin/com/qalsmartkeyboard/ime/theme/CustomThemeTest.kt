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
        assertNull(CustomTheme.parse("v2,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300"))
        assertNull(CustomTheme.parse("v1,ff1a2b4a,ff0f1a2e,ff2e4468,ffffb300,"))
        assertNull(CustomTheme.parse("garbage"))
    }

    @Test fun theSpecShapeMatchesWhatDataValidates() {
        // :data drops anything that does not match exactly this; the codec must stay inside it.
        assertTrue(CustomTheme.SPEC_PATTERN.matches(CustomTheme.DEFAULT_SPEC.encode()))
    }

    @Test fun buildProducesARewardedAdCustomThemeWithTheUsersColors() {
        val spec = CustomThemeSpec(0xFF102030.toInt(), 0xFF203040.toInt(), 0xFF405060.toInt(), 0xFFFFCC00.toInt())
        val t = CustomTheme.build(spec)
        assertEquals(CustomTheme.ID, t.id)
        assertEquals(ThemeTier.REWARDED_AD, t.tier)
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
