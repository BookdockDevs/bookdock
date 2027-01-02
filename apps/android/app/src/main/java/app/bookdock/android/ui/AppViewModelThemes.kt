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

// --- Reading Theme CRUD / Transfer / Package Import-Export (mirroring iOS ReadingScreen+Theme.swift) ---

fun AppViewModel.hasUndoThemeDeletion(): Boolean {
    val undo = lastThemeDeletion ?: return false
    return !undo.isEmpty && undo.account == _state.value.connectedAccount
}

suspend fun AppViewModel.loadThemeImageBytes(id: String): ByteArray? = withContext(Dispatchers.IO) {
    loadReaderThemeResource(_state.value.connectedAccount, "image", id, cacheOnly = false)?.bytes
}

suspend fun AppViewModel.importThemePackage(uri: Uri) {
    app.bookdock.android.data.device.ThemePackageBridge.importPackage(
        context = appContext,
        uri = uri,
        store = readingResources,
        normalizeLegacy = { raw -> kotlinx.coroutines.runBlocking { themeCatalogBridge.normalizeThemeLibrary(raw) } },
    )
    notifyLocalFontsChanged()
}

suspend fun AppViewModel.exportThemePackage(keys: Set<app.bookdock.android.model.ReaderResourceKey>?): File {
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

suspend fun AppViewModel.saveThemePalette(draft: app.bookdock.android.model.ReaderPaletteDraft) {
    saveThemeCard(
        kind = "palettes",
        id = draft.resourceId,
        scope = draft.scope,
        images = listOfNotNull(draft.wallpaper),
    ) { library ->
        app.bookdock.android.model.ReaderThemeLibraryHelper.upsertPalette(draft, library)
    }
}

suspend fun AppViewModel.saveThemeCssCard(draft: app.bookdock.android.model.ReaderCssCardDraft) {
    saveThemeCard(
        kind = "css",
        id = draft.resourceId,
        scope = draft.scope,
        images = draft.assets,
    ) { library ->
        app.bookdock.android.model.ReaderThemeLibraryHelper.upsertCssCard(draft, library)
    }
}

suspend fun AppViewModel.saveThemeDefinition(draft: app.bookdock.android.model.ReaderDefinition) {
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

suspend fun AppViewModel.resetBuiltinTheme(kind: String, id: String, scope: app.bookdock.android.model.ReaderThemeResourceScope) {
    val defaultsRaw = themeCatalogBridge.initialThemeLibrary()
    val defaults = app.bookdock.android.model.ReaderThemeLibraryHelper.themeLibraryObject(defaultsRaw)
    val original = app.bookdock.android.model.ReaderThemeLibraryHelper.findRecord(kind, id, defaults)
        ?: throw IOException("Built-in resource unavailable")
    saveThemeCard(kind, id, scope, emptyList()) { library ->
        app.bookdock.android.model.ReaderThemeLibraryHelper.upsert(kind, id, id, original, library)
    }
}

suspend fun AppViewModel.copyThemeResource(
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

internal suspend fun AppViewModel.saveThemeCard(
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

internal suspend fun AppViewModel.persistThemeImages(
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

internal suspend fun AppViewModel.remoteThemeFonts(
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

suspend fun AppViewModel.deleteThemeCards(keys: Set<app.bookdock.android.model.ReaderResourceKey>) {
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

suspend fun AppViewModel.undoThemeDeletion() {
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

suspend fun AppViewModel.reorderAccountThemes(kind: String, ids: List<String>) {
    val state = _state.value
    val account = state.connectedAccount ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
    val server = activeServer ?: throw ServerException.Api(401, "UNAUTHORIZED", null)
    val defaultsRaw = runCatching { themeCatalogBridge.initialThemeLibrary() }.getOrNull()
    server.updateThemeOrder(kind, ids, account, defaultsRaw)
    if (activeServer === server && _state.value.connectedAccount == account) {
        refreshAccountReaderTheme(server, account)
    }
}

internal fun AppViewModel.applyUpdatedAccountCustomThemes(server: BookDockServer, account: ServerAccount, updated: String) {
    if (activeServer !== server || _state.value.connectedAccount != account) return
    val current = _state.value.accountReaderTheme ?: ReaderThemeSource()
    val next = current.copy(customThemes = updated)
    prefs.saveAccountTheme(account, next)
    _state.update { it.copy(accountReaderTheme = next, readerThemeGeneration = it.readerThemeGeneration + 1) }
}

suspend fun AppViewModel.loadReaderThemeResource(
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

