package app.bookdock.android.data.server

import java.io.File
import java.nio.file.Files

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Headers
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ReadingSyncFailureKind
import app.bookdock.android.model.sha256Hex
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook

class RemoteReadingSyncTest {

    private fun pendingOp(
        fraction: Double,
        recordedAtMs: Long,
        failureKind: ReadingSyncFailureKind? = null,
        expectedUpdatedAtMs: Long? = null,
    ) = ReadingSyncOperation(
        id = "op-$recordedAtMs",
        revisionId = "rev-1",
        change = ReadingSyncChange.Progress(
            cfi = "epubcfi(/6/4!/4/2)",
            contentCfi = "epubcfi(/6/4!/4/2)",
            fraction = fraction,
            chapter = "Chapter 1",
            chapterHref = "ch1.xhtml",
            expectedUpdatedAtMs = expectedUpdatedAtMs,
        ),
        recordedAtMs = recordedAtMs,
        failureKind = failureKind,
    )

    @Test
    fun `prefers newer pending progress over older snapshot`() {
        val state = ServerBookReadingState(
            bookId = "book-1",
            snapshotProgress = ReadingProgress(fraction = 0.20, updatedAtMs = 1000L),
            operations = listOf(pendingOp(fraction = 0.65, recordedAtMs = 2000L, expectedUpdatedAtMs = 1000L)),
        )

        val local = RemoteReadingStore.computeLocalCatalogProgress(state)!!
        assertEquals(65.0, local.progressPercent, 0.001)
        assertEquals(2000L, local.lastReadAtMs)
    }

    @Test
    fun `ignores permanently rejected ops when computing local catalog progress`() {
        val state = ServerBookReadingState(
            bookId = "book-1",
            snapshotProgress = ReadingProgress(fraction = 0.30, updatedAtMs = 1500L),
            operations = listOf(
                pendingOp(fraction = 0.90, recordedAtMs = 3000L, failureKind = ReadingSyncFailureKind.REVISION_CHANGED),
            ),
        )

        val local = RemoteReadingStore.computeLocalCatalogProgress(state)!!
        assertEquals(30.0, local.progressPercent, 0.001)
        assertEquals(1500L, local.lastReadAtMs)
    }

    @Test
    fun `retains transient-retry ops in local catalog progress`() {
        val state = ServerBookReadingState(
            bookId = "book-1",
            snapshotProgress = ReadingProgress(fraction = 0.15, updatedAtMs = 1000L),
            operations = listOf(
                pendingOp(fraction = 0.48, recordedAtMs = 2500L, failureKind = ReadingSyncFailureKind.TRANSIENT, expectedUpdatedAtMs = 1000L),
            ),
        )

        val local = RemoteReadingStore.computeLocalCatalogProgress(state)!!
        assertEquals(48.0, local.progressPercent, 0.001)
        assertEquals(2500L, local.lastReadAtMs)
    }

    @Test
    fun `catalog projection keeps the confirmed receipt over obsolete pending positions`() {
        val receipt = ReadingProgress(fraction = 0.25, updatedAtMs = 2000L, revisionId = "rev-2")
        val stale = pendingOp(0.9, 3000L, expectedUpdatedAtMs = 1000L)
        val state = ServerBookReadingState(
            bookId = "book-1",
            observedRevision = "rev-2",
            snapshotProgress = receipt,
            operations = listOf(stale, stale.copy(revisionId = "rev-2")),
        )
        val local = RemoteReadingStore.computeLocalCatalogProgress(state)!!
        assertEquals("rev-2", local.revisionId)
        assertEquals(25.0, local.progressPercent, 0.001)
        assertEquals(2000L, local.lastReadAtMs)
    }

    @Test
    fun `returns null when neither snapshot nor pending progress exists`() {
        val state = ServerBookReadingState(bookId = "book-1")
        assertNull(RemoteReadingStore.computeLocalCatalogProgress(state))
    }

