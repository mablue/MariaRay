package com.mariaray.shared.mesh

import com.mariaray.shared.model.MeshEventRecord
import com.mariaray.shared.model.MeshIdentityRecord
import com.mariaray.shared.util.MultiplatformUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class RelayStatusSnapshot(
    val url: String,
    val status: String,
    val detail: String,
    val isCustom: Boolean
)

data class MeshRuntimeSnapshot(
    val isRunning: Boolean = false,
    val port: Int = 4848,
    val localUrls: List<String> = emptyList(),
    val connectedRelays: Int = 0,
    val peerCount: Int = 0,
    val syncStatus: String = "Offline",
    val relayStatuses: List<RelayStatusSnapshot> = emptyList()
)

/**
 * Pure-JVM embedded Nostr (NIP-01) WebSocket Relay Server + Public/Custom Relay Sync +
 * Serverless UDP LAN Multicast/Broadcast Beacon (:4849).
 */
class JvmNostrMeshEngine(
    private val initialIdentity: () -> MeshIdentityRecord,
    private val onEventReceived: (MeshEventRecord) -> Unit,
    private val socksProxyProvider: () -> Proxy? = { null }
) : Closeable {
    companion object {
        val DEFAULT_PUBLIC_RELAYS = listOf(
            "wss://nos.lol",
            "wss://relay.damus.io",
            "wss://relay.primal.net",
            "wss://relay.snort.social",
            "wss://offchain.pub",
            "wss://nostr.mom"
        )
        const val BEACON_GROUP = "239.255.48.48"
        const val BEACON_PORT = 4849
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "mr-mesh").apply { isDaemon = true }
    }
    private val wsClients = CopyOnWriteArrayList<ClientSession>()
    private val storedEvents = ConcurrentHashMap<String, Pair<MeshEventRecord, String>>()
    private val activeSockets = ConcurrentHashMap<String, WebSocket>()
    private val relayStatusMap = ConcurrentHashMap<String, RelayStatusSnapshot>()
    private val discoveredPeers = ConcurrentHashMap<String, Long>()
    private val customRelays = ConcurrentHashMap.newKeySet<String>()
    private val subscribedChannels = ConcurrentHashMap.newKeySet<String>()

    // Shared OkHttp client prevents thread/connection pool leaks across reconnects
    private val baseHttpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private var serverSocket: ServerSocket? = null
    private var beaconSocket: DatagramSocket? = null
    private var boundPort: Int = 4848

    private val _state = MutableStateFlow(MeshRuntimeSnapshot())
    val state: StateFlow<MeshRuntimeSnapshot> = _state.asStateFlow()

    private class ClientSession(
        val socket: Socket,
        val output: OutputStream
    ) {
        val subscriptions = ConcurrentHashMap<String, String>()

        @Synchronized
        fun sendRawFrame(opcode: Int, payload: ByteArray): Boolean = runCatching {
            val finAndOpcode = (0x80 or (opcode and 0x0F)).toByte()
            val header = when {
                payload.size < 126 -> byteArrayOf(finAndOpcode, payload.size.toByte())
                payload.size < 65536 -> byteArrayOf(
                    finAndOpcode, 126.toByte(),
                    ((payload.size ushr 8) and 0xFF).toByte(),
                    (payload.size and 0xFF).toByte()
                )
                else -> byteArrayOf(
                    finAndOpcode, 127.toByte(),
                    0, 0, 0, 0,
                    ((payload.size ushr 24) and 0xFF).toByte(),
                    ((payload.size ushr 16) and 0xFF).toByte(),
                    ((payload.size ushr 8) and 0xFF).toByte(),
                    (payload.size and 0xFF).toByte()
                )
            }
            output.write(header)
            output.write(payload)
            output.flush()
            true
        }.getOrDefault(false)

        fun sendFrame(text: String): Boolean = sendRawFrame(0x01, text.toByteArray(Charsets.UTF_8))
    }

    fun setCustomRelays(relays: List<String>) {
        customRelays.clear()
        customRelays.addAll(relays.map { it.trim() }.filter { it.startsWith("ws://") || it.startsWith("wss://") })
    }

    fun setTrackedChannels(channelIds: List<String>) {
        subscribedChannels.clear()
        subscribedChannels.addAll(channelIds.map { it.trim() }.filter { it.isNotBlank() })
        // Refresh REQ filters on currently open sockets so newly created private rooms sync immediately
        val reqMsg = buildSubscriptionReqMessage()
        activeSockets.values.forEach { ws ->
            runCatching { ws.send(reqMsg) }
        }
    }

    fun startAndConnect(port: Int = 4848) {
        if (!running.getAndSet(true)) {
            startLocalRelayServer(port)
            startUdpBeacon()
        }
        connectAllRelays(forceRetryFailed = true)
    }

    fun publishSignedEvent(eventJson: String, record: MeshEventRecord) {
        storedEvents[record.eventId] = record to eventJson
        broadcastToLocalWs(eventJson)
        val msg = "[\"EVENT\",$eventJson]"
        activeSockets.values.forEach { ws -> runCatching { ws.send(msg) } }
    }

    private fun buildSubscriptionReqMessage(): String {
        val since = (System.currentTimeMillis() / 1000L) - 86400L * 3
        val tagsArray = buildJsonArray {
            add(JsonPrimitive("mariaray-mesh"))
            subscribedChannels.take(12).forEach { ch -> add(JsonPrimitive("mariaray-$ch")) }
        }
        val filter = "{\"kinds\":[1,42,43],\"#t\":$tagsArray,\"since\":$since,\"limit\":80}"
        return "[\"REQ\",\"mr-sub\",$filter]"
    }

    private fun startLocalRelayServer(preferredPort: Int) {
        val ss = runCatching { ServerSocket(preferredPort, 64) }
            .getOrElse { ServerSocket(0, 64) }
        serverSocket = ss
        boundPort = ss.localPort
        publishSnapshot("Relay listening on :$boundPort")
        executor.execute {
            while (running.get() && !ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                executor.execute { handleLocalClient(sock) }
            }
        }
    }

    private fun handleLocalClient(socket: Socket) {
        var session: ClientSession? = null
        try {
            socket.soTimeout = 60_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            val reqLines = mutableListOf<String>()
            val lineBuf = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1) return
                val ch = b.toChar()
                if (ch == '\n') {
                    val line = lineBuf.toString().trimEnd('\r')
                    lineBuf.clear()
                    if (line.isEmpty()) break
                    reqLines.add(line)
                } else {
                    lineBuf.append(ch)
                }
                if (reqLines.size > 64) return
            }

            val wsKey = reqLines.firstOrNull { it.startsWith("Sec-WebSocket-Key:", true) }
                ?.substringAfter(':')?.trim()
            if (wsKey.isNullOrBlank()) {
                val body = "MariaRay Cross-Platform Nostr Relay OK\n".toByteArray()
                output.write(("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray() + body)
                output.flush()
                return
            }

            val accept = MultiplatformUtils.encodeBase64(
                MessageDigest.getInstance("SHA-1").digest("${wsKey}258EAFA5-E914-47DA-95CA-C5AB0DC85B11".toByteArray())
            )
            output.write(
                ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n")
                    .toByteArray()
            )
            output.flush()

            session = ClientSession(socket, output)
            wsClients.add(session)
            socket.soTimeout = 0

            while (running.get() && !socket.isClosed) {
                val frame = readWsFrame(input) ?: break
                when (frame.first) {
                    0x09 -> session.sendRawFrame(0x0A, frame.second) // Reply Pong to Ping
                    0x01 -> handleNostrFrame(session, String(frame.second, Charsets.UTF_8))
                    0x08 -> break
                }
            }
        } catch (_: Exception) {
        } finally {
            session?.let { wsClients.remove(it) }
            runCatching { socket.close() }
        }
    }

    private fun handleNostrFrame(session: ClientSession, raw: String) {
        if (raw.isBlank()) return
        val arr = runCatching { jsonParser.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return
        if (arr.isEmpty()) return
        when (arr[0].jsonPrimitive.contentOrNull) {
            "EVENT" -> if (arr.size >= 2) {
                val evJson = arr[1].toString()
                val rec = JvmMeshCrypto.verifyAndDecodeEvent(evJson, initialIdentity().pubIdHex)
                if (rec != null) {
                    storedEvents[rec.eventId] = rec to evJson
                    onEventReceived(rec)
                    broadcastToLocalWs(evJson)
                    session.sendFrame("[\"OK\",\"${rec.eventId}\",true,\"\"]")
                }
            }
            "REQ" -> if (arr.size >= 2) {
                val subId = arr[1].jsonPrimitive.contentOrNull ?: return
                session.subscriptions[subId] = raw
                storedEvents.values.sortedBy { it.first.createdAt }.takeLast(80).forEach { (_, evJson) ->
                    session.sendFrame("[\"EVENT\",\"$subId\",$evJson]")
                }
                session.sendFrame("[\"EOSE\",\"$subId\"]")
            }
            "CLOSE" -> if (arr.size >= 2) {
                session.subscriptions.remove(arr[1].jsonPrimitive.contentOrNull.orEmpty())
            }
        }
    }

    private fun broadcastToLocalWs(evJson: String) {
        wsClients.forEach { sess ->
            sess.subscriptions.keys.forEach { subId ->
                sess.sendFrame("[\"EVENT\",\"$subId\",$evJson]")
            }
        }
    }

    private fun startUdpBeacon() {
        executor.execute {
            runCatching {
                val sock = MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(BEACON_PORT))
                    broadcast = true
                    runCatching {
                        joinGroup(InetAddress.getByName(BEACON_GROUP))
                    }
                }
                beaconSocket = sock
                val buf = ByteArray(1024)
                val pkt = DatagramPacket(buf, buf.size)
                while (running.get() && !sock.isClosed) {
                    sock.receive(pkt)
                    val msg = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8).trim()
                    if (msg.startsWith("MRBEACON|")) {
                        val parts = msg.split('|')
                        val peerPort = parts.getOrNull(2)?.toIntOrNull() ?: 4848
                        val senderIp = pkt.address?.hostAddress ?: continue
                        val localIps = listLocalIpv4Addresses()
                        if (senderIp !in localIps) {
                            val peerUrl = "ws://$senderIp:$peerPort"
                            if (discoveredPeers.putIfAbsent(peerUrl, System.currentTimeMillis()) == null) {
                                connectRelay(peerUrl, isCustom = true, proxy = null, forceRetry = false)
                            } else {
                                discoveredPeers[peerUrl] = System.currentTimeMillis()
                            }
                            publishSnapshot("Peer discovered: $peerUrl")
                        }
                    }
                }
            }
        }
        executor.execute {
            val multicastTarget = runCatching { InetAddress.getByName(BEACON_GROUP) }.getOrNull()
            val globalBroadcast = runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()
            while (running.get()) {
                runCatching {
                    val pubPrefix = initialIdentity().pubIdHex.take(12)
                    val payload = "MRBEACON|$pubPrefix|$boundPort".toByteArray(Charsets.UTF_8)
                    DatagramSocket().use { ds ->
                        ds.broadcast = true
                        if (multicastTarget != null) {
                            runCatching { ds.send(DatagramPacket(payload, payload.size, multicastTarget, BEACON_PORT)) }
                        }
                        if (globalBroadcast != null) {
                            runCatching { ds.send(DatagramPacket(payload, payload.size, globalBroadcast, BEACON_PORT)) }
                        }
                        listBroadcastAddresses().forEach { bcast ->
                            runCatching { ds.send(DatagramPacket(payload, payload.size, bcast, BEACON_PORT)) }
                        }
                    }
                }
                // Evict stale LAN peers older than 90s
                val cutoff = System.currentTimeMillis() - 90_000L
                val removed = discoveredPeers.entries.removeIf { it.value < cutoff }
                if (removed) publishSnapshot()
                runCatching { Thread.sleep(8_000L) }
            }
        }
    }

    fun connectAllRelays(forceRetryFailed: Boolean = false) {
        scope.launch {
            val proxy = socksProxyProvider()
            val allRelays = (customRelays + discoveredPeers.keys + DEFAULT_PUBLIC_RELAYS).distinct()
            allRelays.forEach { url ->
                connectRelay(
                    url = url,
                    isCustom = url in customRelays || url in discoveredPeers.keys,
                    proxy = proxy,
                    forceRetry = forceRetryFailed
                )
            }
        }
    }

    private fun isLocalOrLanUrl(url: String): Boolean {
        val host = url.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
        return host == "localhost" || host == "127.0.0.1" ||
            host.startsWith("192.168.") || host.startsWith("10.") ||
            Regex("""^172\.(1[6-9]|2\d|3[01])\.""").containsMatchIn(host) ||
            host.endsWith(".local")
    }

    private fun connectRelay(url: String, isCustom: Boolean, proxy: Proxy?, forceRetry: Boolean) {
        val existingStatus = relayStatusMap[url]?.status
        if (activeSockets.containsKey(url) && !(forceRetry && existingStatus != "CONNECTED")) return
        if (forceRetry) {
            activeSockets.remove(url)?.let { runCatching { it.cancel() } }
        }
        relayStatusMap[url] = RelayStatusSnapshot(url, "CONNECTING", "Handshaking...", isCustom)
        publishSnapshot()

        val client = if (proxy != null && !isLocalOrLanUrl(url)) {
            baseHttpClient.newBuilder().proxy(proxy).build()
        } else {
            baseHttpClient
        }

        val t0 = System.currentTimeMillis()
        val req = Request.Builder().url(url).build()
        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                activeSockets[url] = webSocket
                val ms = System.currentTimeMillis() - t0
                relayStatusMap[url] = RelayStatusSnapshot(url, "CONNECTED", "${ms}ms", isCustom)
                webSocket.send(buildSubscriptionReqMessage())
                publishSnapshot()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val arr = runCatching { jsonParser.parseToJsonElement(text).jsonArray }.getOrNull() ?: return
                if (arr.size >= 3 && arr[0].jsonPrimitive.contentOrNull == "EVENT") {
                    val evJson = arr[2].toString()
                    val rec = JvmMeshCrypto.verifyAndDecodeEvent(evJson, initialIdentity().pubIdHex) ?: return
                    if (storedEvents.putIfAbsent(rec.eventId, rec to evJson) == null) {
                        onEventReceived(rec)
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val removed = activeSockets.remove(url, webSocket)
                if (removed || !activeSockets.containsKey(url)) {
                    val codeInfo = response?.let { "HTTP ${it.code} " }.orEmpty()
                    relayStatusMap[url] = RelayStatusSnapshot(
                        url,
                        "ERROR",
                        (codeInfo + (t.message ?: "Failed")).take(54),
                        isCustom
                    )
                    publishSnapshot()
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                val removed = activeSockets.remove(url, webSocket)
                if (removed || !activeSockets.containsKey(url)) {
                    relayStatusMap[url] = RelayStatusSnapshot(url, "CLOSED", reason.take(36), isCustom)
                    publishSnapshot()
                }
            }
        })
        activeSockets.putIfAbsent(url, ws)
    }

    fun runSelfTestReport(): String = buildString {
        val id = initialIdentity()
        val sampleBytes = ByteArray(32).also { MessageDigest.getInstance("SHA-256").digest("selftest".toByteArray()).copyInto(it) }
        val priv = MultiplatformUtils.decodeBase64ToBytes(id.privateKeyB64)
        val pub = MultiplatformUtils.decodeBase64ToBytes(id.publicKeyB64)
        val sig = if (priv != null) JvmSecp256k1Schnorr.sign(sampleBytes, priv) else null
        val ok = if (pub != null && sig != null) JvmSecp256k1Schnorr.verify(pub, sampleBytes, sig) else false
        appendLine("════════ MariaRay Mesh & Nostr Self-Test ════════")
        appendLine("Identity: alias=${id.alias} | npub=${Bech32Codec.encodeNpub(id.pubIdHex).take(18)}... | BIP-340=${if (ok) "OK" else "FAIL"}")
        appendLine("Local Relay: ws://127.0.0.1:$boundPort | running=${running.get()} | clients=${wsClients.size}")
        appendLine("Local IPs: ${listLocalIpv4Addresses().joinToString(", ")}")
        appendLine("UDP LAN Peers: ${discoveredPeers.size} (group=$BEACON_GROUP:$BEACON_PORT)")
        appendLine("Relays (${relayStatusMap.values.count { it.status == "CONNECTED" }}/${relayStatusMap.size} connected):")
        relayStatusMap.values.sortedBy { it.url }.forEach { r ->
            appendLine(" - ${r.url} [${r.status}] ${r.detail}")
        }
    }

    private fun publishSnapshot(customMsg: String? = null) {
        val urls = listLocalIpv4Addresses().map { "ws://$it:$boundPort" } + "ws://127.0.0.1:$boundPort"
        val connected = relayStatusMap.values.count { it.status == "CONNECTED" }
        val connecting = relayStatusMap.values.count { it.status == "CONNECTING" }
        val statusText = customMsg ?: when {
            connected > 0 -> "Connected: $connected/${relayStatusMap.size} relay(s)"
            connecting > 0 -> "Connecting Mesh & Nostr ($connecting)..."
            running.get() -> "Local relay ready (:$boundPort)"
            else -> "Offline"
        }
        _state.value = MeshRuntimeSnapshot(
            isRunning = running.get(),
            port = boundPort,
            localUrls = urls.distinct(),
            connectedRelays = connected,
            peerCount = discoveredPeers.size,
            syncStatus = statusText,
            relayStatuses = relayStatusMap.values.sortedBy { it.url }
        )
    }

    private fun listLocalIpv4Addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .distinct()
    }.getOrDefault(emptyList())

    private fun listBroadcastAddresses(): List<InetAddress> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }
            .mapNotNull { it.broadcast }
            .distinct()
    }.getOrDefault(emptyList())

    private fun readWsFrame(input: InputStream): Pair<Int, ByteArray>? {
        val b1 = input.read()
        if (b1 < 0) return null
        val b2 = input.read()
        if (b2 < 0) return null
        val opcode = b1 and 0x0F
        if (opcode == 0x08) return 0x08 to ByteArray(0)
        val masked = (b2 and 0x80) != 0
        var len = (b2 and 0x7F).toLong()
        if (len == 126L) len = ((input.read() shl 8) or input.read()).toLong()
        else if (len == 127L) {
            len = 0L
            repeat(8) { len = (len shl 8) or (input.read().toLong() and 0xFFL) }
        }
        if (len < 0L || len > 512 * 1024L) throw EOFException("Invalid frame length")
        val mask = if (masked) ByteArray(4) { input.read().toByte() } else null
        val payload = ByteArray(len.toInt())
        var read = 0
        while (read < payload.size) {
            val n = input.read(payload, read, payload.size - read)
            if (n <= 0) return null
            read += n
        }
        if (mask != null) {
            for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        }
        return opcode to payload
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket?.close() }
        runCatching { beaconSocket?.close() }
        activeSockets.values.forEach { runCatching { it.close(1000, "Shutdown") } }
        activeSockets.clear()
        runCatching { executor.shutdownNow() }
        runCatching { scope.cancel() }
    }
}
