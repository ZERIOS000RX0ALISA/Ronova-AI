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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AppLanguage
import com.example.data.model.AppSettings
import com.example.domain.ronova.RonovaServerClient
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate

@Composable
fun SettingsDialog(
    currentSettings: AppSettings,
    initialRonovaUsername: String = "",
    initialRonovaPin: String = "",
    onSaveSettings: (AppSettings) -> Unit,
    onSaveRonovaCredentials: ((String, String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var selectedLanguage by remember { mutableStateOf(AppLanguage.fromCode(currentSettings.language)) }
    var thinkingEnabled by remember { mutableStateOf(currentSettings.defaultThinkingEnabled) }
    var ronovaUsername by remember { mutableStateOf(initialRonovaUsername) }
    var ronovaPin by remember { mutableStateOf(initialRonovaPin) }
    var isPinVisible by remember { mutableStateOf(false) }
    var isDiagnosticsOpen by remember { mutableStateOf(false) }

    if (isDiagnosticsOpen) {
        RonovaLogDialog(onDismiss = { isDiagnosticsOpen = false })
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp)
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
                            .background(RonovaCrimson.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = null,
                            tint = HorizonFlare,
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
                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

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
                                .background(Color.White.copy(alpha = 0.04f))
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

                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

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
                                        if (isSelected) RonovaCrimson.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.04f)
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

                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                    // 3. Reasoning Section
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader(
                            icon = Icons.Default.Psychology,
                            title = "REASONING",
                            tint = HorizonFlare
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.04f))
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
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = RonovaCrimson,
                                    uncheckedThumbColor = MutedAsh,
                                    uncheckedTrackColor = Color.White.copy(alpha = 0.08f),
                                    uncheckedBorderColor = Color.Transparent
                                )
                            )
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                    // 4. Local Identity (Memory Profile) for Ronova Server
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader(
                            icon = Icons.Default.Person,
                            title = "LOCAL IDENTITY (MEMORY PROFILE)",
                            tint = HorizonFlare
                        )
                        Text(
                            text = "Isolates long-term memory per user on Ronova Server (sent via X-Ronova-User & X-Ronova-Pin).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
                        )
                        TextField(
                            value = ronovaUsername,
                            onValueChange = { raw ->
                                ronovaUsername = RonovaServerClient.sanitizeUsername(raw)
                            },
                            label = { Text("Username") },
                            placeholder = { Text("e.g. ronova_user") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    tint = MutedAsh
                                )
                            },
                            supportingText = {
                                Text(
                                    text = "Letters, numbers, _ and - only",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedAsh
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.White.copy(alpha = 0.05f),
                                unfocusedContainerColor = Color.White.copy(alpha = 0.04f),
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                disabledIndicatorColor = Color.Transparent,
                                errorIndicatorColor = Color.Transparent,
                                focusedLabelColor = HorizonFlare,
                                unfocusedLabelColor = MutedAsh,
                                focusedTextColor = PaleSilverIvory,
                                unfocusedTextColor = PaleSilverIvory,
                                focusedPlaceholderColor = MutedAsh,
                                unfocusedPlaceholderColor = MutedAsh
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_ronova_username_input")
                        )
                        TextField(
                            value = ronovaPin,
                            onValueChange = { ronovaPin = it },
                            label = { Text("PIN / Passcode") },
                            placeholder = { Text("Enter server PIN") },
                            singleLine = true,
                            visualTransformation = if (isPinVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = MutedAsh
                                )
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = { isPinVisible = !isPinVisible },
                                    modifier = Modifier.testTag("settings_ronova_pin_visibility_toggle")
                                ) {
                                    Icon(
                                        imageVector = if (isPinVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (isPinVisible) "Hide PIN" else "Show PIN",
                                        tint = MutedAsh
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.White.copy(alpha = 0.05f),
                                unfocusedContainerColor = Color.White.copy(alpha = 0.04f),
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                disabledIndicatorColor = Color.Transparent,
                                errorIndicatorColor = Color.Transparent,
                                focusedLabelColor = HorizonFlare,
                                unfocusedLabelColor = MutedAsh,
                                focusedTextColor = PaleSilverIvory,
                                unfocusedTextColor = PaleSilverIvory,
                                focusedPlaceholderColor = MutedAsh,
                                unfocusedPlaceholderColor = MutedAsh
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_ronova_pin_input")
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                    // 5. Diagnostics / Ronova Log Section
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
                                .background(Color.White.copy(alpha = 0.04f))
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

                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                Spacer(modifier = Modifier.height(12.dp))

                // Pinned Footer Buttons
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
                            onSaveRonovaCredentials?.invoke(ronovaUsername, ronovaPin)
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
