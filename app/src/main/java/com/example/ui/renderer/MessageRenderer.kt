package com.example.ui.renderer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.compose.AsyncImage
import com.example.data.model.DiagramKind
import com.example.data.model.MessageBlock
import com.example.domain.ronova.WebImageResult
import com.example.domain.uitools.ChecklistStateStore
import com.example.localization.LocalAppStrings
import com.example.ui.components.WebImageViewerDialog
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaCrimsonMuted
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald
import kotlinx.coroutines.delay

/**
 * Determines whether a string's primary text direction should be Right-To-Left (Arabic/Hebrew)
 * using the Unicode Bidirectional Algorithm (first strong directional character).
 */
fun isRtlText(text: String): Boolean {
    if (text.isBlank()) return false
    for (ch in text) {
        val dir = Character.getDirectionality(ch)
        if (dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
            dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
        ) {
            return true
        }
        if (dir == Character.DIRECTIONALITY_LEFT_TO_RIGHT) {
            return false
        }
    }
    // Fallback: check if text contains any Arabic or Hebrew characters
    return text.any { ch ->
        ch in '\u0600'..'\u06FF' ||
        ch in '\u0750'..'\u077F' ||
        ch in '\u08A0'..'\u08FF' ||
        ch in '\uFB50'..'\uFDFF' ||
        ch in '\uFE70'..'\uFEFF' ||
        ch in '\u0590'..'\u05FF'
    }
}

/**
 * Root Message Renderer: Renders parsed blocks into a cohesive Compose layout.
 */
@Composable
fun MessageRenderer(
    blocks: List<MessageBlock>,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    messageKey: String = "",
    imageLoader: ImageLoader? = null,
    onImageClick: ((MessageBlock.ImageBlock) -> Unit)? = null
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blocks.forEachIndexed { blockIdx, block ->
            when (block) {
                is MessageBlock.Markdown -> MarkdownBlockView(content = block.content, textColor = textColor)
                is MessageBlock.Code -> CodeBlockView(block = block)
                is MessageBlock.Diagram -> DiagramCardView(kind = block.kind, rawCode = block.rawCode)
                is MessageBlock.Chart -> DiagramCardView(
                    kind = DiagramKind.CHART,
                    rawCode = DiagramHtmlBuilder.chartBlockToJson(block)
                )
                is MessageBlock.LatexBlock -> LatexBlockView(block = block)
                is MessageBlock.Table -> TableBlockView(block = block)
                is MessageBlock.Checklist -> ChecklistBlockView(
                    block = block,
                    messageKey = messageKey,
                    blockIndex = blockIdx
                )
                is MessageBlock.ImageBlock -> ImageBlockView(
                    block = block,
                    imageLoader = imageLoader,
                    onImageClick = onImageClick
                )
                is MessageBlock.Text -> {
                    val isRtl = isRtlText(block.content)
                    Text(
                        text = block.content,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                            textAlign = if (isRtl) TextAlign.Right else TextAlign.Left
                        ),
                        color = textColor,
                        lineHeight = 22.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                else -> {}
            }
        }
    }
}

/**
 * Code Block View: Always forced to LTR layout direction to avoid BiDi corruption.
 */
@Composable
fun CodeBlockView(block: MessageBlock.Code) {
    val strings = LocalAppStrings.current
    val clipboardManager = LocalClipboardManager.current
    var isCopied by remember { mutableStateOf(false) }

    LaunchedEffect(isCopied) {
        if (isCopied) {
            delay(2000)
            isCopied = false
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            shape = RoundedCornerShape(8.dp),
            colors = CardDefaults.cardColors(
                containerColor = SmokedCrimsonSlate
            ),
            border = CardDefaults.outlinedCardBorder().copy(
                brush = SolidColor(CrimsonBorderSubtle),
                width = 1.dp
            )
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header Bar: Language tag and Copy button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ElevatedCrimsonSlate)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = (block.language ?: "code").uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = RonovaCrimson,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                clipboardManager.setText(AnnotatedString(block.content))
                                isCopied = true
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (isCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                            contentDescription = strings.copy,
                            tint = if (isCopied) StatusSuccessEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isCopied) strings.copied else strings.copy,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isCopied) StatusSuccessEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    }
                }

                HorizontalDivider(color = CrimsonBorderSubtle, thickness = 0.5.dp)

                // Scrollable Code Content
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    SelectionContainer {
                        Text(
                            text = block.content,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = PaleSilverIvory,
                            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr)
                        )
                    }
                }
            }
        }
    }
}

/**
 * LaTeX Math Block View:
 * - Purple-framed display container (Requirement 3 & Fix B)
 * - Isolated in LTR layout direction to avoid BiDi character inversion in Arabic conversations
 * - Transforms notation to readable math representations with graceful fallback
 * - Copy button that preserves the exact original LaTeX source text
 */
