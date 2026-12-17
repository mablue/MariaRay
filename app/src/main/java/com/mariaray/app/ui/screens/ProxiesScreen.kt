package com.mariaray.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.mariaray.app.core.engine.ProxySorter
import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.data.model.ProxySortConfig
import com.mariaray.app.data.model.ProxySortFactor
import com.mariaray.app.data.model.ProxySortMode
import com.mariaray.app.data.model.SanctionedService
import com.mariaray.app.data.model.ServiceStatus
import com.mariaray.app.data.model.TwoFactorCombineMethod
import com.mariaray.app.ui.components.QrCodeDialog
import com.mariaray.app.ui.components.QrScannerDialog
import com.mariaray.app.ui.components.ServiceReachabilityBadges
import com.mariaray.app.ui.components.serviceIcon
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProxiesScreen(
    proxies: List<ProxyNodeEntity>,
    activeNodeId: String?,
    recheckingNodeId: String?,
    coreCaps: com.mariaray.app.core.engine.CoreCapabilities,
    serviceScanState: com.mariaray.app.ui.ServiceScanState,
    sortConfig: ProxySortConfig = ProxySortConfig(),
    requiredServices: Set<String> = emptySet(),
    onUpdateSortConfig: (ProxySortConfig) -> Unit = {},
    onScanServices: () -> Unit,
    onStopScanServices: () -> Unit = {},
    onConnectNode: (ProxyNodeEntity) -> Unit,
    onToggleFavorite: (ProxyNodeEntity) -> Unit,
    onRecheckServices: (ProxyNodeEntity) -> Unit,
    onEditConfig: (ProxyNodeEntity, String) -> Unit,
    onCopyUri: (String) -> Unit,
    onShareProxyList: (List<ProxyNodeEntity>, Boolean) -> Unit = { _, _ -> },
    onCopyProxyList: (List<ProxyNodeEntity>) -> Unit = {},
    onShareText: (String, String) -> Unit = { _, _ -> },
    onQrScanned: (String) -> Unit = {},
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val str = S
    var searchQuery by remember { mutableStateOf("") }
    var selectedService by remember { mutableStateOf<SanctionedService?>(null) }
    var showSortDialog by remember { mutableStateOf(false) }
    var showShareMenu by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    var qrPayload by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editNode by remember { mutableStateOf<ProxyNodeEntity?>(null) }

    val serviceMaps = remember(proxies) {
        proxies.associate { it.fingerprint to it.serviceMap() }
    }

    val serviceCounts = remember(proxies, serviceMaps) {
        SanctionedService.entries.associateWith { svc ->
            proxies.count { serviceMaps[it.fingerprint]?.get(svc) == ServiceStatus.ACCESSIBLE }
        }
    }

    val filteredAndSorted = remember(proxies, serviceMaps, searchQuery, selectedService, sortConfig, requiredServices) {
        val matching = proxies.filter { node ->
            val matchQuery = searchQuery.isBlank() ||
                node.remark.contains(searchQuery, ignoreCase = true) ||
                node.host.contains(searchQuery, ignoreCase = true) ||
                node.protocol.contains(searchQuery, ignoreCase = true)
            val matchSvc = selectedService == null ||
                serviceMaps[node.fingerprint]?.get(selectedService) == ServiceStatus.ACCESSIBLE
            matchQuery && matchSvc
        }
        ProxySorter.sort(
            nodes = matching,
            config = sortConfig,
            serviceMaps = serviceMaps,
            requiredServices = requiredServices
        )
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
                        text = "${str.proxiesTitlePrefix} (${filteredAndSorted.size})",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MariaColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = str.proxiesSubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MariaColors.InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (serviceScanState.isScanning) MariaColors.LuminousCyan.copy(alpha = 0.2f)
                    else MariaColors.ElectricViolet.copy(alpha = 0.22f),
                    border = BorderStroke(
                        1.dp,
                        if (serviceScanState.isScanning) MariaColors.LuminousCyan else MariaColors.ElectricViolet
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 104.dp, minHeight = 48.dp)
                        .testTag("scan_services_button")
                        .clickable(
                            onClick = if (serviceScanState.isScanning) onStopScanServices else onScanServices
                        )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
                                serviceScanState.isScanning -> str.probing
                                else -> str.scanApps
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MariaColors.InkPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MariaColors.SurfaceNavy,
                    border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("scan_qr_proxies_button")
                        .clickable { showQrScanner = true }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = str.scanQr,
                            tint = MariaColors.LuminousCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = str.scanQr,
                            style = MaterialTheme.typography.labelMedium,
                            color = MariaColors.InkPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Box {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MariaColors.SurfaceNavy,
                        border = BorderStroke(
                            1.dp,
                            if (proxies.isNotEmpty()) MariaColors.EmeraldSignal.copy(alpha = 0.45f)
                            else MariaColors.BorderHairline
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("share_proxies_button")
                            .clickable(enabled = proxies.isNotEmpty()) { showShareMenu = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = str.shareProxyList,
                                tint = if (proxies.isNotEmpty()) MariaColors.EmeraldSignal else MariaColors.InkMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = str.shareProxyList,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (proxies.isNotEmpty()) MariaColors.InkPrimary else MariaColors.InkMuted,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showShareMenu,
                        onDismissRequest = { showShareMenu = false },
                        containerColor = MariaColors.SurfaceElevated
                    ) {
                        val visibleList = filteredAndSorted
                        val exportSource = visibleList.ifEmpty { proxies }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = String.format(str.shareCurrentListFmt, visibleList.size),
                                    color = MariaColors.InkPrimary
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Rounded.Share, contentDescription = null, tint = MariaColors.EmeraldSignal)
                            },
                            enabled = visibleList.isNotEmpty(),
                            modifier = Modifier.testTag("share_visible_proxies_item"),
                            onClick = {
                                showShareMenu = false
                                onShareProxyList(visibleList, false)
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = String.format(str.shareAllVerifiedFmt, proxies.size),
                                    color = MariaColors.InkPrimary
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Rounded.Share, contentDescription = null, tint = MariaColors.LuminousCyan)
                            },
                            enabled = proxies.isNotEmpty(),
                            modifier = Modifier.testTag("share_all_proxies_item"),
                            onClick = {
                                showShareMenu = false
                                onShareProxyList(proxies, false)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(str.shareBase64Sub, color = MariaColors.InkPrimary) },
                            leadingIcon = {
                                Icon(Icons.Rounded.Share, contentDescription = null, tint = MariaColors.ElectricViolet)
                            },
                            enabled = exportSource.isNotEmpty(),
                            modifier = Modifier.testTag("share_base64_proxies_item"),
                            onClick = {
                                showShareMenu = false
                                onShareProxyList(exportSource, true)
                            }
                        )
                        HorizontalDivider(color = MariaColors.BorderHairline)
                        DropdownMenuItem(
                            text = { Text(str.copyAllLinks, color = MariaColors.InkPrimary) },
                            leadingIcon = {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = MariaColors.LuminousCyan)
                            },
                            enabled = exportSource.isNotEmpty(),
                            modifier = Modifier.testTag("copy_all_proxies_item"),
                            onClick = {
                                showShareMenu = false
                                onCopyProxyList(exportSource)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(str.listQrCode, color = MariaColors.InkPrimary) },
                            leadingIcon = {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = MariaColors.InkPrimary)
                            },
                            enabled = exportSource.isNotEmpty(),
                            modifier = Modifier.testTag("qr_list_proxies_item"),
                            onClick = {
                                showShareMenu = false
                                val qrLines = buildString {
                                    for (node in exportSource) {
                                        val next = node.rawUri.trim()
                                        if (next.isEmpty()) continue
                                        if (length + next.length + 1 > 1800) break
                                        if (isNotEmpty()) append('\n')
                                        append(next)
                                    }
                                }.ifBlank { exportSource.firstOrNull()?.rawUri.orEmpty() }
                                if (qrLines.isNotBlank()) {
                                    qrPayload = str.shareProxyList to qrLines
                                }
                            }
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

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

            if (!coreCaps.hasAnyCore) {
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MariaColors.AmberWarn.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, MariaColors.AmberWarn.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = String.format(str.noNativeCoreBannerFmt, android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"),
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
                            text = serviceScanState.statusText.ifBlank { str.scanningCachedProxies },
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(str.searchProxiesHint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("proxy_search_input")
                )

                val isCustomSort = sortConfig.mode != ProxySortMode.SMART || !sortConfig.pinFavorites
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (sortConfig.mode == ProxySortMode.TWO_FACTOR) {
                        MariaColors.LuminousCyan.copy(alpha = 0.16f)
                    } else if (isCustomSort) {
                        MariaColors.ElectricViolet.copy(alpha = 0.2f)
                    } else {
                        MariaColors.SurfaceNavy
                    },
                    border = BorderStroke(
                        1.dp,
                        if (sortConfig.mode == ProxySortMode.TWO_FACTOR) MariaColors.LuminousCyan
                        else if (isCustomSort) MariaColors.ElectricViolet
                        else MariaColors.BorderHairline
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 52.dp)
                        .testTag("proxy_sort_button")
                        .clickable { showSortDialog = true }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = "Sort proxies",
                            tint = if (sortConfig.mode == ProxySortMode.TWO_FACTOR) MariaColors.LuminousCyan
                            else MariaColors.InkPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = str.formatSortButton(
                                sortConfig.mode,
                                sortConfig.primaryFactor,
                                sortConfig.secondaryFactor,
                                sortConfig.descending
                            ),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MariaColors.InkPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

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
                    label = { Text("${str.allLabel} (${proxies.size})") },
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

            if (filteredAndSorted.isEmpty()) {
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
                            text = if (svcName != null) String.format(str.noVerifiedForServiceFmt, svcName) else str.noMatchingProxiesYet,
                            style = MaterialTheme.typography.titleMedium,
                            color = MariaColors.InkPrimary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when {
                                svcName != null && !coreCaps.hasAnyCore ->
                                    String.format(
                                        str.noNativeCoreServiceFmt,
                                        android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
                                        svcName
                                    )
                                svcName != null && serviceScanState.isScanning ->
                                    String.format(str.scanningForServiceFmt, svcName)
                                svcName != null ->
                                    String.format(str.tapScanForServiceFmt, svcName)
                                else -> str.tapConnectHomeHint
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
                                        text = if (serviceScanState.isScanning) str.stopScan else str.scanAppsNow,
                                        color = MariaColors.LuminousCyan
                                    )
                                }
                                TextButton(onClick = { selectedService = null }) {
                                    Text("${str.showAll} (${proxies.size})", color = MariaColors.InkSecondary)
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
                    items(filteredAndSorted, key = { it.fingerprint }) { node ->
                        val isActive = node.fingerprint == activeNodeId
                        ProxyNodeCard(
                            node = node,
                            serviceMap = serviceMaps[node.fingerprint].orEmpty(),
                            isActive = isActive,
                            isRechecking = recheckingNodeId == node.fingerprint,
                            onConnect = { onConnectNode(node) },
                            onFavorite = { onToggleFavorite(node) },
                            onRecheck = { onRecheckServices(node) },
                            onQr = { qrPayload = node.remark to node.rawUri },
                            onEdit = { editNode = node },
                            onCopy = { onCopyUri(node.rawUri) },
                            onShare = { onShareText(node.remark, node.rawUri) }
                        )
                    }
                }
            }
        }
    }

    qrPayload?.let { (title, content) ->
        QrCodeDialog(
            title = title,
            content = content,
            onCopy = {
                onCopyUri(content)
                qrPayload = null
            },
            onShare = {
                onShareText(title, content)
                qrPayload = null
            },
            onDismiss = { qrPayload = null }
        )
    }

    if (showQrScanner) {
        QrScannerDialog(
            onResult = { scanned ->
                showQrScanner = false
                onQrScanned(scanned)
            },
            onDismiss = { showQrScanner = false }
        )
    }

    editNode?.let { n ->
        var draft by remember(n.fingerprint) { mutableStateOf(n.rawUri) }
        AlertDialog(
            onDismissRequest = { editNode = null },
            containerColor = MariaColors.SurfaceNavy,
            title = { Text(str.inspectEditConfig, color = MariaColors.InkPrimary) },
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
                    Text(str.save, color = MariaColors.LuminousCyan)
                }
            },
            dismissButton = {
                TextButton(onClick = { editNode = null }) {
                    Text(str.cancel, color = MariaColors.InkSecondary)
                }
            }
        )
    }
    if (showSortDialog) {
        ProxySortDialog(
            initialConfig = sortConfig,
            onApply = { updated ->
                onUpdateSortConfig(updated)
                showSortDialog = false
            },
            onDismiss = { showSortDialog = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProxySortDialog(
    initialConfig: ProxySortConfig,
    onApply: (ProxySortConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val str = S
    var draft by remember(initialConfig) { mutableStateOf(initialConfig) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MariaColors.SurfaceNavy,
        title = {
            Text(
                text = str.sortDialogTitle,
                color = MariaColors.InkPrimary,
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = str.sortTypeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MariaColors.LuminousCyan
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ProxySortMode.entries.forEach { mode ->
                        FilterChip(
                            selected = draft.mode == mode,
                            onClick = { draft = draft.copy(mode = mode) },
                            label = { Text(str.sortModeLabel(mode), maxLines = 1) },
                            modifier = Modifier.testTag("sort_mode_${mode.name.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MariaColors.ElectricViolet.copy(alpha = 0.3f),
                                selectedLabelColor = MariaColors.InkPrimary
                            )
                        )
                    }
                }

                Text(
                    text = str.quickTwoFactorPresets,
                    style = MaterialTheme.typography.labelMedium,
                    color = MariaColors.LuminousCyan
                )
                val presets = listOf(
                    str.presetPingSpeed to (ProxySortFactor.PING to ProxySortFactor.SPEED),
                    str.presetAppsSpeed to (ProxySortFactor.UNLOCKED_APPS to ProxySortFactor.SPEED),
                    str.presetPingApps to (ProxySortFactor.PING to ProxySortFactor.UNLOCKED_APPS),
                    str.presetSpeedRecent to (ProxySortFactor.SPEED to ProxySortFactor.RECENT)
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { (title, pair) ->
                        val isPresetActive = draft.mode == ProxySortMode.TWO_FACTOR &&
                            draft.primaryFactor == pair.first &&
                            draft.secondaryFactor == pair.second
                        FilterChip(
                            selected = isPresetActive,
                            onClick = {
                                draft = draft.copy(
                                    mode = ProxySortMode.TWO_FACTOR,
                                    primaryFactor = pair.first,
                                    secondaryFactor = pair.second,
                                    descending = false
                                )
                            },
                            label = { Text(title, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MariaColors.LuminousCyan.copy(alpha = 0.24f),
                                selectedLabelColor = MariaColors.InkPrimary
                            )
                        )
                    }
                }

                if (draft.mode == ProxySortMode.TWO_FACTOR) {
                    Text(
                        text = str.factor1Primary,
                        style = MaterialTheme.typography.labelMedium,
                        color = MariaColors.EmeraldSignal
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ProxySortFactor.entries.forEach { factor ->
                            FilterChip(
                                selected = draft.primaryFactor == factor,
                                onClick = {
                                    draft = if (draft.secondaryFactor == factor) {
                                        draft.copy(primaryFactor = factor, secondaryFactor = draft.primaryFactor)
                                    } else {
                                        draft.copy(primaryFactor = factor)
                                    }
                                },
                                label = { Text(str.sortFactorShort(factor), maxLines = 1) },
                                modifier = Modifier.testTag("sort_f1_${factor.name.lowercase()}"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MariaColors.EmeraldSignal.copy(alpha = 0.25f),
                                    selectedLabelColor = MariaColors.InkPrimary
                                )
                            )
                        }
                    }

                    Text(
                        text = str.factor2Secondary,
                        style = MaterialTheme.typography.labelMedium,
                        color = MariaColors.LuminousCyan
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ProxySortFactor.entries.forEach { factor ->
                            FilterChip(
                                selected = draft.secondaryFactor == factor,
                                onClick = {
                                    draft = if (draft.primaryFactor == factor) {
                                        draft.copy(secondaryFactor = factor, primaryFactor = draft.secondaryFactor)
                                    } else {
                                        draft.copy(secondaryFactor = factor)
                                    }
                                },
                                label = { Text(str.sortFactorShort(factor), maxLines = 1) },
                                modifier = Modifier.testTag("sort_f2_${factor.name.lowercase()}"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MariaColors.LuminousCyan.copy(alpha = 0.25f),
                                    selectedLabelColor = MariaColors.InkPrimary
                                )
                            )
                        }
                    }

                    Text(
                        text = str.combineFormulaLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MariaColors.InkSecondary
                    )
                    TwoFactorCombineMethod.entries.forEach { method ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { draft = draft.copy(combineMethod = method) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = draft.combineMethod == method,
                                onClick = { draft = draft.copy(combineMethod = method) }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(str.combineLabel(method), style = MaterialTheme.typography.labelMedium, color = MariaColors.InkPrimary)
                                Text(str.combineDesc(method), style = MaterialTheme.typography.labelSmall, color = MariaColors.InkMuted)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = str.pinFavoritesFirst,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MariaColors.InkPrimary
                    )
                    Switch(
                        checked = draft.pinFavorites,
                        onCheckedChange = { draft = draft.copy(pinFavorites = it) },
                        modifier = Modifier.testTag("sort_pin_favorites")
                    )
                }

                if (draft.mode != ProxySortMode.SMART) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = str.reverseOrder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MariaColors.InkPrimary
                        )
                        Switch(
                            checked = draft.descending,
                            onCheckedChange = { draft = draft.copy(descending = it) },
                            modifier = Modifier.testTag("sort_reverse_order")
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onApply(draft) },
                modifier = Modifier.testTag("sort_apply_button")
            ) {
                Text(str.applySort, color = MariaColors.LuminousCyan)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(str.cancel, color = MariaColors.InkSecondary)
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProxyNodeCard(
    node: ProxyNodeEntity,
    serviceMap: Map<SanctionedService, ServiceStatus>,
    isActive: Boolean,
    isRechecking: Boolean,
    onConnect: () -> Unit,
    onFavorite: () -> Unit,
    onRecheck: () -> Unit,
    onQr: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit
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
                serviceMap = serviceMap,
                showUnknownPlaceholder = true
            )

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.Start,
                    verticalArrangement = Arrangement.Center
                ) {
                    IconButton(onClick = onFavorite) {
                        Icon(
                            imageVector = if (node.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "Favorite proxy",
                            tint = if (node.isFavorite) MariaColors.CoralError else MariaColors.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onRecheck, enabled = !isRechecking) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Check sanctioned services",
                            tint = if (isRechecking) MariaColors.LuminousCyan else MariaColors.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onQr) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = "QR code",
                            tint = MariaColors.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onShare) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = S.share,
                            tint = MariaColors.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit config",
                            tint = MariaColors.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onCopy) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy config URI",
                            tint = MariaColors.InkSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isActive) MariaColors.EmeraldSignal else MariaColors.ElectricViolet,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(onClick = onConnect)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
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
                            text = if (isActive) S.active else S.use,
                            style = MaterialTheme.typography.labelMedium,
                            color = MariaColors.InkPrimary
                        )
                    }
                }
            }
        }
    }
}
