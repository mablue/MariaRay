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
        out += test("DNS & TCP Cloudflare Pre-Flight") {
            val ip1 = InetAddress.getByName("1.1.1.1").hostAddress
            val ip2 = InetAddress.getByName("cp.cloudflare.com").hostAddress
            Socket().use { it.connect(InetSocketAddress("cp.cloudflare.com", 443), 3000) }
            "1.1.1.1->$ip1, cp.cloudflare.com->$ip2, TCP:443=OK"
        }

        out += test("Anti-DPI Direct HTTP Probes") {
            val c = OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
            val sb = StringBuilder()
            for ((url, expected) in Probes.HTTP) {
                val code = try {
                    c.newCall(Request.Builder().url(url).build()).execute().use { it.code }
                } catch (_: Exception) { 0 }
                val ok = code == expected || code in 200..299
                sb.append(if (ok) "[OK] " else "[--] ").append("$code  $url").append('\n')
            }
            sb.toString().trimEnd()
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

        // 9. Sanctioned Services Direct Baseline Check
        out += test("Sanctioned Services Direct Baseline") {
            val c = OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
            val summary = SanctionedService.entries.take(4).joinToString(" | ") { svc ->
                val code = try {
                    c.newCall(Request.Builder().url(svc.probeUrl).build()).execute().use { it.code }
                } catch (_: Exception) { 0 }
                "${svc.shortBadge}=$code"
            }
            summary
        }

        // 10. Upstream Core Release Checker Self-Test
        out += test("Upstream Core Release Checker") {
            val rels = CoreReleaseChecker.checkLatestReleases().getOrThrow()
            rels.joinToString(" | ") { "${it.name}:${it.latestTag}" }
        }

        // 11. VPN Permission & Native Core Exec Check
        out += test("VPN & Native Core Exec Readiness") {
            val vpnReady = VpnService.prepare(context) == null
            val runner = DualCoreRunner(context)
            val caps = runner.capabilities()
            val nativeProbe = if (caps.hasAnyCore) {
                val cfg = UnifiedConfigParser.toSingBoxSocksConfig(sampleSs, 25020)
                "coresPresent=true, singBox=${caps.singBoxPath != null}, cfgOk=${cfg != null}"
            } else {
                "coresPresent=false (pre-flight mode; CI bundles jniLibs), vpnPrepared=$vpnReady"
            }
            nativeProbe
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
