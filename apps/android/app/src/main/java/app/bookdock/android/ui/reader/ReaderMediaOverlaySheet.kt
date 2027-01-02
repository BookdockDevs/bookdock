package app.bookdock.android.ui.reader

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.model.MediaOverlayPlaybackState
import app.bookdock.android.model.MediaOverlayPlaybackStatus
import app.bookdock.android.model.ReaderSpeechState
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.SleepTimerMode
import app.bookdock.android.model.SleepTimerState
import app.bookdock.android.reader.PublicationSource
import app.bookdock.android.reader.PublicationWebView
import app.bookdock.android.reader.ReaderMediaOverlayController
import app.bookdock.android.reader.ReaderSleepTimer
import app.bookdock.android.reader.ReaderSpeechController
import app.bookdock.android.reader.formatMediaClock
import app.bookdock.android.reader.formatSleepCountdown
import app.bookdock.android.ui.components.BookdockGlassSurface
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSlider
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.BookdockWheelColumn
import app.bookdock.android.ui.components.BookdockWheelPickerContainer
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.Locale
import kotlinx.coroutines.delay

internal data class ReaderAudioPlaybackBundle(
    val sleepTimer: ReaderSleepTimer,
    val sleepTimerState: SleepTimerState,
    val mediaOverlayController: ReaderMediaOverlayController,
    val mediaOverlayPlaybackState: MediaOverlayPlaybackState,
    val speechSession: ReaderSpeechSession?,
    val speechState: ReaderSpeechState,
)

/**
 * Bundles reader audio playback controllers (shared sleep timer, Media Overlay player,
 * and TTS session) out of `ReaderScreen` to keep `ReaderScreen` bytecode well under JVM limits.
 */
