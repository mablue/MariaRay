package com.mariaray.shared.parser

import com.mariaray.shared.model.CoreType
import com.mariaray.shared.model.ParsedProxy
import com.mariaray.shared.model.ProxyProtocol
import com.mariaray.shared.model.RoutingMode
import com.mariaray.shared.probes.Probes
import com.mariaray.shared.util.MultiplatformUtils
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

object UnifiedConfigParser {
    private val SUPPORTED_PREFIXES = ProxyProtocol.entries.flatMap { it.schemePrefixes }
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    fun decodeB64(input: String): String? = MultiplatformUtils.decodeBase64(input)

    fun looksLikeProxyUri(line: String): Boolean {
        val low = line.trim().lowercase()
        return SUPPORTED_PREFIXES.any { low.startsWith(it) }
    }

    fun extractAllUris(rawText: String): List<String> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return emptyList()

        val candidates = mutableListOf<String>()
        val schemeRegex = Regex(
            """(?:vless|vmess|trojan|ss|ssr|hy2|hysteria2|tuic|wg|wireguard|ssh|socks5|socks)://[^\s"'<>\\`]+""",
            RegexOption.IGNORE_CASE
        )

        schemeRegex.findAll(trimmed).forEach { candidates.add(cleanTrailingPunct(it.value)) }

        if (candidates.isEmpty()) {
            val decoded = decodeB64(trimmed)
            if (!decoded.isNullOrBlank()) {
                schemeRegex.findAll(decoded).forEach { candidates.add(cleanTrailingPunct(it.value)) }
            }
        } else {
            trimmed.lines().forEach { line ->
                val t = line.trim()
                if (t.length > 16 && !t.contains("://")) {
                    decodeB64(t)?.let { dec ->
                        schemeRegex.findAll(dec).forEach { candidates.add(cleanTrailingPunct(it.value)) }
                    }
                }
            }
        }

