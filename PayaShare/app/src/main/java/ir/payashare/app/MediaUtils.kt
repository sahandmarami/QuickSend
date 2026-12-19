package ir.payashare.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream

object MediaUtils {

    data class MediaRow(val uri: Uri, val path: String?, val name: String, val size: Long)

    // ---- Small-icon helpers -------------------------------------------------
    // Launcher icons from loadIcon() can be huge (up to 512x512). Keeping them for
    // hundreds of apps caused OutOfMemoryError in the Apps tab. We render every
    // icon once into a small 96x96 bitmap and cache that instead.

    const val ICON_PX = 96

    private val iconCache = LruCache<String, Bitmap>(64)

    fun smallIcon(ctx: Context, ai: ApplicationInfo, pkg: String): Drawable? {
        val pm = ctx.packageManager
        try {
            val cached = iconCache.get(pkg)
            if (cached != null) return android.graphics.drawable.BitmapDrawable(ctx.resources, cached)
            val raw: Drawable = try { ai.loadIcon(pm) } catch (e: Throwable) { return null }
            val bmp = try {
                val b = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(b)
                raw.setBounds(0, 0, ICON_PX, ICON_PX)
                raw.draw(canvas)
                b
            } catch (e: Throwable) { return null }
            if (raw is android.graphics.drawable.BitmapDrawable) {
                try { raw.bitmap.recycle() } catch (e: Throwable) { }
            }
            iconCache.put(pkg, bmp)
            return android.graphics.drawable.BitmapDrawable(ctx.resources, bmp)
        } catch (e: Throwable) { return null }
    }

    // ---- Media thumbnails ----------------------------------------------------
    // Real thumbnails for images/videos without any external library.
    private val thumbCache = LruCache<String, Bitmap>(8 * 1024 * 1024)

    fun peekThumb(uri: Uri): Bitmap? = thumbCache.get(uri.toString())

    fun thumb(ctx: Context, uri: Uri): Bitmap? {
        val key = uri.toString()
        val cached = thumbCache.get(key)
        if (cached != null) return cached
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val bmp = ctx.contentResolver.loadThumbnail(uri, android.util.Size(160, 160), null)
                try { thumbCache.put(key, bmp) } catch (e: Exception) { }
                bmp
            } else null
        } catch (e: Throwable) { null }
    }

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
                try {
                    val ai = pi.applicationInfo ?: continue
                    if (ai.packageName == ctx.packageName) continue
                    val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                    if (isSystem && !includeSystem) continue
                    val label = try { ai.loadLabel(pm).toString() } catch (e: Exception) { ai.packageName }
                    val apkPath = ai.sourceDir ?: continue
                    val apkSize = try { File(apkPath).length() } catch (e: Exception) { 0L }
                    // Small 96x96 bitmap icon (full-size launcher icons caused OOM crashes)
                    val icon = smallIcon(ctx, ai, ai.packageName)
                        ?: try { ai.loadIcon(pm) } catch (e: Throwable) { pm.defaultActivityIcon }
                    out.add(AppEntry(label, ai.packageName, pi.versionName, apkPath, apkSize, icon, isSystem))
                } catch (e: Throwable) { }
            }
        } catch (e: Throwable) { }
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
