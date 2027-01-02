@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.bookdock.android.ui.library

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

import android.os.SystemClock

import app.bookdock.android.ui.components.BookdockSkeleton
import app.bookdock.android.ui.components.SkeletonLayout
import app.bookdock.android.ui.components.BookdockDelayedLoading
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
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableLongStateOf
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
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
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
import app.bookdock.android.model.BatchOperationResult
import app.bookdock.android.model.BookExportProgress
import app.bookdock.android.model.BookExportTarget
import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.CoverLoad
import app.bookdock.android.model.CoverPeek
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.DirectoryOrderGroup
import app.bookdock.android.model.DirectoryRow
import app.bookdock.android.model.DirectorySortPreference
import app.bookdock.android.model.GridColumnsMode
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.LibraryInvitePreview
import app.bookdock.android.model.LibraryListDensity
import app.bookdock.android.model.LibrarySourceFilter
import app.bookdock.android.model.LibraryViewMode
import app.bookdock.android.model.ReaderReadStatus
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.components.UploadActivityBanner
import app.bookdock.android.ui.components.bookdockFrostStyle
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGlassSurface
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuGroupDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockMenuSection
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.components.BookdockCollapsingTopBar
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.MIN_REFRESH_INDICATOR_MS
import app.bookdock.android.ui.TabReselectionEffect
import app.bookdock.android.ui.components.HeaderOffset
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    modifier: Modifier = Modifier,
    reselection: Flow<Unit>? = null,
    state: AppUiState,
    visibleBooks: List<LibraryBookItem>,
    active: Boolean,
    gridState: LazyGridState = rememberLazyGridState(),
    peekCover: CoverPeek = { _, _ -> null },
    loadCover: CoverLoad,
    loadCoverBridge: CoverLoad = { _, _ -> null },
    onImportUris: (List<Uri>) -> Unit,
    onUploadUris: (List<Uri>, String) -> Unit = { _, _ -> },
    onAnswerUpload: (Boolean) -> Unit = {},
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
    onSetLibraryViewMode: (LibraryViewMode) -> Unit = {},
    onSetLibraryListDensity: (LibraryListDensity) -> Unit = {},
    onSetGalleryMotionEnabled: (Boolean) -> Unit = {},
    onSetFormatFilter: (String?) -> Unit = {},
    onSetReadStatusFilter: (String?) -> Unit = {},
    galleryDetail: suspend (LibraryBookItem) -> app.bookdock.android.model.BookArchiveDetail? = { null },
    onOpenBookArchive: (LibraryBookItem) -> Unit = {},
    onBatchOrganize: suspend (
        items: List<LibraryBookItem>,
        shelfChanged: Boolean,
        shelfId: String?,
        categoryChanged: Boolean,
        categoryPath: List<String>?,
        addTags: List<String>,
        removeTags: List<String>,
    ) -> BatchOperationResult = { _, _, _, _, _, _, _ -> BatchOperationResult() },
    onBatchPin: suspend (List<LibraryBookItem>, Boolean) -> BatchOperationResult = { _, _ -> BatchOperationResult() },
    onBatchHide: suspend (List<LibraryBookItem>, Boolean) -> BatchOperationResult = { _, _ -> BatchOperationResult() },
    onBatchReadStatus: suspend (List<LibraryBookItem>, ReaderReadStatus) -> BatchOperationResult = { _, _ -> BatchOperationResult() },
    onBatchTrash: suspend (List<LibraryBookItem>, Boolean) -> BatchOperationResult = { _, _ -> BatchOperationResult() },
    onBatchRestore: suspend (List<LibraryBookItem>) -> BatchOperationResult = { BatchOperationResult() },
    onBatchPurge: suspend (List<LibraryBookItem>) -> BatchOperationResult = { BatchOperationResult() },
    exportPreferences: app.bookdock.android.data.device.DevicePreferences? = null,
    onExportBook: suspend (BookExportTarget, String, Boolean, (BookExportProgress) -> Unit) -> Result<Pair<java.io.File, String>> = { _, _, _, _ -> Result.failure(IllegalStateException()) },
    onShowToast: (String) -> Unit = {},
    onSelectingChanged: (Boolean) -> Unit = {},
    onRefresh: () -> Unit,
    onOpenBook: (LibraryBookItem) -> Unit,
    onOpenBookDetail: (LibraryBookItem) -> Unit,
    onOpenLibraryActivity: () -> Unit = {},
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
    val selectionScope = listOf(state.directorySession, state.connectedAccount?.scopeKey, state.activeLibrary?.id, state.viewingTrash)
    val latestScope by androidx.compose.runtime.rememberUpdatedState(selectionScope)
    var selectingBooks by remember(selectionScope) { mutableStateOf(false) }
    var selectedBookIds by remember(selectionScope) { mutableStateOf<Set<String>>(emptySet()) }
    var batchMutating by remember(selectionScope) { mutableStateOf(false) }
    var showBatchOrganize by remember(selectionScope) { mutableStateOf(false) }
    var showBatchExport by remember(selectionScope) { mutableStateOf(false) }
    var confirmingBatchDelete by remember(selectionScope) { mutableStateOf(false) }
    var confirmingBatchPurge by remember(selectionScope) { mutableStateOf(false) }
    var showBatchMoreMenu by remember(selectionScope) { mutableStateOf(false) }

    LaunchedEffect(
        state.activeLibrary?.id,
        state.viewingTrash,
        state.connectedAccount?.scopeKey,
        state.selectedShelfId,
        state.selectedCategoryPath,
        state.selectedTagName,
        state.sourceFilter,
        state.formatFilter,
        state.readStatusFilter,
    ) {
        selectingBooks = false
        selectedBookIds = emptySet()
    }

    val selectedBooks = remember(visibleBooks, selectedBookIds) {
        if (selectedBookIds.isEmpty()) emptyList()
        else visibleBooks.filter { it.stableId in selectedBookIds }
    }
    val effectiveViewMode = if (state.libraryViewMode == LibraryViewMode.GALLERY && (state.viewingTrash || selectingBooks)) {
        LibraryViewMode.GRID
    } else state.libraryViewMode
    val canSelectBooks = state.activeLibrary == null && visibleBooks.isNotEmpty()
    val batchDoneFmt = stringResource(R.string.batch_done_fmt)
    val batchPartialFmt = stringResource(R.string.batch_partial_fmt)

    fun toggleSelection(item: LibraryBookItem) {
        if (batchMutating) return
        selectedBookIds = if (item.stableId in selectedBookIds) selectedBookIds - item.stableId
        else selectedBookIds + item.stableId
    }

    fun finishBatch(result: BatchOperationResult) {
        if (selectionScope != latestScope) return
        batchMutating = false
        if (result.failedIds.isEmpty()) {
            selectingBooks = false
            selectedBookIds = emptySet()
            if (result.succeededIds.isNotEmpty()) {
                onShowToast(String.format(batchDoneFmt, result.succeededIds.size))
            }
        } else {
            selectedBookIds = result.failedIds.toSet()
            val msg = String.format(batchPartialFmt, result.succeededIds.size, result.failedIds.size)
            onShowToast(result.errorMessage?.takeIf { it.isNotBlank() }?.let { "$msg $it" } ?: msg)
        }
    }

    LaunchedEffect(selectingBooks) {
        onSelectingChanged(selectingBooks)
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { onSelectingChanged(false) }
    }

    val listState = rememberLazyListState()
    val searchActive = !state.viewingTrash && (searchFocused || state.searchQuery.isNotEmpty())
    val maxTitleHeightPx = with(density) { 40.dp.toPx() }
    val maxSearchRevealPx = with(density) { 44.dp.toPx() }
    val titleCollapsePx = remember {
        val alreadyScrolled = gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0
        HeaderOffset(if (alreadyScrolled) maxTitleHeightPx else 0f)
    }
    val searchRevealPx = remember { HeaderOffset(0f) }
    var pulling by remember { mutableStateOf(false) }
    var pullStartedAt by remember { mutableLongStateOf(0L) }
    val refreshLoading = if (state.viewingTrash) state.loadingTrash else state.userRefreshing
    LaunchedEffect(pulling, refreshLoading) {
        if (pulling && !refreshLoading) {
            val remaining = MIN_REFRESH_INDICATOR_MS - (SystemClock.elapsedRealtime() - pullStartedAt)
            if (remaining > 0L) delay(remaining)
            pulling = false
        }
    }
    TabReselectionEffect(reselection) {
        val list = effectiveViewMode == LibraryViewMode.LIST
        val scroll: androidx.compose.foundation.gestures.ScrollableState = if (list) listState else gridState
        val hasRows = visibleBooks.isNotEmpty() && effectiveViewMode != LibraryViewMode.GALLERY
        val loading = if (state.viewingTrash) state.loadingTrash else state.loadingCatalog
        if ((hasRows && scroll.canScrollBackward) || titleCollapsePx.value > 0f) {
            launch { titleCollapsePx.animateTo(0f) }
            if (hasRows) {
                if (list) listState.animateScrollToItem(0) else gridState.animateScrollToItem(0)
            }
        } else if (state.catalogInitialized && !state.userRefreshing && !pulling &&
            !loading &&
            (!hasRows || !scroll.isScrollInProgress)
        ) {
            pullStartedAt = SystemClock.elapsedRealtime()
            pulling = true
            onRefresh()
        }
    }

    val titleCollapseFraction = (titleCollapsePx.value / maxTitleHeightPx).coerceIn(0f, 1f)
    val centerTitleAlpha = ((titleCollapseFraction - 0.45f) / 0.55f).coerceIn(0f, 1f)

    LaunchedEffect(searchActive, state.viewingTrash) {
        if (state.viewingTrash) {
            searchRevealPx.snapTo(0f)
        } else if (searchActive) {
            searchRevealPx.animateTo(maxSearchRevealPx)
        }
    }

    val headerScopeKey = listOf(
        effectiveViewMode.name,
        state.gridColumns.name,
        state.libraryListDensity.name,
        state.coverDisplayMode.name,
        state.viewingTrash.toString(),
        state.activeLibrary?.id.orEmpty(),
        state.selectedShelfId.orEmpty(),
        state.selectedTagName.orEmpty(),
        state.selectedCategoryPath?.joinToString("/").orEmpty(),
        state.categoryDirectOnly.toString(),
        state.sourceFilter.name,
        state.formatFilter.orEmpty(),
        state.readStatusFilter.orEmpty(),
        state.authorFilter.orEmpty(),
        state.seriesFilter.orEmpty(),
        state.effectiveSortField.name,
        state.effectiveSortOrder.name,
        state.showsHiddenBooks.toString(),
    )
    var lastHeaderScopeKey by remember { mutableStateOf(headerScopeKey) }
    LaunchedEffect(headerScopeKey, effectiveViewMode) {
        if (effectiveViewMode == LibraryViewMode.GALLERY) {
            titleCollapsePx.snapTo(0f)
            if (!searchActive) searchRevealPx.snapTo(0f)
        }
        if (headerScopeKey != lastHeaderScopeKey) {
            lastHeaderScopeKey = headerScopeKey
            // Reset scroll position and header collapse whenever view mode, display options,
            // sort order, or filters change so layout never stays stuck mid-scroll.
            gridState.scrollToItem(0)
            listState.scrollToItem(0)
            titleCollapsePx.snapTo(0f)
            if (!searchActive) searchRevealPx.snapTo(0f)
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

    val fixedServer = when (state.sourceFilter) {
        LibrarySourceFilter.SERVER -> true
        LibrarySourceFilter.DEVICE -> false
        else -> null
    }
    val canImport = state.activeLibrary == null && (fixedServer != true || state.allowsServerUpload)
    val defaultServer = state.allowsServerUpload && state.defaultImportDestination == app.bookdock.android.model.BookImportDestination.SERVER
    var showImportMenu by remember(selectionScope, fixedServer) { mutableStateOf(false) }
    var importScope by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val destination = importScope
        importScope = null
        if (uris.isNotEmpty() && destination != null) {
            if (destination == "device") onImportUris(uris) else onUploadUris(uris, destination)
        }
    }

    fun pickBooks(server: Boolean) {
        showImportMenu = false
        if (state.importingDeviceBook) return
        importScope = if (server) state.connectedAccount?.scopeKey ?: return else "device"
        openDocumentLauncher.launch(arrayOf("*/*"))
    }

    state.correspondingTitle?.let { title ->
        BookdockDialog(
            onDismissRequest = { onAnswerUpload(false) },
            title = stringResource(R.string.upload_corresponding),
            message = title,
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { onAnswerUpload(false) },
                trailingText = stringResource(R.string.upload_anyway),
                onTrailingClick = { onAnswerUpload(true) },
            )
        }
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
    val statusTopPadding = app.bookdock.android.ui.stableStatusTopPadding()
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
    val gallery = effectiveViewMode == LibraryViewMode.GALLERY
    val largeTitleHeight = if (gallery) 0.dp else with(density) { (maxTitleHeightPx - titleCollapsePx.value).toDp() }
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
        val libraryRefreshing = pulling || if (state.viewingTrash) {
            state.loadingTrash && visibleBooks.isNotEmpty()
        } else {
            state.userRefreshing
        }
        PullToRefreshBox(
            isRefreshing = libraryRefreshing,
            onRefresh = {
                pullStartedAt = SystemClock.elapsedRealtime()
                pulling = true
                onRefresh()
            },
            state = pullToRefreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullToRefreshState,
                    isRefreshing = libraryRefreshing,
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
                    state.awaitingLibraryContent(visibleBooks.isNotEmpty()) -> {
                        if (effectiveViewMode == LibraryViewMode.GALLERY) {
                            val navBottomPadding = WindowInsets.navigationBarsIgnoringVisibility
                                .asPaddingValues()
                                .calculateBottomPadding()
                            BookdockDelayedLoading {
                                LibraryGallerySkeleton(
                                    topContentPadding = headerHeightDp,
                                    bottomContentPadding = 54.dp + navBottomPadding,
                                )
                            }
                        } else {
                            Box(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                                when (effectiveViewMode) {
                                    LibraryViewMode.LIST -> BookdockSkeleton(SkeletonLayout.BOOKS)
                                    else -> BookdockDelayedLoading {
                                        LibrarySkeletonGrid(
                                            gridColumns = state.gridColumns,
                                            coverDisplayMode = state.coverDisplayMode,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    state.viewingTrash && visibleBooks.isEmpty() && state.trashError != null -> {
                        Box(Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                            LibraryErrorState(message = state.trashError, onRetry = onRefresh)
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
                                val isFiltered = state.hasActiveFilters
                                LibraryEmptyState(
                                    isFiltered = isFiltered,
                                    searching = state.searchQuery.isNotBlank(),
                                    scoped = state.activeLibrary != null || hasDirectoryChip,
                                    canImport = canImport,
                                    onClearFilters = {
                                        dismissSearch()
                                        onResetFilters()
                                    },
                                    onImport = { pickBooks(fixedServer ?: defaultServer) },
                                )
                            }
                        }
                    }
                    effectiveViewMode == LibraryViewMode.GALLERY -> {
                        val navBottomPadding = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()
                        androidx.compose.runtime.key(state.connectedAccount?.scopeKey, state.activeLibrary?.id) {
                            LibraryGalleryView(
                                books = visibleBooks,
                                accountScopeKey = state.connectedAccount?.scopeKey,
                                displayMode = state.coverDisplayMode,
                                motionEnabled = state.galleryMotionEnabled,
                                downloadingBookIds = state.downloadingBookIds,
                                topContentPadding = headerHeightDp,
                                bottomContentPadding = 54.dp + navBottomPadding,
                                filterChips = null,
                                peekCover = peekCover,
                                loadCover = loadCover,
                                loadCoverBridge = loadCoverBridge,
                                onOpenBook = { item ->
                                    onRecordLibrarySearch()
                                    onOpenBook(item)
                                },
                                onOpenDetail = { item ->
                                    onRecordLibrarySearch()
                                    onOpenBookDetail(item)
                                },
                                galleryDetail = galleryDetail,
                                onOpenArchive = onOpenBookArchive,
                                onOrganize = if (canOrganizePersonal) { item, kind ->
                                    if (item is LibraryBookItem.Device) onOrganizeDevice(item.book.id, kind)
                                } else null,
                                shelfMenu = if (canOrganizePersonal) shelfMenu else null,
                                onTogglePin = if (canOrganizePersonal) onToggleBookPinned else null,
                                onToggleHide = if (canOrganizePersonal) onToggleBookHidden else null,
                                onMoveToTrash = if (canOrganizePersonal) ({ item -> pendingTrashTarget = item }) else null,
                                onDownload = { item -> if (item is LibraryBookItem.Server) onDownloadBook(item) },
                                onRemoveDownload = { item -> if (item is LibraryBookItem.Server) onRemoveDownload(item) },
                                onUploadToServer = if (canOrganizePersonal && state.allowsServerUpload) { item ->
                                    if (item is LibraryBookItem.Device) pendingUploadTarget = item
                                } else null,
                                canUploadToServer = canOrganizePersonal && state.allowsServerUpload,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    effectiveViewMode == LibraryViewMode.LIST -> {
                        val isEditorial = state.libraryListDensity == LibraryListDensity.EDITORIAL && !state.viewingTrash
                        val navBottomPadding = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()
                        LazyColumn(
                            state = listState,
                            horizontalAlignment = Alignment.CenterHorizontally,
                            contentPadding = PaddingValues(
                                start = if (isEditorial) 16.dp else 4.dp,
                                end = if (isEditorial) 16.dp else 4.dp,
                                top = headerHeightDp + 6.dp,
                                bottom = 24.dp + (if (selectingBooks) 72.dp else 54.dp) + navBottomPadding,
                            ),
                            verticalArrangement = Arrangement.spacedBy(if (isEditorial) 10.dp else 0.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            lazyItems(
                                items = visibleBooks,
                                key = { it.stableId },
                            ) { item ->
                                val activeUpload = (item as? LibraryBookItem.Device)?.let { state.activeUploadFor(it.book.id) }
                                Column(modifier = Modifier.fillMaxWidth().widthIn(max = 780.dp)) {
                                BookListRow(
                                    item = item,
                                    coverIdentity = item.coverIdentity(state.connectedAccount?.scopeKey),
                                    density = state.libraryListDensity,
                                    displayMode = state.coverDisplayMode,
                                    isTrash = state.viewingTrash,
                                    isConnected = state.isConnected,
                                    isSelecting = selectingBooks,
                                    isSelected = item.stableId in selectedBookIds,
                                    isHighlighted = state.highlightedBookId == item.stableId,
                                    isDownloading = item is LibraryBookItem.Server && item.book.id in state.downloadingBookIds,
                                    uploadProgress = activeUpload?.takeIf { it.isVisible }?.progress,
                                    isHiddenEffective = state.isBookEffectivelyHidden(item),
                                    canOrganize = canOrganizePersonal && (item.isDevice || (item as? LibraryBookItem.Server)?.book?.sharedLibraryId == null),
                                    canUploadToServer = canOrganizePersonal && state.allowsServerUpload && item is LibraryBookItem.Device && activeUpload == null,
                                    peekCover = peekCover,
                                    loadCover = loadCover,
                                    onOpen = {
                                        if (state.viewingTrash) selectedTrashBook = item
                                        else {
                                            onRecordLibrarySearch()
                                            onOpenBook(item)
                                        }
                                    },
                                    onOpenDetail = {
                                        onRecordLibrarySearch()
                                        onOpenBookDetail(item)
                                    },
                                    onToggleSelect = { toggleSelection(item) },
                                    onOrganize = if (canOrganizePersonal && item is LibraryBookItem.Device) {
                                        { kind -> onOrganizeDevice(item.book.id, kind) }
                                    } else null,
                                    shelfMenu = if (canOrganizePersonal) shelfMenu else null,
                                    onTogglePin = if (canOrganizePersonal) ({ onToggleBookPinned(item) }) else null,
                                    onToggleHide = if (canOrganizePersonal) ({ onToggleBookHidden(item) }) else null,
                                    onMoveToTrash = if (canOrganizePersonal && !state.viewingTrash) ({ pendingTrashTarget = item }) else null,
                                    onRestore = if (state.viewingTrash) ({ onRestoreBookFromTrash(item) }) else null,
                                    onPurge = if (state.viewingTrash) ({ confirmingPurgeBook = item }) else null,
                                    onDownload = if (item is LibraryBookItem.Server) ({ onDownloadBook(item) }) else null,
                                    onRemoveDownload = if (item is LibraryBookItem.Server) ({ onRemoveDownload(item) }) else null,
                                    onUploadToServer = if (canOrganizePersonal && state.allowsServerUpload && item is LibraryBookItem.Device && activeUpload == null) {
                                        { pendingUploadTarget = item }
                                    } else null,
                                )
                                if (!isEditorial) {
                                    BookdockInsetDivider(
                                        startIndent = when (state.libraryListDensity) {
                                            LibraryListDensity.COMPACT -> 76.dp
                                            else -> 90.dp
                                        },
                                    )
                                }
                                }
                            }
                        }
                    }
                    else -> {
                        val isRegularWidth = app.bookdock.android.ui.components.isBookdockRegularWidth()
                        val columns = when (state.gridColumns) {
                            GridColumnsMode.AUTO -> GridCells.Adaptive(minSize = 132.dp)
                            GridColumnsMode.TWO -> if (isRegularWidth) GridCells.Adaptive(minSize = 152.dp) else GridCells.Fixed(2)
                            GridColumnsMode.THREE -> if (isRegularWidth) GridCells.Adaptive(minSize = 116.dp) else GridCells.Fixed(3)
                        }
                        val hSpacing = if (state.gridColumns == GridColumnsMode.THREE) 12.dp else 16.dp
                        val isThreeFour = state.coverDisplayMode == CoverDisplayMode.CROP_3X4
                        val vSpacing = if (state.gridColumns == GridColumnsMode.THREE) {
                            if (isThreeFour) 14.dp else 16.dp
                        } else {
                            if (isThreeFour) 18.dp else 20.dp
                        }
                        val navBottomPadding = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()
                        LazyVerticalGrid(
                            columns = columns,
                            state = gridState,
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = headerHeightDp + 8.dp,
                                bottom = 24.dp + (if (selectingBooks) 72.dp else 54.dp) + navBottomPadding,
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
                                Box(modifier = Modifier.fillMaxWidth()) {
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
                                    canOrganize = !selectingBooks && canOrganizePersonal && (item.isDevice || (item as? LibraryBookItem.Server)?.book?.sharedLibraryId == null),
                                    canUploadToServer = !selectingBooks && canOrganizePersonal && state.allowsServerUpload && item is LibraryBookItem.Device,
                                    peekCover = peekCover,
                                    loadCover = loadCover,
                                    onOpen = {
                                        if (selectingBooks) toggleSelection(item)
                                        else if (state.viewingTrash) selectedTrashBook = item
                                        else {
                                            onRecordLibrarySearch()
                                            onOpenBook(item)
                                        }
                                    },
                                    onOpenDetail = if (!selectingBooks && !state.viewingTrash) {
                                        {
                                            onRecordLibrarySearch()
                                            onOpenBookDetail(item)
                                        }
                                    } else null,
                                    onOrganize = if (!selectingBooks && canOrganizePersonal && item is LibraryBookItem.Device) {
                                        { kind -> onOrganizeDevice(item.book.id, kind) }
                                    } else null,
                                    shelfMenu = if (!selectingBooks && canOrganizePersonal) shelfMenu else null,
                                    onTogglePin = if (!selectingBooks && canOrganizePersonal) {
                                        { onToggleBookPinned(item) }
                                    } else null,
                                    onToggleHide = if (!selectingBooks && canOrganizePersonal) {
                                        { onToggleBookHidden(item) }
                                    } else null,
                                    onUploadToServer = if (!selectingBooks && canOrganizePersonal && state.allowsServerUpload && item is LibraryBookItem.Device && activeUpload == null) {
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
                                if (selectingBooks) {
                                    val isSelected = item.stableId in selectedBookIds
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isSelected) colors.ink
                                                else androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f),
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Outlined.Check,
                                                contentDescription = null,
                                                tint = colors.canvas,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                }
                                }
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

        BookdockCollapsingTopBar(
            title = title,
            collapseFraction = titleCollapseFraction,
            contentUnderBar = contentUnderBar,
            background = colors.canvas,
            hazeState = topBarHazeState,
            showLargeTitle = !gallery,
            frostEnabled = !gallery,
            dividerAlpha = dividerAlpha,
            modifier = Modifier.align(Alignment.TopCenter),
            leading = {
                Box(modifier = Modifier.align(Alignment.CenterStart)) {
                    if (selectingBooks) {
                        val allSelected = visibleBooks.isNotEmpty() && visibleBooks.all { it.stableId in selectedBookIds }
                        Text(
                            text = stringResource(if (allSelected) R.string.deselect_all else R.string.select_all),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (batchMutating) colors.inkTertiary else colors.ink,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = !batchMutating && visibleBooks.isNotEmpty()) {
                                    selectedBookIds = if (allSelected) emptySet()
                                    else visibleBooks.map { it.stableId }.toSet()
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    } else {
                        // Always expose the directory sheet trigger, even in Recently Deleted (mirrors iOS LibraryView).
                        BookdockIconButton(
                            icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                            contentDescription = stringResource(R.string.switch_library),
                            onClick = { showLibrarySheet = true },
                        )
                    }
                }
            },
            trailing = {
                    if (selectingBooks) {
                        Text(
                            text = stringResource(R.string.action_done),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (batchMutating) colors.inkTertiary else colors.ink,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = !batchMutating) {
                                    selectingBooks = false
                                    selectedBookIds = emptySet()
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    } else if (state.viewingTrash) {
                        if (visibleBooks.isNotEmpty()) {
                            BookdockIconButton(
                                icon = Icons.Filled.CheckCircle,
                                contentDescription = stringResource(R.string.select_books),
                                onClick = {
                                    selectedBookIds = emptySet()
                                    selectingBooks = true
                                },
                            )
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
                        if (state.activeLibrary != null) {
                            BookdockIconButton(
                                icon = Icons.Outlined.Newspaper,
                                contentDescription = stringResource(R.string.activity_library_title),
                                onClick = onOpenLibraryActivity,
                            )
                        }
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
                                canSelectBooks = canSelectBooks && effectiveViewMode != LibraryViewMode.GALLERY,
                                onStartSelecting = {
                                    selectedBookIds = emptySet()
                                    selectingBooks = true
                                },
                                showSourceFilter = state.isConnected && state.activeLibrary == null,
                                showReadStatusFilter = state.activeLibrary == null && !state.viewingTrash,
                                showHiddenOption = state.activeLibrary == null,
                                hasActiveFilters = state.hasActiveFilters,
                                viewMode = state.libraryViewMode,
                                listDensity = state.libraryListDensity,
                                galleryMotionEnabled = state.galleryMotionEnabled,
                                sourceFilter = state.sourceFilter,
                                formatFilter = state.formatFilter,
                                readStatusFilter = state.readStatusFilter,
                                sortField = state.effectiveSortField,
                                sortOrder = state.effectiveSortOrder,
                                sharedLibrary = state.activeLibrary != null,
                                showsHiddenBooks = state.showsHiddenBooks,
                                gridColumns = state.gridColumns,
                                coverDisplayMode = state.coverDisplayMode,
                                onSetViewMode = onSetLibraryViewMode,
                                onSetListDensity = onSetLibraryListDensity,
                                onSetGalleryMotionEnabled = onSetGalleryMotionEnabled,
                                onSetSourceFilter = onSetSourceFilter,
                                onSetFormatFilter = onSetFormatFilter,
                                onSetReadStatusFilter = onSetReadStatusFilter,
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
                        if (canImport) {
                            Box {
                                BookdockIconButton(
                                    icon = Icons.Outlined.Add,
                                    contentDescription = stringResource(R.string.import_book),
                                    enabled = !state.importingDeviceBook,
                                    iconSize = 23.dp,
                                    onClick = {
                                        if (fixedServer == null && state.allowsServerUpload) showImportMenu = true
                                        else pickBooks(fixedServer == true)
                                    },
                                )
                                BookdockPopupMenu(showImportMenu, { showImportMenu = false }) {
                                    for (server in listOf(defaultServer, !defaultServer)) {
                                        BookdockMenuItem(
                                            text = stringResource(if (server) R.string.reader_font_upload_to_server else R.string.import_to_device),
                                            onClick = { pickBooks(server) },
                                        )
                                    }
                                }
                            }
                        }
                    }
            },
            belowLargeTitle = {
            if (!state.viewingTrash && (!gallery || searchActive)) {
                val revealFraction = (searchRevealPx.value / maxSearchRevealPx).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(revealHeight)
                        .clipToBounds()
                        .alpha(revealFraction),
                ) {
                    LibrarySearchField(
                        query = state.searchQuery,
                        placeholder = stringResource(if (state.fullLibrarySearch) R.string.search_books_full else R.string.search_books_basic),
                        searchActive = searchActive,
                        onChange = onSetSearchQuery,
                        onFocus = { searchFocused = it },
                        onSubmit = onRecordLibrarySearch,
                        onDismiss = { dismissSearch() },
                    )
                }
            }

            AnimatedVisibility(visible = searchActive) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(false to R.string.search_scope_basic, true to R.string.search_scope_full).forEach { (isFull, labelRes) ->
                            val selected = state.fullLibrarySearch == isFull
                            Surface(
                                shape = CircleShape,
                                color = if (selected) colors.ink else colors.surfaceMuted,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.RadioButton) { onSetFullLibrarySearch(isFull) },
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (selected) colors.canvas else colors.inkSecondary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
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
                    state.formatFilter?.let { fmt ->
                        LibraryFilterChip(
                            label = fmt.uppercase(),
                            leadingIcon = Icons.AutoMirrored.Outlined.MenuBook,
                            onClear = { onSetFormatFilter(null) },
                        )
                    }
                    if (!state.viewingTrash) {
                        state.readStatusFilter?.let { raw ->
                            val status = ReaderReadStatus.fromRaw(raw)
                            LibraryFilterChip(
                                label = stringResource(readStatusLabelRes(status)),
                                leadingIcon = Icons.Outlined.Check,
                                onClear = { onSetReadStatusFilter(null) },
                            )
                        }
                    }
                }
            }
            },
        )

        if (selectingBooks) {
            val exportableTargets = remember(selectedBooks, state.isConnected) {
                selectedBooks.mapNotNull { item ->
                    when (item) {
                        is LibraryBookItem.Device -> BookExportTarget(
                            id = item.stableId,
                            title = item.title,
                            sourceFormat = item.format,
                            deviceBook = item.book,
                        )
                        is LibraryBookItem.Server -> if (state.isConnected && item.book.readable) BookExportTarget(
                            id = item.stableId,
                            title = item.title,
                            sourceFormat = item.format,
                            serverBook = item.book,
                        ) else null
                    }
                }
            }
            val allPinned = selectedBooks.isNotEmpty() && selectedBooks.all { it.pinned }
            val allHidden = selectedBooks.isNotEmpty() && selectedBooks.all { it.hidden }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(colors.glassSurface)
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.selected_count_fmt, selectedBooks.size),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    if (batchMutating) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.ink)
                    } else if (state.viewingTrash) {
                        Text(
                            text = stringResource(R.string.trash_restore),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (selectedBooks.isNotEmpty()) colors.ink else colors.inkTertiary,
                            modifier = Modifier.clickable(enabled = selectedBooks.isNotEmpty()) {
                                batchMutating = true
                                coroutineScope.launch { finishBatch(onBatchRestore(selectedBooks)) }
                            }.padding(horizontal = 6.dp, vertical = 6.dp),
                        )
                        Text(
                            text = stringResource(R.string.trash_delete_permanently),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (selectedBooks.isNotEmpty()) colors.destructive else colors.inkTertiary,
                            modifier = Modifier.clickable(enabled = selectedBooks.isNotEmpty()) { confirmingBatchPurge = true }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                        )
                    } else {
                        BookdockIconButton(
                            icon = Icons.Outlined.Inbox,
                            contentDescription = stringResource(R.string.batch_organize),
                            enabled = selectedBooks.isNotEmpty(),
                            onClick = { showBatchOrganize = true },
                        )
                        BookdockIconButton(
                            icon = Icons.Outlined.Download,
                            contentDescription = stringResource(R.string.batch_download),
                            enabled = exportableTargets.isNotEmpty(),
                            onClick = { showBatchExport = true },
                        )
                        Box {
                            BookdockIconButton(
                                icon = Icons.Outlined.MoreHoriz,
                                contentDescription = stringResource(R.string.batch_more),
                                enabled = selectedBooks.isNotEmpty(),
                                onClick = { showBatchMoreMenu = true },
                            )
                            BookdockPopupMenu(
                                expanded = showBatchMoreMenu,
                                onDismissRequest = { showBatchMoreMenu = false },
                            ) {
                                BookdockMenuItem(
                                    text = stringResource(if (allPinned) R.string.action_unpin else R.string.action_pin),
                                    onClick = {
                                        showBatchMoreMenu = false
                                        batchMutating = true
                                        coroutineScope.launch { finishBatch(onBatchPin(selectedBooks, !allPinned)) }
                                    },
                                )
                                BookdockMenuItem(
                                    text = stringResource(if (allHidden) R.string.action_unhide else R.string.action_hide),
                                    onClick = {
                                        showBatchMoreMenu = false
                                        batchMutating = true
                                        coroutineScope.launch { finishBatch(onBatchHide(selectedBooks, !allHidden)) }
                                    },
                                )
                                BookdockMenuDivider()
                                BookdockMenuSection(stringResource(R.string.filter_read_status_label))
                                ReaderReadStatus.entries.forEach { status ->
                    BookdockMenuDivider()
                                    BookdockMenuItem(
                                        text = stringResource(readStatusLabelRes(status)),
                                        onClick = {
                                            showBatchMoreMenu = false
                                            batchMutating = true
                                            coroutineScope.launch { finishBatch(onBatchReadStatus(selectedBooks, status)) }
                                        },
                                    )
                                }
                            }
                        }
                        BookdockIconButton(
                            icon = Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(R.string.action_delete),
                            enabled = selectedBooks.isNotEmpty(),
                            tint = if (selectedBooks.isNotEmpty()) colors.destructive else colors.inkTertiary,
                            onClick = { confirmingBatchDelete = true },
                        )
                    }
                }
            }

            if (showBatchOrganize) {
                val directory = state.directory()
                BatchOrganizeBooksSheet(
                    shelves = directory.shelves,
                    categories = directory.categories,
                    tags = directory.tags,
                    onApply = { shelfChanged, shelfId, catChanged, catPath, addTags, removeTags ->
                        batchMutating = true
                        finishBatch(onBatchOrganize(selectedBooks, shelfChanged, shelfId, catChanged, catPath, addTags, removeTags))
                    },
                    onDismiss = { showBatchOrganize = false },
                )
            }

            if (showBatchExport && exportableTargets.isNotEmpty()) {
                val targets = remember(selectionScope) { exportableTargets }
                val single = targets.singleOrNull()
                val finished = {
                    showBatchExport = false
                    selectingBooks = false
                    selectedBookIds = emptySet<String>()
                }
                if (single != null) {
                    BookDownloadSheet(
                        target = single,
                        initialFormat = app.bookdock.android.model.BookExportFormatChoice.entries.firstOrNull {
                            it.format == exportPreferences?.loadExportFormat(single.sourceFormat)
                        },
                        initialApplyReplacements = exportPreferences?.loadExportApplyReplacements() == true,
                        onFormatChanged = { exportPreferences?.saveExportFormat(single.sourceFormat, it.format) },
                        onApplyReplacementsChanged = { exportPreferences?.saveExportApplyReplacements(it) },
                        onExport = { format, edited, progress -> onExportBook(single, format, edited, progress) },
                        onShowToast = onShowToast,
                        onDismiss = { showBatchExport = false },
                    )
                } else {
                    val owner = if (targets.all { it.deviceBook != null }) "device" else state.connectedAccount?.scopeKey ?: "guest"
                    BatchExportBooksSheet(
                        targets = targets,
                        initialChoice = remember(owner) { exportPreferences?.loadBatchExportChoice(owner) },
                        onPrepared = { format, edited -> exportPreferences?.saveBatchExportChoice(owner, format, edited) },
                        onExportSingle = onExportBook,
                        onShowToast = onShowToast,
                        onDismiss = { showBatchExport = false },
                        onFinished = finished,
                    )
                }
            }

            if (confirmingBatchDelete) {
                val shared = selectedBooks.any { it is LibraryBookItem.Server && it.book.kind == "shared" }
                TrashConfirmationDialog(
                    title = stringResource(R.string.batch_delete_title_fmt, selectedBooks.size),
                    isCollectedShared = shared,
                    dismiss = { confirmingBatchDelete = false },
                ) { clear ->
                    batchMutating = true
                    coroutineScope.launch { finishBatch(onBatchTrash(selectedBooks, clear)) }
                }
            }

            if (confirmingBatchPurge) {
                BookdockDialog(
                    onDismissRequest = { confirmingBatchPurge = false },
                    title = stringResource(R.string.batch_purge_title_fmt, selectedBooks.size),
                    message = stringResource(R.string.batch_purge_message),
                ) {
                    BookdockDialogActionRow(
                        leadingText = stringResource(R.string.action_cancel),
                        onLeadingClick = { confirmingBatchPurge = false },
                        trailingText = stringResource(R.string.trash_delete_permanently),
                        onTrailingClick = {
                            confirmingBatchPurge = false
                            batchMutating = true
                            coroutineScope.launch { finishBatch(onBatchPurge(selectedBooks)) }
                        },
                        trailingDestructive = true,
                    )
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
            onShowToast = onShowToast,
            onLoadDiscoverableLibraries = onLoadDiscoverableLibraries,
            onPreviewLibraryInvite = onPreviewLibraryInvite,
            onJoinLibraryByInvite = onJoinLibraryByInvite,
            onJoinLibrary = onJoinLibrary,
        )
    }

    pendingUploadTarget?.let { BookUploadConfirmation(it, onUploadDeviceBook) { pendingUploadTarget = null } }

    val duplicatePrompt = state.duplicateUploadPrompt?.takeIf { state.detailBookId == null }
    if (duplicatePrompt != null) {
        BookdockDialog(
            onDismissRequest = onDismissDuplicate,
            title = stringResource(R.string.upload_book_duplicate_title_fmt, duplicatePrompt.title),
            message = stringResource(R.string.upload_book_duplicate_message),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = onDismissDuplicate,
                trailingText = stringResource(R.string.upload_book_duplicate_delete),
                onTrailingClick = { onConfirmPurgeDuplicate(duplicatePrompt.deviceBookId) },
                trailingDestructive = true,
            )
        }
    }

    pendingTrashTarget?.let { BookTrashConfirmation(it, onMoveBookToTrash) { pendingTrashTarget = null } }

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
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { confirmingPurgeBook = null },
                trailingText = stringResource(R.string.trash_delete_permanently),
                onTrailingClick = {
                    confirmingPurgeBook = null
                    onPurgeBookFromTrash(purgeTarget)
                },
                trailingDestructive = true,
            )
        }
    }

    if (confirmingEmptyTrash) {
        BookdockDialog(
            onDismissRequest = { confirmingEmptyTrash = false },
            title = stringResource(R.string.empty_trash_title),
            message = stringResource(R.string.empty_trash_message, visibleBooks.size),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { confirmingEmptyTrash = false },
                trailingText = stringResource(R.string.trash_delete_permanently),
                onTrailingClick = {
                    confirmingEmptyTrash = false
                    onEmptyTrash()
                },
                trailingDestructive = true,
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

private enum class FilterSubmenu { ROOT, SORT, SOURCE, DISPLAY, FORMAT, READ_STATUS }

private fun readStatusLabelRes(status: ReaderReadStatus): Int = when (status) {
    ReaderReadStatus.WISHLIST -> R.string.read_status_wishlist
    ReaderReadStatus.IDLE -> R.string.read_status_idle
    ReaderReadStatus.READING -> R.string.read_status_reading
    ReaderReadStatus.FINISHED -> R.string.read_status_finished
    ReaderReadStatus.ABANDONED -> R.string.read_status_abandoned
}

@Composable
private fun LibraryFilterDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    canSelectBooks: Boolean,
    onStartSelecting: () -> Unit,
    showSourceFilter: Boolean,
    showReadStatusFilter: Boolean,
    showHiddenOption: Boolean,
    hasActiveFilters: Boolean,
    viewMode: LibraryViewMode,
    listDensity: LibraryListDensity,
    galleryMotionEnabled: Boolean,
    sourceFilter: LibrarySourceFilter,
    formatFilter: String?,
    readStatusFilter: String?,
    sortField: BookSortField,
    sortOrder: BookSortOrder,
    sharedLibrary: Boolean,
    showsHiddenBooks: Boolean,
    gridColumns: GridColumnsMode,
    coverDisplayMode: CoverDisplayMode,
    onSetViewMode: (LibraryViewMode) -> Unit,
    onSetListDensity: (LibraryListDensity) -> Unit,
    onSetGalleryMotionEnabled: (Boolean) -> Unit,
    onSetSourceFilter: (LibrarySourceFilter) -> Unit,
    onSetFormatFilter: (String?) -> Unit,
    onSetReadStatusFilter: (String?) -> Unit,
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
        offset = androidx.compose.ui.unit.DpOffset(x = 42.dp, y = 4.dp),
        minWidth = 236.dp,
        maxWidth = 264.dp,
    ) {
        AnimatedContent(
            targetState = submenu,
            transitionSpec = {
                val forward = targetState != FilterSubmenu.ROOT
                val enter = slideInHorizontally(tween(180)) { if (forward) it / 5 else -it / 5 } + fadeIn(tween(150))
                val exit = slideOutHorizontally(tween(150)) { if (forward) -it / 6 else it / 6 } + fadeOut(tween(110))
                (enter togetherWith exit).using(
                    SizeTransform(clip = true) { _, _ ->
                        spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMedium,
                        )
                    },
                )
            },
            label = "libraryFilterSubmenu",
        ) { activeMenu ->
            Column {
                when (activeMenu) {
            FilterSubmenu.ROOT -> {
                val activeSortLabel = when (sortField) {
                    BookSortField.LAST_READ -> stringResource(R.string.sort_last_read)
                    BookSortField.TITLE -> stringResource(R.string.sort_title)
                    BookSortField.AUTHOR -> stringResource(R.string.sort_author)
                    BookSortField.CREATED_AT -> stringResource(R.string.sort_created_at)
                    BookSortField.PROGRESS -> stringResource(R.string.sort_reading_progress)
                    BookSortField.SIZE -> stringResource(R.string.sort_file_size)
                }
                val activeSourceLabel = when (sourceFilter) {
                    LibrarySourceFilter.ALL -> stringResource(R.string.source_all)
                    LibrarySourceFilter.DEVICE -> stringResource(R.string.source_device)
                    LibrarySourceFilter.SERVER -> stringResource(R.string.source_server)
                    LibrarySourceFilter.DOWNLOADED -> stringResource(R.string.source_downloaded)
                }
                val activeFormatLabel = formatFilter?.uppercase() ?: stringResource(R.string.filter_format_all)
                val activeStatusLabel = readStatusFilter?.let {
                    stringResource(readStatusLabelRes(ReaderReadStatus.fromRaw(it)))
                } ?: stringResource(R.string.filter_read_status_all)

                if (canSelectBooks) {
                    BookdockMenuItem(
                        text = stringResource(R.string.select_books),
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            onStartSelecting()
                            onDismiss()
                        },
                    )
                    BookdockMenuGroupDivider()
                }
                val viewModes = listOf(
                    LibraryViewMode.GRID to stringResource(R.string.view_mode_grid),
                    LibraryViewMode.LIST to stringResource(R.string.view_mode_list),
                    LibraryViewMode.GALLERY to stringResource(R.string.view_mode_gallery),
                )
                Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    BookdockSegmentedControl(
                        options = viewModes.map { it.second },
                        selectedIndex = viewModes.indexOfFirst { it.first == viewMode }.coerceAtLeast(0),
                        onSelect = { idx ->
                            onSetViewMode(viewModes[idx].first)
                            onDismiss()
                        },
                    )
                }
                BookdockMenuGroupDivider()
                FilterSubmenuTrigger(
                    title = stringResource(R.string.display_options),
                    icon = Icons.Outlined.Tune,
                    onClick = { submenu = FilterSubmenu.DISPLAY },
                )
                BookdockMenuDivider()
                FilterSubmenuTrigger(
                    title = stringResource(R.string.sort_by),
                    subtitle = activeSortLabel,
                    icon = Icons.Outlined.SwapVert,
                    onClick = { submenu = FilterSubmenu.SORT },
                )
                if (showSourceFilter) {
                    BookdockMenuDivider()
                    FilterSubmenuTrigger(
                        title = stringResource(R.string.source_filter),
                        subtitle = activeSourceLabel,
                        icon = Icons.Outlined.Storage,
                        onClick = { submenu = FilterSubmenu.SOURCE },
                    )
                }
                BookdockMenuDivider()
                FilterSubmenuTrigger(
                    title = stringResource(R.string.filter_format_label),
                    subtitle = activeFormatLabel,
                    icon = Icons.Outlined.Description,
                    onClick = { submenu = FilterSubmenu.FORMAT },
                )
                if (showReadStatusFilter) {
                    BookdockMenuDivider()
                    FilterSubmenuTrigger(
                        title = stringResource(R.string.filter_read_status_label),
                        subtitle = activeStatusLabel,
                        icon = Icons.Outlined.BookmarkBorder,
                        onClick = { submenu = FilterSubmenu.READ_STATUS },
                    )
                }
                if (showHiddenOption) {
                    BookdockMenuGroupDivider()
                    BookdockMenuItem(
                        text = stringResource(R.string.show_hidden_books),
                        trailingIcon = {
                            Icon(
                                imageVector = if (showsHiddenBooks) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(18.dp),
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
                    BookdockMenuGroupDivider()
                    BookdockMenuItem(
                        text = stringResource(R.string.reset_filters),
                        destructive = true,
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.RestartAlt,
                                contentDescription = null,
                                tint = colors.destructive,
                                modifier = Modifier.size(18.dp),
                            )
                        },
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
                val sortFields = BookSortField.entries.filter { !sharedLibrary || it.availableInSharedLibrary }
                sortFields.forEachIndexed { idx, field ->
                    if (idx > 0) BookdockMenuDivider()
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
                LibrarySourceFilter.entries.forEachIndexed { idx, option ->
                    if (idx > 0) BookdockMenuDivider()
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

            FilterSubmenu.FORMAT -> {
                FilterSubmenuHeader(
                    title = stringResource(R.string.filter_format_label),
                    onBack = { submenu = FilterSubmenu.ROOT },
                )
                BookdockMenuDivider()
                listOf(
                    null to stringResource(R.string.filter_format_all),
                    "epub" to "EPUB",
                    "txt" to "TXT",
                ).forEachIndexed { idx, (value, label) ->
                    if (idx > 0) BookdockMenuDivider()
                    BookdockMenuItem(
                        text = label,
                        selected = formatFilter.equals(value, ignoreCase = true) || (value == null && formatFilter == null),
                        onClick = {
                            onSetFormatFilter(value)
                            onDismiss()
                        },
                    )
                }
            }

            FilterSubmenu.READ_STATUS -> {
                FilterSubmenuHeader(
                    title = stringResource(R.string.filter_read_status_label),
                    onBack = { submenu = FilterSubmenu.ROOT },
                )
                BookdockMenuDivider()
                BookdockMenuItem(
                    text = stringResource(R.string.filter_read_status_all),
                    selected = readStatusFilter == null,
                    onClick = {
                        onSetReadStatusFilter(null)
                        onDismiss()
                    },
                )
                ReaderReadStatus.entries.forEach { status ->
                    BookdockMenuItem(
                        text = stringResource(readStatusLabelRes(status)),
                        selected = readStatusFilter.equals(status.rawValue, ignoreCase = true),
                        onClick = {
                            onSetReadStatusFilter(status.rawValue)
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
                when (viewMode) {
                    LibraryViewMode.GRID -> {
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
                    }
                    LibraryViewMode.LIST -> {
                        BookdockMenuSection(stringResource(R.string.list_density_label))
                        listOf(
                            LibraryListDensity.COMPACT to stringResource(R.string.list_density_compact),
                            LibraryListDensity.COMFORTABLE to stringResource(R.string.list_density_comfortable),
                            LibraryListDensity.EDITORIAL to stringResource(R.string.list_density_editorial),
                        ).forEach { (density, label) ->
                            BookdockMenuItem(
                                text = label,
                                selected = listDensity == density,
                                onClick = {
                                    onSetListDensity(density)
                                    onDismiss()
                                },
                            )
                        }
                        BookdockMenuDivider()
                    }
                    LibraryViewMode.GALLERY -> {
                        BookdockMenuItem(
                            text = stringResource(R.string.gallery_motion_toggle),
                            selected = galleryMotionEnabled,
                            onClick = {
                                onSetGalleryMotionEnabled(!galleryMotionEnabled)
                                onDismiss()
                            },
                        )
                        BookdockMenuDivider()
                    }
                }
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
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle != null) 48.dp else 43.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = "$subtitle ›",
                    fontSize = 12.sp,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.ink,
            modifier = Modifier.size(18.dp),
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
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
            contentDescription = stringResource(R.string.action_back),
            tint = colors.inkSecondary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            fontSize = 14.sp,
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
    searching: Boolean,
    scoped: Boolean,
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
                text = stringResource(if (isFiltered || scoped) R.string.no_matching_books_title else R.string.no_books_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
            )
            if (isFiltered || !scoped) Text(
                text = stringResource(when {
                    searching -> R.string.no_matching_books_subtitle
                    isFiltered -> R.string.no_matching_filter_hint
                    else -> R.string.no_books_subtitle
                }),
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
            } else if (canImport && !scoped) {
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

@Composable
internal fun BookTrashConfirmation(trashTarget: LibraryBookItem, onMoveBookToTrash: (LibraryBookItem, Boolean) -> Unit, dismiss: () -> Unit) {
    val isCollectedShared = trashTarget is LibraryBookItem.Server &&
        trashTarget.book.sharedLibraryId == null && trashTarget.book.kind == "shared"
    TrashConfirmationDialog(
        title = stringResource(
            if (isCollectedShared) R.string.delete_collected_title_fmt else R.string.move_to_trash_title_fmt,
            trashTarget.title,
        ),
        isCollectedShared = isCollectedShared,
        dismiss = dismiss,
    ) { clear -> onMoveBookToTrash(trashTarget, clear) }
}

@Composable
private fun TrashConfirmationDialog(
    title: String,
    isCollectedShared: Boolean,
    dismiss: () -> Unit,
    confirm: (Boolean) -> Unit,
) {
    BookdockDialog(
        onDismissRequest = dismiss,
        title = title,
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
                dismiss()
                confirm(false)
            },
        )
        BookdockMenuDivider()
        BookdockDialogAction(
            text = stringResource(
                if (isCollectedShared) R.string.delete_collected_clear_data else R.string.move_to_trash_clear_data,
            ),
            destructive = true,
            onClick = {
                dismiss()
                confirm(true)
            },
        )
        BookdockMenuDivider()
        BookdockDialogAction(
            text = stringResource(R.string.action_cancel),
            onClick = { dismiss() },
        )
    }
}

@Composable
internal fun BookUploadConfirmation(uploadTarget: LibraryBookItem.Device, onUploadDeviceBook: (String) -> Unit, dismiss: () -> Unit) {
    BookdockDialog(
        onDismissRequest = { dismiss() },
        title = stringResource(R.string.upload_book_confirm_title_fmt, uploadTarget.title),
        message = stringResource(R.string.upload_book_confirm_message),
    ) {
        BookdockDialogActionRow(
            leadingText = stringResource(R.string.action_cancel),
            onLeadingClick = { dismiss() },
            trailingText = stringResource(R.string.upload_book_confirm_action),
            onTrailingClick = {
                dismiss()
                onUploadDeviceBook(uploadTarget.book.id)
            },
            trailingEmphasized = true,
        )
    }
}


@Composable
internal fun LibrarySearchField(
    query: String,
    placeholder: String,
    searchActive: Boolean,
    onChange: (String) -> Unit,
    onFocus: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val keyboardController = LocalSoftwareKeyboardController.current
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
                    contentDescription = placeholder,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(16.dp),
                )
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            fontSize = 14.sp,
                            color = colors.inkTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onChange,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            onSubmit()
                            keyboardController?.hide()
                        }),
                        textStyle = TextStyle(
                            color = colors.ink,
                            fontSize = 14.sp,
                        ),
                        cursorBrush = SolidColor(colors.ink),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { onFocus(it.isFocused) },
                    )
                }
                if (query.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.clear_filters),
                        tint = colors.inkSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { onChange("") },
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
                    .clickable(role = Role.Button) { onDismiss() }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
            )
        }
    }
}
