package com.mariaray.app.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mariaray.app.DebugReport
import com.mariaray.app.MariaVpnService
import com.mariaray.app.SubLinkResult
import com.mariaray.app.core.engine.CoreCapabilities
import com.mariaray.app.core.engine.DualCoreRunner
import com.mariaray.app.core.engine.FastFilterEngine
import com.mariaray.app.core.github.CoreReleaseChecker
import com.mariaray.app.core.github.CoreReleaseInfo
import com.mariaray.app.core.github.DeviceCodeInfo
import com.mariaray.app.core.github.GitHubPublisher
import com.mariaray.app.core.harvest.MultiSourceHarvester
import com.mariaray.app.core.harvest.SubscriptionContentParser
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.data.local.MariaDatabase
import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.data.local.SubscriptionSourceEntity
import com.mariaray.app.data.local.UserPreferencesRepository
import com.mariaray.app.data.local.UserSettings
import com.mariaray.app.data.model.ConnectionStage
import com.mariaray.app.data.model.PipelineProgress
import com.mariaray.app.data.model.RoutingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import com.mariaray.app.core.mesh.MeshCrypto
import com.mariaray.app.core.mesh.MeshNetworkManager
import com.mariaray.app.core.mesh.MeshRelayState
import com.mariaray.app.core.stealth.AutoEvolveManager
import com.mariaray.app.data.local.BridgeProfileEntity
import com.mariaray.app.data.local.MeshChannelEntity
import com.mariaray.app.data.local.MeshEventEntity
import com.mariaray.app.data.local.MeshPeerEntity
import com.mariaray.app.data.local.MutationScoreEntity
import com.mariaray.app.data.model.ChameleonSkin
import com.mariaray.app.data.model.DesyncMode
import com.mariaray.app.data.model.ProxySortConfig
import com.mariaray.app.ui.i18n.AppLanguage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

data class InstalledAppInfo(
    val packageName: String,
    val label: String
)

data class ServiceScanState(
    val isScanning: Boolean = false,
    val scanned: Int = 0,
    val total: Int = 0,
    val statusText: String = ""
)

class MariaViewModel(app: Application) : AndroidViewModel(app) {
    private val db = MariaDatabase.get(app)
    private val prefs = UserPreferencesRepository(app)
    private val runner = DualCoreRunner(app)
    private val filterEngine = FastFilterEngine(app)
    private val meshManager = MeshNetworkManager.getInstance(app)
    private var serviceScanJob: Job? = null
    private var rerankJob: Job? = null

    val progress: StateFlow<PipelineProgress> = MariaVpnService.progress

    val proxies: StateFlow<List<ProxyNodeEntity>> = db.proxyDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sources: StateFlow<List<SubscriptionSourceEntity>> = db.sourceDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<UserSettings> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    private val _coreCaps = MutableStateFlow(runner.capabilities())
    val coreCaps: StateFlow<CoreCapabilities> = _coreCaps.asStateFlow()

    private val _searchResults = MutableStateFlow<List<SubLinkResult>>(emptyList())
    val searchResults: StateFlow<List<SubLinkResult>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _coreReleases = MutableStateFlow<List<CoreReleaseInfo>>(emptyList())
    val coreReleases: StateFlow<List<CoreReleaseInfo>> = _coreReleases.asStateFlow()

    private val _checkingReleases = MutableStateFlow(false)
    val checkingReleases: StateFlow<Boolean> = _checkingReleases.asStateFlow()

    private val _debugReport = MutableStateFlow("")
    val debugReport: StateFlow<String> = _debugReport.asStateFlow()

    private val _isRunningDebug = MutableStateFlow(false)
    val isRunningDebug: StateFlow<Boolean> = _isRunningDebug.asStateFlow()

    private val _deviceCode = MutableStateFlow<DeviceCodeInfo?>(null)
    val deviceCode: StateFlow<DeviceCodeInfo?> = _deviceCode.asStateFlow()

