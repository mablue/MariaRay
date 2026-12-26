package com.mariaray.app.core.fuzzy

import kotlin.math.abs

/**
 * Eight discovery method sectors arranged evenly around the 360-degree Fuzzy Circle.
 * Related search strategies sit adjacent so Gaussian fuzzy diffusion naturally warms
 * neighboring directions when a strategy succeeds.
 */
enum class DiscoverySector(
    val id: String,
    val shortLabel: String,
    val displayName: String,
    val startAngleDeg: Float,
    val spanDeg: Float = 45f
) {
    GITHUB_REPOS("gh_repo", "GH", "GitHub Repos", 0f),
    GITHUB_RAW_DDG("gh_raw", "RAW", "Raw Feeds", 45f),
    EDGE_WORKERS("edge", "EDGE", "Edge Workers", 90f),
    GIST_PASTE("paste", "GIST", "Gists & Pastes", 135f),
    CODE_REGEX("regex", "REGX", "Code Regex", 180f),
    TELEGRAM_WEB("tg", "TG", "Telegram Web", 225f),
    MULTILINGUAL_WEB("i18n", "I18N", "Multilingual", 270f),
    PROTOCOL_DPI("dpi", "DPI", "Anti-DPI Proto", 315f);

    val centerAngleDeg: Float get() = startAngleDeg + spanDeg * 0.5f

    companion object {
        fun fromAngle(angleDeg: Float): DiscoverySector {
            val norm = ((angleDeg % 360f) + 360f) % 360f
            return entries.firstOrNull { norm >= it.startAngleDeg && norm < it.startAngleDeg + it.spanDeg }
                ?: GITHUB_REPOS
        }
    }
}

data class DiscoveryQuery(
    val id: String,
    val sector: DiscoverySector,
    val query: String,
    val angleDeg: Float,
    val method: String, // "gh_repo", "ddg", "grep", "gh_code", "tg_web"
    val isEvolved: Boolean = false,
    val generation: Int = 0,
    val origin: String = ""
)

/**
 * Rich catalog of 250+ diverse search queries & methods spread evenly across the
 * 360-degree Fuzzy Knowledge Circle so clients naturally distribute load instead
 * of hammering the same hardcoded subscriptions.
 */
object DiscoveryQueryCatalog {

    private val githubRepoTerms = listOf(
        "v2ray subscription",
        "vmess vless trojan subscription",
        "clash meta mihomo proxies",
        "sing-box vless reality configs",
        "free v2ray configs",
        "xray configs auto update",
        "vless reality subscription",
        "hysteria2 tuic configs",
        "shadowsocks vmess vless sub",
        "mihomo free proxies yaml",
        "sing-box outbounds json sub",
        "free clash proxies yaml",
        "iran v2ray free configs",
        "v2ray collector auto",
        "xray vless collector",
        "v2ray nodes base64",
        "trojan vmess sub txt",
        "free proxy pool v2ray",
        "sub converter v2ray nodes",
        "clash verge mihomo sub",
        "v2rayng subscription free",
        "v2rayn free nodes",
        "nekobox sing-box sub",
        "hiddify free configs",
        "happ vless reality sub",
        "streisand v2ray sub",
        "shadowrocket nodes free",
        "free ss vmess vless github",
        "auto updated v2ray links",
        "hourly v2ray config",
        "daily proxy subscription",
        "xray reality public nodes",
        "vless grpc ws reality",
        "vless xhttp splithttp",
        "warp wireguard v2ray sub",
        "tuic v5 hysteria2 sub"
    )

