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

data class SubLinkResult(
    val url: String,
    val title: String,
    val source: String,
    val description: String,
    val stars: Int = 0,
    val verifiedCount: Int = 0,
    val contentKind: String = "",
    val defaultBranch: String = "main"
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

    private val defaultDdgQueries = listOf(
        "site:raw.githubusercontent.com vmess vless trojan",
        "site:raw.githubusercontent.com proxies server type vmess vless",
        "site:gist.githubusercontent.com vless vmess",
        "site:github.com clash mihomo proxies yaml vless"
    )

    suspend fun search(customQuery: String, httpClient: OkHttpClient? = null): List<SubLinkResult> = coroutineScope {
        val c = httpClient ?: defaultClient
        val qTrim = customQuery.trim()
        val hasProxyKeyword = PROXY_TOPIC_KEYWORDS.any { qTrim.contains(it, ignoreCase = true) }

        val ghQueries = when {
            qTrim.isBlank() -> defaultGithubQueries.take(4)
            hasProxyKeyword -> listOf(qTrim, "$qTrim subscription")
            else -> listOf(
                "$qTrim v2ray OR vless OR vmess OR trojan OR clash",
                "$qTrim sing-box OR mihomo OR shadowsocks OR proxies"
            )
        }
        val ddgQueries = when {
            qTrim.isBlank() -> defaultDdgQueries.take(3)
            hasProxyKeyword -> listOf(
                "site:raw.githubusercontent.com $qTrim",
                "site:github.com $qTrim"
            )
            else -> listOf(
                "site:raw.githubusercontent.com $qTrim vless OR vmess OR clash",
                "site:github.com $qTrim v2ray OR clash subscription"
            )
        }

        val ghDeferred = ghQueries.mapIndexed { idx, q ->
            async(Dispatchers.IO) {
                searchGithub(q, c, sort = if (idx == 0) "stars" else "updated", page = 1, perPage = 12)
            }
        }
        val ddgDeferred = ddgQueries.map { async(Dispatchers.IO) { searchDDG(it, c) } }

        val rawCandidates = filterNoiseResults(
            ghDeferred.awaitAll().flatten() + ddgDeferred.awaitAll().flatten()
        ).distinctBy { it.url }

        val verified = verifyCandidatesByContent(rawCandidates.take(18), c)
            .distinctBy { it.url }
            .sortedWith(
                compareByDescending<SubLinkResult> { it.verifiedCount }
                    .thenByDescending { it.stars }
            )

        CrashAndLogStore.recordSearch(
            "ALL",
            customQuery,
            "COMPLETE",
            verified.size,
            0L,
            "candidates=${rawCandidates.size}, verified=${verified.size}"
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
        val ddgPool = defaultDdgQueries.shuffled().take(2)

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
        val candidates = filterNoiseResults(allGh + allDdg)
            .distinctBy { it.url }
            .shuffled()
            .take(18)

        val verified = verifyCandidatesByContent(candidates, c)
            .distinctBy { it.url }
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

        // Direct URL / Gist / DDG link check
        val body = fetchRawText(cleanUrl, client)
        if (body.isBlank()) return null
        val classified = SubscriptionContentParser.classifyAndParse(
            rawBody = body,
            sourceHint = "WEB",
            explicitSingleImport = false
        )
        if (!classified.isGenuineSubscription) return null

        return cand.copy(
            url = cleanUrl,
            description = "Verified ${classified.reason}",
            verifiedCount = classified.proxies.size,
            contentKind = classified.kind.name
        )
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
