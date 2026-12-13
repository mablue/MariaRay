package com.mariaray.app.core.harvest

import android.content.Context
import com.mariaray.app.SubFetcher
import com.mariaray.app.SubLinkFinder
import com.mariaray.app.SubLinkResult
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.data.local.SubscriptionSourceEntity
import com.mariaray.app.data.model.ParsedProxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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

    private val directClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun autoHarvest(
        customInput: String,
        enabledSources: List<SubscriptionSourceEntity>,
        context: Context? = null,
        utlsFingerprint: String = "chrome",
        onProgress: suspend (String) -> Unit
    ): List<HarvestedProxy> = coroutineScope {
        val byFingerprint = ConcurrentHashMap<String, HarvestedProxy>()
        val genuineFeedHits = AtomicInteger(0)

        fun collectClassified(
            rawText: String,
            sourceLabel: String,
            sourceHint: String = "WEB",
            explicitSingleImport: Boolean = false
        ): Int {
            val classified = SubscriptionContentParser.classifyAndParse(
                rawBody = rawText,
                sourceHint = sourceHint,
                explicitSingleImport = explicitSingleImport
            )
            if (!classified.isGenuineSubscription) {
                if (rawText.length > 80) {
                    CrashAndLogStore.recordEvent("HARVEST_SKIP", "$sourceLabel: ${classified.reason}")
                }
                return 0
            }
            var added = 0
            for (parsed in classified.proxies) {
                if (byFingerprint.putIfAbsent(parsed.fingerprint, HarvestedProxy(parsed, sourceLabel)) == null) {
                    added++
                }
            }
            if (classified.proxies.isNotEmpty()) genuineFeedHits.incrementAndGet()
            return added
        }

        // 1. Parse any user-provided input (raw configs, Clash YAML, Sing-Box JSON, Base64, URLs, GitHub repos)
        val customTgUrls = mutableListOf<String>()
        if (customInput.isNotBlank()) {
            onProgress("Parsing custom input & subscriptions...")
            val customLines = customInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val urlLines = customLines.filter { it.startsWith("http://") || it.startsWith("https://") }
            val inlineText = customLines.filterNot { it.startsWith("http://") || it.startsWith("https://") }
                .joinToString("\n")
            if (inlineText.isNotBlank()) {
                collectClassified(inlineText, "Custom", "INLINE", explicitSingleImport = true)
            }

            val nonTgCustom = urlLines.filterNot { isTelegramUrl(it) }
            customTgUrls.addAll(urlLines.filter { isTelegramUrl(it) })

            nonTgCustom.map { url ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(11_000) {
                        fetchUrlExpandingGithub(url, "Custom URL", "WEB", directClient, ::collectClassified)
                    }
                }
            }.awaitAll()
        }

        // 2. Harvest user's enabled sources OR run randomized live discovery first if sources were cleared
        if (enabledSources.isNotEmpty()) {
            val nonTgSources = enabledSources.filterNot { isTelegramUrl(it.url) }
            val tgSources = enabledSources.filter { isTelegramUrl(it.url) }

            if (nonTgSources.isNotEmpty()) {
                onProgress("Harvesting ${nonTgSources.size} active subscription feeds...")
                nonTgSources.map { src ->
                    async(Dispatchers.IO) {
                        withTimeoutOrNull(11_000) {
                            fetchUrlExpandingGithub(src.url, src.title, src.sourceType, directClient, ::collectClassified)
                        }
                    }
                }.awaitAll()
            }

            if (tgSources.isNotEmpty() || customTgUrls.isNotEmpty()) {
                harvestTelegramSafely(
                    tgUrls = tgSources.map { it.url to it.title } + customTgUrls.map { it to "Custom TG" },
                    context = context,
                    utlsFingerprint = utlsFingerprint,
                    onProgress = onProgress,
                    collectClassified = ::collectClassified
                )
            }
        } else {
            // User cleared/deleted sources: FIRST search live randomized subscriptions (10-20 feeds)
            // instead of blindly snapping back to static defaults!
            onProgress("Sources empty — running randomized live discovery...")
            val randomResults = withTimeoutOrNull(14_000) {
                SubLinkFinder.randomizedLiveDiscover(httpClient = directClient, targetCount = 18)
            }.orEmpty()

            if (randomResults.isNotEmpty()) {
                onProgress("Validating ${randomResults.size} newly discovered feeds...")
                val sem = Semaphore(6)
                randomResults.map { res ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            withTimeoutOrNull(10_000) {
                                fetchUrlExpandingGithub(
                                    url = res.url,
                                    label = "Live:${res.source}",
                                    sourceHint = "WEB",
                                    httpClient = directClient,
                                    collect = ::collectClassified
                                )
                            }
                        }
                    }
                }.awaitAll()
            }

            if (customTgUrls.isNotEmpty()) {
                harvestTelegramSafely(
                    tgUrls = customTgUrls.map { it to "Custom TG" },
                    context = context,
                    utlsFingerprint = utlsFingerprint,
                    onProgress = onProgress,
                    collectClassified = ::collectClassified
                )
            }

            // ONLY fall back to static defaults if randomized live discovery found ZERO valid configs
            if (byFingerprint.isEmpty()) {
                onProgress("Live search returned 0 valid configs — falling back to built-in curated feeds...")
                val nonTgFallback = DEFAULT_CURATED_SOURCES.filterNot { isTelegramUrl(it.url) }
                val tgFallback = DEFAULT_CURATED_SOURCES.filter { isTelegramUrl(it.url) }
                nonTgFallback.map { src ->
                    async(Dispatchers.IO) {
                        withTimeoutOrNull(11_000) {
                            fetchUrlExpandingGithub(src.url, src.title, src.sourceType, directClient, ::collectClassified)
                        }
                    }
                }.awaitAll()

                if (byFingerprint.isEmpty() && tgFallback.isNotEmpty()) {
                    harvestTelegramSafely(
                        tgUrls = tgFallback.map { it.url to it.title },
                        context = context,
                        utlsFingerprint = utlsFingerprint,
                        onProgress = onProgress,
                        collectClassified = ::collectClassified
                    )
                }
            }
        }

        // 3. If enabled sources yielded a small pool (< 80), top up via live randomized discovery
        if (enabledSources.isNotEmpty() && byFingerprint.size < 80) {
            onProgress("Pool small (${byFingerprint.size}) — discovering additional live feeds...")
            val extra = withTimeoutOrNull(12_000) {
                SubLinkFinder.randomizedLiveDiscover(httpClient = directClient, targetCount = 12)
            }.orEmpty()
            val sem = Semaphore(5)
            extra.map { res ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        withTimeoutOrNull(9_000) {
                            fetchUrlExpandingGithub(res.url, "Live:${res.source}", "WEB", directClient, ::collectClassified)
                        }
                    }
                }
            }.awaitAll()
        }

        val list = byFingerprint.values.toList()
        CrashAndLogStore.recordEvent(
            "HARVEST",
            "Completed auto-harvest: ${list.size} unique configs across ${genuineFeedHits.get()} genuine feeds (enabled=${enabledSources.size})"
        )
        list
    }

    suspend fun advancedSearch(
        query: String,
        context: Context? = null,
        utlsFingerprint: String = "chrome"
    ): List<SubLinkResult> = coroutineScope {
        val t0 = System.currentTimeMillis()
        val base = SubLinkFinder.search(query, directClient)
        val tgQuery = query.trim().ifBlank { "v2ray" }

        val tgCandidate = if (tgQuery.matches(Regex("^[a-zA-Z0-9_]{4,32}$"))) {
            val tunnel = withTimeoutOrNull(9_000) {
                HarvestTunnelHelper.acquireVerifiedTelegramTunnel(context, utlsFingerprint)
            }
            if (tunnel != null) {
                try {
                    val tgUrl = "https://t.me/s/$tgQuery"
                    val (html, code) = fetchText(tgUrl, tunnel.okHttpClient, suppress404 = true)
                    val classified = SubscriptionContentParser.classifyAndParse(html, sourceHint = "TELEGRAM")
                    if (code in 200..299 && classified.isGenuineSubscription) {
                        listOf(
                            SubLinkResult(
                                url = tgUrl,
                                title = "Telegram @$tgQuery (${classified.proxies.size} configs)",
                                source = "tg",
                                description = "Tunneled via ${tunnel.description} • ${classified.reason}"
                            )
                        )
                    } else {
                        CrashAndLogStore.recordSearch(
                            "Telegram", tgQuery, "NO_CONFIGS_HTTP_$code", 0, System.currentTimeMillis() - t0
                        )
                        emptyList()
                    }
                } finally {
                    tunnel.close()
                }
            } else {
                CrashAndLogStore.recordSearch(
                    "Telegram", tgQuery, "SKIPPED_NO_TUNNEL", 0, System.currentTimeMillis() - t0
                )
                emptyList()
            }
        } else {
            emptyList()
        }

        val merged = (tgCandidate + base).distinctBy { it.url }
        CrashAndLogStore.recordSearch(
            "AdvancedSearch", query, "OK", merged.size, System.currentTimeMillis() - t0
        )
        merged
    }

    private suspend fun harvestTelegramSafely(
        tgUrls: List<Pair<String, String>>,
        context: Context?,
        utlsFingerprint: String,
        onProgress: suspend (String) -> Unit,
        collectClassified: (String, String, String, Boolean) -> Int
    ) = coroutineScope {
        if (tgUrls.isEmpty()) return@coroutineScope
        onProgress("Verifying tunnel for ${tgUrls.size} Telegram feeds...")
        val tunnel = withTimeoutOrNull(10_000) {
            HarvestTunnelHelper.acquireVerifiedTelegramTunnel(context, utlsFingerprint)
        }
        if (tunnel == null) {
            onProgress("Telegram skipped (requires active VPN or working cached proxy)")
            return@coroutineScope
        }
        try {
            onProgress("Fetching Telegram feeds via ${tunnel.description}...")
            tgUrls.map { (url, label) ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(10_000) {
                        val (html, _) = fetchText(url, tunnel.okHttpClient, suppress404 = false)
                        if (html.isNotBlank()) {
                            collectClassified(html, label, "TELEGRAM", false)
                        }
                    }
                }
            }.awaitAll()
        } finally {
            tunnel.close()
        }
    }

    private suspend fun fetchUrlExpandingGithub(
        url: String,
        label: String,
        sourceHint: String,
        httpClient: OkHttpClient,
        collect: (String, String, String, Boolean) -> Int
    ) = coroutineScope {
        if (SubFetcher.isGithubRepoUrl(url)) {
            val files = SubFetcher.discoverGithubSubUrls(url, httpClient).take(8)
            val sem = Semaphore(4)
            files.map { rawUrl ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        val (body, _) = fetchText(rawUrl, httpClient, suppress404 = true)
                        if (body.isNotBlank()) collect(body, label, "GITHUB", false)
                    }
                }
            }.awaitAll()
        } else {
            val isExplicitDirect = sourceHint.equals("CURATED", ignoreCase = true) ||
                url.contains("raw.githubusercontent.com") ||
                url.contains("gist.githubusercontent.com")
            val (body, code) = fetchText(url, httpClient, suppress404 = url.contains("raw.githubusercontent.com"))
            if (body.isNotBlank()) {
                collect(body, label, sourceHint, isExplicitDirect)
            } else if (code == 404 && url.contains("raw.githubusercontent.com")) {
                val m = Regex("""raw\.githubusercontent\.com/([^/]+)/([^/]+)/""").find(url)
                if (m != null) {
                    val repoUrl = "https://github.com/${m.groupValues[1]}/${m.groupValues[2]}"
                    val discovered = SubFetcher.discoverGithubSubUrls(repoUrl, httpClient).take(8)
                    val sem = Semaphore(4)
                    discovered.map { rawUrl ->
                        async(Dispatchers.IO) {
                            sem.withPermit {
                                val (subBody, _) = fetchText(rawUrl, httpClient, suppress404 = true)
                                if (subBody.isNotBlank()) collect(subBody, label, "GITHUB", false)
                            }
                        }
                    }.awaitAll()
                }
            }
        }
    }

    private fun fetchText(
        url: String,
        httpClient: OkHttpClient = directClient,
        suppress404: Boolean = false
    ): Pair<String, Int> {
        val t0 = System.currentTimeMillis()
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    SubscriptionContentParser.readResponseBounded(resp) to resp.code
                } else {
                    if (!(suppress404 && resp.code == 404)) {
                        CrashAndLogStore.recordSearch(
                            "Feed", url.take(64), "HTTP_${resp.code}", 0, System.currentTimeMillis() - t0
                        )
                    }
                    "" to resp.code
                }
            }
        } catch (e: Exception) {
            CrashAndLogStore.recordSearch(
                "Feed", url.take(64), "ERR", 0, System.currentTimeMillis() - t0, e.message.orEmpty()
            )
            "" to 0
        }
    }

    private fun isTelegramUrl(url: String): Boolean {
        val low = url.lowercase()
        return low.contains("://t.me/") || low.contains(".t.me/")
    }
}
