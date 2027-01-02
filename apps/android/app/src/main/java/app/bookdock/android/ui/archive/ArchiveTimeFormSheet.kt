package app.bookdock.android.ui.archive

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.DevicePreferences
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.ArchiveTimeInput
import app.bookdock.android.model.ChapterProgressRange
import app.bookdock.android.model.ChapterProgressSource
import app.bookdock.android.model.ProgressRangeParseResult
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.buildChapterProgressRanges
import app.bookdock.android.model.chapterIndexAtPercent
import app.bookdock.android.model.extractReadingConflictDetails
import app.bookdock.android.model.formatFractionPercent
import app.bookdock.android.model.parseFractionPercentRange
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockDetentSheet
import app.bookdock.android.ui.components.BookdockDualWheelPicker
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.ChapterPickerEntry
import app.bookdock.android.ui.components.ChapterPickerList
import app.bookdock.android.ui.components.ChapterPickerSelectionMode
import app.bookdock.android.ui.library.BookDetailSheetHeader
import app.bookdock.android.ui.theme.BookdockTheme
import androidx.compose.material3.HorizontalDivider
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Shared bottom sheet for retroactive session logging, editing existing sessions,
 * and confirming manual timer sessions. Mirrors iOS `ArchiveTimeFormSheet`.
 */
sealed interface ArchiveTimeFormMode {
    data class ArchiveCreate(
        val initialStartFraction: Double? = null,
        val onSave: suspend (input: ArchiveTimeInput, requestId: String) -> Result<Unit>,
    ) : ArchiveTimeFormMode

    data class ArchiveEdit(
        val editing: ReadingSession,
        val onSave: suspend (input: ArchiveTimeInput) -> Result<Unit>,
    ) : ArchiveTimeFormMode

    data class ManualConfirm(
        val session: ReadingSession,
        val onSave: suspend (ReadingSession) -> Result<Unit>,
        val onDiscard: () -> Unit,
    ) : ArchiveTimeFormMode
}

private data class ManualBaseline(
    val dateStr: String,
    val hours: Int,
    val minutes: Int,
    val recordStartTime: Boolean,
    val startHour: Int,
    val startMinute: Int,
    val startPercentText: String,
    val endPercentText: String,
)

private val TIME_PRESETS_MINUTES = listOf(15, 30, 60, 120)
private val DURATION_HOURS = (0..24).toList()
private val DURATION_MINUTES = (0..59).toList()
private val CLOCK_HOURS_24 = (0..23).toList()
private val HOUR_MINUTE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

private enum class ProgressInputMode {
    PERCENT,
    CHAPTER,
}

