package app.bookdock.android.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ReaderContentImage
import app.bookdock.android.model.ReaderIdeaSharing
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.theme.BookdockTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderNoteEditorSheet(
    imageStore: IdeaImages,
    initialImages: List<ReaderContentImage>,
    initialText: String,
    initialVisibility: ReaderVisibility?,
    sharing: ReaderIdeaSharing?,
    saving: Boolean,
    error: String?,
    onSave: (String, ReaderVisibility?, ImageDraft) -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
    excerpt: String? = null,
) {
    val colors = BookdockTheme.colors
    var value by remember { mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length))) }
    var selectedVisibility by remember { mutableStateOf<ReaderVisibility?>(null) }
    var showVisibilityMenu by remember { mutableStateOf(false) }
    val visibility = selectedVisibility ?: initialVisibility ?: sharing?.defaultVisibility ?: ReaderVisibility.PRIVATE
    val canChooseVisibility = sharing?.canShare == true || initialVisibility == ReaderVisibility.SHARED
    val draft = remember(imageStore, initialImages) { ImageDraft(imageStore, initialImages) }
    var busy by remember { mutableStateOf(false) }
    DisposableEffect(draft) { onDispose { draft.dispose() } }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    val canSave = !saving && !busy && (value.text.isNotBlank() || draft.images.isNotEmpty())
    val resolvedTitle = title ?: stringResource(
        if (initialText.isNotEmpty() || initialImages.isNotEmpty()) R.string.archive_edit_note_title else R.string.annotation_note,
    )

    BookdockSheet(
        onDismissRequest = { if (!saving && !busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Header bar: Cancel | Title | Save pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !saving && !busy, role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        fontSize = 15.sp,
                        color = if (saving || busy) colors.inkTertiary else colors.inkSecondary,
                    )
                }
                Text(
                    text = resolvedTitle,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(if (canSave) colors.ink else colors.surfaceMuted)
                        .clickable(enabled = canSave, role = Role.Button) {
                            onSave(value.text.trim(), visibility.takeIf { canChooseVisibility }, draft)
                        }
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = colors.surface,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.action_save),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (canSave) colors.surface else colors.inkTertiary,
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val trimmedExcerpt = excerpt?.trim().orEmpty()
                if (trimmedExcerpt.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(colors.inkTertiary.copy(alpha = 0.45f)),
                        )
                        Text(
                            text = trimmedExcerpt,
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            color = colors.inkSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ContinuousRoundedCornerShape(14.dp))
                        .background(colors.groupedCanvas)
                        .border(0.5.dp, colors.cardBorder, ContinuousRoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    BasicTextField(
                        value = value,
                        onValueChange = { value = it },
                        readOnly = saving,
                        textStyle = TextStyle(fontSize = 15.5.sp, lineHeight = 23.sp, color = colors.ink),
                        cursorBrush = SolidColor(colors.ink),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 116.dp, max = 240.dp)
                            .focusRequester(focusRequester),
                        decorationBox = { inner ->
                            Box {
                                if (value.text.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.note_editor_placeholder),
                                        fontSize = 15.5.sp,
                                        lineHeight = 23.sp,
                                        color = colors.inkTertiary,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }

                ImageEditor(draft, !saving, busy) { busy = it }

                if (canChooseVisibility) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VisibilitySelectorPill(
                            visibility = visibility,
                            canShare = sharing?.canShare == true || initialVisibility == ReaderVisibility.SHARED,
                            enabled = !saving,
                            expanded = showVisibilityMenu,
                            onExpandedChange = { showVisibilityMenu = it },
                            onSelect = { selectedVisibility = it },
                        )
                    }
                }

                if (error != null) {
                    Text(
                        text = error,
                        color = colors.destructive,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ReaderIdeaEditor(
    imageStore: IdeaImages,
    initialImages: List<ReaderContentImage>,
    initialText: String,
    initialVisibility: ReaderVisibility?,
    sharing: ReaderIdeaSharing?,
    saving: Boolean,
    error: String?,
    onSave: (String, ReaderVisibility?, ImageDraft) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = BookdockTheme.colors
    var value by remember { mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length))) }
    var selectedVisibility by remember { mutableStateOf<ReaderVisibility?>(null) }
    var showVisibilityMenu by remember { mutableStateOf(false) }
    val visibility = selectedVisibility ?: initialVisibility ?: sharing?.defaultVisibility ?: ReaderVisibility.PRIVATE
    val canChooseVisibility = sharing?.canShare == true || initialVisibility == ReaderVisibility.SHARED
    val draft = remember(imageStore, initialImages) { ImageDraft(imageStore, initialImages) }
    var busy by remember { mutableStateOf(false) }
    DisposableEffect(draft) { onDispose { draft.dispose() } }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    val canSave = !saving && !busy && (value.text.isNotBlank() || draft.images.isNotEmpty())

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ContinuousRoundedCornerShape(10.dp))
                .background(colors.groupedCanvas)
                .border(0.5.dp, colors.cardBorder, ContinuousRoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = { value = it },
                readOnly = saving,
                textStyle = TextStyle(fontSize = 14.5.sp, lineHeight = 21.sp, color = colors.ink),
                cursorBrush = SolidColor(colors.ink),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (compact) 72.dp else 88.dp, max = if (compact) 144.dp else 240.dp)
                    .focusRequester(focusRequester),
                decorationBox = { inner ->
                    Box {
                        if (value.text.isEmpty()) {
                            Text(
                                text = stringResource(R.string.note_editor_placeholder),
                                fontSize = 14.5.sp,
                                color = colors.inkTertiary,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        ImageEditor(draft, !saving, busy) { busy = it }
        if (error != null) {
            Text(error, color = colors.destructive, fontSize = 12.5.sp)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canChooseVisibility) {
                VisibilitySelectorPill(
                    visibility = visibility,
                    canShare = sharing?.canShare == true || initialVisibility == ReaderVisibility.SHARED,
                    enabled = !saving,
                    expanded = showVisibilityMenu,
                    onExpandedChange = { showVisibilityMenu = it },
                    onSelect = { selectedVisibility = it },
                )
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !saving, role = Role.Button, onClick = onCancel)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 13.sp,
                    color = if (saving) colors.inkTertiary else colors.inkSecondary,
                )
            }
            Box(
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .clip(CircleShape)
                    .background(if (canSave) colors.ink else colors.surfaceMuted)
                    .clickable(enabled = canSave, role = Role.Button) {
                        onSave(value.text.trim(), visibility.takeIf { canChooseVisibility }, draft)
                    }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.action_save),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSave) colors.surface else colors.inkTertiary,
                )
            }
        }
    }
}

