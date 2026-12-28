package com.example.ui.workspaces

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.domain.workspaces.WorkspaceColorKey
import com.example.domain.workspaces.WorkspaceIconKey
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate

fun workspaceIconVector(iconKey: WorkspaceIconKey): ImageVector = when (iconKey) {
    WorkspaceIconKey.FOLDER -> Icons.Default.Folder
    WorkspaceIconKey.GRADUATION_CAP -> Icons.Default.School
    WorkspaceIconKey.PEN -> Icons.Default.Edit
    WorkspaceIconKey.CODE -> Icons.Default.Code
    WorkspaceIconKey.SPARKLES -> Icons.Default.AutoAwesome
    WorkspaceIconKey.BOOK -> Icons.AutoMirrored.Filled.MenuBook
    WorkspaceIconKey.BRIEFCASE -> Icons.Default.Work
    WorkspaceIconKey.LAYERS -> Icons.Default.Layers
}

@Composable
fun WorkspaceIconBadge(
    iconKey: WorkspaceIconKey,
    colorKey: WorkspaceColorKey,
    modifier: Modifier = Modifier,
    sizeDp: Int = 44
) {
    val bgColor = Color(colorKey.badgeBgHex)
    val tintColor = Color(colorKey.badgeTintHex)
    Box(
        modifier = modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(0.5.dp, tintColor.copy(alpha = 0.18f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = workspaceIconVector(iconKey),
            contentDescription = null,
            tint = tintColor,
            modifier = Modifier.size((sizeDp * 0.48f).dp)
        )
    }
}

@Composable
fun WorkspaceEditorDialog(
    isEditing: Boolean,
    name: String,
    iconKey: WorkspaceIconKey,
    colorKey: WorkspaceColorKey,
    systemPrompt: String,
    onNameChange: (String) -> Unit,
    onIconSelected: (WorkspaceIconKey) -> Unit,
    onColorSelected: (WorkspaceColorKey) -> Unit,
    onSystemPromptChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SmokedCrimsonSlate,
        titleContentColor = PaleSilverIvory,
        textContentColor = PaleSilverIvory,
        modifier = Modifier.testTag("workspace_editor_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                WorkspaceIconBadge(
                    iconKey = iconKey,
                    colorKey = colorKey,
                    sizeDp = 40
                )
                Text(
                    text = if (isEditing) "Edit Workspace" else "New Workspace",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = PaleSilverIvory
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    label = { Text("Workspace Name") },
                    placeholder = { Text("e.g. Research, Study, Code", color = MutedAsh) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        textDirection = TextDirection.Content
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RonovaCrimson,
                        unfocusedBorderColor = CrimsonBorderSubtle,
                        focusedLabelColor = PaleSilverIvory,
                        unfocusedLabelColor = MutedAsh,
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory,
                        focusedContainerColor = ElevatedCrimsonSlate,
                        unfocusedContainerColor = ElevatedCrimsonSlate,
                        cursorColor = RonovaCrimson
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("workspace_name_input")
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Icon",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MutedAsh
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        WorkspaceIconKey.entries.forEach { key ->
                            val selected = key == iconKey
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) ElevatedCrimsonSlate else Color.Transparent)
                                    .border(
                                        width = 1.dp,
                                        color = if (selected) RonovaCrimson else CrimsonBorderSubtle,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onIconSelected(key) }
                                    .testTag("workspace_icon_${key.wireKey}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = workspaceIconVector(key),
                                    contentDescription = key.label,
                                    tint = if (selected) PaleSilverIvory else MutedAsh,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Accent",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MutedAsh
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        WorkspaceColorKey.entries.forEach { key ->
                            val selected = key == colorKey
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) ElevatedCrimsonSlate else Color.Transparent)
                                    .border(
                                        width = if (selected) 1.dp else 0.5.dp,
                                        color = if (selected) RonovaCrimson else CrimsonBorderSubtle,
                                        shape = CircleShape
                                    )
                                    .clickable { onColorSelected(key) }
                                    .testTag("workspace_color_${key.wireKey}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(Color(key.badgeBgHex))
                                        .border(1.5.dp, Color(key.badgeTintHex), CircleShape)
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = onSystemPromptChange,
                    label = { Text("Instructions (Optional)") },
                    placeholder = {
                        Text(
                            text = "Custom system prompt scoped to this workspace...",
                            color = MutedAsh
                        )
                    },
                    minLines = 2,
                    maxLines = 4,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        textDirection = TextDirection.Content
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RonovaCrimson,
                        unfocusedBorderColor = CrimsonBorderSubtle,
                        focusedLabelColor = PaleSilverIvory,
                        unfocusedLabelColor = MutedAsh,
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory,
                        focusedContainerColor = ElevatedCrimsonSlate,
                        unfocusedContainerColor = ElevatedCrimsonSlate,
                        cursorColor = RonovaCrimson
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("workspace_prompt_input")
                )

                Spacer(modifier = Modifier.height(2.dp))
            }
        },
        confirmButton = {
            Button(
                onClick = onSave,
                enabled = name.trim().isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElevatedCrimsonSlate,
                    contentColor = PaleSilverIvory,
                    disabledContainerColor = SmokedCrimsonSlate,
                    disabledContentColor = MutedAsh
                ),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = if (name.trim().isNotEmpty()) RonovaCrimson else CrimsonBorderSubtle
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("workspace_save_button")
            ) {
                Text(if (isEditing) "Save" else "Create", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("workspace_cancel_button")
            ) {
                Text("Cancel", color = MutedAsh)
            }
        }
    )
}