@Composable
internal fun rememberReaderAudioPlayback(
    mountKey: Any,
    connectedAccount: ServerAccount?,
    speechHost: ReaderSpeechHost?,
    ready: Boolean,
    source: PublicationSource?,
    title: String,
    author: String?,
    artwork: Bitmap?,
    bridgeProvider: () -> PublicationWebView?,
    chapterProvider: () -> String?,
    anchorKeyProvider: () -> String?,
    serverProvider: () -> BookDockServer?,
    remoteStore: RemoteReadingStore? = null,
    onStopAutoReading: () -> Unit,
    onHideChrome: () -> Unit,
    onErrorToast: (String) -> Unit,
): ReaderAudioPlaybackBundle {
    val context = LocalContext.current
    val playbackScope = rememberCoroutineScope()
    val latestReady by rememberUpdatedState(ready)
    val latestSource by rememberUpdatedState(source)
    val latestTitle by rememberUpdatedState(title)
    val latestAuthor by rememberUpdatedState(author)
    val latestOnErrorToast by rememberUpdatedState(onErrorToast)

    var speechControllerRef by remember(mountKey) { mutableStateOf<ReaderSpeechController?>(null) }
    var mediaOverlayControllerRef by remember(mountKey) { mutableStateOf<ReaderMediaOverlayController?>(null) }

    val sleepTimer = remember(mountKey) {
        ReaderSleepTimer(
            scope = playbackScope,
            onExpired = {
                speechControllerRef?.pause()
                mediaOverlayControllerRef?.pause()
            },
        )
    }
    DisposableEffect(sleepTimer) {
        onDispose { sleepTimer.cancel() }
    }
    val sleepTimerState by sleepTimer.state.collectAsState()
    val sleepRemainingTemplate = stringResource(R.string.speech_sleep_remaining, "__TIME__")
    val sleepEndOfChapterLabel = stringResource(R.string.speech_sleep_end_of_chapter)
    val sleepChaptersTemplate = stringResource(R.string.speech_sleep_chapters, 2).replace("2", "__COUNT__")
    val latestSleepLabelProvider by rememberUpdatedState<() -> String?> {
        val st = sleepTimer.state.value
        when (st.mode) {
            SleepTimerMode.MINUTES ->
                if (st.remainingSeconds > 0) {
                    sleepRemainingTemplate.replace("__TIME__", formatSleepCountdown(st.remainingSeconds))
                } else null
            SleepTimerMode.END_OF_CHAPTER ->
                if (st.remainingChapters > 1) {
                    sleepChaptersTemplate.replace("__COUNT__", st.remainingChapters.toString())
                } else sleepEndOfChapterLabel
            SleepTimerMode.OFF -> null
        }
    }

    val mediaOverlayController = remember(mountKey, connectedAccount) {
        ReaderMediaOverlayController(
            context = context,
            sourceProvider = { latestSource },
            serverProvider = serverProvider,
            remoteStore = remoteStore,
            bridgeProvider = { if (latestReady) bridgeProvider() else null },
            bookTitleProvider = { latestTitle },
            bookAuthorProvider = { latestAuthor },
            sleepTimerLabelProvider = { latestSleepLabelProvider() },
            onBeforePlay = {
                speechControllerRef?.stop(clearReader = true)
                onStopAutoReading()
            },
            onChapterBoundaryReached = { sleepTimer.onChapterBoundaryReached() },
        )
    }
    mediaOverlayControllerRef = mediaOverlayController
    DisposableEffect(mediaOverlayController) {
        onDispose { mediaOverlayController.dispose() }
    }
    LaunchedEffect(mediaOverlayController, artwork) {
        mediaOverlayController.updateArtwork(artwork)
    }
    val mediaOverlayPlaybackState by mediaOverlayController.state.collectAsState()
    LaunchedEffect(mediaOverlayPlaybackState.status, mediaOverlayPlaybackState.errorMessage) {
        if (mediaOverlayPlaybackState.status == MediaOverlayPlaybackStatus.FAILED) {
            mediaOverlayPlaybackState.errorMessage?.let { latestOnErrorToast(it) }
        }
    }

    val speechSession = rememberReaderSpeechSession(
        mountKey = mountKey,
        account = connectedAccount,
        host = speechHost,
        sleepTimer = sleepTimer,
        readyProvider = { latestReady },
        titleProvider = { latestTitle },
        authorProvider = { latestAuthor },
        sleepTimerLabelProvider = { latestSleepLabelProvider() },
        onBeforePlay = { mediaOverlayController.stop(clearHighlight = true) },
        onChapterBoundaryReached = { sleepTimer.onChapterBoundaryReached() },
        artwork = artwork,
        bridgeProvider = { if (latestReady) bridgeProvider() else null },
        chapterProvider = chapterProvider,
        anchorKeyProvider = anchorKeyProvider,
        serverProvider = serverProvider,
        onStopAutoReading = onStopAutoReading,
        onHideChrome = onHideChrome,
    )
    speechControllerRef = speechSession?.controller
    val idleSpeechFlow = remember { kotlinx.coroutines.flow.MutableStateFlow(ReaderSpeechState.IDLE) }
    val speechState by (speechSession?.controller?.state ?: idleSpeechFlow).collectAsState()

    LaunchedEffect(sleepTimerState.mode, sleepTimerState.remainingChapters) {
        speechSession?.controller?.refreshNotification()
        mediaOverlayController.refreshNotification()
    }

    return ReaderAudioPlaybackBundle(
        sleepTimer = sleepTimer,
        sleepTimerState = sleepTimerState,
        mediaOverlayController = mediaOverlayController,
        mediaOverlayPlaybackState = mediaOverlayPlaybackState,
        speechSession = speechSession,
        speechState = speechState,
    )
}

/**
 * Delays showing a loading spinner so fast local/system operations never flash a spinner.
 */
@Composable
internal fun rememberDelayedLoading(loading: Boolean, delayMs: Long = 250L): Boolean {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) {
            delay(delayMs)
            visible = true
        } else {
            visible = false
        }
    }
    return visible
}

