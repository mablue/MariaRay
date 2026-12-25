package com.mariaray.app

import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.harvest.SubscriptionContentParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.random.Random

import android.content.Context
import com.mariaray.app.core.fuzzy.DiscoveryQuery
import com.mariaray.app.core.fuzzy.FuzzyCircleEngine

data class SubLinkResult(
    val url: String,
    val title: String,
    val source: String,
    val description: String,
    val stars: Int = 0,
    val verifiedCount: Int = 0,
    val contentKind: String = "",
    val defaultBranch: String = "main",
    val queryId: String = ""
)

object SubLinkFinder {
    private val defaultClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val NOISE_HOSTS = setOf(
        "youtube.com", "www.youtube.com", "youtu.be",
        "reddit.com", "www.reddit.com",
        "wikipedia.org", "en.wikipedia.org",
        "medium.com", "stackoverflow.com", "quora.com",
        "facebook.com", "twitter.com", "x.com", "instagram.com",
        "duckduckgo.com"
    )

    private val PROXY_TOPIC_KEYWORDS = listOf(
        "v2ray", "vless", "vmess", "trojan", "clash", "mihomo",
        "sing-box", "singbox", "shadowsocks", "xray", "hysteria",
        "hy2", "tuic", "wireguard", "proxy", "proxies", "vpn", "sub"
    )

    private val defaultGithubQueries = listOf(
        "v2ray subscription",
        "vmess vless trojan subscription",
        "clash meta mihomo proxies",
        "sing-box vless reality configs",
        "free v2ray configs",
        "xray configs"
    )

    private val randomTopicPool = listOf(
        "vless reality configs",
        "clash meta yaml subscription",
        "mihomo free proxies",
        "sing-box outbounds sub",
        "hysteria2 tuic vless configs",
        "v2ray free nodes sub",
        "xray subscription base64",
        "shadowsocks vmess vless sub",
        "free clash proxies yaml",
        "iran v2ray free configs"
    )

    private val SITE_OPERATOR_REGEX = Regex("""\bsite:[^\s]+""", RegexOption.IGNORE_CASE)

    private val BEGINNER_TERM_MAP = mapOf(
        "ایران" to "iran",
        "ایرانی" to "iran",
        "همراه" to "iran mci",
        "ایرانسل" to "iran irancell",
        "رایگان" to "free",
        "مجانی" to "free",
        "کانفیگ" to "v2ray config",
        "کانفینگ" to "v2ray config",
        "فیلترشکن" to "v2ray vless",
        "فیلتر" to "v2ray",
        "وی پی ان" to "vpn vless",
        "وی‌پی‌ان" to "vpn vless",
        "پروکسی" to "proxy vless",
        "کلش" to "clash mihomo",
        "ویتوری" to "v2ray",
        "ویلس" to "vless",
        "ویمس" to "vmess",
        "تروجان" to "trojan",
        "سینگ باکس" to "sing-box",
        "سینگ‌باکس" to "sing-box",
        "ورکر" to "workers.dev",
        "کلادفلر" to "cloudflare",
        "آلمان" to "germany",
        "المان" to "germany",
        "هلند" to "netherlands",
        "ترکیه" to "turkey",
        "آمریکا" to "usa",
        "امریکا" to "usa",
        "فنلاند" to "finland",
        "انگلیس" to "uk",
        "کانادا" to "canada",
        "ژاپن" to "japan",
        "سنگاپور" to "singapore",
        "فرانسه" to "france",
        "روسیه" to "russia",
        "سرعت" to "fast",
        "جدید" to "updated",
        "ساب" to "sub",
        "اشتراک" to "subscription",
        "cf" to "cloudflare",
        "worker" to "workers.dev",
        "ir" to "iran",
        "de" to "germany",
        "nl" to "netherlands",
        "tr" to "turkey",
        "us" to "usa",
        "uk" to "united kingdom",
        "fi" to "finland",
        "fr" to "france",
        "v2" to "v2ray",
        "sb" to "sing-box"
    )

    private val defaultDdgQueries = listOf(
        "site:raw.githubusercontent.com vmess vless trojan",
        "site:raw.githubusercontent.com proxies server type vmess vless",
        "site:gist.githubusercontent.com vless vmess",
        "site:github.com clash mihomo proxies yaml vless",
        "site:workers.dev vless sub",
        "site:pages.dev vless OR clash sub",
        "\"vless://\" \"vmess://\" free config"
    )

