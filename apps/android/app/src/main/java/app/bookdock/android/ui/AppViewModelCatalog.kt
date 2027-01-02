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

// --- Preferences ---

fun AppViewModel.setAppThemeMode(mode: ThemeMode) {
    prefs.saveAppThemeMode(mode)
    _state.update { it.copy(appThemeMode = mode) }
}

fun AppViewModel.selectReaderPreset(generation: Long, presetId: String?) {
    val state = _state.value
    if (state.activeReader?.generation != generation) return
    prefs.saveActivePreset(state.connectedAccount, presetId)
    invalidateReaderTheme()
}

fun AppViewModel.createReaderPreset(generation: Long, name: String, snapshot: JSONObject) {
    val title = name.trim()
    if (title.isEmpty()) return
    val preset = JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("name", title).put("snapshot", snapshot)
    editReaderPresets(generation, { _state.value.connectedAccount != null }) { ReaderThemeSource.addPreset(it, preset) }
}

fun AppViewModel.deleteReaderPreset(generation: Long, id: String) {
    editReaderPresets(generation, { source -> source.isAccountPreset(id) }, onSaved = {
        val account = _state.value.connectedAccount
        val state = _state.value
        val reader = state.activeReader
        if (reader?.generation == generation &&
            prefs.buildThemeSource(state.appearance, reader.content.bookKey, account, state.accountReaderTheme).activePresetId == id
        ) prefs.saveActivePreset(account, null)
    }) { ReaderThemeSource.removePreset(it, id) }
}

