package com.mariaray.app.core.access

import com.mariaray.app.core.mesh.MeshCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

data class LnurlInvoiceResult(
    val invoice: String,
    val verifyUrl: String = "",
    val zapRequestEventId: String = "",
    val nostrPubkey: String = "",
    val sats: Long = 0L,
    val minSats: Long = 0L,
    val maxSats: Long = 0L,
    val supportsNip57: Boolean = false
)

sealed class LightningFetchResult {
    data class Success(val data: LnurlInvoiceResult) : LightningFetchResult()
    data class Error(val message: String) : LightningFetchResult()
}

sealed class LightningVerifyResult {
    data class Settled(val detail: String) : LightningVerifyResult()
    data class Pending(val detail: String) : LightningVerifyResult()
    data class Error(val message: String) : LightningVerifyResult()
}

/**
 * Real, keyless LNURL-pay (LUD-06 / LUD-16 / LUD-21) & NIP-57 Zap client.
 *
 * Security notes:
 * - Strictly requires `https://` for all LNURL metadata, callback, and verify endpoints.
 * - Never embeds any wallet API keys, macaroons, NWC secrets, or private keys in the APK.
 * - When the receiving Lightning Address supports NIP-57 (`allowsNostr == true`), the device
 *   signs a real `kind: 9734` Zap Request using its per-device Nostr key so relays receive a
 *   cryptographically signed `kind: 9735` Zap Receipt upon settlement.
 */
object LightningZapClient {
    private val LN_ADDRESS_REGEX = Regex("^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$")
    private const val MAX_JSON_BYTES = 128 * 1024

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun isValidLightningAddress(value: String): Boolean {
        val v = value.trim()
        return LN_ADDRESS_REGEX.matches(v) && !v.lowercase(Locale.US).contains("change_me")
    }

    fun toLnurlPayEndpoint(lightningAddress: String): String? {
        val trimmed = lightningAddress.trim()
        if (!LN_ADDRESS_REGEX.matches(trimmed)) return null
        val user = trimmed.substringBefore('@')
        val domain = trimmed.substringAfter('@').lowercase(Locale.US)
        if (user.isBlank() || domain.isBlank() || domain.contains('/') || domain.contains('?')) return null
        val encodedUser = URLEncoder.encode(user, "UTF-8").replace("+", "%20")
        return "https://$domain/.well-known/lnurlp/$encodedUser"
    }

