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

    fun isGithubRepoUrl(url: String): Boolean {
        if (url.contains("raw.githubusercontent.com")) return false
        if (url.contains("gist.github.com")) return false
        if (url.contains("api.github.com")) return false
        return Regex("""^https?://github\.com/[^/]+/[^/?#]+/?(?:\?.*)?$""").matches(url)
    }

    fun discoverGithubSubUrls(repoUrl: String, client: OkHttpClient): List<String> {
        return try {
            val m = Regex("""github\.com/([^/]+)/([^/?#]+)""").find(repoUrl) ?: return emptyList()
            val user = m.groupValues[1]
            val repo = m.groupValues[2].removeSuffix(".git")

            // Try common default branches directly if /repos fails or rate-limits
            var branch = "main"
            try {
                val infoReq = Request.Builder()
                    .url("https://api.github.com/repos/$user/$repo")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MariaRay")
                    .build()
                client.newCall(infoReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = SubscriptionContentParser.readResponseBounded(resp, 128 * 1024)
                        branch = JSONObject(body).optString("default_branch", "main").ifBlank { "main" }
                    }
                }
            } catch (_: Exception) {}

            val treeUrls = listOf(branch, "master").distinct()
            val subs = mutableListOf<String>()
            for (b in treeUrls) {
                val treeReq = Request.Builder()
                    .url("https://api.github.com/repos/$user/$repo/git/trees/$b?recursive=1")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MariaRay")
                    .build()
                var gotTree = false
                client.newCall(treeReq).execute().use { resp ->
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
                        if (size > 2_000_000L) continue
                        if (!looksLikeSubFile(path)) continue
                        subs.add("https://raw.githubusercontent.com/$user/$repo/$b/$path")
                    }
                }
                if (gotTree) break
            }
            // Prioritize Clash YAML, Sing-Box JSON, and Sub files near repo root
            subs.sortedBy { p ->
                val depth = p.count { it == '/' }
                val low = p.lowercase()
                val bonus = when {
                    low.contains("sub") || low.contains("clash") || low.contains("mihomo") || low.contains("sing") -> 0
                    low.endsWith(".yaml") || low.endsWith(".yml") || low.endsWith(".txt") -> 1
                    else -> 2
                }
                depth * 10 + bonus
            }.take(16)
        } catch (_: Exception) { emptyList() }
    }

    private fun looksLikeSubFile(path: String): Boolean {
        val lower = path.lowercase()
        val fileName = lower.substringAfterLast('/')
        if (lower.contains("/.") || fileName.startsWith(".")) return false
        if (lower.contains("readme") || lower.contains("license") || lower.contains("package") ||
            lower.contains("contributing") || lower.contains("changelog") || lower.contains("node_modules") ||
            lower.endsWith(".md") || lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".svg") ||
            lower.endsWith(".py") || lower.endsWith(".js") || lower.endsWith(".ts") || lower.endsWith(".sh")
        ) return false

        val supportedExt = lower.endsWith(".txt") || lower.endsWith(".yaml") || lower.endsWith(".yml") ||
            lower.endsWith(".json") || lower.endsWith(".conf") || lower.endsWith(".list") || !fileName.contains('.')

        if (!supportedExt) return false

        val tokens = listOf(
            "sub", "clash", "mihomo", "sing", "v2ray", "vmess", "vless",
            "trojan", "shadowsocks", "xray", "hysteria", "tuic", "nodes",
            "proxy", "proxies", "config", "all", "free", "eternity"
        )
        if (tokens.any { lower.contains(it) }) return true
        return lower.count { it == '/' } <= 2 && (lower.endsWith(".txt") || lower.endsWith(".yaml") || lower.endsWith(".yml"))
    }

    private fun fetch(url: String, client: OkHttpClient): String {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
        return client.newCall(req).execute().use { SubscriptionContentParser.readResponseBounded(it) }
    }
}
