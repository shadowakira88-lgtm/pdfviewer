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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PageAdapter(
    private val renderer: PdfRenderer,
    private val ratios: FloatArray,
    private val scope: CoroutineScope
) : RecyclerView.Adapter<PageAdapter.VH>() {

    /** Lebar setiap halaman dalam piksel (lebar skrin x zoom). */
    var pageWidth = 0
    var night = false

    private val lock = Any()
    @Volatile private var closed = false

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 4).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    class VH(val img: ImageView) : RecyclerView.ViewHolder(img) {
        var job: Job? = null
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

    override fun onBindViewHolder(holder: VH, position: Int) {
        val w = pageWidth.coerceAtLeast(1)
        val h = (w * ratios[position]).toInt().coerceAtLeast(1)
        val lp = holder.img.layoutParams
        lp.width = w
        lp.height = h
        holder.img.layoutParams = lp
        holder.img.setImageDrawable(null)
        holder.img.colorFilter = if (night) INVERT else null

        holder.job?.cancel()
        val rw = minOf(w, MAX_RENDER_WIDTH)
        val rh = (rw * ratios[position]).toInt().coerceAtLeast(1)
        val key = "$position@$rw"
        val cached = cache.get(key)
        if (cached != null) {
            holder.img.setImageBitmap(cached)
            return
        }
        holder.job = scope.launch {
            val bmp = withContext(Dispatchers.Default) {
                val b = render(position, rw, rh)
                if (b != null) cache.put(key, b)
                b
            }
            if (bmp != null) holder.img.setImageBitmap(bmp)
        }
    }

    override fun onViewRecycled(holder: VH) {
        holder.job?.cancel()
        holder.job = null
        holder.img.setImageDrawable(null)
    }

    private fun render(pos: Int, w: Int, h: Int): Bitmap? {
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
    }

    companion object {
        private const val MAX_RENDER_WIDTH = 2400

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
