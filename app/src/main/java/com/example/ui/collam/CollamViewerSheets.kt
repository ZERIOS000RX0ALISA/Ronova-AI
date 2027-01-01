package com.example.ui.collam

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.collam.StudioImageItem
import com.example.ui.theme.GazeGold
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.ronovaPalette
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CollamMetadataBottomSheet(
    item: StudioImageItem,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val palette = ronovaPalette

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceCard,
        contentColor = palette.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding()
                .testTag("collam_metadata_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Image Metadata",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary
                )
                if (item.prompt.isNotBlank()) {
                    TextButton(
                        onClick = {
                            runCatching {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Collam Prompt", item.prompt))
                            }
                            Toast.makeText(context, "Prompt copied", Toast.LENGTH_SHORT).show()
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("collam_metadata_copy_prompt_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = null,
                            tint = palette.accentFlare,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Copy Prompt",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.accentFlare
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

            MetadataFieldBlock(
                label = "Prompt",
                value = item.prompt.ifBlank { "No prompt metadata" }
            )

            if (item.negativePrompt.isNotBlank()) {
                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                MetadataFieldBlock(
                    label = "Negative Prompt",
                    value = item.negativePrompt
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetadataStatChip(label = "Mode", value = item.mode.ifBlank { "T2I" })
                if (item.model.isNotBlank()) {
                    MetadataStatChip(label = "Model", value = item.model)
                }
                item.strength?.let { s ->
                    MetadataStatChip(label = "Strength", value = String.format(Locale.US, "%.2f", s))
                }
                item.seed?.let { seed ->
                    MetadataStatChip(label = "Seed", value = seed.toString())
                }
                item.formattedDimensions()?.let { dims ->
                    MetadataStatChip(label = "Dimensions", value = dims)
                }
                item.scaleFactor?.let { scale ->
                    MetadataStatChip(label = "Scale", value = scale)
                }
                item.refImageId?.let { ref ->
                    MetadataStatChip(label = "Ref ID", value = ref)
                }
            }

            if (item.loras.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "LoRAs",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textMuted
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        item.loras.forEach { lora ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White.copy(alpha = 0.05f))
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = lora,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun MetadataFieldBlock(
    label: String,
    value: String
) {
    val palette = ronovaPalette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = palette.textMuted
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
            color = palette.textPrimary
        )
    }
}

@Composable
private fun MetadataStatChip(
    label: String,
    value: String
) {
    val palette = ronovaPalette
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            color = palette.textMuted
        )
        Text(
            text = value,
            style = RonovaMonospaceStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = palette.textPrimary
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollamEditBottomSheet(
    item: StudioImageItem,
    hasMarkupOverlay: Boolean,
    initialInstruction: String = "",
    initialStrength: Float = item.strength ?: 0.65f,
    onSubmitEdit: (instruction: String, strength: Float) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var instruction by remember(item.id, initialInstruction) { mutableStateOf(initialInstruction) }
    var strength by remember(item.id, initialStrength) {
        mutableFloatStateOf(initialStrength.coerceIn(0.20f, 0.95f))
    }
    val palette = ronovaPalette

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceCard,
        contentColor = palette.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding()
                .testTag("collam_edit_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (hasMarkupOverlay) Icons.Default.Brush else Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = if (hasMarkupOverlay) palette.accentFlare else GazeGold,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = if (hasMarkupOverlay) "Edit Marked Area (I2I)" else "Edit Image (I2I)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = if (hasMarkupOverlay) {
                            "Marked sketch uploaded as reference for targeted edits"
                        } else {
                            "Describe the changes to apply in chat"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }
            }

            TextField(
                value = instruction,
                onValueChange = { instruction = it },
                label = { Text("Edit Instruction") },
                placeholder = {
                    Text("e.g., Change jacket to crimson leather, add dramatic rim lighting")
                },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(14.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = palette.textPrimary,
                    textDirection = TextDirection.Content
                ),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = Color.White.copy(alpha = 0.05f),
                    unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
                    focusedLabelColor = palette.accentFlare,
                    unfocusedLabelColor = palette.textMuted,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    cursorColor = palette.accentFlare
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("collam_edit_instruction_input")
            )

            HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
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
                            tint = palette.accentFlare,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Denoise Strength",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                    }
                    Text(
                        text = String.format(Locale.US, "%.2f", strength),
                        style = RonovaMonospaceStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                        color = palette.accentFlare
                    )
                }
                Slider(
                    value = strength,
                    onValueChange = { strength = it },
                    valueRange = 0.20f..0.95f,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.accentFlare,
                        activeTrackColor = palette.accent,
                        inactiveTrackColor = Color.White.copy(alpha = 0.12f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("collam_edit_strength_slider")
                )
            }

            Button(
                onClick = {
                    if (instruction.isNotBlank()) {
                        onSubmitEdit(instruction.trim(), strength.coerceIn(0.20f, 0.95f))
                    }
                },
                enabled = instruction.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("collam_edit_submit_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Send Edit to Chat",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollamUpscaleBottomSheet(
    item: StudioImageItem,
    onStartUpscale: (scale: String, targetSize: Int?) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val palette = ronovaPalette
    var selectedTargetSize by remember(item.id) { mutableStateOf<Int?>(null) }
    val sizeOptions: List<Pair<String, Int?>> = listOf(
        "Original" to null,
        "1024" to 1024,
        "1536" to 1536,
        "2048" to 2048
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceCard,
        contentColor = palette.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding()
                .testTag("collam_upscale_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AspectRatio,
                    contentDescription = null,
                    tint = GazeGold,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = "Resize & Upscale",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = item.formattedDimensions()?.let { "Current: $it" } ?: "High-detail upscaling via Collam",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }
            }

            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.05f)),
                border = null
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "4x AnimeSharp",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Crisp linework & texture restoration",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.accent.copy(alpha = 0.18f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "4x",
                            style = RonovaMonospaceStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = palette.accentFlare
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Post-Resize Output Cap",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sizeOptions.forEach { (label, sizeValue) ->
                        val isSelected = selectedTargetSize == sizeValue
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isSelected) palette.accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f)
                                )
                                .clickable { selectedTargetSize = sizeValue }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("collam_upscale_size_${label.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = RonovaMonospaceStyle.copy(
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (isSelected) palette.accentFlare else palette.textPrimary
                            )
                        }
                    }
                }
            }

            Button(
                onClick = { onStartUpscale("4x AnimeSharp", selectedTargetSize) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("collam_start_upscale_button")
            ) {
                Icon(
                    imageVector = Icons.Default.AspectRatio,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Start 4x Upscale",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
