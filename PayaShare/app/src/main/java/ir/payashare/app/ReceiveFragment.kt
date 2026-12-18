package ir.payashare.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ReceiveFragment : Fragment() {

    private lateinit var recycler: RecyclerView
    private lateinit var adapter: RecvAdapter
    private lateinit var tvRecvStatus: TextView
    private lateinit var tvRecvHint: TextView
    private lateinit var actionBox: View
    private lateinit var tvActionTitle: TextView
    private lateinit var btnInstall: View
    private lateinit var btnRestore: View
    private lateinit var swCompat: com.google.android.material.materialswitch.MaterialSwitch
    private lateinit var tvNetHint: TextView

    private var handledManifest: Manifest? = null
    private var pendingSafKey: String? = null
    private var restoring = false

    private val safLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val key = pendingSafKey ?: return@registerForActivityResult
        if (uri != null) {
            try {
                requireContext().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) { }
            Prefs.get(requireContext()).edit().putString(key, uri.toString()).apply()
        }
        pendingSafKey = null
        tryRestoreNow()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? = inflater.inflate(R.layout.fragment_receive, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        recycler = view.findViewById(R.id.recyclerRecv)
        tvRecvStatus = view.findViewById(R.id.tvRecvStatus)
        tvRecvHint = view.findViewById(R.id.tvRecvHint)
        actionBox = view.findViewById(R.id.actionBox)
        tvActionTitle = view.findViewById(R.id.tvActionTitle)
        btnInstall = view.findViewById(R.id.btnInstall)
        btnRestore = view.findViewById(R.id.btnRestore)
        swCompat = view.findViewById(R.id.swCompat)
        tvNetHint = view.findViewById(R.id.tvNetHint)

        adapter = RecvAdapter()
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter

        swCompat.setOnCheckedChangeListener { _, c ->
            tvNetHint.visibility = if (c) View.VISIBLE else View.GONE
            if (c) {
                try { Session.tcp.startListen(Session.deviceName()) } catch (e: Exception) { }
            } else {
                if (Session.conn.value != ConnState.CONNECTED || Session.connectedEngine !== Session.tcp) {
                    try { Session.tcp.stopListen() } catch (e: Exception) { }
                }
            }
        }

        btnInstall.setOnClickListener { doInstall() }
        btnRestore.setOnClickListener { requestRestore() }

        lifecycleScope.launch {
            Session.recvTick.collect { adapter.notifyDataSetChanged(); renderActionBox() }
        }
        lifecycleScope.launch {
            Session.recvManifest.collect { m ->
                if (m != null && m !== handledManifest) {
                    handledManifest = m
                    checkSpace(m)
                }
                if (m == null) { handledManifest = null; actionBox.visibility = View.GONE }
                adapter.notifyDataSetChanged()
                renderActionBox()
            }
        }
        lifecycleScope.launch {
            Session.conn.collect {
                tvRecvStatus.text = when (Session.conn.value) {
                    ConnState.CONNECTED -> getString(R.string.connected_fmt, Session.connectedName.value)
                    ConnState.CONNECTING -> getString(R.string.scanning)
                    else -> getString(R.string.waiting_conn)
                }
                tvRecvHint.text = Session.engineLabel.value.ifEmpty {
                    getString(R.string.engine_nearby)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ensurePermsAndListen()
    }

    override fun onResume() {
        super.onResume()
        renderActionBox()
    }

    private fun ensurePermsAndListen() {
        val act = requireActivity()
        val name = Session.deviceName()
        PermFlow.askNearby(act) { ok1 ->
            if (!ok1) {
                Toast.makeText(requireContext(), getString(R.string.perm_denied), Toast.LENGTH_SHORT).show()
            }
            try { Session.nearby.startListen(name) } catch (e: Exception) { }
            try { Session.tcp.startListen(name) } catch (e: Exception) { }
            if (!PermFlow.hasAllFiles(requireContext())) {
                PermFlow.askAllFiles(act) { }
            }
        }
    }

    private fun checkSpace(m: Manifest) {
        val ctx = requireContext()
        val target = if (m.type == "app") {
            File(ctx.getExternalFilesDir("incoming") ?: ctx.filesDir, m.pkg ?: "app")
        } else {
            java.io.File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                "PayaShare"
            )
        }
        val free = DataAccess.freeBytes(target)
        if (free in 1 until m.totalBytes) {
            MaterialDialogs.confirm(
                requireActivity(),
                getString(R.string.not_enough_space) + "\n" +
                    getString(R.string.low_space_fmt, DataAccess.human(ctx, free), DataAccess.human(ctx, m.totalBytes))
            ) { ok ->
                if (!ok) Session.disconnect()
            }
        }
    }

    private fun renderActionBox() {
        if (!isAdded) return
        val m = Session.recvManifest.value ?: run { actionBox.visibility = View.GONE; return }
        val rows = Session.recvRows.value
        if (rows.isEmpty()) { actionBox.visibility = View.GONE; return }
        val apkRow = rows.firstOrNull { it.kind == ItemKind.APP_APK.name }
        val dataRows = rows.filter { it.kind == ItemKind.APP_DATA.name }
        val allOk = rows.all { it.done && it.ok }
        if (Session.recvAllDone.value && allOk) {
            actionBox.visibility = View.VISIBLE
            if (m.type == "app" && apkRow != null) {
                tvActionTitle.text = getString(R.string.app_card_fmt, m.appName ?: m.pkg ?: "", m.versionName ?: "?") +
                    "  •  " + getString(R.string.total_fmt, DataAccess.human(requireContext(), m.totalBytes)) +
                    "\n" + getString(R.string.install_first_note)
                val installed = m.pkg != null && InstallUtil.isInstalled(requireContext(), m.pkg)
                btnRestore.isEnabled = installed && apkRow.finalFile != null && dataRows.all { it.finalFile != null }
                btnInstall.visibility = if (installed) View.GONE else View.VISIBLE
                if (installed && btnRestore.isEnabled) {
                    tvActionTitle.text = getString(R.string.install_done)
                }
                if (!installed && !btnRestore.isEnabled && apkRow.finalFile == null) {
                    btnInstall.isEnabled = false
                } else btnInstall.isEnabled = true
                val limitNote = view?.findViewById<TextView>(R.id.tvRestoreLimit)
                if (limitNote != null) {
                    limitNote.visibility = if (android.os.Build.VERSION.SDK_INT >= 33) View.VISIBLE else View.GONE
                    limitNote.text = getString(R.string.restore_limit_13)
                }
            } else {
                tvActionTitle.text = getString(R.string.all_done_fmt, DataAccess.human(requireContext(), m.totalBytes)) +
                    " — " + getString(R.string.save_done)
                btnInstall.visibility = View.GONE
                btnRestore.visibility = View.GONE
            }
        } else {
            actionBox.visibility = View.GONE
        }
    }

    private fun doInstall() {
        val m = Session.recvManifest.value ?: return
        val rows = Session.recvRows.value
        val apkRow = rows.firstOrNull { it.kind == ItemKind.APP_APK.name } ?: return
        val f = apkRow.finalFile ?: apkRow.tempFile ?: return
        val act = requireActivity()
        PermFlow.askInstall(act)
        if (InstallUtil.install(act, f)) {
            Toast.makeText(requireContext(), getString(R.string.installing), Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestRestore() {
        if (restoring) return
        val m = Session.recvManifest.value ?: return
        val pkg = m.pkg ?: return
        val ctx = requireContext()
        MaterialDialogs.confirm(
            requireActivity(),
            getString(R.string.restore_q_fmt, m.appName ?: pkg, DataAccess.human(ctx, m.dataParts.sumOf { it.size }))
        ) { ok ->
            if (ok) tryRestoreNow()
        }
    }

    private fun tryRestoreNow() {
        if (restoring) return
        val m = Session.recvManifest.value ?: return
        val pkg = m.pkg ?: return
        val ctx = requireContext()
        val dataParts = Session.recvRows.value.filter { it.kind == ItemKind.APP_DATA.name }.mapNotNull { it.finalFile }
        if (dataParts.isEmpty()) return
        if (!InstallUtil.isInstalled(ctx, pkg)) {
            Toast.makeText(requireContext(), getString(R.string.install_first_note), Toast.LENGTH_SHORT).show()
            return
        }
        val canDirectData = DataAccess.canWriteDirect(DataAccess.androidDataRoot())
        val needObb = dataParts.any { it.length() > 0 } && hasObbEntries(dataParts)
        if (!canDirectData && DataAccess.safTree(ctx, DataAccess.SAF_KEY_DATA) == null) {
            pendingSafKey = DataAccess.SAF_KEY_DATA
            MaterialDialogs.confirm(requireActivity(), getString(R.string.perm_data_q)) { ok ->
                if (ok) {
                    try {
                        safLauncher.launch(DataAccess.safInitialUri(DataAccess.SAF_KEY_DATA))
                    } catch (e: Exception) {
                        safLauncher.launch(null)
                    }
                }
            }
            return
        }
        restoring = true
        tvActionTitle.text = getString(R.string.restore_running)
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                DataAccess.unzipParts(ctx, dataParts) { d, t ->
                    Session.recvTick.value = Session.recvTick.value + 1
                }
            }
            restoring = false
            if (ok) {
                MaterialDialogs.info(requireActivity(), getString(R.string.restore_done))
                tvActionTitle.text = getString(R.string.restore_done)
                withContext(Dispatchers.IO) {
                    for (p in dataParts) try { p.delete() } catch (e: Exception) { }
                }
                if (m.pkg != null) InstallUtil.launchApp(requireActivity(), m.pkg)
            } else {
                MaterialDialogs.info(requireActivity(), getString(R.string.restore_limit_13))
                tvActionTitle.text = getString(R.string.transfer_failed)
            }
        }
    }

    private fun hasObbEntries(parts: List<File>): Boolean = try {
        parts.any { p ->
            val zis = java.util.zip.ZipInputStream(java.io.FileInputStream(p))
            var found = false
            var e = zis.nextEntry
            while (e != null && !found) {
                if (e.name.startsWith("obb/")) found = true
                e = zis.nextEntry
            }
            zis.close()
            found
        }
    } catch (e: Exception) { false }

    inner class RecvAdapter : RecyclerView.Adapter<RecvAdapter.VH>() {

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val name: TextView = v.findViewById(R.id.tvRecvName)
            val state: TextView = v.findViewById(R.id.tvRecvState)
            val pb: ProgressBar = v.findViewById(R.id.pbRecv)
            val btnOpen: TextView = v.findViewById(R.id.btnOpen)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_transfer, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = Session.recvRows.value.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val row = Session.recvRows.value.getOrNull(position) ?: return
            h.name.text = row.name
            val ctx = h.itemView.context
            when {
                row.done && row.ok -> {
                    h.state.text = getString(R.string.all_done_fmt, DataAccess.human(ctx, row.size))
                    h.pb.progress = 100
                }
                row.done && !row.ok -> {
                    h.state.text = getString(R.string.transfer_failed)
                    h.state.setTextColor(resources.getColor(R.color.error_color, null))
                }
                else -> {
                    h.state.text = DataAccess.human(ctx, row.received) + " / " + DataAccess.human(ctx, row.size)
                }
            }
            h.pb.isIndeterminate = !row.done && row.received == 0L && row.size > 0
            if (!row.done && row.size > 0) {
                h.pb.progress = ((row.received * 100) / row.size).toInt().coerceIn(0, 100)
            }
            val canOpen = row.done && row.ok && row.finalFile != null &&
                (row.kind == ItemKind.APP_APK.name || row.kind == ItemKind.FILE.name ||
                    row.kind == ItemKind.IMAGE.name || row.kind == ItemKind.VIDEO.name ||
                    row.kind == ItemKind.AUDIO.name)
            h.btnOpen.visibility = if (canOpen) View.VISIBLE else View.GONE
            h.btnOpen.text = if (row.kind == ItemKind.APP_APK.name) getString(R.string.install_btn) else getString(R.string.open_btn)
            h.btnOpen.setOnClickListener {
                val f = row.finalFile ?: return@setOnClickListener
                if (row.kind == ItemKind.APP_APK.name) {
                    doInstallFor(f)
                } else {
                    openFile(f)
                }
            }
        }
    }

    private fun doInstallFor(f: File) {
        val act = requireActivity()
        PermFlow.askInstall(act)
        if (InstallUtil.install(act, f)) {
            Toast.makeText(requireContext(), getString(R.string.installing), Toast.LENGTH_SHORT).show()
        }
    }

    private fun openFile(f: File) {
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                requireContext(), requireContext().packageName + ".fileprovider", f
            )
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, MediaUtils.mimeTypeFor(f.name))
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(requireContext(), f.name, Toast.LENGTH_SHORT).show()
        }
    }
}
