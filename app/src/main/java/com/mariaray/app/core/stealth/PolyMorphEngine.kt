package com.mariaray.app.core.stealth

import android.util.Base64
import com.mariaray.app.data.model.ChameleonSkin
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

enum class LogicalOpcode(val logicalId: Int) {
    DATA(0),
    OPEN_STREAM(1),
    CLOSE_STREAM(2),
    PADDING(3),
    NOSTR_EVENT(4),
    HEARTBEAT(5),
    REKEY(6)
}

data class SessionGrammar(
    val dnaId: String,
    val skin: ChameleonSkin,
    val sessionNonce: ByteArray,
    val encKey: ByteArray,
    val maskKey: ByteArray,
    val decoySni: String,
    val opcodeEncode: IntArray,
    val opcodeDecode: IntArray,
    val minPad: Int,
    val maxPad: Int
)

data class PolyMorphFrame(
    val opcode: LogicalOpcode,
    val streamId: Int,
    val seq: Int,
    val payload: ByteArray
)

object PolyMorphEngine {
    private val rng = SecureRandom()

    private val DECOY_SNIS = listOf(
        "cdn.jsdelivr.net",
        "ajax.googleapis.com",
        "static.cloudflareinsights.com",
        "fonts.gstatic.com",
        "res.cloudinary.com",
        "dl.google.com",
        "api.github.com",
        "edge.cloudfront.net"
    )

    private val DECOY_PATHS = listOf(
        "/v2/telemetry/events",
        "/api/metrics/batch",
        "/assets/chunk/manifest",
        "/beacon/perf/report"
    )

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { rng.nextBytes(it) }

    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prkMac = Mac.getInstance("HmacSHA256")
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        prkMac.init(SecretKeySpec(actualSalt, "HmacSHA256"))
        val prk = prkMac.doFinal(ikm)

        val out = ByteArrayOutputStream()
        var prev = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(prev)
            mac.update(info)
            mac.update(counter.toByte())
            prev = mac.doFinal()
            out.write(prev)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    fun deriveGrammar(
        sharedSecretB64: String,
        sessionNonce: ByteArray,
        requestedSkin: ChameleonSkin
    ): SessionGrammar {
        val secretBytes = runCatching {
            Base64.decode(sharedSecretB64, Base64.URL_SAFE or Base64.NO_WRAP)
        }.getOrElse { sharedSecretB64.toByteArray(Charsets.UTF_8) }
        val ikm = MessageDigest.getInstance("SHA-256").digest(secretBytes)
        val material = hkdfSha256(
            ikm = ikm,
            salt = sessionNonce,
            info = "mariaray-polymorph-v1".toByteArray(Charsets.UTF_8),
            length = 96
        )
        val encKey = material.copyOfRange(0, 32)
        val maskKey = material.copyOfRange(32, 64)

        // Deterministic Fisher-Yates permutation of 4-bit opcodes 0..15 from HKDF bytes
        val encode = IntArray(16) { it }
        var idx = 64
        for (i in 15 downTo 1) {
            val b = material[idx++ % material.size].toInt() and 0xFF
            val j = b % (i + 1)
            val tmp = encode[i]
            encode[i] = encode[j]
            encode[j] = tmp
        }
        val decode = IntArray(16)
        for (logical in 0 until 16) decode[encode[logical]] = logical

        val skin = if (requestedSkin == ChameleonSkin.AUTO_ROTATE) {
            val concrete = ChameleonSkin.concreteSkins()
            val pick = (material[80].toInt() and 0xFF) % concrete.size
            concrete[pick]
        } else {
            requestedSkin
        }

        val sniPick = (material[81].toInt() and 0xFF) % DECOY_SNIS.size
        val minPad = (material[82].toInt() and 0x0F)
        val maxPad = minPad + 12 + (material[83].toInt() and 0x1F)
        val dnaHash = MessageDigest.getInstance("SHA-256").digest(material)
            .take(4).joinToString("") { "%02x".format(it) }

        return SessionGrammar(
            dnaId = dnaHash,
            skin = skin,
            sessionNonce = sessionNonce.copyOf(),
            encKey = encKey,
            maskKey = maskKey,
            decoySni = DECOY_SNIS[sniPick],
            opcodeEncode = encode,
            opcodeDecode = decode,
            minPad = minPad,
            maxPad = maxPad
        )
    }

