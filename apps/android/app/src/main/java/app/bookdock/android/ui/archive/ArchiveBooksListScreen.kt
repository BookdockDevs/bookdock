package app.bookdock.android.ui.archive

import app.bookdock.android.ui.components.BookdockSkeleton
import app.bookdock.android.ui.components.SkeletonLayout
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.height
import app.bookdock.android.ui.library.LibrarySearchField
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveBookQuery
import app.bookdock.android.model.ArchiveBookSort
import app.bookdock.android.model.ArchiveBookStat
import app.bookdock.android.model.ArchiveRecordKind
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ReaderReadStatus
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.library.BookDetailSheetHeader
import app.bookdock.android.ui.theme.BookdockTheme

private data class SortDimensionOption(
    @param:StringRes val labelRes: Int,
    val ascSort: ArchiveBookSort,
    val descSort: ArchiveBookSort,
    val defaultAscending: Boolean,
)

private val sortDimensionOptions = listOf(
    SortDimensionOption(R.string.archive_sort_recent, ArchiveBookSort.EARLIEST, ArchiveBookSort.RECENT, defaultAscending = false),
    SortDimensionOption(R.string.archive_sort_notes, ArchiveBookSort.FEWEST, ArchiveBookSort.MOST, defaultAscending = false),
    SortDimensionOption(R.string.archive_sort_duration, ArchiveBookSort.DURATION_ASC, ArchiveBookSort.DURATION, defaultAscending = false),
    SortDimensionOption(R.string.archive_sort_title, ArchiveBookSort.TITLE_ASC, ArchiveBookSort.TITLE_DESC, defaultAscending = true),
)

@StringRes
internal fun readStatusFilterLabelRes(status: ReaderReadStatus): Int = when (status) {
    ReaderReadStatus.WISHLIST -> R.string.read_status_wishlist
    ReaderReadStatus.IDLE -> R.string.read_status_idle
    ReaderReadStatus.READING -> R.string.read_status_reading
    ReaderReadStatus.FINISHED -> R.string.read_status_finished
    ReaderReadStatus.ABANDONED -> R.string.read_status_abandoned
}

