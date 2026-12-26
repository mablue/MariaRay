package com.mariaray.app.core.fuzzy

import kotlin.math.abs

/**
 * Classifies, tokenizes, and scores proxy-name (remark) keywords for Ring 2 (`KEYWORDS`)
 * of MariaRay's 5-ring hierarchical recursive Fuzzy Tree Brain.
 */
object FuzzyKeywordMatcher {
    const val BUCKET_COUNT = 18

    val BUCKET_LABELS = listOf(
        "US", "DE", "NL", "UK", "FR", "FI/SE",
        "CH/AT", "SG", "JP", "TR", "CA", "PL/EU",
        "AI/Gem", "VIP/Pro", "Fast", "CF/CDN", "IR-Opt", "Custom"
    )

    val QUICK_PRESETS = listOf(
        "DE", "US", "NL", "SG", "JP", "UK",
        "FR", "TR", "CA", "FI", "AI", "VIP", "Fast", "CF", "IR"
    )

    val EXCLUDE_PRESETS = listOf(
        "expired", "test", "cn", "ru", "fake", "demo", "blocked"
    )

    private val BUCKET_SYNONYMS: List<Set<String>> = listOf(
        setOf("us", "usa", "america", "nyc", "ny", "la", "lax", "dal", "sjc", "mia", "sea", "chi", "ash", "united", "states", "🇺🇸"),
        setOf("de", "germany", "deutschland", "frankfurt", "fra", "berlin", "muc", "nuremberg", "hetzner", "🇩🇪"),
        setOf("nl", "netherlands", "holland", "amsterdam", "ams", "🇳🇱"),
        setOf("uk", "gb", "britain", "england", "london", "lon", "lhr", "🇬🇧"),
        setOf("fr", "france", "paris", "par", "marseille", "ovh", "🇫🇷"),
        setOf("fi", "finland", "hel", "helsinki", "se", "sweden", "sto", "stockholm", "no", "norway", "dk", "denmark", "🇫🇮", "🇸🇪"),
        setOf("ch", "swiss", "switzerland", "zrh", "zurich", "at", "austria", "vie", "vienna", "🇨🇭", "🇦🇹"),
        setOf("sg", "singapore", "sin", "🇸🇬"),
        setOf("jp", "japan", "tokyo", "nrt", "hnd", "osaka", "kix", "🇯🇵"),
        setOf("tr", "turkey", "turkiye", "istanbul", "ist", "ankara", "🇹🇷"),
        setOf("ca", "canada", "toronto", "yyz", "vancouver", "yvr", "montreal", "yul", "🇨🇦"),
        setOf("pl", "poland", "waw", "warsaw", "cz", "prague", "prg", "ro", "romania", "bg", "hu", "eu", "europe", "🇵🇱", "🇨🇿"),
        setOf("ai", "gemini", "gpt", "openai", "claude", "colab", "kaggle", "studio", "antigravity", "unlock", "netflix", "nf", "streaming", "yt"),
        setOf("vip", "pro", "premium", "plus", "ultra", "gold", "private", "dedicated", "isp", "res", "residential", "clean"),
        setOf("fast", "turbo", "speed", "low", "ping", "gaming", "game", "1g", "10g", "hy", "quic", "bbr", "best"),
        setOf("cf", "cloudflare", "cdn", "worker", "workers", "edge", "pages", "warp", "anycast", "ws"),
        setOf("ir", "iran", "mci", "irancell", "mtn", "rightel", "tci", "hamrah", "mokhaberat", "shatel", "asiatech", "direct", "🇮🇷")
    )

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "free", "node", "server", "proxy", "config",
        "vless", "vmess", "trojan", "ss", "shadowsocks", "hy2", "hysteria", "tuic",
        "tcp", "udp", "ws", "tls", "reality", "grpc", "xhttp", "http", "https",
        "sub", "link", "new", "test", "port", "ipv4", "ipv6", "net", "com", "org",
        "dev", "top", "xyz", "app", "live", "auto", "all"
    )

    private val TOKEN_REGEX = Regex("[\\p{L}\\p{N}]{2,16}|[\\uD83C][\\uDDE6-\\uDDFF][\\uD83C][\\uDDE6-\\uDDFF]")

    fun normalizeKeyword(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^\\p{L}\\p{N}_\\-\\uD83C-\\uDDFF]+"), "")

    /**
     * Extracts meaningful proxy-name keywords (up to [maxTokens]) from a node remark.
     * Supports ASCII, Persian/Unicode letters, numbers-with-letters, and country flag emojis.
     */
    fun extractTokens(remark: String, maxTokens: Int = 5): List<String> {
        if (remark.isBlank()) return emptyList()
        val results = LinkedHashSet<String>()
        for (m in TOKEN_REGEX.findAll(remark)) {
            val tok = m.value.lowercase()
            if (tok.length < 2) continue
            if (tok in STOP_WORDS) continue
            if (tok.all { it.isDigit() }) continue
            results.add(tok)
            if (results.size >= maxTokens) break
        }
        return results.toList()
    }

    /** Maps a keyword or token to its bucket index in Ring 2 (`KEYWORDS`, 0..17). */
    fun bucketIndexForToken(token: String): Int {
        val norm = normalizeKeyword(token)
        if (norm.isBlank()) return 17
        for (i in BUCKET_SYNONYMS.indices) {
            val set = BUCKET_SYNONYMS[i]
            if (norm in set) return i
        }
        // Prefix/substring match for longer compound remarks like "germany01", "us-west", "gemini-us"
        for (i in BUCKET_SYNONYMS.indices) {
            if (BUCKET_SYNONYMS[i].any { syn ->
                    (syn.length >= 3 && norm.contains(syn)) || (norm.length >= 4 && syn.length >= 4 && syn.contains(norm))
                }
            ) {
                return i
            }
        }
        return 17
    }

    /** Maps a proxy remark to all distinct Ring 2 (`KEYWORDS`) angles it activates. */
    fun anglesForRemark(remark: String): List<Float> {
        val tokens = extractTokens(remark, maxTokens = 6)
        if (tokens.isEmpty()) return emptyList()
        val step = 360f / BUCKET_COUNT
        return tokens.map { bucketIndexForToken(it) }
            .distinct()
            .map { (it + 0.5f) * step }
    }

    fun angleForKeyword(keyword: String): Float {
        val step = 360f / BUCKET_COUNT
        val idx = bucketIndexForToken(keyword)
        return (idx + 0.5f) * step
    }

    /**
     * Checks how strongly [remark] matches the user's prioritized keywords (case-insensitive substring
     * or same semantic bucket for flag/ISO aliases like `DE` <-> `germany` / `🇩🇪`).
     * Returns value in `0.0..1.0`.
     */
    fun userPreferenceMatchScore(remark: String, preferredKeywords: List<String>): Double {
        if (remark.isBlank() || preferredKeywords.isEmpty()) return 0.0
        val lowerRemark = remark.lowercase()
        val remarkTokens = extractTokens(remark, maxTokens = 8)
        val remarkBuckets = remarkTokens.map { bucketIndexForToken(it) }.filter { it < 17 }.toSet()

        var hits = 0.0
        for (rawPref in preferredKeywords) {
            val pref = normalizeKeyword(rawPref)
            if (pref.isBlank()) continue
            val directHit = if (pref.length <= 2) {
                remarkTokens.any { it == pref }
            } else {
                lowerRemark.contains(pref)
            }
            if (directHit) {
                hits += 1.0
                continue
            }
            val prefBucket = bucketIndexForToken(pref)
            if (prefBucket < 17 && prefBucket in remarkBuckets) {
                hits += 0.85
            }
        }
        return (hits / preferredKeywords.size.coerceAtMost(2).toDouble()).coerceIn(0.0, 1.0)
    }

    /**
     * Checks whether [text] (proxy remark or query string) matches any user-blacklisted keyword.
     * Short tokens (<=2 chars like `cn`, `ru`) match whole tokens or bucket aliases to avoid false positives.
     */
    fun matchesAnyExcluded(text: String, excludedKeywords: List<String>): Boolean {
        if (text.isBlank() || excludedKeywords.isEmpty()) return false
        val lower = text.lowercase()
        val tokens = extractTokens(text, maxTokens = 10)
        for (rawEx in excludedKeywords) {
            val ex = normalizeKeyword(rawEx)
            if (ex.isBlank()) continue
            val hit = if (ex.length <= 2) {
                tokens.any { it == ex }
            } else {
                lower.contains(ex)
            }
            if (hit) return true
        }
        return false
    }

    /**
     * Computes how strongly a discovery query text/label aligns with Ring-2 user keywords
     * so pinned keywords steer outer Ring-4 query selection (`Q`).
     */
    fun queryKeywordMatchScore(queryText: String, keywords: List<String>): Double {
        if (queryText.isBlank() || keywords.isEmpty()) return 0.0
        val lower = queryText.lowercase()
        val qTokens = extractTokens(queryText, maxTokens = 12)
        val qBuckets = qTokens.map { bucketIndexForToken(it) }.filter { it < 17 }.toSet()
        var hits = 0.0
        for (rawKw in keywords) {
            val kw = normalizeKeyword(rawKw)
            if (kw.isBlank()) continue
            val direct = if (kw.length <= 2) qTokens.any { it == kw } else lower.contains(kw)
            if (direct) {
                hits += 1.0
                continue
            }
            val bucket = bucketIndexForToken(kw)
            if (bucket < 17 && bucket in qBuckets) {
                hits += 0.7
            }
        }
        return (hits / keywords.size.coerceAtMost(2).toDouble()).coerceIn(0.0, 1.0)
    }

    /** Deterministic pseudo-angle for custom non-catalog tokens. */
    fun customAngle(token: String): Float {
        val step = 360f / BUCKET_COUNT
        return (17 + 0.5f) * step + (((token.hashCode() and 0x7fffffff) % 7) - 3) * 1.2f
    }
}