        return candidates.distinct()
    }

    private fun cleanTrailingPunct(uri: String): String =
        uri.trim().replace("&amp;", "&").trimEnd(',', ';', '.', ')', ']', '"', '\'')

    fun parse(uri: String): ParsedProxy? {
        val clean = uri.trim()
        val low = clean.lowercase()
        val parsed = try {
            when {
                low.startsWith("vless://") -> parseVlessOrTrojan(clean, ProxyProtocol.VLESS)
                low.startsWith("trojan://") -> parseVlessOrTrojan(clean, ProxyProtocol.TROJAN)
                low.startsWith("vmess://") -> parseVmess(clean)
                low.startsWith("ss://") -> parseShadowsocks(clean)
                low.startsWith("ssr://") -> parseSsr(clean)
                low.startsWith("hy2://") || low.startsWith("hysteria2://") -> parseHysteria2(clean)
                low.startsWith("tuic://") -> parseTuic(clean)
                low.startsWith("wg://") || low.startsWith("wireguard://") -> parseWireGuard(clean)
                low.startsWith("ssh://") -> parseGenericUri(clean, ProxyProtocol.SSH, 22, CoreType.SING_BOX)
                low.startsWith("socks5://") || low.startsWith("socks://") -> parseGenericUri(clean, ProxyProtocol.SOCKS, 1080, CoreType.SING_BOX)
                else -> null
            }
        } catch (_: Exception) {
            null
        } ?: return null

        if (!isValidHostPort(parsed.host, parsed.port)) return null
        return parsed
    }

    private fun isValidHostPort(host: String, port: Int): Boolean {
        if (port !in 1..65535) return false
        val h = host.trim().lowercase()
        if (h.isEmpty() || h.length > 253) return false
        if (h == "localhost" || h == "0.0.0.0" || h == "::" || h == "::1" || h.startsWith("127.")) return false
        if (h.startsWith("10.") || h.startsWith("192.168.")) return false
        return true
    }

    private fun parseVlessOrTrojan(link: String, protocol: ProxyProtocol): ParsedProxy? {
        val u = parseUriParts(link) ?: return null
        val user = u.userInfo?.takeIf { it.isNotBlank() } ?: return null
        val host = u.host
        val port = u.port ?: 443
        val qs = parseQuery(u.rawQuery)
        val transport = qs["type"]?.lowercase()?.ifBlank { "tcp" } ?: "tcp"
        val security = qs["security"]?.lowercase()?.ifBlank {
            if (protocol == ProxyProtocol.TROJAN) "tls" else "none"
        } ?: if (protocol == ProxyProtocol.TROJAN) "tls" else "none"
        val sni = decodeUrlPart(qs["sni"]).ifBlank { decodeUrlPart(qs["host"]) }.ifBlank { host }
        val remark = decodeUrlPart(u.rawFragment).ifBlank { "$host:$port" }
        val core = if (transport == "xhttp" || transport == "splithttp") CoreType.XRAY else CoreType.SING_BOX
        return ParsedProxy(
            fingerprint = sha256("${protocol.name}|$host|$port|$user|$transport|$security"),
            rawUri = link.replace("&amp;", "&"),
            remark = remark,
            protocol = protocol,
            host = host,
            port = port,
            transport = transport,
            security = security,
            sni = sni,
            preferredCore = core
        )
    }

    private fun parseVmess(link: String): ParsedProxy? {
        val payload = link.substringAfter("://").substringBefore("#")
        val rawJson = decodeB64(payload) ?: return null
        val j = jsonParser.parseToJsonElement(rawJson).jsonObject
        val host = j.optStr("add").trim()
        val port = j.optIntVal("port")
        val id = j.optStr("id").trim()
        if (host.isEmpty() || port == 0 || id.isEmpty()) return null
        val net = j.optStr("net", "tcp").lowercase().ifBlank { "tcp" }
        val tls = j.optStr("tls", "").lowercase()
        val security = if (tls == "tls" || tls == "1" || tls == "true") "tls" else "none"
        val sni = j.optStr("sni").ifBlank { j.optStr("host").ifBlank { host } }
        val remark = j.optStr("ps").ifBlank { "$host:$port" }
        return ParsedProxy(
            fingerprint = sha256("VMESS|$host|$port|$id|$net|$security"),
            rawUri = link,
            remark = remark,
            protocol = ProxyProtocol.VMESS,
            host = host,
            port = port,
            transport = net,
            security = security,
            sni = sni,
            preferredCore = CoreType.SING_BOX
        )
    }

    private fun parseShadowsocks(link: String): ParsedProxy? {
        val remark = decodeUrlPart(link.substringAfter("#", ""))
        val body = link.substringAfter("://").substringBefore("#").substringBefore("?").trimEnd('/')
        val userInfo: String
        val hp: String
        if (!body.contains('@')) {
            val dec = decodeB64(body) ?: return null
            val at = dec.lastIndexOf('@')
            if (at <= 0) return null
            userInfo = dec.substring(0, at)
            hp = dec.substring(at + 1)
        } else {
            val at = body.lastIndexOf('@')
            val rawUi = body.substring(0, at)
            hp = body.substring(at + 1)
            userInfo = if (rawUi.contains(':')) rawUi else (decodeB64(rawUi) ?: return null)
        }
        if (!userInfo.contains(':') || !hp.contains(':')) return null
        val host = hp.substringBeforeLast(':').removeSurrounding("[", "]")
        val port = hp.substringAfterLast(':').toIntOrNull() ?: return null
        return ParsedProxy(
            fingerprint = sha256("SS|$host|$port|$userInfo"),
            rawUri = link,
            remark = remark.ifBlank { "$host:$port" },
            protocol = ProxyProtocol.SHADOWSOCKS,
            host = host,
            port = port,
            transport = "tcp",
            security = "none",
            sni = host,
            preferredCore = CoreType.SING_BOX
        )
    }

    private fun parseSsr(link: String): ParsedProxy? {
        val dec = decodeB64(link.substringAfter("://")) ?: return null
        val main = dec.substringBefore("/?")
        val parts = main.split(':')
        if (parts.size < 6) return null
        val host = parts[0]
        val port = parts[1].toIntOrNull() ?: return null
        return ParsedProxy(
            fingerprint = sha256("SSR|$host|$port|${parts[3]}|${parts[5]}"),
            rawUri = link,
            remark = "$host:$port",
            protocol = ProxyProtocol.SHADOWSOCKSR,
            host = host,
            port = port,
            transport = parts[2],
            security = parts[4],
            sni = host,
            preferredCore = CoreType.SING_BOX
        )
    }

    private fun parseHysteria2(link: String): ParsedProxy? {
        val normalized = link.replaceFirst(Regex("^hysteria2://", RegexOption.IGNORE_CASE), "hy2://")
        val u = parseUriParts(normalized) ?: return null
        val host = u.host
        val port = u.port ?: 443
        val auth = u.userInfo.orEmpty()
        val qs = parseQuery(u.rawQuery)
        val sni = decodeUrlPart(qs["sni"]).ifBlank { host }
        val remark = decodeUrlPart(u.rawFragment).ifBlank { "$host:$port" }
        return ParsedProxy(
            fingerprint = sha256("HY2|$host|$port|$auth|$sni"),
            rawUri = link.replace("&amp;", "&"),
            remark = remark,
            protocol = ProxyProtocol.HYSTERIA2,
            host = host,
            port = port,
            transport = "quic",
            security = "tls",
            sni = sni,
            preferredCore = CoreType.SING_BOX
        )
    }

    private fun parseTuic(link: String): ParsedProxy? {
        val u = parseUriParts(link) ?: return null
        val host = u.host
        val port = u.port ?: 443
        val auth = u.userInfo.orEmpty()
        val qs = parseQuery(u.rawQuery)
        val sni = decodeUrlPart(qs["sni"]).ifBlank { host }
        val remark = decodeUrlPart(u.rawFragment).ifBlank { "$host:$port" }
        return ParsedProxy(
            fingerprint = sha256("TUIC|$host|$port|$auth|$sni"),
            rawUri = link.replace("&amp;", "&"),
            remark = remark,
            protocol = ProxyProtocol.TUIC,
            host = host,
            port = port,
            transport = "quic",
            security = "tls",
            sni = sni,
            preferredCore = CoreType.SING_BOX
        )
    }

    private fun parseWireGuard(link: String): ParsedProxy? {
        val normalized = link.replaceFirst(Regex("^wireguard://", RegexOption.IGNORE_CASE), "wg://")
        val u = parseUriParts(normalized) ?: return null
        val host = u.host
        val port = u.port ?: 51820
        val key = u.userInfo.orEmpty()
        val remark = decodeUrlPart(u.rawFragment).ifBlank { "$host:$port" }
        return ParsedProxy(
            fingerprint = sha256("WG|$host|$port|$key"),
            rawUri = link.replace("&amp;", "&"),
            remark = remark,
            protocol = ProxyProtocol.WIREGUARD,
            host = host,
            port = port,
            transport = "udp",
            security = "noise",
            sni = host,
            preferredCore = CoreType.SING_BOX
        )
    }

    private fun parseGenericUri(
        link: String,
        protocol: ProxyProtocol,
        defaultPort: Int,
        core: CoreType
    ): ParsedProxy? {
        val u = parseUriParts(link) ?: return null
        val host = u.host
        val port = u.port ?: defaultPort
        val user = u.userInfo.orEmpty()
        val remark = decodeUrlPart(u.rawFragment).ifBlank { "$host:$port" }
        return ParsedProxy(
            fingerprint = sha256("${protocol.name}|$host|$port|$user"),
            rawUri = link.replace("&amp;", "&"),
            remark = remark,
            protocol = protocol,
            host = host,
            port = port,
            transport = "tcp",
            security = "none",
            sni = host,
            preferredCore = core
        )
    }

    fun isTcpDesyncEligible(parsed: ParsedProxy): Boolean {
        if (parsed.transport.equals("quic", ignoreCase = true)) return false
        return parsed.protocol in setOf(
            ProxyProtocol.VLESS,
            ProxyProtocol.VMESS,
            ProxyProtocol.TROJAN,
            ProxyProtocol.SHADOWSOCKS,
            ProxyProtocol.SSH,
            ProxyProtocol.SOCKS
        )
    }

    /**
     * Generates a complete Xray-core configuration JSON for SOCKS5 (and optional HTTP inbound on socksPort + 1).
     */
    fun toXrayConfig(
        link: String,
        socksPort: Int,
        defaultFingerprint: String = "chrome",
        routingMode: RoutingMode = RoutingMode.DIRECT_TEST,
        overrideHost: String? = null,
        overridePort: Int? = null,
        httpPort: Int? = null
    ): String? {
        val parsed = parse(link) ?: return null
        val rawOutbound = when (parsed.protocol) {
            ProxyProtocol.SHADOWSOCKS -> buildXrayShadowsocks(link)
            ProxyProtocol.VMESS -> buildXrayVmess(link, defaultFingerprint)
            ProxyProtocol.TROJAN -> buildXrayTrojan(link, defaultFingerprint)
            ProxyProtocol.VLESS -> buildXrayVless(link, defaultFingerprint)
            ProxyProtocol.SOCKS -> buildXraySocks(parsed, link)
            else -> null
        } ?: return null

        val outbound = rawOutbound.toMutableMap().apply {
            put("tag", JsonPrimitive("proxy"))
            if (!overrideHost.isNullOrBlank() && overridePort != null && overridePort in 1..65535) {
                val settingsObj = (this["settings"] as? JsonObject)?.toMutableMap()
                if (settingsObj != null) {
                    (settingsObj["servers"] as? JsonArray)?.let { servers ->
                        if (servers.isNotEmpty()) {
                            val first = servers[0].jsonObject.toMutableMap().apply {
                                put("address", JsonPrimitive(overrideHost))
                                put("port", JsonPrimitive(overridePort))
                            }
                            settingsObj["servers"] = JsonArray(listOf(JsonObject(first)) + servers.drop(1))
                        }
                    }
                    (settingsObj["vnext"] as? JsonArray)?.let { vnext ->
                        if (vnext.isNotEmpty()) {
                            val first = vnext[0].jsonObject.toMutableMap().apply {
                                put("address", JsonPrimitive(overrideHost))
                                put("port", JsonPrimitive(overridePort))
                            }
                            settingsObj["vnext"] = JsonArray(listOf(JsonObject(first)) + vnext.drop(1))
                        }
                    }
                    put("settings", JsonObject(settingsObj))
                }
            }
        }

        val root = buildJsonObject {
            put("log", buildJsonObject { put("loglevel", "warning") })
            put("dns", buildJsonObject {
                put("servers", buildJsonArray { Probes.DNS.forEach { add(JsonPrimitive(it)) } })
            })
            put("inbounds", buildJsonArray {
                add(buildJsonObject {
                    put("port", socksPort)
                    put("listen", "127.0.0.1")
                    put("protocol", "socks")
                    put("settings", buildJsonObject {
                        put("auth", "noauth")
                        put("udp", true)
                    })
                    put("sniffing", buildJsonObject {
                        put("enabled", true)
                        put("destOverride", buildJsonArray {
                            add(JsonPrimitive("http"))
                            add(JsonPrimitive("tls"))
                            add(JsonPrimitive("quic"))
                        })
                    })
                })
                if (httpPort != null && httpPort in 1..65535) {
                    add(buildJsonObject {
                        put("port", httpPort)
                        put("listen", "127.0.0.1")
                        put("protocol", "http")
                        put("settings", buildJsonObject { put("allowTransparent", false) })
                    })
                }
            })
            put("outbounds", buildJsonArray {
                add(JsonObject(outbound))
                add(buildJsonObject {
                    put("protocol", "freedom")
                    put("tag", "direct")
                })
            })
            if (routingMode == RoutingMode.SMART_BYPASS) {
                put("routing", buildJsonObject {
                    put("domainStrategy", "AsIs")
                    put("rules", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "field")
                            put("ip", buildJsonArray {
                                listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8", "fc00::/7")
                                    .forEach { add(JsonPrimitive(it)) }
                            })
                            put("outboundTag", "direct")
                        })
                    })
                })
            }
        }
        return root.toString()
    }

    /**
     * Generates a complete sing-box configuration JSON with SOCKS5 or mixed SOCKS5+HTTP inbound.
     */
    fun toSingBoxConfig(
        link: String,
        socksPort: Int,
        defaultFingerprint: String = "chrome",
        routingMode: RoutingMode = RoutingMode.DIRECT_TEST,
        overrideHost: String? = null,
        overridePort: Int? = null,
        mixedMode: Boolean = false
    ): String? {
        val parsed = parse(link) ?: return null
        val rawOutbound = buildSingBoxOutbound(parsed, defaultFingerprint) ?: return null
        val outbound = rawOutbound.toMutableMap().apply {
            if (!overrideHost.isNullOrBlank() && overridePort != null && overridePort in 1..65535 &&
                parsed.protocol != ProxyProtocol.WIREGUARD
            ) {
                put("server", JsonPrimitive(overrideHost))
                put("server_port", JsonPrimitive(overridePort))
            }
        }

        val isWg = parsed.protocol == ProxyProtocol.WIREGUARD
        val root = buildJsonObject {
            put("log", buildJsonObject {
                put("level", "warn")
                put("timestamp", true)
            })
            put("dns", buildJsonObject {
                put("servers", buildJsonArray {
                    add(buildJsonObject {
                        put("tag", "remote-dns")
                        put("type", "udp")
                        put("server", "1.1.1.1")
                        put("detour", "proxy")
                    })
                    add(buildJsonObject {
                        put("tag", "local-dns")
                        put("type", "local")
                    })
                })
                put("final", "remote-dns")
            })
            put("inbounds", buildJsonArray {
                add(buildJsonObject {
                    put("type", if (mixedMode) "mixed" else "socks")
                    put("tag", if (mixedMode) "mixed-in" else "socks-in")
                    put("listen", "127.0.0.1")
                    put("listen_port", socksPort)
                })
            })
            if (isWg) {
                put("endpoints", buildJsonArray { add(JsonObject(outbound)) })
            }
            put("outbounds", buildJsonArray {
                if (!isWg) add(JsonObject(outbound))
                add(buildJsonObject {
                    put("type", "direct")
                    put("tag", "direct")
                })
            })
            put("route", buildJsonObject {
                put("rules", buildJsonArray {
                    add(buildJsonObject { put("action", "sniff") })
                    add(buildJsonObject {
                        put("protocol", "dns")
                        put("action", "hijack-dns")
                    })
                    if (routingMode == RoutingMode.SMART_BYPASS) {
                        add(buildJsonObject {
                            put("ip_is_private", true)
                            put("outbound", "direct")
                        })
                    }
                })
                put("default_domain_resolver", "local-dns")
                put("final", "proxy")
            })
        }
        return root.toString()
    }

    private fun buildSingBoxOutbound(parsed: ParsedProxy, defaultFp: String): JsonObject? = when (parsed.protocol) {
        ProxyProtocol.VLESS -> buildSingBoxVless(parsed, defaultFp)
        ProxyProtocol.VMESS -> buildSingBoxVmess(parsed, defaultFp)
        ProxyProtocol.TROJAN -> buildSingBoxTrojan(parsed, defaultFp)
        ProxyProtocol.SHADOWSOCKS -> buildSingBoxSs(parsed)
        ProxyProtocol.HYSTERIA2 -> buildSingBoxHy2(parsed)
        ProxyProtocol.TUIC -> buildSingBoxTuic(parsed)
        ProxyProtocol.WIREGUARD -> buildSingBoxWireGuard(parsed)
        ProxyProtocol.SSH -> buildSingBoxSsh(parsed)
        ProxyProtocol.SOCKS -> buildSingBoxSocks(parsed)
        else -> null
    }

    private fun buildSingBoxVless(parsed: ParsedProxy, defaultFp: String): JsonObject? {
        val u = parseUriParts(parsed.rawUri) ?: return null
        val uuid = u.userInfo?.substringBefore(':') ?: return null
        val qs = parseQuery(u.rawQuery)
        val fp = normalizeFingerprint(qs["fp"], defaultFp)
        val rawFlow = decodeUrlPart(qs["flow"]).trim()
        val flow = if (rawFlow.equals("xtls-rprx-vision-udp443", ignoreCase = true)) "xtls-rprx-vision" else rawFlow
        return buildJsonObject {
            put("type", "vless")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("uuid", uuid)
            if (flow.isNotBlank()) put("flow", flow)
            buildSingBoxTransport(qs, parsed.host)?.let { put("transport", it) }
            buildSingBoxTls(qs, parsed.security, parsed.sni, fp)?.let { put("tls", it) }
        }
    }

    private fun buildSingBoxTrojan(parsed: ParsedProxy, defaultFp: String): JsonObject? {
        val u = parseUriParts(parsed.rawUri) ?: return null
        val pw = u.userInfo ?: return null
        val qs = parseQuery(u.rawQuery)
        val fp = normalizeFingerprint(qs["fp"], defaultFp)
        return buildJsonObject {
            put("type", "trojan")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("password", pw)
            buildSingBoxTransport(qs, parsed.host)?.let { put("transport", it) }
            buildSingBoxTls(qs, "tls", parsed.sni, fp)?.let { put("tls", it) }
        }
    }

    private fun buildSingBoxVmess(parsed: ParsedProxy, defaultFp: String): JsonObject? {
        val payload = parsed.rawUri.substringAfter("://").substringBefore("#")
        val j = jsonParser.parseToJsonElement(decodeB64(payload) ?: return null).jsonObject
        val id = j.optStr("id")
        val aid = j.optIntVal("aid", 0)
        val net = j.optStr("net", "tcp").lowercase()
        val hostH = j.optStr("host").ifBlank { parsed.host }
        val path = j.optStr("path", "/").ifBlank { "/" }
        val fp = j.optStr("fp").ifBlank { defaultFp }
        val insecure = j.optStr("allowInsecure") == "1" || j.optStr("insecure") == "1"

        return buildJsonObject {
            put("type", "vmess")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("uuid", id)
            put("alter_id", aid)
            put("security", "auto")
            if (net == "ws") {
                put("transport", buildJsonObject {
                    put("type", "ws")
                    put("path", path)
                    put("headers", buildJsonObject { put("Host", hostH) })
                })
            } else if (net == "grpc") {
                put("transport", buildJsonObject {
                    put("type", "grpc")
                    put("service_name", path)
                })
            }
            if (parsed.security == "tls") {
                put("tls", buildJsonObject {
                    put("enabled", true)
                    put("server_name", parsed.sni)
                    put("insecure", insecure)
                    put("utls", buildJsonObject {
                        put("enabled", true)
                        put("fingerprint", fp)
                    })
                })
            }
        }
    }

    private fun buildSingBoxSs(parsed: ParsedProxy): JsonObject? {
        val body = parsed.rawUri.substringAfter("://").substringBefore("#").substringBefore("?").trimEnd('/')
        val userInfo = if (!body.contains('@')) {
            decodeB64(body)?.substringBeforeLast('@') ?: return null
        } else {
            val raw = body.substringBeforeLast('@')
            if (raw.contains(':')) raw else (decodeB64(raw) ?: return null)
        }
        val method = userInfo.substringBefore(':')
        val password = userInfo.substringAfter(':')
        return buildJsonObject {
            put("type", "shadowsocks")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("method", method)
            put("password", password)
        }
    }

    private fun buildSingBoxHy2(parsed: ParsedProxy): JsonObject? {
        val normalized = parsed.rawUri.replaceFirst(Regex("^hysteria2://", RegexOption.IGNORE_CASE), "hy2://")
        val u = parseUriParts(normalized) ?: return null
        val qs = parseQuery(u.rawQuery)
        val insecure = isTruthyParam(qs["insecure"]) || isTruthyParam(qs["allowInsecure"])
        val obfs = decodeUrlPart(qs["obfs"])
        val obfsPw = decodeUrlPart(qs["obfs-password"])
        return buildJsonObject {
            put("type", "hysteria2")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("password", u.userInfo.orEmpty())
            if (obfs.isNotBlank() && obfsPw.isNotBlank()) {
                put("obfs", buildJsonObject {
                    put("type", obfs)
                    put("password", obfsPw)
                })
            }
            put("tls", buildJsonObject {
                put("enabled", true)
                put("server_name", parsed.sni)
                put("insecure", insecure)
                put("alpn", buildJsonArray { add(JsonPrimitive("h3")) })
            })
        }
    }

    private fun buildSingBoxTuic(parsed: ParsedProxy): JsonObject? {
        val u = parseUriParts(parsed.rawUri) ?: return null
        val qs = parseQuery(u.rawQuery)
        val ui = u.userInfo.orEmpty()
        val uuid = ui.substringBefore(':')
        val password = ui.substringAfter(':', "")
        val insecure = isTruthyParam(qs["insecure"]) || isTruthyParam(qs["allow_insecure"]) || isTruthyParam(qs["allowInsecure"])
        return buildJsonObject {
            put("type", "tuic")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("uuid", uuid)
            put("password", password)
            put("congestion_control", qs["congestion_control"] ?: "bbr")
            put("tls", buildJsonObject {
                put("enabled", true)
                put("server_name", parsed.sni)
                put("insecure", insecure)
                put("alpn", buildJsonArray { add(JsonPrimitive("h3")) })
            })
        }
    }

    private fun buildSingBoxWireGuard(parsed: ParsedProxy): JsonObject? {
        val normalized = parsed.rawUri.replaceFirst(Regex("^wireguard://", RegexOption.IGNORE_CASE), "wg://")
        val u = parseUriParts(normalized) ?: return null
        val qs = parseQuery(u.rawQuery)
        val privKey = u.userInfo.orEmpty()
        val pubKey = decodeUrlPart(qs["publickey"].orEmpty())
        val address = decodeUrlPart(qs["address"].orEmpty()).split(',').map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("10.0.0.2/32") }
        return buildJsonObject {
            put("type", "wireguard")
            put("tag", "proxy")
            put("system", false)
            put("mtu", qs["mtu"]?.toIntOrNull() ?: 1280)
            put("address", buildJsonArray { address.forEach { add(JsonPrimitive(it)) } })
            put("private_key", privKey)
            put("peers", buildJsonArray {
                add(buildJsonObject {
                    put("address", parsed.host)
                    put("port", parsed.port)
                    if (pubKey.isNotBlank()) put("public_key", pubKey)
                    put("allowed_ips", buildJsonArray {
                        add(JsonPrimitive("0.0.0.0/0"))
                        add(JsonPrimitive("::/0"))
                    })
                })
            })
        }
    }

    private fun buildSingBoxSsh(parsed: ParsedProxy): JsonObject {
        val u = parseUriParts(parsed.rawUri)
        val ui = u?.userInfo.orEmpty()
        val user = ui.substringBefore(':')
        val pw = ui.substringAfter(':', "")
        return buildJsonObject {
            put("type", "ssh")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("user", user)
            if (pw.isNotBlank()) put("password", pw)
        }
    }

    private fun buildSingBoxSocks(parsed: ParsedProxy): JsonObject {
        val u = parseUriParts(parsed.rawUri)
        val ui = u?.userInfo.orEmpty()
        return buildJsonObject {
            put("type", "socks")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            if (ui.contains(':')) {
                put("username", ui.substringBefore(':'))
                put("password", ui.substringAfter(':'))
            }
        }
    }

    private fun buildSingBoxTransport(qs: Map<String, String>, host: String): JsonObject? {
        val net = qs["type"]?.lowercase() ?: "tcp"
        val path = decodeUrlPart(qs["path"].orEmpty()).ifBlank { "/" }
        val hostHeader = decodeUrlPart(qs["host"].orEmpty()).ifBlank { host }
        return when (net) {
            "ws" -> buildJsonObject {
                put("type", "ws")
                put("path", path)
                put("headers", buildJsonObject { put("Host", hostHeader) })
            }
            "grpc" -> buildJsonObject {
                put("type", "grpc")
                put("service_name", decodeUrlPart(qs["serviceName"].orEmpty()).ifBlank { path.trimStart('/') })
            }
            "httpupgrade" -> buildJsonObject {
                put("type", "httpupgrade")
                put("host", hostHeader)
                put("path", path)
            }
            else -> null
        }
    }

    private fun buildSingBoxTls(
        qs: Map<String, String>,
        security: String,
        sni: String,
        fp: String
    ): JsonObject? {
        if (security == "none" || security.isBlank()) return null
        val insecure = isTruthyParam(qs["allowInsecure"]) || isTruthyParam(qs["insecure"])
        val alpn = decodeUrlPart(qs["alpn"]).split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val pbk = decodeUrlPart(qs["pbk"]).trim()
        val sid = decodeUrlPart(qs["sid"]).trim()
        return buildJsonObject {
            put("enabled", true)
            put("server_name", sni)
            put("insecure", insecure)
            if (alpn.isNotEmpty()) put("alpn", buildJsonArray { alpn.forEach { add(JsonPrimitive(it)) } })
            put("utls", buildJsonObject {
                put("enabled", true)
                put("fingerprint", fp)
            })
            if (security == "reality" && pbk.isNotBlank()) {
                put("reality", buildJsonObject {
                    put("enabled", true)
                    put("public_key", pbk)
                    put("short_id", sid)
                })
            }
        }
    }

    private fun buildXrayShadowsocks(link: String): JsonObject? {
        val body = link.substringAfter("://").substringBefore("#").substringBefore("?").trimEnd('/')
        val ui: String
        val hp: String
        if (!body.contains('@')) {
            val dec = decodeB64(body) ?: return null
            val at = dec.lastIndexOf('@')
            if (at < 0) return null
            ui = dec.substring(0, at)
            hp = dec.substring(at + 1)
        } else {
            val at = body.lastIndexOf('@')
            val rawUi = body.substring(0, at)
            hp = body.substring(at + 1)
            ui = if (rawUi.contains(':')) rawUi else (decodeB64(rawUi) ?: return null)
        }
        val method = ui.substringBefore(':')
        val password = ui.substringAfter(':')
        val host = hp.substringBeforeLast(':').removeSurrounding("[", "]")
        val port = hp.substringAfterLast(':').toIntOrNull() ?: return null
        return buildJsonObject {
            put("protocol", "shadowsocks")
            put("settings", buildJsonObject {
                put("servers", buildJsonArray {
                    add(buildJsonObject {
                        put("address", host)
                        put("port", port)
                        put("method", method)
                        put("password", password)
                    })
                })
            })
        }
    }

    private fun buildXrayVmess(link: String, defaultFp: String): JsonObject? {
        val payload = link.substringAfter("://").substringBefore("#")
        val j = jsonParser.parseToJsonElement(decodeB64(payload) ?: return null).jsonObject
        val host = j.optStr("add")
        val port = j.optIntVal("port")
        if (host.isEmpty() || port == 0) return null
        val id = j.optStr("id")
        val aid = j.optIntVal("aid", 0)
        val net = j.optStr("net", "tcp")
        val tls = j.optStr("tls")
        val hostH = j.optStr("host").ifBlank { host }
        val sni = j.optStr("sni").ifBlank { hostH }
        val path = j.optStr("path").ifEmpty { "/" }
        val fp = j.optStr("fp").ifBlank { j.optStr("fingerprint").ifBlank { defaultFp } }
        val alpn = j.optStr("alpn")
        val insecure = j.optStr("allowInsecure") == "1" || j.optStr("insecure") == "1"

        val stream = buildJsonObject {
            put("network", net)
            if (net == "ws") {
                put("wsSettings", buildJsonObject {
                    put("path", path)
                    put("headers", buildJsonObject { put("Host", hostH) })
                })
            } else if (net == "grpc") {
                put("grpcSettings", buildJsonObject { put("serviceName", path.trimStart('/')) })
            }
            if (tls == "tls" || tls == "1" || tls == "true") {
                put("security", "tls")
                put("tlsSettings", xrayTlsJson(sni, fp, alpn, insecure))
            }
        }

        return buildJsonObject {
            put("protocol", "vmess")
            put("settings", buildJsonObject {
                put("vnext", buildJsonArray {
                    add(buildJsonObject {
                        put("address", host)
                        put("port", port)
                        put("users", buildJsonArray {
                            add(buildJsonObject {
                                put("id", id)
                                put("alterId", aid)
                                put("security", "auto")
                            })
                        })
                    })
                })
            })
            put("streamSettings", stream)
        }
    }

    private fun buildXrayTrojan(link: String, defaultFp: String): JsonObject? {
        val u = parseUriParts(link) ?: return null
        val pw = u.userInfo ?: return null
        val host = u.host
        val port = u.port ?: 443
        val qs = parseQuery(u.rawQuery)
        val net = qs["type"]?.lowercase()?.ifBlank { "tcp" } ?: "tcp"
        val sni = decodeUrlPart(qs["sni"]).ifBlank { decodeUrlPart(qs["host"]) }.ifBlank { host }
        val fp = normalizeFingerprint(qs["fp"], defaultFp)
        val alpn = decodeUrlPart(qs["alpn"])
        val insecure = isTruthyParam(qs["allowInsecure"]) || isTruthyParam(qs["insecure"])
        return buildJsonObject {
            put("protocol", "trojan")
            put("settings", buildJsonObject {
                put("servers", buildJsonArray {
                    add(buildJsonObject {
                        put("address", host)
                        put("port", port)
                        put("password", pw)
                    })
                })
            })
            put("streamSettings", buildXrayStream(net, "tls", qs, host, sni, fp, alpn, insecure))
        }
    }

    private fun buildXrayVless(link: String, defaultFp: String): JsonObject? {
        val u = parseUriParts(link) ?: return null
        val uid = u.userInfo?.substringBefore(':') ?: return null
        val host = u.host
        val port = u.port ?: 443
        val qs = parseQuery(u.rawQuery)
        val net = qs["type"]?.lowercase()?.ifBlank { "tcp" } ?: "tcp"
        val sec = qs["security"]?.lowercase()?.ifBlank { "tls" } ?: "tls"
        val sni = decodeUrlPart(qs["sni"]).ifBlank { decodeUrlPart(qs["host"]) }.ifBlank { host }
        val fp = normalizeFingerprint(qs["fp"], defaultFp)
        val alpn = decodeUrlPart(qs["alpn"])
        val flow = decodeUrlPart(qs["flow"]).trim()
        val insecure = isTruthyParam(qs["allowInsecure"]) || isTruthyParam(qs["insecure"])

        return buildJsonObject {
            put("protocol", "vless")
            put("settings", buildJsonObject {
                put("vnext", buildJsonArray {
                    add(buildJsonObject {
                        put("address", host)
                        put("port", port)
                        put("users", buildJsonArray {
                            add(buildJsonObject {
                                put("id", uid)
                                put("encryption", "none")
                                if (flow.isNotBlank()) put("flow", flow)
                            })
                        })
                    })
                })
            })
            put("streamSettings", buildXrayStream(net, sec, qs, host, sni, fp, alpn, insecure))
        }
    }

    private fun buildXraySocks(parsed: ParsedProxy, link: String): JsonObject {
        val u = parseUriParts(link)
        val ui = u?.userInfo.orEmpty()
        return buildJsonObject {
            put("protocol", "socks")
            put("settings", buildJsonObject {
                put("servers", buildJsonArray {
                    add(buildJsonObject {
                        put("address", parsed.host)
                        put("port", parsed.port)
                        if (ui.contains(':')) {
                            put("users", buildJsonArray {
                                add(buildJsonObject {
                                    put("user", ui.substringBefore(':'))
                                    put("pass", ui.substringAfter(':'))
                                })
                            })
                        }
                    })
                })
            })
        }
    }

    private fun buildXrayStream(
        net: String,
        sec: String,
        qs: Map<String, String>,
        host: String,
        sni: String,
        fp: String,
        alpn: String,
        insecure: Boolean
    ): JsonObject {
        val path = decodeUrlPart(qs["path"].orEmpty()).ifBlank { "/" }
        val hostH = decodeUrlPart(qs["host"].orEmpty()).ifBlank { host }
        return buildJsonObject {
            put("network", net)
            when (net) {
                "ws" -> put("wsSettings", buildJsonObject {
                    put("path", path)
                    put("headers", buildJsonObject { put("Host", hostH) })
                })
                "grpc" -> put("grpcSettings", buildJsonObject {
                    put("serviceName", decodeUrlPart(qs["serviceName"].orEmpty()).ifBlank { path.trimStart('/') })
                })
                "httpupgrade" -> put("httpupgradeSettings", buildJsonObject {
                    put("path", path)
                    put("host", hostH)
                })
                "xhttp", "splithttp" -> put("xhttpSettings", buildJsonObject {
                    put("path", path)
                    put("host", hostH)
                })
            }
            when (sec) {
                "tls", "1", "true" -> {
                    put("security", "tls")
                    put("tlsSettings", xrayTlsJson(sni, fp, alpn, insecure))
                }
                "reality" -> {
                    put("security", "reality")
                    put("realitySettings", buildJsonObject {
                        put("serverName", sni)
                        put("fingerprint", fp)
                        decodeUrlPart(qs["pbk"]).trim().takeIf { it.isNotBlank() }?.let { put("publicKey", it) }
                        decodeUrlPart(qs["sid"]).trim().takeIf { it.isNotBlank() }?.let { put("shortId", it) }
                    })
                }
            }
        }
    }

    private fun xrayTlsJson(sni: String, fp: String, alpn: String, insecure: Boolean): JsonObject =
        buildJsonObject {
            put("serverName", sni)
            put("fingerprint", fp)
            val list = alpn.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (list.isNotEmpty()) put("alpn", buildJsonArray { list.forEach { add(JsonPrimitive(it)) } })
            if (insecure) put("allowInsecure", true)
        }

    private data class UriParts(
        val userInfo: String?,
        val host: String,
        val port: Int?,
        val rawQuery: String?,
        val rawFragment: String?
    )

    private fun parseUriParts(link: String): UriParts? {
        val clean = link.trim().replace("&amp;", "&")
        val fragIdx = clean.indexOf('#')
        val rawFragment = if (fragIdx >= 0) clean.substring(fragIdx + 1) else null
        val withoutFrag = if (fragIdx >= 0) clean.substring(0, fragIdx) else clean
        val schemeEnd = withoutFrag.indexOf("://")
        if (schemeEnd <= 0) return null
        val afterScheme = withoutFrag.substring(schemeEnd + 3)
        val qIdx = afterScheme.indexOf('?')
        val rawQuery = if (qIdx >= 0) afterScheme.substring(qIdx + 1) else null
        val authorityPath = if (qIdx >= 0) afterScheme.substring(0, qIdx) else afterScheme
        val authority = authorityPath.substringBefore('/')
        val atIdx = authority.lastIndexOf('@')
        val userInfo = if (atIdx >= 0) decodeUrlPart(authority.substring(0, atIdx)) else null
        val hostPort = if (atIdx >= 0) authority.substring(atIdx + 1) else authority
        val (host, port) = if (hostPort.startsWith("[")) {
            val closeBracket = hostPort.indexOf(']')
            if (closeBracket <= 1) return null
            val h = hostPort.substring(1, closeBracket)
            val after = hostPort.substring(closeBracket + 1)
            val p = if (after.startsWith(":")) after.substring(1).toIntOrNull() else null
            h to p
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon > 0) hostPort.substring(0, colon) to hostPort.substring(colon + 1).toIntOrNull()
            else hostPort to null
        }
        if (host.isBlank()) return null
        return UriParts(userInfo, host.trim(), port, rawQuery, rawFragment)
    }

    private fun normalizeFingerprint(raw: String?, fallback: String): String {
        val dec = decodeUrlPart(raw).trim().lowercase()
        return if (dec.isBlank() || dec == "none" || dec == "null") fallback else dec
    }

    private fun isTruthyParam(raw: String?): Boolean {
        val v = decodeUrlPart(raw).trim().lowercase()
        return v == "1" || v == "true" || v == "yes"
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.replace("&amp;", "&")
            .split('&')
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null
                else part.substring(0, idx).removePrefix("amp;") to part.substring(idx + 1)
            }.toMap()
    }

    private fun decodeUrlPart(s: String?): String = MultiplatformUtils.urlDecode(s)
    private fun sha256(s: String): String = MultiplatformUtils.sha256Hex(s, takeBytes = 12)

    private fun JsonObject.optStr(key: String, default: String = ""): String =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: default

    private fun JsonObject.optIntVal(key: String, default: Int = 0): Int =
        runCatching { this[key]?.jsonPrimitive?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() } }.getOrNull()
            ?: default
}