    private fun expandBeginnerQuery(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        if (SITE_OPERATOR_REGEX.containsMatchIn(trimmed)) return trimmed
        val lowered = trimmed.lowercase()
        // Phrase match first
        for ((k, v) in BEGINNER_TERM_MAP) {
            if (k.contains(' ') && lowered.contains(k)) {
                return lowered.replace(k, v).trim()
            }
        }
        return trimmed.split(Regex("\\s+")).joinToString(" ") { tok ->
            BEGINNER_TERM_MAP[tok.lowercase()] ?: tok
        }.trim()
    }

    private fun interleaveBySource(candidates: List<SubLinkResult>, maxCount: Int): List<SubLinkResult> {
        val buckets = linkedMapOf(
            "regex" to ArrayDeque<SubLinkResult>(),
            "raw" to ArrayDeque<SubLinkResult>(),
            "workers" to ArrayDeque<SubLinkResult>(),
            "web" to ArrayDeque<SubLinkResult>(),
            "gh" to ArrayDeque<SubLinkResult>(),
            "tg" to ArrayDeque<SubLinkResult>()
        )
        for (c in candidates) {
            val low = c.url.lowercase()
            val host = low.substringAfter("://").substringBefore('/')
            when {
                c.source == "regex" || c.source == "gh-code" -> buckets["regex"]!!.addLast(c)
                host == "t.me" || host.endsWith(".t.me") -> buckets["tg"]!!.addLast(c)
                host.endsWith(".workers.dev") || host.endsWith(".pages.dev") -> buckets["workers"]!!.addLast(c)
                host == "raw.githubusercontent.com" || host == "gist.githubusercontent.com" ||
                    (host == "pastebin.com" && low.contains("/raw/")) ||
                    ((host == "rentry.co" || host == "rentry.org") && low.contains("/raw")) -> buckets["raw"]!!.addLast(c)
                host == "github.com" -> buckets["gh"]!!.addLast(c)
                else -> buckets["web"]!!.addLast(c)
            }
        }
        val out = mutableListOf<SubLinkResult>()
        var progressed = true
        while (out.size < maxCount && progressed) {
            progressed = false
            for (q in buckets.values) {
                if (q.isNotEmpty() && out.size < maxCount) {
                    out.add(q.removeFirst())
                    progressed = true
                }
            }
        }
        return out
    }

