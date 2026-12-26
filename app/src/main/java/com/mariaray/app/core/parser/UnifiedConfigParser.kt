package com.mariaray.app.core.parser

import android.util.Base64
import com.mariaray.app.Probes
import com.mariaray.app.data.model.CoreType
import com.mariaray.app.data.model.ParsedProxy
import com.mariaray.app.data.model.ProxyProtocol
import com.mariaray.app.data.model.RoutingMode
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.security.MessageDigest

object UnifiedConfigParser {
    private val SUPPORTED_PREFIXES = ProxyProtocol.entries.flatMap { it.schemePrefixes }

    fun decodeB64(input: String): String? = try {
        var t = input.trim()
            .replace('-', '+')
            .replace('_', '/')
            .replace("\n", "")
            .replace("\r", "")
            .replace(" ", "")
        while (t.length % 4 != 0) t += "="
        String(Base64.decode(t, Base64.DEFAULT), Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }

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

        // Direct extraction first
        schemeRegex.findAll(trimmed).forEach { candidates.add(cleanTrailingPunct(it.value)) }

        // If nothing found and looks like base64, decode and scan
        if (candidates.isEmpty()) {
            val decoded = decodeB64(trimmed)
            if (!decoded.isNullOrBlank()) {
                schemeRegex.findAll(decoded).forEach { candidates.add(cleanTrailingPunct(it.value)) }
            }
        } else {
            // Also check individual lines in case mixed base64 lines exist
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

    private fun cleanTrailingPunct(uri: String): String {
        return uri.trim()
            .replace("&amp;", "&")
            .trimEnd(',', ';', '.', ')', ']', '"', '\'')
    }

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
        val j = JSONObject(rawJson)
        val host = j.optString("add").trim()
        val port = j.optInt("port", j.optString("port").toIntOrNull() ?: 0)
        val id = j.optString("id").trim()
        if (host.isEmpty() || port == 0 || id.isEmpty()) return null
        val net = j.optString("net", "tcp").lowercase().ifBlank { "tcp" }
        val tls = j.optString("tls", "").lowercase()
        val security = if (tls == "tls" || tls == "1" || tls == "true") "tls" else "none"
        val sni = j.optString("sni").ifBlank { j.optString("host").ifBlank { host } }
        val remark = j.optString("ps").ifBlank { "$host:$port" }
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

    fun toXrayConfig(
        link: String,
        socksPort: Int,
        defaultFingerprint: String = "chrome",
        routingMode: RoutingMode = RoutingMode.DIRECT_TEST,
        overrideHost: String? = null,
        overridePort: Int? = null
    ): String? {
        val parsed = parse(link) ?: return null
        val outbound = when (parsed.protocol) {
            ProxyProtocol.SHADOWSOCKS -> buildXrayShadowsocks(link)
            ProxyProtocol.VMESS -> buildXrayVmess(link, defaultFingerprint)
            ProxyProtocol.TROJAN -> buildXrayTrojan(link, defaultFingerprint)
            ProxyProtocol.VLESS -> buildXrayVless(link, defaultFingerprint)
            ProxyProtocol.SOCKS -> buildXraySocks(parsed, link)
            else -> null
        } ?: return null
        outbound.put("tag", "proxy")
        if (!overrideHost.isNullOrBlank() && overridePort != null && overridePort in 1..65535) {
            val settingsObj = outbound.optJSONObject("settings")
            settingsObj?.optJSONArray("servers")?.optJSONObject(0)?.apply {
                put("address", overrideHost)
                put("port", overridePort)
            }
            settingsObj?.optJSONArray("vnext")?.optJSONObject(0)?.apply {
                put("address", overrideHost)
                put("port", overridePort)
            }
        }

        val outbounds = JSONArray().apply {
            put(outbound)
            put(JSONObject().put("protocol", "freedom").put("tag", "direct"))
        }

        val root = JSONObject().apply {
            put("log", JSONObject().put("loglevel", "warning"))
            put("dns", JSONObject().put("servers", JSONArray(Probes.DNS)))
            put("inbounds", JSONArray().put(
                JSONObject().apply {
                    put("port", socksPort)
                    put("listen", "127.0.0.1")
                    put("protocol", "socks")
                    put("settings", JSONObject().put("auth", "noauth").put("udp", true))
                    put(
                        "sniffing",
                        JSONObject().apply {
                            put("enabled", true)
                            put("destOverride", JSONArray(listOf("http", "tls", "quic")))
                        }
                    )
                }
            ))
            put("outbounds", outbounds)
            if (routingMode == RoutingMode.SMART_BYPASS) {
                put(
                    "routing",
                    JSONObject().apply {
                        put("domainStrategy", "AsIs")
                        put(
                            "rules",
                            JSONArray().put(
                                JSONObject().apply {
                                    put("type", "field")
                                    put(
                                        "ip",
                                        JSONArray(
                                            listOf(
                                                "10.0.0.0/8",
                                                "172.16.0.0/12",
                                                "192.168.0.0/16",
                                                "127.0.0.0/8",
                                                "fc00::/7"
                                            )
                                        )
                                    )
                                    put("outboundTag", "direct")
                                }
                            )
                        )
                    }
                )
            }
        }
        return root.toString()
    }

    fun toSingBoxSocksConfig(
        link: String,
        socksPort: Int,
        defaultFingerprint: String = "chrome",
        routingMode: RoutingMode = RoutingMode.DIRECT_TEST,
        overrideHost: String? = null,
        overridePort: Int? = null
    ): String? {
        val parsed = parse(link) ?: return null
        val outbound = buildSingBoxOutbound(parsed, defaultFingerprint) ?: return null
        if (!overrideHost.isNullOrBlank() && overridePort != null && overridePort in 1..65535 &&
            parsed.protocol != ProxyProtocol.WIREGUARD
        ) {
            outbound.put("server", overrideHost)
            outbound.put("server_port", overridePort)
        }
        return buildSingBoxRoot(
            outbound = outbound,
            socksPort = socksPort,
            isWireGuardEndpoint = parsed.protocol == ProxyProtocol.WIREGUARD,
            routingMode = routingMode
        )
    }

    data class BatchOutboundEntry(
        val proxy: ParsedProxy,
        val localPort: Int,
        val overrideHost: String? = null,
        val overridePort: Int? = null
    )

    /**
     * Builds ONE sing-box JSON config exposing N local SOCKS5 ports mapped 1-to-1 to N proxy
     * outbounds (`in_i` -> `out_i`). Lets a single OS process verify 24–36 proxies in parallel,
     * eliminating per-proxy Go runtime cold-start overhead on huge 1,500+ node subscriptions.
     */
    fun toSingBoxBatchConfig(
        entries: List<BatchOutboundEntry>,
        defaultFingerprint: String = "chrome"
    ): Pair<String, List<BatchOutboundEntry>>? {
        if (entries.isEmpty()) return null
        val inbounds = JSONArray()
        val outbounds = JSONArray()
        val rules = JSONArray()
        val accepted = ArrayList<BatchOutboundEntry>(entries.size)

        entries.forEachIndexed { idx, entry ->
            if (entry.proxy.protocol == ProxyProtocol.WIREGUARD) return@forEachIndexed
            val ob = buildSingBoxOutbound(entry.proxy, defaultFingerprint) ?: return@forEachIndexed
            val inTag = "in_$idx"
            val outTag = "out_$idx"
            ob.put("tag", outTag)
            if (!entry.overrideHost.isNullOrBlank() && entry.overridePort != null && entry.overridePort in 1..65535) {
                ob.put("server", entry.overrideHost)
                ob.put("server_port", entry.overridePort)
            }
            inbounds.put(
                JSONObject().apply {
                    put("type", "socks")
                    put("tag", inTag)
                    put("listen", "127.0.0.1")
                    put("listen_port", entry.localPort)
                }
            )
            outbounds.put(ob)
            rules.put(
                JSONObject().apply {
                    put("inbound", JSONArray().put(inTag))
                    put("outbound", outTag)
                }
            )
            accepted.add(entry)
        }
        if (accepted.isEmpty()) return null
        outbounds.put(JSONObject().put("type", "direct").put("tag", "direct"))

        val root = JSONObject().apply {
            put("log", JSONObject().put("level", "error"))
            put(
                "dns",
                JSONObject().apply {
                    put(
                        "servers",
                        JSONArray().put(
                            JSONObject()
                                .put("tag", "local-dns")
                                .put("type", "local")
                        )
                    )
                    put("final", "local-dns")
                }
            )
            put("inbounds", inbounds)
            put("outbounds", outbounds)
            put(
                "route",
                JSONObject().apply {
                    put("rules", rules)
                    put("default_domain_resolver", "local-dns")
                    put("final", "direct")
                }
            )
        }
        return root.toString() to accepted
    }

    /**
     * Builds ONE xray JSON config exposing N local SOCKS5 ports mapped 1-to-1 to N proxy
     * outbounds (`in_i` -> `out_i`) for high-throughput batch verification.
     */
    fun toXrayBatchConfig(
        entries: List<BatchOutboundEntry>,
        defaultFingerprint: String = "chrome"
    ): Pair<String, List<BatchOutboundEntry>>? {
        if (entries.isEmpty()) return null
        val inbounds = JSONArray()
        val outbounds = JSONArray()
        val rules = JSONArray()
        val accepted = ArrayList<BatchOutboundEntry>(entries.size)

        entries.forEachIndexed { idx, entry ->
            val ob = when (entry.proxy.protocol) {
                ProxyProtocol.SHADOWSOCKS -> buildXrayShadowsocks(entry.proxy.rawUri)
                ProxyProtocol.VMESS -> buildXrayVmess(entry.proxy.rawUri, defaultFingerprint)
                ProxyProtocol.TROJAN -> buildXrayTrojan(entry.proxy.rawUri, defaultFingerprint)
                ProxyProtocol.VLESS -> buildXrayVless(entry.proxy.rawUri, defaultFingerprint)
                ProxyProtocol.SOCKS -> buildXraySocks(entry.proxy, entry.proxy.rawUri)
                else -> null
            } ?: return@forEachIndexed
            val inTag = "in_$idx"
            val outTag = "out_$idx"
            ob.put("tag", outTag)
            if (!entry.overrideHost.isNullOrBlank() && entry.overridePort != null && entry.overridePort in 1..65535) {
                val settingsObj = ob.optJSONObject("settings")
                settingsObj?.optJSONArray("servers")?.optJSONObject(0)?.apply {
                    put("address", entry.overrideHost)
                    put("port", entry.overridePort)
                }
                settingsObj?.optJSONArray("vnext")?.optJSONObject(0)?.apply {
                    put("address", entry.overrideHost)
                    put("port", entry.overridePort)
                }
            }
            inbounds.put(
                JSONObject().apply {
                    put("tag", inTag)
                    put("port", entry.localPort)
                    put("listen", "127.0.0.1")
                    put("protocol", "socks")
                    put("settings", JSONObject().put("auth", "noauth").put("udp", true))
                }
            )
            outbounds.put(ob)
            rules.put(
                JSONObject().apply {
                    put("type", "field")
                    put("inboundTag", JSONArray().put(inTag))
                    put("outboundTag", outTag)
                }
            )
            accepted.add(entry)
        }
        if (accepted.isEmpty()) return null
        outbounds.put(JSONObject().put("protocol", "freedom").put("tag", "direct"))

        val root = JSONObject().apply {
            put("log", JSONObject().put("loglevel", "error"))
            put("inbounds", inbounds)
            put("outbounds", outbounds)
            put(
                "routing",
                JSONObject().apply {
                    put("domainStrategy", "AsIs")
                    put("rules", rules)
                }
            )
        }
        return root.toString() to accepted
    }

    fun toSingBoxTunConfig(
        link: String,
        @Suppress("UNUSED_PARAMETER") tunFd: Int,
        socksPort: Int,
        routingMode: RoutingMode,
        defaultFingerprint: String = "chrome",
        overrideHost: String? = null,
        overridePort: Int? = null
    ): String? = toSingBoxSocksConfig(link, socksPort, defaultFingerprint, routingMode, overrideHost, overridePort)

    private fun buildSingBoxRoot(
        outbound: JSONObject,
        socksPort: Int,
        isWireGuardEndpoint: Boolean,
        routingMode: RoutingMode
    ): String {
        val inbounds = JSONArray().put(
            JSONObject().apply {
                put("type", "socks")
                put("tag", "socks-in")
                put("listen", "127.0.0.1")
                put("listen_port", socksPort)
            }
        )

        val endpoints = JSONArray()
        val outbounds = JSONArray()
        if (isWireGuardEndpoint) {
            endpoints.put(outbound)
        } else {
            outbounds.put(outbound)
        }
        outbounds.put(JSONObject().put("type", "direct").put("tag", "direct"))

        val routeRules = JSONArray().apply {
            put(JSONObject().put("action", "sniff"))
            put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
            if (routingMode == RoutingMode.SMART_BYPASS) {
                put(JSONObject().put("ip_is_private", true).put("outbound", "direct"))
            }
        }

        val root = JSONObject().apply {
            put("log", JSONObject().put("level", "warn").put("timestamp", true))
            put(
                "dns",
                JSONObject().apply {
                    put(
                        "servers",
                        JSONArray().apply {
                            put(
                                JSONObject()
                                    .put("tag", "remote-dns")
                                    .put("type", "udp")
                                    .put("server", "1.1.1.1")
                                    .put("detour", "proxy")
                            )
                            put(
                                JSONObject()
                                    .put("tag", "local-dns")
                                    .put("type", "local")
                            )
                        }
                    )
                    put("final", "remote-dns")
                }
            )
            put("inbounds", inbounds)
            if (endpoints.length() > 0) put("endpoints", endpoints)
            put("outbounds", outbounds)
            put(
                "route",
                JSONObject().apply {
                    put("rules", routeRules)
                    put("default_domain_resolver", "local-dns")
                    put("final", "proxy")
                }
            )
        }
        return root.toString()
    }

    private fun buildSingBoxOutbound(parsed: ParsedProxy, defaultFp: String): JSONObject? {
        return when (parsed.protocol) {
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
    }

    private fun buildSingBoxVless(parsed: ParsedProxy, defaultFp: String): JSONObject? {
        val u = parseUriParts(parsed.rawUri) ?: return null
        val uuid = u.userInfo?.substringBefore(':') ?: return null
        val qs = parseQuery(u.rawQuery)
        val fp = normalizeFingerprint(qs["fp"], defaultFp)
        val rawFlow = decodeUrlPart(qs["flow"]).trim()
        val flow = when {
            rawFlow.equals("xtls-rprx-vision-udp443", ignoreCase = true) -> "xtls-rprx-vision"
            else -> rawFlow
        }
        val obj = JSONObject().apply {
            put("type", "vless")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("uuid", uuid)
            if (flow.isNotBlank()) put("flow", flow)
            putSingBoxTransport(this, qs, parsed.host)
            putSingBoxTls(this, qs, parsed.security, parsed.sni, fp)
        }
        return obj
    }

    private fun buildSingBoxTrojan(parsed: ParsedProxy, defaultFp: String): JSONObject? {
        val u = parseUriParts(parsed.rawUri) ?: return null
        val pw = u.userInfo ?: return null
        val qs = parseQuery(u.rawQuery)
        val fp = normalizeFingerprint(qs["fp"], defaultFp)
        return JSONObject().apply {
            put("type", "trojan")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("password", pw)
            putSingBoxTransport(this, qs, parsed.host)
            putSingBoxTls(this, qs, "tls", parsed.sni, fp)
        }
    }

    private fun buildSingBoxVmess(parsed: ParsedProxy, defaultFp: String): JSONObject? {
        val payload = parsed.rawUri.substringAfter("://").substringBefore("#")
        val j = JSONObject(decodeB64(payload) ?: return null)
        val id = j.optString("id")
        val aid = j.optInt("aid", 0)
        val net = j.optString("net", "tcp").lowercase()
        val hostH = j.optString("host").ifBlank { parsed.host }
        val path = j.optString("path", "/").ifBlank { "/" }
        val fp = j.optString("fp").ifBlank { defaultFp }
        val insecure = j.optString("allowInsecure") == "1" || j.optString("insecure") == "1"

        return JSONObject().apply {
            put("type", "vmess")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("uuid", id)
            put("alter_id", aid)
            put("security", "auto")
            if (net == "ws") {
                put(
                    "transport",
                    JSONObject().apply {
                        put("type", "ws")
                        put("path", path)
                        put("headers", JSONObject().put("Host", hostH))
                    }
                )
            } else if (net == "grpc") {
                put("transport", JSONObject().put("type", "grpc").put("service_name", path))
            }
            if (parsed.security == "tls") {
                put(
                    "tls",
                    JSONObject().apply {
                        put("enabled", true)
                        put("server_name", parsed.sni)
                        put("insecure", insecure)
                        put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
                    }
                )
            }
        }
    }

    private fun buildSingBoxSs(parsed: ParsedProxy): JSONObject? {
        val body = parsed.rawUri.substringAfter("://").substringBefore("#").substringBefore("?").trimEnd('/')
        val userInfo = if (!body.contains('@')) {
            decodeB64(body)?.substringBeforeLast('@') ?: return null
        } else {
            val raw = body.substringBeforeLast('@')
            if (raw.contains(':')) raw else (decodeB64(raw) ?: return null)
        }
        val method = userInfo.substringBefore(':')
        val password = userInfo.substringAfter(':')
        return JSONObject().apply {
            put("type", "shadowsocks")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("method", method)
            put("password", password)
        }
    }

    private fun buildSingBoxHy2(parsed: ParsedProxy): JSONObject? {
        val normalized = parsed.rawUri.replaceFirst(Regex("^hysteria2://", RegexOption.IGNORE_CASE), "hy2://")
        val u = parseUriParts(normalized) ?: return null
        val qs = parseQuery(u.rawQuery)
        val insecure = isTruthyParam(qs["insecure"]) || isTruthyParam(qs["allowInsecure"])
        val obfs = decodeUrlPart(qs["obfs"])
        val obfsPw = decodeUrlPart(qs["obfs-password"])
        return JSONObject().apply {
            put("type", "hysteria2")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("password", u.userInfo.orEmpty())
            if (obfs.isNotBlank() && obfsPw.isNotBlank()) {
                put("obfs", JSONObject().put("type", obfs).put("password", obfsPw))
            }
            put(
                "tls",
                JSONObject().apply {
                    put("enabled", true)
                    put("server_name", parsed.sni)
                    put("insecure", insecure)
                    put("alpn", JSONArray().put("h3"))
                }
            )
        }
    }

    private fun buildSingBoxTuic(parsed: ParsedProxy): JSONObject? {
        val u = parseUriParts(parsed.rawUri) ?: return null
        val qs = parseQuery(u.rawQuery)
        val ui = u.userInfo.orEmpty()
        val uuid = ui.substringBefore(':')
        val password = ui.substringAfter(':', "")
        val insecure = isTruthyParam(qs["insecure"]) || isTruthyParam(qs["allow_insecure"]) || isTruthyParam(qs["allowInsecure"])
        return JSONObject().apply {
            put("type", "tuic")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("uuid", uuid)
            put("password", password)
            put("congestion_control", qs["congestion_control"] ?: "bbr")
            put(
                "tls",
                JSONObject().apply {
                    put("enabled", true)
                    put("server_name", parsed.sni)
                    put("insecure", insecure)
                    put("alpn", JSONArray().put("h3"))
                }
            )
        }
    }

    private fun buildSingBoxWireGuard(parsed: ParsedProxy): JSONObject? {
        val normalized = parsed.rawUri.replaceFirst(Regex("^wireguard://", RegexOption.IGNORE_CASE), "wg://")
        val u = parseUriParts(normalized) ?: return null
        val qs = parseQuery(u.rawQuery)
        val privKey = u.userInfo.orEmpty()
        val pubKey = decodeUrlPart(qs["publickey"].orEmpty())
        val address = decodeUrlPart(qs["address"].orEmpty()).split(',').map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("10.0.0.2/32") }
        val peer = JSONObject().apply {
            put("address", parsed.host)
            put("port", parsed.port)
            if (pubKey.isNotBlank()) put("public_key", pubKey)
            put("allowed_ips", JSONArray(listOf("0.0.0.0/0", "::/0")))
        }
        return JSONObject().apply {
            put("type", "wireguard")
            put("tag", "proxy")
            put("system", false)
            put("mtu", qs["mtu"]?.toIntOrNull() ?: 1280)
            put("address", JSONArray(address))
            put("private_key", privKey)
            put("peers", JSONArray().put(peer))
        }
    }

    private fun buildSingBoxSsh(parsed: ParsedProxy): JSONObject {
        val u = parseUriParts(parsed.rawUri)
        val ui = u?.userInfo.orEmpty()
        val user = ui.substringBefore(':')
        val pw = ui.substringAfter(':', "")
        return JSONObject().apply {
            put("type", "ssh")
            put("tag", "proxy")
            put("server", parsed.host)
            put("server_port", parsed.port)
            put("user", user)
            if (pw.isNotBlank()) put("password", pw)
        }
    }

    private fun buildSingBoxSocks(parsed: ParsedProxy): JSONObject {
        val u = parseUriParts(parsed.rawUri)
        val ui = u?.userInfo.orEmpty()
        return JSONObject().apply {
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

    private fun putSingBoxTransport(obj: JSONObject, qs: Map<String, String>, host: String) {
        val net = qs["type"]?.lowercase() ?: "tcp"
        val path = decodeUrlPart(qs["path"].orEmpty()).ifBlank { "/" }
        val hostHeader = decodeUrlPart(qs["host"].orEmpty()).ifBlank { host }
        when (net) {
            "ws" -> obj.put(
                "transport",
                JSONObject().apply {
                    put("type", "ws")
                    put("path", path)
                    put("headers", JSONObject().put("Host", hostHeader))
                }
            )
            "grpc" -> obj.put(
                "transport",
                JSONObject().apply {
                    put("type", "grpc")
                    put("service_name", decodeUrlPart(qs["serviceName"].orEmpty()).ifBlank { path.trimStart('/') })
                }
            )
            "httpupgrade" -> obj.put(
                "transport",
                JSONObject().apply {
                    put("type", "httpupgrade")
                    put("host", hostHeader)
                    put("path", path)
                }
            )
        }
    }

    private fun putSingBoxTls(
        obj: JSONObject,
        qs: Map<String, String>,
        security: String,
        sni: String,
        fp: String
    ) {
        if (security == "none" || security.isBlank()) return
        val insecure = isTruthyParam(qs["allowInsecure"]) || isTruthyParam(qs["insecure"])
        val alpn = decodeUrlPart(qs["alpn"]).split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val pbk = decodeUrlPart(qs["pbk"]).trim()
        val sid = decodeUrlPart(qs["sid"]).trim()
        val tls = JSONObject().apply {
            put("enabled", true)
            put("server_name", sni)
            put("insecure", insecure)
            if (alpn.isNotEmpty()) put("alpn", JSONArray(alpn))
            put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
            if (security == "reality" && pbk.isNotBlank()) {
                put(
                    "reality",
                    JSONObject().apply {
                        put("enabled", true)
                        put("public_key", pbk)
                        put("short_id", sid)
                    }
                )
            }
        }
        obj.put("tls", tls)
    }

    // --- Xray outbound builders ---
    private fun buildXrayShadowsocks(link: String): JSONObject? {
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
        return JSONObject().apply {
            put("protocol", "shadowsocks")
            put(
                "settings",
                JSONObject().put(
                    "servers",
                    JSONArray().put(
                        JSONObject().put("address", host).put("port", port)
                            .put("method", method).put("password", password)
                    )
                )
            )
        }
    }

    private fun buildXrayVmess(link: String, defaultFp: String): JSONObject? {
        val payload = link.substringAfter("://").substringBefore("#")
        val j = JSONObject(decodeB64(payload) ?: return null)
        val host = j.optString("add")
        val port = j.optInt("port")
        if (host.isEmpty() || port == 0) return null
        val id = j.optString("id")
        val aid = j.optInt("aid", 0)
        val net = j.optString("net", "tcp")
        val tls = j.optString("tls")
        val hostH = j.optString("host").ifBlank { host }
        val sni = j.optString("sni").ifBlank { hostH }
        val path = j.optString("path").ifEmpty { "/" }
        val fp = j.optString("fp").ifBlank { j.optString("fingerprint").ifBlank { defaultFp } }
        val alpn = j.optString("alpn")
        val insecure = j.optString("allowInsecure") == "1" || j.optString("insecure") == "1"

        val stream = JSONObject().put("network", net)
        if (net == "ws") {
            stream.put(
                "wsSettings",
                JSONObject().put("path", path).put("headers", JSONObject().put("Host", hostH))
            )
        } else if (net == "grpc") {
            stream.put("grpcSettings", JSONObject().put("serviceName", path.trimStart('/')))
        }
        if (tls == "tls" || tls == "1" || tls == "true") {
            stream.put("security", "tls")
            stream.put("tlsSettings", xrayTlsJson(sni, fp, alpn, insecure))
        }

        return JSONObject().apply {
            put("protocol", "vmess")
            put(
                "settings",
                JSONObject().put(
                    "vnext",
                    JSONArray().put(
                        JSONObject().put("address", host).put("port", port).put(
                            "users",
                            JSONArray().put(
                                JSONObject().put("id", id).put("alterId", aid).put("security", "auto")
                            )
                        )
                    )
                )
            )
            put("streamSettings", stream)
        }
    }

    private fun buildXrayTrojan(link: String, defaultFp: String): JSONObject? {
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
        val stream = buildXrayStream(net, "tls", qs, host, sni, fp, alpn, insecure)
        return JSONObject().apply {
            put("protocol", "trojan")
            put(
                "settings",
                JSONObject().put(
                    "servers",
                    JSONArray().put(JSONObject().put("address", host).put("port", port).put("password", pw))
                )
            )
            put("streamSettings", stream)
        }
    }

    private fun buildXrayVless(link: String, defaultFp: String): JSONObject? {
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

        val userObj = JSONObject().put("id", uid).put("encryption", "none")
        if (flow.isNotBlank()) userObj.put("flow", flow)

        val stream = buildXrayStream(net, sec, qs, host, sni, fp, alpn, insecure)
        return JSONObject().apply {
            put("protocol", "vless")
            put(
                "settings",
                JSONObject().put(
                    "vnext",
                    JSONArray().put(
                        JSONObject().put("address", host).put("port", port)
                            .put("users", JSONArray().put(userObj))
                    )
                )
            )
            put("streamSettings", stream)
        }
    }

    private fun buildXraySocks(parsed: ParsedProxy, link: String): JSONObject {
        val u = parseUriParts(link)
        val server = JSONObject().put("address", parsed.host).put("port", parsed.port)
        val ui = u?.userInfo.orEmpty()
        if (ui.contains(':')) {
            server.put(
                "users",
                JSONArray().put(
                    JSONObject().put("user", ui.substringBefore(':')).put("pass", ui.substringAfter(':'))
                )
            )
        }
        return JSONObject().put("protocol", "socks")
            .put("settings", JSONObject().put("servers", JSONArray().put(server)))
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
    ): JSONObject {
        val path = decodeUrlPart(qs["path"].orEmpty()).ifBlank { "/" }
        val hostH = decodeUrlPart(qs["host"].orEmpty()).ifBlank { host }
        val stream = JSONObject().put("network", net)
        when (net) {
            "ws" -> stream.put(
                "wsSettings",
                JSONObject().put("path", path).put("headers", JSONObject().put("Host", hostH))
            )
            "grpc" -> stream.put(
                "grpcSettings",
                JSONObject().put("serviceName", decodeUrlPart(qs["serviceName"].orEmpty()).ifBlank { path.trimStart('/') })
            )
            "httpupgrade" -> stream.put(
                "httpupgradeSettings",
                JSONObject().put("path", path).put("host", hostH)
            )
            "xhttp", "splithttp" -> stream.put(
                "xhttpSettings",
                JSONObject().put("path", path).put("host", hostH)
            )
        }
        when (sec) {
            "tls", "1", "true" -> {
                stream.put("security", "tls")
                stream.put("tlsSettings", xrayTlsJson(sni, fp, alpn, insecure))
            }
            "reality" -> {
                stream.put("security", "reality")
                stream.put(
                    "realitySettings",
                    JSONObject().apply {
                        put("serverName", sni)
                        put("fingerprint", fp)
                        decodeUrlPart(qs["pbk"]).trim().takeIf { it.isNotBlank() }?.let { put("publicKey", it) }
                        decodeUrlPart(qs["sid"]).trim().takeIf { it.isNotBlank() }?.let { put("shortId", it) }
                    }
                )
            }
        }
        return stream
    }

    private fun xrayTlsJson(sni: String, fp: String, alpn: String, insecure: Boolean): JSONObject {
        return JSONObject().apply {
            put("serverName", sni)
            put("fingerprint", fp)
            val list = alpn.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (list.isNotEmpty()) put("alpn", JSONArray(list))
            if (insecure) put("allowInsecure", true)
        }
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
            if (colon > 0) {
                hostPort.substring(0, colon) to hostPort.substring(colon + 1).toIntOrNull()
            } else {
                hostPort to null
            }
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

    private fun decodeUrlPart(s: String?): String {
        if (s.isNullOrBlank()) return ""
        return try {
            URLDecoder.decode(s, "UTF-8")
        } catch (_: Exception) {
            s
        }
    }

    private fun sha256(s: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        return bytes.take(12).joinToString("") { "%02x".format(it) }
    }
}
