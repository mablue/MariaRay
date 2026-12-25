package com.mariaray.app.core.engine

import android.content.Context
import com.mariaray.app.core.harvest.SubscriptionContentParser
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.core.stealth.AntiDpiDesyncRelay
import com.mariaray.app.data.model.CoreType
import com.mariaray.app.data.model.DesyncMode
import com.mariaray.app.data.model.ParsedProxy
import com.mariaray.app.data.model.SanctionedService
import com.mariaray.app.data.model.ServiceStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class CoreCapabilities(
    val singBoxPath: String?,
    val xrayPath: String?,
    val singBoxVersion: String,
    val xrayVersion: String
) {
    val hasAnyCore: Boolean get() = singBoxPath != null || xrayPath != null
}

data class ProbeOutcome(
    val passed: Boolean,
    val pingMs: Int,
    val speedKbps: Double = 0.0,
    val coreUsed: CoreType = CoreType.SING_BOX,
    val exitCountry: String = "",
    val exitIp: String = ""
)

data class TemporaryProxyHandle(
    val socksPort: Int,
    private val onClose: () -> Unit
) : AutoCloseable {
    override fun close() {
        runCatching { onClose() }
    }
}

private data class TraceOutcome(
    val pingMs: Int,
    val exitCountry: String = "",
    val exitIp: String = ""
)

class DualCoreRunner(private val context: Context) {
    private val workDir = File(context.cacheDir, "core_probe").apply { mkdirs() }
    private val activeProcs = ConcurrentHashMap.newKeySet<Process>()

    private val singBoxPath: String? = findExecutable("libsingbox.so")
    private val xrayPath: String? = findExecutable("libxray.so")

    companion object {
        private val AI_SENSITIVE_SERVICES = setOf(
            SanctionedService.AI_STUDIO,
            SanctionedService.ANTIGRAVITY,
            SanctionedService.GEMINI,
            SanctionedService.OPENAI,
            SanctionedService.COLAB,
            SanctionedService.CLAUDE
        )

        // Regions explicitly unsupported/geo-blocked by Google AI Studio, Gemini, and OpenAI
        private val AI_BLOCKED_COUNTRIES = setOf(
            "IR", "CN", "RU", "HK", "MO", "KP", "SY", "BY", "CU", "VE"
        )

        private val BLOCK_URL_MARKERS = listOf(
            "sorry/index",
            "/unavailable",
            "/unsupported",
            "available_regions",
            "region-not-supported",
            "country-not-supported",
            "error=geo",
            "unsupportedcountry"
        )

        private val BLOCK_BODY_MARKERS = listOf(
            "not available in your country",
            "not available in your region",
            "isn't available in your country",
            "isn't available in your region",
            "is not available in your location",
            "unsupported country",
            "unsupported region",
            "unusual traffic from your computer",
            "systems have detected unusual traffic",
            "our systems have detected unusual traffic",
            "automated queries",
            "verify you are human",
            "attention required! | cloudflare",
            "enable javascript and cookies to continue",
            "__cf_chl_",
            "cf-chl-bypass"
        )

        private const val CHROME_MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }

    private fun findExecutable(libName: String): String? {
        val f = File(context.applicationInfo.nativeLibraryDir, libName)
        return if (f.exists() && f.length() > 0L) f.absolutePath else null
    }

    fun capabilities(): CoreCapabilities {
        val sbVer = singBoxPath?.let { queryVersion(it, listOf(it, "version")) } ?: "Not bundled"
        val xrVer = xrayPath?.let { queryVersion(it, listOf(it, "version")) } ?: "Not bundled"
        return CoreCapabilities(singBoxPath, xrayPath, sbVer, xrVer)
    }

    private fun queryVersion(path: String, cmd: List<String>): String {
        return try {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val finished = p.waitFor(2, TimeUnit.SECONDS)
            if (!finished) {
                p.destroyForcibly()
                return "Bundled"
            }
            val out = p.inputStream.bufferedReader().use { reader ->
                val buf = CharArray(512)
                val n = reader.read(buf)
                if (n > 0) String(buf, 0, n).trim() else ""
            }
            out.lineSequence().firstOrNull()?.take(48)?.ifBlank { "Bundled" } ?: "Bundled"
        } catch (_: Exception) {
            "Bundled"
        }
    }

