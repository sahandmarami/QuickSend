package ir.payashare.app

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

interface EngineListener {
    fun onDeviceFound(id: String, name: String) {}
    fun onDeviceLost(id: String) {}
    fun onIncoming(id: String, name: String) {}
    fun onConnected(id: String, name: String) {}
    fun onDisconnected() {}
    fun onManifest(m: Manifest) {}
    fun onHeader(index: Int, item: ManifestItem) {}
    fun onFileBegin(index: Int, file: File, isFinal: Boolean) {}
    fun onProgress(index: Int, bytes: Long, total: Long) {}
    fun onFileDone(index: Int, ok: Boolean) {}
    fun onAllDone(ok: Boolean) {}
}

interface Engine {
    var listener: EngineListener?
    var targetResolver: ((index: Int, item: ManifestItem) -> File?)?
    var cancelled: Boolean
    fun startListen(name: String)
    fun stopListen()
    fun startDiscover(name: String)
    fun stopDiscover()
    fun connect(id: String)
    fun accept(id: String)
    fun reject(id: String)
    fun stopAll()
    suspend fun sendManifest(m: Manifest): Boolean
    suspend fun sendFile(index: Int, file: File, onChunk: (Long, Long) -> Unit): Boolean
}

class Wait(val onChunk: ((Long, Long) -> Unit)?) {
    val done = AtomicBoolean(false)
    @Volatile var result: Boolean = false
    var cont: kotlinx.coroutines.CancellableContinuation<Boolean>? = null
    fun resume(ok: Boolean) {
        result = ok
        if (done.compareAndSet(false, true)) {
            val c = cont
            if (c != null) {
                try { c.resume(ok) } catch (e: Exception) { }
            }
        }
    }
}

object TransferManager {
    suspend fun sendPlan(
        engine: Engine,
        manifest: Manifest,
        files: List<File>,
        onProgress: (Int, Long, Long) -> Unit,
        onIndexChanged: (Int) -> Unit
    ): Boolean {
        engine.cancelled = false
        if (!engine.sendManifest(manifest)) return false
        for (i in files.indices) {
            if (engine.cancelled) return false
            onIndexChanged(i)
            val ok = engine.sendFile(i, files[i]) { b, t -> onProgress(i, b, t) }
            if (!ok || engine.cancelled) return false
        }
        return true
    }
}

class NearbyEngine(private val ctx: Context) : Engine {

    override var listener: EngineListener? = null
    override var targetResolver: ((index: Int, item: ManifestItem) -> File?)? = null
    @Volatile override var cancelled: Boolean = false

    private val client get() = Nearby.getConnectionsClient(ctx)

    companion object { const val SERVICE_ID = "ir.payashare.app" }

    @Volatile private var myName = "PayaShare"
    @Volatile private var connectedEndpoint: String? = null
    private val peerNames = ConcurrentHashMap<String, String>()

    private val keyByPayload = ConcurrentHashMap<Long, String>()
    private val awaits = ConcurrentHashMap<String, Wait>()
    private val recvIdxByPayload = ConcurrentHashMap<Long, Int>()

    @Volatile private var expectIndex = -1
    @Volatile private var lastManifest: Manifest? = null

    private fun prepare(key: String, payloadId: Long): Wait {
        val w = Wait(null)
        awaits[key] = w
        keyByPayload[payloadId] = key
        return w
    }

    private suspend fun awaitW(key: String, payloadId: Long, timeoutMs: Long?): Boolean {
        val w = awaits[key] ?: return false
        return try {
            val r = if (timeoutMs != null) {
                withTimeoutOrNull(timeoutMs) {
                    suspendCancellableCoroutine<Boolean> { c ->
                        if (w.done.get()) c.resume(w.result) else w.cont = c
                    }
                }
            } else {
                suspendCancellableCoroutine<Boolean> { c ->
                    if (w.done.get()) c.resume(w.result) else w.cont = c
                }
            }
            awaits.remove(key); keyByPayload.remove(payloadId)
            r ?: false
        } catch (e: Exception) { false }
    }

    private fun failAll() {
        for (w in awaits.values) w.resume(false)
        awaits.clear()
        keyByPayload.clear()
        recvIdxByPayload.clear()
    }

