package com.elena.pdfviewer

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min

class EditorActivity : AppCompatActivity(), EditCanvasView.Listener {

    private lateinit var canvas: EditCanvasView
    private lateinit var progress: ProgressBar
    private lateinit var pageLabel: TextView
    private lateinit var contextScroll: View
    private lateinit var contextBar: LinearLayout
    private lateinit var toolBar: LinearLayout
    private val toolViews = HashMap<Tool, TextView>()
    private var defaultTextColor = Color.BLACK

    private val model = EditModel()
    private lateinit var engine: PdfEngine
    private lateinit var srcUri: Uri
    private lateinit var work: File
    private var srcName = "document.pdf"

    private var renderer: PdfRenderer? = null
    private var rpfd: ParcelFileDescriptor? = null
    private var pageCount = 0
    private var pageIndex = 0
    private var pageWpt = 1f
    private var pageHpt = 1f
    private var pageBitmap: Bitmap? = null
    private var ppp = 1f
    private var pageOps = false
    private var busy = false
    private val infoCache = HashMap<Int, PageInfo>()
    private val lock = Any()
    private var pendingOut: File? = null
    private var lastFamily = 0

    private val palette = intArrayOf(
        0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFD32F2F.toInt(), 0xFFF57C00.toInt(),
        0xFFFBC02D.toInt(), 0xFF388E3C.toInt(), 0xFF1976D2.toInt(), 0xFF7B1FA2.toInt(), 0xFF616161.toInt()
    )

