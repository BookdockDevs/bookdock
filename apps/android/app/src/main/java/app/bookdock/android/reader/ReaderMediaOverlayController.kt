package app.bookdock.android.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.util.Log
import app.bookdock.android.R
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.data.server.publicationMediaRequestByPath
import app.bookdock.android.model.MediaOverlayCue
import app.bookdock.android.model.MediaOverlayPlaybackState
import app.bookdock.android.model.MediaOverlayPlaybackStatus
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Native EPUB Media Overlay (SMIL) audio player for Android.
 *
 * Streams remote server books directly over HTTP 206 Range via `/api/v1/books/:id/reader/media`
 * and local/cached EPUB entries via temporary extracted files, sharing [ReaderSpeechService]
 * system media controls, audio focus, headphone-unplug pause, and [ReaderSleepTimer].
 */
class ReaderMediaOverlayController(
    context: Context,
    private val sourceProvider: () -> PublicationSource?,
    private val serverProvider: () -> BookDockServer?,
    private val remoteStore: RemoteReadingStore? = null,
    private val bridgeProvider: () -> PublicationWebView?,
    private val bookTitleProvider: () -> String,
    private val bookAuthorProvider: () -> String?,
    private val sleepTimerLabelProvider: () -> String?,
    private val onBeforePlay: () -> Unit,
    private val onChapterBoundaryReached: () -> Boolean,
) : ReaderPlaybackNotificationDelegate {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)

    private val _state = MutableStateFlow(MediaOverlayPlaybackState())
    val state: StateFlow<MediaOverlayPlaybackState> = _state.asStateFlow()

    private var sectionCues: List<MediaOverlayCue> = emptyList()
    private var activeAudioHref: String? = null
    private var playbackCues: List<MediaOverlayCue> = emptyList()
    private var atChapterEnd = false
    private var seeking = false
    private var mediaPlayer: MediaPlayer? = null
    private var localTempFile: File? = null
    private var loadJob: Job? = null
    private var cacheJob: Job? = null
    private var progressJob: Job? = null
    private var generation = 0
    private var artwork: Bitmap? = null
    private var interruptedWhilePlaying = false
    private var noisyReceiverRegistered = false
    private var focusRequest: AudioFocusRequest? = null
    private var lastHighlightedCueIndex: Int = -1
    private var lastNotificationPublishMs: Long = 0L

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            interruptedWhilePlaying = false
            if (_state.value.status == MediaOverlayPlaybackStatus.PLAYING) {
                pause()
            } else if (_state.value.status == MediaOverlayPlaybackStatus.LOADING) {
                stop()
            }
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                interruptedWhilePlaying = false
                abandonAudioFocus()
                if (_state.value.status == MediaOverlayPlaybackStatus.LOADING) stop() else pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (_state.value.status == MediaOverlayPlaybackStatus.LOADING) {
                    stop()
                } else if (_state.value.status == MediaOverlayPlaybackStatus.PLAYING) {
                    interruptedWhilePlaying = true
                    pause()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                val shouldResume = interruptedWhilePlaying
                interruptedWhilePlaying = false
                if (shouldResume && _state.value.status == MediaOverlayPlaybackStatus.PAUSED) {
                    resume()
                }
            }
        }
    }

    fun updateArtwork(bitmap: Bitmap?) {
        artwork = bitmap
        if (_state.value.isActive) {
            publishNotification(force = true)
        }
    }

    fun refreshNotification() {
        if (_state.value.isActive) {
            publishNotification(force = true)
        }
    }

    fun startFromMetadata(meta: MediaOverlayState) {
        if (!meta.available || meta.cues.isEmpty()) return
        sectionCues = meta.cues
        _state.value = _state.value.copy(
            sectionIndex = meta.sectionIndex,
            label = meta.label,
            hasPrevSection = meta.hasPrevSection,
            hasNextSection = meta.hasNextSection,
            errorMessage = null,
        )
        playCue(meta.sectionIndex, 0)
    }

    fun toggle(meta: MediaOverlayState) {
        when (_state.value.status) {
            MediaOverlayPlaybackStatus.PLAYING -> pause()
            MediaOverlayPlaybackStatus.PAUSED -> resume()
            MediaOverlayPlaybackStatus.LOADING -> Unit
            MediaOverlayPlaybackStatus.IDLE, MediaOverlayPlaybackStatus.FAILED -> startFromMetadata(meta)
        }
    }

    fun pause() {
        val player = mediaPlayer ?: return
        if (_state.value.status != MediaOverlayPlaybackStatus.PLAYING) return
        runCatching { player.pause() }
        progressJob?.cancel()
        progressJob = null
        val posSec = runCatching { player.currentPosition / 1000.0 }.getOrDefault(_state.value.currentTimeSec)
        _state.value = _state.value.copy(
            status = MediaOverlayPlaybackStatus.PAUSED,
            currentTimeSec = posSec,
        )
        publishNotification(force = true)
    }

    fun resume() {
        val player = mediaPlayer ?: return
        if (_state.value.status != MediaOverlayPlaybackStatus.PAUSED) return
        if (atChapterEnd) {
            if (_state.value.hasNextSection) loadAndPlaySection(_state.value.sectionIndex + 1) else stop()
            return
        }
        onBeforePlay()
        if (!acquireAudioFocus()) return
        registerNoisyReceiver()
        bridgeProvider()?.prepareMediaOverlay()
        applyRate(player, _state.value.rate)
        runCatching { player.start() }
        _state.value = _state.value.copy(status = MediaOverlayPlaybackStatus.PLAYING, errorMessage = null)
        startProgressLoop()
        publishNotification(force = true)
    }

    fun setRate(rate: Double) {
        val clamped = if (rate.isFinite()) rate.coerceIn(0.5, 2.0) else 1.0
        _state.value = _state.value.copy(rate = clamped)
        // Nonzero playback parameters can start a paused MediaPlayer.
        if (_state.value.status == MediaOverlayPlaybackStatus.PLAYING) {
            mediaPlayer?.let { applyRate(it, clamped) }
        }
        if (_state.value.isActive) publishNotification(force = true)
    }

    fun seekTo(seconds: Double) {
        val player = mediaPlayer ?: return
        val duration = _state.value.durationSec
        val begin = playbackCues.firstOrNull()?.clipBegin ?: 0.0
        val end = playbackCues.lastOrNull()?.clipEnd ?: duration
        val target = seconds.coerceAtLeast(begin).let { if (end > begin) it.coerceAtMost(end) else it }
        atChapterEnd = false
        seekPlayer(player, target)
        val newCueIdx = findCueIndexForTime(playbackCues, target)
        _state.value = _state.value.copy(
            currentTimeSec = target,
            cueIndex = newCueIdx,
        )
        syncHighlight(newCueIdx)
        publishNotification(force = true)
    }

    fun previous() {
        val current = _state.value
        val cues = sectionCues
        val currentCue = cues.getOrNull(current.cueIndex)
        val cueBegin = currentCue?.clipBegin ?: if (current.cueIndex > 0) cues[current.cueIndex - 1].clipEnd ?: 0.0 else 0.0

        // 1. If > 3s into current cue, rewind to start of current cue
        if (current.currentTimeSec > cueBegin + 3.0) {
            seekTo(cueBegin)
            return
        }
        // 2. Previous cue in current section
        if (current.cueIndex > 0 && current.sectionIndex >= 0) {
            playCue(current.sectionIndex, current.cueIndex - 1)
            return
        }
        // 3. If > 2s into track, rewind to 0
        if (current.currentTimeSec > 2.0) {
            seekTo(0.0)
            return
        }
        // 4. Previous section with Media Overlay
        if (current.hasPrevSection && current.sectionIndex > 0) {
            loadAndPlaySection(current.sectionIndex - 1)
        }
    }

    fun next() {
        val current = _state.value
        val cues = sectionCues
        // 1. Next cue in current section
        if (current.cueIndex + 1 < cues.size && current.sectionIndex >= 0) {
            playCue(current.sectionIndex, current.cueIndex + 1)
            return
        }
        // 2. If single-cue / remaining duration, skip forward 15s
        if (current.durationSec > 0.0 && current.currentTimeSec < current.durationSec - 1.5) {
            seekTo((current.currentTimeSec + 15.0).coerceAtMost(current.durationSec))
            return
        }
        // 3. Next section with Media Overlay
        if (current.hasNextSection && current.sectionIndex >= 0) {
            loadAndPlaySection(current.sectionIndex + 1)
        }
    }

    fun stop(clearHighlight: Boolean = true) {
        val wasActive = _state.value.isActive
        generation++
        loadJob?.cancel()
        loadJob = null
        progressJob?.cancel()
        progressJob = null
        releasePlayer()
        if (clearHighlight) {
            bridgeProvider()?.clearMediaOverlayHighlight()
        }
        lastHighlightedCueIndex = -1
        interruptedWhilePlaying = false
        _state.value = MediaOverlayPlaybackState(rate = _state.value.rate)
        if (wasActive) {
            unregisterNoisyReceiver()
            abandonAudioFocus()
            ReaderSpeechService.detachAndStop(appContext, owner = this)
        }
    }

    fun dispose() {
        stop(clearHighlight = false)
        scope.cancel()
    }

    // MARK: - ReaderPlaybackNotificationDelegate

    override fun onNotificationPlay() {
        scope.launch { resume() }
    }

    override fun onNotificationPause() {
        scope.launch { pause() }
    }

    override fun onNotificationNext() {
        scope.launch { next() }
    }

    override fun onNotificationPrevious() {
        scope.launch { previous() }
    }

    override fun onNotificationStop() {
        scope.launch { stop() }
    }

    override fun onNotificationSeekTo(positionMs: Long) {
        scope.launch { seekTo(positionMs / 1000.0) }
    }

    // MARK: - Internal playback

    private fun loadAndPlaySection(sectionIndex: Int) {
        val bridge = bridgeProvider() ?: return
        val currentGen = ++generation
        loadJob?.cancel()
        releasePlayer()
        loadJob = scope.launch {
            _state.value = _state.value.copy(status = MediaOverlayPlaybackStatus.LOADING, errorMessage = null)
            val meta = bridge.loadMediaOverlaySection(sectionIndex)
            if (currentGen != generation) return@launch
            if (meta == null || !meta.available || meta.cues.isEmpty()) {
                stop()
                return@launch
            }
            startFromMetadata(meta)
        }
    }

    private fun playCue(sectionIndex: Int, targetCueIndex: Int) {
        val cue = sectionCues.getOrNull(targetCueIndex) ?: return
        onBeforePlay()
        bridgeProvider()?.prepareMediaOverlay()
        if (!acquireAudioFocus()) {
            fail(appContext.getString(R.string.reader_media_play_failed))
            return
        }
        registerNoisyReceiver()

        val run = contiguousCues(sectionCues, targetCueIndex)
        atChapterEnd = false
        val existingPlayer = mediaPlayer
        if (existingPlayer != null && activeAudioHref == cue.audioHref) {
            val beginSec = cue.clipBegin ?: 0.0
            runCatching {
                playbackCues = run
                seekPlayer(existingPlayer, beginSec)
                applyRate(existingPlayer, _state.value.rate)
                existingPlayer.start()
            }
            _state.value = _state.value.copy(
                status = MediaOverlayPlaybackStatus.PLAYING,
                sectionIndex = sectionIndex,
                cueIndex = targetCueIndex,
                currentTimeSec = beginSec,
                errorMessage = null,
            )
            syncHighlight(targetCueIndex)
            startProgressLoop()
            publishNotification(force = true)
            return
        }

        val currentGen = ++generation
        loadJob?.cancel()
        progressJob?.cancel()
        releasePlayer()
        _state.value = _state.value.copy(
            status = MediaOverlayPlaybackStatus.LOADING,
            sectionIndex = sectionIndex,
            cueIndex = targetCueIndex,
            currentTimeSec = cue.clipBegin ?: 0.0,
            durationSec = 0.0,
            errorMessage = null,
        )

        loadJob = scope.launch {
            try {
                val player = preparePlayerForHref(cue.audioHref)
                if (currentGen != generation) {
                    runCatching { player.release() }
                    return@launch
                }
                mediaPlayer = player
                activeAudioHref = cue.audioHref
                playbackCues = run
                player.setOnSeekCompleteListener {
                    if (it === mediaPlayer) seeking = false
                }

                player.setOnCompletionListener {
                    scope.launch {
                        if (currentGen != generation || seeking || player !== mediaPlayer) return@launch
                        handleTrackCompleted()
                    }
                }
                player.setOnErrorListener { _, _, _ ->
                    scope.launch {
                        if (currentGen != generation) return@launch
                        fail(appContext.getString(R.string.reader_media_play_failed))
                    }
                    true
                }

                val durationSec = runCatching { player.duration / 1000.0 }
                    .getOrDefault(0.0)
                    .takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                val beginSec = cue.clipBegin ?: 0.0
                if (beginSec > 0.0) {
                    seekPlayer(player, beginSec)
                }
                applyRate(player, _state.value.rate)
                player.start()
                _state.value = _state.value.copy(
                    status = MediaOverlayPlaybackStatus.PLAYING,
                    sectionIndex = sectionIndex,
                    cueIndex = targetCueIndex,
                    currentTimeSec = beginSec,
                    durationSec = durationSec,
                    errorMessage = null,
                )
                syncHighlight(targetCueIndex)
                startProgressLoop()
                publishNotification(force = true)
            } catch (e: Exception) {
                if (currentGen != generation) return@launch
                Log.w("ReaderMediaOverlay", "Failed to play media overlay href=${cue.audioHref}", e)
                fail(appContext.getString(R.string.reader_media_play_failed))
            }
        }
    }

    private fun handleTrackCompleted() {
        val current = _state.value
        if (current.status != MediaOverlayPlaybackStatus.PLAYING) return
        val nextCueIdx = (playbackCues.lastOrNull()?.index ?: current.cueIndex) + 1
        if (nextCueIdx < sectionCues.size) {
            playCue(current.sectionIndex, nextCueIdx)
            return
        }
        if (onChapterBoundaryReached()) {
            atChapterEnd = true
            pause()
            return
        }
        if (current.hasNextSection && current.sectionIndex >= 0) {
            loadAndPlaySection(current.sectionIndex + 1)
            return
        }
        stop()
    }

    private fun scheduleRemoteCache(
        source: PublicationSource.ManifestStream,
        normalizedPath: String,
        url: String,
        headers: Map<String, String>,
    ) {
        val store = remoteStore ?: return
        if (store.cachedMediaFile(source.account, source.bookId, source.revisionId, normalizedPath) != null) return
        cacheJob?.cancel()
        cacheJob = scope.launch(Dispatchers.IO) {
            val partFile = File.createTempFile("bd_mo_", ".part", appContext.cacheDir)
            runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                try {
                    if (conn.responseCode !in 200..299) {
                        partFile.delete()
                        return@runCatching
                    }
                    conn.inputStream.use { input ->
                        partFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    store.storeCachedMediaFile(source.account, source.bookId, source.revisionId, normalizedPath, partFile)
                } finally {
                    conn.disconnect()
                }
            }.onFailure {
                partFile.delete()
            }
        }
    }

    private suspend fun preparePlayerForHref(audioHref: String): MediaPlayer = withContext(Dispatchers.IO) {
        val source = sourceProvider() ?: throw IllegalStateException("Publication source unavailable")
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val normalized = audioHref.trim().removePrefix("/")

        when (source) {
            is PublicationSource.ManifestStream -> {
                val cached = remoteStore?.cachedMediaFile(
                    account = source.account,
                    bookId = source.bookId,
                    revisionId = source.revisionId,
                    path = normalized,
                )
                if (cached != null) {
                    return@withContext MediaPlayer().apply {
                        setAudioAttributes(attrs)
                        setDataSource(cached.absolutePath)
                        prepare()
                    }
                }
                val server = serverProvider() ?: source.server
                val req = server.publicationMediaRequestByPath(
                    bookId = source.bookId,
                    revisionId = source.revisionId,
                    path = normalized,
                ) ?: throw IllegalStateException("Cannot resolve remote media request")
                // Stream immediately over HTTP 206 while committing to RemoteReadingStore's unified auto-cache.
                scheduleRemoteCache(source, normalized, req.url, req.headers)
                MediaPlayer().apply {
                    setAudioAttributes(attrs)
                    setDataSource(appContext, Uri.parse(req.url), req.headers)
                    prepare()
                }
            }
            is PublicationSource.LocalFile -> {
                val ext = normalized.substringAfterLast('.', "audio").take(8).filter { it.isLetterOrDigit() }.ifEmpty { "bin" }
                val tempFile = File.createTempFile("bd_mo_local_", ".$ext", appContext.cacheDir)
                try {
                    ZipFile(source.file).use { zip ->
                        val entry = zip.getEntry(normalized)
                            ?: zip.entries().asSequence().firstOrNull { it.name.equals(normalized, ignoreCase = true) }
                            ?: throw IllegalStateException("Audio entry not found in EPUB: $normalized")
                        zip.getInputStream(entry).use { input ->
                            tempFile.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                    localTempFile?.delete()
                    localTempFile = tempFile
                    MediaPlayer().apply {
                        setAudioAttributes(attrs)
                        setDataSource(tempFile.absolutePath)
                        prepare()
                    }
                } catch (e: Exception) {
                    tempFile.delete()
                    throw e
                }
            }
            is PublicationSource.BundledSample -> {
                throw IllegalStateException("Bundled sample does not support Media Overlay")
            }
        }
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        val currentGen = generation
        progressJob = scope.launch {
            while (isActive && currentGen == generation) {
                val player = mediaPlayer ?: break
                if (_state.value.status != MediaOverlayPlaybackStatus.PLAYING) break
                val posSec = runCatching { player.currentPosition / 1000.0 }.getOrDefault(_state.value.currentTimeSec)
                val durSec = runCatching { player.duration / 1000.0 }
                    .getOrDefault(_state.value.durationSec)
                    .takeIf { it.isFinite() && it > 0.0 } ?: _state.value.durationSec
                if (seeking) {
                    delay(20L)
                    continue
                }
                val end = playbackCues.lastOrNull()?.clipEnd
                if (end != null && posSec >= end) {
                    handleTrackCompleted()
                    break
                }
                val detectedCueIdx = findCueIndexForTime(playbackCues, posSec)
                _state.value = _state.value.copy(
                    currentTimeSec = posSec,
                    durationSec = durSec,
                    cueIndex = detectedCueIdx,
                )
                if (detectedCueIdx != lastHighlightedCueIndex) {
                    syncHighlight(detectedCueIdx)
                }
                val now = System.currentTimeMillis()
                if (now - lastNotificationPublishMs >= 5_000L) {
                    publishNotification(force = false)
                }
                val remainingMs = end?.let { ((it - posSec) * 1000 / _state.value.rate).toLong() }
                delay(remainingMs?.coerceIn(10L, 250L) ?: 250L)
            }
        }
    }

    private fun seekPlayer(player: MediaPlayer, seconds: Double) {
        seeking = true
        runCatching { player.seekTo((seconds * 1000).toLong(), MediaPlayer.SEEK_CLOSEST) }
            .onFailure { seeking = false }
    }

    private fun syncHighlight(cueIdx: Int) {
        val sectionIndex = _state.value.sectionIndex
        if (sectionIndex < 0) return
        lastHighlightedCueIndex = cueIdx
        bridgeProvider()?.highlightMediaOverlayCue(sectionIndex, cueIdx)
    }

    private fun fail(message: String) {
        val wasActive = _state.value.isActive
        progressJob?.cancel()
        progressJob = null
        releasePlayer()
        _state.value = _state.value.copy(
            status = MediaOverlayPlaybackStatus.FAILED,
            errorMessage = message,
        )
        if (wasActive) {
            unregisterNoisyReceiver()
            abandonAudioFocus()
            ReaderSpeechService.detachAndStop(appContext, owner = this)
        }
    }

    private fun releasePlayer() {
        val p = mediaPlayer
        mediaPlayer = null
        activeAudioHref = null
        seeking = false
        if (p != null) {
            runCatching { p.stop() }
            runCatching { p.release() }
        }
        localTempFile?.delete()
        localTempFile = null
    }

    private fun applyRate(player: MediaPlayer, rate: Double) {
        val target = rate.toFloat().coerceIn(0.5f, 2.0f)
        runCatching {
            val params = player.playbackParams ?: PlaybackParams()
            if (abs(params.speed - target) > 0.01f) {
                player.playbackParams = params.setSpeed(target)
            }
        }
    }

    private fun acquireAudioFocus(): Boolean {
        if (focusRequest != null) return true
        val mgr = audioManager ?: return false
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        if (mgr.requestAudioFocus(req) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        focusRequest = req
        return true
    }

    private fun abandonAudioFocus() {
        val req = focusRequest ?: return
        focusRequest = null
        audioManager?.abandonAudioFocusRequest(req)
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(noisyReceiver, filter)
        }
        noisyReceiverRegistered = true
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        noisyReceiverRegistered = false
        runCatching { appContext.unregisterReceiver(noisyReceiver) }
    }

    private fun publishNotification(force: Boolean) {
        val current = _state.value
        if (!current.isActive) return
        lastNotificationPublishMs = System.currentTimeMillis()
        val (title, artist) = formatSystemMediaLabels(
            chapterOrTrack = current.label,
            bookTitle = bookTitleProvider(),
            author = bookAuthorProvider(),
            fallbackTitle = appContext.getString(R.string.reader_media_overlay_label),
        )
        ReaderSpeechService.attachAndPublish(
            context = appContext,
            delegate = this,
            snapshot = ReaderSpeechService.NotificationSnapshot(
                title = title,
                artist = artist,
                artwork = artwork,
                playing = current.status == MediaOverlayPlaybackStatus.PLAYING,
                positionMs = (current.currentTimeSec * 1000.0).toLong().coerceAtLeast(0L),
                durationMs = if (current.durationSec > 0.0) (current.durationSec * 1000.0).toLong() else -1L,
                playbackSpeed = current.rate.toFloat(),
                canSeek = current.durationSec > 0.0,
                sleepTimerLabel = sleepTimerLabelProvider(),
            ),
        )
    }

    companion object {
        internal fun contiguousCues(cues: List<MediaOverlayCue>, index: Int): List<MediaOverlayCue> {
            fun linked(left: MediaOverlayCue, right: MediaOverlayCue): Boolean =
                left.audioHref == right.audioHref &&
                    (left.clipEnd == null || right.clipBegin == null || left.clipEnd == right.clipBegin)

            var first = index
            var last = index
            while (first > 0 && linked(cues[first - 1], cues[first])) first--
            while (last < cues.lastIndex && linked(cues[last], cues[last + 1])) last++
            return cues.subList(first, last + 1)
        }

        internal fun findCueIndexForTime(cues: List<MediaOverlayCue>, timeSec: Double): Int {
            if (cues.isEmpty()) return 0
            for (i in cues.indices) {
                val cue = cues[i]
                val begin = cue.clipBegin ?: 0.0
                val end = cue.clipEnd
                if (end != null) {
                    if (timeSec >= begin && timeSec < end) return cue.index
                } else {
                    val nextBegin = cues.getOrNull(i + 1)?.clipBegin
                    if (nextBegin == null || timeSec < nextBegin) {
                        if (timeSec >= begin || i == 0) return cue.index
                    }
                }
            }
            return cues.last().index
        }
    }
}
