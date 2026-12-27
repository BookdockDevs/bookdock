package app.bookdock.android.ui.reader

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.bookdock.android.R
import app.bookdock.android.data.server.PublicationEntryBytes
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.model.ReaderOverrideGroup
import app.bookdock.android.model.ReaderSearchMatch
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ResolvedReaderThemeState
import app.bookdock.android.reader.PageDirection
import app.bookdock.android.reader.PublicationWebView
import app.bookdock.android.reader.ReaderBridgeEvent
import app.bookdock.android.reader.TapZone
import app.bookdock.android.ui.ActiveReaderSession
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGlassSurface
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.components.BookdockSecondaryButton
import app.bookdock.android.ui.components.BookdockToastBanner
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
fun ReaderScreen(
    session: ActiveReaderSession,
    appearance: ReaderAppearanceConfig,
    themeSource: ReaderThemeSource,
    themeGeneration: Long,
    remoteStore: RemoteReadingStore,
    loadCover: suspend (LibraryBookItem) -> ByteArray?,
    onUpdateAppearance: (Long, ReaderAppearanceConfig, ReaderAppearanceConfig) -> Unit,
    onApplyThemePatch: (Long, Boolean, JSONObject) -> Unit,
    onSelectPreset: (Long, String?) -> Unit,
    onCreatePreset: (Long, String, JSONObject) -> Unit,
    onDeletePreset: (Long, String) -> Unit,
    onSetBookOverride: (Long, ReaderOverrideGroup?, Boolean) -> Unit,
    loadThemeResource: suspend (String, String, Boolean) -> PublicationEntryBytes?,
    onRelocate: (Long, String, Double?, String, String, String) -> Unit,
    onRenderProcessGone: (Long) -> Unit,
    onConsumeRemoteSync: (Long, Long?) -> Unit,
    loadSearchHistory: (String) -> List<String>,
    saveSearchHistory: (String, List<String>) -> Unit,
    onRetryOpen: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val colors = BookdockTheme.colors
    val systemDark = isSystemInDarkTheme()
    val latestAppearance by rememberUpdatedState(appearance)
    var resolvedAppearance by remember(session.generation) { mutableStateOf(appearance) }
    var resolvedThemeState by remember(session.generation) { mutableStateOf<ResolvedReaderThemeState?>(null) }
    var presetSnapshot by remember(session.generation) { mutableStateOf<JSONObject?>(null) }
    val palette = resolvedAppearance.resolvedPalette(systemDark)
    val pageBackgroundHex = resolvedThemeState?.pageBackgroundHex ?: palette.backgroundHex
    val pageBackground = remember(pageBackgroundHex) {
        runCatching { Color(android.graphics.Color.parseColor(pageBackgroundHex)) }
            .getOrElse { Color(android.graphics.Color.parseColor(palette.backgroundHex)) }
    }

    var transformRemount by remember(session.generation, session.remountKey) { mutableStateOf(0) }
    val mountKey = remember(session.generation, session.remountKey, transformRemount) { Any() }
    val latestMount by rememberUpdatedState(mountKey)
    var webViewRef by remember(mountKey) { mutableStateOf<PublicationWebView?>(null) }
    var ready by remember(mountKey) { mutableStateOf(false) }
    var fixedLayout by remember(session.generation) { mutableStateOf(false) }
    var rtl by remember(session.generation) { mutableStateOf(false) }
    var chapters by remember(session.generation) { mutableStateOf<List<ReaderChapter>>(emptyList()) }
    var currentFraction by remember(session.generation) { mutableStateOf(session.resumeProgress?.fraction) }
    var currentChapterTitle by remember(session.generation) { mutableStateOf(session.resumeProgress?.chapter) }
    var currentChapterHref by remember(session.generation) { mutableStateOf(session.resumeProgress?.chapterHref) }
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

    var chromeVisible by remember(session.generation) { mutableStateOf(false) }
    var showContentsSheet by remember(session.generation) { mutableStateOf(false) }
    var showAppearanceSheet by remember(session.generation) { mutableStateOf(false) }
    var contentsTab by remember(session.generation) { mutableStateOf(ReaderContentsTab.CONTENTS) }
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
    var toastMessage by remember(session.generation) { mutableStateOf<String?>(null) }
    val searchJumpFailedText = stringResource(R.string.reader_search_jump_failed)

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

    LaunchedEffect(toastMessage) {
        if (toastMessage != null) {
            delay(2200L)
            toastMessage = null
        }
    }

    var coverBytes by remember(session.generation) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(session.generation, session.coverItem) {
        val item = session.coverItem
        coverBytes = if (item != null) loadCover(item) else null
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
    val hideSystemBars = ready && !chromeVisible && !showContentsSheet && !showAppearanceSheet && failureMessage == null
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

    val isLoading = failureMessage == null && (session.opening || !ready || sectionLoading || jumping)
    LaunchedEffect(isLoading, ready, jumping) {
        showLoadingIndicator = false
        if (isLoading) {
            delay(if (!ready) 350L else if (jumping) 120L else 250L)
            showLoadingIndicator = true
        }
    }

    LaunchedEffect(themeSource, themeGeneration, systemDark, ready) {
        if (ready) {
            webViewRef?.applyAppearance(themeSource, systemDark)
        }
    }

    // Apply remote synced position reconciliation when a newer server progress arrives.
    LaunchedEffect(session.pendingRemoteSync, ready) {
        val synced = session.pendingRemoteSync ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        webViewRef?.restoreSyncedPosition(synced.progress, synced.requestedAt)
    }

    // Android System Back handling priority:
    // 1. Footnote overlay -> 2. Contents / Appearance sheet -> 3. Close reader
    BackHandler(enabled = true) {
        when {
            footnoteOpen -> webViewRef?.closeFootnote()
            showContentsSheet -> showContentsSheet = false
            showAppearanceSheet -> showAppearanceSheet = false
            else -> onClose()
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
                AndroidView(
                    factory = { ctx ->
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
                            initialThemeSource = themeSource,
                            systemDark = systemDark,
                            serverSearchEnabled = !session.offlineMode,
                            initialSearchHistory = searchHistory,
                            onEvent = { gen, event ->
                                if (gen != session.generation || latestMount !== mountKey) return@PublicationWebView
                                when (event) {
                                    is ReaderBridgeEvent.Ready -> {
                                        chapters = event.chapters
                                        fixedLayout = event.fixedLayout
                                        rtl = event.rtl
                                        ready = true
                                        localFailure = null
                                    }
                                    is ReaderBridgeEvent.Relocate -> {
                                        currentFraction = event.fraction
                                        currentChapterTitle = event.chapter.takeIf { it.isNotBlank() }
                                        currentChapterHref = event.chapterHref.takeIf { it.isNotBlank() }
                                        navRetryAvailable = false
                                        if (ready) onRelocate(
                                            gen,
                                            event.cfi,
                                            event.fraction,
                                            event.chapter,
                                            event.chapterHref,
                                            event.activity,
                                        )
                                    }
                                    is ReaderBridgeEvent.SectionLoading -> {
                                        sectionLoading = event.loading
                                        jumping = event.jumping
                                        coverLoading = event.cover
                                    }
                                    is ReaderBridgeEvent.Tap -> {
                                        if (footnoteOpen) return@PublicationWebView
                                        if (event.scrolling || chromeVisible) {
                                            chromeVisible = !chromeVisible
                                        } else {
                                            when (event.zone) {
                                                TapZone.LEFT -> webViewRef?.turn(if (rtl) PageDirection.NEXT else PageDirection.PREVIOUS)
                                                TapZone.RIGHT -> webViewRef?.turn(if (rtl) PageDirection.PREVIOUS else PageDirection.NEXT)
                                                TapZone.CENTER -> chromeVisible = !chromeVisible
                                            }
                                        }
                                    }
                                    is ReaderBridgeEvent.NavigationHistory -> {
                                        canGoBack = event.canGoBack
                                        canGoForward = event.canGoForward
                                    }
                                    is ReaderBridgeEvent.SearchUpdate -> {
                                        if (event.generation != searchGeneration) return@PublicationWebView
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
                                        if (event.requestId != searchNavRequestSeq || event.generation != searchGeneration) return@PublicationWebView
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
                                    is ReaderBridgeEvent.SyncRestored -> onConsumeRemoteSync(gen, event.updatedAtMs)
                                    is ReaderBridgeEvent.AppearanceResolved -> {
                                        val fields = JSONObject(latestAppearance.toCanonicalDeviceConfigJson()).getJSONObject("global")
                                        for (field in event.layout.keys()) fields.put(field, event.layout.get(field))
                                        resolvedAppearance = ReaderAppearanceConfig.fromSettings(fields)
                                        if (event.themeState != null) resolvedThemeState = event.themeState
                                        presetSnapshot = event.presetSnapshot
                                    }
                                    is ReaderBridgeEvent.AppearancePatchResolved -> {
                                        onApplyThemePatch(gen, event.forBook, event.fields)
                                    }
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
                            },
                        ).also { webViewRef = it }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onReset = null,
                    onRelease = { wv ->
                        if (webViewRef === wv) webViewRef = null
                        wv.cancelPendingNetworkRequests()
                        wv.stopLoading()
                        wv.destroy()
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
                        BookdockSecondaryButton(onClick = onClose) {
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

        // Floating Top Bar (mirrors iOS ReaderTopBar glass close button).
        AnimatedVisibility(
            visible = chromeVisible && failureMessage == null,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 3 },
            exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 3 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing),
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
                            .clickable(role = Role.Button, onClick = onClose)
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
            }
        }

        // Bottom Controls Stack: Retry Pill + History Pill + Floating Bottom Capsule.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(bottom = 12.dp),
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

            // Floating jump history pill (Back / Forward) mirroring iOS ReaderHistoryPill.
            // Hidden while the search result navigator is active to avoid overlapping capsules.
            if (!searchNavigatorVisible && (canGoBack || canGoForward) && failureMessage == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.Start,
                ) {
                    val backLabel = stringResource(R.string.action_back)
                    val forwardLabel = stringResource(R.string.action_forward)
                    BookdockGlassSurface(shape = CircleShape) {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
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
                                    .size(38.dp)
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
            }

            // Floating Search Result Navigation Bar (mirrors iOS ReaderSearchNavigationBar).
            if (searchNavigatorVisible && selectedSearchResultIndex != null && failureMessage == null) {
                val index = selectedSearchResultIndex
                val count = searchMatches.size
                val prevLabel = stringResource(R.string.reader_search_prev)
                val nextLabel = stringResource(R.string.reader_search_next)
                val resultsLabel = stringResource(R.string.reader_search_results)
                val closeLabel = stringResource(R.string.reader_search_close)
                BookdockGlassSurface(shape = CircleShape) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 38.dp)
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
                                .height(38.dp)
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
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 38.dp)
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
                                .size(width = 34.dp, height = 38.dp)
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
                visible = chromeVisible && !searchNavigatorVisible && failureMessage == null,
                enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { it / 2 },
            ) {
                val contentsLabel = stringResource(R.string.reader_contents)
                val layoutLabel = stringResource(R.string.reader_layout)
                BookdockGlassSurface(
                    shape = CircleShape,
                    modifier = Modifier.padding(horizontal = 28.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 56.dp, height = 42.dp)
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

                        Box(
                            modifier = Modifier
                                .size(width = 56.dp, height = 42.dp)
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
        toastMessage?.let { message ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = 64.dp),
            ) {
                BookdockToastBanner(message = message, onDismiss = { toastMessage = null })
            }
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

    if (navFailureDialog) {
        BookdockDialog(
            onDismissRequest = { navFailureDialog = false },
            message = stringResource(R.string.reader_navigation_error),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_retry),
                emphasized = true,
                onClick = {
                    navFailureDialog = false
                    webViewRef?.retryNavigation()
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { navFailureDialog = false },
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
