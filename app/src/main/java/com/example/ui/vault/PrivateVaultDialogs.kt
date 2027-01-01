package com.example.ui.vault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.Workspace
import com.example.data.security.PrivateVaultManager
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.ronovaPalette

@Composable
fun PrivateVaultSetupDialog(
    biometricAvailable: Boolean,
    onConfirmSetup: (passcode: String, enableBiometric: Boolean) -> Boolean,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    var passcode by remember { mutableStateOf("") }
    var confirmPasscode by remember { mutableStateOf("") }
    var enableBiometric by remember(biometricAvailable) { mutableStateOf(biometricAvailable) }
    var showPasscode by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    BackHandler { onDismiss() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        modifier = Modifier.testTag("vault_setup_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = "Private Vault Setup",
                    tint = palette.accentFlare,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "Set Up Private Vault",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Create a PIN or password (4+ characters) to hide isolated workspaces. Vault chats stay local and never sync to Miyo or SilverPlace.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )

                OutlinedTextField(
                    value = passcode,
                    onValueChange = {
                        passcode = it
                        errorMessage = null
                    },
                    label = { Text("Vault PIN or Password") },
                    singleLine = true,
                    visualTransformation = if (showPasscode) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showPasscode = !showPasscode }) {
                            Icon(
                                imageVector = if (showPasscode) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showPasscode) "Hide passcode" else "Show passcode",
                                tint = palette.textMuted
                            )
                        }
                    },
                    colors = vaultFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_setup_pin_input")
                )

                OutlinedTextField(
                    value = confirmPasscode,
                    onValueChange = {
                        confirmPasscode = it
                        errorMessage = null
                    },
                    label = { Text("Confirm PIN or Password") },
                    singleLine = true,
                    visualTransformation = if (showPasscode) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    colors = vaultFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_setup_confirm_input")
                )

                if (biometricAvailable) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceElevated)
                            .border(1.dp, palette.borderSubtle, RoundedCornerShape(12.dp))
                            .clickable { enableBiometric = !enableBiometric }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fingerprint,
                                contentDescription = null,
                                tint = palette.accentFlare,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Enable Biometric Unlock",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary
                            )
                        }
                        Switch(
                            checked = enableBiometric,
                            onCheckedChange = null,
                            modifier = Modifier.testTag("vault_setup_biometric_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = palette.accent,
                                uncheckedThumbColor = palette.textMuted,
                                uncheckedTrackColor = palette.surfaceCard
                            )
                        )
                    }
                }

                errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusErrorCrimson,
                        modifier = Modifier.testTag("vault_setup_error")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = passcode.trim()
                    val trimmedConfirm = confirmPasscode.trim()
                    when {
                        trimmed.length < PrivateVaultManager.MIN_PASSCODE_LENGTH -> {
                            errorMessage = "Use at least ${PrivateVaultManager.MIN_PASSCODE_LENGTH} characters."
                        }
                        trimmed != trimmedConfirm -> {
                            errorMessage = "Entries do not match."
                        }
                        else -> {
                            val ok = onConfirmSetup(trimmed, enableBiometric)
                            if (!ok) {
                                errorMessage = "Unable to store vault credential securely."
                            }
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("vault_setup_submit_button")
            ) {
                Text("Enable Vault", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("vault_setup_cancel_button")
            ) {
                Text("Cancel", color = palette.textMuted)
            }
        }
    )
}

