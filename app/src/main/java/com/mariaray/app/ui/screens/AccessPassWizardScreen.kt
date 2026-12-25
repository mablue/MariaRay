package com.mariaray.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.core.access.AccessPassSnapshot
import com.mariaray.app.core.access.AccessPassStatus
import com.mariaray.app.core.access.AccessPlan
import com.mariaray.app.core.access.AccessPlanId
import com.mariaray.app.core.access.LiveRateConverter
import com.mariaray.app.core.access.LiveRateSnapshot
import com.mariaray.app.core.access.OrderStatus
import com.mariaray.app.core.access.PassActionResult
import com.mariaray.app.core.access.PlanQuote
import com.mariaray.app.core.access.PurchaseOrder
import com.mariaray.app.core.access.WalletOption
import com.mariaray.app.ui.components.DonateWalletsSection
import com.mariaray.app.ui.components.LiveRateBar
import com.mariaray.app.ui.components.OrderHistoryList
import com.mariaray.app.ui.components.QrCodeDialog
import com.mariaray.app.ui.components.donationCopyFor
import com.mariaray.app.ui.i18n.AccessWizardCopy
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.i18n.accessWizardCopyFor
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun AccessPassWizardScreen(
    snapshot: AccessPassSnapshot,
    rates: LiveRateSnapshot,
    onBack: () -> Unit,
    onRefreshRates: suspend (Boolean) -> Unit,
    onSaveManualRate: (String) -> PassActionResult,
    onCreateOrder: (AccessPlan, WalletOption, PlanQuote) -> PurchaseOrder?,
    onUpdateOrderTxHash: (String, String) -> Unit,
    onCancelOrder: (String) -> Unit,
    onGenerateLightningInvoice: suspend (String) -> PassActionResult,
    onVerifyLightningOrder: suspend (String) -> PassActionResult,
    onShareInvite: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onRedeemInvite: (String) -> PassActionResult,
    onActivateLicense: (String) -> PassActionResult,
    onSyncNostr: suspend () -> PassActionResult,
    onSubmitNostrClaim: suspend (String, String, String, String, String, Long) -> PassActionResult,
    modifier: Modifier = Modifier
) {
    val str = S
    val context = LocalContext.current
    val copy = remember(str.languageCode) { accessWizardCopyFor(str.languageCode) }
    val scope = rememberCoroutineScope()

    val donateCopy = remember(str.languageCode) { donationCopyFor(str.languageCode) }
    // 0 = Upgrade Wizard (3 calm steps), 1 = Free Days / Invite, 2 = Donate
    var modeTab by remember { mutableIntStateOf(0) }
    // Wizard step inside modeTab == 0: 0 = Choose Plan, 1 = Pay, 2 = Confirm & Activate
    var wizardStep by remember { mutableIntStateOf(0) }

    var selectedPlanId by remember { mutableStateOf(AccessPlanId.QUARTERLY) }
    var selectedWalletIdx by remember { mutableIntStateOf(0) }
    var txHashInput by remember { mutableStateOf(snapshot.activeOrder?.txHash.orEmpty()) }
    var friendCodeInput by remember { mutableStateOf("") }
    var licenseInput by remember { mutableStateOf("") }
    var showAdvanced by remember { mutableStateOf(false) }

    var inviteResult by remember { mutableStateOf<PassActionResult?>(null) }
    var licenseResult by remember { mutableStateOf<PassActionResult?>(null) }
    var nostrBusy by remember { mutableStateOf(false) }
    var nostrResult by remember { mutableStateOf<PassActionResult?>(null) }
    var lnBusy by remember { mutableStateOf(false) }
    var lnResult by remember { mutableStateOf<PassActionResult?>(null) }
    var qrWalletAddress by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(modeTab) {
        if (modeTab == 0) onRefreshRates(false)
    }
    LaunchedEffect(snapshot.activeOrder?.orderCode) {
        snapshot.activeOrder?.txHash?.takeIf { it.isNotBlank() }?.let { txHashInput = it }
        lnResult = null
    }

    val handleBack: () -> Unit = {
        if (modeTab == 0 && wizardStep > 0) {
            wizardStep--
        } else {
            onBack()
        }
    }
    BackHandler(onBack = handleBack)

    val selectedPlan = snapshot.plans.firstOrNull { it.id == selectedPlanId } ?: snapshot.plans.firstOrNull()
    val safeWalletIdx = selectedWalletIdx.coerceIn(0, (snapshot.wallets.size - 1).coerceAtLeast(0))
    val selectedWallet = snapshot.wallets.getOrNull(safeWalletIdx)
    val activeQuote = if (selectedPlan != null && selectedWallet != null) {
        LiveRateConverter.quoteFor(
            planUsd = selectedPlan.priceUsd,
            walletKey = selectedWallet.key,
            rates = rates,
            manualUsdtToman = snapshot.manualUsdtToman
        )
    } else null

    val statusColor = when (snapshot.status) {
        AccessPassStatus.PRO -> MariaColors.EmeraldSignal
        AccessPassStatus.TRIAL, AccessPassStatus.REFERRAL_BONUS -> MariaColors.LuminousCyan
        AccessPassStatus.EXPIRED -> MariaColors.AmberWarn
    }
    val statusText = when (snapshot.status) {
        AccessPassStatus.PRO -> String.format(str.passStatusProFmt, snapshot.daysRemaining)
        AccessPassStatus.REFERRAL_BONUS -> String.format(str.passStatusBonusFmt, snapshot.daysRemaining)
        AccessPassStatus.TRIAL -> String.format(str.passStatusTrialFmt, snapshot.daysRemaining)
        AccessPassStatus.EXPIRED -> str.passStatusExpired
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // Top bar with Back arrow + Title + Status badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = handleBack,
                    modifier = Modifier.testTag("wizard_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = copy.backLabel,
                        tint = MariaColors.InkPrimary
                    )
                }
                Text(
                    text = str.passTitle,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MariaColors.InkPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = statusColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 3-mode switcher: Upgrade (Wizard) | Free Days (Invite) | Donate
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = modeTab == 0,
                    onClick = { modeTab = 0 },
                    label = { Text(copy.tabPlans, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        Icon(Icons.Rounded.WorkspacePremium, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MariaColors.EmeraldSignal.copy(alpha = 0.22f),
                        selectedLabelColor = MariaColors.EmeraldSignal,
                        selectedLeadingIconColor = MariaColors.EmeraldSignal
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("wizard_mode_plans")
                )
                FilterChip(
                    selected = modeTab == 1,
                    onClick = { modeTab = 1 },
                    label = { Text(str.passTabInvite, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        Icon(Icons.Rounded.CardGiftcard, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MariaColors.LuminousCyan.copy(alpha = 0.22f),
                        selectedLabelColor = MariaColors.LuminousCyan,
                        selectedLeadingIconColor = MariaColors.LuminousCyan
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("wizard_mode_invite")
                )
                FilterChip(
                    selected = modeTab == 2,
                    onClick = { modeTab = 2 },
                    label = { Text(donateCopy.tabLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = {
                        Icon(Icons.Rounded.Favorite, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MariaColors.KeywordRose.copy(alpha = 0.22f),
                        selectedLabelColor = MariaColors.KeywordRose,
                        selectedLeadingIconColor = MariaColors.KeywordRose
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("wizard_mode_donate")
                )
            }

            if (modeTab == 0) {
                Spacer(Modifier.height(12.dp))
                WizardStepIndicator(
                    currentStep = wizardStep,
                    copy = copy,
                    onSelectStep = { step ->
                        if (step == 0 || snapshot.activeOrder != null || step <= wizardStep) {
                            wizardStep = step
                        }
                    }
                )
                Spacer(Modifier.height(12.dp))

                // Scrollable single-step content area
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedContent(
                        targetState = wizardStep,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "wizard_step_transition"
                    ) { step ->
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            when (step) {
                                0 -> StepChoosePlan(
                                    snapshot = snapshot,
                                    rates = rates,
                                    selectedPlanId = selectedPlanId,
                                    selectedWalletIdx = safeWalletIdx,
                                    copy = copy,
                                    onSelectPlan = { selectedPlanId = it },
                                    onSelectWallet = { selectedWalletIdx = it },
                                    onRefreshRates = { scope.launch { onRefreshRates(true) } },
                                    onSaveManualRate = onSaveManualRate,
                                    onResumeOrder = {
                                        wizardStep = if (snapshot.activeOrder?.status == OrderStatus.CLAIM_SENT) 2 else 1
                                    }
                                )
                                1 -> StepPayTransfer(
                                    order = snapshot.activeOrder,
                                    wallet = selectedWallet,
                                    quote = activeQuote,
                                    lnBusy = lnBusy,
                                    lnResult = lnResult,
                                    copy = copy,
                                    onCopyText = onCopyText,
                                    onShowQr = { title, addr -> qrWalletAddress = title to addr },
                                    onGenerateLnInvoice = {
                                        val ord = snapshot.activeOrder
                                        if (ord != null && !lnBusy) {
                                            lnBusy = true
                                            lnResult = null
                                            scope.launch {
                                                lnResult = onGenerateLightningInvoice(ord.orderCode)
                                                lnBusy = false
                                            }
                                        }
                                    },
                                    onOpenLnWallet = { invoice ->
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("lightning:$invoice"))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        runCatching { context.startActivity(intent) }.onFailure {
                                            onCopyText(invoice, copy.lnNoWalletCopied)
                                        }
                                    }
                                )
                                else -> StepConfirmActivate(
                                    snapshot = snapshot,
                                    txHashInput = txHashInput,
                                    onTxHashChange = { txHashInput = it },
                                    lnBusy = lnBusy,
                                    lnResult = lnResult,
                                    onVerifyLightning = {
                                        val ord = snapshot.activeOrder
                                        if (ord != null && !lnBusy) {
                                            lnBusy = true
                                            lnResult = null
                                            scope.launch {
                                                lnResult = onVerifyLightningOrder(ord.orderCode)
                                                lnBusy = false
                                            }
                                        }
                                    },
                                    nostrBusy = nostrBusy,
                                    nostrResult = nostrResult,
                                    licenseInput = licenseInput,
                                    onLicenseInputChange = { licenseInput = it },
                                    licenseResult = licenseResult,
                                    showAdvanced = showAdvanced,
                                    onToggleAdvanced = { showAdvanced = !showAdvanced },
                                    copy = copy,
                                    onCopyText = onCopyText,
                                    onSendClaim = {
                                        if (!nostrBusy) {
                                            nostrBusy = true
                                            nostrResult = null
                                            val ord = snapshot.activeOrder
                                            if (ord != null && txHashInput.isNotBlank()) {
                                                onUpdateOrderTxHash(ord.orderCode, txHashInput)
                                            }
                                            val pLabel = ord?.planId ?: selectedPlan?.id?.name ?: "MONTHLY"
                                            val wLabel = ord?.walletKey ?: selectedWallet?.key ?: ""
                                            val tx = txHashInput.ifBlank { ord?.txHash.orEmpty() }
                                            scope.launch {
                                                nostrResult = onSubmitNostrClaim(
                                                    pLabel,
                                                    wLabel,
                                                    tx,
                                                    ord?.orderCode.orEmpty(),
                                                    ord?.coinAmountText.orEmpty(),
                                                    ord?.tomanAmount ?: 0L
                                                )
                                                nostrBusy = false
                                            }
                                        }
                                    },
                                    onSyncPass = {
                                        if (!nostrBusy) {
                                            nostrBusy = true
                                            nostrResult = null
                                            scope.launch {
                                                nostrResult = onSyncNostr()
                                                nostrBusy = false
                                            }
                                        }
                                    },
                                    onActivateLicense = { licenseResult = onActivateLicense(licenseInput) },
                                    onCancelOrder = { code ->
                                        onCancelOrder(code)
                                        txHashInput = ""
                                        lnResult = null
                                        wizardStep = 0
                                    }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                // Sticky bottom navigation bar for the wizard
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MariaColors.GlassDock,
                    border = BorderStroke(1.dp, MariaColors.BorderHairline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (wizardStep > 0) {
                            OutlinedButton(
                                onClick = { wizardStep-- },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("wizard_prev_button")
                            ) {
                                Text(copy.prevStep)
                            }
                        }
                        Button(
                            onClick = {
                                when (wizardStep) {
                                    0 -> {
                                        if (selectedPlan != null && selectedWallet != null && activeQuote != null) {
                                            val created = onCreateOrder(selectedPlan, selectedWallet, activeQuote)
                                            if (created != null) {
                                                onCopyText(
                                                    selectedWallet.address,
                                                    String.format(copy.orderCreatedFmt, created.orderCode)
                                                )
                                            }
                                        }
                                        wizardStep = 1
                                    }
                                    1 -> wizardStep = 2
                                    else -> onBack()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (wizardStep == 2) MariaColors.ElectricViolet else MariaColors.EmeraldSignal,
                                contentColor = if (wizardStep == 2) Color.White else MariaColors.ObsidianBg
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("wizard_next_button")
                        ) {
                            val label = when (wizardStep) {
                                0 -> copy.nextToPay
                                1 -> copy.nextPaid
                                else -> copy.doneHome
                            }
                            Text(label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (wizardStep < 2) {
                                Spacer(Modifier.width(6.dp))
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            } else if (modeTab == 1) {
                // Free Days / Invite mode
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    InviteModeContent(
                        snapshot = snapshot,
                        friendCodeInput = friendCodeInput,
                        onFriendCodeChange = { friendCodeInput = it.uppercase(Locale.US) },
                        inviteResult = inviteResult,
                        onShareInvite = onShareInvite,
                        onCopyText = onCopyText,
                        onRedeemInvite = { inviteResult = onRedeemInvite(friendCodeInput) },
                        copy = copy
                    )
                }
            } else {
                // Voluntary Donation wallets (reads active addresses directly from assets/wallets.txt)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DonateWalletsSection(
                        wallets = snapshot.wallets,
                        languageCode = str.languageCode,
                        onCopyText = onCopyText,
                        onShowQr = { title, addr -> qrWalletAddress = title to addr }
                    )
                }
            }
        }
    }

    qrWalletAddress?.let { (title, address) ->
        QrCodeDialog(
            title = title,
            content = address,
            onCopy = { onCopyText(address, "$title copied") },
            onDismiss = { qrWalletAddress = null }
        )
    }
}

@Composable
private fun WizardStepIndicator(
    currentStep: Int,
    copy: AccessWizardCopy,
    onSelectStep: (Int) -> Unit
) {
    val titles = copy.stepTitles
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        titles.forEachIndexed { idx, title ->
            val isDone = idx < currentStep
            val isActive = idx == currentStep
            val color = when {
                isActive -> MariaColors.EmeraldSignal
                isDone -> MariaColors.LuminousCyan
                else -> MariaColors.InkMuted
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isActive) MariaColors.EmeraldSignal.copy(alpha = 0.16f) else MariaColors.GlassSurface,
                border = BorderStroke(1.dp, if (isActive || isDone) color.copy(alpha = 0.55f) else MariaColors.BorderHairline),
                modifier = Modifier
                    .weight(1f)
                    .testTag("wizard_step_$idx")
                    .clickable { onSelectStep(idx) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = color.copy(alpha = if (isActive || isDone) 0.25f else 0.12f),
                        modifier = Modifier.size(20.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isDone) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
                            } else {
                                Text(
                                    text = "${idx + 1}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = color
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (isActive) MariaColors.InkPrimary else color,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun StepChoosePlan(
    snapshot: AccessPassSnapshot,
    rates: LiveRateSnapshot,
    selectedPlanId: AccessPlanId,
    selectedWalletIdx: Int,
    copy: AccessWizardCopy,
    onSelectPlan: (AccessPlanId) -> Unit,
    onSelectWallet: (Int) -> Unit,
    onRefreshRates: () -> Unit,
    onSaveManualRate: (String) -> PassActionResult,
    onResumeOrder: () -> Unit
) {
    val str = S

    // Quick resume banner if user already started an order
    snapshot.activeOrder?.let { ord ->
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MariaColors.LuminousCyan.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("wizard_resume_order_banner")
                .clickable(onClick = onResumeOrder)
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = String.format(copy.resumeOrderFmt, ord.orderCode, ord.coinAmountText, ord.coinSymbol),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MariaColors.LuminousCyan,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = MariaColors.LuminousCyan, modifier = Modifier.size(18.dp))
            }
        }
    }

    LiveRateBar(
        rates = rates,
        manualUsdtToman = snapshot.manualUsdtToman,
        copy = copy,
        onRefresh = onRefreshRates,
        onSaveManualRate = onSaveManualRate
    )

    Text(
        text = copy.choosePlanHeading,
        style = MaterialTheme.typography.titleMedium,
        color = MariaColors.InkPrimary
    )

    snapshot.plans.forEach { plan ->
        val isSelected = plan.id == selectedPlanId
        val title = when (plan.id) {
            AccessPlanId.MONTHLY -> str.passPlanMonthly
            AccessPlanId.QUARTERLY -> "${str.passPlanQuarterly} • ${copy.popularBadge}"
            AccessPlanId.YEARLY -> str.passPlanYearly
        }
        val priceStr = if (plan.priceUsd % 1.0 == 0.0) "$${plan.priceUsd.toInt()}" else String.format(Locale.US, "$%.2f", plan.priceUsd)
        val previewWalletKey = snapshot.wallets.getOrNull(selectedWalletIdx)?.key ?: "USDT_TON"
        val quote = LiveRateConverter.quoteFor(plan.priceUsd, previewWalletKey, rates, snapshot.manualUsdtToman)

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (isSelected) MariaColors.EmeraldSignal.copy(alpha = 0.14f) else MariaColors.GlassSurface,
            border = BorderStroke(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = if (isSelected) MariaColors.EmeraldSignal else MariaColors.BorderHairline
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("pass_plan_${plan.id.name.lowercase(Locale.US)}")
                .clickable { onSelectPlan(plan.id) }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isSelected) MariaColors.EmeraldSignal else MariaColors.InkPrimary
                    )
                    Text(
                        text = String.format(str.passDaysFmt, plan.durationDays),
                        style = MaterialTheme.typography.bodySmall,
                        color = MariaColors.InkSecondary
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = priceStr,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MariaColors.InkPrimary
                    )
                    val subtitle = when {
                        copy.showToman && quote.hasTomanRate -> "≈ ${quote.formattedToman} تومان"
                        quote.hasCoinPrice -> "≈ ${quote.formattedCoinAmount} ${quote.coinSymbol}"
                        else -> ""
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.LuminousCyan
                        )
                    }
                }
            }
        }
    }

    if (snapshot.wallets.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = copy.paymentNetworkHeading,
            style = MaterialTheme.typography.titleSmall,
            color = MariaColors.InkPrimary
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            snapshot.wallets.forEachIndexed { idx, w ->
                FilterChip(
                    selected = idx == selectedWalletIdx,
                    onClick = { onSelectWallet(idx) },
                    label = { Text("${w.label} • ${w.network}", maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MariaColors.ElectricViolet.copy(alpha = 0.28f),
                        selectedLabelColor = MariaColors.InkPrimary
                    ),
                    modifier = Modifier.testTag("pass_wallet_chip_${w.key.lowercase(Locale.US)}")
                )
            }
        }
        snapshot.wallets.getOrNull(selectedWalletIdx)?.let { w ->
            val hint = LiveRateConverter.networkHint(w.key, copy.lang)
            if (hint.isNotBlank()) {
                Text(text = hint, style = MaterialTheme.typography.bodySmall, color = MariaColors.InkSecondary)
            }
        }
    }
}

@Composable
private fun StepPayTransfer(
    order: PurchaseOrder?,
    wallet: WalletOption?,
    quote: PlanQuote?,
    lnBusy: Boolean,
    lnResult: PassActionResult?,
    copy: AccessWizardCopy,
    onCopyText: (String, String) -> Unit,
    onShowQr: (String, String) -> Unit,
    onGenerateLnInvoice: () -> Unit,
    onOpenLnWallet: (String) -> Unit
) {
    val activeWalletKey = order?.walletKey ?: wallet?.key.orEmpty()
    val isLightning = activeWalletKey.equals("LIGHTNING_ADDRESS", ignoreCase = true)
    val address = order?.walletAddress ?: wallet?.address.orEmpty()
    val networkLabel = order?.networkLabel ?: wallet?.let { "${it.label} • ${it.network}" }.orEmpty()
    val coinText = order?.let { "${it.coinAmountText} ${it.coinSymbol}" }
        ?: quote?.takeIf { it.hasCoinPrice }?.let { "${it.formattedCoinAmount} ${it.coinSymbol}" }.orEmpty()
    val toman = order?.tomanAmount ?: quote?.tomanAmount ?: 0L
    val isPlaceholder = wallet?.isPlaceholder == true && address == wallet.address

    if (isLightning) {
        StepPayLightningCard(
            order = order,
            address = address,
            coinText = coinText,
            toman = toman,
            isPlaceholder = isPlaceholder,
            lnBusy = lnBusy,
            lnResult = lnResult,
            copy = copy,
            onCopyText = onCopyText,
            onShowQr = onShowQr,
            onGenerateLnInvoice = onGenerateLnInvoice,
            onOpenLnWallet = onOpenLnWallet
        )
        return
    }

    // Big calm payment card
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.EmeraldSignal, 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = order?.orderCode ?: networkLabel,
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold),
                    color = MariaColors.LuminousCyan
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MariaColors.ElectricViolet.copy(alpha = 0.2f)
                ) {
                    Text(
                        text = networkLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MariaColors.InkPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Amount row
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MariaColors.SurfaceElevated,
                border = BorderStroke(1.dp, MariaColors.EmeraldSignal.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = copy.exactAmountLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.InkMuted
                        )
                        Text(
                            text = coinText.ifBlank { "—" },
                            style = MaterialTheme.typography.headlineSmall.copy(fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold),
                            color = MariaColors.EmeraldSignal
                        )
                        if (copy.showToman && toman > 0) {
                            Text(
                                text = "≈ ${LiveRateConverter.formatToman(toman)} تومان",
                                style = MaterialTheme.typography.labelSmall,
                                color = MariaColors.LuminousCyan
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = copy.uniqueDigitsHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.InkSecondary
                        )
                    }
                    IconButton(
                        onClick = {
                            val rawAmt = order?.coinAmountText ?: quote?.formattedCoinAmount.orEmpty()
                            if (rawAmt.isNotBlank()) onCopyText(rawAmt, rawAmt)
                        },
                        modifier = Modifier.testTag("pass_copy_exact_amount")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy amount", tint = MariaColors.EmeraldSignal)
                    }
                }
            }

            // Receiving address box
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MariaColors.SurfaceElevated,
                border = BorderStroke(1.dp, if (isPlaceholder) MariaColors.AmberWarn.copy(alpha = 0.6f) else MariaColors.BorderHairline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = copy.destinationAddressLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MariaColors.InkMuted
                    )
                    Text(
                        text = address,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MariaColors.InkPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onCopyText(address, copy.copiedAddress) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MariaColors.LuminousCyan,
                                contentColor = MariaColors.ObsidianBg
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pass_copy_wallet_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(copy.copyAddress, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { onShowQr(networkLabel, address) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pass_wallet_qr_button")
                        ) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("QR")
                        }
                    }
                    if (isPlaceholder) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                            Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = MariaColors.AmberWarn, modifier = Modifier.size(16.dp))
                            Text(
                                text = S.passWalletPlaceholderNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MariaColors.AmberWarn
                            )
                        }
                    }
                }
            }
        }
    }

    // Concise Iranian exchange helper
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.BorderHairline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = copy.exchangeGuideTitle,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MariaColors.InkPrimary
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                copy.exchanges.forEach { name ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MariaColors.LuminousCyan.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = name,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MariaColors.LuminousCyan,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            Text(
                text = String.format(copy.exchangeGuideBodyFmt, networkLabel),
                style = MaterialTheme.typography.bodySmall,
                color = MariaColors.InkSecondary
            )
        }
    }
}

