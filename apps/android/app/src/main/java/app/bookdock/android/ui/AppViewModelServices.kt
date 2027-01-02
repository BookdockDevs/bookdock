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

suspend fun AppViewModel.lookupProviderIcon(provider: String): ByteArray? {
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

internal fun AppViewModel.resolveCombinedMetadataProviders(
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

suspend fun AppViewModel.loadMetadataLookupProviders(): List<app.bookdock.android.model.MetadataLookupProvider> {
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

internal suspend fun AppViewModel.fetchAccountMetadataGrant(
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

suspend fun AppViewModel.searchMetadata(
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

suspend fun AppViewModel.fetchMetadataDetail(candidate: MetadataSearchCandidate): MetadataSearchCandidate? {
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

suspend fun AppViewModel.fetchMetadataCover(candidate: MetadataSearchCandidate, url: String): ByteArray? {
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

fun AppViewModel.usesDeviceWeReadSkill(): Boolean =
    metadataSourceOwner.usesDeviceKey(
        app.bookdock.android.data.device.DeviceMetadataCredentials.PROVIDER_WEREAD,
        _state.value.connectedAccount,
    )

fun AppViewModel.formatMetadataError(error: Throwable): String {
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

suspend fun AppViewModel.testThirdPartyConnection(provider: String, usesServer: Boolean, key: String?): Boolean {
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

suspend fun AppViewModel.saveThirdPartyApiKey(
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

suspend fun AppViewModel.transferThirdPartyKeyToServer(provider: String): app.bookdock.android.model.MetadataLookupConfiguration? {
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

suspend fun AppViewModel.installPersonalSourceFromGitHub(url: String): app.bookdock.android.model.PersonalMetadataSource {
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

suspend fun AppViewModel.installPersonalSourceFromZip(bytes: ByteArray, fileName: String): app.bookdock.android.model.PersonalMetadataSource {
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

suspend fun AppViewModel.transferPersonalSourceToServer(source: app.bookdock.android.model.PersonalMetadataSource) {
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

suspend fun AppViewModel.removePersonalSource(source: app.bookdock.android.model.PersonalMetadataSource, isDevice: Boolean) {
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

suspend fun AppViewModel.loadPersonalSourceVariables(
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

suspend fun AppViewModel.savePersonalSourceVariables(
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

suspend fun AppViewModel.exportBookToCache(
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

internal fun AppViewModel.pruneStaleExports(exportDir: File) {
    val cutoff = System.currentTimeMillis() - 60L * 60L * 1000L
    exportDir.listFiles().orEmpty().forEach { file ->
        if (file.isFile && file.lastModified() < cutoff) {
            file.delete()
        }
    }
}

suspend fun AppViewModel.fullCover(item: LibraryBookItem.Server): ByteArray? {
    val server = activeServer ?: return null
    val account = server.account ?: return null
    val bytes = try {
        server.fetchCoverBytes(item.book.id, item.book.coverUrl, CoverTier.ORIGINAL)
    } catch (_: IOException) {
        null
    }
    return bytes?.takeIf { server === activeServer && server.account == account && it.isNotEmpty() }
}

suspend fun AppViewModel.exportCoverToCache(item: LibraryBookItem, bytes: ByteArray): Pair<File, String>? = withContext(Dispatchers.IO) {
    if (bytes.isEmpty()) return@withContext null
    val exportDir = File(appContext.cacheDir, "book-exports").apply { mkdirs() }
    pruneStaleExports(exportDir)
    val ext = app.bookdock.android.ui.library.detectImageExtension(bytes)
    val safeBase = item.title.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().trimEnd('.', ' ').ifEmpty { "cover" }
    val file = File.createTempFile("cover-", ".$ext", exportDir)
    file.writeBytes(bytes)
    file to "$safeBase-cover.$ext"
}

suspend fun AppViewModel.loadBookShareLink(context: app.bookdock.android.model.BookShareContext): Result<app.bookdock.android.model.BookShareLink?> {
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

suspend fun AppViewModel.createBookShareLink(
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

suspend fun AppViewModel.revokeBookShareLink(context: app.bookdock.android.model.BookShareContext): Result<Unit> {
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

fun AppViewModel.resolveBookShareUrl(rawUrl: String): String =
    activeServer?.resolveShareUrl(rawUrl) ?: rawUrl

fun AppViewModel.lastBookShareDuration(userId: String): app.bookdock.android.model.BookShareDuration {
    val raw = appContext.getSharedPreferences("bookdock_share_prefs", Context.MODE_PRIVATE)
        .getString("duration:$userId", null)
    return app.bookdock.android.model.BookShareDuration.fromRaw(raw)
        ?: app.bookdock.android.model.BookShareDuration.SEVEN_DAYS
}

internal fun AppViewModel.saveLastBookShareDuration(userId: String, duration: app.bookdock.android.model.BookShareDuration) {
    appContext.getSharedPreferences("bookdock_share_prefs", Context.MODE_PRIVATE)
        .edit().putString("duration:$userId", duration.rawValue).apply()
}

fun AppViewModel.toggleSharedWorkPinned(base: LibraryBookItem.Server, selected: ServerBook) {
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

fun AppViewModel.changeSharedVisibility(base: LibraryBookItem.Server, selected: ServerBook, work: Boolean) {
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

fun AppViewModel.deleteSharedBook(base: LibraryBookItem.Server, selected: ServerBook, deleteWork: Boolean) {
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

internal fun AppViewModel.showSharedUndoToast(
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

internal suspend fun AppViewModel.refreshSharedVisibility(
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

fun AppViewModel.closeBookDetail() {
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

fun AppViewModel.toggleBookPinned(item: LibraryBookItem) {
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

fun AppViewModel.toggleBookHidden(item: LibraryBookItem) {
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

fun AppViewModel.moveBookToTrash(item: LibraryBookItem, clearReadingData: Boolean) {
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

fun AppViewModel.restoreBookFromTrash(item: LibraryBookItem) {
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

fun AppViewModel.permanentlyDeleteBookFromTrash(item: LibraryBookItem) {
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

fun AppViewModel.emptyTrash() {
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

