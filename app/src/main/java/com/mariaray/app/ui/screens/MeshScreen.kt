package com.mariaray.app.ui.screens

import android.content.Intent
import android.provider.Settings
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.core.mesh.MeshRelayState
import com.mariaray.app.data.local.BridgeProfileEntity
import com.mariaray.app.data.local.MeshChannelEntity
import com.mariaray.app.data.local.MeshEventEntity
import com.mariaray.app.data.local.MeshPeerEntity
import com.mariaray.app.ui.components.QrCodeDialog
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
    totalEventsCount: Int,
    onSelectChannel: (String) -> Unit,
    onToggleRelay: (Boolean) -> Unit,
    onToggleFreedomBridge: (Boolean) -> Unit,
    onConnectBridge: (String) -> Unit,
    onDeleteBridge: (String) -> Unit,
    onSyncNow: () -> Unit,
    onSendMessage: (String, Boolean) -> Unit,
    onCreateChannel: (String, Boolean) -> Unit,
    onImportInviteOrPeer: (String) -> Unit,
    onRemovePeer: (String) -> Unit,
    onBuildRoomInviteUri: (MeshChannelEntity) -> String,
    onBuildMyPeerInviteUri: () -> String,
    onImportProxyAndConnect: (String) -> Unit,
    onUpdateAlias: (String) -> Unit,
    onCopy: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var subTab by remember { mutableIntStateOf(0) } // 0 = Chat & Channels, 1 = Peers & Survival
    var draftText by remember { mutableStateOf("") }
    var showJoinDialog by remember { mutableStateOf(false) }
    var showNewRoomDialog by remember { mutableStateOf(false) }
    var showBtBeaconDialog by remember { mutableStateOf(false) }
    var qrPayload by remember { mutableStateOf<Pair<String, String>?>(null) }

    val activeChannel = channels.firstOrNull { it.channelId == selectedChannelId } ?: channels.firstOrNull()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MariaColors.ObsidianBg),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Top Serverless Relay Status Card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MariaColors.SurfaceNavy,
                border = BorderStroke(
                    1.dp,
                    if (meshState.isRunning) MariaColors.LuminousCyan.copy(alpha = 0.45f)
                    else MariaColors.BorderHairline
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
                            Icon(
                                imageVector = Icons.Rounded.CellTower,
                                contentDescription = "P2P Nostr Relay",
                                tint = if (meshState.isRunning) MariaColors.EmeraldSignal else MariaColors.InkMuted,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Intranet P2P Nostr Mesh",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MariaColors.InkPrimary
                                )
                                Text(
                                    text = if (meshState.isRunning) {
                                        "Relay ON :${meshState.port} • ${peers.size} peers • $totalEventsCount msgs"
                                    } else {
                                        "Relay Paused • Offline/Intranet ready"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (meshState.isRunning) MariaColors.EmeraldSignal else MariaColors.InkSecondary
                                )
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

                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "${meshState.identityAlias} (@${meshState.identityShortPub}) • ${meshState.primaryEndpoint} • ${meshState.lastSyncMessage}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MariaColors.InkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        MeshActionPill(
                            icon = Icons.Rounded.Add,
                            label = "Join / Peer",
                            tag = "mesh_join_button",
                            onClick = { showJoinDialog = true }
                        )
                        MeshActionPill(
                            icon = Icons.Rounded.Bluetooth,
                            label = "BT Beacon",
                            tag = "mesh_bt_beacon_button",
                            onClick = { showBtBeaconDialog = true }
                        )
                        MeshActionPill(
                            icon = Icons.Rounded.QrCode2,
                            label = "My QR",
                            tag = "mesh_qr_button",
                            onClick = {
                                qrPayload = "My P2P Nostr Node" to onBuildMyPeerInviteUri()
                            }
                        )
                        MeshActionPill(
                            icon = Icons.Rounded.GroupAdd,
                            label = "New Group",
                            tag = "mesh_new_group_button",
                            onClick = { showNewRoomDialog = true }
                        )
                        MeshActionPill(
                            icon = Icons.Rounded.Refresh,
                            label = "Sync",
                            tag = "mesh_sync_button",
                            onClick = onSyncNow
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Sub-view switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = subTab == 0,
                    onClick = { subTab = 0 },
                    label = { Text("Channels & Chat (${channels.size})") },
                    modifier = Modifier.weight(1f),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MariaColors.ElectricViolet.copy(alpha = 0.25f),
                        selectedLabelColor = MariaColors.InkPrimary
                    )
                )
                FilterChip(
                    selected = subTab == 1,
                    onClick = { subTab = 1 },
                    label = { Text("Peers & Bridges (${peers.size + bridges.size})") },
                    modifier = Modifier.weight(1f),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MariaColors.LuminousCyan.copy(alpha = 0.22f),
                        selectedLabelColor = MariaColors.InkPrimary
                    )
                )
            }

            Spacer(Modifier.height(8.dp))

            if (subTab == 0) {
                // Channel Selector Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                            label = { Text(ch.name) },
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
                                    qrPayload = "Invite to ${activeChannel.name}" to uri
                                }
                            ) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Invite Key", color = MariaColors.EmeraldSignal)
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
                            Text(
                                text = "No messages in ${activeChannel?.name ?: "channel"} yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = MariaColors.InkPrimary
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Post a message or drop a working proxy below. Every connected peer automatically signs, verifies & relays it without central servers.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MariaColors.InkSecondary
                            )
                        }
                    }
                } else {
                    LazyColumn(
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
                                onImportProxy = { onImportProxyAndConnect(ev.attachedProxyUri) },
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
                        placeholder = { Text("Message or paste invite/config...") },
                        maxLines = 3,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mesh_message_input")
                    )
                    IconButton(
                        onClick = {
                            onSendMessage(draftText, true)
                            draftText = ""
                        },
                        modifier = Modifier.testTag("mesh_drop_proxy_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "Share best working proxy",
                            tint = MariaColors.EmeraldSignal
                        )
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
                // Peers & Intranet Blackout Survival Playbook
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MariaColors.SurfaceNavy,
                            border = BorderStroke(
                                1.dp,
                                if (meshState.bridgeRunning) MariaColors.EmeraldSignal.copy(alpha = 0.55f)
                                else MariaColors.ElectricViolet.copy(alpha = 0.45f)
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
                                            text = "Freedom Bridge (Phone-to-Phone PolyMorph)",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MariaColors.EmeraldSignal
                                        )
                                        Text(
                                            text = if (meshState.bridgeRunning) {
                                                "Sharing :${meshState.bridgePort} • Skin=${meshState.bridgeSkin}"
                                            } else {
                                                "Let another phone tunnel through you over rotating wire skins"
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
                                            Text("Copy st1: Token", color = MariaColors.LuminousCyan)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                qrPayload = "Freedom Bridge Invite" to meshState.bridgeInviteToken
                                            },
                                            modifier = Modifier.testTag("qr_bridge_token_button")
                                        ) {
                                            Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Bridge QR", color = MariaColors.InkPrimary)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (bridges.isNotEmpty()) {
                        items(bridges, key = { it.bridgeId }) { br ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MariaColors.SurfaceNavy,
                                border = BorderStroke(1.dp, MariaColors.EmeraldSignal.copy(alpha = 0.4f)),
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
                                            Text("Connect", color = MariaColors.ObsidianBg)
                                        }
                                        IconButton(onClick = { onDeleteBridge(br.bridgeId) }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "Delete bridge", tint = MariaColors.CoralError)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MariaColors.SurfaceNavy,
                            border = BorderStroke(1.dp, MariaColors.BorderHairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = "How to Survive National Intranet & Blackouts",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MariaColors.LuminousCyan
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "1. Iran Intranet: Any friend with domestic Fiber/ADSL keeps Relay ON (:4848) and shares IP:4848 or My QR.\n" +
                                        "2. Stealth LAN / Hotspot mDNS: ${if (meshState.isStealthDiscovery) "Signatureless HMAC rolling tags active (no fixed signatures)" else "Standard LAN mDNS"}.\n" +
                                        "3. Stealth Bluetooth Tag: Copy '${meshState.bluetoothBeacon}' (rotates every 10 min, looks like an ordinary Pixel/Galaxy/Redmi device!) as your BT name, and paste neighbors' tags in Join / Peer.\n" +
                                        "4. Freedom Bridge: Toggle Share above and send st1:... token or QR so others tunnel full internet over PolyMorph Chameleon.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MariaColors.InkSecondary
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = "Detected Interfaces: ${meshState.localIps.joinToString(", ").ifBlank { "127.0.0.1" }}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                    color = MariaColors.InkPrimary
                                )
                            }
                        }
                    }

                    if (peers.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MariaColors.SurfaceNavy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "No peers discovered yet. Connect via Hotspot/Wi-Fi or tap 'Join / Peer' to add a friend's IP:Port, stealth BT tag, st1:... bridge, or mray:// invite.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MariaColors.InkSecondary,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    } else {
                        items(peers, key = { it.endpoint }) { peer ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MariaColors.SurfaceNavy,
                                border = BorderStroke(
                                    1.dp,
                                    if (peer.isOnline) MariaColors.EmeraldSignal.copy(alpha = 0.45f)
                                    else MariaColors.BorderHairline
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
                                            contentDescription = "Remove peer",
                                            tint = MariaColors.CoralError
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

    if (showJoinDialog) {
        var input by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            containerColor = MariaColors.SurfaceNavy,
            title = { Text("Join Room or Add Peer", color = MariaColors.InkPrimary) },
            text = {
                Column {
                    Text(
                        text = "Paste an IP:Port, stealth Bluetooth tag (e.g. Pixel-a4f9...), Freedom Bridge token (st1:...), or an mray://room?... invite:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MariaColors.InkSecondary
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("192.168.43.1:4848 or Pixel-... or st1:...") },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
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
                    Text("Connect / Join")
                }
            },
            dismissButton = {
                TextButton(onClick = { showJoinDialog = false }) {
                    Text("Cancel", color = MariaColors.InkSecondary)
                }
            }
        )
    }

    if (showNewRoomDialog) {
        var roomName by remember { mutableStateOf("") }
        var isPrivate by remember { mutableStateOf(true) }
        var aliasDraft by remember { mutableStateOf(meshState.identityAlias) }
        AlertDialog(
            onDismissRequest = { showNewRoomDialog = false },
            containerColor = MariaColors.SurfaceNavy,
            title = { Text("Create Mesh Channel or Encrypted Group", color = MariaColors.InkPrimary) },
            text = {
                Column {
                    OutlinedTextField(
                        value = roomName,
                        onValueChange = { roomName = it },
                        label = { Text("Channel / Group Name") },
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
                            Text("Private Encrypted (AES-256-GCM)", color = MariaColors.InkPrimary, style = MaterialTheme.typography.bodyMedium)
                            Text("Generates invite code & key for trusted friends", color = MariaColors.InkSecondary, style = MaterialTheme.typography.labelSmall)
                        }
                        Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = aliasDraft,
                        onValueChange = { aliasDraft = it },
                        label = { Text("Your Mesh Nickname") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (aliasDraft.isNotBlank() && aliasDraft != meshState.identityAlias) {
                            onUpdateAlias(aliasDraft)
                        }
                        onCreateChannel(roomName, isPrivate)
                        showNewRoomDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MariaColors.EmeraldSignal)
                ) {
                    Text("Create", color = MariaColors.ObsidianBg)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewRoomDialog = false }) {
                    Text("Cancel", color = MariaColors.InkSecondary)
                }
            }
        )
    }

    if (showBtBeaconDialog) {
        AlertDialog(
            onDismissRequest = { showBtBeaconDialog = false },
            containerColor = MariaColors.SurfaceNavy,
            title = { Text("Bluetooth Name Stealth Beacon", color = MariaColors.InkPrimary) },
            text = {
                Column {
                    Text(
                        text = "Encode your Relay IP & Port into a tiny tag that fits inside Android's Bluetooth Device Name (visible to nearby devices without internet or pairing):",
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
                        text = "Full endpoint: ${meshState.primaryEndpoint}",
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
                    Text("Copy & Open BT Settings", color = MariaColors.ObsidianBg)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBtBeaconDialog = false }) {
                    Text("Close", color = MariaColors.InkSecondary)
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
            onDismiss = { qrPayload = null }
        )
    }
}

@Composable
private fun MeshActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MariaColors.SurfaceElevated,
        border = BorderStroke(1.dp, MariaColors.BorderHairline),
        modifier = Modifier
            .testTag(tag)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = label, tint = MariaColors.LuminousCyan, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MariaColors.InkPrimary)
        }
    }
}

@Composable
private fun MeshEventBubble(
    event: MeshEventEntity,
    isSelf: Boolean,
    onImportProxy: () -> Unit,
    onCopy: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
    val timeStr = fmt.format(Date(event.createdAt * 1000L))
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isSelf) MariaColors.ElectricViolet.copy(alpha = 0.16f) else MariaColors.SurfaceNavy,
        border = BorderStroke(
            1.dp,
            if (isSelf) MariaColors.ElectricViolet.copy(alpha = 0.45f) else MariaColors.BorderHairline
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
                        contentDescription = "ECDSA signed event",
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
            Spacer(Modifier.height(4.dp))
            Text(
                text = event.plaintext,
                style = MaterialTheme.typography.bodyMedium,
                color = MariaColors.InkPrimary
            )
            if (event.attachedProxyUri.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onImportProxy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = MariaColors.EmeraldSignal,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Import & Connect Shared Proxy", color = MariaColors.EmeraldSignal)
                }
            }
        }
    }
}
