package app.bookdock.android.ui.reader

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.InstanceAiMode
import app.bookdock.android.model.ReaderAiConversation
import app.bookdock.android.model.ReaderAiDestination
import app.bookdock.android.model.ReaderAiMessage
import app.bookdock.android.model.ReaderAiOption
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.ui.components.AIBrandIcon
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDetentSheet
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockLocalContextMenuHost
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockTextField
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.theme.BookdockTheme
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

data class ReaderAiToolMeta(
    val id: String,
    val title: String,
    val detail: String,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReaderAiHistorySheet(
    conversations: List<ReaderAiConversation>,
    activeId: String?,
    onDismiss: () -> Unit,
    onSelect: (ReaderAiConversation) -> Unit,
    onRename: (ReaderAiConversation) -> Unit,
    onDelete: (ReaderAiConversation) -> Unit,
    onNew: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val resources = LocalResources.current
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    BookdockDetentSheet(onDismissRequest = onDismiss) {
        BookdockLocalContextMenuHost {
            val contextMenu = LocalBookdockContextMenu.current
            Column(
                modifier = Modifier.fillMaxSize(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BookdockCloseButton(contentDescription = stringResource(R.string.action_close), onClick = onDismiss)
                    Text(
                        text = stringResource(R.string.ai_history_title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp),
                    )
                    BookdockIconButton(
                        icon = Icons.Outlined.Add,
                        contentDescription = stringResource(R.string.ai_new_conversation),
                        onClick = onNew,
                    )
                }

                if (conversations.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Outlined.Forum, contentDescription = null, tint = colors.inkTertiary, modifier = Modifier.size(30.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.ai_history_empty), fontSize = 14.5.sp, color = colors.inkSecondary)
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                            conversations.forEachIndexed { idx, item ->
                                if (idx > 0) BookdockInsetDivider(startIndent = 14.dp)
                                val title = item.title?.trim()?.takeIf { it.isNotEmpty() }
                                    ?: item.messages.firstOrNull { it.role == ReaderAiMessage.Role.USER }
                                        ?.content?.trim()?.take(32)?.takeIf { it.isNotEmpty() }
                                    ?: resources.getString(R.string.ai_default_conversation_title)
                                val subtitle = buildList {
                                    item.modelName?.takeIf { it.isNotEmpty() }?.let(::add)
                                    item.updatedAt?.let { add(dateFormat.format(Date(it))) }
                                }.joinToString(" · ")
                                val anchor = remember(item.id) { ContextMenuAnchorBounds() }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .contextMenuAnchor(anchor)
                                        .combinedClickable(
                                            role = Role.Button,
                                            onClick = { onSelect(item) },
                                            onLongClick = {
                                                contextMenu?.show(
                                                    BookdockContextMenuRequest(
                                                        anchorBounds = anchor.rect,
                                                        previewScale = 1.03f,
                                                        preview = {
                                                            Column(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .background(colors.surface)
                                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                                            ) {
                                                                Text(title, fontSize = 14.5.sp, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                                if (subtitle.isNotEmpty()) Text(subtitle, fontSize = 12.sp, color = colors.inkSecondary)
                                                            }
                                                        },
                                                        menuContent = { _, runAfterDismiss ->
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.action_rename),
                                                                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                                onClick = { runAfterDismiss { onRename(item) } },
                                                            )
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.action_delete),
                                                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                                destructive = true,
                                                                onClick = { runAfterDismiss { onDelete(item) } },
                                                            )
                                                        },
                                                    ),
                                                )
                                            },
                                        )
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(title, fontSize = 14.5.sp, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (subtitle.isNotEmpty()) {
                                            Text(subtitle, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    if (item.id == activeId) {
                                        Icon(Icons.Outlined.Check, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderAiChapterPickerSheet(
    chapters: List<ReaderChapter>,
    selectedIndices: List<Int>,
    currentChapterIndex: Int?,
    showsFutureWarning: Boolean,
    onSelectionChange: (List<Int>) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    var collapsedParents by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val hasFuture = showsFutureWarning && currentChapterIndex != null && selectedIndices.any { it > currentChapterIndex }

    fun hasChildren(idx: Int): Boolean =
        idx + 1 < chapters.size && chapters[idx + 1].depth > chapters[idx].depth

    fun isHidden(idx: Int): Boolean {
        if (chapters[idx].depth <= 0) return false
        var depth = chapters[idx].depth
        for (candidate in idx - 1 downTo 0) {
            if (chapters[candidate].depth < depth) {
                if (candidate in collapsedParents) return true
                depth = chapters[candidate].depth
                if (depth == 0) break
            }
        }
        return false
    }

    BookdockDetentSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectedIndices.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.ai_clear),
                        fontSize = 14.5.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier
                            .clip(BookdockShapeTokens.control)
                            .clickable { onSelectionChange(emptyList()) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                } else {
                    BookdockCloseButton(contentDescription = stringResource(R.string.action_close), onClick = onDismiss)
                }
                Text(
                    text = stringResource(R.string.ai_attach_chapters),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp),
                )
                Text(
                    text = stringResource(R.string.action_done),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier
                        .clip(BookdockShapeTokens.control)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
            ) {
                chapters.forEachIndexed { index, chapter ->
                    if (!isHidden(index)) {
                        val selected = index in selectedIndices
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .padding(start = (minOf(chapter.depth, 4) * 14).dp)
                                .clickable(role = Role.Checkbox) {
                                    val next = if (selected) {
                                        selectedIndices.filter { it != index }
                                    } else {
                                        (selectedIndices + index).sorted().take(32)
                                    }
                                    onSelectionChange(next)
                                }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (hasChildren(index)) {
                                Icon(
                                    imageVector = if (index in collapsedParents) Icons.Outlined.KeyboardArrowRight else Icons.Outlined.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = colors.inkSecondary,
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            collapsedParents = if (index in collapsedParents) {
                                                collapsedParents - index
                                            } else {
                                                collapsedParents + index
                                            }
                                        }
                                        .padding(2.dp),
                                )
                            } else {
                                Spacer(Modifier.width(24.dp))
                            }
                            Text(
                                text = chapter.title,
                                fontSize = 14.sp,
                                color = colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Icon(Icons.Outlined.Check, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            if (hasFuture) {
                Text(
                    text = stringResource(R.string.ai_future_chapter_warning),
                    fontSize = 12.sp,
                    color = Color(0xFFD97706),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0x14D97706))
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            } else {
                Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderAiToolsSheet(
    tools: List<ReaderAiToolMeta>,
    enabledTools: List<String>,
    onToggle: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    BookdockSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.ai_tools_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.action_done),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier
                        .clip(BookdockShapeTokens.control)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                tools.forEachIndexed { idx, tool ->
                    if (idx > 0) BookdockInsetDivider(startIndent = 14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(tool.title, fontSize = 14.5.sp, color = colors.ink)
                            Text(tool.detail, fontSize = 12.sp, color = colors.inkSecondary)
                        }
                        BookdockSwitch(
                            checked = tool.id in enabledTools,
                            onCheckedChange = { enabled -> onToggle(tool.id, enabled) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderAiExportSheet(
    text: String,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    BookdockDetentSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookdockCloseButton(contentDescription = stringResource(R.string.action_close), onClick = onDismiss)
                Text(
                    text = stringResource(R.string.ai_export_conversation),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp),
                )
                BookdockIconButton(
                    icon = Icons.Outlined.IosShare,
                    contentDescription = stringResource(R.string.action_share),
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        context.startActivity(Intent.createChooser(intent, null))
                    },
                )
            }
            SelectionContainer {
                Text(
                    text = text,
                    fontSize = 12.5.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 19.sp,
                    color = colors.ink,
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(16.dp),
                )
            }
        }
    }
}

private data class ModeDraft(
    val id: String,
    val name: String,
    val prompt: String,
    val builtIn: Boolean,
    val isNew: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReaderAiModeManagerSheet(
    initialModes: List<InstanceAiMode>,
    selectedModeId: String,
    onSave: suspend (customModes: List<InstanceAiMode>, defaultMode: InstanceAiMode?, resetDefault: Boolean) -> List<InstanceAiMode>,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    var modes by remember(initialModes) { mutableStateOf(initialModes) }
    var editing by remember { mutableStateOf<ModeDraft?>(null) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    BookdockDetentSheet(onDismissRequest = onDismiss) {
        BookdockLocalContextMenuHost {
            val contextMenu = LocalBookdockContextMenu.current
            Column(
                modifier = Modifier.fillMaxSize(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.action_done),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier
                            .clip(BookdockShapeTokens.control)
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Text(
                        text = stringResource(R.string.ai_manage_modes),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp),
                    )
                    BookdockIconButton(
                        icon = Icons.Outlined.Add,
                        contentDescription = stringResource(R.string.ai_new_mode),
                        enabled = !saving,
                        onClick = {
                            editing = ModeDraft(
                                id = "mode-${UUID.randomUUID().toString().take(8)}",
                                name = "",
                                prompt = "",
                                builtIn = false,
                                isNew = true,
                            )
                        },
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    errorMessage?.let { Text(it, fontSize = 12.5.sp, color = colors.destructive) }
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        modes.forEachIndexed { idx, mode ->
                            if (idx > 0) BookdockInsetDivider(startIndent = 14.dp)
                            val anchor = remember(mode.id) { ContextMenuAnchorBounds() }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .contextMenuAnchor(anchor)
                                    .combinedClickable(
                                        role = Role.Button,
                                        onClick = {
                                            editing = ModeDraft(mode.id, mode.name, mode.prompt, mode.builtIn, false)
                                        },
                                        onLongClick = if (!mode.builtIn) {
                                            {
                                                contextMenu?.show(
                                                    BookdockContextMenuRequest(
                                                        anchorBounds = anchor.rect,
                                                        previewScale = 1.03f,
                                                        preview = {
                                                            Box(Modifier.fillMaxWidth().background(colors.surface).padding(14.dp)) {
                                                                Text(mode.name, fontSize = 14.5.sp, color = colors.ink)
                                                            }
                                                        },
                                                        menuContent = { _, runAfterDismiss ->
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.action_delete),
                                                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                                destructive = true,
                                                                onClick = {
                                                                    runAfterDismiss {
                                                                        saving = true
                                                                        errorMessage = null
                                                                        scope.launch {
                                                                            try {
                                                                                modes = onSave(modes.filter { !it.builtIn && it.id != mode.id }, null, false)
                                                                            } catch (e: CancellationException) {
                                                                                throw e
                                                                            } catch (e: Exception) {
                                                                                errorMessage = e.localizedMessage
                                                                            } finally {
                                                                                saving = false
                                                                            }
                                                                        }
                                                                    }
                                                                },
                                                            )
                                                        },
                                                    ),
                                                )
                                            }
                                        } else null,
                                    )
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(mode.name, fontSize = 14.5.sp, color = colors.ink)
                                        if (mode.builtIn) {
                                            Text(
                                                text = stringResource(R.string.ai_mode_builtin),
                                                fontSize = 10.5.sp,
                                                color = colors.inkSecondary,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(colors.surfaceMuted)
                                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                    Text(mode.prompt, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (mode.id == selectedModeId) {
                                    Icon(Icons.Outlined.Check, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { draft ->
        ReaderAiModeEditorSheet(
            draft = draft,
            onDismiss = { editing = null },
            onSave = { nextName, nextPrompt ->
                val trimmedName = nextName.trim()
                val trimmedPrompt = nextPrompt.trim()
                if (trimmedName.isEmpty() || trimmedPrompt.isEmpty()) return@ReaderAiModeEditorSheet
                editing = null
                saving = true
                errorMessage = null
                scope.launch {
                    try {
                        val nextCustom = modes.filter { !it.builtIn }.toMutableList()
                        var nextDefault: InstanceAiMode? = null
                        if (draft.builtIn) {
                            nextDefault = InstanceAiMode("assistant", trimmedName, trimmedPrompt, true)
                        } else if (draft.isNew) {
                            nextCustom.add(InstanceAiMode(draft.id, trimmedName, trimmedPrompt, false))
                        } else {
                            val idx = nextCustom.indexOfFirst { it.id == draft.id }
                            if (idx >= 0) nextCustom[idx] = InstanceAiMode(draft.id, trimmedName, trimmedPrompt, false)
                        }
                        modes = onSave(nextCustom, nextDefault, false)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        errorMessage = e.localizedMessage
                    } finally {
                        saving = false
                    }
                }
            },
            onResetDefault = if (draft.builtIn) {
                {
                    editing = null
                    saving = true
                    errorMessage = null
                    scope.launch {
                        try {
                            modes = onSave(modes.filter { !it.builtIn }, null, true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            errorMessage = e.localizedMessage
                        } finally {
                            saving = false
                        }
                    }
                }
            } else null,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderAiModeEditorSheet(
    draft: ModeDraft,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
    onResetDefault: (() -> Unit)?,
) {
    val colors = BookdockTheme.colors
    var name by remember(draft.id) { mutableStateOf(draft.name) }
    var prompt by remember(draft.id) { mutableStateOf(draft.prompt) }
    val canSave = name.trim().isNotEmpty() && prompt.trim().isNotEmpty()

    BookdockSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BookdockCloseButton(contentDescription = stringResource(R.string.action_cancel), onClick = onDismiss)
                Text(
                    text = stringResource(if (draft.isNew) R.string.ai_new_mode else R.string.ai_edit_mode),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
            BookdockTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.speech_name),
                placeholder = stringResource(R.string.ai_mode_name_hint),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            BookdockTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = stringResource(R.string.ai_mode_prompt_label),
                singleLine = false,
                minLines = 5,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth(),
            )
            if (onResetDefault != null) {
                Text(
                    text = stringResource(R.string.ai_mode_reset_default),
                    fontSize = 14.sp,
                    color = colors.destructive,
                    modifier = Modifier
                        .clip(BookdockShapeTokens.control)
                        .clickable(onClick = onResetDefault)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            BookdockPrimaryButton(
                enabled = canSave,
                onClick = { onSave(name, prompt) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
            ) { Text(stringResource(R.string.action_save)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderAiModelPickerSheet(
    options: List<ReaderAiOption>,
    selectedDestination: ReaderAiDestination?,
    onSelect: (ReaderAiOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val fallbackGroup = stringResource(R.string.ai_model_group)
    val groups = remember(options, fallbackGroup) {
        val map = LinkedHashMap<String, MutableList<ReaderAiOption>>()
        options.forEach { opt ->
            val key = opt.connectionName.ifBlank { fallbackGroup }
            map.getOrPut(key) { mutableListOf() }.add(opt)
        }
        map.entries.toList()
    }

    BookdockDetentSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookdockCloseButton(contentDescription = stringResource(R.string.action_close), onClick = onDismiss)
                Text(
                    text = stringResource(R.string.ai_select_model),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                groups.forEach { (connection, items) ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = connection,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                        BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                            items.forEachIndexed { idx, opt ->
                                if (idx > 0) BookdockInsetDivider(startIndent = 52.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 50.dp)
                                        .clickable(role = Role.Button) { onSelect(opt) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    AIBrandIcon(
                                        name = opt.name,
                                        modelId = opt.modelId,
                                        provider = opt.connectionName,
                                        size = 28.dp,
                                    )
                                    Text(
                                        text = opt.name,
                                        fontSize = 14.5.sp,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (opt.destination == selectedDestination) {
                                        Icon(Icons.Outlined.Check, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
