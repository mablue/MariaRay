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
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.core.access.AccessPassSnapshot
import com.mariaray.app.core.access.AccessPassStatus
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.MariaColors

@Composable
fun AccessPassMiniCard(
    snapshot: AccessPassSnapshot,
    onOpenPass: () -> Unit,
    onQuickShare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val str = S
    val accent = when (snapshot.status) {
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
    val icon = when (snapshot.status) {
        AccessPassStatus.PRO -> Icons.Rounded.WorkspacePremium
        AccessPassStatus.TRIAL, AccessPassStatus.REFERRAL_BONUS -> Icons.Rounded.CardGiftcard
        AccessPassStatus.EXPIRED -> Icons.Rounded.AccessTime
    }
    val totalWindowDays = when (snapshot.status) {
        AccessPassStatus.PRO -> 365
        else -> (snapshot.trialDays + snapshot.referralDaysEarned).coerceAtLeast(1)
    }
    val progress = (snapshot.daysRemaining.toFloat() / totalWindowDays.toFloat()).coerceIn(0f, 1f)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(1.dp, MariaColors.glassBorderBrush(accent, 0.42f)),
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
                color = accent.copy(alpha = 0.16f),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = str.passTitle,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MariaColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = accent,
                    trackColor = MariaColors.BorderHairline.copy(alpha = 0.55f)
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("home_quick_invite_button")
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onQuickShare),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MariaColors.ElectricViolet.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, MariaColors.ElectricViolet.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = str.passShareInviteButton,
                            tint = MariaColors.LuminousCyan,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = String.format(str.passQuickInvite, snapshot.referralBonusDaysPerInvite),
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
