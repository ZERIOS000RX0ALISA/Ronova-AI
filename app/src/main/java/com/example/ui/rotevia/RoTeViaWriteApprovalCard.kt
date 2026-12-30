package com.example.ui.rotevia

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.rotevia.RoTeViaConstants
import com.example.domain.rotevia.WaitingApprovalPayload
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusWarningOrange

@Composable
fun RoTeViaWriteApprovalCard(
    payload: WaitingApprovalPayload,
    cancelledMessage: String? = null,
    isSubmitting: Boolean = false,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("rotevia_write_approval_card"),
        shape = RoundedCornerShape(16.dp),
        color = SmokedCrimsonSlate,
        border = BorderStroke(1.dp, if (cancelledMessage != null) StatusWarningOrange else RonovaCrimson)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (cancelledMessage != null) Icons.Default.Warning else Icons.Default.Security,
                    contentDescription = "Approval Required",
                    tint = if (cancelledMessage != null) StatusWarningOrange else HorizonFlare,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = if (cancelledMessage != null) RoTeViaConstants.CANCELLED_BY_KILL_SWITCH else "Write Approval Required",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = PaleSilverIvory,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = ElevatedCrimsonSlate,
                    border = BorderStroke(0.5.dp, CrimsonBorderSubtle)
                ) {
                    Text(
                        text = payload.layer,
                        style = MaterialTheme.typography.labelSmall,
                        color = HorizonFlare,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (payload.command.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = ElevatedCrimsonSlate,
                    border = BorderStroke(0.5.dp, CrimsonBorderSubtle)
                ) {
                    Text(
                        text = payload.command,
                        style = RonovaMonospaceStyle,
                        color = PaleSilverIvory,
                        modifier = Modifier
                            .padding(10.dp)
                            .testTag("rotevia_approval_command_text")
                    )
                }
            }

            if (payload.reason.isNotBlank()) {
                Text(
                    text = payload.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedAsh,
                    modifier = Modifier.testTag("rotevia_approval_reason_text")
                )
            }

            if (cancelledMessage != null) {
                Text(
                    text = cancelledMessage,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = StatusWarningOrange,
                    modifier = Modifier
                        .background(StatusWarningOrange.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("rotevia_approval_cancelled_banner")
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onReject,
                        enabled = !isSubmitting,
                        border = BorderStroke(1.dp, CrimsonBorderSubtle),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("rotevia_approval_reject_button")
                    ) {
                        Text("Reject", color = HorizonFlare)
                    }
                    Button(
                        onClick = onApprove,
                        enabled = !isSubmitting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RonovaCrimson,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("rotevia_approval_approve_button")
                    ) {
                        Text("Approve", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
