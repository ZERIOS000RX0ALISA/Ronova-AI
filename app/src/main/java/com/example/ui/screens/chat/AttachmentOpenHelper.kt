package com.example.ui.screens.chat

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.example.data.model.Attachment
import com.example.ui.theme.ronovaPalette
import java.io.File
import java.util.Locale

internal const val MIME_PDF = "application/pdf"
internal const val MIME_DOC = "application/msword"
internal const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
internal const val MIME_ODT = "application/vnd.oasis.opendocument.text"
internal const val MIME_PNG = "image/png"
internal const val MIME_JPEG = "image/jpeg"
internal const val MIME_TEXT_PLAIN = "text/plain"

internal enum class AttachmentOpenKind {
    IMAGE,
    EXTERNAL_DOCUMENT,
    INTERNAL_TEXT
}

/**
 * Resolves the canonical MIME type for an attachment by inspecting both its declared
 * [Attachment.mimeType] and file extension in [Attachment.name].
 */
internal fun resolveAttachmentMimeType(attachment: Attachment): String {
    return resolveAttachmentMimeType(attachment.name, attachment.mimeType, attachment.isImage)
}

internal fun resolveAttachmentMimeType(
    fileName: String,
    declaredMimeType: String,
    isImageFlag: Boolean = false
): String {
    val cleanMime = declaredMimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
    val ext = fileName.substringAfterLast('.', "").trim().lowercase(Locale.ROOT)

    // 1. Check supported external document formats (PDF, DOC, DOCX, ODT)
    when (ext) {
        "pdf" -> return MIME_PDF
        "doc" -> return MIME_DOC
        "docx" -> return MIME_DOCX
        "odt" -> return MIME_ODT
    }
    when (cleanMime) {
        MIME_PDF -> return MIME_PDF
        MIME_DOC, "application/doc", "application/vnd.ms-word" -> return MIME_DOC
        MIME_DOCX -> return MIME_DOCX
        MIME_ODT, "application/x-vnd.oasis.opendocument.text" -> return MIME_ODT
    }

    // 2. Check supported image formats (PNG, JPG, JPEG, and other image/*)
    when (ext) {
        "png" -> return MIME_PNG
        "jpg", "jpeg" -> return MIME_JPEG
    }
    if (cleanMime == MIME_PNG) return MIME_PNG
    if (cleanMime == MIME_JPEG || cleanMime == "image/jpg") return MIME_JPEG
    if (cleanMime.startsWith("image/")) return cleanMime
    if (isImageFlag) return MIME_JPEG

    // 3. Text / fallback
    return if (cleanMime.isNotEmpty() && cleanMime != "application/octet-stream") {
        cleanMime
    } else {
        MIME_TEXT_PLAIN
    }
}

/**
 * Classifies how an attachment should be opened:
 * - [AttachmentOpenKind.IMAGE]: PNG, JPG, JPEG (and any image attachment) -> Internal Image Viewer
 * - [AttachmentOpenKind.EXTERNAL_DOCUMENT]: PDF, DOC, DOCX, ODT -> External Android application
 * - [AttachmentOpenKind.INTERNAL_TEXT]: TXT, Markdown, code, and other text -> Internal TXT Viewer
 */
internal fun classifyAttachment(attachment: Attachment): AttachmentOpenKind {
    return classifyAttachmentByMeta(attachment.name, attachment.mimeType, attachment.isImage)
}

internal fun classifyAttachmentByMeta(
    fileName: String,
    declaredMimeType: String,
    isImageFlag: Boolean = false
): AttachmentOpenKind {
    val resolvedMime = resolveAttachmentMimeType(fileName, declaredMimeType, isImageFlag)
    return when {
        resolvedMime == MIME_PDF ||
            resolvedMime == MIME_DOC ||
            resolvedMime == MIME_DOCX ||
            resolvedMime == MIME_ODT -> AttachmentOpenKind.EXTERNAL_DOCUMENT
        isImageFlag || resolvedMime.startsWith("image/") -> AttachmentOpenKind.IMAGE
        else -> AttachmentOpenKind.INTERNAL_TEXT
    }
}

