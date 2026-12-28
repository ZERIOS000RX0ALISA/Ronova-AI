package com.example.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.ronova.RonovaServerCatalog
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaUsageTelemetry
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.GazeGold
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusSuccessEmerald
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun UsageAndContextScreen(
    telemetry: RonovaUsageTelemetry,
    catalogContextSize: Int? = null,
    serverState: RonovaServerState? = null,
    activeModelName: String? = null,
    onResetUsage: () -> Unit = {},
    onResetModelUsage: ((String?) -> Unit)? = null,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val allModels = remember(serverState, activeModelName) {
        val ordered = linkedSetOf<String>()
        fun addUnique(raw: String?) {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return
            if (ordered.none { it.equals(clean, ignoreCase = true) }) {
                ordered.add(clean)
            }
        }
        addUnique(activeModelName)
        addUnique(serverState?.lastActiveModelName)
        serverState?.catalog?.llmModels?.forEach { addUnique(it.name) }
        serverState?.perModelTelemetry?.keys?.forEach { addUnique(it) }
        ordered.toList()
    }

    val initialSelectedModel = remember(allModels, activeModelName, serverState?.lastActiveModelName) {
        val preferred = activeModelName?.trim()?.takeIf { it.isNotEmpty() }
            ?: serverState?.lastActiveModelName?.trim()?.takeIf { it.isNotEmpty() }
        allModels.firstOrNull { it.equals(preferred, ignoreCase = true) } ?: allModels.firstOrNull()
    }
    var selectedModel by remember(initialSelectedModel) {
        mutableStateOf(initialSelectedModel)
    }

    val displayedTelemetry = if (serverState != null && !selectedModel.isNullOrBlank()) {
        serverState.telemetryForModel(selectedModel!!)
    } else {
        telemetry
    }

    val resolvedCatalogLimit = if (serverState?.catalog != null && !selectedModel.isNullOrBlank()) {
        serverState.catalog.contextSizeForModel(selectedModel!!)
    } else {
        catalogContextSize
    }

    val maxContext = (resolvedCatalogLimit?.takeIf { it > 0 }
        ?: displayedTelemetry.contextSizeLimit.takeIf { it > 0 }
        ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE)
        .coerceAtLeast(1)
    val usedContext = displayedTelemetry.contextUsedTokens.coerceAtLeast(0)
    val remainingContext = (maxContext - usedContext).coerceAtLeast(0)
    val fillFraction = (usedContext.toFloat() / maxContext.toFloat()).coerceIn(0f, 1f)
    val usedPercent = (fillFraction * 100f)
    val usedPercentLabel = if (usedPercent > 0f && usedPercent < 1f) {
        String.format(Locale.US, "%.1f%%", usedPercent)
    } else {
        "${usedPercent.roundToInt()}%"
    }

    val activeRunningName = activeModelName?.trim()?.takeIf { it.isNotEmpty() }
        ?: serverState?.lastActiveModelName?.trim()?.takeIf { it.isNotEmpty() }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = AbyssObsidian,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AbyssObsidian)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("usage_context_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = PaleSilverIvory
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Usage & Context",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = PaleSilverIvory,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Session tokens, context window & KV cache",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedAsh,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            if (onResetModelUsage != null) {
                                onResetModelUsage(selectedModel)
                            } else {
                                onResetUsage()
                            }
                        },
                        modifier = Modifier.testTag("usage_context_reset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reset Session Usage",
                            tint = MutedAsh
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Multi-Model Selector Chips (synced catalog + telemetry models)
                if (allModels.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("usage_models_selector_row"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp)
                    ) {
                        items(allModels, key = { it }) { modelName ->
                            val isSelected = modelName.equals(selectedModel, ignoreCase = true)
                            val isRunning = activeRunningName != null &&
                                modelName.equals(activeRunningName, ignoreCase = true)
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedModel = modelName },
                                leadingIcon = if (isRunning) {
                                    {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(StatusSuccessEmerald)
                                        )
                                    }
                                } else null,
                                label = {
                                    Text(
                                        text = modelName,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("usage_model_chip_$modelName"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = RonovaCrimson.copy(alpha = 0.22f),
                                    selectedLabelColor = PaleSilverIvory,
                                    containerColor = Color.White.copy(alpha = 0.05f),
                                    labelColor = MutedAsh
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isSelected,
                                    borderColor = Color.Transparent,
                                    selectedBorderColor = Color.Transparent
                                )
                            )
                        }
                    }
                }

                // Card 1: Context Bar Card (borderless tonal surface)
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("usage_context_bar_card"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF151216)),
                    border = null
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Memory,
                                    contentDescription = null,
                                    tint = HorizonFlare,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (!selectedModel.isNullOrBlank()) {
                                        "Context · ${selectedModel}"
                                    } else {
                                        "Context"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PaleSilverIvory,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Text(
                                text = "${formatCompactTokens(usedContext.toLong())} / ${formatCompactTokens(maxContext.toLong())}",
                                style = RonovaMonospaceStyle.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = PaleSilverIvory,
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .testTag("usage_context_ratio_text")
                            )
                        }

                        // Crimson progress track
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White.copy(alpha = 0.07f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(fillFraction)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            colors = listOf(RonovaCrimson, HorizonFlare)
                                        )
                                    )
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$usedPercentLabel used",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (fillFraction >= 0.85f) HorizonFlare else MutedAsh
                            )
                            Text(
                                text = "${formatCompactTokens(remainingContext.toLong())} remaining",
                                style = RonovaMonospaceStyle.copy(fontSize = 12.sp),
                                color = MutedAsh
                            )
                        }
                    }
                }

                // Card 2: Across All Turns
                TelemetrySectionCard(
                    title = "Across All Turns",
                    icon = Icons.Default.DataUsage,
                    accentColor = HorizonFlare,
                    testTag = "usage_across_turns_card"
                ) {
                    TelemetryMetricRow(
                        label = "Prompt tokens evaluated",
                        value = formatExactTokens(displayedTelemetry.cumulativePromptTokens)
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                    TelemetryMetricRow(
                        label = "Tokens generated",
                        value = formatExactTokens(displayedTelemetry.cumulativeCompletionTokens)
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                    TelemetryMetricRow(
                        label = "Recorded turns",
                        value = displayedTelemetry.totalTurnsRecorded.toString()
                    )
                }

                // Card 3: This Turn · KV Cache
                TelemetrySectionCard(
                    title = "This Turn · KV Cache",
                    icon = Icons.Default.Speed,
                    accentColor = HorizonFlare,
                    testTag = "usage_this_turn_card"
                ) {
                    TelemetryMetricRow(
                        label = "Prompt tokens",
                        value = formatExactTokens(displayedTelemetry.lastPromptTokens.toLong())
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                    TelemetryMetricRow(
                        label = "Generated tokens",
                        value = formatExactTokens(displayedTelemetry.lastCompletionTokens.toLong())
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                    TelemetryMetricRow(
                        label = "KV cache total",
                        value = formatExactTokens(usedContext.toLong())
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                    val avgSpeedText = if (displayedTelemetry.lastPredictedTokensPerSecond > 0.0) {
                        String.format(Locale.US, "%.1f t/s", displayedTelemetry.lastPredictedTokensPerSecond)
                    } else {
                        "—"
                    }
                    TelemetryMetricRow(
                        label = "Avg Speed (t/s)",
                        value = avgSpeedText,
                        highlightValue = displayedTelemetry.lastPredictedTokensPerSecond > 0.0
                    )
                    if (displayedTelemetry.lastPromptTokensPerSecond > 0.0) {
                        HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                        TelemetryMetricRow(
                            label = "Prompt eval speed",
                            value = String.format(Locale.US, "%.1f t/s", displayedTelemetry.lastPromptTokensPerSecond)
                        )
                    }
                }

                // Card 4: All Models Overview when > 1 model exists
                if (allModels.size > 1 && serverState != null) {
                    TelemetrySectionCard(
                        title = "All Models Overview",
                        icon = Icons.Default.Layers,
                        accentColor = RonovaCrimson,
                        testTag = "usage_all_models_overview_card"
                    ) {
                        allModels.forEachIndexed { idx, model ->
                            if (idx > 0) {
                                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                            }
                            val modelTelemetry = serverState.telemetryForModel(model)
                            val modelMax = serverState.catalog?.contextSizeForModel(model)
                                ?: modelTelemetry.contextSizeLimit
                            val modelUsed = modelTelemetry.contextUsedTokens
                            val isSelected = model.equals(selectedModel, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { selectedModel = model }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = model,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) GazeGold else PaleSilverIvory,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${modelTelemetry.totalTurnsRecorded} turns",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedAsh
                                    )
                                }
                                Text(
                                    text = "${formatCompactTokens(modelUsed.toLong())} / ${formatCompactTokens(modelMax.toLong())}",
                                    style = RonovaMonospaceStyle.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = PaleSilverIvory
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun TelemetrySectionCard(
    title: String,
    icon: ImageVector,
    accentColor: androidx.compose.ui.graphics.Color,
    testTag: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF151216)),
        border = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(17.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = PaleSilverIvory
                )
            }
            content()
        }
    }
}

@Composable
private fun TelemetryMetricRow(
    label: String,
    value: String,
    highlightValue: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MutedAsh,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = RonovaMonospaceStyle.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = if (highlightValue) GazeGold else PaleSilverIvory
        )
    }
}

internal fun formatCompactTokens(tokens: Long): String {
    val safe = tokens.coerceAtLeast(0L)
    return when {
        safe >= 1_000_000L -> {
            val valM = safe / 1_000_000.0
            "${trimDecimal(valM)}M"
        }
        safe >= 1_000L -> {
            val valK = safe / 1_000.0
            "${trimDecimal(valK)}K"
        }
        else -> safe.toString()
    }
}

private fun trimDecimal(value: Double): String {
    val roundedTwo = ((value * 100.0).roundToInt() / 100.0)
    val text = String.format(Locale.US, "%.2f", roundedTwo)
    return text.trimEnd('0').trimEnd('.')
}

private fun formatExactTokens(tokens: Long): String {
    val safe = tokens.coerceAtLeast(0L)
    val formatted = NumberFormat.getIntegerInstance(Locale.US).format(safe)
    return if (safe >= 1_000L) {
        "$formatted (${formatCompactTokens(safe)})"
    } else {
        formatted
    }
}
