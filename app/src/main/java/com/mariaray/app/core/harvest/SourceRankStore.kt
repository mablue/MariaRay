package com.mariaray.app.core.harvest

import android.content.Context
import android.net.Uri
import com.mariaray.app.SubFetcher
import com.mariaray.app.data.local.SubscriptionSourceEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln
import kotlin.math.min
import kotlin.random.Random

@Serializable
data class SourcePerformanceRecord(
    val key: String,
    val domain: String = "",
    val lastLabel: String = "",
    val attempts: Int = 0,
    val successes: Int = 0,
    val verifiedYield: Int = 0,
    val totalLatencyMs: Long = 0L,
    val latencySamples: Int = 0,
    val totalSanctionedPassed: Int = 0,
    val sanctionedSamples: Int = 0,
    val consecutiveFailures: Int = 0,
    val lastSuccessAt: Long = 0L,
    val lastFailureAt: Long = 0L
) {
    val successRate: Double
        get() = if (attempts <= 0) 0.5 else successes.toDouble() / attempts.toDouble()

    val avgLatencyMs: Double
        get() = if (latencySamples <= 0) 900.0 else totalLatencyMs.toDouble() / latencySamples.toDouble()

    val avgSanctionedPassed: Double
        get() = if (sanctionedSamples <= 0) 0.0 else totalSanctionedPassed.toDouble() / sanctionedSamples.toDouble()
}

/**
 * Persists lightweight historical performance rankings for subscription URLs and domains.
 * Balances exploitation of consistently strong feeds with light exploration of newer ones.
 */
object SourceRankStore {
    private const val PREFS_NAME = "mariaray_source_ranks"
    private const val KEY_URL_RECORDS = "url_records_v1"
    private const val KEY_DOMAIN_RECORDS = "domain_records_v1"
    private const val MAX_RECORDS = 180