    private val _ghStatus = MutableStateFlow("")
    val ghStatus: StateFlow<String> = _ghStatus.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _recheckingNodeId = MutableStateFlow<String?>(null)
    val recheckingNodeId: StateFlow<String?> = _recheckingNodeId.asStateFlow()

    private val _diagSummary = MutableStateFlow(
        com.mariaray.app.core.diagnostics.CrashAndLogStore.getSummary(app)
    )
    val diagSummary: StateFlow<com.mariaray.app.core.diagnostics.DiagnosticsSummary> =
        _diagSummary.asStateFlow()

    private val _serviceScanState = MutableStateFlow(ServiceScanState())
    val serviceScanState: StateFlow<ServiceScanState> = _serviceScanState.asStateFlow()

    private val _isReranking = MutableStateFlow(false)
    val isReranking: StateFlow<Boolean> = _isReranking.asStateFlow()

    private val _meshSelfTestReport = MutableStateFlow("")
    val meshSelfTestReport: StateFlow<String> = _meshSelfTestReport.asStateFlow()

    private val _isRunningMeshTest = MutableStateFlow(false)
    val isRunningMeshTest: StateFlow<Boolean> = _isRunningMeshTest.asStateFlow()

    val meshState: StateFlow<MeshRelayState> = meshManager.state
    val meshChannels: StateFlow<List<MeshChannelEntity>> = db.meshDao().observeChannels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val meshPeers: StateFlow<List<MeshPeerEntity>> = db.meshDao().observePeers()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val meshTotalEvents: StateFlow<Int> = db.meshDao().observeTotalEventCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val mutationScores: StateFlow<List<MutationScoreEntity>> = db.polymorphDao().observeRecentScores()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val bridges: StateFlow<List<BridgeProfileEntity>> = db.polymorphDao().observeBridges()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _currentIspKey = MutableStateFlow(AutoEvolveManager(app).detectCurrentIspKey())
    val currentIspKey: StateFlow<String> = _currentIspKey.asStateFlow()

    private val _selectedMeshChannelId = MutableStateFlow("iran-survive")
    val selectedMeshChannelId: StateFlow<String> = _selectedMeshChannelId.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedMeshEvents: StateFlow<List<MeshEventEntity>> = _selectedMeshChannelId
        .flatMapLatest { cid -> db.meshDao().observeEventsForChannel(cid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val staleEpodonios = "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/All_Configs_Sub.txt"
            db.sourceDao().delete(staleEpodonios)
            val currentPrefs = prefs.settings.first()
            if (!currentPrefs.sourcesSeeded) {
                if (db.sourceDao().getEnabled().isEmpty()) {
                    db.sourceDao().upsertAll(MultiSourceHarvester.DEFAULT_CURATED_SOURCES)
                }
                prefs.markSourcesSeeded()
            }
            loadInstalledLauncherApps()
            refreshDiagnosticsSummary()
            meshManager.ensureInitializedAndMaybeStart()
        }
        // Optional lightweight cached proxy re-ranker (strictly OFF by default; never runs full pipeline)
        viewModelScope.launch {
            settings
                .map { it.autoRefreshProxies to it.autoRefreshIntervalMinutes }
                .distinctUntilChanged()
                .collectLatest { (enabled, intervalMin) ->
                    if (!enabled) return@collectLatest
                    while (true) {
                        delay(intervalMin.coerceIn(3, 30) * 60_000L)
                        val stage = progress.value.stage
                        if ((stage == ConnectionStage.CONNECTED || stage == ConnectionStage.IDLE) &&
                            proxies.value.isNotEmpty() &&
                            !_isReranking.value &&
                            serviceScanJob?.isActive != true
                        ) {
                            runCatching {
                                _isReranking.value = true
                                filterEngine.refreshCachedVerifiedRanking(maxNodes = 24)
                            }
                            _isReranking.value = false
                        }
                    }
                }
        }
        // Auto-reconnect Mesh fallbacks whenever VPN tunnel transitions to CONNECTED
        viewModelScope.launch {
            progress
                .map { it.stage }
                .distinctUntilChanged()
                .collectLatest { stage ->
                    if (stage == ConnectionStage.CONNECTED && meshState.value.isRunning) {
                        delay(800L)
                        meshManager.syncAllPeersOnce(deepLanScan = false)
                    }
                }
        }
    }