@Composable
fun LatexBlockView(block: MessageBlock.LatexBlock) {
    val strings = LocalAppStrings.current
    val clipboardManager = LocalClipboardManager.current
    var isCopied by remember { mutableStateOf(false) }

    LaunchedEffect(isCopied) {
        if (isCopied) {
            delay(2000)
            isCopied = false
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .testTag("latex_block_card"),
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(
                containerColor = SmokedCrimsonSlate.copy(alpha = 0.92f)
            ),
            border = CardDefaults.outlinedCardBorder().copy(
                brush = SolidColor(RonovaCrimson.copy(alpha = 0.55f)),
                width = 1.dp
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                // Header: Formula badge and Copy button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Functions,
                            contentDescription = strings.equationBadge,
                            tint = RonovaCrimson,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = strings.equationBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = RonovaCrimson,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                clipboardManager.setText(AnnotatedString(block.content))
                                isCopied = true
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (isCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                            contentDescription = strings.copy,
                            tint = if (isCopied) StatusSuccessEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isCopied) strings.copied else strings.copy,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isCopied) StatusSuccessEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .testTag("latex_horizontal_scroll")
                ) {
                    SelectionContainer {
                        val renderedMath = remember(block.content) {
                            renderMathSymbols(block.content)
                        }
                        Text(
                            text = renderedMath,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                textDirection = TextDirection.Ltr,
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                                fontSize = 17.sp,
                                lineHeight = 26.sp
                            ),
                            color = PaleSilverIvory,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

private enum class InlineImageLoadState {
    LOADING,
    SUCCESS,
    ERROR
}

@Composable
fun ImageBlockView(
    block: MessageBlock.ImageBlock,
    imageLoader: ImageLoader? = null,
    onImageClick: ((MessageBlock.ImageBlock) -> Unit)? = null
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val resolvedLoader = imageLoader ?: remember(context) { ImageLoader(context) }
    var loadState by remember(block.url) { mutableStateOf(InlineImageLoadState.LOADING) }
    var showLocalZoomDialog by remember(block.url) { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable {
                if (onImageClick != null) {
                    onImageClick(block)
                } else {
                    showLocalZoomDialog = true
                }
            }
            .testTag("inline_markdown_image"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
        border = BorderStroke(0.75.dp, CrimsonBorderSubtle)
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp, max = 320.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ElevatedCrimsonSlate),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = block.url,
                    contentDescription = block.caption ?: "Inline web image",
                    imageLoader = resolvedLoader,
                    contentScale = ContentScale.FillWidth,
                    onLoading = { loadState = InlineImageLoadState.LOADING },
                    onSuccess = { loadState = InlineImageLoadState.SUCCESS },
                    onError = { loadState = InlineImageLoadState.ERROR },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                )

                if (loadState == InlineImageLoadState.LOADING) {
                    LinearProgressIndicator(
                        color = RonovaCrimson,
                        trackColor = ElevatedCrimsonSlate,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(3.dp)
                    )
                } else if (loadState == InlineImageLoadState.ERROR) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = StatusErrorCrimson,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = block.caption ?: "Unable to load image",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedAsh,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(AbyssObsidian.copy(alpha = 0.72f))
                        .border(0.5.dp, CrimsonBorderSubtle, CircleShape)
                        .padding(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ZoomIn,
                        contentDescription = strings.tapToZoom,
                        tint = PaleSilverIvory,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (!block.caption.isNullOrBlank()) {
                    val isRtl = isRtlText(block.caption)
                    Text(
                        text = block.caption,
                        style = MaterialTheme.typography.labelSmall.copy(
                            textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                            textAlign = if (isRtl) TextAlign.Right else TextAlign.Left
                        ),
                        color = PaleSilverIvory.copy(alpha = 0.88f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Text(
                        text = strings.tapToZoom,
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedAsh,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (showLocalZoomDialog) {
        WebImageViewerDialog(
            image = WebImageResult(
                title = block.caption ?: "Image",
                imageUrl = block.url,
                thumbnailUrl = block.url,
                sourceUrl = block.url
            ),
            imageLoader = resolvedLoader,
            onDismiss = { showLocalZoomDialog = false }
        )
    }
}

@Composable
fun ChecklistBlockView(
    block: MessageBlock.Checklist,
    messageKey: String = "",
    blockIndex: Int = 0,
    stateStore: ChecklistStateStore? = null
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val resolvedStore = stateStore ?: remember(context) { ChecklistStateStore.getInstance(context) }
    val fallbackSignature = remember(block.items) {
        block.items.joinToString("|") { it.text }
    }
    val checkedStates = remember(messageKey, blockIndex, block.items) {
        mutableStateMapOf<Int, Boolean>().apply {
            block.items.forEachIndexed { idx, item ->
                val storageKey = ChecklistStateStore.itemStorageKey(
                    messageKey = messageKey,
                    blockIndex = blockIndex,
                    itemId = item.id,
                    itemIndex = idx,
                    fallbackSignature = fallbackSignature
                )
                this[idx] = resolvedStore.isChecked(storageKey, item.checked)
            }
        }
    }

    fun toggleItem(idx: Int, nextChecked: Boolean) {
        val item = block.items.getOrNull(idx) ?: return
        checkedStates[idx] = nextChecked
        val storageKey = ChecklistStateStore.itemStorageKey(
            messageKey = messageKey,
            blockIndex = blockIndex,
            itemId = item.id,
            itemIndex = idx,
            fallbackSignature = fallbackSignature
        )
        resolvedStore.setChecked(storageKey, nextChecked)
    }

    val doneCount = block.items.indices.count { idx -> checkedStates[idx] ?: block.items[idx].checked }
    val totalCount = block.items.size
    val headerTitle = block.title?.takeIf { it.isNotBlank() } ?: strings.uiToolChecklist

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("ui_checklist_card"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
        border = BorderStroke(0.85.dp, CrimsonBorderSubtle)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ElevatedCrimsonSlate)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = PaleSilverIvory,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "$doneCount/$totalCount ${strings.checklistCompletedLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (doneCount == totalCount && totalCount > 0) StatusSuccessEmerald else HorizonFlare,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(RonovaCrimson.copy(alpha = 0.16f))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                        .testTag("checklist_progress_badge")
                )
            }

            HorizontalDivider(color = CrimsonBorderSubtle, thickness = 0.5.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                block.items.forEachIndexed { idx, item ->
                    val isChecked = checkedStates[idx] ?: item.checked
                    val isRtl = isRtlText(item.text)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { toggleItem(idx, !isChecked) }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("checklist_item_row_$idx"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Checkbox(
                            checked = isChecked,
                            onCheckedChange = { next -> toggleItem(idx, next) },
                            modifier = Modifier.testTag("checklist_checkbox_$idx"),
                            colors = CheckboxDefaults.colors(
                                checkedColor = RonovaCrimson,
                                uncheckedColor = HorizonFlare.copy(alpha = 0.8f),
                                checkmarkColor = Color.White
                            )
                        )
                        Text(
                            text = parseInlineMarkdown(item.text),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                                textAlign = if (isRtl) TextAlign.Right else TextAlign.Left,
                                textDecoration = if (isChecked) TextDecoration.LineThrough else TextDecoration.None
                            ),
                            color = if (isChecked) MutedAsh else PaleSilverIvory,
                            lineHeight = 20.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

private val HEADING_REGEX = Regex("""^(#{1,6})(?:\s+(.*))?$""")
private val NUMBERED_LIST_REGEX = Regex("""^\d+\.\s+.*""")
private val MATRIX_BEGIN_REGEX = Regex("""\\begin\{(matrix|pmatrix|bmatrix|vmatrix|aligned|align\*?|equation\*?|cases)\}""")
private val MATRIX_END_REGEX = Regex("""\\end\{(matrix|pmatrix|bmatrix|vmatrix|aligned|align\*?|equation\*?|cases)\}""")
private val TEXT_MACRO_REGEX = Regex("""\\(text|mathrm|mathbf|mathit|operatorname)\*?\{([^}]*)\}""")
private val MATH_FUNCTION_REGEXES = listOf(
    "arcsin", "arccos", "arctan",
    "sin", "cos", "tan", "cot", "sec", "csc",
    "ln", "log", "exp", "det", "lim", "max", "min", "sup", "inf"
).map { fn -> Regex("""\\$fn(?![a-zA-Z])""") to fn }
private val HAT_REGEX = Regex("""\\hat\{([a-zA-Z])\}""")
private val BAR_REGEX = Regex("""\\bar\{([a-zA-Z])\}""")
private val VEC_REGEX = Regex("""\\vec\{([a-zA-Z])\}""")
private val GROUPING_BRACE_REGEX = Regex("""(?<![a-zA-Z0-9\\])\{([^{}]+)\}""")
private val SUPERSCRIPT_BRACED_REGEX = Regex("""\^\{([^}]+)\}""")
private val SUPERSCRIPT_CHAR_REGEX = Regex("""\^([0-9a-zA-Z\+\-])""")
private val SUBSCRIPT_BRACED_REGEX = Regex("""_\{([^}]+)\}""")
private val SUBSCRIPT_CHAR_REGEX = Regex("""_([0-9a-zA-Z\+\-])""")
private val CURRENCY_AMOUNT_REGEX = Regex("""^\d+(\.\d{1,2})?$""")
private val CURRENCY_PROSE_REGEX = Regex(""".*\b(and|or|for|to|each|per|is|was|dollars?)\b.*""")

/**
 * Markdown Block View:
 * Fix C: Groups consecutive prose lines into whole paragraphs instead of per-line components.
 * This guarantees that Arabic paragraphs start at the right, wrap naturally, and do not oscillate
 * between left and right margins when mixed with numbers or English terms.
 */
@Composable
fun MarkdownBlockView(
    content: String,
    textColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val rawLines = content.lines()
        var i = 0

        while (i < rawLines.size) {
            val line = rawLines[i]
            val trimmed = line.trim()
            val headingMatch = HEADING_REGEX.matchEntire(trimmed)

            when {
                headingMatch != null -> {
                    val level = headingMatch.groupValues[1].length
                    val headingText = headingMatch.groupValues[2].trim()
                    if (headingText.isNotEmpty()) {
                        val isRtl = isRtlText(headingText)
                        val baseStyle = when (level) {
                            1 -> MaterialTheme.typography.headlineSmall
                            2 -> MaterialTheme.typography.titleLarge
                            3 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        }
                        val topPad = when (level) {
                            1 -> 8.dp
                            2 -> 6.dp
                            else -> 4.dp
                        }
                        val bottomPad = if (level == 1) 4.dp else 2.dp
                        Text(
                            text = parseInlineMarkdown(headingText),
                            style = baseStyle.copy(
                                fontWeight = FontWeight.Bold,
                                textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                                textAlign = if (isRtl) TextAlign.Right else TextAlign.Left
                            ),
                            color = textColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = topPad, bottom = bottomPad)
                        )
                    }
                    i++
                }
                trimmed.startsWith("> ") || trimmed == ">" -> {
                    val quoteText = trimmed.removePrefix(">").trim()
                    val isRtl = isRtlText(quoteText)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        horizontalArrangement = if (isRtl) Arrangement.End else Arrangement.Start,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isRtl) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(22.dp)
                                    .background(RonovaCrimson, RoundedCornerShape(2.dp))
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = parseInlineMarkdown(quoteText),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontStyle = FontStyle.Italic,
                                textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                                textAlign = if (isRtl) TextAlign.Right else TextAlign.Left
                            ),
                            color = textColor.copy(alpha = 0.85f),
                            lineHeight = 21.sp,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isRtl) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(22.dp)
                                    .background(RonovaCrimson, RoundedCornerShape(2.dp))
                            )
                        }
                    }
                    i++
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    val itemText = trimmed.substring(2).trim()
                    val isRtl = isRtlText(itemText)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isRtl) Arrangement.End else Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        if (!isRtl) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyLarge,
                                color = RonovaCrimson,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = parseInlineMarkdown(itemText),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                                textAlign = if (isRtl) TextAlign.Right else TextAlign.Left
                            ),
                            color = textColor,
                            lineHeight = 21.sp,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isRtl) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyLarge,
                                color = RonovaCrimson,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    i++
                }
                NUMBERED_LIST_REGEX.matches(trimmed) -> {
                    val dotIdx = trimmed.indexOf('.')
                    val num = trimmed.substring(0, dotIdx + 1)
                    val rest = trimmed.substring(dotIdx + 1).trim()
                    val isRtl = isRtlText(rest)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isRtl) Arrangement.End else Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        if (!isRtl) {
                            Text(
                                text = num,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = RonovaCrimson
                            )
                        }
                        Text(
                            text = parseInlineMarkdown(rest),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                                textAlign = if (isRtl) TextAlign.Right else TextAlign.Left
                            ),
                            color = textColor,
                            lineHeight = 21.sp,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isRtl) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = num,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = RonovaCrimson
                            )
                        }
                    }
                    i++
                }
                trimmed == "---" -> {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                    i++
                }
                trimmed.isBlank() -> {
                    i++
                }
                else -> {
                    // Group consecutive regular prose lines into a single paragraph.
                    // Always consume the current line first to guarantee forward progress on every iteration.
                    val paragraphLines = mutableListOf<String>()
                    paragraphLines.add(line)
                    i++
                    while (i < rawLines.size) {
                        val pLine = rawLines[i]
                        val pTrim = pLine.trim()
                        if (HEADING_REGEX.matches(pTrim) ||
                            pTrim.startsWith("> ") ||
                            pTrim == ">" ||
                            pTrim.startsWith("- ") ||
                            pTrim.startsWith("* ") ||
                            NUMBERED_LIST_REGEX.matches(pTrim) ||
                            pTrim == "---" ||
                            pTrim.isEmpty()
                        ) {
                            break
                        }
                        paragraphLines.add(pLine)
                        i++
                    }

                    if (paragraphLines.isNotEmpty()) {
                        val fullParagraph = paragraphLines.joinToString("\n")
                        val isRtl = isRtlText(fullParagraph)
                        Text(
                            text = parseInlineMarkdown(fullParagraph),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                                textAlign = if (isRtl) TextAlign.Right else TextAlign.Left
                            ),
                            color = textColor,
                            lineHeight = 22.sp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

/**
 * Transforms LaTeX math notation into clean, readable Unicode mathematical notation.
 * Covers fractions, square roots, superscripts, subscripts, Greek characters, operators,
 * logic, sets, and matrix environments.
 * Falls back to readable characters cleanly if not matched.
 */
fun renderMathSymbols(latex: String): String {
    if (latex.isBlank()) return ""

    var result = latex

    // 1. Matrix & alignment environments
    result = result
        .replace(MATRIX_BEGIN_REGEX, "")
        .replace(MATRIX_END_REGEX, "")
        .replace("\\\\", "\n")
        .replace("&", "   ")

    // 2. Text formatting macros (\text{...}, \mathrm{...})
    result = result.replace(TEXT_MACRO_REGEX) { it.groupValues[2] }

    // 3. Common mathematical functions (use negative lookahead so \inf does not clobber \infty)
    for ((fnRegex, fn) in MATH_FUNCTION_REGEXES) {
        result = result.replace(fnRegex, fn)
    }

    // 4. Operators and relations
    result = result
        .replace("\\times", "×")
        .replace("\\cdot", "·")
        .replace("\\div", "÷")
        .replace("\\pm", "±")
        .replace("\\mp", "∓")
        .replace("\\neq", "≠")
        .replace("\\leq", "≤")
        .replace("\\geq", "≥")
        .replace("\\approx", "≈")
        .replace("\\equiv", "≡")
        .replace("\\simeq", "≃")
        .replace("\\sim", "∼")
        .replace("\\propto", "∝")
        .replace("\\ll", "≪")
        .replace("\\gg", "≫")
        .replace("\\infty", "∞")
        .replace("\\sum", "∑")
        .replace("\\prod", "∏")
        .replace("\\coprod", "∐")
        .replace("\\iiint", "∭")
        .replace("\\iint", "∬")
        .replace("\\int", "∫")
        .replace("\\oint", "∮")
        .replace("\\partial", "∂")
        .replace("\\nabla", "∇")
        .replace("\\circ", "°")
        .replace("\\bullet", "•")
        .replace("\\oplus", "⊕")
        .replace("\\otimes", "⊗")

    // 5. Greek letters (lowercase & uppercase)
    result = result
        .replace("\\alpha", "α")
        .replace("\\beta", "β")
        .replace("\\gamma", "γ")
        .replace("\\delta", "δ")
        .replace("\\epsilon", "ε")
        .replace("\\varepsilon", "ε")
        .replace("\\zeta", "ζ")
        .replace("\\eta", "η")
        .replace("\\theta", "θ")
        .replace("\\vartheta", "θ")
        .replace("\\iota", "ι")
        .replace("\\kappa", "κ")
        .replace("\\lambda", "λ")
        .replace("\\mu", "μ")
        .replace("\\nu", "ν")
        .replace("\\xi", "ξ")
        .replace("\\pi", "π")
        .replace("\\varpi", "ϖ")
        .replace("\\rho", "ρ")
        .replace("\\varrho", "ϱ")
        .replace("\\sigma", "σ")
        .replace("\\varsigma", "ς")
        .replace("\\tau", "τ")
        .replace("\\upsilon", "υ")
        .replace("\\phi", "φ")
        .replace("\\varphi", "ϕ")
        .replace("\\chi", "χ")
        .replace("\\psi", "ψ")
        .replace("\\omega", "ω")
        .replace("\\Gamma", "Γ")
        .replace("\\Delta", "Δ")
        .replace("\\Theta", "Θ")
        .replace("\\Lambda", "Λ")
        .replace("\\Xi", "Ξ")
        .replace("\\Pi", "Π")
        .replace("\\Sigma", "Σ")
        .replace("\\Upsilon", "Υ")
        .replace("\\Phi", "Φ")
        .replace("\\Psi", "Ψ")
        .replace("\\Omega", "Ω")

    // 6. Fractions (\frac{A}{B}, \dfrac{A}{B})
    result = replaceFractions(result)

    // 7. Roots (\sqrt[n]{x}, \sqrt{x})
    result = replaceRoots(result)

    // 8. Superscripts & Subscripts
    result = replaceScripts(result)

    // 9. Parentheses & sizing macros
    result = result
        .replace("\\left(", "(")
        .replace("\\right)", ")")
        .replace("\\left[", "[")
        .replace("\\right]", "]")
        .replace("\\left\\{", "{")
        .replace("\\right\\}", "}")
        .replace("\\left|", "|")
        .replace("\\right|", "|")
        .replace("\\left.", "")
        .replace("\\right.", "")
        .replace("\\{", "{")
        .replace("\\}", "}")

    // 10. Sets and logic
    result = result
        .replace("\\in", "∈")
        .replace("\\notin", "∉")
        .replace("\\subset", "⊂")
        .replace("\\subseteq", "⊆")
        .replace("\\supset", "⊃")
        .replace("\\supseteq", "⊇")
        .replace("\\cup", "∪")
        .replace("\\cap", "∩")
        .replace("\\setminus", "\\")
        .replace("\\emptyset", "∅")
        .replace("\\forall", "∀")
        .replace("\\exists", "∃")
        .replace("\\nexists", "∄")
        .replace("\\neg", "¬")
        .replace("\\land", "∧")
        .replace("\\lor", "∨")

    // 11. Arrows
    result = result
        .replace("\\leftrightarrow", "↔")
        .replace("\\Leftrightarrow", "⇔")
        .replace("\\rightarrow", "→")
        .replace("\\leftarrow", "←")
        .replace("\\Rightarrow", "⇒")
        .replace("\\Leftarrow", "⇐")
        .replace("\\iff", "⇔")
        .replace("\\to", "→")
        .replace("\\mapsto", "↦")

    // 12. Spacing macros
    result = result
        .replace("\\qquad", "    ")
        .replace("\\quad", "  ")
        .replace("\\,", " ")
        .replace("\\;", " ")
        .replace("\\!", "")
        .replace("\\ ", " ")

    // 13. Accents
    result = result
        .replace(HAT_REGEX) { "${it.groupValues[1]}̂" }
        .replace(BAR_REGEX) { "${it.groupValues[1]}̄" }
        .replace(VEC_REGEX) { "${it.groupValues[1]}⃗" }

    // Strip syntax grouping braces that remain without creating malformed text
    result = result.replace(GROUPING_BRACE_REGEX) { it.groupValues[1] }

    return result.trim()
}

/**
 * Balanced extraction helper for LaTeX macro arguments with nested braces.
 */
private fun extractBracedArgument(text: String, startIdx: Int): Pair<String, Int>? {
    var idx = startIdx
    while (idx < text.length && text[idx].isWhitespace()) idx++
    if (idx >= text.length || text[idx] != '{') return null
    val contentStart = idx + 1
    var depth = 1
    idx++
    while (idx < text.length && depth > 0) {
        if (text[idx] == '{') depth++
        else if (text[idx] == '}') depth--
        idx++
    }
    if (depth == 0) {
        return Pair(text.substring(contentStart, idx - 1), idx)
    }
    return null
}

/**
 * Replaces \frac{A}{B} and \dfrac{A}{B} with clean (A)/(B) format.
 */
private fun replaceFractions(input: String): String {
    var text = input
    val fracTags = listOf("\\frac", "\\dfrac", "\\tfrac")

    for (tag in fracTags) {
        var idx = text.indexOf(tag)
        while (idx != -1) {
            val numArg = extractBracedArgument(text, idx + tag.length)
            if (numArg != null) {
                val denArg = extractBracedArgument(text, numArg.second)
                if (denArg != null) {
                    val numRendered = renderMathSymbols(numArg.first)
                    val denRendered = renderMathSymbols(denArg.first)
                    val formatted = "($numRendered) / ($denRendered)"
                    text = text.substring(0, idx) + formatted + text.substring(denArg.second)
                    idx = text.indexOf(tag, idx + formatted.length)
                    continue
                }
            }
            idx = text.indexOf(tag, idx + tag.length)
        }
    }
    return text
}

/**
 * Replaces \sqrt[n]{x} and \sqrt{x} with √(x) representations.
 */
private fun replaceRoots(input: String): String {
    var text = input
    val tag = "\\sqrt"
    var idx = text.indexOf(tag)

    while (idx != -1) {
        var cursor = idx + tag.length
        while (cursor < text.length && text[cursor].isWhitespace()) cursor++

        if (cursor < text.length && text[cursor] == '[') {
            val closeBracket = text.indexOf(']', cursor)
            if (closeBracket != -1) {
                val nIndex = text.substring(cursor + 1, closeBracket).trim()
                val bodyArg = extractBracedArgument(text, closeBracket + 1)
                if (bodyArg != null) {
                    val formatted = "${toSuperscript(nIndex)}√(${renderMathSymbols(bodyArg.first)})"
                    text = text.substring(0, idx) + formatted + text.substring(bodyArg.second)
                    idx = text.indexOf(tag, idx + formatted.length)
                    continue
                }
            }
        }

        val bodyArg = extractBracedArgument(text, cursor)
        if (bodyArg != null) {
            val formatted = "√(${renderMathSymbols(bodyArg.first)})"
            text = text.substring(0, idx) + formatted + text.substring(bodyArg.second)
            idx = text.indexOf(tag, idx + formatted.length)
            continue
        }

        // Single character sqrt e.g. \sqrt x
        if (cursor < text.length && text[cursor] != '{') {
            text = text.substring(0, idx) + "√" + text.substring(cursor)
            idx = text.indexOf(tag, idx + 1)
            continue
        }

        idx = text.indexOf(tag, idx + tag.length)
    }
    return text
}

/**
 * Converts superscripts and subscripts to clean Unicode representations where feasible.
 */
private fun replaceScripts(input: String): String {
    var text = input

    // Handle ^{...}
    text = text.replace(SUPERSCRIPT_BRACED_REGEX) { match ->
        val inner = match.groupValues[1]
        val converted = toSuperscript(inner)
        if (converted != inner) converted else "^($inner)"
    }

    // Handle single char ^x
    text = text.replace(SUPERSCRIPT_CHAR_REGEX) { match ->
        toSuperscript(match.groupValues[1])
    }

    // Handle _{...}
    text = text.replace(SUBSCRIPT_BRACED_REGEX) { match ->
        val inner = match.groupValues[1]
        val converted = toSubscript(inner)
        if (converted != inner) converted else "_($inner)"
    }

    // Handle single char _x
    text = text.replace(SUBSCRIPT_CHAR_REGEX) { match ->
        toSubscript(match.groupValues[1])
    }

    return text
}

private fun toSuperscript(str: String): String {
    val map = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
        'n' to 'ⁿ', 'i' to 'ⁱ', 'x' to 'ˣ', 'y' to 'ʸ', 't' to 'ᵗ'
    )
    if (str.all { map.containsKey(it) }) {
        return str.map { map[it] ?: it }.joinToString("")
    }
    return str
}

private fun toSubscript(str: String): String {
    val map = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
        'a' to 'ₐ', 'e' to 'ₑ', 'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ',
        'm' to 'ₘ', 'n' to 'ₙ', 'p' to 'ₚ', 's' to 'ₛ', 't' to 'ₜ',
        'x' to 'ₓ'
    )
    if (str.all { map.containsKey(it) }) {
        return str.map { map[it] ?: it }.joinToString("")
    }
    return str
}

