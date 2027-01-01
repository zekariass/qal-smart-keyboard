package com.qalsmartkeyboard.ime.toolbar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import androidx.annotation.DrawableRes
import androidx.core.graphics.PathParser
import com.qalsmartkeyboard.ime.R
import java.util.EnumMap
import org.xmlpull.v1.XmlPullParser

/**
 * The keyboard's one icon family (ADR 0035, ADR 0053): outline icons on a 24-unit grid with round caps, drawn with
 * whatever colour the caller passes (the theme's strip or key tokens), so every icon is tinted at runtime.
 *
 * Most icons are the `zk_ic_*` vector drawables of the Zekey set (paths from Lucide, ISC licence; see
 * `THIRD_PARTY_NOTICES.md`). [ToolIcons] reads a drawable's `<path>` elements once into a [Path] and paints it on the
 * canvas with the caller's colour, exactly as the older hand-built glyphs were, so drawing allocates nothing and `:app`
 * can use the same files through `painterResource`. A few icons have no equal in the set and keep their hand-built
 * outline ([ToolIcons.LEGACY]); [ToolIcons.VECTORS] maps the rest. Every [ToolIcon] is in exactly one of the two.
 *
 * The bar's shortcuts, the tools and AI tools grids, the clipboard panel, the AI panels and the special keys (shift, delete,
 * Enter actions, globe, emoji) all use these, so stroke weight and proportions match everywhere.
 */
enum class ToolIcon {
    TOOLS, BACK, CLOSE, TRANSLATE, CLIPBOARD, EMOJI, MIC, SETTINGS, THEME, LANGUAGES, EMAIL, WORD_ART, WRITING_MODE,

    /** The keys: the keyboard outline of [WRITING_MODE], for "back to the keys" buttons. */
    KEYBOARD,

    /** ADR 0043: the key layouts: three rows of key outlines, offset like a keyboard's. */
    LAYOUT,

    // T8.3 productivity tools.
    CALCULATOR, UNITS, CURRENCY, CALENDAR, QR,

    // T8.4 Draw & Sketch: the tile and the panel's own controls.
    DRAW, PEN, HIGHLIGHTER, ERASER, UNDO, REDO, TRASH, PAPER, SAVE, IMAGE_INSERT, SHARE, GALLERY, PLUS,

    // T8.15 Draw phase 2: shapes, text, select / move, fill.
    SHAPES, TEXT, SELECT, FILL,
    LOCK, CHECK, GRAMMAR, REWRITE,

    /** T8.7 the sticker maker: a sticker with a peeled corner and a smile. */
    STICKER,

    /** The AI entry (ADR 0041): an "AI" wordmark in a rounded outline, drawn as paths so it never scales with the font. */
    AI,

    // The AI tools grid (ADR 0041): one icon per action.
    ASSIST, CHAT, SIMPLIFY, EXPLAIN, SUMMARIZE, REPLY, PROFESSIONAL, FRIENDLY, POLITE, CONCISE, APOLOGETIC, HONORIFIC,
    FORMAT, SHORTEN, EXPAND_TEXT, CLARIFY, ROMANTIC, CONFIDENT, FUNNY, PERSUASIVE,

    // The text field's action row (ADR 0038) when its labels do not fit.
    CUT, SELECT_ALL,

    // The translate panel (ADR 0037): swap languages, a list's caret, copy.
    SWAP, EXPAND, COPY,

    // Special keys.
    SHIFT, SHIFT_ON, SHIFT_LOCKED, BACKSPACE, ENTER, SEARCH, SEND, GO, NEXT, PREVIOUS,

    // Icons the AI panels and the app share with the bar (ADR 0053 set).
    REFRESH, EXTERNAL,

    /** The Write pill's mark (U1.1): the Zekey sparkles. */
    SPARKLES,

    /** The tools hub's markers (U1.3): the Pro crown and the "on the bar" pin. */
    CROWN, PIN,

