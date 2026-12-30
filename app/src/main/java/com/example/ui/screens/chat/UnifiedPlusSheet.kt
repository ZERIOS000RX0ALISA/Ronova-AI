package com.example.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.ronova.CatalogToolItem
import com.example.domain.ronova.ToolsCatalogParser
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UnifiedPlusBottomSheet(
    toolsCatalog: List<CatalogToolItem>,
    enabledTools: Set<String>,
    onToggleTool: (String) -> Unit,
    onPickImage: () -> Unit,
    onPickDocument: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SmokedCrimsonSlate,
        contentColor = PaleSilverIvory
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding()
                .testTag("unified_plus_sheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Media",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = HorizonFlare,
                modifier = Modifier.testTag("plus_media_section_header")
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onPickImage)
                    .padding(vertical = 8.dp, horizontal = 4.dp)
                    .testTag("plus_media_images_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(RonovaCrimson.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Image,
                        contentDescription = "Photos and Images",
                        tint = HorizonFlare,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Photos / Images",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PaleSilverIvory
                    )
                    Text(
                        text = "Select one or more images from device",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedAsh,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = HairlineDividerColor)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onPickDocument)
                    .padding(vertical = 8.dp, horizontal = 4.dp)
                    .testTag("plus_media_documents_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(RonovaCrimson.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = "Documents and Text Files",
                        tint = HorizonFlare,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Documents / Text Files",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PaleSilverIvory
                    )
                    Text(
                        text = "Select one or more files, code snippets, logs",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedAsh,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = HairlineDividerColor)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Tools",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = HorizonFlare,
                    modifier = Modifier.testTag("plus_tools_section_header")
                )
                if (enabledTools.isNotEmpty()) {
                    Text(
                        text = "${enabledTools.size} active",
                        style = MaterialTheme.typography.labelSmall,
                        color = HorizonFlare,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            val resolvedTools = toolsCatalog.ifEmpty { ToolsCatalogParser.defaultFallbackTools() }
            resolvedTools.forEach { tool ->
                val isEnabled = enabledTools.contains(tool.id)
                val subtitleText = when {
                    tool.id.equals(ToolsCatalogParser.TOOL_RESEARCH, ignoreCase = true) &&
                        tool.description.isBlank() -> "YouTube • arXiv • GitHub"
                    else -> tool.description
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isEnabled) RonovaCrimson.copy(alpha = 0.08f) else Color.Transparent
                        )
                        .border(
                            width = if (isEnabled) 1.dp else 0.75.dp,
                            color = if (isEnabled) RonovaCrimson.copy(alpha = 0.65f) else CrimsonBorderSubtle.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(12.dp)
                        )
                        .clickable { onToggleTool(tool.id) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("plus_tool_row_${tool.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(
                                if (isEnabled) RonovaCrimson.copy(alpha = 0.18f) else ElevatedCrimsonSlate
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = resolveToolIcon(tool.id),
                            contentDescription = tool.name,
                            tint = if (isEnabled) HorizonFlare else MutedAsh,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = tool.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = PaleSilverIvory,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (tool.id.equals(ToolsCatalogParser.TOOL_MCP, ignoreCase = true) &&
                                tool.activeServerCount > 0
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(RonovaCrimson.copy(alpha = 0.18f))
                                        .border(0.75.dp, RonovaCrimson.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                        .testTag("plus_mcp_server_badge")
                                ) {
                                    Text(
                                        text = "${tool.activeServerCount} active",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = HorizonFlare,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        if (subtitleText.isNotBlank()) {
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedAsh,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Switch(
                        checked = isEnabled,
                        onCheckedChange = { onToggleTool(tool.id) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = RonovaCrimson,
                            checkedBorderColor = RonovaCrimson,
                            uncheckedThumbColor = MutedAsh,
                            uncheckedTrackColor = ElevatedCrimsonSlate,
                            uncheckedBorderColor = CrimsonBorderSubtle
                        ),
                        modifier = Modifier.testTag("plus_tool_switch_${tool.id}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

private fun resolveToolIcon(toolId: String): ImageVector = when (toolId.trim().lowercase()) {
    ToolsCatalogParser.TOOL_WEB_AND_IMAGES, "web_images", "web_search" -> Icons.Default.Language
    ToolsCatalogParser.TOOL_MATH -> Icons.Default.Calculate
    ToolsCatalogParser.TOOL_RESEARCH -> Icons.Default.Science
    ToolsCatalogParser.TOOL_MCP -> Icons.Default.Hub
    else -> Icons.Default.Build
}
