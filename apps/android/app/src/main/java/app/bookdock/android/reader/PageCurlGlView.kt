package app.bookdock.android.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/** Renders a page curl above the publication in the same window. */
internal class PageCurlGlView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val glThread = HandlerThread("BookdockPageCurlGL").apply { start() }
    private val glHandler = Handler(glThread.looper)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var windowSurface: Surface? = null
    private var program = 0
    private var vbo = 0
    private var glReady = false
    @Volatile private var glFailed = false
    @Volatile private var disposed = false

    // Attribute & uniform locations.
    private var locPageSize = 0
    private var locIsDark = 0
    private var locShadowHeight = 0
    private var locPaperBackColor = 0
    private var locShadowLine = 0
    private var locConeAxis = 0
    private var locConeSource = 0
    private var locConeApexSource = 0
    private var locFreeCrest = 0
    private var locFreeTail = 0
    private var locFreeEnd = 0
    private var locTopCrest = 0
    private var locTopTail = 0
    private var locTopEnd = 0
    private var locBottomCrest = 0
    private var locBottomTail = 0
    private var locBottomEnd = 0
    private var locUnfoldedFreeCrest = 0
    private var locUnfoldedFreeTail = 0
    private var locUnfoldedFreeEnd = 0
    private var locUnfoldedTopCrest = 0
    private var locUnfoldedTopTail = 0
    private var locUnfoldedTopEnd = 0
    private var locUnfoldedBottomCrest = 0
    private var locUnfoldedBottomTail = 0
    private var locUnfoldedBottomEnd = 0
    private var locTexture = 0

    private val sheetMesh = PageCurlMesh()
    private val baseMesh = PageCurlMesh()
    private val vertexBuffer = ByteBuffer
        .allocateDirect(PageCurlMesh.MAX_FLOATS * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    // Resident texture bank capped at 3 full-screen pages (current + adjacent).
    private val textures = LinkedHashMap<String, Int>()
    private val uploadedKeys = ConcurrentHashMap.newKeySet<String>()
    private val waitingActions = ArrayList<() -> Unit>()
    private val renderQueued = AtomicBoolean(false)

    private var pixelsWide = 1
    private var pixelsHigh = 1
    private var baseKey: String? = null
    private var sheetKey: String? = null
    // A visible scene keeps drawing from these ids after the bank drops or replaces their keys.
    private var baseTexture = 0
    private var sheetTexture = 0
    private val retiredTextures = ArrayList<Int>()
    private var mirrored = false
    @Volatile private var returning = false
    @Volatile private var currentPose = PageCurlMesh.Pose(0f, 0f, 0.72f)
    private var paperBackR = 0.92f
    private var paperBackG = 0.91f
    private var paperBackB = 0.88f
    private var isDarkTheme = false
    private var sceneVisible = false

    private var activeAnimation: PageCurlAnimation? = null
    private var frameCallback: Choreographer.FrameCallback? = null
    private var sceneGeneration = 0L

    val isGlAvailable: Boolean get() = !glFailed && !disposed

    init {
        isOpaque = false
        alpha = WARM_ALPHA
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            isForceDarkAllowed = false
        }
        surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        pixelsWide = width.coerceAtLeast(1)
        pixelsHigh = height.coerceAtLeast(1)
        glHandler.post { initEgl(surface) }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        pixelsWide = width.coerceAtLeast(1)
        pixelsHigh = height.coerceAtLeast(1)
        execute {
            GLES30.glViewport(0, 0, pixelsWide, pixelsHigh)
            if (sceneVisible) renderInternal()
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        glHandler.post { releaseEgl() }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun execute(action: () -> Unit) {
        if (disposed || glFailed) return
        glHandler.post {
            if (disposed || glFailed) return@post
            if (glReady) {
                try {
                    action()
                } catch (e: Throwable) {
                    Log.e(TAG, "GL error: ${e.message}")
                    glFailed = true
                }
            } else {
                waitingActions.add(action)
            }
        }
    }

    fun configureTheme(backgroundColor: Int) {
        val r = Color.red(backgroundColor) / 255.0f
        val g = Color.green(backgroundColor) / 255.0f
        val b = Color.blue(backgroundColor) / 255.0f
        val luminance = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val dark = luminance < 0.45f
        val backR = if (dark) min(1f, r + 0.012f) else max(0f, r * 0.998f)
        val backG = if (dark) min(1f, g + 0.012f) else max(0f, g * 0.998f)
        val backB = if (dark) min(1f, b + 0.012f) else max(0f, b * 0.996f)
        execute {
            isDarkTheme = dark
            paperBackR = backR
            paperBackG = backG
            paperBackB = backB
        }
    }

    /**
     * Uploads a bitmap into the resident GL texture bank and recycles its CPU memory immediately.
     * Keeps at most [MAX_TEXTURES] entries, evicting the oldest non-scene texture first.
     */
    fun uploadTexture(
        key: String,
        bitmap: Bitmap,
        isValid: () -> Boolean,
        onDone: (Boolean) -> Unit,
    ) {
        if (disposed || glFailed) {
            bitmap.recycle()
            mainHandler.post { onDone(false) }
            return
        }
        execute {
            var accepted = false
            var textureId = 0
            try {
                if (isValid() && !bitmap.isRecycled) {
                    val ids = IntArray(1)
                    GLES30.glGenTextures(1, ids, 0)
                    textureId = ids[0]
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
                    GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
                    val err = GLES30.glGetError()
                    if (err == GLES30.GL_NO_ERROR && isValid()) {
                        deleteTexture(key)
                        textures[key] = textureId
                        uploadedKeys.add(key)
                        textureId = 0
                        evictOverflowTextures()
                        accepted = true
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "uploadTexture failed for $key: ${e.message}")
            } finally {
                if (textureId != 0) GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
                if (!bitmap.isRecycled) bitmap.recycle()
            }
            mainHandler.post { onDone(accepted) }
        }
    }

    fun hasTexture(key: String): Boolean = uploadedKeys.contains(key)

    fun startScene(
        currentKey: String,
        adjacentKey: String,
        mirrored: Boolean,
        returning: Boolean,
        pose: PageCurlMesh.Pose,
        onSubmitted: () -> Unit,
    ) {
        stopAnimation()
        val sheet = if (returning) adjacentKey else currentKey
        val base = if (returning) currentKey else adjacentKey
        val generation = ++sceneGeneration
        this.returning = returning
        currentPose = pose
        execute {
            if (!textures.containsKey(base) || !textures.containsKey(sheet)) return@execute
            // Touch LRU order so eviction never drops active scene pages.
            textures[base] = textures.remove(base)!!
            textures[sheet] = textures.remove(sheet)!!
            releaseRetiredTextures()
            this.baseKey = base
            this.sheetKey = sheet
            this.baseTexture = textures.getValue(base)
            this.sheetTexture = textures.getValue(sheet)
            this.mirrored = mirrored
            this.sceneVisible = true
            // The producer can submit while TextureView is transparent. The consumer may
            // not report a texture update until after it becomes visible.
            if (renderInternal()) {
                mainHandler.post {
                    if (generation == sceneGeneration && !disposed) {
                        alpha = 1f
                        onSubmitted()
                    }
                }
            }
        }
    }

    fun updatePose(pose: PageCurlMesh.Pose) {
        currentPose = pose
        if (renderQueued.compareAndSet(false, true)) {
            execute {
                renderQueued.set(false)
                if (sceneVisible) renderInternal()
            }
        }
    }

    fun animateTo(
        commit: Boolean,
        durationSeconds: Double,
        completion: () -> Unit,
    ) {
        stopAnimation()
        activeAnimation = PageCurlAnimation(currentPose, returning, commit, durationSeconds, completion)
        scheduleAnimationTick()
    }

    private fun scheduleAnimationTick() {
        val cb = Choreographer.FrameCallback { frameTimeNanos ->
            frameCallback = null
            val anim = activeAnimation ?: return@FrameCallback
            currentPose = anim.advance(frameTimeNanos)
            if (renderQueued.compareAndSet(false, true)) {
                execute {
                    renderQueued.set(false)
                    if (sceneVisible) renderInternal()
                }
            }
            if (anim.finished) {
                activeAnimation = null
                anim.completion()
            } else {
                scheduleAnimationTick()
            }
        }
        frameCallback = cb
        Choreographer.getInstance().postFrameCallback(cb)
    }

    private fun stopAnimation() {
        frameCallback?.let { Choreographer.getInstance().removeFrameCallback(it) }
        frameCallback = null
        activeAnimation = null
    }

    fun stopAndClear(clearTextures: Boolean = false) {
        stopAnimation()
        sceneGeneration++
        alpha = WARM_ALPHA
        execute {
            sceneVisible = false
            baseKey = null
            sheetKey = null
            baseTexture = 0
            sheetTexture = 0
            releaseRetiredTextures()
            if (clearTextures) {
                for (id in textures.values) {
                    GLES30.glDeleteTextures(1, intArrayOf(id), 0)
                }
                textures.clear()
                uploadedKeys.clear()
            }
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        }
    }

    /** Drops cached pages; a visible scene keeps its own textures until the gesture settles. */
    fun clearCachedTextures() {
        uploadedKeys.clear()
        execute {
            for (key in textures.keys.toList()) deleteTexture(key)
            uploadedKeys.clear()
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        stopAnimation()
        sceneGeneration++
        glHandler.post {
            releaseEgl()
            glThread.quitSafely()
        }
    }

    private fun evictOverflowTextures() {
        while (textures.size > MAX_TEXTURES) {
            val victim = textures.keys.firstOrNull { it != baseKey && it != sheetKey } ?: break
            deleteTexture(victim)
            uploadedKeys.remove(victim)
        }
    }

    // Textures still drawn by the visible scene outlive their bank entry until the scene stops.
    private fun deleteTexture(key: String) {
        val id = textures.remove(key) ?: return
        if (sceneVisible && (id == baseTexture || id == sheetTexture)) retiredTextures.add(id)
        else GLES30.glDeleteTextures(1, intArrayOf(id), 0)
    }

    private fun releaseRetiredTextures() {
        for (id in retiredTextures) GLES30.glDeleteTextures(1, intArrayOf(id), 0)
        retiredTextures.clear()
    }

    private fun renderInternal(): Boolean {
        if (!glReady || eglSurface === EGL14.EGL_NO_SURFACE) return false
        if (baseTexture == 0 || sheetTexture == 0) return false

        GLES30.glViewport(0, 0, pixelsWide, pixelsHigh)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClearDepthf(1.0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(program)
        GLES30.glUniform2f(locPageSize, pixelsWide.toFloat(), pixelsHigh.toFloat())
        GLES30.glUniform1f(locIsDark, if (isDarkTheme) 1.0f else 0.0f)
        GLES30.glUniform4f(locPaperBackColor, paperBackR, paperBackG, paperBackB, 1.0f)
        GLES30.glUniform1i(locTexture, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, STRIDE_BYTES, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, STRIDE_BYTES, 2 * Float.SIZE_BYTES)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, STRIDE_BYTES, 5 * Float.SIZE_BYTES)

        // A frame uses one pose for both the sheet geometry and its shadow on the base.
        val (x, y, grabY) = currentPose
        val sheetCount = sheetMesh.build(pixelsWide, pixelsHigh, x, y, grabY, mirrored, returning)
        val baseCount = baseMesh.build(pixelsWide, pixelsHigh, 0f, 0f, 0.5f, mirrored)
        drawMesh(baseMesh, baseTexture, baseCount, flat = true, shadow = sheetMesh.shadow)
        drawMesh(sheetMesh, sheetTexture, sheetCount, flat = x == 0f && y == 0f, shadow = sheetMesh.shadow)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDisableVertexAttribArray(2)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        return EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun drawMesh(mesh: PageCurlMesh, texId: Int, vertexCount: Int, flat: Boolean, shadow: PageCurlMesh.Shadow?) {
        if (vertexCount <= 0) return
        vertexBuffer.position(0)
        vertexBuffer.put(mesh.vertices, 0, mesh.count)
        vertexBuffer.position(0)
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, mesh.count * Float.SIZE_BYTES, vertexBuffer)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        val filter = if (flat) GLES30.GL_NEAREST else GLES30.GL_LINEAR
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter)

        if (shadow != null) {
            GLES30.glUniform1f(locShadowHeight, if (flat) shadow.height else 0f)
            GLES30.glUniform4f(locShadowLine, shadow.lineX, shadow.lineY, shadow.lineZ, shadow.lineW)
            GLES30.glUniform4f(locConeAxis, shadow.coneAxisX, shadow.coneAxisY, shadow.coneAxisZ, shadow.coneAxisW)
            GLES30.glUniform4f(locConeSource, shadow.coneSourceX, shadow.coneSourceY, shadow.coneSourceZ, shadow.coneSourceW)
            GLES30.glUniform2f(locConeApexSource, shadow.coneApexSourceX, shadow.coneApexSourceY)
            uploadEdge(locFreeCrest, locFreeTail, locFreeEnd, shadow.freeEdge)
            uploadEdge(locTopCrest, locTopTail, locTopEnd, shadow.topEdge)
            uploadEdge(locBottomCrest, locBottomTail, locBottomEnd, shadow.bottomEdge)
            uploadEdge(locUnfoldedFreeCrest, locUnfoldedFreeTail, locUnfoldedFreeEnd, shadow.unfoldedFreeEdge)
            uploadEdge(locUnfoldedTopCrest, locUnfoldedTopTail, locUnfoldedTopEnd, shadow.unfoldedTopEdge)
            uploadEdge(locUnfoldedBottomCrest, locUnfoldedBottomTail, locUnfoldedBottomEnd, shadow.unfoldedBottomEdge)
        } else {
            GLES30.glUniform1f(locShadowHeight, 0f)
            GLES30.glUniform4f(locShadowLine, 0f, 0f, 0f, 0f)
            GLES30.glUniform4f(locConeAxis, 0f, 0f, 0f, 0f)
            GLES30.glUniform4f(locConeSource, 0f, 0f, 0f, 0f)
            GLES30.glUniform2f(locConeApexSource, 0f, 0f)
            val empty = PageCurlMesh.ShadowEdge()
            uploadEdge(locFreeCrest, locFreeTail, locFreeEnd, empty)
            uploadEdge(locTopCrest, locTopTail, locTopEnd, empty)
            uploadEdge(locBottomCrest, locBottomTail, locBottomEnd, empty)
            uploadEdge(locUnfoldedFreeCrest, locUnfoldedFreeTail, locUnfoldedFreeEnd, empty)
            uploadEdge(locUnfoldedTopCrest, locUnfoldedTopTail, locUnfoldedTopEnd, empty)
            uploadEdge(locUnfoldedBottomCrest, locUnfoldedBottomTail, locUnfoldedBottomEnd, empty)
        }

        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, vertexCount)
    }

    private fun uploadEdge(crestLoc: Int, tailLoc: Int, endLoc: Int, edge: PageCurlMesh.ShadowEdge) {
        GLES30.glUniform3f(crestLoc, edge.crestX, edge.crestY, edge.crestZ)
        GLES30.glUniform3f(tailLoc, edge.tailX, edge.tailY, edge.tailZ)
        GLES30.glUniform3f(endLoc, edge.endX, edge.endY, edge.endZ)
    }

    private fun initEgl(surfaceTexture: SurfaceTexture) {
        try {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "eglInitialize failed" }
            val attribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 24,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            check(EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, numConfigs, 0) && numConfigs[0] > 0) {
                "eglChooseConfig failed"
            }
            val config = configs[0]!!
            eglContext = EGL14.eglCreateContext(
                eglDisplay,
                config,
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE),
                0,
            )
            check(eglContext !== EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
            val surf = Surface(surfaceTexture)
            windowSurface = surf
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, surf, intArrayOf(EGL14.EGL_NONE), 0)
            check(eglSurface !== EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed" }
            check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) { "eglMakeCurrent failed" }

            program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            bindLocations()

            val bufs = IntArray(1)
            GLES30.glGenBuffers(1, bufs, 0)
            vbo = bufs[0]
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, PageCurlMesh.MAX_FLOATS * Float.SIZE_BYTES, null, GLES30.GL_DYNAMIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthFunc(GLES30.GL_LEQUAL)
            GLES30.glDepthMask(true)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

            glReady = true
            val pending = waitingActions.toList()
            waitingActions.clear()
            for (action in pending) action()
        } catch (e: Throwable) {
            Log.e(TAG, "PageCurl GL init failed: ${e.message}")
            glFailed = true
            waitingActions.clear()
        }
    }

    private fun releaseEgl() {
        glReady = false
        uploadedKeys.clear()
        baseTexture = 0
        sheetTexture = 0
        retiredTextures.clear()
        if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
            for (id in textures.values) {
                GLES30.glDeleteTextures(1, intArrayOf(id), 0)
            }
            textures.clear()
            if (vbo != 0) {
                GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
                vbo = 0
            }
            if (program != 0) {
                GLES30.glDeleteProgram(program)
                program = 0
            }
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
        windowSurface?.release()
        windowSurface = null
    }

    private fun buildProgram(vsSource: String, fsSource: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSource)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSource)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        val status = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        check(status[0] == GLES30.GL_TRUE) { "Program link failed: ${GLES30.glGetProgramInfoLog(prog)}" }
        return prog
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        check(status[0] == GLES30.GL_TRUE) { "Shader compile failed: ${GLES30.glGetShaderInfoLog(shader)}" }
        return shader
    }

    private fun bindLocations() {
        locPageSize = GLES30.glGetUniformLocation(program, "uPageSize")
        locIsDark = GLES30.glGetUniformLocation(program, "uIsDark")
        locShadowHeight = GLES30.glGetUniformLocation(program, "uShadowHeight")
        locPaperBackColor = GLES30.glGetUniformLocation(program, "uPaperBackColor")
        locShadowLine = GLES30.glGetUniformLocation(program, "uShadowLine")
        locConeAxis = GLES30.glGetUniformLocation(program, "uConeAxis")
        locConeSource = GLES30.glGetUniformLocation(program, "uConeSource")
        locConeApexSource = GLES30.glGetUniformLocation(program, "uConeApexSource")
        locFreeCrest = GLES30.glGetUniformLocation(program, "uFreeCrest")
        locFreeTail = GLES30.glGetUniformLocation(program, "uFreeTail")
        locFreeEnd = GLES30.glGetUniformLocation(program, "uFreeEnd")
        locTopCrest = GLES30.glGetUniformLocation(program, "uTopCrest")
        locTopTail = GLES30.glGetUniformLocation(program, "uTopTail")
        locTopEnd = GLES30.glGetUniformLocation(program, "uTopEnd")
        locBottomCrest = GLES30.glGetUniformLocation(program, "uBottomCrest")
        locBottomTail = GLES30.glGetUniformLocation(program, "uBottomTail")
        locBottomEnd = GLES30.glGetUniformLocation(program, "uBottomEnd")
        locUnfoldedFreeCrest = GLES30.glGetUniformLocation(program, "uUnfoldedFreeCrest")
        locUnfoldedFreeTail = GLES30.glGetUniformLocation(program, "uUnfoldedFreeTail")
        locUnfoldedFreeEnd = GLES30.glGetUniformLocation(program, "uUnfoldedFreeEnd")
        locUnfoldedTopCrest = GLES30.glGetUniformLocation(program, "uUnfoldedTopCrest")
        locUnfoldedTopTail = GLES30.glGetUniformLocation(program, "uUnfoldedTopTail")
        locUnfoldedTopEnd = GLES30.glGetUniformLocation(program, "uUnfoldedTopEnd")
        locUnfoldedBottomCrest = GLES30.glGetUniformLocation(program, "uUnfoldedBottomCrest")
        locUnfoldedBottomTail = GLES30.glGetUniformLocation(program, "uUnfoldedBottomTail")
        locUnfoldedBottomEnd = GLES30.glGetUniformLocation(program, "uUnfoldedBottomEnd")
        locTexture = GLES30.glGetUniformLocation(program, "uTexture")
    }

    companion object {
        private const val TAG = "PageCurlGlView"
        private const val MAX_TEXTURES = 3
        private const val STRIDE_BYTES = 6 * Float.SIZE_BYTES
        // Keep TextureView slightly non-zero alpha so HWUI keeps the surface warm and attached.
        private const val WARM_ALPHA = 0.004f

        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aUv;
layout(location = 1) in vec3 aPos;
layout(location = 2) in float aShade;

uniform vec2 uPageSize;

out vec2 vUv;
out float vShade;
out float vHeight;
out vec2 vScreenPos;

void main() {
    float depth = 2.0 * aPos.z / (7.0 * uPageSize.x);
    vec2 clip = (aPos.xy / uPageSize) * 2.0 - 1.0;
    gl_Position = vec4(clip.x, -clip.y, -depth, 1.0);
    vUv = aUv;
    vShade = aShade;
    vHeight = aPos.z;
    vScreenPos = aPos.xy;
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision highp float;

in vec2 vUv;
in float vShade;
in float vHeight;
in vec2 vScreenPos;

uniform sampler2D uTexture;
uniform vec2 uPageSize;
uniform float uIsDark;
uniform float uShadowHeight;
uniform vec4 uPaperBackColor;
uniform vec4 uShadowLine;
uniform vec4 uConeAxis;
uniform vec4 uConeSource;
uniform vec2 uConeApexSource;
uniform vec3 uFreeCrest;
uniform vec3 uFreeTail;
uniform vec3 uFreeEnd;
uniform vec3 uTopCrest;
uniform vec3 uTopTail;
uniform vec3 uTopEnd;
uniform vec3 uBottomCrest;
uniform vec3 uBottomTail;
uniform vec3 uBottomEnd;
uniform vec3 uUnfoldedFreeCrest;
uniform vec3 uUnfoldedFreeTail;
uniform vec3 uUnfoldedFreeEnd;
uniform vec3 uUnfoldedTopCrest;
uniform vec3 uUnfoldedTopTail;
uniform vec3 uUnfoldedTopEnd;
uniform vec3 uUnfoldedBottomCrest;
uniform vec3 uUnfoldedBottomTail;
uniform vec3 uUnfoldedBottomEnd;

out vec4 fragColor;

float paperShadowFalloff(float distance, float spread, float contactWeight, float softnessPower) {
    float t = 1.0 - smoothstep(0.0, spread, distance);
    float soft = pow(max(t, 0.0), softnessPower);
    float contact = 1.0 - smoothstep(0.0, spread * 0.34, distance);
    return mix(soft, contact, contactWeight);
}

float paperEdgeSegmentShadow(
    vec3 start, vec3 endPt, vec2 point, float receiverHeight, float pageWidth, bool taperStart
) {
    vec2 segment = endPt.xy - start.xy;
    float lengthSquared = dot(segment, segment);
    float maxSpread = pageWidth * 0.105;
    if (lengthSquared < 1.0
        || any(lessThan(point, min(start.xy, endPt.xy) - maxSpread))
        || any(greaterThan(point, max(start.xy, endPt.xy) + maxSpread))) return 0.0;

    float t = clamp(dot(point - start.xy, segment) / lengthSquared, 0.0, 1.0);
    float heightGap = mix(start.z, endPt.z, t) - receiverHeight;
    if (heightGap <= 0.0) return 0.0;
    float lift = clamp(heightGap / (pageWidth * 0.14), 0.0, 1.0);
    float spread = mix(pageWidth * 0.012, maxSpread, lift);
    float contactWeight = mix(0.32, 0.08, lift);
    float strength = mix(0.185, 0.125, lift) * smoothstep(0.0, pageWidth * 0.010, heightGap);
    if (taperStart && (endPt.z - start.z) > pageWidth * 0.002) {
        float startTaper = smoothstep(0.0, 0.45, t);
        spread *= mix(0.28, 1.0, startTaper);
        strength *= mix(0.18, 1.0, startTaper);
    }
    float dist = length(point - (start.xy + t * segment));
    return paperShadowFalloff(dist, spread, contactWeight, 1.60)
        * strength * smoothstep(0.0, spread * 0.55, sqrt(lengthSquared));
}

float paperEdgeShadow(vec3 crest, vec3 tail, vec3 endPt, vec2 point, float receiverHeight, float pageWidth) {
    float maxSpread = pageWidth * 0.105;
    vec2 lower = min(crest.xy, min(tail.xy, endPt.xy));
    vec2 upper = max(crest.xy, max(tail.xy, endPt.xy));
    if (any(lessThan(point, lower - maxSpread)) || any(greaterThan(point, upper + maxSpread))) return 0.0;
    float back = paperEdgeSegmentShadow(crest, tail, point, receiverHeight, pageWidth, true);
    float lip = paperEdgeSegmentShadow(tail, endPt, point, receiverHeight, pageWidth, false);
    return max(back, lip);
}

float paperCreaseRimSegmentShadow(vec3 start, vec3 endPt, vec2 point, float pageWidth) {
    vec2 segment = endPt.xy - start.xy;
    float lengthSquared = dot(segment, segment);
    float maxSpread = pageWidth * 0.082;
    if (lengthSquared < 1.0
        || any(lessThan(point, min(start.xy, endPt.xy) - maxSpread))
        || any(greaterThan(point, max(start.xy, endPt.xy) + maxSpread))) return 0.0;

    float t = clamp(dot(point - start.xy, segment) / lengthSquared, 0.0, 1.0);
    float height = mix(start.z, endPt.z, t);
    if (height <= 0.0) return 0.0;
    float lift = clamp(height / (pageWidth * 0.10), 0.0, 1.0);
    float spread = pageWidth * mix(0.018, 0.082, lift);
    float dist = length(point - (start.xy + t * segment));
    float strength = mix(0.21, 0.165, lift) * smoothstep(0.0, pageWidth * 0.012, height);
    return paperShadowFalloff(dist, spread, 0.24, 1.25) * strength;
}

float paperCreaseRimShadow(vec3 crest, vec3 tail, vec3 endPt, vec2 point, float pageWidth) {
    float maxSpread = pageWidth * 0.082;
    vec2 lower = min(crest.xy, min(tail.xy, endPt.xy));
    vec2 upper = max(crest.xy, max(tail.xy, endPt.xy));
    if (any(lessThan(point, lower - maxSpread)) || any(greaterThan(point, upper + maxSpread))) return 0.0;
    float first = paperCreaseRimSegmentShadow(crest, tail, point, pageWidth);
    float second = paperCreaseRimSegmentShadow(tail, endPt, point, pageWidth);
    return max(first, second);
}

void main() {
    vec4 color = texture(uTexture, vUv);
    float back = step(0.5, vShade);
    float bend = max(0.0, vShade - back);
    float bendRatio = clamp(bend / 0.25, 0.0, 1.0);
    vec3 rgb = color.rgb;
    if (back > 0.0) {
        float warmChroma = min(color.r, color.g) - color.b;
        float warmInk = smoothstep(0.045, 0.22, warmChroma) * smoothstep(-0.03, 0.04, color.r - color.g);
        float inkLuminance = dot(color.rgb, vec3(0.2126, 0.7152, 0.0722));
        vec3 showThrough = mix(color.rgb, vec3(inkLuminance), 0.55 * warmInk);
        float baseOpacity = uIsDark > 0.5 ? 0.85 : 0.84;
        float creaseOpacity = uIsDark > 0.5 ? 0.91 : 0.90;
        float backOpacity = mix(baseOpacity, creaseOpacity, smoothstep(0.25, 1.0, bendRatio));
        rgb = mix(showThrough, uPaperBackColor.rgb * color.a, backOpacity);
    }

    if (vHeight > 0.0) {
        float pageWidth = uPageSize.x;
        vec2 edge = min(vUv, 1.0 - vUv) * uPageSize;
        if (back > 0.0) {
            float backCrease = smoothstep(0.42, 1.0, bendRatio);
            float darkFactor = uIsDark > 0.5 ? 0.15 : 0.075;
            rgb *= 1.0 - backCrease * darkFactor;
        } else {
            float frontCrease = smoothstep(0.45, 1.0, bendRatio);
            rgb *= 1.0 - frontCrease * (uIsDark > 0.5 ? 0.08 : 0.045);
        }
        rgb = min(rgb, vec3(color.a));

        float border = 1.0 - smoothstep(0.0, 2.0, min(edge.x, edge.y));
        float edgeFade = smoothstep(pageWidth * 0.012, pageWidth * 0.075, vHeight);
        float edgeStrength = mix(0.07, 0.015, edgeFade) * smoothstep(0.0, pageWidth * 0.006, vHeight);
        vec3 edgeColor = uIsDark > 0.5 ? vec3(0.12) : vec3(0.76);
        rgb = mix(rgb, edgeColor * color.a, border * edgeStrength);
    }

    float shadow = 0.0;
    if (uShadowHeight > 0.0) {
        vec2 normal = uShadowLine.xy;
        float dist = dot(vScreenPos, normal) - uShadowLine.z;
        float localHeight = uShadowHeight;
        vec2 source;
        vec2 tangent;
        if (uConeSource.w > 0.5) {
            float radius = dot(vScreenPos - uConeAxis.xy, uConeAxis.zw);
            localHeight = max(0.0, radius * uConeSource.z);
            source = uConeApexSource + radius * uConeSource.xy;
            tangent = uConeSource.xy;
        } else {
            source = vScreenPos + normal * (uShadowLine.w - dist);
            tangent = vec2(-normal.y, normal.x);
        }
        float lift = clamp(localHeight / (uPageSize.x * 0.10), 0.0, 1.0);
        float fullSpread = uPageSize.x * mix(0.018, 0.082, lift);
        vec2 margins = min(source, uPageSize - source);
        vec2 runToEnd = margins / max(abs(tangent), vec2(0.0001));
        float endFade = smoothstep(0.0, max(2.0, fullSpread * 0.15), min(runToEnd.x, runToEnd.y));
        float penumbra = paperShadowFalloff(dist, fullSpread, 0.24, 1.25)
            * smoothstep(-fullSpread * 0.35, 0.0, dist);
        float strength = mix(0.21, 0.165, lift) * smoothstep(0.0, uPageSize.x * 0.012, localHeight);
        shadow = endFade * penumbra * strength;
        shadow = max(shadow, paperCreaseRimShadow(uUnfoldedFreeCrest, uUnfoldedFreeTail, uUnfoldedFreeEnd, vScreenPos, uPageSize.x));
        shadow = max(shadow, paperCreaseRimShadow(uUnfoldedTopCrest, uUnfoldedTopTail, uUnfoldedTopEnd, vScreenPos, uPageSize.x));
        shadow = max(shadow, paperCreaseRimShadow(uUnfoldedBottomCrest, uUnfoldedBottomTail, uUnfoldedBottomEnd, vScreenPos, uPageSize.x));
    }

    if (back == 0.0) {
        shadow = max(shadow, paperEdgeShadow(uFreeCrest, uFreeTail, uFreeEnd, vScreenPos, vHeight, uPageSize.x));
        shadow = max(shadow, paperEdgeShadow(uTopCrest, uTopTail, uTopEnd, vScreenPos, vHeight, uPageSize.x));
        shadow = max(shadow, paperEdgeShadow(uBottomCrest, uBottomTail, uBottomEnd, vScreenPos, vHeight, uPageSize.x));
    }
    rgb *= 1.0 - shadow;

    fragColor = vec4(rgb, color.a);
}
"""
    }
}
