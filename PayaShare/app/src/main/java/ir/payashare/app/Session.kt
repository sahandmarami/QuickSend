package ir.payashare.app

import android.content.Context
import android.os.Build
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

enum class ConnState { IDLE, CONNECTING, CONNECTED }

data class DeviceInfo(val id: String, val name: String)

enum class ItemKind { IMAGE, VIDEO, AUDIO, FILE, APP_APK, APP_DATA }

data class ManifestItem(val name: String, val size: Long, val kind: String)

data class Manifest(
    val type: String,
    val senderName: String,
    val appName: String?,
    val pkg: String?,
    val versionName: String?,
    val items: List<ManifestItem>
) {
    val totalBytes: Long get() = items.sumOf { it.size }
    val dataParts: List<ManifestItem> get() = items.filter { it.kind == ItemKind.APP_DATA.name }
    val apkItem: ManifestItem? get() = items.firstOrNull { it.kind == ItemKind.APP_APK.name }

    fun toJson(): String {
        val o = JSONObject()
        o.put("type", type)
        o.put("sender", senderName)
        o.put("appName", appName ?: "")
        o.put("pkg", pkg ?: "")
        o.put("ver", versionName ?: "")
        val arr = JSONArray()
        for (it in items) {
            arr.put(JSONObject().put("n", it.name).put("s", it.size).put("k", it.kind))
        }
        o.put("items", arr)
        return o.toString()
    }

    companion object {
        fun parse(s: String): Manifest? = try {
            val o = JSONObject(s)
            val arr = o.getJSONArray("items")
            val items = ArrayList<ManifestItem>()
            for (i in 0 until arr.length()) {
                val jo = arr.getJSONObject(i)
                items.add(ManifestItem(jo.getString("n"), jo.getLong("s"), jo.getString("k")))
            }
            Manifest(
                o.getString("type"),
                o.getString("sender"),
                o.optString("appName").ifEmpty { null },
                o.optString("pkg").ifEmpty { null },
                o.optString("ver").ifEmpty { null },
                items
            )
        } catch (e: Exception) { null }
    }
}

data class AppEntry(
    val label: String,
    val pkg: String,
    val versionName: String?,
    val apkPath: String,
    val apkSize: Long,
    val icon: android.graphics.drawable.Drawable,
    val isSystem: Boolean,
    @Volatile var dataSize: Long = -2
)

data class RecvRow(
    val index: Int,
    val name: String,
    val size: Long,
    val kind: String,
    @Volatile var received: Long = 0,
    @Volatile var done: Boolean = false,
    @Volatile var ok: Boolean = false,
    @Volatile var tempFile: File? = null,
    @Volatile var finalFile: File? = null
)

object Prefs {
    fun get(c: Context) = c.getSharedPreferences("paya", Context.MODE_PRIVATE)
}

data class SendProg(val index: Int, val bytes: Long, val total: Long)

object Session {
    lateinit var appContext: Context
        private set

    val scope = CoroutineScope(Dispatchers.IO)

    fun init(c: Context) { appContext = c.applicationContext }

    val nearby by lazy { NearbyEngine(appContext) }
    val tcp by lazy { TcpEngine(appContext) }

    val conn = MutableStateFlow(ConnState.IDLE)
    val devices = MutableStateFlow<List<DeviceInfo>>(emptyList())
    val connectedName = MutableStateFlow("")
    val engineLabel = MutableStateFlow("")

    val recvManifest = MutableStateFlow<Manifest?>(null)
    val recvRows = MutableStateFlow<List<RecvRow>>(emptyList())
    val recvTick = MutableStateFlow(0L)
    val recvAllDone = MutableStateFlow(false)
    val recvFailure = MutableStateFlow(false)

    val sendState = MutableStateFlow("")
    val sendLabel = MutableStateFlow("")
    val sendProg = MutableStateFlow<SendProg?>(null)

    var onIncomingRequest: ((Engine, String, String) -> Unit)? = null
    var connectedEngine: Engine? = null
    var connectedRawId: String? = null
    @Volatile var currentRecvManifest: Manifest? = null

    val bg = CoroutineScope(Dispatchers.IO)

    fun deviceName(): String {
        return try {
            android.provider.Settings.Global.getString(
                appContext.contentResolver, "device_name"
            ) ?: Build.MODEL
        } catch (e: Exception) { Build.MODEL } ?: "Android"
    }

    fun resetRecv() {
        currentRecvManifest = null
        recvManifest.value = null
        recvRows.value = emptyList()
        recvAllDone.value = false
        recvFailure.value = false
    }

    fun updateRow(index: Int, mut: (RecvRow) -> Unit) {
        val rows = recvRows.value
        if (index < 0 || index >= rows.size) return
        val r = rows[index]
        mut(r)
        recvTick.value = recvTick.value + 1
    }

    fun disconnect() {
        connectedEngine?.stopAll()
        connectedEngine = null
        connectedRawId = null
        conn.value = ConnState.IDLE
        devices.value = emptyList()
        connectedName.value = ""
        sendState.value = ""
        sendProg.value = null
    }

