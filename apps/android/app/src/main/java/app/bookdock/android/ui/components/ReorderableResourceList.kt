package app.bookdock.android.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.delay

/**
 * Shared grouped reorderable list with trailing drag handles and optional
 * edge auto-scroll, mirroring iOS `.listStyle(.insetGrouped)` edit mode (`onMove`).
 * Only gestures starting on the drag handle reorder rows, so list
 * scrolling and row tap selection never collide with dragging.
 */
@Composable
fun <T> ReorderableResourceCard(
    items: List<T>,
    keyOf: (T) -> String,
    onMove: (fromIndex: Int, toIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState? = null,
    dividerStartIndent: androidx.compose.ui.unit.Dp = 42.dp,
    onDragEnd: () -> Unit = {},
    rowContent: @Composable (item: T, isDragging: Boolean, dragHandleModifier: Modifier) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val currentItems by rememberUpdatedState(items)
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val rowHeights = remember { mutableStateMapOf<String, Int>() }
    val rowOffsetsInRoot = remember { mutableStateMapOf<String, Float>() }

    var draggedKey by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var pointerRootY by remember { mutableFloatStateOf(0f) }
    var activeIndex by remember { mutableIntStateOf(-1) }
    var cardTopInRoot by remember { mutableFloatStateOf(0f) }
    var cardHeightPx by remember { mutableFloatStateOf(0f) }

    val edgeZonePx = with(density) { 56.dp.toPx() }
    val maxScrollStepPx = with(density) { 10.dp.toPx() }

    // Gently auto-scroll the enclosing ScrollState when dragging near the visible top/bottom edge.
    LaunchedEffect(draggedKey, scrollState) {
        val state = scrollState ?: return@LaunchedEffect
        val key = draggedKey ?: return@LaunchedEffect
        while (draggedKey == key) {
            val viewportHeight = state.viewportSize.toFloat()
            if (viewportHeight > 0f && cardHeightPx > 0f) {
                val visibleTop = cardTopInRoot + state.value
                val localY = pointerRootY - visibleTop
                val delta = when {
                    localY < edgeZonePx && state.value > 0 ->
                        -maxScrollStepPx * ((edgeZonePx - localY) / edgeZonePx).coerceIn(0.2f, 1f)
                    localY > viewportHeight - edgeZonePx && state.value < state.maxValue ->
                        maxScrollStepPx * ((localY - (viewportHeight - edgeZonePx)) / edgeZonePx).coerceIn(0.2f, 1f)
                    else -> 0f
                }
                if (delta != 0f) {
                    val consumed = state.scrollBy(delta)
                    if (consumed != 0f) {
                        dragOffsetY += consumed
                    }
                }
            }
            delay(16L)
        }
    }

    BookdockGroupedCard(
        modifier = modifier.onGloballyPositioned { coords ->
            cardTopInRoot = coords.positionInRoot().y
            cardHeightPx = coords.size.height.toFloat()
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { index, item ->
                val itemKey = keyOf(item)
                key(itemKey) {
                    val isDragging = draggedKey == itemKey

                    val dragHandleModifier = Modifier.pointerInput(itemKey) {
                        detectDragGestures(
                            onDragStart = { startOffset ->
                                draggedKey = itemKey
                                activeIndex = currentItems.indexOfFirst { keyOf(it) == itemKey }
                                dragOffsetY = 0f
                                pointerRootY = (rowOffsetsInRoot[itemKey] ?: cardTopInRoot) + startOffset.y
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDragEnd = {
                                draggedKey = null
                                activeIndex = -1
                                dragOffsetY = 0f
                                currentOnDragEnd()
                            },
                            onDragCancel = {
                                draggedKey = null
                                activeIndex = -1
                                dragOffsetY = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val startIdx = activeIndex
                                if (startIdx !in currentItems.indices) return@detectDragGestures
                                dragOffsetY += dragAmount.y
                                pointerRootY += dragAmount.y

                                val working = currentItems.toMutableList()
                                var targetIdx = startIdx
                                val currentHeight = (rowHeights[itemKey] ?: 1).coerceAtLeast(1)
                                // Compute multi-row swaps against a local working copy so each onDrag emits one move.
                                while (dragOffsetY > 0f && targetIdx < working.lastIndex) {
                                    val nextKey = keyOf(working[targetIdx + 1])
                                    val nextHeight = (rowHeights[nextKey] ?: currentHeight).coerceAtLeast(1)
                                    if (dragOffsetY >= nextHeight / 2f) {
                                        val moved = working.removeAt(targetIdx)
                                        working.add(targetIdx + 1, moved)
                                        targetIdx++
                                        dragOffsetY -= nextHeight.toFloat()
                                    } else {
                                        break
                                    }
                                }
                                while (dragOffsetY < 0f && targetIdx > 0) {
                                    val prevKey = keyOf(working[targetIdx - 1])
                                    val prevHeight = (rowHeights[prevKey] ?: currentHeight).coerceAtLeast(1)
                                    if (-dragOffsetY >= prevHeight / 2f) {
                                        val moved = working.removeAt(targetIdx)
                                        working.add(targetIdx - 1, moved)
                                        targetIdx--
                                        dragOffsetY += prevHeight.toFloat()
                                    } else {
                                        break
                                    }
                                }
                                if (targetIdx != startIdx) {
                                    activeIndex = targetIdx
                                    currentOnMove(startIdx, targetIdx)
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            },
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 1f else 0f)
                            .graphicsLayer {
                                translationY = if (isDragging) dragOffsetY else 0f
                                scaleX = if (isDragging) 1.015f else 1f
                                scaleY = if (isDragging) 1.015f else 1f
                                shadowElevation = if (isDragging) 12f else 0f
                            }
                            .onGloballyPositioned { coords ->
                                rowOffsetsInRoot[itemKey] = coords.positionInRoot().y
                            }
                            .onSizeChanged { size ->
                                if (size.height > 0) rowHeights[itemKey] = size.height
                            },
                    ) {
                        rowContent(item, isDragging, dragHandleModifier)
                    }

                    if (index < items.lastIndex && !isDragging) {
                        BookdockInsetDivider(startIndent = dividerStartIndent)
                    }
                }
            }
        }
    }
}

/**
 * Standard iOS-style trailing drag handle (`☰` / `DragHandle`) for edit-mode rows.
 */
@Composable
fun ResourceDragHandle(
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    Box(
        modifier = modifier
            .size(width = 36.dp, height = 40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.DragHandle,
            contentDescription = contentDescription,
            tint = BookdockTheme.colors.inkTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}
