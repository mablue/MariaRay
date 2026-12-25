package com.mariaray.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mariaray.app.core.fuzzy.FuzzyCircleSnapshot
import com.mariaray.app.core.fuzzy.FuzzyKeywordMatcher
import com.mariaray.app.core.fuzzy.FuzzyRing
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.JetBrainsMonoFamily
import com.mariaray.app.ui.theme.MariaColors
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun FuzzyCircleRadarCanvas(
    snapshot: FuzzyCircleSnapshot,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val pulse = if (isActive) {
        val transition = rememberInfiniteTransition(label = "fuzzy_pulse")
        transition.animateFloat(
            initialValue = 0.62f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1350, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse_alpha"
        ).value
    } else {
        0.82f
    }

    Canvas(modifier = modifier) {
        val diameter = minOf(size.width, size.height)
        val center = Offset(size.width / 2f, size.height / 2f)

        // Concentric 5-layer hierarchical fuzzy rings (outer -> center)
        val qRadius = diameter * 0.46f // Ring 4: QUERIES
        val sRadius = diameter * 0.37f // Ring 3: SOURCES
        val kRadius = diameter * 0.28f // Ring 2: NAME KEYWORDS
        val aRadius = diameter * 0.20f // Ring 1: ALGORITHMS
        val pRadius = diameter * 0.12f // Ring 0: PROXY CORE

        drawHeatRing(
            center = center,
            radius = qRadius,
            strokeW = diameter * 0.068f,
            heats = snapshot.queryRingHeats,
            gapDeg = 1.8f,
            baseColor = MariaColors.ElectricViolet,
            midColor = MariaColors.LuminousCyan,
            hotColor = MariaColors.EmeraldSignal
        )
        drawHeatRing(
            center = center,
            radius = sRadius,
            strokeW = diameter * 0.062f,
            heats = snapshot.sourceRingHeats,
            gapDeg = 3.0f,
            baseColor = Color(0xFF4F46E5),
            midColor = MariaColors.LuminousCyan,
            hotColor = MariaColors.AmberWarn
        )
        drawHeatRing(
            center = center,
            radius = kRadius,
            strokeW = diameter * 0.058f,
            heats = snapshot.keywordRingHeats,
            gapDeg = 3.2f,
            baseColor = Color(0xFF9D174D),
            midColor = MariaColors.KeywordRose,
            hotColor = MariaColors.AmberWarn
        )
        drawHeatRing(
            center = center,
            radius = aRadius,
            strokeW = diameter * 0.054f,
            heats = snapshot.algorithmRingHeats,
            gapDeg = 4.5f,
            baseColor = MariaColors.ElectricViolet.copy(alpha = 0.85f),
            midColor = MariaColors.LuminousCyan,
            hotColor = MariaColors.EmeraldSignal
        )
        drawHeatRing(
            center = center,
            radius = pRadius,
            strokeW = diameter * 0.048f,
            heats = snapshot.coreRingHeats,
            gapDeg = 6.0f,
            baseColor = MariaColors.BorderHairline,
            midColor = MariaColors.LuminousCyan,
            hotColor = MariaColors.EmeraldSignal
        )

        // Luminous center core orb (shows stored verified Proxy Core energy)
        val coreGlow = if (snapshot.coreProxyCount > 0) MariaColors.EmeraldSignal else MariaColors.ElectricViolet
        drawCircle(
            color = coreGlow.copy(alpha = (if (isActive) pulse else 0.7f) * 0.45f),
            radius = diameter * 0.080f,
            center = center
        )
        drawCircle(
            color = if (snapshot.coreProxyCount > 0) MariaColors.EmeraldSignal else MariaColors.InkMuted,
            radius = diameter * 0.042f,
            center = center
        )

        // Directional focus needle (points from Core outward along active tree branch)
        val focusRad = Math.toRadians((snapshot.focusAngleDeg - 90f).toDouble())
        val tip = Offset(
            center.x + (qRadius * 1.02f * cos(focusRad)).toFloat(),
            center.y + (qRadius * 1.02f * sin(focusRad)).toFloat()
        )
        drawLine(
            color = MariaColors.LuminousCyan.copy(alpha = if (isActive) pulse else 0.72f),
            start = center,
            end = tip,
            strokeWidth = (diameter * 0.016f).coerceAtLeast(1.4f),
            cap = StrokeCap.Round
        )
        drawCircle(
            color = MariaColors.InkPrimary,
            radius = (diameter * 0.025f).coerceAtLeast(2f),
            center = tip
        )

        // Recursive feedback pulse dot returning toward Core when CORE_LOOP is active
        if (snapshot.lastEntryMode == "CORE_LOOP" && snapshot.coreProxyCount > 0) {
            val midPt = Offset(
                center.x + (aRadius * cos(focusRad)).toFloat(),
                center.y + (aRadius * sin(focusRad)).toFloat()
            )
            drawCircle(
                color = MariaColors.EmeraldSignal.copy(alpha = pulse),
                radius = (diameter * 0.022f).coerceAtLeast(2f),
                center = midPt
            )
        }
    }
}

