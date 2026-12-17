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
        "domain.com", "server.com", "yourserver.com", "your_server", "host", "ip", "server",
        "address", "1.2.3.4", "127.0.0.1", "0.0.0.0", "localhost"
    )

    private val PLACEHOLDER_SECRETS = setOf(
        "your-uuid", "your_uuid", "uuid-here", "password-here", "your-password",
        "changeme", "<uuid>", "<password>"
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

        val normalizedText = if (isHtmlDoc) extractTextFromHtml(trimmed) else trimmed
        if (!trimmed.contains("://") || isHtmlDoc) {
            val b64Candidate = if (!isHtmlDoc) trimmed else extractLongestBase64Token(normalizedText)
            if (!b64Candidate.isNullOrBlank()) {
                val decoded = UnifiedConfigParser.decodeB64(b64Candidate)
                if (!decoded.isNullOrBlank()) {
                    if (decoded.trimStart().startsWith("{")) {
                        val nestedSb = parseSingBoxJsonToProxies(decoded)
                        if (nestedSb.isNotEmpty()) {
                            return ClassifiedSubscription(
                                SubscriptionContentKind.SINGBOX_JSON,
                                nestedSb,
                                "Base64 Sing-Box JSON (${nestedSb.size} nodes)"
                            )
                        }
                    }
                    if (looksLikeClashYaml(decoded)) {
                        val nestedClash = parseClashYamlToProxies(decoded)
                        if (nestedClash.isNotEmpty()) {
                            return ClassifiedSubscription(
                                SubscriptionContentKind.CLASH_YAML,
                                nestedClash,
                                "Base64 Clash YAML (${nestedClash.size} nodes)"
                            )
                        }
                    }
                    val uris = filterGenuineUris(UnifiedConfigParser.extractAllUris(decoded))
                    val parsed = uris.mapNotNull { UnifiedConfigParser.parse(it) }.distinctBy { it.fingerprint }
                    val minReq = if (explicitSingleImport || isTelegram || !isHtmlDoc) 1 else 2
                    if (parsed.size >= minReq) {
                        return ClassifiedSubscription(
                            SubscriptionContentKind.BASE64_SUB,
                            parsed,
                            "Base64 subscription (${parsed.size} nodes)"
                        )
                    }
                }
            }
        }

        val extractedUris = filterGenuineUris(UnifiedConfigParser.extractAllUris(normalizedText))
        val parsedList = extractedUris.mapNotNull { UnifiedConfigParser.parse(it) }.distinctBy { it.fingerprint }

        if (parsedList.isEmpty()) {
            return ClassifiedSubscription(
                SubscriptionContentKind.NON_SUBSCRIPTION_NOISE,
                emptyList(),
                if (isHtmlDoc) "HTML page with no valid configs" else "No valid proxy configs"
            )
        }

        if (!explicitSingleImport && !isTelegram && parsedList.size < 2 &&
            (isHtmlDoc || looksLikeMarkdownOrCodeNoise(normalizedText))
        ) {
            return ClassifiedSubscription(
                SubscriptionContentKind.NON_SUBSCRIPTION_NOISE,
                emptyList(),
                "Documentation/code page contains only ${parsedList.size} example link"
            )
        }

        return ClassifiedSubscription(
            kind = SubscriptionContentKind.URI_LIST,
            proxies = parsedList,
            reason = "URI list (${parsedList.size} nodes)"
        )
    }

    private fun looksLikeMarkdownOrCodeNoise(text: String): Boolean {
        val sample = text.take(4096)
        if (sample.lines().size <= 2) return false
        val codeOrDocMarkers = listOf("```", "## ", "### ", "import ", "func ", "def ", "class ", "const ", "function ")
        return codeOrDocMarkers.any { sample.contains(it) }
    }

    fun isGenuineProxyUri(uri: String): Boolean {
        val parsed = UnifiedConfigParser.parse(uri) ?: return false
        return !isPlaceholderProxy(parsed, uri)
    }

    private fun filterGenuineUris(uris: List<String>): List<String> =
        uris.filter { uri ->
            val p = UnifiedConfigParser.parse(uri) ?: return@filter false
            !isPlaceholderProxy(p, uri)
        }

    private fun isPlaceholderProxy(parsed: ParsedProxy, rawUri: String): Boolean {
        val h = parsed.host.trim().lowercase()
        if (h.isBlank() || (!h.contains('.') && !h.contains(':'))) return true
        if (h in PLACEHOLDER_HOSTS) return true
        if (h.endsWith(".example") || h.endsWith(".invalid") || h.endsWith(".localhost") || h.endsWith(".local")) return true
        if (h.contains('<') || h.contains('>') || h.contains('{') || h.contains('}') || h.contains('*')) return true
        val lowerUri = rawUri.lowercase()
        if (PLACEHOLDER_SECRETS.any { lowerUri.contains(it) }) return true
        return false
    }

    private fun looksLikeHtmlDocument(text: String): Boolean {
        val head = text.take(600).lowercase()
        return head.contains("<!doctype html") || head.contains("<html") || head.contains("<head>") || head.contains("<body")
    }

    private fun extractTextFromHtml(html: String): String {
        val blocks = StringBuilder()
        val codeRegex = Regex(
            """<(?:pre|code|textarea|div[^>]*tgme_widget_message_text[^>]*)>(.*?)</(?:pre|code|textarea|div)>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        codeRegex.findAll(html).forEach { m ->
            val clean = m.groupValues[1]
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<[^>]+>"), " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
            blocks.append(clean).append('\n')
        }
        val stripped = html
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "\n")
            .replace("&amp;", "&")
        return blocks.append('\n').append(stripped).toString()
    }

    private fun extractLongestBase64Token(text: String): String? =
        text.lines()
            .map { it.trim() }
            .filter { line ->
                line.length >= 40 && !line.contains(' ') && !line.contains("://") &&
                    line.all { c -> c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "+/=-_" }
            }
            .maxByOrNull { it.length }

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
