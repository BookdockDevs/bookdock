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

class AppViewModel(context: Context) {
    internal val appContext = context.applicationContext
    internal val localizedContext: Context
        get() = ContextCompat.getContextForLanguage(appContext)
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val vault = DeviceVaultDatabase(appContext)
    val prefs = DevicePreferences(appContext)
    val localProfileStore = app.bookdock.android.data.device.LocalProfileStore(appContext)
    val readingResources = app.bookdock.android.data.device.ReadingResourcesStore(appContext)
    val readingRules = app.bookdock.android.data.device.ReadingRulesStore(appContext)
    val readingOrderSync = app.bookdock.android.data.ReadingOrderSync(appContext)
    internal val replacementStore = ReadingReplacementStore(appContext.filesDir)
    val sessionStore = SessionStore(appContext)
    val catalogSync = CatalogSync(appContext)
    val remoteStore = RemoteReadingStore(appContext)
    internal val deviceCatalog = DeviceCatalogStore(appContext)
    internal val importer = DeviceBookImporter(appContext, vault)
    internal val transferSource = DeviceVaultTransferSource(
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
    internal val bookTransfer = BookTransfer(File(appContext.filesDir, "Transfers"), transferSource)
    internal val uploadJobs = mutableMapOf<String, Job>()
    internal val uploadVisibilityJobs = mutableMapOf<String, Job>()
    internal val readingTimer = app.bookdock.android.reader.AutomaticReadingTimer()
    internal var readingTimerContent: ReadingContent? = null
    internal val timerBody = app.bookdock.android.reader.AutomaticTimerBody()
    internal var timerClaim: app.bookdock.android.reader.AutomaticTimerClaim? = null
    internal var manualTimerClaim: app.bookdock.android.reader.AutomaticTimerClaim? = null
    internal var activeManualTimerId: String? = null
    internal val timerSettlement = Mutex()
    internal val timerUploads = Mutex()
    internal var timerUploadJob: Job? = null
    internal val deferredUploads = mutableMapOf<Triple<String?, String, String>, Long>()
    internal var timerLoopJob: Job? = null
    internal var nextUploadRetryAtMs = 0L
    internal var uploadRetryBackoffMs = 10_000L
    internal var serverSupportsReadingGoals: Boolean? = null
    internal val goalWrites = Mutex()
    internal var readingGoalsWriteRevision = 0L

    internal val archiveHomeStore = ArchiveHomeStore(java.io.File(appContext.cacheDir, "ArchiveHome"))
    internal val statsCache = ArchiveReadCache<StatsKey, ArchiveStatsSnapshot>(12)
    internal val heatmapCache = ArchiveReadCache<StatsKey, List<ArchiveDailyPoint>>(1)
    internal fun archiveBookKey(target: BookArchiveTarget): String =
        "${target.accountScope.orEmpty()}|${target.isDevice}|${target.imported}|${target.bookId}"
    internal val bookCache = ArchiveReadCache<String, BookArchiveDetail>(24)
    internal val notesCache = ArchiveReadCache<String, CachedNotes>(24)
    internal val listCache = ArchiveReadCache<ArchiveBookQuery, List<ArchiveBookStat>>(12)
    internal var archiveStatsJob: Job? = null

    internal fun invalidateArchiveReads(discard: Boolean = false) {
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

    internal var archiveRefreshJob: Job? = null
    internal var widgetSyncJob: Job? = null
    internal var archiveComparisonJob: Job? = null
    internal var archiveDayJob: Job? = null
    internal var archiveListJob: Job? = null
    internal var lastDeviceArchiveAllBooks: List<app.bookdock.android.model.ArchiveBookStat> = emptyList()
    internal var archiveBookJob: Job? = null
    internal var archivePageJob: Job? = null
    internal var archiveGeneration = 0L
    internal var archiveBookNotesJob: Job? = null

    internal val _state = MutableStateFlow(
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
    internal var activeServer: BookDockServer? = null
    internal val sessionGenerationCounter = AtomicLong(0L)
    @Volatile
    internal var catalogRequestGeneration = 0L
    internal var librarySearchJob: Job? = null
    internal var detailJob: Job? = null
    internal var debouncedFlushJob: Job? = null
    internal var reconnectSyncJob: Job? = null
    internal var temporaryReaderFile: File? = null
    internal var readerOpeningJob: Job? = null
    internal var readerRulesJob: Job? = null
    internal var readerWarmupJob: Job? = null
    internal var readerWarmupCandidate: ServerBook? = null
    internal var readerRevalidation: OpenReaderRevalidation? = null
    internal var toastJob: Job? = null
    internal var toastAction: (() -> Unit)? = null
    internal var highlightJob: Job? = null
    internal var lastDeviceProgressSaveJob: Job? = null
    internal var recentVisibleRefresh: Pair<VisibleCatalogScope, Long>? = null
    internal var catalogReadingChanges = 0L
    internal var rootTab = RootTab.LIBRARY
    internal var appForegrounded = false
    internal var visibleRefreshJob: Job? = null
    internal val visibleCatalogRefresh = Mutex()
    internal var lastServerProgressSaveJob: Job? = null
    internal var lastRenderProcessCrashMs: Long = 0L
    @Volatile
    internal var networkWasLost: Boolean = false

    internal val readerThemeWrites = Mutex()
    @Volatile
    var trialImages: Map<String, PublicationEntryBytes> = emptyMap()
    internal val nativeJsHost by lazy { app.bookdock.android.data.device.NativeJsHost(appContext) }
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
    internal val weReadCredentialStore by lazy { app.bookdock.android.data.device.DeviceWeReadCredentialStore(appContext) }
    internal val metadataSecretStore by lazy { app.bookdock.android.data.device.KeystoreSecretBlobStore(appContext) }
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
    internal val personalSourceHttp by lazy { app.bookdock.android.data.device.PersonalSourceHttp() }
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
    internal var lastThemeDeletion: app.bookdock.android.model.ReaderThemeDeletion? = null
    internal val missingCovers = LruCache<String, Long>(256)
    internal val coverCache = LruCache<String, ByteArray>(96)
    internal val avatarCache = LruCache<String, ByteArray>(64)
    internal val contentImageCache = LruCache<String, ByteArray>(32)
    internal var lastArchiveHomeRefreshMs: Long = 0L
    internal val avatarInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<ByteArray?>>()
    internal val contentImageInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<ByteArray?>>()
    internal val coverInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<ByteArray?>>()
    internal val coverDiskCacheRoot = File(appContext.cacheDir, "Covers").apply { mkdirs() }
    internal val avatarDiskCacheRoot = File(appContext.cacheDir, "Avatars").apply { mkdirs() }
    internal val contentImageDiskCacheRoot = File(appContext.cacheDir, "ContentImages").apply { mkdirs() }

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

    internal fun registerConnectivityMonitor() {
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

    internal fun scheduleReconnectSync() {
        scope.launch {
            reconnectSyncJob?.cancel()
            reconnectSyncJob = scope.launch reconnect@{
                val server = activeServer ?: return@reconnect
                val account = _state.value.connectedAccount ?: return@reconnect
                retryReadingReconnect { refreshConnectedReading(server, account) }
            }
        }
    }


    internal val librarySettingsMutex = Mutex()
    internal var directoryRequest = 0L
    internal var trashJob: Job? = null
    internal val recentDetails = LruCache<String, RecentDetail>(32)
    val bookImporter: DeviceBookImporter get() = importer
    internal var uploadConfirmation: kotlinx.coroutines.CompletableDeferred<Boolean>? = null
    internal var storageJob: Job? = null
    internal var storageRefreshAt = 0L
    val dictionaryExportDir: java.io.File
        get() = java.io.File(appContext.cacheDir, "dictionary-exports")

    // --- Session & Auth ---

    internal fun handleSessionUnauthorized(server: BookDockServer, account: ServerAccount) {
        scope.launch {
            if (activeServer !== server || _state.value.connectedAccount != account) return@launch
            catalogSync.discardAccount(account)
            clearServerConnection()
            showToast(localizedContext.getString(R.string.error_unauthorized))
        }
    }

    internal suspend fun restoreSavedSession(deviceLoad: Job) {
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

    internal fun clearServerConnection() {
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

    internal suspend fun activateServer(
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

    internal fun coverDiskFile(accountScope: String?, key: String): File? = accountScope?.let { scope ->
        File(File(coverDiskCacheRoot, scope), "${sha256Hex(key).take(24)}.bin")
    }

    internal fun writeCoverDiskFile(diskFile: File, bytes: ByteArray) {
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

    internal fun readLowerTierCachedBytes(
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

    internal fun bitmapWidth(bytes: ByteArray): Int {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        return options.outWidth
    }

    internal fun avatarCacheKey(account: ServerAccount, avatarKey: String?, avatarUrl: String?): String? {
        val token = avatarKey?.takeIf { it.isNotBlank() } ?: avatarUrl?.takeIf { it.isNotBlank() } ?: return null
        return "av:${account.scopeKey}:${sha256Hex(token).take(20)}"
    }

    internal fun avatarDiskFile(account: ServerAccount, cacheKey: String): File =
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

    internal suspend fun loadAvatarCached(account: ServerAccount, avatarKey: String?, avatarUrl: String?): ByteArray? {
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

    internal fun beginUploadState(uploadId: String, deviceBookId: String) {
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

    internal fun updateUploadProgress(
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

    internal fun finishUploadState(uploadId: String, showCompleted: Boolean) {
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

    internal fun clearAllUploadStates() {
        uploadJobs.values.forEach { it.cancel() }
        uploadJobs.clear()
        uploadVisibilityJobs.values.forEach { it.cancel() }
        uploadVisibilityJobs.clear()
        _state.update { it.copy(activeUploads = emptyMap(), duplicateUploadPrompt = null) }
    }

    internal fun formatTransferError(error: Throwable): String = when (error) {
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

    internal fun highlightBook(stableId: String) {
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

    internal fun inferToastStyle(message: String): app.bookdock.android.ui.components.BookdockToastStyle = when {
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

    internal fun showActionToast(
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

    internal fun formatServerError(error: ServerException, isLogin: Boolean = false): String = when (error) {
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
