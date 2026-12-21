package com.mariaray.shared.harvest

import com.mariaray.shared.model.ParsedProxy
import com.mariaray.shared.parser.UnifiedConfigParser
import com.mariaray.shared.util.MultiplatformUtils
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

enum class SubscriptionContentKind {
    CLASH_YAML,
    SINGBOX_JSON,
    BASE64_SUB,
    URI_LIST,
    NON_SUBSCRIPTION_NOISE
}

data class ClassifiedSubscription(
    val kind: SubscriptionContentKind,
    val proxies: List<ParsedProxy>,
    val reason: String
) {
    val isGenuineSubscription: Boolean
        get() = kind != SubscriptionContentKind.NON_SUBSCRIPTION_NOISE && proxies.isNotEmpty()
}

object SubscriptionContentParser {
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    private val PLACEHOLDER_HOSTS = setOf(
        "example.com", "example.org", "example.net", "yourdomain.com", "your-domain.com",
        "domain.com", "mydomain.com", "server.com", "yourserver.com", "myserver.com",
        "your_server", "your-server.com", "host", "ip", "server", "address", "hostname",
        "1.2.3.4", "127.0.0.1", "0.0.0.0", "localhost", "test.com", "foo.com", "bar.com",
        "demo.com", "sample.com", "mysite.com", "website.com", "xxx.com"
    )

    private val PLACEHOLDER_SECRETS = setOf(
        "your-uuid", "your_uuid", "uuid-here", "password-here", "your-password",
        "your_password", "changeme", "<uuid>", "<password>", "xxxxxxxx-xxxx",
        "11111111-1111-1111-1111-111111111111", "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
        "12345678-1234-1234-1234-123456781234", "abcdef12-3456"
    )

    private val CODE_OR_DOC_MARKERS = listOf(
        "```", "## ", "### ", "import ", "func ", "def ", "class ", "const ", "function ",
        "return ", "public static", "curl -", "git clone", "npm install", "pip install",
        "docker run", "how to configure", "tutorial", "documentation", "example config"
    )

    private val IGNORED_LINK_EXTS = listOf(
        ".png", ".jpg", ".jpeg", ".gif", ".svg", ".webp", ".ico", ".bmp",
        ".css", ".js", ".mjs", ".map", ".woff", ".woff2", ".ttf", ".eot",
        ".mp4", ".mp3", ".webm", ".avi", ".pdf", ".zip", ".tar", ".gz", ".rar",
        ".apk", ".exe", ".msi", ".dmg", ".deb", ".rpm"
    )

    private val IGNORED_LINK_HOSTS = setOf(
        "facebook.com", "twitter.com", "x.com", "instagram.com", "youtube.com", "youtu.be",
        "tiktok.com", "linkedin.com", "pinterest.com", "reddit.com", "wikipedia.org",
        "fonts.googleapis.com", "fonts.gstatic.com", "cdnjs.cloudflare.com",
        "cdn.jsdelivr.net", "googletagmanager.com", "google-analytics.com",
        "w3.org", "schema.org", "apple.com", "play.google.com"
    )

    fun classifyAndParse(
        rawBody: String,
        sourceHint: String = "WEB",
        explicitSingleImport: Boolean = false
    ): ClassifiedSubscription {
        val trimmed = rawBody.trim()
        if (trimmed.isBlank()) {
            return ClassifiedSubscription(SubscriptionContentKind.NON_SUBSCRIPTION_NOISE, emptyList(), "Empty body")
        }

        val isHtmlDoc = looksLikeHtmlDocument(trimmed)
        val isTelegram = sourceHint.equals("TELEGRAM", ignoreCase = true)

        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val sbProxies = parseSingBoxJsonToProxies(trimmed)
            if (sbProxies.isNotEmpty()) {
                return ClassifiedSubscription(
                    kind = SubscriptionContentKind.SINGBOX_JSON,
                    proxies = sbProxies,
                    reason = "Sing-Box JSON (${sbProxies.size} nodes)"
                )
            }
        }

        if (looksLikeClashYaml(trimmed)) {
            val clashProxies = parseClashYamlToProxies(trimmed)
            if (clashProxies.isNotEmpty()) {
                return ClassifiedSubscription(
                    kind = SubscriptionContentKind.CLASH_YAML,
                    proxies = clashProxies,
                    reason = "Clash/Mihomo YAML (${clashProxies.size} nodes)"
                )
            }
        }

        val htmlBlocks = if (isHtmlDoc) extractStructuredHtmlBlocks(trimmed) else emptyList()
        val normalizedText = if (isHtmlDoc) stripAndDecodeHtml(trimmed) else trimmed
        val isDocNoise = !isTelegram && !explicitSingleImport && looksLikeMarkdownOrCodeNoise(normalizedText)

