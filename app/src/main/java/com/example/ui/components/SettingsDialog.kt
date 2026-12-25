package com.example.ui.components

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AppLanguage
import com.example.data.model.AppSettings
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.GazeGold
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate

@Composable
fun SettingsDialog(
    currentSettings: AppSettings,
    onSaveSettings: (AppSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedLanguage by remember { mutableStateOf(AppLanguage.fromCode(currentSettings.language)) }
    var thinkingEnabled by remember { mutableStateOf(currentSettings.defaultThinkingEnabled) }
    var isDiagnosticsOpen by remember { mutableStateOf(false) }

    if (isDiagnosticsOpen) {
        RonovaLogDialog(onDismiss = { isDiagnosticsOpen = false })
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .padding(horizontal = 20.dp, vertical = 24.dp),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
            border = androidx.compose.foundation.BorderStroke(1.dp, CrimsonBorderSubtle),
            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(RonovaCrimson.copy(alpha = 0.16f))
                            .border(1.dp, RonovaCrimson.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = null,
                            tint = RonovaCrimson,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Preferences",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = "Workspace behavior, language & diagnostics",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = CrimsonBorderSubtle)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    // 1. Appearance Section
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(
                            icon = Icons.Default.Palette,
                            title = "APPEARANCE",
                            tint = RonovaCrimson
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(ElevatedCrimsonSlate)
                                .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Ronova Obsidian",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PaleSilverIvory
                                )
                                Text(
                                    text = "Crimson & obsidian dark theme active",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedAsh
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(AbyssObsidian)
                                        .border(1.dp, CrimsonBorderSubtle, CircleShape)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(RonovaCrimson)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))

                    // 2. Language & Direction Section
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(
                            icon = Icons.Default.Language,
                            title = "LANGUAGE & DIRECTION",
                            tint = RonovaCrimson
                        )
                        Text(
                            text = "Controls interface direction and composer defaults while preserving mixed text readability.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
                        )

                        AppLanguage.entries.forEach { lang ->
                            val isSelected = selectedLanguage == lang
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (isSelected) RonovaCrimson.copy(alpha = 0.14f) else ElevatedCrimsonSlate.copy(alpha = 0.55f)
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (isSelected) RonovaCrimson.copy(alpha = 0.65f) else CrimsonBorderSubtle,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { selectedLanguage = lang }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("language_option_${lang.code}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = lang.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = PaleSilverIvory
                                    )
                                    val dirSubtitle = when (lang) {
                                        AppLanguage.SYSTEM -> "Follows Android system language"
                                        AppLanguage.ENGLISH -> "Left-to-Right (LTR) interface"
                                        AppLanguage.ARABIC -> "Right-to-Left (RTL) interface"
                                    }
                                    Text(
                                        text = dirSubtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontSize = 11.sp,
                                        color = MutedAsh
                                    )
                                }
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedLanguage = lang },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = RonovaCrimson,
                                        unselectedColor = MutedAsh
                                    )
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))

                    // 3. Reasoning Section
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(
                            icon = Icons.Default.Psychology,
                            title = "REASONING",
                            tint = GazeGold
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(ElevatedCrimsonSlate)
                                .border(
                                    width = 1.dp,
                                    color = if (thinkingEnabled) GazeGold.copy(alpha = 0.45f) else CrimsonBorderSubtle,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { thinkingEnabled = !thinkingEnabled }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp)
                            ) {
                                Text(
                                    text = "Default Reasoning Mode",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PaleSilverIvory
                                )
                                Text(
                                    text = "Enable thinking traces for supporting models",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 11.sp,
                                    color = MutedAsh
                                )
                            }
                            Switch(
                                checked = thinkingEnabled,
                                onCheckedChange = { thinkingEnabled = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = AbyssObsidian,
                                    checkedTrackColor = GazeGold,
                                    uncheckedThumbColor = MutedAsh,
                                    uncheckedTrackColor = SmokedCrimsonSlate,
                                    uncheckedBorderColor = CrimsonBorderSubtle
                                )
                            )
                        }
                    }

                    HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))

                    // 4. Diagnostics / Ronova Log Section
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(
                            icon = Icons.Default.BugReport,
                            title = "DIAGNOSTICS / RONOVA LOG",
                            tint = RonovaCrimson
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(ElevatedCrimsonSlate)
                                .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(12.dp))
                                .clickable { isDiagnosticsOpen = true }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("open_ronova_log_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Ronova Log (Diagnostics)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PaleSilverIvory
                                )
                                Text(
                                    text = "Inspect local logs, analyze warnings, export TXT",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 11.sp,
                                    color = MutedAsh
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Open Diagnostics",
                                tint = MutedAsh,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = CrimsonBorderSubtle)
                Spacer(modifier = Modifier.height(14.dp))

                // Footer Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = "Cancel",
                            color = MutedAsh,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                    Button(
                        onClick = {
                            onSaveSettings(
                                currentSettings.copy(
                                    language = selectedLanguage.code,
                                    defaultThinkingEnabled = thinkingEnabled
                                )
                            )
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RonovaCrimson,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("save_settings_button")
                    ) {
                        Text(
                            text = "Save",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    tint: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
            color = MutedAsh
        )
    }
}
