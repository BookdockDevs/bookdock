package app.bookdock.android.data.server

import app.bookdock.android.model.ReaderThemeLibraryHelper
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerSession
import app.bookdock.android.model.ThemeUploads
import java.io.File
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookDockServerThemeTest {

    private val account = ServerAccount("https://example.test", "user-1")

    private fun serverWith(handler: (Request) -> Response): BookDockServer {
        val session = ServerSession(account, "tok-1", System.currentTimeMillis() + 3_600_000L)
        return BookDockServer(
            baseUrl = "https://example.test".toHttpUrl(),
            saveSession = {},
            replaceSession = { _, _ -> },
            initialSession = session,
            configureHttpClient = {
                addInterceptor { chain -> handler(chain.request()) }
            },
        )
    }

    private fun jsonResponse(request: Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code < 400) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    @Test
    fun editAccountThemesRetriesOn409AndSucceeds() = runTest {
        var puts = 0
        val received = mutableListOf<JSONObject>()
        val server = serverWith { req ->
            when {
                req.method == "GET" && req.url.encodedPath == "/api/v1/settings" -> {
                    val raw = if (puts == 0) "null" else JSONObject.quote(ReaderThemeLibraryHelper.emptyLibrary().toString())
                    jsonResponse(req, 200, """{"data":{"customThemes":$raw}}""")
                }
                req.method == "PUT" && req.url.encodedPath == "/api/v1/settings" -> {
                    val buf = Buffer()
                    req.body!!.writeTo(buf)
                    val obj = JSONObject(buf.readUtf8())
                    received.add(obj)
                    puts++
                    if (puts == 1) {
                        jsonResponse(req, 409, """{"error":{"code":"CONFLICT","message":"conflict"}}""")
                    } else {
                        jsonResponse(req, 200, """{"data":{"customThemes":${JSONObject.quote(obj.getString("customThemes"))}}}""")
                    }
                }
                else -> error("Unexpected request: ${req.method} ${req.url}")
            }
        }

        val uploads = ThemeUploads(account).apply { ids.add("asset-1") }
        val result = server.editAccountThemes(expectedAccount = account, uploads = uploads) { lib ->
            lib.getJSONArray("css").put(JSONObject().put("id", "c1").put("name", "Style"))
        }
        assertEquals(2, puts)
        assertTrue(received[0].isNull("expectedCustomThemes"))
        assertFalse(received[1].isNull("expectedCustomThemes"))
        assertFalse(uploads.canRollback)
        assertTrue(result.contains("\"c1\""))
    }

    @Test(expected = ServerException.ThemePublicationUnsupported::class)
    fun editAccountThemesPublishingThrowsUnsupportedOn404() = runTest {
        val server = serverWith { req ->
            when {
                req.method == "GET" && req.url.encodedPath == "/api/v1/settings" ->
                    jsonResponse(req, 200, """{"data":{"customThemes":null}}""")
                req.method == "POST" && req.url.encodedPath == "/api/v1/reading-themes/instance/publish" ->
                    jsonResponse(req, 404, """{"error":{"code":"NOT_FOUND","message":"missing"}}""")
                else -> error("Unexpected request: ${req.method} ${req.url}")
            }
        }
        server.editAccountThemes(
            expectedAccount = account,
            publishing = JSONObject().put("items", JSONArray()).put("assetIds", JSONArray()),
        ) {}
    }

    @Test
    fun updateThemeOrderReordersMatchingSubsetOnly() = runTest {
        val initial = ReaderThemeLibraryHelper.emptyLibrary().put(
            "css",
            JSONArray()
                .put(JSONObject().put("id", "c1").put("name", "One"))
                .put(JSONObject().put("id", "c2").put("name", "Two"))
                .put(JSONObject().put("id", "c3").put("name", "Three")),
        ).toString()
        var saved: String? = null
        val server = serverWith { req ->
            when {
                req.method == "GET" && req.url.encodedPath == "/api/v1/settings" ->
                    jsonResponse(req, 200, """{"data":{"customThemes":${JSONObject.quote(initial)}}}""")
                req.method == "PUT" && req.url.encodedPath == "/api/v1/settings" -> {
                    val buf = Buffer()
                    req.body!!.writeTo(buf)
                    saved = JSONObject(buf.readUtf8()).getString("customThemes")
                    jsonResponse(req, 200, """{"data":{"customThemes":${JSONObject.quote(saved)}}}""")
                }
                else -> error("Unexpected request: ${req.method} ${req.url}")
            }
        }
        server.updateThemeOrder("css", listOf("c3", "c1"), account)
        val out = JSONObject(saved!!).getJSONArray("css")
        val ids = (0 until out.length()).map { out.getJSONObject(it).getString("id") }
        assertEquals(listOf("c3", "c2", "c1"), ids)
    }

    @Test
    fun themeAssetUploadAndInstanceMutationsHitExpectedEndpoints() = runTest {
        val calls = mutableListOf<String>()
        val server = serverWith { req ->
            calls.add("${req.method} ${req.url.encodedPath}")
            when {
                req.method == "POST" && req.url.encodedPath == "/api/v1/reading-themes/assets" ->
                    jsonResponse(req, 201, """{"data":{"assetId":"img-1","fileName":"a.png","mime":"image/png","size":4}}""")
                req.method == "DELETE" && req.url.encodedPath == "/api/v1/reading-themes/assets/img-1" ->
                    jsonResponse(req, 200, """{"data":{}}""")
                req.method == "POST" && req.url.encodedPath == "/api/v1/reading-themes/instance" ->
                    jsonResponse(req, 200, """{"data":{}}""")
                req.method == "DELETE" && req.url.encodedPath == "/api/v1/reading-themes/instance/css/c-1" ->
                    jsonResponse(req, 200, """{"data":{}}""")
                else -> error("Unexpected request: ${req.method} ${req.url}")
            }
        }
        val tmp = File.createTempFile("asset-", ".png")
        try {
            tmp.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertEquals("img-1", server.uploadThemeAsset(tmp, "image/png", "img-1", "a.png"))
            server.deleteThemeAsset("img-1")
            server.publishInstanceThemes(listOf(JSONObject().put("kind", "css").put("itemId", "c-1").put("payload", JSONObject())))
            server.deleteInstanceThemeItem("css", "c-1")
        } finally {
            tmp.delete()
        }
        assertEquals(
            listOf(
                "POST /api/v1/reading-themes/assets",
                "DELETE /api/v1/reading-themes/assets/img-1",
                "POST /api/v1/reading-themes/instance",
                "DELETE /api/v1/reading-themes/instance/css/c-1",
            ),
            calls,
        )
    }
}