    suspend fun requestInvoice(
        lightningAddress: String,
        sats: Long,
        memo: String,
        relays: List<String>,
        devicePriv32: ByteArray,
        devicePubHex: String
    ): LightningFetchResult = withContext(Dispatchers.IO) {
        if (sats <= 0L) {
            return@withContext LightningFetchResult.Error("Invalid satoshi amount (refresh live BTC rate first)")
        }
        val endpoint = toLnurlPayEndpoint(lightningAddress)
            ?: return@withContext LightningFetchResult.Error("Invalid Lightning Address format (expected name@domain.com)")

        val metaJson = fetchHttpsJson(endpoint)
            ?: return@withContext LightningFetchResult.Error("Could not reach Lightning Address endpoint")

        if (metaJson.optString("status").equals("ERROR", ignoreCase = true)) {
            return@withContext LightningFetchResult.Error(
                metaJson.optString("reason").ifBlank { "Lightning server rejected request" }
            )
        }

        val callback = metaJson.optString("callback").trim()
        if (!callback.startsWith("https://", ignoreCase = true)) {
            return@withContext LightningFetchResult.Error("Lightning callback URL is missing or insecure")
        }

        val minSendableMsat = metaJson.optLong("minSendable", 1_000L)
        val maxSendableMsat = metaJson.optLong("maxSendable", 100_000_000_000L)
        val amountMsat = sats * 1_000L
        if (amountMsat < minSendableMsat || amountMsat > maxSendableMsat) {
            val minS = (minSendableMsat + 999L) / 1_000L
            val maxS = maxSendableMsat / 1_000L
            return@withContext LightningFetchResult.Error("Amount $sats sats is outside wallet limits ($minS–$maxS sats)")
        }

        val allowsNostr = metaJson.optBoolean("allowsNostr", false)
        val serverNostrPub = metaJson.optString("nostrPubkey").trim().lowercase(Locale.US)
        val supportsNip57 = allowsNostr && NostrLicenseLedger.isValidPubkeyHex(serverNostrPub)

        var zapEventId = ""
        var zapQueryParam = ""
        if (supportsNip57 && devicePriv32.size == 32 && NostrLicenseLedger.isValidPubkeyHex(devicePubHex)) {
            val cleanRelays = relays
                .map { it.trim() }
                .filter { it.startsWith("wss://") }
                .distinct()
                .take(4)
            val signedZap = createSignedZapRequest(
                devicePriv32 = devicePriv32,
                devicePubHex = devicePubHex,
                recipientPubHex = serverNostrPub,
                amountMsat = amountMsat,
                relays = cleanRelays,
                comment = memo.take(120)
            )
            if (signedZap != null) {
                zapEventId = signedZap.first
                zapQueryParam = "&nostr=" + URLEncoder.encode(signedZap.second, "UTF-8")
            }
        }

        val sep = if (callback.contains('?')) '&' else '?'
        val commentAllowed = metaJson.optInt("commentAllowed", 0)
        val commentParam = if (commentAllowed > 0 && memo.isNotBlank()) {
            "&comment=" + URLEncoder.encode(memo.take(commentAllowed.coerceAtMost(120)), "UTF-8")
        } else ""

        val invoiceUrl = "${callback}${sep}amount=$amountMsat$commentParam$zapQueryParam"
        val invJson = fetchHttpsJson(invoiceUrl)
            ?: return@withContext LightningFetchResult.Error("Failed to generate Lightning invoice")

        if (invJson.optString("status").equals("ERROR", ignoreCase = true)) {
            return@withContext LightningFetchResult.Error(
                invJson.optString("reason").ifBlank { "Wallet refused to create invoice" }
            )
        }

        val pr = invJson.optString("pr").trim()
        if (!pr.lowercase(Locale.US).startsWith("ln")) {
            return@withContext LightningFetchResult.Error("Invalid BOLT11 invoice returned by wallet")
        }

        val rawVerify = invJson.optString("verify").trim()
        val verifyUrl = if (rawVerify.startsWith("https://", ignoreCase = true)) rawVerify else ""

        LightningFetchResult.Success(
            LnurlInvoiceResult(
                invoice = pr,
                verifyUrl = verifyUrl,
                zapRequestEventId = zapEventId,
                nostrPubkey = serverNostrPub,
                sats = sats,
                minSats = (minSendableMsat + 999L) / 1_000L,
                maxSats = maxSendableMsat / 1_000L,
                supportsNip57 = supportsNip57
            )
        )
    }

