package com.mariaray.app.core.mesh

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.mariaray.app.DebugReport
import com.mariaray.app.MariaVpnService
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.data.local.MariaDatabase
import com.mariaray.app.data.local.UserPreferencesRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MeshRelayProbeResult(
    val url: String,
    val route: String,
    val passed: Boolean,
    val dnsSummary: String,
    val elapsedMs: Long,
    val detail: String
)

object MeshDiagnostics {

    suspend fun runComprehensiveSelfTest(context: Context): String = withContext(Dispatchers.IO) {
        val tStart = System.currentTimeMillis()
        val appCtx = context.applicationContext
        val mesh = MeshNetworkManager.getInstance(appCtx)
        val prefs = UserPreferencesRepository(appCtx).settings.first()
        val db = MariaDatabase.get(appCtx)
        val socksPort = MariaVpnService.activeSocksPortForBridge.takeIf { it > 0 } ?: 0

        val sb = StringBuilder()
        sb.appendLine("════════ MariaRay Mesh Self-Test Report ════════")
        sb.appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        sb.appendLine("State: tier=${mesh.state.value.connectionTier.name} | running=${mesh.isLocalRelayRunning()} | port=${mesh.localRelayPort()} | vpnSocks=$socksPort")
        sb.appendLine("───────────────────────────────────────────────")

        // Stage 1: Identity, BIP-340 Schnorr & Crypto
        val stage1 = runStage("1. Identity, BIP-340 Schnorr & Crypto") {
            val id = mesh.activeIdentitySnapshot() ?: MeshCrypto.generateIdentity("TestAnon")
            val secret = MeshCrypto.generateRoomSecret()
            val sampleText = "سلام تست شبکه مش https://example.com/a?x=1 & vless://uuid@1.1.1.1:443?type=ws#node"
            val cipher = MeshCrypto.encryptText(sampleText, secret)
            val plain = MeshCrypto.decryptText(cipher, secret)
            val ev = MeshCrypto.createSignedEvent(
                identity = id,
                channelId = "mariaray-selftest",
                kind = 1,
                content = sampleText,
                isEncrypted = false,
                proxyUri = "vless://uuid@1.1.1.1:443?type=ws#node"
            )
            val verified = MeshCrypto.verifyAndDecodeEvent(JSONObject(ev.rawJson))
            val strictOk = MeshCrypto.isStrictNip01EventJson(ev.rawJson)
            val beacon = MeshCrypto.encodeStealthBluetoothBeacon("192.168.43.1", 4848)
            val decodedBeacon = MeshCrypto.decodeStealthBluetoothBeacon("Node $beacon")
            require(plain == sampleText && verified != null && strictOk && decodedBeacon != null) {
                "Crypto check failed: plain=${plain == sampleText}, schnorr=${verified != null}, strictNip01=$strictOk, bt=${decodedBeacon != null}"
            }
            "alias=${id.alias} | pub=${id.pubIdHex.take(12)} | schnorr=OK(${verified.eventId.take(8)}, nip01=strict) | aesGcm=OK | bt=$beacon->${decodedBeacon.endpoint}"
        }
        sb.appendLine(stage1)

        // Stage 2: Embedded Local Relay WebSocket Loopback
        val stage2 = runStage("2. Local Nostr Relay Loopback") {
            val port = mesh.localRelayPort()
            if (!mesh.isLocalRelayRunning() || port <= 0) {
                "SKIPPED: Local relay paused by user"
            } else {
                val id = mesh.activeIdentitySnapshot() ?: MeshCrypto.generateIdentity("LoopAnon")
                val testEv = MeshCrypto.createSignedEvent(
                    identity = id,
                    channelId = "mariaray-selftest",
                    kind = 1,
                    content = "selftest-loopback-${System.currentTimeMillis()}",
                    isEncrypted = false
                )
                val client = RelaySocketBuilders.buildDirectClient(connectTimeoutSec = 4L)
                val okDeferred = CompletableDeferred<Pair<Boolean, String>>()
                val eoseDeferred = CompletableDeferred<Boolean>()
                val ws = client.newWebSocket(
                    Request.Builder().url("ws://127.0.0.1:$port/").build(),
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send("""["EVENT",${testEv.rawJson}]""")
                            webSocket.send("""["REQ","st_sub",{"since":0,"limit":1}]""")
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val arr = runCatching { JSONArray(text) }.getOrNull() ?: return
                            when (arr.optString(0)) {
                                "OK" -> {
                                    val acc = arr.optBoolean(2, false)
                                    val msg = arr.optString(3)
                                    if (!okDeferred.isCompleted) okDeferred.complete(acc to msg)
                                }
                                "EOSE" -> {
                                    if (!eoseDeferred.isCompleted) eoseDeferred.complete(true)
                                }
                            }
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            if (!okDeferred.isCompleted) {
                                okDeferred.complete(false to "${t.javaClass.simpleName}: ${t.message}")
                            }
                        }
                    }
                )
                val okRes = withTimeoutOrNull(3500L) { okDeferred.await() }
                val eoseOk = withTimeoutOrNull(2500L) { eoseDeferred.await() } ?: false
                runCatching { ws.close(1000, "selftest") }
                require(okRes?.first == true && eoseOk) {
                    "Loopback failed: port=$port ok=$okRes eose=$eoseOk"
                }
                "ws://127.0.0.1:$port/ -> EVENT OK (${okRes.second}), REQ->EOSE OK"
            }
        }
        sb.appendLine(stage2)

        // Stage 3: Interfaces, Dynamic IP, UPnP/STUN, UDP Beacon & mDNS
        val stage3 = runStage("3. Interfaces, Dynamic IP, UPnP/STUN & UDP Beacon") {
            val localIps = mesh.detectLocalIps()
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val net = cm?.activeNetwork
            val caps = net?.let { cm.getNetworkCapabilities(it) }
            val lp = net?.let { cm.getLinkProperties(it) }
            val transports = buildList {
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("WIFI")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("CELL")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("ETH")
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) add("VPN")
            }.ifEmpty { listOf("NONE") }
            val gws = lp?.routes?.mapNotNull {
                val a = (it.gateway as? Inet4Address) ?: return@mapNotNull null
                val host = a.hostAddress ?: return@mapNotNull null
                host.takeIf { !a.isAnyLocalAddress && !a.isLoopbackAddress && MeshCrypto.isValidRemotePeerHost(host) }
            }?.distinct().orEmpty()
            val dnsServers = lp?.dnsServers?.mapNotNull { it.hostAddress }?.distinct().orEmpty()
            val st = mesh.state.value
            val disc = mesh.dynamicDiscoveryHelper()
            val udpSent = if (mesh.isLocalRelayRunning()) disc.broadcastNow() else 0
            "transports=${transports.joinToString("+")} | localIps=${localIps.joinToString(", ").ifBlank { "none" }} | " +
                "gw=${gws.joinToString(", ").ifBlank { "none" }} | dns=${dnsServers.joinToString(", ").ifBlank { "none" }} | " +
                "nat=${st.natSummary} | dynWan=${st.dynamicPublicEndpoint.ifBlank { "none" }} | " +
                "globalV6=${st.globalIpv6Endpoint.ifBlank { "none" }} | stun=${st.stunPublicIp.ifBlank { "none" }} | " +
                "udpBeacon=${st.udpBeaconActive}(sent=$udpSent,mcastLock=${disc.isMulticastLockHeld}) | " +
                "mdns=${st.mdnsActive} | stealth=${st.isStealthDiscovery} | bridge=${st.bridgeRunning}:${st.bridgePort}"
        }
        sb.appendLine(stage3)

        // Stage 4: LAN & Hotspot TCP :4848 Probes
        val stage4 = runStage("4. LAN & Hotspot Port :4848 Probe") {
            val myIps = mesh.detectLocalIps().toSet()
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val gws = cm?.activeNetwork?.let { cm.getLinkProperties(it) }
                ?.routes?.mapNotNull {
                    val a = (it.gateway as? Inet4Address) ?: return@mapNotNull null
                    a.hostAddress?.takeIf { h -> !a.isAnyLocalAddress && !a.isLoopbackAddress && MeshCrypto.isValidRemotePeerHost(h, myIps) }
                }?.distinct().orEmpty()
            val candidates = (MeshNetworkManager.COMMON_HOTSPOT_GATEWAYS + gws + "10.0.2.2")
                .filter { MeshCrypto.isValidRemotePeerHost(it, myIps) }
                .distinct()
            val results = coroutineScope {
                candidates.map { ip ->
                    async {
                        val t0 = System.currentTimeMillis()
                        val ok = runCatching {
                            Socket().use { s -> s.connect(InetSocketAddress(ip, 4848), 450) }
                        }.isSuccess
                        val ms = System.currentTimeMillis() - t0
                        if (ok) "$ip:4848=OPEN(${ms}ms)" else "$ip:4848=closed"
                    }
                }.awaitAll()
            }
            val adv = mesh.state.value.advertisedEndpoints.joinToString(", ").ifBlank { "none" }
            "${results.joinToString(" | ")} | advertised=[$adv]"
        }
        sb.appendLine(stage4)

        // Stage 5: Custom / Domestic Relays
        sb.appendLine("5. Custom & Domestic Relays (${prefs.customMeshRelays.size}):")
        if (prefs.customMeshRelays.isEmpty()) {
            sb.appendLine("   (none configured — add ws://IP:4848 or wss://domain in Mesh -> Relays)")
        } else {
            val directClient = RelaySocketBuilders.buildDirectClient(connectTimeoutSec = 6L)
            val vpnClient = if (socksPort > 0) RelaySocketBuilders.buildSocks5RemoteDnsClient(socksPort, 6L) else null
            val customResults = coroutineScope {
                prefs.customMeshRelays.map { url ->
                    async {
                        val isWs = url.startsWith("ws://", ignoreCase = true)
                        val rDirect = probeNostrRelay(url, directClient, route = "DIRECT", timeoutMs = 5500L)
                        if (rDirect.passed || vpnClient == null || isWs) {
                            listOf(rDirect)
                        } else {
                            listOf(rDirect, probeNostrRelay(url, vpnClient, route = "VPN_SOCKS5", timeoutMs = 6000L))
                        }
                    }
                }.awaitAll().flatten()
            }
            for (r in customResults) {
                sb.appendLine("   [${if (r.passed) "OK" else "FAIL"}] ${r.url} (${r.route}, ${r.elapsedMs}ms) dns=${r.dnsSummary} -> ${r.detail}")
            }
        }

        // Stage 6: Public Nostr Relays (Direct + VPN SOCKS5)
        val directClient = RelaySocketBuilders.buildDirectClient(connectTimeoutSec = 6L)
        val directResults = coroutineScope {
            MeshNetworkManager.PUBLIC_NOSTR_RELAYS.map { url ->
                async { probeNostrRelay(url, directClient, route = "DIRECT", timeoutMs = 5500L) }
            }.awaitAll()
        }
        sb.appendLine("6a. Public Relays Direct (${directResults.count { it.passed }}/${directResults.size} reachable):")
        for (r in directResults) {
            sb.appendLine("   [${if (r.passed) "OK" else "FAIL"}] ${r.url} (${r.elapsedMs}ms) dns=${r.dnsSummary} -> ${r.detail}")
        }

        if (socksPort > 0) {
            val vpnClient = RelaySocketBuilders.buildSocks5RemoteDnsClient(socksPort, 6L)
            val vpnResults = coroutineScope {
                MeshNetworkManager.PUBLIC_NOSTR_RELAYS.take(3).map { url ->
                    async { probeNostrRelay(url, vpnClient, route = "VPN_SOCKS5", timeoutMs = 6500L) }
                }.awaitAll()
            }
            sb.appendLine("6b. Public Relays via VPN SOCKS5 :$socksPort (${vpnResults.count { it.passed }}/${vpnResults.size} reachable):")
            for (r in vpnResults) {
                sb.appendLine("   [${if (r.passed) "OK" else "FAIL"}] ${r.url} (${r.elapsedMs}ms) -> ${r.detail}")
            }
        } else {
            sb.appendLine("6b. Public Relays via VPN SOCKS5: VPN disconnected (socksPort=0)")
        }

        // Stage 7: Room DB, Live Relay Statuses & Recent Logs
        val st = mesh.state.value
        val channels = runCatching { db.meshDao().getAllChannels().size }.getOrDefault(0)
        val events = runCatching { db.meshDao().getEventsSince(0L, 1000).size }.getOrDefault(0)
        val peers = runCatching { db.meshDao().getAllPeers() }.getOrDefault(emptyList())
        sb.appendLine("───────────────────────────────────────────────")
        sb.appendLine("7. Live State & Room DB:")
        sb.appendLine("   syncMsg=${st.lastSyncMessage}")
        sb.appendLine("   db: channels=$channels, events=$events, peers=${peers.size} (online=${peers.count { it.isOnline }})")
        if (st.relayStatuses.isNotEmpty()) {
            sb.appendLine("   relayStatuses:")
            for (rs in st.relayStatuses) {
                sb.appendLine("    - ${rs.url} [custom=${rs.isCustom}, vpn=${rs.viaVpn}, ${rs.status.name}, ${rs.latencyMs}ms]: ${rs.detail}")
            }
        }

        val meshLogs = CrashAndLogStore.readRecentEventLines(appCtx, 120)
            .filter { line ->
                line.contains("MESH_") || line.contains("SELFTEST")
            }
            .takeLast(15)
        sb.appendLine("   recentMeshLogs (${meshLogs.size}):")
        if (meshLogs.isEmpty()) {
            sb.appendLine("    (no MESH logs recorded yet)")
        } else {
            meshLogs.forEach { sb.appendLine("    $it") }
        }
        sb.appendLine("═══════════════════════════════════════════════")
        sb.appendLine("Completed in ${System.currentTimeMillis() - tStart}ms")

        val report = sb.toString()
        CrashAndLogStore.recordEvent(
            "SELFTEST",
            "Mesh self-test completed (${directResults.count { it.passed }}/${directResults.size} public direct OK)"
        )
        report
    }

    suspend fun runSummaryForDebugReport(context: Context): DebugReport.TestResult =
        withContext(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            val full = runCatching {
                withTimeoutOrNull(14_000L) { runComprehensiveSelfTest(context) }
            }.getOrNull()
            val elapsed = System.currentTimeMillis() - t0
            if (full == null) {
                return@withContext DebugReport.TestResult(
                    name = "P2P Mesh & Relays Diagnostic",
                    passed = false,
                    detail = "Timed out after ${elapsed}ms",
                    elapsedMs = elapsed
                )
            }
            val cryptoOk = full.contains("1. Identity, BIP-340 Schnorr & Crypto") && full.contains("[OK]  1.")
            val loopbackOk = full.contains("[OK]  2.") || full.contains("SKIPPED: Local relay paused")
            val summaryLines = full.lines().filter { line ->
                line.startsWith("[") ||
                    line.startsWith("State:") ||
                    line.startsWith("5.") ||
                    line.startsWith("6a.") ||
                    line.startsWith("6b.") ||
                    line.trim().startsWith("[OK]") ||
                    line.trim().startsWith("[FAIL]")
            }.take(16)
            DebugReport.TestResult(
                name = "P2P Mesh & Relays Diagnostic",
                passed = cryptoOk && loopbackOk,
                detail = summaryLines.joinToString("\n"),
                elapsedMs = elapsed
            )
        }

    private suspend fun runStage(name: String, block: suspend () -> String): String {
        val t0 = System.currentTimeMillis()
        return try {
            val res = block()
            "[OK]  $name (${System.currentTimeMillis() - t0}ms)\n      $res"
        } catch (t: Throwable) {
            "[FAIL] $name (${System.currentTimeMillis() - t0}ms)\n      ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    suspend fun probeNostrRelay(
        url: String,
        client: OkHttpClient,
        route: String,
        timeoutMs: Long
    ): MeshRelayProbeResult = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val host = url.substringAfter("://").substringBefore("/").substringBeforeLast(":").trim('[', ']')
        val dnsSummary = if (route == "VPN_SOCKS5") {
            "remote(ATYP=03)"
        } else {
            runCatching {
                val addrs = RelaySocketBuilders.ipv4FirstDns.lookup(host)
                addrs.take(2).joinToString(",") { it.hostAddress ?: "?" }
            }.getOrElse { e -> "ERR:${e.javaClass.simpleName}" }
        }

        if (dnsSummary.startsWith("ERR:") && route == "DIRECT") {
            return@withContext MeshRelayProbeResult(
                url = url,
                route = route,
                passed = false,
                dnsSummary = dnsSummary,
                elapsedMs = System.currentTimeMillis() - t0,
                detail = "DNS failed for $host"
            )
        }

        val done = CompletableDeferred<Pair<Boolean, String>>()
        val ws = client.newWebSocket(
            Request.Builder().url(url).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val openMs = System.currentTimeMillis() - t0
                    val filter = JSONObject().apply {
                        put("kinds", JSONArray().put(1))
                        put("#t", JSONArray().put("mariaray-mesh"))
                        put("limit", 1)
                    }
                    webSocket.send(JSONArray().put("REQ").put("diag_probe").put(filter).toString())
                    // If server accepts WS but takes a moment to answer REQ, complete after brief window via timeout/EOSE
                    if (openMs > timeoutMs - 900L && !done.isCompleted) {
                        done.complete(true to "WS opened (${openMs}ms)")
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val arr = runCatching { JSONArray(text) }.getOrNull() ?: return
                    when (arr.optString(0)) {
                        "EOSE" -> if (!done.isCompleted) done.complete(true to "WS+EOSE OK")
                        "EVENT" -> if (!done.isCompleted) done.complete(true to "WS+EVENT OK")
                        "NOTICE" -> {
                            val msg = arr.optString(1).take(60)
                            if (!done.isCompleted) done.complete(true to "WS NOTICE: $msg")
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val msg = if (response != null) "HTTP ${response.code} ${response.message}".trim()
                    else "${t.javaClass.simpleName}: ${t.message?.take(70) ?: "error"}"
                    if (!done.isCompleted) done.complete(false to msg)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!done.isCompleted) done.complete(false to "Closed $code ${reason.take(40)}")
                }
            }
        )

        val res = withTimeoutOrNull(timeoutMs) { done.await() }
            ?: (false to "Timeout (${timeoutMs}ms)")
        runCatching { ws.close(1000, "probe-done") }
        runCatching { ws.cancel() }

        MeshRelayProbeResult(
            url = url,
            route = route,
            passed = res.first,
            dnsSummary = dnsSummary,
            elapsedMs = System.currentTimeMillis() - t0,
            detail = res.second
        )
    }
}
