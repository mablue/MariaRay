package com.mariaray.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.core.access.LiveRateConverter
import com.mariaray.app.core.access.LiveRateSnapshot
import com.mariaray.app.core.access.OrderStatus
import com.mariaray.app.core.access.PassActionResult
import com.mariaray.app.core.access.PlanQuote
import com.mariaray.app.core.access.PurchaseOrder
import com.mariaray.app.ui.i18n.AccessWizardCopy
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors

@Composable
fun LiveRateBar(
    rates: LiveRateSnapshot,
    manualUsdtToman: Double,
    copy: AccessWizardCopy,
    onRefresh: () -> Unit,
    onSaveManualRate: (String) -> PassActionResult
) {
    var showManualInput by remember { mutableStateOf(false) }
    var manualText by remember(manualUsdtToman) {
        mutableStateOf(if (manualUsdtToman > 0) manualUsdtToman.toLong().toString() else "")
    }
    var manualMsg by remember { mutableStateOf<PassActionResult?>(null) }

    val showToman = copy.showToman
    val effectiveToman = if (rates.usdtToman > 1_000.0) rates.usdtToman else manualUsdtToman
    val hasGlobalRates = rates.usdPrices.size > 1
    val badgeText = when {
        showToman && rates.usdtToman > 1_000.0 -> rates.sourceLabel.ifBlank { "Live" }
        showToman && manualUsdtToman > 1_000.0 -> copy.manualLabel
        !showToman && hasGlobalRates -> rates.sourceLabel.ifBlank { "Live" }
        else -> copy.offlineLabel
    }
    val badgeColor = when {
        showToman && rates.usdtToman > 1_000.0 -> MariaColors.EmeraldSignal
        showToman && manualUsdtToman > 1_000.0 -> MariaColors.LuminousCyan
        !showToman && hasGlobalRates -> MariaColors.EmeraldSignal
        else -> MariaColors.AmberWarn
    }
    val headlineText = when {
        showToman && effectiveToman > 1_000.0 -> {
            val fmt = LiveRateConverter.formatToman(effectiveToman.toLong())
            "۱ تتر ≈ $fmt تومان"
        }
        !showToman && hasGlobalRates -> {
            val parts = buildList {
                rates.usdPrices["BTC"]?.takeIf { it > 0 }?.let {
                    add("BTC $${LiveRateConverter.formatToman(it.toLong())}")
                }
                rates.usdPrices["TON"]?.takeIf { it > 0 }?.let {
                    add("TON $${String.format(java.util.Locale.US, "%.2f", it)}")
                }
                rates.usdPrices["SOL"]?.takeIf { it > 0 }?.let {
                    add("SOL $${String.format(java.util.Locale.US, "%.1f", it)}")
                }
            }
            if (parts.isNotEmpty()) parts.joinToString(" • ") else copy.liveRateLabelGlobal
        }
        else -> copy.liveRateUnavailable
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MariaColors.SurfaceElevated,
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CurrencyExchange,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Column {
                        Text(
                            text = headlineText,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MariaColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeColor
                        )
                    }
                }
                if (showToman) {
                    TextButton(
                        onClick = { showManualInput = !showManualInput },
                        modifier = Modifier.testTag("pass_toggle_manual_rate")
                    ) {
                        Text(
                            text = copy.manualLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MariaColors.LuminousCyan
                        )
                    }
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !rates.isLoading,
                    modifier = Modifier.testTag("pass_refresh_rates")
                ) {
                    if (rates.isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MariaColors.LuminousCyan
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = copy.refreshRatesCd,
                            tint = MariaColors.LuminousCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            if (showToman && showManualInput) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = manualText,
                        onValueChange = { manualText = it.filter { ch -> ch.isDigit() } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = { Text(copy.manualPlaceholder) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MariaColors.LuminousCyan,
                            unfocusedBorderColor = MariaColors.BorderHairline,
                            focusedTextColor = MariaColors.InkPrimary,
                            unfocusedTextColor = MariaColors.InkPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pass_manual_rate_input")
                    )
                    Button(
                        onClick = { manualMsg = onSaveManualRate(manualText) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MariaColors.LuminousCyan,
                            contentColor = MariaColors.ObsidianBg
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("pass_manual_rate_save")
                    ) {
                        Text(copy.saveShort)
                    }
                }
                manualMsg?.let { res ->
                    val (msg, c) = when (res) {
                        is PassActionResult.Success -> res.message to MariaColors.EmeraldSignal
                        is PassActionResult.Error -> res.message to MariaColors.CoralError
                    }
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = c,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun QuoteSummaryCard(
    quote: PlanQuote,
    planLabel: String,
    walletNetworkHint: String,
    isPersian: Boolean,
    onCopyAmount: () -> Unit,
    onStartOrder: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MariaColors.ElectricViolet.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, MariaColors.ElectricViolet.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isPersian) "مبلغ دقیق برای واریز ($planLabel)" else "Exact amount to send ($planLabel)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MariaColors.InkSecondary
                    )
                    Text(
                        text = if (quote.hasCoinPrice) "${quote.formattedCoinAmount} ${quote.coinSymbol}" else "—",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MariaColors.EmeraldSignal
                    )
                    if (quote.hasTomanRate) {
                        Text(
                            text = if (isPersian) {
                                "تقریباً ${quote.formattedToman} تومان" + if (quote.isManualToman) " (نرخ دستی)" else ""
                            } else {
                                "≈ ${quote.formattedToman} Toman" + if (quote.isManualToman) " (manual)" else ""
                            },
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MariaColors.LuminousCyan
                        )
                    }
                }
                IconButton(
                    onClick = onCopyAmount,
                    enabled = quote.hasCoinPrice,
                    modifier = Modifier.testTag("pass_copy_exact_amount")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = if (isPersian) "کپی مبلغ دقیق" else "Copy exact amount",
                        tint = MariaColors.EmeraldSignal,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (walletNetworkHint.isNotBlank()) {
                Text(
                    text = walletNetworkHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MariaColors.InkSecondary
                )
            }
            Button(
                onClick = onStartOrder,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MariaColors.EmeraldSignal,
                    contentColor = MariaColors.ObsidianBg
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pass_start_order_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.ReceiptLong,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (isPersian) "ثبت سفارش و نمایش مراحل واریز" else "Create Order & Payment Steps")
            }
        }
    }
}