    @Test
    fun `treats 401 as unauthorized transient instead of permanent permission revocation`() {
        val unauthorized = ServerException.Api(401, "UNAUTHORIZED", "Session expired")
        assertTrue(unauthorized.isUnauthorized)
        assertFalse(unauthorized.isPermissionOrMissing)
        assertEquals(ReadingSyncFailureKind.TRANSIENT, RemoteReadingStore.classifySyncFailure(unauthorized))

        val mismatchedCode = ServerException.Api(401, "FORBIDDEN", null)
        assertFalse(mismatchedCode.isPermissionOrMissing)
        assertEquals(ReadingSyncFailureKind.TRANSIENT, RemoteReadingStore.classifySyncFailure(mismatchedCode))

        val forbidden = ServerException.Api(403, "FORBIDDEN", "Access denied")
        assertFalse(forbidden.isUnauthorized)
        assertTrue(forbidden.isPermissionOrMissing)
        assertEquals(ReadingSyncFailureKind.PERMISSION, RemoteReadingStore.classifySyncFailure(forbidden))

        val missing = ServerException.Api(404, "BOOK_NOT_FOUND", "Missing")
        assertTrue(missing.isPermissionOrMissing)
        assertEquals(ReadingSyncFailureKind.PERMISSION, RemoteReadingStore.classifySyncFailure(missing))

        val conflict = ServerException.Api(409, "READING_PROGRESS_CONFLICT", "Conflict")
        assertEquals(ReadingSyncFailureKind.PROGRESS_CONFLICT, RemoteReadingStore.classifySyncFailure(conflict))

        val revision = ServerException.Api(409, "READER_REVISION_CHANGED", "Changed")
        assertEquals(ReadingSyncFailureKind.REVISION_CHANGED, RemoteReadingStore.classifySyncFailure(revision))
    }

    @Test
    fun `permits writes at the free space boundary and protects the current book below it`() {
        val root = Files.createTempDirectory("bookdock-cache-test").toFile()
        try {
            val account = ServerAccount("https://bookdock.example", "account")
            val active = File(File(root, account.scopeKey), sha256Hex("active").take(16)).apply { mkdirs() }
            File(active, "a.entry").writeBytes(ByteArray(80))
            var available = 64L * 1024 * 1024 + 30
            val store = RemoteReadingStore(File(root, "reading"), root) { available }
            assertTrue(store.ensureCacheSpace(account, "active", 30))
            available--
            assertFalse(store.ensureCacheSpace(account, "active", 30))
            assertTrue(active.isDirectory)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `rotated cookie supersedes the credentials sent with earlier requests`() {
        val account = ServerAccount("https://bookdock.example", "account")
        val url = BookDockServer.normalizeBaseUrl(account.instanceUrl)
        val cookies = BdTokenCookies(url.host, "original", null, isHttps = true)
        val sent = cookies.current
        cookies.update(url, Headers.headersOf("Set-Cookie", "bd_token=rotated; Path=/; Secure; HttpOnly"))
        assertFalse(cookies.isCurrent(sent))
        assertTrue(cookies.isCurrent(cookies.current))
        assertEquals("rotated", cookies.session(account)?.token)
    }

    @Test
    fun `unauthorized replay stops after one write and resumes the same operation before chaining newer progress`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-outbox-test").toFile()
        try {
            val store = RemoteReadingStore(File(root, "reading"), File(root, "cache"))
            val account = ServerAccount("https://bookdock.example", "account")
            suspend fun enqueue(bookId: String, cfi: String) {
                store.enqueueProgress(account, bookId, "rev-1", cfi, null, null, null, null, null)
            }
            enqueue("book-1", "epubcfi(/2)")
            enqueue("book-2", "epubcfi(/4)")

            val interrupted = mutableListOf<Pair<String, ReadingSyncOperation>>()
            val failure = runCatching {
                store.replayPending(account, { true }, {}, { "rev-1" }, { bookId, op ->
                    interrupted += bookId to op
                    throw ServerException.Api(401, "UNAUTHORIZED", null)
                }, { error("No conflict was reported") })
            }
            assertTrue((failure.exceptionOrNull() as? ServerException)?.isUnauthorized == true)
            val (interruptedBook, interruptedOp) = interrupted.single()

            val retried = mutableListOf<Pair<String, ReadingSyncOperation>>()
            store.replayPending(account, { true }, {}, { "rev-1" }, { bookId, op ->
                retried += bookId to op
                if (op.id == interruptedOp.id) enqueue(bookId, "epubcfi(/6)")
                ReadingProgress(cfi = op.progress!!.cfi, updatedAtMs = 100L + retried.size)
            }, { error("No conflict was reported") })

            assertEquals(3, retried.size)
            val originalIndex = retried.indexOfFirst { it.second.id == interruptedOp.id }
            assertTrue(originalIndex >= 0)
            assertEquals(interruptedBook, retried[originalIndex].first)
            val newerOp = retried[originalIndex + 1].second
            assertEquals("epubcfi(/6)", newerOp.progress!!.cfi)
            assertEquals(101L + originalIndex, newerOp.progress!!.expectedUpdatedAtMs)
            store.replayPending(account, { true }, { error("The outbox should be empty") }, { null },
                { _, _ -> error("The outbox should be empty") }, { null })
        } finally {
            root.deleteRecursively()
        }
        Unit
    }

    @Test
    fun `unauthorized conflict lookup stops the remaining books in the same replay`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-outbox-conflict-test").toFile()
        try {
            val store = RemoteReadingStore(File(root, "reading"), File(root, "cache"))
            val account = ServerAccount("https://bookdock.example", "account")
            for (bookId in listOf("book-1", "book-2")) {
                store.enqueueProgress(account, bookId, "rev-1", "epubcfi(/2)", null, null, null, null, null)
            }
            val writtenBooks = mutableListOf<String>()
            val interrupted = runCatching {
                store.replayPending(account, { true }, {}, { "rev-1" }, { bookId, _ ->
                    writtenBooks += bookId
                    throw ServerException.Api(409, "READING_PROGRESS_CONFLICT", null)
                }, { bookId ->
                    assertEquals(writtenBooks.single(), bookId)
                    throw ServerException.Api(401, "UNAUTHORIZED", null)
                })
            }
            assertTrue((interrupted.exceptionOrNull() as? ServerException)?.isUnauthorized == true)
            assertEquals(1, writtenBooks.size)
            val resumedBooks = mutableListOf<String>()
            store.replayPending(account, { true }, {}, { "rev-1" }, { bookId, op ->
                resumedBooks += bookId
                ReadingProgress(cfi = op.progress!!.cfi, updatedAtMs = 100L)
            }, { error("No conflict was reported after sign-in") })
            assertEquals(setOf("book-1", "book-2") - writtenBooks.single(), resumedBooks.toSet())
        } finally {
            root.deleteRecursively()
        }
        Unit
    }

