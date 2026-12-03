package com.mariaray.app.core.stealth

import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.data.model.ChameleonSkin
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Phone-to-Phone "Freedom Bridge" over the on-the-fly PolyMorph Chameleon Protocol.
 *
 * Server side: Listens on local Wi-Fi/Hotspot/Intranet IP, authenticates peers via HKDF-SHA256
 * + any of the 5 Chameleon wire skins, and forwards TCP streams directly or through a local SOCKS5 upstream.
 */
class FreedomBridgeServer(
    private val secretB64: String,
    private val upstreamSocksPortProvider: () -> Int? = { null }
) : Closeable {
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private var serverSocket: ServerSocket? = null

    @Volatile var boundPort: Int = 0
        private set

    val isRunning: Boolean
        get() = running.get() && serverSocket?.isClosed == false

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

    fun start(preferredPort: Int = 5858): Int {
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
        running.set(true)
        CrashAndLogStore.recordEvent("BRIDGE_SRV", "Freedom Bridge active on 0.0.0.0:$boundPort")

        safeExecute {
            while (running.get() && !ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                if (!running.get() || executor.isShutdown) {
                    runCatching { sock.close() }
                    break
                }
                activeSockets.add(sock)
                safeExecute(onReject = {
                    activeSockets.remove(sock)
                    runCatching { sock.close() }
                }) { handleClient(sock) }
            }
        }
        return boundPort
    }

    private fun handleClient(clientSock: Socket) {
        var targetSock: Socket? = null
        try {
            clientSock.tcpNoDelay = true
            clientSock.soTimeout = 35_000
            val input = BufferedInputStream(clientSock.getInputStream())
            val output = clientSock.getOutputStream()

            val grammar = PolyMorphEngine.readServerPrologue(input, secretB64) ?: return
            PolyMorphEngine.writeServerPrologue(output, grammar)

            val firstFrame = PolyMorphEngine.readWireFrame(input, grammar, expectedSeq = 1) ?: return
            if (firstFrame.opcode != LogicalOpcode.OPEN_STREAM) return
            val targetStr = firstFrame.payload.toString(Charsets.UTF_8)
            val lastColon = targetStr.lastIndexOf(':')
            if (lastColon <= 0) return
            val dstHost = targetStr.substring(0, lastColon).removeSurrounding("[", "]")
            val dstPort = targetStr.substring(lastColon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return

            val socksPort = upstreamSocksPortProvider()
            val up = if (socksPort != null && socksPort > 0) {
                Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort))).apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress(dstHost, dstPort), 7000)
                }
            } else {
                Socket().apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress(dstHost, dstPort), 7000)
                }
            }
            up.soTimeout = 45_000
            targetSock = up
            activeSockets.add(up)

            val writeLock = Any()
            val outSeq = AtomicInteger(1)
            val upIn = up.getInputStream()
            val upOut = up.getOutputStream()

            // Upstream -> Peer (PolyMorph encoded)
            val downTask = safeSubmit {
                val buf = ByteArray(12 * 1024)
                while (running.get()) {
                    val r = runCatching { upIn.read(buf) }.getOrDefault(-1)
                    if (r <= 0) break
                    val seq = outSeq.getAndIncrement()
                    val frame = PolyMorphFrame(LogicalOpcode.DATA, firstFrame.streamId, seq, buf.copyOf(r))
                    synchronized(writeLock) {
                        runCatching { PolyMorphEngine.writeWireFrame(output, grammar, frame) }
                    }
                }
                val closeSeq = outSeq.getAndIncrement()
                synchronized(writeLock) {
                    runCatching {
                        PolyMorphEngine.writeWireFrame(
                            output,
                            grammar,
                            PolyMorphFrame(LogicalOpcode.CLOSE_STREAM, firstFrame.streamId, closeSeq, ByteArray(0))
                        )
                    }
                }
            }

            // Peer -> Upstream (PolyMorph decoded)
            var expectedInSeq = 2
            while (running.get()) {
                val frame = PolyMorphEngine.readWireFrame(input, grammar, expectedInSeq++) ?: break
                when (frame.opcode) {
                    LogicalOpcode.DATA -> {
                        upOut.write(frame.payload)
                        upOut.flush()
                    }
                    LogicalOpcode.CLOSE_STREAM -> break
                    LogicalOpcode.PADDING, LogicalOpcode.HEARTBEAT -> continue
                    else -> Unit
                }
            }
            runCatching { downTask?.get() }
        } catch (_: Exception) {
        } finally {
            activeSockets.remove(clientSock)
            targetSock?.let { activeSockets.remove(it) }
            runCatching { clientSock.close() }
            runCatching { targetSock?.close() }
        }
    }

    override fun close() {
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        activeSockets.toList().forEach { runCatching { it.close() } }
        activeSockets.clear()
        boundPort = 0
        runCatching { executor.shutdownNow() }
    }
}

