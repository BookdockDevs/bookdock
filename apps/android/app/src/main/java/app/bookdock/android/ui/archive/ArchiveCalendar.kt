package app.bookdock.android.ui.archive

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.epochMillisToIsoDate
import app.bookdock.android.model.ArchiveDailyPoint
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.ReadingCompletion
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDualWheelPicker
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.theme.BookdockTheme
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

@Composable
internal fun BookArchiveCalendarCard(
    daily: List<ArchiveDailyPoint>, earliestDate: String?, completions: List<ReadingCompletion>, selectedDate: String?,
    accent: Color, onSelectDate: (String) -> Unit,
) {
    val days = remember(daily) { daily.filter { it.durationSeconds > 0 }.associate { it.date to it.durationSeconds } }
    val start = earliestDate ?: days.keys.minOrNull()
    val ends = remember(completions) { completions.map { epochMillisToIsoDate(it.completedAt, ZoneId.systemDefault()) }.toSet() }
    val months = remember(days, ends, start) {
        (days.keys + ends + listOfNotNull(start)).mapNotNull { runCatching { YearMonth.from(LocalDate.parse(it)) }.getOrNull() }.distinct().sorted()
    }
    if (months.isEmpty()) return
    val colors = BookdockTheme.colors
    val startTint = ArchiveTheme.startTeal(colors.isDark)
    val endTint = ArchiveTheme.endOrange(colors.isDark)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ArchiveHeading(R.string.archive_calendar)
        BookdockGroupedCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (months.size == 1) {
                    MonthGrid(months.first(), selectedDate, days, start, ends, onDay = onSelectDate)
                } else {
                    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = months.lastIndex)
                    LazyRow(state = scroll, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(months.size) { i ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (i > 0) {
                                    val gap = ChronoUnit.MONTHS.between(months[i - 1], months[i]) - 1
                                    if (gap > 0) Text(stringResource(R.string.archive_month_gap, gap),
                                        Modifier.padding(end = 16.dp), color = colors.inkSecondary, fontSize = 11.sp)
                                }
                                Box(Modifier.width(214.dp)) {
                                    MonthGrid(months[i], selectedDate, days, start, ends, onDay = onSelectDate)
                                }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("S" to R.string.archive_started_label, "E" to R.string.archive_finished_label,
                        "" to R.string.archive_read_label).forEach { (mark, label) ->
                        Badge(mark, when (mark) { "E" -> endTint; "S" -> startTint; else -> accent })
                        Text(stringResource(label), fontSize = 11.sp, color = colors.inkSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun Badge(mark: String, tint: Color) {
    Box(Modifier.size(14.dp).background(tint, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
        Text(mark, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 9.sp, lineHeight = 10.sp)
    }
}

@Composable
private fun MonthGrid(
    month: YearMonth, selected: String?, days: Map<String, Int> = emptyMap(), start: String? = null,
    ends: Set<String> = emptySet(), week: Boolean = false, changeMonth: ((YearMonth) -> Unit)? = null,
    onDay: (String) -> Unit,
) {
    val colors = BookdockTheme.colors
    val accent = ArchiveTheme.chartAccent(colors.isDark)
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = DateTimeFormatter.ofPattern(if (locale.language == "zh") "yyyy年M月" else "MMM yyyy", locale)
    val offset = month.atDay(1).dayOfWeek.value - 1
    val today = LocalDate.now()
    val monday = if (week && selected != null) LocalDate.parse(selected).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) else null
    var pickingMonthYear by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (changeMonth != null) {
                Row(
                    modifier = Modifier
                        .clip(BookdockShapeTokens.control)
                        .background(if (pickingMonthYear) colors.ink.copy(alpha = 0.08f) else Color.Transparent)
                        .clickable { pickingMonthYear = !pickingMonthYear }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = month.format(dateFormat),
                        fontSize = 14.sp,
                        color = colors.ink,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier
                            .size(16.dp)
                            .rotate(if (pickingMonthYear) 90f else 0f),
                        tint = if (pickingMonthYear) colors.ink else colors.inkSecondary,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (!pickingMonthYear) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, month.minusMonths(1).format(dateFormat),
                        Modifier.size(36.dp).clip(CircleShape).clickable { changeMonth(month.minusMonths(1)) }.padding(6.dp), tint = colors.ink)
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, month.plusMonths(1).format(dateFormat),
                        Modifier.size(36.dp).clip(CircleShape).clickable(enabled = month < YearMonth.now()) {
                            changeMonth(month.plusMonths(1))
                        }.padding(6.dp), tint = if (month < YearMonth.now()) colors.ink else colors.inkTertiary)
                }
            } else {
                Text(month.format(dateFormat), Modifier.weight(1f), fontSize = 14.sp, color = colors.ink, fontWeight = FontWeight.SemiBold)
            }
        }
        if (pickingMonthYear && changeMonth != null) {
            val years = remember(today.year) { ((today.year - 25)..today.year).toList() }
            val maxMonth = if (month.year == today.year) today.monthValue else 12
            val months = remember(maxMonth) { (1..maxMonth).toList() }
            val monthSuffix = stringResource(R.string.archive_period_month_fmt, 0).removePrefix("0")
            BookdockDualWheelPicker(
                firstItems = years,
                firstSelectedIndex = (month.year - years.first()).coerceIn(0, years.lastIndex),
                onFirstSelectedIndexChange = { index ->
                    val nextYear = years[index]
                    val nextMaxMonth = if (nextYear == today.year) today.monthValue else 12
                    changeMonth(YearMonth.of(nextYear, month.monthValue.coerceAtMost(nextMaxMonth)))
                },
                firstItemLabel = { it.toString() },
                secondItems = months,
                secondSelectedIndex = (month.monthValue - 1).coerceIn(0, months.lastIndex),
                onSecondSelectedIndexChange = { index ->
                    changeMonth(YearMonth.of(month.year, months[index]))
                },
                secondItemLabel = { "$it$monthSuffix" },
                itemHeight = 34.dp,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        } else {
            Row {
                DayOfWeek.entries.forEach { day ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(day.getDisplayName(TextStyle.NARROW, locale), color = colors.inkSecondary, fontSize = 11.sp)
                    }
                }
            }
            repeat((offset + month.lengthOfMonth() + 6) / 7) { row ->
                Row {
                    repeat(7) { col ->
                        val n = row * 7 + col - offset + 1
                        Box(Modifier.weight(1f).height(if (changeMonth == null) 29.dp else 36.dp)) {
                            if (n in 1..month.lengthOfMonth()) {
                                val date = month.atDay(n)
                                val key = date.toString()
                                val seconds = days[key] ?: 0
                                val isStart = key == start
                                val isEnd = key in ends
                                val marked = isStart || isEnd || seconds >= 60
                                val enabled = if (changeMonth != null) date <= today else marked
                                val highlighted = key == selected || (monday != null && date in monday..monday.plusDays(6))
                                val shape = RoundedCornerShape(7.dp)
                                val tint = when {
                                    isStart -> ArchiveTheme.startTeal(colors.isDark)
                                    isEnd -> ArchiveTheme.endOrange(colors.isDark)
                                    marked -> accent
                                    highlighted -> colors.ink.copy(alpha = .10f)
                                    else -> Color.Transparent
                                }
                                Box(Modifier.fillMaxSize().padding(horizontal = 1.dp).clip(shape).background(tint)
                                    .then(if (highlighted) Modifier.border(2.dp, colors.ink, shape) else Modifier)
                                    .semantics { contentDescription = key }
                                    .clickable(enabled = enabled || selected != null && changeMonth == null) {
                                        onDay(if (enabled) key else selected ?: key)
                                    }, contentAlignment = Alignment.Center) {
                                    Text(
                                        when { isStart -> "S"; isEnd -> "E"; else -> n.toString() },
                                        fontSize = 12.sp,
                                        fontWeight = if (isStart || isEnd) FontWeight.Bold else if (marked) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (marked) Color.White else if (enabled) colors.ink else colors.inkTertiary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ArchiveDateDialog(initial: LocalDate, week: Boolean, onDismiss: () -> Unit, onConfirm: (LocalDate) -> Unit) {
    var selected by remember { mutableStateOf(initial) }
    var month by remember { mutableStateOf(YearMonth.from(initial)) }
    BookdockDialog(
        onDismissRequest = onDismiss,
        title = stringResource(if (week) R.string.archive_period_select_week else R.string.archive_time_date),
        body = {
            MonthGrid(month, selected.toString(), week = week, changeMonth = { month = it }) { selected = LocalDate.parse(it) }
        },
    ) {
        app.bookdock.android.ui.components.BookdockDialogActionRow(
            leadingText = stringResource(R.string.action_cancel),
            onLeadingClick = onDismiss,
            trailingText = stringResource(if (week) R.string.archive_confirm_period else R.string.action_done),
            onTrailingClick = { onConfirm(selected) },
        )
    }
}
