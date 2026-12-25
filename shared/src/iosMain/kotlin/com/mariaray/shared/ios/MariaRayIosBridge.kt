package com.mariaray.shared.ios

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import com.mariaray.shared.harvest.SubscriptionContentParser
import com.mariaray.shared.i18n.AppLanguage
import com.mariaray.shared.i18n.stringsFor
import com.mariaray.shared.mesh.Bech32Codec
import com.mariaray.shared.model.ParsedProxy
import com.mariaray.shared.model.RoutingMode
import com.mariaray.shared.parser.UnifiedConfigParser
import com.mariaray.shared.theme.MariaColors
import com.mariaray.shared.theme.MariaRaySharedTheme
import com.mariaray.shared.ui.SharedDonateSection
import com.mariaray.shared.ui.sharedDonationCopyFor
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import platform.UIKit.UIViewController

object MariaRayIosBridge {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    fun parseAndClassifySubscriptionJson(rawText: String): String {
        val res = SubscriptionContentParser.classifyAndParse(rawText, "IOS_IMPORT", explicitSingleImport = true)
        return json.encodeToString(res.proxies)
    }

    fun buildSingBoxTunnelConfig(
        rawUri: String,
        socksPort: Int = 10808,
        utlsFingerprint: String = "chrome",
        routingModeName: String = RoutingMode.SMART_BYPASS.name
    ): String? {
        val mode = runCatching { RoutingMode.valueOf(routingModeName) }.getOrDefault(RoutingMode.SMART_BYPASS)
        return UnifiedConfigParser.toSingBoxConfig(
            link = rawUri,
            socksPort = socksPort,
            defaultFingerprint = utlsFingerprint,
            routingMode = mode,
            mixedMode = true
        )
    }

    fun buildXrayTunnelConfig(
        rawUri: String,
        socksPort: Int = 10808,
        utlsFingerprint: String = "chrome",
        routingModeName: String = RoutingMode.SMART_BYPASS.name
    ): String? {
        val mode = runCatching { RoutingMode.valueOf(routingModeName) }.getOrDefault(RoutingMode.SMART_BYPASS)
        return UnifiedConfigParser.toXrayConfig(
            link = rawUri,
            socksPort = socksPort,
            defaultFingerprint = utlsFingerprint,
            routingMode = mode,
            httpPort = socksPort + 1
        )
    }

    fun encodeNpub(pubHex: String): String = Bech32Codec.encodeNpub(pubHex)

    fun parseNostrQrUri(raw: String): String? = Bech32Codec.parseNostrQrOrUri(raw)?.let { info ->
        "type=${info.hrp}|hex=${info.pubkeyHex}|relays=${info.relays.joinToString(",")}"
    }
}

