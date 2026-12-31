package app.bookdock.android.data.server

import android.content.SharedPreferences
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

import app.bookdock.android.data.device.OpeningReplacementRules
import app.bookdock.android.data.device.ReadingReplacementStore
import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerSession
import app.bookdock.android.ui.OpenReaderRevalidation

class ReadingRecoveryTest {
    @Test
    fun `automatic claim and release bind the original account device and activity`() = runBlocking {
        val account = ServerAccount("https://bookdock.example", "account")
        val fixture: OkHttpClient.Builder.() -> Unit = {
            addInterceptor { chain ->
                val request = chain.request()
                assertEquals("POST", request.method)
                val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                assertEquals(account.userId, body.getString("expectedUserId"))
                assertEquals("android", body.getString("deviceId"))
                assertEquals(1234L, body.getLong("activityAt"))
                when (request.url.encodedPath) {
                    "/api/v1/reading-records/claim" -> {
                        assertEquals("auto", body.getString("mode"))
                        assertFalse(body.getBoolean("explicit"))
                        chain.reply(200, """{"data":{"granted":false}}""")
                    }
                    "/api/v1/reading-records/release" -> chain.reply(200, """{"data":{"ok":true}}""")
                    else -> error("Unexpected timer request")
                }
            }
        }
        val server = BookDockServer(BookDockServer.normalizeBaseUrl(account.instanceUrl), {}, { _, _ -> },
            ServerSession(account, "fixture-token"), configureHttpClient = fixture)
        assertFalse(server.claimReadingTimer(account.userId, "android", 1234L))
        server.releaseReadingTimer(account.userId, "android", 1234L)
    }

    @Test
    fun `shared visibility saves return a server undo receipt and keep legacy patch support`() = runBlocking {
        val account = ServerAccount("https://bookdock.example", "account")
        val save = "/api/v1/libraries/library/books/work/save"
        var oldServer = false
        val requests = mutableListOf<String>()
        val fixture: OkHttpClient.Builder.() -> Unit = {
            addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                requests += "${request.method} $path"
                when {
                    path == save && oldServer -> chain.reply(404, "Not Found")
                    path == save -> {
                        val payload = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                        if (payload.has("work")) {
                            assertTrue(payload.getJSONObject("work").getBoolean("hidden"))
                        } else {
                            val version = payload.getJSONArray("versions").getJSONObject(0)
                            assertEquals("link", version.getString("id"))
                            assertEquals("unlisted", version.getJSONObject("patch").getString("status"))
                        }
                        chain.reply(200, """{"data":{"id":"work","versions":[]},"undo":{"token":"fixture-receipt"}}""")
                    }
                    else -> chain.reply(200, """{"data":null}""")
                }
            }
        }
        val server = BookDockServer(BookDockServer.normalizeBaseUrl(account.instanceUrl), {}, { _, _ -> },
            ServerSession(account, "fixture-token"), configureHttpClient = fixture)
        val receipt = server.setSharedWorkHidden("library", "work", true)
        assertEquals("fixture-receipt", receipt)
        assertEquals(receipt, server.setSharedVersionListed("library", "work", "link", listed = false))
        server.undoSharedVisibility(requireNotNull(receipt))
        oldServer = true
        assertNull(server.setSharedVersionListed("library", "work", "link", listed = false))
        assertEquals(listOf("POST $save", "POST $save", "POST /api/v1/undo/fixture-receipt", "POST $save",
            "PATCH /api/v1/libraries/library/books/work/versions/link"), requests)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `reconnect cancellation preserves revalidation only while another caller needs it`() = runTest {
        val response = CompletableDeferred<Boolean>()
        val request = async { response.await() }
        val revalidation = OpenReaderRevalidation(request)
        val reconnect = async { revalidation.await() }
        val openingReader = async { revalidation.await() }
        runCurrent()

        reconnect.cancelAndJoin()
        assertTrue(request.isActive)

        openingReader.cancelAndJoin()
        assertTrue(request.isCancelled)
    }

