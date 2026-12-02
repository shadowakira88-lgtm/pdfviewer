package com.elena.pdfviewer

import android.content.Context
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.DrawObject
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.contentstream.operator.state.SetGraphicsStateParameters
import com.tom_roush.pdfbox.contentstream.operator.state.SetMatrix
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class TextRun(
    val rect: RectF,
    val text: String,
    val size: Float,
    val bold: Boolean,
    val italic: Boolean,
    val family: Int
)

class PageInfo(
    val width: Float,
    val height: Float,
    val runs: List<TextRun>,
    val images: List<RectF>
)

/** Peta antara koordinat paparan (kiri atas, titik) dan ruang pengguna PDF. */
class PageXform(
    val rot: Int,
    val cx0: Float,
    val cy0: Float,
    val cw: Float,
    val ch: Float
) {
    val dispW: Float = if (rot == 90 || rot == 270) ch else cw
    val dispH: Float = if (rot == 90 || rot == 270) cw else ch

    /** Arah garis asas teks dalam ruang pengguna. */
    val ax: Float = when (rot) {
        90 -> 0f
        180 -> -1f
        270 -> 0f
        else -> 1f
    }
    val ay: Float = when (rot) {
        90 -> 1f
        270 -> -1f
        else -> 0f
    }

    fun toUser(dx: Float, dy: Float): Pair<Float, Float> {
        val u: Float
        val v: Float
        when (rot) {
            90 -> { u = dy; v = dx }
            180 -> { u = cw - dx; v = dy }
            270 -> { u = cw - dy; v = ch - dx }
            else -> { u = dx; v = ch - dy }
        }
        return (cx0 + u) to (cy0 + v)
    }

    fun toDisplay(ux: Float, uy: Float): Pair<Float, Float> {
        val u = ux - cx0
        val v = uy - cy0
        return when (rot) {
            90 -> v to u
            180 -> (cw - u) to v
            270 -> (ch - v) to (cw - u)
            else -> u to (ch - v)
        }
    }
}

class PdfEngine(private val ctx: Context) {

    private var doc: PDDocument? = null

    fun open(file: File) {
        close()
        doc = PDDocument.load(file)
    }

    fun close() {
        try {
            doc?.close()
        } catch (_: Exception) {
        }
        doc = null
    }

    private fun xform(page: PDPage): PageXform {
        val box = page.cropBox
        val rot = ((page.rotation % 360) + 360) % 360
        val r = when {
            rot >= 315 || rot < 45 -> 0
            rot < 135 -> 90
            rot < 225 -> 180
            else -> 270
        }
        return PageXform(r, box.lowerLeftX, box.lowerLeftY, box.width, box.height)
    }

    // ---------------------------------------------------------------- Analisis

    fun analyze(index: Int): PageInfo {
        val d = doc ?: throw IllegalStateException("PDF not open")
        val page = d.getPage(index)
        val xf = xform(page)
        val runs: List<TextRun> = try {
            val st = RunCollector(xf)
            st.startPage = index + 1
            st.endPage = index + 1
            st.getText(d)
            st.runs
        } catch (e: Exception) {
            emptyList()
        }
        val imgs: List<RectF> = try {
            val f = ImageFinder(xf)
            f.processPage(page)
            f.boxes
        } catch (e: Exception) {
            emptyList()
        }
        return PageInfo(xf.dispW, xf.dispH, runs, imgs)
    }

    private class RunCollector(val xf: PageXform) : PDFTextStripper() {
        val runs = ArrayList<TextRun>()

        init {
            sortByPosition = true
        }

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            var cur = ArrayList<TextPosition>()
            var curX = ArrayList<Float>()
            var curB = ArrayList<Float>()
            var prevEnd = 0f
            var prevBase = 0f
            var prevSize = 1f

            fun flush() {
                if (cur.isNotEmpty()) addRun(cur, curX, curB)
                cur = ArrayList()
                curX = ArrayList()
                curB = ArrayList()
            }

            for (tp in textPositions) {
                val m = tp.textMatrix
                val (dx, dy) = xf.toDisplay(m.translateX, m.translateY)
                val w = tp.widthDirAdj
                val sz = if (tp.fontSizeInPt > 0.5f) tp.fontSizeInPt else 10f
                if (cur.isNotEmpty()) {
                    val gap = dx - prevEnd
                    if (abs(dy - prevBase) > 0.5f * prevSize || gap > 0.9f * prevSize || gap < -1.5f * prevSize) {
                        flush()
                    }
                }
                cur.add(tp)
                curX.add(dx)
                curB.add(dy)
                prevEnd = dx + w
                prevBase = dy
                prevSize = sz
            }
            flush()
        }