@Composable
private fun StepPayLightningCard(
    order: PurchaseOrder?,
    address: String,
    coinText: String,
    toman: Long,
    isPlaceholder: Boolean,
    lnBusy: Boolean,
    lnResult: PassActionResult?,
    copy: AccessWizardCopy,
    onCopyText: (String, String) -> Unit,
    onShowQr: (String, String) -> Unit,
    onGenerateLnInvoice: () -> Unit,
    onOpenLnWallet: (String) -> Unit
) {
    val invoice = order?.lightningInvoice.orEmpty()
    val hasInvoice = invoice.isNotBlank()

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.AmberWarn, 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, tint = MariaColors.AmberWarn, modifier = Modifier.size(20.dp))
                    Text(
                        text = copy.lnTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MariaColors.InkPrimary
                    )
                }
                order?.orderCode?.let { code ->
                    Text(
                        text = code,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold),
                        color = MariaColors.LuminousCyan
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MariaColors.SurfaceElevated,
                border = BorderStroke(1.dp, MariaColors.AmberWarn.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = copy.lnAmountLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MariaColors.InkMuted
                    )
                    Text(
                        text = coinText.ifBlank { "—" },
                        style = MaterialTheme.typography.headlineSmall.copy(fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold),
                        color = MariaColors.AmberWarn
                    )
                    if (copy.showToman && toman > 0) {
                        Text(
                            text = "≈ ${LiveRateConverter.formatToman(toman)} تومان",
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.LuminousCyan
                        )
                    }
                    Text(
                        text = address,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MariaColors.InkSecondary
                    )
                }
            }

            if (isPlaceholder) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = MariaColors.AmberWarn, modifier = Modifier.size(16.dp))
                    Text(
                        text = copy.lnNotConfigured,
                        style = MaterialTheme.typography.labelSmall,
                        color = MariaColors.AmberWarn
                    )
                }
            } else {
                Button(
                    onClick = onGenerateLnInvoice,
                    enabled = !lnBusy && order != null,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MariaColors.AmberWarn,
                        contentColor = MariaColors.ObsidianBg
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pass_ln_generate_invoice_button")
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            lnBusy -> copy.lnCreating
                            hasInvoice -> copy.lnRefreshInvoice
                            else -> copy.lnGenerateInvoice
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            lnResult?.let { res ->
                val (msg, c) = when (res) {
                    is PassActionResult.Success -> res.message to MariaColors.EmeraldSignal
                    is PassActionResult.Error -> res.message to MariaColors.CoralError
                }
                Text(text = msg, style = MaterialTheme.typography.bodySmall, color = c)
            }

            if (hasInvoice) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MariaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, MariaColors.EmeraldSignal.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (order?.zapRequestEventId?.isNotBlank() == true) copy.lnZapReady else copy.lnInvoiceReady,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MariaColors.EmeraldSignal
                        )
                        Text(
                            text = invoice,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MariaColors.InkPrimary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Button(
                            onClick = { onOpenLnWallet(invoice) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MariaColors.EmeraldSignal,
                                contentColor = MariaColors.ObsidianBg
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pass_ln_open_wallet_button")
                        ) {
                            Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(copy.lnOpenWallet, fontWeight = FontWeight.SemiBold)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onCopyText(invoice, copy.lnInvoiceCopied) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("pass_ln_copy_invoice_button")
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(copy.lnCopyInvoice, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = { onShowQr("Lightning / Sats", invoice) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("pass_ln_qr_button")
                            ) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("QR")
                            }
                        }
                    }
                }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.BorderHairline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = copy.lnWalletsTitle,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MariaColors.InkPrimary
            )
            Text(
                text = copy.lnWalletsBody,
                style = MaterialTheme.typography.bodySmall,
                color = MariaColors.InkSecondary
            )
        }
    }
}

