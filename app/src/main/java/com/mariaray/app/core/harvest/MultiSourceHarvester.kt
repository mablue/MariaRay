package com.mariaray.app.core.harvest

import com.mariaray.app.SubFetcher
import com.mariaray.app.SubLinkFinder
import com.mariaray.app.SubLinkResult
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.data.local.SubscriptionSourceEntity
import com.mariaray.app.data.model.ParsedProxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class HarvestedProxy(
    val parsed: ParsedProxy,
    val sourceLabel: String
)

object MultiSourceHarvester {

    val DEFAULT_CURATED_SOURCES: List<SubscriptionSourceEntity> = listOf(
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/v2FreeHub/v2hub-configs/refs/heads/main/Sub-AutoUpdate",
            title = "v2FreeHub AutoUpdate",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Sub1.txt",
            title = "Barry-Far V2Ray Sub1",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/Eternity",
            title = "V2RayAggregator Eternity",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://github.com/Epodonios/v2ray-configs",
            title = "Epodonios V2Ray Configs",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://t.me/s/v2ray_configs_pool",
            title = "Telegram @v2ray_configs_pool",
            sourceType = "TELEGRAM"
        ),
        SubscriptionSourceEntity(
            url = "https://t.me/s/PrivateVPNs",
            title = "Telegram @PrivateVPNs",
            sourceType = "TELEGRAM"
        )
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun autoHarvest(
        customInput: String,
        enabledSources: List<SubscriptionSourceEntity>,
        onProgress: suspend (String) -> Unit
    ): List<HarvestedProxy> = coroutineScope {
        val byFingerprint = ConcurrentHashMap<String, HarvestedProxy>()

        fun collect(rawText: String, sourceLabel: String) {
            val uris = UnifiedConfigParser.extractAllUris(rawText)
            for (u in uris) {
                val parsed = UnifiedConfigParser.parse(u) ?: continue
                byFingerprint.putIfAbsent(parsed.fingerprint, HarvestedProxy(parsed, sourceLabel))
            }
        }

        // 1. Parse any user-provided input (raw configs, base64, URLs, GitHub repos)
        if (customInput.isNotBlank()) {
            onProgress("Parsing custom input & subscriptions...")
            val customLines = customInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val inlineText = customLines.filter { !it.startsWith("http://") && !it.startsWith("https://") }
                .joinToString("\n")
            if (inlineText.isNotBlank()) collect(inlineText, "Custom")

            customLines.filter { it.startsWith("http://") || it.startsWith("https://") }
                .map { url ->
                    async(Dispatchers.IO) {
                        withTimeoutOrNull(12_000) {
                            fetchUrlExpandingGithub(url, "Custom URL", ::collect)
                        }
                    }
                }.awaitAll()
        }

        // 2. Harvest enabled curated & saved sources in parallel
        val activeSources = if (enabledSources.isEmpty()) DEFAULT_CURATED_SOURCES else enabledSources
        onProgress("Harvesting ${activeSources.size} multi-source feeds...")
        activeSources.map { src ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(12_000) {
                    if (src.url.contains("t.me/s/")) {
                        val (html, _) = fetchText(src.url)
                        if (html.isNotBlank()) collect(html, src.title)
                    } else {
                        fetchUrlExpandingGithub(src.url, src.title, ::collect)
                    }
                }
            }
        }.awaitAll()

        // 3. If pool is still small (< 120), auto-query GitHub & DuckDuckGo live
        if (byFingerprint.size < 120) {
            onProgress("Expanding search via GitHub & web...")
            val discovered = withTimeoutOrNull(12_000) {
                SubLinkFinder.search("").take(4)
            }.orEmpty()
            discovered.map { res ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(10_000) {
                        fetchUrlExpandingGithub(res.url, "Search:${res.source}", ::collect)
                    }
                }
            }.awaitAll()
        }

        val list = byFingerprint.values.toList()
        com.mariaray.app.core.diagnostics.CrashAndLogStore.recordEvent(
            "HARVEST",
            "Completed auto-harvest: ${list.size} unique configs from ${activeSources.size} sources"
        )
        list
    }

    suspend fun advancedSearch(query: String): List<SubLinkResult> = coroutineScope {
        val t0 = System.currentTimeMillis()
        val base = SubLinkFinder.search(query)
        val tgQuery = query.trim().ifBlank { "v2ray" }
        val tgCandidate = if (tgQuery.matches(Regex("^[a-zA-Z0-9_]{4,32}$"))) {
            listOf(
                SubLinkResult(
                    url = "https://t.me/s/$tgQuery",
                    title = "Telegram Channel @$tgQuery",
                    source = "tg",
                    description = "Public Telegram web preview feed"
                )
            )
        } else {
            emptyList()
        }
        val merged = (tgCandidate + base).distinctBy { it.url }
        com.mariaray.app.core.diagnostics.CrashAndLogStore.recordSearch(
            "AdvancedSearch", query, "OK", merged.size, System.currentTimeMillis() - t0
        )
        merged
    }

    private fun fetchUrlExpandingGithub(
        url: String,
        label: String,
        collect: (String, String) -> Unit
    ) {
        if (SubFetcher.isGithubRepoUrl(url)) {
            val files = SubFetcher.discoverGithubSubUrls(url, client).take(6)
            for (rawUrl in files) {
                val (body, _) = fetchText(rawUrl, suppress404 = true)
                if (body.isNotBlank()) collect(body, label)
            }
        } else {
            val (body, code) = fetchText(url, suppress404 = url.contains("raw.githubusercontent.com"))
            if (body.isNotBlank()) {
                collect(body, label)
            } else if (code == 404 && url.contains("raw.githubusercontent.com")) {
                val m = Regex("""raw\.githubusercontent\.com/([^/]+)/([^/]+)/""").find(url)
                if (m != null) {
                    val repoUrl = "https://github.com/${m.groupValues[1]}/${m.groupValues[2]}"
                    val discovered = SubFetcher.discoverGithubSubUrls(repoUrl, client).take(6)
                    for (rawUrl in discovered) {
                        val (subBody, _) = fetchText(rawUrl, suppress404 = true)
                        if (subBody.isNotBlank()) collect(subBody, label)
                    }
                }
            }
        }
    }

    private fun fetchText(url: String, suppress404: Boolean = false): Pair<String, Int> {
        val t0 = System.currentTimeMillis()
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    resp.body?.string().orEmpty() to resp.code
                } else {
                    if (!(suppress404 && resp.code == 404)) {
                        com.mariaray.app.core.diagnostics.CrashAndLogStore.recordSearch(
                            "Feed", url.take(64), "HTTP_${resp.code}", 0, System.currentTimeMillis() - t0
                        )
                    }
                    "" to resp.code
                }
            }
        } catch (e: Exception) {
            com.mariaray.app.core.diagnostics.CrashAndLogStore.recordSearch(
                "Feed", url.take(64), "ERR", 0, System.currentTimeMillis() - t0, e.message.orEmpty()
            )
            "" to 0
        }
    }
}
