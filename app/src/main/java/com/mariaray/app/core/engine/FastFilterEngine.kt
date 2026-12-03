package com.mariaray.app.core.engine

import android.content.Context
import com.mariaray.app.core.harvest.MultiSourceHarvester
import com.mariaray.app.data.local.MariaDatabase
import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.data.local.UserSettings
import com.mariaray.app.data.model.ConnectionStage
import com.mariaray.app.data.model.ParsedProxy
import com.mariaray.app.data.model.PipelineProgress
import com.mariaray.app.data.model.SanctionedService
import com.mariaray.app.data.model.ServiceStatus
import com.mariaray.app.data.model.StageStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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

        // Stage 0: Autonomous Multi-Source Harvest
        onProgress(
            PipelineProgress(
                stage = ConnectionStage.HARVESTING,
                message = "Discovering fresh proxies from multiple sources...",
                stageStats = stats
            )
        )
        val enabledSources = db.sourceDao().getEnabled()
        val harvested = MultiSourceHarvester.autoHarvest(
            customInput = settings.customInput,
            enabledSources = enabledSources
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

        // Stage 1: High-Concurrency TCP + TLS Pre-Flight
        val tcpPassed = ConcurrentLinkedQueue<Pair<ParsedProxy, Pair<Int, String>>>()
        val tcpDone = AtomicInteger(0)
        val total = harvested.size

        onProgress(
            PipelineProgress(
                stage = ConnectionStage.STAGE_TCP,
                current = 0,
                total = total,
                message = "Testing TCP & TLS handshakes ($total nodes)...",
                stageStats = stats
            )
        )

        coroutineScope {
            val sem = Semaphore(settings.tcpConcurrency)
            harvested.forEach { item ->
                launch {
                    sem.withPermit {
                        if (cancelled) return@withPermit
                        val ping = runner.tcpAndTlsPreFlight(item.parsed)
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
                                    message = "TCP/TLS alive: ${tcpPassed.size} / $n",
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
            limit = 180,
            protocolOf = { it.first.protocol },
            pingOf = { it.second.first }
        )
        stats = stats.copy(tcpPassed = sortedTcp.size)

        val now = System.currentTimeMillis()

        // Filter candidates eligible for Stage 2 HTTP verification:
        // All protocols when dual-core binaries are present, or pure SOCKS/HTTP via JVM fallback.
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
                                com.mariaray.app.core.diagnostics.CrashAndLogStore.recordEvent("FILTER_HTTP", "Probe error for ${parsed.host}:${parsed.port}", e)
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
            limit = 24,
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
            db.proxyDao().upsertAll(tcpOnlyEntities)
            return@withContext tcpOnlyEntities
        }

        // Stage 3: Throughput Speed Benchmarking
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
                sortedHttp.forEach { (parsed, _, srcLabel) ->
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
                                speedPassed.add(Triple(parsed, res, srcLabel))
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

        val ranked = speedPassed.sortedWith(
            compareByDescending<Triple<ParsedProxy, ProbeOutcome, String>> { it.second.speedKbps }
                .thenBy { it.second.pingMs }
        )
        stats = stats.copy(speedPassed = ranked.size)

        // Stage 4: Sanctioned Service Matrix (Gemini, Colab, Kaggle, Android SDK, etc.)
        val finalists = ranked.take(settings.maxServiceCheckCount)
        val finalEntities = mutableListOf<ProxyNodeEntity>()

        if (finalists.isNotEmpty()) {
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.STAGE_SERVICES,
                    current = 0,
                    total = finalists.size,
                    message = "Checking Gemini, Colab, Kaggle & services...",
                    stageStats = stats
                )
            )
        }

        finalists.forEachIndexed { index, (parsed, outcome, srcLabel) ->
            if (cancelled) throw CancellationException("Stopped by user")
            val svcMap = runner.probeSanctionedServices(parsed, settings.utlsFingerprint)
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
                    servicesJson = ProxyNodeEntity.encodeServices(svcMap),
                    lastTestedAt = now
                )
            )
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.STAGE_SERVICES,
                    current = index + 1,
                    total = finalists.size,
                    message = "Service-checked ${index + 1} / ${finalists.size}",
                    stageStats = stats.copy(serviceChecked = index + 1)
                )
            )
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

        db.proxyDao().upsertAll(sortedFinal)
        sortedFinal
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
        val sem = Semaphore(2) // Gentle background concurrency so UI & battery stay smooth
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

    /**
     * Ultra-lightweight re-rank of already discovered/verified proxies.
     * Does NOT re-harvest sources or spawn cores—only gently TCP/TLS pings cached nodes
     * (with concurrency=4) so faster healthy nodes rise up and stale/dead ones drop down.
     */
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
                            runner.tcpAndTlsPreFlight(parsed, timeoutMs = 1500)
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
            db.proxyDao().upsertAll(list)
        }
        list.count { it.pingMs > 0 }
    }

    /**
     * Round-robin selection across protocol buckets (each sorted by ascending latency)
     * so high-volume/low-RTT protocols like Shadowsocks cannot crowd out VLESS, Trojan,
     * VMess, Hysteria2, TUIC, or WireGuard before real throughput & app-matrix checks.
     */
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