    @Test
    fun `an operation awaiting a network retry is never sent after the revision changes`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-outbox-revision-test").toFile()
        try {
            val store = RemoteReadingStore(File(root, "reading"), File(root, "cache"))
            val account = ServerAccount("https://bookdock.example", "account")
            store.enqueueProgress(account, "book", "rev-1", "epubcfi(/2)", null, null, null, null, null)
            store.replayPending(account, { true }, {}, { "rev-1" }, { _, _ ->
                throw ServerException.Transport(java.io.IOException("offline"))
            }, { null })
            assertEquals(1, store.getSyncStatus(account).pendingCount)
            store.replayPending(account, { true }, {}, { "rev-2" }, { _, _ ->
                error("A retry must keep its original revision and must not be sent against a new one")
            }, { null })
            assertEquals(0, store.getSyncStatus(account).pendingCount)
            assertEquals(1, store.getSyncStatus(account).rejectedCount)
        } finally {
            root.deleteRecursively()
        }
        Unit
    }

    @Test
    fun `a position conflict reconciles the server position and retains prior permission failures`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-outbox-reconcile-test").toFile()
        try {
            val store = RemoteReadingStore(File(root, "reading"), File(root, "cache"))
            val account = ServerAccount("https://bookdock.example", "account")
            suspend fun enqueue(cfi: String) = store.enqueueProgress(account, "book", "rev-1", cfi, null, null, null, null, null)
            enqueue("epubcfi(/2)")
            store.replayPending(account, { true }, {}, { "rev-1" }, { _, _ ->
                throw ServerException.Api(403, "FORBIDDEN", null)
            }, { null })

            enqueue("epubcfi(/4)")
            val latest = ReadingProgress(cfi = "epubcfi(/6)", fraction = 0.6, percent = 60.0, updatedAtMs = 100L)
            val reconciled = store.replayPending(account, { true }, {}, { "rev-1" }, { _, _ ->
                throw ServerException.Api(409, "READING_PROGRESS_CONFLICT", null)
            }, { latest })
            assertEquals(mapOf("book" to latest), reconciled)
            assertEquals(latest, store.getLocalSnapshotProgress(account, "book"))
            val status = store.getSyncStatus(account)
            assertEquals(0, status.pendingCount)
            assertEquals(1, status.rejectedCount)
        } finally {
            root.deleteRecursively()
        }
        Unit
    }

    @Test
    fun `rejects invalid incremental pages and requires exact remove link identity`() {
        val remove = JSONObject().put("type", "remove").put("libraryVersionLinkId", "link-1")
            .put("bookVersionId", "ver-1")
        val page = JSONObject().put("mode", "delta").put("cursor", "next").put("hasMore", false)
            .put("changes", JSONArray().put(remove))
        val other = ServerBook(id = "ver-1", title = "Shared Book", format = "epub", libraryVersionLinkId = "link-2")
        val entries = mutableMapOf("link-1" to other.copy(libraryVersionLinkId = "link-1"), "link-2" to other)
        CatalogSync.applyIncrementalChanges(entries, BookDockServer.parseCatalogSyncPage(page).changes, "shared", false)
        assertEquals(mapOf("link-2" to other), entries)

        for (field in listOf("cursor", "hasMore", "changes")) {
            val invalid = JSONObject(page.toString()).apply { remove(field) }
            assertThrows(ServerException.InvalidResponse::class.java) { BookDockServer.parseCatalogSyncPage(invalid) }
        }
        for (invalidChange in listOf(JSONObject().put("type", "unknown"), JSONObject().put("type", "remove"), 42)) {
            val invalid = JSONObject(page.toString()).put("changes", JSONArray().put(invalidChange))
            assertThrows(ServerException.InvalidResponse::class.java) { BookDockServer.parseCatalogSyncPage(invalid) }
        }
    }

    @Test
    fun `catalog keeps its last complete snapshot when a delta or legacy fallback fails`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-catalog-test").toFile()
        try {
            val catalog = CatalogSync(root)
            val account = ServerAccount("https://bookdock.example", "account")
            val book = ServerBook(id = "version", title = "Book", format = "epub", libraryVersionLinkId = "link")
            val snapshot = CatalogSyncPage("snapshot", listOf(CatalogSyncChange("upsert", book, "link")), "saved", false)
            catalog.refreshCatalog(account, "library", true, { true }, { snapshot }, { error("Unexpected fallback") })

            val delta = CatalogSyncPage("delta", listOf(CatalogSyncChange("remove", null, "link")), "more", true)
            val incomplete = runCatching {
                catalog.refreshCatalog(account, "library", true, { true }, { cursor ->
                    when (cursor) {
                        "saved" -> delta
                        "more" -> throw ServerException.InvalidResponse("broken_page")
                        else -> error("Unexpected cursor: $cursor")
                    }
                }, { error("Unexpected fallback") })
            }
            assertTrue(incomplete.exceptionOrNull() is ServerException.InvalidResponse)
            assertEquals(listOf(book.id), catalog.loadCachedBooks(account, "library")?.map { it.id })

            val failedFallback = runCatching {
                catalog.refreshCatalog(account, "library", false, { true }, {
                    throw ServerException.Api(404, null, null)
                }, { page ->
                    if (page == 1) listOf(book.copy(id = "other")) to true
                    else throw ServerException.Transport(java.io.IOException("offline"))
                })
            }
            assertTrue(failedFallback.exceptionOrNull() is ServerException.Transport)
            assertEquals(listOf(book.id), catalog.loadCachedBooks(account, "library")?.map { it.id })

            val lastPage = 41
            val recovered = catalog.refreshCatalog(account, "library", false, { true }, {
                throw ServerException.Api(404, null, null)
            }, { page -> listOf(book.copy(id = "version-$page")) to (page < lastPage) })
            assertEquals(lastPage, recovered.size)
            assertEquals(recovered.map { it.id }, catalog.loadCachedBooks(account, "library")?.map { it.id })

            val oldConnectionFailure = runCatching {
                catalog.refreshCatalog(account, "library", false, { false }, {
                    throw ServerException.Api(404, "LIBRARY_NOT_FOUND", null)
                }, { error("A missing library cannot use the legacy fallback") })
            }
            assertEquals("LIBRARY_NOT_FOUND", (oldConnectionFailure.exceptionOrNull() as? ServerException.Api)?.code)
            assertEquals(recovered.map { it.id }, catalog.loadCachedBooks(account, "library")?.map { it.id })

            val missingLibrary = runCatching {
                catalog.refreshCatalog(account, "library", false, { true }, {
                    throw ServerException.Api(404, "LIBRARY_NOT_FOUND", null)
                }, { error("A missing library cannot use the legacy fallback") })
            }
            assertEquals("LIBRARY_NOT_FOUND", (missingLibrary.exceptionOrNull() as? ServerException.Api)?.code)
            assertNull(catalog.loadCachedBooks(account, "library"))
        } finally {
            root.deleteRecursively()
        }
        Unit
    }

    @Test
    fun `catalog joins an in-flight refresh only for the same transport and library`() = runBlocking {
        val catalog = CatalogSync(File("unused"))
        val connection = Any()
        val book = ServerBook(id = "version", title = "Book", format = "epub")
        withTimeout(5_000) {
            val firstStarted = CompletableDeferred<Unit>()
            val finishFirst = CompletableDeferred<Unit>()
            val first = async {
                catalog.refreshCoalesced(connection, "library") {
                    firstStarted.complete(Unit)
                    finishFirst.await()
                    listOf(book)
                }
            }
            firstStarted.await()
            val second = async(start = CoroutineStart.UNDISPATCHED) {
                catalog.refreshCoalesced(connection, "library") { error("Duplicate request") }
            }
            assertEquals(emptyList<ServerBook>(), catalog.refreshCoalesced(Any(), "library") { emptyList() })
            first.cancelAndJoin()
            finishFirst.complete(Unit)
            assertEquals(listOf(book), second.await())

            val transportStarted = CompletableDeferred<Unit>()
            val transportStopped = CompletableDeferred<Unit>()
            val onlyWaiter = async {
                catalog.refreshCoalesced(connection, "library") {
                    try {
                        transportStarted.complete(Unit)
                        awaitCancellation()
                    } finally {
                        transportStopped.complete(Unit)
                    }
                }
            }
            transportStarted.await()
            onlyWaiter.cancelAndJoin()
            transportStopped.await()
            assertEquals(emptyList<ServerBook>(), catalog.refreshCoalesced(connection, "library") { emptyList() })
        }
    }

    @Test
    fun `low space skips the write and evicts only the oldest sibling in the same account`() {
        val root = Files.createTempDirectory("bookdock-cache-test").toFile()
        try {
            val account = ServerAccount("https://bookdock.example", "account")
            val scopeDir = File(root, account.scopeKey).apply { mkdirs() }
            val other = File(root, "other-account/older").apply { mkdirs() }
            other.setLastModified(100L)
            val oldest = File(scopeDir, "book-old").apply { mkdirs() }
            File(oldest, "a.entry").writeBytes(ByteArray(60))
            oldest.setLastModified(1_000L)

            val middle = File(scopeDir, "book-mid").apply { mkdirs() }
            File(middle, "b.entry").writeBytes(ByteArray(60))
            middle.setLastModified(2_000L)

            val active = File(scopeDir, sha256Hex("active").take(16)).apply { mkdirs() }
            File(active, "c.entry").writeBytes(ByteArray(60))
            active.setLastModified(500L) // Even if older, active book must never be evicted.

            var available = Long.MAX_VALUE
            val store = RemoteReadingStore(File(root, "reading"), root) { available }
            assertTrue(store.ensureCacheSpace(account, "active", 50))
            assertTrue(oldest.exists())
            available = 0
            assertFalse(store.ensureCacheSpace(account, "active", 50))
            assertTrue(other.exists())
            assertFalse(oldest.exists())
            assertTrue(middle.exists())
            assertTrue(active.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `catalog incremental changes key by link id, tag shared books, and reject malformed payloads`() {
        val entries = LinkedHashMap<String, ServerBook>()
        val book = ServerBook(
            id = "ver-1",
            title = "Shared Book",
            format = "epub",
            libraryVersionLinkId = "link-1",
        )
        CatalogSync.applyIncrementalChanges(
            entries = entries,
            changes = listOf(CatalogSyncChange(type = "upsert", book = book, libraryVersionLinkId = "link-1")),
            libraryId = "lib-shared",
            isPersonal = false,
        )
        assertEquals(1, entries.size)
        val stored = entries["link-1"]!!
        assertEquals("shared", stored.kind)
        assertEquals("lib-shared", stored.sharedLibraryId)

        CatalogSync.applyIncrementalChanges(
            entries = entries,
            changes = listOf(CatalogSyncChange(type = "remove", book = null, libraryVersionLinkId = "link-1")),
            libraryId = "lib-shared",
            isPersonal = false,
        )
        assertTrue(entries.isEmpty())

        assertThrows(ServerException.InvalidResponse::class.java) {
            CatalogSync.applyIncrementalChanges(
                entries = entries,
                changes = listOf(CatalogSyncChange(type = "upsert", book = null, libraryVersionLinkId = "link-2")),
                libraryId = "lib-shared",
                isPersonal = true,
            )
        }
        assertThrows(ServerException.InvalidResponse::class.java) {
            CatalogSync.applyIncrementalChanges(
                entries = entries,
                changes = listOf(CatalogSyncChange(type = "remove", book = null, libraryVersionLinkId = null)),
                libraryId = "lib-shared",
                isPersonal = true,
            )
        }
    }
}
