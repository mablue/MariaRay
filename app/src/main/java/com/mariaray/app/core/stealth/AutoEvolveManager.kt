package com.mariaray.app.core.stealth

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.data.local.MariaDatabase
import com.mariaray.app.data.local.MutationScoreEntity
import com.mariaray.app.data.local.UserSettings
import com.mariaray.app.data.model.ChameleonSkin
import com.mariaray.app.data.model.DesyncMode
import com.mariaray.app.data.model.ProtocolDna
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Per-ISP Adaptive "Auto-Evolve" Mutation Engine.
 *
 * Tracks DPI survival, handshake latency, and TCP resets locally per network operator / Wi-Fi,
 * promoting winning combinations of Chameleon Skin + Desync Mode + Split Offset via UCB1 bandit selection.
 */
class AutoEvolveManager(private val context: Context) {
    private val db = MariaDatabase.get(context.applicationContext)
    private val rng = SecureRandom()

    private val candidateDesyncModes = listOf(
        DesyncMode.TLS_SNI_SPLIT,
        DesyncMode.MULTI_FRAGMENT,
        DesyncMode.AGGRESSIVE_JITTER
    )
    private val candidateSplits = listOf(1, 2, 3, 5)

    fun detectCurrentIspKey(): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }

        val transport = when {
            caps == null -> "OFFLINE"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                val mccMnc = runCatching { tm?.networkOperator.orEmpty() }.getOrDefault("")
                val carrierLabel = when (mccMnc) {
                    "43211" -> "MCI"
                    "43235" -> "IRANCELL"
                    "43220" -> "RIGHTEL"
                    "43219" -> "MTCE"
                    "43232" -> "TALIYA"
                    else -> "CELL"
                }
                "${carrierLabel}_${mccMnc.ifBlank { "UNK" }}"
            }
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                val lp = net?.let { cm.getLinkProperties(it) }
                val dnsHint = lp?.dnsServers?.firstOrNull()?.hostAddress ?: "wifi"
                val hash = MessageDigest.getInstance("SHA-256")
                    .digest(dnsHint.toByteArray()).take(3).joinToString("") { "%02x".format(it) }
                "WIFI_$hash"
            }
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETH"
            else -> "NET"
        }
        return transport
    }

    suspend fun selectDna(
        settings: UserSettings,
        forceMutate: Boolean = false
    ): ProtocolDna {
        val ispKey = detectCurrentIspKey()
        val allowedSkins = if (settings.preferredSkin == ChameleonSkin.AUTO_ROTATE) {
            ChameleonSkin.concreteSkins()
        } else {
            listOf(settings.preferredSkin)
        }
        val allowedDesync = when {
            !settings.antiDpiDesyncEnabled -> listOf(DesyncMode.OFF)
            settings.pinnedDesyncMode != null -> listOf(settings.pinnedDesyncMode!!)
            else -> candidateDesyncModes
        }

        val existing = db.polymorphDao().getScoresForIsp(ispKey)
        val totalAttempts = existing.sumOf { it.attempts }.coerceAtLeast(1)

        if (!settings.autoEvolveEnabled && existing.isNotEmpty() && !forceMutate) {
            val top = existing.first()
            return dnaFromParams(
                ispKey = ispKey,
                skin = runCatching { ChameleonSkin.valueOf(top.skin) }.getOrDefault(allowedSkins.first()),
                desync = runCatching { DesyncMode.valueOf(top.desyncMode) }.getOrDefault(allowedDesync.first()),
                splitBytes = top.splitBytes
            )
        }

        // Exploration step (22% explore, or 100% on forceMutate / cold start)
        if (forceMutate || existing.isEmpty() || rng.nextDouble() < 0.22) {
            val pickedSkin = allowedSkins[rng.nextInt(allowedSkins.size)]
            val pickedDesync = allowedDesync[rng.nextInt(allowedDesync.size)]
            val pickedSplit = if (pickedDesync == DesyncMode.OFF) 0 else candidateSplits[rng.nextInt(candidateSplits.size)]
            val dna = dnaFromParams(ispKey, pickedSkin, pickedDesync, pickedSplit)
            CrashAndLogStore.recordEvent(
                "AUTO_EVOLVE",
                "Mutated DNA=${dna.dnaId} for $ispKey -> ${dna.skin.badge}/${dna.desyncMode.shortCode}(split=${dna.splitOffsetBytes})"
            )
            return dna
        }

        // Exploit step via UCB1 bandit score filtered by allowed options
        val eligible = existing.filter { row ->
            val sk = runCatching { ChameleonSkin.valueOf(row.skin) }.getOrNull()
            val dm = runCatching { DesyncMode.valueOf(row.desyncMode) }.getOrNull()
            sk in allowedSkins && dm in allowedDesync
        }

        if (eligible.isEmpty()) {
            return dnaFromParams(
                ispKey = ispKey,
                skin = allowedSkins[rng.nextInt(allowedSkins.size)],
                desync = allowedDesync[rng.nextInt(allowedDesync.size)],
                splitBytes = candidateSplits[rng.nextInt(candidateSplits.size)]
            )
        }

        val best = eligible.maxByOrNull { row ->
            val ucbExplore = sqrt(2.0 * ln(totalAttempts.toDouble() + 1.0) / row.attempts.coerceAtLeast(1))
            row.lastScore + 0.18 * ucbExplore
        } ?: eligible.first()

        return dnaFromParams(
            ispKey = ispKey,
            skin = runCatching { ChameleonSkin.valueOf(best.skin) }.getOrDefault(allowedSkins.first()),
            desync = runCatching { DesyncMode.valueOf(best.desyncMode) }.getOrDefault(allowedDesync.first()),
            splitBytes = best.splitBytes
        )
    }

    suspend fun reportOutcome(
        dna: ProtocolDna,
        success: Boolean,
        latencyMs: Int,
        wasDpiReset: Boolean = false
    ) {
        val key = "${dna.ispKey}|${dna.skin.name}|${dna.desyncMode.name}|${dna.splitOffsetBytes}"
        val prev = db.polymorphDao().getScoreByKey(key)
        val attempts = (prev?.attempts ?: 0) + 1
        val successes = (prev?.successes ?: 0) + if (success) 1 else 0
        val resets = (prev?.resets ?: 0) + if (wasDpiReset) 1 else 0
        val cleanLatency = latencyMs.coerceIn(1, 8000)
        val newAvgLat = if (prev == null || !success) {
            prev?.avgLatencyMs ?: cleanLatency
        } else {
            ((prev.avgLatencyMs * 0.7) + (cleanLatency * 0.3)).toInt().coerceAtLeast(1)
        }

        val winRate = successes.toDouble() / attempts.toDouble()
        val resetPenalty = (resets.toDouble() / attempts.toDouble()) * 0.45
        val latencyBonus = if (success) (1.0 - (newAvgLat / 3000.0).coerceIn(0.0, 1.0)) * 0.25 else 0.0
        val score = (winRate - resetPenalty + latencyBonus).coerceIn(0.0, 1.25)

        db.polymorphDao().upsertScore(
            MutationScoreEntity(
                mutationKey = key,
                ispKey = dna.ispKey,
                skin = dna.skin.name,
                desyncMode = dna.desyncMode.name,
                splitBytes = dna.splitOffsetBytes,
                attempts = attempts,
                successes = successes,
                resets = resets,
                avgLatencyMs = newAvgLat,
                lastScore = score,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private fun dnaFromParams(
        ispKey: String,
        skin: ChameleonSkin,
        desync: DesyncMode,
        splitBytes: Int
    ): ProtocolDna {
        val seed = "$ispKey|${skin.name}|${desync.name}|$splitBytes|${System.currentTimeMillis() / 120_000L}"
        val id = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
            .take(3).joinToString("") { "%02x".format(it) }
        val minPad = 4 + rng.nextInt(12)
        val maxPad = minPad + 16 + rng.nextInt(32)
        val jitter = when (desync) {
            DesyncMode.OFF -> 0
            DesyncMode.TLS_SNI_SPLIT -> 2 + rng.nextInt(5)
            DesyncMode.MULTI_FRAGMENT -> 3 + rng.nextInt(6)
            DesyncMode.AGGRESSIVE_JITTER -> 6 + rng.nextInt(9)
        }
        return ProtocolDna(
            dnaId = id,
            skin = skin,
            desyncMode = desync,
            splitOffsetBytes = splitBytes,
            minPadBytes = minPad,
            maxPadBytes = maxPad,
            jitterMs = jitter,
            ispKey = ispKey
        )
    }
}
