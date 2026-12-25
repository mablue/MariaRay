package com.mariaray.app.core.mesh

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin BIP-340 Schnorr signatures over secp256k1 (Nostr NIP-01 compatible).
 * Zero external native crypto dependencies required.
 */
object Secp256k1Schnorr {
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
            val bytes = ByteArray(32)
            rng.nextBytes(bytes)
            val d = BigInteger(1, bytes)
            if (d > BigInteger.ZERO && d < N) {
                return bytes32(d)
            }
        }
    }

    fun xOnlyPublicKey(seckey32: ByteArray): ByteArray? {
        if (seckey32.size != 32) return null
        val d = BigInteger(1, seckey32)
        if (d <= BigInteger.ZERO || d >= N) return null
        val p = mul(d, G) ?: return null
        return bytes32(p.x)
    }

    /**
     * Deterministically maps a 32-byte seed into a valid secp256k1 private scalar in [1, N-1].
     */
    fun derivePrivateKey(seed32: ByteArray): ByteArray {
        val d = BigInteger(1, seed32).mod(N.subtract(BigInteger.ONE)).add(BigInteger.ONE)
        return bytes32(d)
    }

    /**
     * Symmetric x-only secp256k1 ECDH shared secret:
     * x(seckey * liftX(peerPub)) == x(peerSeckey * liftX(myPub)).
     */
    fun ecdhSharedX(seckey32: ByteArray, peerPub32: ByteArray): ByteArray? {
        if (seckey32.size != 32 || peerPub32.size != 32) return null
        val d = BigInteger(1, seckey32)
        if (d <= BigInteger.ZERO || d >= N) return null
        val peerPoint = liftX(BigInteger(1, peerPub32)) ?: return null
        val shared = mul(d, peerPoint) ?: return null
        return bytes32(shared.x)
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
            if (k.testBit(bit)) {
                res = add(res, cur)
            }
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
            else -> ByteArray(32).also { out ->
                System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
            }
        }
    }

    fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun fromHex(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return runCatching {
            ByteArray(hex.length / 2) { i ->
                hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }
}
