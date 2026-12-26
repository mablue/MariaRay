package com.mariaray.app.core.engine

import android.content.Context
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.harvest.HarvestedProxy
import com.mariaray.app.core.harvest.MultiSourceHarvester
import com.mariaray.app.core.harvest.SourceRankStore
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.data.local.MariaDatabase
import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.data.local.UserSettings
import com.mariaray.app.data.model.ConnectionStage
import com.mariaray.app.data.model.DesyncMode
import com.mariaray.app.data.model.ParsedProxy
import com.mariaray.app.data.model.PipelineProgress
import com.mariaray.app.data.model.SanctionedService
import com.mariaray.app.data.model.ServiceStatus
import com.mariaray.app.data.model.StageStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

class FastFilterEngine(private val context: Context) {
    private val db = MariaDatabase.get(context)
    private val runner = DualCoreRunner(context)

    @Volatile private var cancelled = false

    companion object {
        @Volatile private var lastPrewarmAtMs: Long = 0L
        private const val PREWARM_COOLDOWN_MS = 45_000L
        private const val MAX_FULL_SCAN_CANDIDATES = 3_000
        private const val MAX_FULL_SCAN_HTTP_VERIFY = 420
        private const val FAST_CONNECT_WAVE_POOL = 800
    }

    fun stop() {
        cancelled = true
        runner.stopAll()
    }

    fun capabilities(): CoreCapabilities = runner.capabilities()