    private val githubRawDdgTerms = listOf(
        "site:raw.githubusercontent.com \"security=reality\" OR \"encryption=none\"",
        "site:raw.githubusercontent.com intext:\"proxies:\" intext:\"server:\"",
        "site:raw.githubusercontent.com vmess vless trojan",
        "site:raw.githubusercontent.com \"vless://\" \"pbk=\"",
        "site:raw.githubusercontent.com \"hy2://\" OR \"hysteria2://\"",
        "site:raw.githubusercontent.com \"tuic://\" vless",
        "site:raw.githubusercontent.com \"outbounds\" \"vless\" \"reality\"",
        "site:raw.githubusercontent.com \"trojan://\" \"sni=\"",
        "site:raw.githubusercontent.com \"ss://\" \"vless://\" sub",
        "site:raw.githubusercontent.com \"type=grpc\" \"vless://\"",
        "site:raw.githubusercontent.com \"type=ws\" \"vless://\"",
        "site:raw.githubusercontent.com \"type=xhttp\" OR \"type=splithttp\"",
        "site:raw.githubusercontent.com \"flow=xtls-rprx-vision\"",
        "site:raw.githubusercontent.com \"Sub\" \"v2ray\" \"base64\"",
        "site:raw.githubusercontent.com \"clash\" \"mihomo\" \"reality-opts\"",
        "site:raw.githubusercontent.com \"public-key:\" \"short-id:\" proxies",
        "site:raw.githubusercontent.com \"Eternity\" OR \"All_Configs\" vless",
        "site:raw.githubusercontent.com \"splited\" \"vless\"",
        "site:raw.githubusercontent.com \"merged\" \"vmess\" \"vless\"",
        "site:raw.githubusercontent.com \"all.txt\" vless vmess",
        "site:raw.githubusercontent.com \"sub.txt\" vless trojan",
        "site:raw.githubusercontent.com \"config.txt\" vless reality",
        "site:raw.githubusercontent.com \"nodes.yaml\" proxies",
        "site:raw.githubusercontent.com \"singbox.json\" outbounds",
        "site:raw.githubusercontent.com \"sing-box.json\" vless",
        "site:raw.githubusercontent.com \"hy2\" \"obfs=\"",
        "site:raw.githubusercontent.com \"wireguard\" \"endpoint\" \"publickey\"",
        "site:raw.githubusercontent.com \"shadowsocks\" \"2022-blake3\"",
        "site:raw.githubusercontent.com \"mix\" \"vless\" \"vmess\"",
        "site:raw.githubusercontent.com \"fp=chrome\" \"security=reality\"",
        "site:raw.githubusercontent.com \"fp=firefox\" \"vless://\"",
        "site:raw.githubusercontent.com \"alpn=h3\" \"tuic://\""
    )

    private val edgeWorkersTerms = listOf(
        "site:workers.dev vless sub -tutorial -guide",
        "site:workers.dev clash mihomo sub -tutorial",
        "site:workers.dev vmess trojan subscription",
        "site:workers.dev sing-box sub json",
        "site:workers.dev \"vless://\" \"encryption=none\"",
        "site:workers.dev bpB panel sub",
        "site:workers.dev edgetunnel vless",
        "site:workers.dev free v2ray sub",
        "site:workers.dev proxy sub base64",
        "site:workers.dev hy2 OR trojan sub",
        "site:pages.dev vless OR clash sub -tutorial",
        "site:pages.dev vmess vless trojan",
        "site:pages.dev sing-box reality sub",
        "site:pages.dev free v2ray configs",
        "site:pages.dev mihomo proxies yaml",
        "site:pages.dev sub v2ray base64",
        "site:pages.dev bpb OR edgetunnel vless",
        "site:vercel.app v2ray sub vless",
        "site:vercel.app clash proxies yaml",
        "site:netlify.app v2ray vless sub",
        "site:deno.dev vless OR clash sub",
        "site:fly.dev vless OR v2ray sub",
        "site:onrender.com v2ray sub vless",
        "site:github.io v2ray free sub vless",
        "site:github.io clash meta proxies yaml",
        "site:github.io sing-box free configs",
        "site:gitlab.io v2ray vless sub",
        "inurl:sub \"vless://\" \"security=reality\" -tutorial",
        "inurl:api/v1/client/subscribe \"proxies\" -tutorial",
        "inurl:sub.txt \"vless://\" OR \"vmess://\""
    )

