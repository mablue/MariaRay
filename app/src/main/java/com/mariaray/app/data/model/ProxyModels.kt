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
        id = "ai_studio",
        displayName = "AI Studio",
        shortBadge = "AIS",
        probeUrl = "https://aistudio.google.com/",
        expectedTokens = listOf("aistudio", "makersuite", "accounts.google", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    ANTIGRAVITY(
        id = "antigravity",
        displayName = "Antigravity",
        shortBadge = "AG",
        probeUrl = "https://antigravity.google/",
        expectedTokens = listOf("antigravity", "google", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    COLAB(
        id = "colab",
        displayName = "Colab",
        shortBadge = "Colab",
        probeUrl = "https://colab.research.google.com/",
        expectedTokens = listOf("colab", "google", "accounts.google", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    KAGGLE(
        id = "kaggle",
        displayName = "Kaggle",
        shortBadge = "Kgl",
        probeUrl = "https://www.kaggle.com/",
        expectedTokens = listOf("kaggle", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    HUGGINGFACE(
        id = "huggingface",
        displayName = "HuggingFace",
        shortBadge = "HF",
        probeUrl = "https://huggingface.co/",
        expectedTokens = listOf("hugging face", "huggingface", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    INSTAGRAM(
        id = "instagram",
        displayName = "Instagram",
        shortBadge = "IG",
        probeUrl = "https://www.instagram.com/accounts/login/",
        expectedTokens = listOf("instagram", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    WHATSAPP(
        id = "whatsapp",
        displayName = "WhatsApp",
        shortBadge = "WA",
        probeUrl = "https://web.whatsapp.com/",
        expectedTokens = listOf("whatsapp", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    TELEGRAM(
        id = "telegram",
        displayName = "Telegram",
        shortBadge = "TG",
        probeUrl = "https://t.me/",
        expectedTokens = listOf("telegram", "tgme"),
        acceptedCodes = 200..399
    ),
    YOUTUBE(
        id = "youtube",
        displayName = "YouTube",
        shortBadge = "YT",
        probeUrl = "https://www.youtube.com/generate_204",
        expectedTokens = emptyList(),
        acceptedCodes = 204..204
    ),
    OPENAI(
        id = "openai",
        displayName = "ChatGPT",
        shortBadge = "GPT",
        probeUrl = "https://chatgpt.com/cdn-cgi/trace",
        expectedTokens = listOf("ip=", "loc="),
        acceptedCodes = 200..299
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
    GITHUB(
        id = "github",
        displayName = "GitHub",
        shortBadge = "GH",
        probeUrl = "https://api.github.com/zen",
        expectedTokens = emptyList(),
        acceptedCodes = 200..299
    ),
    X_TWITTER(
        id = "x_twitter",
        displayName = "X / Twitter",
        shortBadge = "X",
        probeUrl = "https://x.com/",
        expectedTokens = listOf("twitter", "x.com", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    SPOTIFY(
        id = "spotify",
        displayName = "Spotify",
        shortBadge = "Spt",
        probeUrl = "https://open.spotify.com/",
        expectedTokens = listOf("spotify", "<html"),
        acceptedCodes = 200..399
    ),
    CLAUDE(
        id = "claude",
        displayName = "Claude",
        shortBadge = "Cld",
        probeUrl = "https://claude.ai/cdn-cgi/trace",
        expectedTokens = listOf("ip=", "loc="),
        acceptedCodes = 200..299
    ),
    DOCKER_HUB(
        id = "docker_hub",
        displayName = "Docker Hub",
        shortBadge = "Dkr",
        probeUrl = "https://hub.docker.com/v2/repositories/library/alpine/",
        expectedTokens = listOf("alpine", "name"),
        acceptedCodes = 200..299
    ),
    REDDIT(
        id = "reddit",
        displayName = "Reddit",
        shortBadge = "Rdt",
        probeUrl = "https://www.reddit.com/robots.txt",
        expectedTokens = listOf("user-agent", "disallow"),
        acceptedCodes = 200..299
    ),
    DISCORD(
        id = "discord",
        displayName = "Discord",
        shortBadge = "Dsc",
        probeUrl = "https://discord.com/api/v10/gateway",
        expectedTokens = listOf("url", "wss://"),
        acceptedCodes = 200..299
    ),
    FIGMA(
        id = "figma",
        displayName = "Figma",
        shortBadge = "Fgm",
        probeUrl = "https://www.figma.com/",
        expectedTokens = listOf("figma", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    CANVA(
        id = "canva",
        displayName = "Canva",
        shortBadge = "Cnv",
        probeUrl = "https://www.canva.com/",
        expectedTokens = listOf("canva", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    NETFLIX(
        id = "netflix",
        displayName = "Netflix",
        shortBadge = "Nfx",
        probeUrl = "https://www.netflix.com/title/80018499",
        expectedTokens = listOf("netflix", "<html", "<!doctype"),
        acceptedCodes = 200..399
    ),
    CLOUDFLARE(
        id = "cloudflare",
        displayName = "Cloudflare",
        shortBadge = "CF",
        probeUrl = "https://www.cloudflare.com/cdn-cgi/trace",
        expectedTokens = listOf("ip=", "loc="),
        acceptedCodes = 200..299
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

@Serializable
enum class ChameleonSkin(val label: String, val badge: String) {
    AUTO_ROTATE("Auto-Rotate All 5", "AUTO"),
    PURE_NOISE("Pure Entropy Noise", "NOISE"),
    TLS13_MIMIC("TLS 1.3 Record Mimic", "TLS13"),
    HTTP2_UPLOAD("HTTP/2 Web Upload", "HTTP2"),
    QUIC_SHORT("QUIC Short-Header", "QUIC"),
    DNS_COVERT("DNS Covert Micro", "DNS");

    companion object {
        fun concreteSkins(): List<ChameleonSkin> =
            listOf(PURE_NOISE, TLS13_MIMIC, HTTP2_UPLOAD, QUIC_SHORT, DNS_COVERT)
    }
}

@Serializable
enum class DesyncMode(val label: String, val shortCode: String) {
    OFF("Off (Standard)", "STD"),
    TLS_SNI_SPLIT("TLS SNI Micro-Split", "SNI"),
    MULTI_FRAGMENT("Multi-Chunk Fragment", "FRAG"),
    AGGRESSIVE_JITTER("Aggressive Jitter Split", "JITT")
}

@Serializable
data class ProtocolDna(
    val dnaId: String,
    val skin: ChameleonSkin,
    val desyncMode: DesyncMode,
    val splitOffsetBytes: Int,
    val minPadBytes: Int,
    val maxPadBytes: Int,
    val jitterMs: Int,
    val ispKey: String = "GLOBAL"
)

data class PipelineProgress(
    val stage: ConnectionStage = ConnectionStage.IDLE,
    val current: Int = 0,
    val total: Int = 0,
    val message: String = "Tap to auto-discover, filter & connect",
    val activeNodeId: String? = null,
    val activeNodeName: String? = null,
    val activeDnaSummary: String = "",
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

@Serializable
enum class ProxySortFactor(val label: String, val shortLabel: String) {
    PING("Lowest Ping", "Ping"),
    SPEED("Fastest Speed", "Speed"),
    UNLOCKED_APPS("Unlocked Apps", "Apps"),
    RECENT("Recently Tested", "Recent")
}

@Serializable
enum class ProxySortMode(val label: String, val shortLabel: String) {
    SMART("Smart Verified", "Smart"),
    PING("Lowest Ping", "Ping"),
    SPEED("Fastest Speed", "Speed"),
    UNLOCKED_APPS("Unlocked Apps", "Apps"),
    RECENT("Recently Tested", "Recent"),
    TWO_FACTOR("Combined 2-Factor", "2-Factor")
}

@Serializable
enum class TwoFactorCombineMethod(val label: String, val description: String) {
    WEIGHTED_SCORE("Weighted Score (65% / 35%)", "Balanced normalized score across both factors"),
    TIERED_TIE_BREAK("Primary Bucket + 2nd Tie-Break", "Groups primary factor first, breaks ties by 2nd factor")
}

@Serializable
data class ProxySortConfig(
    val mode: ProxySortMode = ProxySortMode.SMART,
    val primaryFactor: ProxySortFactor = ProxySortFactor.PING,
    val secondaryFactor: ProxySortFactor = ProxySortFactor.SPEED,
    val combineMethod: TwoFactorCombineMethod = TwoFactorCombineMethod.WEIGHTED_SCORE,
    val pinFavorites: Boolean = true,
    val descending: Boolean = false
)

