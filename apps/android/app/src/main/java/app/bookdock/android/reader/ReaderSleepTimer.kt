package app.bookdock.android.reader

import app.bookdock.android.model.SleepTimerMode
import app.bookdock.android.model.SleepTimerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Shared sleep timer for reader audio playback (TTS and EPUB Media Overlays).
 * Supports fixed-minute / custom countdowns and end-of-chapter stop.
 */
class ReaderSleepTimer(
    private val scope: CoroutineScope,
    private val onExpired: () -> Unit,
) {
    private val _state = MutableStateFlow(SleepTimerState())
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private var tickJob: Job? = null

    fun setMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(1, 720)
        tickJob?.cancel()
        _state.value = SleepTimerState(
            mode = SleepTimerMode.MINUTES,
            remainingSeconds = clamped * 60,
            totalMinutes = clamped,
        )
        tickJob = scope.launch {
            while (isActive) {
                delay(1_000L)
                val current = _state.value
                if (current.mode != SleepTimerMode.MINUTES) break
                val next = current.remainingSeconds - 1
                if (next <= 0) {
                    _state.value = SleepTimerState()
                    onExpired()
                    break
                } else {
                    _state.value = current.copy(remainingSeconds = next)
                }
            }
        }
    }

    fun setChapters(count: Int) {
        val clamped = count.coerceIn(1, 20)
        tickJob?.cancel()
        tickJob = null
        _state.value = SleepTimerState(
            mode = SleepTimerMode.END_OF_CHAPTER,
            remainingSeconds = 0,
            totalMinutes = 0,
            remainingChapters = clamped,
            totalChapters = clamped,
        )
    }

    fun setEndOfChapter() = setChapters(1)

    fun cancel() {
        tickJob?.cancel()
        tickJob = null
        _state.value = SleepTimerState()
    }

    /**
     * Called when playback reaches a chapter/section boundary.
     * Returns true if the timer triggered and paused playback.
     */
    fun onChapterBoundaryReached(): Boolean {
        val current = _state.value
        if (current.mode != SleepTimerMode.END_OF_CHAPTER) return false
        val nextRemaining = current.remainingChapters - 1
        if (nextRemaining <= 0) {
            cancel()
            onExpired()
            return true
        }
        _state.value = current.copy(remainingChapters = nextRemaining)
        return false
    }
}

/**
 * Formats system media control metadata using chapter/track as primary title
 * and `Author - Book Title` as artist subtitle, matching mobile media conventions.
 */
internal fun formatSystemMediaLabels(
    chapterOrTrack: String?,
    bookTitle: String?,
    author: String?,
    fallbackTitle: String,
): Pair<String, String> {
    val cleanChapter = chapterOrTrack?.trim().orEmpty()
    val cleanBook = bookTitle?.trim().orEmpty()
    val cleanAuthor = author?.trim().orEmpty()

    return if (cleanChapter.isNotEmpty()) {
        val subtitle = when {
            cleanAuthor.isNotEmpty() && cleanBook.isNotEmpty() -> "$cleanAuthor - $cleanBook"
            cleanBook.isNotEmpty() -> cleanBook
            cleanAuthor.isNotEmpty() -> cleanAuthor
            else -> "BookDock"
        }
        cleanChapter to subtitle
    } else {
        val primary = cleanBook.ifEmpty { fallbackTitle }
        val subtitle = cleanAuthor.ifEmpty { "BookDock" }
        primary to subtitle
    }
}

internal fun formatMediaClock(seconds: Double): String {
    if (!seconds.isFinite() || seconds < 0.0) return "00:00"
    val total = seconds.toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        "%d:%02d:%02d".format(h, m, s)
    } else {
        "%02d:%02d".format(m, s)
    }
}

internal fun formatSleepCountdown(remainingSeconds: Int): String {
    val safe = remainingSeconds.coerceAtLeast(0)
    val m = safe / 60
    val s = safe % 60
    return "%02d:%02d".format(m, s)
}
