package com.mariaray.app.core.engine

import android.content.Context
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.fuzzy.FuzzyCircleEngine
import com.mariaray.app.core.harvest.HarvestedProxy
import com.mariaray.app.core.harvest.MultiSourceHarvester
import com.mariaray.app.core.harvest.SourceRankStore
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.data.local.MariaDatabase
import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.data.local.UserSettings
import com.mariaray.app.data.model.ConnectionStage
import com.mariaray.app.data.model.ParsedProxy
import com.mariaray.app.data.model.PipelineProgress
import com.mariaray.app.data.model.SanctionedService
import com.mariaray.app.data.model.ServiceStatus
import com.mariaray.app.data.model.StageStats
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

class FastFilterEngine(private val context: Context) {
    private val db = MariaDatabase.get(context)
    private val runner = DualCoreRunner(context)

    @Volatile private var cancelled = false

    companion object {
        @Volatile private var lastPrewarmAtMs: Long = 0L
        private const val PREWARM_COOLDOWN_MS = 45_000L
    }

    fun stop() {
        cancelled = true
        runner.stopAll()
    }

    fun capabilities(): CoreCapabilities = runner.capabilities()

    /**
     * Ultra-lightweight readiness check (zero subscription downloads, zero HTTP bulk traffic).
     * Gently refreshes TCP reachability of the top few cached nodes so one-tap Connect & the
     * Quick Settings tile respond rapidly without suspicious background activity.
     */
    suspend fun prewarmLight(maxNodes: Int = 4): Int = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (now - lastPrewarmAtMs < PREWARM_COOLDOWN_MS) return@withContext 0
        lastPrewarmAtMs = now
        SourceRankStore.ensureLoaded(context)

        val topCached = db.proxyDao().getCachedNodesForRerank(limit = (maxNodes * 3).coerceAtLeast(8))
            .sortedWith(
                compareByDescending<ProxyNodeEntity> { it.isFavorite }
                    .thenByDescending { it.isVerified }
                    .thenByDescending { it.unlockedServices().size }
                    .thenBy { if (it.pingMs > 0) it.pingMs else Int.MAX_VALUE }
            )
            .take(maxNodes.coerceIn(1, 6))
        if (topCached.isEmpty()) return@withContext 0

