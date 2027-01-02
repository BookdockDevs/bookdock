package app.bookdock.android.data.server

import android.content.Context
import app.bookdock.android.model.AccountProfile
import app.bookdock.android.model.CatalogVisibility
import app.bookdock.android.model.InstanceInfo
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.model.ServerTag
import app.bookdock.android.model.effectiveLastReadAtMs
import app.bookdock.android.model.sha256Hex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Atomic per-(account, library) catalog snapshot & incremental sync store.
 * Mirrors iOS CatalogSync.swift:
 * - Deduplicates concurrent refreshes for the same `(account, libraryId)` via `inFlight`.
 * - Uses `/ext/books/changes` for both personal and shared libraries, falling back to paginated
 *   listings only when an older server omits the incremental route.
 * - Keys incremental entries by `libraryVersionLinkId` and validates upsert/remove payloads.
 * - Only commits entries + cursor atomically after all pages (`hasMore == false`) finish.
 * - Guards against cursor cycles, > 2000 pages, and more than one reset per refresh.
 * - Discards snapshots on 401/403/404 or `LIBRARY_NOT_FOUND`.
 */
class CatalogSync internal constructor(private val rootDir: File) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "Catalog").apply { mkdirs() })
    private val lock = Any()
    private class Refresh(val task: Deferred<List<ServerBook>>, var waiters: Int = 0)
    private val inFlight = mutableMapOf<Pair<Any, String>, Refresh>()

    fun loadCachedBooks(account: ServerAccount, libraryId: String): List<ServerBook>? =
        loadSnapshotState(account, libraryId)?.second

    fun discardLibrary(account: ServerAccount, libraryId: String, canPublish: () -> Boolean) = synchronized(lock) {
        if (!canPublish()) return@synchronized
        snapshotFile(account, libraryId).delete()
        visibilityFile(account, libraryId).delete()
        directoryFile(account, libraryId).delete()
    }

    suspend fun refreshVisibility(
        server: BookDockServer,
        account: ServerAccount,
        libraryId: String,
        isPersonal: Boolean,
        canPublish: () -> Boolean,
    ): Pair<CatalogVisibility, CatalogVisibility> {
        val current = server.fetchCatalogVisibility(libraryId, isPersonal)
        val cached = withContext(Dispatchers.IO) {
            synchronized(lock) {
                val merged = current.fillingMissingFrom(loadVisibility(account, libraryId))
                if (canPublish()) saveVisibility(account, libraryId, merged, canPublish)
                merged
            }
        }
        return current to cached
    }

    internal fun saveVisibility(
        account: ServerAccount,
        libraryId: String,
        visibility: CatalogVisibility,
        canPublish: () -> Boolean = { true },
    ) {
        val target = visibilityFile(account, libraryId)
        val tmp = File(rootDir, "${target.name}.tmp")
        val root = JSONObject().apply {
            put("shelvesKnown", visibility.shelvesKnown)
            put("classificationsKnown", visibility.classificationsKnown)
            put("hiddenShelfIds", JSONArray(visibility.hiddenShelfIds.toList()))
            put(
                "hiddenCategoryPaths",
                JSONArray().apply {
                    for (path in visibility.hiddenCategoryPaths) put(JSONArray(path))
                }
            )
            put("hiddenTagNames", JSONArray(visibility.hiddenTagNames.toList()))
        }
        try {
            rootDir.mkdirs()
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (canPublish()) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: Exception) {
            // Non-fatal visibility cache write error.
        } finally {
            tmp.delete()
        }
    }

    fun loadVisibility(account: ServerAccount, libraryId: String): CatalogVisibility? = synchronized(lock) {
        val file = visibilityFile(account, libraryId)
        if (!file.exists()) return null
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val shelfIds = buildSet {
                val arr = obj.optJSONArray("hiddenShelfIds")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val id = arr.optString(i)
                        if (id.isNotBlank()) add(id)
                    }
                }
            }
            val categoryPaths = buildList {
                val arr = obj.optJSONArray("hiddenCategoryPaths")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val pArr = arr.optJSONArray(i) ?: continue
                        val path = buildList {
                            for (j in 0 until pArr.length()) {
                                val seg = pArr.optString(j)
                                if (seg.isNotBlank()) add(seg)
                            }
                        }
                        if (path.isNotEmpty()) add(path)
                    }
                }
            }
            val tagNames = buildSet {
                val arr = obj.optJSONArray("hiddenTagNames")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val name = arr.optString(i)
                        if (name.isNotBlank()) add(name)
                    }
                }
            }
            CatalogVisibility(
                hiddenShelfIds = shelfIds,
                hiddenCategoryPaths = categoryPaths,
                hiddenTagNames = tagNames,
                shelvesKnown = obj.getBoolean("shelvesKnown"),
                classificationsKnown = obj.getBoolean("classificationsKnown"),
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun visibilityFile(account: ServerAccount, libraryId: String): File {
        val libHash = sha256Hex(libraryId).take(16)
        return File(rootDir, "${account.scopeKey}_${libHash}.visibility.json")
    }

    data class DirectorySnapshot(
        val shelves: List<ServerShelf>,
        val categories: List<ServerCategory>,
        val tags: List<ServerTag>,
    )

    fun saveDirectorySnapshot(
        account: ServerAccount,
        libraryId: String,
        shelves: List<ServerShelf>,
        categories: List<ServerCategory>,
        tags: List<ServerTag>,
        canPublish: () -> Boolean = { true },
    ) {
        val target = directoryFile(account, libraryId)
        val tmp = File(rootDir, "${target.name}.tmp")
        val root = JSONObject().apply {
            put(
                "shelves",
                JSONArray().apply {
                    for (s in shelves) {
                        put(
                            JSONObject()
                                .put("id", s.id)
                                .put("name", s.name)
                                .put("bookCount", s.bookCount)
                                .put("visibleCount", s.visibleCount)
                                .put("pinned", s.pinned)
                                .put("hidden", s.hidden)
                                .put("sortOrder", s.sortOrder)
                                .put("createdAt", s.createdAtMs)
                                .put("updatedAt", s.updatedAtMs),
                        )
                    }
                },
            )
            put(
                "categories",
                JSONArray().apply {
                    for (c in categories) {
                        put(
                            JSONObject()
                                .put("id", c.id)
                                .put("path", JSONArray(c.path))
                                .put("name", c.name)
                                .put("parentId", c.parentId ?: JSONObject.NULL)
                                .put("bookCount", c.bookCount)
                                .put("visibleCount", c.visibleCount)
                                .put("subtreeBookCount", c.subtreeBookCount)
                                .put("visibleSubtreeCount", c.visibleSubtreeCount)
                                .put("pinned", c.pinned)
                                .put("hidden", c.hidden)
                                .put("sortOrder", c.sortOrder)
                                .put("createdAt", c.createdAtMs)
                                .put("updatedAt", c.updatedAtMs),
                        )
                    }
                },
            )
            put(
                "tags",
                JSONArray().apply {
                    for (t in tags) {
                        put(
                            JSONObject()
                                .put("name", t.name)
                                .put("bookCount", t.bookCount)
                                .put("visibleCount", t.visibleCount)
                                .put("pinned", t.pinned)
                                .put("hidden", t.hidden)
                                .put("sortOrder", t.sortOrder)
                                .put("createdAt", t.createdAtMs)
                                .put("updatedAt", t.updatedAtMs),
                        )
                    }
                },
            )
        }
        try {
            rootDir.mkdirs()
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (canPublish()) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: Exception) {
            // Non-fatal directory cache write error.
        } finally {
            tmp.delete()
        }
    }

    fun loadDirectorySnapshot(account: ServerAccount, libraryId: String): DirectorySnapshot? = synchronized(lock) {
        val file = directoryFile(account, libraryId)
        if (!file.exists()) return null
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val shelves = buildList {
                val arr = obj.optJSONArray("shelves") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(BookDockServer.parseShelf(it).copy(visibleCount = it.optInt("visibleCount", 0))) }
                }
            }
            val categories = buildList {
                val arr = obj.optJSONArray("categories") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(BookDockServer.parseCategory(it).copy(visibleCount = it.optInt("visibleCount", 0), visibleSubtreeCount = it.optInt("visibleSubtreeCount", 0))) }
                }
            }
            val tags = buildList {
                val arr = obj.optJSONArray("tags") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(BookDockServer.parseTag(it).copy(visibleCount = it.optInt("visibleCount", 0))) }
                }
            }
            DirectorySnapshot(shelves = shelves, categories = categories, tags = tags)
        } catch (_: Exception) {
            null
        }
    }

    private fun directoryFile(account: ServerAccount, libraryId: String): File {
        val libHash = sha256Hex(libraryId).take(16)
        return File(rootDir, "${account.scopeKey}_${libHash}.directory.json")
    }

    fun discardAccount(account: ServerAccount) = synchronized(lock) {
        val prefix = "${account.scopeKey}_"
        rootDir.listFiles()?.forEach { file ->
            if (file.name.startsWith(prefix)) file.delete()
        }
    }

    data class CachedAccountMetadata(
        val profile: AccountProfile?,
        val libraries: List<ServerLibrary>,
        val instanceInfo: InstanceInfo? = null,
    )

    fun saveAccountMetadata(
        account: ServerAccount,
        profile: AccountProfile,
        libraries: List<ServerLibrary>,
        instanceInfo: InstanceInfo? = null,
    ) = synchronized(lock) {
        val target = accountMetaFile(account)
        val tmp = File(rootDir, "${target.name}.tmp")
        val existingInstance = if (instanceInfo == null && target.exists()) {
            runCatching {
                JSONObject(target.readText(Charsets.UTF_8)).optJSONObject("instanceInfo")?.let(BookDockServer::parseInstanceInfo)
            }.getOrNull()
        } else null
        val effectiveInstance = instanceInfo ?: existingInstance
        val root = JSONObject().apply {
            put(
                "profile",
                JSONObject().apply {
                    put("id", profile.id)
                    put("username", profile.username)
                    if (profile.displayName != null) put("displayName", profile.displayName)
                    if (profile.role != null) put("role", profile.role)
                    if (profile.avatarKey != null) put("avatarKey", profile.avatarKey)
                    if (profile.avatarUrl != null) put("avatarUrl", profile.avatarUrl)
                    if (profile.bio != null) put("bio", profile.bio)
                }
            )
            if (effectiveInstance != null) {
                put(
                    "instanceInfo",
                    JSONObject().apply {
                        put("allowUserUpload", effectiveInstance.allowUserUpload)
                        put("allowUserResourceUpload", effectiveInstance.allowUserResourceUpload)
                        if (effectiveInstance.uploadMaxBytes != null) put("uploadMaxBytes", effectiveInstance.uploadMaxBytes)
                    }
                )
            }
            val libsArr = JSONArray()
            for (lib in libraries) {
                libsArr.put(
                    JSONObject().apply {
                        put("id", lib.id)
                        put("name", lib.name)
                        put("type", lib.type)
                        if (lib.visibility != null) put("visibility", lib.visibility)
                        if (lib.relation != null) put("relation", lib.relation)
                        put("workCount", lib.workCount)
                        if (lib.ownerUsername != null) put("ownerUsername", lib.ownerUsername)
                    }
                )
            }
            put("libraries", libsArr)
        }
        try {
            rootDir.mkdirs()
            tmp.writeText(root.toString(), Charsets.UTF_8)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            // Non-fatal metadata cache write error.
        } finally {
            tmp.delete()
        }
    }

    fun loadAccountMetadata(account: ServerAccount): CachedAccountMetadata? = synchronized(lock) {
        val file = accountMetaFile(account)
        if (!file.exists()) return null
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val profile = obj.optJSONObject("profile")?.let { BookDockServer.parseAccountProfile(it) }
            val instanceInfo = obj.optJSONObject("instanceInfo")?.let { BookDockServer.parseInstanceInfo(it) }
            val libsArr = obj.optJSONArray("libraries") ?: JSONArray()
            val libraries = buildList {
                for (i in 0 until libsArr.length()) {
                    val libObj = libsArr.optJSONObject(i) ?: continue
                    add(BookDockServer.parseLibrary(libObj))
                }
            }
            CachedAccountMetadata(profile = profile, libraries = libraries, instanceInfo = instanceInfo)
        } catch (_: Exception) {
            null
        }
    }

    private fun accountMetaFile(account: ServerAccount): File =
        File(rootDir, "${account.scopeKey}_meta.json")

    suspend fun refreshPersonalLibrary(
        server: BookDockServer,
        account: ServerAccount,
        libraryId: String,
        canPublish: () -> Boolean,
    ): List<ServerBook> = refreshCoalesced(server, libraryId) {
        refreshCatalog(
            account, libraryId, isPersonal = true, canPublish,
            fetchChanges = { cursor -> server.catalogChanges(libraryId, cursor) },
            listPage = { page -> server.listPersonalBooks(page, pageSize = 50, showHidden = true) },
        )
    }

    suspend fun refreshSharedLibrary(
        server: BookDockServer,
        account: ServerAccount,
        libraryId: String,
        canPublish: () -> Boolean,
    ): List<ServerBook> = refreshCoalesced(server, libraryId) {
        refreshCatalog(
            account, libraryId, isPersonal = false, canPublish,
            fetchChanges = { cursor -> server.catalogChanges(libraryId, cursor) },
            listPage = { page -> server.listSharedLibraryBooks(libraryId, page, pageSize = 50, showHidden = true) },
        )
    }

    internal suspend fun refreshCatalog(
        account: ServerAccount,
        libraryId: String,
        isPersonal: Boolean,
        canPublish: () -> Boolean,
        fetchChanges: suspend (cursor: String?) -> CatalogSyncPage,
        listPage: suspend (page: Int) -> Pair<List<ServerBook>, Boolean>,
    ): List<ServerBook> {
        try {
            return runIncrementalSync(account, libraryId, isPersonal, canPublish, fetchChanges)
        } catch (e: ServerException) {
            currentCoroutineContext().ensureActive()
            if (!e.isMissingIncrementalRoute()) {
                handleCatalogError(e, account, libraryId, canPublish)
                throw e
            }
        }

        try {
            val all = mutableListOf<ServerBook>()
            for (page in 1..MAX_SYNC_PAGES) {
                val (books, hasMore) = listPage(page)
                all.addAll(books)
                if (!hasMore) break
                if (books.isEmpty() || page == MAX_SYNC_PAGES) throw ServerException.InvalidResponse("incomplete_catalog")
            }
            val sorted = sortBooks(all)
            currentCoroutineContext().ensureActive()
            saveSnapshot(account, libraryId, cursor = null, books = sorted, canPublish)
            return sorted
        } catch (e: ServerException) {
            currentCoroutineContext().ensureActive()
            handleCatalogError(e, account, libraryId, canPublish)
            throw e
        }
    }

    private fun handleCatalogError(
        e: ServerException,
        account: ServerAccount,
        libraryId: String,
        canPublish: () -> Boolean,
    ) {
        if (!e.isUnauthorized && (e.isPermissionOrMissing || (e is ServerException.Api && e.code == "LIBRARY_NOT_FOUND"))) {
            discardLibrary(account, libraryId, canPublish)
        }
    }

    private fun ServerException.isMissingIncrementalRoute(): Boolean =
        this is ServerException.Api && httpStatus in setOf(404, 405) && code == null

    internal suspend fun refreshCoalesced(
        transportIdentity: Any,
        libraryId: String,
        block: suspend () -> List<ServerBook>,
    ): List<ServerBook> {
        currentCoroutineContext().ensureActive()
        val key = transportIdentity to libraryId
        val refresh = synchronized(inFlight) {
            val current = inFlight[key]?.takeUnless { it.task.isCompleted } ?: Refresh(
                CoroutineScope(Dispatchers.IO).async(start = CoroutineStart.LAZY) { block() },
            ).also { inFlight[key] = it }
            current.waiters++
            current
        }
        return try {
            refresh.task.await()
        } finally {
            synchronized(inFlight) {
                refresh.waiters--
                if (refresh.waiters == 0) {
                    inFlight.remove(key, refresh)
                    refresh.task.cancel()
                }
            }
        }
    }

    private suspend fun runIncrementalSync(
        account: ServerAccount,
        libraryId: String,
        isPersonal: Boolean,
        canPublish: () -> Boolean,
        fetchChanges: suspend (cursor: String?) -> CatalogSyncPage,
    ): List<ServerBook> {
        val existing = loadSnapshotState(account, libraryId, requireCurrentSchema = true)
        var cursor: String? = existing?.first
        val entries = LinkedHashMap<String, ServerBook>()
        existing?.second?.forEach { entries[entryKey(it)] = it }

        var expectedMode: String? = null
        var resetCount = 0
        var pageCount = 0
        val visitedCursors = mutableSetOf<String>().apply { cursor?.let(::add) }

        while (true) {
            pageCount++
            if (pageCount > MAX_SYNC_PAGES) throw ServerException.InvalidResponse("sync_page_limit")
            val page = fetchChanges(cursor)

            if (page.mode == "reset") {
                if (resetCount > 0 || cursor == null) {
                    throw ServerException.InvalidResponse("invalid_sync_reset")
                }
                resetCount++
                cursor = null
                expectedMode = null
                entries.clear()
                visitedCursors.clear()
                continue
            }

            if (expectedMode == null) {
                if (cursor == null && page.mode != "snapshot") {
                    throw ServerException.InvalidResponse("missing_sync_snapshot")
                }
                expectedMode = page.mode
                if (page.mode == "snapshot") entries.clear()
            } else if (expectedMode != page.mode) {
                throw ServerException.InvalidResponse("mixed_sync_mode")
            }

            applyIncrementalChanges(entries, page.changes, libraryId = libraryId, isPersonal = isPersonal)

            val nextCursor = page.cursor
            if (!page.hasMore) {
                val sorted = sortBooks(entries.values.toList())
                currentCoroutineContext().ensureActive()
                saveSnapshot(account, libraryId, cursor = nextCursor, books = sorted, canPublish)
                return sorted
            }
            if (nextCursor.isNullOrEmpty() || !visitedCursors.add(nextCursor)) {
                throw ServerException.InvalidResponse("cursor_cycle")
            }
            cursor = nextCursor
        }
    }

    private fun loadSnapshotState(
        account: ServerAccount,
        libraryId: String,
        requireCurrentSchema: Boolean = false,
    ): Pair<String?, List<ServerBook>>? =
        synchronized(lock) {
            val file = snapshotFile(account, libraryId)
            if (!file.exists()) return null
            return try {
                val obj = JSONObject(file.readText(Charsets.UTF_8))
                if (requireCurrentSchema && obj.optInt("schema") != SNAPSHOT_SCHEMA) return null
                val cursor = if (obj.isNull("cursor")) null else obj.optString("cursor").takeIf { it.isNotBlank() }
                val arr = obj.optJSONArray("entries") ?: return null
                val books = buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.getJSONObject(i)
                        add(decodeCachedBook(item))
                    }
                }
                cursor to books
            } catch (_: Exception) {
                null
            }
        }

    internal fun saveSnapshot(
        account: ServerAccount,
        libraryId: String,
        cursor: String?,
        books: List<ServerBook>,
        canPublish: () -> Boolean = { true },
    ) = synchronized(lock) {
        if (!canPublish()) return@synchronized
        val target = snapshotFile(account, libraryId)
        val tmp = File(rootDir, "${target.name}.tmp")
        val root = JSONObject().apply {
            put("schema", SNAPSHOT_SCHEMA)
            if (cursor != null) put("cursor", cursor)
            val arr = JSONArray()
            for (book in books) arr.put(encodeCachedBook(book))
            put("entries", arr)
        }
        try {
            rootDir.mkdirs()
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (canPublish()) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }

    private fun snapshotFile(account: ServerAccount, libraryId: String): File {
        val libHash = sha256Hex(libraryId).take(16)
        return File(rootDir, "${account.scopeKey}_$libHash.json")
    }

    private fun sortBooks(books: List<ServerBook>): List<ServerBook> =
        books.sortedWith(
            compareByDescending<ServerBook> { it.pinned }
                .thenByDescending { effectiveLastReadAtMs(it.lastReadAtMs, it.createdAtMs ?: it.updatedAtMs ?: 0L) }
                .thenBy { it.id }
        )

    private fun encodeCachedBook(book: ServerBook): JSONObject = JSONObject().apply {
        put("id", book.id)
        put("title", book.title)
        put("authors", JSONArray(book.authors))
        put("format", book.format)
        put("kind", book.kind)
        if (book.revisionId != null) put("revisionId", book.revisionId)
        if (book.versionId != null) put("versionId", book.versionId)
        if (book.sharedLibraryId != null) put("sharedLibraryId", book.sharedLibraryId)
        if (book.ideaLibraryId != null || book.ideaListingId != null || book.source != null) {
            put(
                "source",
                JSONObject().apply {
                    if (book.ideaLibraryId != null) put("libraryId", book.ideaLibraryId)
                    val listingId = book.ideaListingId ?: book.source
                    if (listingId != null) put("libraryBookVersionId", listingId)
                    if (book.sourceLibraryName != null) put("libraryName", book.sourceLibraryName)
                },
            )
        }
        if (book.sourceUnavailable) put("sourceUnavailable", true)
        if (book.libraryVersionLinkId != null) put("libraryVersionLinkId", book.libraryVersionLinkId)
        if (book.libraryBookId != null) put("libraryBookId", book.libraryBookId)
        if (book.defaultVersionLinkId != null) put("defaultVersionLinkId", book.defaultVersionLinkId)
        if (book.versionName != null) put("versionName", book.versionName)
        if (book.versionStatus != null) put("versionStatus", book.versionStatus)
        if (book.hiddenReason != null) put("hiddenReason", book.hiddenReason)
        if (book.coverUrl != null) put("coverUrl", book.coverUrl)
        if (book.coverKey != null) put("coverKey", book.coverKey)
        if (book.coverVersion != null) put("coverVersion", book.coverVersion)
        if (book.coverPaletteKey != null) put("coverPaletteKey", book.coverPaletteKey)
        if (book.coverPaletteId != null) put("coverPaletteId", book.coverPaletteId)
        put("progressPercent", book.progressPercent)
        if (book.readStatus != null) put("readStatus", book.readStatus)
        if (book.lastReadAtMs != null) put("lastReadAt", book.lastReadAtMs)
        if (book.createdAtMs != null) put("createdAt", book.createdAtMs)
        if (book.updatedAtMs != null) put("updatedAt", book.updatedAtMs)
        put("pinned", book.pinned)
        put("hidden", book.hidden)
        if (book.effectiveHidden != null) put("effectiveHidden", book.effectiveHidden)
        if (book.workEffectiveHidden != null) put("workEffectiveHidden", book.workEffectiveHidden)
        if (book.collected != null) put("collected", book.collected)
        if (book.ownsSource) put("ownsSource", true)
        if (!book.readable) put("readable", false)
        if (book.maintainable) put("maintainable", true)
        if (book.descriptionOverridden) put("descriptionOverride", book.description ?: "")
        if (book.shelfId != null) put("shelfId", book.shelfId)
        if (book.categoryPath.isNotEmpty()) put("categoryPath", JSONArray(book.categoryPath))
        if (book.tags.isNotEmpty()) put("tags", JSONArray(book.tags))
        put("fileSize", book.fileSize)
        if (book.wordCount != null) put("wordCount", book.wordCount)
        if (book.description != null) put("description", book.description)
        if (book.publisher != null) put("publisher", book.publisher)
        val cachedBookmeta = book.rawBookmetaJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (cachedBookmeta != null) {
            put("bookmeta", cachedBookmeta)
        } else if (book.subjects.isNotEmpty()) {
            put("bookmeta", JSONObject().put("subjects", JSONArray(book.subjects)))
        }
        if (book.language != null) put("language", book.language)
        if (book.published != null) put("published", book.published)
        if (book.isbn != null) put("isbn", book.isbn)
        if (book.series != null) put("series", book.series)
        if (book.seriesIndex != null) put("seriesIndex", book.seriesIndex)
    }

    private fun decodeCachedBook(obj: JSONObject): ServerBook =
        BookDockServer.parseServerBook(obj)

    companion object {
        private const val SNAPSHOT_SCHEMA = 1
        private const val MAX_SYNC_PAGES = 2000

        internal fun entryKey(book: ServerBook): String =
            book.libraryVersionLinkId?.takeIf { it.isNotBlank() } ?: book.id

        internal fun applyIncrementalChanges(
            entries: MutableMap<String, ServerBook>,
            changes: List<CatalogSyncChange>,
            libraryId: String,
            isPersonal: Boolean,
        ) {
            for (change in changes) {
                when (change.type) {
                    "upsert" -> {
                        val rawBook = change.book ?: throw ServerException.InvalidResponse("missing_upsert_book")
                        val linkId = rawBook.libraryVersionLinkId?.takeIf { it.isNotBlank() }
                            ?: throw ServerException.InvalidResponse("missing_upsert_link_id")
                        if (rawBook.format in setOf("epub", "txt")) {
                            val resolved = if (isPersonal) {
                                rawBook
                            } else {
                                rawBook.copy(
                                    kind = "shared",
                                    sharedLibraryId = rawBook.sharedLibraryId ?: libraryId,
                                )
                            }
                            entries[linkId] = resolved
                        } else {
                            entries.remove(linkId)
                        }
                    }
                    "remove" -> {
                        val removeId = change.libraryVersionLinkId?.takeIf { it.isNotBlank() }
                            ?: throw ServerException.InvalidResponse("missing_remove_id")
                        entries.remove(removeId)
                    }
                    else -> throw ServerException.InvalidResponse("invalid_sync_change")
                }
            }
        }
    }
}
