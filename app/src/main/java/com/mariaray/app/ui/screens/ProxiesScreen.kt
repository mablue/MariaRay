package com.mariaray.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.data.model.SanctionedService
import com.mariaray.app.data.model.ServiceStatus
import com.mariaray.app.ui.components.QrCodeDialog
import com.mariaray.app.ui.components.ServiceReachabilityBadges
import com.mariaray.app.ui.components.serviceIcon
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors

@Composable
fun ProxiesScreen(
    proxies: List<ProxyNodeEntity>,
    activeNodeId: String?,
    recheckingNodeId: String?,
    coreCaps: com.mariaray.app.core.engine.CoreCapabilities,
    serviceScanState: com.mariaray.app.ui.ServiceScanState,
    onScanServices: () -> Unit,
    onStopScanServices: () -> Unit = {},
    onConnectNode: (ProxyNodeEntity) -> Unit,
    onToggleFavorite: (ProxyNodeEntity) -> Unit,
    onRecheckServices: (ProxyNodeEntity) -> Unit,
    onEditConfig: (ProxyNodeEntity, String) -> Unit,
    onCopyUri: (String) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedService by remember { mutableStateOf<SanctionedService?>(null) }
    var qrNode by remember { mutableStateOf<ProxyNodeEntity?>(null) }
    var editNode by remember { mutableStateOf<ProxyNodeEntity?>(null) }

    val serviceCounts = remember(proxies) {
        SanctionedService.entries.associateWith { svc ->
            proxies.count { it.serviceMap()[svc] == ServiceStatus.ACCESSIBLE }
        }
    }

    val filtered = remember(proxies, searchQuery, selectedService) {
        proxies.filter { node ->
            val matchQuery = searchQuery.isBlank() ||
                node.remark.contains(searchQuery, ignoreCase = true) ||
                node.host.contains(searchQuery, ignoreCase = true) ||
                node.protocol.contains(searchQuery, ignoreCase = true)
            val matchSvc = selectedService == null ||
                node.serviceMap()[selectedService] == ServiceStatus.ACCESSIBLE
            matchQuery && matchSvc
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
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = "Proxies (${filtered.size})",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MariaColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Icons show verified access (Gemini, IG, WA, TG, AI Studio...)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MariaColors.InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (serviceScanState.isScanning) MariaColors.LuminousCyan.copy(alpha = 0.2f)
                        else MariaColors.ElectricViolet.copy(alpha = 0.22f),
                        border = BorderStroke(
                            1.dp,
                            if (serviceScanState.isScanning) MariaColors.LuminousCyan else MariaColors.ElectricViolet
                        ),
                        modifier = Modifier
                            .widthIn(min = 104.dp)
                            .testTag("scan_services_button")
                            .clickable(
                                onClick = if (serviceScanState.isScanning) onStopScanServices else onScanServices
                            )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (serviceScanState.isScanning) {
                                androidx.compose.material3.CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MariaColors.LuminousCyan
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Scan apps",
                                    tint = MariaColors.LuminousCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = when {
                                    serviceScanState.isScanning && serviceScanState.total > 0 ->
                                        "${serviceScanState.scanned}/${serviceScanState.total}"
                                    serviceScanState.isScanning -> "Probing..."
                                    else -> "Scan Apps"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MariaColors.InkPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    IconButton(
                        onClick = onClearAll,
                        modifier = Modifier.testTag("clear_proxies_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = "Clear cached proxies",
                            tint = MariaColors.InkSecondary
                        )
                    }
                }
            }

            if (!coreCaps.hasAnyCore) {
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MariaColors.AmberWarn.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, MariaColors.AmberWarn.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Native core .so not found for this device ABI (${android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}). Full VLESS/VMess/Trojan/HY2 probing & TUN require a matching ABI build.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MariaColors.AmberWarn,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            } else {
                androidx.compose.animation.AnimatedVisibility(
                    visible = serviceScanState.isScanning || serviceScanState.statusText.isNotBlank()
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text(
                            text = serviceScanState.statusText.ifBlank { "Scanning cached proxies..." },
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.LuminousCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false
                        )
                        if (serviceScanState.isScanning) {
                            Spacer(Modifier.height(4.dp))
                            if (serviceScanState.total > 0) {
                                androidx.compose.material3.LinearProgressIndicator(
                                    progress = {
                                        (serviceScanState.scanned.toFloat() / serviceScanState.total.toFloat())
                                            .coerceIn(0f, 1f)
                                    },
                                    modifier = Modifier.fillMaxWidth().height(3.dp),
                                    color = MariaColors.LuminousCyan,
                                    trackColor = MariaColors.SurfaceElevated
                                )
                            } else {
                                androidx.compose.material3.LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(3.dp),
                                    color = MariaColors.LuminousCyan,
                                    trackColor = MariaColors.SurfaceElevated
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search host, protocol (hy2, vless, tuic), remark...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_search_input")
            )

            Spacer(Modifier.height(8.dp))

            // Sanctioned & Censored Service Filter Chips with Live Counts
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedService == null,
                    onClick = { selectedService = null },
                    label = { Text("All (${proxies.size})") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MariaColors.ElectricViolet.copy(alpha = 0.25f),
                        selectedLabelColor = MariaColors.InkPrimary
                    )
                )
                SanctionedService.entries.forEach { svc ->
                    val cnt = serviceCounts[svc] ?: 0
                    FilterChip(
                        selected = selectedService == svc,
                        onClick = {
                            selectedService = if (selectedService == svc) null else svc
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = serviceIcon(svc),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text("${svc.displayName} ($cnt)") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MariaColors.EmeraldSignal.copy(alpha = 0.22f),
                            selectedLabelColor = MariaColors.InkPrimary
                        )
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    ) {
                        val svcName = selectedService?.displayName
                        Text(
                            text = if (svcName != null) "0 verified proxies for $svcName yet" else "No matching proxies yet",
                            style = MaterialTheme.typography.titleMedium,
                            color = MariaColors.InkPrimary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when {
                                svcName != null && !coreCaps.hasAnyCore ->
                                    "This local debug APK doesn't bundle libsingbox.so/libxray.so, so only direct SOCKS/HTTP nodes can be tested for $svcName here. Tap Scan Apps or use the GitHub Release APK."
                                svcName != null && serviceScanState.isScanning ->
                                    "Scanning cached proxies for $svcName now..."
                                svcName != null ->
                                    "Tap Scan Apps to check cached proxies for $svcName."
                                else -> "Tap Connect on Home to auto-discover & verify proxies."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MariaColors.InkSecondary
                        )
                        if (svcName != null) {
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = if (serviceScanState.isScanning) onStopScanServices else onScanServices
                                ) {
                                    Text(
                                        text = if (serviceScanState.isScanning) "Stop Scan" else "Scan Apps Now",
                                        color = MariaColors.LuminousCyan
                                    )
                                }
                                TextButton(onClick = { selectedService = null }) {
                                    Text("Show All (${proxies.size})", color = MariaColors.InkSecondary)
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(filtered, key = { it.fingerprint }) { node ->
                        val isActive = node.fingerprint == activeNodeId
                        ProxyNodeCard(
                            node = node,
                            isActive = isActive,
                            isRechecking = recheckingNodeId == node.fingerprint,
                            onConnect = { onConnectNode(node) },
                            onFavorite = { onToggleFavorite(node) },
                            onRecheck = { onRecheckServices(node) },
                            onQr = { qrNode = node },
                            onEdit = { editNode = node },
                            onCopy = { onCopyUri(node.rawUri) }
                        )
                    }
                }
            }
        }
    }

    qrNode?.let { n ->
        QrCodeDialog(
            title = n.remark,
            content = n.rawUri,
            onCopy = {
                onCopyUri(n.rawUri)
                qrNode = null
            },
            onDismiss = { qrNode = null }
        )
    }

    editNode?.let { n ->
        var draft by remember(n.fingerprint) { mutableStateOf(n.rawUri) }
        AlertDialog(
            onDismissRequest = { editNode = null },
            containerColor = MariaColors.SurfaceNavy,
            title = { Text("Inspect & Edit Config", color = MariaColors.InkPrimary) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    minLines = 5,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onEditConfig(n, draft)
                    editNode = null
                }) {
                    Text("Save", color = MariaColors.LuminousCyan)
                }
            },
            dismissButton = {
                TextButton(onClick = { editNode = null }) {
                    Text("Cancel", color = MariaColors.InkSecondary)
                }
            }
        )
    }
}

@Composable
private fun ProxyNodeCard(
    node: ProxyNodeEntity,
    isActive: Boolean,
    isRechecking: Boolean,
    onConnect: () -> Unit,
    onFavorite: () -> Unit,
    onRecheck: () -> Unit,
    onQr: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MariaColors.SurfaceNavy,
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) MariaColors.EmeraldSignal else MariaColors.BorderHairline
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onConnect)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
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
                        shape = RoundedCornerShape(8.dp),
                        color = MariaColors.ElectricViolet.copy(alpha = 0.22f)
                    ) {
                        Text(
                            text = node.protocolEnum().label,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MariaColors.LuminousCyan,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = node.remark,
                        style = MaterialTheme.typography.titleMedium,
                        color = MariaColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (node.pingMs > 0) {
                        Text(
                            text = "${node.pingMs}ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (node.pingMs < 400) MariaColors.EmeraldSignal else MariaColors.AmberWarn
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    if (node.speedKbps > 0) {
                        Text(
                            text = "${String.format("%.0f", node.speedKbps)} KB/s",
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.LuminousCyan
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = "${node.host}:${node.port} • ${node.transport}/${node.security} • ${node.coreEnum().label} • ${node.sourceLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = MariaColors.InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(10.dp))
            ServiceReachabilityBadges(
                serviceMap = node.serviceMap(),
                showUnknownPlaceholder = true
            )

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onFavorite, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = if (node.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Favorite proxy",
                        tint = if (node.isFavorite) MariaColors.CoralError else MariaColors.InkSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onRecheck, enabled = !isRechecking, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Check sanctioned services",
                        tint = if (isRechecking) MariaColors.LuminousCyan else MariaColors.InkSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onQr, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.QrCode2,
                        contentDescription = "QR code",
                        tint = MariaColors.InkSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "Edit config",
                        tint = MariaColors.InkSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onCopy, modifier = Modifier.size(38.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy config URI",
                        tint = MariaColors.InkSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isActive) MariaColors.EmeraldSignal else MariaColors.ElectricViolet,
                    modifier = Modifier.clickable(onClick = onConnect)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Connect node",
                            tint = MariaColors.InkPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (isActive) "Active" else "Use",
                            style = MaterialTheme.typography.labelMedium,
                            color = MariaColors.InkPrimary
                        )
                    }
                }
            }
        }
    }
}
