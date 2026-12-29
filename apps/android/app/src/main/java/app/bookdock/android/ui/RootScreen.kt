package app.bookdock.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.AppLanguage
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.ui.components.BookdockContextMenuController
import app.bookdock.android.ui.components.BookdockContextMenuOverlay
import app.bookdock.android.ui.components.BookdockToastBanner
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.bookdockFrostStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.bookdock.android.ui.library.BookDetailScreen
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.ui.library.DeviceMembershipSheet
import app.bookdock.android.ui.library.LibraryScreen
import app.bookdock.android.ui.reader.ReaderScreen
import app.bookdock.android.ui.settings.ServerConnectSheet
import app.bookdock.android.ui.settings.SettingsScreen
import app.bookdock.android.ui.settings.StorageManagementScreen
import app.bookdock.android.ui.theme.BookdockTheme

internal enum class RootTab(val route: String) {
    LIBRARY("library"),
    SETTINGS("settings"),
}

private const val ROUTE_STORAGE = "storage"
private const val ROUTE_BOOK_DETAIL = "book_detail"

// Keep the projection alive across tabs, without keying it on unrelated settings or sync status.
@Composable
private fun rememberVisibleBooks(state: AppUiState): List<LibraryBookItem> = with(state) {
    remember(
        connectedAccount, activeLibrary, personalLibrary?.id, viewingTrash,
        deviceBooks, serverBooks, trashedDeviceBooks, trashedServerBooks, serverSearchBooks,
        deviceCatalogSnapshot, deviceCatalogUnavailable, categoryDirectOnly, selectedShelfId, selectedCategoryPath, selectedTagName,
        catalogVisibility, cachedCatalogVisibility, visibilityLoadedLibraryId, showsHiddenBooks,
        localServerProgress, downloadedBookIds, sourceFilter, searchQuery, fullLibrarySearch,
        authorFilter, seriesFilter, effectiveSortField, effectiveSortOrder,
    ) { visibleBooks }
}

