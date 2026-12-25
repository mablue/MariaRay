package com.mariaray.app.core.access

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

data class LiveRateSnapshot(
    val usdtToman: Double = 0.0,
    val usdPrices: Map<String, Double> = mapOf("USDT" to 1.0),
    val sourceLabel: String = "",
    val updatedAtMs: Long = 0L,
    val isLoading: Boolean = false,
    val isLive: Boolean = false,
    val errorMessage: String = ""
)

data class PlanQuote(
    val coinSymbol: String,
    val coinAmount: Double,
    val formattedCoinAmount: String,
    val tomanAmount: Long,
    val formattedToman: String,
    val hasCoinPrice: Boolean,
    val hasTomanRate: Boolean,
    val isManualToman: Boolean
)

/**
 * Fetches REAL live USDT→Toman and coin→USD rates on demand from public keyless APIs.
 * Priority: Nobitex public market stats (Iran-direct, works without VPN!) -> Wallex -> CoinGecko.
 * Never invents fake/hardcoded exchange rates when offline.
 */
object LiveRateConverter {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .build()
    }

    suspend fun fetchLiveRates(): LiveRateSnapshot = withContext(Dispatchers.IO) {
        val usdPrices = mutableMapOf("USDT" to 1.0)
        var usdtToman = 0.0
        val sources = mutableListOf<String>()

        // 1. Nobitex public ticker (Iran-accessible, gives USDT/RLS plus coin/RLS for exact USD ratios)
        val nobitex = fetchNobitexStats()
        if (nobitex != null) {
            if (nobitex.usdtToman > 1_000.0) {
                usdtToman = nobitex.usdtToman
                sources.add("Nobitex")
            }
            nobitex.coinUsd.forEach { (sym, price) ->
                if (price > 0.0) usdPrices[sym] = price
            }
        }

        // 2. Wallex fallback for USDT/TMN if Nobitex was unavailable
        if (usdtToman <= 1_000.0) {
            val wallexTmn = fetchWallexUsdtToman()
            if (wallexTmn > 1_000.0) {
                usdtToman = wallexTmn
                sources.add("Wallex")
            }
        }

        // 3. CoinGecko fallback for any missing USD coin rates (TON, SOL, LTC, BTC)
        if (usdPrices.size < 5) {
            val cg = fetchCoinGeckoUsd()
            var addedCg = false
            cg.forEach { (sym, price) ->
                if (!usdPrices.containsKey(sym) && price > 0.0) {
                    usdPrices[sym] = price
                    addedCg = true
                }
            }
            if (addedCg) sources.add("CoinGecko")
        }

        val now = System.currentTimeMillis()
        if (usdtToman > 1_000.0 || usdPrices.size > 1) {
            LiveRateSnapshot(
                usdtToman = usdtToman,
                usdPrices = usdPrices.toMap(),
                sourceLabel = sources.distinct().joinToString(" + ").ifBlank { "Live" },
                updatedAtMs = now,
                isLoading = false,
                isLive = true,
                errorMessage = ""
            )
        } else {
            LiveRateSnapshot(
                usdtToman = 0.0,
                usdPrices = mapOf("USDT" to 1.0),
                sourceLabel = "",
                updatedAtMs = now,
                isLoading = false,
                isLive = false,
                errorMessage = "Live rates unavailable — tap Refresh"
            )
        }
    }

    fun coinSymbolForWallet(walletKey: String): String = when (walletKey.uppercase(Locale.US)) {
        "LIGHTNING_ADDRESS", "LIGHTNING_ZAP", "LN_ZAP" -> "SATS"
        "USDT_TON", "USDT_TRC20", "USDT_BEP20", "USDT_SOL" -> "USDT"
        "TON" -> "TON"
        "SOL" -> "SOL"
        "LTC" -> "LTC"
        "BTC" -> "BTC"
        else -> walletKey.substringBefore('_').uppercase(Locale.US)
    }

    fun quoteFor(
        planUsd: Double,
        walletKey: String,
        rates: LiveRateSnapshot,
        manualUsdtToman: Double = 0.0
    ): PlanQuote {
        val sym = coinSymbolForWallet(walletKey)
        val unitUsd = when (sym) {
            "USDT" -> 1.0
            "SATS" -> rates.usdPrices["BTC"] ?: 0.0
            else -> rates.usdPrices[sym] ?: 0.0
        }
        val hasCoinPrice = unitUsd > 0.0
        val coinAmount = when {
            !hasCoinPrice -> 0.0
            sym == "SATS" -> ((planUsd / unitUsd) * 100_000_000.0).roundToLong().coerceAtLeast(1L).toDouble()
            else -> planUsd / unitUsd
        }
        val formattedCoin = if (!hasCoinPrice) "—" else formatCoinAmount(sym, coinAmount)

        val effectiveTomanRate = when {
            rates.usdtToman > 1_000.0 -> rates.usdtToman
            manualUsdtToman > 1_000.0 -> manualUsdtToman
            else -> 0.0
        }
        val isManual = rates.usdtToman <= 1_000.0 && manualUsdtToman > 1_000.0
        val hasTomanRate = effectiveTomanRate > 1_000.0
        val tomanAmount = if (hasTomanRate) ((planUsd * effectiveTomanRate) / 1000.0).roundToLong() * 1000L else 0L
        val formattedToman = if (hasTomanRate) formatToman(tomanAmount) else "—"

        return PlanQuote(
            coinSymbol = sym,
            coinAmount = coinAmount,
            formattedCoinAmount = formattedCoin,
            tomanAmount = tomanAmount,
            formattedToman = formattedToman,
            hasCoinPrice = hasCoinPrice,
            hasTomanRate = hasTomanRate,
            isManualToman = isManual
        )
    }

    fun formatCoinAmount(symbol: String, amount: Double): String {
        if (symbol.equals("SATS", ignoreCase = true)) {
            return NumberFormat.getIntegerInstance(Locale.US).format(amount.roundToLong())
        }
        val decimals = when (symbol.uppercase(Locale.US)) {
            "BTC" -> 6
            "LTC" -> 4
            "TON", "SOL", "USDT" -> 3
            else -> 2
        }
        return String.format(Locale.US, "%.${decimals}f", amount)
    }

    /**
     * Adds a tiny deterministic micro-amount fingerprint (derived from the order seed)
     * so each pending order has a unique payable amount (e.g. `3.047 USDT` vs `3.012 USDT`).
     * Beginners never have to hunt for a 64-character TxHash inside their exchange app.
     */
    fun withUniqueFingerprint(quote: PlanQuote, orderSeed: String): PlanQuote {
        if (!quote.hasCoinPrice || quote.coinAmount <= 0.0) return quote
        if (quote.coinSymbol.equals("SATS", ignoreCase = true)) return quote
        val hash = orderSeed.hashCode().let { if (it == Int.MIN_VALUE) 0 else kotlin.math.abs(it) }
        val offset = when (quote.coinSymbol.uppercase(Locale.US)) {
            "BTC" -> ((hash % 99) + 1) * 0.000001
            "LTC" -> ((hash % 49) + 1) * 0.0001
            "TON", "SOL" -> ((hash % 49) + 1) * 0.001
            "USDT" -> ((hash % 199) + 1) * 0.001
            else -> ((hash % 99) + 1) * 0.001
        }
        val uniqueCoin = quote.coinAmount + offset
        return quote.copy(
            coinAmount = uniqueCoin,
            formattedCoinAmount = formatCoinAmount(quote.coinSymbol, uniqueCoin)
        )
    }

    fun formatToman(amount: Long): String {
        val nf = NumberFormat.getIntegerInstance(Locale.US)
        return nf.format(amount)
    }

    fun networkHint(walletKey: String, isPersian: Boolean): String =
        networkHint(walletKey, if (isPersian) "fa" else "en")

    fun networkHint(walletKey: String, languageCode: String): String {
        val lang = languageCode.lowercase(Locale.US)
        val key = walletKey.uppercase(Locale.US)
        return when {
            lang.startsWith("fa") -> when (key) {
                "LIGHTNING_ADDRESS", "LIGHTNING_ZAP", "LN_ZAP" -> "پرداخت آنی با ساتوشی (Zap / لایتنینگ) • کارمزد تقریباً صفر و بدون نیاز به TxHash"
                "USDT_TON" -> "کارمزد خیلی کم • موجود در Binance، OKX، نوبیتکس، بیت‌پین و والکس"
                "USDT_TRC20" -> "رایج‌ترین در صرافی‌های جهانی و ایرانی (کارمزد شبکه ~۱–۳ تتر)"
                "USDT_BEP20" -> "کارمزد بسیار کم • پشتیبانی گسترده در صرافی‌ها"
                "TON" -> "کارمزد نزدیک به صفر • Tonkeeper / صرافی‌ها"
                "USDT_SOL" -> "سریع و ارزان • شبکه سولانا"
                "SOL" -> "سریع و ارزان • سولانا"
                "LTC" -> "کارمزد کم • لایت‌کوین"
                "BTC" -> "شبکه بیت‌کوین (کارمزد بالاتر)"
                else -> ""
            }
            lang.startsWith("ar") -> when (key) {
                "LIGHTNING_ADDRESS", "LIGHTNING_ZAP", "LN_ZAP" -> "دفع فوري بالساتوشي (Zap / لايتننغ) • رسوم شبه صفرية وبدون TxHash"
                "USDT_TON" -> "رسوم منخفضة جداً وسريع • متوفر في Binance و OKX و Bybit"
                "USDT_TRC20" -> "الأكثر انتشاراً في المنصات العربية والعالمية (رسوم ~1–3 USDT)"
                "USDT_BEP20" -> "رسوم منخفضة جداً • شبكة BNB Smart Chain"
                "TON" -> "رسوم شبه صفرية • Tonkeeper / المنصات"
                "USDT_SOL", "SOL" -> "سريع ومنخفض الرسوم • شبكة سولانا"
                "LTC" -> "رسوم منخفضة • لايتكوين"
                "BTC" -> "شبكة بيتكوين (رسوم أعلى)"
                else -> ""
            }
            lang.startsWith("tr") -> when (key) {
                "LIGHTNING_ADDRESS", "LIGHTNING_ZAP", "LN_ZAP" -> "Anında Satoshi Zap (Lightning) • Neredeyse sıfır ücret, TxHash yok"
                "USDT_TON" -> "Çok düşük ücret • Hızlı"
                "USDT_TRC20" -> "En yaygın USDT ağı (~1–3 USDT ücret)"
                "USDT_BEP20" -> "Çok düşük ücret • BSC"
                "TON" -> "Neredeyse sıfır ücret • Tonkeeper"
                "USDT_SOL", "SOL" -> "Hızlı • Solana"
                "LTC" -> "Düşük ücret • Litecoin"
                "BTC" -> "Bitcoin (daha yüksek ücret)"
                else -> ""
            }
            lang.startsWith("ru") -> when (key) {
                "LIGHTNING_ADDRESS", "LIGHTNING_ZAP", "LN_ZAP" -> "Мгновенно Satoshi Zap (Lightning) • почти без комиссии"
                "USDT_TON" -> "Очень низкая комиссия • быстро"
                "USDT_TRC20" -> "Самая популярная сеть USDT (~1–3 USDT)"
                "USDT_BEP20" -> "Очень низкая комиссия • BSC"
                "TON" -> "Почти нулевая комиссия • Tonkeeper"
                "USDT_SOL", "SOL" -> "Быстро • Solana"
                "LTC" -> "Низкая комиссия • Litecoin"
                "BTC" -> "Bitcoin (выше комиссия)"
                else -> ""
            }
            lang.startsWith("zh") -> when (key) {
                "LIGHTNING_ADDRESS", "LIGHTNING_ZAP", "LN_ZAP" -> "闪电网络即时聪支付 (Zap) • 近乎零手续费，无需 TxHash"
                "USDT_TON" -> "超低手续费 • 快速"
                "USDT_TRC20" -> "最常用 USDT 网络（手续费约 1–3 USDT）"
                "USDT_BEP20" -> "超低手续费 • BSC"
                "TON" -> "近乎零手续费 • Tonkeeper"
                "USDT_SOL", "SOL" -> "快速低费 • Solana"
                "LTC" -> "低手续费 • Litecoin"
                "BTC" -> "Bitcoin（手续费较高）"
                else -> ""
            }
            else -> when (key) {
                "LIGHTNING_ADDRESS", "LIGHTNING_ZAP", "LN_ZAP" -> "Instant Satoshi Zap (Lightning) • Near-zero fee, no TxHash"
                "USDT_TON" -> "Ultra-low fee • Fast & widely supported"
                "USDT_TRC20" -> "Most popular USDT network (~1–3 USDT fee)"
                "USDT_BEP20" -> "Very low fee • BNB Smart Chain"
                "TON" -> "Near-zero fee • Tonkeeper"
                "USDT_SOL", "SOL" -> "Fast & low fee • Solana"
                "LTC" -> "Low fee • Litecoin"
                "BTC" -> "Bitcoin (higher network fee)"
                else -> ""
            }
        }
    }

    private data class NobitexResult(val usdtToman: Double, val coinUsd: Map<String, Double>)

    private fun fetchNobitexStats(): NobitexResult? = runCatching {
        val url = "https://api.nobitex.ir/market/stats?srcCurrency=usdt,ton,sol,ltc,btc&dstCurrency=rls"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "MariaRay/2.1")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val body = resp.body?.string().orEmpty()
            val stats = JSONObject(body).optJSONObject("stats") ?: return@runCatching null
            val usdtRls = stats.optJSONObject("usdt-rls")?.optString("latest")?.toDoubleOrNull() ?: 0.0
            if (usdtRls <= 10_000.0) return@runCatching null
            val coins = mutableMapOf<String, Double>("USDT" to 1.0)
            listOf("ton" to "TON", "sol" to "SOL", "ltc" to "LTC", "btc" to "BTC").forEach { (k, sym) ->
                val coinRls = stats.optJSONObject("$k-rls")?.optString("latest")?.toDoubleOrNull() ?: 0.0
                if (coinRls > 0.0) coins[sym] = coinRls / usdtRls
            }
            NobitexResult(usdtToman = usdtRls / 10.0, coinUsd = coins)
        }
    }.getOrNull()

    private fun fetchWallexUsdtToman(): Double = runCatching {
        val req = Request.Builder()
            .url("https://api.wallex.ir/v1/markets")
            .header("Accept", "application/json")
            .header("User-Agent", "MariaRay/2.1")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching 0.0
            val body = resp.body?.string().orEmpty()
            val symbols = JSONObject(body).optJSONObject("result")?.optJSONObject("symbols") ?: return@runCatching 0.0
            val tmn = symbols.optJSONObject("USDTTMN")?.optJSONObject("stats")?.optString("lastPrice")?.toDoubleOrNull() ?: 0.0
            tmn
        }
    }.getOrDefault(0.0)

    private fun fetchCoinGeckoUsd(): Map<String, Double> = runCatching {
        val url = "https://api.coingecko.com/api/v3/simple/price?ids=the-open-network,solana,litecoin,bitcoin&vs_currencies=usd"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "MariaRay/2.1")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching emptyMap()
            val root = JSONObject(resp.body?.string().orEmpty())
            val out = mutableMapOf<String, Double>()
            root.optJSONObject("the-open-network")?.optDouble("usd", 0.0)?.takeIf { it > 0 }?.let { out["TON"] = it }
            root.optJSONObject("solana")?.optDouble("usd", 0.0)?.takeIf { it > 0 }?.let { out["SOL"] = it }
            root.optJSONObject("litecoin")?.optDouble("usd", 0.0)?.takeIf { it > 0 }?.let { out["LTC"] = it }
            root.optJSONObject("bitcoin")?.optDouble("usd", 0.0)?.takeIf { it > 0 }?.let { out["BTC"] = it }
            out
        }
    }.getOrDefault(emptyMap())
}
