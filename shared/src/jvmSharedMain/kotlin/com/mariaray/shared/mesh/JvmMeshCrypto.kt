package com.mariaray.shared.mesh

import com.mariaray.shared.model.MeshEventRecord
import com.mariaray.shared.model.MeshIdentityRecord
import com.mariaray.shared.util.MultiplatformUtils
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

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
}

object JvmSecp256k1Schnorr {
    private val P = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16)
    private val N = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16)
    private val SEVEN = BigInteger.valueOf(7L)
    private val TWO = BigInteger.valueOf(2L)
    private val THREE = BigInteger.valueOf(3L)
    private val SQRT_EXP = P.add(BigInteger.ONE).shiftRight(2)
    private val G = Point(
        BigInteger("79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798", 16),
        BigInteger("483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8", 16)
    )
    private val rng = SecureRandom()

    data class Point(val x: BigInteger, val y: BigInteger)

    fun generatePrivateKey(): ByteArray {
        while (true) {
            val bytes = ByteArray(32).also { rng.nextBytes(it) }
            val d = BigInteger(1, bytes)
            if (d > BigInteger.ZERO && d < N) return bytes32(d)
        }
    }

    fun xOnlyPublicKey(seckey32: ByteArray): ByteArray? {
        if (seckey32.size != 32) return null
        val d = BigInteger(1, seckey32)
        if (d <= BigInteger.ZERO || d >= N) return null
        val p = mul(d, G) ?: return null
        return bytes32(p.x)
    }

    fun sign(msg32: ByteArray, seckey32: ByteArray): ByteArray? {
        if (msg32.size != 32 || seckey32.size != 32) return null
        val dPrime = BigInteger(1, seckey32)
        if (dPrime <= BigInteger.ZERO || dPrime >= N) return null
        val p = mul(dPrime, G) ?: return null
        val d = if (!p.y.testBit(0)) dPrime else N.subtract(dPrime)
        val pxBytes = bytes32(p.x)

        repeat(4) {
            val aux = ByteArray(32).also { rng.nextBytes(it) }
            val auxHash = taggedHash("BIP0340/aux", aux)
            val dBytes = bytes32(d)
            val t = ByteArray(32) { i -> (dBytes[i].toInt() xor auxHash[i].toInt()).toByte() }
            val rand = taggedHash("BIP0340/nonce", t + pxBytes + msg32)
            val kPrime = BigInteger(1, rand).mod(N)
            if (kPrime == BigInteger.ZERO) return@repeat

            val rPoint = mul(kPrime, G) ?: return@repeat
            val k = if (!rPoint.y.testBit(0)) kPrime else N.subtract(kPrime)
            val rxBytes = bytes32(rPoint.x)
            val e = BigInteger(1, taggedHash("BIP0340/challenge", rxBytes + pxBytes + msg32)).mod(N)
            val s = k.add(e.multiply(d)).mod(N)
            return rxBytes + bytes32(s)
        }
        return null
    }

    fun verify(pub32: ByteArray, msg32: ByteArray, sig64: ByteArray): Boolean {
        if (pub32.size != 32 || msg32.size != 32 || sig64.size != 64) return false
        val p = liftX(BigInteger(1, pub32)) ?: return false
        val rBytes = sig64.copyOfRange(0, 32)
        val r = BigInteger(1, rBytes)
        if (r >= P) return false
        val s = BigInteger(1, sig64.copyOfRange(32, 64))
        if (s >= N) return false

        val e = BigInteger(1, taggedHash("BIP0340/challenge", rBytes + pub32 + msg32)).mod(N)
        val sG = mul(s, G)
        val negEP = mul(N.subtract(e).mod(N), p)
        val rPoint = add(sG, negEP) ?: return false
        if (rPoint.y.testBit(0)) return false
        return rPoint.x == r
    }

    private fun liftX(x: BigInteger): Point? {
        if (x < BigInteger.ZERO || x >= P) return null
        val ySq = x.modPow(THREE, P).add(SEVEN).mod(P)
        val y = ySq.modPow(SQRT_EXP, P)
        if (y.modPow(TWO, P) != ySq) return null
        val evenY = if (!y.testBit(0)) y else P.subtract(y)
        return Point(x, evenY)
    }

    private fun add(p1: Point?, p2: Point?): Point? {
        if (p1 == null) return p2
        if (p2 == null) return p1
        val lambda = if (p1.x == p2.x) {
            if (p1.y != p2.y || p1.y == BigInteger.ZERO) return null
            val num = THREE.multiply(p1.x.multiply(p1.x)).mod(P)
            val den = TWO.multiply(p1.y).mod(P)
            num.multiply(den.modInverse(P)).mod(P)
        } else {
            val num = p2.y.subtract(p1.y).mod(P)
            val den = p2.x.subtract(p1.x).mod(P)
            num.multiply(den.modInverse(P)).mod(P)
        }
        val x3 = lambda.multiply(lambda).subtract(p1.x).subtract(p2.x).mod(P)
        val y3 = lambda.multiply(p1.x.subtract(x3)).subtract(p1.y).mod(P)
        return Point(x3, y3)
    }

    private fun mul(scalar: BigInteger, base: Point): Point? {
        val k = scalar.mod(N)
        if (k == BigInteger.ZERO) return null
        var res: Point? = null
        var cur: Point? = base
        for (bit in 0 until k.bitLength()) {
            if (k.testBit(bit)) res = add(res, cur)
            cur = add(cur, cur)
        }
        return res
    }

    private fun taggedHash(tag: String, msg: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val tagHash = md.digest(tag.toByteArray(Charsets.UTF_8))
        md.reset()
        md.update(tagHash)
        md.update(tagHash)
        md.update(msg)
        return md.digest()
    }

    private fun bytes32(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        return when {
            raw.size == 32 -> raw
            raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
            else -> ByteArray(32).also { out -> System.arraycopy(raw, 0, out, 32 - raw.size, raw.size) }
        }
    }
}

