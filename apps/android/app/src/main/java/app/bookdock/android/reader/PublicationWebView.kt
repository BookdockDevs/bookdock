package app.bookdock.android.reader

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.graphics.Insets
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.bookdock.android.R
import app.bookdock.android.data.server.*
import app.bookdock.android.data.server.PublicationEntryBytes
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.model.BookmarkAction
import app.bookdock.android.model.BookmarkState
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReaderRect
import app.bookdock.android.model.ReaderSearchMatch
import app.bookdock.android.model.ReaderSelectionEvent
import app.bookdock.android.model.ReaderSelectionGeometry
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ResolvedReaderThemeState
import app.bookdock.android.model.ServerAccount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

sealed interface PublicationSource {
    val format: String
    val revisionId: String

    data object BundledSample : PublicationSource {
        override val format: String = "epub"
        override val revisionId: String = "sample-v1"
    }

    data class LocalFile(
        val file: File,
        override val format: String,
        override val revisionId: String,
    ) : PublicationSource

    data class ManifestStream(
        val server: BookDockServer,
        val account: ServerAccount,
        val bookId: String,
        override val format: String,
        override val revisionId: String,
        val manifestJson: String,
    ) : PublicationSource
}

enum class TapZone { LEFT, CENTER, RIGHT }

enum class PageDirection(val command: String) { PREVIOUS("prev"), NEXT("next") }

enum class AutoReadingMode(val wire: String) {
    TIMED("timed"),
    SMOOTH("smooth");

    companion object {
        fun fromWire(value: String?): AutoReadingMode =
            if (value == "smooth") SMOOTH else TIMED
    }
}

enum class AutoReadingStatus(val wire: String) {
    IDLE("idle"),
    RUNNING("running"),
    PAUSED("paused");

    companion object {
        fun fromWire(value: String?): AutoReadingStatus = when (value) {
            "running" -> RUNNING
            "paused" -> PAUSED
            else -> IDLE
        }
    }
}

data class AutoReadingState(
    val status: AutoReadingStatus = AutoReadingStatus.IDLE,
    val mode: AutoReadingMode = AutoReadingMode.TIMED,
    val speed: Int = 50,
    val error: String? = null,
    val stepStartedAtMs: Double? = null,
    val stepDurationMs: Double? = null,
    val stepRemainingMs: Double? = null,
) {
    val isActive: Boolean get() = status == AutoReadingStatus.RUNNING || status == AutoReadingStatus.PAUSED

    companion object {
        fun fromJson(obj: JSONObject?): AutoReadingState? {
            if (obj == null) return null
            return AutoReadingState(
                status = AutoReadingStatus.fromWire(obj.optString("status")),
                mode = AutoReadingMode.fromWire(obj.optString("mode")),
                speed = obj.optInt("speed", 50).coerceIn(1, 100),
                error = if (obj.isNull("error")) null else obj.optString("error").takeIf { it.isNotBlank() },
                stepStartedAtMs = if (obj.has("stepStartedAt") && !obj.isNull("stepStartedAt")) obj.optDouble("stepStartedAt") else null,
                stepDurationMs = if (obj.has("stepDuration") && !obj.isNull("stepDuration")) obj.optDouble("stepDuration") else null,
                stepRemainingMs = if (obj.has("stepRemaining") && !obj.isNull("stepRemaining")) obj.optDouble("stepRemaining") else null,
            )
        }
    }
}

data class AutoReadingPreferences(
    val mode: AutoReadingMode = AutoReadingMode.TIMED,
    val speed: Int = 50,
    val showProgressBar: Boolean = true,
)

data class MediaOverlayState(
    val available: Boolean = false,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val paused: Boolean = false,
    val label: String = "",
    val sectionIndex: Int = -1,
    val cues: List<app.bookdock.android.model.MediaOverlayCue> = emptyList(),
    val hasPrevSection: Boolean = false,
    val hasNextSection: Boolean = false,
) {
    companion object {
        fun fromJson(obj: JSONObject?): MediaOverlayState? {
            if (obj == null) return null
            val cuesArray = obj.optJSONArray("cues")
            val parsedCues = buildList {
                if (cuesArray != null) {
                    for (i in 0 until cuesArray.length()) {
                        app.bookdock.android.model.MediaOverlayCue.fromJson(cuesArray.optJSONObject(i))?.let(::add)
                    }
                }
            }
            return MediaOverlayState(
                available = obj.optBoolean("available"),
                playing = obj.optBoolean("playing"),
                loading = obj.optBoolean("loading"),
                paused = obj.optBoolean("paused"),
                label = if (obj.isNull("label")) "" else obj.optString("label").trim(),
                sectionIndex = obj.optInt("sectionIndex", -1),
                cues = parsedCues,
                hasPrevSection = obj.optBoolean("hasPrevSection"),
                hasNextSection = obj.optBoolean("hasNextSection"),
            )
        }
    }
}

data class ReaderAnnotationHit(
    val id: String,
    val cfi: String,
    val text: String,
    val rect: ReaderRect?,
    val spineHref: String?,
    val textOffset: Int?,
)

data class ReaderIdeaHitEvent(
    val ideas: List<ReaderAnnotationHit>,
    val highlights: List<ReaderAnnotationHit>,
    val chapter: String?,
)

class ReaderPublicationImage(
    val bytes: ByteArray,
    val mimeType: String,
    val alt: String,
    val title: String,
    val sectionIndex: Int,
) {
    val caption: String?
        get() = alt.trim().takeIf { it.isNotEmpty() } ?: title.trim().takeIf { it.isNotEmpty() }
}

sealed interface ReaderBridgeEvent {
    data class Ready(
        val chapters: List<ReaderChapter>,
        val fixedLayout: Boolean,
        val rtl: Boolean,
    ) : ReaderBridgeEvent

    data class Relocate(
        val cfi: String,
        val fraction: Double?,
        val chapter: String,
        val chapterHref: String,
        val activity: String, // "initial" | "continuous" | "jump" | "sync" | "passive"
        val atBookEnd: Boolean = false,
        val atBookStart: Boolean = false,
        val inLastSection: Boolean = false,
        val curlPage: String? = null,
        val curlVisit: Int = 0,
    ) : ReaderBridgeEvent

    data class EndOfBookAction(val action: String) : ReaderBridgeEvent
    data class AutoReadingStateChanged(val state: AutoReadingState) : ReaderBridgeEvent
    data class MediaOverlayStateChanged(val state: MediaOverlayState) : ReaderBridgeEvent
    data object InlineMediaPlaying : ReaderBridgeEvent
    data object SpeechInterrupted : ReaderBridgeEvent
    data class CurlAutoTurn(val requestId: Long, val direction: String) : ReaderBridgeEvent

    data class SectionLoading(val loading: Boolean, val jumping: Boolean, val cover: Boolean) : ReaderBridgeEvent
    data class Tap(val zone: TapZone, val scrolling: Boolean, val curlVisit: Int = 0) : ReaderBridgeEvent
    data class SyncRestored(val updatedAtMs: Long) : ReaderBridgeEvent
    data class AppearanceResolved(
        val layout: JSONObject,
        val presetSnapshot: JSONObject?,
        val themeState: ResolvedReaderThemeState?,
        val renderedPageChanged: Boolean = false,
    ) : ReaderBridgeEvent
    data class AppearancePatchResolved(val forBook: Boolean, val fields: JSONObject) : ReaderBridgeEvent
    data class AnnotationsUpdating(val updating: Boolean) : ReaderBridgeEvent
    data class NativeGutterLimit(val limit: Double) : ReaderBridgeEvent
    data object ReopenForAppearance : ReaderBridgeEvent
    data class NavigationHistory(val canGoBack: Boolean, val canGoForward: Boolean) : ReaderBridgeEvent
    data class SearchUpdate(
        val generation: Int,
        val matches: List<ReaderSearchMatch>,
        val progress: Double?,
        val status: String?,
        val searchHistory: List<String>?,
    ) : ReaderBridgeEvent
    data class SearchMatchResult(
        val requestId: Long,
        val cfi: String,
        val ok: Boolean,
        val generation: Int,
    ) : ReaderBridgeEvent
    data class FootnoteState(val open: Boolean) : ReaderBridgeEvent
    data object InlineMediaFailed : ReaderBridgeEvent
    data class OpenPublicationMedia(val index: Int) : ReaderBridgeEvent
    data class OpenImage(val image: ReaderPublicationImage) : ReaderBridgeEvent
    data class ImageContextMenu(val image: ReaderPublicationImage) : ReaderBridgeEvent
    data class SelectionChanged(val selection: ReaderSelectionEvent?) : ReaderBridgeEvent
    data class IdeaHit(val event: ReaderIdeaHitEvent) : ReaderBridgeEvent
    data class BookmarkStateChanged(val state: BookmarkState) : ReaderBridgeEvent
    data class BookmarkActionResult(val requestId: Long, val action: BookmarkAction?) : ReaderBridgeEvent
    data class ReplacementCountsResult(
        val requestId: Long,
        val counts: Map<String, Int>,
        val complete: Boolean,
    ) : ReaderBridgeEvent
    data object Navigated : ReaderBridgeEvent
    data object NavigationFailed : ReaderBridgeEvent
    data class OpenFailed(val reason: String?) : ReaderBridgeEvent
    data object Unsupported : ReaderBridgeEvent
    data object RenderProcessGone : ReaderBridgeEvent
}

