package app.bookdock.android.data.server

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerSession

class PublicationSearchTest {
    private val account = ServerAccount("https://bookdock.example", "reader-1")

    private fun server(
        onUnauthorized: (BookDockServer, ServerAccount) -> Unit = { _, _ -> },
        configure: OkHttpClient.Builder.() -> Unit,
    ): BookDockServer = BookDockServer(
        baseUrl = BookDockServer.normalizeBaseUrl(account.instanceUrl),
        saveSession = {},
        replaceSession = { _, _ -> },
        initialSession = ServerSession(account, "token-1"),
        onUnauthorized = onUnauthorized,
        configureHttpClient = configure,
    )

    @Test
    fun `streams NDJSON events until terminal and attaches revisionId`() = runBlocking {
        var sentBody: JSONObject? = null
        val received = mutableListOf<String>()
        val client = server {
            addInterceptor { chain ->
                val req = chain.request()
                assertEquals("POST", req.method)
                assertEquals("/api/v1/books/book-1/reader/search", req.url.encodedPath)
                sentBody = JSONObject(Buffer().also { req.body!!.writeTo(it) }.readUtf8())
                val ndjson = listOf(
                    """{"type":"batch","revisionId":"rev-1","scanned":1,"total":2,"hits":[{"sectionIndex":0,"start":1,"end":3,"excerpt":{"pre":"a","match":"bc","post":"d"}}]}""",
                    """{"type":"terminal","revisionId":"rev-1","status":"complete","scanned":2,"total":2}""",
                ).joinToString("\n")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/x-ndjson")
                    .body(ndjson.toResponseBody("application/x-ndjson".toMediaType()))
                    .build()
            }
        }

        val streamed = client.searchPublication(
            bookId = "book-1",
            revisionId = "rev-1",
            parameters = JSONObject().put("query", "bc"),
            onEventLine = { received += it },
        )

        assertTrue(streamed)
        assertEquals("rev-1", sentBody?.getString("revisionId"))
        assertEquals("bc", sentBody?.getString("query"))
        assertEquals(2, received.size)
        assertEquals("batch", JSONObject(received[0]).getString("type"))
        assertEquals("terminal", JSONObject(received[1]).getString("type"))
    }

    @Test
    fun `plain 404 from older server returns false for local fallback`() = runBlocking {
        val client = server {
            addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .header("Content-Type", "text/plain")
                    .body("Not Found".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
        }

        val streamed = client.searchPublication(
            bookId = "book-1",
            revisionId = "rev-1",
            parameters = JSONObject().put("query", "test"),
            onEventLine = {},
        )

        assertFalse(streamed)
    }

    @Test
    fun `mismatched revisionId in stream event throws conflict error`() = runBlocking {
        val client = server {
            addInterceptor { chain ->
                val line = """{"type":"batch","revisionId":"rev-other","scanned":1,"total":1,"hits":[]}"""
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "application/x-ndjson")
                    .body(line.toResponseBody("application/x-ndjson".toMediaType()))
                    .build()
            }
        }

        try {
            client.searchPublication(
                bookId = "book-1",
                revisionId = "rev-1",
                parameters = JSONObject().put("query", "test"),
                onEventLine = {},
            )
            fail("Expected revision mismatch error")
        } catch (e: ServerException.Api) {
            assertEquals(409, e.httpStatus)
            assertEquals("REVISION_CHANGED", e.code)
        }
    }

    @Test
    fun `401 response invalidates active session`() = runBlocking {
        var unauthorizedAccount: ServerAccount? = null
        val client = server(onUnauthorized = { _, acc -> unauthorizedAccount = acc }) {
            addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("Unauthorized")
                    .header("Content-Type", "application/json")
                    .body("""{"error":{"code":"UNAUTHORIZED","message":"expired"}}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }

        try {
            client.searchPublication(
                bookId = "book-1",
                revisionId = "rev-1",
                parameters = JSONObject().put("query", "test"),
                onEventLine = {},
            )
            fail("Expected 401 error")
        } catch (e: ServerException.Api) {
            assertEquals(401, e.httpStatus)
        }
        assertEquals(account, unauthorizedAccount)
    }
}
