package com.quicksend.app

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File

/** Loads media (photos/videos/music) and installed apps for sending. */
object MediaStoreHelper {

    private fun loadImages(resolver: ContentResolver): List<MediaItem> {
        val list = mutableListOf<MediaItem>()
        try {
            val proj = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.DATE_MODIFIED
            )
            resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                val mimeIdx = c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val dataIdx = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATA)
                while (c.moveToNext()) {
                    val id = c.getLong(idIdx)
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    list.add(
                        MediaItem(
                            id = "img_$id", kind = "image",
                            name = c.getString(nameIdx) ?: "IMG_$id.jpg",
                            size = c.getLong(sizeIdx),
                            mime = c.getString(mimeIdx) ?: "image/jpeg",
                            contentUri = uri.toString(),
                            filePath = c.getString(dataIdx)
                        )
                    )
                }
            }
        } catch (_: Exception) { }
        return list
    }

    private fun loadVideos(resolver: ContentResolver): List<MediaItem> {
        val list = mutableListOf<MediaItem>()
        try {
            val proj = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.MIME_TYPE,
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.DURATION
            )
            resolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val mimeIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                val dataIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
                val durIdx = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                while (c.moveToNext()) {
                    val id = c.getLong(idIdx)
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    val dur = c.getLong(durIdx)
                    list.add(
                        MediaItem(
                            id = "vid_$id", kind = "video",
                            name = c.getString(nameIdx) ?: "VID_$id.mp4",
                            size = c.getLong(sizeIdx),
                            mime = c.getString(mimeIdx) ?: "video/mp4",
                            contentUri = uri.toString(),
                            filePath = c.getString(dataIdx),
                            durationMs = if (dur > 0) dur else null
                        )
                    )
                }
            }
        } catch (_: Exception) { }
        return list
    }

    private fun loadAudio(resolver: ContentResolver): List<MediaItem> {
        val list = mutableListOf<MediaItem>()
        try {
            val proj = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.DATE_MODIFIED,
                MediaStore.Audio.Media.DURATION
            )
            resolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val mimeIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
                val dataIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                val durIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                while (c.moveToNext()) {
                    val id = c.getLong(idIdx)
                    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                    val dur = c.getLong(durIdx)
                    list.add(
                        MediaItem(
                            id = "aud_$id", kind = "audio",
                            name = c.getString(nameIdx) ?: "AUDIO_$id.mp3",
                            size = c.getLong(sizeIdx),
                            mime = c.getString(mimeIdx) ?: "audio/mpeg",
                            contentUri = uri.toString(),
                            filePath = c.getString(dataIdx),
                            durationMs = if (dur > 0) dur else null
                        )
                    )
                }
            }
        } catch (_: Exception) { }
        return list
    }

    fun loadAll(resolver: ContentResolver): List<MediaItem> =
        loadImages(resolver) + loadVideos(resolver) + loadAudio(resolver)
}

/** Loads user-installed apps (their original APK files) for sending. */
object AppListHelper {

    fun loadInstalled(context: Context): List<MediaItem> {
        val pm = context.packageManager
        val flags = PackageManager.GET_META_DATA
        val packages: List<PackageInfo> = try {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(flags)
            }
        } catch (_: Exception) {
            emptyList()
        }
        val result = mutableListOf<MediaItem>()
        for (pi in packages) {
            try {
                val ai = pi.applicationInfo ?: continue
                val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                if (isSystem) continue
                val src = ai.publicSourceDir ?: ai.sourceDir ?: continue
                val f = File(src)
                if (!f.exists() || !f.canRead()) continue
                val label = try { ai.loadLabel(pm).toString() } catch (_: Exception) { pi.packageName }
                val icon = try { ai.loadIcon(pm) } catch (_: Exception) { null }
                result.add(
                    MediaItem(
                        id = "app_${pi.packageName}", kind = "app",
                        name = label,
                        size = f.length(),
                        mime = "application/vnd.android.package-archive",
                        contentUri = null,
                        filePath = src,
                        icon = icon
                    )
                )
            } catch (_: Exception) { }
        }
        return result.sortedBy { it.name.lowercase() }
    }
}