@Composable
internal fun sleepTimerSummaryText(sleepTimer: SleepTimerState): String = when {
    sleepTimer.mode == SleepTimerMode.MINUTES && sleepTimer.remainingSeconds > 0 ->
        stringResource(R.string.speech_sleep_remaining, formatSleepCountdown(sleepTimer.remainingSeconds))
    sleepTimer.mode == SleepTimerMode.END_OF_CHAPTER && sleepTimer.remainingChapters > 1 ->
        stringResource(R.string.speech_sleep_chapters, sleepTimer.remainingChapters)
    sleepTimer.mode == SleepTimerMode.END_OF_CHAPTER && sleepTimer.remainingChapters == 1 ->
        stringResource(R.string.speech_sleep_end_of_chapter)
    else -> stringResource(R.string.speech_sleep_off)
}

@Composable
internal fun sleepTimerShortBadge(sleepTimer: SleepTimerState): String? = when {
    sleepTimer.mode == SleepTimerMode.MINUTES && sleepTimer.remainingSeconds > 0 ->
        formatSleepCountdown(sleepTimer.remainingSeconds)
    sleepTimer.mode == SleepTimerMode.END_OF_CHAPTER && sleepTimer.remainingChapters > 1 ->
        stringResource(R.string.speech_sleep_chapters, sleepTimer.remainingChapters)
    sleepTimer.mode == SleepTimerMode.END_OF_CHAPTER && sleepTimer.remainingChapters == 1 ->
        stringResource(R.string.speech_sleep_end_of_chapter)
    else -> null
}

/**
 * Floating 36dp Media Overlay activity capsule reusing [ReaderActivityCapsule].
 */
@Composable
fun ReaderMediaOverlayPill(
    state: MediaOverlayPlaybackState,
    sleepTimer: SleepTimerState,
    onTogglePause: () -> Unit,
    onOpenSettings: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showLoading = rememberDelayedLoading(state.status == MediaOverlayPlaybackStatus.LOADING)
    val label = when {
        state.status == MediaOverlayPlaybackStatus.LOADING && showLoading ->
            stringResource(R.string.reader_media_overlay_loading)
        state.status == MediaOverlayPlaybackStatus.LOADING ->
            formatMediaClock(state.currentTimeSec)
        state.status == MediaOverlayPlaybackStatus.FAILED -> stringResource(R.string.reader_media_play_failed)
        sleepTimer.mode == SleepTimerMode.MINUTES && sleepTimer.remainingSeconds > 0 ->
            formatSleepCountdown(sleepTimer.remainingSeconds)
        state.durationSec > 0.0 -> formatMediaClock(state.currentTimeSec)
        state.status == MediaOverlayPlaybackStatus.PLAYING -> stringResource(R.string.reader_media_overlay_label)
        else -> stringResource(R.string.speech_paused)
    }
    val icon = when (state.status) {
        MediaOverlayPlaybackStatus.PLAYING, MediaOverlayPlaybackStatus.LOADING -> Icons.Rounded.Pause
        MediaOverlayPlaybackStatus.FAILED -> Icons.Outlined.ErrorOutline
        else -> Icons.Rounded.PlayArrow
    }
    ReaderActivityCapsule(
        primaryIcon = icon,
        primaryLabel = label,
        primaryContentDescription = label,
        onPrimaryClick = onTogglePause,
        enabled = state.status != MediaOverlayPlaybackStatus.LOADING,
        stopEnabled = true,
        secondaryIcon = Icons.Outlined.Tune,
        secondaryContentDescription = stringResource(R.string.reader_media_overlay_settings),
        onSecondaryClick = onOpenSettings,
        stopContentDescription = stringResource(R.string.reader_media_overlay_stop),
        onStopClick = onStop,
        modifier = modifier,
    )
}

/**
 * Low-interference collapsed playback capsule shown while reading chrome is hidden
 * and TTS or Media Overlay is actively playing/paused.
 */
