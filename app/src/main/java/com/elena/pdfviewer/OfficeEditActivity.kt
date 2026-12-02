package com.elena.pdfviewer

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.elena.pdfviewer.conv.DocxEditor
import com.elena.pdfviewer.conv.XlsxEditor
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** Penyunting Word (.docx) dan Excel (.xlsx): format asal dikekalkan, hanya bahagian yang diubah ditulis semula. */
class OfficeEditActivity : AppCompatActivity() {

    private lateinit var uri: Uri
    private lateinit var kind: String
    private var name = "document"
    private var docx: DocxEditor? = null
    private var xlsx: XlsxEditor? = null
    private var txtEdit: EditText? = null
    private var txtInitial: String? = null
    private var dirty = false

    private lateinit var toolbar: MaterialToolbar
    private lateinit var content: FrameLayout
    private lateinit var overlay: FrameLayout

    private var sheetIdx = 0
    private var extraRows = 20
    private var extraCols = 0

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        uri = intent.data ?: run { finish(); return }
        kind = intent.getStringExtra("kind") ?: "docx"
        name = intent.getStringExtra("name") ?: FileActions.displayName(this, uri) ?: "document"

        val root = FrameLayout(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        toolbar = MaterialToolbar(this).apply {
            title = name
            setBackgroundColor(MaterialColors.getColor(this@OfficeEditActivity, androidx.appcompat.R.attr.colorPrimary, Color.BLUE))
            setTitleTextColor(Color.WHITE)
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            navigationIcon?.mutate()?.setTint(Color.WHITE)
            setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        content = FrameLayout(this)
        col.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))
        col.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        overlay = FrameLayout(this).apply {
            setBackgroundColor(MaterialColors.getColor(this@OfficeEditActivity, com.google.android.material.R.attr.colorSurface, Color.WHITE))
            isClickable = true
            visibility = View.GONE
            addView(ProgressBar(this@OfficeEditActivity), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        val save = toolbar.menu.add(0, 1, 0, "Save")
        save.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        save.setOnMenuItemClickListener { askSave(); true }
        if (kind == "xlsx") {
            toolbar.menu.add(0, 2, 1, "Sheets…").setOnMenuItemClickListener { pickSheet(); true }
            toolbar.menu.add(0, 3, 2, "Add 20 rows").setOnMenuItemClickListener { extraRows += 20; buildGrid(); true }
            toolbar.menu.add(0, 4, 3, "Add 5 columns").setOnMenuItemClickListener { extraCols += 5; buildGrid(); true }
        }
        toolbar.setTitleTextColor(Color.WHITE)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!dirty) { finish(); return }
                MaterialAlertDialogBuilder(this@OfficeEditActivity)
                    .setTitle("Discard changes?")
                    .setMessage("Your edits have not been saved.")
                    .setPositiveButton("Discard") { _, _ -> finish() }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        })

        load()
    }

    private fun busy(on: Boolean) {
        overlay.visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun load() {
        busy(true)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val data = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw java.io.IOException("Could not read the file")
                    when (kind) {
                        "xlsx" -> xlsx = XlsxEditor(data)
                        "txt" -> {
                            val d = if (data.size > 4_000_000) throw java.io.IOException("This text file is too large to edit (over 4 MB)") else data
                            val u = String(d, Charsets.UTF_8)
                            txtInitial = (if (u.contains('\uFFFD')) String(d, Charsets.ISO_8859_1) else u).removePrefix("\uFEFF")
                        }
                        else -> docx = DocxEditor(data)
                    }
                }
                busy(false)
                when (kind) {
                    "xlsx" -> buildGrid()
                    "txt" -> buildTxt()
                    else -> buildDoc()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                busy(false)
                MaterialAlertDialogBuilder(this@OfficeEditActivity)
                    .setTitle("Could not open for editing")
                    .setMessage(e.message ?: e.javaClass.simpleName)
                    .setPositiveButton(R.string.ok) { _, _ -> finish() }
                    .setCancelable(false)
                    .show()
            }
        }
    }

    // ---------- Teks ----------

    private fun buildTxt() {
        val et = EditText(this).apply {
            setText(txtInitial ?: "")
            gravity = Gravity.TOP or Gravity.START
            typeface = Typeface.MONOSPACE
            textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = null
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { dirty = true }
            })
        }
        txtEdit = et
        content.removeAllViews()
        content.addView(android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(et, FrameLayout.LayoutParams(-1, -1))
        }, FrameLayout.LayoutParams(-1, -1))
        dirty = false
    }

    // ---------- Word ----------

    private fun buildDoc() {
        val ed = docx ?: return
        val rv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@OfficeEditActivity)
            adapter = DocAdapter(ed, this)
            setPadding(dp(8), dp(8), dp(8), dp(24))
            clipToPadding = false
            setItemViewCacheSize(4)
        }
        content.removeAllViews()
        content.addView(rv, FrameLayout.LayoutParams(-1, -1))
    }

    private inner class DocAdapter(val ed: DocxEditor, val rv: RecyclerView) : RecyclerView.Adapter<DocAdapter.VH>() {
        inner class VH(val box: LinearLayout, val tag: TextView, val et: EditText, val actions: List<TextView>) : RecyclerView.ViewHolder(box) {
            var watcher: TextWatcher? = null
            var binding = false
        }

        override fun getItemCount() = ed.paras.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val box = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), dp(6), dp(6), dp(2))
                layoutParams = RecyclerView.LayoutParams(-1, -2)
            }
            val tag = TextView(parent.context).apply { textSize = 11f; alpha = 0.6f }
            val et = EditText(parent.context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                textSize = 15f
                hint = "(empty paragraph)"
                minLines = 1
                background = GradientDrawable().apply {
                    setStroke(dp(1), 0x44888888)
                    cornerRadius = dp(4).toFloat()
                }
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            val row = LinearLayout(parent.context).apply { orientation = LinearLayout.HORIZONTAL }
            val acts = listOf("B", "I", "U", "+ Add below", "✕ Delete").map { t ->
                TextView(parent.context).apply {
                    text = t; textSize = 13f; setPadding(dp(12), dp(8), dp(12), dp(8))
                    setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, Color.BLUE))
                    if (t.length == 1) setTypeface(typeface, Typeface.BOLD)
                    row.addView(this)
                }
            }
            box.addView(tag)
            box.addView(et, LinearLayout.LayoutParams(-1, -2))
            box.addView(row)
            return VH(box, tag, et, acts)
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            val p = ed.paras[position]
            h.watcher?.let { h.et.removeTextChangedListener(it) }
            h.binding = true
            h.et.setText(p.text)
            h.binding = false
            var style = Typeface.NORMAL
            if (ed.isOn(position, "w:b")) style = style or Typeface.BOLD
            if (ed.isOn(position, "w:i")) style = style or Typeface.ITALIC
            h.et.setTypeface(Typeface.DEFAULT, style)
            h.tag.text = if (p.inTable) "Table cell" else ""
            h.tag.visibility = if (p.inTable) View.VISIBLE else View.GONE
            val w = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (h.binding) return
                    val pos = h.bindingAdapterPosition
                    if (pos >= 0) {
                        ed.paras[pos].text = s.toString()
                        dirty = true
                    }
                }
            }
            h.watcher = w
            h.et.addTextChangedListener(w)
            fun pos() = h.bindingAdapterPosition
            h.actions[0].setOnClickListener { pos().takeIf { it >= 0 }?.let { ed.toggle(it, "w:b"); dirty = true; notifyItemChanged(it) } }
            h.actions[1].setOnClickListener { pos().takeIf { it >= 0 }?.let { ed.toggle(it, "w:i"); dirty = true; notifyItemChanged(it) } }
            h.actions[2].setOnClickListener { pos().takeIf { it >= 0 }?.let { ed.toggle(it, "w:u"); dirty = true } }
            h.actions[3].setOnClickListener {
                val i = pos()
                if (i >= 0) {
                    val n = ed.insertAfter(i)
                    dirty = true
                    notifyItemInserted(n)
                    rv.scrollToPosition(n)
                }
            }
            h.actions[4].setOnClickListener {
                val i = pos()
                if (i >= 0) {
                    dirty = true
                    if (ed.delete(i)) notifyItemRemoved(i) else notifyItemChanged(i)
                }
            }
        }
    }

    // ---------- Excel ----------

    private fun pickSheet() {
        val ed = xlsx ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle("Sheets")
            .setItems(ed.sheetNames().toTypedArray()) { _, i ->
                sheetIdx = i
                extraRows = 20
                extraCols = 0
                buildGrid()
            }
            .show()
    }

    private fun buildGrid() {
        val ed = xlsx ?: return
        val rows = min(max(ed.rows(sheetIdx), 20) + extraRows, 3000)
        val cols = min(max(ed.cols(sheetIdx), 8) + extraCols, 80)
        val cellW = dp(110)
        val headW = dp(46)
        val rv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@OfficeEditActivity)
            adapter = GridAdapter(ed, rows, cols, cellW, headW)
            setItemViewCacheSize(2)
        }
        val hsv = HorizontalScrollView(this).apply { addView(rv, FrameLayout.LayoutParams(headW + cols * cellW, -1)) }
        content.removeAllViews()
        content.addView(hsv, FrameLayout.LayoutParams(-1, -1))
        toolbar.title = name + "  ·  " + ed.sheetNames()[sheetIdx]
    }

    private inner class GridAdapter(
        val ed: XlsxEditor, val rows: Int, val cols: Int, val cellW: Int, val headW: Int
    ) : RecyclerView.Adapter<GridAdapter.VH>() {
        inner class VH(val row: LinearLayout) : RecyclerView.ViewHolder(row) {
            var binding = false
            val watchers = arrayOfNulls<TextWatcher>(cols)
        }

        override fun getItemCount() = rows + 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = RecyclerView.LayoutParams(-1, dp(42))
            }
            row.addView(TextView(parent.context).apply {
                gravity = Gravity.CENTER; textSize = 12f; setBackgroundColor(0x22888888); setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(headW, -1))
            for (c in 0 until cols) {
                if (viewType == 1) {
                    row.addView(TextView(parent.context).apply {
                        gravity = Gravity.CENTER; textSize = 12f; setBackgroundColor(0x22888888); setTypeface(typeface, Typeface.BOLD)
                        text = XlsxEditor.colName(c + 1)
                    }, LinearLayout.LayoutParams(cellW, -1))
                } else {
                    row.addView(EditText(parent.context).apply {
                        setSingleLine(true)
                        textSize = 13f
                        setSelectAllOnFocus(true)
                        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                        setPadding(dp(6), 0, dp(6), 0)
                        background = GradientDrawable().apply { setStroke(dp(1), 0x33888888) }
                    }, LinearLayout.LayoutParams(cellW, -1))
                }
            }
            return VH(row)
        }

        override fun getItemViewType(position: Int) = if (position == 0) 1 else 0

        override fun onBindViewHolder(h: VH, position: Int) {
            val head = h.row.getChildAt(0) as TextView
            head.text = if (position == 0) "" else position.toString()
            if (position == 0) return
            h.binding = true
            for (c in 0 until cols) {
                val et = h.row.getChildAt(c + 1) as EditText
                h.watchers[c]?.let { et.removeTextChangedListener(it) }
                et.setText(try { ed.get(sheetIdx, position, c + 1) } catch (_: Exception) { "" })
                val col = c + 1
                val w = object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        if (h.binding) return
                        val r = h.bindingAdapterPosition
                        if (r > 0) {
                            try { ed.set(sheetIdx, r, col, s.toString()); dirty = true } catch (_: Exception) { }
                        }
                    }
                }
                h.watchers[c] = w
                et.addTextChangedListener(w)
            }
            h.binding = false
        }
    }

    // ---------- Simpan ----------

    private fun askSave() {
        currentFocus?.clearFocus()
        MaterialAlertDialogBuilder(this)
            .setTitle("Save")
            .setItems(arrayOf("Replace original", "Save a copy")) { _, w -> save(w == 0) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun save(replace: Boolean) {
        busy(true)
        val ext = when (kind) { "xlsx" -> "xlsx"; "txt" -> "txt"; else -> "docx" }
        val txtNow = txtEdit?.text?.toString()
        val base = name.replace(Regex("\\.[A-Za-z0-9]{2,5}$"), "")
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val bytes = when (kind) {
                        "xlsx" -> xlsx!!.save()
                        "txt" -> (txtNow ?: "").toByteArray(Charsets.UTF_8)
                        else -> docx!!.save()
                    }
                    var replaced = false
                    if (replace) {
                        try {
                            contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes); replaced = true }
                        } catch (_: Exception) {
                            replaced = false
                        }
                    }
                    if (replaced) null
                    else OutputSaver.save(this@OfficeEditActivity, "${base}_edited.$ext", bytes)
                }
                busy(false)
                dirty = false
                if (result == null) {
                    setResult(RESULT_OK, Intent().putExtra("replaced", true))
                    Toast.makeText(this@OfficeEditActivity, "Saved", Toast.LENGTH_SHORT).show()
                } else {
                    setResult(RESULT_OK, Intent().setData(result.uri))
                    Toast.makeText(
                        this@OfficeEditActivity,
                        (if (replace) "Could not replace the original. " else "") + "Saved a copy to ${result.displayPath}",
                        Toast.LENGTH_LONG
                    ).show()
                }
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                busy(false)
                Toast.makeText(this@OfficeEditActivity, "Could not save: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