    /** The clipboard and passwords panels (U2.4, U2.7): the kept-for-an-hour clock, a link clip, the verified-app shield, the Fill key. */
    CLOCK, LINK, SHIELD, KEY,

    /** The one-handed rail (U2.9): switch side and back to full width. */
    MOVE_X, MAXIMIZE,

    /** The empty and error states (U5.3): a person (signed out) and a fingerprint (the vault's Unlock). */
    PERSON, FINGERPRINT,

    /** Report an AI answer. */
    FLAG,
}

object ToolIcons {
    /** Stroke width in grid units (of 24) of the hand-built glyphs. The vector icons carry their own (1.75). */
    const val STROKE = 2f

    /** Stroke width (grid units) of the bold parts of a glyph: the letters of the AI wordmark. */
    const val BOLD_STROKE = 2.2f

    /** The icons drawn from a `zk_ic_*` vector drawable. */
    val VECTORS: Map<ToolIcon, Int> = EnumMap<ToolIcon, Int>(ToolIcon::class.java).apply {
        put(ToolIcon.TOOLS, R.drawable.zk_ic_grid)
        put(ToolIcon.BACK, R.drawable.zk_ic_arrow_left)
        put(ToolIcon.CLOSE, R.drawable.zk_ic_x)
        put(ToolIcon.TRANSLATE, R.drawable.zk_ic_translate)
        put(ToolIcon.CLIPBOARD, R.drawable.zk_ic_clipboard)
        put(ToolIcon.EMOJI, R.drawable.zk_ic_smile)
        put(ToolIcon.MIC, R.drawable.zk_ic_mic)
        put(ToolIcon.SETTINGS, R.drawable.zk_ic_settings)
        put(ToolIcon.THEME, R.drawable.zk_ic_palette)
        put(ToolIcon.LANGUAGES, R.drawable.zk_ic_globe)
        put(ToolIcon.EMAIL, R.drawable.zk_ic_mail)
        put(ToolIcon.WORD_ART, R.drawable.zk_ic_type)
        put(ToolIcon.WRITING_MODE, R.drawable.zk_ic_keyboard)
        put(ToolIcon.KEYBOARD, R.drawable.zk_ic_keyboard)
        put(ToolIcon.LAYOUT, R.drawable.zk_ic_layout)
        put(ToolIcon.CALCULATOR, R.drawable.zk_ic_calculator)
        put(ToolIcon.UNITS, R.drawable.zk_ic_ruler)
        put(ToolIcon.CURRENCY, R.drawable.zk_ic_currency)
        put(ToolIcon.CALENDAR, R.drawable.zk_ic_calendar)
        put(ToolIcon.QR, R.drawable.zk_ic_qr)
        put(ToolIcon.DRAW, R.drawable.zk_ic_brush)
        put(ToolIcon.PEN, R.drawable.zk_ic_pencil)
        put(ToolIcon.UNDO, R.drawable.zk_ic_undo)
        put(ToolIcon.TRASH, R.drawable.zk_ic_trash)
        put(ToolIcon.IMAGE_INSERT, R.drawable.zk_ic_image)
        put(ToolIcon.GALLERY, R.drawable.zk_ic_grid)
        put(ToolIcon.PLUS, R.drawable.zk_ic_plus)
        put(ToolIcon.TEXT, R.drawable.zk_ic_type)
        put(ToolIcon.LOCK, R.drawable.zk_ic_lock)
        put(ToolIcon.CHECK, R.drawable.zk_ic_check)
        put(ToolIcon.GRAMMAR, R.drawable.zk_ic_spell_check)
        put(ToolIcon.REWRITE, R.drawable.zk_ic_pencil)
        put(ToolIcon.STICKER, R.drawable.zk_ic_sticker)
        put(ToolIcon.ASSIST, R.drawable.zk_ic_wand)
        put(ToolIcon.CHAT, R.drawable.zk_ic_chat_sparkle)
        put(ToolIcon.FRIENDLY, R.drawable.zk_ic_smile)
        put(ToolIcon.HONORIFIC, R.drawable.zk_ic_crown)
        put(ToolIcon.CONFIDENT, R.drawable.zk_ic_shield)
        put(ToolIcon.SWAP, R.drawable.zk_ic_swap)
        put(ToolIcon.EXPAND, R.drawable.zk_ic_chevron_down)
        put(ToolIcon.COPY, R.drawable.zk_ic_copy)
        put(ToolIcon.SHIFT, R.drawable.zk_ic_shift)
        put(ToolIcon.SHIFT_ON, R.drawable.zk_ic_shift) // the same arrow, filled (see [FILLED])
        put(ToolIcon.SHIFT_LOCKED, R.drawable.zk_ic_shift_filled)
        put(ToolIcon.BACKSPACE, R.drawable.zk_ic_backspace)
        put(ToolIcon.ENTER, R.drawable.zk_ic_enter)
        put(ToolIcon.SEARCH, R.drawable.zk_ic_search)
        put(ToolIcon.SEND, R.drawable.zk_ic_send)
        put(ToolIcon.GO, R.drawable.zk_ic_arrow_right)
        put(ToolIcon.REFRESH, R.drawable.zk_ic_refresh)
        put(ToolIcon.EXTERNAL, R.drawable.zk_ic_external)
        put(ToolIcon.SPARKLES, R.drawable.zk_ic_sparkles)
        put(ToolIcon.CROWN, R.drawable.zk_ic_crown)
        put(ToolIcon.PIN, R.drawable.zk_ic_pin)
        put(ToolIcon.CLOCK, R.drawable.zk_ic_clock)
        put(ToolIcon.LINK, R.drawable.zk_ic_link)
        put(ToolIcon.SHIELD, R.drawable.zk_ic_shield)
        put(ToolIcon.KEY, R.drawable.zk_ic_key)
        put(ToolIcon.MOVE_X, R.drawable.zk_ic_move_x)
        put(ToolIcon.MAXIMIZE, R.drawable.zk_ic_maximize)
        put(ToolIcon.PERSON, R.drawable.zk_ic_user)
        put(ToolIcon.FINGERPRINT, R.drawable.zk_ic_fingerprint)
        put(ToolIcon.FLAG, R.drawable.zk_ic_flag)
    }

