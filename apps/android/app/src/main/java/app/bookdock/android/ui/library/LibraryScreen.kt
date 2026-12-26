package app.bookdock.android.ui.library

import android.net.Uri
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.GridColumnsMode
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.LibrarySourceFilter
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGlassSurface
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockMenuSection
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    state: AppUiState,
    gridState: LazyGridState = rememberLazyGridState(),
    loadCover: suspend (LibraryBookItem) -> ByteArray?,
    onImportUris: (List<Uri>) -> Unit,
    onSelectLibrary: (ServerLibrary?) -> Unit,
    onSetViewingTrash: (Boolean) -> Unit,
    onSetSearchQuery: (String) -> Unit,
    onSetSourceFilter: (LibrarySourceFilter) -> Unit,
    onSelectSort: (BookSortField) -> Unit,
    onSetShowsHiddenBooks: (Boolean) -> Unit,
    onResetFilters: () -> Unit,
    onSetGridColumns: (GridColumnsMode) -> Unit,
    onSetCoverDisplayMode: (CoverDisplayMode) -> Unit,
    onRefresh: () -> Unit,
    onOpenBook: (LibraryBookItem) -> Unit,
    onOpenBookDetail: (LibraryBookItem) -> Unit,
    onToggleBookPinned: (LibraryBookItem) -> Unit,
    onToggleBookHidden: (LibraryBookItem) -> Unit,
    onDownloadBook: (LibraryBookItem.Server) -> Unit,
    onRemoveDownload: (LibraryBookItem.Server) -> Unit,
    onMoveBookToTrash: (LibraryBookItem, Boolean) -> Unit,
    onRestoreBookFromTrash: (LibraryBookItem) -> Unit,
    onPurgeBookFromTrash: (LibraryBookItem) -> Unit,
    onEmptyTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    var showLibrarySheet by remember { mutableStateOf(false) }
    var showFilterMenu by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(state.searchQuery.isNotEmpty()) }
    var pendingTrashTarget by remember { mutableStateOf<LibraryBookItem?>(null) }
    var selectedTrashBook by remember { mutableStateOf<LibraryBookItem?>(null) }
    var confirmingPurgeBook by remember { mutableStateOf<LibraryBookItem?>(null) }
    var confirmingEmptyTrash by remember { mutableStateOf(false) }

    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    BackHandler(enabled = state.viewingTrash || searchExpanded) {
        if (searchExpanded) {
            searchExpanded = false
            onSetSearchQuery("")
        } else if (state.viewingTrash) {
            onSetViewingTrash(false)
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) onImportUris(uris)
    }

    val title = when {
        state.viewingTrash -> stringResource(R.string.recently_deleted)
        state.activeLibrary != null -> state.activeLibrary.name
        else -> stringResource(R.string.personal_library)
    }
    val visibleBooks = state.visibleBooks
    val canOrganizePersonal = !state.viewingTrash && state.activeLibrary == null

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            // Calm, editorial top bar + large title (mirrors iOS LibraryView).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (state.viewingTrash) {
                    BookdockIconButton(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.action_back),
                        onClick = { onSetViewingTrash(false) },
                    )
                } else {
                    BookdockIconButton(
                        icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                        contentDescription = stringResource(R.string.switch_library),
                        onClick = { showLibrarySheet = true },
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (state.viewingTrash) {
                        if (visibleBooks.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.empty_trash),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.destructive,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { confirmingEmptyTrash = true }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    } else {
                        BookdockIconButton(
                            icon = Icons.Outlined.Search,
                            contentDescription = stringResource(R.string.search_books),
                            onClick = {
                                if (searchExpanded) {
                                    searchExpanded = false
                                    onSetSearchQuery("")
                                } else {
                                    searchExpanded = true
                                }
                            },
                        )
                        Box {
                            BookdockIconButton(
                                icon = Icons.Outlined.Tune,
                                contentDescription = stringResource(R.string.filters_and_view),
                                onClick = { showFilterMenu = true },
                            )
                            LibraryFilterDropdown(
                                expanded = showFilterMenu,
                                onDismiss = { showFilterMenu = false },
                                showSourceFilter = state.isConnected && state.activeLibrary == null,
                                showHiddenOption = state.activeLibrary == null,
                                hasActiveFilters = state.hasActiveFilters,
                                sourceFilter = state.sourceFilter,
                                sortField = state.sortField,
                                sortOrder = state.sortOrder,
                                showsHiddenBooks = state.showsHiddenBooks,
                                gridColumns = state.gridColumns,
                                coverDisplayMode = state.coverDisplayMode,
                                onSetSourceFilter = onSetSourceFilter,
                                onSelectSort = onSelectSort,
                                onSetShowsHiddenBooks = onSetShowsHiddenBooks,
                                onResetFilters = {
                                    searchExpanded = false
                                    onResetFilters()
                                },
                                onSetGridColumns = onSetGridColumns,
                                onSetCoverDisplayMode = onSetCoverDisplayMode,
                            )
                        }
                        if (state.activeLibrary == null) {
                            BookdockIconButton(
                                icon = Icons.Outlined.Add,
                                contentDescription = stringResource(R.string.import_book),
                                enabled = !state.importingDeviceBook,
                                iconSize = 23.dp,
                                onClick = { openDocumentLauncher.launch(arrayOf("*/*")) },
                            )
                        }
                    }
                }
            }

            Text(
                text = title,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            )

            AnimatedVisibility(visible = !state.viewingTrash && searchExpanded) {
                Surface(
                    shape = CircleShape,
                    color = colors.surfaceMuted,
                    border = BorderStroke(0.5.dp, colors.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .height(38.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = colors.inkTertiary,
                            modifier = Modifier.size(17.dp),
                        )
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (state.searchQuery.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.search_books_hint),
                                    fontSize = 14.sp,
                                    color = colors.inkTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = state.searchQuery,
                                onValueChange = onSetSearchQuery,
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = colors.ink,
                                    fontSize = 14.sp,
                                ),
                                cursorBrush = SolidColor(colors.ink),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester),
                            )
                        }
                        if (state.searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.clear_filters),
                                tint = colors.inkSecondary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { onSetSearchQuery("") },
                            )
                        }
                    }
                }
            }

            // Trash summary line (mirrors iOS LibraryView activeFilterChips)
            if (state.viewingTrash && visibleBooks.isNotEmpty()) {
                val totalBytes = visibleBooks.sumOf { it.fileSize }
                val summaryParts = buildList {
                    add(stringResource(R.string.library_book_count_fmt, visibleBooks.size))
                    if (totalBytes > 0L) add(Formatter.formatShortFileSize(context, totalBytes))
                }
                Text(
                    text = summaryParts.joinToString(" · "),
                    fontSize = 12.5.sp,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            // Active filter chips (source filter / hidden books) in personal library.
            val showSourceChip = !state.viewingTrash && state.isConnected &&
                state.activeLibrary == null && state.sourceFilter != LibrarySourceFilter.ALL
            val showHiddenChip = !state.viewingTrash && state.activeLibrary == null && state.showsHiddenBooks
            if (showSourceChip || showHiddenChip) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showSourceChip) {
                        val label = when (state.sourceFilter) {
                            LibrarySourceFilter.ALL -> stringResource(R.string.source_all)
                            LibrarySourceFilter.DEVICE -> stringResource(R.string.source_device)
                            LibrarySourceFilter.SERVER -> stringResource(R.string.source_server)
                            LibrarySourceFilter.DOWNLOADED -> stringResource(R.string.source_downloaded)
                        }
                        LibraryFilterChip(
                            label = label,
                            onClear = { onSetSourceFilter(LibrarySourceFilter.ALL) },
                        )
                    }
                    if (showHiddenChip) {
                        LibraryFilterChip(
                            label = stringResource(R.string.show_hidden_books),
                            onClear = { onSetShowsHiddenBooks(false) },
                        )
                    }
                }
            }

            PullToRefreshBox(
                isRefreshing = (if (state.viewingTrash) state.loadingTrash else state.loadingCatalog) && visibleBooks.isNotEmpty(),
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    !state.catalogInitialized ||
                        ((if (state.viewingTrash) state.loadingTrash else state.loadingCatalog) && visibleBooks.isEmpty()) -> {
                        LibrarySkeletonGrid(
                            gridColumns = state.gridColumns,
                            coverDisplayMode = state.coverDisplayMode,
                        )
                    }
                    !state.viewingTrash && visibleBooks.isEmpty() && state.libraryLoadError != null -> {
                        LibraryErrorState(
                            message = state.libraryLoadError,
                            onRetry = onRefresh,
                        )
                    }
                    visibleBooks.isEmpty() -> {
                        if (state.viewingTrash) {
                            TrashEmptyState()
                        } else {
                            val isFiltered = state.activeLibrary != null || state.hasActiveFilters
                            LibraryEmptyState(
                                isFiltered = isFiltered,
                                canImport = state.activeLibrary == null,
                                onClearFilters = {
                                    if (state.activeLibrary != null) onSelectLibrary(null)
                                    searchExpanded = false
                                    onResetFilters()
                                },
                                onImport = { openDocumentLauncher.launch(arrayOf("*/*")) },
                            )
                        }
                    }
                    else -> {
                        val columns = when (state.gridColumns) {
                            GridColumnsMode.AUTO -> GridCells.Adaptive(minSize = 112.dp)
                            GridColumnsMode.TWO -> GridCells.Fixed(2)
                            GridColumnsMode.THREE -> GridCells.Fixed(3)
                        }
                        val hSpacing = if (state.gridColumns == GridColumnsMode.THREE) 12.dp else 16.dp
                        val vSpacing = if (state.gridColumns == GridColumnsMode.THREE) 14.dp else 18.dp
                        LazyVerticalGrid(
                            columns = columns,
                            state = gridState,
                            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(hSpacing),
                            verticalArrangement = Arrangement.spacedBy(vSpacing),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(
                                items = visibleBooks,
                                key = { it.stableId },
                            ) { item ->
                                BookGridCard(
                                    item = item,
                                    displayMode = state.coverDisplayMode,
                                    isHighlighted = state.highlightedBookId == item.stableId,
                                    isDownloading = item is LibraryBookItem.Server && item.book.id in state.downloadingBookIds,
                                    isTrashMode = state.viewingTrash,
                                    canOrganize = canOrganizePersonal && (item.isDevice || (item as? LibraryBookItem.Server)?.book?.isOwned == true),
                                    loadCover = loadCover,
                                    onOpen = {
                                        if (state.viewingTrash) selectedTrashBook = item
                                        else onOpenBook(item)
                                    },
                                    onOpenDetail = if (!state.viewingTrash) {
                                        { onOpenBookDetail(item) }
                                    } else null,
                                    onTogglePin = if (canOrganizePersonal) {
                                        { onToggleBookPinned(item) }
                                    } else null,
                                    onToggleHide = if (canOrganizePersonal) {
                                        { onToggleBookHidden(item) }
                                    } else null,
                                    onDownload = if (!state.viewingTrash && item is LibraryBookItem.Server) {
                                        { onDownloadBook(item) }
                                    } else null,
                                    onRemoveDownload = if (!state.viewingTrash && item is LibraryBookItem.Server) {
                                        { onRemoveDownload(item) }
                                    } else null,
                                    onMoveToTrash = if (canOrganizePersonal) {
                                        { pendingTrashTarget = item }
                                    } else null,
                                    onRestoreFromTrash = if (state.viewingTrash) {
                                        { onRestoreBookFromTrash(item) }
                                    } else null,
                                    onPurgeFromTrash = if (state.viewingTrash) {
                                        { confirmingPurgeBook = item }
                                    } else null,
                                )
                            }

                            if (!state.viewingTrash) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Text(
                                        text = stringResource(R.string.library_book_count_fmt, visibleBooks.size),
                                        fontSize = 12.5.sp,
                                        color = colors.inkTertiary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp, bottom = 12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.importingDeviceBook) {
            BookdockGlassSurface(
                shape = CircleShape,
                modifier = Modifier.align(Alignment.Center),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(17.dp),
                        color = colors.ink,
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = stringResource(R.string.importing_book),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                    )
                }
            }
        }
    }

    if (showLibrarySheet) {
        BookdockSheet(
            onDismissRequest = { showLibrarySheet = false },
            containerColor = colors.groupedCanvas,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.switch_library),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                    BookdockCloseButton(
                        contentDescription = stringResource(R.string.action_close),
                        onClick = { showLibrarySheet = false },
                    )
                }

                BookdockGroupedCard {
                    LibrarySheetRow(
                        title = stringResource(R.string.personal_library),
                        subtitle = null,
                        selected = !state.viewingTrash && state.activeLibrary == null,
                        onClick = {
                            showLibrarySheet = false
                            onSelectLibrary(null)
                        },
                    )
                }

                if (state.isConnected && state.sharedLibraries.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.shared_libraries),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                        BookdockGroupedCard {
                            state.sharedLibraries.forEachIndexed { index, lib ->
                                LibrarySheetRow(
                                    title = lib.name,
                                    subtitle = lib.ownerUsername,
                                    selected = !state.viewingTrash && state.activeLibrary?.id == lib.id,
                                    onClick = {
                                        showLibrarySheet = false
                                        onSelectLibrary(lib)
                                    },
                                )
                                if (index < state.sharedLibraries.lastIndex) {
                                    BookdockInsetDivider(startIndent = 16.dp)
                                }
                            }
                        }
                    }
                }

                // Recently Deleted (Trash) entry mirrors iOS LibraryDirectorySheet
                BookdockGroupedCard {
                    LibrarySheetRow(
                        title = stringResource(R.string.recently_deleted),
                        subtitle = state.trashCount.takeIf { it > 0 }?.let {
                            stringResource(R.string.library_book_count_fmt, it)
                        },
                        selected = state.viewingTrash,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(19.dp),
                            )
                        },
                        onClick = {
                            showLibrarySheet = false
                            onSetViewingTrash(true)
                        },
                    )
                }
            }
        }
    }

    val trashTarget = pendingTrashTarget
    if (trashTarget != null) {
        BookdockDialog(
            onDismissRequest = { pendingTrashTarget = null },
            title = stringResource(R.string.move_to_trash_title_fmt, trashTarget.title),
            message = stringResource(R.string.move_to_trash_message),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.move_to_trash_keep_data),
                emphasized = true,
                onClick = {
                    pendingTrashTarget = null
                    onMoveBookToTrash(trashTarget, false)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.move_to_trash_clear_data),
                destructive = true,
                onClick = {
                    pendingTrashTarget = null
                    onMoveBookToTrash(trashTarget, true)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { pendingTrashTarget = null },
            )
        }
    }

    val trashMenuTarget = selectedTrashBook
    if (trashMenuTarget != null) {
        val deletedLabel = trashMenuTarget.deletedAtMs?.let { ts ->
            val dateText = DateFormat.getMediumDateFormat(context).format(Date(ts))
            stringResource(R.string.trash_deleted_at_fmt, dateText)
        }
        BookdockDialog(
            onDismissRequest = { selectedTrashBook = null },
            title = trashMenuTarget.title,
            message = deletedLabel,
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.trash_restore),
                emphasized = true,
                onClick = {
                    selectedTrashBook = null
                    onRestoreBookFromTrash(trashMenuTarget)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.trash_delete_permanently),
                destructive = true,
                onClick = {
                    selectedTrashBook = null
                    confirmingPurgeBook = trashMenuTarget
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { selectedTrashBook = null },
            )
        }
    }

    val purgeTarget = confirmingPurgeBook
    if (purgeTarget != null) {
        BookdockDialog(
            onDismissRequest = { confirmingPurgeBook = null },
            title = stringResource(R.string.trash_purge_title_fmt, purgeTarget.title),
            message = stringResource(R.string.trash_purge_message),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.trash_delete_permanently),
                destructive = true,
                onClick = {
                    confirmingPurgeBook = null
                    onPurgeBookFromTrash(purgeTarget)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { confirmingPurgeBook = null },
            )
        }
    }

    if (confirmingEmptyTrash) {
        BookdockDialog(
            onDismissRequest = { confirmingEmptyTrash = false },
            title = stringResource(R.string.empty_trash_title),
            message = stringResource(R.string.empty_trash_message, visibleBooks.size),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.trash_delete_permanently),
                destructive = true,
                onClick = {
                    confirmingEmptyTrash = false
                    onEmptyTrash()
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { confirmingEmptyTrash = false },
            )
        }
    }
}