    private val json = Json { ignoreUnknownKeys = true }
    private val urlCache = ConcurrentHashMap<String, SourcePerformanceRecord>()
    private val domainCache = ConcurrentHashMap<String, SourcePerformanceRecord>()
    private val labelToKey = ConcurrentHashMap<String, String>()

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context?) {
        if (loaded || context == null) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val rawUrls = prefs.getString(KEY_URL_RECORDS, null)
                if (!rawUrls.isNullOrBlank()) {
                    json.decodeFromString<Map<String, SourcePerformanceRecord>>(rawUrls)
                        .forEach { (k, v) ->
                            urlCache[k] = v
                            if (v.lastLabel.isNotBlank()) labelToKey[v.lastLabel] = k
                        }
                }
                val rawDomains = prefs.getString(KEY_DOMAIN_RECORDS, null)
                if (!rawDomains.isNullOrBlank()) {
                    json.decodeFromString<Map<String, SourcePerformanceRecord>>(rawDomains)
                        .forEach { (k, v) -> domainCache[k] = v }
                }
            }
            loaded = true
        }
    }

    fun registerSourceLabel(url: String, label: String) {
        if (label.isBlank() || url.isBlank()) return
        labelToKey[label] = canonicalKey(url)
    }

    fun recordOutcome(
        context: Context?,
        url: String,
        label: String = "",
        verifiedCount: Int,
        avgLatencyMs: Int = -1,
        sanctionedPassed: Int = -1
    ) {
        ensureLoaded(context)
        val key = canonicalKey(url)
        if (key.isBlank()) return
        val domain = extractDomain(url)
        if (label.isNotBlank()) labelToKey[label] = key
        val now = System.currentTimeMillis()
        val isSuccess = verifiedCount > 0

        urlCache[key] = updateRecord(
            existing = urlCache[key],
            key = key,
            domain = domain,
            label = label,
            isSuccess = isSuccess,
            verifiedCount = verifiedCount,
            latencyMs = avgLatencyMs,
            sanctionedPassed = sanctionedPassed,
            now = now
        )
        if (domain.isNotBlank()) {
            domainCache[domain] = updateRecord(
                existing = domainCache[domain],
                key = domain,
                domain = domain,
                label = domain,
                isSuccess = isSuccess,
                verifiedCount = verifiedCount,
                latencyMs = avgLatencyMs,
                sanctionedPassed = sanctionedPassed,
                now = now
            )
        }
        persistAsync(context)
    }

    fun recordOutcomeByLabel(
        context: Context?,
        label: String,
        verifiedCount: Int,
        avgLatencyMs: Int = -1,
        sanctionedPassed: Int = -1
    ) {
        ensureLoaded(context)
        val mapped = labelToKey[label] ?: if (label.startsWith("http")) canonicalKey(label) else return
        recordOutcome(
            context = context,
            url = mapped,
            label = label,
            verifiedCount = verifiedCount,
            avgLatencyMs = avgLatencyMs,
            sanctionedPassed = sanctionedPassed
        )
    }

    fun scoreForUrl(url: String, withExplorationJitter: Boolean = true): Double {
        val key = canonicalKey(url)
        val domain = extractDomain(url)
        val uRec = urlCache[key]
        val dRec = if (domain.isNotBlank()) domainCache[domain] else null
        val now = System.currentTimeMillis()

        val urlScore = if (uRec != null && uRec.attempts > 0) computeScore(uRec, now) else 42.0
        val domainScore = if (dRec != null && dRec.attempts > 0) computeScore(dRec, now) else 40.0

        val base = if (uRec != null && uRec.attempts > 0) {
            urlScore * 0.72 + domainScore * 0.28
        } else {
            // Untried URLs inherit some domain reputation plus small exploration bump
            domainScore * 0.65 + 20.0
        }

        val domainHintBonus = when {
            domain.endsWith(".workers.dev") || domain.endsWith(".pages.dev") -> 6.0
            domain.contains("raw.githubusercontent.com") -> 5.0
            domain.contains("github.com") -> 3.0
            else -> 0.0
        }

        val jitter = if (withExplorationJitter) Random.nextDouble(-4.0, 7.5) else 0.0
        return base + domainHintBonus + jitter
    }

    fun rankSources(
        context: Context?,
        sources: List<SubscriptionSourceEntity>,
        withExplorationJitter: Boolean = true
    ): List<SubscriptionSourceEntity> {
        ensureLoaded(context)
        if (sources.size <= 1) return sources
        return sources.sortedByDescending { src ->
            labelToKey[src.title] = canonicalKey(src.url)
            scoreForUrl(src.url, withExplorationJitter = withExplorationJitter)
        }
    }

    /**
     * Returns an ordered probe plan: top historically-strong sources first,
     * plus at most one exploratory feed mixed in so the engine still learns new winners.
     */
    fun buildSmartProbeOrder(
        context: Context?,
        sources: List<SubscriptionSourceEntity>,
        maxSources: Int = 6
    ): List<SubscriptionSourceEntity> {
        ensureLoaded(context)
        if (sources.isEmpty()) return emptyList()
        val ranked = rankSources(context, sources, withExplorationJitter = true)
        if (ranked.size <= maxSources) return ranked

        val exploit = ranked.take((maxSources - 1).coerceAtLeast(1)).toMutableList()
        val remainder = ranked.drop(exploit.size)
        val untried = remainder.filter { (urlCache[canonicalKey(it.url)]?.attempts ?: 0) == 0 }
        val explorePick = if (untried.isNotEmpty()) {
            untried.random()
        } else {
            remainder.shuffled().firstOrNull()
        }
        if (explorePick != null) exploit.add(explorePick)
        return exploit
    }

    fun getRecord(context: Context?, url: String): SourcePerformanceRecord? {
        ensureLoaded(context)
        return urlCache[canonicalKey(url)]
    }

    private fun computeScore(rec: SourcePerformanceRecord, now: Long): Double {
        // Smoothed success rate (Laplace prior so 1/1 doesn't dominate 18/20)
        val smoothedSuccess = (rec.successes + 1.0) / (rec.attempts + 2.0)
        val yieldBonus = min(22.0, ln((rec.verifiedYield + 1).toDouble()) * 5.2)
        val sanctionedBonus = min(24.0, rec.avgSanctionedPassed * 2.2)
        val latencyBonus = when {
            rec.latencySamples == 0 -> 4.0
            rec.avgLatencyMs <= 250 -> 14.0
            rec.avgLatencyMs <= 500 -> 10.0
            rec.avgLatencyMs <= 900 -> 6.0
            rec.avgLatencyMs <= 1500 -> 2.0
            else -> -4.0
        }
        val hoursSinceSuccess = if (rec.lastSuccessAt > 0L) {
            ((now - rec.lastSuccessAt).coerceAtLeast(0L)) / 3_600_000.0
        } else 999.0
        val recencyBonus = when {
            hoursSinceSuccess <= 6 -> 10.0
            hoursSinceSuccess <= 24 -> 6.0
            hoursSinceSuccess <= 72 -> 2.0
            else -> -3.0
        }
        val failurePenalty = min(30.0, rec.consecutiveFailures * 7.5)

        return (smoothedSuccess * 40.0) + yieldBonus + sanctionedBonus + latencyBonus + recencyBonus - failurePenalty
    }

    private fun updateRecord(
        existing: SourcePerformanceRecord?,
        key: String,
        domain: String,
        label: String,
        isSuccess: Boolean,
        verifiedCount: Int,
        latencyMs: Int,
        sanctionedPassed: Int,
        now: Long
    ): SourcePerformanceRecord {
        val base = existing ?: SourcePerformanceRecord(key = key, domain = domain, lastLabel = label)
        val addLat = if (latencyMs > 0) latencyMs.toLong() else 0L
        val addLatSample = if (latencyMs > 0) 1 else 0
        val addSanc = if (sanctionedPassed >= 0) sanctionedPassed else 0
        val addSancSample = if (sanctionedPassed >= 0) 1 else 0
        return base.copy(
            domain = domain.ifBlank { base.domain },
            lastLabel = label.ifBlank { base.lastLabel },
            attempts = base.attempts + 1,
            successes = base.successes + if (isSuccess) 1 else 0,
            verifiedYield = base.verifiedYield + verifiedCount.coerceAtLeast(0),
            totalLatencyMs = base.totalLatencyMs + addLat,
            latencySamples = base.latencySamples + addLatSample,
            totalSanctionedPassed = base.totalSanctionedPassed + addSanc,
            sanctionedSamples = base.sanctionedSamples + addSancSample,
            consecutiveFailures = if (isSuccess) 0 else base.consecutiveFailures + 1,
            lastSuccessAt = if (isSuccess) now else base.lastSuccessAt,
            lastFailureAt = if (isSuccess) base.lastFailureAt else now
        )
    }

    private fun canonicalKey(url: String): String {
        val normalized = runCatching { SubFetcher.canonicalDedupeKey(url.trim()) }.getOrDefault(url.trim().lowercase())
        return normalized.take(220)
    }

    private fun extractDomain(url: String): String = runCatching {
        Uri.parse(url.trim()).host?.lowercase().orEmpty()
    }.getOrDefault("")

    private fun persistAsync(context: Context?) {
        val ctx = context?.applicationContext ?: return
        runCatching {
            val trimmedUrls = urlCache.entries
                .sortedByDescending { maxOf(it.value.lastSuccessAt, it.value.lastFailureAt) }
                .take(MAX_RECORDS)
                .associate { it.key to it.value }
            val trimmedDomains = domainCache.entries
                .sortedByDescending { maxOf(it.value.lastSuccessAt, it.value.lastFailureAt) }
                .take(MAX_RECORDS)
                .associate { it.key to it.value }
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_URL_RECORDS, json.encodeToString(trimmedUrls))
                .putString(KEY_DOMAIN_RECORDS, json.encodeToString(trimmedDomains))
                .apply()
        }
    }
}