@Composable
fun ReaderPlaybackCollapsedCapsule(
    isPlaying: Boolean,
    isLoading: Boolean,
    isMediaOverlay: Boolean,
    sleepTimer: SleepTimerState,
    onTogglePause: () -> Unit,
    onOpenSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val showSpinner = rememberDelayedLoading(isLoading)
    val toggleLabel = stringResource(if (isPlaying) R.string.speech_pause else R.string.speech_resume)
    val expandLabel = stringResource(R.string.reader_playback_expand)
    val timerText = sleepTimerShortBadge(sleepTimer)

    BookdockGlassSurface(
        shape = CircleShape,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .height(36.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(width = 32.dp, height = 36.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !isLoading, role = Role.Button, onClick = onTogglePause)
                    .semantics { contentDescription = toggleLabel },
                contentAlignment = Alignment.Center,
            ) {
                if (showSpinner) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = colors.ink,
                        strokeWidth = 1.8.dp,
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onOpenSheet)
                    .padding(start = 2.dp, end = 8.dp)
                    .semantics { contentDescription = expandLabel },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (isMediaOverlay) Icons.Outlined.Headphones else Icons.Outlined.GraphicEq,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(15.dp),
                )
                if (timerText != null) {
                    Text(
                        text = timerText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        color = colors.inkSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * Clean left-aligned sleep timer entry row inside a [BookdockGroupedCard]
 * that opens [ReaderSleepTimerSheet].
 */
@Composable
fun ReaderSleepTimerRow(
    sleepTimer: SleepTimerState,
    onSelectMinutes: (Int) -> Unit,
    onSelectChapters: (Int) -> Unit,
    onCancel: () -> Unit,
) {
    val colors = BookdockTheme.colors
    var sheetOpen by remember { mutableStateOf(false) }
    val valueLabel = sleepTimerSummaryText(sleepTimer)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { sheetOpen = true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(stringResource(R.string.speech_sleep_timer), fontSize = 15.sp, color = colors.ink)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = valueLabel,
                fontSize = 14.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                color = if (sleepTimer.isActive) colors.ink else colors.inkSecondary,
                maxLines = 1,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }

    if (sheetOpen) {
        ReaderSleepTimerSheet(
            sleepTimer = sleepTimer,
            onSelectMinutes = { minutes ->
                onSelectMinutes(minutes)
                sheetOpen = false
            },
            onSelectChapters = { chapters ->
                onSelectChapters(chapters)
                sheetOpen = false
            },
            onCancel = onCancel,
            onDismiss = { sheetOpen = false },
        )
    }
}

/**
 * Dedicated sleep timer sheet with chapter presets, quick minute chips,
 * and a reusable [BookdockWheelPickerContainer] custom duration view.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderSleepTimerSheet(
    sleepTimer: SleepTimerState,
    onSelectMinutes: (Int) -> Unit,
    onSelectChapters: (Int) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    var showingCustom by remember { mutableStateOf(false) }
    val initialTotalMin = if (sleepTimer.mode == SleepTimerMode.MINUTES && sleepTimer.totalMinutes > 0) {
        sleepTimer.totalMinutes
    } else {
        30
    }
    var customHours by remember { mutableIntStateOf((initialTotalMin / 60).coerceIn(0, 12)) }
    var customMinutes by remember { mutableIntStateOf((initialTotalMin % 60).coerceIn(0, 59)) }

    BookdockSheet(
        onDismissRequest = onDismiss,
    ) {
        if (showingCustom) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.speech_sleep_custom_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                BookdockGroupedCard {
                    val hours = remember { (0..12).toList() }
                    val minutes = remember { (0..59).toList() }
                    val hourUnit = stringResource(R.string.speech_sleep_hours_unit)
                    val minuteUnit = stringResource(R.string.speech_sleep_minutes_unit)
                    BookdockWheelPickerContainer(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        BookdockWheelColumn(
                            items = hours,
                            selectedIndex = customHours,
                            onSelectedIndexChange = { customHours = it },
                            itemLabel = { "$it" },
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = hourUnit,
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                        BookdockWheelColumn(
                            items = minutes,
                            selectedIndex = customMinutes,
                            onSelectedIndexChange = { customMinutes = it },
                            itemLabel = { "%02d".format(it) },
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = minuteUnit,
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
                val totalSelected = customHours * 60 + customMinutes
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(CircleShape)
                            .background(colors.ink.copy(alpha = if (colors.isDark) 0.10f else 0.06f))
                            .clickable(role = Role.Button) { showingCustom = false },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.action_cancel),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(CircleShape)
                            .background(if (totalSelected > 0) colors.ink else colors.hairline)
                            .clickable(enabled = totalSelected > 0, role = Role.Button) {
                                onSelectMinutes(totalSelected)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.action_done),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.canvas,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.speech_sleep_timer),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                        )
                        if (sleepTimer.isActive) {
                            Text(
                                text = sleepTimerSummaryText(sleepTimer),
                                fontSize = 12.5.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                color = colors.inkSecondary,
                            )
                        }
                    }
                    BookdockSwitch(
                        checked = sleepTimer.isActive,
                        onCheckedChange = { checked ->
                            if (checked) onSelectMinutes(30) else onCancel()
                        },
                    )
                }

                BookdockGroupedCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Chapter presets
                        Text(
                            text = stringResource(R.string.speech_sleep_by_chapters),
                            fontSize = 13.sp,
                            color = colors.inkSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(1, 2, 3).forEach { count ->
                                val selected = sleepTimer.mode == SleepTimerMode.END_OF_CHAPTER &&
                                    sleepTimer.totalChapters == count
                                val label = if (count == 1) {
                                    stringResource(R.string.speech_sleep_end_of_chapter)
                                } else {
                                    stringResource(R.string.speech_sleep_chapters, count)
                                }
                                SleepPresetChip(
                                    label = label,
                                    selected = selected,
                                    onClick = { onSelectChapters(count) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        // Minute presets
                        Text(
                            text = stringResource(R.string.speech_sleep_by_time),
                            fontSize = 13.sp,
                            color = colors.inkSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(10, 15, 30, 60, 90).forEach { minutes ->
                                val selected = sleepTimer.mode == SleepTimerMode.MINUTES &&
                                    sleepTimer.totalMinutes == minutes
                                SleepPresetChip(
                                    label = "$minutes",
                                    selected = selected,
                                    onClick = { onSelectMinutes(minutes) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    BookdockInsetDivider(startIndent = 14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { showingCustom = true }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.speech_sleep_custom),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun SleepPresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(CircleShape)
            .background(
                if (selected) colors.ink else colors.ink.copy(alpha = if (colors.isDark) 0.10f else 0.06f),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.canvas else colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Half-sheet control panel for EPUB Media Overlay audio playback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderMediaOverlaySheet(
    state: MediaOverlayPlaybackState,
    sleepTimer: SleepTimerState,
    onTogglePlay: () -> Unit,
    onSeek: (Double) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRateChange: (Double) -> Unit,
    onStop: () -> Unit,
    onSelectSleepMinutes: (Int) -> Unit,
    onSelectSleepChapters: (Int) -> Unit,
    onCancelSleepTimer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val duration = state.durationSec.coerceAtLeast(0.0)
    val showLoading = rememberDelayedLoading(state.status == MediaOverlayPlaybackStatus.LOADING)
    var isSeeking by remember { mutableStateOf(false) }
    var draftPosition by remember { mutableFloatStateOf(state.currentTimeSec.toFloat()) }
    val displayPos = if (isSeeking) draftPosition.toDouble() else state.currentTimeSec

    BookdockSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = state.label.ifBlank { stringResource(R.string.reader_media_overlay_sheet_title) },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.action_done),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(start = 12.dp),
                )
            }

            // Scrubber + transport controls card
            BookdockGroupedCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val progressDesc = stringResource(R.string.reader_media_overlay_progress)
                    BookdockSlider(
                        value = if (duration > 0.0) displayPos.toFloat().coerceIn(0f, duration.toFloat()) else 0f,
                        onValueChange = { value ->
                            isSeeking = true
                            draftPosition = value
                        },
                        onValueChangeFinished = {
                            isSeeking = false
                            onSeek(draftPosition.toDouble())
                        },
                        valueRange = 0f..(if (duration > 0.0) duration.toFloat() else 1f),
                        enabled = duration > 0.0 && state.status != MediaOverlayPlaybackStatus.LOADING,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = progressDesc },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = formatMediaClock(displayPos),
                            fontSize = 12.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            color = colors.inkSecondary,
                        )
                        Text(
                            text = formatMediaClock(duration),
                            fontSize = 12.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            color = colors.inkSecondary,
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val prevLabel = stringResource(R.string.reader_media_overlay_prev)
                        val nextLabel = stringResource(R.string.reader_media_overlay_next)
                        val stopLabel = stringResource(R.string.reader_media_overlay_stop)
                        val isPlaying = state.status == MediaOverlayPlaybackStatus.PLAYING
                        val playPauseLabel = stringResource(
                            if (isPlaying) R.string.reader_media_overlay_pause else R.string.reader_media_overlay_play,
                        )

                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(BookdockShapeTokens.control)
                                .background(colors.ink.copy(alpha = if (colors.isDark) 0.10f else 0.06f))
                                .clickable(role = Role.Button, onClick = onPrevious)
                                .semantics { contentDescription = prevLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(22.dp),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(BookdockShapeTokens.control)
                                .background(colors.ink)
                                .clickable(
                                    enabled = state.status != MediaOverlayPlaybackStatus.LOADING,
                                    role = Role.Button,
                                    onClick = onTogglePlay,
                                )
                                .semantics { contentDescription = playPauseLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (showLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = colors.canvas,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        tint = colors.canvas,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = playPauseLabel,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.canvas,
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(BookdockShapeTokens.control)
                                .background(colors.ink.copy(alpha = if (colors.isDark) 0.10f else 0.06f))
                                .clickable(role = Role.Button, onClick = onNext)
                                .semantics { contentDescription = nextLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(22.dp),
                            )
                        }

                        if (state.isActive) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(BookdockShapeTokens.control)
                                    .background(colors.ink.copy(alpha = if (colors.isDark) 0.10f else 0.06f))
                                    .clickable(role = Role.Button) {
                                        onStop()
                                        onDismiss()
                                    }
                                    .semantics { contentDescription = stopLabel },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Stop,
                                    contentDescription = null,
                                    tint = colors.ink,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Speed & Sleep Timer card
            BookdockGroupedCard {
                val roundedRate = ((state.rate.coerceIn(0.5, 2.0)) * 10.0).toInt() / 10.0
                ReaderStepperSliderRow(
                    title = stringResource(R.string.reader_media_overlay_speed),
                    valueLabel = String.format(Locale.US, "%.1f×", roundedRate),
                    value = roundedRate.toFloat(),
                    valueRange = 0.5f..2.0f,
                    onValueChange = { next ->
                        val snapped = ((next.coerceIn(0.5f, 2.0f) * 10f).toInt()) / 10.0
                        if (snapped != state.rate) onRateChange(snapped)
                    },
                    onDecrement = {
                        val next = ((state.rate - 0.1).coerceIn(0.5, 2.0) * 10.0).toInt() / 10.0
                        onRateChange(next)
                    },
                    onIncrement = {
                        val next = ((state.rate + 0.1).coerceIn(0.5, 2.0) * 10.0).toInt() / 10.0
                        onRateChange(next)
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

            if (!state.errorMessage.isNullOrBlank()) {
                Text(
                    text = state.errorMessage,
                    fontSize = 13.sp,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
