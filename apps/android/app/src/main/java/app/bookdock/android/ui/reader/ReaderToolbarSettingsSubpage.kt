package app.bookdock.android.ui.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ReaderChromePreferences
import app.bookdock.android.model.ReaderOptionalBottomTab
import app.bookdock.android.model.ReaderSelectionAction
import app.bookdock.android.model.ReaderSelectionToolbarPreferences
import app.bookdock.android.model.ReaderTopRightAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.ReorderableResourceCard
import app.bookdock.android.ui.components.ResourceDragHandle
import app.bookdock.android.ui.theme.BookdockTheme

/**
 * Toolbar & selection action customization subpage mirroring iOS `ReaderToolbarSettingsView`.
 * Only Android-supported actions are displayed; unsupported iOS actions are preserved in storage.
 */
@Composable
internal fun ReaderToolbarSettingsSubpage(
    chromePrefs: ReaderChromePreferences,
    selectionPrefs: ReaderSelectionToolbarPreferences,
    onChromePrefsChange: (ReaderChromePreferences) -> Unit,
    onSelectionPrefsChange: (ReaderSelectionToolbarPreferences) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val scrollState = rememberScrollState()

    val visibleTopRight = chromePrefs.topRightOrder.filter { it.isSupportedOnAndroid }
    val visibleBottomTabs = ReaderOptionalBottomTab.displayOrder.filter { it.isSupportedOnAndroid }
    val visibleSelectionActions = selectionPrefs.order.filter { it.isSupportedOnAndroid }
    val visibleSelectionCount = visibleSelectionActions.count { it !in selectionPrefs.hidden }

    val isAllDefault = visibleTopRight == ReaderTopRightAction.defaultOrder.filter { it.isSupportedOnAndroid } &&
        visibleBottomTabs.none { it in chromePrefs.hiddenBottomTabs } &&
        chromePrefs.showTimerPill &&
        visibleSelectionActions == ReaderSelectionAction.defaultOrder.filter { it.isSupportedOnAndroid } &&
        visibleSelectionActions.none { it in selectionPrefs.hidden }

    SubpageScaffold(
        title = stringResource(R.string.reader_toolbar_settings_title),
        onBack = onBack,
        trailingAction = {
            Text(
                text = stringResource(R.string.reader_toolbar_reset),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = if (isAllDefault) colors.inkTertiary else colors.ink,
                modifier = Modifier
                    .clickable(enabled = !isAllDefault, role = Role.Button) {
                        onChromePrefsChange(
                            chromePrefs.copy(
                                topRightOrder = ReaderTopRightAction.defaultOrder,
                                hiddenBottomTabs = emptySet(),
                                showTimerPill = true,
                            ).normalized(),
                        )
                        onSelectionPrefsChange(ReaderSelectionToolbarPreferences())
                    }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        },
    ) {
        // 1. Top-right actions reorder
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionCaption(stringResource(R.string.reader_toolbar_top_right))
            ReorderableResourceCard(
                items = visibleTopRight,
                keyOf = { it.rawValue },
                scrollState = scrollState,
                dividerStartIndent = 46.dp,
                onMove = { from, to ->
                    val reordered = visibleTopRight.toMutableList().apply {
                        add(to, removeAt(from))
                    }
                    // Preserve unsupported entries in-place relative to the full list.
                    var idx = 0
                    val merged = chromePrefs.topRightOrder.map { item ->
                        if (item.isSupportedOnAndroid) reordered[idx++] else item
                    }
                    onChromePrefsChange(chromePrefs.copy(topRightOrder = merged).normalized())
                },
            ) { action, _, dragHandleModifier ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = action.iconVector(),
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(action.labelRes()),
                        fontSize = 14.5.sp,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    ResourceDragHandle(modifier = dragHandleModifier)
                }
            }
            SectionFooter(stringResource(R.string.reader_toolbar_top_right_footer))
        }

        // 2. Bottom bar buttons
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            SectionCaption(stringResource(R.string.reader_toolbar_bottom_tabs))
            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                visibleBottomTabs.forEachIndexed { index, tab ->
                    if (index > 0) BookdockInsetDivider(startIndent = 46.dp)
                    val isVisible = tab !in chromePrefs.hiddenBottomTabs
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = tab.iconVector(),
                            contentDescription = null,
                            tint = if (isVisible) colors.ink else colors.inkSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(tab.labelRes()),
                            fontSize = 14.5.sp,
                            color = if (isVisible) colors.ink else colors.inkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        BookdockSwitch(
                            checked = isVisible,
                            onCheckedChange = { enabled ->
                                val next = chromePrefs.hiddenBottomTabs.toMutableSet()
                                if (enabled) next.remove(tab) else next.add(tab)
                                onChromePrefsChange(chromePrefs.copy(hiddenBottomTabs = next))
                            },
                        )
                    }
                }
            }
        }

        // 3. Floating controls
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            SectionCaption(stringResource(R.string.reader_toolbar_floating))
            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                ToggleSettingRow(
                    title = stringResource(R.string.reader_show_timer_pill),
                    checked = chromePrefs.showTimerPill,
                    onCheckedChange = { enabled ->
                        onChromePrefsChange(chromePrefs.copy(showTimerPill = enabled))
                    },
                )
            }
            SectionFooter(stringResource(R.string.reader_show_timer_pill_footer))
        }

        // 4. Selection toolbar actions reorder + toggle
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            SectionCaption(stringResource(R.string.reader_toolbar_selection))
            ReorderableResourceCard(
                items = visibleSelectionActions,
                keyOf = { it.rawValue },
                scrollState = scrollState,
                dividerStartIndent = 46.dp,
                onMove = { from, to ->
                    val reordered = visibleSelectionActions.toMutableList().apply {
                        add(to, removeAt(from))
                    }
                    var idx = 0
                    val merged = selectionPrefs.order.map { item ->
                        if (item.isSupportedOnAndroid) reordered[idx++] else item
                    }
                    onSelectionPrefsChange(selectionPrefs.copy(order = merged).normalized())
                },
            ) { action, _, dragHandleModifier ->
                val isVisible = action !in selectionPrefs.hidden
                val disableToggle = isVisible && visibleSelectionCount <= 1
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = action.iconVector(),
                        contentDescription = null,
                        tint = if (isVisible) colors.ink else colors.inkSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(action.labelRes()),
                        fontSize = 14.5.sp,
                        color = if (isVisible) colors.ink else colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    BookdockSwitch(
                        checked = isVisible,
                        enabled = !disableToggle,
                        onCheckedChange = { enabled ->
                            if (!enabled && visibleSelectionCount <= 1) return@BookdockSwitch
                            val next = selectionPrefs.hidden.toMutableSet()
                            if (enabled) next.remove(action) else next.add(action)
                            onSelectionPrefsChange(selectionPrefs.copy(hidden = next).normalized())
                        },
                    )
                    ResourceDragHandle(modifier = dragHandleModifier)
                }
            }
            SectionFooter(stringResource(R.string.reader_toolbar_selection_footer))
        }
    }
}

