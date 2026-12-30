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
import org.json.JSONObject

/**
 * Abstraction over `packages/shared/src/native-ai.ts` (`globalThis.BookDockAI`) so
 * [ReaderAiStore]'s local tool loop can be unit-tested on the JVM without WebView.
 */
interface NativeAiSession {
    suspend fun next(resultJson: String): String
    suspend fun event(rawEventJson: String): String
    suspend fun finish(): String
    suspend fun dispose()
}

interface NativeAiEngine {
    suspend fun start(inputJson: String): NativeAiSession
}

/**
 * Offscreen WebView wrapper hosting `assets/reader/native-ai.js` (`globalThis.BookDockAI`),
 * mirroring iOS `JavaScriptCore` usage in `ReaderAI.localAnswer(...)`.
 */
class NativeAiJsBridge(context: Context) : NativeAiEngine {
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
                            "/native-ai.js" -> {
                                val bytes = runCatching {
                                    appContext.assets.open("reader/native-ai.js").use { it.readBytes() }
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
                    resetOnError(IOException("AI bridge renderer terminated"))
                    return true
                }
            }
            WebViewCompat.addWebMessageListener(view, "bookdockAiHost", setOf(ORIGIN)) {
                    _, message, sourceOrigin, isMainFrame, _ ->
                if (!isMainFrame || sourceOrigin != ORIGIN_URI) return@addWebMessageListener
                val payload = runCatching { JSONObject(message.data ?: return@addWebMessageListener) }.getOrNull()
                    ?: return@addWebMessageListener
                val id = payload.optLong("id", -1L)
                val waiter = pending.remove(id) ?: return@addWebMessageListener
                if (payload.has("error") && !payload.isNull("error")) {
                    waiter.completeExceptionally(IOException(payload.optString("error", "AI JS error")))
                } else {
                    waiter.complete(payload.optString("result", ""))
                }
            }
            view.loadUrl("$ORIGIN/index.html")
            webView = view
            loaded.await()
            view
        }
    }

    private suspend fun callJs(action: String, sessionId: String, arg: String): String = mutex.withLock {
        val view = ensureLoaded()
        val id = seq.incrementAndGet()
        val deferred = CompletableDeferred<String>()
        pending[id] = deferred
        val payload = JSONObject()
            .put("id", id)
            .put("action", action)
            .put("sessionId", sessionId)
            .put("arg", arg)
            .toString()
        withContext(Dispatchers.Main) {
            view.evaluateJavascript("window.__bookdockAiCall($payload)", null)
        }
        try {
            withTimeout(15_000L) { deferred.await() }
        } catch (e: Throwable) {
            pending.remove(id)
            throw e
        }
    }

    override suspend fun start(inputJson: String): NativeAiSession {
        val sessionId = callJs("start", "", inputJson)
        return object : NativeAiSession {
            override suspend fun next(resultJson: String): String =
                callJs("next", sessionId, resultJson)

            override suspend fun event(rawEventJson: String): String =
                callJs("event", sessionId, rawEventJson)

            override suspend fun finish(): String =
                callJs("finish", sessionId, "")

            override suspend fun dispose() {
                runCatching { callJs("dispose", sessionId, "") }
            }
        }
    }

    private fun resetOnError(error: Throwable) {
        pending.values.toList().forEach { it.completeExceptionally(error) }
        pending.clear()
        ready?.completeExceptionally(error)
        ready = null
        val old = webView
        webView = null
        old?.destroy()
    }

    private fun notFound(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private companion object {
        const val HOST = "bookdock-ai.invalid"
        const val ORIGIN = "https://$HOST"
        val ORIGIN_URI = ORIGIN.toUri()
        const val INDEX_HTML = """<!doctype html>
<html>
<head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-inline'; connect-src 'none'">
<script src="/native-ai.js"></script>
<script>
const __sessions = new Map();
let __nextSession = 1;
window.__bookdockAiCall = function(req) {
  try {
    let result = "";
    if (req.action === "start") {
      const id = String(__nextSession++);
      __sessions.set(id, globalThis.BookDockAI.start(req.arg));
      result = id;
    } else if (req.action === "dispose") {
      __sessions.delete(req.sessionId);
      result = "";
    } else {
      const session = __sessions.get(req.sessionId);
      if (!session) throw new Error("Missing AI session");
      if (req.action === "next") result = session.next(req.arg);
      else if (req.action === "event") result = session.event(req.arg);
      else if (req.action === "finish") result = session.finish();
      else throw new Error("Unknown AI action");
    }
    window.bookdockAiHost.postMessage(JSON.stringify({ id: req.id, result: String(result ?? "") }));
  } catch (err) {
    window.bookdockAiHost.postMessage(JSON.stringify({ id: req.id, error: String(err && err.message ? err.message : err) }));
  }
};
</script>
</head>
<body></body>
</html>"""
    }
}
