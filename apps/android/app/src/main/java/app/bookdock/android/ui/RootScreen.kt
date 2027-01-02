@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.bookdock.android.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

import app.bookdock.android.data.server.cachedMetadataConfiguration
import app.bookdock.android.data.server.cachedPersonalMetadataSources
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Settings
import app.bookdock.android.ui.archive.ArchiveBooksListScreen
import app.bookdock.android.ui.archive.ArchiveScreen
import app.bookdock.android.ui.archive.ArchiveStatsDetailScreen
import app.bookdock.android.ui.archive.BookArchiveScreen
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import app.bookdock.android.data.server.cachedPersonalSourceIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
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
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.ServerLibrary
import androidx.compose.ui.draw.clip
import app.bookdock.android.ui.components.BookdockContextMenuController
import app.bookdock.android.ui.components.BookdockContextMenuOverlay
import app.bookdock.android.ui.components.BookdockToastBanner
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.bookdockFrostStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.bookdock.android.ui.library.BookDetailScreen
import app.bookdock.android.ui.library.inVersionNumberOrder
import app.bookdock.android.ui.library.versionLabel
import app.bookdock.android.ui.library.BookDownloadSheet
import app.bookdock.android.ui.library.BookMetadataEditSheet
import app.bookdock.android.ui.library.BookShareSheet
import app.bookdock.android.model.BookExportTarget
import app.bookdock.android.model.BookShareContext
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.ui.library.BookClassificationSheet
import app.bookdock.android.data.device.DeviceCatalogMembership
import app.bookdock.android.ui.library.LibraryScreen
import app.bookdock.android.ui.library.rememberShelfMenu
import app.bookdock.android.ui.interactions.DiscussionTarget
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.ui.reader.ReaderScreen
import app.bookdock.android.ui.settings.ServerConnectSheet
import app.bookdock.android.ui.settings.SettingsScreen
import app.bookdock.android.ui.settings.StorageManagementScreen
import app.bookdock.android.ui.theme.BookdockTheme

internal enum class RootTab {
    LIBRARY,
    ARCHIVE,
    SETTINGS,
}

internal const val MIN_REFRESH_INDICATOR_MS = 450L

@Composable
internal fun TabReselectionEffect(events: Flow<Unit>?, action: suspend CoroutineScope.() -> Unit) {
    val latestAction by rememberUpdatedState(action)
    LaunchedEffect(events) {
        var running: Job? = null
        events?.collect {
            // A second tap during the animation must not turn into a queued refresh.
            if (running?.isActive != true) running = launch(block = latestAction)
        }
    }
}

// The root tabs live outside the NavHost, which starts on this placeholder destination and
// owns pushed detail/subpage transitions above the selected tab.
private const val ROUTE_TABS = "tabs"

private const val ROUTE_STORAGE = "storage"
private const val ROUTE_THIRD_PARTY_SERVICES = "third_party_services"
private const val ROUTE_TTS = "tts"
private const val ROUTE_AI = "ai"
private const val ROUTE_DICTIONARIES = "dictionaries"
private const val ROUTE_TOC_RULES = "toc_rules"
private const val ROUTE_REPLACEMENTS = "replacements"
private const val ROUTE_ABOUT = "about"
private const val ROUTE_LICENSES = "licenses"
private const val ROUTE_BOOK_DETAIL = "book_detail"
private const val ROUTE_BOOK_ARCHIVE = "book_archive"
private const val ROUTE_ARCHIVE_STATS = "archive_stats"
private const val ROUTE_ARCHIVE_BOOKS = "archive_books"
private const val ROUTE_PROFILE = "profile"
private const val ROUTE_ACCOUNT_PROFILE = "account_profile"
private const val ROUTE_NOTIFICATIONS = "notifications"
private const val ROUTE_ALL_REVIEWS = "all_reviews"
private const val ROUTE_LIBRARY_ACTIVITY = "library_activity"
private data class AllReviewsNavTarget(
    val bookVersionId: String,
    val initialContext: app.bookdock.android.model.InstanceReviewContext?,
    val sharedLibraryId: String? = null,
    val sharedLibraryBookId: String? = null,
)

private const val ROUTE_DISCUSSION = "discussion"

private fun NavHostController.openArchive(target: app.bookdock.android.model.BookArchiveTarget) {
    navigate(ROUTE_BOOK_ARCHIVE) { launchSingleTop = true }
    currentBackStackEntry?.savedStateHandle?.set("archiveTarget", target)
}

@Composable
private fun TabNavHost(
    controller: NavHostController,
    graph: NavGraphBuilder.() -> Unit,
    modifier: Modifier = Modifier,
) {
    NavHost(
        navController = controller,
        startDestination = ROUTE_TABS,
        modifier = modifier.fillMaxSize(),
        enterTransition = {
            if (targetState.destination.route != ROUTE_TABS) {
                slideInHorizontally(tween(260)) { it }
            } else {
                fadeIn(tween(150))
            }
        },
        exitTransition = {
            if (targetState.destination.route != ROUTE_TABS) {
                slideOutHorizontally(tween(260)) { -it / 3 } + fadeOut(tween(220), targetAlpha = 0.88f)
            } else {
                fadeOut(tween(150))
            }
        },
        popEnterTransition = {
            if (initialState.destination.route != ROUTE_TABS) {
                slideInHorizontally(tween(260)) { -it / 3 } + fadeIn(tween(220), initialAlpha = 0.88f)
            } else {
                fadeIn(tween(150))
            }
        },
        popExitTransition = {
            if (initialState.destination.route != ROUTE_TABS) {
                slideOutHorizontally(tween(260)) { it }
            } else {
                fadeOut(tween(150))
            }
        },
    ) { graph() }
}

// Keep the projection alive across tabs, without keying it on unrelated settings or sync status.
@Composable
private fun rememberVisibleBooks(state: AppUiState): List<LibraryBookItem> = with(state) {
    remember(
        connectedAccount, activeLibrary, personalLibrary?.id, viewingTrash,
        deviceBooks, serverBooks, trashedDeviceBooks, trashedServerBooks, serverSearchBooks,
        deviceCatalogSnapshot, deviceCatalogUnavailable, categoryDirectOnly, selectedShelfId, selectedCategoryPath, selectedTagName,
        catalogVisibility, cachedCatalogVisibility, visibilityLoadedLibraryId, showsHiddenBooks,
        localServerProgress, downloadedBookIds, sourceFilter, formatFilter, readStatusFilter, searchQuery, fullLibrarySearch,
        authorFilter, seriesFilter, effectiveSortField, effectiveSortOrder,
    ) { visibleBooks }
}

