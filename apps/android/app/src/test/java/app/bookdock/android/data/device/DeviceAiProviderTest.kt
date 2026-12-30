package app.bookdock.android.data.device

import app.bookdock.android.model.DeviceAiConnection
import app.bookdock.android.model.ReaderAiMessage
import app.bookdock.android.model.ReaderServiceException
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class InMemorySecretStore : SecretBlobStore {
    private val map = mutableMapOf<String, String>()
    override fun read(scope: String, id: String): String? = map["$scope|$id"]
    override fun save(scope: String, id: String, value: String) {
        map["$scope|$id"] = value
    }
    override fun clear(scope: String, id: String?) {
        if (id != null) map.remove("$scope|$id")
        else map.keys.removeAll { it.startsWith("$scope|") }
    }
}

class DeviceAiProviderTest {
    private fun fakeClient(handler: (okhttp3.Request) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val (code, body) = handler(req)
                val contentType = if (body.startsWith("data:")) "text/event-stream" else "application/json"
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "ERR")
                    .body(body.toResponseBody(contentType.toMediaType()))
                    .build()
            })
            .build()

    @Test
    fun credentialRequiresHttpsAndBindsDestination() {
        val secrets = InMemorySecretStore()
        val provider = DeviceAiProvider(secrets)
        val httpConn = DeviceAiConnection(
            id = "c1",
            name = "Ollama",
            dialect = DeviceAiConnection.Dialect.OLLAMA,
            endpoint = "http://localhost:11434",
        )
        var threw = false
        try {
            provider.setCredential("sk-test", httpConn)
        } catch (_: ReaderServiceException.InvalidInput) {
            threw = true
        }
        assertTrue(threw)

        val httpsConn = DeviceAiConnection(
            id = "c2",
            name = "OpenAI",
            dialect = DeviceAiConnection.Dialect.OPEN_AI,
            endpoint = "https://api.openai.com/v1",
        )
        provider.setCredential("sk-secret", httpsConn)
        assertTrue(provider.hasCredential(httpsConn))
        assertEquals("sk-secret", provider.loadKey(httpsConn))

        val mutated = httpsConn.copy(endpoint = "https://evil.example.com/v1")
        var destinationMismatch = false
        try {
            provider.loadKey(mutated)
        } catch (_: ReaderServiceException.Unavailable) {
            destinationMismatch = true
        }
        assertTrue(destinationMismatch)

        provider.setCredential(null, httpsConn)
        assertFalse(provider.hasCredential(httpsConn))
        assertNull(provider.loadKey(httpsConn))
    }

    @Test
    fun buildRequestNormalizesBasePathsAndAuthHeaders() {
        val secrets = InMemorySecretStore()
        val provider = DeviceAiProvider(secrets)

        val openai = DeviceAiConnection(
            id = "o1",
            name = "OpenAI",
            dialect = DeviceAiConnection.Dialect.OPEN_AI,
            endpoint = "https://api.example.com/v1/chat/completions",
        )
        provider.setCredential("sk-openai", openai)
        val oReq = provider.buildRequest(openai, "/chat/completions", JSONObject().put("model", "gpt-4o"))
        assertEquals("https://api.example.com/v1/chat/completions", oReq.url.toString())
        assertEquals("Bearer sk-openai", oReq.header("Authorization"))

        val anthropic = DeviceAiConnection(
            id = "a1",
            name = "Claude",
            dialect = DeviceAiConnection.Dialect.ANTHROPIC,
            endpoint = "https://api.anthropic.com/v1",
        )
        provider.setCredential("sk-ant", anthropic)
        val aReq = provider.buildRequest(anthropic, "/v1/messages", JSONObject().put("model", "claude"))
        assertEquals("https://api.anthropic.com/v1/messages", aReq.url.toString())
        assertEquals("sk-ant", aReq.header("x-api-key"))
        assertEquals("2023-06-01", aReq.header("anthropic-version"))

        val gemini = DeviceAiConnection(
            id = "g1",
            name = "Gemini",
            dialect = DeviceAiConnection.Dialect.GEMINI,
            endpoint = "https://generativelanguage.googleapis.com/v1beta",
        )
        provider.setCredential("sk-gem", gemini)
        val gReq = provider.buildRequest(
            gemini,
            "/v1beta/models/gemini-2.5-flash:streamGenerateContent",
            JSONObject(),
            extraQuery = listOf("alt" to "sse"),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:streamGenerateContent?alt=sse",
            gReq.url.toString(),
        )
        assertEquals("sk-gem", gReq.header("x-goog-api-key"))
    }

    @Test
    fun discoverFiltersGeminiGenerateContentAndDeduplicates() = runBlocking {
        val secrets = InMemorySecretStore()
        val conn = DeviceAiConnection(
            id = "g1",
            name = "Gemini",
            dialect = DeviceAiConnection.Dialect.GEMINI,
            endpoint = "https://generativelanguage.googleapis.com",
        )
        val client = fakeClient {
            200 to """
                {"models":[
                  {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},
                  {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},
                  {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]}
                ]}
            """.trimIndent()
        }
        val provider = DeviceAiProvider(secrets, client)
        provider.setCredential("sk-gem", conn)
        val models = provider.discover(conn)
        assertEquals(listOf("gemini-2.5-flash"), models)
    }

    @Test
    fun streamTranslationParsesOpenAiSseDeltas() = runBlocking {
        val secrets = InMemorySecretStore()
        val conn = DeviceAiConnection(
            id = "o1",
            name = "OpenAI",
            dialect = DeviceAiConnection.Dialect.OPEN_AI,
            endpoint = "https://api.openai.com/v1",
        )
        val sse = listOf(
            """data: {"choices":[{"delta":{"content":"你好"}}]}""",
            "",
            """data: {"choices":[{"delta":{"content":"世界"}}]}""",
            "data: [DONE]",
        ).joinToString("\n")
        val client = fakeClient { 200 to sse }
        val provider = DeviceAiProvider(secrets, client)
        provider.setCredential("sk-ok", conn)
        val updates = mutableListOf<String>()
        val result = provider.streamTranslation(conn, "gpt-4o", "Hello world", "简体中文") {
            updates.add(it)
        }
        assertEquals("你好世界", result)
        assertEquals(listOf("你好", "你好世界"), updates)
    }

    @Test
    fun chatExpandsSlotsOnceAndAppendsUnconsumedContext() = runBlocking {
        val secrets = InMemorySecretStore()
        val conn = DeviceAiConnection(
            id = "o1",
            name = "OpenAI",
            dialect = DeviceAiConnection.Dialect.OPEN_AI,
            endpoint = "https://api.openai.com/v1",
        )
        var sentBody = ""
        val client = fakeClient { req ->
            val buf = okio.Buffer()
            req.body?.writeTo(buf)
            sentBody = buf.readUtf8()
            200 to """{"choices":[{"message":{"content":"OK"}}]}"""
        }
        val provider = DeviceAiProvider(secrets, client)
        provider.setCredential("sk-ok", conn)
        val msg = ReaderAiMessage(
            role = ReaderAiMessage.Role.USER,
            content = "解释：{SELTEXT}",
            context = app.bookdock.android.model.ReaderAiContext.build(
                selectionCfi = "epubcfi(/6/2)",
                selectionText = "道可道",
                paragraph = "道可道，非常道。",
            ),
        )
        val out = provider.chat(listOf(msg), "gpt-4o", conn)
        assertEquals("OK", out)
        val content = JSONObject(sentBody).getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(content.contains("解释：道可道"))
        assertTrue(content.contains("道可道，非常道。"))
    }
}