@Composable
private fun VisibilitySelectorPill(
    visibility: ReaderVisibility,
    canShare: Boolean,
    enabled: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (ReaderVisibility) -> Unit,
) {
    val colors = BookdockTheme.colors
    Box {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.groupedCanvas)
                .border(0.5.dp, colors.hairline, CircleShape)
                .clickable(enabled = enabled, role = Role.Button) { onExpandedChange(true) }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = if (visibility == ReaderVisibility.SHARED) Icons.Outlined.Public else Icons.Outlined.Lock,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = stringResource(visibility.labelRes()),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(14.dp),
            )
        }
        BookdockPopupMenu(expanded = expanded, onDismissRequest = { onExpandedChange(false) }) {
            for (choice in ReaderVisibility.entries) {
                BookdockMenuItem(
                    text = stringResource(choice.labelRes()),
                    selected = choice == visibility,
                    enabled = choice == ReaderVisibility.PRIVATE || canShare,
                    onClick = {
                        onSelect(choice)
                        onExpandedChange(false)
                    },
                )
            }
        }
    }
}

internal fun ReaderVisibility.labelRes(): Int = when (this) {
    ReaderVisibility.PRIVATE -> R.string.idea_visibility_private
    ReaderVisibility.SHARED -> R.string.idea_visibility_shared
}