    private val pickImageAdd =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) addImage(uri) }
    private val pickImageReplace =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) replaceImage(uri) }
    private val pickPdf =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) mergePdf(uri) }
    private val createDoc =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri -> onCreateDocResult(uri) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)
        val u = intent?.data
        if (u == null) {
            finish()
            return
        }
        srcUri = u
        srcName = intent.getStringExtra("name") ?: "document.pdf"

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.title = srcName
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }

        canvas = findViewById(R.id.canvas)
        progress = findViewById(R.id.progress)
        pageLabel = findViewById(R.id.pageLabel)
        contextScroll = findViewById(R.id.contextScroll)
        contextBar = findViewById(R.id.contextBar)
        toolBar = findViewById(R.id.toolBar)
        canvas.model = model
        canvas.listener = this
        defaultTextColor = pageLabel.currentTextColor

        engine = PdfEngine(applicationContext)
        work = File(cacheDir, "edit_work.pdf")

        findViewById<View>(R.id.prev).setOnClickListener { if (!busy) showPage(pageIndex - 1) }
        findViewById<View>(R.id.next).setOnClickListener { if (!busy) showPage(pageIndex + 1) }
        buildToolBar()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (hasChanges()) confirmDiscard() else finish()
            }
        })

        loadDoc()
    }

    // ------------------------------------------------------------------ Alat

    private fun tbButton(parent: LinearLayout, label: String, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = label
        tv.textSize = 14f
        tv.setPadding(dp(14), dp(12), dp(14), dp(12))
        tv.gravity = Gravity.CENTER
        tv.isClickable = true
        val out = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
        tv.setBackgroundResource(out.resourceId)
        tv.setOnClickListener { onClick() }
        parent.addView(tv)
        return tv
    }

    private fun buildToolBar() {
        fun toolBtn(t: Tool, label: String) {
            toolViews[t] = tbButton(toolBar, label) { setTool(t) }
        }
        toolBtn(Tool.SELECT, "Select")
        toolBtn(Tool.TEXT, "Text")
        tbButton(toolBar, "Image") { pickImageAdd.launch("image/*") }
        toolBtn(Tool.PEN, "Pen")
        toolBtn(Tool.HIGHLIGHT, "Highlight")
        val shapeBtn = tbButton(toolBar, "Shape") { }
        toolViews[Tool.SHAPE] = shapeBtn
        shapeBtn.setOnClickListener { showShapeMenu(shapeBtn) }
        tbButton(toolBar, "Table") { showInsertTable() }
        toolBtn(Tool.WHITEOUT, "Whiteout")
        tbButton(toolBar, "Style") { showStyleDialog() }
        setTool(Tool.SELECT)
    }

    private fun setTool(t: Tool) {
        canvas.tool = t
        for ((k, v) in toolViews) {
            val on = k == t
            v.setTextColor(if (on) 0xFF1565C0.toInt() else defaultTextColor)
            v.setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    private fun showShapeMenu(anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 1, 0, "Rectangle")
        pm.menu.add(0, 2, 1, "Ellipse")
        pm.menu.add(0, 3, 2, "Line")
        pm.menu.add(0, 4, 3, "Arrow")
        pm.setOnMenuItemClickListener {
            canvas.shapeKind = when (it.itemId) {
                1 -> ShapeKind.RECT
                2 -> ShapeKind.ELLIPSE
                3 -> ShapeKind.LINE
                else -> ShapeKind.ARROW
            }
            setTool(Tool.SHAPE)
            true
        }
        pm.show()
    }

    // ------------------------------------------------------------------ Menu

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.editor, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_undo -> {
                if (model.undo()) {
                    canvas.select(null)
                    canvas.invalidate()
                }
            }
            R.id.action_redo -> {
                if (model.redo()) {
                    canvas.select(null)
                    canvas.invalidate()
                }
            }
            R.id.action_save -> onSave()
            R.id.action_rotate -> pageOp({ i, _ -> i }) { s, d, i -> engine.rotatePage(s, d, i) }
            R.id.action_delete_page -> {
                if (pageCount <= 1) {
                    toast("Cannot delete the only page")
                } else {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("Delete page ${pageIndex + 1}?")
                        .setMessage("Pending edits are applied first. This cannot be undone with Undo.")
                        .setPositiveButton("Delete") { _, _ ->
                            pageOp({ i, n -> min(i, n - 1) }) { s, d, i -> engine.deletePage(s, d, i) }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            R.id.action_blank -> pageOp({ i, _ -> i + 1 }) { s, d, i -> engine.insertBlankAfter(s, d, i) }
            R.id.action_up -> pageOp({ i, _ -> max(0, i - 1) }) { s, d, i -> engine.movePage(s, d, i, -1) }
            R.id.action_down -> pageOp({ i, _ -> i + 1 }) { s, d, i -> engine.movePage(s, d, i, 1) }
            R.id.action_merge -> pickPdf.launch(arrayOf("application/pdf"))
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    // ------------------------------------------------------------------ Muat dokumen / halaman

    private fun setBusy(b: Boolean) {
        busy = b
        progress.visibility = if (b) View.VISIBLE else View.GONE
    }

    private fun hasChanges() = model.effective().isNotEmpty() || pageOps

    private fun closeAllLocked() {
        try {
            renderer?.close()
        } catch (_: Exception) {
        }
        renderer = null
        try {
            rpfd?.close()
        } catch (_: Exception) {
        }
        rpfd = null
        engine.close()
    }

    private fun openAllLocked() {
        engine.open(work)
        val fd = ParcelFileDescriptor.open(work, ParcelFileDescriptor.MODE_READ_ONLY)
        rpfd = fd
        val r = PdfRenderer(fd)
        renderer = r
        pageCount = r.pageCount
        infoCache.clear()
    }

    private fun loadDoc() {
        setBusy(true)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val input = contentResolver.openInputStream(srcUri) ?: throw java.io.IOException("No data")
                    input.use { i -> work.outputStream().use { o -> i.copyTo(o) } }
                    synchronized(lock) { openAllLocked() }
                }
                setBusy(false)
                showPage(0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast("Cannot edit this PDF (password-protected or damaged)")
                finish()
            }
        }
    }

    private fun renderPageLocked(index: Int): Triple<Bitmap, Float, Float> {
        val r = renderer ?: throw IllegalStateException("No renderer")
        val p = r.openPage(index)
        try {
            val w = p.width.toFloat()
            val h = p.height.toFloat()
            val k = minOf(4f, 2600f / w, 4000f / h)
            val bw = (w * k).toInt().coerceAtLeast(1)
            val bh = (h * k).toInt().coerceAtLeast(1)
            val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.WHITE)
            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return Triple(b, w, h)
        } finally {
            p.close()
        }
    }

    private fun showPage(i: Int) {
        if (i < 0 || i >= pageCount) return
        setBusy(true)
        lifecycleScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    synchronized(lock) {
                        val rp = renderPageLocked(i)
                        val inf = infoCache[i] ?: engine.analyze(i).also { infoCache[i] = it }
                        rp to inf
                    }
                }
                val rp = res.first
                val inf = res.second
                pageIndex = i
                pageBitmap = rp.first
                pageWpt = rp.second
                pageHpt = rp.third
                ppp = rp.first.width / rp.second
                canvas.setPage(rp.first, rp.second, rp.third, inf, i)
                updatePageLabel()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast("Could not show this page")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun updatePageLabel() {
        pageLabel.text = "Page ${pageIndex + 1} / $pageCount"
    }

    // ------------------------------------------------------------------ Operasi halaman

    private fun pageOp(newIndex: (Int, Int) -> Int, op: (File, File, Int) -> Unit) {
        if (busy) return
        setBusy(true)
        val pending = model.effective()
        val idx = pageIndex
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    synchronized(lock) {
                        closeAllLocked()
                        val t1 = File(cacheDir, "edit_t1.pdf")
                        val t2 = File(cacheDir, "edit_t2.pdf")
                        val srcForOp: File
                        if (pending.isNotEmpty()) {
                            engine.applyEdits(work, t1, pending)
                            srcForOp = t1
                        } else {
                            srcForOp = work
                        }
                        op(srcForOp, t2, idx)
                        t2.copyTo(work, overwrite = true)
                        openAllLocked()
                    }
                }
                model.clear()
                canvas.select(null)
                pageOps = true
                pageIndex = newIndex(idx, pageCount).coerceIn(0, max(0, pageCount - 1))
                setBusy(false)
                showPage(pageIndex)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast("Operation failed: ${e.message}")
                withContext(Dispatchers.IO) {
                    synchronized(lock) {
                        try {
                            closeAllLocked()
                            openAllLocked()
                        } catch (_: Exception) {
                        }
                    }
                }
                setBusy(false)
                showPage(pageIndex.coerceIn(0, max(0, pageCount - 1)))
            }
        }
    }

    private fun mergePdf(uri: Uri) {
        val other = File(cacheDir, "edit_merge.pdf")
        pageOp({ i, _ -> i }) { s, d, _ ->
            val input = contentResolver.openInputStream(uri) ?: throw java.io.IOException("Cannot read the PDF")
            input.use { i -> other.outputStream().use { o -> i.copyTo(o) } }
            engine.merge(s, other, d)
        }
    }

    // ------------------------------------------------------------------ Callback kanvas

    override fun onSelectionChanged(item: Item?) {
        contextBar.removeAllViews()
        if (item == null) {
            contextScroll.visibility = View.GONE
            return
        }
        contextScroll.visibility = View.VISIBLE
        when (item) {
            is TextItem -> tbButton(contextBar, "Edit text") { showTextDialog(item, false) }
            is ImageItem -> tbButton(contextBar, "Replace image") { pickImageReplace.launch("image/*") }
            is TableItem -> {
                tbButton(contextBar, "Edit cells") { showTableEditor(item) }
                tbButton(contextBar, "Style") { showStyleDialog() }
            }
            is ShapeItem -> tbButton(contextBar, "Style") { showStyleDialog() }
            is InkItem -> tbButton(contextBar, "Style") { showStyleDialog() }
        }
        tbButton(contextBar, "Duplicate") { duplicate(item) }
        tbButton(contextBar, "Delete") { deleteItem(item) }
    }

    override fun onTapRun(run: TextRun) {
        val bmp = pageBitmap ?: return
        val bg = ColorSampler.background(bmp, run.rect, ppp)
        val fg = ColorSampler.text(bmp, run.rect, ppp, bg)
        val cover = RectF(run.rect)
        cover.inset(-1f, -1f)
        val item = TextItem(
            pageIndex, run.rect.left, run.rect.top, run.text, run.size, fg,
            run.bold, run.italic, run.family, cover, bg
        )
        showTextDialog(item, true)
    }

    override fun onTapImage(box: RectF) {
        val bmp = pageBitmap ?: return
        val l = (box.left * ppp).toInt().coerceIn(0, bmp.width - 1)
        val t = (box.top * ppp).toInt().coerceIn(0, bmp.height - 1)
        val w = ((box.right - box.left) * ppp).toInt().coerceIn(1, bmp.width - l)
        val h = ((box.bottom - box.top) * ppp).toInt().coerceIn(1, bmp.height - t)
        val crop = Bitmap.createBitmap(bmp, l, t, w, h)
        val bg = ColorSampler.background(bmp, box, ppp)
        val item = ImageItem(pageIndex, RectF(box), crop, RectF(box), bg, true)
        model.checkpoint()
        model.items.add(item)
        canvas.select(item)
    }

    override fun onTapText(x: Float, y: Float) {
        val item = TextItem(pageIndex, x, y - 7f, "", 14f, Color.BLACK, false, false, lastFamily, null, Color.WHITE)
        showTextDialog(item, true)
    }

    override fun onTapItem(item: Item) {
        when (item) {
            is TextItem -> showTextDialog(item, false)
            is TableItem -> showTableEditor(item)
            is ShapeItem -> showStyleDialog()
            is InkItem -> showStyleDialog()
            else -> {}
        }
    }

    override fun onModelChanged() {}

    private fun deleteItem(item: Item) {
        model.checkpoint()
        if (item is ImageItem && item.cover != null) {
            item.hidden = true
        } else if (item is TextItem && item.cover != null) {
            item.text = ""
        } else {
            model.items.remove(item)
        }
        canvas.select(null)
    }

    private fun duplicate(item: Item) {
        val c = item.copy()
        c.move(12f, 12f)
        if (c is TextItem) c.cover = null
        if (c is ImageItem) {
            c.cover = null
            c.hidden = false
        }
        model.checkpoint()
        model.items.add(c)
        canvas.select(c)
    }

    // ------------------------------------------------------------------ Dialog bantuan

    private fun colorRow(initial: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        var cur = initial or (0xFF shl 24)
        val views = ArrayList<View>()
        fun refresh() {
            for (i in views.indices) {
                val gd = GradientDrawable()
                gd.shape = GradientDrawable.OVAL
                gd.setColor(palette[i])
                val selected = palette[i] == cur
                gd.setStroke(dp(if (selected) 3 else 1), if (selected) 0xFF1565C0.toInt() else 0xFF9E9E9E.toInt())
                views[i].background = gd
            }
        }
        for (i in palette.indices) {
            val v = View(this)
            val lp = LinearLayout.LayoutParams(dp(32), dp(32))
            lp.setMargins(dp(3), dp(6), dp(3), dp(6))
            v.layoutParams = lp
            v.setOnClickListener {
                cur = palette[i]
                onPick(palette[i])
                refresh()
            }
            views.add(v)
            row.addView(v)
        }
        refresh()
        val sc = HorizontalScrollView(this)
        sc.addView(row)
        return sc
    }

    private fun seek(max: Int, progress: Int, label: (Int) -> String): Pair<SeekBar, TextView> {
        val tv = TextView(this)
        val sb = SeekBar(this)
        sb.max = max
        sb.progress = progress.coerceIn(0, max)
        tv.text = label(sb.progress)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                tv.text = label(p)
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        return sb to tv
    }

    // ------------------------------------------------------------------ Dialog teks

    private fun showTextDialog(item: TextItem, isNew: Boolean) {
        val orig = item.copy() as TextItem
        var color = item.color
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(8), dp(20), 0)

        val et = EditText(this)
        et.setText(item.text)
        et.minLines = 2
        et.gravity = Gravity.TOP or Gravity.START
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        et.setSelection(et.text.length)
        root.addView(et)

        val (sb, sizeLabel) = seek(116, (item.size - 4f).toInt()) { "Size: ${it + 4} pt" }
        root.addView(sizeLabel)
        root.addView(sb)

        val styleRow = LinearLayout(this)
        styleRow.orientation = LinearLayout.HORIZONTAL
        val bold = CheckBox(this)
        bold.text = "Bold"
        bold.isChecked = item.bold
        val italic = CheckBox(this)
        italic.text = "Italic"
        italic.isChecked = item.italic
        styleRow.addView(bold)
        styleRow.addView(italic)
        root.addView(styleRow)

        val fam = RadioGroup(this)
        fam.orientation = RadioGroup.HORIZONTAL
        for (i in Fonts.families.indices) {
            val rb = RadioButton(this)
            rb.id = 100 + i
            rb.text = Fonts.families[i]
            fam.addView(rb)
        }
        fam.check(100 + item.family.coerceIn(0, 2))
        root.addView(fam)
        root.addView(colorRow(color) { color = it })

        val scroll = ScrollView(this)
        scroll.addView(root)

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (isNew && item.cover == null) "Add text" else "Edit text")
            .setView(scroll)
            .setPositiveButton("OK") { _, _ ->
                val newText = et.text.toString()
                val size = (sb.progress + 4).toFloat()
                val family = (fam.checkedRadioButtonId - 100).coerceIn(0, 2)
                val changed = newText != orig.text || size != orig.size || color != orig.color ||
                    bold.isChecked != orig.bold || italic.isChecked != orig.italic || family != orig.family
                lastFamily = family
                if (!changed) return@setPositiveButton
                if (isNew && newText.isEmpty() && item.cover == null) return@setPositiveButton
                model.checkpoint()
                item.text = newText
                item.size = size
                item.color = color
                item.bold = bold.isChecked
                item.italic = italic.isChecked
                item.family = family
                if (isNew) {
                    model.items.add(item)
                } else if (newText.isEmpty() && item.cover == null) {
                    model.items.remove(item)
                }
                if (newText.isEmpty()) canvas.select(null) else canvas.select(item)
                canvas.invalidate()
            }
            .setNegativeButton("Cancel", null)
        if (!isNew || item.cover != null) {
            builder.setNeutralButton("Delete") { _, _ ->
                model.checkpoint()
                if (item.cover != null) {
                    item.text = ""
                    if (isNew) model.items.add(item)
                } else {
                    model.items.remove(item)
                }
                canvas.select(null)
            }
        }
        val dlg = builder.create()
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        et.requestFocus()
    }

    // ------------------------------------------------------------------ Dialog gaya

    private fun showStyleDialog() {
        val sel = canvas.selected
        val isHl = sel == null && canvas.tool == Tool.HIGHLIGHT
        val startColor: Int = when (sel) {
            is ShapeItem -> if (sel.color != 0) sel.color else sel.fill
            is InkItem -> sel.color
            is TableItem -> sel.lineColor
            else -> if (isHl) canvas.hlColor else canvas.penColor
        }
        var color = startColor or (0xFF shl 24)
        val width0 = when (sel) {
            is ShapeItem -> sel.width
            is InkItem -> sel.width
            else -> canvas.penWidth
        }
        val canFill = sel is ShapeItem && (sel.kind == ShapeKind.RECT || sel.kind == ShapeKind.ELLIPSE) && sel.color != 0

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(8), dp(20), dp(4))
        root.addView(colorRow(color) { color = it })
        val (sb, label) = seek(38, ((width0 - 0.5f) * 2f).toInt()) { "Line width: ${(it / 2f + 0.5f)} pt" }
        if (!isHl) {
            root.addView(label)
            root.addView(sb)
        }
        val fillCb = CheckBox(this)
        fillCb.text = "Fill shape"
        fillCb.isChecked = sel is ShapeItem && sel.fill != 0
        if (canFill) root.addView(fillCb)

        MaterialAlertDialogBuilder(this)
            .setTitle("Style")
            .setView(root)
            .setPositiveButton("OK") { _, _ ->
                val w = sb.progress / 2f + 0.5f
                if (sel != null) {
                    model.checkpoint()
                    when (sel) {
                        is ShapeItem -> {
                            if (sel.color != 0) {
                                sel.color = color
                                sel.width = w
                                sel.fill = if (canFill && fillCb.isChecked) color else 0
                            } else {
                                val a = Color.alpha(sel.fill)
                                sel.fill = (color and 0xFFFFFF) or (a shl 24)
                            }
                        }
                        is InkItem -> {
                            sel.color = color
                            sel.width = w
                        }
                        is TableItem -> sel.lineColor = color
                        else -> {}
                    }
                }
                if (canvas.tool == Tool.HIGHLIGHT) {
                    canvas.hlColor = (color and 0xFFFFFF) or (0x66 shl 24)
                } else {
                    canvas.penColor = color
                    canvas.penWidth = w
                }
                canvas.invalidate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------------ Jadual

    private fun showInsertTable() {
        val rowsP = NumberPicker(this)
        rowsP.minValue = 1
        rowsP.maxValue = 30
        rowsP.value = 3
        val colsP = NumberPicker(this)
        colsP.minValue = 1
        colsP.maxValue = 10
        colsP.value = 3
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        fun col(label: String, p: NumberPicker) {
            val c = LinearLayout(this)
            c.orientation = LinearLayout.VERTICAL
            c.gravity = Gravity.CENTER_HORIZONTAL
            c.setPadding(dp(24), dp(8), dp(24), dp(8))
            val tv = TextView(this)
            tv.text = label
            c.addView(tv)
            c.addView(p)
            row.addView(c)
        }
        col("Rows", rowsP)
        col("Columns", colsP)
        MaterialAlertDialogBuilder(this)
            .setTitle("Insert table")
            .setView(row)
            .setPositiveButton("Insert") { _, _ ->
                val rows = rowsP.value
                val cols = colsP.value
                val c = canvas.viewCenterInPage()
                val w = min(pageWpt * 0.8f, cols * 90f)
                val h = min(pageHpt * 0.8f, rows * 24f)
                val rect = RectF(c.x - w / 2f, c.y - h / 2f, c.x + w / 2f, c.y + h / 2f)
                val item = TableItem(
                    pageIndex, rect, rows, cols,
                    Array(rows) { Array(cols) { "" } }, 11f, Color.BLACK, Color.BLACK
                )
                model.checkpoint()
                model.items.add(item)
                setTool(Tool.SELECT)
                canvas.select(item)
                showTableEditor(item)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showTableEditor(t: TableItem) {
        val w = t.copy() as TableItem
        val grid = TableLayout(this)
        val fields = ArrayList<ArrayList<EditText>>()

        fun collect() {
            for (r in 0 until w.rows) for (c in 0 until w.cols) w.cells[r][c] = fields[r][c].text.toString()
        }

        fun rebuild() {
            grid.removeAllViews()
            fields.clear()
            for (r in 0 until w.rows) {
                val tr = TableRow(this)
                val rowF = ArrayList<EditText>()
                for (c in 0 until w.cols) {
                    val e = EditText(this)
                    e.setText(w.cells[r][c])
                    e.minWidth = dp(90)
                    e.textSize = 14f
                    e.maxLines = 3
                    rowF.add(e)
                    tr.addView(e)
                }
                fields.add(rowF)
                grid.addView(tr)
            }
        }
        rebuild()

        val btns = LinearLayout(this)
        btns.orientation = LinearLayout.HORIZONTAL
        fun mk(label: String, f: () -> Unit) {
            tbButton(btns, label) {
                collect()
                f()
                rebuild()
            }
        }
        mk("+ Row") { w.resize(w.rows + 1, w.cols) }
        mk("- Row") { if (w.rows > 1) w.resize(w.rows - 1, w.cols) }
        mk("+ Col") { w.resize(w.rows, w.cols + 1) }
        mk("- Col") { if (w.cols > 1) w.resize(w.rows, w.cols - 1) }

        val hs = HorizontalScrollView(this)
        hs.addView(grid)
        val sv = ScrollView(this)
        sv.addView(hs)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.addView(HorizontalScrollView(this).also { it.addView(btns) })
        root.addView(sv)
        root.setPadding(dp(12), dp(4), dp(12), 0)

        MaterialAlertDialogBuilder(this)
            .setTitle("Edit table")
            .setView(root)
            .setPositiveButton("OK") { _, _ ->
                collect()
                model.checkpoint()
                t.rows = w.rows
                t.cols = w.cols
                t.cells = w.cells
                canvas.invalidate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------------ Imej

    private fun decodeBitmap(uri: Uri, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxDim * 2) sample *= 2
        val o = BitmapFactory.Options()
        o.inSampleSize = sample
        var bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) } ?: return null
        val orient = try {
            contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val m = Matrix()
        when (orient) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
        }
        val big = max(bmp.width, bmp.height)
        if (big > maxDim) {
            val k = maxDim.toFloat() / big
            m.postScale(k, k)
        }
        if (!m.isIdentity) {
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        }
        return bmp
    }

    private fun addImage(uri: Uri) {
        lifecycleScope.launch {
            try {
                val bmp = withContext(Dispatchers.IO) { decodeBitmap(uri, 2000) }
                if (bmp == null) {
                    toast("Could not read this image")
                    return@launch
                }
                val c = canvas.viewCenterInPage()
                var w = min(pageWpt * 0.5f, bmp.width.toFloat())
                var h = w * bmp.height / bmp.width
                if (h > pageHpt * 0.8f) {
                    h = pageHpt * 0.8f
                    w = h * bmp.width / bmp.height
                }
                val r = RectF(c.x - w / 2f, c.y - h / 2f, c.x + w / 2f, c.y + h / 2f)
                val item = ImageItem(pageIndex, r, bmp, null, Color.WHITE, !bmp.hasAlpha())
                model.checkpoint()
                model.items.add(item)
                setTool(Tool.SELECT)
                canvas.select(item)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast("Could not add this image")
            }
        }
    }

    private fun replaceImage(uri: Uri) {
        val item = canvas.selected as? ImageItem ?: return
        lifecycleScope.launch {
            try {
                val bmp = withContext(Dispatchers.IO) { decodeBitmap(uri, 2000) }
                if (bmp == null) {
                    toast("Could not read this image")
                    return@launch
                }
                model.checkpoint()
                val r = item.rect
                val k = min(r.width() / bmp.width, r.height() / bmp.height)
                val nw = bmp.width * k
                val nh = bmp.height * k
                item.rect = RectF(r.centerX() - nw / 2f, r.centerY() - nh / 2f, r.centerX() + nw / 2f, r.centerY() + nh / 2f)
                item.bitmap = bmp
                item.photo = !bmp.hasAlpha()
                item.replaced = true
                item.hidden = false
                canvas.invalidate()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast("Could not replace this image")
            }
        }
    }

    // ------------------------------------------------------------------ Simpan

    private fun confirmDiscard() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Discard changes?")
            .setMessage("You have unsaved edits.")
            .setPositiveButton("Discard") { _, _ -> finish() }
            .setNegativeButton("Keep editing", null)
            .show()
    }

    private fun onSave() {
        if (busy) return
        if (!hasChanges()) {
            toast("No changes to save")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Save changes")
            .setMessage("Replace the original file, or keep it and save a copy?")
            .setPositiveButton("Replace original") { _, _ -> doSave(true) }
            .setNegativeButton("Save a copy") { _, _ -> doSave(false) }
            .setNeutralButton("Cancel", null)
            .show()
    }

    private fun copyName(): String {
        val base = srcName.removeSuffix(".pdf").removeSuffix(".PDF")
        return base + "_edited.pdf"
    }

    private fun doSave(replace: Boolean) {
        if (busy) return
        setBusy(true)
        val pending = model.effective()
        lifecycleScope.launch {
            try {
                val out = File(cacheDir, "edit_out.pdf")
                withContext(Dispatchers.IO) {
                    synchronized(lock) { engine.applyEdits(work, out, pending) }
                }
                if (replace) {
                    val ok = withContext(Dispatchers.IO) {
                        try {
                            val os = contentResolver.openOutputStream(srcUri, "wt")
                            if (os == null) {
                                false
                            } else {
                                os.use { o -> out.inputStream().use { it.copyTo(o) } }
                                true
                            }
                        } catch (e: Exception) {
                            false
                        }
                    }
                    if (ok) {
                        finishWith(srcUri, true)
                    } else {
                        setBusy(false)
                        MaterialAlertDialogBuilder(this@EditorActivity)
                            .setTitle("Cannot replace this file")
                            .setMessage("This app has no permission to overwrite it. Save a copy instead?")
                            .setPositiveButton("Save a copy") { _, _ ->
                                pendingOut = out
                                createDoc.launch(copyName())
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                } else {
                    setBusy(false)
                    pendingOut = out
                    createDoc.launch(copyName())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                setBusy(false)
                toast("Save failed: ${e.message}")
            }
        }
    }

    private fun onCreateDocResult(uri: Uri?) {
        val out = pendingOut
        if (uri == null || out == null) {
            toast("Save cancelled")
            return
        }
        setBusy(true)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val os = contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("Cannot write")
                    os.use { o -> out.inputStream().use { it.copyTo(o) } }
                }
                finishWith(uri, false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                setBusy(false)
                toast("Save failed: ${e.message}")
            }
        }
    }

    private fun finishWith(uri: Uri, replaced: Boolean) {
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: Exception) {
        }
        val res = Intent()
        res.data = uri
        res.putExtra("replaced", replaced)
        res.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        setResult(RESULT_OK, res)
        toast(if (replaced) "Original file replaced" else "Copy saved")
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        synchronized(lock) { closeAllLocked() }
    }
}
