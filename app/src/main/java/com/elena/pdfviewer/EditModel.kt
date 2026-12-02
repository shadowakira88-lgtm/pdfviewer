package com.elena.pdfviewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class Tool { SELECT, TEXT, PEN, HIGHLIGHT, SHAPE, WHITEOUT }
enum class ShapeKind { RECT, ELLIPSE, LINE, ARROW }

/**
 * Semua koordinat dalam "titik halaman" (1/72 inci), asal di penjuru kiri atas halaman
 * seperti yang dipaparkan (sudah mengambil kira putaran halaman).
 */
abstract class Item(var page: Int) {
    abstract fun bounds(ctx: Context): RectF
    abstract fun setBounds(ctx: Context, r: RectF)
    abstract fun move(dx: Float, dy: Float)
    abstract fun copy(): Item
}

private fun remap(p: PointF, old: RectF, nw: RectF) {
    val ow = if (old.width() < 0.01f) 1f else old.width()
    val oh = if (old.height() < 0.01f) 1f else old.height()
    p.x = nw.left + (p.x - old.left) / ow * nw.width()
    p.y = nw.top + (p.y - old.top) / oh * nw.height()
}

class TextItem(
    page: Int,
    var x: Float,
    var y: Float,
    var text: String,
    var size: Float,
    var color: Int,
    var bold: Boolean,
    var italic: Boolean,
    var family: Int,
    /** Kawasan teks asal yang perlu ditutup (null jika teks baharu). */
    var cover: RectF?,
    var coverColor: Int
) : Item(page) {

    val lineHeight: Float get() = size * 1.2f

    fun baseline(i: Int): Float = y + size * 0.95f + i * lineHeight

    fun lines(): List<String> = text.split("\n")

    fun textWidth(ctx: Context): Float {
        val p = Fonts.paint(ctx, family, bold, italic, size)
        var w = 0f
        for (l in lines()) w = max(w, p.measureText(l))
        return w
    }

    override fun bounds(ctx: Context): RectF {
        val w = max(textWidth(ctx), size * 0.6f)
        return RectF(x, y, x + w, y + lines().size * lineHeight)
    }

    override fun setBounds(ctx: Context, r: RectF) {
        val old = bounds(ctx)
        val k = if (old.height() < 0.01f) 1f else r.height() / old.height()
        size = (size * k).coerceIn(4f, 300f)
        x = r.left
        y = r.top
    }

    override fun move(dx: Float, dy: Float) {
        x += dx
        y += dy
    }

    override fun copy(): Item =
        TextItem(page, x, y, text, size, color, bold, italic, family, cover?.let { RectF(it) }, coverColor)
}

class ImageItem(
    page: Int,
    var rect: RectF,
    var bitmap: Bitmap,
    var cover: RectF?,
    var coverColor: Int,
    var photo: Boolean
) : Item(page) {
    var hidden = false
    var replaced = false

    /** Imej asal yang belum diubah: tidak perlu ditulis semula ke PDF. */
    fun untouched(): Boolean {
        val c = cover ?: return false
        return !hidden && !replaced &&
            abs(c.left - rect.left) < 0.01f && abs(c.top - rect.top) < 0.01f &&
            abs(c.right - rect.right) < 0.01f && abs(c.bottom - rect.bottom) < 0.01f
    }

    override fun bounds(ctx: Context): RectF = RectF(rect)
    override fun setBounds(ctx: Context, r: RectF) {
        rect.set(r)
    }

    override fun move(dx: Float, dy: Float) {
        rect.offset(dx, dy)
    }

    override fun copy(): Item {
        val c = ImageItem(page, RectF(rect), bitmap, cover?.let { RectF(it) }, coverColor, photo)
        c.hidden = hidden
        c.replaced = replaced
        return c
    }
}

class ShapeItem(
    page: Int,
    var kind: ShapeKind,
    var p1: PointF,
    var p2: PointF,
    /** Warna garisan (ARGB). 0 = tiada. */
    var color: Int,
    var width: Float,
    /** Warna isian (ARGB). 0 = tiada. */
    var fill: Int
) : Item(page) {

    override fun bounds(ctx: Context): RectF =
        RectF(min(p1.x, p2.x), min(p1.y, p2.y), max(p1.x, p2.x), max(p1.y, p2.y))

    override fun setBounds(ctx: Context, r: RectF) {
        val old = bounds(ctx)
        remap(p1, old, r)
        remap(p2, old, r)
    }

    override fun move(dx: Float, dy: Float) {
        p1.offset(dx, dy)
        p2.offset(dx, dy)
    }

    override fun copy(): Item = ShapeItem(page, kind, PointF(p1.x, p1.y), PointF(p2.x, p2.y), color, width, fill)

    /** Dua titik hujung kepala anak panah. */
    fun headPoints(): Pair<PointF, PointF> {
        val ang = atan2((p2.y - p1.y).toDouble(), (p2.x - p1.x).toDouble())
        val len = max(8f, width * 4f)
        val a1 = ang + Math.PI - 0.45
        val a2 = ang + Math.PI + 0.45
        return PointF(p2.x + len * cos(a1).toFloat(), p2.y + len * sin(a1).toFloat()) to
            PointF(p2.x + len * cos(a2).toFloat(), p2.y + len * sin(a2).toFloat())
    }
}

