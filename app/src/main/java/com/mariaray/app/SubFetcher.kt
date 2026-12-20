package com.mariaray.app

import com.mariaray.app.core.harvest.SubscriptionContentParser
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

object SubFetcher {
    val SCHEMES = listOf("ss://", "vmess://", "vless://", "trojan://", "hy2://", "hysteria2://", "tuic://", "wg://", "wireguard://")

    fun decodeB64(s: String): String? = try {
        var t = s.replace('-', '+').replace('_', '/')
            .replace("\n", "").replace("\r", "").replace(" ", "")
        while (t.length % 4 != 0) t += "="
        String(android.util.Base64.decode(t, android.util.Base64.DEFAULT), Charsets.UTF_8)
    } catch (_: Exception) { null }

    fun fetchAll(input: String, client: OkHttpClient): List<String> {
        val out = mutableListOf<String>()
        for (line in input.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                isGithubRepoUrl(line) -> {
                    for (u in discoverGithubSubUrls(line, client)) {
                        try {
                            val body = fetch(u, client)
                            out += SubscriptionContentParser.classifyAndParse(body, "GITHUB", explicitSingleImport = true)
                                .proxies.map { it.rawUri }
                        } catch (_: Exception) {}
                    }
                }
                line.startsWith("http://") || line.startsWith("https://") -> {
                    try {
                        val body = fetch(line, client)
                        out += SubscriptionContentParser.classifyAndParse(body, "URL", explicitSingleImport = true)
                            .proxies.map { it.rawUri }
                    } catch (_: Exception) {}
                }
                SCHEMES.any { line.startsWith(it, ignoreCase = true) } -> out += line
                else -> {
                    out += SubscriptionContentParser.classifyAndParse(line, "INLINE", explicitSingleImport = true)
                        .proxies.map { it.rawUri }
                }
            }
        }
        return out.distinct()
    }

    fun parseSubscriptionText(body: String): List<String> =
        SubscriptionContentParser.classifyAndParse(body, "TEXT", explicitSingleImport = true)
            .proxies.map { it.rawUri }

    fun normalizeToFetchableUrl(url: String): String {
        val t = url.trim().substringBefore('#')
        // Convert github.com/user/repo/(blob|raw)/(refs/heads/)?branch/path -> raw.githubusercontent.com/user/repo/branch/path
        val ghFileMatch = Regex(
            """^https?://(?:www\.)?github\.com/([^/]+)/([^/]+)/(?:blob|raw)/(?:refs/heads/)?([^?#]+)""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (ghFileMatch != null) {
            return "https://raw.githubusercontent.com/${ghFileMatch.groupValues[1]}/${ghFileMatch.groupValues[2]}/${ghFileMatch.groupValues[3]}"
        }
        // Normalize raw.githubusercontent.com/user/repo/refs/heads/branch/path -> .../branch/path
        val rawRefsMatch = Regex(
            """^https?://raw\.githubusercontent\.com/([^/]+)/([^/]+)/refs/heads/([^?#]+)""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (rawRefsMatch != null) {
            return "https://raw.githubusercontent.com/${rawRefsMatch.groupValues[1]}/${rawRefsMatch.groupValues[2]}/${rawRefsMatch.groupValues[3]}"
        }
        // Convert gist.github.com/user/id -> gist.githubusercontent.com/user/id/raw
        val gistMatch = Regex(
            """^https?://gist\.github\.com/([^/]+)/([a-fA-F0-9]+)(?:/(?:raw/?)?)?(?:\?.*)?$""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (gistMatch != null) {
            return "https://gist.githubusercontent.com/${gistMatch.groupValues[1]}/${gistMatch.groupValues[2]}/raw"
        }
        // Convert pastebin.com/id -> pastebin.com/raw/id
        val pasteMatch = Regex(
            """^https?://(?:www\.)?pastebin\.com/(?!raw/|u/|archive|tools|doc)([A-Za-z0-9]{6,12})/?$""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (pasteMatch != null) {
            return "https://pastebin.com/raw/${pasteMatch.groupValues[1]}"
        }
        // Convert rentry.co|org/id -> rentry.co|org/id/raw
        val rentryMatch = Regex(
            """^https?://(?:www\.)?(rentry\.(?:co|org))/([A-Za-z0-9_-]+)/?$""",
            RegexOption.IGNORE_CASE
        ).find(t)
        if (rentryMatch != null) {
            return "https://${rentryMatch.groupValues[1].lowercase()}/${rentryMatch.groupValues[2]}/raw"
        }
        return t
    }

    /**
     * Produces a canonical URL key so duplicates like github.com/blob, github.com/raw,
     * raw.githubusercontent.com/refs/heads/..., ?raw=true, http vs https, or case differences collapse to one entry.
     */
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

    fun isGithubRepoUrl(url: String): Boolean {
        val normalized = normalizeToFetchableUrl(url).trim()
        if (normalized.contains("raw.githubusercontent.com")) return false
        if (normalized.contains("gist.github.com")) return false
        if (normalized.contains("api.github.com")) return false
        return Regex("""^https?://(?:www\.)?github\.com/[^/]+/[^/?#]+(?:/tree/[^?#]+)?/?(?:\?.*)?$""", RegexOption.IGNORE_CASE)
            .matches(normalized)
    }

    fun discoverGithubSubUrls(
        repoUrl: String,
        client: OkHttpClient,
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
                try {
                    val infoReq = Request.Builder()
                        .url("https://api.github.com/repos/$user/$repo")
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "MariaRay")
                        .build()
                    client.newCall(infoReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = SubscriptionContentParser.readResponseBounded(resp, 64 * 1024)
                            branch = JSONObject(body).optString("default_branch", "main").ifBlank { "main" }
                        }
                    }
                } catch (_: Exception) {}
            }

            val treeBranches = listOf(branch, "main", "master").distinct()
            val subs = mutableListOf<String>()
            var apiTreeFailed = false
            for (b in treeBranches) {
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
                    val body = SubscriptionContentParser.readResponseBounded(resp, 512 * 1024)
                    val tree = JSONObject(body).optJSONArray("tree") ?: return@use
                    gotTree = true
                    for (i in 0 until tree.length()) {
                        val item = tree.optJSONObject(i) ?: continue
                        if (item.optString("type") != "blob") continue
                        val path = item.optString("path", "")
                        if (path.isBlank()) continue
                        if (treeSubpath != null && !path.startsWith("$treeSubpath/", ignoreCase = true) && !path.equals(treeSubpath, ignoreCase = true)) {
                            continue
                        }
                        val size = item.optLong("size", 0L)
                        if (size <= 20L || size > 2_000_000L) continue
                        if (!looksLikeSubFile(path)) continue
                        subs.add("https://raw.githubusercontent.com/$user/$repo/$b/$path")
                    }
                }
                if (gotTree || apiTreeFailed) break
            }

            // If GitHub tree API is rate-limited, fall back to direct raw.githubusercontent.com common paths
            if (subs.isEmpty()) {
                val commonFiles = listOf(
                    "Sub1.txt", "sub.txt", "all.txt", "v2ray.txt", "nodes.txt",
                    "clash.yaml", "sub.yaml", "mihomo.yaml", "sing-box.json", "Eternity"
                )
                val targetBranch = branch.ifBlank { "main" }
                val prefix = treeSubpath?.let { "$it/" }.orEmpty()
                commonFiles.forEach { f ->
                    subs.add("https://raw.githubusercontent.com/$user/$repo/$targetBranch/$prefix$f")
                }
            }

            // Prioritize explicit sub/clash/mihomo/sing files first
            subs.distinctBy { canonicalDedupeKey(it) }.sortedBy { p ->
                val depth = p.count { it == '/' }
                val low = p.lowercase()
                val bonus = when {
                    low.contains("sub") || low.contains("clash") || low.contains("mihomo") ||
                        low.contains("sing") || low.contains("vless") || low.contains("v2ray") -> 0
                    low.endsWith(".yaml") || low.endsWith(".yml") || low.endsWith(".txt") -> 2
                    else -> 4
                }
                depth * 10 + bonus
            }.take(12)
        } catch (_: Exception) { emptyList() }
    }

    private fun looksLikeSubFile(path: String): Boolean {
        val lower = path.lowercase()
        val fileName = lower.substringAfterLast('/')
        if (lower.startsWith(".") || lower.contains("/.") || fileName.startsWith(".")) return false
        val ignoredSubstrings = listOf(
            "readme", "license", "licence", "package", "contributing", "changelog",
            "node_modules", "cmakelists", "requirements", "robots", "humans", "authors",
            "contributors", "notice", "version", "changes", "todo", "security",
            "docker-compose", "pubspec", "mkdocs", "tsconfig", "eslint", "prettier",
            "cargo", "gemfile", "podfile", "build.gradle", "settings.gradle", "pom.xml",
            "translation", "locale", "test", "spec", "doc/", "docs/", "github/", "workflow"
        )
        if (ignoredSubstrings.any { lower.contains(it) }) return false

        val badExts = listOf(
            ".md", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico",
            ".py", ".js", ".ts", ".tsx", ".jsx", ".sh", ".bat", ".ps1",
            ".c", ".cpp", ".h", ".rs", ".go", ".java", ".kt", ".swift", ".dart",
            ".css", ".scss", ".html", ".htm", ".xml", ".toml", ".lock", ".pdf", ".zip"
        )
        if (badExts.any { lower.endsWith(it) }) return false

        val supportedExt = lower.endsWith(".txt") || lower.endsWith(".yaml") || lower.endsWith(".yml") ||
            lower.endsWith(".json") || lower.endsWith(".conf") || lower.endsWith(".list") || !fileName.contains('.')

        if (!supportedExt) return false

        val proxyTokens = listOf(
            "sub", "subscription", "clash", "mihomo", "sing", "v2ray", "vmess", "vless",
            "trojan", "shadowsocks", "xray", "hysteria", "hy2", "tuic", "nodes",
            "proxy", "proxies", "config", "eternity", "warp", "wireguard", "base64", "free"
        )
        return proxyTokens.any { lower.contains(it) }
    }

    private fun fetch(url: String, client: OkHttpClient): String {
        val target = normalizeToFetchableUrl(url)
        val req = Request.Builder().url(target).header("User-Agent", "Mozilla/5.0").build()
        return client.newCall(req).execute().use { SubscriptionContentParser.readResponseBounded(it) }
    }
}
