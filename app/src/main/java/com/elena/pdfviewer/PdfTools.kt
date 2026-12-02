package com.elena.pdfviewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.elena.pdfviewer.conv.PdfModel
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDOutputIntent
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/** Operasi PDF untuk menu Organize / Convert (berasaskan PDFBox dan PdfRenderer). */
object PdfTools {

    fun pageCount(file: File): Int {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            val r = PdfRenderer(pfd)
            try {
                return r.pageCount
            } finally {
                r.close()
            }
        } finally {
            pfd.close()
        }
    }

    /** entries: [indeks asal, putaran tambahan darjah]. Menghasilkan dokumen baharu mengikut susunan itu. */
    fun rebuild(src: File, dst: File, entries: List<IntArray>) {
        val s = PDDocument.load(src)
        val d = PDDocument()
        try {
            for (e in entries) {
                val p = s.getPage(e[0])
                val rotation = p.rotation
                val imp = d.importPage(p)
                imp.rotation = (((rotation + e[1]) % 360) + 360) % 360
            }
            d.save(dst)
        } finally {
            d.close()
            s.close()
        }
    }

    fun mergeAll(files: List<File>, dst: File) {
        val first = PDDocument.load(files[0])
        try {
            val m = PDFMergerUtility()
            for (i in 1 until files.size) {
                val o = PDDocument.load(files[i])
                try {
                    m.appendDocument(first, o)
                } finally {
                    o.close()
                }
            }
            first.save(dst)
        } finally {
            first.close()
        }
    }

    /** "1-3, 5, 7-9" -> senarai julat berasaskan 0; null jika tidak sah. */
    fun parseRanges(text: String, pages: Int): List<IntRange>? {
        val out = ArrayList<IntRange>()
        for (tok in text.split(',', ';', '\n')) {
            val t = tok.trim()
            if (t.isEmpty()) continue
            val parts = t.split('-').map { it.trim() }
            val a = parts[0].toIntOrNull() ?: return null
            val b = if (parts.size == 1) a else (parts.getOrNull(1)?.toIntOrNull() ?: return null)
            if (parts.size > 2 || a < 1 || b < a || b > pages) return null
            out.add((a - 1)..(b - 1))
        }
        return if (out.isEmpty()) null else out
    }

    // ---------------------------------------------------------------- Render

    private fun renderBitmap(r: PdfRenderer, index: Int, scale: Float, maxSide: Int = 3200): Bitmap {
        val page = r.openPage(index)
        try {
            var w = (page.width * scale).toInt().coerceAtLeast(1)
            var h = (page.height * scale).toInt().coerceAtLeast(1)
            val big = max(w, h)
            if (big > maxSide) {
                val k = maxSide.toFloat() / big
                w = (w * k).toInt().coerceAtLeast(1)
                h = (h * k).toInt().coerceAtLeast(1)
            }
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(bmp).drawColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bmp
        } finally {
            page.close()
        }
    }

    private fun jpeg(b: Bitmap, q: Int = 88): ByteArray {
        val bo = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, q, bo)
        return bo.toByteArray()
    }

    /** Render setiap halaman kepada JPEG; panggilan balik dipanggil dengan (indeks, bait). */
    fun pdfToJpg(file: File, progress: (Int, Int) -> Unit, each: (Int, ByteArray) -> Unit) {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(pfd)
        try {
            for (i in 0 until r.pageCount) {
                progress(i, r.pageCount)
                val b = renderBitmap(r, i, 2f)
                try {
                    each(i, jpeg(b, 90))
                } finally {
                    b.recycle()
                }
            }
        } finally {
            r.close()
            pfd.close()
        }
    }

    // ---------------------------------------------------------------- Model teks (Word/Excel/PowerPoint)

    fun buildModel(ctx: Context, file: File, scanImages: Boolean, progress: (Int, Int) -> Unit): PdfModel {
        val model = PdfModel()
        val eng = PdfEngine(ctx)
        eng.open(file)
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(pfd)
        try {
            val n = r.pageCount
            for (i in 0 until n) {
                progress(i, n)
                val info = eng.analyze(i)
                val pg = PdfModel.Page()
                pg.w = info.width
                pg.h = info.height
                val runs = info.runs.filter { it.text.isNotBlank() }.sortedBy { it.rect.centerY() }
                val rows = ArrayList<MutableList<TextRun>>()
                for (t in runs) {
                    val row = rows.lastOrNull()
                    if (row != null && abs(row[0].rect.centerY() - t.rect.centerY()) < max(t.size, row[0].size) * 0.5f) row.add(t)
                    else rows.add(mutableListOf(t))
                }
                for (row in rows) {
                    row.sortBy { it.rect.left }
                    val line = PdfModel.Line()
                    line.y = row.minOf { it.rect.top }
                    line.h = row.maxOf { it.rect.height() }
                    var cur: PdfModel.Seg? = null
                    var curText = StringBuilder()
                    var curRun: TextRun? = null
                    fun flush() {
                        val c = cur
                        if (c != null) {
                            c.text = curText.toString().trim()
                            if (c.text.isNotEmpty()) line.segs.add(c)
                        }
                    }
                    for (t in row) {
                        val c = cur
                        val prev = curRun
                        val gap = if (c == null) 0f else t.rect.left - (c.x + c.w)
                        val same = prev != null && prev.bold == t.bold && prev.italic == t.italic &&
                            prev.family == t.family && abs(prev.size - t.size) < 0.6f
                        if (c != null && same && gap < t.size * 1.2f) {
                            if (gap > t.size * 0.12f) curText.append(' ')
                            curText.append(t.text.trim())
                            c.w = t.rect.right - c.x
                        } else {
                            flush()
                            curText = StringBuilder(t.text.trim())
                            cur = PdfModel.Seg(t.rect.left, t.rect.width(), t.size, "", t.bold, t.italic, t.family)
                        }
                        curRun = t
                    }
                    flush()
                    if (line.segs.isNotEmpty()) pg.lines.add(line)
                }
                if (pg.lines.isEmpty() && scanImages) {
                    val b = renderBitmap(r, i, 1.5f, 2200)
                    pg.image = jpeg(b, 80)
                    b.recycle()
                }
                model.pages.add(pg)
            }
        } finally {
            r.close()
            pfd.close()
            eng.close()
        }
        return model
    }

    // ---------------------------------------------------------------- JPG -> PDF

    fun imagesToPdf(ctx: Context, uris: List<android.net.Uri>, dst: File, progress: (Int, Int) -> Unit) {
        val doc = android.graphics.pdf.PdfDocument()
        try {
            uris.forEachIndexed { i, uri ->
                progress(i, uris.size)
                val bmp = decodeUri(ctx, uri) ?: throw java.io.IOException("Could not read image ${i + 1}")
                try {
                    val pageW = 595
                    val pageH = (595f * bmp.height / bmp.width).toInt().coerceIn(200, 4000)
                    val page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create())
                    page.canvas.drawColor(Color.WHITE)
                    page.canvas.drawBitmap(bmp, null, android.graphics.RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()),
                        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    doc.finishPage(page)
                } finally {
                    bmp.recycle()
                }
            }
            dst.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun decodeUri(ctx: Context, uri: android.net.Uri): Bitmap? {
        val cr = ctx.contentResolver
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        while (max(o.outWidth, o.outHeight) / sample > 2600) sample *= 2
        val bmp = cr.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        var deg = 0
        try {
            cr.openInputStream(uri)?.use {
                val ex = androidx.exifinterface.media.ExifInterface(it)
                deg = when (ex.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) {
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }
        } catch (_: Exception) {
        }
        if (deg == 0) return bmp
        val m = android.graphics.Matrix().apply { postRotate(deg.toFloat()) }
        val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (r != bmp) bmp.recycle()
        return r
    }

    // ---------------------------------------------------------------- PDF/A (berasaskan imej, usaha terbaik)

    fun toPdfA(ctx: Context, src: File, dst: File, title: String, progress: (Int, Int) -> Unit) {
        val pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(pfd)
        val doc = PDDocument()
        try {
            val n = r.pageCount
            for (i in 0 until n) {
                progress(i, n)
                val pgInfo = r.openPage(i)
                val w = pgInfo.width.toFloat()
                val h = pgInfo.height.toFloat()
                pgInfo.close()
                val bmp = renderBitmap(r, i, 2.5f, 3000)
                try {
                    val page = PDPage(PDRectangle(w, h))
                    doc.addPage(page)
                    val img = JPEGFactory.createFromImage(doc, bmp, 0.85f)
                    val cs = PDPageContentStream(doc, page)
                    cs.drawImage(img, 0f, 0f, w, h)
                    cs.close()
                } finally {
                    bmp.recycle()
                }
            }
            doc.version = 1.4f
            doc.documentInformation.title = title
            doc.documentInformation.producer = "File Viewer"
            val cat = doc.documentCatalog
            val xmp = """<?xpacket begin="${'﻿'}" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
<rdf:Description rdf:about="" xmlns:pdfaid="http://www.aiim.org/pdfa/ns/id/"><pdfaid:part>1</pdfaid:part><pdfaid:conformance>B</pdfaid:conformance></rdf:Description>
<rdf:Description rdf:about="" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title><rdf:Alt><rdf:li xml:lang="x-default">${title.replace("&", "&amp;").replace("<", "&lt;")}</rdf:li></rdf:Alt></dc:title></rdf:Description>
<rdf:Description rdf:about="" xmlns:pdf="http://ns.adobe.com/pdf/1.3/"><pdf:Producer>File Viewer</pdf:Producer></rdf:Description>
</rdf:RDF></x:xmpmeta>
<?xpacket end="w"?>"""
            val md = PDMetadata(doc)
            md.importXMPMetadata(xmp.toByteArray(Charsets.UTF_8))
            cat.metadata = md
            val oi = PDOutputIntent(doc, ctx.assets.open("srgb.icc"))
            oi.info = "sRGB IEC61966-2.1"
            oi.outputCondition = "sRGB IEC61966-2.1"
            oi.outputConditionIdentifier = "sRGB IEC61966-2.1"
            oi.registryName = "http://www.color.org"
            cat.addOutputIntent(oi)
            doc.save(dst)
        } finally {
            doc.close()
            r.close()
            pfd.close()
        }
    }
}
