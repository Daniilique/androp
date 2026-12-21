package com.androp.tv

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Writes incoming files. On Android 10+ they go to the shared Download/Androp folder so other apps
 * (file managers, video players) can see them; on older systems to the app's own external folder.
 */
class FileSaver(private val context: Context) {

    class Target(
        val uri: Uri,
        val output: OutputStream,
        /** Marks the file complete and returns the name it was finally stored under. */
        val finish: () -> String,
        /** Deletes the partial file. */
        val abort: () -> Unit,
    )

    fun create(name: String, mime: String): Target =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) createInMediaStore(name, mime) else createInAppFolder(name)

    private fun createInMediaStore(name: String, mime: String): Target {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Androp")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create $name in Downloads")
        val out = try {
            resolver.openOutputStream(uri) ?: throw IOException("Could not open $name")
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return Target(
            uri = uri,
            output = out,
            finish = {
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                // MediaStore renames on clashes ("movie (1).mp4"), so read back the real name.
                resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: name
            },
            abort = { runCatching { resolver.delete(uri, null, null) } },
        )
    }

    private fun createInAppFolder(name: String): Target {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "received")
        dir.mkdirs()
        val file = uniqueFile(dir, name)
        val out = FileOutputStream(file)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        return Target(uri, out, finish = { file.name }, abort = { file.delete() })
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var i = 1
        while (f.exists()) f = File(dir, "$base (${i++})$ext")
        return f
    }
}
