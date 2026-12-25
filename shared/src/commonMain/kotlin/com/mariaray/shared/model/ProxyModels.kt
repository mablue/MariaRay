package com.mariaray.shared.model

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
    DIRECT_TEST("Proxy Filter Only", "Test nodes without changing system proxy")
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
    GEMINI("gemini", "Gemini", "Gem", "https://gemini.google.com/", listOf("gemini", "google", "<html", "<!doctype"), 200..399),
    AI_STUDIO("ai_studio", "AI Studio", "AIS", "https://aistudio.google.com/", listOf("aistudio", "makersuite", "accounts.google", "<html", "<!doctype"), 200..399),
    ANTIGRAVITY("antigravity", "Antigravity", "AG", "https://antigravity.google/", listOf("antigravity", "google", "<html", "<!doctype"), 200..399),
    COLAB("colab", "Colab", "Colab", "https://colab.research.google.com/", listOf("colab", "google", "accounts.google", "<html", "<!doctype"), 200..399),
    KAGGLE("kaggle", "Kaggle", "Kgl", "https://www.kaggle.com/", listOf("kaggle", "<html", "<!doctype"), 200..399),
    HUGGINGFACE("huggingface", "HuggingFace", "HF", "https://huggingface.co/", listOf("hugging face", "huggingface", "<html", "<!doctype"), 200..399),
    INSTAGRAM("instagram", "Instagram", "IG", "https://www.instagram.com/accounts/login/", listOf("instagram", "<html", "<!doctype"), 200..399),
    WHATSAPP("whatsapp", "WhatsApp", "WA", "https://web.whatsapp.com/", listOf("whatsapp", "<html", "<!doctype"), 200..399),
    TELEGRAM("telegram", "Telegram", "TG", "https://t.me/", listOf("telegram", "tgme"), 200..399),
    YOUTUBE("youtube", "YouTube", "YT", "https://www.youtube.com/generate_204", emptyList(), 204..204),
    OPENAI("openai", "ChatGPT", "GPT", "https://chatgpt.com/cdn-cgi/trace", listOf("ip=", "loc="), 200..299),
    ANDROID_SDK("android_sdk", "Android SDK", "SDK", "https://dl.google.com/android/repository/repository2-1.xml", listOf("sdk-repository", "xml"), 200..299),
    GITHUB("github", "GitHub", "GH", "https://api.github.com/zen", emptyList(), 200..299),
    X_TWITTER("x_twitter", "X / Twitter", "X", "https://x.com/", listOf("twitter", "x.com", "<html", "<!doctype"), 200..399),
    SPOTIFY("spotify", "Spotify", "Spt", "https://open.spotify.com/", listOf("spotify", "<html"), 200..399),
    CLAUDE("claude", "Claude", "Cld", "https://claude.ai/cdn-cgi/trace", listOf("ip=", "loc="), 200..299),
    DOCKER_HUB("docker_hub", "Docker Hub", "Dkr", "https://hub.docker.com/v2/repositories/library/alpine/", listOf("alpine", "name"), 200..299),
    REDDIT("reddit", "Reddit", "Rdt", "https://www.reddit.com/robots.txt", listOf("user-agent", "disallow"), 200..299),
    DISCORD("discord", "Discord", "Dsc", "https://discord.com/api/v10/gateway", listOf("url", "wss://"), 200..299),
    FIGMA("figma", "Figma", "Fgm", "https://www.figma.com/", listOf("figma", "<html", "<!doctype"), 200..399),
    CANVA("canva", "Canva", "Cnv", "https://www.canva.com/", listOf("canva", "<html", "<!doctype"), 200..399),
    NETFLIX("netflix", "Netflix", "Nfx", "https://www.netflix.com/title/80018499", listOf("netflix", "<html", "<!doctype"), 200..399),
    CLOUDFLARE("cloudflare", "Cloudflare", "CF", "https://www.cloudflare.com/cdn-cgi/trace", listOf("ip=", "loc="), 200..299)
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
    CONNECTING("Starting tunnel"),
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
data class VerifiedProxyRecord(
    val fingerprint: String,
    val rawUri: String,
    val remark: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val transport: String,
    val security: String,
    val preferredCore: String,
    val sourceLabel: String,
    val pingMs: Int = -1,
    val speedKbps: Double = 0.0,
    val exitCountry: String = "",
    val exitIp: String = "",
    val unlockedServicesJson: String = "{}",
    val isVerified: Boolean = false,
    val isFavorite: Boolean = false,
    val lastTestedAt: Long = 0L
) {
    fun protocolEnum(): ProxyProtocol =
        runCatching { ProxyProtocol.valueOf(protocol) }.getOrDefault(ProxyProtocol.VLESS)
}