@Composable
fun IranianExchangeGuideCard(isPersian: Boolean) {
    val exchanges = remember(isPersian) {
        if (isPersian) listOf("نوبیتکس", "بیت‌پین", "والکس", "رمزینکس", "تبدیل")
        else listOf("Nobitex", "Bitpin", "Wallex", "Ramzinex", "Tabdeal")
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MariaColors.SurfaceElevated,
        border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AccountBalanceWallet,
                    contentDescription = null,
                    tint = MariaColors.LuminousCyan,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (isPersian) "راهنمای ساده خرید از صرافی‌های ایرانی" else "Easy Guide (Iranian Exchanges)",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MariaColors.InkPrimary
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                exchanges.forEach { name ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MariaColors.LuminousCyan.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.35f))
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
            GuideStepRow(
                step = "۱",
                text = if (isPersian) {
                    "در یکی از صرافی‌های بالا با کارت بانکی، معادل تومانِ پلن، تتر (USDT) یا ارز انتخابی بخرید."
                } else {
                    "Buy the shown Toman equivalent in USDT (or selected coin) on Nobitex, Bitpin, Wallex, Ramzinex, or Tabdeal."
                }
            )
            GuideStepRow(
                step = "۲",
                text = if (isPersian) {
                    "در بخش برداشت صرافی، آدرس و مبلغ دقیق را کپی کنید و همان شبکه انتخاب‌شده (مثلاً TON یا BEP20 یا TRC20) را بزنید."
                } else {
                    "Open Withdraw on your exchange, paste the copied address, and match the exact network (TON / BEP20 / TRC20)."
                }
            )
            GuideStepRow(
                step = "۳",
                text = if (isPersian) {
                    "کد پیگیری تراکنش (TxHash) را در سفارش پایین ثبت کرده و «ارسال درخواست رمزنگاری‌شده» را بزنید؛ سپس «استعلام و همگام‌سازی»."
                } else {
                    "Save your TxHash in the active order below, tap Send Encrypted Claim, then tap Sync Pass after confirmation."
                }
            )
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = MariaColors.AmberWarn,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (isPersian) {
                        "دقت کنید کارمزد برداشت صرافی از مبلغ کم نشود تا دقیقاً همان مبلغ پلن به مقصد برسد. ارزان‌ترین شبکه‌ها معمولاً TON و BEP20 هستند."
                    } else {
                        "Account for exchange withdrawal fee so the exact plan amount arrives. TON and BEP20 usually have the lowest fees."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MariaColors.AmberWarn
                )
            }
        }
    }
}

