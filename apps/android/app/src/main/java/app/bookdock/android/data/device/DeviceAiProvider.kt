package app.bookdock.android.data.device

import app.bookdock.android.model.DeviceAiConnection
import app.bookdock.android.model.ReaderAiConstants
import app.bookdock.android.model.ReaderAiMessage
import app.bookdock.android.model.ReaderServiceException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/**
 * Direct device-side AI provider client mirroring iOS `DeviceAIProvider.swift`.
 * Supports OpenAI-compatible, Anthropic, Gemini, and Ollama dialects with
 * destination-bound encrypted credentials, no redirects, and no cookies.
 */
class DeviceAiProvider(
    private val secretStore: SecretBlobStore,
    private val client: OkHttpClient = defaultClient(),
) {
    fun hasCredential(connection: DeviceAiConnection): Boolean =
        loadKey(connection) != null

    fun loadKey(connection: DeviceAiConnection): String? {
        val raw = secretStore.read(CREDENTIAL_SCOPE, connection.id) ?: return null
        val obj = runCatching { JSONObject(raw) }.getOrElse { throw ReaderServiceException.Unavailable() }
        val destination = obj.optString("destination", "")
        if (destination != connection.destination) {
            throw ReaderServiceException.Unavailable()
        }
        return obj.optString("key", "").takeIf { it.isNotEmpty() }
    }

    fun setCredential(secret: String?, connection: DeviceAiConnection) {
        if (secret.isNullOrEmpty()) {
            secretStore.clear(CREDENTIAL_SCOPE, connection.id)
            return
        }
        val scheme = connection.endpoint.toHttpUrlOrNull()?.scheme
        val bytes = secret.toByteArray(Charsets.UTF_8)
        if (scheme != "https" ||
            bytes.size > ReaderAiConstants.MAX_CREDENTIAL_BYTES ||
            bytes.any { (it.toInt() and 0xFF) !in 33..126 }
        ) {
            throw ReaderServiceException.InvalidInput()
        }
        val payload = JSONObject()
            .put("destination", connection.destination)
            .put("key", secret)
            .toString()
        secretStore.save(CREDENTIAL_SCOPE, connection.id, payload)
    }

    suspend fun discover(connection: DeviceAiConnection): List<String> {
        val (path, field) = when (connection.dialect) {
            DeviceAiConnection.Dialect.OPEN_AI -> "/models" to "id"
            DeviceAiConnection.Dialect.ANTHROPIC -> "/v1/models" to "id"
            DeviceAiConnection.Dialect.GEMINI -> "/v1beta/models" to "name"
            DeviceAiConnection.Dialect.OLLAMA -> "/api/tags" to "name"
        }
        val result = requestJson(connection, path, null)
        val array = when (connection.dialect) {
            DeviceAiConnection.Dialect.OPEN_AI, DeviceAiConnection.Dialect.ANTHROPIC -> result.optJSONArray("data")
            DeviceAiConnection.Dialect.GEMINI, DeviceAiConnection.Dialect.OLLAMA -> result.optJSONArray("models")
        } ?: throw ReaderServiceException.InvalidResponse()
        val seen = LinkedHashSet<String>()
        val limit = minOf(array.length(), 500)
        for (i in 0 until limit) {
            val item = array.optJSONObject(i) ?: continue
            var id = item.optString(field, "")
            if (id.isEmpty()) continue
            if (connection.dialect == DeviceAiConnection.Dialect.GEMINI) {
                val methods = item.optJSONArray("supportedGenerationMethods")
                val supportsGenerate = methods != null &&
                    (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                if (!supportsGenerate) continue
                if (id.startsWith("models/")) id = id.removePrefix("models/")
            }
            seen.add(id)
        }
        return seen.toList()
    }

    suspend fun chat(
        messages: List<ReaderAiMessage>,
        model: String,
        connection: DeviceAiConnection,
    ): String {
        val history = messages.map { message ->
            var content = message.content
            val ctx = message.context
            if (ctx != null) {
                val values = listOf(
                    "{SELTEXT}" to ctx.selection,
                    "{SELPARA}" to ctx.paragraph.orEmpty(),
                    "{CHAPTER}" to (ctx.chapterReferences?.firstOrNull()?.text.orEmpty()),
                )
                val map = values.toMap()
                val consumed = mutableSetOf<String>()
                content = SLOT_REGEX.replace(content) { match ->
                    val token = match.value
                    val replacement = map[token].orEmpty()
                    if (replacement.isNotEmpty()) {
                        consumed.add(token)
                        replacement
                    } else {
                        token
                    }
                }
                val extra = values.filter { (k, v) -> k !in consumed && v.isNotEmpty() }.map { it.second }
                if (extra.isNotEmpty()) {
                    content += "\n\nAttached book text:\n" + extra.joinToString("\n\n")
                }
            }
            message.role.rawValue to content
        }
        val output = when (connection.dialect) {
            DeviceAiConnection.Dialect.OPEN_AI -> {
                val body = JSONObject()
                    .put("model", model)
                    .put("stream", false)
                    .put("messages", JSONArray().apply {
                        history.forEach { (role, text) ->
                            put(JSONObject().put("role", role).put("content", text))
                        }
                    })
                val result = requestJson(connection, "/chat/completions", body)
                result.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content", "")
                    .orEmpty()
            }
            DeviceAiConnection.Dialect.ANTHROPIC -> {
                val body = JSONObject()
                    .put("model", model)
                    .put("max_tokens", 4096)
                    .put("messages", JSONArray().apply {
                        history.forEach { (role, text) ->
                            put(JSONObject().put("role", role).put("content", text))
                        }
                    })
                val result = requestJson(connection, "/v1/messages", body)
                val contentArr = result.optJSONArray("content")
                buildString {
                    if (contentArr != null) {
                        for (i in 0 until contentArr.length()) {
                            contentArr.optJSONObject(i)?.optString("text", "")?.let(::append)
                        }
                    }
                }
            }
            DeviceAiConnection.Dialect.GEMINI -> {
                val cleanModel = validateGeminiModelId(model)
                val contents = JSONArray().apply {
                    history.forEach { (role, text) ->
                        put(JSONObject()
                            .put("role", if (role == "assistant") "model" else "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", text))))
                    }
                }
                val result = requestJson(
                    connection,
                    "/v1beta/models/$cleanModel:generateContent",
                    JSONObject().put("contents", contents),
                )
                val parts = result.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                buildString {
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            parts.optJSONObject(i)?.optString("text", "")?.let(::append)
                        }
                    }
                }
            }
            DeviceAiConnection.Dialect.OLLAMA -> {
                val body = JSONObject()
                    .put("model", model)
                    .put("stream", false)
                    .put("messages", JSONArray().apply {
                        history.forEach { (role, text) ->
                            put(JSONObject().put("role", role).put("content", text))
                        }
                    })
                val result = requestJson(connection, "/api/chat", body)
                result.optJSONObject("message")?.optString("content", "").orEmpty()
            }
        }
        if (output.isBlank()) throw ReaderServiceException.InvalidResponse()
        return output.take(100_000)
    }

    suspend fun stream(
        connection: DeviceAiConnection,
        model: String,
        body: JSONObject,
        onEvent: suspend (String) -> Unit,
    ) {
        val path = when (connection.dialect) {
            DeviceAiConnection.Dialect.OPEN_AI -> "/chat/completions"
            DeviceAiConnection.Dialect.ANTHROPIC -> "/v1/messages"
            DeviceAiConnection.Dialect.OLLAMA -> "/api/chat"
            DeviceAiConnection.Dialect.GEMINI -> {
                val cleanModel = validateGeminiModelId(model)
                "/v1beta/models/$cleanModel:streamGenerateContent"
            }
        }
        val ndjson = connection.dialect == DeviceAiConnection.Dialect.OLLAMA
        val request = buildRequest(
            connection = connection,
            path = path,
            body = body,
            extraQuery = if (connection.dialect == DeviceAiConnection.Dialect.GEMINI) listOf("alt" to "sse") else emptyList(),
            accept = if (ndjson) "application/x-ndjson" else "text/event-stream",
        )
        val response = executeCall(request)
        response.use { res ->
            if (!res.isSuccessful) throw ReaderServiceException.Provider(res.code)
            val source = res.body?.charStream()?.buffered() ?: throw ReaderServiceException.InvalidResponse()
            withContext(Dispatchers.IO) {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readLine() ?: break
                    if (!ndjson && !line.startsWith("data:")) continue
                    val raw = (if (ndjson) line else line.removePrefix("data:")).trim()
                    if (raw == "[DONE]") break
                    if (raw.isNotEmpty()) {
                        onEvent(raw)
                    }
                }
            }
        }
    }

    /**
     * Streams a single-turn direct translation request for device AI models.
     */
    suspend fun streamTranslation(
        connection: DeviceAiConnection,
        model: String,
        text: String,
        targetLangLabel: String,
        onUpdate: suspend (String) -> Unit,
    ): String {
        val systemPrompt = "You are a literary translator. Translate the user's text into $targetLangLabel faithfully, preserving tone and proper nouns. Output only the translation."
        val body = when (connection.dialect) {
            DeviceAiConnection.Dialect.OPEN_AI -> JSONObject()
                .put("model", model)
                .put("stream", true)
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", text)))
            DeviceAiConnection.Dialect.ANTHROPIC -> JSONObject()
                .put("model", model)
                .put("max_tokens", 4096)
                .put("stream", true)
                .put("system", systemPrompt)
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "user").put("content", text)))
            DeviceAiConnection.Dialect.GEMINI -> JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                .put("contents", JSONArray().put(JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", text)))))
            DeviceAiConnection.Dialect.OLLAMA -> JSONObject()
                .put("model", model)
                .put("stream", true)
                .put("messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", text)))
        }
        val acc = StringBuilder()
        stream(connection, model, body) { raw ->
            val chunk = extractDeltaText(connection.dialect, raw)
            if (chunk.isNotEmpty()) {
                if (acc.length + chunk.length > 100_000) throw ReaderServiceException.InvalidResponse()
                acc.append(chunk)
                onUpdate(acc.toString())
            }
        }
        val result = acc.toString().trim()
        if (result.isEmpty()) throw ReaderServiceException.InvalidResponse()
        return result
    }

    internal fun buildRequest(
        connection: DeviceAiConnection,
        path: String,
        body: JSONObject?,
        extraQuery: List<Pair<String, String>> = emptyList(),
        accept: String = "application/json",
    ): Request {
        connection.validate()
        val parsed = connection.endpoint.toHttpUrlOrNull() ?: throw ReaderServiceException.InvalidInput()
        var base = parsed.encodedPath.trimEnd('/')
        var suffix = path
        when (connection.dialect) {
            DeviceAiConnection.Dialect.OPEN_AI -> {
                if (base.endsWith("/chat/completions")) {
                    base = base.removeSuffix("/chat/completions").trimEnd('/')
                }
                if (base.isEmpty()) base = "/v1"
            }
            DeviceAiConnection.Dialect.ANTHROPIC,
            DeviceAiConnection.Dialect.GEMINI,
            DeviceAiConnection.Dialect.OLLAMA -> {
                val version = path.split('/').firstOrNull { it.isNotEmpty() }?.let { "/$it" }.orEmpty()
                val candidates = if (connection.dialect == DeviceAiConnection.Dialect.GEMINI) {
                    listOf("/v1beta", "/v1")
                } else {
                    listOf(version)
                }
                if (version.isNotEmpty() && candidates.any { base.endsWith(it) }) {
                    suffix = path.removePrefix(version)
                }
            }
        }
        val urlBuilder: HttpUrl.Builder = parsed.newBuilder()
            .encodedPath(base + suffix)
            .query(null)
            .fragment(null)
        extraQuery.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
        val builder = Request.Builder()
            .url(urlBuilder.build())
            .header("Accept", accept)
        if (body != null) {
            builder.post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
        } else {
            builder.get()
        }
        val secret = loadKey(connection)
        when (connection.dialect) {
            DeviceAiConnection.Dialect.ANTHROPIC -> {
                if (secret == null) throw ReaderServiceException.Unavailable()
                builder.header("x-api-key", secret)
                builder.header("anthropic-version", "2023-06-01")
            }
            DeviceAiConnection.Dialect.GEMINI -> {
                if (secret == null) throw ReaderServiceException.Unavailable()
                builder.header("x-goog-api-key", secret)
            }
            DeviceAiConnection.Dialect.OPEN_AI, DeviceAiConnection.Dialect.OLLAMA -> {
                if (secret != null) builder.header("Authorization", "Bearer $secret")
            }
        }
        return builder.build()
    }

    private suspend fun requestJson(connection: DeviceAiConnection, path: String, body: JSONObject?): JSONObject {
        val request = buildRequest(connection, path, body)
        val response = executeCall(request)
        return response.use { res ->
            if (!res.isSuccessful) throw ReaderServiceException.Provider(res.code)
            val text = res.body?.string() ?: throw ReaderServiceException.InvalidResponse()
            runCatching { JSONObject(text) }.getOrElse { throw ReaderServiceException.InvalidResponse() }
        }
    }

    private suspend fun executeCall(request: Request): Response = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isCancelled) return
                    continuation.resumeWithException(if (call.isCanceled()) CancellationException("Cancelled") else e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    continuation.resume(response)
                }
            })
        }
    }

    private fun validateGeminiModelId(model: String): String {
        val id = model.removePrefix("models/")
        if (id.isEmpty() || id.any { c -> c !in '0'..'9' && c !in 'A'..'Z' && c !in 'a'..'z' && c != '-' && c != '.' && c != '_' }) {
            throw ReaderServiceException.InvalidInput()
        }
        return id
    }

    private fun extractDeltaText(dialect: DeviceAiConnection.Dialect, raw: String): String {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return ""
        return when (dialect) {
            DeviceAiConnection.Dialect.OPEN_AI ->
                obj.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("delta")
                    ?.optString("content", "")
                    .orEmpty()
            DeviceAiConnection.Dialect.ANTHROPIC ->
                if (obj.optString("type") == "content_block_delta") {
                    obj.optJSONObject("delta")?.optString("text", "").orEmpty()
                } else ""
            DeviceAiConnection.Dialect.GEMINI -> {
                val parts = obj.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                buildString {
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            parts.optJSONObject(i)?.optString("text", "")?.let(::append)
                        }
                    }
                }
            }
            DeviceAiConnection.Dialect.OLLAMA ->
                obj.optJSONObject("message")?.optString("content", "").orEmpty()
        }
    }

    companion object {
        const val CREDENTIAL_SCOPE = "bookdock.device-ai"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SLOT_REGEX = Regex("""\{SELTEXT\}|\{SELPARA\}|\{CHAPTER\}""")

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .build()
    }
}
