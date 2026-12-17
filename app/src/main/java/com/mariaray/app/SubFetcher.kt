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
        val t = url.trim()
        // Convert https://github.com/user/repo/blob/branch/path -> https://raw.githubusercontent.com/user/repo/branch/path
        val blobMatch = Regex("""^https?://github\.com/([^/]+)/([^/]+)/blob/([^?#]+)""").find(t)
        if (blobMatch != null) {
            return "https://raw.githubusercontent.com/${blobMatch.groupValues[1]}/${blobMatch.groupValues[2]}/${blobMatch.groupValues[3]}"
        }
        return t
    }

    fun isGithubRepoUrl(url: String): Boolean {
        val normalized = url.trim()
        if (normalized.contains("raw.githubusercontent.com")) return false
        if (normalized.contains("gist.github.com")) return false
        if (normalized.contains("api.github.com")) return false
        return Regex("""^https?://github\.com/[^/]+/[^/?#]+/?(?:\?.*)?$""").matches(normalized)
    }

    fun discoverGithubSubUrls(
        repoUrl: String,
        client: OkHttpClient,
        knownDefaultBranch: String? = null
    ): List<String> {
        return try {
            val m = Regex("""github\.com/([^/]+)/([^/?#]+)""").find(repoUrl) ?: return emptyList()
            val user = m.groupValues[1]
            val repo = m.groupValues[2].removeSuffix(".git")

            var branch = knownDefaultBranch?.takeIf { it.isNotBlank() } ?: ""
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
                commonFiles.forEach { f ->
                    subs.add("https://raw.githubusercontent.com/$user/$repo/$targetBranch/$f")
                }
            }

            // Prioritize explicit sub/clash/mihomo/sing files first
            subs.distinct().sortedBy { p ->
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
