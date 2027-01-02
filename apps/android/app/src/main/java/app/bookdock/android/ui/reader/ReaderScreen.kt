package app.bookdock.android.ui.reader

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.bookdock.android.R
import app.bookdock.android.data.AnnotationCommands
import app.bookdock.android.data.ReadingOrderSync
import app.bookdock.android.data.device.DeviceVaultDatabase
import app.bookdock.android.data.device.ReaderReplacementRule
import app.bookdock.android.data.device.ReadingReplacementStore
import app.bookdock.android.data.device.ReadingRuleValidationException
import app.bookdock.android.data.device.ReadingRulesStore
import app.bookdock.android.data.device.RuleResource
import app.bookdock.android.data.server.fetchReaderAiStatus
import app.bookdock.android.data.server.fetchTranslationPreferences
import app.bookdock.android.ui.settings.ReplacementRuleDraft
import app.bookdock.android.ui.settings.ReplacementRuleEditorSheet
import app.bookdock.android.ui.settings.ReplacementRuleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import org.json.JSONArray
import app.bookdock.android.data.server.*
import app.bookdock.android.data.server.PublicationEntryBytes
import app.bookdock.android.data.server.ReaderIdea
import app.bookdock.android.data.server.ReaderAnnotationSnapshot
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.model.CoverLoad
import app.bookdock.android.model.CoverTier
import app.bookdock.android.model.BookNoteSort
import app.bookdock.android.model.BookmarkState
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.model.ReaderHighlightColor
import app.bookdock.android.model.ReaderHighlightMemory
import app.bookdock.android.model.ReaderHighlightStyle
import app.bookdock.android.model.ReaderIdeaSharing
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReaderOverrideGroup
import app.bookdock.android.model.ReaderRect
import app.bookdock.android.model.ReaderSearchMatch
import app.bookdock.android.model.ReaderSelectionEvent
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ReviewDraft
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.ResolvedReaderThemeState
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.reader.AutoReadingMode
import app.bookdock.android.reader.AutoReadingPreferences
import app.bookdock.android.reader.AutoReadingState
import app.bookdock.android.reader.AutoReadingStatus
import app.bookdock.android.reader.ManualReadingTimerState
import app.bookdock.android.reader.ManualTimerAnchor
import app.bookdock.android.reader.ManualTimerDraft
import app.bookdock.android.reader.MediaOverlayState
import app.bookdock.android.reader.ReadingTimerNotification
import app.bookdock.android.reader.PageCurlHostController
import app.bookdock.android.reader.PageDirection
import app.bookdock.android.reader.PublicationWebView
import app.bookdock.android.reader.ResidentReaderSlot
import app.bookdock.android.reader.ReaderAnnotationHit
import app.bookdock.android.reader.ReaderBridgeEvent
import app.bookdock.android.reader.ReaderEndOfBookContext
import app.bookdock.android.reader.ReaderEndOfBookSnapshot
import app.bookdock.android.reader.ReaderEndOfBookState
import app.bookdock.android.reader.ReaderEndOfBookStrings
import app.bookdock.android.reader.ReaderIdeaHitEvent
import app.bookdock.android.reader.TapZone
import app.bookdock.android.ui.interactions.BookReviewEditorSheet
import app.bookdock.android.ui.interactions.ReviewEditorMode
import app.bookdock.android.ui.ActiveReaderSession
import app.bookdock.android.ui.archive.ArchiveTimeFormMode
import app.bookdock.android.ui.archive.ArchiveTimeFormSheet
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGlassSurface
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.components.BookdockSecondaryButton
import app.bookdock.android.ui.components.BookdockToastBanner
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.ZoneId
import java.util.UUID

private data class NoteDraft(
    val selection: ReaderSelectionEvent?,
    val existing: ReaderMark?,
    val initialText: String,
    val popoverRect: ReaderRect? = null,
    val overlappingHighlights: List<ReaderAnnotationHit> = emptyList(),
)

data class ReaderLookupHost(
    val dictionary: ReaderDictionaryHost,
    val translation: ReaderTranslationHost,
)

data class ReaderAiHost(
    val aiStore: app.bookdock.android.data.device.ReaderAiStore,
    val serverProvider: () -> app.bookdock.android.data.server.BookDockServer?,
)

data class ReaderDictionaryHost(
    val storeFactory: () -> app.bookdock.android.data.device.DictionaryStore,
    val gatewayProvider: () -> app.bookdock.android.data.device.DictionaryServerGateway?,
    val exportRoot: java.io.File,
)

