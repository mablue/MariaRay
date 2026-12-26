package com.mariaray.app.core.fuzzy

import android.net.Uri
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.random.Random

/**
 * A query dynamically invented, mutated, cross-pollinated, or harvested from real
 * winning results by MariaRay's Fuzzy Query Brain.
 * Persisted alongside the 5 concentric rings so the query space expands organically
 * beyond the static catalog without needing any external cloud LLM.
 */
@Serializable
data class EvolvedQuery(
    val id: String,
    val sectorId: String,
    val query: String,
    val angleDeg: Float,
    val method: String,          // "gh_repo" | "ddg" | "grep" | "tg_web"
    val origin: String,          // "CROSS" | "MUTATE" | "KEYWORD" | "HOST" | "TG" | "TOKEN"
    val parentIds: List<String> = emptyList(),
    val generation: Int = 1,
    val createdAt: Long = 0L
) {
    fun toDiscoveryQuery(): DiscoveryQuery {
        val sector = DiscoverySector.entries.firstOrNull { it.id == sectorId }
            ?: DiscoverySector.fromAngle(angleDeg)
        return DiscoveryQuery(
            id = id,
            sector = sector,
            query = query,
            angleDeg = angleDeg,
            method = method,
            isEvolved = true,
            generation = generation,
            origin = origin
        )
    }
}

/**
 * Pure local evolutionary synthesizer that turns the Fuzzy Circle's live memory
 * (winning queries, sources, learned remark keywords, user +K/-K targets, hot algorithms,
 * and verified search results) into brand-new search queries, Telegram handles, and regex probes.
 *
 * Strictly zero network and zero background execution when idle.
 */
object FuzzyQueryEvolver {

    private val PROTOCOL_TOKENS = listOf(
        "vless reality", "hysteria2", "tuic v5", "vless xhttp",
        "vless splithttp", "vless httpupgrade", "shadowtls v3",
        "mihomo anytls", "vless grpc", "vless ws tls",
        "trojan reality", "sing-box ech", "amneziawg",
        "xray fragment", "ss 2022 blake3", "warp endpoint"
    )

    private val FORMAT_TOKENS = listOf(
        "sub.txt", "all.txt", "clash yaml", "mihomo proxies",
        "sing-box json", "base64 sub", "auto update", "collector",
        "daily config", "hourly nodes", "subscription", "free nodes"
    )

    private val FRESHNESS_TOKENS = listOf(
        "2026", "2025", "hourly", "auto", "updated", "fresh", "daily", "latest"
    )

    private val EDGE_SITE_MODIFIERS = listOf(
        "site:raw.githubusercontent.com",
        "site:workers.dev",
        "site:pages.dev",
        "site:gist.github.com",
        "site:gitlab.com",
        "site:codeberg.org",
        "site:huggingface.co/datasets",
        "site:rentry.co",
        "site:github.io"
    )

