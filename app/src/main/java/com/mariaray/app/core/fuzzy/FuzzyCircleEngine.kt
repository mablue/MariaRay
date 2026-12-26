package com.mariaray.app.core.fuzzy

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.random.Random

/**
 * The five concentric layers of MariaRay's hierarchical recursive Fuzzy Brain.
 * Outer layers explore in parallel and aggregate confidence inward toward Core (Proxies).
 * Proven proxies in Core recursively feed directly back into Phase 1 entry on next connect.
 */
enum class FuzzyRing(val id: String, val shortLabel: String, val displayName: String, val bucketCount: Int) {
    QUERIES("queries", "Q", "Queries", 36),               // Outer ring: 250+ discovery queries
    SOURCES("sources", "S", "Sources", 18),               // Outer-mid ring: search methods & host domains
    KEYWORDS("keywords", "K", "Name Keywords", 18),       // Middle ring: proxy-name/remark keywords & user priorities
    ALGORITHMS("algos", "A", "Algorithms", 12),           // Inner-mid ring: protocols, transports, cores, anti-DPI
    PROXIES("core", "P", "Proxy Core", 8)                 // Center ring: verified proxies feeding Phase 1 recursively
}

@Serializable
data class FuzzyQueryMemory(
    val queryId: String,
    val attempts: Int = 0,
    val successes: Int = 0,
    val verifiedYield: Int = 0,
    val emaReward: Double = 0.45,
    val avgLatencyMs: Double = 900.0,
    val lastTriedAt: Long = 0L,
    val consecutiveMisses: Int = 0
)

@Serializable
data class CoreProxyMemory(
    val fingerprint: String,
    val remark: String = "",
    val protocol: String = "",
    val transport: String = "",
    val sourceLabel: String = "",
    val queryId: String = "",
    val emaScore: Double = 0.65,
    val avgPingMs: Double = 500.0,
    val successes: Int = 0,
    val misses: Int = 0,
    val lastGoodAt: Long = 0L,
    val lastTestedAt: Long = 0L
)

@Serializable
data class FuzzyBucketState(
    val heat: Float = 0.42f,
    val visits: Int = 0,
    val wins: Int = 0,
    val lastUpdatedAt: Long = 0L
)

@Serializable
data class FuzzyKeywordMemory(
    val keyword: String,
    val attempts: Int = 0,
    val wins: Int = 0,
    val emaHeat: Float = 0.45f,
    val lastUpdatedAt: Long = 0L
)

@Serializable
data class FuzzyCirclePersisted(
    val queryBuckets: List<FuzzyBucketState> = List(FuzzyRing.QUERIES.bucketCount) { FuzzyBucketState() },
    val sourceBuckets: List<FuzzyBucketState> = List(FuzzyRing.SOURCES.bucketCount) { FuzzyBucketState() },
    val keywordBuckets: List<FuzzyBucketState> = List(FuzzyRing.KEYWORDS.bucketCount) { FuzzyBucketState() },
    val algorithmBuckets: List<FuzzyBucketState> = List(FuzzyRing.ALGORITHMS.bucketCount) { FuzzyBucketState() },
    val coreBuckets: List<FuzzyBucketState> = List(FuzzyRing.PROXIES.bucketCount) { FuzzyBucketState() },
    val queryMemories: Map<String, FuzzyQueryMemory> = emptyMap(),
    val evolvedQueries: Map<String, EvolvedQuery> = emptyMap(),
    val keywordMemories: Map<String, FuzzyKeywordMemory> = emptyMap(),
    val preferredKeywords: List<String> = emptyList(),
    val excludedKeywords: List<String> = emptyList(),
    val coreProxies: Map<String, CoreProxyMemory> = emptyMap(),
    val focusAngleDeg: Float = 22.5f,
    val totalObservations: Long = 0L,
    val recursiveHits: Long = 0L,
    val recursiveFallbacks: Long = 0L,
    val lastUpdatedAt: Long = 0L,
    val lastConnectedReinforceAt: Long = 0L
)

data class SectorSummary(
    val sector: DiscoverySector,
    val heat: Float,
    val visits: Int,
    val wins: Int
)

data class RingSummary(
    val ring: FuzzyRing,
    val avgHeat: Float,
    val peakHeat: Float,
    val visits: Int,
    val wins: Int,
    val bestLabel: String
)

data class RecursiveStartPlan(
    val shouldStartFromCore: Boolean,
    val coreFingerprints: List<String>,
    val coreConfidence: Float,
    val preferredAlgorithmHint: String,
    val reason: String
)

data class KeywordHeatSummary(
    val keyword: String,
    val heat: Float,
    val wins: Int,
    val attempts: Int,
    val isPinned: Boolean
)

data class RingDetailItem(
    val label: String,
    val meta: String,
    val heat: Float,
    val isPinned: Boolean = false
)

data class FuzzyCircleSnapshot(
    // Backward-compatible outer query ring fields
    val bucketHeats: List<Float> = List(FuzzyRing.QUERIES.bucketCount) { 0.42f },
    val bucketVisits: List<Int> = List(FuzzyRing.QUERIES.bucketCount) { 0 },
    // All 5 concentric ring heat maps (outer -> center)
    val queryRingHeats: List<Float> = List(FuzzyRing.QUERIES.bucketCount) { 0.42f },
    val sourceRingHeats: List<Float> = List(FuzzyRing.SOURCES.bucketCount) { 0.42f },
    val keywordRingHeats: List<Float> = List(FuzzyRing.KEYWORDS.bucketCount) { 0.42f },
    val algorithmRingHeats: List<Float> = List(FuzzyRing.ALGORITHMS.bucketCount) { 0.42f },
    val coreRingHeats: List<Float> = List(FuzzyRing.PROXIES.bucketCount) { 0.42f },
    val preferredKeywords: List<String> = emptyList(),
    val excludedKeywords: List<String> = emptyList(),
    val topLearnedKeywords: List<KeywordHeatSummary> = emptyList(),
    val ringSummaries: List<RingSummary> = emptyList(),
    val ringDetails: Map<FuzzyRing, List<RingDetailItem>> = emptyMap(),
    val focusAngleDeg: Float = 22.5f,
    val lastSignalAngleDeg: Float? = null,
    val totalObservations: Long = 0L,
    val exploredQueryCount: Int = 0,
    val evolvedQueryCount: Int = 0,
    val totalCatalogCount: Int = DiscoveryQueryCatalog.totalCount,
    val coreProxyCount: Int = 0,
    val recursiveHits: Long = 0L,
    val recursiveFallbacks: Long = 0L,
    val lastEntryMode: String = "EXPLORE", // "CORE_LOOP" | "EXPLORE"
    val topSectors: List<SectorSummary> = emptyList(),
    val isLearningPassively: Boolean = false,
    val lastUpdatedAt: Long = 0L
)

/**
 * Hierarchical Recursive Fuzzy Knowledge Circle (5 Concentric Rings):
 *   Ring 4 (Outer):     QUERIES     — 250+ discovery queries across 8 sectors
 *   Ring 3 (Outer-Mid): SOURCES     — search methods, host domains & feed families
 *   Ring 2 (Middle):    KEYWORDS    — proxy-name/remark keywords & user-targeted priorities
 *   Ring 1 (Inner-Mid): ALGORITHMS  — protocols, transports, cores & anti-DPI strategies
 *   Ring 0 (Core):      PROXIES     — verified working proxies with recursive Phase-1 reentry
 *
 * Strictly zero background network/CPU usage when disconnected or app is off.
 */
object FuzzyCircleEngine {
    const val BUCKET_COUNT = 36
    private const val PREFS_NAME = "mariaray_fuzzy_circle"
    private const val KEY_STATE = "fuzzy_tree_v2"
    private const val MAX_QUERY_MEMORIES = 500
    private const val MAX_EVOLVED_QUERIES = 180
    private const val MAX_KEYWORD_MEMORIES = 120
    private const val MAX_PREFERRED_KEYWORDS = 16
    private const val MAX_CORE_PROXIES = 48

    private val ALGORITHM_LABELS = listOf(
        "VLESS-Reality", "VLESS-WS", "VLESS-gRPC", "XHTTP/Split",
        "Hysteria2", "TUIC", "Trojan", "VMess",
        "SS-2022", "Sing-Box", "Xray", "SNI-Split"
    )

