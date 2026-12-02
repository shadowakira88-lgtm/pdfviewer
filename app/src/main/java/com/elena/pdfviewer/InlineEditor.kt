package com.elena.pdfviewer

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import com.elena.pdfviewer.conv.DocxEditor
import com.elena.pdfviewer.conv.XlsxEditor
import com.elena.pdfviewer.conv.XlsxToPdf
import kotlin.math.max
import kotlin.math.min

/**
 * Suntingan terus pada paparan dokumen: ketik teks (Word) atau sel (Excel), kotak edit
 * muncul tepat di situ. Perubahan dikenakan pada DocxEditor/XlsxEditor dan halaman dirender semula.
 */
class InlineEditor(
    private val act: Activity,
    private val root: FrameLayout,
    private val rv: ZoomRecyclerView,
    private val llm: LinearLayoutManager,
    private val isDocx: Boolean,
    val docx: DocxEditor?,
    val xlsx: XlsxEditor?,
    /** Dipanggil bila ada perubahan sebenar; aktiviti menukar semula dan render semula. */
    private val onChanged: () -> Unit
) {
    var hits: List<AndroidSink.Hit> = emptyList()
    var sizes: List<FloatArray> = emptyList()
    var dirty = false
        private set

    private val d = act.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val imm = act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private var box: EditText? = null
    private var targetId = -1L
    private var targetPage = 0
    private var original = ""
    private var bottomInset = 0
    private var barHeightTop = 0

    private val fmtBar: LinearLayout = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(0xFF263238.toInt())
        visibility = View.GONE
        elevation = dp(8).toFloat()
    }

    init {
        fun btn(label: String, style: Int, onClick: () -> Unit): TextView = TextView(act).apply {
            text = label
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT, style)
            textSize = 17f
            gravity = Gravity.CENTER
            minWidth = dp(52)
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { onClick() }
        }
        if (isDocx) {
            fmtBar.addView(btn("B", Typeface.BOLD) { toggle("w:b") }, LinearLayout.LayoutParams(-2, -1))
            fmtBar.addView(btn("I", Typeface.ITALIC) { toggle("w:i") }, LinearLayout.LayoutParams(-2, -1))
            fmtBar.addView(btn("U", Typeface.NORMAL) { toggle("w:u") }, LinearLayout.LayoutParams(-2, -1))
        }
        fmtBar.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
        fmtBar.addView(btn("Done  ✓", Typeface.BOLD) { close(true) }, LinearLayout.LayoutParams(-2, -1))
        root.addView(fmtBar, FrameLayout.LayoutParams(-1, dp(48), Gravity.BOTTOM))
    }

    val isEditing get() = box != null

    fun setInsets(top: Int, bottom: Int) {
        barHeightTop = top
        bottomInset = bottom
        (fmtBar.layoutParams as FrameLayout.LayoutParams).bottomMargin = bottom
        fmtBar.requestLayout()
        if (box != null) box!!.post { ensureVisible() }
    }

    // ---------- Ketikan ----------

    /** Pulangkan true jika ketikan dikendalikan. */
    fun handleTap(x: Float, y: Float): Boolean {
        val cx = (x - rv.posX) / rv.scale
        val cy = y / rv.scale
        val v = rv.findChildViewUnder(cx, cy)
        val page = if (v == null) -1 else rv.getChildAdapterPosition(v)
        if (v == null || page < 0 || page >= sizes.size) {
            close(true)
            return true
        }
        val pw = sizes[page][0]
        val ph = sizes[page][1]
        val px = (cx - v.left) / v.width * pw
        val py = (cy - v.top) / v.height * ph
        var best: AndroidSink.Hit? = null
        for (h in hits) {
            if (h.page != page) continue
            if (px >= h.x - 1f && px <= h.x + h.w + 1f && py >= h.y - 0.5f && py <= h.y + h.h + 0.5f) {
                if (best == null || h.w * h.h < best.w * best.h) best = h
            }
        }
        if (best == null) {
            close(true)
            return true
        }
        if (box != null && targetId == best.id && targetPage == page) return true
        close(true)
        open(best, page, x, y)
        return true
    }

    private fun idLabelText(id: Long): String =
        if (isDocx) docx!!.paras[id.toInt()].text
        else try { xlsx!!.get(XlsxToPdf.idSheet(id), XlsxToPdf.idRow(id), XlsxToPdf.idCol(id)) } catch (e: Exception) { "" }

    private fun open(h: AndroidSink.Hit, page: Int, tapX: Float, tapY: Float) {
        targetId = h.id
        targetPage = page
        original = idLabelText(h.id)
        val et = EditText(act)
        val stroke = GradientDrawable().apply {
            setColor(Color.WHITE)
            setStroke(dp(2), 0xFF1565C0.toInt())
            cornerRadius = dp(3).toFloat()
        }
        et.background = stroke
        et.setTextColor(Color.BLACK)
        et.setPadding(dp(3), dp(1), dp(3), dp(1))
        et.setText(original)
        et.gravity = if (isDocx) Gravity.TOP or Gravity.START else Gravity.CENTER_VERTICAL or Gravity.START
        et.includeFontPadding = false
        if (isDocx) {
            et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        } else {
            et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            et.imeOptions = EditorInfo.IME_ACTION_DONE
            et.setSingleLine(true)
            et.setOnEditorActionListener { _, a, _ ->
                if (a == EditorInfo.IME_ACTION_DONE) { close(true); true } else false
            }
        }
        box = et
        root.addView(et, FrameLayout.LayoutParams(-2, -2))
        fmtBar.visibility = View.VISIBLE
        fmtBar.bringToFront()
        position()
        et.requestFocus()
        et.post {
            // letak kursor pada perkataan yang diketik
            try {
                val off = et.getOffsetForPosition(tapX - et.left, tapY - et.top)
                et.setSelection(off.coerceIn(0, et.text.length))
            } catch (_: Exception) {
            }
            imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
            ensureVisible()
        }
    }

    /** Selaraskan kotak edit dengan kedudukan semasa kandungan (gulung/zoom). */
    fun position() {
        val et = box ?: return
        if (hits.none { it.page == targetPage && it.id == targetId }) {
            hits.firstOrNull { it.id == targetId }?.let { targetPage = it.page }
        }
        val v = llm.findViewByPosition(targetPage)
        if (v == null || targetPage >= sizes.size) {
            et.visibility = View.INVISIBLE
            return
        }
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxX = 0f; var maxY = 0f
        var size = 11f
        var found = false
        for (h in hits) {
            if (h.page != targetPage || h.id != targetId) continue
            found = true
            size = h.size
            minX = min(minX, h.x); minY = min(minY, h.y)
            maxX = max(maxX, h.x + h.w); maxY = max(maxY, h.y + h.h)
        }
        if (!found) {
            et.visibility = View.INVISIBLE
            return
        }
        val pw = sizes[targetPage][0]
        val ph = sizes[targetPage][1]
        val kx = v.width / pw
        val ky = v.height / ph
        val sx = (v.left + minX * kx) * rv.scale + rv.posX
        val sy = (v.top + minY * ky) * rv.scale
        val wPx = ((maxX - minX) * kx * rv.scale).toInt()
        val hPx = ((maxY - minY) * ky * rv.scale).toInt()
        val minText = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15f, act.resources.displayMetrics)
        val textPx = max(size * kx * rv.scale, minText)
        if (et.textSize != textPx) et.setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx)
        val lp = et.layoutParams as FrameLayout.LayoutParams
        val padX = et.paddingLeft
        lp.leftMargin = (sx - padX).toInt().coerceAtLeast(0)
        lp.topMargin = (sy - et.paddingTop).toInt()
        lp.width = max(wPx + 2 * padX, dp(90)).coerceAtMost(root.width - lp.leftMargin)
        et.minHeight = hPx + et.paddingTop + et.paddingBottom
        et.layoutParams = lp
        et.visibility = View.VISIBLE
    }

    /** Pastikan kotak edit tidak terlindung oleh papan kekunci/bar. */
    fun ensureVisible() {
        val et = box ?: return
        if (et.visibility != View.VISIBLE || et.height == 0) return
        val bottomLimit = root.height - bottomInset - dp(48) - dp(6)
        val topLimit = barHeightTop + dp(6)
        val top = (et.layoutParams as FrameLayout.LayoutParams).topMargin
        val bottom = top + et.height
        val shift = when {
            bottom > bottomLimit -> bottom - bottomLimit
            top < topLimit -> top - topLimit
            else -> 0
        }
        if (shift != 0) {
            // jangan tolak kotak yang lebih tinggi daripada ruang kelihatan keluar dari atas
            val s = if (shift > 0) min(shift, max(0, top - topLimit)) else shift
            if (s != 0) rv.scrollBy(0, (s / rv.scale).toInt())
        }
    }

    // ---------- Tutup / kenakan ----------

    fun close(commit: Boolean) {
        val et = box ?: return
        val text = et.text.toString()
        box = null
        imm.hideSoftInputFromWindow(et.windowToken, 0)
        root.removeView(et)
        fmtBar.visibility = View.GONE
        if (commit && text != original) {
            if (applyText(targetId, text)) {
                dirty = true
                onChanged()
            }
        }
    }

    private fun applyText(id: Long, text: String): Boolean {
        return try {
            if (isDocx) {
                docx!!.paras[id.toInt()].text = text
            } else {
                xlsx!!.set(XlsxToPdf.idSheet(id), XlsxToPdf.idRow(id), XlsxToPdf.idCol(id), text)
            }
            true
        } catch (e: Exception) {
            android.widget.Toast.makeText(act, "Could not apply the change: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            false
        }
    }

    private fun toggle(tag: String) {
        val et = box ?: return
        val id = targetId
        val text = et.text.toString()
        try {
            if (text != original) {
                docx!!.paras[id.toInt()].text = text
                original = text
            }
            docx!!.toggle(id.toInt(), tag)
            dirty = true
            onChanged()
        } catch (e: Exception) {
            android.widget.Toast.makeText(act, "Could not apply formatting: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** Dipanggil selepas halaman dirender semula: kedudukan kotak boleh berubah. */
    fun refreshed() {
        if (box != null) box!!.post { position(); ensureVisible() }
    }

    fun destroy() {
        close(false)
        root.removeView(fmtBar)
    }
}
