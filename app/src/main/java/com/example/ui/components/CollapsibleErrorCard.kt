package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.ronovaPalette
import kotlinx.coroutines.delay
import org.json.JSONObject

object ErrorSummaryParser {
    private val HTTP_STATUS_REGEX = Regex(
        """(?i)(?:\bhttp\s*/?\s*(?:status\s*[:=]?\s*)?|\bstatus\s*[:=]\s*|\bcode\s*[:=]\s*|\()([45]\d{2})\)?"""
    )
    private val JSON_BLOCK_REGEX = Regex("""\{[\s\S]*\}""")
    private val CLI_PREFIX_REGEX = Regex(
        """(?i)^(command|cmd|args|stdout|stderr|traceback|file\s+"|stack\s*trace|caused\s+by)\b.*"""
    )
    private val STACK_FRAME_REGEX = Regex("""^\s*(at\s+[\w.$]+|Caused by:|---|\.\.\.\s*\d+\s+more).*""")
    private val INLINE_NOISE_REGEX = Regex(
        """(?i)\s*(?:Command:|stdout:|stderr:|Traceback\s*\(most recent call last\):).*"""
    )

    fun extractConciseSummary(rawError: String): String {
        val trimmed = rawError.trim()
        if (trimmed.isEmpty()) return "An unexpected error occurred."

        val statusCode = HTTP_STATUS_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val jsonExtractedMessage = extractJsonErrorMessage(trimmed)

        val cleanedLines = trimmed
            .lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.isNotEmpty() &&
                    !CLI_PREFIX_REGEX.matches(line) &&
                    !STACK_FRAME_REGEX.matches(line) &&
                    !line.startsWith("$ ") &&
                    !line.startsWith("> ")
            }
            .map { line ->
                line.replace(INLINE_NOISE_REGEX, "").trim()
            }
            .filter { it.isNotEmpty() }
            .toList()

        val rawCandidate = when {
            !jsonExtractedMessage.isNullOrBlank() -> jsonExtractedMessage
            cleanedLines.isNotEmpty() -> {
                val firstLine = cleanedLines.first()
                // Strip raw JSON object if a short prefix precedes JSON (e.g., "HTTP 400: {...}")
                val withoutTrailingJson = if (firstLine.contains("{")) {
                    firstLine.substringBefore("{").trim().trimEnd(':', '-', ' ')
                } else {
                    firstLine
                }
                if (withoutTrailingJson.isNotBlank() && !isBareHttpPrefix(withoutTrailingJson, statusCode)) {
                    withoutTrailingJson
                } else {
                    cleanedLines.drop(1).firstOrNull()?.takeIf { !it.startsWith("{") } ?: withoutTrailingJson
                }
            }
            else -> trimmed.lineSequence().firstOrNull()?.trim().orEmpty()
        }.trim()

        val normalizedReason = rawCandidate
            .replace(Regex("""(?i)^http\s*(?:error\s*)?(?:\d{3})?\s*(?:bad request|unauthorized|forbidden|not found|internal server error|bad gateway|service unavailable)?\s*[:\-–—]?\s*"""), "")
            .replace(Regex("""(?i)^error\s*[:\-–—]\s*"""), "")
            .trim()

        val finalText = if (statusCode != null) {
            val statusTitle = httpStatusTitle(statusCode)
            when {
                normalizedReason.isBlank() || normalizedReason.equals(statusTitle, ignoreCase = true) -> statusTitle
                normalizedReason.startsWith(statusTitle, ignoreCase = true) -> normalizedReason
                else -> "$statusTitle: $normalizedReason"
            }
        } else {
            normalizedReason.ifBlank { rawCandidate }.ifBlank { "Request failed." }
        }