internal sealed interface ImageViewerContentState {
    data class Loaded(
        val bitmap: Bitmap?,
        val model: Any,
        val resolvedMimeType: String
    ) : ImageViewerContentState

    data class Error(val message: String) : ImageViewerContentState
}

/**
 * Validates and resolves the image source for [ImageAttachmentViewerDialog].
 * Supports Base64-backed images, content:// URIs, and file:// URIs.
 */
internal fun resolveImageAttachmentContent(
    context: Context?,
    attachment: Attachment
): ImageViewerContentState {
    val resolvedMime = resolveAttachmentMimeType(attachment)

    // 1. Base64-encoded image data
    val base64 = attachment.base64Data
    if (!base64.isNullOrBlank()) {
        return try {
            val rawPayload = base64.substringAfter("base64,", base64)
            val bytes = Base64.decode(rawPayload, Base64.DEFAULT)
            if (bytes.isEmpty()) {
                ImageViewerContentState.Error("Unable to load image. The image data is empty.")
            } else {
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                val validImageHeader = isLikelyValidImageBytes(bytes)
                if (bitmap != null || validImageHeader) {
                    val dataUri = "data:$resolvedMime;base64,$rawPayload"
                    ImageViewerContentState.Loaded(
                        bitmap = bitmap,
                        model = bitmap ?: dataUri,
                        resolvedMimeType = resolvedMime
                    )
                } else {
                    ImageViewerContentState.Error("Unable to load image. The image data is corrupted or in an unsupported format.")
                }
            }
        } catch (_: Exception) {
            ImageViewerContentState.Error("Unable to decode image data.")
        }
    }

    // 2. URI-backed image
    val uriStr = attachment.uriString
    if (!uriStr.isNullOrBlank()) {
        return try {
            val uri = Uri.parse(uriStr)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            when (scheme) {
                "content" -> {
                    if (context != null) {
                        val bytes = try {
                            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        } catch (_: Exception) {
                            null
                        }
                        if (bytes != null) {
                            if (bytes.isEmpty()) {
                                return ImageViewerContentState.Error("Unable to load image. The image file is empty.")
                            }
                            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bitmap != null || isLikelyValidImageBytes(bytes)) {
                                return ImageViewerContentState.Loaded(
                                    bitmap = bitmap,
                                    model = bitmap ?: uri,
                                    resolvedMimeType = resolvedMime
                                )
                            } else {
                                return ImageViewerContentState.Error("Unable to load image. The file is not a valid image.")
                            }
                        }
                    }
                    // Fallback when ContentResolver stream isn't pre-read (e.g. external provider handled by Coil)
                    ImageViewerContentState.Loaded(
                        bitmap = null,
                        model = uri,
                        resolvedMimeType = resolvedMime
                    )
                }
                "file" -> {
                    val path = uri.path
                    val file = if (!path.isNullOrBlank()) File(path) else null
                    if (file == null || !file.exists() || !file.canRead() || file.length() == 0L) {
                        ImageViewerContentState.Error("Unable to open image. The file is missing or unreadable.")
                    } else {
                        val bytes = file.readBytes()
                        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        ImageViewerContentState.Loaded(
                            bitmap = bitmap,
                            model = bitmap ?: file,
                            resolvedMimeType = resolvedMime
                        )
                    }
                }
                "data" -> {
                    val payload = uriStr.substringAfter("base64,", "")
                    if (payload.isBlank()) {
                        ImageViewerContentState.Error("Unable to load image. The data URI is empty.")
                    } else {
                        val bytes = Base64.decode(payload, Base64.DEFAULT)
                        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bitmap != null || isLikelyValidImageBytes(bytes)) {
                            ImageViewerContentState.Loaded(
                                bitmap = bitmap,
                                model = bitmap ?: uriStr,
                                resolvedMimeType = resolvedMime
                            )
                        } else {
                            ImageViewerContentState.Error("Unable to load image. The image data is corrupted.")
                        }
                    }
                }
                else -> ImageViewerContentState.Error("Unable to load image. Unsupported URI scheme.")
            }
        } catch (_: Exception) {
            ImageViewerContentState.Error("Unable to load image. The image source is invalid.")
        }
    }

    return ImageViewerContentState.Error("Image content is unavailable or could not be loaded.")
}

