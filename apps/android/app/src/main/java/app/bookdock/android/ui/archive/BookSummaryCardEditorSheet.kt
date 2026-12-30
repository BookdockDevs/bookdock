package app.bookdock.android.ui.archive

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.bookdock.android.R
import app.bookdock.android.model.BookSummaryCard

@StringRes
internal fun BookSummaryCard.labelRes(): Int = when (this) {
    BookSummaryCard.DURATION -> R.string.archive_metric_duration
    BookSummaryCard.DAYS -> R.string.archive_metric_days
    BookSummaryCard.AVERAGE -> R.string.archive_card_average
    BookSummaryCard.PEAK -> R.string.archive_card_peak
    BookSummaryCard.WORDS -> R.string.archive_card_words
    BookSummaryCard.STREAK -> R.string.archive_card_streak
    BookSummaryCard.REMAINING -> R.string.archive_book_card_remaining
    BookSummaryCard.STARTED -> R.string.archive_book_card_started
    BookSummaryCard.PACE -> R.string.archive_book_card_pace
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun BookSummaryCardEditorSheet(
    order: List<BookSummaryCard>,
    enabled: Set<BookSummaryCard>,
    onSave: (order: List<BookSummaryCard>, enabled: Set<BookSummaryCard>) -> Unit,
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
