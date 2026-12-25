package com.mariaray.app.core.access

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.math.ceil

enum class AccessPlanId(val key: String, val durationDays: Int, val label: String) {
    MONTHLY("PLAN_MONTHLY", 30, "Monthly"),
    QUARTERLY("PLAN_QUARTERLY", 90, "3 Months"),
    YEARLY("PLAN_YEARLY", 365, "Yearly")
}

enum class AccessPassStatus {
    TRIAL,
    REFERRAL_BONUS,
    PRO,
    EXPIRED
}

data class AccessPlan(
    val id: AccessPlanId,
    val priceUsd: Double,
    val durationDays: Int
)

data class WalletOption(
    val key: String,
    val label: String,
    val network: String,
    val address: String,
    val isPlaceholder: Boolean
)

@Serializable
enum class OrderStatus {
    PENDING_TRANSFER,
    CLAIM_SENT,
    VERIFIED,
    CANCELLED
}

@Serializable
data class PurchaseOrder(
    val orderCode: String,
    val planId: String,
    val planLabel: String,
    val priceUsd: Double,
    val durationDays: Int,
    val walletKey: String,
    val networkLabel: String,
    val coinSymbol: String,
    val coinAmountText: String,
    val tomanAmount: Long = 0L,
    val walletAddress: String,
    val txHash: String = "",
    val claimEventId: String = "",
    val status: OrderStatus = OrderStatus.PENDING_TRANSFER,
    val lightningInvoice: String = "",
    val lnurlVerifyUrl: String = "",
    val zapRequestEventId: String = "",
    val lightningNostrPubkey: String = "",
    val lightningSettled: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

@Serializable
data class AccessPassPersisted(
    val installSalt: String = "",
    val trialStartedAtMs: Long = 0L,
    val trialExpiresAtMs: Long = 0L,
    val referralBonusDays: Int = 0,
    val redeemedFriendCode: String = "",
    val proExpiresAtMs: Long = 0L,
    val proPlanLabel: String = "",
    val appliedLicenseIds: List<String> = emptyList(),
    val lastNostrVerifiedAtSec: Long = 0L,
    val lastNostrSyncMs: Long = 0L,
    val lastNostrStatus: String = "",
    val manualUsdtToman: Double = 0.0,
    val orders: List<PurchaseOrder> = emptyList()
)

@Serializable
private data class SignedLicensePayload(
    val dev: String,
    val plan: String = "PRO",
    val exp: Long = 0L,        // epoch seconds
    val bonusDays: Int = 0,
    val id: String = ""
)

data class AccessPassSnapshot(
    val status: AccessPassStatus = AccessPassStatus.TRIAL,
    val deviceCode: String = "MR-0000-0000",
    val inviteCode: String = "INV-000000",
    val daysRemaining: Int = 7,
    val expiresAtMs: Long = 0L,
    val trialDays: Int = 7,
    val referralBonusDaysPerInvite: Int = 5,
    val referralDaysEarned: Int = 0,
    val maxReferralBonusDays: Int = 60,
    val hasRedeemedFriendCode: Boolean = false,
    val proPlanLabel: String = "",
    val plans: List<AccessPlan> = emptyList(),
    val wallets: List<WalletOption> = emptyList(),
    val isLicenseVerifierConfigured: Boolean = false,
    val deviceNostrPubkeyHex: String = "",
    val nostrIssuerPubkeyHex: String = "",
    val nostrRelays: List<String> = emptyList(),
    val isNostrLedgerConfigured: Boolean = false,
    val lastNostrSyncMs: Long = 0L,
    val lastNostrStatus: String = "",
    val manualUsdtToman: Double = 0.0,
    val orders: List<PurchaseOrder> = emptyList()
) {
    val isAccessActive: Boolean get() = status != AccessPassStatus.EXPIRED
    val hasAnyRealWallet: Boolean get() = wallets.any { !it.isPlaceholder }
    val activeOrder: PurchaseOrder?
        get() = orders.firstOrNull { it.status == OrderStatus.PENDING_TRANSFER || it.status == OrderStatus.CLAIM_SENT }
}

sealed class PassActionResult {
    data class Success(val message: String) : PassActionResult()
    data class Error(val message: String) : PassActionResult()
}

/**
 * Device-bound Access Pass & Viral Invite engine independent of Nostr identity.
 * Reads transparent plan prices, referral rewards, and public receiving addresses from
 * `assets/wallets.txt`. Never stores private keys, seeds, or secrets in the APK.
 */
object AccessPassManager {
    private const val PREFS_NAME = "mariaray_access_pass"
    private const val KEY_STATE = "pass_state_v1"
    private const val DAY_MS = 86_400_000L
    private const val BASE32_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val INVITE_REGEX = Regex("^INV-[A-Z2-9]{6}$")

    private val WALLET_META = mapOf(
        "LIGHTNING_ADDRESS" to ("Lightning" to "Sats / Zap"),
        "USDT_TON" to ("USDT" to "TON"),
        "TON" to ("TON" to "TON"),
        "USDT_TRC20" to ("USDT" to "TRC20"),
        "USDT_BEP20" to ("USDT" to "BEP20"),
        "USDT_SOL" to ("USDT" to "Solana"),
        "SOL" to ("SOL" to "Solana"),
        "LTC" to ("LTC" to "Litecoin"),
        "BTC" to ("BTC" to "Bitcoin")
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    @Volatile private var loaded = false
    @Volatile private var persisted = AccessPassPersisted()
    @Volatile private var deviceCode = "MR-0000-0000"
    @Volatile private var inviteCode = "INV-000000"
    @Volatile private var trialDays = 7
    @Volatile private var bonusPerInvite = 5
    @Volatile private var maxReferralDays = 60
    @Volatile private var licensePublicKeyB64 = ""
    @Volatile private var vipUnlockHash = ""
    @Volatile private var nostrIssuerPubkeyHex = ""
    @Volatile private var nostrRelays: List<String> = listOf(
        "wss://nos.lol",
        "wss://relay.primal.net",
        "wss://relay.damus.io"
    )
    @Volatile private var deviceNostrPriv32: ByteArray = ByteArray(0)
    @Volatile private var deviceNostrPubkeyHex = ""
    @Volatile private var plans: List<AccessPlan> = defaultPlans()
    @Volatile private var wallets: List<WalletOption> = emptyList()

    private val _snapshot = MutableStateFlow(AccessPassSnapshot(plans = defaultPlans()))
    val snapshot: StateFlow<AccessPassSnapshot> = _snapshot.asStateFlow()

    private val _rates = MutableStateFlow(LiveRateSnapshot())
    val rates: StateFlow<LiveRateSnapshot> = _rates.asStateFlow()

    fun refreshSnapshot() {
        if (!loaded) return
        synchronized(lock) {
            publishLocked(System.currentTimeMillis())
        }
    }

    suspend fun refreshLiveRates(force: Boolean = false) {
        val current = _rates.value
        val ageMs = System.currentTimeMillis() - current.updatedAtMs
        if (!force && current.isLive && ageMs in 0..120_000L) return
        _rates.value = current.copy(isLoading = true, errorMessage = "")
        _rates.value = LiveRateConverter.fetchLiveRates()
    }

    fun setManualUsdtToman(context: Context?, rawText: String): PassActionResult {
        ensureLoaded(context)
        val appCtx = context?.applicationContext ?: return PassActionResult.Error("Context unavailable")
        val digits = rawText.replace(",", "").replace("،", "").trim()
        val parsed = if (digits.isBlank()) 0.0 else digits.toDoubleOrNull()
        if (parsed == null || (parsed != 0.0 && parsed < 1_000.0)) {
            return PassActionResult.Error("Enter a valid Toman rate (e.g. 90000) or leave blank")
        }
        synchronized(lock) {
            persisted = persisted.copy(manualUsdtToman = parsed)
            saveLocked(appCtx)
            publishLocked(System.currentTimeMillis())
        }
        return if (parsed == 0.0) {
            PassActionResult.Success("Manual rate cleared")
        } else {
            PassActionResult.Success("Manual rate saved: ${LiveRateConverter.formatToman(parsed.toLong())} Toman/USDT")
        }
    }

    fun createOrder(
        context: Context?,
        plan: AccessPlan,
        wallet: WalletOption,
        quote: PlanQuote
    ): PurchaseOrder? {
        ensureLoaded(context)
        val appCtx = context?.applicationContext ?: return null
        val now = System.currentTimeMillis()
        val codeSuffix = sha256Hex("$deviceCode:$now:${plan.id.name}:${wallet.key}").substring(0, 4).uppercase(Locale.US)
        val orderCode = "ORD-$codeSuffix"
        val uniqueQuote = LiveRateConverter.withUniqueFingerprint(quote, "$deviceCode:$orderCode")
        val order = PurchaseOrder(
            orderCode = orderCode,
            planId = plan.id.name,
            planLabel = plan.id.label,
            priceUsd = plan.priceUsd,
            durationDays = plan.durationDays,
            walletKey = wallet.key,
            networkLabel = "${wallet.label} • ${wallet.network}",
            coinSymbol = uniqueQuote.coinSymbol,
            coinAmountText = uniqueQuote.formattedCoinAmount,
            tomanAmount = uniqueQuote.tomanAmount,
            walletAddress = wallet.address,
            status = OrderStatus.PENDING_TRANSFER,
            createdAtMs = now,
            updatedAtMs = now
        )
        synchronized(lock) {
            // Cancel older unsubmitted draft orders to keep list crisp
            val updatedOld = persisted.orders.map {
                if (it.status == OrderStatus.PENDING_TRANSFER && it.txHash.isBlank()) {
                    it.copy(status = OrderStatus.CANCELLED, updatedAtMs = now)
                } else it
            }
            persisted = persisted.copy(orders = (listOf(order) + updatedOld).take(10))
            saveLocked(appCtx)
            publishLocked(now)
        }
        return order
    }

    fun updateOrderTxHash(context: Context?, orderCode: String, txHash: String) {
        ensureLoaded(context)
        val appCtx = context?.applicationContext ?: return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            persisted = persisted.copy(
                orders = persisted.orders.map {
                    if (it.orderCode == orderCode) it.copy(txHash = txHash.trim().take(128), updatedAtMs = now) else it
                }
            )
            saveLocked(appCtx)
            publishLocked(now)
        }
    }

    fun cancelOrder(context: Context?, orderCode: String) {
        ensureLoaded(context)
        val appCtx = context?.applicationContext ?: return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            persisted = persisted.copy(
                orders = persisted.orders.map {
                    if (it.orderCode == orderCode && it.status != OrderStatus.VERIFIED) {
                        it.copy(status = OrderStatus.CANCELLED, updatedAtMs = now)
                    } else it
                }
            )
            saveLocked(appCtx)
            publishLocked(now)
        }
    }

    /**
     * Resolves a real LNURL-pay invoice (`lnbc...`) and optional NIP-57 Zap Request (`kind: 9734`)
     * for the active Lightning order, saving it back into persisted order state.
     */
    suspend fun generateLightningInvoiceForOrder(
        context: Context?,
        orderCode: String
    ): PassActionResult {
        ensureLoaded(context)
        val appCtx = context?.applicationContext ?: return PassActionResult.Error("Context unavailable")
        val order = synchronized(lock) {
            persisted.orders.firstOrNull { it.orderCode == orderCode }
        } ?: return PassActionResult.Error("Order not found")

        if (!order.walletKey.equals("LIGHTNING_ADDRESS", ignoreCase = true)) {
            return PassActionResult.Error("Not a Lightning order")
        }
        if (!LightningZapClient.isValidLightningAddress(order.walletAddress)) {
            return PassActionResult.Error("LIGHTNING_ADDRESS is not configured in wallets.txt yet")
        }
        val sats = order.coinAmountText.replace(",", "").replace("،", "").trim().toLongOrNull() ?: 0L
        if (sats <= 0L) {
            return PassActionResult.Error("Refresh live BTC rate first to calculate exact satoshis")
        }

        val result = LightningZapClient.requestInvoice(
            lightningAddress = order.walletAddress,
            sats = sats,
            memo = "MariaRay ${order.orderCode} (${order.planLabel})",
            relays = nostrRelays,
            devicePriv32 = deviceNostrPriv32,
            devicePubHex = deviceNostrPubkeyHex
        )

        return when (result) {
            is LightningFetchResult.Error -> PassActionResult.Error(result.message)
            is LightningFetchResult.Success -> {
                val data = result.data
                val now = System.currentTimeMillis()
                synchronized(lock) {
                    persisted = persisted.copy(
                        orders = persisted.orders.map {
                            if (it.orderCode == orderCode) {
                                it.copy(
                                    lightningInvoice = data.invoice,
                                    lnurlVerifyUrl = data.verifyUrl,
                                    zapRequestEventId = data.zapRequestEventId,
                                    lightningNostrPubkey = data.nostrPubkey,
                                    lightningSettled = false,
                                    updatedAtMs = now
                                )
                            } else it
                        }
                    )
                    saveLocked(appCtx)
                    publishLocked(now)
                }
                val mode = if (data.supportsNip57 && data.zapRequestEventId.isNotBlank()) "NIP-57 Zap" else "LNURL"
                PassActionResult.Success("$mode invoice ready for ${LiveRateConverter.formatToman(data.sats)} sats")
            }
        }
    }

    /**
     * Checks real Lightning settlement via LUD-21 verify endpoint and/or NIP-57 Zap Receipt (`kind: 9735`).
     */
    suspend fun verifyLightningPayment(
        context: Context?,
        orderCode: String
    ): PassActionResult {
        ensureLoaded(context)
        val appCtx = context?.applicationContext ?: return PassActionResult.Error("Context unavailable")
        val order = synchronized(lock) {
            persisted.orders.firstOrNull { it.orderCode == orderCode }
        } ?: return PassActionResult.Error("Order not found")

        if (order.lightningInvoice.isBlank()) {
            return PassActionResult.Error("Generate the Lightning invoice first")
        }

        val check = LightningZapClient.checkPaymentSettled(
            verifyUrl = order.lnurlVerifyUrl,
            relays = nostrRelays,
            zapRequestEventId = order.zapRequestEventId,
            expectedNostrPubHex = order.lightningNostrPubkey,
            expectedInvoice = order.lightningInvoice
        )
        return when (check) {
            is LightningVerifyResult.Settled -> {
                val now = System.currentTimeMillis()
                synchronized(lock) {
                    persisted = persisted.copy(
                        orders = persisted.orders.map {
                            if (it.orderCode == orderCode) {
                                it.copy(lightningSettled = true, updatedAtMs = now)
                            } else it
                        }
                    )
                    saveLocked(appCtx)
                    publishLocked(now)
                }
                PassActionResult.Success(check.detail)
            }
            is LightningVerifyResult.Pending -> PassActionResult.Error(check.detail)
            is LightningVerifyResult.Error -> PassActionResult.Error(check.message)
        }
    }

    fun ensureLoaded(context: Context?) {
        if (loaded || context == null) return
        val appCtx = context.applicationContext
        synchronized(lock) {
            if (loaded) return
            parseWalletsAsset(appCtx)
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_STATE, null)
            val now = System.currentTimeMillis()
            val parsed = raw?.let {
                runCatching { json.decodeFromString<AccessPassPersisted>(it) }.getOrNull()
            } ?: AccessPassPersisted()

            val salt = parsed.installSalt.ifBlank { UUID.randomUUID().toString() }
            val trialStart = if (parsed.trialStartedAtMs > 0L) parsed.trialStartedAtMs else now
            val trialEnd = if (parsed.trialExpiresAtMs > 0L) parsed.trialExpiresAtMs else trialStart + trialDays * DAY_MS

            persisted = parsed.copy(
                installSalt = salt,
                trialStartedAtMs = trialStart,
                trialExpiresAtMs = trialEnd
            )
            val ids = deriveStableDeviceCodes(appCtx, salt)
            deviceCode = ids.first
            inviteCode = ids.second
            val nostrSeed = deriveDeviceSeed(appCtx, salt)
            val nostrKp = NostrLicenseLedger.deriveDeviceKeypair(nostrSeed)
            deviceNostrPriv32 = nostrKp.first
            deviceNostrPubkeyHex = nostrKp.second

            if (raw == null || parsed.installSalt.isBlank() || parsed.trialExpiresAtMs <= 0L) {
                saveLocked(appCtx)
            }
            loaded = true
            publishLocked(now)
        }
    }

    /**
     * Redeems a friend's invite code (`INV-XXXXXX`) once per device, immediately adding
     * bonus free days (capped at `MAX_REFERRAL_BONUS_DAYS`). Cannot redeem own code.
     */
    fun redeemFriendInvite(context: Context?, rawCode: String): PassActionResult {
        ensureLoaded(context)
        val appCtx = context?.applicationContext ?: return PassActionResult.Error("Context unavailable")
        val trimmedRaw = rawCode.trim().uppercase(Locale.US)

        // Check hashed owner/family lifetime VIP code first (constant-time PBKDF2-SHA256; zero plaintext in APK)
        if (trimmedRaw.length >= 10 && verifyVipCode(trimmedRaw)) {
            return grantLifetimeVip(appCtx)
        }

        val normalized = trimmedRaw.let {
            if (it.matches(Regex("^[A-Z2-9]{6}$"))) "INV-$it" else it
        }
        if (!INVITE_REGEX.matches(normalized)) {
            return PassActionResult.Error("Invalid code format (expected INV-XXXXXX)")
        }
        synchronized(lock) {
            if (normalized == inviteCode) {
                return PassActionResult.Error("You cannot redeem your own invite code")
            }
            if (persisted.redeemedFriendCode.isNotBlank()) {
                return PassActionResult.Error("An invite code was already redeemed on this device")
            }
            if (persisted.referralBonusDays >= maxReferralDays) {
                return PassActionResult.Error("Maximum referral bonus days reached on this device")
            }
            val addDays = bonusPerInvite.coerceAtMost(maxReferralDays - persisted.referralBonusDays)
            persisted = persisted.copy(
                redeemedFriendCode = normalized,
                referralBonusDays = persisted.referralBonusDays + addDays
            )
            saveLocked(appCtx)
            publishLocked(System.currentTimeMillis())
            return PassActionResult.Success("+$addDays bonus days added!")
        }
    }

    private fun grantLifetimeVip(appCtx: Context): PassActionResult {
        val now = System.currentTimeMillis()
        val lifetimeExpMs = now + 36_500L * DAY_MS // 100 years (permanent)
        synchronized(lock) {
            val newIds = (persisted.appliedLicenseIds + "vip:lifetime").distinct().takeLast(32)
            persisted = persisted.copy(
                proExpiresAtMs = maxOf(persisted.proExpiresAtMs, lifetimeExpMs),
                proPlanLabel = "LIFETIME",
                appliedLicenseIds = newIds
            )
            saveLocked(appCtx)
            publishLocked(now)
        }
        return PassActionResult.Success("Lifetime VIP pass unlocked permanently!")
    }

    /**
     * Verifies an owner/family VIP passcode against `VIP_UNLOCK_HASH`
     * formatted as `pbkdf2:<iterations>:<saltHex>:<hashHex>` using PBKDF2WithHmacSHA256.
     */
    private fun verifyVipCode(normalizedCode: String): Boolean {
        val spec = vipUnlockHash.trim()
        if (!spec.startsWith("pbkdf2:", ignoreCase = true)) return false
        val parts = spec.split(':')
        if (parts.size != 4) return false
        val iterations = parts[1].toIntOrNull()?.takeIf { it in 10_000..500_000 } ?: return false
        val salt = hexToBytes(parts[2]) ?: return false
        val expected = hexToBytes(parts[3]) ?: return false
        if (salt.size < 8 || expected.size != 32) return false
        return runCatching {
            val keySpec = PBEKeySpec(normalizedCode.toCharArray(), salt, iterations, expected.size * 8)
            val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val derived = skf.generateSecret(keySpec).encoded
            MessageDigest.isEqual(derived, expected)
        }.getOrDefault(false)
    }

    private fun hexToBytes(hex: String): ByteArray? {
        val clean = hex.trim().lowercase(Locale.US)
        if (clean.length % 2 != 0 || clean.isEmpty()) return null
        return runCatching {
            ByteArray(clean.length / 2) { i ->
                clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrNull()
    }

    /**
     * Verifies and activates a server-issued Ed25519-signed license token (`MRL1.<payload>.<sig>`).
     * Requires a real Ed25519 public key configured in `assets/wallets.txt`.
     * Never accepts forged or unsigned tokens.
     */
    fun activateSignedLicense(context: Context?, rawToken: String): PassActionResult {
        ensureLoaded(context)
        val appCtx = context?.applicationContext ?: return PassActionResult.Error("Context unavailable")
        val upperToken = rawToken.trim().uppercase(Locale.US)
        if (upperToken.length >= 10 && verifyVipCode(upperToken)) {
            return grantLifetimeVip(appCtx)
        }
        val keyB64 = licensePublicKeyB64
        if (isPlaceholderValue(keyB64)) {
            return PassActionResult.Error("License verification key is not configured in wallets.txt yet")
        }
        val parts = rawToken.trim().split('.')
        if (parts.size != 3 || parts[0] != "MRL1") {
            return PassActionResult.Error("Invalid license format (expected MRL1.xxx.yyy)")
        }
        val payloadBytes = runCatching {
            Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }.getOrNull() ?: return PassActionResult.Error("Malformed license payload")
        val sigBytes = runCatching {
            Base64.decode(parts[2], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }.getOrNull() ?: return PassActionResult.Error("Malformed license signature")

        if (Build.VERSION.SDK_INT < 33) {
            return PassActionResult.Error("Offline Ed25519 tokens require Android 13+; use Nostr Sync instead")
        }
        val verified = runCatching {
            val pubKeyBytes = Base64.decode(keyB64, Base64.DEFAULT)
            val kf = KeyFactory.getInstance("Ed25519")
            val pubKey = kf.generatePublic(X509EncodedKeySpec(pubKeyBytes))
            val verifier = Signature.getInstance("Ed25519")
            verifier.initVerify(pubKey)
            verifier.update(parts[1].toByteArray(Charsets.UTF_8))
            verifier.verify(sigBytes)
        }.getOrDefault(false)

        if (!verified) {
            return PassActionResult.Error("Signature verification failed")
        }

        val payload = runCatching {
            json.decodeFromString<SignedLicensePayload>(String(payloadBytes, Charsets.UTF_8))
        }.getOrNull() ?: return PassActionResult.Error("Invalid license contents")

        if (payload.dev.isNotBlank() && payload.dev.uppercase(Locale.US) != deviceCode) {
            return PassActionResult.Error("This license is bound to a different device (${payload.dev})")
        }

        synchronized(lock) {
            val tokenId = payload.id.ifBlank { sha256Hex(rawToken.trim()).take(16) }
            if (tokenId in persisted.appliedLicenseIds) {
                return PassActionResult.Error("This license token was already activated")
            }
            val now = System.currentTimeMillis()
            val newIds = (persisted.appliedLicenseIds + tokenId).takeLast(32)
            if (payload.bonusDays > 0) {
                val capped = (persisted.referralBonusDays + payload.bonusDays).coerceAtMost(maxReferralDays)
                persisted = persisted.copy(
                    referralBonusDays = capped,
                    appliedLicenseIds = newIds
                )
                saveLocked(appCtx)
                publishLocked(now)
                return PassActionResult.Success("+${payload.bonusDays} verified invite days added!")
            }
            val expMs = payload.exp * 1000L
            if (expMs <= now) {
                return PassActionResult.Error("This license has already expired")
            }
            val markedOrders = persisted.orders.map {
                if (it.status == OrderStatus.PENDING_TRANSFER || it.status == OrderStatus.CLAIM_SENT) {
                    it.copy(status = OrderStatus.VERIFIED, updatedAtMs = now)
                } else it
            }
            persisted = persisted.copy(
                proExpiresAtMs = maxOf(persisted.proExpiresAtMs, expMs),
                proPlanLabel = payload.plan.ifBlank { "Pro" },
                appliedLicenseIds = newIds,
                orders = markedOrders
            )
            saveLocked(appCtx)
            publishLocked(now)
            return PassActionResult.Success("Pro pass activated (${persisted.proPlanLabel})!")
        }
    }

    /**
     * Queries configured Nostr relays for issuer-signed, device-encrypted `kind: 30078` license events.
     * Strictly verifies BIP-340 Schnorr signature + ECDH AES-256-GCM decryption before updating pass state.
     */
    suspend fun syncWithNostr(context: Context?): PassActionResult {
        ensureLoaded(context)
        val appCtx = context?.applicationContext ?: return PassActionResult.Error("Context unavailable")
        val issuer = nostrIssuerPubkeyHex
        if (!NostrLicenseLedger.isValidPubkeyHex(issuer)) {
            return PassActionResult.Error("NOSTR_ISSUER_PUBKEY_HEX is not configured in wallets.txt yet")
        }
        val priv = deviceNostrPriv32
        if (priv.size != 32) return PassActionResult.Error("Device Nostr key unavailable")

        val verified = NostrLicenseLedger.fetchLatestVerifiedLicense(
            relays = nostrRelays,
            issuerPubHex = issuer,
            deviceCode = deviceCode,
            devicePriv32 = priv
        )
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (verified == null) {
                persisted = persisted.copy(
                    lastNostrSyncMs = now,
                    lastNostrStatus = "No signed license found on relays"
                )
                saveLocked(appCtx)
                publishLocked(now)
                return PassActionResult.Error("No signed license record found on Nostr relays yet")
            }
            val rec = verified.record
            val tokenId = "nostr:" + rec.id.ifBlank { verified.eventId.take(16) }
            if (rec.revoked) {
                if (verified.createdAtSec >= persisted.lastNostrVerifiedAtSec) {
                    persisted = persisted.copy(
                        proExpiresAtMs = 0L,
                        proPlanLabel = "",
                        lastNostrVerifiedAtSec = verified.createdAtSec,
                        lastNostrSyncMs = now,
                        lastNostrStatus = "License revoked by issuer"
                    )
                    saveLocked(appCtx)
                    publishLocked(now)
                }
                return PassActionResult.Error("This license was revoked by the issuer")
            }
            if (verified.createdAtSec < persisted.lastNostrVerifiedAtSec) {
                persisted = persisted.copy(lastNostrSyncMs = now, lastNostrStatus = "Ignored older Nostr event")
                saveLocked(appCtx)
                publishLocked(now)
                return PassActionResult.Error("Ignored older license event")
            }
            if (tokenId in persisted.appliedLicenseIds) {
                persisted = persisted.copy(lastNostrSyncMs = now, lastNostrStatus = "Up to date (verified)")
                saveLocked(appCtx)
                publishLocked(now)
                return PassActionResult.Success("Nostr license already synced & verified")
            }
            val newIds = (persisted.appliedLicenseIds + tokenId).takeLast(32)
            if (rec.bonusDays > 0) {
                val capped = (persisted.referralBonusDays + rec.bonusDays).coerceAtMost(maxReferralDays)
                persisted = persisted.copy(
                    referralBonusDays = capped,
                    appliedLicenseIds = newIds,
                    lastNostrVerifiedAtSec = verified.createdAtSec,
                    lastNostrSyncMs = now,
                    lastNostrStatus = "+${rec.bonusDays}d verified via Nostr"
                )
                saveLocked(appCtx)
                publishLocked(now)
                return PassActionResult.Success("+${rec.bonusDays} bonus days verified via Nostr!")
            }
            val expMs = rec.exp * 1000L
            if (expMs <= now) {
                persisted = persisted.copy(
                    lastNostrVerifiedAtSec = verified.createdAtSec,
                    lastNostrSyncMs = now,
                    lastNostrStatus = "Verified license expired"
                )
                saveLocked(appCtx)
                publishLocked(now)
                return PassActionResult.Error("Verified Nostr license has expired")
            }
            val label = rec.plan.ifBlank { "Pro" }
            val markedOrders = persisted.orders.map {
                if (it.status == OrderStatus.PENDING_TRANSFER || it.status == OrderStatus.CLAIM_SENT) {
                    it.copy(status = OrderStatus.VERIFIED, updatedAtMs = now)
                } else it
            }
            persisted = persisted.copy(
                proExpiresAtMs = maxOf(persisted.proExpiresAtMs, expMs),
                proPlanLabel = label,
                appliedLicenseIds = newIds,
                lastNostrVerifiedAtSec = verified.createdAtSec,
                lastNostrSyncMs = now,
                lastNostrStatus = "Verified $label via Nostr",
                orders = markedOrders
            )
            saveLocked(appCtx)
            publishLocked(now)
            return PassActionResult.Success("Pro pass ($label) verified & decrypted from Nostr!")
        }
    }

    /**
     * Encrypts and submits a signed `kind: 30078` device check-in / payment proof claim to Nostr.
     * Payload is encrypted with ECDH(devicePriv, issuerPub) + AES-256-GCM (`MRE1:`).
     */
    suspend fun submitEncryptedNostrClaim(
        context: Context?,
        planLabel: String,
        networkLabel: String,
        txHash: String,
        orderCode: String = "",
        coinAmount: String = "",
        tomanAmount: Long = 0L
    ): PassActionResult {
        ensureLoaded(context)
        val appCtx = context?.applicationContext ?: return PassActionResult.Error("Context unavailable")
        val issuer = nostrIssuerPubkeyHex
        if (!NostrLicenseLedger.isValidPubkeyHex(issuer)) {
            return PassActionResult.Error("NOSTR_ISSUER_PUBKEY_HEX is not configured in wallets.txt yet")
        }
        val priv = deviceNostrPriv32
        val pubHex = deviceNostrPubkeyHex
        if (priv.size != 32 || pubHex.length != 64) {
            return PassActionResult.Error("Device Nostr key unavailable")
        }
        val cleanTx = txHash.trim().take(128)
        val matchedOrder = synchronized(lock) {
            if (orderCode.isNotBlank()) persisted.orders.firstOrNull { it.orderCode == orderCode } else null
        }
        val claim = NostrClaimPayload(
            dev = deviceCode,
            devPub = pubHex,
            inv = inviteCode,
            friend = persisted.redeemedFriendCode,
            plan = planLabel.trim().take(24),
            network = networkLabel.trim().take(24),
            txHash = cleanTx,
            orderCode = orderCode.trim().take(24),
            coinAmount = coinAmount.trim().take(32),
            tomanAmount = tomanAmount,
            lightningInvoice = matchedOrder?.lightningInvoice.orEmpty().take(1024),
            zapEventId = matchedOrder?.zapRequestEventId.orEmpty().take(64),
            lnurlVerifyUrl = matchedOrder?.lnurlVerifyUrl.orEmpty().take(512),
            ts = System.currentTimeMillis() / 1000L
        )
        val res = NostrLicenseLedger.publishEncryptedClaim(
            relays = nostrRelays,
            issuerPubHex = issuer,
            devicePriv32 = priv,
            devicePubHex = pubHex,
            claim = claim
        ) ?: return PassActionResult.Error("Failed to encrypt or sign Nostr claim")

        val now = System.currentTimeMillis()
        synchronized(lock) {
            val updatedOrders = if (orderCode.isNotBlank() && res.relaysAccepted > 0) {
                persisted.orders.map {
                    if (it.orderCode == orderCode) {
                        it.copy(
                            txHash = cleanTx.ifBlank { it.txHash },
                            claimEventId = res.eventId,
                            status = OrderStatus.CLAIM_SENT,
                            updatedAtMs = now
                        )
                    } else it
                }
            } else persisted.orders
            persisted = persisted.copy(
                lastNostrSyncMs = now,
                lastNostrStatus = "Claim sent (${res.relaysAccepted}/${res.relaysAttempted} relays)",
                orders = updatedOrders
            )
            saveLocked(appCtx)
            publishLocked(now)
        }
        return if (res.relaysAccepted > 0) {
            PassActionResult.Success("Encrypted claim sent (${res.relaysAccepted}/${res.relaysAttempted} relays). Tap Sync Pass after confirmation.")
        } else {
            PassActionResult.Error("Could not reach Nostr relays — check connection")
        }
    }

    fun buildShareInviteText(): String =
        "Try MariaRay for smooth access to AI & developer services.\n" +
            "Use my invite code for +$bonusPerInvite bonus free days: $inviteCode"

    private fun parseWalletsAsset(context: Context) {
        val loadedWallets = mutableListOf<WalletOption>()
        var mPrice = 3.0
        var qPrice = 8.0
        var yPrice = 25.0
        var tDays = 7
        var bDays = 5
        var maxDays = 60
        var pubKey = ""
        var vipHash = ""
        var issuerPub = ""
        var parsedRelays: List<String> = listOf(
            "wss://nos.lol",
            "wss://relay.primal.net",
            "wss://relay.damus.io"
        )

        runCatching {
            context.assets.open("wallets.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { rawLine ->
                    val line = rawLine.trim()
                    if (line.isEmpty() || line.startsWith("#")) return@forEach
                    val eqIdx = line.indexOf('=')
                    if (eqIdx <= 0) return@forEach
                    val key = line.substring(0, eqIdx).trim().uppercase(Locale.US)
                    val value = line.substring(eqIdx + 1).trim()
                    when (key) {
                        "TRIAL_DAYS" -> value.toIntOrNull()?.takeIf { it in 1..90 }?.let { tDays = it }
                        "REFERRAL_BONUS_DAYS" -> value.toIntOrNull()?.takeIf { it in 1..30 }?.let { bDays = it }
                        "MAX_REFERRAL_BONUS_DAYS" -> value.toIntOrNull()?.takeIf { it in 5..365 }?.let { maxDays = it }
                        "PLAN_MONTHLY" -> value.toDoubleOrNull()?.takeIf { it > 0 }?.let { mPrice = it }
                        "PLAN_QUARTERLY" -> value.toDoubleOrNull()?.takeIf { it > 0 }?.let { qPrice = it }
                        "PLAN_YEARLY" -> value.toDoubleOrNull()?.takeIf { it > 0 }?.let { yPrice = it }
                        "LICENSE_PUBLIC_KEY_B64" -> pubKey = value
                        "VIP_UNLOCK_HASH" -> vipHash = value
                        "NOSTR_ISSUER_PUBKEY_HEX" -> issuerPub = value.lowercase(Locale.US)
                        "NOSTR_LICENSE_RELAYS" -> {
                            val list = value.split(',')
                                .map { it.trim() }
                                .filter { it.startsWith("wss://") || it.startsWith("ws://") }
                            if (list.isNotEmpty()) parsedRelays = list
                        }
                        else -> {
                            val meta = WALLET_META[key] ?: (key to key.replace('_', ' '))
                            if (value.isNotBlank()) {
                                val placeholder = if (key == "LIGHTNING_ADDRESS") {
                                    !LightningZapClient.isValidLightningAddress(value)
                                } else {
                                    isPlaceholderValue(value)
                                }
                                loadedWallets.add(
                                    WalletOption(
                                        key = key,
                                        label = meta.first,
                                        network = meta.second,
                                        address = value,
                                        isPlaceholder = placeholder
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        trialDays = tDays
        bonusPerInvite = bDays
        maxReferralDays = maxDays
        licensePublicKeyB64 = pubKey
        vipUnlockHash = vipHash
        nostrIssuerPubkeyHex = issuerPub
        nostrRelays = parsedRelays
        plans = listOf(
            AccessPlan(AccessPlanId.MONTHLY, mPrice, AccessPlanId.MONTHLY.durationDays),
            AccessPlan(AccessPlanId.QUARTERLY, qPrice, AccessPlanId.QUARTERLY.durationDays),
            AccessPlan(AccessPlanId.YEARLY, yPrice, AccessPlanId.YEARLY.durationDays)
        )
        wallets = loadedWallets
    }

    private fun isPlaceholderValue(value: String): Boolean {
        val v = value.trim().lowercase(Locale.US)
        return v.isBlank() ||
            v.contains("change_me") ||
            v.contains("xxxx") ||
            v.startsWith("0x00000000") ||
            v.length < 12
    }

    @SuppressLint("HardwareIds")
    private fun deriveDeviceSeed(context: Context, salt: String): String {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        return if (androidId.isNotBlank() && androidId != "9774d56d682e549c") {
            "mr-hw:$androidId:${Build.MODEL}"
        } else {
            "mr-inst:$salt"
        }
    }

    private fun deriveStableDeviceCodes(context: Context, salt: String): Pair<String, String> {
        val seed = deriveDeviceSeed(context, salt)
        val digest = sha256Hex(seed)
        val devHex = digest.substring(0, 8).uppercase(Locale.US)
        val formattedDev = "MR-${devHex.substring(0, 4)}-${devHex.substring(4, 8)}"

        val invDigest = sha256Hex("inv:$seed")
        val invChars = CharArray(6) { idx ->
            val byteVal = invDigest.substring(idx * 2, idx * 2 + 2).toInt(16)
            BASE32_ALPHABET[byteVal % BASE32_ALPHABET.length]
        }
        val formattedInv = "INV-${String(invChars)}"
        return formattedDev to formattedInv
    }

    private fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun defaultPlans(): List<AccessPlan> = listOf(
        AccessPlan(AccessPlanId.MONTHLY, 3.0, 30),
        AccessPlan(AccessPlanId.QUARTERLY, 8.0, 90),
        AccessPlan(AccessPlanId.YEARLY, 25.0, 365)
    )

    private fun saveLocked(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STATE, json.encodeToString(persisted))
                .apply()
        }
    }

    private fun publishLocked(now: Long) {
        val freeExpiresAt = persisted.trialExpiresAtMs + persisted.referralBonusDays * DAY_MS
        val effectiveExpiresAt = maxOf(freeExpiresAt, persisted.proExpiresAtMs)
        val status = when {
            persisted.proExpiresAtMs > now -> AccessPassStatus.PRO
            freeExpiresAt > now && persisted.referralBonusDays > 0 && now >= persisted.trialExpiresAtMs -> AccessPassStatus.REFERRAL_BONUS
            freeExpiresAt > now -> AccessPassStatus.TRIAL
            else -> AccessPassStatus.EXPIRED
        }
        val remMs = (effectiveExpiresAt - now).coerceAtLeast(0L)
        val daysRem = if (remMs == 0L) 0 else ceil(remMs.toDouble() / DAY_MS.toDouble()).toInt()
        _snapshot.value = AccessPassSnapshot(
            status = status,
            deviceCode = deviceCode,
            inviteCode = inviteCode,
            daysRemaining = daysRem,
            expiresAtMs = effectiveExpiresAt,
            trialDays = trialDays,
            referralBonusDaysPerInvite = bonusPerInvite,
            referralDaysEarned = persisted.referralBonusDays,
            maxReferralBonusDays = maxReferralDays,
            hasRedeemedFriendCode = persisted.redeemedFriendCode.isNotBlank(),
            proPlanLabel = persisted.proPlanLabel,
            plans = plans,
            wallets = wallets,
            isLicenseVerifierConfigured = !isPlaceholderValue(licensePublicKeyB64),
            deviceNostrPubkeyHex = deviceNostrPubkeyHex,
            nostrIssuerPubkeyHex = nostrIssuerPubkeyHex,
            nostrRelays = nostrRelays,
            isNostrLedgerConfigured = NostrLicenseLedger.isValidPubkeyHex(nostrIssuerPubkeyHex),
            lastNostrSyncMs = persisted.lastNostrSyncMs,
            lastNostrStatus = persisted.lastNostrStatus,
            manualUsdtToman = persisted.manualUsdtToman,
            orders = persisted.orders
        )
    }
}
