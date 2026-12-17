package com.mariaray.shared.stealth

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LAN Freedom Bridge TCP relay server: exposes a local SOCKS5/Mixed tunnel endpoint on 0.0.0.0:<listenPort>
 * so nearby phones or laptops on Wi-Fi/Hotspot can route through this desktop's verified tunnel.
 */
class JvmFreedomBridgeServer(
    private val listenPort: Int = 5858,
    private val upstreamPortProvider: () -> Int
) : Closeable {
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile var boundPort: Int = listenPort
        private set

    fun isRunning(): Boolean = running.get()

    fun start(): Int {
        if (running.getAndSet(true)) return boundPort
        val ss = runCatching { ServerSocket(listenPort, 64) }
            .getOrElse { ServerSocket(0, 64) }
        serverSocket = ss
        boundPort = ss.localPort
        executor.execute {
            while (running.get() && !ss.isClosed) {
                val client = runCatching { ss.accept() }.getOrNull() ?: break
                executor.execute { handleClient(client) }
            }
        }
        return boundPort
    }

    fun getShareEndpoints(): List<String> {
        val port = boundPort
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress }
                .distinct()
                .map { "$it:$port" }
        }.getOrDefault(emptyList())
    }

    private fun handleClient(client: Socket) {
        var upstream: Socket? = null
        try {
            client.soTimeout = 90_000
            val targetPort = upstreamPortProvider()
            upstream = Socket().apply {
                connect(InetSocketAddress("127.0.0.1", targetPort), 3500)
                soTimeout = 90_000
            }
            val t1 = executor.submit { pipe(client.getInputStream(), upstream.getOutputStream()) }
            pipe(upstream.getInputStream(), client.getOutputStream())
            runCatching { t1.get() }
        } catch (_: Exception) {
        } finally {
            runCatching { client.close() }
            runCatching { upstream?.close() }
        }
    }

    private fun pipe(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
            output.flush()
        }
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { executor.shutdownNow() }
    }
}
