package com.elena.pdfviewer

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/** Simpan hasil ke Downloads/File Viewer (MediaStore); Android lama guna folder fail app. */
object OutputSaver {
    const val FOLDER = "File Viewer"

    class Saved(val uri: Uri, val displayPath: String, val name: String, val mime: String)

    fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "txt", "log", "md", "csv" -> "text/plain"
        "jpg", "jpeg" -> "image/jpeg"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        else -> "application/octet-stream"
    }

    fun save(ctx: Context, name: String, data: ByteArray, subDir: String? = null): Saved {
        val mime = mimeFor(name)
        val rel = if (subDir == null) FOLDER else "$FOLDER/$subDir"
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + rel)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                ?: throw java.io.IOException("Could not create file in Downloads")
            try {
                ctx.contentResolver.openOutputStream(uri)!!.use { it.write(data) }
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                ctx.contentResolver.update(uri, done, null, null)
            } catch (e: Exception) {
                ctx.contentResolver.delete(uri, null, null)
                throw e
            }
            var shown = name
            ctx.contentResolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) shown = it.getString(0)
            }
            return Saved(uri, "Download/$rel/$shown", shown, mime)
        }
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, rel)
        dir.mkdirs()
        var f = File(dir, name)
        var i = 1
        while (f.exists()) {
            f = File(dir, name.substringBeforeLast('.') + " ($i)." + name.substringAfterLast('.', ""))
            i++
        }
        f.writeBytes(data)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        return Saved(uri, f.absolutePath, f.name, mime)
    }

    fun save(ctx: Context, name: String, file: File, subDir: String? = null): Saved = save(ctx, name, file.readBytes(), subDir)
}