@Composable
fun RootScreen(
    viewModel: AppViewModel,
    appLanguage: AppLanguage,
    onSetAppLanguage: (AppLanguage) -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: RootTab.LIBRARY.route
    val visibleEntries by navController.visibleEntries.collectAsState()
    val libraryActive = currentRoute == RootTab.LIBRARY.route
    val showLibrary = libraryActive || visibleEntries.any { it.destination.route == RootTab.LIBRARY.route }
    val focusManager = LocalFocusManager.current
    val selectedTab = when (currentRoute) {
        RootTab.SETTINGS.route, ROUTE_STORAGE -> RootTab.SETTINGS
        else -> RootTab.LIBRARY
    }
    val showBottomBar = currentRoute == RootTab.LIBRARY.route || currentRoute == RootTab.SETTINGS.route
    val hazeState = rememberHazeState()
    val contextMenuHazeState = rememberHazeState()
    val contextMenuController = remember { BookdockContextMenuController() }
    var showConnectSheet by rememberSaveable { mutableStateOf(false) }
    var organizing by remember(state.directorySession, state.sourceFilter, state.viewingTrash) { mutableStateOf<Pair<String, DirectoryKind>?>(null) }
    organizing?.let { (id, kind) ->
        DeviceMembershipSheet(state, id, kind, viewModel::refreshDirectory, viewModel::saveDeviceMembership, viewModel::createAndAssignShelf) {
            organizing = null
        }
    }
    val libraryGridState = rememberLazyGridState()
    SideEffect { viewModel.onRootTabChanged(selectedTab) }
    LaunchedEffect(currentRoute, state.activeReader != null) {
        contextMenuController.dismissImmediately()
    }

    LaunchedEffect(state.detailBookId) {
        val hasDetail = state.detailBookId != null
        val onDetailRoute = navController.currentDestination?.route == ROUTE_BOOK_DETAIL
        if (hasDetail && !onDetailRoute) {
            navController.navigate(ROUTE_BOOK_DETAIL) {
                launchSingleTop = true
            }
        } else if (!hasDetail && onDetailRoute) {
            navController.popBackStack()
        }
    }

    val visibleBooks = rememberVisibleBooks(state)
    val recentCandidate = remember(visibleBooks, state.connectedAccount, state.activeLibrary, state.sourceFilter, state.viewingTrash) {
        state.recentWarmupCandidate(visibleBooks)
    }
    val warmupBook = if (state.activeReader == null && libraryActive && !showConnectSheet) {
        if (state.detailBookId != null) state.detailWarmupCandidate() else recentCandidate
    } else null
    LaunchedEffect(state.connectedAccount, state.activeReader != null, warmupBook?.id, warmupBook?.revisionId) {
        // Keep any matching in-flight warmup alive while an explicit open joins it.
        if (state.activeReader == null) viewModel.setReaderWarmupCandidate(warmupBook)
    }

    BookdockTheme(themeMode = state.appThemeMode) {
        CompositionLocalProvider(LocalBookdockContextMenu provides contextMenuController) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(BookdockTheme.colors.canvas),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (contextMenuController.activeRequest != null) Modifier.clearAndSetSemantics {} else Modifier)
                    .hazeSource(contextMenuHazeState),
            ) {
            Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
                // Keep cover painters and grid state across tabs. An unplaced subtree cannot
                // draw or receive pointer events while settings covers the library.
                Box(
                    Modifier
                        .then(if (libraryActive) Modifier else Modifier.clearAndSetSemantics {})
                        .layout { measurable, constraints ->
                            val page = if (showLibrary) measurable.measure(constraints) else null
                            layout(constraints.maxWidth, constraints.maxHeight) { page?.place(0, 0) }
                        },
                ) {
                    LibraryScreen(
                        state = state,
                        visibleBooks = visibleBooks,
                        active = libraryActive && state.activeReader == null,
                        gridState = libraryGridState,
                        peekCover = viewModel::peekCoverBytes,
                        loadCover = { item -> viewModel.loadCoverBytes(item) },
                        onImportUris = viewModel::importDeviceUris,
                        onSelectLibrary = viewModel::selectLibrary,
                        onSetViewingTrash = viewModel::setViewingTrash,
                        onSetSearchQuery = viewModel::setSearchQuery,
                        onSetAuthorFilter = viewModel::setAuthorFilter,
                        onSetSeriesFilter = viewModel::setSeriesFilter,
                        onSetFullLibrarySearch = viewModel::setFullLibrarySearch,
                        onRecordLibrarySearch = viewModel::recordLibrarySearch,
                        onClearLibrarySearchHistory = viewModel::clearLibrarySearchHistory,
                        onSetSourceFilter = viewModel::setSourceFilter,
                        onSelectSort = viewModel::selectSort,
                        onSetShowsHiddenBooks = viewModel::setShowsHiddenBooks,
                        onResetFilters = viewModel::resetLibraryFilters,
                        onSetGridColumns = viewModel::setGridColumns,
                        onSetCoverDisplayMode = viewModel::setCoverDisplayMode,
                        onRefresh = {
                            if (state.viewingTrash) viewModel.refreshTrash()
                            else viewModel.refreshLibrary(userInitiated = true)
                        },
                        onOpenBook = viewModel::openBook,
                        onOpenBookDetail = viewModel::openBookDetail,
                        onToggleBookPinned = viewModel::toggleBookPinned,
                        onToggleBookHidden = viewModel::toggleBookHidden,
                        onDownloadBook = { viewModel.downloadServerBook(it.book) },
                        onRemoveDownload = { viewModel.removeServerDownload(it.book) },
                        onMoveBookToTrash = viewModel::moveBookToTrash,
                        onRestoreBookFromTrash = viewModel::restoreBookFromTrash,
                        onPurgeBookFromTrash = viewModel::permanentlyDeleteBookFromTrash,
                        onEmptyTrash = viewModel::emptyTrash,
                        onRefreshDirectory = viewModel::refreshDirectory,
                        onSelectShelf = viewModel::selectShelf,
                        onSelectCategory = viewModel::selectCategory,
                        onCategoryScope = viewModel::setCategoryDirectOnly,
                        onOrganizeDevice = { id, kind -> organizing = id to kind },
                        onSelectTag = viewModel::selectTag,
                        onSetDirectoryModuleEnabled = viewModel::setDirectoryModuleEnabled,
                        onSetDirectorySort = viewModel::setDirectorySort,
                        onRenamePersonalLibrary = viewModel::renamePersonalLibrary,
                        onCreateShelf = viewModel::createShelf,
                        onUpdateShelf = viewModel::updateShelf,
                        onDeleteShelf = viewModel::deleteShelf,
                        onApplyDirectoryChange = viewModel::applyDirectoryChange,
                        onReorderDirectory = viewModel::reorderDirectory,
                        onLoadDiscoverableLibraries = viewModel::listDiscoverableLibraries,
                        onPreviewLibraryInvite = viewModel::previewLibraryInvite,
                        onJoinLibraryByInvite = viewModel::joinLibraryByInvite,
                        onJoinLibrary = viewModel::joinLibrary,
                    )
                }
                NavHost(
                    navController = navController,
                    startDestination = RootTab.LIBRARY.route,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = {
                        val target = targetState.destination.route
                        if (target == ROUTE_STORAGE || target == ROUTE_BOOK_DETAIL) {
                            slideInHorizontally(tween(240)) { it / 4 } + fadeIn(tween(200))
                        } else {
                            fadeIn(tween(150))
                        }
                    },
                    exitTransition = {
                        val target = targetState.destination.route
                        if (target == ROUTE_STORAGE || target == ROUTE_BOOK_DETAIL) {
                            slideOutHorizontally(tween(240)) { -it / 6 } + fadeOut(tween(180))
                        } else {
                            fadeOut(tween(150))
                        }
                    },
                    popEnterTransition = {
                        val initial = initialState.destination.route
                        if (initial == ROUTE_STORAGE || initial == ROUTE_BOOK_DETAIL) {
                            slideInHorizontally(tween(240)) { -it / 6 } + fadeIn(tween(180))
                        } else {
                            fadeIn(tween(150))
                        }
                    },
                    popExitTransition = {
                        val initial = initialState.destination.route
                        if (initial == ROUTE_STORAGE || initial == ROUTE_BOOK_DETAIL) {
                            slideOutHorizontally(tween(240)) { it / 4 } + fadeOut(tween(180))
                        } else {
                            fadeOut(tween(150))
                        }
                    },
                ) {
                    // The retained grid below the host supplies this destination.
                    composable(RootTab.LIBRARY.route) {}

                    composable(RootTab.SETTINGS.route) {
                        SettingsScreen(
                            state = state,
                            appLanguage = appLanguage,
                            onSetAppLanguage = onSetAppLanguage,
                            onOpenConnect = {
                                viewModel.clearConnectError()
                                showConnectSheet = true
                            },
                            onSyncNow = viewModel::syncNow,
                            onDiscardFailedSyncOps = viewModel::discardFailedSyncOps,
                            onSignOut = viewModel::logout,
                            onSetThemeMode = viewModel::setAppThemeMode,
                            onOpenSampleBook = viewModel::openSampleBook,
                            onOpenStorageManagement = {
                                navController.navigate(ROUTE_STORAGE) {
                                    launchSingleTop = true
                                }
                            },
                            onRefreshStorage = viewModel::refreshStorageSummary,
                            peekAvatar = { viewModel.peekAvatarBytes(state.connectedAccount, state.accountProfile) },
                            loadAvatar = { viewModel.loadAvatarBytes(state.connectedAccount, state.accountProfile) },
                        )
                    }

                    composable(ROUTE_STORAGE) {
                        StorageManagementScreen(
                            state = state,
                            peekCover = viewModel::peekCoverBytes,
                            loadCover = { item -> viewModel.loadCoverBytes(item) },
                            onRefresh = viewModel::refreshStorageSummary,
                            onClearServerCaches = viewModel::clearServerBookCaches,
                            onMoveDeviceBooksToTrash = viewModel::moveDeviceBooksToTrash,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_BOOK_DETAIL) {
                        val detailId = state.detailBookId
                        val detailBase = detailId?.let { state.resolveBookByStableId(it) }
                        if (detailBase != null) {
                            val detailItem = state.detailItem(detailBase)
                            val serverBook = (detailItem as? LibraryBookItem.Server)?.book
                            val activeLibrary = state.activeLibrary
                            val canManageShared = serverBook?.sharedLibraryId != null &&
                                activeLibrary?.id == serverBook.sharedLibraryId && activeLibrary.canManage
                            val canRead = state.canReadDetail(serverBook)
                            val canOrganize = state.activeLibrary == null &&
                                (detailItem.isDevice || (detailItem as? LibraryBookItem.Server)?.book?.isOwned == true)
                            val categoryPath = when (detailItem) {
                                is LibraryBookItem.Device -> state.deviceCatalogSnapshot.membership[detailItem.book.id]?.categoryPath.orEmpty()
                                is LibraryBookItem.Server -> detailItem.book.categoryPath
                            }
                            val tags = when (detailItem) {
                                is LibraryBookItem.Device -> state.deviceCatalogSnapshot.membership[detailItem.book.id]?.tags.orEmpty()
                                is LibraryBookItem.Server -> detailItem.book.tags
                            }
                            val isSharedDetail = serverBook?.sharedLibraryId != null
                            val detailLoading = detailBase is LibraryBookItem.Server &&
                                state.loadingDetailBookId == detailBase.book.id
                            val hasCachedDetail = detailBase !is LibraryBookItem.Server || if (isSharedDetail) {
                                state.sharedDetailVersions.isNotEmpty()
                            } else {
                                state.serverBookDetails.containsKey(detailBase.book.id)
                            }
                            BookDetailScreen(
                                item = detailItem,
                                coverIdentity = detailItem.coverIdentity(state.connectedAccount?.scopeKey),
                                categoryPath = categoryPath,
                                tags = tags,
                                canOrganize = canOrganize,
                                detailLoadFailed = detailBase is LibraryBookItem.Server &&
                                    state.detailLoadErrorBookId == detailBase.book.id,
                                detailLoading = detailLoading,
                                hasCachedDetail = hasCachedDetail,
                                sharedVersions = state.sharedDetailVersions,
                                sharedVisibilitySaving = state.sharedVisibilitySaving,
                                canRead = canRead,
                                onSelectVersion = viewModel::selectDetailVersion,
                                onChangeSharedVisibility = if (canManageShared && !state.sharedVisibilitySaving &&
                                    state.sharedDetailVersions.isNotEmpty() && detailBase is LibraryBookItem.Server && serverBook?.libraryBookId != null
                                ) {
                                    { work -> viewModel.changeSharedVisibility(detailBase, serverBook, work) }
                                } else null,
                                peekCover = viewModel::peekCoverBytes,
                                loadCover = { item -> viewModel.loadCoverBytes(item) },
                                onRetryLoadDetail = { viewModel.openBookDetail(detailBase) },
                                onShowToast = viewModel::showToast,
                                onOpenBook = { viewModel.openBook(detailItem) },
                                onSearchAuthor = { author ->
                                    viewModel.closeBookDetail()
                                    viewModel.setAuthorFilter(author)
                                },
                                onFilterSeries = { series ->
                                    viewModel.closeBookDetail()
                                    viewModel.setSeriesFilter(series)
                                },
                                onFilterCategory = { path ->
                                    viewModel.closeBookDetail()
                                    viewModel.selectCategory(path)
                                },
                                onFilterTag = { tag ->
                                    viewModel.closeBookDetail()
                                    viewModel.selectTag(tag)
                                },
                                onOrganize = if (canOrganize && detailItem is LibraryBookItem.Device) {
                                    { kind -> organizing = detailItem.book.id to kind }
                                } else null,
                                onTogglePin = { viewModel.toggleBookPinned(detailItem) },
                                onToggleHide = { viewModel.toggleBookHidden(detailItem) },
                                onDownload = if (detailItem is LibraryBookItem.Server && canRead) {
                                    { viewModel.downloadServerBook(detailItem.book) }
                                } else null,
                                onRemoveDownload = if (detailItem is LibraryBookItem.Server) {
                                    { viewModel.removeServerDownload(detailItem.book) }
                                } else null,
                                onMoveToTrash = { clearReadingData ->
                                    viewModel.moveBookToTrash(detailItem, clearReadingData)
                                },
                                onBack = { viewModel.closeBookDetail() },
                            )
                        } else if (detailId != null) {
                            LaunchedEffect(Unit) {
                                viewModel.closeBookDetail()
                            }
                        }
                    }
                }
            }

            if (showBottomBar) {
                BookdockBottomBar(
                    selectedTab = selectedTab,
                    hazeState = hazeState,
                    onSelectTab = { tab ->
                        if (currentRoute != tab.route) {
                            focusManager.clearFocus(force = true)
                            navController.navigate(tab.route) {
                                popUpTo(RootTab.LIBRARY.route) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
            }

            // Full-screen context menu overlay blurring underlying pages, top bar, and bottom bar.
            val activeContextMenu = contextMenuController.activeRequest
            if (activeContextMenu != null && state.activeReader == null) {
                BookdockContextMenuOverlay(
                    request = activeContextMenu,
                    hazeState = contextMenuHazeState,
                    isDismissing = contextMenuController.isDismissing,
                    onDismiss = contextMenuController::dismiss,
                    onRunAfterDismiss = contextMenuController::dismissAndRun,
                    onDismissFinished = contextMenuController::finishDismiss,
                )
            }

            // Full-screen reader overlay keeps the underlying NavHost back stack intact (mirrors iOS fullScreenCover).
            val activeReader = state.activeReader
            if (activeReader != null) {
                val themeAccount = state.connectedAccount
                ReaderScreen(
                    shareAuthor = state.accountProfile?.title ?: stringResource(R.string.reader_default_author),
                    loadShareAvatar = { viewModel.loadAvatarBytes(state.connectedAccount, state.accountProfile) },
                    session = activeReader,
                    appearance = state.appearance,
                    themeSource = remember(
                        state.appearance, activeReader.content.bookKey, state.connectedAccount,
                        state.accountReaderTheme, state.readerThemeGeneration,
                    ) {
                        val base = viewModel.prefs.buildThemeSource(
                            state.appearance, activeReader.content.bookKey, state.connectedAccount, state.accountReaderTheme,
                        )
                        val account = state.connectedAccount
                        val fontEntries = viewModel.readingResources.fontEntries()
                        val accountFonts = base.availableFonts.filterNot { it.startsWith("device-") }
                        val authorized = accountFonts.toSet()
                        val aliases = mutableMapOf<String, String>()
                        val slots = fontEntries.mapNotNull { entry ->
                            val ref = entry.accountResource ?: return@mapNotNull entry.id
                            if (account != null && ref.matches(account) && ref.id in authorized) {
                                aliases[entry.id] = ref.id
                                ref.id
                            } else {
                                null
                            }
                        }
                        val builtinCatalog = viewModel.readingResources.builtinCatalog()
                        val builtinIds = builtinCatalog
                            .filter { viewModel.readingResources.isBuiltinDownloaded(it) }
                            .map { it.id }
                        val builtinIdSet = builtinCatalog.map { it.id }.toSet()
                        val scopeKey = account?.scopeKey ?: "device"
                        val allCandidateIds = (slots + builtinIds + accountFonts + aliases.keys.sorted()).distinct()
                        val mergedFonts = app.bookdock.android.model.ReaderFontOrdering.orderedFontIds(
                            allCandidateIds,
                            viewModel.prefs.loadDeviceFontOrder(),
                            base.accountFontOrder,
                        )
                        val mergedHidden = mergedFonts.filterTo(mutableSetOf()) { id ->
                            val targetId = aliases[id] ?: id
                            val isServer = !targetId.startsWith("device-") && targetId !in builtinIdSet
                            if (isServer) {
                                targetId in base.hiddenFontIDs
                            } else {
                                viewModel.prefs.isFontHidden(scopeKey, targetId, isServer = false)
                            }
                        }
                        val localNames = fontEntries
                            .filter { it.accountResource == null }
                            .associate { it.id to it.name } +
                            builtinCatalog.associate { it.id to it.name }
                        base.copy(
                            availableFonts = mergedFonts,
                            hiddenFontIDs = mergedHidden,
                            availableFontNames = localNames + base.availableFontNames.filterKeys { !it.startsWith("device-") },
                            fontAliases = aliases,
                        )
                    },
                    themeGeneration = state.readerThemeGeneration,
                    deviceVault = viewModel.vault,
                    remoteStore = viewModel.remoteStore,
                    serverForSession = viewModel::currentServer,
                    onScheduleAnnotationFlush = viewModel::schedulePendingFlush,
                    loadCover = { item -> viewModel.loadCoverBytes(item) },
                    onUpdateAppearance = viewModel::updateAppearance,
                    onApplyThemePatch = viewModel::applyThemePatch,
                    onSelectPreset = viewModel::selectReaderPreset,
                    onCreatePreset = viewModel::createReaderPreset,
                    onDeletePreset = viewModel::deleteReaderPreset,
                    onSetBookOverride = viewModel::setBookAppearanceOverride,
                    loadThemeResource = { kind, id, cacheOnly ->
                        viewModel.loadReaderThemeResource(themeAccount, kind, id, cacheOnly)
                    },
                    fontController = remember(
                        themeAccount,
                        state.accountProfile?.role,
                        state.accountReaderTheme?.allowUserResourceUpload,
                    ) {
                        val isOwner = state.accountProfile?.role == "owner"
                        val canUpload = themeAccount != null &&
                            (isOwner || (state.accountReaderTheme?.allowUserResourceUpload ?: true))
                        app.bookdock.android.ui.reader.ReaderFontController(
                            store = viewModel.readingResources,
                            prefs = viewModel.prefs,
                            orderSync = viewModel.readingOrderSync,
                            orderScope = themeAccount?.scopeKey ?: "device",
                            canManageServerResources = themeAccount != null,
                            canUploadServerResources = canUpload,
                            isOwner = isOwner,
                            onImportDeviceFont = { uri -> viewModel.importDeviceFont(uri) },
                            onUploadDeviceFont = { id -> viewModel.uploadDeviceFont(id) },
                            onDeleteFonts = { targets -> viewModel.deleteFonts(targets.map { it.id }) },
                            onExportFonts = { targets -> viewModel.exportFontsToShareFile(targets) },
                            onUpdateAccountFontPreference = viewModel::updateAccountFontPreference,
                            onReorderAccountFonts = viewModel::updateAccountFontOrder,
                            onLocalFontsChanged = viewModel::notifyLocalFontsChanged,
                        )
                    },
                    onRelocate = viewModel::onReaderRelocate,
                    onReady = viewModel::onReaderReady,
                    onRenderProcessGone = viewModel::onRenderProcessGone,
                    onConsumeRemoteSync = viewModel::consumePendingRemoteSync,
                    loadSearchHistory = viewModel.prefs::loadReaderSearchHistory,
                    saveSearchHistory = viewModel.prefs::saveReaderSearchHistory,
                    loadHighlightMemory = viewModel.prefs::loadHighlightMemory,
                    saveHighlightMemory = viewModel.prefs::saveHighlightMemory,
                    loadNoteSort = viewModel.prefs::loadNoteSort,
                    saveNoteSort = viewModel.prefs::saveNoteSort,
                    onRetryOpen = viewModel::retryOpenReader,
                    onClose = viewModel::closeReader,
                )
            }

            if (showConnectSheet) {
                ServerConnectSheet(
                    connecting = state.connecting,
                    errorMessage = state.connectError,
                    onDismiss = { showConnectSheet = false },
                    onSubmit = { address, username, password ->
                        viewModel.connect(address, username, password) {
                            showConnectSheet = false
                        }
                    },
                )
            }

            AnimatedVisibility(
                visible = state.toastMessage != null,
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                BookdockToastBanner(
                    message = state.toastMessage.orEmpty(),
                    onDismiss = viewModel::dismissToast,
                    actionLabel = state.toastActionLabel,
                    onAction = viewModel::invokeToastAction,
                )
            }
        }
        }
    }
}

@Composable
internal fun BookdockBottomBar(
    selectedTab: RootTab,
    onSelectTab: (RootTab) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) {
    val colors = BookdockTheme.colors
    val frostStyle = bookdockFrostStyle()
    val surfaceModifier = if (hazeState != null) {
        Modifier.hazeEffect(
            state = hazeState,
            style = frostStyle,
        )
    } else {
        Modifier.background(colors.glassSurface)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(surfaceModifier),
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(54.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            RootTab.entries.forEach { tab ->
                val selected = selectedTab == tab
                val icon = when (tab) {
                    RootTab.LIBRARY -> if (selected) {
                        Icons.AutoMirrored.Filled.LibraryBooks
                    } else {
                        Icons.AutoMirrored.Outlined.LibraryBooks
                    }
                    RootTab.SETTINGS -> if (selected) {
                        Icons.Filled.Settings
                    } else {
                        Icons.Outlined.Settings
                    }
                }
                val label = when (tab) {
                    RootTab.LIBRARY -> R.string.tab_library
                    RootTab.SETTINGS -> R.string.tab_settings
                }
                val tint = if (selected) colors.ink else colors.inkSecondary

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelectTab(tab) },
                        )
                        .semantics { this.selected = selected },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(21.dp),
                    )
                    Text(
                        text = stringResource(label),
                        fontSize = 10.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = tint,
                    )
                }
            }
        }
    }
}
