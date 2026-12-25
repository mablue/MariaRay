package com.mariaray.shared.harvest

import com.mariaray.shared.model.SubscriptionFeed

/**
 * Curated high-signal GitHub raw subscription endpoints verified reachable (HTTP 200).
 * Fast pre-filtered feeds are listed first so the initial connect wave downloads quickly
 * (~13-103 KB each) and returns live proxies immediately without waiting for web search.
 */
data class BootstrapFeed(
    val url: String,
    val title: String,
    val sourceType: String = "CURATED",
    val isFastTier: Boolean = true
) {
    fun toSubscriptionFeed(): SubscriptionFeed = SubscriptionFeed(
        url = url,
        title = title,
        sourceType = sourceType
    )
}

object BootstrapSubscriptions {
    val ALL: List<BootstrapFeed> = listOf(
        // --- Fast pre-filtered tier (compact, high live-node ratio) ---
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/super-sub.txt",
            title = "MatinGhanbari Super-Sub",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Sub1.txt",
            title = "Barry-Far Sub1",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/Eternity",
            title = "V2RayAggregator Eternity",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/ShatakVPN/ConfigForge-V2Ray/main/configs/vless.txt",
            title = "ConfigForge VLESS",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/filtered/subs/vless.txt",
            title = "MatinGhanbari VLESS",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/filtered/subs/hysteria2.txt",
            title = "MatinGhanbari Hysteria2",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/filtered/subs/trojan.txt",
            title = "MatinGhanbari Trojan",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/miladtahanian/V2RayCFGDumper/main/sub.txt",
            title = "V2RayCFGDumper Sub",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/EternityAir",
            title = "V2RayAggregator EternityAir",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Splitted-By-Protocol/trojan.txt",
            title = "Barry-Far Trojan",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/filtered/subs/ss.txt",
            title = "MatinGhanbari Shadowsocks",
            isFastTier = true
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/peasoft/NoMoreWalls/master/snippets/nodes.meta.yml",
            title = "NoMoreWalls Meta YAML",
            isFastTier = true
        ),
        // --- High-volume aggregator tier ---
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/v2FreeHub/v2hub-configs/main/Sub-AutoUpdate",
            title = "v2FreeHub AutoUpdate",
            isFastTier = false
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/all_sub.txt",
            title = "MatinGhanbari All-Sub",
            isFastTier = false
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/sub_merge.txt",
            title = "V2RayAggregator Merge",
            isFastTier = false
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/ShatakVPN/ConfigForge-V2Ray/main/configs/all.txt",
            title = "ConfigForge All",
            isFastTier = false
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Splitted-By-Protocol/vless.txt",
            title = "Barry-Far VLESS Pool",
            isFastTier = false
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/Splitted-By-Protocol/vmess.txt",
            title = "Barry-Far VMess Pool",
            isFastTier = false
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/NiREvil/vless/main/sub/SSTime",
            title = "NiREvil SSTime",
            isFastTier = false
        ),
        BootstrapFeed(
            url = "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/All_Configs_Sub.txt",
            title = "Barry-Far All Configs",
            isFastTier = false
        )
    )

    val FAST_TIER: List<BootstrapFeed> = ALL.filter { it.isFastTier }
    val ALL_FEEDS: List<SubscriptionFeed> = ALL.map { it.toSubscriptionFeed() }
    val FAST_FEEDS: List<SubscriptionFeed> = FAST_TIER.map { it.toSubscriptionFeed() }
}