    fun connectDevice(fullId: String) {
        val eng: Engine = if (fullId.startsWith("n:")) nearby else tcp
        val raw = if (fullId.startsWith("n:")) fullId.substring(2) else fullId.substring(2)
        connectedEngine = eng
        connectedRawId = raw
        conn.value = ConnState.CONNECTING
        eng.connect(raw)
    }

    fun finalFileFor(m: Manifest, index: Int): File? {
        val item = m.items.getOrNull(index) ?: return null
        val dir: File = if (m.type == "app") {
            File(appContext.getExternalFilesDir("incoming") ?: appContext.filesDir, m.pkg ?: "app")
        } else {
            var d = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "PayaShare/" + m.senderName
            )
            if (!d.mkdirs() && !d.isDirectory) {
                d = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "PayaShare/" + m.senderName)
            }
            d
        }
        try { dir.mkdirs() } catch (e: Exception) { }
        return uniqueIn(dir, item.name)
    }

    fun uniqueIn(dir: File, name: String): File {
        val safe = name.replace("/", "_").replace("\\", "_")
        var f = File(dir, safe)
        if (!f.exists()) return f
        val dot = safe.lastIndexOf('.')
        val base = if (dot > 0) safe.substring(0, dot) else safe
        val ext = if (dot > 0) safe.substring(dot) else ""
        var i = 1
        while (f.exists()) {
            f = File(dir, "$base($i)$ext")
            i++
        }
        return f
    }

    fun wireEngines() {
        val pairs = listOf(nearby to "n:", tcp to "t:")
        for ((eng, prefix) in pairs) {
            eng.listener = object : EngineListener {
                override fun onDeviceFound(id: String, name: String) {
                    val full = prefix + id
                    val cur = devices.value.filter { it.id != full }
                    devices.value = cur + DeviceInfo(full, name)
                }
                override fun onDeviceLost(id: String) {
                    devices.value = devices.value.filter { it.id != prefix + id }
                }
                override fun onIncoming(id: String, name: String) {
                    val h = onIncomingRequest
                    if (h != null) h(eng, prefix + id, name) else eng.reject(id)
                }
                override fun onConnected(id: String, name: String) {
                    connectedEngine = eng
                    connectedRawId = id
                    connectedName.value = name
                    engineLabel.value = if (eng === nearby) nearbyLabel() else tcpLabel()
                    conn.value = ConnState.CONNECTED
                }
                override fun onDisconnected() {
                    connectedEngine = null
                    connectedRawId = null
                    conn.value = ConnState.IDLE
                    devices.value = emptyList()
                    connectedName.value = ""
                    val s = sendState.value
                    if (s == "preparing" || s == "zipping" || s == "sending") sendState.value = "failed"
                }
                override fun onManifest(m: Manifest) {
                    currentRecvManifest = m
                    recvManifest.value = m
                    recvRows.value = m.items.mapIndexed { i, it -> RecvRow(i, it.name, it.size, it.kind) }
                    recvAllDone.value = false
                    recvFailure.value = false
                    recvTick.value = recvTick.value + 1
                    (if (eng === nearby) nearby else tcp).targetResolver = { index, item ->
                        finalFileFor(m, index)
                    }
                }
                override fun onHeader(index: Int, item: ManifestItem) { }
                override fun onFileBegin(index: Int, file: File, isFinal: Boolean) {
                    updateRow(index) {
                        it.tempFile = file
                        if (isFinal) it.finalFile = file
                    }
                }
                override fun onProgress(index: Int, bytes: Long, total: Long) {
                    updateRow(index) { it.received = bytes }
                }
                override fun onFileDone(index: Int, ok: Boolean) {
                    val row = recvRows.value.getOrNull(index)
                    updateRow(index) { it.done = true; it.ok = ok }
                    if (ok && row != null && row.finalFile == null && row.tempFile != null) {
                        val tmp = row.tempFile
                        bg.launch {
                            val fin = finalFileFor(currentRecvManifest ?: return@launch, index) ?: return@launch
                            try {
                                if (tmp != null && tmp.absolutePath != fin.absolutePath) {
                                    FileInputStream(tmp).use { ins ->
                                        FileOutputStream(fin).use { fos -> ins.copyTo(fos, 256 * 1024) }
                                    }
                                    try { tmp.delete() } catch (e: Exception) { }
                                }
                                updateRow(index) { it.finalFile = fin }
                            } catch (e: Exception) {
                                updateRow(index) { it.ok = false }
                            }
                        }
                    }
                }
                override fun onAllDone(ok: Boolean) {
                    if (ok) recvAllDone.value = true else recvFailure.value = true
                    recvTick.value = recvTick.value + 1
                }
            }
        }
    }

    fun nearbyLabel(): String = appContext.getString(R.string.engine_nearby)
    fun tcpLabel(): String = appContext.getString(R.string.engine_tcp)
}