    private val SOURCE_LABELS = listOf(
        "GH-Repo", "GH-Raw", "Workers", "Pages",
        "Vercel/Net", "Gist", "Paste", "GitLab",
        "Codeberg", "TG-Web", "Regex", "GH-Code",
        "HF-Data", "Web-Sub", "Mirror", "Edge-API",
        "I18N", "Custom"
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    private val queryBuckets = Array(FuzzyRing.QUERIES.bucketCount) { FuzzyBucketState() }
    private val sourceBuckets = Array(FuzzyRing.SOURCES.bucketCount) { FuzzyBucketState() }
    private val keywordBuckets = Array(FuzzyRing.KEYWORDS.bucketCount) { FuzzyBucketState() }
    private val algorithmBuckets = Array(FuzzyRing.ALGORITHMS.bucketCount) { FuzzyBucketState() }
    private val coreBuckets = Array(FuzzyRing.PROXIES.bucketCount) { FuzzyBucketState() }

    private val queryMemories = ConcurrentHashMap<String, FuzzyQueryMemory>()
    private val evolvedQueries = ConcurrentHashMap<String, EvolvedQuery>()
    private val keywordMemories = ConcurrentHashMap<String, FuzzyKeywordMemory>()
    private val coreProxies = ConcurrentHashMap<String, CoreProxyMemory>()
    private val preferredKeywords = mutableListOf<String>()
    private val excludedKeywords = mutableListOf<String>()

    @Volatile private var focusAngleDeg: Float = Random.nextFloat() * 360f
    @Volatile private var lastSignalAngleDeg: Float? = null
    @Volatile private var totalObservations: Long = 0L
    @Volatile private var recursiveHits: Long = 0L
    @Volatile private var recursiveFallbacks: Long = 0L
    @Volatile private var lastEntryMode: String = "EXPLORE"
    @Volatile private var lastUpdatedAt: Long = 0L
    @Volatile private var lastConnectedReinforceAt: Long = 0L
    @Volatile private var loaded = false

    private val _snapshot = MutableStateFlow(FuzzyCircleSnapshot())
    val snapshot: StateFlow<FuzzyCircleSnapshot> = _snapshot.asStateFlow()

    fun ensureLoaded(context: Context?) {
        if (loaded || context == null) return
        synchronized(lock) {
            if (loaded) return
            runCatching {
                val raw = context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_STATE, null)
                if (!raw.isNullOrBlank()) {
                    val parsed = json.decodeFromString<FuzzyCirclePersisted>(raw)
                    copyInto(parsed.queryBuckets, queryBuckets)
                    copyInto(parsed.sourceBuckets, sourceBuckets)
                    copyInto(parsed.keywordBuckets, keywordBuckets)
                    copyInto(parsed.algorithmBuckets, algorithmBuckets)
                    copyInto(parsed.coreBuckets, coreBuckets)
                    queryMemories.clear()
                    queryMemories.putAll(parsed.queryMemories)
                    evolvedQueries.clear()
                    evolvedQueries.putAll(parsed.evolvedQueries)
                    keywordMemories.clear()
                    keywordMemories.putAll(parsed.keywordMemories)
                    preferredKeywords.clear()
                    parsed.preferredKeywords
                        .map { FuzzyKeywordMatcher.normalizeKeyword(it) }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .take(MAX_PREFERRED_KEYWORDS)
                        .forEach { preferredKeywords.add(it) }
                    excludedKeywords.clear()
                    parsed.excludedKeywords
                        .map { FuzzyKeywordMatcher.normalizeKeyword(it) }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .take(MAX_PREFERRED_KEYWORDS)
                        .forEach { excludedKeywords.add(it) }
                    coreProxies.clear()
                    coreProxies.putAll(parsed.coreProxies)
                    focusAngleDeg = normalizeAngle(parsed.focusAngleDeg)
                    totalObservations = parsed.totalObservations
                    recursiveHits = parsed.recursiveHits
                    recursiveFallbacks = parsed.recursiveFallbacks
                    lastUpdatedAt = parsed.lastUpdatedAt
                    lastConnectedReinforceAt = parsed.lastConnectedReinforceAt
                }
            }
            loaded = true
            publishSnapshot(isPassive = false)
        }
    }

    private fun copyInto(src: List<FuzzyBucketState>, dst: Array<FuzzyBucketState>) {
        if (src.size == dst.size) {
            for (i in dst.indices) dst[i] = src[i]
        }
    }

    /**
     * RECURSIVE PHASE-1 ENTRY GATE:
     * Checks the center Proxy Core ring first. If healthy proven proxies exist, returns them
     * to be re-injected directly into Phase 1. Otherwise signals immediate outward exploration.
     */
    fun planRecursiveStart(context: Context?, maxCoreCandidates: Int = 8): RecursiveStartPlan {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        val (prefsSnapshot, exclSnapshot) = synchronized(lock) { preferredKeywords.toList() to excludedKeywords.toList() }
        val rankedCore = coreProxies.values
            .filterNot { FuzzyKeywordMatcher.matchesAnyExcluded(it.remark, exclSnapshot) }
            .map { mem ->
                val hoursSinceGood = if (mem.lastGoodAt > 0L) ((now - mem.lastGoodAt).coerceAtLeast(0L)) / 3_600_000.0 else 999.0
                val freshness = exp(-hoursSinceGood / 36.0)
                val algoHeat = getRingHeat(algorithmBuckets, angleForAlgorithm(mem.protocol, mem.transport), now).toDouble()
                val kwHeat = keywordHeatForRemarkLocked(mem.remark, now)
                val prefBoost = FuzzyKeywordMatcher.userPreferenceMatchScore(mem.remark, prefsSnapshot) * 0.25
                val failPenalty = if (mem.misses >= 3) 0.35 else mem.misses * 0.08
                val score = (mem.emaScore * 0.45 + freshness * 0.20 + algoHeat * 0.15 + kwHeat * 0.20 + prefBoost - failPenalty).coerceIn(0.0, 1.0)
                mem to score
            }
            .filter { (_, score) -> score >= 0.36 }
            .sortedByDescending { it.second }
            .take(maxCoreCandidates)

        val bestAlgoIdx = synchronized(lock) {
            algorithmBuckets.indices.maxByOrNull { applyDecay(algorithmBuckets[it].heat, algorithmBuckets[it].lastUpdatedAt, now) } ?: 0
        }
        val bestAlgo = ALGORITHM_LABELS.getOrElse(bestAlgoIdx) { "VLESS-Reality" }

        return if (rankedCore.isNotEmpty()) {
            lastEntryMode = "CORE_LOOP"
            publishSnapshot(isPassive = false)
            RecursiveStartPlan(
                shouldStartFromCore = true,
                coreFingerprints = rankedCore.map { it.first.fingerprint },
                coreConfidence = rankedCore.first().second.toFloat(),
                preferredAlgorithmHint = bestAlgo,
                reason = "Recursive Core loop (${rankedCore.size} warm proxies, top ${(rankedCore.first().second * 100).toInt()}%)"
            )
        } else {
            lastEntryMode = "EXPLORE"
            publishSnapshot(isPassive = false)
            RecursiveStartPlan(
                shouldStartFromCore = false,
                coreFingerprints = emptyList(),
                coreConfidence = 0f,
                preferredAlgorithmHint = bestAlgo,
                reason = "Core empty/cold — branching outward into 3-ring fuzzy search"
            )
        }
    }

    /** Records whether the recursive Phase-1 Core loopback succeeded or had to fall back outward. */
    fun recordRecursiveLoopResult(context: Context?, succeeded: Boolean) {
        ensureLoaded(context)
        synchronized(lock) {
            if (succeeded) {
                recursiveHits++
                lastEntryMode = "CORE_LOOP"
            } else {
                recursiveFallbacks++
                lastEntryMode = "EXPLORE"
            }
        }
        publishSnapshot(isPassive = false)
        persistAsync(context)
    }

    /**
     * Inward parallel aggregation score combining outer Queries + Sources + Algorithms + jitter.
     * Used to rank discovered feeds and candidate proxies immediately without waiting on one ring.
     */
    fun computeInwardScore(
        context: Context?,
        url: String,
        queryId: String = "",
        protocol: String = "",
        transport: String = "",
        withJitter: Boolean = true
    ): Double {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault(url)
        val qHeat = if (queryId.isNotBlank()) {
            val dq = findQueryById(queryId)
            if (dq != null) getRingHeat(queryBuckets, dq.angleDeg, now).toDouble() else 0.42
        } else 0.42
        val sHeat = getRingHeat(sourceBuckets, angleForSourceHost(host), now).toDouble()
        val aHeat = if (protocol.isNotBlank()) {
            getRingHeat(algorithmBuckets, angleForAlgorithm(protocol, transport), now).toDouble()
        } else {
            synchronized(lock) {
                algorithmBuckets.map { applyDecay(it.heat, it.lastUpdatedAt, now) }.average()
            }
        }
        val jitter = if (withJitter) Random.nextDouble(0.0, 0.22) else 0.0
        return qHeat * 0.28 + sHeat * 0.40 + aHeat * 0.32 + jitter
    }

