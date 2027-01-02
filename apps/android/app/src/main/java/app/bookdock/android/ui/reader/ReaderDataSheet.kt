package app.bookdock.android.ui.reader

import app.bookdock.android.ui.archive.fitMetricWidth
import androidx.compose.foundation.layout.BoxWithConstraints
import app.bookdock.android.ui.archive.ArchiveDurationHeroText
import app.bookdock.android.ui.archive.ArchiveMetricNumberUnit
import app.bookdock.android.ui.components.BookdockSkeleton
import app.bookdock.android.ui.components.SkeletonLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveTimeInput
import app.bookdock.android.model.BookArchiveDetail
import app.bookdock.android.model.ReaderReadStatus
import app.bookdock.android.model.ReadingCompletion
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.epochMillisToIsoDate
import app.bookdock.android.model.archiveWordMetric
import app.bookdock.android.ui.archive.ArchiveTimeFormMode
import app.bookdock.android.ui.archive.ArchiveTimeFormSheet
import app.bookdock.android.ui.archive.BookDatePickerRow
import app.bookdock.android.ui.archive.BookReadingTimelineSection
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockPillButton
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * In-reader reading data sheet mirroring iOS `ReaderDataSheet`.
 * Reuses `BookArchiveDetail`, `BookReadingTimelineSection`, and `ArchiveTimeFormSheet`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderDataSheet(
    fraction: Double?,
    initialReadStatus: String?,
    detail: BookArchiveDetail?,
    loading: Boolean,
    errorMessage: String?,
    canMutate: Boolean,
    sessionsLoadingMore: Boolean,
    onLoad: (force: Boolean) -> Unit,
    onLoadMoreSessions: () -> Unit,
    onAddTime: suspend (ArchiveTimeInput, String) -> Result<Unit>,
    onUpdateSession: suspend (ReadingSession, ArchiveTimeInput) -> Result<Unit>,
    onLoadChapters: (suspend () -> List<app.bookdock.android.model.ChapterProgressSource>)? = null,
    onDeleteSession: suspend (String) -> Result<Unit>,
    onUpdateCompletion: suspend (ReadingCompletion, Long) -> Result<Unit>,
    onDeleteCompletion: suspend (String) -> Result<Unit>,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val english = LocalConfiguration.current.locales.get(0)?.language == "en"
    val zone = ZoneId.systemDefault()

    var showAddTime by remember { mutableStateOf(false) }
    var editingSession by remember { mutableStateOf<ReadingSession?>(null) }
    var deletingSession by remember { mutableStateOf<ReadingSession?>(null) }
    var editingCompletion by remember { mutableStateOf<ReadingCompletion?>(null) }
    var deletingCompletion by remember { mutableStateOf<ReadingCompletion?>(null) }
    var mutating by remember { mutableStateOf(false) }
    var mutationError by remember { mutableStateOf<String?>(null) }
    val saveFailedFallback = stringResource(R.string.archive_save_failed)

    LaunchedEffect(Unit) {
        onLoad(false)
    }

    val effectiveSessions = detail?.sessions.orEmpty()
    val effectiveCompletions = remember(detail?.completions) {
        detail?.completions.orEmpty().sortedBy { it.completedAt }
    }
    val effectiveTotalSeconds = detail?.totalSeconds ?: 0
    val effectiveReadingDays = detail?.readingDays ?: 0
    val effectiveWords = detail?.totalWordsRead
    val coverageFraction = detail?.coveragePercent?.div(100.0)
    val effectiveCoverageIntervals = remember(detail?.coverageIntervals, coverageFraction, fraction) {
        when {
            !detail?.coverageIntervals.isNullOrEmpty() -> detail!!.coverageIntervals
            coverageFraction != null && coverageFraction > 0.0 -> listOf(0.0 to coverageFraction.coerceIn(0.0, 1.0))
            fraction != null && fraction > 0.0 -> listOf(0.0 to fraction.coerceIn(0.0, 1.0))
            else -> emptyList()
        }
    }
    val progressPercentText = remember(fraction, detail?.coveragePercent) {
        val raw = when {
            fraction != null -> fraction * 100.0
            detail?.coveragePercent != null -> detail.coveragePercent
            else -> null
        }
        raw?.let { "${it.coerceIn(0.0, 100.0).roundToInt()}%" } ?: "—"
    }
    val estimatedRemainingSeconds = remember(detail?.remainingSeconds, fraction, coverageFraction, effectiveTotalSeconds) {
        detail?.remainingSeconds?.takeIf { it >= 0 } ?: run {
            val progress = fraction ?: coverageFraction
            if (progress != null && progress > 0.01 && effectiveTotalSeconds > 0) {
                val clamped = progress.coerceIn(0.0, 1.0)
                (effectiveTotalSeconds * (1.0 - clamped) / clamped).roundToInt().coerceAtLeast(0)
            } else {
                null
            }
        }
    }
    val statusBadgeLabel = when {
        effectiveCompletions.size > 1 -> stringResource(R.string.archive_finished_count, effectiveCompletions.size)
        ReaderReadStatus.fromRaw(detail?.readStatus ?: initialReadStatus) == ReaderReadStatus.FINISHED ->
            stringResource(R.string.archive_completion_badge)
        else -> when (ReaderReadStatus.fromRaw(detail?.readStatus ?: initialReadStatus)) {
            ReaderReadStatus.WISHLIST -> stringResource(R.string.read_status_wishlist)
            ReaderReadStatus.READING -> stringResource(R.string.read_status_reading)
            ReaderReadStatus.FINISHED -> stringResource(R.string.read_status_finished)
            ReaderReadStatus.ABANDONED -> stringResource(R.string.read_status_abandoned)
            ReaderReadStatus.IDLE -> stringResource(R.string.read_status_idle)
        }
    }

    val isWaitingFirst = loading && detail == null
    val isEmpty = !isWaitingFirst &&
        effectiveTotalSeconds == 0 &&
        effectiveSessions.isEmpty() &&
        effectiveCompletions.isEmpty() &&
        effectiveReadingDays == 0

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    BookdockSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.groupedCanvas,
        showDragHandle = false,
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.94f)) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(modifier = Modifier.size(34.dp))
                Text(
                    text = stringResource(R.string.reader_data_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                BookdockCloseButton(
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                )
            }

            when {
                isWaitingFirst -> BookdockSkeleton(SkeletonLayout.READER_DATA)

                errorMessage != null && detail == null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = errorMessage,
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        BookdockPillButton(
                            onClick = { onLoad(true) },
                        ) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                }

                isEmpty -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BarChart,
                            contentDescription = null,
                            tint = colors.inkTertiary,
                            modifier = Modifier.size(44.dp),
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.reader_data_empty_title),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.reader_data_empty_desc),
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                            textAlign = TextAlign.Center,
                        )
                        if (canMutate) {
                            Spacer(modifier = Modifier.height(18.dp))
                            BookdockPillButton(
                                onClick = { showAddTime = true },
                            ) {
                                Text(stringResource(R.string.archive_add_time))
                            }
                        }
                    }
                }

                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                            .padding(top = 12.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        ReaderDataOverviewCard(
                            intervals = effectiveCoverageIntervals,
                            progressPercentText = progressPercentText,
                            statusBadgeLabel = statusBadgeLabel,
                            totalSeconds = effectiveTotalSeconds,
                            remainingSeconds = estimatedRemainingSeconds,
                            readingDays = effectiveReadingDays,
                            totalWordsRead = effectiveWords,
                            english = english,
                        )

                        BookReadingTimelineSection(
                            sessions = effectiveSessions,
                            daily = detail?.daily.orEmpty(),
                            completions = effectiveCompletions,
                            canAddTime = canMutate && !mutating,
                            canMutateSessions = canMutate && !mutating,
                            canMutateCompletions = canMutate && !mutating,
                            hasMoreSessions = detail?.sessionsHasMore == true && detail.nextSessionCursor != null,
                            sessionsLoadingMore = sessionsLoadingMore,
                            onAddTime = { showAddTime = true },
                            onEditSession = { editingSession = it },
                            onDeleteSession = { deletingSession = it },
                            onEditCompletion = { editingCompletion = it },
                            onDeleteCompletion = { deletingCompletion = it },
                            onLoadMore = onLoadMoreSessions,
                        )
                    }
                }
            }
        }
    }

    if (showAddTime) {
        val initialFraction = coverageFraction ?: fraction
        ArchiveTimeFormSheet(
            mode = ArchiveTimeFormMode.ArchiveCreate(
                initialStartFraction = initialFraction,
                onSave = { input, requestId ->
                    val result = onAddTime(input, requestId)
                    if (result.isSuccess) onLoad(true)
                    result
                },
            ),
            loadChapters = onLoadChapters,
            onDismiss = { showAddTime = false },
        )
    }

    editingSession?.let { target ->
        ArchiveTimeFormSheet(
            mode = ArchiveTimeFormMode.ArchiveEdit(
                editing = target,
                onSave = { input ->
                    val result = onUpdateSession(target, input)
                    if (result.isSuccess) onLoad(true)
                    result
                },
            ),
            loadChapters = onLoadChapters,
            onDismiss = { editingSession = null },
        )
    }

    editingCompletion?.let { completion ->
        var dateText by remember(completion.id) {
            mutableStateOf(epochMillisToIsoDate(completion.completedAt, zone))
        }
        var submitting by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }
        BookdockDialog(
            onDismissRequest = { if (!submitting) editingCompletion = null },
            title = stringResource(R.string.archive_completion_date_title),
            body = {
                BookDatePickerRow(dateText, !submitting) { dateText = it }
                if (!err.isNullOrBlank()) {
                    Text(
                        text = err.orEmpty(),
                        fontSize = 12.5.sp,
                        color = colors.destructive,
                    )
                }
            },
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { editingCompletion = null },
                trailingText = stringResource(R.string.action_save),
                onTrailingClick = {
                    val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull() ?: return@BookdockDialogActionRow
                    val ms = date.atStartOfDay(zone).toInstant().toEpochMilli()
                    submitting = true
                    err = null
                    scope.launch {
                        val result = onUpdateCompletion(completion, ms)
                        submitting = false
                        if (result.isSuccess) {
                            editingCompletion = null
                            onLoad(true)
                        } else {
                            err = result.exceptionOrNull()?.message ?: saveFailedFallback
                        }
                    }
                },
                leadingEnabled = !submitting,
                trailingEmphasized = true,
                trailingEnabled = !submitting && runCatching { LocalDate.parse(dateText.trim()) }.isSuccess,
            )
        }
    }

    deletingSession?.let { target ->
        BookdockDialog(
            onDismissRequest = { deletingSession = null },
            title = stringResource(R.string.archive_delete_session_confirm),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { deletingSession = null },
                trailingText = stringResource(R.string.action_delete),
                onTrailingClick = {
                    deletingSession = null
                    mutating = true
                    scope.launch {
                        val result = onDeleteSession(target.id)
                        mutating = false
                        if (result.isSuccess) onLoad(true)
                        else mutationError = result.exceptionOrNull()?.message ?: saveFailedFallback
                    }
                },
                trailingDestructive = true,
            )
        }
    }

    deletingCompletion?.let { target ->
        BookdockDialog(
            onDismissRequest = { deletingCompletion = null },
            title = stringResource(R.string.archive_delete_completion_confirm),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { deletingCompletion = null },
                trailingText = stringResource(R.string.action_delete),
                onTrailingClick = {
                    deletingCompletion = null
                    mutating = true
                    scope.launch {
                        val result = onDeleteCompletion(target.id)
                        mutating = false
                        if (result.isSuccess) onLoad(true)
                        else mutationError = result.exceptionOrNull()?.message ?: saveFailedFallback
                    }
                },
                trailingDestructive = true,
            )
        }
    }

    mutationError?.let { err ->
        BookdockDialog(
            onDismissRequest = { mutationError = null },
            title = stringResource(R.string.reader_data_op_failed),
            message = err,
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.reader_ok),
                emphasized = true,
                onClick = { mutationError = null },
            )
        }
    }
}

