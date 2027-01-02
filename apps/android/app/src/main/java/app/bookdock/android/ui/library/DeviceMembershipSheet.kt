package app.bookdock.android.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RemoveFromQueue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.runtime.collectAsState
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.ui.AppViewModel
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.theme.BookdockTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.DeviceCatalogMembership
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.sortDirectoryCategories
import app.bookdock.android.model.sortDirectoryShelves
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogTextField
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockSheet
import kotlinx.coroutines.launch

private fun membershipTitle(kind: DirectoryKind) = when (kind) {
    DirectoryKind.SHELF -> R.string.directory_move
    DirectoryKind.CATEGORY -> R.string.directory_kind_category
    DirectoryKind.TAG -> R.string.directory_kind_tag
}

@Composable
internal fun DeviceOrganizationActions(onSelect: (DirectoryKind) -> Unit) {
    DirectoryKind.entries.filterNot { it == DirectoryKind.SHELF }.forEach { kind ->
        BookdockMenuItem(text = stringResource(membershipTitle(kind)), onClick = { onSelect(kind) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookClassificationSheet(
    state: AppUiState,
    initial: DeviceCatalogMembership,
    kind: DirectoryKind,
    refresh: () -> Unit,
    save: suspend (DeviceCatalogMembership) -> String?,
    dismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf(initial.tags) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val catalog = remember(state) { state.directory(includeHidden = true) }
    LaunchedEffect(Unit) { refresh() }
    fun submit(value: DeviceCatalogMembership) {
        if (saving) return
        saving = true
        scope.launch {
            error = save(value)
            saving = false
            if (error == null) dismiss()
        }
    }
    val additions = input.split(',', '，').map(String::trim).filter(String::isNotEmpty)
    val invalid = if (kind == DirectoryKind.TAG) additions.any { it.length > 100 } else
        input.isNotBlank() && (input.split('/').size > 2 || input.split('/').any { it.trim().length !in 1..100 })
    BookdockSheet(onDismissRequest = { if (!saving) dismiss() }) {
        val colors = BookdockTheme.colors
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = colors.inkSecondary,
                    modifier = Modifier
                        .clickable(enabled = !saving, onClick = dismiss)
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                )
                Text(
                    text = stringResource(membershipTitle(kind)),
                    fontSize = 16.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    color = colors.ink,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                if (kind == DirectoryKind.TAG) {
                    val canSave = !saving && !invalid
                    Text(
                        text = stringResource(R.string.action_save),
                        fontSize = 15.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                        color = if (canSave) colors.ink else colors.inkTertiary,
                        modifier = Modifier
                            .clickable(enabled = canSave) {
                                submit(initial.copy(tags = (tags + additions).distinct()))
                            }
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                    )
                } else {
                    Spacer(Modifier.size(36.dp))
                }
            }
            if (kind != DirectoryKind.SHELF) {
                BookdockDialogTextField(
                    input,
                    { input = it },
                    stringResource(
                        if (kind == DirectoryKind.TAG) R.string.directory_tag_prompt else R.string.directory_path_prompt,
                    ),
                    autoFocus = false,
                    modifier = Modifier.padding(horizontal = 0.dp),
                )
            }
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                BookdockGroupedCard {
                    when (kind) {
                        DirectoryKind.SHELF -> error("Shelves use the book submenu")
                        DirectoryKind.CATEGORY -> {
                            if (initial.categoryPath.isNotEmpty()) BookdockMenuItem(
                                text = stringResource(R.string.directory_clear_category), destructive = true,
                                onClick = { submit(initial.copy(categoryPath = emptyList())) },
                            )
                            val path = input.split('/').map(String::trim)
                            if (path.size <= 2 && path.all { it.length in 1..100 } && catalog.categories.none { it.path == path }) {
                                BookdockMenuItem(text = stringResource(R.string.directory_use_path, path.joinToString(" / ")),
                                    onClick = { submit(initial.copy(categoryPath = path)) })
                            }
                            for (category in sortDirectoryCategories(catalog.categories, state.directorySort(kind))) {
                                val label = category.path.joinToString(" / ")
                                if (label.contains(input.trim(), true)) BookdockMenuItem(
                                    text = label, selected = initial.categoryPath == category.path,
                                    onClick = { submit(initial.copy(categoryPath = category.path)) },
                                )
                            }
                        }
                        DirectoryKind.TAG -> {
                            if (!invalid && additions.isNotEmpty()) BookdockMenuItem(text = stringResource(R.string.directory_add), onClick = {
                                tags = (tags + additions).distinct()
                                input = ""
                            })
                            for (tag in (catalog.tags.map { it.name } + initial.tags + tags).distinct()) {
                                BookdockMenuItem(text = tag, selected = tag in tags, onClick = {
                                    tags = if (tag in tags) tags - tag else tags + tag
                                })
                            }
                        }
                    }
                }
            }
            if (invalid) Text(stringResource(R.string.metadata_invalid_classification),
                Modifier.padding(top = 10.dp), color = BookdockTheme.colors.destructive, fontSize = 13.sp)
            error?.let { Text(it, Modifier.padding(top = 8.dp), color = BookdockTheme.colors.destructive, fontSize = 13.sp) }
        }
    }
}

typealias ShelfMenu = @Composable (LibraryBookItem, (() -> Unit) -> Unit, () -> Unit) -> Unit

@Composable
internal fun ShelfMenuEntry(open: () -> Unit) {
    BookdockMenuItem(
        text = stringResource(R.string.directory_move),
        leadingIcon = { Icon(Icons.Outlined.Inbox, null, Modifier.size(18.dp)) },
        trailingIcon = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(16.dp)) },
        onClick = open,
    )
}

