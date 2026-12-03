package com.mariaray.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mariaray.app.core.diagnostics.DiagnosticsSummary
import com.mariaray.app.data.model.PipelineProgress
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveDebugDialog(
    progress: PipelineProgress,
    diagSummary: DiagnosticsSummary,
    isRunningSelfTest: Boolean,
    buildLiveBrief: () -> String,
    onRunSelfTest: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onCopy: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            tick++
        }
    }

    val str = S

    val liveText = remember(tick, progress, diagSummary, isRunningSelfTest) {
        buildLiveBrief()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MariaColors.SurfaceNavy,
            border = BorderStroke(1.dp, MariaColors.ElectricViolet.copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.88f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.BugReport,
                            contentDescription = str.liveDebug,
                            tint = MariaColors.LuminousCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = str.liveDebugTitle,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MariaColors.InkPrimary
                            )
                            Text(
                                text = String.format(str.liveDebugSubtitleFmt, str.stageLabel(progress.stage)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MariaColors.EmeraldSignal
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("live_debug_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = str.close,
                            tint = MariaColors.InkSecondary
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Quick telemetry pills
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DebugBadge("${str.crashesLabel}: ${diagSummary.crashCount}", if (diagSummary.crashCount > 0) MariaColors.CoralError else MariaColors.EmeraldSignal)
                    DebugBadge("${str.searchEventsLabel}: ${diagSummary.searchEventCount}", MariaColors.LuminousCyan)
                    DebugBadge("${str.totalLogsLabel}: ${diagSummary.logLineCount}", MariaColors.ElectricViolet)
                    DebugBadge("${str.savedFilesLabel}: ${diagSummary.savedReportCount}", MariaColors.InkSecondary)
                }

                Spacer(Modifier.height(10.dp))

                // Scrollable live monospace brief
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MariaColors.ObsidianBg,
                    border = BorderStroke(1.dp, MariaColors.BorderHairline),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            text = liveText,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MariaColors.InkPrimary,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Action Bar: Self-Test, Save, Share, Copy, Clear
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onRunSelfTest,
                        enabled = !isRunningSelfTest,
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet),
                        modifier = Modifier.testTag("live_debug_selftest_button")
                    ) {
                        if (isRunningSelfTest) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(str.selfTest)
                    }

                    Button(
                        onClick = onSave,
                        colors = ButtonDefaults.buttonColors(containerColor = MariaColors.LuminousCyan),
                        modifier = Modifier.testTag("live_debug_save_button")
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, tint = MariaColors.ObsidianBg, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(str.save, color = MariaColors.ObsidianBg)
                    }

                    OutlinedButton(
                        onClick = onShare,
                        modifier = Modifier.testTag("live_debug_share_button")
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(str.share, color = MariaColors.InkPrimary)
                    }

                    OutlinedButton(
                        onClick = { onCopy(liveText) },
                        modifier = Modifier.testTag("live_debug_copy_button")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(str.copy, color = MariaColors.InkPrimary)
                    }

                    OutlinedButton(
                        onClick = onClear,
                        modifier = Modifier.testTag("live_debug_clear_button")
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = MariaColors.CoralError, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(str.clear, color = MariaColors.CoralError)
                    }
                }
            }
        }
    }
}

@Composable
private fun DebugBadge(text: String, tint: androidx.compose.ui.graphics.Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MariaColors.InkPrimary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
