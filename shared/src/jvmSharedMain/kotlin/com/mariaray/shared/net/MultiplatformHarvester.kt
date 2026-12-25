package com.mariaray.shared.net

import com.mariaray.shared.harvest.BootstrapSubscriptions
import com.mariaray.shared.harvest.SubscriptionContentParser
import com.mariaray.shared.model.ParsedProxy
import com.mariaray.shared.model.SubLinkResult
import com.mariaray.shared.model.SubscriptionFeed
import com.mariaray.shared.util.MultiplatformUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random

data class VerifiedUrlInspection(
    val isValid: Boolean,
    val normalizedUrl: String,
    val title: String,
    val sourceType: String,
    val kindLabel: String,
    val proxies: List<ParsedProxy>,
    val reason: String
)

data class CoreReleaseInfo(
    val name: String,
    val latestTag: String,
    val publishedAt: String,
    val htmlUrl: String
)

data class GitHubDeviceCodeInfo(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSec: Int,
    val intervalSec: Int
)

data class HarvestedProxy(
    val parsed: ParsedProxy,
    val sourceLabel: String
)

object MultiplatformHarvester {
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    val DEFAULT_FEEDS: List<SubscriptionFeed> = BootstrapSubscriptions.ALL_FEEDS

    private val PROXY_TOPIC_KEYWORDS = listOf(
        "v2ray", "vless", "vmess", "trojan", "clash", "mihomo",
        "sing-box", "singbox", "shadowsocks", "xray", "hysteria",
        "hy2", "tuic", "wireguard", "proxy", "proxies", "vpn", "sub"
    )

    private val NOISE_HOSTS = setOf(
        "youtube.com", "www.youtube.com", "youtu.be", "reddit.com", "www.reddit.com",
        "wikipedia.org", "en.wikipedia.org", "medium.com", "stackoverflow.com",
        "quora.com", "facebook.com", "twitter.com", "x.com", "instagram.com", "duckduckgo.com"
    )

    private val randomTopicPool = listOf(
        "vless reality configs",
        "clash meta yaml subscription",
        "mihomo free proxies",
        "sing-box outbounds sub",
        "hysteria2 tuic vless configs",
        "v2ray free nodes sub",
        "xray subscription base64",
        "free clash proxies yaml"
    )

