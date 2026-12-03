package com.mariaray.app.core.engine

import com.mariaray.app.data.local.ProxyNodeEntity
import com.mariaray.app.data.model.ProxySortConfig
import com.mariaray.app.data.model.ProxySortFactor
import com.mariaray.app.data.model.ProxySortMode
import com.mariaray.app.data.model.SanctionedService
import com.mariaray.app.data.model.ServiceStatus
import com.mariaray.app.data.model.TwoFactorCombineMethod
import kotlin.math.max

object ProxySorter {

    fun formatButtonLabel(config: ProxySortConfig): String = when (config.mode) {
        ProxySortMode.SMART -> "Smart"
        ProxySortMode.PING -> if (config.descending) "Ping ↓" else "Ping ↑"
        ProxySortMode.SPEED -> if (config.descending) "Speed ↑" else "Speed ↓"
        ProxySortMode.UNLOCKED_APPS -> if (config.descending) "Apps ↑" else "Apps ↓"
        ProxySortMode.RECENT -> if (config.descending) "Oldest" else "Recent"
        ProxySortMode.TWO_FACTOR -> "${config.primaryFactor.shortLabel}+${config.secondaryFactor.shortLabel}"
    }

    fun sort(
        nodes: List<ProxyNodeEntity>,
        config: ProxySortConfig,
        serviceMaps: Map<String, Map<SanctionedService, ServiceStatus>>,
        requiredServices: Set<String> = emptySet()
    ): List<ProxyNodeEntity> {
        if (nodes.size <= 1) return nodes

        val unlockedCounts = HashMap<String, Int>(nodes.size)
        val requiredCounts = HashMap<String, Int>(nodes.size)
        nodes.forEach { n ->
            val svcMap = serviceMaps[n.fingerprint].orEmpty()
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
                compareByDescending<ProxyNodeEntity> { it.isVerified }
                    .thenByDescending { requiredCounts[it.fingerprint] ?: 0 }
                    .thenByDescending { unlockedCounts[it.fingerprint] ?: 0 }
                    .thenByDescending { it.speedKbps }
                    .thenBy { effectivePingAsc(it) }
                    .thenByDescending { it.lastTestedAt }
            )
            ProxySortMode.PING -> nodes.sortedWith(
                singleFactorComparator(ProxySortFactor.PING, config.descending, unlockedCounts)
                    .thenByDescending { it.speedKbps }
                    .thenByDescending { unlockedCounts[it.fingerprint] ?: 0 }
            )
            ProxySortMode.SPEED -> nodes.sortedWith(
                singleFactorComparator(ProxySortFactor.SPEED, config.descending, unlockedCounts)
                    .thenBy { effectivePingAsc(it) }
                    .thenByDescending { unlockedCounts[it.fingerprint] ?: 0 }
            )
            ProxySortMode.UNLOCKED_APPS -> nodes.sortedWith(
                singleFactorComparator(ProxySortFactor.UNLOCKED_APPS, config.descending, unlockedCounts)
                    .thenByDescending { it.speedKbps }
                    .thenBy { effectivePingAsc(it) }
            )
            ProxySortMode.RECENT -> nodes.sortedWith(
                singleFactorComparator(ProxySortFactor.RECENT, config.descending, unlockedCounts)
                    .thenByDescending { it.speedKbps }
                    .thenBy { effectivePingAsc(it) }
            )
            ProxySortMode.TWO_FACTOR -> sortTwoFactor(nodes, config, unlockedCounts)
        }

