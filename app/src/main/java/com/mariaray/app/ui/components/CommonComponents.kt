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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.rounded.RocketLaunch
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
            .size(226.dp)
            .scale(scale),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            val dashOuter = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(18f, 14f), 0f)
            val dashInner = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 10f), 0f)

            // Outer multi-harmonic fuzzy bioluminescent nebula halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = if (isConnected || isWorking) pulseAlpha * 0.95f else 0.26f),
                        MariaColors.ElectricViolet.copy(alpha = if (isConnected || isWorking) 0.14f else 0.10f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = radius
                ),
                radius = radius
            )

            // Outer segmented orbital shell (echoing Fuzzy Brain Q-ring)
            rotate(if (isWorking) spinAngle * 0.55f else if (isConnected) spinAngle * 0.25f else 18f) {
                drawCircle(
                    color = ringColor.copy(alpha = if (isConnected || isWorking) 0.42f else 0.26f),
                    radius = radius - 6.dp.toPx(),
                    style = Stroke(width = 1.6.dp.toPx(), pathEffect = dashOuter)
                )
            }

            // Inner micro-harmonic dashed ring (counter-rotating)
            rotate(if (isWorking) -spinAngle else if (isConnected) -spinAngle * 0.4f else -24f) {
                drawCircle(
                    color = MariaColors.KeywordRose.copy(alpha = if (isWorking) 0.45f else 0.16f),
                    radius = radius - 26.dp.toPx(),
                    style = Stroke(width = 1.2.dp.toPx(), pathEffect = dashInner)
                )
            }

            // Crisp base energy track
            drawCircle(
                color = MariaColors.SpecularRim.copy(alpha = 0.28f),
                radius = radius - 16.dp.toPx(),
                style = Stroke(width = 5.dp.toPx())
            )

            // Animated sweep arc when discovering/filtering
            if (isWorking) {
                rotate(spinAngle) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color.Transparent,
                                MariaColors.ElectricViolet,
                                MariaColors.KeywordRose,
                                MariaColors.LuminousCyan
                            )
                        ),
                        startAngle = 0f,
                        sweepAngle = 250f,
                        useCenter = false,
                        topLeft = Offset(16.dp.toPx(), 16.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(
                            size.width - 32.dp.toPx(),
                            size.height - 32.dp.toPx()
                        ),
                        style = Stroke(width = 6.5.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            } else if (isConnected) {
                rotate(spinAngle * 0.3f) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                MariaColors.EmeraldSignal,
                                MariaColors.LuminousCyan,
                                MariaColors.EmeraldSignal
                            )
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(16.dp.toPx(), 16.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(
                            size.width - 32.dp.toPx(),
                            size.height - 32.dp.toPx()
                        ),
                        style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            } else if (progressFraction > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(MariaColors.ElectricViolet, ringColor)
                    ),
                    startAngle = -90f,
                    sweepAngle = 360f * progressFraction.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset(16.dp.toPx(), 16.dp.toPx()),
                    size = androidx.compose.ui.geometry.Size(
                        size.width - 32.dp.toPx(),
                        size.height - 32.dp.toPx()
                    ),
                    style = Stroke(width = 6.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        Surface(
            modifier = Modifier
                .size(148.dp)
                .clip(CircleShape)
                .testTag("home_connect_button")
                .clickable(onClick = onClick),
            shape = CircleShape,
            color = MariaColors.GlassElevated,
            border = BorderStroke(
                1.5.dp,
                MariaColors.glassBorderBrush(accent = ringColor, strength = if (isConnected || isWorking) 0.90f else 0.58f)
            ),
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                ringColor.copy(alpha = if (isConnected || isWorking) 0.22f else 0.14f),
                                Color.Transparent
                            )
                        )
                    ),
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
    SanctionedService.ANTIGRAVITY -> Icons.Rounded.RocketLaunch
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
    compactSingleLine: Boolean = false,
    modifier: Modifier = Modifier
) {
    var expanded by remember(compactSingleLine) { mutableStateOf(!compactSingleLine) }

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
    val unlockedCount = sortedItems.count { it.second == ServiceStatus.ACCESSIBLE }

    val renderChip: @Composable (SanctionedService, ServiceStatus) -> Unit = { service, status ->
        val unlocked = status == ServiceStatus.ACCESSIBLE
        val bg = if (unlocked) MariaColors.EmeraldSignal.copy(alpha = 0.14f)
        else MariaColors.CoralError.copy(alpha = 0.10f)
        val border = if (unlocked) MariaColors.EmeraldSignal.copy(alpha = 0.42f)
        else MariaColors.CoralError.copy(alpha = 0.24f)
        val tint = if (unlocked) MariaColors.EmeraldSignal else MariaColors.InkMuted

        Surface(
            shape = RoundedCornerShape(7.dp),
            color = bg,
            border = BorderStroke(1.dp, border)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = serviceIcon(service),
                    contentDescription = "${service.displayName} ${if (unlocked) "accessible" else "blocked"}",
                    tint = tint,
                    modifier = Modifier.size(12.dp)
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = service.shortBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (unlocked) MariaColors.InkPrimary else MariaColors.InkMuted,
                    maxLines = 1,
                    softWrap = false
                )
                if (unlocked) {
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MariaColors.EmeraldSignal,
                        modifier = Modifier.size(10.dp)
                    )
                }
            }
        }
    }

    if (compactSingleLine && !expanded) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Tappable count pill toggles full wrapped grid view
            Surface(
                shape = RoundedCornerShape(7.dp),
                color = if (unlockedCount > 0) MariaColors.LuminousCyan.copy(alpha = 0.14f)
                else MariaColors.SurfaceElevated,
                border = BorderStroke(
                    1.dp,
                    if (unlockedCount > 0) MariaColors.LuminousCyan.copy(alpha = 0.45f)
                    else MariaColors.BorderHairline
                ),
                modifier = Modifier.clickable { expanded = true }
            ) {
                Text(
                    text = "$unlockedCount/${sortedItems.size} ▾",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = if (unlockedCount > 0) MariaColors.LuminousCyan else MariaColors.InkSecondary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
            sortedItems.forEach { (service, status) ->
                renderChip(service, status)
            }
        }
    } else {
        Column(modifier = modifier) {
            if (compactSingleLine) {
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = MariaColors.SurfaceElevated,
                    border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .padding(bottom = 5.dp)
                        .clickable { expanded = false }
                ) {
                    Text(
                        text = "$unlockedCount/${sortedItems.size} ▴",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MariaColors.LuminousCyan,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                sortedItems.forEach { (service, status) ->
                    renderChip(service, status)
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
                    MariaColors.LuminousCyan.copy(alpha = 0.34f),
                    MariaColors.ElectricViolet.copy(alpha = 0.12f),
                    Color.Transparent
                )
            )
        )
        drawPath(
            path = linePath,
            brush = Brush.horizontalGradient(
                colors = listOf(
                    MariaColors.ElectricViolet,
                    MariaColors.LuminousCyan,
                    MariaColors.EmeraldSignal
                )
            ),
            style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
        )
        val lastRatio = (samplesKbps.last() / maxVal).coerceIn(0f, 1f)
        val tipPos = Offset(size.width - 2.dp.toPx(), size.height - (lastRatio * size.height * 0.85f) - 4.dp.toPx())
        drawCircle(
            color = MariaColors.EmeraldSignal.copy(alpha = 0.38f),
            radius = 6.dp.toPx(),
            center = tipPos
        )
        drawCircle(
            color = MariaColors.InkPrimary,
            radius = 2.5.dp.toPx(),
            center = tipPos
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