        return if (finalText.length > 140) {
            finalText.take(139).trimEnd() + "…"
        } else {
            finalText
        }
    }

    private fun isBareHttpPrefix(text: String, statusCode: Int?): Boolean {
        if (statusCode == null) return false
        val stripped = text
            .replace(Regex("""(?i)\b(http|error|status|code|bad request|unauthorized|forbidden|not found|internal server error|bad gateway|service unavailable)\b"""), "")
            .replace(statusCode.toString(), "")
            .replace(Regex("""[:\-–—()\s]"""), "")
        return stripped.isEmpty()
    }

    private fun extractJsonErrorMessage(raw: String): String? {
        val match = JSON_BLOCK_REGEX.find(raw) ?: return null
        return runCatching {
            val obj = JSONObject(match.value)
            val nestedError = obj.optJSONObject("error")
            listOfNotNull(
                nestedError?.optString("message")?.takeIf { it.isNotBlank() },
                nestedError?.optString("detail")?.takeIf { it.isNotBlank() },
                obj.optString("message").takeIf { it.isNotBlank() },
                obj.optString("detail").takeIf { it.isNotBlank() },
                obj.optString("error").takeIf { it.isNotBlank() && !it.trim().startsWith("{") }
            ).firstOrNull()?.trim()
        }.getOrNull()
    }

    private fun httpStatusTitle(code: Int): String = when (code) {
        400 -> "Invalid Request (400)"
        401 -> "Unauthorized (401)"
        403 -> "Forbidden (403)"
        404 -> "Not Found (404)"
        408 -> "Request Timeout (408)"
        413 -> "Payload Too Large (413)"
        422 -> "Unprocessable Request (422)"
        429 -> "Rate Limit Exceeded (429)"
        500 -> "Server Error (500)"
        502 -> "Bad Gateway (502)"
        503 -> "Service Unavailable (503)"
        504 -> "Gateway Timeout (504)"
        else -> "HTTP Error ($code)"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CollapsibleErrorCard(
    rawError: String,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    borderColor: Color? = StatusErrorCrimson.copy(alpha = 0.28f),
    cornerRadiusDp: Int = 14,
    cardTestTag: String = "collapsible_error_card",
    retryLabel: String = "Retry",
    retryTestTag: String = "error_retry_button",
    onRetry: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null
) {
    val palette = ronovaPalette
    val clipboardManager = LocalClipboardManager.current
    val summary = remember(rawError) { ErrorSummaryParser.extractConciseSummary(rawError) }
    var isDetailsExpanded by rememberSaveable(rawError) { mutableStateOf(false) }
    var isCopied by remember { mutableStateOf(false) }

    LaunchedEffect(isCopied) {
        if (isCopied) {
            delay(1_600L)
            isCopied = false
        }
    }

    Card(
        shape = RoundedCornerShape(cornerRadiusDp.dp),
        colors = CardDefaults.cardColors(
            containerColor = containerColor ?: palette.surfaceCard
        ),
        border = borderColor?.let { BorderStroke(1.dp, it) },
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing))
            .testTag(cardTestTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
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
                    text = summary,
                    style = MaterialTheme.typography.bodySmall.copy(
                        textDirection = TextDirection.Content
                    ),
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("error_summary_text")
                )
                if (onDismiss != null) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("error_dismiss_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss error",
                            tint = palette.textMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { isDetailsExpanded = !isDetailsExpanded }
                        .padding(horizontal = 8.dp)
                        .testTag("error_details_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (isDetailsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isDetailsExpanded) "Hide error details" else "Show error details",
                        tint = palette.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (isDetailsExpanded) "Hide Details" else "Details",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = palette.textMuted
                    )
                }

                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            clipboardManager.setText(AnnotatedString(rawError))
                            isCopied = true
                        }
                        .padding(horizontal = 8.dp)
                        .testTag("error_copy_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (isCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                        contentDescription = "Copy error details",
                        tint = if (isCopied) palette.accentFlare else palette.textMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (isCopied) "Copied" else "Copy",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (isCopied) palette.accentFlare else palette.textMuted
                    )
                }

                if (onRetry != null) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onRetry)
                            .padding(horizontal = 10.dp)
                            .testTag(retryTestTag),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = retryLabel,
                            tint = palette.accentFlare,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = retryLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = palette.accentFlare
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isDetailsExpanded,
                enter = expandVertically(animationSpec = tween(180)) + fadeIn(tween(140)),
                exit = shrinkVertically(animationSpec = tween(160)) + fadeOut(tween(120))
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = palette.background.copy(alpha = 0.72f),
                    border = BorderStroke(0.75.dp, palette.borderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 4.dp)
                ) {
                    Text(
                        text = rawError,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = palette.textMuted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp)
                            .testTag("error_details_raw_text")
                    )
                }
            }
        }
    }
}