@Composable
fun PrivateVaultUnlockDialog(
    biometricAvailable: Boolean,
    biometricEnabled: Boolean,
    failedAttempts: Int,
    onVerifyPasscode: (String) -> Boolean,
    onRequestBiometric: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    var passcode by remember { mutableStateOf("") }
    var showPasscode by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    BackHandler { onDismiss() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        modifier = Modifier.testTag("vault_unlock_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = "Unlock Private Vault",
                    tint = palette.accentFlare,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "Unlock Private Vault",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Enter your Vault PIN or password to access isolated workspaces and chats.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )

                OutlinedTextField(
                    value = passcode,
                    onValueChange = {
                        passcode = it
                        errorMessage = null
                    },
                    label = { Text("Vault PIN or Password") },
                    singleLine = true,
                    visualTransformation = if (showPasscode) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showPasscode = !showPasscode }) {
                            Icon(
                                imageVector = if (showPasscode) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showPasscode) "Hide passcode" else "Show passcode",
                                tint = palette.textMuted
                            )
                        }
                    },
                    colors = vaultFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_unlock_pin_input")
                )

                if (biometricAvailable && biometricEnabled) {
                    OutlinedButton(
                        onClick = onRequestBiometric,
                        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("vault_unlock_biometric_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Fingerprint,
                            contentDescription = null,
                            tint = palette.accentFlare,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Unlock with Biometrics",
                            color = palette.textPrimary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                errorMessage?.let { err ->
                    val suffix = if (failedAttempts > 1) " ($failedAttempts attempts)" else ""
                    Text(
                        text = "$err$suffix",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusErrorCrimson,
                        modifier = Modifier.testTag("vault_unlock_error")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = passcode.trim()
                    if (trimmed.length < PrivateVaultManager.MIN_PASSCODE_LENGTH) {
                        errorMessage = "Enter at least ${PrivateVaultManager.MIN_PASSCODE_LENGTH} characters."
                    } else if (!onVerifyPasscode(trimmed)) {
                        errorMessage = "Incorrect PIN or password."
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("vault_unlock_submit_button")
            ) {
                Text("Unlock", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("vault_unlock_cancel_button")
            ) {
                Text("Cancel", color = palette.textMuted)
            }
        }
    )
}

@Composable
fun PrivateVaultSecurityDialog(
    isConfigured: Boolean,
    isUnlocked: Boolean,
    biometricAvailable: Boolean,
    biometricEnabled: Boolean,
    onSetupPasscode: (passcode: String, enableBiometric: Boolean) -> Boolean,
    onChangePasscode: (current: String, next: String) -> Boolean,
    onToggleBiometric: (Boolean) -> Unit,
    onLockVaultNow: () -> Unit,
    onDismiss: () -> Unit
) {
    if (!isConfigured) {
        PrivateVaultSetupDialog(
            biometricAvailable = biometricAvailable,
            onConfirmSetup = onSetupPasscode,
            onDismiss = onDismiss
        )
        return
    }

    val palette = ronovaPalette
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    BackHandler { onDismiss() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        modifier = Modifier.testTag("vault_security_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = "Private Vault Security",
                    tint = palette.accentFlare,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = "Private Vault Security",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (biometricAvailable) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceElevated)
                            .border(1.dp, palette.borderSubtle, RoundedCornerShape(12.dp))
                            .clickable { onToggleBiometric(!biometricEnabled) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fingerprint,
                                contentDescription = null,
                                tint = palette.accentFlare,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Biometric Unlock",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary
                            )
                        }
                        Switch(
                            checked = biometricEnabled,
                            onCheckedChange = null,
                            modifier = Modifier.testTag("vault_security_biometric_switch"),
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = palette.accent,
                                uncheckedThumbColor = palette.textMuted,
                                uncheckedTrackColor = palette.surfaceCard
                            )
                        )
                    }
                }

                if (isUnlocked) {
                    OutlinedButton(
                        onClick = {
                            onLockVaultNow()
                            onDismiss()
                        },
                        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("vault_security_lock_now_button")
                    ) {
                        Text("Lock Vault Now", color = palette.textPrimary, fontWeight = FontWeight.Medium)
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

                Text(
                    text = "Change Vault PIN / Password",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )

                OutlinedTextField(
                    value = currentPin,
                    onValueChange = {
                        currentPin = it
                        errorMessage = null
                        statusMessage = null
                    },
                    label = { Text("Current PIN or Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = vaultFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_security_current_pin")
                )

                OutlinedTextField(
                    value = newPin,
                    onValueChange = {
                        newPin = it
                        errorMessage = null
                        statusMessage = null
                    },
                    label = { Text("New PIN or Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = vaultFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_security_new_pin")
                )

                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = {
                        confirmPin = it
                        errorMessage = null
                        statusMessage = null
                    },
                    label = { Text("Confirm New PIN or Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = vaultFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_security_confirm_pin")
                )

                errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusErrorCrimson,
                        modifier = Modifier.testTag("vault_security_error")
                    )
                }
                statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accentFlare
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cur = currentPin.trim()
                    val nxt = newPin.trim()
                    val cfm = confirmPin.trim()
                    when {
                        cur.isEmpty() -> {
                            onDismiss()
                        }
                        nxt.length < PrivateVaultManager.MIN_PASSCODE_LENGTH -> {
                            errorMessage = "Use at least ${PrivateVaultManager.MIN_PASSCODE_LENGTH} characters."
                        }
                        nxt != cfm -> {
                            errorMessage = "New entries do not match."
                        }
                        !onChangePasscode(cur, nxt) -> {
                            errorMessage = "Current PIN or password is incorrect."
                        }
                        else -> {
                            currentPin = ""
                            newPin = ""
                            confirmPin = ""
                            statusMessage = "Vault passcode updated."
                            onDismiss()
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("vault_security_save_button")
            ) {
                Text(if (currentPin.isBlank()) "Done" else "Update PIN", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("vault_security_cancel_button")
            ) {
                Text("Close", color = palette.textMuted)
            }
        }
    )
}

@Composable
fun MoveToWorkspaceDialog(
    conversationTitle: String,
    movingToPrivateVault: Boolean,
    targetWorkspaces: List<Workspace>,
    currentWorkspaceId: String?,
    onSelectWorkspace: (Workspace) -> Unit,
    onCreatePrivateWorkspaceAndMove: ((name: String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    var newVaultName by remember { mutableStateOf("") }

    BackHandler { onDismiss() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        modifier = Modifier.testTag("move_workspace_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (movingToPrivateVault) Icons.Default.Lock else Icons.Default.Folder,
                    contentDescription = null,
                    tint = if (movingToPrivateVault) palette.accentFlare else palette.textPrimary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = if (movingToPrivateVault) "Move to Private Vault" else "Move to Public Workspace",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (movingToPrivateVault) {
                        "Choose a Private Vault workspace for \"$conversationTitle\". It will be hidden from normal chats and isolated from Miyo & SilverPlace."
                    } else {
                        "Choose a Public workspace to move \"$conversationTitle\" out of Private Vault."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )

                val selectable = remember(targetWorkspaces, currentWorkspaceId) {
                    targetWorkspaces.filter { it.id != currentWorkspaceId }
                }

                if (selectable.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(selectable, key = { it.id }) { ws ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(palette.surfaceElevated)
                                    .border(1.dp, palette.borderSubtle, RoundedCornerShape(12.dp))
                                    .clickable { onSelectWorkspace(ws) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("move_workspace_item_${ws.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = if (ws.isPrivate) Icons.Default.Lock else Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = if (ws.isPrivate) palette.accentFlare else palette.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = ws.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                } else if (!movingToPrivateVault || onCreatePrivateWorkspaceAndMove == null) {
                    Text(
                        text = "No target workspaces available.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }

                if (movingToPrivateVault && onCreatePrivateWorkspaceAndMove != null) {
                    HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)
                    Text(
                        text = "Or create a new Private Workspace",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = newVaultName,
                            onValueChange = { newVaultName = it },
                            placeholder = { Text("Vault workspace name") },
                            singleLine = true,
                            colors = vaultFieldColors(),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("move_workspace_create_vault_input")
                        )
                        Button(
                            onClick = {
                                val clean = newVaultName.trim()
                                if (clean.isNotEmpty()) {
                                    onCreatePrivateWorkspaceAndMove(clean)
                                }
                            },
                            enabled = newVaultName.trim().isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accent,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("move_workspace_create_confirm_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Create Private Workspace and Move",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("move_workspace_cancel_button")
            ) {
                Text("Cancel", color = palette.textMuted)
            }
        }
    )
}

@Composable
private fun vaultFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ronovaPalette.accent,
    unfocusedBorderColor = ronovaPalette.borderSubtle,
    focusedLabelColor = ronovaPalette.accentFlare,
    unfocusedLabelColor = ronovaPalette.textMuted,
    focusedTextColor = ronovaPalette.textPrimary,
    unfocusedTextColor = ronovaPalette.textPrimary,
    focusedContainerColor = ronovaPalette.surfaceElevated,
    unfocusedContainerColor = ronovaPalette.surfaceElevated,
    cursorColor = ronovaPalette.accent
)