@Composable
private fun ReaderDataOverviewCard(
    intervals: List<Pair<Double, Double>>,
    progressPercentText: String,
    statusBadgeLabel: String,
    totalSeconds: Int,
    remainingSeconds: Int?,
    readingDays: Int,
    totalWordsRead: Int?,
    english: Boolean,
) {
    val colors = BookdockTheme.colors
    val ring = @Composable {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ReaderCoverageRing(intervals, progressPercentText, Modifier.size(84.dp))
            Text(
                statusBadgeLabel, Modifier.clip(CircleShape).background(colors.surfaceMuted)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                fontSize = 11.sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary,
            )
        }
    }
    val metrics = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                OverviewMetricCell(stringResource(R.string.reader_data_total_time), Modifier.weight(1f)) {
                    ArchiveDurationHeroText(totalSeconds, 19.sp, 11.sp)
                }
                OverviewMetricCell(stringResource(R.string.reader_data_est_remaining), Modifier.weight(1f)) {
                    if (remainingSeconds != null) ArchiveDurationHeroText(remainingSeconds, 19.sp, 11.sp)
                    else MissingMetric()
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                OverviewMetricCell(stringResource(R.string.reader_data_reading_days), Modifier.weight(1f)) {
                    ArchiveMetricNumberUnit(readingDays.toString(), stringResource(R.string.reader_data_unit_day), 19.sp, 11.sp)
                }
                OverviewMetricCell(stringResource(R.string.reader_data_words_read), Modifier.weight(1f)) {
                    if (totalWordsRead != null && totalWordsRead > 0) {
                        val words = archiveWordMetric(totalWordsRead, english)
                        ArchiveMetricNumberUnit(words.value, words.unit, 19.sp, 11.sp)
                    } else MissingMetric()
                }
            }
        }
    }
    BookdockGroupedCard(shape = BookdockShapeTokens.card, showBorder = false) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(16.dp)) {
            if (maxWidth < 100.dp + (if (english) 196.dp else 172.dp) * androidx.compose.ui.platform.LocalDensity.current.fontScale) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ring()
                    metrics()
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ring()
                    Box(Modifier.weight(1f)) { metrics() }
                }
            }
        }
    }
}

@Composable
private fun MissingMetric() {
    Text("—", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = BookdockTheme.colors.inkSecondary)
}

@Composable
private fun OverviewMetricCell(label: String, modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, fontSize = 12.sp, lineHeight = 15.sp, color = BookdockTheme.colors.inkSecondary)
        content()
    }
}

@Composable
private fun ReaderCoverageRing(
    intervals: List<Pair<Double, Double>>,
    centerText: String,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val trackColor = colors.ink.copy(alpha = 0.08f)
    val arcColor = androidx.compose.ui.graphics.Color(0xFF34C759)
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(4.dp)) {
            val stroke = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(color = trackColor, style = stroke)
            for ((start, end) in intervals) {
                val s = start.coerceIn(0.0, 1.0).toFloat()
                val e = end.coerceIn(0.0, 1.0).toFloat()
                if (e > s) {
                    drawArc(
                        color = arcColor,
                        startAngle = -90f + s * 360f,
                        sweepAngle = (e - s) * 360f,
                        useCenter = false,
                        style = stroke,
                    )
                }
            }
        }
        Text(
            text = centerText,
            modifier = Modifier.padding(horizontal = 12.dp).fitMetricWidth(),
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = colors.ink,
            maxLines = 1,
        )
    }
}