    /**
     * Adds a user-specified target keyword for Ring 2 (`KEYWORDS`) so proxies whose names
     * match it are explored & probed first. Also warms the corresponding keyword bucket.
     */
    fun addPreferredKeyword(context: Context?, rawKeyword: String): Boolean {
        ensureLoaded(context)
        val cleaned = rawKeyword.trim()
        if (cleaned.isBlank()) return false
        val parts = cleaned.split(',', '،', ';', ' ')
            .map { FuzzyKeywordMatcher.normalizeKeyword(it) }
            .filter { it.length >= 2 }
            .distinct()
        if (parts.isEmpty()) return false
        val now = System.currentTimeMillis()
        var addedAny = false
        synchronized(lock) {
            for (kw in parts) {
                if (kw in preferredKeywords) continue
                if (preferredKeywords.size >= MAX_PREFERRED_KEYWORDS) break
                preferredKeywords.add(kw)
                addedAny = true
                val prev = keywordMemories[kw] ?: FuzzyKeywordMemory(keyword = kw)
                keywordMemories[kw] = prev.copy(
                    emaHeat = prev.emaHeat.coerceAtLeast(0.76f),
                    lastUpdatedAt = now
                )
            }
        }
        if (addedAny) {
            parts.forEach { kw ->
                diffuseInRing(
                    ring = keywordBuckets,
                    angleDeg = FuzzyKeywordMatcher.angleForKeyword(kw),
                    delta = 0.22f,
                    isWin = true,
                    now = now,
                    isPassive = true
                )
            }
            // Immediately spawn fresh evolved Ring-Q queries steered by the new keyword!
            val spawned = evolveQueriesNow(context, maxNew = 2)
            if (spawned == 0) persistAsync(context)
        }
        return addedAny
    }

    fun removePreferredKeyword(context: Context?, rawKeyword: String) {
        ensureLoaded(context)
        val kw = FuzzyKeywordMatcher.normalizeKeyword(rawKeyword)
        val removed = synchronized(lock) { preferredKeywords.remove(kw) }
        if (removed) {
            publishSnapshot(isPassive = false)
            persistAsync(context)
        }
    }

    fun togglePreferredKeyword(context: Context?, rawKeyword: String) {
        ensureLoaded(context)
        val kw = FuzzyKeywordMatcher.normalizeKeyword(rawKeyword)
        if (kw.isBlank()) return
        val exists = synchronized(lock) { kw in preferredKeywords }
        if (exists) removePreferredKeyword(context, kw) else addPreferredKeyword(context, kw)
    }

    fun clearPreferredKeywords(context: Context?) {
        ensureLoaded(context)
        val hadAny = synchronized(lock) {
            val nonEmpty = preferredKeywords.isNotEmpty()
            preferredKeywords.clear()
            nonEmpty
        }
        if (hadAny) {
            publishSnapshot(isPassive = false)
            persistAsync(context)
        }
    }

    /** Adds one or more excluded/blacklisted proxy-name keywords (Ring K negative filter). */
    fun addExcludedKeyword(context: Context?, rawKeyword: String): Boolean {
        ensureLoaded(context)
        val parts = rawKeyword.trim().split(',', '،', ';', ' ')
            .map { FuzzyKeywordMatcher.normalizeKeyword(it) }
            .filter { it.length >= 2 }
            .distinct()
        if (parts.isEmpty()) return false
        var addedAny = false
        synchronized(lock) {
            for (kw in parts) {
                preferredKeywords.remove(kw)
                if (kw in excludedKeywords) continue
                if (excludedKeywords.size >= MAX_PREFERRED_KEYWORDS) break
                excludedKeywords.add(kw)
                addedAny = true
            }
        }
        if (addedAny) {
            publishSnapshot(isPassive = false)
            persistAsync(context)
        }
        return addedAny
    }

    fun removeExcludedKeyword(context: Context?, rawKeyword: String) {
        ensureLoaded(context)
        val kw = FuzzyKeywordMatcher.normalizeKeyword(rawKeyword)
        val removed = synchronized(lock) { excludedKeywords.remove(kw) }
        if (removed) {
            publishSnapshot(isPassive = false)
            persistAsync(context)
        }
    }

    fun toggleExcludedKeyword(context: Context?, rawKeyword: String) {
        ensureLoaded(context)
        val kw = FuzzyKeywordMatcher.normalizeKeyword(rawKeyword)
        if (kw.isBlank()) return
        val exists = synchronized(lock) { kw in excludedKeywords }
        if (exists) removeExcludedKeyword(context, kw) else addExcludedKeyword(context, kw)
    }

    fun clearExcludedKeywords(context: Context?) {
        ensureLoaded(context)
        val hadAny = synchronized(lock) {
            val nonEmpty = excludedKeywords.isNotEmpty()
            excludedKeywords.clear()
            nonEmpty
        }
        if (hadAny) {
            publishSnapshot(isPassive = false)
            persistAsync(context)
        }
    }

    /** Returns true if a proxy remark matches any user-blacklisted Ring-K keyword. */
    fun isRemarkExcluded(context: Context?, remark: String): Boolean {
        ensureLoaded(context)
        val excl = synchronized(lock) { excludedKeywords.toList() }
        return FuzzyKeywordMatcher.matchesAnyExcluded(remark, excl)
    }

    /** Returns `0.0..1.0` match score of a proxy remark against the user's prioritized Ring-2 keywords. */
    fun userKeywordPriorityScore(context: Context?, remark: String): Double {
        ensureLoaded(context)
        val prefs = synchronized(lock) { preferredKeywords.toList() }
        return FuzzyKeywordMatcher.userPreferenceMatchScore(remark, prefs)
    }

    /**
     * Ranks a batch of harvested proxies using Algorithm + Source + Name Keywords rings
     * plus strong priority for user-targeted keywords, penalty for blacklisted keywords, and anti-herd jitter.
     */
    fun priorScoreForProxy(
        context: Context?,
        protocol: String,
        transport: String,
        sourceLabel: String,
        fingerprint: String = "",
        remark: String = ""
    ): Double {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        val (prefsSnapshot, exclSnapshot) = synchronized(lock) { preferredKeywords.toList() to excludedKeywords.toList() }
        if (FuzzyKeywordMatcher.matchesAnyExcluded(remark, exclSnapshot)) {
            return -1.5 + Random.nextDouble(0.0, 0.05)
        }
        val aHeat = getRingHeat(algorithmBuckets, angleForAlgorithm(protocol, transport), now).toDouble()
        val sHeat = getRingHeat(sourceBuckets, DiscoveryQueryCatalog.angleForSourceLabel(sourceLabel), now).toDouble()
        val kHeat = keywordHeatForRemarkLocked(remark, now)
        val userKwBoost = FuzzyKeywordMatcher.userPreferenceMatchScore(remark, prefsSnapshot) * 0.85
        val coreBoost = coreProxies[fingerprint]?.emaScore?.times(0.32) ?: 0.0
        return aHeat * 0.30 + sHeat * 0.25 + kHeat * 0.25 + userKwBoost + coreBoost + Random.nextDouble(0.0, 0.16)
    }

    private fun keywordHeatForRemarkLocked(remark: String, now: Long): Double {
        if (remark.isBlank()) return 0.42
        val tokens = FuzzyKeywordMatcher.extractTokens(remark, maxTokens = 5)
        if (tokens.isEmpty()) return 0.42
        var best = 0.0
        var sum = 0.0
        for (tok in tokens) {
            val bHeat = getRingHeat(keywordBuckets, FuzzyKeywordMatcher.angleForKeyword(tok), now).toDouble()
            val memHeat = keywordMemories[tok]?.let { applyDecay(it.emaHeat, it.lastUpdatedAt, now).toDouble() } ?: bHeat
            val h = bHeat * 0.45 + memHeat * 0.55
            sum += h
            if (h > best) best = h
        }
        val avg = sum / tokens.size
        return (best * 0.65 + avg * 0.35).coerceIn(0.05, 1.0)
    }