    suspend fun search(
        customQuery: String,
        httpClient: OkHttpClient? = null,
        githubToken: String = ""
    ): List<SubLinkResult> = coroutineScope {
        val c = httpClient ?: defaultClient
        val rawTrim = customQuery.trim()
        val qTrim = expandBeginnerQuery(rawTrim)
        val hasProxyKeyword = PROXY_TOPIC_KEYWORDS.any { qTrim.contains(it, ignoreCase = true) }

        val hasSiteOperator = SITE_OPERATOR_REGEX.containsMatchIn(qTrim)
        val siteTargets = SITE_OPERATOR_REGEX.findAll(qTrim).map { it.value.substringAfter(':').lowercase() }.toList()
        val targetsNonGithubSite = hasSiteOperator && siteTargets.none { it.contains("github") }
        val ghCleanQuery = qTrim.replace(SITE_OPERATOR_REGEX, "").trim()

        val ghQueries = when {
            targetsNonGithubSite -> emptyList()
            qTrim.isBlank() -> defaultGithubQueries.take(4)
            hasSiteOperator -> if (ghCleanQuery.isBlank()) defaultGithubQueries.take(2) else listOf(ghCleanQuery)
            hasProxyKeyword -> listOf(qTrim, "$qTrim subscription")
            else -> listOf(
                "$qTrim v2ray OR vless OR vmess OR trojan OR clash",
                "$qTrim sing-box OR mihomo OR shadowsocks OR proxies"
            )
        }
        val ddgQueries = when {
            qTrim.isBlank() -> listOf(
                "site:raw.githubusercontent.com \"security=reality\" OR \"encryption=none\"",
                "site:raw.githubusercontent.com intext:\"proxies:\" intext:\"server:\"",
                "site:gist.githubusercontent.com vless vmess",
                "site:workers.dev (\"vless\" OR \"sub\" OR \"clash\") -tutorial -guide",
                "site:pages.dev (\"vless\" OR \"sub\" OR \"clash\") -tutorial -guide",
                "\"vless://\" \"encryption=none\" -tutorial -guide -docs"
            )
            hasSiteOperator -> buildList {
                add(qTrim)
                if (!qTrim.contains("sub", ignoreCase = true)) {
                    add("$qTrim (sub OR \"security=reality\" OR \"proxies:\")")
                }
                if (!hasProxyKeyword) {
                    add("$qTrim (vless OR vmess OR clash)")
                }
            }.distinct()
            hasProxyKeyword -> listOf(
                "site:raw.githubusercontent.com $qTrim (\"security=reality\" OR \"encryption=none\" OR \"proxies:\")",
                "site:gist.githubusercontent.com $qTrim",
                "site:workers.dev $qTrim -tutorial -guide",
                "site:pages.dev $qTrim -tutorial -guide",
                "inurl:sub $qTrim (\"vless://\" OR \"vmess://\" OR \"proxies:\") -tutorial"
            )
            else -> listOf(
                "site:raw.githubusercontent.com $qTrim (\"vless://\" OR \"vmess://\" OR \"proxies:\")",
                "site:gist.githubusercontent.com $qTrim vless OR vmess",
                "site:workers.dev $qTrim (vless OR sub) -tutorial -guide",
                "site:pages.dev $qTrim (vless OR clash) -tutorial -guide",
                "\"vless://\" \"encryption=none\" $qTrim -tutorial -guide"
            )
        }

        val regexPatterns = if (targetsNonGithubSite) emptyList() else buildRegexPatterns(ghCleanQuery)
        val grepDeferred = regexPatterns.map { pat ->
            async(Dispatchers.IO) { searchGrepAppRegex(pat, c) }
        }
        val ghCodeDeferred = if (!targetsNonGithubSite && githubToken.isNotBlank()) {
            val codeQ = buildGithubCodeQueries(ghCleanQuery)
            codeQ.map { q -> async(Dispatchers.IO) { searchGithubCode(q, githubToken, c) } }
        } else {
            emptyList()
        }

        val ghDeferred = ghQueries.mapIndexed { idx, q ->
            async(Dispatchers.IO) {
                searchGithub(q, c, sort = if (idx == 0) "stars" else "updated", page = 1, perPage = 10)
            }
        }
        val ddgDeferred = ddgQueries.map { async(Dispatchers.IO) { searchDDG(it, c) } }

        val regexHits = grepDeferred.awaitAll().flatten() + ghCodeDeferred.awaitAll().flatten()
        val webAndGhHits = ddgDeferred.awaitAll().flatten() + ghDeferred.awaitAll().flatten()

        val dedupedPool = filterNoiseResults(
            (regexHits + webAndGhHits)
                .map { it.copy(url = SubFetcher.normalizeToFetchableUrl(it.url)) }
        ).distinctBy { SubFetcher.canonicalDedupeKey(it.url) }

        // Interleave across regex/raw/workers.dev/pages.dev/websites/GitHub so no single source dominates
        val balancedCandidates = interleaveBySource(dedupedPool, maxCount = 26)

        val verified = verifyCandidatesByContent(balancedCandidates, c)
            .sortedWith(
                compareByDescending<SubLinkResult> { it.verifiedCount }
                    .thenByDescending { it.stars }
            )
            .distinctBy { SubFetcher.canonicalDedupeKey(it.url) }

        CrashAndLogStore.recordSearch(
            "ALL",
            customQuery,
            "COMPLETE",
            verified.size,
            0L,
            "regex=${regexHits.size}, pool=${dedupedPool.size}, tried=${balancedCandidates.size}, verified=${verified.size}"
        )
        verified
    }

    /**
     * Randomized live discovery across GitHub + DDG before falling back to static curated lists.
     * Verifies candidate contents so only genuine subscriptions are returned.
     */
    suspend fun randomizedLiveDiscover(
        httpClient: OkHttpClient? = null,
        targetCount: Int = 18
    ): List<SubLinkResult> = coroutineScope {
        val t0 = System.currentTimeMillis()
        val c = httpClient ?: defaultClient
        val pickedGh = randomTopicPool.shuffled().take(4)
        val sorts = listOf("updated", "stars")
        val ddgPool = (listOf("site:workers.dev vless sub", "site:pages.dev vless OR clash sub") +
            defaultDdgQueries.shuffled().take(2)).distinct()

        val ghJobs = pickedGh.mapIndexed { idx, q ->
            val sort = sorts[(idx + Random.nextInt(2)) % sorts.size]
            val page = if (sort == "updated") Random.nextInt(1, 3) else 1
            async(Dispatchers.IO) { searchGithub(q, c, sort = sort, page = page, perPage = 10) }
        }
        val ddgJobs = ddgPool.map { q ->
            async(Dispatchers.IO) { searchDDG(q, c) }
        }

        val allGh = ghJobs.awaitAll().flatten()
        val allDdg = ddgJobs.awaitAll().flatten()
        val dedupedPool = filterNoiseResults(
            (allDdg + allGh).map { it.copy(url = SubFetcher.normalizeToFetchableUrl(it.url)) }
        )
            .distinctBy { SubFetcher.canonicalDedupeKey(it.url) }
            .shuffled()
        val candidates = interleaveBySource(dedupedPool, maxCount = 22)

        val verified = verifyCandidatesByContent(candidates, c)
            .sortedByDescending { it.verifiedCount }
            .distinctBy { SubFetcher.canonicalDedupeKey(it.url) }
            .take(targetCount)

        CrashAndLogStore.recordSearch(
            "RANDOM_LIVE",
            pickedGh.joinToString("|").take(80),
            "OK",
            verified.size,
            System.currentTimeMillis() - t0,
            "candidates=${candidates.size}"
        )
        verified
    }