@Serializable
data class SubscriptionFeed(
    val url: String,
    val title: String,
    val sourceType: String,
    val enabled: Boolean = true,
    val lastUpdatedAt: Long = 0L
)

@Serializable
data class SubLinkResult(
    val url: String,
    val title: String,
    val source: String,
    val description: String,
    val stars: Int = 0,
    val verifiedCount: Int = 0,
    val contentKind: String = "",
    val defaultBranch: String = "main"
)

@Serializable
data class StageStats(
    val harvested: Int = 0,
    val uniqueValid: Int = 0,
    val tcpPassed: Int = 0,
    val httpPassed: Int = 0,
    val speedPassed: Int = 0,
    val serviceChecked: Int = 0
)

@Serializable
data class PipelineProgress(
    val stage: ConnectionStage = ConnectionStage.IDLE,
    val current: Int = 0,
    val total: Int = 0,
    val message: String = "Click Connect to auto-discover, filter & start tunnel",
    val activeNodeId: String? = null,
    val activeNodeName: String? = null,
    val activeDnaSummary: String = "",
    val localSocksPort: Int = 10808,
    val systemProxyEnabled: Boolean = false,
    val stageStats: StageStats = StageStats()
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

@Serializable
data class MeshIdentityRecord(
    val alias: String,
    val privateKeyB64: String,
    val publicKeyB64: String,
    val pubIdHex: String
)

@Serializable
data class MeshChannelRecord(
    val channelId: String,
    val name: String,
    val isPrivate: Boolean = false,
    val secretKeyB64: String = "",
    val lastActivityAt: Long = 0L
)

@Serializable
data class MeshEventRecord(
    val eventId: String,
    val channelId: String,
    val authorId: String,
    val authorName: String,
    val kind: Int,
    val content: String,
    val proxyUri: String = "",
    val createdAt: Long,
    val isMine: Boolean = false,
    val isEncrypted: Boolean = false
)

@Serializable
data class MeshRelayConfig(
    val url: String,
    val isCustom: Boolean = false
)

@Serializable
data class SharedSettings(
    val routingMode: RoutingMode = RoutingMode.SMART_BYPASS,
    val utlsFingerprint: String = "chrome",
    val tcpConcurrency: Int = 24,
    val httpConcurrency: Int = 10,
    val antiDpiDesync: Boolean = true,
    val preferredSkin: ChameleonSkin = ChameleonSkin.AUTO_ROTATE,
    val desyncMode: DesyncMode = DesyncMode.TLS_SNI_SPLIT,
    val languageCode: String = "en",
    val customInput: String = "",
    val localSocksPort: Int = 10808,
    val applySystemProxy: Boolean = true,
    val meshRelayPort: Int = 4848,
    val githubToken: String = "",
    val githubUser: String = "",
    val githubClientId: String = "",
    val githubLastPublishedUrl: String = "",
    val requiredServices: Set<String> = setOf("gemini", "ai_studio", "antigravity", "colab", "kaggle", "openai"),
    val sortConfig: ProxySortConfig = ProxySortConfig()
)