@StringRes
private fun kindFilterLabelRes(kind: ArchiveRecordKind): Int = when (kind) {
    ArchiveRecordKind.HIGHLIGHT -> R.string.archive_kind_highlight
    ArchiveRecordKind.IDEA -> R.string.archive_kind_idea
    ArchiveRecordKind.BOOKMARK -> R.string.archive_kind_bookmark
    ArchiveRecordKind.REVIEW -> R.string.archive_kind_review
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ArchiveBooksListScreen(
    state: AppUiState,
    resolveBook: (ArchiveBookStat) -> LibraryBookItem?,
    cover: ArchiveCover,
    onQueryChange: (ArchiveBookQuery) -> Unit,
    onRefreshQuery: () -> Unit,
    onOpenBookArchive: (LibraryBookItem) -> Unit,
    onOpenArchiveStat: (ArchiveBookStat) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val isEnglish = LocalConfiguration.current.locales.get(0)?.language == "en"
    val accent = ArchiveTheme.actionBlue(colors.isDark)
    val query = state.archiveBookQuery
    var showFilterSheet by remember { mutableStateOf(false) }

    var focused by remember { mutableStateOf(false) }
    val searching = focused || query.search.isNotEmpty()
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val height = with(density) { 44.dp.toPx() }
    var reveal by remember(height) { mutableFloatStateOf(if (searching) height else 0f) }
    val searchScroll = remember(searching, height) {
        object : NestedScrollConnection {
            private fun move(delta: Float): Offset {
                if (searching) return Offset.Zero
                val previous = reveal
                reveal = (previous + delta).coerceIn(0f, height)
                return Offset(0f, reveal - previous)
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (available.y < 0f) move(available.y) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (available.y > 0f && source == NestedScrollSource.UserInput) move(available.y) else Offset.Zero

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!searching) reveal = if (reveal >= height * .45f) height else 0f
                return Velocity.Zero
            }
        }
    }
    var pulling by remember { mutableStateOf(false) }
    LaunchedEffect(state.archiveListLoading) { if (!state.archiveListLoading) pulling = false }
    fun closeSearch() {
        focusManager.clearFocus()
        reveal = 0f
        if (query.search.isNotEmpty()) onQueryChange(query.copy(search = ""))
    }
    androidx.activity.compose.BackHandler(enabled = searching) { closeSearch() }

    val searchLabel = stringResource(R.string.archive_books_search)
    Column(
        modifier = Modifier
            .semantics { customActions = listOf(CustomAccessibilityAction(searchLabel) { reveal = height; true }) }
            .fillMaxSize()
            .background(colors.canvas)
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
                text = stringResource(R.string.archive_books_all_title),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 88.dp),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(38.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { showFilterSheet = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.FilterList,
                    contentDescription = stringResource(R.string.archive_filter_sort),
                    tint = if (query.hasActiveFilters) accent else colors.ink,
                    modifier = Modifier.size(22.dp),
                )
                if (query.hasActiveFilters) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 5.dp, end = 5.dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accent),
                    )
                }
            }
        }

        if (reveal > 0f || searching) {
            Box(Modifier.fillMaxWidth().height(with(density) { (if (searching) height else reveal).toDp() })
                .clipToBounds().alpha(if (searching) 1f else reveal / height)) {
                LibrarySearchField(
                    query = query.search, placeholder = stringResource(R.string.archive_books_search),
                    searchActive = searching, onChange = { onQueryChange(query.copy(search = it)) },
                    onFocus = { focused = it }, onSubmit = {}, onDismiss = { closeSearch() },
                )
            }
        }

        val listError = state.archiveListError
        PullToRefreshBox(
            isRefreshing = pulling && state.archiveListLoading,
            onRefresh = { pulling = true; onRefreshQuery() },
            modifier = Modifier.weight(1f),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().nestedScroll(searchScroll),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            ) {
                if (!listError.isNullOrBlank() && state.archiveListBooks.isEmpty()) {
                    item(key = "archive-list-error") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = listError,
                                fontSize = 12.5.sp,
                                color = colors.destructive,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = stringResource(R.string.action_retry),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                                modifier = Modifier.clickable(role = Role.Button, onClick = onRefreshQuery).padding(6.dp),
                            )
                        }
                    }
                } else if (state.archiveListBooks.isEmpty() && state.archiveListLoading) {
                    item(key = "archive-list-loading") { BookdockSkeleton(SkeletonLayout.BOOKS) }
                } else if (state.archiveListBooks.isEmpty()) {
                    item(key = "archive-list-empty") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    if (query.hasActiveFilters || query.trimmedSearch.isNotEmpty()) R.string.archive_books_empty_search else R.string.archive_empty_home,
                                ),
                                fontSize = 14.sp,
                                color = colors.inkSecondary,
                            )
                            if ((query.hasActiveFilters || query.trimmedSearch.isNotEmpty()) && !state.archiveListLoading) {
                                Text(
                                    text = stringResource(R.string.archive_clear_filters),
                                    fontSize = 13.5.sp,
                                    color = colors.ink,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) {
                                            onQueryChange(ArchiveBookQuery(sort = query.sort))
                                        }
                                        .padding(8.dp),
                                )
                            }
                        }
                    }
                } else {
                    itemsIndexed(state.archiveListBooks, key = { _, entry -> "${entry.isDevice}:${entry.bookId}" }) { idx, entry ->
                        val match = resolveBook(entry)
                        ArchiveBookPreviewRow(
                            stat = entry,
                            book = match,
                            cover = cover,
                            english = isEnglish,
                            onClick = {
                                if (match != null) onOpenBookArchive(match) else onOpenArchiveStat(entry)
                            },
                        )
                        if (idx < state.archiveListBooks.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline, modifier = Modifier.padding(start = 62.dp))
                        }
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        BookdockSheet(onDismissRequest = { showFilterSheet = false }) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                BookDetailSheetHeader(
                    title = stringResource(R.string.archive_filter_title),
                    trailingText = stringResource(R.string.action_done),
                    onTrailingClick = { showFilterSheet = false },
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 560.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (query.hasActiveFilters) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = stringResource(R.string.archive_clear_filters),
                                fontSize = 13.sp,
                                color = colors.ink,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) {
                                        onQueryChange(query.copy(kinds = emptySet(), statuses = emptySet(), tag = null))
                                    }
                                    .padding(6.dp),
                            )
                        }
                    }

                    // Sort dimension 2x2 grid
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.archive_filter_sort), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary)
                        sortDimensionOptions.chunked(2).forEach { rowDims ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                rowDims.forEach { dim ->
                                    val isAscActive = query.sort == dim.ascSort
                                    val isDescActive = query.sort == dim.descSort
                                    val active = isAscActive || isDescActive
                                    FilterChipBox(
                                        label = stringResource(dim.labelRes) + if (active) (if (isAscActive) " ↑" else " ↓") else "",
                                        active = active,
                                        onClick = {
                                            val nextSort = if (!active) {
                                                if (dim.defaultAscending) dim.ascSort else dim.descSort
                                            } else {
                                                if (isAscActive) dim.descSort else dim.ascSort
                                            }
                                            onQueryChange(query.copy(sort = nextSort))
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }

                    // Record types (multi-select, selecting all 4 resets to empty like iOS)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.archive_filter_record_type), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChipBox(
                                label = stringResource(R.string.notes_filter_all),
                                active = query.kinds.isEmpty(),
                                onClick = { onQueryChange(query.copy(kinds = emptySet())) },
                                minWidth = 58.dp,
                            )
                            ArchiveRecordKind.entries.forEach { kind ->
                                val isActive = kind in query.kinds
                                FilterChipBox(
                                    label = stringResource(kindFilterLabelRes(kind)),
                                    active = isActive,
                                    onClick = {
                                        val next = if (isActive) query.kinds - kind else query.kinds + kind
                                        val normalized = if (next.size == ArchiveRecordKind.entries.size) emptySet() else next
                                        onQueryChange(query.copy(kinds = normalized))
                                    },
                                    minWidth = 58.dp,
                                )
                            }
                        }
                    }

                    // Read status (single-select toggle like iOS popover)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.archive_filter_read_status), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChipBox(
                                label = stringResource(R.string.notes_filter_all),
                                active = query.statuses.isEmpty(),
                                onClick = { onQueryChange(query.copy(statuses = emptySet())) },
                                minWidth = 58.dp,
                            )
                            ReaderReadStatus.entries.forEach { status ->
                                val isActive = query.statuses == setOf(status)
                                FilterChipBox(
                                    label = stringResource(readStatusFilterLabelRes(status)),
                                    active = isActive,
                                    onClick = {
                                        onQueryChange(query.copy(statuses = if (isActive) emptySet() else setOf(status)))
                                    },
                                    minWidth = 58.dp,
                                )
                            }
                        }
                    }

                    query.tag?.takeIf { it.isNotBlank() }?.let { tag ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.archive_tag_filter, tag), Modifier.weight(1f), color = colors.ink)
                            Text(stringResource(R.string.action_clear), Modifier.clickable { onQueryChange(query.copy(tag = null)) }, color = colors.ink)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterChipBox(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val colors = BookdockTheme.colors
    Box(
        modifier = modifier
            .widthIn(min = minWidth)
            .heightIn(min = 32.dp)
            .clip(BookdockShapeTokens.control)
            .background(if (active) colors.ink else colors.ink.copy(alpha = 0.05f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) colors.canvas else colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
