package app.bookdock.android.ui.reader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.R
import app.bookdock.android.data.device.DeviceTtsStore
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.cachedSpeechVoices
import app.bookdock.android.data.server.speechServices
import app.bookdock.android.data.server.speechVoices
import app.bookdock.android.model.DeviceTtsService
import app.bookdock.android.model.InstanceSpeechService
import app.bookdock.android.model.InstanceSpeechVoice
import app.bookdock.android.model.ReaderSpeechPreferences
import app.bookdock.android.model.ReaderSpeechState
import app.bookdock.android.model.SleepTimerMode
import app.bookdock.android.model.SleepTimerState
import app.bookdock.android.model.SpeechEngineType
import app.bookdock.android.model.SystemTtsEngineOption
import app.bookdock.android.model.TtsProviderPreset
import app.bookdock.android.reader.PublicationWebView
import app.bookdock.android.reader.ReaderSpeechController
import app.bookdock.android.reader.formatSleepCountdown
import app.bookdock.android.ui.components.AIBrandIcon
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.settings.TtsSettingsScreen
import app.bookdock.android.ui.theme.BookdockTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Bundled speech configuration passed into `ReaderScreen` so adding TTS
 * doesn't bloat its parameter list or JVM method bytecode.
 */
data class ReaderSpeechHost(
    val deviceTtsStore: DeviceTtsStore,
    val loadPreferences: () -> ReaderSpeechPreferences,
    val savePreferences: (ReaderSpeechPreferences) -> Unit,
)

class ReaderSpeechSession internal constructor(
    val controller: ReaderSpeechController,
    val host: ReaderSpeechHost,
    val sleepTimer: app.bookdock.android.reader.ReaderSleepTimer? = null,
    private val readyProvider: () -> Boolean,
    private val titleProvider: () -> String,
    private val serverProvider: () -> BookDockServer?,
    private val onStopAutoReading: () -> Unit,
    private val onHideChrome: () -> Unit,
) {
    var sheetOpen by mutableStateOf(false)
    var preferences by mutableStateOf(host.loadPreferences())
    var systemVoices by mutableStateOf<List<Voice>>(emptyList())
    var systemEngines by mutableStateOf<List<SystemTtsEngineOption>>(emptyList())

    fun resolveEngine(): ReaderSpeechController.Engine? {
        val store = host.deviceTtsStore
        val srv = serverProvider()
        return when (preferences.engine) {
            SpeechEngineType.SYSTEM -> ReaderSpeechController.Engine.System(
                voiceId = preferences.voiceId,
                enginePackage = preferences.systemEnginePackage,
            )
            SpeechEngineType.EDGE -> ReaderSpeechController.Engine.Edge(srv, srv?.account, preferences.voiceId)
            SpeechEngineType.DEVICE_SERVICE -> {
                val id = preferences.serviceId ?: return null
                val svc = store.service(id)?.takeIf { it.remoteId == null && it.enabled && store.hasCredentials(it) } ?: return null
                ReaderSpeechController.Engine.Device(svc, preferences.voiceId)
            }
            SpeechEngineType.SERVICE -> {
                val id = preferences.serviceId?.takeIf { it.isNotBlank() } ?: return null
                val account = srv?.account ?: return null
                ReaderSpeechController.Engine.Instance(srv, account, id, preferences.voiceId)
            }
        }
    }

    fun start(fromCfi: String? = null): Boolean {
        val engine = resolveEngine()
        if (!readyProvider() || engine == null) {
            controller.failUnavailable()
            return false
        }
        onStopAutoReading()
        controller.refreshServices(engine)
        controller.start(engine = engine, rate = preferences.rate, title = titleProvider(), fromCfi = fromCfi)
        return controller.state.value == ReaderSpeechState.PREPARING
    }

    fun begin() {
        if (start()) {
            sheetOpen = false
            onHideChrome()
        } else {
            sheetOpen = true
        }
    }

    fun toggleFromMenu() {
        if (controller.state.value.isActive) controller.stop() else begin()
    }

    fun handlePillToggle(state: ReaderSpeechState) {
        when (state) {
            ReaderSpeechState.PLAYING -> controller.pause()
            ReaderSpeechState.PAUSED -> controller.resume()
            ReaderSpeechState.FAILED -> sheetOpen = true
            else -> Unit
        }
    }

    fun startFromSelection(cfi: String) {
        if (start(fromCfi = cfi)) onHideChrome() else sheetOpen = true
    }

    fun updatePreferences(next: ReaderSpeechPreferences) {
        val clamped = next.clamped()
        preferences = clamped
        host.savePreferences(clamped)
        if (controller.state.value.isActive) {
            resolveEngine()?.let { controller.updateConfiguration(it, clamped.rate) }
        }
    }
}

