package com.mariaray.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CurrencyBitcoin
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material.icons.rounded.Wallet
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.core.access.WalletOption
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors

data class DonationCopy(
    val tabLabel: String,
    val heroTitle: String,
    val heroBody: String,
    val networkWarning: String,
    val copiedFmt: String,
    val copyCd: String,
    val qrCd: String,
    val emptyLabel: String,
    val thanksFooter: String
)

fun donationCopyFor(languageCode: String): DonationCopy {
    val code = languageCode.lowercase()
    return when {
        code.startsWith("fa") -> DonationCopy(
            tabLabel = "حمایت",
            heroTitle = "حمایت داوطلبانه از ماریا ری",
            heroBody = "اگر ماریا ری برایتان مفید بوده، با هر مبلغ دلخواه می‌توانید از توسعه و نگهداری آن حمایت کنید. بدون نیاز به ثبت‌نام یا ارسال کد پیگیری.",
            networkWarning = "حتماً هنگام انتقال، شبکه را دقیقاً مطابق برچسب همان کیف پول انتخاب کنید.",
            copiedFmt = "آدرس %1\$s کپی شد",
            copyCd = "کپی آدرس",
            qrCd = "نمایش QR",
            emptyLabel = "هنوز آدرس کیف پولی تنظیم نشده است.",
            thanksFooter = "ممنون از همراهی و حمایت شما"
        )
        code.startsWith("ar") -> DonationCopy(
            tabLabel = "دعم",
            heroTitle = "ادعم تطوير MariaRay",
            heroBody = "إذا كان التطبيق مفيداً لك، يمكنك دعم استمرار تطويره بأي مبلغ اختياري. بدون تسجيل دخول أو إرسال رقم عملية.",
            networkWarning = "تأكد دائماً من اختيار نفس الشبكة الموضحة بجانب العنوان قبل التحويل.",
            copiedFmt = "تم نسخ عنوان %1\$s",
            copyCd = "نسخ العنوان",
            qrCd = "عرض رمز QR",
            emptyLabel = "لا توجد عناوين محافظ مضافة بعد.",
            thanksFooter = "شكراً لدعمك وتقديرك"
        )
        code.startsWith("tr") -> DonationCopy(
            tabLabel = "Destek",
            heroTitle = "MariaRay'i Destekle",
            heroBody = "Uygulama işinize yaradıysa istediğiniz miktarda gönüllü bağışla geliştirmeye katkıda bulunabilirsiniz. Hesap veya TxHash gerekmez.",
            networkWarning = "Transfer öncesinde her zaman etiketlenen ağın birebir aynı olduğunu kontrol edin.",
            copiedFmt = "%1\$s adresi kopyalandı",
            copyCd = "Adresi kopyala",
            qrCd = "QR kodu göster",
            emptyLabel = "Henüz yapılandırılmış cüzdan adresi yok.",
            thanksFooter = "Desteğiniz için teşekkürler"
        )
        code.startsWith("ru") -> DonationCopy(
            tabLabel = "Донат",
            heroTitle = "Поддержать MariaRay",
            heroBody = "Если приложение оказалось полезным, вы можете добровольно поддержать разработку любой суммой. Без регистрации и отправки TxHash.",
            networkWarning = "Перед переводом обязательно убедитесь, что выбрана точно указанная сеть.",
            copiedFmt = "Адрес %1\$s скопирован",
            copyCd = "Копировать адрес",
            qrCd = "Показать QR",
            emptyLabel = "Адреса кошельков пока не настроены.",
            thanksFooter = "Спасибо за вашу поддержку"
        )
        code.startsWith("zh") -> DonationCopy(
            tabLabel = "支持",
            heroTitle = "自愿支持 MariaRay",
            heroBody = "如果应用对你有帮助，欢迎以任意金额支持持续维护与更新。无需登录，也无需提交交易哈希。",
            networkWarning = "转账前请务必核对所选网络与钱包标签完全一致。",
            copiedFmt = "已复制 %1\$s 地址",
            copyCd = "复制地址",
            qrCd = "显示二维码",
            emptyLabel = "暂未配置收款钱包地址。",
            thanksFooter = "感谢你的支持"
        )
        else -> DonationCopy(
            tabLabel = "Donate",
            heroTitle = "Support MariaRay",
            heroBody = "If MariaRay helps you reach the tools you need, you can send a voluntary tip of any amount to support ongoing updates. No login or TxHash needed.",
            networkWarning = "Always make sure your selected transfer network matches the label shown below.",
            copiedFmt = "%1\$s address copied",
            copyCd = "Copy address",
            qrCd = "Show QR code",
            emptyLabel = "No donation wallet addresses are configured yet.",
            thanksFooter = "Thank you for supporting the project"
        )
    }
}

