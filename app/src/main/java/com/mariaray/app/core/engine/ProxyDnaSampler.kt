package com.mariaray.app.core.engine

import android.content.Context
import com.mariaray.app.core.harvest.HarvestedProxy
import com.mariaray.app.data.model.ParsedProxy
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Serializable
private data class DnaPersistedState(
    val generation: Int = 1,
    val eliteDnas: List<String> = emptyList()
)

data class DnaBatchResult(
    val batch: List<HarvestedProxy>,
    val generation: Int,
    val totalPoolSize: Int,
    val sourceCount: Int,
    val carryoverCount: Int,
    val dnaMatchCount: Int,
    val randomCount: Int
)

/**
 * Lightweight Genetic-Inspired Levenshtein DNA Sampler.
 *
 * NOT a slow evolutionary solver — purely a fast (< 5 ms) in-memory sampling strategy:
 * 1. Every proxy maps to a compact structural DNA string (`proto|transport|security|port|sniRoot|subnet`).
 * 2. Keeps a small, diverse elite DNA list (max 36 chromosomes, max 3 per subnet) from real winners.
 * 3. On EVERY scan across a huge unified pool (e.g. 5,000–16,000+ nodes from ALL subs equally):
 *    - ~80 slots: previous generation elites (re-tested fairly right beside fresh nodes)
 *    - ~220 slots: NEW proxies whose DNA is closest (Levenshtein similarity) to past elites
 *    - ~300 slots: pure RANDOM explorers drawn round-robin across EVERY source (guarantees newly
 *      added user subs and unseen hosts are ALWAYS scanned, never buried behind old "verified" subs!)
 */
object ProxyDnaSampler {
    private const val PREFS_NAME = "mariaray_dna_sampler"
    private const val KEY_STATE = "dna_state_v1"
    private const val MAX_ELITE_DNAS = 36
    private const val MAX_PER_SUBNET = 3
    private const val MAX_DNA_SCAN_SLICE = 2_400

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    @Volatile private var loaded = false
    @Volatile private var generation = 1
    @Volatile private var eliteDnas: List<String> = emptyList()

