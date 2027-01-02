package app.bookdock.android.ui.settings

import app.bookdock.android.ui.components.BookdockSkeleton
import app.bookdock.android.ui.components.SkeletonLayout
import app.bookdock.android.ui.components.BookdockLoadFailure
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
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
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
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.CoverLoad
import app.bookdock.android.model.CoverPeek
import app.bookdock.android.model.CoverTier
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ServerBook
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.CachedServerStorageItem
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.bookdockFrostStyle
import app.bookdock.android.ui.library.BookCoverView
import app.bookdock.android.ui.components.consumeChromePointers
import app.bookdock.android.ui.theme.BookdockTheme
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

private sealed interface StorageSelectionKey {
    data class Server(val bookId: String) : StorageSelectionKey
    data class Device(val bookId: String) : StorageSelectionKey
}

/**
 * Storage Management screen mirroring iOS `OfflineDownloadsView.swift`:
 * - Server book cache section (explicit downloads + partial auto-caches) with 44x62dp book covers & total bytes.
 * - On-device books section with 44x62dp book covers & per-book directory sizes.
 * - Single-row removal and multi-select batch cleanup: server cache removes local copy only;
 *   on-device books move to Recently Deleted (trash) matching iOS.
 */
@Composable
fun StorageManagementScreen(
    state: AppUiState,
    peekCover: CoverPeek = { _, _ -> null },
    loadCover: CoverLoad = { _, _ -> null },
    onRefresh: () -> Unit,
    onClearServerCaches: (List<String>) -> Unit,
    onMoveDeviceBooksToTrash: (List<DeviceBook>) -> Unit,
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

    val allKeys = remember(state.cachedServerStorage, state.deviceBooks) {
        buildSet {
            state.cachedServerStorage.forEach { add(StorageSelectionKey.Server(it.bookId)) }
            state.deviceBooks.forEach { add(StorageSelectionKey.Device(it.id)) }
        }
    }
    val activeSelection = remember(selection, allKeys) { selection.intersect(allKeys) }
    val hasAnyBooks = state.cachedServerStorage.isNotEmpty() || state.deviceBooks.isNotEmpty()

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
    val deviceTotalBytes = state.deviceBooks.sumOf { state.deviceBookStorageBytes[it.id] ?: it.fileSize }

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
                icon = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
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

        if (!hasAnyBooks && !state.storageResolved) {
            if (state.storageError != null) BookdockLoadFailure(state.storageError, onRefresh)
            else BookdockSkeleton(SkeletonLayout.BOOKS)
        } else if (!hasAnyBooks) {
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
            val bottomBarHazeState = rememberHazeState()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(bottomBarHazeState)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (state.cachedServerStorage.isNotEmpty()) {
                    val header = buildSectionHeader(
                        title = stringResource(R.string.storage_section_server),
                        countText = stringResource(R.string.storage_section_count_fmt, state.cachedServerStorage.size),
                        sizeText = if (serverTotalBytes > 0L) Formatter.formatShortFileSize(context, serverTotalBytes) else null,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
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
                                val coverItem = remember(item) {
                                    LibraryBookItem.Server(
                                        book = item.serverBook ?: ServerBook(
                                            id = item.bookId,
                                            title = item.title,
                                            authors = listOfNotNull(item.author),
                                            format = item.format,
                                        ),
                                        isDownloaded = item.isExplicitDownload,
                                    )
                                }
                                StorageEntryRow(
                                    coverItem = coverItem,
                                    coverIdentity = coverItem.coverIdentity(state.connectedAccount?.scopeKey),
                                    title = item.title,
                                    author = item.author,
                                    detail = listOfNotNull(
                                        stringResource(
                                            if (item.isExplicitDownload) R.string.storage_badge_downloaded
                                            else R.string.storage_badge_auto_cache
                                        ),
                                        Formatter.formatShortFileSize(context, item.bytes),
                                    ).joinToString(" · "),
                                    peekCover = peekCover,
                                    loadCover = loadCover,
                                    selecting = selecting,
                                    selected = checked,
                                    onToggleSelect = {
                                        selection = if (checked) selection - key else selection + key
                                    },
                                    onRemoveSingle = { pendingSingleServer = item },
                                )
                                if (index < state.cachedServerStorage.lastIndex) {
                                    BookdockInsetDivider(startIndent = 70.dp)
                                }
                            }
                        }
                    }
                }

                if (state.deviceBooks.isNotEmpty()) {
                    val header = buildSectionHeader(
                        title = stringResource(R.string.storage_section_device),
                        countText = stringResource(R.string.storage_section_count_fmt, state.deviceBooks.size),
                        sizeText = if (deviceTotalBytes > 0L) Formatter.formatShortFileSize(context, deviceTotalBytes) else null,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = header,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(start = 14.dp),
                        )
                        BookdockGroupedCard {
                            state.deviceBooks.forEachIndexed { index, book ->
                                val key = StorageSelectionKey.Device(book.id)
                                val checked = key in activeSelection
                                val sizeBytes = state.deviceBookStorageBytes[book.id] ?: book.fileSize
                                val coverItem = remember(book) { LibraryBookItem.Device(book) }
                                StorageEntryRow(
                                    coverItem = coverItem,
                                    coverIdentity = coverItem.coverIdentity(state.connectedAccount?.scopeKey),
                                    title = book.title,
                                    author = book.displayAuthor,
                                    detail = listOfNotNull(
                                        book.format.uppercase(),
                                        if (sizeBytes > 0L) Formatter.formatShortFileSize(context, sizeBytes) else null,
                                    ).joinToString(" · "),
                                    peekCover = peekCover,
                                    loadCover = loadCover,
                                    selecting = selecting,
                                    selected = checked,
                                    onToggleSelect = {
                                        selection = if (checked) selection - key else selection + key
                                    },
                                    onRemoveSingle = { pendingSingleDevice = book },
                                )
                                if (index < state.deviceBooks.lastIndex) {
                                    BookdockInsetDivider(startIndent = 70.dp)
                                }
                            }
                        }
                    }
                }

                val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                Spacer(Modifier.height(if (selecting) navBarBottom + 68.dp else 16.dp))
            }

            if (selecting) {
                val allSelected = allKeys.isNotEmpty() && activeSelection == allKeys
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .hazeEffect(
                            state = bottomBarHazeState,
                            style = bookdockFrostStyle(backgroundColor = colors.groupedCanvas),
                        )
                        .consumeChromePointers(),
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
        }
    }

    val singleServer = pendingSingleServer
    if (singleServer != null) {
        BookdockDialog(
            onDismissRequest = { pendingSingleServer = null },
            title = stringResource(R.string.storage_remove_cache_title),
            message = stringResource(R.string.storage_remove_cache_message),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { pendingSingleServer = null },
                trailingText = stringResource(R.string.remove_offline_copy),
                onTrailingClick = {
                    pendingSingleServer = null
                    onClearServerCaches(listOf(singleServer.bookId))
                },
                trailingDestructive = true,
            )
        }
    }

    val singleDevice = pendingSingleDevice
    if (singleDevice != null) {
        BookdockDialog(
            onDismissRequest = { pendingSingleDevice = null },
            title = stringResource(R.string.storage_trash_device_title),
            message = stringResource(R.string.storage_trash_device_single_message_fmt, singleDevice.title),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { pendingSingleDevice = null },
                trailingText = stringResource(R.string.storage_trash_device_action),
                onTrailingClick = {
                    pendingSingleDevice = null
                    onMoveDeviceBooksToTrash(listOf(singleDevice))
                },
                trailingDestructive = true,
            )
        }
    }

    if (confirmingBatch) {
        val selectedServerIds = activeSelection.mapNotNull { (it as? StorageSelectionKey.Server)?.bookId }
        val selectedDeviceIds = activeSelection.mapNotNull { (it as? StorageSelectionKey.Device)?.bookId }.toSet()
        val selectedDevices = state.deviceBooks.filter { it.id in selectedDeviceIds }
        val title = when {
            selectedServerIds.isNotEmpty() && selectedDevices.isEmpty() ->
                stringResource(R.string.storage_remove_cache_batch_title_fmt, selectedServerIds.size)
            selectedServerIds.isEmpty() && selectedDevices.isNotEmpty() ->
                stringResource(R.string.storage_trash_device_title)
            else ->
                stringResource(R.string.storage_clear_mixed_title_fmt, selectedServerIds.size + selectedDevices.size)
        }
        val message = when {
            selectedServerIds.isNotEmpty() && selectedDevices.isEmpty() ->
                stringResource(R.string.storage_remove_cache_message)
            selectedServerIds.isEmpty() && selectedDevices.isNotEmpty() ->
                stringResource(R.string.storage_trash_device_batch_message_fmt, selectedDevices.size)
            else ->
                stringResource(R.string.storage_trash_mixed_message_fmt, selectedServerIds.size, selectedDevices.size)
        }
        val actionLabel = when {
            selectedServerIds.isNotEmpty() && selectedDevices.isEmpty() ->
                stringResource(R.string.remove_offline_copy)
            selectedServerIds.isEmpty() && selectedDevices.isNotEmpty() ->
                stringResource(R.string.storage_trash_device_action)
            else ->
                stringResource(R.string.storage_confirm_clean)
        }
        BookdockDialog(
            onDismissRequest = { confirmingBatch = false },
            title = title,
            message = message,
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { confirmingBatch = false },
                trailingText = actionLabel,
                onTrailingClick = {
                    confirmingBatch = false
                    selecting = false
                    selection = emptySet()
                    if (selectedServerIds.isNotEmpty()) onClearServerCaches(selectedServerIds)
                    if (selectedDevices.isNotEmpty()) onMoveDeviceBooksToTrash(selectedDevices)
                },
                trailingDestructive = true,
            )
        }
    }
}