    /** Looks up a query across both the static catalog and the Fuzzy Brain's evolved pool. */
    fun findQueryById(id: String): DiscoveryQuery? {
        if (id.isBlank()) return null
        return DiscoveryQueryCatalog.findById(id) ?: evolvedQueries[id]?.toDiscoveryQuery()
    }

    private fun allKnownQueriesLocked(): List<DiscoveryQuery> =
        DiscoveryQueryCatalog.allQueries + evolvedQueries.values.map { it.toDiscoveryQuery() }

    private fun bestAlgorithmLabelLocked(now: Long): String {
        val idx = algorithmBuckets.indices.maxByOrNull {
            applyDecay(algorithmBuckets[it].heat, algorithmBuckets[it].lastUpdatedAt, now)
        } ?: 0
        return ALGORITHM_LABELS.getOrElse(idx) { "VLESS-Reality" }
    }

    private fun storeEvolvedQueriesLocked(newItems: List<EvolvedQuery>, now: Long): Int {
        var added = 0
        for (eq in newItems) {
            if (!evolvedQueries.containsKey(eq.id)) {
                evolvedQueries[eq.id] = eq
                added++
            }
        }
        if (evolvedQueries.size > MAX_EVOLVED_QUERIES) {
            val ranked = evolvedQueries.values.sortedByDescending { eq ->
                val mem = queryMemories[eq.id]
                val reward = mem?.emaReward ?: 0.58 // keep brand-new untested ideas alive briefly
                val winBoost = ((mem?.verifiedYield ?: 0).coerceAtMost(8)) * 0.08
                val recency = if (eq.createdAt > 0L) exp(-((now - eq.createdAt).coerceAtLeast(0L) / 86_400_000.0) / 5.0) * 0.25 else 0.0
                reward + winBoost + recency
            }.take(MAX_EVOLVED_QUERIES)
            evolvedQueries.clear()
            ranked.forEach { evolvedQueries[it.id] = it }
        }
        return added
    }

    /**
     * Synthesizes brand-new search queries locally using crossover, mutation, and Ring-K/A fusion,
     * expanding Ring Q organically beyond the static catalog.
     */
    fun evolveQueriesNow(context: Context?, maxNew: Int = 4): Int {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        val addedCount: Int
        val spawned: List<EvolvedQuery>
        synchronized(lock) {
            val existing = allKnownQueriesLocked()
            val bestAlgo = bestAlgorithmLabelLocked(now)
            spawned = FuzzyQueryEvolver.synthesizeBatch(
                allExisting = existing,
                memories = queryMemories.toMap(),
                preferredKeywords = preferredKeywords.toList(),
                learnedKeywords = keywordMemories.values.toList(),
                excludedKeywords = excludedKeywords.toList(),
                bestAlgorithmLabel = bestAlgo,
                maxNew = maxNew,
                now = now
            )
            addedCount = storeEvolvedQueriesLocked(spawned, now)
            if (addedCount > 0) lastUpdatedAt = now
        }
        if (addedCount > 0) {
            spawned.forEach { eq ->
                diffuseInRing(queryBuckets, eq.angleDeg, 0.08f, isWin = false, now = now, isPassive = true, countObservation = false, publish = false)
            }
            publishSnapshot(isPassive = false)
            persistAsync(context)
        }
        return addedCount
    }

    /**
     * Mines verified live search results (`url` to `"title description"`) to discover new
     * Telegram handles, GitHub owners, sibling edge hosts, and novel search tokens for Ring Q.
     */
    fun harvestSignalsFromResults(
        context: Context?,
        verifiedHits: List<Pair<String, String>>,
        maxNew: Int = 4
    ): Int {
        if (verifiedHits.isEmpty()) return 0
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        val addedCount: Int
        val spawned: List<EvolvedQuery>
        synchronized(lock) {
            val existing = allKnownQueriesLocked()
            val bestAlgo = bestAlgorithmLabelLocked(now)
            spawned = FuzzyQueryEvolver.mineFromVerifiedHits(
                hits = verifiedHits,
                allExisting = existing,
                excludedKeywords = excludedKeywords.toList(),
                bestAlgorithmLabel = bestAlgo,
                maxNew = maxNew,
                now = now
            )
            addedCount = storeEvolvedQueriesLocked(spawned, now)
            if (addedCount > 0) lastUpdatedAt = now
        }
        if (addedCount > 0) {
            spawned.forEach { eq ->
                diffuseInRing(queryBuckets, eq.angleDeg, 0.11f, isWin = false, now = now, isPassive = true, countObservation = false, publish = false)
            }
            publishSnapshot(isPassive = true)
            persistAsync(context)
        }
        return addedCount
    }

    /**
     * Picks a randomized batch of queries spread across Ring Q (static + evolved queries!) weighted
     * in parallel by Ring S (SOURCES), Ring K (KEYWORDS), and Ring A (ALGORITHMS).
     */
    fun pickNextExplorationBatch(
        context: Context?,
        batchSize: Int = 8,
        waveIndex: Int = 0,
        excludeQueryIds: Set<String> = emptySet(),
        includeGithubCode: Boolean = false
    ): List<DiscoveryQuery> {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        // Organic growth: invent 1–2 fresh queries before exploring so the brain keeps expanding!
        if (waveIndex == 0 && (totalObservations >= 3L || evolvedQueries.size < 6)) {
            evolveQueriesNow(context, maxNew = if (evolvedQueries.size < 6) 3 else 2)
        }
        val allPool = synchronized(lock) { allKnownQueriesLocked() }
        val pool = allPool.filter { q ->
            q.id !in excludeQueryIds && (includeGithubCode || q.method != "gh_code")
        }.ifEmpty {
            allPool.filter { includeGithubCode || it.method != "gh_code" }
        }
        if (pool.isEmpty()) return emptyList()

        val anchor = synchronized(lock) {
            if (waveIndex == 0 && totalObservations >= 3L) {
                pickSoftmaxBucketAngle(queryBuckets, now)
            } else {
                val outwardSpread = (35f + waveIndex * 55f).coerceAtMost(175f)
                val sign = if (Random.nextBoolean()) 1f else -1f
                normalizeAngle(focusAngleDeg + sign * Random.nextFloat() * outwardSpread)
            }
        }

        val (prefsSnapshot, exclSnapshot) = synchronized(lock) { preferredKeywords.toList() to excludedKeywords.toList() }
        val targetSpreadDeg = (28f + waveIndex * 48f).coerceAtMost(180f)
        val scored = pool.map { q ->
            val mem = queryMemories[q.id]
            val qHeat = getRingHeat(queryBuckets, q.angleDeg, now)
            val sHeat = getRingHeat(sourceBuckets, angleForQueryMethod(q.method, q.sector), now)
            val aHeat = getRingHeat(algorithmBuckets, angleForAlgorithm(q.query, ""), now)
            val qCombinedText = "${q.query} ${q.sector.displayName} ${q.sector.shortLabel}"
            val kSteerBoost = FuzzyKeywordMatcher.queryKeywordMatchScore(qCombinedText, prefsSnapshot) * 0.42
            val kExclPenalty = if (FuzzyKeywordMatcher.matchesAnyExcluded(qCombinedText, exclSnapshot)) 0.38 else 0.0
            val angDist = circularDistanceDeg(q.angleDeg, anchor)

            val ringAffinity = exp(-((angDist - waveIndex * 28f) * (angDist - waveIndex * 28f)) / (2f * targetSpreadDeg * targetSpreadDeg))
            val noveltyBonus = when {
                q.isEvolved && (mem == null || mem.attempts == 0) -> 0.36
                mem == null || mem.attempts == 0 -> 0.28
                else -> 0.20 / ln(mem.attempts + 2.7)
            }
            val cooldownPenalty = if (mem != null && mem.consecutiveMisses >= 2) {
                val hoursSince = (now - mem.lastTriedAt).coerceAtLeast(0L) / 3_600_000.0
                if (hoursSince < 2.0) min(0.45, mem.consecutiveMisses * 0.14) else 0.05
            } else 0.0

            val memReward = mem?.emaReward ?: if (q.isEvolved) 0.54 else 0.45
            val jitter = Random.nextDouble(0.0, 0.30)
            // Aggregate all 4 outer rings (Queries + Sources + Name Keywords steering + Algorithms) in parallel!
            val score = qHeat * 0.22 + sHeat * 0.14 + aHeat * 0.10 + kSteerBoost + memReward * 0.18 + ringAffinity * 0.18 + noveltyBonus + jitter - cooldownPenalty - kExclPenalty
            q to score
        }.sortedByDescending { it.second }

        val picked = mutableListOf<DiscoveryQuery>()
        val sectorCount = mutableMapOf<DiscoverySector, Int>()
        val exploitedTarget = (batchSize * 2 / 3).coerceAtLeast(2)

        for ((q, _) in scored) {
            if (picked.size >= exploitedTarget) break
            val usedInSector = sectorCount[q.sector] ?: 0
            if (usedInSector >= 2) continue
            picked.add(q)
            sectorCount[q.sector] = usedInSector + 1
        }

        val pickedIds = picked.map { it.id }.toSet()
        val farCandidates = pool
            .filter { it.id !in pickedIds && circularDistanceDeg(it.angleDeg, anchor) >= 55f }
            .shuffled()
        for (q in farCandidates) {
            if (picked.size >= batchSize) break
            picked.add(q)
        }
        if (picked.size < batchSize) {
            val remainingIds = picked.map { it.id }.toSet()
            pool.filter { it.id !in remainingIds }.shuffled().take(batchSize - picked.size).forEach {
                picked.add(it)
            }
        }

        synchronized(lock) {
            focusAngleDeg = anchor
            lastUpdatedAt = now
        }
        publishSnapshot(isPassive = false)
        return picked
    }

