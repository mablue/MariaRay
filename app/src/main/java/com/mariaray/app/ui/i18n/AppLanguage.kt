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

    // 5-Ring Fuzzy Tree Brain
    val fuzzyTitle: String = "Fuzzy Tree Brain",
    val fuzzyCoreLoopActive: String = "Core loop • 5-ring learning",
    val fuzzyExploringOutward: String = "Exploring outward • inward agg",
    val fuzzyIdleZeroDrain: String = "Idle • zero background drain",
    val fuzzyTargetKeywordsTitle: String = "Target Name Keywords (K)",
    val fuzzyBlacklistTitle: String = "Excluded Keywords (K-)",
    val fuzzyIncludeTab: String = "Priority",
    val fuzzyExcludeTab: String = "Exclude",
    val fuzzyIncludeHint: String = "e.g. de, gemini, vip, hetzner",
    val fuzzyExcludeHint: String = "e.g. expired, test, cn, ru",
    val fuzzyLearnedLabel: String = "Learned:",
    val fuzzyRingEmptyHint: String = "No data yet — connects will teach this ring.",
    val fuzzyRingCoreTitle: String = "Proxy Core (P)",
    val fuzzyRingAlgoTitle: String = "Algorithms (A)",
    val fuzzyRingSourceTitle: String = "Sources (S)",
    val fuzzyRingQueryTitle: String = "Queries (Q)",
    val fuzzyEvolveQueriesDesc: String = "Synthesize new fuzzy queries",
    val fuzzyRingQueryEvolvedFmt: String = "Queries (Q) • +%d ✦",

    // Localized enum renderers
    val routingLabels: Map<RoutingMode, Pair<String, String>>,
    val stageLabels: Map<ConnectionStage, String>,
    val sortModeLabels: Map<ProxySortMode, Pair<String, String>>,
    val sortFactorLabels: Map<ProxySortFactor, Pair<String, String>>,
    val combineMethodLabels: Map<TwoFactorCombineMethod, Pair<String, String>>,
    val skinLabels: Map<ChameleonSkin, String>,
    val desyncLabels: Map<DesyncMode, String>
) {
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
