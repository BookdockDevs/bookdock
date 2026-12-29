package app.bookdock.android.model

import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.data.server.ServerException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerContractTest {
    @Test
    fun `shared work versions retain distinct work link and publication identifiers`() {
        val work = JSONObject(
            """{"id":"work","title":"Work","categoryPath":["History"],"versions":[
                {"id":"first-link","bookVersionId":"first-book","format":"epub","status":"published",
                 "effective":{"title":"Edition A","coverKey":"cover-a","bookmeta":{"series":"Series","subjects":["History",null," "]}}},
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
}
