package app.bookdock.android.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.DeviceCatalogStore
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.DirectoryOrderGroup
import app.bookdock.android.model.DirectoryRow
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.ReorderableResourceCard
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.launch

/**
 * Manual drag-and-drop reordering and batch management sheet for shelves,
 * categories, and tags, mirroring iOS `DirectoryManagementSheet.swift`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DirectoryManagementSheet(
    kind: DirectoryKind,
    title: String,
    ordersItems: Boolean,
    showDeviceBadge: Boolean = false,
    initialRows: List<DirectoryRow>,
    initialGroups: List<DirectoryOrderGroup>,
    onDismiss: () -> Unit,
    onSaveOrder: suspend (List<DirectoryOrderGroup>) -> String?,
    onApplyBatch: suspend (
        rows: List<DirectoryRow>,
        pinned: Boolean?,
        hidden: Boolean?,
        clear: Boolean,
    ) -> String?,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    val rows = initialRows
    var groups by remember(initialGroups) { mutableStateOf(initialGroups) }
    var changedOrder by remember(initialGroups) { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var saving by remember { mutableStateOf(false) }
    var showBatchMenu by remember { mutableStateOf(false) }
    var confirmingClear by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val selection = rows.filter { it.id in selectedIds }

    fun applyBatch(pinned: Boolean? = null, hidden: Boolean? = null, clear: Boolean = false) {
        if (selection.isEmpty() || saving) return
        saving = true
        scope.launch {
            val err = onApplyBatch(selection, pinned, hidden, clear)
            saving = false
            if (err != null) {
                errorMessage = err
            } else {
                onDismiss()
            }
        }
    }

    BookdockSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        containerColor = colors.groupedCanvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !saving,
                    modifier = Modifier.align(Alignment.CenterStart),
                ) {
                    Text(
                        text = stringResource(if (ordersItems) R.string.action_cancel else R.string.action_done),
                        color = colors.ink,
                        fontSize = 15.sp,
                    )
                }
                Text(
                    text = title,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.align(Alignment.Center),
                )
                Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.ink,
                        )
                    } else if (ordersItems) {
                        TextButton(
                            enabled = changedOrder,
                            onClick = {
                                saving = true
                                scope.launch {
                                    val err = onSaveOrder(groups)
                                    saving = false
                                    if (err != null) {
                                        errorMessage = err
                                    } else {
                                        onDismiss()
                                    }
                                }
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.action_save),
                                color = if (changedOrder) colors.ink else colors.inkTertiary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    } else {
                        Box {
                            TextButton(
                                enabled = rows.isNotEmpty(),
                                onClick = { showBatchMenu = true },
                            ) {
                                Text(
                                    text = stringResource(R.string.directory_actions),
                                    color = if (rows.isNotEmpty()) colors.ink else colors.inkTertiary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            BookdockPopupMenu(
                                expanded = showBatchMenu,
                                onDismissRequest = { showBatchMenu = false },
                            ) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.action_select_all),
                                    enabled = rows.isNotEmpty() && selectedIds.size < rows.size,
                                    onClick = {
                                        selectedIds = rows.map { it.id }.toSet()
                                        showBatchMenu = false
                                    },
                                )
                                if (selection.any { !it.pinned }) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.action_pin),
                                        onClick = {
                                            showBatchMenu = false
                                            applyBatch(pinned = true)
                                        },
                                    )
                                }
                                if (selection.any { it.pinned }) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.action_unpin),
                                        onClick = {
                                            showBatchMenu = false
                                            applyBatch(pinned = false)
                                        },
                                    )
                                }
                                if (selection.any { !it.hidden }) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.action_hide),
                                        onClick = {
                                            showBatchMenu = false
                                            applyBatch(hidden = true)
                                        },
                                    )
                                }
                                if (selection.any { it.hidden }) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.action_unhide),
                                        onClick = {
                                            showBatchMenu = false
                                            applyBatch(hidden = false)
                                        },
                                    )
                                }
                                if (selection.isNotEmpty()) {
                                    BookdockMenuDivider()
                                    BookdockMenuItem(
                                        text = stringResource(
                                            when (kind) {
                                                DirectoryKind.SHELF -> R.string.directory_delete_shelf
                                                DirectoryKind.CATEGORY -> R.string.directory_clear_category
                                                DirectoryKind.TAG -> R.string.directory_clear_tag
                                            },
                                        ),
                                        destructive = true,
                                        onClick = {
                                            showBatchMenu = false
                                            confirmingClear = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (if (ordersItems) groups.isEmpty() else rows.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.directory_no_manageable_items),
                        fontSize = 14.sp,
                        color = colors.inkSecondary,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 540.dp)
                        .verticalScroll(scrollState),
                ) {
                    if (ordersItems) {
                        val mixed = groups.any { it.device } && groups.any { !it.device }
                        groups.forEachIndexed { index, group ->
                            val source = if (mixed) stringResource(
                                if (group.device) R.string.directory_shelf_device_badge else R.string.directory_instance,
                            ) else null
                            val pinned = if (group.pinned) stringResource(R.string.book_pin) else null
                            val heading = listOfNotNull(source, group.parent, pinned).joinToString(" · ")
                            if (heading.isNotEmpty()) {
                                Text(heading, Modifier.padding(12.dp), color = colors.inkSecondary, fontSize = 13.sp)
                            } else if (index > 0) Spacer(Modifier.height(12.dp))
                            ReorderableResourceCard(
                                items = group.rows,
                                keyOf = { it.id },
                                scrollState = scrollState,
                                dividerStartIndent = 16.dp,
                                onMove = { from, to ->
                                    if (!saving && from in group.rows.indices && to in group.rows.indices && from != to) {
                                        val mutable = groups[index].rows.toMutableList()
                                        val moved = mutable.removeAt(from)
                                        mutable.add(to, moved)
                                        groups = groups.toMutableList().apply { set(index, group.copy(rows = mutable)) }
                                        changedOrder = true
                                    }
                                },
                            ) { row, _, dragHandleModifier ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = row.title,
                                        fontSize = 15.sp,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (showDeviceBadge && row is DirectoryRow.Shelf && DeviceCatalogStore.isDeviceShelfId(row.shelf.id)) {
                                        Text(
                                            text = stringResource(R.string.directory_shelf_device_badge),
                                            fontSize = 11.sp,
                                            color = colors.inkSecondary,
                                            modifier = Modifier
                                                .padding(horizontal = 4.dp),
                                        )
                                    }
                                    if (row.pinned) {
                                        Icon(
                                            imageVector = Icons.Outlined.PushPin,
                                            contentDescription = stringResource(R.string.action_pin),
                                            tint = colors.inkSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                    if (row.hidden) {
                                        Icon(
                                            imageVector = Icons.Outlined.VisibilityOff,
                                            contentDescription = stringResource(R.string.action_hide),
                                            tint = colors.inkSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.DragHandle,
                                        contentDescription = stringResource(R.string.directory_manual_sort),
                                        tint = colors.inkTertiary,
                                        modifier = dragHandleModifier
                                            .size(28.dp)
                                            .padding(2.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        BookdockGroupedCard {
                            rows.forEachIndexed { index, row ->
                                val selected = row.id in selectedIds
                                if (index > 0) BookdockInsetDivider(startIndent = 48.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable(enabled = !saving) {
                                            selectedIds = if (selected) selectedIds - row.id else selectedIds + row.id
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (selected) colors.ink else colors.inkTertiary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = row.title,
                                        fontSize = 15.sp,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (row.pinned) {
                                        Icon(
                                            imageVector = Icons.Outlined.PushPin,
                                            contentDescription = null,
                                            tint = colors.inkSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                    if (row.hidden) {
                                        Icon(
                                            imageVector = Icons.Outlined.VisibilityOff,
                                            contentDescription = null,
                                            tint = colors.inkSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                }
            }
        }
    }

    if (confirmingClear) {
        val clearTitle = stringResource(
            when (kind) {
                DirectoryKind.SHELF -> R.string.directory_delete_shelf
                DirectoryKind.CATEGORY -> R.string.directory_clear_category
                DirectoryKind.TAG -> R.string.directory_clear_tag
            },
        )
        val clearMsg = stringResource(
            when (kind) {
                DirectoryKind.SHELF -> R.string.directory_delete_shelf_message
                DirectoryKind.CATEGORY -> R.string.directory_clear_category_message
                DirectoryKind.TAG -> R.string.directory_clear_tag_message
            },
        )
        BookdockDialog(
            onDismissRequest = { confirmingClear = false },
            title = clearTitle,
            message = clearMsg,
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { confirmingClear = false },
                trailingText = clearTitle,
                onTrailingClick = {
                    confirmingClear = false
                    applyBatch(clear = true)
                },
                trailingDestructive = true,
            )
        }
    }

    val err = errorMessage
    if (err != null) {
        BookdockDialog(
            onDismissRequest = { errorMessage = null },
            title = stringResource(R.string.directory_operation_title),
            message = err,
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_ok),
                emphasized = true,
                onClick = { errorMessage = null },
            )
        }
    }
}