    private val lifeCb = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            peerNames[endpointId] = info.endpointName
            listener?.onIncoming(endpointId, info.endpointName)
        }
        override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
            if (resolution.status.isSuccess) {
                connectedEndpoint = endpointId
                try { client.stopAdvertising(); client.stopDiscovery() } catch (e: Exception) { }
                listener?.onConnected(endpointId, peerNames[endpointId] ?: myName)
            } else {
                listener?.onDisconnected()
            }
        }
        override fun onDisconnected(endpointId: String) {
            if (endpointId == connectedEndpoint) {
                connectedEndpoint = null
                failAll()
                listener?.onDisconnected()
            }
        }
    }

    private val payloadCb = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (payload.type == Payload.Type.BYTES) {
                val bytes = payload.asBytes() ?: return
                val s = String(bytes, Charsets.UTF_8)
                try {
                    val o = JSONObject(s)
                    when (o.optString("t")) {
                        "manifest" -> {
                            val m = Manifest.parse(s)
                            if (m != null) {
                                lastManifest = m
                                listener?.onManifest(m)
                                sendAck("ackm", 0)
                            }
                        }
                        "hdr" -> {
                            val idx = o.optInt("i", -1)
                            if (idx >= 0) {
                                expectIndex = idx
                                val item = ManifestItem(o.optString("n"), o.optLong("s"), o.optString("k"))
                                listener?.onHeader(idx, item)
                                sendAck("ackh", idx)
                            }
                        }
                        "ackm" -> awaits["m"]?.resume(true)
                        "ackh" -> awaits["h" + o.optInt("i")]?.resume(true)
                        "ackf" -> awaits["f" + o.optInt("i")]?.resume(true)
                    }
                } catch (e: Exception) { }
            } else if (payload.type == Payload.Type.FILE) {
                val f = payload.asFile()?.asJavaFile()
                if (f != null && expectIndex >= 0) {
                    val idx = expectIndex
                    recvIdxByPayload[payload.id] = idx
                    expectIndex = -1
                    listener?.onFileBegin(idx, f, false)
                }
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            val idx = recvIdxByPayload[update.payloadId]
            if (idx != null) {
                listener?.onProgress(idx, update.bytesTransferred, update.totalBytes)
                if (update.status == PayloadTransferUpdate.Status.SUCCESS) {
                    recvIdxByPayload.remove(update.payloadId)
                    sendAck("ackf", idx)
                    listener?.onFileDone(idx, true)
                } else if (update.status == PayloadTransferUpdate.Status.FAILURE ||
                    update.status == PayloadTransferUpdate.Status.CANCELED) {
                    recvIdxByPayload.remove(update.payloadId)
                    listener?.onFileDone(idx, false)
                }
                return
            }
            val key = keyByPayload[update.payloadId]
            if (key != null) {
                val w = awaits[key]
                if (update.status == PayloadTransferUpdate.Status.IN_PROGRESS) {
                    w?.onChunk?.invoke(update.bytesTransferred, update.totalBytes)
                } else if (update.status == PayloadTransferUpdate.Status.SUCCESS) {
                    keyByPayload.remove(update.payloadId)
                    w?.resume(true)
                } else if (update.status == PayloadTransferUpdate.Status.FAILURE ||
                    update.status == PayloadTransferUpdate.Status.CANCELED) {
                    keyByPayload.remove(update.payloadId)
                    w?.resume(false)
                }
            }
        }
    }

    private fun sendAck(key: String, idx: Int) {
        val ep = connectedEndpoint ?: return
        try {
            client.sendPayload(ep, Payload.fromBytes("""{"t":"$key","i":$idx}""".toByteArray(Charsets.UTF_8)))
        } catch (e: Exception) { }
    }

    @SuppressLint("MissingPermission")
    override fun startListen(name: String) {
        myName = name
        try {
            client.startAdvertising(
                name, SERVICE_ID, lifeCb,
                AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
            )
        } catch (e: Exception) { }
    }

    override fun stopListen() {
        try { client.stopAdvertising() } catch (e: Exception) { }
    }

    @SuppressLint("MissingPermission")
    override fun startDiscover(name: String) {
        myName = name
        try {
            client.startDiscovery(
                SERVICE_ID, discCb,
                DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
            )
        } catch (e: Exception) { }
    }

    private val discCb = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            peerNames[endpointId] = info.endpointName
            listener?.onDeviceFound(endpointId, info.endpointName)
        }
        override fun onEndpointLost(endpointId: String) {
            listener?.onDeviceLost(endpointId)
        }
    }

    override fun stopDiscover() {
        try { client.stopDiscovery() } catch (e: Exception) { }
    }

    @SuppressLint("MissingPermission")
    override fun connect(id: String) {
        try { client.requestConnection(myName, id, lifeCb) } catch (e: Exception) { listener?.onDisconnected() }
    }

    override fun accept(id: String) {
        try { client.acceptConnection(id, payloadCb) } catch (e: Exception) { }
    }

    override fun reject(id: String) {
        try { client.rejectConnection(id) } catch (e: Exception) { }
    }

    override fun stopAll() {
        cancelled = true
        failAll()
        try { client.stopAllEndpoints() } catch (e: Exception) { }
        try { client.stopAdvertising() } catch (e: Exception) { }
        try { client.stopDiscovery() } catch (e: Exception) { }
        connectedEndpoint = null
    }

    override suspend fun sendManifest(m: Manifest): Boolean = withContext(Dispatchers.IO) {
        try {
            lastManifest = m
            val ep = connectedEndpoint ?: return@withContext false
            val p = Payload.fromBytes(m.toJson().toByteArray(Charsets.UTF_8))
            val w = prepare("m", p.id)
            client.sendPayload(ep, p)
            awaitW("m", p.id, 20000L)
        } catch (e: Exception) { false }
    }

    override suspend fun sendFile(index: Int, file: File, onChunk: (Long, Long) -> Unit): Boolean = withContext(Dispatchers.IO) {
        try {
            val ep = connectedEndpoint ?: return@withContext false
            val item = lastManifest?.items?.getOrNull(index) ?: return@withContext false
            val hdr = JSONObject()
                .put("t", "hdr").put("i", index)
                .put("n", item.name).put("s", item.size).put("k", item.kind)
            val hp = Payload.fromBytes(hdr.toString().toByteArray(Charsets.UTF_8))
            prepare("h$index", hp.id)
            client.sendPayload(ep, hp)
            val hok = awaitW("h$index", hp.id, 12000L)
            if (!hok || cancelled) return@withContext false
            val p = Payload.fromFile(file)
            val w = Wait(onChunk)
            awaits["f$index"] = w
            keyByPayload[p.id] = "f$index"
            client.sendPayload(ep, p)
            val ok = suspendCancellableCoroutine<Boolean> { c ->
                if (w.done.get()) c.resume(w.result) else w.cont = c
            }
            awaits.remove("f$index"); keyByPayload.remove(p.id)
            ok
        } catch (e: Exception) { false }
    }
}

