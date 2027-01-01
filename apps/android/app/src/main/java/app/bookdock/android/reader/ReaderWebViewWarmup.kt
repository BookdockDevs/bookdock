package app.bookdock.android.reader

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Keeps a single idle renderer warm after the library has appeared, without opening a book. */
// standby uses context.applicationContext and is destroyed on memory pressure or renderer death.
@SuppressLint("SetJavaScriptEnabled", "StaticFieldLeak")
object ReaderWebViewWarmup {

    @Volatile
    private var standby: WebView? = null

    /**
     * Creates the standby when it is missing; a no-op while it is already warm. Callers run
     * this from the main thread (idle handlers or posted startUpWebView callbacks); a WebView
     * provider update surfaces here as the same RuntimeException handled in MainActivity.
     */
    fun prewarm(context: Context) {
        if (standby != null) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Handler(Looper.getMainLooper()).post { prewarm(context) }
            return
        }
        if (ResidentReaderSlot.occupied || ResidentReaderSlot.isMemoryTight(context)) return
        try {
            val webView = createStandby(context.applicationContext)
            standby = webView
            webView.loadUrl("${PublicationWebView.ORIGIN}/assets/reader/index.html")
        } catch (_: RuntimeException) {
            release()
            // A missing or updating WebView provider must not prevent library access.
        }
    }

    /** Destroys the standby so only native code remains resident. Must run on the main thread. */
    fun release() {
        val current = standby ?: return
        standby = null
        current.stopLoading()
        current.destroy()
    }

    /** Releases the standby under memory pressure, mirroring the iOS memory-warning release. */
    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) release()
    }

    private fun createStandby(context: Context): WebView {
        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
        return WebView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.domStorageEnabled = false
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse {
                    val uri = request.url
                    val notFound =
                        WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
                    if (uri.scheme != "https" || uri.host != PublicationWebView.HOST) return notFound
                    // The idle page never requests publication bytes; only bundled assets load.
                    return assets.shouldInterceptRequest(uri) ?: notFound
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    release()
                    return true
                }
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                WebViewCompat.addWebMessageListener(this, "bookdockHost", setOf(PublicationWebView.ORIGIN)) {
                        _, _, _, _, _ ->
                    // Drop every message; the standby only warms the reader bundle.
                }
            }
        }
    }
}
