package com.example.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import com.example.ui.theme.ronovaPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

fun formatElapsedDuration(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs.coerceAtLeast(0L) / 1000L).toInt()
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

@Composable
fun LiveElapsedTimerText(
    startedAtMs: Long?,
    isRunning: Boolean,
    modifier: Modifier = Modifier,
    color: Color = ronovaPalette.textMuted,
    style: TextStyle = MaterialTheme.typography.labelSmall,
    prefix: String = ""
) {
    if (!isRunning || startedAtMs == null || startedAtMs <= 0L) return

    var elapsedMs by remember(startedAtMs, isRunning) {
        mutableLongStateOf((System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L))
    }

    LaunchedEffect(isRunning, startedAtMs) {
        while (isActive) {
            elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    Text(
        text = "$prefix${formatElapsedDuration(elapsedMs)}",
        style = style.copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.Medium,
        color = color,
        maxLines = 1,
        modifier = modifier
    )
}
