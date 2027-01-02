package app.bookdock.android.ui.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.bookdock.android.R
import app.bookdock.android.ui.components.BookdockImageViewerDialog
import app.bookdock.android.ui.components.ReaderImageExportUtils
import java.io.File

@Composable
fun BookCoverViewerDialog(
    title: String,
    coverBytes: ByteArray,
    onExportCover: suspend () -> Pair<File, String>?,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BookdockImageViewerDialog(
        imageBytes = coverBytes,
        contentDescription = title,
        saveButtonLabel = stringResource(R.string.cover_save),
        savedToastMessage = stringResource(R.string.cover_saved),
        saveFailedToastMessage = stringResource(R.string.cover_save_failed),
        onExportImage = onExportCover,
        onShowToast = onShowToast,
        onDismiss = onDismiss,
    )
}

internal fun detectImageMimeType(bytes: ByteArray): String =
    ReaderImageExportUtils.detectImageMimeType(bytes)

internal fun detectImageExtension(bytes: ByteArray): String =
    ReaderImageExportUtils.fileExtension(ReaderImageExportUtils.detectImageMimeType(bytes))