        if (isHtmlDoc && htmlBlocks.isNotEmpty()) {
            val sbAgg = LinkedHashMap<String, ParsedProxy>()
            for (block in htmlBlocks) {
                val jsonCandidate = extractEmbeddedJsonObject(block, "\"outbounds\"") ?: continue
                parseSingBoxJsonToProxies(jsonCandidate).forEach {
                    if (!sbAgg.containsKey(it.fingerprint)) sbAgg[it.fingerprint] = it
                }
            }
            val minStructReq = if (explicitSingleImport || isTelegram) 1 else 2
            if (sbAgg.size >= minStructReq) {
                return ClassifiedSubscription(
                    kind = SubscriptionContentKind.SINGBOX_JSON,
                    proxies = sbAgg.values.toList(),
                    reason = "Embedded Sing-Box JSON (${sbAgg.size} nodes)"
                )
            }

            val clashAgg = LinkedHashMap<String, ParsedProxy>()
            for (block in htmlBlocks) {
                if (!looksLikeClashYaml(block)) continue
                parseClashYamlToProxies(block).forEach {
                    if (!clashAgg.containsKey(it.fingerprint)) clashAgg[it.fingerprint] = it
                }
            }
            if (clashAgg.size >= minStructReq) {
                return ClassifiedSubscription(
                    kind = SubscriptionContentKind.CLASH_YAML,
                    proxies = clashAgg.values.toList(),
                    reason = "Embedded Clash YAML (${clashAgg.size} nodes)"
                )
            }

            val blockMinReq = when {
                explicitSingleImport || isTelegram -> 1
                isDocNoise -> 4
                else -> 3
            }
            val bestBlockProxies = LinkedHashMap<String, ParsedProxy>()
            for (block in htmlBlocks) {
                val direct = parseFilteredProxiesWithStats(block)
                if (direct.valid.size >= blockMinReq && direct.placeholderRatio <= 0.5) {
                    direct.valid.forEach {
                        if (!bestBlockProxies.containsKey(it.fingerprint)) bestBlockProxies[it.fingerprint] = it
                    }
                }
            }
            if (bestBlockProxies.size >= blockMinReq) {
                return ClassifiedSubscription(
                    kind = SubscriptionContentKind.URI_LIST,
                    proxies = bestBlockProxies.values.toList(),
                    reason = "Embedded web list (${bestBlockProxies.size} nodes)"
                )
            }
        }

        if (!trimmed.contains("://") || isHtmlDoc) {
            val b64Candidates = if (!isHtmlDoc) listOf(trimmed) else extractBase64Candidates(htmlBlocks, normalizedText)
            val minB64Req = when {
                explicitSingleImport || isTelegram || !isHtmlDoc -> 1
                isDocNoise -> 3
                else -> 2
            }
            for (b64Candidate in b64Candidates) {
                val decoded = UnifiedConfigParser.decodeB64(b64Candidate) ?: continue
                if (decoded.length < 16 || !isMostlyPrintableText(decoded)) continue
                val decTrim = decoded.trimStart()
                if (decTrim.startsWith("{")) {
                    val nestedSb = parseSingBoxJsonToProxies(decTrim)
                    if (nestedSb.size >= minB64Req) {
                        return ClassifiedSubscription(
                            SubscriptionContentKind.SINGBOX_JSON,
                            nestedSb,
                            "Base64 Sing-Box JSON (${nestedSb.size} nodes)"
                        )
                    }
                }
                if (looksLikeClashYaml(decTrim)) {
                    val nestedClash = parseClashYamlToProxies(decTrim)
                    if (nestedClash.size >= minB64Req) {
                        return ClassifiedSubscription(
                            SubscriptionContentKind.CLASH_YAML,
                            nestedClash,
                            "Base64 Clash YAML (${nestedClash.size} nodes)"
                        )
                    }
                }
                val stats = parseFilteredProxiesWithStats(decoded)
                if (stats.valid.size >= minB64Req && stats.placeholderRatio <= 0.5) {
                    return ClassifiedSubscription(
                        SubscriptionContentKind.BASE64_SUB,
                        stats.valid,
                        "Base64 subscription (${stats.valid.size} nodes)"
                    )
                }
            }
        }

        val combinedText = if (isHtmlDoc && htmlBlocks.isNotEmpty()) {
            htmlBlocks.joinToString("\n") + "\n" + normalizedText
        } else {
            normalizedText
        }
        val stats = parseFilteredProxiesWithStats(combinedText)

        if (stats.valid.isEmpty()) {
            return ClassifiedSubscription(
                SubscriptionContentKind.NON_SUBSCRIPTION_NOISE,
                emptyList(),
                if (isHtmlDoc) "Webpage with no valid configs" else "No valid proxy configs"
            )
        }

        if (!explicitSingleImport && !isTelegram) {
            val minBodyReq = when {
                isHtmlDoc && isDocNoise -> 5
                isHtmlDoc -> 4
                isDocNoise -> 3
                else -> 1
            }
            if (stats.valid.size < minBodyReq) {
                return ClassifiedSubscription(
                    SubscriptionContentKind.NON_SUBSCRIPTION_NOISE,
                    emptyList(),
                    "Skipped snippet/article (only ${stats.valid.size} valid config(s), need ≥$minBodyReq)"
                )
            }
            if (stats.valid.size < 6 && stats.placeholderRatio > 0.45) {
                return ClassifiedSubscription(
                    SubscriptionContentKind.NON_SUBSCRIPTION_NOISE,
                    emptyList(),
                    "Skipped example/template page (${stats.placeholderCount} placeholder URI(s))"
                )
            }
            if (isHtmlDoc && stats.valid.size in 4..5 && normalizedText.length > 40_000 && !hasClusteredUriBlock(normalizedText)) {
                return ClassifiedSubscription(
                    SubscriptionContentKind.NON_SUBSCRIPTION_NOISE,
                    emptyList(),
                    "Skipped large webpage with only ${stats.valid.size} scattered config(s)"
                )
            }
        }