    /**
     * Fuzzy-guided randomized parallel discovery across the 250+ query catalog.
     * Starts near promising hot angles on the Fuzzy Circle and expands outward across
     * waves so users naturally disperse instead of hammering identical feeds.
     */
    suspend fun fuzzyParallelDiscover(
        context: Context? = null,
        httpClient: OkHttpClient? = null,
        githubToken: String = "",
        targetCount: Int = 14,
        batchSize: Int = 8,
        waveIndex: Int = 0,
        excludeQueryIds: Set<String> = emptySet(),
        onTriedQueries: (List<String>) -> Unit = {},
        onStep: suspend (String) -> Unit = {}
    ): List<SubLinkResult> = coroutineScope {
        val t0 = System.currentTimeMillis()
        val c = httpClient ?: defaultClient
        val pickedQueries = FuzzyCircleEngine.pickNextExplorationBatch(
            context = context,
            batchSize = batchSize,
            waveIndex = waveIndex,
            excludeQueryIds = excludeQueryIds,
            includeGithubCode = githubToken.isNotBlank()
        )
        if (pickedQueries.isEmpty()) return@coroutineScope emptyList()
        onTriedQueries(pickedQueries.map { it.id })

        val sectorNames = pickedQueries.map { it.sector.shortLabel }.distinct().joinToString("•")
        onStep("Wave ${waveIndex + 1}: probing ${pickedQueries.size} random queries ($sectorNames)...")

        val queryHits = pickedQueries.map { dq ->
            async(Dispatchers.IO) {
                val qt0 = System.currentTimeMillis()
                val rawResults = kotlinx.coroutines.withTimeoutOrNull(7_500L) {
                    executeDiscoveryQuery(dq, c, githubToken)
                }.orEmpty().map { res ->
                    res.copy(
                        url = SubFetcher.normalizeToFetchableUrl(res.url),
                        queryId = dq.id
                    )
                }
                val qElapsed = System.currentTimeMillis() - qt0
                Triple(dq, rawResults, qElapsed)
            }
        }.awaitAll()

        val perQueryRawCount = mutableMapOf<String, Int>()
        val perQueryElapsed = mutableMapOf<String, Long>()
        val flatPool = mutableListOf<SubLinkResult>()
        for ((dq, list, elapsed) in queryHits) {
            perQueryRawCount[dq.id] = list.size
            perQueryElapsed[dq.id] = elapsed
            flatPool.addAll(list)
        }

        val dedupedPool = filterNoiseResults(flatPool)
            .distinctBy { SubFetcher.canonicalDedupeKey(it.url) }
            .shuffled()
        val candidates = interleaveBySource(dedupedPool, maxCount = (targetCount + 8).coerceAtMost(24))

        val verified = verifyCandidatesByContent(candidates, c)
            .sortedByDescending { it.verifiedCount }
            .distinctBy { SubFetcher.canonicalDedupeKey(it.url) }
            .take(targetCount)

        // Feed exact per-query outcomes back into the Fuzzy Circle brain immediately
        val verifiedByQuery = verified.groupingBy { it.queryId }.eachCount()
        for (dq in pickedQueries) {
            FuzzyCircleEngine.recordQueryOutcome(
                context = context,
                query = dq,
                candidateHits = perQueryRawCount[dq.id] ?: 0,
                verifiedFeeds = verifiedByQuery[dq.id] ?: 0,
                latencyMs = perQueryElapsed[dq.id] ?: 0L
            )
        }
        // Self-expand Ring Q by mining real verified hosts, GitHub owners, TG channels, and content tokens
        if (verified.isNotEmpty()) {
            FuzzyCircleEngine.harvestSignalsFromResults(
                context = context,
                verifiedHits = verified.map { it.url to "${it.title} ${it.description}" },
                maxNew = 4
            )
        }

        CrashAndLogStore.recordSearch(
            "FUZZY_W${waveIndex + 1}",
            sectorNames,
            if (verified.isNotEmpty()) "OK" else "EMPTY",
            verified.size,
            System.currentTimeMillis() - t0,
            "queries=${pickedQueries.size}, pool=${dedupedPool.size}, tried=${candidates.size}, verified=${verified.size}"
        )
        verified
    }

