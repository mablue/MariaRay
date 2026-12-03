package com.mariaray.app.core.engine

import android.content.Context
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
    val coreUsed: CoreType = CoreType.SING_BOX
)

class DualCoreRunner(private val context: Context) {
    private val workDir = File(context.cacheDir, "core_probe").apply { mkdirs() }
    private val activeProcs = ConcurrentHashMap.newKeySet<Process>()

    private val singBoxPath: String? = findExecutable("libsingbox.so")
    private val xrayPath: String? = findExecutable("libxray.so")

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
            val out = p.inputStream.bufferedReader().readText().trim()
            p.waitFor(2, TimeUnit.SECONDS)
            p.destroyForcibly()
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

    fun tcpAndTlsPreFlight(proxy: ParsedProxy, timeoutMs: Int = 1800): Int {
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
            // Measure uniform TCP connect RTT across all TCP protocols without penalizing TLS/Reality
            // nodes with JVM TLS handshake RTTs or rejecting Reality / allowInsecure certs early.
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

    fun verifyHttpAndSpeed(
        proxy: ParsedProxy,
        utlsFingerprint: String,
        measureSpeed: Boolean,
        desyncMode: DesyncMode = DesyncMode.OFF
    ): ProbeOutcome {
        val chosenCore = selectCoreFor(proxy)
        if (chosenCore == null) {
            val directClient = buildDirectProxyClient(proxy, if (measureSpeed) 7L else 4L)
                ?: return ProbeOutcome(passed = false, pingMs = -1, speedKbps = 0.0)
            val ping = verifyAntiDpiHttpWithClient(directClient)
            if (ping <= 0) return ProbeOutcome(passed = false, pingMs = -1, speedKbps = 0.0)
            val speed = if (measureSpeed) {
                measureDownloadKbpsWithClient(buildDirectProxyClient(proxy, 7L) ?: directClient)
            } else 0.0
            return ProbeOutcome(passed = true, pingMs = ping, speedKbps = speed, coreUsed = CoreType.SING_BOX)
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
            if (!waitLocalPort(port, 1800, proc)) {
                return ProbeOutcome(false, -1, coreUsed = chosenCore)
            }
            val ping = verifyAntiDpiHttpWithClient(socksClient(port, 4))
            if (ping <= 0) {
                return ProbeOutcome(false, -1, coreUsed = chosenCore)
            }
            val speed = if (measureSpeed) measureDownloadKbpsWithClient(socksClient(port, 7)) else 0.0
            ProbeOutcome(passed = true, pingMs = ping, speedKbps = speed, coreUsed = chosenCore)
        } finally {
            runCatching { proc.destroyForcibly() }
            activeProcs.remove(proc)
            runCatching { desyncRelay?.close() }
            cfgFile.delete()
        }
    }

    suspend fun probeSanctionedServices(
        proxy: ParsedProxy,
        utlsFingerprint: String
    ): Map<SanctionedService, ServiceStatus> = coroutineScope {
        val chosenCore = selectCoreFor(proxy)
        if (chosenCore == null) {
            val directClient = buildDirectProxyClient(proxy, 6L)
                ?: return@coroutineScope SanctionedService.entries.associateWith { ServiceStatus.UNKNOWN }
            return@coroutineScope SanctionedService.entries.map { service ->
                async(Dispatchers.IO) { service to checkSingleService(directClient, service) }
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
            if (!waitLocalPort(port, 1800, proc)) {
                return@coroutineScope SanctionedService.entries.associateWith { ServiceStatus.BLOCKED }
            }
            val client = socksClient(port, 6)
            SanctionedService.entries.map { service ->
                async(Dispatchers.IO) {
                    service to checkSingleService(client, service)
                }
            }.awaitAll().toMap()
        } finally {
            runCatching { proc.destroyForcibly() }
            activeProcs.remove(proc)
            cfgFile.delete()
        }
    }

    private fun checkSingleService(client: OkHttpClient, service: SanctionedService): ServiceStatus {
        return try {
            val req = Request.Builder()
                .url(service.probeUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code !in service.acceptedCodes) return ServiceStatus.BLOCKED
                if (service.expectedTokens.isEmpty()) return ServiceStatus.ACCESSIBLE
                val snippet = resp.body?.string()?.take(4096)?.lowercase().orEmpty()
                val matches = service.expectedTokens.any { snippet.contains(it.lowercase()) }
                if (matches) ServiceStatus.ACCESSIBLE else ServiceStatus.BLOCKED
            }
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

        val cmd = when (core) {
            CoreType.SING_BOX -> listOf(bin, "run", "-c", cfgFile.absolutePath)
            CoreType.XRAY -> listOf(bin, "run", "-c", cfgFile.absolutePath)
        }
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

    private fun verifyAntiDpiHttpWithClient(client: OkHttpClient): Int {
        // Strict Check 1: HTTPS Cloudflare trace verifying actual edge IP/location tokens
        val t0 = System.currentTimeMillis()
        try {
            val req = Request.Builder().url("https://cp.cloudflare.com/cdn-cgi/trace").build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 200) {
                    val body = resp.body?.string().orEmpty()
                    if (body.contains("ip=") && body.contains("loc=")) {
                        return (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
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
                    return (System.currentTimeMillis() - t1).toInt().coerceAtLeast(1)
                }
            }
        } catch (_: Exception) {}

        // Strict Check 3: Firefox captive portal string match
        val t2 = System.currentTimeMillis()
        try {
            val req = Request.Builder().url("http://detectportal.firefox.com/success.txt").build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 200 && resp.body?.string()?.trim() == "success") {
                    return (System.currentTimeMillis() - t2).toInt().coerceAtLeast(1)
                }
            }
        } catch (_: Exception) {}

        return -1
    }

    private fun measureDownloadKbpsWithClient(client: OkHttpClient): Double {
        return try {
            val req = Request.Builder()
                .url("https://speed.cloudflare.com/__down?bytes=200000")
                .build()
            val t0 = System.currentTimeMillis()
            val bytes = client.newCall(req).execute().use { it.body?.bytes()?.size ?: 0 }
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
                // Authenticated SOCKS5 requires native core; keep pure-JVM fallback unauthenticated
                return null
            }
        }
        return builder.build()
    }

    private fun socksClient(port: Int, timeoutSec: Long): OkHttpClient =
        OkHttpClient.Builder()
            .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port)))
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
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
            if (proc != null && !proc.isAlive) return false
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 100) }
                return true
            } catch (_: Exception) {
                Thread.sleep(35)
            }
        }
        return false
    }
}
