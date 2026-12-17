package com.quicksend.app

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity() {

    private lateinit var permissionContainer: LinearLayout
    private lateinit var flow: PermissionFlow

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        flow = PermissionFlow(this)
        permissionContainer = findViewById(R.id.permissionContainer)

        findViewById<ImageView>(R.id.btnLanguage).setOnClickListener { languageDialog(false) }
        findViewById<MaterialCardView>(R.id.cardSend).setOnClickListener { goSend() }
        findViewById<MaterialCardView>(R.id.cardReceive).setOnClickListener { goReceive() }
        findViewById<Button>(R.id.btnGrantAll).setOnClickListener { grantAll() }
        findViewById<TextView>(R.id.txtFooter).text = getString(R.string.footer, "QuickSend v1.0.0")

        val prefs = getSharedPreferences("quicksend", MODE_PRIVATE)
        if (!prefs.getBoolean("lang_asked", false)) languageDialog(true)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    private fun languageDialog(firstTime: Boolean) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choose_language)
            .setCancelable(!firstTime)
            .setItems(arrayOf("فارسی", "English")) { _, which ->
                getSharedPreferences("quicksend", MODE_PRIVATE)
                    .edit().putBoolean("lang_asked", true).apply()
                AppCompatDelegate.setApplicationLocales(
                    LocaleListCompat.forLanguageTags(if (which == 0) "fa" else "en")
                )
            }
            .show()
    }

    private fun refreshPermissions() {
        permissionContainer.removeAllViews()
        val storageOk = PermissionFlow.missing(this, PermissionFlow.storagePermissions()).isEmpty()
        permissionContainer.addView(
            buildRow(getString(R.string.perm_storage_title), storageOk) {
                flow.request(listOf(PermissionFlow.storageGroup())) { refreshPermissions() }
            }
        )
        val nearbyOk = PermissionFlow.missing(this, PermissionFlow.nearbyPermissions()).isEmpty()
        permissionContainer.addView(
            buildRow(getString(R.string.perm_nearby_title), nearbyOk) {
                flow.request(listOf(PermissionFlow.nearbyGroup())) { refreshPermissions() }
            }
        )
        val installOk = PermissionFlow.canInstall(this)
        permissionContainer.addView(
            buildRow(getString(R.string.perm_install_title), installOk) {
                PermissionFlow.askInstallPermission(this) { refreshPermissions() }
            }
        )
    }

    private fun buildRow(title: String, ok: Boolean, onClick: () -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(10), 0, dp(10))

        val tv = TextView(this)
        tv.text = title
        tv.textSize = 14f
        tv.setTextColor(ContextCompat.getColor(this, R.color.text_main))
        row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val st = TextView(this)
        st.text = getString(if (ok) R.string.granted else R.string.not_granted)
        st.textSize = 13f
        st.setTextColor(ContextCompat.getColor(this, if (ok) R.color.success else R.color.danger))
        row.addView(st, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        if (!ok) {
            val btn = TextView(this)
            btn.text = getString(R.string.grant)
            btn.textSize = 13f
            btn.setTextColor(ContextCompat.getColor(this, R.color.accent))
            val p = dp(14)
            btn.setPadding(p, dp(6), p, dp(6))
            btn.background = ContextCompat.getDrawable(this, R.drawable.bg_icon_circle)
            btn.isClickable = true
            btn.setOnClickListener { onClick() }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.marginStart = dp(10)
            row.addView(btn, lp)
        }
        return row
    }

    private fun grantAll() {
        flow.request(listOf(PermissionFlow.storageGroup(), PermissionFlow.nearbyGroup())) {
            refreshPermissions()
            if (!PermissionFlow.canInstall(this)) {
                PermissionFlow.askInstallPermission(this) { refreshPermissions() }
            }
        }
    }

    private fun goSend() {
        val groups = mutableListOf<PermissionFlow.PermGroup>()
        if (PermissionFlow.missing(this, PermissionFlow.storagePermissions()).isNotEmpty())
            groups.add(PermissionFlow.storageGroup())
        if (PermissionFlow.missing(this, PermissionFlow.nearbyPermissions()).isNotEmpty())
            groups.add(PermissionFlow.nearbyGroup())
        if (groups.isEmpty()) {
            startActivity(Intent(this, SendActivity::class.java))
        } else {
            flow.request(groups) { ok ->
                if (ok) {
                    refreshPermissions()
                    startActivity(Intent(this, SendActivity::class.java))
                } else {
                    Toast.makeText(this, R.string.storage_required, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun goReceive() {
        if (PermissionFlow.missing(this, PermissionFlow.nearbyPermissions()).isNotEmpty()) {
            flow.request(listOf(PermissionFlow.nearbyGroup())) { ok ->
                if (ok) {
                    refreshPermissions()
                    startActivity(
                        Intent(this, TransferActivity::class.java)
                            .putExtra(TransferActivity.EXTRA_MODE, TransferActivity.MODE_RECEIVE)
                    )
                } else {
                    Toast.makeText(this, R.string.nearby_required, Toast.LENGTH_LONG).show()
                }
            }
        } else {
            startActivity(
                Intent(this, TransferActivity::class.java)
                    .putExtra(TransferActivity.EXTRA_MODE, TransferActivity.MODE_RECEIVE)
            )
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