    fun stopAll() {
        val snap = activeProcs.toList()
        activeProcs.clear()
        snap.forEach { runCatching { it.destroyForcibly() } }
    }

    fun tcpAndTlsPreFlight(proxy: ParsedProxy, timeoutMs: Int = 1400): Int {
        val start = System.currentTimeMillis()
        return try {
            // UDP/QUIC protocols (Hysteria2, TUIC, WireGuard) don't listen on TCP;
            // verify host resolution and give a neutral pre-flight latency so Stage 2 sing-box can probe them.
            if (proxy.transport.equals("quic", ignoreCase = true) ||
                proxy.transport.equals("udp", ignoreCase = true)
            ) {
                java.net.InetAddress.getByName(proxy.host)
                val dnsMs = (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
                return maxOf(dnsMs, 80)
            }
            Socket().use { sock ->
                sock.connect(InetSocketAddress(proxy.host, proxy.port), timeoutMs)
            }
            (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            -1
        }
    }

    fun canProbeWithoutNativeCore(proxy: ParsedProxy): Boolean =
        proxy.protocol == com.mariaray.app.data.model.ProxyProtocol.SOCKS ||
            proxy.protocol == com.mariaray.app.data.model.ProxyProtocol.HTTP

    /**
     * Spins up a short-lived local SOCKS5 listener backed by a verified proxy node so blocked
     * endpoints (e.g. t.me/s/ during harvesting when system VPN is disconnected) can be fetched safely.
     */
    fun startTemporarySocksProxy(
        proxy: ParsedProxy,
        utlsFingerprint: String = "chrome",
        desyncMode: DesyncMode = DesyncMode.OFF
    ): TemporaryProxyHandle? {
        val chosenCore = selectCoreFor(proxy) ?: return null
        var desyncRelay: AntiDpiDesyncRelay? = null
        val useDesync = desyncMode != DesyncMode.OFF && UnifiedConfigParser.isTcpDesyncEligible(proxy)
        val (dialHost, dialPort) = if (useDesync) {
            val relay = AntiDpiDesyncRelay(
                remoteHost = proxy.host,
                remotePort = proxy.port,
                mode = desyncMode,
                splitOffsetBytes = 3,
                jitterMs = 3
            )
            desyncRelay = relay
            "127.0.0.1" to relay.start()
        } else {
            null to null
        }

        val port = allocateFreePort() ?: run {
            runCatching { desyncRelay?.close() }
            return null
        }
        val cfgFile = File(workDir, "temp_${port}.json")
        val configJson = when (chosenCore) {
            CoreType.SING_BOX -> UnifiedConfigParser.toSingBoxSocksConfig(
                proxy.rawUri, port, utlsFingerprint,
                overrideHost = dialHost, overridePort = dialPort
            )
            CoreType.XRAY -> UnifiedConfigParser.toXrayConfig(
                proxy.rawUri, port, utlsFingerprint,
                overrideHost = dialHost, overridePort = dialPort
            )
        } ?: run {
            runCatching { desyncRelay?.close() }
            return null
        }

        cfgFile.writeText(configJson)
        val proc = launchCore(chosenCore, cfgFile) ?: run {
            cfgFile.delete()
            runCatching { desyncRelay?.close() }
            return null
        }

        if (!waitLocalPort(port, 1800, proc)) {
            runCatching { proc.destroyForcibly() }
            activeProcs.remove(proc)
            runCatching { desyncRelay?.close() }
            cfgFile.delete()
            return null
        }

        return TemporaryProxyHandle(socksPort = port) {
            runCatching { proc.destroyForcibly() }
            activeProcs.remove(proc)
            runCatching { desyncRelay?.close() }
            cfgFile.delete()
        }
    }

    fun verifyHttpAndSpeed(
        proxy: ParsedProxy,
        utlsFingerprint: String,
        measureSpeed: Boolean,
        desyncMode: DesyncMode = DesyncMode.OFF
    ): ProbeOutcome {
        val first = verifyHttpAndSpeedSingle(proxy, utlsFingerprint, measureSpeed, desyncMode)
        if (first.passed || desyncMode == DesyncMode.OFF) return first
        return verifyHttpAndSpeedSingle(proxy, utlsFingerprint, measureSpeed, DesyncMode.OFF)
    }

    private fun verifyHttpAndSpeedSingle(
        proxy: ParsedProxy,
        utlsFingerprint: String,
        measureSpeed: Boolean,
        desyncMode: DesyncMode
    ): ProbeOutcome {
        val chosenCore = selectCoreFor(proxy)
        if (chosenCore == null) {
            val directClient = buildDirectProxyClient(proxy, if (measureSpeed) 6L else 4L)
                ?: return ProbeOutcome(passed = false, pingMs = -1, speedKbps = 0.0)
            val trace = verifyAntiDpiHttpWithClient(directClient)
            if (trace.pingMs <= 0) return ProbeOutcome(passed = false, pingMs = -1, speedKbps = 0.0)
            val speed = if (measureSpeed) {
                measureDownloadKbpsWithClient(buildDirectProxyClient(proxy, 6L) ?: directClient)
            } else 0.0
            return ProbeOutcome(
                passed = true,
                pingMs = trace.pingMs,
                speedKbps = speed,
                coreUsed = CoreType.SING_BOX,
                exitCountry = trace.exitCountry,
                exitIp = trace.exitIp
            )
        }

        var desyncRelay: AntiDpiDesyncRelay? = null
        val useDesync = desyncMode != DesyncMode.OFF && UnifiedConfigParser.isTcpDesyncEligible(proxy)
        val (dialHost, dialPort) = if (useDesync) {
            val relay = AntiDpiDesyncRelay(
                remoteHost = proxy.host,
                remotePort = proxy.port,
                mode = desyncMode,
                splitOffsetBytes = 3,
                jitterMs = 3
            )
            desyncRelay = relay
            "127.0.0.1" to relay.start()
        } else {
            null to null
        }

        val port = allocateFreePort() ?: run {
            runCatching { desyncRelay?.close() }
            return ProbeOutcome(false, -1)
        }
        val cfgFile = File(workDir, "probe_${port}.json")
        val configJson = when (chosenCore) {
            CoreType.SING_BOX -> UnifiedConfigParser.toSingBoxSocksConfig(
                proxy.rawUri, port, utlsFingerprint,
                overrideHost = dialHost, overridePort = dialPort
            )
            CoreType.XRAY -> UnifiedConfigParser.toXrayConfig(
                proxy.rawUri, port, utlsFingerprint,
                overrideHost = dialHost, overridePort = dialPort
            )
        } ?: run {
            runCatching { desyncRelay?.close() }
            return ProbeOutcome(false, -1)
        }

        cfgFile.writeText(configJson)
        val proc = launchCore(chosenCore, cfgFile) ?: run {
            cfgFile.delete()
            runCatching { desyncRelay?.close() }
            return ProbeOutcome(false, -1)
        }

        return try {
            if (!waitLocalPort(port, 2400, proc)) {
                return ProbeOutcome(false, -1, coreUsed = chosenCore)
            }
            val trace = verifyAntiDpiHttpWithClient(socksClient(port, 4))
            if (trace.pingMs <= 0) {
                return ProbeOutcome(false, -1, coreUsed = chosenCore)
            }
            val speed = if (measureSpeed) measureDownloadKbpsWithClient(socksClient(port, 6)) else 0.0
            ProbeOutcome(
                passed = true,
                pingMs = trace.pingMs,
                speedKbps = speed,
                coreUsed = chosenCore,
                exitCountry = trace.exitCountry,
                exitIp = trace.exitIp
            )
        } finally {
            runCatching { proc.destroyForcibly() }
            activeProcs.remove(proc)
            runCatching { desyncRelay?.close() }
            cfgFile.delete()
        }
    }

    /**
     * Single-process verification + service reachability probe for finalists or node rechecks.
     * Reuses ONE native core process for trace (exit country + ping) + all sanctioned services
     * including strict AI Studio / Gemini geo-block & CAPTCHA detection.
     */
    suspend fun probeSanctionedServices(
        proxy: ParsedProxy,
        utlsFingerprint: String,
        knownExitCountry: String = ""
    ): Map<SanctionedService, ServiceStatus> = coroutineScope {
        val chosenCore = selectCoreFor(proxy)
        if (chosenCore == null) {
            val directClient = buildDirectProxyClient(proxy, 5L)
                ?: return@coroutineScope SanctionedService.entries.associateWith { ServiceStatus.UNKNOWN }
            val exitCountry = knownExitCountry.ifBlank {
                verifyAntiDpiHttpWithClient(directClient).exitCountry
            }
            return@coroutineScope SanctionedService.entries.map { service ->
                async(Dispatchers.IO) { service to checkSingleService(directClient, service, exitCountry) }
            }.awaitAll().toMap()
        }

        val port = allocateFreePort()
            ?: return@coroutineScope SanctionedService.entries.associateWith { ServiceStatus.UNKNOWN }
        val cfgFile = File(workDir, "svc_${port}.json")
        val configJson = when (chosenCore) {
            CoreType.SING_BOX -> UnifiedConfigParser.toSingBoxSocksConfig(proxy.rawUri, port, utlsFingerprint)
            CoreType.XRAY -> UnifiedConfigParser.toXrayConfig(proxy.rawUri, port, utlsFingerprint)
        } ?: return@coroutineScope SanctionedService.entries.associateWith { ServiceStatus.UNKNOWN }

        cfgFile.writeText(configJson)
        val proc = launchCore(chosenCore, cfgFile) ?: run {
            cfgFile.delete()
            return@coroutineScope SanctionedService.entries.associateWith { ServiceStatus.UNKNOWN }
        }

        try {
            if (!waitLocalPort(port, 1600, proc)) {
                return@coroutineScope SanctionedService.entries.associateWith { ServiceStatus.BLOCKED }
            }
            val client = socksClient(port, 5)
            val svcSem = Semaphore(8)
            val exitCountry = knownExitCountry.ifBlank {
                verifyAntiDpiHttpWithClient(socksClient(port, 4)).exitCountry
            }
            SanctionedService.entries.map { service ->
                async(Dispatchers.IO) {
                    svcSem.withPermit {
                        service to checkSingleService(client, service, exitCountry)
                    }
                }
            }.awaitAll().toMap()
        } finally {
            runCatching { proc.destroyForcibly() }
            activeProcs.remove(proc)
            cfgFile.delete()
        }
    }

    /**
     * Checks service accessibility across up to 4 manual redirect hops, checking:
     * 1) Exit country against AI-sanctioned jurisdictions for AI Studio/Gemini/OpenAI/Colab
     * 2) Redirect destination URLs for geo-block / CAPTCHA paths (/unavailable, sorry/index, etc.)
     * 3) Cloudflare challenge headers (cf-mitigated: challenge) & 403/429 bot walls
     * 4) Bounded HTML/text body inspection for region-unavailable & human-verification messages
     */
    private fun checkSingleService(
        client: OkHttpClient,
        service: SanctionedService,
        exitCountry: String
    ): ServiceStatus {
        val upperLoc = exitCountry.trim().uppercase()
        if (upperLoc.isNotEmpty() && service in AI_SENSITIVE_SERVICES && upperLoc in AI_BLOCKED_COUNTRIES) {
            return ServiceStatus.BLOCKED
        }

        return try {
            var currentUrl = service.probeUrl
            for (hop in 0 until 4) {
                val req = Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", CHROME_MOBILE_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Upgrade-Insecure-Requests", "1")
                    .build()

                val hopOutcome: ServiceStatus? = client.newCall(req).execute().use { resp ->
                    val cfMitigated = resp.header("cf-mitigated").orEmpty().lowercase()
                    if (cfMitigated.contains("challenge")) {
                        return@use ServiceStatus.BLOCKED
                    }

                    val finalReqUrl = resp.request.url.toString().lowercase()
                    if (BLOCK_URL_MARKERS.any { finalReqUrl.contains(it) }) {
                        return@use ServiceStatus.BLOCKED
                    }

                    if (resp.code in 300..308) {
                        val locHeader = resp.header("Location") ?: return@use ServiceStatus.BLOCKED
                        val nextHttpUrl = resp.request.url.resolve(locHeader) ?: return@use ServiceStatus.BLOCKED
                        val nextStr = nextHttpUrl.toString()
                        val nextLow = nextStr.lowercase()
                        if (BLOCK_URL_MARKERS.any { nextLow.contains(it) }) {
                            return@use ServiceStatus.BLOCKED
                        }
                        currentUrl = nextStr
                        return@use null // follow next hop
                    }

                    if (resp.code == 403 || resp.code == 429 || resp.code == 451 || resp.code >= 500) {
                        return@use ServiceStatus.BLOCKED
                    }
                    if (resp.code !in service.acceptedCodes) {
                        return@use ServiceStatus.BLOCKED
                    }
                    if (service.expectedTokens.isEmpty()) {
                        return@use ServiceStatus.ACCESSIBLE
                    }

                    val snippet = SubscriptionContentParser.readResponseBounded(resp, 24 * 1024).lowercase()
                    if (BLOCK_BODY_MARKERS.any { snippet.contains(it) }) {
                        return@use ServiceStatus.BLOCKED
                    }
                    // Cloudflare interstitial challenge page check
                    if (snippet.contains("just a moment") && snippet.contains("cloudflare")) {
                        return@use ServiceStatus.BLOCKED
                    }
                    val matches = service.expectedTokens.any { snippet.contains(it.lowercase()) }
                    if (matches) ServiceStatus.ACCESSIBLE else ServiceStatus.BLOCKED
                }

                if (hopOutcome != null) return hopOutcome
            }
            ServiceStatus.BLOCKED
        } catch (_: Exception) {
            ServiceStatus.BLOCKED
        }
    }

    private fun selectCoreFor(proxy: ParsedProxy): CoreType? {
        return when {
            proxy.preferredCore == CoreType.XRAY && xrayPath != null -> CoreType.XRAY
            singBoxPath != null -> CoreType.SING_BOX
            xrayPath != null -> CoreType.XRAY
            else -> null
        }
    }

    private fun launchCore(core: CoreType, cfgFile: File): Process? {
        val bin = when (core) {
            CoreType.SING_BOX -> singBoxPath
            CoreType.XRAY -> xrayPath
        } ?: return null

        val cmd = listOf(bin, "run", "-c", cfgFile.absolutePath)
        return try {
            val p = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.to(File("/dev/null")))
                .start()
            activeProcs.add(p)
            p
        } catch (_: Exception) {
            null
        }
    }