fun MainViewController(
    isTunnelConnectedProvider: () -> Boolean = { false },
    onToggleTunnel: (rawUri: String, singBoxJson: String) -> Unit = { _, _ -> },
    onShareText: (String) -> Unit = {}
): UIViewController = ComposeUIViewController {
    MariaRaySharedTheme {
        var language by remember { mutableStateOf(AppLanguage.ENGLISH) }
        val strings = stringsFor(language)
        val layoutDirection = if (language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
        var routingMode by remember { mutableStateOf(RoutingMode.SMART_BYPASS) }
        var utls by remember { mutableStateOf("chrome") }
        var importText by remember { mutableStateOf("") }
        var statusBanner by remember { mutableStateOf("iOS NetworkExtension Core Engine Ready") }
        val proxies = remember { mutableStateListOf<ParsedProxy>() }
        var selectedFp by remember { mutableStateOf<String?>(null) }
        var connectedLocal by remember { mutableStateOf(isTunnelConnectedProvider()) }
        var showDonate by remember { mutableStateOf(false) }
        val donateCopy = remember(language) { sharedDonationCopyFor(language) }

        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            Scaffold(
                containerColor = MariaColors.ObsidianBg
            ) { innerPadding ->
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MariaColors.ObsidianBg)
                        .padding(innerPadding)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    "MariaRay iOS",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MariaColors.InkPrimary
                                )
                                Text(
                                    statusBanner,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MariaColors.LuminousCyan
                                )
                            }
                            Row {
                                IconButton(
                                    onClick = { showDonate = !showDonate },
                                    modifier = Modifier.testTag("ios_donate_toggle")
                                ) {
                                    Icon(
                                        Icons.Default.Favorite,
                                        contentDescription = donateCopy.navLabel,
                                        tint = if (showDonate) MariaColors.EmeraldSignal else MariaColors.LuminousCyan
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val nextIdx = (AppLanguage.entries.indexOf(language) + 1) % AppLanguage.entries.size
                                        language = AppLanguage.entries[nextIdx]
                                    },
                                    modifier = Modifier.testTag("ios_language_button")
                                ) {
                                    Icon(Icons.Default.Language, contentDescription = strings.languageTitle, tint = MariaColors.LuminousCyan)
                                }
                                if (proxies.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            onShareText(proxies.joinToString("\n") { it.rawUri })
                                        },
                                        modifier = Modifier.testTag("ios_share_all_button")
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = strings.shareList, tint = MariaColors.ElectricViolet)
                                    }
                                }
                            }
                        }
                    }

                    if (showDonate) {
                        item {
                            SharedDonateSection(
                                language = language,
                                onCopyText = { payload, msg ->
                                    onShareText(payload)
                                    statusBanner = msg
                                }
                            )
                        }
                    }

                    item {
                        val active = proxies.firstOrNull { it.fingerprint == selectedFp } ?: proxies.firstOrNull()
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
                            border = BorderStroke(1.dp, if (connectedLocal) MariaColors.EmeraldSignal else MariaColors.BorderHairline),
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Shield, contentDescription = "VPN Shield", tint = if (connectedLocal) MariaColors.EmeraldSignal else MariaColors.LuminousCyan)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = active?.let { "${it.protocol.label} • ${it.remark}" } ?: "No proxy imported yet",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MariaColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    RoutingMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = routingMode == mode,
                                            onClick = { routingMode = mode },
                                            label = { Text(mode.label, maxLines = 1) },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("ios_route_${mode.name}")
                                        )
                                    }
                                }
                                Button(
                                    onClick = {
                                        if (active == null) {
                                            statusBanner = "Import a proxy URI, Clash YAML, or Sing-Box JSON first."
                                        } else {
                                            val cfg = MariaRayIosBridge.buildSingBoxTunnelConfig(active.rawUri, 10808, utls, routingMode.name)
                                            if (cfg != null) {
                                                connectedLocal = !connectedLocal
                                                onToggleTunnel(active.rawUri, cfg)
                                                statusBanner = if (connectedLocal) "PacketTunnel Active (${active.remark})" else "Tunnel Stopped"
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (connectedLocal) MariaColors.CoralError else MariaColors.LuminousCyan,
                                        contentColor = MariaColors.ObsidianBg
                                    ),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("ios_connect_button")
                                ) {
                                    Icon(Icons.Default.PowerSettingsNew, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (connectedLocal) strings.disconnect else strings.connect, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
                            border = BorderStroke(1.dp, MariaColors.BorderHairline),
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(strings.importAndVerify, style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                                OutlinedTextField(
                                    value = importText,
                                    onValueChange = { importText = it },
                                    placeholder = { Text(strings.importPlaceholder) },
                                    minLines = 3,
                                    maxLines = 6,
                                    modifier = Modifier.fillMaxWidth().testTag("ios_import_input")
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            val classified = SubscriptionContentParser.classifyAndParse(importText, "IOS", true)
                                            if (classified.isGenuineSubscription) {
                                                classified.proxies.forEach { p ->
                                                    if (proxies.none { it.fingerprint == p.fingerprint }) proxies.add(0, p)
                                                }
                                                if (selectedFp == null) selectedFp = proxies.firstOrNull()?.fingerprint
                                                statusBanner = "Verified ${classified.proxies.size} node(s) [${classified.kind.name}]"
                                                importText = ""
                                            } else {
                                                statusBanner = "Rejected: ${classified.reason}"
                                            }
                                        },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ios_import_button")
                                    ) {
                                        Icon(Icons.Default.ContentPaste, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text(strings.importAndVerify)
                                    }
                                    if (proxies.isNotEmpty()) {
                                        OutlinedButton(
                                            onClick = {
                                                proxies.clear()
                                                selectedFp = null
                                                connectedLocal = false
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("ios_clear_button")
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = strings.clearAll, tint = MariaColors.CoralError)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    items(proxies, key = { it.fingerprint }) { node ->
                        val isSel = node.fingerprint == (selectedFp ?: proxies.firstOrNull()?.fingerprint)
                        Surface(
                            color = if (isSel) MariaColors.SurfaceElevated else MariaColors.SurfaceNavy,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, if (isSel) MariaColors.LuminousCyan else MariaColors.BorderHairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedFp = node.fingerprint }
                                .testTag("ios_proxy_item_${node.fingerprint.take(8)}")
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${node.protocol.label} • ${node.remark}",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MariaColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${node.host}:${node.port} (${node.transport}/${node.security})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MariaColors.InkSecondary
                                    )
                                }
                                if (isSel) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = MariaColors.EmeraldSignal)
                                }
                            }
                        }
                    }

                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}
