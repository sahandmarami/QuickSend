package com.quicksend.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.widget.Toast

/**
 * Installs received APK files using the modern PackageInstaller API.
 * The file is copied into an install session exactly as received (no modification).
 */
object ApkInstaller {

    const val ACTION_INSTALL_STATUS = "com.quicksend.app.INSTALL_STATUS"

    fun install(context: Context, uri: Uri) {
        try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            val out = session.openWrite("quicksend_base.apk", 0, -1)
            context.contentResolver.openInputStream(uri)?.use { input ->
                input.copyTo(out)
            } ?: throw IllegalStateException("Cannot open $uri")
            session.fsync(out)
            out.close()

            val intent = Intent(ACTION_INSTALL_STATUS).setPackage(context.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pi.intentSender)
            session.close()
            Toast.makeText(context, R.string.install_started, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(context, context.getString(R.string.install_failed) + " (${e.message})", Toast.LENGTH_LONG).show()
        }
    }
}

/** Receives install-session results and forwards the user-confirmation intent. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(confirm)
                } catch (_: Exception) { }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, R.string.install_success, Toast.LENGTH_SHORT).show()
            }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Toast.makeText(
                    context,
                    context.getString(R.string.install_failed) + (msg?.let { " ($it)" } ?: ""),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
}
