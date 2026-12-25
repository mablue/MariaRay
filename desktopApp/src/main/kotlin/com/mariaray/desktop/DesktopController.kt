package com.mariaray.desktop

import com.mariaray.shared.engine.DesktopCoreStatus
import com.mariaray.shared.engine.JvmDesktopCoreRunner
import com.mariaray.shared.engine.ProxySorter
import com.mariaray.shared.harvest.SubscriptionContentParser
import com.mariaray.shared.i18n.AppLanguage
import com.mariaray.shared.mesh.Bech32Codec
import com.mariaray.shared.mesh.JvmMeshCrypto
import com.mariaray.shared.mesh.JvmNostrMeshEngine
import com.mariaray.shared.mesh.MeshRuntimeSnapshot
import com.mariaray.shared.mesh.ParsedMeshInvite
import com.mariaray.shared.model.ConnectionStage
import com.mariaray.shared.model.CoreType
import com.mariaray.shared.model.DesyncMode
import com.mariaray.shared.model.MeshChannelRecord
import com.mariaray.shared.model.MeshEventRecord
import com.mariaray.shared.model.MeshIdentityRecord
import com.mariaray.shared.model.MeshRelayConfig
import com.mariaray.shared.model.ParsedProxy
import com.mariaray.shared.model.PipelineProgress
import com.mariaray.shared.model.ProxySortConfig
import com.mariaray.shared.model.RoutingMode
import com.mariaray.shared.model.SharedSettings
import com.mariaray.shared.model.StageStats
import com.mariaray.shared.model.SubLinkResult
import com.mariaray.shared.model.SubscriptionFeed
import com.mariaray.shared.model.VerifiedProxyRecord
import com.mariaray.shared.net.CoreReleaseInfo
import com.mariaray.shared.net.GitHubDeviceCodeInfo
import com.mariaray.shared.net.MultiplatformHarvester
import com.mariaray.shared.parser.UnifiedConfigParser
import com.mariaray.shared.stealth.JvmFreedomBridgeServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap

enum class DesktopTab {
    HOME,
    PROXIES,
    MESH,
    DISCOVER,
    SETTINGS,
    DONATE
}

data class DesktopUiState(
    val activeTab: DesktopTab = DesktopTab.HOME,
    val settings: SharedSettings = SharedSettings(),
    val progress: PipelineProgress = PipelineProgress(),
    val coreStatus: DesktopCoreStatus = DesktopCoreStatus(null, null, false, false, "Desktop"),
    val isDownloadingCores: Boolean = false,
    val coreDownloadLog: String = "",
    val proxies: List<VerifiedProxyRecord> = emptyList(),
    val isBatchTesting: Boolean = false,
    val batchTestStatus: String = "",
    val coreLogs: List<String> = emptyList(),
    val feeds: List<SubscriptionFeed> = emptyList(),
    val isSearchingSubs: Boolean = false,
    val searchResults: List<SubLinkResult> = emptyList(),
    val searchError: String? = null,
    val hasSearchedSubs: Boolean = false,
    val coreReleases: List<CoreReleaseInfo> = emptyList(),
    val githubDeviceCode: GitHubDeviceCodeInfo? = null,
    val githubStatus: String = "",
    val importStatus: String = "",
    val bridgeRunning: Boolean = false,
    val bridgeEndpoints: List<String> = emptyList(),
    val meshIdentity: MeshIdentityRecord = MeshIdentityRecord("Anon", "", "", ""),
    val meshSnapshot: MeshRuntimeSnapshot = MeshRuntimeSnapshot(),
    val meshChannels: List<MeshChannelRecord> = emptyList(),
    val selectedChannelId: String = "iran-survive",
    val meshEvents: List<MeshEventRecord> = emptyList(),
    val customRelays: List<MeshRelayConfig> = emptyList(),
    val meshSelfTestReport: String? = null,
    val statusBanner: String? = null
)

