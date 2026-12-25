package com.mariaray.shared.ui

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
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CurrencyBitcoin
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Wallet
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.shared.i18n.AppLanguage
import com.mariaray.shared.theme.MariaColors

data class SharedWalletEntry(
    val key: String,
    val label: String,
    val network: String,
    val address: String,
    val accentHex: Long
)

object SharedDonationWallets {
    val active: List<SharedWalletEntry> = listOf(
        SharedWalletEntry("USDT_TON", "USDT", "TON", "UQD10WLrQXN104eQpEMXFHKmaWgJl3DbmrvA2kjeCTlTDIkA", 0xFF34D399),
        SharedWalletEntry("TON", "TON", "TON", "UQD10WLrQXN104eQpEMXFHKmaWgJl3DbmrvA2kjeCTlTDIkA", 0xFF22D3EE),
        SharedWalletEntry("USDT_TRC20", "USDT", "TRC20", "TN2fCJKg34AEXT2bdsxJLUi1CRR6Xpggqw", 0xFF34D399),
        SharedWalletEntry("USDT_BEP20", "USDT", "BEP20", "0xdE91916EBa237A670aF03ff26b94942CFBf28131", 0xFF34D399),
        SharedWalletEntry("USDT_SOL", "USDT", "Solana", "4F67miRfSANrzLVVtf6Zasba5gYhbG96UdyefPHk3ohr", 0xFF34D399),
        SharedWalletEntry("SOL", "SOL", "Solana", "4F67miRfSANrzLVVtf6Zasba5gYhbG96UdyefPHk3ohr", 0xFF8B5CF6),
        SharedWalletEntry("LTC", "LTC", "Litecoin", "ltc1q6gqlqcnczmwr5h3wtachjdg8036kumhuw85mxr", 0xFF60A5FA),
        SharedWalletEntry("BTC", "BTC", "Bitcoin", "bc1q9v52uexfddc0e8l2t5jhsud5nmyldrpsdsu378", 0xFFFBBF24)
    )
}

data class SharedDonationCopy(
    val navLabel: String,
    val title: String,
    val body: String,
    val warning: String,
    val copiedLabel: String,
    val copyCd: String,
    val qrCd: String,
    val thanks: String
)

fun sharedDonationCopyFor(lang: AppLanguage): SharedDonationCopy = when (lang) {
    AppLanguage.PERSIAN -> SharedDonationCopy(
        navLabel = "حمایت",
        title = "حمایت داوطلبانه از ماریا ری",
        body = "اگر ماریا ری برایتان مفید بوده، با هر مبلغ دلخواه می‌توانید از توسعه نسخه اندروید، دسکتاپ و iOS حمایت کنید.",
        warning = "حتماً هنگام انتقال، شبکه را دقیقاً مطابق برچسب همان کیف پول انتخاب کنید.",
        copiedLabel = "کپی شد",
        copyCd = "کپی آدرس",
        qrCd = "نمایش QR",
        thanks = "ممنون از حمایت و همراهی شما"
    )
    AppLanguage.ARABIC -> SharedDonationCopy(
        navLabel = "دعم",
        title = "ادعم تطوير MariaRay",
        body = "إذا كان التطبيق مفيداً لك، يمكنك دعم تطوير نسخ أندرويد وسطح المكتب وiOS بأي مبلغ اختياري.",
        warning = "تأكد دائماً من اختيار نفس الشبكة الموضحة بجانب العنوان قبل التحويل.",
        copiedLabel = "تم النسخ",
        copyCd = "نسخ العنوان",
        qrCd = "عرض رمز QR",
        thanks = "شكراً لدعمك"
    )
    AppLanguage.TURKISH -> SharedDonationCopy(
        navLabel = "Destek",
        title = "MariaRay'i Destekle",
        body = "Uygulama işinize yaradıysa Android, masaüstü ve iOS sürümlerinin gelişimine gönüllü destek olabilirsiniz.",
        warning = "Transfer öncesi her zaman etiketlenen ağın birebir aynı olduğunu kontrol edin.",
        copiedLabel = "Kopyalandı",
        copyCd = "Adresi kopyala",
        qrCd = "QR kodu göster",
        thanks = "Desteğiniz için teşekkürler"
    )
    AppLanguage.RUSSIAN -> SharedDonationCopy(
        navLabel = "Донат",
        title = "Поддержать MariaRay",
        body = "Вы можете добровольно поддержать развитие версий для Android, ПК и iOS любой суммой.",
        warning = "Перед переводом убедитесь, что выбрана точно указанная сеть.",
        copiedLabel = "Скопировано",
        copyCd = "Копировать адрес",
        qrCd = "Показать QR",
        thanks = "Спасибо за поддержку"
    )
    AppLanguage.CHINESE -> SharedDonationCopy(
        navLabel = "支持",
        title = "自愿支持 MariaRay",
        body = "如果应用对你有帮助，欢迎以任意金额支持 Android、桌面端与 iOS 持续维护。",
        warning = "转账前请务必核对所选网络与钱包标签完全一致。",
        copiedLabel = "已复制",
        copyCd = "复制地址",
        qrCd = "显示二维码",
        thanks = "感谢你的支持"
    )
    AppLanguage.ENGLISH -> SharedDonationCopy(
        navLabel = "Donate",
        title = "Support MariaRay",
        body = "If MariaRay helps you reach the tools you need, any voluntary tip supports ongoing Android, Desktop, and iOS updates.",
        warning = "Always verify that your transfer network matches the label shown below.",
        copiedLabel = "Copied",
        copyCd = "Copy address",
        qrCd = "Show QR",
        thanks = "Thank you for supporting the project"
    )
}

