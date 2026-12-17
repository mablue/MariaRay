package com.mariaray.shared.engine

import com.mariaray.shared.model.ProxySortConfig
import com.mariaray.shared.model.ProxySortFactor
import com.mariaray.shared.model.ProxySortMode
import com.mariaray.shared.model.SanctionedService
import com.mariaray.shared.model.ServiceStatus
import com.mariaray.shared.model.TwoFactorCombineMethod
import com.mariaray.shared.model.VerifiedProxyRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.max

object ProxySorter {
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseServiceMap(jsonText: String): Map<SanctionedService, ServiceStatus> {
        if (jsonText.isBlank() || jsonText == "{}") return emptyMap()
        return runCatching {
            val obj = jsonParser.parseToJsonElement(jsonText).jsonObject
            val map = mutableMapOf<SanctionedService, ServiceStatus>()
            obj.forEach { (k, v) ->
                val svc = SanctionedService.entries.firstOrNull { it.id == k } ?: return@forEach
                val st = runCatching { ServiceStatus.valueOf(v.jsonPrimitive.contentOrNull.orEmpty()) }.getOrNull()
                    ?: ServiceStatus.UNKNOWN
                map[svc] = st
            }
            map
        }.getOrDefault(emptyMap())
    }

    fun sort(
        nodes: List<VerifiedProxyRecord>,
        config: ProxySortConfig,
        requiredServices: Set<String> = emptySet()
    ): List<VerifiedProxyRecord> {
        if (nodes.size <= 1) return nodes

        val unlockedCounts = HashMap<String, Int>(nodes.size)
        val requiredCounts = HashMap<String, Int>(nodes.size)
        nodes.forEach { n ->
            val svcMap = parseServiceMap(n.unlockedServicesJson)
            var u = 0
            var req = 0
            svcMap.forEach { (svc, st) ->
                if (st == ServiceStatus.ACCESSIBLE) {
                    u++
                    if (svc.id in requiredServices) req++
                }
            }
            unlockedCounts[n.fingerprint] = u
            requiredCounts[n.fingerprint] = req
        }

        val sorted = when (config.mode) {
            ProxySortMode.SMART -> nodes.sortedWith(
                compareByDescending<VerifiedProxyRecord> { it.isVerified }
                    .thenByDescending { requiredCounts[it.fingerprint] ?: 0 }
                    .thenByDescending { unlockedCounts[it.fingerprint] ?: 0 }
                    .thenByDescending { it.speedKbps }
                    .thenBy { effectivePingAsc(it) }
                    .thenByDescending { it.lastTestedAt }
            )
            ProxySortMode.PING -> nodes.sortedWith(
                singleFactorComparator(ProxySortFactor.PING, config.descending, unlockedCounts)
                    .thenByDescending { it.speedKbps }
            )
            ProxySortMode.SPEED -> nodes.sortedWith(
                singleFactorComparator(ProxySortFactor.SPEED, config.descending, unlockedCounts)
                    .thenBy { effectivePingAsc(it) }
            )
            ProxySortMode.UNLOCKED_APPS -> nodes.sortedWith(
                singleFactorComparator(ProxySortFactor.UNLOCKED_APPS, config.descending, unlockedCounts)
                    .thenByDescending { it.speedKbps }
            )
            ProxySortMode.RECENT -> nodes.sortedWith(
                singleFactorComparator(ProxySortFactor.RECENT, config.descending, unlockedCounts)
                    .thenByDescending { it.speedKbps }
            )
            ProxySortMode.TWO_FACTOR -> sortTwoFactor(nodes, config, unlockedCounts)
        }

        return if (config.pinFavorites) {
            val (favs, rest) = sorted.partition { it.isFavorite }
            favs + rest
        } else sorted
    }

    private fun sortTwoFactor(
        nodes: List<VerifiedProxyRecord>,
        config: ProxySortConfig,
        unlockedCounts: Map<String, Int>
    ): List<VerifiedProxyRecord> {
        val f1 = config.primaryFactor
        val f2 = config.secondaryFactor
        if (f1 == f2) return nodes.sortedWith(singleFactorComparator(f1, config.descending, unlockedCounts))

        return when (config.combineMethod) {
            TwoFactorCombineMethod.WEIGHTED_SCORE -> {
                val stats = FactorStats.from(nodes, unlockedCounts)
                nodes.sortedWith(
                    compareByDescending<VerifiedProxyRecord> { it.isVerified }
                        .thenByDescending {
                            val s1 = normalizedScore(it, f1, config.descending, unlockedCounts, stats)
                            val s2 = normalizedScore(it, f2, config.descending, unlockedCounts, stats)
                            0.65 * s1 + 0.35 * s2
                        }
                )
            }
            TwoFactorCombineMethod.TIERED_TIE_BREAK -> {
                nodes.sortedWith(
                    compareByDescending<VerifiedProxyRecord> { it.isVerified }
                        .thenByDescending { tieredBucket(it, f1, config.descending, unlockedCounts) }
                        .then(singleFactorComparator(f2, config.descending, unlockedCounts))
                        .then(singleFactorComparator(f1, config.descending, unlockedCounts))
                )
            }
        }
    }

