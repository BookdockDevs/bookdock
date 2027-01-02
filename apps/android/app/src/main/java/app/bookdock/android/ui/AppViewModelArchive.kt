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

fun AppViewModel.setArchiveStatsRange(range: app.bookdock.android.model.ArchiveStatsRange) {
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

fun AppViewModel.setArchivePeriodOffset(offset: Int) {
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

fun AppViewModel.setArchiveSummaryCards(
    order: List<app.bookdock.android.model.ArchiveSummaryCard>,
    enabled: Set<app.bookdock.android.model.ArchiveSummaryCard>,
) {
    val normalizedOrder = (order + app.bookdock.android.model.ArchiveSummaryCard.DEFAULT_ORDER).distinct()
    val safeEnabled = enabled.ifEmpty { app.bookdock.android.model.ArchiveSummaryCard.DEFAULTS }
    prefs.saveArchiveSummaryCardOrder(normalizedOrder)
    prefs.saveEnabledArchiveSummaryCards(safeEnabled)
    _state.update { it.copy(archiveSummaryCardOrder = normalizedOrder, enabledArchiveSummaryCards = safeEnabled) }
}

fun AppViewModel.resetArchiveSummaryCards() {
    setArchiveSummaryCards(
        app.bookdock.android.model.ArchiveSummaryCard.DEFAULT_ORDER,
        app.bookdock.android.model.ArchiveSummaryCard.DEFAULTS,
    )
}

fun AppViewModel.setArchiveSummaryComparison(enabled: Boolean) {
    if (_state.value.archiveSummaryComparison == enabled) return
    prefs.saveArchiveSummaryComparison(enabled)
    _state.update { it.copy(archiveSummaryComparison = enabled) }
    loadArchiveComparison()
}

fun AppViewModel.loadArchiveComparison() {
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

fun AppViewModel.setArchiveSelectedDay(day: String?) {
    archiveDayJob?.cancel()
    if (day == null) {
        _state.update { it.copy(archiveSelectedDay = null, archiveDaySnapshot = null, archiveDayLoading = false) }
        return
    }
    _state.update { it.copy(archiveSelectedDay = day, archiveDaySnapshot = statsCache.fresh(statsKey(day, day, true)), archiveDayLoading = true) }
    loadArchiveDaySnapshot(day)
}

internal fun AppViewModel.loadArchiveDaySnapshot(day: String) {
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

fun AppViewModel.updateArchiveBookQuery(query: app.bookdock.android.model.ArchiveBookQuery, immediate: Boolean = false) {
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

internal fun AppViewModel.importedArchiveStats(entries: List<app.bookdock.android.data.device.DeviceHistoryImport.Entry>): List<ArchiveBookStat> =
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

fun AppViewModel.refreshArchiveBooksList() {
    lastDeviceArchiveAllBooks = emptyList()
    scheduleArchiveListLoad(delayMs = 0L, userInitiated = true)
}

fun AppViewModel.resetArchiveBookQuery() {
    updateArchiveBookQuery(app.bookdock.android.model.ArchiveBookQuery(), immediate = true)
}

internal fun AppViewModel.scheduleArchiveListLoad(delayMs: Long, userInitiated: Boolean = false) {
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

internal fun AppViewModel.statsKey(from: String?, to: String?, breakdown: Boolean, heatmap: Boolean = false): StatsKey {
    val state = _state.value
    return StatsKey(from, to, breakdown, heatmap, state.connectedAccount?.scopeKey, state.showsHiddenBooks,
        LocalDate.now(), java.time.ZoneId.systemDefault().id)
}

fun AppViewModel.loadArchiveStats() {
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

internal suspend fun AppViewModel.fetchScopedArchiveSnapshot(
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


fun AppViewModel.setAutomaticReadingTimer(enabled: Boolean) {
    prefs.saveAutomaticReadingTimer(enabled)
    _state.update { it.copy(automaticReadingTimer = enabled) }
    if (!enabled) {
        timerBody.discardJump()
        pauseAndFlushReadingTimer()
    } else {
        ensureTimerLoop()
    }
}

fun AppViewModel.setReaderShowTimerPill(enabled: Boolean) {
    val next = _state.value.readerChromePrefs.copy(showTimerPill = enabled).normalized()
    prefs.saveReaderChromePreferences(next)
    _state.update { it.copy(readerShowTimerPill = next.showTimerPill, readerChromePrefs = next) }
}

fun AppViewModel.setReaderChromePreferences(next: app.bookdock.android.model.ReaderChromePreferences) {
    val normalized = next.normalized()
    prefs.saveReaderChromePreferences(normalized)
    _state.update { it.copy(readerShowTimerPill = normalized.showTimerPill, readerChromePrefs = normalized) }
}

fun AppViewModel.setReaderSelectionPreferences(next: app.bookdock.android.model.ReaderSelectionToolbarPreferences) {
    val normalized = next.normalized()
    prefs.saveSelectionToolbarPreferences(normalized)
    _state.update { it.copy(readerSelectionPrefs = normalized) }
}

fun AppViewModel.setReaderSingleHandMode(enabled: Boolean) {
    prefs.saveReaderSingleHandMode(enabled)
    _state.update { it.copy(readerSingleHandMode = enabled) }
}

fun AppViewModel.setReaderPortraitLock(enabled: Boolean) {
    prefs.saveReaderPortraitLock(enabled)
    _state.update { it.copy(readerPortraitLock = enabled) }
}

suspend fun AppViewModel.saveReadingGoals(goals: app.bookdock.android.model.ReadingGoals): String? {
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

internal suspend fun AppViewModel.syncReadingGoalsFromServer(server: BookDockServer, account: ServerAccount) {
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

fun AppViewModel.setArchiveModuleOrder(order: List<app.bookdock.android.model.ArchiveModule>) {
    prefs.saveArchiveModuleOrder(order)
    _state.update { it.copy(archiveModuleOrder = order) }
}

fun AppViewModel.toggleArchiveModuleVisibility(module: app.bookdock.android.model.ArchiveModule, visible: Boolean) {
    val next = if (visible) {
        _state.value.hiddenArchiveModules - module
    } else {
        _state.value.hiddenArchiveModules + module
    }
    prefs.saveHiddenArchiveModules(next)
    _state.update { it.copy(hiddenArchiveModules = next) }
}

fun AppViewModel.consumePendingWidgetDeepLink() {
    _state.update { it.copy(pendingWidgetDeepLink = null) }
}

fun AppViewModel.handleDeepLink(link: app.bookdock.android.widget.BookDockDeepLink) {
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

fun AppViewModel.scheduleWidgetSnapshotSync(immediate: Boolean = false) {
    widgetSyncJob?.cancel()
    widgetSyncJob = scope.launch {
        if (!immediate) kotlinx.coroutines.delay(2500L)
        publishWidgetSnapshot()
    }
}

internal suspend fun AppViewModel.publishWidgetSnapshot() {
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

fun AppViewModel.refreshArchive(userInitiated: Boolean = false) {
    invalidateArchiveReads()
    refreshArchiveHome(allowDisk = false, userInitiated = userInitiated)
}

internal fun AppViewModel.refreshArchiveHome(allowDisk: Boolean = true, preloadOnly: Boolean = false, userInitiated: Boolean = false) {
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

internal suspend fun AppViewModel.fetchAllArchiveBooks(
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

internal fun AppViewModel.mergeArchiveSnapshots(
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


internal fun AppViewModel.resetArchiveDetail(owner: app.bookdock.android.model.BookArchiveTarget? = null) {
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

suspend fun AppViewModel.galleryDetail(book: LibraryBookItem): BookArchiveDetail? {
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
suspend fun AppViewModel.readerWordsPerMinute(content: ReadingContent): Double? {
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

internal suspend fun AppViewModel.readArchiveDetail(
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

fun AppViewModel.loadBookArchive(target: BookArchiveTarget, libraryBook: LibraryBookItem?, force: Boolean = false) {
    val state = _state.value
    if (!target.isDevice && target.accountScope != state.connectedAccount?.scopeKey) return
    val same = state.archiveOwner == target
    if (!same) resetArchiveDetail(target)
    if (cachedBookChaptersForProgress(target.bookId, target.isDevice) == null) {
        scope.launch { loadBookChaptersForProgress(target.bookId, target.isDevice) }
    }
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

internal fun AppViewModel.loadArchiveDataDetail(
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

fun AppViewModel.loadArchiveBookNotes(target: app.bookdock.android.model.BookArchiveTarget) {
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

internal suspend fun AppViewModel.fetchArchiveBookNotesNow(target: app.bookdock.android.model.BookArchiveTarget) {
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

internal fun AppViewModel.mutateArchiveNotes(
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

fun AppViewModel.deleteArchiveBookMarks(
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

internal fun AppViewModel.editArchiveBookMark(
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

suspend fun AppViewModel.loadIdeaSharingForEdit(
    bookId: String,
    revisionId: String?,
): app.bookdock.android.model.ReaderIdeaSharing? {
    val server = activeServer ?: return null
    if (bookId.isBlank()) return null
    return runCatching { server.ideaSharing(bookId, revisionId) }.getOrNull()
}

internal fun AppViewModel.serverIdeaImages(bookId: String): app.bookdock.android.ui.reader.IdeaImages {
    val acc = _state.value.connectedAccount ?: activeServer?.account
    val bookKey = if (acc != null) {
        ReadingContent.Server(acc, bookId, null, "", "personal", "epub").bookKey
    } else {
        "reader.server.idea.$bookId"
    }
    return app.bookdock.android.ui.reader.IdeaImages(remoteStore.imageDirectory(bookKey)) { activeServer }
}

internal suspend fun AppViewModel.uploadStagedIdeaImagesAndEdit(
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

fun AppViewModel.deleteArchiveBookReview(reviewId: String, target: app.bookdock.android.model.BookArchiveTarget) {
    if (_state.value.archiveBookReviews.none { it.id == reviewId && it.canDelete }) return
    mutateArchiveNotes(target) { server -> checkNotNull(server).deleteReview(reviewId) }
}

fun AppViewModel.archiveNoteSortInitial() = prefs.loadNoteSort()

fun AppViewModel.saveArchiveNoteSort(sort: app.bookdock.android.model.BookNoteSort) {
    prefs.saveNoteSort(sort)
}

internal fun AppViewModel.archiveIdeaImages(target: app.bookdock.android.model.BookArchiveTarget): app.bookdock.android.ui.reader.IdeaImages {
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

fun AppViewModel.setBookSummaryCards(
    order: List<app.bookdock.android.model.BookSummaryCard>,
    enabled: Set<app.bookdock.android.model.BookSummaryCard>,
) {
    val normalizedOrder = (order + app.bookdock.android.model.BookSummaryCard.DEFAULT_ORDER).distinct()
    val safeEnabled = enabled.ifEmpty { app.bookdock.android.model.BookSummaryCard.DEFAULTS }
    prefs.saveBookSummaryCardOrder(normalizedOrder)
    prefs.saveEnabledBookSummaryCards(safeEnabled)
    _state.update { it.copy(bookSummaryCardOrder = normalizedOrder, enabledBookSummaryCards = safeEnabled) }
}

fun AppViewModel.resetBookSummaryCards() {
    setBookSummaryCards(
        app.bookdock.android.model.BookSummaryCard.DEFAULT_ORDER,
        app.bookdock.android.model.BookSummaryCard.DEFAULTS,
    )
}

fun AppViewModel.loadMoreArchiveBookSessions(target: app.bookdock.android.model.BookArchiveTarget) {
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

suspend fun AppViewModel.updateArchiveSession(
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

suspend fun AppViewModel.updateArchiveCompletionDate(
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
suspend fun AppViewModel.exportArchiveData(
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

suspend fun AppViewModel.fetchWeReadSkillConfigured(): Boolean {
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

suspend fun AppViewModel.verifyWeReadSession(usingServer: Boolean): app.bookdock.android.model.WeReadSessionStatus {
    return if (usingServer) {
        val server = activeServer ?: return app.bookdock.android.model.WeReadSessionStatus(false, valid = false)
        runCatching { server.weReadSessionStatus() }
            .getOrElse { app.bookdock.android.model.WeReadSessionStatus(false, valid = false) }
    } else {
        deviceWeReadImport.verifySession()
    }
}

suspend fun AppViewModel.disconnectWeReadSession(usingServer: Boolean) {
    if (usingServer) {
        activeServer?.disconnectWeReadSession()
    } else {
        deviceWeReadImport.disconnectSession()
    }
}

suspend fun AppViewModel.previewLegadoImport(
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

suspend fun AppViewModel.fetchWeReadCatalog(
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

suspend fun AppViewModel.importServerReadingHistory(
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

suspend fun AppViewModel.applyDeviceHistoryEntries(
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

suspend fun AppViewModel.fetchImportedCoverBytes(rawUrl: String): ByteArray? {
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

suspend fun AppViewModel.startServerWeReadLogin(): app.bookdock.android.model.WeReadLoginStart {
    val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
    return server.startWeReadLogin()
}

suspend fun AppViewModel.pollServerWeReadLogin(id: String): app.bookdock.android.model.WeReadLoginStatus {
    val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", "Login required")
    return server.weReadLoginStatus(id)
}

suspend fun AppViewModel.cancelServerWeReadLogin(id: String) {
    activeServer?.cancelWeReadLogin(id)
}

suspend fun AppViewModel.searchLocatorTargets(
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

suspend fun AppViewModel.computeLocatorReport(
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

suspend fun AppViewModel.mountArchiveTarget(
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

suspend fun AppViewModel.clearArchiveData(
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

fun AppViewModel.openBookAtCfi(item: LibraryBookItem, cfi: String, revisionId: String?) {
    openBook(item, overrideCfi = cfi, expectedRevisionId = revisionId)
}

private val bookChaptersProgressCache =
    java.util.concurrent.ConcurrentHashMap<String, List<app.bookdock.android.model.ChapterProgressSource>>()

private fun AppViewModel.chapterProgressCacheKey(bookId: String, isDevice: Boolean): String {
    val scope = if (isDevice) "device" else _state.value.connectedAccount?.scopeKey.orEmpty()
    return "$scope:$bookId"
}

fun AppViewModel.cachedBookChaptersForProgress(
    bookId: String,
    isDevice: Boolean,
): List<app.bookdock.android.model.ChapterProgressSource>? =
    bookChaptersProgressCache[chapterProgressCacheKey(bookId, isDevice)]

suspend fun AppViewModel.loadBookChaptersForProgress(
    bookId: String,
    isDevice: Boolean,
): List<app.bookdock.android.model.ChapterProgressSource> {
    val cacheKey = chapterProgressCacheKey(bookId, isDevice)
    bookChaptersProgressCache[cacheKey]?.let { return it }
    return withContext(Dispatchers.IO) {
        try {
            val loaded = if (isDevice) {
                val book = vault.getBook(bookId, includeTrashed = false) ?: return@withContext emptyList()
                app.bookdock.android.data.device.DeviceReadingWordCount.readLocalChapterProgress(book, vault)
            } else {
                val server = activeServer ?: return@withContext emptyList()
                server.bookChapters(bookId, showHidden = _state.value.showsHiddenBooks)
            }
            bookChaptersProgressCache[cacheKey] = loaded
            loaded
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
    }
}

suspend fun AppViewModel.addRetroactiveReadingTime(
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

suspend fun AppViewModel.deleteArchiveSession(item: LibraryBookItem, sessionId: String): Result<Unit> = try {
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

suspend fun AppViewModel.addArchiveCompletion(item: LibraryBookItem, completedAtMs: Long): Result<Unit> = try {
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

suspend fun AppViewModel.deleteArchiveCompletion(item: LibraryBookItem, completionId: String): Result<Unit> = try {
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

fun AppViewModel.onAppForegrounded() {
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

internal suspend fun AppViewModel.refreshConnectedReading(server: BookDockServer, account: ServerAccount): Boolean {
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

internal suspend fun AppViewModel.refreshOpenServerReader(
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

internal suspend fun AppViewModel.revalidateServerReaderInBackground(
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

internal fun AppViewModel.queueRemotePosition(generation: Long, progress: ReadingProgress, requestedAt: Long) {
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

fun AppViewModel.onAppBackgrounded() {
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

fun AppViewModel.currentServer(account: ServerAccount): BookDockServer? =
    activeServer?.takeIf { it.account == account && _state.value.connectedAccount == account }


fun AppViewModel.dictionaryGateway(account: ServerAccount?): app.bookdock.android.data.device.DictionaryServerGateway? {
    if (account == null) return null
    val server = currentServer(account) ?: return null
    val isOwner = _state.value.accountProfile?.role == "owner"
    val allowUpload = _state.value.instanceInfo?.allowUserResourceUpload
    return server.dictionaryGateway(isOwner, allowUpload)
}

fun AppViewModel.createDictionaryStore(account: ServerAccount?): app.bookdock.android.data.device.DictionaryStore {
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

fun AppViewModel.schedulePendingFlush(account: ServerAccount) {
    if (currentServer(account) != null) scheduleDebouncedFlush()
}

internal fun AppViewModel.scheduleDebouncedFlush() {
    debouncedFlushJob?.cancel()
    debouncedFlushJob = scope.launch {
        delay(700L)
        val server = activeServer ?: return@launch
        val account = _state.value.connectedAccount ?: return@launch
        scope.launch { runCatching { flushPendingWrites(server, account) } }
    }
}

internal suspend fun AppViewModel.flushPendingWrites(server: BookDockServer, account: ServerAccount): SyncStatusSummary? {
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

internal fun AppViewModel.updateReadingProjection(account: ServerAccount) {
    val summary = remoteStore.getSyncStatus(account)
    val localProgress = remoteStore.localCatalogProgress(account)
    val downloaded = remoteStore.downloadedBookIds(account)
    if (localProgress != _state.value.localServerProgress) catalogReadingChanges++
    _state.update {
        it.copy(syncStatus = summary, localServerProgress = localProgress, downloadedBookIds = downloaded)
    }
}

fun AppViewModel.notifyLocalFontsChanged() {
    _state.update { it.copy(readerThemeGeneration = it.readerThemeGeneration + 1) }
}

internal suspend fun AppViewModel.refreshAccountReaderTheme(server: BookDockServer, account: ServerAccount) {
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

suspend fun AppViewModel.importDeviceFont(uri: Uri): app.bookdock.android.data.device.DeviceReadingFont {
    val entry = readingResources.importDeviceFont(uri)
    notifyLocalFontsChanged()
    return entry
}

internal fun AppViewModel.resumeReadingOrders(account: ServerAccount) {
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

suspend fun AppViewModel.copyDeviceFontToAccount(localId: String, account: ServerAccount): String = withContext(Dispatchers.IO) {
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

suspend fun AppViewModel.uploadDeviceFont(localId: String): String = withContext(Dispatchers.IO) {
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

suspend fun AppViewModel.deleteFonts(ids: List<String>) = withContext(Dispatchers.IO) {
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

suspend fun AppViewModel.updateAccountFontPreference(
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

suspend fun AppViewModel.updateAccountFontOrder(ids: List<String>) {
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

suspend fun AppViewModel.exportFontsToShareFile(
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