private fun isLikelyValidImageBytes(bytes: ByteArray): Boolean {
    if (bytes.size < 4) return false
    // PNG magic bytes: 89 50 4E 47
    val isPng = bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte()
    // JPEG magic bytes: FF D8 FF
    val isJpeg = bytes[0] == 0xFF.toByte() &&
        bytes[1] == 0xD8.toByte() &&
        bytes[2] == 0xFF.toByte()
    // WebP magic bytes: RIFF....WEBP
    val isWebp = bytes.size >= 12 &&
        bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
        bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
        bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
        bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
    // GIF magic bytes: GIF8
    val isGif = bytes[0] == 0x47.toByte() &&
        bytes[1] == 0x49.toByte() &&
        bytes[2] == 0x46.toByte() &&
        bytes[3] == 0x38.toByte()
    return isPng || isJpeg || isWebp || isGif
}

/**
 * Resolves raw persisted image bytes (loaded on-demand from Phase 1 physical storage) into
 * [ImageViewerContentState] without storing Base64 in Room.
 */
internal fun resolveImageAttachmentContentFromBytes(
    bytes: ByteArray?,
    resolvedMime: String
): ImageViewerContentState {
    if (bytes == null || bytes.isEmpty()) {
        return ImageViewerContentState.Error("Image content is unavailable or could not be loaded.")
    }
    return try {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bitmap != null || isLikelyValidImageBytes(bytes)) {
            ImageViewerContentState.Loaded(
                bitmap = bitmap,
                model = bitmap ?: bytes,
                resolvedMimeType = resolvedMime
            )
        } else {
            ImageViewerContentState.Error("Unable to load image. The image data is corrupted or in an unsupported format.")
        }
    } catch (_: Exception) {
        ImageViewerContentState.Error("Unable to decode image data.")
    }
}

/**
 * Full-screen / near-full-screen internal viewer for PNG, JPG, and JPEG attachments.
 * Supports pinch-to-zoom, panning, aspect-ratio-preserving fit, and clear error states.
 */