object JvmMeshCrypto {
    private val rng = SecureRandom()
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    fun generateIdentity(defaultAlias: String? = null): MeshIdentityRecord {
        val privBytes = JvmSecp256k1Schnorr.generatePrivateKey()
        val pubBytes = JvmSecp256k1Schnorr.xOnlyPublicKey(privBytes) ?: error("Key generation failed")
        val pubHex = MultiplatformUtils.toHex(pubBytes)
        val resolvedAlias = defaultAlias?.trim()?.take(24)?.ifBlank { null }
            ?: "Anon-${pubHex.take(4)}"
        return MeshIdentityRecord(
            alias = resolvedAlias,
            privateKeyB64 = MultiplatformUtils.encodeBase64(privBytes),
            publicKeyB64 = MultiplatformUtils.encodeBase64(pubBytes),
            pubIdHex = pubHex
        )
    }

    fun generateRoomSecret(): String {
        val bytes = ByteArray(32).also { rng.nextBytes(it) }
        return MultiplatformUtils.encodeBase64(bytes, urlSafe = true)
    }

    fun generateRoomId(): String {
        val bytes = ByteArray(8).also { rng.nextBytes(it) }
        return "grp-" + MultiplatformUtils.toHex(bytes)
    }

    fun encryptText(plaintext: String, secretKeyB64: String): String {
        val keyBytes = MessageDigest.getInstance("SHA-256").digest(secretKeyB64.toByteArray(Charsets.UTF_8))
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return "enc1:${MultiplatformUtils.encodeBase64(iv)}:${MultiplatformUtils.encodeBase64(ct)}"
    }

