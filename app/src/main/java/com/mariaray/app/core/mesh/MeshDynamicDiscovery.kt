package com.mariaray.app.core.mesh

import android.content.Context
import android.net.wifi.WifiManager
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class UdpBeaconPayload(
    val pubShort: String,
    val alias: String,
    val relayPort: Int,
    val endpoints: List<String>
)

data class UpnpMappingResult(
    val externalIp: String,
    val externalPort: Int,
    val gatewayUrl: String,
    val mappedOk: Boolean
) {
    val endpoint: String
        get() = MeshCrypto.formatEndpoint(externalIp, externalPort)
}

data class StunResult(
    val publicIp: String,
    val mappedPort: Int,
    val serverUsed: String
)

data class DynamicReachabilitySnapshot(
    val lanIpv4: String = "",
    val globalIpv6: String = "",
    val upnpExternalEndpoint: String = "",
    val upnpMappedOk: Boolean = false,
    val stunPublicIp: String = "",
    val udpBeaconActive: Boolean = false,
    val multicastLockHeld: Boolean = false,
    val natStatus: String = "Local Only",
    val allAdvertisedEndpoints: List<String> = emptyList()
)

/**
 * Pure-Kotlin, zero-server dynamic-IP discovery & NAT traversal helper:
 * 1) WifiManager.MulticastLock (prevents Android Wi-Fi chips from dropping mDNS & UDP multicast)
 * 2) Serverless UDP Multicast (239.255.48.48:4849) + Subnet/Global Broadcast (:4849) beacon
 *    with HMAC-SHA256 authentication & instant unicast ping-pong reply
 * 3) UPnP IGD automatic router port mapping (SSDP M-SEARCH + SOAP GetExternalIPAddress & AddPortMapping)
 * 4) Stateless RFC 5389 STUN dynamic public IP discovery (Google / Cloudflare STUN)
 */
class MeshDynamicDiscovery(context: Context) {

    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val rng = SecureRandom()

    @Volatile private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile private var multicastSocket: MulticastSocket? = null
    @Volatile private var udpListenJob: Job? = null
    @Volatile private var udpAnnounceJob: Job? = null
    @Volatile private var payloadProviderRef: (() -> UdpBeaconPayload?)? = null

    private val recentReplyTimestamps = ConcurrentHashMap<String, Long>()

    val isUdpBeaconActive: Boolean
        get() = udpListenJob?.isActive == true

    val isMulticastLockHeld: Boolean
        get() = runCatching { multicastLock?.isHeld == true }.getOrDefault(false)

    fun acquireMulticastLock(): Boolean {
        return runCatching {
            val wm = wifiManager ?: return false
            val existing = multicastLock
            if (existing != null && existing.isHeld) return true
            val lock = existing ?: wm.createMulticastLock("MariaRayMeshMulticast").also {
                it.setReferenceCounted(false)
                multicastLock = it
            }
            if (!lock.isHeld) lock.acquire()
            lock.isHeld
        }.getOrDefault(false)
    }

    fun releaseMulticastLock() {
        runCatching {
            multicastLock?.let { if (it.isHeld) it.release() }
        }
        multicastLock = null
    }