    private fun loadInstalledLauncherApps() {
        val ctx = getApplication<Application>()
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        val list = resolved.mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == ctx.packageName) return@mapNotNull null
            val label = ri.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg }
            InstalledAppInfo(pkg, label)
        }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
        _installedApps.value = list
    }

    fun startAutoConnect() {
        val ctx = getApplication<Application>()
        val i = Intent(ctx, MariaVpnService::class.java).apply {
            action = MariaVpnService.ACTION_AUTO_CONNECT
        }
        ContextCompat.startForegroundService(ctx, i)
    }

    fun connectNode(nodeId: String) {
        val ctx = getApplication<Application>()
        val i = Intent(ctx, MariaVpnService::class.java).apply {
            action = MariaVpnService.ACTION_CONNECT_NODE
            putExtra(MariaVpnService.EXTRA_NODE_ID, nodeId)
        }
        ContextCompat.startForegroundService(ctx, i)
    }

    fun connectBridge(bridgeId: String) {
        val ctx = getApplication<Application>()
        val i = Intent(ctx, MariaVpnService::class.java).apply {
            action = MariaVpnService.ACTION_CONNECT_BRIDGE
            putExtra(MariaVpnService.EXTRA_BRIDGE_ID, bridgeId)
        }
        ContextCompat.startForegroundService(ctx, i)
    }

    fun mutateNow() {
        val ctx = getApplication<Application>()
        _currentIspKey.value = AutoEvolveManager(ctx).detectCurrentIspKey()
        if (progress.value.stage == ConnectionStage.CONNECTED) {
            val i = Intent(ctx, MariaVpnService::class.java).apply {
                action = MariaVpnService.ACTION_MUTATE_NOW
            }
            ContextCompat.startForegroundService(ctx, i)
            toast("Mutating PolyMorph protocol DNA...")
        } else {
            viewModelScope.launch {
                val dna = AutoEvolveManager(ctx).selectDna(settings.value, forceMutate = true)
                toast("Next DNA staged: ${dna.skin.badge}•${dna.desyncMode.shortCode} (${dna.ispKey})")
            }
        }
    }

    fun toggleFreedomBridge(enable: Boolean) {
        if (enable) {
            meshManager.startFreedomBridge(settings.value.bridgePort) {
                MariaVpnService.activeSocksPortForBridge.takeIf { it > 0 }
            }
            toast("Freedom Bridge server started on :${settings.value.bridgePort}")
        } else {
            meshManager.stopFreedomBridge()
            toast("Freedom Bridge server stopped")
        }
    }

    fun deleteBridge(bridgeId: String) {
        viewModelScope.launch { db.polymorphDao().deleteBridge(bridgeId) }
    }

    fun disconnect() {
        val ctx = getApplication<Application>()
        val i = Intent(ctx, MariaVpnService::class.java).apply {
            action = MariaVpnService.ACTION_DISCONNECT
        }
        ctx.startService(i)
    }

    fun needsVpnPermission(): Intent? {
        val mode = settings.value.routingMode
        if (mode == RoutingMode.DIRECT_TEST) return null
        return VpnService.prepare(getApplication())
    }

    fun isWorkingOrConnected(): Boolean =
        progress.value.stage != ConnectionStage.IDLE && progress.value.stage != ConnectionStage.ERROR

    fun setRoutingMode(mode: RoutingMode) {
        viewModelScope.launch { prefs.setRoutingMode(mode) }
    }

    fun setUtlsFingerprint(fp: String) {
        viewModelScope.launch { prefs.setUtlsFingerprint(fp) }
    }

    fun setConcurrency(tcp: Int, probe: Int) {
        viewModelScope.launch { prefs.setConcurrency(tcp, probe) }
    }

    fun setAntiDpiDesync(enabled: Boolean) {
        viewModelScope.launch { prefs.setAntiDpiDesync(enabled) }
    }

    fun setPreferredSkin(skin: ChameleonSkin) {
        viewModelScope.launch { prefs.setPreferredSkin(skin) }
    }

    fun setAutoEvolve(enabled: Boolean) {
        viewModelScope.launch { prefs.setAutoEvolve(enabled) }
    }

    fun setStealthDiscovery(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setStealthDiscovery(enabled)
            meshManager.applyStealthDiscovery(enabled)
        }
    }

    fun setPinnedDesyncMode(mode: DesyncMode?) {
        viewModelScope.launch { prefs.setPinnedDesyncMode(mode) }
    }

    fun setAutoRefreshProxies(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setAutoRefreshProxies(enabled)
            toast(
                if (enabled) "Auto-Refresh enabled (lightweight cached re-ranking)"
                else "Auto-Refresh disabled"
            )
        }
    }

    fun setAutoRefreshIntervalMinutes(minutes: Int) {
        viewModelScope.launch { prefs.setAutoRefreshIntervalMinutes(minutes) }
    }

    fun setProxySortConfig(config: ProxySortConfig) {
        viewModelScope.launch { prefs.setProxySortConfig(config) }
    }

    fun setAppLanguage(language: AppLanguage) {
        viewModelScope.launch { prefs.setAppLanguage(language) }
    }

    fun rerankCachedProxiesNow() {
        if (rerankJob?.isActive == true) return
        rerankJob = viewModelScope.launch {
            _isReranking.value = true
            val alive = runCatching {
                filterEngine.refreshCachedVerifiedRanking(maxNodes = 24)
            }.getOrDefault(0)
            _isReranking.value = false
            toast(if (alive > 0) "Re-ranked $alive responsive cached proxies" else "No cached proxies to re-rank")
        }
    }

    fun clearMutationScores() {
        viewModelScope.launch {
            db.polymorphDao().clearScores()
            toast("Cleared Auto-Evolve ISP scorecard")
        }
    }

    fun toggleRequiredService(serviceId: String) {
        viewModelScope.launch { prefs.toggleRequiredService(serviceId) }
    }

    fun toggleBypassApp(pkg: String) {
        viewModelScope.launch { prefs.toggleBypassApp(pkg) }
    }

    fun toggleFavorite(node: ProxyNodeEntity) {
        viewModelScope.launch {
            db.proxyDao().setFavorite(node.fingerprint, !node.isFavorite)
        }
    }

    fun recheckServices(node: ProxyNodeEntity) {
        viewModelScope.launch {
            _recheckingNodeId.value = node.fingerprint
            filterEngine.recheckServicesForNode(node, settings.value.utlsFingerprint)
            _recheckingNodeId.value = null
            toast("Service check updated for ${node.remark}")
        }
    }

    fun saveEditedUri(oldNode: ProxyNodeEntity, newUri: String) {
        viewModelScope.launch {
            val parsed = UnifiedConfigParser.parse(newUri.trim())
            if (parsed == null) {
                toast("Invalid proxy URI syntax")
                return@launch
            }
            val updated = oldNode.copy(
                rawUri = parsed.rawUri,
                remark = parsed.remark,
                protocol = parsed.protocol.name,
                host = parsed.host,
                port = parsed.port,
                transport = parsed.transport,
                security = parsed.security
            )
            db.proxyDao().upsert(updated)
            toast("Config updated")
        }
    }

    fun importRawInput(input: String) {
        viewModelScope.launch(Dispatchers.IO) {
            prefs.saveCustomInput(input)
            val classified = SubscriptionContentParser.classifyAndParse(
                rawBody = input,
                sourceHint = "INLINE",
                explicitSingleImport = true
            )
            if (classified.proxies.isNotEmpty()) {
                val entities = classified.proxies.take(600).map { p ->
                    ProxyNodeEntity(
                        fingerprint = p.fingerprint,
                        rawUri = p.rawUri,
                        remark = p.remark,
                        protocol = p.protocol.name,
                        host = p.host,
                        port = p.port,
                        transport = p.transport,
                        security = p.security,
                        preferredCore = p.preferredCore.name,
                        sourceLabel = "Imported (${classified.kind.name})"
                    )
                }
                entities.chunked(150).forEach { batch ->
                    db.proxyDao().upsertAll(batch)
                }
                withContext(Dispatchers.Main) {
                    toast("Imported ${entities.size} configs (${classified.reason})")
                }
            } else if (input.trim().startsWith("http")) {
                addSource(input.trim(), "Custom Subscription", "CUSTOM")
                withContext(Dispatchers.Main) { toast("Saved subscription URL") }
            } else {
                withContext(Dispatchers.Main) { toast("Saved input for next auto-filter") }
            }
        }
    }

    fun addSource(url: String, title: String, type: String) {
        viewModelScope.launch {
            db.sourceDao().upsertAll(
                listOf(
                    SubscriptionSourceEntity(
                        url = url.trim(),
                        title = title.ifBlank { url.take(40) },
                        sourceType = type,
                        enabled = true,
                        lastUpdatedAt = System.currentTimeMillis()
                    )
                )
            )
        }
    }

    fun toggleSource(url: String, enabled: Boolean) {
        viewModelScope.launch { db.sourceDao().setEnabled(url, enabled) }
    }

    fun deleteSource(url: String) {
        viewModelScope.launch { db.sourceDao().delete(url) }
    }

    fun clearAllSources() {
        viewModelScope.launch {
            db.sourceDao().deleteAll()
            toast("Cleared all feeds — next connect will search live first")
        }
    }

    fun runAdvancedSearch(query: String) {
        viewModelScope.launch {
            _isSearching.value = true
            runCatching {
                MultiSourceHarvester.advancedSearch(
                    query = query,
                    context = getApplication(),
                    utlsFingerprint = settings.value.utlsFingerprint
                )
            }
                .onSuccess { _searchResults.value = it }
                .onFailure { toast("Search error: ${it.message}") }
            _isSearching.value = false
        }
    }

    fun checkCoreReleases() {
        viewModelScope.launch {
            _checkingReleases.value = true
            CoreReleaseChecker.checkLatestReleases()
                .onSuccess { _coreReleases.value = it }
                .onFailure { toast("Release check failed: ${it.message}") }
            _checkingReleases.value = false
        }
    }

    fun refreshDiagnosticsSummary() {
        _diagSummary.value = com.mariaray.app.core.diagnostics.CrashAndLogStore.getSummary(getApplication())
    }

    fun runDiagnostics() {
        viewModelScope.launch {
            _isRunningDebug.value = true
            val res = withContext(Dispatchers.IO) {
                DebugReport.runAll(getApplication())
            }
            _debugReport.value = DebugReport.format(res)
            refreshDiagnosticsSummary()
            _isRunningDebug.value = false
        }
    }

    fun buildFullReportText(): String =
        com.mariaray.app.core.diagnostics.CrashAndLogStore.buildFullBundleText(
            getApplication(),
            _debugReport.value
        )

    fun buildLiveDebugBrief(): String =
        com.mariaray.app.core.diagnostics.CrashAndLogStore.buildLiveDeveloperBrief(
            context = getApplication(),
            progress = progress.value,
            settings = settings.value,
            coreCaps = coreCaps.value,
            proxies = proxies.value,
            sources = sources.value,
            latestSelfTest = _debugReport.value
        )

    fun saveBugReportToAppStorage(): String {
        val file = com.mariaray.app.core.diagnostics.CrashAndLogStore.saveFullBundleToAppStorage(
            getApplication(),
            _debugReport.value
        )
        refreshDiagnosticsSummary()
        toast("Saved report: ${file.name}")
        return file.readText()
    }

    fun shareFullReport(activityContext: Context) {
        val fullText = buildFullReportText().let {
            if (it.length > 250_000) it.take(250_000) + "\n...[truncated]" else it
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "MariaRay Bug, Crash & Self-Test Report")
            putExtra(Intent.EXTRA_TEXT, fullText)
        }
        runCatching {
            activityContext.startActivity(Intent.createChooser(intent, "Share MariaRay Report"))
        }.onFailure {
            toast("Unable to open share chooser")
        }
    }

    fun clearAllDiagnostics() {
        com.mariaray.app.core.diagnostics.CrashAndLogStore.clearAllLogs(getApplication())
        _debugReport.value = ""
        refreshDiagnosticsSummary()
        toast("Cleared saved bugs, crashes & self-test logs")
    }

    fun startGitHubDeviceFlow(clientId: String) {
        viewModelScope.launch {
            prefs.saveGitHubClientId(clientId)
            _ghStatus.value = "Requesting GitHub device code..."
            GitHubPublisher.requestDeviceCode(clientId)
                .onSuccess { info ->
                    _deviceCode.value = info
                    _ghStatus.value = "Enter code ${info.userCode} at github.com/login/device"
                    val tokenRes = GitHubPublisher.pollDeviceToken(clientId, info)
                    tokenRes.onSuccess { tok ->
                        _deviceCode.value = null
                        connectWithPat(tok)
                    }.onFailure { err ->
                        _ghStatus.value = err.message ?: "Device flow failed"
                    }
                }
                .onFailure { err ->
                    _ghStatus.value = err.message ?: "Failed to start Device Flow"
                }
        }
    }

    fun connectWithPat(token: String) {
        viewModelScope.launch {
            _ghStatus.value = "Verifying GitHub token..."
            GitHubPublisher.fetchUser(token)
                .onSuccess { user ->
                    prefs.saveGitHubAuth(token.trim(), user.login)
                    _ghStatus.value = "Connected as @${user.login}"
                    toast("GitHub connected: @${user.login}")
                }
                .onFailure { err ->
                    _ghStatus.value = err.message ?: "Invalid GitHub token"
                }
        }
    }

    fun disconnectGitHub() {
        viewModelScope.launch {
            prefs.saveGitHubAuth("", "")
            _deviceCode.value = null
            _ghStatus.value = "Signed out of GitHub"
        }
    }

    fun publishToGist(encodeBase64: Boolean) {
        viewModelScope.launch {
            val tok = settings.value.githubToken
            if (tok.isBlank()) {
                toast("Connect GitHub first")
                return@launch
            }
            val uris = proxies.value.filter { it.isVerified }.ifEmpty { proxies.value }.map { it.rawUri }
            _ghStatus.value = "Publishing ${uris.size} configs to Gist..."
            GitHubPublisher.publishToGist(tok, uris, encodeBase64)
                .onSuccess { url ->
                    prefs.saveLastPublishedUrl(url)
                    _ghStatus.value = "Published Gist subscription (${uris.size} nodes)"
                    copyToClipboard(url, "Subscription URL copied!")
                }
                .onFailure { err ->
                    _ghStatus.value = err.message ?: "Publish failed"
                }
        }
    }

    fun publishToRepo(owner: String, repo: String, path: String, encodeBase64: Boolean) {
        viewModelScope.launch {
            val tok = settings.value.githubToken
            if (tok.isBlank()) {
                toast("Connect GitHub first")
                return@launch
            }
            val uris = proxies.value.filter { it.isVerified }.ifEmpty { proxies.value }.map { it.rawUri }
            _ghStatus.value = "Publishing ${uris.size} configs to $owner/$repo..."
            GitHubPublisher.publishToRepoFile(tok, owner, repo, path, uris, encodeBase64)
                .onSuccess { url ->
                    prefs.saveLastPublishedUrl(url)
                    _ghStatus.value = "Published to $owner/$repo (${uris.size} nodes)"
                    copyToClipboard(url, "Raw Repo Sub URL copied!")
                }
                .onFailure { err ->
                    _ghStatus.value = err.message ?: "Repo publish failed"
                }
        }
    }

    fun clearProxies() {
        viewModelScope.launch {
            db.proxyDao().deleteAll()
            toast("Cleared proxy cache")
        }
    }

    fun stopServiceScan() {
        serviceScanJob?.cancel()
        serviceScanJob = null
        _serviceScanState.value = ServiceScanState(isScanning = false, statusText = "")
    }

    fun startBackgroundServiceScan(silentIfEmpty: Boolean = false) {
        if (serviceScanJob?.isActive == true) return
        serviceScanJob = viewModelScope.launch {
            try {
                _serviceScanState.value = ServiceScanState(
                    isScanning = true,
                    statusText = "Checking unprobed cached proxies..."
                )
                val count = filterEngine.scanUnprobedServicesInBackground(
                    utlsFingerprint = settings.value.utlsFingerprint,
                    maxNodes = 40
                ) { scanned, total, remark ->
                    _serviceScanState.value = ServiceScanState(
                        isScanning = true,
                        scanned = scanned,
                        total = total,
                        statusText = "Checking $scanned/$total: $remark"
                    )
                }
                _serviceScanState.value = if (count == 0 && !coreCaps.value.hasAnyCore) {
                    ServiceScanState(
                        isScanning = false,
                        statusText = if (silentIfEmpty) "" else "No direct SOCKS/HTTP nodes to probe (Release APK needed for VLESS/VMess/Trojan)"
                    )
                } else if (count == 0) {
                    ServiceScanState(
                        isScanning = false,
                        statusText = if (silentIfEmpty) "" else "All cached proxies already checked"
                    )
                } else {
                    ServiceScanState(
                        isScanning = false,
                        scanned = count,
                        total = count,
                        statusText = "Checked $count proxies"
                    )
                }
                if (!silentIfEmpty && count == 0 && !coreCaps.value.hasAnyCore) {
                    toast("Pre-flight APK: native .so cores needed for non-SOCKS service checks")
                }
                if (_serviceScanState.value.statusText.isNotBlank()) {
                    delay(3500L)
                    if (!_serviceScanState.value.isScanning) {
                        _serviceScanState.value = ServiceScanState()
                    }
                }
            } finally {
                if (_serviceScanState.value.isScanning) {
                    _serviceScanState.value = ServiceScanState()
                }
            }
        }
    }

    // ---- P2P Nostr Mesh Actions ----

    fun selectMeshChannel(channelId: String) {
        _selectedMeshChannelId.value = channelId
    }

    fun toggleMeshRelay(enable: Boolean) {
        viewModelScope.launch {
            prefs.setMeshAutoRelay(enable)
            if (enable) meshManager.startRelay(settings.value.meshRelayPort)
            else meshManager.stopRelay()
        }
    }

    fun updateMeshAlias(alias: String) {
        viewModelScope.launch {
            meshManager.updateAlias(alias)
            toast("Anonymous ID updated")
        }
    }

    fun regenerateMeshIdentity() {
        viewModelScope.launch(Dispatchers.IO) {
            val fresh = meshManager.regenerateAnonymousIdentity()
            withContext(Dispatchers.Main) { toast("New ID: ${fresh.alias}") }
        }
    }

    fun syncMeshNow() {
        viewModelScope.launch(Dispatchers.IO) {
            meshManager.refreshLocalIps()
            meshManager.syncAllPeersOnce(deepLanScan = true)
        }
    }

    fun runMeshSelfTestAndCopy() {
        if (_isRunningMeshTest.value) return
        viewModelScope.launch {
            _isRunningMeshTest.value = true
            val report = com.mariaray.app.core.mesh.MeshDiagnostics.runComprehensiveSelfTest(getApplication())
            _meshSelfTestReport.value = report
            _isRunningMeshTest.value = false
            copyToClipboard(report, "Mesh self-test copied")
            refreshDiagnosticsSummary()
        }
    }

    fun clearMeshSelfTestReport() {
        _meshSelfTestReport.value = ""
    }

    fun addCustomMeshRelay(rawUrl: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = meshManager.addCustomRelay(rawUrl)
            withContext(Dispatchers.Main) {
                res.onSuccess { norm -> toast("Added relay: $norm") }
                    .onFailure { err -> toast(err.message ?: "Invalid relay URL") }
            }
        }
    }

    fun removeCustomMeshRelay(url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            meshManager.removeCustomRelay(url)
        }
    }

    fun sharePlainText(activityContext: Context, text: String, subject: String = "MariaRay Mesh Self-Test") {
        val safeText = if (text.length > 250_000) text.take(250_000) + "\n...[truncated]" else text
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, safeText)
        }
        runCatching {
            activityContext.startActivity(Intent.createChooser(intent, subject))
        }.onFailure {
            toast("Unable to open share chooser")
        }
    }

    fun sendMeshMessage(text: String, attachBestProxy: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val proxyUri = if (attachBestProxy) {
                val best = proxies.value.firstOrNull { it.fingerprint == progress.value.activeNodeId }
                    ?: proxies.value.firstOrNull { it.isVerified }
                    ?: proxies.value.firstOrNull()
                best?.rawUri.orEmpty()
            } else ""
            if (attachBestProxy && proxyUri.isBlank()) {
                withContext(Dispatchers.Main) { toast("No proxy available to share yet") }
                return@launch
            }
            val ok = meshManager.sendMessage(_selectedMeshChannelId.value, text, proxyUri)
            if (!ok) {
                withContext(Dispatchers.Main) { toast("Enter a message first") }
            }
        }
    }

    fun createMeshChannel(name: String, isPrivate: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val created = meshManager.createChannel(name, isPrivate)
            _selectedMeshChannelId.value = created.channelId
            withContext(Dispatchers.Main) {
                toast(if (isPrivate) "Created encrypted room: ${created.name}" else "Created channel: ${created.name}")
            }
        }
    }

    fun importMeshInviteOrPeer(raw: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val status = meshManager.importInviteOrPeer(raw)
            withContext(Dispatchers.Main) { toast(status) }
        }
    }

    fun removeMeshPeer(endpoint: String) {
        viewModelScope.launch(Dispatchers.IO) { meshManager.removePeer(endpoint) }
    }

    fun buildChannelInviteUri(channel: MeshChannelEntity): String {
        val ep = meshState.value.primaryEndpoint.takeIf { !it.startsWith("127.") }
        return MeshCrypto.buildRoomInviteUri(channel.channelId, channel.name, channel.secretKeyB64, ep)
    }

    fun buildMyPeerInviteUri(): String =
        MeshCrypto.buildPeerInviteUri(meshState.value.primaryEndpoint, meshState.value.identityAlias)

    fun importMeshProxyAndConnect(uri: String) {
        viewModelScope.launch {
            val parsed = UnifiedConfigParser.parse(uri.trim())
            if (parsed == null) {
                toast("Invalid proxy link")
                return@launch
            }
            val entity = ProxyNodeEntity(
                fingerprint = parsed.fingerprint,
                rawUri = parsed.rawUri,
                remark = parsed.remark,
                protocol = parsed.protocol.name,
                host = parsed.host,
                port = parsed.port,
                transport = parsed.transport,
                security = parsed.security,
                preferredCore = parsed.preferredCore.name,
                sourceLabel = "P2P Mesh"
            )
            db.proxyDao().upsert(entity)
            toast("Imported ${entity.remark} from Mesh")
            connectNode(entity.fingerprint)
        }
    }

    fun copyToClipboard(text: String, msg: String) {
        val ctx = getApplication<Application>()
        val safeText = if (text.length > 350_000) text.take(350_000) + "\n...[truncated]" else text
        runCatching {
            val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cb.setPrimaryClip(ClipData.newPlainText("MariaRay", safeText))
            toast(msg)
        }.onFailure {
            toast("Clipboard limit exceeded")
        }
    }

    fun toast(msg: String) {
        Toast.makeText(getApplication(), msg, Toast.LENGTH_SHORT).show()
    }
}