@Composable
private fun GuideStepRow(step: String, text: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = MariaColors.ElectricViolet.copy(alpha = 0.25f)
        ) {
            Text(
                text = step,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MariaColors.InkPrimary,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MariaColors.InkSecondary,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun ActiveOrderCard(
    order: PurchaseOrder,
    isPersian: Boolean,
    onCopyText: (String, String) -> Unit,
    onSaveTxHash: (String, String) -> Unit,
    onCancelOrder: (String) -> Unit
) {
    var txInput by remember(order.orderCode, order.txHash) { mutableStateOf(order.txHash) }
    val statusColor = when (order.status) {
        OrderStatus.VERIFIED -> MariaColors.EmeraldSignal
        OrderStatus.CLAIM_SENT -> MariaColors.LuminousCyan
        OrderStatus.PENDING_TRANSFER -> MariaColors.AmberWarn
        OrderStatus.CANCELLED -> MariaColors.InkMuted
    }
    val statusLabel = when (order.status) {
        OrderStatus.VERIFIED -> if (isPersian) "تأیید شده" else "Verified"
        OrderStatus.CLAIM_SENT -> if (isPersian) "درخواست ارسال شد" else "Claim sent"
        OrderStatus.PENDING_TRANSFER -> if (isPersian) "منتظر واریز" else "Awaiting transfer"
        OrderStatus.CANCELLED -> if (isPersian) "لغو شده" else "Cancelled"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MariaColors.SurfaceElevated,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    Icon(
                        imageVector = if (order.status == OrderStatus.VERIFIED) Icons.Rounded.CheckCircle else Icons.Rounded.ReceiptLong,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = order.orderCode,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MariaColors.InkPrimary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(
                text = "${order.planLabel} • ${order.coinAmountText} ${order.coinSymbol} • ${order.networkLabel}" +
                    if (order.tomanAmount > 0) " (≈ ${LiveRateConverter.formatToman(order.tomanAmount)} ${if (isPersian) "تومان" else "Toman"})" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MariaColors.InkPrimary
            )
            OutlinedTextField(
                value = txInput,
                onValueChange = { txInput = it },
                singleLine = true,
                placeholder = { Text(if (isPersian) "کد پیگیری تراکنش (TxHash) را اینجا بچسبانید" else "Paste exchange TxHash here") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MariaColors.LuminousCyan,
                    unfocusedBorderColor = MariaColors.BorderHairline,
                    focusedTextColor = MariaColors.InkPrimary,
                    unfocusedTextColor = MariaColors.InkPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pass_active_order_tx_input")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onSaveTxHash(order.orderCode, txInput)
                        onCopyText(txInput, if (isPersian) "کد پیگیری ذخیره و کپی شد" else "TxHash saved & copied")
                    },
                    enabled = txInput.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("pass_save_tx_button")
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isPersian) "ذخیره TxHash" else "Save TxHash", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onCancelOrder(order.orderCode) },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("pass_cancel_order_button")
                ) {
                    Icon(Icons.Rounded.Cancel, contentDescription = null, modifier = Modifier.size(16.dp), tint = MariaColors.CoralError)
                    Spacer(Modifier.width(4.dp))
                    Text(if (isPersian) "لغو سفارش" else "Cancel", color = MariaColors.CoralError, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun OrderHistoryList(
    orders: List<PurchaseOrder>,
    copy: AccessWizardCopy
) {
    val history = orders.filter { it.status == OrderStatus.VERIFIED || it.status == OrderStatus.CANCELLED }.take(3)
    if (history.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = copy.recentOrders,
            style = MaterialTheme.typography.labelSmall,
            color = MariaColors.InkMuted
        )
        history.forEach { ord ->
            val c = if (ord.status == OrderStatus.VERIFIED) MariaColors.EmeraldSignal else MariaColors.InkMuted
            val st = if (ord.status == OrderStatus.VERIFIED) copy.statusVerified else copy.statusCancelled
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${ord.orderCode} • ${ord.coinAmountText} ${ord.coinSymbol}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = MariaColors.InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.height(0.dp))
                Text(
                    text = st,
                    style = MaterialTheme.typography.labelSmall,
                    color = c
                )
            }
        }
    }
}