@Composable
fun rememberReaderSpeechSession(
    mountKey: Any,
    account: app.bookdock.android.model.ServerAccount?,
    host: ReaderSpeechHost?,
    sleepTimer: app.bookdock.android.reader.ReaderSleepTimer? = null,
    readyProvider: () -> Boolean,
    titleProvider: () -> String,
    authorProvider: () -> String? = { null },
    sleepTimerLabelProvider: () -> String? = { null },
    onBeforePlay: () -> Unit = {},
    onChapterBoundaryReached: () -> Boolean = { false },
    artwork: Bitmap?,
    bridgeProvider: () -> PublicationWebView?,
    chapterProvider: () -> String?,
    anchorKeyProvider: () -> String?,
    serverProvider: () -> BookDockServer?,
    onStopAutoReading: () -> Unit,
    onHideChrome: () -> Unit,
): ReaderSpeechSession? {
    val context = LocalContext.current
    val session = remember(mountKey, account, host, sleepTimer) {
        host?.let {
            val controller = ReaderSpeechController(
                context = context,
                deviceTtsStore = it.deviceTtsStore,
                bridgeProvider = bridgeProvider,
                chapterProvider = chapterProvider,
                anchorKeyProvider = anchorKeyProvider,
                authorProvider = authorProvider,
                sleepTimerLabelProvider = sleepTimerLabelProvider,
                onBeforePlay = onBeforePlay,
                onChapterBoundaryReached = onChapterBoundaryReached,
            )
            ReaderSpeechSession(
                controller = controller,
                host = it,
                sleepTimer = sleepTimer,
                readyProvider = readyProvider,
                titleProvider = titleProvider,
                serverProvider = serverProvider,
                onStopAutoReading = onStopAutoReading,
                onHideChrome = onHideChrome,
            )
        }
    }
    DisposableEffect(session) {
        onDispose { session?.controller?.dispose() }
    }
    LaunchedEffect(session, artwork) {
        session?.controller?.updateArtwork(artwork)
    }
    LaunchedEffect(session?.sheetOpen, session?.preferences?.systemEnginePackage, session) {
        if (session != null && session.sheetOpen) {
            if (session.systemEngines.isEmpty()) {
                session.systemEngines = session.controller.listSystemEngines()
            }
            session.systemVoices = session.controller.listSystemVoices(session.preferences.systemEnginePackage)
        }
    }
    return session
}

internal fun decodeReaderArtwork(bytes: ByteArray, maxPixelSize: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (bounds.outWidth / sample > maxPixelSize * 2 || bounds.outHeight / sample > maxPixelSize * 2) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}.getOrNull()

@Composable
fun ReaderSpeechOverlay(
    session: ReaderSpeechSession?,
    server: BookDockServer?,
    isOwner: Boolean,
    onHideChrome: () -> Unit,
) {
    if (session == null || !session.sheetOpen) return
    val state by session.controller.state.collectAsState()
    val error by session.controller.errorMessage.collectAsState()
    val voiceWarning by session.controller.voiceSwitchWarning.collectAsState()
    val idleSleepFlow = remember { kotlinx.coroutines.flow.MutableStateFlow(SleepTimerState()) }
    val sleepTimer by (session.sleepTimer?.state ?: idleSleepFlow).collectAsState()
    ReaderSpeechSheet(
        state = state,
        errorMessage = error,
        voiceSwitchWarning = voiceWarning,
        server = server,
        deviceTtsStore = session.host.deviceTtsStore,
        preferences = session.preferences,
        systemVoices = session.systemVoices,
        systemEngines = session.systemEngines,
        sleepTimer = sleepTimer,
        onSelectSleepMinutes = { session.sleepTimer?.setMinutes(it) },
        onSelectSleepChapters = { session.sleepTimer?.setChapters(it) },
        onCancelSleepTimer = { session.sleepTimer?.cancel() },
        isOwner = isOwner,
        onPreferencesChange = session::updatePreferences,
        onStart = session::begin,
        onPause = session.controller::pause,
        onResume = {
            session.controller.resume()
            session.sheetOpen = false
            onHideChrome()
        },
        onStop = session.controller::stop,
        onPrevChapter = session.controller::skipPreviousChapter,
        onNextChapter = session.controller::skipNextChapter,
        onRecenter = {
            session.controller.recenter()
            session.sheetOpen = false
            onHideChrome()
        },
        onReadFromHere = {
            session.controller.restartFromCurrentPage()
            session.sheetOpen = false
            onHideChrome()
        },
        onDismiss = { session.sheetOpen = false },
    )
}

