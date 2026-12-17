package com.mariaray.app.core.mesh

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class MeshIdentity(
    val alias: String,
    val privateKeyB64: String,
    val publicKeyB64: String,
    val pubIdHex: String
)

data class DecodedMeshEvent(
    val eventId: String,
    val channelId: String,
    val authorId: String,
    val authorName: String,
    val kind: Int,
    val content: String,
    val createdAt: Long,
    val isEncrypted: Boolean,
    val proxyUri: String,
    val rawJson: String
)

sealed class ParsedMeshInvite {
    data class RoomInvite(
        val channelId: String,
        val name: String,
        val secretKeyB64: String,
        val peerEndpoint: String?
    ) : ParsedMeshInvite()

    data class PeerEndpoint(
        val endpoint: String,
        val label: String,
        val source: String
    ) : ParsedMeshInvite()

    data class BridgeInvite(
        val bridgeId: String,
        val alias: String,
        val endpoint: String,
        val skin: String,
        val secretB64: String
    ) : ParsedMeshInvite()
}

data class ParsedNostrQr(
    val relays: List<String> = emptyList(),
    val pubkeyHex: String = "",
    val hrp: String = ""
)

object MeshCrypto {
    private val rng = SecureRandom()
    const val DEFAULT_COMMUNITY_SEED = "mariaray-open-survival-community-seed-2026"
    private val BENIGN_DEVICE_PREFIXES = listOf("Pixel", "Galaxy", "Redmi", "Watch", "Audio", "Sense")

    fun anonymousAliasForPub(pubHex: String): String = "Anon-${pubHex.take(4).ifBlank { "node" }}"

    fun generateIdentity(defaultAlias: String? = null): MeshIdentity {
        val privBytes = Secp256k1Schnorr.generatePrivateKey()
        val pubBytes = Secp256k1Schnorr.xOnlyPublicKey(privBytes)
            ?: error("secp256k1 key generation failed")
        val pubHex = Secp256k1Schnorr.toHex(pubBytes)
        val privB64 = Base64.encodeToString(privBytes, Base64.NO_WRAP)
        val pubB64 = Base64.encodeToString(pubBytes, Base64.NO_WRAP)
        val resolvedAlias = defaultAlias?.trim()?.take(24)?.ifBlank { null }
            ?: anonymousAliasForPub(pubHex)
        return MeshIdentity(
            alias = resolvedAlias,
            privateKeyB64 = privB64,
            publicKeyB64 = pubB64,
            pubIdHex = pubHex
        )
    }

    fun loadIdentity(alias: String, privB64: String, pubB64: String): MeshIdentity? {
        if (privB64.isBlank() || pubB64.isBlank()) return null
        return runCatching {
            val privBytes = Base64.decode(privB64, Base64.DEFAULT)
            if (privBytes.size != 32) return null // Upgrade legacy secp256r1 keys to BIP-340 Schnorr
            val pubBytes = Secp256k1Schnorr.xOnlyPublicKey(privBytes) ?: return null
            val pubHex = Secp256k1Schnorr.toHex(pubBytes)
            val normalizedAlias = alias.trim().take(24).let {
                if (it.isBlank() || it.startsWith("Node-")) anonymousAliasForPub(pubHex) else it
            }
            MeshIdentity(
                alias = normalizedAlias,
                privateKeyB64 = Base64.encodeToString(privBytes, Base64.NO_WRAP),
                publicKeyB64 = Base64.encodeToString(pubBytes, Base64.NO_WRAP),
                pubIdHex = pubHex
            )
        }.getOrNull()
    }

    fun pubIdFromSpki(spkiBytes: ByteArray): String = sha256Hex(spkiBytes)

