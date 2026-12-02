package com.elena.pdfviewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Kanvas penyuntingan satu halaman: paparan halaman + lapisan item yang boleh disentuh.
 * Satu jari = alat semasa / alih / ubah saiz / seret skrin; dua jari = zoom dan pan.
 */
class EditCanvasView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null
) : View(ctx, attrs) {

    interface Listener {
        fun onSelectionChanged(item: Item?)
        fun onTapRun(run: TextRun)
        fun onTapImage(box: RectF)
        fun onTapText(x: Float, y: Float)
        fun onTapItem(item: Item)
        fun onModelChanged()
    }

    var listener: Listener? = null
    var model: EditModel = EditModel()

    var tool: Tool = Tool.SELECT
        set(v) {
            field = v
            if (v != Tool.SELECT && v != Tool.TEXT) select(null)
            invalidate()
        }
    var shapeKind: ShapeKind = ShapeKind.RECT
    var penColor: Int = Color.rgb(211, 47, 47)
    var penWidth: Float = 2.5f
    var hlColor: Int = Color.argb(0x66, 255, 235, 59)

    var pageIndex = 0
        private set
    private var bmp: Bitmap? = null
    private var pageW = 1f
    private var pageH = 1f
    private var info: PageInfo? = null
    var selected: Item? = null
        private set

    private var scale = 1f
    private var fit = 1f
    private var tx = 0f
    private var ty = 0f
    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private enum class Mode { NONE, PAN, MOVE, RESIZE, DRAW }

    private var mode = Mode.NONE
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var hit: Item? = null
    private var wasSelected = false
    private var checkpointed = false
    private val anchor = PointF()
    private val startB = RectF()
    private var drawing: Item? = null

    private val scaleDetector = ScaleGestureDetector(
        ctx,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            var lfx = 0f
            var lfy = 0f

            override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
                lfx = d.focusX
                lfy = d.focusY
                return true
            }

            override fun onScale(d: ScaleGestureDetector): Boolean {
                tx += d.focusX - lfx
                ty += d.focusY - lfy
                lfx = d.focusX
                lfy = d.focusY
                val ns = (scale * d.scaleFactor).coerceIn(fit, fit * 8f)
                val f = ns / scale
                tx = d.focusX - (d.focusX - tx) * f
                ty = d.focusY - (d.focusY - ty) * f
                scale = ns
                clamp()
                invalidate()
                return true
            }
        }
    )

    // ------------------------------------------------------------ API

    fun setPage(bitmap: Bitmap, w: Float, h: Float, pageInfo: PageInfo, index: Int) {
        bmp = bitmap
        pageW = w
        pageH = h
        info = pageInfo
        pageIndex = index
        drawing = null
        mode = Mode.NONE
        select(null)
        fitToWidth()
        invalidate()
    }

    fun select(item: Item?) {
        selected = item
        listener?.onSelectionChanged(item)
        invalidate()
    }

    fun viewCenterInPage(): PointF = PointF(toPageX(width / 2f), toPageY(height / 2f))

    private fun ppp(): Float = (bmp?.width ?: 1) / pageW

    private fun fitToWidth() {
        if (width == 0 || bmp == null) return
        fit = width / pageW
        scale = fit
        tx = 0f
        ty = 0f
        clamp()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitToWidth()
    }

    private fun clamp() {
        val cw = pageW * scale
        val ch = pageH * scale
        val margin = 24f * density
        tx = if (cw <= width) (width - cw) / 2f else tx.coerceIn(width - cw - margin, margin)
        ty = if (ch <= height) (height - ch) / 2f else ty.coerceIn(height - ch - margin, margin)
    }

    private fun toPageX(sx: Float) = (sx - tx) / scale
    private fun toPageY(sy: Float) = (sy - ty) / scale

    // ------------------------------------------------------------ Lukis

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.rgb(85, 85, 85))
        val b = bmp ?: return
        canvas.save()
        canvas.translate(tx, ty)
        canvas.scale(scale, scale)
        canvas.drawBitmap(b, null, RectF(0f, 0f, pageW, pageH), bmpPaint)

        val list = model.items.filter { it.page == pageIndex }
        for (it in list) {
            if (it is TextItem) {
                val c = it.cover
                if (c != null) fillRect(canvas, c, it.coverColor)
            } else if (it is ImageItem) {
                val c = it.cover
                if (c != null) fillRect(canvas, c, it.coverColor)
            }
        }
        for (it in list) drawItem(canvas, it)
        drawing?.let { drawItem(canvas, it) }
        selected?.let { drawSelection(canvas, it) }
        canvas.restore()
    }

    private fun fillRect(c: Canvas, r: RectF, color: Int) {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = color or (0xFF shl 24)
        c.drawRect(r, paint)
    }

    private fun drawItem(c: Canvas, item: Item) {
        when (item) {
            is TextItem -> {
                if (item.text.isEmpty()) return
                val p = Fonts.paint(context, item.family, item.bold, item.italic, item.size)
                p.color = item.color
                item.lines().forEachIndexed { i, line -> c.drawText(line, item.x, item.baseline(i), p) }
            }
            is ImageItem -> {
                if (item.hidden) return
                c.drawBitmap(item.bitmap, null, item.rect, bmpPaint)
            }
            is ShapeItem -> drawShape(c, item)
            is InkItem -> {
                if (item.pts.isEmpty()) return
                paint.reset()
                paint.isAntiAlias = true
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeWidth = item.width
                paint.color = item.color
                if (item.pts.size == 1) {
                    c.drawPoint(item.pts[0].x, item.pts[0].y, paint)
                } else {
                    val path = Path()
                    path.moveTo(item.pts[0].x, item.pts[0].y)
                    for (i in 1 until item.pts.size) path.lineTo(item.pts[i].x, item.pts[i].y)
                    c.drawPath(path, paint)
                }
            }
            is TableItem -> drawTable(c, item)
        }
    }

    private fun drawShape(c: Canvas, s: ShapeItem) {
        val b = s.bounds(context)
        if (s.fill != 0 && (s.kind == ShapeKind.RECT || s.kind == ShapeKind.ELLIPSE)) {
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.FILL
            paint.color = s.fill
            if (s.kind == ShapeKind.RECT) c.drawRect(b, paint) else c.drawOval(b, paint)
        }
        if (s.color != 0 && s.width > 0f) {
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = s.width
            paint.color = s.color
            when (s.kind) {
                ShapeKind.RECT -> c.drawRect(b, paint)
                ShapeKind.ELLIPSE -> c.drawOval(b, paint)
                ShapeKind.LINE -> c.drawLine(s.p1.x, s.p1.y, s.p2.x, s.p2.y, paint)
                ShapeKind.ARROW -> {
                    c.drawLine(s.p1.x, s.p1.y, s.p2.x, s.p2.y, paint)
                    val (h1, h2) = s.headPoints()
                    c.drawLine(s.p2.x, s.p2.y, h1.x, h1.y, paint)
                    c.drawLine(s.p2.x, s.p2.y, h2.x, h2.y, paint)
                }
            }
        }
    }

    private fun drawTable(c: Canvas, t: TableItem) {
        val r = t.rect
        val cw = r.width() / t.cols
        val rh = r.height() / t.rows
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.8f
        paint.color = t.lineColor
        for (i in 0..t.rows) c.drawLine(r.left, r.top + i * rh, r.right, r.top + i * rh, paint)
        for (j in 0..t.cols) c.drawLine(r.left + j * cw, r.top, r.left + j * cw, r.bottom, paint)
        val tp = Fonts.paint(context, t.family, false, false, t.size)
        tp.color = t.textColor
        for (i in 0 until t.rows) {
            for (j in 0 until t.cols) {
                val txt = t.cells[i][j]
                if (txt.isBlank()) continue
                c.save()
                c.clipRect(r.left + j * cw, r.top + i * rh, r.left + (j + 1) * cw, r.top + (i + 1) * rh)
                c.drawText(
                    txt, r.left + j * cw + 3f,
                    r.top + i * rh + (rh - t.size * 1.2f) / 2f + t.size * 0.95f, tp
                )
                c.restore()
            }
        }
    }

    private fun drawSelection(c: Canvas, item: Item) {
        if (item is TextItem && item.text.isEmpty()) return
        if (item is ImageItem && item.hidden) return
        val b = item.bounds(context)
        val inv = 1f / scale
        selPaint.reset()
        selPaint.isAntiAlias = true
        selPaint.style = Paint.Style.STROKE
        selPaint.strokeWidth = 1.5f * density * inv
        selPaint.color = Color.rgb(25, 118, 210)
        selPaint.pathEffect = DashPathEffect(floatArrayOf(6f * density * inv, 4f * density * inv), 0f)
        c.drawRect(b, selPaint)
        selPaint.pathEffect = null
        for (pt in corners(b)) {
            selPaint.style = Paint.Style.FILL
            selPaint.color = Color.WHITE
            c.drawCircle(pt.x, pt.y, 7f * density * inv, selPaint)
            selPaint.style = Paint.Style.STROKE
            selPaint.color = Color.rgb(25, 118, 210)
            c.drawCircle(pt.x, pt.y, 7f * density * inv, selPaint)
        }
    }

    private fun corners(b: RectF): List<PointF> =
        listOf(PointF(b.left, b.top), PointF(b.right, b.top), PointF(b.right, b.bottom), PointF(b.left, b.bottom))

    // ------------------------------------------------------------ Sentuhan

    private fun isDrawTool() = tool == Tool.PEN || tool == Tool.HIGHLIGHT || tool == Tool.SHAPE || tool == Tool.WHITEOUT

    private fun keepAspect(it: Item) = it is ImageItem || it is TextItem

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        if (e.pointerCount > 1 || scaleDetector.isInProgress) {
            if (mode != Mode.NONE) cancelGesture()
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> onDown(e.x, e.y)
            MotionEvent.ACTION_MOVE -> if (mode != Mode.NONE) onMove(e.x, e.y)
            MotionEvent.ACTION_UP -> {
                if (mode != Mode.NONE) onUp(e.x, e.y)
                mode = Mode.NONE
            }
            MotionEvent.ACTION_CANCEL -> cancelGesture()
        }
        return true
    }

    private fun cancelGesture() {
        drawing = null
        mode = Mode.NONE
        invalidate()
    }

    private fun onDown(x: Float, y: Float) {
        if (bmp == null) return
        downX = x; downY = y; lastX = x; lastY = y
        moved = false
        checkpointed = false
        hit = null
        val px = toPageX(x)
        val py = toPageY(y)

        if (isDrawTool()) {
            startDraw(px, py)
            mode = Mode.DRAW
            return
        }
        val sel = selected
        if (sel != null) {
            val hi = handleAt(sel, x, y)
            if (hi >= 0) {
                val b = sel.bounds(context)
                startB.set(b)
                val c = corners(b)[(hi + 2) % 4]
                anchor.set(c.x, c.y)
                mode = Mode.RESIZE
                return
            }
        }
        val h = hitItem(px, py)
        wasSelected = h != null && h === selected
        if (h != null) {
            if (h !== selected) select(h)
            hit = h
            mode = Mode.MOVE
        } else {
            mode = Mode.PAN
        }
    }

    private fun onMove(x: Float, y: Float) {
        val dx = x - lastX
        val dy = y - lastY
        if (!moved && hypot(x - downX, y - downY) > touchSlop) moved = true
        val px = toPageX(x)
        val py = toPageY(y)
        when (mode) {
            Mode.DRAW -> updateDraw(px, py)
            Mode.MOVE -> if (moved) {
                val it = hit
                if (it != null) {
                    if (!checkpointed) {
                        model.checkpoint()
                        checkpointed = true
                    }
                    it.move(dx / scale, dy / scale)
                    listener?.onModelChanged()
                }
            }
            Mode.RESIZE -> {
                if (!checkpointed) {
                    model.checkpoint()
                    checkpointed = true
                }
                resizeTo(px, py)
                listener?.onModelChanged()
            }
            Mode.PAN -> if (moved) {
                tx += dx
                ty += dy
                clamp()
            }
            Mode.NONE -> {}
        }
        lastX = x
        lastY = y
        invalidate()
    }

    private fun onUp(x: Float, y: Float) {
        val px = toPageX(x)
        val py = toPageY(y)
        when (mode) {
            Mode.DRAW -> finishDraw()
            Mode.MOVE -> if (!moved) {
                val it = hit
                if (it != null && wasSelected) listener?.onTapItem(it)
            }
            Mode.PAN -> if (!moved) tapEmpty(px, py)
            else -> {}
        }
        invalidate()
    }

    private fun tapEmpty(px: Float, py: Float) {
        val inf = info
        if (inf != null) {
            val run = inf.runs.firstOrNull { r ->
                val rc = RectF(r.rect)
                rc.inset(-3f, -3f)
                rc.contains(px, py) && !isCovered(r.rect.centerX(), r.rect.centerY())
            }
            if (run != null && tool != Tool.WHITEOUT) {
                select(null)
                listener?.onTapRun(run)
                return
            }
            if (tool == Tool.SELECT) {
                val img = inf.images.firstOrNull { it.contains(px, py) && !isCovered(it.centerX(), it.centerY()) }
                if (img != null) {
                    listener?.onTapImage(img)
                    return
                }
            }
        }
        if (tool == Tool.TEXT) {
            listener?.onTapText(px, py)
            return
        }
        select(null)
    }

    /** Sama ada titik ini sudah ditutup oleh item yang menggantikan teks/imej asal. */
    private fun isCovered(x: Float, y: Float): Boolean {
        for (it in model.items) {
            if (it.page != pageIndex) continue
            val c = when (it) {
                is TextItem -> it.cover
                is ImageItem -> it.cover
                else -> null
            }
            if (c != null && c.contains(x, y)) return true
        }
        return false
    }

    private fun hitItem(px: Float, py: Float): Item? {
        val slop = 10f * density / scale
        for (i in model.items.indices.reversed()) {
            val it = model.items[i]
            if (it.page != pageIndex) continue
            if (it is TextItem && it.text.isEmpty()) continue
            if (it is ImageItem && it.hidden) continue
            val b = RectF(it.bounds(context))
            b.inset(-slop, -slop)
            if (b.contains(px, py)) return it
        }
        return null
    }

    private fun handleAt(item: Item, sx: Float, sy: Float): Int {
        if (item is TextItem && item.text.isEmpty()) return -1
        if (item is ImageItem && item.hidden) return -1
        val cs = corners(item.bounds(context))
        val r = 24f * density
        for (i in cs.indices) {
            val hx = cs[i].x * scale + tx
            val hy = cs[i].y * scale + ty
            if (hypot(hx - sx, hy - sy) < r) return i
        }
        return -1
    }

    private fun resizeTo(px: Float, py: Float) {
        val it = selected ?: return
        val ax = anchor.x
        val ay = anchor.y
        var nl = min(ax, px)
        var nr = max(ax, px)
        var nt = min(ay, py)
        var nb = max(ay, py)
        if (keepAspect(it)) {
            val ow = max(startB.width(), 1f)
            val oh = max(startB.height(), 1f)
            val w = max(abs(px - ax), 6f)
            val h = w * oh / ow
            nl = if (px >= ax) ax else ax - w
            nr = nl + w
            nt = if (py >= ay) ay else ay - h
            nb = nt + h
        }
        if (nr - nl < 6f) nr = nl + 6f
        if (nb - nt < 6f) nb = nt + 6f
        it.setBounds(context, RectF(nl, nt, nr, nb))
    }

    // ------------------------------------------------------------ Lukisan baharu

    private fun startDraw(px: Float, py: Float) {
        drawing = when (tool) {
            Tool.PEN -> InkItem(pageIndex, mutableListOf(PointF(px, py)), penColor, penWidth)
            Tool.HIGHLIGHT -> ShapeItem(pageIndex, ShapeKind.RECT, PointF(px, py), PointF(px, py), 0, 0f, hlColor)
            Tool.WHITEOUT -> ShapeItem(pageIndex, ShapeKind.RECT, PointF(px, py), PointF(px, py), 0, 0f, Color.WHITE)
            else -> ShapeItem(pageIndex, shapeKind, PointF(px, py), PointF(px, py), penColor, penWidth, 0)
        }
    }

    private fun updateDraw(px: Float, py: Float) {
        when (val d = drawing) {
            is InkItem -> {
                val last = d.pts.last()
                if (hypot(px - last.x, py - last.y) * scale > 2f) d.pts.add(PointF(px, py))
            }
            is ShapeItem -> d.p2.set(px, py)
            else -> {}
        }
    }

    private fun finishDraw() {
        val d = drawing ?: return
        drawing = null
        val b = d.bounds(context)
        val ok = when (d) {
            is ShapeItem -> b.width() > 3f || b.height() > 3f
            else -> true
        }
        if (!ok) return
        if (d is ShapeItem && tool == Tool.WHITEOUT) {
            val bm = bmp
            if (bm != null) d.fill = ColorSampler.background(bm, b, ppp()) or (0xFF shl 24)
        }
        model.checkpoint()
        model.items.add(d)
        if (d is ShapeItem && tool == Tool.SHAPE) select(d)
        listener?.onModelChanged()
    }
}
