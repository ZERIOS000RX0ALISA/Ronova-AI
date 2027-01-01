package com.example.ui.onboarding

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.ui.components.RONOVA_PRESET_AVATARS
import com.example.ui.components.RonovaHorizonDivider
import com.example.ui.components.RonovaPresetAvatar
import com.example.ui.theme.GazeGold
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.ronovaPalette

val DEFAULT_ONBOARDING_TRAITS = listOf(
    "Technical",
    "Concise",
    "Analytical",
    "Friendly",
    "Critical",
    "Creative",
    "Academic"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    initialUsername: String = "",
    initialPin: String = "",
    initialAge: String = "",
    initialEmail: String = "",
    initialAvatarIndex: Int = 0,
    initialPersonaTraits: Set<String> = RonovaServerState.DEFAULT_PERSONA_TRAITS,
    onCompleteOnboarding: (
        username: String,
        pin: String,
        age: String,
        email: String,
        avatarIndex: Int,
        personaTraits: Set<String>
    ) -> Unit
) {
    val palette = ronovaPalette
    var selectedAvatarIndex by remember { mutableIntStateOf(initialAvatarIndex) }
    var username by remember { mutableStateOf(RonovaServerClient.sanitizeUsername(initialUsername)) }
    var pin by remember { mutableStateOf(RonovaServerClient.sanitizePin(initialPin)) }
    var confirmPin by remember { mutableStateOf(RonovaServerClient.sanitizePin(initialPin)) }
    var isPinVisible by remember { mutableStateOf(false) }
    var isConfirmPinVisible by remember { mutableStateOf(false) }

    var isOptionalExpanded by remember { mutableStateOf(false) }
    var age by remember { mutableStateOf(initialAge.filter { it.isDigit() }.take(3)) }
    var email by remember { mutableStateOf(initialEmail) }

    var availableTraits by remember {
        mutableStateOf((DEFAULT_ONBOARDING_TRAITS + initialPersonaTraits).distinct())
    }
    var selectedTraits by remember { mutableStateOf(initialPersonaTraits) }
    var isAddTraitDialogOpen by remember { mutableStateOf(false) }
    var customTraitInput by remember { mutableStateOf("") }

    var validationError by remember { mutableStateOf<String?>(null) }

    if (isAddTraitDialogOpen) {
        AlertDialog(
            onDismissRequest = {
                customTraitInput = ""
                isAddTraitDialogOpen = false
            },
            containerColor = palette.surfaceCard,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textPrimary,
            title = { Text("Add Persona Trait") },
            text = {
                OutlinedTextField(
                    value = customTraitInput,
                    onValueChange = { customTraitInput = it.take(28) },
                    label = { Text("Trait keyword") },
                    placeholder = { Text("e.g. Socratic, Direct") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = onboardingTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_trait_dialog_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = customTraitInput.trim()
                        if (cleaned.isNotEmpty()) {
                            if (availableTraits.none { it.equals(cleaned, ignoreCase = true) }) {
                                availableTraits = availableTraits + cleaned
                            }
                            val matchedKey = availableTraits.first { it.equals(cleaned, ignoreCase = true) }
                            selectedTraits = selectedTraits + matchedKey
                        }
                        customTraitInput = ""
                        isAddTraitDialogOpen = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("add_trait_dialog_confirm")
                ) {
                    Text("Add")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        customTraitInput = ""
                        isAddTraitDialogOpen = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel", color = palette.textMuted)
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Subtle ambient crimson radial top glow
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            palette.accent.copy(alpha = 0.20f),
                            palette.background.copy(alpha = 0.40f),
                            palette.background
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header: Ronova winged emblem crest + welcome copy
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier.size(86.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(86.dp)
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            palette.accentFlare.copy(alpha = 0.25f),
                                            palette.accent.copy(alpha = 0.08f),
                                            Color.Transparent
                                        )
                                    )
                                )
                        )
                        Image(
                            painter = painterResource(id = R.drawable.ic_ronova_emblem),
                            contentDescription = "Ronova AI Crest",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(82.dp)
                                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                .drawWithContent {
                                    drawContent()
                                    drawRect(
                                        brush = Brush.radialGradient(
                                            0.0f to Color.White,
                                            0.68f to Color.White,
                                            1.0f to Color.Transparent
                                        ),
                                        blendMode = BlendMode.DstIn
                                    )
                                }
                        )
                    }

                    Text(
                        text = "Welcome to Ronova AI",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Set up your local sovereign identity",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textMuted,
                        textAlign = TextAlign.Center
                    )
                    RonovaHorizonDivider(
                        modifier = Modifier
                            .fillMaxWidth(0.65f)
                            .height(14.dp)
                    )
                }

                // Avatar Selector
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "CHOOSE IDENTITY AVATAR",
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 1.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textMuted
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RONOVA_PRESET_AVATARS.forEach { preset ->
                            val isSelected = selectedAvatarIndex == preset.index
                            Box(
                                modifier = Modifier
                                    .size(62.dp)
                                    .clip(CircleShape)
                                    .clickable(
                                        role = Role.RadioButton,
                                        onClickLabel = "Select ${preset.label} avatar"
                                    ) {
                                        selectedAvatarIndex = preset.index
                                    }
                                    .testTag("onboarding_avatar_${preset.index}"),
                                contentAlignment = Alignment.Center
                            ) {
                                RonovaPresetAvatar(
                                    avatarIndex = preset.index,
                                    size = if (isSelected) 56.dp else 50.dp,
                                    showSelectionRing = isSelected,
                                    showEditBadge = isSelected
                                )
                            }
                        }
                    }
                }

                // Required Fields Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = palette.surfaceCard),
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "REQUIRED IDENTITY",
                            style = MaterialTheme.typography.labelSmall,
                            letterSpacing = 1.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.accentFlare
                        )

                        OutlinedTextField(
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
                                    text = "Used to create your dedicated memory folder on Ronova Server",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textMuted
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = onboardingTextFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_username_input")
                        )

                        OutlinedTextField(
                            value = pin,
                            onValueChange = { raw ->
                                pin = RonovaServerClient.sanitizePin(raw)
                                validationError = null
                            },
                            label = { Text("Server Passcode (PIN)") },
                            placeholder = { Text("Enter passcode") },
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
                                    modifier = Modifier.testTag("onboarding_pin_visibility_toggle")
                                ) {
                                    Icon(
                                        imageVector = if (isPinVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (isPinVisible) "Hide PIN" else "Show PIN",
                                        tint = palette.textMuted
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = onboardingTextFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_pin_input")
                        )

                        val hasConfirmMismatch = confirmPin.isNotEmpty() && pin != confirmPin
                        OutlinedTextField(
                            value = confirmPin,
                            onValueChange = { raw ->
                                confirmPin = RonovaServerClient.sanitizePin(raw)
                                validationError = null
                            },
                            label = { Text("Confirm PIN") },
                            placeholder = { Text("Re-enter passcode") },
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
                                    onClick = { isConfirmPinVisible = !isConfirmPinVisible },
                                    modifier = Modifier.testTag("onboarding_confirm_pin_visibility_toggle")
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
                            colors = onboardingTextFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_confirm_pin_input")
                        )
                    }
                }

                // Optional Fields Expandable Section
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = palette.surfaceCard),
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable { isOptionalExpanded = !isOptionalExpanded }
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .testTag("onboarding_optional_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Optional Details",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary
                                )
                                Text(
                                    text = "Age & email for future search & browser integration",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 11.sp,
                                    color = palette.textMuted
                                )
                            }
                            Icon(
                                imageVector = if (isOptionalExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = if (isOptionalExpanded) "Collapse optional details" else "Expand optional details",
                                tint = palette.textMuted
                            )
                        }

                        AnimatedVisibility(visible = isOptionalExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                HorizontalDivider(color = palette.borderSubtle.copy(alpha = 0.7f))
                                OutlinedTextField(
                                    value = age,
                                    onValueChange = { raw ->
                                        age = raw.filter { it.isDigit() }.take(3)
                                    },
                                    label = { Text("Age (Optional)") },
                                    placeholder = { Text("e.g. 26") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = onboardingTextFieldColors(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("onboarding_age_input")
                                )
                                OutlinedTextField(
                                    value = email,
                                    onValueChange = { email = it },
                                    label = { Text("Email (Optional)") },
                                    placeholder = { Text("you@example.com") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Email,
                                            contentDescription = null,
                                            tint = palette.textMuted
                                        )
                                    },
                                    supportingText = {
                                        Text(
                                            text = "Used for future search & browser integration",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textMuted
                                        )
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = onboardingTextFieldColors(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("onboarding_email_input")
                                )
                            }
                        }
                    }
                }

                // AI Persona Traits Multi-Select Chips
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = palette.surfaceCard),
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Psychology,
                                contentDescription = null,
                                tint = GazeGold,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "AI PERSONA TRAITS",
                                style = MaterialTheme.typography.labelSmall,
                                letterSpacing = 1.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textMuted
                            )
                        }
                        Text(
                            text = "Select preferred response styles for your local sovereign assistant.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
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
                                        .testTag("onboarding_trait_$trait"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                        selectedLabelColor = palette.textPrimary,
                                        selectedLeadingIconColor = palette.accentFlare,
                                        containerColor = palette.surfaceElevated,
                                        labelColor = palette.textMuted
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = isSelected,
                                        borderColor = if (isSelected) palette.accent else palette.borderSubtle
                                    )
                                )
                            }

                            FilterChip(
                                selected = false,
                                onClick = { isAddTraitDialogOpen = true },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        tint = GazeGold,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        text = "+ Add Trait",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = GazeGold
                                    )
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("onboarding_add_trait_button"),
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = GazeGold.copy(alpha = 0.10f),
                                    labelColor = GazeGold
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = false,
                                    borderColor = GazeGold.copy(alpha = 0.45f)
                                )
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = validationError != null) {
                    validationError?.let { err ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(StatusErrorCrimson.copy(alpha = 0.14f))
                                .border(1.dp, StatusErrorCrimson.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("onboarding_validation_error"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                                validationError = "Please enter a Server Passcode (PIN)."
                            }
                            cleanPin != cleanConfirm -> {
                                validationError = "Passcodes do not match. Please confirm your PIN."
                            }
                            else -> {
                                validationError = null
                                onCompleteOnboarding(
                                    cleanUser,
                                    cleanPin,
                                    age.filter { it.isDigit() }.take(3),
                                    email.trim(),
                                    selectedAvatarIndex,
                                    selectedTraits
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .testTag("onboarding_confirm_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = "Confirm & Get Started",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun onboardingTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ronovaPalette.accent,
    unfocusedBorderColor = ronovaPalette.borderSubtle,
    errorBorderColor = StatusErrorCrimson,
    focusedContainerColor = ronovaPalette.surfaceElevated,
    unfocusedContainerColor = ronovaPalette.surfaceElevated,
    focusedLabelColor = ronovaPalette.accent,
    unfocusedLabelColor = ronovaPalette.textMuted,
    focusedTextColor = ronovaPalette.textPrimary,
    unfocusedTextColor = ronovaPalette.textPrimary,
    focusedPlaceholderColor = ronovaPalette.textMuted,
    unfocusedPlaceholderColor = ronovaPalette.textMuted
)
