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
 * Sits on 127.0.0.1:<ephemeralPort> and fragments TLS ClientHello SNI and first-flight packets.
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
    private val executor = Executors.newCachedThreadPool()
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

        val splitIdx = when {
            firstRead > 24 && mode != DesyncMode.OFF && buf[0] == 0x16.toByte() ->
                (firstRead / 3).coerceIn(5, minOf(48, firstRead - 1))
            firstRead > 8 && mode != DesyncMode.OFF -> splitOffsetBytes.coerceIn(1, firstRead - 1)
            else -> firstRead
        }

        if (splitIdx < firstRead) {
            outStream.write(buf, 0, splitIdx)
            outStream.flush()
            if (jitterMs > 0) runCatching { Thread.sleep(rng.nextInt(jitterMs + 1).toLong().coerceAtLeast(1L)) }
            outStream.write(buf, splitIdx, firstRead - splitIdx)
            outStream.flush()
        } else {
            outStream.write(buf, 0, firstRead)
            outStream.flush()
        }
        pump(inStream, outStream)
    }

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