@Composable
private fun StepConfirmActivate(
    snapshot: AccessPassSnapshot,
    txHashInput: String,
    onTxHashChange: (String) -> Unit,
    lnBusy: Boolean,
    lnResult: PassActionResult?,
    onVerifyLightning: () -> Unit,
    nostrBusy: Boolean,
    nostrResult: PassActionResult?,
    licenseInput: String,
    onLicenseInputChange: (String) -> Unit,
    licenseResult: PassActionResult?,
    showAdvanced: Boolean,
    onToggleAdvanced: () -> Unit,
    copy: AccessWizardCopy,
    onCopyText: (String, String) -> Unit,
    onSendClaim: () -> Unit,
    onSyncPass: () -> Unit,
    onActivateLicense: () -> Unit,
    onCancelOrder: (String) -> Unit
) {
    val str = S

    // Single calm beginner-proof card: NO TxHash required!
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.EmeraldSignal, 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = copy.confirmTitle,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MariaColors.InkPrimary
            )
            Text(
                text = copy.confirmSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MariaColors.InkSecondary
            )
            snapshot.activeOrder?.let { ord ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MariaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = ord.orderCode,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold),
                            color = MariaColors.LuminousCyan
                        )
                        Text(
                            text = "${ord.coinAmountText} ${ord.coinSymbol}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold),
                            color = MariaColors.EmeraldSignal
                        )
                    }
                }
                if (ord.walletKey.equals("LIGHTNING_ADDRESS", ignoreCase = true) && ord.lightningInvoice.isNotBlank()) {
                    if (ord.lightningSettled) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MariaColors.EmeraldSignal, modifier = Modifier.size(18.dp))
                            Text(
                                text = copy.lnSettledLabel,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MariaColors.EmeraldSignal
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = onVerifyLightning,
                            enabled = !lnBusy,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pass_ln_verify_button")
                        ) {
                            Icon(Icons.Rounded.Bolt, contentDescription = null, tint = MariaColors.AmberWarn, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(text = if (lnBusy) copy.lnCheckingLabel else copy.lnVerifyButton)
                        }
                    }
                    lnResult?.let { res ->
                        val (msg, c) = when (res) {
                            is PassActionResult.Success -> res.message to MariaColors.EmeraldSignal
                            is PassActionResult.Error -> res.message to MariaColors.AmberWarn
                        }
                        Text(text = msg, style = MaterialTheme.typography.bodySmall, color = c)
                    }
                }
            }
            if (!snapshot.isNostrLedgerConfigured) {
                Text(text = str.pass.nostrNotConfigured, style = MaterialTheme.typography.bodySmall, color = MariaColors.AmberWarn)
            }
            if (snapshot.lastNostrStatus.isNotBlank()) {
                Text(text = snapshot.lastNostrStatus, style = MaterialTheme.typography.labelSmall, color = MariaColors.LuminousCyan)
            }
            Button(
                onClick = onSendClaim,
                enabled = !nostrBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MariaColors.EmeraldSignal,
                    contentColor = MariaColors.ObsidianBg
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pass_nostr_claim_button")
            ) {
                Icon(Icons.Rounded.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(text = copy.notifyAndCheckButton, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = onSyncPass,
                enabled = !nostrBusy,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pass_nostr_sync_button")
            ) {
                Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(copy.checkAgainButton)
            }
            nostrResult?.let { res ->
                val (msg, c) = when (res) {
                    is PassActionResult.Success -> res.message to MariaColors.EmeraldSignal
                    is PassActionResult.Error -> res.message to MariaColors.CoralError
                }
                Text(text = msg, style = MaterialTheme.typography.bodySmall, color = c)
            }
            snapshot.activeOrder?.let { ord ->
                TextButton(
                    onClick = { onCancelOrder(ord.orderCode) },
                    modifier = Modifier.testTag("pass_cancel_order_button")
                ) {
                    Text(String.format(copy.cancelOrderFmt, ord.orderCode), color = MariaColors.CoralError)
                }
            }
        }
    }

    // Recent Orders
    OrderHistoryList(orders = snapshot.orders, copy = copy)

    // Collapsible Advanced / Manual Token section (keeps normal buyers calm!)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.BorderHairline)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleAdvanced)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = copy.advancedTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MariaColors.InkSecondary
                )
                Icon(
                    imageVector = if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MariaColors.InkMuted
                )
            }
            if (showAdvanced) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${str.passDeviceIdLabel}: ${snapshot.deviceCode}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MariaColors.InkPrimary
                        )
                        IconButton(onClick = { onCopyText(snapshot.deviceCode, snapshot.deviceCode) }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy Device ID", tint = MariaColors.LuminousCyan, modifier = Modifier.size(16.dp))
                        }
                    }
                    if (snapshot.deviceNostrPubkeyHex.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Key: ${snapshot.deviceNostrPubkeyHex.take(16)}...",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = MariaColors.InkSecondary
                            )
                            IconButton(
                                onClick = { onCopyText(snapshot.deviceNostrPubkeyHex, str.pass.nostrCopyDevKey) },
                                modifier = Modifier.testTag("pass_copy_device_nostr_pub")
                            ) {
                                Icon(Icons.Rounded.Key, contentDescription = str.pass.nostrCopyDevKey, tint = MariaColors.ElectricViolet, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    OutlinedTextField(
                        value = txHashInput,
                        onValueChange = onTxHashChange,
                        singleLine = true,
                        placeholder = { Text(copy.optionalTxPlaceholder) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MariaColors.LuminousCyan,
                            unfocusedBorderColor = MariaColors.BorderHairline,
                            focusedTextColor = MariaColors.InkPrimary,
                            unfocusedTextColor = MariaColors.InkPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pass_nostr_tx_input")
                    )
                    OutlinedTextField(
                        value = licenseInput,
                        onValueChange = onLicenseInputChange,
                        placeholder = { Text("MRL1.payload.signature") },
                        maxLines = 2,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MariaColors.EmeraldSignal,
                            unfocusedBorderColor = MariaColors.BorderHairline,
                            focusedTextColor = MariaColors.InkPrimary,
                            unfocusedTextColor = MariaColors.InkPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pass_license_input")
                    )
                    Button(
                        onClick = onActivateLicense,
                        enabled = licenseInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MariaColors.EmeraldSignal,
                            contentColor = MariaColors.ObsidianBg
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pass_activate_button")
                    ) {
                        Text(str.passActivateButton)
                    }
                    licenseResult?.let { res ->
                        val (msg, c) = when (res) {
                            is PassActionResult.Success -> res.message to MariaColors.EmeraldSignal
                            is PassActionResult.Error -> res.message to MariaColors.CoralError
                        }
                        Text(text = msg, style = MaterialTheme.typography.bodySmall, color = c)
                    }
                }
            }
        }
    }
}

