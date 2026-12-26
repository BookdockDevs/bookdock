package app.bookdock.android.model

import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.data.server.ServerException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ServerContractTest {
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
