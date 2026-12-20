package com.mariaray.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.desktop.DesktopController
import com.mariaray.desktop.DesktopUiState
import com.mariaray.shared.i18n.SharedStrings
import com.mariaray.shared.model.ChameleonSkin
import com.mariaray.shared.model.ConnectionStage
import com.mariaray.shared.model.DesyncMode
import com.mariaray.shared.model.RoutingMode
import com.mariaray.shared.theme.MariaColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopHomeScreen(
    state: DesktopUiState,
    strings: SharedStrings,
    controller: DesktopController,
    onCopyText: (String, String) -> Unit,
    onShowQr: (String, String) -> Unit
) {
    val isConnected = state.progress.stage == ConnectionStage.CONNECTED
    val isBusy = state.progress.stage in setOf(
        ConnectionStage.HARVESTING,
        ConnectionStage.STAGE_TCP,
        ConnectionStage.STAGE_HTTP,
        ConnectionStage.STAGE_SPEED,
        ConnectionStage.STAGE_SERVICES,
        ConnectionStage.CONNECTING
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "MariaRay Desktop (${state.coreStatus.osTag})",
            style = MaterialTheme.typography.headlineLarge,
            color = MariaColors.InkPrimary
        )

        if (!state.coreStatus.singBoxReady || !state.coreStatus.xrayReady || state.isDownloadingCores) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceElevated),
                border = BorderStroke(1.dp, MariaColors.AmberWarning),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (state.isDownloadingCores) strings.downloadCores else strings.coresMissing,
                                style = MaterialTheme.typography.titleMedium,
                                color = MariaColors.InkPrimary
                            )
                            Text(
                                text = state.coreDownloadLog.ifBlank { "sing-box=${state.coreStatus.singBoxReady} | Xray=${state.coreStatus.xrayReady}" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MariaColors.InkSecondary
                            )
                        }
                        Button(
                            onClick = { controller.downloadCores() },
                            enabled = !state.isDownloadingCores,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("desktop_download_cores_btn")
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = strings.downloadCores)
                            Spacer(Modifier.width(8.dp))
                            Text(strings.downloadCores)
                        }
                    }
                    if (state.isDownloadingCores) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = MariaColors.LuminousCyan)
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
            border = BorderStroke(
                1.dp,
                when {
                    isConnected -> MariaColors.EmeraldSignal
                    isBusy -> MariaColors.LuminousCyan
                    state.progress.stage == ConnectionStage.ERROR -> MariaColors.CoralError
                    else -> MariaColors.BorderHairline
                }
            ),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = state.progress.stage.label,
                            style = MaterialTheme.typography.headlineSmall,
                            color = if (isConnected) MariaColors.EmeraldSignal else MariaColors.InkPrimary
                        )
                        Text(
                            text = state.progress.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MariaColors.InkSecondary
                        )
                        if (state.progress.activeDnaSummary.isNotBlank()) {
                            Text(
                                text = state.progress.activeDnaSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = MariaColors.LuminousCyan
                            )
                        }
                    }
                    Button(
                        onClick = { controller.toggleConnectOrDiscover() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = when {
                                isConnected -> MariaColors.CoralError
                                isBusy -> MariaColors.AmberWarning
                                else -> MariaColors.LuminousCyan
                            },
                            contentColor = MariaColors.ObsidianBg
                        ),
                        modifier = Modifier.heightIn(min = 52.dp).testTag("desktop_connect_btn")
                    ) {
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isConnected || isBusy) strings.disconnect else strings.connect,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (isBusy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = MariaColors.LuminousCyan)
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(strings.systemProxyLabel, style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                        Text(strings.systemProxyDesc, style = MaterialTheme.typography.bodySmall, color = MariaColors.InkSecondary)
                    }
                    Switch(
                        checked = state.settings.applySystemProxy,
                        onCheckedChange = { enabled ->
                            controller.updateSettings { it.copy(applySystemProxy = enabled) }
                        },
                        modifier = Modifier.testTag("desktop_system_proxy_switch")
                    )
                }

                Text(strings.routingModeTitle, style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoutingMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.settings.routingMode == mode,
                            onClick = { controller.updateSettings { it.copy(routingMode = mode) } },
                            label = { Text(mode.label) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("desktop_route_${mode.name}")
                        )
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
            border = BorderStroke(1.dp, MariaColors.BorderHairline),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Shield, contentDescription = strings.antiDpiTitle, tint = MariaColors.ElectricViolet)
                        Spacer(Modifier.width(8.dp))
                        Text(strings.antiDpiTitle, style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                    }
                    Switch(
                        checked = state.settings.antiDpiDesync,
                        onCheckedChange = { en -> controller.updateSettings { it.copy(antiDpiDesync = en) } },
                        modifier = Modifier.testTag("desktop_antidpi_switch")
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesyncMode.entries.forEach { d ->
                        FilterChip(
                            selected = state.settings.desyncMode == d,
                            onClick = { controller.updateSettings { it.copy(desyncMode = d) } },
                            label = { Text("${d.shortCode} • ${d.label}") },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("desktop_desync_${d.name}")
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChameleonSkin.entries.forEach { skin ->
                        FilterChip(
                            selected = state.settings.preferredSkin == skin,
                            onClick = { controller.updateSettings { it.copy(preferredSkin = skin) } },
                            label = { Text(skin.badge) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("desktop_skin_${skin.name}")
                        )
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
            border = BorderStroke(1.dp, if (state.bridgeRunning) MariaColors.LuminousCyan else MariaColors.BorderHairline),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Hub, contentDescription = strings.freedomBridgeTitle, tint = MariaColors.LuminousCyan)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(strings.freedomBridgeTitle, style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                            Text(strings.freedomBridgeDesc, style = MaterialTheme.typography.bodySmall, color = MariaColors.InkSecondary)
                        }
                    }
                    OutlinedButton(
                        onClick = { controller.toggleFreedomBridge() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("desktop_freedom_bridge_btn")
                    ) {
                        Text(if (state.bridgeRunning) "Stop Bridge" else "Start Bridge")
                    }
                }
                state.bridgeEndpoints.forEach { ep ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("SOCKS5: socks5://$ep", style = MaterialTheme.typography.labelSmall, color = MariaColors.LuminousCyan, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onCopyText("socks5://$ep", "Bridge endpoint") }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = MariaColors.InkSecondary)
                        }
                        IconButton(onClick = { onShowQr("Freedom Bridge LAN", "socks5://$ep") }) {
                            Icon(Icons.Default.QrCode2, contentDescription = strings.showQr, tint = MariaColors.LuminousCyan)
                        }
                    }
                }
            }
        }

        if (state.coreLogs.isNotEmpty() || state.progress.stage == ConnectionStage.ERROR) {
            var expandedLogs by remember { mutableStateOf(state.progress.stage == ConnectionStage.ERROR) }
            Card(
                colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
                border = BorderStroke(1.dp, MariaColors.BorderHairline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Terminal, contentDescription = "Core Logs", tint = MariaColors.LuminousCyan)
                            Spacer(Modifier.width(8.dp))
                            Text("Core Engine Logs (${state.coreLogs.size})", style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                        }
                        Row {
                            IconButton(onClick = { controller.refreshCoreLogs() }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh logs", tint = MariaColors.InkSecondary)
                            }
                            IconButton(onClick = { onCopyText(state.coreLogs.joinToString("\n"), "Copied core logs") }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy logs", tint = MariaColors.InkSecondary)
                            }
                            OutlinedButton(
                                onClick = { expandedLogs = !expandedLogs },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(if (expandedLogs) "Hide" else "Show")
                            }
                        }
                    }
                    if (expandedLogs) {
                        state.coreLogs.takeLast(12).forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (line.contains("ERROR", true) || line.contains("FATAL", true)) MariaColors.CoralError else MariaColors.InkSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
