package app.bookdock.android.ui

import app.bookdock.android.model.ArchiveSummary
import app.bookdock.android.model.CoverTier
import app.bookdock.android.model.effectiveLastReadAtMs
import app.bookdock.android.data.server.ArchiveHome
import app.bookdock.android.data.server.ArchiveHomeStore
import java.time.LocalDate
import kotlinx.coroutines.ensureActive
import app.bookdock.android.data.device.DeviceReadingStatistics
import app.bookdock.android.data.device.DeviceReadingWordCount
import app.bookdock.android.model.ArchiveStatsRange
import app.bookdock.android.model.ArchiveReadCache
import app.bookdock.android.model.MetadataExecution
import app.bookdock.android.model.MetadataSearchCandidate
import app.bookdock.android.model.MetadataSearchResult
import app.bookdock.android.model.ArchiveBookStat
import app.bookdock.android.model.ArchiveStatsSnapshot
import app.bookdock.android.model.ArchiveDailyPoint
import app.bookdock.android.model.ArchiveBookQuery
import app.bookdock.android.model.ArchiveReviewItem
import app.bookdock.android.model.BatchOperationResult
import app.bookdock.android.model.BookArchiveDetail
import app.bookdock.android.model.BookArchiveTarget
import app.bookdock.android.model.BookImportDestination
import app.bookdock.android.model.LibraryListDensity
import app.bookdock.android.model.LibraryViewMode
import app.bookdock.android.model.ReaderMark
import android.content.Context
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.LruCache
import androidx.core.content.ContextCompat
import app.bookdock.android.R
import app.bookdock.android.data.device.DeviceBookImporter
import app.bookdock.android.data.device.DeviceCatalogMembership
import app.bookdock.android.data.device.DeviceCatalogProjection
import app.bookdock.android.data.device.DeviceCatalogSnapshot
import app.bookdock.android.data.device.DeviceCatalogStore
import app.bookdock.android.data.device.DevicePreferences
import app.bookdock.android.data.device.DeviceVaultDatabase
import app.bookdock.android.data.device.ImportException
import app.bookdock.android.data.device.OpeningReplacementRules
import app.bookdock.android.data.device.ReadingReplacementStore
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.cachedMetadataConfiguration
import app.bookdock.android.data.server.cachedPersonalMetadataSources
import app.bookdock.android.data.server.cachedPersonalSourceIcon
import app.bookdock.android.data.server.dictionaryGateway
import app.bookdock.android.data.server.installMetadataSourceFromGitHub
import app.bookdock.android.data.server.installMetadataSourceFromZip
import app.bookdock.android.data.server.metadataDeviceGrant
import app.bookdock.android.data.server.metadataSourceVariables
import app.bookdock.android.data.server.removeMetadataSource
import app.bookdock.android.data.server.saveMetadataSourceVariables
import app.bookdock.android.data.server.testMetadataConnection
import app.bookdock.android.data.server.transferMetadataSource
import app.bookdock.android.data.server.updateMetadataConfiguration
import app.bookdock.android.data.server.BookTransfer
import app.bookdock.android.data.server.CachedServerBookEntry
import app.bookdock.android.data.server.CatalogSync
import app.bookdock.android.data.server.DeviceVaultTransferSource
import app.bookdock.android.data.server.LocalCatalogProgress
import app.bookdock.android.data.server.OpenedServerPublication
import app.bookdock.android.data.server.PublicationEntryBytes
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.data.server.SessionStore
import app.bookdock.android.data.server.TransferException
import app.bookdock.android.data.server.UploadTransferProgress
import app.bookdock.android.data.server.retryReadingReconnect
import app.bookdock.android.model.AccountProfile
import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.CatalogVisibility
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.DirectoryOrderGroup
import app.bookdock.android.model.DirectoryRow
import app.bookdock.android.model.DirectorySortPreference
import app.bookdock.android.model.InstanceInfo
import app.bookdock.android.model.GridColumnsMode
import app.bookdock.android.model.HiddenServerLookup
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.LibraryInvitePreview
import app.bookdock.android.model.LibrarySourceFilter
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderOverrideGroup
import app.bookdock.android.model.ReaderReadStatus
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.model.ServerTag
import app.bookdock.android.model.SyncStatusSummary
import app.bookdock.android.model.ThemeMode
import app.bookdock.android.model.sha256Hex
import app.bookdock.android.model.sortDirectoryCategories
import app.bookdock.android.model.sortDirectoryShelves
import app.bookdock.android.model.sortDirectoryTags
import app.bookdock.android.reader.PublicationSource
import app.bookdock.android.reader.ReaderEndOfBookContext
import app.bookdock.android.reader.ReaderEndOfBookState
import app.bookdock.android.reader.ReaderWebViewWarmup
import app.bookdock.android.reader.ResidentReaderSlot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.format.DateTimeFormatter
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicLong

data class ActiveReaderSession(
    val generation: Long,
    val title: String,
    val author: String?,
    val format: String,
    val paletteSeed: String,
    val customPaletteId: String?,
    val coverItem: LibraryBookItem?,
    val content: ReadingContent,
    val source: PublicationSource?,
    val initialProgress: ReadingProgress?,
    val resolveReplacementRules: (suspend () -> String)? = null,
    val initialReplacementRulesJson: String? = null,
    val pendingReplacementRulesJson: String? = null,
    val offlineMode: Boolean = false,
    val opening: Boolean = false,
    val openError: String? = null,
    val displayedProgressVersion: Long? = null,
    val pendingRemoteSync: RemotePositionUpdate? = null,
    val remountKey: Int = 0,
    val ready: Boolean = false,
    val needsBackgroundRevalidate: Boolean = false,
    val viewport: ReaderViewport = ReaderViewport(),
    val openedAtNanos: Long = System.nanoTime(),
) {
    val resumeProgress: ReadingProgress? get() = viewport.progress ?: initialProgress
}

// Keep the rendered position across host remounts without publishing app state on every scroll.
class ReaderViewport {
    var progress: ReadingProgress? = null
        internal set
}

data class RemotePositionUpdate(val progress: ReadingProgress, val requestedAt: Long)

data class ActiveUpload(
    val id: String,
    val deviceBookId: String,
    val progress: UploadTransferProgress = UploadTransferProgress.Preparing,
    val isVisible: Boolean = false,
) {
    val canCancel: Boolean
        get() = progress != UploadTransferProgress.Completed
}

data class DuplicateUploadPrompt(
    val deviceBookId: String,
    val title: String,
)

// Confined to the main dispatcher along with the active reader.
internal class OpenReaderRevalidation(private val result: Deferred<Boolean>) {
    private var consumers = 0
    val isActive: Boolean get() = result.isActive

    suspend fun await(): Boolean {
        consumers++
        try {
            return result.await()
        } finally {
            consumers--
            if (consumers == 0) result.cancel()
        }
    }

    fun cancel() = result.cancel()
}

data class CachedServerStorageItem(
    val bookId: String,
    val title: String,
    val author: String?,
    val format: String,
    val bytes: Long,
    val isExplicitDownload: Boolean,
    val serverBook: ServerBook? = null,
)

data class AppUiState(
    val appThemeMode: ThemeMode = ThemeMode.SYSTEM,
    val appearance: ReaderAppearanceConfig = ReaderAppearanceConfig(),
    val accountReaderTheme: ReaderThemeSource? = null,
    val readerThemeGeneration: Long = 0L,
    val gridColumns: GridColumnsMode = GridColumnsMode.AUTO,
    val coverDisplayMode: CoverDisplayMode = CoverDisplayMode.FULL_BOTTOM,
    val libraryViewMode: LibraryViewMode = LibraryViewMode.GRID,
    val libraryListDensity: LibraryListDensity = LibraryListDensity.COMPACT,
    val galleryMotionEnabled: Boolean = true,
    val correspondingTitle: String? = null,
    val defaultImportDestination: BookImportDestination = BookImportDestination.DEVICE,
    val normalizeTitle: Boolean = true,
    val trashAutoCleanDays: Int = 30,
    val serverVersion: String? = null,
    val sourceFilter: LibrarySourceFilter = LibrarySourceFilter.ALL,
    val formatFilter: String? = null,
    val readStatusFilter: String? = null,
    val sortField: BookSortField = BookSortField.LAST_READ,
    val sortOrder: BookSortOrder = BookSortOrder.DESC,
    val sharedSortField: BookSortField = BookSortField.CREATED_AT,
    val sharedSortOrder: BookSortOrder = BookSortOrder.DESC,
    val authorFilter: String? = null,
    val seriesFilter: String? = null,
    val showsHiddenBooks: Boolean = false,
    val searchQuery: String = "",
    val fullLibrarySearch: Boolean = false,
    val librarySearchHistory: List<String> = emptyList(),
    val serverSearchBooks: List<ServerBook>? = null,
    val serverSearchLoading: Boolean = false,
    val viewingTrash: Boolean = false,

    // Server / account state
    val connectedAccount: ServerAccount? = null,
    val accountProfile: AccountProfile? = null,
    val instanceInfo: InstanceInfo? = null,
    val libraries: List<ServerLibrary> = emptyList(),
    val restoringPersonalLibraryName: String? = null,
    val devicePersonalLibraryName: String? = null,
    val deviceCatalogSnapshot: DeviceCatalogSnapshot = DeviceCatalogSnapshot(),
    val activeLibrary: ServerLibrary? = null, // null = Personal Library
    val syncStatus: SyncStatusSummary = SyncStatusSummary(),
    val connecting: Boolean = false,
    val connectError: String? = null,

    // Library state
    val deviceBooks: List<DeviceBook> = emptyList(),
    val trashedDeviceBooks: List<DeviceBook> = emptyList(),
    val serverBooks: List<ServerBook> = emptyList(),
    val trashedServerBooks: List<ServerBook> = emptyList(),
    val loadingTrash: Boolean = false,
    val trashError: String? = null,
    val trashResolved: Boolean = false,
    val storageResolved: Boolean = false,
    val storageError: String? = null,
    val catalogVisibility: CatalogVisibility? = null,
    val cachedCatalogVisibility: CatalogVisibility? = null,
    val visibilityLoadedLibraryId: String? = null,
    val directoryShelves: List<ServerShelf> = emptyList(),
    val directoryCategories: List<ServerCategory> = emptyList(),
    val directoryTags: List<ServerTag> = emptyList(),
    val directoryLoading: Boolean = false,
    val directoryError: String? = null,
    val selectedShelfId: String? = null,
    val categoryDirectOnly: Boolean = false,
    val directorySession: Long = 0,
    val deviceCatalogUnavailable: Boolean = false,
    val selectedCategoryPath: List<String>? = null,
    val selectedTagName: String? = null,
    val enabledDirectoryModules: Set<DirectoryKind> = DirectoryKind.entries.toSet(),
    val directorySorts: Map<DirectoryKind, DirectorySortPreference> = emptyMap(),
    val localServerProgress: Map<String, LocalCatalogProgress> = emptyMap(),
    val downloadedBookIds: Set<String> = emptySet(),
    val downloadingBookIds: Set<String> = emptySet(),
    val cachedServerStorage: List<CachedServerStorageItem> = emptyList(),
    val deviceBookStorageBytes: Map<String, Long> = emptyMap(),
    val loadingCatalog: Boolean = false,
    val userRefreshing: Boolean = false,
    val deviceCatalogLoaded: Boolean = false,
    val catalogInitialized: Boolean = false,
    val hasCatalogSnapshot: Boolean = false,
    val libraryLoadError: String? = null,
    val importingDeviceBook: Boolean = false,
    val activeUploads: Map<String, ActiveUpload> = emptyMap(),
    val duplicateUploadPrompt: DuplicateUploadPrompt? = null,
    val highlightedBookId: String? = null,

    // Active detail & reader
    val detailBookId: String? = null,
    // Catalog rows follow the default edition, which can change while this work is open.
    val sharedDetailAnchor: LibraryBookItem.Server? = null,
    val sharedDetailVersions: List<ServerBook> = emptyList(),
    val selectedDetailVersion: String? = null,
    val sharedDetailAccessDenied: Boolean = false,
    val sharedVisibilitySaving: Boolean = false,
    val updatingReadStatus: Boolean = false,
    val collectingVersionLinkId: String? = null,
    val serverBookDetails: Map<String, ServerBook> = emptyMap(),
    val loadingDetailBookId: String? = null,
    val detailLoadErrorBookId: String? = null,
    val activeReader: ActiveReaderSession? = null,

    // Reading archive & timer
    val archiveStatsRange: app.bookdock.android.model.ArchiveStatsRange = app.bookdock.android.model.ArchiveStatsRange.WEEK,
    val archivePeriodOffset: Int = 0,
    val automaticReadingTimer: Boolean = true,
    val readerShowTimerPill: Boolean = true,
    val readerChromePrefs: app.bookdock.android.model.ReaderChromePreferences = app.bookdock.android.model.ReaderChromePreferences(),
    val readerSelectionPrefs: app.bookdock.android.model.ReaderSelectionToolbarPreferences = app.bookdock.android.model.ReaderSelectionToolbarPreferences(),
    val readerSingleHandMode: Boolean = false,
    val readerPortraitLock: Boolean = false,
    // Social, profile & notifications
    val localProfile: app.bookdock.android.data.device.LocalProfile = app.bookdock.android.data.device.LocalProfile(),
    val localAvatarBytes: ByteArray? = null,
    val profilePreferences: app.bookdock.android.model.ProfilePreferences = app.bookdock.android.model.ProfilePreferences(),
    val unreadNotificationCount: Int = 0,
    val readingGoals: app.bookdock.android.model.ReadingGoals = app.bookdock.android.model.ReadingGoals(),
    val archiveModuleOrder: List<app.bookdock.android.model.ArchiveModule> = app.bookdock.android.model.ArchiveModule.defaultOrder,
    val hiddenArchiveModules: Set<app.bookdock.android.model.ArchiveModule> = emptySet(),
    val archiveSnapshot: app.bookdock.android.model.ArchiveStatsSnapshot = app.bookdock.android.model.ArchiveStatsSnapshot(),
    val archiveBooks: List<app.bookdock.android.model.ArchiveBookStat> = emptyList(),
    val archiveStatsRevision: Long = 0,
    val archiveStatsDetail: ArchiveStatsSnapshot? = null,
    val archiveStatsLoading: Boolean = false,
    val archiveStatsFailed: Boolean = false,
    val pendingWidgetDeepLink: app.bookdock.android.widget.BookDockDeepLink? = null,
    val archiveHasSnapshot: Boolean = false,
    val archiveLoading: Boolean = false,
    val archiveError: String? = null,
    val archiveSummaryCardOrder: List<app.bookdock.android.model.ArchiveSummaryCard> =
        app.bookdock.android.model.ArchiveSummaryCard.DEFAULT_ORDER,
    val enabledArchiveSummaryCards: Set<app.bookdock.android.model.ArchiveSummaryCard> =
        app.bookdock.android.model.ArchiveSummaryCard.DEFAULTS,
    val archiveSummaryComparison: Boolean = false,
    val archiveComparisonSnapshot: app.bookdock.android.model.ArchiveStatsSnapshot? = null,
    val archiveSelectedDay: String? = null,
    val archiveDaySnapshot: app.bookdock.android.model.ArchiveStatsSnapshot? = null,
    val archiveDayLoading: Boolean = false,
    val archiveComparisonFailed: Boolean = false,
    val archiveBookQuery: app.bookdock.android.model.ArchiveBookQuery = app.bookdock.android.model.ArchiveBookQuery(),
    val archiveListBooks: List<app.bookdock.android.model.ArchiveBookStat> = emptyList(),
    val archiveListLoading: Boolean = false,
    val archiveListError: String? = null,
    val archiveOwner: app.bookdock.android.model.BookArchiveTarget? = null,
    val archiveBookDetail: app.bookdock.android.model.BookArchiveDetail? = null,
    val archiveBookDetailLoading: Boolean = false,
    val archiveBookDetailError: String? = null,
    val archiveBookMarks: List<app.bookdock.android.model.ReaderMark> = emptyList(),
    val archiveBookReviews: List<app.bookdock.android.model.ArchiveReviewItem> = emptyList(),
    val archiveBookNotesLoading: Boolean = false,
    val archiveBookNotesError: String? = null,
    val archiveBookNotesBusy: Boolean = false,
    val archiveBookNotesMutationError: String? = null,
    val archiveBookNotesRevisionId: String = "",
    val archiveBookSessionsLoadingMore: Boolean = false,
    val bookSummaryCardOrder: List<app.bookdock.android.model.BookSummaryCard> =
        app.bookdock.android.model.BookSummaryCard.DEFAULT_ORDER,
    val enabledBookSummaryCards: Set<app.bookdock.android.model.BookSummaryCard> =
        app.bookdock.android.model.BookSummaryCard.DEFAULTS,

    // Transient feedback
    val toastMessage: String? = null,
    val toastStyle: app.bookdock.android.ui.components.BookdockToastStyle =
        app.bookdock.android.ui.components.BookdockToastStyle.INFO,
    val toastActionLabel: String? = null,
) {
    val isConnected: Boolean get() = connectedAccount != null

    /**
     * Mirrors iOS `AppModel.allowsServerUpload`: owners always bypass; members require a loaded
     * instance response permitting uploads (`allowUserUpload != false`).
     */
    val allowsServerUpload: Boolean
        get() = isConnected && (accountProfile?.role == "owner" || instanceInfo?.allowUserUpload == true)

    fun activeUploadFor(deviceBookId: String): ActiveUpload? =
        activeUploads.values.firstOrNull { it.deviceBookId == deviceBookId }

    fun isMigrating(deviceBookId: String): Boolean = activeUploadFor(deviceBookId) != null

    val totalStorageBytes: Long
        get() = cachedServerStorage.sumOf { it.bytes } + deviceBookStorageBytes.values.sum()

    val personalLibrary: ServerLibrary?
        get() = libraries.firstOrNull { it.isPrivate }

    val sharedLibraries: List<ServerLibrary>
        get() = libraries.filter { it.isShared && it.isJoined }

    val trashCount: Int
        get() = trashedDeviceBooks.size + if (isConnected) trashedServerBooks.size else 0

    // Directory selection (shelf/category/tag) is library context, not a filter-menu filter (mirrors iOS AppModel.hasActiveFilters).
    val hasActiveFilters: Boolean
        get() = (!viewingTrash && searchQuery.isNotBlank()) || authorFilter != null || seriesFilter != null ||
            formatFilter != null || (!viewingTrash && readStatusFilter != null) ||
            (isConnected && activeLibrary == null && sourceFilter != LibrarySourceFilter.ALL)

    val canManageClassification: Boolean
        get() = !isConnected || activeLibrary == null || activeLibrary.canManage

    fun deviceCatalogProjection(showHidden: Boolean = true): DeviceCatalogProjection {
        val visibleBooks = if (showHidden) deviceBooks else deviceBooks.filterNot(::deviceHidden)
        val shelfCounts = mutableMapOf<String, Int>()
        val directCatCounts = mutableMapOf<List<String>, Int>()
        val subtreeCatCounts = mutableMapOf<List<String>, Int>()
        val allCatPaths = mutableSetOf<List<String>>()
        val tagCounts = mutableMapOf<String, Int>()
        for (book in visibleBooks) {
            val m = deviceCatalogSnapshot.membership[book.id] ?: continue
            m.shelfId?.let { shelfCounts[it] = (shelfCounts[it] ?: 0) + 1 }
            if (m.categoryPath.isNotEmpty()) {
                directCatCounts[m.categoryPath] = (directCatCounts[m.categoryPath] ?: 0) + 1
                for (len in 1..m.categoryPath.size) {
                    val prefix = m.categoryPath.subList(0, len)
                    allCatPaths.add(prefix)
                    subtreeCatCounts[prefix] = (subtreeCatCounts[prefix] ?: 0) + 1
                }
            }
            for (tag in m.tags.distinct()) {
                tagCounts[tag] = (tagCounts[tag] ?: 0) + 1
            }
        }
        val catStates = deviceCatalogSnapshot.valueStates.filter { it.kind == DirectoryKind.CATEGORY }.associateBy { it.value }
        val tagStates = deviceCatalogSnapshot.valueStates.filter { it.kind == DirectoryKind.TAG }.associateBy { it.value }
        val shelves = deviceCatalogSnapshot.shelves
            .filter { showHidden || !it.hidden }
            .map { s ->
                ServerShelf(
                    id = s.id, name = s.name, bookCount = shelfCounts[s.id] ?: 0,
                    pinned = s.pinned, hidden = s.hidden, sortOrder = s.sortOrder,
                    createdAtMs = s.createdAtMs, updatedAtMs = s.updatedAtMs,
                )
            }
        val categories = allCatPaths.mapIndexed { idx, path ->
            val key = path.joinToString(DeviceCatalogStore.CATEGORY_SEP)
            val st = catStates[key]
            val parentId = if (path.size > 1) path.dropLast(1).joinToString(DeviceCatalogStore.CATEGORY_SEP) else null
            ServerCategory(
                id = key, path = path, name = path.last(), parentId = parentId,
                bookCount = directCatCounts[path] ?: 0, subtreeBookCount = subtreeCatCounts[path] ?: 0,
                pinned = st?.pinned ?: false, hidden = st?.hidden ?: false,
                sortOrder = st?.sortOrder ?: idx, createdAtMs = st?.createdAtMs ?: 0L, updatedAtMs = st?.updatedAtMs ?: 0L,
            )
        }.filter { showHidden || !it.hidden }
        val tags = tagCounts.entries.mapIndexed { idx, (name, count) ->
            val st = tagStates[name]
            ServerTag(
                name = name, bookCount = count,
                pinned = st?.pinned ?: false, hidden = st?.hidden ?: false,
                sortOrder = st?.sortOrder ?: idx, createdAtMs = st?.createdAtMs ?: 0L, updatedAtMs = st?.updatedAtMs ?: 0L,
            )
        }.filter { showHidden || !it.hidden }
        return DeviceCatalogProjection(
            shelves = shelves,
            categories = categories,
            tags = tags,
            shelfCounts = shelfCounts,
        )
    }

    val usesDeviceDirectory get() = activeLibrary == null && (!isConnected || sourceFilter == LibrarySourceFilter.ALL || sourceFilter == LibrarySourceFilter.DEVICE)
    val usesServerDirectory get() = activeLibrary != null || (isConnected && sourceFilter != LibrarySourceFilter.DEVICE)

    fun accountShelfKey(id: String): String = connectedAccount?.let { "account:${it.scopeKey}:$id" } ?: id

    private val hiddenDeviceShelves by lazy {
        deviceCatalogSnapshot.shelves.filter { it.hidden }.map { it.id }.toSet() +
            makeHiddenServerLookup().hiddenShelfIds.map(::accountShelfKey)
    }
    private val hiddenDeviceValues by lazy {
        deviceCatalogSnapshot.valueStates.filter { it.hidden }.map { it.kind to it.value }.toSet()
    }

    fun deviceHidden(book: DeviceBook): Boolean {
        if (book.hidden || deviceCatalogUnavailable) return true
        val m = deviceCatalogSnapshot.membership[book.id] ?: return false
        if (m.shelfId in hiddenDeviceShelves) return true
        if (m.tags.any { DirectoryKind.TAG to it in hiddenDeviceValues }) return true
        return m.categoryPath.indices.any {
            DirectoryKind.CATEGORY to m.categoryPath.take(it + 1).joinToString(DeviceCatalogStore.CATEGORY_SEP) in hiddenDeviceValues
        }
    }

    fun directory(includeHidden: Boolean = showsHiddenBooks): DeviceCatalogProjection {
        val local = if (usesDeviceDirectory) deviceCatalogProjection(includeHidden) else DeviceCatalogProjection()
        val account = if (activeLibrary != null) emptyList() else directoryShelves
            .filter { includeHidden || !it.hidden }
            .map { shelf ->
                val count = local.shelfCounts[accountShelfKey(shelf.id)] ?: 0
                val remoteCount = if (includeHidden) shelf.bookCount else shelf.visibleCount
                shelf.copy(bookCount = count + if (usesServerDirectory) remoteCount else 0)
            }
        val cats = local.categories.associateBy { it.path }.toMutableMap()
        val tags = local.tags.associateBy { it.name }.toMutableMap()
        if (usesServerDirectory) {
            val visibleOnly = !includeHidden && activeLibrary == null
            for (row in directoryCategories) {
                if (visibleOnly && row.visibleSubtreeCount == 0) continue
                val match = cats[row.path]
                cats[row.path] = row.copy(
                    bookCount = (if (visibleOnly) row.visibleCount else row.bookCount) + (match?.bookCount ?: 0),
                    subtreeBookCount = (if (visibleOnly) row.visibleSubtreeCount else row.subtreeBookCount) + (match?.subtreeBookCount ?: 0),
                )
            }
            for (row in directoryTags) {
                if (visibleOnly && row.visibleCount == 0) continue
                val count = if (visibleOnly) row.visibleCount else row.bookCount
                tags[row.name] = row.copy(bookCount = count + (tags[row.name]?.bookCount ?: 0))
            }
        }
        val visibleCategories = cats.values.filter { row ->
            includeHidden || row.path.indices.none { cats[row.path.take(it + 1)]?.hidden == true }
        }.map { row ->
            row.copy(parentId = cats[row.path.dropLast(1)]?.id)
        }
        return DeviceCatalogProjection(
            shelves = account + local.shelves,
            categories = visibleCategories,
            tags = tags.values.filter { includeHidden || !it.hidden },
        )
    }

    fun directoryOrderGroups(kind: DirectoryKind): List<DirectoryOrderGroup> {
        val device = if (usesDeviceDirectory) deviceCatalogProjection() else DeviceCatalogProjection()
        val manual = DirectorySortPreference()
        return listOf(false, true).flatMap { local ->
            val rows = when (kind) {
                DirectoryKind.SHELF -> sortDirectoryShelves(
                    if (local) device.shelves else directoryShelves, manual,
                ).map { DirectoryRow.Shelf(it) }
                DirectoryKind.CATEGORY -> sortDirectoryCategories(
                    if (local) device.categories else if (usesServerDirectory) directoryCategories else emptyList(), manual,
                ).map { DirectoryRow.Category(it) }
                DirectoryKind.TAG -> sortDirectoryTags(
                    if (local) device.tags else if (usesServerDirectory) directoryTags else emptyList(), manual,
                ).map { DirectoryRow.Tag(it) }
            }
            rows.groupBy { row ->
                val parent = (row as? DirectoryRow.Category)?.category?.path?.dropLast(1)?.firstOrNull()
                parent to row.pinned
            }.map { (key, siblings) -> DirectoryOrderGroup(local, key.first, key.second, siblings) }
        }
    }

    internal fun sameLibrarySession(other: AppUiState): Boolean =
        directorySession == other.directorySession && connectedAccount == other.connectedAccount &&
            activeLibrary?.id == other.activeLibrary?.id && personalLibrary?.id == other.personalLibrary?.id &&
            viewingTrash == other.viewingTrash

    fun withoutDirectory() = copy(
        directoryShelves = emptyList(), directoryCategories = emptyList(), directoryTags = emptyList(),
        selectedShelfId = null, selectedCategoryPath = null, selectedTagName = null, categoryDirectOnly = false,
        directoryLoading = false, directorySession = directorySession + 1,
        catalogVisibility = null, cachedCatalogVisibility = null, visibilityLoadedLibraryId = null,
    )

    fun reconcileDirectory(): AppUiState {
        if (selectedShelfId == null && selectedCategoryPath == null && selectedTagName == null) return this
        val rows = directory()
        val path = selectedCategoryPath?.takeIf { path -> path.isEmpty() || rows.categories.any { it.path == path } }
        return copy(
            selectedShelfId = selectedShelfId?.takeIf { id -> rows.shelves.any { it.id == id } },
            selectedTagName = selectedTagName?.takeIf { name -> rows.tags.any { it.name == name } },
            selectedCategoryPath = path,
            categoryDirectOnly = categoryDirectOnly && path != null && rows.categories.any { it.path.dropLast(1) == path },
        )
    }

    fun directorySort(kind: DirectoryKind): DirectorySortPreference =
        directorySorts[kind] ?: DirectorySortPreference()

    internal fun applyLocalProgress(book: ServerBook): ServerBook {
        val local = localServerProgress[book.id] ?: return book
        if (local.revisionId != null && local.revisionId != book.revisionId) return book
        val serverTs = book.lastReadAtMs ?: 0L
        return if (local.lastReadAtMs >= serverTs) {
            book.copy(
                progressPercent = local.progressPercent,
                lastReadAtMs = maxOf(serverTs, local.lastReadAtMs),
            )
        } else {
            book
        }
    }

    fun resolveBookByStableId(stableId: String): LibraryBookItem? {
        if (stableId.startsWith("device:")) {
            val id = stableId.removePrefix("device:")
            val dev = deviceBooks.firstOrNull { it.id == id }
                ?: trashedDeviceBooks.firstOrNull { it.id == id }
            return dev?.let { LibraryBookItem.Device(it) }
        }
        if (stableId.startsWith("server:")) {
            val id = stableId.removePrefix("server:")
            val base = serverSearchBooks?.firstOrNull { it.id == id }
                ?: serverBooks.firstOrNull { it.id == id }
                ?: trashedServerBooks.firstOrNull { it.id == id }
                ?: serverBookDetails[id]
                ?: return null
            val detail = serverBookDetails[id]
            // Catalog and detail carry the same work timestamp. A full detail response can
            // explicitly clear metadata, while progress and visibility belong to the shelf.
            val merged = if (detail == null || base.sharedLibraryId != null ||
                (base.updatedAtMs != null && detail.updatedAtMs != null && base.updatedAtMs > detail.updatedAtMs) ||
                (base.revisionId != null && detail.revisionId != null && base.revisionId != detail.revisionId)
            ) base else base.copy(
                title = detail.title.ifBlank { base.title },
                authors = detail.authors,
                wordCount = detail.wordCount ?: base.wordCount,
                description = detail.description,
                publisher = detail.publisher,
                coverKey = detail.coverKey,
                coverVersion = detail.coverVersion,
                coverUrl = detail.coverUrl,
                coverPaletteKey = detail.coverPaletteKey ?: base.coverPaletteKey,
                coverPaletteId = detail.coverPaletteId,
                language = detail.language,
                published = detail.published,
                isbn = detail.isbn,
                series = detail.series,
                seriesIndex = detail.seriesIndex,
                subjects = detail.subjects,
                categoryPath = detail.categoryPath,
                tags = detail.tags,
                shelfId = detail.shelfId,
                readStatus = if (detail.updatedAtMs != null && (base.updatedAtMs == null || detail.updatedAtMs > base.updatedAtMs)) {
                    detail.readStatus ?: base.readStatus
                } else {
                    base.readStatus ?: detail.readStatus
                },
                source = detail.source ?: base.source,
                sourceLibraryName = if (detail.source != null) detail.sourceLibraryName else base.sourceLibraryName,
                sourceUnavailable = detail.sourceUnavailable || base.sourceUnavailable,
                readable = detail.readable,
                descriptionOverridden = detail.descriptionOverridden,
                rawBookmetaJson = detail.rawBookmetaJson ?: base.rawBookmetaJson,
                updatedAtMs = detail.updatedAtMs ?: base.updatedAtMs,
                createdAtMs = detail.createdAtMs ?: base.createdAtMs,
                fileSize = detail.fileSize.takeIf { it > 0L } ?: base.fileSize,
            )
            return LibraryBookItem.Server(
                book = applyLocalProgress(merged),
                isDownloaded = id in downloadedBookIds,
            )
        }
        return null
    }

    fun makeHiddenServerLookup(): HiddenServerLookup {
        val targetLibraryId = activeLibrary?.id ?: personalLibrary?.id
        return hiddenServerLookupFor(targetLibraryId)
    }

    fun makePrivateHiddenServerLookup(): HiddenServerLookup =
        hiddenServerLookupFor(personalLibrary?.id)

    private fun hiddenServerLookupFor(targetLibraryId: String?): HiddenServerLookup {
        val current = catalogVisibility?.takeIf { targetLibraryId == visibilityLoadedLibraryId }
        val rules = current?.fillingMissingFrom(cachedCatalogVisibility) ?: cachedCatalogVisibility
        return HiddenServerLookup(
            hiddenShelfIds = rules?.hiddenShelfIds.orEmpty(),
            hiddenCategoryPaths = rules?.hiddenCategoryPaths.orEmpty(),
            hiddenTagNames = rules?.hiddenTagNames.orEmpty(),
            fallbackToEffectiveHidden = current?.shelvesKnown != true || current.classificationsKnown != true,
            shelvesKnown = rules?.shelvesKnown == true,
            classificationsKnown = rules?.classificationsKnown == true,
        )
    }

    fun hiddenServerArchiveBookIds(): Set<String> {
        if (showsHiddenBooks) return emptySet()
        val lookup = makePrivateHiddenServerLookup()
        return buildSet {
            serverBooks.forEach { if (it.sharedLibraryId == null && lookup.isHidden(it)) add(it.id) }
            trashedServerBooks.forEach { if (it.sharedLibraryId == null && lookup.isHidden(it)) add(it.id) }
            serverBookDetails.values.forEach { if (it.sharedLibraryId == null && lookup.isHidden(it)) add(it.id) }
        }
    }

    fun isBookEffectivelyHidden(item: LibraryBookItem): Boolean = when (item) {
        is LibraryBookItem.Device -> deviceHidden(item.book)
        is LibraryBookItem.Server -> item.book.hidden || makeHiddenServerLookup().isHidden(item.book)
    }

    internal fun selectSharedDetail(versions: List<ServerBook>, base: ServerBook): ServerBook? {
        val canManage = activeLibrary?.let { it.id == base.sharedLibraryId && it.canManage } == true
        val readable = versions.filter { it.readable }
        val pool = if (canManage) readable else readable.filter { it.versionStatus != "unlisted" && it.effectiveHidden != true }
        val wanted = selectedDetailVersion ?: base.libraryVersionLinkId
        return pool.firstOrNull { it.libraryVersionLinkId != null && it.libraryVersionLinkId == wanted }
            ?: pool.firstOrNull { it.libraryVersionLinkId != null && it.libraryVersionLinkId == it.defaultVersionLinkId }
            ?: pool.firstOrNull()
    }

    fun detailBase(): LibraryBookItem? = sharedDetailAnchor?.takeIf { it.stableId == detailBookId }
        ?: detailBookId?.let(::resolveBookByStableId)

    internal fun withVersions(base: ServerBook, versions: List<ServerBook>): AppUiState {
        val selected = selectSharedDetail(versions, base)
        return copy(
            sharedDetailVersions = versions,
            selectedDetailVersion = selected?.libraryVersionLinkId,
            sharedDetailAccessDenied = selected == null,
        )
    }

    fun detailItem(base: LibraryBookItem): LibraryBookItem {
        val selected = sharedDetailVersions.firstOrNull { it.libraryVersionLinkId == selectedDetailVersion }
            ?: return base
        return LibraryBookItem.Server(applyLocalProgress(selected), selected.id in downloadedBookIds)
    }

    fun canReadDetail(book: ServerBook?): Boolean {
        if (book?.readable == false) return false
        val libraryId = book?.sharedLibraryId ?: return true
        val canManage = activeLibrary?.let { it.id == libraryId && it.canManage } == true
        return !sharedDetailAccessDenied && (canManage ||
            (book.effectiveHidden != true && book.versionStatus != "unlisted"))
    }

    internal fun detailWarmupCandidate(): ServerBook? {
        if (viewingTrash || !isConnected) return null
        val item = detailBase()?.let(::detailItem) as? LibraryBookItem.Server
        return item?.book?.takeIf { canReadDetail(it) }
    }

    internal fun recentWarmupCandidate(visibleBooks: List<LibraryBookItem>): ServerBook? {
        if (viewingTrash || !isConnected || activeLibrary != null || sourceFilter == LibrarySourceFilter.DEVICE) return null
        return visibleBooks.asSequence()
            .filterIsInstance<LibraryBookItem.Server>()
            .map { it.book }
            .filter { it.readStatus == "reading" && it.lastReadAtMs != null && !it.revisionId.isNullOrBlank() }
            .maxByOrNull { it.lastReadAtMs ?: 0L }
    }

    val effectiveSortField: BookSortField get() = if (activeLibrary == null) sortField else sharedSortField
    val effectiveSortOrder: BookSortOrder get() = if (activeLibrary == null) sortOrder else sharedSortOrder

    private fun matchesMetadataFilters(item: LibraryBookItem): Boolean {
        if (authorFilter != null && item.authorNames.none { it.equals(authorFilter, ignoreCase = true) }) return false
        if (seriesFilter != null && !item.seriesName.equals(seriesFilter, ignoreCase = true)) return false
        if (formatFilter != null && !item.format.equals(formatFilter, ignoreCase = true)) return false
        if (!viewingTrash && activeLibrary == null && readStatusFilter != null) {
            val status = when (item) {
                is LibraryBookItem.Device -> item.book.readStatus
                is LibraryBookItem.Server -> item.book.readStatus
            } ?: "idle"
            if (!status.equals(readStatusFilter, ignoreCase = true)) return false
        }
        if (selectedShelfId != null) {
            val shelf = when (item) {
                is LibraryBookItem.Server -> item.book.shelfId
                is LibraryBookItem.Device -> deviceCatalogSnapshot.membership[item.book.id]?.shelfId
            }
            val expected = if (item is LibraryBookItem.Device && !DeviceCatalogStore.isDeviceShelfId(selectedShelfId)) {
                accountShelfKey(selectedShelfId)
            } else selectedShelfId
            if (shelf != expected) return false
        }
        if (selectedCategoryPath != null) {
            val path = when (item) {
                is LibraryBookItem.Server -> item.book.categoryPath
                is LibraryBookItem.Device -> deviceCatalogSnapshot.membership[item.book.id]?.categoryPath.orEmpty()
            }
            if (categoryDirectOnly && activeLibrary != null && path != selectedCategoryPath) return false
            if (selectedCategoryPath.isEmpty()) {
                if (path.isNotEmpty()) return false
            } else if (path.size < selectedCategoryPath.size || path.subList(0, selectedCategoryPath.size) != selectedCategoryPath) {
                return false
            }
        }
        if (selectedTagName != null) {
            val tags = when (item) {
                is LibraryBookItem.Server -> item.book.tags
                is LibraryBookItem.Device -> deviceCatalogSnapshot.membership[item.book.id]?.tags.orEmpty()
            }
            if (selectedTagName !in tags) return false
        }
        return true
    }

    internal fun awaitingLibraryContent(hasVisibleBooks: Boolean): Boolean {
        if (hasVisibleBooks) return false
        if (!deviceCatalogLoaded || !catalogInitialized) return true
        return if (viewingTrash) loadingTrash && !trashResolved
        else (loadingCatalog && !hasCatalogSnapshot) || serverSearchLoading
    }

    val visibleBooks: List<LibraryBookItem>
        get() {
            val query = searchQuery.trim()
            if (viewingTrash) {
                val deviceItems = trashedDeviceBooks.map { LibraryBookItem.Device(it) }
                val serverItems = if (isConnected) {
                    trashedServerBooks.map { sb ->
                        LibraryBookItem.Server(book = sb, isDownloaded = sb.id in downloadedBookIds)
                    }
                } else {
                    emptyList()
                }
                val combined = when (if (isConnected) sourceFilter else LibrarySourceFilter.ALL) {
                    LibrarySourceFilter.DEVICE -> deviceItems
                    LibrarySourceFilter.SERVER -> serverItems
                    else -> deviceItems + serverItems
                }
                return combined
                    .filter { matchesSearch(it, query) }
                    .sortedWith(
                        compareByDescending<LibraryBookItem> { it.deletedAtMs ?: 0L }
                            .thenBy { it.stableId }
                    )
            }

            val hiddenLookup = if (!showsHiddenBooks) makeHiddenServerLookup() else null
            val searchResults = serverSearchBooks.takeIf { query.isNotEmpty() }
            val availableServerBooks = (searchResults ?: serverBooks)
                .groupBy { it.libraryBookId ?: it.id }
                .values.map { versions ->
                    versions.firstOrNull { it.libraryVersionLinkId != null && it.libraryVersionLinkId == it.defaultVersionLinkId }
                        ?: versions.first()
                }
                .distinctBy { it.id }
            fun matches(item: LibraryBookItem): Boolean = matchesMetadataFilters(item) &&
                ((item is LibraryBookItem.Server && searchResults != null) || matchesSearch(item, query, fullLibrarySearch))

            if (activeLibrary != null) {
                val items = availableServerBooks
                    .filter { sb ->
                        hiddenLookup == null || (!hiddenLookup.isHidden(sb) && !hiddenLookup.needsDirectory(sb))
                    }
                    .map { sb ->
                        LibraryBookItem.Server(
                            book = applyLocalProgress(sb),
                            isDownloaded = sb.id in downloadedBookIds,
                        )
                    }
                    .filter(::matches)
                return sortLibraryItems(items, effectiveSortField, effectiveSortOrder)
            }

            val deviceItems = deviceBooks
                .filter { showsHiddenBooks || !deviceHidden(it) }
                .map { LibraryBookItem.Device(it) }
            val serverItems = if (isConnected) {
                availableServerBooks
                    .filter { sb ->
                        hiddenLookup == null || (!hiddenLookup.isHidden(sb) && !hiddenLookup.needsDirectory(sb))
                    }
                    .map { sb ->
                        LibraryBookItem.Server(
                            book = applyLocalProgress(sb),
                            isDownloaded = sb.id in downloadedBookIds,
                        )
                    }
            } else {
                emptyList()
            }
            val combined = when (if (isConnected) sourceFilter else LibrarySourceFilter.ALL) {
                LibrarySourceFilter.ALL -> deviceItems + serverItems
                LibrarySourceFilter.DEVICE -> deviceItems
                LibrarySourceFilter.SERVER -> serverItems
                LibrarySourceFilter.DOWNLOADED -> serverItems.filter { it.isDownloaded }
            }.filter(::matches)

            return sortLibraryItems(combined, sortField, sortOrder)
        }

    companion object {
        internal fun matchesSearch(item: LibraryBookItem, trimmedQuery: String, full: Boolean = false): Boolean {
            if (trimmedQuery.isEmpty()) return true
            if (item.title.contains(trimmedQuery, ignoreCase = true)) return true
            if (item.authorNames.any { it.contains(trimmedQuery, ignoreCase = true) }) return true
            if (item.seriesName?.contains(trimmedQuery, ignoreCase = true) == true) return true
            if (!full) return false
            val fields = when (item) {
                is LibraryBookItem.Device -> listOf(
                    item.book.fileName, item.book.fileMetadata?.description,
                    item.book.fileMetadata?.publisher, item.book.fileMetadata?.isbn,
                )
                is LibraryBookItem.Server -> listOf(item.book.description, item.book.publisher, item.book.isbn) +
                    item.book.categoryPath + item.book.tags
            }
            return fields.any { it?.contains(trimmedQuery, ignoreCase = true) == true }
        }

        private val pinyinCollator: ThreadLocal<java.text.Collator> = ThreadLocal.withInitial {
            java.text.Collator.getInstance(java.util.Locale.forLanguageTag("zh-Hans-u-co-pinyin"))
        }

        private fun compareCatalogText(left: String, right: String): Int =
            pinyinCollator.get()?.compare(left, right) ?: left.compareTo(right, ignoreCase = true)

        /**
         * Mirrors `packages/shared/src/library-sort.ts` (`compareBookSortItems`):
         * pinned books always lead, missing values stay last regardless of direction,
         * names use `zh-Hans-u-co-pinyin` collation, and `stableId` breaks ties.
         */
        internal fun sortLibraryItems(
            items: List<LibraryBookItem>,
            field: BookSortField,
            order: BookSortOrder,
        ): List<LibraryBookItem> {
            val dir = if (order == BookSortOrder.ASC) 1 else -1
            return items.sortedWith { a, b ->
                if (a.pinned != b.pinned) return@sortedWith if (a.pinned) -1 else 1
                val compared = when (field) {
                    BookSortField.LAST_READ -> {
                        val la = effectiveLastReadAtMs(a.lastReadAtMs, a.addedAtMs)
                        val lb = effectiveLastReadAtMs(b.lastReadAtMs, b.addedAtMs)
                        la.compareTo(lb) * dir
                    }
                    BookSortField.TITLE -> compareCatalogText(a.title, b.title) * dir
                    BookSortField.AUTHOR -> {
                        val aa = a.displayAuthor?.takeIf { it.isNotBlank() }
                        val bb = b.displayAuthor?.takeIf { it.isNotBlank() }
                        when {
                            aa == null && bb == null -> 0
                            aa == null -> 1
                            bb == null -> -1
                            else -> compareCatalogText(aa, bb) * dir
                        }
                    }
                    BookSortField.PROGRESS -> a.progressPercent.compareTo(b.progressPercent) * dir
                    BookSortField.SIZE -> a.fileSize.compareTo(b.fileSize) * dir
                    BookSortField.CREATED_AT -> a.addedAtMs.compareTo(b.addedAtMs) * dir
                }
                if (compared != 0) compared else a.stableId.compareTo(b.stableId)
            }
        }
    }
}

internal suspend fun MutableStateFlow<AppUiState>.refreshBookDetail(
    item: LibraryBookItem.Server,
    isCurrentSession: () -> Boolean,
    privateDetail: suspend (String) -> ServerBook,
    sharedVersions: suspend (String, String) -> List<ServerBook>,
) {
    val request = currentCoroutineContext()
    val book = item.book
    val library = book.sharedLibraryId
    // A replacement request can have exactly the same account, book and version.
    fun current() = request.isActive && isCurrentSession() && value.detailBookId == item.stableId
    if (!current()) return
    update { it.copy(loadingDetailBookId = book.id, detailLoadErrorBookId = null) }
    try {
        if (library == null) {
            val detail = privateDetail(book.id)
            if (current()) update { it.copy(serverBookDetails = it.serverBookDetails + (book.id to detail)) }
        } else {
            val versions = sharedVersions(library, book.libraryBookId ?: throw ServerException.InvalidResponse())
            if (current()) update { state ->
                state.withVersions(book, versions)
            }
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        val denied = (error as? ServerException)?.isPermissionOrMissing == true
        if (current()) update { state ->
            state.copy(
                detailLoadErrorBookId = book.id,
                serverBookDetails = if (library == null && denied) state.serverBookDetails - book.id else state.serverBookDetails,
                sharedDetailAccessDenied = library != null && (denied || state.sharedDetailAccessDenied),
                sharedDetailVersions = if (library != null && denied) emptyList() else state.sharedDetailVersions,
            )
        }
    } finally {
        if (current()) update { it.copy(loadingDetailBookId = null) }
    }
}

private data class VisibleCatalogScope(
    val server: BookDockServer,
    val libraryId: String?,
    val filters: VisibleCatalogFilters,
    val readingChanges: Long,
)

private data class VisibleCatalogFilters(
    val source: LibrarySourceFilter,
    val search: String,
    val fullSearch: Boolean,
    val showHidden: Boolean,
    val author: String?,
    val series: String?,
    val sortField: BookSortField,
    val sortOrder: BookSortOrder,
)

private fun AppUiState.visibleCatalogFilters() = VisibleCatalogFilters(
    sourceFilter, searchQuery.trim(), fullLibrarySearch, showsHiddenBooks, authorFilter, seriesFilter,
    effectiveSortField, effectiveSortOrder,
)

class AppViewModel(context: Context) {
    private val appContext = context.applicationContext
    private val localizedContext: Context
        get() = ContextCompat.getContextForLanguage(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val vault = DeviceVaultDatabase(appContext)
    val prefs = DevicePreferences(appContext)
    val localProfileStore = app.bookdock.android.data.device.LocalProfileStore(appContext)
    val readingResources = app.bookdock.android.data.device.ReadingResourcesStore(appContext)
    val readingRules = app.bookdock.android.data.device.ReadingRulesStore(appContext)
    val readingOrderSync = app.bookdock.android.data.ReadingOrderSync(appContext)
    private val replacementStore = ReadingReplacementStore(appContext.filesDir)
    val sessionStore = SessionStore(appContext)
    val catalogSync = CatalogSync(appContext)
    val remoteStore = RemoteReadingStore(appContext)
    private val deviceCatalog = DeviceCatalogStore(appContext)
    private val importer = DeviceBookImporter(appContext, vault)
    private val transferSource = DeviceVaultTransferSource(
        vault = vault,
        deviceCatalog = deviceCatalog,
        hasPendingDraft = { bookId ->
            val bookKey = "reader.device.$bookId"
            val drafts = loadStoredTimerDrafts()
            drafts.values.any { it.isDevice && it.key == bookKey } ||
                (readingTimer.draft != null && readingTimerContent?.bookKey == bookKey)
        },
        rulesProvider = { readingRules.deviceRules() },
    )
    private val bookTransfer = BookTransfer(File(appContext.filesDir, "Transfers"), transferSource)
    private val uploadJobs = mutableMapOf<String, Job>()
    private val uploadVisibilityJobs = mutableMapOf<String, Job>()
    private val readingTimer = app.bookdock.android.reader.AutomaticReadingTimer()
    private var readingTimerContent: ReadingContent? = null
    private val timerBody = app.bookdock.android.reader.AutomaticTimerBody()
    private var timerClaim: app.bookdock.android.reader.AutomaticTimerClaim? = null
    private var manualTimerClaim: app.bookdock.android.reader.AutomaticTimerClaim? = null
    private var activeManualTimerId: String? = null
    private val timerSettlement = Mutex()
    private val timerUploads = Mutex()
    private var timerUploadJob: Job? = null
    private val deferredUploads = mutableMapOf<Triple<String?, String, String>, Long>()
    private var timerLoopJob: Job? = null
    private var nextUploadRetryAtMs = 0L
    private var uploadRetryBackoffMs = 10_000L
    private var serverSupportsReadingGoals: Boolean? = null
    private val goalWrites = Mutex()
    private var readingGoalsWriteRevision = 0L
    private data class StatsKey(
        val from: String?, val to: String?, val breakdown: Boolean, val heatmap: Boolean,
        val account: String?, val hidden: Boolean, val day: LocalDate, val zone: String,
    )

    private data class CachedNotes(
        val marks: List<ReaderMark>,
        val reviews: List<ArchiveReviewItem>,
        val revision: String,
    )

    private val archiveHomeStore = ArchiveHomeStore(java.io.File(appContext.cacheDir, "ArchiveHome"))
    private val statsCache = ArchiveReadCache<StatsKey, ArchiveStatsSnapshot>(12)
    private val heatmapCache = ArchiveReadCache<StatsKey, List<ArchiveDailyPoint>>(1)
    private fun archiveBookKey(target: BookArchiveTarget): String =
        "${target.accountScope.orEmpty()}|${target.isDevice}|${target.imported}|${target.bookId}"
    private val bookCache = ArchiveReadCache<String, BookArchiveDetail>(24)
    private val notesCache = ArchiveReadCache<String, CachedNotes>(24)
    private val listCache = ArchiveReadCache<ArchiveBookQuery, List<ArchiveBookStat>>(12)
    private var archiveStatsJob: Job? = null

    private fun invalidateArchiveReads(discard: Boolean = false) {
        archiveStatsJob?.cancel()
        archiveComparisonJob?.cancel()
        archiveDayJob?.cancel()
        statsCache.clear()
        heatmapCache.clear()
        bookCache.clear()
        notesCache.clear()
        listCache.clear()
        lastDeviceArchiveAllBooks = emptyList()
        _state.update {
            it.copy(
                archiveStatsRevision = it.archiveStatsRevision + 1,
                archiveStatsDetail = if (discard) null else it.archiveStatsDetail,
                archiveStatsLoading = false, archiveStatsFailed = false,
                archiveDaySnapshot = null, archiveDayLoading = false,
                archiveComparisonSnapshot = null, archiveComparisonFailed = false,
            )
        }
    }

    private var archiveRefreshJob: Job? = null
    private var widgetSyncJob: Job? = null
    private var archiveComparisonJob: Job? = null
    private var archiveDayJob: Job? = null
    private var archiveListJob: Job? = null
    private var lastDeviceArchiveAllBooks: List<app.bookdock.android.model.ArchiveBookStat> = emptyList()
    private var archiveBookJob: Job? = null
    private var archivePageJob: Job? = null
    private var archiveGeneration = 0L
    private var archiveBookNotesJob: Job? = null

    private val _state = MutableStateFlow(
        AppUiState(
            appThemeMode = prefs.loadAppThemeMode(),
            appearance = prefs.loadAppearance(),
            archiveStatsRange = prefs.loadArchiveStatsRange(),
            automaticReadingTimer = prefs.loadAutomaticReadingTimer(),
            readerShowTimerPill = prefs.loadReaderShowTimerPill(),
            readerChromePrefs = prefs.loadReaderChromePreferences(),
            readerSelectionPrefs = prefs.loadSelectionToolbarPreferences(),
            readerSingleHandMode = prefs.loadReaderSingleHandMode(),
            readerPortraitLock = prefs.loadReaderPortraitLock(),
            localProfile = localProfileStore.load(),
            localAvatarBytes = localProfileStore.loadAvatarBytes(),
            readingGoals = prefs.loadReadingGoals(),
            archiveModuleOrder = prefs.loadArchiveModuleOrder(),
            hiddenArchiveModules = prefs.loadHiddenArchiveModules(),
            archiveSummaryCardOrder = prefs.loadArchiveSummaryCardOrder(),
            enabledArchiveSummaryCards = prefs.loadEnabledArchiveSummaryCards(),
            archiveSummaryComparison = prefs.loadArchiveSummaryComparison(),
            bookSummaryCardOrder = prefs.loadBookSummaryCardOrder(),
            enabledBookSummaryCards = prefs.loadEnabledBookSummaryCards(),
            gridColumns = prefs.loadGridColumns(),
            coverDisplayMode = prefs.loadCoverDisplayMode(),
            libraryViewMode = prefs.loadLibraryViewMode(),
            libraryListDensity = prefs.loadLibraryListDensity(),
            galleryMotionEnabled = prefs.loadGalleryMotionEnabled(),
            defaultImportDestination = prefs.loadDefaultImportDestination(),
            normalizeTitle = prefs.loadNormalizeTitle(),
            trashAutoCleanDays = prefs.loadTrashAutoCleanDays(),
            sourceFilter = prefs.loadSourceFilter(),
            sortField = prefs.loadSortField(),
            fullLibrarySearch = prefs.loadFullLibrarySearch(),
            librarySearchHistory = prefs.loadLibrarySearchHistory(),
            sortOrder = prefs.loadSortOrder(),
            sharedSortField = prefs.loadSharedSortField(),
            sharedSortOrder = prefs.loadSharedSortOrder(prefs.loadSharedSortField()),
            restoringPersonalLibraryName = prefs.loadRestoringPersonalLibraryName(),
            devicePersonalLibraryName = prefs.loadDevicePersonalLibraryName(),
            enabledDirectoryModules = prefs.loadEnabledDirectoryModules(),
            directorySorts = DirectoryKind.entries.associateWith { prefs.loadDirectorySort(it) },
        )
    )
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    @Volatile
    private var activeServer: BookDockServer? = null
    private val sessionGenerationCounter = AtomicLong(0L)
    @Volatile
    private var catalogRequestGeneration = 0L
    private var librarySearchJob: Job? = null
    private var detailJob: Job? = null
    private var debouncedFlushJob: Job? = null
    private var reconnectSyncJob: Job? = null
    private var temporaryReaderFile: File? = null
    private var readerOpeningJob: Job? = null
    private var readerRulesJob: Job? = null
    private var readerWarmupJob: Job? = null
    private var readerWarmupCandidate: ServerBook? = null
    private var readerRevalidation: OpenReaderRevalidation? = null
    private var toastJob: Job? = null
    private var toastAction: (() -> Unit)? = null
    private var highlightJob: Job? = null
    private var lastDeviceProgressSaveJob: Job? = null
    private var recentVisibleRefresh: Pair<VisibleCatalogScope, Long>? = null
    private var catalogReadingChanges = 0L
    private var rootTab = RootTab.LIBRARY
    private var appForegrounded = false
    private var visibleRefreshJob: Job? = null
    private val visibleCatalogRefresh = Mutex()
    private var lastServerProgressSaveJob: Job? = null
    private var lastRenderProcessCrashMs: Long = 0L
    @Volatile
    private var networkWasLost: Boolean = false

    private val readerThemeWrites = Mutex()
    @Volatile
    var trialImages: Map<String, PublicationEntryBytes> = emptyMap()
    private val nativeJsHost by lazy { app.bookdock.android.data.device.NativeJsHost(appContext) }
    val themeCatalogBridge by lazy { app.bookdock.android.data.device.ThemeCatalogBridge(nativeJsHost, ownsHost = false) }
    val nativeDomainBridge by lazy { app.bookdock.android.data.device.NativeDomainBridge(nativeJsHost, ownsHost = false) }
    val deviceTtsStore by lazy {
        app.bookdock.android.data.device.DeviceTtsStore(
            directory = File(appContext.filesDir, "TTS"),
            isCurrentServer = { activeServer === it },
            provider = app.bookdock.android.data.device.DeviceTtsProvider(
                secretStore = metadataSecretStore,
                edgeCodec = app.bookdock.android.data.device.NativeDomainEdgeSpeechCodec(nativeDomainBridge),
            ),
        )
    }
    val readerAiStore by lazy {
        val sp = appContext.getSharedPreferences("bookdock_reader_ai", android.content.Context.MODE_PRIVATE)
        val kv = object : app.bookdock.android.data.device.AiKeyValueStore {
            override fun getString(key: String): String? = sp.getString(key, null)
            override fun putString(key: String, value: String?) {
                sp.edit().apply {
                    if (value == null) remove(key) else putString(key, value)
                }.apply()
            }
            override fun getLong(key: String): Long? =
                if (sp.contains(key)) sp.getLong(key, 0L) else null
            override fun putLong(key: String, value: Long?) {
                sp.edit().apply {
                    if (value == null) remove(key) else putLong(key, value)
                }.apply()
            }
        }
        app.bookdock.android.data.device.ReaderAiStore(
            directory = appContext.filesDir,
            provider = app.bookdock.android.data.device.DeviceAiProvider(metadataSecretStore),
            kvStore = kv,
            jsEngine = app.bookdock.android.data.device.NativeAiJsBridge(nativeJsHost, ownsHost = false),
        )
    }
    val deviceHistoryImport = app.bookdock.android.data.device.DeviceHistoryImport(
        app.bookdock.android.data.device.DeviceHistoryImport.defaultFile(appContext.filesDir),
    )
    private val weReadCredentialStore by lazy { app.bookdock.android.data.device.DeviceWeReadCredentialStore(appContext) }
    private val metadataSecretStore by lazy { app.bookdock.android.data.device.KeystoreSecretBlobStore(appContext) }
    val metadataCredentials by lazy { app.bookdock.android.data.device.DeviceMetadataCredentials(metadataSecretStore) }
    val metadataSecrets by lazy {
        app.bookdock.android.data.device.MetadataSecrets(
            store = metadataSecretStore,
            grantsRootDir = File(appContext.filesDir, "MetadataGrants"),
        )
    }
    val metadataSourceOwner by lazy {
        app.bookdock.android.data.device.MetadataSourceOwner(prefs, metadataCredentials)
    }
    private val personalSourceHttp by lazy { app.bookdock.android.data.device.PersonalSourceHttp() }
    val deviceMetadataLookup by lazy {
        app.bookdock.android.data.device.DeviceMetadataLookup(appContext, metadataCredentials)
    }
    val personalMetadataEngine by lazy {
        app.bookdock.android.data.device.PersonalMetadataEngine(appContext, personalSourceHttp)
    }
    val devicePersonalMetadataStore by lazy {
        app.bookdock.android.data.device.DevicePersonalMetadataStore(
            rootDir = File(appContext.filesDir, "MetadataSources"),
            secrets = metadataSecrets,
            engine = personalMetadataEngine,
            http = personalSourceHttp,
        )
    }
    val deviceWeReadImport by lazy {
        app.bookdock.android.data.device.DeviceWeReadImport(
            credentialStore = weReadCredentialStore,
            historyImport = deviceHistoryImport,
            vault = vault,
            domainBridge = nativeDomainBridge,
            skillKeyProvider = { metadataCredentials.key(app.bookdock.android.data.device.DeviceMetadataCredentials.PROVIDER_WEREAD) },
        )
    }
    private var lastThemeDeletion: app.bookdock.android.model.ReaderThemeDeletion? = null
    private val missingCovers = LruCache<String, Long>(256)
    private val coverCache = LruCache<String, ByteArray>(96)
    private val avatarCache = LruCache<String, ByteArray>(64)
    private val contentImageCache = LruCache<String, ByteArray>(32)
    private var lastArchiveHomeRefreshMs: Long = 0L
    private val avatarInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<ByteArray?>>()
    private val contentImageInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<ByteArray?>>()
    private val coverInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<ByteArray?>>()
    private val coverDiskCacheRoot = File(appContext.cacheDir, "Covers").apply { mkdirs() }
    private val avatarDiskCacheRoot = File(appContext.cacheDir, "Avatars").apply { mkdirs() }
    private val contentImageDiskCacheRoot = File(appContext.cacheDir, "ContentImages").apply { mkdirs() }

    init {
        registerConnectivityMonitor()
        ensureTimerLoop()
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { transferSource.recoverCleanup() } }
                .onFailure { showToast(localizedContext.getString(R.string.directory_read_error)) }
            val deviceLoad = launch { reloadDeviceBooks(deferCleanup = true) }
            restoreSavedSession(deviceLoad)
            deviceLoad.join()
            if (_state.value.connectedAccount == null) refreshStorageSummary(force = false)
        }
    }

    private fun registerConnectivityMonitor() {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val activeCaps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        val hasValidatedNetwork = activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        if (!hasValidatedNetwork) {
            networkWasLost = true
        }
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                private var awaitingValidation: Network? = null

                override fun onLost(network: Network) {
                    networkWasLost = true
                    if (awaitingValidation == network) awaitingValidation = null
                    scope.launch { reconnectSyncJob?.cancel() }
                }

                override fun onAvailable(network: Network) {
                    if (networkWasLost) {
                        networkWasLost = false
                        awaitingValidation = network
                        scheduleReconnectSync()
                    }
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    if ((networkWasLost || awaitingValidation == network) &&
                        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ) {
                        networkWasLost = false
                        awaitingValidation = null
                        scheduleReconnectSync()
                    }
                }
            })
        }
    }

    private fun scheduleReconnectSync() {
        scope.launch {
            reconnectSyncJob?.cancel()
            reconnectSyncJob = scope.launch reconnect@{
                val server = activeServer ?: return@reconnect
                val account = _state.value.connectedAccount ?: return@reconnect
                retryReadingReconnect { refreshConnectedReading(server, account) }
            }
        }
    }

    // --- Preferences ---

    fun setAppThemeMode(mode: ThemeMode) {
        prefs.saveAppThemeMode(mode)
        _state.update { it.copy(appThemeMode = mode) }
    }

    fun selectReaderPreset(generation: Long, presetId: String?) {
        val state = _state.value
        if (state.activeReader?.generation != generation) return
        prefs.saveActivePreset(state.connectedAccount, presetId)
        invalidateReaderTheme()
    }

    fun createReaderPreset(generation: Long, name: String, snapshot: JSONObject) {
        val title = name.trim()
        if (title.isEmpty()) return
        val preset = JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("name", title).put("snapshot", snapshot)
        editReaderPresets(generation, { _state.value.connectedAccount != null }) { ReaderThemeSource.addPreset(it, preset) }
    }

    fun deleteReaderPreset(generation: Long, id: String) {
        editReaderPresets(generation, { source -> source.isAccountPreset(id) }, onSaved = {
            val account = _state.value.connectedAccount
            val state = _state.value
            val reader = state.activeReader
            if (reader?.generation == generation &&
                prefs.buildThemeSource(state.appearance, reader.content.bookKey, account, state.accountReaderTheme).activePresetId == id
            ) prefs.saveActivePreset(account, null)
        }) { ReaderThemeSource.removePreset(it, id) }
    }

    private fun editReaderPresets(
        generation: Long,
        accountScope: (ReaderThemeSource) -> Boolean,
        onSaved: () -> Unit = {},
        edit: (JSONObject) -> Unit,
    ) {
        val started = _state.value
        val server = activeServer
        val account = started.connectedAccount
        scope.launch {
            readerThemeWrites.withLock {
                val state = _state.value
                val reader = state.activeReader?.takeIf { it.generation == generation } ?: return@withLock
                if (state.connectedAccount != account || activeServer !== server) return@withLock
                val source = prefs.buildThemeSource(
                    state.appearance,
                    reader.content.bookKey,
                    account,
                    state.accountReaderTheme,
                    deviceThemesOverride = readingResources.deviceThemes(),
                )
                try {
                    if (server != null && account != null && accountScope(source)) {
                        val saved = server.updateReadingConfig(edit)
                        if (activeServer !== server || _state.value.connectedAccount != account) return@withLock
                        val theme = (_state.value.accountReaderTheme ?: ReaderThemeSource()).copy(readingConfig = saved)
                        prefs.saveAccountTheme(account, theme)
                        _state.update { it.copy(accountReaderTheme = theme) }
                    } else {
                        val config = JSONObject(requireNotNull(source.deviceConfig))
                        edit(config)
                        prefs.saveDeviceConfig(config)
                    }
                    onSaved()
                    invalidateReaderTheme()
                } catch (e: ServerException) {
                    if (activeServer === server && _state.value.connectedAccount == account) showToast(formatServerError(e))
                }
            }
        }
    }

    fun setBookAppearanceOverride(generation: Long, group: ReaderOverrideGroup?, enabled: Boolean) {
        val state = _state.value
        val reader = state.activeReader?.takeIf { it.generation == generation } ?: return
        val source = prefs.buildThemeSource(state.appearance, reader.content.bookKey, state.connectedAccount, state.accountReaderTheme)
        val settings = source.bookSettings?.let(::JSONObject) ?: JSONObject()
        if (group == null) {
            prefs.saveBookSettings(reader.content.bookKey, JSONObject())
        } else {
            if (enabled) {
                if (!settings.has(group.key)) settings.put(group.key, JSONObject())
            } else {
                settings.remove(group.key)
            }
            prefs.saveBookSettings(reader.content.bookKey, settings)
        }
        invalidateReaderTheme()
    }

    fun updateAppearance(generation: Long, before: ReaderAppearanceConfig, after: ReaderAppearanceConfig) {
        val started = _state.value
        val reader = started.activeReader?.takeIf { it.generation == generation } ?: return
        val server = activeServer
        val account = started.connectedAccount
        scope.launch {
            readerThemeWrites.withLock {
                val state = _state.value
                if (state.activeReader?.generation != generation || state.connectedAccount != account || activeServer !== server) {
                    return@withLock
                }
                val source = prefs.buildThemeSource(
                    state.appearance,
                    reader.content.bookKey,
                    account,
                    state.accountReaderTheme,
                    deviceThemesOverride = readingResources.deviceThemes(),
                )
                val device = JSONObject(requireNotNull(source.deviceConfig))
                val book = source.bookSettings?.let(::JSONObject) ?: JSONObject()
                val baseline = JSONObject(before.toCanonicalDeviceConfigJson()).getJSONObject("global")
                val next = JSONObject(after.toCanonicalDeviceConfigJson()).getJSONObject("global")
                val globals = device.getJSONObject("global")
                val presetPatch = JSONObject()
                val presetId = source.activePresetId?.takeIf(source.presets::containsKey)
                var deviceChanged = false
                var bookChanged = false
                for (field in next.keys()) {
                    val value = next.get(field)
                    if (value == baseline.opt(field)) continue
                    val group = ReaderOverrideGroup.forField(field)
                    val bookGroup = book.optJSONObject(group.key)
                    if (group == ReaderOverrideGroup.THEME) {
                        val slot = when (field) {
                            "lightReadingThemeId" -> "light"
                            "darkReadingThemeId" -> "dark"
                            else -> null
                        }
                        if (bookGroup != null && slot != null) {
                            val selections = bookGroup.optJSONObject("selections") ?: JSONObject()
                            selections.put(slot, JSONObject().put("themeId", value).put("paletteId", JSONObject.NULL))
                            bookGroup.put("selections", selections)
                            bookChanged = true
                        } else {
                            globals.put(field, value)
                            deviceChanged = true
                        }
                    } else if (bookGroup != null) {
                        bookGroup.put(field, value)
                        bookChanged = true
                    } else if (presetId != null) {
                        presetPatch.put(field, value)
                    } else {
                        globals.put(field, value)
                        deviceChanged = true
                    }
                }
                try {
                    if (presetId != null && presetPatch.length() > 0) {
                        if (source.isAccountPreset(presetId) && server != null && account != null) {
                            if (presetPatch.has("lineHeight")) {
                                presetPatch.put("lineHeight", presetPatch.getDouble("lineHeight").coerceIn(1.2, 2.5))
                            }
                            val saved = server.patchReaderPreset(presetId, presetPatch)
                            if (activeServer !== server || _state.value.connectedAccount != account) return@withLock
                            val theme = (_state.value.accountReaderTheme ?: ReaderThemeSource()).copy(readingConfig = saved)
                            prefs.saveAccountTheme(account, theme)
                            _state.update { it.copy(accountReaderTheme = theme) }
                        } else if (ReaderThemeSource.applyPresetPatch(device, presetId, presetPatch)) {
                            deviceChanged = true
                        }
                    }
                    if (deviceChanged) prefs.saveDeviceConfig(device)
                    if (bookChanged) prefs.saveBookSettings(reader.content.bookKey, book)
                } catch (e: ServerException) {
                    if (activeServer === server && _state.value.connectedAccount == account) {
                        showToast(formatServerError(e))
                    }
                } finally {
                    if (activeServer === server && _state.value.connectedAccount == account) invalidateReaderTheme()
                }
            }
        }
    }

    fun applyThemePatch(generation: Long, forBook: Boolean, fields: JSONObject) {
        val started = _state.value
        val reader = started.activeReader?.takeIf { it.generation == generation } ?: return
        val account = started.connectedAccount
        scope.launch {
            readerThemeWrites.withLock {
                val state = _state.value
                if (state.activeReader?.generation != generation || state.connectedAccount != account) return@withLock
                val source = prefs.buildThemeSource(
                    state.appearance,
                    reader.content.bookKey,
                    account,
                    state.accountReaderTheme,
                    deviceThemesOverride = readingResources.deviceThemes(),
                )
                if (forBook) {
                    val book = source.bookSettings?.let(::JSONObject) ?: JSONObject()
                    book.put(ReaderOverrideGroup.THEME.key, fields)
                    prefs.saveBookSettings(reader.content.bookKey, book)
                } else {
                    val device = JSONObject(requireNotNull(source.deviceConfig))
                    val globals = device.getJSONObject("global")
                    for (key in fields.keys()) {
                        globals.put(key, fields.get(key))
                    }
                    prefs.saveDeviceConfig(device)
                }
                invalidateReaderTheme()
            }
        }
    }

    private fun invalidateReaderTheme() {
        _state.update { it.copy(appearance = prefs.loadAppearance(), readerThemeGeneration = it.readerThemeGeneration + 1) }
    }

    fun setGridColumns(mode: GridColumnsMode) {
        prefs.saveGridColumns(mode)
        _state.update { it.copy(gridColumns = mode) }
    }

    fun setCoverDisplayMode(mode: CoverDisplayMode) {
        prefs.saveCoverDisplayMode(mode)
        _state.update { it.copy(coverDisplayMode = mode) }
    }

    fun setLibraryViewMode(mode: LibraryViewMode) {
        prefs.saveLibraryViewMode(mode)
        _state.update { it.copy(libraryViewMode = mode) }
    }

    fun setLibraryListDensity(density: LibraryListDensity) {
        prefs.saveLibraryListDensity(density)
        _state.update { it.copy(libraryListDensity = density) }
    }

    fun setGalleryMotionEnabled(enabled: Boolean) {
        prefs.saveGalleryMotionEnabled(enabled)
        _state.update { it.copy(galleryMotionEnabled = enabled) }
    }

    fun setFormatFilter(format: String?) {
        _state.update { it.copy(formatFilter = format?.lowercase()?.takeIf { f -> f.isNotBlank() }) }
        refreshLibrarySearch()
    }

    fun setReadStatusFilter(status: String?) {
        _state.update { it.copy(readStatusFilter = status?.takeIf { s -> s.isNotBlank() }) }
        refreshLibrarySearch()
    }

    fun setDefaultImportDestination(destination: BookImportDestination) {
        prefs.saveDefaultImportDestination(destination)
        _state.update { it.copy(defaultImportDestination = destination) }
    }

    private val librarySettingsMutex = Mutex()

    private fun applyLibrarySettings(server: BookDockServer, account: ServerAccount, res: app.bookdock.android.model.ServerGeneralSettings) {
        if (activeServer !== server || _state.value.connectedAccount != account) return
        prefs.cacheLibrarySettings(account.scopeKey, res.normalizeTitle, res.trashAutoCleanDays)
        _state.update { it.copy(normalizeTitle = res.normalizeTitle, trashAutoCleanDays = res.trashAutoCleanDays) }
    }

    fun setNormalizeTitle(enabled: Boolean) {
        val server = activeServer
        val account = _state.value.connectedAccount
        if (server == null || account == null) {
            prefs.saveNormalizeTitle(enabled)
            _state.update { it.copy(normalizeTitle = enabled) }
            return
        }
        scope.launch {
            runCatching { librarySettingsMutex.withLock { server.setNormalizeTitle(enabled) } }
                .onSuccess { res ->
                    applyLibrarySettings(server, account, res)
                }
                .onFailure { e ->
                    if (activeServer === server && _state.value.connectedAccount == account) showToast(formatServerError(e as? ServerException ?: ServerException.Transport(IOException(e.message))))
                }
        }
    }

    fun setTrashAutoCleanDays(days: Int) {
        val server = activeServer
        val account = _state.value.connectedAccount
        if (server == null || account == null) {
            prefs.saveTrashAutoCleanDays(days)
            _state.update { it.copy(trashAutoCleanDays = days) }
            return
        }
        scope.launch {
            runCatching { librarySettingsMutex.withLock { server.setTrashAutoCleanDays(days) } }
                .onSuccess { res ->
                    applyLibrarySettings(server, account, res)
                }
                .onFailure { e ->
                    if (activeServer === server && _state.value.connectedAccount == account) showToast(formatServerError(e as? ServerException ?: ServerException.Transport(IOException(e.message))))
                }
        }
    }

    suspend fun refreshSettingsExtras() {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        runCatching { librarySettingsMutex.withLock { server.fetchGeneralSettings() } }.onSuccess { res ->
            applyLibrarySettings(server, account, res)
        }
        runCatching { server.fetchSystemVersion() }.onSuccess { version ->
            if (activeServer === server && _state.value.connectedAccount == account && !version.isNullOrBlank()) {
                _state.update { it.copy(serverVersion = version) }
            }
        }
    }

    suspend fun loadReviewCommentLikers(reviewId: String, commentId: String): Result<List<app.bookdock.android.data.server.IdeaLiker>> =
        runCatching {
            val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
            server.reviewCommentLikers(reviewId, commentId)
        }

    suspend fun batchOrganizeBooks(
        items: List<LibraryBookItem>,
        shelfChanged: Boolean,
        shelfId: String?,
        categoryChanged: Boolean,
        categoryPath: List<String>?,
        addTags: List<String>,
        removeTags: List<String>,
    ): BatchOperationResult {
        val origin = _state.value
        val server = activeServer
        val account = origin.connectedAccount
        fun stillCurrent() = activeServer === server && origin.sameLibrarySession(_state.value)
        val succeeded = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var lastError: String? = null

        val deviceItems = items.filterIsInstance<LibraryBookItem.Device>()
        val serverItems = items.filterIsInstance<LibraryBookItem.Server>()

        if (deviceItems.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                for (item in deviceItems) {
                    runCatching {
                        checkDirectory(origin)
                        val current = _state.value.deviceCatalogSnapshot.membership[item.book.id]
                            ?: DeviceCatalogMembership()
                        val nextShelf = if (shelfChanged) {
                            if (shelfId != null && !DeviceCatalogStore.isDeviceShelfId(shelfId)) origin.accountShelfKey(shelfId)
                            else shelfId
                        } else current.shelfId
                        val nextCat = if (categoryChanged) categoryPath.orEmpty() else current.categoryPath
                        val nextTags = (current.tags + addTags).filterNot { it in removeTags }.distinct()
                        saveDeviceMembership(
                            item.book.id,
                            DeviceCatalogMembership(shelfId = nextShelf, categoryPath = nextCat, tags = nextTags),
                        )?.let { error(it) }
                    }.onSuccess {
                        succeeded.add(item.stableId)
                    }.onFailure { e ->
                        failed.add(item.stableId)
                        lastError = e.message
                    }
                }
            }
        }

        if (serverItems.isNotEmpty()) {
            if (server == null || account == null || !stillCurrent()) {
                serverItems.forEach { failed.add(it.stableId) }
            } else {
                val ids = serverItems.map { it.book.id }
                runCatching {
                    server.batchOrganizePrivateBooks(
                        ids = ids,
                        shelfChanged = shelfChanged,
                        shelfId = if (shelfId != null && DeviceCatalogStore.isDeviceShelfId(shelfId)) null else shelfId,
                        categoryChanged = categoryChanged,
                        categoryPath = categoryPath,
                        addTags = addTags,
                        removeTags = removeTags,
                    )
                }.onSuccess { res ->
                    val failedSet = res.failedIds.toSet()
                    serverItems.forEach { item ->
                        if (item.book.id in failedSet) failed.add(item.stableId)
                        else succeeded.add(item.stableId)
                    }
                    if (stillCurrent()) refreshLibrary(userInitiated = false)
                }.onFailure { e ->
                    serverItems.forEach { failed.add(it.stableId) }
                    lastError = formatServerError(e as? ServerException ?: ServerException.Transport(IOException(e.message)))
                }
            }
        }

        return BatchOperationResult(succeededIds = succeeded, failedIds = failed, errorMessage = lastError)
    }

    suspend fun batchUpdatePinned(items: List<LibraryBookItem>, pinned: Boolean): BatchOperationResult {
        val origin = _state.value
        val server = activeServer
        val account = origin.connectedAccount
        fun stillCurrent() = activeServer === server && origin.sameLibrarySession(_state.value)
        val succeeded = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var lastError: String? = null
        val deviceItems = items.filterIsInstance<LibraryBookItem.Device>()
        val serverItems = items.filterIsInstance<LibraryBookItem.Server>()
        if (deviceItems.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                for (item in deviceItems) {
                    runCatching { checkNotNull(vault.updateBookVisibility(item.book.id, pinned = pinned)) }
                        .onSuccess { succeeded.add(item.stableId) }
                        .onFailure { failed.add(item.stableId); lastError = it.message }
                }
            }
            reloadDeviceBooks()
        }
        if (serverItems.isNotEmpty()) {
            if (server == null || account == null || !stillCurrent()) {
                serverItems.forEach { failed.add(it.stableId) }
            } else {
                runCatching { server.batchUpdatePrivateBooks(serverItems.map { it.book.id }, pinned = pinned) }
                    .onSuccess { res ->
                        val failedSet = res.failedIds.toSet()
                        val updatedIds = serverItems.filterNot { it.book.id in failedSet }.map { it.book.id }.toSet()
                        serverItems.forEach { item ->
                            if (item.book.id in failedSet) failed.add(item.stableId)
                            else succeeded.add(item.stableId)
                        }
                        _state.update { st ->
                        if (!stillCurrent()) return@update st
                            st.copy(
                                serverBooks = st.serverBooks.map { if (it.id in updatedIds) it.copy(pinned = pinned) else it },
                                serverSearchBooks = st.serverSearchBooks?.map { if (it.id in updatedIds) it.copy(pinned = pinned) else it },
                            )
                        }
                    }
                    .onFailure { e ->
                        serverItems.forEach { failed.add(it.stableId) }
                        lastError = formatServerError(e as? ServerException ?: ServerException.Transport(IOException(e.message)))
                    }
            }
        }
        return BatchOperationResult(succeeded, failed, lastError)
    }

    suspend fun batchUpdateHidden(items: List<LibraryBookItem>, hidden: Boolean): BatchOperationResult {
        val origin = _state.value
        val server = activeServer
        val account = origin.connectedAccount
        fun stillCurrent() = activeServer === server && origin.sameLibrarySession(_state.value)
        val succeeded = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var lastError: String? = null
        val deviceItems = items.filterIsInstance<LibraryBookItem.Device>()
        val serverItems = items.filterIsInstance<LibraryBookItem.Server>()
        if (deviceItems.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                for (item in deviceItems) {
                    runCatching { checkNotNull(vault.updateBookVisibility(item.book.id, hidden = hidden)) }
                        .onSuccess { succeeded.add(item.stableId) }
                        .onFailure { failed.add(item.stableId); lastError = it.message }
                }
            }
            reloadDeviceBooks()
        }
        if (serverItems.isNotEmpty()) {
            if (server == null || account == null || !stillCurrent()) {
                serverItems.forEach { failed.add(it.stableId) }
            } else {
                runCatching { server.batchUpdatePrivateBooks(serverItems.map { it.book.id }, hidden = hidden) }
                    .onSuccess { res ->
                        val failedSet = res.failedIds.toSet()
                        val updatedIds = serverItems.filterNot { it.book.id in failedSet }.map { it.book.id }.toSet()
                        serverItems.forEach { item ->
                            if (item.book.id in failedSet) failed.add(item.stableId)
                            else succeeded.add(item.stableId)
                        }
                        _state.update { st ->
                        if (!stillCurrent()) return@update st
                            st.copy(
                                serverBooks = st.serverBooks.map { if (it.id in updatedIds) it.copy(hidden = hidden) else it },
                                serverSearchBooks = st.serverSearchBooks?.map { if (it.id in updatedIds) it.copy(hidden = hidden) else it },
                            )
                        }
                    }
                    .onFailure { e ->
                        serverItems.forEach { failed.add(it.stableId) }
                        lastError = formatServerError(e as? ServerException ?: ServerException.Transport(IOException(e.message)))
                    }
            }
        }
        return BatchOperationResult(succeeded, failed, lastError)
    }

    suspend fun batchUpdateReadStatus(items: List<LibraryBookItem>, status: ReaderReadStatus): BatchOperationResult {
        val origin = _state.value
        val server = activeServer
        fun stillCurrent() = activeServer === server && origin.sameLibrarySession(_state.value)
        val succeeded = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var lastError: String? = null
        for (item in items) {
            when (item) {
                is LibraryBookItem.Device -> {
                    runCatching {
                        withContext(Dispatchers.IO) { checkNotNull(vault.updateBookReadStatus(item.book.id, status.rawValue)) }
                    }.onSuccess { succeeded.add(item.stableId) }
                        .onFailure { failed.add(item.stableId); lastError = it.message }
                }
                is LibraryBookItem.Server -> {
                    if (server == null || !stillCurrent()) {
                        failed.add(item.stableId)
                    } else {
                        runCatching { server.updateReadStatus(item.book.id, status.rawValue) }
                            .onSuccess { succeeded.add(item.stableId) }
                            .onFailure { e -> failed.add(item.stableId); lastError = e.message }
                    }
                }
            }
        }
        if (items.any { it is LibraryBookItem.Device }) reloadDeviceBooks()
        if (items.any { it is LibraryBookItem.Server } && server != null) {
            val updatedSet = items.filterIsInstance<LibraryBookItem.Server>().filter { it.stableId in succeeded }.map { it.book.id }.toSet()
            if (updatedSet.isNotEmpty()) {
                _state.update { st ->
                    if (!stillCurrent()) return@update st
                    st.copy(
                        serverBooks = st.serverBooks.map { if (it.id in updatedSet) it.copy(readStatus = status.rawValue) else it },
                        serverSearchBooks = st.serverSearchBooks?.map { if (it.id in updatedSet) it.copy(readStatus = status.rawValue) else it },
                    )
                }
            }
        }
        return BatchOperationResult(succeeded, failed, lastError)
    }

    suspend fun batchTrashBooks(items: List<LibraryBookItem>, deleteUserData: Boolean): BatchOperationResult {
        ResidentReaderSlot.release()
        val origin = _state.value
        val server = activeServer
        val account = origin.connectedAccount
        fun stillCurrent() = activeServer === server && origin.sameLibrarySession(_state.value)
        val succeeded = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var lastError: String? = null
        val deviceItems = items.filterIsInstance<LibraryBookItem.Device>()
        val serverItems = items.filterIsInstance<LibraryBookItem.Server>()
        if (deviceItems.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                for (item in deviceItems) {
                    runCatching { vault.moveToTrash(item.book.id, deleteUserData, origin.trashAutoCleanDays) }
                        .onSuccess { if (it != null) succeeded.add(item.stableId) else failed.add(item.stableId) }
                        .onFailure { failed.add(item.stableId); lastError = it.message }
                }
            }
            reloadDeviceBooks()
        }
        if (serverItems.isNotEmpty()) {
            if (server == null || account == null || !stillCurrent()) {
                serverItems.forEach { failed.add(it.stableId) }
            } else {
                val collected = serverItems.filter { it.book.kind == "shared" }
                val own = serverItems.filter { it.book.kind != "shared" }
                if (own.isNotEmpty()) {
                    runCatching { server.batchTrashPrivateBooks(own.map { it.book.id }, deleteUserData) }
                        .onSuccess { res ->
                            val failedSet = res.failedIds.toSet()
                            own.forEach { item ->
                                if (item.book.id in failedSet) failed.add(item.stableId)
                                else succeeded.add(item.stableId)
                            }
                        }
                        .onFailure { e ->
                            own.forEach { failed.add(it.stableId) }
                            lastError = formatServerError(e as? ServerException ?: ServerException.Transport(IOException(e.message)))
                        }
                }
                for (item in collected) {
                    if (!stillCurrent()) {
                        failed.add(item.stableId)
                        continue
                    }
                    runCatching { server.moveBookToTrash(item.book.id, deleteUserData) }
                        .onSuccess { succeeded.add(item.stableId) }
                        .onFailure { e -> failed.add(item.stableId); lastError = e.message }
                }
                if (stillCurrent()) refreshLibrary(userInitiated = false)
                if (stillCurrent() && _state.value.viewingTrash) refreshTrash()
            }
        }
        return BatchOperationResult(succeeded, failed, lastError)
    }

    suspend fun batchRestoreBooks(items: List<LibraryBookItem>): BatchOperationResult {
        val origin = _state.value
        val server = activeServer
        fun stillCurrent() = activeServer === server && origin.sameLibrarySession(_state.value)
        val succeeded = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var lastError: String? = null
        for (item in items) {
            when (item) {
                is LibraryBookItem.Device -> {
                    runCatching { withContext(Dispatchers.IO) { vault.restoreFromTrash(item.book.id) } }
                        .onSuccess { if (it != null) succeeded.add(item.stableId) else failed.add(item.stableId) }
                        .onFailure { failed.add(item.stableId); lastError = it.message }
                }
                is LibraryBookItem.Server -> {
                    if (server == null || !stillCurrent()) failed.add(item.stableId)
                    else runCatching { server.restoreBookFromTrash(item.book.id) }
                        .onSuccess { succeeded.add(item.stableId) }
                        .onFailure { failed.add(item.stableId); lastError = it.message }
                }
            }
        }
        reloadDeviceBooks()
        if (server != null && stillCurrent()) refreshTrash()
        if (stillCurrent()) refreshLibrary(userInitiated = false)
        return BatchOperationResult(succeeded, failed, lastError)
    }

    suspend fun batchPurgeBooks(items: List<LibraryBookItem>): BatchOperationResult {
        ResidentReaderSlot.release()
        val origin = _state.value
        val server = activeServer
        fun stillCurrent() = activeServer === server && origin.sameLibrarySession(_state.value)
        val succeeded = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var lastError: String? = null
        for (item in items) {
            when (item) {
                is LibraryBookItem.Device -> {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            check(vault.permanentlyDeleteBook(item.book.id, requireNotNull(item.book.deletedAtMs)))
                            removeDeviceMembership(item.book.id)
                        }
                    }.onSuccess { succeeded.add(item.stableId) }
                        .onFailure { failed.add(item.stableId); lastError = it.message }
                }
                is LibraryBookItem.Server -> {
                    if (server == null || !stillCurrent()) failed.add(item.stableId)
                    else runCatching { server.permanentlyDeleteBook(item.book.id, requireNotNull(item.book.deletedAtMs)) }
                        .onSuccess { succeeded.add(item.stableId) }
                        .onFailure { failed.add(item.stableId); lastError = it.message }
                }
            }
        }
        reloadDeviceBooks()
        if (server != null && stillCurrent()) refreshTrash()
        return BatchOperationResult(succeeded, failed, lastError)
    }

    fun setSourceFilter(filter: LibrarySourceFilter) {
        prefs.saveSourceFilter(filter)
        _state.update { it.copy(sourceFilter = filter).reconcileDirectory() }
        refreshLibrarySearch()
    }

    fun selectSort(field: BookSortField) {
        val current = _state.value
        val nextOrder = if (current.effectiveSortField == field) current.effectiveSortOrder.toggled() else field.defaultOrder
        if (current.activeLibrary != null) {
            if (!field.availableInSharedLibrary) return
            prefs.saveSharedSort(field, nextOrder)
            _state.update { it.copy(sharedSortField = field, sharedSortOrder = nextOrder) }
            return
        }
        prefs.saveSortField(field)
        prefs.saveSortOrder(nextOrder)
        _state.update { it.copy(sortField = field, sortOrder = nextOrder) }
    }

    fun setShowsHiddenBooks(show: Boolean) {
        // Memory-only privacy visibility toggle (mirrors iOS AppModel.showsHiddenBooks).
        if (show == _state.value.showsHiddenBooks) return
        invalidateArchiveReads(discard = true)
        archiveRefreshJob?.cancel()
        archiveListJob?.cancel()
        archiveDayJob?.cancel()
        archiveComparisonJob?.cancel()
        lastDeviceArchiveAllBooks = emptyList()
        _state.update {
            it.copy(
                showsHiddenBooks = show, serverSearchBooks = null, archiveHasSnapshot = false,
                archiveSnapshot = app.bookdock.android.model.ArchiveStatsSnapshot(range = it.archiveStatsRange),
                archiveBooks = emptyList(), archiveListBooks = emptyList(), archiveSelectedDay = null,
                archiveDaySnapshot = null, archiveComparisonSnapshot = null, archiveError = null,
                archiveLoading = false, archiveListLoading = false, archiveDayLoading = false,
            ).reconcileDirectory()
        }
        if (rootTab == RootTab.ARCHIVE) refreshArchiveHome(allowDisk = false)
        refreshLibrarySearch()
    }

    fun setSearchQuery(query: String) {
        if (_state.value.searchQuery == query) return
        _state.update { it.copy(searchQuery = query, serverSearchBooks = null) }
        refreshLibrarySearch()
    }

    fun setFullLibrarySearch(full: Boolean) {
        if (_state.value.fullLibrarySearch == full) return
        prefs.saveFullLibrarySearch(full)
        _state.update { it.copy(fullLibrarySearch = full, serverSearchBooks = null) }
        refreshLibrarySearch()
    }

    fun recordLibrarySearch() {
        val query = _state.value.searchQuery.trim()
        if (query.isEmpty()) return
        val history = (listOf(query) + _state.value.librarySearchHistory.filterNot {
            it.equals(query, ignoreCase = true)
        }).take(12)
        prefs.saveLibrarySearchHistory(history)
        _state.update { it.copy(librarySearchHistory = history) }
    }

    fun clearLibrarySearchHistory() {
        prefs.saveLibrarySearchHistory(emptyList())
        _state.update { it.copy(librarySearchHistory = emptyList()) }
    }

    private fun refreshLibrarySearch() {
        librarySearchJob?.cancel()
        _state.update { it.copy(serverSearchLoading = false) }
        val state = _state.value
        val query = state.searchQuery.trim()
        val server = activeServer ?: return
        val account = state.connectedAccount ?: return
        if (query.isEmpty() || state.viewingTrash ||
            (state.activeLibrary == null && state.sourceFilter == LibrarySourceFilter.DEVICE)
        ) return
        val libraryId = state.activeLibrary?.id
        fun isCurrent(): Boolean {
            val current = _state.value
            return activeServer === server && current.connectedAccount == account && !current.viewingTrash &&
                current.activeLibrary?.id == libraryId && current.searchQuery.trim() == query &&
                current.fullLibrarySearch == state.fullLibrarySearch && current.showsHiddenBooks == state.showsHiddenBooks
        }
        _state.update { it.copy(serverSearchLoading = true) }
        librarySearchJob = scope.launch {
            delay(300)
            try {
                val books = buildList {
                    for (page in 1..2000) {
                        val (rows, more) = if (libraryId == null) {
                            server.listPersonalBooks(page, 100, query, state.fullLibrarySearch, state.showsHiddenBooks)
                        } else {
                            server.listSharedLibraryBooks(libraryId, page, 100, query, state.fullLibrarySearch, state.showsHiddenBooks)
                        }
                        if (!isCurrent()) return@launch
                        addAll(rows)
                        if (rows.isEmpty() || !more) break
                        if (page == 2000) throw ServerException.InvalidResponse("search_page_limit")
                    }
                }
                if (isCurrent()) _state.update { it.copy(serverSearchBooks = books.distinctBy { book -> book.id }) }
            } catch (error: ServerException) {
                if (isCurrent() && error.isPermissionOrMissing) {
                    _state.update { it.copy(serverSearchBooks = emptyList()) }
                }
            } finally {
                if (currentCoroutineContext().isActive && isCurrent()) {
                    _state.update { it.copy(serverSearchLoading = false) }
                }
            }
        }
    }

    fun setAuthorFilter(author: String?) {
        _state.update { it.copy(authorFilter = author) }
    }

    fun setSeriesFilter(series: String?) {
        _state.update { it.copy(seriesFilter = series) }
    }

    fun selectShelf(shelfId: String?) {
        _state.update {
            it.copy(
                viewingTrash = false,
                selectedShelfId = shelfId,
            )
        }
    }

    fun setCategoryDirectOnly(value: Boolean) {
        _state.update { it.copy(categoryDirectOnly = value) }
    }

    fun selectCategory(path: List<String>?) {
        _state.update {
            it.copy(
                viewingTrash = false,
                selectedCategoryPath = path,
                categoryDirectOnly = false,
            )
        }
    }

    fun selectTag(name: String?) {
        _state.update {
            it.copy(
                viewingTrash = false,
                selectedTagName = name,
            )
        }
    }

    fun setDirectoryModuleEnabled(kind: DirectoryKind, enabled: Boolean) {
        val current = _state.value.enabledDirectoryModules
        if (!enabled && current.size <= 1 && kind in current) return
        val next = if (enabled) current + kind else current - kind
        prefs.saveEnabledDirectoryModules(next)
        _state.update { it.copy(enabledDirectoryModules = next) }
    }

    fun setDirectorySort(kind: DirectoryKind, pref: DirectorySortPreference) {
        prefs.saveDirectorySort(kind, pref)
        _state.update { it.copy(directorySorts = it.directorySorts + (kind to pref)) }
    }

    private var directoryRequest = 0L

    private fun checkDirectory(origin: AppUiState) {
        val current = _state.value
        if (!origin.sameLibrarySession(current) || origin.sourceFilter != current.sourceFilter
        ) throw CancellationException("Library context changed")
    }

    private fun directoryMessage(e: Exception): String {
        if (e is CancellationException) throw e
        return if (e is ServerException) formatServerError(e)
        else e.localizedMessage ?: localizedContext.getString(R.string.directory_write_error)
    }

    fun refreshDirectory() {
        scope.launch {
            if (_state.value.deviceCatalogUnavailable) reloadDeviceBooks()
            loadDirectory()
        }
    }

    private suspend fun loadDirectory(): String? {
        val server = activeServer ?: return null
        val origin = _state.value
        val account = origin.connectedAccount ?: return null
        val isPersonal = origin.activeLibrary == null
        val targetLibraryId = origin.activeLibrary?.id ?: origin.personalLibrary?.id ?: return null
        val request = ++directoryRequest
        _state.update { it.copy(directoryLoading = true, directoryError = null) }
        val currentState = _state.value
        val canPublish: () -> Boolean = {
            request == directoryRequest && origin.directorySession == _state.value.directorySession &&
                activeServer === server && _state.value.connectedAccount == account &&
                (_state.value.activeLibrary?.id ?: _state.value.personalLibrary?.id) == targetLibraryId
        }
        var firstError: String? = null
        var denied = false
        suspend fun <T> readRows(previous: List<T>, fetch: suspend () -> List<T>): List<T> = try {
            fetch()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is ServerException && (e.deniesAccess || (e.isPermissionOrMissing && !isPersonal))) denied = true
            firstError = firstError ?: localizedContext.loadFailureMessage(e)
            previous
        }
        // Private counts exclude books hidden through any rule. Management still needs every row.
        val (shelves, categories, tags) = coroutineScope {
            val shelfRows = async {
                if (!isPersonal) emptyList() else readRows(currentState.directoryShelves) {
                    val full = server.listShelves()
                    val visible = if (full.isEmpty()) emptyMap() else server.listShelves(false).associateBy { it.id }
                    full.map { it.copy(visibleCount = visible[it.id]?.bookCount ?: 0) }
                }
            }
            val categoryRows = async {
                readRows(currentState.directoryCategories) {
                    val full = server.listCategories(targetLibraryId)
                    if (!isPersonal || full.isEmpty()) return@readRows full
                    val visible = server.listCategories(targetLibraryId, false).associateBy { it.id }
                    full.map { it.copy(
                        visibleCount = visible[it.id]?.bookCount ?: 0,
                        visibleSubtreeCount = visible[it.id]?.subtreeBookCount ?: 0,
                    ) }
                }
            }
            val tagRows = async {
                readRows(currentState.directoryTags) {
                    val full = server.listTags(targetLibraryId, isPersonal)
                    if (!isPersonal || full.isEmpty()) return@readRows full
                    val visible = server.listTags(targetLibraryId, true, false).associateBy { it.name }
                    full.map { it.copy(visibleCount = visible[it.name]?.bookCount ?: 0) }
                }
            }
            Triple(shelfRows.await(), categoryRows.await(), tagRows.await())
        }
        if (denied && canPublish()) {
            catalogSync.discardLibrary(account, targetLibraryId, canPublish)
            _state.update { it.withoutDirectory().copy(directoryError = firstError, serverBooks = emptyList(), serverSearchBooks = null) }
            return firstError
        }
        if (canPublish()) {
            val visibility = CatalogVisibility(
                hiddenShelfIds = shelves.filter { it.hidden }.map { it.id }.toSet(),
                hiddenCategoryPaths = categories.filter { it.hidden }.map { it.path },
                hiddenTagNames = tags.filter { it.hidden }.map { it.name }.toSet(),
                shelvesKnown = !isPersonal || firstError == null,
                classificationsKnown = firstError == null,
            )
            if (firstError == null) {
                catalogSync.saveVisibility(account, targetLibraryId, visibility, canPublish)
                catalogSync.saveDirectorySnapshot(account, targetLibraryId, shelves, categories, tags, canPublish)
            }
            val prevState = _state.value
            val visibilityChanged = firstError == null && prevState.catalogVisibility != visibility
            _state.update {
                it.copy(
                    directoryShelves = shelves,
                    directoryCategories = categories,
                    directoryTags = tags,
                    directoryLoading = false,
                    directoryError = firstError,
                    catalogVisibility = if (firstError == null) visibility else it.catalogVisibility,
                    cachedCatalogVisibility = if (firstError == null) visibility else it.cachedCatalogVisibility,
                    visibilityLoadedLibraryId = if (firstError == null) targetLibraryId else it.visibilityLoadedLibraryId,
                ).let { next -> if (firstError == null) next.reconcileDirectory() else next }
            }
            if (visibilityChanged) {
                invalidateArchiveReads(discard = true)
                scheduleWidgetSnapshotSync()
            }
        }
        return firstError
    }

    private fun removeDeviceMembership(bookId: String) {
        try {
            deviceCatalog.removeMembership(bookId)
        } catch (e: Exception) {
            scope.launch { showToast(directoryMessage(e)) }
        }
    }

    private suspend fun reloadOrganization() {
        val snapshot = withContext(Dispatchers.IO) { deviceCatalog.load() }
        val prevSnapshot = _state.value.deviceCatalogSnapshot
        val changed = snapshot.version >= prevSnapshot.version &&
            (snapshot.shelves != prevSnapshot.shelves ||
                snapshot.valueStates != prevSnapshot.valueStates ||
                snapshot.membership != prevSnapshot.membership)
        _state.update {
            if (snapshot.version < it.deviceCatalogSnapshot.version) it
            else it.copy(deviceCatalogSnapshot = snapshot, deviceCatalogUnavailable = false).reconcileDirectory()
        }
        if (changed) {
            invalidateArchiveReads(discard = true)
            scheduleWidgetSnapshotSync()
        }
    }

    suspend fun createAndAssignShelf(bookId: String, name: String): String? {
        val origin = _state.value
        val server = activeServer
        val created = try {
            if (server == null) {
                withContext(Dispatchers.IO) { deviceCatalog.createShelf(name).id }
            } else {
                val shelf = server.createShelf(name)
                checkDirectory(origin)
                _state.update { state -> state.copy(directoryShelves = state.directoryShelves.filterNot { it.id == shelf.id } + shelf) }
                origin.accountShelfKey(shelf.id)
            }
        } catch (e: Exception) {
            return directoryMessage(e)
        }
        checkDirectory(origin)
        val current = origin.deviceCatalogSnapshot.membership[bookId] ?: DeviceCatalogMembership()
        val failure = saveDeviceMembership(bookId, current.copy(shelfId = created))
        if (failure != null) {
            reloadDeviceBooks()
            return localizedContext.getString(R.string.directory_created_not_moved, failure)
        }
        if (server != null) refreshDirectory()
        return null
    }

    suspend fun saveDeviceMembership(bookId: String, value: DeviceCatalogMembership): String? {
        val origin = _state.value
        return try {
            val shelves = origin.directoryShelves.map { origin.accountShelfKey(it.id) }.toSet()
            withContext(Dispatchers.IO) {
                checkDirectory(origin)
                requireNotNull(vault.getBook(bookId))
                deviceCatalog.setMembership(bookId, value, shelves)
            }
            reloadOrganization()
            null
        } catch (e: Exception) {
            directoryMessage(e)
        }
    }

    suspend fun renamePersonalLibrary(name: String): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val server = activeServer
        if (server == null) {
            prefs.saveDevicePersonalLibraryName(trimmed)
            _state.update { it.copy(devicePersonalLibraryName = trimmed) }
            return null
        }
        val personal = _state.value.personalLibrary ?: return "未找到个人书库"
        return try {
            val origin = _state.value
            val updated = server.renameLibrary(personal.id, trimmed)
            checkDirectory(origin)
            prefs.saveRestoringPersonalLibraryName(updated.name)
            _state.update { st ->
                st.copy(
                    restoringPersonalLibraryName = updated.name,
                    libraries = st.libraries.map { if (it.id == updated.id) updated else it },
                )
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ServerException) formatServerError(e) else e.localizedMessage
        }
    }

    suspend fun createShelf(name: String): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val origin = _state.value
        val server = activeServer
        return try {
            if (server == null || origin.sourceFilter == LibrarySourceFilter.DEVICE) {
                withContext(Dispatchers.IO) { checkDirectory(origin); deviceCatalog.createShelf(trimmed) }
                reloadOrganization()
                null
            } else {
                server.createShelf(trimmed)
                checkDirectory(origin)
                refreshAfterWrite(origin, false)
            }
        } catch (e: Exception) {
            directoryMessage(e)
        }
    }

    suspend fun updateShelf(shelf: ServerShelf, name: String?, pinned: Boolean?, hidden: Boolean?) =
        applyDirectoryChange(listOf(DirectoryRow.Shelf(shelf)), pinned, hidden, name)

    suspend fun deleteShelf(shelf: ServerShelf) =
        applyDirectoryChange(listOf(DirectoryRow.Shelf(shelf)), clear = true)

    private suspend fun refreshAfterWrite(origin: AppUiState, booksChanged: Boolean): String? {
        checkDirectory(origin)
        val error = loadDirectory()
        checkDirectory(origin)
        val refreshed = !booksChanged || refreshServerState(userInitiated = false)
        checkDirectory(origin)
        return if (error == null && refreshed) null else localizedContext.getString(
            R.string.directory_saved_refresh_failed, error ?: _state.value.libraryLoadError.orEmpty(),
        )
    }

    suspend fun applyDirectoryChange(
        rows: List<DirectoryRow>,
        pinned: Boolean? = null,
        hidden: Boolean? = null,
        renameTo: String? = null,
        parentPath: List<String>? = null,
        updateParent: Boolean = false,
        clear: Boolean = false,
    ): String? {
        val origin = _state.value
        val server = activeServer
        val personal = origin.activeLibrary == null
        val libraryId = origin.activeLibrary?.id ?: origin.personalLibrary?.id
        val local = if (origin.usesDeviceDirectory) origin.deviceCatalogProjection() else DeviceCatalogProjection()
        val errors = mutableListOf<String>()
        var remoteChanged = false
        var localChanged = false
        val ordered = if (clear) rows.sortedByDescending { (it as? DirectoryRow.Category)?.category?.path?.size ?: 0 } else rows
        for (row in ordered) {
            checkDirectory(origin)
            var deviceWritten = false
            try {
                require(if (row is DirectoryRow.Shelf) personal else origin.canManageClassification)
                val onDevice = when (row) {
                    is DirectoryRow.Shelf -> DeviceCatalogStore.isDeviceShelfId(row.shelf.id)
                    is DirectoryRow.Category -> local.categories.any { it.path == row.category.path }
                    is DirectoryRow.Tag -> local.tags.any { it.name == row.tag.name }
                }
                val remote = when (row) {
                    is DirectoryRow.Shelf -> !onDevice
                    is DirectoryRow.Category -> origin.usesServerDirectory && origin.directoryCategories.any { it.path == row.category.path }
                    is DirectoryRow.Tag -> origin.usesServerDirectory && origin.directoryTags.any { it.name == row.tag.name }
                }
                require(onDevice || remote)
                if (onDevice) {
                    withContext(Dispatchers.IO) {
                        checkDirectory(origin)
                        when (row) {
                            is DirectoryRow.Shelf -> if (clear) deviceCatalog.deleteShelf(row.shelf.id)
                                else deviceCatalog.updateShelf(row.shelf.id, renameTo, pinned, hidden)
                            is DirectoryRow.Category -> deviceCatalog.updateCategory(
                                row.category.path, renameTo, parentPath, updateParent, pinned, hidden, clear,
                            )
                            is DirectoryRow.Tag -> deviceCatalog.updateTag(row.tag.name, renameTo, pinned, hidden, clear)
                        }
                    }
                    localChanged = true
                    deviceWritten = true
                }
                if (remote) {
                    checkDirectory(origin)
                    requireNotNull(server)
                    requireNotNull(libraryId)
                    when (row) {
                        is DirectoryRow.Shelf -> if (clear) {
                            server.deleteShelf(row.shelf.id)
                            remoteChanged = true
                            checkDirectory(origin)
                            withContext(Dispatchers.IO) { deviceCatalog.clearShelf(origin.accountShelfKey(row.shelf.id)) }
                            localChanged = true
                        } else server.updateShelf(row.shelf.id, renameTo, pinned, hidden)
                        is DirectoryRow.Category -> if (clear) server.clearCategory(libraryId, row.category.path)
                            else server.updateCategory(libraryId, row.category.path, renameTo, parentPath, updateParent, pinned, hidden)
                        is DirectoryRow.Tag -> if (clear) server.clearTag(libraryId, personal, row.tag.name)
                            else server.updateTag(libraryId, personal, row.tag.name, renameTo, pinned, hidden)
                    }
                    remoteChanged = true
                }
            } catch (e: Exception) {
                val error = directoryMessage(e)
                val detail = if (deviceWritten) localizedContext.getString(R.string.directory_local_saved, error) else error
                errors += "${row.title} · $detail"
            }
        }
        checkDirectory(origin)
        if (localChanged) {
            try { reloadOrganization() } catch (e: Exception) { errors += directoryMessage(e) }
        }
        if (remoteChanged) refreshAfterWrite(origin, clear || renameTo != null || updateParent)?.let { errors += it }
        return errors.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    suspend fun reorderDirectory(kind: DirectoryKind, groups: List<DirectoryOrderGroup>): String? {
        val origin = _state.value
        val server = activeServer
        val local = groups.filter { it.device }.flatMap { it.rows }.map { it.orderKey }
        val remote = groups.filterNot { it.device }.flatMap { it.rows }.map { it.orderKey }
        var deviceWritten = false
        return try {
            require(if (kind == DirectoryKind.SHELF) origin.activeLibrary == null else origin.canManageClassification)
            if (local.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    checkDirectory(origin)
                    if (kind == DirectoryKind.SHELF) deviceCatalog.reorderShelves(local)
                    else deviceCatalog.reorderValues(kind, local)
                }
                reloadOrganization()
                checkDirectory(origin)
                setDirectorySort(kind, DirectorySortPreference())
                deviceWritten = true
            }
            if (remote.isEmpty()) return null
            checkDirectory(origin)
            requireNotNull(server)
            val libraryId = requireNotNull(origin.activeLibrary?.id ?: origin.personalLibrary?.id)
            when (kind) {
                DirectoryKind.SHELF -> server.reorderShelves(remote)
                DirectoryKind.CATEGORY -> server.reorderCategories(libraryId, remote)
                DirectoryKind.TAG -> server.reorderTags(libraryId, origin.activeLibrary == null, remote)
            }
            checkDirectory(origin)
            setDirectorySort(kind, DirectorySortPreference())
            refreshAfterWrite(origin, false)
        } catch (e: Exception) {
            val error = directoryMessage(e)
            if (deviceWritten) localizedContext.getString(R.string.directory_local_saved, error) else error
        }
    }

    private suspend fun <T> discover(block: suspend (BookDockServer) -> T): Result<T> {
        val origin = _state.value
        return try {
            val result = block(requireNotNull(activeServer))
            checkDirectory(origin)
            Result.success(result)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            checkDirectory(origin)
            Result.failure(e)
        }
    }

    suspend fun listDiscoverableLibraries() = discover { server ->
        server.listLibraries().filter { it.isShared && it.visibility != "private" }
    }

    suspend fun previewLibraryInvite(token: String) = discover { it.previewLibraryInvite(token) }

    private suspend fun join(request: suspend (BookDockServer) -> ServerLibrary): Result<ServerLibrary> {
        val result = discover(request)
        result.onSuccess { joined ->
            _state.update { state ->
                state.copy(libraries = state.libraries.filterNot { it.id == joined.id } + joined)
            }
        }
        return result
    }

    suspend fun joinLibraryByInvite(token: String, preview: LibraryInvitePreview) =
        join { it.joinLibraryByInvite(token, preview) }

    suspend fun joinLibrary(library: ServerLibrary, password: String?) =
        join { it.joinLibrary(library, password) }

    fun resetLibraryFilters() {
        librarySearchJob?.cancel()
        prefs.saveSourceFilter(LibrarySourceFilter.ALL)
        _state.update {
            it.copy(
                sourceFilter = LibrarySourceFilter.ALL,
                formatFilter = null,
                readStatusFilter = null,
                searchQuery = "",
                serverSearchBooks = null,
                serverSearchLoading = false,
                authorFilter = null,
                seriesFilter = null,
            )
        }
    }

    fun setViewingTrash(viewing: Boolean) {
        if (viewing && _state.value.activeLibrary != null) selectLibrary(null)
        _state.update { it.copy(viewingTrash = viewing) }
        refreshLibrarySearch()
        if (viewing) refreshTrash()
    }

    private var trashJob: Job? = null

    fun refreshTrash(userInitiated: Boolean = false) {
        trashJob?.cancel()
        val server = activeServer
        val account = _state.value.connectedAccount
        _state.update { it.copy(loadingTrash = true, trashError = null) }
        trashJob = scope.launch {
            try {
                reloadDeviceBooks()
                val books = if (server != null && account != null) server.listTrashBooks() else emptyList()
                currentCoroutineContext().ensureActive()
                if (activeServer === server && _state.value.connectedAccount == account) {
                    _state.update { it.copy(trashedServerBooks = books, loadingTrash = false, trashResolved = true, trashError = null) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                val denied = e is ServerException && (e.deniesAccess || e.isPermissionOrMissing)
                val message = localizedContext.loadFailureMessage(e)
                _state.update {
                    it.copy(
                        loadingTrash = false,
                        trashedServerBooks = if (denied) emptyList() else it.trashedServerBooks,
                        trashResolved = !denied && it.trashResolved,
                        trashError = message.takeIf { _ -> denied || !it.trashResolved },
                    )
                }
                val current = _state.value
                if (userInitiated && current.viewingTrash && (current.trashResolved || current.visibleBooks.isNotEmpty())) {
                    showToast(message)
                }
            }
        }
    }

    private data class RecentDetail(
        val catalog: ServerBook,
        val directorySession: Long,
        val versions: List<ServerBook>,
        val expiresAt: Long,
    )

    private val recentDetails = LruCache<String, RecentDetail>(32)

    fun openBookDetail(item: LibraryBookItem) {
        detailJob?.cancel()
        val state = _state.value
        val book = (item as? LibraryBookItem.Server)?.book
        val entry = recentDetails.get(item.stableId)?.takeIf {
            book != null && it.catalog == book && it.directorySession == state.directorySession &&
                state.detailBookId == null &&
                (if (book.sharedLibraryId == null) state.serverBookDetails.containsKey(book.id) else it.versions.isNotEmpty())
        }
        _state.update {
            val same = it.detailBookId == item.stableId
            val next = it.copy(
                detailBookId = item.stableId,
                sharedDetailAnchor = (item as? LibraryBookItem.Server)?.takeIf { row -> row.book.sharedLibraryId != null },
                sharedDetailVersions = if (same) it.sharedDetailVersions else emptyList(),
                selectedDetailVersion = if (same) it.selectedDetailVersion else null,
                loadingDetailBookId = null,
                detailLoadErrorBookId = null,
                sharedDetailAccessDenied = same && it.sharedDetailAccessDenied,
            )
            if (entry != null && entry.versions.isNotEmpty()) next.withVersions(entry.catalog, entry.versions) else next
        }
        if (item is LibraryBookItem.Server && (entry == null || android.os.SystemClock.elapsedRealtime() >= entry.expiresAt)) loadBookDetail(item)
    }

    private fun loadBookDetail(item: LibraryBookItem.Server) {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        recentDetails.remove(item.stableId)
        detailJob = scope.launch {
            _state.refreshBookDetail(
                item,
                isCurrentSession = { activeServer === server && _state.value.connectedAccount == account },
                privateDetail = { server.bookDetail(it) },
                sharedVersions = server::sharedBookVersions,
            )
            val state = _state.value
            if (isActive && activeServer === server && state.connectedAccount == account &&
                state.detailBookId == item.stableId && state.detailLoadErrorBookId == null && !state.sharedDetailAccessDenied
            ) {
                recentDetails.put(item.stableId, RecentDetail(item.book, state.directorySession, state.sharedDetailVersions,
                    android.os.SystemClock.elapsedRealtime() + 30_000L))
            }
        }
    }

    fun selectDetailVersion(linkId: String) {
        _state.update { state ->
            if (state.sharedDetailVersions.none { it.libraryVersionLinkId == linkId }) state
            else state.copy(selectedDetailVersion = linkId)
        }
    }

    fun setReadStatus(item: LibraryBookItem, status: ReaderReadStatus) {
        if (_state.value.updatingReadStatus) return
        when (item) {
            is LibraryBookItem.Device -> {
                _state.update { it.copy(updatingReadStatus = true) }
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            vault.updateBookReadStatus(item.book.id, status.rawValue)
                        }
                        reloadDeviceBooks()
                    } finally {
                        _state.update { it.copy(updatingReadStatus = false) }
                    }
                }
            }
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return
                val account = _state.value.connectedAccount ?: return
                _state.update { it.copy(updatingReadStatus = true) }
                scope.launch {
                    try {
                        val updated = server.updateReadStatus(item.book.id, status.rawValue)
                        if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                        replaceServerBook(updated)
                    } catch (e: ServerException) {
                        if (activeServer === server) showToast(formatServerError(e))
                    } finally {
                        if (activeServer === server) _state.update { it.copy(updatingReadStatus = false) }
                    }
                }
            }
        }
    }

    /**
     * Mirrors iOS `markReadingFinished`: device books persist status and a completion record,
     * server books update their own read status through the connected instance. Offline or
     * unauthenticated server writes fail explicitly instead of pretending to have succeeded.
     */
    suspend fun finishReaderBook(content: ReadingContent, offline: Boolean): Result<Unit> = try {
        if (content is ReadingContent.Server && offline) throw IOException("Offline")
        timerSettlement.withLock {
            if (readingTimerContent?.bookKey == content.bookKey) {
                parkCurrentTimerDraft(android.os.SystemClock.elapsedRealtime() / 1000.0)
            }
            runTimerTick(forceSettleKeys = setOf(content.bookKey))
            // Failed writes stay in the draft store for retry.
            check(loadStoredTimerDrafts().values.none { it.key == content.bookKey })
        }
        when (content) {
            is ReadingContent.Device -> {
                withContext(Dispatchers.IO) { vault.finishReading(content.bookId) }
                reloadDeviceBooks()
                refreshArchive()
            }
            is ReadingContent.Server -> {
                val server = currentServer(content.account)
                    ?: throw IllegalStateException("Server unavailable")
                timerUploads.withLock {
                    fun hasPendingTime() = app.bookdock.android.reader.decodePendingServerSessions(
                        prefs.loadPendingSessionUploadsJson(),
                    ).any { it.belongsTo(content.account) && it.session.bookId == content.bookId }
                    if (hasPendingTime()) {
                        check(currentServer(content.account) === server)
                        flushPendingServerSessionUploads(content.bookId)
                        check(!hasPendingTime())
                    }
                }
                check(currentServer(content.account) === server)
                val updated = server.updateReadStatus(content.bookId, "finished")
                check(currentServer(content.account) === server)
                replaceServerBook(updated)
                refreshArchive()
            }
            ReadingContent.BundledSample -> Unit
        }
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** Mirrors iOS `loadCompletionContext` for the shared end-of-book card. */
    suspend fun loadEndOfBookContext(content: ReadingContent, offline: Boolean): ReaderEndOfBookContext = try {
        when (content) {
            is ReadingContent.Server -> {
                val server = currentServer(content.account)
                val cachedStatus = _state.value.serverBooks.firstOrNull { it.id == content.bookId }?.readStatus
                val versionId = content.versionId
                val showHidden = _state.value.showsHiddenBooks
                if (server == null || offline) {
                    ReaderEndOfBookContext(
                        readStatus = cachedStatus,
                        statsLoaded = false,
                    )
                } else {
                    coroutineScope {
                        // A range-less summary returns the all-time finished book count, matching iOS.
                        val overviewDeferred = async {
                            runCatching { server.readingBookOverview(content.bookId, limit = 1, showHidden = showHidden) }.getOrNull()
                        }
                        val summaryDeferred = async {
                            runCatching {
                                server.readingSummary(today = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE), showHidden = showHidden)
                            }.getOrNull()
                        }
                        val reviewDeferred = async {
                            if (versionId.isNullOrBlank()) null else runCatching { server.reviewContext(versionId) }.getOrNull()
                        }
                        val overview = overviewDeferred.await()
                        val summary = summaryDeferred.await()
                        val review = reviewDeferred.await()
                        ReaderEndOfBookContext(
                            readStatus = overview?.readStatus ?: cachedStatus,
                            durationSeconds = overview?.totalSeconds,
                            readingDays = overview?.readingDays,
                            earliestDate = overview?.earliestDate,
                            statsLoaded = overview != null,
                            finishedBooksCount = summary?.scopeFinishedBooks ?: summary?.finishedBooks,
                            serverReviewContext = review,
                        )
                    }
                }
            }
            is ReadingContent.Device -> withContext(Dispatchers.IO) {
                val book = vault.getBook(content.bookId)
                val stats = ReaderEndOfBookState.deviceCompletionStats(vault.listReadingSessions(content.bookId))
                val finishedCount = (vault.listBooks(includeHidden = true) + vault.listTrashedBooks())
                    .filterNot { it.removeReadingData }
                    .count { it.readStatus == "finished" }
                ReaderEndOfBookContext(
                    readStatus = book?.readStatus,
                    durationSeconds = stats.totalSeconds,
                    readingDays = stats.readingDays,
                    earliestDate = stats.earliestDate,
                    statsLoaded = true,
                    finishedBooksCount = finishedCount,
                    deviceReview = vault.getBookReview(content.bookId),
                )
            }
            ReadingContent.BundledSample -> ReaderEndOfBookContext(
                readStatus = "finished",
                statsLoaded = true,
                finishedBooksCount = 0,
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ReaderEndOfBookContext(statsLoaded = false)
    }

    fun collectSharedVersion(selected: ServerBook) {
        val state = _state.value
        val libraryId = selected.sharedLibraryId ?: state.activeLibrary?.id ?: return
        val linkId = selected.libraryVersionLinkId ?: return
        val server = activeServer ?: return
        val account = state.connectedAccount ?: return
        if (state.collectingVersionLinkId != null) return
        if (selected.collected == true || selected.ownsSource) return
        _state.update { it.copy(collectingVersionLinkId = linkId) }
        scope.launch {
            try {
                val alreadyExists = server.collectSharedVersion(libraryId, linkId)
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                _state.update { st ->
                    st.copy(
                        serverBooks = st.serverBooks.map {
                            if (it.id == selected.id && it.sharedLibraryId == libraryId && it.libraryVersionLinkId == linkId) {
                                it.copy(collected = true)
                            } else it
                        },
                        serverSearchBooks = st.serverSearchBooks?.map {
                            if (it.id == selected.id && it.sharedLibraryId == libraryId && it.libraryVersionLinkId == linkId) {
                                it.copy(collected = true)
                            } else it
                        },
                        sharedDetailVersions = st.sharedDetailVersions.map {
                            if (it.libraryVersionLinkId == linkId) it.copy(collected = true) else it
                        },
                    )
                }
                showToast(
                    localizedContext.getString(
                        if (alreadyExists) R.string.shared_collect_already_exists else R.string.shared_collect_success,
                    ),
                )
            } catch (e: ServerException) {
                if (activeServer === server) showToast(formatServerError(e))
            } finally {
                if (activeServer === server) _state.update { it.copy(collectingVersionLinkId = null) }
            }
        }
    }

    suspend fun saveServerBookShelf(book: ServerBook, shelfId: String?): String? {
        val origin = _state.value
        val server = activeServer ?: return localizedContext.getString(R.string.directory_write_error)
        val account = origin.connectedAccount ?: return localizedContext.getString(R.string.directory_write_error)
        return try {
            val updated = server.savePrivateBookShelf(book.id, shelfId)
            if (activeServer !== server || _state.value.connectedAccount != account) return null
            replaceServerBook(updated)
            refreshDirectory()
            null
        } catch (e: Exception) {
            directoryMessage(e)
        }
    }

    suspend fun createAndAssignServerShelf(book: ServerBook, name: String): String? {
        val origin = _state.value
        val server = activeServer ?: return localizedContext.getString(R.string.directory_write_error)
        val created = try {
            val shelf = server.createShelf(name)
            checkDirectory(origin)
            _state.update { state ->
                state.copy(directoryShelves = state.directoryShelves.filterNot { it.id == shelf.id } + shelf)
            }
            shelf
        } catch (e: Exception) {
            return directoryMessage(e)
        }
        val failure = saveServerBookShelf(book, created.id)
        if (failure != null) {
            refreshDirectory()
            return localizedContext.getString(R.string.directory_created_not_moved, failure)
        }
        return null
    }

    private fun replaceServerBook(updated: ServerBook) {
        _state.update { st ->
            st.copy(
                serverBooks = st.serverBooks.map { if (it.id == updated.id && it.sharedLibraryId == updated.sharedLibraryId) updated else it },
                serverSearchBooks = st.serverSearchBooks?.map {
                    if (it.id == updated.id && it.sharedLibraryId == updated.sharedLibraryId) updated else it
                },
                serverBookDetails = st.serverBookDetails + (updated.id to updated),
            )
        }
    }

    private fun evictCoverCacheFor(item: LibraryBookItem) {
        val scope = _state.value.connectedAccount?.scopeKey
        app.bookdock.android.ui.library.evictCoverAccent(item.coverIdentity(scope))
        for (tier in CoverTier.values()) {
            val key = item.coverIdentity(scope, tier)
            missingCovers.remove(key)
            coverCache.remove(key)
            if (scope != null && !item.isDevice) {
                val diskFile = File(File(coverDiskCacheRoot, scope), "${sha256Hex(key).take(24)}.bin")
                runCatching { diskFile.delete() }
            }
        }
    }

    suspend fun loadBookMetadataSource(item: LibraryBookItem): app.bookdock.android.model.BookMetadataSource? {
        return when (item) {
            is LibraryBookItem.Device -> app.bookdock.android.model.BookMetadataSource.fromDeviceBook(item.book)
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return null
                val account = _state.value.connectedAccount ?: return null
                try {
                    val result = if (item.book.sharedLibraryId != null && item.book.libraryBookId != null && item.book.libraryVersionLinkId != null) {
                        server.sharedVersionMetadataSource(
                            libraryId = item.book.sharedLibraryId,
                            workId = item.book.libraryBookId,
                            versionLinkId = item.book.libraryVersionLinkId,
                        )
                    } else {
                        server.bookMetadataSource(item.book.id)
                    }
                    if (activeServer !== server || _state.value.connectedAccount != account) null else result
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    suspend fun saveDeviceBookMetadata(
        item: LibraryBookItem.Device,
        title: String,
        authors: List<String>,
        metadata: app.bookdock.android.model.DeviceBookMetadata,
        categoryPath: List<String> = emptyList(),
        tags: List<String> = emptyList(),
        taxonomyChanged: Boolean = false,
        coverChange: app.bookdock.android.model.BookCoverChange,
        coverPaletteId: String?,
        updatePalette: Boolean,
    ): Result<DeviceBook> = withContext(Dispatchers.IO) {
        try {
            val updated = vault.editBookMetadata(
                bookId = item.book.id,
                title = title,
                authors = authors,
                metadata = metadata,
                coverChange = coverChange,
                coverPaletteId = coverPaletteId,
                updatePalette = updatePalette,
            ) ?: return@withContext Result.failure(IllegalStateException("book_not_found"))
            val updatedSnapshot = if (taxonomyChanged) {
                val currentShelfId = deviceCatalog.load().membership[item.book.id]?.shelfId
                val accountShelves = _state.value.directoryShelves.mapTo(mutableSetOf()) { it.id }
                deviceCatalog.setMembership(
                    bookId = item.book.id,
                    value = app.bookdock.android.data.device.DeviceCatalogMembership(
                        shelfId = currentShelfId,
                        categoryPath = categoryPath,
                        tags = tags,
                    ),
                    accountShelves = accountShelves,
                )
                deviceCatalog.load()
            } else {
                null
            }
            withContext(Dispatchers.Main) {
                if (coverChange !is app.bookdock.android.model.BookCoverChange.Unchanged || updatePalette) {
                    evictCoverCacheFor(item)
                }
                if (updatedSnapshot != null) {
                    _state.update { it.copy(deviceCatalogSnapshot = updatedSnapshot) }
                }
                reloadDeviceBooks()
                showToast(localizedContext.getString(R.string.book_metadata_saved))
            }
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun loadSharedLibraryTaxonomy(libraryId: String): Result<Pair<List<ServerCategory>, List<ServerTag>>> {
        val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
        val account = _state.value.connectedAccount ?: return Result.failure(ServerException.InvalidAddress())
        return try {
            val (categories, tags) = coroutineScope {
                val cats = async { server.listCategories(libraryId, showHidden = true) }
                val tgs = async { server.listTags(libraryId, isPersonal = false, showHidden = true) }
                cats.await() to tgs.await()
            }
            if (activeServer !== server || _state.value.connectedAccount != account) {
                Result.failure(CancellationException("account_changed"))
            } else {
                Result.success(categories to tags)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    suspend fun savePrivateServerBookMetadata(
        item: LibraryBookItem.Server,
        title: String,
        authors: List<String>,
        metadata: app.bookdock.android.model.DeviceBookMetadata,
        categoryPath: List<String> = emptyList(),
        tags: List<String> = emptyList(),
        taxonomyChanged: Boolean = false,
        categoryPathChanged: Boolean = taxonomyChanged,
        tagsChanged: Boolean = taxonomyChanged,
        isCollectedShared: Boolean,
        descriptionChanged: Boolean,
        coverChange: app.bookdock.android.model.BookCoverChange,
        coverPaletteId: String?,
        updatePalette: Boolean,
    ): Result<ServerBook> {
        val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
        val account = _state.value.connectedAccount ?: return Result.failure(ServerException.InvalidAddress())
        return try {
            val effectiveCoverChange = if (isCollectedShared) {
                app.bookdock.android.model.BookCoverChange.Unchanged
            } else {
                prepareServerCoverChange(coverChange)
            }
            val bookPatch = buildPrivateBookMetadataPatch(
                baseRawBookmetaJson = item.book.rawBookmetaJson,
                title = title,
                authors = authors,
                metadata = metadata,
                isCollectedShared = isCollectedShared,
                descriptionChanged = descriptionChanged,
                coverPaletteId = coverPaletteId,
                updatePalette = updatePalette,
            )
            val organizationPatch = JSONObject().apply {
                if (categoryPathChanged) {
                    put("categoryPath", if (categoryPath.isEmpty()) JSONObject.NULL else org.json.JSONArray(categoryPath))
                }
                if (tagsChanged) {
                    put("tags", org.json.JSONArray(tags))
                }
            }.takeIf { it.length() > 0 }
            val (updated, undoToken) = server.savePrivateBook(
                bookId = item.book.id,
                bookPatch = bookPatch,
                organizationPatch = organizationPatch,
                coverChange = effectiveCoverChange,
            )
            if (activeServer !== server || _state.value.connectedAccount != account) {
                return Result.failure(CancellationException("account_changed"))
            }
            if (coverChange !is app.bookdock.android.model.BookCoverChange.Unchanged || updatePalette) {
                evictCoverCacheFor(item)
            }
            replaceServerBook(updated)
            if (organizationPatch != null) refreshDirectory()
            if (undoToken != null) {
                showActionToast(
                    message = localizedContext.getString(R.string.book_metadata_saved),
                    actionLabel = localizedContext.getString(R.string.action_undo),
                    action = {
                        scope.launch {
                            try {
                                server.undoSharedVisibility(undoToken)
                                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                                val refreshed = server.bookDetail(item.book.id)
                                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                                evictCoverCacheFor(item)
                                replaceServerBook(refreshed)
                            } catch (e: ServerException) {
                                if (activeServer === server) showToast(formatServerError(e))
                            }
                        }
                    },
                )
            } else {
                showToast(localizedContext.getString(R.string.book_metadata_saved))
            }
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveSharedWorkMetadata(
        item: LibraryBookItem.Server,
        version: ServerBook,
        title: String,
        authors: List<String>,
        metadata: app.bookdock.android.model.DeviceBookMetadata,
        categoryPath: List<String> = emptyList(),
        tags: List<String> = emptyList(),
        taxonomyChanged: Boolean = false,
        categoryPathChanged: Boolean = taxonomyChanged,
        tagsChanged: Boolean = taxonomyChanged,
        versionName: String,
        makeDefaultVersion: Boolean,
        coverChange: app.bookdock.android.model.BookCoverChange,
    ): Result<Unit> {
        val libraryId = version.sharedLibraryId ?: item.book.sharedLibraryId
            ?: return Result.failure(IllegalStateException("missing_library_id"))
        val workId = version.libraryBookId ?: item.book.libraryBookId
            ?: return Result.failure(IllegalStateException("missing_work_id"))
        val linkId = version.libraryVersionLinkId
            ?: return Result.failure(IllegalStateException("missing_version_link_id"))
        val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
        val account = _state.value.connectedAccount ?: return Result.failure(ServerException.InvalidAddress())
        return try {
            val effectiveCoverChange = prepareServerCoverChange(coverChange)
            val workPatch = JSONObject().apply {
                if (makeDefaultVersion) put("defaultVersionLinkId", linkId)
                if (categoryPathChanged && categoryPath != version.categoryPath) {
                    put("categoryPath", if (categoryPath.isEmpty()) JSONObject.NULL else org.json.JSONArray(categoryPath))
                }
                if (tagsChanged && tags != version.tags) put("tags", org.json.JSONArray(tags))
            }
            val versionPatch = buildSharedVersionMetadataPatch(
                original = version,
                versionName = versionName,
                title = title,
                authors = authors,
                metadata = metadata,
            )
            if (workPatch.length() == 0 && versionPatch.length() == 0 &&
                effectiveCoverChange is app.bookdock.android.model.BookCoverChange.Unchanged
            ) return Result.success(Unit)
            val result = server.saveSharedWorkMetadata(
                libraryId = libraryId,
                workId = workId,
                workPatch = workPatch,
                versionLinkId = linkId,
                versionPatch = versionPatch,
                coverChange = effectiveCoverChange,
            )
            if (activeServer !== server || _state.value.connectedAccount != account) {
                return Result.failure(CancellationException("account_changed"))
            }
            if (coverChange !is app.bookdock.android.model.BookCoverChange.Unchanged) {
                evictCoverCacheFor(item)
            }
            if (result.versions.isNotEmpty()) {
                _state.update { st ->
                    val defaultId = result.versions.first().defaultVersionLinkId ?: version.defaultVersionLinkId
                    val updatedPrimary = result.versions.firstOrNull { it.libraryVersionLinkId == defaultId }
                        ?: result.versions.firstOrNull { it.libraryVersionLinkId == linkId }
                        ?: result.versions.first()
                    val anchor = st.sharedDetailAnchor?.book
                    val next = if (anchor?.sharedLibraryId == libraryId && anchor.libraryBookId == workId) {
                        st.withVersions(anchor, result.versions)
                    } else st
                    next.copy(
                        serverBooks = st.serverBooks.map {
                            if (it.sharedLibraryId == libraryId && it.libraryBookId == workId) updatedPrimary else it
                        },
                        serverSearchBooks = st.serverSearchBooks?.map {
                            if (it.sharedLibraryId == libraryId && it.libraryBookId == workId) updatedPrimary else it
                        },
                    )
                }
            }
            refreshServerState(userInitiated = false)
            if (result.undoToken != null) {
                showActionToast(
                    message = localizedContext.getString(R.string.book_metadata_saved),
                    actionLabel = localizedContext.getString(R.string.action_undo),
                    action = {
                        scope.launch {
                            try {
                                server.undoSharedVisibility(result.undoToken)
                                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                                evictCoverCacheFor(item)
                                val anchor = _state.value.sharedDetailAnchor?.takeIf {
                                    it.book.sharedLibraryId == libraryId && it.book.libraryBookId == workId
                                }
                                refreshSharedVisibility(anchor ?: item, libraryId, server, account)
                            } catch (e: ServerException) {
                                if (activeServer === server) showToast(formatServerError(e))
                            }
                        }
                    },
                )
            } else {
                showToast(localizedContext.getString(R.string.book_metadata_saved))
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun lookupProviderIcon(provider: String): ByteArray? {
        val sourceId = provider.removePrefix("personal:")
        val server = activeServer
        val account = server?.account
        val accountSources = server?.cachedPersonalSources.orEmpty()
        if (metadataSourceOwner.usesDeviceSource(sourceId, account, accountSources)) {
            runCatching { devicePersonalMetadataStore.load(sourceId).icon }.getOrNull()?.let { return it }
        }
        if (server == null || account == null) return null
        val bytes = try {
            server.cachedPersonalSourceIcon(sourceId)
        } catch (_: IOException) {
            null
        }
        return bytes?.takeIf { server === activeServer && server.account == account }
    }

    private fun resolveCombinedMetadataProviders(
        server: BookDockServer?,
        config: app.bookdock.android.model.MetadataLookupConfiguration?,
        accountSources: List<app.bookdock.android.model.PersonalMetadataSource>,
    ): List<app.bookdock.android.model.MetadataLookupProvider> {
        val usingServer = server != null && server.account != null
        val localConfig = metadataCredentials.configuration()
        val hasWeRead = localConfig.weread || (usingServer && config?.weread == true)
        val hasGoogleBooks = localConfig.googlebooks || (usingServer && config?.googlebooks == true)
        val deviceSources = devicePersonalMetadataStore.list().filter {
            metadataSourceOwner.usesDeviceSource(it.sourceId, server?.account, accountSources)
        }
        val deviceIds = deviceSources.mapTo(mutableSetOf()) { it.sourceId }
        val mergedPersonal = deviceSources + accountSources.filter { it.sourceId !in deviceIds }
        return buildList {
            add(app.bookdock.android.model.MetadataLookupProvider("douban", localizedContext.getString(R.string.metadata_source_douban), hasDetail = true))
            if (hasWeRead) {
                add(app.bookdock.android.model.MetadataLookupProvider("weread", localizedContext.getString(R.string.metadata_source_weread), hasDetail = true))
            }
            add(app.bookdock.android.model.MetadataLookupProvider("qidian", localizedContext.getString(R.string.metadata_source_qidian), hasDetail = true))
            if (hasGoogleBooks) {
                add(app.bookdock.android.model.MetadataLookupProvider("googlebooks", "Google Books", hasDetail = false))
            }
            add(app.bookdock.android.model.MetadataLookupProvider("openlibrary", "Open Library", hasDetail = true))
            add(app.bookdock.android.model.MetadataLookupProvider("bangumi", "Bangumi", hasDetail = true))
            mergedPersonal.forEach { src ->
                add(
                    app.bookdock.android.model.MetadataLookupProvider(
                        id = "personal:${src.sourceId}",
                        label = src.name,
                        isPersonal = true,
                        hasDetail = src.hasDetail,
                        hasIcon = src.hasIcon,
                        isDevicePersonal = src.sourceId in deviceIds,
                    ),
                )
            }
        }
    }

    suspend fun loadMetadataLookupProviders(): List<app.bookdock.android.model.MetadataLookupProvider> {
        val server = activeServer
        val account = _state.value.connectedAccount
        if (server == null || account == null) {
            return resolveCombinedMetadataProviders(null, null, emptyList())
        }
        val config = runCatching { server.cachedMetadataConfiguration() }
            .getOrElse { server.cachedMetadataConfig ?: app.bookdock.android.model.MetadataLookupConfiguration() }
        val personal = runCatching { server.cachedPersonalMetadataSources() }
            .getOrElse { server.cachedPersonalSources.orEmpty() }
        if (activeServer !== server || _state.value.connectedAccount != account) return emptyList()
        return resolveCombinedMetadataProviders(server, config, personal)
    }

    private suspend fun fetchAccountMetadataGrant(
        provider: String,
        server: BookDockServer,
    ): app.bookdock.android.model.MetadataDeviceGrant? {
        val account = server.account ?: return null
        val scope = metadataSecrets.accountScope(account)
        return try {
            val grant = server.metadataDeviceGrant(provider)
            if (activeServer !== server || server.account != account) throw CancellationException("account_changed")
            currentCoroutineContext().ensureActive()
            if (!grant.isValid()) throw app.bookdock.android.model.DeviceMetadataException.InvalidResponse()
            runCatching { metadataSecrets.cacheGrant(grant, scope, provider) }
            grant
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (activeServer !== server || server.account != account) throw CancellationException("account_changed")
            if (e is ServerException.Transport || e is java.net.UnknownHostException || e is java.net.SocketTimeoutException) {
                return metadataSecrets.cachedGrant(scope, provider)
            }
            metadataSecrets.clear(scope, provider)
            if (e is ServerException.Api && (e.httpStatus == 401 || e.httpStatus == 403)) throw e
            null
        }
    }

    suspend fun searchMetadata(
        provider: String,
        query: String,
        weReadScope: String? = null,
    ): MetadataSearchResult {
        val trimmed = query.trim()
        val server = activeServer
        val account = _state.value.connectedAccount
        suspend fun checkSession() {
            currentCoroutineContext().ensureActive()
            if (server !== activeServer || _state.value.connectedAccount != account || server?.account != account) {
                throw CancellationException("account_changed")
            }
        }
        checkSession()
        val execution: MetadataExecution
        val found: List<MetadataSearchCandidate>
        if (provider in app.bookdock.android.data.device.DeviceMetadataLookup.BUILT_IN_PROVIDERS) {
            val needsGrant = (provider == "weread" || provider == "googlebooks") &&
                !metadataSourceOwner.usesDeviceKey(provider, account)
            val grant = if (needsGrant && server != null && account != null) {
                fetchAccountMetadataGrant(provider, server)
            } else null
            checkSession()
            execution = MetadataExecution(account, !needsGrant || grant != null, grant)
            found = when {
                execution.direct -> deviceMetadataLookup.search(trimmed, provider, weReadScope, grant = grant).map { it.candidate }
                server != null && account != null -> server.searchMetadata(provider, trimmed, weReadScope)
                else -> throw app.bookdock.android.model.DeviceMetadataException.MissingKey(provider)
            }
        } else if (provider.startsWith("personal:")) {
            val sourceId = provider.removePrefix("personal:")
            val local = metadataSourceOwner.usesDeviceSource(sourceId, account, server?.cachedPersonalSources.orEmpty()) &&
                devicePersonalMetadataStore.list().any { it.sourceId == sourceId }
            val grant = if (local) {
                val pkg = devicePersonalMetadataStore.load(sourceId)
                app.bookdock.android.model.MetadataDeviceGrant(
                    expiresAt = Double.MAX_VALUE,
                    variables = pkg.resolvedVariables,
                    entry = pkg.entry,
                    repository = pkg.source.repository,
                )
            } else if (server != null && account != null) {
                fetchAccountMetadataGrant(provider, server)?.takeIf { it.entry != null }
            } else null
            checkSession()
            execution = MetadataExecution(account, grant != null, grant)
            found = when {
                grant != null -> personalMetadataEngine.search(grant, provider, trimmed)
                server != null && account != null -> server.searchMetadata(provider, trimmed)
                else -> throw app.bookdock.android.model.DeviceMetadataException.Unavailable()
            }
        } else {
            throw app.bookdock.android.model.DeviceMetadataException.InvalidInput()
        }
        checkSession()
        return MetadataSearchResult(found.map { it.copy(execution = execution) }, execution)
    }

    suspend fun fetchMetadataDetail(candidate: MetadataSearchCandidate): MetadataSearchCandidate? {
        val server = activeServer
        val execution = candidate.execution ?: return null
        if (!execution.isCurrent(_state.value.connectedAccount)) return null
        val provider = candidate.provider
        val resolved = when {
            !execution.direct -> server?.metadataDetail(provider, candidate.id)
            provider.startsWith("personal:") ->
                personalMetadataEngine.detail(execution.grant ?: return null, provider, candidate.id)
            else -> deviceMetadataLookup.detail(provider, candidate.id, grant = execution.grant, fallbackCandidate = candidate)
        }
        currentCoroutineContext().ensureActive()
        if (server !== activeServer || !execution.isCurrent(_state.value.connectedAccount)) return null
        return resolved
    }

    suspend fun fetchMetadataCover(candidate: MetadataSearchCandidate, url: String): ByteArray? {
        val server = activeServer
        val execution = candidate.execution ?: return null
        if (!execution.isCurrent(_state.value.connectedAccount)) return null
        return try {
            val bytes = when {
                !execution.direct -> server?.metadataCover(candidate.provider, url)
                candidate.provider.startsWith("personal:") -> personalMetadataEngine.cover(url)
                else -> deviceMetadataLookup.cover(candidate.provider, url)
            }
            currentCoroutineContext().ensureActive()
            if (server !== activeServer || !execution.isCurrent(_state.value.connectedAccount)) null else bytes
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    // -----------------------------------------------------------------------
    // Third-Party Services Settings helpers
    // -----------------------------------------------------------------------

    fun usesDeviceWeReadSkill(): Boolean =
        metadataSourceOwner.usesDeviceKey(
            app.bookdock.android.data.device.DeviceMetadataCredentials.PROVIDER_WEREAD,
            _state.value.connectedAccount,
        )

    fun formatMetadataError(error: Throwable): String {
        val res = localizedContext.resources
        return when (error) {
            is app.bookdock.android.model.DeviceMetadataException.MissingKey -> when (error.provider) {
                "googlebooks" -> res.getString(R.string.metadata_err_missing_google)
                "weread" -> res.getString(R.string.metadata_err_missing_weread)
                else -> res.getString(R.string.metadata_err_missing_key)
            }
            is app.bookdock.android.model.DeviceMetadataException.InvalidKey -> res.getString(R.string.metadata_err_invalid_key)
            is app.bookdock.android.model.DeviceMetadataException.InvalidInput -> res.getString(R.string.metadata_err_invalid_input)
            is app.bookdock.android.model.DeviceMetadataException.Unavailable -> res.getString(R.string.metadata_err_unavailable)
            is app.bookdock.android.model.DeviceMetadataException.InvalidResponse -> res.getString(R.string.metadata_err_invalid_response)
            is app.bookdock.android.model.DeviceMetadataException.ResponseTooLarge -> res.getString(R.string.metadata_err_too_large)
            is app.bookdock.android.model.DeviceMetadataException.HttpStatus -> res.getString(R.string.metadata_err_http, error.status)
            is app.bookdock.android.model.DeviceMetadataException.Network -> res.getString(R.string.metadata_err_network)
            is app.bookdock.android.model.DeviceMetadataException.Timeout -> res.getString(R.string.metadata_err_timeout)
            is app.bookdock.android.model.DeviceMetadataException.Source ->
                if (error.detail == "weread_error") res.getString(R.string.metadata_err_weread_source)
                else res.getString(R.string.metadata_err_source_generic)
            is ServerException.Api -> error.serverMessage?.takeIf { it.isNotBlank() } ?: res.getString(R.string.metadata_err_source_generic)
            is ServerException.Transport, is java.io.IOException -> res.getString(R.string.metadata_err_network)
            else -> res.getString(R.string.metadata_err_source_generic)
        }
    }

    suspend fun testThirdPartyConnection(provider: String, usesServer: Boolean, key: String?): Boolean {
        return if (usesServer) {
            val server = activeServer ?: throw CancellationException("disconnected")
            val account = server.account ?: throw CancellationException("disconnected")
            val ok = server.testMetadataConnection(provider, key)
            if (activeServer !== server || server.account != account) throw CancellationException("account_changed")
            ok
        } else {
            deviceMetadataLookup.testConnection(provider, key)
        }
    }

    suspend fun saveThirdPartyApiKey(
        provider: String,
        usesServer: Boolean,
        key: String?,
    ): app.bookdock.android.model.MetadataLookupConfiguration? {
        return if (usesServer) {
            val server = activeServer ?: throw CancellationException("disconnected")
            val account = server.account ?: throw CancellationException("disconnected")
            val updated = server.updateMetadataConfiguration(provider, key)
            metadataSecrets.clear(metadataSecrets.accountScope(account), provider)
            if (activeServer !== server || server.account != account) throw CancellationException("account_changed")
            updated
        } else {
            metadataCredentials.setKey(key, provider)
            null
        }
    }

    suspend fun transferThirdPartyKeyToServer(provider: String): app.bookdock.android.model.MetadataLookupConfiguration? {
        val server = activeServer ?: return null
        val account = server.account ?: return null
        val key = metadataCredentials.key(provider) ?: return null
        val current = server.cachedMetadataConfiguration(force = true)
        if (activeServer !== server || server.account != account) return null
        val alreadyConfigured = if (provider == "weread") current.weread else current.googlebooks
        val result = if (!alreadyConfigured) server.updateMetadataConfiguration(provider, key) else current
        if (activeServer !== server || server.account != account || metadataCredentials.key(provider) != key) return result
        if (alreadyConfigured) {
            metadataSourceOwner.preferAccount(provider, account)
        } else {
            metadataCredentials.setKey(null, provider)
        }
        return result
    }

    suspend fun installPersonalSourceFromGitHub(url: String): app.bookdock.android.model.PersonalMetadataSource {
        val server = activeServer
        val account = server?.account
        return if (server != null && account != null) {
            val installed = server.installMetadataSourceFromGitHub(url)
            if (activeServer !== server || server.account != account) throw CancellationException("account_changed")
            installed
        } else {
            devicePersonalMetadataStore.installGitHub(url)
        }
    }

    suspend fun installPersonalSourceFromZip(bytes: ByteArray, fileName: String): app.bookdock.android.model.PersonalMetadataSource {
        val server = activeServer
        val account = server?.account
        return if (server != null && account != null) {
            val temp = File.createTempFile("bd-src-upload-", ".zip", appContext.cacheDir)
            try {
                withContext(Dispatchers.IO) { temp.writeBytes(bytes) }
                val installed = server.installMetadataSourceFromZip(temp)
                if (activeServer !== server || server.account != account) throw CancellationException("account_changed")
                installed
            } finally {
                temp.delete()
            }
        } else {
            devicePersonalMetadataStore.installZip(bytes, originRef = fileName)
        }
    }

    suspend fun transferPersonalSourceToServer(source: app.bookdock.android.model.PersonalMetadataSource) {
        val server = activeServer ?: return
        val account = server.account ?: return
        val pkg = devicePersonalMetadataStore.load(source.sourceId)
        val values = pkg.overrides
        val transferId = pkg.transferId(account)
        val receipt = server.transferMetadataSource(pkg.archiveFile, transferId, values)
        if (activeServer !== server || server.account != account) return
        if (receipt.sourceId != source.sourceId || receipt.originRef != "device-transfer:$transferId") return
        val latest = runCatching { devicePersonalMetadataStore.load(source.sourceId) }.getOrNull() ?: return
        if (latest.generation != pkg.generation || latest.overrides != values) return
        devicePersonalMetadataStore.remove(source.sourceId)
        pkg.clearTransfer(account)
    }

    suspend fun removePersonalSource(source: app.bookdock.android.model.PersonalMetadataSource, isDevice: Boolean) {
        if (isDevice) {
            devicePersonalMetadataStore.remove(source.sourceId)
            return
        }
        val server = activeServer ?: throw app.bookdock.android.model.DeviceMetadataException.Unavailable()
        val account = server.account ?: throw app.bookdock.android.model.DeviceMetadataException.Unavailable()
        server.removeMetadataSource(source.sourceId)
        metadataSecrets.clear(metadataSecrets.accountScope(account), "personal:${source.sourceId}")
        metadataSourceOwner.preferDeviceSource(source.sourceId, account)
    }

    suspend fun loadPersonalSourceVariables(
        source: app.bookdock.android.model.PersonalMetadataSource,
        isDevice: Boolean,
    ): app.bookdock.android.model.PersonalSourceConfiguration {
        if (!isDevice) {
            val server = activeServer ?: throw app.bookdock.android.model.DeviceMetadataException.Unavailable()
            return server.metadataSourceVariables(source.sourceId)
        }
        val pkg = devicePersonalMetadataStore.load(source.sourceId)
        val vars = source.variables.orEmpty()
        val values = pkg.overrides
        val secretKeys = vars.filter { it.secret }.mapTo(mutableSetOf()) { it.key }
        return app.bookdock.android.model.PersonalSourceConfiguration(
            sourceId = source.sourceId,
            variables = vars,
            values = values.filterKeys { it !in secretKeys },
            secrets = secretKeys.associateWith { values.containsKey(it) },
        )
    }

    suspend fun savePersonalSourceVariables(
        source: app.bookdock.android.model.PersonalMetadataSource,
        isDevice: Boolean,
        values: Map<String, String>,
        clearing: Set<String>,
    ) {
        if (!isDevice) {
            val server = activeServer ?: throw app.bookdock.android.model.DeviceMetadataException.Unavailable()
            val account = server.account ?: throw app.bookdock.android.model.DeviceMetadataException.Unavailable()
            server.saveMetadataSourceVariables(source.sourceId, values, clearing)
            metadataSecrets.clear(metadataSecrets.accountScope(account), "personal:${source.sourceId}")
        } else {
            val pkg = devicePersonalMetadataStore.load(source.sourceId)
            val updated = pkg.overrides.toMutableMap()
            clearing.forEach(updated::remove)
            updated.putAll(values)
            devicePersonalMetadataStore.saveOverrides(source.sourceId, pkg.generation, updated)
        }
    }

    suspend fun exportBookToCache(
        target: app.bookdock.android.model.BookExportTarget,
        targetFormat: String,
        applyReplacements: Boolean = false,
        onProgress: (app.bookdock.android.model.BookExportProgress) -> Unit,
    ): Result<Pair<File, String>> = withContext(Dispatchers.IO) {
        val exportDir = File(appContext.cacheDir, "book-exports").apply { mkdirs() }
        pruneStaleExports(exportDir)
        val safeBase = target.title.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().trimEnd('.', ' ').ifEmpty { "book" }
        val tempFile = File(exportDir, "${safeBase}_${System.currentTimeMillis()}.$targetFormat")
        try {
            if (target.deviceBook != null) {
                onProgress(app.bookdock.android.model.BookExportProgress.Waiting)
                val book = vault.getBook(target.deviceBook.id) ?: throw IOException("Missing device book")
                val server = activeServer
                val account = _state.value.connectedAccount
                val rules = if (applyReplacements) {
                    replacementStore.exportRules(
                        ReadingContent.Device(book.id, book.contentRevision, book.format),
                        server,
                        account,
                        rulesStore = readingRules,
                        orderSync = readingOrderSync,
                    )
                } else null
                app.bookdock.android.data.device.exportDeviceBook(appContext, vault, book, targetFormat, rules, tempFile)
                if (applyReplacements && (server !== activeServer || account != _state.value.connectedAccount)) {
                    throw CancellationException("account_changed")
                }
                val len = tempFile.length()
                onProgress(app.bookdock.android.model.BookExportProgress.Downloading(len, len.takeIf { it > 0L }))
                Result.success(tempFile to "$safeBase.$targetFormat")
            } else if (target.serverBook != null) {
                val server = activeServer ?: return@withContext Result.failure(ServerException.InvalidAddress())
                val account = _state.value.connectedAccount ?: return@withContext Result.failure(ServerException.InvalidAddress())
                val filename = server.exportBookFile(
                    book = target.serverBook,
                    targetFormat = targetFormat,
                    destination = tempFile,
                    applyReplacements = applyReplacements,
                    onProgress = onProgress,
                )
                if (activeServer !== server || _state.value.connectedAccount != account) {
                    tempFile.delete()
                    return@withContext Result.failure(CancellationException("account_changed"))
                }
                Result.success(tempFile to filename)
            } else {
                Result.failure(IllegalStateException("invalid_export_target"))
            }
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        }
    }

    private fun pruneStaleExports(exportDir: File) {
        val cutoff = System.currentTimeMillis() - 60L * 60L * 1000L
        exportDir.listFiles().orEmpty().forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }

    suspend fun fullCover(item: LibraryBookItem.Server): ByteArray? {
        val server = activeServer ?: return null
        val account = server.account ?: return null
        val bytes = try {
            server.fetchCoverBytes(item.book.id, item.book.coverUrl, CoverTier.ORIGINAL)
        } catch (_: IOException) {
            null
        }
        return bytes?.takeIf { server === activeServer && server.account == account && it.isNotEmpty() }
    }

    suspend fun exportCoverToCache(item: LibraryBookItem, bytes: ByteArray): Pair<File, String>? = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) return@withContext null
        val exportDir = File(appContext.cacheDir, "book-exports").apply { mkdirs() }
        pruneStaleExports(exportDir)
        val ext = app.bookdock.android.ui.library.detectImageExtension(bytes)
        val safeBase = item.title.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().trimEnd('.', ' ').ifEmpty { "cover" }
        val file = File.createTempFile("cover-", ".$ext", exportDir)
        file.writeBytes(bytes)
        file to "$safeBase-cover.$ext"
    }

    suspend fun loadBookShareLink(context: app.bookdock.android.model.BookShareContext): Result<app.bookdock.android.model.BookShareLink?> {
        val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
        val account = _state.value.connectedAccount ?: return Result.failure(ServerException.InvalidAddress())
        return try {
            val link = server.bookShare(context.versionId, context.libraryId)
            if (activeServer !== server || _state.value.connectedAccount != account) {
                return Result.failure(CancellationException("account_changed"))
            }
            Result.success(link)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createBookShareLink(
        context: app.bookdock.android.model.BookShareContext,
        duration: app.bookdock.android.model.BookShareDuration,
        replace: Boolean,
    ): Result<app.bookdock.android.model.BookShareLink> {
        val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
        val account = _state.value.connectedAccount ?: return Result.failure(ServerException.InvalidAddress())
        return try {
            val link = server.createBookShare(context.versionId, context.libraryId, duration, replace)
            if (activeServer !== server || _state.value.connectedAccount != account) {
                return Result.failure(CancellationException("account_changed"))
            }
            saveLastBookShareDuration(context.userId, link.duration)
            Result.success(link)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun revokeBookShareLink(context: app.bookdock.android.model.BookShareContext): Result<Unit> {
        val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
        val account = _state.value.connectedAccount ?: return Result.failure(ServerException.InvalidAddress())
        return try {
            server.revokeBookShare(context.versionId, context.libraryId)
            if (activeServer !== server || _state.value.connectedAccount != account) {
                return Result.failure(CancellationException("account_changed"))
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun resolveBookShareUrl(rawUrl: String): String =
        activeServer?.resolveShareUrl(rawUrl) ?: rawUrl

    fun lastBookShareDuration(userId: String): app.bookdock.android.model.BookShareDuration {
        val raw = appContext.getSharedPreferences("bookdock_share_prefs", Context.MODE_PRIVATE)
            .getString("duration:$userId", null)
        return app.bookdock.android.model.BookShareDuration.fromRaw(raw)
            ?: app.bookdock.android.model.BookShareDuration.SEVEN_DAYS
    }

    private fun saveLastBookShareDuration(userId: String, duration: app.bookdock.android.model.BookShareDuration) {
        appContext.getSharedPreferences("bookdock_share_prefs", Context.MODE_PRIVATE)
            .edit().putString("duration:$userId", duration.rawValue).apply()
    }

    fun toggleSharedWorkPinned(base: LibraryBookItem.Server, selected: ServerBook) {
        val state = _state.value
        val library = state.activeLibrary?.takeIf { it.canManage && it.id == selected.sharedLibraryId } ?: return
        val workId = selected.libraryBookId ?: return
        val server = activeServer ?: return
        val account = state.connectedAccount ?: return
        if (state.sharedVisibilitySaving) return
        if (toastAction != null) dismissToast()
        _state.update { it.copy(sharedVisibilitySaving = true) }
        scope.launch {
            try {
                val result = server.saveSharedWork(library.id, workId, pinned = !selected.pinned)
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                if (result.versions.isNotEmpty() && _state.value.detailBookId == base.stableId) {
                    _state.update { it.withVersions(base.book, result.versions) }
                }
                refreshSharedVisibility(base, library.id, server, account)
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                val undoToken = result.undoToken
                if (undoToken != null) {
                    showSharedUndoToast(
                        message = localizedContext.getString(
                            if (!selected.pinned) R.string.shared_work_pinned_toast else R.string.shared_work_unpinned_toast,
                        ),
                        undoToken = undoToken,
                        base = base,
                        libraryId = library.id,
                        server = server,
                        account = account,
                    )
                }
            } catch (error: ServerException) {
                if (activeServer === server) showToast(formatServerError(error))
            } finally {
                if (activeServer === server) _state.update { it.copy(sharedVisibilitySaving = false) }
            }
        }
    }

    fun changeSharedVisibility(base: LibraryBookItem.Server, selected: ServerBook, work: Boolean) {
        val state = _state.value
        val library = state.activeLibrary?.takeIf { it.canManage && it.id == selected.sharedLibraryId } ?: return
        val workId = selected.libraryBookId ?: return
        val linkId = selected.libraryVersionLinkId ?: return
        val server = activeServer ?: return
        val account = state.connectedAccount ?: return
        if (state.sharedVisibilitySaving) return
        if (toastAction != null) dismissToast()
        _state.update { it.copy(sharedVisibilitySaving = true) }
        val isSingleUnlisted = state.sharedDetailVersions.size == 1 && selected.versionStatus == "unlisted"
        scope.launch {
            try {
                val result = if (work && isSingleUnlisted) {
                    // Showing a single-version work whose only version is unlisted must relist both atomically.
                    server.saveSharedWork(library.id, workId, hidden = false, versionLinkId = linkId, listed = true)
                } else if (work) {
                    server.saveSharedWork(library.id, workId, hidden = !selected.hidden)
                } else {
                    server.saveSharedWork(library.id, workId, versionLinkId = linkId, listed = selected.versionStatus == "unlisted")
                }
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                if (result.versions.isNotEmpty() && _state.value.detailBookId == base.stableId) {
                    _state.update { it.withVersions(base.book, result.versions) }
                }
                refreshSharedVisibility(base, library.id, server, account)
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                val undoToken = result.undoToken
                if (undoToken != null) {
                    showSharedUndoToast(
                        message = localizedContext.getString(R.string.shared_visibility_updated),
                        undoToken = undoToken,
                        base = base,
                        libraryId = library.id,
                        server = server,
                        account = account,
                    )
                }
            } catch (error: ServerException) {
                if (activeServer === server) showToast(formatServerError(error))
            } finally {
                if (activeServer === server) _state.update { it.copy(sharedVisibilitySaving = false) }
            }
        }
    }

    fun deleteSharedBook(base: LibraryBookItem.Server, selected: ServerBook, deleteWork: Boolean) {
        val state = _state.value
        val library = state.activeLibrary?.takeIf { it.id == selected.sharedLibraryId } ?: return
        val canDelete = if (deleteWork) library.canManage else (library.canManage || selected.maintainable)
        if (!canDelete) return
        val workId = selected.libraryBookId ?: return
        val linkId = if (deleteWork) null else (selected.libraryVersionLinkId ?: return)
        val server = activeServer ?: return
        val account = state.connectedAccount ?: return
        if (state.sharedVisibilitySaving) return
        if (toastAction != null) dismissToast()
        _state.update { it.copy(sharedVisibilitySaving = true) }
        scope.launch {
            try {
                val removal = server.deleteSharedBook(library.id, workId, linkId)
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                val workRemoved = deleteWork || removal.trashed || removal.workDeleted
                if (workRemoved) {
                    if (_state.value.detailBookId == base.stableId) closeBookDetail()
                } else {
                    val remaining = runCatching { server.sharedBookVersions(library.id, workId) }.getOrNull()
                    if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                    val readableRemaining = remaining?.filter { it.readable }.orEmpty()
                    if (remaining == null || readableRemaining.isEmpty()) {
                        if (_state.value.detailBookId == base.stableId) closeBookDetail()
                    } else if (_state.value.detailBookId == base.stableId) {
                        _state.update { st ->
                            st.withVersions(base.book, remaining)
                        }
                    }
                }
                if (_state.value.activeLibrary?.id == library.id) {
                    refreshServerState(userInitiated = false)
                }
                val undoToken = removal.undoToken
                if (undoToken != null) {
                    showSharedUndoToast(
                        message = localizedContext.getString(
                            if (workRemoved) R.string.shared_work_deleted_toast else R.string.shared_version_deleted_toast,
                        ),
                        undoToken = undoToken,
                        base = if (workRemoved) null else base,
                        libraryId = library.id,
                        server = server,
                        account = account,
                    )
                } else {
                    showToast(
                        localizedContext.getString(
                            if (workRemoved) R.string.shared_work_deleted_toast else R.string.shared_version_deleted_toast,
                        ),
                    )
                }
            } catch (error: ServerException) {
                if (activeServer === server) showToast(formatServerError(error))
            } finally {
                if (activeServer === server) _state.update { it.copy(sharedVisibilitySaving = false) }
            }
        }
    }

    private fun showSharedUndoToast(
        message: String,
        undoToken: String,
        base: LibraryBookItem.Server?,
        libraryId: String,
        server: BookDockServer,
        account: ServerAccount,
    ) {
        showActionToast(
            message,
            localizedContext.getString(R.string.action_undo),
        ) {
            if (activeServer === server && _state.value.connectedAccount == account &&
                !_state.value.sharedVisibilitySaving
            ) {
                _state.update { it.copy(sharedVisibilitySaving = true) }
                scope.launch {
                    try {
                        server.undoSharedVisibility(undoToken)
                        if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                        if (base != null && _state.value.detailBookId == base.stableId) {
                            detailJob?.cancel()
                            loadBookDetail(base)
                        }
                        if (_state.value.activeLibrary?.id == libraryId) refreshServerState(userInitiated = false)
                    } catch (e: ServerException) {
                        if (activeServer === server) showToast(formatServerError(e))
                    } finally {
                        if (activeServer === server) _state.update { it.copy(sharedVisibilitySaving = false) }
                    }
                }
            }
        }
    }

    private suspend fun refreshSharedVisibility(
        base: LibraryBookItem.Server,
        libraryId: String,
        server: BookDockServer,
        account: ServerAccount,
    ) {
        if (activeServer !== server || _state.value.connectedAccount != account) return
        if (_state.value.detailBookId == base.stableId) {
            detailJob?.cancel()
            loadBookDetail(base)
        }
        if (_state.value.activeLibrary?.id == libraryId) refreshServerState(userInitiated = false)
    }

    fun closeBookDetail() {
        detailJob?.cancel()
        _state.value.detailBookId?.let { id ->
            if (recentDetails.get(id)?.versions != _state.value.sharedDetailVersions) recentDetails.remove(id)
        }
        _state.update {
            it.copy(
                detailBookId = null,
                sharedDetailAnchor = null,
                loadingDetailBookId = null,
                detailLoadErrorBookId = null,
                sharedDetailVersions = emptyList(),
                selectedDetailVersion = null,
                sharedDetailAccessDenied = false,
            )
        }
    }

    fun toggleBookPinned(item: LibraryBookItem) {
        val nextPinned = !item.pinned
        when (item) {
            is LibraryBookItem.Device -> {
                scope.launch {
                    withContext(Dispatchers.IO) { vault.updateBookVisibility(item.book.id, pinned = nextPinned) }
                    reloadDeviceBooks()
                }
            }
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return
                val account = _state.value.connectedAccount ?: return
                scope.launch {
                    try {
                        val updated = server.updateBookVisibility(item.book.id, pinned = nextPinned)
                        if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                        _state.update { st ->
                            st.copy(
                                serverBooks = st.serverBooks.map { if (it.id == item.book.id) it.copy(pinned = updated.pinned) else it },
                                serverSearchBooks = st.serverSearchBooks?.map {
                                    if (it.id == item.book.id) it.copy(pinned = updated.pinned) else it
                                },
                                serverBookDetails = st.serverBookDetails[item.book.id]?.let { d ->
                                    st.serverBookDetails + (item.book.id to d.copy(pinned = updated.pinned))
                                } ?: st.serverBookDetails,
                            )
                        }
                    } catch (e: IOException) {
                        showToast(formatServerError(e as? ServerException ?: ServerException.Transport(e)))
                    }
                }
            }
        }
    }

    fun toggleBookHidden(item: LibraryBookItem) {
        val nextHidden = !item.hidden
        when (item) {
            is LibraryBookItem.Device -> {
                scope.launch {
                    withContext(Dispatchers.IO) { vault.updateBookVisibility(item.book.id, hidden = nextHidden) }
                    reloadDeviceBooks()
                    if (nextHidden && !_state.value.showsHiddenBooks) {
                        showToast(localizedContext.getString(R.string.book_hidden_toast))
                    }
                }
            }
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return
                val account = _state.value.connectedAccount ?: return
                scope.launch {
                    try {
                        val updated = server.updateBookVisibility(item.book.id, hidden = nextHidden)
                        if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                        _state.update { st ->
                            st.copy(
                                serverBooks = st.serverBooks.map { if (it.id == item.book.id) it.copy(hidden = updated.hidden) else it },
                                serverSearchBooks = st.serverSearchBooks?.map {
                                    if (it.id == item.book.id) it.copy(hidden = updated.hidden) else it
                                },
                                serverBookDetails = st.serverBookDetails[item.book.id]?.let { d ->
                                    st.serverBookDetails + (item.book.id to d.copy(hidden = updated.hidden))
                                } ?: st.serverBookDetails,
                            )
                        }
                        if (nextHidden && !_state.value.showsHiddenBooks) {
                            showToast(localizedContext.getString(R.string.book_hidden_toast))
                        }
                    } catch (e: IOException) {
                        showToast(formatServerError(e as? ServerException ?: ServerException.Transport(e)))
                    }
                }
            }
        }
    }

    fun moveBookToTrash(item: LibraryBookItem, clearReadingData: Boolean) {
        ResidentReaderSlot.release()
        when (item) {
            is LibraryBookItem.Device -> {
                if (_state.value.isMigrating(item.book.id) || bookTransfer.isActive(item.book.id)) {
                    showToast(localizedContext.getString(R.string.upload_book_busy))
                    return
                }
                scope.launch {
                    withContext(Dispatchers.IO) { vault.moveToTrash(item.book.id, clearReadingData, _state.value.trashAutoCleanDays) }
                    reloadDeviceBooks()
                    refreshStorageSummary()
                    _state.update { st ->
                        if (st.detailBookId == item.stableId) st.copy(detailBookId = null) else st
                    }
                    showToast(localizedContext.getString(R.string.moved_to_trash_toast))
                }
            }
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return
                val account = _state.value.connectedAccount ?: return
                scope.launch {
                    try {
                        val undoToken = server.moveBookToTrash(item.book.id, deleteReadingData = clearReadingData)
                        if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                        _state.update { st ->
                            st.copy(
                                serverBooks = st.serverBooks.filterNot { it.id == item.book.id },
                                serverSearchBooks = st.serverSearchBooks?.filterNot { it.id == item.book.id },
                                serverBookDetails = st.serverBookDetails - item.book.id,
                                detailBookId = if (st.detailBookId == item.stableId) null else st.detailBookId,
                            )
                        }
                        if (undoToken != null) {
                            showActionToast(
                                message = localizedContext.getString(R.string.moved_to_trash_toast),
                                actionLabel = localizedContext.getString(R.string.action_undo),
                                action = {
                                    scope.launch {
                                        try {
                                            server.undoSharedVisibility(undoToken)
                                            if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                                            refreshServerState(userInitiated = false)
                                        } catch (e: ServerException) {
                                            if (activeServer === server) showToast(formatServerError(e))
                                        }
                                    }
                                },
                            )
                        } else {
                            showToast(localizedContext.getString(R.string.permanently_deleted_toast))
                        }
                        refreshServerState(userInitiated = false)
                    } catch (e: IOException) {
                        if (activeServer === server) {
                            showToast(formatServerError(e as? ServerException ?: ServerException.Transport(e)))
                        }
                    }
                }
            }
        }
    }

    fun restoreBookFromTrash(item: LibraryBookItem) {
        when (item) {
            is LibraryBookItem.Device -> {
                scope.launch {
                    withContext(Dispatchers.IO) { vault.restoreFromTrash(item.book.id) }
                    reloadDeviceBooks()
                    refreshStorageSummary()
                    showToast(localizedContext.getString(R.string.restored_from_trash_toast))
                }
            }
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return
                val account = _state.value.connectedAccount ?: return
                scope.launch {
                    try {
                        server.restoreBookFromTrash(item.book.id)
                        if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                        _state.update { st ->
                            st.copy(trashedServerBooks = st.trashedServerBooks.filterNot { it.id == item.book.id })
                        }
                        showToast(localizedContext.getString(R.string.restored_from_trash_toast))
                        refreshServerState(userInitiated = false)
                    } catch (e: IOException) {
                        showToast(formatServerError(e as? ServerException ?: ServerException.Transport(e)))
                    }
                }
            }
        }
    }

    fun permanentlyDeleteBookFromTrash(item: LibraryBookItem) {
        ResidentReaderSlot.release()
        when (item) {
            is LibraryBookItem.Device -> {
                scope.launch {
                    withContext(Dispatchers.IO) { if (vault.permanentlyDeleteBook(item.book.id, requireNotNull(item.book.deletedAtMs))) removeDeviceMembership(item.book.id) }
                    reloadDeviceBooks()
                    refreshStorageSummary()
                    showToast(localizedContext.getString(R.string.permanently_deleted_toast))
                }
            }
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return
                val account = _state.value.connectedAccount ?: return
                val deletedAt = item.deletedAtMs ?: return
                scope.launch {
                    try {
                        server.permanentlyDeleteBook(item.book.id, expectedDeletedAtMs = deletedAt)
                        remoteStore.removeDownload(account, item.book.id)
                        if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                        _state.update { st ->
                            st.copy(trashedServerBooks = st.trashedServerBooks.filterNot { it.id == item.book.id })
                        }
                        refreshStorageSummary()
                        showToast(localizedContext.getString(R.string.permanently_deleted_toast))
                    } catch (e: IOException) {
                        showToast(formatServerError(e as? ServerException ?: ServerException.Transport(e)))
                    }
                }
            }
        }
    }

    fun emptyTrash() {
        ResidentReaderSlot.release()
        val targets = _state.value.visibleBooks.takeIf { _state.value.viewingTrash }.orEmpty()
        if (targets.isEmpty()) return
        val server = activeServer
        val account = _state.value.connectedAccount
        scope.launch {
            var failed = 0
            for (item in targets) {
                when (item) {
                    is LibraryBookItem.Device -> {
                        withContext(Dispatchers.IO) { if (vault.permanentlyDeleteBook(item.book.id, requireNotNull(item.book.deletedAtMs))) removeDeviceMembership(item.book.id) }
                    }
                    is LibraryBookItem.Server -> {
                        val deletedAt = item.deletedAtMs
                        if (server != null && account != null && deletedAt != null) {
                            try {
                                server.permanentlyDeleteBook(item.book.id, expectedDeletedAtMs = deletedAt)
                                remoteStore.removeDownload(account, item.book.id)
                            } catch (_: Exception) {
                                failed++
                            }
                        }
                    }
                }
            }
            reloadDeviceBooks()
            if (server != null && account != null && _state.value.connectedAccount == account) {
                refreshTrash()
            }
            refreshStorageSummary()
            if (failed == 0) {
                showToast(localizedContext.getString(R.string.trash_emptied_toast))
            }
        }
    }

    // --- Session & Auth ---

    private fun handleSessionUnauthorized(server: BookDockServer, account: ServerAccount) {
        scope.launch {
            if (activeServer !== server || _state.value.connectedAccount != account) return@launch
            catalogSync.discardAccount(account)
            clearServerConnection()
            showToast(localizedContext.getString(R.string.error_unauthorized))
        }
    }

    private suspend fun restoreSavedSession(deviceLoad: Job) {
        val saved = try {
            withContext(Dispatchers.IO) { sessionStore.load() }
        } catch (_: IOException) {
            prefs.saveRestoringPersonalLibraryName(null)
            _state.update { it.copy(catalogInitialized = true, restoringPersonalLibraryName = null) }
            showToast(localizedContext.getString(R.string.session_restore_failed))
            return
        } ?: run {
            prefs.saveRestoringPersonalLibraryName(null)
            _state.update { it.copy(catalogInitialized = true, restoringPersonalLibraryName = null) }
            return
        }
        val server = try {
            BookDockServer.restore(saved, sessionStore, onUnauthorized = ::handleSessionUnauthorized)
        } catch (_: Exception) {
            sessionStore.clear()
            prefs.saveRestoringPersonalLibraryName(null)
            _state.update { it.copy(catalogInitialized = true, restoringPersonalLibraryName = null) }
            showToast(localizedContext.getString(R.string.session_restore_failed))
            return
        }
        activateServer(server, saved.account, profile = null, deviceLoad = deviceLoad)
        refreshServerState(userInitiated = false)
    }

    fun connect(rawAddress: String, username: String, password: String, onSuccess: () -> Unit) {
        if (_state.value.connecting) return
        scope.launch {
            _state.update { it.copy(connecting = true, connectError = null) }
            try {
                val server = BookDockServer.create(
                    rawAddress,
                    sessionStore,
                    onUnauthorized = ::handleSessionUnauthorized,
                )
                val profile = server.login(username.trim(), password)
                val account = server.account ?: throw ServerException.InvalidResponse("missing_account")
                activateServer(server, account, profile)
                _state.update { it.copy(connecting = false, connectError = null) }
                onSuccess()
                showToast(localizedContext.getString(R.string.connected_to_bookdock))
                try {
                    refreshServerState(userInitiated = false)
                } catch (_: Exception) {
                    showToast(localizedContext.getString(R.string.signed_in_library_unavailable))
                }
            } catch (e: ServerException) {
                val msg = formatServerError(e, isLogin = true)
                _state.update { it.copy(connecting = false, connectError = msg) }
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        connecting = false,
                        connectError = localizedContext.getString(R.string.error_login_failed),
                    )
                }
            }
        }
    }

    fun clearConnectError() {
        _state.update { it.copy(connectError = null) }
    }

    fun logout() {
        _state.value.connectedAccount?.let { account ->
            metadataSecrets.clearAccount(account)
            deviceTtsStore.clearPersonalServices(account)
            runCatching { readerAiStore.clearPersonalConnections(account) }
            scope.launch(Dispatchers.IO) { archiveHomeStore.clear(account) }
        }
        val oldServer = activeServer
        sessionStore.clear()
        clearServerConnection()
        widgetSyncJob?.cancel()
        scope.launch { app.bookdock.android.widget.WidgetSyncManager.clearAndUpdate(appContext) }
        showToast(localizedContext.getString(R.string.signed_out))
        if (oldServer != null) {
            scope.launch(Dispatchers.IO) { oldServer.logout() }
        }
    }

    private fun clearServerConnection() {
        ResidentReaderSlot.release()
        storageJob?.cancel()
        storageRefreshAt = 0L
        librarySearchJob?.cancel()
        detailJob?.cancel()
        if (_state.value.archiveOwner?.isDevice != true) resetArchiveDetail()
        invalidateArchiveReads(discard = true)
        archiveRefreshJob?.cancel()
        archiveComparisonJob?.cancel()
        archiveDayJob?.cancel()
        archiveListJob?.cancel()
        lastDeviceArchiveAllBooks = emptyList()
        pauseAndFlushReadingTimer()
        releaseManualTimerClaim()
        activeManualTimerId = null
        trialImages = emptyMap()
        lastThemeDeletion = null
        readingTimer.loadDraft(null)
        readingTimerContent = null
        timerBody.clear()
        serverSupportsReadingGoals = null
        stopReaderWarmup()
        clearAllUploadStates()
        val oldServer = activeServer
        oldServer?.readerRequests?.close()
        oldServer?.account?.let {
            metadataSecrets.clearAccount(it)
            deviceTtsStore.clearPersonalServices(it)
            runCatching { readerAiStore.clearPersonalConnections(it) }
        }
        answerUploadConfirmation(false)
        activeServer = null
        readingRules.catalogs.switchAccount(null)
        cancelReaderReads()
        recentVisibleRefresh = null
        visibleRefreshJob?.cancel()
        reconnectSyncJob?.cancel()
        releaseTemporaryReaderFile()
        debouncedFlushJob?.cancel()
        remoteStore.clearSessionGrants()
        recentDetails.evictAll()
        missingCovers.evictAll()
        coverCache.evictAll()
        avatarCache.evictAll()
        contentImageCache.evictAll()
        oldServer?.clearSocialCaches()
        prefs.saveRestoringPersonalLibraryName(null)
        _state.update {
            it.copy(
                directorySession = it.directorySession + 1,
                connectedAccount = null,
                hasCatalogSnapshot = false,
                normalizeTitle = prefs.loadNormalizeTitle(),
                trashAutoCleanDays = prefs.loadTrashAutoCleanDays(),
                serverVersion = null,
                readingGoals = prefs.loadReadingGoals(null),
                accountReaderTheme = null,
                accountProfile = null,
                profilePreferences = app.bookdock.android.model.ProfilePreferences(),
                unreadNotificationCount = 0,
                localProfile = localProfileStore.load(),
                localAvatarBytes = localProfileStore.loadAvatarBytes(),
                instanceInfo = null,
                duplicateUploadPrompt = null,
                serverSearchBooks = null,
                serverSearchLoading = false,
                authorFilter = null,
                seriesFilter = null,
                libraries = emptyList(),
                restoringPersonalLibraryName = null,
                activeLibrary = null,
                serverBooks = emptyList(),
                trashedServerBooks = emptyList(),
                trashError = null, loadingTrash = false, trashResolved = false,
                storageResolved = false, storageError = null,
                catalogVisibility = null,
                cachedCatalogVisibility = null,
                visibilityLoadedLibraryId = null,
                directoryShelves = emptyList(),
                directoryCategories = emptyList(),
                directoryTags = emptyList(),
                directoryLoading = false,
                directoryError = null,
                selectedShelfId = null,
                selectedCategoryPath = null,
                selectedTagName = null,
                serverBookDetails = emptyMap(),
                sharedDetailAnchor = null,
                sharedDetailVersions = emptyList(),
                collectingVersionLinkId = null,
                selectedDetailVersion = null,
                sharedDetailAccessDenied = false,
                archiveHasSnapshot = false, archiveLoading = false,
                archiveSnapshot = app.bookdock.android.model.ArchiveStatsSnapshot(range = it.archiveStatsRange),
                archiveBooks = emptyList(),
                archiveError = null,
                archiveComparisonSnapshot = null,
                archiveSelectedDay = null,
                archiveDaySnapshot = null,
                archiveDayLoading = false,
                archiveBookQuery = app.bookdock.android.model.ArchiveBookQuery(),
                archiveListBooks = emptyList(),
                archiveListLoading = false,
                archiveListError = null,
                archiveBookDetail = it.archiveBookDetail?.takeIf { _ -> it.archiveOwner?.isDevice == true },
                sharedVisibilitySaving = false,
                updatingReadStatus = false,
                loadingDetailBookId = null,
                detailBookId = it.detailBookId?.takeIf { id -> id.startsWith("device:") },
                localServerProgress = emptyMap(),
                cachedServerStorage = emptyList(),
                downloadedBookIds = emptySet(),
                downloadingBookIds = emptySet(),
                loadingCatalog = false,
                userRefreshing = false,
                showsHiddenBooks = false,
                libraryLoadError = null,
                syncStatus = SyncStatusSummary(),
                activeReader = it.activeReader?.takeIf { r -> r.content !is ReadingContent.Server },
            )
        }
        refreshStorageSummary()
    }

    private suspend fun activateServer(
        server: BookDockServer,
        account: ServerAccount,
        profile: AccountProfile?,
        deviceLoad: Job? = null,
    ) {
        val previous = activeServer
        val cachedMeta = withContext(Dispatchers.IO) { catalogSync.loadAccountMetadata(account) }
        val cachedLibs = cachedMeta?.libraries.orEmpty()
        val cachedPersonalLib = cachedLibs.firstOrNull { it.isPrivate }
        val cachedPersonalId = cachedPersonalLib?.id
        val (cachedBooks, cachedVis, cachedDir) = withContext(Dispatchers.IO) {
            Triple(
                cachedPersonalId?.let { catalogSync.loadCachedBooks(account, it) },
                cachedPersonalId?.let { catalogSync.loadVisibility(account, it) },
                cachedPersonalId?.let { catalogSync.loadDirectorySnapshot(account, it) },
            )
        }
        if (activeServer !== previous || server.account != account || (profile == null && previous != null)) throw CancellationException("account_changed")
        val switchingAccount = activeServer != null && activeServer?.account != account
        val replacingConnection = activeServer != null && activeServer !== server
        val previousArchive = _state.value.archiveOwner
        if (activeServer == null) invalidateArchiveReads(discard = true)
        if (replacingConnection) {
            ResidentReaderSlot.release()
            if (readingTimerContent is ReadingContent.Server) pauseAndFlushReadingTimer()
            releaseManualTimerClaim()
            activeManualTimerId = null
            trialImages = emptyMap()
            lastThemeDeletion = null
            resetArchiveDetail()
            invalidateArchiveReads(discard = true)
            archiveRefreshJob?.cancel()
            archiveListJob?.cancel()
            archiveDayJob?.cancel()
            archiveComparisonJob?.cancel()
            if (switchingAccount) {
                lastDeviceArchiveAllBooks = emptyList()
                _state.update { it.copy(
                    archiveBooks = emptyList(), archiveListBooks = emptyList(), archiveSelectedDay = null,
                    archiveHasSnapshot = false,
                    archiveSnapshot = app.bookdock.android.model.ArchiveStatsSnapshot(range = it.archiveStatsRange),
                    archiveComparisonSnapshot = null, archiveDaySnapshot = null, archiveError = null,
                    archiveBookQuery = app.bookdock.android.model.ArchiveBookQuery(),
                    archiveListLoading = false, archiveLoading = false, archiveDayLoading = false, archiveListError = null,
                ) }
            }
            stopReaderWarmup()
            clearAllUploadStates()
            activeServer?.readerRequests?.close()
            activeServer?.account?.let {
                metadataSecrets.clearAccount(it)
                deviceTtsStore.clearPersonalServices(it)
                runCatching { readerAiStore.clearPersonalConnections(it) }
            }
            activeServer?.clearSocialCaches()
            cancelReaderReads()
            remoteStore.clearSessionGrants()
            recentDetails.evictAll()
            missingCovers.evictAll()
            coverCache.evictAll()
            avatarCache.evictAll()
            contentImageCache.evictAll()
            releaseTemporaryReaderFile()
        }
        if (activeServer !== server) answerUploadConfirmation(false)
        storageJob?.cancel()
        storageRefreshAt = 0L
        activeServer = server
        server.attachPreview(app.bookdock.android.data.server.SettingsPreview(
            appContext.getSharedPreferences("settings_preview", android.content.Context.MODE_PRIVATE), account.scopeKey,
        ))
        readingRules.catalogs.switchAccount(account)
        uploadRetryBackoffMs = 10_000L
        serverSupportsReadingGoals = null
        localProfileStore.reset()
        if (cachedPersonalLib != null) prefs.saveRestoringPersonalLibraryName(cachedPersonalLib.name)
        _state.update {
            it.copy(
                directorySession = it.directorySession + 1,
                connectedAccount = account,
                trashedServerBooks = if (switchingAccount) emptyList() else it.trashedServerBooks,
                trashResolved = !switchingAccount && it.trashResolved,
                trashError = null, loadingTrash = false,
                storageResolved = !switchingAccount && it.storageResolved, storageError = null,
                cachedServerStorage = if (switchingAccount) emptyList() else it.cachedServerStorage,
                normalizeTitle = prefs.cachedNormalizeTitle(account.scopeKey),
                trashAutoCleanDays = prefs.cachedRetention(account.scopeKey),
                serverVersion = null,
                localProfile = app.bookdock.android.data.device.LocalProfile(),
                localAvatarBytes = null,
                unreadNotificationCount = if (switchingAccount) 0 else it.unreadNotificationCount,
                profilePreferences = if (switchingAccount) app.bookdock.android.model.ProfilePreferences() else it.profilePreferences,
                readingGoals = prefs.loadReadingGoals(account.scopeKey),
                accountReaderTheme = prefs.loadAccountTheme(account),
                accountProfile = profile ?: cachedMeta?.profile ?: it.accountProfile.takeUnless { switchingAccount },
                instanceInfo = cachedMeta?.instanceInfo ?: if (switchingAccount) null else it.instanceInfo,
                duplicateUploadPrompt = if (switchingAccount) null else it.duplicateUploadPrompt,
                directoryLoading = false,
                directoryError = null,
                selectedShelfId = null,
                selectedCategoryPath = null,
                selectedTagName = null,
                categoryDirectOnly = false,
                directoryShelves = cachedDir?.shelves ?: if (switchingAccount || it.activeLibrary != null) emptyList() else it.directoryShelves,
                directoryCategories = cachedDir?.categories ?: if (switchingAccount || it.activeLibrary != null) emptyList() else it.directoryCategories,
                directoryTags = cachedDir?.tags ?: if (switchingAccount || it.activeLibrary != null) emptyList() else it.directoryTags,
                libraries = if (cachedLibs.isNotEmpty() || switchingAccount) cachedLibs else it.libraries,
                restoringPersonalLibraryName = cachedPersonalLib?.name?.takeIf { name -> name.isNotBlank() }
                    ?: if (switchingAccount) null else it.restoringPersonalLibraryName,
                serverSearchBooks = null,
                serverSearchLoading = false,
                activeLibrary = null,
                sharedDetailAnchor = if (switchingAccount || replacingConnection) null else it.sharedDetailAnchor,
                serverBookDetails = if (switchingAccount || replacingConnection) emptyMap() else it.serverBookDetails,
                sharedDetailVersions = if (switchingAccount || replacingConnection) emptyList() else it.sharedDetailVersions,
                collectingVersionLinkId = if (switchingAccount || replacingConnection) null else it.collectingVersionLinkId,
                selectedDetailVersion = if (switchingAccount || replacingConnection) null else it.selectedDetailVersion,
                sharedDetailAccessDenied = if (switchingAccount || replacingConnection) false else it.sharedDetailAccessDenied,
                sharedVisibilitySaving = if (switchingAccount || replacingConnection) false else it.sharedVisibilitySaving,
                updatingReadStatus = if (switchingAccount || replacingConnection) false else it.updatingReadStatus,
                loadingDetailBookId = if (switchingAccount || replacingConnection) null else it.loadingDetailBookId,
                detailLoadErrorBookId = if (switchingAccount || replacingConnection) null else it.detailLoadErrorBookId,
                detailBookId = if (switchingAccount || replacingConnection) it.detailBookId?.takeIf { id -> id.startsWith("device:") } else it.detailBookId,
                serverBooks = cachedBooks ?: if (switchingAccount) emptyList() else it.serverBooks,
                catalogVisibility = if (switchingAccount) null else it.catalogVisibility,
                cachedCatalogVisibility = cachedVis,
                visibilityLoadedLibraryId = if (switchingAccount) null else it.visibilityLoadedLibraryId,
                showsHiddenBooks = if (switchingAccount) false else it.showsHiddenBooks,
                localServerProgress = if (switchingAccount) emptyMap() else it.localServerProgress,
                downloadedBookIds = if (switchingAccount) emptySet() else it.downloadedBookIds,
                syncStatus = if (switchingAccount) SyncStatusSummary() else it.syncStatus,
                catalogInitialized = it.catalogInitialized || cachedBooks != null,
                hasCatalogSnapshot = cachedBooks != null,
                libraryLoadError = null,
                activeReader = it.activeReader?.takeUnless { reader -> replacingConnection && reader.content is ReadingContent.Server },
            )
        }
        // Publish the catalog before scanning every reading state file.
        scope.launch {
            refreshCatalogProjection(server, account)
            deviceLoad?.join()
            if (activeServer !== server || _state.value.connectedAccount != account) return@launch
            refreshStorageSummary()
            if (rootTab != RootTab.ARCHIVE) refreshArchiveHome(preloadOnly = true)
        }
        nextUploadRetryAtMs = 0L
        ensureTimerLoop()
        if (replacingConnection && previousArchive != null && (previousArchive.isDevice || !switchingAccount)) {
            loadBookArchive(previousArchive, _state.value.resolveBookByStableId(previousArchive.stableId))
        }
        if (rootTab == RootTab.ARCHIVE) refreshArchiveHome() else {
            scope.launch { syncReadingGoalsFromServer(server, account) }
        }
    }

    // --- Catalog & Libraries ---

    fun selectLibrary(library: ServerLibrary?) {
        val current = _state.value
        if (current.activeLibrary?.id == library?.id) {
            if (current.viewingTrash) {
                setViewingTrash(false)
            }
            if (current.selectedShelfId != null || current.selectedCategoryPath != null || current.selectedTagName != null) {
                _state.update {
                    it.copy(
                        selectedShelfId = null,
                        selectedCategoryPath = null,
                        selectedTagName = null,
                    )
                }
            }
            return
        }
        val account = current.connectedAccount
        val targetLibId = library?.id ?: current.personalLibrary?.id
        val cached = if (account != null && targetLibId != null) {
            catalogSync.loadCachedBooks(account, targetLibId)
        } else {
            null
        }
        val cachedVis = if (account != null && targetLibId != null) {
            catalogSync.loadVisibility(account, targetLibId)
        } else {
            null
        }
        val cachedDir = if (account != null && targetLibId != null) {
            catalogSync.loadDirectorySnapshot(account, targetLibId)
        } else {
            null
        }
        _state.update {
            it.copy(
                viewingTrash = false,
                directorySession = it.directorySession + 1,
                directoryLoading = false,
                activeLibrary = library,
                serverSearchBooks = null,
                authorFilter = null,
                seriesFilter = null,
                selectedShelfId = null,
                selectedCategoryPath = null,
                selectedTagName = null,
                serverBooks = cached ?: emptyList(),
                hasCatalogSnapshot = cached != null,
                directoryShelves = cachedDir?.shelves.orEmpty(),
                directoryCategories = cachedDir?.categories.orEmpty(),
                directoryTags = cachedDir?.tags.orEmpty(),
                directoryError = null,
                catalogVisibility = null,
                cachedCatalogVisibility = cachedVis,
                visibilityLoadedLibraryId = null,
                libraryLoadError = null,
            )
        }
        refreshLibrarySearch()
        scope.launch { refreshServerState(userInitiated = false) }
    }

    fun refreshLibrary(userInitiated: Boolean) {
        scope.launch {
            reloadDeviceBooks()
            if (activeServer != null) {
                refreshServerState(userInitiated = userInitiated)
            }
        }
    }

    fun syncNow() {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        scope.launch {
            try {
                val syncStatus = flushPendingWrites(server, account)
                val writesCompleted = syncStatus?.pendingCount == 0 && syncStatus.rejectedCount == 0
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                val refreshed = refreshServerState(userInitiated = true)
                if (activeServer === server && writesCompleted && refreshed) {
                    showToast(localizedContext.getString(R.string.sync_complete))
                }
            } catch (e: IOException) {
                if (activeServer === server && _state.value.connectedAccount == account) {
                    showToast(formatServerError(e as? ServerException ?: ServerException.Transport(e)))
                }
            }
        }
    }

    val bookImporter: DeviceBookImporter get() = importer

    fun refreshAfterTocRebuild(item: LibraryBookItem) {
        scope.launch {
            when (item) {
                is LibraryBookItem.Device -> reloadDeviceBooks()
                is LibraryBookItem.Server -> {
                    openBookDetail(item)
                    refreshLibrary(userInitiated = false)
                }
            }
        }
    }

    private suspend fun refreshCatalogProjection(server: BookDockServer, account: ServerAccount) {
        while (activeServer === server && _state.value.connectedAccount == account) {
            val before = _state.value
            val changes = catalogReadingChanges
            val projection = withContext(Dispatchers.IO) { remoteStore.catalogState(account) }
            if (activeServer !== server || _state.value.connectedAccount != account) return
            val current = _state.value
            // Retry a scan overtaken by a progress save, download or sync acknowledgement.
            if (changes != catalogReadingChanges || current.localServerProgress !== before.localServerProgress ||
                current.downloadedBookIds !== before.downloadedBookIds || current.syncStatus != before.syncStatus
            ) continue
            _state.update {
                it.copy(
                    downloadedBookIds = projection.downloaded,
                    localServerProgress = projection.progress,
                    syncStatus = projection.sync,
                )
            }
            return
        }
    }

    private suspend fun reloadDeviceBooks(deferCleanup: Boolean = false) {
        if (!deferCleanup) withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            for (book in vault.listTrashedBooks()) {
                val expires = book.trashExpiresAtMs ?: continue
                val deleted = book.deletedAtMs ?: continue
                if (expires <= now && vault.permanentlyDeleteBook(book.id, deleted)) removeDeviceMembership(book.id)
            }
        }
        val snapshot = withContext(Dispatchers.IO) { runCatching { deviceCatalog.load() } }
        if (snapshot.isFailure) showToast(localizedContext.getString(R.string.directory_read_error))
        val (books, trashed) = withContext(Dispatchers.IO) {
            vault.listBooks(includeHidden = true) to vault.listTrashedBooks()
        }
        _state.update {
            it.copy(
                deviceBooks = books,
                deviceCatalogUnavailable = snapshot.isFailure,
                deviceCatalogSnapshot = snapshot.getOrNull()?.takeIf { loaded -> loaded.version >= it.deviceCatalogSnapshot.version }
                    ?: it.deviceCatalogSnapshot,
                trashedDeviceBooks = trashed,
                deviceCatalogLoaded = true,
            )
        }
        if (deferCleanup && trashed.any { (it.trashExpiresAtMs ?: Long.MAX_VALUE) <= System.currentTimeMillis() }) {
            scope.launch {
                delay(1_000)
                reloadDeviceBooks()
            }
        }
    }

    fun discardFailedSyncOps() {
        val account = _state.value.connectedAccount ?: return
        scope.launch {
            val removed = remoteStore.discardFailedOps(account)
            if (_state.value.connectedAccount != account) return@launch
            _state.update {
                it.copy(
                    syncStatus = remoteStore.getSyncStatus(account),
                    localServerProgress = remoteStore.localCatalogProgress(account),
                )
            }
            if (removed > 0) {
                showToast(localizedContext.getString(R.string.sync_failed_cleared))
            }
        }
    }

    private suspend fun refreshServerState(userInitiated: Boolean): Boolean {
        val server = activeServer ?: return false
        val account = _state.value.connectedAccount ?: return false
        val requestGeneration = ++catalogRequestGeneration
        val currentActiveLib = _state.value.activeLibrary
        var targetLibraryId = currentActiveLib?.id ?: _state.value.personalLibrary?.id
        val refreshFilters = _state.value.visibleCatalogFilters()
        val readingChanges = catalogReadingChanges
        fun isCurrentSession(): Boolean = activeServer === server && _state.value.connectedAccount == account
        fun isCurrentRequest(): Boolean =
            requestGeneration == catalogRequestGeneration && isCurrentSession()

        _state.update {
            it.copy(
                loadingCatalog = true,
                userRefreshing = userInitiated,
                libraryLoadError = null,
            )
        }

        // Warm only the catalog scope that initiated this request.
        val warmLibId = currentActiveLib?.id ?: _state.value.personalLibrary?.id
        if (!_state.value.hasCatalogSnapshot && _state.value.serverBooks.isEmpty() && warmLibId != null) {
            val cached = withContext(Dispatchers.IO) { catalogSync.loadCachedBooks(account, warmLibId) }
            if (cached != null && isCurrentRequest()) {
                _state.update { it.copy(serverBooks = cached, catalogInitialized = true, hasCatalogSnapshot = true) }
            }
        }

        try {
            val profile = server.me()
            if (!isCurrentRequest()) return false
            val libs = server.listLibraries()
            if (!isCurrentRequest()) return false
            val fetchedInstanceInfo = try {
                server.fetchInstanceInfo()
            } catch (e: ServerException) {
                if (e.isUnauthorized) throw e
                _state.value.instanceInfo
            }
            if (!isCurrentRequest()) return false
            withContext(Dispatchers.IO) { catalogSync.saveAccountMetadata(account, profile, libs, fetchedInstanceInfo) }

            val targetLib = currentActiveLib?.let { active ->
                libs.firstOrNull { it.id == active.id && it.isJoined }
            }
            val personalLib = libs.firstOrNull { it.isPrivate }
            targetLibraryId = targetLib?.id ?: personalLib?.id
            val fetchedBooks = when {
                targetLib != null -> catalogSync.refreshSharedLibrary(server, account, targetLib.id, ::isCurrentSession)
                personalLib != null -> catalogSync.refreshPersonalLibrary(server, account, personalLib.id, ::isCurrentSession)
                else -> {
                    val (books, _) = server.listPersonalBooks(page = 1, pageSize = 50)
                    books
                }
            }
            if (!isCurrentRequest()) return false

            val visLibId = targetLibraryId
            val (fetchedVisibility, cachedVisibility) = visLibId?.let {
                catalogSync.refreshVisibility(server, account, it, targetLib == null, ::isCurrentRequest)
            } ?: (null to null)
            if (!isCurrentRequest()) return false

            prefs.saveRestoringPersonalLibraryName(personalLib?.name)
            _state.update {
                it.copy(
                    accountProfile = profile,
                    instanceInfo = fetchedInstanceInfo,
                    libraries = libs,
                    restoringPersonalLibraryName = null,
                    directorySession = if (targetLib?.id != it.activeLibrary?.id) it.directorySession + 1 else it.directorySession,
                    directoryShelves = if (targetLib?.id == it.activeLibrary?.id) it.directoryShelves else emptyList(),
                    directoryCategories = if (targetLib?.id == it.activeLibrary?.id) it.directoryCategories else emptyList(),
                    directoryTags = if (targetLib?.id == it.activeLibrary?.id) it.directoryTags else emptyList(),
                    activeLibrary = targetLib,
                    serverBooks = fetchedBooks,
                    hasCatalogSnapshot = true,
                    catalogVisibility = fetchedVisibility,
                    cachedCatalogVisibility = cachedVisibility,
                    visibilityLoadedLibraryId = visLibId,
                    loadingCatalog = false,
                    userRefreshing = false,
                    catalogInitialized = true,
                    libraryLoadError = null,
                )
            }
            refreshCatalogProjection(server, account)
            if (!isCurrentRequest()) return false
            if (refreshFilters == _state.value.visibleCatalogFilters() && readingChanges == catalogReadingChanges) {
                val key = VisibleCatalogScope(server, visLibId, refreshFilters, readingChanges)
                recentVisibleRefresh = key to android.os.SystemClock.elapsedRealtime()
            }
            refreshLibrarySearch()
            // Refresh shared appearance independently of opening a publication.
            scope.launch { refreshAccountReaderTheme(server, account) }
            runCatching { flushPendingWrites(server, account) }
            return isCurrentRequest()
        } catch (e: ServerException) {
            if (!isCurrentRequest()) return false
            if (e is ServerException.Api && e.httpStatus == 401) {
                _state.update {
                    it.copy(
                        loadingCatalog = false,
                        userRefreshing = false,
                        catalogInitialized = true,
                        libraryLoadError = localizedContext.getString(R.string.error_unauthorized),
                    )
                }
                if (userInitiated) showToast(localizedContext.getString(R.string.error_unauthorized))
                return false
            }
            if (e.isPermissionOrMissing) {
                targetLibraryId?.let { catalogSync.discardLibrary(account, it, ::isCurrentRequest) }
                _state.update {
                    it.withoutDirectory().copy(
                        serverBooks = emptyList(),
                        hasCatalogSnapshot = false,
                        serverSearchBooks = null,
                        catalogVisibility = null,
                        cachedCatalogVisibility = null,
                        visibilityLoadedLibraryId = null,
                        loadingCatalog = false,
                        userRefreshing = false,
                        catalogInitialized = true,
                        libraryLoadError = formatServerError(e),
                    )
                }
                return false
            }
            // Transport failure: preserve valid cached books; show inline error only if empty.
            val hasCache = _state.value.hasCatalogSnapshot || _state.value.visibleBooks.isNotEmpty()
            _state.update {
                it.copy(
                    loadingCatalog = false,
                    userRefreshing = false,
                    catalogInitialized = true,
                    libraryLoadError = if (hasCache) null else formatServerError(e),
                )
            }
            if (userInitiated) {
                showToast(
                    if (e.isTransportFailure) {
                        localizedContext.getString(R.string.error_offline_showing_local)
                    } else {
                        formatServerError(e)
                    }
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (!isCurrentRequest()) return false
            val hasCache = _state.value.hasCatalogSnapshot || _state.value.visibleBooks.isNotEmpty()
            _state.update {
                it.copy(
                    loadingCatalog = false,
                    userRefreshing = false,
                    catalogInitialized = true,
                    libraryLoadError = if (hasCache) null else localizedContext.getString(R.string.error_invalid_response),
                )
            }
            if (userInitiated) showToast(localizedContext.getString(R.string.error_invalid_response))
        }
        return false
    }

    // --- Device Import & Deletion ---

    private var uploadConfirmation: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    fun answerUploadConfirmation(confirmed: Boolean) {
        uploadConfirmation?.complete(confirmed)
    }

    fun uploadLibraryUris(uris: List<Uri>, expectedScope: String) {
        val server = activeServer ?: return
        val origin = _state.value
        fun current() = activeServer === server && _state.value.connectedAccount?.scopeKey == expectedScope &&
            _state.value.allowsServerUpload
        if (!current() || uris.isEmpty() || origin.importingDeviceBook) return
        scope.launch {
            _state.update { it.copy(importingDeviceBook = true) }
            var completed = 0
            var failed = 0
            var message: String? = null
            try {
                for (uri in uris) {
                    if (!current()) return@launch
                    try {
                        val result = importer.withUploadSource(uri, origin.instanceInfo?.uploadMaxBytes) { file, name ->
                            if (!current()) return@withUploadSource null
                            val first = server.uploadLibraryFile(file, name, false)
                            if (first.correspondingTitle == null) return@withUploadSource first
                            val confirmed = withContext(Dispatchers.Main) {
                                if (!current()) return@withContext false
                                val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
                                uploadConfirmation = answer
                                _state.update { it.copy(correspondingTitle = first.correspondingTitle) }
                                try { answer.await() } finally {
                                    uploadConfirmation = null
                                    _state.update { it.copy(correspondingTitle = null) }
                                }
                            }
                            if (confirmed && current()) server.uploadLibraryFile(file, name, true) else null
                        } ?: continue
                        if (!current()) return@launch
                        completed++
                        if (!result.duplicated) highlightBook("server:${result.id}")
                        message = localizedContext.getString(if (result.duplicated) R.string.upload_book_duplicate_generic else R.string.upload_book_success)
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        failed++
                        message = when (e) {
                            is ImportException -> formatImportError(e)
                            is ServerException -> formatServerError(e)
                            else -> localizedContext.getString(R.string.import_error_open)
                        }
                    }
                }
                if (!current()) return@launch
                if (completed > 0) refreshLibrary(userInitiated = false)
                if (completed + failed > 1) showToast(localizedContext.getString(R.string.batch_partial_fmt, completed, failed))
                else message?.let { showToast(it) }
            } finally {
                _state.update { it.copy(importingDeviceBook = false) }
            }
        }
    }

    fun importDeviceUri(uri: Uri) = importDeviceUris(listOf(uri))

    fun importDeviceUris(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.importingDeviceBook) return
        val normalize = _state.value.normalizeTitle
        scope.launch {
            _state.update { it.copy(importingDeviceBook = true) }
            try {
                if (uris.size == 1) {
                    try {
                        val book = importer.importUri(uris.first(), normalize)
                        reloadDeviceBooks()
                        refreshStorageSummary()
                        val item = LibraryBookItem.Device(book)
                        highlightBook(item.stableId)
                        openBook(item)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ImportException) {
                        showToast(formatImportError(e))
                    } catch (_: Exception) {
                        showToast(localizedContext.getString(R.string.import_error_open))
                    }
                    return@launch
                }

                var importedCount = 0
                var failedCount = 0
                var lastImported: DeviceBook? = null
                for (uri in uris) {
                    try {
                        lastImported = importer.importUri(uri, normalize)
                        importedCount++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failedCount++
                    }
                }
                reloadDeviceBooks()
                refreshStorageSummary()
                lastImported?.let { highlightBook(LibraryBookItem.Device(it).stableId) }
                val toast = when {
                    importedCount > 0 && failedCount == 0 ->
                        localizedContext.getString(R.string.import_batch_success_fmt, importedCount)
                    importedCount > 0 && failedCount > 0 ->
                        localizedContext.getString(R.string.import_batch_partial_fmt, importedCount, failedCount)
                    else ->
                        localizedContext.getString(R.string.import_error_open)
                }
                showToast(toast)
            } finally {
                _state.update { it.copy(importingDeviceBook = false) }
            }
        }
    }

    private fun formatImportError(e: ImportException): String = when (e) {
        is ImportException.UnsupportedFormat -> localizedContext.getString(R.string.import_error_format)
        is ImportException.EmptyOrTooLarge -> localizedContext.getString(R.string.import_error_size)
        is ImportException.PublishFailed -> localizedContext.getString(R.string.import_error_save)
        is ImportException.ValidationFailed -> localizedContext.getString(R.string.import_error_open)
    }

    fun deleteDeviceBook(book: DeviceBook, clearReadingData: Boolean) {
        ResidentReaderSlot.release()
        scope.launch {
            withContext(Dispatchers.IO) { vault.deleteBook(book.id, clearReadingData); removeDeviceMembership(book.id) }
            reloadDeviceBooks()
            refreshStorageSummary()
        }
    }

    fun deleteDeviceBooks(books: List<DeviceBook>, clearReadingData: Boolean) {
        ResidentReaderSlot.release()
        if (books.isEmpty()) return
        scope.launch {
            withContext(Dispatchers.IO) {
                for (book in books) {
                    vault.deleteBook(book.id, clearReadingData); removeDeviceMembership(book.id)
                }
            }
            reloadDeviceBooks()
            refreshStorageSummary()
        }
    }

    fun moveDeviceBooksToTrash(books: List<DeviceBook>) {
        ResidentReaderSlot.release()
        if (books.isEmpty()) return
        scope.launch {
            val moved = withContext(Dispatchers.IO) {
                books.count { book ->
                    if (_state.value.isMigrating(book.id) || bookTransfer.isActive(book.id)) {
                        return@count false
                    }
                    try {
                        vault.moveToTrash(book.id, clearReadingData = false, retentionDays = _state.value.trashAutoCleanDays) != null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                }
            }
            reloadDeviceBooks()
            refreshStorageSummary()
            val failed = books.size - moved
            showToast(
                when {
                    failed == 0 -> localizedContext.getString(R.string.moved_to_trash_toast)
                    moved == 0 -> localizedContext.getString(R.string.storage_trash_failed)
                    else -> localizedContext.getString(R.string.storage_trash_partial_fmt, moved, failed)
                },
            )
        }
    }

    private var storageJob: Job? = null
    private var storageRefreshAt = 0L

    fun refreshStorageSummary(force: Boolean = true) {
        if (!force && (storageJob?.isActive == true ||
                (_state.value.storageResolved && storageRefreshAt != 0L && android.os.SystemClock.elapsedRealtime() - storageRefreshAt < 5_000L))) return
        storageJob?.cancel()
        storageJob = scope.launch {
            val account = _state.value.connectedAccount
            val serverBooksById = _state.value.serverBooks.associateBy { it.id }
            val deviceBooks = _state.value.deviceBooks + _state.value.trashedDeviceBooks
            _state.update { it.copy(storageError = null) }
            val (serverEntries, deviceSizes) = try {
                withContext(Dispatchers.IO) {
                    val cached = if (account != null) {
                        remoteStore.listCachedBooks(account).map { entry ->
                            val book = serverBooksById[entry.bookId]
                            CachedServerStorageItem(
                                bookId = entry.bookId,
                                title = book?.title ?: entry.bookId,
                                author = book?.displayAuthor,
                                format = book?.format ?: "epub",
                                bytes = entry.bytes,
                                isExplicitDownload = entry.isExplicitDownload,
                                serverBook = book,
                            )
                        }
                    } else {
                        emptyList()
                    }
                    val sizes = deviceBooks.associate { it.id to vault.bookStorageBytes(it.id) }
                    cached to sizes
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (_state.value.connectedAccount == account && !_state.value.storageResolved) {
                    _state.update { it.copy(storageError = localizedContext.loadFailureMessage(e)) }
                }
                return@launch
            }
            if (_state.value.connectedAccount != account) return@launch
            storageRefreshAt = android.os.SystemClock.elapsedRealtime()
            _state.update {
                it.copy(
                    cachedServerStorage = serverEntries, storageResolved = true, storageError = null,
                    deviceBookStorageBytes = deviceSizes,
                )
            }
        }
    }

    fun clearServerBookCaches(bookIds: List<String>) {
        ResidentReaderSlot.release()
        val account = _state.value.connectedAccount ?: return
        if (bookIds.isEmpty()) return
        scope.launch {
            withContext(Dispatchers.IO) {
                for (bookId in bookIds) {
                    remoteStore.removeDownload(account, bookId)
                }
            }
            if (_state.value.connectedAccount != account) return@launch
            val downloaded = withContext(Dispatchers.IO) { remoteStore.downloadedBookIds(account) }
            if (_state.value.connectedAccount != account) return@launch
            _state.update { it.copy(downloadedBookIds = downloaded) }
            refreshStorageSummary()
        }
    }

    // --- Downloads ---

    fun downloadServerBook(book: ServerBook) {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        if (book.id in _state.value.downloadingBookIds) return
        scope.launch {
            _state.update { it.copy(downloadingBookIds = it.downloadingBookIds + book.id) }
            try {
                remoteStore.downloadFullBook(server, account, book)
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                val downloaded = withContext(Dispatchers.IO) { remoteStore.downloadedBookIds(account) }
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                _state.update {
                    it.copy(
                        downloadedBookIds = downloaded,
                        downloadingBookIds = it.downloadingBookIds - book.id,
                    )
                }
                refreshStorageSummary()
                showToast(localizedContext.getString(R.string.cached_for_offline_fmt, book.title))
            } catch (e: IOException) {
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                _state.update { it.copy(downloadingBookIds = it.downloadingBookIds - book.id) }
                showToast(formatServerError(e as? ServerException ?: ServerException.Transport(e)))
            }
        }
    }

    fun removeServerDownload(book: ServerBook) {
        ResidentReaderSlot.release()
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        scope.launch {
            try {
                remoteStore.removeDownload(account, book.id)
                val downloaded = withContext(Dispatchers.IO) { remoteStore.downloadedBookIds(account) }
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                _state.update { it.copy(downloadedBookIds = downloaded) }
                refreshStorageSummary()
                showToast(localizedContext.getString(R.string.offline_copy_removed))
            } catch (e: IOException) {
                if (activeServer === server && _state.value.connectedAccount == account) {
                    showToast(localizedContext.getString(R.string.error_invalid_response))
                }
            }
        }
    }

    // --- Reader Session Lifecycle ---

    internal fun setReaderWarmupCandidate(book: ServerBook?) {
        readerWarmupCandidate = book
        stopReaderWarmup()
        scheduleReaderWarmup()
    }

    private fun stopReaderWarmup() {
        readerWarmupJob?.cancel()
        readerWarmupJob = null
        activeServer?.invalidateWarmedOpening()
    }

    private fun scheduleReaderWarmup() {
        val book = readerWarmupCandidate ?: return
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        if (!appForegrounded || _state.value.activeReader != null || readerWarmupJob?.isActive == true) return
        readerWarmupJob = scope.launch {
            if (_state.value.detailBookId == null) delay(400L)
            if (activeServer !== server || _state.value.connectedAccount != account ||
                !appForegrounded || _state.value.activeReader != null
            ) return@launch
            try {
                remoteStore.prefetchOpening(server, account, book)
            } catch (_: IOException) {
                // The explicit open retains its own error handling and legacy fallback.
            }
        }
    }

    private fun cancelReaderReads() {
        readerOpeningJob?.cancel()
        readerRulesJob?.cancel()
        readerRevalidation?.cancel()
        readerRevalidation = null
    }

    suspend fun reloadReaderReplacements(
        generation: Long,
        currentCfi: String?,
        currentFraction: Double?,
        rules: List<app.bookdock.android.data.device.ReaderReplacementRule>,
    ) {
        val session = _state.value.activeReader ?: return
        if (session.generation != generation) return
        // An older opening must not overwrite the snapshot returned after the edit.
        readerRulesJob?.cancelAndJoin()
        if (_state.value.activeReader?.generation != generation) return
        val nextSnapshot: String?
        val nextResolver: suspend () -> String = when (val content = session.content) {
            is ReadingContent.Server -> {
                val snapshot = withContext(Dispatchers.IO) {
                    replacementStore.editedServerRules(content, rules, readingRules, readingOrderSync)
                }
                nextSnapshot = snapshot
                suspend { snapshot }
            }
            else -> {
                nextSnapshot = withContext(Dispatchers.IO) {
                    replacementStore.cachedEffectiveRules(content, _state.value.connectedAccount, readingRules, readingOrderSync)
                }
                loadOpeningReplacements(content, generation, offline = session.offlineMode)
            }
        }
        val updatedProgress = if (!currentCfi.isNullOrBlank()) {
            ReadingProgress(
                cfi = currentCfi,
                contentCfi = currentCfi,
                fraction = currentFraction,
                revisionId = session.content.revisionId,
            )
        } else {
            session.resumeProgress
        }
        _state.update { st ->
            val cur = st.activeReader ?: return@update st
            if (cur.generation != generation) return@update st
            st.copy(
                activeReader = cur.copy(
                    resolveReplacementRules = nextResolver,
                    initialReplacementRulesJson = nextSnapshot,
                    pendingReplacementRulesJson = null,
                    initialProgress = updatedProgress,
                    remountKey = cur.remountKey + 1,
                ),
            )
        }
    }

    fun applyPendingReaderReplacements(
        generation: Long,
        rulesJson: String,
        currentCfi: String?,
        currentFraction: Double?,
    ) {
        _state.update { st ->
            val cur = st.activeReader ?: return@update st
            if (cur.generation != generation) return@update st
            val updatedProgress = if (!currentCfi.isNullOrBlank()) {
                ReadingProgress(
                    cfi = currentCfi,
                    contentCfi = currentCfi,
                    fraction = currentFraction,
                    revisionId = cur.content.revisionId,
                )
            } else {
                cur.resumeProgress
            }
            st.copy(
                activeReader = cur.copy(
                    resolveReplacementRules = suspend { rulesJson },
                    initialReplacementRulesJson = rulesJson,
                    pendingReplacementRulesJson = null,
                    initialProgress = updatedProgress,
                    remountKey = cur.remountKey + 1,
                ),
            )
        }
    }

    fun dismissPendingReaderReplacements(generation: Long) {
        _state.update { st ->
            val cur = st.activeReader ?: return@update st
            if (cur.generation != generation || cur.pendingReplacementRulesJson == null) return@update st
            st.copy(activeReader = cur.copy(pendingReplacementRulesJson = null))
        }
    }

    private fun loadOpeningReplacements(
        content: ReadingContent,
        generation: Long,
        offline: Boolean = false,
        prefetchedRulesJson: String? = null,
    ): suspend () -> String {
        val server = activeServer
        val account = _state.value.connectedAccount
        val opening = OpeningReplacementRules(
            onLateRefresh = { updated ->
                _state.update { st ->
                    val cur = st.activeReader ?: return@update st
                    if (cur.generation != generation) return@update st
                    st.copy(activeReader = cur.copy(pendingReplacementRulesJson = updated))
                }
            },
        )
        readerRulesJob = scope.launch {
            replacementStore.open(
                content,
                server,
                account,
                offline,
                opening,
                rulesStore = readingRules,
                orderSync = readingOrderSync,
                prefetchedRulesJson = prefetchedRulesJson,
            )
        }.also { job ->
            job.invokeOnCompletion { opening.publishCached("[]") }
        }
        return opening::freeze
    }

    fun openSampleBook() {
        ReaderWebViewWarmup.release()
        ResidentReaderSlot.release()
        stopReaderWarmup()
        cancelReaderReads()
        val gen = sessionGenerationCounter.incrementAndGet()
        val savedCfi = prefs.loadSampleLocation()
        releaseTemporaryReaderFile()
        _state.update {
            it.copy(
                activeReader = ActiveReaderSession(
                    generation = gen,
                    title = localizedContext.getString(R.string.sample_book),
                    author = null,
                    format = "epub",
                    paletteSeed = "sample-v1",
                    customPaletteId = null,
                    coverItem = null,
                    content = ReadingContent.BundledSample,
                    source = PublicationSource.BundledSample,
                    initialProgress = savedCfi?.let { cfi -> ReadingProgress(cfi = cfi, contentCfi = cfi) },
                )
            )
        }
    }

    fun openBook(item: LibraryBookItem, overrideCfi: String? = null, expectedRevisionId: String? = null) {
        if (item is LibraryBookItem.Device && expectedRevisionId != null && item.book.contentRevision != expectedRevisionId) {
            showToast(localizedContext.getString(R.string.notes_jump_unavailable))
            return
        }
        val overrideProgress = overrideCfi?.let { c -> ReadingProgress(cfi = c, contentCfi = c) }
        val book = (item as? LibraryBookItem.Server)?.book
        if (book == null || book.id != readerWarmupCandidate?.id ||
            book.revisionId != readerWarmupCandidate?.revisionId
        ) stopReaderWarmup()
        cancelReaderReads()
        ReaderWebViewWarmup.release()
        if (overrideCfi != null) ResidentReaderSlot.release()
        val gen = sessionGenerationCounter.incrementAndGet()
        when (item) {
            is LibraryBookItem.Device -> {
                if (_state.value.isMigrating(item.book.id) || bookTransfer.isActive(item.book.id)) {
                    showToast(localizedContext.getString(R.string.upload_book_busy))
                    return
                }
                val file = vault.epubFile(item.book)
                if (!file.exists() || file.length() <= 0L) {
                    showToast(localizedContext.getString(R.string.import_error_open))
                    return
                }
                val content = ReadingContent.Device(
                    bookId = item.book.id,
                    revisionId = item.book.contentRevision,
                    format = item.book.format,
                )
                val progress = overrideProgress?.copy(revisionId = item.book.contentRevision) ?: vault.getProgress(item.book.id, item.book.contentRevision)
                val initialReplacementsJson = replacementStore.cachedEffectiveRules(content, _state.value.connectedAccount, readingRules, readingOrderSync)
                val replacements = loadOpeningReplacements(content, gen)
                releaseTemporaryReaderFile()
                _state.update {
                    it.copy(
                        activeReader = ActiveReaderSession(
                            generation = gen,
                            title = item.title,
                            author = item.displayAuthor,
                            format = item.format,
                            paletteSeed = item.paletteSeed,
                            customPaletteId = item.customPaletteId,
                            coverItem = item,
                            content = content,
                            source = PublicationSource.LocalFile(
                                file = file,
                                format = item.book.format,
                                revisionId = item.book.contentRevision,
                            ),
                            initialProgress = progress,
                            resolveReplacementRules = replacements,
                            initialReplacementRulesJson = initialReplacementsJson,
                        )
                    )
                }
            }
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return
                val account = _state.value.connectedAccount ?: return
                releaseTemporaryReaderFile()
                val placeholderContent = ReadingContent.Server(
                    account = account,
                    bookId = item.book.id,
                    versionId = item.book.versionId,
                    revisionId = item.book.revisionId ?: "",
                    kind = item.book.kind,
                    format = item.book.format,
                )
                _state.update {
                    it.copy(
                        activeReader = ActiveReaderSession(
                            generation = gen,
                            title = item.title,
                            author = item.displayAuthor,
                            format = item.format,
                            paletteSeed = item.paletteSeed,
                            customPaletteId = item.customPaletteId,
                            coverItem = item,
                            content = placeholderContent,
                            source = null,
                            initialProgress = if (overrideCfi == null) remoteStore.getLocalSnapshotProgress(account, item.book.id) else null,
                            opening = true,
                        )
                    )
                }
                readerOpeningJob = scope.launch {
                    try {
                        val opened = remoteStore.open(server, account, item.book)
                        val temporaryFile = (opened as? OpenedServerPublication.LocalFile)?.takeIf { it.temporary }?.file
                        if (_state.value.activeReader?.generation != gen || activeServer !== server) {
                            if (temporaryFile != null) {
                                withContext(Dispatchers.IO) { remoteStore.releaseTemporaryPublication(temporaryFile) }
                            }
                            return@launch
                        }
                        temporaryReaderFile = temporaryFile
                        if (expectedRevisionId != null && opened.revisionId != expectedRevisionId) {
                            releaseTemporaryReaderFile()
                            _state.update { it.copy(activeReader = null) }
                            showToast(localizedContext.getString(R.string.notes_jump_unavailable))
                            return@launch
                        }
                        val resolvedContent = ReadingContent.Server(
                            account = account,
                            bookId = opened.book.id,
                            versionId = opened.book.versionId,
                            revisionId = opened.revisionId,
                            kind = opened.book.kind,
                            format = opened.book.format,
                        )
                        val pubSource = when (opened) {
                            is OpenedServerPublication.LocalFile -> PublicationSource.LocalFile(
                                file = opened.file,
                                format = opened.book.format,
                                revisionId = opened.revisionId,
                            )
                            is OpenedServerPublication.ManifestStream -> PublicationSource.ManifestStream(
                                server = server,
                                account = account,
                                bookId = opened.book.id,
                                format = opened.book.format,
                                revisionId = opened.revisionId,
                                manifestJson = opened.manifestJson,
                            )
                        }
                        val initialReplacementsJson = withContext(Dispatchers.IO) {
                            replacementStore.cachedEffectiveRules(
                                resolvedContent,
                                account,
                                readingRules,
                                readingOrderSync,
                                prefetchedRulesJson = opened.replacementsJson,
                            )
                        }
                        val replacements = loadOpeningReplacements(
                            resolvedContent,
                            gen,
                            opened.offlineMode,
                            prefetchedRulesJson = opened.replacementsJson,
                        )
                        _state.update { st ->
                            if (st.activeReader?.generation != gen) st
                            else st.copy(
                                activeReader = st.activeReader.copy(
                                    title = opened.book.title.ifBlank { item.title },
                                    content = resolvedContent,
                                    source = pubSource,
                                    initialProgress = overrideProgress?.copy(revisionId = resolvedContent.revisionId) ?: opened.progress,
                                    resolveReplacementRules = replacements,
                                    initialReplacementRulesJson = initialReplacementsJson,
                                    pendingReplacementRulesJson = null,
                                    offlineMode = opened.offlineMode,
                                    opening = false,
                                    openError = null,
                                    displayedProgressVersion = opened.progress?.updatedAtMs,
                                    ready = false,
                                    needsBackgroundRevalidate = opened.needsBackgroundRevalidate,
                                )
                            )
                        }
                    } catch (e: IOException) {
                        if (_state.value.activeReader?.generation != gen) return@launch
                        ResidentReaderSlot.release()
                        _state.update { st ->
                            if (st.activeReader?.generation != gen) st
                            else st.copy(
                                activeReader = st.activeReader.copy(
                                    opening = false,
                                    openError = formatServerError(e as? ServerException ?: ServerException.Transport(e)),
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    fun retryOpenReader() {
        val current = _state.value.activeReader ?: return
        val item = current.coverItem
        if (item != null) {
            openBook(item)
        } else if (current.content is ReadingContent.BundledSample) {
            openSampleBook()
        }
    }

    fun closeReader() {
        val closing = _state.value.activeReader ?: return
        invalidateArchiveReads()
        val server = activeServer
        val account = _state.value.connectedAccount
        val serverSave = lastServerProgressSaveJob
        pauseAndFlushReadingTimer()
        _state.update { it.copy(activeReader = null) }
        cancelReaderReads()
        stopReaderWarmup()
        releaseTemporaryReaderFile()

        if (closing.content is ReadingContent.Server) {
            debouncedFlushJob?.cancel()
            // Reading can grow the automatic cache without changing download membership.
            refreshStorageSummary()
        }
        scope.launch {
            if (closing.content is ReadingContent.Device) {
                lastDeviceProgressSaveJob?.join()
                reloadDeviceBooks()
            }
            scheduleWidgetSnapshotSync(immediate = true)
            if (server != null && account != null) {
                if (closing.content is ReadingContent.Server) {
                    serverSave?.join()
                    runCatching { flushPendingWrites(server, account) }
                }
                refreshVisibleLibrary(server, account, allowRecent = true)
            }
            if (server === activeServer && account == _state.value.connectedAccount &&
                rootTab == RootTab.ARCHIVE && archiveRefreshJob?.isActive != true) refreshArchiveHome()
        }
    }

    private fun isLibraryVisible(state: AppUiState): Boolean =
        appForegrounded && rootTab == RootTab.LIBRARY && state.activeReader == null

    private suspend fun refreshVisibleLibrary(
        server: BookDockServer,
        account: ServerAccount,
        allowRecent: Boolean = false,
    ): Boolean = visibleCatalogRefresh.withLock {
        val state = _state.value
        if (!isLibraryVisible(state) || activeServer !== server || state.connectedAccount != account ||
            state.loadingCatalog
        ) return@withLock false
        if (state.viewingTrash) {
            // The trash has a separate listing and is never part of catalog deduplication.
            return@withLock refreshVisibleTrash(server, account)
        }
        val activeLib = state.activeLibrary
        if (activeLib == null && state.sourceFilter == LibrarySourceFilter.DEVICE) return@withLock false
        val targetLibId = activeLib?.id ?: state.personalLibrary?.id
        val generation = catalogRequestGeneration
        val filters = state.visibleCatalogFilters()
        val key = VisibleCatalogScope(server, targetLibId, filters, catalogReadingChanges)
        val recent = recentVisibleRefresh
        if (allowRecent && recent?.first == key &&
            android.os.SystemClock.elapsedRealtime() - recent.second < VISIBLE_REFRESH_COALESCE_MS
        ) return@withLock false

        fun isCurrentSession(): Boolean = activeServer === server && _state.value.connectedAccount == account
        fun isCurrent(): Boolean {
            val current = _state.value
            return isCurrentSession() && isLibraryVisible(current) && !current.viewingTrash &&
                current.activeLibrary?.id == activeLib?.id && catalogRequestGeneration == generation
        }
        try {
            val fetchedBooks = when {
                activeLib != null -> catalogSync.refreshSharedLibrary(server, account, activeLib.id, ::isCurrentSession)
                targetLibId != null -> catalogSync.refreshPersonalLibrary(server, account, targetLibId, ::isCurrentSession)
                else -> server.listPersonalBooks(showHidden = state.showsHiddenBooks).first
            }
            if (!isCurrent()) return@withLock false
            val (fetchedVisibility, cachedVisibility) = targetLibId?.let {
                catalogSync.refreshVisibility(server, account, it, activeLib == null, ::isCurrent)
            } ?: (null to null)
            if (!isCurrent()) return@withLock false
            _state.update {
                it.copy(
                    serverBooks = fetchedBooks,
                    hasCatalogSnapshot = true,
                    catalogVisibility = fetchedVisibility,
                    cachedCatalogVisibility = cachedVisibility,
                    visibilityLoadedLibraryId = targetLibId,
                    catalogInitialized = true,
                    libraryLoadError = null,
                )
            }
            if (filters == _state.value.visibleCatalogFilters() && key.readingChanges == catalogReadingChanges) {
                recentVisibleRefresh = key to android.os.SystemClock.elapsedRealtime()
            }
            refreshLibrarySearch()
            false
        } catch (error: ServerException) {
            if (isCurrent() && error.isPermissionOrMissing) {
                targetLibId?.let { catalogSync.discardLibrary(account, it, ::isCurrentSession) }
                recentVisibleRefresh = null
                _state.update {
                    it.withoutDirectory().copy(
                        serverBooks = emptyList(),
                        hasCatalogSnapshot = false,
                        serverSearchBooks = null,
                        catalogVisibility = null,
                        cachedCatalogVisibility = null,
                        visibilityLoadedLibraryId = null,
                        libraryLoadError = formatServerError(error),
                    )
                }
            }
            isCurrent() && (error is ServerException.Transport ||
                (error is ServerException.Api && error.httpStatus in 500..599))
        } catch (_: IOException) {
            false
        }
    }

    private suspend fun refreshVisibleTrash(server: BookDockServer, account: ServerAccount): Boolean {
        if (_state.value.loadingTrash) return false
        fun isCurrent(): Boolean = activeServer === server && _state.value.connectedAccount == account &&
            isLibraryVisible(_state.value) && _state.value.viewingTrash
        return try {
            val books = server.listTrashBooks()
            if (isCurrent() && !_state.value.loadingTrash) _state.update { it.copy(trashedServerBooks = books, trashResolved = true, trashError = null) }
            false
        } catch (error: ServerException) {
            if (isCurrent() && (error.deniesAccess || error.isPermissionOrMissing)) {
                _state.update { it.copy(trashedServerBooks = emptyList(), trashResolved = false, trashError = localizedContext.loadFailureMessage(error)) }
            }
            isCurrent() && (error is ServerException.Transport ||
                (error is ServerException.Api && error.httpStatus in 500..599))
        }
    }

    private fun releaseTemporaryReaderFile() {
        val file = temporaryReaderFile ?: return
        temporaryReaderFile = null
        scope.launch(Dispatchers.IO) { remoteStore.releaseTemporaryPublication(file) }
    }

    fun onReaderRelocate(
        generation: Long,
        cfi: String,
        fraction: Double?,
        chapter: String,
        chapterHref: String,
        activity: String,
    ) {
        val session = _state.value.activeReader ?: return
        if (session.generation != generation || cfi.isBlank()) return
        if (appForegrounded && _state.value.automaticReadingTimer && fraction != null && fraction.isFinite()) {
            if (timerBody.visible(generation)) {
                observeReaderTimerActivity(session.content, cfi, fraction, activity)
            } else if (activity == "jump") {
                timerBody.deferPanelJump(generation, cfi, fraction)
            }
        }

        val progress = ReadingProgress(
            cfi = cfi,
            contentCfi = cfi,
            fraction = fraction,
            percent = fraction?.times(100.0)?.coerceIn(0.0, 100.0),
            chapter = chapter.takeIf { it.isNotBlank() },
            chapterHref = chapterHref.takeIf { it.isNotBlank() },
            updatedAtMs = System.currentTimeMillis(),
            revisionId = session.content.revisionId,
        )
        session.viewport.progress = progress
        // A rendered position can seed another WebView even when it must not be persisted.
        if (activity == "initial" || activity == "sync" || activity == "passive") return

        when (val content = session.content) {
            ReadingContent.BundledSample -> {
                prefs.saveSampleLocation(cfi)
            }
            is ReadingContent.Device -> {
                val previousJob = lastDeviceProgressSaveJob
                lastDeviceProgressSaveJob = scope.launch(Dispatchers.IO) {
                    previousJob?.join()
                    vault.saveProgress(content.bookId, content.revisionId, progress)
                    reloadDeviceBooks()
                    scheduleWidgetSnapshotSync()
                }
            }
            is ReadingContent.Server -> {
                val expectedBase = session.displayedProgressVersion
                val server = activeServer
                val previousSave = lastServerProgressSaveJob
                lastServerProgressSaveJob = scope.launch {
                    previousSave?.join()
                    remoteStore.enqueueProgress(
                        account = content.account,
                        bookId = content.bookId,
                        revisionId = content.revisionId,
                        cfi = cfi,
                        contentCfi = cfi,
                        fraction = fraction,
                        chapter = chapter.takeIf { it.isNotBlank() },
                        chapterHref = chapterHref.takeIf { it.isNotBlank() },
                        expectedUpdatedAtMs = expectedBase,
                    )
                    if (activeServer === server && _state.value.connectedAccount == content.account) {
                        catalogReadingChanges++
                        server?.invalidateWarmedOpening(content.bookId)
                        _state.update {
                            it.copy(
                                syncStatus = remoteStore.getSyncStatus(content.account),
                                localServerProgress = remoteStore.localCatalogProgress(content.account),
                            )
                        }
                        scheduleWidgetSnapshotSync()
                        if (appForegrounded && _state.value.activeReader?.generation == generation) {
                            scheduleDebouncedFlush()
                        }
                    }
                }
            }
        }
    }

    fun onRenderProcessGone(generation: Long) {
        val session = _state.value.activeReader ?: return
        if (session.generation != generation) return
        val now = System.currentTimeMillis()
        if (now - lastRenderProcessCrashMs < 30_000L) {
            _state.update { st ->
                if (st.activeReader?.generation != generation) st
                else st.copy(
                    activeReader = st.activeReader.copy(
                        openError = localizedContext.getString(R.string.reader_process_terminated),
                    )
                )
            }
            return
        }
        lastRenderProcessCrashMs = now
        _state.update { st ->
            if (st.activeReader?.generation != generation) st
            else st.copy(
                activeReader = st.activeReader.copy(remountKey = st.activeReader.remountKey + 1)
            )
        }
    }

    fun onReaderReady(generation: Long) {
        var shouldRevalidate = false
        var serverContent: ReadingContent.Server? = null
        _state.update { st ->
            val reader = st.activeReader ?: return@update st
            if (reader.generation != generation) return@update st
            shouldRevalidate = reader.needsBackgroundRevalidate && appForegrounded
            serverContent = reader.content as? ReadingContent.Server
            st.copy(
                activeReader = reader.copy(
                    ready = true,
                    needsBackgroundRevalidate = false,
                )
            )
        }
        if (shouldRevalidate) {
            val content = serverContent ?: return
            val server = activeServer ?: return
            val account = _state.value.connectedAccount ?: return
            if (content.account != account || activeServer !== server) return
            scope.launch { refreshOpenServerReader(server, account, content, generation) }
        }
    }

    fun consumePendingRemoteSync(generation: Long, updatedAtMs: Long?) {
        _state.update { st ->
            if (st.activeReader?.generation != generation ||
                st.activeReader.pendingRemoteSync?.progress?.updatedAtMs != updatedAtMs
            ) st
            else st.copy(
                activeReader = st.activeReader.copy(
                    pendingRemoteSync = null,
                    displayedProgressVersion = updatedAtMs ?: st.activeReader.displayedProgressVersion,
                )
            )
        }
    }

    internal fun onRootTabChanged(tab: RootTab) {
        if (rootTab == tab) return
        rootTab = tab
        visibleRefreshJob?.cancel()
        if (tab == RootTab.LIBRARY && appForegrounded) {
            val server = activeServer ?: return
            val account = _state.value.connectedAccount ?: return
            // Tab switches reuse the same 5s per-scope coalesce as reader-close refreshes;
            // user-initiated refreshes (pull-to-refresh, re-tap) stay unthrottled.
            visibleRefreshJob = scope.launch { refreshVisibleLibrary(server, account, allowRecent = true) }
        } else if (tab == RootTab.ARCHIVE && archiveRefreshJob?.isActive != true) {
            val elapsed = android.os.SystemClock.elapsedRealtime() - lastArchiveHomeRefreshMs
            if (lastArchiveHomeRefreshMs == 0L || elapsed >= VISIBLE_REFRESH_COALESCE_MS) {
                refreshArchiveHome()
            }
        }
    }

    fun setReaderTimerBodyVisible(generation: Long, visible: Boolean, panelOpen: Boolean) {
        val reader = _state.value.activeReader ?: return
        if (reader.generation != generation) return
        val jump = timerBody.update(generation, visible, panelOpen)
        if (!visible && readingTimer.isRunning) pauseAndFlushReadingTimer()
        if (jump != null && canRunAutomaticTimer()) {
            observeReaderTimerActivity(reader.content, jump.first, jump.second, "jump")
        }
    }

    private fun canRunAutomaticTimer(): Boolean =
        activeManualTimerId == null && _state.value.automaticReadingTimer && appForegrounded &&
            _state.value.activeReader?.let { timerBody.visible(it.generation) } == true

    fun setActiveManualTimer(id: String?) {
        if (activeManualTimerId == id) return
        activeManualTimerId = id
        if (id != null) {
            timerBody.discardJump()
            val settleKey = _state.value.activeReader?.content?.bookKey ?: readingTimerContent?.bookKey
            parkCurrentTimerDraft(android.os.SystemClock.elapsedRealtime() / 1000.0)
            if (settleKey != null) {
                scope.launch {
                    timerSettlement.withLock { runTimerTick(forceSettleKeys = setOf(settleKey)) }
                }
            }
            ensureTimerLoop()
        } else {
            releaseManualTimerClaim()
        }
    }

    fun renewManualTimerClaim(content: ReadingContent, activityAt: Long, explicit: Boolean, onDenied: () -> Unit) {
        val serverContent = content as? ReadingContent.Server ?: return
        val server = activeServer ?: return
        val account = serverContent.account
        if (server.account != account || _state.value.connectedAccount != account) return
        if (manualTimerClaim == null) {
            val deviceId = prefs.timerDeviceId
            var takeOver = explicit
            manualTimerClaim = app.bookdock.android.reader.AutomaticTimerClaim(
                scope = scope,
                claim = {
                    val requested = takeOver
                    takeOver = false
                    server.claimReadingTimer(account.userId, deviceId, it, manual = true, explicit = requested)
                },
                release = { server.releaseReadingTimer(account.userId, deviceId, it) },
                onDenied = onDenied,
            )
            manualTimerClaim?.update(activityAt, activity = true)
        } else {
            manualTimerClaim?.update(activityAt, activity = false)
        }
    }

    fun releaseManualTimerClaim() {
        manualTimerClaim?.stop()
        manualTimerClaim = null
    }

    suspend fun commitManualReadingTime(
        content: ReadingContent,
        candidate: app.bookdock.android.model.ReadingSession,
        original: app.bookdock.android.model.ReadingSession,
    ): Result<Unit> {
        val unchanged = app.bookdock.android.reader.ManualReadingTimerState.isUnchangedFrom(candidate, original)
        return try {
            when (content) {
                is ReadingContent.Device -> withContext(Dispatchers.IO) {
                    val toSave = if (unchanged) {
                        original
                    } else {
                        val input = app.bookdock.android.model.ArchiveTimeInput(
                            date = candidate.date,
                            durationSeconds = candidate.durationSeconds,
                            startedAt = candidate.startedAt,
                            timezone = candidate.timezone,
                            startFraction = candidate.startFraction,
                            endFraction = candidate.endFraction,
                        )
                        require(input.validate())
                        input.toSession(
                            id = original.id,
                            bookId = content.bookId,
                            revisionId = content.revisionId,
                            source = "retroactive",
                        )
                    }
                    vault.saveReadingSessionWithOverlapCheck(session = toSave)
                }
                is ReadingContent.Server -> {
                    val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
                    val account = content.account
                    if (server.account != account || _state.value.connectedAccount != account) {
                        return Result.failure(ServerException.Api(401, "UNAUTHORIZED", null))
                    }
                    if (unchanged) {
                        try {
                            server.addReadingSession(
                                session = original,
                                expectedUserId = account.userId,
                                deviceId = prefs.timerDeviceId,
                            )
                        } catch (e: ServerException.Transport) {
                            val item = app.bookdock.android.reader.PendingServerReadingSession(
                                expectedUserId = account.userId,
                                session = original,
                                scopeKey = account.scopeKey,
                            )
                            timerUploads.withLock {
                                val pending = app.bookdock.android.reader.decodePendingServerSessions(
                                    prefs.loadPendingSessionUploadsJson(),
                                )
                                if (pending.none { it.identity == item.identity }) {
                                    pending.add(item)
                                    prefs.savePendingSessionUploadsJson(
                                        app.bookdock.android.reader.encodePendingServerSessions(pending),
                                    )
                                }
                            }
                            ensureTimerLoop()
                        }
                    } else {
                        val input = app.bookdock.android.model.ArchiveTimeInput(
                            date = candidate.date,
                            durationSeconds = candidate.durationSeconds,
                            startedAt = candidate.startedAt,
                            timezone = candidate.timezone,
                            startFraction = candidate.startFraction,
                            endFraction = candidate.endFraction,
                        )
                        require(input.validate())
                        val editedSession = input.toSession(
                            id = original.id,
                            bookId = content.bookId,
                            revisionId = content.revisionId,
                            source = "retroactive",
                        )
                        server.addReadingSession(
                            session = editedSession,
                            expectedUserId = account.userId,
                            deviceId = prefs.timerDeviceId,
                        )
                    }
                }
                is ReadingContent.BundledSample -> return Result.success(Unit)
            }
            invalidateArchiveReads()
            if (rootTab == RootTab.ARCHIVE) refreshArchiveHome(allowDisk = false)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun renewTimerClaim(now: Long, activity: Boolean) {
        val content = readingTimerContent as? ReadingContent.Server ?: return
        if (!readingTimer.isRunning) return
        val server = activeServer ?: return
        val account = content.account
        if (server.account != account || _state.value.connectedAccount != account) return
        if (timerClaim == null && activity) {
            val deviceId = prefs.timerDeviceId
            timerClaim = app.bookdock.android.reader.AutomaticTimerClaim(
                scope,
                claim = { server.claimReadingTimer(account.userId, deviceId, it) },
                release = { server.releaseReadingTimer(account.userId, deviceId, it) },
                onDenied = { pauseAndFlushReadingTimer() },
            )
        }
        timerClaim?.update(now, activity)
    }

    private fun releaseTimerClaim() {
        timerClaim?.stop()
        timerClaim = null
    }

    private fun timerBookId(content: ReadingContent): String? = when (content) {
        is ReadingContent.Device -> content.bookId
        is ReadingContent.Server -> content.bookId
        is ReadingContent.BundledSample -> null
    }

    private fun storedTimerEntryFor(
        content: ReadingContent,
        draft: app.bookdock.android.reader.AutomaticReadingDraft,
    ): app.bookdock.android.reader.StoredTimerDraft = app.bookdock.android.reader.StoredTimerDraft(
        key = content.bookKey,
        isDevice = content is ReadingContent.Device,
        expectedUserId = (content as? ReadingContent.Server)?.account?.userId,
        expiresAt = draft.expiresAt,
        draft = draft,
    )

    private fun loadStoredTimerDrafts(): MutableMap<String, app.bookdock.android.reader.StoredTimerDraft> =
        app.bookdock.android.reader.decodeStoredTimerDrafts(prefs.loadTimerDraftsJson())

    private fun saveStoredTimerDrafts(stored: Map<String, app.bookdock.android.reader.StoredTimerDraft>) {
        prefs.saveTimerDraftsJson(
            if (stored.isEmpty()) null else app.bookdock.android.reader.encodeStoredTimerDrafts(stored.values),
        )
    }

    private fun checkpointActiveTimerDraft(uptimeSec: Double = android.os.SystemClock.elapsedRealtime() / 1000.0) {
        val content = readingTimerContent ?: return
        val snapshot = readingTimer.snapshot(uptimeSec) ?: return
        val stored = loadStoredTimerDrafts()
        storedTimerEntryFor(content, snapshot).let { stored[it.storageKey] = it }
        saveStoredTimerDrafts(stored)
    }

    private fun parkCurrentTimerDraft(uptimeSec: Double) {
        releaseTimerClaim()
        readingTimer.pause(uptimeSec)
        val content = readingTimerContent
        val draft = readingTimer.draft
        if (content != null && draft != null) {
            val stored = loadStoredTimerDrafts()
            storedTimerEntryFor(content, draft).let { stored[it.storageKey] = it }
            saveStoredTimerDrafts(stored)
        }
    }

    private fun observeReaderTimerActivity(
        content: ReadingContent,
        cfi: String?,
        fraction: Double?,
        reason: String,
    ) {
        val bookId = timerBookId(content) ?: return
        val activity = when (reason) {
            "initial" -> app.bookdock.android.reader.AutomaticReadingTimer.Activity.INITIAL
            "jump" -> app.bookdock.android.reader.AutomaticReadingTimer.Activity.JUMP
            "passive" -> app.bookdock.android.reader.AutomaticReadingTimer.Activity.PASSIVE
            "sync" -> app.bookdock.android.reader.AutomaticReadingTimer.Activity.SYNC
            else -> app.bookdock.android.reader.AutomaticReadingTimer.Activity.CONTINUOUS
        }
        val nowMs = System.currentTimeMillis()
        val uptimeSec = android.os.SystemClock.elapsedRealtime() / 1000.0
        if (activity == app.bookdock.android.reader.AutomaticReadingTimer.Activity.PASSIVE ||
            activity == app.bookdock.android.reader.AutomaticReadingTimer.Activity.SYNC
        ) {
            if (readingTimerContent?.bookKey == content.bookKey) {
                readingTimer.observe(bookId, cfi, fraction, activity, content.revisionId, nowMs, uptimeSec)
            }
            return
        }
        if (readingTimerContent?.bookKey != content.bookKey || readingTimerContent?.revisionId != content.revisionId) {
            parkCurrentTimerDraft(uptimeSec)
            readingTimer.loadDraft(null)
            readingTimerContent = content
            val candidate = loadStoredTimerDrafts().values.lastOrNull { it.key == content.bookKey }
            if (candidate != null && candidate.draft.revisionId == content.revisionId &&
                candidate.expiresAt > nowMs && !candidate.atLimit
            ) readingTimer.loadDraft(candidate.draft)
        }
        if (readingTimer.pauseIfIdle(uptimeSec)) parkCurrentTimerDraft(uptimeSec)
        if (!readingTimer.isRunning && (readingTimer.draft?.expiresAt ?: Long.MAX_VALUE) <= nowMs) {
            parkCurrentTimerDraft(uptimeSec)
            readingTimer.loadDraft(null)
        }
        readingTimer.observe(
            bookId = bookId,
            cfi = cfi,
            fraction = fraction,
            activity = activity,
            revisionId = content.revisionId,
            nowMs = nowMs,
            uptimeSec = uptimeSec,
        )
        renewTimerClaim(nowMs, activity = true)
        checkpointActiveTimerDraft(uptimeSec)
        ensureTimerLoop()
    }

    /** Pauses and checkpoints without dropping drafts below 60s; they settle on grace expiry. */
    fun pauseAndFlushReadingTimer() {
        parkCurrentTimerDraft(android.os.SystemClock.elapsedRealtime() / 1000.0)
        ensureTimerLoop()
    }

    private fun ensureTimerLoop() {
        if (timerLoopJob?.isActive == true) return
        timerLoopJob = scope.launch {
            kotlinx.coroutines.yield()
            while (true) {
                timerSettlement.withLock { runTimerTick() }
                if (!hasPendingTimerLoopWork()) break
                delay(5_000L)
            }
        }
    }

    private fun hasPendingTimerLoopWork(): Boolean {
        if (readingTimer.isRunning) return true
        if (prefs.manualDrafts().any { it.expiresAt != null }) return true
        if (loadStoredTimerDrafts().isNotEmpty()) return true
        return app.bookdock.android.reader.decodePendingServerSessions(
            prefs.loadPendingSessionUploadsJson(),
        ).any { item -> _state.value.connectedAccount?.let(item::belongsTo) == true }
    }

    private suspend fun runTimerTick(forceSettleKeys: Set<String> = emptySet()) {
        val nowMs = System.currentTimeMillis()
        val uptimeSec = android.os.SystemClock.elapsedRealtime() / 1000.0
        if (readingTimer.isRunning && (!canRunAutomaticTimer() || readingTimer.pauseIfIdle(uptimeSec))) {
            parkCurrentTimerDraft(uptimeSec)
        }

        renewTimerClaim(nowMs, activity = false)
        checkpointActiveTimerDraft(uptimeSec)
        val storedDrafts = loadStoredTimerDrafts()
        val expired = storedDrafts.values.filter { entry ->
            if (entry.expiresAt <= nowMs || entry.atLimit || entry.key in forceSettleKeys) {
                return@filter true
            }
            if (entry.isDevice) {
                val bookId = entry.key.removePrefix("reader.device.")
                val currentRev = withContext(Dispatchers.IO) {
                    vault.getBook(bookId, includeTrashed = true)?.contentRevision
                }
                currentRev != null && entry.draft.revisionId != currentRev
            } else {
                false
            }
        }
        var savedDeviceSession = false
        for (draft in prefs.manualDrafts()) {
            val reader = _state.value.activeReader?.content
            val sameBook = reader?.bookKey == draft.key
            val revisionChanged = sameBook && reader?.revisionId != draft.timer.revisionId
            if (!revisionChanged && !draft.shouldSettle(nowMs, activeManualTimerId)) continue
            val session = draft.timer.finish(0L, draft.end)
            if (session != null) {
                try {
                    persistTimedSession(session, draft.userId, draft.scopeKey)
                    if (draft.userId == null) savedDeviceSession = true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
            }
            prefs.removeManualDraft(draft.timer.id)
        }
        for (entry in expired) {
            // A server clear may finish while another book is being saved to SQLite.
            if (!entry.isDevice && entry.storageKey !in loadStoredTimerDrafts()) continue
            val settled = entry.draft.settled
            if (readingTimerContent?.bookKey == entry.key && readingTimer.draft?.session?.id == entry.draft.session.id) {
                releaseTimerClaim()
                readingTimer.loadDraft(null)
            }
            if (settled != null) {
                try {
                    if (!entry.isDevice && (entry.expectedUserId == null || entry.scopeKey == null)) continue
                    persistTimedSession(settled, entry.expectedUserId, entry.scopeKey)
                    if (entry.isDevice) savedDeviceSession = true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
            }
            // A checkpoint for a different session may have arrived during the SQLite write.
            val latest = loadStoredTimerDrafts()
            latest.remove(entry.storageKey)
            saveStoredTimerDrafts(latest)
        }
        if (savedDeviceSession && rootTab == RootTab.ARCHIVE) refreshArchive()
        if (timerUploadJob?.isActive != true) {
            timerUploadJob = scope.launch { timerUploads.withLock { flushPendingServerSessionUploads() } }
        }
    }

    private suspend fun persistTimedSession(
        session: app.bookdock.android.model.ReadingSession, userId: String?, scopeKey: String?,
    ) {
        if (userId == null && scopeKey == null) {
            withContext(Dispatchers.IO) { vault.saveReadingSession(session) }
            return
        }
        val item = app.bookdock.android.reader.PendingServerReadingSession(
            requireNotNull(userId), session, requireNotNull(scopeKey),
        )
        val pending = app.bookdock.android.reader.decodePendingServerSessions(prefs.loadPendingSessionUploadsJson())
        if (pending.none { it.identity == item.identity }) {
            pending.add(item)
            prefs.savePendingSessionUploadsJson(app.bookdock.android.reader.encodePendingServerSessions(pending))
        }
    }

    private suspend fun flushPendingServerSessionUploads(bookId: String? = null) {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        if (System.currentTimeMillis() < nextUploadRetryAtMs) return
        val pending = app.bookdock.android.reader.decodePendingServerSessions(
            prefs.loadPendingSessionUploadsJson(),
        )
        val now = System.currentTimeMillis()
        val matching = pending.filter {
            it.belongsTo(account) && (bookId == null || it.session.bookId == bookId) &&
                (deferredUploads[it.identity] ?: 0L) <= now
        }.take(20)
        if (matching.isEmpty()) return
        for ((index, item) in matching.withIndex()) {
            if (activeServer !== server || _state.value.connectedAccount != account) return
            val result = runCatching {
                if (index == 0) server.requireReadingSync(minVersion = 2)
                if (activeServer !== server || _state.value.connectedAccount != account) return
                server.addReadingSession(item.session, expectedUserId = account.userId, deviceId = prefs.timerDeviceId)
            }
            if (result.isSuccess) {
                val current = app.bookdock.android.reader.decodePendingServerSessions(
                    prefs.loadPendingSessionUploadsJson(),
                )
                deferredUploads.remove(item.identity)
                current.removeAll { it.identity == item.identity }
                prefs.savePendingSessionUploadsJson(
                    if (current.isEmpty()) null else app.bookdock.android.reader.encodePendingServerSessions(current),
                )
                if (rootTab == RootTab.ARCHIVE && archiveRefreshJob?.isActive != true) refreshArchive()
            } else {
                val failure = result.exceptionOrNull()
                if (failure is CancellationException) throw failure
                if (failure is ServerException.Api && failure.httpStatus in setOf(400, 403, 404, 409, 410, 422)) {
                    deferredUploads[item.identity] = System.currentTimeMillis() + 120_000L
                    continue
                }
                nextUploadRetryAtMs = System.currentTimeMillis() + uploadRetryBackoffMs
                uploadRetryBackoffMs = (uploadRetryBackoffMs * 2).coerceAtMost(120_000L)
                return
            }
        }
        nextUploadRetryAtMs = 0L
        uploadRetryBackoffMs = 10_000L
    }

    fun setArchiveStatsRange(range: app.bookdock.android.model.ArchiveStatsRange) {
        if (_state.value.archiveStatsRange == range && _state.value.archivePeriodOffset == 0) return
        prefs.saveArchiveStatsRange(range)
        archiveDayJob?.cancel()
        _state.update {
            it.copy(
                archiveStatsRange = range,
                archivePeriodOffset = 0,
                archiveSelectedDay = null,
                archiveDaySnapshot = null,
                archiveDayLoading = false,
            )
        }
        loadArchiveStats()
    }

    fun setArchivePeriodOffset(offset: Int) {
        val clamped = offset.coerceAtMost(0)
        if (_state.value.archivePeriodOffset == clamped) return
        archiveDayJob?.cancel()
        _state.update {
            it.copy(
                archivePeriodOffset = clamped,
                archiveSelectedDay = null,
                archiveDaySnapshot = null,
                archiveDayLoading = false,
            )
        }
        loadArchiveStats()
    }

    fun setArchiveSummaryCards(
        order: List<app.bookdock.android.model.ArchiveSummaryCard>,
        enabled: Set<app.bookdock.android.model.ArchiveSummaryCard>,
    ) {
        val normalizedOrder = (order + app.bookdock.android.model.ArchiveSummaryCard.DEFAULT_ORDER).distinct()
        val safeEnabled = enabled.ifEmpty { app.bookdock.android.model.ArchiveSummaryCard.DEFAULTS }
        prefs.saveArchiveSummaryCardOrder(normalizedOrder)
        prefs.saveEnabledArchiveSummaryCards(safeEnabled)
        _state.update { it.copy(archiveSummaryCardOrder = normalizedOrder, enabledArchiveSummaryCards = safeEnabled) }
    }

    fun resetArchiveSummaryCards() {
        setArchiveSummaryCards(
            app.bookdock.android.model.ArchiveSummaryCard.DEFAULT_ORDER,
            app.bookdock.android.model.ArchiveSummaryCard.DEFAULTS,
        )
    }

    fun setArchiveSummaryComparison(enabled: Boolean) {
        if (_state.value.archiveSummaryComparison == enabled) return
        prefs.saveArchiveSummaryComparison(enabled)
        _state.update { it.copy(archiveSummaryComparison = enabled) }
        loadArchiveComparison()
    }

    fun loadArchiveComparison() {
        archiveComparisonJob?.cancel()
        _state.update { it.copy(archiveComparisonSnapshot = null, archiveComparisonFailed = false) }
        val st = _state.value
        val range = st.archiveStatsRange
        val offset = if (range == app.bookdock.android.model.ArchiveStatsRange.ALL) 0 else st.archivePeriodOffset
        if (!st.archiveSummaryComparison || range == app.bookdock.android.model.ArchiveStatsRange.ALL) {
            _state.update { it.copy(archiveComparisonSnapshot = null) }
            return
        }
        val today = java.time.LocalDate.now()
        val (from, to) = app.bookdock.android.data.device.DeviceReadingStatistics.dateBounds(range, today, offset)
        val prevBounds = app.bookdock.android.model.comparisonDateBounds(from, to, range, offset, today)
        if (prevBounds == null) {
            _state.update { it.copy(archiveComparisonSnapshot = null) }
            return
        }
        val server = activeServer
        val account = st.connectedAccount
        archiveComparisonJob = scope.launch {
            val snap = fetchScopedArchiveSnapshot(prevBounds.first, prevBounds.second, range, 0, includeBreakdown = false)
            if (activeServer === server && _state.value.connectedAccount == account) {
                _state.update { it.copy(archiveComparisonSnapshot = snap, archiveComparisonFailed = snap == null) }
            }
        }
    }

    fun setArchiveSelectedDay(day: String?) {
        archiveDayJob?.cancel()
        if (day == null) {
            _state.update { it.copy(archiveSelectedDay = null, archiveDaySnapshot = null, archiveDayLoading = false) }
            return
        }
        _state.update { it.copy(archiveSelectedDay = day, archiveDaySnapshot = statsCache.fresh(statsKey(day, day, true)), archiveDayLoading = true) }
        loadArchiveDaySnapshot(day)
    }

    private fun loadArchiveDaySnapshot(day: String) {
        val server = activeServer
        val account = _state.value.connectedAccount
        val range = _state.value.archiveStatsRange
        val offset = _state.value.archivePeriodOffset
        archiveDayJob = scope.launch {
            val snap = fetchScopedArchiveSnapshot(day, day, range, offset, includeBreakdown = true)
            if (activeServer === server && _state.value.connectedAccount == account && _state.value.archiveSelectedDay == day) {
                _state.update { it.copy(archiveDaySnapshot = snap, archiveDayLoading = false) }
            }
        }
    }

    fun updateArchiveBookQuery(query: app.bookdock.android.model.ArchiveBookQuery, immediate: Boolean = false) {
        val changed = _state.value.archiveBookQuery != query
        _state.update { it.copy(archiveBookQuery = query) }
        val cached = listCache.fresh(query)
        if (cached != null) {
            archiveListJob?.cancel()
            _state.update { it.copy(archiveListBooks = cached, archiveListLoading = false, archiveListError = null) }
            return
        }
        if (!changed && archiveListJob?.isActive == true) return
        scheduleArchiveListLoad(delayMs = if (immediate || !changed) 0L else 250L)
    }

    private fun importedArchiveStats(entries: List<app.bookdock.android.data.device.DeviceHistoryImport.Entry>): List<ArchiveBookStat> =
        entries.map { entry ->
            val hl = entry.marks.count { it.type == app.bookdock.android.model.ReaderMarkType.HIGHLIGHT }
            val idea = entry.marks.count { it.type == app.bookdock.android.model.ReaderMarkType.NOTE }
            app.bookdock.android.model.ArchiveBookStat(
                bookId = entry.id,
                title = entry.title,
                author = entry.author.orEmpty(),
                durationSeconds = entry.durationSeconds,
                isDevice = true,
                highlights = hl,
                ideas = idea,
                lastActivityAt = entry.lastActivityAt ?: 0L,
                imported = true,
            )
        }

    fun refreshArchiveBooksList() {
        lastDeviceArchiveAllBooks = emptyList()
        scheduleArchiveListLoad(delayMs = 0L, userInitiated = true)
    }

    fun resetArchiveBookQuery() {
        updateArchiveBookQuery(app.bookdock.android.model.ArchiveBookQuery(), immediate = true)
    }

    private fun scheduleArchiveListLoad(delayMs: Long, userInitiated: Boolean = false) {
        archiveListJob?.cancel()
        val query = _state.value.archiveBookQuery
        val server = activeServer
        val account = _state.value.connectedAccount
        val showHidden = _state.value.showsHiddenBooks
        _state.update { it.copy(archiveListLoading = true, archiveListError = null, archiveListBooks = listCache.peek(query).orEmpty()) }
        archiveListJob = scope.launch {
            if (delayMs > 0L) kotlinx.coroutines.delay(delayMs)
            var listError: String? = null
            val deviceAll = try {
                withContext(Dispatchers.IO) {
                    if (lastDeviceArchiveAllBooks.isNotEmpty()) {
                        lastDeviceArchiveAllBooks
                    } else {
                        val snapshotState = _state.value
                        val books = snapshotState.deviceBooks.filter { showHidden || !snapshotState.deviceHidden(it) }
                        val sessions = vault.listReadingSessions()
                        val completions = vault.listReadingCompletions()
                        app.bookdock.android.data.device.DeviceReadingStatistics.compute(
                            books = books,
                            memberships = _state.value.deviceCatalogSnapshot.membership,
                            sessions = sessions,
                            completions = completions,
                            range = app.bookdock.android.model.ArchiveStatsRange.ALL,
                            markCountsByBook = vault.listAllMarkCounts(),
                        ).byBook + importedArchiveStats(deviceHistoryImport.entries())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                listError = localizedContext.loadFailureMessage(e, R.string.archive_load_failed)
                emptyList()
            }
            val deviceTags = _state.value.deviceCatalogSnapshot.membership.mapValues { it.value.tags }
            val local = app.bookdock.android.model.filterLocalArchiveBooks(deviceAll, query, deviceTags)
            val hiddenServerIds = _state.value.hiddenServerArchiveBookIds()
            val remote = if (server != null && account != null) {
                try {
                    fetchAllArchiveBooks(server, showHidden, query).filterNot { it.bookId in hiddenServerIds }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    listError = localizedContext.loadFailureMessage(e, R.string.archive_load_failed)
                    if (e is ServerException && e.deniesAccess) listCache.clear()
                    listCache.peek(query).orEmpty().filterNot { it.isDevice }
                }
            } else {
                emptyList()
            }
            val combined = (local + remote)
                .distinctBy { "${it.isDevice}:${it.bookId}" }
                .sortedWith(query.sortComparator())
            if (activeServer !== server || _state.value.connectedAccount != account) return@launch
            currentCoroutineContext().ensureActive()
            if (_state.value.archiveBookQuery != query || _state.value.showsHiddenBooks != showHidden) return@launch
            if (listError == null) listCache.put(query, combined)
            else if (userInitiated && (combined.isNotEmpty() || listCache.peek(query) != null)) showToast(listError)
            _state.update {
                it.copy(
                    archiveListBooks = combined,
                    archiveListLoading = false,
                    archiveListError = listError.takeIf { listCache.peek(query) == null },
                )
            }
        }
    }

    private fun statsKey(from: String?, to: String?, breakdown: Boolean, heatmap: Boolean = false): StatsKey {
        val state = _state.value
        return StatsKey(from, to, breakdown, heatmap, state.connectedAccount?.scopeKey, state.showsHiddenBooks,
            LocalDate.now(), java.time.ZoneId.systemDefault().id)
    }

    fun loadArchiveStats() {
        val state = _state.value
        val range = state.archiveStatsRange
        val offset = state.archivePeriodOffset
        val (from, to) = DeviceReadingStatistics.dateBounds(range, LocalDate.now(), offset)
        val yearly = range == ArchiveStatsRange.YEAR || range == ArchiveStatsRange.ALL
        val key = statsKey(from, to, true, yearly)
        archiveStatsJob?.cancel()
        val cached = statsCache.peek(key)?.copy(range = range, periodOffset = offset)
        _state.update { it.copy(archiveStatsDetail = cached, archiveStatsLoading = true, archiveStatsFailed = false) }
        archiveStatsJob = scope.launch {
            val value = fetchScopedArchiveSnapshot(from, to, range, offset, includeBreakdown = true, heatmap = yearly)
            currentCoroutineContext().ensureActive()
            _state.update { it.copy(archiveStatsDetail = value ?: statsCache.peek(key), archiveStatsLoading = false, archiveStatsFailed = value == null) }
        }
        loadArchiveComparison()
        state.archiveSelectedDay?.let { setArchiveSelectedDay(it) }
    }

    private suspend fun fetchScopedArchiveSnapshot(
        fromIso: String?,
        toIso: String?,
        range: ArchiveStatsRange,
        offset: Int,
        includeBreakdown: Boolean,
        heatmap: Boolean = false,
    ): ArchiveStatsSnapshot? {
        val key = statsKey(fromIso, toIso, includeBreakdown, heatmap)
        val state = _state.value
        val server = activeServer
        return try {
            statsCache.read(scope, key) {
                coroutineScope {
                    val local = async(Dispatchers.IO) {
                        DeviceReadingStatistics.compute(
                            books = state.deviceBooks.filter { key.hidden || !state.deviceHidden(it) },
                            memberships = state.deviceCatalogSnapshot.membership,
                            sessions = vault.listReadingSessions(),
                            completions = vault.listReadingCompletions(),
                            range = range, today = key.day, offset = offset,
                            customBounds = fromIso to toIso,
                        )
                    }
                    if (server == null || key.account == null) return@coroutineScope local.await()
                    val today = key.day.toString()
                    val summary = async { server.readingSummary(today, fromIso, toIso, key.hidden, key.zone) }
                    val daily = async { server.readingDaily(fromIso, toIso, key.hidden) }
                    val hourly = async { if (includeBreakdown) server.readingHourly(fromIso, toIso, key.zone, key.hidden) else emptyList() }
                    val books = async { if (includeBreakdown) server.readingByBook(fromIso, toIso, key.hidden) else emptyList() }
                    val categories = async { if (includeBreakdown) server.readingByCategory(fromIso, toIso, key.hidden) else emptyList() }
                    val tags = async { if (includeBreakdown) server.readingByTag(fromIso, toIso, key.hidden) else emptyList() }
                    val year = async {
                        if (!heatmap) emptyList() else {
                            val start = key.day.minusWeeks(52).toString()
                            heatmapCache.read(scope, key.copy(from = start, to = today)) {
                                server.readingDaily(start, today, key.hidden, includeMetrics = false)
                            }
                        }
                    }
                    mergeArchiveSnapshots(range, offset, local.await(), summary.await(), summary.await(),
                        daily.await(), year.await(), hourly.await(), books.await(), categories.await(), tags.await())
                }
            }.copy(range = range, periodOffset = offset)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ServerException && e.deniesAccess) {
                statsCache.clear()
                heatmapCache.clear()
            }
            null
        }
    }


    fun setAutomaticReadingTimer(enabled: Boolean) {
        prefs.saveAutomaticReadingTimer(enabled)
        _state.update { it.copy(automaticReadingTimer = enabled) }
        if (!enabled) {
            timerBody.discardJump()
            pauseAndFlushReadingTimer()
        } else {
            ensureTimerLoop()
        }
    }

    fun setReaderShowTimerPill(enabled: Boolean) {
        val next = _state.value.readerChromePrefs.copy(showTimerPill = enabled).normalized()
        prefs.saveReaderChromePreferences(next)
        _state.update { it.copy(readerShowTimerPill = next.showTimerPill, readerChromePrefs = next) }
    }

    fun setReaderChromePreferences(next: app.bookdock.android.model.ReaderChromePreferences) {
        val normalized = next.normalized()
        prefs.saveReaderChromePreferences(normalized)
        _state.update { it.copy(readerShowTimerPill = normalized.showTimerPill, readerChromePrefs = normalized) }
    }

    fun setReaderSelectionPreferences(next: app.bookdock.android.model.ReaderSelectionToolbarPreferences) {
        val normalized = next.normalized()
        prefs.saveSelectionToolbarPreferences(normalized)
        _state.update { it.copy(readerSelectionPrefs = normalized) }
    }

    fun setReaderSingleHandMode(enabled: Boolean) {
        prefs.saveReaderSingleHandMode(enabled)
        _state.update { it.copy(readerSingleHandMode = enabled) }
    }

    fun setReaderPortraitLock(enabled: Boolean) {
        prefs.saveReaderPortraitLock(enabled)
        _state.update { it.copy(readerPortraitLock = enabled) }
    }

    suspend fun saveReadingGoals(goals: app.bookdock.android.model.ReadingGoals): String? {
        val server = activeServer
        val account = _state.value.connectedAccount
        fun current() = activeServer === server && _state.value.connectedAccount == account
        return goalWrites.withLock {
            if (!current()) return@withLock null
            readingGoalsWriteRevision++
            try {
                if (server != null && account != null && serverSupportsReadingGoals != false) {
                    val supported = server.updateReadingGoals(goals, account.userId)
                    if (!current()) return@withLock null
                    serverSupportsReadingGoals = supported
                }
                prefs.saveReadingGoals(goals, account?.scopeKey)
                if (goals.hasAnyGoal && !_state.value.readingGoals.hasAnyGoal) {
                    toggleArchiveModuleVisibility(app.bookdock.android.model.ArchiveModule.GOALS, true)
                }
                _state.update { it.copy(readingGoals = goals) }
                scheduleWidgetSnapshotSync(immediate = true)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: localizedContext.getString(R.string.archive_goals_save_failed)
            } finally {
                readingGoalsWriteRevision++
            }
        }
    }

    private suspend fun syncReadingGoalsFromServer(server: BookDockServer, account: ServerAccount) {
        if (goalWrites.isLocked) return
        val version = readingGoalsWriteRevision
        val (goals, supported) = try {
            server.fetchReadingGoals()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The account cache is already installed on activation.
            return
        }
        if (activeServer !== server || _state.value.connectedAccount != account ||
            version != readingGoalsWriteRevision
        ) return
        serverSupportsReadingGoals = supported
        if (supported) prefs.saveReadingGoals(goals, account.scopeKey)
        _state.update { it.copy(readingGoals = if (supported) goals else prefs.loadReadingGoals(account.scopeKey)) }
    }

    fun setArchiveModuleOrder(order: List<app.bookdock.android.model.ArchiveModule>) {
        prefs.saveArchiveModuleOrder(order)
        _state.update { it.copy(archiveModuleOrder = order) }
    }

    fun toggleArchiveModuleVisibility(module: app.bookdock.android.model.ArchiveModule, visible: Boolean) {
        val next = if (visible) {
            _state.value.hiddenArchiveModules - module
        } else {
            _state.value.hiddenArchiveModules + module
        }
        prefs.saveHiddenArchiveModules(next)
        _state.update { it.copy(hiddenArchiveModules = next) }
    }

    fun consumePendingWidgetDeepLink() {
        _state.update { it.copy(pendingWidgetDeepLink = null) }
    }

    fun handleDeepLink(link: app.bookdock.android.widget.BookDockDeepLink) {
        when (link) {
            is app.bookdock.android.widget.BookDockDeepLink.Book -> {
                val snapshot = _state.value
                val item: LibraryBookItem? = when (link.source) {
                    "device", "server" -> snapshot.resolveBookByStableId("${link.source}:${link.id}")
                    else -> null
                }
                if (item != null && (snapshot.showsHiddenBooks || !snapshot.isBookEffectivelyHidden(item))) {
                    openBook(item)
                } else {
                    showToast(localizedContext.getString(R.string.widget_book_unavailable))
                }
            }
            app.bookdock.android.widget.BookDockDeepLink.Archive,
            app.bookdock.android.widget.BookDockDeepLink.ArchiveGoals,
            is app.bookdock.android.widget.BookDockDeepLink.ArchiveStats,
            -> {
                _state.update { it.copy(pendingWidgetDeepLink = link) }
            }
        }
    }

    fun scheduleWidgetSnapshotSync(immediate: Boolean = false) {
        widgetSyncJob?.cancel()
        widgetSyncJob = scope.launch {
            if (!immediate) kotlinx.coroutines.delay(2500L)
            publishWidgetSnapshot()
        }
    }

    private suspend fun publishWidgetSnapshot() {
        val current = _state.value
        val accountScope = current.connectedAccount?.scopeKey
        val summary = current.archiveSnapshot.summary
        val currentWeekKey = app.bookdock.android.widget.WidgetSnapshot.weekKeyFor(java.time.LocalDate.now())
        val dailyBars = current.archiveSnapshot.daily
            .filter { it.date >= currentWeekKey }
            .map { app.bookdock.android.widget.WidgetDailyBar(date = it.date, durationSeconds = it.durationSeconds) }
        val weekDays = dailyBars.count { it.durationSeconds > 0 }
        val weekStats = app.bookdock.android.widget.WidgetStatsBucket(
            durationSeconds = summary.weekSeconds,
            readingDays = weekDays,
        )
        val monthStats = if (summary.monthSeconds > 0) {
            app.bookdock.android.widget.WidgetStatsBucket(
                durationSeconds = summary.monthSeconds,
                readingDays = null,
            )
        } else null
        val yearStats = if (summary.yearSeconds > 0 || summary.yearlyFinishedBooks > 0) {
            app.bookdock.android.widget.WidgetStatsBucket(
                durationSeconds = summary.yearSeconds,
                finishedBooks = summary.yearlyFinishedBooks,
            )
        } else null
        val allTimeStats = app.bookdock.android.widget.WidgetStatsBucket(
            durationSeconds = summary.totalSeconds,
            finishedBooks = summary.finishedBooks,
            readingDays = summary.totalReadingDays,
            totalBooks = summary.booksRead,
            totalWordsRead = summary.totalWordsRead.takeIf { it > 0 },
            longestStreak = summary.longestStreak,
        )

        val hiddenLookup = current.makePrivateHiddenServerLookup()
        val recentItem: LibraryBookItem? = buildList<LibraryBookItem> {
            current.deviceBooks.forEach { dev ->
                if (!current.deviceHidden(dev) && dev.deletedAtMs == null) add(LibraryBookItem.Device(dev))
            }
            current.serverBooks.forEach { srv ->
                if (!srv.hidden && !hiddenLookup.isHidden(srv) && srv.deletedAtMs == null) {
                    add(LibraryBookItem.Server(current.applyLocalProgress(srv)))
                }
            }
        }.maxByOrNull { it.lastReadAtMs ?: 0L }?.takeIf { (it.lastReadAtMs ?: 0L) > 0L }

        var coverFileName: String? = null
        var coverBytes: ByteArray? = null
        val recentBook = recentItem?.let { item ->
            val source = if (item is LibraryBookItem.Device) "device" else "server"
            val id = when (item) {
                is LibraryBookItem.Device -> item.book.id
                is LibraryBookItem.Server -> item.book.id
            }
            val title = item.title
            val author = item.displayAuthor?.takeIf { it.isNotBlank() }
            val progress = (item.progressPercent / 100.0).coerceIn(0.0, 1.0)
            val ownerKey = if (source == "server") accountScope else "device"
            coverFileName = "${source}-${id.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.jpg"
            val prevBook = app.bookdock.android.widget.WidgetSnapshotStore.load(appContext)?.recentBook
            val hasReusableCover = prevBook != null &&
                prevBook.source == source &&
                prevBook.bookId == id &&
                prevBook.ownerKey == ownerKey &&
                prevBook.coverFileName == coverFileName &&
                app.bookdock.android.widget.WidgetSnapshotStore.coverFile(appContext, coverFileName)?.exists() == true
            coverBytes = if (hasReusableCover) null else runCatching { loadCoverBytes(item) }.getOrNull()
            app.bookdock.android.widget.WidgetBookSnapshot(
                source = source,
                bookId = id,
                title = title,
                author = author,
                progress = progress,
                coverFileName = coverFileName,
                ownerKey = ownerKey,
            )
        }

        val widgetSnapshot = app.bookdock.android.widget.WidgetSnapshot.create(
            goals = app.bookdock.android.widget.WidgetGoalSnapshot(
                todaySeconds = summary.todaySeconds,
                weekSeconds = summary.weekSeconds,
                yearlyFinishedBooks = summary.yearlyFinishedBooks.takeIf { it > 0 || current.archiveHasSnapshot },
                currentStreak = summary.currentStreak,
                goals = app.bookdock.android.widget.WidgetGoalsConfig(
                    dailyMinutes = current.readingGoals.dailyMinutes,
                    weeklyMinutes = current.readingGoals.weeklyMinutes,
                    yearlyBooks = current.readingGoals.yearlyBooks,
                ),
            ),
            recentBook = recentBook,
            weekStats = weekStats,
            monthStats = monthStats,
            yearStats = yearStats,
            allTimeStats = allTimeStats,
            recentDaily = dailyBars,
        )

        app.bookdock.android.widget.WidgetSyncManager.publish(
            context = appContext,
            snapshot = widgetSnapshot,
            coverBytes = coverBytes,
            coverFileName = coverFileName,
        )
    }

    fun refreshArchive(userInitiated: Boolean = false) {
        invalidateArchiveReads()
        refreshArchiveHome(allowDisk = false, userInitiated = userInitiated)
    }

    private fun refreshArchiveHome(allowDisk: Boolean = true, preloadOnly: Boolean = false, userInitiated: Boolean = false) {
        archiveRefreshJob?.cancel()
        val st = _state.value
        val range = ArchiveStatsRange.WEEK
        val offset = 0
        val showHidden = st.showsHiddenBooks
        val server = activeServer
        val account = st.connectedAccount
        val goals = if (account != null && serverSupportsReadingGoals == true) {
            st.readingGoals
        } else {
            prefs.loadReadingGoals(account?.scopeKey)
        }
        _state.update { it.copy(archiveLoading = true, archiveError = null, readingGoals = goals) }
        nextUploadRetryAtMs = 0L
        ensureTimerLoop()
        archiveRefreshJob = scope.launch {
            try {
                val today = java.time.LocalDate.now()
                val fmt = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE
                val todayStr = today.format(fmt)
                val from = today.with(java.time.DayOfWeek.MONDAY).minusWeeks(1).toString()
                val to = todayStr
                val yearFrom = today.withDayOfYear(1).format(fmt)
                val cached = if (account != null && !showHidden && !st.archiveHasSnapshot && allowDisk) {
                    withContext(Dispatchers.IO) { archiveHomeStore.load(account, today) }
                } else null
                if (preloadOnly && cached == null && rootTab != RootTab.ARCHIVE) {
                    _state.update { it.copy(archiveLoading = false) }
                    return@launch
                }
                val (deviceSnap, deviceAllBooks) = withContext(Dispatchers.IO) {
                    val visibleDeviceBooks = if (showHidden) st.deviceBooks else st.deviceBooks.filter { !st.deviceHidden(it) }
                    val sessions = vault.listReadingSessions()
                    val completions = vault.listReadingCompletions()
                    val markCounts = vault.listAllMarkCounts()
                    val importedEntries = deviceHistoryImport.entries()
                    val mountedSum = visibleDeviceBooks.sumOf { book -> vault.getMountedArchiveDurations(book.id).values.sum() }
                    val importedSeconds = importedEntries.sumOf { it.durationSeconds }
                    val snap = app.bookdock.android.data.device.DeviceReadingStatistics.compute(
                        books = visibleDeviceBooks,
                        memberships = st.deviceCatalogSnapshot.membership,
                        sessions = sessions,
                        completions = completions,
                        range = range,
                        today = today,
                        offset = offset,
                        markCountsByBook = markCounts,
                        customBounds = from to to,
                    ).let { base ->
                        val extraTotal = mountedSum + importedSeconds
                        if (extraTotal > 0) base.copy(summary = base.summary.copy(totalSeconds = base.summary.totalSeconds + extraTotal))
                        else base
                    }
                    val allTime = run {
                        app.bookdock.android.data.device.DeviceReadingStatistics.compute(
                            books = visibleDeviceBooks,
                            memberships = st.deviceCatalogSnapshot.membership,
                            sessions = sessions,
                            completions = completions,
                            range = app.bookdock.android.model.ArchiveStatsRange.ALL,
                            today = today,
                            offset = 0,
                            markCountsByBook = markCounts,
                        ).byBook + importedArchiveStats(importedEntries)
                    }
                    snap to allTime
                }
                fun publish(remote: ArchiveHome?, loading: Boolean, failure: Exception? = null) {
                    val merged = if (remote != null) mergeArchiveSnapshots(
                        range, offset, deviceSnap, remote.summary, ArchiveSummary(scopeFinishedBooks = remote.yearFinished),
                        remote.daily, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
                    ) else deviceSnap
                    val hiddenServerIds = _state.value.hiddenServerArchiveBookIds()
                    val books = (deviceAllBooks + remote?.books.orEmpty().filterNot { it.bookId in hiddenServerIds })
                        .distinctBy { it.isDevice to it.bookId }
                        .sortedWith(ArchiveBookQuery().sortComparator())
                    val snapshot = merged.copy(
                        summary = merged.summary.copy(totalNotes = books.sumOf { it.highlights + it.ideas }),
                        yearlyDaily = emptyList(),
                    )
                    val previous = _state.value
                    if (previous.archiveHasSnapshot && (snapshot.daily != previous.archiveSnapshot.daily ||
                            books != previous.archiveBooks || snapshot.summary != previous.archiveSnapshot.summary)) {
                        invalidateArchiveReads()
                    }
                    lastDeviceArchiveAllBooks = deviceAllBooks
                    if (failure == null) listCache.put(ArchiveBookQuery(), books)
                    _state.update {
                        it.copy(
                            archiveHasSnapshot = failure == null || remote != null, archiveSnapshot = snapshot,
                            archiveBooks = books, archiveLoading = loading,
                            archiveError = failure?.let { err -> localizedContext.loadFailureMessage(err, R.string.archive_load_failed) },
                            archiveListBooks = if (it.archiveBookQuery == ArchiveBookQuery()) books else it.archiveListBooks,
                        )
                    }
                    scheduleWidgetSnapshotSync()
                }
                if (server == null || account == null) {
                    publish(null, loading = false)
                    return@launch
                }
                val backgroundOnly = preloadOnly && rootTab != RootTab.ARCHIVE
                if (cached != null) publish(cached, loading = !backgroundOnly)
                if (backgroundOnly) {
                    if (cached == null) _state.update { it.copy(archiveLoading = false) }
                    return@launch
                }
                val remote = try {
                    coroutineScope {
                        launch { syncReadingGoalsFromServer(server, account) }
                        val tz = java.time.ZoneId.systemDefault().id
                        val summary = async { server.readingSummary(todayStr, from, to, showHidden, tz) }
                        val year = async { server.readingSummary(todayStr, yearFrom, todayStr, showHidden, tz) }
                        val daily = async { server.readingDaily(from, to, showHidden, includeMetrics = false) }
                        val books = async { fetchAllArchiveBooks(server, showHidden) }
                        ArchiveHome(today, summary.await(), year.await().scopeFinishedBooks, daily.await(), books.await())
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (_state.value.archiveHasSnapshot || (e is ServerException && e.deniesAccess)) throw e
                    publish(cached, loading = false, failure = e)
                    if (userInitiated && _state.value.archiveBooks.isNotEmpty()) showToast(localizedContext.loadFailureMessage(e))
                    return@launch
                }
                currentCoroutineContext().ensureActive()
                if (activeServer !== server || _state.value.connectedAccount != account ||
                    _state.value.showsHiddenBooks != showHidden) return@launch
                lastArchiveHomeRefreshMs = android.os.SystemClock.elapsedRealtime()
                publish(remote, loading = false)
                if (!showHidden) withContext(Dispatchers.IO) { archiveHomeStore.save(account, remote) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val denied = e is ServerException && e.deniesAccess
                if (denied) {
                    if (account != null) withContext(Dispatchers.IO) { archiveHomeStore.clear(account) }
                    invalidateArchiveReads(discard = true)
                    archiveListJob?.cancel()
                    if (_state.value.archiveOwner?.isDevice == false) resetArchiveDetail()
                }
                if (userInitiated && !denied && _state.value.archiveHasSnapshot) showToast(localizedContext.loadFailureMessage(e))
                _state.update {
                    it.copy(
                        archiveHasSnapshot = !denied && it.archiveHasSnapshot,
                        archiveSnapshot = if (denied) ArchiveStatsSnapshot() else it.archiveSnapshot,
                        archiveBooks = if (denied) emptyList() else it.archiveBooks,
                        archiveListBooks = if (denied) emptyList() else it.archiveListBooks,
                        archiveListLoading = !denied && it.archiveListLoading,
                        archiveLoading = false,
                        archiveError = localizedContext.loadFailureMessage(e, R.string.archive_load_failed),
                    )
                }
            }
        }
    }

    private suspend fun fetchAllArchiveBooks(
        server: BookDockServer,
        showHidden: Boolean,
        query: app.bookdock.android.model.ArchiveBookQuery = app.bookdock.android.model.ArchiveBookQuery(),
    ): List<app.bookdock.android.model.ArchiveBookStat> {
        val result = linkedMapOf<String, app.bookdock.android.model.ArchiveBookStat>()
        var page = 1
        while (true) {
            if (!currentCoroutineContext().isActive || activeServer !== server) throw CancellationException()
            val pageData = server.archiveBooks(
                page = page, pageSize = 50, showHidden = showHidden, sort = query.sort.wire,
                search = query.trimmedSearch, type = query.typeParam, readStatus = query.readStatusParam, tag = query.tag,
            )
            val before = result.size
            pageData.items.forEach { result[it.bookId] = it }
            if (!pageData.hasMore) return result.values.toList()
            if (before == result.size) throw ServerException.InvalidResponse()
            page++
        }
    }

    private fun mergeArchiveSnapshots(
        range: app.bookdock.android.model.ArchiveStatsRange,
        offset: Int,
        device: app.bookdock.android.model.ArchiveStatsSnapshot,
        serverSummary: app.bookdock.android.model.ArchiveSummary,
        serverYearSummary: app.bookdock.android.model.ArchiveSummary,
        serverDaily: List<app.bookdock.android.model.ArchiveDailyPoint>,
        serverYearlyDaily: List<app.bookdock.android.model.ArchiveDailyPoint>,
        serverHourly: List<app.bookdock.android.model.ArchiveHourlyPoint>,
        serverByBook: List<app.bookdock.android.model.ArchiveBookStat>,
        serverByCategory: List<app.bookdock.android.model.ArchiveCategoryStat>,
        serverByTag: List<app.bookdock.android.model.ArchiveTagStat>,
    ): app.bookdock.android.model.ArchiveStatsSnapshot {
        val dailyMap = mutableMapOf<String, Int>()
        device.daily.forEach { dailyMap[it.date] = (dailyMap[it.date] ?: 0) + it.durationSeconds }
        serverDaily.forEach { dailyMap[it.date] = (dailyMap[it.date] ?: 0) + it.durationSeconds }

        val yearlyMap = mutableMapOf<String, Int>()
        device.yearlyDaily.forEach { yearlyMap[it.date] = (yearlyMap[it.date] ?: 0) + it.durationSeconds }
        serverYearlyDaily.forEach { yearlyMap[it.date] = (yearlyMap[it.date] ?: 0) + it.durationSeconds }

        val hourlyMap = mutableMapOf<Int, Int>()
        device.hourly.forEach { hourlyMap[it.hour] = (hourlyMap[it.hour] ?: 0) + it.durationSeconds }
        serverHourly.forEach { hourlyMap[it.hour] = (hourlyMap[it.hour] ?: 0) + it.durationSeconds }

        val categories = (device.byCategory + serverByCategory).groupBy { it.label }.values.map { items ->
            items.first().copy(
                durationSeconds = items.sumOf { it.durationSeconds },
                bookCount = if (items.any { it.bookCount == null }) null else items.sumOf { it.bookCount ?: 0 },
            )
        }
        val tags = (device.byTag + serverByTag).groupBy { it.name }.values.map { items ->
            items.first().copy(
                durationSeconds = items.sumOf { it.durationSeconds },
                bookCount = if (items.any { it.bookCount == null }) null else items.sumOf { it.bookCount ?: 0 },
            )
        }

        val qualifiedDays = dailyMap.filterValues { it >= 60 }.keys

        val summary = app.bookdock.android.model.ArchiveSummary(
            todaySeconds = device.summary.todaySeconds + serverSummary.todaySeconds,
            weekSeconds = device.summary.weekSeconds + serverSummary.weekSeconds,
            monthSeconds = device.summary.monthSeconds + serverSummary.monthSeconds,
            yearSeconds = device.summary.yearSeconds + serverSummary.yearSeconds,
            totalSeconds = device.summary.totalSeconds + serverSummary.totalSeconds,
            totalReadingDays = qualifiedDays.size,
            currentStreak = maxOf(device.summary.currentStreak, serverSummary.currentStreak),
            longestStreak = maxOf(device.summary.longestStreak, serverSummary.longestStreak),
            booksRead = device.summary.booksRead + serverSummary.booksRead,
            finishedBooks = device.summary.finishedBooks + serverSummary.finishedBooks,
            yearlyFinishedBooks = device.summary.yearlyFinishedBooks + serverYearSummary.scopeFinishedBooks,
            totalNotes = device.summary.totalNotes + serverSummary.totalNotes,
            scopeSeconds = device.summary.scopeSeconds + serverSummary.scopeSeconds,
            scopeLongestStreak = app.bookdock.android.data.device.DeviceReadingStatistics.computeStreaks(
                qualifiedDays.sorted(), java.time.LocalDate.now(),
            ).second,
            scopeFinishedBooks = device.summary.scopeFinishedBooks + serverSummary.scopeFinishedBooks,
            scopeWordsRead = serverSummary.scopeWordsRead,
            scopeWordsPartial = serverSummary.scopeWordsPartial || (device.summary.scopeSeconds > 0 && serverSummary.scopeSeconds > 0),
            totalWordsRead = serverSummary.totalWordsRead,
        )
        return app.bookdock.android.model.ArchiveStatsSnapshot(
            range = range,
            periodOffset = offset,
            summary = summary,
            daily = (device.daily + serverDaily).groupBy { it.date }.toSortedMap().map { (date, points) ->
                app.bookdock.android.model.ArchiveDailyPoint(
                    date, dailyMap.getValue(date),
                    totalWordsRead = points.mapNotNull { it.totalWordsRead }.takeIf { it.isNotEmpty() }?.sum(),
                    finishedBookIds = points.flatMap { it.finishedBookIds }.toSet(),
                )
            },
            yearlyDaily = yearlyMap.entries.sortedBy { it.key }.map { app.bookdock.android.model.ArchiveDailyPoint(it.key, it.value) },
            hourly = hourlyMap.entries.sortedBy { it.key }.map { app.bookdock.android.model.ArchiveHourlyPoint(it.key, it.value) },
            byBook = (device.byBook + serverByBook).sortedByDescending { it.durationSeconds },
            byCategory = categories.sortedByDescending { it.durationSeconds },
            byTag = tags.sortedByDescending { it.durationSeconds },
        )
    }


    private fun resetArchiveDetail(owner: app.bookdock.android.model.BookArchiveTarget? = null) {
        archiveGeneration++
        archiveBookJob?.cancel()
        archiveBookNotesJob?.cancel()
        archivePageJob?.cancel()
        _state.update { it.copy(
            archiveOwner = owner, archiveBookMarks = emptyList(), archiveBookReviews = emptyList(),
            archiveBookNotesRevisionId = "", archiveBookNotesMutationError = null, archiveBookNotesBusy = false,
            archiveBookNotesLoading = false, archiveBookNotesError = null, archiveBookSessionsLoadingMore = false,
            archiveBookDetail = null, archiveBookDetailLoading = false, archiveBookDetailError = null,
        ) }
    }

    suspend fun galleryDetail(book: LibraryBookItem): BookArchiveDetail? {
        val target = BookArchiveTarget.fromLibraryItem(book)
        val cacheKey = archiveBookKey(target)
        bookCache.fresh(cacheKey)?.let { return it }
        val server = activeServer
        val account = _state.value.connectedAccount
        val hidden = _state.value.showsHiddenBooks
        val detail = try {
            readArchiveDetail(target, book, server, account, hidden)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (!target.isDevice && (activeServer !== server || _state.value.connectedAccount != account)) return null
            if (e is ServerException && e.deniesAccess) {
                bookCache.remove(cacheKey)
                return null
            }
            return bookCache.peek(cacheKey)
        }
        currentCoroutineContext().ensureActive()
        if (hidden != _state.value.showsHiddenBooks ||
            (!target.isDevice && (activeServer !== server || _state.value.connectedAccount != account))) return null
        bookCache.put(cacheKey, detail)
        return detail
    }

    // Reading pace is optional. Keep the EPUB scan and server request scoped to the reader
    // without changing the archive screen's owner or delaying gallery and archive details.
    suspend fun readerWordsPerMinute(content: ReadingContent): Double? {
        return try {
            when (content) {
                is ReadingContent.Device -> withContext(Dispatchers.IO) {
                    val book = _state.value.deviceBooks.firstOrNull {
                        it.id == content.bookId && it.contentRevision == content.revisionId
                    } ?: return@withContext null
                    val sessions = vault.listReadingSessions(book.id)
                    if (sessions.none { it.revisionId == content.revisionId && it.durationSeconds > 0 }) {
                        return@withContext null
                    }
                    val words = DeviceReadingWordCount.contentWordCount(book, vault)
                        ?: DeviceReadingWordCount.ensureEpubWordCount(book, vault, importer)
                    DeviceReadingWordCount.wordsPerMinute(sessions, content.revisionId, words)
                }
                is ReadingContent.Server -> {
                    val server = activeServer ?: return null
                    if (_state.value.connectedAccount != content.account) return null
                    val hidden = _state.value.showsHiddenBooks
                    val detail = server.readingBookOverview(content.bookId, limit = 1, showHidden = hidden)
                    detail.wordsPerMinute?.takeIf {
                        activeServer === server && _state.value.connectedAccount == content.account &&
                            _state.value.showsHiddenBooks == hidden
                    }
                }
                ReadingContent.BundledSample -> null
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    private suspend fun readArchiveDetail(
        target: BookArchiveTarget,
        libraryBook: LibraryBookItem?,
        server: BookDockServer?,
        account: ServerAccount?,
        showHidden: Boolean,
    ): BookArchiveDetail {
        return when {
            target.isDevice && target.imported -> withContext(Dispatchers.IO) {
                val entry = deviceHistoryImport.entries().firstOrNull { it.id == target.bookId }
                    ?: throw IllegalStateException(localizedContext.getString(R.string.archive_load_failed))
                app.bookdock.android.model.BookArchiveDetail(
                    bookId = entry.id,
                    title = entry.title,
                    author = entry.author.orEmpty(),
                    totalSeconds = entry.durationSeconds,
                    readingDays = 0,
                )
            }
            target.isDevice -> withContext(Dispatchers.IO) {
                val bookId = target.bookId
                val sessions = vault.listReadingSessions(bookId)
                val completions = vault.listReadingCompletions(bookId)
                val mountedRef = vault.getMountedArchiveDurations(bookId).values.sum()
                val deviceBook = (libraryBook as? LibraryBookItem.Device)?.book
                    ?: _state.value.deviceBooks.firstOrNull { it.id == bookId }
                    ?: _state.value.trashedDeviceBooks.firstOrNull { it.id == bookId }
                if (deviceBook != null) {
                    val snap = app.bookdock.android.data.device.DeviceReadingStatistics.compute(
                        books = listOf(deviceBook),
                        memberships = _state.value.deviceCatalogSnapshot.membership,
                        sessions = sessions,
                        completions = completions,
                        range = app.bookdock.android.model.ArchiveStatsRange.ALL,
                    )
                    app.bookdock.android.model.BookArchiveDetail(
                        bookId = bookId,
                        title = target.title.ifBlank { deviceBook.title },
                        author = target.author,
                        totalSeconds = snap.summary.totalSeconds,
                        readingDays = snap.summary.totalReadingDays,
                        coveragePercent = deviceBook.progressPercent.takeIf { it > 0.0 },
                        readStatus = deviceBook.readStatus,
                        sessions = sessions,
                        completions = completions,
                        daily = snap.daily,
                        hourly = snap.hourly,
                        referenceDurationSeconds = mountedRef,
                        earliestDate = snap.daily.firstOrNull()?.date,
                    )
                } else {
                    val daily = sessions.groupBy { it.date }.mapValues { (_, list) -> list.sumOf { it.durationSeconds } }
                    app.bookdock.android.model.BookArchiveDetail(
                        bookId = bookId,
                        title = target.title,
                        author = target.author,
                        totalSeconds = daily.values.sum(),
                        readingDays = daily.values.count { it >= 60 },
                        sessions = sessions.sortedByDescending { it.startedAt ?: it.createdAtMs },
                        completions = completions.sortedByDescending { it.completedAt },
                        daily = daily.entries.sortedBy { it.key }.map { (d, sec) -> app.bookdock.android.model.ArchiveDailyPoint(d, sec) },
                        referenceDurationSeconds = mountedRef,
                        earliestDate = daily.keys.minOrNull(),
                    )
                }
            }
            server != null && account != null -> server.readingBookOverview(target.bookId, limit = 100, showHidden = showHidden)
            else -> throw IllegalStateException(localizedContext.getString(R.string.archive_load_failed))
        }
    }

    fun loadBookArchive(target: BookArchiveTarget, libraryBook: LibraryBookItem?, force: Boolean = false) {
        val state = _state.value
        if (!target.isDevice && target.accountScope != state.connectedAccount?.scopeKey) return
        val same = state.archiveOwner == target
        if (!same) resetArchiveDetail(target)
        val cacheKey = archiveBookKey(target)
        val detail = if (force) null else bookCache.fresh(cacheKey)
        val notes = if (force) null else notesCache.fresh(cacheKey)
        if (!force) {
            val cached = detail ?: bookCache.peek(cacheKey)
            val previous = notes ?: notesCache.peek(cacheKey)
            _state.update {
                it.copy(
                    archiveBookDetail = cached ?: it.archiveBookDetail,
                    archiveBookMarks = previous?.marks ?: it.archiveBookMarks,
                    archiveBookReviews = previous?.reviews ?: it.archiveBookReviews,
                    archiveBookNotesRevisionId = previous?.revision ?: it.archiveBookNotesRevisionId,
                    archiveBookDetailError = null, archiveBookNotesError = null,
                )
            }
        }
        if (detail == null && (force || !same || archiveBookJob?.isActive != true)) {
            loadArchiveDataDetail(target, libraryBook)
        }
        if (notes == null && (!same || !state.archiveBookNotesBusy) && (force || !same || archiveBookNotesJob?.isActive != true)) {
            loadArchiveBookNotes(target)
        }
    }

    private fun loadArchiveDataDetail(
        target: app.bookdock.android.model.BookArchiveTarget,
        libraryBook: LibraryBookItem?,
    ) {
        if (_state.value.archiveOwner != target) return
        val cacheKey = archiveBookKey(target)
        bookCache.remove(cacheKey)
        archivePageJob?.cancel()
        archiveBookJob?.cancel()
        _state.update { it.copy(archiveBookSessionsLoadingMore = false, archiveBookDetailLoading = true, archiveBookDetailError = null) }
        val server = activeServer
        val account = _state.value.connectedAccount
        val showHidden = _state.value.showsHiddenBooks
        archiveBookJob = scope.launch {
            try {
                val detail = readArchiveDetail(target, libraryBook, server, account, showHidden)
                currentCoroutineContext().ensureActive()
                if (_state.value.archiveOwner != target || _state.value.showsHiddenBooks != showHidden ||
                    (!target.isDevice && (activeServer !== server || _state.value.connectedAccount != account))) return@launch
                bookCache.put(cacheKey, detail)
                _state.update { it.copy(archiveBookDetail = detail, archiveBookDetailLoading = false, archiveBookDetailError = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (_state.value.archiveOwner != target || _state.value.showsHiddenBooks != showHidden ||
                    (!target.isDevice && (activeServer !== server || _state.value.connectedAccount != account))) return@launch
                val denied = e is ServerException && (e.deniesAccess || e.isPermissionOrMissing)
                _state.update {
                    it.copy(
                        archiveBookDetailLoading = false,
                        archiveBookDetail = if (denied) null else it.archiveBookDetail,
                        archiveBookDetailError = if (denied || it.archiveBookDetail == null) {
                            localizedContext.loadFailureMessage(e, R.string.archive_load_failed)
                        } else null,
                    )
                }
            }
        }
    }

    fun loadArchiveBookNotes(target: app.bookdock.android.model.BookArchiveTarget) {
        if (_state.value.archiveOwner != target) return
        archiveBookNotesJob?.cancel()
        archiveBookNotesJob = scope.launch {
            _state.update { it.copy(
                archiveBookNotesLoading = true, archiveBookNotesError = null,
            ) }
            try {
                fetchArchiveBookNotesNow(target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (_state.value.archiveOwner != target) return@launch
                val denied = e is ServerException && (e.deniesAccess || e.isPermissionOrMissing)
                val key = archiveBookKey(target)
                if (denied) notesCache.remove(key)
                val cached = notesCache.peek(key)
                _state.update {
                    it.copy(
                        archiveBookNotesLoading = false,
                        archiveBookMarks = if (denied) emptyList() else it.archiveBookMarks,
                        archiveBookReviews = if (denied) emptyList() else it.archiveBookReviews,
                        archiveBookNotesError = if (cached == null) localizedContext.loadFailureMessage(e, R.string.archive_load_failed) else null,
                    )
                }
            }
        }
    }

    private suspend fun fetchArchiveBookNotesNow(target: app.bookdock.android.model.BookArchiveTarget) {
        val server = activeServer
        val account = _state.value.connectedAccount
        val generation = archiveGeneration
        val marks: List<app.bookdock.android.model.ReaderMark>
        val reviews: List<app.bookdock.android.model.ArchiveReviewItem>
        if (target.isDevice && target.imported) {
            marks = withContext(Dispatchers.IO) {
                deviceHistoryImport.entries().firstOrNull { it.id == target.bookId }?.marks.orEmpty()
            }
            reviews = emptyList()
        } else if (target.isDevice) {
            marks = withContext(Dispatchers.IO) { vault.listMarks(target.bookId) }
            reviews = emptyList()
        } else {
            if (server == null || account == null) throw IllegalStateException(localizedContext.getString(R.string.archive_load_failed))
            val collectedMarks = ArrayList<app.bookdock.android.model.ReaderMark>()
            val collectedReviews = ArrayList<app.bookdock.android.model.ArchiveReviewItem>()
            var page = 1
            val seen = mutableSetOf<String>()
            while (true) {
                if (!currentCoroutineContext().isActive) throw CancellationException("Notes load cancelled")
                if (activeServer !== server) throw CancellationException("Server connection replaced")
                val pageData = server.archiveBookRecords(target.bookId, page = page, pageSize = 100)
                collectedMarks.addAll(pageData.marks)
                collectedReviews.addAll(pageData.reviews)
                if (!pageData.hasMore) break
                val count = seen.size
                pageData.marks.forEach { seen.add("mark:" + it.id) }
                pageData.reviews.forEach { seen.add("review:" + it.id) }
                if (seen.size == count) throw ServerException.InvalidResponse()
                page++
            }
            marks = collectedMarks.distinctBy { it.id }
            reviews = collectedReviews.distinctBy { it.id }
        }
        if (generation != archiveGeneration || _state.value.archiveOwner != target ||
            (!target.isDevice && (activeServer !== server || _state.value.connectedAccount != account))
        ) throw CancellationException()
        val resolvedRevision = when (val lb = _state.value.resolveBookByStableId(target.stableId)) {
            is LibraryBookItem.Device -> lb.book.contentRevision
            is LibraryBookItem.Server -> lb.book.revisionId.orEmpty()
            null -> ""
        }
        val revisionId = resolvedRevision.ifBlank { marks.firstNotNullOfOrNull { it.revisionId }.orEmpty() }
        currentCoroutineContext().ensureActive()
        notesCache.put(archiveBookKey(target), CachedNotes(marks, reviews, revisionId))
        _state.update {
            it.copy(
                archiveBookMarks = marks,
                archiveBookReviews = reviews,
                archiveBookNotesRevisionId = revisionId,
                archiveBookNotesLoading = false,
                archiveBookNotesError = null,
            )
        }
    }

    private fun mutateArchiveNotes(
        target: app.bookdock.android.model.BookArchiveTarget,
        onCommitted: (() -> Unit)? = null,
        write: suspend (BookDockServer?) -> Unit,
    ) {
        if (_state.value.archiveOwner != target || _state.value.archiveBookNotesBusy) return
        val generation = archiveGeneration
        val server = activeServer
        notesCache.remove(archiveBookKey(target))
        archiveBookNotesJob?.cancel()
        _state.update { it.copy(archiveBookNotesBusy = true, archiveBookNotesMutationError = null) }
        scope.launch {
            try {
                val failure = try {
                    write(server)
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e
                }
                if (generation != archiveGeneration || (!target.isDevice && server !== activeServer)) return@launch
                if (failure == null) onCommitted?.invoke()
                lastDeviceArchiveAllBooks = emptyList()
                listCache.clear()
                loadArchiveBookNotes(target)
                if (failure == null) refreshArchiveHome(allowDisk = false)
                if (failure != null) {
                    val message = localizedContext.loadFailureMessage(failure, R.string.archive_save_failed)
                    _state.update { it.copy(archiveBookNotesMutationError = message) }
                }
            } finally {
                if (generation == archiveGeneration) _state.update { it.copy(archiveBookNotesBusy = false) }
            }
        }
    }

    fun deleteArchiveBookMarks(
        target: app.bookdock.android.model.BookArchiveTarget,
        marks: List<app.bookdock.android.model.ReaderMark>,
        onCommitted: (() -> Unit)? = null,
    ) {
        val ids = _state.value.archiveBookMarks.mapTo(mutableSetOf()) { it.id }
        if (marks.isEmpty() || marks.any { it.id !in ids }) return
        mutateArchiveNotes(target, onCommitted) { server ->
            if (target.isDevice) {
                withContext(Dispatchers.IO) {
                    val records = app.bookdock.android.data.device.DeviceReadingRecords(vault, target.bookId)
                    if (marks.size == 1) records.deleteWithUndo(marks.first().id)
                    else records.batchDeleteWithUndo(marks.map { it.id })
                }
            } else {
                checkNotNull(server)
                for (mark in marks) {
                    if (server !== activeServer) throw CancellationException()
                    server.deleteMark(mark.id)
                }
            }
        }
    }

    internal fun editArchiveBookMark(
        mark: app.bookdock.android.model.ReaderMark,
        target: app.bookdock.android.model.BookArchiveTarget,
        imageStore: app.bookdock.android.ui.reader.IdeaImages? = null,
        onCommitted: (() -> Unit)? = null,
    ) {
        if (_state.value.archiveBookMarks.none { it.id == mark.id }) return
        mutateArchiveNotes(target, onCommitted) { server ->
            if (target.isDevice) {
                withContext(Dispatchers.IO) {
                    app.bookdock.android.data.device.DeviceReadingRecords(vault, target.bookId).edit(mark)
                }
            } else {
                uploadStagedIdeaImagesAndEdit(checkNotNull(server), target.bookId, mark, imageStore)
            }
        }
    }

    suspend fun loadIdeaSharingForEdit(
        bookId: String,
        revisionId: String?,
    ): app.bookdock.android.model.ReaderIdeaSharing? {
        val server = activeServer ?: return null
        if (bookId.isBlank()) return null
        return runCatching { server.ideaSharing(bookId, revisionId) }.getOrNull()
    }

    internal fun serverIdeaImages(bookId: String): app.bookdock.android.ui.reader.IdeaImages {
        val acc = _state.value.connectedAccount ?: activeServer?.account
        val bookKey = if (acc != null) {
            ReadingContent.Server(acc, bookId, null, "", "personal", "epub").bookKey
        } else {
            "reader.server.idea.$bookId"
        }
        return app.bookdock.android.ui.reader.IdeaImages(remoteStore.imageDirectory(bookKey)) { activeServer }
    }

    private suspend fun uploadStagedIdeaImagesAndEdit(
        server: app.bookdock.android.data.server.BookDockServer,
        bookId: String,
        mark: app.bookdock.android.model.ReaderMark,
        imageStore: app.bookdock.android.ui.reader.IdeaImages?,
    ): app.bookdock.android.model.ReaderMark {
        val rawImages = mark.images.orEmpty()
        val hasStaged = mark.type == app.bookdock.android.model.ReaderMarkType.NOTE &&
            imageStore != null &&
            bookId.isNotBlank() &&
            rawImages.any { it.url == null }
        if (!hasStaged) return server.editMark(mark)
        val draftId = java.util.UUID.randomUUID().toString()
        return try {
            val uploaded = rawImages.map { img ->
                if (img.url != null) img
                else server.uploadIdeaImage(bookId, mark.id, draftId, img, imageStore!!.file(img))
            }
            server.editMark(mark.copy(images = uploaded), draftId)
        } catch (error: Exception) {
            runCatching { server.cancelImageDraft(draftId) }
            throw error
        }
    }

    fun deleteArchiveBookReview(reviewId: String, target: app.bookdock.android.model.BookArchiveTarget) {
        if (_state.value.archiveBookReviews.none { it.id == reviewId && it.canDelete }) return
        mutateArchiveNotes(target) { server -> checkNotNull(server).deleteReview(reviewId) }
    }

    fun archiveNoteSortInitial() = prefs.loadNoteSort()

    fun saveArchiveNoteSort(sort: app.bookdock.android.model.BookNoteSort) {
        prefs.saveNoteSort(sort)
    }

    internal fun archiveIdeaImages(target: app.bookdock.android.model.BookArchiveTarget): app.bookdock.android.ui.reader.IdeaImages {
        val directory = if (target.isDevice) {
            vault.imageDirectory(target.bookId)
        } else {
            val acc = _state.value.connectedAccount ?: activeServer?.account
            val bookKey = if (acc != null) {
                ReadingContent.Server(acc, target.bookId, null, "", "personal", "epub").bookKey
            } else {
                "reader.server.archive.${target.bookId}"
            }
            remoteStore.imageDirectory(bookKey)
        }
        return app.bookdock.android.ui.reader.IdeaImages(directory) { activeServer }
    }

    fun setBookSummaryCards(
        order: List<app.bookdock.android.model.BookSummaryCard>,
        enabled: Set<app.bookdock.android.model.BookSummaryCard>,
    ) {
        val normalizedOrder = (order + app.bookdock.android.model.BookSummaryCard.DEFAULT_ORDER).distinct()
        val safeEnabled = enabled.ifEmpty { app.bookdock.android.model.BookSummaryCard.DEFAULTS }
        prefs.saveBookSummaryCardOrder(normalizedOrder)
        prefs.saveEnabledBookSummaryCards(safeEnabled)
        _state.update { it.copy(bookSummaryCardOrder = normalizedOrder, enabledBookSummaryCards = safeEnabled) }
    }

    fun resetBookSummaryCards() {
        setBookSummaryCards(
            app.bookdock.android.model.BookSummaryCard.DEFAULT_ORDER,
            app.bookdock.android.model.BookSummaryCard.DEFAULTS,
        )
    }

    fun loadMoreArchiveBookSessions(target: app.bookdock.android.model.BookArchiveTarget) {
        val detail = _state.value.archiveBookDetail
        if (_state.value.archiveOwner != target || target.isDevice || detail == null || detail.bookId != target.bookId || !detail.sessionsHasMore) return
        val cursor = detail.nextSessionCursor ?: return
        if (_state.value.archiveBookSessionsLoadingMore) return
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        val showHidden = _state.value.showsHiddenBooks
        _state.update { it.copy(archiveBookSessionsLoadingMore = true) }
        archivePageJob = scope.launch {
            try {
                val page = server.readingBookSessionsPage(target.bookId, cursor = cursor, limit = 50, showHidden = showHidden)
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                if (page.dataVersion != detail.dataVersion) {
                    loadArchiveDataDetail(target, _state.value.resolveBookByStableId(target.stableId))
                    return@launch
                }
                if (page.nextCursor == cursor) throw ServerException.InvalidResponse()
                _state.update { st ->
                    val current = st.archiveBookDetail
                    if (st.archiveOwner != target || current?.nextSessionCursor != cursor) st
                    else {
                        val merged = (current.sessions + page.items).distinctBy { it.id }
                        st.copy(
                            archiveBookDetail = current.copy(
                                sessions = merged,
                                nextSessionCursor = page.nextCursor,
                                sessionsHasMore = page.hasMore,
                            ),
                            archiveBookSessionsLoadingMore = false,
                        )
                    }
                }
                _state.value.archiveBookDetail?.takeIf { _state.value.archiveOwner == target }?.let { bookCache.put(archiveBookKey(target), it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(archiveBookSessionsLoadingMore = false) }
                showToast(localizedContext.loadFailureMessage(e, R.string.archive_load_failed))
            }
        }
    }

    suspend fun updateArchiveSession(
        target: app.bookdock.android.model.BookArchiveTarget,
        libraryBook: LibraryBookItem?,
        session: app.bookdock.android.model.ReadingSession,
        input: app.bookdock.android.model.ArchiveTimeInput,
    ): Result<Unit> = try {
        check(_state.value.archiveOwner == target)
        require(session.isEditable)
        require(input.validate())
        if (target.isDevice) {
            withContext(Dispatchers.IO) {
                val updated = input.toSession(
                    id = session.id,
                    bookId = session.bookId,
                    revisionId = session.revisionId,
                    source = session.source,
                    startCfi = session.startCfi,
                    endCfi = session.endCfi,
                    createdAtMs = session.createdAtMs,
                )
                vault.saveReadingSessionWithOverlapCheck(
                    session = updated,
                    excludeSessionId = session.id,
                )
            }
        } else {
            val server = activeServer ?: throw IllegalStateException(localizedContext.getString(R.string.archive_load_failed))
            server.updateReadingSession(session.id, input)
        }
        loadArchiveDataDetail(target, libraryBook)
        refreshArchive()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun updateArchiveCompletionDate(
        target: app.bookdock.android.model.BookArchiveTarget,
        libraryBook: LibraryBookItem?,
        completion: app.bookdock.android.model.ReadingCompletion,
        completedAtMs: Long,
    ): Result<Unit> = try {
        check(_state.value.archiveOwner == target)
        if (target.isDevice) {
            withContext(Dispatchers.IO) {
                vault.saveReadingCompletion(completion.copy(completedAt = completedAtMs))
            }
        } else {
            val server = activeServer ?: throw IllegalStateException(localizedContext.getString(R.string.archive_load_failed))
            server.updateReadingCompletion(completion.id, completedAtMs)
        }
        loadArchiveDataDetail(target, libraryBook)
        refreshArchive()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** Clears archive data in scope (time / notes / all); returns whether any archive data remains. */
    suspend fun exportArchiveData(
        scope: app.bookdock.android.model.ArchiveScope,
        format: app.bookdock.android.model.ArchiveExportFormat,
        useInstance: Boolean,
        bookId: String? = null,
        importedId: String? = null,
        language: String,
    ): Pair<java.io.File, String> {
        val jsonPayload = if (useInstance) {
            val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
            server.archiveDataExport(scope = scope, bookId = bookId)
        } else {
            withContext(Dispatchers.IO) {
                val allDevice = vault.listBooks(includeHidden = true) + vault.listTrashedBooks()
                val imported = deviceHistoryImport.entries()
                app.bookdock.android.data.device.ArchiveTransfer.buildDeviceExportJson(
                    books = allDevice,
                    importedEntries = imported,
                    marksForBook = { id -> vault.listMarks(id) },
                    reviewForBook = { id -> vault.getBookReview(id) },
                    sessionsForBook = { id -> vault.listReadingSessions(id) },
                    mountedForBook = vault::getMountedArchiveDurations,
                    scope = scope,
                    bookId = bookId,
                    importedId = importedId,
                )
            }
        }
        return app.bookdock.android.data.device.ArchiveTransfer.writeExportFile(
            cacheDir = appContext.cacheDir,
            jsonPayload = jsonPayload,
            scope = scope,
            format = format,
            language = language,
            formatViaBridge = themeCatalogBridge::formatArchive,
        )
    }

    suspend fun fetchWeReadSkillConfigured(): Boolean {
        val account = _state.value.connectedAccount
        if (metadataSourceOwner.usesDeviceKey(
                app.bookdock.android.data.device.DeviceMetadataCredentials.PROVIDER_WEREAD,
                account,
            )
        ) {
            return true
        }
        val server = activeServer ?: return false
        if (account == null) return false
        return runCatching {
            val cfg = server.cachedMetadataConfiguration()
            if (activeServer === server && _state.value.connectedAccount == account) cfg.weread else false
        }.getOrDefault(false)
    }

    suspend fun verifyWeReadSession(usingServer: Boolean): app.bookdock.android.model.WeReadSessionStatus {
        return if (usingServer) {
            val server = activeServer ?: return app.bookdock.android.model.WeReadSessionStatus(false, valid = false)
            runCatching { server.weReadSessionStatus() }
                .getOrElse { app.bookdock.android.model.WeReadSessionStatus(false, valid = false) }
        } else {
            deviceWeReadImport.verifySession()
        }
    }

    suspend fun disconnectWeReadSession(usingServer: Boolean) {
        if (usingServer) {
            activeServer?.disconnectWeReadSession()
        } else {
            deviceWeReadImport.disconnectSession()
        }
    }

    suspend fun previewLegadoImport(
        zipFile: java.io.File,
        scope: app.bookdock.android.model.ArchiveScope,
        usingServer: Boolean,
    ): Pair<app.bookdock.android.model.ArchiveImportPreview?, app.bookdock.android.data.device.DeviceHistoryImport.Preview?> {
        return if (usingServer) {
            val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
            server.previewLegadoImport(zipFile, scope) to null
        } else {
            null to app.bookdock.android.data.device.ThemePackageBridge.readLegado(appContext, zipFile, nativeDomainBridge)
        }
    }

    suspend fun fetchWeReadCatalog(
        channel: app.bookdock.android.model.WeReadImportChannel,
        usingServer: Boolean,
    ): Pair<app.bookdock.android.model.ArchiveImportPreview, app.bookdock.android.data.device.DeviceWeReadImport.Catalog?> {
        return if (usingServer) {
            val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
            server.weReadImportBooks(channel, app.bookdock.android.model.ArchiveScope.ALL) to null
        } else {
            val catalog = deviceWeReadImport.fetchBookList(channel)
            catalog.preview to catalog
        }
    }

    suspend fun importServerReadingHistory(
        source: app.bookdock.android.model.ReadingImportSource,
        weReadChannel: app.bookdock.android.model.WeReadImportChannel,
        scope: app.bookdock.android.model.ArchiveScope,
        existingPreviewId: String?,
        legadoFile: java.io.File?,
        bookKeys: List<String>,
        expectedAccount: ServerAccount,
    ): Pair<app.bookdock.android.model.ArchiveImportPreview?, app.bookdock.android.model.ReadingImportResult> {
        val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
        if (_state.value.connectedAccount != expectedAccount) {
            throw ServerException.Api(403, "FORBIDDEN", "Account changed")
        }
        var refreshedPreview: app.bookdock.android.model.ArchiveImportPreview? = null
        var previewId = existingPreviewId
        if (previewId == null) {
            if (source == app.bookdock.android.model.ReadingImportSource.WEREAD) {
                val p = server.previewWeReadImport(weReadChannel, scope, bookKeys)
                previewId = p.previewId
            } else if (legadoFile != null) {
                val p = server.previewLegadoImport(legadoFile, scope)
                refreshedPreview = p
                previewId = p.previewId
            }
        }
        val finalPreviewId = previewId ?: throw IllegalStateException(localizedContext.getString(R.string.archive_load_failed))
        val result = server.importReadingHistory(source, finalPreviewId, bookKeys)
        invalidateArchiveReads(discard = false)
        refreshArchive()
        return refreshedPreview to result
    }

    suspend fun applyDeviceHistoryEntries(
        preview: app.bookdock.android.data.device.DeviceHistoryImport.Preview,
        selectedIds: Set<String>,
        scope: app.bookdock.android.model.ArchiveScope,
    ): Int {
        val changed = withContext(Dispatchers.IO) {
            deviceHistoryImport.apply(preview, selectedIds, scope)
        }
        invalidateArchiveReads(discard = false)
        refreshArchive()
        return changed
    }

    suspend fun fetchImportedCoverBytes(rawUrl: String): ByteArray? {
        val server = activeServer
        val needsProxy = rawUrl.contains("_parsecover") || rawUrl.contains("qq.com") || rawUrl.contains("myqcloud.com")
        return if (needsProxy && server != null) {
            server.fetchArchiveCover("", rawUrl)
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    java.net.URL(rawUrl).openStream().use { it.readBytes() }
                }.getOrNull()
            }
        }
    }

    suspend fun startServerWeReadLogin(): app.bookdock.android.model.WeReadLoginStart {
        val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
        return server.startWeReadLogin()
    }

    suspend fun pollServerWeReadLogin(id: String): app.bookdock.android.model.WeReadLoginStatus {
        val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
        return server.weReadLoginStatus(id)
    }

    suspend fun cancelServerWeReadLogin(id: String) {
        activeServer?.cancelWeReadLogin(id)
    }

    suspend fun searchLocatorTargets(
        query: String,
        isLocal: Boolean,
        excludeArchiveId: String?,
    ): List<LibraryBookItem> {
        val q = query.trim().lowercase()
        return if (isLocal) {
            withContext(Dispatchers.IO) {
                vault.listBooks(includeHidden = true)
                    .filter { book ->
                        book.deletedAtMs == null && !book.removeReadingData && book.format in setOf("epub", "txt") &&
                            (q.isEmpty() || book.title.lowercase().contains(q) || book.displayAuthor?.lowercase()?.contains(q) == true)
                    }
                    .map { LibraryBookItem.Device(it) }
            }
        } else {
            val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
            val (books, _) = server.listPersonalBooks(page = 1, pageSize = 50, search = query.trim())
            books.filter { it.id != excludeArchiveId }.map { LibraryBookItem.Server(it) }
        }
    }

    suspend fun computeLocatorReport(
        archiveId: String,
        target: LibraryBookItem,
        isLocal: Boolean,
    ): Pair<app.bookdock.android.model.ArchiveLocatorReport, app.bookdock.android.data.device.LocalArchiveMount.Preview?> {
        return if (isLocal) {
            val device = (target as? LibraryBookItem.Device)?.book
                ?: throw IllegalArgumentException("Expected device book target")
            val preview = app.bookdock.android.data.device.LocalArchiveMount.report(
                context = appContext,
                vault = vault,
                historyImport = deviceHistoryImport,
                entryId = archiveId,
                targetBookId = device.id,
            )
            preview.toUiReport() to preview
        } else {
            val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
            val targetBookId = when (target) {
                is LibraryBookItem.Device -> target.book.id
                is LibraryBookItem.Server -> target.book.id
            }
            val report = server.archiveLocatorReport(archiveId, targetBookId)
            report to null
        }
    }

    suspend fun mountArchiveTarget(
        archiveId: String,
        targetBookId: String,
        report: app.bookdock.android.model.ArchiveLocatorReport,
        localPreview: app.bookdock.android.data.device.LocalArchiveMount.Preview?,
        isLocal: Boolean,
    ) {
        if (isLocal) {
            val preview = localPreview ?: throw IllegalStateException("Missing local mount preview")
            withContext(Dispatchers.IO) {
                app.bookdock.android.data.device.LocalArchiveMount.mount(vault, deviceHistoryImport, preview)
            }
        } else {
            val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
            val mountedId = server.mountArchive(archiveId, targetBookId, report.previewVersion)
            if (mountedId != targetBookId) throw ServerException.InvalidResponse()
        }
        invalidateArchiveReads(discard = true)
        resetArchiveDetail()
        refreshArchive()
    }

    suspend fun clearArchiveData(
        target: app.bookdock.android.model.BookArchiveTarget,
        scope: String,
    ): Result<Boolean> = try {
        ResidentReaderSlot.release()
        require(scope in setOf("notes", "time", "all"))
        check(_state.value.archiveOwner == target)
        val generation = archiveGeneration
        val account = _state.value.connectedAccount
        val server = activeServer
        val key = if (target.isDevice) "reader.device." + target.bookId
            else "reader.server." + requireNotNull(account).scopeKey + "." + target.bookId
        val lock = if (target.isDevice) timerSettlement else timerUploads
        val remaining = lock.withLock {
            check(generation == archiveGeneration)
            withContext(kotlinx.coroutines.NonCancellable) {
                val remains = if (target.isDevice && target.imported) {
                    withContext(Dispatchers.IO) {
                        deviceHistoryImport.clear(target.bookId, app.bookdock.android.model.ArchiveScope.fromRaw(scope))
                    }
                } else if (target.isDevice) {
                    withContext(Dispatchers.IO) { vault.clearBookArchive(target.bookId, scope) }
                } else {
                    check(server != null && server === activeServer && account == _state.value.connectedAccount)
                    server.deleteBookArchive(target.bookId, scope)
                }
                if (scope != "notes") {
                    if (readingTimerContent?.bookKey == key) {
                        releaseTimerClaim()
                        readingTimer.loadDraft(null)
                        readingTimerContent = null
                    }
                    val drafts = loadStoredTimerDrafts()
                    prefs.manualDrafts().filter { it.key == key }.forEach { prefs.removeManualDraft(it.timer.id) }
                    drafts.values.removeAll { it.key == key }
                    saveStoredTimerDrafts(drafts)
                    if (!target.isDevice && account != null) {
                        val pending = app.bookdock.android.reader.decodePendingServerSessions(prefs.loadPendingSessionUploadsJson())
                        pending.removeAll { it.belongsTo(account) && it.session.bookId == target.bookId }
                        prefs.savePendingSessionUploadsJson(app.bookdock.android.reader.encodePendingServerSessions(pending))
                    }
                }
                remains
            }
        }
        if (!target.isDevice && (server !== activeServer || account != _state.value.connectedAccount)) throw CancellationException()
        if (generation != archiveGeneration) throw CancellationException()
        resetArchiveDetail()
        lastDeviceArchiveAllBooks = emptyList()
        refreshArchive()
        Result.success(remaining)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    fun openBookAtCfi(item: LibraryBookItem, cfi: String, revisionId: String?) {
        openBook(item, overrideCfi = cfi, expectedRevisionId = revisionId)
    }

    suspend fun addRetroactiveReadingTime(
        item: LibraryBookItem,
        input: app.bookdock.android.model.ArchiveTimeInput,
        requestId: String = java.util.UUID.randomUUID().toString(),
    ): Result<Unit> {
        return try {
            require(input.validate())
            val session = input.toSession(
                id = requestId,
                bookId = when (item) {
                    is LibraryBookItem.Device -> item.book.id
                    is LibraryBookItem.Server -> item.book.id
                },
                revisionId = when (item) {
                    is LibraryBookItem.Device -> item.book.contentRevision
                    is LibraryBookItem.Server -> item.book.revisionId
                },
                source = "retroactive",
            )
            when (item) {
                is LibraryBookItem.Device -> withContext(Dispatchers.IO) {
                    val completion = if (input.finished) {
                        val completedAt = session.endedAt ?: runCatching {
                            java.time.LocalDate.parse(input.date)
                                .atStartOfDay(java.time.ZoneId.of(input.timezone))
                                .plusHours(12)
                                .toInstant()
                                .toEpochMilli()
                        }.getOrDefault(System.currentTimeMillis())
                        app.bookdock.android.model.ReadingCompletion(
                            id = java.util.UUID.randomUUID().toString(),
                            bookId = item.book.id,
                            completedAt = completedAt,
                        )
                    } else {
                        null
                    }
                    vault.saveReadingSessionWithOverlapCheck(
                        session = session,
                        replaceSessionIds = input.replaceSessionIds.toSet(),
                        completion = completion,
                    )
                }
                is LibraryBookItem.Server -> {
                    val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
                    val account = _state.value.connectedAccount ?: return Result.failure(ServerException.InvalidAddress())
                    server.addReadingSession(
                        session = session,
                        expectedUserId = account.userId,
                        finished = input.finished,
                        replaceSessionIds = input.replaceSessionIds,
                    )
                }
            }
            if (input.finished) setReadStatus(item, app.bookdock.android.model.ReaderReadStatus.FINISHED)
            _state.value.archiveOwner?.takeIf { it.stableId == item.stableId }?.let { loadArchiveDataDetail(it, item) }
            refreshArchive()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteArchiveSession(item: LibraryBookItem, sessionId: String): Result<Unit> = try {
        when (item) {
            is LibraryBookItem.Device -> withContext(Dispatchers.IO) { vault.deleteReadingSession(item.book.id, sessionId) }
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
                server.deleteReadingSession(sessionId)
            }
        }
        _state.value.archiveOwner?.takeIf { it.stableId == item.stableId }?.let { loadArchiveDataDetail(it, item) }
        refreshArchive()
        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun addArchiveCompletion(item: LibraryBookItem, completedAtMs: Long): Result<Unit> = try {
        when (item) {
            is LibraryBookItem.Device -> withContext(Dispatchers.IO) {
                vault.saveReadingCompletion(
                    app.bookdock.android.model.ReadingCompletion(
                        id = java.util.UUID.randomUUID().toString(),
                        bookId = item.book.id,
                        completedAt = completedAtMs,
                    ),
                )
            }
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
                server.addReadingCompletion(item.book.id, completedAtMs)
            }
        }
        _state.value.archiveOwner?.takeIf { it.stableId == item.stableId }?.let { loadArchiveDataDetail(it, item) }
        refreshArchive()
        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun deleteArchiveCompletion(item: LibraryBookItem, completionId: String): Result<Unit> = try {
        when (item) {
            is LibraryBookItem.Device -> withContext(Dispatchers.IO) { vault.deleteReadingCompletion(item.book.id, completionId) }
            is LibraryBookItem.Server -> {
                val server = activeServer ?: return Result.failure(ServerException.InvalidAddress())
                server.deleteReadingCompletion(completionId)
            }
        }
        _state.value.archiveOwner?.takeIf { it.stableId == item.stableId }?.let { loadArchiveDataDetail(it, item) }
        refreshArchive()
        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(e)
    }

    fun onAppForegrounded() {
        appForegrounded = true
        nextUploadRetryAtMs = 0L
        ensureTimerLoop()
        if (rootTab == RootTab.ARCHIVE) refreshArchiveHome(allowDisk = false)
        scheduleReaderWarmup()
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        visibleRefreshJob?.cancel()
        visibleRefreshJob = scope.launch { refreshConnectedReading(server, account) }
    }

    private suspend fun refreshConnectedReading(server: BookDockServer, account: ServerAccount): Boolean {
        if (activeServer !== server || _state.value.connectedAccount != account) return false
        val retryWrites = try {
            (flushPendingWrites(server, account)?.pendingCount ?: 0) > 0
        } catch (e: ServerException.Transport) {
            true
        } catch (e: ServerException.Api) {
            e.httpStatus in 500..599
        } catch (_: IOException) {
            false
        }
        if (activeServer !== server || _state.value.connectedAccount != account) return false
        resumeReadingOrders(account)
        if (!appForegrounded) return retryWrites
        val reader = _state.value.activeReader
        if (reader == null) {
            val retryCatalog = refreshVisibleLibrary(server, account)
            return retryWrites || retryCatalog
        }
        val content = reader.content as? ReadingContent.Server ?: return retryWrites
        if (content.account != account || reader.source == null || !reader.ready) return retryWrites
        val retryReader = refreshOpenServerReader(server, account, content, reader.generation)
        return retryWrites || retryReader
    }

    private suspend fun refreshOpenServerReader(
        server: BookDockServer,
        account: ServerAccount,
        content: ReadingContent.Server,
        generation: Long,
    ): Boolean {
        val request = readerRevalidation?.takeIf { it.isActive } ?: OpenReaderRevalidation(
            scope.async {
                revalidateServerReaderInBackground(server, account, generation, content.bookId, content.revisionId)
            },
        ).also { readerRevalidation = it }
        return request.await()
    }

    private suspend fun revalidateServerReaderInBackground(
        server: BookDockServer,
        account: ServerAccount,
        generation: Long,
        bookId: String,
        revisionId: String,
    ): Boolean {
        try {
            val requestedAt = System.currentTimeMillis()
            val newer = remoteStore.revalidateOpenBook(
                server = server,
                account = account,
                bookId = bookId,
                openRevisionId = revisionId,
            )
            if (activeServer === server && _state.value.connectedAccount == account) {
                _state.update { st ->
                    if (st.activeReader?.generation != generation || !st.activeReader.offlineMode) st
                    else st.copy(activeReader = st.activeReader.copy(offlineMode = false))
                }
                if (newer != null) {
                    queueRemotePosition(generation, newer, requestedAt)
                    updateReadingProjection(account)
                }
                if (_state.value.activeReader?.generation == generation) {
                    try {
                        remoteStore.refreshMarks(server, account, bookId)
                    } catch (_: ServerException.Transport) {
                        return true
                    } catch (e: ServerException.Api) {
                        return e.httpStatus in 500..599
                    }
                }
            }
            return false
        } catch (e: ServerException.Api) {
            if (activeServer !== server || _state.value.activeReader?.generation != generation) return false
            if (e.code == "READER_REVISION_CHANGED") {
                showToast(localizedContext.getString(R.string.reader_new_revision_toast))
            } else if (e.isUnauthorized || e.isPermissionOrMissing) {
                if (e.isPermissionOrMissing) {
                    releaseTemporaryReaderFile()
                    updateReadingProjection(account)
                }
                _state.update { st ->
                    if (st.activeReader?.generation != generation) st
                    else st.copy(activeReader = st.activeReader.copy(
                        source = st.activeReader.source.takeUnless { e.isPermissionOrMissing },
                        openError = formatServerError(e),
                    ))
                }
            }
            return e.httpStatus in 500..599
        } catch (_: ServerException.Transport) {
            return true
        } catch (_: IOException) {
            return false
        }
    }

    private fun queueRemotePosition(generation: Long, progress: ReadingProgress, requestedAt: Long) {
        val updatedAt = progress.updatedAtMs ?: return
        _state.update { state ->
            val reader = state.activeReader?.takeIf { it.generation == generation } ?: return@update state
            val previous = maxOf(reader.displayedProgressVersion ?: 0L, reader.pendingRemoteSync?.progress?.updatedAtMs ?: 0L)
            if (updatedAt <= previous) return@update state
            if (progress.revisionId != null && progress.revisionId != reader.content.revisionId &&
                progress.positionFallback?.revisionId != reader.content.revisionId
            ) return@update state
            state.copy(activeReader = reader.copy(pendingRemoteSync = RemotePositionUpdate(progress, requestedAt)))
        }
    }

    fun onAppBackgrounded() {
        appForegrounded = false
        timerBody.discardJump()
        pauseAndFlushReadingTimer()
        stopReaderWarmup()
        readerRevalidation?.cancel()
        visibleRefreshJob?.cancel()
        val pendingDeviceSave = lastDeviceProgressSaveJob
        val pendingSave = lastServerProgressSaveJob
        scope.launch {
            pendingDeviceSave?.join()
            pendingSave?.join()
            scheduleWidgetSnapshotSync(immediate = true)
        }
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        debouncedFlushJob?.cancel()
        scope.launch {
            pendingSave?.join()
            runCatching { flushPendingWrites(server, account) }
        }
    }

    fun currentServer(account: ServerAccount): BookDockServer? =
        activeServer?.takeIf { it.account == account && _state.value.connectedAccount == account }

    val dictionaryExportDir: java.io.File
        get() = java.io.File(appContext.cacheDir, "dictionary-exports")

    fun dictionaryGateway(account: ServerAccount?): app.bookdock.android.data.device.DictionaryServerGateway? {
        if (account == null) return null
        val server = currentServer(account) ?: return null
        val isOwner = _state.value.accountProfile?.role == "owner"
        val allowUpload = _state.value.instanceInfo?.allowUserResourceUpload
        return server.dictionaryGateway(isOwner, allowUpload)
    }

    fun createDictionaryStore(account: ServerAccount?): app.bookdock.android.data.device.DictionaryStore {
        val root = java.io.File(appContext.filesDir, "dictionaries")
        val gateway = dictionaryGateway(account)
        return app.bookdock.android.data.device.DictionaryStore(
            rootDir = root,
            prefs = app.bookdock.android.data.device.AndroidDictionaryPrefsAccess(prefs),
            server = gateway,
            engineFactory = { source -> app.bookdock.android.data.device.DictionaryEngine(appContext, source) },
            currentAccountProvider = { _state.value.connectedAccount },
        )
    }

    fun schedulePendingFlush(account: ServerAccount) {
        if (currentServer(account) != null) scheduleDebouncedFlush()
    }

    private fun scheduleDebouncedFlush() {
        debouncedFlushJob?.cancel()
        debouncedFlushJob = scope.launch {
            delay(700L)
            val server = activeServer ?: return@launch
            val account = _state.value.connectedAccount ?: return@launch
            scope.launch { runCatching { flushPendingWrites(server, account) } }
        }
    }

    private suspend fun flushPendingWrites(server: BookDockServer, account: ServerAccount): SyncStatusSummary? {
        if (activeServer !== server || _state.value.connectedAccount != account) return null
        val requestedAt = System.currentTimeMillis()
        val reconciled = try {
            remoteStore.flushPending(server, account) {
                activeServer === server && _state.value.connectedAccount == account
            }
        } catch (e: ServerException.SyncUnsupported) {
            if (activeServer === server) showToast(localizedContext.getString(R.string.error_sync_unsupported))
            return null
        } finally {
            if (activeServer === server && _state.value.connectedAccount == account) {
                updateReadingProjection(account)
            }
        }
        if (activeServer !== server || _state.value.connectedAccount != account) return null
        val active = _state.value.activeReader
        if (active != null && active.content is ReadingContent.Server && active.content.account == account) {
            val synced = reconciled[active.content.bookId]
            if (synced != null) {
                queueRemotePosition(active.generation, synced, requestedAt)
            } else {
                val acknowledged = remoteStore.acknowledgedProgressVersion(
                    account, active.content.bookId, active.content.revisionId,
                )
                if (acknowledged != null && active.pendingRemoteSync == null) {
                    _state.update { st ->
                        if (st.activeReader?.generation != active.generation) st
                        else st.copy(
                            activeReader = st.activeReader.copy(
                                displayedProgressVersion = maxOf(st.activeReader.displayedProgressVersion ?: 0L, acknowledged)
                            )
                        )
                    }
                }
            }
        }
        return _state.value.syncStatus
    }

    private fun updateReadingProjection(account: ServerAccount) {
        val summary = remoteStore.getSyncStatus(account)
        val localProgress = remoteStore.localCatalogProgress(account)
        val downloaded = remoteStore.downloadedBookIds(account)
        if (localProgress != _state.value.localServerProgress) catalogReadingChanges++
        _state.update {
            it.copy(syncStatus = summary, localServerProgress = localProgress, downloadedBookIds = downloaded)
        }
    }

    fun notifyLocalFontsChanged() {
        _state.update { it.copy(readerThemeGeneration = it.readerThemeGeneration + 1) }
    }

    private suspend fun refreshAccountReaderTheme(server: BookDockServer, account: ServerAccount) {
        readerThemeWrites.withLock {
            if (activeServer !== server || _state.value.connectedAccount != account) return
            val current = _state.value.accountReaderTheme
            val (refreshed, fontsFetched) = try {
                server.readerThemeWithStatus(current)
            } catch (e: ServerException) {
                if (e.isTransportFailure) return
                if (e is ServerException.Api && e.httpStatus == 401) return
                null to false
            }
            if (activeServer !== server || _state.value.connectedAccount != account) return
            // Only prune offline copies when `/fonts` actually succeeded, matching iOS.
            if (fontsFetched && refreshed != null) {
                withContext(Dispatchers.IO) {
                    readingResources.discardUnavailableAccountFonts(account, refreshed.availableFonts.toSet())
                }
            }
            prefs.saveAccountTheme(account, refreshed)
            _state.update { it.copy(accountReaderTheme = refreshed, readerThemeGeneration = it.readerThemeGeneration + 1) }
        }
    }

    suspend fun importDeviceFont(uri: Uri): app.bookdock.android.data.device.DeviceReadingFont {
        val entry = readingResources.importDeviceFont(uri)
        notifyLocalFontsChanged()
        return entry
    }

    private fun resumeReadingOrders(account: ServerAccount) {
        readingOrderSync.resumeIfDue(
            key = app.bookdock.android.data.ReadingOrderSync.key(account.scopeKey, "fonts"),
            immediately = false,
            write = ::updateAccountFontOrder,
        )
        for (kind in app.bookdock.android.model.ReaderThemeLibraryHelper.ALL_KINDS) {
            readingOrderSync.resumeIfDue(
                key = app.bookdock.android.data.ReadingOrderSync.key(account.scopeKey, kind),
                immediately = false,
                write = { ids -> reorderAccountThemes(kind, ids) },
            )
        }
        readingOrderSync.resumeIfDue(
            key = app.bookdock.android.data.ReadingOrderSync.key(account.scopeKey, app.bookdock.android.data.device.RuleResource.TOC.wire),
            immediately = false,
            write = { ids ->
                val server = activeServer?.takeIf { it.account == account }
                    ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
                val updated = server.reorderTocRules(ids)
                readingRules.saveCatalogJson(
                    app.bookdock.android.data.device.RuleResource.TOC,
                    account,
                    org.json.JSONArray().apply { updated.forEach { put(it.toJson()) } },
                )
            },
        )
        readingOrderSync.resumeIfDue(
            key = app.bookdock.android.data.ReadingOrderSync.key(account.scopeKey, app.bookdock.android.data.device.RuleResource.REPLACEMENTS.wire),
            immediately = false,
            write = { ids ->
                val server = activeServer?.takeIf { it.account == account }
                    ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
                val updated = server.reorderReplacements(ids)
                readingRules.saveCatalogJson(
                    app.bookdock.android.data.device.RuleResource.REPLACEMENTS,
                    account,
                    org.json.JSONArray().apply { updated.forEach { put(it.toJson()) } },
                )
            },
        )
    }

    suspend fun copyDeviceFontToAccount(localId: String, account: ServerAccount): String = withContext(Dispatchers.IO) {
        val state = _state.value
        val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        if (state.connectedAccount != account || server.account != account) {
            throw ServerException.Api(403, "FORBIDDEN", null)
        }
        val font = readingResources.deviceFonts().firstOrNull { it.id == localId }
            ?: throw IOException("Font not found")
        val uploaded = server.uploadFont(readingResources.fontFile(font.id), font.filename, font.mime)
        if (activeServer !== server || _state.value.connectedAccount != account) {
            throw ServerException.Api(403, "FORBIDDEN", null)
        }
        val current = _state.value.accountReaderTheme ?: ReaderThemeSource()
        val updated = current.copy(
            availableFonts = (current.availableFonts + uploaded.id).distinct(),
            availableFontNames = current.availableFontNames + (uploaded.id to uploaded.family),
            ownedAccountFontIDs = current.ownedAccountFontIDs + uploaded.id,
            instanceFontIDs = if (uploaded.scope == "instance") {
                current.instanceFontIDs + uploaded.id
            } else {
                current.instanceFontIDs
            },
        )
        prefs.saveAccountTheme(account, updated)
        _state.update { it.copy(accountReaderTheme = updated, readerThemeGeneration = it.readerThemeGeneration + 1) }
        uploaded.id
    }

    suspend fun uploadDeviceFont(localId: String): String = withContext(Dispatchers.IO) {
        val state = _state.value
        val account = state.connectedAccount ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val isOwner = state.accountProfile?.role == "owner"
        val allowUpload = isOwner || (state.accountReaderTheme?.allowUserResourceUpload ?: true)
        if (!allowUpload) {
            throw ServerException.Api(403, "FORBIDDEN", "Reading resource uploads are disabled by the instance owner")
        }
        val uploadedId = copyDeviceFontToAccount(localId, account)
        if (activeServer !== server || _state.value.connectedAccount != account) {
            throw ServerException.Api(403, "FORBIDDEN", null)
        }
        readingResources.rememberFontUpload(
            localId = localId,
            reference = app.bookdock.android.data.device.AccountReadingResourceRef(
                instance = account.instanceUrl,
                userId = account.userId,
                id = uploadedId,
            ),
        )
        prefs.replaceFontInOrder(localId, uploadedId)
        uploadedId
    }

    suspend fun deleteFonts(ids: List<String>) = withContext(Dispatchers.IO) {
        val deviceIds = ids.filter { it.startsWith("device-") }.toSet()
        val remoteIds = ids.filterNot { it.startsWith("device-") || it == app.bookdock.android.model.ReaderFontOption.SYSTEM_FONT_ID }
        val state = _state.value
        val account = state.connectedAccount
        val server = activeServer
        // Delete remote fonts first so a remote failure never destroys local-only fonts prematurely, matching iOS.
        if (remoteIds.isNotEmpty()) {
            if (account == null || server == null) {
                throw ServerException.Api(401, "UNAUTHORIZED", null)
            }
            var current = _state.value.accountReaderTheme ?: ReaderThemeSource()
            for (id in remoteIds) {
                server.deleteFont(id)
                if (activeServer !== server || _state.value.connectedAccount != account) {
                    throw kotlinx.coroutines.CancellationException("Account changed during font deletion")
                }
                readingResources.clearAccountFontCopy(account, id)
                val cacheFile = File(appContext.cacheDir, "ReaderAppearance/${account.scopeKey}/${sha256Hex("font/$id")}")
                cacheFile.delete()
                current = current.copy(
                    availableFonts = current.availableFonts.filterNot { it == id },
                    availableFontNames = current.availableFontNames - id,
                    ownedAccountFontIDs = current.ownedAccountFontIDs - id,
                    instanceFontIDs = current.instanceFontIDs - id,
                    hiddenFontIDs = current.hiddenFontIDs - id,
                    fontPreferences = current.fontPreferences - id,
                )
                prefs.saveAccountTheme(account, current)
                _state.update { it.copy(accountReaderTheme = current, readerThemeGeneration = it.readerThemeGeneration + 1) }
            }
        }
        if (deviceIds.isNotEmpty()) {
            readingResources.removeDeviceFonts(deviceIds)
            deviceIds.forEach { prefs.clearDeviceFontPreferences(it) }
            notifyLocalFontsChanged()
        }
    }

    suspend fun updateAccountFontPreference(
        id: String,
        displayName: String? = null,
        enabled: Boolean? = null,
        scope: String? = null,
    ) = withContext(Dispatchers.IO) {
        val state = _state.value
        val account = state.connectedAccount ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val result = server.updateFontPreference(
            id = id,
            displayName = displayName,
            enabled = enabled,
            scope = scope,
            onScopeSaved = { savedScope ->
                if (activeServer === server && _state.value.connectedAccount == account) {
                    val snapshot = _state.value.accountReaderTheme ?: ReaderThemeSource()
                    val patched = snapshot.copy(
                        instanceFontIDs = when (savedScope) {
                            "instance" -> snapshot.instanceFontIDs + id
                            "user" -> snapshot.instanceFontIDs - id
                            else -> snapshot.instanceFontIDs
                        },
                    )
                    prefs.saveAccountTheme(account, patched)
                    _state.update { it.copy(accountReaderTheme = patched, readerThemeGeneration = it.readerThemeGeneration + 1) }
                }
            },
        )
        if (activeServer !== server || _state.value.connectedAccount != account) {
            throw kotlinx.coroutines.CancellationException("Account changed during font preference update")
        }
        val current = _state.value.accountReaderTheme ?: ReaderThemeSource()
        val nextPrefs = result.savedPreferences ?: current.fontPreferences
        val nextHidden = nextPrefs.filterValues { it.enabled == false }.keys
        val nextInstance = when (result.savedScope) {
            "instance" -> current.instanceFontIDs + id
            "user" -> current.instanceFontIDs - id
            else -> current.instanceFontIDs
        }
        val updated = current.copy(
            fontPreferences = nextPrefs,
            hiddenFontIDs = nextHidden,
            instanceFontIDs = nextInstance,
        )
        prefs.saveAccountTheme(account, updated)
        _state.update { it.copy(accountReaderTheme = updated, readerThemeGeneration = it.readerThemeGeneration + 1) }
    }

    suspend fun updateAccountFontOrder(ids: List<String>) {
        val state = _state.value
        val account = state.connectedAccount ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        server.updateFontOrder(ids)
        if (activeServer !== server || _state.value.connectedAccount != account) return
        val current = _state.value.accountReaderTheme ?: ReaderThemeSource()
        val updated = current.copy(accountFontOrder = ids)
        prefs.saveAccountTheme(account, updated)
        _state.update { it.copy(accountReaderTheme = updated, readerThemeGeneration = it.readerThemeGeneration + 1) }
    }

    suspend fun exportFontsToShareFile(
        fonts: List<app.bookdock.android.model.ReaderFontOption>,
    ): File = withContext(Dispatchers.IO) {
        val exportDir = File(appContext.cacheDir, "font-exports")
        val state = _state.value
        val account = state.connectedAccount
        val server = activeServer
        val deviceFiles = mutableListOf<Pair<String, File>>()
        val remoteIds = mutableListOf<String>()
        for (font in fonts) {
            if (font.isDevice) {
                val entry = readingResources.deviceFonts().firstOrNull { it.id == font.id } ?: continue
                val file = readingResources.fontFile(entry.id)
                if (file.isFile) deviceFiles.add(entry.filename to file)
            } else if (font.isServer) {
                remoteIds.add(font.id)
            }
        }
        if (remoteIds.isEmpty()) {
            return@withContext readingResources.exportFontsToShareFile(deviceFiles)
        }
        if (server == null || account == null) {
            throw ServerException.Api(401, "UNAUTHORIZED", null)
        }
        if (deviceFiles.isEmpty()) {
            return@withContext server.downloadFontExport(remoteIds, exportDir).second
        }
        val combined = deviceFiles.toMutableList()
        for (id in remoteIds) {
            combined.add(server.downloadFontExport(listOf(id), exportDir))
        }
        readingResources.exportFontsToShareFile(combined)
    }

    // --- Reading Theme CRUD / Transfer / Package Import-Export (mirroring iOS ReadingScreen+Theme.swift) ---

    fun hasUndoThemeDeletion(): Boolean {
        val undo = lastThemeDeletion ?: return false
        return !undo.isEmpty && undo.account == _state.value.connectedAccount
    }

    suspend fun loadThemeImageBytes(id: String): ByteArray? = withContext(Dispatchers.IO) {
        loadReaderThemeResource(_state.value.connectedAccount, "image", id, cacheOnly = false)?.bytes
    }

    suspend fun importThemePackage(uri: Uri) {
        app.bookdock.android.data.device.ThemePackageBridge.importPackage(
            context = appContext,
            uri = uri,
            store = readingResources,
            normalizeLegacy = { raw -> kotlinx.coroutines.runBlocking { themeCatalogBridge.normalizeThemeLibrary(raw) } },
        )
        notifyLocalFontsChanged()
    }

    suspend fun exportThemePackage(keys: Set<app.bookdock.android.model.ReaderResourceKey>?): File {
        val state = _state.value
        val account = state.connectedAccount
        val server = activeServer
        if (keys == null) {
            return app.bookdock.android.data.device.ThemePackageBridge.exportPackage(
                context = appContext,
                store = readingResources,
                keys = null,
            ).first
        }
        val isOwner = state.accountProfile?.role == "owner"
        if (keys.any { it.scope == app.bookdock.android.model.ReaderThemeResourceScope.INSTANCE } && !isOwner) {
            throw ServerException.Api(403, "FORBIDDEN", null)
        }
        val accountTheme = state.accountReaderTheme
        val defaultsRaw = runCatching { themeCatalogBridge.initialThemeLibrary() }.getOrNull()
        val transfer = app.bookdock.android.model.ReaderThemeTransfer(
            deviceRaw = readingResources.deviceThemes(),
            accountRaw = accountTheme?.customThemes,
            instanceRaw = accountTheme?.instanceThemes,
            defaultsRaw = defaultsRaw,
        )
        keys.forEach(transfer::add)
        return app.bookdock.android.data.device.ThemePackageBridge.exportPackage(
            context = appContext,
            store = readingResources,
            keys = transfer.selection,
            raw = app.bookdock.android.model.ReaderThemeLibraryHelper.canonicalJson(transfer.result),
            server = server,
            expectedAccount = account,
        ).first
    }

    suspend fun saveThemePalette(draft: app.bookdock.android.model.ReaderPaletteDraft) {
        saveThemeCard(
            kind = "palettes",
            id = draft.resourceId,
            scope = draft.scope,
            images = listOfNotNull(draft.wallpaper),
        ) { library ->
            app.bookdock.android.model.ReaderThemeLibraryHelper.upsertPalette(draft, library)
        }
    }

    suspend fun saveThemeCssCard(draft: app.bookdock.android.model.ReaderCssCardDraft) {
        saveThemeCard(
            kind = "css",
            id = draft.resourceId,
            scope = draft.scope,
            images = draft.assets,
        ) { library ->
            app.bookdock.android.model.ReaderThemeLibraryHelper.upsertCssCard(draft, library)
        }
    }

    suspend fun saveThemeDefinition(draft: app.bookdock.android.model.ReaderDefinition) {
        val fields = draft.fields()
        val id = draft.resourceId
        saveThemeCard(
            kind = draft.kind,
            id = id,
            scope = draft.scope,
            images = emptyList(),
        ) { library ->
            app.bookdock.android.model.ReaderThemeLibraryHelper.upsert(draft.kind, draft.originalId, id, fields, library)
        }
    }

    suspend fun resetBuiltinTheme(kind: String, id: String, scope: app.bookdock.android.model.ReaderThemeResourceScope) {
        val defaultsRaw = themeCatalogBridge.initialThemeLibrary()
        val defaults = app.bookdock.android.model.ReaderThemeLibraryHelper.themeLibraryObject(defaultsRaw)
        val original = app.bookdock.android.model.ReaderThemeLibraryHelper.findRecord(kind, id, defaults)
            ?: throw IOException("Built-in resource unavailable")
        saveThemeCard(kind, id, scope, emptyList()) { library ->
            app.bookdock.android.model.ReaderThemeLibraryHelper.upsert(kind, id, id, original, library)
        }
    }

    suspend fun copyThemeResource(
        kind: String,
        id: String,
        preferred: app.bookdock.android.model.ReaderThemeResourceScope?,
    ) {
        val state = _state.value
        val account = state.connectedAccount
        val server = activeServer
        val defaultsRaw = runCatching { themeCatalogBridge.initialThemeLibrary() }.getOrNull()
        val accountTheme = state.accountReaderTheme
        val transfer = app.bookdock.android.model.ReaderThemeTransfer(
            deviceRaw = readingResources.deviceThemes(),
            accountRaw = accountTheme?.customThemes,
            instanceRaw = accountTheme?.instanceThemes,
            defaultsRaw = defaultsRaw,
        )
        val builtin = kind in setOf("themes", "palettes") && id in app.bookdock.android.model.ReaderThemeLibraryHelper.builtInPaletteIDs
        val defaultScope = if (account == null) {
            app.bookdock.android.model.ReaderThemeResourceScope.DEVICE
        } else {
            app.bookdock.android.model.ReaderThemeResourceScope.ACCOUNT
        }
        val source = transfer.source(kind, id, preferred ?: if (builtin) defaultScope else null) ?: defaultScope
        val destination = if (source == app.bookdock.android.model.ReaderThemeResourceScope.DEVICE) {
            app.bookdock.android.model.ReaderThemeResourceScope.DEVICE
        } else {
            defaultScope
        }
        transfer.addPersonalCopy(app.bookdock.android.model.ReaderResourceKey(kind, id, source))
        val fonts = if (destination == app.bookdock.android.model.ReaderThemeResourceScope.ACCOUNT && server != null && account != null) {
            remoteThemeFonts(transfer.deviceFontIds(themeCatalogBridge::themeFontIds), server, account)
        } else {
            emptyMap()
        }
        val uploads = app.bookdock.android.model.ThemeUploads(account)
        try {
            val remapped = transfer.prepareImages(
                scope = destination,
                fonts = fonts,
                copying = true,
                remapCss = themeCatalogBridge::remapThemeCss,
            )
            for ((originalId, copyId) in remapped) {
                if (_state.value.connectedAccount != account) throw ServerException.Api(403, "FORBIDDEN", null)
                val bytes = loadThemeImageBytes(originalId) ?: throw IOException("Missing image: $originalId")
                val mime = app.bookdock.android.data.device.ReadingResourcesStore.detectImageMime(bytes)
                    ?: throw IOException("Unsupported image format")
                persistThemeImages(
                    listOf(app.bookdock.android.model.ReaderImageRef(id = copyId, name = copyId, data = bytes, mime = mime)),
                    destination,
                    uploads,
                )
            }
            if (_state.value.connectedAccount != account) throw ServerException.Api(403, "FORBIDDEN", null)
            if (destination == app.bookdock.android.model.ReaderThemeResourceScope.DEVICE) {
                readingResources.editDeviceThemes { library ->
                    transfer.writePersonalCopy(library)
                    library
                }
                notifyLocalFontsChanged()
            } else {
                val activeSrv = server ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
                val updatedCustom = activeSrv.editAccountThemes(
                    expectedAccount = account,
                    uploads = uploads,
                    defaultsRaw = defaultsRaw,
                ) { library ->
                    transfer.writePersonalCopy(library)
                }
                applyUpdatedAccountCustomThemes(activeSrv, account!!, updatedCustom)
                refreshAccountReaderTheme(activeSrv, account)
            }
        } catch (e: Exception) {
            server?.let { srv -> uploads.rollback(srv::deleteThemeAsset) { srv.account } }
            throw e
        }
    }

    private suspend fun saveThemeCard(
        kind: String,
        id: String,
        scope: app.bookdock.android.model.ReaderThemeResourceScope,
        images: List<app.bookdock.android.model.ReaderImageRef>,
        edit: (JSONObject) -> Unit,
    ) {
        if (scope == app.bookdock.android.model.ReaderThemeResourceScope.DEVICE) {
            persistThemeImages(images, app.bookdock.android.model.ReaderThemeResourceScope.DEVICE, null)
            readingResources.editDeviceThemes { library ->
                edit(library)
                library
            }
            notifyLocalFontsChanged()
            return
        }
        val state = _state.value
        val account = state.connectedAccount ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val apiKind = app.bookdock.android.model.ReaderThemeTransfer.KINDS[kind]
            ?: throw ServerException.InvalidResponse("invalid_theme_kind")
        val isOwner = state.accountProfile?.role == "owner"
        val defaultsRaw = runCatching { themeCatalogBridge.initialThemeLibrary() }.getOrNull()
        val accountTheme = state.accountReaderTheme
        val transfer = app.bookdock.android.model.ReaderThemeTransfer(
            deviceRaw = readingResources.deviceThemes(),
            accountRaw = accountTheme?.customThemes,
            instanceRaw = accountTheme?.instanceThemes,
            defaultsRaw = defaultsRaw,
        )
        val builtin = kind in setOf("themes", "palettes") && id in app.bookdock.android.model.ReaderThemeLibraryHelper.builtInPaletteIDs
        val source = if (builtin) app.bookdock.android.model.ReaderThemeResourceScope.ACCOUNT
        else transfer.source(kind, id) ?: app.bookdock.android.model.ReaderThemeResourceScope.ACCOUNT
        val publish = scope == app.bookdock.android.model.ReaderThemeResourceScope.INSTANCE
        if (publish || source == app.bookdock.android.model.ReaderThemeResourceScope.INSTANCE) {
            if (builtin || !isOwner) throw ServerException.Api(403, "FORBIDDEN", null)
        }
        if (source == app.bookdock.android.model.ReaderThemeResourceScope.DEVICE &&
            (transfer.contains(kind, id, app.bookdock.android.model.ReaderThemeResourceScope.ACCOUNT) ||
                transfer.contains(kind, id, app.bookdock.android.model.ReaderThemeResourceScope.INSTANCE))
        ) {
            throw ServerException.Api(409, "CONFLICT", null)
        }
        val raw = when (source) {
            app.bookdock.android.model.ReaderThemeResourceScope.DEVICE -> readingResources.deviceThemes()
            app.bookdock.android.model.ReaderThemeResourceScope.ACCOUNT -> accountTheme?.customThemes
            app.bookdock.android.model.ReaderThemeResourceScope.INSTANCE ->
                app.bookdock.android.model.ReaderThemeLibraryHelper.instanceThemeLibrary(accountTheme?.instanceThemes)
        }
        val library = app.bookdock.android.model.ReaderThemeLibraryHelper.themeLibraryObject(raw)
        val original = app.bookdock.android.model.ReaderThemeLibraryHelper.findRecord(kind, id, library)
        fun checkDeviceSource(current: JSONObject) {
            val prior = app.bookdock.android.model.ReaderThemeLibraryHelper.findRecord(kind, id, current)
            if (prior == null || original == null ||
                !app.bookdock.android.model.ReaderThemeLibraryHelper.jsonEqual(prior, original)
            ) {
                throw ServerException.Api(409, "CONFLICT", null)
            }
        }
        edit(library)
        val edited = app.bookdock.android.model.ReaderThemeLibraryHelper.findRecord(kind, id, library)
            ?: throw IOException("Invalid theme record")
        val root = app.bookdock.android.model.ReaderResourceKey(kind, id, source)
        transfer.add(root, edited = edited)

        val uploads = app.bookdock.android.model.ThemeUploads(account)
        try {
            val freshIds = images.filter { it.data != null }.map { it.id }.toSet()
            val fonts = remoteThemeFonts(transfer.deviceFontIds(themeCatalogBridge::themeFontIds), server, account)
            val remapped = transfer.prepareImages(
                scope = app.bookdock.android.model.ReaderThemeResourceScope.ACCOUNT,
                fonts = fonts,
                fresh = freshIds,
                remapCss = themeCatalogBridge::remapThemeCss,
            )
            for ((localId, remoteId) in remapped) {
                val draftImg = images.firstOrNull { it.id == localId }?.data
                val bytes = draftImg ?: loadThemeImageBytes(localId) ?: throw IOException("Missing image: $localId")
                val mime = app.bookdock.android.data.device.ReadingResourcesStore.detectImageMime(bytes)
                    ?: throw IOException("Unsupported image format")
                if (activeServer !== server || _state.value.connectedAccount != account) {
                    throw ServerException.Api(403, "FORBIDDEN", null)
                }
                persistThemeImages(
                    listOf(app.bookdock.android.model.ReaderImageRef(id = remoteId, name = remoteId, data = bytes, mime = mime)),
                    app.bookdock.android.model.ReaderThemeResourceScope.ACCOUNT,
                    uploads,
                )
            }
            if (activeServer !== server || _state.value.connectedAccount != account) {
                throw ServerException.Api(403, "FORBIDDEN", null)
            }
            server.editAccountThemes(
                expectedAccount = account,
                publishing = if (publish) transfer.publicationPayload() else null,
                uploads = uploads,
                defaultsRaw = defaultsRaw,
            ) { current ->
                if (source == app.bookdock.android.model.ReaderThemeResourceScope.DEVICE) {
                    checkDeviceSource(app.bookdock.android.model.ReaderThemeLibraryHelper.themeLibraryObject(readingResources.deviceThemes()))
                }
                transfer.writePersonal(current, root, publishing = publish)
            }
            if (activeServer !== server || _state.value.connectedAccount != account) {
                throw ServerException.Api(403, "FORBIDDEN", null)
            }
            if (source == app.bookdock.android.model.ReaderThemeResourceScope.INSTANCE && !publish) {
                server.deleteInstanceThemeItem(apiKind, id)
            }
            if (source == app.bookdock.android.model.ReaderThemeResourceScope.DEVICE) {
                try {
                    readingResources.editDeviceThemes { current ->
                        checkDeviceSource(current)
                        val arr = current.optJSONArray(kind) ?: org.json.JSONArray()
                        val kept = org.json.JSONArray()
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            if (item.optString("id") != id) kept.put(item)
                        }
                        current.put(kind, kept)
                        current
                    }
                } catch (_: Exception) {
                    if (publish) {
                        showToast(localizedContext.getString(R.string.reader_theme_published_kept_local))
                    }
                }
            }
            refreshAccountReaderTheme(server, account)
        } catch (e: Exception) {
            uploads.rollback(server::deleteThemeAsset) { server.account }
            if (activeServer === server && _state.value.connectedAccount == account) {
                refreshAccountReaderTheme(server, account)
            }
            throw e
        }
    }

    private suspend fun persistThemeImages(
        images: List<app.bookdock.android.model.ReaderImageRef>,
        scope: app.bookdock.android.model.ReaderThemeResourceScope,
        uploads: app.bookdock.android.model.ThemeUploads?,
    ) = withContext(Dispatchers.IO) {
        val account = _state.value.connectedAccount
        val server = activeServer
        for (image in images) {
            val bytes = image.data ?: continue
            if (scope == app.bookdock.android.model.ReaderThemeResourceScope.DEVICE) {
                readingResources.saveThemeImage(image.id, bytes)
            } else {
                val activeSrv = server ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
                if (uploads == null || account == null || activeSrv.account != account || uploads.account != account) {
                    throw ServerException.Api(401, "UNAUTHORIZED", null)
                }
                val mime = image.mime
                    ?: app.bookdock.android.data.device.ReadingResourcesStore.detectImageMime(bytes)
                    ?: throw IOException("Unsupported image format")
                val temp = File.createTempFile("theme-asset-", ".tmp", appContext.cacheDir)
                try {
                    temp.writeBytes(bytes)
                    val uploadedId = activeSrv.uploadThemeAsset(temp, mime, image.id, image.name)
                    if (uploadedId != image.id) throw ServerException.InvalidResponse("uploaded_asset_mismatch")
                    uploads.ids.add(uploadedId)
                } finally {
                    temp.delete()
                }
            }
        }
    }

    private suspend fun remoteThemeFonts(
        ids: Set<String>,
        server: BookDockServer,
        account: ServerAccount,
    ): Map<String, String> {
        if (ids.isEmpty()) return emptyMap()
        if (server.account != account) throw ServerException.Api(403, "FORBIDDEN", null)
        val entries = readingResources.fontEntries()
        val mapped = mutableMapOf<String, String>()
        val toUpload = mutableListOf<String>()
        for (id in ids) {
            val ref = entries.firstOrNull { it.id == id }?.accountResource
            if (ref != null) {
                if (!ref.matches(account)) throw IOException("Font belongs to another account")
                mapped[id] = ref.id
            } else {
                toUpload.add(id)
            }
        }
        val state = _state.value
        val isOwner = state.accountProfile?.role == "owner"
        val allowUpload = isOwner || (state.accountReaderTheme?.allowUserResourceUpload ?: true)
        if (toUpload.isNotEmpty() && !allowUpload) {
            throw ServerException.Api(403, "FORBIDDEN", "Reading resource uploads are disabled by the instance owner")
        }
        for (id in toUpload) {
            mapped[id] = copyDeviceFontToAccount(id, account)
        }
        return mapped
    }

    suspend fun deleteThemeCards(keys: Set<app.bookdock.android.model.ReaderResourceKey>) {
        val shared = keys.filter { it.scope == app.bookdock.android.model.ReaderThemeResourceScope.INSTANCE }.toSet()
        val remote = keys.filter { it.scope == app.bookdock.android.model.ReaderThemeResourceScope.ACCOUNT }.toSet()
        val local = keys.filter { it.scope == app.bookdock.android.model.ReaderThemeResourceScope.DEVICE }.toSet()
        val needsServer = shared.isNotEmpty() || remote.isNotEmpty()
        val state = _state.value
        val account = state.connectedAccount
        val server = activeServer
        val isOwner = state.accountProfile?.role == "owner"
        val undo = app.bookdock.android.model.ReaderThemeDeletion(account)
        try {
            if (needsServer) {
                if (server == null || account == null) throw ServerException.Api(401, "UNAUTHORIZED", null)
                val instance = if (shared.isEmpty()) JSONObject() else server.currentInstanceThemes()
                for (key in shared) {
                    val apiKind = app.bookdock.android.model.ReaderThemeTransfer.KINDS[key.kind]
                    val card = app.bookdock.android.model.ReaderThemeLibraryHelper.findRecord(key.kind, key.id, instance)
                    if (server.account != account || !isOwner || apiKind == null || card == null) {
                        throw ServerException.Api(403, "FORBIDDEN", null)
                    }
                    server.deleteInstanceThemeItem(apiKind, key.id)
                    undo.shared.add(
                        JSONObject()
                            .put("kind", apiKind)
                            .put("itemId", key.id)
                            .put("payload", app.bookdock.android.model.ReaderThemeLibraryHelper.deepCopyJsonObject(card)),
                    )
                }
                if (remote.isNotEmpty()) {
                    var change: app.bookdock.android.model.ReaderThemeDeletion.Change? = null
                    server.editAccountThemes(expectedAccount = account) { library ->
                        val before = app.bookdock.android.model.ReaderThemeLibraryHelper.deepCopyJsonObject(library)
                        app.bookdock.android.model.ReaderThemeLibraryHelper.removeCards(remote, library)
                        change = app.bookdock.android.model.ReaderThemeDeletion.Change(
                            before = before,
                            after = app.bookdock.android.model.ReaderThemeLibraryHelper.deepCopyJsonObject(library),
                        )
                    }
                    undo.personal = change
                }
            }
            if (local.isNotEmpty()) {
                var change: app.bookdock.android.model.ReaderThemeDeletion.Change? = null
                readingResources.editDeviceThemes { library ->
                    val before = app.bookdock.android.model.ReaderThemeLibraryHelper.deepCopyJsonObject(library)
                    app.bookdock.android.model.ReaderThemeLibraryHelper.removeCards(local, library)
                    change = app.bookdock.android.model.ReaderThemeDeletion.Change(
                        before = before,
                        after = app.bookdock.android.model.ReaderThemeLibraryHelper.deepCopyJsonObject(library),
                    )
                    library
                }
                undo.device = change
            }
        } catch (e: Exception) {
            if (needsServer && server != null && account != null) {
                runCatching { refreshAccountReaderTheme(server, account) }
            }
            throw e
        } finally {
            if (!undo.isEmpty && _state.value.connectedAccount == account) {
                lastThemeDeletion = undo
            }
        }
        if (needsServer && server != null && account != null) {
            refreshAccountReaderTheme(server, account)
        } else {
            notifyLocalFontsChanged()
        }
    }

    suspend fun undoThemeDeletion() {
        val undo = lastThemeDeletion ?: throw ServerException.Api(403, "FORBIDDEN", null)
        val state = _state.value
        if (undo.account != state.connectedAccount) throw ServerException.Api(403, "FORBIDDEN", null)
        val remote = undo.shared.isNotEmpty() || undo.personal != null
        val server = activeServer
        val account = undo.account
        val isOwner = state.accountProfile?.role == "owner"
        try {
            if (remote) {
                if (server == null || account == null) throw ServerException.Api(401, "UNAUTHORIZED", null)
                if (undo.shared.isNotEmpty()) {
                    if (!isOwner) throw ServerException.Api(403, "FORBIDDEN", null)
                    val current = server.currentInstanceThemes()
                    if (server.account != account) throw ServerException.Api(403, "FORBIDDEN", null)
                    for (item in undo.shared) {
                        val libKind = app.bookdock.android.model.ReaderThemeTransfer.apiKindToLibraryKind(item.optString("kind"))
                        val id = item.optString("itemId")
                        if (libKind == null || app.bookdock.android.model.ReaderThemeLibraryHelper.findRecord(libKind, id, current) != null) {
                            throw ServerException.Api(409, "CONFLICT", null)
                        }
                    }
                    server.publishInstanceThemes(undo.shared)
                    undo.shared.clear()
                }
                undo.personal?.let { change ->
                    server.editAccountThemes(expectedAccount = account) { library ->
                        val restored = change.restore(library)
                        val keys = library.keys().asSequence().toList()
                        keys.forEach { library.remove(it) }
                        restored.keys().forEach { k -> library.put(k, restored.get(k)) }
                    }
                    undo.personal = null
                }
            }
            undo.device?.let { change ->
                readingResources.editDeviceThemes { library -> change.restore(library) }
                undo.device = null
            }
        } catch (e: Exception) {
            if (remote && server != null && account != null) {
                runCatching { refreshAccountReaderTheme(server, account) }
            }
            throw e
        } finally {
            if (undo.account == _state.value.connectedAccount) {
                lastThemeDeletion = if (undo.isEmpty) null else undo
            }
        }
        if (remote && server != null && account != null) {
            refreshAccountReaderTheme(server, account)
        } else {
            notifyLocalFontsChanged()
        }
    }

    suspend fun reorderAccountThemes(kind: String, ids: List<String>) {
        val state = _state.value
        val account = state.connectedAccount ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        val defaultsRaw = runCatching { themeCatalogBridge.initialThemeLibrary() }.getOrNull()
        server.updateThemeOrder(kind, ids, account, defaultsRaw)
        if (activeServer === server && _state.value.connectedAccount == account) {
            refreshAccountReaderTheme(server, account)
        }
    }

    private fun applyUpdatedAccountCustomThemes(server: BookDockServer, account: ServerAccount, updated: String) {
        if (activeServer !== server || _state.value.connectedAccount != account) return
        val current = _state.value.accountReaderTheme ?: ReaderThemeSource()
        val next = current.copy(customThemes = updated)
        prefs.saveAccountTheme(account, next)
        _state.update { it.copy(accountReaderTheme = next, readerThemeGeneration = it.readerThemeGeneration + 1) }
    }

    suspend fun loadReaderThemeResource(
        account: ServerAccount?, kind: String, id: String, cacheOnly: Boolean,
    ): PublicationEntryBytes? = withContext(Dispatchers.IO) {
        if (kind !in setOf("font", "image") ||
            !Regex("[A-Za-z0-9_-]{1,100}").matches(id)
        ) return@withContext null
        // Check in-memory trial images first so trial wallpapers/CSS assets resolve immediately.
        if (kind == "image") {
            trialImages[id]?.let { return@withContext it }
            if (id.startsWith("device-")) {
                return@withContext readingResources.readThemeImage(id)?.let { (mime, bytes) ->
                    PublicationEntryBytes(mime, bytes)
                }
            }
        }
        // Device-imported fonts and downloaded built-in fonts work offline and signed out.
        if (kind == "font") {
            readingResources.readFontResource(id)?.let { (mime, bytes) ->
                return@withContext PublicationEntryBytes(mime, bytes)
            }
            if (account != null) {
                readingResources.readUploadedFont(account, id)?.let { (mime, bytes) ->
                    return@withContext PublicationEntryBytes(mime, bytes)
                }
            }
        }
        if (account == null) return@withContext null
        val state = _state.value
        val server = activeServer ?: return@withContext null
        val theme = state.accountReaderTheme ?: return@withContext null
        if (state.connectedAccount != account ||
            kind == "font" && (id !in theme.availableFonts || id in theme.hiddenFontIDs)
        ) return@withContext null
        val dir = File(appContext.cacheDir, "ReaderAppearance/${account.scopeKey}")
        val file = File(dir, sha256Hex("$kind/$id"))
        fun readCached(): PublicationEntryBytes? = runCatching {
            file.inputStream().buffered().let { input ->
                java.io.DataInputStream(input).use { PublicationEntryBytes(it.readUTF(), it.readBytes()) }
            }
        }.getOrNull()
        if (cacheOnly || kind == "font") {
            val cached = readCached()
            if (cacheOnly || cached != null) return@withContext cached
        }
        try {
            val resource = server.readerThemeResource(kind, id)
            if (activeServer !== server || _state.value.connectedAccount != account) return@withContext null
            runCatching {
                dir.mkdirs()
                val stage = File.createTempFile("asset-", ".part", dir)
                try {
                    java.io.DataOutputStream(stage.outputStream().buffered()).use {
                        it.writeUTF(resource.mime)
                        it.write(resource.bytes)
                    }
                    Files.move(stage.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    stage.delete()
                }
            }
            resource
        } catch (e: IOException) {
            if (activeServer !== server || _state.value.connectedAccount != account) return@withContext null
            if ((e as? ServerException)?.isPermissionOrMissing == true) {
                file.delete()
                null
            } else if (e !is ServerException || e.isTransportFailure) {
                readCached()
            } else {
                null
            }
        }
    }

    // --- Cover & Avatar Loading ---

    internal suspend fun loadArchiveCover(
        stat: app.bookdock.android.model.ArchiveBookStat,
        item: LibraryBookItem?,
        scopeKey: String?,
    ): ByteArray? {
        if (scopeKey != _state.value.connectedAccount?.scopeKey) return null
        if (item != null) loadCoverBytes(item, CoverTier.SMALL)?.let { return it }
        if (stat.isDevice || scopeKey == null) return null
        val server = activeServer ?: return null
        if (server.account?.scopeKey != scopeKey) return null
        val key = "archive:" + scopeKey + ":" + stat.bookId + ":" + (stat.coverKey ?: stat.coverUrl.orEmpty())
        coverCache.get(key)?.let { return it }
        val bytes = server.fetchArchiveCover(stat.bookId, stat.coverUrl.takeIf { stat.coverKey == null })
        if (server !== activeServer || server.account?.scopeKey != scopeKey) return null
        if (bytes != null) coverCache.put(key, bytes)
        return bytes
    }

    /** Returns cached bytes that satisfy `tier` (exact or higher tier) without a network fetch. */
    fun peekCoverBytes(item: LibraryBookItem, tier: CoverTier = CoverTier.MEDIUM): ByteArray? {
        val scope = _state.value.connectedAccount?.scopeKey
        coverCache.get(item.coverIdentity(scope, tier))?.let { return it }
        for (higher in tier.higherTiers) {
            coverCache.get(item.coverIdentity(scope, higher))?.let { return it }
        }
        return null
    }

    /** Returns the best available cached bytes across all tiers (exact -> higher -> lower). */
    fun peekAnyCoverBytes(item: LibraryBookItem, preferredTier: CoverTier = CoverTier.LARGE): ByteArray? {
        peekCoverBytes(item, preferredTier)?.let { return it }
        val scope = _state.value.connectedAccount?.scopeKey
        for (lower in preferredTier.lowerTiers) {
            coverCache.get(item.coverIdentity(scope, lower))?.let { return it }
        }
        return null
    }

    private fun coverDiskFile(accountScope: String?, key: String): File? = accountScope?.let { scope ->
        File(File(coverDiskCacheRoot, scope), "${sha256Hex(key).take(24)}.bin")
    }

    private fun writeCoverDiskFile(diskFile: File, bytes: ByteArray) {
        runCatching {
            diskFile.parentFile?.mkdirs()
            val tmp = File(diskFile.parentFile, "${diskFile.name}.tmp")
            try {
                tmp.writeBytes(bytes)
                Files.move(tmp.toPath(), diskFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                tmp.delete()
            }
        }
    }

    private fun readLowerTierCachedBytes(
        item: LibraryBookItem,
        accountScope: String?,
        tier: CoverTier,
    ): ByteArray? {
        if (item !is LibraryBookItem.Server) return null
        for (lower in tier.lowerTiers) {
            val lowerKey = item.coverIdentity(accountScope, lower)
            coverCache.get(lowerKey)?.let { return it }
            val diskFile = coverDiskFile(accountScope, lowerKey)
            if (diskFile != null && diskFile.exists() && diskFile.length() > 0L) {
                val bytes = runCatching { diskFile.readBytes() }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    coverCache.put(lowerKey, bytes)
                    return bytes
                }
            }
        }
        return null
    }

    /**
     * Loads the highest-resolution already-cached lower-tier cover from memory or disk
     * so large artwork surfaces can display cached covers immediately while upgrading.
     */
    suspend fun loadCachedCoverBridge(item: LibraryBookItem, tier: CoverTier = CoverTier.LARGE): ByteArray? {
        if (item !is LibraryBookItem.Server || tier.lowerTiers.isEmpty()) return null
        val accountScope = _state.value.connectedAccount?.scopeKey
        val cacheKey = item.coverIdentity(accountScope, tier)
        missingCovers.get(cacheKey)?.let { until ->
            if (android.os.SystemClock.elapsedRealtime() < until) return null
        }
        return withContext(Dispatchers.IO) {
            readLowerTierCachedBytes(item, accountScope, tier)
        }
    }

    suspend fun loadCoverBytes(item: LibraryBookItem, tier: CoverTier = CoverTier.MEDIUM): ByteArray? {
        val account = _state.value.connectedAccount
        val server = activeServer
        val accountScope = account?.scopeKey
        val cacheKey = item.coverIdentity(accountScope, tier)
        return withContext(Dispatchers.IO) {
            coverCache.get(cacheKey)?.let { return@withContext it }
            for (higher in tier.higherTiers) {
                coverCache.get(item.coverIdentity(accountScope, higher))?.let { return@withContext it }
            }
            missingCovers.get(cacheKey)?.let { until ->
                if (android.os.SystemClock.elapsedRealtime() < until) return@withContext null
            }
            var cacheUnderTargetTier = true
            val bytes = when (item) {
                is LibraryBookItem.Device -> {
                    if (!item.book.hasCover) null
                    else vault.coverFile(item.book.id).takeIf { it.exists() && it.length() > 0L }?.readBytes()
                }
                is LibraryBookItem.Server -> {
                    val diskFile = coverDiskFile(accountScope, cacheKey)
                    val higherDiskFile = tier.higherTiers
                        .asSequence()
                        .mapNotNull { coverDiskFile(accountScope, item.coverIdentity(accountScope, it)) }
                        .firstOrNull { it.exists() && it.length() > 0L }
                    if (diskFile != null && diskFile.exists() && diskFile.length() > 0L) {
                        diskFile.readBytes()
                    } else if (higherDiskFile != null) {
                        higherDiskFile.readBytes()
                    } else {
                        if (server == null || server.account != account || activeServer !== server) {
                            cacheUnderTargetTier = false
                            readLowerTierCachedBytes(item, accountScope, tier)
                        } else {
                            val deferred = coverInFlight.computeIfAbsent(cacheKey) {
                                scope.async(Dispatchers.IO) {
                                    try {
                                        val fetched = try {
                                            server.fetchCoverBytes(item.book.id, item.book.coverUrl, tier)
                                        } catch (e: ServerException.Api) {
                                            if (e.httpStatus == 404 && server.account == account && activeServer === server) {
                                                missingCovers.put(cacheKey, android.os.SystemClock.elapsedRealtime() + 60_000L)
                                            }
                                            null
                                        }
                                        if (server.account != account || activeServer !== server) return@async null
                                        if (fetched != null && fetched.isNotEmpty()) {
                                            if (diskFile != null && tier.acceptsServerWidth(bitmapWidth(fetched))) {
                                                writeCoverDiskFile(diskFile, fetched)
                                            } else if (tier == CoverTier.LARGE) {
                                                // Older servers or narrow source covers return <= 480px bytes.
                                                // Keep LARGE disk key clean, but persist under MEDIUM so cold start
                                                // and offline views still have a cached disk bridge.
                                                val mediumKey = item.coverIdentity(accountScope, CoverTier.MEDIUM)
                                                val mediumDiskFile = coverDiskFile(accountScope, mediumKey)
                                                if (mediumDiskFile != null && (!mediumDiskFile.exists() || mediumDiskFile.length() == 0L)) {
                                                    writeCoverDiskFile(mediumDiskFile, fetched)
                                                }
                                            }
                                        }
                                        fetched
                                    } finally {
                                        coverInFlight.remove(cacheKey)
                                    }
                                }
                            }
                            val fetched = deferred.await()
                            if (fetched != null && fetched.isNotEmpty()) {
                                fetched
                            } else {
                                val confirmedMissing = missingCovers.get(cacheKey)?.let { until ->
                                    android.os.SystemClock.elapsedRealtime() < until
                                } == true
                                if (confirmedMissing) {
                                    null
                                } else {
                                    // Preserve already-cached lower-tier artwork on transient network failures
                                    // without caching it under the target tier key.
                                    cacheUnderTargetTier = false
                                    readLowerTierCachedBytes(item, accountScope, tier)
                                }
                            }
                        }
                    }
                }
            }
            if (cacheUnderTargetTier && bytes != null && bytes.isNotEmpty()) {
                coverCache.put(cacheKey, bytes)
            }
            bytes
        }
    }

    private fun bitmapWidth(bytes: ByteArray): Int {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        return options.outWidth
    }

    private fun avatarCacheKey(account: ServerAccount, avatarKey: String?, avatarUrl: String?): String? {
        val token = avatarKey?.takeIf { it.isNotBlank() } ?: avatarUrl?.takeIf { it.isNotBlank() } ?: return null
        return "av:${account.scopeKey}:${sha256Hex(token).take(20)}"
    }

    private fun avatarDiskFile(account: ServerAccount, cacheKey: String): File =
        File(File(avatarDiskCacheRoot, account.scopeKey), "${cacheKey.substringAfterLast(':')}.bin")

    fun peekAvatarBytes(account: ServerAccount?, profile: AccountProfile?): ByteArray? {
        if (account == null || profile == null) return null
        val key = avatarCacheKey(account, profile.avatarKey, profile.avatarUrl) ?: return null
        return avatarCache.get(key)
    }

    fun peekAvatarByKey(avatarKey: String?): ByteArray? {
        val account = _state.value.connectedAccount ?: return null
        val key = avatarCacheKey(account, avatarKey, null) ?: return null
        return avatarCache.get(key)
    }

    suspend fun loadAvatarBytes(account: ServerAccount?, profile: AccountProfile?): ByteArray? {
        if (account == null || profile == null) return null
        return loadAvatarCached(account, profile.avatarKey, profile.avatarUrl)
    }

    private suspend fun loadAvatarCached(account: ServerAccount, avatarKey: String?, avatarUrl: String?): ByteArray? {
        val key = avatarCacheKey(account, avatarKey, avatarUrl) ?: return null
        avatarCache.get(key)?.let { return it }
        val deferred = avatarInFlight.computeIfAbsent(key) {
            scope.async(Dispatchers.IO) {
                try {
                    val diskFile = avatarDiskFile(account, key)
                    val bytes = if (diskFile.exists() && diskFile.length() > 0L) {
                        runCatching { diskFile.readBytes() }.getOrNull()
                    } else {
                        val server = activeServer
                        if (server == null || server.account != account) return@async null
                        val fetched = server.fetchAvatarBytes(avatarKey, avatarUrl)
                        if (fetched != null && fetched.isNotEmpty()) {
                            runCatching {
                                diskFile.parentFile?.mkdirs()
                                val tmp = File(diskFile.parentFile, "${diskFile.name}.tmp")
                                tmp.writeBytes(fetched)
                                if (diskFile.exists()) diskFile.delete()
                                if (!tmp.renameTo(diskFile)) {
                                    diskFile.writeBytes(fetched)
                                    tmp.delete()
                                }
                            }
                        }
                        fetched
                    }
                    if (bytes != null && bytes.isNotEmpty()) {
                        avatarCache.put(key, bytes)
                    }
                    bytes
                } finally {
                    avatarInFlight.remove(key)
                }
            }
        }
        return deferred.await()
    }

    // --- Device Book Upload & Migration ---

    fun migrateDeviceBook(deviceBookId: String, removeDeviceCopy: Boolean = true) {
        ResidentReaderSlot.release()
        val server = activeServer ?: run {
            showToast(localizedContext.getString(R.string.error_unauthorized))
            return
        }
        val account = _state.value.connectedAccount ?: run {
            showToast(localizedContext.getString(R.string.error_unauthorized))
            return
        }
        if (!_state.value.allowsServerUpload) {
            showToast(localizedContext.getString(R.string.error_forbidden))
            return
        }
        if (_state.value.isMigrating(deviceBookId) || bookTransfer.isActive(deviceBookId)) {
            return
        }
        val bookItemSnapshot = _state.value.deviceBooks.firstOrNull { it.id == deviceBookId }
        val bookTitle = bookItemSnapshot?.title.orEmpty()
        val isOpenInReader = (_state.value.activeReader?.content as? ReadingContent.Device)?.bookId == deviceBookId
        val effectiveRemoveCopy = removeDeviceCopy && !isOpenInReader
        val uploadId = "device:${java.util.UUID.randomUUID()}"
        val uploadMaxBytes = _state.value.instanceInfo?.uploadMaxBytes

        beginUploadState(uploadId, deviceBookId)
        val job = scope.launch {
            try {
                // Settle any expired automatic timer drafts before capturing the migration digest.
                timerSettlement.withLock { runTimerTick() }
                val result = bookTransfer.migrate(
                    bookId = deviceBookId,
                    server = server,
                    account = account,
                    removeDeviceCopy = effectiveRemoveCopy,
                    uploadMaxBytes = uploadMaxBytes,
                    canPurge = {
                        activeServer === server && _state.value.connectedAccount == account &&
                            uploadId in _state.value.activeUploads &&
                            (_state.value.activeReader?.content as? ReadingContent.Device)?.bookId != deviceBookId
                    },
                    onProgress = { progress ->
                        updateUploadProgress(uploadId, progress, server, account)
                    },
                )
                val isCurrent = activeServer === server &&
                    _state.value.connectedAccount == account &&
                    uploadId in _state.value.activeUploads
                if (!isCurrent) {
                    finishUploadState(uploadId, showCompleted = false)
                    return@launch
                }
                finishUploadState(uploadId, showCompleted = true)
                reloadDeviceBooks()
                refreshStorageSummary()
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                if (result.removedDeviceCopy && bookItemSnapshot != null) {
                    evictCoverCacheFor(LibraryBookItem.Device(bookItemSnapshot))
                }
                _state.update { st ->
                    val mergedServerBooks = if (st.activeLibrary == null) {
                        val existingIdx = st.serverBooks.indexOfFirst { it.id == result.serverBook.id }
                        if (existingIdx >= 0) {
                            st.serverBooks.toMutableList().apply { set(existingIdx, result.serverBook) }
                        } else {
                            listOf(result.serverBook) + st.serverBooks
                        }
                    } else {
                        st.serverBooks
                    }
                    val nextDetailId = if (result.removedDeviceCopy && st.detailBookId == "device:$deviceBookId") {
                        null
                    } else {
                        st.detailBookId
                    }
                    st.copy(
                        serverBooks = mergedServerBooks,
                        detailBookId = nextDetailId,
                    )
                }
                highlightBook("server:${result.serverBook.id}")
                showToast(
                    localizedContext.getString(
                        if (result.removedDeviceCopy) R.string.upload_book_success
                        else R.string.upload_book_success_kept_local,
                    ),
                )
                refreshServerState(userInitiated = false)
                if (result.removedDeviceCopy) {
                    invalidateArchiveReads()
                    if (rootTab == RootTab.ARCHIVE) refreshArchiveHome(allowDisk = false)
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                finishUploadState(uploadId, showCompleted = false)
                scope.launch { reloadDeviceBooks() }
            } catch (e: ServerException.Api) {
                val isCurrent = activeServer === server && _state.value.connectedAccount == account
                finishUploadState(uploadId, showCompleted = false)
                if (!isCurrent) return@launch
                if (e.code == "BOOK_DUPLICATE") {
                    val resolvedTitle = bookTitle.ifBlank {
                        _state.value.deviceBooks.firstOrNull { it.id == deviceBookId }?.title ?: e.serverMessage.orEmpty()
                    }
                    _state.update {
                        it.copy(duplicateUploadPrompt = DuplicateUploadPrompt(deviceBookId, resolvedTitle))
                    }
                } else {
                    showToast(formatTransferError(e))
                }
            } catch (e: Throwable) {
                val isCurrent = activeServer === server && _state.value.connectedAccount == account
                finishUploadState(uploadId, showCompleted = false)
                reloadDeviceBooks()
                refreshStorageSummary()
                if (isCurrent) {
                    showToast(formatTransferError(e))
                }
            }
        }
        uploadJobs[uploadId] = job
    }

    fun cancelMigration(deviceBookId: String) {
        val upload = _state.value.activeUploadFor(deviceBookId) ?: return
        cancelUpload(upload.id)
    }

    fun cancelUpload(uploadId: String) {
        uploadJobs[uploadId]?.cancel()
    }

    fun dismissDuplicateUploadPrompt() {
        _state.update { it.copy(duplicateUploadPrompt = null) }
    }

    fun confirmPurgeDuplicateDeviceBook(deviceBookId: String) {
        _state.update { it.copy(duplicateUploadPrompt = null) }
        if (_state.value.isMigrating(deviceBookId) || bookTransfer.isActive(deviceBookId)) {
            showToast(localizedContext.getString(R.string.upload_book_busy))
            return
        }
        if ((_state.value.activeReader?.content as? ReadingContent.Device)?.bookId == deviceBookId) {
            showToast(localizedContext.getString(R.string.upload_book_close_reader_first))
            return
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { transferSource.purgeDuplicate(deviceBookId) }
                _state.update { st ->
                    st.copy(
                        detailBookId = if (st.detailBookId == "device:$deviceBookId") null else st.detailBookId,
                    )
                }
                showToast(localizedContext.getString(R.string.upload_duplicate_deleted_local))
            } catch (_: Exception) {
                showToast(localizedContext.getString(R.string.upload_duplicate_delete_failed))
            } finally {
                reloadDeviceBooks()
                refreshStorageSummary()
            }
        }
    }

    private fun beginUploadState(uploadId: String, deviceBookId: String) {
        uploadVisibilityJobs.remove(uploadId)?.cancel()
        val entry = ActiveUpload(
            id = uploadId,
            deviceBookId = deviceBookId,
            progress = UploadTransferProgress.Preparing,
            isVisible = false,
        )
        _state.update { it.copy(activeUploads = it.activeUploads + (uploadId to entry)) }
        // Delay indicator to avoid flashing on near-instant transfers (matches iOS 260ms).
        uploadVisibilityJobs[uploadId] = scope.launch {
            delay(260L)
            _state.update { st ->
                val cur = st.activeUploads[uploadId] ?: return@update st
                st.copy(activeUploads = st.activeUploads + (uploadId to cur.copy(isVisible = true)))
            }
            uploadVisibilityJobs.remove(uploadId)
        }
    }

    private fun updateUploadProgress(
        uploadId: String,
        progress: UploadTransferProgress,
        server: BookDockServer,
        account: ServerAccount,
    ) {
        if (activeServer !== server || _state.value.connectedAccount != account) return
        _state.update { st ->
            val cur = st.activeUploads[uploadId] ?: return@update st
            if (cur.progress == UploadTransferProgress.Completed || cur.progress == progress) return@update st
            st.copy(activeUploads = st.activeUploads + (uploadId to cur.copy(progress = progress)))
        }
    }

    private fun finishUploadState(uploadId: String, showCompleted: Boolean) {
        uploadJobs.remove(uploadId)
        uploadVisibilityJobs.remove(uploadId)?.cancel()
        val cur = _state.value.activeUploads[uploadId] ?: return
        if (showCompleted && cur.isVisible) {
            _state.update { st ->
                val latest = st.activeUploads[uploadId] ?: return@update st
                st.copy(activeUploads = st.activeUploads + (uploadId to latest.copy(progress = UploadTransferProgress.Completed)))
            }
            scope.launch {
                delay(550L)
                _state.update { st ->
                    val latest = st.activeUploads[uploadId]
                    if (latest?.progress == UploadTransferProgress.Completed) {
                        st.copy(activeUploads = st.activeUploads - uploadId)
                    } else st
                }
            }
        } else {
            _state.update { st -> st.copy(activeUploads = st.activeUploads - uploadId) }
        }
    }

    private fun clearAllUploadStates() {
        uploadJobs.values.forEach { it.cancel() }
        uploadJobs.clear()
        uploadVisibilityJobs.values.forEach { it.cancel() }
        uploadVisibilityJobs.clear()
        _state.update { it.copy(activeUploads = emptyMap(), duplicateUploadPrompt = null) }
    }

    private fun formatTransferError(error: Throwable): String = when (error) {
        is TransferException.Busy -> localizedContext.getString(R.string.upload_book_busy)
        is TransferException.AutomaticReadingPending -> localizedContext.getString(R.string.upload_book_automatic_pending)
        is TransferException.TooManyIdeaImages -> localizedContext.getString(R.string.upload_book_too_many_images)
        is TransferException.PayloadTooLarge -> localizedContext.getString(R.string.upload_book_too_large)
        is TransferException.MissingFile -> localizedContext.getString(R.string.upload_book_missing_file)
        is TransferException.InvalidData -> localizedContext.getString(R.string.upload_book_invalid_data)
        is ServerException.Api -> when {
            error.code == "UPLOAD_TOO_LARGE" || error.httpStatus == 413 ->
                localizedContext.getString(R.string.upload_book_too_large)
            error.code == "BOOK_DUPLICATE" ->
                localizedContext.getString(R.string.upload_book_duplicate_generic)
            else -> formatServerError(error)
        }
        is ServerException -> formatServerError(error)
        else -> localizedContext.getString(R.string.upload_book_failed)
    }

    // --- Helpers ---

    private fun highlightBook(stableId: String) {
        highlightJob?.cancel()
        _state.update { it.copy(highlightedBookId = stableId) }
        highlightJob = scope.launch {
            delay(1500L)
            _state.update { if (it.highlightedBookId == stableId) it.copy(highlightedBookId = null) else it }
        }
    }

    fun showToast(
        message: String,
        style: app.bookdock.android.ui.components.BookdockToastStyle = inferToastStyle(message),
    ) {
        showActionToast(message, null, style, null)
    }

    private fun inferToastStyle(message: String): app.bookdock.android.ui.components.BookdockToastStyle = when {
        message.contains("失败") || message.contains("错误") || message.contains("无法") ||
            message.contains("failed", ignoreCase = true) || message.contains("error", ignoreCase = true) ->
            app.bookdock.android.ui.components.BookdockToastStyle.ERROR
        message.contains("已保存") || message.contains("已上传") || message.contains("已下载") ||
            message.contains("已复制") || message.contains("已导出") || message.contains("已完成") ||
            message.contains("已还原") || message.contains("已删除") || message.contains("已移至") ||
            message.contains("saved", ignoreCase = true) || message.contains("copied", ignoreCase = true) ||
            message.contains("downloaded", ignoreCase = true) || message.contains("uploaded", ignoreCase = true) ->
            app.bookdock.android.ui.components.BookdockToastStyle.SUCCESS
        message.contains("网络") || message.contains("离线") || message.contains("暂不支持") ||
            message.contains("offline", ignoreCase = true) ->
            app.bookdock.android.ui.components.BookdockToastStyle.WARNING
        else -> app.bookdock.android.ui.components.BookdockToastStyle.INFO
    }

    private fun showActionToast(
        message: String,
        actionLabel: String?,
        style: app.bookdock.android.ui.components.BookdockToastStyle = inferToastStyle(message),
        action: (() -> Unit)?,
    ) {
        toastJob?.cancel()
        toastAction = action
        _state.update { it.copy(toastMessage = message, toastStyle = style, toastActionLabel = actionLabel) }
        toastJob = scope.launch {
            delay(if (action == null) 2800L else 6000L)
            dismissToast()
        }
    }

    fun invokeToastAction() {
        val action = toastAction ?: return
        dismissToast()
        action()
    }

    fun dismissToast() {
        toastJob?.cancel()
        toastAction = null
        _state.update { it.copy(toastMessage = null, toastActionLabel = null) }
    }

    private fun formatServerError(error: ServerException, isLogin: Boolean = false): String = when (error) {
        is ServerException.InvalidAddress -> localizedContext.getString(R.string.error_invalid_address)
        is ServerException.InvalidResponse -> {
            if (error.message == "missing_revision") localizedContext.getString(R.string.error_missing_revision)
            else localizedContext.getString(R.string.error_invalid_response)
        }
        is ServerException.SyncUnsupported -> localizedContext.getString(R.string.error_sync_unsupported)
        is ServerException.ThemePublicationUnsupported -> localizedContext.getString(R.string.reader_theme_publication_unsupported)
        is ServerException.Transport -> localizedContext.getString(R.string.error_network)
        is ServerException.Api -> when {
            isLogin && error.httpStatus in setOf(400, 401) -> localizedContext.getString(R.string.error_login_failed)
            error.httpStatus == 401 -> localizedContext.getString(R.string.error_unauthorized)
            error.httpStatus == 403 -> localizedContext.getString(R.string.error_forbidden)
            error.code == "BOOK_NOT_FOUND" -> localizedContext.getString(R.string.error_book_not_found)
            !error.serverMessage.isNullOrBlank() -> error.serverMessage
            else -> localizedContext.getString(R.string.error_server_status_fmt, error.httpStatus)
        }
    }

    // --- Social: Reviews, Profile, Activity & Notifications ---

    fun getDeviceReview(bookId: String): app.bookdock.android.model.DeviceBookReview? =
        vault.getBookReview(bookId)

    fun saveDeviceReview(
        bookId: String,
        draft: app.bookdock.android.model.ReviewDraft?,
        expected: app.bookdock.android.model.DeviceBookReview?,
    ): Result<app.bookdock.android.model.DeviceBookReview?> = runCatching {
        val review = if (draft != null) {
            draft.validatedFields()
            val now = maxOf(System.currentTimeMillis(), (expected?.updatedAt ?: 0L) + 1L)
            app.bookdock.android.model.DeviceBookReview(
                ratingHalves = draft.rating?.let { kotlin.math.round(it * 2.0).toInt() },
                title = draft.title?.trim().orEmpty(),
                body = draft.body.orEmpty(),
                bodyFormat = draft.bodyFormat,
                createdAt = expected?.createdAt ?: now,
                updatedAt = now,
            )
        } else {
            null
        }
        vault.saveBookReview(bookId, review, expected)
    }

    suspend fun loadLocalProfileSummary(): app.bookdock.android.model.ProfileReadingSummary = withContext(Dispatchers.IO) {
        val state = _state.value
        val books = state.deviceBooks.filter { it.deletedAtMs == null && (state.showsHiddenBooks || !it.hidden) }
        val summary = app.bookdock.android.data.device.DeviceReadingStatistics.compute(
            books = books,
            memberships = state.deviceCatalogSnapshot.membership,
            sessions = vault.listReadingSessions(),
            completions = vault.listReadingCompletions(),
            range = ArchiveStatsRange.ALL,
        ).summary
        app.bookdock.android.model.ProfileReadingSummary(
            totalSeconds = summary.totalSeconds,
            totalWordsRead = summary.totalWordsRead ?: 0,
            totalBooks = maxOf(summary.booksRead, books.size),
            finishedBooks = maxOf(summary.finishedBooks, books.count { it.readStatus == "finished" }),
            totalDays = summary.totalReadingDays,
            currentStreak = summary.currentStreak,
            longestStreak = summary.longestStreak,
        )
    }

    fun loadAllLocalReviews(): List<Pair<LibraryBookItem, app.bookdock.android.model.DeviceBookReview>> =
        _state.value.deviceBooks
            .filter { it.deletedAtMs == null }
            .mapNotNull { book ->
                vault.getBookReview(book.id)?.let { review -> LibraryBookItem.Device(book) to review }
            }
            .sortedByDescending { it.second.updatedAt }

    fun peekReviewContext(bookVersionId: String): app.bookdock.android.model.InstanceReviewContext? =
        activeServer?.cachedReviewContext(bookVersionId)

    fun peekReviewWorkContext(libraryId: String, libraryBookId: String): app.bookdock.android.model.InstanceReviewContext? =
        activeServer?.cachedReviewWorkContext(libraryId, libraryBookId)

    suspend fun loadReviewContext(bookVersionId: String, force: Boolean): Result<app.bookdock.android.model.InstanceReviewContext> =
        runCatching {
            val server = activeServer ?: throw IllegalStateException("Not connected")
            server.reviewContext(bookVersionId, force = force)
        }

    suspend fun loadReviewWorkContext(
        libraryId: String,
        libraryBookId: String,
        force: Boolean,
    ): Result<app.bookdock.android.model.InstanceReviewContext> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.reviewWorkContext(libraryId, libraryBookId, force = force)
    }

    suspend fun uploadReviewImage(
        bookVersionId: String,
        draftId: String,
        targetId: String?,
        file: java.io.File,
        fileName: String,
        mimeType: String,
    ): Result<String> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        val placeholder = app.bookdock.android.model.ReaderContentImage(
            id = draftId,
            name = fileName,
            mimeType = mimeType,
            size = file.length(),
            url = null,
        )
        val uploaded = server.uploadContentImage(
            domain = "review",
            bookId = bookVersionId,
            target = targetId,
            draft = draftId,
            image = placeholder,
            file = file,
        )
        uploaded.url ?: "/api/v1/content-files/${uploaded.id}"
    }

    suspend fun saveServerReview(
        bookVersionId: String,
        existing: app.bookdock.android.model.InstanceReview?,
        draft: app.bookdock.android.model.ReviewDraft,
    ): Result<app.bookdock.android.model.InstanceReview> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        if (existing != null) server.editReview(existing.id, draft)
        else server.createReview(draft, bookVersionId)
    }

    suspend fun deleteServerReview(reviewId: String): Result<Unit> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.deleteReview(reviewId)
    }

    internal suspend fun editServerIdea(
        mark: app.bookdock.android.model.ReaderMark,
        bookId: String? = null,
        imageStore: app.bookdock.android.ui.reader.IdeaImages? = null,
    ): Result<app.bookdock.android.model.ReaderMark> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        val resolvedBookId = bookId?.takeIf { it.isNotBlank() } ?: mark.bookId.orEmpty()
        val updated = uploadStagedIdeaImagesAndEdit(server, resolvedBookId, mark, imageStore)
        server.invalidateProfileCaches()
        server.invalidateLibraryActivityCaches()
        updated
    }

    suspend fun deleteServerIdea(ideaId: String): Result<Unit> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.deleteMark(ideaId)
        server.invalidateProfileCaches()
        server.invalidateLibraryActivityCaches()
        server.invalidateNotificationInbox()
    }

    suspend fun toggleReviewLike(reviewId: String, liked: Boolean): Result<Unit> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.reviewAction(reviewId, app.bookdock.android.data.server.IdeaAction.Like(null, liked))
    }

    suspend fun loadReviewDiscussion(reviewId: String): Result<app.bookdock.android.model.ReviewDiscussion> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.reviewDiscussion(reviewId)
    }

    suspend fun loadIdeaDiscussion(ideaId: String, revisionId: String?): Result<app.bookdock.android.data.server.IdeaDiscussion> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.ideaDiscussion(ideaId, revisionId)
    }

    suspend fun performReviewAction(reviewId: String, action: app.bookdock.android.data.server.IdeaAction): Result<Unit> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.reviewAction(reviewId, action)
    }

    suspend fun performIdeaAction(ideaId: String, action: app.bookdock.android.data.server.IdeaAction): Result<Unit> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.ideaAction(ideaId, action)
    }

    suspend fun cancelReviewImageDraft(draftId: String) {
        runCatching { activeServer?.cancelImageDraft(draftId) }
    }

    private fun contentImageCacheKey(account: ServerAccount, fileId: String): String =
        "cf:${account.scopeKey}:${sha256Hex(fileId).take(24)}"

    private fun contentImageDiskFile(account: ServerAccount, cacheKey: String): File =
        File(File(contentImageDiskCacheRoot, account.scopeKey), "${cacheKey.substringAfterLast(':')}.bin")

    fun peekContentImageBytes(fileId: String?): ByteArray? {
        if (fileId.isNullOrBlank()) return null
        val account = _state.value.connectedAccount ?: return null
        return contentImageCache.get(contentImageCacheKey(account, fileId))
    }

    suspend fun loadContentImageBytes(fileId: String): ByteArray? {
        val account = _state.value.connectedAccount ?: return null
        if (fileId.isBlank()) return null
        val key = contentImageCacheKey(account, fileId)
        contentImageCache.get(key)?.let { return it }
        val deferred = contentImageInFlight.computeIfAbsent(key) {
            scope.async(Dispatchers.IO) {
                try {
                    val diskFile = contentImageDiskFile(account, key)
                    val bytes = if (diskFile.exists() && diskFile.length() > 0L) {
                        runCatching { diskFile.readBytes() }.getOrNull()
                    } else {
                        val server = activeServer
                        if (server == null || server.account != account) return@async null
                        val fetched = runCatching { server.ideaImage(fileId) }.getOrNull()
                        if (fetched != null && fetched.isNotEmpty()) {
                            runCatching {
                                diskFile.parentFile?.mkdirs()
                                val tmp = File(diskFile.parentFile, "${diskFile.name}.tmp")
                                tmp.writeBytes(fetched)
                                if (diskFile.exists()) diskFile.delete()
                                if (!tmp.renameTo(diskFile)) {
                                    diskFile.writeBytes(fetched)
                                    tmp.delete()
                                }
                            }
                        }
                        fetched
                    }
                    if (bytes != null && bytes.isNotEmpty()) {
                        contentImageCache.put(key, bytes)
                    }
                    bytes
                } finally {
                    contentImageInFlight.remove(key)
                }
            }
        }
        return deferred.await()
    }

    suspend fun loadAvatarByKey(avatarKey: String): ByteArray? {
        val account = _state.value.connectedAccount ?: return null
        return loadAvatarCached(account, avatarKey, null)
    }

    fun peekReaderProfile(userId: String): app.bookdock.android.model.ReaderProfile? =
        activeServer?.cachedReaderProfile(userId)

    suspend fun loadReaderProfile(userId: String, force: Boolean): Result<app.bookdock.android.model.ReaderProfile> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.readerProfile(userId, force = force)
    }

    fun peekPersonalActivity(userId: String, filter: app.bookdock.android.model.PersonalActivityFilter): app.bookdock.android.model.ActivityPage? =
        activeServer?.cachedPersonalActivity(userId, filter)

    suspend fun loadPersonalActivity(
        userId: String,
        filter: app.bookdock.android.model.PersonalActivityFilter,
        cursor: String?,
        force: Boolean,
    ): Result<app.bookdock.android.model.ActivityPage> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.personalActivity(userId, filter, cursor, force = force)
    }

    fun peekLibraryActivity(libraryId: String, filter: app.bookdock.android.model.LibraryActivityFilter): app.bookdock.android.model.ActivityPage? =
        activeServer?.cachedLibraryActivity(libraryId, filter)

    suspend fun loadLibraryActivity(
        libraryId: String,
        filter: app.bookdock.android.model.LibraryActivityFilter,
        cursor: String?,
        groupEventId: String?,
        force: Boolean,
    ): Result<app.bookdock.android.model.ActivityPage> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.libraryActivity(libraryId, filter, cursor, groupEventId, force = force)
    }

    fun peekNotifications(unreadOnly: Boolean): app.bookdock.android.model.InteractionPage<app.bookdock.android.model.ReaderNotification>? =
        activeServer?.cachedNotifications(unreadOnly)

    suspend fun loadNotifications(
        page: Int,
        unreadOnly: Boolean,
        force: Boolean,
    ): Result<app.bookdock.android.model.InteractionPage<app.bookdock.android.model.ReaderNotification>> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.notifications(page, unreadOnly, force = force).also {
            refreshUnreadNotifications()
        }
    }

    suspend fun resolveNotificationTarget(id: String): Result<app.bookdock.android.model.ReaderNotificationTarget> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.notificationTarget(id)
    }

    suspend fun setNotificationRead(id: String, read: Boolean): Result<Unit> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.setNotificationRead(id, read)
        refreshUnreadNotifications()
    }

    suspend fun markAllNotificationsRead(): Result<Unit> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.markAllNotificationsRead()
        refreshUnreadNotifications()
    }

    suspend fun deleteNotification(id: String): Result<Unit> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.deleteNotification(id)
        refreshUnreadNotifications()
    }

    fun refreshUnreadNotifications() {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        scope.launch {
            runCatching { server.unreadNotifications() }.onSuccess { res ->
                if (activeServer === server && _state.value.connectedAccount == account) {
                    _state.update { it.copy(unreadNotificationCount = res.count) }
                }
            }
        }
    }

    suspend fun refreshProfilePreferences() {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        runCatching { server.fetchProfilePreferences() }.onSuccess { prefs ->
            if (activeServer === server && _state.value.connectedAccount == account) {
                _state.update { it.copy(profilePreferences = prefs) }
            }
        }
    }

    private fun checkProfileSession(server: BookDockServer, account: ServerAccount) {
        if (currentServer(account) !== server) throw CancellationException("Profile session changed")
    }

    suspend fun saveProfile(name: String, bio: String): Result<Pair<String, String>> = runCatching {
        val server = activeServer
        if (server == null) {
            val next = app.bookdock.android.data.device.LocalProfile(displayName = name, bio = bio)
            localProfileStore.save(next)
            _state.update { it.copy(localProfile = next) }
            name to bio
        } else {
            val account = _state.value.connectedAccount ?: throw CancellationException("Not connected")
            val current = _state.value.accountProfile
            val nextUsername = name.takeIf { current == null || it != current.username }
            val nextBio = bio.takeIf { current == null || it != current.bio.orEmpty() }
            if (nextUsername == null && nextBio == null) {
                return@runCatching (current?.username ?: name) to current?.bio.orEmpty()
            }
            val updated = server.updateAccountProfile(nextUsername, nextBio)
            checkProfileSession(server, account)
            val merged = updated.copy(
                displayName = updated.displayName ?: current?.displayName,
                bio = updated.bio ?: nextBio ?: current?.bio,
            )
            _state.update { it.copy(accountProfile = merged) }
            (merged.username.ifBlank { name }) to merged.bio.orEmpty()
        }
    }

    suspend fun uploadProfileAvatar(rawBytes: ByteArray): Result<Pair<String?, ByteArray?>> = runCatching {
        val compressed = app.bookdock.android.data.device.LocalProfileStore.compressToMaxSide(rawBytes, 512)
            ?: throw IllegalArgumentException("Invalid image")
        val server = activeServer
        if (server == null) {
            val saved = localProfileStore.saveAvatarBytes(compressed)
            _state.update { it.copy(localAvatarBytes = saved) }
            null to saved
        } else {
            val account = _state.value.connectedAccount ?: throw IllegalStateException("Not connected")
            val updated = server.uploadAvatar(compressed, "image/jpeg", "avatar.jpg")
            checkProfileSession(server, account)
            avatarCacheKey(account, updated.avatarKey, updated.avatarUrl)?.let { key ->
                avatarCache.put(key, compressed)
                runCatching {
                    val diskFile = avatarDiskFile(account, key)
                    diskFile.parentFile?.mkdirs()
                    diskFile.writeBytes(compressed)
                }
            }
            _state.update { st ->
                val prev = st.accountProfile
                st.copy(
                    accountProfile = updated.copy(
                        displayName = updated.displayName ?: prev?.displayName,
                        bio = updated.bio ?: prev?.bio,
                    ),
                )
            }
            updated.avatarKey to compressed
        }
    }

    suspend fun removeProfileAvatar(): Result<Unit> = runCatching {
        val server = activeServer
        if (server == null) {
            localProfileStore.removeAvatar()
            _state.update { it.copy(localAvatarBytes = null) }
        } else {
            val prevKey = _state.value.accountProfile?.avatarKey
            val prevUrl = _state.value.accountProfile?.avatarUrl
            val account = _state.value.connectedAccount ?: throw CancellationException("Not connected")
            val updated = server.deleteAvatar()
            checkProfileSession(server, account)
            avatarCacheKey(account, prevKey, prevUrl)?.let { key ->
                avatarCache.remove(key)
                runCatching { avatarDiskFile(account, key).delete() }
            }
            _state.update { st ->
                val prev = st.accountProfile
                st.copy(
                    accountProfile = updated.copy(
                        displayName = updated.displayName ?: prev?.displayName,
                        bio = updated.bio ?: prev?.bio,
                    ),
                )
            }
        }
    }

    suspend fun updateAccountPrivacy(
        isPublic: Boolean?,
        showStats: Boolean?,
        showShowcase: Boolean?,
        showActivity: Boolean?,
    ): Result<app.bookdock.android.model.ProfilePreferences> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        val account = _state.value.connectedAccount ?: throw CancellationException("Not connected")
        val updated = server.updateProfilePreferences(isPublic, showStats, showShowcase, showActivity)
        checkProfileSession(server, account)
        _state.update { it.copy(profilePreferences = updated) }
        updated
    }

    suspend fun changeAccountPassword(oldPassword: String, newPassword: String): Result<Unit> = runCatching {
        val server = activeServer ?: throw IllegalStateException("Not connected")
        server.changePassword(oldPassword, newPassword)
        // Per native architecture rule: confirmed password change invalidates session
        // while preserving any pending on-device reading queue.
        logout()
    }

    internal companion object {
        const val VISIBLE_REFRESH_COALESCE_MS = 5_000L

        fun prepareServerCoverChange(
            coverChange: app.bookdock.android.model.BookCoverChange,
        ): app.bookdock.android.model.BookCoverChange = when (coverChange) {
            is app.bookdock.android.model.BookCoverChange.Replace -> {
                val normalized = DeviceVaultDatabase.normalizeCoverToJpeg(coverChange.bytes)
                    ?: throw java.io.IOException("Invalid or oversized cover image")
                app.bookdock.android.model.BookCoverChange.Replace(
                    bytes = normalized,
                    mimeType = "image/jpeg",
                    extension = "jpg",
                )
            }
            else -> coverChange
        }

        fun buildPrivateBookMetadataPatch(
            baseRawBookmetaJson: String?,
            title: String,
            authors: List<String>,
            metadata: app.bookdock.android.model.DeviceBookMetadata,
            isCollectedShared: Boolean,
            descriptionChanged: Boolean,
            coverPaletteId: String?,
            updatePalette: Boolean,
        ): JSONObject = JSONObject().apply {
            put("title", title)
            put("authors", org.json.JSONArray(authors))
            if (isCollectedShared) {
                if (descriptionChanged) {
                    val trimmed = metadata.description?.trim().orEmpty()
                    put("descriptionOverride", if (trimmed.isEmpty()) JSONObject.NULL else trimmed)
                }
            } else {
                val bookmeta = baseRawBookmetaJson
                    ?.let { runCatching { JSONObject(it) }.getOrNull() }
                    ?: JSONObject()
                val nullKeys = buildList {
                    val iter = bookmeta.keys()
                    while (iter.hasNext()) {
                        val key = iter.next()
                        if (bookmeta.isNull(key)) add(key)
                    }
                }
                nullKeys.forEach(bookmeta::remove)

                fun putOrRemove(key: String, raw: String?) {
                    val trimmed = raw?.trim().orEmpty()
                    if (trimmed.isNotEmpty()) bookmeta.put(key, trimmed) else bookmeta.remove(key)
                }
                putOrRemove("description", metadata.description)
                putOrRemove("publisher", metadata.publisher)
                putOrRemove("published", metadata.published)
                putOrRemove("language", metadata.language)
                putOrRemove("isbn", metadata.isbn)
                val trimmedSeries = metadata.series?.trim().orEmpty()
                if (trimmedSeries.isNotEmpty()) {
                    bookmeta.put("series", trimmedSeries)
                    if (metadata.seriesIndex != null) bookmeta.put("seriesIndex", metadata.seriesIndex)
                    else bookmeta.remove("seriesIndex")
                } else {
                    bookmeta.remove("series")
                    bookmeta.remove("seriesIndex")
                }
                if (metadata.subjects.isNotEmpty()) {
                    bookmeta.put("subjects", org.json.JSONArray(metadata.subjects))
                } else {
                    bookmeta.remove("subjects")
                }
                put("bookmeta", bookmeta)
                if (updatePalette) {
                    put("coverPaletteId", coverPaletteId ?: JSONObject.NULL)
                }
            }
        }

        fun buildSharedVersionMetadataPatch(
            original: ServerBook,
            versionName: String,
            title: String,
            authors: List<String>,
            metadata: app.bookdock.android.model.DeviceBookMetadata,
        ): JSONObject = JSONObject().apply {
            if (versionName.trim() != original.versionName.orEmpty()) put("name", versionName.trim())
            if (title != original.title) put("title", title)
            if (authors != original.authors) put("authors", org.json.JSONArray(authors))
            if (metadata.description.orEmpty() != original.description.orEmpty()) {
                put("description", metadata.description.orEmpty())
            }
            // The server replaces meta wholesale. Only changed fields become overrides.
            val changes = JSONObject()
            fun textField(key: String, before: String?, after: String?) {
                val value = after?.trim().orEmpty()
                if (before.orEmpty().trim() != value) changes.put(key, value.ifEmpty { null } ?: JSONObject.NULL)
            }
            textField("publisher", original.publisher, metadata.publisher)
            textField("published", original.published, metadata.published)
            textField("language", original.language, metadata.language)
            textField("isbn", original.isbn, metadata.isbn)
            textField("series", original.series, metadata.series)
            if (original.seriesIndex != metadata.seriesIndex || (!original.series.isNullOrBlank() && metadata.series.isNullOrBlank())) {
                changes.put("seriesIndex", metadata.seriesIndex?.takeIf { !metadata.series.isNullOrBlank() } ?: JSONObject.NULL)
            }
            if (original.subjects != metadata.subjects) {
                changes.put("subjects", if (metadata.subjects.isEmpty()) JSONObject.NULL else org.json.JSONArray(metadata.subjects))
            }
            if (changes.length() > 0) {
                val raw = original.rawBookmetaJson?.let { JSONObject(it) } ?: JSONObject()
                changes.keys().forEach { raw.put(it, changes.get(it)) }
                put("meta", raw)
            }
        }
    }
}