    private fun lengthMask(maskKey: ByteArray, iv: ByteArray, seq: Int): Int {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(maskKey, "HmacSHA256"))
        mac.update(iv)
        mac.update(ByteBuffer.allocate(4).putInt(seq).array())
        val d = mac.doFinal()
        return ((d[0].toInt() and 0xFF) shl 8) or (d[1].toInt() and 0xFF)
    }

    fun sealFrame(grammar: SessionGrammar, frame: PolyMorphFrame): ByteArray {
        val padLen = if (frame.opcode == LogicalOpcode.PADDING) {
            grammar.maxPad + 16
        } else {
            grammar.minPad + rng.nextInt((grammar.maxPad - grammar.minPad).coerceAtLeast(1) + 1)
        }
        val pad = randomBytes(padLen)
        val plain = ByteBuffer.allocate(9 + frame.payload.size + pad.size).apply {
            put((grammar.opcodeEncode[frame.opcode.logicalId] and 0xFF).toByte())
            putShort((frame.streamId and 0xFFFF).toShort())
            putInt(frame.seq)
            putShort((frame.payload.size and 0xFFFF).toShort())
            put(frame.payload)
            put(pad)
        }.array()

        val iv = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(grammar.encKey, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plain)
        return ByteBuffer.allocate(12 + ct.size).apply {
            put(iv)
            put(ct)
        }.array()
    }

    fun openFrame(grammar: SessionGrammar, sealed: ByteArray): PolyMorphFrame? {
        if (sealed.size < 12 + 16 + 9) return null
        return runCatching {
            val iv = sealed.copyOfRange(0, 12)
            val ct = sealed.copyOfRange(12, sealed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(grammar.encKey, "AES"), GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(ct)
            val buf = ByteBuffer.wrap(plain)
            val wireOp = buf.get().toInt() and 0x0F
            val logicalId = grammar.opcodeDecode[wireOp]
            val opcode = LogicalOpcode.entries.firstOrNull { it.logicalId == logicalId } ?: return null
            val streamId = buf.short.toInt() and 0xFFFF
            val seq = buf.int
            val pLen = buf.short.toInt() and 0xFFFF
            if (pLen < 0 || pLen > buf.remaining()) return null
            val payload = ByteArray(pLen)
            buf.get(payload)
            PolyMorphFrame(opcode, streamId, seq, payload)
        }.getOrNull()
    }

    // --- 5 Chameleon Wire Framing Implementations ---

    private fun quicDcidTag(sharedSecretB64: String, firstByte: Byte, nonce16: ByteArray): ByteArray {
        val secretBytes = runCatching {
            Base64.decode(sharedSecretB64, Base64.URL_SAFE or Base64.NO_WRAP)
        }.getOrElse { sharedSecretB64.toByteArray(Charsets.UTF_8) }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(secretBytes), "HmacSHA256"))
        mac.update(firstByte)
        mac.update(nonce16)
        return mac.doFinal().copyOf(8)
    }

    fun writeClientPrologue(out: OutputStream, grammar: SessionGrammar, sharedSecretB64: String = "") {
        val nonce = grammar.sessionNonce
        when (grammar.skin) {
            ChameleonSkin.PURE_NOISE, ChameleonSkin.AUTO_ROTATE -> {
                // Pure noise: 16 random-looking nonce bytes, zero fixed prefix
                out.write(nonce)
                out.flush()
            }
            ChameleonSkin.TLS13_MIMIC -> {
                // Authentic-looking TLS ClientHello embedding sessionNonce in the 32B Random field
                val hello = buildDecoyTlsClientHello(grammar.decoySni, nonce)
                out.write(hello)
                out.flush()
            }
            ChameleonSkin.HTTP2_UPLOAD -> {
                val path = DECOY_PATHS[rng.nextInt(DECOY_PATHS.size)]
                val token = Base64.encodeToString(nonce, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                val req = buildString {
                    append("POST $path?t=$token HTTP/1.1\r\n")
                    append("Host: ${grammar.decoySni}\r\n")
                    append("User-Agent: Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36\r\n")
                    append("Content-Type: application/octet-stream\r\n")
                    append("Transfer-Encoding: chunked\r\n\r\n")
                }
                out.write(req.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            ChameleonSkin.QUIC_SHORT -> {
                // Initial disguised QUIC short-header transport: 1B flags + 8B HMAC DCID + 16B nonce
                val first = (0x40 or rng.nextInt(0x20)).toByte()
                val dcid = quicDcidTag(sharedSecretB64, first, nonce)
                val pkt = ByteBuffer.allocate(1 + 8 + nonce.size).apply {
                    put(first)
                    put(dcid)
                    put(nonce)
                }.array()
                out.write(pkt)
                out.flush()
            }
            ChameleonSkin.DNS_COVERT -> {
                // Valid DNS Query wrapping sessionNonce in QNAME label
                val dnsQuery = buildDnsCovertPacket(txId = rng.nextInt(65535), payload = nonce, isResponse = false)
                writeUint16(out, dnsQuery.size)
                out.write(dnsQuery)
                out.flush()
            }
        }
    }

    fun readServerPrologue(
        input: BufferedInputStream,
        sharedSecretB64: String
    ): SessionGrammar? {
        input.mark(4096)
        val peek = ByteArray(25)
        var read = 0
        while (read < 16) {
            val r = input.read(peek, read, peek.size - read)
            if (r <= 0) break
            read += r
        }
        if (read < 12) return null
        input.reset()

        return when {
            // TLS ClientHello (0x16 0x03)
            peek[0] == 0x16.toByte() && peek[1] == 0x03.toByte() -> {
                val recHdr = readExact(input, 5)
                val len = ((recHdr[3].toInt() and 0xFF) shl 8) or (recHdr[4].toInt() and 0xFF)
                if (len !in 44..4096) return null
                val body = readExact(input, len)
                if (body.size < 38 || body[0] != 0x01.toByte()) return null
                val nonce = body.copyOfRange(6, 22)
                deriveGrammar(sharedSecretB64, nonce, ChameleonSkin.TLS13_MIMIC)
            }
            // HTTP Upload POST/GET
            String(peek, 0, minOf(5, read), Charsets.US_ASCII).let { it.startsWith("POST ") || it.startsWith("GET ") } -> {
                val headers = readHttpBlock(input) ?: return null
                val firstLine = headers.lineSequence().firstOrNull().orEmpty()
                val token = firstLine.substringAfter("?t=", "").substringBefore(" ").trim()
                val nonce = runCatching {
                    Base64.decode(token, Base64.URL_SAFE or Base64.NO_PADDING)
                }.getOrNull()?.takeIf { it.size == 16 } ?: return null
                deriveGrammar(sharedSecretB64, nonce, ChameleonSkin.HTTP2_UPLOAD)
            }
            // QUIC Short-Header (1B 0x40..0x7F + 8B HMAC DCID + 16B nonce)
            (peek[0].toInt() and 0xC0) == 0x40 && read >= 25 -> {
                val nonceTry = peek.copyOfRange(9, 25)
                val expectedDcid = quicDcidTag(sharedSecretB64, peek[0], nonceTry)
                val actualDcid = peek.copyOfRange(1, 9)
                if (MessageDigest.isEqual(expectedDcid, actualDcid)) {
                    readExact(input, 25)
                    deriveGrammar(sharedSecretB64, nonceTry, ChameleonSkin.QUIC_SHORT)
                } else {
                    val nonce = readExact(input, 16)
                    deriveGrammar(sharedSecretB64, nonce, ChameleonSkin.PURE_NOISE)
                }
            }
            // DNS length-prefixed covert packet: [0..1]=len, [2..3]=TXID, [4..5]=flags(0x01,0x00), [6..7]=QDCOUNT(0x00,0x01), [8..9]=ANCOUNT(0x00,0x00)
            else -> {
                val b0 = peek[0].toInt() and 0xFF
                val b1 = peek[1].toInt() and 0xFF
                val dnsLen = (b0 shl 8) or b1
                if (dnsLen in 24..512 && read >= 14 &&
                    peek[4] == 0x01.toByte() && peek[5] == 0x00.toByte() &&
                    peek[6] == 0x00.toByte() && peek[7] == 0x01.toByte() &&
                    peek[8] == 0x00.toByte() && peek[9] == 0x00.toByte()
                ) {
                    val lenBytes = readExact(input, 2)
                    val pkt = readExact(input, ((lenBytes[0].toInt() and 0xFF) shl 8) or (lenBytes[1].toInt() and 0xFF))
                    val nonce = extractDnsCovertPayload(pkt) ?: return null
                    if (nonce.size == 16) {
                        return deriveGrammar(sharedSecretB64, nonce, ChameleonSkin.DNS_COVERT)
                    }
                }
                val nonce = readExact(input, 16)
                deriveGrammar(sharedSecretB64, nonce, ChameleonSkin.PURE_NOISE)
            }
        }
    }

    fun writeServerPrologue(out: OutputStream, grammar: SessionGrammar) {
        when (grammar.skin) {
            ChameleonSkin.TLS13_MIMIC -> {
                // ServerHello + ChangeCipherSpec decoy
                val serverRandom = randomBytes(32)
                val sh = ByteBuffer.allocate(5 + 44 + 6).apply {
                    put(0x16.toByte()); put(0x03.toByte()); put(0x03.toByte()); putShort(44)
                    put(0x02.toByte()); put(0x00.toByte()); putShort(40)
                    put(0x03.toByte()); put(0x03.toByte())
                    put(serverRandom)
                    put(0x00.toByte()) // session_id_len
                    put(0x13.toByte()); put(0x01.toByte()) // TLS_AES_128_GCM_SHA256
                    put(0x00.toByte()) // compression
                    putShort(0) // extensions
                    // ChangeCipherSpec
                    put(0x14.toByte()); put(0x03.toByte()); put(0x03.toByte()); putShort(1); put(0x01.toByte())
                }.array()
                out.write(sh)
                out.flush()
            }
            ChameleonSkin.HTTP2_UPLOAD -> {
                val resp = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: application/octet-stream\r\n")
                    append("Cache-Control: no-store\r\n")
                    append("Transfer-Encoding: chunked\r\n\r\n")
                }
                out.write(resp.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            else -> {
                // PURE_NOISE, QUIC_SHORT, DNS_COVERT send no plaintext server banner
            }
        }
    }

    fun readClientHandshakeAck(input: BufferedInputStream, grammar: SessionGrammar): Boolean {
        return when (grammar.skin) {
            ChameleonSkin.TLS13_MIMIC -> runCatching {
                while (true) {
                    val hdr = readExact(input, 5)
                    val type = hdr[0].toInt() and 0xFF
                    val len = ((hdr[3].toInt() and 0xFF) shl 8) or (hdr[4].toInt() and 0xFF)
                    if (len > 16384) return false
                    readExact(input, len)
                    if (type == 0x14) return true // ChangeCipherSpec finishes handshake decoy
                }
                false
            }.getOrDefault(false)
            ChameleonSkin.HTTP2_UPLOAD -> readHttpBlock(input)?.contains("200") == true
            else -> true
        }
    }

    fun writeWireFrame(out: OutputStream, grammar: SessionGrammar, frame: PolyMorphFrame) {
        val sealed = sealFrame(grammar, frame)
        val iv = sealed.copyOfRange(0, 12)
        val mask = lengthMask(grammar.maskKey, iv, frame.seq)

        when (grammar.skin) {
            ChameleonSkin.PURE_NOISE, ChameleonSkin.AUTO_ROTATE -> {
                val maskedLen = sealed.size xor mask
                val pkt = ByteBuffer.allocate(12 + 2 + (sealed.size - 12)).apply {
                    put(iv)
                    putShort((maskedLen and 0xFFFF).toShort())
                    put(sealed, 12, sealed.size - 12)
                }.array()
                out.write(pkt)
            }
            ChameleonSkin.TLS13_MIMIC -> {
                val pkt = ByteBuffer.allocate(5 + sealed.size).apply {
                    put(0x17.toByte()); put(0x03.toByte()); put(0x03.toByte())
                    putShort(sealed.size.toShort())
                    put(sealed)
                }.array()
                out.write(pkt)
            }
            ChameleonSkin.HTTP2_UPLOAD -> {
                val hex = sealed.size.toString(16)
                out.write("$hex\r\n".toByteArray(Charsets.US_ASCII))
                out.write(sealed)
                out.write("\r\n".toByteArray(Charsets.US_ASCII))
            }
            ChameleonSkin.QUIC_SHORT -> {
                val pkt = wrapQuicShortDatagram(grammar, frame.seq, sealed)
                writeUint16(out, pkt.size)
                out.write(pkt)
            }
            ChameleonSkin.DNS_COVERT -> {
                val dns = buildDnsCovertPacket(frame.seq and 0xFFFF, sealed, isResponse = false)
                writeUint16(out, dns.size)
                out.write(dns)
            }
        }
        out.flush()
    }

    fun readWireFrame(input: BufferedInputStream, grammar: SessionGrammar, expectedSeq: Int): PolyMorphFrame? {
        val sealed = when (grammar.skin) {
            ChameleonSkin.PURE_NOISE, ChameleonSkin.AUTO_ROTATE -> {
                val iv = readExactOrNull(input, 12) ?: return null
                val maskedBytes = readExactOrNull(input, 2) ?: return null
                val maskedLen = ((maskedBytes[0].toInt() and 0xFF) shl 8) or (maskedBytes[1].toInt() and 0xFF)
                val mask = lengthMask(grammar.maskKey, iv, expectedSeq)
                val totalLen = maskedLen xor mask
                if (totalLen !in 37..65535) return null
                val rest = readExactOrNull(input, totalLen - 12) ?: return null
                iv + rest
            }
            ChameleonSkin.TLS13_MIMIC -> {
                val hdr = readExactOrNull(input, 5) ?: return null
                val len = ((hdr[3].toInt() and 0xFF) shl 8) or (hdr[4].toInt() and 0xFF)
                if (len !in 37..65535) return null
                readExactOrNull(input, len) ?: return null
            }
            ChameleonSkin.HTTP2_UPLOAD -> {
                val line = readAsciiLine(input) ?: return null
                val len = line.trim().toIntOrNull(16) ?: return null
                if (len == 0) return null
                if (len !in 37..65535) return null
                val data = readExactOrNull(input, len) ?: return null
                readAsciiLine(input) // consume trailing CRLF
                data
            }
            ChameleonSkin.QUIC_SHORT -> {
                val len = readUint16OrNull(input) ?: return null
                if (len !in 46..65535) return null
                val pkt = readExactOrNull(input, len) ?: return null
                unwrapQuicShortDatagram(pkt) ?: return null
            }
            ChameleonSkin.DNS_COVERT -> {
                val len = readUint16OrNull(input) ?: return null
                if (len !in 24..65535) return null
                val dns = readExactOrNull(input, len) ?: return null
                extractDnsCovertPayload(dns) ?: return null
            }
        }
        return openFrame(grammar, sealed)
    }

    fun wrapQuicShortDatagram(grammar: SessionGrammar, seq: Int, sealed: ByteArray): ByteArray {
        val dcid = grammar.maskKey.copyOf(8)
        val first = (0x40 or ((seq * 7 + (grammar.encKey[0].toInt() and 0xFF)) and 0x1F)).toByte()
        return ByteBuffer.allocate(1 + 8 + sealed.size).apply {
            put(first)
            put(dcid)
            put(sealed)
        }.array()
    }

    fun unwrapQuicShortDatagram(pkt: ByteArray): ByteArray? {
        if (pkt.size < 1 + 8 + 37) return null
        if ((pkt[0].toInt() and 0xC0) != 0x40) return null
        return pkt.copyOfRange(9, pkt.size)
    }

    fun buildDnsCovertPacket(txId: Int, payload: ByteArray, isResponse: Boolean): ByteArray {
        // Encode binary payload into <=60-char Base64Url DNS labels under .cdn-edge.internal
        val encoded = Base64.encodeToString(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val labels = encoded.chunked(58)
        val out = ByteArrayOutputStream()
        // DNS Header (12 bytes)
        out.write((txId shr 8) and 0xFF); out.write(txId and 0xFF)
        if (isResponse) {
            out.write(0x81); out.write(0x80) // standard response, no error
        } else {
            out.write(0x01); out.write(0x00) // standard recursive query
        }
        out.write(0x00); out.write(0x01) // QDCOUNT = 1
        out.write(0x00); out.write(0x00) // ANCOUNT = 0 (payload lives in labels cleanly)
        out.write(0x00); out.write(0x00) // NSCOUNT = 0
        out.write(0x00); out.write(0x00) // ARCOUNT = 0
        for (lbl in labels) {
            val lb = lbl.toByteArray(Charsets.US_ASCII)
            out.write(lb.size)
            out.write(lb)
        }
        for (suffix in listOf("cdn-edge", "internal")) {
            val sb = suffix.toByteArray(Charsets.US_ASCII)
            out.write(sb.size)
            out.write(sb)
        }
        out.write(0x00) // Root label terminator
        out.write(0x00); out.write(16) // QTYPE = TXT (16)
        out.write(0x00); out.write(1)  // QCLASS = IN (1)
        return out.toByteArray()
    }

    fun extractDnsCovertPayload(pkt: ByteArray): ByteArray? {
        if (pkt.size < 20) return null
        var pos = 12
        val labels = mutableListOf<String>()
        while (pos < pkt.size) {
            val len = pkt[pos++].toInt() and 0xFF
            if (len == 0) break
            if (len > 63 || pos + len > pkt.size) return null
            labels.add(String(pkt, pos, len, Charsets.US_ASCII))
            pos += len
        }
        if (labels.size < 3) return null
        val joined = labels.dropLast(2).joinToString("")
        return runCatching { Base64.decode(joined, Base64.URL_SAFE or Base64.NO_PADDING) }.getOrNull()
    }

    private fun buildDecoyTlsClientHello(sni: String, nonce16: ByteArray): ByteArray {
        val random32 = ByteBuffer.allocate(32).apply {
            put(nonce16.copyOf(16))
            put(randomBytes(16))
        }.array()
        val sniBytes = sni.toByteArray(Charsets.UTF_8)
        val sniExtLen = 5 + sniBytes.size
        val extBlock = ByteBuffer.allocate(4 + sniExtLen).apply {
            putShort(0x0000) // server_name extension
            putShort(sniExtLen.toShort())
            putShort((sniExtLen - 2).toShort())
            put(0x00) // host_name
            putShort(sniBytes.size.toShort())
            put(sniBytes)
        }.array()

        val body = ByteBuffer.allocate(2 + 32 + 1 + 2 + 4 + 2 + 2 + extBlock.size).apply {
            put(0x03); put(0x03) // TLS 1.2 legacy
            put(random32)
            put(0x00) // session id len = 0
            putShort(4) // cipher suites len
            putShort(0x1301); putShort(0x1302)
            put(0x01); put(0x00) // compression: null
            putShort(extBlock.size.toShort())
            put(extBlock)
        }.array()

        return ByteBuffer.allocate(5 + 4 + body.size).apply {
            put(0x16); put(0x03); put(0x01)
            putShort((4 + body.size).toShort())
            put(0x01) // ClientHello
            put(((body.size shr 16) and 0xFF).toByte())
            put(((body.size shr 8) and 0xFF).toByte())
            put((body.size and 0xFF).toByte())
            put(body)
        }.array()
    }

    private fun readHttpBlock(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var matches = 0
        while (buf.size() < 8192) {
            val b = input.read()
            if (b == -1) return null
            buf.write(b)
            matches = when {
                (matches == 0 || matches == 2) && b == '\r'.code -> matches + 1
                (matches == 1 || matches == 3) && b == '\n'.code -> matches + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matches == 4) return buf.toString("UTF-8")
        }
        return null
    }

    private fun readAsciiLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (buf.size() < 256) {
            val b = input.read()
            if (b == -1) return null
            if (b == '\n'.code) {
                return buf.toString("ASCII").trimEnd('\r')
            }
            buf.write(b)
        }
        return null
    }

    private fun writeUint16(out: OutputStream, value: Int) {
        out.write((value shr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun readUint16OrNull(input: InputStream): Int? {
        val hi = input.read()
        val lo = input.read()
        if (hi == -1 || lo == -1) return null
        return (hi shl 8) or lo
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val r = input.read(buf, off, count - off)
            if (r == -1) throw EOFException("Unexpected EOF")
            off += r
        }
        return buf
    }

    private fun readExactOrNull(input: InputStream, count: Int): ByteArray? =
        runCatching { readExact(input, count) }.getOrNull()
}
