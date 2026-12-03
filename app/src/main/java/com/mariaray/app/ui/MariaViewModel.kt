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

data class InstalledAppInfo(
    val packageName: String,
    val label: String
)

class MariaViewModel(app: Application) : AndroidViewModel(app) {
    private val db = MariaDatabase.get(app)
    private val prefs = UserPreferencesRepository(app)
    private val runner = DualCoreRunner(app)
    private val filterEngine = FastFilterEngine(app)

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

    init {
        viewModelScope.launch(Dispatchers.IO) {
            if (db.sourceDao().getEnabled().isEmpty()) {
                db.sourceDao().upsertAll(MultiSourceHarvester.DEFAULT_CURATED_SOURCES)
            }
            loadInstalledLauncherApps()
            refreshDiagnosticsSummary()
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
        viewModelScope.launch {
            prefs.saveCustomInput(input)
            val uris = UnifiedConfigParser.extractAllUris(input)
            if (uris.isNotEmpty()) {
                val entities = uris.mapNotNull { u ->
                    val p = UnifiedConfigParser.parse(u) ?: return@mapNotNull null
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
                        sourceLabel = "Imported"
                    )
                }
                db.proxyDao().upsertAll(entities)
                toast("Imported ${entities.size} configs")
            } else if (input.trim().startsWith("http")) {
                addSource(input.trim(), "Custom Subscription", "CUSTOM")
                toast("Saved subscription URL")
            } else {
                toast("Saved input for next auto-filter")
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

    fun runAdvancedSearch(query: String) {
        viewModelScope.launch {
            _isSearching.value = true
            runCatching { MultiSourceHarvester.advancedSearch(query) }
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
        val fullText = buildFullReportText()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "MariaRay Bug, Crash & Self-Test Report")
            putExtra(Intent.EXTRA_TEXT, fullText)
        }
        activityContext.startActivity(Intent.createChooser(intent, "Share MariaRay Report"))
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

    fun copyToClipboard(text: String, msg: String) {
        val ctx = getApplication<Application>()
        val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("MariaRay", text))
        toast(msg)
    }

    fun toast(msg: String) {
        Toast.makeText(getApplication(), msg, Toast.LENGTH_SHORT).show()
    }
}