    /** Icons with no equal in the Zekey set that keep their hand-built outline (see [build]). */
    val LEGACY: Set<ToolIcon> = setOf(
        ToolIcon.AI, ToolIcon.SIMPLIFY, ToolIcon.EXPLAIN, ToolIcon.SUMMARIZE, ToolIcon.REPLY, ToolIcon.PROFESSIONAL,
        ToolIcon.POLITE, ToolIcon.CONCISE, ToolIcon.APOLOGETIC, ToolIcon.FORMAT, ToolIcon.SHORTEN, ToolIcon.EXPAND_TEXT,
        ToolIcon.CLARIFY, ToolIcon.ROMANTIC, ToolIcon.FUNNY, ToolIcon.PERSUASIVE, ToolIcon.CUT, ToolIcon.SELECT_ALL,
        ToolIcon.HIGHLIGHTER, ToolIcon.ERASER, ToolIcon.REDO, ToolIcon.PAPER, ToolIcon.SAVE, ToolIcon.SHARE,
        ToolIcon.SHAPES, ToolIcon.SELECT, ToolIcon.FILL, ToolIcon.NEXT, ToolIcon.PREVIOUS,
    )

    /** Icons that point along the reading direction: mirrored in a right-to-left panel (never on the keys). */
    val MIRRORED_IN_RTL: Set<ToolIcon> = setOf(ToolIcon.BACK, ToolIcon.UNDO, ToolIcon.REDO, ToolIcon.SEND)

    /** Vector icons drawn filled as well as stroked (the shift key when on). */
    private val FILLED: Set<ToolIcon> = setOf(ToolIcon.SHIFT_ON)