        return if (config.pinFavorites) {
            val (favs, rest) = sorted.partition { it.isFavorite }
            favs + rest
        } else {
            sorted
        }
    }

    private fun sortTwoFactor(
        nodes: List<ProxyNodeEntity>,
        config: ProxySortConfig,
        unlockedCounts: Map<String, Int>
    ): List<ProxyNodeEntity> {
        val f1 = config.primaryFactor
        val f2 = config.secondaryFactor
        if (f1 == f2) {
            return nodes.sortedWith(singleFactorComparator(f1, config.descending, unlockedCounts))
        }

        return when (config.combineMethod) {
            TwoFactorCombineMethod.WEIGHTED_SCORE -> {
                val stats = FactorStats.from(nodes, unlockedCounts)
                val scores = HashMap<String, Double>(nodes.size)
                nodes.forEach { n ->
                    val s1 = factorQualityScore(n, f1, stats, unlockedCounts)
                    val s2 = factorQualityScore(n, f2, stats, unlockedCounts)
                    scores[n.fingerprint] = 0.65 * s1 + 0.35 * s2
                }
                val base = compareByDescending<ProxyNodeEntity> { scores[it.fingerprint] ?: 0.0 }
                    .thenComparing(singleFactorComparator(f1, descending = false, unlockedCounts))
                    .thenComparing(singleFactorComparator(f2, descending = false, unlockedCounts))
                if (config.descending) {
                    nodes.sortedWith(
                        compareBy<ProxyNodeEntity> { scores[it.fingerprint] ?: 0.0 }
                            .thenComparing(singleFactorComparator(f1, descending = true, unlockedCounts))
                    )
                } else {
                    nodes.sortedWith(base)
                }
            }
            TwoFactorCombineMethod.TIERED_TIE_BREAK -> {
                val cmp = compareByDescending<ProxyNodeEntity> {
                    val bucket = factorBucketQuality(it, f1, unlockedCounts)
                    if (config.descending) -bucket else bucket
                }
                    .thenComparing(singleFactorComparator(f2, config.descending, unlockedCounts))
                    .thenComparing(singleFactorComparator(f1, config.descending, unlockedCounts))
                    .thenBy { effectivePingAsc(it) }
                nodes.sortedWith(cmp)
            }
        }
    }

    private fun singleFactorComparator(
        factor: ProxySortFactor,
        descending: Boolean,
        unlockedCounts: Map<String, Int>
    ): Comparator<ProxyNodeEntity> = when (factor) {
        ProxySortFactor.PING -> Comparator { a, b ->
            val aValid = a.pingMs > 0
            val bValid = b.pingMs > 0
            when {
                aValid != bValid -> if (aValid) -1 else 1 // Always keep dead/untested pings at bottom
                !aValid -> 0
                else -> if (descending) b.pingMs.compareTo(a.pingMs) else a.pingMs.compareTo(b.pingMs)
            }
        }
        ProxySortFactor.SPEED -> Comparator { a, b ->
            val aValid = a.speedKbps > 0.0
            val bValid = b.speedKbps > 0.0
            when {
                aValid != bValid -> if (aValid) -1 else 1
                !aValid -> 0
                else -> if (descending) a.speedKbps.compareTo(b.speedKbps) else b.speedKbps.compareTo(a.speedKbps)
            }
        }
        ProxySortFactor.UNLOCKED_APPS -> Comparator { a, b ->
            val ca = unlockedCounts[a.fingerprint] ?: 0
            val cb = unlockedCounts[b.fingerprint] ?: 0
            if (descending) ca.compareTo(cb) else cb.compareTo(ca)
        }
        ProxySortFactor.RECENT -> Comparator { a, b ->
            val aValid = a.lastTestedAt > 0L
            val bValid = b.lastTestedAt > 0L
            when {
                aValid != bValid -> if (aValid) -1 else 1
                !aValid -> 0
                else -> if (descending) a.lastTestedAt.compareTo(b.lastTestedAt) else b.lastTestedAt.compareTo(a.lastTestedAt)
            }
        }
    }

    /**
     * Higher is better (always). Dead/untested items get a low negative tier so they sink cleanly.
     */
    private fun factorBucketQuality(
        node: ProxyNodeEntity,
        factor: ProxySortFactor,
        unlockedCounts: Map<String, Int>
    ): Int = when (factor) {
        ProxySortFactor.PING -> if (node.pingMs <= 0) -10000 else -(node.pingMs / 50)
        ProxySortFactor.SPEED -> if (node.speedKbps <= 0.0) -1 else (node.speedKbps / 250.0).toInt()
        ProxySortFactor.UNLOCKED_APPS -> unlockedCounts[node.fingerprint] ?: 0
        ProxySortFactor.RECENT -> if (node.lastTestedAt <= 0L) -1 else (node.lastTestedAt / 60_000L).toInt()
    }

    /**
     * Normalized 0.0 .. 1.0 quality score (higher is better).
     * Measured/active entries start at >= 0.15 so any healthy node beats an untested/dead one (0.0).
     */
    private fun factorQualityScore(
        node: ProxyNodeEntity,
        factor: ProxySortFactor,
        stats: FactorStats,
        unlockedCounts: Map<String, Int>
    ): Double = when (factor) {
        ProxySortFactor.PING -> {
            if (node.pingMs <= 0) 0.0
            else {
                val span = max(1.0, (stats.maxPing - stats.minPing).toDouble())
                val norm = 1.0 - ((node.pingMs - stats.minPing).toDouble() / span).coerceIn(0.0, 1.0)
                0.15 + 0.85 * norm
            }
        }
        ProxySortFactor.SPEED -> {
            if (node.speedKbps <= 0.0) 0.0
            else {
                val span = max(1.0, stats.maxSpeed - stats.minSpeed)
                val norm = ((node.speedKbps - stats.minSpeed) / span).coerceIn(0.0, 1.0)
                0.15 + 0.85 * norm
            }
        }
        ProxySortFactor.UNLOCKED_APPS -> {
            val c = unlockedCounts[node.fingerprint] ?: 0
            if (c <= 0 || stats.maxApps <= 0) 0.0
            else 0.15 + 0.85 * (c.toDouble() / stats.maxApps.toDouble()).coerceIn(0.0, 1.0)
        }
        ProxySortFactor.RECENT -> {
            if (node.lastTestedAt <= 0L) 0.0
            else {
                val span = max(1.0, (stats.maxTs - stats.minTs).toDouble())
                val norm = ((node.lastTestedAt - stats.minTs).toDouble() / span).coerceIn(0.0, 1.0)
                0.15 + 0.85 * norm
            }
        }
    }

    private fun effectivePingAsc(node: ProxyNodeEntity): Int =
        if (node.pingMs > 0) node.pingMs else Int.MAX_VALUE

    private data class FactorStats(
        val minPing: Int,
        val maxPing: Int,
        val minSpeed: Double,
        val maxSpeed: Double,
        val maxApps: Int,
        val minTs: Long,
        val maxTs: Long
    ) {
        companion object {
            fun from(nodes: List<ProxyNodeEntity>, unlockedCounts: Map<String, Int>): FactorStats {
                val validPings = nodes.mapNotNull { it.pingMs.takeIf { p -> p > 0 } }.sorted()
                val minPing = validPings.firstOrNull() ?: 1
                // Clamp P90 max ping so one 4000ms node doesn't flatten 40..300ms differences
                val maxPing = if (validPings.isNotEmpty()) {
                    validPings[((validPings.size - 1) * 9) / 10].coerceAtLeast(minPing + 1)
                } else 1000

                val validSpeeds = nodes.mapNotNull { it.speedKbps.takeIf { s -> s > 0.0 } }.sorted()
                val minSpeed = validSpeeds.firstOrNull() ?: 0.0
                val maxSpeed = if (validSpeeds.isNotEmpty()) {
                    validSpeeds[((validSpeeds.size - 1) * 9) / 10].coerceAtLeast(minSpeed + 1.0)
                } else 1000.0

                val maxApps = nodes.maxOfOrNull { unlockedCounts[it.fingerprint] ?: 0 } ?: 1
                val validTs = nodes.mapNotNull { it.lastTestedAt.takeIf { t -> t > 0L } }
                val minTs = validTs.minOrNull() ?: 0L
                val maxTs = validTs.maxOrNull() ?: 1L
                return FactorStats(minPing, maxPing, minSpeed, maxSpeed, maxApps, minTs, maxTs)
            }
        }
    }
}
