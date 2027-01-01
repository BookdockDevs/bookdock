package app.bookdock.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.ui.theme.BookdockTheme

/**
 * Shared Edit / Done action button matching iOS `ResourceOrderEditButton`.
 */
@Composable
fun ResourceOrderEditButton(
    isEditing: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onToggle: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Text(
        text = stringResource(if (isEditing) R.string.resource_done else R.string.resource_edit),
        fontSize = 15.sp,
        fontWeight = if (isEditing) FontWeight.SemiBold else FontWeight.Medium,
        color = if (enabled) colors.ink else colors.inkTertiary,
        modifier = modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/**
 * Inline retry banner for failed resource order sync, matching iOS `ResourceOrderRetry`.
 */
@Composable
fun ResourceOrderRetryBanner(
    errorMessage: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    BookdockGroupedCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(BookdockShapeTokens.control)
                    .clickable(role = Role.Button, onClick = onRetry)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.resource_retry_order_sync),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                )
            }
            Text(
                text = errorMessage,
                fontSize = 12.5.sp,
                color = colors.inkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Owner-only sharing toggle matching iOS `ResourceSharingToggle`.
 */
@Composable
fun ResourceSharingToggle(
    isShared: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Switch) { onCheckedChange(!isShared) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.resource_share_with_members),
            fontSize = 15.sp,
            color = if (enabled) BookdockTheme.colors.ink else BookdockTheme.colors.inkTertiary,
            modifier = Modifier.weight(1f),
        )
        BookdockSwitch(
            checked = isShared,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

/**
 * Grouped section with owner sharing toggle and scope footer,
 * matching iOS `ResourceSharingSection`.
 */
@Composable
fun ResourceSharingSection(
    isShared: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BookdockGroupedCard {
            ResourceSharingToggle(
                isShared = isShared,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
            )
        }
        Text(
            text = stringResource(R.string.resource_share_with_members_footer),
            fontSize = 12.sp,
            color = BookdockTheme.colors.inkSecondary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

/**
 * Bottom batch action bar for multi-selectable reading resources,
 * matching iOS `ResourceSelectionBar` (`Features/ResourceSelectionBar.swift`).
 * Distinguishes [selectable] items from [deletable] items so read-only
 * resources can still be exported without being deleted.
 */
@Composable
fun <ID> ResourceSelectionBar(
    selection: Set<ID>,
    onSelectionChange: (Set<ID>) -> Unit,
    selectable: Set<ID>,
    modifier: Modifier = Modifier,
    deletable: Set<ID> = selectable,
    deleteMessage: (Set<ID>) -> String = { "" },
    onExport: (Set<ID>) -> Unit,
    onDelete: (Set<ID>) -> Unit,
    enabled: Boolean = true,
) {
    val colors = BookdockTheme.colors
    var confirmingDelete by remember { mutableStateOf(false) }

    LaunchedEffect(selectable) {
        val pruned = selection.intersect(selectable)
        if (pruned != selection) {
            onSelectionChange(pruned)
        }
    }

    val selected = selection.intersect(selectable)
    val removable = selected.intersect(deletable)
    val allSelected = selectable.isNotEmpty() && selected == selectable

    // Match StorageManagementScreen's full-width hairline-topped selection bar instead of a boxed card.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.groupedCanvas),
    ) {
        androidx.compose.material3.HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    if (allSelected) R.string.resource_deselect_all else R.string.resource_select_all,
                ),
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled && selectable.isNotEmpty()) colors.ink else colors.inkTertiary,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(enabled = enabled && selectable.isNotEmpty(), role = Role.Button) {
                        onSelectionChange(if (allSelected) emptySet() else selectable)
                    }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.resource_selected_count_fmt, selected.size),
                fontSize = 13.5.sp,
                color = colors.inkSecondary,
            )
            Spacer(Modifier.weight(1f))
            BookdockIconButton(
                icon = Icons.Outlined.IosShare,
                contentDescription = stringResource(R.string.resource_export),
                enabled = enabled && selected.isNotEmpty(),
                tint = colors.ink,
                iconSize = 19.dp,
                onClick = { onExport(selected) },
            )
            BookdockIconButton(
                icon = Icons.Outlined.Delete,
                contentDescription = stringResource(R.string.resource_delete),
                enabled = enabled && removable.isNotEmpty(),
                tint = colors.destructive,
                iconSize = 19.dp,
                onClick = { confirmingDelete = true },
            )
        }
    }

    if (confirmingDelete) {
        val detail = deleteMessage(removable)
        val keptCount = selected.size - removable.size
        val message = buildString {
            if (detail.isNotBlank()) append(detail)
            if (keptCount > 0) {
                if (isNotEmpty()) append('\n')
                append(stringResource(R.string.resource_keep_readonly_fmt, keptCount))
            }
        }.ifBlank { null }

        BookdockDialog(
            onDismissRequest = { confirmingDelete = false },
            title = stringResource(R.string.resource_delete_selected_title_fmt, removable.size),
            message = message,
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.resource_delete),
                destructive = true,
                onClick = {
                    confirmingDelete = false
                    onDelete(removable)
                },
            )
            BookdockInsetDivider(startIndent = 0.dp)
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { confirmingDelete = false },
            )
        }
    }
}
