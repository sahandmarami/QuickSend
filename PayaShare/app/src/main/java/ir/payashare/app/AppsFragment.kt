package ir.payashare.app

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AppsFragment : Fragment() {

    private var apps: List<AppEntry> = emptyList()
    private var shown: List<AppEntry> = emptyList()
    private val selected = LinkedHashSet<String>()
    @Volatile private var sending = false
    private var pendingSend = false
    @Volatile private var sizeScanCancelled = false
    private lateinit var recycler: RecyclerView
    private lateinit var adapter: AppsAdapter
    private lateinit var tvSelected: TextView
    private lateinit var btnSend: View
    private lateinit var swWithData: MaterialSwitch
    private lateinit var swSystem: MaterialSwitch
    private lateinit var etSearch: TextView
    private lateinit var progressBox: View
    private lateinit var footer: View
    private lateinit var pbApps: ProgressBar
    private lateinit var tvAppsPhase: TextView
    private lateinit var tvAppsEmpty: TextView

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? = inflater.inflate(R.layout.fragment_apps, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        recycler = view.findViewById(R.id.recyclerApps)
        tvSelected = view.findViewById(R.id.tvAppsSelected)
        btnSend = view.findViewById(R.id.btnSendApps)
        swWithData = view.findViewById(R.id.swWithData)
        swSystem = view.findViewById(R.id.swSystem)
        etSearch = view.findViewById(R.id.etSearch)
        progressBox = view.findViewById(R.id.progressBoxApps)
        footer = view.findViewById(R.id.footer)
        pbApps = view.findViewById(R.id.pbApps)
        tvAppsPhase = view.findViewById(R.id.tvAppsPhase)
        tvAppsEmpty = view.findViewById(R.id.tvAppsEmpty)

        adapter = AppsAdapter()
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter

        swSystem.setOnCheckedChangeListener { _, c -> filter() }
        etSearch.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            override fun afterTextChanged(s: android.text.Editable?) { filter() }
        })

        btnSend.setOnClickListener { requestSend() }
        view.findViewById<TextView>(R.id.btnAppsCancel).setOnClickListener { cancelSend() }

        lifecycleScope.launch {
            Session.sendState.collect { st -> renderState(st) }
        }
        lifecycleScope.launch {
            Session.sendLabel.collect { tvAppsPhase.text = it }
        }
        lifecycleScope.launch {
            Session.sendProg.collect { p ->
                if (p != null && p.total > 0) {
                    pbApps.isIndeterminate = false
                    pbApps.progress = ((p.bytes * 100) / p.total).toInt().coerceIn(0, 100)
                }
            }
        }

        loadApps()
    }

    private fun renderState(st: String) {
        val busy = st == "preparing" || st == "zipping" || st == "sending"
        progressBox.visibility = if (busy) View.VISIBLE else View.GONE
        footer.visibility = if (busy) View.GONE else View.VISIBLE
        if (st == "preparing") tvAppsPhase.text = getString(R.string.phase_prep)
        if (st == "done") tvAppsPhase.text = getString(R.string.phase_done)
        if (st == "failed") tvAppsPhase.text = getString(R.string.transfer_failed)
        if (st == "cancelled") tvAppsPhase.text = getString(R.string.cancelled)
    }

    private fun loadApps() {
        val ctx = requireContext()
        tvAppsEmpty.visibility = View.GONE
        lifecycleScope.launch {
            // Load ALL apps once (user + system); the "system apps" switch filters locally.
            apps = withContext(Dispatchers.IO) {
                try {
                    MediaUtils.installedApps(ctx, true)
                } catch (e: Throwable) {
                    // even on unexpected memory problems never crash the tab
                    emptyList()
                }
            }
            filter()
            sizeScanCancelled = false
            // Data-size scan only for user apps (system apps are not sendable)
            val scanTargets = apps.filter { !it.isSystem }
            lifecycleScope.launch(Dispatchers.IO) {
                for (chunk in scanTargets.chunked(6)) {
                    if (sizeScanCancelled) break
                    chunk.map { a ->
                        async {
                            try { a.dataSize = DataAccess.appDataSize(ctx, a.pkg) } catch (e: Throwable) { }
                        }
                    }.awaitAll()
                    lifecycleScope.launch(Dispatchers.Main) {
                        if (isAdded) adapter.notifyDataSetChanged()
                    }
                }
            }
        }
    }

    private fun filter() {
        val q = etSearch.text?.toString()?.trim()?.lowercase() ?: ""
        val showSys = try { swSystem.isChecked } catch (e: Exception) { false }
        shown = apps.filter {
            (showSys || !it.isSystem) &&
                (it.pkg.contains(q) || it.label.lowercase().contains(q))
        }
        adapter.notifyDataSetChanged()
        tvAppsEmpty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateFooter() {
        val ctx = requireContext()
        val sel = apps.filter { selected.contains(it.pkg) }
        if (sel.isEmpty()) {
            tvSelected.text = getString(R.string.nothing_selected)
        } else {
            val total = sel.sumOf { it.apkSize } +
                sel.filter { swWithData.isChecked && it.dataSize > 0 }.sumOf { it.dataSize }
            tvSelected.text = getString(R.string.selected_fmt, sel.size, DataAccess.human(ctx, total))
        }
        adapter.notifyDataSetChanged()
    }

    private fun requestSend() {
        if (sending) return
        val ctx = requireContext()
        if (selected.isEmpty()) {
            Toast.makeText(ctx, getString(R.string.nothing_selected), Toast.LENGTH_SHORT).show()
            return
        }
        if (Session.conn.value != ConnState.CONNECTED || Session.connectedEngine == null) {
            Toast.makeText(ctx, getString(R.string.need_conn), Toast.LENGTH_SHORT).show()
            return
        }
        PermFlow.askNearby(requireActivity()) { ok1 ->
            if (!ok1) {
                Toast.makeText(ctx, getString(R.string.perm_denied), Toast.LENGTH_SHORT).show()
                return@askNearby
            }
            if (PermFlow.hasAllFiles(ctx)) {
                beginSendApps()
            } else {
                pendingSend = true
                PermFlow.askAllFiles(requireActivity()) { }
            }
        }
    }

    private fun beginSendApps() {
        if (sending) return
        val ctx = requireContext()
        val eng = Session.connectedEngine ?: return
        val sel = apps.filter { selected.contains(it.pkg) }
        sending = true
        Session.sendState.value = "preparing"
        lifecycleScope.launch {
            val withData = swWithData.isChecked
            var allOk = true
            for ((ai, app) in sel.withIndex()) {
                if (eng.cancelled) break
                Session.sendLabel.value = getString(R.string.app_card_fmt, app.label, app.versionName ?: "?")
                val files = ArrayList<File>()
                val items = ArrayList<ManifestItem>()
                val outDir = File(ctx.getExternalFilesDir("backup") ?: ctx.filesDir, app.pkg)
                val parts: List<DataAccess.ZipPart> = if (withData && app.dataSize > 0) {
                    withContext(Dispatchers.IO) {
                        val free = DataAccess.freeBytes(outDir.parentFile ?: ctx.filesDir)
                        if (free in 1 until app.dataSize) null else DataAccess.zipAppData(
                            ctx, app.pkg, outDir,
                            { d, t ->
                                Session.sendLabel.value = getString(
                                    R.string.phase_zip_fmt, app.label,
                                    DataAccess.human(ctx, d) + "/" + DataAccess.human(ctx, t)
                                )
                            },
                            { eng.cancelled }
                        )
                    } ?: emptyList()
                } else emptyList()

                val apkFile = File(app.apkPath)
                files.add(apkFile)
                items.add(ManifestItem(app.label + "_" + app.versionName + ".apk", apkFile.length(), ItemKind.APP_APK.name))
                for (p in parts) {
                    files.add(p.file)
                    items.add(ManifestItem(p.file.name, p.bytes, ItemKind.APP_DATA.name))
                }
                val manifest = Manifest("app", Session.deviceName(), app.label, app.pkg, app.versionName, items)
                Session.sendState.value = "sending"
                val ok = TransferManager.sendPlan(
                    eng, manifest, files,
                    onProgress = { i, b, t ->
                        Session.sendProg.value = SendProg(i, b, t)
                        val it2 = manifest.items.getOrNull(i)
                        if (it2 != null) {
                            Session.sendLabel.value = getString(
                                R.string.phase_send_fmt, it2.name,
                                DataAccess.human(ctx, b), DataAccess.human(ctx, t)
                            )
                        }
                    },
                    onIndexChanged = {
                        Session.sendProg.value = SendProg(it, 0, manifest.items.getOrNull(it)?.size ?: 0)
                        Session.sendLabel.value = getString(R.string.part_fmt, ai + 1, sel.size)
                    }
                )
                if (!ok) {
                    allOk = false
                    break
                }
                withContext(Dispatchers.IO) {
                    for (p in parts) try { p.file.delete() } catch (e: Exception) { }
                }
            }
            sending = false
            Session.sendState.value = when {
                eng.cancelled -> "cancelled"
                allOk -> "done"
                else -> "failed"
            }
            if (allOk) selected.clear()
            updateFooter()
        }
    }

    private fun cancelSend() {
        Session.connectedEngine?.cancelled = true
        Session.disconnect()
        sending = false
        Session.sendState.value = "cancelled"
    }

    override fun onResume() {
        super.onResume()
        if (pendingSend) {
            pendingSend = false
            if (PermFlow.hasNearby(requireContext()) && PermFlow.hasAllFiles(requireContext())) {
                beginSendApps()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        sizeScanCancelled = true
    }

    inner class AppsAdapter : RecyclerView.Adapter<AppsAdapter.VH>() {

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val img: ImageView = v.findViewById(R.id.imgApp)
            val label: TextView = v.findViewById(R.id.tvAppLabel)
            val sizes: TextView = v.findViewById(R.id.tvAppSizes)
            val cb: CheckBox = v.findViewById(R.id.cbApp)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = shown.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val a = shown[position]
            h.label.text = a.label
            val ctx = h.itemView.context
            val apkText = getString(R.string.apk_fmt, DataAccess.human(ctx, a.apkSize))
            val dataText = when {
                a.dataSize == -2L -> getString(R.string.data_pending)
                a.dataSize == -1L -> getString(R.string.data_fmt, getString(R.string.data_no_access))
                a.dataSize == 0L -> getString(R.string.data_fmt, getString(R.string.data_zero))
                else -> getString(R.string.data_fmt, DataAccess.human(ctx, a.dataSize))
            }
            h.sizes.text = "$apkText  •  $dataText"
            try { h.img.setImageDrawable(a.icon) } catch (e: Exception) { }
            h.cb.setOnCheckedChangeListener(null)
            h.cb.isChecked = selected.contains(a.pkg)
            h.cb.setOnCheckedChangeListener { _, c ->
                if (c) selected.add(a.pkg) else selected.remove(a.pkg)
                updateFooter()
            }
            h.itemView.setOnClickListener {
                val c = !selected.contains(a.pkg)
                if (c) selected.add(a.pkg) else selected.remove(a.pkg)
                h.cb.isChecked = c
                updateFooter()
            }
        }
    }
}