class DesktopController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = DesktopPersistence()
    private val coreRunner = JvmDesktopCoreRunner(store.dataDir)
    private var connectJob: Job? = null
    private var freedomBridge: JvmFreedomBridgeServer? = null

    private val _uiState = MutableStateFlow(
        DesktopUiState(
            settings = store.loadSettings(),
            coreStatus = coreRunner.getCoreStatus(),
            proxies = store.loadProxies(),
            feeds = store.loadFeeds(),
            meshIdentity = store.loadOrCreateIdentity(),
            meshChannels = store.loadChannels(),
            meshEvents = store.loadEvents(),
            customRelays = store.loadRelays()
        )
    )
    val uiState: StateFlow<DesktopUiState> = _uiState.asStateFlow()

    private val meshEngine: JvmNostrMeshEngine = JvmNostrMeshEngine(
        initialIdentity = { _uiState.value.meshIdentity },
        onEventReceived = { incoming -> handleIncomingMeshEvent(incoming) },
        socksProxyProvider = {
            val st = _uiState.value
            if (st.progress.stage == ConnectionStage.CONNECTED) {
                Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", st.progress.localSocksPort))
            } else null
        }
    )

    init {
        meshEngine.setCustomRelays(_uiState.value.customRelays.map { it.url })
        meshEngine.setTrackedChannels(_uiState.value.meshChannels.map { it.channelId })
        scope.launch {
            meshEngine.state.collect { snap ->
                _uiState.update { it.copy(meshSnapshot = snap) }
            }
        }
        val status = coreRunner.getCoreStatus()
        if (!status.singBoxReady || !status.xrayReady) {
            downloadCores()
        }
    }

    fun selectTab(tab: DesktopTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun dismissSelfTestReport() {
        _uiState.update { it.copy(meshSelfTestReport = null) }
    }

    fun downloadCores() {
        if (_uiState.value.isDownloadingCores) return
        scope.launch {
            _uiState.update { it.copy(isDownloadingCores = true, coreDownloadLog = "Fetching official sing-box & Xray-core...") }
            runCatching {
                coreRunner.downloadMissingCores { msg ->
                    _uiState.update { it.copy(coreDownloadLog = msg) }
                }
            }.onSuccess { status ->
                _uiState.update {
                    it.copy(
                        isDownloadingCores = false,
                        coreStatus = status,
                        coreDownloadLog = if (status.singBoxReady && status.xrayReady) "Dual-Core Ready (${status.osTag})" else "Partial core install"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isDownloadingCores = false, coreDownloadLog = "Download error: ${err.message}")
                }
            }
        }
    }

    fun updateSettings(transform: (SharedSettings) -> SharedSettings) {
        val prev = _uiState.value.settings
        val next = transform(prev)
        store.saveSettings(next)
        _uiState.update { it.copy(settings = next) }
        // Hot-apply or clear OS system proxy immediately when toggling while tunnel is active
        val st = _uiState.value
        if (st.progress.stage == ConnectionStage.CONNECTED &&
            (prev.applySystemProxy != next.applySystemProxy || prev.routingMode != next.routingMode)
        ) {
            val port = st.progress.localSocksPort
            if (next.applySystemProxy && next.routingMode != RoutingMode.DIRECT_TEST) {
                val msg = DesktopSystemProxy.enable(port, port + 1)
                _uiState.update {
                    it.copy(progress = it.progress.copy(systemProxyEnabled = DesktopSystemProxy.isApplied, message = msg))
                }
            } else {
                DesktopSystemProxy.disable()
                _uiState.update {
                    it.copy(progress = it.progress.copy(systemProxyEnabled = false, message = "Manual SOCKS5 :$port / HTTP :${port + 1}"))
                }
            }
        }
    }

    fun refreshCoreLogs() {
        _uiState.update { it.copy(coreLogs = coreRunner.getRecentCoreLogs()) }
    }

    fun setLanguage(lang: AppLanguage) = updateSettings { it.copy(languageCode = lang.code) }

    fun setSortConfig(cfg: ProxySortConfig) {
        updateSettings { it.copy(sortConfig = cfg) }
        val sorted = ProxySorter.sort(_uiState.value.proxies, cfg, _uiState.value.settings.requiredServices)
        store.saveProxies(sorted)
        _uiState.update { it.copy(proxies = sorted) }
    }

    fun toggleConnectOrDiscover() {
        val stage = _uiState.value.progress.stage
        if (stage == ConnectionStage.CONNECTED || stage == ConnectionStage.HARVESTING ||
            stage == ConnectionStage.STAGE_TCP || stage == ConnectionStage.STAGE_HTTP ||
            stage == ConnectionStage.CONNECTING
        ) {
            disconnect()
            return
        }
        connectJob?.cancel()
        connectJob = scope.launch {
            runConnectPipeline()
        }
    }

    private suspend fun runConnectPipeline() {
        var st = _uiState.value
        if (!st.coreStatus.singBoxReady && !st.coreStatus.xrayReady) {
            _uiState.update {
                it.copy(progress = it.progress.copy(stage = ConnectionStage.HARVESTING, message = "Installing sing-box / Xray binaries..."))
            }
            val downloaded = runCatching {
                coreRunner.downloadMissingCores { msg ->
                    _uiState.update { s -> s.copy(coreDownloadLog = msg) }
                }
            }.getOrNull()
            if (downloaded != null) _uiState.update { it.copy(coreStatus = downloaded) }
            st = _uiState.value
            if (!st.coreStatus.singBoxReady && !st.coreStatus.xrayReady) {
                _uiState.update {
                    it.copy(progress = PipelineProgress(ConnectionStage.ERROR, message = "Failed to download cores. Check internet or retry in Settings."))
                }
                return
            }
        }

        val currentProxies = st.proxies
        val verifiedExisting = ProxySorter.sort(
            currentProxies.filter { it.isVerified && it.pingMs > 0 },
            st.settings.sortConfig,
            st.settings.requiredServices
        )

        var candidateRecords = verifiedExisting
        if (candidateRecords.isEmpty()) {
            _uiState.update {
                it.copy(
                    progress = PipelineProgress(
                        stage = ConnectionStage.HARVESTING,
                        message = "Harvesting verified subscriptions..."
                    )
                )
            }
            val harvested = MultiplatformHarvester.autoHarvest(
                customInput = st.settings.customInput,
                enabledFeeds = st.feeds.filter { it.enabled },
                onProgress = { msg ->
                    _uiState.update { s -> s.copy(progress = s.progress.copy(message = msg)) }
                }
            )
            val parsedPool = (harvested.map { it.parsed to it.sourceLabel } + currentProxies.mapNotNull { rec ->
                UnifiedConfigParser.parse(rec.rawUri)?.let { it to rec.sourceLabel }
            }).distinctBy { it.first.fingerprint }

            if (parsedPool.isEmpty()) {
                _uiState.update {
                    it.copy(progress = PipelineProgress(ConnectionStage.ERROR, message = "No proxies found. Add or search subscriptions in Discover."))
                }
                return
            }

            _uiState.update {
                it.copy(
                    progress = PipelineProgress(
                        stage = ConnectionStage.STAGE_TCP,
                        total = parsedPool.size,
                        message = "TCP pre-flight probing ${parsedPool.size} candidates...",
                        stageStats = StageStats(harvested = harvested.size, uniqueValid = parsedPool.size)
                    )
                )
            }

            val tcpSem = Semaphore(st.settings.tcpConcurrency.coerceIn(6, 48))
            val tcpPassed = coroutineScope {
                parsedPool.take(120).map { (parsed, label) ->
                    async(Dispatchers.IO) {
                        tcpSem.withPermit {
                            val tcpMs = coreRunner.tcpPreFlight(parsed)
                            if (tcpMs > 0) Triple(parsed, label, tcpMs) else null
                        }
                    }
                }.awaitAll().filterNotNull().sortedBy { it.third }.take(28)
            }

            if (tcpPassed.isEmpty()) {
                _uiState.update {
                    it.copy(progress = PipelineProgress(ConnectionStage.ERROR, message = "No candidates passed TCP pre-flight."))
                }
                return
            }

            _uiState.update {
                it.copy(
                    progress = PipelineProgress(
                        stage = ConnectionStage.STAGE_HTTP,
                        total = tcpPassed.size,
                        message = "Real SOCKS5 verification across ${tcpPassed.size} nodes...",
                        stageStats = it.progress.stageStats.copy(tcpPassed = tcpPassed.size)
                    )
                )
            }

            val httpSem = Semaphore(st.settings.httpConcurrency.coerceIn(2, 12))
            val verifiedList = coroutineScope {
                tcpPassed.map { (parsed, label, _) ->
                    async(Dispatchers.IO) {
                        httpSem.withPermit {
                            val res = coreRunner.verifyNodeWithCore(
                                proxy = parsed,
                                utlsFingerprint = st.settings.utlsFingerprint,
                                desyncMode = if (st.settings.antiDpiDesync) st.settings.desyncMode else DesyncMode.OFF,
                                requiredServices = st.settings.requiredServices,
                                measureSpeed = true
                            )
                            if (res.passed) {
                                VerifiedProxyRecord(
                                    fingerprint = parsed.fingerprint,
                                    rawUri = parsed.rawUri,
                                    remark = parsed.remark,
                                    protocol = parsed.protocol.name,
                                    host = parsed.host,
                                    port = parsed.port,
                                    transport = parsed.transport,
                                    security = parsed.security,
                                    preferredCore = parsed.preferredCore.name,
                                    sourceLabel = label,
                                    pingMs = res.pingMs,
                                    speedKbps = res.speedKbps,
                                    exitCountry = res.exitCountry,
                                    exitIp = res.exitIp,
                                    unlockedServicesJson = res.unlockedServicesJson,
                                    isVerified = true,
                                    lastTestedAt = System.currentTimeMillis()
                                )
                            } else null
                        }
                    }
                }.awaitAll().filterNotNull()
            }

            if (verifiedList.isEmpty()) {
                _uiState.update {
                    it.copy(progress = PipelineProgress(ConnectionStage.ERROR, message = "No verified nodes responded to HTTP/HTTPS probes."))
                }
                return
            }

            val merged = (verifiedList + currentProxies).distinctBy { it.fingerprint }
            candidateRecords = ProxySorter.sort(merged, st.settings.sortConfig, st.settings.requiredServices)
            store.saveProxies(candidateRecords)
            _uiState.update { it.copy(proxies = candidateRecords) }
        }

        val candidatesToTry = candidateRecords.filter { it.isVerified }.ifEmpty { candidateRecords }.take(4)
        for (node in candidatesToTry) {
            if (startTunnelWithRecord(node)) return
        }
    }

    fun connectSpecificNode(fingerprint: String) {
        val node = _uiState.value.proxies.firstOrNull { it.fingerprint == fingerprint } ?: return
        connectJob?.cancel()
        connectJob = scope.launch {
            startTunnelWithRecord(node)
        }
    }

    private fun startTunnelWithRecord(node: VerifiedProxyRecord): Boolean {
        val st = _uiState.value
        val socksPort = st.settings.localSocksPort.coerceIn(1025, 65000)
        val httpPort = socksPort + 1
        _uiState.update {
            it.copy(
                progress = it.progress.copy(
                    stage = ConnectionStage.CONNECTING,
                    activeNodeId = node.fingerprint,
                    activeNodeName = node.remark,
                    message = "Starting tunnel: ${node.remark}..."
                )
            )
        }
        val ok = coreRunner.startLiveTunnel(
            node = node,
            localPort = socksPort,
            routingMode = st.settings.routingMode,
            utlsFingerprint = st.settings.utlsFingerprint,
            desyncMode = if (st.settings.antiDpiDesync) st.settings.desyncMode else DesyncMode.OFF
        )
        if (!ok) {
            val detail = coreRunner.lastTunnelError.ifBlank { "Core failed to bind local port :$socksPort" }
            _uiState.update {
                it.copy(
                    coreLogs = coreRunner.getRecentCoreLogs(),
                    progress = PipelineProgress(ConnectionStage.ERROR, message = detail)
                )
            }
            return false
        }
        val proxyMsg = if (st.settings.applySystemProxy && st.settings.routingMode != RoutingMode.DIRECT_TEST) {
            DesktopSystemProxy.enable(socksPort, httpPort)
        } else {
            DesktopSystemProxy.disable()
            "Manual SOCKS5 :$socksPort / HTTP :$httpPort"
        }
        _uiState.update {
            it.copy(
                coreLogs = coreRunner.getRecentCoreLogs(),
                progress = PipelineProgress(
                    stage = ConnectionStage.CONNECTED,
                    message = "$proxyMsg • ${node.pingMs.takeIf { p -> p > 0 } ?: "--"}ms",
                    activeNodeId = node.fingerprint,
                    activeNodeName = node.remark,
                    activeDnaSummary = "${node.preferredCore} • ${st.settings.utlsFingerprint} • ${if (st.settings.antiDpiDesync) st.settings.desyncMode.shortCode else "STD"}",
                    localSocksPort = socksPort,
                    systemProxyEnabled = DesktopSystemProxy.isApplied
                )
            )
        }
        return true
    }

    fun disconnect() {
        connectJob?.cancel()
        coreRunner.stopLiveTunnel()
        DesktopSystemProxy.disable()
        _uiState.update {
            it.copy(
                progress = PipelineProgress(
                    stage = ConnectionStage.IDLE,
                    message = "Tunnel stopped • Ready",
                    localSocksPort = it.settings.localSocksPort,
                    systemProxyEnabled = false
                )
            )
        }
    }

    fun retestNode(fingerprint: String) {
        val node = _uiState.value.proxies.firstOrNull { it.fingerprint == fingerprint } ?: return
        val parsed = UnifiedConfigParser.parse(node.rawUri) ?: return
        scope.launch {
            _uiState.update { it.copy(statusBanner = "Testing ${node.remark}...") }
            val res = coreRunner.verifyNodeWithCore(
                proxy = parsed,
                utlsFingerprint = _uiState.value.settings.utlsFingerprint,
                desyncMode = if (_uiState.value.settings.antiDpiDesync) _uiState.value.settings.desyncMode else DesyncMode.OFF,
                requiredServices = _uiState.value.settings.requiredServices,
                measureSpeed = true
            )
            val updated = _uiState.value.proxies.map { rec ->
                if (rec.fingerprint != fingerprint) rec
                else rec.copy(
                    pingMs = if (res.passed) res.pingMs else -1,
                    speedKbps = res.speedKbps,
                    exitCountry = res.exitCountry.ifBlank { rec.exitCountry },
                    exitIp = res.exitIp.ifBlank { rec.exitIp },
                    unlockedServicesJson = res.unlockedServicesJson,
                    isVerified = res.passed,
                    lastTestedAt = System.currentTimeMillis()
                )
            }
            val sorted = ProxySorter.sort(updated, _uiState.value.settings.sortConfig, _uiState.value.settings.requiredServices)
            store.saveProxies(sorted)
            _uiState.update {
                it.copy(
                    proxies = sorted,
                    statusBanner = if (res.passed) "${node.remark}: ${res.pingMs}ms (${res.speedKbps.toInt()} kbps)" else "${node.remark}: Unreachable"
                )
            }
        }
    }

    fun toggleFavorite(fingerprint: String) {
        val updated = _uiState.value.proxies.map {
            if (it.fingerprint == fingerprint) it.copy(isFavorite = !it.isFavorite) else it
        }
        val sorted = ProxySorter.sort(updated, _uiState.value.settings.sortConfig, _uiState.value.settings.requiredServices)
        store.saveProxies(sorted)
        _uiState.update { it.copy(proxies = sorted) }
    }

    fun deleteProxy(fingerprint: String) {
        val updated = _uiState.value.proxies.filterNot { it.fingerprint == fingerprint }
        store.saveProxies(updated)
        _uiState.update { it.copy(proxies = updated) }
    }

    fun clearAllProxies() {
        store.saveProxies(emptyList())
        _uiState.update { it.copy(proxies = emptyList()) }
    }

    fun testAllProxies(limit: Int = 24) {
        if (_uiState.value.isBatchTesting) return
        val targets = _uiState.value.proxies.take(limit)
        if (targets.isEmpty()) return
        scope.launch {
            val st = _uiState.value
            _uiState.update { it.copy(isBatchTesting = true, batchTestStatus = "Testing 0/${targets.size}...") }
            val sem = Semaphore(st.settings.httpConcurrency.coerceIn(2, 10))
            val results = ConcurrentHashMap<String, VerifiedProxyRecord>()
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            coroutineScope {
                targets.map { rec ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            val parsed = UnifiedConfigParser.parse(rec.rawUri)
                            if (parsed != null) {
                                val res = coreRunner.verifyNodeWithCore(
                                    proxy = parsed,
                                    utlsFingerprint = st.settings.utlsFingerprint,
                                    desyncMode = if (st.settings.antiDpiDesync) st.settings.desyncMode else DesyncMode.OFF,
                                    requiredServices = st.settings.requiredServices,
                                    measureSpeed = true
                                )
                                results[rec.fingerprint] = rec.copy(
                                    pingMs = if (res.passed) res.pingMs else -1,
                                    speedKbps = res.speedKbps,
                                    exitCountry = res.exitCountry.ifBlank { rec.exitCountry },
                                    exitIp = res.exitIp.ifBlank { rec.exitIp },
                                    unlockedServicesJson = res.unlockedServicesJson,
                                    isVerified = res.passed,
                                    lastTestedAt = System.currentTimeMillis()
                                )
                            }
                            val count = done.incrementAndGet()
                            _uiState.update { it.copy(batchTestStatus = "Testing $count/${targets.size}...") }
                        }
                    }
                }.awaitAll()
            }
            val merged = _uiState.value.proxies.map { results[it.fingerprint] ?: it }
            val sorted = ProxySorter.sort(merged, _uiState.value.settings.sortConfig, _uiState.value.settings.requiredServices)
            val okCount = results.values.count { it.isVerified }
            store.saveProxies(sorted)
            _uiState.update {
                it.copy(
                    proxies = sorted,
                    isBatchTesting = false,
                    batchTestStatus = "",
                    statusBanner = "Verified $okCount/${targets.size} nodes"
                )
            }
        }
    }

    fun exportProxiesBase64(nodes: List<VerifiedProxyRecord>): String {
        val raw = nodes.joinToString("\n") { it.rawUri }
        return com.mariaray.shared.util.MultiplatformUtils.encodeBase64(raw)
    }

    fun importAndVerify(rawInput: String) {
        val t = rawInput.trim()
        if (t.isBlank()) return
        scope.launch {
            _uiState.update { it.copy(importStatus = "Inspecting content & verifying...") }
            val lines = t.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val httpUrls = lines.filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
            val inlineText = lines.filterNot { it.startsWith("http://", true) || it.startsWith("https://", true) }.joinToString("\n")

            val added = ConcurrentHashMap<String, VerifiedProxyRecord>()
            val newFeeds = _uiState.value.feeds.toMutableList()
            val reasons = mutableListOf<String>()

            if (inlineText.isNotBlank()) {
                val classified = SubscriptionContentParser.classifyAndParse(inlineText, "DESKTOP_PASTE", explicitSingleImport = true)
                if (classified.isGenuineSubscription) {
                    classified.proxies.forEach { p -> added[p.fingerprint] = p.toRecord("Imported") }
                    reasons += classified.reason
                } else {
                    reasons += "Text rejected: ${classified.reason}"
                }
            }

            for (url in httpUrls) {
                val ins = MultiplatformHarvester.inspectAndVerifyUrl(url, url.substringAfter("://").take(36), "CUSTOM")
                if (ins.isValid) {
                    ins.proxies.forEach { p -> added[p.fingerprint] = p.toRecord(ins.title) }
                    if (newFeeds.none { it.url == ins.normalizedUrl }) {
                        newFeeds.add(0, SubscriptionFeed(ins.normalizedUrl, ins.title, ins.sourceType, enabled = true, lastUpdatedAt = System.currentTimeMillis()))
                    }
                    reasons += "${ins.title}: ${ins.reason}"
                } else {
                    reasons += "Rejected URL ($url): ${ins.reason}"
                }
            }

            val merged = (added.values.toList() + _uiState.value.proxies).distinctBy { it.fingerprint }
            val sorted = ProxySorter.sort(merged, _uiState.value.settings.sortConfig, _uiState.value.settings.requiredServices)
            store.saveProxies(sorted)
            store.saveFeeds(newFeeds)
            _uiState.update {
                it.copy(
                    proxies = sorted,
                    feeds = newFeeds,
                    importStatus = reasons.joinToString(" | ").ifBlank { "Done" }
                )
            }
        }
    }

    fun searchVerifiedSubs(query: String) {
        scope.launch {
            _uiState.update { it.copy(isSearchingSubs = true, searchError = null, hasSearchedSubs = true) }
            runCatching {
                val proxy = if (_uiState.value.progress.stage == ConnectionStage.CONNECTED) {
                    Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", _uiState.value.progress.localSocksPort))
                } else null
                MultiplatformHarvester.searchVerifiedSubscriptions(
                    customQuery = query,
                    socksProxy = proxy,
                    githubToken = _uiState.value.settings.githubToken
                )
            }.onSuccess { results ->
                _uiState.update { it.copy(isSearchingSubs = false, searchResults = results) }
            }.onFailure { err ->
                _uiState.update { it.copy(isSearchingSubs = false, searchError = err.message) }
            }
        }
    }

    fun addSubFeedAndHarvest(item: SubLinkResult) {
        importAndVerify(item.url)
    }

    fun toggleFeedEnabled(url: String) {
        val next = _uiState.value.feeds.map { if (it.url == url) it.copy(enabled = !it.enabled) else it }
        store.saveFeeds(next)
        _uiState.update { it.copy(feeds = next) }
    }

    fun deleteFeed(url: String) {
        val next = _uiState.value.feeds.filterNot { it.url == url }
        store.saveFeeds(next)
        _uiState.update { it.copy(feeds = next) }
    }

    fun checkLatestCores() {
        scope.launch {
            _uiState.update { it.copy(githubStatus = "Checking GitHub core releases...") }
            MultiplatformHarvester.checkLatestCoreReleases()
                .onSuccess { rels -> _uiState.update { it.copy(coreReleases = rels, githubStatus = "Up to date check complete") } }
                .onFailure { err -> _uiState.update { it.copy(githubStatus = "Check failed: ${err.message}") } }
        }
    }

    fun startGithubDeviceLogin(clientId: String) {
        if (clientId.isBlank()) {
            _uiState.update { it.copy(githubStatus = "Enter a GitHub OAuth Client ID first.") }
            return
        }
        updateSettings { it.copy(githubClientId = clientId.trim()) }
        scope.launch {
            MultiplatformHarvester.requestGithubDeviceCode(clientId)
                .onSuccess { info ->
                    _uiState.update { it.copy(githubDeviceCode = info, githubStatus = "Open ${info.verificationUri} & enter ${info.userCode}") }
                    MultiplatformHarvester.pollGithubDeviceToken(clientId, info)
                        .onSuccess { tok ->
                            updateSettings { it.copy(githubToken = tok) }
                            _uiState.update { it.copy(githubDeviceCode = null, githubStatus = "GitHub authenticated") }
                        }
                        .onFailure { err ->
                            _uiState.update { it.copy(githubStatus = "Auth error: ${err.message}") }
                        }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(githubStatus = "Device code failed: ${err.message}") }
                }
        }
    }

    fun publishVerifiedGist(encodeBase64: Boolean = true) {
        val tok = _uiState.value.settings.githubToken
        if (tok.isBlank()) {
            _uiState.update { it.copy(githubStatus = "Sign in to GitHub first.") }
            return
        }
        val uris = (_uiState.value.proxies.filter { it.isVerified }.ifEmpty { _uiState.value.proxies }).joinToString("\n") { it.rawUri }
        if (uris.isBlank()) {
            _uiState.update { it.copy(githubStatus = "No proxies to publish.") }
            return
        }
        scope.launch {
            _uiState.update { it.copy(githubStatus = "Publishing Gist...") }
            MultiplatformHarvester.publishGist(tok, uris, encodeBase64)
                .onSuccess { url ->
                    updateSettings { it.copy(githubLastPublishedUrl = url) }
                    _uiState.update { it.copy(githubStatus = "Published: $url") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(githubStatus = "Publish failed: ${err.message}") }
                }
        }
    }

    fun toggleFreedomBridge() {
        val current = freedomBridge
        if (current != null && current.isRunning()) {
            current.close()
            freedomBridge = null
            _uiState.update { it.copy(bridgeRunning = false, bridgeEndpoints = emptyList()) }
        } else {
            val server = JvmFreedomBridgeServer(5858) {
                val st = _uiState.value
                if (st.progress.stage == ConnectionStage.CONNECTED) st.progress.localSocksPort
                else st.settings.localSocksPort
            }
            server.start()
            freedomBridge = server
            _uiState.update { it.copy(bridgeRunning = true, bridgeEndpoints = server.getShareEndpoints()) }
        }
    }

    fun connectMesh() {
        meshEngine.startAndConnect(_uiState.value.settings.meshRelayPort)
    }

    fun selectMeshChannel(channelId: String) {
        _uiState.update { it.copy(selectedChannelId = channelId) }
    }

    fun sendMeshMessage(text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        val st = _uiState.value
        val ch = st.meshChannels.firstOrNull { it.channelId == st.selectedChannelId } ?: return
        val uris = UnifiedConfigParser.extractAllUris(clean)
        val firstProxy = if (uris.size == 1) uris.first() else ""
        val wireContent = if (ch.isPrivate && ch.secretKeyB64.isNotBlank()) {
            JvmMeshCrypto.encryptText(clean, ch.secretKeyB64)
        } else clean
        val (rec, evJson) = JvmMeshCrypto.createSignedEvent(
            identity = st.meshIdentity,
            channelId = ch.channelId,
            kind = if (firstProxy.isNotBlank()) 43 else if (ch.isPrivate) 42 else 1,
            content = wireContent,
            isEncrypted = ch.isPrivate && ch.secretKeyB64.isNotBlank(),
            proxyUri = firstProxy
        )
        meshEngine.publishSignedEvent(evJson, rec.copy(content = clean, isEncrypted = ch.isPrivate))
        appendMeshEvent(rec.copy(content = clean, isEncrypted = ch.isPrivate))
    }

    fun shareBestProxyToMesh() {
        val list = _uiState.value.proxies
        val best = list.firstOrNull { it.isVerified } ?: list.firstOrNull()
        if (best == null) {
            _uiState.update { it.copy(statusBanner = "No proxies in list to share yet.") }
            return
        }
        sendMeshMessage("${best.remark} (${best.pingMs}ms)\n${best.rawUri}")
    }

    fun shareAllVerifiedToMesh() {
        val list = _uiState.value.proxies.filter { it.isVerified }.ifEmpty { _uiState.value.proxies }.take(60)
        if (list.isEmpty()) {
            _uiState.update { it.copy(statusBanner = "No proxies in list to share yet.") }
            return
        }
        val payload = list.joinToString("\n") { it.rawUri }
        sendMeshMessage(payload)
    }

    fun shareSpecificProxyToMesh(proxy: VerifiedProxyRecord) {
        sendMeshMessage("${proxy.remark}\n${proxy.rawUri}")
    }

    fun createPrivateRoom(roomName: String) {
        val ch = MeshChannelRecord(
            channelId = JvmMeshCrypto.generateRoomId(),
            name = roomName.trim().ifBlank { "Guard Room" },
            isPrivate = true,
            secretKeyB64 = JvmMeshCrypto.generateRoomSecret(),
            lastActivityAt = System.currentTimeMillis()
        )
        val next = listOf(ch) + _uiState.value.meshChannels
        store.saveChannels(next)
        meshEngine.setTrackedChannels(next.map { it.channelId })
        _uiState.update { it.copy(meshChannels = next, selectedChannelId = ch.channelId) }
    }

    fun joinInviteOrRelay(raw: String) {
        when (val parsed = JvmMeshCrypto.parseInviteOrPeer(raw)) {
            is ParsedMeshInvite.RoomInvite -> {
                val ch = MeshChannelRecord(parsed.channelId, parsed.name, isPrivate = true, secretKeyB64 = parsed.secretKeyB64, lastActivityAt = System.currentTimeMillis())
                val next = (listOf(ch) + _uiState.value.meshChannels.filterNot { it.channelId == ch.channelId })
                store.saveChannels(next)
                meshEngine.setTrackedChannels(next.map { it.channelId })
                parsed.peerEndpoint?.let { addCustomRelay(it) }
                _uiState.update { it.copy(meshChannels = next, selectedChannelId = ch.channelId, statusBanner = "Joined room ${ch.name}") }
            }
            is ParsedMeshInvite.PeerEndpoint -> {
                addCustomRelay(parsed.endpoint)
                _uiState.update { it.copy(statusBanner = "Added & syncing relay ${parsed.endpoint}") }
            }
            null -> _uiState.update { it.copy(statusBanner = "Unrecognized ws://, wss://, IP:port, or mray://room link") }
        }
    }

    fun addCustomRelay(url: String) {
        val clean = url.trim().let { if (!it.startsWith("ws://") && !it.startsWith("wss://")) "ws://$it" else it }
        val next = (_uiState.value.customRelays + MeshRelayConfig(clean, isCustom = true)).distinctBy { it.url }
        store.saveRelays(next)
        meshEngine.setCustomRelays(next.map { it.url })
        meshEngine.connectAllRelays()
        _uiState.update { it.copy(customRelays = next) }
    }

    fun removeCustomRelay(url: String) {
        val next = _uiState.value.customRelays.filterNot { it.url == url }
        store.saveRelays(next)
        meshEngine.setCustomRelays(next.map { it.url })
        _uiState.update { it.copy(customRelays = next) }
    }

    fun runMeshSelfTest() {
        val report = meshEngine.runSelfTestReport()
        _uiState.update { it.copy(meshSelfTestReport = report) }
    }

    private fun handleIncomingMeshEvent(raw: MeshEventRecord) {
        val ch = _uiState.value.meshChannels.firstOrNull { it.channelId == raw.channelId }
        val decodedContent = if (raw.isEncrypted && ch != null && ch.secretKeyB64.isNotBlank()) {
            JvmMeshCrypto.decryptText(raw.content, ch.secretKeyB64) ?: "[Encrypted Guard Message]"
        } else raw.content
        appendMeshEvent(raw.copy(content = decodedContent))
    }

    private fun appendMeshEvent(ev: MeshEventRecord) {
        val current = _uiState.value.meshEvents
        if (current.any { it.eventId == ev.eventId }) return
        val next = (current + ev).sortedBy { it.createdAt }.takeLast(500)
        store.saveEvents(next)
        _uiState.update { it.copy(meshEvents = next) }
    }

    fun getCurrentRoomInviteUri(): String? {
        val ch = _uiState.value.meshChannels.firstOrNull { it.channelId == _uiState.value.selectedChannelId }
            ?: return Bech32Codec.encodeNpub(_uiState.value.meshIdentity.pubIdHex)
        val ep = _uiState.value.meshSnapshot.localUrls.firstOrNull { !it.contains("127.0.0.1") }
        return if (ch.isPrivate && ch.secretKeyB64.isNotBlank()) {
            JvmMeshCrypto.buildRoomInviteUri(ch.channelId, ch.name, ch.secretKeyB64, ep)
        } else {
            ep ?: Bech32Codec.encodeNpub(_uiState.value.meshIdentity.pubIdHex)
        }
    }

    fun shutdown() {
        disconnect()
        runCatching { freedomBridge?.close() }
        runCatching { meshEngine.close() }
        coreRunner.stopAll()
    }

    private fun ParsedProxy.toRecord(sourceLabel: String): VerifiedProxyRecord = VerifiedProxyRecord(
        fingerprint = fingerprint,
        rawUri = rawUri,
        remark = remark,
        protocol = protocol.name,
        host = host,
        port = port,
        transport = transport,
        security = security,
        preferredCore = preferredCore.name,
        sourceLabel = sourceLabel
    )
}
