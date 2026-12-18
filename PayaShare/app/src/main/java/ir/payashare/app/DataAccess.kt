package ir.payashare.app

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object DataAccess {

    const val CHUNK_BYTES: Long = 3L * 1024 * 1024 * 1024
    const val SAF_KEY_DATA = "saf_data"
    const val SAF_KEY_OBB = "saf_obb"

    fun externalRoot(): File = Environment.getExternalStorageDirectory() ?: File("/storage/emulated/0")
    fun androidDataRoot(): File = File(externalRoot(), "Android/data")
    fun androidObbRoot(): File = File(externalRoot(), "Android/obb")

    fun canDirectAccess(dir: File): Boolean = try {
        dir.exists() && dir.isDirectory && dir.listFiles() != null
    } catch (e: Exception) { false }

    fun canWriteDirect(base: File): Boolean = try {
        base.mkdirs()
        val t = File(base, ".paya_probe")
        val ok = t.createNewFile()
        if (ok) t.delete()
        ok
    } catch (e: Exception) { false }

    fun dirSize(dir: File): Long {
        var s = 0L
        try {
            dir.walkBottomUp().forEach { if (it.isFile) s += it.length() }
        } catch (e: Exception) { }
        return s
    }

    fun freeBytes(f: File): Long = try {
        StatFs(f.absolutePath).availableBytes
    } catch (e: Exception) { 0L }

    fun safTree(context: Context, key: String): DocumentFile? {
        val s = Prefs.get(context).getString(key, null) ?: return null
        return try {
            DocumentFile.fromTreeUri(context, Uri.parse(s))
        } catch (e: Exception) { null }
    }

    fun safInitialUri(key: String): Uri? = try {
        val docId = if (key == SAF_KEY_DATA) "primary:Android/data" else "primary:Android/obb"
        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", docId)
    } catch (e: Exception) { null }

    fun appDataSize(context: Context, pkg: String): Long {
        var total = 0L
        var accessible = false
        val d = File(androidDataRoot(), pkg)
        if (canDirectAccess(d)) { accessible = true; total += dirSize(d) }
        val o = File(androidObbRoot(), pkg)
        if (canDirectAccess(o)) { accessible = true; total += dirSize(o) }
        if (!accessible) {
            val t = safTree(context, SAF_KEY_DATA)
            val sub = t?.findFile(pkg)
            if (sub != null && sub.exists()) { accessible = true; total += docTreeSize(sub) }
            val t2 = safTree(context, SAF_KEY_OBB)
            val sub2 = t2?.findFile(pkg)
            if (sub2 != null && sub2.exists()) { accessible = true; total += docTreeSize(sub2) }
        }
        return if (!accessible) -1L else total
    }

    fun hasDataAccess(context: Context): Boolean {
        val d = File(androidDataRoot(), "com.android.providers.media")
        if (canDirectAccess(d)) return true
        val t = safTree(context, SAF_KEY_DATA)
        return t != null && t.canRead()
    }

    fun docTreeSize(dir: DocumentFile): Long {
        var s = 0L
        try {
            for (f in dir.listFiles()) {
                if (f.isDirectory) s += docTreeSize(f) else s += f.length()
            }
        } catch (e: Exception) { }
        return s
    }

    private class ZipSrc(val file: File?, val doc: DocumentFile?, val entryPath: String, val size: Long)

    private fun collectFile(root: File, prefix: String, out: ArrayList<ZipSrc>) {
        try {
            root.walkBottomUp().forEach { f ->
                if (f.isFile) {
                    val rel = try { f.relativeTo(root).path } catch (e: Exception) { f.name }
                    out.add(ZipSrc(f, null, "$prefix/$rel", f.length()))
                }
            }
        } catch (e: Exception) { }
    }

    private fun collectDoc(dir: DocumentFile, prefix: String, out: ArrayList<ZipSrc>) {
        try {
            for (f in dir.listFiles()) {
                if (f.isDirectory) collectDoc(f, "$prefix/${f.name}", out)
                else if (f.isFile) out.add(ZipSrc(null, f, "$prefix/${f.name ?: "file"}", f.length()))
            }
        } catch (e: Exception) { }
    }

    class ZipPart(val file: File, val bytes: Long)

    fun zipAppData(
        context: Context,
        pkg: String,
        outDir: File,
        onProgress: (Long, Long) -> Unit,
        shouldStop: () -> Boolean
    ): List<ZipPart> {
        val entries = ArrayList<ZipSrc>()
        val dDir = File(androidDataRoot(), pkg)
        val oDir = File(androidObbRoot(), pkg)
        var fromDirect = false
        if (canDirectAccess(dDir)) { collectFile(dDir, "data/$pkg", entries); fromDirect = true }
        if (canDirectAccess(oDir)) { collectFile(oDir, "obb/$pkg", entries); fromDirect = true }
        if (!fromDirect) {
            val t = safTree(context, SAF_KEY_DATA)
            val sub = t?.findFile(pkg)
            if (sub != null) collectDoc(sub, "data/$pkg", entries)
            val t2 = safTree(context, SAF_KEY_OBB)
            val sub2 = t2?.findFile(pkg)
            if (sub2 != null) collectDoc(sub2, "obb/$pkg", entries)
        }
        val parts = ArrayList<ZipPart>()
        if (entries.isEmpty()) return parts
        outDir.mkdirs()
        var idx = 1
        var zos: ZipOutputStream? = null
        var curFile: File? = null
        var curBytes = 0L
        var grand = 0L
        val grandTotal = entries.sumOf { it.size }

        fun openPart() {
            curFile = File(outDir, "part%03d.zip".format(idx))
            zos = ZipOutputStream(FileOutputStream(curFile))
            zos!!.setLevel(Deflater.BEST_SPEED)
            curBytes = 0
        }
        fun closePart() {
            try { zos!!.close() } catch (e: Exception) { }
            curFile?.let { parts.add(ZipPart(it, curBytes)) }
            idx++
        }

        openPart()
        try {
            for (src in entries) {
                if (shouldStop()) { break }
                val ze = ZipEntry(src.entryPath)
                zos!!.putNextEntry(ze)
                val ins: java.io.InputStream? = if (src.file != null) {
                    FileInputStream(src.file)
                } else {
                    try { context.contentResolver.openInputStream(src.doc!!.uri) } catch (e: Exception) { null }
                }
                if (ins == null) { zos!!.closeEntry(); continue }
                ins.use { stream ->
                    val buf = ByteArray(256 * 1024)
                    var r: Int
                    while (stream.read(buf).also { r = it } > 0) {
                        zos!!.write(buf, 0, r)
                        grand += r; curBytes += r
                        onProgress(grand, grandTotal)
                    }
                }
                zos!!.closeEntry()
                if (curBytes >= CHUNK_BYTES) { closePart(); openPart() }
            }
        } finally {
            try { zos!!.close() } catch (e: Exception) { }
            if (curFile != null && curBytes > 0) parts.add(ZipPart(curFile!!, curBytes))
        }
        return parts.filter { it.bytes > 0 }
    }

    fun unzipParts(
        context: Context,
        parts: List<File>,
        onProgress: (Long, Long) -> Unit
    ): Boolean {
        var total = 0L
        for (p in parts) total += p.length()
        var done = 0L
        for (p in parts) {
            try {
                val zis = ZipInputStream(FileInputStream(p))
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (name.contains("..")) { entry = zis.nextEntry; continue }
                    val sub = name.substringBefore('/')
                    val rel = name.substringAfter('/')
                    if (rel.isEmpty()) { entry = zis.nextEntry; continue }
                    val base = if (sub == "data") androidDataRoot() else androidObbRoot()
                    val written = writeEntry(context, base, rel, zis, if (entry.size > 0) entry.size else 0L)
                    done += if (written > 0) written else entry.size
                    onProgress(done, total)
                    entry = zis.nextEntry
                }
                zis.close()
            } catch (e: Exception) {
                return false
            }
        }
        return true
    }

    private fun writeEntry(context: Context, base: File, rel: String, zis: ZipInputStream, sizeHint: Long): Long {
        val target = File(base, rel)
        val baseCanon = try { base.canonicalPath } catch (e: Exception) { base.absolutePath }
        val targetCanon = try { target.canonicalPath } catch (e: Exception) { target.absolutePath }
        if (!targetCanon.startsWith(baseCanon)) return 0

        if (canWriteDirect(target.parentFile ?: base)) {
            try {
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { fos -> zis.copyTo(fos, 256 * 1024) }
                return sizeHint
            } catch (e: Exception) { }
        }
        val tree = safTree(context, if (base == androidDataRoot()) SAF_KEY_DATA else SAF_KEY_OBB) ?: return 0
        return writeDocEntry(context, tree, rel, zis)
    }

    private fun writeDocEntry(context: Context, tree: DocumentFile, rel: String, zis: ZipInputStream): Long {
        return try {
            val segs = rel.split('/')
            var cur = tree
            for (i in 0 until segs.size - 1) {
                val nxt = cur.findFile(segs[i]) ?: cur.createDirectory(segs[i]) ?: return 0
                cur = nxt
            }
            val name = segs.last()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                name.substringAfterLast('.', "").lowercase()
            ) ?: "application/octet-stream"
            val existing = cur.findFile(name)
            val doc = existing ?: cur.createFile(mime, name) ?: return 0
            val os = context.contentResolver.openOutputStream(doc.uri) ?: return 0
            os.use { fos -> zis.copyTo(fos, 256 * 1024) }
            doc.length()
        } catch (e: Exception) { 0 }
    }

    fun human(context: Context, bytes: Long): String =
        android.text.format.Formatter.formatFileSize(context, bytes)
}
