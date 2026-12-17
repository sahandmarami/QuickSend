package com.quicksend.app

import android.graphics.drawable.Drawable
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale

/** A media item / installed app shown in the Send screen. */
data class MediaItem(
    val id: String,
    val kind: String,          // image | video | audio | app
    val name: String,
    val size: Long,
    val mime: String,
    val contentUri: String?,   // for image/video thumbnails (Coil)
    val filePath: String?,     // real file to transfer
    val durationMs: Long? = null,
    val icon: Drawable? = null // for installed apps
)

/** Plain serializable description of a file to transfer. */
data class SendFile(
    val name: String,
    val size: Long,
    val mime: String,
    val kind: String,
    val path: String
)

/** One row in the transfer progress list. */
data class ProgressRow(
    val name: String,
    val kind: String,
    val size: Long,
    var progress: Int = 0,
    var speedText: String = "",
    var statusText: String = "",
    var done: Boolean = false,
    var failed: Boolean = false,
    var integrityOk: Boolean? = null,
    var action: String? = null,  // "install" | "open"
    var uri: String? = null,     // received content/file uri for the action
    var lastTime: Long = 0L,     // speed tracking (transient)
    var lastBytes: Long = 0L     // speed tracking (transient)
)

fun humanSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

/** SHA-256 of a file, streamed (never loads the whole file in memory). */
fun sha256(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    FileInputStream(file).use { input ->
        val buf = ByteArray(1 shl 16)
        while (true) {
            val r = input.read(buf)
            if (r <= 0) break
            md.update(buf, 0, r)
        }
    }
    val sb = StringBuilder()
    for (b in md.digest()) sb.append(String.format("%02x", b))
    return sb.toString()
}

fun safeFile(path: String?): File? {
    if (path.isNullOrBlank()) return null
    val f = File(path)
    return if (f.exists() && f.canRead()) f else null
}