@Composable
fun ReaderScreen(
    shareAuthor: String,
    loadShareAvatar: suspend () -> ByteArray?,
    session: ActiveReaderSession,
    appearance: ReaderAppearanceConfig,
    themeSource: ReaderThemeSource,
    themeGeneration: Long,
    deviceVault: DeviceVaultDatabase,
    remoteStore: RemoteReadingStore,
    serverForSession: (ServerAccount) -> BookDockServer?,
    onScheduleAnnotationFlush: (ServerAccount) -> Unit,
    loadCover: CoverLoad,
    onUpdateAppearance: (Long, ReaderAppearanceConfig, ReaderAppearanceConfig) -> Unit,
    onApplyThemePatch: (Long, Boolean, JSONObject) -> Unit,
    onSelectPreset: (Long, String?) -> Unit,
    onCreatePreset: (Long, String, JSONObject) -> Unit,
    onDeletePreset: (Long, String) -> Unit,
    onSetBookOverride: (Long, ReaderOverrideGroup?, Boolean) -> Unit,
    loadThemeResource: suspend (String, String, Boolean) -> PublicationEntryBytes?,
    fontController: ReaderFontController? = null,
    themeController: ReaderThemeController? = null,
    onSetTrialImages: (Map<String, PublicationEntryBytes>) -> Unit = {},
    onRelocate: (Long, String, Double?, String, String, String) -> Unit,
    onReady: (Long) -> Unit = {},
    onRenderProcessGone: (Long) -> Unit,
    onConsumeRemoteSync: (Long, Long?) -> Unit,
    loadSearchHistory: (String) -> List<String>,
    saveSearchHistory: (String, List<String>) -> Unit,
    loadHighlightMemory: () -> ReaderHighlightMemory,
    saveHighlightMemory: (ReaderHighlightMemory) -> Unit,
    loadNoteSort: () -> BookNoteSort,
    saveNoteSort: (BookNoteSort) -> Unit,
    loadAutoReadingPreferences: () -> AutoReadingPreferences = { AutoReadingPreferences() },
    saveAutoReadingPreferences: (AutoReadingPreferences) -> Unit = {},
    speechHost: ReaderSpeechHost? = null,
    rulesStore: ReadingRulesStore? = null,
    orderSync: ReadingOrderSync? = null,
    connectedAccount: ServerAccount? = null,
    isOwner: Boolean = false,
    lookupHost: ReaderLookupHost? = null,
    aiHost: ReaderAiHost? = null,
    onReloadReplacements: suspend (Long, String?, Double?, List<ReaderReplacementRule>) -> Unit = { _, _, _, _ -> },
    onApplyPendingReplacements: (Long, String, String?, Double?) -> Unit = { _, _, _, _ -> },
    onDismissPendingReplacements: (Long) -> Unit = {},
    onRetryOpen: () -> Unit,
    onClose: () -> Unit,
    automaticTimerEnabled: Boolean = true,
    showTimerPill: Boolean = true,
    chromePrefs: app.bookdock.android.model.ReaderChromePreferences = app.bookdock.android.model.ReaderChromePreferences(showTimerPill = showTimerPill),
    selectionPrefs: app.bookdock.android.model.ReaderSelectionToolbarPreferences = app.bookdock.android.model.ReaderSelectionToolbarPreferences(),
    singleHandMode: Boolean = false,
    portraitLock: Boolean = false,
    onAutomaticTimerChange: (Boolean) -> Unit = {},
    onShowTimerPillChange: (Boolean) -> Unit = {},
    onChromePrefsChange: (app.bookdock.android.model.ReaderChromePreferences) -> Unit = {},
    onSelectionPrefsChange: (app.bookdock.android.model.ReaderSelectionToolbarPreferences) -> Unit = {},
    onSingleHandModeChange: (Boolean) -> Unit = {},
    onPortraitLockChange: (Boolean) -> Unit = {},
    onTimerBodyVisibilityChange: (Long, Boolean, Boolean) -> Unit = { _, _, _ -> },
    onActiveManualTimerChange: (String?) -> Unit = {},
    onRenewManualTimerClaim: (ReadingContent, Long, Boolean, () -> Unit) -> Unit = { _, _, _, _ -> },
    onReleaseManualTimerClaim: () -> Unit = {},
    onCommitManualReadingTime: suspend (ReadingContent, ReadingSession, ReadingSession) -> Result<Unit> = { _, _, _ -> Result.success(Unit) },
    readerDataDetail: app.bookdock.android.model.BookArchiveDetail? = null,
    readerDataLoading: Boolean = false,
    readerDataError: String? = null,
    readerDataSessionsLoadingMore: Boolean = false,
    readerDataCanMutate: Boolean = false,
    readerDataInitialReadStatus: String? = null,
    loadReadingPace: suspend () -> Double? = { null },
    onLoadReaderData: (force: Boolean) -> Unit = {},
    onLoadMoreReaderDataSessions: () -> Unit = {},
    onAddReaderDataTime: suspend (app.bookdock.android.model.ArchiveTimeInput, String) -> Result<Unit> = { _, _ -> Result.success(Unit) },
    onUpdateReaderDataSession: suspend (ReadingSession, app.bookdock.android.model.ArchiveTimeInput) -> Result<Unit> = { _, _ -> Result.success(Unit) },
    onLoadReaderChapters: (suspend () -> List<app.bookdock.android.model.ChapterProgressSource>)? = null,
    onDeleteReaderDataSession: suspend (String) -> Result<Unit> = { Result.success(Unit) },
    onUpdateReaderDataCompletion: suspend (app.bookdock.android.model.ReadingCompletion, Long) -> Result<Unit> = { _, _ -> Result.success(Unit) },
    onDeleteReaderDataCompletion: suspend (String) -> Result<Unit> = { Result.success(Unit) },
    onOpenAuthor: ((app.bookdock.android.model.InteractionAuthor) -> Unit)? = null,
    endOfBookHost: ReaderEndOfBookHost,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = BookdockTheme.colors
    val systemDark = isSystemInDarkTheme()
    val latestAppearance by rememberUpdatedState(appearance)
    val latestSingleHandMode by rememberUpdatedState(singleHandMode)
    val latestTimerBodyCallback by rememberUpdatedState(onTimerBodyVisibilityChange)
    val latestActiveManualTimer by rememberUpdatedState(onActiveManualTimerChange)
    val latestRenewManualClaim by rememberUpdatedState(onRenewManualTimerClaim)
    val latestReleaseManualClaim by rememberUpdatedState(onReleaseManualTimerClaim)
    var resolvedAppearance by remember(session.generation) { mutableStateOf(appearance) }
    var unavailableFontIds by remember(session.generation) { mutableStateOf<Set<String>>(emptySet()) }
    var resolvedThemeState by remember(session.generation) { mutableStateOf<ResolvedReaderThemeState?>(null) }
    var presetSnapshot by remember(session.generation) { mutableStateOf<JSONObject?>(null) }
    var activeTrial by remember(session.generation) { mutableStateOf<app.bookdock.android.model.ReaderTrial?>(null) }
    var trialThemeSource by remember(session.generation) { mutableStateOf<ReaderThemeSource?>(null) }
    var trialAccount by remember(session.generation) { mutableStateOf<ServerAccount?>(null) }
    var resumeTrial by remember(session.generation) { mutableStateOf<app.bookdock.android.model.ReaderTrial?>(null) }
    val effectiveThemeSource = trialThemeSource ?: themeSource
    val trialLabel = stringResource(R.string.reader_theme_trial)

    androidx.compose.runtime.DisposableEffect(session.generation) {
        onDispose { onSetTrialImages(emptyMap()) }
    }
    val palette = resolvedAppearance.resolvedPalette(systemDark)
    val pageBackgroundHex = resolvedThemeState?.pageBackgroundHex ?: palette.backgroundHex
    val pageBackground = remember(pageBackgroundHex) {
        runCatching { Color(android.graphics.Color.parseColor(pageBackgroundHex)) }
            .getOrElse { Color(android.graphics.Color.parseColor(palette.backgroundHex)) }
    }

    var transformRemount by remember(session.generation, session.remountKey) { mutableIntStateOf(0) }
    val mountKey = remember(session.generation, session.remountKey, transformRemount) { Any() }
    val latestMount by rememberUpdatedState(mountKey)
    var webViewRef by remember(mountKey) { mutableStateOf<PublicationWebView?>(null) }
    var curlHostRef by remember(mountKey) { mutableStateOf<PageCurlHostController?>(null) }
    var reused by remember(mountKey) { mutableStateOf(false) }
    var ready by remember(mountKey) { mutableStateOf(false) }
    var fixedLayout by remember(session.generation) { mutableStateOf(false) }
    var rtl by remember(session.generation) { mutableStateOf(false) }
    var chapters by remember(session.generation) { mutableStateOf<List<ReaderChapter>>(emptyList()) }
    var currentCfi by remember(session.generation) { mutableStateOf(session.resumeProgress?.effectiveCfi) }
    var currentFraction by remember(session.generation) { mutableStateOf(session.resumeProgress?.fraction) }
    var currentChapterTitle by remember(session.generation) { mutableStateOf(session.resumeProgress?.chapter) }
    var currentChapterHref by remember(session.generation) { mutableStateOf(session.resumeProgress?.chapterHref) }
    val supportsTimer = session.content !is ReadingContent.BundledSample
    val timerPrefs = remember(context) { app.bookdock.android.data.device.DevicePreferences(context) }
    var manualTimer by remember(session.generation) { mutableStateOf<ManualReadingTimerState?>(null) }
    var pendingManualTime by remember(session.generation) { mutableStateOf<ReadingSession?>(null) }
    var topMenuExpanded by remember(session.generation) { mutableStateOf(false) }
    var autoReadingPrefs by remember { mutableStateOf(loadAutoReadingPreferences()) }
    var autoReadingState by remember(mountKey) { mutableStateOf<AutoReadingState?>(null) }
    var mediaOverlayState by remember(mountKey) { mutableStateOf(MediaOverlayState()) }
    var showMediaOverlaySheet by remember(mountKey) { mutableStateOf(false) }
    var atBookEnd by remember(mountKey) { mutableStateOf(false) }
    var inLastSection by remember(mountKey) { mutableStateOf(false) }
    val nearBookEnd = atBookEnd || inLastSection
    var endOfBookContext by remember(session.generation) { mutableStateOf(ReaderEndOfBookContext()) }
    var endOfBookReloadSeq by remember(session.generation) { mutableIntStateOf(0) }
    var endOfBookBusy by remember(session.generation) { mutableStateOf(false) }
    var endOfBookReviewMode by remember(session.generation) { mutableStateOf<ReviewEditorMode?>(null) }
    var endOfBookFinishAfterSave by remember(session.generation) { mutableStateOf(false) }
    val endOfBookFinishFailedText = stringResource(R.string.reader_eob_finish_failed)
    val endOfBookStrings = ReaderEndOfBookStrings(
        endTitle = stringResource(R.string.reader_eob_end_title),
        finishedTitle = stringResource(R.string.reader_eob_finished_title),
        achievementLabel = stringResource(R.string.reader_eob_achievement_label),
        rankPrefix = stringResource(R.string.reader_eob_rank_prefix),
        rankTextFormat = stringResource(R.string.reader_eob_rank_text_fmt),
        durationLabel = stringResource(R.string.reader_eob_duration_label),
        daysLabel = stringResource(R.string.reader_eob_days_label),
        notesLabel = stringResource(R.string.reader_eob_notes_label),
        hoursUnit = stringResource(R.string.reader_eob_hours_unit),
        minutesUnit = stringResource(R.string.reader_eob_minutes_unit),
        daysUnit = stringResource(R.string.reader_eob_days_unit),
        notesUnit = stringResource(R.string.reader_eob_notes_unit),
        finishLabel = stringResource(R.string.reader_eob_finish_label),
        busyLabel = stringResource(R.string.reader_eob_busy_label),
        closeLabel = stringResource(R.string.reader_eob_close_label),
        writeReviewLabel = stringResource(R.string.reader_eob_write_review),
        myReviewLabel = stringResource(R.string.reader_eob_my_review),
        startedDateFormat = stringResource(R.string.reader_eob_started_fmt),
        dateFormat = stringResource(R.string.reader_eob_date_fmt),
    )
    var resolvedScrolling by remember(session.generation) { mutableStateOf(false) }
    var showAutoReadingSheet by remember(session.generation) { mutableStateOf(false) }
    var chromeVisible by remember(session.generation) { mutableStateOf(false) }
    var hasUserNavigated by remember(session.generation) { mutableStateOf(false) }
    var coverBytes by remember(session.generation) { mutableStateOf<ByteArray?>(null) }
    var readerArtwork by remember(session.generation, coverBytes) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(session.generation, coverBytes) {
        val bytes = coverBytes?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        readerArtwork = withContext(Dispatchers.IO) { decodeReaderArtwork(bytes, maxPixelSize = 600) }
    }
    var audioErrorToast by remember(mountKey) { mutableStateOf<String?>(null) }
    val audioPlayback = rememberReaderAudioPlayback(
        mountKey = mountKey,
        connectedAccount = connectedAccount,
        speechHost = speechHost,
        ready = ready,
        source = session.source,
        title = session.title,
        author = session.author,
        artwork = readerArtwork,
        bridgeProvider = { webViewRef },
        chapterProvider = { currentChapterTitle },
        anchorKeyProvider = { currentCfi },
        serverProvider = { connectedAccount?.let(serverForSession) },
        remoteStore = remoteStore,
        onStopAutoReading = { webViewRef?.stopAutoReading() },
        onHideChrome = { chromeVisible = false },
        onErrorToast = { audioErrorToast = it },
    )
    val sleepTimer = audioPlayback.sleepTimer
    val sleepTimerState = audioPlayback.sleepTimerState
    val mediaOverlayController = audioPlayback.mediaOverlayController
    val mediaOverlayPlaybackState = audioPlayback.mediaOverlayPlaybackState
    val speechSession = audioPlayback.speechSession
    val speechState = audioPlayback.speechState
    var selectionReplacementTarget by remember(session.generation) { mutableStateOf<ReaderSelectionEvent?>(null) }
    var dictionaryTarget by remember(session.generation, connectedAccount) { mutableStateOf<String?>(null) }
    var translationTarget by remember(session.generation, connectedAccount) { mutableStateOf<String?>(null) }
    var showAiSheet by remember(session.generation, connectedAccount) { mutableStateOf(false) }
    var aiChatStore by remember(session.generation, connectedAccount) { mutableStateOf<ReaderAiChatStore?>(null) }
    val aiScope = androidx.compose.runtime.key(session.generation, connectedAccount) { rememberCoroutineScope() }
    fun preparedAiStore(selection: AttachedAiSelection?): ReaderAiChatStore? {
        val host = aiHost ?: return null
        val server = host.serverProvider()
        val existing = aiChatStore
        if (existing != null && existing.matches(session.content.positionKey, server)) {
            existing.attachSelection(selection)
            return existing
        }
        val created = ReaderAiChatStore(
            positionKey = session.content.positionKey,
            isDeviceBook = session.content is ReadingContent.Device,
            serverBookId = (session.content as? ReadingContent.Server)?.bookId,
            revisionId = session.content.revisionId,
            server = server,
            aiStore = host.aiStore,
            initialSelection = selection,
        )
        aiChatStore = created
        return created
    }
    DisposableEffect(aiHost, session.content.positionKey) {
        val host = aiHost
        host?.aiStore?.setLocalBookToolExecutor(session.content.positionKey) { name, args, readingScope ->
            val wv = webViewRef ?: throw app.bookdock.android.model.ReaderServiceException.Unavailable()
            wv.aiBookTool(name, args, readingScope)
        }
        onDispose {
            host?.aiStore?.setLocalBookToolExecutor(session.content.positionKey, null)
        }
    }
    var replacementRules by remember(session.generation) { mutableStateOf<List<ReaderReplacementRule>>(emptyList()) }
    var replacementMatchCounts by remember(session.generation) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var replacementCountsKey by remember(session.generation) { mutableStateOf<String?>(null) }
    var replacementRevision by remember(session.generation) { mutableIntStateOf(0) }
    var countRequestSeq by remember(mountKey) { mutableLongStateOf(0L) }
    val pendingCountRequests = remember(mountKey) { mutableMapOf<Long, CompletableDeferred<Pair<Map<String, Int>, Boolean>>>() }
    val supportsReplacements = session.content !is ReadingContent.BundledSample && rulesStore != null
    val replacementBookId = when (val c = session.content) {
        is ReadingContent.Device -> c.bookId
        is ReadingContent.Server -> c.bookId
        is ReadingContent.BundledSample -> ""
    }
    val autoReadingFailedText = stringResource(R.string.reader_auto_reading_failed)

    val replacementStoreHelper = remember(context) { ReadingReplacementStore(context.applicationContext.filesDir) }

    suspend fun refreshReplacementList(triggerRemount: Boolean) {
        val store = rulesStore ?: return
        val beforeRefresh = replacementRevision
        val content = session.content
        if (content is ReadingContent.BundledSample) return
        val server = connectedAccount?.let(serverForSession)
        val rules = when (content) {
            is ReadingContent.Device -> {
                val globals = if (server != null && connectedAccount != null && !session.offlineMode) {
                    runCatching { server.replacementRuleList(null) }
                        .onSuccess { list ->
                            store.saveCatalogJson(
                                RuleResource.REPLACEMENTS,
                                connectedAccount,
                                JSONArray().apply { list.forEach { put(it.toJson()) } },
                            )
                        }
                        .getOrElse { connectedAccount.let { store.cachedGlobalReplacements(it) }.orEmpty() }
                } else {
                    connectedAccount?.let { store.cachedGlobalReplacements(it) }.orEmpty()
                }
                withContext(Dispatchers.IO) {
                    replacementStoreHelper.deviceManagementRules(content, store, connectedAccount, orderSync, globals)
                }
            }
            is ReadingContent.Server -> {
                if (triggerRemount) {
                    if (server == null || server.account != content.account) throw ReadingRuleValidationException.Unavailable()
                    server.replacementRuleList(content.bookId)
                } else if (server != null && !session.offlineMode) {
                    runCatching { server.replacementRuleList(content.bookId) }
                        .getOrDefault(replacementRules)
                } else {
                    replacementRules
                }
            }
            ReadingContent.BundledSample -> emptyList()
        }
        if (!triggerRemount && beforeRefresh != replacementRevision) return
        replacementRules = rules
        replacementRevision += 1
        if (triggerRemount) {
            webViewRef?.pauseAutoReading()
            webViewRef?.clearSelection()
            onReloadReplacements(session.generation, currentCfi, currentFraction, rules)
        }
    }

    LaunchedEffect(session.generation, connectedAccount) {
        if (supportsReplacements) {
            refreshReplacementList(triggerRemount = false)
        }
    }

    suspend fun loadReplacementMatchCounts() {
        val patternRules = replacementRules.filter { it.matchType == "pattern" && !it.pattern.isNullOrEmpty() }
        val signature = (listOf(session.content.bookKey, session.content.revisionId) +
            patternRules.map { "${it.id}|${it.pattern}|${it.isRegex}|${it.applyTo}" }.sorted())
            .joinToString("\n")
        if (signature == replacementCountsKey) return
        replacementMatchCounts = emptyMap()
        replacementCountsKey = null
        if (patternRules.isEmpty()) {
            replacementCountsKey = signature
            return
        }
        val content = session.content
        val server = connectedAccount?.let(serverForSession)
        val serverArr = JSONArray().apply {
            patternRules.forEach { rule ->
                put(
                    JSONObject()
                        .put("id", rule.id)
                        .put("pattern", rule.pattern.orEmpty())
                        .put("isRegex", rule.isRegex)
                        .put("applyTo", rule.applyTo),
                )
            }
        }
        if (content is ReadingContent.Server && !session.offlineMode && server != null) {
            val remoteResult = runCatching {
                server.countReplacementMatches(content.bookId, content.revisionId, serverArr)
            }
            if (remoteResult.isSuccess) {
                val res = remoteResult.getOrNull()
                if (res != null) {
                    if (res.second) {
                        replacementMatchCounts = res.first
                        replacementCountsKey = signature
                    }
                    return
                }
            } else {
                return
            }
        }
        val wv = webViewRef ?: return
        val reqId = countRequestSeq + 1L
        countRequestSeq = reqId
        val deferred = CompletableDeferred<Pair<Map<String, Int>, Boolean>>()
        pendingCountRequests[reqId] = deferred
        val localArr = JSONArray().apply {
            patternRules.forEach { rule ->
                put(
                    JSONObject()
                        .put("id", rule.id)
                        .put("matchType", "pattern")
                        .put("pattern", rule.pattern.orEmpty())
                        .put("isRegex", rule.isRegex)
                        .put("applyTo", rule.applyTo),
                )
            }
        }
        wv.countReplacements(reqId, localArr)
        val localResult = runCatching { kotlinx.coroutines.withTimeout(15_000L) { deferred.await() } }.getOrNull()
        pendingCountRequests.remove(reqId)
        if (localResult != null && localResult.second) {
            replacementMatchCounts = localResult.first
            replacementCountsKey = signature
        }
    }

    suspend fun saveReplacementDraft(
        existing: ReaderReplacementRule?,
        draft: ReplacementRuleDraft,
        selection: ReaderSelectionEvent? = null,
    ) {
        val store = rulesStore ?: return
        val content = session.content
        val server = connectedAccount?.let(serverForSession)
        val isDeviceBook = content is ReadingContent.Device
        val useServer = !isDeviceBook || (draft.scope == ReplacementRuleScope.GLOBAL && server != null && connectedAccount != null)
        val editingOnServer = existing != null && (existing.matchType == "point" && !isDeviceBook || existing.bookId != null && !isDeviceBook || existing.mine != null)
        if (!isDeviceBook) {
            val s = server ?: throw ReadingRuleValidationException.Unavailable()
            val body = JSONObject().apply {
                when (draft.scope) {
                    ReplacementRuleScope.POINT -> {
                        put("matchType", "point")
                        put("originalText", draft.pattern)
                        put("bookId", replacementBookId)
                        put("revisionId", existing?.revisionId ?: content.revisionId)
                        put("spineHref", selection?.spineHref ?: existing?.spineHref ?: "")
                        put("textOffset", selection?.textOffset ?: existing?.textOffset ?: 0)
                    }
                    ReplacementRuleScope.BOOK -> {
                        put("matchType", "pattern")
                        put("pattern", draft.pattern)
                        put("bookId", replacementBookId)
                        put("isRegex", draft.isRegex)
                        put("applyTo", draft.applyTo)
                    }
                    ReplacementRuleScope.GLOBAL -> {
                        put("matchType", "pattern")
                        put("pattern", draft.pattern)
                        put("bookId", JSONObject.NULL)
                        put("isRegex", draft.isRegex)
                        put("applyTo", draft.applyTo)
                        put("group", draft.group ?: JSONObject.NULL)
                        if (draft.availability != null) put("availability", draft.availability)
                    }
                }
                put("replacement", draft.replacement ?: JSONObject.NULL)
                put("name", draft.name ?: JSONObject.NULL)
                put("enabled", draft.enabled)
            }
            if (existing != null) s.updateReplacementRule(existing.id, body)
            else s.createReplacementRule(body)
        } else if (useServer && editingOnServer && server != null) {
            val body = JSONObject()
                .put("matchType", "pattern")
                .put("pattern", draft.pattern)
                .put("replacement", draft.replacement ?: JSONObject.NULL)
                .put("isRegex", draft.isRegex)
                .put("applyTo", draft.applyTo)
                .put("name", draft.name ?: JSONObject.NULL)
                .put("group", draft.group ?: JSONObject.NULL)
                .apply { if (draft.availability != null) put("availability", draft.availability) }
            server.updateReplacementRule(existing.id, body)
        } else if (useServer && draft.scope == ReplacementRuleScope.GLOBAL && server != null && existing == null) {
            val body = JSONObject()
                .put("matchType", "pattern")
                .put("pattern", draft.pattern)
                .put("replacement", draft.replacement ?: JSONObject.NULL)
                .put("isRegex", draft.isRegex)
                .put("applyTo", draft.applyTo)
                .put("enabled", draft.enabled)
                .put("name", draft.name ?: JSONObject.NULL)
                .put("group", draft.group ?: JSONObject.NULL)
                .apply { if (draft.availability != null) put("availability", draft.availability) }
            server.createReplacementRule(body)
        } else {
            val newRule = when (draft.scope) {
                ReplacementRuleScope.POINT -> ReaderReplacementRule(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    matchType = "point",
                    pattern = null,
                    originalText = draft.pattern,
                    replacement = draft.replacement,
                    isRegex = false,
                    applyTo = "content",
                    enabled = draft.enabled,
                    spineHref = selection?.spineHref ?: existing?.spineHref,
                    textOffset = selection?.textOffset ?: existing?.textOffset,
                    revisionId = existing?.revisionId ?: content.revisionId,
                    bookId = replacementBookId,
                    locationAvailable = true,
                    name = draft.name,
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                )
                ReplacementRuleScope.BOOK -> ReaderReplacementRule(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    matchType = "pattern",
                    pattern = draft.pattern,
                    replacement = draft.replacement,
                    isRegex = draft.isRegex,
                    applyTo = draft.applyTo,
                    enabled = draft.enabled,
                    bookId = replacementBookId,
                    name = draft.name,
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                )
                ReplacementRuleScope.GLOBAL -> ReaderReplacementRule(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    matchType = "pattern",
                    pattern = draft.pattern,
                    replacement = draft.replacement,
                    isRegex = draft.isRegex,
                    applyTo = draft.applyTo,
                    enabled = draft.enabled,
                    bookId = null,
                    name = draft.name,
                    group = draft.group,
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                )
            }
            withContext(Dispatchers.IO) {
                store.editDeviceRules { current ->
                    val filtered = if (existing != null) current.replacements.filterNot { it.id == existing.id } else current.replacements
                    current.copy(replacements = filtered + newRule)
                }
            }
        }
        refreshReplacementList(triggerRemount = true)
    }
    val timerNotification = remember(context, session.generation) { ReadingTimerNotification(context) }
    val timerActivity = LocalActivity.current as? ComponentActivity
    val latestTimerTitle by rememberUpdatedState(session.title)
    val timerCover = remember(timerNotification, readerArtwork, manualTimer != null) {
        if (manualTimer != null) readerArtwork?.let(timerNotification::coverThumbnail) else null
    }
    val latestTimerCover by rememberUpdatedState(timerCover)
    val timerPercent = currentFraction?.takeIf { it.isFinite() }?.let {
        Math.round(it.coerceIn(0.0, 1.0) * 100).toInt()
    }
    val latestPercent by rememberUpdatedState(timerPercent)

    fun updateTimerNotification() {
        val timer = manualTimer
        if (timer == null || pendingManualTime != null) timerNotification.hide()
        else timerNotification.show(timer, latestTimerTitle, latestPercent, latestTimerCover)
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        updateTimerNotification()
    }

    fun timerBookId(): String? = when (val c = session.content) {
        is ReadingContent.Device -> c.bookId
        is ReadingContent.Server -> c.bookId
        is ReadingContent.BundledSample -> null
    }

    fun checkpointManualTimer() {
        val timer = manualTimer ?: return
        timerPrefs.saveManualDraft(ManualTimerDraft.capture(
            session.content, timer, ManualTimerAnchor(currentCfi, currentFraction),
            System.currentTimeMillis(), SystemClock.elapsedRealtime(), timerPrefs.manualGraceMinutes,
        ))
    }

    fun suspendManualTimer() {
        val timer = manualTimer ?: return
        checkpointManualTimer()
        timerNotification.hide()
        if (!timer.isPaused) {
            manualTimer = null
            latestActiveManualTimer(null)
        }
        latestReleaseManualClaim()
    }

    fun refreshManualTimerNotification() {
        updateTimerNotification()
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            !timerNotification.canContinue()
        ) suspendManualTimer()
    }

    fun claimManualTimer(now: Long, explicit: Boolean) {
        latestRenewManualClaim(session.content, now, explicit) {
            val current = manualTimer
            if (current != null && !current.isPaused) {
                manualTimer = current.togglePause(SystemClock.elapsedRealtime(), System.currentTimeMillis())
                checkpointManualTimer()
                updateTimerNotification()
                latestReleaseManualClaim()
            }
        }
    }

    fun restoreManualTimer() {
        if (manualTimer != null) return
        val draft = timerPrefs.manualDrafts().firstOrNull {
            it.key == session.content.bookKey && it.timer.revisionId == session.content.revisionId
        } ?: return
        val now = System.currentTimeMillis()
        val restored = draft.restore(now, SystemClock.elapsedRealtime()) ?: return
        latestActiveManualTimer(restored.id)
        manualTimer = restored
        if (!restored.isPaused) {
            checkpointManualTimer()
            claimManualTimer(now, explicit = false)
        }
    }

    fun startManualTimer() {
        val bookId = timerBookId() ?: return
        if (manualTimer != null) return
        val nowMs = System.currentTimeMillis()
        manualTimer = ManualReadingTimerState(
            startedAtMs = nowMs,
            startUptimeMs = SystemClock.elapsedRealtime(),
            timeZone = ZoneId.systemDefault(),
            startAnchor = ManualTimerAnchor(currentCfi, currentFraction),
            revisionId = session.content.revisionId,
            bookId = bookId,
        )
        latestActiveManualTimer(manualTimer?.id)
        checkpointManualTimer()
        claimManualTimer(nowMs, explicit = true)
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun toggleManualTimerPause() {
        val current = manualTimer ?: return
        val now = System.currentTimeMillis()
        manualTimer = current.togglePause(SystemClock.elapsedRealtime(), now)
        checkpointManualTimer()
        updateTimerNotification()
        if (current.isPaused) claimManualTimer(now, explicit = true) else latestReleaseManualClaim()
    }

    fun stopManualTimer() {
        val current = manualTimer ?: return
        timerNotification.hide()
        if (!current.isPaused) {
            manualTimer = current.togglePause(SystemClock.elapsedRealtime(), System.currentTimeMillis())
            checkpointManualTimer()
            latestReleaseManualClaim()
        }
        val finished = manualTimer?.finish(
            nowUptimeMs = SystemClock.elapsedRealtime(),
            endAnchor = ManualTimerAnchor(currentCfi, currentFraction),
        )
        if (finished != null) {
            pendingManualTime = finished
        } else {
            timerPrefs.removeManualDraft(current.id)
            manualTimer = null
        }
    }
    var sectionLoading by remember(mountKey) { mutableStateOf(false) }
    var jumping by remember(mountKey) { mutableStateOf(false) }
    var coverLoading by remember(mountKey) { mutableStateOf(false) }
    var showLoadingIndicator by remember(mountKey) { mutableStateOf(false) }
    val readerErrorFallback = stringResource(R.string.reader_error)
    val readerUnavailableFallback = stringResource(R.string.reader_unavailable)
    var localFailure by remember(mountKey) { mutableStateOf<String?>(null) }
    var navFailureDialog by remember(session.generation) { mutableStateOf(false) }
    var navRetryAvailable by remember(session.generation) { mutableStateOf(false) }
    var canGoBack by remember(mountKey) { mutableStateOf(false) }
    var canGoForward by remember(mountKey) { mutableStateOf(false) }
    var footnoteOpen by remember(mountKey) { mutableStateOf(false) }
    var activeMediaRequest by remember(mountKey) { mutableStateOf<app.bookdock.android.data.server.PublicationMediaRequest?>(null) }
    var viewingImage by remember(mountKey) { mutableStateOf<app.bookdock.android.reader.ReaderPublicationImage?>(null) }
    var imageContextMenuTarget by remember(mountKey) { mutableStateOf<app.bookdock.android.reader.ReaderPublicationImage?>(null) }
    var pendingSaveImage by remember(mountKey) { mutableStateOf<app.bookdock.android.reader.ReaderPublicationImage?>(null) }
    val readerImageSavedText = stringResource(R.string.reader_image_saved)
    val readerImageSaveFailedText = stringResource(R.string.reader_image_save_failed)

    fun beginAutoReading() {
        if (!ready || atBookEnd) return
        speechSession?.controller?.stop()
        val mode = if (resolvedScrolling) autoReadingPrefs.mode else AutoReadingMode.TIMED
        webViewRef?.startAutoReading(mode, autoReadingPrefs.speed)
        chromeVisible = false
    }

    fun toggleAutoReadingFromMenu() {
        if (autoReadingState?.isActive == true) {
            webViewRef?.stopAutoReading()
        } else {
            beginAutoReading()
        }
    }

    fun performAutoReadingAction() {
        if (autoReadingState?.status == AutoReadingStatus.RUNNING) {
            webViewRef?.pauseAutoReading()
        } else {
            beginAutoReading()
        }
    }
    var showContentsSheet by remember(session.generation) { mutableStateOf(false) }
    var showAppearanceSheet by remember(session.generation) { mutableStateOf(false) }

    fun startTrial(request: app.bookdock.android.model.ReaderTrial) {
        val library = app.bookdock.android.model.ReaderThemeLibraryHelper.emptyLibrary()
        val images = mutableListOf<app.bookdock.android.model.ReaderImageRef>()
        when (val preview = request.previewDraft(trialLabel)) {
            is app.bookdock.android.model.ReaderComponentDraft.Palette -> {
                val value = preview.draft.copy(id = null)
                app.bookdock.android.model.ReaderThemeLibraryHelper.upsertPalette(value, library)
                value.wallpaper?.let(images::add)
            }
            is app.bookdock.android.model.ReaderComponentDraft.Css -> {
                val value = preview.draft.copy(id = null)
                app.bookdock.android.model.ReaderThemeLibraryHelper.upsertCssCard(value, library)
                images.addAll(value.assets)
            }
            is app.bookdock.android.model.ReaderComponentDraft.Definition -> {
                val value = preview.definition.copy(rule = preview.definition.rule.copy(enabled = true))
                app.bookdock.android.model.ReaderThemeLibraryHelper.upsert(
                    value.kind,
                    id = null,
                    newId = request.draft.id,
                    fields = value.fields(),
                    library = library,
                )
            }
        }
        val trialAssets = buildMap<String, PublicationEntryBytes> {
            for (img in images) {
                val bytes = img.data ?: continue
                val mime = img.mime
                    ?: app.bookdock.android.data.device.ReadingResourcesStore.detectImageMime(bytes)
                    ?: continue
                put(img.id, PublicationEntryBytes(mime, bytes))
            }
        }
        onSetTrialImages(trialAssets)
        trialAccount = connectedAccount
        trialThemeSource = themeSource.copy(
            trial = app.bookdock.android.model.ReaderThemeLibraryHelper.canonicalJson(library),
        )
        activeTrial = request
        resumeTrial = null
        showAppearanceSheet = false
        chromeVisible = false
    }

    fun finishTrial() {
        val current = activeTrial ?: return
        onSetTrialImages(emptyMap())
        activeTrial = null
        trialThemeSource = null
        if (trialAccount == connectedAccount) {
            resumeTrial = current
        }
    }

    var showNotesSheet by remember(session.generation) { mutableStateOf(false) }
    var showDataSheet by remember(session.generation) { mutableStateOf(false) }
    var contentsTab by remember(session.generation) { mutableStateOf(ReaderContentsTab.CONTENTS) }
    var toastMessage by remember(session.generation) { mutableStateOf<String?>(null) }
    LaunchedEffect(audioErrorToast) { audioErrorToast?.let { toastMessage = it; audioErrorToast = null } }
    var toastUndoAction by remember(session.generation) { mutableStateOf<(() -> Unit)?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val imageSaveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/*"),
    ) { uri ->
        val target = pendingSaveImage
        pendingSaveImage = null
        if (uri != null && target != null) {
            coroutineScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(target.bytes)
                        } != null
                    }.getOrDefault(false)
                }
                toastMessage = if (ok) readerImageSavedText else readerImageSaveFailedText
            }
        }
    }
    val annotationCommands = remember(session.content, deviceVault, remoteStore) {
        AnnotationCommands(session.content, deviceVault = deviceVault, remoteStore = remoteStore)
    }
    var marks by remember(session.generation, session.content.positionKey) { mutableStateOf(emptyList<ReaderMark>()) }
    var marksConfirmed by remember(session.generation, session.content.positionKey) { mutableStateOf(false) }
    var rejectedMarks by remember(session.generation, session.content.positionKey) { mutableIntStateOf(0) }
    var marksLoadFailed by remember(session.generation, session.content.positionKey) { mutableStateOf(false) }
    var retryMarks by remember(session.generation, session.content.positionKey) { mutableIntStateOf(0) }
    var highlightMemory by remember { mutableStateOf(loadHighlightMemory()) }
    var noteSort by remember { mutableStateOf(loadNoteSort()) }
    var activeSelection by remember(mountKey) { mutableStateOf<ReaderSelectionEvent?>(null) }
    var activeIdeaHit by remember(mountKey) { mutableStateOf<ReaderIdeaHitEvent?>(null) }
    var editingIdeaId by remember(mountKey, activeIdeaHit) { mutableStateOf<String?>(null) }
    var ideaSharing by remember(session.content.positionKey) { mutableStateOf<ReaderIdeaSharing?>(null) }
    var viewingIdeaDetail by remember(session.generation) { mutableStateOf<ReaderIdeaPopoverItem?>(null) }
    var viewingIdeaList by remember(session.generation) { mutableStateOf<List<ReaderIdeaPopoverItem>?>(null) }
    var bookmarkState by remember(mountKey) { mutableStateOf(BookmarkState()) }
    var bookmarkRequestSeq by remember(mountKey) { mutableLongStateOf(0L) }
    // Effective side-gutter cap reported by the shell; null until the first layout pass.
    var gutterPaddingLimit by remember(mountKey) { mutableStateOf<Double?>(null) }
    var noteDraft by remember(session.generation) { mutableStateOf<NoteDraft?>(null) }
    var renamingBookmark by remember(session.generation) { mutableStateOf<ReaderMark?>(null) }
    var bookmarkNameDraft by remember(session.generation) { mutableStateOf("") }
    var confirmingDeleteIdea by remember(session.generation) { mutableStateOf<ReaderMark?>(null) }
    var annotationBusy by remember(session.generation) { mutableStateOf(false) }
    var editorError by remember(session.generation) { mutableStateOf<String?>(null) }
    val copiedText = stringResource(R.string.copied_to_clipboard)
    val deletedText = stringResource(R.string.notes_deleted_toast)
    val jumpUnavailableText = stringResource(R.string.notes_jump_unavailable)
    val defaultBookmarkLabel = stringResource(R.string.annotation_bookmark)
    val writeErrorText = stringResource(R.string.notes_write_failed)
    val syncErrorText = stringResource(R.string.notes_sync_failed)

    suspend fun reloadMarks() {
        val content = session.content
        val snapshot = withContext(Dispatchers.IO) {
            if (content is ReadingContent.Server) {
                remoteStore.annotationSnapshot(content.account, content.bookId, content.revisionId)
            } else {
                ReaderAnnotationSnapshot(annotationCommands.loadMarks(), confirmed = true, rejectedCount = 0)
            }
        }
        if (snapshot.rejectedCount > rejectedMarks) toastMessage = syncErrorText
        rejectedMarks = snapshot.rejectedCount
        marks = snapshot.marks
        marksConfirmed = snapshot.confirmed
    }

    val remoteContent = session.content as? ReadingContent.Server
    val currentServer by androidx.compose.runtime.rememberUpdatedState(serverForSession)
    val offline by androidx.compose.runtime.rememberUpdatedState(session.offlineMode)
    val imageStore = remember(session.content.positionKey) {
        val directory = (session.content as? ReadingContent.Device)?.let { deviceVault.imageDirectory(it.bookId) }
            ?: remoteStore.imageDirectory(session.content.bookKey)
        IdeaImages(directory) {
            remoteContent?.takeUnless { offline }?.let { currentServer(it.account) }?.takeIf { it.account == remoteContent?.account }
        }
    }
    var sharedIdeas by remember(session.content.positionKey) {
        mutableStateOf(emptyList<ReaderIdea>())
    }
    var refreshIdeas by remember(session.generation) { mutableIntStateOf(0) }
    var shareMark by remember(session.generation) { mutableStateOf<ReaderMark?>(null) }
    val wideEditor = with(androidx.compose.ui.platform.LocalDensity.current) {
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() >= 600.dp
    }
    val writeOwn: (ReaderIdeaPopoverItem) -> Unit = { item ->
        val existing = marks.find { it.type == ReaderMarkType.NOTE && it.navigation(session.content.revisionId) == item.cfi }
        val hit = activeIdeaHit
        val anchor = hit?.ideas?.find { it.id == item.id }
        noteDraft = NoteDraft(
            selection = ReaderSelectionEvent(item.cfi, anchor?.text ?: item.mark.text,
                hit?.chapter ?: item.mark.chapter, item.rect, null, anchor?.spineHref, anchor?.textOffset,
                chapterHref = item.mark.chapterHref),
            existing = existing, initialText = existing?.note.orEmpty(), popoverRect = item.rect,
            overlappingHighlights = hit?.highlights.orEmpty(),
        )
        editorError = null
        activeIdeaHit = null
        viewingIdeaList = null
    }
    val startShare: (ReaderMark) -> Unit = {
        activeSelection = null
        activeIdeaHit = null
        viewingIdeaDetail = null
        showNotesSheet = false
        webViewRef?.clearSelection()
        webViewRef?.setFocusedAnnotation(null)
        shareMark = it
    }
    LaunchedEffect(remoteContent, session.offlineMode, appearance.showFriendIdeas, retryMarks, refreshIdeas) {
        if (remoteContent == null || session.offlineMode || !appearance.showFriendIdeas) {
            sharedIdeas = emptyList()
            viewingIdeaList = null
            if (viewingIdeaDetail?.own == false) viewingIdeaDetail = null
            return@LaunchedEffect
        }
        try {
            val server = requireNotNull(imageStore.server())
            val fresh = server.readerIdeas(remoteContent, (session.coverItem as? LibraryBookItem.Server)?.book)
            if (server !== imageStore.server()) return@LaunchedEffect
            sharedIdeas = fresh
            viewingIdeaList = viewingIdeaList?.mapNotNull { item ->
                if (item.own) item else fresh.find { it.mark.id == item.id && it.visibleAt(remoteContent.revisionId) }
                    ?.let { item.copy(mark = it.mark, remote = it) }
            }?.takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A transient failure keeps the last snapshot, but revoked access must hide it.
            if (e is app.bookdock.android.data.server.ServerException && (e.isUnauthorized || e.isPermissionOrMissing)) {
                sharedIdeas = emptyList()
                viewingIdeaList = null
                if (viewingIdeaDetail?.own == false) viewingIdeaDetail = null
            }
        }
    }
    val visibleIdeas = remember(sharedIdeas, marks, appearance.showFriendIdeas, session.offlineMode) {
        if (appearance.showFriendIdeas && !session.offlineMode) sharedIdeas.filter { idea ->
            idea.visibleAt(session.content.revisionId) && marks.none { it.id == idea.mark.id }
        } else emptyList()
    }
    LaunchedEffect(mountKey, ready) {
        if (ready) {
            androidx.compose.runtime.withFrameNanos { }
            val elapsed = (System.nanoTime() - session.openedAtNanos) / 1_000_000L
            android.util.Log.i("BookdockReader", "ready frame reused=$reused +$elapsed ms")
        }
    }
    LaunchedEffect(ready, marks, session.content.revisionId, visibleIdeas) {
        if (ready) webViewRef?.showMarks(marks, session.content.revisionId, visibleIdeas.map { it.mark })
    }

    LaunchedEffect(annotationCommands, retryMarks) {
        try {
            if (session.content is ReadingContent.Server) {
                remoteStore.annotationChanges.collect { reloadMarks() }
            } else {
                reloadMarks()
                marksLoadFailed = false
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            marksLoadFailed = true
        }
    }

    LaunchedEffect(annotationCommands, session.offlineMode, retryMarks) {
        val serverContent = session.content as? ReadingContent.Server ?: return@LaunchedEffect
        if (session.offlineMode) {
            marksLoadFailed = true
            return@LaunchedEffect
        }
        val server = serverForSession(serverContent.account) ?: return@LaunchedEffect
        marksLoadFailed = false
        try {
            remoteStore.refreshMarks(server, serverContent.account, serverContent.bookId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            marksLoadFailed = true
        }
    }

    LaunchedEffect(annotationCommands, session.offlineMode, noteDraft, editingIdeaId) {
        if (noteDraft == null && editingIdeaId == null) return@LaunchedEffect
        val content = session.content as? ReadingContent.Server ?: return@LaunchedEffect
        if (session.offlineMode) {
            ideaSharing = null
            return@LaunchedEffect
        }
        val server = serverForSession(content.account) ?: return@LaunchedEffect
        try {
            ideaSharing = server.ideaSharing(content.bookId, content.revisionId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            ideaSharing = null
        }
    }

    fun mutateAnnotation(
        editing: Boolean = false,
        write: suspend () -> Unit,
        onSaved: () -> Unit = {},
    ) {
        if (annotationBusy) return
        annotationBusy = true
        editorError = null
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(NonCancellable) {
                    write()
                    (session.content as? ReadingContent.Server)?.let { onScheduleAnnotationFlush(it.account) }
                }
                onSaved()
                try {
                    reloadMarks()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    marksLoadFailed = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (editing) editorError = writeErrorText else toastMessage = writeErrorText
            } finally {
                annotationBusy = false
            }
        }
    }

    val undoLabel = stringResource(R.string.action_undo)
    val performDeleteMark: (ReaderMark) -> Unit = { target ->
        var receiptId: String? = null
        val canUndo = !(session.content is ReadingContent.Server && target.type == ReaderMarkType.NOTE)
        mutateAnnotation(
            editing = showNotesSheet,
            write = { receiptId = annotationCommands.deleteWithUndo(target.id) },
            onSaved = {
                val id = receiptId
                toastMessage = deletedText
                toastUndoAction = if (canUndo && id != null) {
                    {
                        toastMessage = null
                        toastUndoAction = null
                        mutateAnnotation(
                            editing = false,
                            write = { annotationCommands.undoDelete(id) },
                        )
                    }
                } else {
                    null
                }
            },
        )
    }

    val requestDeleteMark: (ReaderMark) -> Unit = { target ->
        if (session.content is ReadingContent.Server && target.type == ReaderMarkType.NOTE) {
            editorError = null
            confirmingDeleteIdea = target
        } else {
            performDeleteMark(target)
        }
    }

    val existingSelectionMark = remember(activeSelection, marks, session.content.revisionId) {
        val sel = activeSelection ?: return@remember null
        sel.annotationId?.let { id -> marks.firstOrNull { (it.id == id || it.clientId == id) && it.type == ReaderMarkType.HIGHLIGHT } }
            ?: marks.firstOrNull {
                it.type == ReaderMarkType.HIGHLIGHT && it.navigation(session.content.revisionId) == sel.cfi
            }
    }
    var searchQuery by remember(session.generation) { mutableStateOf("") }
    var searchGeneration by remember(session.generation) { mutableIntStateOf(0) }
    var lastSubmittedQuery by remember(mountKey) { mutableStateOf("") }
    var searchMatches by remember(mountKey) { mutableStateOf<List<ReaderSearchMatch>>(emptyList()) }
    var searchMatchIds by remember(mountKey) { mutableStateOf<Set<String>>(emptySet()) }
    var searching by remember(mountKey) { mutableStateOf(false) }
    var searchProgress by remember(mountKey) { mutableStateOf<Double?>(null) }
    var searchFailed by remember(mountKey) { mutableStateOf(false) }
    var searchOffline by remember(mountKey) { mutableStateOf(false) }
    var searchTruncated by remember(mountKey) { mutableStateOf(false) }
    var selectedSearchMatchId by remember(mountKey) { mutableStateOf<String?>(null) }
    var searchNavigatorVisible by remember(mountKey) { mutableStateOf(false) }
    var searchNavigationPending by remember(mountKey) { mutableStateOf(false) }
    var searchNavRequestSeq by remember(mountKey) { mutableLongStateOf(0L) }
    var searchNavOpensNavigator by remember(mountKey) { mutableStateOf(false) }
    var searchHistory by remember(session.generation, session.content.bookKey) {
        mutableStateOf(loadSearchHistory(session.content.bookKey))
    }
    val searchJumpFailedText = stringResource(R.string.reader_search_jump_failed)
    val mediaPlayFailedText = stringResource(R.string.reader_media_play_failed)

    val selectedSearchResultIndex = remember(selectedSearchMatchId, searchMatches) {
        selectedSearchMatchId?.let { id -> searchMatches.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
    }
    val searchHighlightsVisible = if (showContentsSheet) {
        contentsTab == ReaderContentsTab.SEARCH
    } else {
        searchNavigatorVisible
    }

    // Session-scoped TOC state: preserved on sheet close/reopen, reset on book change!
    val tocState = remember(session.generation) { TocSessionState() }

    LaunchedEffect(mountKey) {
        tocState.savedSearchFirstVisibleIndex = 0
        tocState.savedSearchFirstVisibleOffset = 0
    }

    LaunchedEffect(session.offlineMode, ready) {
        if (ready) {
            webViewRef?.setServerSearchEnabled(!session.offlineMode)
        }
    }

    val needsReadingPace = with(resolvedAppearance) {
        (showHeader && "chapterRemainingTime" in listOf(headerLeft, headerCenter, headerRight)) ||
            (showFooter && "chapterRemainingTime" in listOf(footerLeft, footerCenter, footerRight))
    }
    LaunchedEffect(mountKey, ready, needsReadingPace, readerDataDetail?.wordsPerMinute) {
        if (!ready || !needsReadingPace) return@LaunchedEffect
        val reader = webViewRef ?: return@LaunchedEffect
        val pace = readerDataDetail?.wordsPerMinute ?: loadReadingPace()
        if (reader === webViewRef && latestMount === mountKey) reader.setWordsPerMinute(pace)
    }

    val invalidateSearch: () -> Unit = {
        val nextGen = searchGeneration + 1
        searchGeneration = nextGen
        lastSubmittedQuery = ""
        searchMatches = emptyList()
        searchMatchIds = emptySet()
        searching = false
        searchProgress = null
        searchFailed = false
        searchOffline = false
        searchTruncated = false
        selectedSearchMatchId = null
        searchNavigatorVisible = false
        searchNavigationPending = false
        tocState.savedSearchFirstVisibleIndex = 0
        tocState.savedSearchFirstVisibleOffset = 0
        webViewRef?.clearSearch(nextGen)
    }

    val submitSearch: (String) -> Unit = { raw ->
        val term = raw.trim()
        if (ready && term.isNotEmpty() && (term != lastSubmittedQuery || (!searching && searchFailed))) {
            val nextGen = searchGeneration + 1
            searchGeneration = nextGen
            lastSubmittedQuery = term
            searchMatches = emptyList()
            searchMatchIds = emptySet()
            searching = true
            searchProgress = 0.0
            searchFailed = false
            searchOffline = false
            searchTruncated = false
            selectedSearchMatchId = null
            searchNavigatorVisible = false
            searchNavigationPending = false
            tocState.savedSearchFirstVisibleIndex = 0
            tocState.savedSearchFirstVisibleOffset = 0
            webViewRef?.search(term, nextGen)
        }
    }

    val selectSearchMatch: (ReaderSearchMatch, Boolean) -> Unit = { match, opensNavigator ->
        val wv = webViewRef
        if (wv != null && !searchNavigationPending) {
            val recordHistory = !searchNavigatorVisible
            val reqId = searchNavRequestSeq + 1L
            searchNavRequestSeq = reqId
            searchNavOpensNavigator = opensNavigator
            searchNavigationPending = true
            wv.jumpToSearchMatch(reqId, match.cfi, recordHistory)
        }
    }

    LaunchedEffect(searchHighlightsVisible, ready) {
        if (ready) {
            webViewRef?.setSearchHighlightsVisible(searchHighlightsVisible)
        }
    }

    LaunchedEffect(toastMessage, toastUndoAction) {
        if (toastMessage != null) {
            delay(if (toastUndoAction != null) 4200L else 2600L)
            toastMessage = null
            toastUndoAction = null
        }
    }

    LaunchedEffect(session.generation, session.coverItem) {
        val item = session.coverItem
        coverBytes = if (item != null) loadCover(item, CoverTier.MEDIUM) else null
    }

    // Window brightness binding (reads actual system brightness to prevent jump on first drag).
    val activity = context as? Activity
    var brightness by remember {
        mutableFloatStateOf(readCurrentBrightness(activity, context))
    }
    DisposableEffect(activity) {
        onDispose {
            activity?.window?.let { win ->
                val lp = win.attributes
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                win.attributes = lp
            }
        }
    }

    // System bars immersive toggle (matches iOS status bar & home indicator hiding).
    val failureMessage = session.openError ?: localFailure

    DisposableEffect(portraitLock, activity) {
        val act = activity
        val previousOrientation = act?.requestedOrientation
            ?: android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (act != null) {
            act.requestedOrientation = if (portraitLock) {
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                previousOrientation
            }
        }
        onDispose {
            if (act != null) act.requestedOrientation = previousOrientation
        }
    }

    fun timerPanelOpen() = showContentsSheet || showAppearanceSheet || showNotesSheet || showDataSheet || showAiSheet || showAutoReadingSheet || speechSession?.sheetOpen == true ||
        selectionReplacementTarget != null || dictionaryTarget != null || translationTarget != null || searchNavigatorVisible || manualTimer != null || pendingManualTime != null ||
        viewingImage != null || imageContextMenuTarget != null
    fun timerBodyVisible() = ready && session.openError == null && localFailure == null &&
        !speechState.isSpeaking && !timerPanelOpen() && noteDraft == null

    val bodyVisible = timerBodyVisible()
    val panelOpen = timerPanelOpen()
    androidx.compose.runtime.SideEffect {
        latestTimerBodyCallback(session.generation, bodyVisible, panelOpen)
    }
    DisposableEffect(timerNotification, timerActivity, lifecycleOwner) {
        val detach = timerNotification.listen(
            timerActivity,
            onPauseChange = { paused ->
                if (manualTimer?.isPaused == !paused && pendingManualTime == null) toggleManualTimerPause()
            },
            onEnd = ::stopManualTimer,
            onDismiss = {
                if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) suspendManualTimer()
            },
        )
        onDispose { detach() }
    }
    LaunchedEffect(timerNotification, manualTimer?.id, pendingManualTime, timerPercent, session.title, timerCover) {
        latestActiveManualTimer(manualTimer?.id)
        updateTimerNotification()
    }
    LaunchedEffect(session.generation, manualTimer) {
        if (manualTimer?.isPaused != false) return@LaunchedEffect
        while (true) {
            checkpointManualTimer()
            if (timerNotification.needsRenewal()) {
                refreshManualTimerNotification()
                if (manualTimer == null) break
            }
            delay(5_000L)
            if (manualTimer?.isPaused != false) break
            claimManualTimer(System.currentTimeMillis(), explicit = false)
        }
    }
    DisposableEffect(lifecycleOwner, session.generation, mountKey) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> webViewRef?.setPrefetchActive(false)
                Lifecycle.Event.ON_RESUME -> {
                    webViewRef?.setPrefetchActive(true)
                    restoreManualTimer()
                    updateTimerNotification()
                }
                Lifecycle.Event.ON_STOP -> {
                    webViewRef?.setPrefetchActive(false)
                    if (timerNotification.canContinue()) checkpointManualTimer() else suspendManualTimer()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    val autoReadingRunning = autoReadingState?.status == AutoReadingStatus.RUNNING
    DisposableEffect(view, autoReadingRunning) {
        if (autoReadingRunning) {
            view.keepScreenOn = true
        }
        onDispose {
            if (autoReadingRunning) {
                view.keepScreenOn = false
            }
        }
    }
    DisposableEffect(mountKey) {
        onDispose {
            latestTimerBodyCallback(session.generation, false, false)
        }
    }
    DisposableEffect(session.generation) {
        onDispose {
            suspendManualTimer()
            latestActiveManualTimer(null)
        }
    }
    val hideSystemBars = ready && !chromeVisible && !showContentsSheet && !showAppearanceSheet && !showNotesSheet && !showDataSheet && !showAiSheet && !showAutoReadingSheet && failureMessage == null
    LaunchedEffect(hideSystemBars) {
        val win = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(win, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hideSystemBars) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            val win = activity?.window ?: return@onDispose
            WindowCompat.getInsetsController(win, view).show(WindowInsetsCompat.Type.systemBars())
        }
    }

    val effectiveJumping = jumping || searchNavigationPending
    val isLoading = failureMessage == null && (session.opening || !ready || sectionLoading || effectiveJumping)
    LaunchedEffect(isLoading, ready, effectiveJumping) {
        showLoadingIndicator = false
        if (isLoading) {
            delay(if (!ready) 350L else if (effectiveJumping) 120L else 250L)
            showLoadingIndicator = true
        }
    }

    var lastAppliedAppearanceKey by remember(mountKey) { mutableStateOf<Triple<Any, Long, Boolean>?>(null) }
    LaunchedEffect(effectiveThemeSource, themeGeneration, systemDark, ready) {
        if (ready) {
            val key = Triple(effectiveThemeSource, themeGeneration, systemDark)
            val changed = lastAppliedAppearanceKey != null && lastAppliedAppearanceKey != key
            lastAppliedAppearanceKey = key
            if (changed) curlHostRef?.setAppearanceUpdating(true)
            webViewRef?.applyAppearance(effectiveThemeSource, systemDark)
            if (changed) curlHostRef?.setAppearanceUpdating(false)
        }
    }

    val reduceMotion = remember(context) {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
    LaunchedEffect(
        curlHostRef,
        appearance.pageTurnStyle,
        reduceMotion,
        chromeVisible,
        rtl,
        ready,
        activeSelection,
        footnoteOpen,
        sectionLoading,
        atBookEnd,
        pageBackground,
        fixedLayout,
    ) {
        curlHostRef?.syncState(
            enabled = appearance.pageTurnStyle.isCurl && !fixedLayout,
            scrolling = appearance.pageTurnStyle.isScrolled,
            reduceMotion = reduceMotion,
            active = true,
            chromeVisible = chromeVisible,
            rtl = rtl,
            ready = ready,
            hasSelection = activeSelection != null,
            footnoteOpen = footnoteOpen,
            sectionLoading = sectionLoading,
            atBookEnd = atBookEnd,
            backgroundColor = android.graphics.Color.argb(
                (pageBackground.alpha * 255f).toInt(),
                (pageBackground.red * 255f).toInt(),
                (pageBackground.green * 255f).toInt(),
                (pageBackground.blue * 255f).toInt(),
            ),
        )
    }

    // Apply remote synced position reconciliation when a newer server progress arrives.
    LaunchedEffect(session.pendingRemoteSync, ready) {
        val synced = session.pendingRemoteSync ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        webViewRef?.restoreSyncedPosition(synced.progress, synced.requestedAt)
    }

    LaunchedEffect(session.pendingReplacementRulesJson) {
        val pending = session.pendingReplacementRulesJson ?: return@LaunchedEffect
        val untouched = !hasUserNavigated &&
            activeSelection == null &&
            !chromeVisible &&
            !timerPanelOpen() &&
            noteDraft == null &&
            !footnoteOpen &&
            editingIdeaId == null &&
            activeTrial == null &&
            !speechState.isSpeaking &&
            autoReadingState?.isActive != true
        if (untouched) {
            onApplyPendingReplacements(session.generation, pending, currentCfi, currentFraction)
        } else {
            onDismissPendingReplacements(session.generation)
        }
    }

    // Android System Back handling priority:
    // 1. Footnote overlay -> 2. Active text selection -> 3. Sheets -> 4. Close reader
    var exitParkIntent by remember(mountKey) { mutableStateOf<ResidentReaderSlot.Parked?>(null) }
    fun requestExit() {
        val webView = webViewRef
        val cfi = currentCfi
        if (webView != null && ready && failureMessage == null && !cfi.isNullOrBlank() &&
            !isLoading && (session.content is ReadingContent.Device ||
                session.source is app.bookdock.android.reader.PublicationSource.ManifestStream)
        ) {
            exitParkIntent = ResidentReaderSlot.Parked(
                webView, session.content.bookKey,
                ReaderBridgeEvent.Ready(chapters, fixedLayout, rtl),
                ReaderBridgeEvent.Relocate(
                    cfi, currentFraction, currentChapterTitle.orEmpty(), currentChapterHref.orEmpty(), "initial", atBookEnd,
                    atBookStart = curlHostRef?.atStart == true,
                    inLastSection = nearBookEnd,
                    curlPage = curlHostRef?.page,
                    curlVisit = curlHostRef?.visit ?: 0,
                ),
                session.displayedProgressVersion,
                replacementRulesJson = webView.appliedReplacementRulesJson ?: session.initialReplacementRulesJson,
                bookmarkState = bookmarkState,
                mediaOverlayState = mediaOverlayState,
            )
        }
        onClose()
    }
    BackHandler(enabled = true) {
        when {
            activeTrial != null -> finishTrial()
            footnoteOpen -> webViewRef?.closeFootnote()
            activeSelection != null -> {
                activeSelection = null
                webViewRef?.clearSelection()
            }
            editingIdeaId != null -> {
                if (!annotationBusy) {
                    editingIdeaId = null
                    editorError = null
                }
            }
            activeIdeaHit != null -> {
                activeIdeaHit = null
                webViewRef?.setFocusedAnnotation(null)
            }
            showNotesSheet -> showNotesSheet = false
            showDataSheet -> showDataSheet = false
            showAiSheet -> showAiSheet = false
            showContentsSheet -> showContentsSheet = false
            showAppearanceSheet -> showAppearanceSheet = false
            showAutoReadingSheet -> showAutoReadingSheet = false
            viewingImage != null -> viewingImage = null
            imageContextMenuTarget != null -> imageContextMenuTarget = null
            selectionReplacementTarget != null -> selectionReplacementTarget = null
            dictionaryTarget != null -> {
                dictionaryTarget = null
                webViewRef?.clearSelection()
            }
            translationTarget != null -> {
                translationTarget = null
                webViewRef?.clearSelection()
            }
            pendingManualTime != null -> Unit
            else -> requestExit()
        }
    }

    // Completion context mirrors iOS `loadCompletionContext`: gathered only near the book end,
    // and stale responses are discarded after a position change or reader remount.
    var endOfBookRequestSeq by remember(session.generation) { mutableIntStateOf(0) }
    LaunchedEffect(nearBookEnd, session.generation, session.offlineMode, endOfBookReloadSeq, endOfBookHost) {
        if (!nearBookEnd) return@LaunchedEffect
        val request = endOfBookRequestSeq + 1
        endOfBookRequestSeq = request
        val loaded = runCatching {
            endOfBookHost.loadContext(session.content, session.offlineMode)
        }.getOrNull()
        if (request == endOfBookRequestSeq && nearBookEnd) {
            endOfBookContext = loaded ?: endOfBookContext
        }
    }

    val endOfBookState = ReaderEndOfBookState.from(
        ReaderEndOfBookSnapshot(
            title = session.title,
            isRemote = session.content is ReadingContent.Server,
            isSample = session.content is ReadingContent.BundledSample,
            serverAvailable = !session.offlineMode && (session.content as? ReadingContent.Server)?.let {
                connectedAccount == it.account && serverForSession(it.account) != null
            } == true,
            context = endOfBookContext,
            annotationCount = marks.size,
            busy = endOfBookBusy,
        ),
        endOfBookStrings,
    )
    val latestEndOfBookState by rememberUpdatedState(endOfBookState)
    val endOfBookStateKey = listOf(
        if (ready) "ready" else "loading",
        if (nearBookEnd) "end" else "body",
        session.title,
        endOfBookState.finished,
        marks.size,
        endOfBookContext.readStatus,
        endOfBookContext.durationSeconds,
        endOfBookContext.readingDays,
        endOfBookContext.earliestDate,
        endOfBookContext.finishedBooksCount,
        endOfBookContext.serverReviewContext?.own?.id.orEmpty(),
        endOfBookContext.serverReviewContext?.own?.updatedAt,
        endOfBookContext.deviceReview?.updatedAt,
        endOfBookContext.deviceReview?.ratingHalves,
        endOfBookState.canReview,
        endOfBookBusy,
    ).joinToString("|")
    LaunchedEffect(ready, nearBookEnd, mountKey, webViewRef, endOfBookStateKey, endOfBookHost) {
        if (ready && nearBookEnd) {
            webViewRef?.setEndOfBookState(latestEndOfBookState.toJson())
        }
    }

    fun performFinishReading() {
        if (!nearBookEnd || endOfBookBusy || endOfBookContext.readStatus == "finished" ||
            session.content is ReadingContent.BundledSample
        ) return
        endOfBookBusy = true
        coroutineScope.launch {
            val result = runCatching {
                endOfBookHost.finishReading(session.content, session.offlineMode)
            }.getOrElse { Result.failure(it) }
            if (result.isSuccess) {
                endOfBookReloadSeq++
            } else {
                toastMessage = endOfBookFinishFailedText
            }
            endOfBookBusy = false
        }
    }

    fun handleEndOfBookAction(action: String) {
        when (action) {
            "finish" -> {
                webViewRef?.stopAutoReading()
                if (manualTimer != null) stopManualTimer()
                if (pendingManualTime != null) {
                    endOfBookFinishAfterSave = true
                } else {
                    performFinishReading()
                }
            }
            "notes" -> {
                chromeVisible = false
                showNotesSheet = true
            }
            "stats" -> {
                chromeVisible = false
                showDataSheet = true
            }
            "review" -> {
                chromeVisible = false
                endOfBookReviewMode = when (val c = session.content) {
                    is ReadingContent.Server -> {
                        val context = endOfBookContext.serverReviewContext
                        val versionId = context?.composer?.bookVersionId
                        if (!session.offlineMode && !versionId.isNullOrBlank() && serverForSession(c.account) != null) {
                            ReviewEditorMode.Server(versionId, context.composer, context.own)
                        } else null
                    }
                    is ReadingContent.Device -> ReviewEditorMode.Device(
                        endOfBookContext.deviceReview ?: deviceVault.getBookReview(c.bookId),
                    )
                    ReadingContent.BundledSample -> null
                }
            }
            "close" -> requestExit()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground),
    ) {
        // WebView publication canvas (remounted on book change or renderer crash recovery).
        val pubSource = session.source
        if (pubSource != null && failureMessage == null) {
            key(mountKey) {
                val bridgeListener: (Long, ReaderBridgeEvent) -> Unit = bridge@{ gen, event ->
                    if (gen != session.generation || latestMount !== mountKey) return@bridge
                    when (event) {
                        is ReaderBridgeEvent.Ready -> {
                            chapters = event.chapters
                            fixedLayout = event.fixedLayout
                            rtl = event.rtl
                            ready = true
                            localFailure = null
                            if (!bookmarkState.canToggle) {
                                webViewRef?.syncReaderState()
                            }
                            onReady(gen)
                        }
                        is ReaderBridgeEvent.Relocate -> {
                            if (event.activity == "sync") {
                                manualTimer = manualTimer?.clearStartAnchor()
                            }
                            val nextCfi = event.cfi.takeIf { it.isNotBlank() }
                            val nextChapter = event.chapter.takeIf { it.isNotBlank() }
                            // Same page key with a different range means the live page was re-laid out.
                            val positionChanged = currentCfi != nextCfi || currentFraction != event.fraction ||
                                currentChapterTitle != nextChapter
                            currentCfi = nextCfi
                            if (ready && positionChanged && event.activity != "initial" &&
                                event.activity != "sync" && event.activity != "passive"
                            ) {
                                hasUserNavigated = true
                            }
                            currentFraction = event.fraction
                            currentChapterTitle = nextChapter
                            currentChapterHref = event.chapterHref.takeIf { it.isNotBlank() }
                            atBookEnd = event.atBookEnd
                            inLastSection = event.inLastSection
                            navRetryAvailable = false
                            curlHostRef?.positionDidChange(
                                page = event.curlPage,
                                visit = event.curlVisit,
                                atStart = event.atBookStart,
                                atBookEnd = event.atBookEnd,
                                positionChanged = positionChanged,
                            )
                            if (activeSelection != null && event.activity != "passive") {
                                activeSelection = null
                                webViewRef?.clearSelection()
                            }
                            if (activeIdeaHit != null && editingIdeaId == null && event.activity != "passive") {
                                activeIdeaHit = null
                                webViewRef?.setFocusedAnnotation(null)
                            }
                            // Ready and the first rendered position can arrive before recomposition.
                            if (ready) latestTimerBodyCallback(gen, timerBodyVisible(), timerPanelOpen())
                            if (ready) onRelocate(
                                gen,
                                event.cfi,
                                event.fraction,
                                event.chapter,
                                event.chapterHref,
                                event.activity,
                            )
                        }
                        is ReaderBridgeEvent.EndOfBookAction -> handleEndOfBookAction(event.action)
                        is ReaderBridgeEvent.SpeechInterrupted -> {
                            speechSession?.controller?.stop(clearReader = false)
                        }
                        is ReaderBridgeEvent.CurlAutoTurn -> {
                            val dir = if (event.direction == "prev") {
                                PageCurlHostController.TurnDirection.PREVIOUS
                            } else {
                                PageCurlHostController.TurnDirection.NEXT
                            }
                            val host = curlHostRef
                            val wv = webViewRef
                            val accepted = host?.performAnimatedTurn(dir) { handled ->
                                wv?.completeCurlAutoTurn(event.requestId, handled)
                            } ?: false
                            if (!accepted) {
                                wv?.completeCurlAutoTurn(event.requestId, false)
                            }
                        }
                        is ReaderBridgeEvent.AutoReadingStateChanged -> {
                            val previousError = autoReadingState?.error
                            autoReadingState = event.state
                            if (event.state.error != null && event.state.error != previousError && !showAutoReadingSheet) {
                                toastMessage = if (event.state.error == "reader.autoReadingFailed") {
                                    autoReadingFailedText
                                } else {
                                    event.state.error
                                }
                            }
                        }
                        is ReaderBridgeEvent.MediaOverlayStateChanged -> {
                            mediaOverlayState = event.state
                        }
                        is ReaderBridgeEvent.InlineMediaPlaying -> {
                            speechSession?.controller?.pause()
                            mediaOverlayController.pause()
                        }
                        is ReaderBridgeEvent.ReplacementCountsResult -> {
                            pendingCountRequests.remove(event.requestId)?.complete(event.counts to event.complete)
                        }
                        is ReaderBridgeEvent.SectionLoading -> {
                            sectionLoading = event.loading
                            jumping = event.jumping
                            coverLoading = event.cover
                        }
                        is ReaderBridgeEvent.Tap -> {
                            if (footnoteOpen) return@bridge
                            if (curlHostRef?.shouldIgnoreTap == true) return@bridge
                            if (activeIdeaHit != null) {
                                activeIdeaHit = null
                                webViewRef?.setFocusedAnnotation(null)
                                return@bridge
                            }
                            if (activeSelection != null) {
                                activeSelection = null
                                webViewRef?.clearSelection()
                                return@bridge
                            }
                            if (event.scrolling || chromeVisible) {
                                if (activeTrial == null) chromeVisible = !chromeVisible
                            } else {
                                val curlHost = curlHostRef
                                if (appearance.pageTurnStyle.isCurl && event.zone != TapZone.CENTER &&
                                    curlHost != null && event.curlVisit != curlHost.visit
                                ) {
                                    return@bridge
                                }
                                when (event.zone) {
                                    TapZone.LEFT -> {
                                        if (latestSingleHandMode) {
                                            webViewRef?.turn(if (rtl) PageDirection.PREVIOUS else PageDirection.NEXT)
                                        } else {
                                            webViewRef?.turn(if (rtl) PageDirection.NEXT else PageDirection.PREVIOUS)
                                        }
                                    }
                                    TapZone.RIGHT -> webViewRef?.turn(if (rtl) PageDirection.PREVIOUS else PageDirection.NEXT)
                                    TapZone.CENTER -> if (activeTrial == null) chromeVisible = !chromeVisible
                                }
                            }
                        }
                        is ReaderBridgeEvent.NavigationHistory -> {
                            canGoBack = event.canGoBack
                            canGoForward = event.canGoForward
                        }
                        is ReaderBridgeEvent.SearchUpdate -> {
                            if (event.generation != searchGeneration) return@bridge
                            if (event.matches.isNotEmpty()) {
                                val added = event.matches.filter { it.cfi !in searchMatchIds }
                                if (added.isNotEmpty()) {
                                    searchMatchIds = searchMatchIds + added.map { it.cfi }
                                    searchMatches = searchMatches + added
                                }
                            }
                            if (event.progress != null) searchProgress = event.progress
                            if (event.searchHistory != null) {
                                searchHistory = event.searchHistory
                                saveSearchHistory(session.content.bookKey, event.searchHistory)
                            }
                            if (event.status != null) {
                                searchOffline = event.status == "offline"
                                searchFailed = event.status == "partial" || event.status == "canceled" || event.status == "offline"
                                searchTruncated = event.status == "truncated"
                                searching = false
                            }
                        }
                        is ReaderBridgeEvent.SearchMatchResult -> {
                            if (event.requestId != searchNavRequestSeq || event.generation != searchGeneration) return@bridge
                            searchNavigationPending = false
                            if (event.ok) {
                                selectedSearchMatchId = event.cfi
                                if (searchNavOpensNavigator) {
                                    searchNavigatorVisible = true
                                    chromeVisible = false
                                }
                            } else {
                                toastMessage = searchJumpFailedText
                            }
                        }
                        is ReaderBridgeEvent.FootnoteState -> {
                            footnoteOpen = event.open
                        }
                        is ReaderBridgeEvent.InlineMediaFailed -> {
                            toastMessage = mediaPlayFailedText
                        }
                        is ReaderBridgeEvent.OpenPublicationMedia -> {
                            val manifest = pubSource as? app.bookdock.android.reader.PublicationSource.ManifestStream
                            val activeServer = manifest?.let { serverForSession(it.account) ?: it.server }
                            val mediaRequest = if (manifest != null && activeServer != null) {
                                activeServer.publicationMediaRequest(
                                    bookId = manifest.bookId,
                                    revisionId = manifest.revisionId,
                                    manifestJson = manifest.manifestJson,
                                    entryIndex = event.index,
                                )
                            } else {
                                null
                            }
                            if (mediaRequest != null) {
                                speechSession?.controller?.stop(clearReader = true)
                                mediaOverlayController.pause()
                                webViewRef?.pauseAutoReading()
                                webViewRef?.clearMediaOverlayHighlight()
                                activeMediaRequest = mediaRequest
                            } else {
                                toastMessage = mediaPlayFailedText
                            }
                        }
                        is ReaderBridgeEvent.OpenImage -> {
                            webViewRef?.pauseAutoReading()
                            chromeVisible = false
                            viewingImage = event.image
                        }
                        is ReaderBridgeEvent.ImageContextMenu -> {
                            webViewRef?.pauseAutoReading()
                            imageContextMenuTarget = event.image
                        }
                        is ReaderBridgeEvent.SelectionChanged -> {
                            if (event.selection != null) {
                                activeIdeaHit = null
                                webViewRef?.setFocusedAnnotation(null)
                                chromeVisible = false
                            }
                            activeSelection = event.selection
                        }
                        is ReaderBridgeEvent.IdeaHit -> {
                            activeSelection = null
                            chromeVisible = false
                            activeIdeaHit = event.event
                        }
                        is ReaderBridgeEvent.BookmarkStateChanged -> {
                            bookmarkState = event.state
                        }
                        is ReaderBridgeEvent.BookmarkActionResult -> {
                            if (event.requestId != bookmarkRequestSeq) return@bridge
                            val action = event.action ?: return@bridge
                            if (action.id != null) {
                                marks.firstOrNull { it.id == action.id && it.type == ReaderMarkType.BOOKMARK }?.let {
                                    requestDeleteMark(it)
                                }
                            } else if (action.cfi != null && action.text != null) {
                                val newMark = ReaderMark(
                                    id = UUID.randomUUID().toString(),
                                    type = ReaderMarkType.BOOKMARK,
                                    cfiRange = action.cfi,
                                    cfiAnchor = action.cfi,
                                    text = action.text,
                                    chapter = action.chapter,
                                    chapterHref = action.chapterHref,
                                    contextText = action.contextText,
                                    style = ReaderHighlightStyle.UNDERLINE.rawValue,
                                    color = ReaderHighlightColor.YELLOW.rawValue,
                                    revisionId = session.content.revisionId,
                                    locationAvailable = true,
                                )
                                mutateAnnotation(write = { annotationCommands.saveMark(newMark, creating = true) })
                            }
                        }
                        is ReaderBridgeEvent.SyncRestored -> onConsumeRemoteSync(gen, event.updatedAtMs)
                        is ReaderBridgeEvent.AppearanceResolved -> {
                            val fields = JSONObject(latestAppearance.toCanonicalDeviceConfigJson()).getJSONObject("global")
                            for (field in event.layout.keys()) fields.put(field, event.layout.get(field))
                            resolvedAppearance = ReaderAppearanceConfig.fromSettings(fields)
                            val scrolling = event.layout.optBoolean("scrolling", false) && !fixedLayout
                            val flowChanged = resolvedScrolling != scrolling
                            resolvedScrolling = scrolling
                            val unavailableArray = event.layout.optJSONArray("unavailableFontIds")
                            unavailableFontIds = if (unavailableArray != null) {
                                buildSet {
                                    for (i in 0 until unavailableArray.length()) {
                                        unavailableArray.optString(i).takeIf(String::isNotBlank)?.let(::add)
                                    }
                                }
                            } else {
                                emptySet()
                            }
                            if (event.themeState != null) resolvedThemeState = event.themeState
                            presetSnapshot = event.presetSnapshot
                            // Mirrors iOS: a flow change restarts the curl, a re-render only drops its stale snapshots.
                            if (flowChanged) {
                                curlHostRef?.cancelActiveTurn()
                                curlHostRef?.schedulePrewarm()
                            } else if (event.renderedPageChanged) {
                                curlHostRef?.renderedPageDidChange()
                            }
                        }
                        is ReaderBridgeEvent.AppearancePatchResolved -> {
                            onApplyThemePatch(gen, event.forBook, event.fields)
                        }
                        is ReaderBridgeEvent.AnnotationsUpdating -> curlHostRef?.setAnnotationsUpdating(event.updating)
                        is ReaderBridgeEvent.NativeGutterLimit -> gutterPaddingLimit = event.limit
                        ReaderBridgeEvent.ReopenForAppearance -> transformRemount++
                        ReaderBridgeEvent.Navigated -> {
                            navFailureDialog = false
                            navRetryAvailable = false
                        }
                        ReaderBridgeEvent.NavigationFailed -> {
                            navFailureDialog = true
                            navRetryAvailable = true
                        }
                        is ReaderBridgeEvent.OpenFailed -> {
                            ready = false
                            localFailure = event.reason?.takeIf { it.isNotBlank() }
                                ?: readerErrorFallback
                        }
                        ReaderBridgeEvent.Unsupported -> {
                            ready = false
                            localFailure = readerUnavailableFallback
                        }
                        ReaderBridgeEvent.RenderProcessGone -> {
                            ready = false
                            onRenderProcessGone(gen)
                        }
                    }
                }
                AndroidView(
                    factory = { ctx ->
                        val parked = ResidentReaderSlot.take(
                            ctx,
                            session.content.bookKey,
                            pubSource,
                            session.resumeProgress,
                            expectedReplacementRulesJson = session.initialReplacementRulesJson,
                        )
                        val publication = if (parked != null) {
                            reused = true
                            parked.view.resumeFromPark(session.generation, bridgeListener)
                            webViewRef = parked.view
                            parked.view.post {
                                if (webViewRef === parked.view) {
                                    bridgeListener(session.generation, parked.ready)
                                    bridgeListener(session.generation, parked.position)
                                    bridgeListener(session.generation, ReaderBridgeEvent.BookmarkStateChanged(parked.bookmarkState))
                                    bridgeListener(session.generation, ReaderBridgeEvent.MediaOverlayStateChanged(parked.mediaOverlayState))
                                }
                            }
                            parked.view
                        } else {
                            PublicationWebView(
                                context = ctx,
                                sessionGeneration = session.generation,
                                title = session.title,
                                source = pubSource,
                                remoteStore = remoteStore,
                                loadThemeResource = loadThemeResource,
                                initialProgress = session.resumeProgress,
                                initialAppearance = appearance,
                                resolveReplacementRules = session.resolveReplacementRules,
                                initialThemeSource = effectiveThemeSource,
                                systemDark = systemDark,
                                serverSearchEnabled = !session.offlineMode,
                                initialSearchHistory = searchHistory,
                                onEvent = bridgeListener,
                            ).also {
                                webViewRef = it
                            }
                        }
                        FrameLayout(ctx).apply {
                            addView(publication)
                            curlHostRef = PageCurlHostController(publication, this).also { publication.curlHost = it }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onReset = null,
                    onRelease = { container ->
                        val wv = container.getChildAt(0) as PublicationWebView
                        wv.curlHost?.detach()
                        container.removeView(wv)
                        wv.curlHost = null
                        if (webViewRef === wv) {
                            webViewRef = null
                            curlHostRef = null
                        }
                        val park = exitParkIntent
                        exitParkIntent = null
                        if (park != null && park.view === wv) {
                            ResidentReaderSlot.park(park)
                        } else {
                            wv.cancelPendingNetworkRequests()
                            wv.stopLoading()
                            wv.destroy()
                        }
                    },
                )
            }
        }

        AnimatedVisibility(
            visible = !ready && failureMessage == null,
            enter = fadeIn(tween(0)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(pageBackground)
                    .clickable(
                        enabled = !ready,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { chromeVisible = !chromeVisible },
            )
        }

        AnimatedVisibility(
            visible = ready && jumping && failureMessage == null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize().background(pageBackground.copy(alpha = 0.32f)))
        }

        AnimatedVisibility(
            visible = activeTrial != null,
            enter = fadeIn(tween(150)) + slideInVertically(tween(150)) { it / 2 },
            exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 18.dp),
        ) {
            BookdockGlassSurface(shape = CircleShape) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { finishTrial() }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Undo,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.reader_theme_trial_exit),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                }
            }
        }

        // Fatal error state with Retry & Close (matches iOS ReadingScreen failure view).
        if (failureMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.canvas)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = colors.destructive,
                        modifier = Modifier.size(40.dp),
                    )
                    Text(
                        text = stringResource(R.string.reader_open_failed_title),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                    Text(
                        text = failureMessage,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = colors.inkSecondary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BookdockSecondaryButton(onClick = ::requestExit) {
                            Text(
                                text = stringResource(R.string.action_close),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        BookdockPrimaryButton(
                            onClick = {
                                localFailure = null
                                onRetryOpen()
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.action_retry),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        val loadingStatus = stringResource(
            when {
                coverLoading -> R.string.reader_loading_cover
                ready -> R.string.reader_loading_chapter
                else -> R.string.reader_opening
            }
        )
        AnimatedVisibility(
            visible = showLoadingIndicator && isLoading,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            // Leave room inside the AnimatedVisibility layer so the dropShadow is never clipped to a square during fade.
            Box(modifier = Modifier.padding(24.dp)) {
                BookdockGlassSurface(
                    shape = CircleShape,
                    modifier = Modifier
                        .size(46.dp)
                        .semantics { contentDescription = loadingStatus },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(19.dp),
                            color = colors.ink,
                            strokeWidth = 2.dp,
                        )
                    }
                }
            }
        }

        // Use ignoring-visibility insets so chrome capsules never jump while system bars animate in/out.
        val insetDensity = LocalDensity.current
        val rootInsets = ViewCompat.getRootWindowInsets(view)
        val stableSafeInsets = rootInsets?.getInsetsIgnoringVisibility(
            WindowInsetsCompat.Type.statusBars() or
                WindowInsetsCompat.Type.navigationBars() or
                WindowInsetsCompat.Type.displayCutout(),
        )
        val stableNavInsets = rootInsets?.getInsetsIgnoringVisibility(
            WindowInsetsCompat.Type.navigationBars(),
        )
        val stableStatusInsets = rootInsets?.getInsetsIgnoringVisibility(
            WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout(),
        )
        val stableTopDp = with(insetDensity) { (stableSafeInsets?.top ?: 0).toDp() }
        val stableBottomDp = with(insetDensity) { (stableSafeInsets?.bottom ?: 0).toDp() }
        val stableLeftDp = with(insetDensity) { (stableSafeInsets?.left ?: 0).toDp() }
        val stableRightDp = with(insetDensity) { (stableSafeInsets?.right ?: 0).toDp() }
        val stableStatusTopDp = with(insetDensity) { (stableStatusInsets?.top ?: 0).toDp() }
        val stableNavBottomDp = with(insetDensity) { (stableNavInsets?.bottom ?: 0).toDp() }

        if (failureMessage == null) {
            ReaderAutoReadingProgressBar(
                state = autoReadingState,
                isScrolling = resolvedScrolling,
                enabled = autoReadingPrefs.showProgressBar,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = stableStatusTopDp),
            )
        }

        // Floating Top Bar (mirrors iOS ReaderTopBar glass close button).
        AnimatedVisibility(
            visible = activeTrial == null && chromeVisible && failureMessage == null,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 3 },
            exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 3 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(top = stableTopDp, start = stableLeftDp, end = stableRightDp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val closeLabel = stringResource(R.string.action_close)
                BookdockGlassSurface(shape = CircleShape) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable(enabled = pendingManualTime == null, role = Role.Button, onClick = ::requestExit)
                            .semantics { contentDescription = closeLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (session.offlineMode) {
                        BookdockGlassSurface(shape = CircleShape) {
                            Text(
                                text = stringResource(R.string.reader_offline_badge),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }

                    val autoReadingActive = autoReadingState?.isActive == true
                    val canAutoRead = ready && !atBookEnd
                    val autoReadingLabel = stringResource(
                        if (autoReadingActive) R.string.reader_auto_reading_stop else R.string.reader_auto_reading,
                    )
                    val isBookmarked = bookmarkState.id != null
                    val bookmarkLabel = stringResource(
                        if (isBookmarked) R.string.reader_bookmark_remove else R.string.reader_bookmark_add,
                    )
                    val moreLabel = stringResource(R.string.more_actions)
                    val timerActionLabel = stringResource(
                        if (manualTimer != null) R.string.reader_timer_stop else R.string.reader_timer_start,
                    )
                    val orderedTopRight = chromePrefs.normalized().topRightOrder.filter { action ->
                        when (action) {
                            app.bookdock.android.model.ReaderTopRightAction.BOOKMARK -> annotationCommands.isSupported
                            app.bookdock.android.model.ReaderTopRightAction.AUTO_READING -> true
                            app.bookdock.android.model.ReaderTopRightAction.TIMER -> supportsTimer
                            app.bookdock.android.model.ReaderTopRightAction.SPEECH -> speechSession != null
                        }
                    }
                    val speechLabel = stringResource(
                        if (speechState.isActive) R.string.speech_stop_reading else R.string.speech_title,
                    )
                    val primaryTopAction = orderedTopRight.firstOrNull()
                    val overflowTopActions = orderedTopRight.drop(1)
                    val toggleBookmarkAction: () -> Unit = {
                        val nextReq = bookmarkRequestSeq + 1L
                        bookmarkRequestSeq = nextReq
                        // Optimistic guard: reject the reply when the bookmark state moved since the tap.
                        webViewRef?.requestBookmarkAction(nextReq, defaultBookmarkLabel, bookmarkState)
                    }
                    val toggleTimerAction: () -> Unit = {
                        if (manualTimer != null) stopManualTimer() else startManualTimer()
                    }
                    ReaderTopRightPill(
                        orderedTopRight = orderedTopRight,
                        ready = ready,
                        isBookmarked = isBookmarked,
                        bookmarkEnabled = ready && bookmarkState.canToggle && !annotationBusy,
                        bookmarkLabel = bookmarkLabel,
                        speechActive = speechState.isActive,
                        speechLabel = speechLabel,
                        autoReadingActive = autoReadingActive,
                        canAutoRead = canAutoRead,
                        autoReadingLabel = autoReadingLabel,
                        timerRunning = manualTimer != null,
                        timerActionLabel = timerActionLabel,
                        moreLabel = moreLabel,
                        menuExpanded = topMenuExpanded,
                        onMenuExpandedChange = { topMenuExpanded = it },
                        onToggleBookmark = toggleBookmarkAction,
                        onToggleSpeech = { speechSession?.toggleFromMenu() },
                        onToggleAutoReading = ::toggleAutoReadingFromMenu,
                        onToggleTimer = toggleTimerAction,
                    )
                }
            }
        }

        // Bottom Controls Stack: Retry Pill + History Pill + Floating Bottom Capsule.
        val bottomLiftExtra = (24.dp - stableNavBottomDp).coerceAtLeast(0.dp)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(
                    start = stableLeftDp,
                    end = stableRightDp,
                    bottom = stableBottomDp + 12.dp + bottomLiftExtra,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Floating retry capsule if chapter navigation failed and dialog was dismissed.
            if (navRetryAvailable && !navFailureDialog && failureMessage == null) {
                BookdockGlassSurface(shape = CircleShape) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { webViewRef?.retryNavigation() }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.action_retry),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                    }
                }
            }

            // Floating activity row: jump history pill (left) + auto-reading / manual timer capsules (right).
            // Mirrors iOS `chromeOverlay` pill row above ReaderBottomBar.
            val showChrome = activeTrial == null && chromeVisible && failureMessage == null
            val showHistoryPill = showChrome && !searchNavigatorVisible && (canGoBack || canGoForward)
            val activeAutoState = autoReadingState?.takeIf { it.isActive }
            val showAutoPillControl = showChrome && !searchNavigatorVisible && activeAutoState != null
            val showSpeechPillControl = showChrome && !searchNavigatorVisible && activeAutoState == null && speechState != app.bookdock.android.model.ReaderSpeechState.IDLE
            val showMediaOverlayPillControl = showChrome && !searchNavigatorVisible && activeAutoState == null && !showSpeechPillControl && mediaOverlayPlaybackState.isActive
            val showMediaOverlayIdleControl = showChrome && !searchNavigatorVisible && activeAutoState == null && !showSpeechPillControl && !mediaOverlayPlaybackState.isActive && ready && mediaOverlayState.available
            val timerPillEligible = supportsTimer && !searchNavigatorVisible &&
                failureMessage == null && (showTimerPill || manualTimer != null)
            val showTimerPillControl = showChrome && timerPillEligible
            if (showHistoryPill || showAutoPillControl || showSpeechPillControl || showMediaOverlayPillControl || showMediaOverlayIdleControl || showTimerPillControl) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showHistoryPill) {
                        val backLabel = stringResource(R.string.action_back)
                        val forwardLabel = stringResource(R.string.action_forward)
                        BookdockGlassSurface(shape = CircleShape) {
                            Row(
                                modifier = Modifier.height(36.dp).padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = canGoBack, role = Role.Button) {
                                            webViewRef?.navigateBack()
                                        }
                                        .semantics { contentDescription = backLabel },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                        contentDescription = null,
                                        tint = if (canGoBack) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                VerticalDivider(
                                    modifier = Modifier.height(16.dp),
                                    thickness = 0.5.dp,
                                    color = colors.hairline,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable(enabled = canGoForward, role = Role.Button) {
                                            webViewRef?.navigateForward()
                                        }
                                        .semantics { contentDescription = forwardLabel },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = if (canGoForward) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    AnimatedVisibility(
                        visible = showAutoPillControl || showSpeechPillControl || showMediaOverlayPillControl || showMediaOverlayIdleControl || showTimerPillControl,
                        enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                        exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { it / 2 },
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showAutoPillControl && activeAutoState != null) {
                                ReaderAutoReadingPill(
                                    state = activeAutoState,
                                    onTogglePause = ::performAutoReadingAction,
                                    onOpenSettings = { showAutoReadingSheet = true },
                                    onStop = { webViewRef?.stopAutoReading() },
                                )
                            } else if (showSpeechPillControl) {
                                ReaderSpeechPill(
                                    state = speechState,
                                    sleepTimer = sleepTimerState,
                                    onTogglePause = { speechSession?.handlePillToggle(speechState) },
                                    onOpenSettings = { speechSession?.sheetOpen = true },
                                    onStop = { speechSession?.controller?.stop() },
                                )
                            } else if (showMediaOverlayPillControl) {
                                ReaderMediaOverlayPill(
                                    state = mediaOverlayPlaybackState,
                                    sleepTimer = sleepTimerState,
                                    onTogglePause = { mediaOverlayController.toggle(mediaOverlayState) },
                                    onOpenSettings = { showMediaOverlaySheet = true },
                                    onStop = { mediaOverlayController.stop() },
                                )
                            } else if (showMediaOverlayIdleControl) {
                                ReaderCapsuleIconButton(
                                    icon = Icons.Outlined.Headphones,
                                    contentDescription = mediaOverlayState.label.ifEmpty {
                                        stringResource(R.string.reader_media_overlay_label)
                                    },
                                    onClick = { mediaOverlayController.startFromMetadata(mediaOverlayState) },
                                )
                            }
                            if (showTimerPillControl) {
                                ReaderTimerPill(
                                    timer = manualTimer,
                                    busy = false,
                                    onStartTimer = ::startManualTimer,
                                    onTogglePause = ::toggleManualTimerPause,
                                    onStopTimer = ::stopManualTimer,
                                )
                            }
                        }
                    }
                }
            }

            // Floating Search Result Navigation Bar (mirrors iOS ReaderSearchNavigationBar).
            if (activeTrial == null && searchNavigatorVisible && selectedSearchResultIndex != null && failureMessage == null) {
                val index = selectedSearchResultIndex
                val count = searchMatches.size
                val prevLabel = stringResource(R.string.reader_search_prev)
                val nextLabel = stringResource(R.string.reader_search_next)
                val resultsLabel = stringResource(R.string.reader_search_results)
                val closeLabel = stringResource(R.string.reader_search_close)
                BookdockGlassSurface(shape = CircleShape) {
                    Row(
                        modifier = Modifier.height(36.dp).padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 36.dp)
                                .clip(CircleShape)
                                .clickable(enabled = count > 1 && !searchNavigationPending, role = Role.Button) {
                                    val target = searchMatches[(index - 1 + count) % count]
                                    selectSearchMatch(target, false)
                                }
                                .semantics { contentDescription = prevLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                contentDescription = null,
                                tint = if (count > 1 && !searchNavigationPending) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .height(36.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    contentsTab = ReaderContentsTab.SEARCH
                                    showContentsSheet = true
                                }
                                .padding(horizontal = 8.dp)
                                .semantics { contentDescription = resultsLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${index + 1}/$count",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 36.dp)
                                .clip(CircleShape)
                                .clickable(enabled = count > 1 && !searchNavigationPending, role = Role.Button) {
                                    val target = searchMatches[(index + 1) % count]
                                    selectSearchMatch(target, false)
                                }
                                .semantics { contentDescription = nextLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint = if (count > 1 && !searchNavigationPending) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        VerticalDivider(
                            modifier = Modifier.height(16.dp).padding(horizontal = 2.dp),
                            thickness = 0.5.dp,
                            color = colors.hairline,
                        )
                        Box(
                            modifier = Modifier
                                .size(width = 34.dp, height = 36.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { invalidateSearch() }
                                .semantics { contentDescription = closeLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }

            // Floating Bottom Glass Capsule (Contents + Typography/Theme).
            AnimatedVisibility(
                visible = activeTrial == null && chromeVisible && !searchNavigatorVisible && failureMessage == null,
                enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { it / 2 },
            ) {
                val contentsLabel = stringResource(R.string.reader_contents)
                val layoutLabel = stringResource(R.string.reader_layout)
                BookdockGlassSurface(
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(CircleShape)
                                .clickable(enabled = ready, role = Role.Button) {
                                    contentsTab = ReaderContentsTab.CONTENTS
                                    showContentsSheet = true
                                }
                                .semantics { contentDescription = contentsLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.FormatListBulleted,
                                contentDescription = null,
                                tint = if (ready) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                                modifier = Modifier.size(21.dp),
                            )
                        }

                        if (annotationCommands.isSupported && app.bookdock.android.model.ReaderOptionalBottomTab.NOTES !in chromePrefs.hiddenBottomTabs) {
                            val notesLabel = stringResource(R.string.notes_title)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) {
                                        editorError = null
                                        showNotesSheet = true
                                    }
                                    .semantics { contentDescription = notesLabel },
                                contentAlignment = Alignment.Center,
                            ) {
                                HighlighterGlyph(
                                    color = colors.ink,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        if (annotationCommands.isSupported && app.bookdock.android.model.ReaderOptionalBottomTab.DATA !in chromePrefs.hiddenBottomTabs) {
                            val dataLabel = stringResource(R.string.reader_data_tab)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) {
                                        showDataSheet = true
                                    }
                                    .semantics { contentDescription = dataLabel },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.BarChart,
                                    contentDescription = null,
                                    tint = colors.ink,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }

                        if (aiHost != null && app.bookdock.android.model.ReaderOptionalBottomTab.AI !in chromePrefs.hiddenBottomTabs) {
                            val aiLabel = stringResource(R.string.reader_toolbar_tab_ai)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) {
                                        preparedAiStore(null)
                                        showAiSheet = true
                                    }
                                    .semantics { contentDescription = aiLabel },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    tint = colors.ink,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    showAppearanceSheet = true
                                }
                                .semantics { contentDescription = layoutLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.TextFields,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                }
            }
        }

        // Low-interference collapsed playback capsule when reading chrome is hidden and audio is active.
        val showCollapsedPlaybackCapsule = failureMessage == null && ready &&
            activeTrial == null && !chromeVisible && !searchNavigatorVisible &&
            (speechState.isActive || mediaOverlayPlaybackState.isActive)
        if (showCollapsedPlaybackCapsule) {
            val isMediaOverlayActive = mediaOverlayPlaybackState.isActive
            ReaderPlaybackCollapsedCapsule(
                isPlaying = if (isMediaOverlayActive) {
                    mediaOverlayPlaybackState.status == app.bookdock.android.model.MediaOverlayPlaybackStatus.PLAYING
                } else {
                    speechState == app.bookdock.android.model.ReaderSpeechState.PLAYING
                },
                isLoading = if (isMediaOverlayActive) {
                    mediaOverlayPlaybackState.status == app.bookdock.android.model.MediaOverlayPlaybackStatus.LOADING
                } else {
                    speechState == app.bookdock.android.model.ReaderSpeechState.PREPARING
                },
                isMediaOverlay = isMediaOverlayActive,
                sleepTimer = sleepTimerState,
                onTogglePause = {
                    if (isMediaOverlayActive) {
                        mediaOverlayController.toggle(mediaOverlayState)
                    } else {
                        speechSession?.handlePillToggle(speechState)
                    }
                },
                onOpenSheet = {
                    if (isMediaOverlayActive) {
                        showMediaOverlaySheet = true
                    } else {
                        speechSession?.sheetOpen = true
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = stableRightDp + 16.dp, bottom = stableBottomDp + bottomLiftExtra + 12.dp),
            )
        }
        val currentIdeaHit = activeIdeaHit
        if (currentIdeaHit != null && failureMessage == null && !showContentsSheet && !showAppearanceSheet && !showNotesSheet && !showDataSheet && !showAiSheet) {
            val ownNotesById = remember(marks) {
                buildMap {
                     for (mark in marks.filter { it.type == ReaderMarkType.NOTE }) {
                         put(mark.id, mark)
                         mark.clientId?.let { put(it, mark) }
                     }
                 }
            }
            val popoverItems = remember(currentIdeaHit, ownNotesById, sharedIdeas, visibleIdeas) {
                currentIdeaHit.ideas.mapNotNull { hit ->
                    val mark = ownNotesById[hit.id] ?: visibleIdeas.find { it.mark.id == hit.id }?.mark ?: return@mapNotNull null
                    ReaderIdeaPopoverItem(
                        id = mark.id,
                        mark = mark,
                        cfi = hit.cfi,
                        rect = hit.rect,
                        remote = sharedIdeas.find { it.mark.id == mark.id },
                    )
                }
            }
            val overlappingHighlight = remember(currentIdeaHit, marks) {
                currentIdeaHit.highlights.firstNotNullOfOrNull { hit ->
                    marks.firstOrNull { it.id == hit.id && it.type == ReaderMarkType.HIGHLIGHT }
                        ?.let { ReaderOverlappingHighlightShortcut(it, hit) }
                }
            }
            ReaderIdeaPopover(
                imageStore = imageStore,
                onShare = startShare,
                onWriteOwn = writeOwn,
                items = popoverItems,
                overlappingHighlight = overlappingHighlight,
                onFocusItem = { focused ->
                    webViewRef?.setFocusedAnnotation(focused.cfi, isFriend = !focused.own)
                },
                onEdit = { mark ->
                    editorError = null
                    if (wideEditor) editingIdeaId = mark.clientId ?: mark.id
                    else writeOwn(popoverItems.first { it.mark.id == mark.id })
                },
                editingId = editingIdeaId,
                sharing = ideaSharing,
                saving = annotationBusy,
                editError = editorError,
                onInlineSave = { mark, text, visibility, draft ->
                    mutateAnnotation(
                        editing = true,
                        write = {
                            draft.persist {
                                annotationCommands.saveMark(
                                    mark.copy(note = text, images = draft.images, visibility = visibility ?: mark.visibility),
                                    creating = false,
                                )
                            }
                        },
                        onSaved = { editingIdeaId = null },
                    )
                },
                onCancelEdit = {
                    editingIdeaId = null
                    editorError = null
                },
                onDelete = { mark ->
                    activeIdeaHit = null
                    webViewRef?.setFocusedAnnotation(null)
                    requestDeleteMark(mark)
                },
                onOpenDetail = { item ->
                    activeIdeaHit = null
                    viewingIdeaDetail = item
                },
                onOpenAllList = { list ->
                    activeIdeaHit = null
                    viewingIdeaList = list
                },
                onSelectHighlight = { shortcut ->
                    activeIdeaHit = null
                    webViewRef?.setFocusedAnnotation(null)
                    activeSelection = ReaderSelectionEvent(
                        cfi = shortcut.hit.cfi,
                        text = shortcut.hit.text,
                        chapter = currentIdeaHit.chapter,
                        rect = shortcut.hit.rect,
                        geometry = null,
                        spineHref = shortcut.hit.spineHref,
                        textOffset = shortcut.hit.textOffset,
                        annotationId = shortcut.mark.id,
                    )
                },
            )
            LaunchedEffect(popoverItems.size, currentIdeaHit) {
                if (popoverItems.isEmpty()) {
                    activeIdeaHit = null
                    webViewRef?.setFocusedAnnotation(null)
                } else if (popoverItems.size >= 4) {
                    activeIdeaHit = null
                    viewingIdeaList = popoverItems
                }
            }
        }

        val currentSel = activeSelection
        if (currentSel != null && failureMessage == null && !showContentsSheet && !showAppearanceSheet && !showNotesSheet && !showDataSheet && !showAiSheet) {
            val selectedSearchTerm = currentSel.text.trim()
            ReaderSelectionToolbar(
                onShare = {
                    startShare(existingSelectionMark ?: ReaderMark("", ReaderMarkType.HIGHLIGHT,
                        text = currentSel.text, chapter = currentSel.chapter))
                },
                selection = currentSel,
                existingMark = existingSelectionMark,
                highlightMemory = highlightMemory,
                canSearch = ready && selectedSearchTerm.isNotEmpty(),
                selectionPrefs = selectionPrefs,
                onHighlight = { style, color ->
                    val existing = existingSelectionMark
                    val mark = existing?.copy(style = style.rawValue, color = color.rawValue) ?: ReaderMark(
                        id = UUID.randomUUID().toString(),
                        type = ReaderMarkType.HIGHLIGHT,
                        cfiRange = currentSel.cfi,
                        text = currentSel.text,
                        chapter = currentSel.chapter,
                        chapterHref = currentSel.chapterHref,
                        style = style.rawValue,
                        color = color.rawValue,
                        revisionId = session.content.revisionId,
                    )
                    mutateAnnotation(
                        write = { annotationCommands.saveMark(mark, creating = existing == null) },
                        onSaved = {
                            val nextMemory = highlightMemory.remember(style, color)
                            highlightMemory = nextMemory
                            saveHighlightMemory(nextMemory)
                            if (existing == null) webViewRef?.clearSelection()
                        },
                    )
                },
                onNote = {
                    val existingNote = existingSelectionMark?.takeIf { it.type == ReaderMarkType.NOTE }
                        ?: marks.firstOrNull {
                            it.type == ReaderMarkType.NOTE && it.navigation(session.content.revisionId) == currentSel.cfi
                        }
                    val overlapping = existingSelectionMark?.takeIf { it.type == ReaderMarkType.HIGHLIGHT }?.let { hl ->
                        listOf(
                            ReaderAnnotationHit(
                                id = hl.id,
                                cfi = currentSel.cfi,
                                text = currentSel.text,
                                rect = currentSel.geometry?.focusRect ?: currentSel.rect,
                                spineHref = currentSel.spineHref,
                                textOffset = currentSel.textOffset,
                            ),
                        )
                    }.orEmpty()
                    editorError = null
                    noteDraft = NoteDraft(
                        selection = currentSel,
                        existing = existingNote,
                        initialText = existingNote?.note.orEmpty(),
                        popoverRect = currentSel.geometry?.focusRect ?: currentSel.rect,
                        overlappingHighlights = overlapping,
                    )
                    activeSelection = null
                    webViewRef?.clearSelection()
                },
                onCopy = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Bookdock", currentSel.text))
                    activeSelection = null
                    webViewRef?.clearSelection()
                    toastMessage = copiedText
                },
                onDictionary = if (lookupHost != null && selectedSearchTerm.isNotEmpty()) {
                    {
                        dictionaryTarget = currentSel.text
                        activeSelection = null
                    }
                } else null,
                onTranslate = if (lookupHost != null && selectedSearchTerm.isNotEmpty()) {
                    {
                        translationTarget = currentSel.text
                        activeSelection = null
                    }
                } else null,
                onSpeak = if (speechSession != null) {
                    {
                        val cfi = currentSel.cfi
                        activeSelection = null
                        webViewRef?.clearSelection()
                        speechSession.startFromSelection(cfi)
                    }
                } else null,
                onSearch = {
                    activeSelection = null
                    webViewRef?.clearSelection()
                    searchQuery = selectedSearchTerm
                    submitSearch(selectedSearchTerm)
                    contentsTab = ReaderContentsTab.SEARCH
                    showContentsSheet = true
                },
                onAi = if (aiHost != null && selectedSearchTerm.isNotEmpty()) {
                    {
                        val sel = AttachedAiSelection(
                            cfi = currentSel.cfi,
                            text = currentSel.text,
                            chapter = currentSel.chapter,
                            spineHref = currentSel.spineHref,
                        )
                        activeSelection = null
                        webViewRef?.clearSelection()
                        preparedAiStore(sel)
                        showAiSheet = true
                    }
                } else null,
                onReplace = if (supportsReplacements && ready && selectedSearchTerm.isNotEmpty()) {
                    {
                        selectionReplacementTarget = currentSel
                        activeSelection = null
                        webViewRef?.clearSelection()
                    }
                } else null,
                onDelete = existingSelectionMark?.let { target ->
                    {
                        activeSelection = null
                        webViewRef?.clearSelection()
                        requestDeleteMark(target)
                    }
                },
            )
        }

        toastMessage?.let { message ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = 64.dp),
            ) {
                val toastStyle = when {
                    message.contains("失败") || message.contains("错误") || message.contains("无法") ||
                        message.contains("failed", ignoreCase = true) || message.contains("error", ignoreCase = true) ->
                        app.bookdock.android.ui.components.BookdockToastStyle.ERROR
                    message == deletedText || message == copiedText || message == readerImageSavedText ->
                        app.bookdock.android.ui.components.BookdockToastStyle.SUCCESS
                    else -> app.bookdock.android.ui.components.BookdockToastStyle.INFO
                }
                BookdockToastBanner(
                    message = message,
                    style = toastStyle,
                    actionLabel = if (toastUndoAction != null) undoLabel else null,
                    actionIcon = Icons.AutoMirrored.Outlined.Undo,
                    onAction = { toastUndoAction?.invoke() },
                    onDismiss = {
                        toastMessage = null
                        toastUndoAction = null
                    },
                )
            }
        }
    }

    ReaderOverlaysHost {
    activeMediaRequest?.let { request ->
        ReaderVideoPlayer(
            request = request,
            onDismiss = { activeMediaRequest = null },
        )
    }
    viewingImage?.let { image ->
        val fileName = app.bookdock.android.ui.components.ReaderImageExportUtils.formatImageFileName(
            bookTitle = session.title,
            alt = image.alt,
            title = image.title,
            sectionIndex = image.sectionIndex,
            mimeType = image.mimeType,
        )
        app.bookdock.android.ui.components.BookdockImageViewerDialog(
            imageBytes = image.bytes,
            mimeType = image.mimeType,
            caption = image.caption,
            suggestedFileName = fileName,
            onShowToast = { msg -> toastMessage = msg },
            onDismiss = { viewingImage = null },
        )
    }
    imageContextMenuTarget?.let { target ->
        val fileName = app.bookdock.android.ui.components.ReaderImageExportUtils.formatImageFileName(
            bookTitle = session.title,
            alt = target.alt,
            title = target.title,
            sectionIndex = target.sectionIndex,
            mimeType = target.mimeType,
        )
        app.bookdock.android.ui.components.BookdockDialog(
            onDismissRequest = { imageContextMenuTarget = null },
            title = target.caption ?: stringResource(R.string.reader_image_title),
        ) {
            app.bookdock.android.ui.components.BookdockDialogAction(
                text = stringResource(R.string.reader_image_view),
                emphasized = true,
                onClick = {
                    imageContextMenuTarget = null
                    chromeVisible = false
                    viewingImage = target
                },
            )
            androidx.compose.material3.HorizontalDivider(thickness = 0.5.dp, color = BookdockTheme.colors.hairline)
            app.bookdock.android.ui.components.BookdockDialogAction(
                text = stringResource(R.string.reader_image_save),
                onClick = {
                    imageContextMenuTarget = null
                    pendingSaveImage = target
                    imageSaveLauncher.launch(fileName)
                },
            )
            androidx.compose.material3.HorizontalDivider(thickness = 0.5.dp, color = BookdockTheme.colors.hairline)
            app.bookdock.android.ui.components.BookdockDialogAction(
                text = stringResource(R.string.reader_image_share),
                onClick = {
                    imageContextMenuTarget = null
                    coroutineScope.launch {
                        val file = withContext(Dispatchers.IO) {
                            runCatching {
                                app.bookdock.android.ui.components.ReaderImageExportUtils.writeTempShareFile(
                                    context,
                                    target.bytes,
                                    fileName,
                                )
                            }.getOrNull()
                        }
                        if (file != null) {
                            app.bookdock.android.ui.components.ReaderImageExportUtils.shareImageFile(
                                context,
                                file,
                                target.mimeType,
                            )
                        } else {
                            toastMessage = readerImageSaveFailedText
                        }
                    }
                },
            )
            androidx.compose.material3.HorizontalDivider(thickness = 0.5.dp, color = BookdockTheme.colors.hairline)
            app.bookdock.android.ui.components.BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { imageContextMenuTarget = null },
            )
        }
    }
    if (showContentsSheet) {
        ReaderContentsSheet(
            title = session.title,
            author = session.author,
            format = session.format,
            paletteSeed = session.paletteSeed,
            customPaletteId = session.customPaletteId,
            coverBytes = coverBytes,
            coverIdentity = session.coverItem?.coverIdentity(
                (session.content as? ReadingContent.Server)?.account?.scopeKey,
            ),
            progressFraction = currentFraction,
            chapters = chapters,
            currentChapterHref = currentChapterHref,
            currentChapterTitle = currentChapterTitle,
            tocState = tocState,
            tab = contentsTab,
            onTabChange = { contentsTab = it },
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            lastSubmittedQuery = lastSubmittedQuery,
            searchMatches = searchMatches,
            searching = searching,
            searchProgress = searchProgress,
            searchFailed = searchFailed,
            searchOffline = searchOffline,
            searchTruncated = searchTruncated,
            selectedMatchId = selectedSearchMatchId,
            searchHistory = searchHistory,
            onSearchSubmit = submitSearch,
            onInvalidateSearch = invalidateSearch,
            onClearSearchHistory = {
                searchHistory = emptyList()
                saveSearchHistory(session.content.bookKey, emptyList())
                webViewRef?.clearSearchHistory()
            },
            onDeleteSearchHistoryItem = { term ->
                val updated = searchHistory.filter { it != term }
                searchHistory = updated
                saveSearchHistory(session.content.bookKey, updated)
                webViewRef?.setSearchHistory(updated)
            },
            onSelectChapter = { chapter ->
                searchNavigatorVisible = false
                showContentsSheet = false
                chromeVisible = false
                webViewRef?.goToChapter(chapter.href)
            },
            onSelectMatch = { match ->
                showContentsSheet = false
                selectSearchMatch(match, true)
            },
            onDismiss = { showContentsSheet = false },
        )
    }

    if (showAppearanceSheet) {
        ReaderAppearanceSheet(
            config = resolvedAppearance,
            isFixedLayout = fixedLayout,
            isReflowableEpub = !fixedLayout && session.format != "txt",
            gutterPaddingLimit = gutterPaddingLimit,
            brightness = brightness,
            onBrightnessChange = { next ->
                brightness = next
                activity?.window?.let { win ->
                    val lp = win.attributes
                    lp.screenBrightness = next.coerceIn(0.05f, 1.0f)
                    win.attributes = lp
                }
            },
            onUpdateConfig = { transform ->
                val before = resolvedAppearance
                val next = transform(before)
                resolvedAppearance = next
                onUpdateAppearance(session.generation, before, next)
            },
            themeSource = themeSource,
            themeState = resolvedThemeState ?: ResolvedReaderThemeState.fallback(resolvedAppearance, systemDark),
            fontController = fontController,
            themeController = themeController,
            unavailableFontIds = unavailableFontIds,
            onSetCss = { mode, cssId ->
                val book = themeSource.bookSettings?.let { runCatching { JSONObject(it) }.getOrNull() }
                val forBook = book?.optJSONObject(ReaderOverrideGroup.THEME.key) != null
                webViewRef?.takeIf { ready }?.resolveAppearancePatch(
                    themeSource, systemDark, "css", cssId, forBook, mode = mode.rawValue,
                )
            },
            onToggleHighlight = { ruleId ->
                val book = themeSource.bookSettings?.let { runCatching { JSONObject(it) }.getOrNull() }
                val forBook = book?.optJSONObject(ReaderOverrideGroup.THEME.key) != null
                webViewRef?.takeIf { ready }?.resolveAppearancePatch(
                    themeSource, systemDark, "highlight", ruleId, forBook,
                )
            },
            onStartTrial = { request -> startTrial(request) },
            onRetryFont = { transformRemount++ },
            automaticTimerEnabled = automaticTimerEnabled,
            onAutomaticTimerChange = onAutomaticTimerChange,
            chromePrefs = chromePrefs,
            selectionPrefs = selectionPrefs,
            onChromePrefsChange = { next ->
                onChromePrefsChange(next)
                onShowTimerPillChange(next.showTimerPill)
            },
            onSelectionPrefsChange = onSelectionPrefsChange,
            singleHandMode = singleHandMode,
            onSingleHandModeChange = onSingleHandModeChange,
            portraitLock = portraitLock,
            onPortraitLockChange = onPortraitLockChange,
            replacementsContent = if (supportsReplacements && rulesStore != null) {
                { onBack ->
                    LaunchedEffect(session.generation, connectedAccount) {
                        refreshReplacementList(triggerRemount = false)
                    }
                    ReaderBookReplacementsContent(
                        bookId = replacementBookId,
                        isServerBook = session.content is ReadingContent.Server,
                        rules = replacementRules,
                        chapters = chapters,
                        matchCounts = replacementMatchCounts,
                        readerReady = ready,
                        canEditBookRules = true,
                        canPublishToInstance = connectedAccount != null && isOwner,
                        onToggleOverride = { rule, desired ->
                            val server = connectedAccount?.let(serverForSession)
                            if (session.content is ReadingContent.Device) {
                                withContext(Dispatchers.IO) {
                                    rulesStore.editDeviceRules { current ->
                                        val currentBook = current.overrides[session.content.bookKey].orEmpty()
                                        val nextBook = if (desired == null) currentBook - rule.id else currentBook + (rule.id to desired)
                                        val nextOverrides = if (nextBook.isEmpty()) current.overrides - session.content.bookKey else current.overrides + (session.content.bookKey to nextBook)
                                        current.copy(overrides = nextOverrides)
                                    }
                                }
                            } else if (server != null) {
                                server.setReplacementOverride(rule.id, replacementBookId, desired)
                            }
                            refreshReplacementList(triggerRemount = true)
                        },
                        onToggleBookRule = { rule, enabled ->
                            val server = connectedAccount?.let(serverForSession)
                            if (session.content is ReadingContent.Device) {
                                withContext(Dispatchers.IO) {
                                    rulesStore.editDeviceRules { current ->
                                        current.copy(
                                            replacements = current.replacements.map {
                                                if (it.id == rule.id) it.copy(enabled = enabled) else it
                                            },
                                        )
                                    }
                                }
                            } else if (server != null) {
                                server.updateReplacementRule(rule.id, JSONObject().put("enabled", enabled))
                            }
                            refreshReplacementList(triggerRemount = true)
                        },
                        onSaveRule = { existing, draft -> saveReplacementDraft(existing, draft, selection = null) },
                        onDeleteRule = { rule ->
                            val server = connectedAccount?.let(serverForSession)
                            if (session.content is ReadingContent.Device && rule.mine == null) {
                                withContext(Dispatchers.IO) {
                                    rulesStore.editDeviceRules { current ->
                                        current.copy(replacements = current.replacements.filterNot { it.id == rule.id })
                                    }
                                }
                            } else if (server != null) {
                                server.deleteReplacementRule(rule.id)
                            }
                            refreshReplacementList(triggerRemount = true)
                        },
                        onJumpToPoint = { href, textOffset, replacement ->
                            showAppearanceSheet = false
                            webViewRef?.jumpToReplacement(href, textOffset, replacement)
                        },
                        onLoadCounts = { loadReplacementMatchCounts() },
                        onBack = onBack,
                    )
                }
            } else null,
            replacementCount = replacementRules.count {
                it.isEffectivelyEnabled && (it.matchType != "point" || it.locationAvailable != false)
            },
            onSelectTheme = { themeId ->
                val book = themeSource.bookSettings?.let { runCatching { JSONObject(it) }.getOrNull() }
                val forBook = book?.optJSONObject(ReaderOverrideGroup.THEME.key) != null
                val wv = webViewRef
                if (wv != null && ready) {
                    wv.resolveAppearancePatch(themeSource, systemDark, "theme", themeId, forBook)
                } else {
                    val dark = when (resolvedAppearance.themeMode) {
                        app.bookdock.android.model.ThemeMode.SYSTEM -> systemDark
                        app.bookdock.android.model.ThemeMode.LIGHT -> false
                        app.bookdock.android.model.ThemeMode.DARK -> true
                    }
                    val before = resolvedAppearance
                    val next = if (dark) before.copy(darkThemeId = themeId) else before.copy(lightThemeId = themeId)
                    resolvedAppearance = next
                    onUpdateAppearance(session.generation, before, next)
                }
            },
            onSelectPalette = { paletteId ->
                val book = themeSource.bookSettings?.let { runCatching { JSONObject(it) }.getOrNull() }
                val forBook = book?.optJSONObject(ReaderOverrideGroup.THEME.key) != null
                webViewRef?.takeIf { ready }?.resolveAppearancePatch(themeSource, systemDark, "palette", paletteId, forBook)
            },
            onSelectPreset = { onSelectPreset(session.generation, it) },
            onCreatePreset = presetSnapshot?.let { snapshot ->
                { name -> onCreatePreset(session.generation, name, snapshot) }
            },
            onDeletePreset = { onDeletePreset(session.generation, it) },
            onSetBookOverride = { group, enabled -> onSetBookOverride(session.generation, group, enabled) },
            onDismiss = { showAppearanceSheet = false },
        )
    }

    // Reopen theme editor when returning from trial mode, preserving nested parent & saved components.
    val resumed = resumeTrial
    if (resumed != null && themeController != null) {
        val currentThemeState = resolvedThemeState ?: ResolvedReaderThemeState.fallback(resolvedAppearance, systemDark)
        val dismissResumed = {
            val latest = resumeTrial ?: resumed
            val parent = latest.parent
            resumeTrial = if (parent != null) {
                app.bookdock.android.model.ReaderTrial(
                    draft = app.bookdock.android.model.ReaderComponentDraft.Definition(parent),
                    saved = latest.saved,
                )
            } else {
                showAppearanceSheet = true
                null
            }
        }
        val recordComponent: (app.bookdock.android.model.ReaderComponentDraft) -> Unit = { component ->
            val latest = resumeTrial ?: resumed
            val parent = latest.parent
            if (parent != null) {
                val updatedSaved = latest.saved.toMutableList()
                val updatedParent = parent.recordSavedComponent(component, updatedSaved)
                resumeTrial = latest.copy(parent = updatedParent, saved = updatedSaved)
            }
        }
        key(resumed.id) {
            when (val draft = resumed.draft) {
                is app.bookdock.android.model.ReaderComponentDraft.Palette -> ReaderPaletteEditorSheet(
                    initial = draft.draft,
                    controller = themeController,
                    onDismiss = dismissResumed,
                    onStartTrial = { req -> startTrial(req.copy(parent = resumed.parent, saved = resumed.saved)) },
                    onSave = { saved ->
                        themeController.onSavePalette(saved)
                        recordComponent(app.bookdock.android.model.ReaderComponentDraft.Palette(saved))
                    },
                )
                is app.bookdock.android.model.ReaderComponentDraft.Css -> ReaderCssEditorSheet(
                    initial = draft.draft,
                    controller = themeController,
                    initialCursorStart = resumed.cursorStart,
                    initialCursorEnd = resumed.cursorEnd,
                    onDismiss = dismissResumed,
                    onStartTrial = { req -> startTrial(req.copy(parent = resumed.parent, saved = resumed.saved)) },
                    onSave = { saved ->
                        themeController.onSaveCssCard(saved)
                        recordComponent(app.bookdock.android.model.ReaderComponentDraft.Css(saved))
                    },
                )
                is app.bookdock.android.model.ReaderComponentDraft.Definition -> ReaderDefinitionEditorSheet(
                    initial = draft.definition,
                    themeState = currentThemeState,
                    controller = themeController,
                    initialSavedComponents = if (resumed.parent == null) resumed.saved else emptyList(),
                    onDismiss = dismissResumed,
                    onStartTrial = { req -> startTrial(req.copy(parent = resumed.parent, saved = req.saved)) },
                    onSave = { saved ->
                        themeController.onSaveDefinition(saved)
                        recordComponent(app.bookdock.android.model.ReaderComponentDraft.Definition(saved))
                    },
                )
            }
        }
    }

    val pendingSession = pendingManualTime
    if (pendingSession != null && !showNotesSheet) {
        ArchiveTimeFormSheet(
            mode = ArchiveTimeFormMode.ManualConfirm(
                session = pendingSession,
                onSave = { adjusted ->
                    onCommitManualReadingTime(session.content, adjusted, pendingSession).onSuccess {
                        timerPrefs.removeManualDraft(pendingSession.id)
                        manualTimer = null
                        if (endOfBookFinishAfterSave) {
                            endOfBookFinishAfterSave = false
                            performFinishReading()
                        }
                    }
                },
                onDiscard = {
                    timerPrefs.removeManualDraft(pendingSession.id)
                    manualTimer = null
                    pendingManualTime = null
                    endOfBookFinishAfterSave = false
                },
            ),
            loadChapters = onLoadReaderChapters,
            onDismiss = {
                pendingManualTime = null
                endOfBookFinishAfterSave = false
            },
        )
    }

    if (showNotesSheet) {
        ReaderNotesSheet(
            imageStore = imageStore,
            onShareMark = startShare,
            bookTitle = session.title,
            marks = marks,
            marksConfirmed = marksConfirmed,
            loadFailed = marksLoadFailed,
            onRetryLoad = { retryMarks++ },
            isServerBook = session.content is ReadingContent.Server,
            mutationBusy = annotationBusy,
            mutationError = if (renamingBookmark == null) editorError else null,
            revisionId = session.content.revisionId,
            chapters = chapters,
            initialSort = noteSort,
            onSortChange = { next ->
                noteSort = next
                saveNoteSort(next)
            },
            onJump = { cfi ->
                searchNavigatorVisible = false
                chromeVisible = false
                webViewRef?.goToChapter(cfi)
            },
            onJumpUnavailable = {
                editorError = jumpUnavailableText
            },
            onOpenIdeaDetail = { mark ->
                showNotesSheet = false
                val cfi = mark.navigation(session.content.revisionId)
                viewingIdeaDetail = ReaderIdeaPopoverItem(
                    id = mark.id,
                    mark = mark,
                    cfi = cfi.orEmpty(),
                    rect = null,
                    remote = sharedIdeas.firstOrNull { it.mark.id == mark.id },
                    fromNotesList = true,
                )
            },
            onEditMark = { mark ->
                if (mark.type == ReaderMarkType.BOOKMARK) {
                    editorError = null
                    bookmarkNameDraft = mark.bookmarkText.title.orEmpty()
                    renamingBookmark = mark
                } else if (mark.type == ReaderMarkType.NOTE) {
                    showNotesSheet = false
                    editorError = null
                    noteDraft = NoteDraft(
                        selection = null,
                        existing = mark,
                        initialText = mark.note.orEmpty(),
                    )
                }
            },
            onDeleteMark = requestDeleteMark,
            onBatchDelete = { targets, onCommitted ->
                mutateAnnotation(
                    editing = true,
                    write = { annotationCommands.deleteBatch(targets.map { it.id }.toSet()) },
                    onSaved = {
                        onCommitted()
                        toastMessage = deletedText
                    },
                )
            },
            onCopied = { toastMessage = copiedText },
            formatExport = { payload, format, language ->
                if (format == NotesExportFormat.JSON) withContext(Dispatchers.IO) { payload.toString(2) }
                else checkNotNull(webViewRef).formatNotesExport(payload, format.name.lowercase(), language)
            },
            onDismiss = { showNotesSheet = false },
        )
    }

    ReaderToolOverlays(
        showDataSheet = showDataSheet,
        fraction = currentFraction ?: session.resumeProgress?.fraction,
        readerDataInitialReadStatus = readerDataInitialReadStatus,
        readerDataDetail = readerDataDetail,
        readerDataLoading = readerDataLoading,
        readerDataError = readerDataError,
        readerDataCanMutate = readerDataCanMutate,
        readerDataSessionsLoadingMore = readerDataSessionsLoadingMore,
        onLoadReaderData = onLoadReaderData,
        onLoadMoreReaderDataSessions = onLoadMoreReaderDataSessions,
        onAddReaderDataTime = onAddReaderDataTime,
        onUpdateReaderDataSession = onUpdateReaderDataSession,
        onLoadReaderChapters = onLoadReaderChapters,
        onDeleteReaderDataSession = onDeleteReaderDataSession,
        onUpdateReaderDataCompletion = onUpdateReaderDataCompletion,
        onDeleteReaderDataCompletion = onDeleteReaderDataCompletion,
        onDismissData = { showDataSheet = false },
        speechSession = speechSession,
        server = connectedAccount?.let(serverForSession),
        isOwner = isOwner,
        onHideChrome = { chromeVisible = false },
        showAutoReadingSheet = showAutoReadingSheet,
        resolvedScrolling = resolvedScrolling,
        autoReadingState = autoReadingState,
        autoReadingPrefs = autoReadingPrefs,
        onAutoReadingPrefsChange = { next ->
            autoReadingPrefs = next
            saveAutoReadingPreferences(next)
        },
        onBeginAutoReading = ::beginAutoReading,
        onPauseAutoReading = { webViewRef?.pauseAutoReading() },
        onStopAutoReading = { webViewRef?.stopAutoReading() },
        onConfigureAutoReading = { mode, speed ->
            if (autoReadingState?.isActive == true) {
                webViewRef?.configureAutoReading(mode, speed)
            }
        },
        onDismissAutoReading = { showAutoReadingSheet = false },
        navFailureDialog = navFailureDialog,
        onDismissNavFailure = { navFailureDialog = false },
        onRetryNav = {
            navFailureDialog = false
            webViewRef?.retryNavigation()
        },
    )

    val endOfBookReviewUploader = endOfBookHost.uploadReviewImage
    endOfBookReviewMode?.let { mode ->
        BookReviewEditorSheet(
            mode = mode,
            onSave = { draft ->
                endOfBookHost.saveReview(mode, draft).onSuccess {
                    endOfBookReviewMode = null
                    endOfBookReloadSeq++
                    if (showDataSheet) onLoadReaderData(true)
                }
            },
            onUploadImage = if (mode is ReviewEditorMode.Server && endOfBookReviewUploader != null) {
                { draftId, targetId, file, fileName, mimeType ->
                    endOfBookReviewUploader(mode.bookVersionId, draftId, targetId, file, fileName, mimeType)
                }
            } else null,
            onCancelDraft = endOfBookHost.cancelReviewImageDraft,
            loadContentImage = endOfBookHost.loadContentImage,
            onDismiss = { endOfBookReviewMode = null },
        )
    }

    if (showMediaOverlaySheet) {
        ReaderMediaOverlaySheet(
            state = mediaOverlayPlaybackState,
            sleepTimer = sleepTimerState,
            onTogglePlay = { mediaOverlayController.toggle(mediaOverlayState) },
            onSeek = { mediaOverlayController.seekTo(it) },
            onPrevious = { mediaOverlayController.previous() },
            onNext = { mediaOverlayController.next() },
            onRateChange = { mediaOverlayController.setRate(it) },
            onStop = { mediaOverlayController.stop() },
            onSelectSleepMinutes = { sleepTimer.setMinutes(it) },
            onSelectSleepChapters = { sleepTimer.setChapters(it) },
            onCancelSleepTimer = { sleepTimer.cancel() },
            onDismiss = { showMediaOverlaySheet = false },
        )
    }

    viewingIdeaDetail?.let { item ->
        val jumpCfi = if (item.fromNotesList) {
            item.cfi.takeIf { it.isNotBlank() } ?: item.mark.navigation(session.content.revisionId)
        } else null
        ReaderIdeaDetailSheet(
            item = item,
            imageStore = imageStore,
            content = remoteContent,
            offline = session.offlineMode,
            onShare = startShare,
            onJumpToSource = if (jumpCfi != null) {
                {
                    viewingIdeaDetail = null
                    searchNavigatorVisible = false
                    chromeVisible = false
                    webViewRef?.goToChapter(jumpCfi)
                }
            } else null,
            onOpenAuthor = onOpenAuthor?.let { open ->
                { author ->
                    viewingIdeaDetail = null
                    open(author)
                }
            },
            onRefresh = { refreshIdeas++ },
            onUnavailable = {
                sharedIdeas = sharedIdeas.filterNot { it.mark.id == item.id }
                viewingIdeaList = null
                retryMarks++
            },
            onEdit = { mark ->
                viewingIdeaDetail = null
                editorError = null
                noteDraft = NoteDraft(
                    selection = null,
                    existing = mark,
                    initialText = mark.note.orEmpty(),
                    popoverRect = item.rect,
                )
                webViewRef?.setFocusedAnnotation(mark.navigation(session.content.revisionId))
            },
            onDelete = { mark ->
                viewingIdeaDetail = null
                webViewRef?.setFocusedAnnotation(null)
                requestDeleteMark(mark)
            },
            onDismiss = {
                viewingIdeaDetail = null
                webViewRef?.setFocusedAnnotation(null)
            },
        )
    }

    viewingIdeaList?.let { list ->
        ReaderIdeaListSheet(
            imageStore = imageStore,
            items = list,
            onWriteOwn = writeOwn,
            onSelect = { item ->
                viewingIdeaList = null
                viewingIdeaDetail = item
            },
            onDismiss = {
                viewingIdeaList = null
                webViewRef?.setFocusedAnnotation(null)
            },
        )
    }

    noteDraft?.let { draft ->
        ReaderNoteEditorSheet(
            imageStore = imageStore,
            initialImages = draft.existing?.images.orEmpty(),
            initialText = draft.initialText,
            initialVisibility = draft.existing?.visibility,
            sharing = ideaSharing,
            saving = annotationBusy,
            error = editorError,
            excerpt = draft.existing?.text ?: draft.selection?.text,
            onSave = saveIdea@{ savedText, visibility, images ->
                val selection = draft.selection
                val existing = draft.existing
                val mark = existing?.copy(note = savedText, visibility = visibility ?: existing.visibility)
                    ?: selection?.let {
                        ReaderMark(
                            id = UUID.randomUUID().toString(),
                            type = ReaderMarkType.NOTE,
                            cfiRange = it.cfi,
                            text = it.text,
                            note = savedText,
                            chapter = it.chapter,
                            chapterHref = it.chapterHref,
                            style = ReaderHighlightStyle.UNDERLINE.rawValue,
                            revisionId = session.content.revisionId,
                            visibility = visibility,
                        )
                    } ?: return@saveIdea
                mutateAnnotation(
                    editing = true,
                    write = { images.persist { annotationCommands.saveMark(mark.copy(images = images.images), creating = existing == null) } },
                    onSaved = {
                        noteDraft = null
                        val rect = draft.popoverRect
                        val cfi = mark.navigation(session.content.revisionId)
                        if (rect != null && cfi != null) {
                            activeIdeaHit = ReaderIdeaHitEvent(
                                ideas = listOf(ReaderAnnotationHit(mark.id, cfi, mark.text, rect, selection?.spineHref, selection?.textOffset)),
                                highlights = draft.overlappingHighlights,
                                chapter = mark.chapter,
                            )
                        } else {
                            webViewRef?.setFocusedAnnotation(null)
                        }
                    },
                )
            },
            onDismiss = {
                editorError = null
                noteDraft = null
                webViewRef?.setFocusedAnnotation(null)
            },
        )
    }

    renamingBookmark?.let { target ->
        BookdockDialog(
            onDismissRequest = { if (!annotationBusy) { renamingBookmark = null; editorError = null } },
            title = stringResource(R.string.notes_rename_bookmark),
            message = editorError,
            body = {
                app.bookdock.android.ui.components.BookdockDialogTextField(
                    value = bookmarkNameDraft,
                    onValueChange = { bookmarkNameDraft = it },
                    placeholder = stringResource(R.string.notes_rename_bookmark_hint),
                    autoFocus = true,
                    modifier = Modifier.padding(horizontal = 0.dp),
                )
            },
        ) {
            app.bookdock.android.ui.components.BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { if (!annotationBusy) { renamingBookmark = null; editorError = null } },
                trailingText = stringResource(R.string.action_save),
                trailingEnabled = !annotationBusy,
                onTrailingClick = {
                    mutateAnnotation(
                        editing = true,
                        write = { annotationCommands.saveMark(target.copy(text = bookmarkNameDraft.trim()), creating = false) },
                        onSaved = { renamingBookmark = null },
                    )
                },
            )
        }
    }

    confirmingDeleteIdea?.let { target ->
        BookdockDialog(
            onDismissRequest = { if (!annotationBusy) { confirmingDeleteIdea = null; editorError = null } },
            title = stringResource(R.string.notes_delete_idea_confirm_title),
            message = editorError ?: stringResource(R.string.notes_delete_idea_confirm_message),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { confirmingDeleteIdea = null; editorError = null },
                trailingText = stringResource(R.string.action_delete),
                onTrailingClick = {
                    mutateAnnotation(
                        editing = true,
                        write = { annotationCommands.delete(target.id) },
                        onSaved = { confirmingDeleteIdea = null },
                    )
                },
                leadingEnabled = !annotationBusy,
                trailingDestructive = true,
                trailingEnabled = !annotationBusy,
            )
        }
    }

    selectionReplacementTarget?.let { targetSel ->
        val existingGroups = replacementRules
            .filter { it.matchType == "pattern" && it.bookId.isNullOrEmpty() }
            .mapNotNull { it.group?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .sorted()
        ReplacementRuleEditorSheet(
            initial = null,
            bookId = replacementBookId,
            selection = targetSel,
            existingGroups = existingGroups,
            canPublishToInstance = connectedAccount != null && isOwner,
            onDismiss = { selectionReplacementTarget = null },
            onSave = { draft -> saveReplacementDraft(null, draft, selection = targetSel) },
        )
    }

    if (showAiSheet && aiHost != null) {
        val activeAiStore = preparedAiStore(null)
        if (activeAiStore != null) {
            val aiResources = androidx.compose.ui.platform.LocalResources.current
            val currentChapterIndex = remember(chapters, currentChapterHref, currentChapterTitle) {
                val href = currentChapterHref.orEmpty()
                val title = currentChapterTitle.orEmpty()
                chapters.indexOfFirst { entry ->
                    if (href.isNotEmpty()) {
                        entry.href == href || entry.href.startsWith("$href#")
                    } else {
                        title.isNotEmpty() && entry.title == title
                    }
                }.takeIf { it >= 0 }
            }
            ReaderAiChatSheet(
                store = activeAiStore,
                generationScope = aiScope,
                chapters = chapters,
                currentChapterIndex = currentChapterIndex,
                onJumpToCitation = { citation ->
                    val citeRev = citation.revisionId
                    if (!citeRev.isNullOrEmpty() && citeRev != session.content.revisionId) {
                        toastMessage = aiResources.getString(R.string.ai_citation_invalid)
                        return@ReaderAiChatSheet
                    }
                    val cfi = citation.sourceCfi?.trim()?.takeIf { it.isNotEmpty() && it != "none" }
                    val href = citation.chapterHref?.trim()?.takeIf { h ->
                        h.isNotEmpty() && chapters.any { it.href == h || it.href.startsWith("$h#") }
                    }
                    val hasIdx = citation.chapterIndex in chapters.indices
                    if (cfi == null && href == null && !hasIdx) {
                        toastMessage = aiResources.getString(R.string.ai_citation_invalid)
                        return@ReaderAiChatSheet
                    }
                    val quote = citation.quote?.trim()?.takeIf { it.isNotEmpty() }
                        ?: citation.excerpt.trim().takeIf { it.isNotEmpty() }
                    showAiSheet = false
                    aiScope.launch {
                        val ok = webViewRef?.jumpToCitation(cfi, href, citation.chapterIndex, quote) ?: false
                        if (!ok) toastMessage = aiResources.getString(R.string.ai_citation_invalid)
                    }
                },
                onSaveAsIdea = { text, sourceCtx, onSaved ->
                    if (annotationBusy) throw app.bookdock.android.model.ReaderServiceException.Busy()
                    val cfi = sourceCtx?.cfiRange?.takeIf { it.isNotEmpty() && it != "none" }
                        ?: throw app.bookdock.android.model.ReaderServiceException.Unavailable()
                    val mark = ReaderMark(
                        id = UUID.randomUUID().toString(),
                        type = ReaderMarkType.NOTE,
                        cfiRange = cfi,
                        text = sourceCtx.selection,
                        note = text,
                        chapter = sourceCtx.chapterTitle,
                        chapterHref = sourceCtx.chapterHref,
                        style = ReaderHighlightStyle.UNDERLINE.rawValue,
                        revisionId = session.content.revisionId,
                    )
                    mutateAnnotation(
                        editing = false,
                        write = { annotationCommands.saveMark(mark, creating = true) },
                        onSaved = onSaved,
                    )
                },
                onSend = { convId, prompt, selection, includeChapter, chapterIndices, command, scopeSetting, tools, modeId, modePrompt, onUpdate ->
                    val server = aiHost.serverProvider()
                    val isDeviceBook = session.content is ReadingContent.Device
                    val serverBookId = (session.content as? ReadingContent.Server)?.bookId
                    val isLocal = isDeviceBook ||
                        aiHost.aiStore.conversations(session.content.positionKey, server?.account)
                            .firstOrNull { it.id == convId }?.destination?.source == app.bookdock.android.model.ReaderAiDestination.Source.DEVICE
                    val wv = webViewRef ?: throw app.bookdock.android.model.ReaderServiceException.Unavailable()
                    val rawCtx = wv.aiContext(selection?.cfi, includeChapter && !isLocal && chapterIndices.size == 1)
                    val chapterText = rawCtx.optString("text", "").takeIf { it.isNotEmpty() && !rawCtx.isNull("text") }
                    val chIdx = rawCtx.optInt("index", -1)
                    val chTitle = rawCtx.optString("title", "").takeIf { it.isNotEmpty() && !rawCtx.isNull("title") }
                    val chHref = rawCtx.optString("href", "").takeIf { it.isNotEmpty() && !rawCtx.isNull("href") }
                    val para = rawCtx.optString("paragraph", "").takeIf { it.isNotEmpty() && !rawCtx.isNull("paragraph") }
                    val initialChapters = if (chapterText != null) {
                        listOf(app.bookdock.android.model.ReaderAiChapterReference(chIdx, chTitle, chapterText, chHref))
                    } else emptyList()
                    var ctx = app.bookdock.android.model.ReaderAiContext.build(
                        selectionCfi = selection?.cfi,
                        selectionText = selection?.text,
                        selectionChapter = selection?.chapter,
                        selectionHref = selection?.spineHref,
                        paragraph = para,
                        chapters = initialChapters,
                        chapterIndex = chIdx,
                        chapterHref = chHref,
                    )
                    if (chapterIndices.isNotEmpty() && ctx.chapterReferences.isNullOrEmpty()) {
                        if (chapterIndices.size > 32) throw app.bookdock.android.model.ReaderServiceException.InvalidInput()
                        val refs = mutableListOf<app.bookdock.android.model.ReaderAiChapterReference>()
                        var size = ctx.selection.length + (ctx.paragraph?.length ?: 0)
                        for (idx in chapterIndices) {
                            val ch = chapters.getOrNull(idx)?.takeIf { it.href.isNotEmpty() }
                                ?: throw app.bookdock.android.model.ReaderServiceException.InvalidInput()
                            val nextHref = chapters.drop(idx + 1).firstOrNull { it.href.isNotEmpty() }?.href.orEmpty()
                            val text = wv.aiAttachment(ch.href, nextHref)
                            size += text.length
                            if (size > 100_000) throw app.bookdock.android.model.ReaderServiceException.InvalidInput()
                            refs.add(app.bookdock.android.model.ReaderAiChapterReference(idx, ch.title.take(240), text, ch.href))
                        }
                        ctx = ctx.withChapterReferences(refs)
                    }
                    aiHost.aiStore.send(
                        conversationId = convId,
                        positionKey = session.content.positionKey,
                        isDeviceBook = isDeviceBook,
                        serverBookId = serverBookId,
                        revisionId = session.content.revisionId,
                        server = server,
                        prompt = prompt,
                        attachment = ctx,
                        command = command,
                        readingScope = scopeSetting,
                        enabledTools = tools,
                        assistantModeId = modeId,
                        assistantModePrompt = modePrompt,
                        onUpdate = onUpdate,
                    )
                },
                onDismiss = { showAiSheet = false },
            )
        }
    }

    if (lookupHost != null) {
        ReaderLookupOverlays(
            dictionaryTarget = dictionaryTarget,
            translationTarget = translationTarget,
            serverBookId = (session.content as? ReadingContent.Server)?.bookId,
            sessionKey = session.generation to connectedAccount,
            connectedAccount = connectedAccount,
            host = lookupHost,
            onDismissDictionary = {
                dictionaryTarget = null
                webViewRef?.clearSelection()
            },
            onDismissTranslation = {
                translationTarget = null
                webViewRef?.clearSelection()
            },
        )
    }

    shareMark?.let { mark ->
        ReaderShareOverlay(
            title = session.title,
            author = session.author,
            mark = mark,
            shareAuthor = shareAuthor,
            loadShareAvatar = loadShareAvatar,
            fontController = fontController,
            themeGeneration = themeGeneration,
            themeSource = themeSource,
            loadThemeResource = loadThemeResource,
            onDismiss = { shareMark = null },
        )
    }
    }
}

/** Non-inline boundary so modal overlays compile outside `ReaderScreen`'s 64KB JVM bytecode method. */
@Composable
private fun ReaderOverlaysHost(content: @Composable () -> Unit) {
    content()
}

@Composable
private fun ReaderToolOverlays(
    showDataSheet: Boolean,
    fraction: Double?,
    readerDataInitialReadStatus: String?,
    readerDataDetail: app.bookdock.android.model.BookArchiveDetail?,
    readerDataLoading: Boolean,
    readerDataError: String?,
    readerDataCanMutate: Boolean,
    readerDataSessionsLoadingMore: Boolean,
    onLoadReaderData: (Boolean) -> Unit,
    onLoadMoreReaderDataSessions: () -> Unit,
    onAddReaderDataTime: suspend (app.bookdock.android.model.ArchiveTimeInput, String) -> Result<Unit>,
    onUpdateReaderDataSession: suspend (ReadingSession, app.bookdock.android.model.ArchiveTimeInput) -> Result<Unit>,
    onLoadReaderChapters: (suspend () -> List<app.bookdock.android.model.ChapterProgressSource>)?,
    onDeleteReaderDataSession: suspend (String) -> Result<Unit>,
    onUpdateReaderDataCompletion: suspend (app.bookdock.android.model.ReadingCompletion, Long) -> Result<Unit>,
    onDeleteReaderDataCompletion: suspend (String) -> Result<Unit>,
    onDismissData: () -> Unit,
    speechSession: ReaderSpeechSession?,
    server: BookDockServer?,
    isOwner: Boolean,
    onHideChrome: () -> Unit,
    showAutoReadingSheet: Boolean,
    resolvedScrolling: Boolean,
    autoReadingState: AutoReadingState?,
    autoReadingPrefs: AutoReadingPreferences,
    onAutoReadingPrefsChange: (AutoReadingPreferences) -> Unit,
    onBeginAutoReading: () -> Unit,
    onPauseAutoReading: () -> Unit,
    onStopAutoReading: () -> Unit,
    onConfigureAutoReading: (AutoReadingMode, Int) -> Unit,
    onDismissAutoReading: () -> Unit,
    navFailureDialog: Boolean,
    onDismissNavFailure: () -> Unit,
    onRetryNav: () -> Unit,
) {
    if (showDataSheet) {
        ReaderDataSheet(
            fraction = fraction,
            initialReadStatus = readerDataInitialReadStatus,
            detail = readerDataDetail,
            loading = readerDataLoading,
            errorMessage = readerDataError,
            canMutate = readerDataCanMutate,
            sessionsLoadingMore = readerDataSessionsLoadingMore,
            onLoad = onLoadReaderData,
            onLoadMoreSessions = onLoadMoreReaderDataSessions,
            onAddTime = onAddReaderDataTime,
            onUpdateSession = onUpdateReaderDataSession,
            onLoadChapters = onLoadReaderChapters,
            onDeleteSession = onDeleteReaderDataSession,
            onUpdateCompletion = onUpdateReaderDataCompletion,
            onDeleteCompletion = onDeleteReaderDataCompletion,
            onDismiss = onDismissData,
        )
    }
    ReaderSpeechOverlay(
        session = speechSession,
        server = server,
        isOwner = isOwner,
        onHideChrome = onHideChrome,
    )
    if (showAutoReadingSheet) {
        ReaderAutoReadingSheet(
            isScrolling = resolvedScrolling,
            state = autoReadingState,
            preferences = autoReadingPrefs,
            onPreferencesChange = onAutoReadingPrefsChange,
            onStart = onBeginAutoReading,
            onPause = onPauseAutoReading,
            onResume = onBeginAutoReading,
            onStop = onStopAutoReading,
            onConfigure = onConfigureAutoReading,
            onDismiss = onDismissAutoReading,
        )
    }
    if (navFailureDialog) {
        BookdockDialog(
            onDismissRequest = onDismissNavFailure,
            message = stringResource(R.string.reader_navigation_error),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = onDismissNavFailure,
                trailingText = stringResource(R.string.action_retry),
                onTrailingClick = onRetryNav,
                trailingEmphasized = true,
            )
        }
    }
}

private fun readCurrentBrightness(activity: Activity?, context: android.content.Context): Float {
    val winBrightness = activity?.window?.attributes?.screenBrightness
    if (winBrightness != null && winBrightness >= 0f) {
        return winBrightness.coerceIn(0.05f, 1.0f)
    }
    val sys = runCatching {
        android.provider.Settings.System.getInt(
            context.contentResolver,
            android.provider.Settings.System.SCREEN_BRIGHTNESS,
        )
    }.getOrNull() ?: return 0.5f
    val maxScale = when {
        sys > 4095 -> 65535f
        sys > 1023 -> 4095f
        sys > 255 -> 1023f
        else -> 255f
    }
    return (sys / maxScale).coerceIn(0.05f, 1.0f)
}

@Composable
private fun ReaderLookupOverlays(
    dictionaryTarget: String?,
    translationTarget: String?,
    serverBookId: String?,
    sessionKey: Pair<Long, ServerAccount?>,
    connectedAccount: ServerAccount?,
    host: ReaderLookupHost,
    onDismissDictionary: () -> Unit,
    onDismissTranslation: () -> Unit,
) {
    LaunchedEffect(connectedAccount, host.translation) {
        val server = host.translation.serverProvider() ?: return@LaunchedEffect
        launch { runCatching { server.fetchReaderAiStatus(force = false) } }
        launch { runCatching { server.fetchTranslationPreferences(force = false) } }
    }
    dictionaryTarget?.let { targetText ->
        val dictStore = remember(sessionKey) { host.dictionary.storeFactory() }
        val dictGateway = remember(sessionKey) { host.dictionary.gatewayProvider() }
        ReaderDictionarySheet(
            selection = targetText,
            store = dictStore,
            exportTempRoot = host.dictionary.exportRoot,
            serverGateway = dictGateway,
            onDismiss = onDismissDictionary,
        )
    }
    translationTarget?.let { targetText ->
        ReaderTranslationSheet(
            selectionText = targetText,
            serverBookId = serverBookId,
            host = host.translation,
            onDismiss = onDismissTranslation,
        )
    }
}

@Composable
private fun ReaderShareOverlay(
    title: String,
    author: String?,
    mark: ReaderMark,
    shareAuthor: String,
    loadShareAvatar: suspend () -> ByteArray?,
    fontController: ReaderFontController?,
    themeGeneration: Long,
    themeSource: ReaderThemeSource,
    loadThemeResource: suspend (String, String, Boolean) -> PublicationEntryBytes?,
    onDismiss: () -> Unit,
) {
    val shareSystemLabel = stringResource(R.string.share_card_font_system)
    val shareDefaultLabel = stringResource(R.string.reader_font_default)
    val deviceFontMimes = remember(fontController, themeGeneration) {
        fontController?.store?.deviceFonts()?.associate { it.id to it.mime.lowercase() }.orEmpty()
    }
    val visibleShareFonts = (themeSource.availableFonts - themeSource.hiddenFontIDs)
        .filterNot { it in themeSource.fontAliases.keys }
        .filterNot { id -> deviceFontMimes[id]?.contains("woff") == true }
        .distinct()
    ReaderShareSheet(
        title = title,
        author = author,
        mark = mark,
        reader = shareAuthor,
        loadAvatar = loadShareAvatar,
        fonts = visibleShareFonts,
        loadFont = { loadThemeResource("font", it, false)?.bytes },
        loadFontFile = { id -> fontController?.store?.resolveLocalFontFile(id) },
        fontLabel = { id ->
            app.bookdock.android.model.ReaderFontOrdering.resolveDisplayName(
                rawId = id,
                systemLabel = shareSystemLabel,
                fallbackLabel = shareDefaultLabel,
                themeSource = themeSource,
                localAlias = { fid, isServer ->
                    fontController?.let { it.prefs.loadFontDisplayName(it.orderScope, fid, isServer) }
                },
                builtinCatalogName = { fid ->
                    fontController?.store?.builtinCatalog()?.firstOrNull { it.id == fid }?.name
                },
            )
        },
        dismiss = onDismiss,
    )
}

@Composable
private fun ReaderTopRightPill(
    orderedTopRight: List<app.bookdock.android.model.ReaderTopRightAction>,
    ready: Boolean,
    isBookmarked: Boolean,
    bookmarkEnabled: Boolean,
    bookmarkLabel: String,
    speechActive: Boolean,
    speechLabel: String,
    autoReadingActive: Boolean,
    canAutoRead: Boolean,
    autoReadingLabel: String,
    timerRunning: Boolean,
    timerActionLabel: String,
    moreLabel: String,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onToggleBookmark: () -> Unit,
    onToggleSpeech: () -> Unit,
    onToggleAutoReading: () -> Unit,
    onToggleTimer: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val primaryTopAction = orderedTopRight.firstOrNull()
    val overflowTopActions = orderedTopRight.drop(1)
    BookdockGlassSurface(shape = CircleShape) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            when (primaryTopAction) {
                app.bookdock.android.model.ReaderTopRightAction.BOOKMARK -> Box(
                    modifier = Modifier
                        .size(width = 42.dp, height = 44.dp)
                        .clip(CircleShape)
                        .clickable(enabled = bookmarkEnabled, role = Role.Button, onClick = onToggleBookmark)
                        .semantics { contentDescription = bookmarkLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                        contentDescription = null,
                        tint = if (isBookmarked) colors.ink else if (bookmarkEnabled) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                app.bookdock.android.model.ReaderTopRightAction.SPEECH -> Box(
                    modifier = Modifier
                        .size(width = 42.dp, height = 44.dp)
                        .clip(CircleShape)
                        .clickable(enabled = speechActive || ready, role = Role.Button, onClick = onToggleSpeech)
                        .semantics { contentDescription = speechLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (speechActive) Icons.Outlined.StopCircle else Icons.Outlined.GraphicEq,
                        contentDescription = null,
                        tint = if (speechActive || ready) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                app.bookdock.android.model.ReaderTopRightAction.AUTO_READING -> Box(
                    modifier = Modifier
                        .size(width = 42.dp, height = 44.dp)
                        .clip(CircleShape)
                        .clickable(enabled = autoReadingActive || canAutoRead, role = Role.Button, onClick = onToggleAutoReading)
                        .semantics { contentDescription = autoReadingLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (autoReadingActive) Icons.Outlined.StopCircle else Icons.Outlined.PlayCircle,
                        contentDescription = null,
                        tint = if (autoReadingActive || canAutoRead) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                app.bookdock.android.model.ReaderTopRightAction.TIMER -> Box(
                    modifier = Modifier
                        .size(width = 42.dp, height = 44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onToggleTimer)
                        .semantics { contentDescription = timerActionLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Timer,
                        contentDescription = null,
                        tint = if (timerRunning) ArchiveTheme.chartAccent(colors.isDark) else colors.ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
                else -> Unit
            }
            if (overflowTopActions.isNotEmpty()) {
                Box {
                    Box(
                        modifier = Modifier
                            .size(width = 42.dp, height = 44.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { onMenuExpandedChange(true) }
                            .semantics { contentDescription = moreLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreHoriz,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    BookdockPopupMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { onMenuExpandedChange(false) },
                    ) {
                        for (action in overflowTopActions) {
                            when (action) {
                                app.bookdock.android.model.ReaderTopRightAction.BOOKMARK -> BookdockMenuItem(
                                    text = bookmarkLabel,
                                    enabled = bookmarkEnabled,
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                            contentDescription = null,
                                            tint = if (bookmarkEnabled) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        onMenuExpandedChange(false)
                                        onToggleBookmark()
                                    },
                                )
                                app.bookdock.android.model.ReaderTopRightAction.SPEECH -> BookdockMenuItem(
                                    text = speechLabel,
                                    enabled = speechActive || ready,
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (speechActive) Icons.Outlined.StopCircle else Icons.Outlined.GraphicEq,
                                            contentDescription = null,
                                            tint = if (speechActive || ready) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        onMenuExpandedChange(false)
                                        onToggleSpeech()
                                    },
                                )
                                app.bookdock.android.model.ReaderTopRightAction.AUTO_READING -> BookdockMenuItem(
                                    text = autoReadingLabel,
                                    enabled = autoReadingActive || canAutoRead,
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (autoReadingActive) Icons.Outlined.StopCircle else Icons.Outlined.PlayCircle,
                                            contentDescription = null,
                                            tint = if (autoReadingActive || canAutoRead) colors.ink else colors.inkTertiary.copy(alpha = 0.45f),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        onMenuExpandedChange(false)
                                        onToggleAutoReading()
                                    },
                                )
                                app.bookdock.android.model.ReaderTopRightAction.TIMER -> BookdockMenuItem(
                                    text = timerActionLabel,
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Timer,
                                            contentDescription = null,
                                            tint = if (timerRunning) ArchiveTheme.chartAccent(colors.isDark) else colors.ink,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        onMenuExpandedChange(false)
                                        onToggleTimer()
                                    },
                                )
                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}
