package com.mariaray.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import com.mariaray.desktop.ui.DesktopDiscoverScreen
import com.mariaray.desktop.ui.DesktopHomeScreen
import com.mariaray.desktop.ui.DesktopMeshScreen
import com.mariaray.desktop.ui.DesktopProxiesScreen
import com.mariaray.desktop.ui.DesktopSettingsScreen
import com.mariaray.shared.i18n.AppLanguage
import com.mariaray.shared.i18n.stringsFor
import com.mariaray.shared.qr.JvmQrGenerator
import com.mariaray.shared.theme.MariaColors
import com.mariaray.shared.theme.MariaRaySharedTheme
import com.mariaray.shared.ui.SharedDonateSection
import com.mariaray.shared.ui.sharedDonationCopyFor

fun main() {
    val controller = DesktopController()
    Runtime.getRuntime().addShutdownHook(Thread {
        controller.shutdown()
    })

    application {
        Window(
            onCloseRequest = {
                controller.shutdown()
                exitApplication()
            },
            title = "MariaRay",
            state = WindowState(size = DpSize(1180.dp, 780.dp))
        ) {
            DisposableEffect(Unit) {
                onDispose { controller.shutdown() }
            }
            MariaRayDesktopApp(controller)
        }
    }
}

@Composable
fun MariaRayDesktopApp(controller: DesktopController) {
    val state by controller.uiState.collectAsState()
    val lang = AppLanguage.fromCode(state.settings.languageCode)
    val strings = stringsFor(lang)
    val layoutDirection = if (lang.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val clipboard = LocalClipboardManager.current

    var qrDialogData by remember { mutableStateOf<Pair<String, String>?>(null) }
    var localToast by remember { mutableStateOf<String?>(null) }

    val onCopy: (String, String) -> Unit = { payload, msg ->
        clipboard.setText(AnnotatedString(payload))
        localToast = msg
    }

    MariaRaySharedTheme {
        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            Box(Modifier.fillMaxSize().background(MariaColors.ObsidianBg)) {
                Row(Modifier.fillMaxSize()) {
                    NavigationRail(
                        containerColor = MariaColors.DeepNavy,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        Spacer(Modifier.height(16.dp))
                        val donateCopy = remember(lang) { sharedDonationCopyFor(lang) }
                        val navItems = listOf(
                            Triple(DesktopTab.HOME, strings.navHome, Icons.Default.Home),
                            Triple(DesktopTab.PROXIES, strings.navProxies, Icons.Default.Public),
                            Triple(DesktopTab.MESH, strings.navMesh, Icons.Default.Hub),
                            Triple(DesktopTab.DISCOVER, strings.navDiscover, Icons.Default.Explore),
                            Triple(DesktopTab.DONATE, donateCopy.navLabel, Icons.Default.Favorite),
                            Triple(DesktopTab.SETTINGS, strings.navSettings, Icons.Default.Settings)
                        )
                        navItems.forEach { (tab, label, icon) ->
                            NavigationRailItem(
                                selected = state.activeTab == tab,
                                onClick = { controller.selectTab(tab) },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MariaColors.LuminousCyan,
                                    selectedTextColor = MariaColors.LuminousCyan,
                                    indicatorColor = MariaColors.SurfaceElevated,
                                    unselectedIconColor = MariaColors.InkSecondary,
                                    unselectedTextColor = MariaColors.InkSecondary
                                ),
                                modifier = Modifier.testTag("desktop_nav_${tab.name}")
                            )
                        }
                    }

                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        when (state.activeTab) {
                            DesktopTab.HOME -> DesktopHomeScreen(state, strings, controller, onCopy) { t, v -> qrDialogData = t to v }
                            DesktopTab.PROXIES -> DesktopProxiesScreen(state, strings, controller, onCopy) { t, v -> qrDialogData = t to v }
                            DesktopTab.MESH -> DesktopMeshScreen(state, strings, controller, onCopy) { t, v -> qrDialogData = t to v }
                            DesktopTab.DISCOVER -> DesktopDiscoverScreen(state, strings, controller)
                            DesktopTab.DONATE -> Box(
                                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                SharedDonateSection(
                                    language = lang,
                                    onCopyText = onCopy,
                                    onShowQr = { t, v -> qrDialogData = t to v },
                                    modifier = Modifier.widthIn(max = 680.dp)
                                )
                            }
                            DesktopTab.SETTINGS -> DesktopSettingsScreen(state, strings, controller)
                        }
                    }
                }

                val banner = localToast ?: state.statusBanner
                if (!banner.isNullOrBlank()) {
                    Snackbar(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
                        action = {
                            TextButton(onClick = {
                                localToast = null
                                controller.dismissBanner()
                            }) { Text("OK", color = MariaColors.LuminousCyan) }
                        },
                        containerColor = MariaColors.SurfaceElevated,
                        contentColor = MariaColors.InkPrimary
                    ) {
                        Text(banner)
                    }
                }

                qrDialogData?.let { (title, payload) ->
                    val qrBmp = remember(payload) { JvmQrGenerator.generateQrImageBitmap(payload, 360) }
                    AlertDialog(
                        onDismissRequest = { qrDialogData = null },
                        title = { Text(title) },
                        text = {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (qrBmp != null) {
                                    Box(
                                        Modifier.background(MariaColors.InkPrimary, RoundedCornerShape(12.dp)).padding(8.dp)
                                    ) {
                                        Image(
                                            bitmap = qrBmp,
                                            contentDescription = title,
                                            modifier = Modifier.size(260.dp)
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = payload,
                                    onValueChange = {},
                                    readOnly = true,
                                    maxLines = 4,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { onCopy(payload, "Copied QR payload") }) {
                                Text("Copy")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { qrDialogData = null }) {
                                Text("Close")
                            }
                        }
                    )
                }
            }
        }
    }
}
