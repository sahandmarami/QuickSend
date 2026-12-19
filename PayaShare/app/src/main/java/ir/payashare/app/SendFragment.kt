package ir.payashare.app

import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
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
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SendFragment : Fragment() {

    data class SendItem(
        val key: String,
        val name: String,
        val size: Long,
        val kind: ItemKind,
        val file: File?,
        val uri: Uri?
    )

    private var tab = 0
    private val lists = HashMap<Int, List<SendItem>>()
    private val selected = LinkedHashSet<String>()
    @Volatile private var sending = false
    private var pendingSend = false
    private var loadJob: Job? = null

    private lateinit var recycler: RecyclerView
    private lateinit var adapter: FileAdapter
    private lateinit var tvSelected: TextView
    private lateinit var btnSend: View
    private lateinit var progressBox: View
    private lateinit var footer: View
    private lateinit var pbSend: ProgressBar
    private lateinit var tvPhase: TextView
    private lateinit var tvEmpty: TextView
    private lateinit var chipsWrap: LinearLayout
    private lateinit var tvScanHint: TextView
    private lateinit var btnPickFiles: TextView

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris == null) return@registerForActivityResult
        val ctx = requireContext()
        val cur = lists[3] ?: emptyList()
        val added = ArrayList<SendItem>()
        var n = cur.size
        for (u in uris) {
            var name = "file$n"
            var size = 0L
            try {
                ctx.contentResolver.query(
                    u,
                    arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
                    null, null, null
                )?.use { c ->
                    if (c.moveToFirst()) {
                        name = c.getString(0) ?: name
                        size = c.getLong(1)
                    }
                }
            } catch (e: Exception) { }
            added.add(SendItem(u.toString(), name, size, ItemKind.FILE, null, u))
            n++
        }
        lists[3] = cur + added
        refreshList()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? = inflater.inflate(R.layout.fragment_send, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        recycler = view.findViewById(R.id.recycler)
        tvSelected = view.findViewById(R.id.tvSelected)
        btnSend = view.findViewById(R.id.btnSend)
        progressBox = view.findViewById(R.id.progressBox)
        footer = view.findViewById(R.id.footer)
        pbSend = view.findViewById(R.id.pbSend)
        tvPhase = view.findViewById(R.id.tvPhase)
        tvEmpty = view.findViewById(R.id.tvEmpty)
        chipsWrap = view.findViewById(R.id.chipsWrap)
        tvScanHint = view.findViewById(R.id.tvScanHint)
        btnPickFiles = view.findViewById(R.id.btnPickFiles)

        adapter = FileAdapter()
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter

        val tabs = view.findViewById<TabLayout>(R.id.tabLayout)
        tabs.addTab(tabs.newTab().setText(R.string.cat_images))
        tabs.addTab(tabs.newTab().setText(R.string.cat_videos))
        tabs.addTab(tabs.newTab().setText(R.string.cat_music))
        tabs.addTab(tabs.newTab().setText(R.string.cat_files))
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(t: TabLayout.Tab) {
                tab = t.position
                // The "pick any file" button belongs to the Files tab only
                btnPickFiles.visibility = if (tab == 3) View.VISIBLE else View.GONE
                refreshList()
            }
            override fun onTabUnselected(t: TabLayout.Tab) { }
            override fun onTabReselected(t: TabLayout.Tab) { }
        })

        btnPickFiles.setOnClickListener {
            pickFiles.launch(arrayOf("*/*"))
        }

        btnSend.setOnClickListener { requestSend() }
        view.findViewById<TextView>(R.id.btnCancel).setOnClickListener { cancelSend() }

        lifecycleScope.launch {
            Session.sendState.collect { st -> renderState(st) }
        }
        lifecycleScope.launch {
            Session.sendProg.collect { p ->
                if (p != null && p.total > 0) {
                    pbSend.isIndeterminate = false
                    pbSend.progress = ((p.bytes * 100) / p.total).toInt().coerceIn(0, 100)
                }
            }
        }
        lifecycleScope.launch {
            Session.sendLabel.collect { tvPhase.text = it }
        }
        lifecycleScope.launch {
            Session.devices.collect { renderDevices(it) }
        }
        lifecycleScope.launch {
            Session.conn.collect { renderDevices(Session.devices.value) }
        }

        refreshList()
    }

    private fun renderState(st: String) {
        val busy = st == "preparing" || st == "zipping" || st == "sending"
        progressBox.visibility = if (busy) View.VISIBLE else View.GONE
        footer.visibility = if (busy) View.GONE else View.VISIBLE
        if (st == "preparing") tvPhase.text = getString(R.string.phase_prep)
        if (st == "done") {
            tvPhase.text = getString(R.string.phase_done)
            Toast.makeText(requireContext(), getString(R.string.phase_done), Toast.LENGTH_SHORT).show()
        }
        if (st == "failed") {
            tvPhase.text = getString(R.string.transfer_failed)
            Toast.makeText(requireContext(), getString(R.string.transfer_failed), Toast.LENGTH_SHORT).show()
        }
        if (st == "cancelled") {
            tvPhase.text = getString(R.string.cancelled)
        }
    }

    private fun renderDevices(devices: List<DeviceInfo>) {
        if (!isAdded) return
        chipsWrap.removeAllViews()
        val st = Session.conn.value
        if (st == ConnState.CONNECTED) {
            tvScanHint.text = getString(R.string.connected_fmt, Session.connectedName.value)
            return
        }
        if (devices.isEmpty()) {
            tvScanHint.text = getString(R.string.no_devices)
            return
        }
        tvScanHint.text = getString(R.string.pick_device_hint)
        for (d in devices) {
            val chip = TextView(requireContext())
            chip.text = d.name
            chip.setPadding(28, 10, 28, 10)
            chip.setBackgroundResource(R.drawable.bg_pill_blue)
            chip.setTextColor(resources.getColor(R.color.primary_dark, null))
            chip.textSize = 13f
            chip.setOnClickListener { Session.connectDevice(d.id) }
            chipsWrap.addView(chip)
            val sp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            sp.marginEnd = 12
            chip.layoutParams = sp
        }
    }

    override fun onResume() {
        super.onResume()
        if (pendingSend) {
            pendingSend = false
            if (PermFlow.hasNearby(requireContext()) && PermFlow.hasAllFiles(requireContext())) {
                beginSend()
            }
        }
        if (Session.conn.value != ConnState.CONNECTED && !sending) {
            val name = Session.deviceName()
            try { Session.nearby.startDiscover(name) } catch (e: Exception) { }
            try { Session.tcp.startDiscover(name) } catch (e: Exception) { }
        }
    }

    override fun onPause() {
        super.onPause()
        if (Session.conn.value != ConnState.CONNECTED && !sending) {
            try { Session.nearby.stopDiscover() } catch (e: Exception) { }
            try { Session.tcp.stopDiscover() } catch (e: Exception) { }
        }
    }

    private fun refreshList() {
        loadJob?.cancel()
        val ctx = requireContext()
        val t = tab
        val cached = lists[t]
        if (cached != null) {
            adapter.setItems(cached)
            return
        }
        adapter.setItems(emptyList())
        tvEmpty.visibility = View.GONE
        loadJob = lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                try {
                    when (t) {
                        0 -> MediaUtils.images(ctx).map { r ->
                            val f = r.path?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
                            SendItem(f?.absolutePath ?: r.uri.toString(), r.name, r.size, ItemKind.IMAGE, f, r.uri)
                        }
                        1 -> MediaUtils.videos(ctx).map { r ->
                            val f = r.path?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
                            SendItem(f?.absolutePath ?: r.uri.toString(), r.name, r.size, ItemKind.VIDEO, f, r.uri)
                        }
                        2 -> MediaUtils.audio(ctx).map { r ->
                            val f = r.path?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
                            SendItem(f?.absolutePath ?: r.uri.toString(), r.name, r.size, ItemKind.AUDIO, f, r.uri)
                        }
                        else -> emptyList()
                    }
                } catch (e: Throwable) {
                    emptyList()
                }
            }
            lists[t] = items
            if (t == tab) adapter.setItems(items)
        }
    }

    private fun updateFooter() {
        val ctx = requireContext()
        val items = allItems()
        val sel = items.filter { selected.contains(it.key) }
        if (sel.isEmpty()) {
            tvSelected.text = getString(R.string.nothing_selected)
        } else {
            val total = sel.sumOf { it.size }
            tvSelected.text = getString(R.string.selected_fmt, sel.size, DataAccess.human(ctx, total))
        }
        adapter.notifyDataSetChanged()
    }

    private fun allItems(): List<SendItem> {
        val cur = lists[tab] ?: emptyList()
        val others = ArrayList<SendItem>()
        for ((t, l) in lists) if (t != tab) others.addAll(l.filter { selected.contains(it.key) })
        return cur + others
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
                beginSend()
            } else {
                pendingSend = true
                PermFlow.askAllFiles(requireActivity()) { }
            }
        }
    }

    private fun beginSend() {
        if (sending) return
        val eng = Session.connectedEngine ?: return
        sending = true
        val ctx = requireContext()
        Session.sendState.value = "preparing"
        val items = allItems().filter { selected.contains(it.key) }
        lifecycleScope.launch {
            val prepared = withContext(Dispatchers.IO) {
                val out = ArrayList<Pair<SendItem, File>>()
                for (it in items) {
                    if (it.file != null) {
                        out.add(it to it.file)
                    } else if (it.uri != null) {
                        val f = MediaUtils.copyUriToCache(ctx, it.uri, it.name)
                        if (f != null && f.length() > 0) {
                            out.add(SendItem(it.key, it.name, f.length(), it.kind, f, null) to f)
                        }
                    }
                }
                out
            }
            if (prepared.isEmpty()) {
                sending = false
                Session.sendState.value = "failed"
                return@launch
            }
            val manifest = Manifest(
                "files", Session.deviceName(), null, null, null,
                prepared.map { ManifestItem(it.first.name, it.second.length(), it.first.kind.name) }
            )
            Session.sendState.value = "sending"
            val ok = TransferManager.sendPlan(
                eng, manifest, prepared.map { it.second },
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
                onIndexChanged = { Session.sendProg.value = SendProg(it, 0, manifest.items.getOrNull(it)?.size ?: 0) }
            )
            sending = false
            Session.sendState.value = when {
                ok -> "done"
                eng.cancelled -> "cancelled"
                else -> "failed"
            }
            if (ok) selected.clear()
            updateFooter()
        }
    }

    private fun cancelSend() {
        Session.connectedEngine?.cancelled = true
        Session.disconnect()
        sending = false
        Session.sendState.value = "cancelled"
    }

    inner class FileAdapter : RecyclerView.Adapter<FileAdapter.VH>() {

        private var items: List<SendItem> = emptyList()

        fun setItems(list: List<SendItem>) {
            items = list
            tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            recycler.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
            notifyDataSetChanged()
            updateFooter()
        }

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val circle: View = v.findViewById(R.id.viewCircle)
            val img: ImageView = v.findViewById(R.id.imgType)
            val thumbView: com.google.android.material.imageview.ShapeableImageView = v.findViewById(R.id.imgThumb)
            val name: TextView = v.findViewById(R.id.tvName)
            val size: TextView = v.findViewById(R.id.tvSize)
            val cb: androidx.appcompat.widget.AppCompatCheckBox = v.findViewById(R.id.cbPick)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_file, parent, false)
            return VH(v)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(h: VH, position: Int) {
            val item = items[position]
            h.name.text = item.name
            h.size.text = DataAccess.human(h.itemView.context, item.size)
            bindIcon(h, item)
            h.cb.setOnCheckedChangeListener(null)
            h.cb.isChecked = selected.contains(item.key)
            h.cb.setOnCheckedChangeListener { _, c ->
                if (c) selected.add(item.key) else selected.remove(item.key)
                updateFooter()
            }
            h.itemView.setOnClickListener { v ->
                val c = !selected.contains(item.key)
                if (c) selected.add(item.key) else selected.remove(item.key)
                h.cb.isChecked = c
                updateFooter()
            }
        }

        private fun bindIcon(h: VH, item: SendItem) {
            val wantThumb = (item.kind == ItemKind.IMAGE || item.kind == ItemKind.VIDEO) && item.uri != null
            if (wantThumb) {
                val bmp = MediaUtils.peekThumb(item.uri!!)
                if (bmp != null) {
                    showThumb(h, bmp)
                    return
                }
            }
            showIcon(h, item.kind)
            if (wantThumb) {
                val uri = item.uri!!
                h.itemView.tag = uri
                val view = h
                lifecycleScope.launch {
                    val b = withContext(Dispatchers.IO) { MediaUtils.thumb(requireContext(), uri) }
                    if (b != null && isAdded && view.itemView.tag == uri) showThumb(view, b)
                }
            } else {
                h.itemView.tag = null
            }
        }

        private fun showThumb(h: VH, bmp: android.graphics.Bitmap) {
            h.circle.visibility = View.GONE
            h.img.visibility = View.GONE
            h.thumbView.visibility = View.VISIBLE
            h.thumbView.setImageBitmap(bmp)
        }

        private fun showIcon(h: VH, kind: ItemKind) {
            h.circle.visibility = View.VISIBLE
            h.thumbView.visibility = View.GONE
            h.img.visibility = View.VISIBLE
            val bgRes = when (kind) {
                ItemKind.IMAGE -> R.drawable.bg_circle_amber
                ItemKind.VIDEO -> R.drawable.bg_circle_blue
                ItemKind.AUDIO -> R.drawable.bg_circle_purple
                else -> R.drawable.bg_circle_green
            }
            val iconRes = when (kind) {
                ItemKind.IMAGE -> R.drawable.ic_image
                ItemKind.VIDEO -> R.drawable.ic_video
                ItemKind.AUDIO -> R.drawable.ic_music
                else -> R.drawable.ic_file
            }
            h.circle.setBackgroundResource(bgRes)
            h.img.setImageResource(iconRes)
            h.img.setColorFilter(0xFFFFFFFF.toInt())
        }
    }
}