/**
 * Parses inline formatting: **bold**, *italic*, `code`, \(inline math\), and $inline math$
 * Carefully guards against plain currency (e.g. $50, $100 and $200).
 */
fun parseInlineMarkdown(text: String): AnnotatedString {
    return buildAnnotatedString {
        var cursor = 0
        while (cursor < text.length) {
            when {
                // Bold: **text**
                text.startsWith("**", cursor) -> {
                    val end = text.indexOf("**", cursor + 2)
                    if (end != -1) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(text.substring(cursor + 2, end))
                        }
                        cursor = end + 2
                    } else {
                        append(text[cursor])
                        cursor++
                    }
                }
                // Inline Code: `code`
                text.startsWith("`", cursor) -> {
                    val end = text.indexOf("`", cursor + 1)
                    if (end != -1) {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = RonovaCrimsonMuted.copy(alpha = 0.35f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        ) {
                            append(" ${text.substring(cursor + 1, end)} ")
                        }
                        cursor = end + 1
                    } else {
                        append(text[cursor])
                        cursor++
                    }
                }
                // Italic: *text*
                text.startsWith("*", cursor) -> {
                    val end = text.indexOf("*", cursor + 1)
                    if (end != -1) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(text.substring(cursor + 1, end))
                        }
                        cursor = end + 1
                    } else {
                        append(text[cursor])
                        cursor++
                    }
                }
                // Inline Math: \(...\)
                text.startsWith("\\(", cursor) -> {
                    val end = text.indexOf("\\)", cursor + 2)
                    if (end != -1) {
                        val inner = text.substring(cursor + 2, end).trim()
                        val rendered = renderMathSymbols(inner)
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                                color = HorizonFlare
                            )
                        ) {
                            append(rendered)
                        }
                        cursor = end + 2
                    } else {
                        append(text[cursor])
                        cursor++
                    }
                }
                // Inline Math: $math$ (guarded against currency $50 and escaped \$)
                text.startsWith("$", cursor) &&
                    !text.startsWith("$$", cursor) &&
                    (cursor == 0 || text[cursor - 1] != '\\') -> {
                    val nextNewline = text.indexOf('\n', cursor + 1).let { if (it == -1) text.length else it }
                    val end = text.indexOf('$', cursor + 1)
                    if (end != -1 && end < nextNewline && end > cursor + 1) {
                        val inner = text.substring(cursor + 1, end)
                        // Verify this is not currency like $50 or $10.50
                        val isCurrency = CURRENCY_AMOUNT_REGEX.matches(inner) ||
                            (inner.startsWith(" ") || inner.endsWith(" ")) ||
                            CURRENCY_PROSE_REGEX.matches(inner)

                        if (!isCurrency) {
                            val rendered = renderMathSymbols(inner.trim())
                            withStyle(
                                SpanStyle(
                                    fontFamily = FontFamily.Serif,
                                    fontStyle = FontStyle.Italic,
                                    color = HorizonFlare
                                )
                            ) {
                                append(rendered)
                            }
                            cursor = end + 1
                        } else {
                            append(text[cursor])
                            cursor++
                        }
                    } else {
                        append(text[cursor])
                        cursor++
                    }
                }
                else -> {
                    append(text[cursor])
                    cursor++
                }
            }
        }
    }
}

