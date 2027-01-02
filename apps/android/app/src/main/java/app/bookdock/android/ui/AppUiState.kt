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
import app.bookdock.android.data.server.*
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

internal data class VisibleCatalogScope(
    val server: BookDockServer,
    val libraryId: String?,
    val filters: VisibleCatalogFilters,
    val readingChanges: Long,
)

internal data class VisibleCatalogFilters(
    val source: LibrarySourceFilter,
    val search: String,
    val fullSearch: Boolean,
    val showHidden: Boolean,
    val author: String?,
    val series: String?,
    val sortField: BookSortField,
    val sortOrder: BookSortOrder,
)

internal fun AppUiState.visibleCatalogFilters() = VisibleCatalogFilters(
    sourceFilter, searchQuery.trim(), fullLibrarySearch, showsHiddenBooks, authorFilter, seriesFilter,
    effectiveSortField, effectiveSortOrder,
)


internal data class StatsKey(
    val from: String?, val to: String?, val breakdown: Boolean, val heatmap: Boolean,
    val account: String?, val hidden: Boolean, val day: LocalDate, val zone: String,
)

internal data class CachedNotes(
    val marks: List<ReaderMark>,
    val reviews: List<ArchiveReviewItem>,
    val revision: String,
)

internal data class RecentDetail(
    val catalog: ServerBook,
    val directorySession: Long,
    val versions: List<ServerBook>,
    val expiresAt: Long,
)
