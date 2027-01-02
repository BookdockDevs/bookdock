package app.bookdock.android.ui.reader

import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveReviewItem
import app.bookdock.android.model.BookNoteSort
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.model.ReaderHighlightColor
import app.bookdock.android.model.ReaderHighlightStyle
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockContextMenuController
import app.bookdock.android.ui.components.BookdockContextMenuOverlay
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDragHandle
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.interactions.StarRatingView
import app.bookdock.android.ui.theme.BookdockTheme
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ReaderNotesSheet(
    imageStore: IdeaImages,
    onShareMark: (ReaderMark) -> Unit,
    bookTitle: String,
    marks: List<ReaderMark>,
    marksConfirmed: Boolean,
    loadFailed: Boolean,
    onRetryLoad: () -> Unit,
    isServerBook: Boolean,
    mutationBusy: Boolean,
    mutationError: String?,
    revisionId: String,
    chapters: List<ReaderChapter>,
    initialSort: BookNoteSort,
    onSortChange: (BookNoteSort) -> Unit,
    onJump: (String) -> Unit,
    onJumpUnavailable: () -> Unit,
    onOpenIdeaDetail: ((ReaderMark) -> Unit)? = null,
    onEditMark: (ReaderMark) -> Unit,
    onDeleteMark: (ReaderMark) -> Unit,
    onBatchDelete: (List<ReaderMark>, () -> Unit) -> Unit,
    formatExport: suspend (JSONObject, NotesExportFormat, String) -> String,
    onCopied: () -> Unit,
    embedded: Boolean = false,
    selectionRequested: Boolean = false,
    onSelectionStarted: () -> Unit = {},
    reviews: List<ArchiveReviewItem> = emptyList(),
    onOpenReview: ((ArchiveReviewItem) -> Unit)? = null,
    onDeleteReview: ((ArchiveReviewItem) -> Unit)? = null,
    canMutate: Boolean = true,
    emptyTitle: String? = null,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val language = LocalConfiguration.current.locales[0].toLanguageTag()
    val scope = rememberCoroutineScope()
    val ungroupedTitle = stringResource(R.string.notes_ungrouped)
    val exportFailedText = stringResource(R.string.notes_export_failed)
    var exportError by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var filterType by remember { mutableStateOf<ReaderMarkType?>(null) }
    var filterReviewOnly by remember { mutableStateOf(false) }
    var filterColors by remember { mutableStateOf<Set<ReaderHighlightColor>>(emptySet()) }
    var filterStyles by remember { mutableStateOf<Set<ReaderHighlightStyle>>(emptySet()) }
    var sort by remember(initialSort) { mutableStateOf(initialSort) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showPaletteMenu by remember { mutableStateOf(false) }
    var showFilterMenu by remember { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(selectionRequested) {
        if (selectionRequested) {
            selecting = true
            onSelectionStarted()
        }
    }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var actionMenuMark by remember { mutableStateOf<ReaderMark?>(null) }

    LaunchedEffect(marks) {
        selectedIds = marks.filter { it.id in selectedIds || it.clientId in selectedIds }.map { it.id }.toSet()
    }

    fun export(format: NotesExportFormat, selected: List<ReaderMark>) {
        if (exporting || selected.isEmpty()) return
        showExportMenu = false
        exporting = true
        exportError = null
        scope.launch {
            try {
                val payload = withContext(Dispatchers.IO) {
                    notesExportPayload(bookTitle, selected, System.currentTimeMillis())
                }
                shareNotesFile(context, formatExport(payload, format, language), format)
            } catch (_: TimeoutCancellationException) {
                exportError = exportFailedText
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                exportError = exportFailedText
            } finally {
                exporting = false
            }
        }
    }

    val filteredMarks = remember(marks, filterType, filterColors, filterStyles) {
        marks.filter { mark ->
            if (filterType != null && mark.type != filterType) return@filter false
            if (filterType == ReaderMarkType.HIGHLIGHT) {
                val c = ReaderHighlightColor.fromRaw(mark.color)
                val s = ReaderHighlightStyle.fromRaw(mark.style)
                if (filterColors.isNotEmpty() && c !in filterColors) return@filter false
                if (filterStyles.isNotEmpty() && s !in filterStyles) return@filter false
            }
            true
        }
    }

    val isFiltered = filterType != null || filterColors.isNotEmpty() || filterStyles.isNotEmpty() || filterReviewOnly
    val visibleMarks = if (filterReviewOnly) emptyList() else filteredMarks
    val chapterGroups = remember(visibleMarks, chapters, sort, ungroupedTitle) {
        if (!sort.isChapter) emptyList()
        else groupMarksByChapter(visibleMarks, chapters, sort == BookNoteSort.CHAPTER_DESCENDING, ungroupedTitle)
    }
    val sortedTimeMarks = remember(visibleMarks, sort) {
        if (sort.isChapter) emptyList()
        else visibleMarks.sortedWith { a, b ->
            val ta = a.createdAt ?: 0L
            val tb = b.createdAt ?: 0L
            val cmp = if (sort == BookNoteSort.EARLIEST) ta.compareTo(tb) else tb.compareTo(ta)
            if (cmp != 0) cmp else a.id.compareTo(b.id)
        }
    }
    val reviewsForDisplay = remember(reviews, filterReviewOnly, filterType, filterColors, filterStyles, sort) {
        val show = if (filterReviewOnly) true else (filterType == null && filterColors.isEmpty() && filterStyles.isEmpty())
        if (!show) emptyList()
        else reviews.sortedWith { a, b ->
            val cmp = if (sort == BookNoteSort.EARLIEST) a.createdAt.compareTo(b.createdAt) else b.createdAt.compareTo(a.createdAt)
            if (cmp != 0) cmp else a.id.compareTo(b.id)
        }
    }

    val allLabel = stringResource(R.string.notes_filter_all)
    val highlightsLabel = stringResource(R.string.annotation_highlight)
    val notesLabel = stringResource(R.string.annotation_note)
    val bookmarksLabel = stringResource(R.string.annotation_bookmark)
    val reviewsLabel = stringResource(R.string.archive_kind_review)

    val colorLabels = ReaderHighlightColor.entries.associateWith { stringResource(it.labelRes()) }
    val styleLabels = ReaderHighlightStyle.entries.associateWith { stringResource(it.labelRes()) }
    val filterSummary = buildList {
        when (filterType) {
            ReaderMarkType.HIGHLIGHT -> add(highlightsLabel)
            ReaderMarkType.NOTE -> add(notesLabel)
            ReaderMarkType.BOOKMARK -> add(bookmarksLabel)
            null -> Unit
        }
        if (filterReviewOnly) add(reviewsLabel)
        if (filterType == ReaderMarkType.HIGHLIGHT) {
            if (filterColors.isNotEmpty()) {
                add(ReaderHighlightColor.entries.filter { it in filterColors }.joinToString("/") { colorLabels.getValue(it) })
            }
            if (filterStyles.isNotEmpty()) {
                add(ReaderHighlightStyle.entries.filter { it in filterStyles }.joinToString("/") { styleLabels.getValue(it) })
            }
        }
    }.takeIf { it.isNotEmpty() }?.joinToString(" · ")

    val notesMenuHazeState = rememberHazeState()
    val notesContextMenu = remember { BookdockContextMenuController() }
    var sheetOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    val haptic = LocalHapticFeedback.current

    fun openNoteContextMenu(mark: ReaderMark, boundsInRoot: Rect, showTimeMeta: Boolean) {
        if (selecting) return
        val localBounds = Rect(
            offset = boundsInRoot.topLeft - sheetOriginInRoot,
            size = boundsInRoot.size,
        )
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        notesContextMenu.show(
            BookdockContextMenuRequest(
                anchorKey = mark.id,
                anchorBounds = localBounds,
                previewScale = 1.03f,
                previewShadowShape = BookdockShapeTokens.card,
                preview = {
                    NoteCardRow(
                        imageStore = imageStore,
                        onShareMark = onShareMark,
                        mark = mark,
                        showTimeMeta = showTimeMeta,
                        selecting = false,
                        isSelected = false,
                        menuExpanded = false,
                        canJump = mark.navigation(revisionId) != null,
                                    canMutate = canMutate,
                        onClick = {},
                        onLongClick = {},
                        onDismissMenu = {},
                        onJump = {},
                        onCopy = {},
                        onEdit = {},
                        onStartMultiSelect = {},
                        onDelete = {},
                    )
                },
                menuContent = { _, runAfterDismiss ->
                    if (mark.navigation(revisionId) != null) {
                        BookdockMenuItem(
                            text = stringResource(R.string.notes_jump_to_text),
                            leadingIcon = {
                                Icon(
                                    Icons.AutoMirrored.Outlined.MenuBook,
                                    contentDescription = null,
                                    tint = colors.ink,
                                    modifier = Modifier.size(17.dp),
                                )
                            },
                            onClick = {
                                runAfterDismiss {
                                    mark.navigation(revisionId)?.let { cfi ->
                                        onDismiss()
                                        onJump(cfi)
                                    } ?: onJumpUnavailable()
                                }
                            },
                        )
                    }
                    val payload = copyPayload(mark)
                    if (payload != null) {
                        BookdockMenuItem(
                            text = stringResource(R.string.action_copy),
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.ContentCopy,
                                    contentDescription = null,
                                    tint = colors.ink,
                                    modifier = Modifier.size(17.dp),
                                )
                            },
                            onClick = {
                                runAfterDismiss {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Bookdock", payload))
                                    onCopied()
                                }
                            },
                        )
                    }
                    if (mark.type != ReaderMarkType.BOOKMARK && payload != null) {
                        BookdockMenuItem(
                            text = stringResource(R.string.action_share),
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.IosShare,
                                    contentDescription = null,
                                    tint = colors.ink,
                                    modifier = Modifier.size(17.dp),
                                )
                            },
                            onClick = {
                                runAfterDismiss {
                                    onShareMark(mark)
                                }
                            },
                        )
                    }
                    if (canMutate && mark.type != ReaderMarkType.HIGHLIGHT) {
                        BookdockMenuItem(
                            text = stringResource(
                                if (mark.type == ReaderMarkType.BOOKMARK) R.string.action_rename
                                else R.string.notes_edit_note,
                            ),
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.Edit,
                                    contentDescription = null,
                                    tint = colors.ink,
                                    modifier = Modifier.size(17.dp),
                                )
                            },
                            onClick = {
                                runAfterDismiss {
                                    onEditMark(mark)
                                }
                            },
                        )
                    }
                    if (canMutate) {
                    BookdockMenuItem(
                        text = stringResource(R.string.notes_multi_select),
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(17.dp),
                            )
                        },
                        onClick = {
                            runAfterDismiss {
                                selecting = true
                                selectedIds = setOf(mark.id)
                            }
                        },
                    )
                    BookdockMenuDivider()
                    BookdockMenuItem(
                        text = stringResource(R.string.action_delete),
                        destructive = true,
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = null,
                                tint = colors.destructive,
                                modifier = Modifier.size(17.dp),
                            )
                        },
                        onClick = {
                            runAfterDismiss {
                                onDeleteMark(mark)
                            }
                        },
                    )
                    }
                },
            ),
        )
    }

    val embeddedFilterBar: @Composable () -> Unit = {
        val filterDesc = stringResource(R.string.notes_filter_and_sort)
        val clearFilter = {
            filterType = null
            filterReviewOnly = false
            filterColors = emptySet()
            filterStyles = emptySet()
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box {
                val filtered = isFiltered
                Row(
                    modifier = Modifier
                        .height(30.dp)
                        .clip(CircleShape)
                        .then(if (filtered) Modifier.background(colors.ink.copy(alpha = 0.10f)) else Modifier)
                        .clickable(role = Role.Button) { showFilterMenu = true }
                        .padding(horizontal = if (filtered) 10.dp else 4.dp)
                        .semantics { contentDescription = filterDesc },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Outlined.FilterList, null, Modifier.size(13.dp),
                        tint = if (filtered) colors.ink else colors.inkSecondary)
                    Text(filterSummary?.substringBefore(" · ") ?: allLabel, fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (filtered) colors.ink else colors.inkSecondary, maxLines = 1)
                    Icon(Icons.Outlined.ExpandMore, null, Modifier.size(15.dp), tint = colors.inkTertiary)
                }
                BookdockPopupMenu(expanded = showFilterMenu, onDismissRequest = { showFilterMenu = false }) {
                    fun countOf(type: ReaderMarkType): Int = marks.count { it.type == type }
                    val total = marks.size + reviews.size
                    BookdockMenuItem(
                        text = if (total > 0) "$allLabel ($total)" else allLabel,
                        selected = filterType == null && !filterReviewOnly,
                        onClick = { clearFilter(); showFilterMenu = false },
                    )
                    BookdockMenuDivider()
                    BookdockMenuItem(
                        text = "$highlightsLabel (${countOf(ReaderMarkType.HIGHLIGHT)})",
                        selected = filterType == ReaderMarkType.HIGHLIGHT,
                        onClick = { filterReviewOnly = false; filterType = ReaderMarkType.HIGHLIGHT; showFilterMenu = false },
                    )
                    BookdockMenuItem(
                        text = "$notesLabel (${countOf(ReaderMarkType.NOTE)})",
                        selected = filterType == ReaderMarkType.NOTE,
                        onClick = { filterReviewOnly = false; filterType = ReaderMarkType.NOTE; filterColors = emptySet(); filterStyles = emptySet(); showFilterMenu = false },
                    )
                    BookdockMenuItem(
                        text = "$bookmarksLabel (${countOf(ReaderMarkType.BOOKMARK)})",
                        selected = filterType == ReaderMarkType.BOOKMARK,
                        onClick = { filterReviewOnly = false; filterType = ReaderMarkType.BOOKMARK; filterColors = emptySet(); filterStyles = emptySet(); showFilterMenu = false },
                    )
                    if (reviews.isNotEmpty()) {
                        BookdockMenuItem(
                            text = "$reviewsLabel (${reviews.size})",
                            selected = filterReviewOnly,
                            onClick = { filterReviewOnly = true; filterType = null; filterColors = emptySet(); filterStyles = emptySet(); showFilterMenu = false },
                        )
                    }
                    if (isFiltered) {
                        BookdockMenuDivider()
                        BookdockMenuItem(
                            text = stringResource(R.string.notes_clear_filter),
                            destructive = true,
                            onClick = { clearFilter(); showFilterMenu = false },
                        )
                    }
                }
            }
            if (filterType == ReaderMarkType.HIGHLIGHT) {
                Box {
                    val hasSubFilter = filterColors.isNotEmpty() || filterStyles.isNotEmpty()
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(if (hasSubFilter) colors.ink.copy(alpha = 0.10f) else colors.ink.copy(alpha = 0.08f))
                            .clickable(role = Role.Button) { showPaletteMenu = true }
                            .semantics { contentDescription = filterDesc },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Palette, null, Modifier.size(15.dp),
                            tint = if (hasSubFilter) colors.ink else colors.inkSecondary)
                    }
                    BookdockPopupMenu(expanded = showPaletteMenu, onDismissRequest = { showPaletteMenu = false }) {
                        for (c in ReaderHighlightColor.entries) {
                            val checked = c in filterColors
                            BookdockMenuItem(
                                text = stringResource(c.labelRes()),
                                leadingIcon = { Box(Modifier.size(12.dp).background(c.color, CircleShape)) },
                                selected = checked,
                                onClick = { filterColors = if (checked) filterColors - c else filterColors + c },
                            )
                        }
                        BookdockMenuDivider()
                        for (st in ReaderHighlightStyle.entries) {
                            val checked = st in filterStyles
                            BookdockMenuItem(
                                text = stringResource(st.labelRes()),
                                selected = checked,
                                onClick = { filterStyles = if (checked) filterStyles - st else filterStyles + st },
                            )
                        }
                        if (filterColors.isNotEmpty() || filterStyles.isNotEmpty()) {
                            BookdockMenuDivider()
                            BookdockMenuItem(
                                text = stringResource(R.string.notes_clear_filter),
                                destructive = true,
                                onClick = { filterColors = emptySet(); filterStyles = emptySet(); showPaletteMenu = false },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Box {
                Row(
                    modifier = Modifier
                        .height(30.dp)
                        .clip(CircleShape)
                        .clickable { showSortMenu = true }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Outlined.SwapVert, null, Modifier.size(15.dp), tint = colors.inkSecondary)
                    Text(stringResource(sort.labelRes()), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary, maxLines = 1)
                }
                BookdockPopupMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                    for (option in BookNoteSort.entries) {
                        BookdockMenuItem(
                            text = stringResource(option.labelRes()),
                            selected = sort == option,
                            onClick = { sort = option; onSortChange(option); showSortMenu = false },
                        )
                    }
                }
            }
        }
    }

    val embeddedTimeRows = remember(sortedTimeMarks, reviewsForDisplay, sort) {
        (sortedTimeMarks.map { NotesTimeRow.MarkRow(it) } + reviewsForDisplay.map { NotesTimeRow.ReviewRow(it) })
            .sortedWith { a, b ->
                if (a.createdAt != b.createdAt) {
                    if (sort == BookNoteSort.EARLIEST) a.createdAt.compareTo(b.createdAt)
                    else b.createdAt.compareTo(a.createdAt)
                } else a.key.compareTo(b.key)
            }
    }

    val renderNoteCard: @Composable (ReaderMark) -> Unit = { mark ->
        val cfi = mark.navigation(revisionId)
        val showTimeMeta = !sort.isChapter
        NoteCardRow(
            imageStore = imageStore,
            onShareMark = onShareMark,
            mark = mark,
            showTimeMeta = showTimeMeta,
            selecting = selecting,
            isSelected = mark.id in selectedIds,
            menuExpanded = actionMenuMark?.id == mark.id,
            canJump = cfi != null,
            canMutate = canMutate,
            bodyLineLimit = if (embedded) null else 5,
            onClick = {
                if (selecting) {
                    selectedIds = if (mark.id in selectedIds) selectedIds - mark.id else selectedIds + mark.id
                } else if (mark.type == ReaderMarkType.NOTE && onOpenIdeaDetail != null) {
                    onOpenIdeaDetail(mark)
                } else {
                    if (cfi != null) {
                        onDismiss()
                        onJump(cfi)
                    } else {
                        onJumpUnavailable()
                    }
                }
            },
            onOpenIdeaDetail = if (!selecting && mark.type == ReaderMarkType.NOTE && onOpenIdeaDetail != null) {
                { onOpenIdeaDetail(mark) }
            } else null,
            isLifted = notesContextMenu.activeRequest?.anchorKey == mark.id,
            onLongClickBounds = { bounds ->
                openNoteContextMenu(mark, bounds, showTimeMeta = showTimeMeta)
            },
            onLongClick = {
                if (!selecting) actionMenuMark = mark
            },
            onDismissMenu = { actionMenuMark = null },
            onJump = {
                actionMenuMark = null
                if (cfi != null) {
                    onDismiss()
                    onJump(cfi)
                } else {
                    onJumpUnavailable()
                }
            },
            onCopy = {
                actionMenuMark = null
                val payload = copyPayload(mark)
                if (payload != null) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Bookdock", payload))
                    onCopied()
                }
            },
            onEdit = {
                actionMenuMark = null
                onEditMark(mark)
            },
            onStartMultiSelect = {
                actionMenuMark = null
                selecting = true
                selectedIds = setOf(mark.id)
            },
            onDelete = {
                actionMenuMark = null
                onDeleteMark(mark)
            },
        )
    }

    val sheetBody: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .then(if (embedded) Modifier.fillMaxSize() else Modifier.fillMaxWidth().fillMaxHeight(0.94f))
                .onGloballyPositioned { sheetOriginInRoot = it.positionInRoot() },
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (notesContextMenu.activeRequest != null) Modifier.clearAndSetSemantics {} else Modifier)
                .hazeSource(notesMenuHazeState),
        ) {
            if (!embedded) BookdockDragHandle()
            // Top bar (modal sheet only; the archive tab embeds its filter bar inside the scrolling list)
            if (!embedded) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (selecting) {
                        val visibleIds = visibleMarks.map { it.id }
                        val allSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }
                        TextButton(
                            enabled = visibleIds.isNotEmpty(),
                            onClick = {
                                selectedIds = if (allSelected) selectedIds - visibleIds.toSet() else selectedIds + visibleIds
                            },
                        ) {
                            Text(
                                text = stringResource(if (allSelected) R.string.notes_deselect_all else R.string.notes_select_all),
                                fontSize = 14.5.sp,
                                color = colors.ink,
                            )
                        }
                        Text(
                            text = stringResource(R.string.notes_title),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                        )
                        TextButton(
                            onClick = {
                                selecting = false
                                selectedIds = emptySet()
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.action_done),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                            )
                        }
                    } else {
                        Box {
                            if (marks.isNotEmpty() || reviews.isNotEmpty()) {
                                val filterDesc = stringResource(R.string.notes_filter_and_sort)
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) { showFilterMenu = true }
                                        .semantics { contentDescription = filterDesc },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.FilterList,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(21.dp),
                                    )
                                }
                            } else {
                                Spacer(Modifier.size(36.dp))
                            }

                            BookdockPopupMenu(
                                expanded = showFilterMenu,
                                onDismissRequest = { showFilterMenu = false },
                            ) {
                                fun countOf(type: ReaderMarkType): Int = marks.count { it.type == type }
                                BookdockMenuItem(
                                    text = "$allLabel (${marks.size + reviews.size})",
                                    selected = filterType == null && !filterReviewOnly,
                                    onClick = { filterReviewOnly = false; filterType = null; filterColors = emptySet(); filterStyles = emptySet(); showFilterMenu = false },
                                )
                                BookdockMenuItem(
                                    text = "$highlightsLabel (${countOf(ReaderMarkType.HIGHLIGHT)})",
                                    selected = filterType == ReaderMarkType.HIGHLIGHT,
                                    onClick = { filterReviewOnly = false; filterType = ReaderMarkType.HIGHLIGHT; showFilterMenu = false },
                                )
                                BookdockMenuItem(
                                    text = "$notesLabel (${countOf(ReaderMarkType.NOTE)})",
                                    selected = filterType == ReaderMarkType.NOTE,
                                    onClick = { filterReviewOnly = false; filterType = ReaderMarkType.NOTE; filterColors = emptySet(); filterStyles = emptySet(); showFilterMenu = false },
                                )
                                BookdockMenuItem(
                                    text = "$bookmarksLabel (${countOf(ReaderMarkType.BOOKMARK)})",
                                    selected = filterType == ReaderMarkType.BOOKMARK,
                                    onClick = { filterReviewOnly = false; filterType = ReaderMarkType.BOOKMARK; filterColors = emptySet(); filterStyles = emptySet(); showFilterMenu = false },
                                )

                                if (reviews.isNotEmpty()) {
                                    BookdockMenuItem(
                                        text = "$reviewsLabel (${reviews.size})",
                                        selected = filterReviewOnly,
                                        onClick = { filterReviewOnly = true; filterType = null; filterColors = emptySet(); filterStyles = emptySet(); showFilterMenu = false },
                                    )
                                }

                                if (filterType == ReaderMarkType.HIGHLIGHT) {
                                    BookdockMenuDivider()
                                    for (c in ReaderHighlightColor.entries) {
                                        val checked = c in filterColors
                                        BookdockMenuItem(
                                            text = stringResource(c.labelRes()),
                                            leadingIcon = {
                                                Box(Modifier.size(12.dp).background(c.color, CircleShape))
                                            },
                                            selected = checked,
                                            onClick = {
                                                filterColors = if (checked) filterColors - c else filterColors + c
                                            },
                                        )
                                    }
                                    BookdockMenuDivider()
                                    for (s in ReaderHighlightStyle.entries) {
                                        val checked = s in filterStyles
                                        BookdockMenuItem(
                                            text = stringResource(s.labelRes()),
                                            selected = checked,
                                            onClick = {
                                                filterStyles = if (checked) filterStyles - s else filterStyles + s
                                            },
                                        )
                                    }
                                }

                                BookdockMenuDivider()
                                for (option in BookNoteSort.entries) {
                                    BookdockMenuItem(
                                        text = stringResource(option.labelRes()),
                                        selected = sort == option,
                                        onClick = {
                                            sort = option
                                            onSortChange(option)
                                            showFilterMenu = false
                                        },
                                    )
                                }

                                if (isFiltered) {
                                    BookdockMenuDivider()
                                    BookdockMenuItem(
                                        text = stringResource(R.string.notes_clear_filter),
                                        destructive = true,
                                        onClick = {
                                            filterType = null
                                            filterReviewOnly = false
                                            filterColors = emptySet()
                                            filterStyles = emptySet()
                                            showFilterMenu = false
                                        },
                                    )
                                }
                            }
                        }

                        Text(
                            text = stringResource(R.string.notes_title),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                        )

                        BookdockCloseButton(
                            contentDescription = stringResource(R.string.action_close),
                            onClick = onDismiss,
                        )
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
            }

            if (!embedded && filterSummary != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.ink.copy(alpha = 0.12f))
                            .clickable(role = Role.Button) {
                                filterType = null
                                filterReviewOnly = false
                                filterColors = emptySet()
                                filterStyles = emptySet()
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = filterSummary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }

            (mutationError ?: exportError)?.let {
                Text(it, color = colors.destructive, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }

            when {
                marks.isEmpty() && reviews.isEmpty() && !marksConfirmed -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (loadFailed) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.notes_load_failed), color = colors.inkSecondary)
                                TextButton(onClick = onRetryLoad) { Text(stringResource(R.string.action_retry)) }
                            }
                        } else {
                            androidx.compose.material3.CircularProgressIndicator(color = colors.ink)
                        }
                    }
                }
                marks.isEmpty() && reviews.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HighlighterGlyph(
                                color = colors.inkTertiary,
                                modifier = Modifier.size(32.dp),
                            )
                            Text(
                                text = emptyTitle ?: stringResource(R.string.notes_empty_title),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                            )
                            if (!embedded) Text(
                                text = stringResource(R.string.notes_empty_desc),
                                fontSize = 13.5.sp,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }
                visibleMarks.isEmpty() && reviewsForDisplay.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        if (embedded) {
                            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp)) { embeddedFilterBar() }
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(if (filterReviewOnly) R.string.reviews_empty_filtered else R.string.notes_empty_filtered),
                                fontSize = 14.5.sp,
                                color = colors.inkSecondary,
                            )
                            TextButton(
                                onClick = {
                                    filterType = null
                                    filterReviewOnly = false
                                    filterColors = emptySet()
                                    filterStyles = emptySet()
                                },
                            ) {
                                Text(stringResource(R.string.notes_clear_filter), color = colors.ink)
                            }
                        }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(
                            start = if (embedded) 20.dp else 16.dp,
                            end = if (embedded) 20.dp else 16.dp,
                            top = if (embedded) 0.dp else 12.dp,
                            bottom = if (embedded) 36.dp else 12.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(if (embedded) 12.dp else 10.dp),
                    ) {
                        if (embedded) {
                            item(key = "filter-bar") {
                                Box(Modifier.fillMaxWidth().padding(bottom = 2.dp)) { embeddedFilterBar() }
                            }
                        }
                        if (sort.isChapter) {
                            val reviewCard: @Composable (ArchiveReviewItem) -> Unit = { review ->
                                ReviewNoteRow(
                                    review = review,
                                    onClick = if (!selecting && onOpenReview != null) {
                                        { onOpenReview(review) }
                                    } else null,
                                    onDelete = if (review.canDelete && onDeleteReview != null && !selecting) {
                                        { onDeleteReview.invoke(review) }
                                    } else null,
                                )
                            }
                            if (embedded && sort == BookNoteSort.CHAPTER && reviewsForDisplay.isNotEmpty()) {
                                items(reviewsForDisplay, key = { "review:" + it.id }) { review -> reviewCard(review) }
                            }
                            chapterGroups.forEach { group ->
                                val headerContent: @Composable () -> Unit = {
                                    ChapterHeaderRow(group.title, group.items.size, embedded)
                                }
                                if (embedded) {
                                    stickyHeader(key = "hdr:${group.id}") { headerContent() }
                                } else {
                                    item(key = "hdr:${group.id}") { headerContent() }
                                }
                                items(group.items, key = { it.id }) { mark -> renderNoteCard(mark) }
                            }
                            if (embedded && sort == BookNoteSort.CHAPTER_DESCENDING && reviewsForDisplay.isNotEmpty()) {
                                items(reviewsForDisplay, key = { "review:" + it.id }) { review -> reviewCard(review) }
                            }
                        } else if (embedded) {
                            items(embeddedTimeRows, key = { it.key }) { row ->
                                when (row) {
                                    is NotesTimeRow.MarkRow -> renderNoteCard(row.mark)
                                    is NotesTimeRow.ReviewRow -> ReviewNoteRow(
                                        review = row.review,
                                        onClick = if (!selecting && onOpenReview != null) {
                                            { onOpenReview(row.review) }
                                        } else null,
                                        onDelete = if (row.review.canDelete && onDeleteReview != null && !selecting) {
                                            { onDeleteReview.invoke(row.review) }
                                        } else null,
                                    )
                                }
                            }
                        } else {
                            items(sortedTimeMarks, key = { it.id }) { mark -> renderNoteCard(mark) }
                        }
                        if (!embedded && reviewsForDisplay.isNotEmpty()) {
                            if (!filterReviewOnly && filteredMarks.isNotEmpty() && !selecting) {
                                item(key = "review-section-header") {
                                    Text(
                                        text = reviewsLabel,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.inkSecondary,
                                        modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                                    )
                                }
                            }
                            items(reviewsForDisplay, key = { "review:" + it.id }) { review ->
                                ReviewNoteRow(
                                    review = review,
                                    onClick = if (!selecting && onOpenReview != null) {
                                        { onOpenReview(review) }
                                    } else null,
                                    onDelete = if (review.canDelete && onDeleteReview != null && !selecting) {
                                        { onDeleteReview.invoke(review) }
                                    } else null,
                                )
                            }
                        }
                    }
                }
            }

            if (selecting) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.notes_selected_count_fmt, selectedIds.size),
                        fontSize = 14.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Box {
                        TextButton(
                            enabled = selectedIds.isNotEmpty() && !exporting && !mutationBusy,
                            onClick = { showExportMenu = true },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.IosShare,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.notes_export))
                        }
                        BookdockPopupMenu(
                            expanded = showExportMenu,
                            onDismissRequest = { showExportMenu = false },
                        ) {
                            val selected = marks.filter { it.id in selectedIds }
                            for (format in NotesExportFormat.entries) {
                                BookdockMenuItem(
                                    text = format.label ?: stringResource(R.string.notes_export_plain_text),
                                    onClick = { export(format, selected) },
                                )
                            }
                        }
                    }
                    TextButton(
                        enabled = selectedIds.isNotEmpty() && !mutationBusy,
                        onClick = { confirmBatchDelete = true },
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = null,
                            tint = if (selectedIds.isNotEmpty()) colors.destructive else colors.inkTertiary,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_delete),
                            color = if (selectedIds.isNotEmpty()) colors.destructive else colors.inkTertiary,
                        )
                    }
                }
            }
        }

        val activeNotesMenu = notesContextMenu.activeRequest
        if (activeNotesMenu != null) {
            BookdockContextMenuOverlay(
                request = activeNotesMenu,
                hazeState = notesMenuHazeState,
                modifier = Modifier.fillMaxSize(),
                isDismissing = notesContextMenu.isDismissing,
                includeWindowInsets = false,
                onDismiss = notesContextMenu::dismiss,
                onRunAfterDismiss = notesContextMenu::dismissAndRun,
                onDismissFinished = notesContextMenu::finishDismiss,
            )
        }
        }
    }

    if (embedded) {
        sheetBody()
    } else {
        BookdockSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            showDragHandle = false,
        ) {
            sheetBody()
        }
    }

    if (confirmBatchDelete) {
        val targets = marks.filter { it.id in selectedIds || it.clientId in selectedIds }
        val hasServerIdeas = isServerBook && targets.any { it.type == ReaderMarkType.NOTE }
        BookdockDialog(
            onDismissRequest = { if (!mutationBusy) confirmBatchDelete = false },
            title = stringResource(R.string.notes_batch_delete_title_fmt, targets.size),
            message = mutationError ?: if (hasServerIdeas) stringResource(R.string.notes_batch_delete_ideas_message) else null,
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_delete),
                destructive = true,
                enabled = !mutationBusy && targets.isNotEmpty(),
                onClick = {
                    onBatchDelete(targets) {
                        confirmBatchDelete = false
                        selecting = false
                        selectedIds = emptySet()
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                enabled = !mutationBusy,
                onClick = { confirmBatchDelete = false },
            )
        }
    }
}

