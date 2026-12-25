package com.mariaray.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.TrafficStats
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process as AndroidProcess
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.engine.FastFilterEngine
import com.mariaray.app.core.engine.HevTunnelBridge
import com.mariaray.app.core.fuzzy.FuzzyCircleEngine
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
    private var currentNodeSource: String = ""
    private var currentNodeProtocol: String = ""
    private var currentNodeRemark: String = ""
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
                val verified = engine.runSmartFastConnectPipeline(prefs) { state ->
                    val prevStage = _progress.value.stage
                    _progress.value = state
                    if (state.stage != prevStage) notifyTileUpdate()
                    updateNotification("MariaRay • ${state.stage.label}", state.message)
                }

                if (verified.isEmpty()) {
                    _progress.value = _progress.value.copy(
                        stage = ConnectionStage.ERROR,
                        message = "No reachable proxy passed quick verification."
                    )
                    notifyTileUpdate()
                    stopForegroundAndSelf()
                    return@launch
                }

                val candidates = verified.take(3)
                var lastErr = "No reachable proxy passed verification."
                for (candidate in candidates) {
                    val outcome = connectNodeInternal(candidate, prefs, forceMutate, emitErrorOnFail = false)
                    if (outcome == null) {
                        return@launch
                    }
                    lastErr = outcome
                }
                _progress.value = PipelineProgress(
                    stage = ConnectionStage.ERROR,
                    message = lastErr
                )
                stopForegroundAndSelf()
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

    /**
     * Connects to [node] and returns `null` on success, or an error string on failure.
     */
    private suspend fun connectNodeInternal(
        node: ProxyNodeEntity,
        prefs: UserSettings,
        forceMutate: Boolean,
        emitErrorOnFail: Boolean = true
    ): String? {
        fun failConnect(errMsg: String): String {
            CrashAndLogStore.recordEvent("VPN", errMsg)
            if (emitErrorOnFail) {
                _progress.value = PipelineProgress(stage = ConnectionStage.ERROR, message = errMsg)
                stopForegroundAndSelf()
            }
            return errMsg
        }

        val autoEvolve = AutoEvolveManager(this)
        val dna = autoEvolve.selectDna(prefs, forceMutate = forceMutate)
        currentDna = dna
        currentNodeId = node.fingerprint
        currentNodeSource = node.sourceLabel
        currentNodeProtocol = node.protocol
        currentNodeRemark = node.remark
        currentBridgeId = null

        val dnaSummary = "${dna.skin.badge}•${dna.desyncMode.shortCode}(${dna.splitOffsetBytes}B) [${dna.ispKey}]"

        _progress.value = _progress.value.copy(
            stage = ConnectionStage.CONNECTING,
            activeNodeId = node.fingerprint,
            activeNodeName = node.remark,
            activeDnaSummary = dnaSummary,
            message = "Connecting ${node.protocol} (${node.remark})..."
        )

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
            return null
        }

        val singBoxBin = File(applicationInfo.nativeLibraryDir, "libsingbox.so").takeIf { it.exists() && it.length() > 0L }
        val xrayBin = File(applicationInfo.nativeLibraryDir, "libxray.so").takeIf { it.exists() && it.length() > 0L }
        val parsed = UnifiedConfigParser.parse(node.rawUri)

        // Pure-TUN direct SOCKS5 fallback when native core binaries are absent for device ABI
        if (singBoxBin == null && xrayBin == null && parsed?.protocol == com.mariaray.app.data.model.ProxyProtocol.SOCKS) {
            val builder = Builder()
                .setSession("MariaRay • ${node.remark}")
                .setMtu(1500)
                .addAddress("172.19.0.1", 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("1.1.1.1")
                .addDnsServer("8.8.8.8")
            runCatching { builder.addDisallowedApplication(packageName) }
            prefs.bypassApps.forEach { pkg -> runCatching { builder.addDisallowedApplication(pkg) } }
            val pfd = builder.establish() ?: run {
                tearDownTunnelOnly()
                return failConnect("VPN permission required or interface busy")
            }
            tunInterface = pfd
            val hevCfgFile = File(cacheDir, "hev_tunnel.yml")
            val userInfo = runCatching { java.net.URI(parsed.rawUri).userInfo }.getOrNull().orEmpty()
            val authLines = if (userInfo.contains(':')) {
                val u = userInfo.substringBefore(':')
                val p = userInfo.substringAfter(':')
                "\n  username: '$u'\n  password: '$p'"
            } else ""
            hevCfgFile.writeText(
                """
                tunnel:
                  name: tun0
                  mtu: 1500
                  multi-queue: false
                  ipv4: 172.19.0.1
                socks5:
                  port: ${parsed.port}
                  address: ${parsed.host}$authLines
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
                tearDownTunnelOnly()
                return failConnect("TUN bridge error: ${t.message}")
            }
            _progress.value = _progress.value.copy(
                stage = ConnectionStage.CONNECTED,
                activeNodeId = node.fingerprint,
                activeNodeName = node.remark,
                activeDnaSummary = "DIRECT-SOCKS5",
                connectedSinceMs = System.currentTimeMillis(),
                message = "Direct SOCKS5 TUN • ${node.remark}"
            )
            updateNotification("MariaRay Connected", node.remark)
            startTrafficMonitor()
            return null
        }

        val primaryChoice: Pair<CoreType, File>? = when {
            node.coreEnum() == CoreType.XRAY && xrayBin != null -> CoreType.XRAY to xrayBin
            singBoxBin != null -> CoreType.SING_BOX to singBoxBin
            xrayBin != null -> CoreType.XRAY to xrayBin
            else -> null
        }

        if (primaryChoice == null) {
            val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
            return failConnect("Native proxy cores missing for ABI $abi in ${applicationInfo.nativeLibraryDir}")
        }

        val coreAttempts = buildList {
            add(primaryChoice)
            if (primaryChoice.first == CoreType.SING_BOX && xrayBin != null) add(CoreType.XRAY to xrayBin)
            if (primaryChoice.first == CoreType.XRAY && singBoxBin != null) add(CoreType.SING_BOX to singBoxBin)
        }

        val canDesync = prefs.antiDpiDesyncEnabled &&
            parsed != null &&
            dna.desyncMode != DesyncMode.OFF &&
            UnifiedConfigParser.isTcpDesyncEligible(parsed)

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
            return failConnect("VPN permission required or interface busy")
        }
        tunInterface = pfd

        var lastCoreError = "Unsupported protocol config (${node.protocol})"
        var connectedCore: CoreType? = null
        var connectedSocksPort = 0

        for ((chosenCore, coreBin) in coreAttempts) {
            val desyncModes = if (canDesync) listOf(true, false) else listOf(false)
            for (useDesync in desyncModes) {
                runCatching { activeCoreProcess?.destroyForcibly() }
                activeCoreProcess = null
                runCatching { activeDesyncRelay?.close() }
                activeDesyncRelay = null

                val (dialHost, dialPort) = if (useDesync && parsed != null) {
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
                } ?: continue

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
                    lastCoreError = "Core launch failed: ${e.message}"
                    continue
                }
                activeCoreProcess = proc

                if (waitLocalPort(socksPort, 3500)) {
                    connectedCore = chosenCore
                    connectedSocksPort = socksPort
                    break
                }

                val tailLog = runCatching { logFile.readText().takeLast(320).trim() }.getOrDefault("")
                CrashAndLogStore.recordEvent("VPN", "${chosenCore.label} did not open SOCKS5 :$socksPort | $tailLog")
                lastCoreError = if (tailLog.isNotBlank()) {
                    "${chosenCore.label} failed: ${tailLog.lineSequence().lastOrNull()?.take(90)}"
                } else {
                    "${chosenCore.label} startup failed on :$socksPort"
                }
            }
            if (connectedCore != null) break
        }

        val finalCore = connectedCore
        if (finalCore == null || connectedSocksPort <= 0) {
            autoEvolve.reportOutcome(dna, success = false, latencyMs = 4500, wasDpiReset = false)
            tearDownTunnelOnly()
            return failConnect(lastCoreError)
        }

        activeSocksPortForBridge = connectedSocksPort

        val hevCfgFile = File(cacheDir, "hev_tunnel.yml")
        hevCfgFile.writeText(
            """
            tunnel:
              name: tun0
              mtu: 1500
              multi-queue: false
              ipv4: 172.19.0.1
            socks5:
              port: $connectedSocksPort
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
            return failConnect("TUN bridge error: ${t.message}")
        }

        autoEvolve.reportOutcome(dna, success = true, latencyMs = node.pingMs.coerceAtLeast(10))
        val speedSuffix = if (node.speedKbps > 0.5) " • ${String.format("%.0f", node.speedKbps)} KB/s" else ""
        CrashAndLogStore.recordEvent("VPN", "TUN active via ${finalCore.label} (:$connectedSocksPort) -> ${node.remark} | $dnaSummary")
        _progress.value = _progress.value.copy(
            stage = ConnectionStage.CONNECTED,
            activeNodeId = node.fingerprint,
            activeNodeName = node.remark,
            activeDnaSummary = dnaSummary,
            connectedSinceMs = System.currentTimeMillis(),
            message = "${finalCore.label} TUN • ${node.protocol} • ${node.pingMs}ms$speedSuffix"
        )
        updateNotification("MariaRay Connected", "${node.remark} • $dnaSummary")
        notifyTileUpdate()
        startTrafficMonitor()
        return null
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
                val host = com.mariaray.app.core.mesh.MeshCrypto.extractHostFromEndpoint(ep)
                val port = com.mariaray.app.core.mesh.MeshCrypto.extractPortFromEndpoint(ep, 5858)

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
                // Strictly passive update using live tunnel bytes (zero extra network requests, stops immediately when disconnected)
                if (currentNodeSource.isNotBlank() || currentNodeProtocol.isNotBlank()) {
                    FuzzyCircleEngine.recordConnectedHealth(
                        context = this@MariaVpnService,
                        sourceLabel = currentNodeSource,
                        protocol = currentNodeProtocol,
                        fingerprint = currentNodeId.orEmpty(),
                        remark = currentNodeRemark,
                        totalBytesPerSec = dlBps + ulBps
                    )
                }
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
        currentNodeSource = ""
        currentNodeProtocol = ""
        currentNodeRemark = ""
        currentBridgeId = null
        currentDna = null
        tearDownTunnelOnly()
        _progress.value = PipelineProgress(stage = ConnectionStage.IDLE, message = "Tap to auto-discover, filter & connect")
        notifyTileUpdate()
        stopForegroundAndSelf()
    }

    private fun notifyTileUpdate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                TileService.requestListeningState(
                    this,
                    ComponentName(this, MariaQuickTileService::class.java)
                )
            }
        }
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
