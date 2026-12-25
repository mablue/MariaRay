package com.mariaray.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.core.engine.CoreCapabilities
import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.data.local.UserSettings
import com.mariaray.app.data.model.ConnectionStage
import com.mariaray.app.data.model.PipelineProgress
import com.mariaray.app.data.model.RoutingMode
import com.mariaray.app.core.access.AccessPassSnapshot
import com.mariaray.app.core.fuzzy.FuzzyCircleSnapshot
import com.mariaray.app.ui.components.AccessPassMiniCard
import com.mariaray.app.ui.components.CircularConnectRing
import com.mariaray.app.ui.components.FuzzyCircleMiniBadge
import com.mariaray.app.ui.components.ServiceReachabilityBadges
import com.mariaray.app.ui.components.TrafficSparkline
import com.mariaray.app.ui.i18n.AppLanguage
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors

@Composable
fun HomeScreen(
    progress: PipelineProgress,
    settings: UserSettings,
    activeNode: ProxyNodeEntity?,
    verifiedCount: Int,
    totalProxyCount: Int = verifiedCount,
    sourceCount: Int,
    coreCaps: CoreCapabilities,
    fuzzyCircle: FuzzyCircleSnapshot = FuzzyCircleSnapshot(),
    accessPass: AccessPassSnapshot = AccessPassSnapshot(),
    currentLanguage: AppLanguage = AppLanguage.SYSTEM,
    onSetLanguage: (AppLanguage) -> Unit = {},
    onMainActionClick: () -> Unit,
    onRoutingModeChange: (RoutingMode) -> Unit,
    onOpenProxies: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenLiveDebug: () -> Unit,
    onOpenAccessPass: () -> Unit = {},
    onQuickShareInvite: () -> Unit = {},
    onMutateDna: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val str = S
    var showModeMenu by remember { mutableStateOf(false) }
    var showLangMenu by remember { mutableStateOf(false) }

    val progressFraction = if (progress.total > 0) {
        progress.current.toFloat() / progress.total.toFloat()
    } else 0f

    val isWorking = progress.stage in setOf(
        ConnectionStage.HARVESTING,
        ConnectionStage.STAGE_TCP,
        ConnectionStage.STAGE_HTTP,
        ConnectionStage.STAGE_SPEED,
        ConnectionStage.STAGE_SERVICES,
        ConnectionStage.CONNECTING
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color.Transparent),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Minimal Header: Brand + Language/Debug utility buttons on row 1, clean single-line Routing Mode selector on row 2
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MariaColors.GlassElevated,
                        border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.LuminousCyan, 0.65f))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "MariaRay Shield",
                            tint = MariaColors.LuminousCyan,
                            modifier = Modifier
                                .padding(8.dp)
                                .size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "MariaRay",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MariaColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (coreCaps.hasAnyCore) str.dualCoreReadyTun else str.coreMissing,
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(
                            onClick = { showLangMenu = true },
                            modifier = Modifier.testTag("home_language_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Translate,
                                contentDescription = str.languageSectionTitle,
                                tint = MariaColors.LuminousCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showLangMenu,
                            onDismissRequest = { showLangMenu = false },
                            containerColor = MariaColors.SurfaceElevated
                        ) {
                            AppLanguage.entries.forEach { lang ->
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = lang.nativeName,
                                                color = if (currentLanguage == lang) MariaColors.LuminousCyan else MariaColors.InkPrimary
                                            )
                                            if (currentLanguage == lang) {
                                                Spacer(Modifier.width(8.dp))
                                                Icon(
                                                    Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = MariaColors.LuminousCyan,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        onSetLanguage(lang)
                                        showLangMenu = false
                                    },
                                    modifier = Modifier.testTag("home_lang_${lang.code}")
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = onOpenLiveDebug,
                        modifier = Modifier.testTag("home_live_debug_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BugReport,
                            contentDescription = str.liveDebug,
                            tint = MariaColors.InkSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Box(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MariaColors.GlassSurface,
                    border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.LuminousCyan, 0.36f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("routing_mode_pill")
                        .clickable { showModeMenu = true }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Public,
                                contentDescription = "Routing mode",
                                tint = MariaColors.LuminousCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = str.routingLabel(settings.routingMode),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MariaColors.InkPrimary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = str.routingSubtitle(settings.routingMode),
                                style = MaterialTheme.typography.labelSmall,
                                color = MariaColors.InkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MariaColors.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                DropdownMenu(
                    expanded = showModeMenu,
                    onDismissRequest = { showModeMenu = false },
                    containerColor = MariaColors.SurfaceElevated
                ) {
                    RoutingMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(str.routingLabel(mode), color = MariaColors.InkPrimary)
                                    Text(
                                        str.routingSubtitle(mode),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MariaColors.InkSecondary
                                    )
                                }
                            },
                            onClick = {
                                onRoutingModeChange(mode)
                                showModeMenu = false
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // Hero Hiddify-style 1-Tap Connect Ring
            CircularConnectRing(
                stage = progress.stage,
                progressFraction = progressFraction,
                onClick = onMainActionClick
            )

            Spacer(Modifier.height(18.dp))

            // Single concise status line
            Text(
                text = str.stageLabel(progress.stage),
                style = MaterialTheme.typography.headlineSmall,
                color = when (progress.stage) {
                    ConnectionStage.CONNECTED -> MariaColors.EmeraldSignal
                    ConnectionStage.ERROR -> MariaColors.CoralError
                    else -> MariaColors.InkPrimary
                },
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (progress.stage == ConnectionStage.IDLE && progress.message.startsWith("Tap to auto-discover")) {
                    str.tapToDiscoverHint
                } else {
                    progress.message
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MariaColors.InkSecondary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            // Live multi-stage progress bar while filtering
            AnimatedVisibility(visible = isWorking, enter = fadeIn(), exit = fadeOut()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                ) {
                    if (progress.total > 0) {
                        LinearProgressIndicator(
                            progress = { progressFraction.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = MariaColors.LuminousCyan,
                            trackColor = MariaColors.SurfaceElevated
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = MariaColors.ElectricViolet,
                            trackColor = MariaColors.SurfaceElevated
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${str.foundLabel} ${progress.stageStats.harvested}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.InkSecondary
                        )
                        Text(
                            text = "${str.tcpLabel} ${progress.stageStats.tcpPassed}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.InkSecondary
                        )
                        Text(
                            text = "${str.httpLabel} ${progress.stageStats.httpPassed}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.LuminousCyan
                        )
                        Text(
                            text = "${str.fastLabel} ${progress.stageStats.speedPassed}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.EmeraldSignal
                        )
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // Active Connected Node or Freedom Bridge + Service Reachability Badges + Live Sparkline
            if (progress.stage == ConnectionStage.CONNECTED && (activeNode != null || progress.activeDnaSummary.isNotBlank())) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MariaColors.GlassSurface,
                    border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.EmeraldSignal, 0.65f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeNode?.remark ?: (progress.activeNodeName ?: str.freedomBridgeName),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MariaColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (activeNode != null) {
                                        "${activeNode.protocol} • ${activeNode.host}:${activeNode.port} • ${activeNode.pingMs}ms"
                                    } else {
                                        progress.message
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MariaColors.InkSecondary
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MariaColors.ElectricViolet.copy(alpha = 0.2f)
                            ) {
                                Text(
                                    text = activeNode?.coreEnum()?.label ?: "PolyMorph",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MariaColors.LuminousCyan,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        TrafficSparkline(
                            samplesKbps = progress.speedHistoryKbps,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Rounded.ArrowDownward,
                                    contentDescription = "Download speed",
                                    tint = MariaColors.LuminousCyan,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = formatRate(progress.downloadBps),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                    color = MariaColors.InkPrimary
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Rounded.ArrowUpward,
                                    contentDescription = "Upload speed",
                                    tint = MariaColors.ElectricViolet,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = formatRate(progress.uploadBps),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                    color = MariaColors.InkPrimary
                                )
                            }
                        }

                        val svcMap = activeNode?.serviceMap().orEmpty()
                        if (progress.activeDnaSummary.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MariaColors.ObsidianBg,
                                    border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.35f)),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        text = "DNA: ${progress.activeDnaSummary}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                        color = MariaColors.LuminousCyan,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MariaColors.ElectricViolet.copy(alpha = 0.24f),
                                    border = BorderStroke(1.dp, MariaColors.ElectricViolet.copy(alpha = 0.55f)),
                                    modifier = Modifier
                                        .testTag("home_mutate_dna_button")
                                        .clickable(onClick = onMutateDna)
                                ) {
                                    Text(
                                        text = str.mutate,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MariaColors.InkPrimary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                        if (svcMap.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            ServiceReachabilityBadges(serviceMap = svcMap)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            // Simple quick-glance summary cards for beginners to jump into Proxies or Sources
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MariaColors.GlassSurface,
                    border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.LuminousCyan, 0.38f)),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_proxies_card")
                        .clickable(onClick = onOpenProxies)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = if (verifiedCount > 0) "$verifiedCount" else "$totalProxyCount",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MariaColors.LuminousCyan
                        )
                        Text(
                            text = if (verifiedCount == 0 && totalProxyCount > 0) str.tcpAliveNodes else str.verifiedNodes,
                            style = MaterialTheme.typography.labelMedium,
                            color = MariaColors.InkSecondary
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MariaColors.GlassSurface,
                    border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.ElectricViolet, 0.38f)),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_discover_card")
                        .clickable(onClick = onOpenDiscover)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = "$sourceCount",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MariaColors.ElectricViolet
                            )
                            Text(
                                text = str.autoSources,
                                style = MaterialTheme.typography.labelMedium,
                                color = MariaColors.InkSecondary
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Manage sources",
                            tint = MariaColors.InkMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            FuzzyCircleMiniBadge(
                snapshot = fuzzyCircle,
                isConnectedOrActive = progress.stage == ConnectionStage.CONNECTED || isWorking,
                onClick = onOpenDiscover
            )
            Spacer(Modifier.height(10.dp))
            AccessPassMiniCard(
                snapshot = accessPass,
                onOpenPass = onOpenAccessPass,
                onQuickShare = onQuickShareInvite
            )
        }
    }
}

private object ColorTokens {
    val topAtmosphere = androidx.compose.ui.graphics.Color(0xFF0E1428)
}

private fun formatRate(bytesPerSec: Long): String {
    val kb = bytesPerSec / 1024.0
    return if (kb >= 1024.0) String.format("%.1f MB/s", kb / 1024.0)
    else String.format("%.0f KB/s", kb)
}
