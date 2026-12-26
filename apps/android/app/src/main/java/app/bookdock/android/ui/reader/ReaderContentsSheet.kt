package app.bookdock.android.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.model.TocRow
import app.bookdock.android.model.TocTree
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockGlassSurface
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.library.BookCoverView
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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
    var savedFirstVisibleIndex by mutableStateOf(0)
    var savedFirstVisibleOffset by mutableStateOf(0)

    fun reset() {
        initialized = false
        collapsedChapters = emptySet()
        reversedOrder = false
        hasSavedBrowsePosition = false
        lastPositionedChapterIndex = null
        savedFirstVisibleIndex = 0
        savedFirstVisibleOffset = 0
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderContentsSheet(
    title: String,
    author: String?,
    format: String,
    paletteSeed: String,
    customPaletteId: String?,
    coverBytes: ByteArray?,
    progressFraction: Double?,
    chapters: List<ReaderChapter>,
    currentChapterHref: String?,
    currentChapterTitle: String?,
    tocState: TocSessionState,
    onSelectChapter: (ReaderChapter) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val metrics = remember(chapters) { TocTree.computeMetrics(chapters) }
    val currentIndex = remember(chapters, currentChapterHref, currentChapterTitle) {
        TocTree.findCurrentChapterIndex(chapters, currentChapterHref, currentChapterTitle)
    }

    val visibleRows = remember(chapters, metrics, tocState.collapsedChapters, tocState.reversedOrder) {
        TocTree.visibleRows(chapters, metrics, tocState.collapsedChapters, tocState.reversedOrder)
    }

    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = tocState.savedFirstVisibleIndex.coerceIn(0, (visibleRows.size - 1).coerceAtLeast(0)),
        initialFirstVisibleItemScrollOffset = tocState.savedFirstVisibleOffset,
    )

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
                if (row >= 0) listState.requestScrollToItem((row - 2).coerceAtLeast(0))
            }
        }
        tocPlaced = true
    }

    DisposableEffect(Unit) {
        onDispose {
            tocState.hasSavedBrowsePosition = true
            tocState.savedFirstVisibleIndex = listState.firstVisibleItemIndex
            tocState.savedFirstVisibleOffset = listState.firstVisibleItemScrollOffset
        }
    }

    val isCurrentChapterVisible by remember(visibleRows, currentIndex) {
        derivedStateOf {
            if (currentIndex == null) true
            else listState.layoutInfo.visibleItemsInfo.any { info ->
                val row = visibleRows.getOrNull(info.index)
                row?.index == currentIndex
            }
        }
    }

    val allCollapsed = metrics.parentIndices.isNotEmpty() &&
        metrics.parentIndices.all { it in tocState.collapsedChapters }

    val showLocate = tocPlaced && currentIndex != null && !isCurrentChapterVisible
    val showBottomControls = showLocate || chapters.size > 1 || metrics.parentIndices.isNotEmpty()

    BookdockSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        showDragHandle = false,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Pinned cover header mirroring iOS ReaderContentsSheet.pinnedCoverHeader.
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
                            if (chapters.isNotEmpty()) {
                                add(stringResource(R.string.toc_total_chapters_fmt, chapters.size))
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

                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

                if (visibleRows.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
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
                        state = listState,
                        contentPadding = PaddingValues(top = 6.dp, bottom = 84.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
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
            }

            // Floating TOC glass action pill (auto-hides on downward scroll like iOS).
            if (showBottomControls) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = !bottomBarHidden,
                    enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
                    exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                ) {
                    BookdockGlassSurface(shape = CircleShape) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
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
                                                    listState.animateScrollToItem((rowPos - 2).coerceAtLeast(0))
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
                                            scope.launch { listState.scrollToItem(0) }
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
            .clip(RoundedCornerShape(10.dp))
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
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val emphasized = isCurrent || row.isParent
            Text(
                text = row.chapter.title,
                modifier = Modifier.weight(1f),
                fontSize = 15.sp,
                lineHeight = 19.sp,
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