    /** Updates Ring 3 (Queries) and diffuses a parallel echo into Ring 2 (Sources). */
    fun recordQueryOutcome(
        context: Context?,
        query: DiscoveryQuery,
        candidateHits: Int,
        verifiedFeeds: Int,
        latencyMs: Long
    ) {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        val reward = when {
            verifiedFeeds >= 3 -> 0.96
            verifiedFeeds >= 1 -> (0.72 + verifiedFeeds * 0.08).coerceAtMost(0.92)
            candidateHits >= 3 -> 0.56
            candidateHits > 0 -> 0.40
            else -> 0.08
        }
        val latencyAdjust = when {
            latencyMs in 1..2500 -> 0.05
            latencyMs in 2501..6000 -> 0.0
            else -> -0.05
        }
        val finalReward = (reward + latencyAdjust).coerceIn(0.02, 1.0)
        val isWin = verifiedFeeds > 0

        val prev = queryMemories[query.id] ?: FuzzyQueryMemory(queryId = query.id)
        queryMemories[query.id] = prev.copy(
            attempts = prev.attempts + 1,
            successes = prev.successes + if (isWin) 1 else 0,
            verifiedYield = prev.verifiedYield + verifiedFeeds.coerceAtLeast(0),
            emaReward = if (prev.attempts == 0) finalReward else prev.emaReward * 0.62 + finalReward * 0.38,
            avgLatencyMs = if (latencyMs > 0) prev.avgLatencyMs * 0.6 + latencyMs * 0.4 else prev.avgLatencyMs,
            lastTriedAt = now,
            consecutiveMisses = if (isWin || candidateHits > 0) 0 else prev.consecutiveMisses + 1
        )

        val delta = ((finalReward - 0.38) * 0.40).toFloat()
        diffuseInRing(queryBuckets, query.angleDeg, delta, isWin = isWin, now = now, moveFocus = true, countObservation = true, publish = false)
        diffuseInRing(sourceBuckets, angleForQueryMethod(query.method, query.sector), delta * 0.65f, isWin = isWin, now = now, countObservation = false, publish = false)
        synchronized(lock) { trimMemoriesLocked() }
        publishSnapshot(isPassive = false)
        persistAsync(context)
    }

    /**
     * Full recursive propagation wave across all 4 rings when a proxy or source outcome arrives:
     *   Core (Proxy) -> Algorithms (Protocol/Transport/Core) -> Sources (Domain/Method) -> Queries
     */
    fun recordSourceSignal(
        context: Context?,
        urlOrLabel: String,
        verifiedCount: Int,
        avgLatencyMs: Int = -1,
        sanctionedPassed: Int = -1,
        protocol: String = "",
        transport: String = "",
        fingerprint: String = "",
        remark: String = "",
        queryId: String = ""
    ) {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        val isWin = verifiedCount > 0
        val quality = if (!isWin) {
            -0.16f
        } else {
            val pingBoost = when {
                avgLatencyMs in 1..300 -> 0.14f
                avgLatencyMs in 301..700 -> 0.08f
                avgLatencyMs in 701..1400 -> 0.03f
                else -> 0.0f
            }
            val svcBoost = (sanctionedPassed.coerceAtLeast(0) * 0.025f).coerceAtMost(0.16f)
            (0.16f + pingBoost + svcBoost).coerceAtMost(0.38f)
        }

        // Ring 3: Sources
        val isHttpSource = urlOrLabel.startsWith("http")
        val sourceHost = if (isHttpSource) {
            runCatching { Uri.parse(urlOrLabel).host.orEmpty() }.getOrDefault(urlOrLabel)
        } else {
            ""
        }
        val srcAngle = if (isHttpSource) {
            angleForSourceHost(sourceHost)
        } else {
            DiscoveryQueryCatalog.angleForSourceLabel(urlOrLabel)
        }
        val querySectorAngle = if (isHttpSource) {
            DiscoveryQueryCatalog.angleForDomain(sourceHost)
        } else {
            DiscoveryQueryCatalog.angleForSourceLabel(urlOrLabel)
        }
        diffuseInRing(sourceBuckets, srcAngle, quality, isWin = isWin, now = now, countObservation = true, publish = false)

        // Ring 2: Name Keywords — learn which proxy-name tokens actually work!
        if (remark.isNotBlank()) {
            val tokens = FuzzyKeywordMatcher.extractTokens(remark, maxTokens = 5)
            val kwDelta = if (isWin) quality * 0.85f else -0.10f
            val seenBuckets = mutableSetOf<Int>()
            for (tok in tokens) {
                val prevKw = keywordMemories[tok] ?: FuzzyKeywordMemory(keyword = tok)
                val decayedKw = applyDecay(prevKw.emaHeat, prevKw.lastUpdatedAt, now)
                keywordMemories[tok] = prevKw.copy(
                    attempts = prevKw.attempts + 1,
                    wins = prevKw.wins + if (isWin) 1 else 0,
                    emaHeat = (decayedKw + kwDelta * 0.75f).coerceIn(0.05f, 1.0f),
                    lastUpdatedAt = now
                )
                val bIdx = FuzzyKeywordMatcher.bucketIndexForToken(tok)
                if (seenBuckets.add(bIdx)) {
                    diffuseInRing(
                        ring = keywordBuckets,
                        angleDeg = FuzzyKeywordMatcher.angleForKeyword(tok),
                        delta = kwDelta,
                        isWin = isWin,
                        now = now,
                        countObservation = false,
                        publish = false
                    )
                }
            }
        }

        // Ring 1: Algorithms
        if (protocol.isNotBlank()) {
            val algoAngle = angleForAlgorithm(protocol, transport)
            diffuseInRing(algorithmBuckets, algoAngle, if (isWin) quality * 0.85f else -0.10f, isWin = isWin, now = now, countObservation = false, publish = false)
        }

        // Ring 4: Queries echo (supports both static and evolved queries, using proper sector angle)
        if (queryId.isNotBlank()) {
            findQueryById(queryId)?.let { dq ->
                diffuseInRing(queryBuckets, dq.angleDeg, quality * 0.7f, isWin = isWin, now = now, moveFocus = isWin, countObservation = false, publish = false)
            }
        } else {
            diffuseInRing(queryBuckets, querySectorAngle, quality * 0.35f, isWin = isWin, now = now, moveFocus = isWin, countObservation = false, publish = false)
        }

        // Ring 0: Proxy Core recursive memory (normalized EMA so fast vs slow nodes stay differentiated)
        if (fingerprint.isNotBlank()) {
            val prev = coreProxies[fingerprint] ?: CoreProxyMemory(fingerprint = fingerprint)
            val newScore = if (isWin) {
                val target = (0.55 + quality * 1.15).coerceIn(0.55, 0.99)
                (prev.emaScore * 0.55 + target * 0.45).coerceIn(0.05, 1.0)
            } else {
                (prev.emaScore * 0.65).coerceIn(0.05, 1.0)
            }
            coreProxies[fingerprint] = prev.copy(
                remark = remark.ifBlank { prev.remark },
                protocol = protocol.ifBlank { prev.protocol },
                transport = transport.ifBlank { prev.transport },
                sourceLabel = urlOrLabel.ifBlank { prev.sourceLabel },
                queryId = queryId.ifBlank { prev.queryId },
                emaScore = newScore,
                avgPingMs = if (avgLatencyMs > 0) prev.avgPingMs * 0.55 + avgLatencyMs * 0.45 else prev.avgPingMs,
                successes = prev.successes + if (isWin) 1 else 0,
                misses = if (isWin) 0 else prev.misses + 1,
                lastGoodAt = if (isWin) now else prev.lastGoodAt,
                lastTestedAt = now
            )
            val coreAngle = ((fingerprint.hashCode() and 0x7fffffff) % 360).toFloat()
            diffuseInRing(coreBuckets, coreAngle, if (isWin) quality * 0.9f else -0.18f, isWin = isWin, now = now, countObservation = false, publish = false)
        }

        synchronized(lock) { trimMemoriesLocked() }
        publishSnapshot(isPassive = false)
        persistAsync(context)
    }