    /**
     * One icon: [stroke] is outlined ([strokeUnits] wide), [fill] filled (small dots, the sparkle's star, a filled shift
     * arrow), [bold] outlined [BOLD_STROKE] wide (the AI wordmark's letters).
     */
    private class Glyph(val stroke: Path, val fill: Path? = null, val bold: Path? = null, val strokeUnits: Float = STROKE)

    private val glyphs = HashMap<ToolIcon, Glyph>()

    private fun glyph(context: Context, icon: ToolIcon): Glyph = glyphs.getOrPut(icon) {
        val res = VECTORS[icon]
        if (res != null) fromVector(context, res, icon in FILLED) else build(icon)
    }

    /** The outline of [icon] in grid units, for tests and layout code. Empty when a vector failed to parse. */
    internal fun outline(context: Context, icon: ToolIcon): RectF {
        val g = glyph(context, icon)
        val b = RectF()
        Path().apply { addPath(g.stroke); g.fill?.let { addPath(it) }; g.bold?.let { addPath(it) } }.computeBounds(b, true)
        return b
    }

    /**
     * Draws [icon] centred on ([cx], [cy]), [size] px square, in [color]. [paint] is the caller's scratch paint (its
     * style, colour and stroke are overwritten; nothing is allocated). [strokeScale] thickens small icons (badges).
     * [context] is only used the first time an icon is drawn, to read its vector drawable. [rtl]: the view drawing it is
     * right to left, so an icon of [MIRRORED_IN_RTL] is mirrored; the keys leave it false.
     */
    fun draw(context: Context, canvas: Canvas, icon: ToolIcon, cx: Float, cy: Float, size: Float, color: Int, paint: Paint, strokeScale: Float = 1f, rtl: Boolean = false) {
        val g = glyph(context, icon)
        val s = size / 24f
        canvas.save()
        canvas.translate(cx - size / 2f, cy - size / 2f)
        canvas.scale(s, s)
        if (rtl && icon in MIRRORED_IN_RTL) canvas.scale(-1f, 1f, 12f, 12f)
        paint.isAntiAlias = true
        paint.color = color
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = g.strokeUnits * strokeScale
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(g.stroke, paint)
        g.bold?.let {
            paint.strokeWidth = BOLD_STROKE * strokeScale
            canvas.drawPath(it, paint)
        }
        g.fill?.let {
            paint.style = Paint.Style.FILL
            canvas.drawPath(it, paint)
        }
        canvas.restore()
        paint.style = Paint.Style.FILL
    }

    // ------------------------------------------------------------------ the vector icons

    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val VECTOR_STROKE = 1.75f

