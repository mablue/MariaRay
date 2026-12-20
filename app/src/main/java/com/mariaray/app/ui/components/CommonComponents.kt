package com.mariaray.app.ui.components

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DesignServices
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.HeadsetMic
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.mariaray.app.data.model.ConnectionStage
import com.mariaray.app.data.model.SanctionedService
import com.mariaray.app.data.model.ServiceStatus
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors

@Composable
fun CircularConnectRing(
    stage: ConnectionStage,
    progressFraction: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isWorking = stage in setOf(
        ConnectionStage.HARVESTING,
        ConnectionStage.STAGE_TCP,
        ConnectionStage.STAGE_HTTP,
        ConnectionStage.STAGE_SPEED,
        ConnectionStage.STAGE_SERVICES,
        ConnectionStage.CONNECTING
    )
    val isConnected = stage == ConnectionStage.CONNECTED
    val isError = stage == ConnectionStage.ERROR

    val ringColor by animateColorAsState(
        targetValue = when {
            isConnected -> MariaColors.EmeraldSignal
            isWorking -> MariaColors.LuminousCyan
            isError -> MariaColors.CoralError
            else -> MariaColors.ElectricViolet
        },
        label = "ringColor"
    )

    val scale by animateFloatAsState(
        targetValue = if (isWorking) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "ringScale"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "ringSpin")
    val spinAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "spinAngle"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 0.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    Box(
        modifier = modifier
            .size(216.dp)
            .scale(scale),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            // Ambient glow halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = if (isConnected || isWorking) pulseAlpha else 0.22f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = radius
                ),
                radius = radius
            )

            // Outer track
            drawCircle(
                color = MariaColors.BorderHairline.copy(alpha = 0.7f),
                radius = radius - 14.dp.toPx(),
                style = Stroke(width = 6.dp.toPx())
            )

            // Animated sweep arc when discovering/filtering
            if (isWorking) {
                rotate(spinAngle) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color.Transparent,
                                MariaColors.ElectricViolet,
                                MariaColors.LuminousCyan
                            )
                        ),
                        startAngle = 0f,
                        sweepAngle = 240f,
                        useCenter = false,
                        topLeft = Offset(14.dp.toPx(), 14.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(
                            size.width - 28.dp.toPx(),
                            size.height - 28.dp.toPx()
                        ),
                        style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            } else if (isConnected) {
                drawCircle(
                    color = MariaColors.EmeraldSignal,
                    radius = radius - 14.dp.toPx(),
                    style = Stroke(width = 7.dp.toPx())
                )
            } else if (progressFraction > 0f) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * progressFraction.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset(14.dp.toPx(), 14.dp.toPx()),
                    size = androidx.compose.ui.geometry.Size(
                        size.width - 28.dp.toPx(),
                        size.height - 28.dp.toPx()
                    ),
                    style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        Surface(
            modifier = Modifier
                .size(152.dp)
                .clip(CircleShape)
                .testTag("home_connect_button")
                .clickable(onClick = onClick),
            shape = CircleShape,
            color = MariaColors.SurfaceElevated,
            border = BorderStroke(1.5.dp, ringColor.copy(alpha = 0.65f)),
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = when {
                        isWorking -> Icons.Rounded.Stop
                        isConnected -> Icons.Rounded.Shield
                        else -> Icons.Rounded.PowerSettingsNew
                    },
                    contentDescription = if (isConnected || isWorking) "Disconnect or Stop" else "Auto-Connect",
                    tint = ringColor,
                    modifier = Modifier.size(44.dp)
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = when {
                        isWorking -> S.stopCap
                        isConnected -> S.connectedCap
                        else -> S.connectCap
                    },
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
                    ),
                    color = MariaColors.InkPrimary
                )
                Text(
                    text = when {
                        isWorking -> S.stageLabel(stage)
                        isConnected -> S.tapToDisconnect
                        else -> S.oneTapAuto
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MariaColors.InkSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }
        }
    }
}

