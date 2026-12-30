package app.bookdock.android.data.server

import app.bookdock.android.data.device.DeviceCatalogMembership
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DeviceBookMetadata
import app.bookdock.android.model.InstanceInfo
import app.bookdock.android.model.ReaderContentImage
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReadingCompletion
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.ReadingTimeFragment
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.ServerSession
import app.bookdock.android.model.AccountProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class BookTransferTest {
    private lateinit var tempDir: File
    private lateinit var transferDir: File
    private lateinit var bookDir: File
    private lateinit var imageDir: File
    private lateinit var source: FakeTransferSource
    private lateinit var transfer: BookTransfer

    private val accountA = ServerAccount("https://bookdock.example", "user-a")
    private val accountB = ServerAccount("https://bookdock.example", "user-b")

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("bookdock-transfer-test").toFile()
        transferDir = File(tempDir, "transfers")
        bookDir = File(tempDir, "books")
        imageDir = File(tempDir, "images")
        bookDir.mkdirs()
        imageDir.mkdirs()
        source = FakeTransferSource(bookDir, imageDir)
        transfer = BookTransfer(transferDir, source)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun seedEpubBook(
        id: String = "book-1",
        title: String = "三体",
        authors: List<String> = listOf("刘慈欣"),
        withCover: Boolean = true,
        withImage: Boolean = false,
        readStatus: String = "reading",
        coverPaletteId: String? = "slate",
    ): DeviceBook {
        val dir = File(bookDir, id).apply { mkdirs() }
        File(dir, "book.epub").writeBytes("fake-epub-content-$id".toByteArray())
        if (withCover) {
            File(dir, "cover.jpg").writeBytes("fake-cover-jpeg".toByteArray())
        }
        val book = DeviceBook(
            id = id,
            title = title,
            authors = authors,
            format = "epub",
            fileName = "santi.epub",
            fileSize = File(dir, "book.epub").length(),
            contentRevision = "rev-local-1",
            hasCover = withCover,
            addedAtMs = 1_700_000_000_000L,
            lastReadAtMs = 1_700_000_010_000L,
            progressPercent = 42.5,
            readStatus = readStatus,
            pinned = true,
            hidden = false,
            fileMetadata = DeviceBookMetadata(
                title = title,
                authors = authors,
                publisher = "重庆出版社",
                isbn = "9787536692930",
                language = "zh",
                subjects = listOf("科幻"),
                description = "地球往事三部曲",
                series = "地球往事",
                seriesIndex = 1.0,
            ),
            coverPaletteId = coverPaletteId,
        )
        source.books[id] = book
        source.progress[id] = ReadingProgress(
            cfi = "epubcfi(/6/4!/4/2/1:0)",
            fraction = 0.425,
            chapter = "第一章 科学边界",
            updatedAtMs = 1_700_000_010_000L,
            revisionId = "rev-local-1",
        )
        val marks = mutableListOf(
            ReaderMark(
                id = "bm-1",
                type = ReaderMarkType.BOOKMARK,
                cfiAnchor = "epubcfi(/6/4!/4/2/1:0)",
                text = "a".repeat(600),
                contextText = "书签上下文",
                chapter = "第一章",
                chapterHref = "ch1.xhtml",
                revisionId = "rev-local-1",
                createdAt = 1_700_000_001_000L,
                updatedAt = 1_700_000_002_000L,
            ),
            ReaderMark(
                id = "hl-1",
                type = ReaderMarkType.HIGHLIGHT,
                cfiRange = "epubcfi(/6/4!/4/2,/1:0,/1:12)",
                text = "给岁月以文明",
                style = "squiggly",
                color = "blue",
                chapter = "第一章",
                chapterHref = "ch1.xhtml",
                revisionId = "rev-local-1",
                createdAt = 1_700_000_003_000L,
                updatedAt = 1_700_000_003_000L,
            ),
        )
        if (withImage) {
            val imageId = UUID.randomUUID().toString()
            val imgBytes = "fake-webp-bytes".toByteArray()
            File(imageDir, imageId).writeBytes(imgBytes)
            marks += ReaderMark(
                id = "idea-1",
                type = ReaderMarkType.NOTE,
                cfiRange = "epubcfi(/6/4!/4/2,/1:13,/1:20)",
                text = "不要回答",
                note = "经典名场面",
                style = "underline",
                color = "purple",
                chapter = "第二章",
                revisionId = "rev-local-1",
                images = listOf(
                    ReaderContentImage(
                        id = imageId,
                        name = "scene.webp",
                        mimeType = "image/webp",
                        size = imgBytes.size.toLong(),
                    ),
                ),
                createdAt = 1_700_000_004_000L,
                updatedAt = 1_700_000_005_000L,
            )
        }
        source.marks[id] = marks
        source.memberships[id] = DeviceCatalogMembership(
            shelfId = "device:local-shelf",
            categoryPath = listOf("小说", "科幻"),
            tags = listOf("经典", "必读"),
        )
        return book
    }

    private fun seedTxtBook(id: String = "txt-1"): DeviceBook {
        val dir = File(bookDir, id).apply { mkdirs() }
        File(dir, "original.txt").writeText("第一章 开始\n你好世界", Charsets.UTF_8)
        File(dir, "txt.json").writeText(
            JSONObject()
                .put(
                    "chapters",
                    JSONArray().put(
                        JSONObject()
                            .put("title", "第一章 开始")
                            .put("level", 1)
                            .put("startOffset", 0)
                            .put("endOffset", 11)
                            .put("contentStartOffset", 7)
                            .put("wordCount", 4),
                    ),
                )
                .put(
                    "ruleSelection",
                    JSONObject().put(
                        "patterns",
                        JSONArray().put(JSONObject().put("level", 1).put("regex", "^第.+章")),
                    ),
                )
                .toString(),
            Charsets.UTF_8,
        )
        val book = DeviceBook(
            id = id,
            title = "测试TXT",
            format = "txt",
            fileName = "test.txt",
            fileSize = File(dir, "original.txt").length(),
            contentRevision = "txt-rev-1",
            addedAtMs = 1_700_000_000_000L,
        )
        source.books[id] = book
        return book
    }

    private fun createServer(account: ServerAccount, handler: Interceptor): BookDockServer {
        val session = ServerSession(account, "tok-${account.userId}")
        return BookDockServer(
            baseUrl = account.instanceUrl.toHttpUrl(),
            saveSession = {},
            replaceSession = { _, _ -> },
            initialSession = session,
            configureHttpClient = { addInterceptor(handler) },
        )
    }

    private fun serverBookJson(id: String = "srv-book-1", title: String = "三体"): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("format", "epub")
        .put("revisionId", "srv-rev-1")
        .put("kind", "personal")

    private fun jsonReply(chain: Interceptor.Chain, code: Int, body: String): Response =
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .header("Content-Type", "application/json")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    private fun readRequestBody(chain: Interceptor.Chain): String {
        val buf = Buffer()
        chain.request().body?.writeTo(buf)
        return buf.readUtf8()
    }

    private fun unexpectedEndpoint(message: String): Nothing = throw AssertionError(message)

    @Test
    fun `explicit removal suppresses embedded cover and description`() {
        val book = seedEpubBook(withCover = false).copy(coverRevision = 1, editedMetadata = DeviceBookMetadata())
        val catalog = BookTransfer.buildPayload(book, null, emptyList(), null, null, "request")
            .getJSONObject("book").getJSONObject("catalog")
        assertTrue(catalog.getBoolean("removeCover"))
        assertEquals("", catalog.getJSONObject("metadata").getString("description"))
    }

    @Test
    fun `successful migration uploads multipart payload with assets and purges unchanged local book`() = runBlocking {
        seedEpubBook(withCover = true, withImage = true)
        var capturedPayload: JSONObject? = null
        var capturedMultipart = ""
        val progressPhases = mutableListOf<UploadTransferProgress>()
        val calls = mutableListOf<String>()

        val server = createServer(accountA) { chain ->
            val path = chain.request().url.encodedPath
            calls += path
            when (path) {
                "/api/v1/books/duplicate-check" -> {
                    val body = JSONObject(readRequestBody(chain))
                    assertEquals("epub", body.getString("format"))
                    assertEquals(64, body.getString("sha256").length)
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                }
                "/api/v1/books/import-from-local" -> {
                    capturedMultipart = readRequestBody(chain)
                    val payloadMatch = Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""")
                        .find(capturedMultipart)
                    assertNotNull("Multipart payload part must exist", payloadMatch)
                    capturedPayload = JSONObject(payloadMatch!!.groupValues[1])
                    val requestId = capturedPayload!!.getString("requestId")
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put(
                            "data",
                            JSONObject()
                                .put("requestId", requestId)
                                .put("book", serverBookJson()),
                        ).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected endpoint: $path")
            }
        }

        val result = transfer.migrate("book-1", server, accountA) { progressPhases += it }
        assertTrue(result.removedDeviceCopy)
        assertEquals("srv-book-1", result.serverBook.id)
        assertEquals(listOf("/api/v1/books/duplicate-check", "/api/v1/books/import-from-local"), calls)
        assertEquals(listOf("book-1"), source.purgedAfterMigration)
        assertTrue(source.purgedDuplicate.isEmpty())
        assertTrue(transferDir.listFiles().orEmpty().isEmpty())

        val payload = capturedPayload!!
        val book = payload.getJSONObject("book")
        assertEquals("三体", book.getString("title"))
        val catalog = book.getJSONObject("catalog")
        assertFalse("shelfId must be omitted like iOS", catalog.has("shelfId"))
        assertEquals("slate", catalog.getString("coverPaletteId"))
        assertEquals(listOf("小说", "科幻"), (0 until catalog.getJSONArray("categoryPath").length()).map { catalog.getJSONArray("categoryPath").getString(it) })
        assertEquals(listOf("经典", "必读"), (0 until catalog.getJSONArray("tags").length()).map { catalog.getJSONArray("tags").getString(it) })
        assertTrue(catalog.has("pinnedAt"))
        assertEquals(0, payload.getJSONArray("sessions").length())
        assertEquals(0, payload.getJSONArray("completions").length())
        assertEquals(0, payload.getJSONArray("pointRules").length())
        assertEquals("第一章 科学边界", payload.getJSONObject("state").getString("chapter"))

        val notes = payload.getJSONArray("notes")
        assertEquals(3, notes.length())
        val bm = notes.getJSONObject(0)
        assertEquals("bookmark", bm.getString("kind"))
        assertEquals(500, bm.getString("title").length)
        val idea = notes.getJSONObject(2)
        assertEquals("idea", idea.getString("kind"))
        assertEquals(1, idea.getJSONArray("imageIds").length())
        val imageId = idea.getJSONArray("imageIds").getString(0)
        assertTrue(capturedMultipart.contains("""name="file""""))
        assertTrue(capturedMultipart.contains("""name="cover""""))
        assertTrue(capturedMultipart.contains("""name="image_$imageId""""))
        assertTrue(progressPhases.first() == UploadTransferProgress.Preparing)
    }

    @Test
    fun `txt migration uses original txt and attaches validated txt facts`() = runBlocking {
        seedTxtBook()
        var capturedPayload: JSONObject? = null
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    val mp = readRequestBody(chain)
                    val match = Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!
                    capturedPayload = JSONObject(match.groupValues[1])
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put(
                            "data",
                            JSONObject()
                                .put("requestId", capturedPayload!!.getString("requestId"))
                                .put("book", serverBookJson("srv-txt-1", "测试TXT")),
                        ).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected endpoint")
            }
        }
        val result = transfer.migrate("txt-1", server, accountA)
        assertTrue(result.removedDeviceCopy)
        val bookJson = capturedPayload!!.getJSONObject("book")
        assertEquals("txt", bookJson.getString("format"))
        assertEquals(1, bookJson.getJSONArray("txtChapters").length())
        assertEquals(1, bookJson.getJSONArray("txtRulePatterns").length())
        assertEquals("^第.+章", bookJson.getJSONArray("txtRulePatterns").getJSONObject(0).getString("regex"))
    }

    @Test
    fun `invalid txtRulePatterns missing regex are omitted instead of failing server validation`() = runBlocking {
        seedTxtBook("txt-bad-pattern")
        File(File(bookDir, "txt-bad-pattern"), "txt.json").writeText(
            JSONObject()
                .put(
                    "ruleSelection",
                    JSONObject().put(
                        "patterns",
                        JSONArray().put(JSONObject().put("level", 1).put("pattern", "^第.+章")),
                    ),
                )
                .toString(),
            Charsets.UTF_8,
        )
        var capturedPayload: JSONObject? = null
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    val mp = readRequestBody(chain)
                    val match = Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!
                    capturedPayload = JSONObject(match.groupValues[1])
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put(
                            "data",
                            JSONObject()
                                .put("requestId", capturedPayload!!.getString("requestId"))
                                .put("book", serverBookJson("srv-txt-2", "测试TXT")),
                        ).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected endpoint")
            }
        }
        transfer.migrate("txt-bad-pattern", server, accountA)
        assertFalse(capturedPayload!!.getJSONObject("book").has("txtRulePatterns"))
    }

    @Test
    fun `canPurge returning false preserves local copy after server confirmation`() = runBlocking {
        seedEpubBook()
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put("data", JSONObject().put("requestId", reqId).put("book", serverBookJson())).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        val result = transfer.migrate("book-1", server, accountA, canPurge = { false })
        assertFalse(result.removedDeviceCopy)
        assertTrue(source.purgedAfterMigration.isEmpty())
        assertTrue(transferDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `crash recovery after 201 succeeds and preserves copy even if note image was deleted`() = runBlocking {
        seedEpubBook(withImage = true)
        val uploadCalls = AtomicInteger(0)
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    uploadCalls.incrementAndGet()
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put("data", JSONObject().put("requestId", reqId).put("book", serverBookJson())).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        source.failPurgeOnce = true
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected purge failure")
        } catch (_: IOException) {
        }
        // Delete note image file AND add 10 images to a note after 201 confirmation before retry.
        // Recovery must neither throw MissingFile/TooManyIdeaImages nor delete the modified local copy.
        imageDir.listFiles().orEmpty().forEach { it.delete() }
        val extraImages = (1..10).map {
            ReaderContentImage(id = UUID.randomUUID().toString(), name = "extra$it.webp", mimeType = "image/webp", size = 3L)
        }
        source.marks["book-1"] = source.marks["book-1"].orEmpty() + ReaderMark(
            id = "note-after-201",
            type = ReaderMarkType.NOTE,
            text = "after 201",
            note = "added locally",
            images = extraImages,
        )
        val recovered = transfer.migrate("book-1", server, accountA)
        assertFalse(recovered.removedDeviceCopy)
        assertEquals(1, uploadCalls.get())
        assertTrue(source.purgedAfterMigration.isEmpty())
        assertTrue(transferDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `duplicate check conflict throws BOOK_DUPLICATE without uploading or deleting`() = runBlocking {
        seedEpubBook()
        val uploadAttempts = AtomicInteger(0)
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(
                        chain,
                        200,
                        JSONObject().put(
                            "data",
                            JSONObject().put("duplicated", true).put("bookId", "existing").put("title", "三体"),
                        ).toString(),
                    )
                "/api/v1/books/import-from-local" -> {
                    uploadAttempts.incrementAndGet()
                    unexpectedEndpoint("Must not upload when duplicate-check returns true")
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected BOOK_DUPLICATE")
        } catch (e: ServerException.Api) {
            assertEquals("BOOK_DUPLICATE", e.code)
            assertEquals(409, e.httpStatus)
        }
        assertEquals(0, uploadAttempts.get())
        assertTrue(source.purgedAfterMigration.isEmpty())
        assertTrue(transferDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `retry after network failure reuses exact requestId and skips duplicate check`() = runBlocking {
        seedEpubBook()
        val requestIds = mutableListOf<String>()
        val dupChecks = AtomicInteger(0)
        var failNext = true
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" -> {
                    dupChecks.incrementAndGet()
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                }
                "/api/v1/books/import-from-local" -> {
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    requestIds += reqId
                    if (failNext) throw IOException("simulated drop")
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put(
                            "data",
                            JSONObject().put("requestId", reqId).put("book", serverBookJson()),
                        ).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }

        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected transport error")
        } catch (_: ServerException.Transport) {
        }
        assertTrue(source.purgedAfterMigration.isEmpty())
        assertEquals(1, transferDir.listFiles().orEmpty().size)

        failNext = false
        val result = transfer.migrate("book-1", server, accountA)
        assertTrue(result.removedDeviceCopy)
        assertEquals(1, dupChecks.get())
        assertEquals(2, requestIds.size)
        assertEquals(requestIds[0], requestIds[1])
        assertEquals(listOf("book-1"), source.purgedAfterMigration)
    }

    @Test
    fun `retry after local edit following failed attempt preserves device copy`() = runBlocking {
        seedEpubBook()
        var failNext = true
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    if (failNext) throw IOException("timeout")
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put("data", JSONObject().put("requestId", reqId).put("book", serverBookJson())).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected failure")
        } catch (_: ServerException.Transport) {
        }
        // User edits title locally before retrying.
        source.books["book-1"] = source.books["book-1"]!!.copy(title = "三体（修订版）")
        failNext = false
        val result = transfer.migrate("book-1", server, accountA)
        assertFalse("Device copy must be preserved when digest changed before retry", result.removedDeviceCopy)
        assertTrue(source.purgedAfterMigration.isEmpty())
    }

    @Test
    fun `local edit during in-flight upload prevents local deletion`() = runBlocking {
        checkInFlightEdit {
            source.progress["book-1"] = source.progress["book-1"]!!.copy(fraction = 0.75, updatedAtMs = 1_700_000_999_000L)
        }
    }

    @Test
    fun sameSizeImageChangePreservesLocalBook() = runBlocking {
        checkInFlightEdit {
            val file = imageDir.listFiles()!!.single()
            file.writeBytes(file.readBytes().also { it[0] = it[0].inc() })
        }
    }

    private suspend fun checkInFlightEdit(mutate: () -> Unit) {
        seedEpubBook(withImage = true)
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    mutate()
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put("data", JSONObject().put("requestId", reqId).put("book", serverBookJson())).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        val result = transfer.migrate("book-1", server, accountA)
        assertFalse(result.removedDeviceCopy)
        assertTrue(source.purgedAfterMigration.isEmpty())
    }

    @Test
    fun `crash recovery after server confirmation skips re-upload and finishes cleanup`() = runBlocking {
        seedEpubBook()
        val uploadCalls = AtomicInteger(0)
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    uploadCalls.incrementAndGet()
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put("data", JSONObject().put("requestId", reqId).put("book", serverBookJson())).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }

        // First run fails inside purge after server confirms 201 and journal records receipt.
        source.failPurgeOnce = true
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected purge failure")
        } catch (_: IOException) {
        }
        assertEquals(1, uploadCalls.get())
        assertEquals(1, transferDir.listFiles().orEmpty().size)

        val trashed = createServer(accountA) { chain ->
            assertEquals("/api/v1/books/srv-book-1", chain.request().url.encodedPath)
            jsonReply(chain, 200, JSONObject().put("data", serverBookJson().put("deletedAt", 123)).toString())
        }
        try {
            transfer.migrate("book-1", trashed, accountA)
            fail("A trashed destination must not authorize purge")
        } catch (_: TransferException.InvalidData) {
            assertTrue(source.purgedAfterMigration.isEmpty())
        }
        val live = createServer(accountA) { chain ->
            assertEquals("/api/v1/books/srv-book-1", chain.request().url.encodedPath)
            jsonReply(chain, 200, JSONObject().put("data", serverBookJson()).toString())
        }
        val recovered = transfer.migrate("book-1", live, accountA)
        assertTrue(recovered.removedDeviceCopy)
        assertEquals("srv-book-1", recovered.serverBook.id)
        assertEquals(1, uploadCalls.get())
        assertEquals(listOf("book-1"), source.purgedAfterMigration)
        assertTrue(transferDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `mismatched requestId receipt is rejected and preserves local book`() = runBlocking {
        checkInvalidReceipt(201)
    }

    @Test
    fun matchingReceiptWithoutCreatedStatusCannotAuthorizePurge() = runBlocking {
        checkInvalidReceipt(200)
    }

    private suspend fun checkInvalidReceipt(status: Int) {
        seedEpubBook()
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    val requestId = Regex(""""requestId":"([^"]+)"""").find(readRequestBody(chain))!!.groupValues[1]
                    val receiptId = if (status == 201) "wrong-id" else requestId
                    val data = JSONObject().put("requestId", receiptId).put("book", serverBookJson())
                    jsonReply(chain, status, JSONObject().put("data", data).toString())
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected InvalidResponse")
        } catch (_: ServerException.InvalidResponse) {
        }
        assertTrue(source.purgedAfterMigration.isEmpty())
    }

    @Test
    fun `concurrent migration for same book is rejected with busy`() = runBlocking {
        seedEpubBook()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    entered.complete(Unit)
                    runBlocking { release.await() }
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put("data", JSONObject().put("requestId", reqId).put("book", serverBookJson())).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        val first = async { transfer.migrate("book-1", server, accountA) }
        entered.await()
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected TransferException.Busy")
        } catch (_: TransferException.Busy) {
        } finally {
            release.complete(Unit)
        }
        assertTrue(first.await().removedDeviceCopy)
    }

    @Test
    fun `cancelling migration keeps local book and journal`() = runBlocking {
        seedEpubBook()
        val entered = CompletableDeferred<Unit>()
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    entered.complete(Unit)
                    Thread.sleep(5_000)
                    throw IOException("should be cancelled")
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        val job = async { transfer.migrate("book-1", server, accountA) }
        entered.await()
        job.cancelAndJoin()
        assertTrue(source.purgedAfterMigration.isEmpty())
        assertEquals(1, transferDir.listFiles().orEmpty().size)
    }

    @Test
    fun `account mismatch throws 401 without touching local book`() = runBlocking {
        seedEpubBook()
        val server = createServer(accountB) {
            unexpectedEndpoint("Must not hit network when account mismatches")
        }
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected 401")
        } catch (e: ServerException.Api) {
            assertEquals(401, e.httpStatus)
        }
        assertTrue(source.purgedAfterMigration.isEmpty())
        assertTrue(transferDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `too many images fails before network call`() = runBlocking {
        seedEpubBook()
        val images = (1..10).map {
            val id = UUID.randomUUID().toString()
            File(imageDir, id).writeBytes(byteArrayOf(1, 2, 3))
            ReaderContentImage(id = id, name = "img$it.webp", mimeType = "image/webp", size = 3L)
        }
        source.marks["book-1"] = listOf(
            ReaderMark(id = "note-many", type = ReaderMarkType.NOTE, text = "t", note = "n", images = images),
        )
        val server = createServer(accountA) { unexpectedEndpoint("Must not hit network") }
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected TooManyIdeaImages")
        } catch (_: TransferException.TooManyIdeaImages) {
        }
        assertTrue(source.purgedAfterMigration.isEmpty())
    }

    @Test
    fun `removeDeviceCopy false preserves local book and clears journal`() = runBlocking {
        seedEpubBook()
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put("data", JSONObject().put("requestId", reqId).put("book", serverBookJson())).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        val result = transfer.migrate("book-1", server, accountA, removeDeviceCopy = false)
        assertFalse(result.removedDeviceCopy)
        assertTrue(source.purgedAfterMigration.isEmpty())
        assertTrue(transferDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `corrupt catalog membership aborts migration instead of dropping tags`() = runBlocking {
        seedEpubBook()
        source.throwOnMembership = true
        val server = createServer(accountA) { unexpectedEndpoint("Must not hit network when catalog unreadable") }
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected IOException")
        } catch (_: IOException) {
        }
        assertTrue(source.purgedAfterMigration.isEmpty())
    }

    @Test
    fun `instanceInfo metadata cache round trips and allowsServerUpload honors owner bypass`() {
        val cacheDir = File(tempDir, "catalog-cache").apply { mkdirs() }
        val sync = CatalogSync(cacheDir)
        val profile = AccountProfile(id = "u1", username = "reader", role = "member")
        val libs = listOf(ServerLibrary(id = "l1", name = "个人书库", type = "private"))
        val info = InstanceInfo(allowUserUpload = false, allowUserResourceUpload = true, uploadMaxBytes = 50_000_000L)

        sync.saveAccountMetadata(accountA, profile, libs, info)
        val loaded = sync.loadAccountMetadata(accountA)!!
        assertEquals(false, loaded.instanceInfo?.allowUserUpload)
        assertEquals(50_000_000L, loaded.instanceInfo?.uploadMaxBytes)

        // Updating without instanceInfo preserves the previously cached value.
        sync.saveAccountMetadata(accountA, profile, libs)
        val preserved = sync.loadAccountMetadata(accountA)!!
        assertEquals(false, preserved.instanceInfo?.allowUserUpload)

        // Verify BookDockServer.parseInstanceInfo defaults.
        val defaults = BookDockServer.parseInstanceInfo(JSONObject())
        assertTrue(defaults.allowUserUpload)
        assertNull(defaults.uploadMaxBytes)
    }

    @Test
    fun `canonicalJson sorts keys deterministically`() {
        val a = JSONObject().put("b", 1).put("a", JSONObject().put("z", true).put("y", "hi"))
        val b = JSONObject().put("a", JSONObject().put("y", "hi").put("z", true)).put("b", 1)
        assertEquals(BookTransfer.canonicalJson(a), BookTransfer.canonicalJson(b))
    }

    @Test
    fun `retry returning BOOK_DUPLICATE clears journal and preserves local book`() = runBlocking {
        seedEpubBook()
        var attempt = 0
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    attempt++
                    if (attempt == 1) throw IOException("network drop")
                    jsonReply(
                        chain,
                        409,
                        JSONObject().put(
                            "error",
                            JSONObject().put("code", "BOOK_DUPLICATE").put("message", "duplicate"),
                        ).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected transport error")
        } catch (_: ServerException.Transport) {
        }
        assertEquals(1, transferDir.listFiles().orEmpty().size)

        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected BOOK_DUPLICATE")
        } catch (e: ServerException.Api) {
            assertEquals("BOOK_DUPLICATE", e.code)
        }
        assertTrue(source.purgedAfterMigration.isEmpty())
        assertTrue("Journal should be cleared after definitive BOOK_DUPLICATE", transferDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `uploadMaxBytes precheck rejects oversized file without uploading`() = runBlocking {
        seedEpubBook()
        val server = createServer(accountA) { unexpectedEndpoint("Must not hit network when file exceeds limit") }
        try {
            transfer.migrate("book-1", server, accountA, uploadMaxBytes = 5L)
            fail("Expected 413")
        } catch (e: ServerException.Api) {
            assertEquals(413, e.httpStatus)
            assertEquals("UPLOAD_TOO_LARGE", e.code)
        }
        assertTrue(source.purgedAfterMigration.isEmpty())
    }

    @Test
    fun `journals are isolated per account for the same bookId`() = runBlocking {
        seedEpubBook()
        var failA = true
        val requestIdsA = mutableListOf<String>()
        val requestIdsB = mutableListOf<String>()

        val serverA = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    requestIdsA += reqId
                    if (failA) throw IOException("network drop A")
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put("data", JSONObject().put("requestId", reqId).put("book", serverBookJson("srv-a"))).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        val serverB = createServer(accountB) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    requestIdsB += reqId
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put("data", JSONObject().put("requestId", reqId).put("book", serverBookJson("srv-b"))).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }

        try {
            transfer.migrate("book-1", serverA, accountA, removeDeviceCopy = false)
            fail("Expected failure on account A")
        } catch (_: ServerException.Transport) {
        }
        assertEquals(1, transferDir.listFiles().orEmpty().size)

        val resB = transfer.migrate("book-1", serverB, accountB, removeDeviceCopy = false)
        assertEquals("srv-b", resB.serverBook.id)
        assertEquals(1, requestIdsB.size)
        assertTrue(requestIdsA[0] != requestIdsB[0])
        assertEquals(1, transferDir.listFiles().orEmpty().size)

        failA = false
        val resA = transfer.migrate("book-1", serverA, accountA, removeDeviceCopy = false)
        assertEquals("srv-a", resA.serverBook.id)
        assertEquals(requestIdsA[0], requestIdsA[1])
        assertTrue(transferDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `corrupt journal file fails closed without deleting local book`() = runBlocking {
        seedEpubBook()
        val failingServer = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> throw IOException("drop")
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        try {
            transfer.migrate("book-1", failingServer, accountA)
        } catch (_: ServerException.Transport) {
        }
        val journalFile = transferDir.listFiles().orEmpty().single()
        journalFile.writeText("{corrupt-json", Charsets.UTF_8)

        val server = createServer(accountA) { unexpectedEndpoint("Must not upload when journal is corrupt") }
        try {
            transfer.migrate("book-1", server, accountA)
            fail("Expected corrupt journal error")
        } catch (_: Exception) {
        }
        assertTrue(source.purgedAfterMigration.isEmpty())
        assertTrue(journalFile.exists())
    }

    @Test
    fun `device book encodeBook and decodeBook round trips metadata edits and legacy rows`() {
        val original = seedEpubBook().copy(
            editedMetadata = DeviceBookMetadata(
                title = "三体（编辑）",
                authors = listOf("刘慈欣"),
                description = "已编辑简介",
                publisher = "新出版社",
                series = "地球往事",
                seriesIndex = 1.0,
                subjects = listOf("科幻", "雨果奖"),
            ),
            coverRevision = 1_700_000_555_000L,
        )
        val encoded = app.bookdock.android.data.device.DeviceVaultDatabase.encodeBook(original).toString()
        val decoded = app.bookdock.android.data.device.DeviceVaultDatabase.decodeBook(encoded)!!
        assertEquals("reading", decoded.readStatus)
        assertEquals("slate", decoded.coverPaletteId)
        assertEquals(1_700_000_555_000L, decoded.coverRevision)
        assertEquals("已编辑简介", decoded.editedMetadata?.description)
        assertEquals(listOf("科幻", "雨果奖"), decoded.editedMetadata?.subjects)

        val legacyJson = JSONObject()
            .put("id", "legacy-1")
            .put("title", "Legacy Book")
            .put("authors", JSONArray().put("Author"))
            .put("format", "epub")
            .put("fileName", "legacy.epub")
            .put("fileSize", 1024L)
            .put("contentRevision", "rev-0")
            .put("hasCover", false)
            .put("addedAtMs", 1_600_000_000_000L)
            .put("progressPercent", 12.5)
            .toString()
        val legacy = app.bookdock.android.data.device.DeviceVaultDatabase.decodeBook(legacyJson)!!
        assertNull(legacy.readStatus)
        assertNull(legacy.editedMetadata)
        assertNull(legacy.coverPaletteId)
        assertEquals(0L, legacy.coverRevision)
    }

    @Test
    fun `payload includes sessions and sorted completions matching shared contract`() {
        val book = seedEpubBook()
        val sessions = listOf(
            ReadingSession(
                id = "sess-manual",
                bookId = book.id,
                source = "manual",
                date = "2026-12-30",
                startedAt = 1_700_000_000_000L,
                endedAt = 1_700_000_120_000L,
                durationSeconds = 120,
                timezone = "Asia/Shanghai",
                revisionId = book.contentRevision,
                startCfi = "epubcfi(/6/2!/4/2/1:0)",
                endCfi = "epubcfi(/6/2!/4/6/1:0)",
                startFraction = 0.1,
                endFraction = 0.25,
                fragments = listOf(ReadingTimeFragment(1_700_000_000_000L, 1_700_000_120_000L)),
                coverage = listOf(0.1 to 0.25),
            ),
            ReadingSession(
                id = "sess-retro",
                bookId = book.id,
                source = "retroactive",
                date = "2026-12-29",
                durationSeconds = 1800,
                timezone = "Asia/Shanghai",
            ),
        )
        val completions = listOf(
            ReadingCompletion(bookId = book.id, id = "c-2", completedAt = 2_000L, createdAt = 2_100L),
            ReadingCompletion(bookId = book.id, id = "c-1", completedAt = 1_000L, createdAt = 1_050L),
        )

        val payload = BookTransfer.buildPayload(
            book = book,
            progress = source.progress[book.id],
            marks = emptyList(),
            membership = null,
            txtFactsFile = null,
            requestId = "req-1",
            sessions = sessions,
            completions = completions,
        )

        val encodedSessions = payload.getJSONArray("sessions")
        assertEquals(2, encodedSessions.length())
        val first = encodedSessions.getJSONObject(0)
        assertEquals("sess-manual", first.getString("requestId"))
        assertEquals("manual", first.getString("source"))
        assertEquals(120, first.getInt("durationSeconds"))
        assertEquals(1, first.getJSONArray("fragments").length())
        assertEquals(1, first.getJSONArray("coverage").length())
        val second = encodedSessions.getJSONObject(1)
        assertEquals("sess-retro", second.getString("requestId"))
        assertTrue(second.isNull("startedAt"))

        val encodedCompletions = payload.getJSONArray("completions")
        assertEquals(2, encodedCompletions.length())
        assertEquals(1_000L, encodedCompletions.getJSONObject(0).getLong("completedAt"))
        assertEquals(2_000L, encodedCompletions.getJSONObject(1).getLong("completedAt"))
    }

    @Test
    fun `rejects initial migration when automatic reading draft is pending`() = runBlocking {
        val book = seedEpubBook()
        source.pendingDraftBookIds += book.id
        var requests = 0
        val server = createServer(accountA) {
            requests += 1
            unexpectedEndpoint("No HTTP call should happen when draft is pending")
        }
        try {
            transfer.migrate(book.id, server, accountA)
            fail("Expected AutomaticReadingPending")
        } catch (_: TransferException.AutomaticReadingPending) {
            assertEquals(0, requests)
            assertTrue(source.purgedAfterMigration.isEmpty())
        }
    }

    @Test
    fun `preserves device copy when session is added during upload`() = runBlocking {
        val book = seedEpubBook()
        val server = createServer(accountA) { chain ->
            when (chain.request().url.encodedPath) {
                "/api/v1/books/duplicate-check" ->
                    jsonReply(chain, 200, JSONObject().put("data", JSONObject().put("duplicated", false)).toString())
                "/api/v1/books/import-from-local" -> {
                    val mp = readRequestBody(chain)
                    val reqId = JSONObject(
                        Regex("""name="payload"\r?\n[\s\S]*?\r?\n\r?\n(\{[\s\S]*?\})\r?\n--""").find(mp)!!.groupValues[1],
                    ).getString("requestId")
                    source.sessions[book.id] = listOf(
                        ReadingSession(
                            id = "sess-new",
                            bookId = book.id,
                            source = "manual",
                            date = "2026-12-30",
                            durationSeconds = 90,
                        ),
                    )
                    jsonReply(
                        chain,
                        201,
                        JSONObject().put("data", JSONObject().put("requestId", reqId).put("book", serverBookJson("srv-new"))).toString(),
                    )
                }
                else -> unexpectedEndpoint("Unexpected")
            }
        }
        val result = transfer.migrate(book.id, server, accountA, removeDeviceCopy = true)
        assertFalse(result.removedDeviceCopy)
        assertTrue(source.purgedAfterMigration.isEmpty())
    }

    @Test(expected = TransferException.InvalidData::class)
    fun `rejects payloads exceeding completion limit`() {
        val book = seedEpubBook()
        val tooMany = (0..BookTransfer.MAX_COMPLETIONS).map { idx ->
            ReadingCompletion(bookId = book.id, id = "c-$idx", completedAt = idx.toLong(), createdAt = idx.toLong())
        }
        BookTransfer.buildPayload(
            book = book,
            progress = null,
            marks = emptyList(),
            membership = null,
            txtFactsFile = null,
            requestId = "req-limit",
            completions = tooMany,
        )
    }

    private class FakeTransferSource(
        private val bookDir: File,
        private val imageDir: File,
    ) : TransferSource {
        val books = mutableMapOf<String, DeviceBook>()
        val progress = mutableMapOf<String, ReadingProgress>()
        val marks = mutableMapOf<String, List<ReaderMark>>()
        val sessions = mutableMapOf<String, List<ReadingSession>>()
        val completions = mutableMapOf<String, List<ReadingCompletion>>()
        val pendingDraftBookIds = mutableSetOf<String>()
        val memberships = mutableMapOf<String, DeviceCatalogMembership>()
        val purgedAfterMigration = mutableListOf<String>()
        val purgedDuplicate = mutableListOf<String>()
        var failPurgeOnce = false
        var throwOnMembership = false

        override fun getBook(bookId: String, includeTrashed: Boolean): DeviceBook? = books[bookId]
        override fun sourceFile(book: DeviceBook): File =
            File(File(bookDir, book.id), if (book.format == "txt") "original.txt" else "book.epub")
        override fun coverFile(book: DeviceBook): File = File(File(bookDir, book.id), "cover.jpg")
        override fun txtFactsFile(book: DeviceBook): File = File(File(bookDir, book.id), "txt.json")
        override fun imageFile(bookId: String, imageId: String): File = File(imageDir, UUID.fromString(imageId).toString())
        override fun getProgress(bookId: String, revisionId: String): ReadingProgress? = progress[bookId]
        override fun listMarks(bookId: String): List<ReaderMark> = marks[bookId].orEmpty()
        override fun listReadingSessions(bookId: String): List<ReadingSession> = sessions[bookId].orEmpty()
        override fun listReadingCompletions(bookId: String): List<ReadingCompletion> = completions[bookId].orEmpty()
        override fun hasPendingAutomaticDraft(bookId: String): Boolean = bookId in pendingDraftBookIds
        override fun loadMembership(bookId: String): DeviceCatalogMembership? {
            if (throwOnMembership) throw IOException("corrupt catalog")
            return memberships[bookId]
        }
        override fun purgeAfterMigration(bookId: String) {
            if (failPurgeOnce) {
                failPurgeOnce = false
                throw IOException("simulated purge crash")
            }
            purgedAfterMigration += bookId
            books.remove(bookId)
        }
        override fun purgeDuplicate(bookId: String) {
            purgedDuplicate += bookId
            books.remove(bookId)
        }
    }
}
