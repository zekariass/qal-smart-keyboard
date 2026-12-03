package com.qalsmartkeyboard.ime.draw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The drawing surface of Draw & Sketch (T8.4, T8.15). Strokes are painted incrementally into an offscreen ink [Bitmap]: each
 * touch sample draws only its newest quadratic segment and invalidates only that segment's box, so the cost per sample is
 * one small `drawPath` (budget: stroke to render <= 16 ms, section 17.1). Nothing is allocated per touch sample: the
 * paints, paths and the growing point buffers are reused. Brushes that are translucent or dashed (the highlighter, marker,
 * pencil, dashed and dotted; see [StrokeStyle.overlay]) are shown as one live path over the ink and drawn into it when the
 * finger lifts, so overlapping samples never darken them and a dash pattern never restarts.
 *
 * The ink bitmap is transparent; the background is painted under it every frame (the eraser clears ink only, see
 * [DrawTool.ERASER]) and the objects (text, shapes) over it, so they are never part of the ink bitmap: moving a text repaints
 * no ink. The bitmap is rebuilt from the strokes only when they changed outside this view (undo, redo, clear, a loaded
 * drawing, a resize), never while drawing.
 *
 * What a touch does depends on [input]: ink (one pointer only: the first finger or pen; a palm or second finger landing later
 * is ignored; MotionEvent history is consumed so fast strokes keep every sample), a shape dragged out ([onShapeDrawn]), a tap
 * for a text ([onTextTap]), or select / move ([onObjectTapped], [onObjectMoved], marquee [onRegionDrawn]). With the shape or
 * select tool a second finger turns the touch into a pinch that scales the picked object ([onObjectScaled]) or the region
 * ([onRegionScaled]). The surface is drawn in drawing units fitted (letterboxed) to the view, so a drawing keeps its shape
 * when the keyboard changes size.
 */
