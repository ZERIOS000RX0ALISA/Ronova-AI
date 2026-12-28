package com.example.ui.mozart

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.example.domain.mozart.MozartProposal
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaCrimsonMuted
import com.example.ui.theme.RonovaMonospaceStyle
import java.util.Locale

private val MozartSurfaceTone = Color(0xFF151216)
private val MozartHairline = Color.White.copy(alpha = 0.08f)
private val MozartTonalFill = Color.White.copy(alpha = 0.05f)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MozartApprovalCard(
    proposal: MozartProposal,
    isBusy: Boolean = false,
    isChatGenerating: Boolean = false,
    onExecute: (updatedProposal: MozartProposal) -> Unit,
    onQuickTweak: (tweakInstruction: String, updatedProposal: MozartProposal) -> Unit,
    modifier: Modifier = Modifier
) {
    var isPromptExpanded by remember(proposal.proposalId) { mutableStateOf(false) }
    var inlineTweakText by remember(proposal.proposalId) { mutableStateOf("") }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MozartSurfaceTone,
        border = BorderStroke(1.dp, CrimsonBorderSubtle),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .testTag("mozart_approval_card_${proposal.proposalId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top Header: MUSIC badge + Model chip + Prompt/Details toggle (same layout as Collam)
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
                            .background(RonovaCrimson.copy(alpha = 0.18f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("mozart_music_badge")
                    ) {
                        Text(
                            text = "MUSIC",
                            style = RonovaMonospaceStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = HorizonFlare
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MozartTonalFill)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("mozart_model_chip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = HorizonFlare,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = proposal.displayModelName(),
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
                        .padding(horizontal = 8.dp)
                        .testTag("mozart_expand_prompt_toggle"),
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
                        contentDescription = if (isPromptExpanded) "Collapse music prompt" else "Expand music prompt",
                        tint = MutedAsh,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Compact Metadata Chip (replacing LoRA chips)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MozartTonalFill)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("mozart_metadata_chip"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = MutedAsh,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = proposal.metadataSummaryChip(),
                        style = MaterialTheme.typography.labelSmall,
                        color = PaleSilverIvory.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = MozartHairline)

            // Collapsible Prompt & Lyrics Preview
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { isPromptExpanded = !isPromptExpanded }
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = proposal.prompt.ifBlank { "(No music prompt specified)" },
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                    color = PaleSilverIvory.copy(alpha = 0.92f),
                    maxLines = if (isPromptExpanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis
                )

                AnimatedVisibility(visible = isPromptExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (proposal.tags.isNotBlank()) {
                            HorizontalDivider(thickness = 0.5.dp, color = MozartHairline)
                            Text(
                                text = "Style Tags",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedAsh,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = proposal.tags,
                                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                                color = MutedAsh
                            )
                        }
                        if (proposal.lyrics.isNotBlank()) {
                            HorizontalDivider(thickness = 0.5.dp, color = MozartHairline)
                            Text(
                                text = "Lyrics",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedAsh,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = proposal.lyrics,
                                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                                color = MutedAsh
                            )
                        }
                        val techParts = buildList {
                            add("${proposal.durationSeconds}s")
                            proposal.bpm?.let { add("$it BPM") }
                            proposal.steps?.let { add("Steps $it") }
                            proposal.cfgScale?.let { add("CFG ${String.format(Locale.US, "%.1f", it)}") }
                            proposal.seed?.let { add("Seed $it") }
                        }
                        if (techParts.isNotEmpty()) {
                            Text(
                                text = techParts.joinToString(" • "),
                                style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                                color = MutedAsh
                            )
                        }
                    }
                }
            }

            // Primary Crimson Execute Button
            Button(
                onClick = { onExecute(proposal) },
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
                    .testTag("mozart_execute_button")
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

            // Horizontal Quick Action Chips (exact match with Collam)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MozartQuickChip(
                    label = "Tweak Style",
                    enabled = !isBusy && !isChatGenerating,
                    testTag = "mozart_chip_tweak_style",
                    onClick = {
                        onQuickTweak(
                            "Refine the musical style, instrumentation, and tempo of this Mozart proposal while keeping the core mood.",
                            proposal
                        )
                    }
                )
                MozartQuickChip(
                    label = "Change Model",
                    enabled = !isBusy && !isChatGenerating,
                    testTag = "mozart_chip_change_model",
                    onClick = {
                        onQuickTweak(
                            "Switch the proposed Mozart music model to an alternative suited for this track.",
                            proposal
                        )
                    }
                )
                MozartQuickChip(
                    label = "Settings",
                    enabled = true,
                    testTag = "mozart_chip_settings",
                    onClick = { isPromptExpanded = !isPromptExpanded }
                )
            }

            // Inline Quick Tweak Input + Send Button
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
                        focusedContainerColor = MozartTonalFill,
                        unfocusedContainerColor = MozartTonalFill,
                        disabledContainerColor = MozartTonalFill.copy(alpha = 0.5f),
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory,
                        cursorColor = HorizonFlare
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("mozart_inline_tweak_input")
                )

                FilledIconButton(
                    onClick = {
                        val trimmed = inlineTweakText.trim()
                        if (trimmed.isNotEmpty()) {
                            inlineTweakText = ""
                            onQuickTweak(trimmed, proposal)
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
                        .testTag("mozart_inline_tweak_send")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send Mozart Tweak",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MozartQuickChip(
    label: String,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MozartTonalFill)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (!enabled) MutedAsh.copy(alpha = 0.45f) else PaleSilverIvory,
            maxLines = 1
        )
    }
}