    fun generateRoomSecret(): String {
        val bytes = ByteArray(32)
        rng.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE)
    }

    fun generateRoomId(): String {
        val bytes = ByteArray(8)
        rng.nextBytes(bytes)
        return "grp-" + bytes.joinToString("") { "%02x".format(it) }
    }

    fun encryptText(plaintext: String, secretKeyB64: String): String {
        val keyBytes = MessageDigest.getInstance("SHA-256").digest(secretKeyB64.toByteArray(Charsets.UTF_8))
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return "enc1:" +
            Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    fun decryptText(payload: String, secretKeyB64: String): String? {
        if (!payload.startsWith("enc1:") || secretKeyB64.isBlank()) return null
        val parts = payload.split(':', limit = 3)
        if (parts.size != 3) return null
        return runCatching {
            val keyBytes = MessageDigest.getInstance("SHA-256").digest(secretKeyB64.toByteArray(Charsets.UTF_8))
            val iv = Base64.decode(parts[1], Base64.DEFAULT)
            val ct = Base64.decode(parts[2], Base64.DEFAULT)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    fun createSignedEvent(
        identity: MeshIdentity,
        channelId: String,
        kind: Int,
        content: String,
        isEncrypted: Boolean = false,
        proxyUri: String = ""
    ): DecodedMeshEvent {
        val createdAt = System.currentTimeMillis() / 1000L
        val effectiveKind = if (!isEncrypted && (kind == 42 || kind == 43)) 1 else kind
        val tags = JSONArray().apply {
            put(JSONArray().put("c").put(channelId))
            if (!isEncrypted) {
                put(JSONArray().put("t").put("mariaray-mesh"))
                put(JSONArray().put("t").put("mariaray-$channelId"))
            }
            put(JSONArray().put("alias").put(identity.alias.take(24)))
            if (isEncrypted) put(JSONArray().put("enc").put("aes-256-gcm"))
            if (proxyUri.isNotBlank()) put(JSONArray().put("proxy").put(proxyUri))
        }
        val canonical = "[0,${nip01JsonString(identity.pubIdHex)},$createdAt,$effectiveKind,${nip01SerializeTags(tags)},${nip01JsonString(content)}]"
        val idBytes = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        val id = Secp256k1Schnorr.toHex(idBytes)

        val privBytes = Base64.decode(identity.privateKeyB64, Base64.DEFAULT)
        val sigBytes = Secp256k1Schnorr.sign(idBytes, privBytes)
            ?: error("Schnorr signing failed")
        val sigHex = Secp256k1Schnorr.toHex(sigBytes)

        val rawJson = buildString {
            append('{')
            append("\"id\":").append(nip01JsonString(id)).append(',')
            append("\"pubkey\":").append(nip01JsonString(identity.pubIdHex)).append(',')
            append("\"created_at\":").append(createdAt).append(',')
            append("\"kind\":").append(effectiveKind).append(',')
            append("\"tags\":").append(nip01SerializeTags(tags)).append(',')
            append("\"content\":").append(nip01JsonString(content)).append(',')
            append("\"sig\":").append(nip01JsonString(sigHex))
            append('}')
        }
        return DecodedMeshEvent(
            eventId = id,
            channelId = channelId,
            authorId = identity.pubIdHex,
            authorName = identity.alias,
            kind = effectiveKind,
            content = content,
            createdAt = createdAt,
            isEncrypted = isEncrypted,
            proxyUri = proxyUri,
            rawJson = rawJson
        )
    }

    /**
     * Creates a standard NIP-78 (kind 30078 replaceable) signed peer-presence beacon event
     * carrying this device's routable dynamic endpoints (UPnP WAN IPv4 / Global IPv6)
     * without cluttering chat rooms or requiring any central server.
     */
    fun createPeerPresenceEvent(
        identity: MeshIdentity,
        endpoints: List<String>
    ): DecodedMeshEvent {
        val createdAt = System.currentTimeMillis() / 1000L
        val kind = 30078
        val cleanEps = endpoints.mapNotNull { normalizeEndpoint(it) }.distinct().take(4)
        val tags = JSONArray().apply {
            put(JSONArray().put("d").put("mariaray-peer-presence"))
            put(JSONArray().put("t").put("mariaray-peer"))
            put(JSONArray().put("alias").put(identity.alias.take(24)))
            for (ep in cleanEps) {
                put(JSONArray().put("ep").put(ep))
            }
        }
        val content = ""
        val canonical = "[0,${nip01JsonString(identity.pubIdHex)},$createdAt,$kind,${nip01SerializeTags(tags)},${nip01JsonString(content)}]"
        val idBytes = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        val id = Secp256k1Schnorr.toHex(idBytes)

        val privBytes = Base64.decode(identity.privateKeyB64, Base64.DEFAULT)
        val sigBytes = Secp256k1Schnorr.sign(idBytes, privBytes)
            ?: error("Schnorr signing failed")
        val sigHex = Secp256k1Schnorr.toHex(sigBytes)

        val rawJson = buildString {
            append('{')
            append("\"id\":").append(nip01JsonString(id)).append(',')
            append("\"pubkey\":").append(nip01JsonString(identity.pubIdHex)).append(',')
            append("\"created_at\":").append(createdAt).append(',')
            append("\"kind\":").append(kind).append(',')
            append("\"tags\":").append(nip01SerializeTags(tags)).append(',')
            append("\"content\":").append(nip01JsonString(content)).append(',')
            append("\"sig\":").append(nip01JsonString(sigHex))
            append('}')
        }
        return DecodedMeshEvent(
            eventId = id,
            channelId = "peer-presence",
            authorId = identity.pubIdHex,
            authorName = identity.alias,
            kind = kind,
            content = content,
            createdAt = createdAt,
            isEncrypted = false,
            proxyUri = "",
            rawJson = rawJson
        )
    }

    /**
     * Extracts verified peer dynamic endpoints from a kind 30078 mariaray-peer presence event.
     * Returns (alias, endpoints) or null if not a valid peer presence event.
     */
    fun extractPeerPresenceEndpoints(obj: JSONObject): Pair<String, List<String>>? {
        if (obj.optInt("kind", -1) != 30078) return null
        val tags = obj.optJSONArray("tags") ?: return null
        var isPeerPresence = false
        var alias = anonymousAliasForPub(obj.optString("pubkey"))
        val eps = mutableListOf<String>()
        for (i in 0 until tags.length()) {
            val t = tags.optJSONArray(i) ?: continue
            when (t.optString(0)) {
                "t" -> if (t.optString(1) == "mariaray-peer") isPeerPresence = true
                "alias" -> alias = t.optString(1).ifBlank { alias }
                "ep" -> normalizeEndpoint(t.optString(1))?.let { eps.add(it) }
            }
        }
        if (!isPeerPresence || eps.isEmpty()) return null
        // Verify BIP-340 Schnorr signature strictly before trusting advertised dynamic IPs
        if (!isStrictNip01EventJson(obj.toString())) return null
        return alias to eps.distinct()
    }

    fun isMariaRayTaggedEvent(obj: JSONObject): Boolean {
        val tags = obj.optJSONArray("tags") ?: return false
        for (i in 0 until tags.length()) {
            val t = tags.optJSONArray(i) ?: continue
            val k = t.optString(0)
            val v = t.optString(1)
            if (k == "c" && v.isNotBlank()) return true
            if (k == "t" && v.startsWith("mariaray-")) return true
        }
        return false
    }

    fun isValidRemotePeerHost(host: String, myIps: Set<String> = emptySet()): Boolean {
        val h = host.trim().trim('[', ']').lowercase()
        if (h.isBlank()) return false
        if (h == "0.0.0.0" || h == "::" || h == "::1" || h == "localhost") return false
        if (h.startsWith("127.") || h.startsWith("169.254.") || h == "255.255.255.255") return false
        if (h.startsWith("fe80:") || h.startsWith("ff")) return false
        val normalizedSelf = myIps.map { it.trim().trim('[', ']').lowercase() }.toSet()
        if (h in normalizedSelf) return false
        val parts = h.split('.')
        if (parts.size == 4) {
            val first = parts[0].toIntOrNull()
            if (first != null && (first == 0 || first >= 224)) return false
        }
        return true
    }

    fun extractHostFromEndpoint(endpoint: String): String {
        val s = endpoint.trim()
            .removePrefix("ws://")
            .removePrefix("wss://")
            .substringBefore("/")
            .trim()
        if (s.startsWith("[")) {
            val closeIdx = s.indexOf(']')
            if (closeIdx > 1) return s.substring(1, closeIdx)
        }
        val firstColon = s.indexOf(':')
        val lastColon = s.lastIndexOf(':')
        return when {
            firstColon == -1 -> s
            firstColon == lastColon -> s.substring(0, firstColon)
            else -> s // bare IPv6 without brackets
        }
    }

    fun extractPortFromEndpoint(endpoint: String, defaultPort: Int = 4848): Int {
        val s = endpoint.trim()
            .removePrefix("ws://")
            .removePrefix("wss://")
            .substringBefore("/")
            .trim()
        if (s.startsWith("[")) {
            val after = s.substringAfter("]", "")
            if (after.startsWith(":")) {
                return after.substring(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: defaultPort
            }
            return defaultPort
        }
        val firstColon = s.indexOf(':')
        val lastColon = s.lastIndexOf(':')
        if (firstColon > 0 && firstColon == lastColon) {
            return s.substring(lastColon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: defaultPort
        }
        return defaultPort
    }

    fun formatEndpoint(host: String, port: Int): String {
        val clean = host.trim().trim('[', ']')
        return if (clean.contains(":")) "[$clean]:$port" else "$clean:$port"
    }

    fun isGloballyRoutableIpv6(ip: String): Boolean {
        val low = ip.trim().trim('[', ']').lowercase()
        if (!low.contains(':')) return false
        if (low == "::" || low == "::1") return false
        if (low.startsWith("fe80:") || low.startsWith("fc") || low.startsWith("fd") || low.startsWith("ff")) return false
        // Global unicast IPv6 is 2000::/3 (first hex digit 2 or 3)
        val first = low.firstOrNull() ?: return false
        return first == '2' || first == '3'
    }

    fun isPrivateLanIpv4(ip: String): Boolean {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return false
        val a = parts[0].toIntOrNull() ?: return false
        val b = parts[1].toIntOrNull() ?: return false
        return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
    }

    fun isPublicRoutableIpv4(ip: String): Boolean {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return false
        val a = parts[0].toIntOrNull() ?: return false
        val b = parts[1].toIntOrNull() ?: return false
        if (a !in 1..223 || a == 127 || a == 10) return false
        if (a == 192 && b == 168) return false
        if (a == 172 && b in 16..31) return false
        if (a == 169 && b == 254) return false
        if (a == 100 && b in 64..127) return false // CGNAT 100.64.0.0/10
        return true
    }

    fun isStrictNip01EventJson(rawJson: String): Boolean {
        return runCatching {
            val obj = JSONObject(rawJson)
            val id = obj.optString("id").lowercase()
            val pubkey = obj.optString("pubkey").lowercase()
            val createdAt = obj.optLong("created_at", -1L)
            val kind = obj.optInt("kind", -1)
            val tags = obj.optJSONArray("tags") ?: JSONArray()
            val content = obj.optString("content")
            val sigRaw = obj.optString("sig").lowercase()
            if (id.length != 64 || pubkey.length != 64 || createdAt <= 0L) return false
            if (sigRaw.length != 128 || !sigRaw.all { it in '0'..'9' || it in 'a'..'f' }) return false

            val canonical = "[0,${nip01JsonString(pubkey)},$createdAt,$kind,${nip01SerializeTags(tags)},${nip01JsonString(content)}]"
            val idBytes = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            val expectedId = Secp256k1Schnorr.toHex(idBytes)
            if (!expectedId.equals(id, ignoreCase = true)) return false

            val pubBytes = Secp256k1Schnorr.fromHex(pubkey) ?: return false
            val sigBytes = Secp256k1Schnorr.fromHex(sigRaw) ?: return false
            Secp256k1Schnorr.verify(pubBytes, idBytes, sigBytes)
        }.getOrDefault(false)
    }

    fun verifyAndDecodeEvent(obj: JSONObject): DecodedMeshEvent? {
        return runCatching {
            val id = obj.optString("id").lowercase()
            val pubkey = obj.optString("pubkey").lowercase()
            val createdAt = obj.optLong("created_at", -1L)
            val kind = obj.optInt("kind", -1)
            val tags = obj.optJSONArray("tags") ?: JSONArray()
            val content = obj.optString("content")
            val sigRaw = obj.optString("sig")
            if (id.length != 64 || pubkey.length != 64 || createdAt <= 0L || sigRaw.isBlank()) return null

            var channelId = ""
            var tagChannelFallback = ""
            var alias = anonymousAliasForPub(pubkey)
            var pkB64 = ""
            var isEncrypted = false
            var proxyUri = ""

            for (i in 0 until tags.length()) {
                val t = tags.optJSONArray(i) ?: continue
                when (t.optString(0)) {
                    "c" -> channelId = t.optString(1).ifBlank { channelId }
                    "t" -> {
                        val tv = t.optString(1)
                        if (tv.startsWith("mariaray-") && tv != "mariaray-mesh" && tagChannelFallback.isBlank()) {
                            tagChannelFallback = tv.removePrefix("mariaray-")
                        }
                    }
                    "alias" -> alias = t.optString(1).ifBlank { alias }
                    "pk" -> pkB64 = t.optString(1)
                    "enc" -> isEncrypted = t.optString(1).isNotBlank()
                    "proxy" -> proxyUri = t.optString(1)
                }
            }
            val resolvedChannel = channelId.ifBlank { tagChannelFallback }.ifBlank { "iran-survive" }

            // Path A: Standard NIP-01 BIP-340 Schnorr signature (64 bytes = 128 hex chars)
            val isHexSig = sigRaw.length == 128 && sigRaw.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            if (isHexSig) {
                val canonical = "[0,${nip01JsonString(pubkey)},$createdAt,$kind,${nip01SerializeTags(tags)},${nip01JsonString(content)}]"
                val idBytes = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
                val expectedId = Secp256k1Schnorr.toHex(idBytes)
                if (!expectedId.equals(id, ignoreCase = true)) return null
                val pubBytes = Secp256k1Schnorr.fromHex(pubkey) ?: return null
                val sigBytes = Secp256k1Schnorr.fromHex(sigRaw) ?: return null
                if (!Secp256k1Schnorr.verify(pubBytes, idBytes, sigBytes)) return null

                val rawJson = buildString {
                    append('{')
                    append("\"id\":").append(nip01JsonString(id)).append(',')
                    append("\"pubkey\":").append(nip01JsonString(pubkey)).append(',')
                    append("\"created_at\":").append(createdAt).append(',')
                    append("\"kind\":").append(kind).append(',')
                    append("\"tags\":").append(nip01SerializeTags(tags)).append(',')
                    append("\"content\":").append(nip01JsonString(content)).append(',')
                    append("\"sig\":").append(nip01JsonString(sigRaw.lowercase()))
                    append('}')
                }
                return DecodedMeshEvent(
                    eventId = id,
                    channelId = resolvedChannel,
                    authorId = pubkey,
                    authorName = alias,
                    kind = kind,
                    content = content,
                    createdAt = createdAt,
                    isEncrypted = isEncrypted,
                    proxyUri = proxyUri,
                    rawJson = rawJson
                )
            }

            // Path B: Legacy MariaRay secp256r1 signature (backward compatibility on LAN)
            if (pkB64.isBlank()) return null
            val spkiBytes = Base64.decode(pkB64, Base64.DEFAULT)
            if (!pubIdFromSpki(spkiBytes).equals(pubkey, ignoreCase = true)) return null

            val canonical = "[0,\"$pubkey\",$createdAt,$kind,${tags},${JSONObject.quote(content)}]"
            val expectedId = sha256Hex(canonical.toByteArray(Charsets.UTF_8))
            if (!expectedId.equals(id, ignoreCase = true)) return null

            val pubKey: PublicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spkiBytes))
            val verifier = Signature.getInstance("SHA256withECDSA").apply {
                initVerify(pubKey)
                update(id.toByteArray(Charsets.UTF_8))
            }
            val sigBytes = Base64.decode(sigRaw, Base64.DEFAULT)
            if (!verifier.verify(sigBytes)) return null

            DecodedMeshEvent(
                eventId = id,
                channelId = resolvedChannel,
                authorId = pubkey,
                authorName = alias,
                kind = kind,
                content = content,
                createdAt = createdAt,
                isEncrypted = isEncrypted,
                proxyUri = proxyUri,
                rawJson = obj.toString()
            )
        }.getOrNull()
    }

    private fun nip01SerializeTags(tags: JSONArray): String {
        val sb = StringBuilder("[")
        for (i in 0 until tags.length()) {
            if (i > 0) sb.append(',')
            val inner = tags.optJSONArray(i)
            if (inner == null) {
                sb.append("[]")
                continue
            }
            sb.append('[')
            for (j in 0 until inner.length()) {
                if (j > 0) sb.append(',')
                sb.append(nip01JsonString(inner.optString(j)))
            }
            sb.append(']')
        }
        sb.append(']')
        return sb.toString()
    }

    private fun nip01JsonString(value: String): String {
        val sb = StringBuilder(value.length + 4)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u%04x".format(ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /**
     * Generates a signatureless HMAC time-rotating device beacon (10-minute rolling epoch)
     * with ZERO fixed prefixes like "MR#" or "MariaRay". Format looks like an ordinary gadget
     * name: e.g. "Pixel-a4f9c28103e7b914c8" (6B XOR-masked IPv4:Port + 3B HMAC tag).
     */
    fun encodeStealthBluetoothBeacon(
        ip: String,
        port: Int,
        seed: String = DEFAULT_COMMUNITY_SEED,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val octets = ip.trim().split('.')
        if (octets.size != 4) return encodeBluetoothBeacon(ip, port)
        val nums = octets.mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 } }
        if (nums.size != 4) return encodeBluetoothBeacon(ip, port)

        val epoch = nowMs / 600_000L
        val plain = ByteArray(6).apply {
            for (i in 0..3) this[i] = nums[i].toByte()
            this[4] = ((port shr 8) and 0xFF).toByte()
            this[5] = (port and 0xFF).toByte()
        }
        val mask = hmacSha256(seed.toByteArray(Charsets.UTF_8), "bt-mask|$epoch".toByteArray(Charsets.UTF_8))
        val masked = ByteArray(6) { i -> (plain[i].toInt() xor mask[i].toInt()).toByte() }
        val tag = hmacSha256(seed.toByteArray(Charsets.UTF_8), "bt-tag|$epoch".toByteArray(Charsets.UTF_8) + masked)
        val combinedHex = (masked + tag.copyOf(3)).joinToString("") { "%02x".format(it) }
        val prefix = BENIGN_DEVICE_PREFIXES[((epoch.toInt() and 0x7FFFFFFF) % BENIGN_DEVICE_PREFIXES.size)]
        return "$prefix-$combinedHex"
    }

    fun decodeStealthBluetoothBeacon(
        rawInput: String,
        candidateSeeds: List<String> = listOf(DEFAULT_COMMUNITY_SEED),
        nowMs: Long = System.currentTimeMillis()
    ): ParsedMeshInvite.PeerEndpoint? {
        val hexMatches = Regex("""\b[0-9a-fA-F]{18}\b""").findAll(rawInput)
        val baseEpoch = nowMs / 600_000L
        val epochs = listOf(baseEpoch, baseEpoch - 1L, baseEpoch + 1L)

        for (m in hexMatches) {
            val bytes = runCatching {
                val s = m.value
                ByteArray(9) { idx -> s.substring(idx * 2, idx * 2 + 2).toInt(16).toByte() }
            }.getOrNull() ?: continue
            val masked = bytes.copyOfRange(0, 6)
            val actualTag = bytes.copyOfRange(6, 9)

            for (seed in candidateSeeds.distinct()) {
                val key = seed.toByteArray(Charsets.UTF_8)
                for (ep in epochs) {
                    val expectedTag = hmacSha256(key, "bt-tag|$ep".toByteArray(Charsets.UTF_8) + masked).copyOf(3)
                    if (MessageDigest.isEqual(expectedTag, actualTag)) {
                        val mask = hmacSha256(key, "bt-mask|$ep".toByteArray(Charsets.UTF_8))
                        val plain = ByteArray(6) { i -> (masked[i].toInt() xor mask[i].toInt()).toByte() }
                        val ip = (0..3).joinToString(".") { (plain[it].toInt() and 0xFF).toString() }
                        val port = ((plain[4].toInt() and 0xFF) shl 8) or (plain[5].toInt() and 0xFF)
                        if (port in 1..65535) {
                            return ParsedMeshInvite.PeerEndpoint("$ip:$port", "Stealth $ip:$port", "BT_STEALTH")
                        }
                    }
                }
            }
        }
        return null
    }

    fun stealthMdnsServiceType(
        seed: String = DEFAULT_COMMUNITY_SEED,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val epoch = nowMs / 600_000L
        val digest = hmacSha256(seed.toByteArray(Charsets.UTF_8), "mdns|$epoch".toByteArray(Charsets.UTF_8))
        val hex8 = digest.take(4).joinToString("") { "%02x".format(it) }
        return "_s$hex8._tcp."
    }

    fun encodeBluetoothBeacon(ip: String, port: Int): String = encodeStealthBluetoothBeacon(ip, port)

    fun buildBridgeInviteToken(
        bridgeId: String,
        alias: String,
        endpoint: String,
        skin: String,
        secretB64: String
    ): String {
        val json = JSONObject().apply {
            put("id", bridgeId)
            put("a", alias)
            put("ep", endpoint)
            put("sk", skin)
            put("k", secretB64)
        }.toString()
        val enc = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "st1:$enc"
    }

    fun buildRoomInviteUri(channelId: String, name: String, secretKeyB64: String, endpoint: String?): String {
        val sb = StringBuilder("mray://room?id=")
            .append(URLEncoder.encode(channelId, "UTF-8"))
            .append("&name=").append(URLEncoder.encode(name, "UTF-8"))
            .append("&key=").append(URLEncoder.encode(secretKeyB64, "UTF-8"))
        if (!endpoint.isNullOrBlank()) {
            sb.append("&ep=").append(URLEncoder.encode(endpoint, "UTF-8"))
        }
        return sb.toString()
    }

    fun buildPeerInviteUri(endpoint: String, alias: String): String =
        "mray://peer?ep=${URLEncoder.encode(endpoint, "UTF-8")}&name=${URLEncoder.encode(alias, "UTF-8")}"

    fun parsePeerOrInvite(
        rawInput: String,
        extraSeeds: List<String> = emptyList()
    ): ParsedMeshInvite? {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return null

        // 0. Signatureless Stealth Bridge Token (st1:...)
        if (trimmed.startsWith("st1:", ignoreCase = true)) {
            val payload = trimmed.substringAfter(":").trim()
            val decoded = runCatching {
                String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_PADDING), Charsets.UTF_8)
            }.getOrNull()
            if (decoded != null) {
                val j = runCatching { JSONObject(decoded) }.getOrNull()
                if (j != null) {
                    val ep = normalizeEndpoint(j.optString("ep"))
                    val k = j.optString("k")
                    if (ep != null && k.isNotBlank()) {
                        return ParsedMeshInvite.BridgeInvite(
                            bridgeId = j.optString("id").ifBlank { sha256Hex(ep.toByteArray()).take(12) },
                            alias = j.optString("a").ifBlank { "Freedom Bridge" },
                            endpoint = ep,
                            skin = j.optString("sk").ifBlank { "AUTO_ROTATE" },
                            secretB64 = k
                        )
                    }
                }
            }
        }

        // 1. HMAC Time-Rotating Stealth Beacon (e.g., Pixel-a4f9c28103e7b914c8)
        decodeStealthBluetoothBeacon(trimmed, listOf(DEFAULT_COMMUNITY_SEED) + extraSeeds)?.let { return it }

        // 2. Legacy Compact Bluetooth Device Name Beacon: MR#C0A82B01:12F0
        Regex("""MR#([0-9A-Fa-f]{8}):([0-9A-Fa-f]{1,4})""").find(trimmed)?.let { m ->
            val hexIp = m.groupValues[1]
            val port = m.groupValues[2].toIntOrNull(16) ?: return null
            val ip = (0 until 4).joinToString(".") { idx ->
                hexIp.substring(idx * 2, idx * 2 + 2).toInt(16).toString()
            }
            return ParsedMeshInvite.PeerEndpoint("$ip:$port", "BT $ip:$port", "BT_BEACON")
        }

        // 3. Legacy Plain Beacon: MR@192.168.1.5:4848
        Regex("""MR@([0-9A-Za-z.\[\]:]+):(\d{1,5})""").find(trimmed)?.let { m ->
            val host = m.groupValues[1]
            val port = m.groupValues[2].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return ParsedMeshInvite.PeerEndpoint("$host:$port", "BT $host", "BT_BEACON")
        }

        // 4. mray://room?... invite code
        if (trimmed.startsWith("mray://room", ignoreCase = true)) {
            val q = trimmed.substringAfter("?", "")
            val params = parseQuery(q)
            val id = params["id"]?.ifBlank { null } ?: return null
            val name = params["name"]?.ifBlank { null } ?: "Secure Room"
            val key = params["key"].orEmpty()
            val ep = params["ep"]?.takeIf { it.contains(":") }
            return ParsedMeshInvite.RoomInvite(id, name, key, ep)
        }

        // 5. mray://peer?ep=...
        if (trimmed.startsWith("mray://peer", ignoreCase = true)) {
            val q = trimmed.substringAfter("?", "")
            val params = parseQuery(q)
            val ep = normalizeEndpoint(params["ep"].orEmpty()) ?: return null
            val label = params["name"]?.ifBlank { null } ?: ep
            return ParsedMeshInvite.PeerEndpoint(ep, label, "MANUAL")
        }

        // 6. Raw ws://host:port or host:port or IP (default port 4848)
        val ep = normalizeEndpoint(trimmed) ?: return null
        return ParsedMeshInvite.PeerEndpoint(ep, ep, "MANUAL")
    }

    fun normalizeEndpoint(raw: String): String? {
        val s = raw.trim()
            .removePrefix("ws://")
            .removePrefix("wss://")
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore("/")
            .trim()
        if (s.isBlank()) return null
        if (s.startsWith("[") && s.contains("]")) {
            return if (s.substringAfter("]").startsWith(":")) s else "$s:4848"
        }
        val colonCount = s.count { it == ':' }
        if (colonCount == 0) {
            return "$s:4848"
        }
        if (colonCount == 1) {
            val host = s.substringBefore(":")
            val port = s.substringAfter(":").toIntOrNull()
            if (host.isNotBlank() && port != null && port in 1..65535) return "$host:$port"
        }
        if (colonCount >= 2 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' }) {
            return "[$s]:4848"
        }
        return null
    }

    fun normalizeRelayUrl(raw: String): String? {
        val trimmed = raw.trim()
            .removePrefix("nostr:")
            .removePrefix("NOSTR:")
            .trim()
            .replace(" ", "")
        if (trimmed.isBlank()) return null
        val lower = trimmed.lowercase()
        val withScheme = when {
            lower.startsWith("wss://") -> "wss://" + trimmed.substring(6)
            lower.startsWith("ws://") -> "ws://" + trimmed.substring(5)
            lower.startsWith("https://") -> "wss://" + trimmed.substring(8)
            lower.startsWith("http://") -> "ws://" + trimmed.substring(7)
            else -> {
                val hostPart = trimmed.substringBefore("/").substringBefore(":")
                val colonCount = trimmed.substringBefore("/").count { it == ':' }
                val looksLikeLocalOrIp = Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(hostPart) ||
                    hostPart.equals("localhost", ignoreCase = true) ||
                    hostPart.endsWith(".local", ignoreCase = true) ||
                    trimmed.startsWith("[") ||
                    colonCount >= 2
                if (looksLikeLocalOrIp) {
                    val ep = normalizeEndpoint(trimmed) ?: return null
                    "ws://$ep"
                } else {
                    "wss://$trimmed"
                }
            }
        }
        val scheme = withScheme.substringBefore("://")
        val rest = withScheme.substringAfter("://")
        val authority = rest.substringBefore("/")
        val path = rest.substringAfter("/", "").let {
            if (it.isBlank()) "" else "/$it"
        }
        if (authority.isBlank()) return null

        val hostCheck: String
        val normalizedAuthority: String
        if (authority.startsWith("[")) {
            val closeIdx = authority.indexOf(']')
            if (closeIdx <= 1) return null
            hostCheck = authority.substring(1, closeIdx)
            val afterBracket = authority.substring(closeIdx + 1)
            if (afterBracket.isNotBlank()) {
                if (!afterBracket.startsWith(":")) return null
                val port = afterBracket.substring(1).toIntOrNull()
                if (port == null || port !in 1..65535) return null
            }
            normalizedAuthority = authority
        } else {
            val colonCount = authority.count { it == ':' }
            if (colonCount >= 2) {
                hostCheck = authority
                normalizedAuthority = "[$authority]"
            } else if (colonCount == 1) {
                hostCheck = authority.substringBefore(":")
                val port = authority.substringAfter(":").toIntOrNull()
                if (port == null || port !in 1..65535) return null
                normalizedAuthority = authority
            } else {
                hostCheck = authority
                normalizedAuthority = authority
            }
        }

        val isIpv6 = hostCheck.contains(':') && hostCheck.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' }
        if (hostCheck.isBlank() || (!isIpv6 && !hostCheck.contains('.') && !hostCheck.equals("localhost", true))) {
            return null
        }
        return "$scheme://$normalizedAuthority$path"
    }

    /**
     * Parses Nostr QR / URI strings:
     * - ws://... or wss://... (or nostr:ws://..., nostr:wss://...)
     * - NIP-19 Bech32: nrelay1..., nprofile1..., npub1..., nevent1...
     */
    fun parseNostrQrOrUri(rawInput: String): ParsedNostrQr? {
        val cleaned = rawInput.trim().removePrefix("nostr:").removePrefix("NOSTR:").trim()
        if (cleaned.isBlank()) return null

        val lower = cleaned.lowercase()
        if (lower.startsWith("ws://") || lower.startsWith("wss://")) {
            val url = normalizeRelayUrl(cleaned) ?: return null
            return ParsedNostrQr(relays = listOf(url), hrp = "ws")
        }

        val bech = decodeBech32(cleaned)
        if (bech != null) {
            val (hrp, dataBytes) = bech
            return when (hrp) {
                "npub" -> {
                    val pub = if (dataBytes.size == 32) Secp256k1Schnorr.toHex(dataBytes) else ""
                    ParsedNostrQr(pubkeyHex = pub, hrp = hrp)
                }
                "nrelay" -> {
                    val relays = parseNip19Tlvs(dataBytes)
                        .filter { it.first == 0 }
                        .mapNotNull { normalizeRelayUrl(String(it.second, Charsets.UTF_8)) }
                        .distinct()
                    if (relays.isEmpty()) null else ParsedNostrQr(relays = relays, hrp = hrp)
                }
                "nprofile", "nevent" -> {
                    val tlvs = parseNip19Tlvs(dataBytes)
                    val pub = tlvs.firstOrNull { it.first == 0 && it.second.size == 32 }
                        ?.let { Secp256k1Schnorr.toHex(it.second) }
                        .orEmpty()
                    val relays = tlvs.filter { it.first == 1 }
                        .mapNotNull { normalizeRelayUrl(String(it.second, Charsets.UTF_8)) }
                        .distinct()
                    if (pub.isBlank() && relays.isEmpty()) null
                    else ParsedNostrQr(relays = relays, pubkeyHex = pub, hrp = hrp)
                }
                else -> null
            }
        }

        return null
    }

    private fun parseNip19Tlvs(data: ByteArray): List<Pair<Int, ByteArray>> {
        val out = mutableListOf<Pair<Int, ByteArray>>()
        var idx = 0
        while (idx + 2 <= data.size) {
            val type = data[idx].toInt() and 0xFF
            val len = data[idx + 1].toInt() and 0xFF
            idx += 2
            if (idx + len > data.size) break
            out.add(type to data.copyOfRange(idx, idx + len))
            idx += len
        }
        return out
    }

    private const val BECH32_CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"

    private fun decodeBech32(input: String): Pair<String, ByteArray>? {
        val clean = input.trim().lowercase()
        val sep = clean.lastIndexOf('1')
        if (sep < 1 || sep + 7 > clean.length) return null
        val hrp = clean.substring(0, sep)
        val dataPart = clean.substring(sep + 1)
        val values = IntArray(dataPart.length)
        for (i in dataPart.indices) {
            val idx = BECH32_CHARSET.indexOf(dataPart[i])
            if (idx < 0) return null
            values[i] = idx
        }
        // Verify Bech32 polymod checksum
        val hrpExpanded = IntArray(hrp.length * 2 + 1)
        for (i in hrp.indices) {
            hrpExpanded[i] = hrp[i].code shr 5
            hrpExpanded[i + hrp.length + 1] = hrp[i].code and 31
        }
        var chk = 1
        for (v in hrpExpanded + values) {
            val b = chk shr 25
            chk = ((chk and 0x1FFFFFF) shl 5) xor v
            val gens = intArrayOf(0x3B6A57B2, 0x26508E6D, 0x1EA119FA, 0x3D4233DD, 0x2A1462B3)
            for (k in 0..4) {
                if (((b shr k) and 1) != 0) chk = chk xor gens[k]
            }
        }
        if (chk != 1) return null

        // Convert 5-bit payload (minus 6 checksum chars) to 8-bit bytes
        val payload5 = values.copyOfRange(0, values.size - 6)
        val out = ArrayList<Byte>()
        var acc = 0
        var bits = 0
        for (v in payload5) {
            acc = (acc shl 5) or v
            bits += 5
            while (bits >= 8) {
                bits -= 8
                out.add(((acc shr bits) and 0xFF).toByte())
            }
        }
        if (bits >= 5 || ((acc shl (8 - bits)) and 0xFF) != 0) return null
        return hrp to out.toByteArray()
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun parseQuery(q: String): Map<String, String> = q.split("&")
        .mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
        }.toMap()

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
