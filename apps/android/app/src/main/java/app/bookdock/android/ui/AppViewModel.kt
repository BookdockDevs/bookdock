package app.bookdock.android.ui

import android.content.Context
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
    val offlineMode: Boolean = false,
    val opening: Boolean = false,
    val openError: String? = null,
    val displayedProgressVersion: Long? = null,
    val pendingRemoteSync: RemotePositionUpdate? = null,
    val remountKey: Int = 0,
    val ready: Boolean = false,
    val needsBackgroundRevalidate: Boolean = false,
    val viewport: ReaderViewport = ReaderViewport(),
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
    val sourceFilter: LibrarySourceFilter = LibrarySourceFilter.ALL,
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
    val catalogInitialized: Boolean = false,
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

    // Transient feedback
    val toastMessage: String? = null,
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

    private fun applyLocalProgress(book: ServerBook): ServerBook {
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

        internal fun sortLibraryItems(
            items: List<LibraryBookItem>,
            field: BookSortField,
            order: BookSortOrder,
        ): List<LibraryBookItem> {
            val baseComparator: Comparator<LibraryBookItem> = when (field) {
                BookSortField.LAST_READ -> compareBy<LibraryBookItem> { it.lastReadAtMs ?: it.addedAtMs }
                BookSortField.TITLE -> Comparator { a, b -> a.title.compareTo(b.title, ignoreCase = true) }
                BookSortField.AUTHOR -> Comparator { a, b ->
                    val aa = a.displayAuthor.orEmpty()
                    val bb = b.displayAuthor.orEmpty()
                    when {
                        aa.isEmpty() && bb.isEmpty() -> a.title.compareTo(b.title, ignoreCase = true)
                        aa.isEmpty() -> 1
                        bb.isEmpty() -> -1
                        else -> aa.compareTo(bb, ignoreCase = true)
                    }
                }
                BookSortField.PROGRESS -> compareBy<LibraryBookItem> { it.progressPercent }
                BookSortField.SIZE -> compareBy<LibraryBookItem> { it.fileSize }
                BookSortField.CREATED_AT -> compareBy<LibraryBookItem> { it.addedAtMs }
            }
            val ordered = if (order == BookSortOrder.DESC) baseComparator.reversed() else baseComparator
            return items.sortedWith(
                compareByDescending<LibraryBookItem> { it.pinned }
                    .then(ordered)
                    .thenBy { it.stableId }
            )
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
    val readingResources = app.bookdock.android.data.device.ReadingResourcesStore(appContext)
    val readingOrderSync = app.bookdock.android.data.ReadingOrderSync(appContext)
    private val replacementStore = ReadingReplacementStore(appContext.filesDir)
    val sessionStore = SessionStore(appContext)
    val catalogSync = CatalogSync(appContext)
    val remoteStore = RemoteReadingStore(appContext)
    private val deviceCatalog = DeviceCatalogStore(appContext)
    private val importer = DeviceBookImporter(appContext, vault)
    private val transferSource = DeviceVaultTransferSource(vault, deviceCatalog)
    private val bookTransfer = BookTransfer(File(appContext.filesDir, "Transfers"), transferSource)
    private val uploadJobs = mutableMapOf<String, Job>()
    private val uploadVisibilityJobs = mutableMapOf<String, Job>()

    private val _state = MutableStateFlow(
        AppUiState(
            appThemeMode = prefs.loadAppThemeMode(),
            appearance = prefs.loadAppearance(),
            gridColumns = prefs.loadGridColumns(),
            coverDisplayMode = prefs.loadCoverDisplayMode(),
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
    private val missingCovers = LruCache<String, Long>(256)
    private val coverCache = LruCache<String, ByteArray>(96)
    private val avatarCache = LruCache<String, ByteArray>(16)
    private val coverDiskCacheRoot = File(appContext.cacheDir, "Covers").apply { mkdirs() }
    private val avatarDiskCacheRoot = File(appContext.cacheDir, "Avatars").apply { mkdirs() }

    init {
        registerConnectivityMonitor()
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { transferSource.recoverCleanup() } }
                .onFailure { showToast(localizedContext.getString(R.string.directory_read_error)) }
            reloadDeviceBooks()
            restoreSavedSession()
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
                val source = prefs.buildThemeSource(state.appearance, reader.content.bookKey, account, state.accountReaderTheme)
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
                val source = prefs.buildThemeSource(state.appearance, reader.content.bookKey, account, state.accountReaderTheme)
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
                val source = prefs.buildThemeSource(state.appearance, reader.content.bookKey, account, state.accountReaderTheme)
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
        _state.update { it.copy(showsHiddenBooks = show, serverSearchBooks = null).reconcileDirectory() }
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
        if (origin.directorySession != current.directorySession || origin.activeLibrary?.id != current.activeLibrary?.id ||
            origin.connectedAccount != current.connectedAccount || origin.personalLibrary?.id != current.personalLibrary?.id ||
            origin.sourceFilter != current.sourceFilter || origin.viewingTrash != current.viewingTrash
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
            if (e is ServerException && e.isPermissionOrMissing && !isPersonal) denied = true
            firstError = firstError ?: directoryMessage(e)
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
        _state.update {
            if (snapshot.version < it.deviceCatalogSnapshot.version) it
            else it.copy(deviceCatalogSnapshot = snapshot, deviceCatalogUnavailable = false).reconcileDirectory()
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
                searchQuery = "",
                serverSearchBooks = null,
                serverSearchLoading = false,
                authorFilter = null,
                seriesFilter = null,
                selectedShelfId = null,
                selectedCategoryPath = null,
                selectedTagName = null,
            )
        }
    }

    fun setViewingTrash(viewing: Boolean) {
        if (viewing && _state.value.activeLibrary != null) selectLibrary(null)
        _state.update { it.copy(viewingTrash = viewing) }
        refreshLibrarySearch()
        if (viewing) refreshTrash()
    }

    fun refreshTrash() {
        scope.launch {
            reloadDeviceBooks()
            val server = activeServer ?: return@launch
            val account = _state.value.connectedAccount ?: return@launch
            _state.update { it.copy(loadingTrash = true) }
            try {
                val trashed = server.listTrashBooks()
                if (activeServer === server && _state.value.connectedAccount == account) {
                    _state.update { it.copy(trashedServerBooks = trashed, loadingTrash = false) }
                }
            } catch (e: IOException) {
                if (activeServer === server && _state.value.connectedAccount == account) {
                    _state.update { it.copy(loadingTrash = false) }
                    showToast(formatServerError(e as? ServerException ?: ServerException.Transport(e)))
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

    private var recentDetail: RecentDetail? = null

    fun openBookDetail(item: LibraryBookItem) {
        detailJob?.cancel()
        val state = _state.value
        val book = (item as? LibraryBookItem.Server)?.book
        val warm = recentDetail?.takeIf {
            book != null && it.catalog == book && it.directorySession == state.directorySession &&
                state.detailBookId == null && android.os.SystemClock.elapsedRealtime() < it.expiresAt &&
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
            if (warm != null && warm.versions.isNotEmpty()) next.withVersions(warm.catalog, warm.versions) else next
        }
        if (item is LibraryBookItem.Server && warm == null) loadBookDetail(item)
    }

    private fun loadBookDetail(item: LibraryBookItem.Server) {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        recentDetail = null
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
                recentDetail = RecentDetail(item.book, state.directorySession, state.sharedDetailVersions,
                    android.os.SystemClock.elapsedRealtime() + 30_000L)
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
        val oldKey = item.coverIdentity(_state.value.connectedAccount?.scopeKey)
        missingCovers.remove(oldKey)
        coverCache.remove(oldKey)
        app.bookdock.android.ui.library.evictCoverAccent(oldKey)
        val scope = _state.value.connectedAccount?.scopeKey
        if (scope != null && !item.isDevice) {
            val diskFile = File(File(coverDiskCacheRoot, scope), "${sha256Hex(oldKey).take(24)}.bin")
            runCatching { diskFile.delete() }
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
        val server = activeServer ?: return null
        val account = server.account ?: return null
        val bytes = try {
            server.personalSourceIcon(provider.removePrefix("personal:"))
        } catch (_: IOException) {
            null
        }
        return bytes?.takeIf { server === activeServer && server.account == account }
    }

    suspend fun loadMetadataLookupProviders(): List<app.bookdock.android.model.MetadataLookupProvider> {
        val server = activeServer ?: return emptyList()
        val account = _state.value.connectedAccount ?: return emptyList()
        val config = runCatching { server.metadataConfiguration() }.getOrDefault(app.bookdock.android.model.MetadataLookupConfiguration())
        val personal = runCatching { server.metadataSources() }.getOrDefault(emptyList())
        if (activeServer !== server || _state.value.connectedAccount != account) return emptyList()
        return buildList {
            add(app.bookdock.android.model.MetadataLookupProvider("douban", localizedContext.getString(R.string.metadata_source_douban), hasDetail = true))
            if (config.weread) {
                add(app.bookdock.android.model.MetadataLookupProvider("weread", localizedContext.getString(R.string.metadata_source_weread), hasDetail = true))
            }
            add(app.bookdock.android.model.MetadataLookupProvider("qidian", localizedContext.getString(R.string.metadata_source_qidian), hasDetail = true))
            if (config.googlebooks) {
                add(app.bookdock.android.model.MetadataLookupProvider("googlebooks", "Google Books", hasDetail = false))
            }
            add(app.bookdock.android.model.MetadataLookupProvider("openlibrary", "Open Library", hasDetail = false))
            add(app.bookdock.android.model.MetadataLookupProvider("bangumi", "Bangumi", hasDetail = false))
            addAll(personal)
        }
    }

    suspend fun searchMetadata(
        provider: String,
        query: String,
        weReadScope: String? = null,
    ): List<app.bookdock.android.model.MetadataSearchCandidate> {
        val server = activeServer ?: throw ServerException.InvalidAddress()
        val account = _state.value.connectedAccount ?: throw ServerException.InvalidAddress()
        val results = server.searchMetadata(provider, query, weReadScope)
        if (activeServer !== server || _state.value.connectedAccount != account) throw CancellationException("account_changed")
        return results
    }

    suspend fun fetchMetadataDetail(
        provider: String,
        id: String,
    ): app.bookdock.android.model.MetadataSearchCandidate? {
        val server = activeServer ?: return null
        val account = _state.value.connectedAccount ?: return null
        val detail = server.metadataDetail(provider, id)
        if (activeServer !== server || _state.value.connectedAccount != account) return null
        return detail
    }

    suspend fun fetchMetadataCover(provider: String, url: String): ByteArray? {
        val server = activeServer ?: return null
        val account = _state.value.connectedAccount ?: return null
        return try {
            val bytes = server.metadataCover(provider, url)
            if (activeServer !== server || _state.value.connectedAccount != account) null else bytes
        } catch (_: Exception) {
            null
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
                    replacementStore.exportRules(ReadingContent.Device(book.id, book.contentRevision, book.format), server, account)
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
            server.fetchCoverBytes(item.book.id, item.book.coverUrl, original = true)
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
        if (recentDetail?.versions != _state.value.sharedDetailVersions) recentDetail = null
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
        when (item) {
            is LibraryBookItem.Device -> {
                if (_state.value.isMigrating(item.book.id) || bookTransfer.isActive(item.book.id)) {
                    showToast(localizedContext.getString(R.string.upload_book_busy))
                    return
                }
                scope.launch {
                    withContext(Dispatchers.IO) { vault.moveToTrash(item.book.id, clearReadingData) }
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
        when (item) {
            is LibraryBookItem.Device -> {
                scope.launch {
                    withContext(Dispatchers.IO) { vault.permanentlyDeleteBook(item.book.id); removeDeviceMembership(item.book.id) }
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
        val targets = _state.value.visibleBooks.takeIf { _state.value.viewingTrash }.orEmpty()
        if (targets.isEmpty()) return
        val server = activeServer
        val account = _state.value.connectedAccount
        scope.launch {
            var failed = 0
            for (item in targets) {
                when (item) {
                    is LibraryBookItem.Device -> {
                        withContext(Dispatchers.IO) { vault.permanentlyDeleteBook(item.book.id); removeDeviceMembership(item.book.id) }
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

    private suspend fun restoreSavedSession() {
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
        activateServer(server, saved.account, profile = null)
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
        val oldServer = activeServer
        sessionStore.clear()
        clearServerConnection()
        showToast(localizedContext.getString(R.string.signed_out))
        if (oldServer != null) {
            scope.launch(Dispatchers.IO) { oldServer.logout() }
        }
    }

    private fun clearServerConnection() {
        librarySearchJob?.cancel()
        detailJob?.cancel()
        stopReaderWarmup()
        clearAllUploadStates()
        activeServer?.readerRequests?.close()
        activeServer = null
        cancelReaderReads()
        recentVisibleRefresh = null
        visibleRefreshJob?.cancel()
        reconnectSyncJob?.cancel()
        releaseTemporaryReaderFile()
        debouncedFlushJob?.cancel()
        remoteStore.clearSessionGrants()
        recentDetail = null
        missingCovers.evictAll()
        coverCache.evictAll()
        avatarCache.evictAll()
        prefs.saveRestoringPersonalLibraryName(null)
        _state.update {
            it.copy(
                directorySession = it.directorySession + 1,
                connectedAccount = null,
                accountReaderTheme = null,
                accountProfile = null,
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
    }

    private fun activateServer(server: BookDockServer, account: ServerAccount, profile: AccountProfile?) {
        val switchingAccount = activeServer != null && activeServer?.account != account
        val replacingConnection = activeServer != null && activeServer !== server
        if (replacingConnection) {
            stopReaderWarmup()
            clearAllUploadStates()
            activeServer?.readerRequests?.close()
            cancelReaderReads()
            remoteStore.clearSessionGrants()
            recentDetail = null
            missingCovers.evictAll()
            coverCache.evictAll()
            releaseTemporaryReaderFile()
        }
        activeServer = server
        val downloaded = remoteStore.downloadedBookIds(account)
        val syncSummary = remoteStore.getSyncStatus(account)
        val localProgress = remoteStore.localCatalogProgress(account)
        // Cold-start fast-path: restore cached libraries & personal catalog snapshot before network revalidation.
        val cachedMeta = catalogSync.loadAccountMetadata(account)
        val cachedLibs = cachedMeta?.libraries.orEmpty()
        val cachedPersonalLib = cachedLibs.firstOrNull { it.isPrivate }
        val cachedPersonalId = cachedPersonalLib?.id
        if (cachedPersonalLib != null) {
            prefs.saveRestoringPersonalLibraryName(cachedPersonalLib.name)
        }
        val cachedBooks = cachedPersonalId?.let { catalogSync.loadCachedBooks(account, it) }
        val cachedVis = cachedPersonalId?.let { catalogSync.loadVisibility(account, it) }
        val cachedDir = cachedPersonalId?.let { catalogSync.loadDirectorySnapshot(account, it) }
        _state.update {
            it.copy(
                directorySession = it.directorySession + 1,
                connectedAccount = account,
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
                localServerProgress = localProgress,
                downloadedBookIds = downloaded,
                syncStatus = syncSummary,
                catalogInitialized = it.catalogInitialized || cachedBooks != null,
                libraryLoadError = null,
                activeReader = it.activeReader?.takeUnless { reader -> replacingConnection && reader.content is ReadingContent.Server },
            )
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

    private suspend fun reloadDeviceBooks() {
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
            )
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
        if (_state.value.serverBooks.isEmpty() && warmLibId != null) {
            val cached = withContext(Dispatchers.IO) { catalogSync.loadCachedBooks(account, warmLibId) }
            if (cached != null && isCurrentRequest()) {
                _state.update { it.copy(serverBooks = cached, catalogInitialized = true) }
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

            val downloaded = withContext(Dispatchers.IO) { remoteStore.downloadedBookIds(account) }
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
                    catalogVisibility = fetchedVisibility,
                    cachedCatalogVisibility = cachedVisibility,
                    visibilityLoadedLibraryId = visLibId,
                    localServerProgress = remoteStore.localCatalogProgress(account),
                    downloadedBookIds = downloaded,
                    loadingCatalog = false,
                    userRefreshing = false,
                    catalogInitialized = true,
                    libraryLoadError = null,
                    syncStatus = remoteStore.getSyncStatus(account),
                )
            }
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
            val hasCache = _state.value.visibleBooks.isNotEmpty()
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
            val hasCache = _state.value.visibleBooks.isNotEmpty()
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

    fun importDeviceUri(uri: Uri) = importDeviceUris(listOf(uri))

    fun importDeviceUris(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.importingDeviceBook) return
        scope.launch {
            _state.update { it.copy(importingDeviceBook = true) }
            try {
                if (uris.size == 1) {
                    try {
                        val book = importer.importUri(uris.first())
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
                        lastImported = importer.importUri(uri)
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
        scope.launch {
            withContext(Dispatchers.IO) { vault.deleteBook(book.id, clearReadingData); removeDeviceMembership(book.id) }
            reloadDeviceBooks()
            refreshStorageSummary()
        }
    }

    fun deleteDeviceBooks(books: List<DeviceBook>, clearReadingData: Boolean) {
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
        if (books.isEmpty()) return
        scope.launch {
            val moved = withContext(Dispatchers.IO) {
                books.count { book ->
                    if (_state.value.isMigrating(book.id) || bookTransfer.isActive(book.id)) {
                        return@count false
                    }
                    try {
                        vault.moveToTrash(book.id, clearReadingData = false) != null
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

    fun refreshStorageSummary() {
        scope.launch {
            val account = _state.value.connectedAccount
            val serverBooksById = _state.value.serverBooks.associateBy { it.id }
            val deviceBooks = _state.value.deviceBooks + _state.value.trashedDeviceBooks
            val (serverEntries, deviceSizes) = withContext(Dispatchers.IO) {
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
            if (_state.value.connectedAccount != account) return@launch
            _state.update {
                it.copy(
                    cachedServerStorage = serverEntries,
                    deviceBookStorageBytes = deviceSizes,
                )
            }
        }
    }

    fun clearServerBookCaches(bookIds: List<String>) {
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
                showToast(localizedContext.getString(R.string.cached_for_offline_fmt, book.title))
            } catch (e: IOException) {
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                _state.update { it.copy(downloadingBookIds = it.downloadingBookIds - book.id) }
                showToast(formatServerError(e as? ServerException ?: ServerException.Transport(e)))
            }
        }
    }

    fun removeServerDownload(book: ServerBook) {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        scope.launch {
            try {
                remoteStore.removeDownload(account, book.id)
                val downloaded = withContext(Dispatchers.IO) { remoteStore.downloadedBookIds(account) }
                if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                _state.update { it.copy(downloadedBookIds = downloaded) }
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

    private fun loadOpeningReplacements(
        content: ReadingContent,
        offline: Boolean = false,
    ): suspend () -> String {
        val server = activeServer
        val account = _state.value.connectedAccount
        val opening = OpeningReplacementRules()
        readerRulesJob = scope.launch {
            replacementStore.open(content, server, account, offline, opening)
        }.also { job ->
            job.invokeOnCompletion { opening.publishCached("[]") }
        }
        return opening::freeze
    }

    fun openSampleBook() {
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

    fun openBook(item: LibraryBookItem) {
        val book = (item as? LibraryBookItem.Server)?.book
        if (book == null || book.id != readerWarmupCandidate?.id ||
            book.revisionId != readerWarmupCandidate?.revisionId
        ) stopReaderWarmup()
        cancelReaderReads()
        val gen = sessionGenerationCounter.incrementAndGet()
        when (item) {
            is LibraryBookItem.Device -> {
                if (_state.value.isMigrating(item.book.id) || bookTransfer.isActive(item.book.id)) {
                    showToast(localizedContext.getString(R.string.upload_book_busy))
                    return
                }
                val file = vault.epubFile(item.book.id)
                if (!file.exists() || file.length() <= 0L) {
                    showToast(localizedContext.getString(R.string.import_error_open))
                    return
                }
                val content = ReadingContent.Device(
                    bookId = item.book.id,
                    revisionId = item.book.contentRevision,
                    format = item.book.format,
                )
                val progress = vault.getProgress(item.book.id, item.book.contentRevision)
                val replacements = loadOpeningReplacements(content)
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
                            initialProgress = remoteStore.getLocalSnapshotProgress(account, item.book.id),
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
                        val replacements = loadOpeningReplacements(resolvedContent, opened.offlineMode)
                        _state.update { st ->
                            if (st.activeReader?.generation != gen) st
                            else st.copy(
                                activeReader = st.activeReader.copy(
                                    title = opened.book.title.ifBlank { item.title },
                                    content = resolvedContent,
                                    source = pubSource,
                                    initialProgress = opened.progress,
                                    resolveReplacementRules = replacements,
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
        val server = activeServer
        val account = _state.value.connectedAccount
        val serverSave = lastServerProgressSaveJob
        _state.update { it.copy(activeReader = null) }
        cancelReaderReads()
        stopReaderWarmup()
        releaseTemporaryReaderFile()

        if (closing.content is ReadingContent.Server) debouncedFlushJob?.cancel()
        scope.launch {
            if (closing.content is ReadingContent.Device) {
                lastDeviceProgressSaveJob?.join()
                reloadDeviceBooks()
            }
            if (server != null && account != null) {
                if (closing.content is ReadingContent.Server) {
                    serverSave?.join()
                    runCatching { flushPendingWrites(server, account) }
                }
                refreshVisibleLibrary(server, account, allowRecent = true)
            }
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
            if (isCurrent()) _state.update { it.copy(trashedServerBooks = books) }
            false
        } catch (error: ServerException) {
            if (isCurrent() && error.isPermissionOrMissing) {
                _state.update { it.copy(trashedServerBooks = emptyList()) }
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
            visibleRefreshJob = scope.launch { refreshVisibleLibrary(server, account) }
        }
    }

    fun onAppForegrounded() {
        appForegrounded = true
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
        stopReaderWarmup()
        readerRevalidation?.cancel()
        visibleRefreshJob?.cancel()
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        debouncedFlushJob?.cancel()
        val pendingSave = lastServerProgressSaveJob
        scope.launch {
            pendingSave?.join()
            runCatching { flushPendingWrites(server, account) }
        }
    }

    fun currentServer(account: ServerAccount): BookDockServer? =
        activeServer?.takeIf { it.account == account && _state.value.connectedAccount == account }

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
        val font = readingResources.deviceFonts().firstOrNull { it.id == localId }
            ?: throw IOException("Font not found")
        val uploaded = server.uploadFont(readingResources.fontFile(font.id), font.filename, font.mime)
        if (activeServer !== server || _state.value.connectedAccount != account) {
            throw ServerException.Api(403, "FORBIDDEN", null)
        }
        readingResources.rememberFontUpload(
            localId = localId,
            reference = app.bookdock.android.data.device.AccountReadingResourceRef(
                instance = account.instanceUrl,
                userId = account.userId,
                id = uploaded.id,
            ),
        )
        prefs.replaceFontInOrder(localId, uploaded.id)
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

    suspend fun loadReaderThemeResource(
        account: ServerAccount?, kind: String, id: String, cacheOnly: Boolean,
    ): PublicationEntryBytes? = withContext(Dispatchers.IO) {
        if (kind !in setOf("font", "image") ||
            !Regex("[A-Za-z0-9_-]{1,100}").matches(id)
        ) return@withContext null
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

    fun peekCoverBytes(item: LibraryBookItem): ByteArray? =
        coverCache.get(item.coverIdentity(_state.value.connectedAccount?.scopeKey))

    suspend fun loadCoverBytes(item: LibraryBookItem): ByteArray? {
        val account = _state.value.connectedAccount
        val server = activeServer
        val accountScope = account?.scopeKey
        val cacheKey = item.coverIdentity(accountScope)
        return withContext(Dispatchers.IO) {
            coverCache.get(cacheKey)?.let { return@withContext it }
            missingCovers.get(cacheKey)?.let { until ->
                if (android.os.SystemClock.elapsedRealtime() < until) return@withContext null
            }
            val bytes = when (item) {
                is LibraryBookItem.Device -> {
                    if (!item.book.hasCover) null
                    else vault.coverFile(item.book.id).takeIf { it.exists() && it.length() > 0L }?.readBytes()
                }
                is LibraryBookItem.Server -> {
                    val diskFile = accountScope?.let { scope ->
                        File(File(coverDiskCacheRoot, scope), "${sha256Hex(cacheKey).take(24)}.bin")
                    }
                    if (diskFile != null && diskFile.exists() && diskFile.length() > 0L) {
                        diskFile.readBytes()
                    } else {
                        if (server == null || server.account != account || activeServer !== server) return@withContext null
                        val fetched = try {
                            server.fetchCoverBytes(item.book.id, item.book.coverUrl)
                        } catch (_: ServerException.Api) {
                            if (server.account == account && activeServer === server) {
                                missingCovers.put(cacheKey, android.os.SystemClock.elapsedRealtime() + 60_000L)
                            }
                            null
                        }
                        if (server.account != account || activeServer !== server) return@withContext null
                        if (fetched != null && fetched.isNotEmpty() && diskFile != null) {
                            runCatching {
                                diskFile.parentFile?.mkdirs()
                                diskFile.writeBytes(fetched)
                            }
                        }
                        fetched
                    }
                }
            }
            if (bytes != null && bytes.isNotEmpty()) {
                coverCache.put(cacheKey, bytes)
            }
            bytes
        }
    }

    private fun avatarCacheKey(account: ServerAccount, avatarKey: String?, avatarUrl: String?): String? {
        val token = avatarKey?.takeIf { it.isNotBlank() } ?: avatarUrl?.takeIf { it.isNotBlank() } ?: return null
        return "av:${account.scopeKey}:${sha256Hex(token).take(20)}"
    }

    fun peekAvatarBytes(account: ServerAccount?, profile: AccountProfile?): ByteArray? {
        if (account == null || profile == null) return null
        val key = avatarCacheKey(account, profile.avatarKey, profile.avatarUrl) ?: return null
        return avatarCache.get(key)
    }

    suspend fun loadAvatarBytes(account: ServerAccount?, profile: AccountProfile?): ByteArray? = withContext(Dispatchers.IO) {
        if (account == null || profile == null) return@withContext null
        val key = avatarCacheKey(account, profile.avatarKey, profile.avatarUrl) ?: return@withContext null
        avatarCache.get(key)?.let { return@withContext it }
        val diskFile = File(File(avatarDiskCacheRoot, account.scopeKey), "${key.substringAfterLast(':')}.bin")
        val bytes = if (diskFile.exists() && diskFile.length() > 0L) {
            diskFile.readBytes()
        } else {
            val server = activeServer ?: return@withContext null
            if (server.account != account) return@withContext null
            val fetched = server.fetchAvatarBytes(profile.avatarKey, profile.avatarUrl)
            if (fetched != null && fetched.isNotEmpty()) {
                runCatching {
                    diskFile.parentFile?.mkdirs()
                    diskFile.writeBytes(fetched)
                }
            }
            fetched
        }
        if (bytes != null && bytes.isNotEmpty()) {
            avatarCache.put(key, bytes)
        }
        bytes
    }

    // --- Device Book Upload & Migration ---

    fun migrateDeviceBook(deviceBookId: String, removeDeviceCopy: Boolean = true) {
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

    fun showToast(message: String) {
        showActionToast(message, null, null)
    }

    private fun showActionToast(message: String, actionLabel: String?, action: (() -> Unit)?) {
        toastJob?.cancel()
        toastAction = action
        _state.update { it.copy(toastMessage = message, toastActionLabel = actionLabel) }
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
