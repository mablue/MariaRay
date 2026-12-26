package com.mariaray.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.core.access.AccessPassSnapshot
import com.mariaray.app.core.access.AccessPlan
import com.mariaray.app.core.access.LiveRateSnapshot
import com.mariaray.app.core.access.PassActionResult
import com.mariaray.app.core.access.PlanQuote
import com.mariaray.app.core.access.PurchaseOrder
import com.mariaray.app.core.access.WalletOption
import com.mariaray.app.ui.components.DonateWalletsSection
import com.mariaray.app.ui.components.QrCodeDialog
import com.mariaray.app.ui.components.donationCopyFor
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.MariaColors

/**
 * MariaRay is 100% free & unlimited with zero trial restrictions and zero paywalls.
 * Nostr is strictly reserved for the Mesh & Communications tab.
 * This screen hosts only optional, voluntary donations & app sharing.
 */
@Composable
fun AccessPassWizardScreen(
    snapshot: AccessPassSnapshot,
    @Suppress("UNUSED_PARAMETER") rates: LiveRateSnapshot,
    onBack: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onRefreshRates: suspend (Boolean) -> Unit,
    @Suppress("UNUSED_PARAMETER") onSaveManualRate: (String) -> PassActionResult,
    @Suppress("UNUSED_PARAMETER") onCreateOrder: (AccessPlan, WalletOption, PlanQuote) -> PurchaseOrder?,
    @Suppress("UNUSED_PARAMETER") onUpdateOrderTxHash: (String, String) -> Unit,
    @Suppress("UNUSED_PARAMETER") onCancelOrder: (String) -> Unit,
    @Suppress("UNUSED_PARAMETER") onGenerateLightningInvoice: suspend (String) -> PassActionResult,
    @Suppress("UNUSED_PARAMETER") onVerifyLightningOrder: suspend (String) -> PassActionResult,
    onShareInvite: () -> Unit,
    onCopyText: (String, String) -> Unit,
    @Suppress("UNUSED_PARAMETER") onRedeemInvite: (String) -> PassActionResult,
    @Suppress("UNUSED_PARAMETER") onActivateLicense: (String) -> PassActionResult,
    @Suppress("UNUSED_PARAMETER") onSyncNostr: suspend () -> PassActionResult,
    @Suppress("UNUSED_PARAMETER") onSubmitNostrClaim: suspend (String, String, String, String, String, Long) -> PassActionResult,
    modifier: Modifier = Modifier
) {
    val str = S
    val donateCopy = remember(str.languageCode) { donationCopyFor(str.languageCode) }
    var qrWalletAddress by remember { mutableStateOf<Pair<String, String>?>(null) }

    BackHandler(onBack = onBack)

    val (freeTitle, freeSubtitle, shareLabel) = when (str.languageCode) {
        "fa" -> Triple(
            "کاملاً رایگان و نامحدود",
            "تمام امکانات بدون محدودیت ۷ روزه یا لایسنس در دسترس است. ناسترو فقط در تب مش و ارتباطات استفاده می‌شود.",
            "اشتراک‌گذاری MariaRay با دوستان"
        )
        "ar" -> Triple(
            "مجاني بالكامل وبلا حدود",
            "جميع الميزات متاحة دون تجربة ٧ أيام أو ترخيص. يُستخدم Nostr فقط في تبويب الشبكة والمراسلات.",
            "مشاركة MariaRay مع الأصدقاء"
        )
        "ru" -> Triple(
            "Полностью бесплатно",
            "Все функции доступны без ограничений и лицензий. Nostr используется только во вкладке Mesh.",
            "Поделиться MariaRay"
        )
        "tr" -> Triple(
            "Tamamen Ücretsiz ve Sınırsız",
            "Tüm özellikler süre sınırı veya lisans olmadan açıktır. Nostr yalnızca Mesh sekmesinde kullanılır.",
            "MariaRay'i Paylaş"
        )
        "zh" -> Triple(
            "完全免费且无限制",
            "所有功能均可免费无限使用，无试用期或付费墙。Nostr 仅用于 Mesh 聊天标签页。",
            "分享 MariaRay"
        )
        else -> Triple(
            "Completely Free & Unlimited",
            "Every feature is unlocked forever with no trial or paywall. Nostr is used solely in the Mesh & Chat tab.",
            "Share MariaRay with Friends"
        )
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("wizard_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = MariaColors.InkPrimary
                    )
                }
                Text(
                    text = donateCopy.tabLabel,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MariaColors.InkPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MariaColors.EmeraldSignal.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, MariaColors.EmeraldSignal.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = if (str.languageCode == "fa") "رایگان" else "FREE",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MariaColors.EmeraldSignal,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        maxLines = 1
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Free & Unlimited reassurance card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MariaColors.GlassSurface,
                    border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.EmeraldSignal, 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MariaColors.EmeraldSignal.copy(alpha = 0.16f),
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Verified,
                                        contentDescription = freeTitle,
                                        tint = MariaColors.EmeraldSignal,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = freeTitle,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MariaColors.InkPrimary
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = freeSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MariaColors.InkSecondary
                                )
                            }
                        }

                        Button(
                            onClick = onShareInvite,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MariaColors.ElectricViolet,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pass_share_invite_button")
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(shareLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                // Voluntary donation wallets (all 8 real public addresses from assets/wallets.txt)
                DonateWalletsSection(
                    wallets = snapshot.wallets,
                    languageCode = str.languageCode,
                    onCopyText = onCopyText,
                    onShowQr = { title, addr -> qrWalletAddress = title to addr }
                )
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
