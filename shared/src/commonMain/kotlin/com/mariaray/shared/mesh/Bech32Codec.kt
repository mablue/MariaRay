package com.mariaray.shared.mesh

import com.mariaray.shared.util.MultiplatformUtils

data class ParsedNostrQr(
    val relays: List<String> = emptyList(),
    val pubkeyHex: String = "",
    val hrp: String = ""
)

object Bech32Codec {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"

    fun encode(hrp: String, data5: IntArray): String {
        val checksum = createChecksum(hrp, data5)
        val combined = data5 + checksum
        return buildString(hrp.length + 1 + combined.size) {
            append(hrp)
            append('1')
            for (v in combined) append(CHARSET[v])
        }
    }

    fun decode(bech: String): Pair<String, ByteArray>? {
        val s = bech.trim().lowercase()
        val sep = s.lastIndexOf('1')
        if (sep < 1 || sep + 7 > s.length) return null
        val hrp = s.substring(0, sep)
        val dataPart = s.substring(sep + 1)
        val vals = IntArray(dataPart.length)
        for (i in dataPart.indices) {
            val idx = CHARSET.indexOf(dataPart[i])
            if (idx < 0) return null
            vals[i] = idx
        }
        if (!verifyChecksum(hrp, vals)) return null
        val payload5 = vals.copyOfRange(0, vals.size - 6)
        val bytes = convertBits(payload5, 5, 8, false) ?: return null
        return hrp to bytes
    }

    fun encodeNpub(pubHex: String): String {
        val bytes = MultiplatformUtils.fromHex(pubHex) ?: return ""
        if (bytes.size != 32) return ""
        val words = convertBits(IntArray(bytes.size) { bytes[it].toInt() and 0xFF }, 8, 5, true) ?: return ""
        return encode("npub", IntArray(words.size) { words[it].toInt() and 0xFF })
    }

    fun parseNostrQrOrUri(raw: String): ParsedNostrQr? {
        val t = raw.trim()
        if (t.isBlank()) return null
        val clean = t.removePrefix("nostr:").removePrefix("NOSTR:").trim()
        val low = clean.lowercase()
        if (low.startsWith("ws://") || low.startsWith("wss://")) {
            return ParsedNostrQr(relays = listOf(clean), hrp = "ws")
        }
        val (hrp, bytes) = decode(clean) ?: return null
        return when (hrp) {
            "npub" -> {
                if (bytes.size == 32) ParsedNostrQr(pubkeyHex = MultiplatformUtils.toHex(bytes), hrp = hrp)
                else null
            }
            "nrelay" -> {
                val relays = mutableListOf<String>()
                parseTlv(bytes) { type, v ->
                    if (type == 0) {
                        val url = v.decodeToString().trim()
                        if (url.startsWith("ws://") || url.startsWith("wss://")) relays += url
                    }
                }
                if (relays.isEmpty()) null else ParsedNostrQr(relays = relays.distinct(), hrp = hrp)
            }
            "nprofile", "nevent" -> {
                var pubHex = ""
                val relays = mutableListOf<String>()
                parseTlv(bytes) { type, v ->
                    when {
                        hrp == "nprofile" && type == 0 && v.size == 32 -> pubHex = MultiplatformUtils.toHex(v)
                        type == 1 -> {
                            val url = v.decodeToString().trim()
                            if (url.startsWith("ws://") || url.startsWith("wss://")) relays += url
                        }
                        hrp == "nevent" && type == 2 && v.size == 32 -> pubHex = MultiplatformUtils.toHex(v)
                    }
                }
                if (relays.isEmpty() && pubHex.isBlank()) null
                else ParsedNostrQr(relays = relays.distinct(), pubkeyHex = pubHex, hrp = hrp)
            }
            else -> null
        }
    }

    private inline fun parseTlv(bytes: ByteArray, onEntry: (Int, ByteArray) -> Unit) {
        var i = 0
        while (i + 2 <= bytes.size) {
            val type = bytes[i].toInt() and 0xFF
            val len = bytes[i + 1].toInt() and 0xFF
            i += 2
            if (i + len > bytes.size) break
            onEntry(type, bytes.copyOfRange(i, i + len))
            i += len
        }
    }

    private fun polymod(values: IntArray): Int {
        val gen = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var chk = 1
        for (v in values) {
            val top = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) {
                if (((top ushr i) and 1) != 0) chk = chk xor gen[i]
            }
        }
        return chk
    }

    private fun hrpExpand(hrp: String): IntArray {
        val out = IntArray(hrp.length * 2 + 1)
        for (i in hrp.indices) out[i] = hrp[i].code ushr 5
        out[hrp.length] = 0
        for (i in hrp.indices) out[hrp.length + 1 + i] = hrp[i].code and 31
        return out
    }

    private fun verifyChecksum(hrp: String, data: IntArray): Boolean =
        polymod(hrpExpand(hrp) + data) == 1

    private fun createChecksum(hrp: String, data: IntArray): IntArray {
        val enc = hrpExpand(hrp) + data + IntArray(6)
        val mod = polymod(enc) xor 1
        return IntArray(6) { i -> (mod ushr (5 * (5 - i))) and 31 }
    }

    private fun convertBits(data: IntArray, fromBits: Int, toBits: Int, pad: Boolean): ByteArray? {
        var acc = 0
        var bits = 0
        val out = mutableListOf<Byte>()
        val maxv = (1 shl toBits) - 1
        for (value in data) {
            if (value < 0 || (value ushr fromBits) != 0) return null
            acc = (acc shl fromBits) or value
            bits += fromBits
            while (bits >= toBits) {
                bits -= toBits
                out += ((acc ushr bits) and maxv).toByte()
            }
        }
        if (pad) {
            if (bits > 0) out += ((acc shl (toBits - bits)) and maxv).toByte()
        } else if (bits >= fromBits || ((acc shl (toBits - bits)) and maxv) != 0) {
            return null
        }
        return out.toByteArray()
    }
}
