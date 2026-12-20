package com.mariaray.desktop.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.desktop.DesktopController
import com.mariaray.desktop.DesktopUiState
import com.mariaray.shared.i18n.SharedStrings
import com.mariaray.shared.parser.UnifiedConfigParser
import com.mariaray.shared.theme.MariaColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopMeshScreen(
    state: DesktopUiState,
    strings: SharedStrings,
    controller: DesktopController,
    onCopyText: (String, String) -> Unit,
    onShowQr: (String, String) -> Unit
) {
    var msgText by remember { mutableStateOf("") }
    var relayInput by remember { mutableStateOf("") }
    var roomNameInput by remember { mutableStateOf("") }
    var showGuardMenu by remember { mutableStateOf(false) }
    var showPickProxyDialog by remember { mutableStateOf(false) }
    var showRoomDialog by remember { mutableStateOf(false) }
    var showRelaysPanel by remember { mutableStateOf(false) }
    val expandedEvents = remember { mutableStateMapOf<String, Boolean>() }

    val channelEvents = remember(state.meshEvents, state.selectedChannelId) {
        state.meshEvents.filter { it.channelId == state.selectedChannelId }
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
            Column(Modifier.weight(1f)) {
                Text(strings.meshTitle, style = MaterialTheme.typography.headlineSmall, color = MariaColors.InkPrimary)
                Text(
                    "${state.meshIdentity.alias} | ${state.meshSnapshot.syncStatus} | LAN Peers=${state.meshSnapshot.peerCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MariaColors.LuminousCyan
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { controller.connectMesh() },
                    colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("mesh_violet_connect_btn")
                ) {
                    Text(strings.meshConnectBtn, color = MariaColors.InkPrimary)
                }
                OutlinedButton(
                    onClick = { controller.runMeshSelfTest() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("mesh_selftest_btn")
                ) {
                    Icon(Icons.Default.BugReport, contentDescription = strings.meshSelfTest)
                    Spacer(Modifier.width(6.dp))
                    Text(strings.meshSelfTest)
                }
                OutlinedButton(
                    onClick = {
                        controller.getCurrentRoomInviteUri()?.let { uri ->
                            onShowQr("Mesh Room / Peer Invite", uri)
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("mesh_invite_qr_btn")
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = strings.showQr)
                }
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.meshChannels.forEach { ch ->
                FilterChip(
                    selected = ch.channelId == state.selectedChannelId,
                    onClick = { controller.selectMeshChannel(ch.channelId) },
                    label = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (ch.isPrivate) {
                                Icon(Icons.Default.Lock, contentDescription = "Encrypted", tint = MariaColors.AmberWarning)
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(ch.name)
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("mesh_ch_${ch.channelId}")
                )
            }
            OutlinedButton(
                onClick = { showRoomDialog = true },
                modifier = Modifier.heightIn(min = 48.dp).testTag("mesh_new_room_btn")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Room / Peer")
                Spacer(Modifier.width(4.dp))
                Text("New Room / Join")
            }
            OutlinedButton(
                onClick = { showRelaysPanel = !showRelaysPanel },
                modifier = Modifier.heightIn(min = 48.dp).testTag("mesh_relays_toggle_btn")
            ) {
                Icon(Icons.Default.Router, contentDescription = "Relays & LAN")
                Spacer(Modifier.width(4.dp))
                Text("Relays (${state.meshSnapshot.connectedRelays}/${state.meshSnapshot.relayStatuses.size})")
            }
        }

        if (showRelaysPanel) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
                border = BorderStroke(1.dp, MariaColors.CyanDim),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Local Endpoints & Live Nostr Relays", style = MaterialTheme.typography.titleMedium, color = MariaColors.LuminousCyan)
                        IconButton(onClick = { controller.connectMesh() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Reconnect relays", tint = MariaColors.LuminousCyan)
                        }
                    }
                    state.meshSnapshot.localUrls.take(3).forEach { localUrl ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("LAN: $localUrl", style = MaterialTheme.typography.labelSmall, color = MariaColors.InkPrimary, modifier = Modifier.weight(1f))
                            IconButton(onClick = { onCopyText(localUrl, "Copied LAN relay URL") }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy LAN URL", tint = MariaColors.InkSecondary)
                            }
                            IconButton(onClick = { onShowQr("LAN Mesh Relay", localUrl) }) {
                                Icon(Icons.Default.QrCode2, contentDescription = "Show LAN QR", tint = MariaColors.LuminousCyan)
                            }
                        }
                    }
                    state.meshSnapshot.relayStatuses.forEach { rs ->
                        val color = when (rs.status) {
                            "CONNECTED" -> MariaColors.EmeraldSignal
                            "CONNECTING" -> MariaColors.AmberWarning
                            else -> MariaColors.CoralError
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${rs.status} • ${rs.url} (${rs.detail})",
                                style = MaterialTheme.typography.labelSmall,
                                color = color,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (rs.isCustom) {
                                IconButton(onClick = { controller.removeCustomRelay(rs.url) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Remove custom relay", tint = MariaColors.CoralError)
                                }
                            }
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(channelEvents, key = { it.eventId }) { ev ->
                val uris = remember(ev.eventId, ev.content) { UnifiedConfigParser.extractAllUris(ev.content) }
                val expanded = expandedEvents[ev.eventId] == true

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (ev.isMine) MariaColors.SurfaceElevated else MariaColors.SurfaceNavy
                    ),
                    border = BorderStroke(1.dp, if (ev.isMine) MariaColors.ElectricViolet else MariaColors.BorderHairline),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "${ev.authorName} (${ev.authorId.take(8)})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MariaColors.LuminousCyan
                            )
                            if (ev.isEncrypted) {
                                Text("AES-GCM", style = MaterialTheme.typography.labelSmall, color = MariaColors.AmberWarning)
                            }
                        }

                        if (uris.size >= 2) {
                            // Minified collapsible proxy bundle card to avoid giant scrolling lists in chat
                            Surface(
                                color = MariaColors.DeepNavy,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MariaColors.CyanDim),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            "Verified Proxy Bundle • ${uris.size} nodes",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MariaColors.LuminousCyan
                                        )
                                        Row {
                                            IconButton(onClick = { onCopyText(uris.joinToString("\n"), "Copied ${uris.size} proxies") }) {
                                                Icon(Icons.Default.ContentCopy, contentDescription = strings.copyAll, tint = MariaColors.InkSecondary)
                                            }
                                            OutlinedButton(
                                                onClick = { controller.importAndVerify(uris.joinToString("\n")) },
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            ) {
                                                Text("Import All")
                                            }
                                            IconButton(onClick = { expandedEvents[ev.eventId] = !expanded }) {
                                                Icon(
                                                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                    contentDescription = "Expand list",
                                                    tint = MariaColors.InkPrimary
                                                )
                                            }
                                        }
                                    }
                                    if (expanded) {
                                        uris.take(30).forEach { u ->
                                            Text(u, style = MaterialTheme.typography.labelSmall, color = MariaColors.InkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (uris.size > 30) {
                                            Text("... +${uris.size - 30} more (use Copy All or Import All)", style = MaterialTheme.typography.labelSmall, color = MariaColors.InkMuted)
                                        }
                                    }
                                }
                            }
                        } else {
                            Text(ev.content, style = MaterialTheme.typography.bodyMedium, color = MariaColors.InkPrimary)
                            if (uris.size == 1 || ev.proxyUri.isNotBlank()) {
                                val single = uris.firstOrNull() ?: ev.proxyUri
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { controller.importAndVerify(single) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("Import Node")
                                    }
                                    OutlinedButton(
                                        onClick = { onCopyText(single, "Proxy copied") },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("Copy URI")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                OutlinedButton(
                    onClick = { showGuardMenu = true },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("mesh_guard_share_btn")
                ) {
                    Icon(Icons.Default.Shield, contentDescription = strings.shareList, tint = MariaColors.LuminousCyan)
                }
                DropdownMenu(expanded = showGuardMenu, onDismissRequest = { showGuardMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(strings.meshShareBest) },
                        onClick = {
                            showGuardMenu = false
                            controller.shareBestProxyToMesh()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(strings.meshShareAll) },
                        onClick = {
                            showGuardMenu = false
                            controller.shareAllVerifiedToMesh()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(strings.meshPickOne) },
                        onClick = {
                            showGuardMenu = false
                            showPickProxyDialog = true
                        }
                    )
                }
            }

            OutlinedTextField(
                value = msgText,
                onValueChange = { msgText = it },
                placeholder = { Text(strings.meshSendHint) },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter && msgText.isNotBlank()) {
                            controller.sendMeshMessage(msgText)
                            msgText = ""
                            true
                        } else false
                    }
                    .testTag("mesh_message_input")
            )
            Button(
                onClick = {
                    controller.sendMeshMessage(msgText)
                    msgText = ""
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("mesh_send_btn")
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }

    if (showPickProxyDialog) {
        AlertDialog(
            onDismissRequest = { showPickProxyDialog = false },
            title = { Text(strings.meshPickOne) },
            text = {
                LazyColumn(Modifier.height(320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(state.proxies.take(40), key = { it.fingerprint }) { node ->
                        Surface(
                            color = MariaColors.SurfaceElevated,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    controller.shareSpecificProxyToMesh(node)
                                    showPickProxyDialog = false
                                }
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text("${node.protocol} • ${node.remark}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${node.host}:${node.port} (${node.pingMs}ms)", style = MaterialTheme.typography.bodySmall, color = MariaColors.LuminousCyan)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPickProxyDialog = false }) { Text("Close") }
            }
        )
    }

    if (showRoomDialog) {
        AlertDialog(
            onDismissRequest = { showRoomDialog = false },
            title = { Text("Create Room or Join Relay / Invite") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = roomNameInput,
                        onValueChange = { roomNameInput = it },
                        label = { Text("New Private Encrypted Room Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            controller.createPrivateRoom(roomNameInput)
                            roomNameInput = ""
                            showRoomDialog = false
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Create Private Guard Room")
                    }
                    OutlinedTextField(
                        value = relayInput,
                        onValueChange = { relayInput = it },
                        label = { Text("ws://IP:4848, wss://relay, or mray://room...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            controller.joinInviteOrRelay(relayInput)
                            relayInput = ""
                            showRoomDialog = false
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Text("Join Room or Connect Relay")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRoomDialog = false }) { Text("Close") }
            }
        )
    }

    state.meshSelfTestReport?.let { report ->
        AlertDialog(
            onDismissRequest = { controller.dismissSelfTestReport() },
            title = { Text(strings.meshSelfTest) },
            text = {
                OutlinedTextField(
                    value = report,
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth().height(340.dp)
                )
            },
            confirmButton = {
                TextButton(onClick = { onCopyText(report, "Self-Test copied") }) { Text("Copy") }
            },
            dismissButton = {
                TextButton(onClick = { controller.dismissSelfTestReport() }) { Text("Close") }
            }
        )
    }
}