/**
 * Full-featured Foliate WebView host mirroring iOS PublicationReader.swift.
 * - Serves bundled reader assets + local/manifest publication bytes from a trusted local HTTPS origin.
 * - Enforces session isolation via [sessionGeneration] so stale callbacks from a previous book
 *   never leak into the newly opened book.
 * - Handles WebView renderer process termination (`onRenderProcessGone`) cleanly.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class PublicationWebView(
    context: Context,
    sessionGeneration: Long,
    private val title: String,
    internal val source: PublicationSource,
    private val remoteStore: RemoteReadingStore?,
    private val loadThemeResource: suspend (String, String, Boolean) -> PublicationEntryBytes?,
    private val initialProgress: ReadingProgress?,
    private val initialAppearance: ReaderAppearanceConfig,
    private val resolveReplacementRules: (suspend () -> String)?,
    private val initialThemeSource: ReaderThemeSource,
    private val systemDark: Boolean,
    @Volatile
    private var serverSearchEnabled: Boolean = false,
    private val initialSearchHistory: List<String> = emptyList(),
    onEvent: (Long, ReaderBridgeEvent) -> Unit,
) : WebView(context) {

    // Mutable so a parked instance can serve a new reader session (ResidentReaderSlot):
    @Volatile
    internal var appliedReplacementRulesJson: String? = null
        private set
    // the generation guards stale bridge events, the listener rewires to the new screen.
    @Volatile private var activeGeneration = sessionGeneration
    @Volatile private var eventListener: ((Long, ReaderBridgeEvent) -> Unit)? = onEvent

    private var documentStarted = false
    private var publicationInsets = Insets.NONE
    private val publicationInsetTypes = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
    private var fixedLayout = false
    private var zoomScale = 1f
    private var zoomStarted = false
    private var touchCancelled = false
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            zoomScale = 1f
            zoomStarted = true
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomScale = (zoomScale * detector.scaleFactor).coerceIn(0.25f, 4f)
            evaluateJavascript("window.bookdockReader?.fixedLayoutZoom('preview', $zoomScale)", null)
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            val action = if (touchCancelled) "cancel" else "commit"
            evaluateJavascript("window.bookdockReader?.fixedLayoutZoom('$action', $zoomScale)", null)
        }
    })

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? {
        // Suppress Android's floating text-selection menu while keeping handles and selectionchange alive.
        val wrapped = object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.clear()
                return true
            }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.clear()
                return false
            }
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = false
            override fun onDestroyActionMode(mode: ActionMode) = Unit
        }
        return super.startActionMode(wrapped, type)
    }

    internal var curlHost: PageCurlHostController? = null
    private val curlRequests = ConcurrentHashMap<Long, CompletableDeferred<Any?>>()
    private var curlRequestSeq = 0L

    internal fun dispatchSuperTouchEvent(event: MotionEvent): Boolean = super.onTouchEvent(event)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) {
            curlHost?.onBoundsChanged()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!fixedLayout && curlHost?.handleTouchEvent(event) == true) {
            return true
        }
        if (!fixedLayout) return super.onTouchEvent(event)
        touchCancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
        val wasZooming = zoomStarted
        scaleDetector.onTouchEvent(event)
        if (!wasZooming && zoomStarted) {
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            super.onTouchEvent(cancel)
            cancel.recycle()
        }
        if (!zoomStarted) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || touchCancelled) zoomStarted = false
        return true
    }

    private val publicationRequests = SupervisorJob()
    private val entryRequests = ConcurrentHashMap<Long, Job>()
    private var activeSearchJob: Job? = null
    private val createdAtElapsed = SystemClock.elapsedRealtime()
    @Volatile
    private var activeSearchGeneration: Int = 0

    // Only the WebView's background request interceptors need this index.
    // Concurrent first requests share one parse, scoped to this publication.
    private val manifestEntryPaths: List<String> by lazy {
        when (source) {
            is PublicationSource.ManifestStream -> parseManifestEntryPaths(source.manifestJson)
            else -> emptyList()
        }
    }

    init {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        // Stay transparent so the themed Compose background shows while the renderer repaints
        // after returning to the foreground; the default opaque white flashes before a new frame arrives.
        setBackgroundColor(Color.TRANSPARENT)
        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()

        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            updatePublicationInsets(insets)
            // JavaScript owns the stable safe area. Prevent system bar visibility from resizing the WebView's viewport.
            val remaining = WindowInsetsCompat.Builder(insets)
                .setInsets(publicationInsetTypes, Insets.NONE)
                .setInsetsIgnoringVisibility(publicationInsetTypes, Insets.NONE)
                .build()
            ViewCompat.onApplyWindowInsets(view, remaining)
        }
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
                if (uri.scheme == "https" && uri.host == HOST) {
                    interceptPublicationRequest(uri)?.let { return it }
                }
                return assets.shouldInterceptRequest(uri)
                    ?: WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame || request.url.scheme !in setOf("blob", "about")

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame) {
                    emit(ReaderBridgeEvent.OpenFailed(error.description?.toString()))
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // A parked instance must not survive its renderer; drop it before emitting.
                ResidentReaderSlot.releaseIfMatches(this@PublicationWebView)
                emit(ReaderBridgeEvent.RenderProcessGone)
                return true
            }
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(this, "bookdockHost", setOf(ORIGIN)) {
                    _, message, sourceOrigin, isMainFrame, reply ->
                if (!isMainFrame || sourceOrigin != ORIGIN_URI) return@addWebMessageListener
                val data = try {
                    JSONObject(message.data ?: return@addWebMessageListener)
                } catch (_: JSONException) {
                    return@addWebMessageListener
                }
                when (data.optString("type")) {
                    "notes-export" -> {
                        val (requestId, result) = notesExportRequest ?: return@addWebMessageListener
                        if (data.optLong("requestId") != requestId) return@addWebMessageListener
                        if (data.has("text") && !data.isNull("text")) result.complete(data.getString("text"))
                        else result.completeExceptionally(IllegalStateException("Note export could not be formatted"))
                    }
                    "ai-context-result" -> {
                        val requestId = data.optLong("requestId")
                        val waiter = aiContextRequests.remove(requestId) ?: return@addWebMessageListener
                        val err = data.optString("error", "")
                        if (err.isNotEmpty()) waiter.completeExceptionally(IllegalStateException(err))
                        else waiter.complete(data.optJSONObject("result") ?: JSONObject())
                    }
                    "ai-attachment-result" -> {
                        val requestId = data.optLong("requestId")
                        val waiter = aiAttachmentRequests.remove(requestId) ?: return@addWebMessageListener
                        val err = data.optString("error", "")
                        if (err.isNotEmpty()) waiter.completeExceptionally(IllegalStateException(err))
                        else waiter.complete(data.optString("text", ""))
                    }
                    "ai-tool-result" -> {
                        val requestId = data.optLong("requestId")
                        val waiter = aiToolRequests.remove(requestId) ?: return@addWebMessageListener
                        val err = data.optString("error", "")
                        if (err.isNotEmpty()) waiter.completeExceptionally(IllegalStateException(err))
                        else waiter.complete(data.optString("result", "{}"))
                    }
                    "ai-citation-jump-result" -> {
                        val requestId = data.optLong("requestId")
                        val waiter = aiJumpRequests.remove(requestId) ?: return@addWebMessageListener
                        waiter.complete(data.optBoolean("ok", false))
                    }
                    "start" -> {
                        Log.i(TAG, "start received gen=$activeGeneration +${SystemClock.elapsedRealtime() - createdAtElapsed}ms since view creation")
                        ViewCompat.getRootWindowInsets(this@PublicationWebView)?.let(::updatePublicationInsets)
                        reply.postMessage(buildStartPayload().toString())
                        documentStarted = true
                    }
                    "resolve-replacement-rules" -> {
                        CoroutineScope(publicationRequests + Dispatchers.Main.immediate).launch {
                            val resolved = runCatching {
                                resolveReplacementRules?.invoke() ?: "[]"
                            }.getOrElse { "[]" }
                            appliedReplacementRulesJson = resolved
                            val rulesArray = runCatching { JSONArray(resolved) }.getOrElse { JSONArray() }
                            reply.postMessage(JSONObject()
                                .put("type", "replacement-rules")
                                .put("rules", rulesArray)
                                .toString())
                        }
                    }
                    "prepare-publication-entry" -> {
                        val id = data.optLong("requestId")
                        if (source is PublicationSource.ManifestStream && id > 0 && publicationRequests.isActive) {
                            entryRequests.computeIfAbsent(id) { Job(publicationRequests) }
                            reply.postMessage(JSONObject().apply {
                                put("type", "publication-entry-prepared")
                                put("requestId", id)
                            }.toString())
                        }
                    }
                    "release-publication-entry" -> {
                        entryRequests.remove(data.optLong("requestId"))?.cancel()
                    }
                    "boot-timing" -> {
                        val stages = data.optJSONArray("stages")?.let { arr ->
                            buildList {
                                for (i in 0 until arr.length()) {
                                    val stage = arr.optJSONArray(i) ?: continue
                                    add("${stage.optString(0)}=${stage.optLong(1, -1L)}ms")
                                }
                            }
                        }.orEmpty()
                        Log.i(
                            TAG,
                            "boot timing gen=$activeGeneration total=${data.optLong("total", -1L)}ms " +
                                "sinceViewCreation=${SystemClock.elapsedRealtime() - createdAtElapsed}ms stages=[${
                                    stages.joinToString(" ")
                                }]",
                        )
                    }
                    "ready" -> {
                        Log.i(TAG, "ready gen=$activeGeneration +${SystemClock.elapsedRealtime() - createdAtElapsed}ms since view creation")
                        val arr = data.optJSONArray("chapters")
                        val chapters = buildList {
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val obj = arr.optJSONObject(i) ?: continue
                                    add(
                                        ReaderChapter(
                                            title = obj.optString("title", ""),
                                            href = obj.optString("href", ""),
                                            depth = obj.optInt("depth", 0),
                                        )
                                    )
                                }
                            }
                        }
                        fixedLayout = data.optBoolean("fixedLayout", false)
                        emit(
                            ReaderBridgeEvent.Ready(
                                chapters = chapters,
                                fixedLayout = data.optBoolean("fixedLayout", false),
                                rtl = data.optBoolean("rtl", false),
                            )
                        )
                    }
                    "relocate" -> {
                        val cfi = data.optString("cfi")
                        if (cfi.length <= 8192 && cfi.startsWith("epubcfi(") && cfi.endsWith(")")) {
                            val fraction = if (data.has("fraction") && !data.isNull("fraction")) {
                                data.optDouble("fraction").coerceIn(0.0, 1.0)
                            } else {
                                null
                            }
                            emit(
                                ReaderBridgeEvent.Relocate(
                                    cfi = cfi,
                                    fraction = fraction,
                                    chapter = data.optString("chapter", ""),
                                    chapterHref = data.optString("chapterHref", ""),
                                    activity = data.optString("activity", "continuous"),
                                    atBookStart = data.optBoolean("atBookStart"),
                                    atBookEnd = data.optBoolean("atBookEnd", false),
                                    inLastSection = data.optBoolean("inLastSection", false),
                                    curlPage = if (data.has("curlPage") && !data.isNull("curlPage")) data.optString("curlPage").takeIf { it.isNotBlank() } else null,
                                    curlVisit = data.optInt("curlVisit", 0),
                                )
                            )
                        }
                    }
                    "end-of-book-action" -> {
                        val action = data.optString("action", "")
                        if (action.isNotBlank()) emit(ReaderBridgeEvent.EndOfBookAction(action))
                    }
                    "auto-reading-state" -> AutoReadingState.fromJson(data)?.let {
                        emit(ReaderBridgeEvent.AutoReadingStateChanged(it))
                    }
                    "media-overlay-state" -> MediaOverlayState.fromJson(data)?.let {
                        emit(ReaderBridgeEvent.MediaOverlayStateChanged(it))
                    }
                    "media-overlay-section" -> {
                        val requestId = data.optLong("requestId", -1L)
                        val waiter = mediaOverlaySectionRequests.remove(requestId)
                        if (waiter != null) {
                            val parsed = MediaOverlayState.fromJson(data)?.let { state ->
                                state.copy(available = state.cues.isNotEmpty())
                            }
                            waiter.complete(parsed)
                        }
                    }
                    "inline-media-playing" -> emit(ReaderBridgeEvent.InlineMediaPlaying)
                    "curl-result" -> {
                        val requestId = data.optLong("requestId", -1L)
                        val waiter = curlRequests.remove(requestId)
                        if (waiter != null) {
                            val raw = if (data.has("result") && !data.isNull("result")) data.opt("result") else null
                            waiter.complete(raw)
                        }
                    }
                    "curl-auto-turn" -> {
                        val requestId = data.optLong("requestId", -1L)
                        val direction = data.optString("direction", "next")
                        emit(ReaderBridgeEvent.CurlAutoTurn(requestId, direction))
                    }
                    "speech-interrupted" -> emit(ReaderBridgeEvent.SpeechInterrupted)
                    "speech-result" -> {
                        val requestId = data.optLong("requestId", -1L)
                        val waiter = speechRequests.remove(requestId)
                        if (waiter != null) {
                            if (data.has("error") && !data.isNull("error")) {
                                waiter.completeExceptionally(
                                    java.io.IOException(data.optString("error", "Speech command failed")),
                                )
                            } else {
                                waiter.complete(data.opt("result"))
                            }
                        }
                    }
                    "replacement-counts-result" -> {
                        val requestId = data.optLong("requestId", -1L)
                        val complete = data.optBoolean("complete", false)
                        val countsObj = data.optJSONObject("counts")
                        val counts = buildMap {
                            countsObj?.keys()?.forEach { key -> put(key, countsObj.optInt(key, 0)) }
                        }
                        emit(ReaderBridgeEvent.ReplacementCountsResult(requestId, counts, complete))
                    }
                    "section-loading" -> emit(
                        ReaderBridgeEvent.SectionLoading(
                            data.optBoolean("loading"), data.optBoolean("jumping"), data.optBoolean("cover"),
                        )
                    )
                    "tap" -> {
                        val zone = when (data.optString("zone")) {
                            "left" -> TapZone.LEFT
                            "right" -> TapZone.RIGHT
                            else -> TapZone.CENTER
                        }
                        emit(ReaderBridgeEvent.Tap(zone, data.optBoolean("scrolling"), data.optInt("curlVisit", 0)))
                    }
                    "navigation-history" -> emit(
                        ReaderBridgeEvent.NavigationHistory(
                            canGoBack = data.optBoolean("canGoBack", false),
                            canGoForward = data.optBoolean("canGoForward", false),
                        )
                    )
                    "search" -> {
                        val generation = data.optInt("generation", -1)
                        val arr = data.optJSONArray("matches")
                        val matches = buildList {
                            if (arr != null) {
                                for (i in 0 until arr.length()) {
                                    val obj = arr.optJSONObject(i) ?: continue
                                    val cfi = obj.optString("cfi").takeIf { it.isNotBlank() } ?: continue
                                    add(
                                        ReaderSearchMatch(
                                            cfi = cfi,
                                            title = if (obj.isNull("title")) null else obj.optString("title").takeIf { it.isNotBlank() },
                                            pre = obj.optString("pre", ""),
                                            match = obj.optString("match", ""),
                                            post = obj.optString("post", ""),
                                        )
                                    )
                                }
                            }
                        }
                        val progress = if (data.has("progress") && !data.isNull("progress")) {
                            data.optDouble("progress").takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
                        } else null
                        val status = if (data.has("status") && !data.isNull("status")) {
                            data.optString("status").takeIf { it.isNotBlank() }
                        } else null
                        val history = if (data.has("searchHistory") && !data.isNull("searchHistory")) {
                            val hArr = data.optJSONArray("searchHistory")
                            if (hArr != null) {
                                List(hArr.length()) { idx -> hArr.optString(idx) }.filter { it.isNotBlank() }
                            } else null
                        } else null
                        emit(ReaderBridgeEvent.SearchUpdate(generation, matches, progress, status, history))
                    }
                    "search-match-result" -> emit(
                        ReaderBridgeEvent.SearchMatchResult(
                            requestId = data.optLong("requestId"),
                            cfi = data.optString("cfi"),
                            ok = data.optBoolean("ok", false),
                            generation = data.optInt("generation", -1),
                        )
                    )
                    "cancel-publication-search" -> {
                        val generation = data.optInt("generation", -1)
                        if (generation >= activeSearchGeneration) {
                            activeSearchJob?.cancel()
                            activeSearchJob = null
                        }
                    }
                    "search-publication" -> {
                        val manifestSource = source as? PublicationSource.ManifestStream ?: return@addWebMessageListener
                        val generation = data.optInt("generation", -1)
                        val params = data.optJSONObject("parameters") ?: return@addWebMessageListener
                        if (!serverSearchEnabled || generation < activeSearchGeneration) {
                            post {
                                evaluateJavascript("window.bookdockReader?.completePublicationSearch($generation, false)", null)
                            }
                            return@addWebMessageListener
                        }
                        activeSearchJob?.cancel()
                        activeSearchGeneration = generation
                        activeSearchJob = CoroutineScope(publicationRequests + Dispatchers.IO).launch {
                            var statusOverride: String? = null
                            val streamed = try {
                                manifestSource.server.searchPublication(
                                    bookId = manifestSource.bookId,
                                    revisionId = manifestSource.revisionId,
                                    parameters = params,
                                ) { line ->
                                    if (generation == activeSearchGeneration && publicationRequests.isActive) {
                                        val escapedLine = JSONObject.quote(line)
                                        post {
                                            if (generation == activeSearchGeneration && publicationRequests.isActive) {
                                                evaluateJavascript(
                                                    "window.bookdockReader?.receiveSearchEvent($escapedLine, $generation)",
                                                    null,
                                                )
                                            }
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                if (generation != activeSearchGeneration) return@launch
                                if (e is app.bookdock.android.data.server.ServerException.Transport) {
                                    statusOverride = "offline"
                                }
                                true
                            }
                            if (generation == activeSearchGeneration && publicationRequests.isActive) {
                                val overrideArg = if (statusOverride != null) JSONObject.quote(statusOverride) else "null"
                                post {
                                    evaluateJavascript(
                                        "window.bookdockReader?.completePublicationSearch($generation, $streamed, $overrideArg)",
                                        null,
                                    )
                                }
                            }
                        }
                    }
                    "footnote-state" -> emit(ReaderBridgeEvent.FootnoteState(data.optBoolean("open", false)))
                    "inline-media-failed" -> emit(ReaderBridgeEvent.InlineMediaFailed)
                    "open-publication-media" -> {
                        val index = data.optInt("index", -1)
                        if (index >= 0) emit(ReaderBridgeEvent.OpenPublicationMedia(index))
                    }
                    "open-image", "image-context-menu" -> {
                        val base64 = data.optString("dataBase64", "")
                        if (base64.isNotEmpty()) {
                            val mimeType = data.optString("mimeType", "image/png").ifBlank { "image/png" }
                            val alt = data.optString("alt", "")
                            val title = data.optString("title", "")
                            val sectionIndex = data.optInt("sectionIndex", 0)
                            val isMenu = data.optString("type") == "image-context-menu"
                            CoroutineScope(publicationRequests + Dispatchers.IO).launch {
                                val bytes = runCatching {
                                    android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                                }.getOrNull()
                                if (bytes != null && bytes.isNotEmpty()) {
                                    val image = ReaderPublicationImage(
                                        bytes = bytes,
                                        mimeType = mimeType,
                                        alt = alt,
                                        title = title,
                                        sectionIndex = sectionIndex,
                                    )
                                    emit(
                                        if (isMenu) ReaderBridgeEvent.ImageContextMenu(image)
                                        else ReaderBridgeEvent.OpenImage(image),
                                    )
                                }
                            }
                        }
                    }
                    "selection" -> {
                        val cfi = data.optString("cfi").takeIf { it.isNotBlank() && !data.isNull("cfi") }
                        val text = data.optString("text").takeIf { it.isNotBlank() && !data.isNull("text") }
                        if (cfi == null || text == null) {
                            emit(ReaderBridgeEvent.SelectionChanged(null))
                        } else {
                            emit(
                                ReaderBridgeEvent.SelectionChanged(
                                    ReaderSelectionEvent(
                                        cfi = cfi,
                                        text = text,
                                        chapter = if (data.isNull("chapter")) null else data.optString("chapter").takeIf { it.isNotBlank() },
                                        rect = ReaderRect.fromJson(data.optJSONObject("rect")),
                                        geometry = ReaderSelectionGeometry.fromJson(data.optJSONObject("geometry")),
                                        spineHref = if (data.isNull("spineHref")) null else data.optString("spineHref").takeIf { it.isNotBlank() },
                                        textOffset = if (data.has("textOffset") && !data.isNull("textOffset")) data.optInt("textOffset") else null,
                                        annotationId = if (data.isNull("annotationId")) null else data.optString("annotationId").takeIf { it.isNotBlank() },
                                        chapterHref = data.optString("chapterHref").takeIf { it.isNotBlank() && !data.isNull("chapterHref") },
                                    ),
                                ),
                            )
                        }
                    }
                    "idea-hit" -> {
                        fun parseHits(arr: JSONArray?): List<ReaderAnnotationHit> {
                            if (arr == null) return emptyList()
                            return buildList {
                                for (i in 0 until arr.length()) {
                                    val o = arr.optJSONObject(i) ?: continue
                                    val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
                                    val cfi = o.optString("cfi").takeIf { it.isNotBlank() } ?: continue
                                    add(
                                        ReaderAnnotationHit(
                                            id = id,
                                            cfi = cfi,
                                            text = o.optString("text", ""),
                                            rect = ReaderRect.fromJson(o.optJSONObject("rect")),
                                            spineHref = if (o.isNull("spineHref")) null else o.optString("spineHref").takeIf { it.isNotBlank() },
                                            textOffset = if (o.has("textOffset") && !o.isNull("textOffset")) o.optInt("textOffset") else null,
                                        ),
                                    )
                                }
                            }
                        }
                        val ideas = parseHits(data.optJSONArray("ideas"))
                        if (ideas.isNotEmpty()) {
                            val highlights = parseHits(data.optJSONArray("highlights"))
                            val chapter = if (data.isNull("chapter")) null else data.optString("chapter").takeIf { it.isNotBlank() }
                            emit(ReaderBridgeEvent.IdeaHit(ReaderIdeaHitEvent(ideas, highlights, chapter)))
                        }
                    }
                    "bookmark-state" -> emit(
                        ReaderBridgeEvent.BookmarkStateChanged(
                            BookmarkState(
                                id = if (data.isNull("id")) null else data.optString("id").takeIf { it.isNotBlank() },
                                cfi = if (data.isNull("cfi")) null else data.optString("cfi").takeIf { it.isNotBlank() },
                                canToggle = data.optBoolean("canToggle", false),
                            ),
                        ),
                    )
                    "bookmark-action-result" -> {
                        val requestId = data.optLong("requestId")
                        val actionObj = data.optJSONObject("action")
                        val action = actionObj?.let { a ->
                            BookmarkAction(
                                id = if (a.isNull("id")) null else a.optString("id").takeIf { it.isNotBlank() },
                                cfi = if (a.isNull("cfi")) null else a.optString("cfi").takeIf { it.isNotBlank() },
                                text = if (a.isNull("text")) null else a.optString("text").takeIf { it.isNotBlank() },
                                chapter = if (a.isNull("chapter")) null else a.optString("chapter").takeIf { it.isNotBlank() },
                                chapterHref = if (a.isNull("chapterHref")) null else a.optString("chapterHref").takeIf { it.isNotBlank() },
                                contextText = if (a.isNull("contextText")) null else a.optString("contextText").takeIf { it.isNotBlank() },
                            )
                        }
                        emit(ReaderBridgeEvent.BookmarkActionResult(requestId, action))
                    }
                    "copy-text" -> {
                        val text = data.optString("text")
                        if (text.isNotEmpty()) {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Bookdock", text))
                        }
                    }
                    "external-link" -> {
                        val href = data.optString("href")
                        if (Uri.parse(href).scheme?.lowercase() in setOf("http", "https", "mailto")) {
                            runCatching {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(href)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }
                        }
                    }
                    "appearance-resolved" -> data.optJSONObject("layout")?.let {
                        emit(
                            ReaderBridgeEvent.AppearanceResolved(
                                layout = it,
                                presetSnapshot = data.optJSONObject("presetSnapshot"),
                                themeState = ResolvedReaderThemeState.fromJson(data.optJSONObject("themeState")),
                                renderedPageChanged = data.optBoolean("renderedPageChanged", false),
                            )
                        )
                    }
                    "appearance-patch" -> data.optJSONObject("fields")?.let {
                        emit(
                            ReaderBridgeEvent.AppearancePatchResolved(
                                forBook = data.optBoolean("forBook", false),
                                fields = it,
                            )
                        )
                    }
                    "annotations-updating" -> emit(ReaderBridgeEvent.AnnotationsUpdating(data.optBoolean("updating", false)))
                    "native-gutter-limit" -> {
                        val limit = data.optDouble("limit", Double.NaN)
                        if (!limit.isNaN()) emit(ReaderBridgeEvent.NativeGutterLimit(limit))
                    }
                    "reopen-for-appearance" -> emit(ReaderBridgeEvent.ReopenForAppearance)
                    "sync-restored" -> {
                        if (data.has("updatedAt") && !data.isNull("updatedAt")) {
                            emit(ReaderBridgeEvent.SyncRestored(data.getLong("updatedAt")))
                        }
                    }
                    "navigated" -> emit(ReaderBridgeEvent.Navigated)
                    "navigation-error" -> emit(ReaderBridgeEvent.NavigationFailed)
                    "error" -> emit(ReaderBridgeEvent.OpenFailed(if (data.isNull("reason")) null else data.optString("reason").takeIf { it.isNotBlank() }))
                }
            }
            loadUrl("$ORIGIN/assets/reader/index.html")
        } else {
            emit(ReaderBridgeEvent.Unsupported)
        }
    }

    private fun emit(event: ReaderBridgeEvent) {
        val generation = activeGeneration
        val listener = eventListener ?: return
        post {
            if (publicationRequests.isActive && listener === eventListener && generation == activeGeneration) {
                listener(generation, event)
            }
        }
    }

    private fun updatePublicationInsets(insets: WindowInsetsCompat) {
        val stable = insets.getInsetsIgnoringVisibility(publicationInsetTypes)
        if (stable == publicationInsets) return
        publicationInsets = stable
        if (documentStarted) evaluateJavascript("window.bookdockReader?.setSafeArea(${publicationSafeArea()})", null)
    }

    private fun publicationSafeArea(): JSONObject = JSONObject().apply {
        val density = resources.displayMetrics.density
        put("top", publicationInsets.top / density)
        put("right", publicationInsets.right / density)
        // Ensure a comfortable minimum footer clearance on narrow gesture-bar devices.
        put("bottom", (publicationInsets.bottom / density).coerceAtLeast(24f))
        put("left", publicationInsets.left / density)
    }

    private fun buildStartPayload(): JSONObject = JSONObject().apply {
        put("safeArea", publicationSafeArea())
        put("mode", "read")
        put(
            "source",
            when (source) {
                PublicationSource.BundledSample -> "sample"
                is PublicationSource.LocalFile -> "local"
                is PublicationSource.ManifestStream -> "manifest"
            }
        )
        put("format", source.format)
        put("title", title)
        put("revisionId", source.revisionId)
        put("resolveReplacementRules", resolveReplacementRules != null)
        put("systemDark", systemDark)
        put("chineseConversion", initialAppearance.chineseConversion)
        put("cleanReading", initialAppearance.cleanReading)
        put("serverSearch", serverSearchEnabled && source is PublicationSource.ManifestStream)
        put("searchHistory", JSONArray(initialSearchHistory))
        put("chapterRemainingTimeTemplate", context.getString(R.string.chapter_remaining_time_template))
        put("nativeInlineMedia", true)
        put("mediaOverlay", true)
        put("endOfBook", true)
        put("touchAnnotationHitArea", true)
        put("deferInitialPosition", true)
        put("trackReadingActivity", true)
        // Caps the user-requested side gutters; regular-width tier matches the iOS 120pt limit.
        put(
            "nativeGutterLimit",
            if (resources.configuration.screenWidthDp >= 600 || resources.configuration.smallestScreenWidthDp >= 600) 120 else 44,
        )
        put("progress", initialProgress?.toRestoreJson())
        if (source is PublicationSource.LocalFile) {
            put("localArchiveSize", source.file.length())
        }
        put("themeSource", initialThemeSource.toJson())
        put(
            "labels",
            JSONObject().apply {
                put("note", context.getString(R.string.footnote_note))
                put("footnote", context.getString(R.string.footnote_footnote))
                put("endnote", context.getString(R.string.footnote_endnote))
                put("biblioentry", context.getString(R.string.footnote_reference))
                put("definition", context.getString(R.string.footnote_definition))
                put("copy", context.getString(R.string.action_copy))
                put("copied", context.getString(R.string.state_copied))
                put("jump", context.getString(R.string.action_jump))
                put("back", context.getString(R.string.action_back))
                put("close", context.getString(R.string.action_close))
                put("playMedia", context.getString(R.string.reader_media_play))
                put("fullscreenMedia", context.getString(R.string.reader_media_play_fullscreen))
                put("retryMedia", context.getString(R.string.reader_media_retry))
            }
        )
    }

    private fun interceptPublicationRequest(uri: Uri): WebResourceResponse? {
        return when (uri.path) {
            "/theme-resource" -> {
                val kind = uri.getQueryParameter("kind") ?: return null
                val id = uri.getQueryParameter("id") ?: return null
                val resource = runCatching {
                    runBlocking(publicationRequests) {
                        loadThemeResource(kind, id, uri.getQueryParameter("cacheOnly") == "1")
                    }
                }.getOrNull() ?: return null
                WebResourceResponse(resource.mime, null, ByteArrayInputStream(resource.bytes))
            }
            "/publication" -> {
                val local = source as? PublicationSource.LocalFile ?: return null
                WebResourceResponse(
                    "application/epub+zip",
                    null,
                    200,
                    "OK",
                    mapOf("Cache-Control" to "no-store", "Content-Length" to local.file.length().toString()),
                    FileInputStream(local.file),
                )
            }
            "/publication-range" -> {
                val offset = uri.getQueryParameter("offset")?.toLongOrNull() ?: 0L
                val length = uri.getQueryParameter("length")?.toIntOrNull()?.coerceIn(1, 1024 * 1024) ?: 0
                when (source) {
                    is PublicationSource.LocalFile -> {
                        val bytes = readLocalRange(source.file, offset, length)
                        WebResourceResponse(
                            "application/octet-stream",
                            null,
                            200,
                            "OK",
                            mapOf("Cache-Control" to "no-store", "Content-Length" to bytes.size.toString()),
                            ByteArrayInputStream(bytes),
                        )
                    }
                    is PublicationSource.ManifestStream -> {
                        val manifestSource = source
                        val bytes: ByteArray = runCatching {
                            runBlocking(publicationRequests) {
                                manifestSource.server.downloadBookRange(
                                    manifestSource.bookId,
                                    manifestSource.revisionId,
                                    offset,
                                    length,
                                )
                            }
                        }.getOrNull() ?: return WebResourceResponse("text/plain", "UTF-8", 501, "Not Implemented", emptyMap(), null)
                        WebResourceResponse(
                            "application/octet-stream",
                            null,
                            200,
                            "OK",
                            mapOf("Cache-Control" to "no-store", "Content-Length" to bytes.size.toString()),
                            ByteArrayInputStream(bytes),
                        )
                    }
                    PublicationSource.BundledSample -> null
                }
            }
            "/publication-manifest" -> {
                val manifest = source as? PublicationSource.ManifestStream ?: return null
                // openNativeReaderContent expects `{ "data": <manifest> }`
                val wrapped = """{"data":${manifest.manifestJson}}""".toByteArray(Charsets.UTF_8)
                WebResourceResponse(
                    "application/json",
                    "UTF-8",
                    200,
                    "OK",
                    mapOf("Cache-Control" to "no-store", "Content-Length" to wrapped.size.toString()),
                    ByteArrayInputStream(wrapped),
                )
            }
            "/publication-entry" -> {
                val manifest = source as? PublicationSource.ManifestStream ?: return null
                val index = uri.getQueryParameter("index")?.toIntOrNull()
                val entryPath = if (index != null && index in manifestEntryPaths.indices) {
                    manifestEntryPaths[index]
                } else {
                    uri.getQueryParameter("path")?.takeIf { it in manifestEntryPaths }
                } ?: return WebResourceResponse("application/json", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream("""{"code":"READER_ENTRY_NOT_FOUND"}""".toByteArray()))

                val background = uri.getQueryParameter("prefetch") == "1"
                val requestId = uri.getQueryParameter("requestId")?.toLongOrNull()
                val request = if (requestId == null) publicationRequests else entryRequests[requestId]
                    ?: return WebResourceResponse("text/plain", "UTF-8", 410, "Gone", emptyMap(), null)
                val entry = runCatching {
                    runBlocking(request) {
                        if (remoteStore != null) {
                            remoteStore.readManifestEntry(
                                manifest.server,
                                manifest.account,
                                manifest.bookId,
                                manifest.revisionId,
                                entryPath,
                                background = background,
                            )
                        } else {
                            manifest.server.readerEntry(
                                manifest.bookId,
                                manifest.revisionId,
                                entryPath,
                                background = background,
                            )
                        }
                    }
                }.getOrNull()
                if (requestId != null && entryRequests.remove(requestId, request)) request.cancel()
                if (entry == null) return WebResourceResponse(
                    "application/json",
                    "UTF-8",
                    502,
                    "Bad Gateway",
                    emptyMap(),
                    ByteArrayInputStream("""{"code":"READER_ENTRY_FAILED"}""".toByteArray()),
                )

                WebResourceResponse(
                    entry.mime,
                    if (entry.mime.startsWith("text/") || entry.mime.contains("xml") || entry.mime.contains("json")) "UTF-8" else null,
                    200,
                    "OK",
                    mapOf("Cache-Control" to "no-store", "Content-Length" to entry.bytes.size.toString()),
                    ByteArrayInputStream(entry.bytes),
                )
            }
            else -> null
        }
    }

    fun cancelPendingNetworkRequests() {
        curlRequests.values.forEach { it.cancel() }
        curlRequests.clear()
        activeSearchJob?.cancel()
        activeSearchJob = null
        publicationRequests.cancel()
        entryRequests.clear()
    }

    // Keep the publication scope alive for reuse, but detach the previous screen.
    internal fun prepareForPark() {
        curlHost?.cancelActiveTurn()
        curlHost = null
        curlRequests.values.forEach { it.cancel() }
        curlRequests.clear()
        activeSearchJob?.cancel()
        activeSearchJob = null
        entryRequests.values.forEach { it.cancel() }
        entryRequests.clear()
        eventListener = null
        stopMediaOverlay()
        evaluateJavascript("window.bookdockReader?.park?.()", null)
        onPause()
    }

    /** Reattaches a parked view to a new reader session without reloading the page. */
    internal fun resumeFromPark(generation: Long, listener: (Long, ReaderBridgeEvent) -> Unit) {
        activeGeneration = generation
        eventListener = listener
        onResume()
        setPrefetchActive(true)
        syncReaderState()
    }

    fun syncReaderState() {
        evaluateJavascript("window.bookdockReader?.syncState?.()", null)
    }

    fun turn(direction: PageDirection) {
        val curlDir = if (direction == PageDirection.NEXT) {
            PageCurlHostController.TurnDirection.NEXT
        } else {
            PageCurlHostController.TurnDirection.PREVIOUS
        }
        if (curlHost?.performAnimatedTurn(curlDir) != true) {
            evaluateJavascript("window.bookdockReader?.turn('${direction.command}')", null)
        }
    }

    internal fun setNativeCurl(enabled: Boolean) {
        evaluateJavascript("window.bookdockReader?.setNativeCurl($enabled)", null)
    }

    internal fun completeCurlAutoTurn(requestId: Long, handled: Boolean) {
        evaluateJavascript("window.bookdockReader?.completeCurlAutoTurn($requestId, $handled)", null)
    }

    internal suspend fun curlPageKeySync(): String? = withTimeoutOrNull(400L) {
        suspendCancellableCoroutine { cont ->
            evaluateJavascript("window.bookdockReader?.curlPageKey() ?? null") { raw ->
                if (!cont.isActive) return@evaluateJavascript
                val cleaned = raw?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
                    ?.removeSurrounding("\"")
                cont.resume(cleaned)
            }
        }
    }

    internal suspend fun curlPreviewBegin(offset: Int, sourcePage: String): Any? {
        val requestId = ++curlRequestSeq
        val waiter = CompletableDeferred<Any?>()
        curlRequests[requestId] = waiter
        val escaped = JSONObject.quote(sourcePage)
        evaluateJavascript("window.bookdockReader?.curlPreviewBegin($requestId, $offset, $escaped)", null)
        return try {
            withTimeoutOrNull(1200L) { waiter.await() }
        } finally {
            curlRequests.remove(requestId)
        }
    }

    internal suspend fun curlPreviewEnd(): Pair<String, String>? {
        val requestId = ++curlRequestSeq
        val waiter = CompletableDeferred<Any?>()
        curlRequests[requestId] = waiter
        evaluateJavascript("window.bookdockReader?.curlPreviewEnd($requestId)", null)
        val raw = try {
            withTimeoutOrNull(1200L) { waiter.await() }
        } finally {
            curlRequests.remove(requestId)
        }
        val obj = raw as? JSONObject ?: return null
        val captured = obj.optString("capturedPage").takeIf { it.isNotBlank() } ?: return null
        val restored = obj.optString("restoredPage").takeIf { it.isNotBlank() } ?: return null
        return captured to restored
    }

    internal suspend fun curlTurn(
        direction: String,
        automatic: Boolean,
        sourcePage: String,
        sourceVisit: Int,
    ): Pair<String, Int>? {
        val requestId = ++curlRequestSeq
        val waiter = CompletableDeferred<Any?>()
        curlRequests[requestId] = waiter
        val escapedPage = JSONObject.quote(sourcePage)
        val escapedDir = JSONObject.quote(direction)
        evaluateJavascript(
            "window.bookdockReader?.curlTurn($requestId, $escapedDir, $automatic, $escapedPage, $sourceVisit)",
            null,
        )
        val raw = try {
            withTimeoutOrNull(1800L) { waiter.await() }
        } finally {
            curlRequests.remove(requestId)
        }
        val obj = raw as? JSONObject ?: return null
        val destPage = obj.optString("page").takeIf { it.isNotBlank() } ?: return null
        val destVisit = obj.optInt("visit", -1)
        if (destVisit < 0) return null
        return destPage to destVisit
    }

    fun goToChapter(href: String) {
        val escaped = JSONObject.quote(href)
        evaluateJavascript("window.bookdockReader?.chapter($escaped)", null)
    }

    fun navigateBack() {
        evaluateJavascript("window.bookdockReader?.goBack()", null)
    }

    fun navigateForward() {
        evaluateJavascript("window.bookdockReader?.goForward()", null)
    }

    fun search(query: String, generation: Int) {
        activeSearchJob?.cancel()
        activeSearchJob = null
        activeSearchGeneration = generation
        val escaped = JSONObject.quote(query)
        evaluateJavascript("window.bookdockReader?.search($escaped, $generation)", null)
    }

    fun clearSearch(generation: Int) {
        activeSearchJob?.cancel()
        activeSearchJob = null
        activeSearchGeneration = generation
        evaluateJavascript("window.bookdockReader?.clearSearch($generation)", null)
    }

    fun jumpToSearchMatch(requestId: Long, cfi: String, recordHistory: Boolean) {
        val escaped = JSONObject.quote(cfi)
        evaluateJavascript("window.bookdockReader?.searchMatch($requestId, $escaped, $recordHistory)", null)
    }

    fun setSearchHighlightsVisible(visible: Boolean) {
        evaluateJavascript("window.bookdockReader?.setSearchHighlightsVisible($visible)", null)
    }

    fun setServerSearchEnabled(enabled: Boolean) {
        val effective = enabled && source is PublicationSource.ManifestStream
        serverSearchEnabled = effective
        evaluateJavascript("window.bookdockReader?.setServerSearchEnabled($effective)", null)
    }

    fun clearSearchHistory() {
        evaluateJavascript("window.bookdockReader?.clearSearchHistory()", null)
    }

    fun setSearchHistory(history: List<String>) {
        val json = JSONArray(history).toString()
        evaluateJavascript("window.bookdockReader?.setSearchHistory($json)", null)
    }

    fun retryNavigation() {
        evaluateJavascript("window.bookdockReader?.retryNavigation()", null)
    }

    fun restoreSyncedPosition(progress: ReadingProgress, requestedAt: Long) {
        val updatedAt = progress.updatedAtMs ?: return
        evaluateJavascript("window.bookdockReader?.restoreSyncedPosition(${progress.toRestoreJson()}, $updatedAt, $requestedAt)", null)
    }

    fun applyAppearance(themeSource: ReaderThemeSource, systemDark: Boolean) {
        val json = themeSource.toJson().toString()
        evaluateJavascript("window.bookdockReader?.applyAppearance($json, $systemDark)", null)
    }

    fun resolveAppearancePatch(
        themeSource: ReaderThemeSource,
        systemDark: Boolean,
        kind: String,
        id: String?,
        forBook: Boolean,
        mode: String? = null,
    ) {
        val sourceJson = themeSource.toJson().toString()
        val actionJson = JSONObject()
            .put("kind", kind)
            .put("id", id ?: JSONObject.NULL)
            .apply { if (mode != null) put("mode", mode) }
            .toString()
        evaluateJavascript(
            "window.bookdockReader?.resolveAppearancePatch($sourceJson, $systemDark, $actionJson, $forBook)",
            null,
        )
    }

    fun jumpToReplacement(href: String, textOffset: Int?, replacement: String?) {
        val escapedHref = JSONObject.quote(href)
        val offsetArg = textOffset?.toString() ?: "null"
        val replacementArg = if (replacement != null) JSONObject.quote(replacement) else "null"
        evaluateJavascript("window.bookdockReader?.jumpToReplacement($escapedHref, $offsetArg, $replacementArg)", null)
    }

    fun countReplacements(requestId: Long, rules: JSONArray) {
        evaluateJavascript("window.bookdockReader?.countReplacements($requestId, $rules)", null)
    }

    fun setPrefetchActive(active: Boolean) {
        evaluateJavascript("window.bookdockReader?.setPrefetchActive($active)", null)
    }

    fun startAutoReading(mode: AutoReadingMode, speed: Int) {
        val payload = JSONObject()
            .put("action", "start")
            .put("mode", mode.wire)
            .put("speed", speed.coerceIn(1, 100))
        evaluateJavascript("window.bookdockReader?.autoReading($payload)", null)
    }

    fun configureAutoReading(mode: AutoReadingMode, speed: Int) {
        val payload = JSONObject()
            .put("action", "configure")
            .put("mode", mode.wire)
            .put("speed", speed.coerceIn(1, 100))
        evaluateJavascript("window.bookdockReader?.autoReading($payload)", null)
    }

    fun pauseAutoReading() {
        evaluateJavascript("window.bookdockReader?.autoReading({ action: 'pause' })", null)
    }

    fun stopAutoReading() {
        evaluateJavascript("window.bookdockReader?.autoReading({ action: 'stop' })", null)
    }

    fun prepareMediaOverlay() {
        evaluateJavascript("window.bookdockReader?.mediaOverlay('prepare')", null)
    }

    fun highlightMediaOverlayCue(sectionIndex: Int, cueIndex: Int) {
        evaluateJavascript(
            "window.bookdockReader?.mediaOverlay('highlight', { sectionIndex: $sectionIndex, cueIndex: $cueIndex })",
            null,
        )
    }

    fun clearMediaOverlayHighlight() {
        evaluateJavascript("window.bookdockReader?.mediaOverlay('clearHighlight')", null)
    }

    fun toggleMediaOverlay() {
        evaluateJavascript("window.bookdockReader?.mediaOverlay('toggle')", null)
    }

    fun pauseMediaOverlay() {
        evaluateJavascript("window.bookdockReader?.mediaOverlay('pause')", null)
    }

    fun stopMediaOverlay() {
        evaluateJavascript("window.bookdockReader?.mediaOverlay('stop')", null)
    }

    private var nextMediaOverlayRequest = 0L
    private val mediaOverlaySectionRequests = ConcurrentHashMap<Long, CompletableDeferred<MediaOverlayState?>>()

    suspend fun loadMediaOverlaySection(sectionIndex: Int): MediaOverlayState? {
        val requestId = ++nextMediaOverlayRequest
        val waiter = CompletableDeferred<MediaOverlayState?>()
        mediaOverlaySectionRequests[requestId] = waiter
        return try {
            evaluateJavascript(
                "window.bookdockReader?.mediaOverlay('loadSection', { requestId: $requestId, sectionIndex: $sectionIndex })",
                null,
            )
            withTimeout(10_000L) { waiter.await() }
        } catch (_: Exception) {
            null
        } finally {
            mediaOverlaySectionRequests.remove(requestId)
        }
    }

    private var nextSpeechRequest = 0L
    private val speechRequests = ConcurrentHashMap<Long, CompletableDeferred<Any?>>()

    private fun parseSpeechSegment(obj: JSONObject): app.bookdock.android.model.SpeechSegment? {
        val text = obj.optString("text", "")
        val cfi = obj.optString("cfi", "")
        if (!cfi.startsWith("epubcfi(") || text.isEmpty() || text.length > 20_000) return null
        val lang = obj.optString("language").ifBlank { null }
        val sectionIndex = obj.optInt("sectionIndex", -1)
        val chapter = obj.optString("chapter").ifBlank { null }
        return app.bookdock.android.model.SpeechSegment(
            text = text,
            cfi = cfi,
            language = lang,
            sectionIndex = sectionIndex,
            chapter = chapter,
        )
    }

    suspend fun speechCommand(
        action: String,
        segment: app.bookdock.android.model.SpeechSegment? = null,
        start: Int? = null,
        length: Int? = null,
    ): app.bookdock.android.model.SpeechSegment? {
        val requestId = ++nextSpeechRequest
        val waiter = CompletableDeferred<Any?>()
        speechRequests[requestId] = waiter
        val payload = JSONObject().put("action", action).apply {
            if (segment != null) {
                put("segment", JSONObject().put("text", segment.text).put("cfi", segment.cfi))
            }
            if (start != null) put("start", start)
            if (length != null) put("length", length)
        }
        try {
            evaluateJavascript("window.bookdockReader?.speech($requestId, $payload)", null)
            val result = withTimeout(15_000L) { waiter.await() }
            if (result !is JSONObject) return null
            return parseSpeechSegment(result)
        } finally {
            speechRequests.remove(requestId)
        }
    }

    suspend fun speechPeek(): List<app.bookdock.android.model.SpeechSegment> =
        speechSegmentList(JSONObject().put("action", "peek"))

    suspend fun speechBatch(limit: Int = 48): List<app.bookdock.android.model.SpeechSegment> =
        speechSegmentList(JSONObject().put("action", "batch").put("limit", limit.coerceIn(1, 128)))

    private suspend fun speechSegmentList(payload: JSONObject): List<app.bookdock.android.model.SpeechSegment> {
        val requestId = ++nextSpeechRequest
        val waiter = CompletableDeferred<Any?>()
        speechRequests[requestId] = waiter
        return try {
            evaluateJavascript("window.bookdockReader?.speech($requestId, $payload)", null)
            val result = withTimeout(10_000L) { waiter.await() }
            if (result !is JSONArray) return emptyList()
            buildList {
                for (i in 0 until result.length()) {
                    val obj = result.optJSONObject(i) ?: continue
                    parseSpeechSegment(obj)?.let(::add)
                }
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            speechRequests.remove(requestId)
        }
    }

    fun stopSpeechImmediate() {
        val pending = speechRequests.values.toList()
        speechRequests.clear()
        pending.forEach { it.cancel() }
        evaluateJavascript("window.bookdockReader?.speech(0, { action: 'stop' })", null)
    }

    fun closeFootnote() {
        evaluateJavascript("window.bookdockReader?.closeFootnote()", null)
    }

    private var nextNotesExportRequest = 0L
    private var notesExportRequest: Pair<Long, CompletableDeferred<String>>? = null

    private var nextAiRequest = 0L
    private val aiContextRequests = mutableMapOf<Long, CompletableDeferred<JSONObject>>()
    private val aiAttachmentRequests = mutableMapOf<Long, CompletableDeferred<String>>()
    private val aiToolRequests = mutableMapOf<Long, CompletableDeferred<String>>()
    private val aiJumpRequests = mutableMapOf<Long, CompletableDeferred<Boolean>>()

    suspend fun aiContext(cfi: String?, includeChapter: Boolean): JSONObject {
        val requestId = ++nextAiRequest
        val result = CompletableDeferred<JSONObject>()
        aiContextRequests[requestId] = result
        try {
            val cfiArg = if (cfi.isNullOrBlank()) "null" else JSONObject.quote(cfi)
            evaluateJavascript("window.bookdockReader?.aiContext($requestId, $cfiArg, $includeChapter)", null)
            return withTimeout(15_000L) { result.await() }
        } finally {
            aiContextRequests.remove(requestId)
        }
    }

    suspend fun aiAttachment(href: String, nextHref: String): String {
        val requestId = ++nextAiRequest
        val result = CompletableDeferred<String>()
        aiAttachmentRequests[requestId] = result
        try {
            evaluateJavascript(
                "window.bookdockReader?.aiAttachment($requestId, ${JSONObject.quote(href)}, ${JSONObject.quote(nextHref)})",
                null,
            )
            return withTimeout(30_000L) { result.await() }
        } finally {
            aiAttachmentRequests.remove(requestId)
        }
    }

    suspend fun aiBookTool(name: String, arguments: JSONObject, readingScope: String): String {
        val requestId = ++nextAiRequest
        val toolId = "ai-tool-$requestId"
        val result = CompletableDeferred<String>()
        aiToolRequests[requestId] = result
        result.invokeOnCompletion { cause ->
            if (cause != null) {
                evaluateJavascript("window.bookdockReader?.cancelAiRead(${JSONObject.quote(toolId)})", null)
            }
        }
        try {
            val payload = JSONObject()
                .put("id", toolId)
                .put("name", name)
                .put("arguments", arguments)
                .put("readingScope", readingScope)
            evaluateJavascript("window.bookdockReader?.aiBookTool($requestId, $payload)", null)
            return withTimeout(120_000L) { result.await() }
        } finally {
            aiToolRequests.remove(requestId)
        }
    }

    suspend fun jumpToCitation(cfi: String?, href: String?, chapterIndex: Int, quote: String?): Boolean {
        val requestId = ++nextAiRequest
        val result = CompletableDeferred<Boolean>()
        aiJumpRequests[requestId] = result
        try {
            val payload = JSONObject()
                .put("cfi", cfi ?: JSONObject.NULL)
                .put("href", href ?: JSONObject.NULL)
                .put("chapterIndex", chapterIndex)
                .put("quote", quote ?: JSONObject.NULL)
            evaluateJavascript("window.bookdockReader?.jumpToCitation($requestId, $payload)", null)
            return withTimeout(15_000L) { result.await() }
        } finally {
            aiJumpRequests.remove(requestId)
        }
    }

    suspend fun formatNotesExport(payload: JSONObject, format: String, language: String): String {
        val requestId = ++nextNotesExportRequest
        val result = CompletableDeferred<String>()
        notesExportRequest = requestId to result
        try {
            val args = "$requestId, $payload, ${JSONObject.quote(format)}, ${JSONObject.quote(language)}"
            evaluateJavascript("window.bookdockReader?.exportNotes($args)", null)
            return withTimeout(15_000L) { result.await() }
        } finally {
            if (notesExportRequest?.first == requestId) notesExportRequest = null
        }
    }

    fun clearSelection() {
        evaluateJavascript("window.bookdockReader?.clearSelection()", null)
    }

    fun showMarks(marks: List<ReaderMark>, revisionId: String, friends: List<ReaderMark> = emptyList()) {
        val visible = JSONArray()
        val bookmarksArr = JSONArray()
        for (mark in marks) {
            val cfi = mark.navigation(revisionId) ?: continue
            if (mark.type == ReaderMarkType.BOOKMARK) {
                bookmarksArr.put(
                    JSONObject().apply {
                        put("id", mark.id)
                        put("cfiRange", cfi)
                    },
                )
            } else {
                visible.put(
                    JSONObject().apply {
                        put("value", "$cfi|${mark.id}")
                        put("type", mark.type.rawValue)
                        put("own", "1")
                        put("color", mark.color)
                        put("style", mark.style)
                    },
                )
            }
        }
        for (mark in friends) {
            val cfi = mark.navigation(revisionId) ?: continue
            visible.put(JSONObject().put("value", "$cfi|${mark.id}").put("type", "note")
                .put("color", "#9ca3af").put("style", "dashed").put("own", "0"))
        }
        evaluateJavascript("window.bookdockReader?.marks($visible)", null)
        evaluateJavascript("window.bookdockReader?.bookmarks($bookmarksArr)", null)
    }

    fun setWordsPerMinute(value: Double?) {
        evaluateJavascript("window.bookdockReader?.setWordsPerMinute(${value ?: "null"})", null)
    }

    fun setEndOfBookState(state: JSONObject) {
        // Parse a quoted JSON literal in JS so locale text cannot break the evaluateJavascript call.
        evaluateJavascript(
            "window.bookdockReader?.setEndOfBookState(JSON.parse(${JSONObject.quote(state.toString())}))",
            null,
        )
    }

    fun requestBookmarkAction(requestId: Long, defaultLabel: String, expected: BookmarkState? = null) {
        val escaped = JSONObject.quote(defaultLabel)
        val expectedArg = expected?.takeIf { it.canToggle && it.cfi != null }?.let { state ->
            JSONObject().apply {
                put("cfi", state.cfi ?: JSONObject.NULL)
                put("id", state.id ?: JSONObject.NULL)
            }
        }?.toString() ?: "null"
        evaluateJavascript("window.bookdockReader?.bookmarkAction($requestId, $escaped, $expectedArg)", null)
    }

    fun setFocusedAnnotation(cfi: String?, isFriend: Boolean = false) {
        val arg = if (cfi != null) JSONObject.quote(cfi) else "null"
        evaluateJavascript("window.bookdockReader?.setFocusedAnnotation($arg, $isFriend)", null)
    }

    private fun readLocalRange(file: File, offset: Long, length: Int): ByteArray {
        val fileLen = file.length()
        if (offset < 0 || offset >= fileLen || length <= 0) return ByteArray(0)
        val toRead = minOf(length.toLong(), fileLen - offset).toInt()
        val buf = ByteArray(toRead)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            raf.readFully(buf)
        }
        return buf
    }

    internal companion object {
        private const val TAG = "BookdockReader"
        internal const val HOST = "appassets.androidplatform.net"
        internal const val ORIGIN = "https://$HOST"
        val ORIGIN_URI = ORIGIN.toUri()

        fun parseManifestEntryPaths(manifestJson: String): List<String> = try {
            val obj = JSONObject(manifestJson)
            val entries = obj.optJSONArray("entries")
            buildList {
                if (entries != null) {
                    for (i in 0 until entries.length()) {
                        val entry = entries.optJSONObject(i) ?: continue
                        add(entry.optString("path", ""))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
