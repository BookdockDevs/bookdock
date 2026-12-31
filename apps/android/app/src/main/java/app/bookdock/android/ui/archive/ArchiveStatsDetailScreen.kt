package app.bookdock.android.ui.archive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveBookStat
import app.bookdock.android.model.ArchiveDailyPoint
import app.bookdock.android.model.ArchiveStatsRange
import app.bookdock.android.model.ArchiveSummaryCard
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.formatArchiveDuration
import app.bookdock.android.model.formatArchiveDurationShort
import app.bookdock.android.model.summaryCardComparison
import app.bookdock.android.model.summaryCardContent
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.theme.BookdockTheme
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

private enum class TaxonomyTab {
    CATEGORY,
    TAG,
}

@Composable
fun ArchiveStatsDetailScreen(
    cover: ArchiveCover,
    state: AppUiState,
    resolveBook: (ArchiveBookStat) -> LibraryBookItem?,
    onSelectRange: (ArchiveStatsRange) -> Unit,
    onSelectPeriodOffset: (Int) -> Unit,
    onSaveSummaryCards: (List<ArchiveSummaryCard>, Set<ArchiveSummaryCard>) -> Unit,
    onResetSummaryCards: () -> Unit,
    onSetSummaryComparison: (Boolean) -> Unit,
    onSelectDay: (String?) -> Unit,
    onRetryStats: () -> Unit,
    onRetryComparison: () -> Unit,
    onOpenTagBooks: (String) -> Unit,
    onOpenArchiveStat: (ArchiveBookStat) -> Unit,
    onOpenBookArchive: (LibraryBookItem) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    var showWeekPicker by remember { mutableStateOf(false) }
    val isEnglish = LocalConfiguration.current.locales.get(0)?.language == "en"
    var taxonomyTab by remember { mutableStateOf(TaxonomyTab.CATEGORY) }
    var selectedTrendKey by remember(state.archiveStatsRange, state.archivePeriodOffset) { mutableStateOf(state.archiveSelectedDay?.takeIf { it.length == 10 && state.archiveStatsRange in listOf(ArchiveStatsRange.WEEK, ArchiveStatsRange.MONTH) }) }
    var selectedHeatmapDay by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var yearMenuExpanded by remember { mutableStateOf(false) }
    var showMonthJumpDialog by remember { mutableStateOf(false) }
    var showCardEditor by remember { mutableStateOf(false) }

    val snapshot = state.archiveStatsDetail ?: app.bookdock.android.model.ArchiveStatsSnapshot(range = state.archiveStatsRange)
    val range = state.archiveStatsRange
    val offset = if (range == ArchiveStatsRange.ALL) 0 else state.archivePeriodOffset
    val selectedDay = state.archiveSelectedDay
    // Metrics/breakdowns follow selectedDay drilldown (iOS detailSnapshot); trend & heatmap keep main snapshot.
    val dayUnavailable = selectedDay != null && state.archiveDaySnapshot == null
    val detailSnapshot = if (selectedDay != null) state.archiveDaySnapshot ?: app.bookdock.android.model.ArchiveStatsSnapshot() else snapshot
    val rangeSeconds = snapshot.summary.scopeSeconds

    val metrics = if (range == ArchiveStatsRange.YEAR || range == ArchiveStatsRange.ALL)
        listOf(TrendMetric.TIME, TrendMetric.WORDS, TrendMetric.DAYS, TrendMetric.FINISHED)
    else listOf(TrendMetric.TIME, TrendMetric.WORDS)
    var metric by remember(range) { mutableStateOf(TrendMetric.TIME) }
    val buckets = remember(snapshot.daily, range, offset) {
        val today = LocalDate.now()
        val keys = when (range) {
            ArchiveStatsRange.WEEK, ArchiveStatsRange.MONTH -> {
                val (from, to) = app.bookdock.android.data.device.DeviceReadingStatistics.dateBounds(range, today, offset)
                val first = LocalDate.parse(from)
                (0L..ChronoUnit.DAYS.between(first, LocalDate.parse(to))).map { first.plusDays(it).toString() }
            }
            ArchiveStatsRange.YEAR -> (1..12).map { java.time.YearMonth.of(today.year + offset, it).toString() }
            ArchiveStatsRange.ALL -> {
                val years = snapshot.daily.mapNotNull { it.date.take(4).toIntOrNull() }
                if (years.isEmpty()) emptyList() else (years.min()..years.max()).map { it.toString() }
            }
        }
        val grouped = snapshot.daily.groupBy { it.date.take(keys.firstOrNull()?.length ?: 10) }
        keys.associateWith { grouped[it].orEmpty() }
    }
    val keys = buckets.keys.toList()
    val values = remember(buckets, metric) {
        buckets.values.map { days ->
            when (metric) {
                TrendMetric.WORDS -> if (days.isEmpty()) 0 else days.mapNotNull { it.totalWordsRead }.takeIf { it.isNotEmpty() }?.sum()
                TrendMetric.DAYS -> days.count { it.durationSeconds >= 60 }
                TrendMetric.FINISHED -> days.flatMap { it.finishedBookIds }.distinct().size
                else -> days.sumOf { it.durationSeconds }
            }
        }
    }
    val selectedIndex = keys.indexOf(selectedTrendKey)
    val current = if (selectedIndex >= 0) values[selectedIndex] else when (metric) {
        TrendMetric.WORDS -> detailSnapshot.summary.scopeWordsRead ?: detailSnapshot.daily.mapNotNull { it.totalWordsRead }.takeIf { it.isNotEmpty() }?.sum()
        TrendMetric.DAYS -> detailSnapshot.daily.count { it.durationSeconds >= 60 }
        TrendMetric.FINISHED -> detailSnapshot.summary.scopeFinishedBooks
        else -> if (selectedDay != null) detailSnapshot.summary.scopeSeconds else rangeSeconds
    }
    val totalLabel = when (range) {
        ArchiveStatsRange.WEEK -> if (offset == 0) R.string.archive_stats_total_week else R.string.archive_stats_total_week_past
        ArchiveStatsRange.MONTH -> if (offset == 0) R.string.archive_stats_total_month else R.string.archive_stats_total_month_past
        ArchiveStatsRange.YEAR -> if (offset == 0) R.string.archive_stats_total_year else R.string.archive_stats_total_year_past
        ArchiveStatsRange.ALL -> R.string.archive_stats_total_all
    }
    val returnLabelRes = when (range) {
        ArchiveStatsRange.WEEK -> R.string.archive_current_week
        ArchiveStatsRange.MONTH -> R.string.archive_current_month
        ArchiveStatsRange.YEAR -> R.string.archive_current_year
        ArchiveStatsRange.ALL -> null
    }
    val dateTitle = remember(range, offset) {
        val today = LocalDate.now()
        val md = DateTimeFormatter.ofPattern("M/d")
        when (range) {
            ArchiveStatsRange.WEEK -> {
                val start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(offset.toLong())
                "${start.format(md)} – ${start.plusDays(6).format(md)}"
            }
            ArchiveStatsRange.MONTH -> {
                val start = today.withDayOfMonth(1).plusMonths(offset.toLong())
                "${start.year}-${start.monthValue.toString().padStart(2, '0')}"
            }
            ArchiveStatsRange.YEAR -> today.plusYears(offset.toLong()).year.toString()
            ArchiveStatsRange.ALL -> null
        }
    }

    LaunchedEffect(state.archiveSelectedDay) {
        if (state.archiveSelectedDay == null) {
            if (range == ArchiveStatsRange.WEEK || range == ArchiveStatsRange.MONTH) selectedTrendKey = null
            selectedHeatmapDay = null
        }
    }

    val chartColor = ArchiveTheme.chartAccent(colors.isDark)
    val amberColor = ArchiveTheme.amberAccent(colors.isDark)
    val indigoColor = ArchiveTheme.indigoAccent(colors.isDark)
    val plumColor = ArchiveTheme.plumAccent(colors.isDark)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onBack)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.action_back),
                    tint = colors.ink,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = stringResource(R.string.action_back),
                    fontSize = 15.sp,
                    color = colors.ink,
                )
            }
            Text(
                text = stringResource(R.string.archive_summary_title),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.align(Alignment.Center),
            )
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (range != ArchiveStatsRange.ALL && offset < 0 && returnLabelRes != null) {
                    Text(
                        text = stringResource(returnLabelRes),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = chartColor,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onSelectPeriodOffset(0) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
                Box {
                    Icon(
                        imageVector = Icons.Outlined.MoreHoriz,
                        contentDescription = stringResource(R.string.archive_more_actions),
                        tint = colors.ink,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { moreMenuExpanded = true }
                            .padding(6.dp),
                    )
                    BookdockPopupMenu(
                        expanded = moreMenuExpanded,
                        onDismissRequest = { moreMenuExpanded = false },
                    ) {
                        BookdockMenuItem(
                            text = stringResource(R.string.archive_edit_cards),
                            onClick = {
                                moreMenuExpanded = false
                                showCardEditor = true
                            },
                        )
                        BookdockMenuDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSetSummaryComparison(!state.archiveSummaryComparison) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.archive_comparison_toggle),
                                fontSize = 14.5.sp,
                                color = colors.ink,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                            BookdockSwitch(
                                checked = state.archiveSummaryComparison,
                                onCheckedChange = onSetSummaryComparison,
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BookdockSegmentedControl(
                options = ArchiveStatsRange.entries.map { item ->
                    stringResource(when (item) {
                        ArchiveStatsRange.WEEK -> R.string.archive_stats_period_week
                        ArchiveStatsRange.MONTH -> R.string.archive_stats_period_month
                        ArchiveStatsRange.YEAR -> R.string.archive_stats_period_year
                        ArchiveStatsRange.ALL -> R.string.archive_stats_period_all
                    })
                },
                selectedIndex = range.ordinal,
                onSelect = { index ->
                    selectedHeatmapDay = null
                    selectedTrendKey = null
                    onSelectRange(ArchiveStatsRange.entries[index])
                },
            )

            if (dateTitle != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { onSelectPeriodOffset(offset - 1) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    when (range) {
                                        ArchiveStatsRange.YEAR -> yearMenuExpanded = true
                                        ArchiveStatsRange.WEEK -> showWeekPicker = true
                                        ArchiveStatsRange.MONTH -> showMonthJumpDialog = true
                                        ArchiveStatsRange.ALL -> Unit
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = dateTitle,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                            )
                            Icon(
                                imageVector = Icons.Outlined.ArrowDropDown,
                                contentDescription = null,
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (range == ArchiveStatsRange.YEAR) {
                            val currentYear = LocalDate.now().year
                            BookdockPopupMenu(
                                expanded = yearMenuExpanded,
                                onDismissRequest = { yearMenuExpanded = false },
                            ) {
                                (currentYear downTo currentYear - 10).forEach { year ->
                                    BookdockMenuItem(
                                        text = year.toString(),
                                        selected = offset == (year - currentYear),
                                        onClick = {
                                            yearMenuExpanded = false
                                            onSelectPeriodOffset(year - currentYear)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    val canGoForward = offset < 0
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canGoForward, role = Role.Button) { onSelectPeriodOffset(offset + 1) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = if (canGoForward) colors.ink else colors.inkTertiary.copy(alpha = 0.35f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            if (selectedDay != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.Start)
                        .clip(BookdockShapeTokens.capsule)
                        .background(chartColor.copy(alpha = 0.12f))
                        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = selectedDay,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = chartColor,
                    )
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.action_clear),
                        tint = chartColor,
                        modifier = Modifier
                            .size(26.dp)
                            .clickable(role = Role.Button) { onSelectDay(null) }
                            .padding(6.dp),
                    )
                }
            }

            // Trend chart card
            BookdockGroupedCard {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = (selectedTrendKey ?: selectedDay ?: stringResource(totalLabel)) +
                                    if (metric == TrendMetric.TIME) "" else " · " + stringResource(metric.label),
                                fontSize = 12.5.sp, color = colors.inkSecondary, modifier = Modifier.weight(1f),
                            )
                            TrendSwitch(metric, chartColor) { metric = metrics[(metrics.indexOf(metric) + 1) % metrics.size] }
                        }
                        if (dayUnavailable && selectedIndex < 0) {
                            if (state.archiveDayLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Text(
                                    stringResource(R.string.archive_load_failed) + " · " + stringResource(R.string.action_retry),
                                    modifier = Modifier.clickable(role = Role.Button) { onSelectDay(selectedDay) }.padding(vertical = 12.dp),
                                )
                            }
                        } else if (metric != TrendMetric.TIME) {
                            val formatted = current?.let { count ->
                                stringResource(when (metric) {
                                    TrendMetric.DAYS -> R.string.archive_metric_days_fmt
                                    TrendMetric.FINISHED -> R.string.archive_metric_books_fmt
                                    else -> R.string.archive_words_fmt
                                }, count)
                            } ?: "—"
                            Text(formatted, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = colors.ink)
                        } else ArchiveDurationHeroText(
                            seconds = current ?: 0,
                            numberSize = 30.sp,
                            unitSize = 14.sp,
                            numberWeight = FontWeight.Bold,
                        )
                    }
                    if (state.archiveStatsFailed) {
                        Text(stringResource(R.string.archive_load_failed) + " · " + stringResource(R.string.action_retry),
                            Modifier.clickable(onClick = onRetryStats).padding(8.dp), color = colors.destructive)
                    }
                    if (state.archiveStatsDetail == null && !state.archiveStatsFailed) {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(92.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = colors.inkSecondary,
                            )
                        }
                    } else if (state.archiveStatsDetail == null) {
                        Spacer(Modifier.height(8.dp))
                    } else if (snapshot.daily.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(72.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.archive_empty_stats),
                                fontSize = 13.5.sp,
                                color = colors.inkSecondary,
                            )
                        }
                    } else {
                        val labels = keys.mapIndexed { i, key ->
                            when (range) {
                                ArchiveStatsRange.WEEK -> LocalDate.parse(key).dayOfWeek.getDisplayName(
                                    java.time.format.TextStyle.NARROW, LocalConfiguration.current.locales[0])
                                ArchiveStatsRange.MONTH -> if (i == 0 || (i + 1) % 5 == 0) (i + 1).toString() else ""
                                ArchiveStatsRange.YEAR -> (i + 1).toString()
                                ArchiveStatsRange.ALL -> key
                            }
                        }
                        ArchiveBars(values.map { it?.toFloat() ?: 0f }, labels, metric, chartColor, selectedIndex,
                            scrollable = range == ArchiveStatsRange.ALL) { i ->
                            val next = keys[i].takeUnless { it == selectedTrendKey }
                            selectedTrendKey = next
                            selectedHeatmapDay = null
                            if (range == ArchiveStatsRange.WEEK || range == ArchiveStatsRange.MONTH) onSelectDay(next)
                            else if (selectedDay != null) onSelectDay(null)
                        }
                    }
                }
            }

            // Customizable metric card grid (2 columns, matches iOS ArchiveMetricGrid)
            val enabledCards = state.archiveSummaryCardOrder.filter { it in state.enabledArchiveSummaryCards }
            if (selectedDay == null && state.archiveComparisonFailed) {
                Text(
                    stringResource(R.string.archive_comparison_toggle) + " · " + stringResource(R.string.action_retry),
                    modifier = Modifier.clickable(role = Role.Button, onClick = onRetryComparison).padding(vertical = 12.dp),
                )
            }
            if (!dayUnavailable) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                enabledCards.chunked(2).forEach { rowCards ->
                    Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        rowCards.forEach { card ->
                            val accent = when (card) {
                                ArchiveSummaryCard.DURATION, ArchiveSummaryCard.AVERAGE -> chartColor
                                ArchiveSummaryCard.DAYS, ArchiveSummaryCard.PEAK -> amberColor
                                ArchiveSummaryCard.BOOKS, ArchiveSummaryCard.STREAK -> indigoColor
                                ArchiveSummaryCard.WORDS, ArchiveSummaryCard.FINISHED -> plumColor
                            }
                            val content = summaryCardContent(card, detailSnapshot, range, selectedDay, isEnglish)
                            val comparison = summaryCardComparison(card, detailSnapshot, state.archiveComparisonSnapshot, selectedDay, isEnglish)
                            ArchiveMetricTile(
                                key = card.wire,
                                label = stringResource(card.labelRes()),
                                value = content.value,
                                unit = content.unit,
                                comparisonText = comparison,
                                accent = accent,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                        if (rowCards.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            if (range == ArchiveStatsRange.YEAR || range == ArchiveStatsRange.ALL) {
                YearlyHeatmapCard(
                    yearlyDaily = snapshot.yearlyDaily,
                    selectedDay = selectedHeatmapDay,
                    accent = chartColor,
                    english = isEnglish,
                    onSelectDay = { day ->
                        val next = if (selectedHeatmapDay?.first == day?.first) null else day
                        selectedHeatmapDay = next
                        selectedTrendKey = null
                        onSelectDay(next?.first)
                    },
                )
            }

            if (!dayUnavailable) ArchiveHours(detailSnapshot.hourly, isEnglish)

            if (detailSnapshot.byCategory.isNotEmpty() || detailSnapshot.byTag.isNotEmpty()) {
                var donut by remember { mutableStateOf(true) }
                val both = detailSnapshot.byCategory.isNotEmpty() && detailSnapshot.byTag.isNotEmpty()
                val tags = detailSnapshot.byCategory.isEmpty() || (both && taxonomyTab == TaxonomyTab.TAG)
                val uncategorized = stringResource(R.string.directory_uncategorized)
                val rows = (if (tags) detailSnapshot.byTag.map { it.name to it.durationSeconds }
                    else detailSnapshot.byCategory.map { it.label.ifBlank { uncategorized } to it.durationSeconds })
                    .sortedByDescending { it.second }.take(5)
                val palette = listOf(chartColor, indigoColor, amberColor, plumColor, colors.destructive)
                val total = rows.sumOf { it.second }.coerceAtLeast(1)
                BookdockGroupedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.archive_preferences), Modifier.weight(1f), color = colors.ink,
                                fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            if (both) BookdockSegmentedControl(
                                listOf(stringResource(R.string.metadata_field_category), stringResource(R.string.metadata_field_tags)),
                                taxonomyTab.ordinal, { taxonomyTab = TaxonomyTab.entries[it] }, Modifier.width(128.dp))
                            Icon(if (donut) Icons.Outlined.BarChart else Icons.Outlined.PieChart,
                                stringResource(R.string.archive_switch_chart),
                                Modifier.size(36.dp).clip(CircleShape).clickable { donut = !donut }.padding(7.dp), tint = chartColor)
                        }
                        if (donut) Box(Modifier.align(Alignment.CenterHorizontally).size(166.dp), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.fillMaxSize().padding(13.dp)) {
                                var angle = -90f
                                rows.forEachIndexed { index, (_, seconds) ->
                                    val sweep = 360f * seconds / total
                                    drawArc(palette[index], angle, (sweep - 1f).coerceAtLeast(0f), false,
                                        style = Stroke(width = 24.dp.toPx()))
                                    angle += sweep
                                }
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(formatArchiveDurationShort(total, isEnglish), color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(stringResource(if (tags) R.string.archive_tag_count else R.string.archive_category_count, rows.size),
                                    color = colors.inkSecondary, fontSize = 11.sp)
                            }
                        }
                        rows.forEachIndexed { index, (name, seconds) ->
                            val openTag: (() -> Unit)? = if (tags) ({ onOpenTagBooks(name) }) else null
                            if (donut) Row(Modifier.fillMaxWidth().clickable(enabled = tags) { openTag?.invoke() },
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(9.dp).background(palette[index], CircleShape))
                                Text(name, Modifier.weight(1f), color = colors.ink, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(formatArchiveDurationShort(seconds, isEnglish), color = colors.inkSecondary, fontSize = 12.sp)
                            } else StatsBarRow(name, formatArchiveDurationShort(seconds, isEnglish),
                                seconds.toFloat() / rows.first().second.coerceAtLeast(1), palette[index], openTag)
                        }
                    }
                }
            }

            val ranked = detailSnapshot.byBook.filter { it.durationSeconds > 0 }.sortedByDescending { it.durationSeconds }
            if (ranked.isNotEmpty()) {
                var expanded by remember(ranked) { mutableStateOf(false) }
                BookdockGroupedCard {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.archive_section_by_book), Modifier.padding(bottom = 6.dp),
                            fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                        (if (expanded) ranked else ranked.take(10)).forEachIndexed { index, entry ->
                            val match = resolveBook(entry)
                            val metadata = state.archiveBooks.firstOrNull { it.bookId == entry.bookId && it.isDevice == entry.isDevice } ?: entry
                            if (index > 0) HorizontalDivider(modifier = Modifier.padding(start = 50.dp), thickness = 0.5.dp, color = colors.hairline)
                            Row(Modifier.fillMaxWidth().clickable {
                                if (match != null) onOpenBookArchive(match) else onOpenArchiveStat(metadata)
                            }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                cover(metadata, match, Modifier.width(38.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(entry.title.ifBlank { metadata.title }, color = colors.ink, fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val subtitle = listOfNotNull(entry.author.ifBlank { metadata.author }.takeIf { it.isNotBlank() },
                                        entry.days.takeIf { it > 0 }?.let { stringResource(R.string.archive_read_days, it) }).joinToString(" · ")
                                    if (subtitle.isNotBlank()) Text(subtitle, color = colors.inkSecondary, fontSize = 12.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(formatArchiveDuration(entry.durationSeconds, isEnglish), color = colors.inkSecondary, fontSize = 12.sp)
                                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(14.dp), tint = colors.inkTertiary)
                            }
                        }
                        if (!expanded && ranked.size > 10) Text(stringResource(R.string.archive_show_ranked, ranked.size),
                            Modifier.align(Alignment.CenterHorizontally).clickable { expanded = true }.padding(10.dp), color = chartColor)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showCardEditor) {
        SummaryCardEditorSheet(
            order = state.archiveSummaryCardOrder,
            enabled = state.enabledArchiveSummaryCards,
            onSave = onSaveSummaryCards,
            onReset = onResetSummaryCards,
            onDismiss = { showCardEditor = false },
        )
    }

    if (showWeekPicker) {
        val monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        ArchiveDateDialog(monday.plusWeeks(offset.toLong()), true, { showWeekPicker = false }) { selected ->
            showWeekPicker = false
            val chosen = selected.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            onSelectPeriodOffset(ChronoUnit.WEEKS.between(monday, chosen).toInt().coerceAtMost(0))
        }
    }

    if (showMonthJumpDialog) {
        val today = LocalDate.now()
        var jumpYear by remember { mutableIntStateOf(today.plusMonths(offset.toLong()).year) }
        var jumpMonth by remember { mutableIntStateOf(today.plusMonths(offset.toLong()).monthValue) }
        var yearDropdown by remember { mutableStateOf(false) }
        val maxMonth = if (jumpYear == today.year) today.monthValue else 12
        val effectiveMonth = jumpMonth.coerceIn(1, maxMonth)

        BookdockDialog(
            onDismissRequest = { showMonthJumpDialog = false },
            title = stringResource(R.string.archive_period_select_month),
            body = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.archive_period_year_label),
                        fontSize = 14.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(BookdockShapeTokens.control)
                                .background(colors.ink.copy(alpha = 0.06f))
                                .clickable { yearDropdown = true }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(jumpYear.toString(), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(18.dp))
                        }
                        BookdockPopupMenu(expanded = yearDropdown, onDismissRequest = { yearDropdown = false }) {
                            ((today.year - 15)..today.year).reversed().forEach { y ->
                                BookdockMenuItem(
                                    text = y.toString(),
                                    selected = y == jumpYear,
                                    onClick = {
                                        jumpYear = y
                                        if (y == today.year && jumpMonth > today.monthValue) jumpMonth = today.monthValue
                                        yearDropdown = false
                                    },
                                )
                            }
                        }
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    (1..12).toList().chunked(4).forEach { monthRow ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            monthRow.forEach { m ->
                                val enabledMonth = m <= maxMonth
                                val selected = m == effectiveMonth
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(BookdockShapeTokens.control)
                                        .background(
                                            when {
                                                selected -> chartColor.copy(alpha = 0.18f)
                                                enabledMonth -> colors.ink.copy(alpha = 0.05f)
                                                else -> Color.Transparent
                                            },
                                        )
                                        .clickable(enabled = enabledMonth) { jumpMonth = m }
                                        .padding(vertical = 9.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(R.string.archive_period_month_fmt, m),
                                        fontSize = 13.5.sp,
                                        color = if (enabledMonth) colors.ink else colors.inkTertiary.copy(alpha = 0.35f),
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            actions = {
                BookdockMenuDivider()
                BookdockDialogAction(
                    text = stringResource(R.string.archive_confirm_period),
                    emphasized = true,
                    onClick = {
                        val diff = (jumpYear - today.year) * 12 + (effectiveMonth - today.monthValue)
                        onSelectPeriodOffset(diff.coerceAtMost(0))
                        showMonthJumpDialog = false
                    },
                )
                BookdockMenuDivider()
                BookdockDialogAction(
                    text = stringResource(R.string.action_cancel),
                    onClick = { showMonthJumpDialog = false },
                )
            },
        )
    }
}

@Composable
private fun YearlyHeatmapCard(
    yearlyDaily: List<ArchiveDailyPoint>,
    selectedDay: Pair<String, Int>?,
    accent: Color,
    english: Boolean,
    onSelectDay: (Pair<String, Int>?) -> Unit,
) {
    val colors = BookdockTheme.colors
    val dailyMap = remember(yearlyDaily) { yearlyDaily.associate { it.date to it.durationSeconds } }
    val activeDays = remember(yearlyDaily) { yearlyDaily.count { it.durationSeconds >= 60 } }
    val today = remember { LocalDate.now() }
    val fmt = remember { DateTimeFormatter.ISO_LOCAL_DATE }
    val weeks = remember(dailyMap, today) {
        val thisWeekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val firstWeekStart = thisWeekStart.minusWeeks(51)
        (0..51).map { w ->
            (0..6).map { d ->
                val date = firstWeekStart.plusWeeks(w.toLong()).plusDays(d.toLong())
                val key = date.format(fmt)
                val isFuture = date.isAfter(today)
                Triple(key, if (isFuture) 0 else (dailyMap[key] ?: 0), isFuture)
            }
        }
    }
    val scrollState = rememberScrollState()
    LaunchedEffect(weeks.size) {
        scrollState.scrollTo(scrollState.maxValue)
    }

    fun cellColor(secs: Int, isFuture: Boolean): Color = when {
        isFuture -> Color.Transparent
        secs < 60 -> colors.ink.copy(alpha = 0.08f)
        secs < 1800 -> accent.copy(alpha = 0.25f)
        secs < 3600 -> accent.copy(alpha = 0.48f)
        secs < 7200 -> accent.copy(alpha = 0.72f)
        else -> accent
    }

    BookdockGroupedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.archive_heatmap_title),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (selectedDay != null) {
                        "${selectedDay.first} · ${formatArchiveDuration(selectedDay.second, english)}"
                    } else {
                        stringResource(R.string.archive_heatmap_active_fmt, activeDays)
                    },
                    fontSize = 12.sp,
                    color = colors.inkSecondary,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                weeks.forEach { week ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        week.forEach { (key, secs, isFuture) ->
                            val isSelected = selectedDay?.first == key
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .clip(RoundedCornerShape(2.5.dp))
                                    .background(cellColor(secs, isFuture))
                                    .then(
                                        if (isSelected) Modifier.border(1.2.dp, accent, RoundedCornerShape(2.5.dp))
                                        else Modifier,
                                    )
                                    .clickable(enabled = !isFuture) {
                                        onSelectDay(key to secs)
                                    },
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = stringResource(R.string.archive_heatmap_less), fontSize = 10.sp, color = colors.inkTertiary)
                Spacer(Modifier.size(4.dp))
                listOf(0, 600, 1800, 3600, 7200).forEach { level ->
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(cellColor(level, false)),
                    )
                    Spacer(Modifier.size(3.dp))
                }
                Text(text = stringResource(R.string.archive_heatmap_more), fontSize = 10.sp, color = colors.inkTertiary)
            }
        }
    }
}

@Composable
private fun StatsBarRow(
    label: String,
    valueText: String,
    fraction: Float,
    accent: Color,
    onClick: (() -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                fontSize = 13.5.sp,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            Text(text = valueText, fontSize = 12.5.sp, color = colors.inkSecondary)
            if (onClick != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(colors.ink.copy(alpha = 0.06f))) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0.03f, 1f))
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.85f)),
            )
        }
    }
}