/**
 * Floating 36dp read-aloud activity capsule reusing [ReaderActivityCapsule].
 * Mirrors iOS `ReaderSpeechPill`.
 */
@Composable
fun ReaderSpeechPill(
    state: ReaderSpeechState,
    sleepTimer: SleepTimerState = SleepTimerState(),
    onTogglePause: () -> Unit,
    onOpenSettings: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showPreparing = rememberDelayedLoading(state == ReaderSpeechState.PREPARING)
    val sleepBadge = sleepTimerShortBadge(sleepTimer)
    val label = when {
        showPreparing -> stringResource(R.string.speech_preparing)
        state == ReaderSpeechState.FAILED -> stringResource(R.string.speech_failed)
        sleepBadge != null -> sleepBadge
        state == ReaderSpeechState.PLAYING || state == ReaderSpeechState.PREPARING -> stringResource(R.string.speech_playing)
        state == ReaderSpeechState.PAUSED -> stringResource(R.string.speech_paused)
        else -> ""
    }
    val icon = when {
        state == ReaderSpeechState.PLAYING || (state == ReaderSpeechState.PREPARING && !showPreparing) -> Icons.Rounded.Pause
        state == ReaderSpeechState.FAILED -> Icons.Outlined.ErrorOutline
        else -> Icons.Rounded.PlayArrow
    }
    ReaderActivityCapsule(
        primaryIcon = icon,
        primaryLabel = label,
        primaryContentDescription = label,
        onPrimaryClick = onTogglePause,
        enabled = state != ReaderSpeechState.PREPARING,
        secondaryIcon = Icons.Outlined.Tune,
        secondaryContentDescription = stringResource(R.string.speech_settings),
        onSecondaryClick = onOpenSettings,
        stopContentDescription = stringResource(R.string.speech_stop),
        onStopClick = onStop,
        modifier = modifier,
    )
}

