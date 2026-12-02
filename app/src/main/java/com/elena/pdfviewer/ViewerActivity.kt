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
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.color.MaterialColors
import com.elena.pdfviewer.conv.DocxToPdf
import com.elena.pdfviewer.conv.PptxToPdf
import com.elena.pdfviewer.conv.TextToPdf
import com.elena.pdfviewer.conv.XlsxToPdf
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

class ViewerActivity : AppCompatActivity() {

    private lateinit var root: FrameLayout
    private lateinit var toolbar: MaterialToolbar
    private lateinit var rv: ZoomRecyclerView
    private lateinit var pageLabel: TextView
    private lateinit var progress: ProgressBar
    private lateinit var store: RecentStore
    private lateinit var llm: LinearLayoutManager

    private var adapter: PageAdapter? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uriKey = ""
    private var pageCount = 0
    private var night = false
    private var kind = "pdf"
    private var barsVisible = false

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
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        setContentView(R.layout.activity_viewer)

        root = findViewById(R.id.root)
        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.setBackgroundColor(
            (MaterialColors.getColor(toolbar, com.google.android.material.R.attr.colorSurface) and 0x00FFFFFF) or 0xF2000000.toInt()
        )

        rv = findViewById(R.id.rv)
        pageLabel = findViewById(R.id.pageLabel)
        progress = findViewById(R.id.progress)
        store = RecentStore(this)
        night = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("night", false)

        val tv = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.actionBarSize, tv, true)
        val barH = android.util.TypedValue.complexToDimensionPixelSize(tv.data, resources.displayMetrics)
        val labelMargin = (20 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            toolbar.setPadding(0, sb.top, 0, 0)
            toolbar.layoutParams.height = barH + sb.top
            toolbar.requestLayout()
            rv.basePadBottom = sb.bottom
            (pageLabel.layoutParams as FrameLayout.LayoutParams).bottomMargin = labelMargin + sb.bottom
            pageLabel.requestLayout()
            insets
        }
        setBars(false)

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

        rv.onTap = { setBars(!barsVisible) }
        rv.onSettled = { z ->
            adapter?.let { it.renderScale = z; it.notifyDataSetChanged() }
        }
        pageLabel.setOnClickListener { showGoto() }

        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }
        uriKey = uri.toString()
        rv.doOnLayout { load(uri) }
    }

    // ---------- Buka dokumen ----------

    private fun load(uri: Uri) {
        progress.visibility = View.VISIBLE
        kind = detectKind(uri)
        if (kind == "legacy") {
            fail("Old .doc/.xls/.ppt files are not supported. Save the file as .docx/.xlsx/.pptx first.")
            return
        }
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

    private fun detectKind(uri: Uri): String {
        val n = queryName(uri).lowercase()
        val mime = contentResolver.getType(uri) ?: ""
        return when {
            n.endsWith(".docx") || mime == ToolsActivity.DOCX -> "docx"
            n.endsWith(".xlsx") || mime == ToolsActivity.XLSX -> "xlsx"
            n.endsWith(".pptx") || mime == ToolsActivity.PPTX -> "pptx"
            n.endsWith(".txt") || n.endsWith(".log") || n.endsWith(".md") || n.endsWith(".csv") || mime == "text/plain" -> "txt"
            n.endsWith(".doc") || n.endsWith(".xls") || n.endsWith(".ppt") -> "legacy"
            else -> "pdf"
        }
    }

    /** Fail Office ditukar kepada PDF sementara supaya boleh dipaparkan seperti dokumen. */
    private fun convertOffice(uri: Uri): File {
        val data = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("No data")
        val sink = AndroidSink(this)
        try {
            when (kind) {
                "txt" -> TextToPdf.convert(decodeText(data), sink)
                "docx" -> DocxToPdf.convert(data, sink)
                "xlsx" -> XlsxToPdf.convert(data, sink)
                else -> PptxToPdf.convert(data, sink)
            }
            sink.finish()
            val f = File(cacheDir, "office.pdf")
            f.outputStream().use { sink.doc.writeTo(it) }
            return f
        } finally {
            sink.doc.close()
        }
    }

    private fun decodeText(data: ByteArray): String {
        val d = if (data.size > 4_000_000) data.copyOf(4_000_000) else data
        val utf8 = String(d, Charsets.UTF_8)
        return (if (utf8.contains('\uFFFD')) String(d, Charsets.ISO_8859_1) else utf8).removePrefix("\uFEFF")
    }

    private fun openRenderer(uri: Uri): Pair<ParcelFileDescriptor, PdfRenderer> {
        if (kind != "pdf") {
            val f = convertOffice(uri)
            val p = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
            return p to PdfRenderer(p)
        }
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
        rv.resetZoom()

        val name = queryName(uri)
        supportActionBar?.title = name
        store.touch(uriKey, name, pageCount)

        val ad = PageAdapter(doc.renderer, doc.ratios, lifecycleScope)
        ad.pageWidth = rv.width
        ad.night = night
        adapter = ad
        rv.adapter = ad

        val last = (store.find(uriKey)?.page ?: 0).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        if (last > 0) llm.scrollToPositionWithOffset(last, 0)
        pageLabel.visibility = if (barsVisible) View.VISIBLE else View.GONE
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
        return uri.lastPathSegment?.substringAfterLast('/') ?: "File"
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

    // ---------- Skrin penuh (ketik untuk tunjuk/sembunyi) ----------

    private fun setBars(show: Boolean) {
        barsVisible = show
        val c = WindowInsetsControllerCompat(window, window.decorView)
        if (show) {
            c.show(WindowInsetsCompat.Type.systemBars())
            toolbar.visibility = View.VISIBLE
            if (adapter != null) pageLabel.visibility = View.VISIBLE
        } else {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
            toolbar.visibility = View.GONE
            pageLabel.visibility = View.GONE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !barsVisible) {
            WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        }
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
                    when (kind) {
                        "pptx" -> Toast.makeText(this, "Editing PowerPoint files is not supported yet", Toast.LENGTH_LONG).show()
                        else -> {
                            val i = Intent(this, if (kind == "pdf") EditorActivity::class.java else OfficeEditActivity::class.java)
                            i.data = Uri.parse(uriKey)
                            i.putExtra("name", supportActionBar?.title?.toString())
                            i.putExtra("kind", kind)
                            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                            try {
                                editLauncher.launch(i)
                            } catch (e: SecurityException) {
                                // Sumber fail tidak beri kebenaran tulis: buka tanpa bendera tulis (simpan akan jadi salinan)
                                i.flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                                try {
                                    editLauncher.launch(i)
                                } catch (e2: Exception) {
                                    Toast.makeText(this, "Could not open the editor: ${e2.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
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
