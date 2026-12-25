package com.mariaray.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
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
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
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
import com.mariaray.app.ui.i18n.LocalStrings
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.i18n.stringsFor
import com.mariaray.app.ui.screens.AccessPassWizardScreen
import com.mariaray.app.ui.screens.DiscoverSubScreen
import com.mariaray.app.ui.screens.HomeScreen
import com.mariaray.app.ui.screens.MeshScreen
import com.mariaray.app.ui.screens.ProxiesScreen
import com.mariaray.app.ui.screens.SettingsDiagnosticsScreen
import com.mariaray.app.ui.components.FuzzyAuraBackground
import com.mariaray.app.ui.theme.MariaColors
import com.mariaray.app.ui.theme.MariaRayTheme
import kotlinx.serialization.Serializable

@Serializable object HomeRoute
@Serializable object ProxiesRoute
@Serializable object MeshRoute
@Serializable object DiscoverRoute
@Serializable object SettingsRoute
@Serializable object AccessPassRoute

private data class NavTab<T : Any>(
    val route: T,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

class MainActivity : ComponentActivity() {
    private var openProxiesRequest by mutableStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(MariaColors.ObsidianBg.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(MariaColors.SurfaceNavy.toArgb())
        )
        if (savedInstanceState == null && isTilePreferencesIntent(intent)) {
            openProxiesRequest++
        }
        setContent {
            MariaRayTheme {
                MariaRayApp(
                    openProxiesRequest = openProxiesRequest,
                    onConsumeOpenProxies = { openProxiesRequest = 0L }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isTilePreferencesIntent(intent)) {
            openProxiesRequest++
        }
    }

    private fun isTilePreferencesIntent(intent: Intent?): Boolean =
        intent?.action == TileService.ACTION_QS_TILE_PREFERENCES
}

@Composable
fun MariaRayApp(
    vm: MariaViewModel = viewModel(),
    openProxiesRequest: Long = 0L,
    onConsumeOpenProxies: () -> Unit = {}
) {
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
    val serviceScanState by vm.serviceScanState.collectAsStateWithLifecycle()
    val meshState by vm.meshState.collectAsStateWithLifecycle()
    val meshChannels by vm.meshChannels.collectAsStateWithLifecycle()
    val selectedMeshChannelId by vm.selectedMeshChannelId.collectAsStateWithLifecycle()
    val selectedMeshEvents by vm.selectedMeshEvents.collectAsStateWithLifecycle()
    val meshPeers by vm.meshPeers.collectAsStateWithLifecycle()
    val meshTotalEvents by vm.meshTotalEvents.collectAsStateWithLifecycle()
    val bridges by vm.bridges.collectAsStateWithLifecycle()
    val mutationScores by vm.mutationScores.collectAsStateWithLifecycle()
    val currentIspKey by vm.currentIspKey.collectAsStateWithLifecycle()
    val isReranking by vm.isReranking.collectAsStateWithLifecycle()
    val meshSelfTestReport by vm.meshSelfTestReport.collectAsStateWithLifecycle()
    val isRunningMeshTest by vm.isRunningMeshTest.collectAsStateWithLifecycle()
    val fuzzyCircle by vm.fuzzyCircle.collectAsStateWithLifecycle()
    val accessPass by vm.accessPass.collectAsStateWithLifecycle()
    val accessPassRates by vm.accessPassRates.collectAsStateWithLifecycle()

    var pendingNodeConnectId by remember { mutableStateOf<String?>(null) }
    var pendingBridgeConnectId by remember { mutableStateOf<String?>(null) }
    var showLiveDebug by remember { mutableStateOf(false) }

    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val targetBridge = pendingBridgeConnectId
            val targetNode = pendingNodeConnectId
            pendingBridgeConnectId = null
            pendingNodeConnectId = null
            when {
                targetBridge != null -> vm.connectBridge(targetBridge)
                targetNode != null -> vm.connectNode(targetNode)
                else -> vm.startAutoConnect()
            }
        } else {
            pendingNodeConnectId = null
            pendingBridgeConnectId = null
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
            pendingBridgeConnectId = null
            vpnLauncher.launch(prep)
        } else {
            if (nodeId != null) vm.connectNode(nodeId) else vm.startAutoConnect()
        }
    }

    fun triggerConnectBridge(bridgeId: String) {
        val prep = android.net.VpnService.prepare(context)
        if (prep != null) {
            pendingBridgeConnectId = bridgeId
            pendingNodeConnectId = null
            vpnLauncher.launch(prep)
        } else {
            vm.connectBridge(bridgeId)
        }
    }

    val resolvedLanguage = settings.appLanguage.resolve()
    val appStrings = remember(resolvedLanguage) { stringsFor(resolvedLanguage) }
    val layoutDirection = if (resolvedLanguage.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr

    fun navigateTab(route: Any) {
        navController.navigate(route) {
            popUpTo(HomeRoute) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(openProxiesRequest) {
        if (openProxiesRequest > 0L) {
            navigateTab(ProxiesRoute)
            onConsumeOpenProxies()
        }
    }

    CompositionLocalProvider(
        LocalStrings provides appStrings,
        LocalLayoutDirection provides layoutDirection
    ) {
        val str = S
        val tabs = listOf(
            NavTab(HomeRoute, str.navHome, Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),
            NavTab(ProxiesRoute, str.navProxies, Icons.Rounded.Public, Icons.Outlined.Public, "nav_proxies"),
            NavTab(MeshRoute, str.navMesh, Icons.Rounded.Hub, Icons.Outlined.Hub, "nav_mesh"),
            NavTab(DiscoverRoute, str.navDiscover, Icons.Rounded.Explore, Icons.Outlined.Explore, "nav_discover"),
            NavTab(SettingsRoute, str.navSettings, Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings")
        )

        val isConnected = progress.stage == com.mariaray.app.data.model.ConnectionStage.CONNECTED
        val isError = progress.stage == com.mariaray.app.data.model.ConnectionStage.ERROR
        val isWorking = progress.stage != com.mariaray.app.data.model.ConnectionStage.IDLE && !isConnected && !isError

        FuzzyAuraBackground(
            isConnected = isConnected,
            isWorking = isWorking,
            isError = isError,
            focusAngleDeg = fuzzyCircle.focusAngleDeg
        ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 600.dp
            val isWizardScreen = currentDest?.hasRoute(AccessPassRoute::class) == true

            Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavRail && !isWizardScreen) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MariaColors.GlassDock,
                            border = BorderStroke(
                                1.dp,
                                MariaColors.glassBorderBrush(
                                    accent = if (isConnected) MariaColors.EmeraldSignal else MariaColors.LuminousCyan,
                                    strength = if (isConnected) 0.55f else 0.36f
                                )
                            ),
                            shadowElevation = 10.dp
                        ) {
                            NavigationBar(
                                containerColor = Color.Transparent,
                                contentColor = MariaColors.InkPrimary,
                                windowInsets = WindowInsets(0, 0, 0, 0)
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
                                            selectedIconColor = if (isConnected) MariaColors.EmeraldSignal else MariaColors.LuminousCyan,
                                            selectedTextColor = if (isConnected) MariaColors.EmeraldSignal else MariaColors.LuminousCyan,
                                            indicatorColor = (if (isConnected) MariaColors.EmeraldSignal else MariaColors.ElectricViolet).copy(alpha = 0.24f),
                                            unselectedIconColor = MariaColors.InkSecondary,
                                            unselectedTextColor = MariaColors.InkSecondary
                                        )
                                    )
                                }
                            }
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
                if (useNavRail && !isWizardScreen) {
                    NavigationRail(
                        containerColor = MariaColors.GlassDock,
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
                                    selectedIconColor = if (isConnected) MariaColors.EmeraldSignal else MariaColors.LuminousCyan,
                                    selectedTextColor = if (isConnected) MariaColors.EmeraldSignal else MariaColors.LuminousCyan,
                                    indicatorColor = (if (isConnected) MariaColors.EmeraldSignal else MariaColors.ElectricViolet).copy(alpha = 0.24f),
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
                        HomeScreen(
                            progress = progress,
                            settings = settings,
                            activeNode = activeNode,
                            verifiedCount = proxies.count { it.isVerified },
                            totalProxyCount = proxies.size,
                            sourceCount = sources.count { it.enabled },
                            coreCaps = coreCaps,
                            fuzzyCircle = fuzzyCircle,
                            accessPass = accessPass,
                            currentLanguage = settings.appLanguage,
                            onSetLanguage = vm::setAppLanguage,
                            onMainActionClick = {
                                if (vm.isWorkingOrConnected()) vm.disconnect()
                                else triggerConnect(null)
                            },
                            onRoutingModeChange = vm::setRoutingMode,
                            onOpenProxies = { navigateTab(ProxiesRoute) },
                            onOpenDiscover = { navigateTab(DiscoverRoute) },
                            onOpenLiveDebug = { showLiveDebug = true },
                            onOpenAccessPass = {
                                vm.refreshAccessPassSnapshot()
                                navController.navigate(AccessPassRoute) { launchSingleTop = true }
                            },
                            onQuickShareInvite = { vm.shareInviteCode(context) },
                            onMutateDna = vm::mutateNow
                        )
                    }
                    composable<ProxiesRoute> {
                        ProxiesScreen(
                            proxies = proxies,
                            activeNodeId = progress.activeNodeId,
                            recheckingNodeId = recheckingNodeId,
                            coreCaps = coreCaps,
                            serviceScanState = serviceScanState,
                            sortConfig = settings.proxySortConfig,
                            requiredServices = settings.requiredServices,
                            onUpdateSortConfig = vm::setProxySortConfig,
                            onScanServices = { vm.startBackgroundServiceScan(silentIfEmpty = false) },
                            onStopScanServices = vm::stopServiceScan,
                            onConnectNode = { triggerConnect(it.fingerprint) },
                            onToggleFavorite = vm::toggleFavorite,
                            onRecheckServices = vm::recheckServices,
                            onEditConfig = vm::saveEditedUri,
                            onCopyUri = { vm.copyToClipboard(it, "Config URI copied") },
                            onShareProxyList = { list, b64 -> vm.shareProxyList(context, list, b64) },
                            onCopyProxyList = vm::copyProxyList,
                            onShareText = { title, txt -> vm.sharePlainText(context, txt, title) },
                            onQrScanned = { raw ->
                                vm.handleScannedQr(raw, com.mariaray.app.ui.QrScanTarget.PROXIES)
                            },
                            onClearAll = vm::clearProxies
                        )
                    }
                    composable<MeshRoute> {
                        MeshScreen(
                            meshState = meshState,
                            channels = meshChannels,
                            selectedChannelId = selectedMeshChannelId,
                            events = selectedMeshEvents,
                            peers = meshPeers,
                            bridges = bridges,
                            proxies = proxies,
                            totalEventsCount = meshTotalEvents,
                            meshSelfTestReport = meshSelfTestReport,
                            isRunningMeshTest = isRunningMeshTest,
                            onSelectChannel = vm::selectMeshChannel,
                            onToggleRelay = vm::toggleMeshRelay,
                            onToggleFreedomBridge = vm::toggleFreedomBridge,
                            onConnectBridge = { triggerConnectBridge(it) },
                            onDeleteBridge = vm::deleteBridge,
                            onSyncNow = vm::syncMeshNow,
                            onRunMeshSelfTest = vm::runMeshSelfTestAndCopy,
                            onClearMeshSelfTest = vm::clearMeshSelfTestReport,
                            onAddCustomRelay = vm::addCustomMeshRelay,
                            onRemoveCustomRelay = vm::removeCustomMeshRelay,
                            onShareText = { txt -> vm.sharePlainText(context, txt) },
                            onSendMessage = vm::sendMeshMessage,
                            onShareBestSingleProxy = { msg ->
                                vm.sendMeshProxySelection(msg, com.mariaray.app.ui.MeshProxyShareMode.BEST_SINGLE)
                            },
                            onShareSpecificSingleProxy = { msg, node ->
                                vm.sendMeshProxySelection(msg, com.mariaray.app.ui.MeshProxyShareMode.SPECIFIC_SINGLE, node)
                            },
                            onShareAllProxies = { msg ->
                                vm.sendMeshProxySelection(msg, com.mariaray.app.ui.MeshProxyShareMode.ALL_LIST)
                            },
                            onCreateChannel = vm::createMeshChannel,
                            onImportInviteOrPeer = vm::importMeshInviteOrPeer,
                            onRemovePeer = vm::removeMeshPeer,
                            onBuildRoomInviteUri = vm::buildChannelInviteUri,
                            onBuildMyPeerInviteUri = vm::buildMyPeerInviteUri,
                            onImportProxyAndConnect = { uri -> vm.importMeshProxyAndConnect(uri) },
                            onImportProxyList = vm::importMeshProxyList,
                            onScanQrResult = { raw, target ->
                                vm.handleScannedQr(
                                    raw = raw,
                                    target = when (target) {
                                        "relay" -> com.mariaray.app.ui.QrScanTarget.NOSTR_RELAY
                                        "join" -> com.mariaray.app.ui.QrScanTarget.MESH_PEER
                                        else -> com.mariaray.app.ui.QrScanTarget.AUTO
                                    }
                                )
                            },
                            onUpdateAlias = vm::updateMeshAlias,
                            onRegenerateIdentity = vm::regenerateMeshIdentity,
                            onCopy = vm::copyToClipboard
                        )
                    }
                    composable<DiscoverRoute> {
                        val lastSearchedQuery by vm.lastSearchedQuery.collectAsStateWithLifecycle()
                        val verifyingSourceUrl by vm.verifyingSourceUrl.collectAsStateWithLifecycle()
                        DiscoverSubScreen(
                            settings = settings,
                            sources = sources,
                            searchResults = searchResults,
                            isSearching = isSearching,
                            lastSearchedQuery = lastSearchedQuery,
                            verifyingSourceUrl = verifyingSourceUrl,
                            deviceCode = deviceCode,
                            ghStatus = ghStatus,
                            verifiedCount = proxies.count { it.isVerified },
                            fuzzyCircle = fuzzyCircle,
                            isConnectedOrActive = progress.stage != com.mariaray.app.data.model.ConnectionStage.IDLE && progress.stage != com.mariaray.app.data.model.ConnectionStage.ERROR,
                            onResetFuzzyCircle = vm::resetFuzzyCircle,
                            onEvolveFuzzyQueries = vm::evolveFuzzyQueries,
                            onAddFuzzyKeyword = vm::addFuzzyKeyword,
                            onToggleFuzzyKeyword = vm::toggleFuzzyKeyword,
                            onRemoveFuzzyKeyword = vm::removeFuzzyKeyword,
                            onClearFuzzyKeywords = vm::clearFuzzyKeywords,
                            onAddFuzzyExcludedKeyword = vm::addFuzzyExcludedKeyword,
                            onToggleFuzzyExcludedKeyword = vm::toggleFuzzyExcludedKeyword,
                            onRemoveFuzzyExcludedKeyword = vm::removeFuzzyExcludedKeyword,
                            onClearFuzzyExcludedKeywords = vm::clearFuzzyExcludedKeywords,
                            onImportInput = vm::importRawInput,
                            onRunSearch = vm::runAdvancedSearch,
                            onAddSource = vm::addSource,
                            onToggleSource = vm::toggleSource,
                            onDeleteSource = vm::deleteSource,
                            onClearAllSources = vm::clearAllSources,
                            onStartDeviceFlow = vm::startGitHubDeviceFlow,
                            onConnectPat = vm::connectWithPat,
                            onDisconnectGitHub = vm::disconnectGitHub,
                            onPublishGist = vm::publishToGist,
                            onPublishRepo = vm::publishToRepo,
                            onScanQrResult = { raw ->
                                vm.handleScannedQr(raw, com.mariaray.app.ui.QrScanTarget.DISCOVER)
                            },
                            onShareText = { title, txt -> vm.sharePlainText(context, txt, title) },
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
                            currentIspKey = currentIspKey,
                            mutationScores = mutationScores,
                            isReranking = isReranking,
                            onSetFingerprint = vm::setUtlsFingerprint,
                            onSetConcurrency = vm::setConcurrency,
                            onSetAntiDpiDesync = vm::setAntiDpiDesync,
                            onSetPreferredSkin = vm::setPreferredSkin,
                            onSetAutoEvolve = vm::setAutoEvolve,
                            onSetStealthDiscovery = vm::setStealthDiscovery,
                            onSetPinnedDesyncMode = vm::setPinnedDesyncMode,
                            onSetAutoRefresh = vm::setAutoRefreshProxies,
                            onSetAutoRefreshInterval = vm::setAutoRefreshIntervalMinutes,
                            onSetLanguage = vm::setAppLanguage,
                            onRerankNow = vm::rerankCachedProxiesNow,
                            onMutateNow = vm::mutateNow,
                            onClearMutationScores = vm::clearMutationScores,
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
                    composable<AccessPassRoute> {
                        AccessPassWizardScreen(
                            snapshot = accessPass,
                            rates = accessPassRates,
                            onBack = { navController.popBackStack() },
                            onRefreshRates = vm::refreshAccessPassRates,
                            onSaveManualRate = vm::setManualUsdtTomanRate,
                            onCreateOrder = vm::createPurchaseOrder,
                            onUpdateOrderTxHash = vm::updatePurchaseOrderTxHash,
                            onCancelOrder = vm::cancelPurchaseOrder,
                            onGenerateLightningInvoice = vm::generateLightningInvoice,
                            onVerifyLightningOrder = vm::verifyLightningOrder,
                            onShareInvite = { vm.shareInviteCode(context) },
                            onCopyText = vm::copyToClipboard,
                            onRedeemInvite = vm::redeemInviteCode,
                            onActivateLicense = vm::activateLicenseToken,
                            onSyncNostr = vm::syncAccessPassWithNostr,
                            onSubmitNostrClaim = vm::submitNostrClaim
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
    }
}