    /**
     * Reads the `<path>` elements of a `zk_ic_*` vector drawable (24 x 24 viewport, no groups): a path with a
     * `strokeColor` is outlined, one with a `fillColor` is filled. The colours in the file are black placeholders: the
     * caller's colour replaces them, which is what "tinted at runtime" means for this set.
     */
    private fun fromVector(context: Context, @DrawableRes res: Int, alsoFill: Boolean): Glyph {
        val stroke = Path()
        val fill = Path()
        var width = VECTOR_STROKE
        // A vector drawable is compiled XML; its <path> elements are read directly (the id is a drawable on purpose).
        @SuppressLint("ResourceType")
        val parser = context.resources.getXml(res)
        try {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "path") {
                    val path = parse(parser.getAttributeValue(ANDROID_NS, "pathData"))
                    if (parser.getAttributeValue(ANDROID_NS, "strokeColor") != null) {
                        stroke.addPath(path)
                        width = parser.getAttributeFloatValue(ANDROID_NS, "strokeWidth", width)
                    }
                    if (alsoFill || parser.getAttributeValue(ANDROID_NS, "fillColor") != null) fill.addPath(path)
                }
                event = parser.next()
            }
        } finally {
            parser.close()
        }
        return Glyph(stroke, fill.takeUnless { it.isEmpty }, strokeUnits = width)
    }

    private fun parse(data: String?): Path = try {
        if (data == null) Path() else PathParser.createPathFromPathData(data)
    } catch (e: RuntimeException) {
        Path()
    }

    // ------------------------------------------------------------------ the hand-built glyphs (24 x 24 grid)

    private fun Path.rect(l: Float, t: Float, r: Float, b: Float, radius: Float) =
        addRoundRect(RectF(l, t, r, b), radius, radius, Path.Direction.CW)

    private fun Path.circle(cx: Float, cy: Float, r: Float) = addCircle(cx, cy, r, Path.Direction.CW)

    private fun Path.poly(vararg xy: Float, close: Boolean = false) {
        moveTo(xy[0], xy[1])
        var i = 2
        while (i < xy.size) {
            lineTo(xy[i], xy[i + 1])
            i += 2
        }
        if (close) close()
    }

    /** A four-pointed sparkle (the AI mark) of radius [r] around ([cx], [cy]). */
    private fun Path.sparkle(cx: Float, cy: Float, r: Float) {
        val k = r * 0.22f
        moveTo(cx, cy - r)
        quadTo(cx + k, cy - k, cx + r, cy)
        quadTo(cx + k, cy + k, cx, cy + r)
        quadTo(cx - k, cy + k, cx - r, cy)
        quadTo(cx - k, cy - k, cx, cy - r)
        close()
    }

    private fun build(icon: ToolIcon): Glyph = when (icon) {
        // A subtle rounded outline (so it reads as a tool, not as text) around a bold "A" and a serifed "I".
        ToolIcon.AI -> Glyph(
            Path().apply { rect(2.5f, 4f, 21.5f, 20f, 4.5f) },
            bold = Path().apply {
                poly(5.5f, 16f, 8.5f, 8f, 11.5f, 16f)
                poly(6.7f, 13.2f, 10.3f, 13.2f)
                poly(16.8f, 8f, 16.8f, 16f)
                poly(15.3f, 8f, 18.3f, 8f)
                poly(15.3f, 16f, 18.3f, 16f)
            },
            strokeUnits = 1.6f,
        )
        // A tangled line, an arrow down, a straight line.
        ToolIcon.SIMPLIFY -> Glyph(
            Path().apply {
                poly(3f, 6.5f, 6f, 3.5f, 9f, 6.5f, 12f, 3.5f, 15f, 6.5f, 18f, 3.5f, 21f, 6.5f)
                poly(12f, 9.5f, 12f, 16f)
                poly(8.8f, 12.8f, 12f, 16f, 15.2f, 12.8f)
                poly(3f, 20f, 21f, 20f)
            },
        )
        // A light bulb.
        ToolIcon.EXPLAIN -> Glyph(
            Path().apply {
                addArc(RectF(5.5f, 2.5f, 18.5f, 15.5f), 135f, 270f)
                poly(7.4f, 13.6f, 9f, 16.8f, 15f, 16.8f, 16.6f, 13.6f)
                poly(9.5f, 20.5f, 14.5f, 20.5f)
            },
        )
        // Lines that narrow: long text condensed.
        ToolIcon.SUMMARIZE -> Glyph(Path().apply { poly(3.5f, 5.5f, 20.5f, 5.5f); poly(6f, 12f, 18f, 12f); poly(9f, 18.5f, 15f, 18.5f) })
        // The reply arrow.
        ToolIcon.REPLY -> Glyph(
            Path().apply {
                poly(9.5f, 5f, 3.5f, 11f, 9.5f, 17f)
                moveTo(3.5f, 11f)
                lineTo(13f, 11f)
                quadTo(20.5f, 11f, 20.5f, 19.5f)
            },
        )
        // A briefcase.
        ToolIcon.PROFESSIONAL -> Glyph(
            Path().apply {
                rect(3f, 7.5f, 21f, 20f, 2.5f)
                poly(9f, 7.5f, 9f, 4.5f, 15f, 4.5f, 15f, 7.5f)
                poly(3f, 13f, 21f, 13f)
            },
        )
        // A speech bubble with a heart: kind words.
        ToolIcon.POLITE -> Glyph(
            Path().apply {
                moveTo(6f, 3.5f)
                lineTo(18f, 3.5f)
                quadTo(21f, 3.5f, 21f, 6.5f)
                lineTo(21f, 14f)
                quadTo(21f, 17f, 18f, 17f)
                lineTo(11f, 17f)
                lineTo(6.5f, 21f)
                lineTo(6.5f, 17f)
                lineTo(6f, 17f)
                quadTo(3f, 17f, 3f, 14f)
                lineTo(3f, 6.5f)
                quadTo(3f, 3.5f, 6f, 3.5f)
                close()
            },
            Path().apply {
                moveTo(12f, 14f)
                cubicTo(8f, 11.3f, 8f, 7.2f, 10.2f, 7.2f)
                cubicTo(11.2f, 7.2f, 11.8f, 7.9f, 12f, 8.6f)
                cubicTo(12.2f, 7.9f, 12.8f, 7.2f, 13.8f, 7.2f)
                cubicTo(16f, 7.2f, 16f, 11.3f, 12f, 14f)
                close()
            },
        )
        // Two arrows pressing on a line.
        ToolIcon.CONCISE -> Glyph(
            Path().apply {
                poly(12f, 2.5f, 12f, 9f); poly(8.8f, 5.8f, 12f, 9f, 15.2f, 5.8f)
                poly(12f, 21.5f, 12f, 15f); poly(8.8f, 18.2f, 12f, 15f, 15.2f, 18.2f)
                poly(3.5f, 12f, 20.5f, 12f)
            },
        )
        // A face with worried brows: sorry.
        ToolIcon.APOLOGETIC -> Glyph(
            Path().apply {
                circle(12f, 12f, 9f)
                poly(7.3f, 9.3f, 10f, 8f)
                poly(16.7f, 9.3f, 14f, 8f)
                addArc(RectF(8.5f, 15f, 15.5f, 20f), 205f, 130f)
            },
            Path().apply { circle(9f, 11.6f, 1.2f); circle(15f, 11.6f, 1.2f) },
        )
        // A bulleted list: three dots, three lines.
        ToolIcon.FORMAT -> Glyph(
            Path().apply { poly(9.5f, 6f, 21f, 6f); poly(9.5f, 12f, 21f, 12f); poly(9.5f, 18f, 21f, 18f) },
            Path().apply { circle(4.5f, 6f, 1.3f); circle(4.5f, 12f, 1.3f); circle(4.5f, 18f, 1.3f) },
        )
        // A line squeezed shorter by inward arrows.
        ToolIcon.SHORTEN -> Glyph(
            Path().apply {
                poly(3.5f, 5.5f, 20.5f, 5.5f)
                poly(2.5f, 12f, 9f, 12f); poly(5.8f, 9.5f, 9f, 12f, 5.8f, 14.5f)
                poly(21.5f, 12f, 15f, 12f); poly(18.2f, 9.5f, 15f, 12f, 18.2f, 14.5f)
                poly(7f, 18.5f, 17f, 18.5f)
            },
        )
        // A short line stretched longer by outward arrows.
        ToolIcon.EXPAND_TEXT -> Glyph(
            Path().apply {
                poly(7f, 5.5f, 17f, 5.5f)
                poly(9f, 12f, 2.5f, 12f); poly(5.7f, 9.5f, 2.5f, 12f, 5.7f, 14.5f)
                poly(15f, 12f, 21.5f, 12f); poly(18.3f, 9.5f, 21.5f, 12f, 18.3f, 14.5f)
                poly(3.5f, 18.5f, 20.5f, 18.5f)
            },
        )
        // Lines and a sparkle: clearer text.
        ToolIcon.CLARIFY -> Glyph(
            Path().apply { poly(3.5f, 6.5f, 13f, 6.5f); poly(3.5f, 12f, 10f, 12f); poly(3.5f, 17.5f, 8f, 17.5f) },
            Path().apply { sparkle(16f, 14.5f, 5.5f) },
        )
        // A heart.
        ToolIcon.ROMANTIC -> Glyph(
            Path().apply {
                moveTo(12f, 20f)
                cubicTo(5f, 15.5f, 3f, 8.8f, 7.5f, 6.6f)
                cubicTo(9.7f, 5.6f, 11.5f, 6.9f, 12f, 8.6f)
                cubicTo(12.5f, 6.9f, 14.3f, 5.6f, 16.5f, 6.6f)
                cubicTo(21f, 8.8f, 19f, 15.5f, 12f, 20f)
                close()
            },
        )
        // A laughing face: squinted eyes, a wide open mouth.
        ToolIcon.FUNNY -> Glyph(
            Path().apply {
                circle(12f, 12f, 9f)
                poly(6.8f, 8.4f, 9.3f, 9.6f, 6.8f, 10.8f)
                poly(17.2f, 8.4f, 14.7f, 9.6f, 17.2f, 10.8f)
                addArc(RectF(7.3f, 12.3f, 16.7f, 19f), 18f, 144f)
            },
        )
        // A megaphone.
        ToolIcon.PERSUASIVE -> Glyph(
            Path().apply {
                moveTo(3.5f, 10f)
                lineTo(3.5f, 14.5f)
                lineTo(7f, 14.5f)
                lineTo(15.5f, 20f)
                lineTo(15.5f, 4.5f)
                lineTo(7f, 10f)
                close()
                poly(7f, 10f, 7f, 14.5f)
                addArc(RectF(16.2f, 8.2f, 20.8f, 16.3f), -55f, 110f)
            },
        )
        ToolIcon.CUT -> Glyph(
            Path().apply {
                circle(6.5f, 17.5f, 3f)
                circle(17.5f, 17.5f, 3f)
                poly(8.6f, 15.3f, 17.5f, 3.5f)
                poly(15.4f, 15.3f, 6.5f, 3.5f)
            },
        )
        // Dashed corners around a square.
        ToolIcon.SELECT_ALL -> Glyph(
            Path().apply {
                poly(3.5f, 7.5f, 3.5f, 3.5f, 7.5f, 3.5f)
                poly(16.5f, 3.5f, 20.5f, 3.5f, 20.5f, 7.5f)
                poly(20.5f, 16.5f, 20.5f, 20.5f, 16.5f, 20.5f)
                poly(7.5f, 20.5f, 3.5f, 20.5f, 3.5f, 16.5f)
                poly(11f, 3.5f, 13f, 3.5f); poly(11f, 20.5f, 13f, 20.5f)
                poly(3.5f, 11f, 3.5f, 13f); poly(20.5f, 11f, 20.5f, 13f)
                rect(8f, 8f, 16f, 16f, 1.5f)
            },
        )
        // A chisel marker with a bar of colour under it.
        ToolIcon.HIGHLIGHTER -> Glyph(
            Path().apply {
                poly(10f, 3.5f, 20.5f, 14f, 15f, 19.5f, 4.5f, 9f, close = true)
                poly(7.3f, 11.7f, 12.3f, 16.7f)
                poly(3.5f, 21.5f, 12f, 21.5f)
            },
        )
        ToolIcon.ERASER -> Glyph(
            Path().apply {
                poly(8.5f, 20f, 3.5f, 15f, 14f, 4.5f, 20.5f, 11f, 11.5f, 20f, close = true)
                poly(8.5f, 20f, 21f, 20f)
                poly(8.2f, 9.8f, 15.2f, 16.8f)
            },
        )
        ToolIcon.REDO -> Glyph(
            Path().apply {
                poly(15f, 5f, 19.5f, 9.5f, 15f, 14f)
                moveTo(19.5f, 9.5f)
                lineTo(9.5f, 9.5f)
                cubicTo(5.5f, 9.5f, 4f, 12f, 4f, 14.5f)
                cubicTo(4f, 17.5f, 6f, 19.5f, 9.5f, 19.5f)
                lineTo(14f, 19.5f)
            },
        )
        // A page with a checkerboard: the canvas background.
        ToolIcon.PAPER -> Glyph(
            Path().apply { rect(4.5f, 3.5f, 19.5f, 20.5f, 2f) },
            Path().apply {
                rect(8f, 7f, 12f, 11f, 0.3f); rect(12f, 11f, 16f, 15f, 0.3f); rect(8f, 15f, 12f, 19f, 0.3f)
            },
        )
        ToolIcon.SAVE -> Glyph(
            Path().apply {
                poly(4f, 15f, 4f, 20f, 20f, 20f, 20f, 15f)
                poly(12f, 4f, 12f, 15f)
                poly(7.5f, 10.5f, 12f, 15f, 16.5f, 10.5f)
            },
        )
        ToolIcon.SHARE -> Glyph(
            Path().apply {
                circle(6f, 12f, 2.5f); circle(18f, 6f, 2.5f); circle(18f, 18f, 2.5f)
                poly(8.2f, 10.8f, 15.8f, 7.2f); poly(8.2f, 13.2f, 15.8f, 16.8f)
            },
        )
        // A square and a circle: the shapes.
        ToolIcon.SHAPES -> Glyph(
            Path().apply {
                rect(3.5f, 9f, 13f, 19.5f, 1.5f)
                circle(16f, 8f, 4.5f)
            },
        )
        // A pointer arrow: select and move.
        ToolIcon.SELECT -> Glyph(
            Path().apply { poly(6f, 3.5f, 6f, 18f, 9.8f, 14.2f, 12.8f, 20.5f, 15.2f, 19.4f, 12.3f, 13.3f, 17.5f, 13.3f, close = true) },
        )
        // A paint bucket tipped at 45 degrees: the diamond is the can, the paint sits in its lower half, a drop under the lip.
        ToolIcon.FILL -> Glyph(
            Path().apply {
                poly(10f, 3f, 17.5f, 10.3f, 10f, 17.6f, 2.5f, 10.3f, close = true)
                poly(2.5f, 10.3f, 17.5f, 10.3f)
            },
            Path().apply {
                poly(4f, 11.8f, 16f, 11.8f, 10f, 17.1f, close = true)
                circle(19.4f, 18.4f, 1.5f)
                poly(19.4f, 14f, 18.1f, 17.9f, 20.7f, 17.9f, close = true)
            },
        )
        ToolIcon.NEXT -> Glyph(Path().apply { poly(3.5f, 12f, 16f, 12f); poly(10.5f, 6.5f, 16f, 12f, 10.5f, 17.5f); poly(20.5f, 6f, 20.5f, 18f) })
        ToolIcon.PREVIOUS -> Glyph(Path().apply { poly(20.5f, 12f, 8f, 12f); poly(13.5f, 6.5f, 8f, 12f, 13.5f, 17.5f); poly(3.5f, 6f, 3.5f, 18f) })
        else -> error("$icon has neither a vector drawable nor a hand-built glyph")
    }
}

/**
 * A [ToolIcon] as a drawable (compound drawables of the AI chips and panels), [sizePx] square, in one colour. [context]
 * is only used to read the icon's vector drawable the first time it is drawn.
 */
class ToolIconDrawable(context: Context, private val icon: ToolIcon, private val color: Int, private val sizePx: Int) : Drawable() {
    private val context = context.applicationContext ?: context
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val b = bounds
        ToolIcons.draw(context, canvas, icon, b.exactCenterX(), b.exactCenterY(), b.width().toFloat(), color, paint, rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL)
    }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
