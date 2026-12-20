package com.mariaray.app

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.mariaray.app.core.engine.FastFilterEngine
import com.mariaray.app.data.model.ConnectionStage
import com.mariaray.app.data.model.PipelineProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Android Quick Settings / Notification Bar shortcut tile for one-tap MariaRay connect & disconnect.
 * Connects directly in the background when VPN permission is already granted; otherwise opens
 * MainActivity once so the user can approve the system VPN prompt.
 */
class MariaQuickTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var observeJob: Job? = null
    private var prewarmJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        applyTileState(MariaVpnService.progress.value)

        observeJob?.cancel()
        observeJob = scope.launch(Dispatchers.Main.immediate) {
            MariaVpnService.progress.collectLatest { state ->
                applyTileState(state)
            }
        }

        // Gentle TCP-only cache readiness check while tile is visible (zero subscription downloads)
        if (MariaVpnService.progress.value.stage == ConnectionStage.IDLE && prewarmJob?.isActive != true) {
            prewarmJob = scope.launch(Dispatchers.IO) {
                runCatching {
                    FastFilterEngine(applicationContext).prewarmLight(maxNodes = 4)
                }
            }
        }
    }

    override fun onStopListening() {
        observeJob?.cancel()
        observeJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val current = MariaVpnService.progress.value
        val isActiveOrBusy = current.stage != ConnectionStage.IDLE && current.stage != ConnectionStage.ERROR

        if (isActiveOrBusy) {
            val stopIntent = Intent(this, MariaVpnService::class.java).apply {
                action = MariaVpnService.ACTION_DISCONNECT
            }
            ContextCompat.startForegroundService(this, stopIntent)
            applyTileState(current.copy(stage = ConnectionStage.IDLE, message = "Disconnecting..."))
            return
        }

        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            // First-time VPN permission has not been granted yet; open app once.
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    201,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launchIntent)
            }
            return
        }

        val startIntent = Intent(this, MariaVpnService::class.java).apply {
            action = MariaVpnService.ACTION_AUTO_CONNECT
        }
        ContextCompat.startForegroundService(this, startIntent)
        applyTileState(current.copy(stage = ConnectionStage.CONNECTING, message = "Smart connecting..."))
    }

    private fun applyTileState(progress: PipelineProgress) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.quick_tile_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_shield)

        when (progress.stage) {
            ConnectionStage.CONNECTED -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = progress.activeNodeName?.take(22) ?: getString(R.string.tile_connected)
                }
            }
            ConnectionStage.CONNECTING,
            ConnectionStage.HARVESTING,
            ConnectionStage.STAGE_TCP,
            ConnectionStage.STAGE_HTTP,
            ConnectionStage.STAGE_SPEED,
            ConnectionStage.STAGE_SERVICES -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.tile_connecting)
                }
            }
            ConnectionStage.ERROR -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.tile_retry)
                }
            }
            ConnectionStage.IDLE -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.tile_tap_connect)
                }
            }
        }
        runCatching { tile.updateTile() }
    }

    override fun onDestroy() {
        observeJob?.cancel()
        prewarmJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
