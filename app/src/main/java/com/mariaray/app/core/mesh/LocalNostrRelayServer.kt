package com.mariaray.app.core.mesh

import com.mariaray.app.core.diagnostics.CrashAndLogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin RFC 6455 WebSocket + HTTP NIP-11 Embedded Nostr Relay Server.
 * Zero central server required — runs right inside MariaRay on local Wi-Fi / Hotspot / Iran Intranet.
 */
class LocalNostrRelayServer(
    private val onIncomingEvent: suspend (DecodedMeshEvent) -> Boolean,
    private val onQueryEventsSince: suspend (sinceSec: Long) -> List<String>,
    private val onQueryKnownPeers: suspend () -> List<String>,
    private val onIncomingPeers: suspend (List<String>) -> Unit,
    private val stealthModeProvider: () -> Boolean = { true }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val clients = ConcurrentHashMap.newKeySet<ClientConn>()

    @Volatile var boundPort: Int = 0
        private set

    val isRunning: Boolean
        get() = serverSocket?.isClosed == false && boundPort > 0

    fun start(preferredPort: Int = 4848): Int {
        if (isRunning) return boundPort
        val ss = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", preferredPort))
            }
        }.getOrElse {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", 0))
            }
        }
        serverSocket = ss
        boundPort = ss.localPort
        CrashAndLogStore.recordEvent("MESH_RELAY", "Embedded Nostr relay listening on 0.0.0.0:$boundPort")

        acceptJob = scope.launch {
            while (isActive && !ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                launch { handleConnection(sock) }
            }
        }
        return boundPort
    }

    fun stop() {
        runCatching { acceptJob?.cancel() }
        clients.toList().forEach { runCatching { it.close() } }
        clients.clear()
        runCatching { serverSocket?.close() }
        serverSocket = null
        boundPort = 0
    }

    fun shutdown() {
        stop()
        scope.cancel()
    }

    fun broadcastEventJson(rawEventJson: String) {
        val frame = """["EVENT","live",$rawEventJson]"""
        clients.toList().forEach { c ->
            scope.launch {
                if (!c.sendText(frame)) {
                    clients.remove(c)
                    runCatching { c.close() }
                }
            }
        }
    }

    private suspend fun handleConnection(sock: Socket) {
        try {
            sock.soTimeout = 60_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val headers = readHttpHeaders(input) ?: run {
                sock.close()
                return
            }

            val wsKey = headers["sec-websocket-key"]
            if (wsKey.isNullOrBlank()) {
                if (stealthModeProvider()) {
                    val bodyBytes = "<html><body>404 Not Found</body></html>".toByteArray(Charsets.UTF_8)
                    val resp = buildString {
                        append("HTTP/1.1 404 Not Found\r\n")
                        append("Content-Type: text/html; charset=utf-8\r\n")
                        append("Content-Length: ${bodyBytes.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    output.write(resp.toByteArray(Charsets.UTF_8))
                    output.write(bodyBytes)
                    output.flush()
                    sock.close()
                    return
                }
                // HTTP NIP-11 relay info document for browser/diagnostic inspection
                val nip11 = JSONObject().apply {
                    put("name", "MariaRay P2P Intranet Nostr Relay")
                    put("description", "Serverless peer-to-peer Nostr relay for intranet & offline mesh survival")
                    put("supported_nips", JSONArray().put(1).put(11).put(28))
                    put("software", "MariaRay")
                    put("version", "2.1")
                }.toString()
                val bodyBytes = nip11.toByteArray(Charsets.UTF_8)
                val resp = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: application/nostr+json; charset=utf-8\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Content-Length: ${bodyBytes.size}\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(resp.toByteArray(Charsets.UTF_8))
                output.write(bodyBytes)
                output.flush()
                sock.close()
                return
            }

            val acceptVal = computeWebSocketAccept(wsKey)
            val handshake = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: $acceptVal\r\n\r\n")
            }
            output.write(handshake.toByteArray(Charsets.UTF_8))
            output.flush()

            val conn = ClientConn(sock, output)
            clients.add(conn)
            try {
                while (!sock.isClosed) {
                    val frame = readWebSocketFrame(input) ?: break
                    when (frame.opcode) {
                        0x1 -> handleNostrMessage(conn, frame.payload.toString(Charsets.UTF_8))
                        0x8 -> {
                            conn.sendControl(0x8, ByteArray(0))
                            break
                        }
                        0x9 -> conn.sendControl(0xA, frame.payload) // Pong
                    }
                }
            } finally {
                clients.remove(conn)
                conn.close()
            }
        } catch (_: Exception) {
            runCatching { sock.close() }
        }
    }

    private suspend fun handleNostrMessage(conn: ClientConn, msg: String) {
        val arr = runCatching { JSONArray(msg) }.getOrNull() ?: return
        val cmd = arr.optString(0)
        when (cmd) {
            "EVENT" -> {
                val evObj = arr.optJSONObject(1) ?: return
                val decoded = MeshCrypto.verifyAndDecodeEvent(evObj)
                if (decoded == null) {
                    val badId = evObj.optString("id")
                    conn.sendText(JSONArray().put("OK").put(badId).put(false).put("invalid signature").toString())
                    return
                }
                if (decoded.channelId == "mariaray-selftest" || evObj.optString("tags").contains("mariaray-selftest")) {
                    conn.sendText(JSONArray().put("OK").put(decoded.eventId).put(true).put("selftest").toString())
                    return
                }
                val isNew = onIncomingEvent(decoded)
                conn.sendText(JSONArray().put("OK").put(decoded.eventId).put(true).put("").toString())
                if (isNew) {
                    broadcastEventJson(decoded.rawJson)
                }
            }
            "REQ" -> {
                val subId = arr.optString(1).ifBlank { "sub" }
                val filter = arr.optJSONObject(2)
                val since = filter?.optLong("since", 0L) ?: 0L
                val events = onQueryEventsSince(since)
                for (raw in events) {
                    conn.sendText("""["EVENT",${JSONObject.quote(subId)},$raw]""")
                }
                conn.sendText(JSONArray().put("EOSE").put(subId).toString())
                val peers = onQueryKnownPeers()
                if (peers.isNotEmpty()) {
                    conn.sendText(JSONArray().put("PEERS").put(JSONArray(peers)).toString())
                }
            }
            "PEERS" -> {
                val peerArr = arr.optJSONArray(1) ?: return
                val list = (0 until peerArr.length()).mapNotNull { peerArr.optString(it).takeIf { s -> s.isNotBlank() } }
                if (list.isNotEmpty()) onIncomingPeers(list)
            }
        }
    }

    private fun readHttpHeaders(input: BufferedInputStream): Map<String, String>? {
        val lines = mutableListOf<String>()
        val lineBuf = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) return null
            if (b == '\n'.code) {
                val line = lineBuf.toString("UTF-8").trimEnd('\r')
                lineBuf.reset()
                if (line.isEmpty()) break
                lines.add(line)
                if (lines.size > 64) break
            } else {
                lineBuf.write(b)
                if (lineBuf.size() > 8192) return null
            }
            prev = b
        }
        if (lines.isEmpty()) return null
        val map = mutableMapOf<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) {
                val k = lines[i].substring(0, idx).trim().lowercase()
                val v = lines[i].substring(idx + 1).trim()
                map[k] = v
            }
        }
        return map
    }

    private data class WsFrame(val opcode: Int, val payload: ByteArray)

    private fun readWebSocketFrame(input: InputStream): WsFrame? {
        val b0 = input.read()
        if (b0 == -1) return null
        val b1 = input.read()
        if (b1 == -1) return null

        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
            val hi = input.read()
            val lo = input.read()
            if (hi == -1 || lo == -1) return null
            len = ((hi shl 8) or lo).toLong()
        } else if (len == 127L) {
            var v = 0L
            for (i in 0 until 8) {
                val nb = input.read()
                if (nb == -1) return null
                v = (v shl 8) or (nb.toLong() and 0xFF)
            }
            len = v
        }
        if (len < 0 || len > 2 * 1024 * 1024) return null

        val maskKey = if (masked) readFully(input, 4) else null
        val payload = readFully(input, len.toInt())
        if (maskKey != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
            }
        }
        return WsFrame(opcode, payload)
    }

    private fun readFully(input: InputStream, size: Int): ByteArray {
        val buf = ByteArray(size)
        var off = 0
        while (off < size) {
            val r = input.read(buf, off, size - off)
            if (r == -1) throw EOFException("Unexpected EOF")
            off += r
        }
        return buf
    }

    private fun computeWebSocketAccept(key: String): String {
        val magic = key.trim() + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        val hash = MessageDigest.getInstance("SHA-1").digest(magic.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(hash)
    }

    private class ClientConn(
        private val sock: Socket,
        private val out: OutputStream
    ) {
        private val writeLock = Any()

        fun sendText(text: String): Boolean = sendFrame(0x1, text.toByteArray(Charsets.UTF_8))

        fun sendControl(opcode: Int, payload: ByteArray): Boolean = sendFrame(opcode, payload)

        private fun sendFrame(opcode: Int, payload: ByteArray): Boolean {
            return synchronized(writeLock) {
                runCatching {
                    val header = ByteArrayOutputStream()
                    header.write(0x80 or (opcode and 0x0F))
                    val len = payload.size
                    when {
                        len <= 125 -> header.write(len)
                        len <= 65535 -> {
                            header.write(126)
                            header.write((len shr 8) and 0xFF)
                            header.write(len and 0xFF)
                        }
                        else -> {
                            header.write(127)
                            val l = len.toLong()
                            for (shift in 56 downTo 0 step 8) {
                                header.write(((l ushr shift) and 0xFF).toInt())
                            }
                        }
                    }
                    out.write(header.toByteArray())
                    out.write(payload)
                    out.flush()
                    true
                }.getOrDefault(false)
            }
        }

        fun close() {
            runCatching { sock.close() }
        }
    }
}