    private fun executeDiscoveryQuery(
        dq: DiscoveryQuery,
        c: OkHttpClient,
        githubToken: String
    ): List<SubLinkResult> = when (dq.method) {
        "gh_repo" -> {
            val sort = if (Random.nextBoolean()) "updated" else "stars"
            val page = if (sort == "updated") Random.nextInt(1, 3) else 1
            searchGithub(dq.query, c, sort = sort, page = page, perPage = 10)
        }
        "grep" -> searchGrepAppRegex(dq.query, c)
        "gh_code" -> if (githubToken.isNotBlank()) searchGithubCode(dq.query, githubToken, c) else emptyList()
        "tg_web" -> {
            val handle = dq.query.trim().removePrefix("@")
            if (handle.matches(Regex("^[a-zA-Z0-9_]{4,32}$"))) {
                listOf(
                    SubLinkResult(
                        url = "https://t.me/s/$handle",
                        title = "Telegram @$handle",
                        source = "tg",
                        description = "Public Telegram web preview"
                    )
                )
            } else {
                emptyList()
            }
        }
        else -> searchDDG(dq.query, c)
    }

    private suspend fun verifyCandidatesByContent(
        candidates: List<SubLinkResult>,
        client: OkHttpClient
    ): List<SubLinkResult> = coroutineScope {
        val sem = kotlinx.coroutines.sync.Semaphore(5)
        candidates.map { cand ->
            async(Dispatchers.IO) {
                sem.withPermitSafe {
                    kotlinx.coroutines.withTimeoutOrNull(8_500L) {
                        verifySingleCandidate(cand, client)
                    }
                }
            }
        }.awaitAll().filterNotNull()
    }

    private suspend fun <T> kotlinx.coroutines.sync.Semaphore.withPermitSafe(block: suspend () -> T): T {
        acquire()
        return try {
            block()
        } finally {
            release()
        }
    }