const val USER_MESSAGE_MAX_COLLAPSED_LINES = 4
const val USER_MESSAGE_COLLAPSE_CHAR_THRESHOLD = 160

/**
 * Determines whether a submitted user message exceeds the compact display threshold
 * (4 visible lines or 160 rendered prose characters) and should show expand/collapse controls.
 */
fun isUserMessageCollapsible(
    content: String,
    blocks: List<MessageBlock> = MessageParser.parse(content)
): Boolean {
    if (content.isBlank()) return false
    if (blocks.isEmpty()) {
        return content.lines().size > USER_MESSAGE_MAX_COLLAPSED_LINES ||
            content.length > USER_MESSAGE_COLLAPSE_CHAR_THRESHOLD
    }

    var effectiveLines = 0
    var renderedCharCount = 0

    for (block in blocks) {
        when (block) {
            is MessageBlock.Markdown -> {
                val lines = block.content.lines()
                effectiveLines += lines.size
                val parsedText = parseInlineMarkdown(block.content).text
                renderedCharCount += parsedText.length
            }
            is MessageBlock.LatexBlock -> {
                val mathLines = renderMathSymbols(block.content)
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                effectiveLines += mathLines.size.coerceAtLeast(1)
                renderedCharCount += mathLines.sumOf { it.length }
            }
            is MessageBlock.Code -> {
                val lines = block.content.lines()
                effectiveLines += lines.size
                renderedCharCount += block.content.length
            }
            is MessageBlock.Diagram -> {
                val lines = block.rawCode.lines()
                effectiveLines += lines.size.coerceAtLeast(3)
                renderedCharCount += block.rawCode.length
            }
            is MessageBlock.Table -> {
                effectiveLines += 1 + block.rows.size
                renderedCharCount += block.columns.sumOf { it.length } +
                    block.rows.sumOf { row -> row.sumOf { it.length } }
            }
            is MessageBlock.Checklist -> {
                effectiveLines += block.items.size.coerceAtLeast(1)
                renderedCharCount += block.items.sumOf { it.text.length }
            }
            is MessageBlock.ImageBlock -> {
                effectiveLines += 2
            }
            is MessageBlock.Text -> {
                val lines = block.content.lines()
                effectiveLines += lines.size
                renderedCharCount += block.content.length
            }
            else -> {}
        }
    }

    return effectiveLines > USER_MESSAGE_MAX_COLLAPSED_LINES ||
        renderedCharCount > USER_MESSAGE_COLLAPSE_CHAR_THRESHOLD
}