    /**
     * Passive reinforcement called ONLY while actively connected to a tunnel.
     * Reinforces all 5 rings inward->outward using live throughput bytes (zero extra network requests).
     */
    fun recordConnectedHealth(
        context: Context?,
        sourceLabel: String,
        protocol: String,
        fingerprint: String = "",
        remark: String = "",
        totalBytesPerSec: Long,
        transport: String = ""
    ) {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        if (now - lastConnectedReinforceAt < 12_000L) return
        lastConnectedReinforceAt = now

        val healthyDelta = when {
            totalBytesPerSec >= 120_000L -> 0.06f
            totalBytesPerSec >= 16_000L -> 0.035f
            totalBytesPerSec >= 1_000L -> 0.015f
            else -> 0.005f
        }
        val effectiveTransport = transport.ifBlank { coreProxies[fingerprint]?.transport.orEmpty() }
        if (fingerprint.isNotBlank()) {
            coreProxies[fingerprint]?.let { prev ->
                coreProxies[fingerprint] = prev.copy(
                    emaScore = (prev.emaScore + healthyDelta * 0.4).coerceAtMost(1.0),
                    lastGoodAt = now
                )
            }
            val coreAngle = ((fingerprint.hashCode() and 0x7fffffff) % 360).toFloat()
            diffuseInRing(coreBuckets, coreAngle, healthyDelta, isWin = healthyDelta >= 0.03f, now = now, isPassive = true, countObservation = false, publish = false)
        }
        if (protocol.isNotBlank()) {
            diffuseInRing(algorithmBuckets, angleForAlgorithm(protocol, effectiveTransport), healthyDelta * 0.8f, isWin = false, now = now, isPassive = true, countObservation = false, publish = false)
        }
        if (remark.isNotBlank()) {
            val seen = mutableSetOf<Int>()
            for (tok in FuzzyKeywordMatcher.extractTokens(remark, maxTokens = 4)) {
                keywordMemories[tok]?.let { prev ->
                    keywordMemories[tok] = prev.copy(
                        emaHeat = (prev.emaHeat + healthyDelta * 0.6f).coerceAtMost(1.0f),
                        lastUpdatedAt = now
                    )
                }
                val bIdx = FuzzyKeywordMatcher.bucketIndexForToken(tok)
                if (seen.add(bIdx)) {
                    diffuseInRing(keywordBuckets, FuzzyKeywordMatcher.angleForKeyword(tok), healthyDelta * 0.7f, isWin = false, now = now, isPassive = true, countObservation = false, publish = false)
                }
            }
        }
        if (sourceLabel.isNotBlank()) {
            val isHttp = sourceLabel.startsWith("http")
            val sHost = if (isHttp) runCatching { Uri.parse(sourceLabel).host.orEmpty() }.getOrDefault(sourceLabel) else ""
            val sAngle = if (isHttp) angleForSourceHost(sHost) else DiscoveryQueryCatalog.angleForSourceLabel(sourceLabel)
            val qAngle = if (isHttp) DiscoveryQueryCatalog.angleForDomain(sHost) else DiscoveryQueryCatalog.angleForSourceLabel(sourceLabel)
            diffuseInRing(sourceBuckets, sAngle, healthyDelta * 0.6f, isWin = false, now = now, isPassive = true, countObservation = false, publish = false)
            diffuseInRing(queryBuckets, qAngle, healthyDelta * 0.35f, isWin = false, now = now, isPassive = true, countObservation = false, publish = false)
        }
        publishSnapshot(isPassive = true)
        persistAsync(context)
    }

    fun reset(context: Context?) {
        synchronized(lock) {
            queryBuckets.indices.forEach { queryBuckets[it] = FuzzyBucketState() }
            sourceBuckets.indices.forEach { sourceBuckets[it] = FuzzyBucketState() }
            keywordBuckets.indices.forEach { keywordBuckets[it] = FuzzyBucketState() }
            algorithmBuckets.indices.forEach { algorithmBuckets[it] = FuzzyBucketState() }
            coreBuckets.indices.forEach { coreBuckets[it] = FuzzyBucketState() }
            queryMemories.clear()
            evolvedQueries.clear()
            keywordMemories.clear()
            coreProxies.clear()
            focusAngleDeg = Random.nextFloat() * 360f
            lastSignalAngleDeg = null
            totalObservations = 0L
            recursiveHits = 0L
            recursiveFallbacks = 0L
            lastEntryMode = "EXPLORE"
            lastUpdatedAt = System.currentTimeMillis()
            lastConnectedReinforceAt = 0L
        }
        publishSnapshot(isPassive = false)
        persistAsync(context)
    }

    private fun diffuseInRing(
        ring: Array<FuzzyBucketState>,
        angleDeg: Float,
        delta: Float,
        isWin: Boolean,
        now: Long,
        moveFocus: Boolean = false,
        isPassive: Boolean = false,
        countObservation: Boolean = true,
        publish: Boolean = true
    ) {
        val norm = normalizeAngle(angleDeg)
        val count = ring.size
        val stepDeg = 360f / count
        val centerIdx = (norm / stepDeg).toInt().coerceIn(0, count - 1)
        val weights = if (count >= 18) {
            listOf(0 to 1.0f, -1 to 0.50f, 1 to 0.50f, -2 to 0.20f, 2 to 0.20f)
        } else {
            listOf(0 to 1.0f, -1 to 0.35f, 1 to 0.35f)
        }

        synchronized(lock) {
            for ((offset, weight) in weights) {
                val idx = ((centerIdx + offset) % count + count) % count
                val prev = ring[idx]
                val decayed = applyDecay(prev.heat, prev.lastUpdatedAt, now)
                val updatedHeat = (decayed + delta * weight).coerceIn(0.04f, 1.0f)
                ring[idx] = prev.copy(
                    heat = updatedHeat,
                    visits = prev.visits + if (offset == 0 && !isPassive) 1 else 0,
                    wins = prev.wins + if (offset == 0 && isWin && !isPassive) 1 else 0,
                    lastUpdatedAt = now
                )
            }
            if (moveFocus && isWin && delta > 0f) {
                val step = shortestSignedAngleDelta(focusAngleDeg, norm) * 0.45f
                focusAngleDeg = normalizeAngle(focusAngleDeg + step)
            }
            if (moveFocus) lastSignalAngleDeg = norm
            if (countObservation) totalObservations++
            lastUpdatedAt = now
        }
        if (publish) publishSnapshot(isPassive = isPassive)
    }

    private fun trimMemoriesLocked() {
        if (queryMemories.size > MAX_QUERY_MEMORIES) {
            val keep = queryMemories.entries
                .sortedByDescending { it.value.lastTriedAt }
                .take(MAX_QUERY_MEMORIES)
                .map { it.key to it.value }
            queryMemories.clear()
            keep.forEach { (k, v) -> queryMemories[k] = v }
        }
        if (keywordMemories.size > MAX_KEYWORD_MEMORIES) {
            val prefsSet = preferredKeywords.toSet()
            val keep = keywordMemories.entries
                .sortedByDescending { (k, v) -> (if (k in prefsSet) 1_000_000_000_000L else 0L) + v.lastUpdatedAt }
                .take(MAX_KEYWORD_MEMORIES)
                .map { it.key to it.value }
            keywordMemories.clear()
            keep.forEach { (k, v) -> keywordMemories[k] = v }
        }
        if (coreProxies.size > MAX_CORE_PROXIES) {
            val keep = coreProxies.entries
                .sortedByDescending { it.value.emaScore * 0.6 + (if (it.value.lastGoodAt > 0L) 0.4 else 0.0) }
                .take(MAX_CORE_PROXIES)
                .map { it.key to it.value }
            coreProxies.clear()
            keep.forEach { (k, v) -> coreProxies[k] = v }
        }
    }

