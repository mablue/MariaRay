package com.mariaray.shared.engine

import com.mariaray.shared.model.CoreType
import com.mariaray.shared.model.DesyncMode
import com.mariaray.shared.model.ParsedProxy
import com.mariaray.shared.model.RoutingMode
import com.mariaray.shared.model.SanctionedService
import com.mariaray.shared.model.ServiceStatus
import com.mariaray.shared.model.VerifiedProxyRecord
import com.mariaray.shared.parser.UnifiedConfigParser
import com.mariaray.shared.platform.PlatformKind
import com.mariaray.shared.platform.PlatformSupport
import com.mariaray.shared.probes.Probes
import com.mariaray.shared.stealth.JvmAntiDpiDesyncRelay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

data class DesktopCoreStatus(
    val singBoxPath: String?,
    val xrayPath: String?,
    val singBoxReady: Boolean,
    val xrayReady: Boolean,
    val osTag: String
)

data class DesktopProbeResult(
    val passed: Boolean,
    val pingMs: Int,
    val speedKbps: Double = 0.0,
    val exitCountry: String = "",
    val exitIp: String = "",
    val unlockedServicesJson: String = "{}"
)

/**
 * Cross-platform JVM core binary manager & runner for Windows, macOS, and Linux.
 * Automatically locates bundled binaries OR downloads official Xray-core & sing-box releases
 * for the host OS/architecture, tests proxy nodes via real SOCKS5 probes, and runs the active tunnel.
 */
class JvmDesktopCoreRunner(private val appDataDir: File) {
    private val binDir = File(appDataDir, "bin").apply { mkdirs() }
    private val workDir = File(appDataDir, "tmp").apply { mkdirs() }
    private val activeProcs = ConcurrentHashMap.newKeySet<Process>()
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile private var liveProcess: Process? = null
    @Volatile private var liveDesyncRelay: JvmAntiDpiDesyncRelay? = null
    @Volatile var lastTunnelError: String = ""
        private set
    private val coreLogs = java.util.concurrent.ConcurrentLinkedDeque<String>()

    fun getRecentCoreLogs(): List<String> = coreLogs.toList()

    private fun appendCoreLog(line: String) {
        val clean = line.trim()
        if (clean.isEmpty()) return
        coreLogs.addLast(clean.take(220))
        while (coreLogs.size > 60) coreLogs.pollFirst()
    }

    private fun exeExt(): String = if (PlatformSupport.kind == PlatformKind.WINDOWS) ".exe" else ""

    fun findSingBoxBinary(): File? = findBinary("sing-box${exeExt()}")
    fun findXrayBinary(): File? = findBinary("xray${exeExt()}")

    private fun findBinary(name: String): File? {
        val candidates = mutableListOf(File(binDir, name))
        System.getProperty("compose.application.resources.dir")?.let { resDir ->
            candidates += File(resDir, name)
            candidates += File(File(resDir, "bin"), name)
        }
        candidates += File(File(System.getProperty("user.dir"), "bin"), name)
        return candidates.firstOrNull { it.exists() && it.length() > 500_000L }?.also { f ->
            if (PlatformSupport.kind != PlatformKind.WINDOWS && !f.canExecute()) {
                runCatching { f.setExecutable(true, false) }
            }
        }
    }

    fun getCoreStatus(): DesktopCoreStatus {
        val sb = findSingBoxBinary()
        val xr = findXrayBinary()
        return DesktopCoreStatus(
            singBoxPath = sb?.absolutePath,
            xrayPath = xr?.absolutePath,
            singBoxReady = sb != null,
            xrayReady = xr != null,
            osTag = "${PlatformSupport.osName}/${PlatformSupport.archName}"
        )
    }

