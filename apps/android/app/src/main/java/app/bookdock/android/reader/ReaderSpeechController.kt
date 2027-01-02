package app.bookdock.android.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import app.bookdock.android.R
import app.bookdock.android.data.device.DeviceTtsStore
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.speechServices
import app.bookdock.android.data.server.speechVoices
import app.bookdock.android.data.server.synthesizeServerSpeech
import app.bookdock.android.model.DeviceTtsService
import app.bookdock.android.model.InstanceSpeechAudio
import app.bookdock.android.model.ReaderSpeechState
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.SpeechSegment
import app.bookdock.android.model.SystemTtsEngineOption
import app.bookdock.android.model.speechMessage
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android read-aloud controller mirroring iOS `ReaderSpeech.swift`.
 * Supports system TTS, native/server Edge TTS, device TTS services, and
 * instance TTS services (preferring synced personal credentials).
 */
class ReaderSpeechController(
    context: Context,
    private val deviceTtsStore: DeviceTtsStore,
    private val bridgeProvider: () -> PublicationWebView?,
    private val chapterProvider: () -> String?,
    private val anchorKeyProvider: () -> String?,
    private val authorProvider: () -> String? = { null },
    private val sleepTimerLabelProvider: () -> String? = { null },
    private val onBeforePlay: () -> Unit = {},
    private val onChapterBoundaryReached: () -> Boolean = { false },
) : ReaderPlaybackNotificationDelegate {
    sealed interface Engine {
        data class System(val voiceId: String?, val enginePackage: String? = null) : Engine
        data class Edge(val server: BookDockServer?, val account: ServerAccount?, val voice: String?) : Engine
        data class Device(val service: DeviceTtsService, val voice: String?) : Engine
        data class Instance(
            val server: BookDockServer,
            val account: ServerAccount,
            val serviceId: String,
            val voice: String?,
        ) : Engine

        fun matches(other: Engine): Boolean = when {
            this is System && other is System -> voiceId == other.voiceId && enginePackage == other.enginePackage
            this is Edge && other is Edge -> server === other.server && account == other.account && voice == other.voice
            this is Device && other is Device -> service == other.service && voice == other.voice
            this is Instance && other is Instance ->
                server === other.server && account == other.account && serviceId == other.serviceId && voice == other.voice
            else -> false
        }
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val _state = MutableStateFlow(ReaderSpeechState.IDLE)
    val state: StateFlow<ReaderSpeechState> = _state.asStateFlow()

    private val _currentSegment = MutableStateFlow<SpeechSegment?>(null)
    val currentSegment: StateFlow<SpeechSegment?> = _currentSegment.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _voiceSwitchWarning = MutableStateFlow<String?>(null)
    val voiceSwitchWarning: StateFlow<String?> = _voiceSwitchWarning.asStateFlow()

    private var ttsEngine: TextToSpeech? = null
    private var currentTtsEnginePackage: String? = null
    private var lastAppliedVoiceId: String? = null
    private var ttsReady = CompletableDeferred<Boolean>()
    private var ttsInitialized = false
    private var activeUtteranceId: String? = null
    private var activeUtteranceDone: CompletableDeferred<Int>? = null
    private var activeUtterancePaused = false
    private var activeUtteranceResumeOffset = 0
    private var lastSpokenCharOffset = 0
    private var pausedCharOffset = 0
    private val bufferedSegments = ArrayDeque<SpeechSegment>()

    private var mediaPlayer: MediaPlayer? = null
    private var job: Job? = null
    private var boundaryJob: Job? = null
    private var peekJob: Job? = null
    private val prefetchQueue = ArrayDeque<SpeechSegment>()
    private val prefetchTasks = LinkedHashMap<String, Deferred<InstanceSpeechAudio>>()
    private val inFlightPrefetches = AtomicInteger(0)

    private var generation = 0
    private var failedPosition: Pair<SpeechSegment, String?>? = null
    private var activeEngine: Engine? = null
    private var activeRate: Double = 1.0
    private var pendingRestart: Triple<Engine, Double, String?>? = null
    private var bookTitle: String? = null
    private var artwork: Bitmap? = null
    private var interruptedWhilePlaying = false
    private var noisyReceiverRegistered = false
    private var focusRequest: AudioFocusRequest? = null

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            interruptedWhilePlaying = false
            when (_state.value) {
                ReaderSpeechState.PREPARING -> stop()
                ReaderSpeechState.PLAYING -> pause()
                else -> Unit
            }
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                interruptedWhilePlaying = false
                abandonAudioFocus()
                if (_state.value == ReaderSpeechState.PREPARING) stop() else pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (_state.value == ReaderSpeechState.PREPARING) {
                    stop()
                } else if (_state.value == ReaderSpeechState.PLAYING) {
                    interruptedWhilePlaying = true
                    pause()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                val resumeAfterFocus = interruptedWhilePlaying
                interruptedWhilePlaying = false
                if (resumeAfterFocus && _state.value == ReaderSpeechState.PAUSED) {
                    resume()
                }
            }
        }
    }

    private fun defaultSystemEnginePackage(): String? = runCatching {
        Settings.Secure.getString(appContext.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun shutdownTtsEngine() {
        ttsEngine?.stop()
        ttsEngine?.shutdown()
        ttsEngine = null
        currentTtsEnginePackage = null
        lastAppliedVoiceId = null
        ttsInitialized = false
        ttsReady = CompletableDeferred()
    }

    private fun ensureTts(enginePackage: String? = null, forceRebuild: Boolean = false): TextToSpeech {
        val targetPackage = enginePackage?.takeIf { it.isNotBlank() } ?: defaultSystemEnginePackage()
        if (!forceRebuild && ttsEngine != null && currentTtsEnginePackage == targetPackage) {
            return ttsEngine!!
        }
        shutdownTtsEngine()
        val readyDeferred = CompletableDeferred<Boolean>()
        ttsReady = readyDeferred
        val listener = TextToSpeech.OnInitListener { status ->
            ttsInitialized = (status == TextToSpeech.SUCCESS)
            readyDeferred.complete(ttsInitialized)
        }
        val instance = if (targetPackage != null) {
            TextToSpeech(appContext, listener, targetPackage)
        } else {
            TextToSpeech(appContext, listener)
        }
        instance.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}

                override fun onDone(utteranceId: String?) {
                    scope.launch {
                        if (activeUtteranceId == utteranceId) {
                            activeUtteranceDone?.complete(TextToSpeech.SUCCESS)
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    scope.launch {
                        if (activeUtteranceId == utteranceId) {
                            activeUtteranceDone?.complete(TextToSpeech.ERROR)
                        }
                    }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    scope.launch {
                        if (activeUtteranceId == utteranceId) {
                            activeUtteranceDone?.complete(errorCode)
                        }
                    }
                }

                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                    if (end <= start || start < 0) return
                    scope.launch {
                        if (activeUtteranceId == utteranceId && _state.value == ReaderSpeechState.PLAYING) {
                            val absoluteStart = activeUtteranceResumeOffset + start
                            lastSpokenCharOffset = absoluteStart
                            highlight(absoluteStart, end - start)
                        }
                    }
                }
            },
        )
        ttsEngine = instance
        currentTtsEnginePackage = targetPackage
        return instance
    }

    suspend fun listSystemEngines(): List<SystemTtsEngineOption> = withContext(Dispatchers.Main.immediate) {
        val tts = ensureTts(currentTtsEnginePackage)
        if (!ttsReady.await()) return@withContext emptyList()
        val defaultPkg = defaultSystemEnginePackage() ?: runCatching { tts.defaultEngine }.getOrNull()
        tts.engines.orEmpty().map { info ->
            SystemTtsEngineOption(
                packageName = info.name,
                label = info.label?.takeIf { it.isNotBlank() } ?: info.name,
                isSystemDefault = info.name == defaultPkg,
            )
        }.sortedWith(
            compareByDescending<SystemTtsEngineOption> { it.isSystemDefault }
                .thenBy { it.label.lowercase(Locale.ROOT) },
        )
    }

    suspend fun listSystemVoices(enginePackage: String? = null): List<Voice> = withContext(Dispatchers.Main.immediate) {
        val tts = ensureTts(enginePackage)
        if (!ttsReady.await()) return@withContext emptyList()
        tts.voices?.toList().orEmpty().sortedWith(
            compareByDescending<Voice> { it.locale.language.startsWith("zh") }
                .thenBy { it.isNetworkConnectionRequired }
                .thenBy { it.name.lowercase(Locale.ROOT) },
        )
    }

    fun refreshNotification() {
        if (_state.value.isActive) {
            publishNotification(playing = _state.value != ReaderSpeechState.PAUSED)
        }
    }

    override fun onNotificationPlay() {
        scope.launch { resume() }
    }

    override fun onNotificationPause() {
        scope.launch { pause() }
    }

    override fun onNotificationNext() {
        scope.launch { skipNextChapter() }
    }

    override fun onNotificationPrevious() {
        scope.launch { skipPreviousChapter() }
    }

    override fun onNotificationStop() {
        scope.launch { stop() }
    }

    fun updateArtwork(bitmap: Bitmap?) {
        artwork = bitmap
        if (_state.value.isActive) {
            publishNotification(playing = _state.value != ReaderSpeechState.PAUSED)
        }
    }

    fun skipNextChapter() {
        skip("nextChapter")
    }

    fun skipPreviousChapter() {
        skip("prevChapter")
    }

    fun recenter() {
        val bridge = bridgeProvider() ?: return
        val seg = _currentSegment.value ?: return
        if (!_state.value.isActive) return
        scope.launch {
            runCatching { bridge.speechCommand("recenter", segment = seg) }
        }
    }

    fun restartFromCurrentPage() {
        val engine = activeEngine ?: return
        if (!_state.value.isActive) return
        start(
            engine = engine,
            rate = activeRate,
            title = bookTitle,
            artwork = artwork,
            fromCfi = null,
            skipPreparingFlash = engine is Engine.System && ttsInitialized,
        )
    }

    private fun skip(action: String) {
        val bridge = bridgeProvider() ?: return
        val engine = activeEngine ?: return
        if (!_state.value.isActive) return
        val currentGen = generation
        val title = bookTitle
        val cover = artwork
        val rate = activeRate
        scope.launch {
            val target = runCatching { bridge.speechCommand(action) }.getOrNull() ?: return@launch
            if (generation != currentGen) return@launch
            start(
                engine = engine,
                rate = rate,
                title = title,
                artwork = cover,
                fromCfi = target.cfi,
                skipPreparingFlash = engine is Engine.System && ttsInitialized,
            )
        }
    }

    fun refreshServices(engine: Engine) {
        val server = when (engine) {
            is Engine.Instance -> engine.server
            is Engine.Edge -> engine.server ?: return
            else -> return
        }
        val account = server.account ?: return
        scope.launch {
            try {
                val services = server.speechServices()
                deviceTtsStore.syncPersonalServices(services, account, server)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A failed refresh must leave offline credentials available.
            }
            if (engine is Engine.Instance && server.account == account) {
                runCatching { server.speechVoices(engine.serviceId) }
            }
        }
    }

    fun failUnavailable() = fail(appContext.getString(R.string.speech_source_unavailable))

    fun start(
        engine: Engine = Engine.System(null),
        rate: Double = 1.0,
        title: String? = null,
        artwork: Bitmap? = null,
        fromCfi: String? = null,
        resumeCharOffset: Int = 0,
        skipPreparingFlash: Boolean = false,
    ) {
        val bridge = bridgeProvider()
        if (bridge == null || !rate.isFinite() || rate !in 0.5..2.0) {
            fail(appContext.getString(R.string.speech_source_unavailable))
            return
        }
        val initialSegment = fromCfi?.let { SpeechSegment(text = "", cfi = it) }
            ?: failedPosition?.takeIf { it.second == anchorKeyProvider() }?.first
        val retainedArtwork = artwork ?: this.artwork
        onBeforePlay()
        reset(clearReader = false, restarting = true)
        activeEngine = engine
        activeRate = rate
        bookTitle = title
        this.artwork = retainedArtwork
        val currentGen = generation
        _errorMessage.value = null
        _voiceSwitchWarning.value = null
        _state.value = if (skipPreparingFlash) ReaderSpeechState.PLAYING else ReaderSpeechState.PREPARING
        if (!acquireAudioFocus()) {
            fail(appContext.getString(R.string.speech_audio_failed))
            return
        }
        registerNoisyReceiver()
        publishNotification(playing = true)

        job = scope.launch {
            try {
                var candidate = bridge.speechCommand("start", segment = initialSegment)
                if (candidate == null) {
                    throw IllegalStateException(appContext.getString(R.string.speech_no_text))
                }
                bufferedSegments.clear()
                var lastSectionIndex = candidate.sectionIndex
                var pendingResumeOffset = resumeCharOffset.coerceAtLeast(0)
                while (candidate != null && isActive && currentGen == generation) {
                    val seg = candidate
                    if (lastSectionIndex >= 0 && seg.sectionIndex >= 0 && seg.sectionIndex != lastSectionIndex) {
                        if (onChapterBoundaryReached()) {
                            _currentSegment.value = seg
                            _state.value = ReaderSpeechState.PAUSED
                            pendingRestart = Triple(engine, activeRate, seg.cfi)
                            publishNotification(playing = false)
                            return@launch
                        }
                    }
                    if (seg.sectionIndex >= 0) {
                        lastSectionIndex = seg.sectionIndex
                    }
                    _currentSegment.value = seg
                    publishNotification(playing = true)
                    // Best-effort reveal so lock-screen WebView throttling never blocks audio progression.
                    withTimeoutOrNull(1_500L) {
                        runCatching { bridge.speechCommand("reveal", segment = seg) }
                    }
                    if (bufferedSegments.isEmpty()) {
                        val batch = withTimeoutOrNull(2_000L) {
                            bridge.speechBatch(48)
                        }.orEmpty()
                        batch.forEach { bufferedSegments.addLast(it) }
                    }
                    val charOffset = pendingResumeOffset
                    pendingResumeOffset = 0
                    when (engine) {
                        is Engine.System -> playSystem(seg, engine.voiceId, engine.enginePackage, charOffset)
                        else -> {
                            schedulePrefetch(engine, bridge, currentGen)
                            playAudioSegment(seg, engine, currentGen)
                        }
                    }
                    candidate = if (bufferedSegments.isNotEmpty()) {
                        bufferedSegments.removeFirst()
                    } else {
                        bridge.speechCommand("next")
                    }
                }
                if (currentGen == generation) stop()
            } catch (e: CancellationException) {
                if (currentGen == generation) stop()
                throw e
            } catch (e: Exception) {
                if (currentGen != generation) return@launch
                val failed = _currentSegment.value?.let { it to anchorKeyProvider() }
                fail(e.speechMessage(appContext, R.string.speech_audio_failed))
                failedPosition = failed
            }
        }
    }

    fun pause() {
        if (_state.value != ReaderSpeechState.PLAYING) return
        val player = mediaPlayer
        if (player != null) {
            runCatching { player.pause() }
        } else {
            activeUtterancePaused = true
            val seg = _currentSegment.value
            pausedCharOffset = if (seg != null && lastSpokenCharOffset > 0) {
                computeClauseResumeOffset(seg.text, lastSpokenCharOffset)
            } else {
                0
            }
            ttsEngine?.stop()
        }
        _state.value = ReaderSpeechState.PAUSED
        publishNotification(playing = false)
    }

    fun resume() {
        if (_state.value != ReaderSpeechState.PAUSED) return
        if (interruptedWhilePlaying || !acquireAudioFocus()) return
        val pending = pendingRestart
        if (pending != null) {
            val title = bookTitle
            val cover = artwork
            pendingRestart = null
            start(
                engine = pending.first,
                rate = pending.second,
                title = title,
                artwork = cover,
                fromCfi = pending.third,
                skipPreparingFlash = pending.first is Engine.System && ttsInitialized,
            )
            return
        }
        val player = mediaPlayer
        if (player != null) {
            runCatching {
                applyPlayerRate(player, activeRate)
                player.start()
            }.onFailure {
                fail(appContext.getString(R.string.speech_audio_failed))
                return
            }
        } else if (activeUtterancePaused) {
            val seg = _currentSegment.value
            val engine = activeEngine
            val resumeOffset = pausedCharOffset
            activeUtterancePaused = false
            pausedCharOffset = 0
            if (seg != null && engine != null) {
                start(
                    engine = engine,
                    rate = activeRate,
                    title = bookTitle,
                    artwork = artwork,
                    fromCfi = seg.cfi,
                    resumeCharOffset = resumeOffset,
                    skipPreparingFlash = engine is Engine.System && ttsInitialized,
                )
                return
            }
        }
        _state.value = ReaderSpeechState.PLAYING
        publishNotification(playing = true)
    }

    fun updateConfiguration(engine: Engine, rate: Double) {
        if (!_state.value.isActive || !rate.isFinite() || rate !in 0.5..2.0) return
        val sameEngine = activeEngine?.matches(engine) == true
        val sameRate = abs(activeRate - rate) < 0.001
        if (sameEngine && sameRate) return
        activeRate = rate
        val player = mediaPlayer
        if (sameEngine && player != null) {
            if (_state.value == ReaderSpeechState.PLAYING) applyPlayerRate(player, rate)
            pendingRestart = pendingRestart?.let { Triple(it.first, rate, it.third) }
            return
        }
        val title = bookTitle
        val cover = artwork
        val cfi = _currentSegment.value?.cfi
        if (_state.value == ReaderSpeechState.PAUSED) {
            activeEngine = engine
            pendingRestart = Triple(engine, rate, cfi)
            return
        }
        start(
            engine = engine,
            rate = rate,
            title = title,
            artwork = cover,
            fromCfi = cfi,
            skipPreparingFlash = engine is Engine.System && ttsInitialized,
        )
    }

    fun fail(message: String) {
        stop(clearReader = true)
        _errorMessage.value = message
        _state.value = ReaderSpeechState.FAILED
    }

    fun stop(clearReader: Boolean = true) = reset(clearReader, restarting = false)

    private fun reset(clearReader: Boolean, restarting: Boolean) {
        generation++
        val wasActive = job != null || _state.value.isActive
        job?.cancel()
        job = null
        boundaryJob?.cancel()
        boundaryJob = null
        cancelPrefetch()
        bufferedSegments.clear()
        if (wasActive && clearReader) {
            bridgeProvider()?.stopSpeechImmediate()
        }
        activeUtteranceId = null
        activeUtteranceDone?.cancel()
        activeUtteranceDone = null
        activeUtterancePaused = false
        activeUtteranceResumeOffset = 0
        lastSpokenCharOffset = 0
        pausedCharOffset = 0
        ttsEngine?.stop()
        releasePlayer()
        _currentSegment.value = null
        _errorMessage.value = null
        failedPosition = null
        activeEngine = null
        pendingRestart = null
        bookTitle = null
        interruptedWhilePlaying = false
        if (!restarting) {
            _state.value = ReaderSpeechState.IDLE
        }
        if (wasActive && !restarting) {
            unregisterNoisyReceiver()
            abandonAudioFocus()
            ReaderSpeechService.detachAndStop(appContext, owner = this)
        }
    }

    fun dispose() {
        stop()
        shutdownTtsEngine()
        scope.cancel()
    }

    private suspend fun playSystem(
        segment: SpeechSegment,
        voiceId: String?,
        enginePackage: String?,
        resumeCharOffset: Int = 0,
    ) {
        while (_state.value == ReaderSpeechState.PAUSED) delay(50)
        // Rebuilding TextToSpeech when returning to system default clears any previously
        // bound voice in Android's internal mParams bundle (no public clear-voice API exists).
        val needsResetToDefault = voiceId.isNullOrBlank() && lastAppliedVoiceId != null
        val tts = ensureTts(enginePackage = enginePackage, forceRebuild = needsResetToDefault)
        if (!ttsReady.await()) {
            shutdownTtsEngine()
            throw IllegalStateException(appContext.getString(R.string.speech_system_init))
        }
        while (_state.value == ReaderSpeechState.PAUSED) delay(50)
        if (!voiceId.isNullOrBlank()) {
            val match = tts.voices?.firstOrNull { it.name == voiceId }
                ?: throw IllegalStateException(appContext.getString(R.string.speech_voice_unavailable))
            val status = tts.setVoice(match)
            if (status != TextToSpeech.SUCCESS) {
                throw IllegalStateException(appContext.getString(R.string.speech_voice_unavailable))
            }
            lastAppliedVoiceId = match.name
            val actualName = runCatching { tts.voice?.name }.getOrNull()
            if (actualName != null && actualName != match.name) {
                _voiceSwitchWarning.value = appContext.getString(R.string.speech_voice_switch_ignored_hint)
            } else {
                _voiceSwitchWarning.value = null
            }
        } else {
            _voiceSwitchWarning.value = null
            lastAppliedVoiceId = null
            if (!segment.language.isNullOrBlank()) {
                runCatching { tts.language = Locale.forLanguageTag(segment.language) }
            }
        }
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        tts.setSpeechRate(activeRate.toFloat())
        val safeOffset = resumeCharOffset.coerceIn(0, (segment.text.length - 1).coerceAtLeast(0))
        val spokenText = if (safeOffset > 0) segment.text.substring(safeOffset) else segment.text
        if (spokenText.isBlank()) return
        val uttId = UUID.randomUUID().toString()
        val done = CompletableDeferred<Int>()
        activeUtteranceId = uttId
        activeUtteranceDone = done
        activeUtterancePaused = false
        activeUtteranceResumeOffset = safeOffset
        lastSpokenCharOffset = safeOffset
        _state.value = ReaderSpeechState.PLAYING
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
        }
        val queued = tts.speak(spokenText, TextToSpeech.QUEUE_FLUSH, params, uttId)
        if (queued != TextToSpeech.SUCCESS) {
            activeUtteranceId = null
            activeUtteranceDone = null
            shutdownTtsEngine()
            throw IllegalStateException(appContext.getString(R.string.speech_audio_failed))
        }
        val resultCode = done.await()
        activeUtteranceId = null
        activeUtteranceDone = null
        while (_state.value == ReaderSpeechState.PAUSED) delay(50)
        if (resultCode != TextToSpeech.SUCCESS) {
            shutdownTtsEngine()
            throw IllegalStateException(appContext.getString(R.string.speech_system_error, resultCode))
        }
    }

    private suspend fun playAudioSegment(segment: SpeechSegment, engine: Engine, currentGen: Int) {
        val audio = fetchAudioSegment(segment, engine)
        while (_state.value == ReaderSpeechState.PAUSED) delay(50)
        if (engine is Engine.Instance && engine.server.account != engine.account) {
            throw IllegalStateException(appContext.getString(R.string.speech_source_unavailable))
        }
        val player = createPlayer(audio.data)
        try {
            while (_state.value == ReaderSpeechState.PAUSED) delay(50)
        } catch (e: CancellationException) {
            player.release()
            throw e
        }
        mediaPlayer = player
        applyPlayerRate(player, activeRate)
        player.start()
        _state.value = ReaderSpeechState.PLAYING

        val boundaries = buildBoundaryRanges(segment.text, audio.boundaries)
        var boundaryIdx = 0
        try {
            while (currentGen == generation) {
                if (engine is Engine.Instance && engine.server.account != engine.account) {
                    throw IllegalStateException(appContext.getString(R.string.speech_source_unavailable))
                }
                val playing = runCatching { player.isPlaying }.getOrDefault(false)
                if (!playing && _state.value != ReaderSpeechState.PAUSED) {
                    break
                }
                if (_state.value == ReaderSpeechState.PLAYING && boundaries.isNotEmpty()) {
                    val positionMs = runCatching { player.currentPosition }.getOrDefault(0)
                    val startIdx = boundaryIdx
                    while (boundaryIdx < boundaries.size && positionMs >= boundaries[boundaryIdx].timeMs) {
                        boundaryIdx++
                    }
                    if (boundaryIdx > startIdx) {
                        val b = boundaries[boundaryIdx - 1]
                        highlight(b.start, b.length)
                    }
                }
                delay(30)
            }
        } finally {
            if (mediaPlayer === player) releasePlayer()
        }
    }

    private suspend fun createPlayer(bytes: ByteArray): MediaPlayer = withContext(Dispatchers.IO) {
        val dataSource = object : MediaDataSource() {
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (position >= bytes.size) return -1
                val remaining = (bytes.size - position).toInt()
                val count = minOf(size, remaining)
                System.arraycopy(bytes, position.toInt(), buffer, offset, count)
                return count
            }

            override fun getSize(): Long = bytes.size.toLong()
            override fun close() {}
        }
        MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            setDataSource(dataSource)
            prepare()
        }
    }

    private fun applyPlayerRate(player: MediaPlayer, rate: Double) {
        runCatching {
            val params = (player.playbackParams ?: PlaybackParams()).apply {
                speed = rate.toFloat().coerceIn(0.5f, 2.0f)
            }
            player.playbackParams = params
        }
    }

    private fun releasePlayer() {
        val old = mediaPlayer
        mediaPlayer = null
        if (old != null) {
            runCatching { old.stop() }
            runCatching { old.release() }
        }
    }

    private fun highlight(start: Int, length: Int) {
        val segment = _currentSegment.value ?: return
        val bridge = bridgeProvider() ?: return
        val currentGen = generation
        boundaryJob?.cancel()
        boundaryJob = scope.launch {
            if (generation != currentGen) return@launch
            runCatching { bridge.speechCommand("boundary", segment = segment, start = start, length = length) }
        }
    }

    // MARK: - Prefetch queue (maxConcurrent = 3, maxCache = 10)

    private fun cancelPrefetch() {
        peekJob?.cancel()
        peekJob = null
        prefetchQueue.clear()
        prefetchTasks.values.forEach { it.cancel() }
        prefetchTasks.clear()
        inFlightPrefetches.set(0)
    }

    private fun schedulePrefetch(engine: Engine, bridge: PublicationWebView, targetGen: Int) {
        peekJob?.cancel()
        peekJob = scope.launch {
            val upcoming = bridge.speechPeek()
            if (generation != targetGen) return@launch
            val queued = prefetchQueue.map { it.prefetchKey }.toSet()
            for (item in upcoming) {
                val key = item.prefetchKey
                if (key !in prefetchTasks && key !in queued) {
                    prefetchQueue.addLast(item)
                }
            }
            pumpPrefetch(engine, targetGen)
        }
    }

    private fun pumpPrefetch(engine: Engine, targetGen: Int) {
        if (generation != targetGen || engine is Engine.System) return
        while (inFlightPrefetches.get() < MAX_CONCURRENT_PREFETCHES && prefetchQueue.isNotEmpty()) {
            val next = prefetchQueue.removeFirst()
            val key = next.prefetchKey
            if (key in prefetchTasks) continue
            if (engine is Engine.Instance && engine.server.account != engine.account) {
                cancelPrefetch()
                return
            }
            inFlightPrefetches.incrementAndGet()
            val task = scope.async(Dispatchers.IO) {
                synthesizeAudio(next.text, engine)
            }
            prefetchTasks[key] = task
            while (prefetchTasks.size > MAX_PREFETCH_CACHE_ENTRIES) {
                val eldest = prefetchTasks.keys.firstOrNull() ?: break
                prefetchTasks.remove(eldest)?.cancel()
            }
            scope.launch {
                runCatching { task.await() }
                if (generation != targetGen) return@launch
                inFlightPrefetches.updateAndGet { maxOf(0, it - 1) }
                pumpPrefetch(engine, targetGen)
            }
        }
    }

    private suspend fun fetchAudioSegment(segment: SpeechSegment, engine: Engine): InstanceSpeechAudio {
        val key = segment.prefetchKey
        prefetchQueue.removeAll { it.prefetchKey == key }
        val prefetched = prefetchTasks.remove(key)
        if (prefetched != null) {
            val audio = runCatching { prefetched.await() }.getOrNull()
            if (audio != null) return audio
        }
        return withContext(Dispatchers.IO) { synthesizeAudio(segment.text, engine) }
    }

    private suspend fun synthesizeAudio(text: String, engine: Engine): InstanceSpeechAudio {
        return when (engine) {
            is Engine.System -> throw IllegalStateException(appContext.getString(R.string.speech_source_unavailable))
            is Engine.Edge -> {
                try {
                    deviceTtsStore.synthesizeEdge(text = text, voice = engine.voice, rate = 1.0)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val srv = engine.server
                    val acc = engine.account
                    if (srv != null && acc != null && srv.account == acc) {
                        srv.synthesizeServerSpeech(text, serviceId = null, voice = engine.voice, rate = 1.0, expectedAccount = acc)
                    } else {
                        throw e
                    }
                }
            }
            is Engine.Device -> deviceTtsStore.synthesize(service = engine.service, text = text, voice = engine.voice, rate = 1.0)
            is Engine.Instance -> {
                val synced = deviceTtsStore.syncedService(engine.serviceId, engine.account)
                if (synced != null && deviceTtsStore.hasCredentials(synced)) {
                    try {
                        return deviceTtsStore.synthesize(service = synced, text = text, voice = engine.voice, rate = 1.0)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        if (engine.server.account == engine.account) {
                            return engine.server.synthesizeServerSpeech(
                                text = text,
                                serviceId = engine.serviceId,
                                voice = engine.voice,
                                rate = 1.0,
                                expectedAccount = engine.account,
                            )
                        }
                        throw IllegalStateException(appContext.getString(R.string.speech_source_unavailable))
                    }
                }
                if (engine.server.account != engine.account) throw IllegalStateException(appContext.getString(R.string.speech_source_unavailable))
                engine.server.synthesizeServerSpeech(
                    text = text,
                    serviceId = engine.serviceId,
                    voice = engine.voice,
                    rate = 1.0,
                    expectedAccount = engine.account,
                )
            }
        }
    }

    // MARK: - Audio focus / route / notification

    private fun acquireAudioFocus(): Boolean {
        if (focusRequest != null) return true
        val mgr = audioManager ?: return false
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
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

    private fun publishNotification(playing: Boolean) {
        val chapter = _currentSegment.value?.chapter?.takeIf { it.isNotBlank() }
            ?: chapterProvider()?.trim().orEmpty()
        val (title, artist) = formatSystemMediaLabels(
            chapterOrTrack = chapter,
            bookTitle = bookTitle,
            author = authorProvider(),
            fallbackTitle = appContext.getString(R.string.speech_now_playing_fallback),
        )
        ReaderSpeechService.attachAndPublish(
            context = appContext,
            delegate = this,
            snapshot = ReaderSpeechService.NotificationSnapshot(
                title = title,
                artist = artist,
                artwork = artwork,
                playing = playing,
                playbackSpeed = activeRate.toFloat(),
                canSeek = false,
                sleepTimerLabel = sleepTimerLabelProvider(),
            ),
        )
    }

    private data class BoundaryRange(val timeMs: Long, val start: Int, val length: Int)

    private fun buildBoundaryRanges(
        text: String,
        boundaries: List<app.bookdock.android.model.SpeechWordBoundary>,
    ): List<BoundaryRange> {
        if (boundaries.isEmpty()) return emptyList()
        val out = ArrayList<BoundaryRange>(boundaries.size)
        var cursor = 0
        for (b in boundaries) {
            val idx = text.indexOf(b.text, startIndex = cursor, ignoreCase = true)
            if (idx < 0) continue
            cursor = idx + b.text.length
            out.add(BoundaryRange(timeMs = (b.offset / 10_000.0).toLong(), start = idx, length = b.text.length))
        }
        return out
    }

    companion object {
        private const val MAX_CONCURRENT_PREFETCHES = 3
        private const val MAX_PREFETCH_CACHE_ENTRIES = 10
        private val CLAUSE_DELIMITERS = setOf('，', '。', '！', '？', '；', '：', ',', '.', '!', '?', ';', ':', '\n')

        /**
         * Steps back from [charOffset] to the start of the current clause so resuming
         * Android system TTS sounds natural instead of starting mid-word or restarting the whole paragraph.
         */
        internal fun computeClauseResumeOffset(text: String, charOffset: Int): Int {
            if (text.isEmpty() || charOffset <= 0) return 0
            val clamped = charOffset.coerceAtMost(text.length - 1)
            for (i in clamped - 1 downTo 0) {
                if (text[i] in CLAUSE_DELIMITERS) {
                    var start = i + 1
                    while (start < text.length && text[start].isWhitespace()) start++
                    return if (start < text.length) start else 0
                }
            }
            return 0
        }
    }
}
