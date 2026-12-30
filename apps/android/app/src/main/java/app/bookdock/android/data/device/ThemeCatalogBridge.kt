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
import app.bookdock.android.model.ThemeCatalogOps
import app.bookdock.android.model.ThemeCssIssue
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
 * Lazily-initialized offscreen WebView wrapper around `assets/reader/native-catalog.js`
 * providing shared theme validation, smart palette generation, CSS remapping, and
 * highlight regex capture-group counting.
 */
class ThemeCatalogBridge(context: Context) : ThemeCatalogOps {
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
                            "/native-catalog.js" -> {
                                val bytes = runCatching {
                                    appContext.assets.open("reader/native-catalog.js").use { it.readBytes() }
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
                    resetOnError(IOException("Catalog bridge renderer terminated"))
                    return true
                }
            }
            WebViewCompat.addWebMessageListener(view, "bookdockCatalogHost", setOf(ORIGIN)) {
                    _, message, sourceOrigin, isMainFrame, _ ->
                if (!isMainFrame || sourceOrigin != ORIGIN_URI) return@addWebMessageListener
                val payload = runCatching { JSONObject(message.data ?: return@addWebMessageListener) }.getOrNull()
                    ?: return@addWebMessageListener
                val id = payload.optLong("id", -1L)
                val waiter = pending.remove(id) ?: return@addWebMessageListener
                if (payload.has("error") && !payload.isNull("error")) {
                    waiter.completeExceptionally(IOException(payload.optString("error", "Catalog JS error")))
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
                  bookdockCatalogHost.postMessage(JSON.stringify({ id: $id, result: JSON.stringify(value ?? null) }));
                } catch (e) {
                  bookdockCatalogHost.postMessage(JSON.stringify({ id: $id, error: (e && e.message) ? e.message : String(e) }));
                }
            """.trimIndent()
            view.evaluateJavascript(wrapper, null)
        }
        try {
            withTimeout(15_000L) { waiter.await() }
        } finally {
            pending.remove(id)
        }
    }

    override suspend fun initialThemeLibrary(): String {
        val raw = callJs("globalThis.BookDockCatalog.initialThemeLibrary()")
        return JSONArray("[$raw]").getString(0)
    }

    override suspend fun normalizeThemeLibrary(raw: String): String {
        val quoted = JSONObject.quote(raw)
        val out = callJs("globalThis.BookDockCatalog.normalizeThemeLibrary($quoted)")
        return JSONArray("[$out]").getString(0)
    }

    override suspend fun smartColors(backgroundHex: String): Map<String, String> {
        val quoted = JSONObject.quote(backgroundHex)
        val out = callJs("globalThis.BookDockCatalog.generateSmartPalette($quoted)")
        val obj = runCatching { JSONObject(out) }.getOrNull() ?: return emptyMap()
        return buildMap {
            obj.keys().forEach { k ->
                val v = obj.optString(k)
                if (v.isNotBlank() && !obj.isNull(k)) put(k, v)
            }
        }
    }

    override suspend fun themeFontIds(css: String): List<String> {
        val quoted = JSONObject.quote(css)
        val out = callJs("globalThis.BookDockCatalog.collectThemeFontRefs($quoted)")
        val arr = runCatching { JSONArray(out) }.getOrNull() ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    override suspend fun remapThemeCss(css: String, images: Map<String, String>, fonts: Map<String, String>): String {
        val cssArg = JSONObject.quote(css)
        val imgArg = JSONObject(images).toString()
        val fontArg = JSONObject(fonts).toString()
        val out = callJs("globalThis.BookDockCatalog.remapThemeCss($cssArg, $imgArg, $fontArg)")
        return JSONArray("[$out]").getString(0)
    }

    override suspend fun cssIssues(css: String, assetIds: List<String>): List<ThemeCssIssue> {
        val cssArg = JSONObject.quote(css)
        val idsArg = JSONArray(assetIds).toString()
        val out = callJs("globalThis.BookDockCatalog.themeCssIssues($cssArg, $idsArg)")
        val arr = runCatching { JSONArray(out) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(ThemeCssIssue(line = obj.optInt("line", 1), message = obj.optString("message", "Invalid CSS")))
            }
        }
    }

    override suspend fun highlightIssue(ruleJson: JSONObject): String {
        val out = callJs("globalThis.BookDockCatalog.themeHighlightIssue($ruleJson)")
        return JSONArray("[$out]").optString(0, "")
    }

    override suspend fun captureCount(ruleJson: JSONObject): Int {
        val out = callJs("globalThis.BookDockCatalog.ruleGroupCount($ruleJson)")
        return out.trim().toIntOrNull() ?: 0
    }

    /** Formats a `bookdock-data-export` JSON payload via shared `BookDockCatalog.formatArchive`. */
    suspend fun formatArchive(dataJson: String, formatWire: String, language: String): Pair<String, String> {
        val out = callJs(
            "globalThis.BookDockCatalog.formatArchive(JSON.parse(${JSONObject.quote(dataJson)}), ${JSONObject.quote(formatWire)}, ${JSONObject.quote(language)})",
        )
        val obj = JSONObject(out)
        val text = obj.optString("text")
        val suffix = obj.optString("suffix").ifBlank { formatWire }
        return text to suffix
    }

    fun dispose() {
        val old = webView
        webView = null
        ready = null
        pending.clear()
        old?.post { old.destroy() }
    }

    private companion object {
        const val HOST = "bookdock-catalog.androidplatform.net"
        const val ORIGIN = "https://$HOST"
        val ORIGIN_URI = ORIGIN.toUri()
        const val INDEX_HTML = """
            <!doctype html>
            <meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'self'">
            <script src="native-catalog.js"></script>
        """

        fun notFound(): WebResourceResponse =
            WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
    }
}
