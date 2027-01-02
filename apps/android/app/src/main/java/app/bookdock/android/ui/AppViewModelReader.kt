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

// --- Reader Session Lifecycle ---

internal fun AppViewModel.setReaderWarmupCandidate(book: ServerBook?) {
    readerWarmupCandidate = book
    stopReaderWarmup()
    scheduleReaderWarmup()
}

internal fun AppViewModel.stopReaderWarmup() {
    readerWarmupJob?.cancel()
    readerWarmupJob = null
    activeServer?.invalidateWarmedOpening()
}

internal fun AppViewModel.scheduleReaderWarmup() {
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

internal fun AppViewModel.cancelReaderReads() {
    readerOpeningJob?.cancel()
    readerRulesJob?.cancel()
    readerRevalidation?.cancel()
    readerRevalidation = null
}

suspend fun AppViewModel.reloadReaderReplacements(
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

fun AppViewModel.applyPendingReaderReplacements(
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

fun AppViewModel.dismissPendingReaderReplacements(generation: Long) {
    _state.update { st ->
        val cur = st.activeReader ?: return@update st
        if (cur.generation != generation || cur.pendingReplacementRulesJson == null) return@update st
        st.copy(activeReader = cur.copy(pendingReplacementRulesJson = null))
    }
}

internal fun AppViewModel.loadOpeningReplacements(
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

fun AppViewModel.openSampleBook() {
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

fun AppViewModel.openBook(item: LibraryBookItem, overrideCfi: String? = null, expectedRevisionId: String? = null) {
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

fun AppViewModel.retryOpenReader() {
    val current = _state.value.activeReader ?: return
    val item = current.coverItem
    if (item != null) {
        openBook(item)
    } else if (current.content is ReadingContent.BundledSample) {
        openSampleBook()
    }
}

fun AppViewModel.closeReader() {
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

internal fun AppViewModel.isLibraryVisible(state: AppUiState): Boolean =
    appForegrounded && rootTab == RootTab.LIBRARY && state.activeReader == null

internal suspend fun AppViewModel.refreshVisibleLibrary(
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
        android.os.SystemClock.elapsedRealtime() - recent.second < AppViewModel.VISIBLE_REFRESH_COALESCE_MS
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

internal suspend fun AppViewModel.refreshVisibleTrash(server: BookDockServer, account: ServerAccount): Boolean {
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

internal fun AppViewModel.releaseTemporaryReaderFile() {
    val file = temporaryReaderFile ?: return
    temporaryReaderFile = null
    scope.launch(Dispatchers.IO) { remoteStore.releaseTemporaryPublication(file) }
}

fun AppViewModel.onReaderRelocate(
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

fun AppViewModel.onRenderProcessGone(generation: Long) {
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

fun AppViewModel.onReaderReady(generation: Long) {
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

fun AppViewModel.consumePendingRemoteSync(generation: Long, updatedAtMs: Long?) {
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

internal fun AppViewModel.onRootTabChanged(tab: RootTab) {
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
        if (lastArchiveHomeRefreshMs == 0L || elapsed >= AppViewModel.VISIBLE_REFRESH_COALESCE_MS) {
            refreshArchiveHome()
        }
    }
}

fun AppViewModel.setReaderTimerBodyVisible(generation: Long, visible: Boolean, panelOpen: Boolean) {
    val reader = _state.value.activeReader ?: return
    if (reader.generation != generation) return
    val jump = timerBody.update(generation, visible, panelOpen)
    if (!visible && readingTimer.isRunning) pauseAndFlushReadingTimer()
    if (jump != null && canRunAutomaticTimer()) {
        observeReaderTimerActivity(reader.content, jump.first, jump.second, "jump")
    }
}

internal fun AppViewModel.canRunAutomaticTimer(): Boolean =
    activeManualTimerId == null && _state.value.automaticReadingTimer && appForegrounded &&
        _state.value.activeReader?.let { timerBody.visible(it.generation) } == true

fun AppViewModel.setActiveManualTimer(id: String?) {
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

fun AppViewModel.renewManualTimerClaim(content: ReadingContent, activityAt: Long, explicit: Boolean, onDenied: () -> Unit) {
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

fun AppViewModel.releaseManualTimerClaim() {
    manualTimerClaim?.stop()
    manualTimerClaim = null
}

suspend fun AppViewModel.commitManualReadingTime(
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

internal fun AppViewModel.renewTimerClaim(now: Long, activity: Boolean) {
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

internal fun AppViewModel.releaseTimerClaim() {
    timerClaim?.stop()
    timerClaim = null
}

internal fun AppViewModel.timerBookId(content: ReadingContent): String? = when (content) {
    is ReadingContent.Device -> content.bookId
    is ReadingContent.Server -> content.bookId
    is ReadingContent.BundledSample -> null
}

internal fun AppViewModel.storedTimerEntryFor(
    content: ReadingContent,
    draft: app.bookdock.android.reader.AutomaticReadingDraft,
): app.bookdock.android.reader.StoredTimerDraft = app.bookdock.android.reader.StoredTimerDraft(
    key = content.bookKey,
    isDevice = content is ReadingContent.Device,
    expectedUserId = (content as? ReadingContent.Server)?.account?.userId,
    expiresAt = draft.expiresAt,
    draft = draft,
)

internal fun AppViewModel.loadStoredTimerDrafts(): MutableMap<String, app.bookdock.android.reader.StoredTimerDraft> =
    app.bookdock.android.reader.decodeStoredTimerDrafts(prefs.loadTimerDraftsJson())

internal fun AppViewModel.saveStoredTimerDrafts(stored: Map<String, app.bookdock.android.reader.StoredTimerDraft>) {
    prefs.saveTimerDraftsJson(
        if (stored.isEmpty()) null else app.bookdock.android.reader.encodeStoredTimerDrafts(stored.values),
    )
}

internal fun AppViewModel.checkpointActiveTimerDraft(uptimeSec: Double = android.os.SystemClock.elapsedRealtime() / 1000.0) {
    val content = readingTimerContent ?: return
    val snapshot = readingTimer.snapshot(uptimeSec) ?: return
    val stored = loadStoredTimerDrafts()
    storedTimerEntryFor(content, snapshot).let { stored[it.storageKey] = it }
    saveStoredTimerDrafts(stored)
}

internal fun AppViewModel.parkCurrentTimerDraft(uptimeSec: Double) {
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

internal fun AppViewModel.observeReaderTimerActivity(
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
fun AppViewModel.pauseAndFlushReadingTimer() {
    parkCurrentTimerDraft(android.os.SystemClock.elapsedRealtime() / 1000.0)
    ensureTimerLoop()
}

internal fun AppViewModel.ensureTimerLoop() {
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

internal fun AppViewModel.hasPendingTimerLoopWork(): Boolean {
    if (readingTimer.isRunning) return true
    if (prefs.manualDrafts().any { it.expiresAt != null }) return true
    if (loadStoredTimerDrafts().isNotEmpty()) return true
    return app.bookdock.android.reader.decodePendingServerSessions(
        prefs.loadPendingSessionUploadsJson(),
    ).any { item -> _state.value.connectedAccount?.let(item::belongsTo) == true }
}

internal suspend fun AppViewModel.runTimerTick(forceSettleKeys: Set<String> = emptySet()) {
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

internal suspend fun AppViewModel.persistTimedSession(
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

internal suspend fun AppViewModel.flushPendingServerSessionUploads(bookId: String? = null) {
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