@Composable
private fun SectionCaption(text: String) {
    Text(
        text = text,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Medium,
        color = BookdockTheme.colors.inkSecondary,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun SectionFooter(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = BookdockTheme.colors.inkSecondary,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

private fun ReaderTopRightAction.labelRes(): Int = when (this) {
    ReaderTopRightAction.BOOKMARK -> R.string.reader_toolbar_action_bookmark
    ReaderTopRightAction.AUTO_READING -> R.string.reader_toolbar_action_auto_reading
    ReaderTopRightAction.TIMER -> R.string.reader_toolbar_action_timer
    ReaderTopRightAction.SPEECH -> R.string.reader_toolbar_action_speech
}

private fun ReaderTopRightAction.iconVector(): ImageVector = when (this) {
    ReaderTopRightAction.BOOKMARK -> Icons.Outlined.BookmarkBorder
    ReaderTopRightAction.AUTO_READING -> Icons.Outlined.PlayCircle
    ReaderTopRightAction.TIMER -> Icons.Outlined.Timer
    ReaderTopRightAction.SPEECH -> Icons.Outlined.GraphicEq
}

private fun ReaderOptionalBottomTab.labelRes(): Int = when (this) {
    ReaderOptionalBottomTab.NOTES -> R.string.reader_toolbar_tab_notes
    ReaderOptionalBottomTab.DATA -> R.string.reader_toolbar_tab_data
    ReaderOptionalBottomTab.AI -> R.string.reader_toolbar_tab_ai
}

private fun ReaderOptionalBottomTab.iconVector(): ImageVector = when (this) {
    ReaderOptionalBottomTab.NOTES -> Icons.Outlined.Edit
    ReaderOptionalBottomTab.DATA -> Icons.Outlined.BarChart
    ReaderOptionalBottomTab.AI -> Icons.Outlined.AutoAwesome
}

private fun ReaderSelectionAction.labelRes(): Int = when (this) {
    ReaderSelectionAction.HIGHLIGHT -> R.string.reader_toolbar_sel_highlight
    ReaderSelectionAction.NOTE -> R.string.reader_toolbar_sel_note
    ReaderSelectionAction.COPY -> R.string.reader_toolbar_sel_copy
    ReaderSelectionAction.DICTIONARY -> R.string.reader_toolbar_sel_dictionary
    ReaderSelectionAction.TRANSLATE -> R.string.reader_toolbar_sel_translate
    ReaderSelectionAction.SEARCH -> R.string.reader_toolbar_sel_search
    ReaderSelectionAction.AI -> R.string.reader_toolbar_sel_ai
    ReaderSelectionAction.SPEAK -> R.string.reader_toolbar_sel_speak
    ReaderSelectionAction.SHARE -> R.string.reader_toolbar_sel_share
    ReaderSelectionAction.REPLACE -> R.string.reader_toolbar_sel_replace
}

private fun ReaderSelectionAction.iconVector(): ImageVector = when (this) {
    ReaderSelectionAction.HIGHLIGHT -> Icons.Outlined.Edit
    ReaderSelectionAction.NOTE -> Icons.Outlined.Lightbulb
    ReaderSelectionAction.COPY -> Icons.Outlined.ContentCopy
    ReaderSelectionAction.DICTIONARY -> Icons.AutoMirrored.Outlined.MenuBook
    ReaderSelectionAction.TRANSLATE -> Icons.Outlined.Translate
    ReaderSelectionAction.SEARCH -> Icons.Outlined.Search
    ReaderSelectionAction.AI -> Icons.Outlined.AutoAwesome
    ReaderSelectionAction.SPEAK -> Icons.Outlined.GraphicEq
    ReaderSelectionAction.SHARE -> Icons.Outlined.Share
    ReaderSelectionAction.REPLACE -> Icons.Outlined.FindReplace
}