@Composable
fun RootScreen(
    viewModel: AppViewModel,
    appLanguage: AppLanguage,
    onSetAppLanguage: (AppLanguage) -> Unit,
    onLibraryFrame: (Boolean) -> Unit,
) {
    val state by viewModel.state.collectAsState()
    var selectedTab by rememberSaveable { mutableStateOf(RootTab.LIBRARY) }
    val reselections = remember { RootTab.entries.associateWith { MutableSharedFlow<Unit>(extraBufferCapacity = 1) } }
    // Root tabs mirror iOS TabView: each tab owns an independent navigation stack and all tab
    // layers stay composed, with only the selected one placed. Switching tabs swaps stacks in one
    // frame and preserves every tab's pushed pages and state.
    val libraryNavController = rememberNavController()
    val archiveNavController = rememberNavController()
    val settingsNavController = rememberNavController()
    val activeNavController = when (selectedTab) {
        RootTab.LIBRARY -> libraryNavController
        RootTab.ARCHIVE -> archiveNavController
        RootTab.SETTINGS -> settingsNavController
    }
    val navController = activeNavController
    val navBackStackEntry by activeNavController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_TABS
    val libraryActive = currentRoute == ROUTE_TABS && selectedTab == RootTab.LIBRARY
    // Only the active tab's NavHost may consume back events; inactive stacks stay composed.
    val libraryDispatcher = rememberNavigationEventDispatcherOwner(enabled = selectedTab == RootTab.LIBRARY)
    val archiveDispatcher = rememberNavigationEventDispatcherOwner(enabled = selectedTab == RootTab.ARCHIVE)
    val settingsDispatcher = rememberNavigationEventDispatcherOwner(enabled = selectedTab == RootTab.SETTINGS)
    val focusManager = LocalFocusManager.current
    val navBarBottom = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding()
    var librarySelectingBooks by remember { mutableStateOf(false) }
    BackHandler(
        enabled = currentRoute == ROUTE_TABS && selectedTab != RootTab.LIBRARY && state.activeReader == null,
    ) {
        selectedTab = RootTab.LIBRARY
    }
    // Match iOS: the tab bar stays visible on pushed pages except book detail and discussion.
    val showBottomBar = currentRoute != ROUTE_BOOK_DETAIL && currentRoute != ROUTE_DISCUSSION &&
        !(selectedTab == RootTab.LIBRARY && librarySelectingBooks)
    // Animate the bar and the content inset together so pop transitions do not snap (mirrors
    // the system tab bar reveal on iOS 18); 240ms matches the NavHost push/pop duration.
    val bottomBarPadding by animateDpAsState(
        targetValue = if (showBottomBar) 50.dp + navBarBottom else 0.dp,
        animationSpec = tween(240),
        label = "bottomBarPadding",
    )
    val hazeState = rememberHazeState()
    val contextMenuHazeState = rememberHazeState()
    val contextMenuController = remember { BookdockContextMenuController() }
    var showConnectSheet by rememberSaveable { mutableStateOf(false) }
    var activityLibraryTarget by remember { mutableStateOf<ServerLibrary?>(null) }
    var allReviewsTarget by remember { mutableStateOf<AllReviewsNavTarget?>(null) }
    fun NavHostController.openProfile(author: InteractionAuthor? = null) {
        navigate(ROUTE_PROFILE)
        currentBackStackEntry?.savedStateHandle?.set("author", author)
    }

    fun NavHostController.openDiscussion(target: DiscussionTarget, focusCommentId: String? = null, likesTab: Boolean = false) {
        navigate(ROUTE_DISCUSSION)
        currentBackStackEntry?.savedStateHandle?.set("discussion", Triple(target, focusCommentId, likesTab))
    }
    LaunchedEffect(state.connectedAccount) {
        if (state.connectedAccount != null) {
            viewModel.refreshUnreadNotifications()
            viewModel.refreshProfilePreferences()
            viewModel.refreshSettingsExtras()
        }
    }
    LaunchedEffect(state.pendingWidgetDeepLink) {
        val link = state.pendingWidgetDeepLink ?: return@LaunchedEffect
        viewModel.consumePendingWidgetDeepLink()
        when (link) {
            app.bookdock.android.widget.BookDockDeepLink.Archive,
            app.bookdock.android.widget.BookDockDeepLink.ArchiveGoals,
            -> {
                selectedTab = RootTab.ARCHIVE
            }
            is app.bookdock.android.widget.BookDockDeepLink.ArchiveStats -> {
                selectedTab = RootTab.ARCHIVE
                if (!link.scope.isNullOrBlank()) {
                    viewModel.setArchiveStatsRange(app.bookdock.android.model.ArchiveStatsRange.fromValue(link.scope))
                }
                archiveNavController.navigate(ROUTE_ARCHIVE_STATS) { launchSingleTop = true }
            }
            is app.bookdock.android.widget.BookDockDeepLink.Book -> Unit
        }
    }
    var organizing by remember(state.directorySession, state.sourceFilter, state.viewingTrash) { mutableStateOf<Pair<String, DirectoryKind>?>(null) }
    val archiveCover: app.bookdock.android.ui.archive.ArchiveCover = { stat, book, modifier ->
        app.bookdock.android.ui.archive.ArchiveCoverImage(
            stat, book, modifier, state.connectedAccount?.scopeKey,
            { item -> viewModel.peekCoverBytes(item) }, viewModel::loadArchiveCover,
        )
    }
    val shelfMenu = rememberShelfMenu(viewModel, state.directorySession)
    organizing?.let { (id, kind) ->
        val initial = remember(id) { state.deviceCatalogSnapshot.membership[id] ?: DeviceCatalogMembership() }
        BookClassificationSheet(state, initial, kind, viewModel::refreshDirectory, { viewModel.saveDeviceMembership(id, it) }) {
            organizing = null
        }
    }
    val libraryGridState = rememberLazyGridState()
    SideEffect { viewModel.onRootTabChanged(selectedTab) }
    LaunchedEffect(selectedTab, currentRoute, state.activeReader != null) {
        contextMenuController.dismissImmediately()
    }

    LaunchedEffect(state.detailBookId) {
        val hasDetail = state.detailBookId != null
        val onDetailRoute = navController.currentDestination?.route == ROUTE_BOOK_DETAIL
        if (hasDetail && !onDetailRoute && currentRoute != ROUTE_BOOK_ARCHIVE) {
            navController.navigate(ROUTE_BOOK_DETAIL) {
                launchSingleTop = true
            }
        } else if (!hasDetail && onDetailRoute) {
            navController.popBackStack()
        }
    }

    val visibleBooks = rememberVisibleBooks(state)
    val libraryReady = libraryActive && state.activeReader == null &&
        !state.awaitingLibraryContent(visibleBooks.isNotEmpty())
    LaunchedEffect(libraryReady, visibleBooks.isNotEmpty()) {
        if (libraryReady) {
            androidx.compose.runtime.withFrameNanos { }
            onLibraryFrame(visibleBooks.isNotEmpty())
        }
    }
    val recentCandidate = remember(visibleBooks, state.connectedAccount, state.activeLibrary, state.sourceFilter, state.viewingTrash) {
        state.recentWarmupCandidate(visibleBooks)
    }
    val warmupBook = if (state.activeReader == null && !showConnectSheet &&
        (libraryActive || currentRoute == ROUTE_BOOK_DETAIL)
    ) {
        if (state.detailBookId != null) state.detailWarmupCandidate() else recentCandidate
    } else null
    LaunchedEffect(state.connectedAccount, state.activeReader != null, warmupBook?.id, warmupBook?.revisionId) {
        // Keep any matching in-flight warmup alive while an explicit open joins it.
        if (state.activeReader == null) viewModel.setReaderWarmupCandidate(warmupBook)
    }

    fun tabNavGraph(navController: NavHostController, tab: RootTab): NavGraphBuilder.() -> Unit = {
                    fun openProfile(author: InteractionAuthor?) = navController.openProfile(author)
                    fun openDiscussion(target: DiscussionTarget, focusCommentId: String? = null, likesTab: Boolean = false) =
                        navController.openDiscussion(target, focusCommentId, likesTab)

                    // Root tabs render below the host; this entry is the settled base for pushes.
                    composable(ROUTE_TABS) {}

                    composable(ROUTE_ARCHIVE_STATS) {
                        LaunchedEffect(selectedTab, state.archiveStatsRevision) {
                            if (selectedTab == tab) viewModel.loadArchiveStats()
                        }
                        ArchiveStatsDetailScreen(
                            cover = archiveCover,
                            state = state,
                            resolveBook = { stat ->
                                state.resolveBookByStableId((if (stat.isDevice) "device:" else "server:") + stat.bookId)
                            },
                            onSelectRange = viewModel::setArchiveStatsRange,
                            onSelectPeriodOffset = viewModel::setArchivePeriodOffset,
                            onSaveSummaryCards = viewModel::setArchiveSummaryCards,
                            onResetSummaryCards = viewModel::resetArchiveSummaryCards,
                            onSetSummaryComparison = viewModel::setArchiveSummaryComparison,
                            onSelectDay = viewModel::setArchiveSelectedDay,
                            onRetryStats = viewModel::loadArchiveStats,
                            onRetryComparison = viewModel::loadArchiveComparison,
                            onOpenArchiveStat = { stat ->
                                navController.openArchive(app.bookdock.android.model.BookArchiveTarget.fromStat(stat).copy(accountScope = state.connectedAccount?.scopeKey))
                            },

                            onOpenTagBooks = { tag ->
                                viewModel.updateArchiveBookQuery(app.bookdock.android.model.ArchiveBookQuery(tag = tag), immediate = true)
                                navController.navigate(ROUTE_ARCHIVE_BOOKS) { launchSingleTop = true }
                            },
                            onOpenBookArchive = { book ->
                                navController.openArchive(app.bookdock.android.model.BookArchiveTarget.fromLibraryItem(book).copy(accountScope = state.connectedAccount?.scopeKey))
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_ARCHIVE_BOOKS) {
                        ArchiveBooksListScreen(
                            state = state,
                            resolveBook = { stat ->
                                state.resolveBookByStableId((if (stat.isDevice) "device:" else "server:") + stat.bookId)
                            },
                            cover = archiveCover,
                            onQueryChange = { query -> viewModel.updateArchiveBookQuery(query) },
                            onRefreshQuery = viewModel::refreshArchiveBooksList,
                            onOpenBookArchive = { book ->
                                navController.openArchive(app.bookdock.android.model.BookArchiveTarget.fromLibraryItem(book).copy(accountScope = state.connectedAccount?.scopeKey))
                            },
                            onOpenArchiveStat = { stat ->
                                navController.openArchive(app.bookdock.android.model.BookArchiveTarget.fromStat(stat).copy(accountScope = state.connectedAccount?.scopeKey))
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_BOOK_ARCHIVE) { entry ->
                        val target = entry.savedStateHandle.get<app.bookdock.android.model.BookArchiveTarget>("archiveTarget")?.takeIf {
                            it.isDevice || (it.accountScope != null && it.accountScope == state.connectedAccount?.scopeKey)
                        }
                        if (target == null) {
                            LaunchedEffect(Unit) {
                                if (navController.currentDestination?.route == ROUTE_BOOK_ARCHIVE) navController.popBackStack()
                            }
                        } else {
                            val loaded = state.archiveOwner == target
                            val libraryBook = state.resolveBookByStableId(target.stableId)
                            val imageStore = remember(target.stableId) { viewModel.archiveIdeaImages(target) }
                            var showBookExport by remember(target.stableId) { mutableStateOf(false) }
                            var showLocator by remember(target.stableId) { mutableStateOf(false) }
                            val canLink = when {
                                target.isDevice && target.imported && libraryBook == null -> true
                                !target.isDevice && (target.imported || !target.sourceAvailable || libraryBook == null) && state.connectedAccount != null -> true
                                else -> false
                            }
                            if (showBookExport) {
                                app.bookdock.android.ui.archive.ArchiveDataExportSheet(
                                    isConnected = state.connectedAccount != null,
                                    bookTarget = target,
                                    onExport = viewModel::exportArchiveData,
                                    onDismiss = { showBookExport = false },
                                )
                            }
                            if (showLocator) {
                                app.bookdock.android.ui.archive.ArchiveLocatorSheet(
                                    archiveId = target.bookId,
                                    initialTitle = target.title,
                                    isLocal = target.isDevice,
                                    cover = archiveCover,
                                    onSearchTargets = viewModel::searchLocatorTargets,
                                    onComputeReport = viewModel::computeLocatorReport,
                                    onMount = viewModel::mountArchiveTarget,
                                    onMounted = {
                                        navController.popBackStack()
                                    },
                                    onDismiss = { showLocator = false },
                                )
                            }
                            BookArchiveScreen(
                                target = target,
                                cover = archiveCover,
                                entry = state.archiveBooks.firstOrNull { it.bookId == target.bookId && it.isDevice == target.isDevice }
                                    ?: state.archiveListBooks.firstOrNull { it.bookId == target.bookId && it.isDevice == target.isDevice },
                                onRead = { libraryBook?.let { viewModel.openBook(it) } },
                                onDetail = if (libraryBook == null || state.detailBookId != null) null else ({
                                    viewModel.openBookDetail(libraryBook)
                                    navController.navigate(ROUTE_BOOK_DETAIL) { launchSingleTop = true }
                                }),
                                libraryBook = libraryBook,
                                canMutateNotes = loaded && !state.archiveBookNotesLoading && state.archiveBookNotesError == null,
                                canClearArchive = loaded && !state.archiveBookNotesBusy,
                                imageStore = imageStore,
                                initialNoteSort = remember { viewModel.archiveNoteSortInitial() },
                                onSaveNoteSort = viewModel::saveArchiveNoteSort,
                                detail = state.archiveBookDetail.takeIf { loaded },
                                loading = !loaded || state.archiveBookDetailLoading,
                                errorMessage = state.archiveBookDetailError.takeIf { loaded },
                                active = selectedTab == tab && navController.currentBackStackEntryAsState().value == entry,
                                onLoad = { viewModel.loadBookArchive(target, libraryBook) },
                                onReloadDetail = { viewModel.loadBookArchive(target, libraryBook, force = true) },
                                onAddTime = { input, requestId ->
                                    if (libraryBook != null) viewModel.addRetroactiveReadingTime(libraryBook, input, requestId)
                                    else Result.failure(IllegalStateException("Book not in library"))
                                },
                                onUpdateSession = { session, input -> viewModel.updateArchiveSession(target, libraryBook, session, input) },
                                onLoadChapters = { viewModel.loadBookChaptersForProgress(target.bookId, target.isDevice) },
                                onDeleteSession = { sessionId ->
                                    if (libraryBook != null) viewModel.deleteArchiveSession(libraryBook, sessionId)
                                    else Result.failure(IllegalStateException("Book not in library"))
                                },
                                onAddCompletion = { completedAt ->
                                    if (libraryBook != null) viewModel.addArchiveCompletion(libraryBook, completedAt)
                                    else Result.failure(IllegalStateException("Book not in library"))
                                },
                                onDeleteCompletion = { completionId ->
                                    if (libraryBook != null) viewModel.deleteArchiveCompletion(libraryBook, completionId)
                                    else Result.failure(IllegalStateException("Book not in library"))
                                },
                                onUpdateCompletion = { completion, completedAtMs -> viewModel.updateArchiveCompletionDate(target, libraryBook, completion, completedAtMs) },
                                bookCardOrder = state.bookSummaryCardOrder,
                                enabledBookCards = state.enabledBookSummaryCards,
                                onSaveBookCards = viewModel::setBookSummaryCards,
                                onResetBookCards = viewModel::resetBookSummaryCards,
                                sessionsLoadingMore = state.archiveBookSessionsLoadingMore,
                                onLoadMoreSessions = { viewModel.loadMoreArchiveBookSessions(target) },
                                onClearScope = { scope -> viewModel.clearArchiveData(target, scope) },
                                marks = if (loaded) state.archiveBookMarks else emptyList(),
                                reviews = if (loaded) state.archiveBookReviews else emptyList(),
                                notesLoading = !loaded || state.archiveBookNotesLoading,
                                notesError = state.archiveBookNotesError.takeIf { loaded },
                                notesBusy = state.archiveBookNotesBusy,
                                notesMutationError = state.archiveBookNotesMutationError.takeIf { loaded },
                                notesRevisionId = state.archiveBookNotesRevisionId,
                                onRetryNotes = { viewModel.loadArchiveBookNotes(target) },
                                onDeleteMarks = { marks -> viewModel.deleteArchiveBookMarks(target, marks) },
                                onBatchDeleteMarks = { marks, done -> viewModel.deleteArchiveBookMarks(target, marks, done) },
                                onSaveEditedMark = { mark -> viewModel.editArchiveBookMark(mark, target, imageStore) },
                                onLoadIdeaSharing = viewModel::loadIdeaSharingForEdit,
                                onDeleteReview = { review -> viewModel.deleteArchiveBookReview(review.id, target) },
                                onOpenBookAtCfi = { cfi ->
                                    libraryBook?.let { viewModel.openBookAtCfi(it, cfi, state.archiveBookNotesRevisionId.ifBlank { null }) }
                                },
                                onOpenIdeaDetail = { mark ->
                                    val dest = if (!target.isDevice && state.connectedAccount != null) {
                                        DiscussionTarget.Idea(
                                            id = mark.id,
                                            revisionId = state.archiveBookNotesRevisionId.ifBlank { null },
                                            bookVersionId = target.bookId,
                                            workTitle = target.title,
                                        )
                                    } else {
                                        DiscussionTarget.LocalIdea(markId = mark.id)
                                    }
                                    openDiscussion(dest)
                                    navController.currentBackStackEntry?.savedStateHandle?.set("archiveTarget", target)
                                },
                                onOpenReviewDetail = if (!target.isDevice && state.connectedAccount != null) {
                                    { review -> openDiscussion(DiscussionTarget.Review(review.id)) }
                                } else null,
                                onShowToast = viewModel::showToast,
                                onOpenExport = { showBookExport = true },
                                onOpenLink = if (canLink) ({ showLocator = true }) else null,
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }

                    composable(ROUTE_ABOUT) {
                        app.bookdock.android.ui.settings.AboutSettingsScreen(
                            serverVersion = if (state.isConnected) state.serverVersion else null,
                            onOpenLicenses = {
                                navController.navigate(ROUTE_LICENSES) { launchSingleTop = true }
                            },
                            onShowToast = viewModel::showToast,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_LICENSES) {
                        app.bookdock.android.ui.settings.LicensesScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_PROFILE) { entry ->
                        val targetAuthor = entry.savedStateHandle.get<InteractionAuthor>("author")
                        val targetUserId = targetAuthor?.id ?: state.connectedAccount?.userId
                        val isOwn = targetAuthor == null || targetAuthor.id == state.connectedAccount?.userId
                        val isLocal = isOwn && state.connectedAccount == null
                        val localReading = remember(state.deviceBooks) {
                            state.deviceBooks
                                .filter { it.deletedAtMs == null && (it.readStatus == "reading" || (it.progressPercent > 0.0 && it.readStatus != "finished")) }
                                .sortedByDescending { it.lastReadAtMs ?: 0L }
                                .take(6)
                                .map { LibraryBookItem.Device(it) }
                        }
                        var trash by remember(state.directorySession) { mutableStateOf<LibraryBookItem?>(null) }
                        var upload by remember(state.directorySession) { mutableStateOf<LibraryBookItem.Device?>(null) }
                        trash?.let { app.bookdock.android.ui.library.BookTrashConfirmation(it, viewModel::moveBookToTrash) { trash = null } }
                        upload?.let { app.bookdock.android.ui.library.BookUploadConfirmation(it, { id -> viewModel.migrateDeviceBook(id) }) { upload = null } }
                        app.bookdock.android.ui.profile.ProfileScreen(
                            isOwnProfile = isOwn,
                            isLocalMode = isLocal,
                            userId = targetUserId,
                            initialAuthor = targetAuthor,
                            localDisplayName = state.localProfile.displayName.ifBlank { stringResource(R.string.profile_default_reader) },
                            localBio = state.localProfile.bio,
                            localAvatarBytes = state.localAvatarBytes,
                            loadLocalSummary = viewModel::loadLocalProfileSummary,
                            localBooks = state.deviceBooks,
                            readerOpen = state.activeReader != null,
                            showHidden = state.showsHiddenBooks,
                            localReadingBooks = localReading,
                            loadLocalReviews = viewModel::loadAllLocalReviews,
                            loadProfile = viewModel::loadReaderProfile,
                            peekProfile = viewModel::peekReaderProfile,
                            loadActivity = viewModel::loadPersonalActivity,
                            peekActivity = viewModel::peekPersonalActivity,
                            loadAvatarBytes = viewModel::loadAvatarByKey,
                            peekCover = viewModel::peekCoverBytes,
                            loadCover = viewModel::loadCoverBytes,
                            resolveServerBook = { readingBook ->
                                state.resolveBookByStableId("server:${readingBook.id}")
                                    ?: LibraryBookItem.Server(
                                        ServerBook(
                                            id = readingBook.id,
                                            title = readingBook.title,
                                            authors = listOfNotNull(readingBook.author),
                                            format = readingBook.format,
                                            coverKey = readingBook.coverKey,
                                            progressPercent = readingBook.progress,
                                        ),
                                    )
                            },
                            showcaseCard = if (isOwn) { item, onTap ->
                                val identity = item.coverIdentity(state.connectedAccount?.scopeKey)
                                val personal = item !is LibraryBookItem.Server || item.book.sharedLibraryId == null
                                val transfer = (item as? LibraryBookItem.Device)?.let { state.activeUploadFor(it.book.id) }
                                app.bookdock.android.ui.library.BookGridCard(
                                    item = item,
                                    coverIdentity = identity,
                                    displayMode = state.coverDisplayMode,
                                    modifier = Modifier.width(244.dp),
                                    isHighlighted = false,
                                    isDownloading = item is LibraryBookItem.Server && item.book.id in state.downloadingBookIds,
                                    canOrganize = personal,
                                    canUploadToServer = state.allowsServerUpload && transfer == null,
                                    peekCover = viewModel::peekCoverBytes,
                                    loadCover = viewModel::loadCoverBytes,
                                    onOpen = onTap,
                                    onOpenDetail = onTap,
                                    onOrganize = if (item is LibraryBookItem.Device) ({ kind -> organizing = item.book.id to kind }) else null,
                                    shelfMenu = if (personal) shelfMenu else null,
                                    onTogglePin = if (personal) ({ viewModel.toggleBookPinned(item) }) else null,
                                    onToggleHide = if (personal) ({ viewModel.toggleBookHidden(item) }) else null,
                                    onMoveToTrash = if (personal) ({ trash = item }) else null,
                                    onDownload = if (item is LibraryBookItem.Server) ({ viewModel.downloadServerBook(item.book) }) else null,
                                    onRemoveDownload = if (item is LibraryBookItem.Server) ({ viewModel.removeServerDownload(item.book) }) else null,
                                    onUploadToServer = if (item is LibraryBookItem.Device) ({ upload = item }) else null,
                                    compactCard = { bytes ->
                                        app.bookdock.android.ui.profile.ShowcaseBookCard(
                                            item = item,
                                            title = item.title,
                                            author = item.displayAuthor.orEmpty(),
                                            progress = item.progressPercent,
                                            accountScopeKey = state.connectedAccount?.scopeKey,
                                            peekCover = null,
                                            loadCover = null,
                                            onClick = null,
                                            overrideCoverBytes = bytes,
                                        )
                                    },
                                )
                            } else null,
                            accountScopeKey = state.connectedAccount?.scopeKey,
                            onOpenAccountSettings = {
                                navController.navigate(ROUTE_ACCOUNT_PROFILE) { launchSingleTop = true }
                            },
                            onOpenBook = { book ->
                                viewModel.openBookDetail(book)
                                navController.navigate(ROUTE_BOOK_DETAIL) { launchSingleTop = true }
                            },
                            onOpenServerBook = { readingBook ->
                                val resolved = state.resolveBookByStableId("server:${readingBook.id}")
                                    ?: LibraryBookItem.Server(
                                        ServerBook(
                                            id = readingBook.id,
                                            title = readingBook.title,
                                            authors = listOfNotNull(readingBook.author),
                                            format = readingBook.format,
                                            coverKey = readingBook.coverKey,
                                            progressPercent = readingBook.progress,
                                        ),
                                    )
                                viewModel.openBookDetail(resolved)
                                navController.navigate(ROUTE_BOOK_DETAIL) { launchSingleTop = true }
                            },
                            onOpenDiscussion = { dest ->
                                openDiscussion(dest)
                            },
                            onOpenAuthor = ::openProfile,
                            onShowToast = viewModel::showToast,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_ACCOUNT_PROFILE) {
                        val signedIn = state.connectedAccount != null
                        key(state.connectedAccount) {
                            app.bookdock.android.ui.settings.AccountProfileScreen(
                                isSignedIn = signedIn,
                                initialName = if (signedIn) state.accountProfile?.username.orEmpty() else state.localProfile.displayName,
                                initialBio = if (signedIn) state.accountProfile?.bio.orEmpty() else state.localProfile.bio,
                                initialAvatarKey = if (signedIn) state.accountProfile?.avatarKey else null,
                                localAvatarBytes = if (signedIn) null else state.localAvatarBytes,
                                privacyPrefs = state.profilePreferences,
                                loadAvatarBytes = viewModel::loadAvatarByKey,
                                onSaveProfile = viewModel::saveProfile,
                                onUploadAvatar = viewModel::uploadProfileAvatar,
                                onRemoveAvatar = viewModel::removeProfileAvatar,
                                onUpdatePrivacy = viewModel::updateAccountPrivacy,
                                onChangePassword = viewModel::changeAccountPassword,
                                onPasswordChanged = {
                                    navController.popBackStack(ROUTE_TABS, inclusive = false)
                                },
                                onRefreshServerProfile = {
                                    runCatching {
                                        val account = state.connectedAccount ?: throw IllegalStateException("Not connected")
                                        val srv = viewModel.currentServer(account) ?: throw IllegalStateException("Not connected")
                                        val profile = srv.editableProfile()
                                        if (viewModel.currentServer(account) !== srv) throw kotlinx.coroutines.CancellationException("Profile session changed")
                                        Triple(profile.username, profile.bio.orEmpty(), profile.avatarKey)
                                    }
                                },
                                onShowToast = viewModel::showToast,
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }

                    composable(ROUTE_NOTIFICATIONS) {
                        app.bookdock.android.ui.interactions.NotificationsScreen(
                            unreadCount = state.unreadNotificationCount,
                            loadPage = viewModel::loadNotifications,
                            peekCache = viewModel::peekNotifications,
                            resolveTarget = viewModel::resolveNotificationTarget,
                            setRead = viewModel::setNotificationRead,
                            markAllRead = viewModel::markAllNotificationsRead,
                            deleteNotification = viewModel::deleteNotification,
                            loadAvatarBytes = viewModel::loadAvatarByKey,
                            onOpenAuthor = ::openProfile,
                            onOpenDiscussion = { dest, focusCommentId, likesTab ->
                                openDiscussion(dest, focusCommentId, likesTab)
                            },
                            onShowToast = viewModel::showToast,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_LIBRARY_ACTIVITY) {
                        val lib = activityLibraryTarget
                        if (lib == null) {
                            LaunchedEffect(Unit) { navController.popBackStack() }
                        } else {
                            app.bookdock.android.ui.interactions.LibraryActivityScreen(
                                library = lib,
                                loadPage = viewModel::loadLibraryActivity,
                                peekCache = viewModel::peekLibraryActivity,
                                loadAvatarBytes = viewModel::loadAvatarByKey,
                                onOpenAuthor = ::openProfile,
                                onOpenDiscussion = { dest ->
                                    openDiscussion(dest)
                                },
                                onOpenCatalogWork = { workId, bookVersionId, workTitle ->
                                    val resolvedBook = bookVersionId?.let { state.resolveBookByStableId("server:$it") }
                                        ?: state.serverBooks.firstOrNull {
                                            it.sharedLibraryId == lib.id && it.libraryBookId == workId
                                        }?.let { LibraryBookItem.Server(it) }
                                    if (resolvedBook != null) {
                                        viewModel.openBookDetail(resolvedBook)
                                        navController.navigate(ROUTE_BOOK_DETAIL) { launchSingleTop = true }
                                    } else if (bookVersionId != null) {
                                        val stub = ServerBook(
                                            id = bookVersionId,
                                            title = workTitle,
                                            format = "epub",
                                            sharedLibraryId = lib.id,
                                            libraryBookId = workId,
                                        )
                                        viewModel.openBookDetail(LibraryBookItem.Server(stub))
                                        navController.navigate(ROUTE_BOOK_DETAIL) { launchSingleTop = true }
                                    } else {
                                        viewModel.showToast(workTitle.ifBlank { "Unavailable" })
                                    }
                                },
                                onShowToast = viewModel::showToast,
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }

                    composable(ROUTE_ALL_REVIEWS) {
                        val target = allReviewsTarget
                        if (target == null) {
                            LaunchedEffect(Unit) { navController.popBackStack() }
                        } else {
                            app.bookdock.android.ui.interactions.AllReviewsScreen(
                                bookVersionId = target.bookVersionId,
                                initialContext = target.initialContext,
                                sharedLibraryId = target.sharedLibraryId,
                                sharedLibraryBookId = target.sharedLibraryBookId,
                                loadContext = viewModel::loadReviewContext,
                                loadWorkContext = viewModel::loadReviewWorkContext,
                                saveReview = viewModel::saveServerReview,
                                deleteReview = viewModel::deleteServerReview,
                                toggleLike = viewModel::toggleReviewLike,
                                loadAvatarBytes = viewModel::loadAvatarByKey,
                                loadContentImage = viewModel::loadContentImageBytes,
                                onUploadReviewImage = viewModel::uploadReviewImage,
                                onCancelReviewDraft = viewModel::cancelReviewImageDraft,
                                onOpenDiscussion = { reviewId ->
                                    openDiscussion(DiscussionTarget.Review(reviewId))
                                },
                                onOpenAuthor = ::openProfile,
                                onShowToast = viewModel::showToast,
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }

                    composable(ROUTE_DISCUSSION) { entry ->
                        val target = entry.savedStateHandle.get<Triple<DiscussionTarget, String?, Boolean>>("discussion")
                        if (target == null) {
                            LaunchedEffect(Unit) { navController.popBackStack() }
                        } else {
                            var discussionReloadSeq by remember(target.first) { mutableIntStateOf(0) }
                            var editingReviewMode by remember(target.first) {
                                mutableStateOf<app.bookdock.android.ui.interactions.ReviewEditorMode.Server?>(null)
                            }
                            var editingIdeaMark by remember(target.first) {
                                mutableStateOf<app.bookdock.android.model.ReaderMark?>(null)
                            }
                            var ideaMutationBusy by remember(target.first) { mutableStateOf(false) }
                            val discussionScope = androidx.compose.runtime.rememberCoroutineScope()
                            val ideaCtx = entry.savedStateHandle.get<app.bookdock.android.model.BookArchiveTarget>("archiveTarget")
                            val localId = (target.first as? DiscussionTarget.LocalIdea)?.markId
                            val activeLocalIdea = localId?.let { id -> state.archiveBookMarks.find { it.id == id } }
                            if ((ideaCtx != null && ideaCtx != state.archiveOwner) ||
                                (localId != null && (ideaCtx == null || activeLocalIdea == null))
                            ) {
                                LaunchedEffect(entry) {
                                    if (navController.currentBackStackEntry == entry) navController.popBackStack()
                                }
                                return@composable
                            }
                            if (ideaCtx != null) {
                                LaunchedEffect(state.archiveBookNotesMutationError) {
                                    state.archiveBookNotesMutationError?.let(viewModel::showToast)
                                }
                            }
                            val discussionContext = androidx.compose.ui.platform.LocalContext.current
                            val archiveLibraryBook = ideaCtx?.let { ctx ->
                                state.resolveBookByStableId(ctx.stableId)
                                    ?: state.resolveBookByStableId(ctx.bookId)
                            }
                            val explicitCanJump: Boolean? = when {
                                target.first is DiscussionTarget.LocalIdea -> {
                                    archiveLibraryBook != null &&
                                        activeLocalIdea?.navigation(state.archiveBookNotesRevisionId) != null
                                }
                                ideaCtx != null && archiveLibraryBook == null -> false
                                else -> null
                            }
                            app.bookdock.android.ui.interactions.DiscussionDetailScreen(
                                target = target.first,
                                localIdea = activeLocalIdea,
                                localImages = if (activeLocalIdea != null && ideaCtx != null) {
                                    remember(ideaCtx) { viewModel.archiveIdeaImages(ideaCtx) }
                                } else null,
                                focusCommentId = target.second,
                                initialLikesTab = target.third,
                                reloadKey = discussionReloadSeq,
                                canJumpToSource = explicitCanJump,
                                resolveBookItem = { bookVersionId ->
                                    state.resolveBookByStableId("server:$bookVersionId")
                                },
                                peekCover = viewModel::peekCoverBytes,
                                loadCover = viewModel::loadCoverBytes,
                                accountScopeKey = state.connectedAccount?.scopeKey,
                                onJumpToSource = { bookVersionId, cfi, revisionId, workTitle ->
                                    if (target.first is DiscussionTarget.LocalIdea) {
                                        archiveLibraryBook?.let { viewModel.openBookAtCfi(it, cfi, revisionId) }
                                    } else if (ideaCtx != null && archiveLibraryBook != null) {
                                        viewModel.openBookAtCfi(archiveLibraryBook, cfi, revisionId)
                                    } else if (!bookVersionId.isNullOrBlank()) {
                                        val ideaTarget = target.first as? DiscussionTarget.Idea
                                        val resolvedBook = state.resolveBookByStableId("server:$bookVersionId")
                                            ?: LibraryBookItem.Server(
                                                ServerBook(
                                                    id = bookVersionId,
                                                    title = workTitle.orEmpty(),
                                                    format = "epub",
                                                    sharedLibraryId = ideaTarget?.sharedLibraryId,
                                                    libraryBookId = ideaTarget?.sharedLibraryBookId,
                                                ),
                                            )
                                        viewModel.openBookAtCfi(resolvedBook, cfi, revisionId)
                                    }
                                },
                                onOpenBookDetail = { bookVersionId, workTitle, sharedLibraryId, sharedLibraryBookId ->
                                    val resolvedBook = state.resolveBookByStableId("server:$bookVersionId")
                                        ?: (if (!sharedLibraryId.isNullOrBlank() && !sharedLibraryBookId.isNullOrBlank()) {
                                            state.serverBooks.firstOrNull {
                                                it.sharedLibraryId == sharedLibraryId && it.libraryBookId == sharedLibraryBookId
                                            }?.let { LibraryBookItem.Server(it) }
                                        } else null)
                                        ?: LibraryBookItem.Server(
                                            ServerBook(
                                                id = bookVersionId,
                                                title = workTitle.orEmpty(),
                                                format = "epub",
                                                sharedLibraryId = sharedLibraryId,
                                                libraryBookId = sharedLibraryBookId,
                                            ),
                                        )
                                    viewModel.openBookDetail(resolvedBook)
                                    navController.navigate(ROUTE_BOOK_DETAIL) { launchSingleTop = true }
                                },
                                loadReviewDiscussion = viewModel::loadReviewDiscussion,
                                loadIdeaDiscussion = viewModel::loadIdeaDiscussion,
                                performReviewAction = viewModel::performReviewAction,
                                performIdeaAction = viewModel::performIdeaAction,
                                deleteReview = viewModel::deleteServerReview,
                                loadAvatarBytes = viewModel::loadAvatarByKey,
                                loadContentImage = viewModel::loadContentImageBytes,
                                loadCommentLikers = viewModel::loadReviewCommentLikers,
                                onOpenAuthor = ::openProfile,
                                onEditReview = { rev ->
                                    val composer = rev.discussionComposer()
                                    editingReviewMode = app.bookdock.android.ui.interactions.ReviewEditorMode.Server(
                                        bookVersionId = composer.bookVersionId.orEmpty(),
                                        composer = composer,
                                        existing = rev,
                                    )
                                },
                                onEditIdea = if (ideaCtx != null || target.first is DiscussionTarget.Idea) ({ mark -> editingIdeaMark = mark }) else null,
                                onShareIdea = if (ideaCtx != null || target.first is DiscussionTarget.Idea) ({ mark ->
                                    val ideaTarget = target.first as? DiscussionTarget.Idea
                                    val shareTitle = ideaCtx?.title
                                        ?: ideaTarget?.workTitle?.takeIf { it.isNotBlank() }
                                        ?: mark.bookId?.let { state.resolveBookByStableId("server:$it")?.title }
                                        ?: ""
                                    val body = listOfNotNull(
                                        mark.note?.takeIf { it.isNotBlank() },
                                        mark.text.takeIf { it.isNotBlank() },
                                    ).joinToString("\n\n")
                                    val shareText = if (mark.chapter.isNullOrBlank()) body else "${mark.chapter}\n\n$body"
                                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        if (shareTitle.isNotBlank()) putExtra(android.content.Intent.EXTRA_SUBJECT, shareTitle)
                                        putExtra(android.content.Intent.EXTRA_TEXT, shareText)
                                    }
                                    discussionContext.startActivity(android.content.Intent.createChooser(send, null))
                                }) else null,
                                onDeleteIdea = if (ideaCtx != null || target.first is DiscussionTarget.Idea) ({ mark ->
                                    if (ideaCtx != null) {
                                        viewModel.deleteArchiveBookMarks(ideaCtx, listOf(mark)) {
                                            if (navController.currentBackStackEntry == entry) navController.popBackStack()
                                        }
                                    } else if (!ideaMutationBusy) {
                                        ideaMutationBusy = true
                                        discussionScope.launch {
                                            val result = viewModel.deleteServerIdea(mark.id)
                                            ideaMutationBusy = false
                                            if (result.isSuccess) {
                                                if (navController.currentBackStackEntry == entry) navController.popBackStack()
                                            } else {
                                                result.exceptionOrNull()?.message?.let(viewModel::showToast)
                                            }
                                        }
                                    }
                                }) else null,
                                onBack = { navController.popBackStack() },
                                onShowToast = viewModel::showToast,
                            )
                            editingIdeaMark?.let { mark ->
                                val ideaTarget = target.first as? DiscussionTarget.Idea
                                val resolvedBookId = ideaCtx?.bookId
                                    ?: ideaTarget?.bookVersionId?.takeIf { it.isNotBlank() }
                                    ?: mark.bookId.orEmpty()
                                val editImageStore = remember(ideaCtx, resolvedBookId) {
                                    ideaCtx?.let { viewModel.archiveIdeaImages(it) }
                                        ?: viewModel.serverIdeaImages(resolvedBookId)
                                }
                                var sharing by remember(mark.id) { mutableStateOf<app.bookdock.android.model.ReaderIdeaSharing?>(null) }
                                var editError by remember(mark.id) { mutableStateOf<String?>(null) }
                                LaunchedEffect(mark.id, resolvedBookId, ideaCtx?.isDevice, ideaTarget?.revisionId) {
                                    if (ideaCtx?.isDevice != true && resolvedBookId.isNotBlank()) {
                                        sharing = viewModel.loadIdeaSharingForEdit(
                                            resolvedBookId,
                                            ideaTarget?.revisionId ?: mark.revisionId,
                                        )
                                    }
                                }
                                app.bookdock.android.ui.reader.ReaderNoteEditorSheet(
                                    imageStore = editImageStore,
                                    initialImages = mark.images.orEmpty(),
                                    initialText = mark.note.orEmpty(),
                                    initialVisibility = mark.visibility,
                                    sharing = sharing,
                                    saving = state.archiveBookNotesBusy || ideaMutationBusy,
                                    error = editError ?: state.archiveBookNotesMutationError,
                                    title = stringResource(R.string.archive_edit_note_title),
                                    excerpt = mark.text,
                                    onSave = { savedText, visibility, draft ->
                                        editError = null
                                        val updated = mark.copy(
                                            note = savedText,
                                            visibility = visibility ?: mark.visibility,
                                            images = draft.images,
                                        )
                                        if (ideaCtx != null) {
                                            discussionScope.launch {
                                                draft.persist {
                                                    viewModel.editArchiveBookMark(updated, ideaCtx, editImageStore) {
                                                        editingIdeaMark = null
                                                        discussionReloadSeq++
                                                    }
                                                }
                                            }
                                        } else {
                                            ideaMutationBusy = true
                                            discussionScope.launch {
                                                val result = runCatching {
                                                    var saved: app.bookdock.android.model.ReaderMark? = null
                                                    draft.persist {
                                                        saved = viewModel.editServerIdea(updated, resolvedBookId, editImageStore).getOrThrow()
                                                    }
                                                    checkNotNull(saved)
                                                }
                                                ideaMutationBusy = false
                                                if (result.isSuccess) {
                                                    editingIdeaMark = null
                                                    discussionReloadSeq++
                                                } else {
                                                    editError = result.exceptionOrNull()?.message
                                                }
                                            }
                                        }
                                    },
                                    onDismiss = {
                                        if (!ideaMutationBusy && !state.archiveBookNotesBusy) {
                                            editingIdeaMark = null
                                        }
                                    },
                                )
                            }
                            editingReviewMode?.let { mode ->
                                app.bookdock.android.ui.interactions.BookReviewEditorSheet(
                                    mode = mode,
                                    onSave = { draft ->
                                        viewModel.saveServerReview(mode.bookVersionId, mode.existing, draft).map {
                                            discussionReloadSeq++
                                        }
                                    },
                                    onUploadImage = if (mode.bookVersionId.isNotBlank()) {
                                        { draftId, targetId, file, fileName, mimeType ->
                                            viewModel.uploadReviewImage(mode.bookVersionId, draftId, targetId, file, fileName, mimeType)
                                        }
                                    } else null,
                                    onCancelDraft = viewModel::cancelReviewImageDraft,
                                    loadContentImage = viewModel::loadContentImageBytes,
                                    onDismiss = { editingReviewMode = null },
                                )
                            }
                        }
                    }

                    composable(ROUTE_THIRD_PARTY_SERVICES) {
                        val tpAccount = state.connectedAccount
                        val tpServer = tpAccount?.let(viewModel::currentServer)
                        app.bookdock.android.ui.settings.ThirdPartyServicesSettingsScreen(
                            connectedAccount = tpAccount,
                            cachedConfig = tpServer?.cachedMetadataConfig,
                            cachedAccountSources = tpServer?.cachedPersonalSources,
                            deviceSourcesProvider = { viewModel.devicePersonalMetadataStore.list() },
                            deviceSourceIcon = { id -> runCatching { viewModel.devicePersonalMetadataStore.load(id).icon }.getOrNull() },
                            serverSourceIconCached = { id -> tpServer?.personalSourceIconCache?.peek(id) },
                            onLoadServerSourceIcon = { id, force -> tpServer?.cachedPersonalSourceIcon(id, force) },
                            hasDeviceKey = viewModel.metadataCredentials::hasKey,
                            deviceMaskedKey = viewModel.metadataCredentials::maskedKey,
                            usesDeviceKey = { provider -> viewModel.metadataSourceOwner.usesDeviceKey(provider, tpAccount) },
                            usesDeviceSource = { sourceId, accountSources ->
                                viewModel.metadataSourceOwner.usesDeviceSource(sourceId, tpAccount, accountSources)
                            },
                            previewProviders = tpServer?.settingsPreview?.labels("providers"),
                            previewSources = tpServer?.settingsPreview?.labels("sources"),
                            onLoadConfig = { force -> checkNotNull(tpServer).cachedMetadataConfiguration(force) },
                            onLoadSources = { force -> checkNotNull(tpServer).cachedPersonalMetadataSources(force) },
                            onTestConnection = viewModel::testThirdPartyConnection,
                            onSaveApiKey = viewModel::saveThirdPartyApiKey,
                            onTransferKeyToServer = viewModel::transferThirdPartyKeyToServer,
                            onPreferAccountSource = { sourceId ->
                                tpAccount?.let { viewModel.metadataSourceOwner.preferAccount("personal:$sourceId", it) }
                            },
                            onPreferDeviceSource = { sourceId ->
                                tpAccount?.let { viewModel.metadataSourceOwner.preferDeviceSource(sourceId, it) }
                            },
                            onInstallGitHub = viewModel::installPersonalSourceFromGitHub,
                            onInstallZip = viewModel::installPersonalSourceFromZip,
                            onTransferSourceToServer = viewModel::transferPersonalSourceToServer,
                            onRemoveSource = viewModel::removePersonalSource,
                            onLoadSourceVariables = viewModel::loadPersonalSourceVariables,
                            onSaveSourceVariables = viewModel::savePersonalSourceVariables,
                            formatError = viewModel::formatMetadataError,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_TTS) {
                        val ttsAccount = state.connectedAccount
                        app.bookdock.android.ui.settings.TtsSettingsScreen(
                            server = ttsAccount?.let(viewModel::currentServer),
                            deviceTtsStore = viewModel.deviceTtsStore,
                            isOwner = state.accountProfile?.role == "owner",
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_AI) {
                        val aiAccount = state.connectedAccount
                        app.bookdock.android.ui.settings.AiSettingsScreen(
                            server = aiAccount?.let(viewModel::currentServer),
                            aiStore = viewModel.readerAiStore,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_DICTIONARIES) {
                        val dictAccount = state.connectedAccount
                        val dictStore = remember(dictAccount) { viewModel.createDictionaryStore(dictAccount) }
                        val dictGateway = remember(dictAccount, state.accountProfile?.role, state.instanceInfo?.allowUserResourceUpload) {
                            viewModel.dictionaryGateway(dictAccount)
                        }
                        app.bookdock.android.ui.settings.DictionariesSettingsScreen(
                            store = dictStore,
                            exportTempRoot = viewModel.dictionaryExportDir,
                            serverGateway = dictGateway,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_TOC_RULES) {
                        app.bookdock.android.ui.settings.TocRulesSettingsScreen(
                            store = viewModel.readingRules,
                            orderSync = viewModel.readingOrderSync,
                            account = state.connectedAccount,
                            serverProvider = { state.connectedAccount?.let(viewModel::currentServer) },
                            isOwner = state.accountProfile?.role == "owner",
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_REPLACEMENTS) {
                        app.bookdock.android.ui.settings.ReplacementsSettingsScreen(
                            store = viewModel.readingRules,
                            orderSync = viewModel.readingOrderSync,
                            account = state.connectedAccount,
                            serverProvider = { state.connectedAccount?.let(viewModel::currentServer) },
                            isOwner = state.accountProfile?.role == "owner",
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_STORAGE) {
                        StorageManagementScreen(
                            state = state,
                            peekCover = viewModel::peekCoverBytes,
                            loadCover = viewModel::loadCoverBytes,
                            onRefresh = { viewModel.refreshStorageSummary(force = false) },
                            onClearServerCaches = viewModel::clearServerBookCaches,
                            onMoveDeviceBooksToTrash = viewModel::moveDeviceBooksToTrash,
                            onBack = { navController.popBackStack() },
                        )
                    }

                    composable(ROUTE_BOOK_DETAIL) {
                        val detailId = state.detailBookId
                        val detailBase = state.detailBase()
                        if (detailBase != null) {
                            val detailItem = state.detailItem(detailBase)
                            var reviewMenuState by remember(detailItem.stableId) {
                                mutableStateOf(app.bookdock.android.ui.interactions.BookReviewMenuState())
                            }
                            var reviewComposeSeq by remember(detailItem.stableId) { mutableIntStateOf(0) }
                            val serverBook = (detailItem as? LibraryBookItem.Server)?.book
                            val activeLibrary = state.activeLibrary
                            val canManageShared = serverBook?.sharedLibraryId != null &&
                                activeLibrary?.id == serverBook.sharedLibraryId && activeLibrary.canManage
                            val canRead = state.canReadDetail(serverBook)
                            val canOrganize = state.activeLibrary == null &&
                                (detailItem.isDevice || serverBook?.sharedLibraryId == null)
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
                            val hasSelectedVersion = isSharedDetail && !state.sharedDetailAccessDenied &&
                                state.selectedDetailVersion != null && state.selectedDetailVersion == serverBook?.libraryVersionLinkId
                            val context = androidx.compose.ui.platform.LocalContext.current
                            fun selectedVersionLabel() = serverBook?.takeIf { isSharedDetail }?.let {
                                versionLabel(it, state.sharedDetailVersions.inVersionNumberOrder(), context)
                            }
                            val hasCachedDetail = detailBase !is LibraryBookItem.Server || if (isSharedDetail) {
                                hasSelectedVersion
                            } else {
                                state.serverBookDetails.containsKey(detailBase.book.id)
                            }
                            val selectedLinkId = serverBook?.libraryVersionLinkId
                            val alreadyCollected = serverBook != null && (
                                    serverBook.collected == true ||
                                    serverBook.ownsSource
                                )
                            val collecting = selectedLinkId != null && state.collectingVersionLinkId == selectedLinkId
                            var showEditMetadata by remember(detailItem.stableId, selectedLinkId) { mutableStateOf(false) }
                            var showTocRebuild by remember(detailItem.stableId, selectedLinkId) { mutableStateOf(false) }
                            var exportTarget by remember(detailItem.stableId, selectedLinkId) { mutableStateOf<BookExportTarget?>(null) }
                            var shareCtx by remember(detailItem.stableId, selectedLinkId) { mutableStateOf<BookShareContext?>(null) }
                            val isCollectedSharedBook = !isSharedDetail && serverBook?.kind == "shared"
                            val currentUserId = state.connectedAccount?.userId
                            val canShareBookLink = currentUserId != null && serverBook != null && (
                                (isSharedDetail && canManageShared && selectedLinkId != null) ||
                                    (!isSharedDetail && canOrganize && !isCollectedSharedBook && serverBook.isOwned &&
                                        serverBook.source == null && serverBook.collected != false)
                                )
                            val canEditMetadataNow = !detailLoading && !state.sharedVisibilitySaving && hasCachedDetail
                            val canShareLinkNow = !detailLoading && hasCachedDetail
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
                                canManageShared = canManageShared,
                                canRead = canRead,
                                canEditMetadataNow = canEditMetadataNow,
                                canShareLinkNow = canShareLinkNow,
                                updatingReadStatus = state.updatingReadStatus,
                                collecting = collecting,
                                alreadyCollected = alreadyCollected,
                                onSelectVersion = viewModel::selectDetailVersion,
                                onUpdateReadStatus = if (canOrganize && !isSharedDetail) {
                                    { status -> viewModel.setReadStatus(detailItem, status) }
                                } else null,
                                onCollectSharedVersion = if (isSharedDetail) {
                                    { viewModel.collectSharedVersion(serverBook) }
                                } else null,
                                onToggleSharedWorkPin = if (canManageShared && !state.sharedVisibilitySaving &&
                                    hasSelectedVersion && detailBase is LibraryBookItem.Server && serverBook?.libraryBookId != null
                                ) {
                                    { viewModel.toggleSharedWorkPinned(detailBase, serverBook) }
                                } else null,
                                onChangeSharedVisibility = if (canManageShared && !state.sharedVisibilitySaving &&
                                    hasSelectedVersion && detailBase is LibraryBookItem.Server && serverBook?.libraryBookId != null
                                ) {
                                    { work -> viewModel.changeSharedVisibility(detailBase, serverBook, work) }
                                } else null,
                                onDeleteSharedWork = if (canManageShared && !state.sharedVisibilitySaving &&
                                    hasSelectedVersion && detailBase is LibraryBookItem.Server && serverBook?.libraryBookId != null
                                ) {
                                    { viewModel.deleteSharedBook(detailBase, serverBook, deleteWork = true) }
                                } else null,
                                onDeleteSharedVersion = if ((canManageShared || serverBook?.maintainable == true) &&
                                    !state.sharedVisibilitySaving && hasSelectedVersion &&
                                    detailBase is LibraryBookItem.Server && serverBook?.libraryBookId != null &&
                                    serverBook.libraryVersionLinkId != null
                                ) {
                                    { viewModel.deleteSharedBook(detailBase, serverBook, deleteWork = false) }
                                } else null,
                                shelfMenu = shelfMenu,
                                onEditMetadata = if (canOrganize || (isSharedDetail && canManageShared)) {
                                    { showEditMetadata = true }
                                } else null,
                                onRebuildToc = if (canOrganize && !isSharedDetail && detailItem.format.equals("txt", ignoreCase = true)) {
                                    { showTocRebuild = true }
                                } else null,
                                onOpenArchive = if (!isSharedDetail || alreadyCollected) {
                                    {
                                        navController.openArchive(app.bookdock.android.model.BookArchiveTarget.fromLibraryItem(detailItem).copy(accountScope = state.connectedAccount?.scopeKey))
                                    }
                                } else null,
                                onExportBook = if (canRead) {
                                    {
                                        exportTarget = when (detailItem) {
                                            is LibraryBookItem.Device -> BookExportTarget(
                                                id = detailItem.stableId,
                                                title = detailItem.title,
                                                sourceFormat = detailItem.format,
                                                deviceBook = detailItem.book,
                                            )
                                            is LibraryBookItem.Server -> BookExportTarget(
                                                id = detailItem.stableId,
                                                title = detailItem.title,
                                                sourceFormat = detailItem.format,
                                                versionLabel = selectedVersionLabel(),
                                                serverBook = detailItem.book,
                                            )
                                        }
                                    }
                                } else null,
                                onShareLink = if (canShareBookLink) {
                                    {
                                        shareCtx = BookShareContext(
                                            versionId = serverBook.versionId ?: serverBook.id,
                                            libraryId = if (isSharedDetail) serverBook.sharedLibraryId else null,
                                            title = serverBook.title,
                                            versionLabel = selectedVersionLabel(),
                                            format = serverBook.format,
                                            userId = currentUserId,
                                        )
                                    }
                                } else null,
                                onExportCover = { viewModel.exportCoverToCache(detailItem, it) },
                                loadFullCover = viewModel::fullCover,
                                peekCover = viewModel::peekCoverBytes,
                                loadCover = viewModel::loadCoverBytes,
                                loadCoverBridge = viewModel::loadCachedCoverBridge,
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
                                onDownload = if (detailItem is LibraryBookItem.Server && canRead) {
                                    { viewModel.downloadServerBook(detailItem.book) }
                                } else null,
                                onRemoveDownload = if (detailItem is LibraryBookItem.Server) {
                                    { viewModel.removeServerDownload(detailItem.book) }
                                } else null,
                                activeUpload = (detailItem as? LibraryBookItem.Device)?.let { state.activeUploadFor(it.book.id) },
                                canUploadToServer = detailItem is LibraryBookItem.Device && state.allowsServerUpload,
                                onUploadToServer = if (detailItem is LibraryBookItem.Device && state.allowsServerUpload) {
                                    { viewModel.migrateDeviceBook(detailItem.book.id) }
                                } else null,
                                onCancelUpload = if (detailItem is LibraryBookItem.Device) {
                                    { viewModel.cancelMigration(detailItem.book.id) }
                                } else null,
                                duplicateUploadTitle = state.duplicateUploadPrompt
                                    ?.takeIf { detailItem is LibraryBookItem.Device && it.deviceBookId == detailItem.book.id }
                                    ?.title,
                                onConfirmPurgeDuplicate = state.duplicateUploadPrompt?.let { prompt ->
                                    { viewModel.confirmPurgeDuplicateDeviceBook(prompt.deviceBookId) }
                                },
                                onDismissDuplicate = viewModel::dismissDuplicateUploadPrompt,
                                onMoveToTrash = { clearReadingData ->
                                    viewModel.moveBookToTrash(detailItem, clearReadingData)
                                },
                                onBack = { viewModel.closeBookDetail() },
                                canWriteReview = reviewMenuState.canCompose,
                                hasOwnReview = reviewMenuState.hasOwnReview,
                                onComposeReview = { reviewComposeSeq++ },
                                reviewSection = {
                                    key(detailItem.stableId) {
                                        app.bookdock.android.ui.interactions.BookReviewSectionView(
                                            book = detailItem,
                                            isConnected = state.connectedAccount != null,
                                            onShowToast = viewModel::showToast,
                                            hideWhenEmpty = true,
                                            composeRequestId = reviewComposeSeq,
                                            loadDeviceReview = viewModel::getDeviceReview,
                                            saveDeviceReview = viewModel::saveDeviceReview,
                                            loadServerContext = viewModel::loadReviewContext,
                                            loadServerWorkContext = viewModel::loadReviewWorkContext,
                                            peekServerContext = viewModel::peekReviewContext,
                                            peekServerWorkContext = viewModel::peekReviewWorkContext,
                                            saveServerReview = viewModel::saveServerReview,
                                            deleteServerReview = viewModel::deleteServerReview,
                                            toggleServerLike = viewModel::toggleReviewLike,
                                            loadAvatarBytes = viewModel::loadAvatarByKey,
                                            loadContentImage = viewModel::loadContentImageBytes,
                                            onUploadReviewImage = viewModel::uploadReviewImage,
                                            onCancelReviewDraft = viewModel::cancelReviewImageDraft,
                                            onOpenAllReviews = { ctx ->
                                                val srvBook = (detailItem as? LibraryBookItem.Server)?.book ?: return@BookReviewSectionView
                                                allReviewsTarget = AllReviewsNavTarget(
                                                    bookVersionId = srvBook.id,
                                                    initialContext = ctx,
                                                    sharedLibraryId = srvBook.sharedLibraryId,
                                                    sharedLibraryBookId = srvBook.libraryBookId,
                                                )
                                                navController.navigate(ROUTE_ALL_REVIEWS) { launchSingleTop = true }
                                            },
                                            onOpenReviewDiscussion = { reviewId ->
                                                openDiscussion(DiscussionTarget.Review(reviewId))
                                            },
                                            onOpenAuthor = ::openProfile,
                                            onMenuStateChange = { reviewMenuState = it },
                                        )
                                    }
                                },
                            )
                            if (showEditMetadata) {
                                val initialMeta = when (detailItem) {
                                    is LibraryBookItem.Device -> detailItem.book.effectiveMetadata
                                    is LibraryBookItem.Server -> app.bookdock.android.model.DeviceBookMetadata(
                                        title = detailItem.title,
                                        authors = detailItem.authorNames,
                                        description = detailItem.book.description,
                                        language = detailItem.book.language,
                                        publisher = detailItem.book.publisher,
                                        published = detailItem.book.published,
                                        isbn = detailItem.book.isbn,
                                        series = detailItem.book.series,
                                        seriesIndex = detailItem.book.seriesIndex,
                                        subjects = detailItem.book.subjects,
                                    )
                                }
                                BookMetadataEditSheet(
                                    item = detailItem,
                                    coverIdentity = detailItem.coverIdentity(state.connectedAccount?.scopeKey),
                                    initialAuthors = detailItem.authorNames,
                                    initialMetadata = initialMeta,
                                    classificationState = state,
                                    refreshDirectory = viewModel::refreshDirectory,
                                    initialCategoryPath = categoryPath,
                                    initialTags = tags,
                                    isCollectedShared = isCollectedSharedBook,
                                    descriptionOverridden = serverBook?.descriptionOverridden == true,
                                    isSharedWork = isSharedDetail,
                                    sharedVersionCount = state.sharedDetailVersions.size,
                                    sharedVersion = if (isSharedDetail) serverBook else null,
                                    connectedToServer = state.connectedAccount != null,
                                    existingCoverBytes = viewModel.peekAnyCoverBytes(detailItem),
                                    initialLookupProvider = viewModel.prefs.loadLookupProvider(),
                                    initialLookupWeReadScope = viewModel.prefs.loadLookupWeReadScope(),
                                    initialLookupReplaceExisting = viewModel.prefs.loadLookupReplaceExisting(),
                                    initialLookupApplyCover = viewModel.prefs.loadLookupApplyCover(!isCollectedSharedBook && !detailItem.hasConfirmedCover && viewModel.peekAnyCoverBytes(detailItem) == null),
                                    onLookupPrefsChanged = { provider, scope, replaceExisting, applyCover ->
                                        viewModel.prefs.saveLookupProvider(provider)
                                        viewModel.prefs.saveLookupWeReadScope(scope)
                                        viewModel.prefs.saveLookupReplaceExisting(replaceExisting)
                                        viewModel.prefs.saveLookupApplyCover(applyCover)
                                    },
                                    onLoadSource = { viewModel.loadBookMetadataSource(detailItem) },
                                    onLoadSharedTaxonomy = if (isSharedDetail && serverBook?.sharedLibraryId != null) {
                                        { viewModel.loadSharedLibraryTaxonomy(serverBook.sharedLibraryId) }
                                    } else null,
                                    onLoadProviderIcon = viewModel::lookupProviderIcon,
                                    onLoadLookupProviders = { viewModel.loadMetadataLookupProviders() },
                                    onSearchMetadata = { p, q, s -> viewModel.searchMetadata(p, q, s) },
                                    onFetchMetadataDetail = viewModel::fetchMetadataDetail,
                                    formatLookupError = viewModel::formatMetadataError,
                                    onFetchMetadataCover = viewModel::fetchMetadataCover,
                                    onSave = { title, authors, meta, nextCatPath, nextTags, taxChanged, catChanged, tagsChanged, coverChange, paletteId, paletteChanged, descChanged, vName, makeDef ->
                                        when (detailItem) {
                                            is LibraryBookItem.Device -> viewModel.saveDeviceBookMetadata(
                                                item = detailItem,
                                                title = title,
                                                authors = authors,
                                                metadata = meta,
                                                categoryPath = nextCatPath,
                                                tags = nextTags,
                                                taxonomyChanged = taxChanged,
                                                coverChange = coverChange,
                                                coverPaletteId = paletteId,
                                                updatePalette = paletteChanged,
                                            ).map { Unit }
                                            is LibraryBookItem.Server -> if (isSharedDetail) {
                                                viewModel.saveSharedWorkMetadata(
                                                    item = detailItem,
                                                    version = serverBook,
                                                    title = title,
                                                    authors = authors,
                                                    metadata = meta,
                                                    categoryPath = nextCatPath,
                                                    tags = nextTags,
                                                    taxonomyChanged = taxChanged,
                                                    categoryPathChanged = catChanged,
                                                    tagsChanged = tagsChanged,
                                                    versionName = vName,
                                                    makeDefaultVersion = makeDef,
                                                    coverChange = coverChange,
                                                )
                                            } else {
                                                viewModel.savePrivateServerBookMetadata(
                                                    item = detailItem,
                                                    title = title,
                                                    authors = authors,
                                                    metadata = meta,
                                                    categoryPath = nextCatPath,
                                                    tags = nextTags,
                                                    taxonomyChanged = taxChanged,
                                                    categoryPathChanged = catChanged,
                                                    tagsChanged = tagsChanged,
                                                    isCollectedShared = isCollectedSharedBook,
                                                    descriptionChanged = descChanged,
                                                    coverChange = coverChange,
                                                    coverPaletteId = paletteId,
                                                    updatePalette = paletteChanged,
                                                ).map { Unit }
                                            }
                                        }
                                    },
                                    onDismiss = { showEditMetadata = false },
                                )
                            }
                            exportTarget?.let { target ->
                                val savedFormat = viewModel.prefs.loadExportFormat(target.sourceFormat)
                                    ?.let { raw ->
                                        app.bookdock.android.model.BookExportFormatChoice.entries
                                            .firstOrNull { it.format.equals(raw, ignoreCase = true) }
                                    }
                                BookDownloadSheet(
                                    target = target,
                                    initialFormat = savedFormat,
                                    initialApplyReplacements = viewModel.prefs.loadExportApplyReplacements(),
                                    onFormatChanged = { choice ->
                                        viewModel.prefs.saveExportFormat(target.sourceFormat, choice.format)
                                    },
                                    onApplyReplacementsChanged = { enabled ->
                                        viewModel.prefs.saveExportApplyReplacements(enabled)
                                    },
                                    onExport = { format, applyReplacements, onProgress ->
                                        viewModel.exportBookToCache(target, format, applyReplacements, onProgress)
                                    },
                                    onShowToast = viewModel::showToast,
                                    onDismiss = { exportTarget = null },
                                )
                            }
                            if (showTocRebuild) {
                                app.bookdock.android.ui.library.BookTocRebuildSheet(
                                    item = detailItem,
                                    store = viewModel.readingRules,
                                    importer = viewModel.bookImporter,
                                    orderSync = viewModel.readingOrderSync,
                                    account = state.connectedAccount,
                                    serverProvider = { state.connectedAccount?.let(viewModel::currentServer) },
                                    isOwner = state.accountProfile?.role == "owner",
                                    onApplied = { viewModel.refreshAfterTocRebuild(detailItem) },
                                    onDismiss = { showTocRebuild = false },
                                )
                            }
                            shareCtx?.let { ctx ->
                                BookShareSheet(
                                    shareContext = ctx,
                                    initialDuration = viewModel.lastBookShareDuration(ctx.userId),
                                    resolveShareUrl = viewModel::resolveBookShareUrl,
                                    onLoadLink = { viewModel.loadBookShareLink(ctx) },
                                    onCreateLink = { dur, replace -> viewModel.createBookShareLink(ctx, dur, replace) },
                                    onRevokeLink = { viewModel.revokeBookShareLink(ctx) },
                                    onShowToast = viewModel::showToast,
                                    onDismiss = { shareCtx = null },
                                )
                            }
                        } else if (detailId != null) {
                            LaunchedEffect(Unit) {
                                viewModel.closeBookDetail()
                            }
                        }
                    }
    }

    BookdockTheme(themeMode = state.appThemeMode) {
        CompositionLocalProvider(
            LocalBookdockContextMenu provides contextMenuController,
            app.bookdock.android.ui.interactions.LocalAvatarPeek provides viewModel::peekAvatarByKey,
            app.bookdock.android.ui.interactions.LocalContentImagePeek provides viewModel::peekContentImageBytes,
        ) {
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
                // Keep cover painters and grid state across tabs. Unplaced layers cannot draw or
                // receive pointer events, and every tab keeps its own NavHost stack composed.
                CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides libraryDispatcher) {
                    Box(
                        Modifier.layout { measurable, constraints ->
                            val page = if (selectedTab == RootTab.LIBRARY) measurable.measure(constraints) else null
                            layout(constraints.maxWidth, constraints.maxHeight) { page?.place(0, 0) }
                        },
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .then(if (libraryActive) Modifier else Modifier.clearAndSetSemantics {}),
                        ) {
                            LibraryScreen(
                        reselection = reselections.getValue(RootTab.LIBRARY),
                        state = state,
                        visibleBooks = visibleBooks,
                        active = libraryActive && state.activeReader == null,
                        gridState = libraryGridState,
                        peekCover = viewModel::peekCoverBytes,
                        loadCover = viewModel::loadCoverBytes,
                        loadCoverBridge = viewModel::loadCachedCoverBridge,
                        onImportUris = viewModel::importDeviceUris,
                        onUploadUris = viewModel::uploadLibraryUris,
                        onAnswerUpload = viewModel::answerUploadConfirmation,
                        galleryDetail = viewModel::galleryDetail,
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
                        onSetLibraryViewMode = viewModel::setLibraryViewMode,
                        onSetLibraryListDensity = viewModel::setLibraryListDensity,
                        onSetGalleryMotionEnabled = viewModel::setGalleryMotionEnabled,
                        onSetFormatFilter = viewModel::setFormatFilter,
                        onSetReadStatusFilter = viewModel::setReadStatusFilter,
                        onOpenBookArchive = { book ->
                            navController.openArchive(app.bookdock.android.model.BookArchiveTarget.fromLibraryItem(book).copy(accountScope = state.connectedAccount?.scopeKey))
                        },
                        onBatchOrganize = viewModel::batchOrganizeBooks,
                        onBatchPin = viewModel::batchUpdatePinned,
                        onBatchHide = viewModel::batchUpdateHidden,
                        onBatchReadStatus = viewModel::batchUpdateReadStatus,
                        onBatchTrash = viewModel::batchTrashBooks,
                        onBatchRestore = viewModel::batchRestoreBooks,
                        onBatchPurge = viewModel::batchPurgeBooks,
                        exportPreferences = viewModel.prefs,
                        onExportBook = viewModel::exportBookToCache,
                        onShowToast = viewModel::showToast,
                        onSelectingChanged = { librarySelectingBooks = it },
                        onRefresh = {
                            if (state.viewingTrash) viewModel.refreshTrash(userInitiated = true)
                            else viewModel.refreshLibrary(userInitiated = true)
                        },
                        onOpenBook = viewModel::openBook,
                        onOpenBookDetail = viewModel::openBookDetail,
                        onOpenLibraryActivity = {
                            state.activeLibrary?.let { lib ->
                                activityLibraryTarget = lib
                                navController.navigate(ROUTE_LIBRARY_ACTIVITY) { launchSingleTop = true }
                            }
                        },
                        onToggleBookPinned = viewModel::toggleBookPinned,
                        onToggleBookHidden = viewModel::toggleBookHidden,
                        onDownloadBook = { viewModel.downloadServerBook(it.book) },
                        onRemoveDownload = { viewModel.removeServerDownload(it.book) },
                        onUploadDeviceBook = { viewModel.migrateDeviceBook(it) },
                        onCancelUpload = viewModel::cancelUpload,
                        onConfirmPurgeDuplicate = viewModel::confirmPurgeDuplicateDeviceBook,
                        onDismissDuplicate = viewModel::dismissDuplicateUploadPrompt,
                        onMoveBookToTrash = viewModel::moveBookToTrash,
                        onRestoreBookFromTrash = viewModel::restoreBookFromTrash,
                        onPurgeBookFromTrash = viewModel::permanentlyDeleteBookFromTrash,
                        onEmptyTrash = viewModel::emptyTrash,
                        onRefreshDirectory = viewModel::refreshDirectory,
                        onSelectShelf = viewModel::selectShelf,
                        onSelectCategory = viewModel::selectCategory,
                        onCategoryScope = viewModel::setCategoryDirectOnly,
                        onOrganizeDevice = { id, kind -> organizing = id to kind },
                        shelfMenu = shelfMenu,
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
                        TabNavHost(
                            libraryNavController,
                            tabNavGraph(libraryNavController, RootTab.LIBRARY),
                            Modifier.padding(bottom = bottomBarPadding),
                        )
                    }
                }
                val archiveLayerActive = selectedTab == RootTab.ARCHIVE
                CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides archiveDispatcher) {
                    Box(
                        Modifier.layout { measurable, constraints ->
                            val page = if (archiveLayerActive) measurable.measure(constraints) else null
                            layout(constraints.maxWidth, constraints.maxHeight) { page?.place(0, 0) }
                        },
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .then(if (archiveLayerActive && currentRoute == ROUTE_TABS) Modifier else Modifier.clearAndSetSemantics {}),
                        ) {
                        var trash by remember(state.directorySession) { mutableStateOf<LibraryBookItem?>(null) }
                        var upload by remember(state.directorySession) { mutableStateOf<LibraryBookItem.Device?>(null) }
                        var showImportSheet by remember { mutableStateOf(false) }
                        var showExportSheet by remember { mutableStateOf(false) }
                        trash?.let { app.bookdock.android.ui.library.BookTrashConfirmation(it, viewModel::moveBookToTrash) { trash = null } }
                        upload?.let { app.bookdock.android.ui.library.BookUploadConfirmation(it, { id -> viewModel.migrateDeviceBook(id) }) { upload = null } }
                        if (showExportSheet) {
                            app.bookdock.android.ui.archive.ArchiveDataExportSheet(
                                isConnected = state.connectedAccount != null,
                                bookTarget = null,
                                onExport = viewModel::exportArchiveData,
                                onDismiss = { showExportSheet = false },
                            )
                        }
                        if (showImportSheet) {
                            app.bookdock.android.ui.archive.ArchiveImportSheet(
                                isConnected = state.connectedAccount != null,
                                connectedAccount = state.connectedAccount,
                                prefs = viewModel.prefs,
                                usesDeviceWeReadSkill = viewModel::usesDeviceWeReadSkill,
                                onFetchWeReadSkillConfigured = viewModel::fetchWeReadSkillConfigured,
                                onVerifyWeReadSession = viewModel::verifyWeReadSession,
                                onDisconnectWeReadSession = viewModel::disconnectWeReadSession,
                                onStartServerWeReadLogin = viewModel::startServerWeReadLogin,
                                onPollServerWeReadLogin = viewModel::pollServerWeReadLogin,
                                onCancelServerWeReadLogin = viewModel::cancelServerWeReadLogin,
                                onStartDeviceWeReadLogin = { viewModel.deviceWeReadImport.startQRLogin() },
                                onFinishDeviceWeReadLogin = { challenge -> viewModel.deviceWeReadImport.finishQRLogin(challenge) },
                                onPreviewLegado = viewModel::previewLegadoImport,
                                onFetchWeReadCatalog = viewModel::fetchWeReadCatalog,
                                onImportServer = viewModel::importServerReadingHistory,
                                onImportDeviceWeRead = { catalog, scope, keys ->
                                    val res = viewModel.deviceWeReadImport.importBooks(catalog, scope, keys)
                                    if (res.imported.isNotEmpty()) viewModel.refreshArchive()
                                    res
                                },
                                onApplyDeviceHistory = viewModel::applyDeviceHistoryEntries,
                                onLoadCoverBytes = viewModel::fetchImportedCoverBytes,
                                onDismiss = { showImportSheet = false },
                            )
                        }
                        ArchiveScreen(
                            reselection = reselections.getValue(RootTab.ARCHIVE),
                            state = state,
                            cover = archiveCover,
                            resolveBook = { stat ->
                                state.resolveBookByStableId((if (stat.isDevice) "device:" else "server:") + stat.bookId)
                            },
                            onRefresh = { viewModel.refreshArchive(userInitiated = true) },
                            onSaveGoals = viewModel::saveReadingGoals,
                            onSetModuleOrder = viewModel::setArchiveModuleOrder,
                            onToggleModuleVisibility = viewModel::toggleArchiveModuleVisibility,
                            readingNowCard = { item ->
                                val identity = item.coverIdentity(state.connectedAccount?.scopeKey)
                                val personal = item !is LibraryBookItem.Server || item.book.sharedLibraryId == null
                                val transfer = (item as? LibraryBookItem.Device)?.let { state.activeUploadFor(it.book.id) }
                                app.bookdock.android.ui.library.BookGridCard(
                                    item = item, coverIdentity = identity, displayMode = state.coverDisplayMode,
                                    modifier = Modifier.width(236.dp),
                                    isHighlighted = false, isDownloading = item is LibraryBookItem.Server && item.book.id in state.downloadingBookIds,
                                    canOrganize = personal, canUploadToServer = state.allowsServerUpload && transfer == null,
                                    peekCover = viewModel::peekCoverBytes, loadCover = viewModel::loadCoverBytes,
                                    onOpen = { viewModel.openBook(item) }, onOpenDetail = { viewModel.openBookDetail(item) },
                                    onOrganize = if (item is LibraryBookItem.Device) ({ kind -> organizing = item.book.id to kind }) else null,
                                    shelfMenu = if (personal) shelfMenu else null,
                                    onTogglePin = if (personal) ({ viewModel.toggleBookPinned(item) }) else null,
                                    onToggleHide = if (personal) ({ viewModel.toggleBookHidden(item) }) else null,
                                    onMoveToTrash = if (personal) ({ trash = item }) else null,
                                    onDownload = if (item is LibraryBookItem.Server) ({ viewModel.downloadServerBook(item.book) }) else null,
                                    onRemoveDownload = if (item is LibraryBookItem.Server) ({ viewModel.removeServerDownload(item.book) }) else null,
                                    onUploadToServer = if (item is LibraryBookItem.Device) ({ upload = item }) else null,
                                    compactCard = { bytes -> app.bookdock.android.ui.archive.ArchiveReadingNowCard(item, bytes, identity) },
                                )
                            },
                            onOpenStatsDetail = {
                                navController.navigate(ROUTE_ARCHIVE_STATS) { launchSingleTop = true }
                            },
                            onOpenAllBooks = {
                                viewModel.resetArchiveBookQuery()
                                navController.navigate(ROUTE_ARCHIVE_BOOKS) { launchSingleTop = true }
                            },
                            onOpenBookArchive = { book ->
                                navController.openArchive(app.bookdock.android.model.BookArchiveTarget.fromLibraryItem(book).copy(accountScope = state.connectedAccount?.scopeKey))
                            },
                            onOpenArchiveStat = { stat ->
                                navController.openArchive(app.bookdock.android.model.BookArchiveTarget.fromStat(stat).copy(accountScope = state.connectedAccount?.scopeKey))
                            },
                            onOpenImport = { showImportSheet = true },
                            onOpenExport = { showExportSheet = true },
                        )
                        }
                        TabNavHost(
                            archiveNavController,
                            tabNavGraph(archiveNavController, RootTab.ARCHIVE),
                            Modifier.padding(bottom = bottomBarPadding),
                        )
                    }
                }
                val settingsLayerActive = selectedTab == RootTab.SETTINGS
                CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides settingsDispatcher) {
                    Box(
                        Modifier.layout { measurable, constraints ->
                            val page = if (settingsLayerActive) measurable.measure(constraints) else null
                            layout(constraints.maxWidth, constraints.maxHeight) { page?.place(0, 0) }
                        },
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .then(if (settingsLayerActive && currentRoute == ROUTE_TABS) Modifier else Modifier.clearAndSetSemantics {}),
                        ) {
                        SettingsScreen(
                            reselection = reselections.getValue(RootTab.SETTINGS),
                            active = settingsLayerActive && currentRoute == ROUTE_TABS && state.activeReader == null,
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
                            onOpenThirdPartyServices = {
                                navController.navigate(ROUTE_THIRD_PARTY_SERVICES) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenTts = {
                                navController.navigate(ROUTE_TTS) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenAi = {
                                navController.navigate(ROUTE_AI) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenDictionaries = {
                                navController.navigate(ROUTE_DICTIONARIES) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenTocRules = {
                                navController.navigate(ROUTE_TOC_RULES) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenReplacements = {
                                navController.navigate(ROUTE_REPLACEMENTS) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenProfile = { settingsNavController.openProfile() },
                            onOpenNotifications = {
                                navController.navigate(ROUTE_NOTIFICATIONS) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenAbout = {
                                navController.navigate(ROUTE_ABOUT) {
                                    launchSingleTop = true
                                }
                            },
                            onSetDefaultImportDestination = viewModel::setDefaultImportDestination,
                            onSetNormalizeTitle = viewModel::setNormalizeTitle,
                            onSetTrashAutoCleanDays = viewModel::setTrashAutoCleanDays,
                            peekAvatar = { viewModel.peekAvatarBytes(state.connectedAccount, state.accountProfile) },
                            loadAvatar = { viewModel.loadAvatarBytes(state.connectedAccount, state.accountProfile) },
                        )
                        }
                        TabNavHost(
                            settingsNavController,
                            tabNavGraph(settingsNavController, RootTab.SETTINGS),
                            Modifier.padding(bottom = bottomBarPadding),
                        )
                    }
                }

            }

            AnimatedVisibility(
                visible = showBottomBar,
                enter = slideInVertically(tween(240)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(180)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                BookdockBottomBar(
                    selectedTab = selectedTab,
                    settingsBadgeCount = state.unreadNotificationCount,
                    hazeState = hazeState,
                    onSelectTab = { tab ->
                        if (selectedTab != tab) {
                            focusManager.clearFocus(force = true)
                            selectedTab = tab
                        } else if (currentRoute == ROUTE_TABS && state.activeReader == null) {
                            reselections.getValue(tab).tryEmit(Unit)
                        }
                    },
                )
            }
            }

            // Full-screen context menu overlay blurring underlying pages, top bar, and bottom bar.
            val activeContextMenu = contextMenuController.activeRequest
            if (activeContextMenu != null && state.activeReader == null) {
                BookdockContextMenuOverlay(
                    request = activeContextMenu,
                    hazeState = contextMenuHazeState,
                    modifier = Modifier.fillMaxSize(),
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
                val systemFontLabel = stringResource(R.string.reader_font_system)
                val pendingOrders by viewModel.readingOrderSync.pendingOrders.collectAsState()
                val readerArchiveTarget = remember(activeReader.content, activeReader.title) {
                    when (val c = activeReader.content) {
                        is app.bookdock.android.model.ReadingContent.Device -> app.bookdock.android.model.BookArchiveTarget(
                            bookId = c.bookId,
                            isDevice = true,
                            title = activeReader.title,
                            author = "",
                        )
                        is app.bookdock.android.model.ReadingContent.Server -> app.bookdock.android.model.BookArchiveTarget(
                            bookId = c.bookId,
                            isDevice = false,
                            title = activeReader.title,
                            author = "",
                            accountScope = c.account.scopeKey,
                        )
                        app.bookdock.android.model.ReadingContent.BundledSample -> null
                    }
                }
                val readerLibraryBook = readerArchiveTarget?.let { state.resolveBookByStableId(it.bookId) ?: state.resolveBookByStableId(if (it.isDevice) "device:${it.bookId}" else "server:${it.bookId}") }
                ReaderScreen(
                    shareAuthor = state.accountProfile?.title ?: stringResource(R.string.reader_default_author),
                    loadShareAvatar = { viewModel.loadAvatarBytes(state.connectedAccount, state.accountProfile) },
                    session = activeReader,
                    appearance = state.appearance,
                    themeSource = remember(
                        state.appearance, activeReader.content.bookKey, state.connectedAccount,
                        state.accountReaderTheme, state.readerThemeGeneration, pendingOrders,
                    ) {
                        val base = viewModel.prefs.buildThemeSource(
                            state.appearance,
                            activeReader.content.bookKey,
                            state.connectedAccount,
                            state.accountReaderTheme,
                            deviceThemesOverride = viewModel.readingResources.deviceThemes(),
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
                        val pendingFontOrder = pendingOrders[app.bookdock.android.data.ReadingOrderSync.key(scopeKey, "fonts")]
                        val allCandidateIds = (slots + builtinIds + accountFonts + aliases.keys.sorted()).distinct()
                        val mergedFonts = app.bookdock.android.model.ReaderFontOrdering.orderedFontIds(
                            allCandidateIds,
                            viewModel.prefs.loadDeviceFontOrder(),
                            pendingFontOrder ?: base.accountFontOrder,
                        )
                        val mergedHidden = mergedFonts.filterTo(mutableSetOf()) { id ->
                            val targetId = aliases[id] ?: id
                            val isServer = !targetId.startsWith("device-") && targetId !in builtinIdSet
                            if (isServer) {
                                targetId in base.hiddenFontIDs || base.fontPreferences[targetId]?.enabled == false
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
                    automaticTimerEnabled = state.automaticReadingTimer,
                    showTimerPill = state.readerShowTimerPill,
                    chromePrefs = state.readerChromePrefs,
                    selectionPrefs = state.readerSelectionPrefs,
                    singleHandMode = state.readerSingleHandMode,
                    portraitLock = state.readerPortraitLock,
                    onAutomaticTimerChange = viewModel::setAutomaticReadingTimer,
                    onShowTimerPillChange = viewModel::setReaderShowTimerPill,
                    onChromePrefsChange = viewModel::setReaderChromePreferences,
                    onSelectionPrefsChange = viewModel::setReaderSelectionPreferences,
                    onSingleHandModeChange = viewModel::setReaderSingleHandMode,
                    onPortraitLockChange = viewModel::setReaderPortraitLock,
                    onTimerBodyVisibilityChange = viewModel::setReaderTimerBodyVisible,
                    onActiveManualTimerChange = viewModel::setActiveManualTimer,
                    onRenewManualTimerClaim = viewModel::renewManualTimerClaim,
                    onReleaseManualTimerClaim = viewModel::releaseManualTimerClaim,
                    onCommitManualReadingTime = viewModel::commitManualReadingTime,
                    readerDataDetail = if (readerArchiveTarget != null && state.archiveOwner == readerArchiveTarget) state.archiveBookDetail else null,
                    readerDataLoading = readerArchiveTarget != null && (state.archiveOwner != readerArchiveTarget || state.archiveBookDetailLoading),
                    readerDataError = if (readerArchiveTarget != null && state.archiveOwner == readerArchiveTarget) state.archiveBookDetailError else null,
                    readerDataSessionsLoadingMore = state.archiveBookSessionsLoadingMore,
                    readerDataCanMutate = readerArchiveTarget != null,
                    readerDataInitialReadStatus = when (readerLibraryBook) {
                        is LibraryBookItem.Device -> readerLibraryBook.book.readStatus
                        is LibraryBookItem.Server -> readerLibraryBook.book.readStatus
                        null -> null
                    },
                    loadReadingPace = { viewModel.readerWordsPerMinute(activeReader.content) },
                    onLoadReaderData = { force ->
                        val target = readerArchiveTarget
                        if (target != null) viewModel.loadBookArchive(target, readerLibraryBook, force = force)
                    },
                    onLoadMoreReaderDataSessions = {
                        val target = readerArchiveTarget
                        if (target != null) viewModel.loadMoreArchiveBookSessions(target)
                    },
                    onAddReaderDataTime = { input, requestId ->
                        if (readerLibraryBook != null) viewModel.addRetroactiveReadingTime(readerLibraryBook, input, requestId)
                        else Result.failure(IllegalStateException("Book not in library"))
                    },
                    onUpdateReaderDataSession = { session, input ->
                        val target = readerArchiveTarget
                        if (target != null) viewModel.updateArchiveSession(target, readerLibraryBook, session, input)
                        else Result.failure(IllegalStateException("Sample book"))
                    },
                    onLoadReaderChapters = {
                        val target = readerArchiveTarget
                        if (target != null) viewModel.loadBookChaptersForProgress(target.bookId, target.isDevice)
                        else emptyList()
                    },
                    onDeleteReaderDataSession = { sessionId ->
                        if (readerLibraryBook != null) viewModel.deleteArchiveSession(readerLibraryBook, sessionId)
                        else Result.failure(IllegalStateException("Book not in library"))
                    },
                    onUpdateReaderDataCompletion = { completion, completedAtMs ->
                        val target = readerArchiveTarget
                        if (target != null) viewModel.updateArchiveCompletionDate(target, readerLibraryBook, completion, completedAtMs)
                        else Result.failure(IllegalStateException("Sample book"))
                    },
                    onDeleteReaderDataCompletion = { completionId ->
                        if (readerLibraryBook != null) viewModel.deleteArchiveCompletion(readerLibraryBook, completionId)
                        else Result.failure(IllegalStateException("Book not in library"))
                    },
                    deviceVault = viewModel.vault,
                    remoteStore = viewModel.remoteStore,
                    serverForSession = viewModel::currentServer,
                    onScheduleAnnotationFlush = viewModel::schedulePendingFlush,
                    loadCover = viewModel::loadCoverBytes,
                    onUpdateAppearance = viewModel::updateAppearance,
                    onApplyThemePatch = viewModel::applyThemePatch,
                    onSelectPreset = viewModel::selectReaderPreset,
                    onCreatePreset = viewModel::createReaderPreset,
                    onDeletePreset = viewModel::deleteReaderPreset,
                    onSetBookOverride = viewModel::setBookAppearanceOverride,
                    loadThemeResource = { kind, id, cacheOnly ->
                        viewModel.loadReaderThemeResource(themeAccount, kind, id, cacheOnly)
                    },
                    themeController = remember(
                        themeAccount,
                        state.accountProfile?.role,
                        state.accountReaderTheme,
                        state.readerThemeGeneration,
                    ) {
                        val isOwner = state.accountProfile?.role == "owner"
                        val canUpload = themeAccount != null &&
                            (isOwner || (state.accountReaderTheme?.allowUserResourceUpload ?: true))
                        val scopeKey = themeAccount?.scopeKey ?: "device"
                        val localFonts = viewModel.readingResources.deviceFonts().map { entry ->
                            app.bookdock.android.model.ReaderFontOption(
                                id = entry.id,
                                name = entry.name,
                                isServer = false,
                                isDevice = true,
                                canDelete = true,
                            )
                        }
                        val builtinFonts = viewModel.readingResources.builtinCatalog().map { builtin ->
                            app.bookdock.android.model.ReaderFontOption(
                                id = builtin.id,
                                name = builtin.name,
                                isServer = false,
                                builtin = builtin,
                                isDownloaded = viewModel.readingResources.isBuiltinDownloaded(builtin),
                            )
                        }
                        val accountNames = state.accountReaderTheme?.availableFontNames.orEmpty()
                        val serverFonts = state.accountReaderTheme?.availableFonts.orEmpty()
                            .filterNot { it.startsWith("device-") }
                            .map { fid ->
                                app.bookdock.android.model.ReaderFontOption(
                                    id = fid,
                                    name = accountNames[fid] ?: fid,
                                    isServer = true,
                                )
                            }
                        val hiddenIds = state.accountReaderTheme?.hiddenFontIDs.orEmpty()
                        val fontPrefs = state.accountReaderTheme?.fontPreferences.orEmpty()
                        val visibleFonts = (
                            listOf(
                                app.bookdock.android.model.ReaderFontOption(
                                    id = app.bookdock.android.model.ReaderFontOption.SYSTEM_FONT_ID,
                                    name = systemFontLabel,
                                    isServer = false,
                                ),
                            ) + localFonts.filterNot {
                                viewModel.prefs.isFontHidden(scopeKey, it.id, isServer = false)
                            } + builtinFonts.filterNot {
                                viewModel.prefs.isFontHidden(scopeKey, it.id, isServer = false)
                            } + serverFonts.filterNot {
                                it.id in hiddenIds || fontPrefs[it.id]?.enabled == false
                            }
                            ).distinctBy { it.id }
                        app.bookdock.android.ui.reader.ReaderThemeController(
                            store = viewModel.readingResources,
                            prefs = viewModel.prefs,
                            orderSync = viewModel.readingOrderSync,
                            catalogOps = viewModel.themeCatalogBridge,
                            orderScope = scopeKey,
                            canManageAccountThemes = themeAccount != null,
                            canUploadServerResources = canUpload,
                            isOwner = isOwner,
                            deviceThemesRaw = viewModel.readingResources.deviceThemes(),
                            accountThemesRaw = state.accountReaderTheme?.customThemes,
                            // Strict owner guard matching iOS: `server?.accountInfo?.role == "owner"`.
                            ownedInstanceThemes = if (isOwner) {
                                state.accountReaderTheme?.instanceThemes?.let { raw ->
                                    runCatching {
                                        app.bookdock.android.model.ReaderThemeLibraryHelper.instanceThemeLibrary(raw)
                                    }.getOrNull()
                                }
                            } else {
                                null
                            },
                            visibleFonts = visibleFonts,
                            hasUndoDeletion = viewModel.hasUndoThemeDeletion(),
                            loadImageBytes = viewModel::loadThemeImageBytes,
                            onSavePalette = viewModel::saveThemePalette,
                            onSaveCssCard = viewModel::saveThemeCssCard,
                            onSaveDefinition = viewModel::saveThemeDefinition,
                            onCopyResource = viewModel::copyThemeResource,
                            onResetBuiltin = viewModel::resetBuiltinTheme,
                            onDeleteCards = viewModel::deleteThemeCards,
                            onUndoDeletion = viewModel::undoThemeDeletion,
                            onImportPackage = viewModel::importThemePackage,
                            onExportPackage = viewModel::exportThemePackage,
                            onReorderAccountThemes = viewModel::reorderAccountThemes,
                            onStartTrial = {},
                        )
                    },
                    onSetTrialImages = { viewModel.trialImages = it },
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
                    loadAutoReadingPreferences = viewModel.prefs::loadAutoReadingPreferences,
                    saveAutoReadingPreferences = viewModel.prefs::saveAutoReadingPreferences,
                    speechHost = remember(viewModel.deviceTtsStore) {
                        app.bookdock.android.ui.reader.ReaderSpeechHost(
                            deviceTtsStore = viewModel.deviceTtsStore,
                            loadPreferences = viewModel.prefs::loadSpeechPreferences,
                            savePreferences = viewModel.prefs::saveSpeechPreferences,
                        )
                    },
                    rulesStore = viewModel.readingRules,
                    orderSync = viewModel.readingOrderSync,
                    connectedAccount = themeAccount,
                    isOwner = state.accountProfile?.role == "owner",
                    lookupHost = remember(themeAccount) {
                        app.bookdock.android.ui.reader.ReaderLookupHost(
                            dictionary = app.bookdock.android.ui.reader.ReaderDictionaryHost(
                                storeFactory = { viewModel.createDictionaryStore(themeAccount) },
                                gatewayProvider = { viewModel.dictionaryGateway(themeAccount) },
                                exportRoot = viewModel.dictionaryExportDir,
                            ),
                            translation = app.bookdock.android.ui.reader.ReaderTranslationHost(
                                prefs = viewModel.prefs,
                                serverProvider = { themeAccount?.let(viewModel::currentServer) },
                                account = themeAccount,
                                aiStore = viewModel.readerAiStore,
                            ),
                        )
                    },
                    aiHost = remember(themeAccount, viewModel.readerAiStore) {
                        app.bookdock.android.ui.reader.ReaderAiHost(
                            aiStore = viewModel.readerAiStore,
                            serverProvider = { themeAccount?.let(viewModel::currentServer) },
                        )
                    },
                    onReloadReplacements = viewModel::reloadReaderReplacements,
                    onApplyPendingReplacements = viewModel::applyPendingReaderReplacements,
                    onDismissPendingReplacements = viewModel::dismissPendingReaderReplacements,
                    onRetryOpen = viewModel::retryOpenReader,
                    onClose = viewModel::closeReader,
                    onOpenAuthor = { author ->
                        viewModel.closeReader()
                        activeNavController.openProfile(author)
                    },
                    endOfBookHost = app.bookdock.android.ui.reader.ReaderEndOfBookHost(
                        loadContext = { content, offline ->
                            viewModel.loadEndOfBookContext(content, offline)
                        },
                        finishReading = { content, offline ->
                            viewModel.finishReaderBook(content, offline)
                        },
                        saveReview = { mode, draft ->
                            when (mode) {
                                is app.bookdock.android.ui.interactions.ReviewEditorMode.Device -> {
                                    val bookId = (activeReader.content as? app.bookdock.android.model.ReadingContent.Device)?.bookId
                                        ?: return@ReaderEndOfBookHost Result.failure(IllegalStateException("Device book not found"))
                                    viewModel.saveDeviceReview(bookId, draft, mode.existing).map { }
                                }
                                is app.bookdock.android.ui.interactions.ReviewEditorMode.Server ->
                                    viewModel.saveServerReview(mode.bookVersionId, mode.existing, draft).map { }
                            }
                        },
                        uploadReviewImage = { bookVersionId, draftId, targetId, file, fileName, mimeType ->
                            viewModel.uploadReviewImage(bookVersionId, draftId, targetId, file, fileName, mimeType)
                        },
                        cancelReviewImageDraft = viewModel::cancelReviewImageDraft,
                        loadContentImage = viewModel::loadContentImageBytes,
                    ),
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

            val toastHaptics = LocalHapticFeedback.current
            LaunchedEffect(state.toastMessage, state.toastStyle) {
                if (state.toastMessage != null) {
                    val feedback = when (state.toastStyle) {
                        app.bookdock.android.ui.components.BookdockToastStyle.ERROR,
                        app.bookdock.android.ui.components.BookdockToastStyle.WARNING,
                        -> HapticFeedbackType.LongPress
                        app.bookdock.android.ui.components.BookdockToastStyle.SUCCESS -> HapticFeedbackType.TextHandleMove
                        app.bookdock.android.ui.components.BookdockToastStyle.INFO -> null
                    }
                    feedback?.let { toastHaptics.performHapticFeedback(it) }
                }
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
                    style = state.toastStyle,
                    onDismiss = viewModel::dismissToast,
                    actionLabel = state.toastActionLabel,
                    onAction = viewModel::invokeToastAction,
                    hazeState = if (state.activeReader == null) hazeState else null,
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
    settingsBadgeCount: Int = 0,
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
            .then(surfaceModifier)
            .pointerInput(Unit) {
                // Consume taps, long-presses, and drags over the divider, side padding,
                // and navigation-bar inset so underlying full-screen tabs cannot be hit.
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility),
            contentAlignment = Alignment.Center,
        ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .height(50.dp)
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
                    RootTab.ARCHIVE -> if (selected) {
                        Icons.Filled.Assessment
                    } else {
                        Icons.Outlined.Assessment
                    }
                    RootTab.SETTINGS -> if (selected) {
                        Icons.Filled.Settings
                    } else {
                        Icons.Outlined.Settings
                    }
                }
                val label = when (tab) {
                    RootTab.LIBRARY -> R.string.tab_library
                    RootTab.ARCHIVE -> R.string.tab_archive
                    RootTab.SETTINGS -> R.string.tab_settings
                }
                val tint = if (selected) colors.ink else colors.inkSecondary

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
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
                    Box {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(21.dp),
                        )
                        if (tab == RootTab.SETTINGS && settingsBadgeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(7.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(androidx.compose.ui.graphics.Color(0xFFFF3B30)),
                            )
                        }
                    }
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
}
