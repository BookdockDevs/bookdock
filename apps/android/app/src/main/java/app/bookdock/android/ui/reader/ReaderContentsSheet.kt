package app.bookdock.android.ui.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.model.ReaderSearchMatch
import app.bookdock.android.model.TocRow
import app.bookdock.android.model.TocTree
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockGlassSurface
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.library.BookCoverView
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class ReaderContentsTab {
    CONTENTS,
    SEARCH,
}

/**
 * Session-scoped TOC state preserved across sheet open/close for the same book,
 * and reset when opening a different book (mirrors iOS ReadingScreen TOC state).
 */
class TocSessionState {
    var initialized by mutableStateOf(false)
    var collapsedChapters by mutableStateOf<Set<Int>>(emptySet())
    var reversedOrder by mutableStateOf(false)
    var lastPositionedChapterIndex by mutableStateOf<Int?>(null)
    var hasSavedBrowsePosition by mutableStateOf(false)
    var savedFirstVisibleIndex by mutableIntStateOf(0)
    var savedFirstVisibleOffset by mutableIntStateOf(0)
    var savedSearchFirstVisibleIndex by mutableIntStateOf(0)
    var savedSearchFirstVisibleOffset by mutableIntStateOf(0)

    fun reset() {
        initialized = false
        collapsedChapters = emptySet()
        reversedOrder = false
        hasSavedBrowsePosition = false
        lastPositionedChapterIndex = null
        savedFirstVisibleIndex = 0
        savedFirstVisibleOffset = 0
        savedSearchFirstVisibleIndex = 0
        savedSearchFirstVisibleOffset = 0
    }
}

private data class SearchMatchItem(
    val globalIndex: Int,
    val match: ReaderSearchMatch,
)