private sealed interface NotesTimeRow {
    val key: String
    val createdAt: Long

    data class MarkRow(val mark: ReaderMark) : NotesTimeRow {
        override val key: String = "mark:" + mark.id
        override val createdAt: Long = mark.createdAt ?: 0L
    }

    data class ReviewRow(val review: ArchiveReviewItem) : NotesTimeRow {
        override val key: String = "review:" + review.id
        override val createdAt: Long = review.createdAt
    }
}

@Composable
private fun ChapterHeaderRow(title: String, count: Int, embedded: Boolean) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (embedded) Modifier.background(colors.groupedCanvas) else Modifier)
            .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = count.toString(),
            fontSize = 12.sp,
            color = colors.inkSecondary,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NoteCardRow(
    imageStore: IdeaImages,
    onShareMark: (ReaderMark) -> Unit,
    mark: ReaderMark,
    showTimeMeta: Boolean,
    selecting: Boolean,
    isSelected: Boolean,
    menuExpanded: Boolean,
    canJump: Boolean,
    canMutate: Boolean = true,
    bodyLineLimit: Int? = 5,
    isLifted: Boolean = false,
    onLongClickBounds: ((Rect) -> Unit)? = null,
    onClick: () -> Unit,
    onOpenIdeaDetail: (() -> Unit)? = null,
    onLongClick: () -> Unit,
    onDismissMenu: () -> Unit,
    onJump: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onStartMultiSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val cardShape = ContinuousRoundedCornerShape(14.dp)
    val cardBg = if (selecting && isSelected) colors.ink.copy(alpha = 0.08f) else colors.surface
    var cardBounds by remember { mutableStateOf<Rect?>(null) }

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (isLifted) 0f else 1f)
                .then(if (isLifted) Modifier.clearAndSetSemantics {} else Modifier)
                .onGloballyPositioned { coords ->
                    cardBounds = Rect(
                        offset = coords.positionInRoot(),
                        size = Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                    )
                }
                .clip(cardShape)
                .background(cardBg)
                .then(if (selecting && isSelected) Modifier.border(1.dp, colors.ink.copy(alpha = 0.35f), cardShape) else Modifier)
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = when {
                        selecting -> null
                        mark.type == ReaderMarkType.NOTE && onOpenIdeaDetail != null -> stringResource(R.string.idea_title)
                        else -> stringResource(R.string.notes_jump_to_text)
                    },
                    onLongClickLabel = if (selecting) null else stringResource(R.string.notes_item_actions),
                    onClick = onClick,
                    onLongClick = if (selecting) {
                        null
                    } else {
                        {
                            val bounds = cardBounds
                            if (onLongClickBounds != null && bounds != null && bounds.width > 0f && bounds.height > 0f) {
                                onLongClickBounds(bounds)
                            } else {
                                onLongClick()
                            }
                        }
                    },
                )
                .semantics { if (selecting) selected = isSelected }
                .padding(horizontal = 14.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (selecting) {
                Icon(
                    imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (isSelected) colors.ink else colors.inkTertiary,
                    modifier = Modifier.size(22.dp),
                )
            } else {
                NoteTypeBadge(mark)
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (mark.type) {
                    ReaderMarkType.BOOKMARK -> {
                        val bm = mark.bookmarkText
                        val heading = bm.title ?: if (bm.excerpt == null) mark.chapter else null
                        if (!heading.isNullOrBlank()) {
                            ExpandableNoteText(heading, 2, colors.ink, 15.0, 22, FontWeight.Medium)
                        }
                        if (!bm.excerpt.isNullOrBlank()) {
                            if (!heading.isNullOrBlank()) {
                                ExcerptQuote(bm.excerpt)
                            } else {
                                ExpandableNoteText(bm.excerpt, 4, colors.ink, 15.0, 22)
                            }
                        }
                    }
                    ReaderMarkType.NOTE -> {
                        val noteBody = mark.note?.trim().orEmpty()
                        val quote = mark.text.trim()
                        val bodyContent: @Composable () -> Unit = {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (noteBody.isNotEmpty()) {
                                    ExpandableNoteText(noteBody, bodyLineLimit ?: Int.MAX_VALUE, colors.ink, 15.0, 22, FontWeight.Medium)
                                }
                                IdeaStrip(imageStore, mark.images, 52)
                            }
                        }
                        if (onOpenIdeaDetail != null && !selecting) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(
                                        role = Role.Button,
                                        onClickLabel = stringResource(R.string.idea_title),
                                        onClick = onOpenIdeaDetail,
                                    ),
                            ) {
                                bodyContent()
                            }
                            if (quote.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(
                                            role = Role.Button,
                                            onClickLabel = stringResource(R.string.notes_jump_to_text),
                                            onClick = onJump,
                                        ),
                                ) {
                                    ExcerptQuote(quote)
                                }
                            }
                        } else {
                            bodyContent()
                            if (quote.isNotEmpty()) ExcerptQuote(quote)
                        }
                    }
                    ReaderMarkType.HIGHLIGHT -> {
                        val quote = mark.text.trim().ifEmpty { mark.chapter.orEmpty() }
                        ExpandableNoteText(quote, bodyLineLimit ?: Int.MAX_VALUE, colors.ink, 15.0, 22)
                    }
                }

                if (showTimeMeta) {
                    val parts = buildList {
                        mark.createdAt?.takeIf { it > 0L }?.let { add(formatMarkDate(it)) }
                        mark.chapter?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
                    }
                    if (parts.isNotEmpty()) {
                        Text(
                            text = parts.joinToString(" · "),
                            fontSize = 11.sp,
                            color = colors.inkTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.align(Alignment.TopEnd)) {
            BookdockPopupMenu(
                expanded = menuExpanded,
                onDismissRequest = onDismissMenu,
            ) {
                if (canJump) {
                    BookdockMenuItem(
                        text = stringResource(R.string.notes_jump_to_text),
                        onClick = onJump,
                    )
                }
                if (mark.type != ReaderMarkType.BOOKMARK) {
                    BookdockMenuItem(text = stringResource(R.string.action_share), onClick = { onDismissMenu(); onShareMark(mark) })
                }
                if (copyPayload(mark) != null) {
                    BookdockMenuItem(
                        text = stringResource(R.string.action_copy),
                        onClick = onCopy,
                    )
                }
                if (canMutate && mark.type != ReaderMarkType.HIGHLIGHT) {
                    BookdockMenuItem(
                        text = stringResource(
                            if (mark.type == ReaderMarkType.BOOKMARK) R.string.action_rename
                            else R.string.notes_edit_note,
                        ),
                        onClick = onEdit,
                    )
                }
                if (canMutate) {
                    BookdockMenuItem(
                        text = stringResource(R.string.notes_multi_select),
                        onClick = onStartMultiSelect,
                    )
                    BookdockMenuDivider()
                    BookdockMenuItem(
                        text = stringResource(R.string.action_delete),
                        destructive = true,
                        onClick = onDelete,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewNoteRow(
    review: ArchiveReviewItem,
    onClick: (() -> Unit)? = null,
    onDelete: (() -> Unit)?,
) {
    val colors = BookdockTheme.colors
    val reviewLabel = stringResource(R.string.archive_kind_review)
    val heading = review.title?.trim().takeUnless { it.isNullOrEmpty() } ?: reviewLabel
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ContinuousRoundedCornerShape(14.dp))
            .background(colors.surface)
            .then(
                if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick)
                else Modifier,
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = heading,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.groupedCanvas)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = reviewLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                )
            }
            if (onDelete != null) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = colors.inkTertiary,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(role = Role.Button, onClick = onDelete),
                )
            }
        }
        review.rating?.let { rating ->
            StarRatingView(rating = rating, starSize = 14.dp)
        }
        if (review.body.isNotBlank()) {
            ExpandableNoteText(review.body.trim(), 6, colors.ink, 15.0, 21)
        }
        if (review.createdAt > 0L) {
            Text(
                text = formatMarkDate(review.createdAt),
                fontSize = 11.sp,
                color = colors.inkTertiary,
            )
        }
    }
}