/**
 * Local SOCKS5 listener on 127.0.0.1:<localPort> that tunnels every connection over
 * a PolyMorph Chameleon session to a remote MariaRay FreedomBridgeServer.
 */
class FreedomBridgeTunnelClient(
    private val remoteHost: String,
    private val remotePort: Int,
    private val secretB64: String,
    private val skinProvider: () -> ChameleonSkin,
    private val protectSocket: ((Socket) -> Boolean)? = null
) : Closeable {
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private var serverSocket: ServerSocket? = null

    var localSocksPort: Int = 0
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
        if (running.getAndSet(true)) return localSocksPort
        val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        localSocksPort = ss.localPort
        safeExecute {
            while (running.get() && !ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                if (!running.get() || executor.isShutdown) {
                    runCatching { sock.close() }
                    break
                }
                activeSockets.add(sock)
                safeExecute(onReject = {
                    activeSockets.remove(sock)
                    runCatching { sock.close() }
                }) { handleSocksClient(sock) }
            }
        }
        return localSocksPort
    }

    private fun handleSocksClient(local: Socket) {
        var bridgeSock: Socket? = null
        try {
            local.tcpNoDelay = true
            local.soTimeout = 35_000
            val lin = BufferedInputStream(local.getInputStream())
            val lout = local.getOutputStream()

            // SOCKS5 Greeting: ver(5), nmethods, methods...
            val ver = lin.read()
            val nMethods = lin.read()
            if (ver != 0x05 || nMethods <= 0) return
            repeat(nMethods) { lin.read() }
            lout.write(byteArrayOf(0x05, 0x00)) // NO AUTH
            lout.flush()

            // SOCKS5 Request: ver(5), cmd(1=CONNECT, 3=UDP_ASSOCIATE), rsv(0), atyp
            val reqVer = lin.read()
            val cmd = lin.read()
            lin.read() // rsv
            val atyp = lin.read()
            if (reqVer != 0x05 || (cmd != 0x01 && cmd != 0x03)) {
                lout.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                lout.flush()
                return
            }

            val dstHost = when (atyp) {
                0x01 -> {
                    val b = ByteArray(4)
                    if (lin.read(b) != 4) return
                    b.joinToString(".") { (it.toInt() and 0xFF).toString() }
                }
                0x03 -> {
                    val dLen = lin.read()
                    if (dLen <= 0) return
                    val b = ByteArray(dLen)
                    if (lin.read(b) != dLen) return
                    String(b, Charsets.UTF_8)
                }
                0x04 -> {
                    val b = ByteArray(16)
                    if (lin.read(b) != 16) return
                    InetAddress.getByAddress(b).hostAddress ?: return
                }
                else -> return
            }
            val pHi = lin.read()
            val pLo = lin.read()
            if (pHi < 0 || pLo < 0) return
            val dstPort = (pHi shl 8) or pLo

            if (cmd == 0x03) {
                handleSocksUdpAssociate(local, lin, lout)
                return
            }

            // Connect to remote FreedomBridgeServer using fresh HKDF SessionGrammar
            val remote = Socket()
            protectSocket?.invoke(remote)
            remote.tcpNoDelay = true
            remote.connect(InetSocketAddress(remoteHost, remotePort), 7000)
            remote.soTimeout = 45_000
            bridgeSock = remote
            activeSockets.add(remote)

            val nonce = PolyMorphEngine.randomBytes(16)
            val grammar = PolyMorphEngine.deriveGrammar(secretB64, nonce, skinProvider())
            val bin = BufferedInputStream(remote.getInputStream())
            val bout = remote.getOutputStream()

            PolyMorphEngine.writeClientPrologue(bout, grammar, secretB64)
            if (!PolyMorphEngine.readClientHandshakeAck(bin, grammar)) return

            val outSeq = AtomicInteger(1)
            val streamId = (nonce[0].toInt() and 0xFF) + 1
            PolyMorphEngine.writeWireFrame(
                bout,
                grammar,
                PolyMorphFrame(
                    opcode = LogicalOpcode.OPEN_STREAM,
                    streamId = streamId,
                    seq = outSeq.getAndIncrement(),
                    payload = "$dstHost:$dstPort".toByteArray(Charsets.UTF_8)
                )
            )

            // Confirm SOCKS5 CONNECT succeeded
            lout.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            lout.flush()

            val writeLock = Any()
            val upTask = safeSubmit {
                val buf = ByteArray(12 * 1024)
                while (running.get()) {
                    val r = runCatching { lin.read(buf) }.getOrDefault(-1)
                    if (r <= 0) break
                    val seq = outSeq.getAndIncrement()
                    synchronized(writeLock) {
                        runCatching {
                            PolyMorphEngine.writeWireFrame(
                                bout,
                                grammar,
                                PolyMorphFrame(LogicalOpcode.DATA, streamId, seq, buf.copyOf(r))
                            )
                        }
                    }
                }
                val cSeq = outSeq.getAndIncrement()
                synchronized(writeLock) {
                    runCatching {
                        PolyMorphEngine.writeWireFrame(
                            bout,
                            grammar,
                            PolyMorphFrame(LogicalOpcode.CLOSE_STREAM, streamId, cSeq, ByteArray(0))
                        )
                    }
                }
            }

            var expectedInSeq = 1
            while (running.get()) {
                val frame = PolyMorphEngine.readWireFrame(bin, grammar, expectedInSeq++) ?: break
                when (frame.opcode) {
                    LogicalOpcode.DATA -> {
                        lout.write(frame.payload)
                        lout.flush()
                    }
                    LogicalOpcode.CLOSE_STREAM -> break
                    LogicalOpcode.PADDING, LogicalOpcode.HEARTBEAT -> continue
                    else -> Unit
                }
            }
            runCatching { upTask?.get() }
        } catch (_: Exception) {
        } finally {
            activeSockets.remove(local)
            bridgeSock?.let { activeSockets.remove(it) }
            runCatching { local.close() }
            runCatching { bridgeSock?.close() }
        }
    }

    private fun handleSocksUdpAssociate(localTcp: Socket, lin: InputStream, lout: OutputStream) {
        val udpSock = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        udpSock.soTimeout = 45_000
        val uPort = udpSock.localPort
        lout.write(
            byteArrayOf(
                0x05, 0x00, 0x00, 0x01,
                127, 0, 0, 1,
                ((uPort ushr 8) and 0xFF).toByte(),
                (uPort and 0xFF).toByte()
            )
        )
        lout.flush()

        val udpLoop = safeSubmit {
            val buf = ByteArray(4096)
            while (running.get() && !udpSock.isClosed && !localTcp.isClosed) {
                val pkt = DatagramPacket(buf, buf.size)
                val ok = runCatching { udpSock.receive(pkt) }.isSuccess
                if (!ok) break
                val data = pkt.data.copyOf(pkt.length)
                val clientAddr = pkt.socketAddress
                safeExecute {
                    forwardSocksUdpDnsDatagram(udpSock, clientAddr, data)
                }
            }
        }
        try {
            // Keep UDP association alive until SOCKS5 TCP control stream closes
            while (running.get() && lin.read() != -1) {
                // ignore control drain
            }
        } catch (_: Exception) {
        } finally {
            runCatching { udpSock.close() }
            runCatching { udpLoop?.cancel(true) }
        }
    }

    private fun forwardSocksUdpDnsDatagram(
        udpSock: DatagramSocket,
        clientAddr: java.net.SocketAddress,
        packet: ByteArray
    ) {
        if (packet.size < 10) return
        val atyp = packet[3].toInt() and 0xFF
        var pos = 4
        val dstHost = when (atyp) {
            0x01 -> {
                if (pos + 4 + 2 > packet.size) return
                val host = (0 until 4).joinToString(".") { (packet[pos + it].toInt() and 0xFF).toString() }
                pos += 4
                host
            }
            0x03 -> {
                val dLen = packet[pos++].toInt() and 0xFF
                if (pos + dLen + 2 > packet.size) return
                val host = String(packet, pos, dLen, Charsets.UTF_8)
                pos += dLen
                host
            }
            0x04 -> {
                if (pos + 16 + 2 > packet.size) return
                val host = InetAddress.getByAddress(packet.copyOfRange(pos, pos + 16)).hostAddress ?: return
                pos += 16
                host
            }
            else -> return
        }
        val dstPort = ((packet[pos].toInt() and 0xFF) shl 8) or (packet[pos + 1].toInt() and 0xFF)
        pos += 2
        val payload = packet.copyOfRange(pos, packet.size)
        val headerCopy = packet.copyOfRange(0, pos)
        if (dstPort != 53 || payload.isEmpty()) return

        var remote: Socket? = null
        try {
            remote = Socket()
            protectSocket?.invoke(remote)
            remote.tcpNoDelay = true
            remote.connect(InetSocketAddress(remoteHost, remotePort), 6000)
            remote.soTimeout = 10_000
            val nonce = PolyMorphEngine.randomBytes(16)
            val grammar = PolyMorphEngine.deriveGrammar(secretB64, nonce, skinProvider())
            val bin = BufferedInputStream(remote.getInputStream())
            val bout = remote.getOutputStream()
            PolyMorphEngine.writeClientPrologue(bout, grammar, secretB64)
            if (!PolyMorphEngine.readClientHandshakeAck(bin, grammar)) return

            val streamId = (nonce[0].toInt() and 0xFF) + 1
            PolyMorphEngine.writeWireFrame(
                bout,
                grammar,
                PolyMorphFrame(LogicalOpcode.OPEN_STREAM, streamId, 1, "$dstHost:$dstPort".toByteArray(Charsets.UTF_8))
            )
            // Send 2-byte length-prefixed DNS-over-TCP query
            val tcpDns = ByteArray(2 + payload.size).apply {
                this[0] = ((payload.size ushr 8) and 0xFF).toByte()
                this[1] = (payload.size and 0xFF).toByte()
                System.arraycopy(payload, 0, this, 2, payload.size)
            }
            PolyMorphEngine.writeWireFrame(bout, grammar, PolyMorphFrame(LogicalOpcode.DATA, streamId, 2, tcpDns))

            val acc = java.io.ByteArrayOutputStream()
            var inSeq = 1
            while (running.get()) {
                val frame = PolyMorphEngine.readWireFrame(bin, grammar, inSeq++) ?: break
                if (frame.opcode == LogicalOpcode.DATA) {
                    acc.write(frame.payload)
                    val cur = acc.toByteArray()
                    if (cur.size >= 2) {
                        val expectedLen = ((cur[0].toInt() and 0xFF) shl 8) or (cur[1].toInt() and 0xFF)
                        if (cur.size >= 2 + expectedLen) {
                            val dnsReply = cur.copyOfRange(2, 2 + expectedLen)
                            val udpReply = ByteArray(headerCopy.size + dnsReply.size)
                            System.arraycopy(headerCopy, 0, udpReply, 0, headerCopy.size)
                            System.arraycopy(dnsReply, 0, udpReply, headerCopy.size, dnsReply.size)
                            udpSock.send(DatagramPacket(udpReply, udpReply.size, clientAddr))
                            break
                        }
                    }
                } else if (frame.opcode == LogicalOpcode.CLOSE_STREAM) {
                    break
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { remote?.close() }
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
