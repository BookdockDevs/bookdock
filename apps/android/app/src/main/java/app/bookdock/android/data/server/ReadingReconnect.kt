package app.bookdock.android.data.server

import kotlinx.coroutines.delay

/** Local instances can become reachable after the default network appears, without internet validation. */
internal suspend fun retryReadingReconnect(attempt: suspend () -> Boolean) {
    for (pauseMs in listOf(600L, 1_500L, 3_000L)) {
        delay(pauseMs)
        if (!attempt()) return
    }
}