    fun ensureLoaded(context: Context?) {
        if (loaded || context == null) return
        synchronized(lock) {
            if (loaded) return
            runCatching {
                val raw = context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_STATE, null)
                if (!raw.isNullOrBlank()) {
                    val parsed = json.decodeFromString<DnaPersistedState>(raw)
                    generation = parsed.generation.coerceAtLeast(1)
                    eliteDnas = parsed.eliteDnas.distinct().take(MAX_ELITE_DNAS)
                }
            }
            loaded = true
        }
    }

    fun currentGeneration(): Int = generation

    /**
     * Compact structural DNA chromosome (20–42 chars).
     * Encodes the features that actually correlate with passing DPI/routing:
     * protocol, transport, TLS/security, port bucket, SNI root domain, and IP/host subnet prefix.
     */
    fun dnaOf(proxy: ParsedProxy): String {
        val proto = proxy.protocol.name.lowercase()
        val net = proxy.transport.trim().lowercase().ifBlank { "tcp" }.take(6)
        val sec = proxy.security.trim().lowercase().ifBlank { "none" }.take(7)
        val portBucket = when (proxy.port) {
            443 -> "443"
            80 -> "80"
            8443 -> "8443"
            2053, 2083, 2087, 2096 -> "cf4"
            8080, 8880, 2052, 2082, 2086, 2095 -> "cf8"
            in 1..1024 -> "low"
            else -> "hi"
        }
        val sniRoot = extractRootToken(proxy.sni.ifBlank { proxy.host }).take(14)
        val subnet = extractSubnetPrefix(proxy.host).take(10)
        return "$proto|$net|$sec|$portBucket|$sniRoot|$subnet"
    }

    private fun extractRootToken(rawHost: String): String {
        val clean = rawHost.trim().lowercase().removeSurrounding("[", "]")
        if (clean.isEmpty()) return "x"
        if (looksLikeIpv4(clean)) return "ip"
        val parts = clean.split('.').filter { it.isNotBlank() }
        return when {
            parts.size >= 2 -> "${parts[parts.size - 2]}.${parts.last()}"
            else -> parts.first()
        }
    }

    private fun extractSubnetPrefix(rawHost: String): String {
        val clean = rawHost.trim().lowercase().removeSurrounding("[", "]")
        if (looksLikeIpv4(clean)) {
            val octs = clean.split('.')
            return if (octs.size >= 2) "${octs[0]}.${octs[1]}" else clean
        }
        return clean.take(8)
    }

    private fun looksLikeIpv4(s: String): Boolean {
        val parts = s.split('.')
        return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } }
    }

    /**
     * Zero-allocation-per-step bounded Levenshtein similarity in `[0.0, 1.0]`.
     * Uses two reusable `IntArray` rows and exits early when distance exceeds `maxLen * 0.65`.
     */
    fun levenshteinSimilarity(
        a: String,
        b: String,
        prevBuf: IntArray,
        currBuf: IntArray
    ): Float {
        if (a == b) return 1f
        val n = a.length
        val m = b.length
        val maxLen = max(n, m)
        if (maxLen == 0) return 1f
        val maxDist = (maxLen * 0.65f).toInt().coerceAtLeast(1)
        if (abs(n - m) > maxDist) return 0f

        for (j in 0..m) prevBuf[j] = j
        for (i in 1..n) {
            currBuf[0] = i
            var rowMin = currBuf[0]
            val ca = a[i - 1]
            for (j in 1..m) {
                val cost = if (ca == b[j - 1]) 0 else 1
                val ins = currBuf[j - 1] + 1
                val del = prevBuf[j] + 1
                val sub = prevBuf[j - 1] + cost
                val v = min(min(ins, del), sub)
                currBuf[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > maxDist) return 0f
            System.arraycopy(currBuf, 0, prevBuf, 0, m + 1)
        }
        val dist = prevBuf[m]
        return (1f - dist.toFloat() / maxLen.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Builds ONE uniform balanced batch (default 600 nodes) across the ENTIRE combined pool:
     * - Up to ~13% (80) carryover from previous-generation winners (re-checked alongside fresh nodes)
     * - Up to ~37% (220) Levenshtein-DNA matches from the FRESH pool (siblings of winning patterns)
     * - Remaining ~50% (300+) pure random explorers drawn ROUND-ROBIN across ALL sources
     *   (so a newly added 50-node user sub always competes fairly against huge GitHub aggregators!)
     */
    fun selectBalancedBatch(
        context: Context?,
        freshPool: List<HarvestedProxy>,
        previousElites: List<HarvestedProxy>,
        batchSize: Int = 600
    ): DnaBatchResult {
        ensureLoaded(context)
        val gen = generation
        val elitesSnapshot = eliteDnas

        val allSources = (freshPool.map { it.sourceLabel } + previousElites.map { it.sourceLabel }).toSet()
        val chosen = LinkedHashMap<String, HarvestedProxy>(batchSize)

        // 1. Carryover elites (~13%, max 80) — mixed into the SAME unified batch, never blocking fresh discovery
        val targetCarry = if (freshPool.isEmpty()) batchSize else (batchSize * 13 / 100).coerceAtMost(80)
        var carryoverAdded = 0
        for (item in previousElites.shuffled()) {
            if (carryoverAdded >= targetCarry) break
            if (chosen.putIfAbsent(item.parsed.fingerprint, item) == null) {
                carryoverAdded++
            }
        }

        // Remaining pool excludes anything already carried over
        val unseenFresh = freshPool.filterNot { it.parsed.fingerprint in chosen }
        if (unseenFresh.isEmpty()) {
            val out = chosen.values.toList().shuffled()
            return DnaBatchResult(
                batch = out,
                generation = gen,
                totalPoolSize = freshPool.size + previousElites.size,
                sourceCount = allSources.size,
                carryoverCount = carryoverAdded,
                dnaMatchCount = 0,
                randomCount = 0
            )
        }

        val remainingSlots = (batchSize - chosen.size).coerceAtLeast(0)
        if (remainingSlots == 0) {
            return DnaBatchResult(
                batch = chosen.values.toList().shuffled(),
                generation = gen,
                totalPoolSize = freshPool.size + previousElites.size,
                sourceCount = allSources.size,
                carryoverCount = carryoverAdded,
                dnaMatchCount = 0,
                randomCount = 0
            )
        }

        // 2. Pure Random Explorers — ROUND-ROBIN across EVERY source so new user subs are NEVER starved!
        val hasDna = elitesSnapshot.isNotEmpty()
        val targetRandom = if (hasDna) {
            (batchSize * 50 / 100).coerceAtMost(remainingSlots)
        } else {
            remainingSlots
        }
        val roundRobinRandom = pickRoundRobinAcrossSources(unseenFresh, targetRandom)
        var randomAdded = 0
        for (item in roundRobinRandom) {
            if (chosen.putIfAbsent(item.parsed.fingerprint, item) == null) {
                randomAdded++
            }
        }

        // 3. Levenshtein DNA Matches (~37%) — pick NEW siblings most similar to Elite DNA chromosomes
        val dnaSlots = (batchSize - chosen.size).coerceAtLeast(0)
        var dnaAdded = 0
        if (dnaSlots > 0 && hasDna) {
            val leftovers = unseenFresh.filterNot { it.parsed.fingerprint in chosen }
            val scanSlice = if (leftovers.size > MAX_DNA_SCAN_SLICE) {
                leftovers.shuffled().take(MAX_DNA_SCAN_SLICE)
            } else {
                leftovers
            }
            // Compare against up to 16 top diverse elite chromosomes using reusable row buffers
            val referenceDnas = elitesSnapshot.take(16)
            val prevBuf = IntArray(96)
            val currBuf = IntArray(96)

            val scored = ArrayList<Pair<HarvestedProxy, Float>>(scanSlice.size)
            for (item in scanSlice) {
                val candDna = dnaOf(item.parsed)
                var bestSim = 0f
                for (ref in referenceDnas) {
                    val sim = levenshteinSimilarity(candDna, ref, prevBuf, currBuf)
                    if (sim > bestSim) bestSim = sim
                    if (bestSim >= 0.92f) break
                }
                // Tiny random jitter keeps ties & near-ties fresh across generations (lightweight mutation)
                val jitter = (kotlin.random.Random.nextFloat() * 0.08f)
                scored.add(item to (bestSim + jitter))
            }
            scored.sortByDescending { it.second }
            for ((item, _) in scored) {
                if (dnaAdded >= dnaSlots) break
                if (chosen.putIfAbsent(item.parsed.fingerprint, item) == null) {
                    dnaAdded++
                }
            }
        }

        // Top up any leftover slots uniformly if pool was smaller than expected
        if (chosen.size < batchSize) {
            for (item in unseenFresh.shuffled()) {
                if (chosen.size >= batchSize) break
                if (chosen.putIfAbsent(item.parsed.fingerprint, item) == null) {
                    randomAdded++
                }
            }
        }

        return DnaBatchResult(
            batch = chosen.values.toList().shuffled(),
            generation = gen,
            totalPoolSize = freshPool.size + previousElites.size,
            sourceCount = allSources.size,
            carryoverCount = carryoverAdded,
            dnaMatchCount = dnaAdded,
            randomCount = randomAdded
        )
    }

    /**
     * Evolves the Elite DNA pool from the real working winners of the latest scan.
     * Enforces a subnet diversity cap (`MAX_PER_SUBNET = 3`) so the elite generation never
     * collapses onto a single host or single subscription.
     */
    fun evolveFromWinners(context: Context?, winners: List<ParsedProxy>) {
        if (winners.isEmpty() || context == null) return
        ensureLoaded(context)
        val newDnas = ArrayList<String>(MAX_ELITE_DNAS)
        val subnetCount = HashMap<String, Int>()

        // Fresh winners take priority over older chromosomes
        val combined = winners.map { dnaOf(it) to extractSubnetPrefix(it.host) } +
            eliteDnas.map { it to it.substringAfterLast('|', "") }

        val seen = HashSet<String>()
        for ((dna, subnet) in combined) {
            if (newDnas.size >= MAX_ELITE_DNAS) break
            if (!seen.add(dna)) continue
            val count = subnetCount[subnet] ?: 0
            if (subnet.isNotBlank() && count >= MAX_PER_SUBNET) continue
            subnetCount[subnet] = count + 1
            newDnas.add(dna)
        }

        synchronized(lock) {
            generation++
            eliteDnas = newDnas
            runCatching {
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_STATE, json.encodeToString(DnaPersistedState(generation, newDnas)))
                    .apply()
            }
        }
    }

    private fun pickRoundRobinAcrossSources(
        items: List<HarvestedProxy>,
        limit: Int
    ): List<HarvestedProxy> {
        if (items.size <= limit) return items.shuffled()
        val buckets = items
            .groupBy { it.sourceLabel }
            .values
            .map { it.shuffled().iterator() }
            .shuffled()
            .toMutableList()
        val out = ArrayList<HarvestedProxy>(limit)
        while (out.size < limit && buckets.isNotEmpty()) {
            val iter = buckets.iterator()
            while (iter.hasNext() && out.size < limit) {
                val b = iter.next()
                if (b.hasNext()) out.add(b.next())
                if (!b.hasNext()) iter.remove()
            }
        }
        return out
    }
}
