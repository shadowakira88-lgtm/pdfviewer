package com.elena.pdfviewer

import android.app.RecoverableSecurityException
import android.content.ClipData
import android.content.ContentValues
import android.content.IntentSender
import android.os.Build
import android.provider.MediaStore
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val toolModes = mapOf(
        R.id.tool_merge to "merge", R.id.tool_split to "split", R.id.tool_remove to "remove",
        R.id.tool_extract to "extract", R.id.tool_organize to "organize", R.id.tool_scan to "scan",
        R.id.tool_jpg2pdf to "jpg2pdf", R.id.tool_word2pdf to "word2pdf", R.id.tool_ppt2pdf to "ppt2pdf",
        R.id.tool_excel2pdf to "excel2pdf", R.id.tool_html2pdf to "html2pdf",
        R.id.tool_pdf2jpg to "pdf2jpg", R.id.tool_pdf2word to "pdf2word", R.id.tool_pdf2ppt to "pdf2ppt",
        R.id.tool_pdf2excel to "pdf2excel", R.id.tool_pdf2pdfa to "pdf2pdfa"
    )

    private lateinit var store: RecentStore
    private lateinit var adapter: RecentAdapter
    private lateinit var empty: TextView
    private var pendingApk: File? = null

    private var renaming: RecentFile? = null
    private var pendingName: String? = null

    private val openContract = OpenDocRW()
    private val picker = registerForActivityResult(openContract) { uri ->
        if (uri != null) {
            persist(uri)
            openPdf(uri)
        }
    }

    private val grantContract = OpenDocRW()
    private val grantPicker = registerForActivityResult(grantContract) { uri ->
        val f = renaming
        val n = pendingName
        renaming = null
        pendingName = null
        if (uri != null && f != null && n != null) {
            persist(uri)
            if (uri.toString() == f.uri) {
                doRename(f, n, false)
            } else {
                toast("Please select the same file to allow renaming")
            }
        }
    }

    private fun persist(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        store = RecentStore(this)
        empty = findViewById(R.id.empty)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.inflateMenu(R.menu.main)
        toolbar.setOnMenuItemClickListener {
            val mode = toolModes[it.itemId]
            when {
                it.itemId == R.id.action_update -> {
                    checkUpdate(manual = true)
                    true
                }
                mode != null -> {
                    startActivity(Intent(this, ToolsActivity::class.java).putExtra(ToolsActivity.EXTRA_MODE, mode))
                    true
                }
                else -> false
            }
        }

        findViewById<MaterialButton>(R.id.btnOpen).setOnClickListener {
            openContract.initialUri = null
            picker.launch(arrayOf("application/pdf", ToolsActivity.DOCX, ToolsActivity.XLSX, ToolsActivity.PPTX, "text/plain"))
        }
        findViewById<TextView>(R.id.version).text =
            getString(R.string.version_fmt, BuildConfig.VERSION_NAME)

        adapter = RecentAdapter(
            onClick = { openPdf(Uri.parse(it.uri)) },
            onMore = { f, anchor -> showFileMenu(f, anchor) }
        )
        val list = findViewById<RecyclerView>(R.id.recent)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        checkUpdate(manual = false)
    }

    private fun showLastCrash() {
        val f = File(filesDir, "crash.txt")
        if (!f.exists()) return
        val text = try { f.readText() } catch (_: Exception) { "" }
        f.delete()
        if (text.isBlank()) return
        MaterialAlertDialogBuilder(this)
            .setTitle("The app closed unexpectedly last time")
            .setMessage(text.take(1200))
            .setPositiveButton("Copy details") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("crash", text))
                toast("Copied")
            }
            .setNegativeButton(R.string.ok, null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        showLastCrash()
        val apk = pendingApk
        if (apk != null && UpdateManager.canInstall(this)) {
            pendingApk = null
            UpdateManager.install(this, apk)
        }
    }

    private fun refresh() {
        val items = store.all()
        adapter.submit(items)
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openPdf(uri: Uri) {
        val i = Intent(this, ViewerActivity::class.java)
        i.data = uri
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(i)
        } catch (e: SecurityException) {
            MaterialAlertDialogBuilder(this)
                .setTitle("File no longer available")
                .setMessage(
                    "Android no longer lets this app read this file. It was probably shared from another app " +
                        "(for example WhatsApp) and the temporary access has ended.\n\n" +
                        "Open it again from that app, or remove it from the list."
                )
                .setPositiveButton("Remove from list") { _, _ ->
                    store.remove(uri.toString())
                    refresh()
                }
                .setNegativeButton(R.string.ok, null)
                .show()
        }
    }

    // ---------- Menu setiap fail: Rename / Share / Show location / Remove ----------

    private fun showFileMenu(f: RecentFile, anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 1, 0, "Rename")
        pm.menu.add(0, 2, 1, "Share")
        pm.menu.add(0, 3, 2, "Show location")
        pm.menu.add(0, 4, 3, "Remove from list")
        pm.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> askRename(f)
                2 -> try {
                    FileActions.share(this, Uri.parse(f.uri))
                } catch (e: Exception) {
                    toast("Could not share this file")
                }
                3 -> showLocation(f)
                4 -> confirmRemove(f)
            }
            true
        }
        pm.show()
    }

    private fun askRename(f: RecentFile) {
        val extRaw = Regex("\\.[A-Za-z0-9]{2,5}$").find(f.name)?.value ?: ".pdf"
        val base = f.name.removeSuffix(extRaw)
        val dens = resources.displayMetrics.density
        val et = EditText(this).apply {
            setText(base)
            setSelection(0, base.length)
            setSingleLine(true)
        }
        val ext = TextView(this).apply {
            text = extRaw
            textSize = 18f
            setPadding((2 * dens).toInt(), 0, 0, (10 * dens).toInt())
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.BOTTOM
            val pad = (20 * dens).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(et, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ext)
        }
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle("Rename file")
            .setView(row)
            .setPositiveButton("Rename") { _, _ ->
                val typed = et.text.toString().trim().removeSuffix(extRaw).replace(Regex("[\\\\/:*?\"<>|]"), "_")
                if (typed.isEmpty()) return@setPositiveButton
                val n = typed + extRaw
                if (n != f.name) doRename(f, n, true)
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        et.requestFocus()
        et.post {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    // ---------- Rename melalui MediaStore (tanpa perlu pilih fail semula) ----------

    private var pendingMedia: Triple<RecentFile, Uri, String>? = null
    private val writeLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val p = pendingMedia
        pendingMedia = null
        if (res.resultCode == RESULT_OK && p != null) {
            if (!mediaRename(p.first, p.second, p.third, false)) toast("Could not rename this file")
        } else toast("Rename cancelled")
    }

    private fun toMediaUri(u: Uri): Uri? {
        val a = u.authority ?: return null
        if (a == "media") return u
        if (Build.VERSION.SDK_INT >= 31 && a.contains("media.documents")) {
            return try {
                MediaStore.getMediaUri(this, u)
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    private fun mediaRename(f: RecentFile, uri: Uri, newName: String, canAsk: Boolean): Boolean {
        val cv = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
        try {
            val n = contentResolver.update(uri, cv, null, null)
            if (n > 0) {
                var shown = newName
                contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) shown = it.getString(0)
                }
                store.replace(f.uri, f.uri, shown)
                refresh()
                toast("Renamed to $shown")
                return true
            }
            return false
        } catch (e: SecurityException) {
            if (!canAsk) return false
            try {
                val sender: IntentSender? = when {
                    Build.VERSION.SDK_INT >= 30 -> MediaStore.createWriteRequest(contentResolver, listOf(uri)).intentSender
                    Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException -> e.userAction.actionIntent.intentSender
                    else -> null
                }
                if (sender == null) return false
                pendingMedia = Triple(f, uri, newName)
                writeLauncher.launch(IntentSenderRequest.Builder(sender).build())
                return true
            } catch (_: Exception) {
                return false
            }
        } catch (e: Exception) {
            return false
        }
    }

    private fun doRename(f: RecentFile, newName: String, canAsk: Boolean) {
        val old = Uri.parse(f.uri)
        val mediaUri = toMediaUri(old)
        if (mediaUri != null) {
            if (mediaRename(f, mediaUri, newName, canAsk)) return
            if (old.authority == "media") {
                toast("Could not rename. A file with this name may already exist.")
                return
            }
        }
        var res: Uri? = null
        try {
            res = DocumentsContract.renameDocument(contentResolver, old, newName)
        } catch (e: Exception) {
            res = null
        }
        if (res != null) {
            persist(res)
            val shown = FileActions.displayName(this, res) ?: newName
            store.replace(f.uri, res.toString(), shown)
            refresh()
            toast("Renamed to $shown")
        } else if (canAsk) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Permission needed")
                .setMessage("Android needs you to confirm this file once. Tap Continue, then choose the same file.")
                .setPositiveButton("Continue") { _, _ ->
                    renaming = f
                    pendingName = newName
                    grantContract.initialUri = old
                    grantPicker.launch(arrayOf("application/pdf", ToolsActivity.DOCX, ToolsActivity.XLSX, ToolsActivity.PPTX, "text/plain"))
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            toast("Could not rename this file")
        }
    }

    private fun showLocation(f: RecentFile) {
        val loc = FileActions.locate(this, Uri.parse(f.uri))
        val b = MaterialAlertDialogBuilder(this)
            .setTitle("File location")
            .setMessage(loc.path)
            .setNegativeButton("Copy path") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("path", loc.path))
                toast("Path copied")
            }
            .setNeutralButton(R.string.ok, null)
        val folder = loc.folderIntent
        if (folder != null) {
            b.setPositiveButton("Open folder") { _, _ ->
                try {
                    startActivity(folder)
                } catch (e: Exception) {
                    toast("No app can open this folder")
                }
            }
        }
        b.show()
    }

    private fun confirmRemove(f: RecentFile) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.remove_title)
            .setMessage(f.name)
            .setPositiveButton(R.string.remove) { _, _ ->
                store.remove(f.uri)
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------- Kemaskini dalam app ----------

    private fun checkUpdate(manual: Boolean) {
        lifecycleScope.launch {
            try {
                val info = UpdateManager.check()
                if (info == null) {
                    if (manual) toast(getString(R.string.up_to_date))
                } else {
                    showUpdateDialog(info)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (manual) toast(getString(R.string.update_check_failed) + ": " + (e.message ?: ""))
            }
        }
    }

    private fun showUpdateDialog(info: UpdateManager.Info) {
        if (isFinishing || isDestroyed) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.update_available)
            .setMessage(getString(R.string.update_msg, info.versionName, info.notes.take(600)))
            .setPositiveButton(R.string.update_now) { _, _ -> startDownload(info) }
            .setNegativeButton(R.string.later, null)
            .show()
    }

    private fun startDownload(info: UpdateManager.Info) {
        val pad = (24 * resources.displayMetrics.density).toInt()
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
        }
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(bar)
        }
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.downloading)
            .setView(box)
            .setCancelable(false)
            .create()
        dlg.show()
        lifecycleScope.launch {
            try {
                val apk = UpdateManager.download(this@MainActivity, info.apkUrl) { bar.progress = it }
                dlg.dismiss()
                if (UpdateManager.canInstall(this@MainActivity)) {
                    UpdateManager.install(this@MainActivity, apk)
                } else {
                    pendingApk = apk
                    toast(getString(R.string.allow_install))
                    UpdateManager.openInstallPermissionSettings(this@MainActivity)
                }
            } catch (e: CancellationException) {
                dlg.dismiss()
                throw e
            } catch (e: Exception) {
                dlg.dismiss()
                toast(getString(R.string.download_failed) + ": " + (e.message ?: ""))
            }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    // ---------- Senarai fail terkini ----------

    private class RecentAdapter(
        val onClick: (RecentFile) -> Unit,
        val onMore: (RecentFile, View) -> Unit
    ) : RecyclerView.Adapter<RecentAdapter.VH>() {

        private var items: List<RecentFile> = emptyList()
        private val fmt = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ENGLISH)

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(R.id.name)
            val info: TextView = v.findViewById(R.id.info)
            val more: TextView = v.findViewById(R.id.more)
        }

        fun submit(list: List<RecentFile>) {
            items = list
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_recent, parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val f = items[position]
            holder.name.text = f.name
            val date = fmt.format(Date(f.time))
            holder.info.text = if (f.pages > 0) {
                holder.itemView.context.getString(
                    R.string.page_info_fmt, f.page + 1, f.pages, date
                )
            } else date
            holder.itemView.setOnClickListener { onClick(f) }
            holder.more.setOnClickListener { onMore(f, holder.more) }
        }
    }
}
