package app.bookdock.android.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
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
    DirectoryKind.entries.forEach { kind ->
        BookdockMenuItem(text = stringResource(membershipTitle(kind)), onClick = { onSelect(kind) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceMembershipSheet(
    state: AppUiState,
    bookId: String,
    kind: DirectoryKind,
    refresh: () -> Unit,
    save: suspend (String, DeviceCatalogMembership) -> String?,
    createShelf: suspend (String, String) -> String?,
    dismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val initial = remember(bookId) { state.deviceCatalogSnapshot.membership[bookId] ?: DeviceCatalogMembership() }
    var input by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf(initial.tags) }
    var creating by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val catalog = remember(state) { state.directory() }
    LaunchedEffect(Unit) { refresh() }
    fun submit(value: DeviceCatalogMembership) {
        if (saving) return
        saving = true
        scope.launch {
            error = save(bookId, value)
            saving = false
            if (error == null) dismiss()
        }
    }
    if (creating) {
        BookdockDialog(onDismissRequest = { creating = false }, title = stringResource(R.string.directory_new_shelf)) {
            BookdockDialogTextField(input, { input = it }, stringResource(R.string.directory_shelf_name))
            BookdockDialogAction(text = stringResource(R.string.action_save), enabled = input.isNotBlank(), onClick = {
                creating = false
                saving = true
                scope.launch {
                    error = createShelf(bookId, input.trim())
                    saving = false
                    if (error == null) dismiss()
                }
            })
            BookdockDialogAction(text = stringResource(R.string.action_cancel), onClick = { creating = false })
        }
    }
    val additions = input.split(',', '，').map(String::trim).filter(String::isNotEmpty)
    BookdockSheet(onDismissRequest = { if (!saving) dismiss() }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text(stringResource(membershipTitle(kind)), Modifier.padding(12.dp), fontSize = 19.sp)
            if (kind != DirectoryKind.SHELF) {
                BookdockDialogTextField(input, { input = it }, stringResource(
                    if (kind == DirectoryKind.TAG) R.string.directory_tag_prompt else R.string.directory_path_prompt,
                ), autoFocus = false)
            }
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                BookdockGroupedCard {
                    when (kind) {
                        DirectoryKind.SHELF -> {
                            for (shelf in sortDirectoryShelves(catalog.shelves, state.directorySort(kind))) {
                                val local = shelf.id.startsWith("device:")
                                val key = if (local) shelf.id else state.accountShelfKey(shelf.id)
                                val suffix = if (local && state.isConnected) " · " + stringResource(R.string.directory_shelf_device_badge) else ""
                                BookdockMenuItem(text = shelf.name + suffix, selected = initial.shelfId == key,
                                    onClick = { submit(initial.copy(shelfId = key)) })
                            }
                            if (initial.shelfId != null) BookdockMenuItem(
                                text = stringResource(R.string.directory_remove), destructive = true,
                                onClick = { submit(initial.copy(shelfId = null)) },
                            )
                            BookdockMenuItem(text = stringResource(R.string.directory_new_shelf), enabled = !saving,
                                onClick = { input = ""; creating = true })
                        }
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
                            if (additions.isNotEmpty()) BookdockMenuItem(text = stringResource(R.string.directory_add), onClick = {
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
            error?.let { Text(it, Modifier.padding(12.dp)) }
            if (kind == DirectoryKind.TAG) BookdockDialogAction(
                text = stringResource(R.string.action_save), enabled = !saving, emphasized = true,
                onClick = { submit(initial.copy(tags = (tags + additions).distinct())) },
            )
            BookdockDialogAction(text = stringResource(R.string.action_cancel), enabled = !saving, onClick = dismiss)
        }
    }
}