private data class SearchChapterGroup(
    val id: String,
    val chapterTitle: String?,
    val items: List<SearchMatchItem>,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderContentsSheet(
    title: String,
    author: String?,
    format: String,
    paletteSeed: String,
    customPaletteId: String?,
    coverBytes: ByteArray?,
    coverIdentity: String? = null,
    progressFraction: Double?,
    chapters: List<ReaderChapter>,
    currentChapterHref: String?,
    currentChapterTitle: String?,
    tocState: TocSessionState,
    tab: ReaderContentsTab,
    onTabChange: (ReaderContentsTab) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    lastSubmittedQuery: String,
    searchMatches: List<ReaderSearchMatch>,
    searching: Boolean,
    searchProgress: Double?,
    searchFailed: Boolean,
    searchOffline: Boolean = false,
    searchTruncated: Boolean,
    selectedMatchId: String?,
    searchHistory: List<String>,
    onSearchSubmit: (String) -> Unit,
    onInvalidateSearch: () -> Unit,
    onClearSearchHistory: () -> Unit,
    onDeleteSearchHistoryItem: (String) -> Unit,
    onSelectChapter: (ReaderChapter) -> Unit,
    onSelectMatch: (ReaderSearchMatch) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val searchFocusRequester = remember { FocusRequester() }

    val metrics = remember(chapters) { TocTree.computeMetrics(chapters) }
    val currentIndex = remember(chapters, currentChapterHref, currentChapterTitle) {
        TocTree.findCurrentChapterIndex(chapters, currentChapterHref, currentChapterTitle)
    }

    val visibleRows = remember(chapters, metrics, tocState.collapsedChapters, tocState.reversedOrder) {
        TocTree.visibleRows(chapters, metrics, tocState.collapsedChapters, tocState.reversedOrder)
    }

    val tocListState = rememberLazyListState(
        initialFirstVisibleItemIndex = tocState.savedFirstVisibleIndex.coerceIn(0, (visibleRows.size - 1).coerceAtLeast(0)),
        initialFirstVisibleItemScrollOffset = tocState.savedFirstVisibleOffset,
    )

    val trimmedQuery = remember(searchQuery) { searchQuery.trim() }
    val isSearchStale = trimmedQuery.isNotEmpty() && trimmedQuery != lastSubmittedQuery

    val groupedMatches = remember(searchMatches) {
        buildList<SearchChapterGroup> {
            val titleOccurrences = mutableMapOf<String, Int>()
            searchMatches.forEachIndexed { offset, match ->
                val normalizedTitle = match.title?.trim()?.takeIf { it.isNotEmpty() }
                val item = SearchMatchItem(offset, match)
                val last = lastOrNull()
                if (last != null && last.chapterTitle == normalizedTitle) {
                    set(lastIndex, last.copy(items = last.items + item))
                } else {
                    val baseKey = normalizedTitle ?: "__untitled__"
                    val occurrence = titleOccurrences.getOrDefault(baseKey, 0)
                    titleOccurrences[baseKey] = occurrence + 1
                    val groupId = if (occurrence == 0) baseKey else "$baseKey#$occurrence"
                    add(SearchChapterGroup(groupId, normalizedTitle, listOf(item)))
                }
            }
        }
    }
    val namedGroupIds = remember(groupedMatches) {
        groupedMatches.mapNotNull { group -> group.chapterTitle?.let { group.id } }
    }
    var collapsedSearchGroups by remember { mutableStateOf<Set<String>>(emptySet()) }
    val allSearchGroupsCollapsed = namedGroupIds.isNotEmpty() && namedGroupIds.all { it in collapsedSearchGroups }

    var tocPlaced by remember { mutableStateOf(false) }
    var flashedIndex by remember { mutableStateOf<Int?>(null) }
    var bottomBarHidden by remember { mutableStateOf(false) }

    val scrollHideConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -12f) {
                    bottomBarHidden = true
                } else if (available.y > 12f) {
                    bottomBarHidden = false
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(tab) {
        bottomBarHidden = false
        if (tab == ReaderContentsTab.SEARCH) {
            if (trimmedQuery.isEmpty() || searchMatches.isEmpty()) {
                delay(80L)
                runCatching { searchFocusRequester.requestFocus() }
            }
        } else {
            focusManager.clearFocus()
        }
    }

    LaunchedEffect(trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            collapsedSearchGroups = emptySet()
            onInvalidateSearch()
        }
    }

    LaunchedEffect(chapters, currentIndex) {
        val firstOpen = !tocState.initialized
        val chapterChanged = currentIndex != null && currentIndex != tocState.lastPositionedChapterIndex
        if (firstOpen || chapterChanged) {
            tocState.collapsedChapters = if (firstOpen) {
                TocTree.initialCollapsedSet(chapters, metrics, currentIndex)
            } else {
                tocState.collapsedChapters - TocTree.ancestorsOf(chapters, requireNotNull(currentIndex))
            }
            tocState.initialized = true
            tocState.lastPositionedChapterIndex = currentIndex
            if (chapterChanged || !tocState.hasSavedBrowsePosition) {
                val rows = TocTree.visibleRows(chapters, metrics, tocState.collapsedChapters, tocState.reversedOrder)
                val row = rows.indexOfFirst { it.index == currentIndex }
                if (row >= 0) tocListState.requestScrollToItem((row - 2).coerceAtLeast(0))
            }
        }
        tocPlaced = true
    }

    DisposableEffect(Unit) {
        onDispose {
            tocState.hasSavedBrowsePosition = true
            tocState.savedFirstVisibleIndex = tocListState.firstVisibleItemIndex
            tocState.savedFirstVisibleOffset = tocListState.firstVisibleItemScrollOffset
        }
    }

    val isCurrentChapterVisible by remember(visibleRows, currentIndex) {
        derivedStateOf {
            if (currentIndex == null) true
            else tocListState.layoutInfo.visibleItemsInfo.any { info ->
                visibleRows.getOrNull(info.index)?.index == currentIndex
            }
        }
    }

    val allCollapsed = metrics.parentIndices.isNotEmpty() &&
        metrics.parentIndices.all { it in tocState.collapsedChapters }
    val showLocate = tocPlaced && currentIndex != null && !isCurrentChapterVisible

    val submitSearch: (String) -> Unit = { raw ->
        val term = raw.trim()
        if (term.isNotEmpty()) {
            focusManager.clearFocus()
            collapsedSearchGroups = emptySet()
            tocState.savedSearchFirstVisibleIndex = 0
            tocState.savedSearchFirstVisibleOffset = 0
            onSearchSubmit(term)
        }
    }

    BookdockSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        showDragHandle = false,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .imePadding(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                    label = "contentsHeader",
                ) { currentTab ->
                    if (currentTab == ReaderContentsTab.CONTENTS) {
                        ContentsHeader(
                            title = title,
                            author = author,
                            format = format,
                            paletteSeed = paletteSeed,
                            customPaletteId = customPaletteId,
                            coverBytes = coverBytes,
                            coverIdentity = coverIdentity,
                            progressFraction = progressFraction,
                            chapterCount = chapters.size,
                            onDismiss = onDismiss,
                        )
                    } else {
                        SearchHeader(
                            bookTitle = title,
                            trimmedQuery = trimmedQuery,
                            isSearchStale = isSearchStale,
                            lastSubmittedQuery = lastSubmittedQuery,
                            matchCount = searchMatches.size,
                            groupCount = groupedMatches.size,
                            namedGroupCount = namedGroupIds.size,
                            allGroupsCollapsed = allSearchGroupsCollapsed,
                            searching = searching,
                            searchProgress = searchProgress,
                            searchFailed = searchFailed,
                            searchOffline = searchOffline,
                            searchTruncated = searchTruncated,
                            onToggleAllGroups = {
                                collapsedSearchGroups = if (allSearchGroupsCollapsed) emptySet() else namedGroupIds.toSet()
                            },
                            onDismiss = onDismiss,
                        )
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline.copy(alpha = 0.2f))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    if (tab == ReaderContentsTab.CONTENTS) {
                        if (visibleRows.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.toc_empty),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                )
                            }
                        } else {
                            LazyColumn(
                                state = tocListState,
                                contentPadding = PaddingValues(top = 6.dp, bottom = 84.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .nestedScroll(scrollHideConnection),
                            ) {
                                itemsIndexed(
                                    items = visibleRows,
                                    key = { _, row -> row.index },
                                ) { pos, row ->
                                    val isCurrent = row.index == currentIndex
                                    val isFlashed = row.index == flashedIndex
                                    val isCollapsed = row.index in tocState.collapsedChapters
                                    val nextIsCurrent = visibleRows.getOrNull(pos + 1)?.index == currentIndex
                                    val indentDp = (row.chapter.depth.coerceAtMost(4) * 16).dp
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        TocChapterRow(
                                            row = row,
                                            isCurrent = isCurrent,
                                            isFlashed = isFlashed,
                                            isCollapsed = isCollapsed,
                                            indent = indentDp,
                                            onToggle = {
                                                tocState.collapsedChapters = if (isCollapsed) {
                                                    tocState.collapsedChapters - row.index
                                                } else {
                                                    tocState.collapsedChapters + row.index
                                                }
                                            },
                                            onSelectChapter = onSelectChapter,
                                        )
                                        if (!isCurrent && !nextIsCurrent && pos < visibleRows.lastIndex) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(
                                                    start = 20.dp + indentDp + if (row.isParent) 24.dp else 0.dp,
                                                    end = 20.dp,
                                                ),
                                                thickness = 0.5.dp,
                                                color = colors.hairline,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else if (trimmedQuery.isEmpty()) {
                        SearchIdleView(
                            history = searchHistory,
                            onSelectTerm = { term ->
                                onSearchQueryChange(term)
                                submitSearch(term)
                            },
                            onDeleteTerm = onDeleteSearchHistoryItem,
                            onClearAll = onClearSearchHistory,
                        )
                    } else {
                        SearchResultsList(
                            groups = groupedMatches,
                            collapsedGroups = collapsedSearchGroups,
                            onToggleGroup = { id ->
                                collapsedSearchGroups = if (id in collapsedSearchGroups) {
                                    collapsedSearchGroups - id
                                } else {
                                    collapsedSearchGroups + id
                                }
                            },
                            trimmedQuery = trimmedQuery,
                            lastSubmittedQuery = lastSubmittedQuery,
                            isSearchStale = isSearchStale,
                            searching = searching,
                            searchFailed = searchFailed,
                            searchOffline = searchOffline,
                            selectedMatchId = selectedMatchId,
                            tocState = tocState,
                            onRetry = { submitSearch(trimmedQuery) },
                            onSelectMatch = { match ->
                                focusManager.clearFocus()
                                onSelectMatch(match)
                            },
                        )
                    }
                }
            }

            // Floating search input bar over results (mirrors iOS searchBottomBar with safeAreaInset).
            if (tab == ReaderContentsTab.SEARCH) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BookdockGlassSurface(
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.reader_search_placeholder),
                                        fontSize = 15.sp,
                                        color = colors.inkTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = onSearchQueryChange,
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = colors.ink,
                                        fontSize = 15.sp,
                                    ),
                                    cursorBrush = SolidColor(colors.ink),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { submitSearch(searchQuery) }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(searchFocusRequester),
                                )
                            }
                            if (searchQuery.isNotEmpty()) {
                                val clearLabel = stringResource(R.string.reader_search_clear_input)
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) {
                                            onSearchQueryChange("")
                                            collapsedSearchGroups = emptySet()
                                            onInvalidateSearch()
                                            runCatching { searchFocusRequester.requestFocus() }
                                        }
                                        .semantics { contentDescription = clearLabel },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .background(colors.inkTertiary.copy(alpha = 0.65f), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = null,
                                            tint = colors.surface,
                                            modifier = Modifier.size(11.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    BookdockGlassSurface(shape = CircleShape) {
                        Box(
                            modifier = Modifier
                                .height(44.dp)
                                .clickable(role = Role.Button) {
                                    focusManager.clearFocus()
                                    onTabChange(ReaderContentsTab.CONTENTS)
                                }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.action_cancel),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                            )
                        }
                    }
                }
            }

            // Floating TOC bottom bar: search pill + actions pill (mirrors iOS tocBottomBar).
            if (tab == ReaderContentsTab.CONTENTS) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = !bottomBarHidden,
                    enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                    exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val searchLabel = stringResource(R.string.reader_search_placeholder)
                        BookdockGlassSurface(
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable(role = Role.Button) {
                                        onTabChange(ReaderContentsTab.SEARCH)
                                    }
                                    .padding(horizontal = 14.dp)
                                    .semantics { contentDescription = searchLabel },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Search,
                                    contentDescription = null,
                                    tint = colors.inkSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                                if (trimmedQuery.isNotEmpty()) {
                                    Text(
                                        text = trimmedQuery,
                                        fontSize = 14.sp,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (searchMatches.isNotEmpty()) {
                                        Text(
                                            text = searchMatches.size.toString(),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.inkSecondary,
                                            modifier = Modifier
                                                .background(colors.ink.copy(alpha = 0.08f), CircleShape)
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                } else {
                                    Text(
                                        text = searchLabel,
                                        fontSize = 14.sp,
                                        color = colors.inkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        if (showLocate || chapters.size > 1 || metrics.parentIndices.isNotEmpty()) {
                            BookdockGlassSurface(shape = CircleShape) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    if (showLocate) {
                                        val locateLabel = stringResource(R.string.toc_locate_current)
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .clickable(role = Role.Button) {
                                                    tocState.collapsedChapters =
                                                        tocState.collapsedChapters - TocTree.ancestorsOf(chapters, currentIndex)
                                                    scope.launch {
                                                        val updatedRows = TocTree.visibleRows(
                                                            chapters,
                                                            metrics,
                                                            tocState.collapsedChapters,
                                                            tocState.reversedOrder,
                                                        )
                                                        val rowPos = updatedRows.indexOfFirst { it.index == currentIndex }
                                                        if (rowPos >= 0) {
                                                            tocListState.animateScrollToItem((rowPos - 2).coerceAtLeast(0))
                                                            flashedIndex = currentIndex
                                                            delay(950L)
                                                            if (flashedIndex == currentIndex) flashedIndex = null
                                                        }
                                                    }
                                                }
                                                .semantics { contentDescription = locateLabel },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.MyLocation,
                                                contentDescription = null,
                                                tint = colors.ink,
                                                modifier = Modifier.size(19.dp),
                                            )
                                        }
                                    }

                                    if (chapters.size > 1) {
                                        val orderLabel = stringResource(
                                            if (tocState.reversedOrder) R.string.toc_order_ascending else R.string.toc_order_reverse
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (tocState.reversedOrder) colors.ink.copy(alpha = 0.10f) else Color.Transparent,
                                                    CircleShape,
                                                )
                                                .clickable(role = Role.Button) {
                                                    tocState.reversedOrder = !tocState.reversedOrder
                                                    tocState.savedFirstVisibleIndex = 0
                                                    tocState.savedFirstVisibleOffset = 0
                                                    scope.launch { tocListState.scrollToItem(0) }
                                                }
                                                .semantics {
                                                    contentDescription = orderLabel
                                                    selected = tocState.reversedOrder
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.SwapVert,
                                                contentDescription = null,
                                                tint = colors.ink,
                                                modifier = Modifier.size(19.dp),
                                            )
                                        }
                                    }

                                    if (metrics.parentIndices.isNotEmpty()) {
                                        val foldLabel = stringResource(
                                            if (allCollapsed) R.string.toc_expand_all else R.string.toc_collapse_all
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .clickable(role = Role.Button) {
                                                    tocState.collapsedChapters = if (allCollapsed) {
                                                        emptySet()
                                                    } else {
                                                        metrics.parentIndices
                                                    }
                                                }
                                                .semantics { contentDescription = foldLabel },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = if (allCollapsed) Icons.Outlined.UnfoldMore else Icons.Outlined.UnfoldLess,
                                                contentDescription = null,
                                                tint = colors.ink,
                                                modifier = Modifier.size(19.dp),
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
}

@Composable
private fun ContentsHeader(
    title: String,
    author: String?,
    format: String,
    paletteSeed: String,
    customPaletteId: String?,
    coverBytes: ByteArray?,
    coverIdentity: String?,
    progressFraction: Double?,
    chapterCount: Int,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BookCoverView(
            title = title,
            author = author,
            format = format,
            paletteSeed = paletteSeed,
            customPaletteId = customPaletteId,
            coverBytes = coverBytes,
            coverIdentity = coverIdentity,
            displayMode = CoverDisplayMode.CROP_3X4,
            compact = true,
            modifier = Modifier.width(42.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val parts = buildList {
                if (progressFraction != null) {
                    val pct = (progressFraction * 100.0).coerceIn(0.0, 100.0).roundToInt()
                    add(stringResource(R.string.toc_percent_read_fmt, pct))
                }
                if (chapterCount > 0) {
                    add(stringResource(R.string.toc_total_chapters_fmt, chapterCount))
                }
            }
            if (parts.isNotEmpty()) {
                Text(
                    text = parts.joinToString(" · "),
                    fontSize = 13.sp,
                    color = colors.inkSecondary,
                )
            }
        }
        BookdockCloseButton(
            contentDescription = stringResource(R.string.action_close),
            onClick = onDismiss,
        )
    }
}

@Composable
private fun SearchHeader(
    bookTitle: String,
    trimmedQuery: String,
    isSearchStale: Boolean,
    lastSubmittedQuery: String,
    matchCount: Int,
    groupCount: Int,
    namedGroupCount: Int,
    allGroupsCollapsed: Boolean,
    searching: Boolean,
    searchProgress: Double?,
    searchFailed: Boolean,
    searchOffline: Boolean = false,
    searchTruncated: Boolean,
    onToggleAllGroups: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val summary = when {
        trimmedQuery.isEmpty() -> bookTitle
        isSearchStale -> if (matchCount == 0) bookTitle else stringResource(R.string.reader_search_submit_hint)
        searchFailed -> if (matchCount == 0) {
            stringResource(if (searchOffline) R.string.reader_search_offline else R.string.reader_search_failed)
        } else {
            stringResource(R.string.reader_search_partial_fmt, matchCount)
        }
        matchCount > 0 -> {
            val base = if (searchTruncated) {
                stringResource(R.string.reader_search_truncated_fmt, matchCount)
            } else {
                stringResource(R.string.reader_search_count_fmt, matchCount)
            }
            if (groupCount > 1) base + stringResource(R.string.reader_search_groups_suffix_fmt, groupCount) else base
        }
        searching -> stringResource(R.string.reader_search_searching)
        lastSubmittedQuery == trimmedQuery -> stringResource(R.string.reader_search_no_match)
        else -> bookTitle
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.reader_search_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = summary,
                        fontSize = 12.5.sp,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (searching && searchProgress != null && searchProgress < 1.0) {
                        Text(
                            text = "${(searchProgress * 100.0).roundToInt()}%",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }

            if (trimmedQuery.isNotEmpty() && namedGroupCount > 1) {
                val foldLabel = stringResource(
                    if (allGroupsCollapsed) R.string.toc_expand_all else R.string.toc_collapse_all
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colors.ink.copy(alpha = 0.06f), CircleShape)
                        .clickable(role = Role.Button, onClick = onToggleAllGroups)
                        .semantics { contentDescription = foldLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (allGroupsCollapsed) Icons.Outlined.UnfoldMore else Icons.Outlined.UnfoldLess,
                        contentDescription = null,
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            BookdockCloseButton(
                contentDescription = stringResource(R.string.action_close),
                onClick = onDismiss,
            )
        }

        if (searching) {
            val targetFraction = (searchProgress ?: 0.0).coerceIn(0.0, 1.0).toFloat()
            val animatedFraction by animateFloatAsState(
                targetValue = targetFraction,
                animationSpec = tween(160),
                label = "searchProgress",
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(colors.ink.copy(alpha = 0.06f)),
            ) {
                if (animatedFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedFraction)
                            .fillMaxHeight()
                            .background(colors.ink.copy(alpha = 0.45f)),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchIdleView(
    history: List<String>,
    onSelectTerm: (String) -> Unit,
    onDeleteTerm: (String) -> Unit,
    onClearAll: () -> Unit,
) {
    val colors = BookdockTheme.colors
    if (history.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(30.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.reader_search_idle_hint),
                fontSize = 14.sp,
                color = colors.inkSecondary,
            )
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 78.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.reader_search_recent),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.inkSecondary,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.reader_search_clear),
                    fontSize = 14.sp,
                    color = colors.inkSecondary,
                    modifier = Modifier
                        .clip(BookdockShapeTokens.segmentedThumb)
                        .clickable(role = Role.Button, onClick = onClearAll)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                history.forEach { term ->
                    val deleteLabel = stringResource(R.string.reader_search_delete_history)
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.ink.copy(alpha = 0.06f), CircleShape),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = term,
                            fontSize = 14.sp,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clickable(role = Role.Button) { onSelectTerm(term) }
                                .padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                        )
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { onDeleteTerm(term) }
                                .semantics { contentDescription = deleteLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = null,
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchResultsList(
    groups: List<SearchChapterGroup>,
    collapsedGroups: Set<String>,
    onToggleGroup: (String) -> Unit,
    trimmedQuery: String,
    lastSubmittedQuery: String,
    isSearchStale: Boolean,
    searching: Boolean,
    searchFailed: Boolean,
    searchOffline: Boolean = false,
    selectedMatchId: String?,
    tocState: TocSessionState,
    onRetry: () -> Unit,
    onSelectMatch: (ReaderSearchMatch) -> Unit,
) {
    val colors = BookdockTheme.colors
    val dark = isSystemInDarkTheme()
    val staleAlpha by animateFloatAsState(
        targetValue = if (isSearchStale) 0.5f else 1f,
        animationSpec = tween(150),
        label = "searchStaleAlpha",
    )
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = tocState.savedSearchFirstVisibleIndex,
        initialFirstVisibleItemScrollOffset = tocState.savedSearchFirstVisibleOffset,
    )

    DisposableEffect(Unit) {
        onDispose {
            tocState.savedSearchFirstVisibleIndex = listState.firstVisibleItemIndex
            tocState.savedSearchFirstVisibleOffset = listState.firstVisibleItemScrollOffset
        }
    }

    val groupHeaderBg = lerp(colors.surface, colors.surfaceMuted, 0.62f)
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(bottom = 78.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (searchFailed) {
            item(key = "__error__") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(
                            when {
                                groups.isNotEmpty() -> R.string.reader_search_partial_hint
                                searchOffline -> R.string.reader_search_offline
                                else -> R.string.reader_search_failed
                            }
                        ),
                        fontSize = 12.5.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.action_retry),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        modifier = Modifier
                            .clip(BookdockShapeTokens.segmentedThumb)
                            .clickable(role = Role.Button, onClick = onRetry)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }

        if (groups.isEmpty()) {
            item(key = "__empty__") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 56.dp, start = 24.dp, end = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (searching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.dp,
                            color = colors.inkSecondary,
                        )
                        Text(
                            text = stringResource(R.string.reader_search_searching),
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                        )
                    } else if (!searchFailed && lastSubmittedQuery == trimmedQuery) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = colors.inkTertiary,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = stringResource(R.string.reader_search_no_match),
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                        )
                    } else if (!searchFailed) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = colors.inkTertiary,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = stringResource(R.string.reader_search_submit_hint),
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                        )
                    }
                }
            }
        } else {
            groups.forEach { group ->
                val isCollapsed = group.id in collapsedGroups
                val chapterTitle = group.chapterTitle
                if (chapterTitle != null) {
                    stickyHeader(key = "hdr:${group.id}") {
                        val chevronDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 90f else -90f
                        val rotation by animateFloatAsState(
                            targetValue = if (isCollapsed) 0f else chevronDirection,
                            animationSpec = tween(180),
                            label = "searchGroupDisclosure",
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(staleAlpha)
                                .background(groupHeaderBg)
                                .clickable(enabled = !isSearchStale, role = Role.Button) {
                                    onToggleGroup(group.id)
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.inkSecondary,
                                    modifier = Modifier.size(15.dp).rotate(rotation),
                                )
                                Text(
                                    text = chapterTitle,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = group.items.size.toString(),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.inkSecondary,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                            }
                        }
                    }
                }
                if (chapterTitle == null || !isCollapsed) {
                    itemsIndexed(
                        items = group.items,
                        key = { _, item -> item.match.id },
                    ) { pos, item ->
                        val isSelected = item.match.id == selectedMatchId
                        val highlightBg = Color(0xFFFACC15).copy(alpha = if (dark) 0.28f else 0.30f)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(staleAlpha),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = if (isSelected) 2.dp else 0.dp)
                                    .clip(ContinuousRoundedCornerShape(10.dp))
                                    .background(if (isSelected) colors.ink.copy(alpha = 0.065f) else Color.Transparent)
                                    .clickable(enabled = !isSearchStale, role = Role.Button) {
                                        onSelectMatch(item.match)
                                    }
                                    .semantics { selected = isSelected }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 1.dp)
                                        .widthIn(min = 22.dp)
                                        .heightIn(min = 20.dp)
                                        .background(
                                            if (isSelected) colors.ink else colors.ink.copy(alpha = 0.08f),
                                            ContinuousRoundedCornerShape(5.dp),
                                        )
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = (item.globalIndex + 1).toString(),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isSelected) colors.surface else colors.inkSecondary,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                                Text(
                                    text = buildAnnotatedString {
                                        append(item.match.pre)
                                        pushStyle(
                                            SpanStyle(
                                                fontWeight = FontWeight.Bold,
                                                background = highlightBg,
                                                color = colors.ink,
                                            )
                                        )
                                        append(item.match.match)
                                        pop()
                                        append(item.match.post)
                                    },
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    color = colors.ink,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pos < group.items.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 50.dp, end = 20.dp),
                                    thickness = 0.5.dp,
                                    color = colors.hairline.copy(alpha = 0.35f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TocChapterRow(
    row: TocRow,
    isCurrent: Boolean,
    isFlashed: Boolean,
    isCollapsed: Boolean,
    indent: Dp,
    onToggle: () -> Unit,
    onSelectChapter: (ReaderChapter) -> Unit,
) {
    val colors = BookdockTheme.colors
    val ink = colors.ink
    val background by animateColorAsState(
        targetValue = if (isCurrent) ink.copy(alpha = if (isFlashed) 0.13f else 0.06f) else Color.Transparent,
        animationSpec = tween(280),
        label = "chapterSelection",
    )
    val marker = ink.copy(alpha = 0.78f)
    val chevronDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 90f else -90f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(BookdockShapeTokens.control)
            .background(background)
            .drawBehind {
                if (isCurrent) {
                    val markerWidth = 3.dp.toPx()
                    val markerHeight = 20.dp.toPx()
                    val inset = 4.dp.toPx()
                    drawRoundRect(
                        color = marker,
                        topLeft = Offset(
                            if (layoutDirection == LayoutDirection.Ltr) inset else size.width - inset - markerWidth,
                            (size.height - markerHeight) / 2,
                        ),
                        size = Size(markerWidth, markerHeight),
                        cornerRadius = CornerRadius(markerWidth / 2),
                    )
                }
            }
            .padding(start = 12.dp + indent, end = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.isParent) {
            val rotation by animateFloatAsState(
                targetValue = if (isCollapsed) 0f else chevronDirection,
                animationSpec = tween(200),
                label = "chapterDisclosure",
            )
            val label = stringResource(if (isCollapsed) R.string.toc_expand else R.string.toc_collapse)
            Box(
                modifier = Modifier
                    .width(24.dp)
                    .height(40.dp)
                    .clickable(onClickLabel = label, role = Role.Button, onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = label,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(16.dp).rotate(rotation),
                )
            }
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(role = Role.Button) {
                    if (row.chapter.href.isBlank()) onToggle() else onSelectChapter(row.chapter)
                }
                .semantics { selected = isCurrent }
                .heightIn(min = 44.dp)
                // Single-line rows still get 44dp from heightIn; tighter padding only
                // compacts two-line titles so long chapter names remain scannable.
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val emphasized = isCurrent || row.isParent
            Text(
                text = row.chapter.title,
                modifier = Modifier.weight(1f),
                fontSize = 15.sp,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
                color = if (emphasized || row.chapter.depth <= 1) ink else ink.copy(alpha = 0.86f),
            )
            if (row.isParent && row.descendantCount > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.toc_descendant_chapters_fmt, row.descendantCount),
                    fontSize = 12.sp,
                    color = colors.inkTertiary,
                )
            }
        }
    }
}
