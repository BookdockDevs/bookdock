package app.bookdock.android.reader

import app.bookdock.android.data.server.ServerException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** One foreground run. The callbacks retain the original server and account across suspension. */
internal class AutomaticTimerClaim(
    private val scope: CoroutineScope,
    private val claim: suspend (Long) -> Boolean,
    private val release: suspend (Long) -> Unit,
    private val onDenied: () -> Unit,
) {
    private var activityAt = 0L
    private var lastRequestAt: Long? = null
    private var generation = 0L
    private var stopped = false

    fun update(now: Long, activity: Boolean) {
        if (stopped) return
        if (activity) activityAt = maxOf(now, activityAt + 1)
        if (activityAt == 0L) return
        lastRequestAt?.let { if (now - it in 0L until 10_000L) return }
        lastRequestAt = now
        val stamp = activityAt
        val request = ++generation
        scope.launch {
            val granted = try {
                claim(stamp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Offline reading keeps its measured fragments for reconciliation on upload.
                if (e !is ServerException || !e.deniesAccess) return@launch
                false
            }
            if (stopped && granted) releaseQuietly(stamp)
            else if (!stopped && request == generation && !granted) onDenied()
        }
    }

    fun stop() {
        if (stopped) return
        stopped = true
        if (activityAt > 0) releaseQuietly(activityAt)
    }

    private fun releaseQuietly(stamp: Long) {
        scope.launch {
            try {
                release(stamp)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The server expires abandoned leases.
            }
        }
    }
}
