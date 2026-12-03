package com.mariaray.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.core.diagnostics.DiagnosticsSummary
import com.mariaray.app.core.engine.CoreCapabilities
import com.mariaray.app.core.github.CoreReleaseInfo
import com.mariaray.app.data.local.MutationScoreEntity
import com.mariaray.app.data.local.UserSettings
import com.mariaray.app.data.model.ChameleonSkin
import com.mariaray.app.data.model.DesyncMode
import com.mariaray.app.data.model.SanctionedService
import com.mariaray.app.ui.InstalledAppInfo
import com.mariaray.app.ui.components.serviceIcon
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDiagnosticsScreen(
    settings: UserSettings,
    coreCaps: CoreCapabilities,
    coreReleases: List<CoreReleaseInfo>,
    checkingReleases: Boolean,
    installedApps: List<InstalledAppInfo>,
    diagSummary: DiagnosticsSummary,
    debugReport: String,
    isRunningDebug: Boolean,
    currentIspKey: String,
    mutationScores: List<MutationScoreEntity>,
    isReranking: Boolean = false,
    onSetFingerprint: (String) -> Unit,
    onSetConcurrency: (Int, Int) -> Unit,
    onSetAntiDpiDesync: (Boolean) -> Unit,
    onSetPreferredSkin: (ChameleonSkin) -> Unit,
    onSetAutoEvolve: (Boolean) -> Unit,
    onSetStealthDiscovery: (Boolean) -> Unit,
    onSetPinnedDesyncMode: (DesyncMode?) -> Unit,
    onSetAutoRefresh: (Boolean) -> Unit = {},
    onSetAutoRefreshInterval: (Int) -> Unit = {},
    onRerankNow: () -> Unit = {},
    onMutateNow: () -> Unit,
    onClearMutationScores: () -> Unit,
    onToggleRequiredService: (String) -> Unit,
    onToggleBypassApp: (String) -> Unit,
    onCheckCoreReleases: () -> Unit,
    onRunDiagnostics: () -> Unit,
    onOpenLiveDebug: () -> Unit,
    onSaveBugBundle: () -> String,
    onBuildFullReport: () -> String,
    onShareFullReport: () -> Unit,
    onClearDiagnostics: () -> Unit,
    onCopyReport: (String) -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val fingerprints = listOf("chrome", "firefox", "safari", "ios", "edge", "random")
    var showFullLogs by remember { mutableStateOf(false) }

    val saveDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            val payload = onBuildFullReport()
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                onNotify("Exported bug & crash report to file")
            }.onFailure { err ->
                onNotify("Export failed: ${err.message}")
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MariaColors.ObsidianBg),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Engine, Split Tunnel & Self-Test",
                style = MaterialTheme.typography.headlineSmall,
                color = MariaColors.InkPrimary
            )

            // 1. Dual-Core Status & GitHub Release Checker
            SectionCard(title = "Dual-Core Engine & Release Checker") {
                Text(
                    text = "sing-box: ${coreCaps.singBoxVersion}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (coreCaps.singBoxPath != null) MariaColors.EmeraldSignal else MariaColors.AmberWarn
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Xray-core: ${coreCaps.xrayVersion}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (coreCaps.xrayPath != null) MariaColors.EmeraldSignal else MariaColors.AmberWarn
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onCheckCoreReleases,
                    enabled = !checkingReleases,
                    modifier = Modifier.testTag("check_core_releases_button")
                ) {
                    if (checkingReleases) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("Check Latest Upstream Core Releases", color = MariaColors.LuminousCyan)
                }

                coreReleases.forEach { rel ->
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MariaColors.SurfaceElevated,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.htmlUrl)))
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "${rel.name} • ${rel.latestTag}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MariaColors.InkPrimary
                                )
                                if (rel.publishedAt.isNotBlank()) {
                                    Text(
                                        text = "Released ${rel.publishedAt}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MariaColors.InkSecondary
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Rounded.OpenInBrowser,
                                contentDescription = "Open release notes",
                                tint = MariaColors.LuminousCyan
                            )
                        }
                    }
                }
            }

            // 1.5 PolyMorph & Auto-Evolve Lab (On-the-fly Anti-DPI & Chameleon Skins)
            SectionCard(title = "PolyMorph & Auto-Evolve Lab ($currentIspKey)") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("TCP/TLS Anti-DPI Desync Shield", style = MaterialTheme.typography.bodyMedium, color = MariaColors.InkPrimary)
                        Text("Slices ClientHello SNI & packets on the fly", style = MaterialTheme.typography.labelSmall, color = MariaColors.InkSecondary)
                    }
                    Switch(
                        checked = settings.antiDpiDesyncEnabled,
                        onCheckedChange = onSetAntiDpiDesync,
                        modifier = Modifier.testTag("anti_dpi_desync_switch")
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Evolve Per-ISP Adaptation", style = MaterialTheme.typography.bodyMedium, color = MariaColors.InkPrimary)
                        Text("Learns winning wire DNA for cellular/Wi-Fi ISP", style = MaterialTheme.typography.labelSmall, color = MariaColors.InkSecondary)
                    }
                    Switch(
                        checked = settings.autoEvolveEnabled,
                        onCheckedChange = onSetAutoEvolve,
                        modifier = Modifier.testTag("auto_evolve_switch")
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Signatureless Stealth Discovery", style = MaterialTheme.typography.bodyMedium, color = MariaColors.InkPrimary)
                        Text("HMAC time-rotating BT & mDNS tags (no MR#)", style = MaterialTheme.typography.labelSmall, color = MariaColors.InkSecondary)
                    }
                    Switch(
                        checked = settings.stealthDiscoveryEnabled,
                        onCheckedChange = onSetStealthDiscovery,
                        modifier = Modifier.testTag("stealth_discovery_switch")
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text("Chameleon Wire Skin", style = MaterialTheme.typography.labelMedium, color = MariaColors.LuminousCyan)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChameleonSkin.entries.forEach { skin ->
                        FilterChip(
                            selected = settings.preferredSkin == skin,
                            onClick = { onSetPreferredSkin(skin) },
                            label = { Text(skin.badge) }
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("Desync Strategy", style = MaterialTheme.typography.labelMedium, color = MariaColors.LuminousCyan)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.pinnedDesyncMode == null,
                        onClick = { onSetPinnedDesyncMode(null) },
                        label = { Text("Auto-Bandit") }
                    )
                    DesyncMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.pinnedDesyncMode == mode,
                            onClick = { onSetPinnedDesyncMode(mode) },
                            label = { Text(mode.shortCode) }
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onMutateNow,
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet),
                        modifier = Modifier.testTag("mutate_protocol_button")
                    ) {
                        Text("Mutate Protocol Now", color = MariaColors.InkPrimary)
                    }
                    if (mutationScores.isNotEmpty()) {
                        OutlinedButton(
                            onClick = onClearMutationScores,
                            modifier = Modifier.testTag("clear_evolve_scores_button")
                        ) {
                            Text("Reset ISP Scorecard", color = MariaColors.CoralError)
                        }
                    }
                }

                if (mutationScores.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("Learned ISP Survival Scorecard", style = MaterialTheme.typography.labelMedium, color = MariaColors.EmeraldSignal)
                    Spacer(Modifier.height(4.dp))
                    mutationScores.take(5).forEach { row ->
                        Text(
                            text = "${row.ispKey}: ${row.skin}/${row.desyncMode}(${row.splitBytes}B) • win ${row.successes}/${row.attempts} • rst ${row.resets} • ${row.avgLatencyMs}ms",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MariaColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 1.8 Lightweight Background Auto-Refresh (Default: OFF)
            SectionCard(title = "Proxy List Auto-Refresh (Light Mode)") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Auto-Refresh Cached Proxies",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MariaColors.InkPrimary
                        )
                        Text(
                            text = "Default: Off. Gently re-pings only initial verified proxies to update ranking without full re-harvest.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.InkSecondary
                        )
                    }
                    Switch(
                        checked = settings.autoRefreshProxies,
                        onCheckedChange = onSetAutoRefresh,
                        modifier = Modifier.testTag("auto_refresh_switch")
                    )
                }

                if (settings.autoRefreshProxies) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Re-rank Interval",
                        style = MaterialTheme.typography.labelMedium,
                        color = MariaColors.LuminousCyan
                    )
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(3, 5, 10, 15).forEach { mins ->
                            FilterChip(
                                selected = settings.autoRefreshIntervalMinutes == mins,
                                onClick = { onSetAutoRefreshInterval(mins) },
                                label = { Text("${mins}m") }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onRerankNow,
                    enabled = !isReranking,
                    modifier = Modifier.testTag("rerank_cached_button")
                ) {
                    if (isReranking) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = if (isReranking) "Re-ranking Cached..." else "Re-rank Cached Proxies Now",
                        color = MariaColors.LuminousCyan
                    )
                }
            }

            // 2. Prioritized Sanctioned Services
            SectionCard(title = "Prioritize Nodes Unlocking These Services") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SanctionedService.entries.forEach { svc ->
                        val selected = svc.id in settings.requiredServices
                        FilterChip(
                            selected = selected,
                            onClick = { onToggleRequiredService(svc.id) },
                            leadingIcon = {
                                Icon(serviceIcon(svc), contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text(svc.displayName) }
                        )
                    }
                }
            }

            // 3. uTLS Fingerprint & Filter Speed Tuning
            SectionCard(title = "uTLS Fingerprint & Filter Concurrency") {
                Text(
                    text = "Default uTLS Fingerprint",
                    style = MaterialTheme.typography.labelMedium,
                    color = MariaColors.InkSecondary
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fingerprints.forEach { fp ->
                        FilterChip(
                            selected = settings.utlsFingerprint == fp,
                            onClick = { onSetFingerprint(fp) },
                            label = { Text(fp) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "TCP/TLS Pre-Flight Parallelism: ${settings.tcpConcurrency}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MariaColors.InkPrimary
                )
                Slider(
                    value = settings.tcpConcurrency.toFloat(),
                    onValueChange = { onSetConcurrency(it.toInt(), settings.probeConcurrency) },
                    valueRange = 16f..128f
                )
                Text(
                    text = "Core HTTP Verification Parallelism: ${settings.probeConcurrency}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MariaColors.InkPrimary
                )
                Slider(
                    value = settings.probeConcurrency.toFloat(),
                    onValueChange = { onSetConcurrency(settings.tcpConcurrency, it.toInt()) },
                    valueRange = 4f..32f
                )
            }

            // 4. Per-App Split Tunneling (Bypass List)
            SectionCard(title = "Split Tunneling — Bypass VPN (${settings.bypassApps.size} selected)") {
                if (installedApps.isEmpty()) {
                    Text(
                        text = "No launcher apps detected",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MariaColors.InkSecondary
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        installedApps.take(25).forEach { app ->
                            val checked = app.packageName in settings.bypassApps
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggleBypassApp(app.packageName) }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { onToggleBypassApp(app.packageName) }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MariaColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MariaColors.InkMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5. Bug & Crash History + Options/Search Self-Test + Device Info
            SectionCard(title = "Bugs, Crash History, Search Logs & Self-Test") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MariaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, MariaColors.BorderHairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = diagSummary.deviceSummary,
                            style = MaterialTheme.typography.labelMedium,
                            color = MariaColors.LuminousCyan
                        )
                        Text(
                            text = "Crashes: ${diagSummary.crashCount}  •  Search events: ${diagSummary.searchEventCount}  •  Total logs: ${diagSummary.logLineCount}  •  Saved files: ${diagSummary.savedReportCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.InkSecondary
                        )
                        if (diagSummary.lastSavedPath.isNotBlank()) {
                            Text(
                                text = "Last saved: ${diagSummary.lastSavedPath}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MariaColors.EmeraldSignal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Primary Self-Test + Save All Bugs & Crashes
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onOpenLiveDebug,
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.EmeraldSignal),
                        modifier = Modifier.testTag("settings_live_debug_button")
                    ) {
                        Icon(
                            Icons.Rounded.BugReport,
                            contentDescription = null,
                            tint = MariaColors.ObsidianBg,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Live Debug", color = MariaColors.ObsidianBg)
                    }

                    Button(
                        onClick = onRunDiagnostics,
                        enabled = !isRunningDebug,
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet),
                        modifier = Modifier.testTag("run_diagnostics_button")
                    ) {
                        if (isRunningDebug) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        } else {
                            Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text("Run Self-Test")
                    }

                    Button(
                        onClick = {
                            onSaveBugBundle()
                            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                            saveDocLauncher.launch("mariaray_bug_report_$stamp.txt")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.LuminousCyan),
                        modifier = Modifier.testTag("save_bug_report_button")
                    ) {
                        Icon(
                            Icons.Rounded.Save,
                            contentDescription = null,
                            tint = MariaColors.ObsidianBg,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Save All Bugs & Crashes", color = MariaColors.ObsidianBg)
                    }

                    OutlinedButton(
                        onClick = onShareFullReport,
                        modifier = Modifier.testTag("share_bug_report_button")
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share", color = MariaColors.InkPrimary)
                    }

                    OutlinedButton(
                        onClick = { onCopyReport(onBuildFullReport()) },
                        modifier = Modifier.testTag("copy_bug_report_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy", color = MariaColors.InkPrimary)
                    }

                    OutlinedButton(
                        onClick = {
                            onClearDiagnostics()
                            showFullLogs = false
                        },
                        modifier = Modifier.testTag("clear_bug_report_button")
                    ) {
                        Icon(
                            Icons.Rounded.DeleteSweep,
                            contentDescription = null,
                            tint = MariaColors.CoralError,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Clear", color = MariaColors.CoralError)
                    }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showFullLogs = !showFullLogs },
                    modifier = Modifier.testTag("toggle_full_logs_button")
                ) {
                    Text(
                        text = if (showFullLogs) "Hide Full Crash/Search/Device Bundle" else "Inspect Full Crash, Search & Device Info",
                        color = MariaColors.InkSecondary
                    )
                }

                val previewText = when {
                    showFullLogs -> onBuildFullReport()
                    debugReport.isNotBlank() -> debugReport
                    else -> ""
                }

                if (previewText.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MariaColors.ObsidianBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MariaColors.InkPrimary,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }
    }
}
