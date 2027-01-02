package app.bookdock.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.ui.theme.BookdockTheme

data class ChapterPickerEntry(
    val index: Int,
    val title: String,
    val depth: Int = 0,
    val trailingLabel: String? = null,
)

enum class ChapterPickerSelectionMode {
    SINGLE,
    MULTIPLE,
}

@Composable
fun ChapterPickerList(
    entries: List<ChapterPickerEntry>,
    selectedIndices: Set<Int>,
    mode: ChapterPickerSelectionMode,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    isDisabled: (Int) -> Boolean = { false },
    scrollToIndex: Int? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
) {
    val colors = BookdockTheme.colors
    var collapsedParents by remember(entries) { mutableStateOf<Set<Int>>(emptySet()) }
    val hasAnyHierarchy = remember(entries) { entries.any { it.depth > 0 } }

    fun hasChildren(idx: Int): Boolean =
        idx + 1 < entries.size && entries[idx + 1].depth > entries[idx].depth

    val visibleEntries = remember(entries, collapsedParents) {
        buildList {
            for (idx in entries.indices) {
                val entry = entries[idx]
                var hidden = false
                if (entry.depth > 0) {
                    var depth = entry.depth
                    for (candidate in idx - 1 downTo 0) {
                        if (entries[candidate].depth < depth) {
                            if (candidate in collapsedParents) {
                                hidden = true
                                break
                            }
                            depth = entries[candidate].depth
                            if (depth == 0) break
                        }
                    }
                }
                if (!hidden) add(entry)
            }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(scrollToIndex, entries.size) {
        val target = scrollToIndex ?: return@LaunchedEffect
        val visiblePos = visibleEntries.indexOfFirst { it.index == target }
        if (visiblePos >= 0) {
            listState.scrollToItem((visiblePos - 2).coerceAtLeast(0))
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        modifier = modifier,
    ) {
        items(visibleEntries, key = { it.index }) { entry ->
            val index = entry.index
            val selected = index in selectedIndices
            val disabled = isDisabled(index)
            val children = hasChildren(index)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .padding(start = if (hasAnyHierarchy) (minOf(entry.depth, 4) * 14).dp else 0.dp)
                    .clip(BookdockShapeTokens.control)
                    .clickable(
                        enabled = !disabled,
                        role = if (mode == ChapterPickerSelectionMode.MULTIPLE) Role.Checkbox else Role.Button,
                    ) { onSelect(index) }
                    .alpha(if (disabled) 0.38f else 1f)
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasAnyHierarchy) {
                    if (children) {
                        Icon(
                            imageVector = if (index in collapsedParents) {
                                Icons.Outlined.KeyboardArrowRight
                            } else {
                                Icons.Outlined.KeyboardArrowDown
                            },
                            contentDescription = null,
                            tint = colors.inkSecondary,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable {
                                    collapsedParents = if (index in collapsedParents) {
                                        collapsedParents - index
                                    } else {
                                        collapsedParents + index
                                    }
                                }
                                .padding(2.dp),
                        )
                    } else {
                        Spacer(Modifier.width(24.dp))
                    }
                }
                Text(
                    text = entry.title,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                entry.trailingLabel?.let { label ->
                    Text(
                        text = label,
                        fontSize = 12.sp,
                        color = colors.inkTertiary,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