        private fun addRun(ps: List<TextPosition>, xs: List<Float>, bs: List<Float>) {
            val sb = StringBuilder()
            var left = xs[0]
            var right = xs[0]
            var size = 0f
            var prevEnd = xs[0]
            for (i in ps.indices) {
                val tp = ps[i]
                val gap = xs[i] - prevEnd
                val u = tp.unicode ?: ""
                if (i > 0 && gap > 0.12f * max(1f, tp.fontSizeInPt) && !sb.endsWith(" ") && !u.startsWith(" ")) {
                    sb.append(' ')
                }
                sb.append(u)
                right = max(right, xs[i] + tp.widthDirAdj)
                size = max(size, tp.fontSizeInPt)
                prevEnd = xs[i] + tp.widthDirAdj
                if (xs[i] < left) left = xs[i]
            }
            val text = sb.toString().trimEnd()
            if (text.isBlank()) return
            if (size < 1f) size = 10f
            val base = bs[0]
            val fname = (ps[0].font?.name ?: "").lowercase()
            val bold = fname.contains("bold") || fname.contains("black") || fname.contains("heavy")
            val italic = fname.contains("italic") || fname.contains("oblique")
            val family = when {
                fname.contains("courier") || fname.contains("mono") || fname.contains("consol") -> 2
                fname.contains("times") || fname.contains("serif") && !fname.contains("sans") ||
                    fname.contains("georgia") || fname.contains("garamond") ||
                    fname.contains("palatino") || fname.contains("minion") || fname.contains("cambria") -> 1
                else -> 0
            }
            val rect = RectF(left, base - size * 0.95f, max(right, left + 1f), base + size * 0.25f)
            runs.add(TextRun(rect, text, size, bold, italic, family))
        }
    }

    private class ImageFinder(val xf: PageXform) : PDFStreamEngine() {
        val boxes = ArrayList<RectF>()

        init {
            addOperator(Concatenate())
            addOperator(DrawObject())
            addOperator(SetGraphicsStateParameters())
            addOperator(Save())
            addOperator(Restore())
            addOperator(SetMatrix())
        }

        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            if ("Do" == operator.name) {
                val objName = operands[0] as COSName
                val xobj = resources.getXObject(objName)
                if (xobj is PDImageXObject) {
                    val m = graphicsState.currentTransformationMatrix
                    val a = m.getValue(0, 0)
                    val b = m.getValue(0, 1)
                    val c = m.getValue(1, 0)
                    val d = m.getValue(1, 1)
                    val e = m.getValue(2, 0)
                    val f = m.getValue(2, 1)
                    val xsU = floatArrayOf(e, a + e, c + e, a + c + e)
                    val ysU = floatArrayOf(f, b + f, d + f, b + d + f)
                    var l = Float.MAX_VALUE
                    var t = Float.MAX_VALUE
                    var r = -Float.MAX_VALUE
                    var bt = -Float.MAX_VALUE
                    for (i in 0 until 4) {
                        val (dx, dy) = xf.toDisplay(xsU[i], ysU[i])
                        l = minOf(l, dx); r = maxOf(r, dx)
                        t = minOf(t, dy); bt = maxOf(bt, dy)
                    }
                    if (r - l > 4f && bt - t > 4f) boxes.add(RectF(l, t, r, bt))
                } else if (xobj is PDFormXObject) {
                    showForm(xobj)
                }
            } else {
                super.processOperator(operator, operands)
            }
        }
    }

    // ---------------------------------------------------------------- Terapkan suntingan

    private fun loadFont(d: PDDocument, cache: HashMap<String, PDFont>, family: Int, bold: Boolean, italic: Boolean): PDFont {
        val path = Fonts.assetPath(family, bold, italic)
        return cache.getOrPut(path) {
            ctx.assets.open(path).use { PDType0Font.load(d, it) }
        }
    }

    private fun safe(font: PDFont, s: String): String {
        val sb = StringBuilder()
        for (ch in s) {
            if (ch == '\t') {
                sb.append("    ")
                continue
            }
            try {
                font.encode(ch.toString())
                sb.append(ch)
            } catch (e: Exception) {
                sb.append('?')
            }
        }
        return sb.toString()
    }

    private fun poly(cs: PDPageContentStream, xf: PageXform, pts: List<PointF>) {
        for (i in pts.indices) {
            val (ux, uy) = xf.toUser(pts[i].x, pts[i].y)
            if (i == 0) cs.moveTo(ux, uy) else cs.lineTo(ux, uy)
        }
    }

    private fun rectPts(r: RectF): List<PointF> = listOf(
        PointF(r.left, r.top), PointF(r.right, r.top), PointF(r.right, r.bottom), PointF(r.left, r.bottom)
    )

    private fun setFill(cs: PDPageContentStream, argb: Int) {
        cs.setNonStrokingColor(Color.red(argb), Color.green(argb), Color.blue(argb))
        val a = Color.alpha(argb)
        if (a < 255) {
            val gs = PDExtendedGraphicsState()
            gs.setNonStrokingAlphaConstant(a / 255f)
            cs.setGraphicsStateParameters(gs)
        }
    }

    private fun setStroke(cs: PDPageContentStream, argb: Int, width: Float) {
        cs.setStrokingColor(Color.red(argb), Color.green(argb), Color.blue(argb))
        cs.setLineWidth(width)
        cs.setLineCapStyle(1)
        cs.setLineJoinStyle(1)
        val a = Color.alpha(argb)
        if (a < 255) {
            val gs = PDExtendedGraphicsState()
            gs.setStrokingAlphaConstant(a / 255f)
            cs.setGraphicsStateParameters(gs)
        }
    }

    private fun fillRect(cs: PDPageContentStream, xf: PageXform, r: RectF, argb: Int) {
        cs.saveGraphicsState()
        setFill(cs, argb or (0xFF shl 24))
        poly(cs, xf, rectPts(r))
        cs.closePath()
        cs.fill()
        cs.restoreGraphicsState()
    }

    private fun ellipsePts(r: RectF): List<PointF> {
        val cx = r.centerX()
        val cy = r.centerY()
        val rx = r.width() / 2f
        val ry = r.height() / 2f
        return (0 until 72).map {
            val t = 2.0 * Math.PI * it / 72.0
            PointF(cx + rx * cos(t).toFloat(), cy + ry * sin(t).toFloat())
        }
    }

    fun applyEdits(src: File, dst: File, items: List<Item>) {
        if (items.isEmpty()) {
            src.copyTo(dst, overwrite = true)
            return
        }
        val d = PDDocument.load(src)
        try {
            val fonts = HashMap<String, PDFont>()
            val byPage = items.groupBy { it.page }
            for ((pi, list) in byPage) {
                if (pi < 0 || pi >= d.numberOfPages) continue
                val page = d.getPage(pi)
                val xf = xform(page)
                val cs = PDPageContentStream(d, page, PDPageContentStream.AppendMode.APPEND, true, true)
                try {
                    for (item in list) {
                        if (item is TextItem) {
                            val c = item.cover
                            if (c != null) fillRect(cs, xf, c, item.coverColor)
                        } else if (item is ImageItem) {
                            val c = item.cover
                            if (c != null) fillRect(cs, xf, c, item.coverColor)
                        }
                    }
                    for (item in list) {
                        cs.saveGraphicsState()
                        try {
                            drawItem(d, cs, xf, fonts, item)
                        } finally {
                            cs.restoreGraphicsState()
                        }
                    }
                } finally {
                    cs.close()
                }
            }
            d.save(dst)
        } finally {
            d.close()
        }
    }

    private fun drawItem(d: PDDocument, cs: PDPageContentStream, xf: PageXform, fonts: HashMap<String, PDFont>, item: Item) {
        when (item) {
            is TextItem -> drawText(d, cs, xf, fonts, item.family, item.bold, item.italic, item.size, item.color, item.x, item.y, item.text)
            is ImageItem -> {
                if (item.hidden) return
                val img: PDImageXObject = if (item.photo) {
                    JPEGFactory.createFromImage(d, item.bitmap, 0.88f)
                } else {
                    LosslessFactory.createFromImage(d, item.bitmap)
                }
                val r = item.rect
                val w = r.width()
                val h = r.height()
                val (ex, ey) = xf.toUser(r.left, r.bottom)
                cs.drawImage(img, Matrix(xf.ax * w, xf.ay * w, -xf.ay * h, xf.ax * h, ex, ey))
            }
            is ShapeItem -> drawShape(cs, xf, item)
            is InkItem -> {
                if (item.pts.isEmpty()) return
                setStroke(cs, item.color, item.width)
                if (item.pts.size == 1) {
                    val p = item.pts[0]
                    poly(cs, xf, listOf(p, PointF(p.x + 0.01f, p.y)))
                } else {
                    poly(cs, xf, item.pts)
                }
                cs.stroke()
            }
            is TableItem -> drawTable(d, cs, xf, fonts, item)
        }
    }

    private fun drawText(
        d: PDDocument, cs: PDPageContentStream, xf: PageXform, fonts: HashMap<String, PDFont>,
        family: Int, bold: Boolean, italic: Boolean, size: Float, color: Int, x: Float, y: Float, text: String
    ) {
        if (text.isBlank()) return
        val font = loadFont(d, fonts, family, bold, italic)
        val lh = size * 1.2f
        text.split("\n").forEachIndexed { i, line ->
            if (line.isEmpty()) return@forEachIndexed
            val (ux, uy) = xf.toUser(x, y + size * 0.95f + i * lh)
            cs.beginText()
            cs.setFont(font, size)
            cs.setNonStrokingColor(Color.red(color), Color.green(color), Color.blue(color))
            cs.setTextMatrix(Matrix(xf.ax, xf.ay, -xf.ay, xf.ax, ux, uy))
            cs.showText(safe(font, line))
            cs.endText()
        }
    }

    private fun drawShape(cs: PDPageContentStream, xf: PageXform, s: ShapeItem) {
        val b = s.bounds(ctx)
        val hasFill = s.fill != 0 && (s.kind == ShapeKind.RECT || s.kind == ShapeKind.ELLIPSE)
        val hasStroke = s.color != 0 && s.width > 0f
        when (s.kind) {
            ShapeKind.RECT, ShapeKind.ELLIPSE -> {
                if (!hasFill && !hasStroke) return
                if (hasFill) setFill(cs, s.fill)
                if (hasStroke) setStroke(cs, s.color, s.width)
                val pts = if (s.kind == ShapeKind.RECT) rectPts(b) else ellipsePts(b)
                poly(cs, xf, pts)
                cs.closePath()
                when {
                    hasFill && hasStroke -> cs.fillAndStroke()
                    hasFill -> cs.fill()
                    else -> cs.stroke()
                }
            }
            ShapeKind.LINE -> {
                if (!hasStroke) return
                setStroke(cs, s.color, s.width)
                poly(cs, xf, listOf(s.p1, s.p2))
                cs.stroke()
            }
            ShapeKind.ARROW -> {
                if (!hasStroke) return
                setStroke(cs, s.color, s.width)
                val (h1, h2) = s.headPoints()
                poly(cs, xf, listOf(s.p1, s.p2))
                cs.stroke()
                poly(cs, xf, listOf(h1, s.p2, h2))
                cs.stroke()
            }
        }
    }

    private fun drawTable(d: PDDocument, cs: PDPageContentStream, xf: PageXform, fonts: HashMap<String, PDFont>, t: TableItem) {
        val r = t.rect
        val cw = r.width() / t.cols
        val rh = r.height() / t.rows
        setStroke(cs, t.lineColor, 0.8f)
        for (i in 0..t.rows) {
            val y = r.top + i * rh
            poly(cs, xf, listOf(PointF(r.left, y), PointF(r.right, y)))
            cs.stroke()
        }
        for (j in 0..t.cols) {
            val x = r.left + j * cw
            poly(cs, xf, listOf(PointF(x, r.top), PointF(x, r.bottom)))
            cs.stroke()
        }
        for (i in 0 until t.rows) {
            for (j in 0 until t.cols) {
                val txt = t.cells[i][j]
                if (txt.isBlank()) continue
                val cell = RectF(r.left + j * cw, r.top + i * rh, r.left + (j + 1) * cw, r.top + (i + 1) * rh)
                cs.saveGraphicsState()
                poly(cs, xf, rectPts(cell))
                cs.closePath()
                cs.clip()
                drawText(
                    d, cs, xf, fonts, t.family, false, false, t.size, t.textColor,
                    cell.left + 3f, cell.top + (rh - t.size * 1.2f) / 2f, txt
                )
                cs.restoreGraphicsState()
            }
        }
    }

    // ---------------------------------------------------------------- Operasi halaman

    fun deletePage(src: File, dst: File, index: Int) {
        val d = PDDocument.load(src)
        try {
            if (d.numberOfPages <= 1) throw IllegalStateException("Cannot delete the only page")
            d.removePage(index)
            d.save(dst)
        } finally {
            d.close()
        }
    }

    fun rotatePage(src: File, dst: File, index: Int) {
        val d = PDDocument.load(src)
        try {
            val p = d.getPage(index)
            p.rotation = (p.rotation + 90) % 360
            d.save(dst)
        } finally {
            d.close()
        }
    }

    fun insertBlankAfter(src: File, dst: File, index: Int) {
        val d = PDDocument.load(src)
        try {
            val ref = d.getPage(index)
            val xf = xform(ref)
            val p = PDPage(PDRectangle(xf.dispW, xf.dispH))
            d.pages.insertAfter(p, ref)
            d.save(dst)
        } finally {
            d.close()
        }
    }

    fun movePage(src: File, dst: File, index: Int, delta: Int) {
        val d = PDDocument.load(src)
        try {
            val target = index + delta
            if (target < 0 || target >= d.numberOfPages) throw IllegalStateException("Cannot move further")
            val page = d.getPage(index)
            d.removePage(index)
            if (delta < 0) d.pages.insertBefore(page, d.getPage(target)) else d.pages.insertAfter(page, d.getPage(target - 1))
            d.save(dst)
        } finally {
            d.close()
        }
    }

    fun merge(src: File, other: File, dst: File) {
        val d = PDDocument.load(src)
        val o = PDDocument.load(other)
        try {
            PDFMergerUtility().appendDocument(d, o)
            d.save(dst)
        } finally {
            o.close()
            d.close()
        }
    }
}
