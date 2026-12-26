package app.bookdock.android.data.server

import android.content.Context
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.sha256Hex
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    private val inFlight = mutableMapOf<Pair<Any, String>, Deferred<List<ServerBook>>>()

    fun loadCachedBooks(account: ServerAccount, libraryId: String): List<ServerBook>? =
        loadSnapshotState(account, libraryId)?.second

    fun discardLibrary(account: ServerAccount, libraryId: String) = synchronized(lock) {
        snapshotFile(account, libraryId).delete()
    }

    fun discardAccount(account: ServerAccount) = synchronized(lock) {
        val prefix = "${account.scopeKey}_"
        rootDir.listFiles()?.forEach { file ->
            if (file.name.startsWith(prefix)) file.delete()
        }
    }

    suspend fun refreshPersonalLibrary(
        server: BookDockServer,
        account: ServerAccount,
        libraryId: String,
        canPublish: () -> Boolean,
    ): List<ServerBook> = refreshCoalesced(server, libraryId) {
        refreshCatalog(
            account, libraryId, isPersonal = true, canPublish,
            fetchChanges = { cursor -> server.catalogChanges(libraryId, cursor) },
            listPage = { page -> server.listPersonalBooks(page, pageSize = 50) },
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
            listPage = { page -> server.listSharedLibraryBooks(libraryId, page, pageSize = 50) },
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
            if (!e.isMissingIncrementalRoute()) {
                handleCatalogError(e, account, libraryId)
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
            saveSnapshot(account, libraryId, cursor = null, books = sorted, canPublish)
            return sorted
        } catch (e: ServerException) {
            handleCatalogError(e, account, libraryId)
            throw e
        }
    }

    private fun handleCatalogError(e: ServerException, account: ServerAccount, libraryId: String) {
        if (!e.isUnauthorized && (e.isPermissionOrMissing || (e is ServerException.Api && e.code == "LIBRARY_NOT_FOUND"))) {
            discardLibrary(account, libraryId)
        }
    }

    private fun ServerException.isMissingIncrementalRoute(): Boolean =
        this is ServerException.Api && httpStatus in setOf(404, 405) && code == null

    internal suspend fun refreshCoalesced(
        transportIdentity: Any,
        libraryId: String,
        block: suspend () -> List<ServerBook>,
    ): List<ServerBook> = coroutineScope {
        val key = transportIdentity to libraryId
        val deferred = synchronized(inFlight) {
            inFlight[key]?.takeUnless { it.isCompleted } ?: async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                block()
            }.also { task ->
                inFlight[key] = task
                task.invokeOnCompletion {
                    synchronized(inFlight) { inFlight.remove(key, task) }
                }
            }
        }
        deferred.await()
    }

    private suspend fun runIncrementalSync(
        account: ServerAccount,
        libraryId: String,
        isPersonal: Boolean,
        canPublish: () -> Boolean,
        fetchChanges: suspend (cursor: String?) -> CatalogSyncPage,
    ): List<ServerBook> {
        val existing = loadSnapshotState(account, libraryId)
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
                saveSnapshot(account, libraryId, cursor = nextCursor, books = sorted, canPublish)
                return sorted
            }
            if (nextCursor.isNullOrEmpty() || !visitedCursors.add(nextCursor)) {
                throw ServerException.InvalidResponse("cursor_cycle")
            }
            cursor = nextCursor
        }
    }

    private fun loadSnapshotState(account: ServerAccount, libraryId: String): Pair<String?, List<ServerBook>>? =
        synchronized(lock) {
            val file = snapshotFile(account, libraryId)
            if (!file.exists()) return null
            return try {
                val obj = JSONObject(file.readText(Charsets.UTF_8))
                val cursor = obj.optString("cursor").takeIf { it.isNotBlank() }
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

    private fun saveSnapshot(
        account: ServerAccount,
        libraryId: String,
        cursor: String?,
        books: List<ServerBook>,
        canPublish: () -> Boolean,
    ) = synchronized(lock) {
        if (!canPublish()) return@synchronized
        val target = snapshotFile(account, libraryId)
        val tmp = File(rootDir, "${target.name}.tmp")
        val root = JSONObject().apply {
            if (cursor != null) put("cursor", cursor)
            val arr = JSONArray()
            for (book in books) arr.put(encodeCachedBook(book))
            put("entries", arr)
        }
        try {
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
                .thenByDescending { it.lastReadAtMs ?: it.updatedAtMs ?: 0L }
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
        if (book.libraryVersionLinkId != null) put("libraryVersionLinkId", book.libraryVersionLinkId)
        if (book.coverUrl != null) put("coverUrl", book.coverUrl)
        if (book.coverPaletteKey != null) put("coverPaletteKey", book.coverPaletteKey)
        if (book.coverPaletteId != null) put("coverPaletteId", book.coverPaletteId)
        put("progressPercent", book.progressPercent)
        if (book.readStatus != null) put("readStatus", book.readStatus)
        if (book.lastReadAtMs != null) put("lastReadAt", book.lastReadAtMs)
        if (book.createdAtMs != null) put("createdAt", book.createdAtMs)
        if (book.updatedAtMs != null) put("updatedAt", book.updatedAtMs)
        put("pinned", book.pinned)
        put("hidden", book.hidden)
        put("fileSize", book.fileSize)
        if (book.wordCount != null) put("wordCount", book.wordCount)
        if (book.description != null) put("description", book.description)
        if (book.publisher != null) put("publisher", book.publisher)
        if (book.language != null) put("language", book.language)
        if (book.published != null) put("published", book.published)
        if (book.isbn != null) put("isbn", book.isbn)
        if (book.series != null) put("series", book.series)
        if (book.seriesIndex != null) put("seriesIndex", book.seriesIndex)
    }

    private fun decodeCachedBook(obj: JSONObject): ServerBook =
        BookDockServer.parseServerBook(obj)

    companion object {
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