    fun decryptText(payload: String, secretKeyB64: String): String? {
        if (!payload.startsWith("enc1:") || secretKeyB64.isBlank()) return null
        val parts = payload.split(':', limit = 3)
        if (parts.size != 3) return null
        return runCatching {
            val keyBytes = MessageDigest.getInstance("SHA-256").digest(secretKeyB64.toByteArray(Charsets.UTF_8))
            val iv = MultiplatformUtils.decodeBase64ToBytes(parts[1]) ?: return null
            val ct = MultiplatformUtils.decodeBase64ToBytes(parts[2]) ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    fun createSignedEvent(
        identity: MeshIdentityRecord,
        channelId: String,
        kind: Int,
        content: String,
        isEncrypted: Boolean = false,
        proxyUri: String = ""
    ): Pair<MeshEventRecord, String> {
        val createdAt = System.currentTimeMillis() / 1000L
        val effectiveKind = if (!isEncrypted && (kind == 42 || kind == 43)) 1 else kind
        val tags = buildJsonArray {
            add(buildJsonArray { add(JsonPrimitive("c")); add(JsonPrimitive(channelId)) })
            if (!isEncrypted) {
                add(buildJsonArray { add(JsonPrimitive("t")); add(JsonPrimitive("mariaray-mesh")) })
                add(buildJsonArray { add(JsonPrimitive("t")); add(JsonPrimitive("mariaray-$channelId")) })
            }
            add(buildJsonArray { add(JsonPrimitive("alias")); add(JsonPrimitive(identity.alias.take(24))) })
            if (isEncrypted) add(buildJsonArray { add(JsonPrimitive("enc")); add(JsonPrimitive("aes-256-gcm")) })
            if (proxyUri.isNotBlank()) add(buildJsonArray { add(JsonPrimitive("proxy")); add(JsonPrimitive(proxyUri)) })
        }
        val canonical = "[0,${nip01JsonString(identity.pubIdHex)},$createdAt,$effectiveKind,${tags},${nip01JsonString(content)}]"
        val idBytes = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        val id = MultiplatformUtils.toHex(idBytes)

        val privBytes = MultiplatformUtils.decodeBase64ToBytes(identity.privateKeyB64)
            ?: error("Invalid identity private key")
        val sigBytes = JvmSecp256k1Schnorr.sign(idBytes, privBytes) ?: error("Schnorr signing failed")
        val sigHex = MultiplatformUtils.toHex(sigBytes)

        val eventObj = buildJsonObject {
            put("id", id)
            put("pubkey", identity.pubIdHex)
            put("created_at", createdAt)
            put("kind", effectiveKind)
            put("tags", tags)
            put("content", content)
            put("sig", sigHex)
        }
        val rec = MeshEventRecord(
            eventId = id,
            channelId = channelId,
            authorId = identity.pubIdHex,
            authorName = identity.alias.take(24),
            kind = effectiveKind,
            content = content,
            proxyUri = proxyUri,
            createdAt = createdAt,
            isMine = true,
            isEncrypted = isEncrypted
        )
        return rec to eventObj.toString()
    }

    fun verifyAndDecodeEvent(rawJson: String, myPubHex: String): MeshEventRecord? = runCatching {
        val obj = jsonParser.parseToJsonElement(rawJson).jsonObject
        val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val pubHex = obj["pubkey"]?.jsonPrimitive?.contentOrNull ?: return null
        val createdAt = obj["created_at"]?.jsonPrimitive?.longOrNull ?: return null
        val kind = obj["kind"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return null
        val tags = obj["tags"]?.jsonArray ?: JsonArray(emptyList())
        val content = obj["content"]?.jsonPrimitive?.contentOrNull ?: ""
        val sigHex = obj["sig"]?.jsonPrimitive?.contentOrNull ?: return null

        val canonical = "[0,${nip01JsonString(pubHex)},$createdAt,$kind,$tags,${nip01JsonString(content)}]"
        val expectedId = MultiplatformUtils.toHex(
            MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        )
        if (!expectedId.equals(id, ignoreCase = true)) return null

        val pubBytes = MultiplatformUtils.fromHex(pubHex) ?: return null
        val idBytes = MultiplatformUtils.fromHex(id) ?: return null
        val sigBytes = MultiplatformUtils.fromHex(sigHex) ?: return null
        if (!JvmSecp256k1Schnorr.verify(pubBytes, idBytes, sigBytes)) return null

        var channelId = "iran-survive"
        var alias = "Anon-${pubHex.take(4)}"
        var isEnc = false
        var proxyUri = ""
        for (tag in tags) {
            val arr = tag.jsonArray
            if (arr.size < 2) continue
            val k = arr[0].jsonPrimitive.contentOrNull.orEmpty()
            val v = arr[1].jsonPrimitive.contentOrNull.orEmpty()
            when (k) {
                "c" -> channelId = v.ifBlank { channelId }
                "alias" -> alias = v.ifBlank { alias }
                "enc" -> isEnc = true
                "proxy" -> proxyUri = v
            }
        }
        MeshEventRecord(
            eventId = id,
            channelId = channelId,
            authorId = pubHex,
            authorName = alias,
            kind = kind,
            content = content,
            proxyUri = proxyUri,
            createdAt = createdAt,
            isMine = pubHex.equals(myPubHex, ignoreCase = true),
            isEncrypted = isEnc
        )
    }.getOrNull()

    fun buildRoomInviteUri(channelId: String, name: String, secretKeyB64: String, peerEndpoint: String? = null): String {
        val sb = StringBuilder("mray://room?c=").append(MultiplatformUtils.urlEncode(channelId))
            .append("&n=").append(MultiplatformUtils.urlEncode(name))
            .append("&k=").append(MultiplatformUtils.urlEncode(secretKeyB64))
        if (!peerEndpoint.isNullOrBlank()) {
            sb.append("&p=").append(MultiplatformUtils.urlEncode(peerEndpoint))
        }
        return sb.toString()
    }

    fun parseInviteOrPeer(raw: String): ParsedMeshInvite? {
        val t = raw.trim()
        if (t.isBlank()) return null
        if (t.startsWith("mray://room", ignoreCase = true)) {
            val q = t.substringAfter("?", "")
            val params = q.split('&').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else part.substring(0, i) to MultiplatformUtils.urlDecode(part.substring(i + 1))
            }.toMap()
            val c = params["c"].orEmpty().trim()
            val n = params["n"].orEmpty().trim().ifBlank { "Private Room" }
            val k = params["k"].orEmpty().trim()
            val p = params["p"]?.trim()?.takeIf { it.isNotBlank() }
            if (c.isNotBlank() && k.isNotBlank()) return ParsedMeshInvite.RoomInvite(c, n, k, p)
        }
        if (t.startsWith("ws://", ignoreCase = true) || t.startsWith("wss://", ignoreCase = true)) {
            return ParsedMeshInvite.PeerEndpoint(t, t.substringAfter("://").substringBefore('/'), "Relay")
        }
        if (Regex("""^(\d{1,3}\.){3}\d{1,3}:\d{1,5}$""").matches(t) || Regex("""^\[[0-9a-fA-F:]+]:\d{1,5}$""").matches(t)) {
            return ParsedMeshInvite.PeerEndpoint("ws://$t", t, "Manual IP")
        }
        return null
    }

    private fun nip01JsonString(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }
}
