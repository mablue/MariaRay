package com.mariaray.app

import android.content.Context
import android.net.VpnService
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.engine.DualCoreRunner
import com.mariaray.app.core.github.CoreReleaseChecker
import com.mariaray.app.core.harvest.MultiSourceHarvester
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.data.local.MariaDatabase
import com.mariaray.app.data.local.UserPreferencesRepository
import com.mariaray.app.data.model.SanctionedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object DebugReport {
    data class TestResult(
        val name: String,
        val passed: Boolean,
        val detail: String,
        val elapsedMs: Long
    )

    private val sampleSs: String by lazy {
        "ss://" + android.util.Base64.encodeToString(
            "aes-256-gcm:testpass@example.com:8080".toByteArray(),
            android.util.Base64.NO_WRAP
        )
    }
    private val sampleVmess: String by lazy {
        val json = """{"v":"2","ps":"test","add":"1.1.1.1","port":"443","id":"00000000-0000-0000-0000-000000000000","aid":"0","net":"ws","type":"none","host":"","path":"/","tls":"tls"}"""
        "vmess://" + android.util.Base64.encodeToString(json.toByteArray(), android.util.Base64.NO_WRAP)
    }

    suspend fun runAll(context: Context): List<TestResult> {
        val out = mutableListOf<TestResult>()

        // 1. Device & Environment Info
        out += test("Device & Environment Info") {
            CrashAndLogStore.buildDeviceInfoText(context).trimEnd()
        }

        // 2. User Options & Settings Self-Test
        out += test("Options & DataStore Self-Test") {
            val prefs = UserPreferencesRepository(context).settings.first()
            "routing=${prefs.routingMode.name}, uTLS=${prefs.utlsFingerprint}, " +
                "tcpConc=${prefs.tcpConcurrency}, probeConc=${prefs.probeConcurrency}, " +
                "reqServices=${prefs.requiredServices.size}, bypassApps=${prefs.bypassApps.size}, " +
                "github=${if (prefs.githubUser.isBlank()) "signed-out" else "@${prefs.githubUser}"}"
        }

        // 3. Room DB & Sources Self-Test
        out += test("Room DB & Sources Self-Test") {
            val db = MariaDatabase.get(context)
            val allNodes = db.proxyDao().observeAll().first()
            val sources = db.sourceDao().getEnabled()
            "cachedNodes=${allNodes.size}, verified=${allNodes.count { it.isVerified }}, enabledSources=${sources.size}"
        }

        // 4. Dual-Core Binaries & Capabilities
        out += test("DualCore Capabilities") {
            val caps = DualCoreRunner(context).capabilities()
            "sing-box=${caps.singBoxVersion} | xray=${caps.xrayVersion}"
        }

        // 5. All Protocol Parsers + Dual-Core Config Generation Self-Test
        out += test("All Protocols Parser (SS/VMess/VLESS/Trojan)") {
            val vless = "vless://00000000-0000-0000-0000-000000000000@1.1.1.1:443?security=reality&sni=example.com&fp=chrome&pbk=abc123&sid=0123abcd&type=tcp&flow=xtls-rprx-vision#test"
            val trojan = "trojan://pass@1.1.1.1:443?sni=example.com&type=ws&path=%2Fws#tr"
            val ssOk = UnifiedConfigParser.toSingBoxSocksConfig(sampleSs, 25001) != null
            val vmOk = UnifiedConfigParser.toSingBoxSocksConfig(sampleVmess, 25002) != null
            val vlOk = UnifiedConfigParser.toSingBoxSocksConfig(vless, 25003) != null &&
                UnifiedConfigParser.toXrayConfig(vless, 25004) != null
            val trOk = UnifiedConfigParser.toSingBoxSocksConfig(trojan, 25005) != null
            require(ssOk && vmOk && vlOk && trOk) { "Parser failure: ss=$ssOk vm=$vmOk vl=$vlOk tr=$trOk" }
            "ss=$ssOk, vmess=$vmOk, vless+reality=$vlOk, trojan=$trOk"
        }

        out += test("Modern Protocols Parser (HY2/TUIC/WG/SSH/SOCKS)") {
            val hy2 = UnifiedConfigParser.toSingBoxSocksConfig("hy2://pass@1.1.1.1:443?sni=example.com#hy2", 25010) != null
            val tuic = UnifiedConfigParser.toSingBoxSocksConfig("tuic://00000000-0000-0000-0000-000000000000:pass@1.1.1.1:443?sni=example.com#tuic", 25011) != null
            val wg = UnifiedConfigParser.toSingBoxSocksConfig("wg://privkey@1.1.1.1:51820?publickey=pubkey&address=10.0.0.2/32#wg", 25012) != null
            val ssh = UnifiedConfigParser.toSingBoxSocksConfig("ssh://user:pass@1.1.1.1:22#ssh", 25013) != null
            val socks = UnifiedConfigParser.toSingBoxSocksConfig("socks5://user:pass@1.1.1.1:1080#socks", 25014) != null
            require(hy2 && tuic && wg && ssh && socks) { "Failure: hy2=$hy2 tuic=$tuic wg=$wg ssh=$ssh socks=$socks" }
            "hy2=$hy2, tuic=$tuic, wg=$wg, ssh=$ssh, socks=$socks"
        }

        out += test("VLESS+Reality+uTLS JSON Validation") {
            val sample = "vless://00000000-0000-0000-0000-000000000000@1.1.1.1:443?security=reality&sni=example.com&fp=chrome&pbk=abc123&sid=0123abcd&type=tcp&flow=xtls-rprx-vision#test"
            val c = UnifiedConfigParser.toXrayConfig(sample, 25005) ?: error("null config")
            val ob = JSONObject(c).getJSONArray("outbounds").getJSONObject(0)
            val ss = ob.getJSONObject("streamSettings")
            val rs = ss.getJSONObject("realitySettings")
            "sec=${ss.getString("security")}, pbk=${rs.getString("publicKey")}, fp=${rs.getString("fingerprint")}"
        }

        // 6. Network & DNS Self-Tests
        out += test("DNS & TCP Multi-Endpoint Pre-Flight") {
            val ip1 = InetAddress.getByName("1.1.1.1").hostAddress
            val ipCf = runCatching { InetAddress.getByName("cp.cloudflare.com").hostAddress }.getOrDefault("err")
            val ipGh = runCatching { InetAddress.getByName("api.github.com").hostAddress }.getOrDefault("err")
            val endpoints = listOf("1.1.1.1", "www.gstatic.com", "api.github.com", "cp.cloudflare.com")
            val results = coroutineScope {
                endpoints.map { host ->
                    async(Dispatchers.IO) {
                        val t0 = System.currentTimeMillis()
                        val ok = runCatching {
                            Socket().use { it.connect(InetSocketAddress(host, 443), 2500) }
                        }.isSuccess
                        val ms = System.currentTimeMillis() - t0
                        if (ok) "$host=${ms}ms" else "$host=TIMEOUT"
                    }
                }.awaitAll()
            }
            val anyReachable = results.any { !it.endsWith("TIMEOUT") }
            require(anyReachable) { "All TCP:443 endpoints timed out: ${results.joinToString()}" }
            "DNS(1.1.1.1->$ip1, cf->$ipCf, gh->$ipGh) | TCP:443[${results.joinToString(", ")}]"
        }

        out += test("Anti-DPI Direct HTTP Probes") {
            val c = OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .callTimeout(4, TimeUnit.SECONDS)
                .build()
            val lines = coroutineScope {
                Probes.HTTP.map { (url, expected) ->
                    async(Dispatchers.IO) {
                        val code = try {
                            c.newCall(Request.Builder().url(url).build()).execute().use { it.code }
                        } catch (_: Exception) { 0 }
                        val ok = code == expected || code in 200..299
                        "${if (ok) "[OK] " else "[--] "}$code  $url"
                    }
                }.awaitAll()
            }
            lines.joinToString("\n")
        }

        // 7. Search Process Self-Test (GitHub + DuckDuckGo + Telegram)
        out += test("Search Process Self-Test (Multi-Source)") {
            val results = MultiSourceHarvester.advancedSearch("v2ray")
            val sources = results.groupingBy { it.source }.eachCount()
            "total=${results.size}, breakdown=$sources"
        }

        // 8. Curated Subscription Feed Fetch Self-Test
        out += test("Curated Feed Fetch & Parse") {
            val url = "https://raw.githubusercontent.com/v2FreeHub/v2hub-configs/refs/heads/main/Sub-AutoUpdate"
            val c = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
            val body = c.newCall(
                Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
            ).execute().use { it.body?.string() ?: "" }
            val configs = UnifiedConfigParser.extractAllUris(body)
            "body=${body.length}B, extractedUris=${configs.size}"
        }

        // 9. Sanctioned & Censored Services Direct Baseline Check (concurrent so 4s ceiling holds)
        out += test("Sanctioned & Social Services Baseline") {
            val c = OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .callTimeout(4, TimeUnit.SECONDS)
                .build()
            val results = coroutineScope {
                SanctionedService.entries.take(7).map { svc ->
                    async(Dispatchers.IO) {
                        val code = try {
                            c.newCall(Request.Builder().url(svc.probeUrl).build()).execute().use { it.code }
                        } catch (_: Exception) { 0 }
                        "${svc.shortBadge}=$code"
                    }
                }.awaitAll()
            }
            results.joinToString(" | ")
        }

        // 10. P2P Intranet Nostr Crypto, AES-256-GCM Room & BT Beacon Self-Test
        out += test("P2P Nostr Mesh Crypto & BT Beacon") {
            val id = com.mariaray.app.core.mesh.MeshCrypto.generateIdentity("TestNode")
            val secret = com.mariaray.app.core.mesh.MeshCrypto.generateRoomSecret()
            val cipher = com.mariaray.app.core.mesh.MeshCrypto.encryptText("hello-mesh", secret)
            val plain = com.mariaray.app.core.mesh.MeshCrypto.decryptText(cipher, secret)
            val ev = com.mariaray.app.core.mesh.MeshCrypto.createSignedEvent(id, "iran-survive", 44, cipher, true)
            val verified = com.mariaray.app.core.mesh.MeshCrypto.verifyAndDecodeEvent(org.json.JSONObject(ev.rawJson))
            val beacon = com.mariaray.app.core.mesh.MeshCrypto.encodeBluetoothBeacon("192.168.43.1", 4848)
            val decodedBeacon = com.mariaray.app.core.mesh.MeshCrypto.parsePeerOrInvite("Galaxy $beacon")
            require(plain == "hello-mesh" && verified != null && decodedBeacon is com.mariaray.app.core.mesh.ParsedMeshInvite.PeerEndpoint) {
                "Mesh self-test failure"
            }
            "ecdsa=${verified.eventId.take(8)}, aesGcm=OK, beacon=$beacon->${decodedBeacon.endpoint}"
        }

        // 11. Upstream Core Release Checker Self-Test
        out += test("Upstream Core Release Checker") {
            val rels = CoreReleaseChecker.checkLatestReleases().getOrThrow()
            rels.joinToString(" | ") { "${it.name}:${it.latestTag}" }
        }

        // 12. VPN Permission, JNI TUN Bridge & Native Core Exec Check
        out += test("VPN, JNI TUN Bridge & Native Core Exec") {
            val vpnReady = VpnService.prepare(context) == null
            val runner = DualCoreRunner(context)
            val caps = runner.capabilities()
            val hevStatsOk = runCatching {
                org.amnezia.awg.hevtunnel.TProxyService.TProxyGetStats() != null
            }.getOrDefault(false)
            require(caps.hasAnyCore) { "No native cores found in nativeLibraryDir" }
            "singBox=${caps.singBoxVersion}, xray=${caps.xrayVersion}, hevTunnelJni=$hevStatsOk, vpnPrepared=$vpnReady"
        }

        // 13. PolyMorph 5 Chameleon Skins HKDF Round-Trip Self-Test
        out += test("PolyMorph Protocol Engine (5 Chameleon Skins)") {
            val secret = com.mariaray.app.core.mesh.MeshCrypto.generateRoomSecret()
            val nonces = com.mariaray.app.data.model.ChameleonSkin.concreteSkins()
            val gA = com.mariaray.app.core.stealth.PolyMorphEngine.deriveGrammar(
                secret, com.mariaray.app.core.stealth.PolyMorphEngine.randomBytes(16),
                com.mariaray.app.data.model.ChameleonSkin.TLS13_MIMIC
            )
            val gB = com.mariaray.app.core.stealth.PolyMorphEngine.deriveGrammar(
                secret, com.mariaray.app.core.stealth.PolyMorphEngine.randomBytes(16),
                com.mariaray.app.data.model.ChameleonSkin.TLS13_MIMIC
            )
            require(!gA.encKey.contentEquals(gB.encKey)) { "Ephemeral HKDF keys must differ per session" }

            for (skin in nonces) {
                val n = com.mariaray.app.core.stealth.PolyMorphEngine.randomBytes(16)
                val clientGrammar = com.mariaray.app.core.stealth.PolyMorphEngine.deriveGrammar(secret, n, skin)
                val c2s = java.io.ByteArrayOutputStream()
                com.mariaray.app.core.stealth.PolyMorphEngine.writeClientPrologue(c2s, clientGrammar, secret)
                val testMsg = "poly-${skin.badge}-ok".toByteArray(Charsets.UTF_8)
                com.mariaray.app.core.stealth.PolyMorphEngine.writeWireFrame(
                    c2s, clientGrammar,
                    com.mariaray.app.core.stealth.PolyMorphFrame(
                        com.mariaray.app.core.stealth.LogicalOpcode.OPEN_STREAM, 7, 1, testMsg
                    )
                )
                val srvIn = java.io.BufferedInputStream(java.io.ByteArrayInputStream(c2s.toByteArray()))
                val srvGrammar = com.mariaray.app.core.stealth.PolyMorphEngine.readServerPrologue(srvIn, secret)
                    ?: error("Demux failed for ${skin.name}")
                require(srvGrammar.skin == skin) { "Skin mismatch: expected=$skin actual=${srvGrammar.skin}" }
                val decoded = com.mariaray.app.core.stealth.PolyMorphEngine.readWireFrame(srvIn, srvGrammar, 1)
                    ?: error("Frame decode failed for ${skin.name}")
                require(decoded.payload.contentEquals(testMsg)) { "Payload mismatch for ${skin.name}" }
            }
            "HKDF=unique, skins=${nonces.joinToString(",") { it.badge }} verified"
        }

        // 14. Anti-DPI SNI Splitter, Stealth Beacon & Auto-Evolve Bandit
        out += test("Anti-DPI Desync Shield & Auto-Evolve") {
            val testExec = java.util.concurrent.Executors.newSingleThreadExecutor()
            val ss = java.net.ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"))
            val received = java.io.ByteArrayOutputStream()
            val samplePayload = ByteArray(64).apply {
                this[0] = 0x16; this[1] = 0x03; this[2] = 0x01; this[5] = 0x01
                for (i in 6 until 64) this[i] = (i and 0x7F).toByte()
            }
            val srvFuture = testExec.submit {
                ss.use { server ->
                    server.soTimeout = 6000
                    server.accept().use { s ->
                        s.soTimeout = 6000
                        val b = ByteArray(1024)
                        while (received.size() < samplePayload.size) {
                            val r = s.getInputStream().read(b)
                            if (r <= 0) break
                            received.write(b, 0, r)
                        }
                    }
                }
            }
            val relay = com.mariaray.app.core.stealth.AntiDpiDesyncRelay(
                remoteHost = "127.0.0.1",
                remotePort = ss.localPort,
                mode = com.mariaray.app.data.model.DesyncMode.TLS_SNI_SPLIT,
                splitOffsetBytes = 2,
                jitterMs = 2
            )
            try {
                val localP = relay.start()
                Socket("127.0.0.1", localP).use { sock ->
                    sock.getOutputStream().write(samplePayload)
                    sock.getOutputStream().flush()
                }
                // Wait for full desync-fragmented delivery BEFORE tearing down the relay
                srvFuture.get(6, TimeUnit.SECONDS)
                require(received.toByteArray().contentEquals(samplePayload)) {
                    "Desync loopback mismatch: got ${received.size()}B"
                }
            } finally {
                relay.close()
                runCatching { ss.close() }
                testExec.shutdownNow()
            }

            val ev = com.mariaray.app.core.stealth.AutoEvolveManager(context)
            val isp = ev.detectCurrentIspKey()
            val prefs = UserPreferencesRepository(context).settings.first()
            val dna = ev.selectDna(prefs, forceMutate = true)
            "desyncLoopback=64B_OK, isp=$isp, dna=${dna.dnaId}(${dna.skin.badge}/${dna.desyncMode.shortCode})"
        }

        val passed = out.count { it.passed }
        CrashAndLogStore.recordEvent("SELFTEST", "Completed self-test: $passed/${out.size} passed")
        return out
    }

    private suspend fun test(name: String, block: suspend () -> String): TestResult {
        val t0 = System.currentTimeMillis()
        return try {
            val detail = withTimeout(15_000) { withContext(Dispatchers.IO) { block() } }
            TestResult(name, true, detail, System.currentTimeMillis() - t0)
        } catch (e: Exception) {
            CrashAndLogStore.recordEvent("SELFTEST_FAIL", name, e)
            TestResult(name, false, "EXC ${e.javaClass.simpleName}: ${e.message}", System.currentTimeMillis() - t0)
        }
    }

    fun format(results: List<TestResult>): String = buildString {
        appendLine("════════ MariaRay Self-Test Report ════════")
        appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        appendLine("───────────────────────────────────────────")
        for (r in results) {
            appendLine("${if (r.passed) "[OK]  " else "[FAIL]"} ${r.name} (${r.elapsedMs}ms)")
            for (line in r.detail.lines()) appendLine("       $line")
        }
        appendLine("───────────────────────────────────────────")
        appendLine("Passed: ${results.count { it.passed }}/${results.size}")
    }
}