private enum class ChapterPickerField {
    START,
    END,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArchiveTimeFormSheet(
    mode: ArchiveTimeFormMode,
    loadChapters: (suspend () -> List<ChapterProgressSource>)? = null,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val devicePrefs = remember(context) { DevicePreferences(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }

    val seedSession = when (mode) {
        is ArchiveTimeFormMode.ArchiveCreate -> null
        is ArchiveTimeFormMode.ArchiveEdit -> mode.editing
        is ArchiveTimeFormMode.ManualConfirm -> mode.session
    }
    val initialDateTime = remember(seedSession?.id, mode::class) {
        val startedAt = seedSession?.startedAt
        if (startedAt != null) {
            Instant.ofEpochMilli(startedAt).atZone(zone)
        } else {
            val parsedDate = seedSession?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                ?: LocalDate.now(zone)
            val nowTime = LocalTime.now(zone)
            parsedDate.atTime(nowTime.hour, nowTime.minute).atZone(zone)
        }
    }
    val initialTotalMinutes = remember(seedSession?.id, mode::class) {
        seedSession?.let { (it.durationSeconds / 60.0).roundToInt().coerceIn(1, 1440) } ?: 30
    }
    val initialHours = (initialTotalMinutes / 60).coerceIn(0, 24)
    val initialMinutes = if (initialHours == 24) 0 else initialTotalMinutes % 60
    val initialRecordStart = when (mode) {
        is ArchiveTimeFormMode.ArchiveCreate -> devicePrefs.loadManualRecordStartTime()
        else -> seedSession?.startedAt != null
    }
    val initialStartPct = when (mode) {
        is ArchiveTimeFormMode.ArchiveCreate -> formatFractionPercent(mode.initialStartFraction)
        is ArchiveTimeFormMode.ArchiveEdit -> formatFractionPercent(mode.editing.startFraction)
        is ArchiveTimeFormMode.ManualConfirm -> formatFractionPercent(mode.session.startFraction)
    }
    val initialEndPct = formatFractionPercent(seedSession?.endFraction)

    val manualBaseline = remember(mode) {
        if (mode is ArchiveTimeFormMode.ManualConfirm) {
            ManualBaseline(
                dateStr = initialDateTime.toLocalDate().toString(),
                hours = initialHours,
                minutes = initialMinutes,
                recordStartTime = initialRecordStart,
                startHour = initialDateTime.hour,
                startMinute = initialDateTime.minute,
                startPercentText = initialStartPct,
                endPercentText = initialEndPct,
            )
        } else {
            null
        }
    }

    var dateValue by remember(mode) { mutableStateOf(initialDateTime.toLocalDate()) }
    var startHour by remember(mode) { mutableIntStateOf(initialDateTime.hour) }
    var startMinute by remember(mode) { mutableIntStateOf(initialDateTime.minute) }
    var hours by remember(mode) { mutableIntStateOf(initialHours) }
    var minutes by remember(mode) { mutableIntStateOf(initialMinutes) }
    var recordStartTime by remember(mode) { mutableStateOf(initialRecordStart) }
    var startPercentText by remember(mode) { mutableStateOf(initialStartPct) }
    var endPercentText by remember(mode) { mutableStateOf(initialEndPct) }
    var progressInputMode by remember(mode) {
        mutableStateOf(
            if (mode is ArchiveTimeFormMode.ArchiveCreate && devicePrefs.loadManualProgressMode() == "chapter") {
                ProgressInputMode.CHAPTER
            } else {
                ProgressInputMode.PERCENT
            },
        )
    }
    var chapterRanges by remember(mode) { mutableStateOf<List<ChapterProgressRange>?>(null) }
    var startChapterIndex by remember(mode) { mutableStateOf<Int?>(null) }
    var endChapterIndex by remember(mode) { mutableStateOf<Int?>(null) }
    var chapterPickerField by remember(mode) { mutableStateOf<ChapterPickerField?>(null) }
    var markFinished by remember(mode) { mutableStateOf(false) }

    LaunchedEffect(mode, loadChapters) {
        chapterRanges = null
        val loader = loadChapters ?: return@LaunchedEffect
        val loaded = runCatching { loader() }.getOrDefault(emptyList())
        chapterRanges = buildChapterProgressRanges(loaded)
    }

    val canUseChapterMode = !chapterRanges.isNullOrEmpty()
    val effectiveProgressMode = if (canUseChapterMode) progressInputMode else ProgressInputMode.PERCENT

    var conflictingIds by remember(mode) { mutableStateOf<List<String>>(emptyList()) }
    var replaceOverlaps by remember(mode) { mutableStateOf(false) }
    var lastSubmission by remember(mode) { mutableStateOf<Pair<String, String>?>(null) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pickingDate by remember { mutableStateOf(false) }
    var pickingStartTime by remember { mutableStateOf(false) }

    fun clearConflicts() {
        if (conflictingIds.isNotEmpty() || replaceOverlaps) {
            conflictingIds = emptyList()
            replaceOverlaps = false
        }
    }

    val totalSeconds = hours * 3600 + minutes * 60
    val isValidDuration = totalSeconds in 60..86_400
    val isManualConfirm = mode is ArchiveTimeFormMode.ManualConfirm
    val isArchiveCreate = mode is ArchiveTimeFormMode.ArchiveCreate

    val isUntouchedManual = manualBaseline != null &&
        dateValue.toString() == manualBaseline.dateStr &&
        hours == manualBaseline.hours &&
        minutes == manualBaseline.minutes &&
        recordStartTime == manualBaseline.recordStartTime &&
        (!recordStartTime || (startHour == manualBaseline.startHour && startMinute == manualBaseline.startMinute)) &&
        startPercentText.trim() == manualBaseline.startPercentText &&
        endPercentText.trim() == manualBaseline.endPercentText

    val canSave = !saving && (isUntouchedManual || isValidDuration)

    val titleRes = when (mode) {
        is ArchiveTimeFormMode.ArchiveCreate -> R.string.archive_add_time
        is ArchiveTimeFormMode.ArchiveEdit -> R.string.archive_edit_session_title
        is ArchiveTimeFormMode.ManualConfirm -> R.string.archive_manual_confirm_title
    }
    val cancelLabelRes = if (isManualConfirm) R.string.archive_manual_discard else R.string.action_cancel
    val fallbackError = stringResource(R.string.archive_save_failed)
    val errMissingBound = stringResource(R.string.archive_progress_missing_bound)
    val errOutOfRange = stringResource(R.string.archive_progress_out_of_range)
    val errEndBeforeStart = stringResource(R.string.archive_progress_end_before_start)
    val errOverlapUnreplaceable = stringResource(R.string.archive_overlap_unreplaceable)
    val errOverlapReplaceable = stringResource(R.string.archive_overlap_replaceable)
    val errOverlapEdit = stringResource(R.string.archive_overlap_edit)

    fun submit() {
        if (!canSave) return
        errorMessage = null

        val progressRange = when (val parsed = parseFractionPercentRange(startPercentText, endPercentText)) {
            is ProgressRangeParseResult.Valid -> parsed.startFraction to parsed.endFraction
            ProgressRangeParseResult.MissingBound -> {
                errorMessage = errMissingBound
                return
            }
            ProgressRangeParseResult.OutOfRange -> {
                errorMessage = errOutOfRange
                return
            }
            ProgressRangeParseResult.EndBeforeStart -> {
                errorMessage = errEndBeforeStart
                return
            }
        }

        val dateStr = dateValue.toString()
        val startedAtMs = if (recordStartTime) {
            dateValue.atTime(startHour, startMinute, 0).atZone(zone).toInstant().toEpochMilli()
        } else {
            null
        }

        when (mode) {
            is ArchiveTimeFormMode.ManualConfirm -> {
                val target = if (isUntouchedManual) {
                    mode.session
                } else {
                    mode.session.copy(
                        startedAt = startedAtMs,
                        endedAt = startedAtMs?.plus(totalSeconds * 1000L),
                        durationSeconds = totalSeconds,
                        date = dateStr,
                        timezone = zone.id,
                        startCfi = null,
                        endCfi = null,
                        startFraction = progressRange.first,
                        endFraction = progressRange.second,
                        fragments = emptyList(),
                        coverage = emptyList(),
                    )
                }
                saving = true
                scope.launch {
                    val result = mode.onSave(target)
                    saving = false
                    if (result.isSuccess) {
                        onDismiss()
                    } else {
                        val err = result.exceptionOrNull()
                        errorMessage = if (extractReadingConflictDetails(err) != null) {
                            errOverlapEdit
                        } else {
                            err?.message?.takeIf { it.isNotBlank() } ?: fallbackError
                        }
                    }
                }
            }

            is ArchiveTimeFormMode.ArchiveEdit -> {
                val input = ArchiveTimeInput(
                    date = dateStr,
                    durationSeconds = totalSeconds,
                    startedAt = startedAtMs,
                    timezone = zone.id,
                    startFraction = progressRange.first,
                    endFraction = progressRange.second,
                )
                saving = true
                scope.launch {
                    val result = mode.onSave(input)
                    saving = false
                    if (result.isSuccess) {
                        onDismiss()
                    } else {
                        val err = result.exceptionOrNull()
                        errorMessage = if (extractReadingConflictDetails(err) != null) {
                            errOverlapEdit
                        } else {
                            err?.message?.takeIf { it.isNotBlank() } ?: fallbackError
                        }
                    }
                }
            }

            is ArchiveTimeFormMode.ArchiveCreate -> {
                val replaceIds = if (replaceOverlaps) conflictingIds else emptyList()
                val input = ArchiveTimeInput(
                    date = dateStr,
                    durationSeconds = totalSeconds,
                    startedAt = startedAtMs,
                    timezone = zone.id,
                    replaceSessionIds = replaceIds,
                    startFraction = progressRange.first,
                    endFraction = progressRange.second,
                    startChapterIndex = if (progressRange.first != null) startChapterIndex else null,
                    endChapterIndex = if (progressRange.second != null) endChapterIndex else null,
                    finished = markFinished,
                )
                val fingerprint = input.submissionFingerprint()
                val requestId = lastSubmission?.takeIf { it.first == fingerprint }?.second
                    ?: UUID.randomUUID().toString().also { lastSubmission = fingerprint to it }
                saving = true
                scope.launch {
                    val result = mode.onSave(input, requestId)
                    saving = false
                    if (result.isSuccess) {
                        onDismiss()
                    } else {
                        val err = result.exceptionOrNull()
                        val conflict = extractReadingConflictDetails(err)
                        if (conflict != null) {
                            if (conflict.hasUnreplaceableConflicts || conflict.conflictingSessionIds.isEmpty()) {
                                conflictingIds = emptyList()
                                replaceOverlaps = false
                                errorMessage = errOverlapUnreplaceable
                            } else {
                                conflictingIds = conflict.conflictingSessionIds
                                errorMessage = errOverlapReplaceable
                            }
                        } else {
                            errorMessage = err?.message?.takeIf { it.isNotBlank() } ?: fallbackError
                        }
                    }
                }
            }
        }
    }

    if (pickingDate) {
        ArchiveDateDialog(
            initial = dateValue,
            week = false,
            onDismiss = { pickingDate = false },
            onConfirm = {
                pickingDate = false
                dateValue = it
                clearConflicts()
            },
        )
    }

    val activeChapterField = chapterPickerField
    val availableRanges = chapterRanges
    if (activeChapterField != null && !availableRanges.isNullOrEmpty()) {
        val scrollTarget = remember(activeChapterField, startChapterIndex, endChapterIndex, startPercentText, endPercentText, availableRanges) {
            when (activeChapterField) {
                ChapterPickerField.START -> {
                    startChapterIndex
                        ?: startPercentText.trim().toDoubleOrNull()?.let { chapterIndexAtPercent(availableRanges, it) }
                        ?: (mode as? ArchiveTimeFormMode.ArchiveCreate)?.initialStartFraction?.let {
                            chapterIndexAtPercent(availableRanges, it * 100.0)
                        }
                }
                ChapterPickerField.END -> {
                    endChapterIndex
                        ?: startChapterIndex
                        ?: endPercentText.trim().toDoubleOrNull()?.let { chapterIndexAtPercent(availableRanges, it) }
                }
            }
        }
        val entries = remember(availableRanges, activeChapterField) {
            availableRanges.map { range ->
                val pct = if (activeChapterField == ChapterPickerField.START) range.startPct else range.endPct
                ChapterPickerEntry(
                    index = range.index,
                    title = range.title,
                    depth = range.depth,
                    trailingLabel = "${pct.roundToInt()}%",
                )
            }
        }
        val selected = remember(activeChapterField, startChapterIndex, endChapterIndex) {
            val idx = if (activeChapterField == ChapterPickerField.START) startChapterIndex else endChapterIndex
            if (idx != null) setOf(idx) else emptySet()
        }
        val sheetTitle = stringResource(
            if (activeChapterField == ChapterPickerField.START) R.string.archive_time_start_chapter
            else R.string.archive_time_end_chapter,
        )
        BookdockDetentSheet(onDismissRequest = { chapterPickerField = null }) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BookdockCloseButton(
                        contentDescription = stringResource(R.string.action_close),
                        onClick = { chapterPickerField = null },
                    )
                    Text(
                        text = sheetTitle,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp),
                    )
                }
                ChapterPickerList(
                    entries = entries,
                    selectedIndices = selected,
                    mode = ChapterPickerSelectionMode.SINGLE,
                    isDisabled = { idx ->
                        activeChapterField == ChapterPickerField.END &&
                            startChapterIndex != null &&
                            idx < startChapterIndex!!
                    },
                    scrollToIndex = scrollTarget,
                    onSelect = { picked ->
                        val nextStart = when (activeChapterField) {
                            ChapterPickerField.START -> picked
                            ChapterPickerField.END -> {
                                val cur = startChapterIndex
                                if (cur == null || cur > picked) picked else cur
                            }
                        }
                        val nextEnd = when (activeChapterField) {
                            ChapterPickerField.END -> picked
                            ChapterPickerField.START -> {
                                val cur = endChapterIndex
                                if (cur == null || cur < picked) picked else cur
                            }
                        }
                        val startRange = availableRanges.getOrNull(nextStart)
                        val endRange = availableRanges.getOrNull(nextEnd)
                        if (startRange != null && endRange != null) {
                            startChapterIndex = nextStart
                            endChapterIndex = nextEnd
                            startPercentText = formatFractionPercent(startRange.startPct / 100.0)
                            endPercentText = formatFractionPercent(endRange.endPct / 100.0)
                            clearConflicts()
                        }
                        chapterPickerField = null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                )
            }
        }
    }

