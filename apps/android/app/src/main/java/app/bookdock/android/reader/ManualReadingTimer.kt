package app.bookdock.android.reader

import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.epochMillisToIsoDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * Formats elapsed reading time as `mm:ss`, switching to `H:mm:ss` once reaching an hour.
 * Mirrors iOS `ReaderTimerPill.formattedClock`.
 */
fun formatTimerClock(totalSeconds: Int): String {
    val clamped = max(0, totalSeconds)
    val hours = clamped / 3600
    val minutes = (clamped % 3600) / 60
    val seconds = clamped % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

data class ManualTimerAnchor(
    val cfi: String?,
    val fraction: Double?,
)

/**
 * Pure monotonic state machine for foreground manual reading timing.
 * Mirrors iOS `ReadingScreen+TimerAndSpeech.swift` (`startTimer`, `toggleManualTimerPause`, `stopTimer`).
 */
data class ManualReadingTimerState(
    val startedAtMs: Long,
    val startUptimeMs: Long?,
    val accumulatedMs: Long = 0L,
    val isPaused: Boolean = false,
    val timeZone: ZoneId = ZoneId.systemDefault(),
    val startAnchor: ManualTimerAnchor? = null,
    val revisionId: String? = null,
    val bookId: String,
    val claimActivityAt: Long = startedAtMs,
) {
    val accumulatedSeconds: Int
        get() = (accumulatedMs / 1000L).toInt()

    fun elapsedMs(nowUptimeMs: Long): Long {
        var total = accumulatedMs
        if (!isPaused && startUptimeMs != null) {
            total += max(0L, nowUptimeMs - startUptimeMs)
        }
        return min(MAX_DURATION_MS, max(0L, total))
    }

    fun elapsedSeconds(nowUptimeMs: Long): Int = (elapsedMs(nowUptimeMs) / 1000L).toInt()

    fun togglePause(nowUptimeMs: Long, nowWallMs: Long): ManualReadingTimerState {
        return if (isPaused) {
            copy(
                isPaused = false,
                startUptimeMs = nowUptimeMs,
                startedAtMs = nowWallMs - accumulatedMs,
            )
        } else {
            val nextAccumulated = elapsedMs(nowUptimeMs)
            copy(
                isPaused = true,
                startUptimeMs = null,
                accumulatedMs = nextAccumulated,
            )
        }
    }

    fun clearStartAnchor(): ManualReadingTimerState =
        if (startAnchor == null) this else copy(startAnchor = null)

    /**
     * Converts this running/paused timer into a confirmable [ReadingSession],
     * or returns `null` when less than 1 full second elapsed.
     */
    fun finish(
        nowUptimeMs: Long,
        endAnchor: ManualTimerAnchor?,
        sessionId: String = UUID.randomUUID().toString(),
    ): ReadingSession? {
        val seconds = elapsedSeconds(nowUptimeMs)
        if (seconds <= 0) return null
        val start = startedAtMs
        val fromFraction = startAnchor?.fraction?.takeIf { it.isFinite() }
        val toFraction = endAnchor?.fraction?.takeIf { it.isFinite() }
        val ordered = fromFraction != null && toFraction != null && fromFraction <= toFraction
        return ReadingSession(
            id = sessionId,
            bookId = bookId,
            source = "manual",
            date = epochMillisToIsoDate(start, timeZone),
            startedAt = start,
            endedAt = start + seconds * 1000L,
            durationSeconds = seconds,
            timezone = timeZone.id,
            revisionId = revisionId,
            startCfi = if (ordered) startAnchor?.cfi else null,
            endCfi = if (ordered) endAnchor?.cfi else null,
            startFraction = if (ordered) fromFraction else null,
            endFraction = if (ordered) toFraction else null,
            createdAtMs = start,
        )
    }

    companion object {
        const val MAX_DURATION_SECONDS = 86_400
        const val MAX_DURATION_MS = MAX_DURATION_SECONDS * 1000L

        fun isUnchangedFrom(candidate: ReadingSession, original: ReadingSession): Boolean =
            candidate.date == original.date &&
                candidate.startedAt == original.startedAt &&
                candidate.endedAt == original.endedAt &&
                candidate.durationSeconds == original.durationSeconds &&
                candidate.timezone == original.timezone &&
                candidate.startFraction == original.startFraction &&
                candidate.endFraction == original.endFraction
    }
}
