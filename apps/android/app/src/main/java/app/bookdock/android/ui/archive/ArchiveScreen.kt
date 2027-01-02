package app.bookdock.android.ui.archive

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

import android.os.SystemClock

import app.bookdock.android.model.formatArchiveWordsLong
import app.bookdock.android.ui.components.BookdockSkeleton
import app.bookdock.android.ui.components.SkeletonLayout
import app.bookdock.android.ui.components.BookdockLoadFailure
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveBookStat
import app.bookdock.android.model.ArchiveModule
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ReadingGoalProgress
import app.bookdock.android.model.ReadingGoals
import app.bookdock.android.model.formatArchiveDuration
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.components.BookdockCollapsingTopBar
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.MIN_REFRESH_INDICATOR_MS
import app.bookdock.android.ui.TabReselectionEffect
import app.bookdock.android.ui.components.HeaderOffset
import app.bookdock.android.ui.components.bookdockShadow
import app.bookdock.android.ui.components.collapsedFractionOf
import app.bookdock.android.ui.components.rememberCollapsingHeaderScrollConnection
import app.bookdock.android.ui.components.rememberContentUnderTopBar
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import app.bookdock.android.ui.library.BookCoverView
import app.bookdock.android.ui.theme.BookdockTheme
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import kotlin.math.max

