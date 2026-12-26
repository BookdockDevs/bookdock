package app.bookdock.android.ui.settings

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.CachedServerStorageItem
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.theme.BookdockTheme

private sealed interface StorageSelectionKey {
    data class Server(val bookId: String) : StorageSelectionKey
    data class Device(val bookId: String) : StorageSelectionKey
}

/**
 * Storage Management screen mirroring iOS `OfflineDownloadsView.swift`:
 * - Server book cache section (explicit downloads + partial auto-caches) with total bytes.
 * - On-device books section with per-book directory sizes.
 * - Single-row removal and multi-select batch cleanup with tailored confirmations.
 */
@Composable
fun StorageManagementScreen(
    state: AppUiState,
    onRefresh: () -> Unit,
    onClearServerCaches: (List<String>) -> Unit,
    onDeleteDeviceBooks: (List<DeviceBook>, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current

    var selecting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Set<StorageSelectionKey>>(emptySet()) }
    var pendingSingleServer by remember { mutableStateOf<CachedServerStorageItem?>(null) }
    var pendingSingleDevice by remember { mutableStateOf<DeviceBook?>(null) }
    var confirmingBatch by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefresh()
    }

    val allDeviceBooks = remember(state.deviceBooks, state.trashedDeviceBooks) {
        state.deviceBooks + state.trashedDeviceBooks
    }
    val allKeys = remember(state.cachedServerStorage, allDeviceBooks) {
        buildSet {
            state.cachedServerStorage.forEach { add(StorageSelectionKey.Server(it.bookId)) }
            allDeviceBooks.forEach { add(StorageSelectionKey.Device(it.id)) }
        }
    }
    val activeSelection = remember(selection, allKeys) { selection.intersect(allKeys) }
    val hasAnyBooks = state.cachedServerStorage.isNotEmpty() || allDeviceBooks.isNotEmpty()

    LaunchedEffect(allKeys) {
        if (allKeys.isEmpty() && selecting) {
            selecting = false
            selection = emptySet()
        }
    }

    BackHandler(enabled = true) {
        if (selecting) {
            selecting = false
            selection = emptySet()
        } else {
            onBack()
        }
    }

    val serverTotalBytes = state.cachedServerStorage.sumOf { it.bytes }
    val deviceTotalBytes = allDeviceBooks.sumOf { state.deviceBookStorageBytes[it.id] ?: it.fileSize }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        // Top navigation bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 8.dp),
        ) {
            BookdockIconButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.action_back),
                onClick = {
                    if (selecting) {
                        selecting = false
                        selection = emptySet()
                    } else {
                        onBack()
                    }
                },
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Text(
                text = stringResource(R.string.storage_management),
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.align(Alignment.Center),
            )
            if (hasAnyBooks || selecting) {
                Text(
                    text = stringResource(if (selecting) R.string.action_done else R.string.storage_select),
                    fontSize = 14.5.sp,
                    fontWeight = if (selecting) FontWeight.SemiBold else FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) {
                            if (selecting) {
                                selecting = false
                                selection = emptySet()
                            } else {
                                selecting = true
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        if (!hasAnyBooks) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Storage,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(40.dp),
                    )
                    Text(
                        text = stringResource(R.string.storage_empty_title),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                    Text(
                        text = stringResource(R.string.storage_empty_subtitle),
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = colors.inkSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                if (state.cachedServerStorage.isNotEmpty()) {
                    val header = buildSectionHeader(
                        title = stringResource(R.string.storage_section_server),
                        countText = stringResource(R.string.storage_section_count_fmt, state.cachedServerStorage.size),
                        sizeText = if (serverTotalBytes > 0L) Formatter.formatShortFileSize(context, serverTotalBytes) else null,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            text = header,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(start = 14.dp),
                        )
                        BookdockGroupedCard {
                            state.cachedServerStorage.forEachIndexed { index, item ->
                                val key = StorageSelectionKey.Server(item.bookId)
                                val checked = key in activeSelection
                                StorageEntryRow(
                                    title = item.title,
                                    subtitle = listOfNotNull(
                                        stringResource(
                                            if (item.isExplicitDownload) R.string.storage_badge_downloaded
                                            else R.string.storage_badge_auto_cache
                                        ),
                                        Formatter.formatShortFileSize(context, item.bytes),
                                    ).joinToString(" · "),
                                    selecting = selecting,
                                    selected = checked,
                                    onToggleSelect = {
                                        selection = if (checked) selection - key else selection + key
                                    },
                                    onRemoveSingle = { pendingSingleServer = item },
                                )
                                if (index < state.cachedServerStorage.lastIndex) {
                                    BookdockInsetDivider(startIndent = 16.dp)
                                }
                            }
                        }
                    }
                }

                if (allDeviceBooks.isNotEmpty()) {
                    val header = buildSectionHeader(
                        title = stringResource(R.string.storage_section_device),
                        countText = stringResource(R.string.storage_section_count_fmt, allDeviceBooks.size),
                        sizeText = if (deviceTotalBytes > 0L) Formatter.formatShortFileSize(context, deviceTotalBytes) else null,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            text = header,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(start = 14.dp),
                        )
                        BookdockGroupedCard {
                            allDeviceBooks.forEachIndexed { index, book ->
                                val key = StorageSelectionKey.Device(book.id)
                                val checked = key in activeSelection
                                val sizeBytes = state.deviceBookStorageBytes[book.id] ?: book.fileSize
                                StorageEntryRow(
                                    title = book.title,
                                    subtitle = listOfNotNull(
                                        if (book.deletedAtMs != null) stringResource(R.string.storage_badge_trashed) else null,
                                        book.format.uppercase(),
                                        if (sizeBytes > 0L) Formatter.formatShortFileSize(context, sizeBytes) else null,
                                    ).joinToString(" · "),
                                    selecting = selecting,
                                    selected = checked,
                                    onToggleSelect = {
                                        selection = if (checked) selection - key else selection + key
                                    },
                                    onRemoveSingle = { pendingSingleDevice = book },
                                )
                                if (index < allDeviceBooks.lastIndex) {
                                    BookdockInsetDivider(startIndent = 16.dp)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }

        if (selecting) {
            val allSelected = allKeys.isNotEmpty() && activeSelection == allKeys
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.glassSurface),
            ) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .height(52.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(
                            if (allSelected) R.string.storage_deselect_all else R.string.storage_select_all
                        ),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button) {
                                selection = if (allSelected) emptySet() else allKeys
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                    Text(
                        text = stringResource(R.string.storage_selected_count_fmt, activeSelection.size),
                        fontSize = 13.5.sp,
                        color = colors.inkSecondary,
                    )
                    val canDelete = activeSelection.isNotEmpty()
                    Text(
                        text = stringResource(R.string.action_delete),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canDelete) colors.destructive else colors.inkTertiary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = canDelete, role = Role.Button) { confirmingBatch = true }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }

    pendingSingleServer?.let { target ->
        BookdockDialog(
            onDismissRequest = { pendingSingleServer = null },
            title = stringResource(R.string.storage_remove_cache_title),
            message = stringResource(R.string.storage_remove_cache_message),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.remove_offline_copy),
                destructive = true,
                onClick = {
                    pendingSingleServer = null
                    onClearServerCaches(listOf(target.bookId))
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { pendingSingleServer = null },
            )
        }
    }

    pendingSingleDevice?.let { target ->
        BookdockDialog(
            onDismissRequest = { pendingSingleDevice = null },
            title = stringResource(R.string.delete_book_title_fmt, target.title),
            message = stringResource(R.string.delete_book_message),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.delete_book_keep_data),
                emphasized = true,
                onClick = {
                    pendingSingleDevice = null
                    onDeleteDeviceBooks(listOf(target), false)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.delete_book_clear_data),
                destructive = true,
                onClick = {
                    pendingSingleDevice = null
                    onDeleteDeviceBooks(listOf(target), true)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { pendingSingleDevice = null },
            )
        }
    }

    if (confirmingBatch) {
        val selectedServerIds = activeSelection.mapNotNull { (it as? StorageSelectionKey.Server)?.bookId }
        val selectedDeviceIds = activeSelection.mapNotNull { (it as? StorageSelectionKey.Device)?.bookId }.toSet()
        val selectedDevices = allDeviceBooks.filter { it.id in selectedDeviceIds }
        val title = when {
            selectedServerIds.isNotEmpty() && selectedDevices.isEmpty() ->
                stringResource(R.string.storage_remove_cache_batch_title_fmt, selectedServerIds.size)
            selectedServerIds.isEmpty() && selectedDevices.isNotEmpty() ->
                stringResource(R.string.storage_delete_device_batch_title_fmt, selectedDevices.size)
            else ->
                stringResource(R.string.storage_clear_mixed_title_fmt, selectedServerIds.size + selectedDevices.size)
        }
        val message = when {
            selectedServerIds.isNotEmpty() && selectedDevices.isEmpty() ->
                stringResource(R.string.storage_remove_cache_message)
            selectedServerIds.isEmpty() && selectedDevices.isNotEmpty() ->
                stringResource(R.string.storage_delete_device_batch_message)
            else ->
                stringResource(R.string.storage_clear_mixed_message_fmt, selectedServerIds.size, selectedDevices.size)
        }
        BookdockDialog(
            onDismissRequest = { confirmingBatch = false },
            title = title,
            message = message,
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.storage_confirm_clean),
                destructive = true,
                onClick = {
                    confirmingBatch = false
                    selecting = false
                    selection = emptySet()
                    if (selectedServerIds.isNotEmpty()) onClearServerCaches(selectedServerIds)
                    if (selectedDevices.isNotEmpty()) onDeleteDeviceBooks(selectedDevices, false)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { confirmingBatch = false },
            )
        }
    }
}

@Composable
private fun StorageEntryRow(
    title: String,
    subtitle: String,
    selecting: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onRemoveSingle: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .then(
                if (selecting) Modifier.clickable(role = Role.Checkbox, onClick = onToggleSelect)
                else Modifier
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (selecting) {
            Icon(
                imageVector = if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) colors.ink else colors.inkTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 15.sp,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                fontSize = 12.5.sp,
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }
        if (!selecting) {
            BookdockIconButton(
                icon = Icons.Outlined.DeleteOutline,
                contentDescription = stringResource(R.string.action_delete),
                tint = colors.inkTertiary,
                iconSize = 19.dp,
                onClick = onRemoveSingle,
            )
        }
    }
}

private fun buildSectionHeader(title: String, countText: String, sizeText: String?): String =
    listOfNotNull(title, countText, sizeText).joinToString(" · ")
