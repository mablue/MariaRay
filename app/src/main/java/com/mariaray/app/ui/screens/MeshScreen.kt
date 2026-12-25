package com.mariaray.app.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.ListAlt
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mariaray.app.core.mesh.MeshConnectionTier
import com.mariaray.app.core.mesh.MeshRelayState
import com.mariaray.app.core.mesh.RelayLinkStatus
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.data.local.BridgeProfileEntity
import com.mariaray.app.data.local.MeshChannelEntity
import com.mariaray.app.data.local.MeshEventEntity
import com.mariaray.app.data.local.MeshPeerEntity
import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.ui.components.QrCodeDialog
import com.mariaray.app.ui.components.QrScannerDialog
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MeshScreen(
    meshState: MeshRelayState,
    channels: List<MeshChannelEntity>,
    selectedChannelId: String,
    events: List<MeshEventEntity>,
    peers: List<MeshPeerEntity>,
    bridges: List<BridgeProfileEntity>,
    proxies: List<ProxyNodeEntity> = emptyList(),
    totalEventsCount: Int,
    meshSelfTestReport: String = "",
    isRunningMeshTest: Boolean = false,
    onSelectChannel: (String) -> Unit,
    onToggleRelay: (Boolean) -> Unit,
    onToggleFreedomBridge: (Boolean) -> Unit,
    onConnectBridge: (String) -> Unit,
    onDeleteBridge: (String) -> Unit,
    onSyncNow: () -> Unit,
    onRunMeshSelfTest: () -> Unit = {},
    onClearMeshSelfTest: () -> Unit = {},
    onAddCustomRelay: (String) -> Unit = {},
    onRemoveCustomRelay: (String) -> Unit = {},
    onShareText: (String) -> Unit = {},
    onSendMessage: (String, Boolean) -> Unit,
    onShareBestSingleProxy: (String) -> Unit = { onSendMessage(it, true) },
    onShareSpecificSingleProxy: (String, ProxyNodeEntity) -> Unit = { msg, _ -> onSendMessage(msg, true) },
    onShareAllProxies: (String) -> Unit = { onSendMessage(it, true) },
    onCreateChannel: (String, Boolean) -> Unit,
    onImportInviteOrPeer: (String) -> Unit,
    onRemovePeer: (String) -> Unit,
    onBuildRoomInviteUri: (MeshChannelEntity) -> String,
    onBuildMyPeerInviteUri: () -> String,
    onImportProxyAndConnect: (String) -> Unit,
    onImportProxyList: (List<String>, Boolean) -> Unit = { uris, _ -> uris.firstOrNull()?.let(onImportProxyAndConnect) },
    onScanQrResult: (String, String) -> Unit = { raw, target ->
        if (target == "relay") onAddCustomRelay(raw) else onImportInviteOrPeer(raw)
    },
    onUpdateAlias: (String) -> Unit,
    onRegenerateIdentity: () -> Unit = {},
    onCopy: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val str = S
    val context = LocalContext.current
    var subTab by remember { mutableIntStateOf(0) } // 0 = Chat, 1 = Peers & Tools
    var draftText by remember { mutableStateOf("") }
    var showJoinDialog by remember { mutableStateOf(false) }
    var showNewRoomDialog by remember { mutableStateOf(false) }
    var showBtBeaconDialog by remember { mutableStateOf(false) }
    var showIdentityDialog by remember { mutableStateOf(false) }
    var showGuardMenu by remember { mutableStateOf(false) }
    var showPickProxyDialog by remember { mutableStateOf(false) }
    var qrScanTarget by remember { mutableStateOf<String?>(null) }
    var qrPayload by remember { mutableStateOf<Pair<String, String>?>(null) }

    val activeChannel = channels.firstOrNull { it.channelId == selectedChannelId } ?: channels.firstOrNull()
    val listState = rememberLazyListState()

    LaunchedEffect(events.size, selectedChannelId) {
        if (events.isNotEmpty()) {
            listState.animateScrollToItem(events.lastIndex)
        }
    }

    val tierColor = when (meshState.connectionTier) {
        MeshConnectionTier.PUBLIC_RELAY_VPN,
        MeshConnectionTier.PUBLIC_RELAY_DIRECT,
        MeshConnectionTier.LAN_MESH -> MariaColors.EmeraldSignal
        MeshConnectionTier.CONNECTING -> MariaColors.LuminousCyan
        MeshConnectionTier.LOCAL_ONLY -> MariaColors.ElectricViolet
        MeshConnectionTier.DISCONNECTED -> MariaColors.InkMuted
    }

    val tierText = when (meshState.connectionTier) {
        MeshConnectionTier.DISCONNECTED -> str.meshRelayPaused
        MeshConnectionTier.CONNECTING -> str.meshConnectingRelays
        MeshConnectionTier.PUBLIC_RELAY_VPN -> String.format(str.meshConnectedPublicVpnFmt, meshState.connectedPublicRelays)
        MeshConnectionTier.PUBLIC_RELAY_DIRECT -> String.format(str.meshConnectedPublicDirectFmt, meshState.connectedPublicRelays)
        MeshConnectionTier.LAN_MESH -> String.format(str.meshConnectedLanFmt, meshState.connectedLanPeers)
        MeshConnectionTier.LOCAL_ONLY -> if (meshState.isSyncing) str.meshConnectingRelays else str.meshLocalReadyNoPeers
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Simple, clear status + editable Anonymous ID + 1-tap Fallback Connect
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MariaColors.GlassSurface,
                border = BorderStroke(
                    1.dp,
                    MariaColors.glassBorderBrush(
                        accent = if (meshState.isRunning) tierColor else MariaColors.ElectricViolet,
                        strength = if (meshState.isRunning) 0.56f else 0.34f
                    )
                ),
                modifier = Modifier.fillMaxWidth()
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
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(tierColor)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = str.meshTitle,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MariaColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = tierText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tierColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (meshState.isRunning) {
                                    val liveEp = meshState.dynamicPublicEndpoint.ifBlank { meshState.primaryEndpoint }
                                    val beaconTag = if (meshState.udpBeaconActive) "UDP :4849 ON" else "UDP"
                                    Text(
                                        text = "$beaconTag • ${meshState.natSummary} • $liveEp",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFamily
                                        ),
                                        color = MariaColors.InkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (meshState.lastSyncMessage.isNotBlank()) {
                                        Text(
                                            text = meshState.lastSyncMessage,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MariaColors.InkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        Switch(
                            checked = meshState.isRunning,
                            onCheckedChange = onToggleRelay,
                            modifier = Modifier.testTag("mesh_relay_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MariaColors.ObsidianBg,
                                checkedTrackColor = MariaColors.EmeraldSignal
                            )
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    val isMeshOnline = meshState.isRunning && meshState.connectionTier in setOf(
                        MeshConnectionTier.PUBLIC_RELAY_VPN,
                        MeshConnectionTier.PUBLIC_RELAY_DIRECT,
                        MeshConnectionTier.LAN_MESH
                    )

                    // Editable Anonymous ID chip + Primary Fallback Connect / Sync Button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MariaColors.SurfaceElevated,
                            border = BorderStroke(1.dp, MariaColors.BorderHairline),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("mesh_edit_identity_button")
                                .clickable { showIdentityDialog = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Person,
                                    contentDescription = str.meshEditIdentity,
                                    tint = MariaColors.LuminousCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = meshState.identityAlias.ifBlank { "Anon" },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MariaColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "#${meshState.identityShortPub.take(6)}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                    color = MariaColors.InkMuted,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = str.meshEditIdentity,
                                    tint = MariaColors.InkSecondary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }

                        Button(
                            onClick = onSyncNow,
                            enabled = !meshState.isSyncing,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isMeshOnline) {
                                    MariaColors.EmeraldSignal.copy(alpha = 0.22f)
                                } else {
                                    MariaColors.ElectricViolet
                                },
                                contentColor = if (isMeshOnline) {
                                    MariaColors.EmeraldSignal
                                } else {
                                    MariaColors.InkPrimary
                                }
                            ),
                            border = if (isMeshOnline) {
                                BorderStroke(1.dp, MariaColors.EmeraldSignal.copy(alpha = 0.55f))
                            } else null,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("mesh_sync_button")
                        ) {
                            val btnLabel = when {
                                meshState.isSyncing -> str.meshTestingWait
                                isMeshOnline -> str.meshSync
                                else -> str.meshAutoConnect
                            }
                            if (meshState.isSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = if (isMeshOnline) MariaColors.EmeraldSignal else MariaColors.InkPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = if (isMeshOnline) Icons.Rounded.Refresh else Icons.Rounded.PlayArrow,
                                    contentDescription = btnLabel,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = btnLabel,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = str.meshFallbackTiersLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.InkMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = onRunMeshSelfTest,
                            enabled = !isRunningMeshTest,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.55f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("mesh_self_test_button")
                        ) {
                            if (isRunningMeshTest) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MariaColors.LuminousCyan
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.FactCheck,
                                    contentDescription = str.meshTestAndCopy,
                                    tint = MariaColors.LuminousCyan,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (isRunningMeshTest) str.meshTestingWait else str.meshTestAndCopy,
                                style = MaterialTheme.typography.labelMedium,
                                color = MariaColors.LuminousCyan,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Clean 2-tab switcher: Chat vs Network & Tools
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = subTab == 0,
                    onClick = { subTab = 0 },
                    label = {
                        Text(
                            "${str.meshChannelsChat} (${channels.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.weight(1f),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MariaColors.ElectricViolet.copy(alpha = 0.25f),
                        selectedLabelColor = MariaColors.InkPrimary
                    )
                )
                FilterChip(
                    selected = subTab == 1,
                    onClick = { subTab = 1 },
                    label = {
                        Text(
                            "${str.meshPeersBridges} (${meshState.connectedPublicRelays + peers.size + bridges.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.weight(1f),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MariaColors.LuminousCyan.copy(alpha = 0.22f),
                        selectedLabelColor = MariaColors.InkPrimary
                    )
                )
            }

            Spacer(Modifier.height(8.dp))

            if (subTab == 0) {
                // Channel Selector Strip + quick Join & New Room pills
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    channels.forEach { ch ->
                        val selected = ch.channelId == activeChannel?.channelId
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectChannel(ch.channelId) },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (ch.isPrivate) Icons.Rounded.Lock else Icons.Rounded.Public,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = { Text(ch.name, maxLines = 1, softWrap = false) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = if (ch.isPrivate) {
                                    MariaColors.EmeraldSignal.copy(alpha = 0.22f)
                                } else {
                                    MariaColors.ElectricViolet.copy(alpha = 0.26f)
                                },
                                selectedLabelColor = MariaColors.InkPrimary
                            )
                        )
                    }
                    MeshActionPill(
                        icon = Icons.Rounded.GroupAdd,
                        label = str.meshNewGroup,
                        tag = "mesh_new_group_button",
                        onClick = { showNewRoomDialog = true }
                    )
                    MeshActionPill(
                        icon = Icons.Rounded.Add,
                        label = str.meshJoinPeer,
                        tag = "mesh_join_button",
                        onClick = { showJoinDialog = true }
                    )
                    MeshActionPill(
                        icon = Icons.Rounded.QrCodeScanner,
                        label = str.scanQr,
                        tag = "mesh_scan_qr_button",
                        onClick = { qrScanTarget = "auto" }
                    )
                }

                if (activeChannel != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeChannel.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (activeChannel.isPrivate) {
                            TextButton(
                                onClick = {
                                    val uri = onBuildRoomInviteUri(activeChannel)
                                    qrPayload = "${str.inviteKey}: ${activeChannel.name}" to uri
                                }
                            ) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(str.inviteKey, color = MariaColors.EmeraldSignal)
                            }
                        }
                    }
                }

                // Event Feed
                if (events.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(20.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CellTower,
                                contentDescription = null,
                                tint = tierColor,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = String.format(str.noMessagesYetFmt, activeChannel?.name ?: ""),
                                style = MaterialTheme.typography.titleMedium,
                                color = MariaColors.InkPrimary
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = str.noMessagesDesc,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MariaColors.InkSecondary
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 6.dp)
                    ) {
                        items(events, key = { it.eventId }) { ev ->
                            MeshEventBubble(
                                event = ev,
                                isSelf = ev.authorId.startsWith(meshState.identityShortPub),
                                onImportAllProxies = { uris -> onImportProxyList(uris, false) },
                                onImportAndConnectOne = { uri -> onImportProxyAndConnect(uri) },
                                onCopy = { onCopy(ev.plaintext, "Copied message") }
                            )
                        }
                    }
                }

                // Message & Proxy-Drop Composer
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        placeholder = { Text(str.meshMessageHint) },
                        maxLines = 3,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mesh_message_input")
                    )
                    Box {
                        IconButton(
                            onClick = { showGuardMenu = true },
                            modifier = Modifier.testTag("mesh_drop_proxy_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = str.shareProxyList,
                                tint = MariaColors.EmeraldSignal
                            )
                        }
                        DropdownMenu(
                            expanded = showGuardMenu,
                            onDismissRequest = { showGuardMenu = false },
                            containerColor = MariaColors.SurfaceElevated
                        ) {
                            DropdownMenuItem(
                                text = { Text(str.meshGuardShareBest, color = MariaColors.InkPrimary) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = MariaColors.EmeraldSignal)
                                },
                                enabled = proxies.isNotEmpty(),
                                modifier = Modifier.testTag("mesh_guard_best_single_item"),
                                onClick = {
                                    showGuardMenu = false
                                    onShareBestSingleProxy(draftText)
                                    draftText = ""
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(str.meshGuardPickSingle, color = MariaColors.InkPrimary) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = MariaColors.LuminousCyan)
                                },
                                enabled = proxies.isNotEmpty(),
                                modifier = Modifier.testTag("mesh_guard_pick_single_item"),
                                onClick = {
                                    showGuardMenu = false
                                    showPickProxyDialog = true
                                }
                            )
                            HorizontalDivider(color = MariaColors.BorderHairline)
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = String.format(str.meshGuardAllListFmt, proxies.size),
                                        color = MariaColors.InkPrimary
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Rounded.ListAlt, contentDescription = null, tint = MariaColors.ElectricViolet)
                                },
                                enabled = proxies.isNotEmpty(),
                                modifier = Modifier.testTag("mesh_guard_all_list_item"),
                                onClick = {
                                    showGuardMenu = false
                                    onShareAllProxies(draftText)
                                    draftText = ""
                                }
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MariaColors.ElectricViolet,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .testTag("mesh_send_button")
                            .clickable {
                                if (draftText.isNotBlank()) {
                                    onSendMessage(draftText, false)
                                    draftText = ""
                                }
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Send mesh message",
                                tint = MariaColors.InkPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            } else {
                // Tab 1: Peers, Public Relays, Freedom Bridge & Offline Tools
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MeshActionPill(
                                icon = Icons.Rounded.QrCodeScanner,
                                label = str.scanQr,
                                tag = "mesh_tab1_scan_qr_button",
                                onClick = { qrScanTarget = "auto" }
                            )
                            MeshActionPill(
                                icon = Icons.Rounded.Add,
                                label = str.meshJoinPeer,
                                tag = "mesh_join_button",
                                onClick = { showJoinDialog = true }
                            )
                            MeshActionPill(
                                icon = Icons.Rounded.QrCode2,
                                label = str.meshMyQr,
                                tag = "mesh_qr_button",
                                onClick = { qrPayload = str.meshMyQr to onBuildMyPeerInviteUri() }
                            )
                            MeshActionPill(
                                icon = Icons.Rounded.Bluetooth,
                                label = str.meshBtBeacon,
                                tag = "mesh_bt_beacon_button",
                                onClick = { showBtBeaconDialog = true }
                            )
                            MeshActionPill(
                                icon = Icons.Rounded.GroupAdd,
                                label = str.meshNewGroup,
                                tag = "mesh_new_group_button",
                                onClick = { showNewRoomDialog = true }
                            )
                        }
                    }

                    if (meshState.isRunning) {
                        val hubEp = meshState.primaryEndpoint.ifBlank { "127.0.0.1:${meshState.port}" }
                        val hubUrl = "ws://$hubEp"
                        val wanEp = meshState.dynamicPublicEndpoint.takeIf { it.isNotBlank() && it != hubEp }
                        val v6Ep = meshState.globalIpv6Endpoint.takeIf {
                            it.isNotBlank() && it != hubEp && it != wanEp
                        }
                        item {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MariaColors.GlassSurface,
                                border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.LuminousCyan, 0.48f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = str.meshHomeHubTitle,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MariaColors.LuminousCyan,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = (if (meshState.udpBeaconActive) MariaColors.EmeraldSignal else MariaColors.ElectricViolet)
                                                .copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = if (meshState.udpBeaconActive) "UDP :4849 • ${meshState.natSummary}" else meshState.natSummary,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                                color = if (meshState.udpBeaconActive) MariaColors.EmeraldSignal else MariaColors.LuminousCyan,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = str.meshHomeHubDesc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MariaColors.InkSecondary
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MariaColors.ObsidianBg,
                                        border = BorderStroke(1.dp, MariaColors.BorderHairline),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = "LAN / Intranet: $hubUrl",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = JetBrainsMonoFamily,
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                color = MariaColors.EmeraldSignal
                                            )
                                            if (wanEp != null) {
                                                Text(
                                                    text = "Dynamic WAN: ws://$wanEp",
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        fontFamily = JetBrainsMonoFamily,
                                                        fontWeight = FontWeight.SemiBold
                                                    ),
                                                    color = MariaColors.LuminousCyan
                                                )
                                            }
                                            if (v6Ep != null) {
                                                Text(
                                                    text = "Global IPv6: ws://$v6Ep",
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        fontFamily = JetBrainsMonoFamily
                                                    ),
                                                    color = MariaColors.LuminousCyan
                                                )
                                            }
                                            if (meshState.stunPublicIp.isNotBlank()) {
                                                Text(
                                                    text = "STUN Public IP: ${meshState.stunPublicIp}",
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontFamily = JetBrainsMonoFamily
                                                    ),
                                                    color = MariaColors.InkSecondary
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { onCopy(hubUrl, "Copied $hubUrl") },
                                            modifier = Modifier.testTag("mesh_copy_hub_url_button")
                                        ) {
                                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(str.meshCopyHubUrl, color = MariaColors.LuminousCyan, maxLines = 1, softWrap = false)
                                        }
                                        if (wanEp != null) {
                                            val wanUrl = "ws://$wanEp"
                                            OutlinedButton(
                                                onClick = { onCopy(wanUrl, "Copied $wanUrl") },
                                                modifier = Modifier.testTag("mesh_copy_wan_url_button")
                                            ) {
                                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("WAN IP", color = MariaColors.EmeraldSignal, maxLines = 1, softWrap = false)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { qrPayload = str.meshMyQr to (wanEp?.let { "ws://$it" } ?: hubUrl) },
                                            modifier = Modifier.testTag("mesh_hub_qr_button")
                                        ) {
                                            Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(str.meshMyQr, color = MariaColors.InkPrimary, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Custom & Domestic Relays + Live Per-Relay Status Diagnostics
                    item {
                        var customRelayDraft by remember { mutableStateOf("") }
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MariaColors.GlassSurface,
                            border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.ElectricViolet, 0.34f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.Router,
                                        contentDescription = null,
                                        tint = MariaColors.ElectricViolet,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = str.meshCustomRelaysTitle,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MariaColors.InkPrimary
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = customRelayDraft,
                                        onValueChange = { customRelayDraft = it },
                                        placeholder = {
                                            Text(
                                                text = str.meshAddRelayHint,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("mesh_add_relay_input")
                                    )
                                    IconButton(
                                        onClick = { qrScanTarget = "relay" },
                                        modifier = Modifier.testTag("mesh_scan_relay_qr_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.QrCodeScanner,
                                            contentDescription = str.scanQr,
                                            tint = MariaColors.LuminousCyan
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            if (customRelayDraft.isNotBlank()) {
                                                onAddCustomRelay(customRelayDraft)
                                                customRelayDraft = ""
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                                        modifier = Modifier.testTag("mesh_add_relay_button")
                                    ) {
                                        Icon(Icons.Rounded.Add, contentDescription = str.meshAddRelay, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(str.meshAddRelay, maxLines = 1, softWrap = false)
                                    }
                                }

                                if (meshState.relayStatuses.isNotEmpty()) {
                                    Spacer(Modifier.height(10.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        meshState.relayStatuses.forEach { rs ->
                                            val dotColor = when (rs.status) {
                                                RelayLinkStatus.CONNECTED -> MariaColors.EmeraldSignal
                                                RelayLinkStatus.CONNECTING -> MariaColors.LuminousCyan
                                                RelayLinkStatus.ERROR -> MariaColors.CoralError
                                                RelayLinkStatus.IDLE -> MariaColors.InkMuted
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = MariaColors.SurfaceElevated,
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (rs.status == RelayLinkStatus.CONNECTED) MariaColors.EmeraldSignal.copy(alpha = 0.4f)
                                                    else MariaColors.BorderHairline
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(8.dp)
                                                            .clip(CircleShape)
                                                            .background(dotColor)
                                                    )
                                                    Spacer(Modifier.width(8.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Text(
                                                                text = rs.url,
                                                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                                                                color = MariaColors.InkPrimary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.weight(1f, fill = false)
                                                            )
                                                            if (rs.isCustom) {
                                                                Text(
                                                                    text = "CUSTOM",
                                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                                                                    color = MariaColors.LuminousCyan
                                                                )
                                                            }
                                                        }
                                                        if (rs.detail.isNotBlank()) {
                                                            Text(
                                                                text = rs.detail,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = dotColor,
                                                                maxLines = 2,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                    if (rs.isCustom) {
                                                        IconButton(
                                                            onClick = { onRemoveCustomRelay(rs.url) },
                                                            modifier = Modifier.testTag("mesh_delete_relay_${rs.url}")
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Rounded.Delete,
                                                                contentDescription = str.delete,
                                                                tint = MariaColors.CoralError,
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MariaColors.GlassSurface,
                            border = BorderStroke(
                                1.dp,
                                MariaColors.glassBorderBrush(
                                    accent = if (meshState.bridgeRunning) MariaColors.EmeraldSignal else MariaColors.ElectricViolet,
                                    strength = if (meshState.bridgeRunning) 0.58f else 0.42f
                                )
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = str.freedomBridgeTitle,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MariaColors.EmeraldSignal
                                        )
                                        Text(
                                            text = if (meshState.bridgeRunning) {
                                                String.format(str.freedomBridgeSharingFmt, meshState.bridgePort, meshState.bridgeSkin)
                                            } else {
                                                str.freedomBridgeIdleDesc
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MariaColors.InkSecondary
                                        )
                                    }
                                    Switch(
                                        checked = meshState.bridgeRunning,
                                        onCheckedChange = onToggleFreedomBridge,
                                        modifier = Modifier.testTag("freedom_bridge_switch"),
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = MariaColors.ObsidianBg,
                                            checkedTrackColor = MariaColors.EmeraldSignal
                                        )
                                    )
                                }
                                if (meshState.bridgeRunning && meshState.bridgeInviteToken.isNotBlank()) {
                                    Spacer(Modifier.height(10.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                onCopy(
                                                    meshState.bridgeInviteToken,
                                                    "Copied stealth bridge token (st1:...)"
                                                )
                                            },
                                            modifier = Modifier.testTag("copy_bridge_token_button")
                                        ) {
                                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(str.copySt1Token, color = MariaColors.LuminousCyan)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                qrPayload = str.bridgeQr to meshState.bridgeInviteToken
                                            },
                                            modifier = Modifier.testTag("qr_bridge_token_button")
                                        ) {
                                            Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(str.bridgeQr, color = MariaColors.InkPrimary)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (bridges.isNotEmpty()) {
                        items(bridges, key = { it.bridgeId }) { br ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MariaColors.GlassSurface,
                                border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.EmeraldSignal, 0.44f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Bridge: ${br.alias}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MariaColors.InkPrimary
                                        )
                                        Text(
                                            text = "${br.endpoint} • Skin: ${br.skin}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                            color = MariaColors.LuminousCyan
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Button(
                                            onClick = { onConnectBridge(br.bridgeId) },
                                            colors = ButtonDefaults.buttonColors(containerColor = MariaColors.EmeraldSignal),
                                            modifier = Modifier.testTag("connect_bridge_${br.bridgeId}")
                                        ) {
                                            Text(str.connect, color = MariaColors.ObsidianBg)
                                        }
                                        IconButton(onClick = { onDeleteBridge(br.bridgeId) }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = str.delete, tint = MariaColors.CoralError)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (peers.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MariaColors.GlassSurface,
                                border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.LuminousCyan, 0.28f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = str.noPeersDesc,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MariaColors.InkSecondary,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    } else {
                        items(peers, key = { it.endpoint }) { peer ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MariaColors.GlassSurface,
                                border = BorderStroke(
                                    1.dp,
                                    MariaColors.glassBorderBrush(
                                        accent = if (peer.isOnline) MariaColors.EmeraldSignal else MariaColors.LuminousCyan,
                                        strength = if (peer.isOnline) 0.48f else 0.26f
                                    )
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (peer.isOnline) MariaColors.EmeraldSignal else MariaColors.InkMuted
                                                    )
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = peer.label,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MariaColors.InkPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = "${peer.endpoint} • ${peer.discoverySource} • synced ${peer.syncedCount}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                            color = MariaColors.InkSecondary
                                        )
                                    }
                                    IconButton(onClick = { onRemovePeer(peer.endpoint) }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = str.delete,
                                            tint = MariaColors.CoralError
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MariaColors.GlassSurface,
                            border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.LuminousCyan, 0.30f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = str.survivalGuideTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MariaColors.LuminousCyan
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = buildString {
                                        appendLine(str.survivalStep1)
                                        appendLine(if (meshState.isStealthDiscovery) str.survivalStep2Stealth else str.survivalStep2Standard)
                                        appendLine(String.format(str.survivalStep3Fmt, meshState.bluetoothBeacon))
                                        append(str.survivalStep4)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MariaColors.InkSecondary
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = String.format(str.detectedInterfacesFmt, meshState.localIps.joinToString(", ").ifBlank { "127.0.0.1" }),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                    color = MariaColors.InkPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showIdentityDialog) {
        var aliasInput by remember(meshState.identityAlias) { mutableStateOf(meshState.identityAlias) }
        AlertDialog(
            onDismissRequest = { showIdentityDialog = false },
            containerColor = MariaColors.SurfaceNavy,
            title = { Text(str.meshIdentityDialogTitle, color = MariaColors.InkPrimary) },
            text = {
                Column {
                    Text(
                        text = str.meshIdentityDialogDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MariaColors.InkSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = aliasInput,
                        onValueChange = { aliasInput = it },
                        label = { Text(str.yourMeshNickname) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mesh_alias_input")
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            onRegenerateIdentity()
                            showIdentityDialog = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mesh_randomize_id_button")
                    ) {
                        Icon(Icons.Rounded.Casino, contentDescription = null, modifier = Modifier.size(16.dp), tint = MariaColors.LuminousCyan)
                        Spacer(Modifier.width(6.dp))
                        Text(str.meshRandomizeId, color = MariaColors.LuminousCyan)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (aliasInput.isNotBlank()) onUpdateAlias(aliasInput)
                        showIdentityDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MariaColors.EmeraldSignal)
                ) {
                    Text(str.save, color = MariaColors.ObsidianBg)
                }
            },
            dismissButton = {
                TextButton(onClick = { showIdentityDialog = false }) {
                    Text(str.cancel, color = MariaColors.InkSecondary)
                }
            }
        )
    }

    if (showJoinDialog) {
        var input by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            containerColor = MariaColors.SurfaceNavy,
            title = { Text(str.joinDialogTitle, color = MariaColors.InkPrimary) },
            text = {
                Column {
                    Text(
                        text = str.joinDialogDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MariaColors.InkSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text(str.joinDialogHint) },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            showJoinDialog = false
                            qrScanTarget = "join"
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mesh_join_scan_qr_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = null,
                            tint = MariaColors.LuminousCyan,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(str.scanQr, color = MariaColors.LuminousCyan)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onImportInviteOrPeer(input)
                        showJoinDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet)
                ) {
                    Text(str.connectJoin)
                }
            },
            dismissButton = {
                TextButton(onClick = { showJoinDialog = false }) {
                    Text(str.cancel, color = MariaColors.InkSecondary)
                }
            }
        )
    }

    if (showPickProxyDialog) {
        AlertDialog(
            onDismissRequest = { showPickProxyDialog = false },
            containerColor = MariaColors.SurfaceNavy,
            title = { Text(str.pickProxyTitle, color = MariaColors.InkPrimary) },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(proxies.take(60), key = { it.fingerprint }) { node ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MariaColors.SurfaceElevated,
                            border = BorderStroke(1.dp, MariaColors.BorderHairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable {
                                    onShareSpecificSingleProxy(draftText, node)
                                    draftText = ""
                                    showPickProxyDialog = false
                                }
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Text(
                                    text = node.remark,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MariaColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val pingPart = if (node.pingMs > 0) " • ${node.pingMs}ms" else ""
                                Text(
                                    text = "${node.protocolEnum().label} • ${node.host}:${node.port}$pingPart",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                    color = MariaColors.LuminousCyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPickProxyDialog = false }) {
                    Text(str.cancel, color = MariaColors.InkSecondary)
                }
            }
        )
    }

    if (showNewRoomDialog) {
        var roomName by remember { mutableStateOf("") }
        var isPrivate by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showNewRoomDialog = false },
            containerColor = MariaColors.SurfaceNavy,
            title = { Text(str.newGroupDialogTitle, color = MariaColors.InkPrimary) },
            text = {
                Column {
                    OutlinedTextField(
                        value = roomName,
                        onValueChange = { roomName = it },
                        label = { Text(str.channelGroupName) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(str.privateEncrypted, color = MariaColors.InkPrimary, style = MaterialTheme.typography.bodyMedium)
                            Text(str.privateEncryptedDesc, color = MariaColors.InkSecondary, style = MaterialTheme.typography.labelSmall)
                        }
                        Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateChannel(roomName, isPrivate)
                        showNewRoomDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MariaColors.EmeraldSignal)
                ) {
                    Text(str.create, color = MariaColors.ObsidianBg)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewRoomDialog = false }) {
                    Text(str.cancel, color = MariaColors.InkSecondary)
                }
            }
        )
    }

    if (showBtBeaconDialog) {
        AlertDialog(
            onDismissRequest = { showBtBeaconDialog = false },
            containerColor = MariaColors.SurfaceNavy,
            title = { Text(str.btDialogTitle, color = MariaColors.InkPrimary) },
            text = {
                Column {
                    Text(
                        text = str.btDialogDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MariaColors.InkSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MariaColors.ObsidianBg,
                        border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = meshState.bluetoothBeacon,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MariaColors.LuminousCyan,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = String.format(str.fullEndpointFmt, meshState.primaryEndpoint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MariaColors.InkMuted
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCopy(meshState.bluetoothBeacon, "Copied ${meshState.bluetoothBeacon}! Paste as Bluetooth name.")
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        }
                        showBtBeaconDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MariaColors.LuminousCyan)
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = MariaColors.ObsidianBg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(str.copyAndOpenBt, color = MariaColors.ObsidianBg)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBtBeaconDialog = false }) {
                    Text(str.close, color = MariaColors.InkSecondary)
                }
            }
        )
    }

    if (meshSelfTestReport.isNotBlank()) {
        AlertDialog(
            onDismissRequest = onClearMeshSelfTest,
            containerColor = MariaColors.SurfaceNavy,
            title = {
                Text(
                    text = str.meshSelfTestTitle,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MariaColors.LuminousCyan
                )
            },
            text = {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MariaColors.ObsidianBg,
                    border = BorderStroke(1.dp, MariaColors.BorderHairline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                ) {
                    Text(
                        text = meshSelfTestReport,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        ),
                        color = MariaColors.InkPrimary,
                        modifier = Modifier
                            .padding(10.dp)
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onShareText(meshSelfTestReport) },
                        modifier = Modifier.testTag("mesh_selftest_share_button")
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(str.share, color = MariaColors.InkPrimary)
                    }
                    Button(
                        onClick = { onCopy(meshSelfTestReport, "Mesh self-test copied") },
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.EmeraldSignal),
                        modifier = Modifier.testTag("mesh_selftest_copy_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = MariaColors.ObsidianBg, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(str.copy, color = MariaColors.ObsidianBg)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onClearMeshSelfTest,
                    modifier = Modifier.testTag("mesh_selftest_close_button")
                ) {
                    Text(str.close, color = MariaColors.InkSecondary)
                }
            }
        )
    }

    qrPayload?.let { (title, content) ->
        QrCodeDialog(
            title = title,
            content = content,
            onCopy = {
                onCopy(content, "Invite code copied")
                qrPayload = null
            },
            onShare = {
                onShareText(content)
                qrPayload = null
            },
            onDismiss = { qrPayload = null }
        )
    }

    qrScanTarget?.let { target ->
        QrScannerDialog(
            onResult = { scanned ->
                qrScanTarget = null
                onScanQrResult(scanned, target)
            },
            onDismiss = { qrScanTarget = null }
        )
    }
}

@Composable
private fun MeshActionPill(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MariaColors.SurfaceElevated,
        border = BorderStroke(1.dp, MariaColors.BorderHairline),
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag(tag)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = label, tint = MariaColors.LuminousCyan, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MariaColors.InkPrimary, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun MeshEventBubble(
    event: MeshEventEntity,
    isSelf: Boolean,
    onImportAllProxies: (List<String>) -> Unit,
    onImportAndConnectOne: (String) -> Unit,
    onCopy: () -> Unit
) {
    val str = S
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
    val timeStr = fmt.format(Date(event.createdAt * 1000L))
    val sharedUris = remember(event.eventId, event.attachedProxyUri, event.plaintext) {
        UnifiedConfigParser.extractAllUris("${event.attachedProxyUri}\n${event.plaintext}").distinct()
    }
    val parsedPreviews = remember(event.eventId, sharedUris) {
        sharedUris.map { uri -> uri to UnifiedConfigParser.parse(uri) }
    }
    val captionText = remember(event.eventId, event.plaintext, sharedUris) {
        if (sharedUris.isEmpty()) {
            event.plaintext.trim()
        } else {
            val uriSet = sharedUris.toSet()
            event.plaintext.lines()
                .filterNot { line ->
                    val t = line.trim()
                    t.isEmpty() ||
                        UnifiedConfigParser.looksLikeProxyUri(t) ||
                        uriSet.any { u -> t == u || (t.length > 24 && t.contains("://") && UnifiedConfigParser.extractAllUris(t).isNotEmpty()) }
                }
                .joinToString("\n")
                .trim()
        }
    }
    val isMinifyBundle = remember(event.eventId, sharedUris, event.plaintext) {
        sharedUris.size > 1 ||
            (sharedUris.size == 1 && event.plaintext.length > 180) ||
            event.plaintext.lines().size > 7 ||
            event.plaintext.length > 380
    }
    var expanded by remember(event.eventId) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelf) MariaColors.ElectricViolet.copy(alpha = 0.18f) else MariaColors.GlassSurface,
        border = BorderStroke(
            1.dp,
            MariaColors.glassBorderBrush(
                accent = if (isSelf) MariaColors.ElectricViolet else MariaColors.LuminousCyan,
                strength = if (isSelf) 0.50f else 0.28f
            )
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCopy)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = event.authorName,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (isSelf) MariaColors.LuminousCyan else MariaColors.InkPrimary
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.Verified,
                        contentDescription = "Schnorr signed event",
                        tint = MariaColors.EmeraldSignal,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "@${event.authorId.take(8)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MariaColors.InkMuted
                    )
                }
                Text(
                    text = if (event.hopCount > 0) "$timeStr • mesh" else timeStr,
                    style = MaterialTheme.typography.labelSmall,
                    color = MariaColors.InkMuted
                )
            }

            if (!isMinifyBundle) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = event.plaintext,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MariaColors.InkPrimary
                )
            } else {
                if (captionText.isNotBlank() && sharedUris.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = captionText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MariaColors.InkPrimary,
                        maxLines = if (expanded) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MariaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mesh_minify_toggle_button")
                                .clickable { expanded = !expanded }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (sharedUris.isNotEmpty()) Icons.Rounded.ListAlt else Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = MariaColors.LuminousCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    if (sharedUris.isNotEmpty()) {
                                        val protoSummary = remember(parsedPreviews) {
                                            parsedPreviews.mapNotNull { it.second?.protocol?.label }
                                                .groupingBy { it }
                                                .eachCount()
                                                .entries
                                                .sortedByDescending { it.value }
                                                .take(3)
                                                .joinToString(" · ") { "${it.key}×${it.value}" }
                                        }
                                        val sampleRemarks = remember(parsedPreviews) {
                                            parsedPreviews.take(2)
                                                .map { (u, p) -> p?.remark?.takeIf { it.isNotBlank() } ?: u.substringBefore("://").uppercase() }
                                                .joinToString(", ")
                                        }
                                        Text(
                                            text = if (protoSummary.isNotBlank()) {
                                                "${String.format(str.proxiesBundleFmt, sharedUris.size)} • $protoSummary"
                                            } else {
                                                String.format(str.proxiesBundleFmt, sharedUris.size)
                                            },
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MariaColors.InkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (sharedUris.size > 2) "$sampleRemarks, +${sharedUris.size - 2}" else sampleRemarks,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MariaColors.InkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    } else {
                                        Text(
                                            text = event.plaintext.lines().firstOrNull { it.isNotBlank() }.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MariaColors.InkPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.width(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 4.dp)
                            ) {
                                Text(
                                    text = if (expanded) str.hideList else str.showList,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MariaColors.LuminousCyan
                                )
                                Icon(
                                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = if (expanded) str.hideList else str.showList,
                                    tint = MariaColors.LuminousCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        AnimatedVisibility(visible = expanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                            ) {
                                HorizontalDivider(color = MariaColors.BorderHairline)
                                Spacer(Modifier.height(6.dp))
                                if (sharedUris.isNotEmpty()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 220.dp)
                                            .verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        parsedPreviews.forEachIndexed { idx, (uri, parsed) ->
                                            val lineLabel = if (parsed != null) {
                                                "${idx + 1}. [${parsed.protocol.label}] ${parsed.remark} (${parsed.host}:${parsed.port})"
                                            } else {
                                                "${idx + 1}. $uri"
                                            }
                                            Text(
                                                text = lineLabel,
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                                color = MariaColors.InkSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { onImportAndConnectOne(uri) }
                                                    .padding(vertical = 2.dp)
                                            )
                                        }
                                    }
                                } else {
                                    Text(
                                        text = event.plaintext,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MariaColors.InkPrimary,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 240.dp)
                                            .verticalScroll(rememberScrollState())
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (sharedUris.size > 1) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onImportAllProxies(sharedUris) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mesh_import_all_proxies_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ListAlt,
                            contentDescription = null,
                            tint = MariaColors.LuminousCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = String.format(str.importAllProxiesFmt, sharedUris.size),
                            color = MariaColors.LuminousCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { onImportAndConnectOne(sharedUris.first()) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mesh_import_connect_proxy_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = MariaColors.EmeraldSignal,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = str.importAndConnectOne,
                            color = MariaColors.EmeraldSignal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else if (sharedUris.size == 1 || event.attachedProxyUri.isNotBlank()) {
                val targetUri = sharedUris.firstOrNull() ?: event.attachedProxyUri
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { onImportAndConnectOne(targetUri) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mesh_import_connect_proxy_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = MariaColors.EmeraldSignal,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(str.importConnectSharedProxy, color = MariaColors.EmeraldSignal)
                }
            }
        }
    }
}
