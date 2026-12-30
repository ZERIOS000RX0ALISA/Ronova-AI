package com.example.ui.rotevia

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.agent.RonovaAgentAccessibilityService
import com.example.domain.rotevia.CalibratedSendProfile
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusSuccessEmerald
import java.util.Locale

@Composable
fun CalibrateSendButtonDialog(
    initialProfile: CalibratedSendProfile? = null,
    onSave: (CalibratedSendProfile) -> Unit,
    onDismiss: () -> Unit
) {
    var packageName by remember { mutableStateOf(initialProfile?.packageName ?: "com.whatsapp") }
    var appLabel by remember { mutableStateOf(initialProfile?.appLabel ?: "WhatsApp") }
    var resourceId by remember { mutableStateOf(initialProfile?.resourceId ?: "com.whatsapp:id/send") }
    var relX by remember { mutableFloatStateOf(initialProfile?.relX ?: 0.90f) }
    var relY by remember { mutableFloatStateOf(initialProfile?.relY ?: 0.92f) }
    var saveKeyboardOpenCoords by remember { mutableStateOf(initialProfile?.kbOpenRelX != null) }
    var kbRelX by remember { mutableFloatStateOf(initialProfile?.kbOpenRelX ?: 0.90f) }
    var kbRelY by remember { mutableFloatStateOf(initialProfile?.kbOpenRelY ?: 0.56f) }
    var captureStatus by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SmokedCrimsonSlate,
        titleContentColor = PaleSilverIvory,
        textContentColor = PaleSilverIvory,
        title = {
            Text(
                text = "Calibrate Send Button",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Position the crosshair over the target app's Send button to capture its resource_id and fallback coordinates.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedAsh
                )
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it.trim() },
                    label = { Text("Package Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RonovaCrimson,
                        unfocusedBorderColor = CrimsonBorderSubtle,
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calibrate_package_input")
                )
                OutlinedTextField(
                    value = resourceId,
                    onValueChange = { resourceId = it.trim() },
                    label = { Text("Send Button resource_id") },
                    singleLine = true,
                    textStyle = RonovaMonospaceStyle,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RonovaCrimson,
                        unfocusedBorderColor = CrimsonBorderSubtle,
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calibrate_resource_id_input")
                )

                // Visual crosshair preview box
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(92.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = AbyssObsidian,
                    border = BorderStroke(0.5.dp, CrimsonBorderSubtle)
                ) {
                    Box(modifier = Modifier.padding(8.dp)) {
                        val activeX = if (saveKeyboardOpenCoords) kbRelX else relX
                        val activeY = if (saveKeyboardOpenCoords) kbRelY else relY
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .offset(x = (activeX * 220f).dp, y = (activeY * 58f).dp)
                                .size(18.dp)
                                .background(RonovaCrimson.copy(alpha = 0.35f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.GpsFixed,
                                contentDescription = "Crosshair",
                                tint = HorizonFlare,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = String.format(Locale.US, "rel (%.2f, %.2f)", relX, relY),
                            style = RonovaMonospaceStyle,
                            color = MutedAsh,
                            modifier = Modifier.align(Alignment.BottomStart)
                        )
                    }
                }

                Text(
                    text = String.format(Locale.US, "X: %.2f  Y: %.2f", relX, relY),
                    style = MaterialTheme.typography.labelSmall,
                    color = PaleSilverIvory
                )
                Slider(
                    value = relX,
                    onValueChange = { relX = it },
                    colors = SliderDefaults.colors(thumbColor = RonovaCrimson, activeTrackColor = RonovaCrimson)
                )
                Slider(
                    value = relY,
                    onValueChange = { relY = it },
                    colors = SliderDefaults.colors(thumbColor = RonovaCrimson, activeTrackColor = RonovaCrimson)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Also save keyboard-open coords",
                        style = MaterialTheme.typography.bodySmall,
                        color = PaleSilverIvory
                    )
                    Switch(
                        checked = saveKeyboardOpenCoords,
                        onCheckedChange = { saveKeyboardOpenCoords = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = RonovaCrimson,
                            uncheckedThumbColor = MutedAsh,
                            uncheckedTrackColor = ElevatedCrimsonSlate
                        )
                    )
                }

                if (saveKeyboardOpenCoords) {
                    Text(
                        text = String.format(Locale.US, "KB Open X: %.2f  Y: %.2f", kbRelX, kbRelY),
                        style = MaterialTheme.typography.labelSmall,
                        color = HorizonFlare
                    )
                    Slider(
                        value = kbRelY,
                        onValueChange = { kbRelY = it },
                        colors = SliderDefaults.colors(thumbColor = HorizonFlare, activeTrackColor = HorizonFlare)
                    )
                }

                OutlinedButton(
                    onClick = {
                        val service = RonovaAgentAccessibilityService.getInstanceOrNull()
                        if (service == null) {
                            captureStatus = "Enable Read-Only Accessibility Service first."
                        } else {
                            val hit = service.findNodeByNormalizedPoint(relX, relY)
                            if (hit != null) {
                                if (hit.packageName.isNotBlank()) packageName = hit.packageName
                                if (hit.resourceId.isNotBlank()) resourceId = hit.resourceId
                                captureStatus = "Captured ${hit.resourceId.ifBlank { hit.packageName }}"
                            } else {
                                captureStatus = "No node found at crosshair; relative coordinates will be used."
                            }
                        }
                    },
                    border = BorderStroke(1.dp, CrimsonBorderSubtle),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("calibrate_capture_button")
                ) {
                    Text("Capture from Active Screen", color = PaleSilverIvory)
                }

                captureStatus?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (msg.startsWith("Captured")) StatusSuccessEmerald else HorizonFlare
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanPkg = packageName.trim()
                    if (cleanPkg.isNotEmpty()) {
                        onSave(
                            CalibratedSendProfile(
                                packageName = cleanPkg,
                                appLabel = appLabel.ifBlank { cleanPkg.substringAfterLast('.') },
                                resourceId = resourceId.trim(),
                                relX = relX,
                                relY = relY,
                                kbOpenRelX = if (saveKeyboardOpenCoords) kbRelX else null,
                                kbOpenRelY = if (saveKeyboardOpenCoords) kbRelY else null
                            )
                        )
                    }
                },
                enabled = packageName.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = RonovaCrimson,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("calibrate_save_button")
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
