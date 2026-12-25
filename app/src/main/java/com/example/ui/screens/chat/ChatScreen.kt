package com.example.ui.screens.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.data.model.Attachment
import com.example.data.model.Conversation
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.Workspace
import com.example.ui.components.RonovaLoadingIndicator
import com.example.ui.renderer.MessageParser
import com.example.ui.renderer.MessageRenderer
import com.example.ui.renderer.USER_MESSAGE_MAX_COLLAPSED_LINES
import com.example.ui.renderer.buildCollapsedUserMessagePreview
import com.example.ui.renderer.isRtlText
import com.example.ui.renderer.isUserMessageCollapsible
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.GazeGold
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusErrorCrimson
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onNavigateToAddModel: () -> Unit,
    onNavigateToRonovaServer: () -> Unit = onNavigateToAddModel,
    onOpenSettings: () -> Unit = {},
    workspaces: List<Workspace> = emptyList(),
    currentWorkspace: Workspace? = null,
    conversations: List<Conversation> = emptyList(),
    onSelectWorkspace: (Workspace) -> Unit = {},
    onOpenCreateWorkspace: () -> Unit = {},
    onSelectConversation: (String) -> Unit = {},
    onNewChat: () -> Unit = {},
    onRenameConversation: (Conversation) -> Unit = {},
    onDeleteConversation: (Conversation) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var viewingTextAttachment by remember { mutableStateOf<Attachment?>(null) }
    var viewingImageAttachment by remember { mutableStateOf<Attachment?>(null) }
    var externalDocError by remember { mutableStateOf<ExternalDocumentOpenResult.Error?>(null) }

    val handleOpenAttachment: (Attachment, Boolean) -> Unit = { att, forceChooser ->
        when (classifyAttachment(att)) {
            AttachmentOpenKind.IMAGE -> {
                viewingImageAttachment = att
            }
            AttachmentOpenKind.EXTERNAL_DOCUMENT -> {
                val result = openExternalDocument(
                    context = context,
                    attachment = att,
                    forceChooser = forceChooser
                )
                if (result is ExternalDocumentOpenResult.Error) {
                    externalDocError = result
                }
            }
            AttachmentOpenKind.INTERNAL_TEXT -> {
                viewingTextAttachment = att
            }
        }
    }

    // Multiple Media and Document Pickers (Requirement 5)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.handleImagesPicked(context, uris)
        }
    }

    val docPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.handleDocumentsPicked(context, uris)
        }
    }

    BackHandler(enabled = drawerState.isOpen || state.editingMessageId != null) {
        when {
            drawerState.isOpen -> coroutineScope.launch { drawerState.close() }
            state.editingMessageId != null -> viewModel.cancelEditingMessage()
            else -> onBack()
        }
    }

    // Fix A: Independent Scrolling during Streaming & Boundary Jump Prevention
    var autoFollowBottom by remember { mutableStateOf(true) }

    val isAtBottom by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            if (totalItems <= 1) return@derivedStateOf true
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            if (lastVisible.index < totalItems - 1) return@derivedStateOf false
            val viewportBottom = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
            val itemBottom = lastVisible.offset + lastVisible.size
            itemBottom <= viewportBottom + 24 || !listState.canScrollForward
        }
    }

    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                autoFollowBottom = false
            }
        }
    }

    LaunchedEffect(listState.isScrollInProgress) {
        if (!listState.isScrollInProgress) {
            autoFollowBottom = !listState.canScrollForward
        }
    }

    LaunchedEffect(state.messages.size, state.isGenerating) {
        if (state.messages.isNotEmpty() || state.isGenerating) {
            autoFollowBottom = true
            val targetBottomIndex = state.messages.size + if (state.isGenerating) 1 else 0
            if (targetBottomIndex > 0) {
                listState.scrollToItem(targetBottomIndex)
            }
        }
    }

    LaunchedEffect(state.streamingAnswerContent.length, state.streamingReasoningContent.length) {
        val targetBottomIndex = state.messages.size + if (state.isGenerating) 1 else 0
        if (targetBottomIndex > 0 && autoFollowBottom && isAtBottom && !listState.isScrollInProgress) {
            listState.scrollToItem(targetBottomIndex)
        }
    }

    val isEmptyState = state.messages.isEmpty() && !state.isGenerating

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            RonovaNavigationDrawerSheet(
                currentConversationId = state.conversation?.id,
                currentProfile = state.currentProfile,
                totalEndpointsCount = state.allProfiles.size,
                workspaces = workspaces,
                currentWorkspace = currentWorkspace,
                conversations = conversations,
                ronovaServerState = state.ronovaServerState,
                onCloseDrawer = { coroutineScope.launch { drawerState.close() } },
                onNewChat = onNewChat,
                onSelectConversation = onSelectConversation,
                onRenameConversation = onRenameConversation,
                onDeleteConversation = onDeleteConversation,
                onSelectWorkspace = onSelectWorkspace,
                onOpenCreateWorkspace = onOpenCreateWorkspace,
                onNavigateToAddModel = onNavigateToAddModel,
                onOpenRonovaServerPanel = onNavigateToRonovaServer,
                onOpenSettings = onOpenSettings
            )
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AbyssObsidian)
        ) {
            if (isEmptyState) {
                RonovaEmptyChatBackdrop(modifier = Modifier.fillMaxSize())
            }

            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    RonovaTopBar(
                        currentProfile = state.currentProfile,
                        activeCategory = state.activeCategory,
                        isTransparentBackground = isEmptyState,
                        ronovaServerState = state.ronovaServerState,
                        isRonovaServerActive = state.isRonovaServerActive,
                        onOpenDrawer = { coroutineScope.launch { drawerState.open() } },
                        onOpenModelPicker = { viewModel.toggleModelPicker(true) },
                        onNewChat = onNewChat
                    )
                },
                bottomBar = {
                    ChatInputBar(
                        inputText = state.inputText,
                        attachments = state.attachments,
                        pasteNotice = state.pasteNotice,
                        isEditingMessage = state.editingMessageId != null,
                        onCancelEdit = { viewModel.cancelEditingMessage() },
                        onInputChanged = { viewModel.updateInputText(it) },
                        onSend = { viewModel.sendMessage() },
                        onCancel = { viewModel.cancelGeneration() },
                        onAttachClick = { viewModel.toggleAttachmentMenu(true) },
                        onVoicePlaceholderClick = {
                            Toast.makeText(
                                context,
                                "Voice input (SoundModel) coming soon",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        onRemoveAttachment = { viewModel.removeAttachment(it) },
                        onAttachmentClick = { att ->
                            handleOpenAttachment(att, false)
                        },
                        onAttachmentOpenWithAnotherApp = { att ->
                            handleOpenAttachment(att, true)
                        },
                        onDismissPasteNotice = { viewModel.clearPasteNotice() },
                        isGenerating = state.isGenerating,
                        loadImageBytes = { attId -> viewModel.loadImageAttachmentBytes(attId) },
                        modifier = Modifier
                            .navigationBarsPadding()
                            .imePadding()
                    )
                },
                containerColor = Color.Transparent
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    // Error Banner
                    AnimatedVisibility(
                        visible = state.errorMessage != null,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        state.errorMessage?.let { err ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(StatusErrorCrimson.copy(alpha = 0.14f))
                                    .border(1.dp, StatusErrorCrimson.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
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
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PaleSilverIvory
                                    )
                                }
                                if (state.canRetryLastMessage && !state.isGenerating) {
                                    Row(
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .padding(horizontal = 4.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { viewModel.retryLastMessage() }
                                            .padding(horizontal = 8.dp, vertical = 6.dp)
                                            .testTag("error_banner_retry_button"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "Retry",
                                            tint = HorizonFlare,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "Retry",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = HorizonFlare
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { viewModel.clearError() }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss",
                                        tint = MutedAsh,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Message List Container or Empty Hero State
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        if (isEmptyState) {
                            RonovaEmptyChatHero(
                                profile = state.currentProfile,
                                activeCategory = state.activeCategory,
                                ronovaServerState = state.ronovaServerState,
                                isRonovaServerActive = state.isRonovaServerActive,
                                onSelectTier = { tier ->
                                    val canSwitch = state.isRonovaServerActive ||
                                        state.ronovaServerState.isConnected ||
                                        state.allProfiles.any { it.category.equals(tier, ignoreCase = true) }
                                    if (canSwitch) {
                                        viewModel.switchCategory(tier)
                                    } else {
                                        viewModel.toggleModelPicker(true)
                                    }
                                },
                                onNavigateToAddModel = onNavigateToRonovaServer,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            val latestUserMessageId = remember(state.messages) {
                                state.messages.lastOrNull { it.role == "user" }?.id
                            }
                            val latestAssistantMessageId = remember(state.messages) {
                                state.messages.lastOrNull { it.role == "assistant" }?.id
                            }
                            val displayedMessages = remember(
                                state.messages,
                                state.isGenerating,
                                state.generatingForUserMessageId
                            ) {
                                if (state.isGenerating && state.generatingForUserMessageId != null) {
                                    state.messages.filterNot {
                                        it.role == "assistant" && it.parentUserMessageId == state.generatingForUserMessageId
                                    }
                                } else {
                                    state.messages
                                }
                            }

                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                items(displayedMessages, key = { it.id }) { message ->
                                    ChatMessageItem(
                                        message = message,
                                        isLatestUserMessage = message.role == "user" && message.id == latestUserMessageId,
                                        isLatestAssistantMessage = message.role == "assistant" && message.id == latestAssistantMessageId,
                                        isGenerating = state.isGenerating,
                                        onEditMessage = { targetMsg ->
                                            viewModel.startEditingLatestUserMessage(targetMsg.id)
                                        },
                                        onSelectAnswerVersion = { assistantId, targetIdx ->
                                            viewModel.selectAnswerVersion(assistantId, targetIdx)
                                        },
                                        onRegenerateAnswer = { assistantId ->
                                            viewModel.regenerateAnswer(assistantId)
                                        },
                                        onRetryMessage = {
                                            viewModel.retryLastMessage()
                                        },
                                        onAttachmentClick = { att ->
                                            handleOpenAttachment(att, false)
                                        },
                                        onAttachmentOpenWithAnotherApp = { att ->
                                            handleOpenAttachment(att, true)
                                        },
                                        loadImageBytes = { attId ->
                                            viewModel.loadImageAttachmentBytes(attId)
                                        }
                                    )
                                }

                                // Active streaming assistant item
                                if (state.isGenerating) {
                                    item(key = "generating_item") {
                                        AssistantStreamingBubble(
                                            isWaitingForFirstToken = state.isWaitingForFirstToken,
                                            isReasoningActive = state.isReasoningActive,
                                            streamingReasoningContent = state.streamingReasoningContent,
                                            streamingAnswerContent = state.streamingAnswerContent,
                                            thoughtDurationSeconds = state.streamingThoughtDurationSeconds
                                        )
                                    }
                                }

                                item(key = "conversation_bottom_anchor") {
                                    Spacer(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(1.dp)
                                    )
                                }
                            }
                        }

                        // Floating Jump-to-Bottom Button
                        val showJumpToBottom = !isEmptyState && (!isAtBottom || listState.canScrollForward || !autoFollowBottom)
                        if (showJumpToBottom) {
                            FilledIconButton(
                                onClick = {
                                    autoFollowBottom = true
                                    coroutineScope.launch {
                                        val targetBottomIndex = state.messages.size + if (state.isGenerating) 1 else 0
                                        if (targetBottomIndex > 0) {
                                            val layoutInfo = listState.layoutInfo
                                            val firstVisible = layoutInfo.visibleItemsInfo.firstOrNull()?.index ?: 0
                                            if (targetBottomIndex - firstVisible > 12) {
                                                listState.scrollToItem(targetBottomIndex - 8)
                                            }
                                            listState.animateScrollToItem(targetBottomIndex)
                                        }
                                    }
                                },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = SmokedCrimsonSlate,
                                    contentColor = HorizonFlare
                                ),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 14.dp, bottom = 10.dp)
                                    .border(1.dp, RonovaCrimson.copy(alpha = 0.55f), CircleShape)
                                    .testTag("scroll_to_bottom_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = "Jump to Latest Content",
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Attachment Source Bottom Sheet (Supports multi-select)
    if (state.isAttachmentMenuOpen) {
        AttachmentBottomSheet(
            onPickImage = {
                viewModel.toggleAttachmentMenu(false)
                photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onPickDocument = {
                viewModel.toggleAttachmentMenu(false)
                docPickerLauncher.launch(arrayOf("*/*"))
            },
            onDismiss = { viewModel.toggleAttachmentMenu(false) }
        )
    }

    // Quick Model & Tier Switcher Bottom Sheet
    if (state.isModelPickerOpen) {
        ModelPickerBottomSheet(
            profiles = state.allProfiles,
            selectedProfileId = state.currentProfile?.id,
            activeCategory = state.activeCategory,
            isReasoningEnabled = state.isReasoningEnabled,
            ronovaServerState = state.ronovaServerState,
            isRonovaServerActive = state.isRonovaServerActive,
            onToggleReasoning = { viewModel.toggleReasoningEnabled() },
            onSelectCategory = { cat ->
                val canSwitch = state.isRonovaServerActive ||
                    state.ronovaServerState.isConnected ||
                    state.allProfiles.any { it.category.equals(cat, ignoreCase = true) }
                if (canSwitch) {
                    viewModel.switchCategory(cat)
                }
            },
            onSelect = { viewModel.selectProfile(it) },
            onDismiss = { viewModel.toggleModelPicker(false) },
            onAddNew = {
                viewModel.toggleModelPicker(false)
                onNavigateToAddModel()
            },
            onOpenRonovaServerPanel = {
                viewModel.toggleModelPicker(false)
                onNavigateToRonovaServer()
            }
        )
    }

    // Read-Only TXT File Viewer Dialog
    viewingTextAttachment?.let { attachment ->
        TxtAttachmentViewerDialog(
            attachment = attachment,
            onDismiss = { viewingTextAttachment = null }
        )
    }

    // Internal Image Viewer Dialog
    viewingImageAttachment?.let { attachment ->
        ImageAttachmentViewerDialog(
            attachment = attachment,
            onDismiss = { viewingImageAttachment = null },
            loadImageBytes = { attId -> viewModel.loadImageAttachmentBytes(attId) }
        )
    }

    // Error Dialog for External Document Opening
    externalDocError?.let { error ->
        ExternalDocumentErrorDialog(
            error = error,
            onDismiss = { externalDocError = null }
        )
    }
}

/**
 * Dedicated Collapsible Thinking Box
 */
@Composable
fun ThinkingBox(
    reasoningContent: String,
    isLive: Boolean = false,
    thoughtDurationSeconds: Int? = null,
    initiallyExpanded: Boolean = isLive,
    modifier: Modifier = Modifier
) {
    var isExpanded by remember(isLive) {
        mutableStateOf(if (isLive) true else initiallyExpanded)
    }

    val label = when {
        isLive -> "Thinking..."
        thoughtDurationSeconds != null && thoughtDurationSeconds > 0 -> "Thought for ${thoughtDurationSeconds}s"
        else -> "Thinking process"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SmokedCrimsonSlate)
            .border(
                width = 1.dp,
                color = if (isLive) GazeGold.copy(alpha = 0.65f) else CrimsonBorderSubtle,
                shape = RoundedCornerShape(12.dp)
            )
            .animateContentSize(animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing))
    ) {
        // Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { isExpanded = !isExpanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Psychology,
                    contentDescription = null,
                    tint = if (isLive) GazeGold else MutedAsh,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isLive) GazeGold else MutedAsh,
                    fontWeight = FontWeight.SemiBold
                )
                if (isLive) {
                    RonovaLoadingIndicator(
                        size = 20.dp,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }

            Icon(
                imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (isExpanded) "Collapse" else "Expand",
                tint = MutedAsh,
                modifier = Modifier.size(18.dp)
            )
        }

        // Expanded Reasoning Content
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = reasoningContent,
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageAttachmentsView(
    attachments: List<Attachment>,
    isUser: Boolean,
    onAttachmentClick: (Attachment) -> Unit = {},
    onAttachmentOpenWithAnotherApp: (Attachment) -> Unit = {},
    loadImageBytes: (suspend (String) -> ByteArray?)? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        attachments.forEach { att ->
            val openKind = remember(att.id, att.name, att.mimeType, att.isImage) {
                classifyAttachment(att)
            }
            var showContextMenu by remember(att.id) { mutableStateOf(false) }

            val needsPersistedImage = openKind == AttachmentOpenKind.IMAGE &&
                att.uriString.isNullOrEmpty() &&
                att.base64Data.isNullOrEmpty() &&
                loadImageBytes != null
            var persistedImageBytes by remember(att.id, needsPersistedImage) {
                mutableStateOf<ByteArray?>(null)
            }
            LaunchedEffect(att.id, needsPersistedImage) {
                if (needsPersistedImage && loadImageBytes != null) {
                    persistedImageBytes = runCatching { loadImageBytes(att.id) }.getOrNull()
                }
            }

            val resolvedImageModel: Any? = if (openKind == AttachmentOpenKind.IMAGE) {
                when {
                    !att.uriString.isNullOrEmpty() -> att.uriString
                    !att.base64Data.isNullOrEmpty() -> "data:${resolveAttachmentMimeType(att)};base64,${att.base64Data}"
                    persistedImageBytes != null -> persistedImageBytes
                    else -> null
                }
            } else {
                null
            }

            if (openKind == AttachmentOpenKind.IMAGE && resolvedImageModel != null) {
                AsyncImage(
                    model = resolvedImageModel,
                    contentDescription = att.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 180.dp, height = 130.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                        .clickable { onAttachmentClick(att) }
                        .testTag("message_attachment_item_${att.id}")
                )
            } else {
                Box {
                    val cardModifier = if (openKind == AttachmentOpenKind.EXTERNAL_DOCUMENT) {
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .combinedClickable(
                                onClick = { onAttachmentClick(att) },
                                onLongClick = { showContextMenu = true }
                            )
                            .testTag("message_attachment_item_${att.id}")
                    } else {
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onAttachmentClick(att) }
                            .testTag("message_attachment_item_${att.id}")
                    }

                    Card(
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isUser) RonovaCrimson.copy(alpha = 0.16f) else SmokedCrimsonSlate
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isUser) RonovaCrimson.copy(alpha = 0.45f) else CrimsonBorderSubtle
                        ),
                        modifier = cardModifier
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (openKind == AttachmentOpenKind.IMAGE) Icons.Default.Image else Icons.Default.Description,
                                contentDescription = null,
                                tint = HorizonFlare,
                                modifier = Modifier.size(18.dp)
                            )
                            Column {
                                Text(
                                    text = att.name,
                                    style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Content),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                                val meta = if (att.lineCount != null) "${att.lineCount} lines" else "${(att.sizeBytes / 1024).coerceAtLeast(1)} KB"
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 10.sp,
                                    color = MutedAsh
                                )
                            }
                        }
                    }

                    if (openKind == AttachmentOpenKind.EXTERNAL_DOCUMENT) {
                        DropdownMenu(
                            expanded = showContextMenu,
                            onDismissRequest = { showContextMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Open with another app") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = null,
                                        tint = HorizonFlare
                                    )
                                },
                                onClick = {
                                    showContextMenu = false
                                    onAttachmentOpenWithAnotherApp(att)
                                },
                                modifier = Modifier.testTag("open_with_another_app_menu_item")
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatMessageItem(
    message: Message,
    isLatestUserMessage: Boolean = false,
    isLatestAssistantMessage: Boolean = false,
    isGenerating: Boolean = false,
    onCopyMessage: ((Message) -> Unit)? = null,
    onEditMessage: ((Message) -> Unit)? = null,
    onSelectAnswerVersion: ((String, Int) -> Unit)? = null,
    onRegenerateAnswer: ((String) -> Unit)? = null,
    onRetryMessage: ((String) -> Unit)? = null,
    onAttachmentClick: ((Attachment) -> Unit)? = null,
    onAttachmentOpenWithAnotherApp: ((Attachment) -> Unit)? = null,
    loadImageBytes: (suspend (String) -> ByteArray?)? = null
) {
    val isUser = message.role == "user"
    val context = LocalContext.current
    var showUserActionMenu by remember(message.id) { mutableStateOf(false) }
    var localViewingTextAttachment by remember { mutableStateOf<Attachment?>(null) }
    var localViewingImageAttachment by remember { mutableStateOf<Attachment?>(null) }
    var localExternalDocError by remember { mutableStateOf<ExternalDocumentOpenResult.Error?>(null) }

    val handleLocalAttachmentAction: (Attachment, Boolean) -> Unit = { att, forceChooser ->
        when (classifyAttachment(att)) {
            AttachmentOpenKind.IMAGE -> {
                localViewingImageAttachment = att
            }
            AttachmentOpenKind.EXTERNAL_DOCUMENT -> {
                val result = openExternalDocument(
                    context = context,
                    attachment = att,
                    forceChooser = forceChooser
                )
                if (result is ExternalDocumentOpenResult.Error) {
                    localExternalDocError = result
                }
            }
            AttachmentOpenKind.INTERNAL_TEXT -> {
                localViewingTextAttachment = att
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = if (isUser) 320.dp else 460.dp)
                .fillMaxWidth(if (isUser) 0.85f else 0.95f),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Render attachments if present
            if (message.attachments.isNotEmpty()) {
                MessageAttachmentsView(
                    attachments = message.attachments,
                    isUser = isUser,
                    onAttachmentClick = { att ->
                        if (onAttachmentClick != null) {
                            onAttachmentClick(att)
                        } else {
                            handleLocalAttachmentAction(att, false)
                        }
                    },
                    onAttachmentOpenWithAnotherApp = { att ->
                        if (onAttachmentOpenWithAnotherApp != null) {
                            onAttachmentOpenWithAnotherApp(att)
                        } else {
                            handleLocalAttachmentAction(att, true)
                        }
                    },
                    loadImageBytes = loadImageBytes
                )
            }

            // 1. Thinking Box: rendered ONLY for assistant messages when reasoningContent is non-null and non-blank
            if (!isUser && !message.reasoningContent.isNullOrBlank()) {
                ThinkingBox(
                    reasoningContent = message.reasoningContent,
                    isLive = false,
                    thoughtDurationSeconds = message.thoughtDurationSeconds,
                    initiallyExpanded = false
                )
            }

            // 2. Main Message Bubble: supports RTL, LaTeX formatting, collapsible long user messages, and long-press actions
            if (message.content.isNotEmpty()) {
                val parsedBlocks = remember(message.content) {
                    MessageParser.parse(message.content)
                }

                Box(
                    modifier = if (isUser) {
                        Modifier.testTag("user_message_bubble_${message.id}")
                    } else {
                        Modifier.testTag("assistant_message_bubble_${message.id}")
                    }
                ) {
                    val bubbleModifier = if (isUser) {
                        Modifier
                            .pointerInput(message.id) {
                                detectTapGestures(
                                    onLongPress = { showUserActionMenu = true }
                                )
                            }
                            .testTag("user_message_bubble")
                    } else {
                        Modifier.testTag("assistant_message_bubble")
                    }

                    Card(
                        shape = RoundedCornerShape(
                            topStart = 16.dp,
                            topEnd = 16.dp,
                            bottomStart = if (isUser) 16.dp else 4.dp,
                            bottomEnd = if (isUser) 4.dp else 16.dp
                        ),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isUser) RonovaCrimson.copy(alpha = 0.16f) else SmokedCrimsonSlate
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isUser) RonovaCrimson.copy(alpha = 0.48f) else CrimsonBorderSubtle
                        ),
                        modifier = bubbleModifier
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            if (isUser) {
                                val isCollapsible = remember(message.content, parsedBlocks) {
                                    isUserMessageCollapsible(message.content, parsedBlocks)
                                }
                                var isExpanded by rememberSaveable(message.id) { mutableStateOf(false) }

                                if (isCollapsible && !isExpanded) {
                                    val isRtl = remember(message.content) { isRtlText(message.content) }
                                    val collapsedPreview = remember(parsedBlocks) {
                                        buildCollapsedUserMessagePreview(parsedBlocks)
                                    }
                                    Text(
                                        text = collapsedPreview,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                                            textAlign = if (isRtl) TextAlign.Right else TextAlign.Left
                                        ),
                                        color = PaleSilverIvory,
                                        lineHeight = 21.sp,
                                        maxLines = USER_MESSAGE_MAX_COLLAPSED_LINES,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("user_message_collapsed_preview_${message.id}")
                                    )
                                } else {
                                    MessageRenderer(
                                        blocks = parsedBlocks,
                                        modifier = Modifier.testTag("user_message_expanded_content_${message.id}")
                                    )
                                }

                                if (isCollapsible) {
                                    val isRtl = remember(message.content) { isRtlText(message.content) }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 6.dp),
                                        horizontalArrangement = if (isRtl) Arrangement.Start else Arrangement.End
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { isExpanded = !isExpanded }
                                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                                .testTag("user_message_collapse_toggle_${message.id}"),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                contentDescription = if (isExpanded) "Collapse message" else "Expand message",
                                                tint = HorizonFlare,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = if (isExpanded) "Show less" else "Show more",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = HorizonFlare
                                            )
                                        }
                                    }
                                }
                            } else {
                                MessageRenderer(blocks = parsedBlocks)
                            }
                        }
                    }

                    // User Message Long-Press Context Menu: Copy (all user messages) + Edit (ONLY latest user message)
                    if (isUser) {
                        DropdownMenu(
                            expanded = showUserActionMenu,
                            onDismissRequest = { showUserActionMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Copy") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = null,
                                        tint = HorizonFlare
                                    )
                                },
                                onClick = {
                                    showUserActionMenu = false
                                    try {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("Ronova AI Message", message.content))
                                    } catch (_: Exception) {}
                                    onCopyMessage?.invoke(message)
                                },
                                modifier = Modifier.testTag("copy_user_message_menu_item")
                            )

                            if (isLatestUserMessage) {
                                DropdownMenuItem(
                                    text = { Text("Edit") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = null,
                                            tint = HorizonFlare
                                        )
                                    },
                                    onClick = {
                                        showUserActionMenu = false
                                        onEditMessage?.invoke(message)
                                    },
                                    modifier = Modifier.testTag("edit_user_message_menu_item")
                                )
                            }
                        }
                    }
                }
            }

            // User Message Failed / Cancelled Status & Retry Action (for latest user message)
            if (isUser && isLatestUserMessage && !isGenerating &&
                (message.generationStatus == MessageGenerationStatus.FAILED ||
                    message.generationStatus == MessageGenerationStatus.CANCELLED)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Text(
                        text = if (message.generationStatus == MessageGenerationStatus.CANCELLED) {
                            "Generation stopped"
                        } else {
                            "Generation failed"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedAsh
                    )
                    if (onRetryMessage != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(RonovaCrimson.copy(alpha = 0.16f))
                                .clickable { onRetryMessage(message.id) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("retry_message_button_${message.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Retry message",
                                tint = HorizonFlare,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Retry",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = HorizonFlare
                            )
                        }
                    }
                }
            }

            // 3. Persistent Assistant Answer History Controls (e.g. ‹ 2 / 3 › + Regenerate)
            if (!isUser) {
                val answerHistory = message.effectiveAnswerHistory
                val totalAnswers = answerHistory.size
                val currentIdx = message.clampedActiveAnswerIndex

                if (totalAnswers > 1 || (isLatestAssistantMessage && onRegenerateAnswer != null)) {
                    val canGoPrev = currentIdx > 0 && !isGenerating
                    val canGoNext = currentIdx < totalAnswers - 1 && !isGenerating

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .testTag("answer_history_controls_${message.id}")
                    ) {
                        if (totalAnswers >= 1) {
                            IconButton(
                                onClick = {
                                    if (canGoPrev) {
                                        onSelectAnswerVersion?.invoke(message.id, currentIdx - 1)
                                    }
                                },
                                enabled = canGoPrev,
                                modifier = Modifier.testTag("answer_history_prev_${message.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    contentDescription = "Previous answer",
                                    tint = if (canGoPrev) HorizonFlare else MutedAsh.copy(alpha = 0.35f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            Text(
                                text = "${currentIdx + 1} / $totalAnswers",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MutedAsh,
                                modifier = Modifier
                                    .padding(horizontal = 2.dp)
                                    .testTag("answer_history_indicator_${message.id}")
                            )

                            IconButton(
                                onClick = {
                                    if (canGoNext) {
                                        onSelectAnswerVersion?.invoke(message.id, currentIdx + 1)
                                    }
                                },
                                enabled = canGoNext,
                                modifier = Modifier.testTag("answer_history_next_${message.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = "Next answer",
                                    tint = if (canGoNext) HorizonFlare else MutedAsh.copy(alpha = 0.35f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        if (isLatestAssistantMessage && onRegenerateAnswer != null) {
                            IconButton(
                                onClick = {
                                    if (!isGenerating) {
                                        onRegenerateAnswer(message.id)
                                    }
                                },
                                enabled = !isGenerating,
                                modifier = Modifier.testTag("regenerate_answer_button_${message.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Regenerate answer",
                                    tint = if (!isGenerating) HorizonFlare else MutedAsh.copy(alpha = 0.35f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    localViewingTextAttachment?.let { attachment ->
        TxtAttachmentViewerDialog(
            attachment = attachment,
            onDismiss = { localViewingTextAttachment = null }
        )
    }

    localViewingImageAttachment?.let { attachment ->
        ImageAttachmentViewerDialog(
            attachment = attachment,
            onDismiss = { localViewingImageAttachment = null },
            loadImageBytes = loadImageBytes
        )
    }

    localExternalDocError?.let { error ->
        ExternalDocumentErrorDialog(
            error = error,
            onDismiss = { localExternalDocError = null }
        )
    }
}

@Composable
private fun AssistantStreamingBubble(
    isWaitingForFirstToken: Boolean,
    isReasoningActive: Boolean,
    streamingReasoningContent: String,
    streamingAnswerContent: String,
    thoughtDurationSeconds: Int?
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth(0.95f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Initial gap spinner before any token arrives
            if (isWaitingForFirstToken) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                    border = BorderStroke(1.dp, CrimsonBorderSubtle)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        RonovaLoadingIndicator(size = 30.dp)
                        Text(
                            text = "Thinking...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
                        )
                    }
                }
            }

            // Dedicated live Thinking Box (appears when reasoning tokens are present)
            if (streamingReasoningContent.isNotBlank()) {
                ThinkingBox(
                    reasoningContent = streamingReasoningContent,
                    isLive = isReasoningActive,
                    thoughtDurationSeconds = thoughtDurationSeconds,
                    initiallyExpanded = isReasoningActive
                )
            }

            // Main answer bubble with live Markdown / Code / Table rendering
            if (streamingAnswerContent.isNotBlank()) {
                Card(
                    shape = RoundedCornerShape(
                        topStart = 16.dp,
                        topEnd = 16.dp,
                        bottomStart = 4.dp,
                        bottomEnd = 16.dp
                    ),
                    colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                    border = BorderStroke(1.dp, CrimsonBorderSubtle),
                    modifier = Modifier.testTag("assistant_streaming_bubble")
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        val parsedBlocks = remember(streamingAnswerContent) {
                            MessageParser.parse(streamingAnswerContent)
                        }
                        MessageRenderer(blocks = parsedBlocks)
                    }
                }
            }
        }
    }
}

/**
 * Floating Pill Bottom Composer:
 * - Rounded 24.dp pill, SmokedCrimsonSlate fill, 1.dp CrimsonBorderSubtle (brightens to RonovaCrimson on focus)
 * - Left + attachments, center clean input (expandable on long drafts), right subtle Mic placeholder + crimson Send/Stop button
 */
@Composable
private fun ChatInputBar(
    inputText: String,
    attachments: List<Attachment>,
    pasteNotice: String?,
    isEditingMessage: Boolean = false,
    onCancelEdit: () -> Unit = {},
    onInputChanged: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onAttachClick: () -> Unit,
    onVoicePlaceholderClick: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit,
    onAttachmentClick: (Attachment) -> Unit = {},
    onAttachmentOpenWithAnotherApp: (Attachment) -> Unit = {},
    onDismissPasteNotice: () -> Unit,
    isGenerating: Boolean,
    loadImageBytes: (suspend (String) -> ByteArray?)? = null,
    modifier: Modifier = Modifier
) {
    var isComposerExpanded by remember { mutableStateOf(false) }
    var isComposerFocused by remember { mutableStateOf(false) }
    val logicalLines = remember(inputText) { inputText.count { it == '\n' } + 1 }
    val isLongDraft = logicalLines > 4 || inputText.length > 200

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Editing Latest User Message Banner
            AnimatedVisibility(
                visible = isEditingMessage,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(RonovaCrimson.copy(alpha = 0.16f))
                        .border(1.dp, RonovaCrimson.copy(alpha = 0.50f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .testTag("editing_message_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = null,
                            tint = HorizonFlare,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Editing latest message",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory
                        )
                    }
                    IconButton(
                        onClick = onCancelEdit,
                        modifier = Modifier.testTag("cancel_edit_message_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel Edit",
                            tint = MutedAsh,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Auto-paste Notice Banner
            AnimatedVisibility(
                visible = pasteNotice != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                pasteNotice?.let { notice ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(ElevatedCrimsonSlate)
                            .border(1.dp, RonovaCrimson.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = HorizonFlare,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.bodySmall,
                                color = PaleSilverIvory
                            )
                        }
                        IconButton(onClick = onDismissPasteNotice) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss",
                                tint = MutedAsh,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Multiple Attachments Preview Chips
            if (attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    attachments.forEach { att ->
                        AttachmentPreviewChip(
                            attachment = att,
                            onRemove = { onRemoveAttachment(att.id) },
                            onClick = { onAttachmentClick(att) },
                            onOpenWithAnotherApp = { onAttachmentOpenWithAnotherApp(att) },
                            loadImageBytes = loadImageBytes
                        )
                    }
                }
            }

            // Floating Rounded Pill Composer
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isComposerFocused) RonovaCrimson else CrimsonBorderSubtle
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left: (+) Multimodal Attachment Button (48.dp touch target)
                    IconButton(
                        onClick = onAttachClick,
                        enabled = !isGenerating,
                        modifier = Modifier.testTag("attach_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Attach Files or Photos",
                            tint = if (isGenerating) MutedAsh.copy(alpha = 0.4f) else PaleSilverIvory,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    // Center: Clean pill-native TextField
                    TextField(
                        value = inputText,
                        onValueChange = onInputChanged,
                        placeholder = {
                            Text(
                                text = if (attachments.isNotEmpty()) "Add instructions or send..." else "Ask Ronova AI...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MutedAsh,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { isComposerFocused = it.isFocused }
                            .testTag("chat_input_field"),
                        maxLines = if (isComposerExpanded) 16 else 4,
                        trailingIcon = if (isLongDraft) {
                            {
                                IconButton(
                                    onClick = { isComposerExpanded = !isComposerExpanded },
                                    modifier = Modifier.testTag("toggle_composer_expand_button")
                                ) {
                                    Icon(
                                        imageVector = if (isComposerExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = if (isComposerExpanded) "Collapse draft" else "Expand draft",
                                        tint = HorizonFlare,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        } else null,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                            focusedTextColor = PaleSilverIvory,
                            unfocusedTextColor = PaleSilverIvory,
                            cursorColor = HorizonFlare
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            textDirection = TextDirection.Content,
                            color = PaleSilverIvory
                        )
                    )

                    // Right: Subtle Microphone placeholder (upcoming STT / SoundModel)
                    IconButton(
                        onClick = onVoicePlaceholderClick,
                        enabled = !isGenerating,
                        modifier = Modifier.testTag("voice_input_placeholder_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = "Voice Input (Coming Soon)",
                            tint = MutedAsh,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Far Right: Circular RonovaCrimson Send / Stop Button (48.dp touch target)
                    if (isGenerating) {
                        FilledIconButton(
                            onClick = onCancel,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = RonovaCrimson,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .padding(3.dp)
                                .testTag("cancel_generation_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = "Cancel Generation",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        val canSend = inputText.isNotBlank() || attachments.isNotEmpty()
                        FilledIconButton(
                            onClick = onSend,
                            enabled = canSend,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = RonovaCrimson,
                                disabledContainerColor = ElevatedCrimsonSlate,
                                contentColor = Color.White,
                                disabledContentColor = MutedAsh
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .padding(3.dp)
                                .testTag("send_message_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send Message",
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AttachmentPreviewChip(
    attachment: Attachment,
    onRemove: () -> Unit,
    onClick: () -> Unit = {},
    onOpenWithAnotherApp: () -> Unit = {},
    loadImageBytes: (suspend (String) -> ByteArray?)? = null
) {
    val openKind = remember(attachment.id, attachment.name, attachment.mimeType, attachment.isImage) {
        classifyAttachment(attachment)
    }
    var showContextMenu by remember(attachment.id) { mutableStateOf(false) }

    val needsPersistedThumb = openKind == AttachmentOpenKind.IMAGE &&
        attachment.uriString.isNullOrEmpty() &&
        attachment.base64Data.isNullOrEmpty() &&
        loadImageBytes != null
    var persistedThumbBytes by remember(attachment.id, needsPersistedThumb) {
        mutableStateOf<ByteArray?>(null)
    }
    LaunchedEffect(attachment.id, needsPersistedThumb) {
        if (needsPersistedThumb && loadImageBytes != null) {
            persistedThumbBytes = runCatching { loadImageBytes(attachment.id) }.getOrNull()
        }
    }

    Box {
        val chipModifier = if (openKind == AttachmentOpenKind.EXTERNAL_DOCUMENT) {
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = { showContextMenu = true }
                )
                .testTag("composer_attachment_chip_${attachment.id}")
        } else {
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable { onClick() }
                .testTag("composer_attachment_chip_${attachment.id}")
        }

        Card(
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
            border = BorderStroke(1.dp, CrimsonBorderSubtle),
            modifier = chipModifier
        ) {
            Row(
                modifier = Modifier.padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val chipImageModel: Any? = if (openKind == AttachmentOpenKind.IMAGE) {
                    when {
                        !attachment.uriString.isNullOrEmpty() -> attachment.uriString
                        !attachment.base64Data.isNullOrEmpty() -> "data:${resolveAttachmentMimeType(attachment)};base64,${attachment.base64Data}"
                        persistedThumbBytes != null -> persistedThumbBytes
                        else -> null
                    }
                } else {
                    null
                }
                if (openKind == AttachmentOpenKind.IMAGE && chipImageModel != null) {
                    AsyncImage(
                        model = chipImageModel,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(5.dp))
                    )
                } else {
                    Icon(
                        imageVector = if (openKind == AttachmentOpenKind.IMAGE) Icons.Default.Image else Icons.Default.Description,
                        contentDescription = null,
                        tint = HorizonFlare,
                        modifier = Modifier.size(16.dp)
                    )
                }

                Column {
                    Text(
                        text = attachment.name,
                        style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Content),
                        color = PaleSilverIvory,
                        maxLines = 1,
                        modifier = Modifier.widthIn(max = 120.dp)
                    )
                    val meta = if (attachment.lineCount != null) "${attachment.lineCount} lines" else "${(attachment.sizeBytes / 1024).coerceAtLeast(1)} KB"
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 9.sp,
                        color = MutedAsh
                    )
                }

                IconButton(onClick = onRemove) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remove attachment",
                        tint = MutedAsh,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        if (openKind == AttachmentOpenKind.EXTERNAL_DOCUMENT) {
            DropdownMenu(
                expanded = showContextMenu,
                onDismissRequest = { showContextMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Open with another app") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = HorizonFlare
                        )
                    },
                    onClick = {
                        showContextMenu = false
                        onOpenWithAnotherApp()
                    },
                    modifier = Modifier.testTag("open_with_another_app_menu_item")
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AttachmentBottomSheet(
    onPickImage: () -> Unit,
    onPickDocument: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SmokedCrimsonSlate,
        contentColor = PaleSilverIvory
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Add Attachments",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = PaleSilverIvory
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ElevatedCrimsonSlate)
                    .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(12.dp))
                    .clickable(onClick = onPickImage)
                    .padding(vertical = 10.dp, horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(RonovaCrimson.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(imageVector = Icons.Default.Image, contentDescription = null, tint = HorizonFlare)
                }
                Column {
                    Text("Photos / Images", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PaleSilverIvory)
                    Text("Select one or more images from device", style = MaterialTheme.typography.bodySmall, color = MutedAsh)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ElevatedCrimsonSlate)
                    .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(12.dp))
                    .clickable(onClick = onPickDocument)
                    .padding(vertical = 10.dp, horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(RonovaCrimson.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(imageVector = Icons.Default.Description, contentDescription = null, tint = HorizonFlare)
                }
                Column {
                    Text("Documents / Text Files", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = PaleSilverIvory)
                    Text("Select one or more files, code snippets, logs", style = MaterialTheme.typography.bodySmall, color = MutedAsh)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

internal sealed interface TxtViewerContentState {
    data class Loaded(val text: String, val lineCount: Int) : TxtViewerContentState
    data object Empty : TxtViewerContentState
    data class Error(val message: String) : TxtViewerContentState
}

internal fun resolveTxtAttachmentContent(
    context: Context?,
    attachment: Attachment
): TxtViewerContentState {
    // 1. Primary representation for generated long-paste TXT items and parsed documents
    val directText = attachment.extractedText
    if (directText != null) {
        return if (directText.isEmpty()) {
            TxtViewerContentState.Empty
        } else {
            val lines = attachment.lineCount ?: directText.lines().size
            TxtViewerContentState.Loaded(text = directText, lineCount = lines)
        }
    }

    // 2. Fallback: Base64-encoded payload if present
    val base64 = attachment.base64Data
    if (!base64.isNullOrBlank()) {
        return try {
            val decodedBytes = Base64.decode(base64, Base64.DEFAULT)
            val decodedText = String(decodedBytes, Charsets.UTF_8)
            if (decodedText.isEmpty()) {
                TxtViewerContentState.Empty
            } else {
                TxtViewerContentState.Loaded(text = decodedText, lineCount = decodedText.lines().size)
            }
        } catch (_: Exception) {
            TxtViewerContentState.Error("Unable to decode file content.")
        }
    }

    // 3. Fallback: Content URI if present
    val uriStr = attachment.uriString
    if (!uriStr.isNullOrBlank() && context != null) {
        return try {
            val uri = Uri.parse(uriStr)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return TxtViewerContentState.Error("Unable to open file. The file may be missing or inaccessible.")
            val text = String(bytes, Charsets.UTF_8)
            if (text.isEmpty()) {
                TxtViewerContentState.Empty
            } else {
                TxtViewerContentState.Loaded(text = text, lineCount = text.lines().size)
            }
        } catch (_: Exception) {
            TxtViewerContentState.Error("Unable to read file content. The file may be inaccessible or corrupted.")
        }
    }

    return TxtViewerContentState.Error("File content is unavailable or could not be loaded.")
}

@Composable
internal fun TxtAttachmentViewerDialog(
    attachment: Attachment,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val contentState = remember(attachment) {
        resolveTxtAttachmentContent(context, attachment)
    }
    val scrollState = rememberScrollState(0)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(onBack = onDismiss)

        Card(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 24.dp)
                .testTag("txt_viewer_dialog"),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            border = CardDefaults.outlinedCardBorder().copy(
                brush = SolidColor(RonovaCrimson.copy(alpha = 0.48f))
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SmokedCrimsonSlate)
                        .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(RonovaCrimson.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Description,
                                contentDescription = null,
                                tint = HorizonFlare,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = attachment.name,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    textDirection = TextDirection.Content
                                ),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("txt_viewer_title")
                            )

                            val sizeLabel = if (attachment.sizeBytes >= 1024L) {
                                "${attachment.sizeBytes / 1024} KB"
                            } else {
                                "${attachment.sizeBytes} B"
                            }
                            val lineLabel = when (contentState) {
                                is TxtViewerContentState.Loaded -> "${contentState.lineCount} lines • $sizeLabel"
                                is TxtViewerContentState.Empty -> "0 lines • $sizeLabel"
                                is TxtViewerContentState.Error -> sizeLabel
                            }
                            Text(
                                text = lineLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("txt_viewer_metadata")
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("txt_viewer_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close TXT Viewer",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // Content Area
                when (contentState) {
                    is TxtViewerContentState.Loaded -> {
                        val isRtl = remember(contentState.text) { isRtlText(contentState.text) }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(scrollState)
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("txt_viewer_scroll_container")
                        ) {
                            SelectionContainer {
                                Text(
                                    text = contentState.text,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                        textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                                        textAlign = if (isRtl) TextAlign.Right else TextAlign.Left,
                                        lineHeight = 21.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("txt_viewer_content")
                                )
                            }
                        }
                    }

                    is TxtViewerContentState.Empty -> {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(24.dp)
                                .testTag("txt_viewer_empty_state"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Description,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = "This text file is empty.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    is TxtViewerContentState.Error -> {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(24.dp)
                                .testTag("txt_viewer_error_state"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = RonovaCrimson,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = contentState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