    /**
     * Ultra-lightweight readiness check (zero subscription downloads, zero HTTP bulk traffic).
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
     * Direct High-Speed Fast-Connect Pipeline (Zero Fuzzy Overhead):
     * 1) Instant Cache Lane: batch-checks top saved servers in ONE single core process.
     * 2) Large GitHub Raw Pool: downloads 10–20 verified raw lists in parallel, deduplicates by
     *    host:port so dead endpoints are skipped once, and streams alive nodes immediately into
     *    single-process batch HTTP verification.
     * 3) Backup Web Search: only if all 20 verified GitHub raw feeds miss.
     */
    suspend fun runSmartFastConnectPipeline(
        settings: UserSettings,
        onProgress: suspend (PipelineProgress) -> Unit
    ): List<ProxyNodeEntity> = withContext(Dispatchers.IO) {
        cancelled = false
        SourceRankStore.ensureLoaded(context)
        val caps = runner.capabilities()
        val probeDesync = if (settings.antiDpiDesyncEnabled) {
            settings.pinnedDesyncMode ?: DesyncMode.TLS_SNI_SPLIT
        } else {
            DesyncMode.OFF
        }
        val now = System.currentTimeMillis()
        var stats = StageStats()

        // --- PHASE 1: Instant Cached Proxy Batch Check ---
        val cachedEntities = db.proxyDao().getCachedNodesForRerank(limit = 40)
            .sortedWith(
                compareByDescending<ProxyNodeEntity> { it.isFavorite }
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
            .take(16)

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
                        message = "Checking ${cachedItems.size} saved servers...",
                        stageStats = stats
                    )
                )
                val cacheWinners = probePipelinedBatch(
                    candidates = cachedItems,
                    settings = settings,
                    caps = caps,
                    probeDesync = probeDesync,
                    tcpTimeoutMs = 950,
                    maxTcpAlive = 12,
                    targetVerified = 4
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
                            total = cacheWinners.size.coerceAtMost(4),
                            message = "Saved server alive • checking services...",
                            stageStats = stats
                        )
                    )
                    val finalized = finalizeFastWinners(cacheWinners.take(4), settings, now)
                    upsertChunked(finalized)
                    CrashAndLogStore.recordEvent("FAST_CONNECT", "Cached hit: ${finalized.first().remark} (${finalized.first().pingMs}ms)")
                    return@withContext finalized
                }
            }
        }

        if (cancelled) throw CancellationException("Stopped by user")

        // --- PHASE 2: Direct Verified GitHub Raw Pools (2 high-volume waves) ---
        val enabledSources = db.sourceDao().getEnabled()
        val seenUrls = enabledSources.map { it.url.trim().lowercase() }.toSet()
        val bootstrapExtras = MultiSourceHarvester.DEFAULT_CURATED_SOURCES
            .filterNot { it.url.trim().lowercase() in seenUrls }

        val wave1 = (enabledSources.take(5) + bootstrapExtras.take(7)).distinctBy { it.url.trim().lowercase() }.take(10)
        val wave2 = bootstrapExtras.drop(7)
        val directWaves = listOf(wave1, wave2).filter { it.isNotEmpty() }

        for ((waveIdx, wave) in directWaves.withIndex()) {
            if (cancelled) throw CancellationException("Stopped by user")
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.HARVESTING,
                    current = waveIdx + 1,
                    total = directWaves.size,
                    message = "Downloading ${wave.size} GitHub raw server lists...",
                    stageStats = stats
                )
            )
            val fetchedWave = coroutineScope {
                val dlSem = Semaphore(8)
                wave.map { src ->
                    async(Dispatchers.IO) {
                        dlSem.withPermit {
                            val list = MultiSourceHarvester.fetchSingleSourceConfigs(
                                url = src.url,
                                title = src.title,
                                sourceType = src.sourceType,
                                context = context,
                                utlsFingerprint = settings.utlsFingerprint,
                                timeoutMs = 8_500L
                            )
                            src to list
                        }
                    }
                }.awaitAll()
            }
            if (cancelled) throw CancellationException("Stopped by user")

            val sourceByLabel = fetchedWave.associate { (src, _) -> src.title to src }
            val pooled = fetchedWave
                .flatMap { it.second }
                .distinctBy { it.parsed.fingerprint }
                .shuffled()
            if (pooled.isEmpty()) continue

            val totalHarvested = stats.harvested + pooled.size
            val candidatePool = pooled.take(FAST_CONNECT_WAVE_POOL)
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.STAGE_HTTP,
                    current = 0,
                    total = candidatePool.size,
                    message = "Turbo-scanning ${candidatePool.size} of ${pooled.size} servers...",
                    stageStats = stats.copy(harvested = totalHarvested)
                )
            )
            val winners = probePipelinedBatch(
                candidates = candidatePool,
                settings = settings,
                caps = caps,
                probeDesync = probeDesync,
                tcpTimeoutMs = 950,
                maxTcpAlive = 120,
                targetVerified = 6,
                onProgress = { tcpAlive, verifiedSoFar, scanned ->
                    onProgress(
                        PipelineProgress(
                            stage = ConnectionStage.STAGE_HTTP,
                            current = scanned,
                            total = candidatePool.size,
                            message = "Scanned $scanned/${candidatePool.size} • TCP $tcpAlive • Live $verifiedSoFar",
                            stageStats = stats.copy(
                                harvested = totalHarvested,
                                tcpPassed = tcpAlive,
                                httpPassed = verifiedSoFar
                            )
                        )
                    )
                }
            )
            if (winners.isNotEmpty()) {
                val topWinners = winners.sortedBy { it.second.pingMs }.take(6)
                onProgress(
                    PipelineProgress(
                        stage = ConnectionStage.STAGE_SERVICES,
                        current = 0,
                        total = topWinners.size,
                        message = "Found ${topWinners.size} live servers • checking services...",
                        stageStats = stats.copy(
                            harvested = totalHarvested,
                            httpPassed = topWinners.size
                        )
                    )
                )
                val finalized = finalizeFastWinners(topWinners, settings, now)
                val winningSources = finalized
                    .mapNotNull { node -> sourceByLabel[node.sourceLabel] }
                    .distinctBy { it.url }
                    .map { src ->
                        src.copy(
                            enabled = true,
                            lastCount = fetchedWave.firstOrNull { it.first.url == src.url }?.second?.size ?: src.lastCount,
                            lastUpdatedAt = now
                        )
                    }
                if (winningSources.isNotEmpty()) {
                    runCatching { db.sourceDao().upsertAll(winningSources) }
                    winningSources.forEach { src ->
                        SourceRankStore.recordOutcome(
                            context = context,
                            url = src.url,
                            label = src.title,
                            verifiedCount = finalized.size
                        )
                    }
                }
                upsertChunked(finalized)
                CrashAndLogStore.recordEvent("FAST_CONNECT", "Direct turbo hit (wave ${waveIdx + 1}): ${finalized.size} verified from ${pooled.size} nodes")
                return@withContext finalized
            }
            stats = stats.copy(harvested = totalHarvested)
        }

        if (cancelled) throw CancellationException("Stopped by user")

        // --- PHASE 3: Simple Web Search Fallback (only if all GitHub raw pools missed) ---
        onProgress(
            PipelineProgress(
                stage = ConnectionStage.HARVESTING,
                current = 1,
                total = 1,
                message = "Searching backup subscription links...",
                stageStats = stats
            )
        )
        val liveFeeds = MultiSourceHarvester.discoverLiveCandidates(
            context = context,
            targetCount = 8,
            waveIndex = 0,
            githubToken = settings.githubToken,
            onStep = { stepMsg ->
                onProgress(
                    PipelineProgress(
                        stage = ConnectionStage.HARVESTING,
                        current = 1,
                        total = 1,
                        message = stepMsg,
                        stageStats = stats
                    )
                )
            }
        )
        if (liveFeeds.isNotEmpty()) {
            val fetchedBackup = coroutineScope {
                liveFeeds.take(6).map { res ->
                    async(Dispatchers.IO) {
                        MultiSourceHarvester.fetchSingleSourceConfigs(
                            url = res.url,
                            title = "Web:${res.source}",
                            sourceType = "WEB",
                            context = context,
                            utlsFingerprint = settings.utlsFingerprint,
                            timeoutMs = 7_500L
                        )
                    }
                }.awaitAll()
            }
            val backupPool = fetchedBackup.flatten().distinctBy { it.parsed.fingerprint }.shuffled()
            if (backupPool.isNotEmpty()) {
                val sample = backupPool.take(400)
                val winners = probePipelinedBatch(
                    candidates = sample,
                    settings = settings,
                    caps = caps,
                    probeDesync = probeDesync,
                    tcpTimeoutMs = 1000,
                    maxTcpAlive = 80,
                    targetVerified = 5
                )
                if (winners.isNotEmpty()) {
                    val finalized = finalizeFastWinners(winners.sortedBy { it.second.pingMs }.take(5), settings, now)
                    upsertChunked(finalized)
                    CrashAndLogStore.recordEvent("FAST_CONNECT", "Backup web search hit: ${finalized.size} verified from ${backupPool.size} nodes")
                    return@withContext finalized
                }
            }
        }

        onProgress(
            PipelineProgress(
                stage = ConnectionStage.ERROR,
                message = "No reachable proxy passed quick verification.",
                stageStats = stats
            )
        )
        emptyList()
    }

    /**
     * High-throughput pipelined scanner:
     * 1) Deduplicates TCP checks by `host:port` so large subs sharing CDN/relay IPs probe each
     *    endpoint ONCE instead of 5–20 times.
     * 2) Streams TCP-alive proxies straight into single-process batch HTTP verification (`in_i -> out_i`)
     *    via a Channel — zero waiting for all TCP sockets to finish before verifying real tunnels!
     */
    private suspend fun probePipelinedBatch(
        candidates: List<HarvestedProxy>,
        settings: UserSettings,
        caps: CoreCapabilities,
        probeDesync: DesyncMode,
        tcpTimeoutMs: Int,
        maxTcpAlive: Int,
        targetVerified: Int,
        onProgress: suspend (tcpAlive: Int, verified: Int, scanned: Int) -> Unit = { _, _, _ -> }
    ): List<Triple<ParsedProxy, ProbeOutcome, String>> = coroutineScope {
        if (candidates.isEmpty()) return@coroutineScope emptyList()

        val sourceByFp = HashMap<String, String>(candidates.size)
        for (c in candidates) sourceByFp[c.parsed.fingerprint] = c.sourceLabel

        val batchSize = if (probeDesync == DesyncMode.OFF) 28 else 16
        val aliveChannel = Channel<ParsedProxy>(capacity = Channel.UNLIMITED)
        val verified = ConcurrentLinkedQueue<Triple<ParsedProxy, ProbeOutcome, String>>()
        val verifiedCount = AtomicInteger(0)
        val tcpAliveCount = AtomicInteger(0)
        val scannedCount = AtomicInteger(0)
        val total = candidates.size

        // Producer: deduplicated host:port TCP sweep
        val producer = launch(Dispatchers.IO) {
            try {
                val byEndpoint = candidates.groupBy { "${it.parsed.host.trim().lowercase()}:${it.parsed.port}" }
                val tcpSem = Semaphore(maxOf(settings.tcpConcurrency, 96).coerceAtMost(128))
                val dnsCache = ConcurrentHashMap<String, Int>()
                byEndpoint.values.map { group ->
                    async(Dispatchers.IO) {
                        tcpSem.withPermit {
                            if (cancelled || verifiedCount.get() >= targetVerified || tcpAliveCount.get() >= maxTcpAlive) {
                                return@withPermit
                            }
                            val representative = group.first().parsed
                            val ping = if (representative.transport.equals("quic", true) || representative.transport.equals("udp", true)) {
                                dnsCache.getOrPut(representative.host.lowercase()) {
                                    runner.tcpAndTlsPreFlight(representative, timeoutMs = tcpTimeoutMs)
                                }
                            } else {
                                runner.tcpAndTlsPreFlight(representative, timeoutMs = tcpTimeoutMs)
                            }
                            val doneNow = scannedCount.addAndGet(group.size)
                            if (ping > 0) {
                                for (item in group) {
                                    if (!caps.hasAnyCore && !runner.canProbeWithoutNativeCore(item.parsed)) continue
                                    if (tcpAliveCount.incrementAndGet() > maxTcpAlive) break
                                    aliveChannel.trySend(item.parsed)
                                }
                            }
                            if (doneNow % 40 < group.size || doneNow >= total) {
                                onProgress(tcpAliveCount.get(), verifiedCount.get(), doneNow.coerceAtMost(total))
                            }
                        }
                    }
                }.awaitAll()
            } finally {
                aliveChannel.close()
            }
        }

        // Consumer: batches TCP-alive proxies into ONE native core process per chunk!
        val consumer = launch(Dispatchers.IO) {
            val buffer = ArrayList<ParsedProxy>(batchSize)
            suspend fun flushBatch() {
                if (buffer.isEmpty() || cancelled || verifiedCount.get() >= targetVerified) {
                    buffer.clear()
                    return
                }
                val toCheck = buffer.toList()
                buffer.clear()
                val remainingTarget = (targetVerified - verifiedCount.get()).coerceAtLeast(1)
                runner.verifyBatchHttp(
                    proxies = toCheck,
                    utlsFingerprint = settings.utlsFingerprint,
                    desyncMode = probeDesync,
                    timeoutSec = 3L,
                    stopAfterVerified = remainingTarget,
                    onVerified = { parsed, outcome ->
                        val label = sourceByFp[parsed.fingerprint] ?: "Pool"
                        verified.add(Triple(parsed, outcome, label))
                        val v = verifiedCount.incrementAndGet()
                        onProgress(tcpAliveCount.get(), v, scannedCount.get().coerceAtMost(total))
                    }
                )
            }

            for (proxy in aliveChannel) {
                if (cancelled || verifiedCount.get() >= targetVerified) break
                buffer.add(proxy)
                if (buffer.size >= batchSize) {
                    flushBatch()
                }
            }
            flushBatch()
        }

        producer.join()
        consumer.join()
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

    /**
     * Full Large-Subscription Scan Pipeline:
     * Built for 1,500–4,000+ node subs:
     * - Deduplicates TCP by `host:port` (eliminating 40–65% redundant sockets)
     * - Streams alive candidates straight into single-process batch HTTP verification (up to 420 live candidates!)
     * - Saves ALL verified live servers cleanly sorted by unlocked services, speed, and ping.
     */
    suspend fun runFullPipeline(
        settings: UserSettings,
        onProgress: suspend (PipelineProgress) -> Unit
    ): List<ProxyNodeEntity> = withContext(Dispatchers.IO) {
        cancelled = false
        val caps = runner.capabilities()
        var stats = StageStats()

        // Stage 0: Full Multi-Source Harvest (4MB cap per feed — reads entire 1,500+ node subs)
        onProgress(
            PipelineProgress(
                stage = ConnectionStage.HARVESTING,
                message = "Downloading full GitHub raw server pools...",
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
            val cachedFallback = db.proxyDao().getCachedNodesForRerank(limit = 120)
                .ifEmpty { db.proxyDao().observeAll().first().take(120) }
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

        // Stage 1: Deduplicated Host:Port TCP Sweep across up to 3,000 unique nodes
        val shuffledHarvest = harvested.shuffled()
        val cappedHarvest = if (shuffledHarvest.size > MAX_FULL_SCAN_CANDIDATES) {
            shuffledHarvest.take(MAX_FULL_SCAN_CANDIDATES)
        } else {
            shuffledHarvest
        }
        val total = cappedHarvest.size
        val byEndpoint = cappedHarvest.groupBy { "${it.parsed.host.trim().lowercase()}:${it.parsed.port}" }
        val uniqueEndpoints = byEndpoint.size
        val tcpPassed = ConcurrentLinkedQueue<Pair<ParsedProxy, Pair<Int, String>>>()
        val tcpDone = AtomicInteger(0)
        val dnsCache = ConcurrentHashMap<String, Int>()

        onProgress(
            PipelineProgress(
                stage = ConnectionStage.STAGE_TCP,
                current = 0,
                total = total,
                message = "Turbo TCP sweep: $total nodes ($uniqueEndpoints unique hosts)...",
                stageStats = stats
            )
        )

        coroutineScope {
            val sem = Semaphore(maxOf(settings.tcpConcurrency, 96).coerceAtMost(128))
            byEndpoint.values.forEach { group ->
                launch {
                    sem.withPermit {
                        if (cancelled) return@withPermit
                        val rep = group.first().parsed
                        val ping = if (rep.transport.equals("quic", true) || rep.transport.equals("udp", true)) {
                            dnsCache.getOrPut(rep.host.lowercase()) {
                                runner.tcpAndTlsPreFlight(rep, timeoutMs = 1100)
                            }
                        } else {
                            runner.tcpAndTlsPreFlight(rep, timeoutMs = 1100)
                        }
                        if (ping > 0) {
                            for (item in group) {
                                tcpPassed.add(item.parsed to (ping to item.sourceLabel))
                            }
                        }
                        val n = tcpDone.addAndGet(group.size)
                        if (n % 40 < group.size || n >= total) {
                            onProgress(
                                PipelineProgress(
                                    stage = ConnectionStage.STAGE_TCP,
                                    current = n.coerceAtMost(total),
                                    total = total,
                                    message = "TCP alive: ${tcpPassed.size} / ${n.coerceAtMost(total)}",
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
            limit = MAX_FULL_SCAN_HTTP_VERIFY,
            protocolOf = { it.first.protocol },
            pingOf = { it.second.first }
        )
        stats = stats.copy(tcpPassed = tcpPassed.size)

        val now = System.currentTimeMillis()
        val httpCandidates = if (caps.hasAnyCore) {
            sortedTcp
        } else {
            sortedTcp.filter { runner.canProbeWithoutNativeCore(it.first) }
        }

        // Stage 2: High-Throughput Single-Process Batch HTTP Verification (24–28 proxies per core process!)
        val probeDesync = if (settings.antiDpiDesyncEnabled) {
            settings.pinnedDesyncMode ?: DesyncMode.TLS_SNI_SPLIT
        } else {
            DesyncMode.OFF
        }
        val sourceByFp = httpCandidates.associate { (p, meta) -> p.fingerprint to meta.second }
        val httpPassed = ConcurrentLinkedQueue<Triple<ParsedProxy, ProbeOutcome, String>>()
        val httpDone = AtomicInteger(0)
        val t2 = httpCandidates.size
        val batchChunkSize = if (probeDesync == DesyncMode.OFF) 28 else 16

        if (t2 > 0) {
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.STAGE_HTTP,
                    current = 0,
                    total = t2,
                    message = if (caps.hasAnyCore) "Batch-verifying $t2 alive tunnels..." else "Testing $t2 SOCKS/HTTP tunnels...",
                    stageStats = stats
                )
            )
            val chunks = httpCandidates.map { it.first }.chunked(batchChunkSize)
            val batchSem = Semaphore(if (probeDesync == DesyncMode.OFF) 2 else 1)
            coroutineScope {
                chunks.map { chunk ->
                    async(Dispatchers.IO) {
                        batchSem.withPermit {
                            if (cancelled) return@withPermit
                            try {
                                runner.verifyBatchHttp(
                                    proxies = chunk,
                                    utlsFingerprint = settings.utlsFingerprint,
                                    desyncMode = probeDesync,
                                    timeoutSec = 3L,
                                    onVerified = { parsed, outcome ->
                                        val label = sourceByFp[parsed.fingerprint] ?: "Pool"
                                        httpPassed.add(Triple(parsed, outcome, label))
                                    }
                                )
                            } catch (e: Exception) {
                                CrashAndLogStore.recordEvent("FILTER_HTTP_BATCH", "Batch probe error (${chunk.size} nodes)", e)
                            }
                            val n = httpDone.addAndGet(chunk.size)
                            onProgress(
                                PipelineProgress(
                                    stage = ConnectionStage.STAGE_HTTP,
                                    current = n.coerceAtMost(t2),
                                    total = t2,
                                    message = "Verified live: ${httpPassed.size} / ${n.coerceAtMost(t2)}",
                                    stageStats = stats.copy(httpPassed = httpPassed.size)
                                )
                            )
                        }
                    }
                }.awaitAll()
            }
        }

        if (cancelled) throw CancellationException("Stopped by user")

        val allHttpList = httpPassed.toList()
        stats = stats.copy(httpPassed = allHttpList.size)

        if (allHttpList.isEmpty() && !caps.hasAnyCore) {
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

        // Stage 3: Throughput Speed Benchmarking on balanced top 24 (keeps ALL other verified nodes too!)
        val speedCandidates = selectBalancedByProtocol(
            items = allHttpList,
            limit = 24,
            protocolOf = { it.first.protocol },
            pingOf = { it.second.pingMs }
        )
        val speedCandidateFps = speedCandidates.map { it.first.fingerprint }.toSet()
        val speedPassed = ConcurrentLinkedQueue<Triple<ParsedProxy, ProbeOutcome, String>>()
        val speedDone = AtomicInteger(0)
        val t3 = speedCandidates.size

        if (t3 > 0) {
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.STAGE_SPEED,
                    current = 0,
                    total = t3,
                    message = "Benchmarking speed on top $t3 of ${allHttpList.size} live servers...",
                    stageStats = stats
                )
            )
            coroutineScope {
                val sem = Semaphore(6)
                speedCandidates.forEach { (parsed, prevOutcome, srcLabel) ->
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

        val extraVerified = allHttpList.filterNot { it.first.fingerprint in speedCandidateFps }
        val ranked = (speedPassed.toList() + extraVerified).sortedWith(
            compareByDescending<Triple<ParsedProxy, ProbeOutcome, String>> { it.second.speedKbps }
                .thenBy { it.second.pingMs }
        )
        stats = stats.copy(speedPassed = ranked.size)

        // Stage 4: Parallel Service Matrix on top finalists
        val finalists = ranked.take(settings.maxServiceCheckCount)
        val finalEntities = mutableListOf<ProxyNodeEntity>()

        if (finalists.isNotEmpty()) {
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.STAGE_SERVICES,
                    current = 0,
                    total = finalists.size,
                    message = "Checking AI Studio, Gemini, Colab & geo-locks...",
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
                                    message = "Service-checked $doneCount / ${finalists.size}",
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

        // Save ALL remaining verified live servers too (maximum server count!)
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

        val sortedFinal = finalEntities.sortedWith(
            compareByDescending<ProxyNodeEntity> { node ->
                if (settings.requiredServices.isEmpty()) 0
                else {
                    val unlocked = node.unlockedServices().map { it.id }.toSet()
                    settings.requiredServices.count { it in unlocked }
                }
            }.thenByDescending { it.unlockedServices().size }
                .thenByDescending { it.speedKbps }
                .thenBy { it.pingMs }
        )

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

        upsertChunked(sortedFinal)
        sortedFinal
    }

    private suspend fun upsertChunked(entities: List<ProxyNodeEntity>) {
        if (entities.isEmpty()) return
        entities.take(800).chunked(150).forEach { batch ->
            db.proxyDao().upsertAll(batch)
        }
    }

    suspend fun recheckServicesForNode(node: ProxyNodeEntity, utlsFingerprint: String): ProxyNodeEntity =
        withContext(Dispatchers.IO) {
            val parsed = UnifiedConfigParser.parse(node.rawUri)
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
            val parsed = UnifiedConfigParser.parse(entity.rawUri) ?: return@mapNotNull null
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

    suspend fun refreshCachedVerifiedRanking(maxNodes: Int = 36): Int = withContext(Dispatchers.IO) {
        val cached = db.proxyDao().getCachedNodesForRerank(limit = maxNodes)
        if (cached.isEmpty()) return@withContext 0

        val now = System.currentTimeMillis()
        val updatedQueue = ConcurrentLinkedQueue<ProxyNodeEntity>()
        val sem = Semaphore(8)

        coroutineScope {
            cached.forEach { entity ->
                launch {
                    sem.withPermit {
                        val parsed = UnifiedConfigParser.parse(entity.rawUri)
                        val newPing = if (parsed != null) {
                            runner.tcpAndTlsPreFlight(parsed, timeoutMs = 1100)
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
