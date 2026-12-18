package ir.payashare.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

object PermFlow {

    private const val CODE_NEARBY = 71
    private const val CODE_STORAGE = 72

    private var nearbyCb: ((Boolean) -> Unit)? = null
    private var storageCb: ((Boolean) -> Unit)? = null

    fun hasNearby(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 31) {
            has(ctx, Manifest.permission.BLUETOOTH_SCAN) &&
                has(ctx, Manifest.permission.BLUETOOTH_CONNECT) &&
                has(ctx, Manifest.permission.BLUETOOTH_ADVERTISE)
        } else {
            has(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun hasAllFiles(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            has(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) &&
                has(ctx, Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun hasLegacyRead(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            has(ctx, "android.permission.READ_MEDIA_IMAGES") ||
                has(ctx, "android.permission.READ_MEDIA_VIDEO") ||
                has(ctx, "android.permission.READ_MEDIA_AUDIO")
        } else {
            has(ctx, Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun canInstall(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 26) {
            try { ctx.packageManager.canRequestPackageInstalls() } catch (e: Exception) { false }
        } else true
    }

    private fun has(ctx: Context, p: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun askNearby(activity: Activity, cb: (Boolean) -> Unit) {
        if (hasNearby(activity)) { cb(true); return }
        MaterialDialogs.confirm(activity, activity.getString(R.string.perm_nearby_q)) { ok ->
            if (!ok) { cb(false); return@confirm }
            if (Build.VERSION.SDK_INT >= 31) {
                nearbyCb = cb
                ActivityCompat.requestPermissions(
                    activity,
                    arrayOf(
                        Manifest.permission.BLUETOOTH_SCAN,
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_ADVERTISE
                    ),
                    CODE_NEARBY
                )
            } else {
                nearbyCb = cb
                ActivityCompat.requestPermissions(
                    activity,
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),
                    CODE_NEARBY
                )
            }
        }
    }

    fun askAllFiles(activity: Activity, cb: (Boolean) -> Unit) {
        if (hasAllFiles(activity)) { cb(true); return }
        MaterialDialogs.confirm(activity, activity.getString(R.string.perm_files_q)) { ok ->
            if (!ok) { cb(false); return@confirm }
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + activity.packageName))
                    activity.startActivity(i)
                } catch (e: Exception) {
                    try {
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    } catch (e2: Exception) { }
                }
                cb(false)
            } else {
                storageCb = cb
                ActivityCompat.requestPermissions(
                    activity,
                    arrayOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    ),
                    CODE_STORAGE
                )
            }
        }
    }

    fun askInstall(activity: Activity) {
        if (canInstall(activity)) return
        MaterialDialogs.confirm(activity, activity.getString(R.string.perm_install_q)) { ok ->
            if (!ok) return@confirm
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.packageName))
                    activity.startActivity(i)
                } catch (e: Exception) { }
            }
        }
    }

    fun handleResult(code: Int, granted: Boolean) {
        if (code == CODE_NEARBY) { nearbyCb?.invoke(granted); nearbyCb = null }
        if (code == CODE_STORAGE) { storageCb?.invoke(granted); storageCb = null }
    }
}

object MaterialDialogs {
    fun confirm(activity: Activity, message: String, cb: (Boolean) -> Unit) {
        val act = activity
        act.runOnUiThread {
            try {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(act)
                    .setMessage(message)
                    .setPositiveButton(activity.getString(R.string.grant_btn)) { _, _ -> cb(true) }
                    .setNegativeButton(activity.getString(R.string.no)) { _, _ -> cb(false) }
                    .setOnCancelListener { cb(false) }
                    .show()
            } catch (e: Exception) { cb(false) }
        }
    }

    fun info(activity: Activity, message: String) {
        activity.runOnUiThread {
            try {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
                    .setMessage(message)
                    .setPositiveButton(activity.getString(R.string.ok), null)
                    .show()
            } catch (e: Exception) { }
        }
    }
}
