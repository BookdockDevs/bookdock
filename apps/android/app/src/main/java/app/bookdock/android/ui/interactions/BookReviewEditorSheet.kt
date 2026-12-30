package app.bookdock.android.ui.interactions

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.FormatStrikethrough
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardHide
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.DeviceBookReview
import app.bookdock.android.model.InstanceReview
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.model.ReviewBodyFormat
import app.bookdock.android.model.ReviewComposer
import app.bookdock.android.model.ReviewDraft
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ReviewEditorMode {
    data class Device(val existing: DeviceBookReview?) : ReviewEditorMode
    data class Server(
        val bookVersionId: String,
        val composer: ReviewComposer,
        val existing: InstanceReview?,
    ) : ReviewEditorMode
}

/**
 * Full review composer & Markdown editor mirroring iOS `BookReviewEditorSheet`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookReviewEditorSheet(
    mode: ReviewEditorMode,
    onSave: suspend (ReviewDraft) -> Result<Unit>,
    onUploadImage: (suspend (draftId: String, targetId: String?, file: File, fileName: String, mimeType: String) -> Result<String>)? = null,
    onCancelDraft: (suspend (draftId: String) -> Unit)? = null,
    loadContentImage: (suspend (String) -> ByteArray?)? = null,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    val isEditing = when (mode) {
        is ReviewEditorMode.Device -> mode.existing != null
        is ReviewEditorMode.Server -> mode.existing != null
    }
    val draftId = remember { UUID.randomUUID().toString() }
    var rating by remember {
        mutableStateOf(
            when (mode) {
                is ReviewEditorMode.Device -> mode.existing?.rating
                is ReviewEditorMode.Server -> mode.existing?.rating
            },
        )
    }
    var title by remember {
        mutableStateOf(
            when (mode) {
                is ReviewEditorMode.Device -> mode.existing?.title.orEmpty()
                is ReviewEditorMode.Server -> mode.existing?.title.orEmpty()
            },
        )
    }
    var bodyField by remember {
        val initial = when (mode) {
            is ReviewEditorMode.Device -> mode.existing?.body.orEmpty()
            is ReviewEditorMode.Server -> mode.existing?.body.orEmpty()
        }
        mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    }
    var bodyFormat by remember {
        mutableStateOf(
            when (mode) {
                is ReviewEditorMode.Device -> mode.existing?.bodyFormat ?: ReviewBodyFormat.MARKDOWN
                is ReviewEditorMode.Server -> mode.existing?.bodyFormat ?: ReviewBodyFormat.MARKDOWN
            },
        )
    }
    var visibility by remember {
        mutableStateOf(
            when (mode) {
                is ReviewEditorMode.Device -> ReaderVisibility.PRIVATE
                is ReviewEditorMode.Server -> mode.existing?.visibility ?: mode.composer.defaultVisibility
            },
        )
    }
    var visibilityTouched by remember { mutableStateOf(false) }
    var visibilityMenuOpen by remember { mutableStateOf(false) }
    var isPreviewing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var uploadingImage by remember { mutableStateOf(false) }
    var hasUploadedImages by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val canUploadImage = bodyFormat == ReviewBodyFormat.MARKDOWN &&
        mode is ReviewEditorMode.Server &&
        onUploadImage != null
    val trimmedTitle = title.trim()
    val trimmedBody = bodyField.text.trim()
    val canSubmit = trimmedTitle.length <= ReviewDraft.MAX_TITLE_UTF16 &&
        bodyField.text.length <= ReviewDraft.MAX_BODY_UTF16 &&
        (rating != null || trimmedBody.isNotEmpty()) &&
        !uploadingImage && !saving
    val showSourceVisibility = mode is ReviewEditorMode.Server && mode.composer.anchor == "source"
    val showFooterBar = showSourceVisibility || bodyFormat == ReviewBodyFormat.PLAIN ||
        uploadingImage || bodyField.text.length > 80_000

    val boldPlaceholder = stringResource(R.string.review_placeholder_bold)
    val italicPlaceholder = stringResource(R.string.review_placeholder_italic)
    val strikePlaceholder = stringResource(R.string.review_placeholder_strike)
    val linkPlaceholder = stringResource(R.string.review_placeholder_link)
    val saveFailedFallback = stringResource(R.string.archive_save_failed)

    fun cancelAndDismiss() {
        if (saving) return
        if (hasUploadedImages && onCancelDraft != null) {
            scope.launch { onCancelDraft(draftId) }
        }
        onDismiss()
    }

    fun applyEdit(newText: String, selection: TextRange) {
        bodyField = TextFieldValue(newText, selection)
    }

    fun wrapSelection(prefix: String, suffix: String, placeholder: String) {
        val text = bodyField.text
        val start = bodyField.selection.min.coerceIn(0, text.length)
        val end = bodyField.selection.max.coerceIn(start, text.length)
        val selected = if (end > start) text.substring(start, end) else placeholder
        val updated = text.replaceRange(start, end, prefix + selected + suffix)
        applyEdit(updated, TextRange(start + prefix.length, start + prefix.length + selected.length))
    }

    fun toggleLinePrefix(prefix: String) {
        val text = bodyField.text
        val cursor = bodyField.selection.start.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)).let { if (cursor == 0 || it < 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
        val line = text.substring(lineStart, lineEnd)
        val (replacement, nextCursor) = if (line.startsWith(prefix)) {
            line.removePrefix(prefix) to (cursor - prefix.length).coerceAtLeast(lineStart)
        } else {
            (prefix + line) to (cursor + prefix.length)
        }
        applyEdit(text.replaceRange(lineStart, lineEnd, replacement), TextRange(nextCursor))
    }

    fun cycleHeading() {
        val text = bodyField.text
        val cursor = bodyField.selection.start.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)).let { if (cursor == 0 || it < 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
        val line = text.substring(lineStart, lineEnd)
        val (nextLine, delta) = when {
            line.startsWith("### ") -> line.drop(4) to -4
            line.startsWith("## ") -> "### ${line.drop(3)}" to 1
            line.startsWith("# ") -> "## ${line.drop(2)}" to 1
            else -> "# $line" to 2
        }
        applyEdit(text.replaceRange(lineStart, lineEnd, nextLine), TextRange((cursor + delta).coerceAtLeast(lineStart)))
    }

    fun insertAtCursor(snippet: String) {
        val text = bodyField.text
        val start = bodyField.selection.min.coerceIn(0, text.length)
        val end = bodyField.selection.max.coerceIn(start, text.length)
        val leading = if (start > 0 && text[start - 1] != '\n') "\n\n" else ""
        val insertion = "$leading$snippet\n"
        applyEdit(text.replaceRange(start, end, insertion), TextRange(start + insertion.length))
    }

    val imageTooLargeMsg = stringResource(R.string.idea_image_limit_hint)
    val imageInvalidMsg = stringResource(R.string.review_load_failed)
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val uploader = onUploadImage ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        val serverMode = mode as? ReviewEditorMode.Server ?: return@rememberLauncherForActivityResult
        uploadingImage = true
        errorMessage = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalArgumentException(imageInvalidMsg)
                    if (raw.isEmpty()) throw IllegalArgumentException(imageInvalidMsg)
                    val detected = detectReviewImageFormat(raw)
                    val (bytes, ext, mime) = if (detected != null) {
                        Triple(raw, detected.first, detected.second)
                    } else {
                        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size)
                            ?: throw IllegalArgumentException(imageInvalidMsg)
                        val jpeg = try {
                            ByteArrayOutputStream().use { out ->
                                check(decoded.compress(Bitmap.CompressFormat.JPEG, 88, out)) { imageInvalidMsg }
                                out.toByteArray()
                            }
                        } finally {
                            decoded.recycle()
                        }
                        Triple(jpeg, "jpg", "image/jpeg")
                    }
                    if (bytes.size > 5 * 1024 * 1024) {
                        throw IllegalArgumentException(imageTooLargeMsg)
                    }
                    val tempFile = File(context.cacheDir, "review-upload-${UUID.randomUUID()}.$ext")
                    try {
                        tempFile.writeBytes(bytes)
                        uploader(draftId, serverMode.existing?.id, tempFile, "review-image.$ext", mime).getOrThrow()
                    } finally {
                        tempFile.delete()
                    }
                }
            }
            uploadingImage = false
            result.onSuccess { url ->
                hasUploadedImages = true
                insertAtCursor("![]($url)")
            }.onFailure { err ->
                errorMessage = err.message ?: imageInvalidMsg
            }
        }
    }

    BookdockSheet(
        onDismissRequest = ::cancelAndDismiss,
        containerColor = colors.surface,
    ) {
        Column(modifier = Modifier.fillMaxSize().imePadding()) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.5.sp,
                    color = if (saving) colors.inkTertiary else colors.ink,
                    modifier = Modifier
                        .clickable(enabled = !saving, role = Role.Button) { cancelAndDismiss() }
                        .padding(vertical = 4.dp, horizontal = 4.dp),
                )
                Text(
                    text = stringResource(if (isEditing) R.string.review_edit else R.string.review_write),
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                if (bodyFormat == ReviewBodyFormat.MARKDOWN) {
                    val desc = stringResource(if (isPreviewing) R.string.review_back_to_editor else R.string.review_preview)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) {
                                if (!isPreviewing) keyboard?.hide()
                                isPreviewing = !isPreviewing
                            }
                            .semantics { contentDescription = desc },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isPreviewing) Icons.Outlined.Edit else Icons.Outlined.Visibility,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                }
                Text(
                    text = stringResource(R.string.action_save),
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSubmit) androidx.compose.ui.graphics.Color(0xFF0A84FF) else colors.inkTertiary,
                    modifier = Modifier
                        .clickable(enabled = canSubmit, role = Role.Button) {
                            val effectiveVisibility = if (mode is ReviewEditorMode.Server &&
                                mode.composer.anchor == "source" &&
                                mode.composer.canPublishShared
                            ) {
                                if (visibilityTouched) visibility else (mode.existing?.visibility ?: visibility)
                            } else {
                                ReaderVisibility.PRIVATE
                            }
                            val draft = ReviewDraft(
                                rating = rating,
                                title = trimmedTitle.ifEmpty { null },
                                body = if (trimmedBody.isEmpty()) null else bodyField.text,
                                bodyFormat = bodyFormat,
                                visibility = effectiveVisibility,
                                attachmentDraftId = if (hasUploadedImages) draftId else null,
                            )
                            saving = true
                            errorMessage = null
                            scope.launch {
                                val res = onSave(draft)
                                saving = false
                                if (res.isSuccess) {
                                    hasUploadedImages = false
                                    onDismiss()
                                } else {
                                    errorMessage = res.exceptionOrNull()?.message ?: saveFailedFallback
                                }
                            }
                        }
                        .padding(vertical = 4.dp, horizontal = 4.dp),
                )
            }

            HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)

            // Rating row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.review_rating),
                    fontSize = 14.sp,
                    color = colors.inkSecondary,
                )
                StarRatingView(
                    rating = rating,
                    starSize = 24.dp,
                    onRatingChange = { rating = it },
                )
                Spacer(modifier = Modifier.weight(1f))
                if (rating != null) {
                    Text(
                        text = stringResource(R.string.review_clear_rating),
                        fontSize = 12.5.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier
                            .clickable(role = Role.Button) { rating = null }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }

            HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage.orEmpty(),
                    fontSize = 13.sp,
                    color = colors.destructive,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
                HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)
            }

            if (isPreviewing) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (trimmedTitle.isNotEmpty()) {
                        Text(
                            text = trimmedTitle,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.ink,
                        )
                    }
                    if (trimmedBody.isEmpty()) {
                        Text(
                            text = stringResource(R.string.review_no_body),
                            fontSize = 14.sp,
                            color = colors.inkTertiary,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    } else {
                        MarkdownBlockView(
                            content = bodyField.text,
                            fontSize = 15.5.sp,
                            loadContentImage = loadContentImage,
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(top = 14.dp, bottom = 6.dp),
                    ) {
                        if (title.isEmpty()) {
                            Text(
                                text = stringResource(R.string.review_title_optional),
                                fontSize = 19.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.inkTertiary,
                            )
                        }
                        BasicTextField(
                            value = title,
                            onValueChange = { title = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontSize = 19.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                            ),
                            cursorBrush = SolidColor(colors.ink),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        if (bodyField.text.isEmpty()) {
                            Text(
                                text = stringResource(R.string.review_body_placeholder),
                                fontSize = 15.5.sp,
                                color = colors.inkTertiary,
                            )
                        }
                        BasicTextField(
                            value = bodyField,
                            onValueChange = { bodyField = it },
                            textStyle = TextStyle(
                                fontSize = 15.5.sp,
                                lineHeight = 24.sp,
                                color = colors.ink,
                            ),
                            cursorBrush = SolidColor(colors.ink),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp),
                        )
                    }
                }

                // Markdown quick toolbar
                if (bodyFormat == ReviewBodyFormat.MARKDOWN) {
                    HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdToolButton(Icons.Outlined.Title, R.string.review_md_heading) { cycleHeading() }
                            MdToolButton(Icons.Outlined.FormatBold, R.string.review_md_bold) {
                                wrapSelection("**", "**", boldPlaceholder)
                            }
                            MdToolButton(Icons.Outlined.FormatItalic, R.string.review_md_italic) {
                                wrapSelection("*", "*", italicPlaceholder)
                            }
                            MdToolButton(Icons.Outlined.FormatStrikethrough, R.string.review_md_strike) {
                                wrapSelection("~~", "~~", strikePlaceholder)
                            }
                            MdToolButton(Icons.Outlined.FormatQuote, R.string.review_md_quote) { toggleLinePrefix("> ") }
                            MdToolButton(Icons.AutoMirrored.Outlined.FormatListBulleted, R.string.review_md_bullet) { toggleLinePrefix("- ") }
                            MdToolButton(Icons.Outlined.FormatListNumbered, R.string.review_md_numbered) { toggleLinePrefix("1. ") }
                            MdToolButton(Icons.Outlined.Link, R.string.review_md_link) {
                                val text = bodyField.text
                                val start = bodyField.selection.min.coerceIn(0, text.length)
                                val end = bodyField.selection.max.coerceIn(start, text.length)
                                val label = if (end > start) text.substring(start, end) else linkPlaceholder
                                val inserted = "[$label](https://)"
                                val urlStart = start + label.length + 3
                                applyEdit(text.replaceRange(start, end, inserted), TextRange(urlStart, urlStart + 8))
                            }
                            MdToolButton(Icons.Outlined.Code, R.string.review_md_code) {
                                wrapSelection("`", "`", "code")
                            }
                            if (canUploadImage) {
                                MdToolButton(Icons.Outlined.Image, R.string.review_md_image) {
                                    if (uploadingImage) return@MdToolButton
                                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                }
                            }
                        }
                        MdToolButton(Icons.Outlined.KeyboardHide, R.string.reader_css_hide_keyboard) {
                            keyboard?.hide()
                        }
                    }
                }
            }

            if (showFooterBar) {
                HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (showSourceVisibility && mode is ReviewEditorMode.Server) {
                        Box {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(colors.surfaceMuted)
                                    .clickable(role = Role.Button) { visibilityMenuOpen = true }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = if (visibility == ReaderVisibility.PRIVATE) Icons.Outlined.Lock else Icons.Outlined.Public,
                                    contentDescription = null,
                                    tint = colors.inkSecondary,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = stringResource(
                                        if (visibility == ReaderVisibility.PRIVATE) R.string.review_visibility_private_desc
                                        else R.string.review_visibility_shared_desc,
                                    ),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.inkSecondary,
                                )
                            }
                            BookdockPopupMenu(
                                expanded = visibilityMenuOpen,
                                onDismissRequest = { visibilityMenuOpen = false },
                            ) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.review_visibility_private),
                                    selected = visibility == ReaderVisibility.PRIVATE,
                                    onClick = {
                                        visibility = ReaderVisibility.PRIVATE
                                        visibilityTouched = true
                                        visibilityMenuOpen = false
                                    },
                                )
                                if (mode.composer.canPublishShared) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.review_visibility_shared),
                                        selected = visibility == ReaderVisibility.SHARED,
                                        onClick = {
                                            visibility = ReaderVisibility.SHARED
                                            visibilityTouched = true
                                            visibilityMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (bodyFormat == ReviewBodyFormat.PLAIN) {
                        Text(
                            text = stringResource(R.string.review_convert_markdown),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                            modifier = Modifier
                                .clickable(role = Role.Button) { bodyFormat = ReviewBodyFormat.MARKDOWN }
                                .padding(vertical = 2.dp),
                        )
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    if (uploadingImage) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CircularProgressIndicator(strokeWidth = 1.5.dp, color = colors.inkSecondary, modifier = Modifier.size(12.dp))
                            Text(
                                text = stringResource(R.string.review_uploading_image),
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                            )
                        }
                    } else if (bodyField.text.length > 80_000) {
                        Text(
                            text = "${bodyField.text.length} / ${ReviewDraft.MAX_BODY_UTF16}",
                            fontSize = 11.sp,
                            color = if (bodyField.text.length > ReviewDraft.MAX_BODY_UTF16) colors.destructive else colors.inkTertiary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MdToolButton(
    icon: ImageVector,
    labelRes: Int,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val label = stringResource(labelRes)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.ink,
            modifier = Modifier.size(18.dp),
        )
    }
}

private fun detectReviewImageFormat(bytes: ByteArray): Pair<String, String>? {
    if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
        return "jpg" to "image/jpeg"
    }
    if (bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
        bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() && bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
    ) {
        return "png" to "image/png"
    }
    if (bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() && bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
    ) {
        return "webp" to "image/webp"
    }
    // Animated/unsupported formats (including GIF) fall back to static JPEG re-encoding
    // because `/api/v1/content-files` accepts only single-frame JPEG, PNG, or WebP.
    return null
}
