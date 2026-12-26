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
import app.bookdock.android.data.device.DevicePreferences
import app.bookdock.android.data.device.DeviceVaultDatabase
import app.bookdock.android.data.device.ImportException
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.CachedServerBookEntry
import app.bookdock.android.data.server.CatalogSync
import app.bookdock.android.data.server.LocalCatalogProgress
import app.bookdock.android.data.server.OpenedServerPublication
import app.bookdock.android.data.server.PublicationEntryBytes
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.data.server.SessionCorruptException
import app.bookdock.android.data.server.SessionStore
import app.bookdock.android.data.server.retryReadingReconnect
import app.bookdock.android.model.AccountProfile
import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.GridColumnsMode
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.LibrarySourceFilter
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderOverrideGroup
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.SyncStatusSummary
import app.bookdock.android.model.ThemeMode
import app.bookdock.android.model.sha256Hex
import app.bookdock.android.reader.PublicationSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
    val offlineMode: Boolean = false,
    val opening: Boolean = false,
    val openError: String? = null,
    val displayedProgressVersion: Long? = null,
    val pendingRemoteSync: ReadingProgress? = null,
    val remountKey: Int = 0,
)

data class CachedServerStorageItem(
    val bookId: String,
    val title: String,
    val author: String?,
    val format: String,
    val bytes: Long,
    val isExplicitDownload: Boolean,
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
    val showsHiddenBooks: Boolean = false,
    val searchQuery: String = "",
    val viewingTrash: Boolean = false,

    // Server / account state
    val connectedAccount: ServerAccount? = null,
    val accountProfile: AccountProfile? = null,
    val libraries: List<ServerLibrary> = emptyList(),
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
    val localServerProgress: Map<String, LocalCatalogProgress> = emptyMap(),
    val downloadedBookIds: Set<String> = emptySet(),
    val downloadingBookIds: Set<String> = emptySet(),
    val cachedServerStorage: List<CachedServerStorageItem> = emptyList(),
    val deviceBookStorageBytes: Map<String, Long> = emptyMap(),
    val loadingCatalog: Boolean = false,
    val catalogInitialized: Boolean = false,
    val libraryLoadError: String? = null,
    val importingDeviceBook: Boolean = false,
    val highlightedBookId: String? = null,

    // Active detail & reader
    val detailBookId: String? = null,
    val serverBookDetails: Map<String, ServerBook> = emptyMap(),
    val loadingDetailBookId: String? = null,
    val activeReader: ActiveReaderSession? = null,

    // Transient feedback
    val toastMessage: String? = null,
) {
    val isConnected: Boolean get() = connectedAccount != null

    val totalStorageBytes: Long
        get() = cachedServerStorage.sumOf { it.bytes } + deviceBookStorageBytes.values.sum()

    val personalLibrary: ServerLibrary?
        get() = libraries.firstOrNull { it.isPrivate }

    val sharedLibraries: List<ServerLibrary>
        get() = libraries.filter { it.isShared && it.isJoined }

    val trashCount: Int
        get() = trashedDeviceBooks.size + if (isConnected) trashedServerBooks.size else 0

    val hasActiveFilters: Boolean
        get() = searchQuery.isNotBlank() ||
            (isConnected && activeLibrary == null && sourceFilter != LibrarySourceFilter.ALL) ||
            showsHiddenBooks

    private fun applyLocalProgress(book: ServerBook): ServerBook {
        val local = localServerProgress[book.id] ?: return book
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
            val base = serverBooks.firstOrNull { it.id == id }
                ?: trashedServerBooks.firstOrNull { it.id == id }
                ?: serverBookDetails[id]
                ?: return null
            val merged = serverBookDetails[id]?.let { detail ->
                base.copy(
                    title = detail.title.ifBlank { base.title },
                    authors = detail.authors.ifEmpty { base.authors },
                    wordCount = detail.wordCount ?: base.wordCount,
                    description = detail.description ?: base.description,
                    publisher = detail.publisher ?: base.publisher,
                    language = detail.language ?: base.language,
                    published = detail.published ?: base.published,
                    isbn = detail.isbn ?: base.isbn,
                    series = detail.series ?: base.series,
                    seriesIndex = detail.seriesIndex ?: base.seriesIndex,
                    createdAtMs = detail.createdAtMs ?: base.createdAtMs,
                    fileSize = if (detail.fileSize > 0L) detail.fileSize else base.fileSize,
                    pinned = base.pinned,
                    hidden = base.hidden,
                )
            } ?: base
            return LibraryBookItem.Server(
                book = applyLocalProgress(merged),
                isDownloaded = id in downloadedBookIds,
            )
        }
        return null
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

            if (activeLibrary != null) {
                val items = serverBooks
                    .filter { showsHiddenBooks || !it.hidden }
                    .map { sb ->
                        LibraryBookItem.Server(
                            book = applyLocalProgress(sb),
                            isDownloaded = sb.id in downloadedBookIds,
                        )
                    }
                    .filter { matchesSearch(it, query) }
                return sortLibraryItems(items, sortField, sortOrder)
            }

            val deviceItems = deviceBooks
                .filter { showsHiddenBooks || !it.hidden }
                .map { LibraryBookItem.Device(it) }
            val serverItems = if (isConnected) {
                serverBooks
                    .filter { showsHiddenBooks || !it.hidden }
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
            }.filter { matchesSearch(it, query) }

            return sortLibraryItems(combined, sortField, sortOrder)
        }

    companion object {
        internal fun matchesSearch(item: LibraryBookItem, trimmedQuery: String): Boolean {
            if (trimmedQuery.isEmpty()) return true
            if (item.title.contains(trimmedQuery, ignoreCase = true)) return true
            if (item.displayAuthor?.contains(trimmedQuery, ignoreCase = true) == true) return true
            if (item is LibraryBookItem.Device && item.book.fileName.contains(trimmedQuery, ignoreCase = true)) return true
            return false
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

class AppViewModel(context: Context) {
    private val appContext = context.applicationContext
    private val localizedContext: Context
        get() = ContextCompat.getContextForLanguage(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val vault = DeviceVaultDatabase(appContext)
    val prefs = DevicePreferences(appContext)
    val sessionStore = SessionStore(appContext)
    val catalogSync = CatalogSync(appContext)
    val remoteStore = RemoteReadingStore(appContext)
    private val importer = DeviceBookImporter(appContext, vault)

    private val _state = MutableStateFlow(
        AppUiState(
            appThemeMode = prefs.loadAppThemeMode(),
            appearance = prefs.loadAppearance(),
            gridColumns = prefs.loadGridColumns(),
            coverDisplayMode = prefs.loadCoverDisplayMode(),
            sourceFilter = prefs.loadSourceFilter(),
            sortField = prefs.loadSortField(),
            sortOrder = prefs.loadSortOrder(),
            showsHiddenBooks = prefs.loadShowsHiddenBooks(),
        )
    )
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    @Volatile
    private var activeServer: BookDockServer? = null
    private val sessionGenerationCounter = AtomicLong(0L)
    @Volatile
    private var catalogRequestGeneration = 0L
    private var debouncedFlushJob: Job? = null
    private var reconnectSyncJob: Job? = null
    private var temporaryReaderFile: File? = null
    private var toastJob: Job? = null
    private var highlightJob: Job? = null
    private var lastRenderProcessCrashMs: Long = 0L
    @Volatile
    private var networkWasLost: Boolean = false

    private val readerThemeWrites = Mutex()
    private val coverCache = LruCache<String, ByteArray>(48)
    private val coverDiskCacheRoot = File(appContext.cacheDir, "Covers").apply { mkdirs() }

    init {
        registerConnectivityMonitor()
        scope.launch {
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
        _state.update { it.copy(sourceFilter = filter) }
    }

    fun selectSort(field: BookSortField) {
        val current = _state.value
        val nextOrder = if (current.sortField == field) current.sortOrder.toggled() else field.defaultOrder
        prefs.saveSortField(field)
        prefs.saveSortOrder(nextOrder)
        _state.update { it.copy(sortField = field, sortOrder = nextOrder) }
    }

    fun setShowsHiddenBooks(show: Boolean) {
        prefs.saveShowsHiddenBooks(show)
        _state.update { it.copy(showsHiddenBooks = show) }
    }

    fun setSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    fun resetLibraryFilters() {
        prefs.saveSourceFilter(LibrarySourceFilter.ALL)
        prefs.saveShowsHiddenBooks(false)
        _state.update {
            it.copy(
                sourceFilter = LibrarySourceFilter.ALL,
                showsHiddenBooks = false,
                searchQuery = "",
            )
        }
    }

    fun setViewingTrash(viewing: Boolean) {
        _state.update {
            it.copy(
                viewingTrash = viewing,
                activeLibrary = if (viewing) null else it.activeLibrary,
            )
        }
        if (viewing) {
            refreshTrash()
        }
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

    fun openBookDetail(item: LibraryBookItem) {
        _state.update { it.copy(detailBookId = item.stableId) }
        if (item is LibraryBookItem.Server && item.book.sharedLibraryId == null) {
            val server = activeServer ?: return
            val account = _state.value.connectedAccount ?: return
            scope.launch {
                _state.update { it.copy(loadingDetailBookId = item.book.id) }
                try {
                    val detail = server.bookDetail(item.book.id)
                    if (activeServer === server && _state.value.connectedAccount == account) {
                        _state.update { st ->
                            st.copy(
                                serverBookDetails = st.serverBookDetails + (item.book.id to detail),
                                loadingDetailBookId = if (st.loadingDetailBookId == item.book.id) null else st.loadingDetailBookId,
                            )
                        }
                    }
                } catch (_: Exception) {
                    _state.update { st ->
                        if (st.loadingDetailBookId == item.book.id) st.copy(loadingDetailBookId = null) else st
                    }
                }
            }
        }
    }

    fun closeBookDetail() {
        _state.update { it.copy(detailBookId = null, loadingDetailBookId = null) }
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
                        server.moveBookToTrash(item.book.id, deleteReadingData = clearReadingData)
                        if (activeServer !== server || _state.value.connectedAccount != account) return@launch
                        _state.update { st ->
                            st.copy(
                                serverBooks = st.serverBooks.filterNot { it.id == item.book.id },
                                detailBookId = if (st.detailBookId == item.stableId) null else st.detailBookId,
                            )
                        }
                        showToast(localizedContext.getString(R.string.moved_to_trash_toast))
                        refreshServerState(userInitiated = false)
                    } catch (e: IOException) {
                        showToast(formatServerError(e as? ServerException ?: ServerException.Transport(e)))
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
                    withContext(Dispatchers.IO) { vault.permanentlyDeleteBook(item.book.id) }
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
                        withContext(Dispatchers.IO) { vault.permanentlyDeleteBook(item.book.id) }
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
        } catch (_: SessionCorruptException) {
            _state.update { it.copy(catalogInitialized = true) }
            showToast(localizedContext.getString(R.string.session_restore_failed))
            return
        } ?: run {
            _state.update { it.copy(catalogInitialized = true) }
            return
        }
        val server = try {
            BookDockServer.restore(saved, sessionStore, onUnauthorized = ::handleSessionUnauthorized)
        } catch (_: Exception) {
            sessionStore.clear()
            _state.update { it.copy(catalogInitialized = true) }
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
        activeServer = null
        releaseTemporaryReaderFile()
        debouncedFlushJob?.cancel()
        remoteStore.clearSessionGrants()
        coverCache.evictAll()
        _state.update {
            it.copy(
                connectedAccount = null,
                accountReaderTheme = null,
                accountProfile = null,
                libraries = emptyList(),
                activeLibrary = null,
                serverBooks = emptyList(),
                trashedServerBooks = emptyList(),
                serverBookDetails = emptyMap(),
                loadingDetailBookId = null,
                detailBookId = it.detailBookId?.takeIf { id -> id.startsWith("device:") },
                localServerProgress = emptyMap(),
                cachedServerStorage = emptyList(),
                downloadedBookIds = emptySet(),
                downloadingBookIds = emptySet(),
                loadingCatalog = false,
                libraryLoadError = null,
                syncStatus = SyncStatusSummary(),
                activeReader = it.activeReader?.takeIf { r -> r.content !is ReadingContent.Server },
            )
        }
    }

    private fun activateServer(server: BookDockServer, account: ServerAccount, profile: AccountProfile?) {
        val switchingAccount = activeServer != null && activeServer?.account != account
        if (switchingAccount) {
            remoteStore.clearSessionGrants()
            coverCache.evictAll()
            releaseTemporaryReaderFile()
        }
        activeServer = server
        val downloaded = remoteStore.downloadedBookIds(account)
        val syncSummary = remoteStore.getSyncStatus(account)
        val localProgress = remoteStore.localCatalogProgress(account)
        _state.update {
            it.copy(
                connectedAccount = account,
                accountReaderTheme = prefs.loadAccountTheme(account),
                accountProfile = profile ?: it.accountProfile,
                activeLibrary = null,
                localServerProgress = localProgress,
                downloadedBookIds = downloaded,
                syncStatus = syncSummary,
                libraryLoadError = null,
                activeReader = it.activeReader?.takeUnless { reader -> switchingAccount && reader.content is ReadingContent.Server },
            )
        }
    }

    // --- Catalog & Libraries ---

    fun selectLibrary(library: ServerLibrary?) {
        val current = _state.value
        if (current.activeLibrary?.id == library?.id) return
        val account = current.connectedAccount
        val cached = if (account != null) {
            val libId = library?.id ?: current.personalLibrary?.id
            if (libId != null) catalogSync.loadCachedBooks(account, libId) else null
        } else {
            null
        }
        _state.update {
            it.copy(
                viewingTrash = false,
                activeLibrary = library,
                serverBooks = cached ?: emptyList(),
                libraryLoadError = null,
            )
        }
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
        val (books, trashed) = withContext(Dispatchers.IO) {
            vault.listBooks(includeHidden = true) to vault.listTrashedBooks()
        }
        _state.update {
            it.copy(
                deviceBooks = books,
                trashedDeviceBooks = trashed,
                catalogInitialized = true,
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
        fun isCurrentSession(): Boolean = activeServer === server && _state.value.connectedAccount == account
        fun isCurrentRequest(): Boolean =
            requestGeneration == catalogRequestGeneration && isCurrentSession()

        _state.update { it.copy(loadingCatalog = true, libraryLoadError = null) }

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

            val targetLib = currentActiveLib?.let { active ->
                libs.firstOrNull { it.id == active.id && it.isJoined }
            }
            val personalLib = libs.firstOrNull { it.isPrivate }
            val fetchedBooks = when {
                targetLib != null -> catalogSync.refreshSharedLibrary(server, account, targetLib.id, ::isCurrentSession)
                personalLib != null -> catalogSync.refreshPersonalLibrary(server, account, personalLib.id, ::isCurrentSession)
                else -> {
                    val (books, _) = server.listPersonalBooks(page = 1, pageSize = 50)
                    books
                }
            }
            if (!isCurrentRequest()) return false

            val downloaded = withContext(Dispatchers.IO) { remoteStore.downloadedBookIds(account) }
            if (!isCurrentRequest()) return false
            _state.update {
                it.copy(
                    accountProfile = profile,
                    libraries = libs,
                    activeLibrary = targetLib,
                    serverBooks = fetchedBooks,
                    localServerProgress = remoteStore.localCatalogProgress(account),
                    downloadedBookIds = downloaded,
                    loadingCatalog = false,
                    catalogInitialized = true,
                    libraryLoadError = null,
                    syncStatus = remoteStore.getSyncStatus(account),
                )
            }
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
                        catalogInitialized = true,
                        libraryLoadError = localizedContext.getString(R.string.error_unauthorized),
                    )
                }
                if (userInitiated) showToast(localizedContext.getString(R.string.error_unauthorized))
                return false
            }
            if (e.isPermissionOrMissing) {
                val targetId = currentActiveLib?.id ?: _state.value.personalLibrary?.id
                if (targetId != null) catalogSync.discardLibrary(account, targetId)
                _state.update {
                    it.copy(
                        serverBooks = emptyList(),
                        loadingCatalog = false,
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
            if (uris.size == 1) {
                try {
                    val book = importer.importUri(uris.first())
                    reloadDeviceBooks()
                    refreshStorageSummary()
                    _state.update { it.copy(importingDeviceBook = false) }
                    val item = LibraryBookItem.Device(book)
                    highlightBook(item.stableId)
                    openBook(item)
                } catch (e: ImportException) {
                    _state.update { it.copy(importingDeviceBook = false) }
                    showToast(formatImportError(e))
                } catch (_: Exception) {
                    _state.update { it.copy(importingDeviceBook = false) }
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
                } catch (_: Exception) {
                    failedCount++
                }
            }
            reloadDeviceBooks()
            refreshStorageSummary()
            _state.update { it.copy(importingDeviceBook = false) }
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
            withContext(Dispatchers.IO) { vault.deleteBook(book.id, clearReadingData) }
            reloadDeviceBooks()
            refreshStorageSummary()
        }
    }

    fun deleteDeviceBooks(books: List<DeviceBook>, clearReadingData: Boolean) {
        if (books.isEmpty()) return
        scope.launch {
            withContext(Dispatchers.IO) {
                for (book in books) {
                    vault.deleteBook(book.id, clearReadingData)
                }
            }
            reloadDeviceBooks()
            refreshStorageSummary()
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

    fun openSampleBook() {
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
        val gen = sessionGenerationCounter.incrementAndGet()
        when (item) {
            is LibraryBookItem.Device -> {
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
                scope.launch {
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
                        _state.update { st ->
                            if (st.activeReader?.generation != gen) st
                            else st.copy(
                                activeReader = st.activeReader.copy(
                                    title = opened.book.title.ifBlank { item.title },
                                    content = resolvedContent,
                                    source = pubSource,
                                    initialProgress = opened.progress,
                                    offlineMode = opened.offlineMode,
                                    opening = false,
                                    openError = null,
                                    displayedProgressVersion = opened.progress?.updatedAtMs,
                                )
                            )
                        }
                        if (opened.needsBackgroundRevalidate) {
                            scope.launch {
                                revalidateServerReaderInBackground(server, account, gen, opened.book.id, opened.revisionId)
                            }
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
        val closedItemId = closing.coverItem?.stableId
        _state.update { it.copy(activeReader = null) }
        releaseTemporaryReaderFile()
        if (closedItemId != null) highlightBook(closedItemId)

        scope.launch {
            reloadDeviceBooks()
            val server = activeServer
            val account = _state.value.connectedAccount
            if (server != null && account != null) {
                debouncedFlushJob?.cancel()
                runCatching { flushPendingWrites(server, account) }
                refreshServerState(userInitiated = false)
            }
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
        if (session.generation != generation) return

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

        when (val content = session.content) {
            ReadingContent.BundledSample -> {
                prefs.saveSampleLocation(cfi)
            }
            is ReadingContent.Device -> {
                scope.launch(Dispatchers.IO) {
                    vault.saveProgress(content.bookId, content.revisionId, progress)
                }
            }
            is ReadingContent.Server -> {
                // Initial/sync/passive relocations don't create new progress writes (matches iOS).
                if (activity == "initial" || activity == "sync" || activity == "passive") return
                val expectedBase = session.displayedProgressVersion
                val server = activeServer
                scope.launch {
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
                        _state.update {
                            it.copy(
                                syncStatus = remoteStore.getSyncStatus(content.account),
                                localServerProgress = remoteStore.localCatalogProgress(content.account),
                            )
                        }
                        scheduleDebouncedFlush()
                    }
                }
            }
        }
    }

    fun onRenderProcessGone(generation: Long, lastCfi: String?) {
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
                activeReader = st.activeReader.copy(
                    initialProgress = lastCfi?.let { ReadingProgress(cfi = it, contentCfi = it) } ?: st.activeReader.initialProgress,
                    remountKey = st.activeReader.remountKey + 1,
                )
            )
        }
    }

    fun consumePendingRemoteSync(generation: Long, updatedAtMs: Long?) {
        _state.update { st ->
            if (st.activeReader?.generation != generation ||
                st.activeReader.pendingRemoteSync?.updatedAtMs != updatedAtMs
            ) st
            else st.copy(
                activeReader = st.activeReader.copy(
                    pendingRemoteSync = null,
                    displayedProgressVersion = updatedAtMs ?: st.activeReader.displayedProgressVersion,
                )
            )
        }
    }

    fun onAppForegrounded() {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        scope.launch { refreshConnectedReading(server, account) }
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
        val reader = _state.value.activeReader ?: return retryWrites
        val content = reader.content as? ReadingContent.Server ?: return retryWrites
        if (content.account != account || reader.source == null) return retryWrites
        val retryReader = revalidateServerReaderInBackground(server, account, reader.generation, content.bookId, content.revisionId)
        return retryWrites || retryReader
    }

    private suspend fun revalidateServerReaderInBackground(
        server: BookDockServer,
        account: ServerAccount,
        generation: Long,
        bookId: String,
        revisionId: String,
    ): Boolean {
        try {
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
                if (newer != null) queueRemotePosition(generation, newer)
            }
            return false
        } catch (e: ServerException.Api) {
            if (activeServer !== server || _state.value.activeReader?.generation != generation) return false
            if (e.code == "READER_REVISION_CHANGED") {
                showToast(localizedContext.getString(R.string.reader_new_revision_toast))
            } else if (e.isUnauthorized || e.isPermissionOrMissing) {
                val revokedTemporaryFile = e.isPermissionOrMissing && temporaryReaderFile != null
                if (revokedTemporaryFile) releaseTemporaryReaderFile()
                _state.update { st ->
                    if (st.activeReader?.generation != generation) st
                    else st.copy(activeReader = st.activeReader.copy(
                        source = st.activeReader.source.takeUnless { revokedTemporaryFile },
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

    private fun queueRemotePosition(generation: Long, progress: ReadingProgress) {
        val updatedAt = progress.updatedAtMs ?: return
        _state.update { state ->
            val reader = state.activeReader?.takeIf { it.generation == generation } ?: return@update state
            val previous = maxOf(reader.displayedProgressVersion ?: 0L, reader.pendingRemoteSync?.updatedAtMs ?: 0L)
            if (updatedAt <= previous) return@update state
            if (progress.revisionId != null && progress.revisionId != reader.content.revisionId &&
                progress.positionFallback?.revisionId != reader.content.revisionId
            ) return@update state
            state.copy(activeReader = reader.copy(pendingRemoteSync = progress))
        }
    }

    fun onAppBackgrounded() {
        val server = activeServer ?: return
        val account = _state.value.connectedAccount ?: return
        debouncedFlushJob?.cancel()
        scope.launch {
            runCatching { flushPendingWrites(server, account) }
        }
    }

    private fun scheduleDebouncedFlush() {
        debouncedFlushJob?.cancel()
        debouncedFlushJob = scope.launch {
            delay(700L)
            val server = activeServer ?: return@launch
            val account = _state.value.connectedAccount ?: return@launch
            runCatching { flushPendingWrites(server, account) }
        }
    }

    private suspend fun flushPendingWrites(server: BookDockServer, account: ServerAccount): SyncStatusSummary? {
        if (activeServer !== server || _state.value.connectedAccount != account) return null
        val reconciled = try {
            remoteStore.flushPending(server, account) {
                activeServer === server && _state.value.connectedAccount == account
            }
        } catch (e: ServerException.SyncUnsupported) {
            if (activeServer === server) showToast(localizedContext.getString(R.string.error_sync_unsupported))
            return null
        }
        if (activeServer !== server || _state.value.connectedAccount != account) return null
        val active = _state.value.activeReader
        if (active != null && active.content is ReadingContent.Server && active.content.account == account) {
            val synced = reconciled[active.content.bookId]
            if (synced != null) {
                queueRemotePosition(active.generation, synced)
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
        val summary = remoteStore.getSyncStatus(account)
        val localProgress = remoteStore.localCatalogProgress(account)
        _state.update { it.copy(syncStatus = summary, localServerProgress = localProgress) }
        return summary
    }

    private suspend fun refreshAccountReaderTheme(server: BookDockServer, account: ServerAccount) {
        readerThemeWrites.withLock {
            if (activeServer !== server || _state.value.connectedAccount != account) return
            val current = _state.value.accountReaderTheme
            val refreshed = try {
                server.readerTheme(current)
            } catch (e: ServerException) {
                if (e.isTransportFailure) return
                null
            }
            if (activeServer !== server || _state.value.connectedAccount != account) return
            prefs.saveAccountTheme(account, refreshed)
            _state.update { it.copy(accountReaderTheme = refreshed) }
        }
    }

    suspend fun loadReaderThemeResource(
        account: ServerAccount?, kind: String, id: String, cacheOnly: Boolean,
    ): PublicationEntryBytes? = withContext(Dispatchers.IO) {
        if (account == null || kind !in setOf("font", "image") ||
            !Regex("[A-Za-z0-9_-]{1,100}").matches(id)
        ) return@withContext null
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

    // --- Cover Loading ---

    suspend fun loadCoverBytes(item: LibraryBookItem): ByteArray? = withContext(Dispatchers.IO) {
        val accountScope = _state.value.connectedAccount?.scopeKey
        val cacheKey = when (item) {
            is LibraryBookItem.Device -> "dev:${item.book.id}"
            is LibraryBookItem.Server -> "srv:$accountScope:${item.book.id}"
        }
        coverCache.get(cacheKey)?.let { return@withContext it }

        val bytes = when (item) {
            is LibraryBookItem.Device -> {
                if (!item.book.hasCover) null
                else vault.coverFile(item.book.id).takeIf { it.exists() && it.length() > 0L }?.readBytes()
            }
            is LibraryBookItem.Server -> {
                val diskFile = accountScope?.let { scope ->
                    File(File(coverDiskCacheRoot, scope), "${sha256Hex(item.book.id).take(24)}.bin")
                }
                if (diskFile != null && diskFile.exists() && diskFile.length() > 0L) {
                    diskFile.readBytes()
                } else {
                    val server = activeServer ?: return@withContext null
                    val fetched = server.fetchCoverBytes(item.book.id, item.book.coverUrl)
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
        toastJob?.cancel()
        _state.update { it.copy(toastMessage = message) }
        toastJob = scope.launch {
            delay(2800L)
            _state.update { if (it.toastMessage == message) it.copy(toastMessage = null) else it }
        }
    }

    fun dismissToast() {
        toastJob?.cancel()
        _state.update { it.copy(toastMessage = null) }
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
}