private fun walletAccent(walletKey: String): Color = when {
    walletKey.startsWith("USDT") -> MariaColors.EmeraldSignal
    walletKey == "TON" -> MariaColors.LuminousCyan
    walletKey == "SOL" -> MariaColors.ElectricViolet
    walletKey == "BTC" -> MariaColors.AmberWarn
    walletKey == "LTC" -> Color(0xFF60A5FA)
    walletKey == "LIGHTNING_ADDRESS" -> MariaColors.AmberWarn
    else -> MariaColors.LuminousCyan
}

@Composable
fun DonateWalletsSection(
    wallets: List<WalletOption>,
    languageCode: String,
    onCopyText: (String, String) -> Unit,
    onShowQr: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val copy = remember(languageCode) { donationCopyFor(languageCode) }
    val activeWallets = remember(wallets) {
        wallets.filterNot { it.isPlaceholder }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Hero appreciation card
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MariaColors.GlassSurface,
            border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.KeywordRose, 0.55f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MariaColors.KeywordRose.copy(alpha = 0.14f),
                                MariaColors.ElectricViolet.copy(alpha = 0.10f),
                                Color.Transparent
                            )
                        )
                    )
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MariaColors.KeywordRose.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VolunteerActivism,
                            contentDescription = null,
                            tint = MariaColors.KeywordRose,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = copy.heroTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MariaColors.InkPrimary
                        )
                        Text(
                            text = copy.heroBody,
                            style = MaterialTheme.typography.bodySmall,
                            color = MariaColors.InkSecondary
                        )
                    }
                }
            }
        }

        Text(
            text = copy.networkWarning,
            style = MaterialTheme.typography.labelSmall,
            color = MariaColors.InkMuted,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        if (activeWallets.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MariaColors.GlassSurface,
                border = BorderStroke(1.dp, MariaColors.BorderHairline)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = copy.emptyLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MariaColors.InkSecondary
                    )
                }
            }
        } else {
            activeWallets.forEach { wallet ->
                val accent = walletAccent(wallet.key)
                val fullTitle = "${wallet.label} (${wallet.network})"
                val icon = when {
                    wallet.key == "BTC" -> Icons.Rounded.CurrencyBitcoin
                    wallet.key == "LIGHTNING_ADDRESS" -> Icons.Rounded.Bolt
                    else -> Icons.Rounded.Wallet
                }
                val copiedMsg = String.format(copy.copiedFmt, fullTitle)

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MariaColors.GlassSurface,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("donate_card_${wallet.key}")
                        .clickable { onCopyText(wallet.address, copiedMsg) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = wallet.label,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MariaColors.InkPrimary,
                                    maxLines = 1
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = accent.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = wallet.network,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = accent,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        maxLines = 1
                                    )
                                }
                            }
                            Text(
                                text = wallet.address,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = MariaColors.InkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { onCopyText(wallet.address, copiedMsg) },
                            modifier = Modifier.testTag("donate_copy_${wallet.key}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = copy.copyCd,
                                tint = accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { onShowQr(fullTitle, wallet.address) },
                            modifier = Modifier.testTag("donate_qr_${wallet.key}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCode2,
                                contentDescription = copy.qrCd,
                                tint = MariaColors.InkPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        // Subtle thank-you footer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Favorite,
                contentDescription = null,
                tint = MariaColors.KeywordRose,
                modifier = Modifier
                    .padding(end = 6.dp)
                    .size(14.dp)
            )
            Text(
                text = copy.thanksFooter,
                style = MaterialTheme.typography.labelSmall,
                color = MariaColors.InkMuted
            )
        }
    }
}