@Composable
private fun InviteModeContent(
    snapshot: AccessPassSnapshot,
    friendCodeInput: String,
    onFriendCodeChange: (String) -> Unit,
    inviteResult: PassActionResult?,
    onShareInvite: () -> Unit,
    onCopyText: (String, String) -> Unit,
    onRedeemInvite: () -> Unit,
    copy: AccessWizardCopy
) {
    val str = S

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.LuminousCyan, 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(text = str.passYourInviteCode, style = MaterialTheme.typography.labelLarge, color = MariaColors.InkSecondary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = snapshot.inviteCode,
                    style = MaterialTheme.typography.headlineSmall.copy(fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold),
                    color = MariaColors.LuminousCyan
                )
                IconButton(
                    onClick = { onCopyText(snapshot.inviteCode, snapshot.inviteCode) },
                    modifier = Modifier.testTag("pass_copy_invite_code")
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy invite code", tint = MariaColors.InkPrimary)
                }
            }
            Button(
                onClick = onShareInvite,
                colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet, contentColor = Color.White),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pass_share_invite_button")
            ) {
                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(str.passShareInviteButton, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val ratio = (snapshot.referralDaysEarned.toFloat() / snapshot.maxReferralBonusDays.coerceAtLeast(1)).coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = String.format(str.passInviteProgressFmt, snapshot.referralDaysEarned, snapshot.maxReferralBonusDays),
                    style = MaterialTheme.typography.labelMedium,
                    color = MariaColors.EmeraldSignal
                )
                LinearProgressIndicator(
                    progress = { ratio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = MariaColors.EmeraldSignal,
                    trackColor = MariaColors.BorderHairline
                )
            }
            Text(text = str.passInviteHowItWorks, style = MaterialTheme.typography.bodySmall, color = MariaColors.InkSecondary)
        }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.BorderHairline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(text = str.passRedeemFriendLabel, style = MaterialTheme.typography.titleSmall, color = MariaColors.InkPrimary)
            if (snapshot.hasRedeemedFriendCode) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MariaColors.EmeraldSignal, modifier = Modifier.size(18.dp))
                    Text(text = str.passAlreadyRedeemed, style = MaterialTheme.typography.bodySmall, color = MariaColors.EmeraldSignal)
                }
            } else {
                OutlinedTextField(
                    value = friendCodeInput,
                    onValueChange = onFriendCodeChange,
                    singleLine = true,
                    placeholder = { Text(str.passRedeemHint) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MariaColors.LuminousCyan,
                        unfocusedBorderColor = MariaColors.BorderHairline,
                        focusedTextColor = MariaColors.InkPrimary,
                        unfocusedTextColor = MariaColors.InkPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pass_friend_code_input")
                )
                Button(
                    onClick = onRedeemInvite,
                    enabled = friendCodeInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = MariaColors.LuminousCyan, contentColor = MariaColors.ObsidianBg),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pass_redeem_button")
                ) {
                    Text(str.passRedeemButton)
                }
            }
            inviteResult?.let { res ->
                val (msg, c) = when (res) {
                    is PassActionResult.Success -> res.message to MariaColors.EmeraldSignal
                    is PassActionResult.Error -> res.message to MariaColors.CoralError
                }
                Text(text = msg, style = MaterialTheme.typography.bodySmall, color = c)
            }
        }
    }

    // Subtle device code footer
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "${str.passDeviceIdLabel}: ${snapshot.deviceCode}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
            color = MariaColors.InkMuted
        )
        TextButton(onClick = { onCopyText(snapshot.deviceCode, snapshot.deviceCode) }) {
            Text(copy.copyShort, color = MariaColors.LuminousCyan, style = MaterialTheme.typography.labelSmall)
        }
    }
}