fun serviceIcon(service: SanctionedService): ImageVector = when (service) {
    SanctionedService.GEMINI -> Icons.Rounded.AutoAwesome
    SanctionedService.AI_STUDIO -> Icons.Rounded.SmartToy
    SanctionedService.COLAB -> Icons.Rounded.Science
    SanctionedService.KAGGLE -> Icons.Rounded.Insights
    SanctionedService.HUGGINGFACE -> Icons.Rounded.Psychology
    SanctionedService.INSTAGRAM -> Icons.Rounded.PhotoCamera
    SanctionedService.WHATSAPP -> Icons.AutoMirrored.Rounded.Chat
    SanctionedService.TELEGRAM -> Icons.AutoMirrored.Rounded.Send
    SanctionedService.YOUTUBE -> Icons.Rounded.PlayCircle
    SanctionedService.OPENAI -> Icons.Rounded.Bolt
    SanctionedService.ANDROID_SDK -> Icons.Rounded.DeveloperMode
    SanctionedService.GITHUB -> Icons.Rounded.Code
    SanctionedService.X_TWITTER -> Icons.Rounded.AlternateEmail
    SanctionedService.SPOTIFY -> Icons.Rounded.MusicNote
    SanctionedService.CLAUDE -> Icons.Rounded.AutoAwesome
    SanctionedService.DOCKER_HUB -> Icons.Rounded.Code
    SanctionedService.REDDIT -> Icons.Rounded.Forum
    SanctionedService.DISCORD -> Icons.Rounded.HeadsetMic
    SanctionedService.FIGMA -> Icons.Rounded.DesignServices
    SanctionedService.CANVA -> Icons.Rounded.Palette
    SanctionedService.NETFLIX -> Icons.Rounded.Movie
    SanctionedService.CLOUDFLARE -> Icons.Rounded.Cloud
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServiceReachabilityBadges(
    serviceMap: Map<SanctionedService, ServiceStatus>,
    showUnknownPlaceholder: Boolean = false,
    modifier: Modifier = Modifier
) {
    val items = if (serviceMap.isNotEmpty()) {
        SanctionedService.entries.mapNotNull { svc ->
            val st = serviceMap[svc] ?: return@mapNotNull null
            if (st == ServiceStatus.UNKNOWN) null else svc to st
        }
    } else emptyList()

    if (items.isEmpty()) {
        if (showUnknownPlaceholder) {
            Text(
                text = S.serviceUnknownPlaceholder,
                style = MaterialTheme.typography.labelSmall,
                color = MariaColors.InkMuted,
                modifier = modifier
            )
        }
        return
    }

    val sortedItems = items.sortedByDescending { it.second == ServiceStatus.ACCESSIBLE }

    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        sortedItems.forEach { (service, status) ->
            val unlocked = status == ServiceStatus.ACCESSIBLE
            val bg = if (unlocked) MariaColors.EmeraldSignal.copy(alpha = 0.14f)
            else MariaColors.CoralError.copy(alpha = 0.10f)
            val border = if (unlocked) MariaColors.EmeraldSignal.copy(alpha = 0.45f)
            else MariaColors.CoralError.copy(alpha = 0.25f)
            val tint = if (unlocked) MariaColors.EmeraldSignal else MariaColors.InkMuted

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = bg,
                border = BorderStroke(1.dp, border)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = serviceIcon(service),
                        contentDescription = "${service.displayName} ${if (unlocked) "accessible" else "blocked"}",
                        tint = tint,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = service.shortBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (unlocked) MariaColors.InkPrimary else MariaColors.InkMuted
                    )
                    if (unlocked) {
                        Spacer(Modifier.width(3.dp))
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MariaColors.EmeraldSignal,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TrafficSparkline(
    samplesKbps: List<Float>,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (samplesKbps.size < 2) {
            drawLine(
                color = MariaColors.BorderHairline,
                start = Offset(0f, size.height * 0.7f),
                end = Offset(size.width, size.height * 0.7f),
                strokeWidth = 2.dp.toPx()
            )
            return@Canvas
        }
        val maxVal = (samplesKbps.maxOrNull() ?: 1f).coerceAtLeast(10f)
        val stepX = size.width / (samplesKbps.size - 1).coerceAtLeast(1)
        val linePath = Path()
        val fillPath = Path()

        samplesKbps.forEachIndexed { idx, value ->
            val x = idx * stepX
            val ratio = (value / maxVal).coerceIn(0f, 1f)
            val y = size.height - (ratio * size.height * 0.85f) - 4.dp.toPx()
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, size.height)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(size.width, size.height)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    MariaColors.LuminousCyan.copy(alpha = 0.28f),
                    Color.Transparent
                )
            )
        )
        drawPath(
            path = linePath,
            color = MariaColors.LuminousCyan,
            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

@Composable
fun QrCodeDialog(
    title: String,
    content: String,
    onCopy: () -> Unit,
    onShare: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val qrBitmap = remember(content) {
        runCatching {
            val size = 512
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            for (x in 0 until size) {
                for (y in 0 until size) {
                    bmp.setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
                }
            }
            bmp
        }.getOrNull()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MariaColors.SurfaceNavy,
        title = { Text(title, color = MariaColors.InkPrimary) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                if (qrBitmap != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White,
                        modifier = Modifier.padding(8.dp)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "QR code for $title",
                            modifier = Modifier
                                .size(220.dp)
                                .padding(12.dp)
                        )
                    }
                } else {
                    Text(
                        text = "Payload too large for single QR — use Copy or Share below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MariaColors.AmberWarn,
                        textAlign = TextAlign.Center
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = content.take(120) + if (content.length > 120) "..." else "",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = MariaColors.InkSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onShare != null) {
                    TextButton(
                        onClick = onShare,
                        modifier = Modifier.testTag("qr_dialog_share_button")
                    ) {
                        Text(S.share, color = MariaColors.EmeraldSignal)
                    }
                }
                TextButton(
                    onClick = onCopy,
                    modifier = Modifier.testTag("qr_dialog_copy_button")
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(S.copy, color = MariaColors.LuminousCyan)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(S.close, color = MariaColors.InkSecondary)
            }
        }
    )
}
