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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.mariaray.desktop.DesktopController
import com.mariaray.desktop.DesktopUiState
import com.mariaray.shared.i18n.AppLanguage
import com.mariaray.shared.i18n.SharedStrings
import com.mariaray.shared.model.SanctionedService
import com.mariaray.shared.theme.MariaColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopSettingsScreen(
    state: DesktopUiState,
    strings: SharedStrings,
    controller: DesktopController
) {
    var socksPortStr by remember(state.settings.localSocksPort) { mutableStateOf(state.settings.localSocksPort.toString()) }
    val utlsOptions = listOf("chrome", "firefox", "safari", "ios", "android", "edge", "random")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(strings.settingsTitle, style = MaterialTheme.typography.headlineSmall, color = MariaColors.InkPrimary)

        Card(
            colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
            border = BorderStroke(1.dp, MariaColors.BorderHairline),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(strings.languageTitle, style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = state.settings.languageCode.equals(lang.code, ignoreCase = true),
                            onClick = { controller.setLanguage(lang) },
                            label = { Text("${lang.nativeName} (${lang.code.uppercase()})") },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("lang_${lang.code}")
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
                Text("Dual-Core Engine Paths (${state.coreStatus.osTag})", style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                Text("sing-box: ${state.coreStatus.singBoxPath ?: "Not installed"}", style = MaterialTheme.typography.bodySmall, color = MariaColors.LuminousCyan)
                Text("Xray-core: ${state.coreStatus.xrayPath ?: "Not installed"}", style = MaterialTheme.typography.bodySmall, color = MariaColors.LuminousCyan)
                Button(
                    onClick = { controller.downloadCores() },
                    enabled = !state.isDownloadingCores,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("settings_download_cores_btn")
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = strings.downloadCores)
                    Spacer(Modifier.width(8.dp))
                    Text(strings.downloadCores)
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
            border = BorderStroke(1.dp, MariaColors.BorderHairline),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Tunnel Ports, uTLS Fingerprint & Concurrency", style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = socksPortStr,
                        onValueChange = { txt ->
                            socksPortStr = txt.filter { it.isDigit() }
                            socksPortStr.toIntOrNull()?.takeIf { it in 1025..65000 }?.let { p ->
                                controller.updateSettings { it.copy(localSocksPort = p) }
                            }
                        },
                        label = { Text("Local SOCKS5 Port (HTTP = +1)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text("uTLS Fingerprint: ${state.settings.utlsFingerprint}", style = MaterialTheme.typography.bodySmall, color = MariaColors.InkSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    utlsOptions.forEach { fp ->
                        FilterChip(
                            selected = state.settings.utlsFingerprint == fp,
                            onClick = { controller.updateSettings { it.copy(utlsFingerprint = fp) } },
                            label = { Text(fp) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                Text("TCP Concurrency: ${state.settings.tcpConcurrency}", style = MaterialTheme.typography.bodySmall, color = MariaColors.InkSecondary)
                Slider(
                    value = state.settings.tcpConcurrency.toFloat(),
                    onValueChange = { v -> controller.updateSettings { it.copy(tcpConcurrency = v.toInt().coerceIn(4, 48)) } },
                    valueRange = 4f..48f
                )
                Text("HTTP Probe Concurrency: ${state.settings.httpConcurrency}", style = MaterialTheme.typography.bodySmall, color = MariaColors.InkSecondary)
                Slider(
                    value = state.settings.httpConcurrency.toFloat(),
                    onValueChange = { v -> controller.updateSettings { it.copy(httpConcurrency = v.toInt().coerceIn(2, 16)) } },
                    valueRange = 2f..16f
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
            border = BorderStroke(1.dp, MariaColors.BorderHairline),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Required Unlocked Services Check", style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SanctionedService.entries.forEach { svc ->
                        val active = svc.id in state.settings.requiredServices
                        FilterChip(
                            selected = active,
                            onClick = {
                                val next = state.settings.requiredServices.toMutableSet()
                                if (active) next.remove(svc.id) else next.add(svc.id)
                                controller.updateSettings { it.copy(requiredServices = next) }
                            },
                            label = { Text(svc.displayName) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
            }
        }
    }
}
