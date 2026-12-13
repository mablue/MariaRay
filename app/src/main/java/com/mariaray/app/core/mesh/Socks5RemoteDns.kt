package com.mariaray.app.core.mesh

import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

/**
 * Network helpers for WebSocket Nostr relays:
 * 1) IPv4-first DNS (prevents IPv6 SYN blackholes on emulators & mobile ISPs)
 * 2) RFC-1928 SOCKS5 ATYP=0x03 domain tunneling for VPN mode (zero local DNS poisoning/leaks)
 */
object RelaySocketBuilders {
    private val syntheticCounter = AtomicInteger(1)
    private val syntheticHostMap = ConcurrentHashMap<String, String>()

    val ipv4FirstDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            val v4 = all.filterIsInstance<Inet4Address>()
            val v6 = all.filterIsInstance<Inet6Address>()
            return if (v4.isNotEmpty()) v4 + v6 else all
        }
    }

    private const val RELAY_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    fun buildDirectClient(connectTimeoutSec: Long = 6L): OkHttpClient =
        OkHttpClient.Builder()
            .dns(ipv4FirstDns)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", RELAY_USER_AGENT)
                    .build()
                chain.proceed(req)
            }
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

    fun buildSocks5RemoteDnsClient(socksPort: Int, connectTimeoutSec: Long = 6L): OkHttpClient {
        val remoteDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                // Map domains to synthetic ring slots in 198.18.1..16.y so OkHttp skips local DNS
                // completely and forwards the real domain via SOCKS5 ATYP=0x03 without clearing active maps.
                val slot = (syntheticCounter.getAndIncrement() and 0x0FFF)
                val b2 = 1 + ((slot shr 8) and 0x0F)
                val b3 = (slot and 0xFF).coerceAtLeast(1)
                val ipBytes = byteArrayOf(198.toByte(), 18, b2.toByte(), b3.toByte())
                val addr = InetAddress.getByAddress(hostname, ipBytes)
                val key = addr.hostAddress
                if (!key.isNullOrBlank()) {
                    syntheticHostMap[key] = hostname
                }
                return listOf(addr)
            }
        }
        return OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .dns(remoteDns)
            .socketFactory(Socks5RemoteDnsSocketFactory(socksPort))
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", RELAY_USER_AGENT)
                    .build()
                chain.proceed(req)
            }
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    private class Socks5RemoteDnsSocketFactory(private val socksPort: Int) : SocketFactory() {
        override fun createSocket(): Socket = TunneledSocks5Socket(socksPort)
        override fun createSocket(host: String, port: Int): Socket =
            TunneledSocks5Socket(socksPort).apply { connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            createSocket(host, port)
        override fun createSocket(host: InetAddress, port: Int): Socket =
            TunneledSocks5Socket(socksPort).apply { connect(InetSocketAddress(host, port)) }
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            createSocket(address, port)
    }

    private class TunneledSocks5Socket(private val socksPort: Int) : Socket() {
        override fun connect(endpoint: SocketAddress) {
            connect(endpoint, 8000)
        }

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val inet = endpoint as? InetSocketAddress
                ?: throw IOException("Unsupported endpoint: $endpoint")
            val effectiveTimeout = if (timeout > 0) timeout else 8000
            val syntheticIp = inet.address?.hostAddress
            val realHost = (if (syntheticIp != null) syntheticHostMap[syntheticIp] else null)
                ?: inet.hostString
                ?: throw IOException("Missing target host for SOCKS5 connect")
            val targetPort = inet.port

            super.connect(InetSocketAddress("127.0.0.1", socksPort), effectiveTimeout)
            val prevSoTimeout = soTimeout
            soTimeout = effectiveTimeout
            try {
                val out = getOutputStream()
                val inp = getInputStream()

                // 1. Greeting: SOCKS5, 1 auth method, NO AUTH
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                val greetingReply = readExact(inp, 2)
                if (greetingReply[0] != 0x05.toByte() || greetingReply[1] != 0x00.toByte()) {
                    throw IOException("SOCKS5 auth rejected: ${greetingReply[1]}")
                }

                // 2. CONNECT ATYP=0x03 (domain)
                val hostBytes = realHost.toByteArray(Charsets.UTF_8)
                if (hostBytes.size > 255) throw IOException("Hostname too long for SOCKS5: $realHost")
                val req = ByteArray(7 + hostBytes.size)
                req[0] = 0x05
                req[1] = 0x01 // CONNECT
                req[2] = 0x00
                req[3] = 0x03 // DOMAINNAME
                req[4] = hostBytes.size.toByte()
                System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
                req[5 + hostBytes.size] = ((targetPort shr 8) and 0xFF).toByte()
                req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
                out.write(req)
                out.flush()

                // 3. Read reply header
                val head = readExact(inp, 4)
                if (head[0] != 0x05.toByte() || head[1] != 0x00.toByte()) {
                    throw IOException("SOCKS5 CONNECT failed code=${head[1].toInt() and 0xFF} host=$realHost:$targetPort")
                }
                when (head[3].toInt() and 0xFF) {
                    0x01 -> readExact(inp, 6) // IPv4 + port
                    0x04 -> readExact(inp, 18) // IPv6 + port
                    0x03 -> {
                        val len = readExact(inp, 1)[0].toInt() and 0xFF
                        readExact(inp, len + 2)
                    }
                    else -> throw IOException("Unsupported SOCKS5 reply ATYP=${head[3]}")
                }
            } finally {
                soTimeout = prevSoTimeout
            }
        }

        private fun readExact(inp: InputStream, count: Int): ByteArray {
            val buf = ByteArray(count)
            var off = 0
            while (off < count) {
                val r = inp.read(buf, off, count - off)
                if (r < 0) throw IOException("SOCKS5 unexpected EOF")
                off += r
            }
            return buf
        }
    }
}
