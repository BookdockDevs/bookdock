package app.bookdock.android.data.device

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.bookdock.android.model.DeviceMetadataException
import app.bookdock.android.model.MetadataDeviceGrant
import app.bookdock.android.model.MetadataSearchCandidate
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Mirrors iOS `DeviceMetadataLookup.swift`: runs the shared `native-metadata.js`
 * (`globalThis.BookDockMetadataSources`) bundle inside an isolated offscreen WebView
 * with strict per-provider HTTPS domain allowlists, no cookies, no cache, and no redirects.
 */
class DeviceMetadataLookup(
    context: Context,
    private val credentials: DeviceMetadataCredentials,
    private val httpClient: OkHttpClient = defaultClient(),
) {
    data class DirectResult(
        val candidate: MetadataSearchCandidate,
        val accountGrant: MetadataDeviceGrant? = null,
    )

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seq = AtomicLong(0L)
    private var webView: WebView? = null
    private var ready: CompletableDeferred<Unit>? = null
    private var activeRuns = 0
    private var idleJob: Job? = null
    private val pendingRuns = mutableMapOf<Long, CompletableDeferred<String>>()
    private val activeFetchCalls = mutableMapOf<Long, Call>()

    suspend fun search(
        rawQuery: String,
        provider: String,
        weReadScope: String? = null,
        keyOverride: String? = null,
        grant: MetadataDeviceGrant? = null,
    ): List<DirectResult> {
        val query = rawQuery.trim()
        if (query.isEmpty() || query.length > 200 || provider !in BUILT_IN_PROVIDERS) {
            throw DeviceMetadataException.InvalidInput()
        }
        val resolvedKey = resolveProviderKey(provider, grantKey(grant) ?: keyOverride)
        val variables = sourceVariables(provider, weReadScope, resolvedKey)
        val raw = runSource(method = "search", provider = provider, argument = query, variables = variables)
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: throw DeviceMetadataException.InvalidResponse()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                mapCandidate(obj, provider)?.let { add(DirectResult(it, grant)) }
            }
        }
    }

    suspend fun detail(
        provider: String,
        id: String,
        grant: MetadataDeviceGrant? = null,
        fallbackCandidate: MetadataSearchCandidate? = null,
    ): MetadataSearchCandidate {
        return when (provider) {
            "douban", "qidian", "weread" -> {
                val resolvedKey = resolveProviderKey(provider, grantKey(grant))
                val variables = sourceVariables(provider, null, resolvedKey)
                val raw = runSource(method = "detail", provider = provider, argument = id, variables = variables)
                val obj = runCatching { JSONObject(raw) }.getOrNull()
                    ?: throw DeviceMetadataException.InvalidResponse()
                mapCandidate(obj, provider) ?: throw DeviceMetadataException.InvalidResponse()
            }
            "openlibrary", "googlebooks", "bangumi" ->
                fallbackCandidate ?: throw DeviceMetadataException.InvalidInput()
            else -> throw DeviceMetadataException.InvalidInput()
        }
    }

    suspend fun testConnection(provider: String, key: String? = null): Boolean {
        search(rawQuery = "The Hobbit", provider = provider, weReadScope = "all", keyOverride = key)
        return true
    }

    suspend fun cover(provider: String, coverUrl: String): ByteArray {
        if (!allowedCoverUrl(coverUrl, provider)) throw DeviceMetadataException.InvalidInput()
        val reqBuilder = Request.Builder().url(coverUrl).get()
        if (provider == "douban") {
            reqBuilder.header("User-Agent", DOUBAN_USER_AGENT)
            reqBuilder.header("Referer", "https://book.douban.com/")
        } else {
            reqBuilder.header("User-Agent", DEFAULT_USER_AGENT)
        }
        val (bytes, contentType) = loadBytes(reqBuilder.build(), COVER_LIMIT_BYTES) { responseUrl ->
            allowedCoverUrl(responseUrl, provider)
        }
        val mime = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (mime !in ALLOWED_IMAGE_TYPES || bytes.isEmpty()) {
            throw DeviceMetadataException.InvalidResponse()
        }
        return bytes
    }

    fun dispose() {
        idleJob?.cancel()
        idleJob = null
        mainHandler.post { evictWebView() }
        scope.cancel()
    }

    private fun resolveProviderKey(provider: String, override: String?): String? {
        if (provider != DeviceMetadataCredentials.PROVIDER_GOOGLE_BOOKS &&
            provider != DeviceMetadataCredentials.PROVIDER_WEREAD
        ) {
            return null
        }
        val candidate = (override ?: credentials.key(provider))?.trim().orEmpty()
        if (candidate.isEmpty()) throw DeviceMetadataException.MissingKey(provider)
        return candidate
    }

    private fun grantKey(grant: MetadataDeviceGrant?): String? {
        if (grant == null) return null
        if (!grant.isValid()) throw DeviceMetadataException.Unavailable()
        val key = grant.variables["key"]?.trim().orEmpty()
        if (key.isEmpty()) throw DeviceMetadataException.Unavailable()
        return key
    }

    private fun sourceVariables(provider: String, weReadScope: String?, key: String?): JSONObject =
        JSONObject().apply {
            when (provider) {
                DeviceMetadataCredentials.PROVIDER_GOOGLE_BOOKS -> put("key", key.orEmpty())
                DeviceMetadataCredentials.PROVIDER_WEREAD -> {
                    put("key", key.orEmpty())
                    put("scope", if (weReadScope == "ebooks") "ebooks" else "all")
                }
            }
        }

    private fun mapCandidate(raw: JSONObject, provider: String): MetadataSearchCandidate? {
        val sourceUrl = raw.optString("sourceUrl")
        val uri = runCatching { URI(sourceUrl) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank()) return null
        val id = raw.optString("id").takeIf { it.isNotBlank() } ?: return null
        val title = raw.optString("title")
        val authors = raw.optJSONArray("authors")?.let { arr ->
            buildList {
                for (i in 0 until minOf(arr.length(), 10)) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.orEmpty()
        val tags = raw.optJSONArray("tags")?.let { arr ->
            buildList {
                for (i in 0 until minOf(arr.length(), 50)) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.orEmpty()
        fun optText(key: String): String? =
            if (!raw.has(key) || raw.isNull(key)) null else raw.optString(key).takeIf { it.isNotBlank() }
        return MetadataSearchCandidate(
            id = id,
            provider = provider,
            title = title,
            authors = authors,
            description = if (!raw.has("description") || raw.isNull("description")) null else raw.optString("description").takeIf { it.isNotEmpty() },
            publisher = optText("publisher"),
            published = optText("published"),
            isbn = optText("isbn"),
            language = optText("language"),
            coverUrl = optText("coverUrl"),
            sourceUrl = sourceUrl,
            series = optText("series"),
            seriesIndex = optText("seriesIndex"),
            category = optText("category")?.trim()?.takeIf { it.isNotEmpty() },
            tags = tags,
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureWebView(): WebView = withContext(Dispatchers.Main) {
        idleJob?.cancel()
        idleJob = null
        webView?.let { existing ->
            ready?.await()
            return@withContext existing
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            throw DeviceMetadataException.Unavailable()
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
                            return WebResourceResponse(
                                "text/html",
                                "UTF-8",
                                200,
                                "OK",
                                emptyMap(),
                                ByteArrayInputStream(INDEX_HTML.toByteArray(StandardCharsets.UTF_8)),
                            )
                        }
                        "/native-metadata.js" -> {
                            val bytes = runCatching {
                                appContext.assets.open("reader/native-metadata.js").use { it.readBytes() }
                            }.getOrNull() ?: return notFound()
                            return WebResourceResponse("text/javascript", "UTF-8", 200, "OK", emptyMap(), ByteArrayInputStream(bytes))
                        }
                        "/bridge.js" -> {
                            return WebResourceResponse(
                                "text/javascript",
                                "UTF-8",
                                200,
                                "OK",
                                emptyMap(),
                                ByteArrayInputStream(BRIDGE_JS.toByteArray(StandardCharsets.UTF_8)),
                            )
                        }
                    }
                }
                return notFound()
            }

            override fun onPageFinished(v: WebView?, url: String?) {
                loaded.complete(Unit)
            }

            override fun onRenderProcessGone(v: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                resetOnError(DeviceMetadataException.Unavailable())
                return true
            }
        }
        WebViewCompat.addWebMessageListener(view, "bookdockMetadataHost", setOf(ORIGIN)) {
                _, message, sourceOrigin, isMainFrame, _ ->
            if (!isMainFrame || sourceOrigin != ORIGIN_URI) return@addWebMessageListener
            val payload = runCatching { JSONObject(message.data ?: return@addWebMessageListener) }.getOrNull()
                ?: return@addWebMessageListener
            when (payload.optString("kind")) {
                "done" -> {
                    val id = payload.optLong("id", -1L)
                    val ok = payload.optBoolean("ok", false)
                    val body = payload.optString("payload", "")
                    val waiter = pendingRuns.remove(id) ?: return@addWebMessageListener
                    if (ok) waiter.complete(body) else waiter.completeExceptionally(mapSourceError(body))
                }
                "fetch" -> {
                    val fetchId = payload.optLong("id", -1L)
                    val provider = payload.optString("provider")
                    val url = payload.optString("url")
                    val initJson = payload.optString("initJson", "{}")
                    if (fetchId <= 0L) return@addWebMessageListener
                    scope.launch {
                        try {
                            val result = performSourceFetch(fetchId, provider, url, initJson)
                            val out = JSONObject().put("status", result.first).put("body", result.second)
                            completeFetch(view, fetchId, ok = true, out.toString())
                        } catch (e: Throwable) {
                            val out = JSONObject().put("message", fetchErrorCode(e))
                            completeFetch(view, fetchId, ok = false, out.toString())
                        } finally {
                            synchronized(activeFetchCalls) { activeFetchCalls.remove(fetchId) }
                        }
                    }
                }
            }
        }
        webView = view
        view.loadUrl("$ORIGIN/index.html")
        try {
            withTimeoutOrNull(15_000L) { loaded.await() } ?: throw DeviceMetadataException.Timeout()
        } catch (e: Throwable) {
            resetOnError(e)
            throw e
        }
        view
    }

    private suspend fun runSource(
        method: String,
        provider: String,
        argument: String,
        variables: JSONObject,
    ): String {
        val view = ensureWebView()
        val runId = seq.incrementAndGet()
        val waiter = CompletableDeferred<String>()
        val callScript = "window.__bdMetadataRun($runId, ${JSONObject.quote(method)}, ${JSONObject.quote(provider)}, ${JSONObject.quote(argument)}, ${JSONObject.quote(variables.toString())})"
        withContext(Dispatchers.Main) {
            activeRuns += 1
            pendingRuns[runId] = waiter
            view.evaluateJavascript(callScript, null)
        }
        return try {
            withTimeoutOrNull(REQUEST_TIMEOUT_MS + 5_000L) { waiter.await() }
                ?: throw DeviceMetadataException.Timeout()
        } finally {
            withContext(Dispatchers.Main) {
                pendingRuns.remove(runId)
                activeRuns = (activeRuns - 1).coerceAtLeast(0)
                if (activeRuns == 0) scheduleIdleEviction()
            }
        }
    }

    private suspend fun performSourceFetch(
        fetchId: Long,
        provider: String,
        urlString: String,
        initJson: String,
    ): Pair<Int, String> {
        if (!allowedSourceUrl(urlString, provider)) {
            throw DeviceMetadataException.InvalidInput()
        }
        val initObj = if (initJson.isBlank()) JSONObject() else runCatching { JSONObject(initJson) }.getOrNull()
            ?: throw DeviceMetadataException.InvalidInput()
        val method = initObj.optString("method", "GET").ifBlank { "GET" }.uppercase()
        if (method != "GET" && method != "POST") throw DeviceMetadataException.InvalidInput()
        val reqBuilder = Request.Builder().url(urlString)
        reqBuilder.header("User-Agent", DEFAULT_USER_AGENT)
        val headersObj = initObj.optJSONObject("headers")
        var postContentType: String? = null
        if (headersObj != null) {
            val keys = headersObj.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val value = headersObj.optString(name)
                val lower = name.lowercase()
                if (name.isEmpty() || name.contains(':') || name.contains('\r') || name.contains('\n') ||
                    lower == "host" || lower == "content-length" ||
                    value.contains('\r') || value.contains('\n')
                ) {
                    throw DeviceMetadataException.InvalidInput()
                }
                if (lower == "content-type") postContentType = value
                reqBuilder.header(name, value)
            }
        }
        if (method == "POST") {
            val bodyStr = if (initObj.has("body") && !initObj.isNull("body")) initObj.optString("body") else ""
            reqBuilder.method(method, bodyStr.toRequestBody(postContentType?.toMediaTypeOrNull()))
        } else {
            reqBuilder.method(method, null)
        }
        val (bytes, _) = loadBytes(
            request = reqBuilder.build(),
            limitBytes = METADATA_LIMIT_BYTES,
            registerCall = { call -> synchronized(activeFetchCalls) { activeFetchCalls[fetchId] = call } },
            allowed = { responseUrl -> allowedSourceUrl(responseUrl, provider) },
        )
        return 200 to String(bytes, Charsets.UTF_8)
    }

    private suspend fun loadBytes(
        request: Request,
        limitBytes: Int,
        registerCall: ((Call) -> Unit)? = null,
        allowed: (String) -> Boolean,
    ): Pair<ByteArray, String?> = withContext(Dispatchers.IO) {
        if (!allowed(request.url.toString())) throw DeviceMetadataException.InvalidInput()
        suspendCancellableCoroutine { continuation ->
            val call = httpClient.newCall(request)
            registerCall?.invoke(call)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    val mapped = if (e is SocketTimeoutException) {
                        DeviceMetadataException.Timeout()
                    } else {
                        DeviceMetadataException.Network()
                    }
                    continuation.resumeWithException(mapped)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { res ->
                            val finalUrl = res.request.url.toString()
                            if (!allowed(finalUrl)) throw DeviceMetadataException.InvalidResponse()
                            if (res.code !in 200..299) throw DeviceMetadataException.HttpStatus(res.code)
                            val body = res.body ?: throw DeviceMetadataException.InvalidResponse()
                            val expected = body.contentLength()
                            if (expected > limitBytes.toLong()) throw DeviceMetadataException.ResponseTooLarge()
                            val out = ByteArrayOutputStream(minOf(maxOf(expected.toInt(), 8192), 65_536))
                            val buf = ByteArray(8192)
                            var total = 0
                            body.byteStream().use { stream ->
                                while (true) {
                                    val n = stream.read(buf)
                                    if (n <= 0) break
                                    total += n
                                    if (total > limitBytes) throw DeviceMetadataException.ResponseTooLarge()
                                    out.write(buf, 0, n)
                                }
                            }
                            if (continuation.isActive) {
                                continuation.resume(out.toByteArray() to res.header("Content-Type"))
                            }
                        }
                    } catch (e: Throwable) {
                        val mapped = if (e is DeviceMetadataException) e else DeviceMetadataException.InvalidResponse()
                        if (continuation.isActive) continuation.resumeWithException(mapped)
                    }
                }
            })
        }
    }

    private fun completeFetch(view: WebView, fetchId: Long, ok: Boolean, payloadJson: String) {
        mainHandler.post {
            if (webView !== view) return@post
            val script = "window.__bdMetadataFetchComplete($fetchId, ${if (ok) 1 else 0}, ${JSONObject.quote(payloadJson)})"
            view.evaluateJavascript(script, null)
        }
    }

    private fun resetOnError(error: Throwable) {
        val waiters = pendingRuns.values.toList()
        pendingRuns.clear()
        waiters.forEach { it.completeExceptionally(error) }
        cancelActiveFetches()
        ready?.completeExceptionally(error)
        ready = null
        val old = webView
        webView = null
        old?.post { old.destroy() }
    }

    private fun cancelActiveFetches() {
        val calls = synchronized(activeFetchCalls) {
            val copy = activeFetchCalls.values.toList()
            activeFetchCalls.clear()
            copy
        }
        calls.forEach { it.cancel() }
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
        val waiters = pendingRuns.values.toList()
        pendingRuns.clear()
        waiters.forEach { it.completeExceptionally(CancellationException("evicted")) }
        cancelActiveFetches()
        old.stopLoading()
        old.destroy()
    }

    private fun fetchErrorCode(error: Throwable): String = when (error) {
        is DeviceMetadataException.Network -> "__bd:network"
        is DeviceMetadataException.Timeout -> "__bd:timeout"
        is DeviceMetadataException.ResponseTooLarge -> "__bd:tooLarge"
        is DeviceMetadataException.InvalidInput -> "__bd:invalidInput"
        is DeviceMetadataException.InvalidResponse -> "__bd:invalidResponse"
        is DeviceMetadataException.HttpStatus -> "__bd:http:${error.status}"
        is DeviceMetadataException.Unavailable,
        is DeviceMetadataException.MissingKey,
        is DeviceMetadataException.InvalidKey,
        is DeviceMetadataException.Source -> "__bd:unavailable"
        is SocketTimeoutException -> "__bd:timeout"
        is CancellationException -> "__bd:unavailable"
        else -> "__bd:invalidResponse"
    }

    companion object {
        val BUILT_IN_PROVIDERS = setOf("openlibrary", "googlebooks", "qidian", "bangumi", "douban", "weread")
        private val ALLOWED_IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp")
        private const val DEFAULT_USER_AGENT = "BookDock/Android (https://github.com/BookdockDevs/bookdock)"
        private const val DOUBAN_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36"
        private const val METADATA_LIMIT_BYTES = 2_000_000
        private const val COVER_LIMIT_BYTES = 8_000_000
        private const val REQUEST_TIMEOUT_MS = 12_000L
        private const val IDLE_TIMEOUT_MS = 60_000L
        private const val HOST = "bookdock-metadata.androidplatform.net"
        private const val ORIGIN = "https://$HOST"
        private val ORIGIN_URI by lazy { ORIGIN.toUri() }

        private val DOUBAN_IMG_HOST = Regex("""^img\d+\.doubanio\.com$""")
        private val DOUBAN_IMG_PATH = Regex("""^/view/subject/[a-z]+/public/[\w-]+\.(jpg|jpeg|png|webp)$""")
        private val OPENLIBRARY_COVER_PATH = Regex("""^/b/id/\d+-[SML]\.jpg$""")
        private val QIDIAN_COVER_PATH = Regex("""^/qdbimg/349573/\d+/(300|600)$""")
        private val BANGUMI_COVER_PATH = Regex("""^/r/800/pic/cover/[a-zA-Z0-9_./-]+\.(jpg|jpeg|png|webp)$""")
        private val WEREAD_CDN_PATH = Regex("""^/weread/cover/[\w/-]+\.(jpg|jpeg|png|webp)$""")
        private val WEREAD_OUTPIC_PATH = Regex("""^/outpic/[\w/-]+\.(jpg|jpeg|png|webp)$""")
        private val WEREAD_QCLOUD_PATH = Regex("""^/cover/[\w/-]+\.(jpg|jpeg|png|webp)$""")

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .cache(null)
            .connectTimeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()

        fun allowedSourceUrl(rawUrl: String, provider: String): Boolean {
            val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return false
            if (uri.port != -1 && uri.port != 443) return false
            val host = uri.host?.lowercase() ?: return false
            return when (provider) {
                "openlibrary" -> host == "openlibrary.org"
                "googlebooks" -> host == "www.googleapis.com"
                "qidian" -> host == "m.qidian.com"
                "bangumi" -> host == "api.bgm.tv"
                "douban" -> host == "www.douban.com" || host == "book.douban.com"
                "weread" -> host == "i.weread.qq.com"
                else -> false
            }
        }

        fun allowedCoverUrl(rawUrl: String, provider: String): Boolean {
            val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return false
            if (uri.port != -1 && uri.port != 443) return false
            val host = uri.host?.lowercase() ?: return false
            val path = uri.rawPath.orEmpty()
            return when (provider) {
                "openlibrary" -> host == "covers.openlibrary.org" && OPENLIBRARY_COVER_PATH.matches(path)
                "googlebooks" -> host == "books.google.com" && path == "/books/content"
                "weread" -> isWeReadCover(uri, host, path)
                "douban" -> DOUBAN_IMG_HOST.matches(host) && DOUBAN_IMG_PATH.matches(path) &&
                    uri.rawQuery == null && uri.rawFragment == null
                "qidian" -> host == "bookcover.yuewen.com" && QIDIAN_COVER_PATH.matches(path)
                "bangumi" -> host == "lain.bgm.tv" && BANGUMI_COVER_PATH.matches(path)
                else -> false
            }
        }

        private fun isWeReadCover(uri: URI, host: String, path: String): Boolean {
            if (uri.rawQuery != null || uri.rawFragment != null) return false
            if (host == "cdn.weread.qq.com") {
                return WEREAD_CDN_PATH.matches(path) || WEREAD_OUTPIC_PATH.matches(path)
            }
            if (host == "wfqqreader-1252317822.image.myqcloud.com") {
                return WEREAD_QCLOUD_PATH.matches(path)
            }
            return false
        }

        fun mapSourceError(message: String): DeviceMetadataException {
            if (message.startsWith("__bd:")) {
                val code = message.removePrefix("__bd:")
                return when {
                    code == "network" -> DeviceMetadataException.Network()
                    code == "timeout" -> DeviceMetadataException.Timeout()
                    code == "tooLarge" -> DeviceMetadataException.ResponseTooLarge()
                    code == "invalidInput" -> DeviceMetadataException.InvalidInput()
                    code == "invalidResponse" -> DeviceMetadataException.InvalidResponse()
                    code == "unavailable" -> DeviceMetadataException.Unavailable()
                    code.startsWith("http:") ->
                        code.removePrefix("http:").toIntOrNull()
                            ?.let(DeviceMetadataException::HttpStatus)
                            ?: DeviceMetadataException.InvalidResponse()
                    else -> DeviceMetadataException.InvalidResponse()
                }
            }
            if (message == "Google Books API key is not configured") {
                return DeviceMetadataException.MissingKey(DeviceMetadataCredentials.PROVIDER_GOOGLE_BOOKS)
            }
            if (message == "WeRead API key is not configured") {
                return DeviceMetadataException.MissingKey(DeviceMetadataCredentials.PROVIDER_WEREAD)
            }
            if (message == "WeRead source returned an error or requires an upgrade") {
                return DeviceMetadataException.Source("weread_error")
            }
            val httpPrefix = "Metadata source returned HTTP "
            if (message.startsWith(httpPrefix)) {
                message.removePrefix(httpPrefix).toIntOrNull()?.let {
                    return DeviceMetadataException.HttpStatus(it)
                }
            }
            if (message.startsWith("Invalid ") ||
                message.contains("could not be read") ||
                message.startsWith("Metadata source returned")
            ) {
                return DeviceMetadataException.InvalidResponse()
            }
            return DeviceMetadataException.Source("")
        }

        private const val INDEX_HTML = """
            <!doctype html>
            <html><head>
            <meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'self'">
            <script src="native-metadata.js"></script>
            <script src="bridge.js"></script>
            </head><body></body></html>
        """

        private const val BRIDGE_JS = """
            (function (global) {
              var pending = new Map();
              var sequence = 0;

              global.__bdFetchPromise = function (provider, url, initJson) {
                return new Promise(function (resolve, reject) {
                  var id = ++sequence;
                  pending.set(id, { resolve: resolve, reject: reject });
                  try {
                    bookdockMetadataHost.postMessage(JSON.stringify({
                      kind: 'fetch', id: id, provider: provider, url: url, initJson: initJson
                    }));
                  } catch (error) {
                    pending.delete(id);
                    reject(error);
                  }
                });
              };

              global.__bdMetadataFetchComplete = function (id, ok, payloadJson) {
                var entry = pending.get(id);
                if (!entry) return;
                pending.delete(id);
                try {
                  var payload = JSON.parse(payloadJson);
                  if (ok) entry.resolve({ status: payload.status, body: payload.body });
                  else entry.reject(new Error(payload.message || 'Metadata request failed'));
                } catch (error) {
                  entry.reject(error);
                }
              };

              global.__bdMetadataRun = function (requestId, method, provider, argument, variablesJson) {
                var variables = {};
                try { variables = JSON.parse(variablesJson || '{}'); } catch (_) { variables = {}; }
                var done = function (ok, payload) {
                  bookdockMetadataHost.postMessage(JSON.stringify({
                    kind: 'done', id: requestId, ok: !!ok, payload: String(payload)
                  }));
                };
                var context = {
                  variables: variables,
                  fetch: function (url, init) {
                    var initJson = '{}';
                    try { initJson = JSON.stringify(init || {}); } catch (_) { initJson = '{}'; }
                    return global.__bdFetchPromise(provider, String(url), initJson);
                  }
                };
                var root = global.BookDockMetadataSources;
                var source = root && root.builtInMetadataSources ? root.builtInMetadataSources[provider] : null;
                if (!source) {
                  done(false, 'Metadata source is unavailable');
                  return;
                }
                var fn = method === 'detail' ? source.getDetail : source.search;
                if (typeof fn !== 'function') {
                  done(false, 'Metadata source detail is unavailable');
                  return;
                }
                var result;
                try {
                  result = fn.call(source, String(argument), context);
                } catch (error) {
                  done(false, error && error.message ? error.message : String(error));
                  return;
                }
                Promise.resolve(result).then(function (value) {
                  var payload;
                  try {
                    payload = JSON.stringify(value === undefined ? null : value);
                  } catch (error) {
                    done(false, error && error.message ? error.message : String(error));
                    return;
                  }
                  done(true, payload);
                }, function (error) {
                  done(false, error && error.message ? error.message : String(error));
                });
              };
            })(window);
        """

        private fun notFound(): WebResourceResponse =
            WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
    }
}