    private val gistAndPasteTerms = listOf(
        "site:gist.githubusercontent.com vless vmess",
        "site:gist.githubusercontent.com \"security=reality\"",
        "site:gist.githubusercontent.com clash proxies yaml",
        "site:gist.githubusercontent.com \"hy2://\" OR \"tuic://\"",
        "site:gist.githubusercontent.com sing-box outbounds",
        "site:gist.githubusercontent.com \"trojan://\" \"sni=\"",
        "site:gist.github.com vless reality sub",
        "site:gist.github.com v2ray free config",
        "site:gist.github.com mihomo yaml proxies",
        "site:gist.github.com hysteria2 tuic",
        "site:pastebin.com/raw vless OR vmess",
        "site:pastebin.com \"vless://\" \"encryption=none\"",
        "site:pastebin.com \"vmess://\" \"eyJ\"",
        "site:pastebin.com \"hy2://\" OR \"trojan://\"",
        "site:rentry.co vless v2ray sub",
        "site:rentry.co clash mihomo proxies",
        "site:rentry.org vless vmess config",
        "site:gitlab.com \"vless://\" \"security=reality\"",
        "site:gitlab.com v2ray subscription sub.txt",
        "site:gitlab.com clash meta proxies yaml",
        "site:codeberg.org v2ray vless sub",
        "site:codeberg.org clash proxies yaml",
        "site:huggingface.co/datasets v2ray vless",
        "site:huggingface.co/datasets clash proxies",
        "site:bitbucket.org v2ray vless sub",
        "site:dpaste.com \"vless://\"",
        "site:controlc.com \"vless://\" OR \"vmess://\"",
        "site:paste.ee \"vless://\"",
        "site:ghostbin.com \"vless://\"",
        "site:sr.ht v2ray vless sub"
    )

    private val codeRegexPatterns = listOf(
        """vless://[a-f0-9-]{36}@.*security=reality""",
        """vless://[a-f0-9-]{36}@.*type=ws""",
        """vless://[a-f0-9-]{36}@.*type=grpc""",
        """vless://[a-f0-9-]{36}@.*type=xhttp""",
        """vless://[a-f0-9-]{36}@.*type=splithttp""",
        """vless://[a-f0-9-]{36}@.*flow=xtls-rprx-vision""",
        """vless://[a-f0-9-]{36}@.*fp=chrome""",
        """vless://[a-f0-9-]{36}@.*fp=firefox""",
        """vless://[a-f0-9-]{36}@.*fp=randomized""",
        """vless://[a-f0-9-]{36}@.*encryption=none""",
        """vless://[a-f0-9-]{36}@.*pbk=""",
        """vmess://eyJ[A-Za-z0-9+/=]{24,}""",
        """trojan://[A-Za-z0-9._-]+@.*sni=""",
        """trojan://[A-Za-z0-9._-]+@.*type=grpc""",
        """trojan://[A-Za-z0-9._-]+@.*type=ws""",
        """hy2://[A-Za-z0-9._-]+@.*sni=""",
        """hysteria2://[A-Za-z0-9._-]+@.*sni=""",
        """tuic://[a-f0-9-]{36}:""",
        """ss://YWVz-[A-Za-z0-9+/=]{16,}""",
        """ss://Y2hhY2hh[A-Za-z0-9+/=]{16,}""",
        """ss://MjAyMi1ibGFrZTM[A-Za-z0-9+/=]{12,}""",
        """reality-opts:\s*public-key:""",
        """short-id:\s*[a-f0-9]{4,16}""",
        """\"type\":\s*\"vless\".*\"reality\"""",
        """\"type\":\s*\"hysteria2\"""",
        """\"type\":\s*\"tuic\"""",
        """\"type\":\s*\"shadowtls\"""",
        """\"protocol\":\s*\"vless\".*\"realitySettings\"""",
        """\"protocol\":\s*\"trojan\".*\"tlsSettings\"""",
        """\"protocol\":\s*\"vmess\".*\"wsSettings\""""
    )

    private val telegramWebTerms = listOf(
        "v2ray_configs_pool",
        "PrivateVPNs",
        "v2rayng_org",
        "v2ray_free_conf",
        "V2rayNGmat",
        "DirectVPN",
        "Outline_Vpn",
        "vless_vmess",
        "v2rayngvpn",
        "free4allVPN",
        "vpn_ioss",
        "v2ray_outlineir",
        "DailyV2RY",
        "config_proxy",
        "v2rayNG_VPNN",
        "ConfigsHUB",
        "ProxyMTProto",
        "v2ray_alpha",
        "Hope_Net",
        "ShadowProxy66",
        "customv2ray",
        "reality_daily",
        "v2ray_sub",
        "mihomo_clash",
        "singbox_configs",
        "hysteria2_free",
        "free_vless_reality",
        "v2ray_collector",
        "xray_configs",
        "V2ray_official",
        "site:t.me/s/ \"vless://\" reality",
        "site:t.me/s/ \"hy2://\" OR \"tuic://\""
    )

