package com.mariaray.app.core.access

import android.util.Base64
import com.mariaray.app.core.mesh.MeshCrypto
import com.mariaray.app.core.mesh.Secp256k1Schnorr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume

@Serializable
data class NostrLicenseRecord(
    val dev: String,
    val plan: String = "PRO",
    val exp: Long = 0L,          // epoch seconds
    val bonusDays: Int = 0,
    val id: String = "",
    val revoked: Boolean = false
)

@Serializable
data class NostrClaimPayload(
    val dev: String,
    val devPub: String,
    val inv: String,
    val friend: String = "",
    val plan: String = "",
    val network: String = "",
    val txHash: String = "",
    val orderCode: String = "",
    val coinAmount: String = "",
    val tomanAmount: Long = 0L,
    val lightningInvoice: String = "",
    val zapEventId: String = "",
    val lnurlVerifyUrl: String = "",
    val ts: Long = 0L,
    val ver: Int = 1
)

data class NostrVerifiedLicense(
    val eventId: String,
    val createdAtSec: Long,
    val record: NostrLicenseRecord
)

data class NostrClaimResult(
    val eventId: String,
    val relaysAccepted: Int,
    val relaysAttempted: Int
)

/**
 * End-to-end encrypted & BIP-340 Schnorr-authenticated Nostr ledger for Access Pass.
 *
 * Security model:
 * - Zero secrets inside the APK: only the issuer's PUBLIC 64-hex key (`NOSTR_ISSUER_PUBKEY_HEX`)
 *   is bundled in `assets/wallets.txt`.
 * - Every license record fetched from Nostr (`kind: 30078`) MUST pass:
 *   1) Exact `pubkey == issuerPubkeyHex`
 *   2) Canonical NIP-01 SHA-256 `id` + strict BIP-340 Schnorr signature verification
 *   3) Authenticated AES-256-GCM decryption (`MRE1:`) keyed via secp256k1 ECDH(devicePriv, issuerPub)
 * - Every user claim/check-in (`kind: 30078`) is encrypted via ECDH(devicePriv, issuerPub) so only
 *   the owner holding the issuer private key can read user/device/payment proof metadata.
 * - Device lookup tag (`d`) is SHA-256 hashed so raw `MR-XXXX-XXXX` never appears publicly on relays.
 * - On-demand only: zero idle WebSocket connections or background battery drain.
 */
object NostrLicenseLedger {
    const val KIND_APP_DATA = 30078
    private const val ENVELOPE_PREFIX = "MRE1:"
    private const val KDF_DOMAIN = "mariaray-nostr-ecdh-v1"
    private val AAD_BYTES = "mariaray-mre1".toByteArray(Charsets.UTF_8)
    private val HEX_64 = Regex("^[0-9a-f]{64}$")

