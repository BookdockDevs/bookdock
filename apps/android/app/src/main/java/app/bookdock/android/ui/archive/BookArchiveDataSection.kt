package app.bookdock.android.ui.archive

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.BookArchiveDetail
import app.bookdock.android.model.BookSummaryCard
import app.bookdock.android.model.ReadingCompletion
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.bookSummaryCardContent
import app.bookdock.android.model.epochMillisToIsoDate
import app.bookdock.android.model.formatArchiveDuration
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.theme.BookdockTheme
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch


private data class BookTimelineEntry(
    val id: String,
    val sortTime: Long,
    val isCompletion: Boolean,
    val session: ReadingSession? = null,
    val completion: ReadingCompletion? = null,
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun BookArchiveDataSection(
    detail: BookArchiveDetail?,
    loading: Boolean,
    errorMessage: String?,
    canMutateData: Boolean,
    cardOrder: List<BookSummaryCard>,
    enabledCards: Set<BookSummaryCard>,
    onSaveCards: (List<BookSummaryCard>, Set<BookSummaryCard>) -> Unit,
    onResetCards: () -> Unit,
    sessionsLoadingMore: Boolean,
    onLoadMoreSessions: () -> Unit,
    onRequestTime: () -> Unit,
    onEditSession: (ReadingSession) -> Unit,
    editCardsTick: Int,
    onAddCompletion: suspend (completedAtMs: Long) -> Result<Unit>,
    onUpdateCompletion: suspend (completion: ReadingCompletion, completedAtMs: Long) -> Result<Unit>,
    onDeleteSession: suspend (sessionId: String) -> Result<Unit>,
    onDeleteCompletion: suspend (completionId: String) -> Result<Unit>,
    onReloadAfterMutation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val english = LocalConfiguration.current.locales.get(0)?.language == "en"
    val accent = ArchiveTheme.chartAccent(colors.isDark)
    val zone = ZoneId.systemDefault()
    val isoFmt = DateTimeFormatter.ISO_LOCAL_DATE

    var selectedDate by remember(detail?.bookId) { mutableStateOf<String?>(null) }
    var trendMetric by remember(detail?.bookId) { mutableStateOf(TrendMetric.TIME) }
    var showAddCompletion by remember { mutableStateOf(false) }
    var editingCompletion by remember { mutableStateOf<ReadingCompletion?>(null) }
    var deletingSession by remember { mutableStateOf<ReadingSession?>(null) }
    var deletingCompletion by remember { mutableStateOf<ReadingCompletion?>(null) }
    var showCardEditor by remember { mutableStateOf(false) }

    LaunchedEffect(editCardsTick) { if (editCardsTick > 0) showCardEditor = true }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1. Customizable metric card grid
        val enabledList = cardOrder.filter { it in enabledCards }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            enabledList.chunked(2).forEach { rowCards ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    rowCards.forEach { card ->
                        val cardAccent = when (card) {
                            BookSummaryCard.DURATION, BookSummaryCard.AVERAGE, BookSummaryCard.STARTED -> accent
                            BookSummaryCard.DAYS, BookSummaryCard.REMAINING -> ArchiveTheme.amberAccent(colors.isDark)
                            BookSummaryCard.PEAK, BookSummaryCard.STREAK -> ArchiveTheme.indigoAccent(colors.isDark)
                            BookSummaryCard.WORDS, BookSummaryCard.PACE -> ArchiveTheme.plumAccent(colors.isDark)
                        }
                        val content = if (detail != null) {
                            bookSummaryCardContent(card, detail, english)
                        } else {
                            app.bookdock.android.model.ArchiveCardContent("—")
                        }
                        ArchiveMetricTile(
                            key = card.wire,
                            label = stringResource(card.labelRes()),
                            value = content.value,
                            unit = content.unit,
                            accent = cardAccent,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowCards.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        if (detail != null && detail.referenceDurationSeconds > 0) {
            Text(
                text = stringResource(R.string.archive_reference_duration_fmt, formatArchiveDuration(detail.referenceDurationSeconds, english)),
                fontSize = 12.sp,
                color = colors.inkSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        if (loading && detail == null) {
            ArchivePlaceholders()
        } else if (!errorMessage.isNullOrBlank()) {
            BookdockGroupedCard {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(text = errorMessage, fontSize = 13.5.sp, color = colors.destructive)
                    Text(
                        text = stringResource(R.string.action_retry),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = accent,
                        modifier = Modifier.clickable(role = Role.Button, onClick = onReloadAfterMutation),
                    )
                }
            }
        } else if (detail != null) {
            // 2. Calendar heatmap with day filter (iOS BookReadingCalendarCard)
            if (detail.daily.isNotEmpty() || detail.completions.isNotEmpty()) {
                BookArchiveCalendarCard(
                    daily = detail.daily,
                    completions = detail.completions,
                    selectedDate = selectedDate,
                    accent = accent,
                    onSelectDate = { d -> selectedDate = if (selectedDate == d) null else d },
                )
            }

            // 3. Daily trend chart (iOS BookDailyTrendCard)
            if (detail.daily.isNotEmpty()) {
                val points = remember(detail.daily) { detail.daily.sortedBy { it.date } }
                val options = listOf(TrendMetric.TIME, TrendMetric.PROGRESS, TrendMetric.WORDS)
                val values = points.map { point ->
                    when (trendMetric) {
                        TrendMetric.PROGRESS -> point.progressDelta?.times(100)?.toFloat()
                        TrendMetric.WORDS -> point.totalWordsRead?.toFloat()
                        else -> point.durationSeconds.toFloat()
                    }
                }
                var active by remember(points) { mutableIntStateOf(-1) }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ArchiveHeading(R.string.archive_section_trend)
                    BookdockGroupedCard {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (active >= 0) {
                                    val display = values[active]?.let {
                                        when (trendMetric) {
                                            TrendMetric.TIME -> formatArchiveDuration(it.toInt(), english)
                                            TrendMetric.PROGRESS -> "%.1f%%".format(it)
                                            else -> stringResource(R.string.archive_words_fmt, it.toInt())
                                        }
                                    } ?: "—"
                                    Text(points[active].date + " · " + display + " ×", Modifier.clip(CircleShape)
                                        .background(accent.copy(alpha = .12f)).clickable { active = -1 }.padding(7.dp),
                                        fontSize = 12.sp, color = accent)
                                }
                                Spacer(Modifier.weight(1f))
                                TrendSwitch(trendMetric, accent) {
                                    trendMetric = options[(options.indexOf(trendMetric) + 1) % options.size]
                                }
                            }
                            ArchiveBars(values.map { it ?: 0f }, points.mapIndexed { i, point ->
                                if (i % 4 == 0 || i == points.lastIndex) point.date.takeLast(5).replace('-', '/') else ""
                            }, trendMetric, accent, active, scrollable = true) { active = if (active == it) -1 else it }
                        }
                    }
                }
            }

            if (detail.hourly.isNotEmpty()) ArchiveHours(detail.hourly, english)

            // 5. Timeline of sessions & completions (iOS BookReadingTimelineView)
            BookReadingTimelineSection(
                sessions = detail.sessions,
                completions = detail.completions,
                canAddTime = canMutateData,
                canMutateSessions = canMutateData,
                canMutateCompletions = canMutateData,
                hasMoreSessions = detail.sessionsHasMore && detail.nextSessionCursor != null,
                sessionsLoadingMore = sessionsLoadingMore,
                selectedDate = selectedDate,
                onClearDate = { selectedDate = null },
                onAddTime = onRequestTime,
                onEditSession = onEditSession,
                onDeleteSession = { deletingSession = it },
                onEditCompletion = { editingCompletion = it },
                onDeleteCompletion = { deletingCompletion = it },
                onLoadMore = onLoadMoreSessions,
            )
        }
        Spacer(Modifier.height(20.dp))
    }

    // --- Dialogs ---
    if (showAddCompletion || editingCompletion != null) {
        val targetCompletion = editingCompletion
        val isEdit = targetCompletion != null
        var dateText by remember(targetCompletion?.id, showAddCompletion) {
            mutableStateOf(
                targetCompletion?.let { epochMillisToIsoDate(it.completedAt, zone) } ?: LocalDate.now().format(isoFmt),
            )
        }
        var submitting by remember { mutableStateOf(false) }
        var submitError by remember { mutableStateOf<String?>(null) }
        val fallback = stringResource(R.string.archive_save_failed)
        val dismiss = { if (!submitting) { showAddCompletion = false; editingCompletion = null } }

        BookdockDialog(
            onDismissRequest = dismiss,
            title = stringResource(if (isEdit) R.string.archive_completion_date_title else R.string.archive_book_add_completion),
        ) {
            BookDatePickerRow(dateText, !submitting) { dateText = it }
            if (!submitError.isNullOrBlank()) {
                Text(submitError.orEmpty(), fontSize = 12.5.sp, color = colors.destructive, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(if (submitting) R.string.loading else R.string.action_save),
                enabled = !submitting && runCatching { LocalDate.parse(dateText.trim()) }.isSuccess,
                emphasized = true,
                onClick = {
                    val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull() ?: return@BookdockDialogAction
                    val ms = date.atStartOfDay(zone).toInstant().toEpochMilli()
                    submitting = true
                    submitError = null
                    scope.launch {
                        val result = if (targetCompletion != null) {
                            onUpdateCompletion(targetCompletion, ms)
                        } else {
                            onAddCompletion(ms)
                        }
                        submitting = false
                        if (result.isSuccess) {
                            showAddCompletion = false
                            editingCompletion = null
                        } else {
                            submitError = result.exceptionOrNull()?.message ?: fallback
                        }
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(text = stringResource(R.string.action_cancel), enabled = !submitting, onClick = dismiss)
        }
    }

    deletingSession?.let { session ->
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }
        val fallback = stringResource(R.string.archive_save_failed)
        BookdockDialog(
            onDismissRequest = { if (!busy) deletingSession = null },
            title = stringResource(R.string.archive_delete_session_confirm),
            message = err,
        ) {
            BookdockDialogAction(
                text = stringResource(if (busy) R.string.loading else R.string.action_delete),
                destructive = true,
                enabled = !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val result = onDeleteSession(session.id)
                        busy = false
                        if (result.isSuccess) deletingSession = null else err = result.exceptionOrNull()?.message ?: fallback
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(text = stringResource(R.string.action_cancel), enabled = !busy, onClick = { deletingSession = null })
        }
    }

    deletingCompletion?.let { completion ->
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }
        val fallback = stringResource(R.string.archive_save_failed)
        BookdockDialog(
            onDismissRequest = { if (!busy) deletingCompletion = null },
            title = stringResource(R.string.archive_delete_completion_confirm),
            message = err,
        ) {
            BookdockDialogAction(
                text = stringResource(if (busy) R.string.loading else R.string.action_delete),
                destructive = true,
                enabled = !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val result = onDeleteCompletion(completion.id)
                        busy = false
                        if (result.isSuccess) deletingCompletion = null else err = result.exceptionOrNull()?.message ?: fallback
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(text = stringResource(R.string.action_cancel), enabled = !busy, onClick = { deletingCompletion = null })
        }
    }

    if (showCardEditor) {
        BookSummaryCardEditorSheet(
            order = cardOrder,
            enabled = enabledCards,
            onSave = onSaveCards,
            onReset = onResetCards,
            onDismiss = { showCardEditor = false },
        )
    }
}

@Composable
internal fun BookReadingTimelineSection(
    sessions: List<ReadingSession>,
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
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val english = LocalConfiguration.current.locales.get(0)?.language == "en"
    val accent = ArchiveTheme.chartAccent(colors.isDark)
    val zone = ZoneId.systemDefault()
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
            if (canAddTime) {
                Text(
                    text = stringResource(R.string.archive_short_add),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = accent,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onAddTime() }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        if (selectedDate != null && onClearDate != null) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.12f))
                    .clickable(role = Role.Button, onClick = onClearDate)
                    .padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.archive_filter_by_date_fmt, selectedDate),
                    fontSize = 12.sp,
                    color = accent,
                )
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_clear), tint = accent, modifier = Modifier.size(24.dp).padding(5.dp))
            }
        }

        val timeline = remember(sessions, completions, selectedDate, zone) {
            val sessionsList = sessions.filter { s ->
                selectedDate == null || s.buckets().any { b -> b.date == selectedDate } || (s.buckets().isEmpty() && s.date == selectedDate)
            }.map { s ->
                val ts = s.startedAt ?: runCatching { LocalDate.parse(s.date).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrDefault(0L)
                BookTimelineEntry(id = "s:" + s.id, sortTime = ts, isCompletion = false, session = s)
            }
            val completionsList = completions.filter { c ->
                selectedDate == null || epochMillisToIsoDate(c.completedAt, zone) == selectedDate
            }.map { c ->
                BookTimelineEntry(id = "c:" + c.id, sortTime = c.completedAt, isCompletion = true, completion = c)
            }
            (sessionsList + completionsList).sortedByDescending { it.sortTime }
        }

        if (timeline.isEmpty()) {
            BookdockGroupedCard {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        stringResource(if (selectedDate != null) R.string.archive_empty_day else R.string.archive_book_no_sessions),
                        fontSize = 14.sp,
                        color = colors.inkSecondary,
                    )
                    if (canAddTime) {
                        Text(
                            stringResource(R.string.archive_add_time),
                            Modifier.clickable(onClick = onAddTime).padding(5.dp),
                            color = accent,
                            fontSize = 14.sp,
                        )
                    }
                }
            }
        } else {
            val locale = LocalConfiguration.current.locales[0]
            val monthFormat = DateTimeFormatter.ofPattern(if (english) "MMM yyyy" else "yyyy年M月", locale)
            val dayFormat = DateTimeFormatter.ofPattern(if (english) "d EEE" else "d日 E", locale)
            val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
            val grouped = remember(timeline, selectedDate, zone) {
                timeline.groupBy { entry ->
                    selectedDate ?: entry.session?.date ?: epochMillisToIsoDate(entry.sortTime, zone)
                }.toSortedMap(reverseOrder()).entries.groupBy { it.key.take(7) }
            }
            val ordinals = remember(completions) {
                completions.sortedBy { it.completedAt }.mapIndexed { i, c -> c.id to i + 1 }.toMap()
            }
            grouped.forEach { (month, days) ->
                val seconds = days.sumOf { day -> day.value.sumOf { it.session?.durationSeconds ?: 0 } }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        runCatching { YearMonth.parse(month).format(monthFormat) }.getOrDefault(month),
                        Modifier.weight(1f),
                        fontSize = 14.sp,
                        color = colors.ink,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.archive_month_summary, formatArchiveDuration(seconds, english), days.size),
                        fontSize = 12.sp,
                        color = colors.inkSecondary,
                    )
                }
                BookdockGroupedCard {
                    days.forEachIndexed { index, (date, entries) ->
                        if (index > 0) HorizontalDivider(modifier = Modifier.padding(start = 14.dp), thickness = 0.5.dp, color = colors.hairline)
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                runCatching { LocalDate.parse(date).format(dayFormat) }.getOrDefault(date),
                                Modifier.width(78.dp),
                                color = colors.ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Column(Modifier.weight(1f)) {
                                entries.forEach { entry ->
                                    val session = entry.session
                                    val completion = entry.completion
                                    val canMutate = if (completion != null) canMutateCompletions else canMutateSessions
                                    var menu by remember(entry.id) { mutableStateOf(false) }
                                    val time = java.time.Instant.ofEpochMilli(entry.sortTime).atZone(zone).format(clockFormat)
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                            .clickable(enabled = canMutate) { menu = true }.padding(vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (completion != null) {
                                            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(16.dp), tint = accent)
                                            Text(
                                                if (ordinals.size > 1) stringResource(R.string.archive_nth_completion, ordinals.getValue(completion.id))
                                                else stringResource(R.string.archive_completion_badge),
                                                Modifier.weight(1f),
                                                color = accent,
                                                fontSize = 13.sp,
                                            )
                                        } else if (session != null) {
                                            Text(
                                                if (session.startedAt != null) time else stringResource(
                                                    when (session.source) {
                                                        "auto" -> R.string.archive_source_auto
                                                        "manual" -> R.string.archive_source_manual
                                                        "legacy" -> R.string.archive_source_legacy
                                                        else -> R.string.archive_source_retroactive
                                                    },
                                                ),
                                                Modifier.weight(1f),
                                                fontSize = 12.sp,
                                                color = colors.inkSecondary,
                                            )
                                            Text(
                                                formatArchiveDuration(session.durationSeconds, english),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = colors.ink,
                                            )
                                        }
                                        if (canMutate) Box {
                                            Icon(
                                                Icons.Outlined.MoreHoriz,
                                                stringResource(R.string.archive_more_actions),
                                                Modifier.size(22.dp),
                                                tint = colors.inkTertiary,
                                            )
                                            BookdockPopupMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                                if (completion != null || session?.isEditable == true) {
                                                    BookdockMenuItem(
                                                        text = stringResource(
                                                            if (completion != null) R.string.archive_completion_date_title else R.string.resource_edit,
                                                        ),
                                                        onClick = {
                                                            menu = false
                                                            if (session != null) onEditSession(session) else if (completion != null) onEditCompletion(completion)
                                                        },
                                                    )
                                                }
                                                BookdockMenuItem(
                                                    text = stringResource(
                                                        if (completion != null) R.string.archive_delete_finish else R.string.action_delete,
                                                    ),
                                                    onClick = {
                                                        menu = false
                                                        if (session != null) onDeleteSession(session) else if (completion != null) onDeleteCompletion(completion)
                                                    },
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
                Text(
                    text = stringResource(if (sessionsLoadingMore) R.string.loading else R.string.archive_load_more),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = accent,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = !sessionsLoadingMore, role = Role.Button, onClick = onLoadMore)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
internal fun BookDatePickerRow(dateText: String, enabled: Boolean, onDateChange: (String) -> Unit) {
    val colors = BookdockTheme.colors
    var choosing by remember { mutableStateOf(false) }
    if (choosing) ArchiveDateDialog(runCatching { LocalDate.parse(dateText) }.getOrDefault(LocalDate.now()), false, { choosing = false }) {
        choosing = false
        onDateChange(it.toString())
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(BookdockShapeTokens.control)
            .background(colors.ink.copy(alpha = 0.06f))
            .clickable(enabled = enabled, role = Role.Button) {
                choosing = true
            }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = stringResource(R.string.archive_time_date), fontSize = 14.sp, color = colors.inkSecondary)
        Text(text = dateText, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.ink)
    }
}