    suspend fun downloadMissingCores(onLog: (String) -> Unit): DesktopCoreStatus = withContext(Dispatchers.IO) {
        val kind = PlatformSupport.kind
        val isArm = PlatformSupport.archName.contains("arm") || PlatformSupport.archName.contains("aarch64")

        val xrayFile = File(binDir, "xray${exeExt()}")
        if (!xrayFile.exists() || xrayFile.length() < 500_000L) {
            val tag = resolveLatestTag("XTLS/Xray-core", "v25.3.6")
            val asset = when (kind) {
                PlatformKind.WINDOWS -> if (isArm) "Xray-windows-arm64-v8a.zip" else "Xray-windows-64.zip"
                PlatformKind.MACOS -> if (isArm) "Xray-macos-arm64-v8a.zip" else "Xray-macos-64.zip"
                else -> if (isArm) "Xray-linux-arm64-v8a.zip" else "Xray-linux-64.zip"
            }
            val url = "https://github.com/XTLS/Xray-core/releases/download/$tag/$asset"
            onLog("Downloading Xray-core ($tag / $asset)...")
            extractBinaryFromZip(url, "xray${exeExt()}", xrayFile)
            xrayFile.setExecutable(true, false)
        }

        val sbFile = File(binDir, "sing-box${exeExt()}")
        if (!sbFile.exists() || sbFile.length() < 500_000L) {
            val tag = resolveLatestTag("SagerNet/sing-box", "v1.11.4")
            val ver = tag.removePrefix("v")
            val targetName = "sing-box${exeExt()}"
            val arch = if (isArm) "arm64" else "amd64"
            if (kind == PlatformKind.WINDOWS) {
                val url = "https://github.com/SagerNet/sing-box/releases/download/$tag/sing-box-$ver-windows-$arch.zip"
                onLog("Downloading sing-box ($tag / windows-$arch)...")
                extractBinaryFromZip(url, targetName, sbFile)
            } else {
                val osPart = if (kind == PlatformKind.MACOS) "darwin" else "linux"
                val url = "https://github.com/SagerNet/sing-box/releases/download/$tag/sing-box-$ver-$osPart-$arch.tar.gz"
                onLog("Downloading sing-box ($tag / $osPart-$arch)...")
                extractBinaryFromTarGz(url, targetName, sbFile)
            }
            sbFile.setExecutable(true, false)
        }
        getCoreStatus()
    }

    fun tcpPreFlight(proxy: ParsedProxy, timeoutMs: Int = 1400): Int {
        val t0 = System.currentTimeMillis()
        return runCatching {
            if (proxy.transport.equals("quic", true) || proxy.transport.equals("udp", true)) {
                InetAddress.getByName(proxy.host)
                return@runCatching maxOf((System.currentTimeMillis() - t0).toInt(), 60)
            }
            Socket().use { it.connect(InetSocketAddress(proxy.host, proxy.port), timeoutMs) }
            (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
        }.getOrDefault(-1)
    }

    suspend fun verifyNodeWithCore(
        proxy: ParsedProxy,
        utlsFingerprint: String = "chrome",
        desyncMode: DesyncMode = DesyncMode.OFF,
        requiredServices: Set<String> = emptySet(),
        measureSpeed: Boolean = true
    ): DesktopProbeResult = withContext(Dispatchers.IO) {
        val core = selectCoreFor(proxy) ?: return@withContext DesktopProbeResult(false, -1)
        var relay: JvmAntiDpiDesyncRelay? = null
        val (dialHost, dialPort) = if (desyncMode != DesyncMode.OFF && UnifiedConfigParser.isTcpDesyncEligible(proxy)) {
            val r = JvmAntiDpiDesyncRelay(proxy.host, proxy.port, desyncMode)
            relay = r
            "127.0.0.1" to r.start()
        } else null to null

        val port = allocateFreePort() ?: run {
            runCatching { relay?.close() }
            return@withContext DesktopProbeResult(false, -1)
        }
        val cfg = File(workDir, "probe_${port}.json")
        val json = when (core) {
            CoreType.SING_BOX -> UnifiedConfigParser.toSingBoxConfig(
                proxy.rawUri, port, utlsFingerprint, RoutingMode.DIRECT_TEST, dialHost, dialPort, mixedMode = false
            )
            CoreType.XRAY -> UnifiedConfigParser.toXrayConfig(
                proxy.rawUri, port, utlsFingerprint, RoutingMode.DIRECT_TEST, dialHost, dialPort
            )
        } ?: run {
            runCatching { relay?.close() }
            return@withContext DesktopProbeResult(false, -1)
        }
        cfg.writeText(json)

        val proc = launchCoreProcess(core, cfg) ?: run {
            cfg.delete()
            runCatching { relay?.close() }
            return@withContext DesktopProbeResult(false, -1)
        }

        try {
            if (!waitLocalPort(port, 1800, proc)) return@withContext DesktopProbeResult(false, -1)
            val client = OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port)))
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .build()