    private val rng = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .writeTimeout(7, TimeUnit.SECONDS)
            .build()
    }

    fun isValidPubkeyHex(hex: String): Boolean = HEX_64.matches(hex.trim().lowercase(Locale.US))

    fun deriveDeviceKeypair(deviceSeed: String): Pair<ByteArray, String> {
        val seedHash = sha256("mr-dev-nostr-v1:$deviceSeed".toByteArray(Charsets.UTF_8))
        val priv32 = Secp256k1Schnorr.derivePrivateKey(seedHash)
        val pub32 = Secp256k1Schnorr.xOnlyPublicKey(priv32)
            ?: error("Failed to derive device secp256k1 public key")
        return priv32 to Secp256k1Schnorr.toHex(pub32)
    }

    /**
     * Privacy-preserving replaceable event `d` tag derived from deviceCode + issuer pubkey.
     * Prevents correlating raw `MR-XXXX-XXXX` device IDs on public Nostr relays.
     */
    fun computeLicenseDTag(deviceCode: String, issuerPubHex: String): String {
        val normDev = deviceCode.trim().uppercase(Locale.US)
        val normIssuer = issuerPubHex.trim().lowercase(Locale.US)
        return sha256Hex("mr-lic-d:$normDev:$normIssuer".toByteArray(Charsets.UTF_8)).take(32)
    }

    /**
     * Encrypts UTF-8 plaintext using x-only secp256k1 ECDH + SHA-256 KDF + AES-256-GCM (`MRE1:`).
     */
    fun encryptMre1(plaintext: String, myPriv32: ByteArray, peerPubHex: String): String? {
        val peerPub32 = Secp256k1Schnorr.fromHex(peerPubHex.trim().lowercase(Locale.US)) ?: return null
        val sharedX = Secp256k1Schnorr.ecdhSharedX(myPriv32, peerPub32) ?: return null
        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val keyBytes = deriveAesKey(sharedX, nonce)
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(AAD_BYTES)
            val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val nB64 = Base64.encodeToString(nonce, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val cB64 = Base64.encodeToString(ct, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            "$ENVELOPE_PREFIX$nB64:$cB64"
        }.getOrNull()
    }

    /**
     * Decrypts an `MRE1:` AES-256-GCM envelope using x-only secp256k1 ECDH.
     */
    fun decryptMre1(envelope: String, myPriv32: ByteArray, peerPubHex: String): String? {
        val trimmed = envelope.trim()
        if (!trimmed.startsWith(ENVELOPE_PREFIX)) return null
        val parts = trimmed.removePrefix(ENVELOPE_PREFIX).split(':')
        if (parts.size != 2) return null
        val peerPub32 = Secp256k1Schnorr.fromHex(peerPubHex.trim().lowercase(Locale.US)) ?: return null
        val sharedX = Secp256k1Schnorr.ecdhSharedX(myPriv32, peerPub32) ?: return null
        return runCatching {
            val nonce = Base64.decode(parts[0], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val ct = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            if (nonce.size != 12 || ct.size <= 16) return null
            val keyBytes = deriveAesKey(sharedX, nonce)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(AAD_BYTES)
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    /**
     * Queries ALL configured Nostr relays in parallel for issuer-signed, device-encrypted
     * `kind: 30078` license events and returns strictly the NEWEST verified event.
     * Prevents stale relays from hiding a newer renewal or revocation.
     */
    suspend fun fetchLatestVerifiedLicense(
        relays: List<String>,
        issuerPubHex: String,
        deviceCode: String,
        devicePriv32: ByteArray
    ): NostrVerifiedLicense? = withContext(Dispatchers.IO) {
        val cleanIssuer = issuerPubHex.trim().lowercase(Locale.US)
        if (!isValidPubkeyHex(cleanIssuer)) return@withContext null
        val validRelays = relays
            .map { it.trim() }
            .filter { it.startsWith("wss://") || it.startsWith("ws://") }
            .distinct()
            .take(5)
        if (validRelays.isEmpty()) return@withContext null

        val dTag = computeLicenseDTag(deviceCode, cleanIssuer)
        val allEvents = coroutineScope {
            validRelays.map { relayUrl ->
                async { queryRelayForLicense(relayUrl, cleanIssuer, dTag) }
            }.awaitAll().flatten()
        }

        var best: NostrVerifiedLicense? = null
        val seenIds = HashSet<String>()
        for (rawJson in allEvents) {
            val verified = verifyAndDecryptLicenseEvent(rawJson, cleanIssuer, deviceCode, devicePriv32) ?: continue
            if (!seenIds.add(verified.eventId)) continue
            if (best == null || verified.createdAtSec > best.createdAtSec) {
                best = verified
            }
        }
        best
    }

    /**
     * Encrypts and publishes a signed `kind: 30078` device check-in / payment proof claim
     * to ALL configured Nostr relays in parallel.
     * Only the owner holding `issuerPrivKey` can decrypt the payload.
     */
    suspend fun publishEncryptedClaim(
        relays: List<String>,
        issuerPubHex: String,
        devicePriv32: ByteArray,
        devicePubHex: String,
        claim: NostrClaimPayload
    ): NostrClaimResult? = withContext(Dispatchers.IO) {
        val cleanIssuer = issuerPubHex.trim().lowercase(Locale.US)
        if (!isValidPubkeyHex(cleanIssuer)) return@withContext null
        val validRelays = relays
            .map { it.trim() }
            .filter { it.startsWith("wss://") || it.startsWith("ws://") }
            .distinct()
            .take(5)
        if (validRelays.isEmpty()) return@withContext null

        val plaintext = json.encodeToString(claim)
        val encrypted = encryptMre1(plaintext, devicePriv32, cleanIssuer) ?: return@withContext null

        val createdAt = System.currentTimeMillis() / 1000L
        val dTag = computeLicenseDTag(claim.dev, cleanIssuer)
        val tags = JSONArray().apply {
            put(JSONArray().put("d").put("claim-$dTag"))
            put(JSONArray().put("p").put(cleanIssuer))
            put(JSONArray().put("t").put("mariaray-claim-v1"))
        }

        val signed = signNip01Event(
            priv32 = devicePriv32,
            pubHex = devicePubHex,
            createdAt = createdAt,
            kind = KIND_APP_DATA,
            tags = tags,
            content = encrypted
        ) ?: return@withContext null

        val results = coroutineScope {
            validRelays.map { relayUrl ->
                async { publishEventToRelay(relayUrl, signed.first, signed.second) }
            }.awaitAll()
        }
        val accepted = results.count { it }
        NostrClaimResult(
            eventId = signed.first,
            relaysAccepted = accepted,
            relaysAttempted = validRelays.size
        )
    }

    fun verifyAndDecryptLicenseEvent(
        rawJson: String,
        issuerPubHex: String,
        deviceCode: String,
        devicePriv32: ByteArray
    ): NostrVerifiedLicense? {
        return runCatching {
            val cleanIssuer = issuerPubHex.trim().lowercase(Locale.US)
            val obj = JSONObject(rawJson)
            if (obj.optInt("kind", -1) != KIND_APP_DATA) return null
            val author = obj.optString("pubkey").lowercase(Locale.US)
            if (author != cleanIssuer) return null
            if (!MeshCrypto.isStrictNip01EventJson(rawJson)) return null

            val eventId = obj.optString("id").lowercase(Locale.US)
            val createdAt = obj.optLong("created_at", 0L)
            val content = obj.optString("content")
            val decrypted = decryptMre1(content, devicePriv32, cleanIssuer) ?: return null
            val record = json.decodeFromString<NostrLicenseRecord>(decrypted)
            if (record.dev.isNotBlank() && !record.dev.equals(deviceCode, ignoreCase = true)) {
                return null
            }
            NostrVerifiedLicense(
                eventId = eventId,
                createdAtSec = createdAt,
                record = record
            )
        }.getOrNull()
    }

    /**
     * Queries configured Nostr relays in parallel for NIP-57 Zap Receipts (`kind: 9735`)
     * authored by the receiving Lightning server pubkey.
     */
    suspend fun queryZapReceipts(
        relays: List<String>,
        zapServerPubHex: String,
        zapRequestEventId: String
    ): List<String> = withContext(Dispatchers.IO) {
        val cleanPub = zapServerPubHex.trim().lowercase(Locale.US)
        if (!isValidPubkeyHex(cleanPub)) return@withContext emptyList()
        val validRelays = relays
            .map { it.trim() }
            .filter { it.startsWith("wss://") || it.startsWith("ws://") }
            .distinct()
            .take(5)
        if (validRelays.isEmpty()) return@withContext emptyList()

        val allEvents = coroutineScope {
            validRelays.map { relayUrl ->
                async { queryRelayForZapReceipt(relayUrl, cleanPub, zapRequestEventId) }
            }.awaitAll().flatten()
        }
        allEvents.distinct()
    }

    private suspend fun queryRelayForZapReceipt(
        relayUrl: String,
        zapServerPubHex: String,
        zapRequestEventId: String
    ): List<String> = withTimeoutOrNull(8_000L) {
        suspendCancellableCoroutine { cont ->
            val results = mutableListOf<String>()
            val finished = AtomicBoolean(false)
            val subId = "mrzap-${UUID.randomUUID().toString().take(8)}"

            val req = Request.Builder().url(relayUrl).build()
            val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val sinceSec = (System.currentTimeMillis() / 1000L) - 86_400L
                    val filter = JSONObject().apply {
                        put("kinds", JSONArray().put(9735))
                        put("authors", JSONArray().put(zapServerPubHex))
                        put("since", sinceSec)
                        put("limit", 30)
                    }
                    webSocket.send(JSONArray().put("REQ").put(subId).put(filter).toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val arr = JSONArray(text)
                        when (arr.optString(0)) {
                            "EVENT" -> {
                                val evtObj = arr.optJSONObject(2) ?: return
                                val raw = evtObj.toString()
                                if (raw.contains(zapRequestEventId, ignoreCase = true)) {
                                    results.add(raw)
                                }
                            }
                            "EOSE" -> {
                                webSocket.send(JSONArray().put("CLOSE").put(subId).toString())
                                webSocket.close(1000, "done")
                                if (finished.compareAndSet(false, true) && cont.isActive) {
                                    cont.resume(results.toList())
                                }
                            }
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (finished.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(results.toList())
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (finished.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(results.toList())
                    }
                }
            })

            cont.invokeOnCancellation {
                runCatching { ws.cancel() }
            }
        }
    } ?: emptyList()

    private suspend fun queryRelayForLicense(
        relayUrl: String,
        issuerPubHex: String,
        dTag: String
    ): List<String> = withTimeoutOrNull(8_500L) {
        suspendCancellableCoroutine { cont ->
            val results = mutableListOf<String>()
            val finished = AtomicBoolean(false)
            val subId = "mrlic-${UUID.randomUUID().toString().take(8)}"

            val req = Request.Builder().url(relayUrl).build()
            val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val filter = JSONObject().apply {
                        put("kinds", JSONArray().put(KIND_APP_DATA))
                        put("authors", JSONArray().put(issuerPubHex))
                        put("#d", JSONArray().put(dTag))
                        put("limit", 5)
                    }
                    val reqMsg = JSONArray().put("REQ").put(subId).put(filter).toString()
                    webSocket.send(reqMsg)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val arr = JSONArray(text)
                        when (arr.optString(0)) {
                            "EVENT" -> {
                                val evtObj = arr.optJSONObject(2) ?: return
                                results.add(evtObj.toString())
                            }
                            "EOSE" -> {
                                webSocket.send(JSONArray().put("CLOSE").put(subId).toString())
                                webSocket.close(1000, "done")
                                if (finished.compareAndSet(false, true) && cont.isActive) {
                                    cont.resume(results.toList())
                                }
                            }
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (finished.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(results.toList())
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (finished.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(results.toList())
                    }
                }
            })

            cont.invokeOnCancellation {
                runCatching { ws.cancel() }
            }
        }
    } ?: emptyList()

    private suspend fun publishEventToRelay(
        relayUrl: String,
        eventId: String,
        rawEventJson: String
    ): Boolean = withTimeoutOrNull(8_000L) {
        suspendCancellableCoroutine { cont ->
            val finished = AtomicBoolean(false)
            val req = Request.Builder().url(relayUrl).build()
            val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("[\"EVENT\",$rawEventJson]")
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val arr = JSONArray(text)
                        if (arr.optString(0) == "OK" && arr.optString(1).equals(eventId, ignoreCase = true)) {
                            val ok = arr.optBoolean(2, false)
                            webSocket.close(1000, "done")
                            if (finished.compareAndSet(false, true) && cont.isActive) {
                                cont.resume(ok)
                            }
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (finished.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(false)
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (finished.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(false)
                    }
                }
            })

            cont.invokeOnCancellation {
                runCatching { ws.cancel() }
            }
        }
    } ?: false

    internal fun signNip01Event(
        priv32: ByteArray,
        pubHex: String,
        createdAt: Long,
        kind: Int,
        tags: JSONArray,
        content: String
    ): Pair<String, String>? {
        val cleanPub = pubHex.lowercase(Locale.US)
        val serializedTags = serializeTags(tags)
        val canonical = "[0,${jsonString(cleanPub)},$createdAt,$kind,$serializedTags,${jsonString(content)}]"
        val idBytes = sha256(canonical.toByteArray(Charsets.UTF_8))
        val idHex = Secp256k1Schnorr.toHex(idBytes)
        val sigBytes = Secp256k1Schnorr.sign(idBytes, priv32) ?: return null
        val sigHex = Secp256k1Schnorr.toHex(sigBytes)

        val rawJson = buildString {
            append('{')
            append("\"id\":").append(jsonString(idHex)).append(',')
            append("\"pubkey\":").append(jsonString(cleanPub)).append(',')
            append("\"created_at\":").append(createdAt).append(',')
            append("\"kind\":").append(kind).append(',')
            append("\"tags\":").append(serializedTags).append(',')
            append("\"content\":").append(jsonString(content)).append(',')
            append("\"sig\":").append(jsonString(sigHex))
            append('}')
        }
        return idHex to rawJson
    }

    private fun deriveAesKey(sharedX32: ByteArray, nonce12: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(KDF_DOMAIN.toByteArray(Charsets.UTF_8))
        md.update(sharedX32)
        md.update(nonce12)
        return md.digest()
    }

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun sha256Hex(bytes: ByteArray): String =
        Secp256k1Schnorr.toHex(sha256(bytes))

    private fun serializeTags(tags: JSONArray): String = buildString {
        append('[')
        for (i in 0 until tags.length()) {
            if (i > 0) append(',')
            val row = tags.optJSONArray(i) ?: continue
            append('[')
            for (j in 0 until row.length()) {
                if (j > 0) append(',')
                append(jsonString(row.optString(j)))
            }
            append(']')
        }
        append(']')
    }

    private fun jsonString(s: String): String = buildString {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u%04x".format(ch.code))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }
}