        val sem = Semaphore(3)
        val updated = ConcurrentLinkedQueue<ProxyNodeEntity>()
        coroutineScope {
            topCached.forEach { entity ->
                launch {
                    sem.withPermit {
                        val parsed = UnifiedConfigParser.parse(entity.rawUri) ?: return@withPermit
                        val ping = runner.tcpAndTlsPreFlight(parsed, timeoutMs = 700)
                        if (ping > 0) {
                            updated.add(entity.copy(pingMs = ping, lastTestedAt = now))
                        }
                    }
                }
            }
        }
        val list = updated.toList()
        if (list.isNotEmpty()) upsertChunked(list)
        list.size
    }

    /**
     * Smart Tiered Fast-Connect Pipeline:
     * 1) Instant Cache Lane: probes top previously-verified cached proxies in parallel first.
     * 2) Ranked Feed Focus: probes historically top-ranked feeds (plus 1 exploratory feed),
     *    sampling small random batches and focusing immediately on the first working feed.
     * 3) Smart Live Discovery: only runs randomized multi-query discovery when Tiers 1 & 2 miss.
     */
    suspend fun runSmartFastConnectPipeline(
        settings: UserSettings,
        onProgress: suspend (PipelineProgress) -> Unit
    ): List<ProxyNodeEntity> = withContext(Dispatchers.IO) {
        cancelled = false
        SourceRankStore.ensureLoaded(context)
        val caps = runner.capabilities()
        val probeDesync = if (settings.antiDpiDesyncEnabled) {
            settings.pinnedDesyncMode ?: com.mariaray.app.data.model.DesyncMode.TLS_SNI_SPLIT
        } else {
            com.mariaray.app.data.model.DesyncMode.OFF
        }
        val now = System.currentTimeMillis()
        var stats = StageStats()

        // --- PHASE 1: Recursive Proxy Core Re-Entry Gate ---
        // Directly re-injects proven proxies from the center Core ring back into Phase 1.
        // If they pass -> instant connect & 4-ring reinforcement. Otherwise -> branch outward!
        val corePlan = FuzzyCircleEngine.planRecursiveStart(context, maxCoreCandidates = 10)
        val rawCached = db.proxyDao().getCachedNodesForRerank(limit = 32)
        val rawCachedFiltered = rawCached.filterNot { FuzzyCircleEngine.isRemarkExcluded(context, it.remark) }
            .ifEmpty { rawCached }
        val coreFpRank = corePlan.coreFingerprints.withIndex().associate { it.value to it.index }
        val cachedEntities = rawCachedFiltered
            .sortedWith(
                compareByDescending<ProxyNodeEntity> { FuzzyCircleEngine.userKeywordPriorityScore(context, it.remark) }
                    .thenBy { coreFpRank[it.fingerprint] ?: Int.MAX_VALUE }
                    .thenByDescending { it.isFavorite }
                    .thenByDescending { it.isVerified }
                    .thenByDescending { node ->
                        if (settings.requiredServices.isEmpty()) 0
                        else {
                            val unlocked = node.unlockedServices().map { it.id }.toSet()
                            settings.requiredServices.count { it in unlocked }
                        }
                    }
                    .thenByDescending { it.unlockedServices().size }
                    .thenByDescending { it.speedKbps }
                    .thenBy { if (it.pingMs > 0) it.pingMs else Int.MAX_VALUE }
            )
            .take(10)

        if (cachedEntities.isNotEmpty()) {
            val cachedItems = cachedEntities.mapNotNull { entity ->
                UnifiedConfigParser.parse(entity.rawUri)?.let { parsed ->
                    HarvestedProxy(parsed, entity.sourceLabel.ifBlank { "Cached" })
                }
            }
            if (cachedItems.isNotEmpty()) {
                onProgress(
                    PipelineProgress(
                        stage = ConnectionStage.STAGE_TCP,
                        current = 0,
                        total = cachedItems.size,
                        message = if (corePlan.shouldStartFromCore) {
                            "Core Loop: checking ${cachedItems.size} proven proxies..."
                        } else {
                            "Fast-checking ${cachedItems.size} cached proxies..."
                        },
                        stageStats = stats
                    )
                )
                val cacheWinners = probeSampleQuickly(
                    candidates = cachedItems,
                    settings = settings,
                    caps = caps,
                    probeDesync = probeDesync,
                    tcpTimeoutMs = 1000,
                    maxTcpAlive = 6,
                    targetVerified = 2
                )
                if (cancelled) throw CancellationException("Stopped by user")
                if (cacheWinners.isNotEmpty()) {
                    stats = stats.copy(
                        harvested = cachedItems.size,
                        tcpPassed = cacheWinners.size,
                        httpPassed = cacheWinners.size
                    )
                    onProgress(
                        PipelineProgress(
                            stage = ConnectionStage.STAGE_SERVICES,
                            current = 0,
                            total = cacheWinners.size.coerceAtMost(2),
                            message = "Core Loop hit • checking services...",
                            stageStats = stats
                        )
                    )
                    val finalized = finalizeFastWinners(
                        winners = cacheWinners.take(2),
                        settings = settings,
                        now = now
                    )
                    FuzzyCircleEngine.recordRecursiveLoopResult(context, succeeded = true)
                    finalized.forEach { node ->
                        SourceRankStore.recordOutcomeByLabel(
                            context = context,
                            label = node.sourceLabel,
                            verifiedCount = 1,
                            avgLatencyMs = node.pingMs,
                            sanctionedPassed = node.unlockedServices().size
                        )
                        val pTransport = UnifiedConfigParser.parse(node.rawUri)?.transport.orEmpty()
                        FuzzyCircleEngine.recordSourceSignal(
                            context = context,
                            urlOrLabel = node.sourceLabel,
                            verifiedCount = 1,
                            avgLatencyMs = node.pingMs,
                            sanctionedPassed = node.unlockedServices().size,
                            protocol = node.protocol,
                            transport = pTransport,
                            fingerprint = node.fingerprint,
                            remark = node.remark
                        )
                    }
                    upsertChunked(finalized)
                    CrashAndLogStore.recordEvent("FAST_CONNECT", "Recursive Core hit: ${finalized.first().remark} (${finalized.first().pingMs}ms)")
                    return@withContext finalized
                } else if (corePlan.shouldStartFromCore) {
                    FuzzyCircleEngine.recordRecursiveLoopResult(context, succeeded = false)
                    cachedEntities.take(4).forEach { dead ->
                        FuzzyCircleEngine.recordSourceSignal(
                            context = context,
                            urlOrLabel = dead.sourceLabel,
                            verifiedCount = 0,
                            protocol = dead.protocol,
                            fingerprint = dead.fingerprint,
                            remark = dead.remark
                        )
                    }
                }
            }
        }

        if (cancelled) throw CancellationException("Stopped by user")

        // --- TIER 2: Ranked Sources + Verified GitHub Raw Bootstrap (Fast First-Tap Connect) ---
        val enabledSources = db.sourceDao().getEnabled()
        val seenKeys = enabledSources.map { it.url.trim().lowercase() }.toSet()
        val bootstrapFallback = MultiSourceHarvester.DEFAULT_CURATED_SOURCES
            .filterNot { it.url.trim().lowercase() in seenKeys }
        val tier2Pool = if (enabledSources.isNotEmpty()) {
            SourceRankStore.buildSmartProbeOrder(context, enabledSources, maxSources = 5) +
                bootstrapFallback.take(6)
        } else {
            // Fresh install: start directly with compact, pre-filtered GitHub raw feeds
            // instead of skipping straight to slow web search!
            MultiSourceHarvester.FAST_BOOTSTRAP_SOURCES.take(6) +
                MultiSourceHarvester.DEFAULT_CURATED_SOURCES.drop(MultiSourceHarvester.FAST_BOOTSTRAP_SOURCES.size).take(3)
        }

        if (tier2Pool.isNotEmpty()) {
            val probePlan = tier2Pool.take(9)
            val waves = probePlan.chunked(3)
            for ((waveIdx, wave) in waves.withIndex()) {
                if (cancelled) throw CancellationException("Stopped by user")
                onProgress(
                    PipelineProgress(
                        stage = ConnectionStage.HARVESTING,
                        current = waveIdx + 1,
                        total = waves.size,
                        message = if (enabledSources.isEmpty()) {
                            "Loading GitHub raw feeds (${wave.joinToString(" • ") { it.title.take(16) }})..."
                        } else {
                            "Probing top feeds (${wave.joinToString(" • ") { it.title.take(16) }})..."
                        },
                        stageStats = stats
                    )
                )
                val fetchedWave = coroutineScope {
                    wave.map { src ->
                        async(Dispatchers.IO) {
                            val list = MultiSourceHarvester.fetchSingleSourceConfigs(
                                url = src.url,
                                title = src.title,
                                sourceType = src.sourceType,
                                context = context,
                                utlsFingerprint = settings.utlsFingerprint,
                                timeoutMs = 8_000L
                            )
                            src to list
                        }
                    }.awaitAll()
                }
                if (cancelled) throw CancellationException("Stopped by user")

                val promising = fetchedWave.filter { it.second.isNotEmpty() }
                if (promising.isEmpty()) {
                    fetchedWave.forEach { (src, _) ->
                        SourceRankStore.recordOutcome(context, src.url, src.title, verifiedCount = 0)
                    }
                    continue
                }

                // Prioritize candidates matching Ring 2 name keywords + fuzzy priors (with anti-herd jitter)
                for ((src, allConfigs) in promising) {
                    if (cancelled) throw CancellationException("Stopped by user")
                    val eligible = allConfigs.filterNot { FuzzyCircleEngine.isRemarkExcluded(context, it.parsed.remark) }
                        .ifEmpty { allConfigs }
                    val sample = eligible
                        .sortedByDescending { item ->
                            FuzzyCircleEngine.priorScoreForProxy(
                                context = context,
                                protocol = item.parsed.protocol.label,
                                transport = item.parsed.transport,
                                sourceLabel = item.sourceLabel,
                                fingerprint = item.parsed.fingerprint,
                                remark = item.parsed.remark
                            )
                        }
                        .take(18)
                    onProgress(
                        PipelineProgress(
                            stage = ConnectionStage.STAGE_HTTP,
                            current = 0,
                            total = sample.size,
                            message = "Testing ${sample.size} from ${src.title.take(24)} (${allConfigs.size} nodes)...",
                            stageStats = stats.copy(harvested = stats.harvested + allConfigs.size)
                        )
                    )
                    val firstWinners = probeSampleQuickly(
                        candidates = sample,
                        settings = settings,
                        caps = caps,
                        probeDesync = probeDesync,
                        tcpTimeoutMs = 1300,
                        maxTcpAlive = 9,
                        targetVerified = 2
                    )
                    if (firstWinners.isNotEmpty()) {
                        // Feed is alive! Do one tiny extra focus sample from the SAME feed if we only got 1 winner
                        val extraWinners = if (firstWinners.size < 2 && allConfigs.size > sample.size) {
                            val usedFps = sample.map { it.parsed.fingerprint }.toSet()
                            val extraSample = allConfigs.filterNot { it.parsed.fingerprint in usedFps }.shuffled().take(10)
                            if (extraSample.isNotEmpty()) {
                                probeSampleQuickly(
                                    candidates = extraSample,
                                    settings = settings,
                                    caps = caps,
                                    probeDesync = probeDesync,
                                    tcpTimeoutMs = 1200,
                                    maxTcpAlive = 5,
                                    targetVerified = 1
                                )
                            } else emptyList()
                        } else emptyList()

                        val mergedWinners = (firstWinners + extraWinners)
                            .distinctBy { it.first.fingerprint }
                            .sortedBy { it.second.pingMs }
                            .take(3)

                        onProgress(
                            PipelineProgress(
                                stage = ConnectionStage.STAGE_SERVICES,
                                current = 0,
                                total = mergedWinners.size,
                                message = "Focusing on ${src.title.take(24)} • checking services...",
                                stageStats = stats.copy(
                                    harvested = stats.harvested + allConfigs.size,
                                    httpPassed = mergedWinners.size
                                )
                            )
                        )
                        val finalized = finalizeFastWinners(mergedWinners, settings, now)
                        val avgPing = finalized.mapNotNull { it.pingMs.takeIf { p -> p > 0 } }.average().let { if (it.isNaN()) -1 else it.toInt() }
                        val avgSanc = finalized.map { it.unlockedServices().size }.average().let { if (it.isNaN()) -1 else it.toInt() }
                        SourceRankStore.recordOutcome(
                            context = context,
                            url = src.url,
                            label = src.title,
                            verifiedCount = finalized.size,
                            avgLatencyMs = avgPing,
                            sanctionedPassed = avgSanc
                        )
                        // Remember winning bootstrap/curated feed in DB so next connect hits it directly
                        runCatching {
                            db.sourceDao().upsertAll(
                                listOf(
                                    src.copy(
                                        enabled = true,
                                        lastCount = allConfigs.size,
                                        lastUpdatedAt = now
                                    )
                                )
                            )
                        }
                        val leadNode = finalized.firstOrNull()
                        val leadTransport = leadNode?.let { UnifiedConfigParser.parse(it.rawUri)?.transport }.orEmpty()
                        finalized.forEach { node ->
                            val tr = UnifiedConfigParser.parse(node.rawUri)?.transport.orEmpty()
                            FuzzyCircleEngine.recordSourceSignal(
                                context = context,
                                urlOrLabel = src.url,
                                verifiedCount = 1,
                                avgLatencyMs = node.pingMs,
                                sanctionedPassed = node.unlockedServices().size,
                                protocol = node.protocol,
                                transport = tr,
                                fingerprint = node.fingerprint,
                                remark = node.remark
                            )
                        }
                        if (leadNode == null) {
                            FuzzyCircleEngine.recordSourceSignal(context, src.url, verifiedCount = finalized.size, avgLatencyMs = avgPing, sanctionedPassed = avgSanc, transport = leadTransport)
                        }
                        upsertChunked(finalized)
                        CrashAndLogStore.recordEvent("FAST_CONNECT", "Tier 2 feed hit (${src.title}): ${finalized.size} verified")
                        return@withContext finalized
                    } else {
                        SourceRankStore.recordOutcome(context, src.url, src.title, verifiedCount = 0)
                        FuzzyCircleEngine.recordSourceSignal(context, src.url, verifiedCount = 0)
                    }
                }
            }
        }

        if (cancelled) throw CancellationException("Stopped by user")

        // --- TIER 3: Multi-Wave Fuzzy Circle Parallel Discovery ---
        // Starts near hottest fuzzy angles, samples randomly across parallel search methods,
        // invests extra probes into winning feeds, and quickly pivots outward if yields miss.
        val triedQueryIds = mutableSetOf<String>()
        for (waveIdx in 0 until 3) {
            if (cancelled) throw CancellationException("Stopped by user")
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.HARVESTING,
                    current = waveIdx + 1,
                    total = 3,
                    message = "Fuzzy Circle Wave ${waveIdx + 1}/3: sampling diverse parallel queries...",
                    stageStats = stats
                )
            )
            val liveFeeds = MultiSourceHarvester.discoverLiveCandidates(
                context = context,
                targetCount = 12,
                waveIndex = waveIdx,
                excludeQueryIds = triedQueryIds,
                githubToken = settings.githubToken,
                onTriedQueries = { triedQueryIds.addAll(it) },
                onStep = { stepMsg ->
                    onProgress(
                        PipelineProgress(
                            stage = ConnectionStage.HARVESTING,
                            current = waveIdx + 1,
                            total = 3,
                            message = stepMsg,
                            stageStats = stats
                        )
                    )
                }
            )
            if (liveFeeds.isEmpty()) continue

            // Fast inward parallel aggregation across Query + Source + Algorithm rings
            val rankedLive = liveFeeds
                .sortedByDescending { res ->
                    val inward = FuzzyCircleEngine.computeInwardScore(
                        context = context,
                        url = res.url,
                        queryId = res.queryId,
                        withJitter = true
                    )
                    inward + SourceRankStore.scoreForUrl(res.url, withExplorationJitter = true) * 0.01
                }
                .take(9)

            for (feedBatch in rankedLive.chunked(3)) {
                if (cancelled) throw CancellationException("Stopped by user")
                val fetchedBatch = coroutineScope {
                    feedBatch.map { res ->
                        async(Dispatchers.IO) {
                            val list = MultiSourceHarvester.fetchSingleSourceConfigs(
                                url = res.url,
                                title = "Live:${res.source} ${res.title.take(22)}",
                                sourceType = "WEB",
                                context = context,
                                utlsFingerprint = settings.utlsFingerprint,
                                timeoutMs = 7_000L
                            )
                            res to list
                        }
                    }.awaitAll()
                }
                for ((res, configs) in fetchedBatch.shuffled()) {
                    if (cancelled) throw CancellationException("Stopped by user")
                    if (configs.isEmpty()) {
                        SourceRankStore.recordOutcome(context, res.url, res.title, verifiedCount = 0)
                        FuzzyCircleEngine.recordSourceSignal(context, res.url, verifiedCount = 0, queryId = res.queryId)
                        continue
                    }
                    // Prioritize sample biased by Name Keywords + Algorithm + Source rings (skipping blacklisted names)
                    val eligible = configs.filterNot { FuzzyCircleEngine.isRemarkExcluded(context, it.parsed.remark) }
                        .ifEmpty { configs }
                    val sample = eligible
                        .sortedByDescending { item ->
                            FuzzyCircleEngine.priorScoreForProxy(
                                context = context,
                                protocol = item.parsed.protocol.label,
                                transport = item.parsed.transport,
                                sourceLabel = item.sourceLabel,
                                fingerprint = item.parsed.fingerprint,
                                remark = item.parsed.remark
                            )
                        }
                        .take(10)
                    onProgress(
                        PipelineProgress(
                            stage = ConnectionStage.STAGE_HTTP,
                            current = 0,
                            total = sample.size,
                            message = "Wave ${waveIdx + 1}: 5-ring sample (${sample.size}) from ${res.source}...",
                            stageStats = stats.copy(harvested = stats.harvested + configs.size)
                        )
                    )
                    val firstWinners = probeSampleQuickly(
                        candidates = sample,
                        settings = settings,
                        caps = caps,
                        probeDesync = probeDesync,
                        tcpTimeoutMs = 1150,
                        maxTcpAlive = 6,
                        targetVerified = 2
                    )
                    if (firstWinners.isNotEmpty()) {
                        // Winner detected! Invest one quick bonus sample from the SAME feed
                        val extraWinners = if (firstWinners.size < 2 && configs.size > sample.size) {
                            val usedFps = sample.map { it.parsed.fingerprint }.toSet()
                            val bonus = configs.filterNot { it.parsed.fingerprint in usedFps }.shuffled().take(8)
                            if (bonus.isNotEmpty()) {
                                probeSampleQuickly(
                                    candidates = bonus,
                                    settings = settings,
                                    caps = caps,
                                    probeDesync = probeDesync,
                                    tcpTimeoutMs = 1100,
                                    maxTcpAlive = 4,
                                    targetVerified = 1
                                )
                            } else emptyList()
                        } else emptyList()

                        val mergedWinners = (firstWinners + extraWinners)
                            .distinctBy { it.first.fingerprint }
                            .sortedBy { it.second.pingMs }
                            .take(3)

                        onProgress(
                            PipelineProgress(
                                stage = ConnectionStage.STAGE_SERVICES,
                                current = 0,
                                total = mergedWinners.size,
                                message = "Aggregating into Core • checking services...",
                                stageStats = stats.copy(
                                    harvested = stats.harvested + configs.size,
                                    httpPassed = mergedWinners.size
                                )
                            )
                        )
                        val finalized = finalizeFastWinners(mergedWinners, settings, now)
                        val avgPing = finalized.mapNotNull { it.pingMs.takeIf { p -> p > 0 } }.average().let { if (it.isNaN()) -1 else it.toInt() }
                        val avgSanc = finalized.map { it.unlockedServices().size }.average().let { if (it.isNaN()) -1 else it.toInt() }
                        SourceRankStore.recordOutcome(
                            context = context,
                            url = res.url,
                            label = "Live:${res.source}",
                            verifiedCount = finalized.size,
                            avgLatencyMs = avgPing,
                            sanctionedPassed = avgSanc
                        )
                        // Recursively reinforce all 5 rings (Core -> Algorithm -> Keywords -> Source -> Query)!
                        finalized.forEach { node ->
                            val tr = UnifiedConfigParser.parse(node.rawUri)?.transport.orEmpty()
                            FuzzyCircleEngine.recordSourceSignal(
                                context = context,
                                urlOrLabel = res.url,
                                verifiedCount = 1,
                                avgLatencyMs = node.pingMs,
                                sanctionedPassed = node.unlockedServices().size,
                                protocol = node.protocol,
                                transport = tr,
                                fingerprint = node.fingerprint,
                                remark = node.remark,
                                queryId = res.queryId
                            )
                        }
                        if (res.queryId.isNotBlank()) {
                            FuzzyCircleEngine.findQueryById(res.queryId)?.let { dq ->
                                FuzzyCircleEngine.recordQueryOutcome(
                                    context = context,
                                    query = dq,
                                    candidateHits = configs.size,
                                    verifiedFeeds = finalized.size,
                                    latencyMs = avgPing.toLong().coerceAtLeast(0L)
                                )
                            }
                        }
                        upsertChunked(finalized)
                        CrashAndLogStore.recordEvent("FAST_CONNECT", "Tier 3 Fuzzy Wave ${waveIdx + 1} hit (${res.url}): ${finalized.size} verified -> Core")
                        return@withContext finalized
                    } else {
                        SourceRankStore.recordOutcome(context, res.url, res.title, verifiedCount = 0)
                        FuzzyCircleEngine.recordSourceSignal(context, res.url, verifiedCount = 0, queryId = res.queryId)
                    }
                }
            }
        }

        // Last resort: return empty cleanly so UI/tile notifies user
        onProgress(
            PipelineProgress(
                stage = ConnectionStage.ERROR,
                message = "No reachable proxy passed quick verification.",
                stageStats = stats
            )
        )
        emptyList()
    }

    private suspend fun probeSampleQuickly(
        candidates: List<HarvestedProxy>,
        settings: UserSettings,
        caps: CoreCapabilities,
        probeDesync: com.mariaray.app.data.model.DesyncMode,
        tcpTimeoutMs: Int,
        maxTcpAlive: Int,
        targetVerified: Int
    ): List<Triple<ParsedProxy, ProbeOutcome, String>> = coroutineScope {
        val tcpAlive = ConcurrentLinkedQueue<Pair<ParsedProxy, Pair<Int, String>>>()
        val tcpSem = Semaphore(settings.tcpConcurrency.coerceAtLeast(8))
        candidates.map { item ->
            async(Dispatchers.IO) {
                tcpSem.withPermit {
                    if (cancelled) return@withPermit
                    val ping = runner.tcpAndTlsPreFlight(item.parsed, timeoutMs = tcpTimeoutMs)
                    if (ping > 0) tcpAlive.add(item.parsed to (ping to item.sourceLabel))
                }
            }
        }.awaitAll()

        if (cancelled || tcpAlive.isEmpty()) return@coroutineScope emptyList()

        val sortedTcp = tcpAlive.toList()
            .sortedBy { it.second.first }
            .let { list ->
                if (caps.hasAnyCore) list else list.filter { runner.canProbeWithoutNativeCore(it.first) }
            }
            .take(maxTcpAlive)

        if (sortedTcp.isEmpty()) return@coroutineScope emptyList()

        val verified = ConcurrentLinkedQueue<Triple<ParsedProxy, ProbeOutcome, String>>()
        val httpSem = Semaphore(settings.probeConcurrency.coerceAtLeast(4))
        sortedTcp.map { (parsed, meta) ->
            async(Dispatchers.IO) {
                httpSem.withPermit {
                    if (cancelled || verified.size >= targetVerified) return@withPermit
                    val outcome = runCatching {
                        runner.verifyHttpAndSpeed(
                            proxy = parsed,
                            utlsFingerprint = settings.utlsFingerprint,
                            measureSpeed = false,
                            desyncMode = probeDesync
                        )
                    }.getOrNull()
                    if (outcome != null && outcome.passed) {
                        verified.add(Triple(parsed, outcome, meta.second))
                    }
                }
            }
        }.awaitAll()

        verified.toList().sortedBy { it.second.pingMs }
    }

    private suspend fun finalizeFastWinners(
        winners: List<Triple<ParsedProxy, ProbeOutcome, String>>,
        settings: UserSettings,
        now: Long
    ): List<ProxyNodeEntity> = coroutineScope {
        val entities = winners.map { (parsed, outcome, srcLabel) ->
            async(Dispatchers.IO) {
                val svcMap = runCatching {
                    runner.probeSanctionedServices(
                        proxy = parsed,
                        utlsFingerprint = settings.utlsFingerprint,
                        knownExitCountry = outcome.exitCountry
                    )
                }.getOrDefault(emptyMap())
                ProxyNodeEntity(
                    fingerprint = parsed.fingerprint,
                    rawUri = parsed.rawUri,
                    remark = parsed.remark,
                    protocol = parsed.protocol.name,
                    host = parsed.host,
                    port = parsed.port,
                    transport = parsed.transport,
                    security = parsed.security,
                    preferredCore = outcome.coreUsed.name,
                    sourceLabel = srcLabel,
                    pingMs = outcome.pingMs,
                    speedKbps = outcome.speedKbps,
                    isVerified = true,
                    servicesJson = ProxyNodeEntity.encodeServices(svcMap),
                    lastTestedAt = now
                )
            }
        }.awaitAll()

        entities.sortedWith(
            compareByDescending<ProxyNodeEntity> { node ->
                if (settings.requiredServices.isEmpty()) 0
                else {
                    val unlocked = node.unlockedServices().map { it.id }.toSet()
                    settings.requiredServices.count { it in unlocked }
                }
            }.thenByDescending { it.unlockedServices().size }
                .thenBy { if (it.pingMs > 0) it.pingMs else Int.MAX_VALUE }
        )
    }

    suspend fun runFullPipeline(
        settings: UserSettings,
        onProgress: suspend (PipelineProgress) -> Unit
    ): List<ProxyNodeEntity> = withContext(Dispatchers.IO) {
        cancelled = false
        val caps = runner.capabilities()
        var stats = StageStats()

        // Stage 0: Autonomous Multi-Source Harvest (with tunneled Telegram + search-first discovery)
        onProgress(
            PipelineProgress(
                stage = ConnectionStage.HARVESTING,
                message = "Discovering fresh proxies from multiple sources...",
                stageStats = stats
            )
        )
        val enabledSources = db.sourceDao().getEnabled()
        var harvested = MultiSourceHarvester.autoHarvest(
            customInput = settings.customInput,
            enabledSources = enabledSources,
            context = context,
            utlsFingerprint = settings.utlsFingerprint
        ) { msg ->
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.HARVESTING,
                    message = msg,
                    stageStats = stats
                )
            )
        }

        if (cancelled) throw CancellationException("Stopped by user")

        if (harvested.isEmpty()) {
            val cachedFallback = db.proxyDao().getCachedNodesForRerank(limit = 80)
                .ifEmpty { db.proxyDao().observeAll().first().take(80) }
                .mapNotNull { entity ->
                    UnifiedConfigParser.parse(entity.rawUri)?.let { parsed ->
                        HarvestedProxy(parsed, entity.sourceLabel.ifBlank { "Cached" })
                    }
                }
            if (cachedFallback.isNotEmpty()) {
                CrashAndLogStore.recordEvent("HARVEST_FALLBACK", "Live harvest empty; probing ${cachedFallback.size} cached nodes")
                harvested = cachedFallback
            }
        }

        stats = stats.copy(harvested = harvested.size, uniqueValid = harvested.size)
        if (harvested.isEmpty()) {
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.ERROR,
                    message = "No proxies discovered. Check network or add a custom source.",
                    stageStats = stats
                )
            )
            return@withContext emptyList()
        }

        // Stage 1: High-Concurrency TCP Pre-Flight (1400ms fast timeout) guided by 5-Ring Fuzzy Brain
        val tcpPassed = ConcurrentLinkedQueue<Pair<ParsedProxy, Pair<Int, String>>>()
        val tcpDone = AtomicInteger(0)
        val nonExcludedHarvest = harvested.filterNot { FuzzyCircleEngine.isRemarkExcluded(context, it.parsed.remark) }
            .ifEmpty { harvested }
        val fuzzyRankedHarvest = nonExcludedHarvest.sortedByDescending { item ->
            FuzzyCircleEngine.priorScoreForProxy(
                context = context,
                protocol = item.parsed.protocol.label,
                transport = item.parsed.transport,
                sourceLabel = item.sourceLabel,
                fingerprint = item.parsed.fingerprint,
                remark = item.parsed.remark
            )
        }
        val cappedHarvest = if (fuzzyRankedHarvest.size > 900) fuzzyRankedHarvest.take(900) else fuzzyRankedHarvest
        val total = cappedHarvest.size

        onProgress(
            PipelineProgress(
                stage = ConnectionStage.STAGE_TCP,
                current = 0,
                total = total,
                message = "Testing TCP handshakes ($total nodes)...",
                stageStats = stats
            )
        )

        coroutineScope {
            val sem = Semaphore(settings.tcpConcurrency)
            cappedHarvest.forEach { item ->
                launch {
                    sem.withPermit {
                        if (cancelled) return@withPermit
                        val ping = runner.tcpAndTlsPreFlight(item.parsed, timeoutMs = 1400)
                        if (ping > 0) {
                            tcpPassed.add(item.parsed to (ping to item.sourceLabel))
                        }
                        val n = tcpDone.incrementAndGet()
                        if (n % 20 == 0 || n == total) {
                            onProgress(
                                PipelineProgress(
                                    stage = ConnectionStage.STAGE_TCP,
                                    current = n,
                                    total = total,
                                    message = "TCP alive: ${tcpPassed.size} / $n",
                                    stageStats = stats.copy(tcpPassed = tcpPassed.size)
                                )
                            )
                        }
                    }
                }
            }
        }

        if (cancelled) throw CancellationException("Stopped by user")

        val sortedTcp = selectBalancedByProtocol(
            items = tcpPassed.toList(),
            limit = 150,
            protocolOf = { it.first.protocol },
            pingOf = { it.second.first }
        )
        stats = stats.copy(tcpPassed = sortedTcp.size)

        val now = System.currentTimeMillis()

        val httpCandidates = if (caps.hasAnyCore) {
            sortedTcp
        } else {
            sortedTcp.filter { runner.canProbeWithoutNativeCore(it.first) }
        }

        // Stage 2: Strict Anti-DPI HTTP Verification via Dual-Core (or pure-JVM SOCKS/HTTP)
        val probeDesync = if (settings.antiDpiDesyncEnabled) {
            settings.pinnedDesyncMode ?: com.mariaray.app.data.model.DesyncMode.TLS_SNI_SPLIT
        } else {
            com.mariaray.app.data.model.DesyncMode.OFF
        }
        val httpPassed = ConcurrentLinkedQueue<Triple<ParsedProxy, ProbeOutcome, String>>()
        val httpDone = AtomicInteger(0)
        val t2 = httpCandidates.size

        if (t2 > 0) {
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.STAGE_HTTP,
                    current = 0,
                    total = t2,
                    message = if (caps.hasAnyCore) "Running anti-DPI HTTP verification (${probeDesync.shortCode})..." else "Testing SOCKS/HTTP tunnels directly...",
                    stageStats = stats
                )
            )

            coroutineScope {
                val sem = Semaphore(settings.probeConcurrency)
                httpCandidates.forEach { (parsed, meta) ->
                    launch {
                        sem.withPermit {
                            if (cancelled) return@withPermit
                            try {
                                val outcome = runner.verifyHttpAndSpeed(
                                    proxy = parsed,
                                    utlsFingerprint = settings.utlsFingerprint,
                                    measureSpeed = false,
                                    desyncMode = probeDesync
                                )
                                if (outcome.passed) {
                                    httpPassed.add(Triple(parsed, outcome, meta.second))
                                }
                            } catch (e: Exception) {
                                CrashAndLogStore.recordEvent("FILTER_HTTP", "Probe error for ${parsed.host}:${parsed.port}", e)
                            }
                            val n = httpDone.incrementAndGet()
                            if (n % 5 == 0 || n == t2) {
                                onProgress(
                                    PipelineProgress(
                                        stage = ConnectionStage.STAGE_HTTP,
                                        current = n,
                                        total = t2,
                                        message = "Verified tunnels: ${httpPassed.size} / $n",
                                        stageStats = stats.copy(httpPassed = httpPassed.size)
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        if (cancelled) throw CancellationException("Stopped by user")

        val sortedHttp = selectBalancedByProtocol(
            items = httpPassed.toList(),
            limit = 16,
            protocolOf = { it.first.protocol },
            pingOf = { it.second.pingMs }
        )
        stats = stats.copy(httpPassed = httpPassed.size)

        if (sortedHttp.isEmpty() && !caps.hasAnyCore) {
            val tcpOnlyEntities = sortedTcp.map { (parsed, meta) ->
                ProxyNodeEntity(
                    fingerprint = parsed.fingerprint,
                    rawUri = parsed.rawUri,
                    remark = parsed.remark,
                    protocol = parsed.protocol.name,
                    host = parsed.host,
                    port = parsed.port,
                    transport = parsed.transport,
                    security = parsed.security,
                    preferredCore = parsed.preferredCore.name,
                    sourceLabel = meta.second,
                    pingMs = meta.first,
                    speedKbps = 0.0,
                    isVerified = false,
                    servicesJson = ProxyNodeEntity.encodeServices(emptyMap()),
                    lastTestedAt = now
                )
            }
            upsertChunked(tcpOnlyEntities)
            return@withContext tcpOnlyEntities
        }

        // Stage 3: Throughput Speed Benchmarking on balanced top 16
        val speedPassed = ConcurrentLinkedQueue<Triple<ParsedProxy, ProbeOutcome, String>>()
        val speedDone = AtomicInteger(0)
        val t3 = sortedHttp.size

        if (t3 > 0) {
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.STAGE_SPEED,
                    current = 0,
                    total = t3,
                    message = "Benchmarking download speed on top $t3 nodes...",
                    stageStats = stats
                )
            )
            coroutineScope {
                val sem = Semaphore(6)
                sortedHttp.forEach { (parsed, prevOutcome, srcLabel) ->
                    launch {
                        sem.withPermit {
                            if (cancelled) return@withPermit
                            val res = runner.verifyHttpAndSpeed(
                                proxy = parsed,
                                utlsFingerprint = settings.utlsFingerprint,
                                measureSpeed = true,
                                desyncMode = probeDesync
                            )
                            if (res.passed) {
                                val mergedOutcome = if (res.exitCountry.isBlank() && prevOutcome.exitCountry.isNotBlank()) {
                                    res.copy(exitCountry = prevOutcome.exitCountry, exitIp = prevOutcome.exitIp)
                                } else res
                                speedPassed.add(Triple(parsed, mergedOutcome, srcLabel))
                            } else {
                                // Keep Stage 2-verified node even if the extra download-speed probe timed out
                                speedPassed.add(Triple(parsed, prevOutcome, srcLabel))
                            }
                            val n = speedDone.incrementAndGet()
                            onProgress(
                                PipelineProgress(
                                    stage = ConnectionStage.STAGE_SPEED,
                                    current = n,
                                    total = t3,
                                    message = "Benchmarked $n / $t3 nodes",
                                    stageStats = stats.copy(speedPassed = speedPassed.size)
                                )
                            )
                        }
                    }
                }
            }
        }

        if (cancelled) throw CancellationException("Stopped by user")

        val rankedSource = if (speedPassed.isNotEmpty()) speedPassed.toList() else sortedHttp
        val ranked = rankedSource.sortedWith(
            compareByDescending<Triple<ParsedProxy, ProbeOutcome, String>> { it.second.speedKbps }
                .thenBy { it.second.pingMs }
        )
        stats = stats.copy(speedPassed = ranked.size)

        // Stage 4: Parallel Stealth Sanctioned Service Matrix (Gemini, AI Studio, Colab, Kaggle, etc.)
        val finalists = ranked.take(settings.maxServiceCheckCount)
        val finalEntities = mutableListOf<ProxyNodeEntity>()

        if (finalists.isNotEmpty()) {
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.STAGE_SERVICES,
                    current = 0,
                    total = finalists.size,
                    message = "Checking AI Studio, Gemini, Colab & stealth geo-locks...",
                    stageStats = stats
                )
            )
            val svcDone = AtomicInteger(0)
            val svcSem = Semaphore(3)
            val checkedFinalists = coroutineScope {
                finalists.map { (parsed, outcome, srcLabel) ->
                    async(Dispatchers.IO) {
                        svcSem.withPermit {
                            if (cancelled) return@withPermit null
                            val svcMap = runCatching {
                                runner.probeSanctionedServices(
                                    proxy = parsed,
                                    utlsFingerprint = settings.utlsFingerprint,
                                    knownExitCountry = outcome.exitCountry
                                )
                            }.getOrDefault(emptyMap())
                            val doneCount = svcDone.incrementAndGet()
                            onProgress(
                                PipelineProgress(
                                    stage = ConnectionStage.STAGE_SERVICES,
                                    current = doneCount,
                                    total = finalists.size,
                                    message = "Stealth-checked $doneCount / ${finalists.size}",
                                    stageStats = stats.copy(serviceChecked = doneCount)
                                )
                            )
                            ProxyNodeEntity(
                                fingerprint = parsed.fingerprint,
                                rawUri = parsed.rawUri,
                                remark = parsed.remark,
                                protocol = parsed.protocol.name,
                                host = parsed.host,
                                port = parsed.port,
                                transport = parsed.transport,
                                security = parsed.security,
                                preferredCore = outcome.coreUsed.name,
                                sourceLabel = srcLabel,
                                pingMs = outcome.pingMs,
                                speedKbps = outcome.speedKbps,
                                isVerified = true,
                                servicesJson = ProxyNodeEntity.encodeServices(svcMap),
                                lastTestedAt = now
                            )
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            if (cancelled) throw CancellationException("Stopped by user")
            finalEntities.addAll(checkedFinalists)
        }

        // Also store remaining speed-tested nodes without full service matrix
        ranked.drop(finalists.size).forEach { (parsed, outcome, srcLabel) ->
            finalEntities.add(
                ProxyNodeEntity(
                    fingerprint = parsed.fingerprint,
                    rawUri = parsed.rawUri,
                    remark = parsed.remark,
                    protocol = parsed.protocol.name,
                    host = parsed.host,
                    port = parsed.port,
                    transport = parsed.transport,
                    security = parsed.security,
                    preferredCore = outcome.coreUsed.name,
                    sourceLabel = srcLabel,
                    pingMs = outcome.pingMs,
                    speedKbps = outcome.speedKbps,
                    isVerified = true,
                    servicesJson = "{}",
                    lastTestedAt = now
                )
            )
        }

        // Prioritize nodes matching user's required sanctioned services and Ring-K target keywords
        val sortedFinal = finalEntities.sortedWith(
            compareByDescending<ProxyNodeEntity> { node ->
                if (settings.requiredServices.isEmpty()) 0
                else {
                    val unlocked = node.unlockedServices().map { it.id }.toSet()
                    settings.requiredServices.count { it in unlocked }
                }
            }.thenByDescending { FuzzyCircleEngine.userKeywordPriorityScore(context, it.remark) }
                .thenByDescending { it.unlockedServices().size }
                .thenByDescending { it.speedKbps }
                .thenBy { it.pingMs }
        )

        // Feed verified results & sanctioned pass counts back to SourceRankStore and all 5 fuzzy rings
        sortedFinal.groupBy { it.sourceLabel }.forEach { (label, nodes) ->
            val avgPing = nodes.mapNotNull { it.pingMs.takeIf { p -> p > 0 } }.average().let { if (it.isNaN()) -1 else it.toInt() }
            val avgSanc = nodes.map { it.unlockedServices().size }.average().let { if (it.isNaN()) -1 else it.toInt() }
            SourceRankStore.recordOutcomeByLabel(
                context = context,
                label = label,
                verifiedCount = nodes.size,
                avgLatencyMs = avgPing,
                sanctionedPassed = avgSanc
            )
        }
        sortedFinal.take(24).forEach { node ->
            val tr = UnifiedConfigParser.parse(node.rawUri)?.transport.orEmpty()
            FuzzyCircleEngine.recordSourceSignal(
                context = context,
                urlOrLabel = node.sourceLabel,
                verifiedCount = 1,
                avgLatencyMs = node.pingMs,
                sanctionedPassed = node.unlockedServices().size,
                protocol = node.protocol,
                transport = tr,
                fingerprint = node.fingerprint,
                remark = node.remark
            )
        }

        upsertChunked(sortedFinal)
        sortedFinal
    }

    private suspend fun upsertChunked(entities: List<ProxyNodeEntity>) {
        if (entities.isEmpty()) return
        entities.take(600).chunked(150).forEach { batch ->
            db.proxyDao().upsertAll(batch)
        }
    }

    suspend fun recheckServicesForNode(node: ProxyNodeEntity, utlsFingerprint: String): ProxyNodeEntity =
        withContext(Dispatchers.IO) {
            val parsed = com.mariaray.app.core.parser.UnifiedConfigParser.parse(node.rawUri)
                ?: return@withContext node
            val svcMap: Map<SanctionedService, ServiceStatus> =
                if (runner.capabilities().hasAnyCore || runner.canProbeWithoutNativeCore(parsed)) {
                    runner.probeSanctionedServices(parsed, utlsFingerprint)
                } else {
                    emptyMap()
                }
            val updated = node.copy(
                servicesJson = ProxyNodeEntity.encodeServices(svcMap),
                lastTestedAt = System.currentTimeMillis()
            )
            db.proxyDao().upsert(updated)
            updated
        }

    suspend fun scanUnprobedServicesInBackground(
        utlsFingerprint: String,
        maxNodes: Int = 60,
        onProgress: (scanned: Int, total: Int, lastRemark: String) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val caps = runner.capabilities()
        val unprobed = db.proxyDao().getUnprobedNodes(limit = maxNodes)
        val candidates = unprobed.mapNotNull { entity ->
            val parsed = com.mariaray.app.core.parser.UnifiedConfigParser.parse(entity.rawUri) ?: return@mapNotNull null
            if (caps.hasAnyCore || runner.canProbeWithoutNativeCore(parsed)) entity to parsed else null
        }
        val total = candidates.size
        if (total == 0) return@withContext 0

        val done = AtomicInteger(0)
        val sem = Semaphore(2)
        coroutineScope {
            candidates.forEach { (entity, parsed) ->
                launch {
                    sem.withPermit {
                        val svcMap = runCatching {
                            runner.probeSanctionedServices(parsed, utlsFingerprint)
                        }.getOrDefault(emptyMap())
                        val anyAccessible = svcMap.values.any { it == ServiceStatus.ACCESSIBLE }
                        val updated = entity.copy(
                            isVerified = entity.isVerified || anyAccessible,
                            servicesJson = ProxyNodeEntity.encodeServices(svcMap),
                            lastTestedAt = System.currentTimeMillis()
                        )
                        db.proxyDao().upsert(updated)
                        val n = done.incrementAndGet()
                        onProgress(n, total, entity.remark)
                    }
                }
            }
        }
        total
    }

    suspend fun refreshCachedVerifiedRanking(maxNodes: Int = 24): Int = withContext(Dispatchers.IO) {
        val cached = db.proxyDao().getCachedNodesForRerank(limit = maxNodes)
        if (cached.isEmpty()) return@withContext 0

        val now = System.currentTimeMillis()
        val updatedQueue = ConcurrentLinkedQueue<ProxyNodeEntity>()
        val sem = Semaphore(4)

        coroutineScope {
            cached.forEach { entity ->
                launch {
                    sem.withPermit {
                        val parsed = com.mariaray.app.core.parser.UnifiedConfigParser.parse(entity.rawUri)
                        val newPing = if (parsed != null) {
                            runner.tcpAndTlsPreFlight(parsed, timeoutMs = 1400)
                        } else {
                            -1
                        }
                        updatedQueue.add(
                            entity.copy(
                                pingMs = if (newPing > 0) newPing else -1,
                                lastTestedAt = now
                            )
                        )
                    }
                }
            }
        }

        val list = updatedQueue.toList()
        if (list.isNotEmpty()) {
            upsertChunked(list)
        }
        list.count { it.pingMs > 0 }
    }

    private fun <T> selectBalancedByProtocol(
        items: List<T>,
        limit: Int,
        protocolOf: (T) -> com.mariaray.app.data.model.ProxyProtocol,
        pingOf: (T) -> Int
    ): List<T> {
        if (items.size <= limit) return items.sortedBy(pingOf)
        val buckets = items
            .groupBy(protocolOf)
            .values
            .map { group -> group.sortedBy(pingOf) }
            .sortedBy { pingOf(it.first()) }
            .map { it.iterator() }
            .toMutableList()
        val result = ArrayList<T>(limit)
        while (result.size < limit && buckets.isNotEmpty()) {
            val iter = buckets.iterator()
            while (iter.hasNext() && result.size < limit) {
                val bucket = iter.next()
                if (bucket.hasNext()) {
                    result.add(bucket.next())
                }
                if (!bucket.hasNext()) {
                    iter.remove()
                }
            }
        }
        return result
    }
}