            var bestPing = -1
            for ((url, expected) in Probes.HTTP.take(3)) {
                val t0 = System.currentTimeMillis()
                val ok = runCatching {
                    client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                        r.code == expected || (expected == 204 && r.code in 200..299)
                    }
                }.getOrDefault(false)
                if (ok) {
                    bestPing = (System.currentTimeMillis() - t0).toInt().coerceAtLeast(1)
                    break
                }
            }
            if (bestPing <= 0) return@withContext DesktopProbeResult(false, -1)

            var speedKbps = 0.0
            if (measureSpeed) {
                runCatching {
                    val t0 = System.currentTimeMillis()
                    client.newCall(Request.Builder().url("https://speed.cloudflare.com/__down?bytes=200000").build())
                        .execute().use { resp ->
                            if (resp.isSuccessful) {
                                val bodyStream = resp.body?.byteStream() ?: return@use
                                val buf = ByteArray(16 * 1024)
                                var total = 0
                                val maxBytes = 220_000
                                while (total < maxBytes && (System.currentTimeMillis() - t0) < 4_500L) {
                                    val n = bodyStream.read(buf, 0, minOf(buf.size, maxBytes - total))
                                    if (n <= 0) break
                                    total += n
                                }
                                val secs = ((System.currentTimeMillis() - t0).coerceAtLeast(40)) / 1000.0
                                speedKbps = (total * 8.0) / 1000.0 / secs
                            }
                        }
                }
            }

            val svcResults = checkServices(client, requiredServices)
            DesktopProbeResult(
                passed = true,
                pingMs = bestPing,
                speedKbps = speedKbps,
                exitCountry = svcResults.first,
                exitIp = svcResults.second,
                unlockedServicesJson = svcResults.third
            )
        } finally {
            runCatching { proc.destroyForcibly() }
            activeProcs.remove(proc)
            runCatching { relay?.close() }
            cfg.delete()
        }
    }

    fun startLiveTunnel(
        node: VerifiedProxyRecord,
        localPort: Int,
        routingMode: RoutingMode,
        utlsFingerprint: String,
        desyncMode: DesyncMode
    ): Boolean {
        stopLiveTunnel()
        val parsed = UnifiedConfigParser.parse(node.rawUri) ?: return false
        val core = selectCoreFor(parsed) ?: return false

        var relay: JvmAntiDpiDesyncRelay? = null
        val (dialHost, dialPort) = if (desyncMode != DesyncMode.OFF && UnifiedConfigParser.isTcpDesyncEligible(parsed)) {
            val r = JvmAntiDpiDesyncRelay(parsed.host, parsed.port, desyncMode)
            relay = r
            "127.0.0.1" to r.start()
        } else null to null

        val cfg = File(workDir, "live_tunnel.json")
        val json = when (core) {
            CoreType.SING_BOX -> UnifiedConfigParser.toSingBoxConfig(
                node.rawUri, localPort, utlsFingerprint, routingMode, dialHost, dialPort, mixedMode = true
            )
            CoreType.XRAY -> UnifiedConfigParser.toXrayConfig(
                node.rawUri, localPort, utlsFingerprint, routingMode, dialHost, dialPort, httpPort = localPort + 1
            )
        } ?: run {
            runCatching { relay?.close() }
            return false
        }
        cfg.writeText(json)

        val proc = launchCoreProcess(core, cfg, logOutput = true) ?: run {
            lastTunnelError = "Failed to launch ${core.label} binary"
            runCatching { relay?.close() }
            return false
        }
        if (!waitLocalPort(localPort, 2800, proc)) {
            val tail = coreLogs.toList().takeLast(2).joinToString(" | ").ifBlank { "port :$localPort did not open" }
            lastTunnelError = tail
            runCatching { proc.destroyForcibly() }
            activeProcs.remove(proc)
            runCatching { relay?.close() }
            return false
        }
        lastTunnelError = ""
        liveProcess = proc
        liveDesyncRelay = relay
        return true
    }

    fun stopLiveTunnel() {
        runCatching { liveProcess?.destroyForcibly() }
        liveProcess = null
        runCatching { liveDesyncRelay?.close() }
        liveDesyncRelay = null
    }

    fun stopAll() {
        stopLiveTunnel()
        activeProcs.toList().forEach { runCatching { it.destroyForcibly() } }
        activeProcs.clear()
    }

    private suspend fun checkServices(client: OkHttpClient, requiredIds: Set<String>): Triple<String, String, String> =
        coroutineScope {
            var country = ""
            var ip = ""
            runCatching {
                client.newCall(Request.Builder().url("https://www.cloudflare.com/cdn-cgi/trace").build()).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    txt.lines().forEach { line ->
                        if (line.startsWith("loc=")) country = line.substringAfter("loc=").trim()
                        if (line.startsWith("ip=")) ip = line.substringAfter("ip=").trim()
                    }
                }
            }

            val targetSvcs = if (requiredIds.isEmpty()) {
                listOf(SanctionedService.GEMINI, SanctionedService.AI_STUDIO, SanctionedService.ANTIGRAVITY, SanctionedService.OPENAI, SanctionedService.YOUTUBE)
            } else {
                SanctionedService.entries.filter { it.id in requiredIds }.take(6)
            }

            val map = ConcurrentHashMap<String, String>()
            targetSvcs.map { svc ->
                async(Dispatchers.IO) {
                    val ok = runCatching {
                        client.newCall(Request.Builder().url(svc.probeUrl).build()).execute().use { resp ->
                            resp.code in svc.acceptedCodes
                        }
                    }.getOrDefault(false)
                    map[svc.id] = if (ok) ServiceStatus.ACCESSIBLE.name else ServiceStatus.BLOCKED.name
                }
            }.awaitAll()

            val jsonStr = map.entries.joinToString(",", "{", "}") { "\"${it.key}\":\"${it.value}\"" }
            Triple(country, ip, jsonStr)
        }

    private fun selectCoreFor(proxy: ParsedProxy): CoreType? {
        val sb = findSingBoxBinary()
        val xr = findXrayBinary()
        return when {
            proxy.preferredCore == CoreType.XRAY && xr != null -> CoreType.XRAY
            sb != null -> CoreType.SING_BOX
            xr != null -> CoreType.XRAY
            else -> null
        }
    }

    private fun launchCoreProcess(core: CoreType, cfgFile: File, logOutput: Boolean = false): Process? {
        val bin = if (core == CoreType.SING_BOX) findSingBoxBinary() else findXrayBinary()
        if (bin == null) return null
        val cmd = listOf(bin.absolutePath, "run", "-c", cfgFile.absolutePath)
        return runCatching {
            ProcessBuilder(cmd).directory(workDir).redirectErrorStream(true).start().also { proc ->
                activeProcs.add(proc)
                // Always drain merged stdout/stderr so the OS pipe buffer (~64KB) never blocks sing-box/xray
                Thread({
                    runCatching {
                        proc.inputStream.bufferedReader().useLines { lines ->
                            lines.forEach { line ->
                                if (logOutput || line.contains("ERROR", true) || line.contains("FATAL", true)) {
                                    appendCoreLog("[${core.label}] $line")
                                }
                            }
                        }
                    }
                }, "mr-core-drain").apply {
                    isDaemon = true
                    start()
                }
            }
        }.getOrNull()
    }

    private fun allocateFreePort(): Int? = runCatching {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
    }.getOrNull()

    private fun waitLocalPort(port: Int, timeoutMs: Int, proc: Process): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive) return false
            val up = runCatching {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 180) }
                true
            }.getOrDefault(false)
            if (up) return true
            runCatching { Thread.sleep(60L) }
        }
        return false
    }

    private fun openFollowingRedirects(urlStr: String, followAll: Boolean = true): HttpURLConnection {
        var current = urlStr
        repeat(6) {
            val conn = (URI.create(current).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "MariaRay-Desktop/2.2")
            }
            val code = conn.responseCode
            if (!followAll && code in 300..399) return conn
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location") ?: return conn
                conn.disconnect()
                current = URI.create(current).resolve(loc).toString()
            } else return conn
        }
        error("Too many redirects")
    }

    private fun resolveLatestTag(repo: String, fallback: String): String = runCatching {
        val conn = openFollowingRedirects("https://github.com/$repo/releases/latest", followAll = false)
        val loc = conn.getHeaderField("Location").orEmpty()
        conn.disconnect()
        loc.substringAfterLast("/tag/", "").trim().ifBlank { fallback }
    }.getOrDefault(fallback)

    private fun extractBinaryFromZip(url: String, targetFileName: String, outFile: File) {
        val conn = openFollowingRedirects(url)
        if (conn.responseCode !in 200..299) {
            conn.disconnect()
            error("HTTP ${conn.responseCode} downloading $url")
        }
        var found = false
        ZipInputStream(conn.inputStream.buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory && entry.name.substringAfterLast('/') == targetFileName) {
                    val tmp = File(outFile.parentFile, "${outFile.name}.tmp")
                    tmp.outputStream().buffered().use { out -> zis.copyTo(out) }
                    if (!tmp.renameTo(outFile)) {
                        tmp.copyTo(outFile, overwrite = true)
                        tmp.delete()
                    }
                    found = true
                    break
                }
            }
        }
        conn.disconnect()
        require(found) { "$targetFileName not found in $url" }
    }

    private fun extractBinaryFromTarGz(url: String, targetFileName: String, outFile: File) {
        val conn = openFollowingRedirects(url)
        if (conn.responseCode !in 200..299) {
            conn.disconnect()
            error("HTTP ${conn.responseCode} downloading $url")
        }
        var found = false
        GZIPInputStream(conn.inputStream.buffered()).use { gzis ->
            val header = ByteArray(512)
            while (true) {
                var readTotal = 0
                while (readTotal < 512) {
                    val r = gzis.read(header, readTotal, 512 - readTotal)
                    if (r <= 0) break
                    readTotal += r
                }
                if (readTotal < 512 || header.all { it == 0.toByte() }) break
                val name = String(header, 0, 100, Charsets.US_ASCII).trim('\u0000', ' ')
                val sizeStr = String(header, 124, 12, Charsets.US_ASCII).trim('\u0000', ' ')
                val size = sizeStr.toLongOrNull(8) ?: 0L
                val typeFlag = header[156].toInt().toChar()
                if ((typeFlag == '0' || typeFlag == '\u0000') && name.substringAfterLast('/') == targetFileName && size > 500_000L) {
                    val tmp = File(outFile.parentFile, "${outFile.name}.tmp")
                    tmp.outputStream().buffered().use { out ->
                        val buf = ByteArray(16 * 1024)
                        var rem = size
                        while (rem > 0) {
                            val r = gzis.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                            if (r <= 0) break
                            out.write(buf, 0, r)
                            rem -= r
                        }
                    }
                    if (!tmp.renameTo(outFile)) {
                        tmp.copyTo(outFile, overwrite = true)
                        tmp.delete()
                    }
                    found = true
                    break
                } else if (size > 0) {
                    var rem = ((size + 511) / 512) * 512
                    val skip = ByteArray(8192)
                    while (rem > 0) {
                        val r = gzis.read(skip, 0, minOf(skip.size.toLong(), rem).toInt())
                        if (r <= 0) break
                        rem -= r
                    }
                }
            }
        }
        conn.disconnect()
        require(found) { "$targetFileName not found in $url" }
    }
}
