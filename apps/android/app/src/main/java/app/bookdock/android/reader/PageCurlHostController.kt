package app.bookdock.android.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

// Keep snapshots and the curl in the publication's layout, below Compose controls.
internal class PageCurlHostController(
    private val webView: PublicationWebView,
    private val container: FrameLayout,
) {
    enum class TurnDirection(val wire: String, val offset: Int) {
        NEXT("next", 1),
        PREVIOUS("prev", -1),
    }

    private data class Turn(
        val id: Long,
        val sourcePage: String,
        val sourceVisit: Int,
        val direction: TurnDirection,
        val travelSign: Float,
        val automatic: Boolean,
        val completion: ((Boolean) -> Unit)?,
        val grabX: Float? = null,
        val grabY: Float,
        var travel: Float = 0f,
        var lift: Float = 0f,
        val submitted: CompletableDeferred<Unit> = CompletableDeferred(),
        var isVisible: Boolean = false,
        var settling: Boolean = false,
        var committing: Boolean = false,
        var destinationPresented: Boolean = false,
        var animationFinished: Boolean = false,
    ) {
        fun pose(width: Int, height: Int): PageCurlMesh.Pose = PageCurlMesh.dragPose(
            travel = travel.toDouble(),
            lift = lift.toDouble(),
            grabX = grabX,
            grabY = grabY,
            width = max(1, width).toDouble(),
            height = max(1, height).toDouble(),
            returning = direction == TurnDirection.PREVIOUS,
        )

        fun shouldCommit(velocityX: Float, width: Int): Boolean {
            val speed = velocityX * travelSign
            val threshold = min(100f, max(38f, width * 0.18f))
            return travel >= 12f && speed > -280f &&
                (travel >= threshold || travel + max(0f, speed) * 0.14f >= threshold)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var previewJob: Job? = null
    private var snapshotCover: ImageView? = null
    private var curlView: PageCurlGlView? = null

    private var isEnabled = false
    var isReduceMotion = false
    var isChromeVisible = false
    var isActive = true
    var isRtl = false
    var isScrolling = false
    var isReady = false
    var hasSelection = false
    var footnoteOpen = false
    var sectionLoading = false
    var atStart = false
    var atBookEnd = false
    var backgroundColor: Int = Color.WHITE

    var page: String? = null
        private set
    var visit: Int = 0
        private set

    private var turnSeq = 0L
    private var turn: Turn? = null
    private var turnJob: Job? = null
    private var warmupJob: Job? = null
    private var previewOffset: Int? = null
    @Volatile private var cacheGeneration = 0
    private var prewarmSuspended = false
    private var annotationsUpdating = false
    private var appearanceUpdating = false

    // Logical page key per relative offset (0 = current, +1/-1 = adjacent).
    private val cachedKeys = HashMap<Int, String>()
    private val unavailableOffsets = HashSet<Int>()
    private var preferredDirection: TurnDirection = TurnDirection.NEXT

    // Drag gesture tracking state.
    private var consumeUntilUp = false
    private var tracking = false
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastMovementMs = 0L
    private var blockedTap = false
    private var velocityTracker: VelocityTracker? = null
    private lateinit var intent: PageCurlGesture.Intent
    private var queuedTap: TurnDirection? = null
    private var queuedAt = 0L
    private val density = webView.resources.displayMetrics.density
    private val dragSlopPx = max(5f * density, ViewConfiguration.get(webView.context).scaledTouchSlop.toFloat())

    val shouldIgnoreTap: Boolean
        get() = dragging || blockedTap

    private val usesCurlGestures: Boolean
        get() = isEnabled && !isReduceMotion && !isScrolling

    val canUseCurl: Boolean
        get() = usesCurlGestures && isActive && !isChromeVisible && isReady &&
            page != null && !hasSelection && !footnoteOpen && !sectionLoading

    fun setEnabled(enabled: Boolean) {
        if (isEnabled == enabled) return
        if (!enabled) {
            cancelActiveTurn()
            teardownOverlay()
        }
        isEnabled = enabled
        updateSystemGestureExclusion()
        webView.setNativeCurl(enabled && !isReduceMotion && !isScrolling)
        if (enabled) {
            ensureOverlay()
            schedulePrewarm()
        }
    }

    fun syncState(
        enabled: Boolean,
        scrolling: Boolean,
        reduceMotion: Boolean,
        active: Boolean,
        chromeVisible: Boolean,
        rtl: Boolean,
        ready: Boolean,
        hasSelection: Boolean,
        footnoteOpen: Boolean,
        sectionLoading: Boolean,
        atBookEnd: Boolean,
        backgroundColor: Int,
    ) {
        val becameInactive = this.isActive && !active
        val openedChrome = !this.isChromeVisible && chromeVisible
        this.isScrolling = scrolling
        this.isReduceMotion = reduceMotion
        this.isActive = active
        this.isChromeVisible = chromeVisible
        this.isRtl = rtl
        this.isReady = ready
        this.hasSelection = hasSelection
        this.footnoteOpen = footnoteOpen
        this.sectionLoading = sectionLoading
        this.atBookEnd = atBookEnd
        this.backgroundColor = backgroundColor
        curlView?.configureTheme(backgroundColor)

        val effectiveEnabled = ready && enabled && !scrolling && !reduceMotion
        if (hasSelection || footnoteOpen || chromeVisible || !active) queuedTap = null
        if (this.isEnabled != effectiveEnabled) {
            setEnabled(effectiveEnabled)
        } else if (becameInactive || openedChrome) {
            cancelActiveTurn()
        }
        updateSystemGestureExclusion()
        schedulePrewarm()
    }

    fun positionDidChange(
        page: String?,
        visit: Int,
        atStart: Boolean,
        atBookEnd: Boolean,
        positionChanged: Boolean = false,
    ) {
        this.atStart = atStart
        this.atBookEnd = atBookEnd
        if (visit < this.visit) return
        val pageChanged = this.page != page || this.visit != visit
        this.page = page
        this.visit = visit
        if (turn?.committing == true) return
        if (pageChanged) {
            prewarmSuspended = false
            cancelActiveTurn()
            schedulePrewarm()
        } else if (positionChanged) {
            renderedPageDidChange()
        }
    }

    // The visible sheet keeps its own textures until the gesture settles.
    // New captures and the next turn must use the updated live page.
    fun renderedPageDidChange() {
        clearCache()
        schedulePrewarm()
    }

    fun setAnnotationsUpdating(updating: Boolean) {
        annotationsUpdating = updating
        renderedPageDidChange()
    }

    fun setAppearanceUpdating(updating: Boolean) {
        if (!updating && !appearanceUpdating) return
        appearanceUpdating = updating
        if (updating) clearCache() else renderedPageDidChange()
    }

    fun onTrimMemory() {
        prewarmSuspended = true
        clearCache()
    }

    fun onBoundsChanged() {
        cancelActiveTurn()
        schedulePrewarm()
    }

    fun cancelActiveTurn() {
        queuedTap = null
        if (dragging) consumeUntilUp = true
        resetGesture()
        turnJob?.cancel()
        turnJob = null
        val completion = turn?.completion
        turn = null
        curlView?.stopAndClear(clearTextures = false)
        if (previewJob == null) hideCover()
        clearCache()
        completion?.invoke(true)
    }

    fun detach() {
        if (isEnabled) webView.setNativeCurl(false)
        cancelActiveTurn()
        scope.cancel()
        teardownOverlay()
    }

    private fun clearCache() {
        cacheGeneration++
        warmupJob?.cancel()
        warmupJob = null
        previewOffset = null
        cachedKeys.clear()
        unavailableOffsets.clear()
        curlView?.clearCachedTextures()
    }

    private fun isBoundary(direction: TurnDirection): Boolean =
        if (direction == TurnDirection.NEXT) atBookEnd else atStart

    private fun travelSign(direction: TurnDirection): Float =
        if ((direction == TurnDirection.NEXT) == isRtl) 1f else -1f

    private fun prewarmOffsets(): List<Int> {
        val activeTurn = turn
        val offsets = if (activeTurn != null && !activeTurn.destinationPresented) {
            if (activeTurn.settling || activeTurn.isVisible) return emptyList()
            listOf(activeTurn.direction.offset)
        } else {
            val step = preferredDirection.offset
            listOf(step, -step)
        }
        return offsets.filter { offset ->
            !isBoundary(if (offset > 0) TurnDirection.NEXT else TurnDirection.PREVIOUS) &&
                !cachedKeys.containsKey(offset) && !unavailableOffsets.contains(offset)
        }
    }

    fun schedulePrewarm() {
        if (prewarmSuspended || annotationsUpdating || appearanceUpdating || !canUseCurl) return
        if (warmupJob != null || turn?.settling == true) return
        cachedKeys.entries.removeAll { curlView?.hasTexture(it.value) != true }
        val currentPage = page ?: return
        if (webView.width <= 0 || webView.height <= 0) return
        val offsets = prewarmOffsets()
        if (offsets.isEmpty() && cachedKeys.containsKey(0)) return
        ensureOverlay()
        val view = curlView ?: return
        if (!view.isGlAvailable) return

        val generation = cacheGeneration
        warmupJob = scope.launch {
            try {
                previewJob?.join()
                waitForPresentation()
                val cover = captureCurrent(currentPage, generation) ?: return@launch
                if (turn?.sourcePage == currentPage) showScene()

                for (attempt in 0..1) {
                    var shouldRetry = false
                    for (offset in prewarmOffsets()) {
                        if (!canUseCurl || cacheGeneration != generation) return@launch
                        val result = captureNeighbor(offset, currentPage, cover)
                        if (cacheGeneration != generation) return@launch
                        when (result) {
                            is NeighborCapture.Unavailable -> unavailableOffsets.add(offset)
                            is NeighborCapture.Retry -> shouldRetry = true
                            is NeighborCapture.Captured -> {
                                val uploaded = uploadBitmap(view, result.page, result.bitmap) {
                                    cacheGeneration == generation
                                }
                                if (uploaded && cacheGeneration == generation) {
                                    cachedKeys[offset] = result.page
                                    if (turn?.sourcePage == currentPage) showScene()
                                }
                            }
                        }
                    }
                    if (attempt == 0 && shouldRetry && prewarmOffsets().isNotEmpty()) {
                        delay(100)
                    } else {
                        break
                    }
                }
            } catch (_: CancellationException) {
            } finally {
                if (warmupJob === currentCoroutineContext().job) warmupJob = null
            }
        }
    }

    private sealed interface NeighborCapture {
        data object Unavailable : NeighborCapture
        data object Retry : NeighborCapture
        data class Captured(val page: String, val bitmap: Bitmap) : NeighborCapture
    }

    private suspend fun captureCurrent(expectedPage: String, generation: Int): Bitmap? {
        val view = curlView ?: return null
        val bitmap = captureWebViewBitmap() ?: return null
        val live = webView.curlPageKeySync()
        if (live != expectedPage || cacheGeneration != generation) {
            bitmap.recycle()
            return null
        }
        val copyForCover = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        if (cachedKeys[0] != expectedPage || !view.hasTexture(expectedPage)) {
            val uploaded = uploadBitmap(view, expectedPage, bitmap) { cacheGeneration == generation }
            if (!uploaded || cacheGeneration != generation) {
                copyForCover?.recycle()
                return null
            }
            cachedKeys[0] = expectedPage
        } else {
            bitmap.recycle()
        }
        return copyForCover
    }

    private suspend fun captureNeighbor(
        offset: Int,
        sourcePage: String,
        cover: Bitmap,
    ): NeighborCapture {
        previewJob = currentCoroutineContext().job
        previewOffset = offset
        showCover(cover)
        var destination: String? = null
        var bitmap: Bitmap? = null
        val restored: Pair<String, String>?
        try {
            // The cover must reach the screen before the paginator moves.
            waitForPresentation()
            val result = webView.curlPreviewBegin(offset, sourcePage)
            if (result == false) return NeighborCapture.Unavailable
            destination = result as? String
            if (destination != null) {
                waitForPresentation()
                bitmap = captureWebViewBitmap()
            }
        } finally {
            try {
                // A cancelled drag can interrupt even the begin response. Always unlock the paginator.
                restored = withContext(NonCancellable) {
                    if (!webView.isAttachedToWindow) return@withContext null
                    val pages = webView.curlPreviewEnd()
                    if (pages != null || destination != null) waitForPresentation()
                    pages
                }
            } finally {
                previewJob = null
                previewOffset = null
                hideCover()
            }
        }
        if (destination != null && bitmap != null &&
            restored?.first == destination && restored.second == sourcePage
        ) return NeighborCapture.Captured(destination, bitmap)
        bitmap?.recycle()
        return NeighborCapture.Retry
    }

    fun handleTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            consumeUntilUp = false
            blockedTap = false
            queuedTap = null
            resetGesture()
        }
        if (consumeUntilUp) return true
        if (!canUseCurl) {
            if (tracking || dragging) {
                resetGesture()
                if (turn?.settling == false) settle(commit = false)
            }
            return false
        }
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            if (event.pointerCount != 1) return false
            tracking = true
            dragging = false
            downX = event.x
            downY = event.y
            lastX = event.x
            lastMovementMs = event.eventTime
            intent = PageCurlGesture.Intent(dragSlopPx, density)
            velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
            return false
        }
        if (!tracking) return false
        velocityTracker?.addMovement(event)
        if (event.x != lastX) {
            lastMovementMs = event.eventTime
            lastX = event.x
        }

        when (action) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                blockedTap = true
                consumeUntilUp = dragging
                resetGesture()
                if (turn?.settling == false) settle(commit = false)
                return consumeUntilUp
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (!dragging) {
                    val dir = intent.claim(
                        dx, dy, downX / webView.width.coerceAtLeast(1), downY / webView.height.coerceAtLeast(1),
                        event.eventTime,
                    ) ?: return false
                    val turnDir = if (dir == travelSign(TurnDirection.NEXT)) TurnDirection.NEXT else TurnDirection.PREVIOUS
                    if (isBoundary(turnDir) || (turn != null && turn?.destinationPresented != true)) {
                        consumeUntilUp = true
                        resetGesture()
                        blockedTap = true
                        cancelWebTouch(event)
                        return true
                    }
                    dragging = true
                    blockedTap = true
                    intent.track(dx * dir)
                    beginDragTurn(turnDir, dx, dy)
                    cancelWebTouch(event)
                    return true
                }
                updateDragTurn(dx, dy)
                return true
            }
            MotionEvent.ACTION_UP -> {
                val velocityX = if (event.eventTime - lastMovementMs > 80L) 0f else {
                    velocityTracker?.computeCurrentVelocity(1000)
                    velocityTracker?.xVelocity ?: 0f
                }
                val dx = event.x - downX
                val dy = event.y - downY
                if (!dragging) {
                    val width = webView.width.coerceAtLeast(1).toFloat()
                    val swallow = intent.vertical || PageCurlGesture.suppressTap(downX / width, dx, dy, velocityX, dragSlopPx, density)
                    resetGesture()
                    if (swallow) {
                        cancelWebTouch(event)
                        blockedTap = true
                        return true
                    }
                    return false
                }
                updateDragTurn(dx, dy)
                val activeTurn = turn
                val commit = !intent.reversed && activeTurn?.shouldCommit(velocityX / density, (webView.width / density).toInt()) == true
                blockedTap = true
                resetGesture()
                settle(commit)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                val wasDragging = dragging
                if (wasDragging) blockedTap = true
                resetGesture()
                if (wasDragging && turn?.settling == false) settle(commit = false)
                return wasDragging
            }
        }
        return dragging
    }

    private fun cancelWebTouch(event: MotionEvent) {
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        webView.dispatchSuperTouchEvent(cancel)
        cancel.recycle()
    }

    private fun resetGesture() {
        velocityTracker?.recycle()
        velocityTracker = null
        tracking = false
        dragging = false
    }

    private fun beginDragTurn(direction: TurnDirection, dxPx: Float, dyPx: Float) {
        val currentPage = page ?: return
        prewarmSuspended = false
        turn?.let { complete(it) }
        val widthPx = webView.width.coerceAtLeast(1)
        val heightPx = webView.height.coerceAtLeast(1)
        val originX = (downX / widthPx).coerceIn(0f, 1f)
        // Both directions carry the grab point so the sheet's free edge stays under the finger.
        val grabX = if (isRtl) 1f - originX else originX
        val grabY = (downY / heightPx).coerceIn(0f, 1f)
        val sign = travelSign(direction)
        val newTurn = Turn(
            id = ++turnSeq,
            sourcePage = currentPage,
            sourceVisit = visit,
            direction = direction,
            travelSign = sign,
            automatic = false,
            completion = null,
            grabX = grabX,
            grabY = grabY,
            travel = (dxPx / density) * sign,
            lift = dyPx / density,
        )
        turn = newTurn
        if (showScene()) {
            warmupJob?.cancel()
            warmupJob = null
        } else {
            if (previewOffset != null && previewOffset != direction.offset) {
                warmupJob?.cancel()
                warmupJob = null
            }
            schedulePrewarm()
        }
    }

    private fun updateDragTurn(dxPx: Float, dyPx: Float) {
        val active = turn ?: return
        if (active.settling) return
        intent.track(dxPx * active.travelSign)
        active.travel = (dxPx / density) * active.travelSign
        active.lift = dyPx / density
        if (active.isVisible) {
            val pose = active.pose(
                (webView.width / density).toInt().coerceAtLeast(1),
                (webView.height / density).toInt().coerceAtLeast(1),
            )
            curlView?.updatePose(pose)
        }
    }

    fun performAnimatedTurn(direction: TurnDirection, completion: ((Boolean) -> Unit)? = null): Boolean {
        val existing = turn
        if (existing != null) {
            if (!existing.destinationPresented) {
                if (completion == null && existing.settling && !dragging && !blockedTap) {
                    queuedTap = direction
                    queuedAt = SystemClock.elapsedRealtime()
                }
                completion?.invoke(true)
                return true
            }
            complete(existing)
        }
        val currentPage = page
        if (!canUseCurl || currentPage == null) return false
        if (isBoundary(direction)) {
            completion?.invoke(true)
            return true
        }
        prewarmSuspended = false
        val tapTurn = Turn(
            id = ++turnSeq,
            sourcePage = currentPage,
            sourceVisit = visit,
            direction = direction,
            travelSign = travelSign(direction),
            automatic = completion != null,
            completion = completion,
            grabY = 0.72f,
        )
        turn = tapTurn
        showScene()
        settle(commit = true)
        return true
    }

    private fun showScene(settling: Boolean = false): Boolean {
        val active = turn ?: return false
        if (active.settling != settling || active.isVisible) return false
        val currentKey = cachedKeys[0] ?: return false
        val adjacentKey = cachedKeys[active.direction.offset] ?: return false
        val view = curlView ?: return false
        if (!view.isGlAvailable || !view.hasTexture(currentKey) || !view.hasTexture(adjacentKey)) return false
        view.configureTheme(backgroundColor)
        val pose = active.pose(
            (webView.width / density).toInt().coerceAtLeast(1),
            (webView.height / density).toInt().coerceAtLeast(1),
        )
        view.startScene(
            currentKey = currentKey,
            adjacentKey = adjacentKey,
            mirrored = isRtl,
            returning = active.direction == TurnDirection.PREVIOUS,
            pose = pose,
            onSubmitted = { active.submitted.complete(Unit) },
        )
        active.isVisible = true
        return true
    }

    private fun settle(commit: Boolean) {
        val active = turn ?: return
        if (active.settling) return
        active.settling = true
        turnJob?.cancel()

        if (!commit) {
            animate(active, commit = false)
            return
        }

        // A ready scene animates immediately, independently of WebView and TextureView callbacks.
        if (active.isVisible) {
            warmupJob?.cancel()
            animate(active, commit = true)
        }

        val id = active.id
        turnJob = scope.launch {
            warmupJob?.join()
            previewJob?.join()
            if (turn?.id != id) return@launch
            if (!active.isVisible && showScene(settling = true)) animate(active, commit = true)

            val view = curlView
            val generation = cacheGeneration
            val step = active.direction.offset
            // When no adjacent texture exists (including chapter boundaries), freeze the
            // source and capture the actual destination after one real navigation.
            val cover = if (!active.isVisible && view?.isGlAvailable == true) {
                captureCurrent(active.sourcePage, generation)
            } else null
            if (cover != null) {
                showCover(cover)
                waitForPresentation()
            } else if (active.isVisible) {
                // Only delay the live page change. A late submission never cancels the curl.
                withTimeoutOrNull(80L) { active.submitted.await() }
            }
            if (turn?.id != id) return@launch
            active.committing = true
            val committed = webView.curlTurn(
                direction = active.direction.wire,
                automatic = active.automatic,
                sourcePage = active.sourcePage,
                sourceVisit = active.sourceVisit,
            )
            if (turn?.id != id) return@launch
            if (committed == null) {
                clearCache()
                animate(active, commit = false)
                return@launch
            }
            waitForPresentation()
            if (turn?.id != id) return@launch
            if (visit > committed.second) {
                cancelActiveTurn()
                schedulePrewarm()
                return@launch
            }
            if (cover != null && view != null && cacheGeneration == generation &&
                webView.curlPageKeySync() == committed.first
            ) {
                val bitmap = captureWebViewBitmap()
                if (bitmap != null && uploadBitmap(view, committed.first, bitmap) { cacheGeneration == generation } &&
                    turn?.id == id && cacheGeneration == generation
                ) {
                    cachedKeys[step] = committed.first
                    if (showScene(settling = true)) animate(active, commit = true)
                }
            }
            if (turn?.id != id) return@launch
            val renderMatches = cacheGeneration == generation
            val cachedDestKey = cachedKeys[step]?.takeIf { it == committed.first }
            val animateWithCache = active.isVisible && cachedDestKey != null
            val outgoingKey = if (renderMatches) cachedKeys[0] else null
            val previousKeys = if (renderMatches && cachedDestKey != null) HashMap(cachedKeys) else emptyMap()
            cachedKeys.clear()
            unavailableOffsets.clear()
            page = committed.first
            visit = committed.second
            preferredDirection = active.direction
            if (renderMatches && cachedDestKey != null) {
                cachedKeys[0] = cachedDestKey
                for ((offset, key) in previousKeys) {
                    val relative = offset - step
                    if (relative != 0 && abs(relative) <= 1) {
                        cachedKeys[relative] = key
                    }
                }
            }
            if (outgoingKey != null) {
                cachedKeys[-step] = outgoingKey
            }
            active.destinationPresented = true
            if (!renderMatches || !animateWithCache || active.animationFinished) {
                complete(active)
            }
        }
    }

    private fun animate(active: Turn, commit: Boolean) {
        val finish = {
            if (turn?.id == active.id) {
                active.animationFinished = true
                if (!commit || active.destinationPresented) {
                    complete(active)
                }
            }
        }
        val view = curlView
        if (active.isVisible && view != null) {
            val pose = active.pose(
                (webView.width / density).toInt().coerceAtLeast(1),
                (webView.height / density).toInt().coerceAtLeast(1),
            )
            val remaining = if (active.direction == TurnDirection.PREVIOUS) {
                val endpoint = if (!commit) PageCurlMesh.hiddenReturningDisplacement else 0f
                min(1f, hypot((pose.displacementX - endpoint).toDouble(), pose.displacementY.toDouble()).toFloat())
            } else {
                if (!commit) {
                    min(1f, hypot(pose.displacementX.toDouble(), pose.displacementY.toDouble()).toFloat())
                } else {
                    max(0f, 1f - pose.displacementX)
                }
            }
            view.animateTo(
                commit = commit,
                durationSeconds = max(0.14, 0.26 * remaining.toDouble()),
                completion = finish,
            )
        } else {
            finish()
        }
    }

    private fun complete(active: Turn) {
        if (previewJob == null) hideCover()
        curlView?.stopAndClear(clearTextures = false)
        turn = null
        turnJob = null
        val next = queuedTap
        queuedTap = null
        active.completion?.invoke(true)
        if (next != null && active.destinationPresented && !tracking &&
            SystemClock.elapsedRealtime() - queuedAt < 700L && canUseCurl && performAnimatedTurn(next)
        ) return
        schedulePrewarm()
    }

    private suspend fun uploadBitmap(
        view: PageCurlGlView,
        key: String,
        bitmap: Bitmap,
        isValid: () -> Boolean,
    ): Boolean = withTimeoutOrNull(1000L) {
        suspendCancellableCoroutine { cont ->
            view.uploadTexture(key, bitmap, isValid) { ok ->
                if (cont.isActive) cont.resume(ok)
            }
        }
    } ?: false

    private suspend fun waitForPresentation() {
        withTimeoutOrNull(450L) {
            suspendCancellableCoroutine { cont ->
                if (!webView.isAttachedToWindow) {
                    cont.resume(Unit)
                    return@suspendCancellableCoroutine
                }
                webView.postVisualStateCallback(
                    0L,
                    object : WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) {
                            if (!cont.isActive) return
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && webView.isHardwareAccelerated) {
                                webView.viewTreeObserver.registerFrameCommitCallback {
                                    mainHandler.post { if (cont.isActive) cont.resume(Unit) }
                                }
                            } else {
                                webView.postOnAnimation {
                                    webView.postOnAnimation { if (cont.isActive) cont.resume(Unit) }
                                }
                            }
                            webView.invalidate()
                        }
                    },
                )
            }
        }
    }

    private fun captureWebViewBitmap(): Bitmap? {
        if (!webView.isAttachedToWindow) return null
        val w = webView.width
        val h = webView.height
        if (w <= 0 || h <= 0) return null
        // A software Canvas makes Chromium repaint text through a different raster path.
        // Record only the publication, excluding the cover and Compose controls.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && webView.isHardwareAccelerated) {
            try {
                captureHardwarePage(w, h)?.let { return it }
            } catch (e: RuntimeException) {
                Log.w(TAG, "Hardware page capture failed", e)
            }
        }
        return try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { drawPublication(Canvas(it)) }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Software page capture failed", e)
            null
        }
    }

    private fun drawPublication(canvas: Canvas) {
        canvas.drawColor(backgroundColor)
        canvas.translate(-webView.scrollX.toFloat(), -webView.scrollY.toFloat())
        webView.draw(canvas)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun captureHardwarePage(width: Int, height: Int): Bitmap? {
        val node = RenderNode("BookdockPage")
        node.setPosition(0, 0, width, height)
        val canvas = node.beginRecording()
        try {
            drawPublication(canvas)
        } finally {
            node.endRecording()
        }
        val usage = HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE
        ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2, usage).use { reader ->
            val renderer = HardwareRenderer()
            try {
                renderer.setSurface(reader.surface)
                renderer.setContentRoot(node)
                val result = renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                if (result and HardwareRenderer.SYNC_REDRAW_REQUESTED.inv() != HardwareRenderer.SYNC_OK) return null
                val image = reader.acquireLatestImage() ?: return null
                image.use {
                    val buffer = image.hardwareBuffer ?: return null
                    buffer.use {
                        val page = Bitmap.wrapHardwareBuffer(buffer, null) ?: return null
                        return try {
                            page.copy(Bitmap.Config.ARGB_8888, false)
                        } finally {
                            page.recycle()
                        }
                    }
                }
            } finally {
                renderer.destroy()
                node.discardDisplayList()
            }
        }
    }

    private fun showCover(bitmap: Bitmap) {
        ensureOverlay()
        snapshotCover?.apply {
            setImageBitmap(bitmap)
            visibility = FrameLayout.VISIBLE
        }
    }

    private fun hideCover() {
        snapshotCover?.apply {
            visibility = FrameLayout.GONE
            setImageDrawable(null)
        }
    }

    private fun ensureOverlay() {
        if (curlView != null) return
        snapshotCover = ImageView(container.context).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            visibility = FrameLayout.GONE
            container.addView(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        curlView = PageCurlGlView(container.context).apply {
            configureTheme(backgroundColor)
            container.addView(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
    }

    private fun teardownOverlay() {
        curlView?.dispose()
        curlView?.let { container.removeView(it) }
        curlView = null
        snapshotCover?.let { container.removeView(it) }
        snapshotCover = null
    }

    private fun updateSystemGestureExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (!usesCurlGestures || webView.width <= 0 || webView.height <= 0) {
            webView.systemGestureExclusionRects = emptyList()
            return
        }
        // Android caps system-gesture exclusion at 200dp per edge; center it in the common thumb zone.
        val edgeWidth = (28f * density).toInt()
        val bandHeight = (200f * density).toInt().coerceAtMost(webView.height)
        val top = ((webView.height * 0.68f) - bandHeight * 0.5f).toInt().coerceIn(0, webView.height - bandHeight)
        val w = webView.width
        webView.systemGestureExclusionRects = listOf(
            Rect(0, top, edgeWidth, top + bandHeight),
            Rect((w - edgeWidth).coerceAtLeast(0), top, w, top + bandHeight),
        )
    }

    companion object {
        private const val TAG = "PageCurlHost"
    }
}