    val scroll = rememberScrollState()
    val amber = ArchiveTheme.amberAccent(colors.isDark)

    BookdockSheet(
        onDismissRequest = { if (!saving) onDismiss() },
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
            BookDetailSheetHeader(
                title = stringResource(titleRes),
                leadingText = stringResource(cancelLabelRes),
                onLeadingClick = {
                    if (!saving) {
                        if (mode is ArchiveTimeFormMode.ManualConfirm) mode.onDiscard()
                        onDismiss()
                    }
                },
                trailingText = stringResource(R.string.action_save),
                trailingEnabled = canSave,
                onTrailingClick = ::submit,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 1. Reading Duration
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FormSectionLabel(stringResource(R.string.archive_time_duration_section))
                    BookdockGroupedCard {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TIME_PRESETS_MINUTES.forEach { preset ->
                                    val selected = (hours * 60 + minutes) == preset
                                    val label = if (preset < 60) {
                                        stringResource(R.string.archive_preset_minutes_fmt, preset)
                                    } else {
                                        stringResource(R.string.archive_preset_hours_fmt, preset / 60)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(CircleShape)
                                            .background(if (selected) colors.ink else colors.ink.copy(alpha = 0.07f))
                                            .clickable(enabled = !saving, role = Role.Button) {
                                                hours = preset / 60
                                                minutes = preset % 60
                                                clearConflicts()
                                            }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = label,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (selected) colors.surface else colors.ink,
                                        )
                                    }
                                }
                            }

                            val hourUnit = stringResource(R.string.archive_unit_hour)
                            val minuteUnit = stringResource(R.string.archive_unit_minute)
                            BookdockDualWheelPicker(
                                firstItems = DURATION_HOURS,
                                firstSelectedIndex = hours.coerceIn(0, 24),
                                onFirstSelectedIndexChange = { next ->
                                    hours = next
                                    if (next == 24 && minutes != 0) minutes = 0
                                    clearConflicts()
                                },
                                firstItemLabel = { "$it $hourUnit" },
                                secondItems = DURATION_MINUTES,
                                secondSelectedIndex = if (hours == 24) 0 else minutes.coerceIn(0, 59),
                                onSecondSelectedIndexChange = { next ->
                                    minutes = if (hours == 24) 0 else next
                                    clearConflicts()
                                },
                                secondItemLabel = { "$it $minuteUnit" },
                                firstEnabled = !saving,
                                secondEnabled = !saving,
                                itemHeight = 32.dp,
                            )
                        }
                    }
                }

                // 2. Date & Start Time
                BookdockGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.archive_time_record_start),
                            fontSize = 15.sp,
                            color = colors.ink,
                            modifier = Modifier.weight(1f),
                        )
                        BookdockSwitch(
                            checked = recordStartTime,
                            enabled = !saving,
                            onCheckedChange = {
                                recordStartTime = it
                                if (!it) pickingStartTime = false
                                if (isArchiveCreate) devicePrefs.saveManualRecordStartTime(it)
                                clearConflicts()
                            },
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = 0.5.dp,
                        color = colors.hairline,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !saving, role = Role.Button) { pickingDate = true }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.archive_time_date),
                            fontSize = 15.sp,
                            color = colors.ink,
                        )
                        Text(
                            text = dateValue.toString(),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                    }
                    AnimatedVisibility(
                        visible = recordStartTime,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 16.dp),
                                thickness = 0.5.dp,
                                color = colors.hairline,
                            )
                            val formattedTime = remember(startHour, startMinute) {
                                LocalTime.of(startHour, startMinute).format(HOUR_MINUTE_FMT)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !saving, role = Role.Button) {
                                        pickingStartTime = !pickingStartTime
                                    }
                                    .padding(horizontal = 16.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.archive_time_start_time),
                                    fontSize = 15.sp,
                                    color = colors.ink,
                                )
                                Text(
                                    text = formattedTime,
                                    fontSize = 14.sp,
                                    fontWeight = if (pickingStartTime) FontWeight.SemiBold else FontWeight.Medium,
                                    color = colors.ink,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    modifier = Modifier
                                        .clip(BookdockShapeTokens.segmentedTrack)
                                        .background(
                                            if (pickingStartTime) colors.ink.copy(alpha = 0.12f)
                                            else colors.ink.copy(alpha = 0.06f),
                                        )
                                        .padding(horizontal = 11.dp, vertical = 5.dp),
                                )
                            }
                            AnimatedVisibility(
                                visible = pickingStartTime,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut(),
                            ) {
                                Column {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 16.dp),
                                        thickness = 0.5.dp,
                                        color = colors.hairline,
                                    )
                                    BookdockDualWheelPicker(
                                        firstItems = CLOCK_HOURS_24,
                                        firstSelectedIndex = startHour.coerceIn(0, 23),
                                        onFirstSelectedIndexChange = { next ->
                                            startHour = next
                                            clearConflicts()
                                        },
                                        firstItemLabel = { String.format(Locale.US, "%02d", it) },
                                        secondItems = DURATION_MINUTES,
                                        secondSelectedIndex = startMinute.coerceIn(0, 59),
                                        onSecondSelectedIndexChange = { next ->
                                            startMinute = next
                                            clearConflicts()
                                        },
                                        secondItemLabel = { String.format(Locale.US, "%02d", it) },
                                        firstEnabled = !saving,
                                        secondEnabled = !saving,
                                        centerSeparator = ":",
                                        itemHeight = 32.dp,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. Reading Progress
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        FormSectionLabel(stringResource(R.string.archive_time_progress_section))
                        if (canUseChapterMode) {
                            Row(
                                modifier = Modifier
                                    .clip(BookdockShapeTokens.segmentedTrack)
                                    .background(colors.ink.copy(alpha = 0.08f))
                                    .padding(2.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                listOf(
                                    ProgressInputMode.PERCENT to R.string.archive_time_progress_mode_percent,
                                    ProgressInputMode.CHAPTER to R.string.archive_time_progress_mode_chapter,
                                ).forEach { (tabMode, labelRes) ->
                                    val active = effectiveProgressMode == tabMode
                                    Text(
                                        text = stringResource(labelRes),
                                        fontSize = 12.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (active) colors.ink else colors.inkSecondary,
                                        modifier = Modifier
                                            .clip(BookdockShapeTokens.segmentedTrack)
                                            .background(if (active) colors.surface else androidx.compose.ui.graphics.Color.Transparent)
                                            .then(
                                                if (active) {
                                                    Modifier.border(
                                                        width = 0.5.dp,
                                                        color = colors.ink.copy(alpha = 0.10f),
                                                        shape = BookdockShapeTokens.segmentedTrack,
                                                    )
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .clickable(enabled = !saving, role = Role.Button) {
                                                progressInputMode = tabMode
                                                if (isArchiveCreate) {
                                                    devicePrefs.saveManualProgressMode(
                                                        if (tabMode == ProgressInputMode.CHAPTER) "chapter" else "percent",
                                                    )
                                                }
                                            }
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                    BookdockGroupedCard {
                        if (effectiveProgressMode == ProgressInputMode.PERCENT) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ProgressPercentField(
                                    label = stringResource(R.string.archive_time_progress_start),
                                    value = startPercentText,
                                    enabled = !saving,
                                    modifier = Modifier.weight(1f),
                                    onValueChange = { next ->
                                        startPercentText = sanitizePercentInput(next)
                                        startChapterIndex = null
                                        endChapterIndex = null
                                        clearConflicts()
                                    },
                                )
                                ProgressPercentField(
                                    label = stringResource(R.string.archive_time_progress_end),
                                    value = endPercentText,
                                    enabled = !saving,
                                    modifier = Modifier.weight(1f),
                                    onValueChange = { next ->
                                        endPercentText = sanitizePercentInput(next)
                                        startChapterIndex = null
                                        endChapterIndex = null
                                        clearConflicts()
                                    },
                                )
                            }
                        } else {
                            val selectedStart = startChapterIndex?.let { availableRanges?.getOrNull(it) }
                            val selectedEnd = endChapterIndex?.let { availableRanges?.getOrNull(it) }
                            Column {
                                ChapterSelectRow(
                                    label = stringResource(R.string.archive_time_start_chapter),
                                    selectedTitle = selectedStart?.title,
                                    enabled = !saving,
                                    onClick = { chapterPickerField = ChapterPickerField.START },
                                )
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 16.dp),
                                    thickness = 0.5.dp,
                                    color = colors.hairline,
                                )
                                ChapterSelectRow(
                                    label = stringResource(R.string.archive_time_end_chapter),
                                    selectedTitle = selectedEnd?.title,
                                    enabled = !saving,
                                    onClick = { chapterPickerField = ChapterPickerField.END },
                                )
                                val parsedStart = startPercentText.trim().toDoubleOrNull()
                                val parsedEnd = endPercentText.trim().toDoubleOrNull()
                                val hasValidRange = parsedStart != null && parsedEnd != null && parsedEnd >= parsedStart
                                AnimatedVisibility(
                                    visible = hasValidRange,
                                    enter = expandVertically() + fadeIn(),
                                    exit = shrinkVertically() + fadeOut(),
                                ) {
                                    if (parsedStart != null && parsedEnd != null && parsedEnd >= parsedStart) {
                                        val previewText = remember(parsedStart, parsedEnd) {
                                            formatProgressPreviewSummary(parsedStart, parsedEnd)
                                        }
                                        Column {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(start = 16.dp),
                                                thickness = 0.5.dp,
                                                color = colors.hairline,
                                            )
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = previewText,
                                                    fontSize = 12.5.sp,
                                                    color = colors.inkSecondary,
                                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                                )
                                                Text(
                                                    text = stringResource(R.string.archive_time_clear_progress),
                                                    fontSize = 12.5.sp,
                                                    color = colors.inkSecondary,
                                                    modifier = Modifier
                                                        .clip(BookdockShapeTokens.control)
                                                        .clickable(enabled = !saving, role = Role.Button) {
                                                            startChapterIndex = null
                                                            endChapterIndex = null
                                                            startPercentText = ""
                                                            endPercentText = ""
                                                            clearConflicts()
                                                        }
                                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (isArchiveCreate) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 16.dp),
                                thickness = 0.5.dp,
                                color = colors.hairline,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.archive_time_mark_finished),
                                    fontSize = 15.sp,
                                    color = colors.ink,
                                    modifier = Modifier.weight(1f),
                                )
                                BookdockSwitch(
                                    checked = markFinished,
                                    enabled = !saving,
                                    onCheckedChange = {
                                        markFinished = it
                                        clearConflicts()
                                    },
                                )
                            }
                        }
                    }
                }

                // 4. Overlap Conflict Replacement (create mode only)
                if (conflictingIds.isNotEmpty() && isArchiveCreate) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BookdockGroupedCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.archive_overlap_replace_toggle),
                                    fontSize = 15.sp,
                                    color = amber,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                BookdockSwitch(
                                    checked = replaceOverlaps,
                                    enabled = !saving,
                                    onCheckedChange = { replaceOverlaps = it },
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.archive_overlap_replace_footer),
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    BookdockGroupedCard {
                        Text(
                            text = errorMessage.orEmpty(),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = colors.destructive,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun FormSectionLabel(text: String) {
    val colors = BookdockTheme.colors
    Text(
        text = text,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Medium,
        color = colors.inkSecondary,
        modifier = Modifier.padding(horizontal = 14.dp),
    )
}

@Composable
private fun ProgressPercentField(
    label: String,
    value: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onValueChange: (String) -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            color = colors.ink,
        )
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.ink.copy(alpha = 0.06f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = TextStyle(
                    fontSize = 14.5.sp,
                    color = colors.ink,
                    textAlign = TextAlign.End,
                    fontWeight = FontWeight.Medium,
                ),
                cursorBrush = SolidColor(colors.ink),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.width(44.dp),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterEnd) {
                        if (value.isEmpty()) {
                            Text(
                                text = "—",
                                fontSize = 14.5.sp,
                                color = colors.inkTertiary,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            Spacer(Modifier.width(3.dp))
            Text(
                text = "%",
                fontSize = 13.5.sp,
                color = colors.inkSecondary,
            )
        }
    }
}

@Composable
private fun ChapterSelectRow(
    label: String,
    selectedTitle: String?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            color = colors.ink,
        )
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                text = selectedTitle ?: stringResource(R.string.archive_time_select_chapter),
                fontSize = 14.sp,
                fontWeight = if (selectedTitle != null) FontWeight.Medium else FontWeight.Normal,
                color = if (selectedTitle != null) colors.ink else colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun formatProgressPreviewSummary(startPct: Double, endPct: Double): String {
    val rawDelta = (endPct - startPct).coerceAtLeast(0.0)
    val useTwoDecimals = rawDelta > 0.0 && rawDelta < 1.0
    val scale = if (useTwoDecimals) 100.0 else 10.0
    val roundedStart = kotlin.math.round(startPct * scale) / scale
    val roundedEnd = kotlin.math.round(endPct * scale) / scale
    val displayDelta = (roundedEnd - roundedStart).coerceAtLeast(0.0)
    val fmt = if (useTwoDecimals) "%.2f%% → %.2f%% (+%.2f%%)" else "%.1f%% → %.1f%% (+%.1f%%)"
    return String.format(Locale.US, fmt, roundedStart, roundedEnd, displayDelta)
}

private fun sanitizePercentInput(raw: String): String {
    val filtered = buildString {
        var seenDot = false
        for (ch in raw) {
            when {
                ch.isDigit() -> append(ch)
                ch == '.' && !seenDot -> {
                    seenDot = true
                    append(ch)
                }
            }
        }
    }
    return filtered.take(6)
}
