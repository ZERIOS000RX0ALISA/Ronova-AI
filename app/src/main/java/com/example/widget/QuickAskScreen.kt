package com.example.widget

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.ui.renderer.MessageParser
import com.example.ui.renderer.MessageRenderer
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.ronovaPalette
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun QuickAskScreen(
    viewModel: QuickAskViewModel,
    autoStartVoice: Boolean,
    focusRequestNonce: Int,
    onDismiss: () -> Unit,
    onContinueToConversation: (conversationId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val palette = ronovaPalette
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val scrollState = rememberScrollState()

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startSttRecording()
        }
    }

    fun triggerVoiceToggle() {
        when {
            state.isSttRecording -> viewModel.stopAndTranscribeStt()
            state.isSttTranscribing -> Unit
            else -> {
                val hasPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (hasPermission) {
                    viewModel.startSttRecording()
                } else {
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
    }

    LaunchedEffect(focusRequestNonce, autoStartVoice) {
        if (autoStartVoice) {
            keyboardController?.hide()
            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasPermission) {
                viewModel.startSttRecording()
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        } else {
            delay(60L)
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    // Auto-scroll to bottom smoothly while tokens stream in
    LaunchedEffect(state.turns.size, state.latestAssistantTurn?.content?.length) {
        if (state.hasConversation) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    BackHandler {
        viewModel.dismissAndCleanup()
        onDismiss()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    viewModel.dismissAndCleanup()
                    onDismiss()
                }
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("quick_ask_scrim"),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 540.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
                .testTag("quick_ask_card"),
            shape = RoundedCornerShape(24.dp),
            color = palette.surfaceCard.copy(alpha = 0.98f),
            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.55f)),
            tonalElevation = 8.dp,
            shadowElevation = 18.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Compact Header: Ronova indicator, status/model, and Close (X)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(
                                if (state.isServerConnected) StatusSuccessEmerald else palette.accent
                            )
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.widget_brand_name),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    if (state.modelDisplayName.isNotBlank()) {
                        Text(
                            text = " • ${state.modelDisplayName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    IconButton(
                        onClick = {
                            viewModel.dismissAndCleanup()
                            onDismiss()
                        },
                        modifier = Modifier.testTag("quick_ask_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.quick_ask_close_cd),
                            tint = palette.textMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Expandable, scrollable response area (appears once a prompt is submitted)
                AnimatedVisibility(
                    visible = state.hasConversation,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HorizontalDivider(color = palette.borderSubtle)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp, max = 300.dp)
                                .verticalScroll(scrollState)
                                .padding(vertical = 4.dp)
                                .testTag("quick_ask_response_scroll"),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            state.turns.forEach { turn ->
                                if (turn.role == "user") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.CenterEnd
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = palette.surfaceElevated,
                                            border = BorderStroke(0.75.dp, palette.borderSubtle)
                                        ) {
                                            Text(
                                                text = turn.content,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    textDirection = TextDirection.Content
                                                ),
                                                color = palette.textPrimary,
                                                modifier = Modifier
                                                    .widthIn(max = 320.dp)
                                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                } else {
                                    QuickAskAssistantTurnBlock(
                                        turn = turn,
                                        isWaitingForFirstToken = state.isWaitingForFirstToken && turn.isStreaming,
                                        activeStatusLabel = state.activeStatusLabel
                                    )
                                }
                            }
                        }

                        // Compact Quick Actions row below latest assistant reply
                        val latestReply = state.latestAssistantTurn
                        if (latestReply != null && latestReply.content.isNotBlank()) {
                            val isCopied = state.copiedTurnId == latestReply.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            copyToClipboard(context, latestReply.content)
                                            viewModel.markCopied(latestReply.id)
                                        }
                                        .testTag("quick_ask_copy_button"),
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.surfaceElevated,
                                    border = BorderStroke(0.75.dp, palette.borderSubtle)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                                            contentDescription = null,
                                            tint = if (isCopied) StatusSuccessEmerald else palette.textPrimary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = stringResource(
                                                if (isCopied) R.string.quick_ask_copied else R.string.quick_ask_copy
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (isCopied) StatusSuccessEmerald else palette.textPrimary
                                        )
                                    }
                                }

                                Surface(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(enabled = !state.isContinuingToApp) {
                                            viewModel.persistAndContinueInApp { convId ->
                                                onContinueToConversation(convId)
                                            }
                                        }
                                        .testTag("quick_ask_continue_button"),
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.accentMuted,
                                    border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.7f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (state.isContinuingToApp) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(13.dp),
                                                strokeWidth = 1.8.dp,
                                                color = palette.textPrimary
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                                contentDescription = null,
                                                tint = palette.accentFlare,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                        Text(
                                            text = stringResource(R.string.quick_ask_continue_in_app),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.textPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Voice recording / transcribing banner
                AnimatedVisibility(
                    visible = state.isSttRecording || state.isSttTranscribing,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceElevated)
                            .border(1.dp, palette.accent, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("quick_ask_voice_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (state.isSttTranscribing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.accentFlare
                                )
                                Text(
                                    text = stringResource(R.string.quick_ask_transcribing),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textPrimary
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(palette.accent)
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Listening… %.1fs",
                                        state.sttElapsedSeconds
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textPrimary
                                )
                            }
                        }
                        IconButton(
                            onClick = { viewModel.cancelSttRecording() },
                            modifier = Modifier.testTag("quick_ask_cancel_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.quick_ask_dismiss_error_cd),
                                tint = palette.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Error banner
                AnimatedVisibility(
                    visible = state.errorMessage != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    state.errorMessage?.let { errText ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.accentMuted)
                                .border(0.75.dp, palette.accent.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("quick_ask_error_banner"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = palette.accentFlare,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = errText,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { viewModel.clearError() },
                                modifier = Modifier.testTag("quick_ask_dismiss_error_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.quick_ask_dismiss_error_cd),
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                // Input Row: Text box + Mic toggle + Send / Stop
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.surfaceElevated)
                        .border(0.75.dp, palette.borderSubtle, RoundedCornerShape(18.dp))
                        .padding(start = 6.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextField(
                        value = state.inputText,
                        onValueChange = { viewModel.updateInputText(it) },
                        placeholder = {
                            Text(
                                text = stringResource(
                                    if (state.hasConversation) {
                                        R.string.quick_ask_follow_up_placeholder
                                    } else {
                                        R.string.quick_ask_placeholder
                                    }
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .testTag("quick_ask_input_field"),
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (state.inputText.isNotBlank() && !state.isStreaming) {
                                    viewModel.submitPrompt()
                                }
                            }
                        ),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                            focusedTextColor = palette.textPrimary,
                            unfocusedTextColor = palette.textPrimary,
                            cursorColor = palette.accentFlare
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            textDirection = TextDirection.Content,
                            color = palette.textPrimary,
                            fontSize = 15.sp
                        )
                    )

                    IconButton(
                        onClick = { triggerVoiceToggle() },
                        enabled = !state.isStreaming && !state.isSttTranscribing,
                        modifier = Modifier.testTag("quick_ask_mic_button")
                    ) {
                        when {
                            state.isSttTranscribing -> CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = palette.accentFlare
                            )
                            state.isSttRecording -> Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = stringResource(R.string.quick_ask_mic_stop_cd),
                                tint = palette.accentFlare,
                                modifier = Modifier.size(20.dp)
                            )
                            else -> Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = stringResource(R.string.quick_ask_mic_start_cd),
                                tint = palette.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    if (state.isStreaming) {
                        FilledIconButton(
                            onClick = { viewModel.stopStreaming() },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = palette.accent,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .padding(4.dp)
                                .testTag("quick_ask_stop_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = stringResource(R.string.quick_ask_stop_cd),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        val canSend = state.inputText.isNotBlank()
                        FilledIconButton(
                            onClick = { viewModel.submitPrompt() },
                            enabled = canSend,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = palette.accent,
                                contentColor = Color.White,
                                disabledContainerColor = palette.surfaceCard,
                                disabledContentColor = palette.textMuted
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .padding(4.dp)
                                .testTag("quick_ask_send_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = stringResource(R.string.quick_ask_send_cd),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickAskAssistantTurnBlock(
    turn: QuickAskTurn,
    isWaitingForFirstToken: Boolean,
    activeStatusLabel: String?
) {
    val palette = ronovaPalette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quick_ask_assistant_turn"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (turn.content.isBlank() && isWaitingForFirstToken) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 4.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = palette.accentFlare
                )
                Text(
                    text = activeStatusLabel ?: stringResource(R.string.quick_ask_thinking),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
            }
        } else if (turn.content.isNotBlank()) {
            val blocks = remember(turn.content) { MessageParser.parse(turn.content) }
            SelectionContainer {
                MessageRenderer(
                    blocks = blocks,
                    textColor = palette.textPrimary,
                    messageKey = turn.id
                )
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Ronova Reply", text))
}
