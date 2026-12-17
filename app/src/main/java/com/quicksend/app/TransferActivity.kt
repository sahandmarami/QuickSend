package com.quicksend.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

class TransferActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_FILES_JSON = "files_json"
        const val MODE_SEND = "send"
        const val MODE_RECEIVE = "receive"
        private const val PROTOCOL_VERSION = 1
        private const val SEND_TIMEOUT_MS = 15L * 60L * 1000L
    }

    private enum class UiState { SEARCHING, CONNECTED, TRANSFERRING, DONE }

    private lateinit var nearby: NearbyManager
    private var mode: String = MODE_RECEIVE
    private var files: List<SendFile> = emptyList()

    private lateinit var txtStatus: TextView
    private lateinit var txtStatusHint: TextView
    private lateinit var frameRadar: View
    private lateinit var txtDevicesTitle: TextView
    private lateinit var recyclerDevices: RecyclerView
    private lateinit var sectionProgress: View
    private lateinit var progressTotal: LinearProgressIndicator
    private lateinit var txtSpeed: TextView
    private lateinit var recyclerProgress: RecyclerView
    private lateinit var sectionDone: View
    private lateinit var txtDoneSummary: TextView
    private lateinit var txtSaveHint: TextView
    private lateinit var btnDone: MaterialButton
    private lateinit var imgPulse: ImageView

    private lateinit var deviceAdapter: DeviceAdapter
    private lateinit var progressAdapter: ProgressAdapter
    private val progressRows = mutableListOf<ProgressRow>()
    private val devices = LinkedHashMap<String, String>()

    @Volatile private var endpointId: String? = null
    @Volatile private var connectedName: String = ""

    // sending
    private val sendWaiters = ConcurrentHashMap<Long, CancellableContinuation<Boolean>>()
    private val sendWatchers = ConcurrentHashMap<Long, (Long, Long) -> Unit>()
    private var sentCount = 0

    // receiving
    @Volatile private var expectingHeader = true
    @Volatile private var currentDest: FileSaver.Destination? = null
    @Volatile private var currentOut: OutputStream? = null
    @Volatile private var currentDigest: MessageDigest? = null
    @Volatile private var currentSha: String = ""
    @Volatile private var currentStreamPayloadId: Long = -1
    @Volatile private var receivedCount = 0
    @Volatile private var totalCount = 0

    private var pulseAnim: ValueAnimator? = null
    private var state: UiState = UiState.SEARCHING

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> handleReceivedBytes(payload)
                Payload.Type.STREAM -> handleReceivedStream(payload)
            }
        }
        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            handleTransferUpdate(update)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_transfer)

        bindViews()
        nearby = NearbyManager(this)
        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_RECEIVE

        if (mode == MODE_SEND) {
            files = decodeFiles()
            findViewById<TextView>(R.id.txtHeaderTitle).text = getString(R.string.send)
            if (files.isEmpty()) { finish(); return }
        } else {
            findViewById<TextView>(R.id.txtHeaderTitle).text = getString(R.string.receive)
        }

        progressAdapter = ProgressAdapter()
        recyclerProgress.layoutManager = LinearLayoutManager(this)
        recyclerProgress.adapter = progressAdapter

        deviceAdapter = DeviceAdapter()
        recyclerDevices.layoutManager = LinearLayoutManager(this)
        recyclerDevices.adapter = deviceAdapter

        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }
        btnDone.setOnClickListener { finish() }

        startPulse()
        startSearching()
    }

    private fun bindViews() {
        txtStatus = findViewById(R.id.txtStatus)
        txtStatusHint = findViewById(R.id.txtStatusHint)
        frameRadar = findViewById(R.id.frameRadar)
        txtDevicesTitle = findViewById(R.id.txtDevicesTitle)
        recyclerDevices = findViewById(R.id.recyclerDevices)
        sectionProgress = findViewById(R.id.sectionProgress)
        progressTotal = findViewById(R.id.progressTotal)
        txtSpeed = findViewById(R.id.txtSpeed)
        recyclerProgress = findViewById(R.id.recyclerProgress)
        sectionDone = findViewById(R.id.sectionDone)
        txtDoneSummary = findViewById(R.id.txtDoneSummary)
        txtSaveHint = findViewById(R.id.txtSaveHint)
        btnDone = findViewById(R.id.btnDone)
        imgPulse = findViewById(R.id.imgPulse)
    }

    private fun decodeFiles(): List<SendFile> {
        val json = intent.getStringExtra(EXTRA_FILES_JSON) ?: return emptyList()
        return try {
            val arr = JSONArray(json)
            val list = mutableListOf<SendFile>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    SendFile(
                        name = o.getString("name"),
                        size = o.getLong("size"),
                        mime = o.getString("mime"),
                        kind = o.getString("kind"),
                        path = o.getString("path")
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    // ---------- search / connect ----------

    private fun startSearching() {
        setState(UiState.SEARCHING)
        try {
            if (mode == MODE_SEND) {
                nearby.startAdvertising(
                    Build.MODEL ?: "QuickSend",
                    ::onConnectionInitiated, ::onConnectionResult, ::onDisconnected
                )
            } else {
                nearby.startDiscovery(
                    { id, name -> runOnUiThread {
                        if (!devices.containsKey(id)) {
                            devices[id] = name
                            deviceAdapter.notifyDataSetChanged()
                        }
                    } },
                    { id -> runOnUiThread {
                        devices.remove(id)
                        deviceAdapter.notifyDataSetChanged()
                    } }
                )
            }
        } catch (e: SecurityException) {
            Toast.makeText(this, R.string.nearby_required, Toast.LENGTH_LONG).show()
            finish()
        } catch (e: Exception) {
            Toast.makeText(this, R.string.connection_failed, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun onConnectionInitiated(id: String, info: ConnectionInfo) {
        runOnUiThread {
            connectedName = info.endpointName
            if (mode == MODE_SEND) {
                MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.incoming_from, info.endpointName))
                    .setMessage(getString(R.string.connection_request, info.endpointName))
                    .setPositiveButton(R.string.ask_yes) { _, _ ->
                        nearby.accept(id, payloadCallback)
                    }
                    .setNegativeButton(R.string.ask_no) { _, _ ->
                        nearby.reject(id)
                    }
                    .setCancelable(false)
                    .show()
            } else {
                nearby.accept(id, payloadCallback)
            }
        }
    }

    private fun onConnectionResult(id: String, resolution: ConnectionResolution) {
        runOnUiThread {
            if (resolution.status.isSuccess) {
                endpointId = id
                connectedName = connectedName.ifBlank { devices[id] ?: "" }
                setState(UiState.CONNECTED)
                if (mode == MODE_SEND) {
                    lifecycleScope.launch { sendAll() }
                }
            } else {
                Toast.makeText(this, R.string.connection_failed, Toast.LENGTH_SHORT).show()
                startSearching()
            }
        }
    }

    private fun onDisconnected(id: String) {
        runOnUiThread {
            if (id == endpointId) {
                endpointId = null
                failAllWaiters()
                Toast.makeText(this, R.string.disconnected, Toast.LENGTH_SHORT).show()
                if (state != UiState.DONE) startSearching()
            }
        }
    }

    // ---------- sending ----------

    private suspend fun sendAll() {
        withContext(Dispatchers.Main) {
            progressRows.clear()
            for (i in files.indices) {
                val len = safeFile(files[i].path)?.length() ?: files[i].size
                progressRows.add(
                    ProgressRow(
                        name = files[i].name, kind = files[i].kind, size = len,
                        statusText = getString(R.string.sending_file_of, i + 1, files.size)
                    )
                )
            }
            progressAdapter.notifyDataSetChanged()
            setState(UiState.TRANSFERRING)
        }
        var failures = 0
        for (i in files.indices) {
            val ok = try {
                sendFile(files[i], i)
            } catch (_: Exception) { false }
            if (ok) sentCount++ else failures++
        }
        withContext(Dispatchers.Main) { finishTransfer(failures == 0) }
    }

    private suspend fun sendFile(f: SendFile, index: Int): Boolean = withContext(Dispatchers.IO) {
        val endpoint = endpointId ?: return@withContext false
        val file = safeFile(f.path) ?: return@withContext false
        val sha = try { sha256(file) } catch (_: Exception) { "" }

        val header = JSONObject()
            .put("name", f.name)
            .put("size", file.length())
            .put("mime", f.mime)
            .put("kind", f.kind)
            .put("sha", sha)
            .put("version", PROTOCOL_VERSION)

        val headerPayload = Payload.fromBytes(header.toString().toByteArray(Charsets.UTF_8))
        val headerOk = sendAndAwait(endpoint, headerPayload)
        if (!headerOk) return@withContext false

        val payload = Payload.fromStream(file.inputStream().buffered(1 shl 16))
        val payloadId = payload.id
        sendWatchers[payloadId] = { b, t -> runOnUiThread { updateRow(index, b, t) } }
        val ok = sendAndAwait(endpoint, payload)
        sendWatchers.remove(payloadId)
        ok
    }

    private suspend fun sendAndAwait(endpoint: String, payload: Payload): Boolean =
        withTimeoutOrNull(SEND_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                sendWaiters[payload.id] = cont
                cont.invokeOnCancellation { sendWaiters.remove(payload.id) }
                try {
                    nearby.send(endpoint, payload)
                } catch (e: Exception) {
                    sendWaiters.remove(payload.id)
                    cont.resumeWith(Result.success(false))
                }
            }
        } ?: false

    private fun failAllWaiters() {
        for (id in sendWaiters.keys.toList()) {
            val c = sendWaiters.remove(id)
            c?.resumeWith(Result.success(false))
        }
    }

    // ---------- receiving ----------

    private fun handleReceivedBytes(payload: Payload) {
        try {
            val bytes = payload.asBytes() ?: return
            if (expectingHeader) {
                val json = JSONObject(String(bytes, Charsets.UTF_8))
                runOnUiThread { onHeaderReceived(json) }
            }
        } catch (_: Exception) { }
    }

    @SuppressLint("SetTextI18n")
    private fun onHeaderReceived(json: JSONObject) {
        try {
            val name = json.getString("name")
            val size = json.optLong("size", 0L)
            val mime = json.optString("mime", "application/octet-stream")
            val kind = json.optString("kind", "file")
            val sha = json.optString("sha", "")

            val dest = FileSaver.prepare(this, name, mime, kind)
            currentDest = dest
            currentOut = FileSaver.openOutput(this, dest)
            currentDigest = MessageDigest.getInstance("SHA-256")
            currentSha = sha
            expectingHeader = false
            totalCount++

            progressRows.add(
                ProgressRow(name = name, kind = kind, size = size, statusText = getString(R.string.receiving_files))
            )
            progressAdapter.notifyItemInserted(progressRows.size - 1)
            setState(UiState.TRANSFERRING)
        } catch (e: Exception) {
            expectingHeader = true
        }
    }

    private fun handleReceivedStream(payload: Payload) {
        currentStreamPayloadId = payload.id
        Thread {
            val out = currentOut ?: return@Thread
            val digest = currentDigest ?: return@Thread
            val stream = try { payload.asStream()?.asInputStream() } catch (_: Exception) { null } ?: return@Thread
            try {
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val r = stream.read(buf)
                    if (r <= 0) break
                    out.write(buf, 0, r)
                    digest.update(buf, 0, r)
                }
            } catch (_: Exception) { }
        }.start()
    }

    // ---------- transfer updates (both directions) ----------

    private fun handleTransferUpdate(update: PayloadTransferUpdate) {
        val waiter = sendWaiters.remove(update.payloadId)
        if (waiter != null) {
            when (update.status) {
                PayloadTransferUpdate.Status.SUCCESS -> waiter.resumeWith(Result.success(true))
                PayloadTransferUpdate.Status.FAILURE -> waiter.resumeWith(Result.success(false))
                PayloadTransferUpdate.Status.CANCELED -> waiter.resumeWith(Result.success(false))
            }
            val watcher = sendWatchers[update.payloadId]
            watcher?.invoke(update.bytesTransferred, update.totalBytes)
            return
        }
        val watcher = sendWatchers[update.payloadId]
        if (watcher != null) {
            watcher.invoke(update.bytesTransferred, update.totalBytes)
        }
        if (mode == MODE_RECEIVE && update.payloadId == currentStreamPayloadId) {
            runOnUiThread {
                when (update.status) {
                    PayloadTransferUpdate.Status.SUCCESS -> finalizeCurrentFile(true)
                    PayloadTransferUpdate.Status.FAILURE -> finalizeCurrentFile(false)
                    PayloadTransferUpdate.Status.CANCELED -> finalizeCurrentFile(false)
                    PayloadTransferUpdate.Status.IN_PROGRESS ->
                        updateRow(progressRows.size - 1, update.bytesTransferred, update.totalBytes)
                }
            }
        }
    }

    private fun updateRow(index: Int, b: Long, t: Long) {
        if (index < 0 || index >= progressRows.size) return
        val row = progressRows[index]
        val pct = if (t > 0) ((b * 100) / t).toInt().coerceIn(0, 100) else 0
        val now = System.currentTimeMillis()
        if (row.lastTime > 0) {
            val dt = now - row.lastTime
            if (dt >= 400 && b > row.lastBytes) {
                val sp = (b - row.lastBytes) * 1000 / dt
                row.speedText = humanSize(sp)
                row.lastTime = now
                row.lastBytes = b
                txtSpeed.text = getString(R.string.speed_format, row.speedText)
            }
        } else {
            row.lastTime = now
            row.lastBytes = b
        }
        if (pct != row.progress) {
            row.progress = pct
            progressAdapter.notifyItemChanged(index)
            updateTotal()
        }
    }

    private fun updateTotal() {
        if (progressRows.isEmpty()) return
        var sum = 0
        for (r in progressRows) sum += r.progress
        progressTotal.setProgressCompat(sum / progressRows.size, true)
    }

    private fun finalizeCurrentFile(ok: Boolean) {
        val out = currentOut
        val dest = currentDest
        val digest = currentDigest
        val sha = currentSha
        currentOut = null
        currentDest = null
        currentDigest = null
        currentSha = ""
        currentStreamPayloadId = -1
        expectingHeader = true
        try { out?.close() } catch (_: Exception) { }

        if (dest == null) return
        if (!ok) {
            val row = progressRows.lastOrNull() ?: return
            row.failed = true
            row.statusText = getString(R.string.transfer_failed)
            progressAdapter.notifyItemChanged(progressRows.size - 1)
            return
        }
        try { FileSaver.finalize(this, dest) } catch (_: Exception) { }
        receivedCount++
        val row = progressRows.lastOrNull() ?: return
        row.done = true
        row.progress = 100

        val shaOk: Boolean? = if (digest != null && sha.isNotBlank()) {
            toHex(digest.digest()).equals(sha, ignoreCase = true)
        } else null
        row.integrityOk = shaOk

        val uri = FileSaver.contentUriFor(this, dest)
        row.uri = uri.toString()
        if (dest.kind == "app") row.action = "install" else row.action = "open"

        row.statusText = buildString {
            append(humanSize(row.size))
            if (shaOk != null) {
                append(" • ")
                append(getString(if (shaOk) R.string.integrity_ok else R.string.integrity_bad))
            }
        }

        progressAdapter.notifyItemChanged(progressRows.size - 1)
        updateTotal()
        if (receivedCount >= totalCount) finishTransfer(true)
    }

    private fun finishTransfer(allOk: Boolean) {
        setState(UiState.DONE)
        txtDoneSummary.text =
            if (mode == MODE_SEND) getString(R.string.files_sent, sentCount)
            else getString(R.string.files_received, receivedCount)
        if (mode == MODE_RECEIVE) txtSaveHint.visibility = View.VISIBLE
        if (!allOk) Toast.makeText(this, R.string.transfer_failed, Toast.LENGTH_SHORT).show()
    }

    private fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    // ---------- UI state / actions ----------

    private fun setState(s: UiState) {
        state = s
        when (s) {
            UiState.SEARCHING -> {
                txtStatus.text = getString(R.string.waiting_connection)
                txtStatusHint.text =
                    if (mode == MODE_SEND) getString(R.string.visible_hint)
                    else getString(R.string.tap_to_connect)
                frameRadar.visibility = View.VISIBLE
                txtDevicesTitle.visibility = if (devices.isEmpty()) View.GONE else View.VISIBLE
                recyclerDevices.visibility = if (devices.isEmpty()) View.GONE else View.VISIBLE
                sectionProgress.visibility = View.GONE
                sectionDone.visibility = View.GONE
                txtSaveHint.visibility = View.GONE
                btnDone.text = getString(R.string.cancel)
            }
            UiState.CONNECTED -> {
                txtStatus.text = getString(R.string.connected_to, connectedName)
                txtStatusHint.text = getString(R.string.waiting_files)
                frameRadar.visibility = View.GONE
                txtDevicesTitle.visibility = View.GONE
                recyclerDevices.visibility = View.GONE
                sectionProgress.visibility = View.VISIBLE
                sectionDone.visibility = View.GONE
                btnDone.text = getString(R.string.cancel)
            }
            UiState.TRANSFERRING -> {
                txtStatus.text =
                    if (mode == MODE_SEND) getString(R.string.sending_files)
                    else getString(R.string.receiving_files)
                txtStatusHint.text = getString(R.string.connected_to, connectedName)
                frameRadar.visibility = View.GONE
                txtDevicesTitle.visibility = View.GONE
                recyclerDevices.visibility = View.GONE
                sectionProgress.visibility = View.VISIBLE
                sectionDone.visibility = View.GONE
                btnDone.text = getString(R.string.cancel)
            }
            UiState.DONE -> {
                txtStatus.text = getString(R.string.transfer_complete)
                txtStatusHint.text = getString(R.string.connected_to, connectedName)
                frameRadar.visibility = View.GONE
                txtDevicesTitle.visibility = View.GONE
                recyclerDevices.visibility = View.GONE
                sectionProgress.visibility = View.VISIBLE
                sectionDone.visibility = View.VISIBLE
                btnDone.text = getString(R.string.done)
            }
        }
    }

    private fun startPulse() {
        pulseAnim = ValueAnimator.ofFloat(1f, 1.3f).apply {
            duration = 800
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                imgPulse.scaleX = v
                imgPulse.scaleY = v
            }
            start()
        }
    }

    private fun onRowAction(row: ProgressRow) {
        if (row.action == "install") {
            if (!PermissionFlow.canInstall(this)) {
                PermissionFlow.askInstallPermission(this)
                return
            }
            ApkInstaller.install(this, Uri.parse(row.uri))
        } else {
            try {
                val i = Intent(Intent.ACTION_VIEW)
                i.setDataAndType(Uri.parse(row.uri), mimeForKind(row.kind))
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
            } catch (_: Exception) {
                Toast.makeText(this, R.string.transfer_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun mimeForKind(kind: String): String = when (kind) {
        "image" -> "image/*"
        "video" -> "video/*"
        "audio" -> "audio/*"
        "app" -> "application/vnd.android.package-archive"
        else -> "*/*"
    }

    override fun onDestroy() {
        super.onDestroy()
        pulseAnim?.cancel()
        nearby.stopAll()
    }

    // ---------- adapters ----------

    inner class DeviceAdapter : RecyclerView.Adapter<DeviceAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val txtName: TextView = v.findViewById(R.id.txtDeviceName)
        }
        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): VH =
            VH(layoutInflater.inflate(R.layout.item_device, parent, false))
        override fun getItemCount(): Int = devices.size
        override fun onBindViewHolder(holder: VH, position: Int) {
            val entry = devices.entries.elementAt(position)
            holder.txtName.text = entry.value
            holder.itemView.setOnClickListener {
                if (endpointId != null) return@setOnClickListener
                nearby.stopDiscovery()
                nearby.requestConnection(
                    entry.value, entry.key,
                    ::onConnectionInitiated, ::onConnectionResult, ::onDisconnected
                )
            }
        }
    }

    inner class ProgressAdapter : RecyclerView.Adapter<ProgressAdapter.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val imgKind: ImageView = v.findViewById(R.id.imgKind)
            val txtName: TextView = v.findViewById(R.id.txtFileName)
            val bar: LinearProgressIndicator = v.findViewById(R.id.progressFile)
            val status: TextView = v.findViewById(R.id.txtFileStatus)
            val btnAction: MaterialButton = v.findViewById(R.id.btnAction)
        }
        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): VH =
            VH(layoutInflater.inflate(R.layout.item_progress, parent, false))
        override fun getItemCount(): Int = progressRows.size
        override fun onBindViewHolder(holder: VH, position: Int) {
            val row = progressRows[position]
            holder.txtName.text = row.name
            holder.imgKind.setImageResource(
                when (row.kind) {
                    "video" -> R.drawable.ic_video
                    "audio" -> R.drawable.ic_music
                    "app" -> R.drawable.ic_app
                    else -> R.drawable.ic_image
                }
            )
            holder.bar.progress = row.progress
            holder.status.text = row.statusText
            holder.status.setTextColor(
                ContextCompat.getColor(
                    this@TransferActivity,
                    when {
                        row.failed -> R.color.danger
                        row.integrityOk == false -> R.color.danger
                        row.done -> R.color.success
                        else -> R.color.text_secondary
                    }
                )
            )
            if (row.done && row.action != null) {
                holder.btnAction.visibility = View.VISIBLE
                holder.btnAction.text =
                    getString(if (row.action == "install") R.string.install_btn else R.string.open_btn)
                holder.btnAction.setOnClickListener { onRowAction(row) }
            } else {
                holder.btnAction.visibility = View.GONE
            }
        }
    }
}
