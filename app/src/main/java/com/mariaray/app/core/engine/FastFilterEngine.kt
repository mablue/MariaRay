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

        val sortedTcp = tcpPassed.sortedBy { it.second.first }.take(180)
        stats = stats.copy(tcpPassed = sortedTcp.size)

        val now = System.currentTimeMillis()

        // If native cores (libsingbox.so / libxray.so) are not bundled in this local debug build,
        // save TCP-verified nodes cleanly so UI & diagnostics stay informative without failing.
        if (!caps.hasAnyCore) {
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
                    isVerified = true,
                    servicesJson = ProxyNodeEntity.encodeServices(emptyMap()),
                    lastTestedAt = now
                )
            }
            db.proxyDao().upsertAll(tcpOnlyEntities)
            return@withContext tcpOnlyEntities
        }

        // Stage 2: Strict Anti-DPI HTTP Verification via Dual-Core
        val httpPassed = ConcurrentLinkedQueue<Triple<ParsedProxy, ProbeOutcome, String>>()
        val httpDone = AtomicInteger(0)
        val t2 = sortedTcp.size

        onProgress(
            PipelineProgress(
                stage = ConnectionStage.STAGE_HTTP,
                current = 0,
                total = t2,
                message = "Running anti-DPI HTTP verification...",
                stageStats = stats
            )
        )

        coroutineScope {
            val sem = Semaphore(settings.probeConcurrency)
            sortedTcp.forEach { (parsed, meta) ->
                launch {
                    sem.withPermit {
                        if (cancelled) return@withPermit
                        try {
                            val outcome = runner.verifyHttpAndSpeed(
                                proxy = parsed,
                                utlsFingerprint = settings.utlsFingerprint,
                                measureSpeed = false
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

        if (cancelled) throw CancellationException("Stopped by user")

        val sortedHttp = httpPassed.sortedBy { it.second.pingMs }.take(24)
        stats = stats.copy(httpPassed = httpPassed.size)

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
                                measureSpeed = true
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

        // Stage 4: Sanctioned Service Matrix (Gemini, AI Studio, Android SDK, etc.)
        val finalists = ranked.take(settings.maxServiceCheckCount)
        val finalEntities = mutableListOf<ProxyNodeEntity>()

        if (finalists.isNotEmpty()) {
            onProgress(
                PipelineProgress(
                    stage = ConnectionStage.STAGE_SERVICES,
                    current = 0,
                    total = finalists.size,
                    message = "Checking Gemini, AI Studio, Android SDK & services...",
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
            val svcMap: Map<SanctionedService, ServiceStatus> = if (runner.capabilities().hasAnyCore) {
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
}
