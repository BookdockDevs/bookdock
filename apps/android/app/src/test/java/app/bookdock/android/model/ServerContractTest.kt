package app.bookdock.android.model

import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.CatalogSync
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.AppViewModel
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ServerContractTest {
    @Test
    fun `shared work versions retain distinct work link and publication identifiers`() {
        val work = JSONObject(
            """{"id":"work","title":"Work","categoryPath":["History"],"versions":[
                {"id":"first-link","bookVersionId":"first-book","format":"epub","status":"published",
                 "meta":{"extra":"keep"},"effective":{"title":"Edition A","coverKey":"cover-a","bookmeta":{"series":"Series","subjects":["History",null," "]}}},
                {"id":"second-link","bookVersionId":"second-book","format":"txt","status":"unlisted"},
                {"id":"pdf-link","bookVersionId":"pdf-book","format":"pdf"}]}
            """.trimIndent(),
        )

        val versions = BookDockServer.parseSharedVersions(work, "library")
        assertEquals(listOf("first-book", "second-book"), versions.map { it.id })
        assertEquals(listOf("first-link", "second-link"), versions.map { it.libraryVersionLinkId })
        assertEquals(listOf("work", "work"), versions.map { it.libraryBookId })
        assertEquals("Edition A", versions[0].title)
        assertEquals("Series", versions[0].series)
        val edition = versions.first()
        val inherited = DeviceBookMetadata(series = "Series", subjects = listOf("History"))
        fun patch(metadata: DeviceBookMetadata) = AppViewModel.buildSharedVersionMetadataPatch(
            edition, "Renamed", edition.title, edition.authors, metadata,
        )
        assertEquals(setOf("name"), patch(inherited).keys().asSequence().toSet())
        val changed = patch(inherited.copy(publisher = "Press")).getJSONObject("meta")
        assertEquals(setOf("extra", "publisher"), changed.keys().asSequence().toSet())
        assertEquals("keep", changed.getString("extra"))
        assertEquals(listOf("History"), versions[0].subjects)
        assertEquals("cover-a", versions[0].coverKey)
        val catalog = BookDockServer.parseServerBook(
            JSONObject(
                """{"id":"first-book","libraryVersionLinkId":"first-link",
                    "coverVersion":"lT8hPopvvmme7Cx980byjfIDRa2TQYgvd_hYdvWYt3Q"}""",
            ),
        )
        fun identity(book: ServerBook, account: String = "user") = LibraryBookItem.Server(book).coverIdentity(account)
        assertEquals(identity(catalog), identity(versions[0]))
        assertTrue(identity(catalog) != identity(versions[0], "other"))
        assertTrue(identity(catalog) != identity(versions[0].copy(coverVersion = "updated")))
        assertEquals(true, versions[1].effectiveHidden)
        assertEquals(false, versions[1].workEffectiveHidden)
    }

    @Test
    fun `shared work versions preserve inherited hidden collect ownership and maintainability`() {
        val work = JSONObject(
            """{"id":"work","title":"Work","hidden":false,"effectiveHidden":true,"hiddenReason":"tag",
                "pinnedAt":1700000000000,"versions":[
                {"id":"v1-link","bookVersionId":"v1-book","format":"epub","status":"published",
                 "collected":true,"ownsSource":false,"readable":true,"maintainable":true},
                {"id":"v2-link","bookVersionId":"v2-book","format":"epub","status":"unlisted",
                 "collected":false,"ownsSource":true,"readable":false,"maintainable":false}]}
            """.trimIndent(),
        )
        val versions = BookDockServer.parseSharedVersions(work, "library")
        assertEquals(2, versions.size)
        assertTrue(versions[0].pinned)
        assertFalse(versions[0].hidden)
        assertEquals(true, versions[0].workEffectiveHidden)
        assertEquals(true, versions[0].effectiveHidden)
        assertEquals("tag", versions[0].hiddenReason)
        assertEquals(true, versions[0].collected)
        assertFalse(versions[0].ownsSource)
        assertTrue(versions[0].readable)
        assertTrue(versions[0].maintainable)

        assertEquals(false, versions[1].collected)
        assertTrue(versions[1].ownsSource)
        assertFalse(versions[1].readable)
        assertFalse(versions[1].maintainable)
    }

    @Test
    fun `reader read status defaults to idle and maps known raw values`() {
        assertEquals(ReaderReadStatus.IDLE, ReaderReadStatus.fromRaw(null))
        assertEquals(ReaderReadStatus.IDLE, ReaderReadStatus.fromRaw("unknown"))
        assertEquals(ReaderReadStatus.WISHLIST, ReaderReadStatus.fromRaw("wishlist"))
        assertEquals(ReaderReadStatus.IDLE, ReaderReadStatus.fromRaw("idle"))
        assertEquals(ReaderReadStatus.READING, ReaderReadStatus.fromRaw("reading"))
        assertEquals(ReaderReadStatus.FINISHED, ReaderReadStatus.fromRaw("finished"))
        assertEquals(ReaderReadStatus.ABANDONED, ReaderReadStatus.fromRaw("abandoned"))
    }

    @Test
    fun `normalizes valid http and https server URLs and rejects invalid ones`() {
        assertEquals("https://books.example.com/", BookDockServer.normalizeBaseUrl("  https://books.example.com  ").toString())
        assertEquals("http://10.0.2.2:18423/", BookDockServer.normalizeBaseUrl("http://10.0.2.2:18423").toString())

        assertThrows(ServerException.InvalidAddress::class.java) {
            BookDockServer.normalizeBaseUrl("ftp://books.example.com")
        }
        assertThrows(ServerException.InvalidAddress::class.java) {
            BookDockServer.normalizeBaseUrl("https://user:pass@books.example.com")
        }
        assertThrows(ServerException.InvalidAddress::class.java) {
            BookDockServer.normalizeBaseUrl("https://books.example.com?foo=bar")
        }
        assertThrows(ServerException.InvalidAddress::class.java) {
            BookDockServer.normalizeBaseUrl("https://books.example.com#frag")
        }
    }

    @Test
    fun `progress restore forwards fractions and revision fallback without stringifying null CFIs`() {
        val legacy = BookDockServer.parseProgress(JSONObject("""{"fraction":0.6,"cfi":null,"contentCfi":null}"""))
        assertNull(legacy.effectiveCfi)
        assertEquals(60.0, legacy.toRestoreJson().getDouble("percent"), 0.001)

        val server = JSONObject(
            """{"progressRevisionId":"old","locationAvailable":false,
                "positionAnchor":{"revisionId":"old","cfi":"epubcfi(/6/2)"},
                "positionFallback":{"revisionId":"new","cfi":"epubcfi(/6/4)"}}
            """.trimIndent(),
        )
        val restored = BookDockServer.parseProgress(BookDockServer.parseProgress(server).toRestoreJson())
        assertFalse(restored.locationAvailable)
        assertEquals("old", restored.revisionId)
        assertEquals(ReadingPositionAnchor("old", "epubcfi(/6/2)"), restored.positionAnchor)
        assertEquals(ReadingPositionAnchor("new", "epubcfi(/6/4)"), restored.positionFallback)
    }

    @Test
    fun `classifies reading sync failures identically to reading-sync-failures json`() {
        assertEquals(
            ReadingSyncFailureKind.PROGRESS_CONFLICT,
            RemoteReadingStore.classifySyncFailure(ServerException.Api(409, "READING_PROGRESS_CONFLICT", null)),
        )
        assertEquals(
            ReadingSyncFailureKind.REVISION_CHANGED,
            RemoteReadingStore.classifySyncFailure(ServerException.Api(409, "READER_REVISION_CHANGED", null)),
        )
        assertEquals(
            ReadingSyncFailureKind.PERMISSION,
            RemoteReadingStore.classifySyncFailure(ServerException.Api(403, "FORBIDDEN", null)),
        )
        assertEquals(
            ReadingSyncFailureKind.PERMISSION,
            RemoteReadingStore.classifySyncFailure(ServerException.Api(404, null, null)),
        )
        assertEquals(
            ReadingSyncFailureKind.REJECTED,
            RemoteReadingStore.classifySyncFailure(ServerException.Api(422, null, null)),
        )
        assertEquals(
            ReadingSyncFailureKind.TRANSIENT,
            RemoteReadingStore.classifySyncFailure(ServerException.Api(503, null, null)),
        )
        assertEquals(
            ReadingSyncFailureKind.TRANSIENT,
            RemoteReadingStore.classifySyncFailure(ServerException.Transport(RuntimeException("offline"))),
        )
    }

    @Test
    fun `morandi palette hash is deterministic and custom id overrides hash`() {
        val p1 = MorandiPalette.palette("book-123")
        val p2 = MorandiPalette.palette("book-123")
        assertEquals(p1.id, p2.id)
        assertEquals("sage", MorandiPalette.palette("book-123", customId = "sage").id)
    }

    private fun testServer(handler: Interceptor): BookDockServer {
        val account = ServerAccount("https://books.example.com", "user-1")
        return BookDockServer(
            baseUrl = account.instanceUrl.toHttpUrl(),
            saveSession = {},
            replaceSession = { _, _ -> },
            initialSession = ServerSession(account, "tok-1"),
            configureHttpClient = { addInterceptor(handler) },
        )
    }

    private fun jsonReply(chain: Interceptor.Chain, code: Int, body: String): Response =
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("OK")
            .header("Content-Type", "application/json")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    @Test
    fun `metadata lookup endpoints use integrations paths and GET cover without rate-limited POST`() = runBlocking {
        val recorded = mutableListOf<String>()
        val server = testServer { chain ->
            val req = chain.request()
            recorded += "${req.method} ${req.url.encodedPath}${req.url.encodedQuery?.let { "?$it" }.orEmpty()}"
            when (req.url.encodedPath) {
                "/api/v1/integrations/metadata-lookup/config" ->
                    jsonReply(chain, 200, """{"data":{"googlebooks":true,"weread":false}}""")
                "/api/v1/integrations/personal-sources" ->
                    jsonReply(chain, 200, """{"data":[{"sourceId":"src-1","name":"My Source","hasDetail":true}]}""")
                "/api/v1/integrations/metadata-lookup/search" ->
                    jsonReply(chain, 200, """{"data":[{"id":"c1","title":"Book","provider":"douban"}]}""")
                "/api/v1/integrations/metadata-lookup/detail" ->
                    jsonReply(chain, 200, """{"data":{"id":"c1","title":"Book","provider":"douban"}}""")
                "/api/v1/integrations/metadata-lookup/cover" -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "image/jpeg")
                    .body(byteArrayOf(1, 2, 3).toResponseBody("image/jpeg".toMediaType()))
                    .build()
                else -> throw AssertionError("Unexpected route: ${req.method} ${req.url}")
            }
        }

        val config = server.metadataConfiguration()
        assertTrue(config.googlebooks)
        assertFalse(config.weread)
        val sources = server.metadataSources()
        assertEquals(listOf("personal:src-1"), sources.map { it.id })
        assertEquals(1, server.searchMetadata("douban", "test").size)
        assertEquals("c1", server.metadataDetail("douban", "c1")?.id)
        assertEquals(3, server.metadataCover("douban", "https://img.example/a.jpg").size)
        assertTrue(recorded.last().startsWith("GET /api/v1/integrations/metadata-lookup/cover?"))
    }

    @Test
    fun malformedSharedReceiptsCannotReportSuccessfulWrites() = runBlocking {
        var response = "{}"
        val server = testServer { chain -> jsonReply(chain, 200, response) }
        suspend fun rejected(write: suspend () -> Any?) {
            assertTrue(runCatching { write() }.exceptionOrNull() is ServerException.InvalidResponse)
        }
        rejected { server.collectSharedVersion("lib", "link") }
        rejected { server.deleteSharedBook("lib", "work") }
        rejected { server.saveSharedWork("lib", "work", pinned = true) }
        response = """{"data":{"id":"other","versions":[]}}"""
        rejected { server.saveSharedWorkMetadata("lib", "work", JSONObject(), "link", JSONObject()) }
        response = """{"data":{"id":"work"}}"""
        rejected { server.saveSharedWork("lib", "work", hidden = true) }
        response = """{"data":{"alreadyExists":"false","trashed":1}}"""
        rejected { server.collectSharedVersion("lib", "link") }
        rejected { server.deleteSharedBook("lib", "work", "link") }
        response = """{"data":{}}"""
        assertFalse(server.collectSharedVersion("lib", "link"))
    }

    @Test
    fun sharedDefaultAndCollectionUseRelationshipIds() = runBlocking {
        val paths = mutableListOf<String>()
        val server = testServer { chain ->
            val request = chain.request()
            paths.add(request.url.encodedPath)
            if (paths.size == 1) {
                val buffer = Buffer()
                request.body!!.writeTo(buffer)
                val payload = JSONObject(buffer.readUtf8())
                assertEquals("link", payload.getJSONObject("work").getString("defaultVersionLinkId"))
                assertFalse(payload.has("versions"))
            }
            jsonReply(chain, 200, """{"data":{"id":"work","versions":[],"alreadyExists":true}}""")
        }
        server.saveSharedWorkMetadata("lib", "work", JSONObject().put("defaultVersionLinkId", "link"), "link", JSONObject())
        assertTrue(server.collectSharedVersion("lib", "link"))
        assertEquals(listOf("/api/v1/libraries/lib/books/work/save", "/api/v1/libraries/lib/versions/link/collect"), paths)
    }

    @Test
    fun `shared work metadata cover replacement uses cover colon versionLinkId multipart name`() = runBlocking {
        var capturedMultipart = ""
        val server = testServer { chain ->
            val buf = Buffer()
            chain.request().body?.writeTo(buf)
            capturedMultipart = buf.readUtf8()
            jsonReply(chain, 200, """{"data":{"id":"work-1","versions":[]},"undo":{"token":"u-1"}}""")
        }

        val res = server.saveSharedWorkMetadata(
            libraryId = "lib-1",
            workId = "work-1",
            workPatch = JSONObject(),
            versionLinkId = "vlink-42",
            versionPatch = JSONObject().put("title", "Updated"),
            coverChange = BookCoverChange.Replace(byteArrayOf(9, 8, 7), "image/jpeg", "jpg"),
        )
        assertEquals("u-1", res.undoToken)
        assertTrue(capturedMultipart.contains("""name="cover:vlink-42""""))
        assertFalse(capturedMultipart.contains("""name="cover_vlink-42""""))
    }

    @Test
    fun `moveBookToTrash uses DELETE books id with deleteUserData query and returns undo token`() = runBlocking {
        val requests = mutableListOf<String>()
        val server = testServer { chain ->
            val req = chain.request()
            requests += "${req.method} ${req.url.encodedPath}?${req.url.encodedQuery}"
            if (req.url.encodedPath == "/api/v1/books/collected-1") {
                jsonReply(chain, 200, """{"data":null}""")
            } else {
                jsonReply(chain, 200, """{"data":null,"undo":{"token":"undo-trash"}}""")
            }
        }

        assertNull(server.moveBookToTrash("collected-1", deleteReadingData = true))
        assertEquals("undo-trash", server.moveBookToTrash("personal-1", deleteReadingData = false))
        assertEquals(
            listOf(
                "DELETE /api/v1/books/collected-1?deleteUserData=true",
                "DELETE /api/v1/books/personal-1?deleteUserData=false",
            ),
            requests,
        )
    }

    @Test
    fun `private and shared metadata patches preserve unedited fields and enforce null semantics`() {
        val existingRaw = JSONObject()
            .put("subtitle", "Original Subtitle")
            .put("rights", "All rights reserved")
            .put("publisher", "Old Pub")
            .put("isbn", JSONObject.NULL)
            .toString()

        val privatePatch = AppViewModel.buildPrivateBookMetadataPatch(
            baseRawBookmetaJson = existingRaw,
            title = "New Title",
            authors = listOf("Author A"),
            metadata = DeviceBookMetadata(
                publisher = "",
                description = "Summary",
                series = "",
                seriesIndex = 3.0,
                subjects = emptyList(),
            ),
            isCollectedShared = false,
            descriptionChanged = true,
            coverPaletteId = null,
            updatePalette = true,
        )
        val bookmeta = privatePatch.getJSONObject("bookmeta")
        assertEquals("Original Subtitle", bookmeta.getString("subtitle"))
        assertEquals("All rights reserved", bookmeta.getString("rights"))
        assertEquals("Summary", bookmeta.getString("description"))
        assertFalse("Cleared fields must be omitted, not null", bookmeta.has("publisher"))
        assertFalse("Null fields must be omitted", bookmeta.has("isbn"))
        assertFalse("seriesIndex must be omitted when series is blank", bookmeta.has("seriesIndex"))
        assertFalse("Empty subjects must be omitted", bookmeta.has("subjects"))
        assertTrue(privatePatch.isNull("coverPaletteId"))

        val collectedPatch = AppViewModel.buildPrivateBookMetadataPatch(
            baseRawBookmetaJson = existingRaw,
            title = "Collected Title",
            authors = listOf("Author A"),
            metadata = DeviceBookMetadata(description = "   "),
            isCollectedShared = true,
            descriptionChanged = true,
            coverPaletteId = "sage",
            updatePalette = true,
        )
        assertFalse(collectedPatch.has("bookmeta"))
        assertFalse(collectedPatch.has("coverPaletteId"))
        assertTrue(collectedPatch.isNull("descriptionOverride"))

        val sharedPatch = AppViewModel.buildSharedVersionMetadataPatch(
            original = ServerBook(id = "s", format = "epub", title = "Old", versionName = "v1",
                rawBookmetaJson = existingRaw, publisher = "Original", series = "First", seriesIndex = 2.0),
            versionName = "v2",
            title = "Shared Title",
            authors = listOf("Author B"),
            metadata = DeviceBookMetadata(publisher = "", series = "", seriesIndex = 2.0),
        )
        val sharedMeta = sharedPatch.getJSONObject("meta")
        assertEquals("Original Subtitle", sharedMeta.getString("subtitle"))
        assertTrue("Shared cleared fields write explicit null to mask lower layers", sharedMeta.isNull("publisher"))
        assertTrue(sharedMeta.isNull("series"))
        assertTrue(sharedMeta.isNull("seriesIndex"))
    }

    @Test
    fun `resolveBookByStableId merges detail fields without letting stale detail overwrite newer readStatus`() {
        val base = ServerBook(
            id = "b1",
            title = "Book",
            format = "epub",
            kind = "shared",
            readStatus = "finished",
            updatedAtMs = 2_000L,
        )
        val staleDetail = ServerBook(
            id = "b1",
            title = "Book",
            format = "epub",
            kind = "shared",
            readStatus = "reading",
            source = "vlink-source-1",
            descriptionOverridden = true,
            rawBookmetaJson = """{"subtitle":"Sub"}""",
            updatedAtMs = 2_000L,
        )
        val state = AppUiState(
            serverBooks = listOf(base),
            serverBookDetails = mapOf("b1" to staleDetail),
        )
        val resolved = (state.resolveBookByStableId("server:b1") as LibraryBookItem.Server).book
        assertEquals("finished", resolved.readStatus)
        assertEquals("vlink-source-1", resolved.source)
        assertTrue(resolved.descriptionOverridden)
        assertEquals("""{"subtitle":"Sub"}""", resolved.rawBookmetaJson)

        val newerDetail = staleDetail.copy(readStatus = "abandoned", updatedAtMs = 3_000L)
        val resolvedNewer = (
            state.copy(serverBookDetails = mapOf("b1" to newerDetail))
                .resolveBookByStableId("server:b1") as LibraryBookItem.Server
            ).book
        assertEquals("abandoned", resolvedNewer.readStatus)
    }

    @Test
    fun `catalog cache round trips shared ownership and override flags`() {
        val dir = Files.createTempDirectory("catalog-sync-roundtrip").toFile()
        try {
            val sync = CatalogSync(dir)
            val account = ServerAccount("https://books.example.com", "u1")
            val book = ServerBook(
                id = "b1",
                title = "Collected",
                format = "epub",
                kind = "shared",
                libraryVersionLinkId = "link-1",
                workEffectiveHidden = true,
                collected = true,
                ownsSource = true,
                readable = false,
                maintainable = true,
                source = "src-link-1",
                descriptionOverridden = true,
                rawBookmetaJson = """{"subtitle":"Kept"}""",
            )
            sync.saveSnapshot(account, "lib-1", cursor = "c1", books = listOf(book))
            val loaded = sync.loadCachedBooks(account, "lib-1")!!.single()
            assertEquals(true, loaded.workEffectiveHidden)
            assertEquals(true, loaded.collected)
            assertTrue(loaded.ownsSource)
            assertFalse(loaded.readable)
            assertTrue(loaded.maintainable)
            assertEquals("src-link-1", loaded.source)
            assertTrue(loaded.descriptionOverridden)
            assertTrue(loaded.rawBookmetaJson?.contains("Kept") == true)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `exportBookFile toggles plain query parameter based on applyReplacements`() = runBlocking {
        val urls = mutableListOf<String>()
        val server = testServer { chain ->
            val req = chain.request()
            urls += "${req.url.encodedPath}?${req.url.encodedQuery}"
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/plain; charset=utf-8")
                .header("Content-Disposition", "attachment; filename*=UTF-8''sample.txt")
                .body("hello".toResponseBody("text/plain".toMediaType()))
                .build()
        }
        val book = ServerBook(id = "b-txt", title = "Sample", format = "txt")
        val tmpDir = Files.createTempDirectory("export-contract-test").toFile()
        try {
            server.exportBookFile(book, "txt", tmpDir.resolve("a.txt"), applyReplacements = false) {}
            server.exportBookFile(book, "txt", tmpDir.resolve("b.txt"), applyReplacements = true) {}
            val denied = runCatching {
                server.exportBookFile(book.copy(readable = false), "txt", tmpDir.resolve("denied.txt")) {}
            }.exceptionOrNull()
            assertTrue(denied is ServerException.Api)
            assertEquals(2, urls.size)
            assertTrue(urls[0].contains("plain=1"))
            assertFalse(urls[1].contains("plain=1"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `detectImageMimeType identifies png, webp, gif, and defaults to jpeg`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val webp = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0, 0x57, 0x45, 0x42, 0x50)
        val gif = byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61)
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        assertEquals("image/png", app.bookdock.android.ui.library.detectImageMimeType(png))
        assertEquals("png", app.bookdock.android.ui.library.detectImageExtension(png))
        assertEquals("image/webp", app.bookdock.android.ui.library.detectImageMimeType(webp))
        assertEquals("webp", app.bookdock.android.ui.library.detectImageExtension(webp))
        assertEquals("image/gif", app.bookdock.android.ui.library.detectImageMimeType(gif))
        assertEquals("gif", app.bookdock.android.ui.library.detectImageExtension(gif))
        assertEquals("image/jpeg", app.bookdock.android.ui.library.detectImageMimeType(jpg))
        assertEquals("jpg", app.bookdock.android.ui.library.detectImageExtension(jpg))
    }
}
