package ir.payashare.app

import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val sendFragment by lazy { SendFragment() }
    private val receiveFragment by lazy { ReceiveFragment() }
    private val appsFragment by lazy { AppsFragment() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val nav = findViewById<BottomNavigationView>(R.id.bottomNav)
        nav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_send -> show(sendFragment)
                R.id.nav_receive -> show(receiveFragment)
                R.id.nav_apps -> show(appsFragment)
            }
            true
        }
        if (savedInstanceState == null) show(sendFragment)

        // SHAREit-style twin circles jump to their tabs — and if the tab is
        // already open, they RESTART discovery/listening so every tap does
        // something visible (previously setting the same selectedItemId was a
        // no-op and the big Send button appeared completely dead).
        findViewById<View>(R.id.btnCircleSend).setOnClickListener {
            if (nav.selectedItemId == R.id.nav_send) {
                startDiscovery()
            } else {
                nav.selectedItemId = R.id.nav_send
            }
        }
        findViewById<View>(R.id.btnCircleReceive).setOnClickListener {
            if (nav.selectedItemId == R.id.nav_receive) {
                startListening()
            } else {
                nav.selectedItemId = R.id.nav_receive
            }
        }

        findViewById<TextView>(R.id.btnLangFa).setOnClickListener {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("fa"))
        }
        findViewById<TextView>(R.id.btnLangEn).setOnClickListener {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en"))
        }

        Session.onIncomingRequest = { eng, fullId, name ->
            MaterialDialogs.confirm(this, getString(R.string.allow_conn_q, name)) { ok ->
                if (ok) {
                    val raw = fullId.removePrefix("n:").removePrefix("t:")
                    eng.accept(raw)
                } else eng.reject(fullId)
            }
        }

        lifecycleScope.launch {
            Session.conn.collect { renderStatus() }
        }
        lifecycleScope.launch {
            Session.connectedName.collect { renderStatus() }
        }
    }

    private fun renderStatus() {
        val tv = findViewById<TextView>(R.id.tvStatus)
        val st = Session.conn.value
        tv.text = when (st) {
            ConnState.CONNECTED -> getString(R.string.connected_fmt, Session.connectedName.value) + "  •  " + engineText()
            else -> engineText()
        }
    }

    private fun engineText(): String {
        return try {
            val ok = com.google.android.gms.common.GoogleApiAvailability.getInstance()
                .isGooglePlayServicesAvailable(this) == com.google.android.gms.common.ConnectionResult.SUCCESS
            if (ok) Session.nearbyLabel() else Session.tcpLabel()
        } catch (e: Exception) { Session.nearbyLabel() }
    }

    private fun show(f: Fragment) {
        supportFragmentManager.beginTransaction().replace(R.id.container, f).commitAllowingStateLoss()
    }

    private fun startDiscovery() {
        val name = Session.deviceName()
        try { Session.nearby.startDiscover(name) } catch (e: Exception) { }
        try { Session.tcp.startDiscover(name) } catch (e: Exception) { }
        Toast.makeText(this, getString(R.string.scanning), Toast.LENGTH_SHORT).show()
    }

    private fun startListening() {
        val name = Session.deviceName()
        try { Session.nearby.startListen(name) } catch (e: Exception) { }
        try { Session.tcp.startListen(name) } catch (e: Exception) { }
        Toast.makeText(this, getString(R.string.waiting_conn), Toast.LENGTH_SHORT).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED }
        PermFlow.handleResult(requestCode, granted)
    }
}