class InkItem(
    page: Int,
    val pts: MutableList<PointF>,
    var color: Int,
    var width: Float
) : Item(page) {

    override fun bounds(ctx: Context): RectF {
        var l = Float.MAX_VALUE
        var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE
        var b = -Float.MAX_VALUE
        for (p in pts) {
            l = min(l, p.x); t = min(t, p.y); r = max(r, p.x); b = max(b, p.y)
        }
        if (pts.isEmpty()) return RectF()
        return RectF(l, t, r, b)
    }

    override fun setBounds(ctx: Context, r: RectF) {
        val old = bounds(ctx)
        for (p in pts) remap(p, old, r)
    }

    override fun move(dx: Float, dy: Float) {
        for (p in pts) p.offset(dx, dy)
    }

    override fun copy(): Item = InkItem(page, pts.map { PointF(it.x, it.y) }.toMutableList(), color, width)
}

class TableItem(
    page: Int,
    var rect: RectF,
    var rows: Int,
    var cols: Int,
    var cells: Array<Array<String>>,
    var size: Float,
    var lineColor: Int,
    var textColor: Int,
    var family: Int = 0
) : Item(page) {

    override fun bounds(ctx: Context): RectF = RectF(rect)
    override fun setBounds(ctx: Context, r: RectF) {
        rect.set(r)
    }

    override fun move(dx: Float, dy: Float) {
        rect.offset(dx, dy)
    }

    override fun copy(): Item = TableItem(
        page, RectF(rect), rows, cols,
        Array(rows) { r -> Array(cols) { c -> cells[r][c] } },
        size, lineColor, textColor, family
    )

    fun resize(newRows: Int, newCols: Int) {
        val old = cells
        val or = rows
        val oc = cols
        cells = Array(newRows) { r -> Array(newCols) { c -> if (r < or && c < oc) old[r][c] else "" } }
        rows = newRows
        cols = newCols
    }
}

/** Senarai suntingan tertunda + sejarah undo/redo (salinan penuh setiap kali). */
class EditModel {
    val items = ArrayList<Item>()
    private val undoStack = ArrayList<List<Item>>()
    private val redoStack = ArrayList<List<Item>>()

    private fun snapshot(): List<Item> = items.map { it.copy() }

    /** Panggil SEBELUM mengubah apa-apa. */
    fun checkpoint() {
        undoStack.add(snapshot())
        if (undoStack.size > 60) undoStack.removeAt(0)
        redoStack.clear()
    }

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        redoStack.add(snapshot())
        val prev = undoStack.removeAt(undoStack.size - 1)
        items.clear()
        items.addAll(prev)
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        undoStack.add(snapshot())
        val next = redoStack.removeAt(redoStack.size - 1)
        items.clear()
        items.addAll(next)
        return true
    }

    fun clear() {
        items.clear()
        undoStack.clear()
        redoStack.clear()
    }

    /** Item yang benar-benar perlu ditulis ke PDF. */
    fun effective(): List<Item> = items.filter { !(it is ImageItem && it.untouched()) }
}

/** Ambil warna latar dan warna teks dari bitmap halaman yang telah dirender. */
object ColorSampler {
    private fun channelMedian(vals: IntArray, n: Int, shift: Int): Int {
        val a = IntArray(n) { (vals[it] shr shift) and 0xFF }
        a.sort()
        return a[n / 2]
    }

    /** Warna sekeliling kawasan [r] (titik halaman); [ppp] = piksel per titik. */
    fun background(bmp: Bitmap, r: RectF, ppp: Float): Int {
        val l = (r.left * ppp).toInt()
        val t = (r.top * ppp).toInt()
        val rr = (r.right * ppp).toInt()
        val b = (r.bottom * ppp).toInt()
        val pad = 3
        val xs = ArrayList<Int>()
        val ys = ArrayList<Int>()
        val stepX = max(1, (rr - l) / 30)
        val stepY = max(1, (b - t) / 30)
        var x = l
        while (x <= rr) {
            xs.add(x); ys.add(t - pad)
            xs.add(x); ys.add(b + pad)
            x += stepX
        }
        var y = t
        while (y <= b) {
            xs.add(l - pad); ys.add(y)
            xs.add(rr + pad); ys.add(y)
            y += stepY
        }
        val vals = IntArray(xs.size)
        var n = 0
        for (i in xs.indices) {
            val px = xs[i].coerceIn(0, bmp.width - 1)
            val py = ys[i].coerceIn(0, bmp.height - 1)
            vals[n++] = bmp.getPixel(px, py)
        }
        if (n == 0) return Color.WHITE
        return Color.rgb(channelMedian(vals, n, 16), channelMedian(vals, n, 8), channelMedian(vals, n, 0))
    }

    private fun dist(a: Int, b: Int): Int =
        abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))

    /** Warna piksel dalam kawasan yang paling berbeza dari latar = warna teks. */
    fun text(bmp: Bitmap, r: RectF, ppp: Float, bg: Int): Int {
        val l = (r.left * ppp).toInt().coerceIn(0, bmp.width - 1)
        val t = (r.top * ppp).toInt().coerceIn(0, bmp.height - 1)
        val rr = (r.right * ppp).toInt().coerceIn(l, bmp.width - 1)
        val b = (r.bottom * ppp).toInt().coerceIn(t, bmp.height - 1)
        val stepX = max(1, (rr - l) / 40)
        val stepY = max(1, (b - t) / 40)
        var best = bg
        var bestD = -1
        var y = t
        while (y <= b) {
            var x = l
            while (x <= rr) {
                val c = bmp.getPixel(x, y)
                val d = dist(c, bg)
                if (d > bestD) {
                    bestD = d
                    best = c
                }
                x += stepX
            }
            y += stepY
        }
        if (bestD < 90) {
            val lum = (Color.red(bg) * 299 + Color.green(bg) * 587 + Color.blue(bg) * 114) / 1000
            return if (lum > 128) Color.BLACK else Color.WHITE
        }
        return Color.rgb(Color.red(best), Color.green(best), Color.blue(best))
    }
}
