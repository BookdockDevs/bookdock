package app.bookdock.android.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ReaderContentImage
import app.bookdock.android.model.ReaderIdeaSharing
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSheet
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
) {
    BookdockSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        ReaderIdeaEditor(
            imageStore = imageStore,
            initialImages = initialImages,
            initialText = initialText,
            initialVisibility = initialVisibility,
            sharing = sharing,
            saving = saving,
            error = error,
            onSave = onSave,
            onCancel = onDismiss,
            modifier = Modifier.imePadding().padding(horizontal = 18.dp, vertical = 10.dp),
        )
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

    Column(modifier = modifier.fillMaxWidth()) {
        BasicTextField(
            value = value,
            onValueChange = { value = it },
            readOnly = saving,
            textStyle = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, color = colors.ink),
            cursorBrush = SolidColor(colors.ink),
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = if (compact) 72.dp else 88.dp, max = if (compact) 132.dp else 260.dp)
                .focusRequester(focusRequester),
            decorationBox = { inner ->
                Box {
                    if (value.text.isEmpty()) {
                        Text(stringResource(R.string.note_editor_placeholder), color = colors.inkTertiary)
                    }
                    inner()
                }
            },
        )
        ImageEditor(draft, !saving, busy) { busy = it }
        if (error != null) {
            Text(error, color = colors.destructive, fontSize = 13.sp)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canChooseVisibility) {
                Box(Modifier.weight(1f)) {
                    TextButton(onClick = { showVisibilityMenu = true }, enabled = !saving) {
                        Text(stringResource(visibility.labelRes()))
                    }
                    BookdockPopupMenu(expanded = showVisibilityMenu, onDismissRequest = { showVisibilityMenu = false }) {
                        for (choice in ReaderVisibility.entries) {
                            BookdockMenuItem(
                                text = stringResource(choice.labelRes()),
                                selected = choice == visibility,
                                enabled = choice == ReaderVisibility.PRIVATE || sharing?.canShare == true ||
                                    initialVisibility == ReaderVisibility.SHARED,
                                onClick = {
                                    selectedVisibility = choice
                                    showVisibilityMenu = false
                                },
                            )
                        }
                    }
                }
            }
            TextButton(onClick = onCancel, enabled = !saving) { Text(stringResource(R.string.action_cancel)) }
            TextButton(
                enabled = !saving && !busy && (value.text.isNotBlank() || draft.images.isNotEmpty()),
                onClick = {
                    onSave(value.text.trim(), visibility.takeIf { canChooseVisibility }, draft)
                },
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

internal fun ReaderVisibility.labelRes(): Int = when (this) {
    ReaderVisibility.PRIVATE -> R.string.idea_visibility_private
    ReaderVisibility.SHARED -> R.string.idea_visibility_shared
}
