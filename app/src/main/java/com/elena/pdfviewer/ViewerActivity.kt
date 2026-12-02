package com.elena.pdfviewer

import android.content.Intent
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class PasswordException : Exception()

class ViewerActivity : AppCompatActivity(), PinchZoomLayout.Listener {

    private lateinit var host: PinchZoomLayout
    private lateinit var hsv: HorizontalScrollView
    private lateinit var rv: RecyclerView
    private lateinit var pageLabel: TextView
    private lateinit var progress: ProgressBar
    private lateinit var store: RecentStore
    private lateinit var llm: LinearLayoutManager

    private var adapter: PageAdapter? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uriKey = ""
    private var pageCount = 0
    private var zoom = 1f
    private var baseWidth = 0
    private var night = false

    private val editLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode == RESULT_OK) {
                val u = r.data?.data
                val replaced = r.data?.getBooleanExtra("replaced", false) == true
                if (replaced || u == null) {
                    recreate()
                } else {
                    val i = Intent(this, ViewerActivity::class.java)
                    i.data = u
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivity(i)
                    finish()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }

        host = findViewById(R.id.host)
        hsv = findViewById(R.id.hsv)
        rv = findViewById(R.id.rv)
        pageLabel = findViewById(R.id.pageLabel)
        progress = findViewById(R.id.progress)
        store = RecentStore(this)
        night = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("night", false)

        llm = LinearLayoutManager(this)
        rv.layoutManager = llm
        val gap = (6 * resources.displayMetrics.density).toInt()
        rv.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(
                outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State
            ) {
                outRect.bottom = gap
            }
        })
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                updateLabel()
            }
        })

        host.listener = this
        pageLabel.setOnClickListener { showGoto() }

        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }
        uriKey = uri.toString()
        host.doOnLayout { load(uri) }
    }

    // ---------- Buka dokumen ----------

    private fun load(uri: Uri) {
        progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val doc = withContext(Dispatchers.IO) { openDoc(uri) }
                showDoc(uri, doc)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PasswordException) {
                fail(getString(R.string.err_password))
            } catch (e: Exception) {
                fail(getString(R.string.err_open))
            }
        }
    }

    private class Doc(
        val pfd: ParcelFileDescriptor,
        val renderer: PdfRenderer,
        val ratios: FloatArray
    )

    private fun openDoc(uri: Uri): Doc {
        val (fd, renderer) = openRenderer(uri)
        val n = renderer.pageCount
        val ratios = FloatArray(n)
        for (i in 0 until n) {
            renderer.openPage(i).use { ratios[i] = it.height.toFloat() / it.width.toFloat() }
        }
        return Doc(fd, renderer, ratios)
    }

    private fun openRenderer(uri: Uri): Pair<ParcelFileDescriptor, PdfRenderer> {
        var fd: ParcelFileDescriptor? = null
        try {
            fd = contentResolver.openFileDescriptor(uri, "r")
            if (fd != null) return fd to PdfRenderer(fd)
        } catch (e: SecurityException) {
            val opened = fd != null
            fd?.close()
            if (opened) throw PasswordException()
            throw e
        } catch (e: Exception) {
            fd?.close()
        }
        // Sesetengah sumber (cth. WhatsApp) tak boleh di-seek: salin ke cache dulu
        val f = File(cacheDir, "open.pdf")
        val input = contentResolver.openInputStream(uri) ?: throw IOException("Tiada data")
        input.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        val p = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            return p to PdfRenderer(p)
        } catch (e: SecurityException) {
            p.close()
            throw PasswordException()
        }
    }

    private fun showDoc(uri: Uri, doc: Doc) {
        progress.visibility = View.GONE
        pfd = doc.pfd
        pageCount = doc.ratios.size
        baseWidth = host.width
        zoom = 1f
        host.zoom = 1f

        val name = queryName(uri)
        supportActionBar?.title = name
        store.touch(uriKey, name, pageCount)

        val ad = PageAdapter(doc.renderer, doc.ratios, lifecycleScope)
        ad.pageWidth = baseWidth
        ad.night = night
        adapter = ad
        rv.layoutParams.width = baseWidth
        rv.adapter = ad

        val last = (store.find(uriKey)?.page ?: 0).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        if (last > 0) llm.scrollToPositionWithOffset(last, 0)
        pageLabel.visibility = View.VISIBLE
        updateLabel()
    }

    private fun fail(msg: String) {
        if (isFinishing || isDestroyed) return
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun queryName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val n = c.getString(0)
                        if (!n.isNullOrBlank()) return n
                    }
                }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "PDF"
    }

    // ---------- Halaman ----------

    private fun currentPage(): Int {
        val first = llm.findFirstVisibleItemPosition()
        if (first < 0) return 0
        val v = llm.findViewByPosition(first)
        return if (v != null && v.bottom < rv.height / 2 && first + 1 < pageCount) first + 1 else first
    }

    private fun updateLabel() {
        if (pageCount == 0) return
        pageLabel.text = getString(R.string.page_fmt, currentPage() + 1, pageCount)
    }

    private fun showGoto() {
        if (pageCount == 0) return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.goto_hint, pageCount)
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.goto_title)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                val p = input.text.toString().toIntOrNull()
                if (p != null) {
                    llm.scrollToPositionWithOffset((p - 1).coerceIn(0, pageCount - 1), 0)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------- Zoom ----------

    override fun onPinchCommit(ratio: Float, focusX: Float, focusY: Float) {
        applyZoom(ratio, focusX, focusY)
    }

    override fun onDoubleTap(x: Float, y: Float) {
        val target = if (zoom > 1.2f) 1f else 2.5f
        applyZoom(target / zoom, x, y)
    }

    private fun applyZoom(ratio: Float, fx: Float, fy: Float) {
        val ad = adapter ?: return
        val newZoom = (zoom * ratio).coerceIn(1f, host.maxZoom)
        val r = newZoom / zoom
        if (r > 0.999f && r < 1.001f) return

        val first = llm.findFirstVisibleItemPosition().coerceAtLeast(0)
        val top = llm.findViewByPosition(first)?.top ?: 0
        val sx = hsv.scrollX

        zoom = newZoom
        host.zoom = newZoom
        val w = (baseWidth * newZoom).toInt()
        rv.layoutParams.width = w
        rv.requestLayout()
        ad.pageWidth = w
        ad.notifyDataSetChanged()

        // Kekalkan titik fokus di tempat yang sama
        llm.scrollToPositionWithOffset(first, (fy - (fy - top) * r).toInt())
        hsv.post { hsv.scrollTo(((sx + fx) * r - fx).toInt().coerceAtLeast(0), 0) }
    }

    // ---------- Menu ----------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.viewer, menu)
        menu.findItem(R.id.action_night).isChecked = night
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_edit -> {
                if (adapter != null) {
                    val i = Intent(this, EditorActivity::class.java)
                    i.data = Uri.parse(uriKey)
                    i.putExtra("name", supportActionBar?.title?.toString())
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    editLauncher.launch(i)
                }
                true
            }
            R.id.action_goto -> {
                showGoto()
                true
            }
            R.id.action_night -> {
                night = !night
                item.isChecked = night
                getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("night", night).apply()
                adapter?.let {
                    it.night = night
                    it.notifyDataSetChanged()
                }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    // ---------- Kitar hayat ----------

    override fun onStop() {
        super.onStop()
        if (adapter != null && uriKey.isNotEmpty()) store.setPage(uriKey, currentPage())
    }

    override fun onDestroy() {
        super.onDestroy()
        adapter?.close()
        try {
            pfd?.close()
        } catch (_: Exception) {
        }
    }
}