    private fun verifySingleCandidate(cand: SubLinkResult, client: OkHttpClient): SubLinkResult? {
        val cleanUrl = SubFetcher.normalizeToFetchableUrl(cand.url)
        if (SubFetcher.isGithubRepoUrl(cleanUrl)) {
            val subUrls = SubFetcher.discoverGithubSubUrls(
                repoUrl = cleanUrl,
                client = client,
                knownDefaultBranch = cand.defaultBranch
            )
            var bestUrl: String? = null
            var bestCount = 0
            var bestKind = ""
            var bestReason = ""

            for (rawUrl in subUrls.take(5)) {
                val body = fetchRawText(rawUrl, client)
                if (body.isBlank()) continue
                val classified = SubscriptionContentParser.classifyAndParse(
                    rawBody = body,
                    sourceHint = "GITHUB",
                    explicitSingleImport = false
                )
                if (classified.isGenuineSubscription && classified.proxies.size > bestCount) {
                    bestCount = classified.proxies.size
                    bestUrl = rawUrl
                    bestKind = classified.kind.name
                    bestReason = classified.reason
                    if (bestCount >= 25) break
                }
            }

            // Fallback: inspect README.md only for embedded raw.githubusercontent / gist links, then fetch & verify THOSE links
            if (bestCount == 0) {
                val m = Regex("""github\.com/([^/]+)/([^/?#]+)""").find(cleanUrl)
                if (m != null) {
                    val user = m.groupValues[1]
                    val repo = m.groupValues[2].removeSuffix(".git")
                    val branch = cand.defaultBranch.ifBlank { "main" }
                    val readmeBody = fetchRawText("https://raw.githubusercontent.com/$user/$repo/$branch/README.md", client)
                    if (readmeBody.isNotBlank()) {
                        val embeddedUrls = Regex(
                            """https://(?:raw\.githubusercontent\.com|gist\.githubusercontent\.com)/[^\s"'<>)\]`]+""",
                            RegexOption.IGNORE_CASE
                        ).findAll(readmeBody)
                            .map { it.value.trimEnd('.', ',', ';', ')', ']') }
                            .distinct()
                            .take(3)
                            .toList()
                        for (emb in embeddedUrls) {
                            val subBody = fetchRawText(emb, client)
                            if (subBody.isBlank()) continue
                            val classified = SubscriptionContentParser.classifyAndParse(
                                rawBody = subBody,
                                sourceHint = "GITHUB",
                                explicitSingleImport = false
                            )
                            if (classified.isGenuineSubscription && classified.proxies.size > bestCount) {
                                bestCount = classified.proxies.size
                                bestUrl = emb
                                bestKind = classified.kind.name
                                bestReason = classified.reason
                                break
                            }
                        }
                    }
                }
            }

            if (bestCount <= 0 || bestUrl == null) return null
            val fileName = bestUrl.substringAfterLast('/').take(28)
            val repoDesc = cand.description.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
            return cand.copy(
                url = bestUrl,
                title = "${cand.title} ($fileName)",
                description = "Verified $bestReason$repoDesc",
                verifiedCount = bestCount,
                contentKind = bestKind
            )
        }

        // Direct URL / Gist / Website check (including embedded lists & embedded sub links on regular webpages)
        val body = fetchRawText(cleanUrl, client)
        if (body.isBlank()) return null
        val classified = SubscriptionContentParser.classifyAndParse(
            rawBody = body,
            sourceHint = "WEB",
            explicitSingleImport = false
        )
        if (classified.isGenuineSubscription) {
            return cand.copy(
                url = cleanUrl,
                description = "Verified ${classified.reason}",
                verifiedCount = classified.proxies.size,
                contentKind = classified.kind.name
            )
        }

        // Hub-page fallback: extract embedded raw/sub links from the middle of the website and verify them
        val embeddedLinks = SubscriptionContentParser.extractEmbeddedSubLinks(body, cleanUrl, maxLinks = 4)
            .map { SubFetcher.normalizeToFetchableUrl(it) }
            .distinctBy { SubFetcher.canonicalDedupeKey(it) }
        var bestEmbUrl: String? = null
        var bestEmbCount = 0
        var bestEmbKind = ""
        var bestEmbReason = ""
        for (emb in embeddedLinks) {
            val subBody = fetchRawText(emb, client)
            if (subBody.isBlank()) continue
            val embClass = SubscriptionContentParser.classifyAndParse(
                rawBody = subBody,
                sourceHint = if (emb.contains("github")) "GITHUB" else "WEB",
                explicitSingleImport = false
            )
            if (embClass.isGenuineSubscription && embClass.proxies.size > bestEmbCount) {
                bestEmbCount = embClass.proxies.size
                bestEmbUrl = emb
                bestEmbKind = embClass.kind.name
                bestEmbReason = embClass.reason
                if (bestEmbCount >= 25) break
            }
        }
        if (bestEmbUrl != null && bestEmbCount > 0) {
            return cand.copy(
                url = bestEmbUrl,
                title = "${cand.title} (${bestEmbUrl.substringAfterLast('/').take(24)})",
                description = "Via webpage • Verified $bestEmbReason",
                verifiedCount = bestEmbCount,
                contentKind = bestEmbKind
            )
        }
        return null
    }

    private fun fetchRawText(url: String, client: OkHttpClient): String {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) ""
                else SubscriptionContentParser.readResponseBounded(resp, 768 * 1024)
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun filterNoiseResults(list: List<SubLinkResult>): List<SubLinkResult> {
        return list.filter { r ->
            val host = r.url.substringAfter("://").substringBefore("/").lowercase()
            if (host in NOISE_HOSTS) return@filter false
            // Skip telegram results from general DDG search unless handled via verified tunnel
            if (host == "t.me" || host.endsWith(".t.me")) return@filter false
            // Filter obvious non-proxy DDG repo subpages (/issues, /pulls, /wiki, /releases)
            if (host == "github.com" && !SubFetcher.isGithubRepoUrl(r.url) && !r.url.contains("/blob/")) {
                return@filter false
            }
            true
        }
    }

