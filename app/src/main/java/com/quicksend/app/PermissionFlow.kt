package com.quicksend.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * In-app permission flow: the app itself asks "Yes / No" for every permission
 * group with a clear Persian/English explanation, then triggers the system dialog.
 */
class PermissionFlow(private val activity: AppCompatActivity) {

    data class PermGroup(
        val titleRes: Int,
        val msgRes: Int,
        val permissions: List<String>
    )

    private val launcher = activity.registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.any { !it }) allGranted = false
        index++
        next()
    }

    private var groups: List<PermGroup> = emptyList()
    private var index = 0
    private var allGranted = true
    private var callback: ((Boolean) -> Unit)? = null

    fun request(list: List<PermGroup>, cb: (Boolean) -> Unit) {
        groups = list
        index = 0
        allGranted = true
        callback = cb
        next()
    }

    private fun next() {
        while (index < groups.size && missing(activity, groups[index].permissions).isEmpty()) index++
        if (index >= groups.size) {
            val cb = callback
            callback = null
            cb?.invoke(allGranted)
            return
        }
        val g = groups[index]
        MaterialAlertDialogBuilder(activity)
            .setTitle(g.titleRes)
            .setMessage(g.msgRes)
            .setPositiveButton(R.string.ask_yes) { _, _ ->
                launcher.launch(g.permissions.toTypedArray())
            }
            .setNegativeButton(R.string.ask_no) { _, _ ->
                allGranted = false
                index++
                next()
            }
            .setCancelable(false)
            .show()
    }

    companion object {
        fun storagePermissions(): List<String> =
            if (Build.VERSION.SDK_INT >= 33) listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO
            ) else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)

        fun nearbyPermissions(): List<String> =
            if (Build.VERSION.SDK_INT >= 31) listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            ) else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

        fun storageGroup(): PermGroup = PermGroup(
            R.string.perm_storage_title, R.string.perm_storage_msg, storagePermissions()
        )

        fun nearbyGroup(): PermGroup = PermGroup(
            R.string.perm_nearby_title, R.string.perm_nearby_msg, nearbyPermissions()
        )

        fun missing(context: Context, perms: List<String>): List<String> = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }

        fun canInstall(context: Context): Boolean =
            Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

        /** Opens Android's "Install unknown apps" screen (the only permission Android forces via Settings). */
        fun askInstallPermission(activity: Activity, onDone: (() -> Unit)? = null) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.perm_install_title)
                .setMessage(R.string.perm_install_msg)
                .setPositiveButton(R.string.ask_yes) { _, _ ->
                    if (Build.VERSION.SDK_INT >= 26) {
                        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        intent.data = Uri.parse("package:${activity.packageName}")
                        activity.startActivity(intent)
                    }
                    onDone?.invoke()
                }
                .setNegativeButton(R.string.ask_no, null)
                .show()
        }
    }
}
