package com.mariaray.app.core.harvest

import android.content.Context
import com.mariaray.app.MariaVpnService
import com.mariaray.app.core.diagnostics.CrashAndLogStore
import com.mariaray.app.core.engine.DualCoreRunner
import com.mariaray.app.core.engine.TemporaryProxyHandle
import com.mariaray.app.core.mesh.RelaySocketBuilders
import com.mariaray.app.core.parser.UnifiedConfigParser
import com.mariaray.app.data.local.MariaDatabase
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Provides a verified, live-tested tunneled OkHttpClient for blocked endpoints such as t.me/s/...
 * Never assumes VPN or internet works just because MariaVpnService reports active state;
 * actively verifies trace + Telegram reachability before permitting Telegram scraping.
 */
object HarvestTunnelHelper {

    data class TunnelSession(
        val okHttpClient: OkHttpClient,
        val description: String,
        private val onClose: () -> Unit
    ) : AutoCloseable {
        override fun close() {
            runCatching { onClose() }
        }
    }

    suspend fun acquireVerifiedTelegramTunnel(
        context: Context?,
        utlsFingerprint: String = "chrome"
    ): TunnelSession? {
        // 1. Try currently running MariaRay VPN SOCKS5 bridge (if active AND verified reachable)
        val vpnPort = MariaVpnService.activeSocksPortForBridge
        if (vpnPort > 0) {
            val vpnClient = buildHttpSocksClient(vpnPort)
            if (verifyInternetAndTelegram(vpnClient)) {
                CrashAndLogStore.recordEvent(
                    "HARVEST_TUNNEL",
                    "Verified active VPN tunnel (:$vpnPort) for Telegram access"
                )
                return TunnelSession(vpnClient, "Active VPN :$vpnPort") {}
            } else {
                CrashAndLogStore.recordEvent(
                    "HARVEST_TUNNEL",
                    "Active VPN (:$vpnPort) has no working internet/Telegram; skipping untrusted VPN route"
                )
            }
        }

        if (context == null) return null

        // 2. Try spinning up a short-lived SOCKS5 tunnel from already-verified cached proxies in DB
        val verifiedCandidates = runCatching {
            MariaDatabase.get(context).proxyDao().observeVerified().first()
                .filter { it.pingMs > 0 }
                .take(2)
        }.getOrDefault(emptyList())

        if (verifiedCandidates.isEmpty()) {
            CrashAndLogStore.recordEvent(
                "HARVEST_TUNNEL",
                "No live VPN or verified cached proxy available; Telegram feeds skipped"
            )
            return null
        }

        val runner = DualCoreRunner(context)
        for (entity in verifiedCandidates) {
            val parsed = UnifiedConfigParser.parse(entity.rawUri) ?: continue
            var handle: TemporaryProxyHandle? = null
            try {
                handle = runner.startTemporarySocksProxy(parsed, utlsFingerprint)
                if (handle == null) continue
                val tempClient = buildHttpSocksClient(handle.socksPort)
                if (verifyInternetAndTelegram(tempClient)) {
                    val capturedHandle = handle
                    CrashAndLogStore.recordEvent(
                        "HARVEST_TUNNEL",
                        "Opened temporary verified proxy tunnel (${entity.remark}) :${capturedHandle.socksPort}"
                    )
                    return TunnelSession(
                        okHttpClient = tempClient,
                        description = "Verified Cached Proxy (${entity.remark})"
                    ) {
                        capturedHandle.close()
                    }
                } else {
                    handle.close()
                }
            } catch (_: Exception) {
                handle?.close()
            }
        }

        CrashAndLogStore.recordEvent(
            "HARVEST_TUNNEL",
            "Cached verified proxies could not reach Telegram; Telegram feeds skipped"
        )
        return null
    }

    private fun buildHttpSocksClient(socksPort: Int): OkHttpClient =
        RelaySocketBuilders.buildSocks5RemoteDnsClient(socksPort, connectTimeoutSec = 5L)
            .newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

    private fun verifyInternetAndTelegram(client: OkHttpClient): Boolean {
        val internetOk = runCatching {
            val req = Request.Builder()
                .url("https://cp.cloudflare.com/cdn-cgi/trace")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val body = SubscriptionContentParser.readResponseBounded(resp, 4096)
                body.contains("ip=") && body.contains("loc=")
            }
        }.getOrDefault(false)

        if (!internetOk) return false

        return runCatching {
            val req = Request.Builder()
                .url("https://t.me/")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code !in 200..399) return@use false
                val snippet = SubscriptionContentParser.readResponseBounded(resp, 8192).lowercase()
                snippet.contains("telegram") || snippet.contains("tgme")
            }
        }.getOrDefault(false)
    }
}
