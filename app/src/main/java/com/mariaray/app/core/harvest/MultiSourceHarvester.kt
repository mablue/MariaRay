package com.mariaray.app.core.harvest

import android.content.Context
import com.mariaray.app.SubFetcher
import com.mariaray.app.SubLinkFinder
import com.mariaray.app.SubLinkResult
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.fuzzy.FuzzyCircleEngine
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

data class VerifiedUrlInspection(
    val isValid: Boolean,
    val normalizedUrl: String,
    val title: String,
    val sourceType: String,
    val kindLabel: String,
    val proxies: List<ParsedProxy>,
    val reason: String
)

object MultiSourceHarvester {

    val FAST_BOOTSTRAP_SOURCES: List<SubscriptionSourceEntity> = listOf(
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/super-sub.txt",
            title = "MatinGhanbari Super-Sub",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Sub1.txt",
            title = "Barry-Far Sub1",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/Eternity",
            title = "V2RayAggregator Eternity",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/ShatakVPN/ConfigForge-V2Ray/main/configs/vless.txt",
            title = "ConfigForge VLESS",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/filtered/subs/vless.txt",
            title = "MatinGhanbari VLESS",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/filtered/subs/hysteria2.txt",
            title = "MatinGhanbari Hysteria2",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/filtered/subs/trojan.txt",
            title = "MatinGhanbari Trojan",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/miladtahanian/V2RayCFGDumper/main/sub.txt",
            title = "V2RayCFGDumper Sub",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/EternityAir",
            title = "V2RayAggregator EternityAir",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Splitted-By-Protocol/trojan.txt",
            title = "Barry-Far Trojan",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/filtered/subs/ss.txt",
            title = "MatinGhanbari Shadowsocks",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/peasoft/NoMoreWalls/master/snippets/nodes.meta.yml",
            title = "NoMoreWalls Meta YAML",
            sourceType = "CURATED"
        )
    )

    val DEFAULT_CURATED_SOURCES: List<SubscriptionSourceEntity> = FAST_BOOTSTRAP_SOURCES + listOf(
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/v2FreeHub/v2hub-configs/main/Sub-AutoUpdate",
            title = "v2FreeHub AutoUpdate",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/all_sub.txt",
            title = "MatinGhanbari All-Sub",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/sub_merge.txt",
            title = "V2RayAggregator Merge",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/ShatakVPN/ConfigForge-V2Ray/main/configs/all.txt",
            title = "ConfigForge All",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Splitted-By-Protocol/vless.txt",
            title = "Barry-Far VLESS Pool",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Splitted-By-Protocol/vmess.txt",
            title = "Barry-Far VMess Pool",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/NiREvil/vless/main/sub/SSTime",
            title = "NiREvil SSTime",
            sourceType = "CURATED"
        ),
        SubscriptionSourceEntity(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/All_Configs_Sub.txt",
            title = "Barry-Far All Configs",
            sourceType = "CURATED"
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

        // 2. Harvest user's enabled sources (ordered by historical performance rank) OR live discover
        if (enabledSources.isNotEmpty()) {
            val rankedSources = SourceRankStore.rankSources(context, enabledSources)
            val nonTgSources = rankedSources.filterNot { isTelegramUrl(it.url) }
            val tgSources = rankedSources.filter { isTelegramUrl(it.url) }

            if (nonTgSources.isNotEmpty()) {
                onProgress("Harvesting ${nonTgSources.size} active subscription feeds...")
                nonTgSources.map { src ->
                    async(Dispatchers.IO) {
                        val feedAdded = AtomicInteger(0)
                        val started = System.currentTimeMillis()
                        withTimeoutOrNull(11_000) {
                            fetchUrlExpandingGithub(
                                url = src.url,
                                label = src.title,
                                sourceHint = src.sourceType,
                                httpClient = directClient
                            ) { raw, lbl, hint, explicit ->
                                val c = collectClassified(raw, lbl, hint, explicit)
                                feedAdded.addAndGet(c)
                                c
                            }
                        }
                        val elapsed = (System.currentTimeMillis() - started).toInt().coerceAtLeast(1)
                        SourceRankStore.recordOutcome(
                            context = context,
                            url = src.url,
                            label = src.title,
                            verifiedCount = feedAdded.get(),
                            avgLatencyMs = if (feedAdded.get() > 0) elapsed else -1
                        )
                        FuzzyCircleEngine.recordSourceSignal(
                            context = context,
                            urlOrLabel = src.url,
                            verifiedCount = feedAdded.get(),
                            avgLatencyMs = if (feedAdded.get() > 0) elapsed else -1
                        )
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
            // Instant bootstrap from verified GitHub raw feeds first (fast filtered tier -> bulk pools),
            // then expand with Fuzzy Circle parallel search only if the pool is still small.
            val fastBatch = FAST_BOOTSTRAP_SOURCES.take(8)
            onProgress("Loading ${fastBatch.size} verified GitHub raw feeds...")
            val bootSem = Semaphore(6)
            fastBatch.map { src ->
                async(Dispatchers.IO) {
                    bootSem.withPermit {
                        val feedAdded = AtomicInteger(0)
                        val started = System.currentTimeMillis()
                        withTimeoutOrNull(9_000) {
                            fetchUrlExpandingGithub(
                                url = src.url,
                                label = src.title,
                                sourceHint = src.sourceType,
                                httpClient = directClient
                            ) { raw, lbl, hint, explicit ->
                                val c = collectClassified(raw, lbl, hint, explicit)
                                feedAdded.addAndGet(c)
                                c
                            }
                        }
                        val elapsed = (System.currentTimeMillis() - started).toInt().coerceAtLeast(1)
                        SourceRankStore.recordOutcome(
                            context = context,
                            url = src.url,
                            label = src.title,
                            verifiedCount = feedAdded.get(),
                            avgLatencyMs = if (feedAdded.get() > 0) elapsed else -1
                        )
                        FuzzyCircleEngine.recordSourceSignal(
                            context = context,
                            urlOrLabel = src.url,
                            verifiedCount = feedAdded.get(),
                            avgLatencyMs = if (feedAdded.get() > 0) elapsed else -1
                        )
                    }
                }
            }.awaitAll()

            if (byFingerprint.size < 120) {
                val bulkBatch = DEFAULT_CURATED_SOURCES.drop(FAST_BOOTSTRAP_SOURCES.size).take(4)
                onProgress("Expanding with ${bulkBatch.size} high-volume GitHub raw pools...")
                bulkBatch.map { src ->
                    async(Dispatchers.IO) {
                        bootSem.withPermit {
                            withTimeoutOrNull(11_000) {
                                fetchUrlExpandingGithub(
                                    url = src.url,
                                    label = src.title,
                                    sourceHint = src.sourceType,
                                    httpClient = directClient,
                                    collect = ::collectClassified
                                )
                            }
                        }
                    }
                }.awaitAll()
            }

            if (byFingerprint.size < 80) {
                val triedIds = mutableSetOf<String>()
                for (wave in 0 until 2) {
                    val fuzzyResults = withTimeoutOrNull(14_000) {
                        SubLinkFinder.fuzzyParallelDiscover(
                            context = context,
                            httpClient = directClient,
                            targetCount = 16,
                            batchSize = 8,
                            waveIndex = wave,
                            excludeQueryIds = triedIds,
                            onTriedQueries = { triedIds.addAll(it) },
                            onStep = onProgress
                        )
                    }.orEmpty()

                    if (fuzzyResults.isNotEmpty()) {
                        onProgress("Validating ${fuzzyResults.size} fuzzy-discovered feeds...")
                        val sem = Semaphore(6)
                        fuzzyResults.shuffled().map { res ->
                            async(Dispatchers.IO) {
                                sem.withPermit {
                                    val added = withTimeoutOrNull(9_000) {
                                        var localAdded = 0
                                        fetchUrlExpandingGithub(
                                            url = res.url,
                                            label = "Live:${res.source}",
                                            sourceHint = "WEB",
                                            httpClient = directClient
                                        ) { raw, lbl, hint, explicit ->
                                            val c = collectClassified(raw, lbl, hint, explicit)
                                            localAdded += c
                                            c
                                        }
                                        localAdded
                                    } ?: 0
                                    FuzzyCircleEngine.recordSourceSignal(context, res.url, verifiedCount = added)
                                }
                            }
                        }.awaitAll()
                    }
                    if (byFingerprint.size >= 40) break
                }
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
        }

        // 3. If enabled sources yielded a small pool (< 80), top up via fuzzy parallel discovery
        if (enabledSources.isNotEmpty() && byFingerprint.size < 80) {
            onProgress("Pool small (${byFingerprint.size}) — expanding on Fuzzy Circle...")
            val extra = withTimeoutOrNull(12_000) {
                SubLinkFinder.fuzzyParallelDiscover(
                    context = context,
                    httpClient = directClient,
                    targetCount = 12,
                    batchSize = 6,
                    waveIndex = 0
                )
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

    /**
     * Quickly fetches genuine configs from ONE subscription source (or GitHub repo / hub page),
     * registering its canonical key with [SourceRankStore] for downstream verification feedback.
     */
    suspend fun fetchSingleSourceConfigs(
        url: String,
        title: String,
        sourceType: String = "WEB",
        context: Context? = null,
        utlsFingerprint: String = "chrome",
        timeoutMs: Long = 7_500L
    ): List<HarvestedProxy> = coroutineScope {
        val byFp = ConcurrentHashMap<String, HarvestedProxy>()
        SourceRankStore.ensureLoaded(context)
        SourceRankStore.registerSourceLabel(url, title)

        val collectFn: (String, String, String, Boolean) -> Int = { rawText, sourceLabel, hint, explicit ->
            val classified = SubscriptionContentParser.classifyAndParse(
                rawBody = rawText,
                sourceHint = hint,
                explicitSingleImport = explicit
            )
            if (!classified.isGenuineSubscription) 0
            else {
                var added = 0
                for (p in classified.proxies) {
                    if (byFp.putIfAbsent(p.fingerprint, HarvestedProxy(p, sourceLabel)) == null) {
                        added++
                    }
                }
                added
            }
        }

        if (isTelegramUrl(url)) {
            val tunnel = withTimeoutOrNull(6_000L) {
                HarvestTunnelHelper.acquireVerifiedTelegramTunnel(context, utlsFingerprint)
            }
            if (tunnel != null) {
                try {
                    withTimeoutOrNull(timeoutMs) {
                        val (html, _) = fetchText(url, tunnel.okHttpClient, suppress404 = true)
                        if (html.isNotBlank()) collectFn(html, title, "TELEGRAM", false)
                    }
                } finally {
                    tunnel.close()
                }
            }
        } else {
            withTimeoutOrNull(timeoutMs) {
                fetchUrlExpandingGithub(
                    url = url,
                    label = title,
                    sourceHint = sourceType,
                    httpClient = directClient,
                    collect = collectFn
                )
            }
        }
        byFp.values.toList()
    }

    suspend fun discoverLiveCandidates(
        context: Context? = null,
        targetCount: Int = 14,
        waveIndex: Int = 0,
        excludeQueryIds: Set<String> = emptySet(),
        githubToken: String = "",
        onTriedQueries: (List<String>) -> Unit = {},
        onStep: suspend (String) -> Unit = {}
    ): List<SubLinkResult> =
        withTimeoutOrNull(13_000L) {
            SubLinkFinder.fuzzyParallelDiscover(
                context = context,
                httpClient = directClient,
                githubToken = githubToken,
                targetCount = targetCount,
                batchSize = 8,
                waveIndex = waveIndex,
                excludeQueryIds = excludeQueryIds,
                onTriedQueries = onTriedQueries,
                onStep = onStep
            )
        }.orEmpty()

    suspend fun advancedSearch(
        query: String,
        context: Context? = null,
        utlsFingerprint: String = "chrome",
        githubToken: String = ""
    ): List<SubLinkResult> = coroutineScope {
        val t0 = System.currentTimeMillis()
        val base = SubLinkFinder.search(query, directClient, githubToken = githubToken)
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
                                description = "Tunneled via ${tunnel.description} • ${classified.reason}",
                                verifiedCount = classified.proxies.size,
                                contentKind = classified.kind.name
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

        val merged = (tgCandidate + base).distinctBy { SubFetcher.canonicalDedupeKey(it.url) }
        CrashAndLogStore.recordSearch(
            "AdvancedSearch", query, "OK", merged.size, System.currentTimeMillis() - t0
        )
        merged
    }

    suspend fun inspectAndVerifyUrl(
        rawUrl: String,
        suggestedTitle: String = "",
        suggestedType: String = "CUSTOM",
        context: Context? = null,
        utlsFingerprint: String = "chrome"
    ): VerifiedUrlInspection = coroutineScope {
        val trimmed = rawUrl.trim()
        val normalized = SubFetcher.normalizeToFetchableUrl(trimmed)
        if (!normalized.startsWith("http://", ignoreCase = true) &&
            !normalized.startsWith("https://", ignoreCase = true)
        ) {
            return@coroutineScope VerifiedUrlInspection(
                isValid = false,
                normalizedUrl = normalized,
                title = suggestedTitle.ifBlank { trimmed.take(40) },
                sourceType = suggestedType,
                kindLabel = "INVALID",
                proxies = emptyList(),
                reason = "Not an HTTP(S) URL"
            )
        }

        val resolvedTitle = suggestedTitle.ifBlank {
            normalized.substringAfter("://").take(42)
        }

        if (isTelegramUrl(normalized)) {
            val tunnel = withTimeoutOrNull(10_000) {
                HarvestTunnelHelper.acquireVerifiedTelegramTunnel(context, utlsFingerprint)
            } ?: return@coroutineScope VerifiedUrlInspection(
                isValid = false,
                normalizedUrl = normalized,
                title = resolvedTitle,
                sourceType = "TELEGRAM",
                kindLabel = "NO_TUNNEL",
                proxies = emptyList(),
                reason = "Telegram requires active VPN or working cached proxy"
            )
            return@coroutineScope try {
                val (html, code) = fetchText(normalized, tunnel.okHttpClient, suppress404 = false)
                if (html.isBlank()) {
                    VerifiedUrlInspection(
                        isValid = false,
                        normalizedUrl = normalized,
                        title = resolvedTitle,
                        sourceType = "TELEGRAM",
                        kindLabel = "HTTP_$code",
                        proxies = emptyList(),
                        reason = if (code > 0) "HTTP $code" else "Unreachable via Telegram tunnel"
                    )
                } else {
                    val classified = SubscriptionContentParser.classifyAndParse(
                        rawBody = html,
                        sourceHint = "TELEGRAM",
                        explicitSingleImport = false
                    )
                    if (classified.isGenuineSubscription && classified.proxies.isNotEmpty()) {
                        VerifiedUrlInspection(
                            isValid = true,
                            normalizedUrl = normalized,
                            title = resolvedTitle,
                            sourceType = "TELEGRAM",
                            kindLabel = classified.kind.name,
                            proxies = classified.proxies,
                            reason = classified.reason
                        )
                    } else {
                        VerifiedUrlInspection(
                            isValid = false,
                            normalizedUrl = normalized,
                            title = resolvedTitle,
                            sourceType = "TELEGRAM",
                            kindLabel = classified.kind.name,
                            proxies = emptyList(),
                            reason = classified.reason
                        )
                    }
                }
            } finally {
                tunnel.close()
            }
        }

        if (SubFetcher.isGithubRepoUrl(normalized)) {
            val files = withTimeoutOrNull(10_000) {
                SubFetcher.discoverGithubSubUrls(normalized, directClient).take(6)
            }.orEmpty()
            val byFp = ConcurrentHashMap<String, ParsedProxy>()
            val matchedUrls = mutableListOf<String>()
            var bestKind = "GITHUB"
            val sem = Semaphore(4)
            val perFile = files.map { rawFileUrl ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        withTimeoutOrNull(8_000) {
                            val (body, _) = fetchText(rawFileUrl, directClient, suppress404 = true)
                            if (body.isBlank()) null
                            else {
                                val classified = SubscriptionContentParser.classifyAndParse(
                                    rawBody = body,
                                    sourceHint = "GITHUB",
                                    explicitSingleImport = false
                                )
                                if (classified.isGenuineSubscription && classified.proxies.isNotEmpty()) {
                                    rawFileUrl to classified
                                } else null
                            }
                        }
                    }
                }
            }.awaitAll().filterNotNull()

            for ((fileUrl, classified) in perFile) {
                matchedUrls += fileUrl
                bestKind = classified.kind.name
                for (p in classified.proxies) {
                    byFp.putIfAbsent(p.fingerprint, p)
                }
            }

            return@coroutineScope if (byFp.isNotEmpty()) {
                val targetUrl = if (matchedUrls.size == 1) matchedUrls.first() else normalized
                VerifiedUrlInspection(
                    isValid = true,
                    normalizedUrl = targetUrl,
                    title = resolvedTitle,
                    sourceType = suggestedType.ifBlank { "GITHUB" },
                    kindLabel = bestKind,
                    proxies = byFp.values.toList(),
                    reason = "${byFp.size} verified configs across ${matchedUrls.size} file(s)"
                )
            } else {
                VerifiedUrlInspection(
                    isValid = false,
                    normalizedUrl = normalized,
                    title = resolvedTitle,
                    sourceType = suggestedType.ifBlank { "GITHUB" },
                    kindLabel = "NON_SUBSCRIPTION_NOISE",
                    proxies = emptyList(),
                    reason = "No valid proxy subscription files found in repo"
                )
            }
        }

        val (body, code) = withTimeoutOrNull(11_000) {
            fetchText(normalized, directClient, suppress404 = false)
        } ?: ("" to 0)
        if (body.isBlank()) {
            return@coroutineScope VerifiedUrlInspection(
                isValid = false,
                normalizedUrl = normalized,
                title = resolvedTitle,
                sourceType = suggestedType,
                kindLabel = "HTTP_$code",
                proxies = emptyList(),
                reason = if (code > 0) "HTTP $code" else "Failed to download URL"
            )
        }
        val classified = SubscriptionContentParser.classifyAndParse(
            rawBody = body,
            sourceHint = suggestedType.ifBlank { "WEB" },
            explicitSingleImport = false
        )
        if (classified.isGenuineSubscription && classified.proxies.isNotEmpty()) {
            return@coroutineScope VerifiedUrlInspection(
                isValid = true,
                normalizedUrl = normalized,
                title = resolvedTitle,
                sourceType = suggestedType,
                kindLabel = classified.kind.name,
                proxies = classified.proxies,
                reason = classified.reason
            )
        }

        // Hub webpage fallback: follow embedded raw/sub links inside the page & verify by content
        val embeddedLinks = SubscriptionContentParser.extractEmbeddedSubLinks(body, normalized, maxLinks = 4)
            .map { SubFetcher.normalizeToFetchableUrl(it) }
            .distinctBy { SubFetcher.canonicalDedupeKey(it) }
            .filter { SubFetcher.canonicalDedupeKey(it) != SubFetcher.canonicalDedupeKey(normalized) }

        if (embeddedLinks.isNotEmpty()) {
            val byFp = ConcurrentHashMap<String, ParsedProxy>()
            val matched = mutableListOf<String>()
            var bestKind = "WEB"
            val sem = Semaphore(3)
            embeddedLinks.map { link ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        withTimeoutOrNull(8_000) {
                            val (subBody, _) = fetchText(link, directClient, suppress404 = true)
                            if (subBody.isBlank()) null
                            else {
                                val subClass = SubscriptionContentParser.classifyAndParse(
                                    rawBody = subBody,
                                    sourceHint = if (link.contains("github")) "GITHUB" else "WEB",
                                    explicitSingleImport = false
                                )
                                if (subClass.isGenuineSubscription && subClass.proxies.isNotEmpty()) link to subClass else null
                            }
                        }
                    }
                }
            }.awaitAll().filterNotNull().forEach { (link, subClass) ->
                matched += link
                bestKind = subClass.kind.name
                subClass.proxies.forEach { byFp.putIfAbsent(it.fingerprint, it) }
            }
            if (byFp.isNotEmpty()) {
                return@coroutineScope VerifiedUrlInspection(
                    isValid = true,
                    normalizedUrl = if (matched.size == 1) matched.first() else normalized,
                    title = resolvedTitle,
                    sourceType = suggestedType,
                    kindLabel = bestKind,
                    proxies = byFp.values.toList(),
                    reason = "${byFp.size} verified configs via ${matched.size} embedded link(s)"
                )
            }
        }

        return@coroutineScope VerifiedUrlInspection(
            isValid = false,
            normalizedUrl = normalized,
            title = resolvedTitle,
            sourceType = suggestedType,
            kindLabel = classified.kind.name,
            proxies = emptyList(),
            reason = classified.reason
        )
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
        val cleanUrl = SubFetcher.normalizeToFetchableUrl(url)
        if (SubFetcher.isGithubRepoUrl(cleanUrl)) {
            val files = SubFetcher.discoverGithubSubUrls(cleanUrl, httpClient).take(8)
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
            val isExplicitDirect = sourceHint.equals("CURATED", ignoreCase = true)
            val (body, code) = fetchText(cleanUrl, httpClient, suppress404 = cleanUrl.contains("raw.githubusercontent.com"))
            if (body.isNotBlank()) {
                val added = collect(body, label, sourceHint, isExplicitDirect)
                if (added == 0 && !isExplicitDirect && !isTelegramUrl(cleanUrl)) {
                    val embedded = SubscriptionContentParser.extractEmbeddedSubLinks(body, cleanUrl, maxLinks = 4)
                        .map { SubFetcher.normalizeToFetchableUrl(it) }
                        .distinctBy { SubFetcher.canonicalDedupeKey(it) }
                        .filter { SubFetcher.canonicalDedupeKey(it) != SubFetcher.canonicalDedupeKey(cleanUrl) }
                    if (embedded.isNotEmpty()) {
                        val sem = Semaphore(3)
                        embedded.map { emb ->
                            async(Dispatchers.IO) {
                                sem.withPermit {
                                    val (subBody, _) = fetchText(emb, httpClient, suppress404 = true)
                                    if (subBody.isNotBlank()) collect(subBody, label, "WEB", false)
                                }
                            }
                        }.awaitAll()
                    }
                }
            } else if (code == 404 && cleanUrl.contains("raw.githubusercontent.com")) {
                val m = Regex("""raw\.githubusercontent\.com/([^/]+)/([^/]+)/""").find(cleanUrl)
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
