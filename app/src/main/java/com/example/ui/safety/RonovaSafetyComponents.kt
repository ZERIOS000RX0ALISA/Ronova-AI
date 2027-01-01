package com.example.ui.safety

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.safety.SafetyEvent
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.StatusWarningOrange
import com.example.ui.theme.ronovaPalette

@Composable
fun KidsModeTopStatusPill(
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
    Surface(
        modifier = modifier.testTag("kids_mode_status_pill"),
        shape = RoundedCornerShape(999.dp),
        color = palette.accentMuted.copy(alpha = 0.42f),
        border = BorderStroke(0.5.dp, palette.accent.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.VerifiedUser,
                contentDescription = "Kids Mode safety status",
                tint = StatusSuccessEmerald,
                modifier = Modifier.size(11.dp)
            )
            Text(
                text = "Kids • Self-Safety",
                style = MaterialTheme.typography.labelSmall,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun CollamSanitizedNoticeBadge(
    notice: String,
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("collam_sanitized_notice_badge"),
        shape = RoundedCornerShape(10.dp),
        color = palette.surfaceElevated.copy(alpha = 0.78f),
        border = BorderStroke(0.5.dp, StatusWarningOrange.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = "Prompt adjusted for safety",
                tint = StatusWarningOrange,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = notice,
                style = MaterialTheme.typography.labelSmall.copy(
                    textDirection = TextDirection.Content
                ),
                color = palette.textPrimary.copy(alpha = 0.88f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun RonovaSafetyBlockCard(
    safetyEvent: SafetyEvent,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    isUnlocking: Boolean = false,
    onUnlockWithPin: (() -> Unit)? = null,
    onOpenSupportResources: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null
) {
    val palette = ronovaPalette
    val isSupportCard = safetyEvent.showSupportResources
    val showPinUnlock = safetyEvent.canUnlockWithPin && !isSupportCard && onUnlockWithPin != null
    val borderColor = if (isSupportCard) {
        StatusWarningOrange.copy(alpha = 0.48f)
    } else {
        palette.accent.copy(alpha = 0.72f)
    }
    val iconTint = if (isSupportCard) StatusWarningOrange else palette.accentFlare
    val iconContainer = if (isSupportCard) {
        StatusWarningOrange.copy(alpha = 0.14f)
    } else {
        palette.accentMuted.copy(alpha = 0.55f)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("ronova_safety_block_card"),
        shape = RoundedCornerShape(14.dp),
        color = palette.surfaceCard,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(if (compact) 12.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 32.dp else 36.dp)
                        .clip(CircleShape)
                        .background(iconContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSupportCard) Icons.Default.Favorite else Icons.Default.WarningAmber,
                        contentDescription = if (isSupportCard) "Support resources available" else "Safety policy notice",
                        tint = iconTint,
                        modifier = Modifier.size(if (compact) 18.dp else 20.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = safetyEvent.effectiveTitle,
                        style = (if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium).copy(
                            textDirection = TextDirection.Content
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = safetyEvent.effectiveMessage,
                        style = MaterialTheme.typography.bodySmall.copy(
                            textDirection = TextDirection.Content
                        ),
                        color = palette.textPrimary.copy(alpha = 0.84f)
                    )
                }

                if (onDismiss != null) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("safety_card_dismiss_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss safety notice",
                            tint = palette.textMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (isSupportCard && onOpenSupportResources != null) {
                Button(
                    onClick = onOpenSupportResources,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.surfaceElevated,
                        contentColor = palette.textPrimary
                    ),
                    border = BorderStroke(0.75.dp, StatusWarningOrange.copy(alpha = 0.5f)),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("safety_support_resources_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = null,
                        tint = StatusWarningOrange,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Support & Safety Resources",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )
                }
            } else if (showPinUnlock) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onUnlockWithPin,
                        enabled = !isUnlocking,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = palette.textPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("safety_unlock_adult_mode_button")
                    ) {
                        if (isUnlocking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = palette.textPrimary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isUnlocking) "Unlocking..." else "Unlock (PIN)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (onRetry != null && !compact) {
                        OutlinedButton(
                            onClick = onRetry,
                            enabled = !isUnlocking,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.75.dp, palette.borderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.textPrimary),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("safety_retry_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Retry request",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            } else if (!isSupportCard && onRetry != null) {
                OutlinedButton(
                    onClick = onRetry,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(0.75.dp, palette.accent.copy(alpha = 0.45f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.textPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("safety_retry_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Retry Request",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

enum class SafetyPinDialogMode {
    VERIFY_TO_SWITCH,
    SET_OR_CHANGE_PIN
}

@Composable
fun SafetyPinDialog(
    mode: SafetyPinDialogMode,
    title: String,
    subtitle: String,
    hasExistingPin: Boolean = false,
    confirmLabel: String = "Confirm",
    isSubmitting: Boolean = false,
    externalError: String? = null,
    onDismiss: () -> Unit,
    onSubmitVerify: (pin: String) -> Unit = {},
    onSubmitSetPin: (newPin: String, currentPin: String?) -> Unit = { _, _ -> }
) {
    var currentPinInput by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var confirmPinInput by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val palette = ronovaPalette

    val displayedError = localError ?: externalError

    fun submit() {
        localError = null
        if (mode == SafetyPinDialogMode.SET_OR_CHANGE_PIN) {
            if (hasExistingPin && (currentPinInput.length !in 4..6 || !currentPinInput.all { it.isDigit() })) {
                localError = "Enter your current 4 to 6 digit Safety PIN."
                return
            }
            if (pinInput.length !in 4..6 || !pinInput.all { it.isDigit() }) {
                localError = "New Safety PIN must be 4 to 6 digits."
                return
            }
            if (pinInput != confirmPinInput) {
                localError = "PIN entries do not match."
                return
            }
            onSubmitSetPin(pinInput, currentPinInput.takeIf { hasExistingPin && it.isNotBlank() })
        } else {
            if (pinInput.length !in 4..6 || !pinInput.all { it.isDigit() }) {
                localError = "Enter a 4 to 6 digit numeric Safety PIN."
                return
            }
            onSubmitVerify(pinInput)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        modifier = Modifier.testTag("safety_pin_dialog"),
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        icon = {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = "Safety PIN",
                tint = palette.accentFlare,
                modifier = Modifier.size(24.dp)
            )
        },
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )

                if (mode == SafetyPinDialogMode.SET_OR_CHANGE_PIN && hasExistingPin) {
                    OutlinedTextField(
                        value = currentPinInput,
                        onValueChange = { raw ->
                            currentPinInput = raw.filter { it.isDigit() }.take(6)
                            localError = null
                        },
                        label = { Text("Current Safety PIN") },
                        placeholder = { Text("4–6 digits") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Next
                        ),
                        colors = safetyPinFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("safety_current_pin_input")
                    )
                }

                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { raw ->
                        pinInput = raw.filter { it.isDigit() }.take(6)
                        localError = null
                    },
                    label = {
                        Text(
                            if (mode == SafetyPinDialogMode.SET_OR_CHANGE_PIN) {
                                "New Safety PIN"
                            } else {
                                "Safety PIN"
                            }
                        )
                    },
                    placeholder = { Text("4–6 digits") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = if (mode == SafetyPinDialogMode.SET_OR_CHANGE_PIN) ImeAction.Next else ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (!isSubmitting) submit() }
                    ),
                    colors = safetyPinFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("safety_pin_input")
                )

                if (mode == SafetyPinDialogMode.SET_OR_CHANGE_PIN) {
                    OutlinedTextField(
                        value = confirmPinInput,
                        onValueChange = { raw ->
                            confirmPinInput = raw.filter { it.isDigit() }.take(6)
                            localError = null
                        },
                        label = { Text("Confirm New PIN") },
                        placeholder = { Text("Repeat 4–6 digits") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { if (!isSubmitting) submit() }
                        ),
                        colors = safetyPinFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("safety_confirm_pin_input")
                    )
                }

                if (!displayedError.isNullOrBlank()) {
                    Text(
                        text = displayedError,
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusErrorCrimson,
                        modifier = Modifier.testTag("safety_pin_error_text")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { submit() },
                enabled = !isSubmitting,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.textPrimary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("safety_pin_confirm_button")
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = palette.textPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (isSubmitting) "Verifying..." else confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("safety_pin_cancel_button")
            ) {
                Text("Cancel", color = palette.textMuted)
            }
        }
    )
}

@Composable
private fun safetyPinFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ronovaPalette.accent,
    unfocusedBorderColor = ronovaPalette.borderSubtle,
    focusedLabelColor = ronovaPalette.textPrimary,
    unfocusedLabelColor = ronovaPalette.textMuted,
    cursorColor = ronovaPalette.accentFlare,
    focusedTextColor = ronovaPalette.textPrimary,
    unfocusedTextColor = ronovaPalette.textPrimary,
    focusedContainerColor = ronovaPalette.background.copy(alpha = 0.45f),
    unfocusedContainerColor = ronovaPalette.background.copy(alpha = 0.35f)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupportResourcesBottomSheet(
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val palette = ronovaPalette

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceCard,
        contentColor = palette.textPrimary,
        modifier = Modifier.testTag("support_resources_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(StatusWarningOrange.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = "Support and care",
                        tint = StatusWarningOrange,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column {
                    Text(
                        text = "Support & Crisis Resources",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Confidential, compassionate help is available 24/7.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }
            }

            Text(
                text = "If you or someone you know is in distress, feeling overwhelmed, or thinking about self-harm, please reach out right away. Trained counselors can listen and help you stay safe.",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary.copy(alpha = 0.9f)
            )

            SupportResourceItem(
                title = "988 Suicide & Crisis Lifeline (US & Canada)",
                detail = "Call or text 988 — free, confidential support 24/7."
            )
            SupportResourceItem(
                title = "Crisis Text Line",
                detail = "Text HOME to 741741 (US/Canada) or 85258 (UK) to connect with a crisis counselor."
            )
            SupportResourceItem(
                title = "Emergency Services",
                detail = "Call 911 (US/Canada), 112 (EU), or 999 (UK), or go to your nearest hospital emergency department."
            )
            SupportResourceItem(
                title = "International Crisis Helplines",
                detail = "Visit findahelpline.com or befrienders.org to locate local confidential hotlines worldwide."
            )

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.surfaceElevated,
                    contentColor = palette.textPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("support_resources_close_button")
            ) {
                Text("Close")
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SupportResourceItem(
    title: String,
    detail: String
) {
    val palette = ronovaPalette
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surfaceElevated,
        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted
            )
        }
    }
}
