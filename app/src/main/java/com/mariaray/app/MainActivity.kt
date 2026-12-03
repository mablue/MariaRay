package com.mariaray.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mariaray.app.ui.MariaViewModel
import com.mariaray.app.ui.screens.DiscoverSubScreen
import com.mariaray.app.ui.screens.HomeScreen
import com.mariaray.app.ui.screens.ProxiesScreen
import com.mariaray.app.ui.screens.SettingsDiagnosticsScreen
import com.mariaray.app.ui.theme.MariaColors
import com.mariaray.app.ui.theme.MariaRayTheme
import kotlinx.serialization.Serializable

@Serializable object HomeRoute
@Serializable object ProxiesRoute
@Serializable object DiscoverRoute
@Serializable object SettingsRoute

private data class NavTab<T : Any>(
    val route: T,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(MariaColors.ObsidianBg.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(MariaColors.SurfaceNavy.toArgb())
        )
        setContent {
            MariaRayTheme {
                MariaRayApp()
            }
        }
    }
}

@Composable
fun MariaRayApp(vm: MariaViewModel = viewModel()) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination

    val progress by vm.progress.collectAsStateWithLifecycle()
    val proxies by vm.proxies.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val coreCaps by vm.coreCaps.collectAsStateWithLifecycle()
    val searchResults by vm.searchResults.collectAsStateWithLifecycle()
    val isSearching by vm.isSearching.collectAsStateWithLifecycle()
    val coreReleases by vm.coreReleases.collectAsStateWithLifecycle()
    val checkingReleases by vm.checkingReleases.collectAsStateWithLifecycle()
    val debugReport by vm.debugReport.collectAsStateWithLifecycle()
    val isRunningDebug by vm.isRunningDebug.collectAsStateWithLifecycle()
    val deviceCode by vm.deviceCode.collectAsStateWithLifecycle()
    val ghStatus by vm.ghStatus.collectAsStateWithLifecycle()
    val installedApps by vm.installedApps.collectAsStateWithLifecycle()
    val recheckingNodeId by vm.recheckingNodeId.collectAsStateWithLifecycle()
    val diagSummary by vm.diagSummary.collectAsStateWithLifecycle()

    var pendingNodeConnectId by remember { mutableStateOf<String?>(null) }
    var showLiveDebug by remember { mutableStateOf(false) }

    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val target = pendingNodeConnectId
            pendingNodeConnectId = null
            if (target != null) vm.connectNode(target) else vm.startAutoConnect()
        } else {
            pendingNodeConnectId = null
            vm.toast("VPN permission denied")
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun triggerConnect(nodeId: String? = null) {
        val prep = vm.needsVpnPermission()
        if (prep != null) {
            pendingNodeConnectId = nodeId
            vpnLauncher.launch(prep)
        } else {
            if (nodeId != null) vm.connectNode(nodeId) else vm.startAutoConnect()
        }
    }

    val tabs = listOf(
        NavTab(HomeRoute, "Home", Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),
        NavTab(ProxiesRoute, "Proxies", Icons.Rounded.Public, Icons.Outlined.Public, "nav_proxies"),
        NavTab(DiscoverRoute, "Discover", Icons.Rounded.Explore, Icons.Outlined.Explore, "nav_discover"),
        NavTab(SettingsRoute, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings")
    )

    fun navigateTab(route: Any) {
        navController.navigate(route) {
            popUpTo(HomeRoute) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MariaColors.ObsidianBg,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = MariaColors.SurfaceNavy,
                        contentColor = MariaColors.InkPrimary
                    ) {
                        tabs.forEach { tab ->
                            val selected = currentDest?.hasRoute(tab.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.tag),
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MariaColors.LuminousCyan,
                                    selectedTextColor = MariaColors.LuminousCyan,
                                    indicatorColor = MariaColors.ElectricViolet.copy(alpha = 0.24f),
                                    unselectedIconColor = MariaColors.InkSecondary,
                                    unselectedTextColor = MariaColors.InkSecondary
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MariaColors.SurfaceNavy,
                        contentColor = MariaColors.InkPrimary
                    ) {
                        tabs.forEach { tab ->
                            val selected = currentDest?.hasRoute(tab.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.tag),
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MariaColors.LuminousCyan,
                                    selectedTextColor = MariaColors.LuminousCyan,
                                    indicatorColor = MariaColors.ElectricViolet.copy(alpha = 0.24f),
                                    unselectedIconColor = MariaColors.InkSecondary,
                                    unselectedTextColor = MariaColors.InkSecondary
                                )
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = HomeRoute,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<HomeRoute> {
                        val activeNode = proxies.firstOrNull { it.fingerprint == progress.activeNodeId }
                            ?: proxies.firstOrNull { it.isVerified }
                        HomeScreen(
                            progress = progress,
                            settings = settings,
                            activeNode = activeNode,
                            verifiedCount = proxies.count { it.isVerified },
                            sourceCount = sources.count { it.enabled },
                            coreCaps = coreCaps,
                            onMainActionClick = {
                                if (vm.isWorkingOrConnected()) vm.disconnect()
                                else triggerConnect(null)
                            },
                            onRoutingModeChange = vm::setRoutingMode,
                            onOpenProxies = { navigateTab(ProxiesRoute) },
                            onOpenDiscover = { navigateTab(DiscoverRoute) },
                            onOpenLiveDebug = { showLiveDebug = true }
                        )
                    }
                    composable<ProxiesRoute> {
                        ProxiesScreen(
                            proxies = proxies,
                            activeNodeId = progress.activeNodeId,
                            recheckingNodeId = recheckingNodeId,
                            onConnectNode = { triggerConnect(it.fingerprint) },
                            onToggleFavorite = vm::toggleFavorite,
                            onRecheckServices = vm::recheckServices,
                            onEditConfig = vm::saveEditedUri,
                            onCopyUri = { vm.copyToClipboard(it, "Config URI copied") },
                            onClearAll = vm::clearProxies
                        )
                    }
                    composable<DiscoverRoute> {
                        DiscoverSubScreen(
                            settings = settings,
                            sources = sources,
                            searchResults = searchResults,
                            isSearching = isSearching,
                            deviceCode = deviceCode,
                            ghStatus = ghStatus,
                            verifiedCount = proxies.count { it.isVerified },
                            onImportInput = vm::importRawInput,
                            onRunSearch = vm::runAdvancedSearch,
                            onAddSource = vm::addSource,
                            onToggleSource = vm::toggleSource,
                            onDeleteSource = vm::deleteSource,
                            onStartDeviceFlow = vm::startGitHubDeviceFlow,
                            onConnectPat = vm::connectWithPat,
                            onDisconnectGitHub = vm::disconnectGitHub,
                            onPublishGist = vm::publishToGist,
                            onPublishRepo = vm::publishToRepo,
                            onCopy = vm::copyToClipboard
                        )
                    }
                    composable<SettingsRoute> {
                        SettingsDiagnosticsScreen(
                            settings = settings,
                            coreCaps = coreCaps,
                            coreReleases = coreReleases,
                            checkingReleases = checkingReleases,
                            installedApps = installedApps,
                            diagSummary = diagSummary,
                            debugReport = debugReport,
                            isRunningDebug = isRunningDebug,
                            onSetFingerprint = vm::setUtlsFingerprint,
                            onSetConcurrency = vm::setConcurrency,
                            onToggleRequiredService = vm::toggleRequiredService,
                            onToggleBypassApp = vm::toggleBypassApp,
                            onCheckCoreReleases = vm::checkCoreReleases,
                            onRunDiagnostics = vm::runDiagnostics,
                            onOpenLiveDebug = { showLiveDebug = true },
                            onSaveBugBundle = vm::saveBugReportToAppStorage,
                            onBuildFullReport = vm::buildFullReportText,
                            onShareFullReport = { vm.shareFullReport(context) },
                            onClearDiagnostics = vm::clearAllDiagnostics,
                            onCopyReport = { vm.copyToClipboard(it, "Full report copied") },
                            onNotify = vm::toast
                        )
                    }
                }
            }
        }

        if (showLiveDebug) {
            com.mariaray.app.ui.components.LiveDebugDialog(
                progress = progress,
                diagSummary = diagSummary,
                isRunningSelfTest = isRunningDebug,
                buildLiveBrief = vm::buildLiveDebugBrief,
                onRunSelfTest = vm::runDiagnostics,
                onSave = { vm.saveBugReportToAppStorage() },
                onShare = { vm.shareFullReport(context) },
                onCopy = { vm.copyToClipboard(it, "Live debug brief copied") },
                onClear = vm::clearAllDiagnostics,
                onDismiss = { showLiveDebug = false }
            )
        }
    }
}
