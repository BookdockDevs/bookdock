package app.bookdock.android.ui.archive

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveDailyPoint
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.ReadingCompletion
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.epochMillisToIsoDate
import app.bookdock.android.model.formatArchiveDuration
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.theme.BookdockTheme
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class ReadingTimelineDay(
    val date: String,
    val seconds: Int,
    val sessions: List<ReadingSession>,
    val completions: List<ReadingCompletion>,
)

internal fun readingTimelineDays(
    daily: List<ArchiveDailyPoint>,
    sessions: List<ReadingSession>,
    completions: List<ReadingCompletion>,
    selectedDate: String?,
    zone: ZoneId,
): List<ReadingTimelineDay> {
    // The summary may cover more days than the current page of sessions.
    val totals = daily.associate { it.date to it.durationSeconds }
    val loaded = mutableMapOf<String, Int>()
    val byDate = sessions.groupBy { session ->
        val buckets = session.buckets()
        for (bucket in buckets) loaded[bucket.date] = loaded.getOrDefault(bucket.date, 0) + bucket.durationSeconds
        // List a session once, but keep a cross-midnight session reachable from either date filter.
        if (selectedDate != null && buckets.any { it.date == selectedDate }) selectedDate
        else buckets.firstOrNull()?.date ?: session.date
    }
    val finished = completions.groupBy { epochMillisToIsoDate(it.completedAt, zone) }
    return (totals.keys + loaded.keys + byDate.keys + finished.keys).sortedDescending().mapNotNull { date ->
        if (selectedDate != null && selectedDate != date) return@mapNotNull null
        val seconds = maxOf(totals[date] ?: 0, loaded[date] ?: 0)
        val entries = byDate[date].orEmpty().sortedByDescending { it.startedAt ?: 0L }
        val milestones = finished[date].orEmpty().sortedByDescending { it.completedAt }
        if (seconds == 0 && entries.isEmpty() && milestones.isEmpty()) null
        else ReadingTimelineDay(date, seconds, entries, milestones)
    }
}

private fun ReadingSession.timeRange(): String? {
    val start = fragments.firstOrNull()?.startedAt ?: startedAt ?: return null
    val end = fragments.lastOrNull()?.endedAt ?: endedAt ?: return null
    if (start <= 0 || end <= start) return null
    val zone = runCatching { ZoneId.of(timezone) }.getOrElse { ZoneId.systemDefault() }
    val from = Instant.ofEpochMilli(start).atZone(zone)
    val to = Instant.ofEpochMilli(end).atZone(zone)
    val format = DateTimeFormatter.ofPattern(if (from.toLocalDate() == to.toLocalDate()) "HH:mm" else "M/d HH:mm")
    return from.format(format) + " – " + to.format(format)
}

private fun ReadingSession.progressRange(): String? {
    fun percent(value: Double) = String.format(Locale.US, "%.1f", value.coerceIn(0.0, 1.0) * 100).removeSuffix(".0") + "%"
    val from = startFraction?.takeIf { it.isFinite() }?.let(::percent) ?: return null
    val to = endFraction?.takeIf { it.isFinite() }?.let(::percent) ?: return null
    return if (from == to) from else "$from → $to"
}

@Composable
private fun timelineDuration(seconds: Int, english: Boolean): String =
    if (seconds in 1..59) stringResource(R.string.archive_session_seconds, seconds) else formatArchiveDuration(seconds, english)

