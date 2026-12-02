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

    override fun onBindViewHolder(holder: VH, position: Int) {
        val w = pageWidth.coerceAtLeast(1)
        val h = (w * ratios[position]).toInt().coerceAtLeast(1)
        val lp = holder.img.layoutParams
        if (lp.height != h) {
            lp.height = h
            holder.img.layoutParams = lp
        }
        holder.img.colorFilter = if (night) INVERT else null

        holder.job?.cancel()
        val rw = renderWidth(w)
        val key = "$position@$rw"
        val cached = cache.get(key)
        if (cached != null) {
            holder.img.setImageBitmap(cached)
            holder.pos = position
            prefetch(position + 1, rw)
            return
        }
        // simpan gambar lama (jika halaman sama) sehingga versi tajam siap: tiada kelipan
        if (holder.pos != position) holder.img.setImageDrawable(null)
        holder.pos = position
        holder.job = scope.launch {
            val bmp = withContext(dispatcher) {
                cache.get(key) ?: render(position, rw)?.also { cache.put(key, it) }
            }
            if (bmp != null) {
                holder.img.setImageBitmap(bmp)
                prefetch(position + 1, rw)
            }
        }
    }

    private fun prefetch(p: Int, rw: Int) {
        if (p < 0 || p >= ratios.size || renderScale > 1.05f) return
        val key = "$p@$rw"
        if (cache.get(key) != null) return
        scope.launch(dispatcher) {
            if (cache.get(key) == null) render(p, rw)?.let { cache.put(key, it) }
        }
    }

    override fun onViewRecycled(holder: VH) {
        holder.job?.cancel()
        holder.job = null
        holder.pos = -1
        holder.img.setImageDrawable(null)
    }

    private fun render(pos: Int, w: Int): Bitmap? {
        val h = (w * ratios[pos]).toInt().coerceAtLeast(1)
        synchronized(lock) {
            if (closed) return null
            return try {
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                renderer.openPage(pos).use {
                    it.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
                bmp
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