    private fun verifyAntiDpiHttpWithClient(client: OkHttpClient): TraceOutcome {
        // Strict Check 1: HTTPS Cloudflare trace verifying actual edge IP & country loc=
        val t0 = System.currentTimeMillis()
        try {
            val req = Request.Builder().url("https://cp.cloudflare.com/cdn-cgi/trace").build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 200) {
                    val body = SubscriptionContentParser.readResponseBounded(resp, 8 * 1024)
                    if (body.contains("ip=") && body.contains("loc=")) {
                        val loc = body.lineSequence()
                            .firstOrNull { it.startsWith("loc=") }
                            ?.substringAfter("loc=")
                            ?.trim()
                            ?.uppercase()
                            .orEmpty()
                        val ip = body.lineSequence()
                            .firstOrNull { it.startsWith("ip=") }
                            ?.substringAfter("ip=")
                            ?.trim()
                            .orEmpty()
                        return TraceOutcome(
                            pingMs = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1),
                            exitCountry = loc,
                            exitIp = ip
                        )
                    }
                }
            }
        } catch (_: Exception) {}

        // Strict Check 2: HTTP 204 endpoint verifying empty body (blocks captive-portal 200 HTML hijacks)
        val t1 = System.currentTimeMillis()
        try {
            val req = Request.Builder().url("http://cp.cloudflare.com/generate_204").build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 204 && (resp.body?.contentLength() ?: 0L) <= 0L) {
                    return TraceOutcome((System.currentTimeMillis() - t1).toInt().coerceAtLeast(1))
                }
            }
        } catch (_: Exception) {}

        // Strict Check 3: Firefox captive portal string match
        val t2 = System.currentTimeMillis()
        try {
            val req = Request.Builder().url("http://detectportal.firefox.com/success.txt").build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 200 && SubscriptionContentParser.readResponseBounded(resp, 1024).trim() == "success") {
                    return TraceOutcome((System.currentTimeMillis() - t2).toInt().coerceAtLeast(1))
                }
            }
        } catch (_: Exception) {}

        // Strict Check 4: Google connectivitycheck HTTP 204
        val t3 = System.currentTimeMillis()
        try {
            val req = Request.Builder().url("http://connectivitycheck.gstatic.com/generate_204").build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 204 && (resp.body?.contentLength() ?: 0L) <= 0L) {
                    return TraceOutcome((System.currentTimeMillis() - t3).toInt().coerceAtLeast(1))
                }
            }
        } catch (_: Exception) {}

        return TraceOutcome(-1)
    }

    private fun measureDownloadKbpsWithClient(client: OkHttpClient): Double {
        return try {
            val req = Request.Builder()
                .url("https://speed.cloudflare.com/__down?bytes=200000")
                .build()
            val t0 = System.currentTimeMillis()
            val bytes = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) 0 else resp.body?.bytes()?.size ?: 0
            }
            val sec = (System.currentTimeMillis() - t0) / 1000.0
            if (sec > 0.01 && bytes > 0) (bytes / 1024.0) / sec else 0.0
        } catch (_: Exception) {
            0.0
        }
    }

    private fun buildDirectProxyClient(proxy: ParsedProxy, timeoutSec: Long): OkHttpClient? {
        val type = when (proxy.protocol) {
            com.mariaray.app.data.model.ProxyProtocol.SOCKS -> Proxy.Type.SOCKS
            com.mariaray.app.data.model.ProxyProtocol.HTTP -> Proxy.Type.HTTP
            else -> return null
        }
        val uri = runCatching { java.net.URI(proxy.rawUri) }.getOrNull()
        val userInfo = uri?.userInfo
        val builder = OkHttpClient.Builder()
            .proxy(Proxy(type, InetSocketAddress(proxy.host, proxy.port)))
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .followRedirects(false)
        if (!userInfo.isNullOrBlank()) {
            val parts = userInfo.split(':', limit = 2)
            val user = parts.getOrNull(0).orEmpty()
            val pass = parts.getOrNull(1).orEmpty()
            if (type == Proxy.Type.HTTP) {
                val cred = okhttp3.Credentials.basic(user, pass)
                builder.proxyAuthenticator { _, response ->
                    response.request.newBuilder().header("Proxy-Authorization", cred).build()
                }
            } else {
                return null
            }
        }
        return builder.build()
    }

    private fun socksClient(port: Int, timeoutSec: Long): OkHttpClient =
        com.mariaray.app.core.mesh.RelaySocketBuilders
            .buildSocks5RemoteDnsClient(port, connectTimeoutSec = timeoutSec)
            .newBuilder()
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .writeTimeout(timeoutSec, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()

    private fun allocateFreePort(): Int? {
        return try {
            ServerSocket(0).use { it.localPort }
        } catch (_: Exception) {
            null
        }
    }

    private fun waitLocalPort(port: Int, timeoutMs: Int, proc: Process? = null): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (Thread.currentThread().isInterrupted) return false
            if (proc != null && !proc.isAlive) return false
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 90) }
                return true
            } catch (_: Exception) {
                if (runCatching { Thread.sleep(30) }.isFailure) return false
            }
        }
        return false
    }
}
