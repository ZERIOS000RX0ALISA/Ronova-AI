package com.example.ui.workspaces

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AppDatabase
import com.example.data.model.Workspace
import com.example.domain.workspaces.WorkspaceColorKey
import com.example.domain.workspaces.WorkspaceIconKey
import com.example.domain.workspaces.WorkspaceMetadata
import com.example.domain.workspaces.formatRelativeWorkspaceDate
import com.example.localization.LocalAppStrings
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.ronovaPalette

@Composable
fun WorkspacesScreen(
    workspaces: List<Workspace>,
    currentWorkspaceId: String?,
    workspaceMetadataById: Map<String, WorkspaceMetadata>,
    isPrivateVaultMode: Boolean = false,
    onBack: () -> Unit,
    onOpenCreateWorkspace: () -> Unit,
    onSelectWorkspaceDetail: (Workspace) -> Unit,
    onEditWorkspace: (Workspace) -> Unit,
    onDeleteWorkspace: (Workspace) -> Unit
) {
    val palette = ronovaPalette
    var searchQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }

    BackHandler {
        onBack()
    }

    val filteredWorkspaces = remember(workspaces, searchQuery) {
        val cleanQuery = searchQuery.trim()
        val base = if (cleanQuery.isEmpty()) {
            workspaces
        } else {
            workspaces.filter { it.name.contains(cleanQuery, ignoreCase = true) }
        }
        base.sortedByDescending { ws ->
            workspaceMetadataById[ws.id]?.updatedAtMs?.takeIf { it > 0L } ?: ws.createdAt
        }
    }

    val strings = LocalAppStrings.current
    Scaffold(
        containerColor = palette.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.background)
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("workspaces_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = strings.back,
                        tint = palette.textPrimary
                    )
                }

                Text(
                    text = if (isPrivateVaultMode) "Private Vault" else strings.workspacesTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isPrivateVaultMode) palette.accentFlare else palette.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )

                val addInteraction = remember { MutableInteractionSource() }
                val isAddPressed by addInteraction.collectIsPressedAsState()
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(palette.surfaceElevated)
                        .border(
                            width = 1.dp,
                            color = if (isAddPressed) palette.accent else palette.borderSubtle,
                            shape = CircleShape
                        )
                        .clickable(
                            interactionSource = addInteraction,
                            indication = null,
                            onClick = onOpenCreateWorkspace
                        )
                        .testTag("workspaces_add_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Create Workspace",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        },
        bottomBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.background)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                TextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = "Search workspaces...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textMuted
                        )
                    },
                    singleLine = true,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = palette.textMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear Search",
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    } else null,
                    shape = RoundedCornerShape(24.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = palette.surfaceElevated,
                        unfocusedContainerColor = palette.surfaceCard,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        cursorColor = palette.accent
                    ),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        textDirection = TextDirection.Content
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .border(
                            width = 1.dp,
                            color = if (isSearchFocused) palette.accent else palette.borderSubtle,
                            shape = RoundedCornerShape(24.dp)
                        )
                        .onFocusChanged { isSearchFocused = it.isFocused }
                        .testTag("workspaces_search_input")
                )
            }
        }
    ) { padding ->
        if (filteredWorkspaces.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(32.dp)
                    .testTag("workspaces_empty_state"),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (searchQuery.isNotBlank()) {
                            "No workspaces match \"${searchQuery.trim()}\""
                        } else {
                            "No workspaces yet"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (isPrivateVaultMode) {
                            "Tap + above to create a local, strictly isolated workspace inside your Private Vault."
                        } else {
                            "Tap + above to create an isolated workspace with its own chats and sources."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .testTag("workspaces_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isPrivateVaultMode) {
                    item(key = "vault_banner") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.accentMuted.copy(alpha = 0.35f))
                                .border(1.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .testTag("workspaces_vault_banner"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Private Vault Workspaces • Hidden & Excluded from Cloud Sync",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                        }
                    }
                }
                items(filteredWorkspaces, key = { it.id }) { workspace ->
                    val meta = workspaceMetadataById[workspace.id]
                    val iconKey = meta?.iconKey ?: WorkspaceIconKey.FOLDER
                    val colorKey = meta?.colorKey ?: WorkspaceColorKey.CHARCOAL
                    val timestampMs = meta?.updatedAtMs?.takeIf { it > 0L } ?: workspace.createdAt
                    val isSelected = workspace.id == currentWorkspaceId

                    WorkspaceListRow(
                        workspace = workspace,
                        iconKey = iconKey,
                        colorKey = colorKey,
                        formattedDate = formatRelativeWorkspaceDate(timestampMs),
                        isSelected = isSelected,
                        onClick = { onSelectWorkspaceDetail(workspace) },
                        onEdit = { onEditWorkspace(workspace) },
                        onDelete = { onDeleteWorkspace(workspace) }
                    )
                }
                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WorkspaceListRow(
    workspace: Workspace,
    iconKey: WorkspaceIconKey,
    colorKey: WorkspaceColorKey,
    formattedDate: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = ronovaPalette
    var menuExpanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val highlightBorder = isSelected || isPressed

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (highlightBorder) palette.surfaceElevated else palette.surfaceCard)
                .border(
                    width = 1.dp,
                    color = if (highlightBorder) palette.accent else palette.borderSubtle,
                    shape = RoundedCornerShape(16.dp)
                )
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                    onLongClick = { menuExpanded = true }
                )
                .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
                .testTag("workspace_row_${workspace.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            WorkspaceIconBadge(
                iconKey = iconKey,
                colorKey = colorKey,
                sizeDp = 44
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = workspace.name,
                    style = MaterialTheme.typography.titleMedium.copy(
                        textDirection = TextDirection.Content
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formattedDate,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.testTag("workspace_menu_button_${workspace.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "Workspace actions",
                    tint = palette.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            containerColor = palette.surfaceCard
        ) {
            DropdownMenuItem(
                text = { Text("Edit", color = palette.textPrimary) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        tint = palette.textMuted
                    )
                },
                onClick = {
                    menuExpanded = false
                    onEdit()
                },
                modifier = Modifier.testTag("workspace_edit_menu_${workspace.id}")
            )
            if (workspace.id != AppDatabase.DEFAULT_WORKSPACE_ID &&
                workspace.id != AppDatabase.DEFAULT_VAULT_WORKSPACE_ID
            ) {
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
                    modifier = Modifier.testTag("workspace_delete_menu_${workspace.id}")
                )
            }
        }
    }
}