    private val multilingualTerms = listOf(
        "کانفیگ رایگان v2ray vless",
        "سابسکرایب رایگان کلش میهومو",
        "کانفیگ ریالیتی جدید",
        "اشتراک vless همراه اول",
        "کانفیگ ایرانسل vless",
        "کانفیگ سینگ باکس رایگان",
        "فیلترشکن رایگان v2ray github",
        "لینک ساب vless",
        "کانفیگ هیستریا2 رایگان",
        "бесплатные конфиги v2ray vless",
        "подписка vless reality github",
        "бесплатный clash meta mihomo",
        "рабочие ключи vless xray",
        "подписка sing-box бесплатно",
        "ключ hysteria2 tuic бесплатно",
        "免费节点 vless reality github",
        "clash 订阅 免费 mihomo",
        "sing-box 免费订阅 json",
        "v2ray 免费节点 自动更新",
        "hysteria2 免费节点 订阅",
        "tuic 免费节点 订阅",
        "xray 节点池 自动采集",
        "ücretsiz v2ray vless config github",
        "ücretsiz clash mihomo abonelik",
        "yeni vless reality config",
        "اشتراك v2ray مجاني vless",
        "كونفقات v2ray مجانية",
        "سيرفرات vless reality مجانية",
        "suscripcion gratis v2ray vless",
        "config gratis v2ray clash github"
    )

    private val protocolSpecializedTerms = listOf(
        "\"vless://\" \"encryption=none\" -tutorial -guide -docs",
        "vless reality xtls vision free",
        "vless xhttp free config github",
        "vless splithttp subscription",
        "hysteria2 obfs salamander config",
        "tuic v5 bbr free node",
        "shadowtls v3 sing-box config",
        "amneziawg free config github",
        "wireguard warp endpoint config",
        "naiveproxy free config sub",
        "trojan-go websocket free",
        "shadowsocks 2022 blake3 free",
        "vless grpc reality sni",
        "vless kcp seed free node",
        "xray fragment tls sni config",
        "sing-box ech tls config",
        "mihomo anytls free config",
        "vless ws cloudflare cdn clean ip",
        "vmess ws tls cloudflare workers",
        "trojan ws tls cloudflare sub",
        "vless httpupgrade free config",
        "xray mux cool reality node",
        "cloudflare warp socks5 sing-box",
        "free proxy europe germany vless",
        "free proxy netherlands finland vless",
        "free proxy usa canada vless",
        "free proxy japan singapore vless",
        "free proxy uk france vless",
        "ai unlocked vless gemini sub",
        "clean ip vless reality sub"
    )

    val allQueries: List<DiscoveryQuery> by lazy {
        buildList {
            appendSector(DiscoverySector.GITHUB_REPOS, githubRepoTerms, "gh_repo")
            appendSector(DiscoverySector.GITHUB_RAW_DDG, githubRawDdgTerms, "ddg")
            appendSector(DiscoverySector.EDGE_WORKERS, edgeWorkersTerms, "ddg")
            appendSector(DiscoverySector.GIST_PASTE, gistAndPasteTerms, "ddg")
            appendSector(DiscoverySector.CODE_REGEX, codeRegexPatterns, "grep")
            telegramWebTerms.forEachIndexed { idx, term ->
                val method = if (term.startsWith("site:")) "ddg" else "tg_web"
                val angle = DiscoverySector.TELEGRAM_WEB.startAngleDeg +
                    (idx + 0.5f) / telegramWebTerms.size * DiscoverySector.TELEGRAM_WEB.spanDeg
                add(
                    DiscoveryQuery(
                        id = "${DiscoverySector.TELEGRAM_WEB.id}_$idx",
                        sector = DiscoverySector.TELEGRAM_WEB,
                        query = term,
                        angleDeg = angle,
                        method = method
                    )
                )
            }
            appendSector(DiscoverySector.MULTILINGUAL_WEB, multilingualTerms, "ddg")
            appendSector(DiscoverySector.PROTOCOL_DPI, protocolSpecializedTerms, "gh_repo_or_ddg")
        }
    }

