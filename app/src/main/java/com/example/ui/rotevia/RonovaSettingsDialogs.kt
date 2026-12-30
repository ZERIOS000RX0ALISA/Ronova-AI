package com.example.ui.rotevia

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.agent.InstalledAppInfo
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusWarningOrange

@Composable
fun AppBlacklistPickerDialog(
    installedApps: List<InstalledAppInfo>,
    initialSelected: Set<String>,
    onSave: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var selected by remember(initialSelected) { mutableStateOf(initialSelected) }
    var search by remember { mutableStateOf("") }
    var manualPkg by remember { mutableStateOf("") }

    val filteredApps = remember(installedApps, search, selected) {
        val q = search.trim().lowercase()
        val list = if (q.isEmpty()) installedApps else {
            installedApps.filter {
                it.name.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        val missingSelected = selected.filter { pkg -> list.none { it.packageName.equals(pkg, ignoreCase = true) } }
            .filter { q.isEmpty() || it.lowercase().contains(q) }
            .map { InstalledAppInfo(name = it, packageName = it) }
        (missingSelected + list).distinctBy { it.packageName }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SmokedCrimsonSlate,
        titleContentColor = PaleSilverIvory,
        textContentColor = PaleSilverIvory,
        title = {
            Text(
                text = "App Blacklist (${selected.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Blocked strictly on-device before any screen text, OCR, notification, or Shizuku command leaves your phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedAsh
                )
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search apps or package name", color = MutedAsh) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RonovaCrimson,
                        unfocusedBorderColor = CrimsonBorderSubtle,
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("blacklist_search_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = manualPkg,
                        onValueChange = { manualPkg = it.trim() },
                        placeholder = { Text("Add pkg (e.g. com.bank)", color = MutedAsh) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RonovaCrimson,
                            unfocusedBorderColor = CrimsonBorderSubtle,
                            focusedTextColor = PaleSilverIvory,
                            unfocusedTextColor = PaleSilverIvory
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("blacklist_manual_input")
                    )
                    TextButton(
                        onClick = {
                            if (manualPkg.isNotBlank()) {
                                selected = selected + manualPkg.trim()
                                manualPkg = ""
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("blacklist_add_manual_button")
                    ) {
                        Text("Add", color = RonovaCrimson, fontWeight = FontWeight.SemiBold)
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .testTag("blacklist_apps_list"),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filteredApps, key = { it.packageName }) { app ->
                        val isChecked = selected.any { it.equals(app.packageName, ignoreCase = true) }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selected = if (isChecked) {
                                        selected.filterNot { it.equals(app.packageName, ignoreCase = true) }.toSet()
                                    } else {
                                        selected + app.packageName
                                    }
                                }
                                .testTag("blacklist_app_${app.packageName}"),
                            shape = RoundedCornerShape(8.dp),
                            color = if (isChecked) RonovaCrimson.copy(alpha = 0.16f) else ElevatedCrimsonSlate,
                            border = BorderStroke(0.5.dp, if (isChecked) RonovaCrimson else CrimsonBorderSubtle)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = null,
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = RonovaCrimson,
                                        uncheckedColor = MutedAsh
                                    )
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 6.dp)
                                ) {
                                    Text(
                                        text = app.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = PaleSilverIvory,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedAsh,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selected) },
                colors = ButtonDefaults.buttonColors(containerColor = RonovaCrimson, contentColor = Color.White),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("blacklist_save_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel", color = MutedAsh)
            }
        }
    )
}

@Composable
fun AutoUnlockPinDialog(
    isLocalNetwork: Boolean,
    hasExistingPin: Boolean,
    onSavePin: (String) -> Unit,
    onClearPin: () -> Unit,
    onDismiss: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SmokedCrimsonSlate,
        titleContentColor = PaleSilverIvory,
        textContentColor = PaleSilverIvory,
        title = { Text("Auto Screen Unlock PIN", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Stored strictly encrypted inside Android Keystore (AES-256-GCM). Used only on active local home-network sessions. After a reboot, Shizuku must be restarted before auto-unlock works.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedAsh
                )
                if (!isLocalNetwork) {
                    Text(
                        text = "Current server URL is not a local home-network address. Auto-unlock will stay disabled until connected to LAN/localhost.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusWarningOrange
                    )
                }
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter { ch -> ch.isDigit() }.take(12) },
                    label = { Text("Device PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RonovaCrimson,
                        unfocusedBorderColor = CrimsonBorderSubtle,
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auto_unlock_pin_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSavePin(pin) },
                enabled = pin.length >= 4,
                colors = ButtonDefaults.buttonColors(containerColor = RonovaCrimson, contentColor = Color.White),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("auto_unlock_pin_save_button")
            ) {
                Text("Encrypt & Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (hasExistingPin) {
                    TextButton(
                        onClick = onClearPin,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Remove", color = StatusWarningOrange)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel", color = MutedAsh)
                }
            }
        }
    )
}