@Composable
internal fun ImageAttachmentViewerDialog(
    attachment: Attachment,
    onDismiss: () -> Unit,
    loadImageBytes: (suspend (String) -> ByteArray?)? = null
) {
    val palette = ronovaPalette
    val context = LocalContext.current
    val resolvedMime = remember(attachment) { resolveAttachmentMimeType(attachment) }
    val needsPersistedLoad = attachment.base64Data.isNullOrBlank() &&
        attachment.uriString.isNullOrBlank() &&
        loadImageBytes != null

    var persistedContentState by remember(attachment.id, needsPersistedLoad) {
        mutableStateOf<ImageViewerContentState?>(null)
    }
    var isLoadingPersisted by remember(attachment.id, needsPersistedLoad) {
        mutableStateOf(needsPersistedLoad)
    }

    LaunchedEffect(attachment.id, needsPersistedLoad) {
        if (needsPersistedLoad && loadImageBytes != null) {
            isLoadingPersisted = true
            val bytes = runCatching { loadImageBytes(attachment.id) }.getOrNull()
            persistedContentState = resolveImageAttachmentContentFromBytes(bytes, resolvedMime)
            isLoadingPersisted = false
        }
    }

    val contentState: ImageViewerContentState? = if (needsPersistedLoad) {
        persistedContentState
    } else {
        remember(attachment) {
            resolveImageAttachmentContent(context, attachment)
        }
    }

    var scale by remember(attachment.id) { mutableFloatStateOf(1f) }
    var offsetX by remember(attachment.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(attachment.id) { mutableFloatStateOf(0f) }
    var asyncLoadError by remember(attachment.id) { mutableStateOf(false) }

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
                .padding(horizontal = 12.dp, vertical = 20.dp)
                .testTag("image_viewer_dialog"),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            border = CardDefaults.outlinedCardBorder().copy(
                brush = SolidColor(palette.accent.copy(alpha = 0.45f))
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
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
                                .background(palette.accent.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Image,
                                contentDescription = null,
                                tint = palette.accent,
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
                                modifier = Modifier.testTag("image_viewer_title")
                            )

                            val sizeLabel = if (attachment.sizeBytes >= 1024L) {
                                "${attachment.sizeBytes / 1024} KB"
                            } else if (attachment.sizeBytes > 0L) {
                                "${attachment.sizeBytes} B"
                            } else {
                                resolveAttachmentMimeType(attachment).uppercase(Locale.ROOT)
                            }
                            val zoomLabel = if (scale > 1.05f) {
                                "$sizeLabel • ${(scale * 100).toInt()}%"
                            } else {
                                sizeLabel
                            }
                            Text(
                                text = zoomLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("image_viewer_metadata")
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (scale > 1.01f || offsetX != 0f || offsetY != 0f) {
                            IconButton(
                                onClick = {
                                    scale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("image_viewer_reset_zoom_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ZoomOutMap,
                                    contentDescription = "Reset Zoom",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("image_viewer_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Image Viewer",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // Body
                when {
                    isLoadingPersisted || contentState == null -> {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Loading image...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    contentState is ImageViewerContentState.Error || asyncLoadError -> {
                        val errorMsg = (contentState as? ImageViewerContentState.Error)?.message
                            ?: "Unable to load image. The file may be missing or corrupted."
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(24.dp)
                                .testTag("image_viewer_error_state"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.BrokenImage,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = errorMsg,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    contentState is ImageViewerContentState.Loaded -> {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clipToBounds()
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.7f))
                                .pointerInput(attachment.id) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        val newScale = (scale * zoom).coerceIn(1f, 5f)
                                        scale = newScale
                                        if (newScale > 1f) {
                                            val maxOffset = 1000f * (newScale - 1f)
                                            offsetX = (offsetX + pan.x).coerceIn(-maxOffset, maxOffset)
                                            offsetY = (offsetY + pan.y).coerceIn(-maxOffset, maxOffset)
                                        } else {
                                            offsetX = 0f
                                            offsetY = 0f
                                        }
                                    }
                                }
                                .padding(12.dp)
                                .testTag("image_viewer_canvas"),
                            contentAlignment = Alignment.Center
                        ) {
                            val transformModifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offsetX,
                                    translationY = offsetY
                                )
                                .testTag("image_viewer_image")

                            if (contentState.bitmap != null) {
                                Image(
                                    bitmap = contentState.bitmap.asImageBitmap(),
                                    contentDescription = attachment.name,
                                    contentScale = ContentScale.Fit,
                                    modifier = transformModifier
                                )
                            } else {
                                AsyncImage(
                                    model = contentState.model,
                                    contentDescription = attachment.name,
                                    contentScale = ContentScale.Fit,
                                    onError = { asyncLoadError = true },
                                    modifier = transformModifier
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal sealed interface ExternalDocumentOpenResult {
    data class Launched(
        val intent: Intent,
        val resolvedMimeType: String,
        val contentUri: Uri,
        val forcedChooser: Boolean
    ) : ExternalDocumentOpenResult

    data class Error(
        val title: String,
        val message: String
    ) : ExternalDocumentOpenResult
}

internal fun sanitizeAttachmentFileName(rawName: String, resolvedMimeType: String): String {
    val defaultExt = when (resolvedMimeType) {
        MIME_PDF -> "pdf"
        MIME_DOC -> "doc"
        MIME_DOCX -> "docx"
        MIME_ODT -> "odt"
        MIME_PNG -> "png"
        MIME_JPEG -> "jpg"
        else -> "bin"
    }
    val cleaned = rawName
        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        .trim('_')
        .ifEmpty { "attachment.$defaultExt" }
    return if (cleaned.contains('.')) cleaned else "$cleaned.$defaultExt"
}

/**
 * Prepares a safe `content://` URI for an external document attachment (PDF, DOC, DOCX, ODT).
 *
 * - If the attachment contains `base64Data`, writes the decoded bytes into
 *   `context.cacheDir/shared_attachments/` and exposes them via [FileProvider].
 * - If the attachment references a `content://` URI, reads/copies its bytes into
 *   `shared_attachments` when accessible (or reuses the `content://` URI directly if valid).
 * - If the attachment references a `file://` URI or `extractedText`, writes to `shared_attachments`
 *   and returns a `content://` [FileProvider] URI so raw `file://` paths are never exposed.
 */
internal fun prepareShareableDocumentUri(
    context: Context,
    attachment: Attachment
): Result<Uri> {
    val resolvedMime = resolveAttachmentMimeType(attachment)
    val safeName = sanitizeAttachmentFileName("${attachment.id.take(8)}_${attachment.name}", resolvedMime)
    val sharedDir = File(context.cacheDir, "shared_attachments").apply { mkdirs() }
    val targetFile = File(sharedDir, safeName)
    val authority = "${context.packageName}.fileprovider"

    // 1. Base64-backed payload
    val base64 = attachment.base64Data
    if (!base64.isNullOrBlank()) {
        return try {
            val rawPayload = base64.substringAfter("base64,", base64)
            val decoded = Base64.decode(rawPayload, Base64.DEFAULT)
            if (decoded.isEmpty()) {
                Result.failure(IllegalArgumentException("The attachment file (${attachment.name}) is empty."))
            } else {
                targetFile.writeBytes(decoded)
                val uri = FileProvider.getUriForFile(context, authority, targetFile)
                Result.success(uri)
            }
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Unable to prepare attachment (${attachment.name}): ${e.localizedMessage ?: "corrupted data"}"))
        }
    }

    // 2. Existing URI (content:// or file://)
    val uriStr = attachment.uriString
    if (!uriStr.isNullOrBlank()) {
        return try {
            val parsedUri = Uri.parse(uriStr)
            when (parsedUri.scheme?.lowercase(Locale.ROOT)) {
                "content" -> {
                    val streamBytes = try {
                        context.contentResolver.openInputStream(parsedUri)?.use { it.readBytes() }
                    } catch (_: Exception) {
                        null
                    }
                    if (streamBytes != null) {
                        if (streamBytes.isEmpty()) {
                            return Result.failure(IllegalArgumentException("The attachment file (${attachment.name}) is empty."))
                        }
                        targetFile.writeBytes(streamBytes)
                        val providerUri = FileProvider.getUriForFile(context, authority, targetFile)
                        Result.success(providerUri)
                    } else if (!attachment.extractedText.isNullOrEmpty()) {
                        targetFile.writeBytes(attachment.extractedText.toByteArray(Charsets.UTF_8))
                        val providerUri = FileProvider.getUriForFile(context, authority, targetFile)
                        Result.success(providerUri)
                    } else {
                        Result.failure(IllegalArgumentException("Unable to read attachment (${attachment.name}). The file may have been moved or access expired."))
                    }
                }
                "file" -> {
                    val path = parsedUri.path
                    val sourceFile = if (!path.isNullOrBlank()) File(path) else null
                    if (sourceFile == null || !sourceFile.exists() || !sourceFile.canRead()) {
                        Result.failure(IllegalArgumentException("Unable to read attachment (${attachment.name}). The local file is missing."))
                    } else if (sourceFile.length() == 0L) {
                        Result.failure(IllegalArgumentException("The attachment file (${attachment.name}) is empty."))
                    } else {
                        sourceFile.copyTo(targetFile, overwrite = true)
                        val providerUri = FileProvider.getUriForFile(context, authority, targetFile)
                        Result.success(providerUri)
                    }
                }
                else -> Result.failure(IllegalArgumentException("Unsupported URI scheme for attachment (${attachment.name})."))
            }
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Unable to access attachment (${attachment.name})."))
        }
    }

    // 3. Fallback: extractedText bytes
    val textFallback = attachment.extractedText
    if (!textFallback.isNullOrEmpty()) {
        return try {
            targetFile.writeBytes(textFallback.toByteArray(Charsets.UTF_8))
            val uri = FileProvider.getUriForFile(context, authority, targetFile)
            Result.success(uri)
        } catch (_: Exception) {
            Result.failure(IllegalArgumentException("Unable to prepare temporary file for ${attachment.name}."))
        }
    }

    return Result.failure(IllegalArgumentException("Attachment content for ${attachment.name} is missing or unavailable."))
}

/**
 * Builds the Android [Intent] for opening a PDF, DOC, DOCX, or ODT attachment:
 * - Normal tap ([forceChooser] = false): standard `Intent.ACTION_VIEW` with `content://` data,
 *   exact MIME type, and `FLAG_GRANT_READ_URI_PERMISSION`, allowing Android to present the
 *   system resolver ("Just once" / "Always") or open the user's default handler.
 * - Long-press "Open with another app" ([forceChooser] = true): wraps the view intent in
 *   [Intent.createChooser] so the user can select a different compatible application even if
 *   a default handler was previously chosen.
 */
internal fun buildExternalDocumentIntent(
    contentUri: Uri,
    resolvedMimeType: String,
    forceChooser: Boolean = false,
    chooserTitle: String = "Open with another app"
): Intent {
    val baseViewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(contentUri, resolvedMimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        clipData = ClipData.newRawUri("", contentUri)
    }

    return if (forceChooser) {
        Intent.createChooser(baseViewIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        baseViewIntent
    }
}

private fun formatDocumentTypeLabel(mimeType: String): String {
    return when (mimeType) {
        MIME_PDF -> "PDF"
        MIME_DOC -> "Word (.doc)"
        MIME_DOCX -> "Word (.docx)"
        MIME_ODT -> "OpenDocument (.odt)"
        else -> "document"
    }
}

/**
 * Opens a supported external document attachment (`PDF`, `DOC`, `DOCX`, `ODT`) using an
 * installed compatible application on the user's device.
 */
internal fun openExternalDocument(
    context: Context,
    attachment: Attachment,
    forceChooser: Boolean = false,
    intentLauncher: (Intent) -> Unit = { launchIntent ->
        context.startActivity(launchIntent)
    }
): ExternalDocumentOpenResult {
    val resolvedMime = resolveAttachmentMimeType(attachment)
    val uriResult = prepareShareableDocumentUri(context, attachment)
    val contentUri = uriResult.getOrElse { error ->
        return ExternalDocumentOpenResult.Error(
            title = "Cannot Open Attachment",
            message = error.message ?: "Unable to read attachment file (${attachment.name})."
        )
    }

    val launchIntent = buildExternalDocumentIntent(
        contentUri = contentUri,
        resolvedMimeType = resolvedMime,
        forceChooser = forceChooser
    ).apply {
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    return try {
        intentLauncher(launchIntent)
        ExternalDocumentOpenResult.Launched(
            intent = launchIntent,
            resolvedMimeType = resolvedMime,
            contentUri = contentUri,
            forcedChooser = forceChooser
        )
    } catch (_: ActivityNotFoundException) {
        val docLabel = formatDocumentTypeLabel(resolvedMime)
        ExternalDocumentOpenResult.Error(
            title = "No Compatible App Installed",
            message = "No application installed on this device can open $docLabel files (${attachment.name}). Please install a compatible PDF or office document viewer."
        )
    } catch (_: SecurityException) {
        ExternalDocumentOpenResult.Error(
            title = "Permission Error",
            message = "Unable to grant read access for ${attachment.name} to the external application."
        )
    } catch (e: Exception) {
        ExternalDocumentOpenResult.Error(
            title = "Cannot Open Attachment",
            message = "Failed to open ${attachment.name}: ${e.localizedMessage ?: "Unknown error"}"
        )
    }
}

@Composable
internal fun ExternalDocumentErrorDialog(
    error: ExternalDocumentOpenResult.Error,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("external_doc_error_dialog"),
        icon = {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = palette.accent
            )
        },
        title = {
            Text(
                text = error.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("external_doc_error_title")
            )
        },
        text = {
            Text(
                text = error.message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("external_doc_error_message")
            )
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("external_doc_error_dismiss_button")
            ) {
                Text("OK", color = palette.accent, fontWeight = FontWeight.Bold)
            }
        }
    )
}