/**
 * Builds a LaTeX-aware and inline-markdown-formatted AnnotatedString preview
 * for collapsed user messages so mathematical symbols and inline expressions
 * render cleanly within the 4-line collapsed preview.
 */
fun buildCollapsedUserMessagePreview(blocks: List<MessageBlock>): AnnotatedString {
    return buildAnnotatedString {
        var isFirstLine = true
        fun appendLineBreakIfNeeded() {
            if (!isFirstLine) {
                append("\n")
            }
            isFirstLine = false
        }

        for (block in blocks) {
            when (block) {
                is MessageBlock.Markdown -> {
                    for (rawLine in block.content.lines()) {
                        appendLineBreakIfNeeded()
                        val trimmed = rawLine.trim()
                        val headingMatch = HEADING_REGEX.matchEntire(trimmed)
                        if (headingMatch != null) {
                            val headingText = headingMatch.groupValues[2].trim()
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                                append(parseInlineMarkdown(headingText))
                            }
                        } else {
                            append(parseInlineMarkdown(rawLine))
                        }
                    }
                }
                is MessageBlock.LatexBlock -> {
                    val renderedMath = renderMathSymbols(block.content)
                    val mathLines = renderedMath.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    for (mLine in mathLines) {
                        appendLineBreakIfNeeded()
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                                color = HorizonFlare
                            )
                        ) {
                            append(mLine)
                        }
                    }
                }
                is MessageBlock.Code -> {
                    for (cLine in block.content.lines()) {
                        appendLineBreakIfNeeded()
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = RonovaCrimsonMuted.copy(alpha = 0.35f),
                                fontSize = 13.sp
                            )
                        ) {
                            append(cLine)
                        }
                    }
                }
                is MessageBlock.Diagram -> {
                    appendLineBreakIfNeeded()
                    append("[${block.kind.badgeLabel}]")
                    for (cLine in block.rawCode.lines().take(3)) {
                        appendLineBreakIfNeeded()
                        append(cLine)
                    }
                }
                is MessageBlock.Table -> {
                    appendLineBreakIfNeeded()
                    append(block.columns.joinToString(" | "))
                    for (row in block.rows) {
                        appendLineBreakIfNeeded()
                        append(row.joinToString(" | "))
                    }
                }
                is MessageBlock.Checklist -> {
                    if (!block.title.isNullOrBlank()) {
                        appendLineBreakIfNeeded()
                        append(block.title)
                    }
                    for (item in block.items) {
                        appendLineBreakIfNeeded()
                        append(if (item.checked) "[x] ${item.text}" else "[ ] ${item.text}")
                    }
                }
                is MessageBlock.Text -> {
                    for (tLine in block.content.lines()) {
                        appendLineBreakIfNeeded()
                        append(tLine)
                    }
                }
                else -> {}
            }
        }
    }
}

/**
 * Markdown Table View
 */
@Composable
fun TableBlockView(block: MessageBlock.Table) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Header Row
                Row(
                    modifier = Modifier.background(RonovaCrimson.copy(alpha = 0.15f), RoundedCornerShape(4.dp)),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    block.columns.forEach { col ->
                        val isRtl = isRtlText(col)
                        Text(
                            text = col,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                                textAlign = if (isRtl) TextAlign.Right else TextAlign.Left
                            ),
                            color = RonovaCrimson,
                            modifier = Modifier
                                .widthIn(min = 90.dp)
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // Data Rows
                block.rows.forEach { row ->
                    Row(
                        modifier = Modifier.padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        row.forEachIndexed { idx, cell ->
                            val isRtl = isRtlText(cell)
                            Text(
                                text = cell,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    textDirection = if (isRtl) TextDirection.Rtl else TextDirection.Ltr,
                                    textAlign = if (isRtl) TextAlign.Right else TextAlign.Left
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .widthIn(min = 90.dp)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
