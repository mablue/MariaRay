package com.mariaray.app.ui.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.mariaray.app.data.model.ChameleonSkin
import com.mariaray.app.data.model.ConnectionStage
import com.mariaray.app.data.model.DesyncMode
import com.mariaray.app.data.model.ProxySortFactor
import com.mariaray.app.data.model.ProxySortMode
import com.mariaray.app.data.model.RoutingMode
import com.mariaray.app.data.model.TwoFactorCombineMethod
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class AppLanguage(
    val code: String,
    val nativeName: String,
    val isRtl: Boolean = false
) {
    SYSTEM("system", "System Auto"),
    EN("en", "English"),
    FA("fa", "فارسی", isRtl = true),
    AR("ar", "العربية", isRtl = true),
    ZH("zh", "中文"),
    RU("ru", "Русский"),
    TR("tr", "Türkçe");

    fun resolve(): AppLanguage {
        if (this != SYSTEM) return this
        return when (Locale.getDefault().language.lowercase()) {
            "fa", "pes", "prs" -> FA
            "ar" -> AR
            "zh" -> ZH
            "ru" -> RU
            "tr" -> TR
            else -> EN
        }
    }
}

data class FuzzyStrings(
    val title: String = "Fuzzy Tree Brain",
    val coreLoopActive: String = "Core loop • 5-ring learning",
    val exploringOutward: String = "Exploring outward • inward agg",
    val idleZeroDrain: String = "Idle • zero background drain",
    val targetKeywordsTitle: String = "Target Name Keywords (K)",
    val blacklistTitle: String = "Excluded Keywords (K-)",
    val includeTab: String = "Priority",
    val excludeTab: String = "Exclude",
    val includeHint: String = "e.g. de, gemini, vip, hetzner",
    val excludeHint: String = "e.g. expired, test, cn, ru",
    val learnedLabel: String = "Learned:",
    val ringEmptyHint: String = "No data yet — connects will teach this ring.",
    val ringCoreTitle: String = "Proxy Core (P)",
    val ringAlgoTitle: String = "Algorithms (A)",
    val ringSourceTitle: String = "Sources (S)",
    val ringQueryTitle: String = "Queries (Q)",
    val evolveQueriesDesc: String = "Synthesize new fuzzy queries",
    val ringQueryEvolvedFmt: String = "Queries (Q) • +%d ✦"
)

data class AccessPassStrings(
    val title: String = "Access Pass",
    val statusTrialFmt: String = "Free Trial • %dd left",
    val statusBonusFmt: String = "Bonus Days • %dd left",
    val statusProFmt: String = "Pro • %dd left",
    val statusExpired: String = "Pass expired • Invite or upgrade",
    val quickInvite: String = "Invite +%dd",
    val deviceIdLabel: String = "Device ID",
    val tabInvite: String = "Free Days",
    val tabPlans: String = "Pro Plans",
    val yourInviteCode: String = "Your Invite Code",
    val shareInviteButton: String = "Share App & Earn Free Days",
    val inviteProgressFmt: String = "Bonus earned: %d / %d days",
    val inviteHowItWorks: String = "Share your code with friends — each valid code unlocks bonus days without needing any chat account.",
    val redeemFriendLabel: String = "Have a friend's invite code?",
    val redeemHint: String = "INV-XXXXXX",
    val redeemButton: String = "Apply",
    val alreadyRedeemed: String = "Friend invite bonus already redeemed on this device.",
    val plansIntro: String = "Transparent plans bound directly to your Device ID — even if you reinstall or reset chat keys.",
    val planMonthly: String = "Monthly",
    val planQuarterly: String = "3 Months",
    val planYearly: String = "Yearly",
    val daysFmt: String = "%d days",
    val selectNetwork: String = "Select payment network",
    val walletPlaceholderNote: String = "Template addresses detected — replace CHANGE_ME values in wallets.txt before accepting payments.",
    val paymentVerifyNote: String = "After transferring the exact plan amount, enter the signed activation key issued by the payment verifier.",
    val licenseLabel: String = "Activation Key (MRL1...)",
    val activateButton: String = "Activate",
    val licenseKeyMissingNote: String = "Verification public key is not configured in wallets.txt yet.",
    val showQr: String = "QR",
    val nostrLedgerTitle: String = "Nostr Encrypted Ledger",
    val nostrSyncButton: String = "Sync Pass",
    val nostrClaimButton: String = "Send Encrypted Claim",
    val nostrTxHint: String = "Optional payment TxHash / note",
    val nostrNotConfigured: String = "Set NOSTR_ISSUER_PUBKEY_HEX (public key only) in wallets.txt to enable encrypted Nostr sync.",
    val nostrCopyDevKey: String = "Copy Device Key"
)