/**
 * Matches iOS `ArchiveView.swift`:
 * - Large title header + trailing "..." menu ("自定义模块")
 * - 4 customizable modules in user-configured order:
 *   1. 阅读目标 (ArchiveGoalsCard with 256×132dp arch gauge & secondary strip)
 *   2. 正在读 (horizontal cover cards)
 *   3. 阅读统计 > (weekly hero duration + 7-day mini bar chart with daily target dashed line -> ArchiveStatsDetailScreen)
 *   4. 书籍档案 > (top 5 preview rows -> ArchiveBooksListScreen / BookArchiveScreen)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(
    modifier: Modifier = Modifier,
    reselection: Flow<Unit>? = null,
    state: AppUiState,
    cover: ArchiveCover,
    resolveBook: (ArchiveBookStat) -> LibraryBookItem?,
    onRefresh: () -> Unit,
    onSaveGoals: suspend (ReadingGoals) -> String?,
    onSetModuleOrder: (List<ArchiveModule>) -> Unit,
    onToggleModuleVisibility: (ArchiveModule, Boolean) -> Unit,
    readingNowCard: @Composable (LibraryBookItem) -> Unit,
    onOpenStatsDetail: () -> Unit,
    onOpenAllBooks: () -> Unit,
    onOpenBookArchive: (LibraryBookItem) -> Unit,
    onOpenArchiveStat: ((ArchiveBookStat) -> Unit)? = null,
    onOpenImport: (() -> Unit)? = null,
    onOpenExport: (() -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    val isEnglish = LocalConfiguration.current.locales.get(0)?.language == "en"
    var showMoreMenu by remember { mutableStateOf(false) }
    var showGoalSheet by remember { mutableStateOf(false) }
    var showModuleSheet by remember { mutableStateOf(false) }

    // Mirrors iOS `recentBooks`: reading-status books with progress, ordered by lastReadAt, capped at 8.
    val recentBooks = remember(
        state.deviceBooks,
        state.serverBooks,
        state.showsHiddenBooks,
        state.deviceCatalogSnapshot,
        state.deviceCatalogUnavailable,
        state.catalogVisibility,
        state.cachedCatalogVisibility,
    ) {
        val hiddenLookup = if (!state.showsHiddenBooks) state.makePrivateHiddenServerLookup() else null
        val device = state.deviceBooks.asSequence()
            .filter { state.showsHiddenBooks || !state.deviceHidden(it) }
            .filter { it.readStatus != "finished" && (it.lastReadAtMs != null || it.progressPercent > 0) }
            .map { LibraryBookItem.Device(it) }
        val server = state.serverBooks.asSequence()
            .filter { hiddenLookup == null || (!it.hidden && !hiddenLookup.isHidden(it)) }
            .filter { it.deletedAtMs == null && it.readStatus != "finished" && (it.lastReadAtMs != null || it.progressPercent > 0) }
            .map { LibraryBookItem.Server(it, isDownloaded = it.id in state.downloadedBookIds) }
        (device + server)
            .distinctBy { it.stableId }
            .sortedWith(compareByDescending<LibraryBookItem> { item -> (item as? LibraryBookItem.Device)?.book?.lastReadAtMs ?: (item as? LibraryBookItem.Server)?.book?.lastReadAtMs ?: 0L }.thenByDescending { it.stableId })
            .take(8)
            .toList()
    }

    var pulling by remember { mutableStateOf(false) }
    var pullStartedAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(pulling, state.archiveLoading) {
        if (pulling && !state.archiveLoading) {
            val remaining = MIN_REFRESH_INDICATOR_MS - (SystemClock.elapsedRealtime() - pullStartedAt)
            if (remaining > 0L) delay(remaining)
            pulling = false
        }
    }

    val visibleModules = state.archiveModuleOrder.filterNot { it in state.hiddenArchiveModules }
    val snapshot = state.archiveSnapshot
    val summary = snapshot.summary
    val density = LocalDensity.current
    val archiveScrollState = rememberScrollState()
    val pullToRefreshState = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    val maxTitleHeightPx = with(density) { 40.dp.toPx() }
    val headerCollapse = remember { HeaderOffset(0f) }
    TabReselectionEffect(reselection) {
        // Mirrors LibraryScreen: re-tap scrolls back to top, and a tap at the top refreshes.
        if (archiveScrollState.value > 0 || headerCollapse.value > 0f) {
            launch { headerCollapse.animateTo(0f) }
            archiveScrollState.animateScrollTo(0)
        } else if (!state.archiveLoading && !pulling) {
            // The refresh indicator is gated on `pulling`; set it here too so a
            // re-tap refresh shows the same spinner as a pull-to-refresh.
            pullStartedAt = SystemClock.elapsedRealtime()
            pulling = true
            onRefresh()
        }
    }
    val collapseFraction = collapsedFractionOf(headerCollapse, maxTitleHeightPx)
    val contentUnderBar = rememberContentUnderTopBar(archiveScrollState)
    val headerScrollConnection = rememberCollapsingHeaderScrollConnection(headerCollapse, maxTitleHeightPx)
    val topBarHazeState = rememberHazeState()
    val statusTopPadding = app.bookdock.android.ui.stableStatusTopPadding()
    val headerHeight = statusTopPadding + 48.dp + with(density) { (maxTitleHeightPx - headerCollapse.value).toDp() }

    PullToRefreshBox(
        isRefreshing = pulling,
        onRefresh = {
            pullStartedAt = SystemClock.elapsedRealtime()
            pulling = true
            onRefresh()
        },
        state = pullToRefreshState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullToRefreshState,
                isRefreshing = pulling,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = headerHeight),
            )
        },
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(topBarHazeState)
                .nestedScroll(headerScrollConnection)
                .verticalScroll(archiveScrollState)
                .padding(top = headerHeight + 10.dp * (1f - collapseFraction), bottom = 84.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 820.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            val cold = !state.archiveHasSnapshot && state.archiveBooks.isEmpty() && summary.totalSeconds == 0
            if (cold && state.archiveError != null) {
                BookdockLoadFailure(state.archiveError, onRefresh)
            }
            visibleModules.forEach { module ->
                if (cold && module != ArchiveModule.READING_NOW) {
                    if (state.archiveError == null) {
                        if (module == ArchiveModule.BOOKS) BookdockSkeleton(SkeletonLayout.BOOKS)
                        else BookdockSkeleton(SkeletonLayout.METRICS, Modifier.padding(horizontal = 20.dp))
                    }
                    return@forEach
                }
                when (module) {
                    ArchiveModule.GOALS -> {
                        ArchiveGoalsCard(
                            goals = state.readingGoals,
                            todaySeconds = summary.todaySeconds,
                            weekSeconds = summary.weekSeconds,
                            yearlyFinishedBooks = summary.yearlyFinishedBooks,
                            english = isEnglish,
                            onTapSettings = { showGoalSheet = true },
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                    ArchiveModule.READING_NOW -> {
                        if (recentBooks.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = stringResource(R.string.archive_reading_now),
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.ink,
                                    modifier = Modifier.padding(horizontal = 20.dp),
                                )
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    items(recentBooks, key = { it.stableId }) { book ->
                                        readingNowCard(book)
                                    }
                                }
                            }
                        }
                    }
                    ArchiveModule.SUMMARY -> {
                        ArchiveSummarySection(
                            weekSeconds = summary.weekSeconds,
                            todaySeconds = summary.todaySeconds,
                            totalSeconds = summary.totalSeconds,
                            totalNotes = summary.totalNotes,
                            words = summary.totalWordsRead,
                            dailyPoints = (if (snapshot.yearlyDaily.isNotEmpty()) snapshot.yearlyDaily else snapshot.daily)
                                .associate { it.date to it.durationSeconds },
                            dailyTargetSeconds = state.readingGoals.dailySeconds,
                            english = isEnglish,
                            onClick = onOpenStatsDetail,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                    ArchiveModule.BOOKS -> {
                        ArchiveBooksPreviewSection(
                            bookStats = state.archiveBooks,
                            resolveBook = resolveBook,
                            cover = cover,
                            english = isEnglish,
                            onOpenAllBooks = onOpenAllBooks,
                            onOpenBookArchive = onOpenBookArchive,
                            onOpenArchiveStat = onOpenArchiveStat,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                }
            }
        }
        }
        BookdockCollapsingTopBar(
            title = stringResource(R.string.archive_title),
            collapseFraction = collapseFraction,
            contentUnderBar = contentUnderBar,
            background = colors.groupedCanvas,
            hazeState = topBarHazeState,
            modifier = Modifier.align(Alignment.TopCenter),
            trailing = {
                Box {
                    BookdockIconButton(
                        icon = Icons.Outlined.MoreHoriz,
                        contentDescription = stringResource(R.string.more_actions),
                        onClick = { showMoreMenu = true },
                    )
                    BookdockPopupMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false },
                    ) {
                        BookdockMenuItem(
                            text = stringResource(R.string.archive_customize_modules),
                            leadingIcon = { Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp)) },
                            onClick = {
                                showMoreMenu = false
                                showModuleSheet = true
                            },
                        )
                        if (onOpenImport != null || onOpenExport != null) {
                            BookdockMenuDivider()
                        }
                        if (onOpenImport != null) {
                            BookdockMenuItem(
                                text = stringResource(R.string.archive_import_title),
                                leadingIcon = { Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)) },
                                onClick = {
                                    showMoreMenu = false
                                    onOpenImport()
                                },
                            )
                        }
                        if (onOpenExport != null) {
                            BookdockMenuItem(
                                text = stringResource(R.string.archive_export_title),
                                leadingIcon = { Icon(Icons.Outlined.Upload, null, Modifier.size(18.dp)) },
                                onClick = {
                                    showMoreMenu = false
                                    onOpenExport()
                                },
                            )
                        }
                    }
                }
            },
        )
    }

    if (showGoalSheet) {
        ReadingGoalsSettingsSheet(
            goals = state.readingGoals,
            onSaveGoals = onSaveGoals,
            onDismiss = { showGoalSheet = false },
        )
    }

    if (showModuleSheet) {
        ArchiveModuleSettingsSheet(
            moduleOrder = state.archiveModuleOrder,
            hiddenModules = state.hiddenArchiveModules,
            onSetOrder = onSetModuleOrder,
            onToggleVisibility = onToggleModuleVisibility,
            onDismiss = { showModuleSheet = false },
        )
    }
}

private data class GoalMetricItem(
    val label: String,
    val heroTitle: String,
    val currentSeconds: Int?,
    val currentBooks: Int?,
    val currentText: String,
    val targetText: String,
    val remainingText: String,
    val progress: ReadingGoalProgress,
) {
    val overflowTargetFraction: Float
        get() = if (progress.isOverflow && progress.ratio > 0) {
            (1.0 / progress.ratio).toFloat().coerceIn(0.16f, 0.86f)
        } else {
            1f
        }
}

@Composable
private fun ArchiveGoalsCard(
    goals: ReadingGoals,
    todaySeconds: Int,
    weekSeconds: Int,
    yearlyFinishedBooks: Int,
    english: Boolean,
    onTapSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val accent = ArchiveTheme.chartAccent(colors.isDark)
    val items = buildList {
        goals.dailySeconds?.takeIf { it > 0 }?.let { target ->
            val p = ReadingGoalProgress.duration(todaySeconds, target / 60)
            add(
                GoalMetricItem(
                    label = stringResource(R.string.archive_goal_daily),
                    heroTitle = stringResource(R.string.archive_goal_daily_hero),
                    currentSeconds = todaySeconds,
                    currentBooks = null,
                    currentText = formatArchiveDuration(todaySeconds, english),
                    targetText = formatArchiveDuration(target, english),
                    remainingText = if (p.isCompleted) {
                        stringResource(R.string.archive_goal_reached)
                    } else {
                        stringResource(R.string.archive_goal_remaining_fmt, formatArchiveDuration(p.remainingDisplaySeconds, english))
                    },
                    progress = p,
                ),
            )
        }
        goals.weeklySeconds?.takeIf { it > 0 }?.let { target ->
            val p = ReadingGoalProgress.duration(weekSeconds, target / 60)
            add(
                GoalMetricItem(
                    label = stringResource(R.string.archive_goal_weekly),
                    heroTitle = stringResource(R.string.archive_goal_weekly_hero),
                    currentSeconds = weekSeconds,
                    currentBooks = null,
                    currentText = formatArchiveDuration(weekSeconds, english),
                    targetText = formatArchiveDuration(target, english),
                    remainingText = if (p.isCompleted) {
                        stringResource(R.string.archive_goal_reached)
                    } else {
                        stringResource(R.string.archive_goal_remaining_fmt, formatArchiveDuration(p.remainingDisplaySeconds, english))
                    },
                    progress = p,
                ),
            )
        }
        goals.activeYearlyBooks?.let { target ->
            val p = ReadingGoalProgress.books(yearlyFinishedBooks, target)
            add(
                GoalMetricItem(
                    label = stringResource(R.string.archive_goal_yearly),
                    heroTitle = stringResource(R.string.archive_goal_yearly_hero),
                    currentSeconds = null,
                    currentBooks = yearlyFinishedBooks,
                    currentText = yearlyFinishedBooks.toString(),
                    targetText = stringResource(R.string.archive_goal_target_books_fmt, target),
                    remainingText = if (p.isCompleted) {
                        stringResource(R.string.archive_goal_yearly_reached)
                    } else {
                        stringResource(R.string.archive_goal_remaining_books_fmt, p.remainingCount)
                    },
                    progress = p,
                ),
            )
        }
    }

    val shape = BookdockShapeTokens.card
    val gradient = Brush.verticalGradient(
        listOf(
            accent.copy(alpha = if (colors.isDark) 0.14f else 0.075f),
            accent.copy(alpha = if (colors.isDark) 0.04f else 0.015f),
        ),
    )

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.archive_goals_title),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = colors.ink,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surface)
                .background(gradient)
                .border(0.75.dp, accent.copy(alpha = if (colors.isDark) 0.22f else 0.16f), shape)
                .clickable(role = Role.Button, onClick = onTapSettings)
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            val primary = items.firstOrNull()
            if (primary == null) {
                // Compact single-row empty state matching iOS emptyStateLayout
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Canvas(modifier = Modifier.size(width = 44.dp, height = 24.dp)) {
                        val stroke = 4.dp.toPx()
                        val inset = stroke / 2f
                        val diameter = minOf(size.width - stroke, (size.height - inset) * 2f)
                        drawArc(
                            color = accent.copy(alpha = 0.24f),
                            startAngle = 180f,
                            sweepAngle = 180f,
                            useCenter = false,
                            topLeft = Offset((size.width - diameter) / 2f, size.height - inset - diameter / 2f),
                            size = Size(diameter, diameter),
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                    Text(
                        text = stringResource(R.string.archive_goals_setup),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.archive_goals_start),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = accent,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            } else {
                val secondary = items.drop(1)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ReadingGoalArcGauge(metric = primary, accent = accent)
                    if (secondary.isNotEmpty()) {
                        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline.copy(alpha = 0.5f))
                        ReadingGoalSecondaryStrip(metrics = secondary, accent = accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingGoalArcGauge(metric: GoalMetricItem, accent: Color) {
    val colors = BookdockTheme.colors
    Box(
        modifier = Modifier
            .width(256.dp)
            .height(132.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 8.dp.toPx()
            val inset = strokeWidth / 2f
            val diameter = minOf(size.width - strokeWidth, (size.height - inset) * 2f)
            val left = (size.width - diameter) / 2f
            val top = size.height - inset - diameter / 2f
            val arcSize = Size(diameter, diameter)

            if (metric.progress.isOverflow) {
                val gapDeg = 4f
                val targetDeg = 180f * metric.overflowTargetFraction
                drawArc(
                    color = accent.copy(alpha = 0.42f),
                    startAngle = 180f,
                    sweepAngle = (targetDeg - gapDeg / 2f).coerceAtLeast(4f),
                    useCenter = false,
                    topLeft = Offset(left, top),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt),
                )
                val overStart = 180f + targetDeg + gapDeg / 2f
                drawArc(
                    color = accent,
                    startAngle = overStart,
                    sweepAngle = (360f - overStart).coerceAtLeast(4f),
                    useCenter = false,
                    topLeft = Offset(left, top),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt),
                )
            } else {
                drawArc(
                    color = accent.copy(alpha = 0.13f),
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(left, top),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
                val sweep = (metric.progress.clampedRatio * 180.0).toFloat()
                    .coerceAtLeast(if (metric.progress.hasProgress) 2f else 0f)
                if (sweep > 0f) {
                    drawArc(
                        color = accent,
                        startAngle = 180f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(left, top),
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                    )
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.padding(horizontal = 24.dp),
        ) {
            Text(
                text = metric.heroTitle,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = colors.inkSecondary,
            )
            if (metric.currentSeconds != null) {
                ArchiveDurationHeroText(
                    seconds = metric.currentSeconds,
                    numberSize = 44.sp,
                    unitSize = 16.sp,
                    numberWeight = FontWeight.Medium,
                )
            } else if (metric.currentBooks != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = metric.currentBooks.toString(),
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Medium,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        color = colors.ink,
                        modifier = Modifier.alignByBaseline(),
                    )
                    Text(
                        text = stringResource(R.string.archive_unit_books),
                        fontSize = 16.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when {
                    !metric.progress.hasProgress -> {
                        Text(
                            text = stringResource(R.string.archive_goals_target_fmt, metric.targetText),
                            fontSize = 13.sp,
                            color = colors.inkSecondary,
                        )
                    }
                    metric.progress.isCompleted -> {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = metric.remainingText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = accent,
                        )
                        if (metric.progress.isOverflow) {
                            Text(text = "·", fontSize = 13.sp, color = colors.inkTertiary)
                            Text(
                                text = "${metric.progress.percent}%",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = accent,
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = metric.remainingText,
                            fontSize = 13.sp,
                            color = colors.inkSecondary,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
private fun ReadingGoalSecondaryStrip(metrics: List<GoalMetricItem>, accent: Color) {
    val colors = BookdockTheme.colors
    if (metrics.size == 1) {
        val item = metrics.first()
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(text = item.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                if (item.progress.hasProgress) {
                    Text(
                        text = if (item.progress.isOverflow) "${item.remainingText} · ${item.progress.percent}%" else item.remainingText,
                        fontSize = 12.sp,
                        color = if (item.progress.isCompleted) accent else colors.inkTertiary,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(text = item.currentText, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                Text(text = "/ ${item.targetText}", fontSize = 12.sp, color = colors.inkSecondary)
            }
            GoalProgressBar(item, accent, heightDp = 5f)
        }
    } else {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            metrics.forEachIndexed { idx, item ->
                if (idx > 0) {
                    Box(modifier = Modifier.width(0.5.dp).height(34.dp).background(colors.hairline))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = item.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = item.currentText,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (item.progress.isCompleted) accent else colors.ink,
                        )
                        Text(text = "/ ${item.targetText}", fontSize = 11.5.sp, color = colors.inkSecondary)
                    }
                    GoalProgressBar(item, accent, heightDp = 4.5f)
                }
            }
        }
    }
}

@Composable
private fun GoalProgressBar(item: GoalMetricItem, accent: Color, heightDp: Float) {
    val h = heightDp.dp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(h)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.13f)),
    ) {
        if (item.progress.isOverflow) {
            Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(item.overflowTargetFraction)
                        .background(accent.copy(alpha = 0.42f)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight((1f - item.overflowTargetFraction).coerceAtLeast(0.1f))
                        .background(accent),
                )
            }
        } else {
            val fraction = item.progress.clampedRatio.toFloat()
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction.coerceAtLeast(if (item.progress.hasProgress) 0.03f else 0.0f))
                    .clip(CircleShape)
                    .background(accent),
            )
        }
    }
}

@Composable
private fun ArchiveSummarySection(
    weekSeconds: Int,
    todaySeconds: Int,
    totalSeconds: Int,
    totalNotes: Int,
    words: Int,
    dailyPoints: Map<String, Int>,
    dailyTargetSeconds: Int?,
    english: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val monday = LocalDate.now().with(java.time.DayOfWeek.MONDAY)
    val previous = (1L..7L).sumOf { dailyPoints[monday.minusDays(it).toString()] ?: 0 }
    val delta = weekSeconds - previous
    val change = stringResource(R.string.archive_vs_last_week,
        (if (delta > 0) "+" else "-") + formatArchiveDuration(kotlin.math.abs(delta), english))
    val subtitle = when {
        todaySeconds > 0 -> stringResource(R.string.archive_summary_today_fmt, formatArchiveDuration(todaySeconds, english)) +
            if (previous > 0 && delta > 0) " · " + change else ""
        previous > 0 && delta != 0 -> change
        weekSeconds > 0 -> stringResource(R.string.archive_summary_today_idle)
        else -> stringResource(R.string.archive_summary_week_idle)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(R.string.archive_summary_title),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = colors.ink,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(20.dp),
            )
        }

        BookdockGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.archive_summary_week),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                        )
                        ArchiveDurationHeroText(
                            seconds = weekSeconds,
                            numberSize = 30.sp,
                            unitSize = 14.sp,
                            numberWeight = FontWeight.Bold,
                        )
                        Text(
                            text = subtitle,
                            fontSize = 12.sp,
                            color = colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    WeeklyMiniBarChart(
                        dailyPoints = dailyPoints,
                        dailyTargetSeconds = dailyTargetSeconds,
                    )
                }

                if (totalSeconds > 0 || totalNotes > 0 || words >= 10000) {
                    HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (totalSeconds > 0) {
                            Text(
                                text = stringResource(R.string.archive_summary_total_fmt, formatArchiveDuration(totalSeconds, english)),
                                fontSize = 12.sp,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                color = colors.inkSecondary,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (totalNotes > 0 || words >= 10000) {
                            val parts = buildList {
                                if (words >= 10_000) add(formatArchiveWordsLong(words, english))
                                if (totalNotes > 0) add(stringResource(R.string.archive_summary_notes_fmt, totalNotes))
                            }
                            Text(
                                text = parts.joinToString(" · "),
                                fontSize = 12.sp,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                color = colors.inkTertiary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeeklyMiniBarChart(
    dailyPoints: Map<String, Int>,
    dailyTargetSeconds: Int?,
) {
    val colors = BookdockTheme.colors
    val accent = ArchiveTheme.chartAccent(colors.isDark)
    val today = LocalDate.now()
    val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val fmt = DateTimeFormatter.ISO_LOCAL_DATE
    val labels = listOf(
        stringResource(R.string.archive_weekday_mon),
        stringResource(R.string.archive_weekday_tue),
        stringResource(R.string.archive_weekday_wed),
        stringResource(R.string.archive_weekday_thu),
        stringResource(R.string.archive_weekday_fri),
        stringResource(R.string.archive_weekday_sat),
        stringResource(R.string.archive_weekday_sun),
    )
    val days = (0..6).map { offset ->
        val d = weekStart.plusDays(offset.toLong())
        Triple(labels[offset], dailyPoints[d.format(fmt)] ?: 0, d == today)
    }
    val maxSeconds = max(1, max(days.maxOf { it.second }, dailyTargetSeconds ?: 0))
    val barHeight = 46.dp

    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(modifier = Modifier.height(barHeight).width(122.dp)) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                days.forEach { (_, secs, isToday) ->
                    val ratio = secs.toFloat() / maxSeconds.toFloat()
                    val fillColor = when {
                        secs <= 0 -> colors.ink.copy(alpha = 0.08f)
                        dailyTargetSeconds != null -> if (secs >= dailyTargetSeconds) accent else accent.copy(alpha = 0.30f)
                        isToday -> accent
                        else -> accent.copy(alpha = 0.34f)
                    }
                    Box(modifier = Modifier.width(14.dp).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                        Box(
                            modifier = Modifier
                                .width(7.dp)
                                .height(if (secs > 0) max(8f, 46f * ratio).dp else 4.dp)
                                .clip(BookdockShapeTokens.segmentedThumb)
                                .background(fillColor),
                        )
                    }
                }
            }
            if (dailyTargetSeconds != null && days.any { it.second > 0 }) {
                val targetRatio = (dailyTargetSeconds.toFloat() / maxSeconds.toFloat()).coerceIn(0f, 1f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val y = (size.height * (1f - targetRatio)).coerceAtLeast(1f)
                    drawLine(
                        color = accent.copy(alpha = 0.45f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            days.forEach { (label, _, isToday) ->
                Box(modifier = Modifier.width(14.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = label,
                        fontSize = 10.sp,
                        fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isToday) accent else colors.inkSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArchiveBooksPreviewSection(
    bookStats: List<ArchiveBookStat>,
    resolveBook: (ArchiveBookStat) -> LibraryBookItem?,
    cover: ArchiveCover,
    english: Boolean,
    onOpenAllBooks: () -> Unit,
    onOpenBookArchive: (LibraryBookItem) -> Unit,
    modifier: Modifier = Modifier,
    onOpenArchiveStat: ((ArchiveBookStat) -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    val previewStats = bookStats.take(5)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (bookStats.isEmpty()) {
            Text(
                text = stringResource(R.string.archive_module_books),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = colors.ink,
            )
            BookdockGroupedCard {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.archive_empty_home),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                    )
                    Text(
                        text = stringResource(R.string.archive_books_empty_hint),
                        fontSize = 12.sp,
                        color = colors.inkTertiary,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.clickable(role = Role.Button, onClick = onOpenAllBooks),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.archive_module_books),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.ink,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(20.dp),
                )
            }
            BookdockGroupedCard {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                    previewStats.forEachIndexed { index, entry ->
                        val match = resolveBook(entry)
                        ArchiveBookPreviewRow(
                            stat = entry,
                            book = match,
                            cover = cover,
                            english = english,
                            onClick = when {
                                match != null -> ({ onOpenBookArchive(match) })
                                onOpenArchiveStat != null -> ({ onOpenArchiveStat(entry) })
                                else -> null
                            },
                        )
                        if (index < previewStats.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline, modifier = Modifier.padding(start = 62.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ArchiveBookPreviewRow(
    stat: ArchiveBookStat,
    book: LibraryBookItem?,
    cover: ArchiveCover,
    english: Boolean,
    onClick: (() -> Unit)?,
) {
    val colors = BookdockTheme.colors
    val parts = buildList {
        if (stat.durationSeconds > 0) add(formatArchiveDuration(stat.durationSeconds, english))
        if (stat.highlights > 0) add(stringResource(R.string.archive_books_highlights_fmt, stat.highlights))
        if (stat.ideas > 0) add(stringResource(R.string.archive_books_ideas_fmt, stat.ideas))
        if (stat.bookmarks > 0) add(stringResource(R.string.archive_books_bookmarks_fmt, stat.bookmarks))
        if (stat.reviews > 0) add(stringResource(R.string.archive_books_reviews_fmt, stat.reviews))
        if (stat.totalNotes == 0 && stat.reviews == 0) add(stringResource(R.string.archive_books_no_notes))
    }
    val summary = parts.joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        cover(stat, book, Modifier.width(48.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = stat.title.ifBlank { book?.title ?: stat.bookId },
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (stat.author.isNotBlank()) {
                Text(
                    text = stat.author,
                    fontSize = 12.sp,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = summary,
                fontSize = 12.sp,
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.inkTertiary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
internal fun ArchiveReadingNowCard(
    book: LibraryBookItem,
    coverBytes: ByteArray?,
    coverIdentity: String,
 ) {
    val colors = BookdockTheme.colors
    val authorText = book.authorNames.joinToString("、")
    val fraction = (book.progressPercent / 100.0).coerceIn(0.0, 1.0)
    Row(
        modifier = Modifier
            .width(236.dp)
            .bookdockShadow(
                shape = BookdockShapeTokens.card,
                radius = 8.dp,
                offsetY = 3.dp,
                lightAlpha = 0.06f,
                darkAlpha = 0.22f,
            )
            .clip(BookdockShapeTokens.card)
            .background(colors.surface)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCoverView(
            title = book.title,
            author = authorText,
            format = book.format,
            paletteSeed = book.paletteSeed,
            customPaletteId = book.customPaletteId,
            coverBytes = coverBytes,
            coverIdentity = coverIdentity,
            displayMode = CoverDisplayMode.FULL_BOTTOM,
            showPinnedBadge = false,
            showHiddenBadge = false,
            compact = true,
            modifier = Modifier.size(width = 48.dp, height = 66.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = book.title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (authorText.isNotBlank()) {
                Text(
                    text = authorText,
                    fontSize = 12.sp,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(colors.ink.copy(alpha = 0.08f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction.toFloat().coerceAtLeast(if (fraction > 0) 0.04f else 0f))
                            .clip(CircleShape)
                            .background(colors.ink.copy(alpha = 0.75f)),
                    )
                }
                Text(
                    text = "${(fraction * 100).toInt()}%",
                    fontSize = 11.sp,
                    color = colors.inkSecondary,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
internal fun ArchiveDurationHeroText(
    seconds: Int,
    numberSize: TextUnit,
    unitSize: TextUnit,
    numberWeight: FontWeight = FontWeight.Bold,
) {
    val colors = BookdockTheme.colors
    val tnumStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
    Row(Modifier.fitMetricWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        when {
            seconds <= 0 -> {
                Text("0", fontSize = numberSize, fontWeight = numberWeight, style = tnumStyle, color = colors.ink, modifier = Modifier.alignByBaseline())
                Text(stringResource(R.string.archive_unit_minutes), fontSize = unitSize, color = colors.inkSecondary, modifier = Modifier.alignByBaseline())
            }
            seconds < 60 -> {
                Text(stringResource(R.string.archive_duration_less_than_min), fontSize = numberSize, fontWeight = numberWeight, style = tnumStyle, color = colors.ink, modifier = Modifier.alignByBaseline())
                Text(stringResource(R.string.archive_unit_minutes), fontSize = unitSize, color = colors.inkSecondary, modifier = Modifier.alignByBaseline())
            }
            else -> {
                val totalMinutes = seconds / 60
                val hours = totalMinutes / 60
                val remMinutes = totalMinutes % 60
                if (hours > 0) {
                    Text("$hours", fontSize = numberSize, fontWeight = numberWeight, style = tnumStyle, color = colors.ink, modifier = Modifier.alignByBaseline())
                    Text(stringResource(R.string.archive_unit_hours), fontSize = unitSize, color = colors.inkSecondary, modifier = Modifier.alignByBaseline())
                    if (remMinutes > 0 && hours < 100) {
                        Spacer(Modifier.width(2.dp))
                        Text("$remMinutes", fontSize = numberSize, fontWeight = numberWeight, style = tnumStyle, color = colors.ink, modifier = Modifier.alignByBaseline())
                        Text(stringResource(R.string.archive_unit_min_short), fontSize = unitSize, color = colors.inkSecondary, modifier = Modifier.alignByBaseline())
                    }
                } else {
                    Text("$remMinutes", fontSize = numberSize, fontWeight = numberWeight, style = tnumStyle, color = colors.ink, modifier = Modifier.alignByBaseline())
                    Text(stringResource(R.string.archive_unit_minutes), fontSize = unitSize, color = colors.inkSecondary, modifier = Modifier.alignByBaseline())
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveModuleSettingsSheet(
    moduleOrder: List<ArchiveModule>,
    hiddenModules: Set<ArchiveModule>,
    onSetOrder: (List<ArchiveModule>) -> Unit,
    onToggleVisibility: (ArchiveModule, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ArchiveOrderSheet(
        title = stringResource(R.string.archive_customize_modules),
        items = moduleOrder,
        enabled = moduleOrder.toSet() - hiddenModules,
        label = { module ->
            stringResource(when (module) {
                ArchiveModule.GOALS -> R.string.archive_module_goals
                ArchiveModule.READING_NOW -> R.string.archive_module_reading_now
                ArchiveModule.SUMMARY -> R.string.archive_module_summary
                ArchiveModule.BOOKS -> R.string.archive_module_books
            })
        },
        onMove = onSetOrder, onToggle = onToggleVisibility, onDismiss = onDismiss,
    )
}

typealias ArchiveCover = @Composable (ArchiveBookStat, LibraryBookItem?, Modifier) -> Unit

@Composable
internal fun ArchiveCoverImage(
    stat: ArchiveBookStat,
    book: LibraryBookItem?,
    modifier: Modifier,
    scopeKey: String?,
    peek: (LibraryBookItem) -> ByteArray?,
    load: suspend (ArchiveBookStat, LibraryBookItem?, String?) -> ByteArray?,
) {
    val identity = book?.coverIdentity(scopeKey)
        ?: "archive:" + scopeKey + ":" + stat.bookId + ":" + (stat.coverKey ?: stat.coverUrl.orEmpty())
    androidx.compose.runtime.key(identity) {
        val bytes by produceState(book?.let(peek), identity) {
            if (value == null) value = load(stat, book, scopeKey)
        }
        BookCoverView(
            title = book?.title ?: stat.title, author = book?.displayAuthor ?: stat.author,
            format = book?.format ?: stat.format.orEmpty(), paletteSeed = book?.paletteSeed ?: stat.bookId,
            customPaletteId = book?.customPaletteId ?: stat.coverPaletteId,
            coverBytes = bytes, coverIdentity = identity, displayMode = CoverDisplayMode.FULL_BOTTOM,
            compact = true, modifier = modifier.aspectRatio(0.72f),
        )
    }
}