    fun startUdpBeacon(
        scope: CoroutineScope,
        payloadProvider: () -> UdpBeaconPayload?,
        onPeerDiscovered: (endpoints: List<String>, alias: String, sourceIp: String) -> Unit
    ) {
        stopUdpBeacon()
        payloadProviderRef = payloadProvider
        acquireMulticastLock()

        udpListenJob = scope.launch(Dispatchers.IO) {
            var socket: MulticastSocket? = null
            try {
                socket = MulticastSocket(null).apply {
                    reuseAddress = true
                    soTimeout = 1800
                    broadcast = true
                    bind(InetSocketAddress(UDP_DISCOVERY_PORT))
                }
                multicastSocket = socket
                val group = InetAddress.getByName(MULTICAST_GROUP_V4)
                joinMulticastOnAllInterfaces(socket, group)

                CrashAndLogStore.recordEvent(
                    "MESH_UDP",
                    "UDP serverless beacon listening on :$UDP_DISCOVERY_PORT (group=$MULTICAST_GROUP_V4, mcastLock=$isMulticastLockHeld)"
                )

                val buf = ByteArray(2048)
                while (isActive && !socket.isClosed) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (e: Throwable) {
                        if (!isActive || socket.isClosed) break
                        delay(300)
                        continue
                    }

                    val senderIp = packet.address?.hostAddress?.substringBefore("%").orEmpty()
                    if (senderIp.isBlank()) continue
                    val raw = String(packet.data, packet.offset, packet.length, Charsets.UTF_8).trim()
                    val parsed = parseAndVerifyBeacon(raw) ?: continue
                    val mine = payloadProvider()
                    if (mine != null && parsed.pubShort.equals(mine.pubShort, ignoreCase = true)) {
                        continue // Ignore own beacon echo
                    }

                    val discovered = LinkedHashSet<String>()
                    if (MeshCrypto.isValidRemotePeerHost(senderIp)) {
                        discovered.add(MeshCrypto.formatEndpoint(senderIp, parsed.relayPort))
                    }
                    for (ep in parsed.endpoints) {
                        MeshCrypto.normalizeEndpoint(ep)?.let { norm ->
                            val host = MeshCrypto.extractHostFromEndpoint(norm)
                            if (MeshCrypto.isValidRemotePeerHost(host)) {
                                discovered.add(norm)
                            }
                        }
                    }

                    if (discovered.isNotEmpty()) {
                        onPeerDiscovered(discovered.toList(), parsed.alias, senderIp)
                    }

                    // Immediate rate-limited unicast reply so asymmetric hotspot/LAN peers see us right away
                    val now = System.currentTimeMillis()
                    val lastReply = recentReplyTimestamps[senderIp] ?: 0L
                    if (now - lastReply >= 4_000L && mine != null) {
                        recentReplyTimestamps[senderIp] = now
                        val replyBytes = buildSignedBeaconPacket(mine)
                        runCatching {
                            val replyPacket = DatagramPacket(
                                replyBytes,
                                replyBytes.size,
                                packet.address,
                                UDP_DISCOVERY_PORT
                            )
                            socket.send(replyPacket)
                        }
                    }
                }
            } catch (t: Throwable) {
                CrashAndLogStore.recordEvent(
                    "MESH_UDP_ERR",
                    "UDP beacon socket failed: ${t.javaClass.simpleName}: ${t.message}"
                )
            } finally {
                runCatching { socket?.close() }
                if (multicastSocket === socket) multicastSocket = null
            }
        }

