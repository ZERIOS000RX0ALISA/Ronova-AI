package com.example.ui.rotevia

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.rotevia.ScheduledNoteParser
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald

/**
 * Reusable dialog for adding RoTeVia scheduled notes in Unicode/Arabic-safe shorthand:
 * `HH:MM <goal> $<target>$ #<payload>#`
 * Exposed cleanly so Phase 3 Dynamic Arc menu can launch it directly.
 */
@Composable
fun AddScheduledNoteDialog(
    initialNote: String = "",
    onSave: (rawNote: String, preApproved: Boolean, executionTarget: String) -> Unit,
    onDismiss: () -> Unit
) {
    var rawNote by remember { mutableStateOf(initialNote) }
    var preApproved by remember { mutableStateOf(false) }
    var targetOverride by remember { mutableStateOf<String?>(null) }

    val parsed = remember(rawNote) { ScheduledNoteParser.parse(rawNote) }
    val resolvedTarget = targetOverride ?: parsed?.inferredExecutionTarget ?: "device"

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SmokedCrimsonSlate,
        titleContentColor = PaleSilverIvory,
        textContentColor = PaleSilverIvory,
        title = {
            Text(
                text = "Add Scheduled Note",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Format: HH:MM <goal> \$<target>\$ #<payload>#",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedAsh
                )
                OutlinedTextField(
                    value = rawNote,
                    onValueChange = { rawNote = it },
                    placeholder = {
                        Text(
                            text = "13:50 اكتب رسالة في واتساب \$عمر\$ #كيف حالك#",
                            color = MutedAsh.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    minLines = 2,
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RonovaCrimson,
                        unfocusedBorderColor = CrimsonBorderSubtle,
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("schedule_note_input")
                )

                if (parsed != null) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("schedule_note_preview"),
                        shape = RoundedCornerShape(10.dp),
                        color = ElevatedCrimsonSlate,
                        border = BorderStroke(0.5.dp, StatusSuccessEmerald.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Time: ${parsed.timeHhMm} • Target: $resolvedTarget",
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusSuccessEmerald,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Goal: ${parsed.goal}",
                                style = MaterialTheme.typography.bodySmall,
                                color = PaleSilverIvory
                            )
                            parsed.target?.let {
                                Text(
                                    text = "Recipient: $it",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = HorizonFlare
                                )
                            }
                            parsed.payload?.let {
                                Text(
                                    text = "Payload: $it",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedAsh
                                )
                            }
                        }
                    }
                } else if (rawNote.isNotBlank()) {
                    Text(
                        text = "Start with 24-hour time (e.g. 13:50 or 22:00) followed by your goal.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusErrorCrimson
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("device" to "On Device", "server" to "On Server").forEach { (value, label) ->
                        val selected = resolvedTarget == value
                        FilterChip(
                            selected = selected,
                            onClick = { targetOverride = value },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = RonovaCrimson.copy(alpha = 0.25f),
                                selectedLabelColor = PaleSilverIvory,
                                containerColor = ElevatedCrimsonSlate,
                                labelColor = MutedAsh
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = CrimsonBorderSubtle,
                                selectedBorderColor = RonovaCrimson
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("schedule_target_$value")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Pre-approved",
                            style = MaterialTheme.typography.bodyMedium,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = if (preApproved) "Runs automatically when due" else "Prompts approval card when due",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
                        )
                    }
                    Switch(
                        checked = preApproved,
                        onCheckedChange = { preApproved = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = RonovaCrimson,
                            uncheckedThumbColor = MutedAsh,
                            uncheckedTrackColor = ElevatedCrimsonSlate
                        ),
                        modifier = Modifier.testTag("schedule_pre_approved_switch")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(rawNote.trim(), preApproved, resolvedTarget) },
                enabled = parsed != null,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RonovaCrimson,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("schedule_save_button")
            ) {
                Text("Schedule")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("schedule_cancel_button")
            ) {
                Text("Cancel", color = MutedAsh)
            }
        }
    )
}