@Composable
private fun TimelineEntryRow(
    canMutate: Boolean,
    onEdit: (() -> Unit)?,
    onDelete: () -> Unit,
    completion: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .then(if (completion) Modifier.background(ArchiveTheme.indigoAccent(colors.isDark).copy(alpha = .10f)) else Modifier)
            .combinedClickable(
                enabled = canMutate,
                onClick = { if (onEdit != null) onEdit() else menu = true },
                onLongClick = { menu = true },
            )
            .padding(horizontal = 8.dp, vertical = if (completion) 6.dp else 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        if (canMutate) Box {
            Icon(Icons.Outlined.MoreHoriz, stringResource(R.string.archive_more_actions),
                Modifier.size(26.dp).clip(CircleShape).clickable { menu = true }.padding(4.dp), tint = colors.inkTertiary)
            BookdockPopupMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (onEdit != null) BookdockMenuItem(
                    text = stringResource(if (completion) R.string.archive_completion_date_title else R.string.resource_edit),
                    onClick = { menu = false; onEdit() },
                )
                BookdockMenuItem(
                    text = stringResource(if (completion) R.string.archive_delete_finish else R.string.action_delete),
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}

@Composable
private fun TimelineChevron(expanded: Boolean) {
    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(16.dp).rotate(if (expanded) 90f else 0f),
        tint = BookdockTheme.colors.inkTertiary)
}

@Composable
private fun TimelineDayBar(
    day: ReadingTimelineDay, maxSeconds: Int, flat: Boolean, expanded: Boolean, filtered: Boolean,
    english: Boolean, onToggle: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val bar = ArchiveTheme.chartAccent(colors.isDark).copy(alpha = .14f)
    val ratio = day.seconds.toFloat() / maxSeconds.coerceAtLeast(1)
    val date = runCatching { LocalDate.parse(day.date) }.getOrNull()
    val label = when {
        date == null -> day.date
        flat -> "${date.monthValue}/${date.dayOfMonth}"
        else -> stringResource(R.string.archive_timeline_day, date.dayOfMonth)
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.groupedCanvas)
            .drawBehind {
                val radius = 10.dp.toPx()
                drawRoundRect(bar, size = size.copy(width = (size.width * ratio).coerceAtLeast(12.dp.toPx())),
                    cornerRadius = CornerRadius(radius, radius))
            }
            .clickable(enabled = !filtered && day.sessions.isNotEmpty(), onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, Modifier.widthIn(min = if (flat || english) 46.dp else 34.dp),
            color = colors.inkSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text(timelineDuration(day.seconds, english), Modifier.weight(1f),
            color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        if (day.sessions.isNotEmpty()) {
            Text(pluralStringResource(R.plurals.archive_session_count, day.sessions.size, day.sessions.size),
                color = colors.inkTertiary, fontSize = 11.sp)
            if (!filtered) TimelineChevron(expanded)
        }
    }
}

@Composable
private fun RowScope.TimelineSession(session: ReadingSession, english: Boolean) {
    val colors = BookdockTheme.colors
    val time = session.timeRange()
    val badge = when (session.source) {
        "manual" -> R.string.archive_source_manual
        "retroactive" -> R.string.archive_source_retroactive
        else -> null
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val label = when (session.source) {
            "auto" -> R.string.archive_source_auto
            "manual" -> R.string.archive_manual_entry
            "retroactive" -> R.string.archive_source_retroactive
            else -> R.string.archive_source_legacy
        }
        Text(buildAnnotatedString {
            append(time ?: stringResource(label))
            if (time != null && badge != null) {
                withStyle(SpanStyle(fontSize = 11.sp, color = colors.inkTertiary)) { append("  " + stringResource(badge)) }
            }
        }, fontSize = 14.sp, lineHeight = 18.sp, color = if (time == null) colors.inkSecondary else colors.ink)
        session.progressRange()?.let { Text(it, fontSize = 11.sp, lineHeight = 14.sp, color = colors.inkTertiary) }
    }
    Text(timelineDuration(session.durationSeconds, english), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.ink)
}

@Composable
internal fun BookReadingTimelineSection(
    sessions: List<ReadingSession>,
    daily: List<ArchiveDailyPoint>,
    completions: List<ReadingCompletion>,
    canAddTime: Boolean,
    canMutateSessions: Boolean,
    canMutateCompletions: Boolean,
    hasMoreSessions: Boolean,
    sessionsLoadingMore: Boolean,
    selectedDate: String? = null,
    onClearDate: (() -> Unit)? = null,
    onAddTime: () -> Unit,
    onEditSession: (ReadingSession) -> Unit,
    onDeleteSession: (ReadingSession) -> Unit,
    onEditCompletion: (ReadingCompletion) -> Unit,
    onDeleteCompletion: (ReadingCompletion) -> Unit,
    onLoadMore: () -> Unit,
    loadMoreError: String? = null,
) {
    val colors = BookdockTheme.colors
    val english = LocalConfiguration.current.locales.get(0)?.language == "en"
    val accent = ArchiveTheme.actionBlue(colors.isDark)
    val completionTint = ArchiveTheme.indigoAccent(colors.isDark)
    val zone = ZoneId.systemDefault()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.archive_book_sessions),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.inkSecondary,
                modifier = Modifier.weight(1f),
            )
            if (selectedDate != null && onClearDate != null) {
                Row(Modifier.clip(CircleShape).background(accent.copy(alpha = .12f))
                    .clickable(role = Role.Button, onClick = onClearDate).padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(selectedDate, fontSize = 11.sp, color = accent)
                    Icon(Icons.Outlined.Close, stringResource(R.string.action_clear), Modifier.size(14.dp), tint = accent)
                }
                Spacer(Modifier.width(6.dp))
            }
            if (canAddTime) {
                Row(Modifier.clip(CircleShape).background(colors.surface).clickable(onClick = onAddTime)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(14.dp), tint = colors.ink)
                    Text(stringResource(R.string.archive_short_add), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                }
            }
        }
        val locale = LocalConfiguration.current.locales[0]
        val groups = remember(daily, sessions, completions, selectedDate, zone) {
            readingTimelineDays(daily, sessions, completions, selectedDate, zone).groupBy { it.date.take(7) }
        }
        val ordinals = remember(completions) {
            completions.sortedBy { it.completedAt }.mapIndexed { i, c -> c.id to i + 1 }.toMap()
        }
        val flat = selectedDate != null || (groups.size == 1 && groups.values.first().size <= 7)
        val latestDay = groups.values.asSequence().flatten().firstOrNull { it.sessions.isNotEmpty() }?.date
        val expandedMonths = remember { mutableStateMapOf<String, Boolean>() }
        val expandedDays = remember { mutableStateMapOf<String, Boolean>() }
        if (groups.isEmpty()) {
            BookdockGroupedCard(showBorder = false) {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Outlined.Schedule, null, tint = colors.inkTertiary)
                    Text(stringResource(if (selectedDate != null) R.string.archive_empty_day else R.string.archive_book_no_sessions),
                        fontSize = 14.sp, color = colors.inkSecondary)
                    if (canAddTime && selectedDate == null) {
                        Text(stringResource(R.string.archive_add_time),
                            Modifier.clip(CircleShape).background(colors.surfaceMuted).clickable(onClick = onAddTime)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            color = colors.ink, fontSize = 14.sp)
                    }
                }
            }
        }
        groups.forEach { (month, days) ->
            key(month) {
                val open = expandedMonths[month] ?: (month == groups.keys.first())
                BookdockGroupedCard(showBorder = false, shape = RoundedCornerShape(16.dp)) {
                    if (!flat) {
                        val title = runCatching {
                            val ym = YearMonth.parse(month)
                            val pattern = if (ym.year == LocalDate.now().year) {
                                if (english) "MMMM" else "M月"
                            } else if (english) "MMM yyyy" else "yyyy年M月"
                            ym.format(DateTimeFormatter.ofPattern(pattern, locale))
                        }.getOrDefault(month)
                        Row(Modifier.fillMaxWidth().clickable { expandedMonths[month] = !open }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(title, Modifier.weight(1f), fontSize = 15.sp, color = colors.ink, fontWeight = FontWeight.SemiBold)
                            Text(pluralStringResource(R.plurals.archive_month_summary, days.size,
                                formatArchiveDuration(days.sumOf { it.seconds }, english), days.size),
                                fontSize = 12.sp, color = colors.inkSecondary)
                            TimelineChevron(open)
                        }
                        if (open) HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = .5.dp, color = colors.hairline)
                    }
                    if (flat || open) {
                        val maxSeconds = days.maxOf { it.seconds }
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            days.forEach { day ->
                                key(day.date) {
                                    val expanded = selectedDate != null || (expandedDays[day.date] ?: (day.date == latestDay))
                                    day.completions.forEach { completion ->
                                        key(completion.id) {
                                            TimelineEntryRow(canMutateCompletions, { onEditCompletion(completion) },
                                                { onDeleteCompletion(completion) }, completion = true) {
                                                Icon(Icons.Outlined.CheckCircle, null, Modifier.size(16.dp), tint = completionTint)
                                                Text(if (ordinals.size > 1) stringResource(R.string.archive_nth_completion, ordinals.getValue(completion.id))
                                                    else stringResource(R.string.archive_completion_badge),
                                                    Modifier.weight(1f), color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                Text(day.date, color = colors.inkSecondary, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                    if (day.seconds > 0 || day.sessions.isNotEmpty()) {
                                        TimelineDayBar(day, maxSeconds, flat, expanded, selectedDate != null, english) {
                                            expandedDays[day.date] = !expanded
                                        }
                                    }
                                    if (expanded && day.sessions.isNotEmpty()) {
                                        Column(Modifier.padding(start = if (flat) 50.dp else 38.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            day.sessions.forEach { session ->
                                                key(session.id) {
                                                    TimelineEntryRow(canMutateSessions,
                                                        if (session.isEditable) ({ onEditSession(session) }) else null,
                                                        { onDeleteSession(session) }) {
                                                        TimelineSession(session, english)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!loadMoreError.isNullOrBlank()) {
            Text(
                text = loadMoreError,
                fontSize = 12.5.sp,
                color = colors.destructive,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }

        if (hasMoreSessions) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                if (sessionsLoadingMore) {
                    CircularProgressIndicator(Modifier.padding(vertical = 8.dp).size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        text = stringResource(if (!loadMoreError.isNullOrBlank()) R.string.action_retry else R.string.archive_load_more),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onLoadMore)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}