/**
 * Reader read-aloud configuration sheet mirroring iOS `ReaderSpeechSheet.swift`.
 * Reuses [ReaderStepperSliderRow], [ReaderTransportBar], and [AIBrandIcon].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderSpeechSheet(
    state: ReaderSpeechState,
    errorMessage: String?,
    voiceSwitchWarning: String? = null,
    server: BookDockServer?,
    deviceTtsStore: DeviceTtsStore,
    preferences: ReaderSpeechPreferences,
    systemVoices: List<Voice>,
    systemEngines: List<SystemTtsEngineOption> = emptyList(),
    sleepTimer: SleepTimerState = SleepTimerState(),
    onSelectSleepMinutes: (Int) -> Unit = {},
    onSelectSleepChapters: (Int) -> Unit = {},
    onCancelSleepTimer: () -> Unit = {},
    isOwner: Boolean = false,
    onPreferencesChange: (ReaderSpeechPreferences) -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onPrevChapter: () -> Unit = {},
    onNextChapter: () -> Unit = {},
    onRecenter: () -> Unit = {},
    onReadFromHere: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var services by remember(server) { mutableStateOf(server?.cachedSpeechServices) }
    var deviceServices by remember { mutableStateOf(deviceTtsStore.standaloneServices()) }
    var serviceVoices by remember { mutableStateOf<List<InstanceSpeechVoice>?>(null) }
    var loadingServices by remember { mutableStateOf(false) }
    var loadingVoices by remember { mutableStateOf(false) }
    var loadedServices by remember(server) { mutableStateOf(server?.cachedSpeechServices != null) }
    var serviceListFailed by remember { mutableStateOf(false) }
    var voiceListFailed by remember { mutableStateOf(false) }
    var voiceReload by remember { mutableIntStateOf(0) }
    var showingManager by remember { mutableStateOf(false) }
    var engineMenuOpen by remember { mutableStateOf(false) }
    var systemEngineMenuOpen by remember { mutableStateOf(false) }
    var voiceMenuOpen by remember { mutableStateOf(false) }

    val effectiveServices = services ?: server?.cachedSpeechServices.orEmpty()
    val serviceOptions = remember(effectiveServices) {
        effectiveServices.filter { it.enabled && it.credentialsConfigured }
    }
    val deviceServiceOptions = remember(deviceServices) {
        deviceServices.filter { it.enabled && deviceTtsStore.hasCredentials(it) }
    }
    val engineSelectionKey = remember(preferences.engine, preferences.serviceId) {
        when (preferences.engine) {
            SpeechEngineType.SYSTEM -> "system"
            SpeechEngineType.EDGE -> "edge"
            SpeechEngineType.DEVICE_SERVICE -> "device:${preferences.serviceId.orEmpty()}"
            SpeechEngineType.SERVICE -> "service:${preferences.serviceId.orEmpty()}"
        }
    }
    val effectiveServiceVoices = serviceVoices ?: run {
        if (preferences.engine == SpeechEngineType.SERVICE && !preferences.serviceId.isNullOrBlank()) {
            server?.cachedSpeechVoices(preferences.serviceId).orEmpty()
        } else {
            emptyList()
        }
    }
    val hasKnownServices = loadedServices || server?.cachedSpeechServices != null
    val sourceUnavailable = when (preferences.engine) {
        SpeechEngineType.SYSTEM, SpeechEngineType.EDGE -> false
        SpeechEngineType.DEVICE_SERVICE -> {
            val id = preferences.serviceId
            id.isNullOrBlank() || deviceServiceOptions.none { it.id == id }
        }
        SpeechEngineType.SERVICE -> {
            server?.account == null ||
                preferences.serviceId.isNullOrBlank() ||
                (hasKnownServices && serviceOptions.none { it.id == preferences.serviceId })
        }
    }

    suspend fun loadServerServices(force: Boolean = false) {
        val srv = server ?: return
        val account = srv.account ?: return
        if (loadingServices) return
        if (services == null) {
            srv.cachedSpeechServices?.let {
                services = it
                loadedServices = true
            }
        }
        loadingServices = true
        try {
            val fetched = srv.speechServices(force = force)
            if (srv.account != account) return
            services = fetched
            loadedServices = true
            serviceListFailed = false
            deviceTtsStore.syncPersonalServices(fetched, account, srv)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (srv.account == account && effectiveServices.isEmpty()) {
                serviceListFailed = true
            }
        } finally {
            loadingServices = false
        }
    }

    LaunchedEffect(server) {
        deviceServices = deviceTtsStore.standaloneServices()
        loadServerServices(force = false)
    }

    LaunchedEffect(engineSelectionKey, voiceReload, deviceServices, server) {
        val currentKey = engineSelectionKey
        voiceListFailed = false
        when (preferences.engine) {
            SpeechEngineType.DEVICE_SERVICE -> {
                val target = deviceServiceOptions.firstOrNull { it.id == preferences.serviceId }
                if (target == null) {
                    serviceVoices = null
                    loadingVoices = false
                    return@LaunchedEffect
                }
                serviceVoices = null
                loadingVoices = true
                try {
                    val fetched = deviceTtsStore.listVoices(target)
                    if (engineSelectionKey == currentKey) serviceVoices = fetched
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (engineSelectionKey == currentKey) voiceListFailed = true
                } finally {
                    if (engineSelectionKey == currentKey) loadingVoices = false
                }
            }
            SpeechEngineType.SERVICE -> {
                val serviceId = preferences.serviceId
                val srv = server
                val account = srv?.account
                if (serviceId.isNullOrBlank() || srv == null || account == null) {
                    serviceVoices = null
                    loadingVoices = false
                    return@LaunchedEffect
                }
                val cached = srv.cachedSpeechVoices(serviceId)
                serviceVoices = cached
                loadingVoices = cached == null
                try {
                    val fetched = srv.speechVoices(serviceId, force = voiceReload > 0)
                    if (engineSelectionKey == currentKey && srv.account == account) {
                        serviceVoices = fetched
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (engineSelectionKey == currentKey && srv.account == account) {
                        val synced = deviceTtsStore.syncedService(serviceId, account)
                        val fallback = synced?.let { runCatching { deviceTtsStore.listVoices(it) }.getOrNull() }
                        if (!fallback.isNullOrEmpty()) {
                            serviceVoices = fallback
                        } else if (effectiveServiceVoices.isEmpty()) {
                            voiceListFailed = true
                        }
                    }
                } finally {
                    if (engineSelectionKey == currentKey && srv.account == account) {
                        loadingVoices = false
                    }
                }
            }
            else -> {
                serviceVoices = null
                loadingVoices = false
            }
        }
    }

    if (showingManager) {
        BookdockSheet(onDismissRequest = { showingManager = false }) {
            Box(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
                TtsSettingsScreen(
                    server = server,
                    deviceTtsStore = deviceTtsStore,
                    isOwner = isOwner,
                    inSheet = true,
                    onBack = { showingManager = false },
                    onChanged = {
                        deviceServices = deviceTtsStore.standaloneServices()
                        scope.launch { loadServerServices(force = true) }
                        voiceReload++
                    },
                )
            }
        }
    }

    val selectedEngineTitle = when (preferences.engine) {
        SpeechEngineType.SYSTEM -> stringResource(R.string.speech_system_voice)
        SpeechEngineType.EDGE -> "Edge TTS"
        SpeechEngineType.SERVICE -> serviceOptions.firstOrNull { it.id == preferences.serviceId }?.name
            ?: stringResource(R.string.speech_selected_source)
        SpeechEngineType.DEVICE_SERVICE -> deviceServiceOptions.firstOrNull { it.id == preferences.serviceId }?.name
            ?: stringResource(R.string.speech_selected_source)
    }
    val selectedEngineProvider = when (preferences.engine) {
        SpeechEngineType.SYSTEM, SpeechEngineType.EDGE -> null
        SpeechEngineType.SERVICE -> serviceOptions.firstOrNull { it.id == preferences.serviceId }?.provider
        SpeechEngineType.DEVICE_SERVICE -> deviceServiceOptions.firstOrNull { it.id == preferences.serviceId }?.canonicalProvider
    }
    val isActive = state.isActive
    val showPreparing = rememberDelayedLoading(state == ReaderSpeechState.PREPARING)
    val primaryTitle = when {
        showPreparing -> stringResource(R.string.speech_preparing)
        state == ReaderSpeechState.PLAYING || state == ReaderSpeechState.PREPARING -> stringResource(R.string.speech_pause)
        state == ReaderSpeechState.PAUSED -> stringResource(R.string.speech_resume)
        state == ReaderSpeechState.IDLE -> stringResource(R.string.speech_start)
        else -> stringResource(R.string.speech_retry)
    }
    val primaryIcon = if (state == ReaderSpeechState.PLAYING || state == ReaderSpeechState.PREPARING) Icons.Rounded.Pause else Icons.Rounded.PlayArrow
    val statusFooterText = buildList {
        if (state == ReaderSpeechState.FAILED && !errorMessage.isNullOrBlank()) add(errorMessage)
        if (sourceUnavailable) {
            val unavailable = stringResource(R.string.speech_source_unavailable)
            if (unavailable !in this) add(unavailable)
        } else if (serviceListFailed) {
            add(stringResource(R.string.speech_load_services_failed))
        }
    }.joinToString("\n").ifEmpty { null }
    val hasRecoveryActions = serviceListFailed ||
        (!isActive && preferences.engine != SpeechEngineType.SYSTEM && (state == ReaderSpeechState.FAILED || sourceUnavailable))

    fun selectEngine(key: String) {
        if (key == engineSelectionKey) return
        val next = when {
            key == "system" -> preferences.copy(engine = SpeechEngineType.SYSTEM, serviceId = null, voiceId = null)
            key == "edge" -> preferences.copy(engine = SpeechEngineType.EDGE, serviceId = null, voiceId = null)
            key.startsWith("device:") -> {
                val id = key.removePrefix("device:")
                val svc = deviceServiceOptions.firstOrNull { it.id == id }
                preferences.copy(engine = SpeechEngineType.DEVICE_SERVICE, serviceId = id, voiceId = svc?.defaultVoice)
            }
            key.startsWith("service:") -> {
                val id = key.removePrefix("service:")
                val svc = serviceOptions.firstOrNull { it.id == id }
                preferences.copy(engine = SpeechEngineType.SERVICE, serviceId = id, voiceId = svc?.defaultVoice)
            }
            else -> return
        }
        onPreferencesChange(next)
    }

    BookdockSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header: Manage Services | Read Aloud | Done
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.speech_manage_services),
                    fontSize = 15.sp,
                    color = colors.ink,
                    modifier = Modifier.clickable(role = Role.Button) { showingManager = true },
                )
                Text(
                    text = stringResource(R.string.speech_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Text(
                    text = stringResource(R.string.action_done),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onDismiss),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 6.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BookdockGroupedCard {
                    // Engine row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { engineMenuOpen = true }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(stringResource(R.string.speech_engine), fontSize = 15.sp, color = colors.ink)
                        Box {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (selectedEngineProvider != null) {
                                    AIBrandIcon(name = selectedEngineTitle, provider = selectedEngineProvider, size = 20.dp)
                                } else {
                                    Icon(
                                        imageVector = if (preferences.engine == SpeechEngineType.EDGE) {
                                            Icons.Outlined.Language
                                        } else {
                                            Icons.Outlined.GraphicEq
                                        },
                                        contentDescription = null,
                                        tint = colors.inkSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Text(
                                    text = selectedEngineTitle,
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Icon(
                                    imageVector = Icons.Outlined.UnfoldMore,
                                    contentDescription = null,
                                    tint = colors.inkTertiary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            BookdockPopupMenu(expanded = engineMenuOpen, onDismissRequest = { engineMenuOpen = false }) {
                                EngineMenuItem(stringResource(R.string.speech_system_voice), engineSelectionKey == "system") {
                                    engineMenuOpen = false; selectEngine("system")
                                }
                                EngineMenuItem("Edge TTS", engineSelectionKey == "edge") {
                                    engineMenuOpen = false; selectEngine("edge")
                                }
                                if (server?.account != null && serviceOptions.isNotEmpty()) {
                                    BookdockMenuDivider()
                                    serviceOptions.forEach { svc ->
                                        val key = "service:${svc.id}"
                                        EngineMenuItem(svc.name, engineSelectionKey == key) {
                                            engineMenuOpen = false; selectEngine(key)
                                        }
                                    }
                                }
                                if (deviceServiceOptions.isNotEmpty()) {
                                    BookdockMenuDivider()
                                    deviceServiceOptions.forEach { svc ->
                                        val key = "device:${svc.id}"
                                        EngineMenuItem(svc.name, engineSelectionKey == key) {
                                            engineMenuOpen = false; selectEngine(key)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // System engine row (Android TTS engine selection)
                    if (preferences.engine == SpeechEngineType.SYSTEM && systemEngines.size > 1) {
                        BookdockInsetDivider(startIndent = 14.dp)
                        val selectedSystemEngineLabel = preferences.systemEnginePackage?.let { pkg ->
                            systemEngines.firstOrNull { it.packageName == pkg }?.label ?: pkg
                        } ?: stringResource(R.string.speech_system_engine_default)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Button) { systemEngineMenuOpen = true }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(stringResource(R.string.speech_system_engine), fontSize = 15.sp, color = colors.ink)
                            Box {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = selectedSystemEngineLabel,
                                        fontSize = 14.sp,
                                        color = colors.inkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.UnfoldMore,
                                        contentDescription = null,
                                        tint = colors.inkTertiary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                BookdockPopupMenu(
                                    expanded = systemEngineMenuOpen,
                                    onDismissRequest = { systemEngineMenuOpen = false },
                                ) {
                                    EngineMenuItem(
                                        stringResource(R.string.speech_system_engine_default),
                                        preferences.systemEnginePackage.isNullOrBlank(),
                                    ) {
                                        systemEngineMenuOpen = false
                                        onPreferencesChange(preferences.copy(systemEnginePackage = null, voiceId = null))
                                    }
                                    systemEngines.forEach { engineInfo ->
                                        EngineMenuItem(
                                            engineInfo.label,
                                            preferences.systemEnginePackage == engineInfo.packageName,
                                        ) {
                                            systemEngineMenuOpen = false
                                            onPreferencesChange(
                                                preferences.copy(
                                                    systemEnginePackage = engineInfo.packageName,
                                                    voiceId = null,
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Voice row
                    if (!(preferences.engine in setOf(SpeechEngineType.SERVICE, SpeechEngineType.DEVICE_SERVICE) && sourceUnavailable)) {
                        BookdockInsetDivider(startIndent = 14.dp)
                        if (preferences.engine in setOf(SpeechEngineType.SERVICE, SpeechEngineType.DEVICE_SERVICE) && loadingVoices && effectiveServiceVoices.isEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(stringResource(R.string.speech_voice), fontSize = 15.sp, color = colors.ink)
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            }
                        } else {
                            val currentVoiceLabel = when (preferences.engine) {
                                SpeechEngineType.SYSTEM -> {
                                    val id = preferences.voiceId
                                    if (id.isNullOrBlank()) {
                                        stringResource(R.string.speech_system_default)
                                    } else {
                                        systemVoices.firstOrNull { it.name == id }?.let { "${it.name} (${it.locale.toLanguageTag()})" }
                                            ?: stringResource(R.string.speech_voice_unavailable)
                                    }
                                }
                                SpeechEngineType.EDGE -> {
                                    val id = preferences.voiceId
                                    if (id.isNullOrBlank()) {
                                        stringResource(R.string.speech_default_voice)
                                    } else {
                                        TtsProviderPreset.edgeVoices.firstOrNull { it.id == id }?.name ?: id
                                    }
                                }
                                SpeechEngineType.SERVICE, SpeechEngineType.DEVICE_SERVICE -> {
                                    val id = preferences.voiceId
                                    if (id.isNullOrBlank()) {
                                        stringResource(R.string.speech_service_default)
                                    } else {
                                        effectiveServiceVoices.firstOrNull { it.id == id }?.let {
                                            if (it.lang.isBlank()) it.name else "${it.name} (${it.lang})"
                                        } ?: id
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(role = Role.Button) { voiceMenuOpen = true }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(stringResource(R.string.speech_voice), fontSize = 15.sp, color = colors.ink)
                                Box {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = currentVoiceLabel,
                                            fontSize = 14.sp,
                                            color = colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Icon(
                                            imageVector = Icons.Outlined.UnfoldMore,
                                            contentDescription = null,
                                            tint = colors.inkTertiary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    BookdockPopupMenu(expanded = voiceMenuOpen, onDismissRequest = { voiceMenuOpen = false }) {
                                        when (preferences.engine) {
                                            SpeechEngineType.SYSTEM -> {
                                                EngineMenuItem(stringResource(R.string.speech_system_default), preferences.voiceId.isNullOrBlank()) {
                                                    voiceMenuOpen = false; onPreferencesChange(preferences.copy(voiceId = null))
                                                }
                                                systemVoices.forEach { voice ->
                                                    val notInstalled = voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true
                                                    val tag = when {
                                                        notInstalled -> " · ${stringResource(R.string.speech_voice_tag_not_installed)}"
                                                        voice.isNetworkConnectionRequired -> " · ${stringResource(R.string.speech_voice_tag_network)}"
                                                        else -> ""
                                                    }
                                                    val label = "${voice.name} (${voice.locale.toLanguageTag()})$tag"
                                                    EngineMenuItem(label, preferences.voiceId == voice.name) {
                                                        voiceMenuOpen = false; onPreferencesChange(preferences.copy(voiceId = voice.name))
                                                    }
                                                }
                                            }
                                            SpeechEngineType.EDGE -> {
                                                EngineMenuItem(stringResource(R.string.speech_default_voice), preferences.voiceId.isNullOrBlank()) {
                                                    voiceMenuOpen = false; onPreferencesChange(preferences.copy(voiceId = null))
                                                }
                                                TtsProviderPreset.edgeVoices.forEach { voice ->
                                                    EngineMenuItem(voice.name, preferences.voiceId == voice.id) {
                                                        voiceMenuOpen = false; onPreferencesChange(preferences.copy(voiceId = voice.id))
                                                    }
                                                }
                                            }
                                            SpeechEngineType.SERVICE, SpeechEngineType.DEVICE_SERVICE -> {
                                                EngineMenuItem(stringResource(R.string.speech_service_default), preferences.voiceId.isNullOrBlank()) {
                                                    voiceMenuOpen = false; onPreferencesChange(preferences.copy(voiceId = null))
                                                }
                                                effectiveServiceVoices.forEach { voice ->
                                                    val label = if (voice.lang.isBlank()) voice.name else "${voice.name} (${voice.lang})"
                                                    EngineMenuItem(label, preferences.voiceId == voice.id) {
                                                        voiceMenuOpen = false; onPreferencesChange(preferences.copy(voiceId = voice.id))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (voiceListFailed) {
                                BookdockInsetDivider(startIndent = 14.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(role = Role.Button) { voiceReload++ }
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                ) {
                                    Text(stringResource(R.string.speech_reload_voices), fontSize = 14.5.sp, color = colors.ink)
                                }
                            }
                        }
                    }

                    // Rate row reusing shared ReaderStepperSliderRow
                    BookdockInsetDivider(startIndent = 14.dp)
                    val roundedRate = ((preferences.rate.coerceIn(0.5, 2.0)) * 10.0).toInt() / 10.0
                    ReaderStepperSliderRow(
                        title = stringResource(R.string.speech_rate),
                        valueLabel = String.format(Locale.US, "%.1f×", roundedRate),
                        value = roundedRate.toFloat(),
                        valueRange = 0.5f..2.0f,
                        onValueChange = { next ->
                            val snapped = ((next.coerceIn(0.5f, 2.0f) * 10f).toInt()) / 10.0
                            if (snapped != preferences.rate) onPreferencesChange(preferences.copy(rate = snapped))
                        },
                        onDecrement = {
                            val next = ((preferences.rate - 0.1).coerceIn(0.5, 2.0) * 10.0).toInt() / 10.0
                            onPreferencesChange(preferences.copy(rate = next))
                        },
                        onIncrement = {
                            val next = ((preferences.rate + 0.1).coerceIn(0.5, 2.0) * 10.0).toInt() / 10.0
                            onPreferencesChange(preferences.copy(rate = next))
                        },
                        decrementEnabled = roundedRate > 0.5,
                        incrementEnabled = roundedRate < 2.0,
                        decrementContentDescription = stringResource(R.string.speech_rate_slower),
                        incrementContentDescription = stringResource(R.string.speech_rate_faster),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                    BookdockInsetDivider(startIndent = 14.dp)
                    ReaderSleepTimerRow(
                        sleepTimer = sleepTimer,
                        onSelectMinutes = onSelectSleepMinutes,
                        onSelectChapters = onSelectSleepChapters,
                        onCancel = onCancelSleepTimer,
                    )
                }

                if (preferences.engine == SpeechEngineType.SYSTEM) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!voiceSwitchWarning.isNullOrBlank()) {
                            Text(
                                text = voiceSwitchWarning,
                                fontSize = 12.5.sp,
                                color = colors.inkSecondary,
                            )
                        }
                        Text(
                            text = stringResource(R.string.speech_open_system_settings),
                            fontSize = 13.sp,
                            color = colors.inkTertiary,
                            modifier = Modifier.clickable(role = Role.Button) {
                                runCatching {
                                    context.startActivity(
                                        Intent("com.android.settings.TTS_SETTINGS")
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                        )
                    }
                }

                if (isActive) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SpeechQuickActionButton(
                                label = stringResource(R.string.speech_prev_chapter),
                                icon = Icons.Rounded.SkipPrevious,
                                onClick = onPrevChapter,
                                modifier = Modifier.weight(1f),
                            )
                            SpeechQuickActionButton(
                                label = stringResource(R.string.speech_next_chapter),
                                icon = Icons.Rounded.SkipNext,
                                onClick = onNextChapter,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SpeechQuickActionButton(
                                label = stringResource(R.string.speech_recenter),
                                icon = Icons.Outlined.MyLocation,
                                onClick = onRecenter,
                                modifier = Modifier.weight(1f),
                            )
                            SpeechQuickActionButton(
                                label = stringResource(R.string.speech_read_from_here),
                                icon = Icons.Rounded.PlayArrow,
                                onClick = onReadFromHere,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                if (statusFooterText != null) {
                    Text(
                        text = statusFooterText,
                        fontSize = 12.5.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                if (hasRecoveryActions) {
                    BookdockGroupedCard {
                        if (serviceListFailed) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) {
                                        scope.launch { loadServerServices(force = true) }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                            ) {
                                Text(stringResource(R.string.speech_reload_services), fontSize = 15.sp, color = colors.ink)
                            }
                            if (!isActive && preferences.engine != SpeechEngineType.SYSTEM && (state == ReaderSpeechState.FAILED || sourceUnavailable)) {
                                BookdockInsetDivider(startIndent = 14.dp)
                            }
                        }
                        if (!isActive && preferences.engine != SpeechEngineType.SYSTEM && (state == ReaderSpeechState.FAILED || sourceUnavailable)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) {
                                        selectEngine("system")
                                        onStart()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                            ) {
                                Text(stringResource(R.string.speech_continue_with_system), fontSize = 15.sp, color = colors.ink)
                            }
                        }
                    }
                }
            }

            ReaderTransportBar(
                primaryTitle = primaryTitle,
                primaryIcon = primaryIcon,
                onPrimaryClick = {
                    when (state) {
                        ReaderSpeechState.PLAYING -> onPause()
                        ReaderSpeechState.PAUSED -> {
                            onResume()
                            onDismiss()
                        }
                        ReaderSpeechState.IDLE, ReaderSpeechState.FAILED -> onStart()
                        ReaderSpeechState.PREPARING -> Unit
                    }
                },
                primaryEnabled = state != ReaderSpeechState.PREPARING && !(sourceUnavailable && !isActive),
                primaryLoading = showPreparing,
                showStop = isActive,
                stopContentDescription = stringResource(R.string.speech_stop),
                onStopClick = onStop,
            )
        }
    }
}

@Composable
private fun SpeechQuickActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(BookdockShapeTokens.control)
            .background(colors.ink.copy(alpha = if (colors.isDark) 0.10f else 0.06f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.ink,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EngineMenuItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    BookdockMenuItem(
        text = label,
        selected = selected,
        onClick = onClick,
    )
}
