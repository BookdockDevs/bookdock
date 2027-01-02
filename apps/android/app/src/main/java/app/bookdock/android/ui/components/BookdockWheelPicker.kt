package app.bookdock.android.ui.components

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val WHEEL_HAPTIC_MIN_INTERVAL_MS = 24L

private class WheelScrollTracker {
    var programmatic: Boolean = false
    var lastTickUptimeMs: Long = 0L
    var lastEmittedIndex: Int = -1
}

/**
 * Shared container for one or more [BookdockWheelColumn]s with a continuous iOS-style
 * center selection pill and vertical scroll isolation inside scrollable sheets.
 */
@Composable
fun BookdockWheelPickerContainer(
    modifier: Modifier = Modifier,
    itemHeight: Dp = 34.dp,
    visibleCount: Int = 5,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    val safeVisibleCount = if (visibleCount % 2 == 1) visibleCount.coerceAtLeast(3) else (visibleCount + 1).coerceAtLeast(3)
    val totalHeight = itemHeight * safeVisibleCount
    val wheelScrollIsolation = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                return Offset(0f, available.y)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                return Velocity(0f, available.y)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(totalHeight)
            .nestedScroll(wheelScrollIsolation),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(itemHeight)
                .clip(BookdockShapeTokens.control)
                .background(colors.ink.copy(alpha = if (colors.isDark) 0.11f else 0.065f)),
        )
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/**
 * Single vertical snapping wheel column aligned with iOS `UIPickerView` / `Picker(.wheel)`:
 * - Center-snapping fling behavior
 * - 3D barrel alpha/scale/rotationX depth in the graphics layer (zero per-frame recomposition)
 * - Crisp linear-motor tick haptics when user scrolling crosses items
 * - Silent programmatic bounce-back when a parent clamps or links columns
 */
