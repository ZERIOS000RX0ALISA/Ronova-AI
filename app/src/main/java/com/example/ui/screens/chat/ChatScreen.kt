package com.example.ui.screens.chat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import coil.ImageLoader
import coil.compose.AsyncImage
import com.example.data.model.Attachment
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.ProfileCategory
import com.example.data.model.ReasoningMode
import com.example.data.model.Workspace
import com.example.domain.audio.AudioPlaybackState
import com.example.domain.collam.CollamExecutionManager
import com.example.domain.collam.CollamJobState
import com.example.domain.collam.StudioImageItem
import com.example.domain.collam.extractAndStripCollamProposal
import com.example.domain.collam.stripCollamProposalBlock
import com.example.domain.export.ExportFormat
import com.example.domain.export.ExportedConversationFile
import com.example.domain.mozart.MozartAudioHelper
import com.example.domain.mozart.extractAndStripMozartProposal
import com.example.domain.mozart.stripMozartProposalBlock
import com.example.domain.ronova.MessagePerformanceMetrics
import com.example.domain.ronova.PerformanceMetricsCalculator
import com.example.domain.ronova.ReasoningHeadlineExtractor
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaStepNote
import com.example.domain.ronova.RonovaTimelineDisplayItem
import com.example.domain.ronova.RonovaTimelineEntry
import com.example.domain.ronova.RonovaTimelineOrganizer
import com.example.domain.ronova.RonovaToolEvent
import com.example.domain.ronova.RonovaToolState
import com.example.domain.ronova.VisionStatusResponse
import com.example.domain.ronova.WebImageResult
import com.example.domain.safety.SafetyEvent
import com.example.domain.safety.SafetyMode
import com.example.localization.LocalAppStrings
import com.example.ui.collam.CollamApprovalCard
import com.example.ui.collam.CollamEditBottomSheet
import com.example.ui.collam.CollamGenerationCard
import com.example.ui.collam.CollamImageViewerDialog
import com.example.ui.components.RonovaLoadingIndicator
import com.example.ui.components.WebImageViewerDialog
import com.example.ui.components.WebImagesCarousel
import com.example.ui.mozart.MozartApprovalCard
import com.example.ui.mozart.MozartGenerationPlayerCard
import com.example.ui.safety.RonovaSafetyBlockCard
import com.example.ui.safety.SafetyPinDialog
import com.example.ui.safety.SafetyPinDialogMode
import com.example.ui.safety.SupportResourcesBottomSheet
import com.example.ui.dialog.ExportChatDialog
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
import com.example.ui.theme.PerformanceMetricGray
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.StatusWarningOrange
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onNavigateToAddModel: () -> Unit,
    onNavigateToRonovaServer: () -> Unit = onNavigateToAddModel,
    onOpenLocalProfile: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenAgent: () -> Unit = {},
    isAgentRunning: Boolean = false,
    onOpenStudio: () -> Unit = {},
    onOpenWorkspaces: () -> Unit = {},
    onOpenLibrary: () -> Unit = onOpenStudio,
    collamExecutionManager: CollamExecutionManager? = null,
    collamImageLoader: ImageLoader? = null,
    workspaces: List<Workspace> = emptyList(),
    currentWorkspace: Workspace? = null,
    conversations: List<Conversation> = emptyList(),
    onSelectWorkspace: (Workspace) -> Unit = {},
    onOpenCreateWorkspace: () -> Unit = {},
    onSelectConversation: (String) -> Unit = {},
    onNewChat: () -> Unit = {},
    onRenameConversation: (Conversation) -> Unit = {},
    onDeleteConversation: (Conversation) -> Unit = {},
    pinnedConversationIds: Set<String> = emptySet(),
    onTogglePinConversation: (String) -> Unit = {},
    onOpenRoLiVa: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsState()
    val listState = rememberLazyListState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val resolvedImageLoader = collamImageLoader ?: remember(context) {
        com.example.domain.collam.CollamImageHelper.createAuthenticatedImageLoader(context, serverStore = null)
    }
    val effectiveServerBaseUrl = state.ronovaServerState.serverBaseUrl.ifBlank {
        state.currentProfile?.baseUrl.orEmpty()
    }
    val viewerUpscaleJob by (collamExecutionManager?.viewerActiveUpscaleJob?.collectAsState()
        ?: remember { mutableStateOf<CollamJobState?>(null) })
    var viewingTextAttachment by remember { mutableStateOf<Attachment?>(null) }
    var viewingImageAttachment by remember { mutableStateOf<Attachment?>(null) }
    var viewingStudioImage by remember { mutableStateOf<StudioImageItem?>(null) }
    var viewingWebImage by remember { mutableStateOf<WebImageResult?>(null) }
    var editingCollamResult by remember { mutableStateOf<StudioImageItem?>(null) }
    var externalDocError by remember { mutableStateOf<ExternalDocumentOpenResult.Error?>(null) }
    var isChatOptionsOpen by remember { mutableStateOf(false) }
    var isServerStatusOpen by remember { mutableStateOf(false) }
    var exportTargetConversation by remember { mutableStateOf<Conversation?>(null) }
    var pendingSaveExportFile by remember { mutableStateOf<ExportedConversationFile?>(null) }
    var isExportBusy by remember { mutableStateOf(false) }
    var exportErrorMessage by remember { mutableStateOf<String?>(null) }
    var pendingSafetyUnlockAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingSafetyUnlockEvent by remember { mutableStateOf<SafetyEvent?>(null) }
    var isSupportResourcesSheetOpen by remember { mutableStateOf(false) }

    LaunchedEffect(currentWorkspace?.name) {
        currentWorkspace?.name?.let { viewModel.setWorkspaceName(it) }
    }

    LaunchedEffect(state.conversation?.id) {
        viewModel.consumePendingStudioEditIfAny()
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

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
    val sttPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startSttRecording()
        } else {
            Toast.makeText(
                context,
                "Microphone permission is required for voice input.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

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

    fun handleExportUriSelected(uri: Uri?) {
        val fileToSave = pendingSaveExportFile
        pendingSaveExportFile = null
        if (uri == null || fileToSave == null) {
            isExportBusy = false
            return
        }
        coroutineScope.launch {
            isExportBusy = true
            val result = writeExportedConversationToUri(context, uri, fileToSave)
            isExportBusy = false
            result.onSuccess {
                exportTargetConversation = null
                Toast.makeText(context, "Saved ${fileToSave.fileName}", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                exportErrorMessage = err.localizedMessage ?: "Unable to write exported file."
            }
        }
    }

    val saveMarkdownLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExportFormat.MARKDOWN.mimeType)
    ) { uri -> handleExportUriSelected(uri) }

    val saveHtmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExportFormat.HTML.mimeType)
    ) { uri -> handleExportUriSelected(uri) }

    var askedNotificationPermission by rememberSaveable { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Background generation and foreground service proceed regardless of notification grant/deny
    }

    fun requestNotificationsIfNeededOnce() {
        if (askedNotificationPermission) return
        askedNotificationPermission = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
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
                onOpenAgent = onOpenAgent,
                isAgentRunning = isAgentRunning,
                onOpenStudio = onOpenStudio,
                onOpenWorkspaces = onOpenWorkspaces,
                onOpenLibrary = onOpenLibrary,
                onSelectConversation = onSelectConversation,
                onRenameConversation = onRenameConversation,
                onDeleteConversation = onDeleteConversation,
                onExportConversation = { conv ->
                    exportErrorMessage = null
                    exportTargetConversation = conv
                },
                pinnedConversationIds = pinnedConversationIds,
                onTogglePinConversation = onTogglePinConversation,
                onSelectWorkspace = onSelectWorkspace,
                onOpenCreateWorkspace = onOpenCreateWorkspace,
                onNavigateToAddModel = onNavigateToAddModel,
                onOpenRonovaServerPanel = onNavigateToRonovaServer,
                onOpenLocalProfile = onOpenLocalProfile,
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
                        connectionHealth = state.connectionHealth,
                        isAutoReconnecting = state.isAutoReconnecting,
                        onOpenDrawer = { coroutineScope.launch { drawerState.open() } },
                        onOpenServerStatus = { isServerStatusOpen = true },
                        onOpenChatOptions = { isChatOptionsOpen = true },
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
                        onSend = {
                            requestNotificationsIfNeededOnce()
                            viewModel.sendMessage()
                        },
                        onCancel = { viewModel.cancelGeneration() },
                        onAttachClick = { viewModel.toggleAttachmentMenu(true) },
                        isSttRecording = state.isSttRecording,
                        isSttTranscribing = state.isSttTranscribing,
                        sttElapsedSeconds = state.sttRecordingElapsedSeconds,
                        onSttMicClick = {
                            if (state.isSttRecording) {
                                viewModel.stopAndTranscribeStt()
                            } else {
                                val hasMic = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasMic) {
                                    viewModel.startSttRecording()
                                } else {
                                    sttPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        onCancelSttRecording = { viewModel.cancelSttRecording() },
                        onOpenRoLiVa = {
                            if (state.isSttRecording) {
                                viewModel.cancelSttRecording()
                            }
                            onOpenRoLiVa()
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
                        currentProfile = state.currentProfile,
                        activeCategory = state.activeCategory,
                        ronovaServerState = state.ronovaServerState,
                        isRonovaServerActive = state.isRonovaServerActive,
                        selectedReasoningMode = state.selectedReasoningMode,
                        effectiveReasoningMode = state.effectiveReasoningMode,
                        onOpenModelPicker = { viewModel.toggleModelPicker(true) },
                        enabledToolsCount = state.enabledTools.size,
                        visionStatus = state.visionStatus,
                        isTogglingVision = state.isTogglingVision,
                        onToggleVision = {
                            viewModel.toggleVision {
                                Toast.makeText(
                                    context,
                                    "Vision (mmproj) not available for this model",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        loadImageBytes = { attId -> viewModel.loadImageAttachmentBytes(attId) },
                        uploadedRefIdsByAttachmentId = state.uploadedRefIdsByAttachmentId,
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
                                    .background(StatusErrorCrimson.copy(alpha = 0.12f))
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

                    // Ronova Chat Safety Block Card
                    AnimatedVisibility(
                        visible = state.activeSafetyEvent != null,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        state.activeSafetyEvent?.let { safetyEvt ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                RonovaSafetyBlockCard(
                                    safetyEvent = safetyEvt,
                                    isUnlocking = state.isSafetyUnlocking,
                                    onUnlockWithPin = if (safetyEvt.canUnlockWithPin && !safetyEvt.showSupportResources) {
                                        {
                                            viewModel.clearSafetyUnlockError()
                                            pendingSafetyUnlockEvent = safetyEvt
                                            pendingSafetyUnlockAction = { viewModel.retryLastMessage() }
                                        }
                                    } else {
                                        null
                                    },
                                    onOpenSupportResources = if (safetyEvt.showSupportResources) {
                                        { isSupportResourcesSheetOpen = true }
                                    } else {
                                        null
                                    },
                                    onRetry = if (!safetyEvt.showSupportResources && !state.isGenerating && state.canRetryLastMessage) {
                                        { viewModel.retryLastMessage() }
                                    } else {
                                        null
                                    },
                                    onDismiss = { viewModel.clearSafetyEvent() }
                                )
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
                                    val isAssistant = message.role == "assistant"
                                    val extractedCollam = remember(message.id, message.content) {
                                        if (isAssistant) {
                                            extractAndStripCollamProposal(message.content)
                                        } else {
                                            null
                                        }
                                    }
                                    val afterCollamText = extractedCollam?.cleanedDisplayText ?: message.content
                                    val extractedMozart = remember(message.id, afterCollamText) {
                                        if (isAssistant) {
                                            extractAndStripMozartProposal(afterCollamText)
                                        } else {
                                            null
                                        }
                                    }
                                    val displayContent = extractedMozart?.cleanedDisplayText ?: afterCollamText
                                    val resolvedPerformanceMetrics = remember(
                                        message.id,
                                        message.activeAnswerIndex,
                                        message.answerHistory,
                                        state.messagePerformanceMetrics
                                    ) {
                                        if (isAssistant) {
                                            PerformanceMetricsCalculator.resolveForAssistantMessage(
                                                metricsByKey = state.messagePerformanceMetrics,
                                                message = message
                                            )
                                        } else {
                                            null
                                        }
                                    }

                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        ChatMessageItem(
                                            message = message,
                                            displayContentOverride = if (isAssistant) displayContent else null,
                                            isLatestUserMessage = message.role == "user" && message.id == latestUserMessageId,
                                            isLatestAssistantMessage = isAssistant && message.id == latestAssistantMessageId,
                                            isGenerating = state.isGenerating,
                                            suppressFailedRetryBanner = state.activeSafetyEvent != null,
                                            toolEvents = state.messageToolEvents[message.id].orEmpty(),
                                            timelineEntries = state.messageTimelines[message.id].orEmpty(),
                                            performanceMetrics = resolvedPerformanceMetrics,
                                            fallbackModelName = state.currentProfile?.selectedModel,
                                            ttsPlaybackState = state.ttsPlaybackState,
                                            onToggleSpeakMessage = { msgId, text ->
                                                viewModel.toggleSpeakMessage(msgId, text)
                                            },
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
                                            },
                                            webImages = if (isAssistant) {
                                                state.messageWebImages[message.id].orEmpty()
                                            } else {
                                                emptyList()
                                            },
                                            onWebImageClick = { webImg ->
                                                viewingWebImage = webImg
                                            },
                                            webImageLoader = resolvedImageLoader
                                        )

                                        if (isAssistant) {
                                            val collamProposal = state.messageCollamProposals[message.id]
                                                ?: extractedCollam?.proposal
                                            val collamJob = state.collamJobsByMessageId[message.id]
                                            val collamResults = state.messageCollamResults[message.id].orEmpty()
                                            val mozartProposal = state.messageMozartProposals[message.id]
                                                ?: extractedMozart?.proposal
                                            val mozartJob = state.mozartJobsByMessageId[message.id]
                                            val mozartTrack = state.messageMozartTracks[message.id] ?: mozartJob?.track
                                            if (collamProposal != null ||
                                                collamJob != null ||
                                                collamResults.isNotEmpty() ||
                                                mozartProposal != null ||
                                                mozartJob != null ||
                                                mozartTrack != null
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .widthIn(max = 460.dp)
                                                        .fillMaxWidth(0.95f),
                                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    if (collamProposal != null) {
                                                        CollamApprovalCard(
                                                            proposal = collamProposal,
                                                            isBusy = collamJob?.isRunning == true,
                                                            isChatGenerating = state.isGenerating,
                                                            onExecute = { updated, count ->
                                                                viewModel.executeCollamProposal(
                                                                    anchorMessageId = message.id,
                                                                    proposal = updated,
                                                                    count = count
                                                                )
                                                            },
                                                            onQuickTweak = { instruction, updated ->
                                                                viewModel.sendCollamQuickTweak(
                                                                    tweakInstruction = instruction,
                                                                    proposal = updated
                                                                )
                                                            }
                                                        )
                                                    }
                                                    if (collamJob != null || collamResults.isNotEmpty()) {
                                                        CollamGenerationCard(
                                                            job = collamJob,
                                                            persistedResults = collamResults,
                                                            serverBaseUrl = effectiveServerBaseUrl,
                                                            imageLoader = resolvedImageLoader,
                                                            onOpenViewer = { item -> viewingStudioImage = item },
                                                            onEditResult = { item -> editingCollamResult = item },
                                                            onCompareWithOriginal = { item ->
                                                                viewModel.sendCollamCompareWithOriginal(item)
                                                            },
                                                            onCancelJob = { viewModel.cancelCollamJob(message.id) },
                                                            onRetryJob = collamProposal?.let { prop ->
                                                                {
                                                                    viewModel.retryCollamJob(
                                                                        anchorMessageId = message.id,
                                                                        proposal = prop,
                                                                        count = 1
                                                                    )
                                                                }
                                                            },
                                                            onUnlockWithPin = { safetyEvt ->
                                                                viewModel.clearSafetyUnlockError()
                                                                pendingSafetyUnlockEvent = safetyEvt
                                                                pendingSafetyUnlockAction = {
                                                                    val prop = collamProposal
                                                                    if (prop != null) {
                                                                        viewModel.retryCollamJob(
                                                                            anchorMessageId = message.id,
                                                                            proposal = prop,
                                                                            count = 1
                                                                        )
                                                                    } else {
                                                                        viewModel.clearCollamSafetyEvent(message.id)
                                                                    }
                                                                }
                                                            },
                                                            onOpenSupportResources = {
                                                                isSupportResourcesSheetOpen = true
                                                            }
                                                        )
                                                    }
                                                    if (mozartProposal != null) {
                                                        MozartApprovalCard(
                                                            proposal = mozartProposal,
                                                            isBusy = mozartJob?.isRunning == true,
                                                            isChatGenerating = state.isGenerating,
                                                            onExecute = { updated ->
                                                                viewModel.executeMozartProposal(
                                                                    anchorMessageId = message.id,
                                                                    proposal = updated
                                                                )
                                                            },
                                                            onQuickTweak = { instruction, updated ->
                                                                viewModel.sendMozartQuickTweak(
                                                                    tweakInstruction = instruction,
                                                                    proposal = updated
                                                                )
                                                            }
                                                        )
                                                    }
                                                    if (mozartJob != null || mozartTrack != null) {
                                                        MozartGenerationPlayerCard(
                                                            job = mozartJob,
                                                            persistedTrack = mozartTrack,
                                                            playbackState = state.mozartPlaybackState,
                                                            onTogglePlayPause = { track ->
                                                                viewModel.togglePlayPauseMozartTrack(track)
                                                            },
                                                            onSeekTrack = { trackId, fraction ->
                                                                viewModel.seekMozartTrack(trackId, fraction)
                                                            },
                                                            onDownloadTrack = { track ->
                                                                coroutineScope.launch {
                                                                    viewModel.downloadMozartAudioBytes(track)
                                                                        .onSuccess { bytes ->
                                                                            MozartAudioHelper.saveAudioToDownloads(
                                                                                context = context,
                                                                                bytes = bytes,
                                                                                fileName = track.filenameOrDefault(),
                                                                                mimeType = track.mimeTypeOrDefault()
                                                                            ).onSuccess { msg ->
                                                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                                            }.onFailure { err ->
                                                                                Toast.makeText(
                                                                                    context,
                                                                                    err.localizedMessage ?: "Failed to save audio.",
                                                                                    Toast.LENGTH_SHORT
                                                                                ).show()
                                                                            }
                                                                        }
                                                                        .onFailure { err ->
                                                                            Toast.makeText(
                                                                                context,
                                                                                err.localizedMessage ?: "Failed to download audio.",
                                                                                Toast.LENGTH_SHORT
                                                                            ).show()
                                                                        }
                                                                }
                                                            },
                                                            onRegenerate = mozartProposal?.let { prop ->
                                                                {
                                                                    viewModel.executeMozartProposal(
                                                                        anchorMessageId = message.id,
                                                                        proposal = prop
                                                                    )
                                                                }
                                                            },
                                                            onCancelJob = { viewModel.cancelMozartJob(message.id) },
                                                            onRetryJob = mozartProposal?.let { prop ->
                                                                {
                                                                    viewModel.retryMozartJob(
                                                                        anchorMessageId = message.id,
                                                                        proposal = prop
                                                                    )
                                                                }
                                                            },
                                                            onUnlockWithPin = { safetyEvt ->
                                                                viewModel.clearSafetyUnlockError()
                                                                pendingSafetyUnlockEvent = safetyEvt
                                                                pendingSafetyUnlockAction = {
                                                                    val prop = mozartProposal
                                                                    if (prop != null) {
                                                                        viewModel.retryMozartJob(
                                                                            anchorMessageId = message.id,
                                                                            proposal = prop
                                                                        )
                                                                    } else {
                                                                        viewModel.clearMozartSafetyEvent(message.id)
                                                                    }
                                                                }
                                                            },
                                                            onOpenSupportResources = {
                                                                isSupportResourcesSheetOpen = true
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Active streaming assistant item
                                if (state.isGenerating) {
                                    item(key = "generating_item") {
                                        val liveExtracted = remember(state.streamingAnswerContent) {
                                            extractAndStripCollamProposal(
                                                messageContent = state.streamingAnswerContent,
                                                stripIncompleteStreamingBlock = true
                                            )
                                        }
                                        val afterCollamStreaming = remember(state.streamingAnswerContent, liveExtracted) {
                                            liveExtracted?.cleanedDisplayText ?: stripCollamProposalBlock(
                                                messageContent = state.streamingAnswerContent,
                                                stripIncompleteStreamingBlock = true
                                            )
                                        }
                                        val liveMozartExtracted = remember(afterCollamStreaming) {
                                            extractAndStripMozartProposal(
                                                messageContent = afterCollamStreaming,
                                                stripIncompleteStreamingBlock = true
                                            )
                                        }
                                        val cleanedStreamingAnswer = remember(afterCollamStreaming, liveMozartExtracted) {
                                            liveMozartExtracted?.cleanedDisplayText ?: stripMozartProposalBlock(
                                                messageContent = afterCollamStreaming,
                                                stripIncompleteStreamingBlock = true
                                            )
                                        }
                                        val liveProposal = state.streamingCollamProposal ?: liveExtracted?.proposal
                                        val liveMozartProposal = state.streamingMozartProposal ?: liveMozartExtracted?.proposal
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            AssistantStreamingBubble(
                                                isWaitingForFirstToken = state.isWaitingForFirstToken,
                                                isReasoningActive = state.isReasoningActive,
                                                streamingReasoningContent = state.streamingReasoningContent,
                                                streamingAnswerContent = cleanedStreamingAnswer,
                                                thoughtDurationSeconds = state.streamingThoughtDurationSeconds,
                                                liveStatusMessage = state.liveStatusMessage,
                                                toolEvents = state.streamingToolEventHistory,
                                                timelineEntries = state.streamingTimelineEntries,
                                                streamingWebImages = state.streamingWebImages,
                                                onWebImageClick = { webImg ->
                                                    viewingWebImage = webImg
                                                },
                                                webImageLoader = resolvedImageLoader
                                            )
                                            liveProposal?.let { streamingProposal ->
                                                Column(
                                                    modifier = Modifier
                                                        .widthIn(max = 460.dp)
                                                        .fillMaxWidth(0.95f)
                                                ) {
                                                    CollamApprovalCard(
                                                        proposal = streamingProposal,
                                                        isBusy = true,
                                                        isChatGenerating = true,
                                                        onExecute = { _, _ -> },
                                                        onQuickTweak = { _, _ -> }
                                                    )
                                                }
                                            }
                                            liveMozartProposal?.let { streamingMozart ->
                                                Column(
                                                    modifier = Modifier
                                                        .widthIn(max = 460.dp)
                                                        .fillMaxWidth(0.95f)
                                                ) {
                                                    MozartApprovalCard(
                                                        proposal = streamingMozart,
                                                        isBusy = true,
                                                        isChatGenerating = true,
                                                        onExecute = {},
                                                        onQuickTweak = { _, _ -> }
                                                    )
                                                }
                                            }
                                        }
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

    // Unified (+) Sheet: Media attachments & Tools catalog toggles
    if (state.isAttachmentMenuOpen) {
        UnifiedPlusBottomSheet(
            toolsCatalog = state.toolsCatalog,
            enabledTools = state.enabledTools,
            onToggleTool = { toolId -> viewModel.toggleTool(toolId) },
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

    // Quick Tier & Effort Switcher Bottom Sheet
    if (state.isModelPickerOpen) {
        ModelPickerBottomSheet(
            profiles = state.allProfiles,
            selectedProfileId = state.currentProfile?.id,
            activeModelName = state.currentProfile?.selectedModel.orEmpty(),
            activeCategory = state.activeCategory,
            activeCategoryProfiles = state.activeCategoryProfiles,
            selectedReasoningMode = state.selectedReasoningMode,
            effectiveReasoningMode = state.effectiveReasoningMode,
            ronovaServerState = state.ronovaServerState,
            isRonovaServerActive = state.isRonovaServerActive,
            onSelectTier = { tier -> viewModel.switchCategory(tier) },
            onSelectReasoningMode = { mode -> viewModel.setReasoningMode(mode) },
            onSelectRonovaModel = { modelName -> viewModel.selectRonovaModel(modelName) },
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

    // Server Status & Connection Diagnostics Bottom Sheet
    if (isServerStatusOpen) {
        ServerStatusBottomSheet(
            currentProfile = state.currentProfile,
            activeCategory = state.activeCategory,
            ronovaServerState = state.ronovaServerState,
            isRonovaServerActive = state.isRonovaServerActive,
            connectionHealth = state.connectionHealth,
            isRefreshing = state.isRefreshingServerStatus,
            statusFeedback = state.serverStatusCheckMessage,
            onReconnect = { viewModel.refreshRonovaServerConnection() },
            onOpenServerSettings = {
                isServerStatusOpen = false
                onNavigateToRonovaServer()
            },
            onDismiss = { isServerStatusOpen = false }
        )
    }

    // Chat Options & Per-Chat SilverPlace Memory Bottom Sheet
    if (isChatOptionsOpen) {
        val currentConv = state.conversation
        ChatOptionsBottomSheet(
            conversationTitle = currentConv?.title ?: "Current Chat",
            initialExcludeFromMemory = state.excludeFromMemory,
            initialPinnedNote = state.pinnedChatNote,
            onSave = { exclude, note ->
                viewModel.updateChatMemorySettings(excludeFromMemory = exclude, pinnedNote = note)
            },
            onRenameChat = currentConv?.let { conv ->
                { onRenameConversation(conv) }
            },
            onDismiss = { isChatOptionsOpen = false }
        )
    }

    // Conversation Export Dialog (Markdown .md / HTML .html -> Save to Device or Share)
    exportTargetConversation?.let { targetConv ->
        ExportChatDialog(
            conversation = targetConv,
            isExporting = isExportBusy,
            errorMessage = exportErrorMessage,
            onSaveToDevice = { format ->
                coroutineScope.launch {
                    isExportBusy = true
                    exportErrorMessage = null
                    runCatching {
                        viewModel.buildExportFile(targetConv, format)
                    }.onSuccess { exported ->
                        pendingSaveExportFile = exported
                        isExportBusy = false
                        if (format == ExportFormat.MARKDOWN) {
                            saveMarkdownLauncher.launch(exported.fileName)
                        } else {
                            saveHtmlLauncher.launch(exported.fileName)
                        }
                    }.onFailure { err ->
                        isExportBusy = false
                        exportErrorMessage = err.localizedMessage ?: "Failed to prepare export."
                    }
                }
            },
            onShare = { format ->
                coroutineScope.launch {
                    isExportBusy = true
                    exportErrorMessage = null
                    runCatching {
                        val exported = viewModel.buildExportFile(targetConv, format)
                        prepareShareExportIntent(context, exported).getOrThrow()
                    }.onSuccess { chooserIntent ->
                        isExportBusy = false
                        exportTargetConversation = null
                        context.startActivity(chooserIntent)
                    }.onFailure { err ->
                        isExportBusy = false
                        exportErrorMessage = err.localizedMessage ?: "Unable to share exported conversation."
                    }
                }
            },
            onDismiss = {
                exportTargetConversation = null
                pendingSaveExportFile = null
                exportErrorMessage = null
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

    // Full-Screen Collam / Studio Image Viewer (Zoom, Download, Share, Metadata, Edit, Markup, 4x Upscale, Remove)
    viewingStudioImage?.let { studioItem ->
        CollamImageViewerDialog(
            initialItem = studioItem,
            serverBaseUrl = effectiveServerBaseUrl,
            imageLoader = resolvedImageLoader,
            upscaleJob = viewerUpscaleJob,
            onDownloadImageBytes = { img -> viewModel.downloadStudioImageBytes(img) },
            onUploadMarkupBytes = { bytes ->
                viewModel.uploadMarkupImage(bytes, fileName = "markup_${studioItem.id}.png").map { it.refId }
            },
            onSubmitEdit = { img, instruction, strength, explicitRefId, markedBytes ->
                viewModel.sendCollamEditRequest(
                    sourceImage = img,
                    instruction = instruction,
                    strength = strength,
                    explicitRefId = explicitRefId,
                    markedImageBytes = markedBytes
                )
            },
            onStartUpscale = { img, scale, targetSize ->
                viewModel.startViewerUpscale(
                    sourceImage = img,
                    scale = scale,
                    targetSize = targetSize
                ) { completed ->
                    viewingStudioImage = completed
                }
            },
            onCancelUpscale = { collamExecutionManager?.cancelViewerUpscale() },
            onDeleteImage = { img -> viewModel.deleteStudioImageFromChat(img.id) },
            onUnlockSafetyWithPin = { pin -> viewModel.unlockAdultModeDirect(pin) },
            onDismissUpscaleSafety = { collamExecutionManager?.clearViewerUpscaleSafetyEvent() },
            onDismiss = {
                collamExecutionManager?.clearViewerUpscaleState()
                viewingStudioImage = null
            }
        )
    }

    // Direct Edit Sheet triggered via Edit Result pill below a generated image
    editingCollamResult?.let { targetImg ->
        CollamEditBottomSheet(
            item = targetImg,
            hasMarkupOverlay = false,
            onSubmitEdit = { instruction, strength ->
                editingCollamResult = null
                viewModel.sendCollamEditRequest(
                    sourceImage = targetImg,
                    instruction = instruction,
                    strength = strength
                )
            },
            onDismiss = { editingCollamResult = null }
        )
    }

    pendingSafetyUnlockEvent?.let { unlockEvent ->
        val resolvedTargetMode = if (
            unlockEvent.reason.contains("nsfw", ignoreCase = true) ||
            unlockEvent.title.contains("adult", ignoreCase = true) ||
            unlockEvent.title.contains("nsfw", ignoreCase = true)
        ) {
            SafetyMode.NSFW
        } else if (state.ronovaServerState.safetyMode == SafetyMode.KIDS) {
            SafetyMode.STANDARD
        } else {
            SafetyMode.NSFW
        }
        val modeDisplayName = resolvedTargetMode.displayLabel
        SafetyPinDialog(
            mode = SafetyPinDialogMode.VERIFY_TO_SWITCH,
            title = "Unlock $modeDisplayName",
            subtitle = if (!state.ronovaServerState.hasSafetyPin) {
                "No Safety PIN is configured yet. Please set one in Settings → Safety & Protection first."
            } else {
                "Enter your 4–6 digit Safety PIN to switch to $modeDisplayName and retry your request."
            },
            confirmLabel = "Unlock",
            isSubmitting = state.isSafetyUnlocking,
            externalError = state.safetyUnlockError,
            onDismiss = {
                viewModel.clearSafetyUnlockError()
                pendingSafetyUnlockEvent = null
                pendingSafetyUnlockAction = null
            },
            onSubmitVerify = { pin ->
                val retryAction = pendingSafetyUnlockAction
                viewModel.unlockSafetyModeWithPin(
                    targetMode = resolvedTargetMode,
                    safetyPin = pin,
                    onUnlocked = {
                        pendingSafetyUnlockEvent = null
                        pendingSafetyUnlockAction = null
                        retryAction?.invoke()
                    }
                )
            }
        )
    }

    if (isSupportResourcesSheetOpen) {
        SupportResourcesBottomSheet(
            onDismiss = { isSupportResourcesSheetOpen = false }
        )
    }

    viewingWebImage?.let { webImg ->
        WebImageViewerDialog(
            image = webImg,
            imageLoader = resolvedImageLoader,
            onDismiss = { viewingWebImage = null }
        )
    }
}

/**
 * Dedicated Collapsible Thinking Box (collapsed by default with live Gemini-style step headlines
 * and optional SilverPlace live memory status).
 */
@Composable
fun ThinkingBox(
    reasoningContent: String,
    isLive: Boolean = false,
    thoughtDurationSeconds: Int? = null,
    initiallyExpanded: Boolean = false,
    liveStatusMessage: String? = null,
    toolEvents: List<RonovaToolEvent> = emptyList(),
    timelineEntries: List<RonovaTimelineEntry> = emptyList(),
    hasAnswerStarted: Boolean = !isLive,
    timelineKey: String = "default",
    modifier: Modifier = Modifier
) {
    var isExpanded by remember {
        mutableStateOf(initiallyExpanded)
    }

    val cleanStatus = liveStatusMessage?.trim()?.takeIf { it.isNotEmpty() }
    val hasReasoningText = reasoningContent.isNotBlank()
    val displayItems = remember(timelineEntries, toolEvents) {
        RonovaTimelineOrganizer.buildDisplayItems(
            timelineEntries = timelineEntries,
            fallbackToolEvents = toolEvents
        )
    }
    val hasTimelineItems = displayItems.isNotEmpty()
    val latestToolEvent = toolEvents.lastOrNull()
        ?: (displayItems.lastOrNull { it is RonovaTimelineDisplayItem.ToolCardItem } as? RonovaTimelineDisplayItem.ToolCardItem)?.latestEvent
    val isToolPending = latestToolEvent?.state?.isNonTerminal == true ||
        (isLive && !hasAnswerStarted && timelineEntries.isNotEmpty())
    val isSilverPlaceStatusActive = cleanStatus != null || isToolPending
    val extractedHeadline = remember(reasoningContent, isLive) {
        if (isLive) {
            ReasoningHeadlineExtractor.extractLatestHeadline(reasoningContent)
        } else {
            ReasoningHeadlineExtractor.extractCollapsedSummaryHeadline(reasoningContent)
        }
    }
    val collapsedHeadline = cleanStatus ?: extractedHeadline

    val label = when {
        !hasReasoningText && latestToolEvent?.state == RonovaToolState.FROZEN -> "SilverPlace Recovery"
        !hasReasoningText && latestToolEvent?.state == RonovaToolState.FAILED -> "SilverPlace Notice"
        !hasReasoningText && latestToolEvent?.state == RonovaToolState.SUCCESS -> "SilverPlace Memory"
        isSilverPlaceStatusActive && !hasReasoningText -> "SilverPlace Memory..."
        isLive -> "Thinking..."
        thoughtDurationSeconds != null && thoughtDurationSeconds > 0 -> "Thought for ${thoughtDurationSeconds}s"
        else -> "Thinking process"
    }

    val warmMutedGray = Color(0xFFA69CA3)
    val showThinkingHeader = hasReasoningText || cleanStatus != null || (timelineEntries.isEmpty() && latestToolEvent != null && isLive && !hasAnswerStarted)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))
            .testTag("thinking_box")
    ) {
        if (showThinkingHeader) {
            // Borderless Header Row (always >= 48.dp touch target)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = hasReasoningText) { isExpanded = !isExpanded }
                    .padding(horizontal = 2.dp, vertical = 6.dp)
                    .testTag("thinking_box_header"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if ((isSilverPlaceStatusActive || latestToolEvent != null) && !hasReasoningText) {
                            Icons.Default.AutoAwesome
                        } else {
                            Icons.Default.Psychology
                        },
                        contentDescription = null,
                        tint = when {
                            latestToolEvent?.state == RonovaToolState.FROZEN && !hasReasoningText -> StatusWarningOrange
                            latestToolEvent?.state == RonovaToolState.FAILED && !hasReasoningText -> StatusErrorCrimson
                            isSilverPlaceStatusActive -> HorizonFlare
                            isLive -> PaleSilverIvory.copy(alpha = 0.85f)
                            else -> warmMutedGray
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    latestToolEvent?.state == RonovaToolState.FROZEN && !hasReasoningText -> StatusWarningOrange
                                    latestToolEvent?.state == RonovaToolState.FAILED && !hasReasoningText -> StatusErrorCrimson
                                    isSilverPlaceStatusActive && !hasReasoningText -> HorizonFlare
                                    isLive -> PaleSilverIvory.copy(alpha = 0.88f)
                                    else -> warmMutedGray
                                },
                                fontWeight = FontWeight.SemiBold
                            )
                            if (isLive || isSilverPlaceStatusActive) {
                                RonovaLoadingIndicator(
                                    size = 16.dp,
                                    modifier = Modifier.padding(start = 2.dp)
                                )
                            }
                        }

                        if (!isExpanded && !collapsedHeadline.isNullOrBlank()) {
                            AnimatedContent(
                                targetState = collapsedHeadline to (cleanStatus != null),
                                transitionSpec = {
                                    fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140))
                                },
                                label = "thinking_step_headline"
                            ) { (headline, isSilverPlace) ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    if (isSilverPlace) {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = HorizonFlare,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                    Text(
                                        text = headline,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            textDirection = TextDirection.Content
                                        ),
                                        fontSize = 11.5.sp,
                                        color = if (isSilverPlace) PaleSilverIvory.copy(alpha = 0.88f) else PaleSilverIvory.copy(alpha = 0.72f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("thinking_step_headline")
                                    )
                                }
                            }
                        }
                    }
                }

                if (hasReasoningText) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse" else "Expand",
                        tint = warmMutedGray,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Hybrid Claude-style Live Interleaved Timeline + Auto-Collapse Drawer
        if (hasTimelineItems) {
            ProcessTimelineDrawer(
                displayItems = displayItems,
                isLive = isLive,
                hasAnswerStarted = hasAnswerStarted,
                hasStepNotes = displayItems.any { it is RonovaTimelineDisplayItem.StepNoteItem },
                timelineKey = timelineKey,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
            )
        }

        // Borderless Expanded Reasoning Content with subtle vertical accent bar
        AnimatedVisibility(
            visible = isExpanded && hasReasoningText,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(start = 8.dp, end = 4.dp, bottom = 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(1.dp))
                        .background(RonovaCrimson.copy(alpha = 0.55f))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = reasoningContent,
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                    color = PaleSilverIvory.copy(alpha = 0.74f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ProcessTimelineDrawer(
    displayItems: List<RonovaTimelineDisplayItem>,
    isLive: Boolean,
    hasAnswerStarted: Boolean,
    hasStepNotes: Boolean,
    timelineKey: String,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    var userToggleOverride by rememberSaveable(timelineKey) { mutableStateOf<Boolean?>(null) }
    var prevHasAnswerStarted by remember(timelineKey) { mutableStateOf(hasAnswerStarted) }
    LaunchedEffect(hasAnswerStarted) {
        if (!prevHasAnswerStarted && hasAnswerStarted) {
            userToggleOverride = null
        }
        prevHasAnswerStarted = hasAnswerStarted
    }

    val isLiveWorkingPhase = isLive && !hasAnswerStarted
    val defaultExpanded = isLiveWorkingPhase
    val isTimelineExpanded = userToggleOverride ?: defaultExpanded
    val showCompactDrawerChrome = !isLiveWorkingPhase || hasStepNotes || displayItems.size > 1

    val stepCount = remember(displayItems) {
        RonovaTimelineOrganizer.countLogicalSteps(displayItems).coerceAtLeast(1)
    }
    val hasIssue = remember(displayItems) {
        displayItems.any { item ->
            item is RonovaTimelineDisplayItem.ToolCardItem &&
                (item.latestEvent.state == RonovaToolState.FAILED || item.latestEvent.state == RonovaToolState.FROZEN)
        }
    }
    val stepsCompletedLabel = remember(stepCount, strings) {
        if (stepCount == 1) {
            strings.timelineStepCompletedOne
        } else {
            String.format(java.util.Locale.getDefault(), strings.timelineStepsCompletedFormat, stepCount)
        }
    }
    val headerSummaryText = when {
        isLiveWorkingPhase -> "${strings.timelineWorkingLabel} · $stepCount"
        isTimelineExpanded -> "$stepsCompletedLabel · ${strings.timelineTapToCollapse}"
        else -> "$stepsCompletedLabel · ${strings.timelineTapToView}"
    }

    val lastToolCardIndex = remember(displayItems) {
        displayItems.indexOfLast { it is RonovaTimelineDisplayItem.ToolCardItem }
    }

    if (!showCompactDrawerChrome && displayItems.size == 1) {
        val singleTool = displayItems.firstOrNull() as? RonovaTimelineDisplayItem.ToolCardItem
        if (singleTool != null) {
            RonovaToolStatusStrip(
                event = singleTool.latestEvent,
                priorEvents = singleTool.historyForCard,
                attachLegacyTestTags = true,
                modifier = modifier.padding(start = 2.dp, end = 2.dp, bottom = 6.dp)
            )
            return
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = SmokedCrimsonSlate.copy(alpha = 0.85f),
        border = BorderStroke(
            width = 0.8.dp,
            color = if (isLiveWorkingPhase) RonovaCrimson.copy(alpha = 0.48f) else CrimsonBorderSubtle
        ),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))
            .testTag("process_timeline_drawer")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { userToggleOverride = !isTimelineExpanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("timeline_drawer_header"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isLiveWorkingPhase) {
                    RonovaLoadingIndicator(size = 16.dp)
                } else {
                    Icon(
                        imageVector = if (hasIssue) Icons.Default.Warning else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = if (hasIssue) StatusWarningOrange else StatusSuccessEmerald,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = headerSummaryText,
                    style = MaterialTheme.typography.labelMedium.copy(
                        textDirection = TextDirection.Content
                    ),
                    color = if (isLiveWorkingPhase) PaleSilverIvory else PaleSilverIvory.copy(alpha = 0.88f),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("timeline_drawer_summary")
                )
                Icon(
                    imageVector = if (isTimelineExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (isTimelineExpanded) strings.timelineTapToCollapse else strings.timelineTapToView,
                    tint = MutedAsh,
                    modifier = Modifier.size(18.dp)
                )
            }

            AnimatedVisibility(
                visible = isTimelineExpanded,
                enter = expandVertically(animationSpec = tween(220, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                exit = shrinkVertically(animationSpec = tween(200, easing = FastOutSlowInEasing)) + fadeOut(tween(150))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                        .testTag("timeline_drawer_content"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(
                        color = CrimsonBorderSubtle.copy(alpha = 0.5f),
                        thickness = 0.5.dp,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    displayItems.forEachIndexed { index, item ->
                        val isLastItem = index == displayItems.lastIndex
                        when (item) {
                            is RonovaTimelineDisplayItem.StepNoteItem -> {
                                StepNoteTimelineRow(
                                    note = item.note,
                                    isActiveStep = isLiveWorkingPhase && isLastItem,
                                    showConnectorBelow = !isLastItem,
                                    modifier = Modifier.testTag("timeline_step_note_$index")
                                )
                            }
                            is RonovaTimelineDisplayItem.ToolCardItem -> {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = ElevatedCrimsonSlate.copy(alpha = 0.72f),
                                    border = BorderStroke(0.6.dp, CrimsonBorderSubtle.copy(alpha = 0.7f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("timeline_tool_card_$index")
                                ) {
                                    RonovaToolStatusStrip(
                                        event = item.latestEvent,
                                        priorEvents = item.historyForCard,
                                        attachLegacyTestTags = (index == lastToolCardIndex),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepNoteTimelineRow(
    note: RonovaStepNote,
    isActiveStep: Boolean,
    showConnectorBelow: Boolean,
    modifier: Modifier = Modifier
) {
    val dotColor = if (isActiveStep) HorizonFlare else RonovaCrimson.copy(alpha = 0.85f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier
                .width(14.dp)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(5.dp))
            Box(
                modifier = Modifier
                    .size(if (isActiveStep) 8.dp else 7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            if (showConnectorBelow) {
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .weight(1f)
                        .padding(top = 3.dp)
                        .background(CrimsonBorderSubtle.copy(alpha = 0.75f))
                )
            }
        }
        Text(
            text = note.text,
            style = MaterialTheme.typography.bodySmall.copy(
                textDirection = TextDirection.Content
            ),
            color = if (isActiveStep) PaleSilverIvory else PaleSilverIvory.copy(alpha = 0.88f),
            lineHeight = 18.sp,
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (showConnectorBelow) 4.dp else 0.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RonovaToolStatusStrip(
    event: RonovaToolEvent,
    priorEvents: List<RonovaToolEvent>,
    attachLegacyTestTags: Boolean = true,
    modifier: Modifier = Modifier
) {
    val hadPriorFailureOrFreeze = remember(priorEvents) {
        priorEvents.dropLast(1).any {
            it.state == RonovaToolState.FAILED || it.state == RonovaToolState.FROZEN
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "ronova_tool_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ronova_tool_pulse_alpha"
    )

    val accentColor = when (event.state) {
        RonovaToolState.RUNNING -> HorizonFlare
        RonovaToolState.ESCALATED -> HorizonFlare
        RonovaToolState.SUCCESS -> StatusSuccessEmerald
        RonovaToolState.FAILED -> StatusWarningOrange
        RonovaToolState.FROZEN -> StatusWarningOrange
    }

    val summaryLine = remember(event) { event.formatSummaryLine() }
    val detailMeta = remember(event) { event.formatDetailMeta() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 4.dp)
            .let { base -> if (attachLegacyTestTags) base.testTag("ronova_tool_status_row") else base },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .let { base -> if (attachLegacyTestTags) base.testTag("ronova_tool_state_${event.state.code}") else base },
            contentAlignment = Alignment.Center
        ) {
            when (event.state) {
                RonovaToolState.RUNNING,
                RonovaToolState.ESCALATED -> {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = pulseAlpha))
                    )
                }
                RonovaToolState.SUCCESS -> {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Tool succeeded",
                        tint = accentColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
                RonovaToolState.FAILED -> {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Tool warning",
                        tint = accentColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
                RonovaToolState.FROZEN -> {
                    Icon(
                        imageVector = Icons.Default.AcUnit,
                        contentDescription = "Archiver freeze recovery",
                        tint = accentColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val toolBadgeLabel = remember(event.tool) { event.displayToolName() }
                Text(
                    text = toolBadgeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    color = MutedAsh,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .clip(RoundedCornerShape(4.dp))
                        .background(ElevatedCrimsonSlate)
                        .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                        .let { base -> if (attachLegacyTestTags) base.testTag("ronova_tool_name_badge") else base }
                )
                Text(
                    text = summaryLine,
                    style = MaterialTheme.typography.labelSmall.copy(
                        textDirection = TextDirection.Content
                    ),
                    color = PaleSilverIvory.copy(alpha = 0.88f),
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .let { base -> if (attachLegacyTestTags) base.testTag("ronova_tool_status_label") else base }
                )
                if (hadPriorFailureOrFreeze && (event.state == RonovaToolState.RUNNING || event.state == RonovaToolState.SUCCESS)) {
                    Text(
                        text = if (event.state == RonovaToolState.SUCCESS) "Recovered" else "Fallback",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = HorizonFlare,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(RoundedCornerShape(4.dp))
                            .background(RonovaCrimson.copy(alpha = 0.16f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                            .let { base -> if (attachLegacyTestTags) base.testTag("ronova_tool_fallback_badge") else base }
                    )
                }
            }

            if (!detailMeta.isNullOrBlank()) {
                Text(
                    text = detailMeta,
                    style = MaterialTheme.typography.bodySmall.copy(
                        textDirection = TextDirection.Content
                    ),
                    fontSize = 10.5.sp,
                    color = MutedAsh,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.let { base ->
                        if (attachLegacyTestTags) base.testTag("ronova_tool_status_detail") else base
                    }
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
                            containerColor = if (isUser) RonovaCrimson.copy(alpha = 0.14f) else SubtleTonalFill
                        ),
                        border = null,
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
    displayContentOverride: String? = null,
    isLatestUserMessage: Boolean = false,
    isLatestAssistantMessage: Boolean = false,
    isGenerating: Boolean = false,
    suppressFailedRetryBanner: Boolean = false,
    toolEvents: List<RonovaToolEvent> = emptyList(),
    timelineEntries: List<RonovaTimelineEntry> = emptyList(),
    performanceMetrics: MessagePerformanceMetrics? = null,
    fallbackModelName: String? = null,
    ttsPlaybackState: AudioPlaybackState = AudioPlaybackState(),
    onToggleSpeakMessage: ((String, String) -> Unit)? = null,
    onCopyMessage: ((Message) -> Unit)? = null,
    onEditMessage: ((Message) -> Unit)? = null,
    onSelectAnswerVersion: ((String, Int) -> Unit)? = null,
    onRegenerateAnswer: ((String) -> Unit)? = null,
    onRetryMessage: ((String) -> Unit)? = null,
    onAttachmentClick: ((Attachment) -> Unit)? = null,
    onAttachmentOpenWithAnotherApp: ((Attachment) -> Unit)? = null,
    loadImageBytes: (suspend (String) -> ByteArray?)? = null,
    webImages: List<WebImageResult> = emptyList(),
    onWebImageClick: ((WebImageResult) -> Unit)? = null,
    webImageLoader: ImageLoader? = null
) {
    val isUser = message.role == "user"
    val effectiveContent = displayContentOverride ?: message.content
    val isCompletedAssistant = !isUser &&
        message.generationStatus == MessageGenerationStatus.COMPLETED &&
        (effectiveContent.isNotEmpty() || message.content.isNotEmpty() || !message.reasoningContent.isNullOrBlank())
    val activeAnswer = if (!isUser) {
        message.effectiveAnswerHistory.getOrNull(message.clampedActiveAnswerIndex)
    } else {
        null
    }
    val resolvedModelLabel = if (isCompletedAssistant) {
        performanceMetrics?.modelName?.takeIf { it.isNotBlank() }
            ?: activeAnswer?.modelName?.takeIf { it.isNotBlank() }
            ?: message.modelName?.takeIf { it.isNotBlank() }
            ?: fallbackModelName?.takeIf { it.isNotBlank() }
    } else {
        null
    }
    val elapsedDurationText = if (isCompletedAssistant) {
        PerformanceMetricsCalculator.formatElapsedSeconds(performanceMetrics?.totalDurationMs)
    } else {
        null
    }
    val tokensPerSecondText = if (isCompletedAssistant) {
        PerformanceMetricsCalculator.formatTokensPerSecond(performanceMetrics?.tokensPerSecond)
    } else {
        null
    }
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
            if (isCompletedAssistant && (resolvedModelLabel != null || elapsedDurationText != null)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp)
                        .testTag("assistant_message_header_${message.id}")
                ) {
                    if (resolvedModelLabel != null) {
                        Text(
                            text = resolvedModelLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                textDirection = TextDirection.Content
                            ),
                            color = PerformanceMetricGray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .testTag("assistant_message_model_${message.id}")
                        )
                    }
                    if (elapsedDurationText != null) {
                        if (resolvedModelLabel != null) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = PerformanceMetricGray.copy(alpha = 0.7f),
                                maxLines = 1
                            )
                        }
                        Text(
                            text = elapsedDurationText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                textDirection = TextDirection.Ltr
                            ),
                            color = PerformanceMetricGray,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("assistant_message_duration_${message.id}")
                        )
                    }
                }
            }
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

            // 1. Thinking Box & Process Timeline: rendered for assistant messages when reasoningContent, toolEvents, or timelineEntries are present
            if (!isUser && (!message.reasoningContent.isNullOrBlank() || toolEvents.isNotEmpty() || timelineEntries.isNotEmpty())) {
                ThinkingBox(
                    reasoningContent = message.reasoningContent.orEmpty(),
                    isLive = false,
                    thoughtDurationSeconds = message.thoughtDurationSeconds,
                    initiallyExpanded = false,
                    toolEvents = toolEvents,
                    timelineEntries = timelineEntries,
                    hasAnswerStarted = true,
                    timelineKey = message.id
                )
            }

            // 2. Main Message Bubble: supports RTL, LaTeX formatting, collapsible long user messages, and long-press actions
            if (effectiveContent.isNotEmpty()) {
                val parsedBlocks = remember(effectiveContent) {
                    MessageParser.parse(effectiveContent)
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

                    if (isUser) {
                        Card(
                            shape = RoundedCornerShape(
                                topStart = 16.dp,
                                topEnd = 16.dp,
                                bottomStart = 16.dp,
                                bottomEnd = 4.dp
                            ),
                            colors = CardDefaults.cardColors(
                                containerColor = ElevatedCrimsonSlate
                            ),
                            border = BorderStroke(
                                width = 0.75.dp,
                                color = CrimsonBorderSubtle
                            ),
                            modifier = bubbleModifier
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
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
                                        messageKey = "${message.id}_user_${message.activeQuestionVersionId ?: 0}",
                                        imageLoader = webImageLoader,
                                        onImageClick = { img ->
                                            onWebImageClick?.invoke(
                                                WebImageResult(
                                                    title = img.caption ?: "Image",
                                                    imageUrl = img.url,
                                                    thumbnailUrl = img.url,
                                                    sourceUrl = img.url
                                                )
                                            )
                                        },
                                        modifier = Modifier.testTag("user_message_expanded_content_${message.id}")
                                    )
                                }

                                if (isCollapsible) {
                                    val chatStrings = LocalAppStrings.current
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
                                                contentDescription = if (isExpanded) chatStrings.showLess else chatStrings.showMore,
                                                tint = HorizonFlare,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = if (isExpanded) chatStrings.showLess else chatStrings.showMore,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = HorizonFlare
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = bubbleModifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp, vertical = 2.dp)
                        ) {
                            MessageRenderer(
                                blocks = parsedBlocks,
                                messageKey = "${message.id}_${message.clampedActiveAnswerIndex}",
                                imageLoader = webImageLoader,
                                onImageClick = { img ->
                                    onWebImageClick?.invoke(
                                        WebImageResult(
                                            title = img.caption ?: "Image",
                                            imageUrl = img.url,
                                            thumbnailUrl = img.url,
                                            sourceUrl = img.url
                                        )
                                    )
                                }
                            )
                        }
                    }

                    // User Message Long-Press Context Menu: Copy (all user messages) + Edit (ONLY latest user message)
                    if (isUser) {
                        val chatStrings = LocalAppStrings.current
                        DropdownMenu(
                            expanded = showUserActionMenu,
                            onDismissRequest = { showUserActionMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(chatStrings.copy) },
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

            if (!isUser && webImages.isNotEmpty()) {
                WebImagesCarousel(
                    images = webImages,
                    onImageClick = { img -> onWebImageClick?.invoke(img) },
                    imageLoader = webImageLoader,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            // User Message Failed / Cancelled Status & Retry Action (for latest user message)
            if (!suppressFailedRetryBanner &&
                isUser &&
                isLatestUserMessage &&
                !isGenerating &&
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

            // 3. Persistent Assistant Action Footer (Copy, Answer History Controls ‹ 2 / 3 ›, Regenerate, & Generation Speed t/s)
            if (!isUser) {
                val answerHistory = message.effectiveAnswerHistory
                val totalAnswers = answerHistory.size
                val currentIdx = message.clampedActiveAnswerIndex
                val showHistoryControls = totalAnswers > 1 || (isLatestAssistantMessage && onRegenerateAnswer != null)
                val showCopyAction = isCompletedAssistant && effectiveContent.isNotBlank()

                if (showCopyAction || showHistoryControls || tokensPerSecondText != null) {
                    val canGoPrev = currentIdx > 0 && !isGenerating
                    val canGoNext = currentIdx < totalAnswers - 1 && !isGenerating

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp)
                            .testTag("assistant_message_footer_${message.id}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            if (showCopyAction) {
                                var justCopied by remember(message.id) { mutableStateOf(false) }
                                LaunchedEffect(justCopied) {
                                    if (justCopied) {
                                        kotlinx.coroutines.delay(1500L)
                                        justCopied = false
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        val textToCopy = effectiveContent.ifBlank { message.content }
                                        try {
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            clipboard?.setPrimaryClip(ClipData.newPlainText("Ronova AI Response", textToCopy))
                                        } catch (_: Exception) {}
                                        justCopied = true
                                        onCopyMessage?.invoke(message)
                                    },
                                    modifier = Modifier.testTag("copy_assistant_message_button_${message.id}")
                                ) {
                                    Icon(
                                        imageVector = if (justCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                                        contentDescription = if (justCopied) "Copied response" else "Copy response",
                                        tint = if (justCopied) HorizonFlare else MutedAsh,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                if (onToggleSpeakMessage != null) {
                                    val ttsKey = "msg:${message.id}"
                                    val isTtsLoading = ttsPlaybackState.activeKey == ttsKey && ttsPlaybackState.isLoading
                                    val isTtsPlaying = ttsPlaybackState.activeKey == ttsKey && ttsPlaybackState.isPlaying
                                    IconButton(
                                        onClick = {
                                            onToggleSpeakMessage(
                                                message.id,
                                                effectiveContent.ifBlank { message.content }
                                            )
                                        },
                                        modifier = Modifier.testTag("tts_message_button_${message.id}")
                                    ) {
                                        when {
                                            isTtsLoading -> CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                color = HorizonFlare,
                                                strokeWidth = 1.8.dp
                                            )
                                            isTtsPlaying -> Icon(
                                                imageVector = Icons.Default.Stop,
                                                contentDescription = "Stop reading aloud",
                                                tint = HorizonFlare,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            else -> Icon(
                                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                                contentDescription = "Read response aloud",
                                                tint = MutedAsh,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            if (showHistoryControls) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.testTag("answer_history_controls_${message.id}")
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

                        if (tokensPerSecondText != null) {
                            Text(
                                text = tokensPerSecondText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    textDirection = TextDirection.Ltr
                                ),
                                color = PerformanceMetricGray,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .padding(start = 8.dp, end = 2.dp)
                                    .testTag("assistant_message_tps_${message.id}")
                            )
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
    thoughtDurationSeconds: Int?,
    liveStatusMessage: String? = null,
    toolEvents: List<RonovaToolEvent> = emptyList(),
    timelineEntries: List<RonovaTimelineEntry> = emptyList(),
    streamingWebImages: List<WebImageResult> = emptyList(),
    onWebImageClick: ((WebImageResult) -> Unit)? = null,
    webImageLoader: ImageLoader? = null
) {
    val hasLiveStatus = !liveStatusMessage.isNullOrBlank()
    val hasToolEvents = toolEvents.isNotEmpty()
    val hasTimelineEntries = timelineEntries.isNotEmpty()
    val isToolPending = toolEvents.lastOrNull()?.state?.isNonTerminal == true ||
        (hasTimelineEntries && streamingAnswerContent.isBlank())
    val hasAnswerStarted = streamingAnswerContent.isNotBlank()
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
            // Initial gap spinner before any token, SilverPlace status, step note, or ronova_tool event arrives
            if (isWaitingForFirstToken && streamingReasoningContent.isBlank() && !hasLiveStatus && !hasToolEvents && !hasTimelineEntries) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 6.dp)
                ) {
                    RonovaLoadingIndicator(size = 24.dp)
                    Text(
                        text = "Thinking...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedAsh
                    )
                }
            }

            // Subtle inline compacting / handoff status pill (never interrupts streamed answer)
            if (liveStatusMessage?.contains("Compacting", ignoreCase = true) == true) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SmokedCrimsonSlate,
                    border = BorderStroke(0.5.dp, HorizonFlare.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("streaming_compacting_badge")
                ) {
                    Text(
                        text = liveStatusMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = HorizonFlare,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // Dedicated live Thinking Box & Hybrid Process Timeline Drawer
            if ((streamingReasoningContent.isNotBlank() || hasLiveStatus || hasToolEvents || hasTimelineEntries) &&
                liveStatusMessage?.contains("Compacting", ignoreCase = true) != true
            ) {
                ThinkingBox(
                    reasoningContent = streamingReasoningContent,
                    isLive = isReasoningActive || hasLiveStatus || isToolPending || !hasAnswerStarted,
                    thoughtDurationSeconds = thoughtDurationSeconds,
                    initiallyExpanded = false,
                    liveStatusMessage = liveStatusMessage,
                    toolEvents = toolEvents,
                    timelineEntries = timelineEntries,
                    hasAnswerStarted = hasAnswerStarted,
                    timelineKey = "streaming_active"
                )
            }

            // Borderless main streaming answer directly on the obsidian canvas
            if (streamingAnswerContent.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 2.dp)
                        .testTag("assistant_streaming_bubble")
                ) {
                    val parsedBlocks = remember(streamingAnswerContent) {
                        MessageParser.parse(streamingAnswerContent)
                    }
                    MessageRenderer(
                        blocks = parsedBlocks,
                        messageKey = "streaming_active",
                        imageLoader = webImageLoader,
                        onImageClick = { img ->
                            onWebImageClick?.invoke(
                                WebImageResult(
                                    title = img.caption ?: "Image",
                                    imageUrl = img.url,
                                    thumbnailUrl = img.url,
                                    sourceUrl = img.url
                                )
                            )
                        }
                    )
                }
            }

            if (streamingWebImages.isNotEmpty()) {
                WebImagesCarousel(
                    images = streamingWebImages,
                    onImageClick = { img -> onWebImageClick?.invoke(img) },
                    imageLoader = webImageLoader,
                    modifier = Modifier.padding(top = 2.dp)
                )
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
internal fun ChatInputBar(
    inputText: String,
    attachments: List<Attachment>,
    pasteNotice: String?,
    isEditingMessage: Boolean = false,
    onCancelEdit: () -> Unit = {},
    onInputChanged: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onAttachClick: () -> Unit,
    isSttRecording: Boolean = false,
    isSttTranscribing: Boolean = false,
    sttElapsedSeconds: Float = 0f,
    onSttMicClick: () -> Unit = {},
    onCancelSttRecording: () -> Unit = {},
    onOpenRoLiVa: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit,
    onAttachmentClick: (Attachment) -> Unit = {},
    onAttachmentOpenWithAnotherApp: (Attachment) -> Unit = {},
    onDismissPasteNotice: () -> Unit,
    isGenerating: Boolean,
    currentProfile: EndpointProfile? = null,
    activeCategory: String = ProfileCategory.ASTRA,
    ronovaServerState: RonovaServerState = RonovaServerState(),
    isRonovaServerActive: Boolean = false,
    selectedReasoningMode: ReasoningMode = ReasoningMode.AUTO,
    effectiveReasoningMode: ReasoningMode = ReasoningMode.HIGH,
    onOpenModelPicker: () -> Unit = {},
    enabledToolsCount: Int = 0,
    visionStatus: VisionStatusResponse = VisionStatusResponse(),
    isTogglingVision: Boolean = false,
    onToggleVision: () -> Unit = {},
    loadImageBytes: (suspend (String) -> ByteArray?)? = null,
    uploadedRefIdsByAttachmentId: Map<String, String> = emptyMap(),
    modifier: Modifier = Modifier
) {
    var isComposerExpanded by remember { mutableStateOf(false) }
    var isComposerFocused by remember { mutableStateOf(false) }
    val logicalLines = remember(inputText) { inputText.count { it == '\n' } + 1 }
    val isLongDraft = logicalLines > 4 || inputText.length > 200

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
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
                        .background(RonovaCrimson.copy(alpha = 0.14f))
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

            // Crimson STT Voice Recording / Transcribing Indicator
            AnimatedVisibility(
                visible = isSttRecording || isSttTranscribing,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SmokedCrimsonSlate)
                        .border(1.dp, RonovaCrimson, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .testTag("stt_recording_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (isSttTranscribing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                color = HorizonFlare,
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = "Transcribing speech...",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = PaleSilverIvory
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(RonovaCrimson)
                            )
                            Text(
                                text = String.format(java.util.Locale.US, "Listening... %.1fs (tap mic to insert)", sttElapsedSeconds),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = PaleSilverIvory
                            )
                        }
                    }
                    IconButton(
                        onClick = onCancelSttRecording,
                        modifier = Modifier.testTag("cancel_stt_recording_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel voice recording",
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
                            .background(SubtleTonalFill)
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
                            serverRefId = att.serverRefId ?: uploadedRefIdsByAttachmentId[att.id],
                            onRemove = { onRemoveAttachment(att.id) },
                            onClick = { onAttachmentClick(att) },
                            onOpenWithAnotherApp = { onAttachmentOpenWithAnotherApp(att) },
                            loadImageBytes = loadImageBytes
                        )
                    }
                }
            }

            // Floating 2-Row Rounded Pill Composer (Matte Dark + 1.dp crimson border when focused)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                border = BorderStroke(
                    width = if (isComposerFocused) 1.dp else 0.75.dp,
                    color = if (isComposerFocused) RonovaCrimson else CrimsonBorderSubtle
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    // Row 1: Full-width TextField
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
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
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

                    // Row 2: Action Toolbar (+ Attach, Think On/Off Toggle, Mic, Send/Stop)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Left: (+) Unified Media & Tools Button (48.dp touch target)
                        IconButton(
                            onClick = onAttachClick,
                            enabled = !isGenerating,
                            modifier = Modifier.testTag("attach_file_button")
                        ) {
                            Box(
                                modifier = Modifier.size(26.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "Attach Media or Configure Tools",
                                    tint = if (isGenerating) MutedAsh.copy(alpha = 0.4f) else PaleSilverIvory,
                                    modifier = Modifier.size(22.dp)
                                )
                                if (enabledToolsCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(RonovaCrimson)
                                            .testTag("plus_tools_active_dot")
                                    )
                                }
                            }
                        }

                        // Compact borderless Tier + Effort Switcher Pill + Vision Eye Toggle (48.dp touch targets)
                        val tierPillLabel = resolveActiveTierLabel(
                            currentProfile = currentProfile,
                            activeCategory = activeCategory,
                            ronovaServerState = ronovaServerState,
                            isRonovaServerActive = isRonovaServerActive
                        )
                        val reasoningLevelLabel = if (selectedReasoningMode == ReasoningMode.AUTO) {
                            effectiveReasoningMode.chipLabel
                        } else {
                            selectedReasoningMode.chipLabel
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .heightIn(min = 48.dp)
                                    .clickable(enabled = !isGenerating) {
                                        onOpenModelPicker()
                                    }
                                    .padding(horizontal = 2.dp)
                                    .testTag("composer_model_switcher_pill"),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(ElevatedCrimsonSlate.copy(alpha = 0.65f))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "$tierPillLabel • $reasoningLevelLabel",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = PaleSilverIvory.copy(alpha = 0.86f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowDown,
                                        contentDescription = "Tier and effort: $tierPillLabel, $reasoningLevelLabel",
                                        tint = MutedAsh,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = onToggleVision,
                                enabled = !isGenerating && !isTogglingVision,
                                modifier = Modifier.testTag("vision_eye_toggle_button")
                            ) {
                                when {
                                    isTogglingVision -> CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = HorizonFlare,
                                        strokeWidth = 2.dp
                                    )
                                    !visionStatus.available -> Icon(
                                        imageVector = Icons.Outlined.Visibility,
                                        contentDescription = "Vision (mmproj) not available for this model",
                                        tint = MutedAsh.copy(alpha = 0.35f),
                                        modifier = Modifier.size(20.dp)
                                    )
                                    visionStatus.enabled -> Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(RonovaCrimson.copy(alpha = 0.18f))
                                            .border(1.dp, RonovaCrimson, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Visibility,
                                            contentDescription = "Vision (mmproj) enabled",
                                            tint = HorizonFlare,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    else -> Icon(
                                        imageVector = Icons.Outlined.Visibility,
                                        contentDescription = "Vision (mmproj) disabled",
                                        tint = MutedAsh,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }

                        // Right: Speech-to-Text Microphone & RoLiVa Live Voice buttons
                        IconButton(
                            onClick = onSttMicClick,
                            enabled = !isGenerating && !isSttTranscribing,
                            modifier = Modifier.testTag("voice_input_placeholder_button")
                        ) {
                            when {
                                isSttTranscribing -> CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = HorizonFlare,
                                    strokeWidth = 2.dp
                                )
                                isSttRecording -> Icon(
                                    imageVector = Icons.Default.Stop,
                                    contentDescription = "Stop recording and transcribe",
                                    tint = HorizonFlare,
                                    modifier = Modifier.size(20.dp)
                                )
                                else -> Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = "Dictate message with microphone",
                                    tint = MutedAsh,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = onOpenRoLiVa,
                            enabled = !isGenerating && !isSttTranscribing,
                            modifier = Modifier.testTag("roliva_launch_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = "Launch RoLiVa Live Voice",
                                tint = HorizonFlare,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // Far Right: Crisp Matte/Crimson Send / Stop Button (48.dp touch target)
                        if (isGenerating) {
                            FilledIconButton(
                                onClick = onCancel,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = ElevatedCrimsonSlate,
                                    contentColor = HorizonFlare
                                ),
                                modifier = Modifier
                                    .size(48.dp)
                                    .padding(3.dp)
                                    .border(1.dp, RonovaCrimson, CircleShape)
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
                                    containerColor = ElevatedCrimsonSlate,
                                    disabledContainerColor = ElevatedCrimsonSlate.copy(alpha = 0.65f),
                                    contentColor = PaleSilverIvory,
                                    disabledContentColor = MutedAsh
                                ),
                                modifier = Modifier
                                    .size(48.dp)
                                    .padding(3.dp)
                                    .border(
                                        width = 1.dp,
                                        color = if (canSend) RonovaCrimson else CrimsonBorderSubtle,
                                        shape = CircleShape
                                    )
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AttachmentPreviewChip(
    attachment: Attachment,
    serverRefId: String? = attachment.serverRefId,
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
            colors = CardDefaults.cardColors(containerColor = SubtleTonalFill),
            border = null,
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
                    val sizeOrLines = if (attachment.lineCount != null) {
                        "${attachment.lineCount} lines"
                    } else {
                        "${(attachment.sizeBytes / 1024).coerceAtLeast(1)} KB"
                    }
                    val meta = if (!serverRefId.isNullOrBlank()) "$sizeOrLines • $serverRefId" else sizeOrLines
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 9.sp,
                        color = if (!serverRefId.isNullOrBlank()) HorizonFlare else MutedAsh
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

