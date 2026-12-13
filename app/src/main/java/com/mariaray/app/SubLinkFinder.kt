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
    val stars: Int = 0
)

object SubLinkFinder {
    private val defaultClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val NOISE_HOSTS = setOf(
        "youtube.com", "www.youtube.com", "youtu.be",
        "reddit.com", "www.reddit.com",
        "wikipedia.org", "en.wikipedia.org",
        "medium.com", "stackoverflow.com", "quora.com",
        "facebook.com", "twitter.com", "x.com", "instagram.com",
        "duckduckgo.com"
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
        val ghQueries = if (qTrim.isBlank()) defaultGithubQueries.take(4) else listOf(qTrim, "$qTrim clash")
        val ddgQueries = if (qTrim.isBlank()) defaultDdgQueries.take(3)
        else listOf("site:github.com $qTrim vless OR vmess OR clash", "$qTrim subscription raw")

        val ghDeferred = ghQueries.map { async(Dispatchers.IO) { searchGithub(it, c, sort = "stars", page = 1) } }
        val ddgDeferred = ddgQueries.map { async(Dispatchers.IO) { searchDDG(it, c) } }

        val gh = ghDeferred.awaitAll().flatten()
        val dd = ddgDeferred.awaitAll().flatten()

        val merged = filterNoiseResults(gh + dd).distinctBy { it.url }
        CrashAndLogStore.recordSearch("ALL", customQuery, "COMPLETE", merged.size, 0L, "gh=${gh.size}, ddg=${dd.size}")
        merged
    }

    /**
     * Randomized live discovery across GitHub + DDG before falling back to static curated lists.
     * Picks shuffled topics, randomized sort modes ('updated' vs 'stars'), and randomized pages.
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
            async(Dispatchers.IO) { searchGithub(q, c, sort = sort, page = page, perPage = 12) }
        }
        val ddgJobs = ddgPool.map { q ->
            async(Dispatchers.IO) { searchDDG(q, c) }
        }

        val allGh = ghJobs.awaitAll().flatten()
        val allDdg = ddgJobs.awaitAll().flatten()
        val combined = filterNoiseResults(allGh + allDdg)
            .distinctBy { it.url }
            .shuffled()
            .take(targetCount)

        CrashAndLogStore.recordSearch(
            "RANDOM_LIVE",
            pickedGh.joinToString("|").take(80),
            "OK",
            combined.size,
            System.currentTimeMillis() - t0
        )
        combined
    }

    private fun filterNoiseResults(list: List<SubLinkResult>): List<SubLinkResult> {
        return list.filter { r ->
            val host = r.url.substringAfter("://").substringBefore("/").lowercase()
            if (host in NOISE_HOSTS) return@filter false
            // Skip telegram results from general DDG search unless handled via verified tunnel
            if (host == "t.me" || host.endsWith(".t.me")) return@filter false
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
                    if (htmlUrl.isBlank()) null
                    else SubLinkResult(htmlUrl, fullName.ifBlank { htmlUrl }, "gh", desc, stars)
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