@Composable
fun <T> BookdockWheelColumn(
    items: List<T>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    itemLabel: (T) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    itemHeight: Dp = 34.dp,
    visibleCount: Int = 5,
    textAlign: TextAlign = TextAlign.Center,
    hapticsEnabled: Boolean = true,
) {
    val colors = BookdockTheme.colors
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val safeVisibleCount = if (visibleCount % 2 == 1) visibleCount.coerceAtLeast(3) else (visibleCount + 1).coerceAtLeast(3)
    val halfVisible = safeVisibleCount / 2
    val safeIndex = if (items.isEmpty()) 0 else selectedIndex.coerceIn(0, items.lastIndex)

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeIndex)
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState, snapPosition = SnapPosition.Center)
    val tracker = remember { WheelScrollTracker() }
    val latestOnSelected by rememberUpdatedState(onSelectedIndexChange)

    val centeredIndex by remember(listState, items.size) {
        derivedStateOf {
            if (items.isEmpty()) return@derivedStateOf 0
            val layoutInfo = listState.layoutInfo
            val visible = layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return@derivedStateOf safeIndex
            val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
            visible.minByOrNull { item ->
                abs((item.offset + item.size / 2) - viewportCenter)
            }?.index?.coerceIn(0, items.lastIndex) ?: safeIndex
        }
    }

    LaunchedEffect(listState, enabled) {
        var initialized = false
        snapshotFlow { centeredIndex }
            .distinctUntilChanged()
            .collect { index ->
                if (!initialized) {
                    initialized = true
                    tracker.lastEmittedIndex = index
                    return@collect
                }
                if (tracker.programmatic || !enabled) return@collect
                if (index != tracker.lastEmittedIndex) {
                    tracker.lastEmittedIndex = index
                    if (hapticsEnabled) {
                        val now = SystemClock.uptimeMillis()
                        if (now - tracker.lastTickUptimeMs >= WHEEL_HAPTIC_MIN_INTERVAL_MS) {
                            tracker.lastTickUptimeMs = now
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                    latestOnSelected(index)
                }
            }
    }

    LaunchedEffect(safeIndex, items.size, listState.isScrollInProgress) {
        if (items.isEmpty() || listState.isScrollInProgress) return@LaunchedEffect
        if (centeredIndex != safeIndex) {
            tracker.programmatic = true
            try {
                listState.animateScrollToItem(safeIndex)
                tracker.lastEmittedIndex = safeIndex
            } finally {
                tracker.programmatic = false
            }
        } else {
            tracker.lastEmittedIndex = safeIndex
        }
    }

    LazyColumn(
        state = listState,
        flingBehavior = flingBehavior,
        userScrollEnabled = enabled && items.size > 1,
        contentPadding = PaddingValues(vertical = itemHeight * halfVisible),
        modifier = modifier.height(itemHeight * safeVisibleCount),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        itemsIndexed(items) { index, item ->
            val isCentered = index == centeredIndex
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(itemHeight)
                    .graphicsLayer {
                        val layoutInfo = listState.layoutInfo
                        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                        if (itemInfo != null && itemInfo.size > 0) {
                            val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2f
                            val itemCenter = itemInfo.offset + itemInfo.size / 2f
                            val distance = ((itemCenter - viewportCenter) / itemInfo.size.toFloat()).coerceIn(-2.5f, 2.5f)
                            val absDist = abs(distance)
                            alpha = (1f - absDist * 0.34f).coerceIn(0.16f, 1f)
                            val scale = (1f - absDist * 0.06f).coerceIn(0.84f, 1f)
                            scaleX = scale
                            scaleY = scale
                            rotationX = (-distance * 18f).coerceIn(-45f, 45f)
                            cameraDistance = 12f * density
                        }
                    }
                    .clickable(
                        enabled = enabled && index != centeredIndex,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        scope.launch {
                            tracker.programmatic = true
                            try {
                                listState.animateScrollToItem(index)
                                tracker.lastEmittedIndex = index
                            } finally {
                                tracker.programmatic = false
                            }
                            if (hapticsEnabled) {
                                tracker.lastTickUptimeMs = SystemClock.uptimeMillis()
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            latestOnSelected(index)
                        }
                    }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = itemLabel(item),
                    fontSize = 18.sp,
                    fontWeight = if (isCentered) FontWeight.Medium else FontWeight.Normal,
                    color = if (enabled) colors.ink else colors.inkTertiary,
                    textAlign = textAlign,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
fun <T> BookdockSingleWheelPicker(
    items: List<T>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    itemLabel: (T) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    itemHeight: Dp = 34.dp,
    visibleCount: Int = 5,
    hapticsEnabled: Boolean = true,
) {
    BookdockWheelPickerContainer(
        modifier = modifier,
        itemHeight = itemHeight,
        visibleCount = visibleCount,
    ) {
        BookdockWheelColumn(
            items = items,
            selectedIndex = selectedIndex,
            onSelectedIndexChange = onSelectedIndexChange,
            itemLabel = itemLabel,
            modifier = Modifier.weight(1f),
            enabled = enabled,
            itemHeight = itemHeight,
            visibleCount = visibleCount,
            hapticsEnabled = hapticsEnabled,
        )
    }
}

@Composable
fun <A, B> BookdockDualWheelPicker(
    firstItems: List<A>,
    firstSelectedIndex: Int,
    onFirstSelectedIndexChange: (Int) -> Unit,
    firstItemLabel: (A) -> String,
    secondItems: List<B>,
    secondSelectedIndex: Int,
    onSecondSelectedIndexChange: (Int) -> Unit,
    secondItemLabel: (B) -> String,
    modifier: Modifier = Modifier,
    firstEnabled: Boolean = true,
    secondEnabled: Boolean = true,
    centerSeparator: String? = null,
    itemHeight: Dp = 34.dp,
    visibleCount: Int = 5,
    hapticsEnabled: Boolean = true,
) {
    val colors = BookdockTheme.colors
    BookdockWheelPickerContainer(
        modifier = modifier,
        itemHeight = itemHeight,
        visibleCount = visibleCount,
    ) {
        BookdockWheelColumn(
            items = firstItems,
            selectedIndex = firstSelectedIndex,
            onSelectedIndexChange = onFirstSelectedIndexChange,
            itemLabel = firstItemLabel,
            modifier = Modifier.weight(1f),
            enabled = firstEnabled,
            itemHeight = itemHeight,
            visibleCount = visibleCount,
            hapticsEnabled = hapticsEnabled,
        )
        if (!centerSeparator.isNullOrEmpty()) {
            Text(
                text = centerSeparator,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (firstEnabled || secondEnabled) colors.ink else colors.inkTertiary,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
        BookdockWheelColumn(
            items = secondItems,
            selectedIndex = secondSelectedIndex,
            onSelectedIndexChange = onSecondSelectedIndexChange,
            itemLabel = secondItemLabel,
            modifier = Modifier.weight(1f),
            enabled = secondEnabled,
            itemHeight = itemHeight,
            visibleCount = visibleCount,
            hapticsEnabled = hapticsEnabled,
        )
    }
}
