package app.bookdock.android.data.device

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.bookdock.android.model.DictionaryFailure
import app.bookdock.android.model.DictionaryResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Abstraction over server-backed dictionary resource fetching used by [DictionarySource].
 */
fun interface DictionaryRemoteResourceFetcher {
    suspend fun fetchResource(id: String, key: String): ByteArray
}

/**
 * Mirrors iOS `DictionarySource`: reads either local bundle files or remote account dictionary resources.
 */
data class DictionarySource(
    val files: List<File> = emptyList(),
    val remoteFetcher: DictionaryRemoteResourceFetcher? = null,
    val remoteId: String? = null,
) {
    suspend fun resource(key: String): ByteArray {
        val keyBytes = key.toByteArray(Charsets.UTF_8).size
        if (key.isEmpty() || keyBytes > MAX_RESOURCE_KEY_BYTES) {
            throw DictionaryFailure.Invalid("invalid resource key")
        }
        val fetcher = remoteFetcher
        val id = remoteId
        if (fetcher != null && id != null) {
            val data = fetcher.fetchResource(id, key)
            if (data.size > MAX_REMOTE_RESOURCE_BYTES) throw DictionaryFailure.TooLarge()
            return data
        }
        val css = files.firstOrNull {
            it.name == key && it.extension.equals("css", ignoreCase = true)
        }
        if (css != null) {
            return readRange(css, offset = 0L, length = MAX_CSS_BYTES + 1, exact = false)
        }
        throw DictionaryFailure.Unavailable()
    }

    companion object {
        const val MAX_RESOURCE_KEY_BYTES = 2048
        const val MAX_REMOTE_RESOURCE_BYTES = 32 * 1024 * 1024
        const val MAX_CSS_BYTES = 2_000_000
        const val MAX_RANGE_CHUNK_BYTES = 512 * 1024

        suspend fun readRange(file: File, offset: Long, length: Int, exact: Boolean = true): ByteArray =
            withContext(Dispatchers.IO) {
                if (offset < 0L || length <= 0) throw DictionaryFailure.Invalid("invalid range")
                val buffer = ByteArray(length)
                val readTotal = RandomAccessFile(file, "r").use { raf ->
                    if (offset > raf.length()) {
                        0
                    } else {
                        raf.seek(offset)
                        var total = 0
                        while (total < length) {
                            val n = raf.read(buffer, total, length - total)
                            if (n <= 0) break
                            total += n
                        }
                        total
                    }
                }
                if (exact) {
                    if (readTotal != length) throw DictionaryFailure.Invalid("short read")
                    buffer
                } else {
                    if (readTotal >= length) throw DictionaryFailure.TooLarge()
                    buffer.copyOf(readTotal)
                }
            }
    }
}

/**
 * Pure-JVM runner interface for `native-dictionary.js` operations.
 */
interface DictionaryEngineRunner {
    suspend fun runRaw(type: String, arguments: JSONObject = JSONObject()): String
    suspend fun resource(key: String): ByteArray
    suspend fun direct(
        ruleJson: JSONObject,
        word: String,
        instanceHost: String?,
        fallback: (String?) -> Unit,
    ): DictionaryResult
}

/**
 * Hardened HTTP client for direct device-side online dictionary lookups.
 * Mirrors iOS `DictionaryEngine.direct(...)`:
 * - No cookies, no cache, no redirects.
 * - Rejects non-HTTPS targets and requests pointing at the current Bookdock instance host.
 * - Enforces 10s timeout and `< 2_000_000` byte response body limit.
 */
