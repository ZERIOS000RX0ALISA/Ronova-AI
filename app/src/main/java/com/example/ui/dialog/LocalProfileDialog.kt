package com.example.ui.dialog

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.ui.components.RONOVA_PRESET_AVATARS
import com.example.ui.components.RonovaPresetAvatar
import com.example.ui.onboarding.DEFAULT_ONBOARDING_TRAITS
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.ronovaPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalProfileDialog(
    serverState: RonovaServerState,
    onSaveProfile: (
        username: String,
        pin: String,
        age: String,
        email: String,
        avatarIndex: Int,
        personaTraits: Set<String>
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var avatarIndex by remember { mutableIntStateOf(serverState.avatarIndex) }
    var username by remember { mutableStateOf(serverState.username) }
    var age by remember { mutableStateOf(serverState.age) }
    var email by remember { mutableStateOf(serverState.email) }
    var pin by remember { mutableStateOf(serverState.pin) }
    var confirmPin by remember { mutableStateOf(serverState.pin) }
    var isPinVisible by remember { mutableStateOf(false) }
    var isConfirmPinVisible by remember { mutableStateOf(false) }

    var availableTraits by remember {
        mutableStateOf((DEFAULT_ONBOARDING_TRAITS + serverState.personaTraits).distinct())
    }
    var selectedTraits by remember { mutableStateOf(serverState.personaTraits) }
    var isAddTraitOpen by remember { mutableStateOf(false) }
    var customTraitText by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }
    val palette = ronovaPalette

    if (isAddTraitOpen) {
        AlertDialog(
            onDismissRequest = {
                customTraitText = ""
                isAddTraitOpen = false
            },
            containerColor = palette.surfaceCard,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textPrimary,
            title = { Text("Add Persona Trait") },
            text = {
                TextField(
                    value = customTraitText,
                    onValueChange = { customTraitText = it.take(28) },
                    label = { Text("Trait keyword") },
                    placeholder = { Text("e.g. Concise, Formal") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = profileTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("local_profile_add_trait_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = customTraitText.trim()
                        if (cleaned.isNotEmpty()) {
                            if (availableTraits.none { it.equals(cleaned, ignoreCase = true) }) {
                                availableTraits = availableTraits + cleaned
                            }
                            val matchedKey = availableTraits.first { it.equals(cleaned, ignoreCase = true) }
                            selectedTraits = selectedTraits + matchedKey
                        }
                        customTraitText = ""
                        isAddTraitOpen = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("local_profile_add_trait_confirm")
                ) {
                    Text("Add")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        customTraitText = ""
                        isAddTraitOpen = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel", color = palette.textMuted)
                }
            }
        )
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
                    .widthIn(max = 540.dp),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = palette.surfaceCard),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    // Header with active Avatar + Title
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RonovaPresetAvatar(
                            avatarIndex = avatarIndex,
                            size = 46.dp,
                            showSelectionRing = true
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Local Profile",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                            Text(
                                text = "Sovereign user identity & persona preferences",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Memory partition note
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.04f))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderShared,
                            contentDescription = null,
                            tint = palette.accentFlare,
                            modifier = Modifier.size(16.dp)
                        )
                        val folderPreview = username.ifBlank { "<Username>" }
                        Text(
                            text = "Used for local memory partitioning under memory/$folderPreview/ on Ronova Server",
                            style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                            color = palette.textPrimary.copy(alpha = 0.88f)
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                    // Scrollable Form Body
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // 1. Avatar Selection
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "AVATAR",
                                style = MaterialTheme.typography.labelSmall,
                                letterSpacing = 1.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textMuted
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RONOVA_PRESET_AVATARS.forEach { preset ->
                                    val isSelected = avatarIndex == preset.index
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(CircleShape)
                                            .clickable(
                                                role = Role.RadioButton,
                                                onClickLabel = "Select ${preset.label} avatar"
                                            ) {
                                                avatarIndex = preset.index
                                            }
                                            .testTag("local_profile_avatar_${preset.index}"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        RonovaPresetAvatar(
                                            avatarIndex = preset.index,
                                            size = if (isSelected) 50.dp else 44.dp,
                                            showSelectionRing = isSelected,
                                            showEditBadge = isSelected
                                        )
                                    }
                                }
                            }
                        }

                        // 2. Identity Fields
                        TextField(
                            value = username,
                            onValueChange = { raw ->
                                username = RonovaServerClient.sanitizeUsername(raw)
                                validationError = null
                            },
                            label = { Text("Username") },
                            placeholder = { Text("e.g. Alexander") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    tint = palette.textMuted
                                )
                            },
                            supportingText = {
                                Text(
                                    text = "Alphanumeric, _ and - only (max 32 chars)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textMuted
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = profileTextFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("local_profile_username_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            TextField(
                                value = age,
                                onValueChange = { raw ->
                                    age = raw.filter { it.isDigit() }.take(3)
                                },
                                label = { Text("Age") },
                                placeholder = { Text("Optional") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(12.dp),
                                colors = profileTextFieldColors(),
                                modifier = Modifier
                                    .weight(0.36f)
                                    .testTag("local_profile_age_input")
                            )
                            TextField(
                                value = email,
                                onValueChange = { email = it },
                                label = { Text("Email") },
                                placeholder = { Text("Optional") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Email,
                                        contentDescription = null,
                                        tint = palette.textMuted
                                    )
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = profileTextFieldColors(),
                                modifier = Modifier
                                    .weight(0.64f)
                                    .testTag("local_profile_email_input")
                            )
                        }

                        HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                        // 3. AI Persona Traits
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Psychology,
                                    contentDescription = null,
                                    tint = palette.accentFlare,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "AI PERSONA TRAITS",
                                    style = MaterialTheme.typography.labelSmall,
                                    letterSpacing = 1.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.textMuted
                                )
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                availableTraits.forEach { trait ->
                                    val isSelected = selectedTraits.contains(trait)
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = {
                                            selectedTraits = if (isSelected) {
                                                selectedTraits - trait
                                            } else {
                                                selectedTraits + trait
                                            }
                                        },
                                        leadingIcon = if (isSelected) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        } else null,
                                        label = {
                                            Text(
                                                text = trait,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("local_profile_trait_$trait"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                            selectedLabelColor = palette.textPrimary,
                                            selectedLeadingIconColor = palette.accentFlare,
                                            containerColor = Color.White.copy(alpha = 0.05f),
                                            labelColor = palette.textMuted
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = Color.Transparent,
                                            selectedBorderColor = Color.Transparent
                                        )
                                    )
                                }

                                FilterChip(
                                    selected = false,
                                    onClick = { isAddTraitOpen = true },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = null,
                                            tint = palette.accentFlare,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = "+ Add Trait",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.textPrimary
                                        )
                                    },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("local_profile_add_trait_button"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = palette.accent.copy(alpha = 0.14f),
                                        labelColor = palette.textPrimary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = false,
                                        borderColor = Color.Transparent,
                                        selectedBorderColor = Color.Transparent
                                    )
                                )
                            }
                        }

                        HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                        // 4. Server Passcode (PIN) Update
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "SERVER PASSCODE (PIN)",
                                style = MaterialTheme.typography.labelSmall,
                                letterSpacing = 1.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textMuted
                            )
                            TextField(
                                value = pin,
                                onValueChange = { raw ->
                                    pin = RonovaServerClient.sanitizePin(raw)
                                    validationError = null
                                },
                                label = { Text("Server PIN") },
                                placeholder = { Text("Enter server PIN") },
                                singleLine = true,
                                visualTransformation = if (isPinVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = palette.textMuted
                                    )
                                },
                                trailingIcon = {
                                    IconButton(
                                        onClick = { isPinVisible = !isPinVisible },
                                        modifier = Modifier.testTag("local_profile_pin_visibility_toggle")
                                    ) {
                                        Icon(
                                            imageVector = if (isPinVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (isPinVisible) "Hide PIN" else "Show PIN",
                                            tint = palette.textMuted
                                        )
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = profileTextFieldColors(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("local_profile_pin_input")
                            )

                            val hasConfirmMismatch = confirmPin.isNotEmpty() && pin != confirmPin
                            TextField(
                                value = confirmPin,
                                onValueChange = { raw ->
                                    confirmPin = RonovaServerClient.sanitizePin(raw)
                                    validationError = null
                                },
                                label = { Text("Confirm PIN") },
                                placeholder = { Text("Re-enter server PIN") },
                                singleLine = true,
                                isError = hasConfirmMismatch,
                                visualTransformation = if (isConfirmPinVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = if (hasConfirmMismatch) StatusErrorCrimson else palette.textMuted
                                    )
                                },
                                trailingIcon = {
                                    IconButton(
                                        onClick = { isConfirmPinVisible = !isConfirmPinVisible }
                                    ) {
                                        Icon(
                                            imageVector = if (isConfirmPinVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (isConfirmPinVisible) "Hide Confirm PIN" else "Show Confirm PIN",
                                            tint = palette.textMuted
                                        )
                                    }
                                },
                                supportingText = if (hasConfirmMismatch) {
                                    {
                                        Text(
                                            text = "PINs do not match",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = StatusErrorCrimson
                                        )
                                    }
                                } else null,
                                shape = RoundedCornerShape(12.dp),
                                colors = profileTextFieldColors(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("local_profile_confirm_pin_input")
                            )
                        }

                    }

                    AnimatedVisibility(visible = validationError != null) {
                        validationError?.let { err ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(StatusErrorCrimson.copy(alpha = 0.14f))
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("local_profile_validation_error"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = StatusErrorCrimson,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                    Spacer(modifier = Modifier.height(12.dp))

                    // Pinned Footer Actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("local_profile_cancel_button")
                        ) {
                            Text(
                                text = "Cancel",
                                color = palette.textMuted,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Spacer(modifier = Modifier.size(8.dp))
                        Button(
                            onClick = {
                                val cleanUser = RonovaServerClient.sanitizeUsername(username)
                                val cleanPin = RonovaServerClient.sanitizePin(pin)
                                val cleanConfirm = RonovaServerClient.sanitizePin(confirmPin)
                                when {
                                    cleanUser.isBlank() -> {
                                        validationError = "Please enter a valid username (letters, numbers, _ or -)."
                                    }
                                    cleanPin.isBlank() -> {
                                        validationError = "Server Passcode (PIN) cannot be empty."
                                    }
                                    cleanPin != cleanConfirm -> {
                                        validationError = "Passcodes do not match. Please re-enter Confirm PIN."
                                    }
                                    else -> {
                                        validationError = null
                                        onSaveProfile(
                                            cleanUser,
                                            cleanPin,
                                            age.filter { it.isDigit() }.take(3),
                                            email.trim(),
                                            avatarIndex,
                                            selectedTraits
                                        )
                                        onDismiss()
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accent,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("local_profile_save_button")
                        ) {
                            Text(
                                text = "Save Changes",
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
private fun profileTextFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = Color.White.copy(alpha = 0.05f),
    unfocusedContainerColor = Color.White.copy(alpha = 0.04f),
    errorContainerColor = StatusErrorCrimson.copy(alpha = 0.10f),
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    errorIndicatorColor = Color.Transparent,
    focusedLabelColor = ronovaPalette.accentFlare,
    unfocusedLabelColor = ronovaPalette.textMuted,
    focusedTextColor = ronovaPalette.textPrimary,
    unfocusedTextColor = ronovaPalette.textPrimary,
    focusedPlaceholderColor = ronovaPalette.textMuted,
    unfocusedPlaceholderColor = ronovaPalette.textMuted
)