    private fun singleFactorComparator(
        factor: ProxySortFactor,
        descending: Boolean,
        unlockedCounts: Map<String, Int>
    ): Comparator<VerifiedProxyRecord> = when (factor) {
        ProxySortFactor.PING -> compareByDescending<VerifiedProxyRecord> { it.isVerified }
            .thenByDescending { it.pingMs > 0 }
            .thenBy { if (descending) -effectivePingDesc(it) else effectivePingAsc(it) }
        ProxySortFactor.SPEED -> compareByDescending<VerifiedProxyRecord> { it.isVerified }
            .thenBy { if (descending) it.speedKbps else -it.speedKbps }
        ProxySortFactor.UNLOCKED_APPS -> compareByDescending<VerifiedProxyRecord> { it.isVerified }
            .thenBy {
                val count = unlockedCounts[it.fingerprint] ?: 0
                if (descending) count else -count
            }
        ProxySortFactor.RECENT -> compareByDescending<VerifiedProxyRecord> { it.isVerified }
            .thenBy { if (descending) it.lastTestedAt else -it.lastTestedAt }
    }

    private data class FactorStats(
        val minPing: Double, val maxPing: Double,
        val maxSpeed: Double, val maxApps: Double,
        val minRecent: Double, val maxRecent: Double
    ) {
        companion object {
            fun from(nodes: List<VerifiedProxyRecord>, unlockedCounts: Map<String, Int>): FactorStats {
                val pings = nodes.mapNotNull { it.pingMs.takeIf { p -> p > 0 }?.toDouble() }
                val minP = pings.minOrNull() ?: 50.0
                val maxP = max(pings.maxOrNull() ?: 1000.0, minP + 1.0)
                val maxS = max(nodes.maxOfOrNull { it.speedKbps } ?: 1000.0, 1.0)
                val maxA = max((unlockedCounts.values.maxOrNull() ?: 1).toDouble(), 1.0)
                val recents = nodes.mapNotNull { it.lastTestedAt.takeIf { t -> t > 0L }?.toDouble() }
                val minR = recents.minOrNull() ?: 0.0
                val maxR = max(recents.maxOrNull() ?: 1.0, minR + 1.0)
                return FactorStats(minP, maxP, maxS, maxA, minR, maxR)
            }
        }
    }

    private fun normalizedScore(
        node: VerifiedProxyRecord,
        factor: ProxySortFactor,
        descending: Boolean,
        unlockedCounts: Map<String, Int>,
        stats: FactorStats
    ): Double {
        val rawBestFirst = when (factor) {
            ProxySortFactor.PING -> {
                if (node.pingMs <= 0) 0.0
                else 1.0 - ((node.pingMs.toDouble() - stats.minPing) / (stats.maxPing - stats.minPing)).coerceIn(0.0, 1.0)
            }
            ProxySortFactor.SPEED -> (node.speedKbps / stats.maxSpeed).coerceIn(0.0, 1.0)
            ProxySortFactor.UNLOCKED_APPS -> ((unlockedCounts[node.fingerprint] ?: 0).toDouble() / stats.maxApps).coerceIn(0.0, 1.0)
            ProxySortFactor.RECENT -> {
                if (node.lastTestedAt <= 0L) 0.0
                else ((node.lastTestedAt.toDouble() - stats.minRecent) / (stats.maxRecent - stats.minRecent)).coerceIn(0.0, 1.0)
            }
        }
        return if (descending) 1.0 - rawBestFirst else rawBestFirst
    }

    private fun tieredBucket(
        node: VerifiedProxyRecord,
        factor: ProxySortFactor,
        descending: Boolean,
        unlockedCounts: Map<String, Int>
    ): Int {
        val base = when (factor) {
            ProxySortFactor.PING -> when {
                node.pingMs <= 0 -> 0
                node.pingMs <= 120 -> 4
                node.pingMs <= 260 -> 3
                node.pingMs <= 500 -> 2
                else -> 1
            }
            ProxySortFactor.SPEED -> when {
                node.speedKbps >= 8000.0 -> 4
                node.speedKbps >= 2500.0 -> 3
                node.speedKbps >= 600.0 -> 2
                node.speedKbps > 0.0 -> 1
                else -> 0
            }
            ProxySortFactor.UNLOCKED_APPS -> (unlockedCounts[node.fingerprint] ?: 0).coerceAtMost(10)
            ProxySortFactor.RECENT -> if (node.lastTestedAt > 0L) 1 else 0
        }
        return if (descending) -base else base
    }

    private fun effectivePingAsc(node: VerifiedProxyRecord): Int =
        if (node.pingMs > 0) node.pingMs else Int.MAX_VALUE / 2

    private fun effectivePingDesc(node: VerifiedProxyRecord): Int =
        if (node.pingMs > 0) node.pingMs else -1
}
