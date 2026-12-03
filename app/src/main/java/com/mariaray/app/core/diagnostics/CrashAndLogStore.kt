package com.mariaray.app.core.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.util.Log
import androidx.core.content.ContextCompat
import com.mariaray.app.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DiagnosticsSummary(
    val crashCount: Int = 0,
    val logLineCount: Int = 0,
    val searchEventCount: Int = 0,
    val savedReportCount: Int = 0,
    val lastSavedPath: String = "",
    val deviceSummary: String = ""
)

object CrashAndLogStore {
    private const val MAX_LOG_BYTES = 256 * 1024L
    private val lock = Any()
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val fileFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    @Volatile private var appContext: Context? = null
    @Volatile private var installed = false

    fun installCrashHandler(context: Context) {
        appContext = context.applicationContext
        if (installed) return
        installed = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                recordCrash(context.applicationContext, thread.name, throwable)
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    private fun diagDir(context: Context): File =
        File(context.filesDir, "diagnostics").apply { mkdirs() }

    private fun crashesFile(context: Context): File = File(diagDir(context), "crashes.log")
    private fun eventsFile(context: Context): File = File(diagDir(context), "events_and_search.log")
    private fun savedDir(context: Context): File = File(diagDir(context), "saved_bundles").apply { mkdirs() }

    fun recordCrash(context: Context, threadName: String, throwable: Throwable) {
        synchronized(lock) {
            val ts = dateFmt.format(Date())
            val entry = buildString {
                appendLine("=== CRASH @ $ts ===")
                appendLine("Thread: $threadName")
                appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine(Log.getStackTraceString(throwable))
                appendLine()
            }
            appendCapped(crashesFile(context), entry)
        }
    }

    fun recordEvent(category: String, message: String, throwable: Throwable? = null) {
        val ctx = appContext ?: return
        synchronized(lock) {
            val ts = dateFmt.format(Date())
            val line = buildString {
                append("[$ts] [$category] $message")
                if (throwable != null) {
                    append(" | ${throwable.javaClass.simpleName}: ${throwable.message}")
                    append("\n").append(Log.getStackTraceString(throwable).lineSequence().take(8).joinToString("\n"))
                }
                append('\n')
            }
            appendCapped(eventsFile(ctx), line)
        }
    }

    fun recordSearch(
        source: String,
        query: String,
        status: String,
        resultCount: Int,
        elapsedMs: Long,
        detail: String = ""
    ) {
        val q = query.ifBlank { "(defaults)" }
        val extra = if (detail.isNotBlank()) " — $detail" else ""
        recordEvent("SEARCH/$source", "q='$q' status=$status count=$resultCount (${elapsedMs}ms)$extra")
    }

    private fun appendCapped(file: File, text: String) {
        runCatching {
            if (file.exists() && file.length() > MAX_LOG_BYTES) {
                val tail = file.readText().takeLast((MAX_LOG_BYTES / 2).toInt())
                file.writeText("--- truncated older logs ---\n$tail")
            }
            file.appendText(text)
        }
    }

    fun getSummary(context: Context): DiagnosticsSummary {
        synchronized(lock) {
            val crashText = crashesFile(context).takeIf { it.exists() }?.readText().orEmpty()
            val crashCount = Regex("=== CRASH @").findAll(crashText).count()
            val eventLines = eventsFile(context).takeIf { it.exists() }?.readLines().orEmpty()
            val searchCount = eventLines.count { it.contains("[SEARCH/") }
            val savedFiles = savedDir(context).listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
            val dev = "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
            return DiagnosticsSummary(
                crashCount = crashCount,
                logLineCount = eventLines.size,
                searchEventCount = searchCount,
                savedReportCount = savedFiles.size,
                lastSavedPath = savedFiles.firstOrNull()?.absolutePath.orEmpty(),
                deviceSummary = dev
            )
        }
    }

    fun buildDeviceInfoText(context: Context): String {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalRamMb = memInfo.totalMem / (1024 * 1024)
        val availRamMb = memInfo.availMem / (1024 * 1024)

        val stat = StatFs(Environment.getDataDirectory().path)
        val availDiskMb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024 * 1024)

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val netCaps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val transports = buildList {
            if (netCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("Wi-Fi")
            if (netCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("Cellular")
            if (netCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) add("VPN")
            if (netCaps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("Ethernet")
        }.ifEmpty { listOf("None/Unknown") }

        val vpnPrepared = VpnService.prepare(context) == null
        val notifGranted = if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else true

        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val nativeLibs = nativeDir.listFiles()?.joinToString(", ") { "${it.name} (${it.length() / 1024}KB)" }
            ?.ifBlank { "(none)" } ?: "(none)"

        return buildString {
            appendLine("── Device & Environment Info ──")
            appendLine("App: ${BuildConfig.APPLICATION_ID} v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.BRAND} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), Patch: ${Build.VERSION.SECURITY_PATCH}")
            appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            appendLine("Memory: ${availRamMb}MB free / ${totalRamMb}MB total | Disk free: ${availDiskMb}MB")
            appendLine("Network: ${transports.joinToString("+")} | VPN Prepared: $vpnPrepared | Notifications: $notifGranted")
            appendLine("Native Libs (${nativeDir.absolutePath}): $nativeLibs")
        }
    }

    fun readRecentEventLines(context: Context, maxLines: Int = 120): List<String> =
        synchronized(lock) {
            eventsFile(context).takeIf { it.exists() }?.readLines()?.takeLast(maxLines).orEmpty()
        }

    fun buildFullBundleText(context: Context, latestSelfTest: String): String {
        synchronized(lock) {
            val crashes = crashesFile(context).takeIf { it.exists() }?.readText()?.trim().orEmpty()
                .ifBlank { "(No previous crashes recorded)" }
            val events = eventsFile(context).takeIf { it.exists() }?.readLines()?.takeLast(250)?.joinToString("\n").orEmpty()
                .ifBlank { "(No bug/search events recorded yet)" }

            return buildString {
                appendLine("════════════════════════════════════════")
                appendLine("MariaRay Full Bug, Crash & Self-Test Report")
                appendLine("Generated: ${dateFmt.format(Date())}")
                appendLine("════════════════════════════════════════")
                appendLine()
                appendLine(buildDeviceInfoText(context).trimEnd())
                appendLine()
                if (latestSelfTest.isNotBlank()) {
                    appendLine("── Latest Options & Functionality Self-Test ──")
                    appendLine(latestSelfTest.trimEnd())
                    appendLine()
                }
                appendLine("── Recorded Crash Reports ──")
                appendLine(crashes)
                appendLine()
                appendLine("── Search Process & Bug/Runtime Logs (Last 250) ──")
                appendLine(events)
            }
        }
    }

    fun saveFullBundleToAppStorage(context: Context, latestSelfTest: String): File {
        synchronized(lock) {
            val content = buildFullBundleText(context, latestSelfTest)
            val file = File(savedDir(context), "mariaray_report_${fileFmt.format(Date())}.txt")
            file.writeText(content)
            return file
        }
    }

    fun buildLiveDeveloperBrief(
        context: Context,
        progress: com.mariaray.app.data.model.PipelineProgress,
        settings: com.mariaray.app.data.local.UserSettings,
        coreCaps: com.mariaray.app.core.engine.CoreCapabilities,
        proxies: List<com.mariaray.app.data.local.ProxyNodeEntity>,
        sources: List<com.mariaray.app.data.local.SubscriptionSourceEntity>,
        latestSelfTest: String
    ): String {
        synchronized(lock) {
            val crashes = crashesFile(context).takeIf { it.exists() }?.readText()?.trim().orEmpty()
            val crashCount = Regex("=== CRASH @").findAll(crashes).count()
            val events = eventsFile(context).takeIf { it.exists() }?.readLines().orEmpty()
            val tailEvents = events.takeLast(80).joinToString("\n").ifBlank { "(no live events yet)" }

            val nativeDir = File(context.applicationInfo.nativeLibraryDir)
            val sbFile = File(nativeDir, "libsingbox.so")
            val xrFile = File(nativeDir, "libxray.so")

            val verified = proxies.filter { it.isVerified }
            val byProto = proxies.groupingBy { it.protocol }.eachCount()
            val unlockedSummary = com.mariaray.app.data.model.SanctionedService.entries.joinToString(", ") { svc ->
                val cnt = verified.count { it.serviceMap()[svc] == com.mariaray.app.data.model.ServiceStatus.ACCESSIBLE }
                "${svc.shortBadge}:$cnt"
            }

            // Actionable findings for generating next app versions
            val findings = buildList {
                if (!sbFile.exists() && !xrFile.exists()) {
                    add("[WARN] Neither libsingbox.so nor libxray.so is bundled in nativeLibraryDir (CI build or jniLibs needed for full TUN & HTTP/speed stages).")
                } else {
                    if (sbFile.exists() && !sbFile.canExecute()) add("[WARN] libsingbox.so exists but canExecute=false")
                    if (xrFile.exists() && !xrFile.canExecute()) add("[WARN] libxray.so exists but canExecute=false")
                }
                if (VpnService.prepare(context) != null) {
                    add("[INFO] Android VPN permission not yet granted by user.")
                }
                if (crashCount > 0) {
                    add("[ALERT] $crashCount previous uncaught crash(es) recorded in crashes.log.")
                }
                val errLines = events.filter { it.contains("HTTP_403") || it.contains("HTTP_429") || it.contains("ERR") || it.contains("_FAIL") }
                if (errLines.isNotEmpty()) {
                    add("[WARN] ${errLines.size} search/network/filter warning(s) logged (last: ${errLines.last().take(110)}).")
                }
                if (verified.isEmpty() && proxies.isEmpty()) {
                    add("[INFO] No proxies cached yet; run 1-Tap Connect or Self-Test.")
                } else if (verified.isEmpty() && proxies.isNotEmpty()) {
                    add("[INFO] ${proxies.size} TCP-alive node(s) cached (HTTP/Speed verification requires native cores or direct SOCKS/HTTP nodes).")
                }
            }.ifEmpty { listOf("[OK] No blockers detected; all active subsystems healthy.") }

            return buildString {
                appendLine("╔══════════════════════════════════════════╗")
                appendLine("║   MariaRay Live Debug & Version Brief    ║")
                appendLine("╚══════════════════════════════════════════╝")
                appendLine("Timestamp: ${dateFmt.format(Date())}")
                appendLine()
                appendLine("── Actionable Findings (For Next Version) ──")
                findings.forEach { appendLine(it) }
                appendLine()
                appendLine("── Live Pipeline & VPN State ──")
                appendLine("Stage: ${progress.stage.name} (${progress.current}/${progress.total}) — ${progress.message}")
                appendLine("Stats: harvested=${progress.stageStats.harvested}, tcp=${progress.stageStats.tcpPassed}, http=${progress.stageStats.httpPassed}, speed=${progress.stageStats.speedPassed}, svc=${progress.stageStats.serviceChecked}")
                appendLine("Active Node: ${progress.activeNodeName ?: "None"} (id=${progress.activeNodeId ?: "-"})")
                appendLine("Active DNA: ${progress.activeDnaSummary.ifBlank { "Standard" }}")
                appendLine("Throughput: DL=${progress.downloadBps / 1024} KB/s | UL=${progress.uploadBps / 1024} KB/s")
                appendLine()
                appendLine(buildDeviceInfoText(context).trimEnd())
                appendLine()
                appendLine("── Native Core Binaries ──")
                appendLine("sing-box: exists=${sbFile.exists()}, exec=${sbFile.canExecute()}, size=${sbFile.length()}B, ver=${coreCaps.singBoxVersion}")
                appendLine("xray: exists=${xrFile.exists()}, exec=${xrFile.canExecute()}, size=${xrFile.length()}B, ver=${coreCaps.xrayVersion}")
                appendLine()
                appendLine("── Proxies, Services & Sources Snapshot ──")
                appendLine("Total Cached: ${proxies.size} | HTTP-Verified: ${verified.size} | TCP-Alive: ${proxies.count { it.pingMs > 0 }} | Favorites: ${proxies.count { it.isFavorite }}")
                appendLine("By Protocol: $byProto")
                appendLine("Service Unlocks: $unlockedSummary")
                appendLine("Sources: ${sources.count { it.enabled }}/${sources.size} enabled")
                appendLine()
                appendLine("── Active User Options ──")
                appendLine("routing=${settings.routingMode.name}, uTLS=${settings.utlsFingerprint}, tcpConc=${settings.tcpConcurrency}, probeConc=${settings.probeConcurrency}")
                appendLine("polyMorph: antiDpi=${settings.antiDpiDesyncEnabled}, skin=${settings.preferredSkin.name}, autoEvolve=${settings.autoEvolveEnabled}, stealthDisc=${settings.stealthDiscoveryEnabled}, pinnedDesync=${settings.pinnedDesyncMode?.name ?: "AUTO"}")
                appendLine("requiredServices=${settings.requiredServices}, bypassApps=${settings.bypassApps.size}, github=${settings.githubUser.ifBlank { "none" }}")
                appendLine()
                if (latestSelfTest.isNotBlank()) {
                    appendLine("── Latest Self-Test Results ──")
                    appendLine(latestSelfTest.trimEnd())
                    appendLine()
                }
                appendLine("── Crash History ($crashCount) ──")
                appendLine(crashes.ifBlank { "(none)" })
                appendLine()
                appendLine("── Live Search, Filter & Bug Tail (${events.size} total) ──")
                appendLine(tailEvents)
            }
        }
    }

    fun clearAllLogs(context: Context) {
        synchronized(lock) {
            runCatching { crashesFile(context).delete() }
            runCatching { eventsFile(context).delete() }
            runCatching { savedDir(context).listFiles()?.forEach { it.delete() } }
        }
    }
}