@Composable
private fun NoteTypeBadge(mark: ReaderMark) {
    when (mark.type) {
        ReaderMarkType.NOTE -> {
            val tint = Color(0xFFFF9500)
            Box(
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(22.dp)
                    .background(tint.copy(alpha = 0.13f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Lightbulb,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
        ReaderMarkType.BOOKMARK -> {
            val tint = Color(0xFF007AFF)
            Box(
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(22.dp)
                    .background(tint.copy(alpha = 0.13f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Bookmark,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(10.5.dp),
                )
            }
        }
        ReaderMarkType.HIGHLIGHT -> {
            val tint = ReaderHighlightColor.fromRaw(mark.color).color
            Box(
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(22.dp)
                    .background(tint.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                when (ReaderHighlightStyle.fromRaw(mark.style)) {
                    ReaderHighlightStyle.HIGHLIGHT -> HighlighterGlyph(
                        color = tint,
                        modifier = Modifier.size(11.dp),
                    )
                    ReaderHighlightStyle.UNDERLINE -> Icon(
                        imageVector = Icons.Outlined.FormatUnderlined,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(12.dp),
                    )
                    ReaderHighlightStyle.SQUIGGLY -> SquigglyLineGlyph(
                        color = tint,
                        modifier = Modifier.size(width = 12.dp, height = 5.dp),
                        strokeWidthDp = 1.5f,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExcerptQuote(text: String) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight()
                .background(colors.ink.copy(alpha = 0.14f), RoundedCornerShape(1.dp)),
        )
        Box(Modifier.weight(1f)) {
            ExpandableNoteText(text, 3, colors.inkSecondary, 12.0, 18)
        }
    }
}

@Composable
private fun ExpandableNoteText(
    text: String,
    collapsedLines: Int,
    color: Color,
    fontSize: Double,
    lineHeight: Int,
    weight: FontWeight? = null,
) {
    Text(
        text = text,
        color = color,
        fontSize = fontSize.sp,
        fontWeight = weight,
        lineHeight = lineHeight.sp,
        maxLines = collapsedLines,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun BookNoteSort.labelRes(): Int = when (this) {
    BookNoteSort.CHAPTER -> R.string.notes_sort_chapter
    BookNoteSort.CHAPTER_DESCENDING -> R.string.notes_sort_chapter_desc
    BookNoteSort.RECENT -> R.string.notes_sort_recent
    BookNoteSort.EARLIEST -> R.string.notes_sort_earliest
}

internal fun copyPayload(mark: ReaderMark): String? {
    if (mark.type == ReaderMarkType.BOOKMARK) return mark.bookmarkText.copyText
    val note = mark.note?.trim().orEmpty()
    val text = mark.text.trim()
    return when {
        note.isNotEmpty() && text.isNotEmpty() -> "$note\n\n「$text」"
        note.isNotEmpty() -> note
        text.isNotEmpty() -> text
        else -> null
    }
}

private fun formatMarkDate(ms: Long): String {
    val date = Date(ms)
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { time = date }
    val locale = Locale.getDefault()
    val isZh = locale.language.startsWith("zh")
    val pattern = if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR)) {
        if (isZh) "M月d日 HH:mm" else "MMM d, HH:mm"
    } else {
        if (isZh) "yyyy年M月d日 HH:mm" else "yyyy/M/d HH:mm"
    }
    return SimpleDateFormat(pattern, locale).format(date)
}
