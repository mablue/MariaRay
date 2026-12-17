package com.mariaray.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import com.mariaray.shared.i18n.SharedStrings
import com.mariaray.shared.theme.MariaColors

@Composable
fun DesktopDiscoverScreen(
    state: DesktopUiState,
    strings: SharedStrings,
    controller: DesktopController
) {
    var searchQuery by remember { mutableStateOf("") }
    var importInput by remember { mutableStateOf("") }
    var githubClientId by remember(state.settings.githubClientId) { mutableStateOf(state.settings.githubClientId) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
                border = BorderStroke(1.dp, MariaColors.BorderHairline),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(strings.advSearchTitle, style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text(strings.advSearchHint) },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("discover_search_input")
                        )
                        Button(
                            onClick = { controller.searchVerifiedSubs(searchQuery) },
                            enabled = !state.isSearchingSubs,
                            modifier = Modifier.heightIn(min = 50.dp).testTag("discover_search_btn")
                        ) {
                            Icon(Icons.Default.Search, contentDescription = "Search")
                        }
                    }
                    if (state.isSearchingSubs) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = MariaColors.LuminousCyan)
                        Text(strings.verifyingContent, style = MaterialTheme.typography.bodySmall, color = MariaColors.LuminousCyan)
                    } else if (state.hasSearchedSubs && state.searchResults.isEmpty()) {
                        Text(strings.noVerifiedResults, style = MaterialTheme.typography.bodySmall, color = MariaColors.AmberWarning)
                    }
                    state.searchResults.forEach { res ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceElevated),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("[${res.source}] ${res.title}", style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                                    Text(res.url, style = MaterialTheme.typography.bodySmall, color = MariaColors.LuminousCyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(res.description, style = MaterialTheme.typography.labelSmall, color = MariaColors.EmeraldSignal)
                                }
                                IconButton(
                                    onClick = { controller.addSubFeedAndHarvest(res) },
                                    modifier = Modifier.testTag("add_search_sub_${res.url.hashCode()}")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Add verified subscription", tint = MariaColors.LuminousCyan)
                                }
                            }
                        }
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
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(strings.importAndVerify, style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                    OutlinedTextField(
                        value = importInput,
                        onValueChange = { importInput = it },
                        placeholder = { Text(strings.importPlaceholder) },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth().testTag("discover_import_input")
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(state.importStatus, style = MaterialTheme.typography.bodySmall, color = MariaColors.LuminousCyan, modifier = Modifier.weight(1f))
                        Button(
                            onClick = {
                                controller.importAndVerify(importInput)
                                importInput = ""
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("discover_import_btn")
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(strings.importAndVerify)
                        }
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
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("GitHub Gist Subscription Publisher & Release Sync", style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                    OutlinedTextField(
                        value = githubClientId,
                        onValueChange = { githubClientId = it },
                        label = { Text("GitHub OAuth App Client ID (Device Flow)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { controller.startGithubDeviceLogin(githubClientId) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("GitHub Device Login")
                        }
                        Button(
                            onClick = { controller.publishVerifiedGist(encodeBase64 = true) },
                            enabled = state.settings.githubToken.isNotBlank(),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Publish Gist")
                        }
                        OutlinedButton(
                            onClick = { controller.checkLatestCores() },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Check Core Updates")
                        }
                    }
                    if (state.githubStatus.isNotBlank()) {
                        Text(state.githubStatus, style = MaterialTheme.typography.bodySmall, color = MariaColors.LuminousCyan)
                    }
                    state.coreReleases.forEach { rel ->
                        Text("${rel.name}: ${rel.latestTag} (${rel.publishedAt})", style = MaterialTheme.typography.labelSmall, color = MariaColors.EmeraldSignal)
                    }
                }
            }
        }

        item {
            Text(strings.activeFeedsTitle, style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
        }
        items(state.feeds, key = { it.url }) { feed ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MariaColors.SurfaceNavy),
                border = BorderStroke(1.dp, MariaColors.BorderHairline),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = feed.enabled,
                        onCheckedChange = { controller.toggleFeedEnabled(feed.url) }
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(feed.title, style = MaterialTheme.typography.titleMedium, color = MariaColors.InkPrimary)
                        Text(feed.url, style = MaterialTheme.typography.bodySmall, color = MariaColors.InkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { controller.deleteFeed(feed.url) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete feed", tint = MariaColors.CoralError)
                    }
                }
            }
        }
    }
}