data class AppStrings(
    val languageCode: String,
    val navHome: String,
    val navProxies: String,
    val navMesh: String,
    val navDiscover: String,
    val navSettings: String,

    val cancel: String,
    val save: String,
    val close: String,
    val copy: String,
    val clear: String,
    val delete: String,
    val create: String,
    val connect: String,
    val use: String,
    val active: String,

    // Home
    val dualCoreReadyTun: String,
    val coreMissing: String,
    val connectCap: String,
    val connectedCap: String,
    val stopCap: String,
    val oneTapAuto: String,
    val tapToDisconnect: String,
    val tapToDiscoverHint: String,
    val foundLabel: String,
    val tcpLabel: String,
    val httpLabel: String,
    val fastLabel: String,
    val mutate: String,
    val freedomBridgeName: String,
    val verifiedNodes: String,
    val tcpAliveNodes: String,
    val autoSources: String,

    // Proxies
    val proxiesTitlePrefix: String,
    val proxiesSubtitle: String,
    val scanApps: String,
    val probing: String,
    val scanningCachedProxies: String,
    val searchProxiesHint: String,
    val allLabel: String,
    val stopScan: String,
    val scanAppsNow: String,
    val showAll: String,
    val noMatchingProxiesYet: String,
    val noVerifiedForServiceFmt: String,
    val scanningForServiceFmt: String,
    val tapScanForServiceFmt: String,
    val tapConnectHomeHint: String,
    val noNativeCoreBannerFmt: String,
    val noNativeCoreServiceFmt: String,
    val serviceUnknownPlaceholder: String,
    val inspectEditConfig: String,
    val shareProxyList: String,
    val shareCurrentListFmt: String,
    val shareAllVerifiedFmt: String,
    val shareBase64Sub: String,
    val copyAllLinks: String,
    val listQrCode: String,
    val scanQr: String,
    val scanQrHint: String,
    val grantCameraPermission: String,
    val cameraPermissionNeededDesc: String,
    val pickQrImage: String,
    val pasteClipboard: String,
    val meshGuardShareBest: String,
    val meshGuardPickSingle: String,
    val meshGuardAllListFmt: String,
    val pickProxyTitle: String,
    val importAllProxiesFmt: String,
    val importAndConnectOne: String,
    val showList: String,
    val hideList: String,
    val proxiesBundleFmt: String,

    // Sort Dialog
    val sortDialogTitle: String,
    val sortTypeLabel: String,
    val quickTwoFactorPresets: String,
    val factor1Primary: String,
    val factor2Secondary: String,
    val combineFormulaLabel: String,
    val pinFavoritesFirst: String,
    val reverseOrder: String,
    val applySort: String,
    val presetPingSpeed: String,
    val presetAppsSpeed: String,
    val presetPingApps: String,
    val presetSpeedRecent: String,

    // Mesh
    val meshTitle: String,
    val meshRelayOnFmt: String,
    val meshRelayPaused: String,
    val meshJoinPeer: String,
    val meshBtBeacon: String,
    val meshMyQr: String,
    val meshNewGroup: String,
    val meshSync: String,
    val meshChannelsChat: String,
    val meshPeersBridges: String,
    val inviteKey: String,
    val noMessagesYetFmt: String,
    val noMessagesDesc: String,
    val meshMessageHint: String,
    val freedomBridgeTitle: String,
    val freedomBridgeSharingFmt: String,
    val freedomBridgeIdleDesc: String,
    val copySt1Token: String,
    val bridgeQr: String,
    val survivalGuideTitle: String,
    val survivalStep1: String,
    val survivalStep2Stealth: String,
    val survivalStep2Standard: String,
    val survivalStep3Fmt: String,
    val survivalStep4: String,
    val detectedInterfacesFmt: String,
    val noPeersDesc: String,
    val joinDialogTitle: String,
    val joinDialogDesc: String,
    val joinDialogHint: String,
    val connectJoin: String,
    val newGroupDialogTitle: String,
    val channelGroupName: String,
    val privateEncrypted: String,
    val privateEncryptedDesc: String,
    val yourMeshNickname: String,
    val btDialogTitle: String,
    val btDialogDesc: String,
    val fullEndpointFmt: String,
    val copyAndOpenBt: String,
    val importConnectSharedProxy: String,
    val meshConnectingRelays: String,
    val meshConnectedPublicVpnFmt: String,
    val meshConnectedPublicDirectFmt: String,
    val meshConnectedLanFmt: String,
    val meshLocalReadyNoPeers: String,
    val meshAutoConnect: String,
    val meshEditIdentity: String,
    val meshIdentityDialogTitle: String,
    val meshIdentityDialogDesc: String,
    val meshRandomizeId: String,
    val meshFallbackTiersLabel: String,
    val meshTestAndCopy: String,
    val meshTestingWait: String,
    val meshSelfTestTitle: String,
    val meshCustomRelaysTitle: String,
    val meshAddRelayHint: String,
    val meshAddRelay: String,
    val meshHomeHubTitle: String,
    val meshHomeHubDesc: String,
    val meshCopyHubUrl: String,

    // Discover
    val discoverTitle: String,
    val advSearchTitle: String,
    val advSearchHint: String,
    val verifyingContent: String,
    val noVerifiedSearchResultsFmt: String,
    val importSectionTitle: String,
    val importHint: String,
    val importAndSave: String,
    val autoFeedsTitleFmt: String,
    val ghPubTitle: String,
    val ghDesc: String,
    val ghClientIdLabel: String,
    val ghSignInDeviceFlow: String,
    val ghUserCodeFmt: String,
    val ghCopyCode: String,
    val openGithub: String,
    val ghPatLabel: String,
    val ghConnectToken: String,
    val ghConnectedAsFmt: String,
    val signOut: String,
    val ghBase64EncodeFmt: String,
    val ghPublishGist: String,
    val ownerLabel: String,
    val repoLabel: String,
    val filePathInRepoLabel: String,
    val ghPublishRepo: String,

    // Settings & Language
    val settingsTitle: String,
    val languageSectionTitle: String,
    val languageSectionDesc: String,
    val dualCoreSectionTitle: String,
    val checkUpstreamReleases: String,
    val releasedFmt: String,
    val polyMorphSectionFmt: String,
    val antiDpiShieldTitle: String,
    val antiDpiShieldDesc: String,
    val autoEvolveTitle: String,
    val autoEvolveDesc: String,
    val stealthDiscoveryTitle: String,
    val stealthDiscoveryDesc: String,
    val chameleonWireSkin: String,
    val desyncStrategy: String,
    val autoBandit: String,
    val mutateProtocolNow: String,
    val resetIspScorecard: String,
    val learnedIspScorecard: String,
    val autoRefreshSectionTitle: String,
    val autoRefreshTitle: String,
    val autoRefreshDesc: String,
    val rerankInterval: String,
    val rerankNow: String,
    val rerankingCached: String,
    val prioritizeServicesTitle: String,
    val utlsSectionTitle: String,
    val defaultUtlsFp: String,
    val tcpParallelismFmt: String,
    val httpParallelismFmt: String,
    val splitTunnelTitleFmt: String,
    val noLauncherApps: String,
    val diagnosticsSectionTitle: String,
    val crashesLabel: String,
    val searchEventsLabel: String,
    val totalLogsLabel: String,
    val savedFilesLabel: String,
    val lastSavedFmt: String,
    val liveDebug: String,
    val runSelfTest: String,
    val saveAllBugsCrashes: String,
    val share: String,
    val hideFullBundle: String,
    val inspectFullBundle: String,

    // Live Debug Dialog
    val liveDebugTitle: String,
    val liveDebugSubtitleFmt: String,
    val selfTest: String,

    // Localized enum renderers
    val routingLabels: Map<RoutingMode, Pair<String, String>>,
    val stageLabels: Map<ConnectionStage, String>,
    val sortModeLabels: Map<ProxySortMode, Pair<String, String>>,
    val sortFactorLabels: Map<ProxySortFactor, Pair<String, String>>,
    val combineMethodLabels: Map<TwoFactorCombineMethod, Pair<String, String>>,
    val skinLabels: Map<ChameleonSkin, String>,
    val desyncLabels: Map<DesyncMode, String>,

    // Grouped sub-objects keep AppStrings constructor well under ART's 255-argument limit
    val fuzzy: FuzzyStrings = FuzzyStrings(),
    val pass: AccessPassStrings = AccessPassStrings()
) {
    // 5-Ring Fuzzy Tree Brain delegates
    val fuzzyTitle: String get() = fuzzy.title
    val fuzzyCoreLoopActive: String get() = fuzzy.coreLoopActive
    val fuzzyExploringOutward: String get() = fuzzy.exploringOutward
    val fuzzyIdleZeroDrain: String get() = fuzzy.idleZeroDrain
    val fuzzyTargetKeywordsTitle: String get() = fuzzy.targetKeywordsTitle
    val fuzzyBlacklistTitle: String get() = fuzzy.blacklistTitle
    val fuzzyIncludeTab: String get() = fuzzy.includeTab
    val fuzzyExcludeTab: String get() = fuzzy.excludeTab
    val fuzzyIncludeHint: String get() = fuzzy.includeHint
    val fuzzyExcludeHint: String get() = fuzzy.excludeHint
    val fuzzyLearnedLabel: String get() = fuzzy.learnedLabel
    val fuzzyRingEmptyHint: String get() = fuzzy.ringEmptyHint
    val fuzzyRingCoreTitle: String get() = fuzzy.ringCoreTitle
    val fuzzyRingAlgoTitle: String get() = fuzzy.ringAlgoTitle
    val fuzzyRingSourceTitle: String get() = fuzzy.ringSourceTitle
    val fuzzyRingQueryTitle: String get() = fuzzy.ringQueryTitle
    val fuzzyEvolveQueriesDesc: String get() = fuzzy.evolveQueriesDesc
    val fuzzyRingQueryEvolvedFmt: String get() = fuzzy.ringQueryEvolvedFmt

    // Access Pass & Invite Rewards delegates
    val passTitle: String get() = pass.title
    val passStatusTrialFmt: String get() = pass.statusTrialFmt
    val passStatusBonusFmt: String get() = pass.statusBonusFmt
    val passStatusProFmt: String get() = pass.statusProFmt
    val passStatusExpired: String get() = pass.statusExpired
    val passQuickInvite: String get() = pass.quickInvite
    val passDeviceIdLabel: String get() = pass.deviceIdLabel
    val passTabInvite: String get() = pass.tabInvite
    val passTabPlans: String get() = pass.tabPlans
    val passYourInviteCode: String get() = pass.yourInviteCode
    val passShareInviteButton: String get() = pass.shareInviteButton
    val passInviteProgressFmt: String get() = pass.inviteProgressFmt
    val passInviteHowItWorks: String get() = pass.inviteHowItWorks
    val passRedeemFriendLabel: String get() = pass.redeemFriendLabel
    val passRedeemHint: String get() = pass.redeemHint
    val passRedeemButton: String get() = pass.redeemButton
    val passAlreadyRedeemed: String get() = pass.alreadyRedeemed
    val passPlansIntro: String get() = pass.plansIntro
    val passPlanMonthly: String get() = pass.planMonthly
    val passPlanQuarterly: String get() = pass.planQuarterly
    val passPlanYearly: String get() = pass.planYearly
    val passDaysFmt: String get() = pass.daysFmt
    val passSelectNetwork: String get() = pass.selectNetwork
    val passWalletPlaceholderNote: String get() = pass.walletPlaceholderNote
    val passPaymentVerifyNote: String get() = pass.paymentVerifyNote
    val passLicenseLabel: String get() = pass.licenseLabel
    val passActivateButton: String get() = pass.activateButton
    val passLicenseKeyMissingNote: String get() = pass.licenseKeyMissingNote
    val passShowQr: String get() = pass.showQr
    fun routingLabel(mode: RoutingMode): String = routingLabels[mode]?.first ?: mode.label
    fun routingSubtitle(mode: RoutingMode): String = routingLabels[mode]?.second ?: mode.subtitle
    fun stageLabel(stage: ConnectionStage): String = stageLabels[stage] ?: stage.label
    fun sortModeLabel(mode: ProxySortMode): String = sortModeLabels[mode]?.first ?: mode.label
    fun sortModeShort(mode: ProxySortMode): String = sortModeLabels[mode]?.second ?: mode.shortLabel
    fun sortFactorLabel(factor: ProxySortFactor): String = sortFactorLabels[factor]?.first ?: factor.label
    fun sortFactorShort(factor: ProxySortFactor): String = sortFactorLabels[factor]?.second ?: factor.shortLabel
    fun combineLabel(method: TwoFactorCombineMethod): String = combineMethodLabels[method]?.first ?: method.label
    fun combineDesc(method: TwoFactorCombineMethod): String = combineMethodLabels[method]?.second ?: method.description
    fun skinLabel(skin: ChameleonSkin): String = skinLabels[skin] ?: skin.badge
    fun desyncLabel(mode: DesyncMode): String = desyncLabels[mode] ?: mode.shortCode

    fun formatSortButton(
        mode: ProxySortMode,
        primary: ProxySortFactor,
        secondary: ProxySortFactor,
        descending: Boolean
    ): String = when (mode) {
        ProxySortMode.SMART -> sortModeShort(mode)
        ProxySortMode.PING -> "${sortModeShort(mode)} ${if (descending) "↓" else "↑"}"
        ProxySortMode.SPEED -> "${sortModeShort(mode)} ${if (descending) "↑" else "↓"}"
        ProxySortMode.UNLOCKED_APPS -> "${sortModeShort(mode)} ${if (descending) "↑" else "↓"}"
        ProxySortMode.RECENT -> sortModeShort(mode)
        ProxySortMode.TWO_FACTOR -> "${sortFactorShort(primary)}+${sortFactorShort(secondary)}"
    }
}

val LocalStrings = staticCompositionLocalOf { EnStrings }

val S: AppStrings
    @Composable
    get() = LocalStrings.current

fun stringsFor(language: AppLanguage): AppStrings = when (language.resolve()) {
    AppLanguage.FA -> FaStrings
    AppLanguage.AR -> ArStrings
    AppLanguage.ZH -> ZhStrings
    AppLanguage.RU -> RuStrings
    AppLanguage.TR -> TrStrings
    else -> EnStrings
}
