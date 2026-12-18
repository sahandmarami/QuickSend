package ir.payashare.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream

object MediaUtils {

    data class MediaRow(val uri: Uri, val path: String?, val name: String, val size: Long)

    private fun queryMedia(
        ctx: Context,
        table: Uri,
        idCol: String,
        nameCol: String,
        sizeCol: String
    ): List<MediaRow> {
        val out = ArrayList<MediaRow>()
        try {
            val rel = if (Build.VERSION.SDK_INT >= 29) MediaStore.MediaColumns.RELATIVE_PATH else null
            val data = MediaStore.MediaColumns.DATA
            val proj = if (rel != null) arrayOf(idCol, nameCol, sizeCol, rel, data)
            else arrayOf(idCol, nameCol, sizeCol, data)
            ctx.contentResolver.query(table, proj, null, null, "$nameCol ASC")?.use { c ->
                val iId = c.getColumnIndexOrThrow(idCol)
                val iName = c.getColumnIndexOrThrow(nameCol)
                val iSize = c.getColumnIndexOrThrow(sizeCol)
                val iRel = if (rel != null) c.getColumnIndex(rel) else -1
                val iData = c.getColumnIndex(data)
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val name = c.getString(iName) ?: continue
                    val size = c.getLong(iSize)
                    val uri = Uri.withAppendedPath(table, id.toString())
                    var path: String? = null
                    if (iData >= 0) path = c.getString(iData)
                    if (path == null && iRel >= 0) {
                        val rp = c.getString(iRel)
                        if (rp != null) path = File(Environment.getExternalStorageDirectory(), rp + File.separator + name).absolutePath
                    }
                    out.add(MediaRow(uri, path, name, size))
                }
            }
        } catch (e: Exception) { }
        return out
    }

    fun images(ctx: Context): List<MediaRow> = queryMedia(
        ctx,
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.SIZE
    )

    fun videos(ctx: Context): List<MediaRow> = queryMedia(
        ctx,
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.SIZE
    )

    fun audio(ctx: Context): List<MediaRow> = queryMedia(
        ctx,
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.DISPLAY_NAME,
        MediaStore.Audio.Media.SIZE
    )

    fun installedApps(ctx: Context, includeSystem: Boolean): List<AppEntry> {
        val pm = ctx.packageManager
        val out = ArrayList<AppEntry>()
        try {
            val pkgs = pm.getInstalledPackages(0)
            for (pi in pkgs) {
                val ai = pi.applicationInfo ?: continue
                if (ai.packageName == ctx.packageName) continue
                val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                if (isSystem && !includeSystem) continue
                val label = try { ai.loadLabel(pm).toString() } catch (e: Exception) { ai.packageName }
                val apkPath = ai.sourceDir ?: continue
                val apkSize = try { File(apkPath).length() } catch (e: Exception) { 0L }
                val icon = try { ai.loadIcon(pm) } catch (e: Exception) { pm.defaultActivityIcon }
                out.add(AppEntry(label, ai.packageName, pi.versionName, apkPath, apkSize, icon, isSystem))
            }
        } catch (e: Exception) { }
        out.sortBy { it.label.lowercase() }
        return out
    }

    fun copyUriToCache(ctx: Context, uri: Uri, name: String): File? {
        return try {
            val dir = File(ctx.cacheDir, "pending")
            dir.mkdirs()
            val safe = name.replace("/", "_").replace("\\", "_")
            val f = File(dir, safe)
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                FileOutputStream(f).use { fos -> ins.copyTo(fos, 256 * 1024) }
            } ?: return null
            f
        } catch (e: Exception) { null }
    }

    fun mimeTypeFor(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: when (ext) {
                "apk" -> "application/vnd.android.package-archive"
                "zip" -> "application/zip"
                "obb" -> "application/octet-stream"
                else -> "application/octet-stream"
            }
    }
}