@Composable
private fun StorageEntryRow(
    coverItem: LibraryBookItem,
    coverIdentity: String,
    title: String,
    author: String?,
    detail: String,
    peekCover: CoverPeek,
    loadCover: CoverLoad,
    selecting: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onRemoveSingle: () -> Unit,
) {
    val colors = BookdockTheme.colors
    var coverBytes by remember(coverIdentity) { mutableStateOf(peekCover(coverItem, CoverTier.SMALL)) }
    var coverLoadFinished by remember(coverIdentity) { mutableStateOf(coverBytes != null || !coverItem.hasConfirmedCover) }
    LaunchedEffect(coverIdentity) {
        if (coverBytes == null) {
            coverBytes = loadCover(coverItem, CoverTier.SMALL)
        }
        coverLoadFinished = true
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .then(
                if (selecting) Modifier.clickable(role = Role.Checkbox, onClick = onToggleSelect)
                else Modifier
            )
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (selecting) {
            Icon(
                imageVector = if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) colors.ink else colors.inkTertiary,
                modifier = Modifier.size(22.dp),
            )
        }
        BookCoverView(
            title = coverItem.title,
            author = coverItem.displayAuthor,
            format = coverItem.format,
            paletteSeed = coverItem.paletteSeed,
            customPaletteId = coverItem.customPaletteId,
            coverBytes = coverBytes,
            coverIdentity = coverIdentity,
            displayMode = CoverDisplayMode.FULL_BOTTOM,
            compact = true,
            tier = CoverTier.SMALL,
            showQuietPlaceholder = coverItem.hasConfirmedCover && !coverLoadFinished,
            modifier = Modifier.width(44.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                fontSize = 14.5.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!author.isNullOrBlank()) {
                Text(
                    text = author,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = detail,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                color = colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!selecting) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onRemoveSingle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

private fun buildSectionHeader(title: String, countText: String, sizeText: String?): String =
    listOfNotNull(title, countText, sizeText).joinToString(" · ")