        return ClassifiedSubscription(
            kind = SubscriptionContentKind.URI_LIST,
            proxies = stats.valid,
            reason = if (isHtmlDoc) "Web page list (${stats.valid.size} nodes)" else "URI list (${stats.valid.size} nodes)"
        )
    }

    fun extractEmbeddedSubLinks(html: String, baseUrl: String = "", maxLinks: Int = 6): List<String> {
        if (html.isBlank()) return emptyList()
        val decoded = decodeHtmlEntities(stripNoiseTags(html))
        val baseHost = baseUrl.substringAfter("://", "").substringBefore('/').lowercase()
        val urlRegex = Regex("""https?://[^\s"'<>)\]`\\]+""", RegexOption.IGNORE_CASE)
        val found = LinkedHashMap<String, Int>()

        urlRegex.findAll(decoded).forEach { m ->
            val raw = m.value.trimEnd('.', ',', ';', ':', ')', ']', '}')
            if (raw.length < 18 || raw.length > 320) return@forEach
            val low = raw.lowercase()
            val host = low.substringAfter("://").substringBefore('/').substringBefore(':')
            if (host.isBlank() || host in IGNORED_LINK_HOSTS || IGNORED_LINK_EXTS.any { low.substringBefore('?').endsWith(it) }) {
                return@forEach
            }
            val score = scoreCandidateSubLink(low, host, baseHost)
            if (score > 0) {
                val prev = found[raw] ?: 0
                if (score > prev) found[raw] = score
            }
        }

        return found.entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(maxLinks)
    }

    private fun scoreCandidateSubLink(lowUrl: String, host: String, baseHost: String): Int {
        val path = lowUrl.substringAfter("://").substringAfter('/', "")
        return when {
            host == "raw.githubusercontent.com" -> 100
            host == "gist.githubusercontent.com" -> 95
            host == "pastebin.com" && path.startsWith("raw/") -> 92
            (host == "rentry.co" || host == "rentry.org") && path.contains("/raw") -> 90
            host == "github.com" && (path.contains("/blob/") || path.contains("/raw/")) -> 88
            host == "gist.github.com" -> 84
            host == "dpaste.org" || host == "paste.ee" || host == "ix.io" -> 75
            (host.endsWith(".workers.dev") || host.endsWith(".pages.dev")) &&
                (path.contains("sub") || path.contains("vless") || path.contains("vmess") ||
                    path.contains("trojan") || path.contains("clash") || path.contains("sing") ||
                    lowUrl.contains("token=") || lowUrl.contains("uuid=") || lowUrl.contains("b64")) -> 86
            path.contains("sub") || path.contains("clash") || path.contains("mihomo") ||
                path.contains("sing-box") || path.contains("singbox") || path.contains("v2ray") ||
                path.contains("vless") || path.contains("vmess") || path.contains("trojan") ||
                path.contains("nodes") || path.contains("proxies") -> {
                if (path.endsWith(".txt") || path.endsWith(".yaml") || path.endsWith(".yml") ||
                    path.endsWith(".json") || path.endsWith(".conf") || path.endsWith(".sub") ||
                    lowUrl.contains("token=") || lowUrl.contains("/sub") || lowUrl.contains("raw")
                ) 80 else if (host == baseHost) 45 else 30
            }
            else -> 0
        }
    }

    private data class ParseStats(val valid: List<ParsedProxy>, val placeholderCount: Int) {
        val total: Int get() = valid.size + placeholderCount
        val placeholderRatio: Double get() = if (total == 0) 0.0 else placeholderCount.toDouble() / total
    }

    private fun parseFilteredProxiesWithStats(text: String): ParseStats {
        val rawUris = UnifiedConfigParser.extractAllUris(text)
        val valid = LinkedHashMap<String, ParsedProxy>()
        var placeholders = 0
        for (uri in rawUris) {
            val parsed = UnifiedConfigParser.parse(uri) ?: continue
            if (isPlaceholderProxy(parsed, uri)) placeholders++
            else if (!valid.containsKey(parsed.fingerprint)) valid[parsed.fingerprint] = parsed
        }
        return ParseStats(valid.values.toList(), placeholders)
    }

    private fun hasClusteredUriBlock(text: String): Boolean {
        var cluster = 0
        var emptyStreak = 0
        val rx = Regex("""(?:vless|vmess|trojan|ss|ssr|hy2|hysteria2|tuic|wg|wireguard)://""", RegexOption.IGNORE_CASE)
        for (line in text.lines()) {
            val t = line.trim()
            if (t.isEmpty()) {
                emptyStreak++
                if (emptyStreak > 2) cluster = 0
                continue
            }
            emptyStreak = 0
            if (rx.containsMatchIn(t)) {
                cluster++
                if (cluster >= 3) return true
            } else if (t.length > 120) {
                cluster = 0
            }
        }
        return false
    }

    private fun looksLikeMarkdownOrCodeNoise(text: String): Boolean {
        val sample = text.take(8192).lowercase()
        if (sample.lines().size <= 3) return false
        val hits = CODE_OR_DOC_MARKERS.count { sample.contains(it.lowercase()) }
        return hits >= 2 || (hits >= 1 && sample.contains("```"))
    }

    fun isGenuineProxyUri(uri: String): Boolean {
        val parsed = UnifiedConfigParser.parse(uri) ?: return false
        return !isPlaceholderProxy(parsed, uri)
    }

    private fun isPlaceholderProxy(parsed: ParsedProxy, rawUri: String): Boolean {
        val h = parsed.host.trim().lowercase()
        if (h.isBlank() || (!h.contains('.') && !h.contains(':'))) return true
        if (h in PLACEHOLDER_HOSTS) return true
        if (h.endsWith(".example") || h.endsWith(".invalid") || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".test")) return true
        if (h.contains('<') || h.contains('>') || h.contains('{') || h.contains('}') || h.contains('*') || h.contains('$')) return true
        if (h.startsWith("10.") || h.startsWith("192.168.") || h.startsWith("127.") || h.startsWith("0.")) return true
        if (h.startsWith("192.0.2.") || h.startsWith("198.51.100.") || h.startsWith("203.0.113.")) return true
        if (Regex("""^172\.(?:1[6-9]|2\d|3[0-1])\.""").containsMatchIn(h)) return true
        val lowerUri = rawUri.lowercase()
        if (PLACEHOLDER_SECRETS.any { lowerUri.contains(it) }) return true
        if (Regex("""^(?:vless|vmess|trojan|hy2|hysteria2|tuic)://(?:uuid|user|password|pass|token|secret|key|auth|123456)@""").containsMatchIn(lowerUri)) {
            return true
        }
        return false
    }

    private fun looksLikeHtmlDocument(text: String): Boolean {
        val head = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').take(2048).lowercase()
        return head.contains("<!doctype html") || head.contains("<html") || head.contains("<head") ||
            head.contains("<body") || (head.contains("<div") && head.contains("</div")) ||
            (head.contains("<pre") && head.contains("</pre")) ||
            (head.contains("<textarea") && head.contains("</textarea"))
    }

    private fun stripNoiseTags(html: String): String = html
        .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "\n")
        .replace(Regex("<script\\b[^>]*>.*?</script>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "\n")
        .replace(Regex("<style\\b[^>]*>.*?</style>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "\n")
        .replace(Regex("<noscript\\b[^>]*>.*?</noscript>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "\n")
        .replace(Regex("<svg\\b[^>]*>.*?</svg>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), "\n")

    private fun decodeHtmlEntities(input: String): String {
        var out = input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
        out = Regex("&#x([0-9a-fA-F]{1,4});").replace(out) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null && code in 9..126) code.toChar().toString() else m.value
        }
        out = Regex("&#(\\d{1,3});").replace(out) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null && code in 9..126) code.toChar().toString() else m.value
        }
        return out
    }

    private fun extractStructuredHtmlBlocks(html: String): List<String> {
        val cleaned = stripNoiseTags(html)
        val blocks = mutableListOf<String>()
        val tagRegex = Regex(
            """<(textarea|pre|code)\b[^>]*>(.*?)</\1>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        tagRegex.findAll(cleaned).forEach { m ->
            val inner = m.groupValues[2]
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("</?(?:p|div|li|tr)\\b[^>]*>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<[^>]+>"), "")
            val decoded = decodeHtmlEntities(inner).trim()
            if (decoded.length >= 24) blocks.add(decoded)
        }
        if (cleaned.contains("tgme_widget_message_text")) {
            cleaned.split("tgme_widget_message_text").drop(1).forEach { chunk ->
                val content = chunk.substringAfter('>', "").substringBefore("</div>")
                    .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                    .replace(Regex("<[^>]+>"), " ")
                val decoded = decodeHtmlEntities(content).trim()
                if (decoded.length >= 20) blocks.add(decoded)
            }
        }
        return blocks
    }

    private fun stripAndDecodeHtml(html: String): String {
        val cleaned = stripNoiseTags(html)
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</?(?:p|div|li|tr|h[1-6]|pre|code|textarea|blockquote|section|article)\\b[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), " ")
        return decodeHtmlEntities(cleaned)
    }

    private fun extractEmbeddedJsonObject(text: String, requiredMarker: String): String? {
        if (!text.contains(requiredMarker)) return null
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }

    private fun extractBase64Candidates(blocks: List<String>, fullText: String): List<String> {
        val candidates = mutableListOf<String>()
        val lineAllowed: (String) -> Boolean = { line ->
            line.length >= 24 && !line.contains(' ') && !line.contains("://") &&
                !line.startsWith("data:") &&
                line.all { c -> c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "+/=-_" }
        }
        for (block in blocks) {
            val trimmed = block.trim()
            val collapsed = trimmed.replace(Regex("\\s+"), "")
            if (collapsed.length >= 48 && !trimmed.contains("://") && !collapsed.startsWith("data:") &&
                collapsed.all { c -> c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "+/=-_" }
            ) {
                candidates.add(collapsed)
            } else {
                block.lines().map { it.trim() }.filter(lineAllowed).forEach { candidates.add(it) }
            }
        }
        val runBuf = StringBuilder()
        for (line in fullText.lines().map { it.trim() }) {
            if (line.length >= 40 && !line.contains(' ') && !line.contains("://") &&
                !line.startsWith("data:") &&
                line.all { c -> c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "+/=-_" }
            ) {
                runBuf.append(line)
                if (line.length >= 60) candidates.add(line)
            } else {
                if (runBuf.length >= 80) candidates.add(runBuf.toString())
                runBuf.clear()
            }
        }
        if (runBuf.length >= 80) candidates.add(runBuf.toString())
        return candidates.distinct().sortedByDescending { it.length }.take(6)
    }

    private fun isMostlyPrintableText(text: String): Boolean {
        val sample = text.take(400)
        if (sample.isEmpty()) return false
        val printable = sample.count { it == '\n' || it == '\r' || it == '\t' || it.code in 32..126 || it.code >= 160 }
        return printable.toDouble() / sample.length >= 0.85
    }

    private fun looksLikeClashYaml(text: String): Boolean {
        val head = text.take(4096)
        return Regex("""(?m)^\s*proxies\s*:""").containsMatchIn(head) ||
            (head.contains("server:") && head.contains("port:") && head.contains("type:")) ||
            Regex("""(?m)^\s*-\s*\{[^}]*server\s*:[^}]*port\s*:""").containsMatchIn(head)
    }

    fun parseClashYamlToProxies(yamlText: String): List<ParsedProxy> {
        val items = extractClashProxyMaps(yamlText)
        if (items.isEmpty()) return emptyList()
        val out = mutableListOf<ParsedProxy>()
        val seen = HashSet<String>()
        for (item in items) {
            val uri = clashItemToUri(item) ?: continue
            val parsed = UnifiedConfigParser.parse(uri) ?: continue
            if (!isPlaceholderProxy(parsed, uri) && seen.add(parsed.fingerprint)) {
                out.add(parsed)
            }
        }
        return out
    }

    private fun extractClashProxyMaps(yamlText: String): List<Map<String, Any?>> {
        val result = mutableListOf<Map<String, Any?>>()
        val lines = yamlText.lines()
        var inProxiesSection = !Regex("""(?m)^\s*proxies\s*:""").containsMatchIn(yamlText.take(4096))
        var proxiesIndent = -1
        var currentMap: MutableMap<String, Any?>? = null
        var nestedKey: String? = null
        var nestedMap: MutableMap<String, Any?>? = null

        fun flushCurrent() {
            nestedKey?.let { nk -> nestedMap?.let { nm -> currentMap?.put(nk, nm) } }
            nestedKey = null
            nestedMap = null
            currentMap?.let { if (it.isNotEmpty()) result.add(it) }
            currentMap = null
        }

        for (rawLine in lines) {
            val lineNoComment = stripYamlComment(rawLine)
            if (lineNoComment.isBlank()) continue
            val indent = lineNoComment.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            val trimmed = lineNoComment.trim()

            if (Regex("""^proxies\s*:\s*$""").matches(trimmed)) {
                flushCurrent()
                inProxiesSection = true
                proxiesIndent = indent
                continue
            }

            if (inProxiesSection && proxiesIndent >= 0 && indent <= proxiesIndent &&
                !trimmed.startsWith("-") && trimmed.endsWith(":")
            ) {
                flushCurrent()
                break
            }

            if (!inProxiesSection) continue

            if (trimmed.startsWith("- {") || trimmed.startsWith("-{")) {
                flushCurrent()
                val parsedInline = parseInlineYamlMap(trimmed.removePrefix("-").trim())
                if (parsedInline.isNotEmpty()) result.add(parsedInline)
                continue
            }

            if (trimmed.startsWith("- ") && trimmed.substring(2).contains(':')) {
                flushCurrent()
                currentMap = mutableMapOf()
                val kv = trimmed.substring(2).trim()
                val idx = kv.indexOf(':')
                if (idx > 0) {
                    val k = unquoteYaml(kv.substring(0, idx).trim())
                    val v = kv.substring(idx + 1).trim()
                    if (v.startsWith("{")) {
                        currentMap!![k] = parseInlineYamlMap(v)
                    } else if (v.isNotEmpty()) {
                        currentMap!![k] = unquoteYaml(v)
                    } else {
                        nestedKey = k
                        nestedMap = mutableMapOf()
                    }
                }
                continue
            }

            val cur = currentMap ?: continue
            val colon = trimmed.indexOf(':')
            if (colon <= 0) continue
            val k = unquoteYaml(trimmed.substring(0, colon).trim())
            val v = trimmed.substring(colon + 1).trim()

            if (v.isEmpty()) {
                nestedKey?.let { nk -> nestedMap?.let { nm -> cur[nk] = nm } }
                nestedKey = k
                nestedMap = mutableMapOf()
                continue
            }

            if (nestedKey != null && indent >= (proxiesIndent + 4) && isLikelySubOption(k)) {
                nestedMap!![k] = if (v.startsWith("{")) parseInlineYamlMap(v) else unquoteYaml(v)
            } else {
                nestedKey?.let { nk ->
                    nestedMap?.let { nm -> cur[nk] = nm }
                    nestedKey = null
                    nestedMap = null
                }
                cur[k] = if (v.startsWith("{")) parseInlineYamlMap(v) else unquoteYaml(v)
            }
        }
        flushCurrent()
        return result
    }

    private fun isLikelySubOption(key: String): Boolean = key in setOf(
        "path", "headers", "host", "Host", "service-name", "public-key", "short-id",
        "fingerprint", "mode", "max-early-data", "early-data-header-name"
    )

    private fun stripYamlComment(line: String): String {
        var inSingle = false
        var inDouble = false
        for (i in line.indices) {
            val c = line[i]
            when {
                c == '\'' && !inDouble -> inSingle = !inSingle
                c == '"' && !inSingle -> inDouble = !inDouble
                c == '#' && !inSingle && !inDouble -> {
                    if (i == 0 || line[i - 1].isWhitespace()) return line.substring(0, i)
                }
            }
        }
        return line
    }

    private fun parseInlineYamlMap(raw: String): MutableMap<String, Any?> {
        val inner = raw.trim().removeSurrounding("{", "}").trim()
        val map = mutableMapOf<String, Any?>()
        if (inner.isEmpty()) return map

        val tokens = mutableListOf<String>()
        val sb = StringBuilder()
        var depth = 0
        var inSingle = false
        var inDouble = false
        for (c in inner) {
            when {
                c == '\'' && !inDouble -> { inSingle = !inSingle; sb.append(c) }
                c == '"' && !inSingle -> { inDouble = !inDouble; sb.append(c) }
                (c == '{' || c == '[') && !inSingle && !inDouble -> { depth++; sb.append(c) }
                (c == '}' || c == ']') && !inSingle && !inDouble -> { depth--; sb.append(c) }
                c == ',' && depth == 0 && !inSingle && !inDouble -> {
                    tokens.add(sb.toString())
                    sb.clear()
                }
                else -> sb.append(c)
            }
        }
        if (sb.isNotEmpty()) tokens.add(sb.toString())

        for (tok in tokens) {
            val idx = tok.indexOf(':')
            if (idx <= 0) continue
            val k = unquoteYaml(tok.substring(0, idx).trim())
            val v = tok.substring(idx + 1).trim()
            map[k] = if (v.startsWith("{")) parseInlineYamlMap(v) else unquoteYaml(v)
        }
        return map
    }

    private fun unquoteYaml(s: String): String {
        val t = s.trim()
        return if (t.length >= 2 && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'")))) {
            t.substring(1, t.length - 1)
        } else t
    }

    @Suppress("UNCHECKED_CAST")
    private fun clashItemToUri(m: Map<String, Any?>): String? {
        fun str(key: String): String = (m[key] as? String)?.trim().orEmpty()
        fun intVal(key: String): Int = str(key).toIntOrNull() ?: 0
        fun boolVal(key: String): Boolean = str(key).equals("true", ignoreCase = true)
        fun subMap(key: String): Map<String, Any?> = (m[key] as? Map<String, Any?>).orEmpty()

        val type = str("type").lowercase()
        val server = str("server")
        val port = intVal("port")
        if (type.isBlank() || server.isBlank() || port !in 1..65535) return null
        val name = str("name").ifBlank { "$server:$port" }
        val frag = "#${urlEncode(name)}"

        val net = str("network").lowercase().ifBlank { "tcp" }
        val tlsEnabled = boolVal("tls")
        val sni = str("servername").ifBlank { str("sni") }
        val fp = str("client-fingerprint").ifBlank { str("fingerprint") }
        val insecure = boolVal("skip-cert-verify")

        val wsOpts = subMap("ws-opts")
        val wsHeaders = (wsOpts["headers"] as? Map<String, Any?>).orEmpty()
        val wsPath = (wsOpts["path"] as? String).orEmpty().ifBlank { "/" }
        val wsHost = (wsHeaders["Host"] as? String ?: wsHeaders["host"] as? String).orEmpty()

        val grpcOpts = subMap("grpc-opts")
        val grpcSvc = (grpcOpts["grpc-service-name"] as? String ?: grpcOpts["service-name"] as? String).orEmpty()

        val realityOpts = subMap("reality-opts")
        val rPbk = (realityOpts["public-key"] as? String).orEmpty()
        val rSid = (realityOpts["short-id"] as? String).orEmpty()

        return when (type) {
            "ss", "shadowsocks" -> {
                val cipher = str("cipher")
                val pass = str("password")
                if (cipher.isBlank() || pass.isBlank()) return null
                val userB64 = MultiplatformUtils.encodeBase64("$cipher:$pass", urlSafe = true)
                "ss://$userB64@${formatHost(server)}:$port$frag"
            }
            "vmess" -> {
                val uuid = str("uuid")
                if (uuid.isBlank()) return null
                val aid = str("alterId").ifBlank { "0" }
                val json = buildJsonObject {
                    put("v", "2")
                    put("ps", name)
                    put("add", server)
                    put("port", port)
                    put("id", uuid)
                    put("aid", aid)
                    put("net", net)
                    put("type", "none")
                    put("host", wsHost.ifBlank { sni })
                    put("path", if (net == "grpc") grpcSvc else wsPath)
                    put("tls", if (tlsEnabled) "tls" else "")
                    if (sni.isNotBlank()) put("sni", sni)
                }.toString()
                "vmess://" + MultiplatformUtils.encodeBase64(json)
            }
            "vless" -> {
                val uuid = str("uuid")
                if (uuid.isBlank()) return null
                val flow = str("flow")
                val sec = when {
                    rPbk.isNotBlank() -> "reality"
                    tlsEnabled -> "tls"
                    else -> "none"
                }
                val qp = buildQueryParams(
                    "type" to net, "security" to sec, "sni" to sni, "fp" to fp,
                    "flow" to flow, "pbk" to rPbk, "sid" to rSid,
                    "path" to if (net == "ws" || net == "httpupgrade") wsPath else "",
                    "host" to wsHost,
                    "serviceName" to if (net == "grpc") grpcSvc else "",
                    "allowInsecure" to if (insecure) "1" else ""
                )
                "vless://${urlEncode(uuid)}@${formatHost(server)}:$port?$qp$frag"
            }
            "trojan" -> {
                val pass = str("password")
                if (pass.isBlank()) return null
                val qp = buildQueryParams(
                    "type" to net, "security" to "tls", "sni" to sni.ifBlank { server }, "fp" to fp,
                    "path" to if (net == "ws") wsPath else "", "host" to wsHost,
                    "serviceName" to if (net == "grpc") grpcSvc else "",
                    "allowInsecure" to if (insecure) "1" else ""
                )
                "trojan://${urlEncode(pass)}@${formatHost(server)}:$port?$qp$frag"
            }
            "hysteria2", "hy2" -> {
                val pass = str("password").ifBlank { str("auth") }
                if (pass.isBlank()) return null
                val qp = buildQueryParams(
                    "sni" to sni.ifBlank { server }, "obfs" to str("obfs"),
                    "obfs-password" to str("obfs-password"), "insecure" to if (insecure) "1" else ""
                )
                "hy2://${urlEncode(pass)}@${formatHost(server)}:$port?$qp$frag"
            }
            "tuic" -> {
                val uuid = str("uuid")
                val pass = str("password")
                if (uuid.isBlank()) return null
                val qp = buildQueryParams(
                    "sni" to sni.ifBlank { server },
                    "congestion_control" to str("congestion-controller").ifBlank { "bbr" },
                    "allow_insecure" to if (insecure) "1" else ""
                )
                val auth = if (pass.isNotBlank()) "${urlEncode(uuid)}:${urlEncode(pass)}" else urlEncode(uuid)
                "tuic://$auth@${formatHost(server)}:$port?$qp$frag"
            }
            "socks5", "socks" -> {
                val user = str("username")
                val pass = str("password")
                val auth = if (user.isNotBlank()) "${urlEncode(user)}:${urlEncode(pass)}@" else ""
                "socks5://$auth${formatHost(server)}:$port$frag"
            }
            else -> null
        }
    }

    fun parseSingBoxJsonToProxies(jsonText: String): List<ParsedProxy> {
        val outbounds: JsonArray = runCatching {
            val elem = jsonParser.parseToJsonElement(jsonText.trim())
            if (elem is JsonArray) elem else elem.jsonObject["outbounds"]?.jsonArray
        }.getOrNull() ?: return emptyList()

        val out = mutableListOf<ParsedProxy>()
        val seen = HashSet<String>()
        for (item in outbounds) {
            val ob = item as? JsonObject ?: continue
            val uri = singBoxOutboundToUri(ob) ?: continue
            val parsed = UnifiedConfigParser.parse(uri) ?: continue
            if (!isPlaceholderProxy(parsed, uri) && seen.add(parsed.fingerprint)) {
                out.add(parsed)
            }
        }
        return out
    }

    private fun singBoxOutboundToUri(ob: JsonObject): String? {
        val type = ob.optStr("type").lowercase()
        if (type in setOf("direct", "block", "dns", "selector", "urltest", "")) return null
        val server = ob.optStr("server").trim()
        val port = ob.optInt("server_port")
        if (server.isBlank() || port !in 1..65535) return null
        val tag = ob.optStr("tag").ifBlank { "$server:$port" }
        val frag = "#${urlEncode(tag)}"

        val tls = ob.optObj("tls")
        val tlsEnabled = tls?.optBool("enabled") == true
        val sni = tls?.optStr("server_name").orEmpty()
        val insecure = tls?.optBool("insecure") == true
        val fp = tls?.optObj("utls")?.optStr("fingerprint").orEmpty()
        val reality = tls?.optObj("reality")
        val rEnabled = reality?.optBool("enabled") == true
        val rPbk = reality?.optStr("public_key").orEmpty()
        val rSid = reality?.optStr("short_id").orEmpty()

        val trans = ob.optObj("transport")
        val net = trans?.optStr("type")?.lowercase()?.ifBlank { "tcp" } ?: "tcp"
        val path = trans?.optStr("path").orEmpty()
        val hostHdr = trans?.optObj("headers")?.optStr("Host").orEmpty()
        val svcName = trans?.optStr("service_name").orEmpty()

        return when (type) {
            "vless" -> {
                val uuid = ob.optStr("uuid").trim()
                if (uuid.isBlank()) return null
                val sec = when {
                    rEnabled && rPbk.isNotBlank() -> "reality"
                    tlsEnabled -> "tls"
                    else -> "none"
                }
                val qp = buildQueryParams(
                    "type" to net, "security" to sec, "sni" to sni, "fp" to fp,
                    "flow" to ob.optStr("flow"), "pbk" to rPbk, "sid" to rSid,
                    "path" to path, "host" to hostHdr, "serviceName" to svcName,
                    "allowInsecure" to if (insecure) "1" else ""
                )
                "vless://${urlEncode(uuid)}@${formatHost(server)}:$port?$qp$frag"
            }
            "trojan" -> {
                val pass = ob.optStr("password").trim()
                if (pass.isBlank()) return null
                val qp = buildQueryParams(
                    "type" to net, "security" to if (tlsEnabled) "tls" else "none",
                    "sni" to sni.ifBlank { server }, "fp" to fp, "path" to path,
                    "host" to hostHdr, "serviceName" to svcName,
                    "allowInsecure" to if (insecure) "1" else ""
                )
                "trojan://${urlEncode(pass)}@${formatHost(server)}:$port?$qp$frag"
            }
            "vmess" -> {
                val uuid = ob.optStr("uuid").trim()
                if (uuid.isBlank()) return null
                val j = buildJsonObject {
                    put("v", "2")
                    put("ps", tag)
                    put("add", server)
                    put("port", port)
                    put("id", uuid)
                    put("aid", ob.optInt("alter_id", 0))
                    put("net", net)
                    put("host", hostHdr.ifBlank { sni })
                    put("path", if (net == "grpc") svcName else path)
                    put("tls", if (tlsEnabled) "tls" else "")
                    if (sni.isNotBlank()) put("sni", sni)
                }.toString()
                "vmess://" + MultiplatformUtils.encodeBase64(j)
            }
            "shadowsocks" -> {
                val method = ob.optStr("method").trim()
                val pass = ob.optStr("password").trim()
                if (method.isBlank() || pass.isBlank()) return null
                val b64 = MultiplatformUtils.encodeBase64("$method:$pass", urlSafe = true)
                "ss://$b64@${formatHost(server)}:$port$frag"
            }
            "hysteria2" -> {
                val pass = ob.optStr("password").trim()
                if (pass.isBlank()) return null
                val obfs = ob.optObj("obfs")
                val qp = buildQueryParams(
                    "sni" to sni.ifBlank { server },
                    "obfs" to obfs?.optStr("type").orEmpty(),
                    "obfs-password" to obfs?.optStr("password").orEmpty(),
                    "insecure" to if (insecure) "1" else ""
                )
                "hy2://${urlEncode(pass)}@${formatHost(server)}:$port?$qp$frag"
            }
            "tuic" -> {
                val uuid = ob.optStr("uuid").trim()
                val pass = ob.optStr("password").trim()
                if (uuid.isBlank()) return null
                val auth = if (pass.isNotBlank()) "${urlEncode(uuid)}:${urlEncode(pass)}" else urlEncode(uuid)
                val qp = buildQueryParams(
                    "sni" to sni.ifBlank { server },
                    "congestion_control" to ob.optStr("congestion_control").ifBlank { "bbr" },
                    "allow_insecure" to if (insecure) "1" else ""
                )
                "tuic://$auth@${formatHost(server)}:$port?$qp$frag"
            }
            "socks" -> {
                val user = ob.optStr("username").trim()
                val pass = ob.optStr("password").trim()
                val auth = if (user.isNotBlank()) "${urlEncode(user)}:${urlEncode(pass)}@" else ""
                "socks5://$auth${formatHost(server)}:$port$frag"
            }
            else -> null
        }
    }

    private fun buildQueryParams(vararg pairs: Pair<String, String>): String =
        pairs.filter { it.second.isNotBlank() }.joinToString("&") { "${it.first}=${urlEncode(it.second)}" }

    private fun urlEncode(v: String): String = MultiplatformUtils.urlEncode(v).replace("+", "%20")

    private fun formatHost(host: String): String =
        if (host.contains(":") && !host.startsWith("[")) "[$host]" else host

    private fun JsonObject.optObj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.optStr(key: String, default: String = ""): String =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: default
    private fun JsonObject.optInt(key: String, default: Int = 0): Int =
        runCatching { this[key]?.jsonPrimitive?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() } }.getOrNull() ?: default
    private fun JsonObject.optBool(key: String): Boolean =
        runCatching { this[key]?.jsonPrimitive?.booleanOrNull }.getOrNull() ?: false
}
