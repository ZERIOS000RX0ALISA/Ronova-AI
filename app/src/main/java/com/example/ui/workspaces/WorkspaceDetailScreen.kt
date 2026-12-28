package com.example.ui.workspaces

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AppDatabase
import com.example.data.model.Conversation
import com.example.data.model.Workspace
import com.example.domain.workspaces.SourceIndexStatus
import com.example.domain.workspaces.WorkspaceMetadata
import com.example.domain.workspaces.WorkspaceSourceItem
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.GazeGold
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.StatusWarningOrange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class WorkspaceDetailTab {
    CHATS,
    SOURCES
}

@Composable
fun WorkspaceDetailScreen(
    workspace: Workspace,
    metadata: WorkspaceMetadata?,
    conversations: List<Conversation>,
    conversationPreviews: Map<String, String>,
    pinnedConversationIds: Set<String>,
    sources: List<WorkspaceSourceItem>,
    isUploadingSource: Boolean = false,
    errorMessage: String? = null,
    onBack: () -> Unit,
    onSelectConversation: (Conversation) -> Unit,
    onNewChatInWorkspace: () -> Unit,
    onTogglePinConversation: (String) -> Unit,
    onRenameConversation: (Conversation) -> Unit,
    onDeleteConversation: (Conversation) -> Unit,
    onSaveSystemPrompt: (String) -> Unit,
    onToggleStrictIsolation: (Boolean) -> Unit,
    onEditWorkspace: () -> Unit,
    onDeleteWorkspace: () -> Unit,
    onUploadSource: (filename: String, mimeType: String, bytes: ByteArray) -> Unit,
    onDeleteSource: (String) -> Unit,
    onClearError: () -> Unit = {},
    onMicClick: () -> Unit = {},
    onVoiceClick: () -> Unit = {}
) {
    var selectedTab by remember { mutableStateOf(WorkspaceDetailTab.CHATS) }
    var isTopMenuOpen by remember { mutableStateOf(false) }
    var isInstructionsDialogOpen by remember { mutableStateOf(false) }
    var draftPrompt by remember(metadata?.systemPrompt) {
        mutableStateOf(metadata?.systemPrompt.orEmpty())
    }
    var isPinnedExpanded by remember { mutableStateOf(true) }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val strictIsolation = metadata?.strictMemoryIsolation ?: true

    val sourcePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            coroutineScope.launch {
                val payload = readDocumentPayload(context, uri)
                if (payload != null) {
                    onUploadSource(payload.filename, payload.mimeType, payload.bytes)
                }
            }
        }
    }

    BackHandler(enabled = !isInstructionsDialogOpen) {
        onBack()
    }

    val sortedConversations = remember(conversations) {
        conversations.sortedByDescending { it.updatedAt }
    }
    val pinnedConversations = remember(sortedConversations, pinnedConversationIds) {
        sortedConversations.filter { it.id in pinnedConversationIds }
    }
    val unpinnedConversations = remember(sortedConversations, pinnedConversationIds) {
        sortedConversations.filterNot { it.id in pinnedConversationIds }
    }

    Scaffold(
        containerColor = AbyssObsidian,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AbyssObsidian)
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("workspace_detail_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Workspaces",
                        tint = PaleSilverIvory
                    )
                }

                Text(
                    text = workspace.name,
                    style = MaterialTheme.typography.titleLarge.copy(
                        textDirection = TextDirection.Content
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = PaleSilverIvory,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                )

                Box {
                    IconButton(
                        onClick = { isTopMenuOpen = true },
                        modifier = Modifier.testTag("workspace_detail_menu_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Workspace Options",
                            tint = PaleSilverIvory
                        )
                    }

                    DropdownMenu(
                        expanded = isTopMenuOpen,
                        onDismissRequest = { isTopMenuOpen = false },
                        containerColor = SmokedCrimsonSlate
                    ) {
                        DropdownMenuItem(
                            text = { Text("Workspace Instructions", color = PaleSilverIvory) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = null,
                                    tint = MutedAsh
                                )
                            },
                            onClick = {
                                isTopMenuOpen = false
                                draftPrompt = metadata?.systemPrompt.orEmpty()
                                isInstructionsDialogOpen = true
                            },
                            modifier = Modifier.testTag("workspace_menu_instructions")
                        )

                        DropdownMenuItem(
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(end = 12.dp)) {
                                        Text(
                                            text = "Strict Memory Isolation",
                                            color = PaleSilverIvory,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            text = if (strictIsolation) "Isolated from other chats" else "Shared global memory",
                                            color = MutedAsh,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                    Switch(
                                        checked = strictIsolation,
                                        onCheckedChange = null,
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = RonovaCrimson,
                                            uncheckedThumbColor = MutedAsh,
                                            uncheckedTrackColor = ElevatedCrimsonSlate
                                        )
                                    )
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = if (strictIsolation) PaleSilverIvory else MutedAsh
                                )
                            },
                            onClick = {
                                onToggleStrictIsolation(!strictIsolation)
                            },
                            modifier = Modifier.testTag("workspace_strict_isolation_toggle")
                        )

                        HorizontalDivider(thickness = 0.5.dp, color = CrimsonBorderSubtle)

                        DropdownMenuItem(
                            text = { Text("Edit Workspace", color = PaleSilverIvory) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = null,
                                    tint = MutedAsh
                                )
                            },
                            onClick = {
                                isTopMenuOpen = false
                                onEditWorkspace()
                            },
                            modifier = Modifier.testTag("workspace_menu_edit")
                        )

                        if (workspace.id != AppDatabase.DEFAULT_WORKSPACE_ID) {
                            DropdownMenuItem(
                                text = { Text("Delete Workspace", color = StatusErrorCrimson) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = null,
                                        tint = StatusErrorCrimson
                                    )
                                },
                                onClick = {
                                    isTopMenuOpen = false
                                    onDeleteWorkspace()
                                },
                                modifier = Modifier.testTag("workspace_menu_delete")
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AbyssObsidian)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(SmokedCrimsonSlate)
                        .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(28.dp))
                        .padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val newChatInteraction = remember { MutableInteractionSource() }
                    val isNewChatPressed by newChatInteraction.collectIsPressedAsState()
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (isNewChatPressed) ElevatedCrimsonSlate else Color.Transparent)
                            .then(
                                if (isNewChatPressed) {
                                    Modifier.border(1.dp, RonovaCrimson, RoundedCornerShape(22.dp))
                                } else {
                                    Modifier
                                }
                            )
                            .clickable(
                                interactionSource = newChatInteraction,
                                indication = null,
                                onClick = onNewChatInWorkspace
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("workspace_new_chat_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = PaleSilverIvory,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "New chat",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = onMicClick,
                            modifier = Modifier.testTag("workspace_mic_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "Voice Input",
                                tint = MutedAsh,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = onVoiceClick,
                            modifier = Modifier.testTag("workspace_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = "Live Voice",
                                tint = MutedAsh,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Pill Tabs: Chats | Sources
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                WorkspaceDetailPillTab(
                    label = "Chats",
                    selected = selectedTab == WorkspaceDetailTab.CHATS,
                    testTag = "workspace_tab_chats",
                    modifier = Modifier.weight(1f),
                    onClick = { selectedTab = WorkspaceDetailTab.CHATS }
                )
                WorkspaceDetailPillTab(
                    label = "Sources",
                    selected = selectedTab == WorkspaceDetailTab.SOURCES,
                    testTag = "workspace_tab_sources",
                    modifier = Modifier.weight(1f),
                    onClick = { selectedTab = WorkspaceDetailTab.SOURCES }
                )
            }

            errorMessage?.let { err ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SmokedCrimsonSlate)
                        .border(1.dp, StatusErrorCrimson.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .clickable { onClearError() }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("workspace_source_error"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = PaleSilverIvory,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Dismiss",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedAsh
                    )
                }
            }

            when (selectedTab) {
                WorkspaceDetailTab.CHATS -> {
                    if (sortedConversations.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp)
                                .testTag("workspace_chats_empty"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "No chats in ${workspace.name}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PaleSilverIvory,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = "Tap + New chat below to start an isolated conversation here.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedAsh,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("workspace_chats_list"),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (pinnedConversations.isNotEmpty()) {
                                item(key = "workspace_pinned_header") {
                                    val chevronRotation by animateFloatAsState(
                                        targetValue = if (isPinnedExpanded) 0f else -90f,
                                        label = "workspace_pinned_chevron"
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { isPinnedExpanded = !isPinnedExpanded }
                                            .padding(horizontal = 8.dp, vertical = 6.dp)
                                            .testTag("workspace_pinned_dropdown_toggle"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PushPin,
                                                contentDescription = null,
                                                tint = MutedAsh,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Pinned (${pinnedConversations.size})",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MutedAsh
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowDown,
                                            contentDescription = if (isPinnedExpanded) "Collapse pinned chats" else "Expand pinned chats",
                                            tint = MutedAsh,
                                            modifier = Modifier
                                                .size(18.dp)
                                                .rotate(chevronRotation)
                                        )
                                    }
                                }

                                if (isPinnedExpanded) {
                                    items(pinnedConversations, key = { "ws_pinned_${it.id}" }) { conv ->
                                        WorkspaceChatRow(
                                            conversation = conv,
                                            preview = conversationPreviews[conv.id].orEmpty(),
                                            isPinned = true,
                                            onClick = { onSelectConversation(conv) },
                                            onTogglePin = { onTogglePinConversation(conv.id) },
                                            onRename = { onRenameConversation(conv) },
                                            onDelete = { onDeleteConversation(conv) }
                                        )
                                    }
                                }
                            }

                            if (unpinnedConversations.isNotEmpty()) {
                                if (pinnedConversations.isNotEmpty()) {
                                    item(key = "workspace_recent_header") {
                                        Text(
                                            text = "Chats",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MutedAsh,
                                            modifier = Modifier.padding(start = 8.dp, top = 6.dp, bottom = 2.dp)
                                        )
                                    }
                                }
                                items(unpinnedConversations, key = { "ws_chat_${it.id}" }) { conv ->
                                    WorkspaceChatRow(
                                        conversation = conv,
                                        preview = conversationPreviews[conv.id].orEmpty(),
                                        isPinned = false,
                                        onClick = { onSelectConversation(conv) },
                                        onTogglePin = { onTogglePinConversation(conv.id) },
                                        onRename = { onRenameConversation(conv) },
                                        onDelete = { onDeleteConversation(conv) }
                                    )
                                }
                            }
                        }
                    }
                }

                WorkspaceDetailTab.SOURCES -> {
                    Column(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        val addSourceInteraction = remember { MutableInteractionSource() }
                        val isAddSourcePressed by addSourceInteraction.collectIsPressedAsState()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(ElevatedCrimsonSlate)
                                .border(
                                    width = 1.dp,
                                    color = if (isAddSourcePressed) RonovaCrimson else CrimsonBorderSubtle,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable(
                                    interactionSource = addSourceInteraction,
                                    indication = null,
                                    enabled = !isUploadingSource
                                ) {
                                    sourcePickerLauncher.launch(arrayOf("*/*"))
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("workspace_add_sources_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (isUploadingSource) {
                                CircularProgressIndicator(
                                    color = PaleSilverIvory,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Uploading source...",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PaleSilverIvory
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    tint = PaleSilverIvory,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Add sources",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PaleSilverIvory
                                )
                            }
                        }

                        if (sources.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(32.dp)
                                    .testTag("workspace_sources_empty"),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "No sources attached yet",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = PaleSilverIvory,
                                        textAlign = TextAlign.Center
                                    )
                                    Text(
                                        text = "Upload PDFs, Markdown, notes, or archives for retrieval scoped strictly to ${workspace.name}.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MutedAsh,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("workspace_sources_list"),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(sources, key = { it.id }) { source ->
                                    WorkspaceSourceRow(
                                        source = source,
                                        onDelete = { onDeleteSource(source.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (isInstructionsDialogOpen) {
        AlertDialog(
            onDismissRequest = { isInstructionsDialogOpen = false },
            containerColor = SmokedCrimsonSlate,
            titleContentColor = PaleSilverIvory,
            textContentColor = PaleSilverIvory,
            modifier = Modifier.testTag("workspace_instructions_dialog"),
            title = {
                Text(
                    text = "Workspace Instructions",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Applied automatically as system guidance for all chats inside ${workspace.name}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedAsh
                    )
                    OutlinedTextField(
                        value = draftPrompt,
                        onValueChange = { draftPrompt = it },
                        placeholder = {
                            Text(
                                text = "Write workspace rules, role, or tone...",
                                color = MutedAsh
                            )
                        },
                        minLines = 4,
                        maxLines = 8,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            textDirection = TextDirection.Content
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RonovaCrimson,
                            unfocusedBorderColor = CrimsonBorderSubtle,
                            focusedTextColor = PaleSilverIvory,
                            unfocusedTextColor = PaleSilverIvory,
                            focusedContainerColor = ElevatedCrimsonSlate,
                            unfocusedContainerColor = ElevatedCrimsonSlate,
                            cursorColor = RonovaCrimson
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("workspace_instructions_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveSystemPrompt(draftPrompt)
                        isInstructionsDialogOpen = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ElevatedCrimsonSlate,
                        contentColor = PaleSilverIvory
                    ),
                    border = BorderStroke(1.dp, RonovaCrimson),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("workspace_instructions_save_button")
                ) {
                    Text("Save", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { isInstructionsDialogOpen = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel", color = MutedAsh)
                }
            }
        )
    }
}

@Composable
private fun WorkspaceDetailPillTab(
    label: String,
    selected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val showCrimson = selected || isPressed
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(if (selected) ElevatedCrimsonSlate else SmokedCrimsonSlate)
            .border(
                width = 1.dp,
                color = if (showCrimson) RonovaCrimson else CrimsonBorderSubtle,
                shape = RoundedCornerShape(22.dp)
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) PaleSilverIvory else MutedAsh
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WorkspaceChatRow(
    conversation: Conversation,
    preview: String,
    isPinned: Boolean,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (isPressed) ElevatedCrimsonSlate else SmokedCrimsonSlate)
                .border(
                    width = 1.dp,
                    color = if (isPressed) RonovaCrimson else CrimsonBorderSubtle,
                    shape = RoundedCornerShape(14.dp)
                )
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                    onLongClick = { menuExpanded = true }
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("workspace_chat_row_${conversation.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ChatBubbleOutline,
                contentDescription = null,
                tint = MutedAsh,
                modifier = Modifier.size(18.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = conversation.title,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        textDirection = TextDirection.Content
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = PaleSilverIvory,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = preview.ifBlank { "Tap to continue conversation" },
                    style = MaterialTheme.typography.bodySmall.copy(
                        textDirection = TextDirection.Content
                    ),
                    color = MutedAsh,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            containerColor = SmokedCrimsonSlate
        ) {
            DropdownMenuItem(
                text = { Text(if (isPinned) "Unpin" else "Pin", color = PaleSilverIvory) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = null,
                        tint = if (isPinned) GazeGold else MutedAsh
                    )
                },
                onClick = {
                    menuExpanded = false
                    onTogglePin()
                },
                modifier = Modifier.testTag("workspace_chat_pin_${conversation.id}")
            )
            DropdownMenuItem(
                text = { Text("Rename", color = PaleSilverIvory) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        tint = MutedAsh
                    )
                },
                onClick = {
                    menuExpanded = false
                    onRename()
                },
                modifier = Modifier.testTag("workspace_chat_rename_${conversation.id}")
            )
            DropdownMenuItem(
                text = { Text("Delete", color = StatusErrorCrimson) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = StatusErrorCrimson
                    )
                },
                onClick = {
                    menuExpanded = false
                    onDelete()
                },
                modifier = Modifier.testTag("workspace_chat_delete_${conversation.id}")
            )
        }
    }
}

@Composable
private fun WorkspaceSourceRow(
    source: WorkspaceSourceItem,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val icon = sourceFileIcon(source.fileType)
    val statusColor = when (source.status) {
        SourceIndexStatus.INDEXED -> StatusSuccessEmerald
        SourceIndexStatus.INDEXING -> StatusWarningOrange
        SourceIndexStatus.FAILED -> StatusErrorCrimson
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(SmokedCrimsonSlate)
                .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(14.dp))
                .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
                .testTag("workspace_source_row_${source.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ElevatedCrimsonSlate),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = source.fileType,
                    tint = PaleSilverIvory,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = source.filename,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        textDirection = TextDirection.Content
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = PaleSilverIvory,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = source.fileType,
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedAsh
                    )
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedAsh
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(statusColor.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = source.status.displayLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = statusColor
                        )
                    }
                }
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("workspace_source_menu_${source.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Source options",
                        tint = MutedAsh,
                        modifier = Modifier.size(20.dp)
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = SmokedCrimsonSlate
                ) {
                    DropdownMenuItem(
                        text = { Text("Remove", color = StatusErrorCrimson) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = null,
                                tint = StatusErrorCrimson
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                        modifier = Modifier.testTag("workspace_source_delete_${source.id}")
                    )
                }
            }
        }
    }
}

private fun sourceFileIcon(fileType: String): ImageVector = when (fileType.lowercase()) {
    "pdf" -> Icons.Default.PictureAsPdf
    "archive" -> Icons.Default.Archive
    "code", "json" -> Icons.Default.Code
    else -> Icons.Default.Description
}

private data class DocumentUploadPayload(
    val filename: String,
    val mimeType: String,
    val bytes: ByteArray
)

private suspend fun readDocumentPayload(
    context: Context,
    uri: Uri
): DocumentUploadPayload? = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        var displayName = "source_document"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                }
            }
        }
        val mimeType = resolver.getType(uri) ?: "application/octet-stream"
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
        DocumentUploadPayload(
            filename = displayName,
            mimeType = mimeType,
            bytes = bytes
        )
    }.getOrNull()
}
