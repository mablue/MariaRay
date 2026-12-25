package com.mariaray.app.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.SubLinkResult
import com.mariaray.app.core.github.DeviceCodeInfo
import com.mariaray.app.data.local.SubscriptionSourceEntity
import com.mariaray.app.data.local.UserSettings
import com.mariaray.app.core.fuzzy.FuzzyCircleSnapshot
import com.mariaray.app.ui.components.FuzzyCircleCard
import com.mariaray.app.ui.components.QrCodeDialog
import com.mariaray.app.ui.components.QrScannerDialog
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoverSubScreen(
    settings: UserSettings,
    sources: List<SubscriptionSourceEntity>,
    searchResults: List<SubLinkResult>,
    isSearching: Boolean,
    lastSearchedQuery: String = "",
    verifyingSourceUrl: String? = null,
    deviceCode: DeviceCodeInfo?,
    ghStatus: String,
    verifiedCount: Int,
    fuzzyCircle: FuzzyCircleSnapshot = FuzzyCircleSnapshot(),
    isConnectedOrActive: Boolean = false,
    onResetFuzzyCircle: () -> Unit = {},
    onEvolveFuzzyQueries: () -> Unit = {},
    onAddFuzzyKeyword: (String) -> Unit = {},
    onToggleFuzzyKeyword: (String) -> Unit = {},
    onRemoveFuzzyKeyword: (String) -> Unit = {},
    onClearFuzzyKeywords: () -> Unit = {},
    onAddFuzzyExcludedKeyword: (String) -> Unit = {},
    onToggleFuzzyExcludedKeyword: (String) -> Unit = {},
    onRemoveFuzzyExcludedKeyword: (String) -> Unit = {},
    onClearFuzzyExcludedKeywords: () -> Unit = {},
    onImportInput: (String) -> Unit,
    onRunSearch: (String) -> Unit,
    onAddSource: (String, String, String) -> Unit,
    onToggleSource: (String, Boolean) -> Unit,
    onDeleteSource: (String) -> Unit,
    onClearAllSources: () -> Unit = {},
    onStartDeviceFlow: (String) -> Unit,
    onConnectPat: (String) -> Unit,
    onDisconnectGitHub: () -> Unit,
    onPublishGist: (Boolean) -> Unit,
    onPublishRepo: (String, String, String, Boolean) -> Unit,
    onScanQrResult: (String) -> Unit = {},
    onShareText: (String, String) -> Unit = { _, _ -> },
    onCopy: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val str = S
    val context = LocalContext.current
    var rawInput by remember(settings.customInput) { mutableStateOf(settings.customInput) }
    var searchQuery by remember { mutableStateOf("") }
    var clientIdInput by remember(settings.githubClientId) { mutableStateOf(settings.githubClientId) }
    var patInput by remember { mutableStateOf("") }
    var encodeBase64 by remember { mutableStateOf(true) }
    var repoOwner by remember(settings.githubUser) { mutableStateOf(settings.githubUser) }
    var repoName by remember { mutableStateOf("mariaray-sub") }
    var repoPath by remember { mutableStateOf("sub.txt") }
    var showQrForUrl by remember { mutableStateOf<String?>(null) }
    var showQrScanner by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent),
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
                text = str.discoverTitle,
                style = MaterialTheme.typography.headlineSmall,
                color = MariaColors.InkPrimary
            )

            FuzzyCircleCard(
                snapshot = fuzzyCircle,
                isConnectedOrActive = isConnectedOrActive,
                onReset = onResetFuzzyCircle,
                onEvolveQueries = onEvolveFuzzyQueries,
                onAddKeyword = onAddFuzzyKeyword,
                onToggleKeyword = onToggleFuzzyKeyword,
                onRemoveKeyword = onRemoveFuzzyKeyword,
                onClearKeywords = onClearFuzzyKeywords,
                onAddExcludedKeyword = onAddFuzzyExcludedKeyword,
                onToggleExcludedKeyword = onToggleFuzzyExcludedKeyword,
                onRemoveExcludedKeyword = onRemoveFuzzyExcludedKeyword,
                onClearExcludedKeywords = onClearFuzzyExcludedKeywords
            )

            // 1. Multi-Source Advanced Search
            SectionCard(title = str.advSearchTitle) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text(str.advSearchHint) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("discover_search_input")
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onRunSearch(searchQuery) },
                        enabled = !isSearching,
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet),
                        modifier = Modifier.testTag("discover_search_button")
                    ) {
                        if (isSearching) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Search, contentDescription = "Search sources")
                        }
                    }
                }

                if (isSearching) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = str.verifyingContent,
                        style = MaterialTheme.typography.labelSmall,
                        color = MariaColors.LuminousCyan
                    )
                } else if (searchResults.isEmpty() && lastSearchedQuery.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MariaColors.SurfaceElevated,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("discover_empty_verified_banner")
                    ) {
                        Text(
                            text = String.format(str.noVerifiedSearchResultsFmt, lastSearchedQuery),
                            style = MaterialTheme.typography.bodySmall,
                            color = MariaColors.InkSecondary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                if (searchResults.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    searchResults.take(12).forEach { r ->
                        val isVerifyingThis = verifyingSourceUrl == r.url
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MariaColors.SurfaceElevated,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "[${r.source}] ${r.title}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MariaColors.InkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (r.verifiedCount > 0) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MariaColors.EmeraldSignal.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = buildString {
                                                        append("${r.verifiedCount}")
                                                        if (r.contentKind.isNotBlank()) {
                                                            append(" • ${r.contentKind}")
                                                        }
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MariaColors.EmeraldSignal,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (r.description.isNotBlank()) {
                                        Text(
                                            text = r.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MariaColors.LuminousCyan,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = r.url,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MariaColors.InkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    enabled = verifyingSourceUrl == null,
                                    onClick = {
                                        onAddSource(r.url, r.title, r.source.uppercase())
                                    }
                                ) {
                                    if (isVerifyingThis) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MariaColors.LuminousCyan
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Add,
                                            contentDescription = "Add verified source",
                                            tint = MariaColors.LuminousCyan
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Direct Paste / Import Configs or Sub URLs
            SectionCard(title = str.importSectionTitle) {
                OutlinedTextField(
                    value = rawInput,
                    onValueChange = { rawInput = it },
                    placeholder = { Text(str.importHint) },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("import_input")
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Button(
                        onClick = { onImportInput(rawInput) },
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.LuminousCyan),
                        modifier = Modifier.testTag("import_save_button")
                    ) {
                        Text(str.importAndSave, color = MariaColors.ObsidianBg, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { showQrScanner = true },
                        modifier = Modifier.testTag("discover_scan_qr_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = null,
                            tint = MariaColors.LuminousCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(str.scanQr, color = MariaColors.LuminousCyan)
                    }
                    OutlinedButton(onClick = { rawInput = "" }) {
                        Text(str.clear, color = MariaColors.InkSecondary)
                    }
                }
            }

            // 3. Managed Auto-Harvest Sources
            SectionCard(title = String.format(str.autoFeedsTitleFmt, sources.count { it.enabled }, sources.size)) {
                if (sources.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = onClearAllSources,
                            modifier = Modifier.testTag("clear_all_sources_button")
                        ) {
                            Text(str.clear, color = MariaColors.CoralError)
                        }
                    }
                }
                sources.forEach { src ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${src.title} (${src.sourceType})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MariaColors.InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = src.url,
                                style = MaterialTheme.typography.labelSmall,
                                color = MariaColors.InkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = src.enabled,
                            onCheckedChange = { onToggleSource(src.url, it) }
                        )
                        IconButton(onClick = { onDeleteSource(src.url) }) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = "Remove source",
                                tint = MariaColors.InkMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // 4. GitHub Subscription Publisher (Device Flow OAuth + PAT)
            SectionCard(title = str.ghPubTitle) {
                if (settings.githubToken.isBlank()) {
                    Text(
                        text = str.ghDesc,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MariaColors.InkSecondary
                    )
                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = clientIdInput,
                        onValueChange = { clientIdInput = it },
                        label = { Text(str.ghClientIdLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = { onStartDeviceFlow(clientIdInput) },
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("github_device_flow_button")
                    ) {
                        Text(str.ghSignInDeviceFlow)
                    }

                    if (deviceCode != null) {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MariaColors.SurfaceElevated,
                            border = BorderStroke(1.dp, MariaColors.LuminousCyan)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = String.format(str.ghUserCodeFmt, deviceCode.userCode),
                                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
                                    color = MariaColors.LuminousCyan
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { onCopy(deviceCode.userCode, "Code copied") }) {
                                        Text(str.ghCopyCode)
                                    }
                                    TextButton(onClick = {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(deviceCode.verificationUri))
                                            )
                                        }
                                    }) {
                                        Icon(Icons.Rounded.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(str.openGithub)
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = patInput,
                        onValueChange = { patInput = it },
                        label = { Text(str.ghPatLabel) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("github_pat_input")
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { onConnectPat(patInput) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("github_pat_connect_button")
                    ) {
                        Text(str.ghConnectToken, color = MariaColors.LuminousCyan)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = String.format(str.ghConnectedAsFmt, settings.githubUser),
                            style = MaterialTheme.typography.titleMedium,
                            color = MariaColors.EmeraldSignal
                        )
                        TextButton(onClick = onDisconnectGitHub) {
                            Text(str.signOut, color = MariaColors.CoralError)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = String.format(str.ghBase64EncodeFmt, verifiedCount),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MariaColors.InkSecondary
                        )
                        Switch(checked = encodeBase64, onCheckedChange = { encodeBase64 = it })
                    }

                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { onPublishGist(encodeBase64) },
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("publish_gist_button")
                    ) {
                        Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(str.ghPublishGist)
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = repoOwner,
                            onValueChange = { repoOwner = it },
                            label = { Text(str.ownerLabel) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = repoName,
                            onValueChange = { repoName = it },
                            label = { Text(str.repoLabel) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = repoPath,
                        onValueChange = { repoPath = it },
                        label = { Text(str.filePathInRepoLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { onPublishRepo(repoOwner, repoName, repoPath, encodeBase64) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("publish_repo_button")
                    ) {
                        Text(str.ghPublishRepo, color = MariaColors.LuminousCyan)
                    }

                    if (settings.githubLastPublishedUrl.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MariaColors.SurfaceElevated,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Link, contentDescription = null, tint = MariaColors.EmeraldSignal)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = settings.githubLastPublishedUrl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MariaColors.InkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = {
                                    onCopy(settings.githubLastPublishedUrl, "Subscription URL copied")
                                }) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy subscription URL")
                                }
                                IconButton(onClick = { showQrForUrl = settings.githubLastPublishedUrl }) {
                                    Icon(Icons.Rounded.QrCode2, contentDescription = "QR code for subscription")
                                }
                            }
                        }
                    }
                }

                if (ghStatus.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = ghStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = MariaColors.LuminousCyan
                    )
                }
            }
        }
    }

    showQrForUrl?.let { url ->
        QrCodeDialog(
            title = "GitHub Subscription QR",
            content = url,
            onCopy = {
                onCopy(url, "Subscription URL copied")
                showQrForUrl = null
            },
            onShare = {
                onShareText("GitHub Subscription QR", url)
                showQrForUrl = null
            },
            onDismiss = { showQrForUrl = null }
        )
    }

    if (showQrScanner) {
        QrScannerDialog(
            onResult = { scanned ->
                showQrScanner = false
                rawInput = scanned
                onScanQrResult(scanned)
            },
            onDismiss = { showQrScanner = false }
        )
    }
}

@Composable
fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.LuminousCyan, 0.34f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(MariaColors.neuralGradient())
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MariaColors.InkPrimary
                )
            }
            Spacer(Modifier.height(11.dp))
            content()
        }
    }
}