    private fun MutableList<DiscoveryQuery>.appendSector(
        sector: DiscoverySector,
        terms: List<String>,
        method: String
    ) {
        val count = terms.size.coerceAtLeast(1)
        terms.forEachIndexed { idx, term ->
            val resolvedMethod = when {
                method == "gh_repo_or_ddg" -> if (term.contains("\"") || term.contains("-tutorial")) "ddg" else "gh_repo"
                else -> method
            }
            val angle = sector.startAngleDeg + (idx + 0.5f) / count * sector.spanDeg
            add(
                DiscoveryQuery(
                    id = "${sector.id}_$idx",
                    sector = sector,
                    query = term,
                    angleDeg = angle,
                    method = resolvedMethod
                )
            )
        }
    }

    val totalCount: Int get() = allQueries.size

    fun queriesInSector(sector: DiscoverySector): List<DiscoveryQuery> =
        allQueries.filter { it.sector == sector }

    fun findById(id: String): DiscoveryQuery? = allQueries.firstOrNull { it.id == id }

    /** Deterministic angular projection for any URL / domain onto the 360-degree circle. */
    fun angleForDomain(domain: String): Float {
        val d = domain.lowercase()
        val sector = when {
            d.contains("raw.githubusercontent.com") -> DiscoverySector.GITHUB_RAW_DDG
            d.contains("gist.github") || d.contains("pastebin") || d.contains("rentry") || d.contains("gitlab") || d.contains("codeberg") -> DiscoverySector.GIST_PASTE
            d.contains("workers.dev") || d.contains("pages.dev") || d.contains("vercel") || d.contains("netlify") || d.contains("deno.dev") || d.contains("github.io") -> DiscoverySector.EDGE_WORKERS
            d.contains("t.me") -> DiscoverySector.TELEGRAM_WEB
            d.contains("github.com") -> DiscoverySector.GITHUB_REPOS
            else -> DiscoverySector.PROTOCOL_DPI
        }
        val hashOffset = ((d.hashCode() and 0x7fffffff) % 1000) / 1000f * sector.spanDeg
        return (sector.startAngleDeg + hashOffset) % 360f
    }

    /** Deterministic angular projection for a proxy protocol onto the circle. */
    fun angleForProtocol(protocolName: String): Float {
        val p = protocolName.lowercase()
        val offset = when {
            p.contains("vless") -> 0.15f
            p.contains("hy") -> 0.35f
            p.contains("tuic") -> 0.50f
            p.contains("trojan") -> 0.65f
            p.contains("vmess") -> 0.78f
            p.contains("ss") -> 0.88f
            else -> ((p.hashCode() and 0x7fffffff) % 100) / 100f
        }
        return DiscoverySector.PROTOCOL_DPI.startAngleDeg + offset * DiscoverySector.PROTOCOL_DPI.spanDeg
    }

    /** Angular projection for a source label produced during harvesting. */
    fun angleForSourceLabel(label: String): Float {
        val l = label.lowercase()
        return when {
            l.contains("tg") || l.contains("telegram") -> DiscoverySector.TELEGRAM_WEB.centerAngleDeg
            l.contains("grep") || l.contains("regex") || l.contains("gh-code") -> DiscoverySector.CODE_REGEX.centerAngleDeg
            l.contains("workers") || l.contains("pages") -> DiscoverySector.EDGE_WORKERS.centerAngleDeg
            l.contains("gist") || l.contains("paste") || l.contains("rentry") -> DiscoverySector.GIST_PASTE.centerAngleDeg
            l.contains("raw") -> DiscoverySector.GITHUB_RAW_DDG.centerAngleDeg
            l.contains("gh") || l.contains("github") -> DiscoverySector.GITHUB_REPOS.centerAngleDeg
            else -> angleForDomain(l)
        }
    }
}