private fun DrawScope.drawHeatRing(
    center: Offset,
    radius: Float,
    strokeW: Float,
    heats: List<Float>,
    gapDeg: Float,
    baseColor: Color,
    midColor: Color,
    hotColor: Color
) {
    if (heats.isEmpty()) return
    val topLeft = Offset(center.x - radius, center.y - radius)
    val arcSize = Size(radius * 2f, radius * 2f)
    val sweep = 360f / heats.size
    heats.forEachIndexed { idx, rawHeat ->
        val h = rawHeat.coerceIn(0f, 1f)
        val c = when {
            h >= 0.68f -> lerp(midColor, hotColor, (h - 0.68f) / 0.32f)
            h >= 0.40f -> lerp(baseColor, midColor, (h - 0.40f) / 0.28f)
            else -> lerp(MariaColors.BorderHairline, baseColor, h / 0.40f)
        }
        drawArc(
            color = c.copy(alpha = 0.28f + h * 0.72f),
            startAngle = idx * sweep - 90f + gapDeg / 2f,
            sweepAngle = (sweep - gapDeg).coerceAtLeast(1f),
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeW * (0.55f + h * 0.45f), cap = StrokeCap.Butt)
        )
    }
}

private fun ringAccent(ring: FuzzyRing): Color = when (ring) {
    FuzzyRing.PROXIES -> MariaColors.EmeraldSignal
    FuzzyRing.ALGORITHMS -> MariaColors.LuminousCyan
    FuzzyRing.KEYWORDS -> MariaColors.KeywordRose
    FuzzyRing.SOURCES -> MariaColors.AmberWarn
    FuzzyRing.QUERIES -> MariaColors.ElectricViolet
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FuzzyCircleCard(
    snapshot: FuzzyCircleSnapshot,
    isConnectedOrActive: Boolean,
    onReset: () -> Unit,
    onEvolveQueries: () -> Unit = {},
    onAddKeyword: (String) -> Unit = {},
    onToggleKeyword: (String) -> Unit = {},
    onRemoveKeyword: (String) -> Unit = {},
    onClearKeywords: () -> Unit = {},
    onAddExcludedKeyword: (String) -> Unit = {},
    onToggleExcludedKeyword: (String) -> Unit = {},
    onRemoveExcludedKeyword: (String) -> Unit = {},
    onClearExcludedKeywords: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val str = S
    var expandedRing by remember { mutableStateOf<FuzzyRing?>(null) }
    var excludeMode by remember { mutableStateOf(false) }
    var keywordDraft by remember { mutableStateOf("") }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(
            1.dp,
            MariaColors.glassBorderBrush(
                accent = if (isConnectedOrActive) MariaColors.EmeraldSignal else MariaColors.ElectricViolet,
                strength = if (isConnectedOrActive) 0.56f else 0.42f
            )
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("fuzzy_circle_card")
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(modifier = Modifier.size(80.dp)) {
                        FuzzyCircleRadarCanvas(
                            snapshot = snapshot,
                            isActive = isConnectedOrActive,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = str.fuzzyTitle,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MariaColors.InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        val evoSuffix = if (snapshot.evolvedQueryCount > 0) " (+${snapshot.evolvedQueryCount}✦)" else ""
                        Text(
                            text = "P:${snapshot.coreProxyCount} • Q:${snapshot.exploredQueryCount}/${snapshot.totalCatalogCount}$evoSuffix • ↺${snapshot.recursiveHits}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MariaColors.LuminousCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(3.dp))
                        val statusLine = when {
                            snapshot.preferredKeywords.isNotEmpty() || snapshot.excludedKeywords.isNotEmpty() -> {
                                buildString {
                                    if (snapshot.preferredKeywords.isNotEmpty()) {
                                        append("+${snapshot.preferredKeywords.joinToString(",").uppercase()}")
                                    }
                                    if (snapshot.excludedKeywords.isNotEmpty()) {
                                        if (isNotEmpty()) append(" ")
                                        append("-${snapshot.excludedKeywords.joinToString(",").uppercase()}")
                                    }
                                }
                            }
                            isConnectedOrActive && snapshot.lastEntryMode == "CORE_LOOP" -> str.fuzzyCoreLoopActive
                            isConnectedOrActive -> str.fuzzyExploringOutward
                            else -> str.fuzzyIdleZeroDrain
                        }
                        Text(
                            text = statusLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (snapshot.preferredKeywords.isNotEmpty() || snapshot.excludedKeywords.isNotEmpty()) MariaColors.KeywordRose
                            else if (isConnectedOrActive) MariaColors.EmeraldSignal
                            else MariaColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onEvolveQueries,
                        modifier = Modifier.testTag("fuzzy_evolve_queries_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = str.fuzzyEvolveQueriesDesc,
                            tint = if (snapshot.evolvedQueryCount > 0) MariaColors.ElectricViolet else MariaColors.LuminousCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            expandedRing = if (expandedRing == FuzzyRing.KEYWORDS) null else FuzzyRing.KEYWORDS
                        },
                        modifier = Modifier.testTag("fuzzy_keyword_toggle_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Label,
                            contentDescription = str.fuzzyTargetKeywordsTitle,
                            tint = if (expandedRing == FuzzyRing.KEYWORDS || snapshot.preferredKeywords.isNotEmpty() || snapshot.excludedKeywords.isNotEmpty())
                                MariaColors.KeywordRose else MariaColors.InkSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onReset,
                        modifier = Modifier.testTag("fuzzy_circle_reset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reset Fuzzy Brain memory",
                            tint = MariaColors.InkSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Uniform sleek horizontal strip: EVERY ring pill (P, A, K, S, Q) shares identical compact visual height
            // with full 48dp invisible touch target wrapper.
            if (snapshot.ringSummaries.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    snapshot.ringSummaries.forEach { rs ->
                        val pct = (rs.peakHeat * 100).toInt().coerceIn(0, 100)
                        val accent = ringAccent(rs.ring)
                        val isOpen = expandedRing == rs.ring
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("fuzzy_ring_${rs.ring.shortLabel.lowercase()}_pill")
                                .clickable {
                                    expandedRing = if (expandedRing == rs.ring) null else rs.ring
                                }
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (isOpen) accent.copy(alpha = 0.22f) else MariaColors.GlassElevated,
                                border = BorderStroke(1.dp, accent.copy(alpha = if (isOpen) 0.85f else 0.42f))
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = "${rs.ring.shortLabel}: ${rs.bestLabel} $pct% ${if (isOpen) "▴" else "▾"}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                        color = accent,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Expandable detail drawer for ANY tapped ring (P, A, K, S, Q)
            AnimatedVisibility(visible = expandedRing != null) {
                val activeRing = expandedRing
                if (activeRing == FuzzyRing.KEYWORDS) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilterChip(
                                    selected = !excludeMode,
                                    onClick = { excludeMode = false },
                                    label = {
                                        Text("${str.fuzzyIncludeTab} (${snapshot.preferredKeywords.size})", maxLines = 1)
                                    },
                                    modifier = Modifier.testTag("fuzzy_kw_tab_include"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MariaColors.KeywordRose.copy(alpha = 0.22f),
                                        selectedLabelColor = MariaColors.InkPrimary
                                    )
                                )
                                FilterChip(
                                    selected = excludeMode,
                                    onClick = { excludeMode = true },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.Block, contentDescription = null, modifier = Modifier.size(14.dp))
                                    },
                                    label = {
                                        Text("${str.fuzzyExcludeTab} (${snapshot.excludedKeywords.size})", maxLines = 1)
                                    },
                                    modifier = Modifier.testTag("fuzzy_kw_tab_exclude"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MariaColors.CoralError.copy(alpha = 0.22f),
                                        selectedLabelColor = MariaColors.InkPrimary,
                                        selectedLeadingIconColor = MariaColors.CoralError
                                    )
                                )
                            }
                            val hasItems = if (excludeMode) snapshot.excludedKeywords.isNotEmpty() else snapshot.preferredKeywords.isNotEmpty()
                            if (hasItems) {
                                TextButton(
                                    onClick = if (excludeMode) onClearExcludedKeywords else onClearKeywords,
                                    modifier = Modifier.testTag("fuzzy_keywords_clear_button")
                                ) {
                                    Text(str.clear, color = MariaColors.InkSecondary, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        val tabAccent = if (excludeMode) MariaColors.CoralError else MariaColors.KeywordRose
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = keywordDraft,
                                onValueChange = { keywordDraft = it },
                                placeholder = {
                                    Text(
                                        text = if (excludeMode) str.fuzzyExcludeHint else str.fuzzyIncludeHint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("fuzzy_keyword_input")
                            )
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = tabAccent.copy(alpha = 0.22f),
                                border = BorderStroke(1.dp, tabAccent.copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("fuzzy_keyword_add_button")
                                    .clickable {
                                        if (keywordDraft.isNotBlank()) {
                                            if (excludeMode) onAddExcludedKeyword(keywordDraft) else onAddKeyword(keywordDraft)
                                            keywordDraft = ""
                                        }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = if (excludeMode) str.fuzzyBlacklistTitle else str.fuzzyTargetKeywordsTitle,
                                        tint = tabAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }

                        val activeList = if (excludeMode) snapshot.excludedKeywords else snapshot.preferredKeywords
                        if (activeList.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                activeList.forEach { kw ->
                                    FilterChip(
                                        selected = true,
                                        onClick = { if (excludeMode) onRemoveExcludedKeyword(kw) else onRemoveKeyword(kw) },
                                        label = { Text(kw.uppercase(), maxLines = 1) },
                                        trailingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Remove $kw",
                                                modifier = Modifier.size(14.dp)
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = tabAccent.copy(alpha = 0.24f),
                                            selectedLabelColor = MariaColors.InkPrimary,
                                            selectedTrailingIconColor = tabAccent
                                        )
                                    )
                                }
                            }
                        }

                        // Quick one-tap presets matching active tab (Priority vs Exclude)
                        val presets = if (excludeMode) FuzzyKeywordMatcher.EXCLUDE_PRESETS else FuzzyKeywordMatcher.QUICK_PRESETS
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            presets.forEach { preset ->
                                val isSel = preset.lowercase() in activeList
                                FilterChip(
                                    selected = isSel,
                                    onClick = {
                                        if (excludeMode) onToggleExcludedKeyword(preset) else onToggleKeyword(preset)
                                    },
                                    label = { Text(preset, maxLines = 1) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = tabAccent.copy(alpha = 0.22f),
                                        selectedLabelColor = MariaColors.InkPrimary
                                    )
                                )
                            }
                        }

                        // Auto-learned remark keywords (visible in Priority tab)
                        if (!excludeMode) {
                            val learned = snapshot.topLearnedKeywords.filterNot { it.isPinned }.take(6)
                            if (learned.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = str.fuzzyLearnedLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MariaColors.InkMuted
                                    )
                                    learned.forEach { item ->
                                        val pct = (item.heat * 100).toInt().coerceIn(0, 100)
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clickable { onToggleKeyword(item.keyword) }
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = MariaColors.SurfaceElevated,
                                                border = BorderStroke(1.dp, MariaColors.BorderHairline)
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                                ) {
                                                    Text(
                                                        text = "${item.keyword} $pct%",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                                        color = MariaColors.InkSecondary,
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (activeRing != null) {
                    val accent = ringAccent(activeRing)
                    val title = when (activeRing) {
                        FuzzyRing.PROXIES -> str.fuzzyRingCoreTitle
                        FuzzyRing.ALGORITHMS -> str.fuzzyRingAlgoTitle
                        FuzzyRing.SOURCES -> str.fuzzyRingSourceTitle
                        FuzzyRing.QUERIES -> if (snapshot.evolvedQueryCount > 0) {
                            String.format(str.fuzzyRingQueryEvolvedFmt, snapshot.evolvedQueryCount)
                        } else {
                            str.fuzzyRingQueryTitle
                        }
                        FuzzyRing.KEYWORDS -> str.fuzzyTargetKeywordsTitle
                    }
                    val items = snapshot.ringDetails[activeRing].orEmpty()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MariaColors.GlassElevated.copy(alpha = 0.85f))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = accent
                        )
                        if (items.isEmpty()) {
                            Text(
                                text = str.fuzzyRingEmptyHint,
                                style = MaterialTheme.typography.labelSmall,
                                color = MariaColors.InkMuted
                            )
                        } else {
                            items.forEach { item ->
                                val pct = (item.heat * 100).toInt().coerceIn(0, 100)
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = item.label,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                            color = MariaColors.InkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "${item.meta} • $pct%",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                            color = accent,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { item.heat.coerceIn(0.02f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(3.dp)
                                            .clip(RoundedCornerShape(99.dp)),
                                        color = accent,
                                        trackColor = MariaColors.BorderHairline.copy(alpha = 0.45f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FuzzyCircleMiniBadge(
    snapshot: FuzzyCircleSnapshot,
    isConnectedOrActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val str = S
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MariaColors.GlassSurface,
        border = BorderStroke(
            1.dp,
            MariaColors.glassBorderBrush(
                accent = if (isConnectedOrActive) MariaColors.EmeraldSignal else MariaColors.ElectricViolet,
                strength = if (isConnectedOrActive) 0.54f else 0.38f
            )
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_fuzzy_circle_card")
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(modifier = Modifier.size(46.dp)) {
                    FuzzyCircleRadarCanvas(
                        snapshot = snapshot,
                        isActive = isConnectedOrActive,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = str.fuzzyTitle,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MariaColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val topKw = snapshot.preferredKeywords.firstOrNull()?.uppercase()
                        ?: snapshot.ringSummaries.firstOrNull { it.ring == FuzzyRing.KEYWORDS }?.bestLabel
                        ?: "All"
                    val topAlgo = snapshot.ringSummaries.firstOrNull { it.ring == FuzzyRing.ALGORITHMS }?.bestLabel ?: "Auto"
                    val evoTag = if (snapshot.evolvedQueryCount > 0) "+${snapshot.evolvedQueryCount}✦" else ""
                    Text(
                        text = "P:${snapshot.coreProxyCount} • K:$topKw • A:$topAlgo • Q:${snapshot.exploredQueryCount}/${snapshot.totalCatalogCount}$evoTag",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MariaColors.InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = when {
                    isConnectedOrActive && snapshot.lastEntryMode == "CORE_LOOP" -> "LOOP"
                    isConnectedOrActive -> "LIVE"
                    else -> "OFF"
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = if (isConnectedOrActive) MariaColors.EmeraldSignal else MariaColors.InkMuted
            )
        }
    }
}