    val directClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun normalizeToFetchableUrl(url: String): String {
        val t = url.trim().substringBefore('#')
        val ghFileMatch = Regex(
            """^https?://(?:www\.)?github\.com/([^/]+)/([^/]+)/(?:blob|raw)/(?:refs/heads/)?([^?#]+)""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (ghFileMatch != null) {
            return "https://raw.githubusercontent.com/${ghFileMatch.groupValues[1]}/${ghFileMatch.groupValues[2]}/${ghFileMatch.groupValues[3]}"
        }
        val rawRefsMatch = Regex(
            """^https?://raw\.githubusercontent\.com/([^/]+)/([^/]+)/refs/heads/([^?#]+)""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (rawRefsMatch != null) {
            return "https://raw.githubusercontent.com/${rawRefsMatch.groupValues[1]}/${rawRefsMatch.groupValues[2]}/${rawRefsMatch.groupValues[3]}"
        }
        val gistMatch = Regex(
            """^https?://gist\.github\.com/([^/]+)/([a-fA-F0-9]+)(?:/(?:raw/?)?)?(?:\?.*)?$""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (gistMatch != null) {
            return "https://gist.githubusercontent.com/${gistMatch.groupValues[1]}/${gistMatch.groupValues[2]}/raw"
        }
        val pasteMatch = Regex(
            """^https?://(?:www\.)?pastebin\.com/(?!raw/|u/|archive|tools|doc)([A-Za-z0-9]{6,12})/?$""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (pasteMatch != null) {
            return "https://pastebin.com/raw/${pasteMatch.groupValues[1]}"
        }
        val rentryMatch = Regex(
            """^https?://(?:www\.)?(rentry\.(?:co|org))/([A-Za-z0-9_-]+)/?$""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (rentryMatch != null) {
            return "https://${rentryMatch.groupValues[1].lowercase()}/${rentryMatch.groupValues[2]}/raw"
        }
        val tgHandleMatch = Regex("""^@([A-Za-z0-9_]{4,36})$""").find(t)
        if (tgHandleMatch != null) {
            return "https://t.me/s/${tgHandleMatch.groupValues[1]}"
        }
        val tgUrlMatch = Regex("""^https?://t\.me/(?!s/)([A-Za-z0-9_]{4,36})/?$""").find(t)
        if (tgUrlMatch != null) {
            return "https://t.me/s/${tgUrlMatch.groupValues[1]}"
        }
        return t
    }

    fun canonicalDedupeKey(url: String): String {
        val norm = normalizeToFetchableUrl(url)
        val noFrag = norm.substringBefore('#').trim()
        val schemeStripped = noFrag
            .replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
            .replaceFirst(Regex("^www\\.", RegexOption.IGNORE_CASE), "")
        val hostPart = schemeStripped.substringBefore('/').lowercase()
        val rest = schemeStripped.substringAfter('/', "")
        val pathPart = rest.substringBefore('?').trimEnd('/')
        val queryRaw = rest.substringAfter('?', "")
        val filteredQuery = if (queryRaw.isBlank()) "" else {
            queryRaw.split('&')
                .filter { p ->
                    val k = p.substringBefore('=').lowercase()
                    k.isNotBlank() && k !in setOf("raw", "plain", "ref") && !k.startsWith("utm_")
                }
                .sorted()
                .joinToString("&")
        }
        val normalizedPath = when (hostPart) {
            "raw.githubusercontent.com", "github.com", "gist.githubusercontent.com" -> pathPart.lowercase()
            else -> pathPart
        }
        return buildString {
            append(hostPart)
            if (normalizedPath.isNotEmpty()) append('/').append(normalizedPath)
            if (filteredQuery.isNotEmpty()) append('?').append(filteredQuery)
        }
    }

    private fun isTelegramUrl(url: String): Boolean =
        Regex("""^https?://(?:www\.)?t\.me/""", RegexOption.IGNORE_CASE).containsMatchIn(url.trim())

    fun isGithubRepoUrl(url: String): Boolean {
        val normalized = normalizeToFetchableUrl(url).trim()
        if (normalized.contains("raw.githubusercontent.com") || normalized.contains("gist.github.com") || normalized.contains("api.github.com")) {
            return false
        }
        return Regex("""^https?://(?:www\.)?github\.com/[^/]+/[^/?#]+(?:/tree/[^?#]+)?/?(?:\?.*)?$""", RegexOption.IGNORE_CASE)
            .matches(normalized)
    }

    fun discoverGithubSubUrls(
        repoUrl: String,
        client: OkHttpClient = directClient,
        knownDefaultBranch: String? = null
    ): List<String> {
        return try {
            val m = Regex("""github\.com/([^/]+)/([^/?#]+)(?:/tree/(?:refs/heads/)?([^/?#]+)(?:/([^?#]+))?)?""", RegexOption.IGNORE_CASE)
                .find(repoUrl) ?: return emptyList()
            val user = m.groupValues[1]
            val repo = m.groupValues[2].removeSuffix(".git")
            val treeBranch = m.groupValues[3].takeIf { it.isNotBlank() }
            val treeSubpath = m.groupValues[4].trim('/').takeIf { it.isNotBlank() }

            var branch = treeBranch ?: knownDefaultBranch?.takeIf { it.isNotBlank() } ?: ""
            if (branch.isBlank()) {
                branch = "main"
                runCatching {
                    val infoReq = Request.Builder()
                        .url("https://api.github.com/repos/$user/$repo")
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "MariaRay")
                        .build()
                    client.newCall(infoReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val j = jsonParser.parseToJsonElement(readResponseBounded(resp, 64 * 1024)).jsonObject
                            branch = j["default_branch"]?.jsonPrimitive?.contentOrNull?.ifBlank { "main" } ?: "main"
                        }
                    }
                }
            }

            val subs = mutableListOf<String>()
            var apiTreeFailed = false
            for (b in listOf(branch, "main", "master").distinct()) {
                val treeReq = Request.Builder()
                    .url("https://api.github.com/repos/$user/$repo/git/trees/$b?recursive=1")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MariaRay")
                    .build()
                var gotTree = false
                client.newCall(treeReq).execute().use { resp ->
                    if (resp.code == 403 || resp.code == 429) {
                        apiTreeFailed = true
                        return@use
                    }
                    if (!resp.isSuccessful) return@use
                    val obj = jsonParser.parseToJsonElement(readResponseBounded(resp, 512 * 1024)).jsonObject
                    val tree = obj["tree"] as? JsonArray ?: return@use
                    gotTree = true
                    for (elem in tree) {
                        val item = elem as? JsonObject ?: continue
                        if (item["type"]?.jsonPrimitive?.contentOrNull != "blob") continue
                        val path = item["path"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (treeSubpath != null && !path.startsWith("$treeSubpath/", ignoreCase = true) && !path.equals(treeSubpath, ignoreCase = true)) {
                            continue
                        }
                        val size = item["size"]?.jsonPrimitive?.longOrNull ?: 0L
                        if (size > 20L && looksLikeSubFile(path)) {
                            subs.add("https://raw.githubusercontent.com/$user/$repo/$b/$path")
                        }
                    }
                }
                if (gotTree || apiTreeFailed) break
            }

            if (subs.isEmpty()) {
                val common = listOf(
                    "Sub1.txt", "Sub2.txt", "sub.txt", "sub", "Eternity",
                    "All_Configs_Sub.txt", "v2ray.txt", "configs.txt",
                    "clash.yaml", "clash.yml", "mihomo.yaml", "sing-box.json"
                )
                val prefix = treeSubpath?.let { "$it/" }.orEmpty()
                for (name in common) subs.add("https://raw.githubusercontent.com/$user/$repo/$branch/$prefix$name")
            }
            subs.distinctBy { canonicalDedupeKey(it) }.take(12)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun looksLikeSubFile(path: String): Boolean {
        val low = path.lowercase()
        val file = low.substringAfterLast('/')
        val excludedExt = listOf(".md", ".png", ".jpg", ".svg", ".py", ".go", ".rs", ".js", ".ts", ".kt", ".java", ".cpp", ".c", ".sh", ".gradle", ".lock")
        if (excludedExt.any { file.endsWith(it) }) return false
        if (low.startsWith(".") || low.contains("/.github/") || file == "license" || file.startsWith("readme")) return false
        val subTokens = listOf("sub", "v2ray", "vless", "vmess", "trojan", "clash", "mihomo", "singbox", "sing-box", "xray", "proxy", "proxies", "node", "nodes", "config", "configs", "eternity", "hy2", "hysteria", "tuic", "splite", "mix")
        val hasToken = subTokens.any { low.contains(it) }
        val ext = file.substringAfterLast('.', "")
        return hasToken && (ext in setOf("txt", "yaml", "yml", "json", "conf", "sub", "list") || !file.contains('.'))
    }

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

    private fun expandBeginnerQuery(raw: String, siteRegex: Regex): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        if (siteRegex.containsMatchIn(trimmed)) return trimmed
        val lowered = trimmed.lowercase()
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

    suspend fun searchVerifiedSubscriptions(
        customQuery: String,
        socksProxy: java.net.Proxy? = null,
        githubToken: String = ""
    ): List<SubLinkResult> = coroutineScope {
        val client = if (socksProxy != null) {
            directClient.newBuilder().proxy(socksProxy).build()
        } else directClient

        val siteRegex = Regex("""\bsite:[^\s]+""", RegexOption.IGNORE_CASE)
        val rawTrim = customQuery.trim()
        val qTrim = expandBeginnerQuery(rawTrim, siteRegex)
        val hasKw = PROXY_TOPIC_KEYWORDS.any { qTrim.contains(it, ignoreCase = true) }
        val hasSiteOperator = siteRegex.containsMatchIn(qTrim)
        val siteTargets = siteRegex.findAll(qTrim).map { it.value.substringAfter(':').lowercase() }.toList()
        val targetsNonGithubSite = hasSiteOperator && siteTargets.none { it.contains("github") }
        val ghCleanQuery = qTrim.replace(siteRegex, "").trim()

        val ghQueries = when {
            targetsNonGithubSite -> emptyList()
            qTrim.isBlank() -> listOf("v2ray subscription", "clash meta mihomo proxies", "sing-box vless reality configs", "xray configs")
            hasSiteOperator -> if (ghCleanQuery.isBlank()) listOf("v2ray subscription") else listOf(ghCleanQuery)
            hasKw -> listOf(qTrim, "$qTrim subscription")
            else -> listOf("$qTrim v2ray OR vless OR vmess OR trojan OR clash", "$qTrim sing-box OR mihomo OR proxies")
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
                if (!hasKw) {
                    add("$qTrim (vless OR vmess OR clash)")
                }
            }.distinct()
            hasKw -> listOf(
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

        val regexJobs = if (targetsNonGithubSite) emptyList() else {
            buildRegexPatterns(ghCleanQuery).map { pat -> async(Dispatchers.IO) { searchGrepAppRegex(pat, client) } }
        }
        val ghCodeJobs = if (!targetsNonGithubSite && githubToken.isNotBlank()) {
            buildGithubCodeQueries(ghCleanQuery).map { q -> async(Dispatchers.IO) { searchGithubCode(q, githubToken, client) } }
        } else {
            emptyList()
        }

        val ghJobs = ghQueries.mapIndexed { idx, q ->
            async(Dispatchers.IO) { searchGithub(q, client, sort = if (idx == 0) "stars" else "updated") }
        }
        val ddgJobs = ddgQueries.map { q -> async(Dispatchers.IO) { searchDDG(q, client) } }
        val tgJob = if (targetsNonGithubSite) null else async(Dispatchers.IO) { searchTelegramCandidates(qTrim, client) }

        val tgResults = tgJob?.await().orEmpty()
        val regexResults = regexJobs.awaitAll().flatten() + ghCodeJobs.awaitAll().flatten()
        val dedupedPool = (regexResults + tgResults + ddgJobs.awaitAll().flatten() + ghJobs.awaitAll().flatten())
            .filter { r ->
                val host = r.url.substringAfter("://").substringBefore('/').lowercase()
                host !in NOISE_HOSTS
            }
            .map { it.copy(url = normalizeToFetchableUrl(it.url)) }
            .distinctBy { canonicalDedupeKey(it.url) }

        val candidates = interleaveBySource(dedupedPool, maxCount = 26)

        val sem = Semaphore(5)
        candidates.map { cand ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    withTimeoutOrNull(8_500L) { verifyCandidateByContent(cand, client) }
                }
            }
        }.awaitAll()
            .filterNotNull()
            .sortedWith(compareByDescending<SubLinkResult> { it.verifiedCount }.thenByDescending { it.stars })
            .distinctBy { canonicalDedupeKey(it.url) }
    }

    private fun searchTelegramCandidates(query: String, client: OkHttpClient): List<SubLinkResult> {
        val out = mutableListOf<SubLinkResult>()
        val handleMatch = Regex("""^@?([A-Za-z0-9_]{4,36})$""").find(query.trim())
        if (handleMatch != null) {
            val h = handleMatch.groupValues[1]
            out += SubLinkResult(
                url = "https://t.me/s/$h",
                title = "Telegram @$h",
                source = "tg",
                description = "Public Telegram preview"
            )
        }
        val ddgTgQ = if (query.isBlank()) "site:t.me/s/ vless vmess trojan" else "site:t.me/s/ $query"
        searchDDG(ddgTgQ, client).take(6).forEach { r ->
            val norm = normalizeToFetchableUrl(r.url)
            if (isTelegramUrl(norm)) {
                out += r.copy(url = norm, source = "tg")
            }
        }
        return out.distinctBy { it.url }
    }

    suspend fun inspectAndVerifyUrl(
        rawUrl: String,
        suggestedTitle: String = "",
        suggestedType: String = "CUSTOM",
        proxy: java.net.Proxy? = null
    ): VerifiedUrlInspection = coroutineScope {
        val client = if (proxy != null) directClient.newBuilder().proxy(proxy).build() else directClient
        val normalized = normalizeToFetchableUrl(rawUrl.trim())
        if (!normalized.startsWith("http://", ignoreCase = true) && !normalized.startsWith("https://", ignoreCase = true)) {
            return@coroutineScope VerifiedUrlInspection(false, normalized, suggestedTitle, suggestedType, "INVALID", emptyList(), "Not HTTP(S) URL")
        }
        val title = suggestedTitle.ifBlank { normalized.substringAfter("://").take(42) }

        if (isGithubRepoUrl(normalized)) {
            val files = withTimeoutOrNull(10_000) { discoverGithubSubUrls(normalized, client).take(6) }.orEmpty()
            val byFp = ConcurrentHashMap<String, ParsedProxy>()
            val matched = mutableListOf<String>()
            var kind = "GITHUB"
            val sem = Semaphore(4)
            files.map { rawFile ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        withTimeoutOrNull(8_000) {
                            val (body, _) = fetchText(rawFile, client)
                            if (body.isBlank()) null
                            else {
                                val classified = SubscriptionContentParser.classifyAndParse(body, "GITHUB", false)
                                if (classified.isGenuineSubscription) rawFile to classified else null
                            }
                        }
                    }
                }
            }.awaitAll().filterNotNull().forEach { (url, classified) ->
                matched += url
                kind = classified.kind.name
                classified.proxies.forEach { byFp.putIfAbsent(it.fingerprint, it) }
            }

            return@coroutineScope if (byFp.isNotEmpty()) {
                val outUrl = if (matched.size == 1) matched.first() else normalized
                VerifiedUrlInspection(true, outUrl, title, suggestedType, kind, byFp.values.toList(), "${byFp.size} verified configs")
            } else {
                VerifiedUrlInspection(false, normalized, title, suggestedType, "NON_SUBSCRIPTION_NOISE", emptyList(), "No valid proxy subscription files found in repo")
            }
        }

