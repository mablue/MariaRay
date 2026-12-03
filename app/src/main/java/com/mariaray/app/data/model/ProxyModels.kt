package com.mariaray.app.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class ProxyProtocol(val label: String, val schemePrefixes: List<String>) {
    VLESS("VLESS", listOf("vless://")),
    VMESS("VMess", listOf("vmess://")),
    TROJAN("Trojan", listOf("trojan://")),
    SHADOWSOCKS("SS", listOf("ss://")),
    SHADOWSOCKSR("SSR", listOf("ssr://")),
    HYSTERIA2("HY2", listOf("hy2://", "hysteria2://")),
    TUIC("TUIC", listOf("tuic://")),
    WIREGUARD("WG", listOf("wg://", "wireguard://")),
    SSH("SSH", listOf("ssh://")),
    SOCKS("SOCKS", listOf("socks://", "socks5://")),
    HTTP("HTTP", listOf("http-proxy://", "https-proxy://"))
}

@Serializable
enum class CoreType(val label: String) {
    SING_BOX("sing-box"),
    XRAY("Xray")
}

@Serializable
enum class RoutingMode(val label: String, val subtitle: String) {
    SMART_BYPASS("Smart Bypass", "Bypass LAN & direct local routes"),
    GLOBAL("Global Tunnel", "Route all device traffic via proxy"),
    DIRECT_TEST("Proxy Filter Only", "Test nodes without system TUN")
}

@Serializable
enum class SanctionedService(
    val id: String,
    val displayName: String,
    val shortBadge: String,
    val probeUrl: String,
    val expectedTokens: List<String>,
    val acceptedCodes: IntRange = 200..399
) {
    GEMINI(
        id = "gemini",
        displayName = "Gemini",
        shortBadge = "Gem",
        probeUrl = "https://gemini.google.com/",
        expectedTokens = listOf("gemini", "google", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    AI_STUDIO(
        id = "aistudio",
        displayName = "AI Studio",
        shortBadge = "AIS",
        probeUrl = "https://aistudio.google.com/",
        expectedTokens = listOf("aistudio", "google", "accounts.google", "<html"),
        acceptedCodes = 200..399
    ),
    ANDROID_SDK(
        id = "android_sdk",
        displayName = "Android SDK",
        shortBadge = "SDK",
        probeUrl = "https://dl.google.com/android/repository/repository2-1.xml",
        expectedCodesOrTokens = null,
        expectedTokens = listOf("sdk-repository", "xml"),
        acceptedCodes = 200..299
    ),
    YOUTUBE(
        id = "youtube",
        displayName = "YouTube",
        shortBadge = "YT",
        probeUrl = "https://www.youtube.com/generate_204",
        expectedTokens = emptyList(),
        acceptedCodes = 204..204
    ),
    TELEGRAM(
        id = "telegram",
        displayName = "Telegram",
        shortBadge = "TG",
        probeUrl = "https://t.me/",
        expectedTokens = listOf("telegram", "tgme"),
        acceptedCodes = 200..399
    ),
    OPENAI(
        id = "openai",
        displayName = "ChatGPT",
        shortBadge = "GPT",
        probeUrl = "https://chatgpt.com/cdn-cgi/trace",
        expectedTokens = listOf("ip=", "loc="),
        acceptedCodes = 200..299
    ),
    GITHUB(
        id = "github",
        displayName = "GitHub",
        shortBadge = "GH",
        probeUrl = "https://api.github.com/zen",
        expectedTokens = emptyList(),
        acceptedCodes = 200..299
    ),
    SPOTIFY(
        id = "spotify",
        displayName = "Spotify",
        shortBadge = "Spt",
        probeUrl = "https://open.spotify.com/",
        expectedTokens = listOf("spotify", "<html"),
        acceptedCodes = 200..399
    );

    @Suppress("unused")
    constructor(
        id: String,
        displayName: String,
        shortBadge: String,
        probeUrl: String,
        expectedCodesOrTokens: String?,
        expectedTokens: List<String>,
        acceptedCodes: IntRange
    ) : this(id, displayName, shortBadge, probeUrl, expectedTokens, acceptedCodes)
}

@Serializable
enum class ServiceStatus {
    UNKNOWN,
    ACCESSIBLE,
    BLOCKED
}

@Serializable
data class ParsedProxy(
    val fingerprint: String,
    val rawUri: String,
    val remark: String,
    val protocol: ProxyProtocol,
    val host: String,
    val port: Int,
    val transport: String = "tcp",
    val security: String = "none",
    val sni: String = "",
    val preferredCore: CoreType = CoreType.SING_BOX
)

@Serializable
enum class ConnectionStage(val label: String) {
    IDLE("Ready"),
    HARVESTING("Discovering proxies"),
    STAGE_TCP("TCP & TLS pre-flight"),
    STAGE_HTTP("Anti-DPI HTTP verify"),
    STAGE_SPEED("Speed benchmarking"),
    STAGE_SERVICES("Checking Gemini & services"),
    CONNECTING("Starting VPN tunnel"),
    CONNECTED("Connected"),
    ERROR("Attention needed")
}

data class PipelineProgress(
    val stage: ConnectionStage = ConnectionStage.IDLE,
    val current: Int = 0,
    val total: Int = 0,
    val message: String = "Tap to auto-discover, filter & connect",
    val activeNodeId: String? = null,
    val activeNodeName: String? = null,
    val downloadBps: Long = 0L,
    val uploadBps: Long = 0L,
    val connectedSinceMs: Long = 0L,
    val speedHistoryKbps: List<Float> = emptyList(),
    val stageStats: StageStats = StageStats()
)

data class StageStats(
    val harvested: Int = 0,
    val uniqueValid: Int = 0,
    val tcpPassed: Int = 0,
    val httpPassed: Int = 0,
    val speedPassed: Int = 0,
    val serviceChecked: Int = 0
)
