package com.elena.pdfviewer

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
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

    private lateinit var store: RecentStore
    private lateinit var adapter: RecentAdapter
    private lateinit var empty: TextView
    private var pendingApk: File? = null

    private val picker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                openPdf(uri)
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
            if (it.itemId == R.id.action_update) {
                checkUpdate(manual = true)
                true
            } else false
        }

        findViewById<MaterialButton>(R.id.btnOpen).setOnClickListener {
            picker.launch(arrayOf("application/pdf"))
        }
        findViewById<TextView>(R.id.version).text =
            getString(R.string.version_fmt, BuildConfig.VERSION_NAME)

        adapter = RecentAdapter(
            onClick = { openPdf(android.net.Uri.parse(it.uri)) },
            onLongClick = { confirmRemove(it) }
        )
        val list = findViewById<RecyclerView>(R.id.recent)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        checkUpdate(manual = false)
    }

    override fun onResume() {
        super.onResume()
        refresh()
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

    private fun openPdf(uri: android.net.Uri) {
        val i = Intent(this, ViewerActivity::class.java)
        i.data = uri
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(i)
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
        val onLongClick: (RecentFile) -> Unit
    ) : RecyclerView.Adapter<RecentAdapter.VH>() {

        private var items: List<RecentFile> = emptyList()
        private val fmt = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("ms", "MY"))

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(R.id.name)
            val info: TextView = v.findViewById(R.id.info)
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
            holder.itemView.setOnLongClickListener {
                onLongClick(f)
                true
            }
        }
    }
}
