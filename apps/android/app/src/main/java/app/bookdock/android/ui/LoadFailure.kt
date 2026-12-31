package app.bookdock.android.ui

import android.content.Context
import app.bookdock.android.R
import app.bookdock.android.data.server.ServerException
import kotlinx.coroutines.CancellationException

// Never surface transport exceptions, protocol identifiers or untrusted server messages in a load state.
internal fun Context.loadFailureMessage(error: Throwable, fallback: Int = R.string.load_failed_title): String {
    if (error is CancellationException) throw error
    return getString(when {
        error is ServerException.Transport -> R.string.error_network
        error is ServerException.Api && error.isUnauthorized -> R.string.error_unauthorized
        error is ServerException.Api && error.httpStatus == 403 -> R.string.error_forbidden
        error is ServerException.Api && error.code == "BOOK_NOT_FOUND" -> R.string.error_book_not_found
        else -> fallback
    })
}