    private fun pickSoftmaxBucketAngle(ring: Array<FuzzyBucketState>, now: Long): Float {
        val count = ring.size
        val stepDeg = 360f / count
        val weights = DoubleArray(count) { idx ->
            val st = ring[idx]
            val h = applyDecay(st.heat, st.lastUpdatedAt, now).toDouble()
            val novelty = if (st.visits == 0) 0.22 else 0.12 / ln(st.visits + 2.5)
            exp((h + novelty) * 3.1)
        }
        val sum = weights.sum().coerceAtLeast(1e-6)
        var pick = Random.nextDouble(sum)
        var chosenIdx = Random.nextInt(count)
        for (i in 0 until count) {
            pick -= weights[i]
            if (pick <= 0.0) {
                chosenIdx = i
                break
            }
        }
        return normalizeAngle(chosenIdx * stepDeg + Random.nextFloat() * stepDeg)
    }

    private fun getRingHeat(ring: Array<FuzzyBucketState>, angleDeg: Float, now: Long): Float {
        val count = ring.size
        val stepDeg = 360f / count
        val idx = (normalizeAngle(angleDeg) / stepDeg).toInt().coerceIn(0, count - 1)
        val st = synchronized(lock) { ring[idx] }
        return applyDecay(st.heat, st.lastUpdatedAt, now)
    }

    private val SS_TOKEN_REGEX = Regex("""\bss(?:\b|-|2022|://)""")

    private fun angleForAlgorithm(protocol: String, transport: String): Float {
        val s = "$protocol $transport".lowercase()
        val idx = when {
            s.contains("reality") -> 0
            s.contains("vless") && (s.contains("ws") || s.contains("websocket")) -> 1
            s.contains("vless") && s.contains("grpc") -> 2
            s.contains("xhttp") || s.contains("splithttp") -> 3
            s.contains("hy2") || s.contains("hysteria") -> 4
            s.contains("tuic") -> 5
            s.contains("trojan") -> 6
            s.contains("vmess") -> 7
            s.contains("shadowsocks") || SS_TOKEN_REGEX.containsMatchIn(s) -> 8
            s.contains("vless") -> 0
            s.contains("sing") -> 9
            s.contains("xray") -> 10
            s.contains("sni") || s.contains("fragment") || s.contains("desync") -> 11
            else -> 0
        }
        return (idx + 0.5f) * (360f / FuzzyRing.ALGORITHMS.bucketCount)
    }

    private fun angleForSourceHost(host: String): Float {
        val d = host.lowercase()
        val idx = when {
            d.contains("raw.githubusercontent.com") -> 1
            d.contains("github.com") -> 0
            d.contains("workers.dev") -> 2
            d.contains("pages.dev") -> 3
            d.contains("vercel") || d.contains("netlify") -> 4
            d.contains("gist.") -> 5
            d.contains("pastebin") || d.contains("rentry") || d.contains("dpaste") -> 6
            d.contains("gitlab") -> 7
            d.contains("codeberg") -> 8
            d.contains("t.me") -> 9
            d.contains("grep.app") -> 10
            d.contains("huggingface") -> 12
            d.contains("github.io") -> 14
            else -> 13
        }
        return (idx + 0.5f) * (360f / FuzzyRing.SOURCES.bucketCount)
    }

    private fun angleForQueryMethod(method: String, sector: DiscoverySector): Float {
        val idx = when (method) {
            "gh_repo" -> 0
            "gh_code" -> 11
            "grep" -> 10
            "tg_web" -> 9
            else -> when (sector) {
                DiscoverySector.GITHUB_RAW_DDG -> 1
                DiscoverySector.EDGE_WORKERS -> 2
                DiscoverySector.GIST_PASTE -> 5
                DiscoverySector.TELEGRAM_WEB -> 9
                DiscoverySector.MULTILINGUAL_WEB -> 16
                else -> 13
            }
        }
        return (idx + 0.5f) * (360f / FuzzyRing.SOURCES.bucketCount)
    }

    private fun applyDecay(heat: Float, lastMs: Long, now: Long): Float {
        if (lastMs <= 0L) return heat
        val hours = ((now - lastMs).coerceAtLeast(0L)) / 3_600_000.0
        if (hours < 1.0) return heat
        val retention = exp(-hours / 72.0).toFloat()
        return 0.42f + (heat - 0.42f) * retention
    }

