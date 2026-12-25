package com.mariaray.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.mariaray.app.ui.theme.MariaColors
import kotlin.math.cos
import kotlin.math.sin

/**
 * MariaRay's signature living Fuzzy Orbital Backdrop:
 * - Renders soft multi-lobe fuzzy radial aura clouds anchored to the Fuzzy Tree Brain's focus angle
 *   plus ultra-delicate concentric orbital field arcs.
 * - Adapts mood colors smoothly to connection state (Emerald when Connected, Cyan/Violet when exploring,
 *   Coral on Error, serene Indigo/Violet when Idle).
 * - Zero battery drain: animation runs ONLY while actively connecting or connected; static when Idle!
 */
@Composable
fun FuzzyAuraBackground(
    isConnected: Boolean,
    isWorking: Boolean,
    isError: Boolean,
    focusAngleDeg: Float,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val primaryAura by animateColorAsState(
        targetValue = when {
            isConnected -> MariaColors.EmeraldSignal
            isError -> MariaColors.CoralError
            isWorking -> MariaColors.LuminousCyan
            else -> MariaColors.ElectricViolet
        },
        animationSpec = tween(durationMillis = 700),
        label = "primary_aura"
    )
    val secondaryAura by animateColorAsState(
        targetValue = when {
            isConnected -> MariaColors.LuminousCyan
            isError -> MariaColors.AmberWarn
            else -> MariaColors.KeywordRose
        },
        animationSpec = tween(durationMillis = 700),
        label = "secondary_aura"
    )

    val isAnimating = isConnected || isWorking
    val driftDeg: Float
    val breathe: Float
    if (isAnimating) {
        val inf = rememberInfiniteTransition(label = "fuzzy_aura_anim")
        driftDeg = inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isWorking) 14000 else 28000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "aura_drift"
        ).value
        breathe = inf.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.12f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isWorking) 2400 else 4800),
                repeatMode = RepeatMode.Reverse
            ),
            label = "aura_breathe"
        ).value
    } else {
        driftDeg = 0f
        breathe = 1.0f
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MariaColors.ObsidianBg)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val minDim = minOf(w, h)
            val radAngle = Math.toRadians((focusAngleDeg + driftDeg).toDouble())

            // Top-left / orbital fuzzy lobe 1 (primary mood)
            val c1 = Offset(
                x = w * (0.28f + 0.16f * cos(radAngle).toFloat()),
                y = h * (0.18f + 0.08f * sin(radAngle).toFloat())
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryAura.copy(alpha = if (isAnimating) 0.24f else 0.17f),
                        primaryAura.copy(alpha = 0.06f),
                        Color.Transparent
                    ),
                    center = c1,
                    radius = minDim * 0.92f * breathe
                ),
                center = c1,
                radius = minDim * 0.92f * breathe
            )

            // Mid-right fuzzy harmonic lobe 2 (cyan/violet depth)
            val c2 = Offset(
                x = w * (0.82f - 0.14f * sin(radAngle).toFloat()),
                y = h * (0.44f + 0.08f * cos(radAngle).toFloat())
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        MariaColors.LuminousCyan.copy(alpha = if (isConnected) 0.16f else 0.11f),
                        Color.Transparent
                    ),
                    center = c2,
                    radius = minDim * 0.80f
                ),
                center = c2,
                radius = minDim * 0.80f
            )

            // Lower rose-violet ambient glow framing the floating dock
            val c3 = Offset(
                x = w * (0.42f + 0.12f * sin(radAngle * 0.5).toFloat()),
                y = h * 0.88f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        secondaryAura.copy(alpha = 0.11f),
                        MariaColors.ElectricViolet.copy(alpha = 0.06f),
                        Color.Transparent
                    ),
                    center = c3,
                    radius = minDim * 0.78f
                ),
                center = c3,
                radius = minDim * 0.78f
            )

            // Ultra-delicate concentric orbital lattice echoing the 5-Ring Fuzzy Brain
            val orbitCenter = Offset(w * 0.5f, h * 0.30f)
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 18f), 0f)
            listOf(0.32f, 0.52f, 0.74f, 0.98f).forEachIndexed { i, factor ->
                drawCircle(
                    color = (if (i % 2 == 0) primaryAura else MariaColors.SpecularRim)
                        .copy(alpha = if (isAnimating) 0.08f else 0.055f),
                    radius = minDim * factor,
                    center = orbitCenter,
                    style = Stroke(
                        width = 1.dp.toPx(),
                        pathEffect = if (i % 2 == 1) dashEffect else null
                    )
                )
            }
        }
        content()
    }
}