        val (body, code) = withTimeoutOrNull(11_000) { fetchText(normalized, client) } ?: ("" to 0)
        if (body.isBlank()) {
            return@coroutineScope VerifiedUrlInspection(false, normalized, title, suggestedType, "HTTP_$code", emptyList(), if (code > 0) "HTTP $code" else "Unreachable")
        }
        val classified = SubscriptionContentParser.classifyAndParse(body, suggestedType, explicitSingleImport = false)
        if (classified.isGenuineSubscription) {
            return@coroutineScope VerifiedUrlInspection(true, normalized, title, suggestedType, classified.kind.name, classified.proxies, classified.reason)
        }
        // Hub webpage fallback: discover embedded raw/sub links inside the page & verify them
        val embedded = SubscriptionContentParser.extractEmbeddedSubLinks(body, normalized, maxLinks = 4)
            .map { normalizeToFetchableUrl(it) }
            .distinctBy { canonicalDedupeKey(it) }
            .filter { canonicalDedupeKey(it) != canonicalDedupeKey(normalized) }
        if (embedded.isNotEmpty()) {
            val byFp = ConcurrentHashMap<String, ParsedProxy>()
            val matched = mutableListOf<String>()
            var bestKind = "WEB"
            val sem = Semaphore(3)
            embedded.map { link ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        withTimeoutOrNull(8_000) {
                            val (subBody, _) = fetchText(link, client)
                            if (subBody.isBlank()) null
                            else {
                                val subClass = SubscriptionContentParser.classifyAndParse(
                                    subBody,
                                    if (link.contains("github")) "GITHUB" else "WEB",
                                    false
                                )
                                if (subClass.isGenuineSubscription) link to subClass else null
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
                val outUrl = if (matched.size == 1) matched.first() else normalized
                return@coroutineScope VerifiedUrlInspection(
                    true, outUrl, title, suggestedType, bestKind, byFp.values.toList(),
                    "${byFp.size} verified configs via ${matched.size} embedded link(s)"
                )
            }
        }
        VerifiedUrlInspection(false, normalized, title, suggestedType, classified.kind.name, emptyList(), classified.reason)
    }

    suspend fun autoHarvest(
        customInput: String,
        enabledFeeds: List<SubscriptionFeed>,
        onProgress: suspend (String) -> Unit = {}
    ): List<HarvestedProxy> = coroutineScope {
        val byFp = ConcurrentHashMap<String, HarvestedProxy>()
        fun collect(raw: String, label: String, hint: String, explicit: Boolean) {
            val classified = SubscriptionContentParser.classifyAndParse(raw, hint, explicit)
            if (!classified.isGenuineSubscription) return
            classified.proxies.forEach { byFp.putIfAbsent(it.fingerprint, HarvestedProxy(it, label)) }
        }

        if (customInput.isNotBlank()) {
            val lines = customInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val urls = lines.filter { it.startsWith("http://", true) || it.startsWith("https://", true) }
            val inline = lines.filterNot { it.startsWith("http://", true) || it.startsWith("https://", true) }.joinToString("\n")
            if (inline.isNotBlank()) collect(inline, "Custom", "INLINE", true)
            urls.map { u ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(10_000) {
                        val ins = inspectAndVerifyUrl(u, "Custom URL", "CUSTOM")
                        if (ins.isValid) ins.proxies.forEach { byFp.putIfAbsent(it.fingerprint, HarvestedProxy(it, "Custom URL")) }
                    }
                }
            }.awaitAll()
        }

        val primaryFeeds = if (enabledFeeds.isNotEmpty()) enabledFeeds else BootstrapSubscriptions.FAST_FEEDS
        onProgress("Harvesting ${primaryFeeds.size} verified GitHub raw feeds...")
        primaryFeeds.map { feed ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(10_000) {
                    val ins = inspectAndVerifyUrl(feed.url, feed.title, feed.sourceType)
                    if (ins.isValid) ins.proxies.forEach { byFp.putIfAbsent(it.fingerprint, HarvestedProxy(it, feed.title)) }
                }
            }
        }.awaitAll()

