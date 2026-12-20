package com.mariaray.shared.stealth

import com.mariaray.shared.model.DesyncMode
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
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cross-platform JVM TCP/TLS Packet-Level Anti-DPI Desync Shield.
 * Sits on 127.0.0.1:<ephemeralPort> and fragments TLS ClientHello SNI and first-flight packets
 * according to the selected [DesyncMode].
 */
class JvmAntiDpiDesyncRelay(
    private val remoteHost: String,
    private val remotePort: Int,
    private val mode: DesyncMode,
    private val splitOffsetBytes: Int = 3,
    private val jitterMs: Int = 4
) : Closeable {
    private val running = AtomicBoolean(false)
    private val rng = SecureRandom()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "mr-desync").apply { isDaemon = true }
    }
    private var serverSocket: ServerSocket? = null

    var localPort: Int = 0
        private set

    fun start(): Int {
        if (running.getAndSet(true)) return localPort
        val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        localPort = ss.localPort
        safeExecute {
            while (running.get() && !ss.isClosed) {
                val client = runCatching { ss.accept() }.getOrNull() ?: break
                activeSockets.add(client)
                safeExecute { handlePair(client) }
            }
        }
        return localPort
    }

    private fun handlePair(client: Socket) {
        var upstream: Socket? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = 30_000
            val remote = Socket().apply {
                tcpNoDelay = true
                connect(InetSocketAddress(remoteHost, remotePort), 6_000)
                soTimeout = 45_000
            }
            upstream = remote
            activeSockets.add(remote)

            val downFuture = runCatching {
                executor.submit { pump(remote.getInputStream(), client.getOutputStream()) }
            }.getOrNull() ?: return

            pumpFirstFlightWithDesync(client.getInputStream(), remote.getOutputStream())
            runCatching { downFuture.get() }
        } catch (_: Exception) {
        } finally {
            activeSockets.remove(client)
            runCatching { client.close() }
            upstream?.let {
                activeSockets.remove(it)
                runCatching { it.close() }
            }
        }
    }

    private fun pumpFirstFlightWithDesync(inStream: InputStream, outStream: OutputStream) {
        val buf = ByteArray(16 * 1024)
        val firstRead = inStream.read(buf)
        if (firstRead <= 0) return

        val isTlsHandshake = firstRead > 5 && buf[0] == 0x16.toByte()
        when {
            mode == DesyncMode.OFF || firstRead <= 8 -> {
                outStream.write(buf, 0, firstRead)
                outStream.flush()
            }
            mode == DesyncMode.TLS_SNI_SPLIT -> {
                val splitIdx = if (isTlsHandshake && firstRead > 24) {
                    findSniSplitOffset(buf, firstRead) ?: (firstRead / 3).coerceIn(5, minOf(48, firstRead - 1))
                } else {
                    splitOffsetBytes.coerceIn(1, firstRead - 1)
                }
                sendChunks(outStream, buf, firstRead, listOf(0, splitIdx, firstRead), maxJitterMs = jitterMs)
            }
            mode == DesyncMode.MULTI_FRAGMENT -> {
                val cuts = mutableListOf(0)
                var pos = 0
                val chunkCount = if (isTlsHandshake) 4 else 3
                val approxStep = (firstRead / chunkCount).coerceAtLeast(3)
                repeat(chunkCount - 1) {
                    val jitter = rng.nextInt(maxOf(2, approxStep / 2))
                    pos = (pos + (approxStep / 2) + jitter).coerceIn(pos + 1, firstRead - 1)
                    if (pos < firstRead && cuts.last() != pos) cuts.add(pos)
                }
                if (cuts.last() != firstRead) cuts.add(firstRead)
                sendChunks(outStream, buf, firstRead, cuts, maxJitterMs = maxOf(jitterMs, 6))
            }
            mode == DesyncMode.AGGRESSIVE_JITTER -> {
                val cuts = mutableListOf(0)
                var pos = 0
                // Micro-fragment the initial TLS header + SNI area, then send remainder
                val headLimit = minOf(firstRead, if (isTlsHandshake) 140 else 48)
                while (pos < headLimit) {
                    val step = (2 + rng.nextInt(7)).coerceAtLeast(1)
                    pos = (pos + step).coerceAtMost(headLimit)
                    if (cuts.last() != pos) cuts.add(pos)
                }
                if (cuts.last() != firstRead) cuts.add(firstRead)
                sendChunks(outStream, buf, firstRead, cuts, maxJitterMs = maxOf(jitterMs + 4, 9))
            }
        }
        pump(inStream, outStream)
    }

    private fun sendChunks(
        outStream: OutputStream,
        buf: ByteArray,
        length: Int,
        boundaries: List<Int>,
        maxJitterMs: Int
    ) {
        for (i in 0 until boundaries.size - 1) {
            val start = boundaries[i].coerceIn(0, length)
            val end = boundaries[i + 1].coerceIn(start, length)
            if (end <= start) continue
            outStream.write(buf, start, end - start)
            outStream.flush()
            if (i < boundaries.size - 2 && maxJitterMs > 0) {
                val sleepMs = (1 + rng.nextInt(maxJitterMs)).toLong()
                runCatching { Thread.sleep(sleepMs) }
            }
        }
    }

    /**
     * Scans a TLS ClientHello for the SNI extension (type 0x0000) so the split lands right inside
     * the server hostname rather than blindly guessing an offset.
     */
    private fun findSniSplitOffset(buf: ByteArray, len: Int): Int? = runCatching {
        if (len < 44 || buf[0] != 0x16.toByte() || buf[5] != 0x01.toByte()) return null
        var idx = 43 // 5 record hdr + 4 handshake hdr + 2 version + 32 random
        if (idx >= len) return null
        val sidLen = buf[idx].toInt() and 0xFF
        idx += 1 + sidLen
        if (idx + 2 > len) return null
        val csLen = ((buf[idx].toInt() and 0xFF) shl 8) or (buf[idx + 1].toInt() and 0xFF)
        idx += 2 + csLen
        if (idx + 1 > len) return null
        val compLen = buf[idx].toInt() and 0xFF
        idx += 1 + compLen
        if (idx + 2 > len) return null
        val extTotalLen = ((buf[idx].toInt() and 0xFF) shl 8) or (buf[idx + 1].toInt() and 0xFF)
        idx += 2
        val extEnd = minOf(len, idx + extTotalLen)
        while (idx + 4 <= extEnd) {
            val extType = ((buf[idx].toInt() and 0xFF) shl 8) or (buf[idx + 1].toInt() and 0xFF)
            val extLen = ((buf[idx + 2].toInt() and 0xFF) shl 8) or (buf[idx + 3].toInt() and 0xFF)
            idx += 4
            if (extType == 0 && extLen > 7 && idx + extLen <= extEnd) {
                val hostStart = idx + 5 // listLen(2) + nameType(1) + nameLen(2)
                val hostLen = ((buf[idx + 3].toInt() and 0xFF) shl 8) or (buf[idx + 4].toInt() and 0xFF)
                val mid = hostStart + (hostLen / 2).coerceAtLeast(1)
                return mid.coerceIn(5, len - 1)
            }
            idx += extLen
        }
        null
    }.getOrNull()

    private fun pump(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        while (running.get()) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
            output.flush()
        }
    }

    private fun safeExecute(task: () -> Unit) {
        if (!running.get() || executor.isShutdown) return
        try {
            executor.execute(task)
        } catch (_: RejectedExecutionException) {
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
