package app.bookdock.android.ui.archive

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveBookStat
import app.bookdock.android.model.ArchiveReviewItem
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.BookArchiveDetail
import app.bookdock.android.model.BookArchiveTarget
import app.bookdock.android.model.BookNoteSort
import app.bookdock.android.model.BookSummaryCard
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReaderReadStatus
import app.bookdock.android.model.ReadingCompletion
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.formatArchiveDuration
import app.bookdock.android.model.formatStandaloneNotesExport
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogTextField
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.reader.IdeaImages
import app.bookdock.android.ui.reader.ReaderNotesSheet
import app.bookdock.android.ui.theme.BookdockTheme
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class BookArchiveSegment {
    NOTES,
    DATA,
}

@Composable
internal fun BookArchiveScreen(
    entry: ArchiveBookStat?,
    cover: ArchiveCover,
    onRead: () -> Unit,
    onDetail: (() -> Unit)?,
    target: BookArchiveTarget,
    libraryBook: LibraryBookItem?,
    canMutateNotes: Boolean,
    canClearArchive: Boolean,
    imageStore: IdeaImages,
    initialNoteSort: BookNoteSort,
    onSaveNoteSort: (BookNoteSort) -> Unit,
    detail: BookArchiveDetail?,
    loading: Boolean,
    errorMessage: String?,
    onLoad: () -> Unit,
    onReloadDetail: () -> Unit,
    onAddTime: suspend (date: String, durationMinutes: Int, finished: Boolean) -> Result<Unit>,
    onUpdateSession: suspend (session: ReadingSession, date: String, durationMinutes: Int) -> Result<Unit>,
    onDeleteSession: suspend (sessionId: String) -> Result<Unit>,
    onAddCompletion: suspend (completedAtMs: Long) -> Result<Unit>,
    onUpdateCompletion: suspend (completion: ReadingCompletion, completedAtMs: Long) -> Result<Unit>,
    onDeleteCompletion: suspend (completionId: String) -> Result<Unit>,
    bookCardOrder: List<BookSummaryCard>,
    enabledBookCards: Set<BookSummaryCard>,
    onSaveBookCards: (List<BookSummaryCard>, Set<BookSummaryCard>) -> Unit,
    onResetBookCards: () -> Unit,
    sessionsLoadingMore: Boolean,
    onLoadMoreSessions: () -> Unit,
    onClearScope: suspend (scope: String) -> Result<Boolean>,
    marks: List<ReaderMark>,
    reviews: List<ArchiveReviewItem>,
    notesLoading: Boolean,
    notesError: String?,
    notesBusy: Boolean,
    notesMutationError: String?,
    notesRevisionId: String,
    onRetryNotes: () -> Unit,
    onDeleteMarks: (List<ReaderMark>) -> Unit,
    onBatchDeleteMarks: (List<ReaderMark>, () -> Unit) -> Unit,
    onSaveEditedMark: (ReaderMark) -> Unit,
    onDeleteReview: (ArchiveReviewItem) -> Unit,
    onOpenBookAtCfi: (String) -> Unit,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val isEnglish = LocalConfiguration.current.locales.get(0)?.language == "en"
    var segment by remember(target.stableId) { mutableStateOf(BookArchiveSegment.NOTES) }
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var showAddTime by remember { mutableStateOf(false) }
    var editingSession by remember { mutableStateOf<ReadingSession?>(null) }
    var selectNotes by remember { mutableStateOf(false) }
    var clearMenu by remember { mutableStateOf(false) }
    var editCardsTick by remember { mutableIntStateOf(0) }
    var pendingClearScope by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    var pendingDeleteMarks by remember { mutableStateOf<List<ReaderMark>?>(null) }
    var editingMark by remember { mutableStateOf<ReaderMark?>(null) }
    var deletingReview by remember { mutableStateOf<ArchiveReviewItem?>(null) }

    val noLinkedBookMsg = stringResource(R.string.archive_no_linked_book)
    val jumpUnavailableMsg = stringResource(R.string.notes_jump_unavailable)
    val copiedMsg = stringResource(R.string.copied_to_clipboard)

    LaunchedEffect(target) {
        onLoad()
    }

    var collapsed by remember(target.stableId, segment) { mutableFloatStateOf(0f) }
    var headerHeight by remember { mutableIntStateOf(0) }
    val headerScroll = remember(target.stableId, segment) {
        object : NestedScrollConnection {
            private fun move(delta: Float): Offset {
                val previous = collapsed
                collapsed = (previous - delta).coerceIn(0f, headerHeight.toFloat())
                return Offset(0f, previous - collapsed)
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (available.y < 0f) move(available.y) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (available.y > 0f) move(available.y) else Offset.Zero
        }
    }

    Column(
        modifier = Modifier
            .nestedScroll(headerScroll)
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
                Text(text = stringResource(R.string.action_back), fontSize = 15.sp, color = colors.ink)
            }
            Text(
                text = stringResource(R.string.archive_book_title),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 92.dp),
            )
            Box(Modifier.align(Alignment.CenterEnd)) {
                Icon(Icons.Outlined.MoreHoriz, stringResource(R.string.archive_more_actions),
                    Modifier.size(38.dp).clip(CircleShape).clickable {
                        clearMenu = false
                        moreMenuExpanded = true
                    }.padding(7.dp), tint = colors.ink)
                BookdockPopupMenu(expanded = moreMenuExpanded, onDismissRequest = { moreMenuExpanded = false }) {
                    if (clearMenu) {
                        listOf("time" to R.string.archive_clear_time_only, "notes" to R.string.archive_clear_notes_only,
                            "all" to R.string.archive_clear_all_only).forEach { (key, label) ->
                            BookdockMenuItem(text = stringResource(label), destructive = true, onClick = {
                                moreMenuExpanded = false
                                pendingClearScope = key
                            })
                        }
                    } else {
                        if (segment == BookArchiveSegment.DATA) {
                            BookdockMenuItem(text = stringResource(R.string.archive_edit_cards), onClick = {
                                moreMenuExpanded = false
                                editCardsTick++
                            })
                        } else {
                            BookdockMenuItem(text = stringResource(R.string.archive_select_notes), onClick = {
                                moreMenuExpanded = false
                                selectNotes = true
                            })
                        }
                        if (libraryBook != null) {
                            BookdockMenuItem(text = stringResource(R.string.archive_add_time), onClick = {
                                moreMenuExpanded = false
                                showAddTime = true
                            })
                        }
                        if (canClearArchive) {
                            BookdockMenuDivider()
                            BookdockMenuItem(text = stringResource(R.string.archive_clear_menu), destructive = true, onClick = { clearMenu = true })
                        }
                    }
                }
            }
        }

        Column(Modifier.clipToBounds().layout { measurable, constraints ->
            val header = measurable.measure(constraints.copy(minHeight = 0))
            headerHeight = header.height
            val hidden = collapsed.roundToInt().coerceIn(0, header.height)
            layout(header.width, header.height - hidden) { header.placeRelative(0, -hidden) }
        }) {
            val accent = ArchiveTheme.chartAccent(colors.isDark)
            val stat = entry ?: ArchiveBookStat(target.bookId, target.title, target.author, 0, target.isDevice)
            val status = when (libraryBook) {
                is LibraryBookItem.Device -> libraryBook.book.readStatus
                is LibraryBookItem.Server -> libraryBook.book.readStatus
                null -> stat.readStatus
            }?.let { ReaderReadStatus.fromRaw(it) }
            val dot = when (status) {
                ReaderReadStatus.READING -> accent
                ReaderReadStatus.FINISHED -> ArchiveTheme.indigoAccent(colors.isDark)
                ReaderReadStatus.WISHLIST -> ArchiveTheme.amberAccent(colors.isDark)
                else -> colors.inkSecondary
            }
            Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(colors.surface).padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.weight(1f).then(if (onDetail != null) Modifier.clickable(onClick = onDetail) else Modifier),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    cover(stat, libraryBook, Modifier.width(50.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(target.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (target.author.isNotBlank()) Text(target.author, fontSize = 12.sp, color = colors.inkSecondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (status != null) Row(Modifier.clip(CircleShape).background(colors.groupedCanvas).padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(Modifier.size(5.5.dp).background(dot, CircleShape))
                                Text(stringResource(readStatusFilterLabelRes(status)), fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium, color = colors.inkSecondary)
                            }
                            val count = detail?.completions?.size ?: 0
                            if (count > 1) Text(stringResource(R.string.archive_finished_count, count),
                                fontSize = 11.sp, color = colors.inkSecondary, maxLines = 1)
                            else if (stat.imported) Text(stringResource(R.string.archive_imported), fontSize = 11.sp, color = colors.inkSecondary)
                        }
                    }
                }
                if (libraryBook != null) Text(stringResource(R.string.archive_read), color = accent, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(CircleShape).background(accent.copy(alpha = .12f))
                        .clickable(role = Role.Button, onClick = onRead).padding(horizontal = 14.dp, vertical = 7.dp))
            }
            BookdockSegmentedControl(
                options = listOf(stringResource(R.string.archive_segment_notes), stringResource(R.string.archive_segment_data)),
                selectedIndex = segment.ordinal,
                onSelect = { segment = BookArchiveSegment.entries[it]; editCardsTick = 0; selectNotes = false },
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            )
        }

        if (segment == BookArchiveSegment.NOTES) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    notesLoading && marks.isEmpty() && reviews.isEmpty() -> {
                        Box(Modifier.padding(horizontal = 20.dp)) { ArchivePlaceholders() }
                    }
                    notesError != null -> {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                        ) {
                            Text(notesError, fontSize = 13.5.sp, color = colors.inkSecondary)
                            TextButton(onClick = onRetryNotes) {
                                Text(stringResource(R.string.action_retry), color = colors.ink)
                            }
                        }
                    }
                    else -> {
                        ReaderNotesSheet(
                            imageStore = imageStore,
                            onShareMark = { mark ->
                                val body = when (mark.type) {
                                    ReaderMarkType.NOTE -> listOfNotNull(
                                        mark.note?.takeIf { it.isNotBlank() },
                                        mark.text.takeIf { it.isNotBlank() },
                                    ).joinToString("\n\n")
                                    else -> mark.text
                                }
                                val shareText = if (mark.chapter.isNullOrBlank()) body else "${mark.chapter}\n\n$body"
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, target.title)
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                context.startActivity(Intent.createChooser(send, null))
                            },
                            bookTitle = target.title,
                            marks = marks,
                            marksConfirmed = true,
                            loadFailed = false,
                            onRetryLoad = onRetryNotes,
                            isServerBook = !target.isDevice,
                            mutationBusy = notesBusy,
                            mutationError = notesMutationError,
                            revisionId = notesRevisionId,
                            chapters = emptyList(),
                            initialSort = initialNoteSort,
                            onSortChange = onSaveNoteSort,
                            onJump = { cfi ->
                                if (libraryBook != null) onOpenBookAtCfi(cfi) else onShowToast(noLinkedBookMsg)
                            },
                            onJumpUnavailable = { onShowToast(jumpUnavailableMsg) },
                            onEditMark = { mark -> editingMark = mark },
                            onDeleteMark = { mark -> pendingDeleteMarks = listOf(mark) },
                            onBatchDelete = onBatchDeleteMarks,
                            formatExport = { payload, format, _ ->
                                withContext(Dispatchers.IO) {
                                    formatStandaloneNotesExport(payload, format.name.lowercase(), isEnglish)
                                }
                            },
                            onCopied = { onShowToast(copiedMsg) },
                            embedded = true,
                            selectionRequested = selectNotes,
                            onSelectionStarted = { selectNotes = false },
                            reviews = reviews,
                            onDeleteReview = { review -> deletingReview = review },
                            canMutate = canMutateNotes,
                            emptyTitle = stringResource(R.string.archive_empty_notes_reviews),
                            onDismiss = {},
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 4.dp),
            ) {
                BookArchiveDataSection(
                    detail = detail,
                    loading = loading,
                    errorMessage = errorMessage,
                    canMutateData = libraryBook != null,
                    cardOrder = bookCardOrder,
                    enabledCards = enabledBookCards,
                    onSaveCards = onSaveBookCards,
                    onResetCards = onResetBookCards,
                    sessionsLoadingMore = sessionsLoadingMore,
                    onLoadMoreSessions = onLoadMoreSessions,
                    onRequestTime = { showAddTime = true },
                    onEditSession = { editingSession = it },
                    editCardsTick = editCardsTick,
                    onAddCompletion = onAddCompletion,
                    onUpdateCompletion = onUpdateCompletion,
                    onDeleteSession = onDeleteSession,
                    onDeleteCompletion = onDeleteCompletion,
                    onReloadAfterMutation = onReloadDetail,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (showAddTime || editingSession != null) {
        val targetSession = editingSession
        val isEdit = targetSession != null
        var dateText by remember(targetSession?.id, showAddTime) {
            mutableStateOf(targetSession?.date ?: LocalDate.now().toString())
        }
        var minutesText by remember(targetSession?.id, showAddTime) {
            mutableStateOf(((targetSession?.durationSeconds ?: 1800) / 60).coerceAtLeast(1).toString())
        }
        var markFinished by remember { mutableStateOf(false) }
        var submitting by remember { mutableStateOf(false) }
        var submitError by remember { mutableStateOf<String?>(null) }
        val fallback = stringResource(R.string.archive_save_failed)
        val validDate = runCatching { LocalDate.parse(dateText.trim()) }.isSuccess
        val validMinutes = minutesText.trim().toIntOrNull()?.let { it in 1..1440 } == true
        val dismiss = { if (!submitting) { showAddTime = false; editingSession = null } }

        BookdockDialog(
            onDismissRequest = dismiss,
            title = stringResource(if (isEdit) R.string.archive_edit_session_title else R.string.archive_add_time),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(15, 30, 60, 120).forEach { minutes ->
                    val tint = ArchiveTheme.chartAccent(colors.isDark)
                    val selected = minutesText == minutes.toString()
                    Box(Modifier.weight(1f).clip(CircleShape).background(if (selected) tint.copy(alpha = .14f) else colors.groupedCanvas)
                        .clickable(enabled = !submitting) { minutesText = minutes.toString() }.padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center) {
                        Text(formatArchiveDuration(minutes * 60, isEnglish), fontSize = 12.sp, color = if (selected) tint else colors.ink)
                    }
                }
            }
            BookDatePickerRow(dateText, !submitting) { dateText = it }
            BookdockDialogTextField(
                value = minutesText,
                onValueChange = { minutesText = it.filter(Char::isDigit).take(4) },
                placeholder = stringResource(R.string.archive_time_minutes),
                autoFocus = true,
            )
            if (!isEdit) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.archive_time_mark_finished), fontSize = 14.5.sp, color = colors.ink, modifier = Modifier.weight(1f))
                    BookdockSwitch(checked = markFinished, onCheckedChange = { markFinished = it })
                }
            }
            if (!submitError.isNullOrBlank()) {
                Text(submitError.orEmpty(), fontSize = 12.5.sp, color = colors.destructive, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(if (submitting) R.string.loading else R.string.action_save),
                enabled = !submitting && validDate && validMinutes,
                emphasized = true,
                onClick = {
                    val mins = minutesText.trim().toIntOrNull() ?: return@BookdockDialogAction
                    submitting = true
                    submitError = null
                    scope.launch {
                        val result = if (targetSession != null) {
                            onUpdateSession(targetSession, dateText.trim(), mins)
                        } else {
                            onAddTime(dateText.trim(), mins, markFinished)
                        }
                        submitting = false
                        if (result.isSuccess) {
                            showAddTime = false
                            editingSession = null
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

    pendingClearScope?.let { scopeValue ->
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }
        val fallback = stringResource(R.string.archive_save_failed)
        val titleRes = when (scopeValue) {
            "time" -> R.string.archive_clear_time_title
            "notes" -> R.string.archive_clear_notes_title
            else -> R.string.archive_clear_all_title
        }
        val msgRes = when (scopeValue) {
            "time" -> R.string.archive_clear_time_msg
            "notes" -> R.string.archive_clear_notes_msg
            else -> R.string.archive_clear_all_msg
        }
        BookdockDialog(
            onDismissRequest = { if (!busy) pendingClearScope = null },
            title = stringResource(titleRes),
            message = err ?: stringResource(msgRes),
        ) {
            BookdockDialogAction(
                text = stringResource(if (busy) R.string.loading else when (scopeValue) {
                    "time" -> R.string.archive_delete_time
                    "notes" -> R.string.archive_delete_notes
                    else -> R.string.archive_delete_all
                }),
                destructive = true,
                enabled = !busy,
                onClick = {
                    busy = true
                    err = null
                    scope.launch {
                        val result = onClearScope(scopeValue)
                        busy = false
                        result.fold(
                            onSuccess = { remaining ->
                                pendingClearScope = null
                                if (!remaining) onBack() else onReloadDetail()
                            },
                            onFailure = { e -> err = e.message ?: fallback },
                        )
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(text = stringResource(R.string.action_cancel), enabled = !busy, onClick = { pendingClearScope = null })
        }
    }

    pendingDeleteMarks?.let { targets ->
        BookdockDialog(
            onDismissRequest = { pendingDeleteMarks = null },
            title = stringResource(R.string.archive_delete_notes_confirm_fmt, targets.size),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = {
                    pendingDeleteMarks = null
                    onDeleteMarks(targets)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(text = stringResource(R.string.action_cancel), onClick = { pendingDeleteMarks = null })
        }
    }

    editingMark?.let { mark ->
        val isBookmark = mark.type == ReaderMarkType.BOOKMARK
        var textValue by remember(mark.id) {
            mutableStateOf(if (isBookmark) mark.bookmarkText.title.orEmpty() else mark.note.orEmpty())
        }
        BookdockDialog(
            onDismissRequest = { editingMark = null },
            title = stringResource(if (isBookmark) R.string.archive_rename_bookmark_title else R.string.archive_edit_note_title),
        ) {
            BookdockDialogTextField(
                value = textValue,
                onValueChange = { textValue = it },
                placeholder = stringResource(if (isBookmark) R.string.annotation_bookmark else R.string.archive_edit_note_title),
                autoFocus = true,
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_save),
                emphasized = true,
                onClick = {
                    val updated = if (isBookmark) mark.copy(text = textValue.trim()) else mark.copy(note = textValue.trim())
                    editingMark = null
                    onSaveEditedMark(updated)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(text = stringResource(R.string.action_cancel), onClick = { editingMark = null })
        }
    }

    deletingReview?.let { review ->
        BookdockDialog(
            onDismissRequest = { deletingReview = null },
            title = stringResource(R.string.archive_delete_review_confirm),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = {
                    deletingReview = null
                    onDeleteReview(review)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(text = stringResource(R.string.action_cancel), onClick = { deletingReview = null })
        }
    }
}
