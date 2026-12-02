package com.elena.pdfviewer

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrixColorFilter
import android.graphics.pdf.PdfRenderer
import android.util.LruCache
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

class PageAdapter(
    private val renderer: PdfRenderer,
    private val ratios: FloatArray,
    private val scope: CoroutineScope
) : RecyclerView.Adapter<PageAdapter.VH>() {

    /** Lebar susun atur halaman (lebar skrin). */
    var pageWidth = 0

    /** Pengali resolusi render (zoom semasa) supaya halaman tajam bila di-zoom. */
    var renderScale = 1f
    var night = false

    /** Putaran paparan: 0/90/180/270 darjah ikut arah jam. */
    var rotation = 0
        private set

    fun setRotationDeg(r: Int) {
        rotation = ((r % 360) + 360) % 360
        cache.evictAll()
    }

    private fun ratio(p: Int): Float {
        val r = ratios[p]
        return if (rotation % 180 == 0) r else 1f / r
    }

    private val lock = Any()
    @Volatile private var closed = false
    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 4).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    class VH(val img: ImageView) : RecyclerView.ViewHolder(img) {
        var job: Job? = null
        var pos = -1
    }

    override fun getItemCount(): Int = ratios.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val iv = ImageView(parent.context)
        iv.scaleType = ImageView.ScaleType.FIT_XY
        iv.setBackgroundColor(Color.WHITE)
        iv.layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        return VH(iv)
    }

    private fun renderWidth(w: Int) = minOf((w * renderScale).toInt(), MAX_RENDER_WIDTH).coerceAtLeast(1)

    private fun baseWidth() = minOf(pageWidth.coerceAtLeast(1), MAX_RENDER_WIDTH)

    override fun onBindViewHolder(holder: VH, position: Int) = bind(holder, position, false)

    /** Kemas kini halaman yang kelihatan di tempat (selepas zoom/mod malam) tanpa mengosongkan gambar: tiada kelipan putih. */
    fun refreshVisible(rv: RecyclerView) {
        for (i in 0 until rv.childCount) {
            val vh = rv.getChildViewHolder(rv.getChildAt(i)) as? VH ?: continue
            val p = vh.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) bind(vh, p, true)
        }
    }

    private fun bind(holder: VH, position: Int, refresh: Boolean) {
        val rot = rotation
        val w = pageWidth.coerceAtLeast(1)
        val h = (w * ratio(position)).toInt().coerceAtLeast(1)
        val lp = holder.img.layoutParams
        if (lp.height != h) {
            lp.height = h
            holder.img.layoutParams = lp
        }
        holder.img.colorFilter = if (night) INVERT else null

        holder.job?.cancel()
        val rw = renderWidth(w)
        val bw = baseWidth()
        val key = "$position@$rw@$rot"
        val cached = cache.get(key)
        if (cached != null) {
            holder.img.setImageBitmap(cached)
            holder.pos = position
            prefetchNeighbors(position, bw)
            return
        }
        // Tunjuk versi resolusi asas serta-merta (jika ada); jangan kosongkan gambar sedia ada
        val low = cache.get("$position@$bw@$rot")
        if (low != null) {
            if (!refresh || holder.img.drawable == null) holder.img.setImageBitmap(low)
        } else if (holder.pos != position) {
            holder.img.setImageDrawable(null)
        }
        holder.pos = position
        holder.job = scope.launch {
            if (low == null && rw != bw) {
                val b = withContext(dispatcher) {
                    cache.get("$position@$bw@$rot") ?: render(position, bw, rot)?.also { cache.put("$position@$bw@$rot", it) }
                }
                if (b != null && holder.img.drawable == null) holder.img.setImageBitmap(b)
            }
            val bmp = withContext(dispatcher) {
                cache.get(key) ?: render(position, rw, rot)?.also { cache.put(key, it) }
            }
            if (bmp != null) {
                holder.img.setImageBitmap(bmp)
                prefetchNeighbors(position, bw)
            }
        }
    }

    /** Muat awal halaman sebelum/selepas pada resolusi asas supaya tatal tidak menunjukkan halaman putih. */
    private fun prefetchNeighbors(p: Int, bw: Int) {
        val rot = rotation
        for (q in intArrayOf(p + 1, p - 1)) {
            if (q < 0 || q >= ratios.size) continue
            val key = "$q@$bw@$rot"
            if (cache.get(key) != null) continue
            scope.launch(dispatcher) {
                if (cache.get(key) == null) render(q, bw, rot)?.let { cache.put(key, it) }
            }
        }
    }

    override fun onViewRecycled(holder: VH) {
        holder.job?.cancel()
        holder.job = null
        holder.pos = -1
        holder.img.setImageDrawable(null)
    }

    private fun render(pos: Int, w: Int, rot: Int): Bitmap? {
        val sideways = rot % 180 != 0
        val h = (w * (if (sideways) 1f / ratios[pos] else ratios[pos])).toInt().coerceAtLeast(1)
        synchronized(lock) {
            if (closed) return null
            return try {
                // halaman asal dirender dahulu (lebar/tinggi bertukar jika 90/270), kemudian diputar
                val sw = if (sideways) h else w
                val sh = if (sideways) w else h
                val bmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                renderer.openPage(pos).use {
                    it.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
                if (rot == 0) bmp else {
                    val m = android.graphics.Matrix().apply { postRotate(rot.toFloat()) }
                    val rb = Bitmap.createBitmap(bmp, 0, 0, sw, sh, m, true)
                    bmp.recycle()
                    rb
                }
            } catch (e: OutOfMemoryError) {
                cache.evictAll()
                null
            } catch (e: Exception) {
                null
            }
        }
    }

    /** Tutup renderer dengan selamat (tunggu render yang sedang berjalan). */
    fun close() {
        synchronized(lock) {
            closed = true
            try {
                renderer.close()
            } catch (_: Exception) {
            }
        }
        cache.evictAll()
        dispatcher.close()
    }

    companion object {
        private const val MAX_RENDER_WIDTH = 2600

        private val INVERT: ColorFilter = ColorMatrixColorFilter(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }
}
