package app.bookdock.android.ui.reader

import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ReviewDraft
import app.bookdock.android.reader.ReaderEndOfBookContext
import app.bookdock.android.ui.interactions.ReviewEditorMode
import java.io.File

/**
 * Host-owned data and writes for the shared end-of-book card.
 * The reader screen owns card state and actions; the host resolves account/book-scoped data.
 */
data class ReaderEndOfBookHost(
    val loadContext: suspend (content: ReadingContent, offline: Boolean) -> ReaderEndOfBookContext,
    val finishReading: suspend (content: ReadingContent, offline: Boolean) -> Result<Unit>,
    val saveReview: suspend (mode: ReviewEditorMode, draft: ReviewDraft) -> Result<Unit>,
    val uploadReviewImage: (suspend (String, String, String?, File, String, String) -> Result<String>)? = null,
    val cancelReviewImageDraft: (suspend (String) -> Unit)? = null,
    val loadContentImage: (suspend (String) -> ByteArray?)? = null,
)