        if (enabledFeeds.isEmpty() && byFp.size < 150) {
            val bulkFeeds = BootstrapSubscriptions.ALL_FEEDS.drop(BootstrapSubscriptions.FAST_FEEDS.size).take(4)
            onProgress("Expanding with ${bulkFeeds.size} high-volume GitHub raw pools...")
            bulkFeeds.map { feed ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(12_000) {
                        val ins = inspectAndVerifyUrl(feed.url, feed.title, feed.sourceType)
                        if (ins.isValid) ins.proxies.forEach { byFp.putIfAbsent(it.fingerprint, HarvestedProxy(it, feed.title)) }
                    }
                }
            }.awaitAll()
        }

        if (byFp.size < 40) {
            onProgress("Topping up with live multi-source search...")
            val live = withTimeoutOrNull(12_000) { searchVerifiedSubscriptions(randomTopicPool.random()) }.orEmpty()
            live.take(6).map { res ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(9_000) {
                        val ins = inspectAndVerifyUrl(res.url, res.title, "LIVE")
                        if (ins.isValid) ins.proxies.forEach { byFp.putIfAbsent(it.fingerprint, HarvestedProxy(it, res.title)) }
                    }
                }
            }.awaitAll()
        }

        byFp.values.toList()
    }

    suspend fun checkLatestCoreReleases(): Result<List<CoreReleaseInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            listOf(
                fetchRelease("sing-box", "SagerNet/sing-box"),
                fetchRelease("Xray-core", "XTLS/Xray-core")
            )
        }
    }

    suspend fun requestGithubDeviceCode(clientId: String): Result<GitHubDeviceCodeInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://github.com/login/device/code")
                .header("Accept", "application/json")
                .post(FormBody.Builder().add("client_id", clientId.trim()).add("scope", "gist repo read:user").build())
                .build()
            directClient.newCall(req).execute().use { resp ->
                val obj = jsonParser.parseToJsonElement(readResponseBounded(resp, 64 * 1024)).jsonObject
                GitHubDeviceCodeInfo(
                    deviceCode = obj["device_code"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    userCode = obj["user_code"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    verificationUri = obj["verification_uri"]?.jsonPrimitive?.contentOrNull ?: "https://github.com/login/device",
                    expiresInSec = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 900,
                    intervalSec = obj["interval"]?.jsonPrimitive?.intOrNull ?: 5
                )
            }
        }
    }

    suspend fun pollGithubDeviceToken(clientId: String, info: GitHubDeviceCodeInfo): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val deadline = System.currentTimeMillis() + info.expiresInSec * 1000L
            var intervalMs = (info.intervalSec.coerceAtLeast(5)) * 1000L
            while (System.currentTimeMillis() < deadline) {
                delay(intervalMs)
                val req = Request.Builder()
                    .url("https://github.com/login/oauth/access_token")
                    .header("Accept", "application/json")
                    .post(
                        FormBody.Builder()
                            .add("client_id", clientId.trim())
                            .add("device_code", info.deviceCode)
                            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                            .build()
                    ).build()
                directClient.newCall(req).execute().use { resp ->
                    val obj = jsonParser.parseToJsonElement(readResponseBounded(resp, 64 * 1024)).jsonObject
                    val tok = obj["access_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (tok.isNotBlank()) return@runCatching tok
                    when (val err = obj["error"]?.jsonPrimitive?.contentOrNull.orEmpty()) {
                        "slow_down" -> intervalMs += 5000L
                        "expired_token", "access_denied" -> error("GitHub auth cancelled ($err)")
                    }
                }
            }
            error("Timed out waiting for GitHub login")
        }
    }

    suspend fun publishGist(token: String, content: String, encodeBase64: Boolean): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = if (encodeBase64) MultiplatformUtils.encodeBase64(content) else content
            val bodyJson = buildJsonObject {
                put("description", "MariaRay Filtered Subscription")
                put("public", false)
                put("files", buildJsonObject {
                    put("mariaray-sub.txt", buildJsonObject { put("content", payload) })
                })
            }.toString()
            val req = Request.Builder()
                .url("https://api.github.com/gists")
                .header("Authorization", "Bearer ${token.trim()}")
                .header("Accept", "application/vnd.github+json")
                .post(bodyJson.toRequestBody(JSON_MEDIA))
                .build()
            directClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Gist publish failed (${resp.code})")
                val obj = jsonParser.parseToJsonElement(readResponseBounded(resp, 128 * 1024)).jsonObject
                obj["files"]?.jsonObject?.get("mariaray-sub.txt")?.jsonObject?.get("raw_url")?.jsonPrimitive?.contentOrNull
                    ?: obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            }
        }
    }

    private fun verifyCandidateByContent(cand: SubLinkResult, client: OkHttpClient): SubLinkResult? {
        val cleanUrl = normalizeToFetchableUrl(cand.url)
        if (isGithubRepoUrl(cleanUrl)) {
            val files = discoverGithubSubUrls(cleanUrl, client, cand.defaultBranch)
            var bestUrl: String? = null
            var bestCount = 0
            var bestKind = ""
            var bestReason = ""
            for (raw in files.take(5)) {
                val (body, _) = fetchText(raw, client)
                if (body.isBlank()) continue
                val classified = SubscriptionContentParser.classifyAndParse(body, "GITHUB", false)
                if (classified.isGenuineSubscription && classified.proxies.size > bestCount) {
                    bestCount = classified.proxies.size
                    bestUrl = raw
                    bestKind = classified.kind.name
                    bestReason = classified.reason
                    if (bestCount >= 25) break
                }
            }
            if (bestCount <= 0 || bestUrl == null) return null
            val fileName = bestUrl.substringAfterLast('/').take(28)
            return cand.copy(
                url = bestUrl,
                title = "${cand.title} ($fileName)",
                description = "Verified $bestReason",
                verifiedCount = bestCount,
                contentKind = bestKind
            )
        }

        val (body, _) = fetchText(cleanUrl, client)
        if (body.isBlank()) return null
        val hint = if (isTelegramUrl(cleanUrl)) "TELEGRAM" else "WEB"
        val classified = SubscriptionContentParser.classifyAndParse(body, hint, false)
        if (classified.isGenuineSubscription) {
            return cand.copy(
                url = cleanUrl,
                description = "Verified ${classified.reason}",
                verifiedCount = classified.proxies.size,
                contentKind = classified.kind.name
            )
        }
        if (hint != "TELEGRAM") {
            val embedded = SubscriptionContentParser.extractEmbeddedSubLinks(body, cleanUrl, maxLinks = 4)
                .map { normalizeToFetchableUrl(it) }
                .distinctBy { canonicalDedupeKey(it) }
                .filter { canonicalDedupeKey(it) != canonicalDedupeKey(cleanUrl) }
            var bestUrl: String? = null
            var bestCount = 0
            var bestKind = ""
            var bestReason = ""
            for (emb in embedded) {
                val (subBody, _) = fetchText(emb, client)
                if (subBody.isBlank()) continue
                val subClass = SubscriptionContentParser.classifyAndParse(
                    subBody,
                    if (emb.contains("github")) "GITHUB" else "WEB",
                    false
                )
                if (subClass.isGenuineSubscription && subClass.proxies.size > bestCount) {
                    bestCount = subClass.proxies.size
                    bestUrl = emb
                    bestKind = subClass.kind.name
                    bestReason = subClass.reason
                    if (bestCount >= 25) break
                }
            }
            if (bestUrl != null && bestCount > 0) {
                return cand.copy(
                    url = bestUrl,
                    title = "${cand.title} (${bestUrl.substringAfterLast('/').take(24)})",
                    description = "Via webpage • Verified $bestReason",
                    verifiedCount = bestCount,
                    contentKind = bestKind
                )
            }
        }
        return null
    }

    private fun fetchRelease(name: String, repo: String): CoreReleaseInfo {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MariaRay")
            .build()
        return directClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) CoreReleaseInfo(name, "HTTP ${resp.code}", "", "https://github.com/$repo/releases")
            else {
                val j = jsonParser.parseToJsonElement(readResponseBounded(resp, 128 * 1024)).jsonObject
                CoreReleaseInfo(
                    name = name,
                    latestTag = j["tag_name"]?.jsonPrimitive?.contentOrNull ?: "unknown",
                    publishedAt = j["published_at"]?.jsonPrimitive?.contentOrNull.orEmpty().take(10),
                    htmlUrl = j["html_url"]?.jsonPrimitive?.contentOrNull ?: "https://github.com/$repo/releases"
                )
            }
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

    private fun searchGrepAppRegex(regexPattern: String, client: OkHttpClient): List<SubLinkResult> {
        val q = URLEncoder.encode(regexPattern, "UTF-8")
        val req = Request.Builder()
            .url("https://grep.app/api/search?q=$q&regexp=true")
            .header("Accept", "application/json")
            .header("User-Agent", "MariaRay")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val obj = jsonParser.parseToJsonElement(readResponseBounded(resp, 512 * 1024)).jsonObject
                val hits = obj["hits"]?.jsonObject?.get("hits")?.jsonArray ?: return emptyList()
                hits.mapNotNull { elem ->
                    val o = elem as? JsonObject ?: return@mapNotNull null
                    val repo = o["repo"]?.jsonObject?.get("raw")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val branch = o["branch"]?.jsonObject?.get("raw")?.jsonPrimitive?.contentOrNull?.ifBlank { "main" } ?: "main"
                    val path = o["path"]?.jsonObject?.get("raw")?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (repo.isBlank() || path.isBlank() || !isConfigLikeFilePath(path)) null
                    else SubLinkResult(
                        url = "https://raw.githubusercontent.com/$repo/$branch/$path",
                        title = "$repo (${path.substringAfterLast('/').take(24)})",
                        source = "regex",
                        description = "Regex match via grep.app",
                        defaultBranch = branch
                    )
                }.distinctBy { canonicalDedupeKey(it.url) }.take(8)
            }
        }.getOrDefault(emptyList())
    }

    private fun searchGithubCode(query: String, token: String, client: OkHttpClient): List<SubLinkResult> {
        val q = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://api.github.com/search/code?q=$q&sort=indexed&order=desc&per_page=12")
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer ${token.trim()}")
            .header("User-Agent", "MariaRay")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val obj = jsonParser.parseToJsonElement(readResponseBounded(resp, 512 * 1024)).jsonObject
                val items = obj["items"] as? JsonArray ?: return emptyList()
                items.mapNotNull { elem ->
                    val o = elem as? JsonObject ?: return@mapNotNull null
                    val htmlUrl = o["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val path = o["path"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val repo = o["repository"]?.jsonObject?.get("full_name")?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (htmlUrl.isBlank() || !isConfigLikeFilePath(path)) null
                    else SubLinkResult(
                        url = normalizeToFetchableUrl(htmlUrl),
                        title = "${repo.ifBlank { "github" }} (${path.substringAfterLast('/').take(24)})",
                        source = "gh-code",
                        description = "GitHub Code Search match"
                    )
                }.distinctBy { canonicalDedupeKey(it.url) }.take(8)
            }
        }.getOrDefault(emptyList())
    }

    private fun searchGithub(query: String, client: OkHttpClient, sort: String): List<SubLinkResult> {
        val q = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://api.github.com/search/repositories?q=$q&sort=$sort&order=desc&per_page=10")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MariaRay")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val obj = jsonParser.parseToJsonElement(readResponseBounded(resp, 512 * 1024)).jsonObject
                val items = obj["items"] as? JsonArray ?: return emptyList()
                items.mapNotNull { elem ->
                    val o = elem as? JsonObject ?: return@mapNotNull null
                    val htmlUrl = o["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (htmlUrl.isBlank()) null
                    else SubLinkResult(
                        url = htmlUrl,
                        title = o["full_name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { htmlUrl },
                        source = "gh",
                        description = o["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        stars = o["stargazers_count"]?.jsonPrimitive?.intOrNull ?: 0,
                        defaultBranch = o["default_branch"]?.jsonPrimitive?.contentOrNull?.ifBlank { "main" } ?: "main"
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun searchDDG(query: String, client: OkHttpClient): List<SubLinkResult> {
        val q = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val req = Request.Builder()
            .url("https://html.duckduckgo.com/html/?q=$q")
            .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = readResponseBounded(resp, 512 * 1024)
                val regex = Regex("""<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
                regex.findAll(body).mapNotNull { m ->
                    val raw = m.groupValues[1].trim()
                    val title = m.groupValues[2].replace(Regex("<[^>]+>"), "").trim()
                    val real = when {
                        raw.startsWith("//duckduckgo.com/l/") && raw.contains("uddg=") ->
                            runCatching { URLDecoder.decode(raw.substringAfter("uddg=").substringBefore("&"), "UTF-8") }.getOrNull()
                        raw.startsWith("//") -> "https:$raw"
                        raw.startsWith("http") -> raw
                        else -> null
                    }
                    real?.let { SubLinkResult(it, title.ifBlank { it }, "ddg", "") }
                }.toList()
            }
        }.getOrDefault(emptyList())
    }

    private fun fetchText(url: String, client: OkHttpClient): Pair<String, Int> = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
        client.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) readResponseBounded(resp) to resp.code
            else "" to resp.code
        }
    }.getOrDefault("" to 0)

    fun readResponseBounded(resp: Response, maxBytes: Int = 1_572_864): String {
        val body = resp.body ?: return ""
        return runCatching {
            body.byteStream().use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (total < maxBytes) {
                    val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toString("UTF-8")
            }
        }.getOrDefault("")
    }
}