@Composable
internal fun rememberShelfMenu(viewModel: AppViewModel, session: Long): ShelfMenu {
    val scope = rememberCoroutineScope()
    var creating by remember(session) { mutableStateOf<LibraryBookItem?>(null) }
    var input by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    creating?.let { item ->
        BookdockDialog(
            onDismissRequest = { if (!saving) creating = null },
            title = stringResource(R.string.directory_new_shelf),
            body = {
                BookdockDialogTextField(
                    input,
                    { input = it },
                    stringResource(R.string.directory_shelf_name),
                    modifier = Modifier.padding(horizontal = 0.dp),
                )
            },
        ) {
            app.bookdock.android.ui.components.BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { if (!saving) creating = null },
                trailingText = stringResource(R.string.directory_create),
                trailingEnabled = !saving && input.isNotBlank(),
                onTrailingClick = {
                    saving = true
                    scope.launch {
                        val error = when (item) {
                            is LibraryBookItem.Device -> viewModel.createAndAssignShelf(item.book.id, input.trim())
                            is LibraryBookItem.Server -> viewModel.createAndAssignServerShelf(item.book, input.trim())
                        }
                        saving = false
                        creating = null
                        error?.let(viewModel::showToast)
                    }
                },
            )
        }
    }
    return { item, runAction, back ->
        val state by viewModel.state.collectAsState()
        LaunchedEffect(item.stableId) { viewModel.refreshDirectory() }
        val membership = state.deviceCatalogSnapshot.membership[(item as? LibraryBookItem.Device)?.book?.id]
            ?: DeviceCatalogMembership()
        val current = if (item is LibraryBookItem.Server) item.book.shelfId else membership.shelfId
        val shelves = if (item.isDevice) state.directory().shelves else state.directoryShelves
        fun move(id: String?) {
            runAction {
                if (id != current && viewModel.state.value.directorySession == session) {
                    scope.launch {
                        val error = when (item) {
                            is LibraryBookItem.Device -> viewModel.saveDeviceMembership(item.book.id, membership.copy(shelfId = id))
                            is LibraryBookItem.Server -> viewModel.saveServerBookShelf(item.book, id)
                        }
                        error?.let(viewModel::showToast)
                    }
                }
            }
        }
        BookdockMenuItem(text = stringResource(R.string.directory_move), onClick = back,
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, stringResource(R.string.action_back), Modifier.size(18.dp)) })
        BookdockMenuDivider()
        for (shelf in sortDirectoryShelves(shelves, state.directorySort(DirectoryKind.SHELF))) {
            val local = shelf.id.startsWith("device:")
            val key = if (local || !item.isDevice) shelf.id else state.accountShelfKey(shelf.id)
            val suffix = if (local && state.isConnected) " · " + stringResource(R.string.directory_shelf_device_badge) else ""
            BookdockMenuItem(text = shelf.name + suffix, selected = current == key, onClick = { move(key) },
                leadingIcon = { Icon(if (shelf.pinned) Icons.Outlined.PushPin else Icons.Outlined.Inbox, null, Modifier.size(18.dp)) })
        }
        if (current != null) {
            BookdockMenuDivider()
            BookdockMenuItem(text = stringResource(R.string.directory_remove), destructive = true, onClick = { move(null) },
                leadingIcon = { Icon(Icons.Outlined.RemoveFromQueue, null, Modifier.size(18.dp)) })
        }
        BookdockMenuDivider()
        BookdockMenuItem(text = stringResource(R.string.directory_new_shelf) + "…",
            leadingIcon = { Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)) },
            onClick = { runAction { input = ""; creating = item } })
    }
}
