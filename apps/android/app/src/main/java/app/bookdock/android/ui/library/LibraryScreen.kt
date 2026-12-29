package app.bookdock.android.ui.library

import android.net.Uri
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Velocity
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.DirectoryOrderGroup
import app.bookdock.android.model.DirectoryRow
import app.bookdock.android.model.DirectorySortPreference
import app.bookdock.android.model.GridColumnsMode
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.LibraryInvitePreview
import app.bookdock.android.model.LibrarySourceFilter
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.components.UploadActivityBanner
import app.bookdock.android.ui.components.bookdockFrostStyle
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

// Drag deltas must take effect before nested scroll reports them as consumed.
internal class HeaderOffset(initial: Float) {
    var value by mutableFloatStateOf(initial)
        private set
    private var animation: AnimationState<Float, *>? = null

    fun snapTo(target: Float) {
        animation = null
        value = target
    }

    suspend fun animateTo(target: Float) {
        val current = AnimationState(value)
        animation = current
        current.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow)) {
            if (animation === current) this@HeaderOffset.value = value else cancelAnimation()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    state: AppUiState,
    visibleBooks: List<LibraryBookItem>,
    active: Boolean,
    gridState: LazyGridState = rememberLazyGridState(),
    peekCover: (LibraryBookItem) -> ByteArray? = { null },
    loadCover: suspend (LibraryBookItem) -> ByteArray?,
    onImportUris: (List<Uri>) -> Unit,
    onSelectLibrary: (ServerLibrary?) -> Unit,
    onSetViewingTrash: (Boolean) -> Unit,
    onSetSearchQuery: (String) -> Unit,
    onSetAuthorFilter: (String?) -> Unit = {},
    onSetSeriesFilter: (String?) -> Unit = {},
    onSetFullLibrarySearch: (Boolean) -> Unit = {},
    onRecordLibrarySearch: () -> Unit = {},
    onClearLibrarySearchHistory: () -> Unit = {},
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
    onUploadDeviceBook: (String) -> Unit = {},
    onCancelUpload: (String) -> Unit = {},
    onConfirmPurgeDuplicate: (String) -> Unit = {},
    onDismissDuplicate: () -> Unit = {},
    onMoveBookToTrash: (LibraryBookItem, Boolean) -> Unit,
    onRestoreBookFromTrash: (LibraryBookItem) -> Unit,
    onPurgeBookFromTrash: (LibraryBookItem) -> Unit,
    onEmptyTrash: () -> Unit,
    onRefreshDirectory: () -> Unit = {},
    onSelectShelf: (String?) -> Unit = {},
    onSelectCategory: (List<String>?) -> Unit = {},
    onCategoryScope: (Boolean) -> Unit = {},
    onOrganizeDevice: (String, DirectoryKind) -> Unit = { _, _ -> },
    shelfMenu: ShelfMenu? = null,
    onSelectTag: (String?) -> Unit = {},
    onSetDirectoryModuleEnabled: (DirectoryKind, Boolean) -> Unit = { _, _ -> },
    onSetDirectorySort: (DirectoryKind, DirectorySortPreference) -> Unit = { _, _ -> },
    onRenamePersonalLibrary: suspend (String) -> String? = { null },
    onCreateShelf: suspend (String) -> String? = { null },
    onUpdateShelf: suspend (ServerShelf, String?, Boolean?, Boolean?) -> String? = { _, _, _, _ -> null },
    onDeleteShelf: suspend (ServerShelf) -> String? = { null },
    onApplyDirectoryChange: suspend (
        rows: List<DirectoryRow>,
        pinned: Boolean?,
        hidden: Boolean?,
        renameTo: String?,
        parentPath: List<String>?,
        updateParent: Boolean,
        clear: Boolean,
    ) -> String? = { _, _, _, _, _, _, _ -> null },
    onReorderDirectory: suspend (DirectoryKind, List<DirectoryOrderGroup>) -> String? = { _, _ -> null },
    onLoadDiscoverableLibraries: suspend () -> Result<List<ServerLibrary>> = { Result.success(emptyList()) },
    onPreviewLibraryInvite: suspend (String) -> Result<LibraryInvitePreview> = { Result.failure(IllegalStateException()) },
    onJoinLibraryByInvite: suspend (String, LibraryInvitePreview) -> Result<ServerLibrary> = { _, _ -> Result.failure(IllegalStateException()) },
    onJoinLibrary: suspend (ServerLibrary, String?) -> Result<ServerLibrary> = { _, _ -> Result.failure(IllegalStateException()) },
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val coroutineScope = rememberCoroutineScope()
    var showLibrarySheet by remember(state.directorySession, state.sourceFilter) { mutableStateOf(false) }
    var showFilterMenu by remember { mutableStateOf(false) }
    var searchFocused by remember { mutableStateOf(false) }
    var pendingTrashTarget by remember { mutableStateOf<LibraryBookItem?>(null) }
    var pendingUploadTarget by remember { mutableStateOf<LibraryBookItem.Device?>(null) }
    var selectedTrashBook by remember { mutableStateOf<LibraryBookItem?>(null) }
    var confirmingPurgeBook by remember { mutableStateOf<LibraryBookItem?>(null) }
    var confirmingEmptyTrash by remember { mutableStateOf(false) }

    val searchActive = !state.viewingTrash && (searchFocused || state.searchQuery.isNotEmpty())
    val maxTitleHeightPx = with(density) { 40.dp.toPx() }
    val maxSearchRevealPx = with(density) { 44.dp.toPx() }
    val titleCollapsePx = remember {
        val alreadyScrolled = gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0
        HeaderOffset(if (alreadyScrolled) maxTitleHeightPx else 0f)
    }
    val searchRevealPx = remember { HeaderOffset(0f) }

    val titleCollapseFraction = (titleCollapsePx.value / maxTitleHeightPx).coerceIn(0f, 1f)
    val largeTitleAlpha = (1f - titleCollapseFraction * 1.6f).coerceIn(0f, 1f)
    val centerTitleAlpha = ((titleCollapseFraction - 0.45f) / 0.55f).coerceIn(0f, 1f)

    LaunchedEffect(searchActive, state.viewingTrash) {
        if (state.viewingTrash) {
            searchRevealPx.snapTo(0f)
        } else if (searchActive) {
            searchRevealPx.animateTo(maxSearchRevealPx)
        }
    }

    val headerScopeKey = Triple(
        state.viewingTrash to state.activeLibrary?.id,
        state.selectedShelfId to state.selectedTagName,
        state.selectedCategoryPath to state.categoryDirectOnly,
    )
    var lastHeaderScopeKey by remember { mutableStateOf(headerScopeKey) }
    LaunchedEffect(headerScopeKey) {
        if (headerScopeKey != lastHeaderScopeKey) {
            lastHeaderScopeKey = headerScopeKey
            // Reset scroll to top so LazyVerticalGrid does not jump to the previously first keyed book.
            gridState.scrollToItem(0)
            titleCollapsePx.animateTo(0f)
        }
    }

    val headerNestedScrollConnection = remember(state.viewingTrash, searchActive, maxTitleHeightPx, maxSearchRevealPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0f) return Offset.Zero
                var remainingY = available.y
                var consumedY = 0f

                // 1. Collapse revealed search bar first.
                if (!state.viewingTrash && !searchActive && searchRevealPx.value > 0f) {
                    val delta = maxOf(remainingY, -searchRevealPx.value)
                    val target = (searchRevealPx.value + delta).coerceIn(0f, maxSearchRevealPx)
                    searchRevealPx.snapTo(target)
                    consumedY += delta
                    remainingY -= delta
                }

                // 2. Collapse large title into the centered top bar title next.
                if (remainingY < 0f && titleCollapsePx.value < maxTitleHeightPx) {
                    val delta = maxOf(remainingY, -(maxTitleHeightPx - titleCollapsePx.value))
                    val target = (titleCollapsePx.value - delta).coerceIn(0f, maxTitleHeightPx)
                    titleCollapsePx.snapTo(target)
                    consumedY += delta
                }

                return Offset(0f, consumedY)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (available.y <= 0f) return Offset.Zero
                var remainingY = available.y
                var consumedY = 0f

                // 1. Expand large title from the top bar first (including fling momentum back to top).
                if (titleCollapsePx.value > 0f) {
                    val delta = minOf(remainingY, titleCollapsePx.value)
                    val target = (titleCollapsePx.value - delta).coerceIn(0f, maxTitleHeightPx)
                    titleCollapsePx.snapTo(target)
                    consumedY += delta
                    remainingY -= delta
                }

                // 2. Pull down further with an active drag to reveal the search bar before PullToRefreshBox triggers.
                if (
                    source == NestedScrollSource.UserInput &&
                    !state.viewingTrash &&
                    !searchActive &&
                    remainingY > 0f &&
                    searchRevealPx.value < maxSearchRevealPx
                ) {
                    val delta = minOf(remainingY, maxSearchRevealPx - searchRevealPx.value)
                    val target = (searchRevealPx.value + delta).coerceIn(0f, maxSearchRevealPx)
                    searchRevealPx.snapTo(target)
                    consumedY += delta
                }

                return Offset(0f, consumedY)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!state.viewingTrash && !searchActive) {
                    val currentSearch = searchRevealPx.value
                    if (currentSearch > 0f && currentSearch < maxSearchRevealPx) {
                        val snapTarget = if (currentSearch >= maxSearchRevealPx * 0.45f) maxSearchRevealPx else 0f
                        searchRevealPx.animateTo(snapTarget)
                    }
                }
                val currentTitle = titleCollapsePx.value
                if (currentTitle > 0f && currentTitle < maxTitleHeightPx) {
                    val snapTarget = if (currentTitle >= maxTitleHeightPx * 0.45f) maxTitleHeightPx else 0f
                    titleCollapsePx.animateTo(snapTarget)
                }
                return Velocity.Zero
            }
        }
    }

    fun dismissSearch() {
        focusManager.clearFocus()
        keyboardController?.hide()
        onSetSearchQuery("")
        coroutineScope.launch {
            searchRevealPx.animateTo(0f)
        }
    }

    BackHandler(enabled = active && (state.viewingTrash || searchActive)) {
        if (searchActive) {
            dismissSearch()
        } else if (state.viewingTrash) {
            onSetViewingTrash(false)
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) onImportUris(uris)
    }

    val personalLibraryTitle = when {
        state.isConnected -> state.personalLibrary?.name?.takeIf { it.isNotBlank() }
        state.restoringPersonalLibraryName != null -> state.restoringPersonalLibraryName.takeIf { it.isNotBlank() }
        else -> state.devicePersonalLibraryName?.takeIf { it.isNotBlank() }
    } ?: stringResource(R.string.personal_library)
    val title = when {
        state.viewingTrash -> stringResource(R.string.recently_deleted)
        state.activeLibrary != null -> state.activeLibrary.name
        else -> personalLibraryTitle
    }
    val canOrganizePersonal = !state.viewingTrash && state.activeLibrary == null
    val topBarHazeState = rememberHazeState()
    val pullToRefreshState = rememberPullToRefreshState()
    val statusTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val contentUnderBar by remember(gridState) {
        derivedStateOf { gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0 }
    }
    val dividerAlpha by animateFloatAsState(
        targetValue = if (contentUnderBar && centerTitleAlpha > 0f) 1f else 0f,
        animationSpec = tween(150),
        label = "topBarDividerAlpha",
    )
    val showSourceChip = !state.viewingTrash && state.isConnected &&
        state.activeLibrary == null && state.sourceFilter != LibrarySourceFilter.ALL
    val hasDirectoryChip = state.selectedShelfId != null ||
        state.selectedCategoryPath != null ||
        state.selectedTagName != null
    val hasVisibleFilterChips = !state.viewingTrash && (
        state.activeLibrary != null || showSourceChip || state.authorFilter != null ||
            state.seriesFilter != null || hasDirectoryChip
    )
    val showTrashSummary = state.viewingTrash && visibleBooks.isNotEmpty()
    // Use the same offsets for the grid and header in this frame, without a measurement round trip.
    val largeTitleHeight = with(density) { (maxTitleHeightPx - titleCollapsePx.value).toDp() }
    val revealHeight = if (state.viewingTrash) 0.dp else with(density) { searchRevealPx.value.toDp() }
    val trashSummaryHeight = if (showTrashSummary) 28.dp else 0.dp
    val filterChipsHeight = if (hasVisibleFilterChips) 38.dp else 0.dp
    val headerHeightDp = statusTopPadding + 48.dp + largeTitleHeight + revealHeight +
        trashSummaryHeight + filterChipsHeight + (if (dividerAlpha > 0f) 0.5.dp else 0.dp)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        // Content fills behind the frosted header so scrolling book covers blur underneath (mirrors iOS).
        PullToRefreshBox(
            isRefreshing = if (state.viewingTrash) {
                state.loadingTrash && visibleBooks.isNotEmpty()
            } else {
                state.userRefreshing
            },
            onRefresh = onRefresh,
            state = pullToRefreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullToRefreshState,
                    isRefreshing = if (state.viewingTrash) {
                        state.loadingTrash && visibleBooks.isNotEmpty()
                    } else {
                        state.userRefreshing
                    },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = headerHeightDp),
                )
            },
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(topBarHazeState),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(headerNestedScrollConnection),
            ) {
                when {
                    !state.catalogInitialized ||
                        ((if (state.viewingTrash) state.loadingTrash else state.loadingCatalog || state.serverSearchLoading) && visibleBooks.isEmpty()) -> {
                        Box(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                            LibrarySkeletonGrid(
                                gridColumns = state.gridColumns,
                                coverDisplayMode = state.coverDisplayMode,
                            )
                        }
                    }
                    !state.viewingTrash && visibleBooks.isEmpty() && state.libraryLoadError != null -> {
                        Box(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                            LibraryErrorState(
                                message = state.libraryLoadError,
                                onRetry = onRefresh,
                            )
                        }
                    }
                    visibleBooks.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                            if (state.viewingTrash) {
                                TrashEmptyState()
                            } else {
                                val isFiltered = state.activeLibrary != null || hasDirectoryChip || state.hasActiveFilters
                                LibraryEmptyState(
                                    isFiltered = isFiltered,
                                    canImport = state.activeLibrary == null,
                                    onClearFilters = {
                                        if (state.activeLibrary != null) onSelectLibrary(null)
                                        dismissSearch()
                                        onResetFilters()
                                    },
                                    onImport = { openDocumentLauncher.launch(arrayOf("*/*")) },
                                )
                            }
                        }
                    }
                    else -> {
                        val columns = when (state.gridColumns) {
                            GridColumnsMode.AUTO -> GridCells.Adaptive(minSize = 112.dp)
                            GridColumnsMode.TWO -> GridCells.Fixed(2)
                            GridColumnsMode.THREE -> GridCells.Fixed(3)
                        }
                        val hSpacing = if (state.gridColumns == GridColumnsMode.THREE) 12.dp else 16.dp
                        val isThreeFour = state.coverDisplayMode == CoverDisplayMode.CROP_3X4
                        val vSpacing = if (state.gridColumns == GridColumnsMode.THREE) {
                            if (isThreeFour) 14.dp else 16.dp
                        } else {
                            if (isThreeFour) 18.dp else 20.dp
                        }
                        val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                        LazyVerticalGrid(
                            columns = columns,
                            state = gridState,
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = headerHeightDp + 8.dp,
                                bottom = 24.dp + 54.dp + navBottomPadding,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(hSpacing),
                            verticalArrangement = Arrangement.spacedBy(vSpacing),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(
                                items = visibleBooks,
                                key = { it.stableId },
                            ) { item ->
                                val activeUpload = (item as? LibraryBookItem.Device)?.let { state.activeUploadFor(it.book.id) }
                                BookGridCard(
                                    item = item,
                                    coverIdentity = item.coverIdentity(state.connectedAccount?.scopeKey),
                                    displayMode = state.coverDisplayMode,
                                    dense = state.gridColumns == GridColumnsMode.THREE,
                                    isHighlighted = state.highlightedBookId == item.stableId,
                                    isDownloading = item is LibraryBookItem.Server && item.book.id in state.downloadingBookIds,
                                    uploadProgress = activeUpload?.takeIf { it.isVisible }?.progress,
                                    isEffectivelyHidden = state.isBookEffectivelyHidden(item),
                                    isTrashMode = state.viewingTrash,
                                    canOrganize = canOrganizePersonal && (item.isDevice || (item as? LibraryBookItem.Server)?.book?.sharedLibraryId == null),
                                    canUploadToServer = canOrganizePersonal && state.allowsServerUpload && item is LibraryBookItem.Device,
                                    peekCover = peekCover,
                                    loadCover = loadCover,
                                    onOpen = {
                                        if (state.viewingTrash) selectedTrashBook = item
                                        else {
                                            onRecordLibrarySearch()
                                            onOpenBook(item)
                                        }
                                    },
                                    onOpenDetail = if (!state.viewingTrash) {
                                        {
                                            onRecordLibrarySearch()
                                            onOpenBookDetail(item)
                                        }
                                    } else null,
                                    onOrganize = if (canOrganizePersonal && item is LibraryBookItem.Device) {
                                        { kind -> onOrganizeDevice(item.book.id, kind) }
                                    } else null,
                                    shelfMenu = if (canOrganizePersonal) shelfMenu else null,
                                    onTogglePin = if (canOrganizePersonal) {
                                        { onToggleBookPinned(item) }
                                    } else null,
                                    onToggleHide = if (canOrganizePersonal) {
                                        { onToggleBookHidden(item) }
                                    } else null,
                                    onUploadToServer = if (canOrganizePersonal && state.allowsServerUpload && item is LibraryBookItem.Device && activeUpload == null) {
                                        { pendingUploadTarget = item }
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

        // Frosted top header floating above the scrolling grid: smoothly blends solid canvas into matching-hue frost.
        val restingAlpha = 1f
        val scrolledAlpha = if (colors.isDark) 0.78f else 0.82f
        val headerTintAlpha = restingAlpha - (restingAlpha - scrolledAlpha) * titleCollapseFraction
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .hazeEffect(
                    state = topBarHazeState,
                    style = bookdockFrostStyle(tintAlpha = headerTintAlpha),
                )
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            // Calm, editorial top bar + large title collapsing to centered title (mirrors iOS LibraryView).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 10.dp),
            ) {
                Box(modifier = Modifier.align(Alignment.CenterStart)) {
                    // Always expose the directory sheet trigger, even in Recently Deleted (mirrors iOS LibraryView).
                    BookdockIconButton(
                        icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                        contentDescription = stringResource(R.string.switch_library),
                        onClick = { showLibrarySheet = true },
                    )
                }

                Text(
                    text = title,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 96.dp)
                        .alpha(centerTitleAlpha),
                )

                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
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
                        Box {
                            BookdockIconButton(
                                icon = Icons.Outlined.Tune,
                                contentDescription = stringResource(R.string.filters_and_view),
                                onClick = { showFilterMenu = true },
                            )
                            if (state.hasActiveFilters) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 7.dp, end = 7.dp)
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(colors.ink),
                                )
                            }
                            LibraryFilterDropdown(
                                expanded = showFilterMenu,
                                onDismiss = { showFilterMenu = false },
                                showSourceFilter = state.isConnected && state.activeLibrary == null,
                                showHiddenOption = state.activeLibrary == null,
                                hasActiveFilters = state.hasActiveFilters,
                                sourceFilter = state.sourceFilter,
                                sortField = state.effectiveSortField,
                                sortOrder = state.effectiveSortOrder,
                                sharedLibrary = state.activeLibrary != null,
                                showsHiddenBooks = state.showsHiddenBooks,
                                gridColumns = state.gridColumns,
                                coverDisplayMode = state.coverDisplayMode,
                                onSetSourceFilter = onSetSourceFilter,
                                onSelectSort = onSelectSort,
                                onSetShowsHiddenBooks = onSetShowsHiddenBooks,
                                onResetFilters = {
                                    dismissSearch()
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

            if (dividerAlpha > 0f) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = colors.hairline.copy(alpha = colors.hairline.alpha * dividerAlpha),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(largeTitleHeight)
                    .clipToBounds(),
                contentAlignment = Alignment.BottomStart,
            ) {
                Text(
                    text = title,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
                        .alpha(largeTitleAlpha),
                )
            }

            if (!state.viewingTrash) {
                val revealFraction = (searchRevealPx.value / maxSearchRevealPx).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(revealHeight)
                        .clipToBounds()
                        .alpha(revealFraction),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = colors.surfaceMuted,
                            border = BorderStroke(0.5.dp, colors.cardBorder),
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp),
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
                                    contentDescription = stringResource(R.string.search_books),
                                    tint = colors.inkTertiary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                    if (state.searchQuery.isEmpty()) {
                                        Text(
                                            text = stringResource(if (state.fullLibrarySearch) R.string.search_books_full else R.string.search_books_basic),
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
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = {
                                            onRecordLibrarySearch()
                                            keyboardController?.hide()
                                        }),
                                        textStyle = TextStyle(
                                            color = colors.ink,
                                            fontSize = 14.sp,
                                        ),
                                        cursorBrush = SolidColor(colors.ink),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onFocusChanged { searchFocused = it.isFocused },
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
                        AnimatedVisibility(visible = searchActive) {
                            Text(
                                text = stringResource(R.string.action_cancel),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { dismissSearch() }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = searchActive) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = !state.fullLibrarySearch,
                            onClick = { onSetFullLibrarySearch(false) },
                            label = { Text(stringResource(R.string.search_scope_basic)) },
                        )
                        FilterChip(
                            selected = state.fullLibrarySearch,
                            onClick = { onSetFullLibrarySearch(true) },
                            label = { Text(stringResource(R.string.search_scope_full)) },
                        )
                    }
                    if (state.searchQuery.isBlank() && state.librarySearchHistory.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            state.librarySearchHistory.forEach { query ->
                                Surface(
                                    shape = CircleShape,
                                    color = colors.surfaceMuted,
                                    border = BorderStroke(0.5.dp, colors.cardBorder),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) { onSetSearchQuery(query) },
                                ) {
                                    Text(
                                        text = query,
                                        fontSize = 12.5.sp,
                                        color = colors.ink,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                            TextButton(onClick = onClearLibrarySearchHistory) {
                                Text(
                                    text = stringResource(R.string.clear_search_history),
                                    fontSize = 12.5.sp,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                    }
                }
            }

            // Trash summary line (mirrors iOS LibraryView activeFilterChips; accounted for in headerHeightDp).
            if (showTrashSummary) {
                val totalBytes = visibleBooks.sumOf { it.fileSize }
                val summaryParts = buildList {
                    add(stringResource(R.string.library_book_count_fmt, visibleBooks.size))
                    if (totalBytes > 0L) add(Formatter.formatShortFileSize(context, totalBytes))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = summaryParts.joinToString(" · "),
                        fontSize = 12.5.sp,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Active filter chips matching iOS LibraryView.filterChips (accounted for in headerHeightDp).
            if (hasVisibleFilterChips) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.activeLibrary?.let { lib ->
                        LibraryFilterChip(
                            label = lib.name,
                            leadingIcon = Icons.Outlined.PeopleOutline,
                            onClear = { onSelectLibrary(null) },
                        )
                    }
                    state.selectedShelfId?.let { shelfId ->
                        val shelfName = state.directory().shelves.firstOrNull { it.id == shelfId }?.name ?: shelfId
                        LibraryFilterChip(
                            label = shelfName,
                            leadingIcon = Icons.AutoMirrored.Outlined.ViewList,
                            onClear = { onSelectShelf(null) },
                        )
                    }
                    state.selectedCategoryPath?.let { path ->
                        val catLabel = if (path.isEmpty()) stringResource(R.string.directory_uncategorized) else path.joinToString(" / ")
                        LibraryFilterChip(
                            label = catLabel,
                            leadingIcon = Icons.Outlined.Folder,
                            onClear = { onSelectCategory(null) },
                        )
                        if (state.activeLibrary != null && path.size == 1 &&
                            state.directory().categories.any { it.path.dropLast(1) == path }
                        ) {
                            var expanded by remember { mutableStateOf(false) }
                            Box {
                                Text(
                                    stringResource(if (state.categoryDirectOnly) R.string.directory_direct else R.string.directory_subtree),
                                    modifier = Modifier.clickable { expanded = true }.padding(6.dp),
                                    fontSize = 13.sp, color = colors.ink,
                                )
                                BookdockPopupMenu(expanded, { expanded = false }) {
                                    for (direct in listOf(false, true)) {
                                        BookdockMenuItem(
                                            text = stringResource(if (direct) R.string.directory_direct else R.string.directory_subtree),
                                            selected = state.categoryDirectOnly == direct,
                                            onClick = { expanded = false; onCategoryScope(direct) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    state.selectedTagName?.let { tagName ->
                        LibraryFilterChip(
                            label = tagName,
                            leadingIcon = Icons.Outlined.Sell,
                            onClear = { onSelectTag(null) },
                        )
                    }
                    state.authorFilter?.let {
                        LibraryFilterChip(
                            label = it,
                            leadingIcon = Icons.Outlined.PersonOutline,
                            onClear = { onSetAuthorFilter(null) },
                        )
                    }
                    state.seriesFilter?.let {
                        LibraryFilterChip(
                            label = it,
                            leadingIcon = Icons.AutoMirrored.Outlined.LibraryBooks,
                            onClear = { onSetSeriesFilter(null) },
                        )
                    }
                    if (showSourceChip) {
                        val label = when (state.sourceFilter) {
                            LibrarySourceFilter.ALL -> stringResource(R.string.source_all)
                            LibrarySourceFilter.DEVICE -> stringResource(R.string.source_device)
                            LibrarySourceFilter.SERVER -> stringResource(R.string.source_server)
                            LibrarySourceFilter.DOWNLOADED -> stringResource(R.string.source_downloaded)
                        }
                        LibraryFilterChip(
                            label = label,
                            leadingIcon = Icons.Outlined.Storage,
                            onClear = { onSetSourceFilter(LibrarySourceFilter.ALL) },
                        )
                    }
                }
            }
        }

        val visibleUploads = state.activeUploads.values.filter { it.isVisible }
        UploadActivityBanner(
            uploads = visibleUploads,
            onCancel = onCancelUpload,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = headerHeightDp + 4.dp),
        )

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
        val personalBookCount = if (state.activeLibrary == null) {
            state.deviceBooks.size + state.serverBooks.count { it.sharedLibraryId == null }
        } else {
            state.personalLibrary?.workCount ?: state.deviceBooks.size
        }
        LibraryDirectorySheet(
            state = state,
            personalLibraryTitle = personalLibraryTitle,
            personalBookCount = personalBookCount,
            onDismiss = { showLibrarySheet = false },
            onRefreshDirectory = onRefreshDirectory,
            onSelectLibrary = onSelectLibrary,
            onSetViewingTrash = onSetViewingTrash,
            onSelectShelf = onSelectShelf,
            onSelectCategory = onSelectCategory,
            onSelectTag = onSelectTag,
            onSetModuleEnabled = onSetDirectoryModuleEnabled,
            onSetDirectorySort = onSetDirectorySort,
            onRenamePersonalLibrary = onRenamePersonalLibrary,
            onCreateShelf = onCreateShelf,
            onUpdateShelf = onUpdateShelf,
            onDeleteShelf = onDeleteShelf,
            onApplyDirectoryChange = onApplyDirectoryChange,
            onReorderDirectory = onReorderDirectory,
            onLoadDiscoverableLibraries = onLoadDiscoverableLibraries,
            onPreviewLibraryInvite = onPreviewLibraryInvite,
            onJoinLibraryByInvite = onJoinLibraryByInvite,
            onJoinLibrary = onJoinLibrary,
        )
    }

    val uploadTarget = pendingUploadTarget
    if (uploadTarget != null) {
        BookdockDialog(
            onDismissRequest = { pendingUploadTarget = null },
            title = stringResource(R.string.upload_book_confirm_title_fmt, uploadTarget.title),
            message = stringResource(R.string.upload_book_confirm_message),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.upload_book_confirm_action),
                emphasized = true,
                onClick = {
                    pendingUploadTarget = null
                    onUploadDeviceBook(uploadTarget.book.id)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { pendingUploadTarget = null },
            )
        }
    }

    val duplicatePrompt = state.duplicateUploadPrompt?.takeIf { state.detailBookId == null }
    if (duplicatePrompt != null) {
        BookdockDialog(
            onDismissRequest = onDismissDuplicate,
            title = stringResource(R.string.upload_book_duplicate_title_fmt, duplicatePrompt.title),
            message = stringResource(R.string.upload_book_duplicate_message),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.upload_book_duplicate_delete),
                destructive = true,
                onClick = { onConfirmPurgeDuplicate(duplicatePrompt.deviceBookId) },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = onDismissDuplicate,
            )
        }
    }

    val trashTarget = pendingTrashTarget
    if (trashTarget != null) {
        val isCollectedShared = trashTarget is LibraryBookItem.Server &&
            trashTarget.book.sharedLibraryId == null && trashTarget.book.kind == "shared"
        BookdockDialog(
            onDismissRequest = { pendingTrashTarget = null },
            title = stringResource(
                if (isCollectedShared) R.string.delete_collected_title_fmt else R.string.move_to_trash_title_fmt,
                trashTarget.title,
            ),
            message = stringResource(
                if (isCollectedShared) R.string.delete_collected_message else R.string.move_to_trash_message,
            ),
        ) {
            BookdockDialogAction(
                text = stringResource(
                    if (isCollectedShared) R.string.delete_collected_keep_data else R.string.move_to_trash_keep_data,
                ),
                emphasized = !isCollectedShared,
                destructive = isCollectedShared,
                onClick = {
                    pendingTrashTarget = null
                    onMoveBookToTrash(trashTarget, false)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(
                    if (isCollectedShared) R.string.delete_collected_clear_data else R.string.move_to_trash_clear_data,
                ),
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
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector,
    onClear: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Surface(
        shape = CircleShape,
        color = colors.ink.copy(alpha = 0.08f),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClear),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = colors.ink,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = Icons.Filled.Cancel,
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
    trailingCount: Int? = null,
    selected: Boolean,
    leadingIcon: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            leadingIcon()
        }
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailingCount != null) {
            Text(
                text = trailingCount.toString(),
                fontSize = 12.5.sp,
                color = colors.inkSecondary,
                style = TextStyle(fontFeatureSettings = "tnum"),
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

private enum class FilterSubmenu { ROOT, SORT, SOURCE, DISPLAY }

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
    sharedLibrary: Boolean,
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
    var submenu by remember { mutableStateOf(FilterSubmenu.ROOT) }
    LaunchedEffect(expanded) {
        if (!expanded) submenu = FilterSubmenu.ROOT
    }

    BookdockPopupMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
    ) {
        AnimatedContent(
            targetState = submenu,
            transitionSpec = {
                val forward = targetState != FilterSubmenu.ROOT
                val enter = slideInHorizontally(tween(180)) { if (forward) it / 4 else -it / 4 } + fadeIn(tween(160))
                val exit = slideOutHorizontally(tween(160)) { if (forward) -it / 5 else it / 5 } + fadeOut(tween(120))
                (enter togetherWith exit).using(SizeTransform(clip = true))
            },
            label = "libraryFilterSubmenu",
        ) { activeMenu ->
            Column {
                when (activeMenu) {
            FilterSubmenu.ROOT -> {
                FilterSubmenuTrigger(
                    title = stringResource(R.string.display_options),
                    onClick = { submenu = FilterSubmenu.DISPLAY },
                )
                FilterSubmenuTrigger(
                    title = stringResource(R.string.sort_by),
                    onClick = { submenu = FilterSubmenu.SORT },
                )
                if (showSourceFilter) {
                    FilterSubmenuTrigger(
                        title = stringResource(R.string.source_filter),
                        onClick = { submenu = FilterSubmenu.SOURCE },
                    )
                }
                if (showHiddenOption) {
                    BookdockMenuDivider()
                    BookdockMenuItem(
                        text = stringResource(R.string.show_hidden_books),
                        trailingIcon = {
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

            FilterSubmenu.SORT -> {
                FilterSubmenuHeader(
                    title = stringResource(R.string.sort_by),
                    onBack = { submenu = FilterSubmenu.ROOT },
                )
                BookdockMenuDivider()
                for (field in BookSortField.entries.filter { !sharedLibrary || it.availableInSharedLibrary }) {
                    val label = when (field) {
                        BookSortField.LAST_READ -> stringResource(R.string.sort_last_read)
                        BookSortField.TITLE -> stringResource(R.string.sort_title)
                        BookSortField.AUTHOR -> stringResource(R.string.sort_author)
                        BookSortField.CREATED_AT -> stringResource(R.string.sort_created_at)
                        BookSortField.PROGRESS -> stringResource(R.string.sort_reading_progress)
                        BookSortField.SIZE -> stringResource(R.string.sort_file_size)
                    }
                    val isSelected = sortField == field
                    BookdockMenuItem(
                        text = label,
                        trailingIcon = if (isSelected) {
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
            }

            FilterSubmenu.SOURCE -> {
                FilterSubmenuHeader(
                    title = stringResource(R.string.source_filter),
                    onBack = { submenu = FilterSubmenu.ROOT },
                )
                BookdockMenuDivider()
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

            FilterSubmenu.DISPLAY -> {
                FilterSubmenuHeader(
                    title = stringResource(R.string.display_options),
                    onBack = { submenu = FilterSubmenu.ROOT },
                )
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
            }
                }
            }
        }
    }
}

@Composable
private fun FilterSubmenuTrigger(
    title: String,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            fontSize = 14.5.sp,
            color = colors.ink,
        )
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.inkTertiary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun FilterSubmenuHeader(
    title: String,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 38.dp)
            .clickable(role = Role.Button, onClick = onBack)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
            contentDescription = stringResource(R.string.action_back),
            tint = colors.inkSecondary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = title,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkSecondary,
        )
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