/**
 * Single Compose Multiplatform donation UI shared across Desktop (Windows/Linux/macOS), iOS, and Android.
 */
@Composable
fun SharedDonateSection(
    language: AppLanguage,
    onCopyText: (payload: String, toastMessage: String) -> Unit,
    onShowQr: ((title: String, payload: String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val copy = remember(language) { sharedDonationCopyFor(language) }
    val rose = Color(0xFFF472B6)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MariaColors.SurfaceNavy,
            border = BorderStroke(1.dp, rose.copy(alpha = 0.45f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                rose.copy(alpha = 0.14f),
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
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(rose.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Favorite,
                            contentDescription = null,
                            tint = rose,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = copy.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MariaColors.InkPrimary
                        )
                        Text(
                            text = copy.body,
                            style = MaterialTheme.typography.bodySmall,
                            color = MariaColors.InkSecondary
                        )
                    }
                }
            }
        }

        Text(
            text = copy.warning,
            style = MaterialTheme.typography.labelSmall,
            color = MariaColors.InkSecondary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        SharedDonationWallets.active.forEach { wallet ->
            val accent = Color(wallet.accentHex)
            val fullTitle = "${wallet.label} (${wallet.network})"
            val msg = "${copy.copiedLabel}: $fullTitle"
            val icon = when (wallet.key) {
                "BTC" -> Icons.Default.CurrencyBitcoin
                "LIGHTNING_ADDRESS" -> Icons.Default.Bolt
                else -> Icons.Default.Wallet
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MariaColors.SurfaceNavy,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shared_donate_${wallet.key}")
                    .clickable { onCopyText(wallet.address, msg) }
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
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = wallet.label,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MariaColors.InkPrimary
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = accent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = wallet.network,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accent,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = wallet.address,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MariaColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { onCopyText(wallet.address, msg) },
                        modifier = Modifier.testTag("shared_donate_copy_${wallet.key}")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = copy.copyCd, tint = accent, modifier = Modifier.size(18.dp))
                    }
                    if (onShowQr != null) {
                        IconButton(
                            onClick = { onShowQr(fullTitle, wallet.address) },
                            modifier = Modifier.testTag("shared_donate_qr_${wallet.key}")
                        ) {
                            Icon(Icons.Default.QrCode2, contentDescription = copy.qrCd, tint = MariaColors.InkPrimary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Favorite, contentDescription = null, tint = rose, modifier = Modifier.padding(end = 6.dp).size(14.dp))
            Text(copy.thanks, style = MaterialTheme.typography.labelSmall, color = MariaColors.InkSecondary)
        }
    }
}
