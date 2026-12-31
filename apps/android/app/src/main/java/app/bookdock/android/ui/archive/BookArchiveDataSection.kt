package app.bookdock.android.ui.archive

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import app.bookdock.android.ui.components.BookdockLoadFailure
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSkeleton
import app.bookdock.android.ui.components.SkeletonLayout
import app.bookdock.android.ui.theme.BookdockTheme
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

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
        if (detail == null) {
            if (loading) BookdockSkeleton(SkeletonLayout.METRIC_GRID)
            else if (!errorMessage.isNullOrBlank()) BookdockLoadFailure(errorMessage, onReloadAfterMutation)
            return@Column
        }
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
                        val content = bookSummaryCardContent(card, detail, english)
                        ArchiveMetricTile(
                            key = card.wire,
                            label = stringResource(card.labelRes()),
                            content = content,
                            accent = cardAccent,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowCards.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        if (detail.referenceDurationSeconds > 0) {
            Text(
                text = stringResource(R.string.archive_reference_duration_fmt, formatArchiveDuration(detail.referenceDurationSeconds, english)),
                fontSize = 12.sp,
                color = colors.inkSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        // 2. Calendar with day filter (iOS BookReadingCalendarCard)
        if (detail.daily.isNotEmpty() || detail.completions.isNotEmpty()) {
            BookArchiveCalendarCard(
                daily = detail.daily,
                earliestDate = detail.earliestDate,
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
                            TrendSwitch(trendMetric) {
                                trendMetric = options[(options.indexOf(trendMetric) + 1) % options.size]
                            }
                        }
                        ArchiveBars(values.map { it ?: 0f }, points.mapIndexed { i, point ->
                            if (i % 4 == 0 || i == points.lastIndex) point.date.takeLast(5).replace('-', '/') else ""
                        }, trendMetric, accent, active, axis = ArchiveAxis.BOOK, english = english, scrollable = true) { active = if (active == it) -1 else it }
                    }
                }
            }
        }

        if (detail.hourly.isNotEmpty()) ArchiveHours(detail.hourly, english, axis = ArchiveAxis.BOOK)

        // 5. Timeline of sessions & completions (iOS BookReadingTimelineView)
        BookReadingTimelineSection(
            sessions = detail.sessions,
            daily = detail.daily,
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