@Composable
private fun LibraryFilterChip(
    label: String,
    onClear: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Surface(
        shape = CircleShape,
        color = colors.surfaceMuted,
        border = BorderStroke(0.5.dp, colors.cardBorder),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClear),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
            )
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.clear_filters),
                tint = colors.inkSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun LibrarySheetRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    leadingIcon: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            leadingIcon()
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = colors.ink,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 12.5.sp,
                    color = colors.inkSecondary,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = colors.ink,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun LibraryFilterDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    showSourceFilter: Boolean,
    showHiddenOption: Boolean,
    hasActiveFilters: Boolean,
    sourceFilter: LibrarySourceFilter,
    sortField: BookSortField,
    sortOrder: BookSortOrder,
    showsHiddenBooks: Boolean,
    gridColumns: GridColumnsMode,
    coverDisplayMode: CoverDisplayMode,
    onSetSourceFilter: (LibrarySourceFilter) -> Unit,
    onSelectSort: (BookSortField) -> Unit,
    onSetShowsHiddenBooks: (Boolean) -> Unit,
    onResetFilters: () -> Unit,
    onSetGridColumns: (GridColumnsMode) -> Unit,
    onSetCoverDisplayMode: (CoverDisplayMode) -> Unit,
) {
    val colors = BookdockTheme.colors
    BookdockPopupMenu(expanded = expanded, onDismissRequest = onDismiss) {
        BookdockMenuSection(stringResource(R.string.sort_by))
        for (field in BookSortField.entries) {
            val label = when (field) {
                BookSortField.LAST_READ -> stringResource(R.string.sort_last_read)
                BookSortField.TITLE -> stringResource(R.string.sort_title)
                BookSortField.AUTHOR -> stringResource(R.string.sort_author)
                BookSortField.CREATED_AT -> stringResource(R.string.sort_created_at)
            }
            val isSelected = sortField == field
            BookdockMenuItem(
                text = label,
                leadingIcon = if (isSelected) {
                    {
                        Icon(
                            imageVector = if (sortOrder == BookSortOrder.ASC) {
                                Icons.Outlined.ArrowUpward
                            } else {
                                Icons.Outlined.ArrowDownward
                            },
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else null,
                selected = isSelected,
                onClick = {
                    onSelectSort(field)
                    onDismiss()
                },
            )
        }

        if (showSourceFilter) {
            BookdockMenuDivider()
            BookdockMenuSection(stringResource(R.string.source_filter))
            for (option in LibrarySourceFilter.entries) {
                val label = when (option) {
                    LibrarySourceFilter.ALL -> stringResource(R.string.source_all)
                    LibrarySourceFilter.DEVICE -> stringResource(R.string.source_device)
                    LibrarySourceFilter.SERVER -> stringResource(R.string.source_server)
                    LibrarySourceFilter.DOWNLOADED -> stringResource(R.string.source_downloaded)
                }
                BookdockMenuItem(
                    text = label,
                    selected = sourceFilter == option,
                    onClick = {
                        onSetSourceFilter(option)
                        onDismiss()
                    },
                )
            }
        }

        BookdockMenuDivider()
        BookdockMenuSection(stringResource(R.string.grid_columns))
        for (option in GridColumnsMode.entries) {
            val label = when (option) {
                GridColumnsMode.AUTO -> stringResource(R.string.grid_columns_auto)
                GridColumnsMode.TWO -> stringResource(R.string.grid_columns_2)
                GridColumnsMode.THREE -> stringResource(R.string.grid_columns_3)
            }
            BookdockMenuItem(
                text = label,
                selected = gridColumns == option,
                onClick = {
                    onSetGridColumns(option)
                    onDismiss()
                },
            )
        }

        BookdockMenuDivider()
        BookdockMenuSection(stringResource(R.string.cover_display))
        for (option in CoverDisplayMode.entries) {
            val label = when (option) {
                CoverDisplayMode.FULL_BOTTOM -> stringResource(R.string.cover_fit_full)
                CoverDisplayMode.CROP_2X3 -> stringResource(R.string.cover_crop_2x3)
                CoverDisplayMode.CROP_3X4 -> stringResource(R.string.cover_crop_3x4)
            }
            BookdockMenuItem(
                text = label,
                selected = coverDisplayMode == option,
                onClick = {
                    onSetCoverDisplayMode(option)
                    onDismiss()
                },
            )
        }

        if (showHiddenOption) {
            BookdockMenuDivider()
            BookdockMenuItem(
                text = stringResource(R.string.show_hidden_books),
                leadingIcon = {
                    Icon(
                        imageVector = if (showsHiddenBooks) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(17.dp),
                    )
                },
                selected = showsHiddenBooks,
                onClick = {
                    onSetShowsHiddenBooks(!showsHiddenBooks)
                    onDismiss()
                },
            )
        }

        if (hasActiveFilters) {
            BookdockMenuDivider()
            BookdockMenuItem(
                text = stringResource(R.string.reset_filters),
                destructive = true,
                onClick = {
                    onResetFilters()
                    onDismiss()
                },
            )
        }
    }
}

@Composable
private fun TrashEmptyState() {
    val colors = BookdockTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.trash_empty_title),
            fontSize = 15.sp,
            color = colors.inkSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun LibrarySkeletonGrid(
    gridColumns: GridColumnsMode,
    coverDisplayMode: CoverDisplayMode,
) {
    val colors = BookdockTheme.colors
    val pulse by rememberInfiniteTransition(label = "skeletonPulse").animateFloat(
        initialValue = 0.45f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeletonAlpha",
    )
    val columns = when (gridColumns) {
        GridColumnsMode.AUTO -> GridCells.Adaptive(minSize = 112.dp)
        GridColumnsMode.TWO -> GridCells.Fixed(2)
        GridColumnsMode.THREE -> GridCells.Fixed(3)
    }
    val aspect = if (coverDisplayMode == CoverDisplayMode.CROP_2X3) 2f / 3f else 3f / 4f
    LazyVerticalGrid(
        columns = columns,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        userScrollEnabled = false,
        modifier = Modifier.fillMaxSize(),
    ) {
        items(6) {
            Column(
                modifier = Modifier.alpha(pulse),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                        .clip(RoundedCornerShape(topStart = 2.dp, bottomStart = 2.dp, topEnd = 5.dp, bottomEnd = 5.dp))
                        .background(colors.surfaceMuted),
                )
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(10.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceMuted),
                )
            }
        }
    }
}

@Composable
private fun LibraryEmptyState(
    isFiltered: Boolean,
    canImport: Boolean,
    onClearFilters: () -> Unit,
    onImport: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.MenuBook,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = stringResource(if (isFiltered) R.string.no_matching_books_title else R.string.no_books_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(if (isFiltered) R.string.no_matching_books_subtitle else R.string.no_books_subtitle),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            if (isFiltered) {
                BookdockPrimaryButton(
                    onClick = onClearFilters,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.clear_filters),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            } else if (canImport) {
                BookdockPrimaryButton(
                    onClick = onImport,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.add_books),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryErrorState(
    message: String,
    onRetry: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = colors.destructive,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = stringResource(R.string.load_failed_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
            )
            Text(
                text = message,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = colors.inkSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            BookdockPrimaryButton(onClick = onRetry) {
                Text(
                    text = stringResource(R.string.action_retry),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
