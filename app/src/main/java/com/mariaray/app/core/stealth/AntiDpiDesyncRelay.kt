package com.mariaray.app.core.stealth

import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.data.model.DesyncMode
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * In-process TCP/TLS Packet-Level Anti-DPI Desync Shield.
 *
 * Sits between sing-box/Xray and the remote proxy server on 127.0.0.1:<ephemeralPort>,
 * fragmenting TLS ClientHello SNI extensions and first-flight TCP segments with randomized
 * micro-delays so stateful DPI middleboxes cannot match SNI/ALPN/HTTP host headers.
 */
class AntiDpiDesyncRelay(
    private val remoteHost: String,
    private val remotePort: Int,
    private val mode: DesyncMode,
    private val splitOffsetBytes: Int = 3,
    private val jitterMs: Int = 4,
    private val protectSocket: ((Socket) -> Boolean)? = null,
    private val onDpiResetDetected: (() -> Unit)? = null
) : Closeable {
    private val running = AtomicBoolean(false)
    private val rng = SecureRandom()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val executor = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null
    private val resetCount = AtomicInteger(0)

    var localPort: Int = 0
        private set

    private fun safeExecute(onReject: (() -> Unit)? = null, task: () -> Unit): Boolean {
        if (!running.get() || executor.isShutdown) {
            onReject?.invoke()
            return false
        }
        return try {
            executor.execute(task)
            true
        } catch (_: RejectedExecutionException) {
            onReject?.invoke()
            false
        }
    }

    private fun safeSubmit(task: () -> Unit): Future<*>? {
        if (!running.get() || executor.isShutdown) return null
        return try {
            executor.submit(task)
        } catch (_: RejectedExecutionException) {
            null
        }
    }

    fun start(): Int {
        if (running.getAndSet(true)) return localPort
        val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        localPort = ss.localPort
        val started = safeExecute {
            while (running.get() && !ss.isClosed) {
                val client = runCatching { ss.accept() }.getOrNull() ?: break
                if (!running.get() || executor.isShutdown) {
                    runCatching { client.close() }
                    break
                }
                activeSockets.add(client)
                safeExecute(onReject = {
                    activeSockets.remove(client)
                    runCatching { client.close() }
                }) {
                    handleRelayPair(client)
                }
            }
        }
        if (!started) {
            runCatching { ss.close() }
            running.set(false)
        }
        return localPort
    }

    private fun handleRelayPair(client: Socket) {
        var upstream: Socket? = null
        try {
            if (!running.get() || executor.isShutdown) return
            client.tcpNoDelay = true
            client.soTimeout = 30_000

            val remote = Socket()
            protectSocket?.invoke(remote)
            remote.tcpNoDelay = true
            remote.connect(InetSocketAddress(remoteHost, remotePort), 6_000)
            remote.soTimeout = 45_000
            upstream = remote
            activeSockets.add(remote)

            val clientIn = client.getInputStream()
            val clientOut = client.getOutputStream()
            val upIn = remote.getInputStream()
            val upOut = remote.getOutputStream()

            // Pump upstream -> client on worker thread
            val downFuture = safeSubmit {
                pumpStream(upIn, clientOut)
            } ?: return

            // First-flight client -> upstream with Anti-DPI Desync
            val firstBuf = ByteArray(16 * 1024)
            val firstRead = clientIn.read(firstBuf)
            if (firstRead > 0) {
                writeWithDesync(upOut, firstBuf, firstRead)
            }

            // Remaining bidirectional traffic at full wire speed
            if (firstRead >= 0) {
                pumpStream(clientIn, upOut)
            }
            runCatching { downFuture.get() }
        } catch (e: Exception) {
            val msg = e.message?.lowercase().orEmpty()
            if (msg.contains("reset") || msg.contains("broken pipe")) {
                if (resetCount.incrementAndGet() == 2) {
                    CrashAndLogStore.recordEvent("ANTI_DPI", "Upstream RST detected on $remoteHost:$remotePort ($mode)")
                    onDpiResetDetected?.invoke()
                }
            }
        } finally {
            activeSockets.remove(client)
            upstream?.let { activeSockets.remove(it) }
            runCatching { client.close() }
            runCatching { upstream?.close() }
        }
    }

    private fun writeWithDesync(out: OutputStream, buf: ByteArray, len: Int) {
        if (mode == DesyncMode.OFF || len < 8) {
            out.write(buf, 0, len)
            out.flush()
            return
        }

        val cutOffsets = computeCutPoints(buf, len)
        var cursor = 0
        for (cut in cutOffsets) {
            if (cut <= cursor || cut >= len) continue
            out.write(buf, cursor, cut - cursor)
            out.flush()
            cursor = cut
            val pause = if (jitterMs > 0) 1L + rng.nextInt(jitterMs.coerceIn(1, 20)) else 1L
            Thread.sleep(pause)
        }
        if (cursor < len) {
            out.write(buf, cursor, len - cursor)
            out.flush()
        }
    }

    private fun computeCutPoints(buf: ByteArray, len: Int): List<Int> {
        val cuts = mutableListOf<Int>()
        when (mode) {
            DesyncMode.OFF -> Unit
            DesyncMode.TLS_SNI_SPLIT -> {
                // Record header (0x16 0x03) -> try slicing directly inside the TLS SNI hostname!
                val sniSlice = if (buf[0] == 0x16.toByte() && buf[1] == 0x03.toByte()) {
                    findTlsSniOffset(buf, len)
                } else null

                if (sniSlice != null && sniSlice + 4 < len) {
                    val mid = sniSlice + splitOffsetBytes.coerceIn(1, 5)
                    cuts.add(5.coerceAtMost(mid - 1).coerceAtLeast(1))
                    cuts.add(mid)
                    if (mid + 6 < len) cuts.add(mid + 6)
                } else {
                    val c1 = splitOffsetBytes.coerceIn(1, 5).coerceAtMost(len - 1)
                    cuts.add(c1)
                    if (c1 + 8 < len) cuts.add(c1 + 8)
                }
            }
            DesyncMode.MULTI_FRAGMENT -> {
                val chunk = splitOffsetBytes.coerceIn(2, 6)
                var pos = chunk
                var parts = 0
                while (pos < len && parts < 6) {
                    cuts.add(pos)
                    pos += chunk + rng.nextInt(3)
                    parts++
                }
            }
            DesyncMode.AGGRESSIVE_JITTER -> {
                val step = splitOffsetBytes.coerceIn(1, 3)
                var pos = step
                val limit = minOf(len - 1, 72)
                while (pos < limit) {
                    cuts.add(pos)
                    pos += step + rng.nextInt(2)
                }
            }
        }
        return cuts.distinct().sorted()
    }

    /**
     * Scans a TLS ClientHello packet for extension type 0x0000 (server_name) and returns
     * the byte offset of the hostname string so DPI cannot match SNI in one segment.
     */
    private fun findTlsSniOffset(buf: ByteArray, len: Int): Int? {
        if (len < 44 || buf[5] != 0x01.toByte()) return null
        return runCatching {
            var pos = 43 // after record hdr(5) + handshake hdr(4) + ver(2) + random(32)
            if (pos >= len) return null
            val sessLen = buf[pos].toInt() and 0xFF
            pos += 1 + sessLen
            if (pos + 2 > len) return null
            val cipherLen = ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)
            pos += 2 + cipherLen
            if (pos >= len) return null
            val compLen = buf[pos].toInt() and 0xFF
            pos += 1 + compLen
            if (pos + 2 > len) return null
            val extTotalLen = ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)
            pos += 2
            val end = minOf(len, pos + extTotalLen)
            while (pos + 4 <= end) {
                val extType = ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)
                val extLen = ((buf[pos + 2].toInt() and 0xFF) shl 8) or (buf[pos + 3].toInt() and 0xFF)
                pos += 4
                if (extType == 0x0000 && pos + 5 < end) {
                    // listLen(2) + nameType(1) + nameLen(2) -> hostname starts at pos + 5
                    return pos + 5
                }
                pos += extLen
            }
            null
        }.getOrNull()
    }

    private fun pumpStream(src: InputStream, dst: OutputStream) {
        val buf = ByteArray(16 * 1024)
        while (running.get()) {
            val r = src.read(buf)
            if (r <= 0) break
            dst.write(buf, 0, r)
            dst.flush()
        }
    }

    override fun close() {
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        activeSockets.toList().forEach { runCatching { it.close() } }
        activeSockets.clear()
        runCatching { executor.shutdownNow() }
    }
}