    private fun publishSnapshot(isPassive: Boolean) {
        val now = System.currentTimeMillis()
        val qHeats: List<Float>
        val qVisits: List<Int>
        val sHeats: List<Float>
        val kHeats: List<Float>
        val aHeats: List<Float>
        val cHeats: List<Float>
        val prefsSnapshot: List<String>
        val exclSnapshot: List<String>
        val topKeywords: List<KeywordHeatSummary>
        val sectorList: List<SectorSummary>
        val summaries: List<RingSummary>
        val detailsMap: Map<FuzzyRing, List<RingDetailItem>>
        val focus: Float
        val lastSig: Float?
        val obs: Long
        val rHits: Long
        val rFall: Long
        val entry: String
        val updated: Long

        synchronized(lock) {
            qHeats = queryBuckets.map { applyDecay(it.heat, it.lastUpdatedAt, now) }
            qVisits = queryBuckets.map { it.visits }
            sHeats = sourceBuckets.map { applyDecay(it.heat, it.lastUpdatedAt, now) }
            kHeats = keywordBuckets.map { applyDecay(it.heat, it.lastUpdatedAt, now) }
            aHeats = algorithmBuckets.map { applyDecay(it.heat, it.lastUpdatedAt, now) }
            cHeats = coreBuckets.map { applyDecay(it.heat, it.lastUpdatedAt, now) }
            prefsSnapshot = preferredKeywords.toList()
            exclSnapshot = excludedKeywords.toList()
            val prefsSet = prefsSnapshot.toSet()
            topKeywords = keywordMemories.values
                .map { mem ->
                    KeywordHeatSummary(
                        keyword = mem.keyword,
                        heat = applyDecay(mem.emaHeat, mem.lastUpdatedAt, now),
                        wins = mem.wins,
                        attempts = mem.attempts,
                        isPinned = mem.keyword in prefsSet
                    )
                }
                .sortedWith(
                    compareByDescending<KeywordHeatSummary> { it.isPinned }
                        .thenByDescending { it.heat }
                        .thenByDescending { it.wins }
                )
                .take(8)
            focus = focusAngleDeg
            lastSig = lastSignalAngleDeg
            obs = totalObservations
            rHits = recursiveHits
            rFall = recursiveFallbacks
            entry = lastEntryMode
            updated = lastUpdatedAt

            sectorList = DiscoverySector.entries.map { sec ->
                val indices = qHeats.indices.filter { i ->
                    val angle = i * 10f + 5f
                    angle >= sec.startAngleDeg && angle < sec.startAngleDeg + sec.spanDeg
                }
                SectorSummary(
                    sector = sec,
                    heat = if (indices.isEmpty()) 0.42f else indices.map { qHeats[it] }.average().toFloat(),
                    visits = indices.sumOf { queryBuckets[it].visits },
                    wins = indices.sumOf { queryBuckets[it].wins }
                )
            }.sortedByDescending { it.heat }

            val bestSrcIdx = sHeats.indices.maxByOrNull { sHeats[it] } ?: 0
            val bestKwIdx = kHeats.indices.maxByOrNull { kHeats[it] } ?: 0
            val bestAlgIdx = aHeats.indices.maxByOrNull { aHeats[it] } ?: 0
            val bestProxy = coreProxies.values.maxByOrNull { it.emaScore }
            val bestKwLabel = prefsSnapshot.firstOrNull()?.uppercase()
                ?: FuzzyKeywordMatcher.BUCKET_LABELS.getOrElse(bestKwIdx) { "US" }

            summaries = listOf(
                RingSummary(
                    ring = FuzzyRing.PROXIES,
                    avgHeat = cHeats.average().toFloat(),
                    peakHeat = cHeats.maxOrNull() ?: 0.42f,
                    visits = coreBuckets.sumOf { it.visits },
                    wins = coreBuckets.sumOf { it.wins },
                    bestLabel = bestProxy?.protocol?.ifBlank { "Core" } ?: "${coreProxies.size}"
                ),
                RingSummary(
                    ring = FuzzyRing.ALGORITHMS,
                    avgHeat = aHeats.average().toFloat(),
                    peakHeat = aHeats.maxOrNull() ?: 0.42f,
                    visits = algorithmBuckets.sumOf { it.visits },
                    wins = algorithmBuckets.sumOf { it.wins },
                    bestLabel = ALGORITHM_LABELS.getOrElse(bestAlgIdx) { "VLESS" }
                ),
                RingSummary(
                    ring = FuzzyRing.KEYWORDS,
                    avgHeat = kHeats.average().toFloat(),
                    peakHeat = kHeats.maxOrNull() ?: 0.42f,
                    visits = keywordBuckets.sumOf { it.visits },
                    wins = keywordBuckets.sumOf { it.wins },
                    bestLabel = if (prefsSnapshot.size > 1) "$bestKwLabel+${prefsSnapshot.size - 1}" else bestKwLabel
                ),
                RingSummary(
                    ring = FuzzyRing.SOURCES,
                    avgHeat = sHeats.average().toFloat(),
                    peakHeat = sHeats.maxOrNull() ?: 0.42f,
                    visits = sourceBuckets.sumOf { it.visits },
                    wins = sourceBuckets.sumOf { it.wins },
                    bestLabel = SOURCE_LABELS.getOrElse(bestSrcIdx) { "GH-Repo" }
                ),
                RingSummary(
                    ring = FuzzyRing.QUERIES,
                    avgHeat = qHeats.average().toFloat(),
                    peakHeat = qHeats.maxOrNull() ?: 0.42f,
                    visits = queryBuckets.sumOf { it.visits },
                    wins = queryBuckets.sumOf { it.wins },
                    bestLabel = sectorList.firstOrNull()?.sector?.shortLabel ?: "GH"
                )
            )

            val proxyDetails = coreProxies.values
                .sortedByDescending { it.emaScore }
                .take(5)
                .map { mem ->
                    RingDetailItem(
                        label = mem.remark.ifBlank { mem.fingerprint.take(10) },
                        meta = "${mem.protocol.ifBlank { "?" }} • ${mem.avgPingMs.toInt()}ms • ${mem.successes}/${mem.successes + mem.misses}",
                        heat = mem.emaScore.toFloat().coerceIn(0f, 1f)
                    )
                }
            val algoDetails = aHeats.indices
                .sortedByDescending { aHeats[it] }
                .take(5)
                .map { idx ->
                    RingDetailItem(
                        label = ALGORITHM_LABELS.getOrElse(idx) { "Algo $idx" },
                        meta = "${algorithmBuckets[idx].wins}/${algorithmBuckets[idx].visits}",
                        heat = aHeats[idx]
                    )
                }
            val sourceDetails = sHeats.indices
                .sortedByDescending { sHeats[it] }
                .take(5)
                .map { idx ->
                    RingDetailItem(
                        label = SOURCE_LABELS.getOrElse(idx) { "Src $idx" },
                        meta = "${sourceBuckets[idx].wins}/${sourceBuckets[idx].visits}",
                        heat = sHeats[idx]
                    )
                }
            val testedQueryDetails = queryMemories.values
                .filter { it.attempts > 0 }
                .sortedByDescending { it.emaReward }
                .take(4)
                .map { mem ->
                    val dq = findQueryById(mem.queryId)
                    val prefix = if (dq?.isEvolved == true) "✦ " else ""
                    val metaTag = if (dq?.isEvolved == true) "g${dq.generation}·${dq.origin.lowercase()}" else (dq?.method ?: "q")
                    RingDetailItem(
                        label = "$prefix${dq?.query?.take(30) ?: mem.queryId}",
                        meta = "$metaTag • ${mem.verifiedYield}/${mem.attempts}",
                        heat = mem.emaReward.toFloat().coerceIn(0f, 1f),
                        isPinned = dq?.isEvolved == true
                    )
                }
            val freshEvolvedDetails = evolvedQueries.values
                .filter { (queryMemories[it.id]?.attempts ?: 0) == 0 }
                .sortedByDescending { it.createdAt }
                .take((6 - testedQueryDetails.size).coerceAtLeast(2))
                .map { eq ->
                    RingDetailItem(
                        label = "✦ ${eq.query.take(30)}",
                        meta = "new·${eq.origin.lowercase()}·g${eq.generation}",
                        heat = 0.62f,
                        isPinned = true
                    )
                }
            val queryDetails = (testedQueryDetails + freshEvolvedDetails)
                .take(6)
                .ifEmpty {
                    sectorList.take(4).map { sec ->
                        RingDetailItem(
                            label = sec.sector.shortLabel,
                            meta = "${sec.wins}/${sec.visits}",
                            heat = sec.heat
                        )
                    }
                }
            detailsMap = mapOf(
                FuzzyRing.PROXIES to proxyDetails,
                FuzzyRing.ALGORITHMS to algoDetails,
                FuzzyRing.SOURCES to sourceDetails,
                FuzzyRing.QUERIES to queryDetails
            )
        }

        val exploredCount: Int
        val evolvedCount: Int
        val coreCount: Int
        synchronized(lock) {
            exploredCount = queryMemories.count { it.value.attempts > 0 }
            evolvedCount = evolvedQueries.size
            coreCount = coreProxies.size
        }

        _snapshot.value = FuzzyCircleSnapshot(
            bucketHeats = qHeats,
            bucketVisits = qVisits,
            queryRingHeats = qHeats,
            sourceRingHeats = sHeats,
            keywordRingHeats = kHeats,
            algorithmRingHeats = aHeats,
            coreRingHeats = cHeats,
            preferredKeywords = prefsSnapshot,
            excludedKeywords = exclSnapshot,
            topLearnedKeywords = topKeywords,
            ringSummaries = summaries,
            ringDetails = detailsMap,
            focusAngleDeg = focus,
            lastSignalAngleDeg = lastSig,
            totalObservations = obs,
            exploredQueryCount = exploredCount,
            evolvedQueryCount = evolvedCount,
            totalCatalogCount = DiscoveryQueryCatalog.totalCount + evolvedCount,
            coreProxyCount = coreCount,
            recursiveHits = rHits,
            recursiveFallbacks = rFall,
            lastEntryMode = entry,
            topSectors = sectorList.take(3),
            isLearningPassively = isPassive,
            lastUpdatedAt = updated
        )
    }

    private fun persistAsync(context: Context?) {
        val ctx = context?.applicationContext ?: return
        runCatching {
            val payload = synchronized(lock) {
                val trimmedQueries = queryMemories.entries
                    .sortedByDescending { it.value.lastTriedAt }
                    .take(MAX_QUERY_MEMORIES)
                    .associate { it.key to it.value }
                val trimmedKeywords = keywordMemories.entries
                    .sortedByDescending { (k, v) -> (if (k in preferredKeywords) 1_000_000_000_000L else 0L) + v.lastUpdatedAt }
                    .take(MAX_KEYWORD_MEMORIES)
                    .associate { it.key to it.value }
                val trimmedProxies = coreProxies.entries
                    .sortedByDescending { it.value.emaScore * 0.6 + (if (it.value.lastGoodAt > 0L) 0.4 else 0.0) }
                    .take(MAX_CORE_PROXIES)
                    .associate { it.key to it.value }
                FuzzyCirclePersisted(
                    queryBuckets = queryBuckets.toList(),
                    sourceBuckets = sourceBuckets.toList(),
                    keywordBuckets = keywordBuckets.toList(),
                    algorithmBuckets = algorithmBuckets.toList(),
                    coreBuckets = coreBuckets.toList(),
                    queryMemories = trimmedQueries,
                    evolvedQueries = evolvedQueries.toMap(),
                    keywordMemories = trimmedKeywords,
                    preferredKeywords = preferredKeywords.toList(),
                    excludedKeywords = excludedKeywords.toList(),
                    coreProxies = trimmedProxies,
                    focusAngleDeg = focusAngleDeg,
                    totalObservations = totalObservations,
                    recursiveHits = recursiveHits,
                    recursiveFallbacks = recursiveFallbacks,
                    lastUpdatedAt = lastUpdatedAt,
                    lastConnectedReinforceAt = lastConnectedReinforceAt
                )
            }
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STATE, json.encodeToString(payload))
                .apply()
        }
    }

    private fun normalizeAngle(angle: Float): Float = ((angle % 360f) + 360f) % 360f

    private fun circularDistanceDeg(a: Float, b: Float): Float {
        val diff = abs(normalizeAngle(a) - normalizeAngle(b))
        return min(diff, 360f - diff)
    }

    private fun shortestSignedAngleDelta(fromDeg: Float, toDeg: Float): Float {
        val raw = ((toDeg - fromDeg + 540f) % 360f) - 180f
        return if (raw < -180f) raw + 360f else raw
    }
}