internal fun AppViewModel.editReaderPresets(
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

fun AppViewModel.setBookAppearanceOverride(generation: Long, group: ReaderOverrideGroup?, enabled: Boolean) {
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

fun AppViewModel.updateAppearance(generation: Long, before: ReaderAppearanceConfig, after: ReaderAppearanceConfig) {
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

fun AppViewModel.applyThemePatch(generation: Long, forBook: Boolean, fields: JSONObject) {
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

internal fun AppViewModel.invalidateReaderTheme() {
    _state.update { it.copy(appearance = prefs.loadAppearance(), readerThemeGeneration = it.readerThemeGeneration + 1) }
}

fun AppViewModel.setGridColumns(mode: GridColumnsMode) {
    prefs.saveGridColumns(mode)
    _state.update { it.copy(gridColumns = mode) }
}

fun AppViewModel.setCoverDisplayMode(mode: CoverDisplayMode) {
    prefs.saveCoverDisplayMode(mode)
    _state.update { it.copy(coverDisplayMode = mode) }
}

fun AppViewModel.setLibraryViewMode(mode: LibraryViewMode) {
    prefs.saveLibraryViewMode(mode)
    _state.update { it.copy(libraryViewMode = mode) }
}

fun AppViewModel.setLibraryListDensity(density: LibraryListDensity) {
    prefs.saveLibraryListDensity(density)
    _state.update { it.copy(libraryListDensity = density) }
}

fun AppViewModel.setGalleryMotionEnabled(enabled: Boolean) {
    prefs.saveGalleryMotionEnabled(enabled)
    _state.update { it.copy(galleryMotionEnabled = enabled) }
}

fun AppViewModel.setFormatFilter(format: String?) {
    _state.update { it.copy(formatFilter = format?.lowercase()?.takeIf { f -> f.isNotBlank() }) }
    refreshLibrarySearch()
}

fun AppViewModel.setReadStatusFilter(status: String?) {
    _state.update { it.copy(readStatusFilter = status?.takeIf { s -> s.isNotBlank() }) }
    refreshLibrarySearch()
}

fun AppViewModel.setDefaultImportDestination(destination: BookImportDestination) {
    prefs.saveDefaultImportDestination(destination)
    _state.update { it.copy(defaultImportDestination = destination) }
}


internal fun AppViewModel.applyLibrarySettings(server: BookDockServer, account: ServerAccount, res: app.bookdock.android.model.ServerGeneralSettings) {
    if (activeServer !== server || _state.value.connectedAccount != account) return
    prefs.cacheLibrarySettings(account.scopeKey, res.normalizeTitle, res.trashAutoCleanDays)
    _state.update { it.copy(normalizeTitle = res.normalizeTitle, trashAutoCleanDays = res.trashAutoCleanDays) }
}

fun AppViewModel.setNormalizeTitle(enabled: Boolean) {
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

fun AppViewModel.setTrashAutoCleanDays(days: Int) {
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

suspend fun AppViewModel.refreshSettingsExtras() {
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

suspend fun AppViewModel.loadReviewCommentLikers(reviewId: String, commentId: String): Result<List<app.bookdock.android.data.server.IdeaLiker>> =
    runCatching {
        val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
        server.reviewCommentLikers(reviewId, commentId)
    }

suspend fun AppViewModel.batchOrganizeBooks(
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

suspend fun AppViewModel.batchUpdatePinned(items: List<LibraryBookItem>, pinned: Boolean): BatchOperationResult {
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

suspend fun AppViewModel.batchUpdateHidden(items: List<LibraryBookItem>, hidden: Boolean): BatchOperationResult {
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

suspend fun AppViewModel.batchUpdateReadStatus(items: List<LibraryBookItem>, status: ReaderReadStatus): BatchOperationResult {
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

suspend fun AppViewModel.batchTrashBooks(items: List<LibraryBookItem>, deleteUserData: Boolean): BatchOperationResult {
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

suspend fun AppViewModel.batchRestoreBooks(items: List<LibraryBookItem>): BatchOperationResult {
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

suspend fun AppViewModel.batchPurgeBooks(items: List<LibraryBookItem>): BatchOperationResult {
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

fun AppViewModel.setSourceFilter(filter: LibrarySourceFilter) {
    prefs.saveSourceFilter(filter)
    _state.update { it.copy(sourceFilter = filter).reconcileDirectory() }
    refreshLibrarySearch()
}

fun AppViewModel.selectSort(field: BookSortField) {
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

fun AppViewModel.setShowsHiddenBooks(show: Boolean) {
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

fun AppViewModel.setSearchQuery(query: String) {
    if (_state.value.searchQuery == query) return
    _state.update { it.copy(searchQuery = query, serverSearchBooks = null) }
    refreshLibrarySearch()
}

fun AppViewModel.setFullLibrarySearch(full: Boolean) {
    if (_state.value.fullLibrarySearch == full) return
    prefs.saveFullLibrarySearch(full)
    _state.update { it.copy(fullLibrarySearch = full, serverSearchBooks = null) }
    refreshLibrarySearch()
}

fun AppViewModel.recordLibrarySearch() {
    val query = _state.value.searchQuery.trim()
    if (query.isEmpty()) return
    val history = (listOf(query) + _state.value.librarySearchHistory.filterNot {
        it.equals(query, ignoreCase = true)
    }).take(12)
    prefs.saveLibrarySearchHistory(history)
    _state.update { it.copy(librarySearchHistory = history) }
}

fun AppViewModel.clearLibrarySearchHistory() {
    prefs.saveLibrarySearchHistory(emptyList())
    _state.update { it.copy(librarySearchHistory = emptyList()) }
}

internal fun AppViewModel.refreshLibrarySearch() {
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

fun AppViewModel.setAuthorFilter(author: String?) {
    _state.update { it.copy(authorFilter = author) }
}

fun AppViewModel.setSeriesFilter(series: String?) {
    _state.update { it.copy(seriesFilter = series) }
}

fun AppViewModel.selectShelf(shelfId: String?) {
    _state.update {
        it.copy(
            viewingTrash = false,
            selectedShelfId = shelfId,
        )
    }
}

fun AppViewModel.setCategoryDirectOnly(value: Boolean) {
    _state.update { it.copy(categoryDirectOnly = value) }
}

fun AppViewModel.selectCategory(path: List<String>?) {
    _state.update {
        it.copy(
            viewingTrash = false,
            selectedCategoryPath = path,
            categoryDirectOnly = false,
        )
    }
}

fun AppViewModel.selectTag(name: String?) {
    _state.update {
        it.copy(
            viewingTrash = false,
            selectedTagName = name,
        )
    }
}

fun AppViewModel.setDirectoryModuleEnabled(kind: DirectoryKind, enabled: Boolean) {
    val current = _state.value.enabledDirectoryModules
    if (!enabled && current.size <= 1 && kind in current) return
    val next = if (enabled) current + kind else current - kind
    prefs.saveEnabledDirectoryModules(next)
    _state.update { it.copy(enabledDirectoryModules = next) }
}

fun AppViewModel.setDirectorySort(kind: DirectoryKind, pref: DirectorySortPreference) {
    prefs.saveDirectorySort(kind, pref)
    _state.update { it.copy(directorySorts = it.directorySorts + (kind to pref)) }
}


internal fun AppViewModel.checkDirectory(origin: AppUiState) {
    val current = _state.value
    if (!origin.sameLibrarySession(current) || origin.sourceFilter != current.sourceFilter
    ) throw CancellationException("Library context changed")
}

internal fun AppViewModel.directoryMessage(e: Exception): String {
    if (e is CancellationException) throw e
    return if (e is ServerException) formatServerError(e)
    else e.localizedMessage ?: localizedContext.getString(R.string.directory_write_error)
}

fun AppViewModel.refreshDirectory() {
    scope.launch {
        if (_state.value.deviceCatalogUnavailable) reloadDeviceBooks()
        loadDirectory()
    }
}

internal suspend fun AppViewModel.loadDirectory(): String? {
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

internal fun AppViewModel.removeDeviceMembership(bookId: String) {
    try {
        deviceCatalog.removeMembership(bookId)
    } catch (e: Exception) {
        scope.launch { showToast(directoryMessage(e)) }
    }
}

internal suspend fun AppViewModel.reloadOrganization() {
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

suspend fun AppViewModel.createAndAssignShelf(bookId: String, name: String): String? {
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

suspend fun AppViewModel.saveDeviceMembership(bookId: String, value: DeviceCatalogMembership): String? {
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

suspend fun AppViewModel.renamePersonalLibrary(name: String): String? {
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

suspend fun AppViewModel.createShelf(name: String): String? {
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

suspend fun AppViewModel.updateShelf(shelf: ServerShelf, name: String?, pinned: Boolean?, hidden: Boolean?) =
    applyDirectoryChange(listOf(DirectoryRow.Shelf(shelf)), pinned, hidden, name)

suspend fun AppViewModel.deleteShelf(shelf: ServerShelf) =
    applyDirectoryChange(listOf(DirectoryRow.Shelf(shelf)), clear = true)

internal suspend fun AppViewModel.refreshAfterWrite(origin: AppUiState, booksChanged: Boolean): String? {
    checkDirectory(origin)
    val error = loadDirectory()
    checkDirectory(origin)
    val refreshed = !booksChanged || refreshServerState(userInitiated = false)
    checkDirectory(origin)
    return if (error == null && refreshed) null else localizedContext.getString(
        R.string.directory_saved_refresh_failed, error ?: _state.value.libraryLoadError.orEmpty(),
    )
}

suspend fun AppViewModel.applyDirectoryChange(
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

suspend fun AppViewModel.reorderDirectory(kind: DirectoryKind, groups: List<DirectoryOrderGroup>): String? {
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

internal suspend fun <T> AppViewModel.discover(block: suspend (BookDockServer) -> T): Result<T> {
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

suspend fun AppViewModel.listDiscoverableLibraries() = discover { server ->
    server.listLibraries().filter { it.isShared && it.visibility != "private" }
}

suspend fun AppViewModel.previewLibraryInvite(token: String) = discover { it.previewLibraryInvite(token) }

internal suspend fun AppViewModel.join(request: suspend (BookDockServer) -> ServerLibrary): Result<ServerLibrary> {
    val result = discover(request)
    result.onSuccess { joined ->
        _state.update { state ->
            state.copy(libraries = state.libraries.filterNot { it.id == joined.id } + joined)
        }
    }
    return result
}

suspend fun AppViewModel.joinLibraryByInvite(token: String, preview: LibraryInvitePreview) =
    join { it.joinLibraryByInvite(token, preview) }

suspend fun AppViewModel.joinLibrary(library: ServerLibrary, password: String?) =
    join { it.joinLibrary(library, password) }

fun AppViewModel.resetLibraryFilters() {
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

fun AppViewModel.setViewingTrash(viewing: Boolean) {
    if (viewing && _state.value.activeLibrary != null) selectLibrary(null)
    _state.update { it.copy(viewingTrash = viewing) }
    refreshLibrarySearch()
    if (viewing) refreshTrash()
}


fun AppViewModel.refreshTrash(userInitiated: Boolean = false) {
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



fun AppViewModel.openBookDetail(item: LibraryBookItem) {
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

internal fun AppViewModel.loadBookDetail(item: LibraryBookItem.Server) {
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

fun AppViewModel.selectDetailVersion(linkId: String) {
    _state.update { state ->
        if (state.sharedDetailVersions.none { it.libraryVersionLinkId == linkId }) state
        else state.copy(selectedDetailVersion = linkId)
    }
}

fun AppViewModel.setReadStatus(item: LibraryBookItem, status: ReaderReadStatus) {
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
suspend fun AppViewModel.finishReaderBook(content: ReadingContent, offline: Boolean): Result<Unit> = try {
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
suspend fun AppViewModel.loadEndOfBookContext(content: ReadingContent, offline: Boolean): ReaderEndOfBookContext = try {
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

fun AppViewModel.collectSharedVersion(selected: ServerBook) {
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

suspend fun AppViewModel.saveServerBookShelf(book: ServerBook, shelfId: String?): String? {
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

suspend fun AppViewModel.createAndAssignServerShelf(book: ServerBook, name: String): String? {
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

internal fun AppViewModel.replaceServerBook(updated: ServerBook) {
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

internal fun AppViewModel.evictCoverCacheFor(item: LibraryBookItem) {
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

suspend fun AppViewModel.loadBookMetadataSource(item: LibraryBookItem): app.bookdock.android.model.BookMetadataSource? {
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

suspend fun AppViewModel.saveDeviceBookMetadata(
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

suspend fun AppViewModel.loadSharedLibraryTaxonomy(libraryId: String): Result<Pair<List<ServerCategory>, List<ServerTag>>> {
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

suspend fun AppViewModel.savePrivateServerBookMetadata(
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
            AppViewModel.prepareServerCoverChange(coverChange)
        }
        val bookPatch = AppViewModel.buildPrivateBookMetadataPatch(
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

suspend fun AppViewModel.saveSharedWorkMetadata(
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
        val effectiveCoverChange = AppViewModel.prepareServerCoverChange(coverChange)
        val workPatch = JSONObject().apply {
            if (makeDefaultVersion) put("defaultVersionLinkId", linkId)
            if (categoryPathChanged && categoryPath != version.categoryPath) {
                put("categoryPath", if (categoryPath.isEmpty()) JSONObject.NULL else org.json.JSONArray(categoryPath))
            }
            if (tagsChanged && tags != version.tags) put("tags", org.json.JSONArray(tags))
        }
        val versionPatch = AppViewModel.buildSharedVersionMetadataPatch(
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


// --- Catalog & Libraries ---

fun AppViewModel.selectLibrary(library: ServerLibrary?) {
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

fun AppViewModel.refreshLibrary(userInitiated: Boolean) {
    scope.launch {
        reloadDeviceBooks()
        if (activeServer != null) {
            refreshServerState(userInitiated = userInitiated)
        }
    }
}

fun AppViewModel.syncNow() {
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


fun AppViewModel.refreshAfterTocRebuild(item: LibraryBookItem) {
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

internal suspend fun AppViewModel.refreshCatalogProjection(server: BookDockServer, account: ServerAccount) {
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

internal suspend fun AppViewModel.reloadDeviceBooks(deferCleanup: Boolean = false) {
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

fun AppViewModel.discardFailedSyncOps() {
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

internal suspend fun AppViewModel.refreshServerState(userInitiated: Boolean): Boolean {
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


fun AppViewModel.answerUploadConfirmation(confirmed: Boolean) {
    uploadConfirmation?.complete(confirmed)
}

fun AppViewModel.uploadLibraryUris(uris: List<Uri>, expectedScope: String) {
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

fun AppViewModel.importDeviceUri(uri: Uri) = importDeviceUris(listOf(uri))

fun AppViewModel.importDeviceUris(uris: List<Uri>) {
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

internal fun AppViewModel.formatImportError(e: ImportException): String = when (e) {
    is ImportException.UnsupportedFormat -> localizedContext.getString(R.string.import_error_format)
    is ImportException.EmptyOrTooLarge -> localizedContext.getString(R.string.import_error_size)
    is ImportException.PublishFailed -> localizedContext.getString(R.string.import_error_save)
    is ImportException.ValidationFailed -> localizedContext.getString(R.string.import_error_open)
}

fun AppViewModel.deleteDeviceBook(book: DeviceBook, clearReadingData: Boolean) {
    ResidentReaderSlot.release()
    scope.launch {
        withContext(Dispatchers.IO) { vault.deleteBook(book.id, clearReadingData); removeDeviceMembership(book.id) }
        reloadDeviceBooks()
        refreshStorageSummary()
    }
}

fun AppViewModel.deleteDeviceBooks(books: List<DeviceBook>, clearReadingData: Boolean) {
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

fun AppViewModel.moveDeviceBooksToTrash(books: List<DeviceBook>) {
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


fun AppViewModel.refreshStorageSummary(force: Boolean = true) {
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

fun AppViewModel.clearServerBookCaches(bookIds: List<String>) {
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

fun AppViewModel.downloadServerBook(book: ServerBook) {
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

fun AppViewModel.removeServerDownload(book: ServerBook) {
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