class TcpEngine(private val ctx: Context) : Engine {

    override var listener: EngineListener? = null
    override var targetResolver: ((index: Int, item: ManifestItem) -> File?)? = null
    @Volatile override var cancelled: Boolean = false

    @Volatile private var myName = "PayaShare"
    @Volatile private var listening = false
    @Volatile private var discovering = false
    @Volatile private var connected = false
    @Volatile private var server: ServerSocket? = null
    @Volatile private var udpListen: DatagramSocket? = null
    @Volatile private var udpDisc: DatagramSocket? = null
    @Volatile private var sock: Socket? = null
    @Volatile private var din: DataInputStream? = null
    @Volatile private var dout: DataOutputStream? = null
    @Volatile private var pendingDecision: SynchronousQueue<Boolean>? = null
    @Volatile private var lastManifest: Manifest? = null
    private val peerNames = ConcurrentHashMap<String, String>()
    private val sendLock = Any()

    override fun startListen(name: String) {
        if (listening) return
        myName = name
        listening = true
        Thread {
            try {
                val ss = ServerSocket(4788)
                server = ss
                while (listening) {
                    val s = try { ss.accept() } catch (e: Exception) { break }
                    if (connected) { try { s.close() } catch (e: Exception) { }; continue }
                    handleConn(s)
                }
            } catch (e: Exception) { }
        }.start()
        Thread {
            try {
                val ds = DatagramSocket(4789)
                udpListen = ds
                try {
                    val wm = ctx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    val lock = wm?.createMulticastLock("paya")
                    lock?.setReferenceCounted(false)
                    lock?.acquire()
                } catch (e: Exception) { }
                val buf = ByteArray(2048)
                while (listening) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try { ds.receive(pkt) } catch (e: Exception) { break }
                    val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    if (msg.startsWith("PYPS|")) {
                        val reply = "PYPR|$myName".toByteArray(Charsets.UTF_8)
                        try { ds.send(DatagramPacket(reply, reply.size, pkt.address, pkt.port)) } catch (e: Exception) { }
                    }
                }
            } catch (e: Exception) { }
        }.start()
    }

    override fun stopListen() {
        listening = false
        try { udpListen?.close() } catch (e: Exception) { }
        try { server?.close() } catch (e: Exception) { }
        udpListen = null; server = null
    }

    override fun startDiscover(name: String) {
        if (discovering) return
        myName = name
        discovering = true
        Thread {
            try {
                val ds = DatagramSocket()
                udpDisc = ds
                ds.broadcast = true
                val payload = "PYPS|$name".toByteArray(Charsets.UTF_8)
                val addr = InetAddress.getByName("255.255.255.255")
                val buf = ByteArray(2048)
                ds.soTimeout = 1000
                while (discovering) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        ds.send(DatagramPacket(payload, payload.size, addr, 4789))
                        try { ds.receive(pkt) } catch (e: SocketTimeoutException) { }
                        val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        if (msg.startsWith("PYPR|")) {
                            val ip = pkt.address.hostAddress
                            if (ip != null) {
                                val nm = msg.split("|").getOrNull(1) ?: ""
                                peerNames[ip] = nm
                                listener?.onDeviceFound(ip, nm)
                            }
                        }
                    } catch (e: SocketTimeoutException) { }
                }
            } catch (e: Exception) { } finally { discovering = false }
        }.start()
    }

    override fun stopDiscover() {
        discovering = false
        try { udpDisc?.close() } catch (e: Exception) { }
        udpDisc = null
    }

    override fun connect(id: String) {
        if (!id.startsWith("t:")) return
        val ip = id.substring(2)
        Thread {
            try {
                val s = Socket()
                s.connect(InetSocketAddress(ip, 4788), 8000)
                s.soTimeout = 65000
                val dOut = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
                val dIn = DataInputStream(BufferedInputStream(s.getInputStream()))
                val nameBytes = myName.toByteArray(Charsets.UTF_8)
                dOut.write("PYP1".toByteArray(Charsets.US_ASCII), 0, 4)
                dOut.writeByte(nameBytes.size)
                dOut.write(nameBytes)
                dOut.flush()
                val tag = dIn.readByte()
                if (tag == 'K'.code.toByte()) {
                    s.soTimeout = 0
                    sock = s; din = dIn; dout = dOut
                    connected = true
                    listener?.onConnected(ip, peerNames[ip] ?: ip)
                } else {
                    try { s.close() } catch (e: Exception) { }
                    listener?.onDisconnected()
                }
            } catch (e: Exception) { listener?.onDisconnected() }
        }.start()
    }

    private fun handleConn(s: Socket) {
        Thread {
            var accepted = false
            try {
                s.soTimeout = 65000
                val dIn = DataInputStream(BufferedInputStream(s.getInputStream()))
                val dOut = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
                val magic = ByteArray(4)
                dIn.readFully(magic)
                if (!String(magic, Charsets.US_ASCII).startsWith("PYP1")) {
                    try { s.close() } catch (e: Exception) { }
                    return@Thread
                }
                val nl = dIn.readByte().toInt()
                val nb = ByteArray(nl); dIn.readFully(nb)
                val peerName = String(nb, Charsets.UTF_8)
                val ip = s.inetAddress.hostAddress ?: "peer"
                val q = SynchronousQueue<Boolean>()
                pendingDecision = q
                listener?.onIncoming(ip, peerName)
                accepted = q.poll(65, TimeUnit.SECONDS) == true
                pendingDecision = null
                if (!accepted) {
                    dOut.writeByte('R'.code); dOut.flush()
                    try { s.close() } catch (e: Exception) { }
                    return@Thread
                }
                dOut.writeByte('K'.code); dOut.flush()
                s.soTimeout = 0
                sock = s; din = dIn; dout = dOut
                connected = true
                listener?.onConnected(ip, peerName)
                receiveLoop(dIn, dOut)
            } catch (e: Exception) {
                if (accepted) listener?.onAllDone(false)
            }
        }.start()
    }

    private fun receiveLoop(dIn: DataInputStream, dOut: DataOutputStream) {
        try {
            val magic = ByteArray(4)
            dIn.readFully(magic)
            val len = dIn.readInt()
            val buf = ByteArray(len)
            dIn.readFully(buf)
            val m = Manifest.parse(String(buf, Charsets.UTF_8)) ?: throw IOException("bad manifest")
            lastManifest = m
            listener?.onManifest(m)
            dOut.writeByte('M'.code); dOut.flush()
            for (i in m.items.indices) {
                if (cancelled) return
                val tag = dIn.readByte()
                if (tag != 'H'.code.toByte()) throw IOException("bad tag")
                val idx = dIn.readInt()
                val nl = dIn.readInt(); val nb = ByteArray(nl); dIn.readFully(nb)
                val name = String(nb, Charsets.UTF_8)
                val kl = dIn.readInt(); val kb = ByteArray(kl); dIn.readFully(kb)
                val kind = String(kb, Charsets.UTF_8)
                val size = dIn.readLong()
                val item = ManifestItem(name, size, kind)
                listener?.onHeader(idx, item)
                val f = targetResolver?.invoke(idx, item) ?: throw IOException("no target file")
                listener?.onFileBegin(idx, f, true)
                var written = 0L
                FileOutputStream(f).use { fos ->
                    val cbuf = ByteArray(256 * 1024)
                    var left = size
                    while (left > 0) {
                        if (cancelled) throw IOException("cancelled")
                        val r = dIn.read(cbuf, 0, minOf(cbuf.size.toLong(), left).toInt())
                        if (r < 0) throw EOFException()
                        fos.write(cbuf, 0, r)
                        written += r; left -= r
                        listener?.onProgress(idx, written, size)
                    }
                    fos.flush()
                    try { fos.fd.sync() } catch (e: Exception) { }
                }
                dOut.writeByte('A'.code); dOut.writeInt(idx); dOut.flush()
                listener?.onFileDone(idx, true)
            }
            listener?.onAllDone(true)
        } catch (e: Exception) {
            listener?.onAllDone(false)
        }
    }

    override fun accept(id: String) {
        try { pendingDecision?.put(true) } catch (e: Exception) { }
    }

    override fun reject(id: String) {
        try { pendingDecision?.put(false) } catch (e: Exception) { }
    }

    override fun stopAll() {
        cancelled = true
        stopListen()
        stopDiscover()
        try { sock?.close() } catch (e: Exception) { }
        sock = null; din = null; dout = null
        connected = false
    }

    override suspend fun sendManifest(m: Manifest): Boolean = withContext(Dispatchers.IO) {
        try {
            lastManifest = m
            val d = dout ?: return@withContext false
            val s = sock ?: return@withContext false
            synchronized(sendLock) {
                val bytes = m.toJson().toByteArray(Charsets.UTF_8)
                d.write("PYPM".toByteArray(Charsets.US_ASCII), 0, 4)
                d.writeInt(bytes.size)
                d.write(bytes)
                d.flush()
                s.soTimeout = 20000
                val tag = din?.readByte()
                s.soTimeout = 0
                tag == 'M'.code.toByte()
            }
        } catch (e: Exception) { false }
    }

    override suspend fun sendFile(index: Int, file: File, onChunk: (Long, Long) -> Unit): Boolean = withContext(Dispatchers.IO) {
        try {
            val d = dout ?: return@withContext false
            val s = sock ?: return@withContext false
            val item = lastManifest?.items?.getOrNull(index) ?: return@withContext false
            synchronized(sendLock) {
                d.writeByte('H'.code)
                d.writeInt(index)
                val nameB = item.name.toByteArray(Charsets.UTF_8)
                d.writeInt(nameB.size); d.write(nameB)
                val kindB = item.kind.toByteArray(Charsets.UTF_8)
                d.writeInt(kindB.size); d.write(kindB)
                d.writeLong(item.size)
                d.flush()
                FileInputStream(file).use { ins ->
                    val buf = ByteArray(256 * 1024)
                    var sent = 0L
                    while (true) {
                        if (cancelled) return@withContext false
                        val r = ins.read(buf)
                        if (r < 0) break
                        d.write(buf, 0, r)
                        sent += r
                        onChunk(sent, item.size)
                    }
                    d.flush()
                }
                s.soTimeout = 30000
                val tag = din?.readByte()
                val idxAck = din?.readInt()
                s.soTimeout = 0
                tag == 'A'.code.toByte() && idxAck == index
            }
        } catch (e: Exception) { false }
    }
}
