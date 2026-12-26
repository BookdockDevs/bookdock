package app.bookdock.android.data.server

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerSession

class ReadingRecoveryTest {
    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `reconnect retries after an early failure without another network event and stops on success`() = runTest {
        val attempts = mutableListOf<Long>()
        retryReadingReconnect {
            attempts += currentTime
            attempts.size == 1
        }
        assertEquals(listOf(600L, 2_100L), attempts)
        var exhaustedAttempts = 0
        retryReadingReconnect {
            exhaustedAttempts++
            true
        }
        assertEquals(3, exhaustedAttempts)
    }

    @Test
    fun `temporary publication survives entry-cache eviction and is removed when released or failed`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-temporary-reading").toFile()
        try {
            val cache = File(root, "cache")
            val bookCache = File(cache, "scope/book").apply { mkdirs() }
            File(bookCache, "entry").writeText("evictable")
            val temporaryDirectory = File(root, "temporary").apply { mkdirs() }
            val abandoned = File(temporaryDirectory, "publication-orphan.epub").apply { writeText("orphan") }
            val temporary = TemporaryReadingFiles(temporaryDirectory)
            assertFalse(abandoned.exists())
            val publication = temporary.download { it.writeText("publication") }
            val interrupted = runCatching {
                temporary.download {
                    it.writeText("partial")
                    throw ServerException.InvalidResponse("interrupted")
                }
            }
            assertTrue(interrupted.exceptionOrNull() is ServerException.InvalidResponse)
            assertEquals(listOf(publication), temporaryDirectory.listFiles()?.toList())
            assertTrue(RemoteReadingStore.evictCacheIfNeeded(cache, 1, 1, File(cache, "scope/other"), { 1_000 }, 0))
            assertFalse(bookCache.exists())
            assertEquals("publication", publication.readText())
            temporary.release(publication)
            assertFalse(publication.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `legacy reader opens a separate temporary EPUB and rejects non-EPUB responses`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-legacy-reader").toFile()
        val session = ServerSession(ServerAccount("https://bookdock.example", "account"), "original")
        var mediaType = "application/epub+zip"
        try {
            val cache = File(root, "cache")
            val store = RemoteReadingStore(File(root, "reading"), cache)
            val server = BookDockServer(
                BookDockServer.normalizeBaseUrl(session.account.instanceUrl),
                saveSession = {}, replaceSession = { _, _ -> }, initialSession = session,
            ) {
                addInterceptor { chain ->
                    when (chain.request().url.encodedPath) {
                        "/api/v1/books/book" -> chain.reply(200, """{"data":{"id":"book","revisionId":"rev"}}""")
                        "/api/v1/books/book/file" -> chain.reply(200, "fixture bytes", mediaType = mediaType)
                        "/api/v1/progress/book" -> chain.reply(200, """{"data":null}""")
                        "/api/v1/books/book/reader/open", "/api/v1/books/book/reader/manifest" -> chain.reply(404, "")
                        else -> error("Unexpected route")
                    }
                }
            }
            val book = server.bookDetail("book")
            val opened = store.open(server, session.account, book) as OpenedServerPublication.LocalFile
            assertTrue(opened.temporary)
            store.removeDownload(session.account, "book")
            assertEquals("fixture bytes", opened.file.readText())
            store.releaseTemporaryPublication(opened.file)
            assertFalse(opened.file.exists())

            mediaType = "text/html"
            val invalid = runCatching { store.open(server, session.account, book) }
            assertEquals("invalid_publication_type", invalid.exceptionOrNull()?.message)
            assertEquals(0, opened.file.parentFile?.listFiles()?.size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `a late unauthorized response cannot invalidate a rotated session`() = runBlocking {
        val session = ServerSession(ServerAccount("https://bookdock.example", "account"), "original")
        var stored: ServerSession? = session
        var invalidations = 0
        val firstSent = CountDownLatch(1)
        val finishFirst = CountDownLatch(1)
        val calls = AtomicInteger()
        val profile = """{"data":{"id":"account"}}"""
        val server = BookDockServer(
            BookDockServer.normalizeBaseUrl(session.account.instanceUrl),
            saveSession = { stored = it },
            replaceSession = { previous, replacement -> if (stored == previous) stored = replacement },
            initialSession = session,
            onUnauthorized = { _, _ -> invalidations++ },
        ) {
            addInterceptor { chain ->
                val cookie = chain.request().header("Cookie")
                when (calls.incrementAndGet()) {
                    1 -> {
                        assertEquals("bd_token=original", cookie)
                        firstSent.countDown()
                        assertTrue(finishFirst.await(5, TimeUnit.SECONDS))
                        chain.reply(401, """{"error":{"code":"UNAUTHORIZED"}}""")
                    }
                    2 -> chain.reply(200, profile, "bd_token=rotated; Path=/; Secure; HttpOnly")
                    else -> {
                        assertEquals("bd_token=rotated", cookie)
                        chain.reply(401, """{"error":{"code":"UNAUTHORIZED"}}""")
                    }
                }
            }
        }
        val stale = async { runCatching { server.me() } }
        try {
            assertTrue(withContext(Dispatchers.IO) { firstSent.await(5, TimeUnit.SECONDS) })
            assertEquals("account", server.me().id)
        } finally {
            finishFirst.countDown()
        }
        assertTrue((stale.await().exceptionOrNull() as? ServerException)?.isUnauthorized == true)
        assertEquals("rotated", stored?.token)
        assertEquals(0, invalidations)
        assertTrue((runCatching { server.me() }.exceptionOrNull() as? ServerException)?.isUnauthorized == true)
        assertNull(stored)
        assertEquals(1, invalidations)
        runCatching { server.me() }
        assertEquals(3, calls.get())
    }

    @Test
    fun `revalidating a downloaded book preserves offline data on 401 and clears its copy on 403 or 404`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-offline-access").toFile()
        val session = ServerSession(ServerAccount("https://bookdock.example", "account"), "original")
        try {
            for ((status, code) in listOf(401 to "UNAUTHORIZED", 403 to "FORBIDDEN", 404 to "BOOK_NOT_FOUND")) {
                val store = RemoteReadingStore(File(root, "reading-$status"), File(root, "cache-$status"))
                var invalidations = 0
                val server = BookDockServer(
                    BookDockServer.normalizeBaseUrl(session.account.instanceUrl),
                    saveSession = {}, replaceSession = { _, _ -> }, initialSession = session,
                    onUnauthorized = { _, _ -> invalidations++ },
                ) {
                    addInterceptor { chain ->
                        when (chain.request().url.encodedPath) {
                            "/api/v1/books/book" -> chain.reply(200, """{"data":{"id":"book","revisionId":"rev"}}""")
                            "/api/v1/books/book/file" -> chain.reply(200, "downloaded bytes", mediaType = "application/epub+zip")
                            "/api/v1/progress/book" -> chain.reply(200, """{"data":null}""")
                            "/api/v1/books/book/reader/open" -> chain.reply(status, """{"error":{"code":"$code"}}""")
                            else -> error("Unexpected route")
                        }
                    }
                }
                val book = server.bookDetail("book")
                store.downloadFullBook(server, session.account, book)
                assertTrue(store.isDownloaded(session.account, "book"))
                store.enqueueProgress(session.account, "book", "rev", "epubcfi(/2)", null, null, null, null, null)
                val denial = runCatching { store.revalidateOpenBook(server, session.account, "book", "rev") }
                assertEquals(status, (denial.exceptionOrNull() as? ServerException.Api)?.httpStatus)
                assertEquals(status == 401, store.isDownloaded(session.account, "book"))
                assertEquals(if (status == 401) 1 else 0, invalidations)
                assertEquals(1, store.getSyncStatus(session.account).pendingCount)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun Interceptor.Chain.reply(
        status: Int,
        body: String,
        cookie: String? = null,
        mediaType: String? = null,
    ): Response = Response.Builder()
        .request(request())
        .protocol(Protocol.HTTP_1_1)
        .code(status)
        .message("Fixture")
        .body(body.toResponseBody())
        .apply {
            if (cookie != null) header("Set-Cookie", cookie)
            if (mediaType != null) header("Content-Type", mediaType)
        }
        .build()
}
