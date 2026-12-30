package app.bookdock.android.ui.archive

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveSummaryCard
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.ReorderableResourceCard
import app.bookdock.android.ui.components.ResourceDragHandle
import app.bookdock.android.ui.library.BookDetailSheetHeader
import app.bookdock.android.ui.theme.BookdockTheme

@StringRes
internal fun ArchiveSummaryCard.labelRes(): Int = when (this) {
    ArchiveSummaryCard.DURATION -> R.string.archive_metric_duration
    ArchiveSummaryCard.DAYS -> R.string.archive_metric_days
    ArchiveSummaryCard.WORDS -> R.string.archive_card_words
    ArchiveSummaryCard.BOOKS -> R.string.archive_metric_books
    ArchiveSummaryCard.AVERAGE -> R.string.archive_card_average
    ArchiveSummaryCard.PEAK -> R.string.archive_card_peak
    ArchiveSummaryCard.STREAK -> R.string.archive_card_streak
    ArchiveSummaryCard.FINISHED -> R.string.archive_card_finished
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun SummaryCardEditorSheet(
    order: List<ArchiveSummaryCard>,
    enabled: Set<ArchiveSummaryCard>,
    onSave: (order: List<ArchiveSummaryCard>, enabled: Set<ArchiveSummaryCard>) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    ArchiveOrderSheet(
        title = stringResource(R.string.archive_edit_cards),
        items = order, label = { stringResource(it.labelRes()) }, enabled = enabled,
        onMove = { onSave(it, enabled) },
        onToggle = { card, checked -> onSave(order, if (checked) enabled + card else enabled - card) },
        onReset = onReset, onDismiss = onDismiss,
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun <T : Enum<T>> ArchiveOrderSheet(
    title: String,
    items: List<T>,
    label: @Composable (T) -> String,
    enabled: Set<T>,
    onMove: (List<T>) -> Unit,
    onToggle: (T, Boolean) -> Unit,
    onDismiss: () -> Unit,
    onReset: (() -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    val scroll = rememberScrollState()
    BookdockSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            BookDetailSheetHeader(title = title, trailingText = stringResource(R.string.action_done), onTrailingClick = onDismiss)
            Column(Modifier.verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ReorderableResourceCard(
                    items = items, keyOf = { it.name }, scrollState = scroll, dividerStartIndent = 16.dp,
                    onMove = { from, to ->
                        if (from != to && from in items.indices && to in items.indices) {
                            onMove(items.toMutableList().apply { add(to, removeAt(from)) })
                        }
                    },
                ) { item, _, handle ->
                    val text = label(item)
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(text, fontSize = 15.sp, color = colors.ink, modifier = Modifier.weight(1f))
                        BookdockSwitch(checked = item in enabled, enabled = item !in enabled || enabled.size > 1,
                            onCheckedChange = { onToggle(item, it) })
                        ResourceDragHandle(handle, text)
                    }
                }
                if (onReset != null) BookdockGroupedCard {
                    Text(
                        stringResource(R.string.archive_restore_defaults), color = colors.ink, fontSize = 15.sp,
                        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onReset).padding(14.dp),
                    )
                }
            }
        }
    }
}