class DrawCanvasView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val renderer = StrokeRenderer()

    /** Lays out and paints the objects; also the font-based measure for hit tests and the export. */
    val objectRenderer = ObjectRenderer()

    var session: DrawSession = DrawSession(360f, 240f)
        set(value) {
            if (field === value) return
            field = value
            if (width > 0 && height > 0) value.resizeIfEmpty(width / d, height / d)
            inkRevision = -1
            invalidate()
        }

    var tool: DrawTool = DrawTool.PEN
    var brush: Brush = Brush.PEN
    var colour: Int = InkDefaults.BLACK
    var widthUnits: Float = InkDefaults.WIDTHS[InkDefaults.DEFAULT_WIDTH_INDEX]

    /** What a touch does. */
    var input: DrawInput = DrawInput.INK
        set(value) {
            if (field == value) return
            cancel()
            field = value
        }
    var shapeKind: ShapeKind = ShapeKind.RECTANGLE
    var shapeFilled: Boolean = false

    /** Called after a finished stroke was added to the session. */
    var onStrokeAdded: () -> Unit = {}

    /** A shape was dragged from the first point to the second (drawing units). */
    var onShapeDrawn: (Float, Float, Float, Float) -> Unit = { _, _, _, _ -> }

    /** A tap at (x, y) in drawing units with the text tool. */
    var onTextTap: (Float, Float) -> Unit = { _, _ -> }

    /** A tap with the text tool landed on the text with this id: it is edited, not covered by a new one. */
    var onTextEdit: (Int) -> Unit = {}

    /** The object picked by a tap with the select tool (null: nothing there). */
    var onObjectTapped: (Int?) -> Unit = {}

    /** The selected object was dragged by (dx, dy) drawing units. */
    var onObjectMoved: (Float, Float) -> Unit = { _, _ -> }

    /** The object [Int] was pinch-scaled by the factor about ([Float], [Float]) drawing units. */
    var onObjectScaled: (Int, Float, Float, Float) -> Unit = { _, _, _, _ -> }

    /** A marquee was dragged on empty canvas with the select tool (drawing units); it becomes the region. */
    var onRegionDrawn: (Float, Float, Float, Float) -> Unit = { _, _, _, _ -> }

    /** The region was dragged by (dx, dy) drawing units. */
    var onRegionMoved: (Float, Float) -> Unit = { _, _ -> }

    /** The region was pinch-scaled by the factor about ([Float], [Float]) drawing units. */
    var onRegionScaled: (Float, Float, Float) -> Unit = { _, _, _ -> }

    /** The committed region box (drawing units), drawn dashed; a drag starting inside it moves the region. */
    var region: Bounds? = null

    /** The palette tint of the checkerboard drawn under a transparent background. */
    var checkerLight: Int = 0xFFFFFFFF.toInt()
    var checkerDark: Int = 0xFFD0D0D0.toInt()

    /** The colour of the selection outline. */
    var selectionColour: Int = 0xFF1E88E5.toInt()

    private var ink: Bitmap? = null
    private var inkCanvas: Canvas? = null
    private var inkRevision = -1

    // Fit of the drawing's units into the view's pixels.
    private var scale = 1f
    private var offX = 0f
    private var offY = 0f

    // The stroke in progress: points in drawing units, in buffers that grow but are never reallocated per sample.
    private var xs = FloatArray(256)
    private var ys = FloatArray(256)
    private var ps = FloatArray(256)
    private var n = 0
    private var activePointer = -1
    private var drawingTool = DrawTool.PEN
    private var drawingBrush = Brush.PEN
    private var drawingColour = 0
    private var drawingWidth = 0f
    private var startX = 0f
    private var startY = 0f
    private val livePath = Path()
    private val dirty = android.graphics.Rect()
    private val checker = Paint()
    private var checkerShaderTile: Bitmap? = null

    // A shape being dragged out, a text tap, or an object being dragged (drawing units).
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var gestureX = 0f
    private var gestureY = 0f
    private var gestureMoved = false
    private var dragId = -1
    private var gestureActive = false

    // Select-tool gestures: the drag moves the region (it started inside it) or draws a marquee (it started on empty canvas).
    private var regionDrag = false
    private var marquee = false

    // A two-finger pinch: it scales the object of [pinchId] (or the region when [pinchId] is -1) about ([pinchCx], [pinchCy])
    // — the box's own centre — by [pinchFactor] = the live span over [pinchSpan]. One undoable change at the fingers' lift.
    private var pinch = false
    private var pinchId = -1
    private var pinchPtr1 = -1
    private var pinchPtr2 = -1
    private var pinchSpan = 1f
    private var pinchFactor = 1f
    private var pinchCx = 0f
    private var pinchCy = 0f
    private val selectionBox = RectF()
    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var selectionDash: DashPathEffect? = null

    /** The number of samples in the stroke in progress (tests). */
    val liveSamples: Int get() = n

    init {
        contentDescription = null
        isFocusable = false
        setWillNotDraw(false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        session.resizeIfEmpty(w / d, h / d)
        recomputeFit()
        ink?.recycle()
        ink = null
        inkCanvas = null
        inkRevision = -1
    }

    private fun recomputeFit() {
        val dw = session.width
        val dh = session.height
        scale = min(width / dw, height / dh)
        offX = (width - dw * scale) / 2f
        offY = (height - dh * scale) / 2f
    }

    private fun ensureInk() {
        if (width <= 0 || height <= 0) return
        recomputeFit()
        val pw = max(1, (session.width * scale).roundToInt())
        val ph = max(1, (session.height * scale).roundToInt())
        var b = ink
        if (b == null || b.width != pw || b.height != ph) {
            b?.recycle()
            b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
            ink = b
            inkCanvas = Canvas(b).also { it.scale(scale, scale) }
            inkRevision = -1
        }
        if (inkRevision != session.inkRevision) {
            b.eraseColor(0)
            inkCanvas?.let { renderer.drawStrokes(it, session.strokes) }
            inkRevision = session.inkRevision
        }
    }

    override fun onDraw(canvas: Canvas) {
        ensureInk()
        val b = ink ?: return
        canvas.save()
        canvas.translate(offX, offY)
        val bg = session.background
        if (bg.isTransparent) drawChecker(canvas, b.width.toFloat(), b.height.toFloat())
        canvas.save()
        canvas.scale(scale, scale)
        renderer.drawBackground(canvas, bg, session.width, session.height)
        canvas.restore()
        canvas.drawBitmap(b, 0f, 0f, null)
        canvas.scale(scale, scale)
        if (n > 0 && input == DrawInput.INK && StrokeStyle.overlay(drawingTool, drawingBrush)) {
            renderer.configure(drawingTool, drawingColour, drawingWidth, drawingBrush)
            if (n == 1) renderer.drawDot(canvas, xs[0], ys[0]) else renderer.drawPath(canvas, livePath)
        }
        drawObjects(canvas)
        canvas.restore()
    }

    private fun drawObjects(canvas: Canvas) {
        val objects = session.objects
        if (objects.isNotEmpty()) {
            val dx = if (dragId >= 0 && gestureMoved) gestureX - gestureStartX else 0f
            val dy = if (dragId >= 0 && gestureMoved) gestureY - gestureStartY else 0f
            for (o in objects) {
                val shown = if (pinch && o.id == pinchId) o.scaled(pinchFactor, pinchCx, pinchCy) else o
                if (o.id == dragId && gestureMoved) {
                    canvas.save()
                    canvas.translate(dx, dy)
                    objectRenderer.draw(canvas, shown)
                    canvas.restore()
                } else {
                    objectRenderer.draw(canvas, shown)
                }
            }
            val sel = if (pinch && pinchId >= 0) session.find(pinchId) else if (dragId >= 0) session.find(dragId) else session.selected()
            if (sel != null && input != DrawInput.INK) {
                val bounds = if (pinch && sel.id == pinchId) sel.scaled(pinchFactor, pinchCx, pinchCy).bounds(objectRenderer) else sel.bounds(objectRenderer)
                val mx = if (sel.id == dragId && gestureMoved) dx else 0f
                val my = if (sel.id == dragId && gestureMoved) dy else 0f
                drawSelection(canvas, bounds.left + mx, bounds.top + my, bounds.right + mx, bounds.bottom + my)
            }
        }
        if (gestureActive && input == DrawInput.SHAPE) {
            objectRenderer.draw(canvas, ShapeObject(0, shapeKind, gestureStartX, gestureStartY, gestureX, gestureY, colour, widthUnits, shapeFilled))
        }
        if (input == DrawInput.SELECT) {
            val rg = region
            if (rg != null) { // the committed region: the box follows the drag or the pinch, its contents at the lift
                if (pinch && pinchId < 0) {
                    drawSelection(canvas, pinchCx + (rg.left - pinchCx) * pinchFactor, pinchCy + (rg.top - pinchCy) * pinchFactor, pinchCx + (rg.right - pinchCx) * pinchFactor, pinchCy + (rg.bottom - pinchCy) * pinchFactor)
                } else {
                    val mx = if (regionDrag && gestureMoved) gestureX - gestureStartX else 0f
                    val my = if (regionDrag && gestureMoved) gestureY - gestureStartY else 0f
                    drawSelection(canvas, rg.left + mx, rg.top + my, rg.right + mx, rg.bottom + my)
                }
            } else if (marquee && gestureMoved) { // the box being drawn becomes the region
                drawSelection(canvas, minOf(gestureStartX, gestureX), minOf(gestureStartY, gestureY), maxOf(gestureStartX, gestureX), maxOf(gestureStartY, gestureY))
            }
        }
    }

    private fun drawSelection(canvas: Canvas, l: Float, t: Float, r: Float, b: Float) {
        val pad = 3f
        selectionBox.set(l - pad, t - pad, r + pad, b + pad)
        val dash = selectionDash ?: DashPathEffect(floatArrayOf(6f, 4f), 0f).also { selectionDash = it }
        selectionPaint.pathEffect = null
        selectionPaint.strokeWidth = 3f
        selectionPaint.color = 0xCCFFFFFF.toInt()
        canvas.drawRect(selectionBox, selectionPaint)
        selectionPaint.pathEffect = dash
        selectionPaint.strokeWidth = 1.5f
        selectionPaint.color = selectionColour
        canvas.drawRect(selectionBox, selectionPaint)
    }

    private fun drawChecker(canvas: Canvas, w: Float, h: Float) {
        var tile = checkerShaderTile
        if (tile == null) {
            val t = max(2, (CHECKER_DP * d).roundToInt())
            tile = Bitmap.createBitmap(t * 2, t * 2, Bitmap.Config.ARGB_8888)
            val c = Canvas(tile)
            val p = Paint()
            p.color = checkerLight
            c.drawRect(0f, 0f, t * 2f, t * 2f, p)
            p.color = checkerDark
            c.drawRect(0f, 0f, t.toFloat(), t.toFloat(), p)
            c.drawRect(t.toFloat(), t.toFloat(), t * 2f, t * 2f, p)
            checkerShaderTile = tile
            checker.shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
        canvas.drawRect(0f, 0f, w, h, checker)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        release()
    }

    /** Frees the bitmaps and laid-out texts (the panel closed or was removed); the session is untouched and redrawn on the next show. */
    fun release() {
        ink?.recycle()
        ink = null
        inkCanvas = null
        inkRevision = -1
        checkerShaderTile?.recycle()
        checkerShaderTile = null
        checker.shader = null
        objectRenderer.release()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                begin(e)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (!pinch && e.pointerCount == 2) beginPinch(e)
            MotionEvent.ACTION_MOVE -> if (pinch) {
                pinchMove(e)
            } else if (activePointer >= 0) {
                val i = e.findPointerIndex(activePointer)
                if (i >= 0) {
                    if (input == DrawInput.INK) {
                        val hist = e.historySize
                        for (h in 0 until hist) addSample(e.getHistoricalX(i, h), e.getHistoricalY(i, h), e.getHistoricalPressure(i, h))
                        addSample(e.getX(i), e.getY(i), e.getPressure(i))
                    } else {
                        gestureMove(e.getX(i), e.getY(i))
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> if (pinch && e.getPointerId(e.actionIndex).let { it == pinchPtr1 || it == pinchPtr2 }) endPinch()
            MotionEvent.ACTION_UP -> {
                if (pinch) {
                    endPinch()
                } else if (activePointer >= 0) {
                    val i = e.findPointerIndex(activePointer)
                    if (input == DrawInput.INK) {
                        if (i >= 0) addSample(e.getX(i), e.getY(i), e.getPressure(i))
                        finish()
                    } else {
                        if (i >= 0) gestureMove(e.getX(i), e.getY(i))
                        gestureEnd()
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> cancel()
            // A second finger or a palm landing mid-stroke is ignored; with the shape or select tool a second finger is a
            // pinch that scales the picked object or the region.
        }
        return true
    }

    private fun unitsX(px: Float) = (px - offX) / scale
    private fun unitsY(py: Float) = (py - offY) / scale

    private fun begin(e: MotionEvent) {
        activePointer = e.getPointerId(0)
        n = 0
        if (input != DrawInput.INK) {
            gestureBegin(e.getX(0), e.getY(0))
            return
        }
        drawingTool = tool
        drawingBrush = brush
        drawingColour = colour
        drawingWidth = widthUnits
        ensureInk()
        addSample(e.getX(0), e.getY(0), e.getPressure(0))
    }

    // ---- shapes, text and select gestures -----------------------------------------------------------------------

    private fun gestureBegin(px: Float, py: Float) {
        ensureInk()
        gestureStartX = unitsX(px)
        gestureStartY = unitsY(py)
        gestureX = gestureStartX
        gestureY = gestureStartY
        gestureMoved = false
        gestureActive = true
        dragId = -1
        regionDrag = false
        marquee = false
        val slop = SLOP_DP * d / scale
        when (input) {
            DrawInput.SELECT -> {
                val rg = region
                if (rg != null && gestureStartX >= rg.left && gestureStartX <= rg.right && gestureStartY >= rg.top && gestureStartY <= rg.bottom) {
                    regionDrag = true // a drag inside the committed region moves it
                } else {
                    // The object under the finger can be dragged straight away; it is selected when the finger lifts (the
                    // panel is rebuilt by a selection, never while a touch is in progress). Empty canvas starts a marquee.
                    val hit = session.objectAt(gestureStartX, gestureStartY, slop, objectRenderer)
                    if (hit != null) dragId = hit.id else marquee = true
                }
            }
            DrawInput.SHAPE -> {
                // The still-selected shape is carried by a drag starting inside its dashed box instead of drawing a new one.
                val sel = session.selected()
                if (sel != null) {
                    val b = sel.bounds(objectRenderer)
                    if (gestureStartX >= b.left && gestureStartX <= b.right && gestureStartY >= b.top && gestureStartY <= b.bottom) dragId = sel.id
                }
            }
            else -> Unit
        }
        invalidate()
    }

    private fun gestureMove(px: Float, py: Float) {
        if (!gestureActive) return
        gestureX = unitsX(px)
        gestureY = unitsY(py)
        if (!gestureMoved && hypot(gestureX - gestureStartX, gestureY - gestureStartY) * scale / d > MOVE_SLOP_DP) gestureMoved = true
        invalidate()
    }

    private fun gestureEnd() {
        if (!gestureActive) return
        val moved = gestureMoved
        val sx = gestureStartX
        val sy = gestureStartY
        val ex = gestureX
        val ey = gestureY
        val dragged = dragId
        val movedRegion = regionDrag
        val drewMarquee = marquee
        gestureActive = false
        gestureMoved = false
        dragId = -1
        regionDrag = false
        marquee = false
        activePointer = -1
        invalidate()
        when (input) {
            DrawInput.SHAPE -> when {
                dragged >= 0 && moved -> onObjectMoved(ex - sx, ey - sy) // the selected shape was carried
                dragged >= 0 -> Unit // a tap on the selected shape keeps it selected
                else -> onShapeDrawn(sx, sy, if (moved) ex else sx, if (moved) ey else sy)
            }
            DrawInput.TEXT -> if (!moved) {
                val hit = session.objectAt(sx, sy, SLOP_DP * d / scale, objectRenderer)
                if (hit is TextObject) onTextEdit(hit.id) else onTextTap(sx, sy)
            }
            DrawInput.SELECT -> when {
                movedRegion -> if (moved) onRegionMoved(ex - sx, ey - sy)
                dragged >= 0 -> {
                    if (session.selectedId != dragged) onObjectTapped(dragged)
                    if (moved) onObjectMoved(ex - sx, ey - sy)
                }
                drewMarquee -> if (moved) onRegionDrawn(sx, sy, ex, ey) else onObjectTapped(null)
                else -> if (!moved) onObjectTapped(null)
            }
            DrawInput.INK -> Unit
        }
    }

    // ---- pinch (a two-finger resize) --------------------------------------------------------------------------------

    /**
     * A second finger landed: the touch becomes a pinch when there is something to scale — the object the first finger was
     * dragging, else the committed region, else the selection. The one-finger gesture is dropped uncommitted.
     */
    private fun beginPinch(e: MotionEvent) {
        if (input != DrawInput.SHAPE && input != DrawInput.SELECT) return
        val id = when {
            dragId >= 0 -> dragId
            input == DrawInput.SELECT && region != null -> -1
            else -> session.selected()?.id ?: return
        }
        // The object grows about its own box's centre, the region about the box centre: it resizes in place.
        val b = (if (id >= 0) session.find(id)?.bounds(objectRenderer) else region) ?: return
        gestureActive = false
        gestureMoved = false
        dragId = -1
        regionDrag = false
        marquee = false
        pinch = true
        pinchId = id
        pinchPtr1 = e.getPointerId(0)
        pinchPtr2 = e.getPointerId(1)
        pinchSpan = max(1f, hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0)))
        pinchFactor = 1f
        pinchCx = (b.left + b.right) / 2f
        pinchCy = (b.top + b.bottom) / 2f
        invalidate()
    }

    private fun pinchMove(e: MotionEvent) {
        val i1 = e.findPointerIndex(pinchPtr1)
        val i2 = e.findPointerIndex(pinchPtr2)
        if (i1 < 0 || i2 < 0) return
        val span = max(1f, hypot(e.getX(i2) - e.getX(i1), e.getY(i2) - e.getY(i1)))
        pinchFactor = (span / pinchSpan).coerceIn(MIN_PINCH, MAX_PINCH)
        invalidate()
    }

    /** A finger of the pinch lifted: the scale is committed as one change and the touch is over (every finger lifts). */
    private fun endPinch() {
        val f = pinchFactor
        val id = pinchId
        val cx = pinchCx
        val cy = pinchCy
        pinch = false
        pinchId = -1
        pinchPtr1 = -1
        pinchPtr2 = -1
        pinchFactor = 1f
        gestureActive = false
        activePointer = -1
        invalidate()
        if (f != 1f) {
            if (id >= 0) onObjectScaled(id, f, cx, cy) else onRegionScaled(f, cx, cy)
        }
    }

    // ---- ink -----------------------------------------------------------------------------------------------------

    /** Adds one sample (view pixels) to the stroke: converted to drawing units, drawn as the newest segment. */
    private fun addSample(px: Float, py: Float, pressure: Float) {
        val x = unitsX(px)
        val y = unitsY(py)
        if (n > 0) {
            val dx = x - xs[n - 1]
            val dy = y - ys[n - 1]
            if (dx * dx + dy * dy < MIN_STEP_UNITS * MIN_STEP_UNITS) return // a jitter, not a move
        }
        if (n == xs.size) {
            xs = xs.copyOf(n * 2)
            ys = ys.copyOf(n * 2)
            ps = ps.copyOf(n * 2)
        }
        xs[n] = x
        ys[n] = y
        ps[n] = pressure.coerceIn(0f, 1f)
        n++
        val c = inkCanvas ?: return
        val live = !StrokeStyle.overlay(drawingTool, drawingBrush)
        val pad = drawingWidth * StrokeStyle.widthFactor(drawingTool, drawingBrush) / 2f + 2f
        if (n == 1) {
            startX = x
            startY = y
            livePath.rewind()
            livePath.moveTo(x, y)
            if (live) {
                renderer.configure(drawingTool, drawingColour, drawingWidth, drawingBrush)
                renderer.drawDot(c, x, y)
            }
            invalidateUnits(x - pad, y - pad, x + pad, y + pad)
            return
        }
        if (n == 2) {
            // The curve starts at the first point; the first control point is the second point, once there is a third.
            livePath.lineTo(x, y)
            invalidateUnits(minOf(xs[0], x) - pad, minOf(ys[0], y) - pad, maxOf(xs[0], x) + pad, maxOf(ys[0], y) + pad)
            return
        }
        // Third sample on: the quad from the last start, controlled by the previous sample, to the midpoint with this one.
        val cx = xs[n - 2]
        val cy = ys[n - 2]
        val ex = (cx + x) / 2f
        val ey = (cy + y) / 2f
        if (n == 3) {
            livePath.rewind()
            livePath.moveTo(startX, startY)
        }
        livePath.quadTo(cx, cy, ex, ey)
        if (live) {
            renderer.configure(drawingTool, drawingColour, drawingWidth, drawingBrush)
            renderer.drawQuad(c, startX, startY, cx, cy, ex, ey)
        }
        invalidateUnits(
            minOf(startX, cx, ex) - pad, minOf(startY, cy, ey) - pad,
            maxOf(startX, cx, ex) + pad, maxOf(startY, cy, ey) + pad,
        )
        startX = ex
        startY = ey
    }

    private fun invalidateUnits(l: Float, t: Float, r: Float, b: Float) {
        dirty.set(
            (l * scale + offX).toInt() - 1, (t * scale + offY).toInt() - 1,
            (r * scale + offX).toInt() + 2, (b * scale + offY).toInt() + 2,
        )
        invalidate(dirty)
    }

    private fun finish() {
        val count = n
        val c = inkCanvas
        val overlay = StrokeStyle.overlay(drawingTool, drawingBrush)
        if (count >= 2 && c != null) {
            // The last segment ends exactly on the last sample, as the replay of the stroke does.
            val lx = xs[count - 1]
            val ly = ys[count - 1]
            if (!overlay) {
                renderer.configure(drawingTool, drawingColour, drawingWidth, drawingBrush)
                renderer.drawQuad(c, startX, startY, lx, ly, lx, ly)
            }
        }
        if (count >= 1) {
            val pts = ArrayList<Pt>(count)
            for (k in 0 until count) pts += Pt(xs[k], ys[k], ps[k])
            val stroke = Stroke(pts, drawingColour, drawingWidth, drawingTool, if (drawingTool == DrawTool.PEN) drawingBrush else Brush.PEN)
            if (overlay && c != null) renderer.drawStroke(c, stroke)
            session.addStroke(stroke)
            inkRevision = session.inkRevision // the ink already shows this stroke
        }
        n = 0
        activePointer = -1
        invalidate()
        if (count >= 1) onStrokeAdded()
    }

    private fun cancel() {
        if (activePointer < 0 && !gestureActive && !pinch) return
        n = 0
        activePointer = -1
        gestureActive = false
        gestureMoved = false
        dragId = -1
        regionDrag = false
        marquee = false
        pinch = false
        pinchId = -1
        pinchPtr1 = -1
        pinchPtr2 = -1
        pinchFactor = 1f
        inkRevision = -1 // the half-drawn stroke is wiped by a rebuild from the strokes
        invalidate()
    }

    companion object {
        private const val MIN_STEP_UNITS = 0.6f
        private const val CHECKER_DP = 8f

        /** How far (dp) a finger may be from an object and still pick it. */
        private const val SLOP_DP = 10f

        /** A touch that moved less than this (dp) is a tap. */
        private const val MOVE_SLOP_DP = 6f

        /** The live pinch factor may range so far (the controller clamps the committed one further). */
        private const val MIN_PINCH = 0.1f
        private const val MAX_PINCH = 12f
    }
}
