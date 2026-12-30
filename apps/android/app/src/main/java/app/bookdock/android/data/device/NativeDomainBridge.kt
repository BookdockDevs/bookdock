package app.bookdock.android.data.device

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lazily-initialized offscreen WebView wrapper around `assets/reader/native-domain.js`
 * (`globalThis.BookDockDomain`) matching iOS `NativeDomain.swift`.
 */
class NativeDomainBridge(context: Context) {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val seq = AtomicLong(0L)
    private var webView: WebView? = null
    private var ready: CompletableDeferred<Unit>? = null
    private val pending = mutableMapOf<Long, CompletableDeferred<String>>()

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureLoaded(): WebView {
        webView?.let { existing ->
            ready?.await()
            return existing
        }
        return withContext(Dispatchers.Main) {
            webView?.let { existing ->
                ready?.await()
                return@withContext existing
            }
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                throw IOException("WebView message listener unavailable")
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
                            "/native-domain.js" -> {
                                val bytes = runCatching {
                                    appContext.assets.open("reader/native-domain.js").use { it.readBytes() }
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
                    resetOnError(IOException("Domain bridge renderer terminated"))
                    return true
                }
            }
            WebViewCompat.addWebMessageListener(view, "bookdockDomainHost", setOf(ORIGIN)) {
                    _, message, sourceOrigin, isMainFrame, _ ->
                if (!isMainFrame || sourceOrigin != ORIGIN_URI) return@addWebMessageListener
                val payload = runCatching { JSONObject(message.data ?: return@addWebMessageListener) }.getOrNull()
                    ?: return@addWebMessageListener
                val id = payload.optLong("id", -1L)
                val waiter = pending.remove(id) ?: return@addWebMessageListener
                if (payload.has("error") && !payload.isNull("error")) {
                    waiter.completeExceptionally(IOException(payload.optString("error", "Domain JS error")))
                } else {
                    waiter.complete(payload.optString("result", "null"))
                }
            }
            webView = view
            view.loadUrl("$ORIGIN/index.html")
            try {
                withTimeout(15_000L) { loaded.await() }
            } catch (e: Throwable) {
                resetOnError(e)
                throw e
            }
            view
        }
    }

    private fun resetOnError(error: Throwable) {
        val toFail = pending.values.toList()
        pending.clear()
        toFail.forEach { it.completeExceptionally(error) }
        ready?.completeExceptionally(error)
        ready = null
        val old = webView
        webView = null
        old?.post { old.destroy() }
    }

    private suspend fun callJs(expression: String): String = mutex.withLock {
        val view = ensureLoaded()
        val id = seq.incrementAndGet()
        val waiter = CompletableDeferred<String>()
        withContext(Dispatchers.Main) {
            pending[id] = waiter
            val wrapper = """
                try {
                  const value = ($expression);
                  bookdockDomainHost.postMessage(JSON.stringify({ id: $id, result: JSON.stringify(value ?? null) }));
                } catch (e) {
                  bookdockDomainHost.postMessage(JSON.stringify({ id: $id, error: (e && e.message) ? e.message : String(e) }));
                }
            """.trimIndent()
            view.evaluateJavascript(wrapper, null)
        }
        try {
            withTimeout(30_000L) { waiter.await() }
        } finally {
            pending.remove(id)
        }
    }

    suspend fun legadoPreview(shelfJson: String, notesJson: String, durationsJson: String): JSONObject {
        val out = callJs(
            "globalThis.BookDockDomain.legadoPreview(${JSONObject.quote(shelfJson)}, ${JSONObject.quote(notesJson)}, ${JSONObject.quote(durationsJson)})",
        )
        return JSONObject(out)
    }

    suspend fun wereadReadInfoEndpoint(): String {
        val out = callJs("globalThis.BookDockDomain.wereadReadInfoEndpoint()")
        return JSONArray("[$out]").getString(0)
    }

    suspend fun normalizeWereadHighlight(row: JSONObject): JSONObject {
        val out = callJs("globalThis.BookDockDomain.normalizeWereadHighlight($row)")
        return JSONObject(out)
    }

    suspend fun normalizeWereadReview(row: JSONObject): JSONObject {
        val out = callJs("globalThis.BookDockDomain.normalizeWereadReview($row)")
        return JSONObject(out)
    }

    suspend fun wereadUndatedTotal(payload: JSONObject): Int {
        val out = callJs("globalThis.BookDockDomain.wereadUndatedTotal($payload)")
        return out.trim().toIntOrNull() ?: 0
    }

    suspend fun edgeConfiguration(): JSONObject {
        val out = callJs("globalThis.BookDockDomain.edgeConfiguration()")
        return JSONObject(out)
    }

    suspend fun edgeSpeechFrames(
        text: String,
        voice: String,
        rate: Double,
        connectionId: String,
        dateIso: String,
    ): JSONObject {
        val out = callJs(
            "globalThis.BookDockDomain.edgeSpeechFrames(${JSONObject.quote(text)}, ${JSONObject.quote(voice)}, $rate, ${JSONObject.quote(connectionId)}, ${JSONObject.quote(dateIso)})",
        )
        return JSONObject(out)
    }

    suspend fun parseEdgeTextFrame(message: String): JSONObject {
        val out = callJs("globalThis.BookDockDomain.parseEdgeTextFrame(${JSONObject.quote(message)})")
        return JSONObject(out)
    }

    suspend fun edgeBinaryBodyStart(first: Int, second: Int, length: Int): Int? {
        val out = callJs("globalThis.BookDockDomain.edgeBinaryBodyStart($first, $second, $length)")
        val trimmed = out.trim()
        return if (trimmed == "null" || trimmed.isEmpty()) null else trimmed.toIntOrNull()
    }

    suspend fun edgeFramePath(header: String): String? {
        val out = callJs("globalThis.BookDockDomain.edgeFramePath(${JSONObject.quote(header)})")
        val trimmed = out.trim()
        return if (trimmed == "null" || trimmed.isEmpty()) null else JSONArray("[$trimmed]").optString(0).takeIf { it.isNotEmpty() }
    }

    suspend fun parseEdgeWordBoundaries(body: String): JSONArray {
        val out = callJs("globalThis.BookDockDomain.parseEdgeWordBoundaries(${JSONObject.quote(body)})")
        return runCatching { JSONArray(out) }.getOrDefault(JSONArray())
    }

    fun dispose() {
        val old = webView
        webView = null
        ready = null
        pending.clear()
        old?.post { old.destroy() }
    }

    private companion object {
        const val HOST = "bookdock-domain.androidplatform.net"
        const val ORIGIN = "https://$HOST"
        val ORIGIN_URI = ORIGIN.toUri()
        const val INDEX_HTML = """
            <!doctype html>
            <meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'self'">
            <script src="native-domain.js"></script>
        """

        fun notFound(): WebResourceResponse =
            WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
    }
}
