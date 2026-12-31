package app.bookdock.android.ui.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.DeviceCatalogStore
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.DirectoryOrderGroup
import app.bookdock.android.model.DirectoryRow
import app.bookdock.android.model.DirectorySortDirection
import app.bookdock.android.model.DirectorySortMode
import app.bookdock.android.model.DirectorySortPreference
import app.bookdock.android.model.LibraryInvitePreview
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.model.sortDirectoryCategories
import app.bookdock.android.model.sortDirectoryShelves
import app.bookdock.android.model.sortDirectoryTags
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockContextMenuController
import app.bookdock.android.ui.components.BookdockContextMenuOverlay
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogTextField
import app.bookdock.android.ui.components.BookdockDragHandle
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockMenuSection
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch

/**
 * Full library directory sheet mirroring iOS `LibraryDirectorySheet.swift`:
 * directory search, module visibility toggles, library switching/rename/discovery,
 * shelves, categories (including uncategorized & tree indentation), tags, sorting,
 * manual reordering, batch management, blurred context menus, empty states,
 * and recently deleted entry.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun LibraryDirectorySheet(
    state: AppUiState,
    personalLibraryTitle: String,
    personalBookCount: Int,
    onDismiss: () -> Unit,
    onRefreshDirectory: () -> Unit,
    onSelectLibrary: (ServerLibrary?) -> Unit,
    onSetViewingTrash: (Boolean) -> Unit,
    onSelectShelf: (String?) -> Unit,
    onSelectCategory: (List<String>?) -> Unit,
    onSelectTag: (String?) -> Unit,
    onSetModuleEnabled: (DirectoryKind, Boolean) -> Unit,
    onSetDirectorySort: (DirectoryKind, DirectorySortPreference) -> Unit,
    onRenamePersonalLibrary: suspend (String) -> String?,
    onCreateShelf: suspend (String) -> String?,
    onUpdateShelf: suspend (ServerShelf, String?, Boolean?, Boolean?) -> String?,
    onDeleteShelf: suspend (ServerShelf) -> String?,
    onApplyDirectoryChange: suspend (
        rows: List<DirectoryRow>,
        pinned: Boolean?,
        hidden: Boolean?,
        renameTo: String?,
        parentPath: List<String>?,
        updateParent: Boolean,
        clear: Boolean,
    ) -> String?,
    onReorderDirectory: suspend (DirectoryKind, List<DirectoryOrderGroup>) -> String?,
    onLoadDiscoverableLibraries: suspend () -> Result<List<ServerLibrary>>,
    onPreviewLibraryInvite: suspend (String) -> Result<LibraryInvitePreview>,
    onJoinLibraryByInvite: suspend (String, LibraryInvitePreview) -> Result<ServerLibrary>,
    onJoinLibrary: suspend (ServerLibrary, String?) -> Result<ServerLibrary>,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = LocalHapticFeedback.current
    val hazeState = rememberHazeState()
    val contextMenu = remember { BookdockContextMenuController() }
    val sheetOrigin = remember { BoundsHolder() }

    fun toSheetLocal(boundsInRoot: Rect): Rect = Rect(
        offset = boundsInRoot.topLeft - sheetOrigin.rect.topLeft,
        size = boundsInRoot.size,
    )

    var query by remember { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    val searchActive = searchFocused || query.isNotEmpty()
    val maxSearchRevealPx = with(density) { 46.dp.toPx() }
    val searchRevealPx = remember { HeaderOffset(0f) }

    LaunchedEffect(searchActive) {
        if (searchActive) {
            searchRevealPx.animateTo(maxSearchRevealPx)
        }
    }

    val searchNestedScroll = remember(searchActive, maxSearchRevealPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0f || searchActive || searchRevealPx.value <= 0f) return Offset.Zero
                val delta = maxOf(available.y, -searchRevealPx.value)
                searchRevealPx.snapTo((searchRevealPx.value + delta).coerceIn(0f, maxSearchRevealPx))
                return Offset(0f, delta)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (
                    source != NestedScrollSource.UserInput ||
                    searchActive ||
                    available.y <= 0f ||
                    searchRevealPx.value >= maxSearchRevealPx ||
                    listState.firstVisibleItemIndex != 0 ||
                    listState.firstVisibleItemScrollOffset != 0
                ) {
                    return Offset.Zero
                }
                val delta = minOf(available.y, maxSearchRevealPx - searchRevealPx.value)
                searchRevealPx.snapTo((searchRevealPx.value + delta).coerceIn(0f, maxSearchRevealPx))
                return Offset(0f, delta)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!searchActive) {
                    val current = searchRevealPx.value
                    if (current > 0f && current < maxSearchRevealPx) {
                        searchRevealPx.animateTo(if (current >= maxSearchRevealPx * 0.45f) maxSearchRevealPx else 0f)
                    }
                }
                return Velocity.Zero
            }
        }
    }
    var showModulesMenu by remember { mutableStateOf(false) }
    var showDiscovery by remember { mutableStateOf(false) }
    var managementRequest by remember { mutableStateOf<Pair<DirectoryKind, Boolean>?>(null) }

    var showRenamePersonal by remember { mutableStateOf(false) }
    var renamePersonalText by remember { mutableStateOf("") }
    var showCreateShelf by remember { mutableStateOf(false) }
    var newShelfText by remember { mutableStateOf("") }
    var renamingShelf by remember { mutableStateOf<ServerShelf?>(null) }
    var renameShelfText by remember { mutableStateOf("") }
    var deletingShelf by remember { mutableStateOf<ServerShelf?>(null) }
    var editingClassification by remember { mutableStateOf<DirectoryRow?>(null) }
    var editClassificationText by remember { mutableStateOf("") }
    var editCategoryParentPath by remember { mutableStateOf<List<String>?>(null) }
    var editCategoryInitialParent by remember { mutableStateOf<List<String>?>(null) }
    var clearingClassification by remember { mutableStateOf<DirectoryRow?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }

    val trimmedQuery = query.trim().lowercase()
    val enabledModules = state.enabledDirectoryModules

    val uncategorizedLabel = stringResource(R.string.directory_uncategorized)
    val showsPersonal = trimmedQuery.isEmpty() || personalLibraryTitle.lowercase().contains(trimmedQuery)
    val filteredShared = remember(state.sharedLibraries, trimmedQuery) {
        if (trimmedQuery.isEmpty()) state.sharedLibraries
        else state.sharedLibraries.filter { it.name.lowercase().contains(trimmedQuery) }
    }

    val visible = remember(state) { state.directory() }
    val all = remember(state) { state.directory(includeHidden = true) }
    val allShelves = all.shelves
    val allCategories = all.categories
    val allTags = all.tags

    val sortedShelves = remember(visible.shelves, state.directorySorts, trimmedQuery) {
        val sorted = sortDirectoryShelves(visible.shelves, state.directorySort(DirectoryKind.SHELF))
        if (trimmedQuery.isEmpty()) sorted
        else sorted.filter { it.name.lowercase().contains(trimmedQuery) }
    }
    val sortedCategories = remember(visible.categories, state.directorySorts, trimmedQuery) {
        val sorted = sortDirectoryCategories(visible.categories, state.directorySort(DirectoryKind.CATEGORY))
        if (trimmedQuery.isEmpty()) sorted
        else sorted.filter {
            it.name.lowercase().contains(trimmedQuery) ||
                it.path.joinToString(" / ").lowercase().contains(trimmedQuery)
        }
    }
    val sortedTags = remember(visible.tags, state.directorySorts, trimmedQuery) {
        val sorted = sortDirectoryTags(visible.tags, state.directorySort(DirectoryKind.TAG))
        if (trimmedQuery.isEmpty()) sorted
        else sorted.filter { it.name.lowercase().contains(trimmedQuery) }
    }
    val uncategorizedCount = remember(
        state.serverBooks,
        state.deviceBooks,
        state.deviceCatalogSnapshot,
        state.deviceCatalogUnavailable,
        state.connectedAccount,
        state.activeLibrary?.id,
        state.showsHiddenBooks,
        state.catalogVisibility,
        state.cachedCatalogVisibility,
    ) {
        val hiddenLookup = if (!state.showsHiddenBooks) state.makeHiddenServerLookup() else null
        val serverUncategorized = state.serverBooks.count { book ->
            (hiddenLookup == null || !hiddenLookup.isHidden(book)) && book.categoryPath.isEmpty()
        }
        if (state.activeLibrary == null) {
            val deviceUncategorized = state.deviceBooks.count { book ->
                val mem = state.deviceCatalogSnapshot.membership[book.id]
                (state.showsHiddenBooks || !state.deviceHidden(book)) && (mem == null || mem.categoryPath.isEmpty())
            }
            deviceUncategorized + serverUncategorized
        } else {
            serverUncategorized
        }
    }
    val showUncategorized = DirectoryKind.CATEGORY in enabledModules &&
        (trimmedQuery.isEmpty() || uncategorizedLabel.lowercase().contains(trimmedQuery))

    val showsEmptyState = !state.directoryLoading &&
        !(state.isConnected && state.directoryError != null &&
            state.directoryShelves.isEmpty() && state.directoryCategories.isEmpty() && state.directoryTags.isEmpty()) &&
        sortedShelves.isEmpty() &&
        sortedCategories.isEmpty() &&
        sortedTags.isEmpty() &&
        !showUncategorized &&
        (trimmedQuery.isEmpty() || (!showsPersonal && filteredShared.isEmpty()))

    val activeAnchorKey = contextMenu.activeRequest?.anchorKey

    LaunchedEffect(state.connectedAccount, state.activeLibrary?.id, state.personalLibrary?.id) {
        if (state.isConnected) {
            onRefreshDirectory()
        }
    }

    BookdockSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.groupedCanvas,
        showDragHandle = false,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .onGloballyPositioned { coords ->
                    sheetOrigin.rect = Rect(
                        offset = coords.positionInRoot(),
                        size = Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                    )
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .hazeSource(hazeState),
            ) {
                BookdockDragHandle()
                // Header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.align(Alignment.CenterStart)) {
                        BookdockIconButton(
                            icon = Icons.Outlined.MoreHoriz,
                            contentDescription = stringResource(R.string.directory_show_modules),
                            onClick = { showModulesMenu = true },
                        )
                        BookdockPopupMenu(
                            expanded = showModulesMenu,
                            onDismissRequest = { showModulesMenu = false },
                        ) {
                            BookdockMenuSection(text = stringResource(R.string.directory_show_modules))
                            DirectoryKind.entries.forEach { kind ->
                                val isEnabled = kind in enabledModules
                                BookdockMenuItem(
                                    text = stringResource(directoryKindTitleRes(kind)),
                                    selected = isEnabled,
                                    enabled = !(isEnabled && enabledModules.size <= 1),
                                    onClick = { onSetModuleEnabled(kind, !isEnabled) },
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.library_directory),
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    BookdockCloseButton(
                        contentDescription = stringResource(R.string.action_close),
                        onClick = onDismiss,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }

                // Directory search box (collapsed by default; pull down at top to reveal, matching iOS .searchable)
                val searchRevealHeight = with(density) { searchRevealPx.value.toDp() }
                val searchRevealAlpha = (searchRevealPx.value / maxSearchRevealPx).coerceIn(0f, 1f)
                if (searchRevealHeight > 0.dp || searchActive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(searchRevealHeight)
                            .clipToBounds()
                            .alpha(searchRevealAlpha)
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .background(colors.surface, CircleShape)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(17.dp),
                            )
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = TextStyle(color = colors.ink, fontSize = 15.sp),
                                cursorBrush = SolidColor(colors.ink),
                                modifier = Modifier
                                    .weight(1f)
                                    .onFocusChanged { searchFocused = it.isFocused },
                                decorationBox = { inner ->
                                    if (query.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.directory_search_placeholder),
                                            color = colors.inkTertiary,
                                            fontSize = 15.sp,
                                        )
                                    }
                                    inner()
                                },
                            )
                            if (query.isNotEmpty()) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.action_clear),
                                    tint = colors.inkTertiary,
                                    modifier = Modifier
                                        .size(17.dp)
                                        .clickable { query = "" },
                                )
                            }
                        }
                        if (searchActive) {
                            Text(
                                text = stringResource(R.string.action_cancel),
                                fontSize = 15.sp,
                                color = colors.ink,
                                modifier = Modifier
                                    .clickable {
                                        query = ""
                                        searchFocused = false
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                        scope.launch { searchRevealPx.animateTo(0f) }
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                }

                CompositionLocalProvider(LocalOverscrollFactory provides null) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .nestedScroll(searchNestedScroll),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item(key = "directory_sections") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                    // Libraries section
                    if (showsPersonal || filteredShared.isNotEmpty() || (state.isConnected && trimmedQuery.isEmpty())) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                text = stringResource(R.string.library_sheet_section_libraries),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(start = 14.dp),
                            )
                            BookdockGroupedCard {
                                if (showsPersonal) {
                                    val rowBounds = remember { BoundsHolder() }
                                    val anchorKey = "personal_library"
                                    val rowContent: @Composable () -> Unit = {
                                        DirectoryRowContent(
                                            title = personalLibraryTitle,
                                            trailingCount = personalBookCount,
                                            selected = !state.viewingTrash && state.activeLibrary == null,
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Outlined.LibraryBooks,
                                                    contentDescription = null,
                                                    tint = colors.ink,
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            },
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .alpha(if (activeAnchorKey == anchorKey) 0f else 1f)
                                            .onGloballyPositioned { coords ->
                                                rowBounds.rect = Rect(
                                                    offset = coords.positionInRoot(),
                                                    size = Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                                                )
                                            }
                                            .combinedClickable(
                                                onClick = {
                                                    onDismiss()
                                                    onSelectLibrary(null)
                                                },
                                                onLongClick = {
                                                    val bounds = rowBounds.rect
                                                    if ((!state.isConnected || state.personalLibrary != null) && !bounds.isEmpty) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        contextMenu.show(
                                                            BookdockContextMenuRequest(
                                                                anchorKey = anchorKey,
                                                                anchorBounds = toSheetLocal(bounds),
                                                                previewScale = 1.03f,
                                                                previewShadowShape = RoundedCornerShape(12.dp),
                                                                preview = {
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .background(colors.surface, RoundedCornerShape(12.dp)),
                                                                    ) { rowContent() }
                                                                },
                                                                menuContent = { _, runAfterDismiss ->
                                                                    BookdockMenuItem(
                                                                        text = stringResource(R.string.action_rename),
                                                                        onClick = {
                                                                            runAfterDismiss {
                                                                                renamePersonalText = personalLibraryTitle
                                                                                showRenamePersonal = true
                                                                            }
                                                                        },
                                                                    )
                                                                },
                                                            ),
                                                        )
                                                    }
                                                },
                                            ),
                                    ) { rowContent() }
                                }
                                if (state.isConnected) {
                                    filteredShared.forEach { lib ->
                                        BookdockInsetDivider(startIndent = 47.dp)
                                        DirectorySimpleRow(
                                            title = lib.name,
                                            trailingCount = lib.workCount,
                                            selected = !state.viewingTrash && state.activeLibrary?.id == lib.id,
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.PeopleOutline,
                                                    contentDescription = null,
                                                    tint = colors.ink,
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            },
                                            onClick = {
                                                onDismiss()
                                                onSelectLibrary(lib)
                                            },
                                        )
                                    }
                                    if (trimmedQuery.isEmpty()) {
                                        BookdockInsetDivider(startIndent = 47.dp)
                                        DirectorySimpleRow(
                                            title = stringResource(R.string.discovery_title),
                                            trailingCount = null,
                                            selected = false,
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.Explore,
                                                    contentDescription = null,
                                                    tint = colors.ink,
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            },
                                            titleColor = colors.ink,
                                            onClick = { showDiscovery = true },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Shelves section (personal library only — supports device & mixed shelves)
                    if (state.activeLibrary == null &&
                        DirectoryKind.SHELF in enabledModules &&
                        (sortedShelves.isNotEmpty() || trimmedQuery.isEmpty())
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            DirectorySectionHeader(
                                kind = DirectoryKind.SHELF,
                                pref = state.directorySort(DirectoryKind.SHELF),
                                canManage = true,
                                onSetSort = { onSetDirectorySort(DirectoryKind.SHELF, it) },
                                onOpenManagement = { orders -> managementRequest = DirectoryKind.SHELF to orders },
                            )
                            BookdockGroupedCard {
                                var wroteRow = false
                                if (state.selectedShelfId != null) {
                                    DirectorySimpleRow(
                                        title = stringResource(R.string.directory_all_shelves),
                                        trailingCount = null,
                                        selected = false,
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.ViewList,
                                                contentDescription = null,
                                                tint = colors.ink,
                                                modifier = Modifier.size(19.dp),
                                            )
                                        },
                                        titleColor = colors.ink,
                                        onClick = {
                                            onSelectShelf(null)
                                            onDismiss()
                                        },
                                    )
                                    wroteRow = true
                                }
                                sortedShelves.forEach { shelf ->
                                    if (wroteRow) BookdockInsetDivider(startIndent = 47.dp)
                                    wroteRow = true
                                    val rowBounds = remember(shelf.id) { BoundsHolder() }
                                    val anchorKey = "shelf:${shelf.id}"
                                    val rowContent: @Composable () -> Unit = {
                                        DirectoryRowContent(
                                            title = shelf.name,
                                            trailingCount = shelf.bookCount,
                                            selected = state.selectedShelfId == shelf.id,
                                            hidden = shelf.hidden,
                                            showDeviceBadge = state.isConnected && DeviceCatalogStore.isDeviceShelfId(shelf.id),
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = if (shelf.pinned) Icons.Outlined.PushPin else Icons.AutoMirrored.Outlined.ViewList,
                                                    contentDescription = null,
                                                    tint = colors.ink,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            },
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .alpha(if (activeAnchorKey == anchorKey) 0f else 1f)
                                            .onGloballyPositioned { coords ->
                                                rowBounds.rect = Rect(
                                                    offset = coords.positionInRoot(),
                                                    size = Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                                                )
                                            }
                                            .combinedClickable(
                                                onClick = {
                                                    onSelectShelf(shelf.id)
                                                    onDismiss()
                                                },
                                                onLongClick = {
                                                    val bounds = rowBounds.rect
                                                    if (!bounds.isEmpty) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        contextMenu.show(
                                                            BookdockContextMenuRequest(
                                                                anchorKey = anchorKey,
                                                                anchorBounds = toSheetLocal(bounds),
                                                                previewScale = 1.03f,
                                                                previewShadowShape = RoundedCornerShape(12.dp),
                                                                preview = {
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .background(colors.surface, RoundedCornerShape(12.dp)),
                                                                    ) { rowContent() }
                                                                },
                                                                menuContent = { _, runAfterDismiss ->
                                                                    BookdockMenuItem(
                                                                        text = stringResource(if (shelf.pinned) R.string.action_unpin else R.string.action_pin),
                                                                        onClick = {
                                                                            runAfterDismiss {
                                                                                scope.launch {
                                                                                    val err = onUpdateShelf(shelf, null, !shelf.pinned, null)
                                                                                    if (err != null) actionError = err
                                                                                }
                                                                            }
                                                                        },
                                                                    )
                                                                    BookdockMenuItem(
                                                                        text = stringResource(if (shelf.hidden) R.string.action_unhide else R.string.action_hide),
                                                                        onClick = {
                                                                            runAfterDismiss {
                                                                                scope.launch {
                                                                                    val err = onUpdateShelf(shelf, null, null, !shelf.hidden)
                                                                                    if (err != null) actionError = err
                                                                                }
                                                                            }
                                                                        },
                                                                    )
                                                                    BookdockMenuDivider()
                                                                    BookdockMenuItem(
                                                                        text = stringResource(R.string.action_rename),
                                                                        onClick = {
                                                                            runAfterDismiss {
                                                                                renameShelfText = shelf.name
                                                                                renamingShelf = shelf
                                                                            }
                                                                        },
                                                                    )
                                                                    BookdockMenuItem(
                                                                        text = stringResource(R.string.directory_delete_shelf),
                                                                        destructive = true,
                                                                        onClick = {
                                                                            runAfterDismiss { deletingShelf = shelf }
                                                                        },
                                                                    )
                                                                },
                                                            ),
                                                        )
                                                    }
                                                },
                                            ),
                                    ) { rowContent() }
                                }
                                if (trimmedQuery.isEmpty()) {
                                    if (wroteRow) BookdockInsetDivider(startIndent = 47.dp)
                                    DirectorySimpleRow(
                                        title = stringResource(R.string.directory_new_shelf),
                                        trailingCount = null,
                                        selected = false,
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.Add,
                                                contentDescription = null,
                                                tint = colors.ink,
                                                modifier = Modifier.size(19.dp),
                                            )
                                        },
                                        titleColor = colors.ink,
                                        onClick = {
                                            newShelfText = ""
                                            showCreateShelf = true
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // Categories section
                    if (DirectoryKind.CATEGORY in enabledModules &&
                        (sortedCategories.isNotEmpty() || showUncategorized)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            DirectorySectionHeader(
                                kind = DirectoryKind.CATEGORY,
                                pref = state.directorySort(DirectoryKind.CATEGORY),
                                canManage = state.canManageClassification,
                                onSetSort = { onSetDirectorySort(DirectoryKind.CATEGORY, it) },
                                onOpenManagement = { orders -> managementRequest = DirectoryKind.CATEGORY to orders },
                            )
                            BookdockGroupedCard {
                                var wroteRow = false
                                if (state.selectedCategoryPath != null) {
                                    DirectorySimpleRow(
                                        title = stringResource(R.string.directory_all_categories),
                                        trailingCount = null,
                                        selected = false,
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.FolderOpen,
                                                contentDescription = null,
                                                tint = colors.ink,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        titleColor = colors.ink,
                                        onClick = {
                                            onSelectCategory(null)
                                            onDismiss()
                                        },
                                    )
                                    wroteRow = true
                                }
                                if (showUncategorized) {
                                    if (wroteRow) BookdockInsetDivider(startIndent = 47.dp)
                                    wroteRow = true
                                    DirectorySimpleRow(
                                        title = uncategorizedLabel,
                                        trailingCount = uncategorizedCount,
                                        selected = state.selectedCategoryPath == emptyList<String>(),
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.FolderOpen,
                                                contentDescription = null,
                                                tint = colors.inkSecondary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        onClick = {
                                            onSelectCategory(emptyList())
                                            onDismiss()
                                        },
                                    )
                                }
                                sortedCategories.forEach { category ->
                                    if (wroteRow) BookdockInsetDivider(startIndent = 47.dp)
                                    wroteRow = true
                                    val row = DirectoryRow.Category(category)
                                    val indent = ((category.path.size - 1).coerceAtLeast(0) * 16).dp
                                    val rowBounds = remember(row.id) { BoundsHolder() }
                                    val rowContent: @Composable () -> Unit = {
                                        DirectoryRowContent(
                                            title = category.name,
                                            trailingCount = category.subtreeBookCount,
                                            selected = state.selectedCategoryPath == category.path,
                                            pinned = category.pinned,
                                            hidden = category.hidden,
                                            startPadding = 14.dp + indent,
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = if (category.path.size > 1) Icons.Outlined.FolderOpen else Icons.Outlined.Folder,
                                                    contentDescription = null,
                                                    tint = colors.ink,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            },
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .alpha(if (activeAnchorKey == row.id) 0f else 1f)
                                            .onGloballyPositioned { coords ->
                                                rowBounds.rect = Rect(
                                                    offset = coords.positionInRoot(),
                                                    size = Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                                                )
                                            }
                                            .combinedClickable(
                                                onClick = {
                                                    onSelectCategory(category.path)
                                                    onDismiss()
                                                },
                                                onLongClick = {
                                                    val bounds = rowBounds.rect
                                                    if (state.canManageClassification && !bounds.isEmpty) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        contextMenu.show(
                                                            BookdockContextMenuRequest(
                                                                anchorKey = row.id,
                                                                anchorBounds = toSheetLocal(bounds),
                                                                previewScale = 1.03f,
                                                                previewShadowShape = RoundedCornerShape(12.dp),
                                                                preview = {
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .background(colors.surface, RoundedCornerShape(12.dp)),
                                                                    ) { rowContent() }
                                                                },
                                                                menuContent = { _, runAfterDismiss ->
                                                                    ClassificationMenuItems(
                                                                        row = row,
                                                                        runAfterDismiss = runAfterDismiss,
                                                                        onTogglePin = {
                                                                            scope.launch {
                                                                                val err = onApplyDirectoryChange(listOf(row), !row.pinned, null, null, null, false, false)
                                                                                if (err != null) actionError = err
                                                                            }
                                                                        },
                                                                        onToggleHide = {
                                                                            scope.launch {
                                                                                val err = onApplyDirectoryChange(listOf(row), null, !row.hidden, null, null, false, false)
                                                                                if (err != null) actionError = err
                                                                            }
                                                                        },
                                                                        onEdit = {
                                                                            editClassificationText = category.name
                                                                            val initialParent = if (category.path.size == 2) listOf(category.path[0]) else null
                                                                            editCategoryInitialParent = initialParent
                                                                            editCategoryParentPath = initialParent
                                                                            editingClassification = row
                                                                        },
                                                                        onClear = { clearingClassification = row },
                                                                    )
                                                                },
                                                            ),
                                                        )
                                                    }
                                                },
                                            ),
                                    ) { rowContent() }
                                }
                            }
                        }
                    }

                    // Tags section
                    if (DirectoryKind.TAG in enabledModules && (sortedTags.isNotEmpty() ||
                        (trimmedQuery.isEmpty() && state.canManageClassification && allTags.isNotEmpty()))) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            DirectorySectionHeader(
                                kind = DirectoryKind.TAG,
                                pref = state.directorySort(DirectoryKind.TAG),
                                canManage = state.canManageClassification,
                                onSetSort = { onSetDirectorySort(DirectoryKind.TAG, it) },
                                onOpenManagement = { orders -> managementRequest = DirectoryKind.TAG to orders },
                            )
                            BookdockGroupedCard {
                                var wroteRow = false
                                if (state.selectedTagName != null) {
                                    DirectorySimpleRow(
                                        title = stringResource(R.string.directory_all_tags),
                                        trailingCount = null,
                                        selected = false,
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.Sell,
                                                contentDescription = null,
                                                tint = colors.ink,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        titleColor = colors.ink,
                                        onClick = {
                                            onSelectTag(null)
                                            onDismiss()
                                        },
                                    )
                                    wroteRow = true
                                }
                                sortedTags.forEach { tag ->
                                    if (wroteRow) BookdockInsetDivider(startIndent = 47.dp)
                                    wroteRow = true
                                    val row = DirectoryRow.Tag(tag)
                                    val rowBounds = remember(row.id) { BoundsHolder() }
                                    val rowContent: @Composable () -> Unit = {
                                        DirectoryRowContent(
                                            title = tag.name,
                                            trailingCount = tag.bookCount,
                                            selected = state.selectedTagName == tag.name,
                                            pinned = tag.pinned,
                                            hidden = tag.hidden,
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.Sell,
                                                    contentDescription = null,
                                                    tint = colors.ink,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            },
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .alpha(if (activeAnchorKey == row.id) 0f else 1f)
                                            .onGloballyPositioned { coords ->
                                                rowBounds.rect = Rect(
                                                    offset = coords.positionInRoot(),
                                                    size = Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                                                )
                                            }
                                            .combinedClickable(
                                                onClick = {
                                                    onSelectTag(tag.name)
                                                    onDismiss()
                                                },
                                                onLongClick = {
                                                    val bounds = rowBounds.rect
                                                    if (state.canManageClassification && !bounds.isEmpty) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        contextMenu.show(
                                                            BookdockContextMenuRequest(
                                                                anchorKey = row.id,
                                                                anchorBounds = toSheetLocal(bounds),
                                                                previewScale = 1.03f,
                                                                previewShadowShape = RoundedCornerShape(12.dp),
                                                                preview = {
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .background(colors.surface, RoundedCornerShape(12.dp)),
                                                                    ) { rowContent() }
                                                                },
                                                                menuContent = { _, runAfterDismiss ->
                                                                    ClassificationMenuItems(
                                                                        row = row,
                                                                        runAfterDismiss = runAfterDismiss,
                                                                        onTogglePin = {
                                                                            scope.launch {
                                                                                val err = onApplyDirectoryChange(listOf(row), !row.pinned, null, null, null, false, false)
                                                                                if (err != null) actionError = err
                                                                            }
                                                                        },
                                                                        onToggleHide = {
                                                                            scope.launch {
                                                                                val err = onApplyDirectoryChange(listOf(row), null, !row.hidden, null, null, false, false)
                                                                                if (err != null) actionError = err
                                                                            }
                                                                        },
                                                                        onEdit = {
                                                                            editClassificationText = tag.name
                                                                            editingClassification = row
                                                                        },
                                                                        onClear = { clearingClassification = row },
                                                                    )
                                                                },
                                                            ),
                                                        )
                                                    }
                                                },
                                            ),
                                    ) { rowContent() }
                                }
                            }
                        }
                    }

                    if (state.deviceCatalogUnavailable) {
                        BookdockGroupedCard {
                            Text(stringResource(R.string.directory_read_error), Modifier.padding(14.dp), color = colors.destructive)
                            TextButton(onClick = onRefreshDirectory) { Text(stringResource(R.string.action_retry)) }
                        }
                    }

                    // Loading / Error / Empty states
                    if (state.isConnected && state.directoryLoading &&
                        state.directoryShelves.isEmpty() && state.directoryCategories.isEmpty() && state.directoryTags.isEmpty()
                    ) {
                        BookdockGroupedCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text(
                                    text = stringResource(R.string.loading),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                    } else if (state.isConnected && state.directoryError != null) {
                        BookdockGroupedCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = state.directoryError,
                                    fontSize = 13.5.sp,
                                    color = colors.inkSecondary,
                                )
                                TextButton(onClick = onRefreshDirectory) {
                                    Text(text = stringResource(R.string.action_retry), color = colors.ink)
                                }
                            }
                        }
                    } else if (showsEmptyState) {
                        BookdockGroupedCard {
                            Text(
                                text = stringResource(
                                    if (trimmedQuery.isEmpty()) R.string.directory_empty else R.string.directory_empty_search,
                                ),
                                fontSize = 14.sp,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }

                    // Recently Deleted entry
                    if (trimmedQuery.isEmpty()) {
                        BookdockGroupedCard {
                            DirectorySimpleRow(
                                title = stringResource(R.string.recently_deleted),
                                trailingCount = state.trashCount,
                                selected = state.viewingTrash,
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(19.dp),
                                    )
                                },
                                onClick = {
                                    onDismiss()
                                    onSetViewingTrash(true)
                                },
                            )
                        }
                    }
                        }
                    }
                }
                }
            }

            val activeRequest = contextMenu.activeRequest
            if (activeRequest != null) {
                BookdockContextMenuOverlay(
                    request = activeRequest,
                    hazeState = hazeState,
                    isDismissing = contextMenu.isDismissing,
                    includeWindowInsets = false,
                    onDismiss = { contextMenu.dismiss() },
                    onRunAfterDismiss = { action -> contextMenu.dismissAndRun(action) },
                    onDismissFinished = { contextMenu.finishDismiss() },
                )
            }
        }
    }

    // Sub-sheets
    val mgmt = managementRequest
    if (mgmt != null) {
        val (kind, ordersItems) = mgmt
        val rows = when (kind) {
            DirectoryKind.SHELF -> sortDirectoryShelves(allShelves, state.directorySort(kind)).map { DirectoryRow.Shelf(it) }
            DirectoryKind.CATEGORY -> sortDirectoryCategories(allCategories, state.directorySort(kind)).map { DirectoryRow.Category(it) }
            DirectoryKind.TAG -> sortDirectoryTags(allTags, state.directorySort(kind)).map { DirectoryRow.Tag(it) }
        }
        DirectoryManagementSheet(
            kind = kind,
            title = stringResource(directoryKindTitleRes(kind)),
            ordersItems = ordersItems,
            showDeviceBadge = state.isConnected && kind == DirectoryKind.SHELF,
            initialRows = rows,
            initialGroups = if (ordersItems) state.directoryOrderGroups(kind) else emptyList(),
            onDismiss = { managementRequest = null },
            onSaveOrder = { keys -> onReorderDirectory(kind, keys) },
            onApplyBatch = { targetRows, pinned, hidden, clear ->
                onApplyDirectoryChange(targetRows, pinned, hidden, null, null, false, clear)
            },
        )
    }

    if (showDiscovery) {
        LibraryDiscoverySheet(
            initialLibraries = state.libraries.filter { it.isShared && it.visibility != "private" },
            instanceUrl = state.connectedAccount?.instanceUrl,
            onDismiss = { showDiscovery = false },
            onLoadDiscoverable = onLoadDiscoverableLibraries,
            onPreviewInvite = onPreviewLibraryInvite,
            onJoinByInvite = onJoinLibraryByInvite,
            onJoinLibrary = onJoinLibrary,
            onEnterLibrary = { lib ->
                onSelectLibrary(lib)
                onDismiss()
            },
        )
    }

    // Rename Personal Library Dialog
    if (showRenamePersonal) {
        BookdockDialog(
            onDismissRequest = { showRenamePersonal = false },
            title = stringResource(R.string.directory_rename_personal_library),
        ) {
            BookdockDialogTextField(
                value = renamePersonalText,
                onValueChange = { renamePersonalText = it },
                placeholder = stringResource(R.string.directory_library_name),
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_save),
                emphasized = true,
                enabled = renamePersonalText.trim().isNotEmpty(),
                onClick = {
                    val trimmed = renamePersonalText.trim()
                    showRenamePersonal = false
                    if (trimmed != personalLibraryTitle) {
                        scope.launch {
                            val err = onRenamePersonalLibrary(trimmed)
                            if (err != null) actionError = err
                        }
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { showRenamePersonal = false },
            )
        }
    }

    // Create Shelf Dialog
    if (showCreateShelf) {
        BookdockDialog(
            onDismissRequest = { showCreateShelf = false },
            title = stringResource(R.string.directory_new_shelf),
        ) {
            BookdockDialogTextField(
                value = newShelfText,
                onValueChange = { newShelfText = it },
                placeholder = stringResource(R.string.directory_shelf_name),
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.directory_create),
                emphasized = true,
                enabled = newShelfText.trim().isNotEmpty(),
                onClick = {
                    val trimmed = newShelfText.trim()
                    showCreateShelf = false
                    scope.launch {
                        val err = onCreateShelf(trimmed)
                        if (err != null) actionError = err
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { showCreateShelf = false },
            )
        }
    }

    // Rename Shelf Dialog
    val targetRenameShelf = renamingShelf
    if (targetRenameShelf != null) {
        BookdockDialog(
            onDismissRequest = { renamingShelf = null },
            title = stringResource(R.string.directory_rename_shelf),
        ) {
            BookdockDialogTextField(
                value = renameShelfText,
                onValueChange = { renameShelfText = it },
                placeholder = stringResource(R.string.directory_shelf_name),
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_save),
                emphasized = true,
                enabled = renameShelfText.trim().isNotEmpty(),
                onClick = {
                    val trimmed = renameShelfText.trim()
                    renamingShelf = null
                    scope.launch {
                        val err = onUpdateShelf(targetRenameShelf, trimmed, null, null)
                        if (err != null) actionError = err
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { renamingShelf = null },
            )
        }
    }

    // Delete Shelf Dialog
    val targetDeleteShelf = deletingShelf
    if (targetDeleteShelf != null) {
        BookdockDialog(
            onDismissRequest = { deletingShelf = null },
            title = stringResource(R.string.directory_delete_shelf_confirm_fmt, targetDeleteShelf.name),
            message = stringResource(R.string.directory_delete_shelf_message),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.directory_delete_shelf),
                destructive = true,
                onClick = {
                    deletingShelf = null
                    scope.launch {
                        val err = onDeleteShelf(targetDeleteShelf)
                        if (err != null) actionError = err
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { deletingShelf = null },
            )
        }
    }

    // Edit Category / Tag Dialog (with parent selector for leaf/2nd-level categories matching iOS DirectoryValueEditor)
    val editRow = editingClassification
    if (editRow != null) {
        val isCategory = editRow.kind == DirectoryKind.CATEGORY
        val catRow = (editRow as? DirectoryRow.Category)?.category
        val canEditParent = catRow != null && (
            catRow.path.size == 2 || allCategories.none { it.parentId == catRow.id }
        )
        val parentOptions = remember(allCategories, catRow?.id, canEditParent) {
            if (!canEditParent) emptyList()
            else allCategories.filter { it.parentId == null && it.id != catRow.id }
        }
        BookdockDialog(
            onDismissRequest = { editingClassification = null },
            title = stringResource(if (isCategory) R.string.directory_edit_category else R.string.directory_rename_tag),
        ) {
            BookdockDialogTextField(
                value = editClassificationText,
                onValueChange = { editClassificationText = it },
                placeholder = stringResource(if (isCategory) R.string.directory_category_name else R.string.directory_tag_name),
            )
            if (isCategory && canEditParent && parentOptions.isNotEmpty()) {
                var showParentMenu by remember { mutableStateOf(false) }
                val parentLabel = editCategoryParentPath?.joinToString(" / ")
                    ?: stringResource(R.string.directory_parent_none)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showParentMenu = true }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.directory_parent_category),
                        fontSize = 13.5.sp,
                        color = colors.inkSecondary,
                    )
                    // Anchor popup menu directly to the value trigger so it opens right underneath it.
                    Box {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = parentLabel,
                                fontSize = 13.5.sp,
                                color = colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = Icons.Outlined.KeyboardArrowDown,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        BookdockPopupMenu(
                            expanded = showParentMenu,
                            onDismissRequest = { showParentMenu = false },
                        ) {
                            BookdockMenuItem(
                                text = stringResource(R.string.directory_parent_none),
                                selected = editCategoryParentPath == null,
                                onClick = {
                                    editCategoryParentPath = null
                                    showParentMenu = false
                                },
                            )
                            parentOptions.forEach { option ->
                                BookdockMenuItem(
                                    text = option.name,
                                    selected = editCategoryParentPath == option.path,
                                    onClick = {
                                        editCategoryParentPath = option.path
                                        showParentMenu = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_save),
                emphasized = true,
                enabled = editClassificationText.trim().isNotEmpty(),
                onClick = {
                    val trimmed = editClassificationText.trim()
                    val nextParent = editCategoryParentPath
                    val updateParent = isCategory && canEditParent && nextParent != editCategoryInitialParent
                    editingClassification = null
                    scope.launch {
                        val err = onApplyDirectoryChange(
                            listOf(editRow),
                            null,
                            null,
                            trimmed,
                            nextParent,
                            updateParent,
                            false,
                        )
                        if (err != null) actionError = err
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { editingClassification = null },
            )
        }
    }

    // Clear Category / Tag Dialog
    val clearRow = clearingClassification
    if (clearRow != null) {
        val isCategory = clearRow.kind == DirectoryKind.CATEGORY
        BookdockDialog(
            onDismissRequest = { clearingClassification = null },
            title = stringResource(R.string.directory_clear_confirm_fmt, clearRow.title),
            message = stringResource(
                if (isCategory) R.string.directory_clear_category_message else R.string.directory_clear_tag_message,
            ),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_clear),
                destructive = true,
                onClick = {
                    clearingClassification = null
                    scope.launch {
                        val err = onApplyDirectoryChange(listOf(clearRow), null, null, null, null, false, true)
                        if (err != null) actionError = err
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { clearingClassification = null },
            )
        }
    }

    val err = actionError
    if (err != null) {
        BookdockDialog(
            onDismissRequest = { actionError = null },
            title = stringResource(R.string.directory_operation_title),
            message = err,
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_ok),
                emphasized = true,
                onClick = { actionError = null },
            )
        }
    }
}

@Composable
private fun DirectoryRowContent(
    title: String,
    trailingCount: Int?,
    selected: Boolean,
    leadingIcon: @Composable () -> Unit,
    pinned: Boolean = false,
    hidden: Boolean = false,
    showDeviceBadge: Boolean = false,
    startPadding: androidx.compose.ui.unit.Dp = 14.dp,
    titleColor: Color = BookdockTheme.colors.ink,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .padding(start = startPadding, end = 14.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        leadingIcon()
        Text(
            text = title,
            fontSize = 15.sp,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (showDeviceBadge) {
            Text(
                text = stringResource(R.string.directory_shelf_device_badge),
                fontSize = 11.sp,
                color = colors.inkSecondary,
                modifier = Modifier
                    .background(colors.groupedCanvas, CircleShape)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if (pinned) {
            Icon(
                imageVector = Icons.Outlined.PushPin,
                contentDescription = stringResource(R.string.action_pin),
                tint = colors.inkSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
        if (hidden) {
            Icon(
                imageVector = Icons.Outlined.VisibilityOff,
                contentDescription = stringResource(R.string.action_hide),
                tint = colors.inkSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
        if (trailingCount != null) {
            Text(
                text = trailingCount.toString(),
                fontSize = 13.sp,
                color = colors.inkTertiary,
            )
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
private fun DirectorySimpleRow(
    title: String,
    trailingCount: Int?,
    selected: Boolean,
    leadingIcon: @Composable () -> Unit,
    onClick: () -> Unit,
    titleColor: Color = BookdockTheme.colors.ink,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        DirectoryRowContent(
            title = title,
            trailingCount = trailingCount,
            selected = selected,
            leadingIcon = leadingIcon,
            titleColor = titleColor,
        )
    }
}

@Composable
private fun DirectorySectionHeader(
    kind: DirectoryKind,
    pref: DirectorySortPreference,
    canManage: Boolean,
    onSetSort: (DirectorySortPreference) -> Unit,
    onOpenManagement: (ordersItems: Boolean) -> Unit,
) {
    val colors = BookdockTheme.colors
    var showMenu by remember { mutableStateOf(false) }
    val dir = pref.effectiveDirection
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(directoryKindTitleRes(kind)),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = colors.inkSecondary,
            modifier = Modifier.weight(1f),
        )
        Box {
            Row(
                modifier = Modifier
                    .clickable { showMenu = true }
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(directorySortModeTitleRes(pref.mode)),
                    fontSize = 12.sp,
                    color = colors.inkSecondary,
                )
                Icon(
                    imageVector = when {
                        pref.mode == DirectorySortMode.MANUAL -> Icons.Outlined.KeyboardArrowDown
                        dir == DirectorySortDirection.ASC -> Icons.Outlined.ArrowUpward
                        else -> Icons.Outlined.ArrowDownward
                    },
                    contentDescription = stringResource(R.string.sort_label),
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(13.dp),
                )
            }
            BookdockPopupMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false },
            ) {
                BookdockMenuSection(text = stringResource(R.string.sort_label))
                DirectorySortMode.entries.forEach { mode ->
                    BookdockMenuItem(
                        text = stringResource(directorySortModeTitleRes(mode)),
                        selected = pref.mode == mode,
                        onClick = {
                            if (mode != pref.mode) {
                                val nextDir = if (mode == DirectorySortMode.MANUAL) null else mode.defaultDirection
                                onSetSort(DirectorySortPreference(mode = mode, dir = nextDir))
                            }
                            showMenu = false
                        },
                    )
                }
                if (pref.mode != DirectorySortMode.MANUAL) {
                    BookdockMenuDivider()
                    DirectorySortDirection.entries.forEach { choice ->
                        BookdockMenuItem(
                            text = stringResource(
                                if (choice == DirectorySortDirection.ASC) R.string.sort_asc else R.string.sort_desc,
                            ),
                            selected = dir == choice,
                            onClick = {
                                onSetSort(DirectorySortPreference(mode = pref.mode, dir = choice))
                                showMenu = false
                            },
                        )
                    }
                }
                if (canManage) {
                    BookdockMenuDivider()
                    BookdockMenuItem(
                        text = stringResource(R.string.directory_manual_sort),
                        onClick = {
                            showMenu = false
                            onOpenManagement(true)
                        },
                    )
                    BookdockMenuItem(
                        text = stringResource(R.string.directory_batch_manage),
                        onClick = {
                            showMenu = false
                            onOpenManagement(false)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ClassificationMenuItems(
    row: DirectoryRow,
    runAfterDismiss: (() -> Unit) -> Unit,
    onTogglePin: () -> Unit,
    onToggleHide: () -> Unit,
    onEdit: () -> Unit,
    onClear: () -> Unit,
) {
    BookdockMenuItem(
        text = stringResource(if (row.pinned) R.string.action_unpin else R.string.action_pin),
        onClick = { runAfterDismiss(onTogglePin) },
    )
    BookdockMenuItem(
        text = stringResource(if (row.hidden) R.string.action_unhide else R.string.action_hide),
        onClick = { runAfterDismiss(onToggleHide) },
    )
    BookdockMenuDivider()
    BookdockMenuItem(
        text = stringResource(
            if (row.kind == DirectoryKind.CATEGORY) R.string.directory_edit_category else R.string.action_rename,
        ),
        onClick = { runAfterDismiss(onEdit) },
    )
    BookdockMenuItem(
        text = stringResource(
            if (row.kind == DirectoryKind.CATEGORY) R.string.directory_clear_category else R.string.directory_clear_tag,
        ),
        destructive = true,
        onClick = { runAfterDismiss(onClear) },
    )
}

private fun directoryKindTitleRes(kind: DirectoryKind): Int = when (kind) {
    DirectoryKind.SHELF -> R.string.directory_kind_shelf
    DirectoryKind.CATEGORY -> R.string.directory_kind_category
    DirectoryKind.TAG -> R.string.directory_kind_tag
}

private class BoundsHolder(var rect: Rect = Rect.Zero)

private fun directorySortModeTitleRes(mode: DirectorySortMode): Int = when (mode) {
    DirectorySortMode.MANUAL -> R.string.directory_sort_manual
    DirectorySortMode.NAME -> R.string.directory_sort_name
    DirectorySortMode.BOOK_COUNT -> R.string.directory_sort_book_count
    DirectorySortMode.RECENTLY_ADDED -> R.string.directory_sort_added
    DirectorySortMode.RECENTLY_UPDATED -> R.string.directory_sort_updated
}
