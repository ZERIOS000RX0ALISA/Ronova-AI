package com.example.ui.components

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.ImageLoader
import com.example.data.model.MessageBlock
import com.example.domain.canvas.CanvasArtifact
import com.example.domain.canvas.CanvasArtifactKind
import com.example.domain.canvas.CanvasArtifactLanguageHelper
import com.example.domain.canvas.CanvasDraftState
import com.example.domain.canvas.CanvasMode
import com.example.localization.LocalAppStrings
import com.example.ui.renderer.MessageBlockItem
import com.example.ui.renderer.MessageParser
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.ronovaPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class CanvasSaveDocumentRequest(
    val fileName: String,
    val mimeType: String
)

private class CreateCanvasDocumentContract : ActivityResultContract<CanvasSaveDocumentRequest, Uri?>() {
    override fun createIntent(context: Context, input: CanvasSaveDocumentRequest): Intent {
        return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = input.mimeType
            putExtra(Intent.EXTRA_TITLE, input.fileName)
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        return if (resultCode == Activity.RESULT_OK) intent?.data else null
    }
}

@Composable
fun CanvasArtifactModal(
    artifact: CanvasArtifact,
    draftState: CanvasDraftState,
    onDraftChange: (title: String, content: String) -> Unit,
    onResetDraft: () -> Unit,
    onSubmitRefinement: (instruction: String, currentTitle: String, currentContent: String) -> Unit,
    onDismiss: () -> Unit,
    imageLoader: ImageLoader? = null,
    onImageClick: ((MessageBlock.ImageBlock) -> Unit)? = null
) {
    val palette = ronovaPalette
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var mode by rememberSaveable(artifact.artifactKey) { mutableStateOf(CanvasMode.PREVIEW) }
    var justCopied by remember(artifact.artifactKey) { mutableStateOf(false) }
    var showShareMenu by remember { mutableStateOf(false) }
    var refinementInput by rememberSaveable(artifact.artifactKey) { mutableStateOf("") }
    var pendingSaveContent by remember { mutableStateOf<String?>(null) }
    var pendingSaveFileName by remember { mutableStateOf<String?>(null) }

    val currentTitle = draftState.title
    val currentContent = draftState.content
    val isEdited = draftState.isDirty

    LaunchedEffect(justCopied) {
        if (justCopied) {
            delay(1600L)
            justCopied = false
        }
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = CreateCanvasDocumentContract()
    ) { uri ->
        val contentToWrite = pendingSaveContent
        val savedName = pendingSaveFileName ?: "artifact.txt"
        pendingSaveContent = null
        pendingSaveFileName = null
        if (uri == null || contentToWrite == null) return@rememberLauncherForActivityResult

        coroutineScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Unable to open destination file.")
                    out.use { stream ->
                        stream.write(contentToWrite.toByteArray(Charsets.UTF_8))
                        stream.flush()
                    }
                }
            }
            result.onSuccess {
                Toast.makeText(context, "Saved $savedName", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    err.localizedMessage ?: "Failed to save file.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun copyAll() {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText(currentTitle.ifBlank { "Ronova Canvas" }, currentContent))
            justCopied = true
        } catch (_: Exception) {
        }
    }

    fun shareAsText() {
        runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, currentTitle.ifBlank { artifact.languageBadge })
                putExtra(Intent.EXTRA_TEXT, currentContent)
            }
            val chooser = Intent.createChooser(sendIntent, "Share ${currentTitle.ifBlank { "Canvas" }}").apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }.onFailure { err ->
            Toast.makeText(context, err.localizedMessage ?: "Unable to share text.", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareAsFile() {
        val (fileName, mimeType) = CanvasArtifactLanguageHelper.suggestFileNameAndMime(
            title = currentTitle,
            kind = artifact.kind,
            languageTag = artifact.languageTag
        )
        coroutineScope.launch {
            val intentResult = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, "canvas_artifacts").apply { mkdirs() }
                    val file = File(dir, fileName)
                    file.writeText(currentContent, Charsets.UTF_8)
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, fileName)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    Intent.createChooser(sendIntent, "Share $fileName").apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
            }
            intentResult.onSuccess { chooser ->
                context.startActivity(chooser)
            }.onFailure { err ->
                Toast.makeText(context, err.localizedMessage ?: "Unable to share file.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun launchSaveFile() {
        val (fileName, mimeType) = CanvasArtifactLanguageHelper.suggestFileNameAndMime(
            title = currentTitle,
            kind = artifact.kind,
            languageTag = artifact.languageTag
        )
        pendingSaveContent = currentContent
        pendingSaveFileName = fileName
        saveDocumentLauncher.launch(CanvasSaveDocumentRequest(fileName = fileName, mimeType = mimeType))
    }

    fun submitRefinement() {
        val cleanInstruction = refinementInput.trim()
        if (cleanInstruction.isEmpty()) return
        refinementInput = ""
        onSubmitRefinement(cleanInstruction, currentTitle, currentContent)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(onBack = onDismiss)

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .testTag("canvas_modal_root"),
            color = palette.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header Bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceCard)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    // Row 1: Icon + Editable Title + Language/Edited Badges + Quick Actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.accent.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (artifact.kind == CanvasArtifactKind.CODE) {
                                        Icons.Default.Code
                                    } else {
                                        Icons.Default.Description
                                    },
                                    contentDescription = null,
                                    tint = palette.accentFlare,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                BasicTextField(
                                    value = currentTitle,
                                    onValueChange = { updatedTitle ->
                                        onDraftChange(updatedTitle, currentContent)
                                    },
                                    singleLine = true,
                                    cursorBrush = SolidColor(palette.accentFlare),
                                    textStyle = MaterialTheme.typography.titleSmall.copy(
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        textDirection = TextDirection.Content
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("canvas_title_input"),
                                    decorationBox = { innerTextField ->
                                        if (currentTitle.isBlank()) {
                                            Text(
                                                text = artifact.languageBadge,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = palette.textMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        innerTextField()
                                    }
                                )

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = artifact.languageBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.accentFlare,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(palette.accent.copy(alpha = 0.14f))
                                            .padding(horizontal = 6.dp, vertical = 1.dp)
                                            .testTag("canvas_language_badge")
                                    )

                                    if (isEdited) {
                                        Text(
                                            text = "Edited",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = StatusSuccessEmerald,
                                            maxLines = 1,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(StatusSuccessEmerald.copy(alpha = 0.15f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                                .testTag("canvas_edited_badge")
                                        )
                                    }
                                }
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { copyAll() },
                                modifier = Modifier.testTag("canvas_copy_all_button")
                            ) {
                                Icon(
                                    imageVector = if (justCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                                    contentDescription = if (justCopied) strings.copied else "Copy All",
                                    tint = if (justCopied) StatusSuccessEmerald else palette.textPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }

                            Box {
                                IconButton(
                                    onClick = { showShareMenu = true },
                                    modifier = Modifier.testTag("canvas_share_save_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = "Share or Save File",
                                        tint = palette.textPrimary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }

                                DropdownMenu(
                                    expanded = showShareMenu,
                                    onDismissRequest = { showShareMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Share as file") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Share,
                                                contentDescription = null,
                                                tint = palette.accentFlare
                                            )
                                        },
                                        onClick = {
                                            showShareMenu = false
                                            shareAsFile()
                                        },
                                        modifier = Modifier.testTag("canvas_share_file_menu_item")
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Share as text") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.ContentCopy,
                                                contentDescription = null,
                                                tint = palette.accentFlare
                                            )
                                        },
                                        onClick = {
                                            showShareMenu = false
                                            shareAsText()
                                        },
                                        modifier = Modifier.testTag("canvas_share_text_menu_item")
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Save to device") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Download,
                                                contentDescription = null,
                                                tint = palette.accentFlare
                                            )
                                        },
                                        onClick = {
                                            showShareMenu = false
                                            launchSaveFile()
                                        },
                                        modifier = Modifier.testTag("canvas_save_file_menu_item")
                                    )
                                }
                            }

                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("canvas_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = strings.close,
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    // Row 2: Preview / Edit Mode Toggle + Line Count & Optional Reset
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = palette.surfaceElevated,
                            border = BorderStroke(0.75.dp, palette.borderSubtle)
                        ) {
                            Row(
                                modifier = Modifier.padding(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                CanvasModeChip(
                                    label = "Preview",
                                    icon = Icons.Default.Visibility,
                                    selected = mode == CanvasMode.PREVIEW,
                                    onClick = { mode = CanvasMode.PREVIEW },
                                    modifier = Modifier.testTag("canvas_mode_preview_button")
                                )
                                CanvasModeChip(
                                    label = "Edit",
                                    icon = Icons.Default.Edit,
                                    selected = mode == CanvasMode.EDIT,
                                    onClick = { mode = CanvasMode.EDIT },
                                    modifier = Modifier.testTag("canvas_mode_edit_button")
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val lineCount = remember(currentContent) {
                                if (currentContent.isEmpty()) 0 else currentContent.lines().size
                            }
                            Text(
                                text = if (lineCount == 1) "1 line" else "$lineCount lines",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                                maxLines = 1
                            )
                            if (isEdited) {
                                Row(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onResetDraft() }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                        .testTag("canvas_reset_button"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Restore,
                                        contentDescription = "Reset changes",
                                        tint = palette.textMuted,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Reset",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.textMuted,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = palette.borderSubtle, thickness = 0.75.dp)

                // Body: Preview or Edit
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(palette.background)
                ) {
                    when (mode) {
                        CanvasMode.PREVIEW -> {
                            if (artifact.kind == CanvasArtifactKind.CODE) {
                                CanvasCodePreview(
                                    content = currentContent,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                CanvasMarkdownPreview(
                                    content = currentContent,
                                    messageKey = artifact.artifactKey,
                                    imageLoader = imageLoader,
                                    onImageClick = onImageClick,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        CanvasMode.EDIT -> {
                            CanvasTextEditor(
                                content = currentContent,
                                isCode = artifact.kind == CanvasArtifactKind.CODE,
                                onContentChange = { updatedText ->
                                    onDraftChange(currentTitle, updatedText)
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                HorizontalDivider(color = palette.borderSubtle, thickness = 0.75.dp)

                // Slim Bottom Refinement Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.surfaceCard)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(18.dp),
                        color = palette.surfaceElevated,
                        border = BorderStroke(0.75.dp, palette.borderSubtle)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 42.dp, max = 104.dp)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            BasicTextField(
                                value = refinementInput,
                                onValueChange = { refinementInput = it },
                                maxLines = 3,
                                cursorBrush = SolidColor(palette.accentFlare),
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = palette.textPrimary,
                                    textDirection = TextDirection.Content
                                ),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { submitRefinement() }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("canvas_refinement_input"),
                                decorationBox = { innerTextField ->
                                    if (refinementInput.isEmpty()) {
                                        Text(
                                            text = "Ask Ronova to modify this...",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = palette.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    innerTextField()
                                }
                            )
                        }
                    }

                    val canSend = refinementInput.isNotBlank()
                    IconButton(
                        onClick = { submitRefinement() },
                        enabled = canSend,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (canSend) palette.accent else palette.surfaceElevated
                            )
                            .testTag("canvas_refinement_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send modification request",
                            tint = if (canSend) palette.textPrimary else palette.textMuted.copy(alpha = 0.5f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CanvasModeChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) palette.accent.copy(alpha = 0.22f) else palette.surfaceElevated)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) palette.accentFlare else palette.textMuted,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) palette.textPrimary else palette.textMuted,
            maxLines = 1
        )
    }
}

@Composable
private fun CanvasCodePreview(
    content: String,
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val horizontalScrollState = rememberScrollState()
    val listState = rememberLazyListState()

    val lines = remember(content) { content.lines() }
    val codeTextStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        color = palette.textPrimary,
        textDirection = TextDirection.Ltr
    )
    val gutterDigits = remember(lines.size) { lines.size.coerceAtLeast(1).toString().length.coerceAtLeast(2) }
    val gutterWidth = remember(gutterDigits) { (gutterDigits * 9 + 18).dp }

    // Measure top 3 longest lines in O(1) so shared horizontalScrollState stays uniform across all virtualized rows
    val maxLineWidthDp = remember(lines, codeTextStyle, density) {
        val candidates = lines
            .asSequence()
            .sortedByDescending { it.length }
            .take(3)
            .toList()
        val maxPx = candidates.maxOfOrNull { lineText ->
            if (lineText.isEmpty()) 0 else textMeasurer.measure(
                text = lineText,
                style = codeTextStyle,
                softWrap = false,
                maxLines = 1
            ).size.width
        } ?: 0
        with(density) { (maxPx + 32).toDp() }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        LazyColumn(
            state = listState,
            modifier = modifier
                .fillMaxSize()
                .testTag("canvas_code_preview_list"),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            itemsIndexed(
                items = lines,
                key = { idx, _ -> idx }
            ) { idx, lineText ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "${idx + 1}",
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 20.sp,
                            color = palette.textMuted.copy(alpha = 0.72f),
                            textAlign = TextAlign.End,
                            textDirection = TextDirection.Ltr
                        ),
                        modifier = Modifier
                            .width(gutterWidth)
                            .padding(end = 10.dp)
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(horizontalScrollState)
                    ) {
                        SelectionContainer {
                            Text(
                                text = lineText.ifEmpty { " " },
                                style = codeTextStyle,
                                softWrap = false,
                                maxLines = 1,
                                modifier = Modifier
                                    .widthIn(min = maxLineWidthDp)
                                    .padding(end = 16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CanvasMarkdownPreview(
    content: String,
    messageKey: String,
    imageLoader: ImageLoader? = null,
    onImageClick: ((MessageBlock.ImageBlock) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
    val listState = rememberLazyListState()
    val parsedBlocks = remember(content) {
        MessageParser.parse(content)
    }

    if (parsedBlocks.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Nothing to preview yet. Switch to Edit to start writing.",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textMuted
            )
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .testTag("canvas_markdown_preview_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(
            items = parsedBlocks,
            key = { idx, block -> "${block::class.simpleName}_$idx" }
        ) { idx, block ->
            MessageBlockItem(
                block = block,
                blockIndex = idx,
                textColor = palette.textPrimary,
                messageKey = "${messageKey}_canvas",
                imageLoader = imageLoader,
                onImageClick = onImageClick,
                onOpenCodeInCanvas = null
            )
        }
    }
}

@Composable
private fun CanvasTextEditor(
    content: String,
    isCode: Boolean,
    onContentChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
    val verticalScrollState = rememberScrollState()
    val editorTextStyle = remember(isCode, palette) {
        if (isCode) {
            TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                color = palette.textPrimary,
                textDirection = TextDirection.Ltr,
                textAlign = TextAlign.Left
            )
        } else {
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                color = palette.textPrimary,
                textDirection = TextDirection.Content
            )
        }
    }

    val editorBody: @Composable () -> Unit = {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(12.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.surfaceCard)
                .border(0.75.dp, palette.borderSubtle, RoundedCornerShape(12.dp))
                .verticalScroll(verticalScrollState)
                .padding(14.dp)
        ) {
            BasicTextField(
                value = content,
                onValueChange = onContentChange,
                cursorBrush = SolidColor(palette.accentFlare),
                textStyle = editorTextStyle,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("canvas_editor_field"),
                decorationBox = { innerTextField ->
                    if (content.isEmpty()) {
                        Text(
                            text = if (isCode) "// Write or edit code here..." else "Write or edit text here...",
                            style = editorTextStyle.copy(color = palette.textMuted)
                        )
                    }
                    innerTextField()
                }
            )
        }
    }

    if (isCode) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            editorBody()
        }
    } else {
        editorBody()
    }
}
