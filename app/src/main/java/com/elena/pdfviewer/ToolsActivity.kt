package com.elena.pdfviewer

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.elena.pdfviewer.conv.DocxToPdf
import com.elena.pdfviewer.conv.OoxmlWriters
import com.elena.pdfviewer.conv.PptxToPdf
import com.elena.pdfviewer.conv.XlsxToPdf
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Satu skrin untuk semua alat di menu Organize PDF / Convert to PDF / Convert from PDF. */
class ToolsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        const val PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"

        val titles = mapOf(
            "merge" to "Merge PDF", "split" to "Split PDF", "remove" to "Remove pages",
            "extract" to "Extract pages", "organize" to "Organize PDF", "scan" to "Scan to PDF",
            "jpg2pdf" to "JPG to PDF", "word2pdf" to "Word to PDF", "ppt2pdf" to "PowerPoint to PDF",
            "excel2pdf" to "Excel to PDF", "html2pdf" to "HTML to PDF",
            "pdf2jpg" to "PDF to JPG", "pdf2word" to "PDF to Word", "pdf2ppt" to "PDF to PowerPoint",
            "pdf2excel" to "PDF to Excel", "pdf2pdfa" to "PDF to PDF/A"
        )
    }

    private class PageEntry(val src: Int, var rot: Int, var sel: Boolean = false)
    private class Item(val name: String, val uri: Uri)

    private lateinit var mode: String
    private lateinit var toolbar: MaterialToolbar
    private lateinit var content: FrameLayout
    private lateinit var overlay: LinearLayout
    private lateinit var overlayText: TextView

    private var srcFile: File? = null
    private var srcName = "document"
    private var srcPages = 0
    private val entries = ArrayList<PageEntry>()
    private val items = ArrayList<Item>()
    private var listBox: LinearLayout? = null
    private var gridAdapter: GridAdapter? = null
    private var gridButtonText: ((Int) -> String)? = null
    private var actionButton: MaterialButton? = null

    // pratonton halaman
    private var thumbExec = Executors.newSingleThreadExecutor()
    private var thumbPfd: ParcelFileDescriptor? = null
    private var thumbRenderer: PdfRenderer? = null
    private val thumbCache = object : LruCache<Int, Bitmap>(30) {}

    // ---------- pemilih ----------

    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            if (srcFile == null) finish()
        } else onPdfPicked(uri)
    }
    private val pickPdfs = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { list ->
        if (list.isEmpty()) {
            if (items.isEmpty()) finish()
        } else addItems(list)
    }
    private val pickImages = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { list ->
        if (list.isEmpty()) {
            if (items.isEmpty()) finish()
        } else addItems(list)
    }
    private val pickOffice = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) finish() else onOfficePicked(uri)
    }
    private val pickHtml = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) finish() else onHtmlPicked(uri)
    }
    private val scanner = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { onScanResult(it) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getStringExtra(EXTRA_MODE) ?: "merge"

        val root = FrameLayout(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        toolbar = MaterialToolbar(this).apply {
            title = titles[mode] ?: "Tools"
            setBackgroundColor(MaterialColors.getColor(this@ToolsActivity, androidx.appcompat.R.attr.colorPrimary, Color.RED))
            setTitleTextColor(Color.WHITE)
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            navigationIcon?.mutate()?.setTint(Color.WHITE)
            setNavigationOnClickListener { finish() }
        }
        content = FrameLayout(this)
        col.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))
        col.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))

        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(MaterialColors.getColor(this@ToolsActivity, com.google.android.material.R.attr.colorSurface, Color.WHITE))
            visibility = View.GONE
            isClickable = true
        }
        overlay.addView(ProgressBar(this))
        overlayText = TextView(this).apply { gravity = Gravity.CENTER; setPadding(dp(24), dp(16), dp(24), 0) }
        overlay.addView(overlayText)
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        toolbar.post { start() }
    }

    override fun onDestroy() {
        super.onDestroy()
        val r = thumbRenderer
        val p = thumbPfd
        thumbExec.execute {
            try { r?.close() } catch (_: Exception) { }
            try { p?.close() } catch (_: Exception) { }
        }
        thumbExec.shutdown()
    }

    private fun start() {
        when (mode) {
            "merge" -> { showListUi("Merge", 2); pickPdfs.launch(arrayOf("application/pdf")) }
            "jpg2pdf" -> { showListUi("Create PDF", 1); pickImages.launch(arrayOf("image/*")) }
            "scan" -> startScan()
            "word2pdf" -> pickOffice.launch(arrayOf(DOCX, "application/octet-stream"))
            "ppt2pdf" -> pickOffice.launch(arrayOf(PPTX, "application/octet-stream"))
            "excel2pdf" -> pickOffice.launch(arrayOf(XLSX, "application/octet-stream"))
            "html2pdf" -> chooseHtml()
            else -> pickPdf.launch(arrayOf("application/pdf"))
        }
    }

    // ---------- bantuan umum ----------

    private fun busy(msg: String) {
        overlayText.text = msg
        overlay.visibility = View.VISIBLE
    }

    private fun idle() {
        overlay.visibility = View.GONE
    }

    private fun <T> task(msg: String, work: ((Int, Int) -> Unit) -> T, done: (T) -> Unit) {
        busy(msg)
        lifecycleScope.launch {
            try {
                val r = withContext(Dispatchers.IO) {
                    work { i, n -> runOnUiThread { overlayText.text = "$msg ${i + 1}/$n" } }
                }
                idle()
                done(r)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                idle()
                fail(e)
            }
        }
    }

    private fun fail(e: Throwable, finishAfter: Boolean = srcFile == null && items.isEmpty()) {
        if (isFinishing || isDestroyed) return
        val msg = if (e is OutOfMemoryError) "Not enough memory for this file." else (e.message ?: e.javaClass.simpleName)
        MaterialAlertDialogBuilder(this)
            .setTitle("Could not complete")
            .setMessage(msg)
            .setPositiveButton(R.string.ok) { _, _ -> if (finishAfter) finish() }
            .setCancelable(false)
            .show()
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "document" }

    private fun baseName(n: String) = safe(n.substringBeforeLast('.', n))

    private fun nameOf(uri: Uri): String = FileActions.displayName(this, uri) ?: "document"

    private fun copyToCache(uri: Uri, ext: String): File {
        val f = File.createTempFile("in_", ".$ext", cacheDir)
        contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            ?: throw java.io.IOException("Could not read the selected file")
        return f
    }

    private fun showSaved(s: OutputSaver.Saved) {
        if (isFinishing || isDestroyed) return
        MaterialAlertDialogBuilder(this)
            .setTitle("Done")
            .setMessage("Saved to:\n${s.displayPath}")
            .setPositiveButton("Open") { _, _ -> openSaved(s); finish() }
            .setNeutralButton("Share") { _, _ -> shareSaved(s); finish() }
            .setNegativeButton("Close") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    private fun showFolderSaved(count: Int, path: String) {
        if (isFinishing || isDestroyed) return
        MaterialAlertDialogBuilder(this)
            .setTitle("Done")
            .setMessage("$count file(s) saved to:\n$path")
            .setPositiveButton("Close") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    private fun openSaved(s: OutputSaver.Saved) {
        try {
            if (s.mime == "application/pdf") {
                startActivity(Intent(this, ViewerActivity::class.java).apply {
                    data = s.uri
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            } else {
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(s.uri, s.mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
        } catch (e: Exception) {
            Toast.makeText(this, "No app can open this file type", Toast.LENGTH_LONG).show()
        }
    }

    private fun shareSaved(s: OutputSaver.Saved) {
        try {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = s.mime
                putExtra(Intent.EXTRA_STREAM, s.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Share"))
        } catch (e: Exception) {
            Toast.makeText(this, "Could not share this file", Toast.LENGTH_LONG).show()
        }
    }

    private fun text(s: String, size: Float = 16f, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(label: String, onClick: () -> Unit) = MaterialButton(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    // ---------- PDF dipilih ----------

    private fun onPdfPicked(uri: Uri) {
        task("Opening…", {
            val f = copyToCache(uri, "pdf")
            Pair(f, PdfTools.pageCount(f))
        }) { (f, n) ->
            srcFile = f
            srcPages = n
            srcName = nameOf(uri)
            val base = baseName(srcName)
            when (mode) {
                "split" -> showSplitUi()
                "remove", "extract", "organize" -> showGridUi()
                "pdf2jpg" -> task("Rendering", { prog ->
                    var count = 0
                    PdfTools.pdfToJpg(f, prog) { i, bytes ->
                        OutputSaver.save(this, "${base}_page${i + 1}.jpg", bytes, "${base}_jpg")
                        count++
                    }
                    count
                }) { showFolderSaved(it, "Download/${OutputSaver.FOLDER}/${base}_jpg") }
                "pdf2word" -> convertFromPdf(f, base, "docx", false) { OoxmlWriters.docx(it) }
                "pdf2excel" -> convertFromPdf(f, base, "xlsx", false) { OoxmlWriters.xlsx(it) }
                "pdf2ppt" -> convertFromPdf(f, base, "pptx", true) { OoxmlWriters.pptx(it) }
                "pdf2pdfa" -> task("Converting", { prog ->
                    val out = File(cacheDir, "pdfa_${System.nanoTime()}.pdf")
                    PdfTools.toPdfA(this, f, out, base, prog)
                    OutputSaver.save(this, "${base}_PDFA.pdf", out)
                }) { showSaved(it) }
            }
        }
    }

    private fun convertFromPdf(
        f: File, base: String, ext: String, scanImages: Boolean,
        write: (com.elena.pdfviewer.conv.PdfModel) -> ByteArray
    ) {
        task("Converting", { prog ->
            val model = PdfTools.buildModel(this, f, scanImages, prog)
            if (model.pages.all { it.lines.isEmpty() && it.image == null }) {
                throw java.io.IOException("No selectable text found. This looks like a scanned PDF; text recognition (OCR) is not supported.")
            }
            OutputSaver.save(this, "$base.$ext", write(model))
        }) { showSaved(it) }
    }

    // ---------- Split ----------

    private fun showSplitUi() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(20)) }
        box.addView(text(srcName, 16f, true))
        box.addView(text("$srcPages page(s)", 14f))
        val et = EditText(this).apply {
            hint = "Ranges, e.g. 1-3, 4-6, 9"
            setSingleLine(true)
        }
        box.addView(et, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        box.addView(text("Each range becomes its own PDF file.", 13f))
        box.addView(button("Split by ranges") {
            val r = PdfTools.parseRanges(et.text.toString(), srcPages)
            if (r == null) Toast.makeText(this, "Invalid ranges. Use pages 1 to $srcPages, e.g. 1-3, 5", Toast.LENGTH_LONG).show()
            else doSplit(r)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        box.addView(button("Split every page") { doSplit((0 until srcPages).map { it..it }) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        content.addView(ScrollView(this).apply { addView(box) })
    }

    private fun doSplit(ranges: List<IntRange>) {
        val f = srcFile ?: return
        val base = baseName(srcName)
        task("Splitting", { prog ->
            ranges.forEachIndexed { k, r ->
                prog(k, ranges.size)
                val out = File(cacheDir, "split_${System.nanoTime()}.pdf")
                PdfTools.rebuild(f, out, r.map { intArrayOf(it, 0) })
                OutputSaver.save(this, "${base}_part${k + 1}.pdf", out, "${base}_split")
                out.delete()
            }
            ranges.size
        }) { showFolderSaved(it, "Download/${OutputSaver.FOLDER}/${base}_split") }
    }

    // ---------- Senarai fail (merge / JPG to PDF) ----------

    private fun showListUi(actionLabel: String, min: Int) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        listBox = box
        col.addView(ScrollView(this).apply { addView(box) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        bar.addView(button("Add files") {
            if (mode == "merge") pickPdfs.launch(arrayOf("application/pdf")) else pickImages.launch(arrayOf("image/*"))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        bar.addView(button(actionLabel) {
            if (items.size < min) Toast.makeText(this, "Select at least $min file(s)", Toast.LENGTH_LONG).show()
            else if (mode == "merge") doMerge() else doImages()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(bar, LinearLayout.LayoutParams(-1, -2))
        content.addView(col)
        renderList()
    }

    private fun addItems(list: List<Uri>) {
        list.forEach { items.add(Item(nameOf(it), it)) }
        renderList()
    }

    private fun renderList() {
        val box = listBox ?: return
        box.removeAllViews()
        if (items.isEmpty()) {
            box.addView(text("No files selected yet.", 15f).apply { setPadding(dp(12), dp(24), dp(12), dp(12)) })
            return
        }
        items.forEachIndexed { i, it ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(4), dp(4)) }
            row.addView(text("${i + 1}. ${it.name}", 15f).apply { maxLines = 2 }, LinearLayout.LayoutParams(0, -2, 1f))
            fun act(label: String, f: () -> Unit) = TextView(this).apply {
                text = label; textSize = 20f; setPadding(dp(14), dp(10), dp(14), dp(10)); setOnClickListener { f() }
            }
            row.addView(act("▲") { if (i > 0) { items.add(i - 1, items.removeAt(i)); renderList() } })
            row.addView(act("▼") { if (i < items.size - 1) { items.add(i + 1, items.removeAt(i)); renderList() } })
            row.addView(act("✕") { items.removeAt(i); renderList() })
            box.addView(row)
        }
    }

    private fun doMerge() {
        val list = ArrayList(items)
        task("Merging", { prog ->
            val files = list.mapIndexed { i, it -> prog(i, list.size); copyToCache(it.uri, "pdf") }
            val out = File(cacheDir, "merged_${System.nanoTime()}.pdf")
            PdfTools.mergeAll(files, out)
            files.forEach { it.delete() }
            OutputSaver.save(this, "merged_${stamp()}.pdf", out)
        }) { showSaved(it) }
    }

    private fun doImages() {
        val uris = items.map { it.uri }
        task("Creating PDF", { prog ->
            val out = File(cacheDir, "img_${System.nanoTime()}.pdf")
            PdfTools.imagesToPdf(this, uris, out, prog)
            OutputSaver.save(this, "images_${stamp()}.pdf", out)
        }) { showSaved(it) }
    }

    // ---------- Grid halaman (remove / extract / organize) ----------

    private fun showGridUi() {
        val f = srcFile ?: return
        entries.clear()
        for (i in 0 until srcPages) entries.add(PageEntry(i, 0))
        try {
            thumbPfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
            thumbRenderer = PdfRenderer(thumbPfd!!)
        } catch (e: Exception) {
            fail(e)
            return
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val hint = text(
            when (mode) {
                "remove" -> "Tap pages to select the ones to remove."
                "extract" -> "Tap pages to select the ones to extract."
                else -> "Tap pages to select, then move, rotate or delete."
            }, 13f
        ).apply { setPadding(dp(14), dp(8), dp(14), dp(4)) }
        col.addView(hint)
        val rv = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@ToolsActivity, 3)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            clipToPadding = false
        }
        gridAdapter = GridAdapter()
        rv.adapter = gridAdapter
        col.addView(rv, LinearLayout.LayoutParams(-1, 0, 1f))

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(6), dp(8), dp(6)) }
        fun lp() = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(3); marginEnd = dp(3) }
        when (mode) {
            "remove" -> {
                val b = button("Remove selected") { doGridSave() }
                actionButton = b
                gridButtonText = { n -> "Remove selected ($n)" }
                bar.addView(b, lp())
            }
            "extract" -> {
                val b = button("Extract selected") { doGridSave() }
                actionButton = b
                gridButtonText = { n -> "Extract selected ($n)" }
                bar.addView(b, lp())
            }
            else -> {
                bar.addView(button("◀") { moveSel(-1) }.apply { insetTop = 0; insetBottom = 0 }, lp())
                bar.addView(button("▶") { moveSel(1) }.apply { insetTop = 0; insetBottom = 0 }, lp())
                bar.addView(button("Rotate") { rotateSel() }, lp())
                bar.addView(button("Delete") { deleteSel() }, lp())
                bar.addView(button("Save") { doGridSave() }, lp())
            }
        }
        col.addView(bar, LinearLayout.LayoutParams(-1, -2))
        content.addView(col)
        toolbar.menu.add(0, 1, 0, "Select all").setOnMenuItemClickListener { entries.forEach { it.sel = true }; refreshGrid(); true }
        toolbar.menu.add(0, 2, 1, "Clear selection").setOnMenuItemClickListener { entries.forEach { it.sel = false }; refreshGrid(); true }
        refreshGrid()
    }

    private fun refreshGrid() {
        gridAdapter?.notifyDataSetChanged()
        val n = entries.count { it.sel }
        actionButton?.text = gridButtonText?.invoke(n) ?: actionButton?.text
    }

    private fun moveSel(dir: Int) {
        if (dir < 0) {
            for (i in 1 until entries.size) if (entries[i].sel && !entries[i - 1].sel) java.util.Collections.swap(entries, i, i - 1)
        } else {
            for (i in entries.size - 2 downTo 0) if (entries[i].sel && !entries[i + 1].sel) java.util.Collections.swap(entries, i, i + 1)
        }
        refreshGrid()
    }

    private fun rotateSel() {
        if (entries.none { it.sel }) { Toast.makeText(this, "Select pages first", Toast.LENGTH_SHORT).show(); return }
        entries.filter { it.sel }.forEach { it.rot = (it.rot + 90) % 360 }
        refreshGrid()
    }

    private fun deleteSel() {
        val keep = entries.filter { !it.sel }
        if (keep.size == entries.size) { Toast.makeText(this, "Select pages first", Toast.LENGTH_SHORT).show(); return }
        if (keep.isEmpty()) { Toast.makeText(this, "A PDF needs at least one page", Toast.LENGTH_SHORT).show(); return }
        entries.clear(); entries.addAll(keep)
        refreshGrid()
    }

    private fun doGridSave() {
        val f = srcFile ?: return
        val picked: List<PageEntry>
        val suffix: String
        when (mode) {
            "remove" -> {
                picked = entries.filter { !it.sel }
                suffix = "removed"
                if (entries.none { it.sel }) { Toast.makeText(this, "Select pages to remove", Toast.LENGTH_SHORT).show(); return }
                if (picked.isEmpty()) { Toast.makeText(this, "You can't remove every page", Toast.LENGTH_SHORT).show(); return }
            }
            "extract" -> {
                picked = entries.filter { it.sel }
                suffix = "extracted"
                if (picked.isEmpty()) { Toast.makeText(this, "Select pages to extract", Toast.LENGTH_SHORT).show(); return }
            }
            else -> { picked = ArrayList(entries); suffix = "organized" }
        }
        val list = picked.map { intArrayOf(it.src, it.rot) }
        val base = baseName(srcName)
        task("Saving", { _ ->
            val out = File(cacheDir, "pages_${System.nanoTime()}.pdf")
            PdfTools.rebuild(f, out, list)
            OutputSaver.save(this, "${base}_$suffix.pdf", out)
        }) { showSaved(it) }
    }

    private inner class GridAdapter : RecyclerView.Adapter<GridAdapter.VH>() {
        inner class VH(val cell: FrameLayout, val img: ImageView, val label: TextView, val check: TextView) : RecyclerView.ViewHolder(cell)

        override fun getItemCount() = entries.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val cell = FrameLayout(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(-1, dp(190)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            val img = ImageView(parent.context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.WHITE) }
            cell.addView(img, FrameLayout.LayoutParams(-1, -1))
            val label = TextView(parent.context).apply {
                setTextColor(Color.WHITE); textSize = 12f; setPadding(dp(8), dp(2), dp(8), dp(2))
                setBackgroundColor(0xAA000000.toInt())
            }
            cell.addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
            val check = TextView(parent.context).apply {
                text = "✓"; setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER
                setBackgroundColor(0xFFD32F2F.toInt()); visibility = View.GONE
            }
            cell.addView(check, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END))
            return VH(cell, img, label, check)
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            val e = entries[position]
            h.label.text = "${position + 1}"
            h.check.visibility = if (e.sel) View.VISIBLE else View.GONE
            h.cell.setBackgroundColor(if (e.sel) 0x66D32F2F else 0x22888888)
            h.img.rotation = e.rot.toFloat()
            h.img.tag = e.src
            val cached = thumbCache.get(e.src)
            if (cached != null) h.img.setImageBitmap(cached)
            else {
                h.img.setImageBitmap(null)
                val idx = e.src
                thumbExec.execute {
                    try {
                        val r = thumbRenderer ?: return@execute
                        val page = r.openPage(idx)
                        val w = 360
                        val hh = (w * page.height.toFloat() / page.width).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        page.close()
                        thumbCache.put(idx, bmp)
                        runOnUiThread { if (h.img.tag == idx) h.img.setImageBitmap(bmp) }
                    } catch (_: Throwable) {
                    }
                }
            }
            h.cell.setOnClickListener {
                val p = h.bindingAdapterPosition
                if (p >= 0) {
                    entries[p].sel = !entries[p].sel
                    notifyItemChanged(p)
                    val n = entries.count { it.sel }
                    actionButton?.text = gridButtonText?.invoke(n) ?: actionButton?.text
                }
            }
        }
    }

    // ---------- Imbas ----------

    private fun startScan() {
        val opts = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(30)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        val client: GmsDocumentScanner = GmsDocumentScanning.getClient(opts)
        val t: Task<android.content.IntentSender> = client.getStartScanIntent(this)
        t.addOnSuccessListener { sender ->
            scanner.launch(IntentSenderRequest.Builder(sender).build())
        }.addOnFailureListener { e ->
            fail(java.io.IOException("The document scanner is not available on this device (it needs Google Play services). ${e.message ?: ""}"), true)
        }
    }

    private fun onScanResult(res: ActivityResult) {
        if (res.resultCode != RESULT_OK) { finish(); return }
        val r = GmsDocumentScanningResult.fromActivityResultIntent(res.data)
        val pdf = r?.pdf
        if (pdf == null) { fail(java.io.IOException("No scanned document returned"), true); return }
        task("Saving", { _ ->
            val bytes = contentResolver.openInputStream(pdf.uri)?.use { it.readBytes() }
                ?: throw java.io.IOException("Could not read the scan")
            OutputSaver.save(this, "scan_${stamp()}.pdf", bytes)
        }) { showSaved(it) }
    }

    // ---------- Office ke PDF ----------

    private fun onOfficePicked(uri: Uri) {
        val name = nameOf(uri)
        val ext = name.substringAfterLast('.', "").lowercase()
        val want = when (mode) { "word2pdf" -> "docx"; "ppt2pdf" -> "pptx"; else -> "xlsx" }
        if (ext != want) {
            fail(java.io.IOException(
                if (ext == "doc" || ext == "ppt" || ext == "xls")
                    "Old .$ext files are not supported. Open it in Office and save it as .$want, then try again."
                else "Please choose a .$want file."
            ), true)
            return
        }
        val base = baseName(name)
        task("Converting", { _ ->
            val data = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw java.io.IOException("Could not read the selected file")
            val sink = AndroidSink(this)
            try {
                when (mode) {
                    "word2pdf" -> DocxToPdf.convert(data, sink)
                    "ppt2pdf" -> PptxToPdf.convert(data, sink)
                    else -> XlsxToPdf.convert(data, sink)
                }
                sink.finish()
                if (sink.pageCount == 0) throw java.io.IOException("The file has no content to convert")
                val out = File(cacheDir, "conv_${System.nanoTime()}.pdf")
                out.outputStream().use { sink.doc.writeTo(it) }
                OutputSaver.save(this, "$base.pdf", out)
            } finally {
                sink.doc.close()
            }
        }) { showSaved(it) }
    }

    // ---------- HTML ke PDF ----------

    private fun chooseHtml() {
        MaterialAlertDialogBuilder(this)
            .setTitle("HTML to PDF")
            .setItems(arrayOf("Choose an HTML file", "Enter a web address")) { _, w ->
                if (w == 0) pickHtml.launch(arrayOf("text/html", "application/xhtml+xml")) else askUrl()
            }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun askUrl() {
        val et = EditText(this).apply { hint = "https://example.com"; setSingleLine(true) }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(et) }
        MaterialAlertDialogBuilder(this)
            .setTitle("Web address")
            .setView(box)
            .setPositiveButton("Convert") { _, _ ->
                var u = et.text.toString().trim()
                if (u.isEmpty()) { finish(); return@setPositiveButton }
                if (!u.contains("://")) u = "https://$u"
                renderWeb(safe(u.substringAfter("://").substringBefore('/')), { it.loadUrl(u) })
            }
            .setNegativeButton(R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun onHtmlPicked(uri: Uri) {
        val name = baseName(nameOf(uri))
        val html = try {
            contentResolver.openInputStream(uri)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
        } catch (e: Exception) {
            fail(e, true); return
        }
        renderWeb(name, { it.loadDataWithBaseURL("about:blank", html, "text/html", "UTF-8", null) })
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun renderWeb(name: String, load: (WebView) -> Unit) {
        busy("Rendering page…")
        val wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        content.addView(wv, FrameLayout.LayoutParams(-1, -1))
        wv.webViewClient = object : WebViewClient() {
            var started = false
            override fun onPageFinished(view: WebView, url: String?) {
                if (started) return
                started = true
                view.postDelayed({ printWeb(view, name) }, 800)
            }
        }
        load(wv)
    }

    private fun printWeb(wv: WebView, name: String) {
        val tmp = File(cacheDir, "html_${System.nanoTime()}.pdf")
        try {
            android.print.PdfPrint.print(wv.createPrintDocumentAdapter(name), tmp, object : android.print.PdfPrint.Done {
                override fun ok() {
                    runOnUiThread {
                        content.removeView(wv)
                        wv.destroy()
                        task("Saving", { _ -> OutputSaver.save(this@ToolsActivity, "$name.pdf", tmp) }) { showSaved(it) }
                    }
                }

                override fun fail(message: String) {
                    runOnUiThread { fallbackPrint(wv, name) }
                }
            })
        } catch (e: Throwable) {
            fallbackPrint(wv, name)
        }
    }

    private fun fallbackPrint(wv: WebView, name: String) {
        idle()
        try {
            val pm = getSystemService(PRINT_SERVICE) as PrintManager
            pm.print(name, wv.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
            Toast.makeText(this, "Choose “Save as PDF” in the print screen", Toast.LENGTH_LONG).show()
        } catch (e: Throwable) {
            fail(e, true)
        }
    }
}