    /**
     * Checks payment settlement using real LUD-21 `verify` endpoint and/or NIP-57 `kind: 9735`
     * Zap Receipt lookup on configured Nostr relays.
     */
    suspend fun checkPaymentSettled(
        verifyUrl: String,
        relays: List<String>,
        zapRequestEventId: String,
        expectedNostrPubHex: String,
        expectedInvoice: String
    ): LightningVerifyResult = withContext(Dispatchers.IO) {
        // 1. Check LUD-21 verify endpoint (instant when wallet supports it, e.g. Coinos / Alby / LNbits)
        if (verifyUrl.startsWith("https://", ignoreCase = true)) {
            val verifyJson = fetchHttpsJson(verifyUrl)
            if (verifyJson != null) {
                if (verifyJson.optBoolean("settled", false)) {
                    val preimage = verifyJson.optString("preimage").trim()
                    return@withContext LightningVerifyResult.Settled(
                        if (preimage.isNotBlank()) "Lightning settled (preimage ${preimage.take(12)}...)"
                        else "Lightning payment settled"
                    )
                }
            }
        }

        // 2. Check Nostr relays for a signed NIP-57 Zap Receipt (kind: 9735)
        val cleanZapId = zapRequestEventId.trim().lowercase(Locale.US)
        val cleanServerPub = expectedNostrPubHex.trim().lowercase(Locale.US)
        if (cleanZapId.length == 64 && NostrLicenseLedger.isValidPubkeyHex(cleanServerPub)) {
            val receipts = NostrLicenseLedger.queryZapReceipts(
                relays = relays,
                zapServerPubHex = cleanServerPub,
                zapRequestEventId = cleanZapId
            )
            for (rawEvt in receipts) {
                if (isMatchingZapReceipt(rawEvt, cleanServerPub, cleanZapId, expectedInvoice)) {
                    return@withContext LightningVerifyResult.Settled(
                        "NIP-57 Zap receipt verified on Nostr!"
                    )
                }
            }
        }

        if (verifyUrl.isBlank() && cleanZapId.isBlank()) {
            return@withContext LightningVerifyResult.Pending(
                "Tap 'Notify & Check' so the issuer verifies your payment and unlocks your pass."
            )
        }
        LightningVerifyResult.Pending("Payment not settled yet — complete the Zap/invoice and check again.")
    }

    private fun isMatchingZapReceipt(
        rawJson: String,
        expectedServerPubHex: String,
        expectedZapRequestId: String,
        expectedInvoice: String
    ): Boolean = runCatching {
        val obj = JSONObject(rawJson)
        if (obj.optInt("kind", -1) != 9735) return false
        if (!obj.optString("pubkey").equals(expectedServerPubHex, ignoreCase = true)) return false
        if (!MeshCrypto.isStrictNip01EventJson(rawJson)) return false
        val tags = obj.optJSONArray("tags") ?: return false
        var matchedBolt11 = expectedInvoice.isBlank()
        var matchedDesc = false
        for (i in 0 until tags.length()) {
            val row = tags.optJSONArray(i) ?: continue
            val key = row.optString(0)
            val valStr = row.optString(1)
            if (key == "bolt11" && expectedInvoice.isNotBlank() && valStr.equals(expectedInvoice.trim(), ignoreCase = true)) {
                matchedBolt11 = true
            }
            if (key == "description" && valStr.contains(expectedZapRequestId, ignoreCase = true)) {
                matchedDesc = true
            }
        }
        matchedBolt11 && matchedDesc
    }.getOrDefault(false)

    private fun createSignedZapRequest(
        devicePriv32: ByteArray,
        devicePubHex: String,
        recipientPubHex: String,
        amountMsat: Long,
        relays: List<String>,
        comment: String
    ): Pair<String, String>? {
        val tags = JSONArray().apply {
            if (relays.isNotEmpty()) {
                val rRow = JSONArray().put("relays")
                relays.forEach { rRow.put(it) }
                put(rRow)
            }
            put(JSONArray().put("amount").put(amountMsat.toString()))
            put(JSONArray().put("p").put(recipientPubHex))
        }
        return NostrLicenseLedger.signNip01Event(
            priv32 = devicePriv32,
            pubHex = devicePubHex,
            createdAt = System.currentTimeMillis() / 1000L,
            kind = 9734,
            tags = tags,
            content = comment
        )
    }

    private fun fetchHttpsJson(url: String): JSONObject? = runCatching {
        if (!url.startsWith("https://", ignoreCase = true)) return@runCatching null
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "MariaRay/2.1")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val body = resp.body?.string().orEmpty()
            if (body.isBlank() || body.length > MAX_JSON_BYTES) return@runCatching null
            JSONObject(body)
        }
    }.getOrNull()
}
