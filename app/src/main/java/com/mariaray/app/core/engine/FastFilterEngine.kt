package com.mariaray.app.core.engine

import android.content.Context
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.harvest.HarvestedProxy
import com.mariaray.app.core.harvest.MultiSourceHarvester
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

    fun stop() {
        cancelled = true
        runner.stopAll()
    }

    fun capabilities(): CoreCapabilities = runner.capabilities()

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

        // Stage 1: High-Concurrency TCP Pre-Flight (1400ms fast timeout)
        val tcpPassed = ConcurrentLinkedQueue<Pair<ParsedProxy, Pair<Int, String>>>()
        val tcpDone = AtomicInteger(0)
        val cappedHarvest = if (harvested.size > 900) harvested.take(900) else harvested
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

        // Prioritize nodes matching user's required sanctioned services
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