    private val REGEX_SNIPPETS = listOf(
        "\"type\":\\s*\"vless\".*\"xhttp\"",
        "\"type\":\\s*\"vless\".*\"httpupgrade\"",
        "\"type\":\\s*\"hysteria2\".*\"obfs\"",
        "\"type\":\\s*\"anytls\"",
        "vless://[a-f0-9-]{36}@.*security=tls.*type=ws",
        "vless://[a-f0-9-]{36}@.*security=reality.*spx=",
        "hy2://[A-Za-z0-9._-]+@.*obfs=salamander",
        "tuic://[a-f0-9-]{36}:.*congestion_control=bbr"
    )

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "free", "site", "inurl", "intext", "tutorial",
        "guide", "docs", "com", "org", "net", "dev", "app", "top", "xyz", "http",
        "https", "github", "raw", "githubusercontent", "main", "master", "blob",
        "tree", "refs", "heads", "txt", "yaml", "yml", "json", "sub", "config",
        "configs", "proxy", "proxies", "node", "nodes", "link", "links", "telegram",
        "public", "web", "preview", "channel", "page", "html", "php", "api", "v1"
    )

    private val TG_HANDLE_REGEX = Regex("(?:https?://)?t\\.me/(?:s/)?([A-Za-z][A-Za-z0-9_]{3,31})")
    private val GH_REPO_REGEX = Regex("https?://(?:raw\\.githubusercontent\\.com|github\\.com)/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)")
    private val WORD_TOKEN_REGEX = Regex("[\\p{L}\\p{N}_\\-]{3,22}")

    /** Computes a stable deduplication key so semantically identical queries aren't duplicated. */
    fun canonicalKey(method: String, query: String): String =
        "${method.lowercase()}::${query.trim().lowercase().replace(Regex("\\s+"), " ")}"

    /** Deterministic evolved ID from canonical key. */
    fun makeId(method: String, query: String): String {
        val h = (canonicalKey(method, query).hashCode() and 0x7fffffff).toString(36)
        return "evo_$h"
    }

    /**
     * Synthesizes up to [maxNew] brand-new queries using:
     * 1) Cross-pollination of high-reward parent queries
     * 2) Contextual mutation of a winning query
     * 3) Ring-K priority & auto-learned keyword fusion with Ring-A hot algorithm
     * 4) Rare edge-regex mutation for deeper code discovery
     */
    fun synthesizeBatch(
        allExisting: List<DiscoveryQuery>,
        memories: Map<String, FuzzyQueryMemory>,
        preferredKeywords: List<String>,
        learnedKeywords: List<FuzzyKeywordMemory>,
        excludedKeywords: List<String>,
        bestAlgorithmLabel: String,
        maxNew: Int = 3,
        now: Long = System.currentTimeMillis()
    ): List<EvolvedQuery> {
        if (maxNew <= 0) return emptyList()
        val existingKeys = allExisting.mapTo(HashSet()) { canonicalKey(it.method, it.query) }
        val results = mutableListOf<EvolvedQuery>()

        fun tryAdd(candidate: EvolvedQuery?) {
            if (candidate == null || results.size >= maxNew) return
            val qClean = candidate.query.trim()
            if (qClean.length < 4 || qClean.length > 120) return
            if (FuzzyKeywordMatcher.matchesAnyExcluded(qClean, excludedKeywords)) return
            val key = canonicalKey(candidate.method, qClean)
            if (key in existingKeys) return
            existingKeys.add(key)
            results.add(candidate.copy(query = qClean))
        }

        val queryById = allExisting.associateBy { it.id }
        val winners = memories.values
            .filter { it.attempts > 0 && it.emaReward >= 0.48 }
            .sortedByDescending { it.emaReward * 0.7 + (it.verifiedYield.coerceAtMost(5) / 5.0) * 0.3 }
            .mapNotNull { mem -> queryById[mem.queryId]?.let { it to mem } }
            .take(18)

        // Strategy 1: Ring-K Keyword + Hot Algorithm Fusion (always prioritize user's pinned +K!)
        val kwPool = (preferredKeywords.map { it to 1.0f } +
            learnedKeywords
                .filter { it.wins > 0 && it.keyword.length >= 2 }
                .sortedByDescending { it.emaHeat }
                .take(10)
                .map { it.keyword to it.emaHeat })
            .distinctBy { it.first.lowercase() }
            .filterNot { (kw, _) -> FuzzyKeywordMatcher.matchesAnyExcluded(kw, excludedKeywords) }

        if (kwPool.isNotEmpty() && results.size < maxNew) {
            val chosenKw = if (preferredKeywords.isNotEmpty() && Random.nextFloat() < 0.72f) {
                preferredKeywords.random()
            } else {
                kwPool.random().first
            }
            val algo = cleanAlgoTerm(bestAlgorithmLabel)
            val isRepo = Random.nextFloat() < 0.55f
            val cand = if (isRepo) {
                val fmt = FORMAT_TOKENS.random()
                val fresh = if (Random.nextFloat() < 0.45f) " ${FRESHNESS_TOKENS.random()}" else ""
                val q = "$chosenKw $algo $fmt$fresh".trim()
                val angle = offsetAngle(DiscoverySector.GITHUB_REPOS, q)
                EvolvedQuery(
                    id = makeId("gh_repo", q),
                    sectorId = DiscoverySector.GITHUB_REPOS.id,
                    query = q,
                    angleDeg = angle,
                    method = "gh_repo",
                    origin = "KEYWORD",
                    generation = 1,
                    createdAt = now
                )
            } else {
                val site = EDGE_SITE_MODIFIERS.random()
                val q = "$site $chosenKw $algo sub -tutorial"
                val sec = sectorForSite(site)
                EvolvedQuery(
                    id = makeId("ddg", q),
                    sectorId = sec.id,
                    query = q,
                    angleDeg = offsetAngle(sec, q),
                    method = "ddg",
                    origin = "KEYWORD",
                    generation = 1,
                    createdAt = now
                )
            }
            tryAdd(cand)
        }

        // Strategy 2: Crossover (recombine tokens from 2 proven parent queries)
        if (winners.size >= 2 && results.size < maxNew) {
            val (p1, _) = winners.random()
            val (p2, _) = winners.filter { it.first.id != p1.id }.randomOrNull() ?: winners.first()
            tryAdd(crossover(p1, p2, now))
        }

        // Strategy 3: Contextual Mutation of a winning query (or hot algorithm exploration)
        if (results.size < maxNew) {
            if (winners.isNotEmpty() && Random.nextFloat() < 0.78f) {
                val (parent, _) = winners.random()
                tryAdd(mutate(parent, bestAlgorithmLabel, now))
            } else {
                val proto = PROTOCOL_TOKENS.random()
                val fmt = FORMAT_TOKENS.random()
                val siteOrRepo = Random.nextFloat() < 0.5f
                if (siteOrRepo) {
                    val fresh = FRESHNESS_TOKENS.random()
                    val q = "$proto $fmt $fresh"
                    tryAdd(
                        EvolvedQuery(
                            id = makeId("gh_repo", q),
                            sectorId = DiscoverySector.PROTOCOL_DPI.id,
                            query = q,
                            angleDeg = offsetAngle(DiscoverySector.PROTOCOL_DPI, q),
                            method = "gh_repo",
                            origin = "MUTATE",
                            generation = 1,
                            createdAt = now
                        )
                    )
                } else {
                    val site = EDGE_SITE_MODIFIERS.random()
                    val q = "$site \"$proto\" sub -tutorial"
                    val sec = sectorForSite(site)
                    tryAdd(
                        EvolvedQuery(
                            id = makeId("ddg", q),
                            sectorId = sec.id,
                            query = q,
                            angleDeg = offsetAngle(sec, q),
                            method = "ddg",
                            origin = "MUTATE",
                            generation = 1,
                            createdAt = now
                        )
                    )
                }
            }
        }

        // Strategy 4: Occasional fresh regex probe for code search
        if (results.size < maxNew && Random.nextFloat() < 0.35f) {
            val pattern = REGEX_SNIPPETS.random()
            tryAdd(
                EvolvedQuery(
                    id = makeId("grep", pattern),
                    sectorId = DiscoverySector.CODE_REGEX.id,
                    query = pattern,
                    angleDeg = offsetAngle(DiscoverySector.CODE_REGEX, pattern),
                    method = "grep",
                    origin = "MUTATE",
                    generation = 1,
                    createdAt = now
                )
            )
        }

        return results
    }

    /**
     * Mines real verified search hits (`url`, `title`, `description`) to discover:
     * - New Telegram channels (`t.me/s/<handle>`)
     * - Sibling feeds from productive GitHub owners (`owner vless sub`)
     * - Rare productive hosts (`site:<host> vless sub`)
     * - Fresh recurring tokens from verified titles/descriptions
     */
    fun mineFromVerifiedHits(
        hits: List<Pair<String, String>>, // pairs of (url, "title description")
        allExisting: List<DiscoveryQuery>,
        excludedKeywords: List<String>,
        bestAlgorithmLabel: String,
        maxNew: Int = 4,
        now: Long = System.currentTimeMillis()
    ): List<EvolvedQuery> {
        if (hits.isEmpty() || maxNew <= 0) return emptyList()
        val existingKeys = allExisting.mapTo(HashSet()) { canonicalKey(it.method, it.query) }
        val discovered = mutableListOf<EvolvedQuery>()

        fun tryAdd(candidate: EvolvedQuery?) {
            if (candidate == null || discovered.size >= maxNew) return
            val qClean = candidate.query.trim()
            if (qClean.length < 4 || qClean.length > 110) return
            if (FuzzyKeywordMatcher.matchesAnyExcluded(qClean, excludedKeywords)) return
            val key = canonicalKey(candidate.method, qClean)
            if (key in existingKeys) return
            existingKeys.add(key)
            discovered.add(candidate.copy(query = qClean))
        }

        val tokenFreq = mutableMapOf<String, Int>()
        val algoTerm = cleanAlgoTerm(bestAlgorithmLabel)

        for ((url, text) in hits) {
            if (discovered.size >= maxNew) break
            val combined = "$url $text"

            // 1) Mine Telegram channel handles directly from winning URLs/descriptions
            for (m in TG_HANDLE_REGEX.findAll(combined)) {
                val handle = m.groupValues[1]
                if (handle.lowercase() in setOf("share", "joinchat", "addstickers", "proxy", "socks", "iv")) continue
                tryAdd(
                    EvolvedQuery(
                        id = makeId("tg_web", handle),
                        sectorId = DiscoverySector.TELEGRAM_WEB.id,
                        query = handle,
                        angleDeg = offsetAngle(DiscoverySector.TELEGRAM_WEB, handle),
                        method = "tg_web",
                        origin = "TG",
                        generation = 1,
                        createdAt = now
                    )
                )
            }

            // 2) Mine GitHub owners to explore sibling repos/subs from the same creator
            val ghMatch = GH_REPO_REGEX.find(url)
            if (ghMatch != null) {
                val owner = ghMatch.groupValues[1]
                if (owner.length in 3..32 && owner.lowercase() !in setOf("topics", "search", "explore", "sponsors")) {
                    val q = "user:$owner vless OR clash OR sing-box"
                    tryAdd(
                        EvolvedQuery(
                            id = makeId("gh_repo", q),
                            sectorId = DiscoverySector.GITHUB_REPOS.id,
                            query = q,
                            angleDeg = offsetAngle(DiscoverySector.GITHUB_REPOS, q),
                            method = "gh_repo",
                            origin = "HOST",
                            generation = 1,
                            createdAt = now
                        )
                    )
                }
            } else {
                // 3) Mine uncommon productive edge hosts (workers/pages/custom sub domains)
                val host = runCatching { Uri.parse(url).host.orEmpty().lowercase() }.getOrDefault("")
                if (host.isNotBlank() &&
                    !host.contains("github.") &&
                    !host.contains("t.me") &&
                    !host.contains("pastebin.") &&
                    !host.contains("gist.") &&
                    host.contains(".")
                ) {
                    val rootHost = if (host.endsWith("workers.dev") || host.endsWith("pages.dev") || host.endsWith("github.io")) {
                        host
                    } else {
                        host.removePrefix("www.")
                    }
                    val q = "site:$rootHost vless OR sub OR clash"
                    val sec = if (rootHost.contains("workers") || rootHost.contains("pages") || rootHost.contains("github.io")) {
                        DiscoverySector.EDGE_WORKERS
                    } else {
                        DiscoverySector.GIST_PASTE
                    }
                    tryAdd(
                        EvolvedQuery(
                            id = makeId("ddg", q),
                            sectorId = sec.id,
                            query = q,
                            angleDeg = offsetAngle(sec, q),
                            method = "ddg",
                            origin = "HOST",
                            generation = 1,
                            createdAt = now
                        )
                    )
                }
            }

            // Collect descriptive tokens from winning titles/descriptions
            for (m in WORD_TOKEN_REGEX.findAll(text.lowercase())) {
                val tok = m.value.trim('-', '_')
                if (tok.length < 3 || tok in STOP_WORDS || tok.all { it.isDigit() }) continue
                tokenFreq[tok] = (tokenFreq[tok] ?: 0) + 1
            }
        }

        // 4) Promote top novel content token fused with active algorithm into a fresh repo query
        val topNovelToken = tokenFreq.entries
            .filter { (tok, _) -> !tok.contains("v2ray") && !tok.contains("vless") && !tok.contains("clash") }
            .sortedByDescending { it.value }
            .firstOrNull()?.key
        if (topNovelToken != null && discovered.size < maxNew) {
            val q = "$topNovelToken $algoTerm sub ${FRESHNESS_TOKENS.random()}"
            tryAdd(
                EvolvedQuery(
                    id = makeId("gh_repo", q),
                    sectorId = DiscoverySector.GITHUB_REPOS.id,
                    query = q,
                    angleDeg = offsetAngle(DiscoverySector.GITHUB_REPOS, q),
                    method = "gh_repo",
                    origin = "TOKEN",
                    generation = 1,
                    createdAt = now
                )
            )
        }

        return discovered
    }

    private fun crossover(p1: DiscoveryQuery, p2: DiscoveryQuery, now: Long): EvolvedQuery? {
        if (p1.method == "grep" || p2.method == "grep" || p1.method == "tg_web" || p2.method == "tg_web") {
            return null
        }
        val t1 = extractCleanTokens(p1.query)
        val t2 = extractCleanTokens(p2.query)
        if (t1.isEmpty() || t2.isEmpty()) return null

        val siteToken = listOf(p1.query, p2.query)
            .flatMap { it.split(" ") }
            .firstOrNull { it.startsWith("site:") }

        val merged = (t1.shuffled().take(2) + t2.shuffled().take(2))
            .distinct()
            .take(4)
        if (merged.size < 2) return null

        val newMethod = if (siteToken != null) "ddg" else if (Random.nextFloat() < 0.6f) "gh_repo" else "ddg"
        val newQuery = if (newMethod == "ddg" && siteToken != null) {
            "$siteToken ${merged.joinToString(" ")} -tutorial"
        } else {
            "${merged.joinToString(" ")} ${FORMAT_TOKENS.random()}"
        }
        val sector = if (siteToken != null) sectorForSite(siteToken) else p1.sector
        val gen = maxOf(p1.generation, p2.generation) + 1
        return EvolvedQuery(
            id = makeId(newMethod, newQuery),
            sectorId = sector.id,
            query = newQuery,
            angleDeg = offsetAngle(sector, newQuery),
            method = newMethod,
            origin = "CROSS",
            parentIds = listOf(p1.id, p2.id),
            generation = gen.coerceAtMost(9),
            createdAt = now
        )
    }

    private fun mutate(parent: DiscoveryQuery, bestAlgorithmLabel: String, now: Long): EvolvedQuery? {
        val gen = (parent.generation + 1).coerceAtMost(9)
        return when (parent.method) {
            "tg_web" -> {
                // Convert a winning Telegram channel into a web-search sibling finder
                val handle = parent.query.removePrefix("@")
                val q = "site:t.me/s/ \"$handle\" OR \"vless://\" ${cleanAlgoTerm(bestAlgorithmLabel)}"
                EvolvedQuery(
                    id = makeId("ddg", q),
                    sectorId = DiscoverySector.TELEGRAM_WEB.id,
                    query = q,
                    angleDeg = offsetAngle(DiscoverySector.TELEGRAM_WEB, q),
                    method = "ddg",
                    origin = "MUTATE",
                    parentIds = listOf(parent.id),
                    generation = gen,
                    createdAt = now
                )
            }
            "grep" -> {
                val pattern = REGEX_SNIPPETS.random()
                EvolvedQuery(
                    id = makeId("grep", pattern),
                    sectorId = DiscoverySector.CODE_REGEX.id,
                    query = pattern,
                    angleDeg = offsetAngle(DiscoverySector.CODE_REGEX, pattern),
                    method = "grep",
                    origin = "MUTATE",
                    parentIds = listOf(parent.id),
                    generation = gen,
                    createdAt = now
                )
            }
            else -> {
                val tokens = extractCleanTokens(parent.query).toMutableList()
                val proto = PROTOCOL_TOKENS.random()
                val site = parent.query.split(" ").firstOrNull { it.startsWith("site:") }
                val useSite = site ?: if (parent.method == "ddg") EDGE_SITE_MODIFIERS.random() else null
                val mutatedCore = (tokens.shuffled().take(2) + proto.split(" ")).distinct().take(4).joinToString(" ")
                val method = if (useSite != null && Random.nextFloat() < 0.7f) "ddg" else "gh_repo"
                val q = if (method == "ddg" && useSite != null) {
                    "$useSite $mutatedCore -tutorial"
                } else {
                    "$mutatedCore ${FRESHNESS_TOKENS.random()}"
                }
                val sec = if (useSite != null) sectorForSite(useSite) else parent.sector
                EvolvedQuery(
                    id = makeId(method, q),
                    sectorId = sec.id,
                    query = q,
                    angleDeg = offsetAngle(sec, q),
                    method = method,
                    origin = "MUTATE",
                    parentIds = listOf(parent.id),
                    generation = gen,
                    createdAt = now
                )
            }
        }
    }

    private fun extractCleanTokens(query: String): List<String> =
        WORD_TOKEN_REGEX.findAll(query.lowercase())
            .map { it.value.trim('-', '_') }
            .filter { it.length >= 3 && it !in STOP_WORDS && !it.startsWith("site") && !it.all { c -> c.isDigit() } }
            .distinct()
            .toList()

    private fun cleanAlgoTerm(label: String): String {
        val l = label.lowercase()
        return when {
            l.contains("reality") -> "vless reality"
            l.contains("xhttp") -> "vless xhttp"
            l.contains("grpc") -> "vless grpc"
            l.contains("ws") -> "vless ws"
            l.contains("hy") -> "hysteria2"
            l.contains("tuic") -> "tuic"
            l.contains("trojan") -> "trojan"
            l.contains("vmess") -> "vmess"
            l.contains("shadowsocks") || Regex("""\bss(?:\b|-|2022)""").containsMatchIn(l) -> "shadowsocks 2022"
            l.contains("sing") -> "sing-box vless"
            l.contains("sni") -> "xray fragment"
            else -> "vless reality"
        }
    }

    private fun sectorForSite(siteToken: String): DiscoverySector {
        val s = siteToken.lowercase()
        return when {
            s.contains("raw.githubusercontent") -> DiscoverySector.GITHUB_RAW_DDG
            s.contains("workers.dev") || s.contains("pages.dev") || s.contains("github.io") || s.contains("vercel") || s.contains("netlify") -> DiscoverySector.EDGE_WORKERS
            s.contains("gist.") || s.contains("gitlab") || s.contains("codeberg") || s.contains("rentry") || s.contains("huggingface") || s.contains("pastebin") -> DiscoverySector.GIST_PASTE
            s.contains("t.me") -> DiscoverySector.TELEGRAM_WEB
            else -> DiscoverySector.GITHUB_REPOS
        }
    }

    private fun offsetAngle(sector: DiscoverySector, seed: String): Float {
        val frac = ((seed.hashCode() and 0x7fffffff) % 1000) / 1000f
        return (sector.startAngleDeg + frac * sector.spanDeg) % 360f
    }
}
