package com.mariaray.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process as AndroidProcess
import androidx.core.app.NotificationCompat
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.engine.FastFilterEngine
import com.mariaray.app.core.engine.HevTunnelBridge
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.core.stealth.AntiDpiDesyncRelay
import com.mariaray.app.core.stealth.AutoEvolveManager
import com.mariaray.app.core.stealth.FreedomBridgeTunnelClient
import com.mariaray.app.data.local.MariaDatabase
import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.data.local.UserPreferencesRepository
import com.mariaray.app.data.local.UserSettings
import com.mariaray.app.data.model.ChameleonSkin
import com.mariaray.app.data.model.ConnectionStage
import com.mariaray.app.data.model.CoreType
import com.mariaray.app.data.model.DesyncMode
import com.mariaray.app.data.model.PipelineProgress
import com.mariaray.app.data.model.ProtocolDna
import com.mariaray.app.data.model.RoutingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class MariaVpnService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pipelineJob: Job? = null
    private var telemetryJob: Job? = null
    private var filterEngine: FastFilterEngine? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private var activeCoreProcess: Process? = null
    private var activeDesyncRelay: AntiDpiDesyncRelay? = null
    private var activeBridgeClient: FreedomBridgeTunnelClient? = null
    private var currentNodeId: String? = null
    private var currentBridgeId: String? = null
    private var currentDna: ProtocolDna? = null

    @Volatile
    private var hevTunnelActive: Boolean = false

    private val channelId = "mariaray_vpn_tunnel"
    private val notifId = 2001

    companion object {
        const val ACTION_AUTO_CONNECT = "com.mariaray.app.vpn.AUTO_CONNECT"
        const val ACTION_CONNECT_NODE = "com.mariaray.app.vpn.CONNECT_NODE"
        const val ACTION_CONNECT_BRIDGE = "com.mariaray.app.vpn.CONNECT_BRIDGE"
        const val ACTION_MUTATE_NOW = "com.mariaray.app.vpn.MUTATE_NOW"
        const val ACTION_DISCONNECT = "com.mariaray.app.vpn.DISCONNECT"
        const val EXTRA_NODE_ID = "node_id"
        const val EXTRA_BRIDGE_ID = "bridge_id"

        @Volatile
        var activeSocksPortForBridge: Int = 0
            private set

        private val _progress = MutableStateFlow(PipelineProgress())
        val progress: StateFlow<PipelineProgress> = _progress.asStateFlow()
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(channelId, "MariaRay VPN", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
    }

    private fun goForeground(title: String, body: String) {
        val notif = buildNotification(title, body)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(notifId, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(notifId, notif)
        }
    }

    private fun buildNotification(title: String, body: String): Notification {
        val stopIntent = Intent(this, MariaVpnService::class.java).apply { action = ACTION_DISCONNECT }
        val stopPi = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPi = PendingIntent.getActivity(
            this, 1, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val b = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPi)
            .addAction(0, "Disconnect", stopPi)

        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return b.build()
    }

    private fun updateNotification(title: String, body: String) {
        runCatching {
            getSystemService(NotificationManager::class.java).notify(notifId, buildNotification(title, body))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                disconnectAll()
                return START_NOT_STICKY
            }
            ACTION_CONNECT_NODE -> {
                val nodeId = intent.getStringExtra(EXTRA_NODE_ID)
                goForeground("MariaRay", "Starting PolyMorph tunnel...")
                startConnectSpecific(nodeId, forceMutate = false)
            }
            ACTION_CONNECT_BRIDGE -> {
                val bridgeId = intent.getStringExtra(EXTRA_BRIDGE_ID)
                goForeground("MariaRay", "Connecting Freedom Bridge...")
                startConnectBridge(bridgeId)
            }
            ACTION_MUTATE_NOW -> {
                goForeground("MariaRay", "Mutating protocol DNA...")
                when {
                    currentBridgeId != null -> startConnectBridge(currentBridgeId, forceRotate = true)
                    currentNodeId != null -> startConnectSpecific(currentNodeId, forceMutate = true)
                    else -> startAutoConnectPipeline(forceMutate = true)
                }
            }
            else -> {
                goForeground("MariaRay", "Auto-discovering fastest proxy...")
                startAutoConnectPipeline(forceMutate = false)
            }
        }
        return START_NOT_STICKY
    }

    private fun startAutoConnectPipeline(forceMutate: Boolean = false) {
        pipelineJob?.cancel()
        tearDownTunnelOnly()
        currentBridgeId = null
        val engine = FastFilterEngine(this).also { filterEngine = it }

        pipelineJob = scope.launch {
            try {
                val prefs = UserPreferencesRepository(this@MariaVpnService).settings.first()
                val verified = engine.runFullPipeline(prefs) { state ->
                    _progress.value = state
                    updateNotification("MariaRay • ${state.stage.label}", state.message)
                }

                val best = verified.firstOrNull()
                if (best == null) {
                    _progress.value = _progress.value.copy(
                        stage = ConnectionStage.ERROR,
                        message = "No reachable proxy passed verification."
                    )
                    stopForegroundAndSelf()
                    return@launch
                }

                connectNodeInternal(best, prefs, forceMutate)
            } catch (_: CancellationException) {
                _progress.value = PipelineProgress(stage = ConnectionStage.IDLE, message = "Disconnected")
                stopForegroundAndSelf()
            } catch (e: Exception) {
                CrashAndLogStore.recordEvent("VPN", "Auto-connect error", e)
                _progress.value = PipelineProgress(
                    stage = ConnectionStage.ERROR,
                    message = e.message ?: "Connection failed"
                )
                stopForegroundAndSelf()
            }
        }
    }

    private fun startConnectSpecific(nodeId: String?, forceMutate: Boolean = false) {
        if (nodeId.isNullOrBlank()) {
            startAutoConnectPipeline(forceMutate)
            return
        }
        pipelineJob?.cancel()
        tearDownTunnelOnly()
        currentBridgeId = null
        pipelineJob = scope.launch {
            try {
                val prefs = UserPreferencesRepository(this@MariaVpnService).settings.first()
                val node = MariaDatabase.get(this@MariaVpnService).proxyDao().getById(nodeId)
                if (node == null) {
                    CrashAndLogStore.recordEvent("VPN", "Node not found: $nodeId")
                    _progress.value = PipelineProgress(
                        stage = ConnectionStage.ERROR,
                        message = "Selected proxy no longer exists"
                    )
                    stopForegroundAndSelf()
                    return@launch
                }
                connectNodeInternal(node, prefs, forceMutate)
            } catch (_: CancellationException) {
                _progress.value = PipelineProgress(stage = ConnectionStage.IDLE, message = "Disconnected")
                stopForegroundAndSelf()
            } catch (e: Exception) {
                CrashAndLogStore.recordEvent("VPN", "Connect node error", e)
                _progress.value = PipelineProgress(
                    stage = ConnectionStage.ERROR,
                    message = e.message ?: "Failed to connect node"
                )
                stopForegroundAndSelf()
            }
        }
    }

    private suspend fun connectNodeInternal(
        node: ProxyNodeEntity,
        prefs: UserSettings,
        forceMutate: Boolean
    ) {
        val autoEvolve = AutoEvolveManager(this)
        val dna = autoEvolve.selectDna(prefs, forceMutate = forceMutate)
        currentDna = dna
        currentNodeId = node.fingerprint
        currentBridgeId = null

        val dnaSummary = "${dna.skin.badge}•${dna.desyncMode.shortCode}(${dna.splitOffsetBytes}B) [${dna.ispKey}]"

        _progress.value = _progress.value.copy(
            stage = ConnectionStage.CONNECTING,
            activeNodeId = node.fingerprint,
            activeNodeName = node.remark,
            activeDnaSummary = dnaSummary,
            message = "Connecting ${node.protocol} (${node.remark})..."
        )

        val singBoxBin = File(applicationInfo.nativeLibraryDir, "libsingbox.so").takeIf { it.exists() && it.length() > 0L }
        val xrayBin = File(applicationInfo.nativeLibraryDir, "libxray.so").takeIf { it.exists() && it.length() > 0L }

        val (chosenCore, coreBin) = when {
            node.coreEnum() == CoreType.XRAY && xrayBin != null -> CoreType.XRAY to xrayBin
            singBoxBin != null -> CoreType.SING_BOX to singBoxBin
            xrayBin != null -> CoreType.XRAY to xrayBin
            else -> {
                val errMsg = "Native proxy cores missing in ${applicationInfo.nativeLibraryDir}"
                CrashAndLogStore.recordEvent("VPN", errMsg)
                _progress.value = PipelineProgress(stage = ConnectionStage.ERROR, message = errMsg)
                stopForegroundAndSelf()
                return
            }
        }

        if (prefs.routingMode == RoutingMode.DIRECT_TEST) {
            val statusMsg = "Verified ${node.protocol} (${node.pingMs}ms) • Direct Test Mode (no TUN)"
            CrashAndLogStore.recordEvent("VPN", "$statusMsg [$dnaSummary]")
            autoEvolve.reportOutcome(dna, success = true, latencyMs = node.pingMs.coerceAtLeast(10))
            _progress.value = _progress.value.copy(
                stage = ConnectionStage.CONNECTED,
                activeNodeId = node.fingerprint,
                activeNodeName = node.remark,
                activeDnaSummary = dnaSummary,
                connectedSinceMs = System.currentTimeMillis(),
                message = statusMsg
            )
            updateNotification("MariaRay Direct", "${node.remark} (${node.pingMs}ms)")
            startTrafficMonitor()
            return
        }

        // Start in-process TCP/TLS Anti-DPI Desync Shield if eligible
        val parsed = UnifiedConfigParser.parse(node.rawUri)
        val (dialHost, dialPort) = if (
            prefs.antiDpiDesyncEnabled &&
            parsed != null &&
            dna.desyncMode != DesyncMode.OFF &&
            UnifiedConfigParser.isTcpDesyncEligible(parsed)
        ) {
            val relay = AntiDpiDesyncRelay(
                remoteHost = parsed.host,
                remotePort = parsed.port,
                mode = dna.desyncMode,
                splitOffsetBytes = dna.splitOffsetBytes,
                jitterMs = dna.jitterMs,
                protectSocket = { protect(it) },
                onDpiResetDetected = {
                    scope.launch {
                        AutoEvolveManager(this@MariaVpnService).reportOutcome(
                            dna, success = false, latencyMs = 5000, wasDpiReset = true
                        )
                    }
                }
            )
            activeDesyncRelay = relay
            "127.0.0.1" to relay.start()
        } else {
            null to null
        }

        val socksPort = allocateFreePort() ?: 10808
        val coreConfigJson = when (chosenCore) {
            CoreType.SING_BOX -> UnifiedConfigParser.toSingBoxSocksConfig(
                link = node.rawUri,
                socksPort = socksPort,
                defaultFingerprint = prefs.utlsFingerprint,
                routingMode = prefs.routingMode,
                overrideHost = dialHost,
                overridePort = dialPort
            )
            CoreType.XRAY -> UnifiedConfigParser.toXrayConfig(
                link = node.rawUri,
                socksPort = socksPort,
                defaultFingerprint = prefs.utlsFingerprint,
                routingMode = prefs.routingMode,
                overrideHost = dialHost,
                overridePort = dialPort
            )
        } ?: run {
            tearDownTunnelOnly()
            _progress.value = PipelineProgress(
                stage = ConnectionStage.ERROR,
                message = "Unsupported protocol config (${node.protocol})"
            )
            stopForegroundAndSelf()
            return
        }

        val builder = Builder()
            .setSession("MariaRay • ${node.remark}")
            .setMtu(1500)
            .addAddress("172.19.0.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")
            .addDnsServer("8.8.8.8")

        runCatching { builder.addDisallowedApplication(packageName) }
        prefs.bypassApps.forEach { pkg ->
            runCatching { builder.addDisallowedApplication(pkg) }
        }

        val pfd = builder.establish() ?: run {
            tearDownTunnelOnly()
            _progress.value = PipelineProgress(
                stage = ConnectionStage.ERROR,
                message = "VPN permission required or interface busy"
            )
            stopForegroundAndSelf()
            return
        }
        tunInterface = pfd

        val cfgFile = File(cacheDir, "active_core.json")
        val logFile = File(cacheDir, "active_core.log")
        cfgFile.writeText(coreConfigJson)

        val proc = try {
            ProcessBuilder(coreBin.absolutePath, "run", "-c", cfgFile.absolutePath)
                .redirectErrorStream(true)
                .redirectOutput(logFile)
                .start()
        } catch (e: Exception) {
            CrashAndLogStore.recordEvent("VPN", "Failed launching ${coreBin.name}", e)
            tearDownTunnelOnly()
            _progress.value = PipelineProgress(
                stage = ConnectionStage.ERROR,
                message = "Core launch failed: ${e.message}"
            )
            stopForegroundAndSelf()
            return
        }
        activeCoreProcess = proc

        if (!waitLocalPort(socksPort, 2200)) {
            val tailLog = runCatching { logFile.readText().takeLast(320).trim() }.getOrDefault("")
            CrashAndLogStore.recordEvent("VPN", "${chosenCore.label} did not open SOCKS5 :$socksPort | $tailLog")
            autoEvolve.reportOutcome(dna, success = false, latencyMs = 4500, wasDpiReset = false)
            tearDownTunnelOnly()
            _progress.value = PipelineProgress(
                stage = ConnectionStage.ERROR,
                message = "${chosenCore.label} startup failed on :$socksPort"
            )
            stopForegroundAndSelf()
            return
        }

        activeSocksPortForBridge = socksPort

        val hevCfgFile = File(cacheDir, "hev_tunnel.yml")
        hevCfgFile.writeText(
            """
            tunnel:
              name: tun0
              mtu: 1500
              multi-queue: false
              ipv4: 172.19.0.1
            socks5:
              port: $socksPort
              address: 127.0.0.1
              udp: 'udp'
            misc:
              task-stack-size: 81920
              log-level: warn
            """.trimIndent()
        )

        try {
            HevTunnelBridge.startService(hevCfgFile.absolutePath, pfd.fd)
            hevTunnelActive = true
        } catch (t: Throwable) {
            CrashAndLogStore.recordEvent("VPN", "hev-socks5-tunnel JNI start error", t)
            tearDownTunnelOnly()
            _progress.value = PipelineProgress(
                stage = ConnectionStage.ERROR,
                message = "TUN bridge error: ${t.message}"
            )
            stopForegroundAndSelf()
            return
        }

        autoEvolve.reportOutcome(dna, success = true, latencyMs = node.pingMs.coerceAtLeast(10))
        val speedSuffix = if (node.speedKbps > 0.5) " • ${String.format("%.0f", node.speedKbps)} KB/s" else ""
        CrashAndLogStore.recordEvent("VPN", "TUN active via ${chosenCore.label} (:$socksPort) -> ${node.remark} | $dnaSummary")
        _progress.value = _progress.value.copy(
            stage = ConnectionStage.CONNECTED,
            activeNodeId = node.fingerprint,
            activeNodeName = node.remark,
            activeDnaSummary = dnaSummary,
            connectedSinceMs = System.currentTimeMillis(),
            message = "${chosenCore.label} TUN • ${node.protocol} • ${node.pingMs}ms$speedSuffix"
        )
        updateNotification("MariaRay Connected", "${node.remark} • $dnaSummary")
        startTrafficMonitor()
    }

    private fun startConnectBridge(bridgeId: String?, forceRotate: Boolean = false) {
        if (bridgeId.isNullOrBlank()) {
            stopForegroundAndSelf()
            return
        }
        pipelineJob?.cancel()
        tearDownTunnelOnly()
        currentNodeId = null
        currentBridgeId = bridgeId

        pipelineJob = scope.launch {
            try {
                val prefs = UserPreferencesRepository(this@MariaVpnService).settings.first()
                val bridge = MariaDatabase.get(this@MariaVpnService).polymorphDao().getBridgeById(bridgeId)
                if (bridge == null) {
                    _progress.value = PipelineProgress(stage = ConnectionStage.ERROR, message = "Freedom Bridge profile not found")
                    stopForegroundAndSelf()
                    return@launch
                }

                val ep = bridge.endpoint
                val lastColon = ep.lastIndexOf(':')
                val host = if (lastColon > 0) ep.substring(0, lastColon).removeSurrounding("[", "]") else ep
                val port = if (lastColon > 0) ep.substring(lastColon + 1).toIntOrNull() ?: 5858 else 5858

                val baseSkin = runCatching { ChameleonSkin.valueOf(bridge.skin) }.getOrDefault(ChameleonSkin.AUTO_ROTATE)
                val chosenSkin = if (forceRotate || baseSkin == ChameleonSkin.AUTO_ROTATE) {
                    val pool = ChameleonSkin.concreteSkins()
                    pool[(System.currentTimeMillis().toInt() and 0x7FFFFFFF) % pool.size]
                } else baseSkin

                val client = FreedomBridgeTunnelClient(
                    remoteHost = host,
                    remotePort = port,
                    secretB64 = bridge.secretB64,
                    skinProvider = { chosenSkin },
                    protectSocket = { protect(it) }
                )
                activeBridgeClient = client
                val socksPort = client.start()
                activeSocksPortForBridge = socksPort

                val builder = Builder()
                    .setSession("MariaRay Bridge • ${bridge.alias}")
                    .setMtu(1500)
                    .addAddress("172.19.0.1", 30)
                    .addRoute("0.0.0.0", 0)
                    .addDnsServer("1.1.1.1")
                    .addDnsServer("8.8.8.8")
                runCatching { builder.addDisallowedApplication(packageName) }
                prefs.bypassApps.forEach { pkg -> runCatching { builder.addDisallowedApplication(pkg) } }

                val pfd = builder.establish() ?: run {
                    tearDownTunnelOnly()
                    _progress.value = PipelineProgress(stage = ConnectionStage.ERROR, message = "VPN permission denied")
                    stopForegroundAndSelf()
                    return@launch
                }
                tunInterface = pfd

                val hevCfgFile = File(cacheDir, "hev_tunnel.yml")
                hevCfgFile.writeText(
                    """
                    tunnel:
                      name: tun0
                      mtu: 1500
                      multi-queue: false
                      ipv4: 172.19.0.1
                    socks5:
                      port: $socksPort
                      address: 127.0.0.1
                      udp: 'udp'
                    misc:
                      task-stack-size: 81920
                      log-level: warn
                    """.trimIndent()
                )
                HevTunnelBridge.startService(hevCfgFile.absolutePath, pfd.fd)
                hevTunnelActive = true

                val summary = "BRIDGE • ${chosenSkin.badge} -> ${bridge.endpoint}"
                CrashAndLogStore.recordEvent("BRIDGE_VPN", "Connected via Freedom Bridge '${bridge.alias}' ($summary)")
                _progress.value = _progress.value.copy(
                    stage = ConnectionStage.CONNECTED,
                    activeNodeId = bridge.bridgeId,
                    activeNodeName = "Bridge: ${bridge.alias}",
                    activeDnaSummary = summary,
                    connectedSinceMs = System.currentTimeMillis(),
                    message = "PolyMorph P2P Bridge active (${chosenSkin.label})"
                )
                updateNotification("Freedom Bridge Active", "${bridge.alias} • ${chosenSkin.badge}")
                startTrafficMonitor()
            } catch (e: Exception) {
                CrashAndLogStore.recordEvent("BRIDGE_VPN", "Freedom Bridge connect failed", e)
                tearDownTunnelOnly()
                _progress.value = PipelineProgress(stage = ConnectionStage.ERROR, message = e.message ?: "Bridge connection failed")
                stopForegroundAndSelf()
            }
        }
    }

    private fun allocateFreePort(): Int? = try {
        ServerSocket(0).use { it.localPort }
    } catch (_: Exception) {
        null
    }

    private fun waitLocalPort(port: Int, timeoutMs: Int): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (Thread.currentThread().isInterrupted) return false
            if (activeCoreProcess?.isAlive == false) return false
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 120) }
                return true
            } catch (_: Exception) {
                if (runCatching { Thread.sleep(35) }.isFailure) return false
            }
        }
        return false
    }

    private fun startTrafficMonitor() {
        telemetryJob?.cancel()
        telemetryJob = scope.launch {
            val uid = AndroidProcess.myUid()
            val initialStats = if (hevTunnelActive) runCatching { HevTunnelBridge.getStats() }.getOrNull() else null
            var lastRx = initialStats?.takeIf { it.size >= 4 }?.get(3) ?: TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
            var lastTx = initialStats?.takeIf { it.size >= 4 }?.get(1) ?: TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
            val history = ArrayDeque<Float>(24)

            while (_progress.value.stage == ConnectionStage.CONNECTED) {
                delay(1000L)
                val stats = if (hevTunnelActive) runCatching { HevTunnelBridge.getStats() }.getOrNull() else null
                val rx = stats?.takeIf { it.size >= 4 }?.get(3) ?: TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
                val tx = stats?.takeIf { it.size >= 4 }?.get(1) ?: TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
                val dlBps = (rx - lastRx).coerceAtLeast(0L)
                val ulBps = (tx - lastTx).coerceAtLeast(0L)
                lastRx = rx
                lastTx = tx

                if (history.size >= 24) history.removeFirst()
                history.addLast((dlBps / 1024f).coerceAtLeast(0f))

                _progress.value = _progress.value.copy(
                    downloadBps = dlBps,
                    uploadBps = ulBps,
                    speedHistoryKbps = history.toList()
                )
            }
        }
    }

    @Synchronized
    private fun tearDownTunnelOnly() {
        runCatching { telemetryJob?.cancel() }
        activeSocksPortForBridge = 0
        if (hevTunnelActive) {
            runCatching { HevTunnelBridge.stopService() }
            hevTunnelActive = false
        }
        runCatching { activeCoreProcess?.destroyForcibly() }
        activeCoreProcess = null
        runCatching { activeDesyncRelay?.close() }
        activeDesyncRelay = null
        runCatching { activeBridgeClient?.close() }
        activeBridgeClient = null
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    private fun disconnectAll() {
        filterEngine?.stop()
        pipelineJob?.cancel()
        currentNodeId = null
        currentBridgeId = null
        currentDna = null
        tearDownTunnelOnly()
        _progress.value = PipelineProgress(stage = ConnectionStage.IDLE, message = "Tap to auto-discover, filter & connect")
        stopForegroundAndSelf()
    }

    private fun stopForegroundAndSelf() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onRevoke() {
        disconnectAll()
        super.onRevoke()
    }

    override fun onDestroy() {
        super.onDestroy()
        disconnectAll()
        scope.cancel()
    }
}
