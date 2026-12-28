package com.example.ui.collam

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.collam.CollamMode
import com.example.domain.collam.CollamProposal
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.GazeGold
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaCrimsonMuted
import com.example.ui.theme.RonovaMonospaceStyle
import java.util.Locale

private val CollamSurfaceTone = Color(0xFF151216)
private val CollamHairline = Color.White.copy(alpha = 0.08f)
private val CollamTonalFill = Color.White.copy(alpha = 0.05f)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CollamApprovalCard(
    proposal: CollamProposal,
    isBusy: Boolean = false,
    isChatGenerating: Boolean = false,
    onExecute: (updatedProposal: CollamProposal, count: Int) -> Unit,
    onQuickTweak: (tweakInstruction: String, updatedProposal: CollamProposal) -> Unit,
    modifier: Modifier = Modifier
) {
    var isPromptExpanded by remember(proposal.proposalId) { mutableStateOf(false) }
    var currentStrength by remember(proposal.proposalId, proposal.strength) {
        mutableFloatStateOf(proposal.strength.coerceIn(0.20f, 0.95f))
    }
    var inlineTweakText by remember(proposal.proposalId) { mutableStateOf("") }

    val updatedProposal = remember(proposal, currentStrength) {
        if (proposal.mode == CollamMode.I2I) {
            proposal.copy(strength = currentStrength.coerceIn(0.20f, 0.95f))
        } else {
            proposal
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CollamSurfaceTone,
        border = null,
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .testTag("collam_approval_card_${proposal.proposalId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Compact Header: Mode pill + Model badge + Collapsible toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (proposal.mode == CollamMode.I2I) {
                                    GazeGold.copy(alpha = 0.14f)
                                } else {
                                    RonovaCrimson.copy(alpha = 0.18f)
                                }
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = proposal.mode.label,
                            style = RonovaMonospaceStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = if (proposal.mode == CollamMode.I2I) GazeGold else HorizonFlare
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(RoundedCornerShape(8.dp))
                            .background(CollamTonalFill)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = HorizonFlare,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = proposal.model.ifBlank { "Auto" },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { isPromptExpanded = !isPromptExpanded }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (isPromptExpanded) "Hide" else "Prompt",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedAsh,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(
                        imageVector = if (isPromptExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isPromptExpanded) "Collapse prompt preview" else "Expand prompt preview",
                        tint = MutedAsh,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Borderless LoRA tonal chips
            if (proposal.loras.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    proposal.loras.forEach { lora ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(CollamTonalFill)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "LoRA: $lora",
                                style = MaterialTheme.typography.labelSmall,
                                color = PaleSilverIvory.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = CollamHairline)

            // Borderless Collapsible Prompt & Negative Prompt Preview directly on tonal surface
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { isPromptExpanded = !isPromptExpanded }
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = proposal.prompt.ifBlank { "(No prompt specified)" },
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                    color = PaleSilverIvory.copy(alpha = 0.92f),
                    maxLines = if (isPromptExpanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis
                )

                AnimatedVisibility(visible = isPromptExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (proposal.negativePrompt.isNotBlank()) {
                            HorizontalDivider(thickness = 0.5.dp, color = CollamHairline)
                            Text(
                                text = "Negative Prompt",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedAsh,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = proposal.negativePrompt,
                                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                                color = MutedAsh
                            )
                        }
                        val paramParts = buildList {
                            if (proposal.width > 0 && proposal.height > 0) {
                                add("${proposal.width}×${proposal.height}")
                            }
                            if (proposal.steps > 0) {
                                add("Steps ${proposal.steps}")
                            }
                            proposal.cfgScale?.let { add("CFG ${String.format(Locale.US, "%.1f", it)}") }
                            if (proposal.sampling.isNotBlank()) {
                                add(proposal.sampling)
                            }
                            proposal.seed?.let { add("Seed $it") }
                            proposal.refImageId?.let { add("Ref $it") }
                        }
                        if (paramParts.isNotEmpty()) {
                            Text(
                                text = paramParts.joinToString(" • "),
                                style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                                color = MutedAsh
                            )
                        }
                    }
                }
            }

            // Borderless Inline Strength Slider (I2I only)
            if (proposal.mode == CollamMode.I2I) {
                HorizontalDivider(thickness = 0.5.dp, color = CollamHairline)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = HorizonFlare,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Strength",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = PaleSilverIvory
                            )
                        }
                        Text(
                            text = String.format(Locale.US, "%.2f", currentStrength),
                            style = RonovaMonospaceStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                            color = HorizonFlare
                        )
                    }
                    Slider(
                        value = currentStrength,
                        onValueChange = { currentStrength = it },
                        valueRange = 0.20f..0.95f,
                        enabled = !isBusy,
                        colors = SliderDefaults.colors(
                            thumbColor = HorizonFlare,
                            activeTrackColor = RonovaCrimson,
                            inactiveTrackColor = Color.White.copy(alpha = 0.12f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("collam_proposal_strength_slider")
                    )
                }
            }

            // Primary Action Row: Execute directly
            Button(
                onClick = { onExecute(updatedProposal, 1) },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RonovaCrimson,
                    contentColor = Color.White,
                    disabledContainerColor = RonovaCrimsonMuted.copy(alpha = 0.45f),
                    disabledContentColor = MutedAsh
                ),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("collam_execute_button")
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Execute",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            // Horizontal Borderless Quick Action Option Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CollamQuickChip(
                    label = "Tweak Style",
                    enabled = !isBusy && !isChatGenerating,
                    testTag = "collam_chip_style_edit",
                    onClick = {
                        onQuickTweak(
                            "Refine the artistic style of this proposal while preserving the composition.",
                            updatedProposal
                        )
                    }
                )
                CollamQuickChip(
                    label = "Change Model",
                    enabled = !isBusy && !isChatGenerating,
                    testTag = "collam_chip_change_model",
                    onClick = {
                        onQuickTweak(
                            "Switch the proposed model to a better-fitting checkpoint for this prompt.",
                            updatedProposal
                        )
                    }
                )
                CollamQuickChip(
                    label = "Generate 2 (Batch)",
                    enabled = !isBusy,
                    testTag = "collam_chip_generate_two",
                    highlighted = true,
                    onClick = { onExecute(updatedProposal, 2) }
                )
                CollamQuickChip(
                    label = "Settings",
                    enabled = true,
                    testTag = "collam_chip_settings",
                    onClick = { isPromptExpanded = !isPromptExpanded }
                )
            }

            // Flat tonal inline text input + send button directly underneath chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextField(
                    value = inlineTweakText,
                    onValueChange = { inlineTweakText = it },
                    placeholder = {
                        Text(
                            text = "Quick tweak to proposal...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    enabled = !isChatGenerating,
                    shape = RoundedCornerShape(14.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = PaleSilverIvory,
                        textDirection = TextDirection.Content
                    ),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        focusedContainerColor = CollamTonalFill,
                        unfocusedContainerColor = CollamTonalFill,
                        disabledContainerColor = CollamTonalFill.copy(alpha = 0.5f),
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory,
                        cursorColor = HorizonFlare
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("collam_inline_tweak_input")
                )

                FilledIconButton(
                    onClick = {
                        val trimmed = inlineTweakText.trim()
                        if (trimmed.isNotEmpty()) {
                            inlineTweakText = ""
                            onQuickTweak(trimmed, updatedProposal)
                        }
                    },
                    enabled = inlineTweakText.isNotBlank() && !isChatGenerating,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = RonovaCrimson,
                        disabledContainerColor = ElevatedCrimsonSlate,
                        contentColor = Color.White,
                        disabledContentColor = MutedAsh
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("collam_inline_tweak_send")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send Collam Tweak",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CollamQuickChip(
    label: String,
    enabled: Boolean,
    testTag: String,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (highlighted) RonovaCrimson.copy(alpha = 0.16f) else CollamTonalFill
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (!enabled) MutedAsh.copy(alpha = 0.45f)
            else if (highlighted) HorizonFlare
            else PaleSilverIvory,
            maxLines = 1
        )
    }
}
