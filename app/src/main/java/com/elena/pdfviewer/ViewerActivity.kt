package com.elena.pdfviewer

import android.content.Intent
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import androidx.activity.OnBackPressedCallback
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
import com.elena.pdfviewer.conv.DocxEditor
import com.elena.pdfviewer.conv.DocxToPdf
import com.elena.pdfviewer.conv.XlsxEditor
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

    // Suntingan terus (Word/Excel)
    private var inline: InlineEditor? = null
    private var editing = false
    private var curHits: List<AndroidSink.Hit> = emptyList()
    private var curSizes: List<FloatArray> = emptyList()
    @Volatile private var pendingConv: Converted? = null
    private var curFile: File? = null
    private var docVersion = 0
    private var reloading = false
    private var reloadAgain = false
    private var insTop = 0
    private var insBottom = 0
    private var insIme = 0
    private val dp12 get() = (12 * resources.displayMetrics.density).toInt()

    private class Converted(val file: File, val hits: List<AndroidSink.Hit>, val sizes: List<FloatArray>)

    private val backCb = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            val ie = inline
            if (ie != null && ie.isEditing) ie.close(true) else confirmExit()
        }
    }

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
        toolbar.setNavigationOnClickListener { if (editing) onBackPressedDispatcher.onBackPressed() else finish() }
        onBackPressedDispatcher.addCallback(this, backCb)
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
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            insTop = barH + sb.top
            insBottom = sb.bottom
            insIme = ime.bottom
            applyEditInsets()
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
                inline?.position()
            }
        })

        rv.onTap = { x, y ->
            val ie = inline
            if (editing && ie != null) ie.handleTap(x, y) else setBars(!barsVisible)
        }
        rv.onTransform = { inline?.position() }
        rv.onSettled = { z ->
            adapter?.let { it.renderScale = z; it.refreshVisible(rv) }
            inline?.refreshed()
        }
        pageLabel.setOnClickListener { showGoto() }

        val raw = intent?.data
        if (raw == null) {
            finish()
            return
        }
        val uri = resolveSource(raw)
        uriKey = uri.toString()
        rv.doOnLayout { load(uri) }
    }

    /**
     * Fail dari app lain (cth. WhatsApp) hanya boleh dibaca buat sementara. Cuba kekalkan kebenaran;
     * jika tak boleh, salin ke storan app supaya senarai terkini masih boleh dibuka kemudian.
     */
    private fun resolveSource(u: Uri): Uri {
        if (u.scheme != "content" || u.authority == "$packageName.fileprovider") return u
        try {
            if (contentResolver.persistedUriPermissions.any { it.uri == u }) return u
            contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            return u
        } catch (_: Exception) {
        }
        return try {
            val name = queryName(u).replace(Regex("[^A-Za-z0-9._ -]"), "_")
            val dir = File(File(filesDir, "opened"), Integer.toHexString(u.toString().hashCode()))
            dir.mkdirs()
            val f = File(dir, name)
            if (!f.exists() || f.length() == 0L) {
                val input = contentResolver.openInputStream(u) ?: return u
                input.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            }
            androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
        } catch (_: Exception) {
            u
        }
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
        val c = convertTo("office.pdf", false) { sink ->
            when (kind) {
                "txt" -> TextToPdf.convert(decodeText(data), sink)
                "docx" -> DocxToPdf.convert(data, sink)
                "xlsx" -> XlsxToPdf.convert(data, sink)
                else -> PptxToPdf.convert(data, sink)
            }
        }
        pendingConv = c
        return c.file
    }

    private fun convertTo(name: String, cacheImages: Boolean, build: (AndroidSink) -> Unit): Converted {
        val sink = AndroidSink(this, cacheImages)
        try {
            build(sink)
            sink.finish()
            val f = File(cacheDir, name)
            f.outputStream().use { sink.doc.writeTo(it) }
            return Converted(f, ArrayList(sink.hits), ArrayList(sink.pageSizes))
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
        pendingConv?.let { curHits = it.hits; curSizes = it.sizes; curFile = it.file }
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
        if (editing) {
            menuInflater.inflate(R.menu.viewer_edit, menu)
        } else {
            menuInflater.inflate(R.menu.viewer, menu)
            menu.findItem(R.id.action_night).isChecked = night
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_edit -> {
                if (adapter != null) {
                    when (kind) {
                        "pptx" -> Toast.makeText(this, "Editing PowerPoint files is not supported yet", Toast.LENGTH_LONG).show()
                        "docx", "xlsx" -> startInlineEdit()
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
            R.id.action_save -> {
                askSave()
                true
            }
            R.id.action_goto -> {
                showGoto()
                true
            }
            R.id.action_rotate -> {
                adapter?.let { ad ->
                    val page = currentPage()
                    ad.setRotationDeg(ad.rotation + 90)
                    ad.renderScale = 1f
                    rv.resetZoom()
                    ad.notifyDataSetChanged()
                    llm.scrollToPositionWithOffset(page, 0)
                    updateLabel()
                }
                true
            }
            R.id.action_share -> {
                try {
                    FileActions.share(this, Uri.parse(uriKey))
                } catch (e: Exception) {
                    Toast.makeText(this, "Could not share this file", Toast.LENGTH_LONG).show()
                }
                true
            }
            R.id.action_night -> {
                night = !night
                item.isChecked = night
                getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("night", night).apply()
                adapter?.let {
                    it.night = night
                    it.refreshVisible(rv)
                }
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    // ---------- Suntingan terus ----------

    private fun applyEditInsets() {
        val bottom = maxOf(insBottom, insIme)
        rv.basePadBottom = bottom + if (editing) dp12 * 5 else 0
        inline?.setInsets(insTop, bottom)
    }

    private fun startInlineEdit() {
        if (editing) return
        progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(Uri.parse(uriKey))?.use { it.readBytes() }
                        ?: throw IOException("No data")
                }
                val docx = if (kind == "docx") withContext(Dispatchers.IO) { DocxEditor(data) } else null
                val xlsx = if (kind == "xlsx") withContext(Dispatchers.IO) { XlsxEditor(data) } else null
                progress.visibility = View.GONE
                AndroidSink.clearImageCache()
                adapter?.let { ad ->
                    if (ad.rotation != 0) {
                        // kedudukan ketikan hanya tepat pada orientasi asal
                        val page = currentPage()
                        ad.setRotationDeg(0)
                        rv.resetZoom()
                        ad.notifyDataSetChanged()
                        llm.scrollToPositionWithOffset(page, 0)
                    }
                }
                val ie = InlineEditor(this@ViewerActivity, root, rv, llm, kind == "docx", docx, xlsx) { scheduleReload() }
                ie.hits = curHits
                ie.sizes = curSizes
                inline = ie
                editing = true
                backCb.isEnabled = true
                setBars(true)
                supportActionBar?.subtitle = if (kind == "docx") "Tap any text to edit" else "Tap a cell to edit"
                invalidateOptionsMenu()
                applyEditInsets()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                progress.visibility = View.GONE
                Toast.makeText(this@ViewerActivity, "Could not open the editor: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmExit() {
        val ie = inline
        if (ie == null || !ie.dirty) {
            exitEdit(false)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Discard changes?")
            .setMessage("Your edits have not been saved.")
            .setPositiveButton("Discard") { _, _ -> exitEdit(true) }
            .setNegativeButton("Keep editing", null)
            .show()
    }

    private fun exitEdit(discarded: Boolean) {
        inline?.destroy()
        inline = null
        editing = false
        backCb.isEnabled = false
        supportActionBar?.subtitle = null
        invalidateOptionsMenu()
        AndroidSink.clearImageCache()
        applyEditInsets()
        if (discarded) recreate()
    }

    /** Tukar semula dokumen yang telah disunting dan gantikan paparan (kedudukan skrol dikekalkan). */
    private fun scheduleReload() {
        val ie = inline ?: return
        if (reloading) {
            reloadAgain = true
            return
        }
        val snap: Pair<ByteArray?, ByteArray?> = try {
            if (kind == "docx") Pair(ie.docx!!.snapshotXml(), null) else Pair(null, ie.xlsx!!.save())
        } catch (e: Throwable) {
            Toast.makeText(this, "Could not refresh the view: ${e.message}", Toast.LENGTH_LONG).show()
            return
        }
        val xml = snap.first
        val xbytes = snap.second
        reloading = true
        progress.visibility = View.VISIBLE
        val ver = ++docVersion
        lifecycleScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    val conv = convertTo("office_$ver.pdf", true) { sink ->
                        if (xml != null) DocxToPdf.convert(ie.docx!!.parts(), xml, sink)
                        else XlsxToPdf.convert(xbytes!!, sink)
                    }
                    val p = ParcelFileDescriptor.open(conv.file, ParcelFileDescriptor.MODE_READ_ONLY)
                    val r = PdfRenderer(p)
                    val ratios = FloatArray(r.pageCount)
                    for (i in ratios.indices) r.openPage(i).use { ratios[i] = it.height.toFloat() / it.width.toFloat() }
                    conv to Doc(p, r, ratios)
                }
                swapDoc(res.first, res.second)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Toast.makeText(this@ViewerActivity, "Could not refresh the view: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                reloading = false
                progress.visibility = View.GONE
                if (reloadAgain) {
                    reloadAgain = false
                    scheduleReload()
                }
            }
        }
    }

    private fun swapDoc(conv: Converted, doc: Doc) {
        val old = adapter
        val oldPfd = pfd
        val oldFile = curFile
        val pos = llm.findFirstVisibleItemPosition().coerceAtLeast(0)
        val off = llm.findViewByPosition(pos)?.top ?: 0
        pageCount = doc.ratios.size
        val ad = PageAdapter(doc.renderer, doc.ratios, lifecycleScope)
        ad.pageWidth = rv.width
        ad.night = night
        ad.renderScale = rv.scale
        adapter = ad
        pfd = doc.pfd
        curFile = conv.file
        curHits = conv.hits
        curSizes = conv.sizes
        rv.adapter = ad
        llm.scrollToPositionWithOffset(pos.coerceAtMost((pageCount - 1).coerceAtLeast(0)), off)
        inline?.let {
            it.hits = conv.hits
            it.sizes = conv.sizes
            it.refreshed()
        }
        old?.close()
        try {
            oldPfd?.close()
        } catch (_: Exception) {
        }
        oldFile?.delete()
        updateLabel()
    }

    private fun askSave() {
        inline?.close(true)
        MaterialAlertDialogBuilder(this)
            .setTitle("Save")
            .setItems(arrayOf("Replace original", "Save a copy")) { _, w -> doSave(w == 0) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun doSave(replace: Boolean) {
        val ie = inline ?: return
        progress.visibility = View.VISIBLE
        val uri = Uri.parse(uriKey)
        val base = queryName(uri).replace(Regex("\\.[A-Za-z0-9]{2,5}$"), "")
        val ext = kind
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val bytes = if (kind == "xlsx") ie.xlsx!!.save() else ie.docx!!.save()
                    var replaced = false
                    if (replace) {
                        try {
                            contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes); replaced = true }
                        } catch (_: Exception) {
                            replaced = false
                        }
                    }
                    if (replaced) null else OutputSaver.save(this@ViewerActivity, "${base}_edited.$ext", bytes)
                }
                progress.visibility = View.GONE
                if (result == null) {
                    Toast.makeText(this@ViewerActivity, "Saved", Toast.LENGTH_SHORT).show()
                    exitEdit(true)
                } else {
                    Toast.makeText(
                        this@ViewerActivity,
                        (if (replace) "Could not replace the original. " else "") + "Saved a copy to ${result.displayPath}",
                        Toast.LENGTH_LONG
                    ).show()
                    val i = Intent(this@ViewerActivity, ViewerActivity::class.java)
                    i.data = result.uri
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivity(i)
                    finish()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                progress.visibility = View.GONE
                Toast.makeText(this@ViewerActivity, "Could not save: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------- Kitar hayat ----------

    override fun onStop() {
        super.onStop()
        if (adapter != null && uriKey.isNotEmpty()) store.setPage(uriKey, currentPage())
    }

    override fun onDestroy() {
        super.onDestroy()
        inline?.destroy()
        AndroidSink.clearImageCache()
        adapter?.close()
        try {
            pfd?.close()
        } catch (_: Exception) {
        }
    }
}
