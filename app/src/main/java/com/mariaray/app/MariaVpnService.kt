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
import com.mariaray.app.core.engine.FastFilterEngine
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.data.local.MariaDatabase
import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.data.local.UserPreferencesRepository
import com.mariaray.app.data.model.ConnectionStage
import com.mariaray.app.data.model.PipelineProgress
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

class MariaVpnService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pipelineJob: Job? = null
    private var telemetryJob: Job? = null
    private var filterEngine: FastFilterEngine? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private var activeCoreProcess: Process? = null

    private val channelId = "mariaray_vpn_tunnel"
    private val notifId = 2001

    companion object {
        const val ACTION_AUTO_CONNECT = "com.mariaray.app.vpn.AUTO_CONNECT"
        const val ACTION_CONNECT_NODE = "com.mariaray.app.vpn.CONNECT_NODE"
        const val ACTION_DISCONNECT = "com.mariaray.app.vpn.DISCONNECT"
        const val EXTRA_NODE_ID = "node_id"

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
                goForeground("MariaRay", "Starting secure tunnel...")
                startConnectSpecific(nodeId)
            }
            else -> {
                goForeground("MariaRay", "Auto-discovering fastest proxy...")
                startAutoConnectPipeline()
            }
        }
        return START_NOT_STICKY
    }

    private fun startAutoConnectPipeline() {
        pipelineJob?.cancel()
        tearDownTunnelOnly()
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

                connectNodeInternal(best, prefs.routingMode, prefs.utlsFingerprint, prefs.bypassApps)
            } catch (_: CancellationException) {
                _progress.value = PipelineProgress(stage = ConnectionStage.IDLE, message = "Disconnected")
                stopForegroundAndSelf()
            } catch (e: Exception) {
                com.mariaray.app.core.diagnostics.CrashAndLogStore.recordEvent("VPN", "Auto-connect error", e)
                _progress.value = PipelineProgress(
                    stage = ConnectionStage.ERROR,
                    message = e.message ?: "Connection failed"
                )
                stopForegroundAndSelf()
            }
        }
    }

    private fun startConnectSpecific(nodeId: String?) {
        if (nodeId.isNullOrBlank()) {
            startAutoConnectPipeline()
            return
        }
        pipelineJob?.cancel()
        tearDownTunnelOnly()
        pipelineJob = scope.launch {
            try {
                val prefs = UserPreferencesRepository(this@MariaVpnService).settings.first()
                val node = MariaDatabase.get(this@MariaVpnService).proxyDao().getById(nodeId)
                if (node == null) {
                    com.mariaray.app.core.diagnostics.CrashAndLogStore.recordEvent("VPN", "Node not found: $nodeId")
                    _progress.value = PipelineProgress(
                        stage = ConnectionStage.ERROR,
                        message = "Selected proxy no longer exists"
                    )
                    stopForegroundAndSelf()
                    return@launch
                }
                connectNodeInternal(node, prefs.routingMode, prefs.utlsFingerprint, prefs.bypassApps)
            } catch (_: CancellationException) {
                _progress.value = PipelineProgress(stage = ConnectionStage.IDLE, message = "Disconnected")
                stopForegroundAndSelf()
            } catch (e: Exception) {
                com.mariaray.app.core.diagnostics.CrashAndLogStore.recordEvent("VPN", "Connect node error", e)
                _progress.value = PipelineProgress(
                    stage = ConnectionStage.ERROR,
                    message = e.message ?: "Failed to connect node"
                )
                stopForegroundAndSelf()
            }
        }
    }

    private fun connectNodeInternal(
        node: ProxyNodeEntity,
        routingMode: RoutingMode,
        utlsFingerprint: String,
        bypassApps: Set<String>
    ) {
        _progress.value = _progress.value.copy(
            stage = ConnectionStage.CONNECTING,
            activeNodeId = node.fingerprint,
            activeNodeName = node.remark,
            message = "Connecting ${node.protocol} (${node.remark})..."
        )

        val singBoxBin = File(applicationInfo.nativeLibraryDir, "libsingbox.so")
        if (!singBoxBin.exists() || routingMode == RoutingMode.DIRECT_TEST) {
            val statusMsg = if (!singBoxBin.exists()) {
                "Verified ${node.protocol} (${node.pingMs}ms) — bundled core .so needed for system TUN"
            } else {
                "Proxy verified (${node.pingMs}ms) • Direct Filter Mode"
            }
            _progress.value = _progress.value.copy(
                stage = ConnectionStage.CONNECTED,
                activeNodeId = node.fingerprint,
                activeNodeName = node.remark,
                connectedSinceMs = System.currentTimeMillis(),
                message = statusMsg
            )
            updateNotification("MariaRay Active", "${node.remark} (${node.pingMs}ms)")
            startTrafficMonitor()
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
        bypassApps.forEach { pkg ->
            runCatching { builder.addDisallowedApplication(pkg) }
        }

        val pfd = builder.establish() ?: run {
            _progress.value = PipelineProgress(
                stage = ConnectionStage.ERROR,
                message = "VPN permission required or interface busy"
            )
            stopForegroundAndSelf()
            return
        }
        tunInterface = pfd

        val cfgFile = File(cacheDir, "active_tun.json")
        val tunConfig = UnifiedConfigParser.toSingBoxTunConfig(
            link = node.rawUri,
            tunFd = pfd.fd,
            socksPort = 10808,
            routingMode = routingMode,
            defaultFingerprint = utlsFingerprint
        ) ?: run {
            tearDownTunnelOnly()
            _progress.value = PipelineProgress(
                stage = ConnectionStage.ERROR,
                message = "Unsupported protocol config for TUN"
            )
            stopForegroundAndSelf()
            return
        }

        cfgFile.writeText(tunConfig)
        activeCoreProcess = ProcessBuilder(singBoxBin.absolutePath, "run", "-c", cfgFile.absolutePath)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.to(File("/dev/null")))
            .start()

        _progress.value = _progress.value.copy(
            stage = ConnectionStage.CONNECTED,
            activeNodeId = node.fingerprint,
            activeNodeName = node.remark,
            connectedSinceMs = System.currentTimeMillis(),
            message = "${node.protocol} • ${node.pingMs}ms • ${String.format("%.0f", node.speedKbps)} KB/s"
        )
        updateNotification("MariaRay Connected", "${node.remark} • ${node.protocol}")
        startTrafficMonitor()
    }

    private fun startTrafficMonitor() {
        telemetryJob?.cancel()
        telemetryJob = scope.launch {
            val uid = AndroidProcess.myUid()
            var lastRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
            var lastTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
            val history = ArrayDeque<Float>(24)

            while (_progress.value.stage == ConnectionStage.CONNECTED) {
                delay(1000L)
                val rx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
                val tx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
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

    private fun tearDownTunnelOnly() {
        telemetryJob?.cancel()
        runCatching { activeCoreProcess?.destroyForcibly() }
        activeCoreProcess = null
        runCatching { tunInterface?.close() }
        tunInterface = null
    }

    private fun disconnectAll() {
        filterEngine?.stop()
        pipelineJob?.cancel()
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
