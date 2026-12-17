package com.quicksend.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Saves received files into the public Downloads/QuickSend folder.
 * - Android 10+: MediaStore Downloads (no storage permission needed)
 * - Android 9 and below: direct file + MediaScanner so they appear in gallery
 */
object FileSaver {

    data class Destination(
        val uri: Uri?,
        val file: File?,
        val displayName: String,
        val mime: String,
        val kind: String
    )

    private fun relativeDir(kind: String): String = "Download/QuickSend"

    fun prepare(context: Context, name: String, mime: String, kind: String): Destination {
        return if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir(kind))
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Cannot create MediaStore entry")
            Destination(uri, null, name, mime, kind)
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "QuickSend")
            if (!dir.exists()) dir.mkdirs()
            val base: String
            val ext: String
            val dot = name.lastIndexOf('.')
            if (dot > 0) {
                base = name.substring(0, dot)
                ext = name.substring(dot)
            } else {
                base = name
                ext = ""
            }
            var f = File(dir, name)
            var i = 1
            while (f.exists()) {
                f = File(dir, "$base ($i)$ext")
                i++
            }
            Destination(null, f, f.name, mime, kind)
        }
    }

    fun openOutput(context: Context, dest: Destination): OutputStream {
        return if (dest.uri != null) {
            context.contentResolver.openOutputStream(dest.uri) ?: throw IllegalStateException("Cannot open output stream")
        } else {
            FileOutputStream(dest.file)
        }
    }

    /** Called when a file has been fully written and closed. */
    fun finalize(context: Context, dest: Destination) {
        dest.file?.let { f ->
            if (dest.kind == "image" || dest.kind == "video" || dest.kind == "audio") {
                try {
                    MediaScannerConnection.scanFile(context, arrayOf(f.absolutePath), arrayOf(dest.mime), null)
                } catch (_: Exception) { }
            }
        }
    }

    /** A shareable/openable Uri for the finished file. */
    fun contentUriFor(context: Context, dest: Destination): Uri {
        if (dest.uri != null) return dest.uri
        val f = dest.file ?: return Uri.EMPTY
        return if (Build.VERSION.SDK_INT >= 24) {
            androidx.core.content.FileProvider.getUriForFile(
                context, "${context.packageName}.files", f
            )
        } else {
            Uri.fromFile(f)
        }
    }
}