    @Test
    fun `stored session survives a transient key read error and confirmed corruption is removed`() {
        var stored: String? = null
        val editor = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "putString" -> proxy.also { stored = args[1] as String }
                "remove" -> proxy.also { stored = null }
                "apply" -> null
                else -> error(method.name)
            }
        } as SharedPreferences.Editor
        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, _ ->
            when (method.name) {
                "getString" -> stored
                "edit" -> editor
                else -> error(method.name)
            }
        } as SharedPreferences
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        var available = true
        val store = SessionStore(prefs) { if (available) key else throw IOException("Keystore unavailable") }
        val session = ServerSession(ServerAccount("https://bookdock.example", "account"), "fixture-token")

        assertNull(store.load())
        store.save(session)
        val saved = stored
        available = false
        assertFalse(assertThrows(IOException::class.java) { store.load() } is SessionCorruptException)
        assertEquals(saved, stored)
        available = true
        assertEquals(session, store.load())

        stored = "invalid!"
        assertThrows(SessionCorruptException::class.java) { store.load() }
        assertNull(store.load())
    }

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
            val account = ServerAccount("https://bookdock.example", "account")
            val bookCache = File(cache, "${account.scopeKey}/book").apply { mkdirs() }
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
            val store = RemoteReadingStore(File(root, "reading"), cache) { 0L }
            assertFalse(store.ensureCacheSpace(account, "other", 1))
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
    fun `opening consumes a matching warm result once and seeds structured startup markup`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-warmed-reader").toFile()
        val account = ServerAccount("https://bookdock.example", "account")
        val calls = AtomicInteger()
        val server = BookDockServer(
            BookDockServer.normalizeBaseUrl(account.instanceUrl),
            saveSession = {}, replaceSession = { _, _ -> }, initialSession = ServerSession(account, "token"),
        ) {
            addInterceptor { chain ->
                assertEquals("/api/v1/books/book/reader/open", chain.request().url.encodedPath)
                calls.incrementAndGet()
                chain.reply(200, """{"data":{"book":{"id":"book","revisionId":"rev"},"publication":{
                    "mode":"manifest","manifest":{"bookId":"book","revisionId":"rev","entries":[{"path":"chapter.xhtml"}]},
                    "initialEntry":{"path":"chapter.xhtml","data":{"text":"<p>Resume</p>","resources":[]}}
                }}}""")
            }
        }
        try {
            val store = RemoteReadingStore(File(root, "reading"), File(root, "cache")) { Long.MAX_VALUE }
            val book = app.bookdock.android.model.ServerBook("book", "Book", format = "epub", revisionId = "rev")
            store.prefetchOpening(server, account, book)
            assertTrue(store.open(server, account, book) is OpenedServerPublication.ManifestStream)
            val seeded = store.readManifestEntry(server, account, "book", "rev", "chapter.xhtml")
            assertEquals("application/json", seeded.mime)
            val markup = org.json.JSONObject(seeded.bytes.decodeToString()).getJSONObject("data")
            assertEquals("<p>Resume</p>", markup.getString("text"))
            assertEquals(1, calls.get())

            server.readerOpen("book", expectedRevision = "rev")
            assertEquals(2, calls.get())

            server.prefetchReaderOpen("book", "old-cache", "rev")
            server.readerOpen("book", cachedRevisionId = "new-cache", expectedRevision = "rev")
            assertEquals(4, calls.get())

            server.prefetchReaderOpen("book", null, "rev")
            server.invalidateWarmedOpening("book")
            server.readerOpen("book", expectedRevision = "rev")
            assertEquals(6, calls.get())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `opening after a progress write does not join an older in flight prefetch`() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val account = ServerAccount("https://bookdock.example", "account")
        val server = BookDockServer(
            BookDockServer.normalizeBaseUrl(account.instanceUrl),
            saveSession = {}, replaceSession = { _, _ -> }, initialSession = ServerSession(account, "token"),
        ) {
            addInterceptor { chain ->
                if (chain.request().method == "PUT") {
                    chain.reply(200, """{"data":{"cfi":"new"}}""")
                } else {
                    val position = if (calls.incrementAndGet() == 1) {
                        started.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                        "old"
                    } else "new"
                    chain.reply(200, """{"data":{"book":{"id":"book","revisionId":"rev"},
                        "progress":{"cfi":"$position"},"publication":{"mode":"file"}}}""")
                }
            }
        }
        val prefetch = async(Dispatchers.IO) { server.prefetchReaderOpen("book", null, "rev") }
        try {
            assertTrue(withContext(Dispatchers.IO) { started.await(5, TimeUnit.SECONDS) })
            server.putProgress("book", "rev", "new", null, null, null, null, "request")
            assertEquals("new", server.readerOpen("book", expectedRevision = "rev")?.progress?.cfi)
            assertEquals(2, calls.get())
        } finally {
            release.countDown()
            prefetch.await()
        }
    }

    @Test
    fun `clearing a cache prevents an old entry from refilling the recreated revision`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-cache-generation").toFile()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val account = ServerAccount("https://bookdock.example", "account")
        val book = app.bookdock.android.model.ServerBook("book", "Book", format = "epub", revisionId = "rev")
        val store = RemoteReadingStore(File(root, "reading"), File(root, "cache")) { Long.MAX_VALUE }
        val server = BookDockServer(
            BookDockServer.normalizeBaseUrl(account.instanceUrl),
            saveSession = {}, replaceSession = { _, _ -> }, initialSession = ServerSession(account, "token"),
        ) {
            addInterceptor { chain ->
                if (chain.request().url.encodedPath.endsWith("/entry")) {
                    val body = if (calls.incrementAndGet() == 1) {
                        started.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                        "old"
                    } else "new"
                    chain.reply(200, body)
                } else {
                    chain.reply(200, """{"data":{"book":{"id":"book","revisionId":"rev"},"publication":{
                        "mode":"manifest","manifest":{"bookId":"book","revisionId":"rev","entries":[{"path":"chapter.xhtml"}]}
                    }}}""")
                }
            }
        }
        try {
            store.open(server, account, book)
            val old = async(Dispatchers.IO) { store.readManifestEntry(server, account, "book", "rev", "chapter.xhtml") }
            try {
                assertTrue(withContext(Dispatchers.IO) { started.await(5, TimeUnit.SECONDS) })
                store.removeDownload(account, "book")
                store.open(server, account, book)
            } finally {
                release.countDown()
            }
            old.await()
            assertEquals("new", store.readManifestEntry(server, account, "book", "rev", "chapter.xhtml").bytes.decodeToString())
            assertEquals(2, calls.get())
        } finally {
            release.countDown()
            root.deleteRecursively()
        }
    }

    @Test
    fun `closing the final reader consumer cancels its actual OkHttp call`() = runBlocking {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val account = ServerAccount("https://bookdock.example", "account")
        val server = BookDockServer(
            BookDockServer.normalizeBaseUrl(account.instanceUrl),
            saveSession = {}, replaceSession = { _, _ -> }, initialSession = ServerSession(account, "token"),
        ) {
            eventListener(object : okhttp3.EventListener() {
                override fun canceled(call: okhttp3.Call) { cancelled.countDown() }
            })
            addInterceptor {
                started.countDown()
                check(cancelled.await(5, TimeUnit.SECONDS))
                throw java.io.IOException("Cancelled fixture")
            }
        }
        val consumer = async(Dispatchers.IO) { server.readerEntry("book", "rev", "chapter.xhtml") }
        try {
            assertTrue(withContext(Dispatchers.IO) { started.await(5, TimeUnit.SECONDS) })
            consumer.cancel()
            assertTrue(withContext(Dispatchers.IO) { cancelled.await(5, TimeUnit.SECONDS) })
        } finally {
            consumer.cancel()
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
    fun downloadRequiresTheSameBookAndRevisionBeforeAndAfterReading() = runBlocking {
        val root = Files.createTempDirectory("download-revision").toFile()
        val session = ServerSession(ServerAccount("https://bookdock.example", "account"), "token")
        val valid = """{"data":{"id":"book","revisionId":"rev"}}"""
        var details = listOf(valid).iterator()
        val server = BookDockServer(BookDockServer.normalizeBaseUrl(session.account.instanceUrl), {}, { _, _ -> }, session) {
            addInterceptor { chain ->
                when (chain.request().url.encodedPath) {
                    "/api/v1/books/book" -> chain.reply(200, details.next())
                    "/api/v1/books/book/file" -> chain.reply(200, "book", mediaType = "application/epub+zip")
                    "/api/v1/progress/book" -> chain.reply(200, """{"data":null}""")
                    "/api/v1/annotations/book/book" -> chain.reply(200, """{"data":[]}""")
                    else -> error("Unexpected request")
                }
            }
        }
        try {
            val store = RemoteReadingStore(File(root, "reading"), File(root, "cache"))
            val book = server.bookDetail("book")
            val missing = """{"data":{"id":"book"}}"""
            val other = """{"data":{"id":"other","revisionId":"rev"}}"""
            for (responses in listOf(listOf(missing), listOf(valid, missing), listOf(valid, other))) {
                details = responses.iterator()
                val failure = runCatching { store.downloadFullBook(server, session.account, book) }.exceptionOrNull()
                assertTrue(failure is ServerException.InvalidResponse || (failure as? ServerException.Api)?.httpStatus == 409)
                assertFalse(store.isDownloaded(session.account, "book"))
                assertFalse(root.walk().any { it.extension in setOf("part", "epub") })
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `revalidating a downloaded book preserves offline data on 401 and clears its copy on 403 or 404`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-offline-access").toFile()
        val session = ServerSession(ServerAccount("https://bookdock.example", "account"), "original")
        try {
            for ((status, code) in listOf(401 to "UNAUTHORIZED", 403 to "FORBIDDEN", 404 to "BOOK_NOT_FOUND")) {
                val store = RemoteReadingStore(File(root, "reading-$status"), File(root, "cache-$status"))
                var invalidations = 0
                var invalidMarks = false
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
                            "/api/v1/annotations/book/book" -> chain.reply(
                                200,
                                if (invalidMarks) """{"data":[{}]}"""
                                else """{"data":[{"id":"existing-note","type":"note","note":"Saved on another device","revisionId":"rev"}]}""",
                            )
                            "/api/v1/books/book/reader/open" -> chain.reply(status, """{"error":{"code":"$code"}}""")
                            else -> error("Unexpected route")
                        }
                    }
                }
                val book = server.bookDetail("book")
                store.downloadFullBook(server, session.account, book)
                assertTrue(store.isDownloaded(session.account, "book"))
                val offlineNotes = store.annotationSnapshot(session.account, "book", "rev")
                assertTrue(offlineNotes.confirmed)
                assertEquals(listOf("existing-note"), offlineNotes.marks.map { it.id })
                invalidMarks = true
                val badResponse = runCatching { store.refreshMarks(server, session.account, "book") }
                assertTrue(badResponse.exceptionOrNull() is ServerException.InvalidResponse)
                assertEquals(offlineNotes, store.annotationSnapshot(session.account, "book", "rev"))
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

    @Test
    fun `replacement opening caches the effective book rules and rejects another scope or revision`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-replacements").toFile()
        val account = ServerAccount("https://bookdock.example", "account")
        val store = ReadingReplacementStore(root)
        val content = ReadingContent.Server(account, "book", null, "rev", "shared", "txt")
        var deny = false
        val server = BookDockServer(BookDockServer.normalizeBaseUrl(account.instanceUrl), {}, { _, _ -> },
            ServerSession(account, "fixture-token")) {
            addInterceptor { chain ->
                val url = chain.request().url
                assertEquals("/api/v1/replacements", url.encodedPath)
                assertEquals("book", url.queryParameter("bookId"))
                if (deny) chain.reply(403, """{"error":{"code":"FORBIDDEN"}}""")
                else chain.reply(200, """{"data":[
                    {"id":"enabled-for-book","bookId":null,"matchType":"pattern","pattern":"before",
                     "replacement":"after","enabled":false,"effectiveEnabled":true},
                    {"id":"disabled-for-book","matchType":"pattern","pattern":"before",
                     "enabled":true,"effectiveEnabled":false},
                    {"id":"anchored","bookId":"book","matchType":"point","enabled":true,
                     "spineHref":"chapter.xhtml","textOffset":0,"originalText":"word"},
                    {"id":"relocation-failed","bookId":"book","matchType":"point","enabled":true,
                     "locationAvailable":false},
                    {"id":"other-book","bookId":"other","matchType":"pattern","pattern":"before","enabled":true}
                ]}""")
            }
        }
        suspend fun open(book: ReadingContent.Server = content, offline: Boolean = false): List<String> {
            val opening = OpeningReplacementRules()
            store.open(book, server, book.account, offline, opening)
            val rules = JSONArray(opening.freeze())
            return (0 until rules.length()).map { rules.getJSONObject(it).getString("id") }
        }
        try {
            val expected = listOf("enabled-for-book", "anchored")
            assertEquals(expected, open())
            assertEquals(expected, open(offline = true))
            assertEquals(emptyList<String>(), open(content.copy(revisionId = "new"), offline = true))
            assertEquals(emptyList<String>(), open(content.copy(account = account.copy(userId = "other")), offline = true))
            val edited = listOf(true, false).map { enabled ->
                app.bookdock.android.data.device.ReaderReplacementRule.fromJson(
                    JSONObject().put("id", "edited-$enabled").put("matchType", "pattern")
                        .put("pattern", "text").put("enabled", !enabled).put("effectiveEnabled", enabled),
                )!!
            }
            val snapshot = JSONArray(store.editedServerRules(content, edited))
            assertEquals(1, snapshot.length())
            assertEquals("edited-true", snapshot.getJSONObject(0).getString("id"))
            assertEquals(listOf("edited-true"), open(offline = true))
            deny = true
            assertEquals(emptyList<String>(), open())
            assertEquals(emptyList<String>(), open(offline = true))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `opening does not wait for a slow replacement refresh and later openings reuse its result`() = runBlocking {
        val root = Files.createTempDirectory("bookdock-replacement-opening").toFile()
        val account = ServerAccount("https://bookdock.example", "account")
        val content = ReadingContent.Server(account, "book", null, "rev", "personal", "epub")
        val store = ReadingReplacementStore(root)
        val requested = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val server = BookDockServer(BookDockServer.normalizeBaseUrl(account.instanceUrl), {}, { _, _ -> },
            ServerSession(account, "fixture-token")) {
            addInterceptor { chain ->
                requested.complete(Unit)
                check(release.await(10, TimeUnit.SECONDS))
                chain.reply(200, """{"data":[{"id":"fresh","matchType":"pattern","pattern":"before","enabled":true}]}""")
            }
        }
        val opening = OpeningReplacementRules()
        val refresh = async { store.open(content, server, account, offline = false, opening) }
        try {
            withTimeout(5_000) {
                requested.await()
                assertEquals("[]", opening.freeze())
                assertFalse(refresh.isCompleted)
            }
            release.countDown()
            refresh.await()
            assertEquals("[]", opening.freeze())
            val nextOpening = OpeningReplacementRules()
            store.open(content, server, account, offline = true, nextOpening)
            assertEquals("fresh", JSONArray(nextOpening.freeze()).getJSONObject(0).getString("id"))
        } finally {
            release.countDown()
            refresh.cancelAndJoin()
            root.deleteRecursively()
        }
    }

    @Test
    fun `device replacement rules combine only account globals with the current device book`() {
        val content = ReadingContent.Device("device-book", "rev", "epub")
        val account = JSONArray("""[
            {"id":"remote-global","bookId":null,"matchType":"pattern","pattern":"first","enabled":true},
            {"id":"remote-book","bookId":"device-book","matchType":"pattern","pattern":"first","enabled":true}
        ]""")
        val device = JSONObject("""{
            "replacements":[
                {"id":"local-global","matchType":"pattern","pattern":"second","enabled":false},
                {"id":"local-point","bookId":"device-book","matchType":"point","revisionId":"rev","enabled":true},
                {"id":"stale-point","bookId":"device-book","matchType":"point","revisionId":"old","enabled":true}
            ],
            "overrides":{"${content.bookKey}":{"local-global":true}}
        }""")
        val rules = ReadingReplacementStore.effectiveRules(content, account, device)
        assertEquals(listOf("remote-global", "local-global", "local-point"),
            (0 until rules.length()).map { rules.getJSONObject(it).getString("id") })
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
