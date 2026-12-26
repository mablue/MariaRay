package com.mariaray.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.core.access.AccessPassSnapshot
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.MariaColors

@Composable
fun AccessPassMiniCard(
    @Suppress("UNUSED_PARAMETER") snapshot: AccessPassSnapshot,
    onOpenPass: () -> Unit,
    onQuickShare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val str = S
    val donateCopy = remember(str.languageCode) { donationCopyFor(str.languageCode) }
    val (title, subtitle) = when (str.languageCode) {
        "fa" -> "کاملاً رایگان و نامحدود" to "بدون هیچ محدودیت زمانی • حمایت اختیاری"
        "ar" -> "مجاني بالكامل وبلا حدود" to "بدون قيود زمنية • دعم اختياري"
        "ru" -> "Полностью бесплатно" to "Без ограничений • Добровольная поддержка"
        "tr" -> "Tamamen Ücretsiz ve Sınırsız" to "Süre sınırı yok • Gönüllü destek"
        "zh" -> "完全免费且无限制" to "无时间限制 • 自愿支持"
        else -> "Free & Unlimited" to "No time limits • Optional support"
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.glassBorderBrush(MariaColors.EmeraldSignal, 0.42f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_access_pass_card")
            .clickable(onClick = onOpenPass)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MariaColors.EmeraldSignal.copy(alpha = 0.16f),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Verified,
                        contentDescription = title,
                        tint = MariaColors.EmeraldSignal,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MariaColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MariaColors.InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("home_quick_invite_button")
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onQuickShare),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = donateCopy.tabLabel,
                    tint = MariaColors.InkSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("home_quick_donate_button")
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenPass),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MariaColors.KeywordRose.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, MariaColors.KeywordRose.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Favorite,
                            contentDescription = donateCopy.tabLabel,
                            tint = MariaColors.KeywordRose,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = donateCopy.tabLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MariaColors.InkPrimary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