    private fun buildRegexPatterns(cleanQuery: String): List<String> {
        val low = cleanQuery.lowercase()
        val extra = low.split(Regex("\\s+")).firstOrNull { it.length in 3..18 && it.all { c -> c.isLetterOrDigit() || c == '-' } }
        return buildList {
            if (low.contains("clash") || low.contains("mihomo")) {
                add("""type:\s*(vless|vmess|trojan|hysteria2)\s*\n.*server:""")
            } else if (low.contains("sing")) {
                add(""""server_port"\s*:\s*[0-9]{2,5}.*"uuid"""")
            } else {
                add("""(vless|trojan)://[0-9a-f-]{8,}.*@[^/\s]+:[0-9]{2,5}""")
                add("""vmess://eyJ[A-Za-z0-9+/=]{20,}""")
            }
            if (extra != null && extra !in setOf("vless", "vmess", "trojan", "clash", "mihomo", "v2ray", "free", "sub", "config")) {
                add("""(vless|vmess|trojan)://.*$extra""")
            }
        }.distinct().take(2)
    }

    private fun buildGithubCodeQueries(cleanQuery: String): List<String> {
        val extra = cleanQuery.trim()
        return if (extra.isBlank()) {
            listOf(
                "\"vless://\" \"security=reality\" extension:txt",
                "\"proxies:\" \"type: vless\" extension:yaml"
            )
        } else {
            listOf(
                "\"vless://\" $extra extension:txt",
                "\"proxies:\" \"server:\" $extra extension:yaml"
            )
        }
    }

    private fun isConfigLikeFilePath(path: String): Boolean {
        val low = path.lowercase()
        val file = low.substringAfterLast('/')
        if (low.startsWith(".") || low.contains("/.") || file.startsWith("readme") || file.startsWith("license")) return false
        val badExts = listOf(
            ".md", ".py", ".go", ".rs", ".js", ".ts", ".tsx", ".jsx", ".kt", ".java",
            ".c", ".cpp", ".h", ".cs", ".php", ".rb", ".sh", ".ps1", ".html", ".htm", ".xml", ".svg", ".png"
        )
        if (badExts.any { file.endsWith(it) }) return false
        val ext = file.substringAfterLast('.', "")
        return ext in setOf("txt", "yaml", "yml", "json", "conf", "sub", "list") || !file.contains('.')
    }

    private fun searchGrepAppRegex(regexPattern: String, c: OkHttpClient): List<SubLinkResult> {
        val t0 = System.currentTimeMillis()
        val q = URLEncoder.encode(regexPattern, "UTF-8")
        val url = "https://grep.app/api/search?q=$q&regexp=true"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "MariaRay")
            .build()
        return try {
            c.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - t0
                if (!resp.isSuccessful) {
                    CrashAndLogStore.recordSearch("grep.app", regexPattern.take(48), "HTTP_${resp.code}", 0, elapsed)
                    return emptyList()
                }
                val body = SubscriptionContentParser.readResponseBounded(resp, 512 * 1024)
                val hits = JSONObject(body).optJSONObject("hits")?.optJSONArray("hits") ?: return emptyList()
                val out = mutableListOf<SubLinkResult>()
                for (i in 0 until hits.length()) {
                    val h = hits.optJSONObject(i) ?: continue
                    val repo = h.optJSONObject("repo")?.optString("raw", "").orEmpty()
                    val branch = h.optJSONObject("branch")?.optString("raw", "main").orEmpty().ifBlank { "main" }
                    val path = h.optJSONObject("path")?.optString("raw", "").orEmpty()
                    if (repo.isBlank() || path.isBlank() || !isConfigLikeFilePath(path)) continue
                    val rawUrl = "https://raw.githubusercontent.com/$repo/$branch/$path"
                    out.add(
                        SubLinkResult(
                            url = rawUrl,
                            title = "$repo (${path.substringAfterLast('/').take(24)})",
                            source = "regex",
                            description = "Regex match via grep.app",
                            defaultBranch = branch
                        )
                    )
                }
                val deduped = out.distinctBy { SubFetcher.canonicalDedupeKey(it.url) }.take(8)
                CrashAndLogStore.recordSearch("grep.app", regexPattern.take(48), "OK", deduped.size, elapsed)
                deduped
            }
        } catch (e: Exception) {
            CrashAndLogStore.recordSearch("grep.app", regexPattern.take(48), "ERR", 0, System.currentTimeMillis() - t0, e.message.orEmpty())
            emptyList()
        }
    }

    private fun searchGithubCode(query: String, token: String, c: OkHttpClient): List<SubLinkResult> {
        val t0 = System.currentTimeMillis()
        val q = URLEncoder.encode(query, "UTF-8")
        val url = "https://api.github.com/search/code?q=$q&sort=indexed&order=desc&per_page=12"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer ${token.trim()}")
            .header("User-Agent", "MariaRay")
            .build()
        return try {
            c.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - t0
                if (!resp.isSuccessful) {
                    CrashAndLogStore.recordSearch("GH-Code", query.take(48), "HTTP_${resp.code}", 0, elapsed)
                    return emptyList()
                }
                val body = SubscriptionContentParser.readResponseBounded(resp, 512 * 1024)
                val items = JSONObject(body).optJSONArray("items") ?: return emptyList()
                val out = mutableListOf<SubLinkResult>()
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    val htmlUrl = o.optString("html_url", "")
                    val path = o.optString("path", "")
                    val repo = o.optJSONObject("repository")?.optString("full_name", "").orEmpty()
                    if (htmlUrl.isBlank() || !isConfigLikeFilePath(path)) continue
                    val rawUrl = SubFetcher.normalizeToFetchableUrl(htmlUrl)
                    out.add(
                        SubLinkResult(
                            url = rawUrl,
                            title = "${repo.ifBlank { "github" }} (${path.substringAfterLast('/').take(24)})",
                            source = "gh-code",
                            description = "GitHub Code Search match"
                        )
                    )
                }
                val deduped = out.distinctBy { SubFetcher.canonicalDedupeKey(it.url) }.take(8)
                CrashAndLogStore.recordSearch("GH-Code", query.take(48), "OK", deduped.size, elapsed)
                deduped
            }
        } catch (e: Exception) {
            CrashAndLogStore.recordSearch("GH-Code", query.take(48), "ERR", 0, System.currentTimeMillis() - t0, e.message.orEmpty())
            emptyList()
        }
    }

    private fun searchGithub(
        query: String,
        c: OkHttpClient,
        sort: String = "stars",
        page: Int = 1,
        perPage: Int = 12
    ): List<SubLinkResult> {
        val t0 = System.currentTimeMillis()
        val q = URLEncoder.encode(query, "UTF-8")
        val url = "https://api.github.com/search/repositories?q=$q&sort=$sort&order=desc&per_page=$perPage&page=$page"
        val req = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MariaRay")
            .build()
        return try {
            c.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - t0
                if (!resp.isSuccessful) {
                    CrashAndLogStore.recordSearch("GitHub", query, "HTTP_${resp.code}", 0, elapsed)
                    return emptyList()
                }
                val body = SubscriptionContentParser.readResponseBounded(resp, 512 * 1024)
                val items = JSONObject(body).optJSONArray("items") ?: return emptyList()
                val out = (0 until items.length()).mapNotNull { i ->
                    val o = items.getJSONObject(i)
                    val fullName = o.optString("full_name", "")
                    val htmlUrl = o.optString("html_url", "")
                    val desc = o.optString("description", "")
                    val stars = o.optInt("stargazers_count", 0)
                    val branch = o.optString("default_branch", "main").ifBlank { "main" }
                    if (htmlUrl.isBlank()) null
                    else SubLinkResult(
                        url = htmlUrl,
                        title = fullName.ifBlank { htmlUrl },
                        source = "gh",
                        description = desc,
                        stars = stars,
                        defaultBranch = branch
                    )
                }
                CrashAndLogStore.recordSearch("GitHub", query, "OK", out.size, elapsed)
                out
            }
        } catch (e: Exception) {
            CrashAndLogStore.recordSearch("GitHub", query, "ERR", 0, System.currentTimeMillis() - t0, e.message.orEmpty())
            emptyList()
        }
    }

    private fun searchDDG(query: String, c: OkHttpClient): List<SubLinkResult> {
        val t0 = System.currentTimeMillis()
        val q = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val url = "https://html.duckduckgo.com/html/?q=$q"
        val req = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36")
            .build()
        return try {
            c.newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - t0
                if (!resp.isSuccessful) {
                    CrashAndLogStore.recordSearch("DDG", query, "HTTP_${resp.code}", 0, elapsed)
                    return emptyList()
                }
                val body = SubscriptionContentParser.readResponseBounded(resp, 512 * 1024)
                val regex = Regex(
                    """<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
                    RegexOption.DOT_MATCHES_ALL
                )
                val out = regex.findAll(body).mapNotNull { m ->
                    val raw = m.groupValues[1].trim()
                    val title = m.groupValues[2].replace(Regex("<[^>]+>"), "").trim()
                    val real = when {
                        raw.startsWith("//duckduckgo.com/l/") && raw.contains("uddg=") -> {
                            try {
                                URLDecoder.decode(raw.substringAfter("uddg=").substringBefore("&"), "UTF-8")
                            } catch (_: Exception) { raw }
                        }
                        raw.startsWith("//") -> "https:$raw"
                        raw.startsWith("http") -> raw
                        else -> null
                    }
                    if (real == null) null
                    else SubLinkResult(real, title.ifBlank { real }, "ddg", "")
                }.toList()
                CrashAndLogStore.recordSearch("DDG", query, "OK", out.size, elapsed)
                out
            }
        } catch (e: Exception) {
            CrashAndLogStore.recordSearch("DDG", query, "ERR", 0, System.currentTimeMillis() - t0, e.message.orEmpty())
            emptyList()
        }
    }
}
