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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/**
 * Shared lazily-initialized offscreen WebView host for pure-computation JS bundles under
 * `assets/reader/` (`native-domain.js`, `native-catalog.js`, `native-ai.js`, etc.).
 *
 * Consolidating DOM-independent bundles into one host avoids spawning separate WebView instances
 * per feature while lazily injecting each bundle script on first use and recovering cleanly from
 * `onRenderProcessGone`.
 */
class NativeJsHost(context: Context) {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val seq = AtomicLong(0L)
    private var webView: WebView? = null
    private var ready: CompletableDeferred<Unit>? = null
    private val loadedBundles = mutableSetOf<String>()
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<String>>()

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
            loadedBundles.clear()
            val view = WebView(appContext)
            view.settings.javaScriptEnabled = true
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            view.settings.domStorageEnabled = false
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse {
                    val uri = request.url
                    if (uri.scheme == "https" && uri.host == HOST) {
                        val path = uri.path.orEmpty()
                        if (path == "/index.html") {
                            val bytes = INDEX_HTML.toByteArray(StandardCharsets.UTF_8)
                            return WebResourceResponse("text/html", "UTF-8", 200, "OK", emptyMap(), ByteArrayInputStream(bytes))
                        }
                        val assetName = path.removePrefix("/")
                        if (assetName in ALLOWED_BUNDLES) {
                            val bytes = runCatching {
                                appContext.assets.open("reader/$assetName").use { it.readBytes() }
                            }.getOrNull() ?: return notFound()
                            return WebResourceResponse("text/javascript", "UTF-8", 200, "OK", emptyMap(), ByteArrayInputStream(bytes))
                        }
                    }
                    return notFound()
                }

                override fun onPageFinished(v: WebView?, url: String?) {
                    loaded.complete(Unit)
                }

                override fun onRenderProcessGone(v: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    resetOnError(IOException("Shared JS host renderer terminated"))
                    return true
                }
            }
            WebViewCompat.addWebMessageListener(view, HOST_BRIDGE, setOf(ORIGIN)) {
                    _, message, sourceOrigin, isMainFrame, _ ->
                if (!isMainFrame || sourceOrigin != ORIGIN_URI) return@addWebMessageListener
                val payload = runCatching { JSONObject(message.data ?: return@addWebMessageListener) }.getOrNull()
                    ?: return@addWebMessageListener
                val id = payload.optLong("id", -1L)
                val waiter = pending.remove(id) ?: return@addWebMessageListener
                if (payload.has("error") && !payload.isNull("error")) {
                    waiter.completeExceptionally(IOException(payload.optString("error", "Shared JS error")))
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

    private suspend fun ensureBundleLocked(view: WebView, bundleAsset: String) {
        if (bundleAsset in loadedBundles) return
        require(bundleAsset in ALLOWED_BUNDLES) { "Unsupported JS bundle: $bundleAsset" }
        val id = seq.incrementAndGet()
        val waiter = CompletableDeferred<String>()
        withContext(Dispatchers.Main) {
            pending[id] = waiter
            view.evaluateJavascript(
                "window.__bookdockLoadBundle($id, ${JSONObject.quote("/$bundleAsset")})",
                null,
            )
        }
        try {
            withTimeout(15_000L) { waiter.await() }
            loadedBundles.add(bundleAsset)
        } finally {
            pending.remove(id)
        }
    }

    /**
     * Evaluates a JS expression after ensuring [bundleAsset] is loaded, returning
     * `JSON.stringify(value ?? null)`.
     */
    suspend fun evalJson(
        bundleAsset: String,
        expression: String,
        timeoutMs: Long = 30_000L,
    ): String = mutex.withLock {
        val view = ensureLoaded()
        ensureBundleLocked(view, bundleAsset)
        val id = seq.incrementAndGet()
        val waiter = CompletableDeferred<String>()
        withContext(Dispatchers.Main) {
            pending[id] = waiter
            val wrapper = """
                try {
                  const value = ($expression);
                  $HOST_BRIDGE.postMessage(JSON.stringify({ id: $id, result: JSON.stringify(value ?? null) }));
                } catch (e) {
                  $HOST_BRIDGE.postMessage(JSON.stringify({ id: $id, error: (e && e.message) ? e.message : String(e) }));
                }
            """.trimIndent()
            view.evaluateJavascript(wrapper, null)
        }
        try {
            withTimeout(timeoutMs) { waiter.await() }
        } finally {
            pending.remove(id)
        }
    }

    /**
     * Evaluates a JS block that returns a string value (used for stateful bridges such as AI sessions).
     */
    suspend fun evalString(
        bundleAsset: String,
        expression: String,
        timeoutMs: Long = 15_000L,
    ): String = mutex.withLock {
        val view = ensureLoaded()
        ensureBundleLocked(view, bundleAsset)
        val id = seq.incrementAndGet()
        val waiter = CompletableDeferred<String>()
        withContext(Dispatchers.Main) {
            pending[id] = waiter
            val wrapper = """
                try {
                  const value = ($expression);
                  $HOST_BRIDGE.postMessage(JSON.stringify({ id: $id, result: String(value ?? "") }));
                } catch (e) {
                  $HOST_BRIDGE.postMessage(JSON.stringify({ id: $id, error: (e && e.message) ? e.message : String(e) }));
                }
            """.trimIndent()
            view.evaluateJavascript(wrapper, null)
        }
        try {
            withTimeout(timeoutMs) { waiter.await() }
        } finally {
            pending.remove(id)
        }
    }

    private fun resetOnError(error: Throwable) {
        val toFail = pending.values.toList()
        pending.clear()
        loadedBundles.clear()
        toFail.forEach { it.completeExceptionally(error) }
        ready?.completeExceptionally(error)
        ready = null
        val old = webView
        webView = null
        old?.post { old.destroy() }
    }

    fun dispose() {
        val old = webView
        webView = null
        ready = null
        loadedBundles.clear()
        pending.clear()
        old?.post { old.destroy() }
    }

    companion object {
        const val BUNDLE_DOMAIN = "native-domain.js"
        const val BUNDLE_CATALOG = "native-catalog.js"
        const val BUNDLE_AI = "native-ai.js"

        private val ALLOWED_BUNDLES = setOf(BUNDLE_DOMAIN, BUNDLE_CATALOG, BUNDLE_AI)
        private const val HOST = "bookdock-js.androidplatform.net"
        private const val ORIGIN = "https://$HOST"
        private val ORIGIN_URI = ORIGIN.toUri()
        private const val HOST_BRIDGE = "bookdockJsHost"

        private const val INDEX_HTML = """<!doctype html>
<html>
<head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline'; connect-src 'none'">
<script>
const __loadedScripts = new Set();
window.__bookdockLoadBundle = function(id, src) {
  if (__loadedScripts.has(src)) {
    window.$HOST_BRIDGE.postMessage(JSON.stringify({ id: id, result: "ok" }));
    return;
  }
  const script = document.createElement("script");
  script.src = src;
  script.onload = function() {
    __loadedScripts.add(src);
    window.$HOST_BRIDGE.postMessage(JSON.stringify({ id: id, result: "ok" }));
  };
  script.onerror = function() {
    window.$HOST_BRIDGE.postMessage(JSON.stringify({ id: id, error: "Failed to load " + src }));
  };
  document.head.appendChild(script);
};
</script>
</head>
<body></body>
</html>"""

        private fun notFound(): WebResourceResponse =
            WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }
}