        udpAnnounceJob = scope.launch(Dispatchers.IO) {
            delay(250L)
            while (isActive) {
                broadcastNow()
                delay(10_000L)
            }
        }
    }

    fun stopUdpBeacon() {
        udpAnnounceJob?.cancel()
        udpAnnounceJob = null
        udpListenJob?.cancel()
        udpListenJob = null
        runCatching { multicastSocket?.close() }
        multicastSocket = null
        payloadProviderRef = null
        recentReplyTimestamps.clear()
        releaseMulticastLock()
    }

    suspend fun broadcastNow(): Int = withContext(Dispatchers.IO) {
        val payload = payloadProviderRef?.invoke() ?: return@withContext 0
        val data = buildSignedBeaconPacket(payload)
        var sentCount = 0

        val targets = LinkedHashSet<InetAddress>()
        runCatching { targets.add(InetAddress.getByName(MULTICAST_GROUP_V4)) }
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        targets.addAll(collectSubnetBroadcastAddresses())
        runCatching { targets.add(InetAddress.getByName(MULTICAST_GROUP_V6)) }

        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 1000
                for (addr in targets) {
                    runCatching {
                        sock.send(DatagramPacket(data, data.size, addr, UDP_DISCOVERY_PORT))
                        sentCount++
                    }
                }
            }
        }
        sentCount
    }

    /**
     * Reads hotspot / LAN neighbors from kernel ARP cache when readable (e.g. Android <= 9 hotspot hosts).
     * Safely returns empty list if /proc/net/arp is restricted on newer Android SELinux policies.
     */
    fun readHotspotNeighborIps(): List<String> {
        val out = LinkedHashSet<String>()
        runCatching {
            val file = java.io.File("/proc/net/arp")
            if (!file.canRead()) return@runCatching
            file.useLines { lines ->
                lines.drop(1).forEach { line ->
                    val cols = line.trim().split(Regex("\\s+"))
                    if (cols.size >= 6) {
                        val ip = cols[0].trim()
                        val flags = cols[2].trim()
                        val mac = cols[3].trim()
                        if (flags != "0x0" && mac != "00:00:00:00:00:00" && MeshCrypto.isPrivateLanIpv4(ip)) {
                            out.add(ip)
                        }
                    }
                }
            }
        }
        return out.toList()
    }

    private fun joinMulticastOnAllInterfaces(socket: MulticastSocket, group: InetAddress) {
        var joinedAny = false
        val group6 = runCatching { InetAddress.getByName(MULTICAST_GROUP_V6) }.getOrNull()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback || !iface.supportsMulticast()) continue
                val name = iface.name.lowercase()
                if (name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("dummy")) continue
                val ifaceAddrs = iface.inetAddresses.toList()
                val hasIpv4 = ifaceAddrs.any { it is Inet4Address && !it.isLoopbackAddress }
                val hasIpv6 = ifaceAddrs.any { it is Inet6Address && !it.isLoopbackAddress }
                if (hasIpv4) {
                    runCatching {
                        socket.joinGroup(InetSocketAddress(group, UDP_DISCOVERY_PORT), iface)
                        joinedAny = true
                    }
                }
                if (hasIpv6 && group6 != null) {
                    runCatching {
                        socket.joinGroup(InetSocketAddress(group6, UDP_DISCOVERY_PORT), iface)
                        joinedAny = true
                    }
                }
            }
        }
        if (!joinedAny) {
            @Suppress("DEPRECATION")
            runCatching { socket.joinGroup(group) }
        }
    }

    private fun collectSubnetBroadcastAddresses(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                if (name.startsWith("tun") || name.startsWith("ppp")) continue
                for (ia in iface.interfaceAddresses) {
                    val bc = ia.broadcast ?: continue
                    if (bc is Inet4Address && !bc.isLoopbackAddress) {
                        out.add(bc)
                    }
                }
            }
        }
        return out.toList()
    }

    private fun buildSignedBeaconPacket(payload: UdpBeaconPayload): ByteArray {
        val ts = System.currentTimeMillis() / 1000L
        val cleanAlias = payload.alias.trim().take(24).ifBlank { "Anon" }
        val cleanEps = payload.endpoints.distinct().take(4)
        val macInput = "${payload.pubShort}|$cleanAlias|${payload.relayPort}|${cleanEps.joinToString(",")}|$ts"
        val macHex = hmac16Hex(macInput)
        val obj = JSONObject().apply {
            put("v", 1)
            put("pub", payload.pubShort)
            put("alias", cleanAlias)
            put("port", payload.relayPort)
            put("eps", JSONArray(cleanEps))
            put("ts", ts)
            put("mac", macHex)
        }
        return obj.toString().toByteArray(Charsets.UTF_8)
    }

    private fun parseAndVerifyBeacon(raw: String): UdpBeaconPayload? {
        if (!raw.startsWith("{") || raw.length > 1800) return null
        return runCatching {
            val obj = JSONObject(raw)
            if (obj.optInt("v", 0) != 1) return null
            val pub = obj.optString("pub").trim()
            val alias = obj.optString("alias").trim().take(24).ifBlank { "Anon" }
            val port = obj.optInt("port", 4848).takeIf { it in 1..65535 } ?: return null
            val ts = obj.optLong("ts", 0L)
            val mac = obj.optString("mac").trim().lowercase()
            if (pub.length < 6 || mac.length != 16) return null
            val nowSec = System.currentTimeMillis() / 1000L
            if (kotlin.math.abs(nowSec - ts) > 300L) return null

            val epsArr = obj.optJSONArray("eps")
            val eps = mutableListOf<String>()
            if (epsArr != null) {
                for (i in 0 until epsArr.length().coerceAtMost(6)) {
                    val s = epsArr.optString(i).trim()
                    if (s.isNotBlank()) eps.add(s)
                }
            }
            val macInput = "$pub|$alias|$port|${eps.joinToString(",")}|$ts"
            val expectedMac = hmac16Hex(macInput)
            if (expectedMac != mac) return null

            UdpBeaconPayload(pubShort = pub, alias = alias, relayPort = port, endpoints = eps)
        }.getOrNull()
    }

    private fun hmac16Hex(data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(MeshCrypto.DEFAULT_COMMUNITY_SEED.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * Zero-server UPnP IGD router port forwarding + dynamic external WAN IP lookup.
     * Works on home Wi-Fi routers (ADSL/VDSL/FTTH/4G CPE) without any external server.
     */
    suspend fun tryUpnpPortMapping(
        localLanIp: String,
        internalPort: Int
    ): UpnpMappingResult? = withContext(Dispatchers.IO) {
        if (!MeshCrypto.isPrivateLanIpv4(localLanIp)) return@withContext null

        val locationUrl = discoverUpnpIgdLocation() ?: return@withContext null
        val (serviceType, controlUrl) = fetchUpnpControlUrl(locationUrl) ?: return@withContext null

        val mappedOk = soapAddPortMapping(
            controlUrl = controlUrl,
            serviceType = serviceType,
            localLanIp = localLanIp,
            port = internalPort
        )
        val externalIp = soapGetExternalIp(controlUrl, serviceType) ?: return@withContext null
        if (!MeshCrypto.isValidRemotePeerHost(externalIp)) return@withContext null

        CrashAndLogStore.recordEvent(
            "MESH_UPNP",
            "UPnP IGD external=$externalIp:$internalPort mapped=$mappedOk via $controlUrl"
        )
        UpnpMappingResult(
            externalIp = externalIp,
            externalPort = internalPort,
            gatewayUrl = locationUrl,
            mappedOk = mappedOk
        )
    }

    private fun discoverUpnpIgdLocation(): String? {
        val searchTargets = listOf(
            "urn:schemas-upnp-org:service:WANIPConnection:1",
            "urn:schemas-upnp-org:service:WANPPPConnection:1",
            "urn:schemas-upnp-org:device:InternetGatewayDevice:1"
        )
        val ssdpAddr = runCatching { InetAddress.getByName("239.255.255.250") }.getOrNull() ?: return null
        return runCatching {
            DatagramSocket().use { sock ->
                sock.soTimeout = 1300
                for (st in searchTargets) {
                    val req = buildString {
                        append("M-SEARCH * HTTP/1.1\r\n")
                        append("HOST: 239.255.255.250:1900\r\n")
                        append("MAN: \"ssdp:discover\"\r\n")
                        append("MX: 1\r\n")
                        append("ST: $st\r\n\r\n")
                    }.toByteArray(Charsets.UTF_8)
                    sock.send(DatagramPacket(req, req.size, ssdpAddr, 1900))
                }

                val deadline = System.currentTimeMillis() + 1800L
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                    val resp = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                    val locLine = resp.lines().firstOrNull {
                        it.trim().startsWith("location:", ignoreCase = true)
                    }
                    val loc = locLine?.substringAfter(":")?.trim()
                    if (!loc.isNullOrBlank() && (loc.startsWith("http://") || loc.startsWith("https://"))) {
                        return@use loc
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun fetchUpnpControlUrl(locationUrl: String): Pair<String, String>? {
        return runCatching {
            val url = URL(locationUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 2000
                readTimeout = 2500
                requestMethod = "GET"
            }
            val xml = conn.inputStream.use { input ->
                val baos = ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                var total = 0
                while (total < 65_536) {
                    val n = input.read(chunk)
                    if (n <= 0) break
                    baos.write(chunk, 0, n)
                    total += n
                }
                baos.toString("UTF-8")
            }
            conn.disconnect()

            val serviceRegex = Regex("""<service>(.*?)</service>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            val typeRegex = Regex("""<serviceType>\s*([^<]+?)\s*</serviceType>""", RegexOption.IGNORE_CASE)
            val ctrlRegex = Regex("""<controlURL>\s*([^<]+?)\s*</controlURL>""", RegexOption.IGNORE_CASE)

            for (match in serviceRegex.findAll(xml)) {
                val block = match.groupValues[1]
                val sType = typeRegex.find(block)?.groupValues?.get(1)?.trim() ?: continue
                if (!sType.contains("WANIPConnection", ignoreCase = true) &&
                    !sType.contains("WANPPPConnection", ignoreCase = true)
                ) continue
                val rawCtrl = ctrlRegex.find(block)?.groupValues?.get(1)?.trim() ?: continue
                val resolved = URL(url, rawCtrl).toString()
                return@runCatching sType to resolved
            }
            null
        }.getOrNull()
    }

    private fun soapAddPortMapping(
        controlUrl: String,
        serviceType: String,
        localLanIp: String,
        port: Int
    ): Boolean {
        val body = """
            <?xml version="1.0"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:AddPortMapping xmlns:u="$serviceType">
                  <NewRemoteHost></NewRemoteHost>
                  <NewExternalPort>$port</NewExternalPort>
                  <NewProtocol>TCP</NewProtocol>
                  <NewInternalPort>$port</NewInternalPort>
                  <NewInternalClient>$localLanIp</NewInternalClient>
                  <NewEnabled>1</NewEnabled>
                  <NewPortMappingDescription>MariaRayMesh</NewPortMappingDescription>
                  <NewLeaseDuration>3600</NewLeaseDuration>
                </u:AddPortMapping>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        val resp = sendSoapRequest(controlUrl, "\"$serviceType#AddPortMapping\"", body)
        return resp != null && resp.first in 200..299
    }

    private fun soapGetExternalIp(controlUrl: String, serviceType: String): String? {
        val body = """
            <?xml version="1.0"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:GetExternalIPAddress xmlns:u="$serviceType"/>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        val resp = sendSoapRequest(controlUrl, "\"$serviceType#GetExternalIPAddress\"", body) ?: return null
        if (resp.first !in 200..299) return null
        val match = Regex("""<NewExternalIPAddress>\s*([^<\s]+)\s*</NewExternalIPAddress>""", RegexOption.IGNORE_CASE)
            .find(resp.second)
        return match?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() && it != "0.0.0.0" }
    }

    private fun sendSoapRequest(urlStr: String, soapAction: String, xmlBody: String): Pair<Int, String>? {
        return runCatching {
            val bytes = xmlBody.toByteArray(Charsets.UTF_8)
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 2000
                readTimeout = 2500
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
                setRequestProperty("SOAPACTION", soapAction)
                setRequestProperty("Content-Length", bytes.size.toString())
            }
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText().take(8192) }.orEmpty()
            conn.disconnect()
            code to text
        }.getOrNull()
    }

    /**
     * Pure-Kotlin stateless RFC 5389 STUN Binding Request.
     * Detects this phone's live dynamic public IP & NAT mapped port without any MariaRay server.
     */
    suspend fun queryStunPublicAddress(): StunResult? = withContext(Dispatchers.IO) {
        for ((host, port) in PUBLIC_STUN_SERVERS) {
            val res = querySingleStunServer(host, port)
            if (res != null) return@withContext res
        }
        null
    }

    private fun querySingleStunServer(host: String, port: Int): StunResult? {
        return runCatching {
            val addr = InetAddress.getAllByName(host).firstOrNull { it is Inet4Address }
                ?: InetAddress.getByName(host)
            val txId = ByteArray(12).also { rng.nextBytes(it) }
            val req = ByteBuffer.allocate(20).apply {
                putShort(0x0001) // Binding Request
                putShort(0x0000) // Message length
                putInt(STUN_MAGIC_COOKIE)
                put(txId)
            }.array()

            DatagramSocket().use { sock ->
                sock.soTimeout = 1500
                sock.send(DatagramPacket(req, req.size, addr, port))
                val respBuf = ByteArray(512)
                val respPkt = DatagramPacket(respBuf, respBuf.size)
                sock.receive(respPkt)
                parseStunBindingResponse(respPkt.data, respPkt.length, txId, "$host:$port")
            }
        }.getOrNull()
    }

    private fun parseStunBindingResponse(
        data: ByteArray,
        length: Int,
        expectedTxId: ByteArray,
        serverLabel: String
    ): StunResult? {
        if (length < 20) return null
        val bb = ByteBuffer.wrap(data, 0, length)
        val msgType = bb.short.toInt() and 0xFFFF
        val msgLen = bb.short.toInt() and 0xFFFF
        val magic = bb.int
        if (msgType != 0x0101 || magic != STUN_MAGIC_COOKIE) return null
        val rxTxId = ByteArray(12)
        bb.get(rxTxId)
        if (!rxTxId.contentEquals(expectedTxId)) return null

        val endPos = (20 + msgLen).coerceAtMost(length)
        var fallbackMapped: StunResult? = null

        while (bb.position() + 4 <= endPos) {
            val attrType = bb.short.toInt() and 0xFFFF
            val attrLen = bb.short.toInt() and 0xFFFF
            val attrStart = bb.position()
            if (attrStart + attrLen > endPos) break

            if (attrType == 0x0020 && attrLen >= 8) { // XOR-MAPPED-ADDRESS
                bb.get() // reserved
                val family = bb.get().toInt() and 0xFF
                val xPort = (bb.short.toInt() and 0xFFFF) xor (STUN_MAGIC_COOKIE ushr 16)
                if (family == 0x01 && attrLen >= 8) { // IPv4
                    val xIp = bb.int xor STUN_MAGIC_COOKIE
                    val ipStr = "${(xIp ushr 24) and 0xFF}.${(xIp ushr 16) and 0xFF}.${(xIp ushr 8) and 0xFF}.${xIp and 0xFF}"
                    return StunResult(ipStr, xPort, serverLabel)
                } else if (family == 0x02 && attrLen >= 20) { // IPv6
                    val rawAddr = ByteArray(16)
                    bb.get(rawAddr)
                    val mask = ByteBuffer.allocate(16).putInt(STUN_MAGIC_COOKIE).put(expectedTxId).array()
                    for (i in 0 until 16) rawAddr[i] = (rawAddr[i].toInt() xor mask[i].toInt()).toByte()
                    val ipStr = (InetAddress.getByAddress(rawAddr) as? Inet6Address)?.hostAddress
                    if (!ipStr.isNullOrBlank()) return StunResult(ipStr, xPort, serverLabel)
                }
            } else if (attrType == 0x0001 && attrLen >= 8 && fallbackMapped == null) { // MAPPED-ADDRESS
                bb.get() // reserved
                val family = bb.get().toInt() and 0xFF
                val mPort = bb.short.toInt() and 0xFFFF
                if (family == 0x01) {
                    val ipInt = bb.int
                    val ipStr = "${(ipInt ushr 24) and 0xFF}.${(ipInt ushr 16) and 0xFF}.${(ipInt ushr 8) and 0xFF}.${ipInt and 0xFF}"
                    fallbackMapped = StunResult(ipStr, mPort, serverLabel)
                }
            }

            val padded = (attrLen + 3) and 3.inv()
            bb.position((attrStart + padded).coerceAtMost(endPos))
        }
        return fallbackMapped
    }

    companion object {
        const val MULTICAST_GROUP_V4 = "239.255.48.48"
        const val MULTICAST_GROUP_V6 = "ff02::1"
        const val UDP_DISCOVERY_PORT = 4849
        private const val STUN_MAGIC_COOKIE = 0x2112A442

        val PUBLIC_STUN_SERVERS = listOf(
            "stun.l.google.com" to 19302,
            "stun.cloudflare.com" to 3478,
            "stun1.l.google.com" to 19302,
            "stun.stunprotocol.org" to 3478
        )
    }
}