class DictionaryDirectClient(
    private val httpClient: OkHttpClient = defaultClient(),
) {
    data class Plan(
        val method: String?,
        val headers: Map<String, String>,
        val url: String?,
        val body: String?,
        val externalUrl: String?,
        val extractJson: JSONObject?,
    ) {
        companion object {
            fun fromJson(obj: JSONObject): Plan {
                val req = obj.optJSONObject("request")
                val headersObj = req?.optJSONObject("headers")
                val headers = mutableMapOf<String, String>()
                if (headersObj != null) {
                    val keys = headersObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = headersObj.optString(k, "")
                        if (v.isNotEmpty()) headers[k] = v
                    }
                }
                return Plan(
                    method = req?.optString("method", "")?.takeIf { it.isNotEmpty() },
                    headers = headers,
                    url = obj.dictOptStringOrNull("url"),
                    body = obj.dictOptStringOrNull("body"),
                    externalUrl = obj.dictOptStringOrNull("externalUrl"),
                    extractJson = obj.optJSONObject("extract"),
                )
            }
        }
    }

    suspend fun execute(
        plan: Plan,
        instanceHost: String?,
        fallback: (String?) -> Unit,
        extract: suspend (bodyBytes: ByteArray, charset: String, extractRule: JSONObject) -> DictionaryResult,
    ): DictionaryResult {
        fallback(plan.externalUrl)
        val rawUrl = plan.url
        val method = plan.method
        val extractRule = plan.extractJson
        if (rawUrl == null || method == null || extractRule == null) {
            return DictionaryResult(externalUrl = plan.externalUrl)
        }
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: throw DictionaryFailure.Invalid("invalid url")
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank()) {
            throw DictionaryFailure.Invalid("https required")
        }
        if (!instanceHost.isNullOrBlank() && uri.host.equals(instanceHost, ignoreCase = true)) {
            throw DictionaryFailure.Invalid("cannot query instance host")
        }
        val reqBuilder = Request.Builder().url(rawUrl)
        plan.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        if (plan.body != null) {
            reqBuilder.method(method, plan.body.toRequestBody(FORM_MEDIA_TYPE))
        } else {
            reqBuilder.method(method, if (method == "POST") ByteArray(0).toRequestBody(null) else null)
        }
        val (bytes, charset) = withContext(Dispatchers.IO) {
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) throw DictionaryFailure.Unavailable()
                val body = response.body ?: throw DictionaryFailure.Unavailable()
                val detectedCharset = body.contentType()?.charset()?.name().orEmpty()
                val stream = body.byteStream()
                val out = ByteArrayOutputStream(8192)
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = stream.read(chunk)
                    if (read <= 0) break
                    if (total + read >= MAX_DIRECT_BODY_BYTES) {
                        throw DictionaryFailure.TooLarge()
                    }
                    out.write(chunk, 0, read)
                    total += read
                }
                out.toByteArray() to detectedCharset
            }
        }
        val result = extract(bytes, charset, extractRule)
        return result.copy(externalUrl = plan.externalUrl)
    }

    companion object {
        const val MAX_DIRECT_BODY_BYTES = 2_000_000
        private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * Lazily-initialized offscreen WebView wrapper around `assets/reader/native-dictionary.js`
 * (`globalThis.BookDockDictionary`), mirroring iOS `DictionaryEngine.swift` and Android `NativeDomainBridge.kt`.
 *
 * Injects a minimal `window.webkit.messageHandlers.dictionary` shim before loading `native-dictionary.js`
 * so the shared JS bundle runs unmodified on Android WebView.
 */
class DictionaryEngine(
    context: Context,
    val source: DictionarySource = DictionarySource(),
    private val directClient: DictionaryDirectClient = DictionaryDirectClient(),
) : DictionaryEngineRunner {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seq = AtomicLong(0L)
    private var webView: WebView? = null
    private var ready: CompletableDeferred<Unit>? = null
    private var activeRuns = 0
    private var idleJob: Job? = null
    private val pendingRuns = mutableMapOf<Long, CompletableDeferred<String>>()

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureWebView(): WebView = withContext(Dispatchers.Main) {
        idleJob?.cancel()
        idleJob = null
        webView?.let { existing ->
            ready?.await()
            return@withContext existing
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            throw DictionaryFailure.Unavailable()
        }
        val loaded = CompletableDeferred<Unit>()
        ready = loaded
        val view = WebView(appContext)
        view.settings.javaScriptEnabled = true
        view.settings.allowFileAccess = false
        view.settings.allowContentAccess = false
        view.settings.domStorageEnabled = false
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse {
                val uri = request.url
                if (uri.scheme == "https" && uri.host == HOST) {
                    when (uri.path) {
                        "/index.html" -> {
                            val bytes = INDEX_HTML.toByteArray(StandardCharsets.UTF_8)
                            return WebResourceResponse("text/html", "UTF-8", 200, "OK", emptyMap(), ByteArrayInputStream(bytes))
                        }
                        "/shim.js" -> {
                            val bytes = SHIM_JS.toByteArray(StandardCharsets.UTF_8)
                            return WebResourceResponse("text/javascript", "UTF-8", 200, "OK", emptyMap(), ByteArrayInputStream(bytes))
                        }
                        "/native-dictionary.js" -> {
                            val bytes = runCatching {
                                appContext.assets.open("reader/native-dictionary.js").use { it.readBytes() }
                            }.getOrNull() ?: return notFound()
                            return WebResourceResponse("text/javascript", "UTF-8", 200, "OK", emptyMap(), ByteArrayInputStream(bytes))
                        }
                    }
                }
                return notFound()
            }

            override fun onPageFinished(v: WebView?, url: String?) {
                loaded.complete(Unit)
            }

            override fun onRenderProcessGone(v: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                resetOnError(DictionaryFailure.Unavailable())
                return true
            }
        }
        WebViewCompat.addWebMessageListener(view, "bookdockDictionaryHost", setOf(ORIGIN)) {
                _, message, sourceOrigin, isMainFrame, _ ->
            if (!isMainFrame || sourceOrigin != ORIGIN_URI) return@addWebMessageListener
            val payload = runCatching { JSONObject(message.data ?: return@addWebMessageListener) }.getOrNull()
                ?: return@addWebMessageListener
            when (payload.optString("kind")) {
                "run" -> {
                    val id = payload.optLong("id", -1L)
                    val waiter = pendingRuns.remove(id) ?: return@addWebMessageListener
                    when {
                        payload.has("failure") && !payload.isNull("failure") ->
                            waiter.completeExceptionally(DictionaryFailure.Validation(payload.optString("failure")))
                        payload.has("error") && !payload.isNull("error") ->
                            waiter.completeExceptionally(DictionaryFailure.Invalid(payload.optString("error")))
                        payload.has("result") && !payload.isNull("result") ->
                            waiter.complete(payload.optString("result"))
                        else -> waiter.completeExceptionally(DictionaryFailure.Invalid("empty result"))
                    }
                }
                "host" -> {
                    val id = payload.optLong("id", -1L)
                    val body = payload.optJSONObject("body")
                    if (id <= 0L || body == null) {
                        resolveHostCall(view, id, value = null, error = "Invalid request")
                        return@addWebMessageListener
                    }
                    scope.launch {
                        try {
                            val value = handleHostResourceRequest(body)
                            resolveHostCall(view, id, value = value, error = null)
                        } catch (_: Exception) {
                            resolveHostCall(view, id, value = null, error = "Unavailable dictionary resource")
                        }
                    }
                }
            }
        }
        webView = view
        view.loadUrl("$ORIGIN/index.html")
        try {
            withTimeoutOrNull(15_000L) { loaded.await() } ?: throw DictionaryFailure.Timeout()
        } catch (e: Throwable) {
            resetOnError(e)
            throw e
        }
        view
    }

    private suspend fun handleHostResourceRequest(body: JSONObject): String {
        if (body.has("css") && !body.isNull("css")) {
            val key = body.optString("css", "")
            val data = source.resource(key)
            if (data.size > DictionarySource.MAX_CSS_BYTES) throw DictionaryFailure.TooLarge()
            return String(data, Charsets.UTF_8)
        }
        val name = body.optString("file", "")
        val file = source.files.firstOrNull { it.name == name }
            ?: throw DictionaryFailure.Invalid("unknown file")
        val offset = body.optLong("offset", -1L)
        val length = body.optInt("length", -1)
        if (offset < 0L || length !in 1..DictionarySource.MAX_RANGE_CHUNK_BYTES) {
            throw DictionaryFailure.Invalid("invalid range")
        }
        val data = DictionarySource.readRange(file, offset, length, exact = true)
        return Base64.encodeToString(data, Base64.NO_WRAP)
    }

    private fun resolveHostCall(view: WebView, id: Long, value: String?, error: String?) {
        mainHandler.post {
            if (webView !== view) return@post
            val script = if (error != null) {
                "window.__bookdockDictHostReject($id, ${JSONObject.quote(error)})"
            } else {
                "window.__bookdockDictHostResolve($id, ${JSONObject.quote(value.orEmpty())})"
            }
            view.evaluateJavascript(script, null)
        }
    }

    private fun resetOnError(error: Throwable) {
        val toFail = pendingRuns.values.toList()
        pendingRuns.clear()
        toFail.forEach { it.completeExceptionally(error) }
        ready?.completeExceptionally(error)
        ready = null
        val old = webView
        webView = null
        old?.post { old.destroy() }
    }

    private fun scheduleIdleEviction() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(IDLE_TIMEOUT_MS)
            withContext(Dispatchers.Main) {
                if (activeRuns == 0) evictWebView()
            }
        }
    }

    private fun evictWebView() {
        val old = webView ?: return
        webView = null
        ready = null
        val toFail = pendingRuns.values.toList()
        pendingRuns.clear()
        toFail.forEach { it.completeExceptionally(CancellationException("evicted")) }
        old.stopLoading()
        old.destroy()
    }

    fun invalidate() {
        idleJob?.cancel()
        idleJob = null
        mainHandler.post { evictWebView() }
    }

    fun dispose() {
        invalidate()
        scope.cancel()
    }

    override suspend fun runRaw(type: String, arguments: JSONObject): String {
        val timeoutMs = if (type == "extract") 3_000L else 20_000L
        val view = ensureWebView()
        val id = seq.incrementAndGet()
        val waiter = CompletableDeferred<String>()
        val input = JSONObject(arguments.toString()).apply {
            put("type", type)
            put("files", JSONArray(source.files.map { it.name }))
        }
        withContext(Dispatchers.Main) {
            activeRuns += 1
            pendingRuns[id] = waiter
            view.evaluateJavascript("window.__bookdockDictRun($id, ${JSONObject.quote(input.toString())})", null)
        }
        return try {
            withTimeoutOrNull(timeoutMs) { waiter.await() } ?: throw DictionaryFailure.Timeout()
        } finally {
            withContext(Dispatchers.Main) {
                pendingRuns.remove(id)
                activeRuns = (activeRuns - 1).coerceAtLeast(0)
                if (activeRuns == 0) scheduleIdleEviction()
            }
        }
    }

    override suspend fun resource(key: String): ByteArray {
        if (source.remoteFetcher != null || key.endsWith(".css", ignoreCase = true)) {
            return source.resource(key)
        }
        val rawJson = runRaw("resource", JSONObject().put("key", key))
        val base64 = JSONArray("[$rawJson]").optString(0, "")
        if (base64.isEmpty()) throw DictionaryFailure.Unavailable()
        return try {
            Base64.decode(base64, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            throw DictionaryFailure.Unavailable()
        }
    }

    override suspend fun direct(
        ruleJson: JSONObject,
        word: String,
        instanceHost: String?,
        fallback: (String?) -> Unit,
    ): DictionaryResult {
        val planJson = JSONObject(
            runRaw("plan", JSONObject().put("rule", JSONObject(ruleJson.toString())).put("word", word)),
        )
        val plan = DictionaryDirectClient.Plan.fromJson(planJson)
        return directClient.execute(plan, instanceHost, fallback) { bodyBytes, charset, extractRule ->
            val extractedJson = JSONObject(
                runRaw(
                    "extract",
                    JSONObject()
                        .put("body", Base64.encodeToString(bodyBytes, Base64.NO_WRAP))
                        .put("key", charset)
                        .put("extract", JSONObject(extractRule.toString())),
                ),
            )
            DictionaryResult.fromJson(extractedJson)
        }
    }

    private companion object {
        const val HOST = "bookdock-dictionary.androidplatform.net"
        const val ORIGIN = "https://$HOST"
        val ORIGIN_URI = ORIGIN.toUri()
        const val IDLE_TIMEOUT_MS = 60_000L

        const val INDEX_HTML = """
            <!doctype html>
            <html><head>
            <meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'self'">
            <script src="shim.js"></script>
            <script src="native-dictionary.js"></script>
            </head><body></body></html>
        """

        const val SHIM_JS = """
            (() => {
              let nextHostId = 1;
              const hostWaiters = new Map();
              window.__bookdockDictHostResolve = (id, value) => {
                const entry = hostWaiters.get(id);
                if (!entry) return;
                hostWaiters.delete(id);
                entry.resolve(value);
              };
              window.__bookdockDictHostReject = (id, message) => {
                const entry = hostWaiters.get(id);
                if (!entry) return;
                hostWaiters.delete(id);
                entry.reject(new Error(message));
              };
              window.webkit = {
                messageHandlers: {
                  dictionary: {
                    postMessage(body) {
                      return new Promise((resolve, reject) => {
                        const id = nextHostId++;
                        hostWaiters.set(id, { resolve, reject });
                        bookdockDictionaryHost.postMessage(JSON.stringify({ kind: 'host', id, body }));
                      });
                    }
                  }
                }
              };
              window.__bookdockDictRun = async (id, inputJson) => {
                try {
                  const input = JSON.parse(inputJson);
                  const out = await globalThis.BookDockDictionary.run(input);
                  bookdockDictionaryHost.postMessage(JSON.stringify({ kind: 'run', id, result: JSON.stringify(out) }));
                } catch (error) {
                  const issue = error && error.issues && error.issues[0];
                  if (issue) {
                    const path = Array.isArray(issue.path) ? issue.path.join('.') : '';
                    bookdockDictionaryHost.postMessage(JSON.stringify({ kind: 'run', id, failure: path + ' — ' + issue.message }));
                  } else {
                    bookdockDictionaryHost.postMessage(JSON.stringify({ kind: 'run', id, error: String(error && error.message ? error.message : error) }));
                  }
                }
              };
            })();
        """

        fun notFound(): WebResourceResponse =
            WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
    }
}

private fun JSONObject.dictOptStringOrNull(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
