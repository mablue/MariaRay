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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.desktop.DesktopController
import com.mariaray.desktop.DesktopUiState
import com.mariaray.shared.engine.ProxySorter
import com.mariaray.shared.i18n.SharedStrings
import com.mariaray.shared.model.ProxySortFactor
import com.mariaray.shared.model.ProxySortMode
import com.mariaray.shared.model.ServiceStatus
import com.mariaray.shared.model.TwoFactorCombineMethod
import com.mariaray.shared.theme.MariaColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopProxiesScreen(
    state: DesktopUiState,
    strings: SharedStrings,
    controller: DesktopController,
    onCopyText: (String, String) -> Unit,
    onShowQr: (String, String) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var verifiedOnly by remember { mutableStateOf(false) }

    val filtered = remember(state.proxies, search, verifiedOnly) {
        val q = search.trim().lowercase()
        state.proxies.filter { p ->
            (!verifiedOnly || p.isVerified) && (
                q.isBlank() ||
                    p.remark.lowercase().contains(q) ||
                    p.host.lowercase().contains(q) ||
                    p.protocol.lowercase().contains(q) ||
                    p.exitCountry.lowercase().contains(q)
                )
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${strings.navProxies} (${filtered.size} / ${state.proxies.size})",
                style = MaterialTheme.typography.headlineSmall,
                color = MariaColors.InkPrimary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { controller.testAllProxies(24) },
                    enabled = !state.isBatchTesting && state.proxies.isNotEmpty(),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("proxies_batch_test_btn")
                ) {
                    Icon(Icons.Default.Speed, contentDescription = "Verify Top 24")
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.isBatchTesting) state.batchTestStatus.ifBlank { "Testing..." } else "Verify Top 24")
                }
                OutlinedButton(
                    onClick = {
                        val b64 = controller.exportProxiesBase64(filtered)
                        if (b64.isNotBlank()) onCopyText(b64, "Copied Base64 sub (${filtered.size} nodes)")
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("proxies_export_b64_btn")
                ) {
                    Text("Base64")
                }
                OutlinedButton(
                    onClick = {
                        val list = filtered.joinToString("\n") { it.rawUri }
                        if (list.isNotBlank()) onCopyText(list, "Copied ${filtered.size} proxies")
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("proxies_share_copy_all_btn")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = strings.copyAll)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.copyAll)
                }
                OutlinedButton(
                    onClick = {
                        val sample = filtered.take(12).joinToString("\n") { it.rawUri }
                        if (sample.isNotBlank()) onShowQr("${strings.shareList} (${filtered.take(12).size})", sample)
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("proxies_share_qr_btn")
                ) {
                    Icon(Icons.Default.Share, contentDescription = strings.shareList)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.showQr)
                }
                OutlinedButton(
                    onClick = { controller.clearAllProxies() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("proxies_clear_btn")
                ) {
                    Text(strings.clearAll, color = MariaColors.CoralError)
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(strings.searchProxiesHint) },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("proxies_search_input")
            )
            FilterChip(
                selected = verifiedOnly,
                onClick = { verifiedOnly = !verifiedOnly },
                label = { Text(strings.verifiedBadge) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("proxies_verified_only_chip")
            )
        }

        val sort = state.settings.sortConfig
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProxySortMode.entries.forEach { m ->
                FilterChip(
                    selected = sort.mode == m,
                    onClick = { controller.setSortConfig(sort.copy(mode = m)) },
                    label = { Text(m.shortLabel) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("sort_mode_${m.name}")
                )
            }
        }

        if (sort.mode == ProxySortMode.TWO_FACTOR) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ProxySortFactor.entries.forEach { f ->
                    FilterChip(
                        selected = sort.primaryFactor == f,
                        onClick = { controller.setSortConfig(sort.copy(primaryFactor = f)) },
                        label = { Text("1st: ${f.shortLabel}") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
                ProxySortFactor.entries.forEach { f ->
                    FilterChip(
                        selected = sort.secondaryFactor == f,
                        onClick = { controller.setSortConfig(sort.copy(secondaryFactor = f)) },
                        label = { Text("2nd: ${f.shortLabel}") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
                TwoFactorCombineMethod.entries.forEach { cm ->
                    FilterChip(
                        selected = sort.combineMethod == cm,
                        onClick = { controller.setSortConfig(sort.copy(combineMethod = cm)) },
                        label = { Text(cm.label) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(filtered, key = { it.fingerprint }) { node ->
                val isActive = state.progress.activeNodeId == node.fingerprint
                val svcMap = ProxySorter.parseServiceMap(node.unlockedServicesJson)
                val unlockedBadges = svcMap.filterValues { it == ServiceStatus.ACCESSIBLE }.keys.joinToString(", ") { it.shortBadge }

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isActive) MariaColors.SurfaceElevated else MariaColors.SurfaceNavy
                    ),
                    border = BorderStroke(1.dp, if (isActive) MariaColors.EmeraldSignal else MariaColors.BorderHairline),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${node.protocol} • ${node.remark}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MariaColors.InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${node.host}:${node.port} | ${node.preferredCore} | " +
                                    (if (node.pingMs > 0) "${node.pingMs}ms" else "untested") +
                                    (if (node.speedKbps > 0) " • ${node.speedKbps.toInt()} kbps" else "") +
                                    (if (node.exitCountry.isNotBlank()) " • ${node.exitCountry}" else ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (node.isVerified) MariaColors.LuminousCyan else MariaColors.InkSecondary
                            )
                            if (unlockedBadges.isNotBlank()) {
                                Text(
                                    "Unlocked: $unlockedBadges",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MariaColors.EmeraldSignal
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { controller.toggleFavorite(node.fingerprint) },
                                modifier = Modifier.testTag("fav_${node.fingerprint.take(6)}")
                            ) {
                                Icon(
                                    if (node.isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = "Favorite",
                                    tint = if (node.isFavorite) MariaColors.AmberWarning else MariaColors.InkSecondary
                                )
                            }
                            IconButton(
                                onClick = { controller.retestNode(node.fingerprint) },
                                modifier = Modifier.testTag("retest_${node.fingerprint.take(6)}")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = strings.testSelected, tint = MariaColors.InkSecondary)
                            }
                            IconButton(
                                onClick = { onCopyText(node.rawUri, "Copied ${node.remark}") },
                                modifier = Modifier.testTag("copy_${node.fingerprint.take(6)}")
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy URI", tint = MariaColors.InkSecondary)
                            }
                            IconButton(
                                onClick = { onShowQr(node.remark, node.rawUri) },
                                modifier = Modifier.testTag("qr_${node.fingerprint.take(6)}")
                            ) {
                                Icon(Icons.Default.QrCode2, contentDescription = strings.showQr, tint = MariaColors.LuminousCyan)
                            }
                            IconButton(
                                onClick = { controller.connectSpecificNode(node.fingerprint) },
                                modifier = Modifier.testTag("connect_${node.fingerprint.take(6)}")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = "Connect", tint = MariaColors.EmeraldSignal)
                            }
                            IconButton(
                                onClick = { controller.deleteProxy(node.fingerprint) },
                                modifier = Modifier.testTag("del_${node.fingerprint.take(6)}")
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MariaColors.CoralError)
                            }
                        }
                    }
                }
            }
        }
    }
}
