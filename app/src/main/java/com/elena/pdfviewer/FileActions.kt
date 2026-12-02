package com.elena.pdfviewer

import android.app.DownloadManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts

/** Pemilih fail yang meminta kebenaran baca + tulis (untuk Replace dan Rename). */
class OpenDocRW : ActivityResultContracts.OpenDocument() {
    var initialUri: Uri? = null

    override fun createIntent(context: Context, input: Array<String>): Intent {
        val i = super.createIntent(context, input)
        i.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        val init = initialUri
        if (init != null) i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, init)
        return i
    }
}

object FileActions {

    class Location(val path: String, val folderIntent: Intent?)

    fun share(ctx: Context, uri: Uri) {
        val i = Intent(Intent.ACTION_SEND)
        val name = displayName(ctx, uri) ?: ""
        val byName = OutputSaver.mimeFor(name)
        i.type = if (byName != "application/octet-stream") byName else (ctx.contentResolver.getType(uri) ?: "*/*")
        i.putExtra(Intent.EXTRA_STREAM, uri)
        i.clipData = android.content.ClipData.newRawUri(name, uri)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, "Share"))
    }

    fun displayName(ctx: Context, uri: Uri): String? {
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun pretty(p: String): String =
        p.replace("/storage/emulated/0", "Internal storage").replace("/sdcard", "Internal storage")

    fun locate(ctx: Context, uri: Uri): Location {
        val auth = uri.authority ?: ""
        try {
            if (DocumentsContract.isDocumentUri(ctx, uri)) {
                val docId = DocumentsContract.getDocumentId(uri)
                when (auth) {
                    "com.android.externalstorage.documents" -> {
                        val parts = docId.split(":", limit = 2)
                        val vol = parts[0]
                        val rel = if (parts.size > 1) parts[1] else ""
                        val root = if (vol == "primary") "Internal storage" else "SD card ($vol)"
                        val parent = rel.substringBeforeLast('/', "")
                        val parentId = if (parent.isEmpty()) "$vol:" else "$vol:$parent"
                        val folder = DocumentsContract.buildDocumentUri(auth, parentId)
                        val intent = Intent(Intent.ACTION_VIEW)
                            .setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR)
                        return Location("$root/$rel", intent)
                    }
                    "com.android.providers.downloads.documents" -> {
                        val intent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
                        if (docId.startsWith("raw:")) {
                            return Location(pretty(docId.removePrefix("raw:")), intent)
                        }
                        val name = displayName(ctx, uri) ?: "file"
                        return Location("Downloads/$name", intent)
                    }
                    "com.android.providers.media.documents" -> {
                        val id = docId.substringAfter(':').toLongOrNull()
                        if (id != null) {
                            val u = ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), id)
                            mediaPath(ctx, u)?.let { return Location(it, null) }
                        }
                    }
                }
            }
            if (auth == "media") {
                mediaPath(ctx, uri)?.let { return Location(it, null) }
            }
        } catch (e: Exception) {
            // jatuh ke keterangan umum di bawah
        }
        val name = displayName(ctx, uri) ?: (uri.lastPathSegment ?: "file")
        return Location("$name\n\nProvided by: $auth\n(This source does not expose a folder path.)", null)
    }

    private fun mediaPath(ctx: Context, uri: Uri): String? {
        return try {
            ctx.contentResolver.query(uri, arrayOf("relative_path", "_display_name"), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val rel = c.getString(0) ?: ""
                    val name = c.getString(1) ?: ""
                    "Internal storage/$rel$name"
                } else null
            }
        } catch (e: Exception) {
            null
        }
    }
}
