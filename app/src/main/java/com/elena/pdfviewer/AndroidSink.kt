package com.elena.pdfviewer

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import com.elena.pdfviewer.conv.PageSink

/** Sasaran lukisan penukar Office pada Android: PdfDocument. */
class AndroidSink(private val ctx: Context, private val cacheImages: Boolean = false) : PageSink {
    /** Kawasan boleh diketuk (pt) bagi suntingan terus. */
    class Hit(val page: Int, val id: Long, val x: Float, val y: Float, val w: Float, val h: Float, val size: Float)

    val hits = ArrayList<Hit>()
    val pageSizes = ArrayList<FloatArray>()

    override fun hit(id: Long, x: Float, y: Float, w: Float, h: Float, size: Float) {
        if (n > 0) hits.add(Hit(n - 1, id, x, y, w, h, size))
    }

    val doc = PdfDocument()
    private var page: PdfDocument.Page? = null
    private var canvas: Canvas? = null
    private var n = 0
    private val paints = HashMap<String, Paint>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var pageW = 0f

    val pageCount get() = n

    private fun textPaint(size: Float, bold: Boolean, italic: Boolean, family: Int): Paint {
        val key = "$size|$bold|$italic|$family"
        return paints.getOrPut(key) { Fonts.paint(ctx, family, bold, italic, size) }
    }

    override fun newPage(w: Float, h: Float) {
        finish()
        n++
        pageSizes.add(floatArrayOf(w.toInt().coerceAtLeast(1).toFloat(), h.toInt().coerceAtLeast(1).toFloat()))
        pageW = w
        val info = PdfDocument.PageInfo.Builder(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1), n).create()
        page = doc.startPage(info)
        canvas = page!!.canvas
    }

    fun finish() {
        page?.let { doc.finishPage(it) }
        page = null
        canvas = null
    }

    override fun measure(s: String, size: Float, bold: Boolean, italic: Boolean, family: Int): Float =
        textPaint(size, bold, italic, family).measureText(s)

    override fun text(
        s: String, x: Float, baseline: Float, size: Float, bold: Boolean, italic: Boolean,
        family: Int, argb: Int, underline: Boolean, strike: Boolean
    ) {
        val c = canvas ?: return
        val p = textPaint(size, bold, italic, family)
        p.color = argb
        c.drawText(s, x, baseline, p)
        if (underline || strike) {
            val w = p.measureText(s)
            stroke.color = argb
            stroke.strokeWidth = (size * 0.05f).coerceAtLeast(0.5f)
            if (underline) c.drawLine(x, baseline + size * 0.12f, x + w, baseline + size * 0.12f, stroke)
            if (strike) c.drawLine(x, baseline - size * 0.3f, x + w, baseline - size * 0.3f, stroke)
        }
    }

    override fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float, argb: Int) {
        val c = canvas ?: return
        stroke.color = argb
        stroke.strokeWidth = width
        c.drawLine(x1, y1, x2, y2, stroke)
    }

    override fun rect(x: Float, y: Float, w: Float, h: Float, fillArgb: Int, strokeArgb: Int, strokeWidth: Float) {
        val c = canvas ?: return
        if ((fillArgb ushr 24) != 0) {
            fill.color = fillArgb
            c.drawRect(x, y, x + w, y + h, fill)
        }
        if ((strokeArgb ushr 24) != 0) {
            stroke.color = strokeArgb
            stroke.strokeWidth = strokeWidth
            c.drawRect(x, y, x + w, y + h, stroke)
        }
    }

    override fun ellipse(x: Float, y: Float, w: Float, h: Float, fillArgb: Int, strokeArgb: Int, strokeWidth: Float) {
        val c = canvas ?: return
        val r = RectF(x, y, x + w, y + h)
        if ((fillArgb ushr 24) != 0) {
            fill.color = fillArgb
            c.drawOval(r, fill)
        }
        if ((strokeArgb ushr 24) != 0) {
            stroke.color = strokeArgb
            stroke.strokeWidth = strokeWidth
            c.drawOval(r, stroke)
        }
    }

    override fun image(data: ByteArray, x: Float, y: Float, w: Float, h: Float) {
        val c = canvas ?: return
        try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, o)
            var sample = 1
            // 2x daripada saiz sasaran sudah memadai untuk PDF
            while (o.outWidth / (sample * 2) > w * 3 && o.outWidth / (sample * 2) > 400) sample *= 2
            val key = System.identityHashCode(data) * 31 + sample
            var bmp = if (cacheImages) imgCache.get(key) else null
            if (bmp == null) {
                bmp = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: return
                if (cacheImages) imgCache.put(key, bmp)
            }
            c.drawBitmap(bmp, null, RectF(x, y, x + w, y + h), bmpPaint)
            if (!cacheImages) bmp.recycle()
        } catch (_: Throwable) {
        }
    }

    override fun imageSize(data: ByteArray): FloatArray? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        return if (o.outWidth > 0) floatArrayOf(o.outWidth.toFloat(), o.outHeight.toFloat()) else null
    }

    override fun clip(x: Float, y: Float, w: Float, h: Float) {
        val c = canvas ?: return
        c.save()
        c.clipRect(x, y, x + w, y + h)
    }

    override fun unclip() {
        canvas?.restore()
    }

    companion object {
        /** Cache imej yang sudah dinyahkod: tukar semula selepas setiap suntingan jadi pantas. */
        private val imgCache = object : android.util.LruCache<Int, android.graphics.Bitmap>(
            (Runtime.getRuntime().maxMemory() / 8).toInt()
        ) {
            override fun sizeOf(key: Int, value: android.graphics.Bitmap): Int = value.byteCount
        }

        fun clearImageCache() = imgCache.evictAll()
    }
}
