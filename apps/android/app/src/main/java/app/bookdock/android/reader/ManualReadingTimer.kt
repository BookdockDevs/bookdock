package app.bookdock.android.reader

import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.ReadingTimeFragment
import app.bookdock.android.model.decodeFragmentsJson
import app.bookdock.android.model.epochMillisToIsoDate
import org.json.JSONArray
import org.json.JSONObject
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
 * Pure monotonic state machine for manual reading timing.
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
    val id: String = UUID.randomUUID().toString(),
    val segmentStartMs: Long = startedAtMs,
    val fragments: List<ReadingTimeFragment> = emptyList(),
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
                segmentStartMs = max(nowWallMs, fragments.lastOrNull()?.endedAt ?: startedAtMs),
            )
        } else {
            val nextAccumulated = elapsedMs(nowUptimeMs)
            copy(
                isPaused = true,
                startUptimeMs = null,
                accumulatedMs = nextAccumulated,
                fragments = measuredFragments(nextAccumulated),
            )
        }
    }

    private fun measuredFragments(totalMs: Long): List<ReadingTimeFragment> {
        val delta = totalMs - accumulatedMs
        return if (delta <= 0L) fragments else fragments + ReadingTimeFragment(segmentStartMs, segmentStartMs + delta)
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
        sessionId: String = id,
    ): ReadingSession? {
        val seconds = elapsedSeconds(nowUptimeMs)
        if (seconds <= 0) return null
        val measured = measuredFragments(elapsedMs(nowUptimeMs))
        val start = measured.firstOrNull()?.startedAt ?: startedAtMs
        val fromFraction = startAnchor?.fraction?.takeIf { it.isFinite() }
        val toFraction = endAnchor?.fraction?.takeIf { it.isFinite() }
        val ordered = fromFraction != null && toFraction != null && fromFraction <= toFraction
        return ReadingSession(
            id = sessionId,
            bookId = bookId,
            source = "manual",
            date = epochMillisToIsoDate(start, timeZone),
            startedAt = start,
            endedAt = measured.lastOrNull()?.endedAt ?: (start + seconds * 1000L),
            fragments = measured,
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

/** A missing deadline means explicit pause. Never persist a boot-relative clock. */
data class ManualTimerDraft(
    val key: String,
    val userId: String?,
    val scopeKey: String?,
    val timer: ManualReadingTimerState,
    val end: ManualTimerAnchor,
    val expiresAt: Long?,
) {
    // A sleeping device can delay checkpoints past the grace deadline while the live timer still owns it.
    fun shouldSettle(now: Long, activeTimerId: String?): Boolean =
        expiresAt != null && now >= expiresAt && timer.id != activeTimerId

    fun restore(now: Long, uptime: Long): ManualReadingTimerState? = when {
        expiresAt == null -> timer
        now >= expiresAt -> null
        else -> timer.togglePause(uptime, now)
    }

    fun toJson() = JSONObject().apply {
        put("key", key)
        put("user", userId)
        put("scope", scopeKey)
        put("id", timer.id)
        put("book", timer.bookId)
        put("revision", timer.revisionId)
        put("start", timer.startedAtMs)
        put("elapsed", timer.accumulatedMs)
        put("fragments", JSONArray().apply { timer.fragments.forEach { put(it.toJson()) } })
        put("zone", timer.timeZone.id)
        put("from", timer.startAnchor?.fraction)
        put("fromCfi", timer.startAnchor?.cfi)
        put("to", end.fraction)
        put("toCfi", end.cfi)
        put("expires", expiresAt)
    }

    companion object {
        fun capture(
            content: ReadingContent, timer: ManualReadingTimerState, end: ManualTimerAnchor,
            now: Long, uptime: Long, graceMinutes: Int,
        ): ManualTimerDraft {
            val account = (content as? ReadingContent.Server)?.account
            return ManualTimerDraft(
                content.bookKey, account?.userId, account?.scopeKey,
                if (timer.isPaused) timer else timer.togglePause(uptime, now), end,
                if (timer.isPaused) null else now + graceMinutes * 60_000L,
            )
        }

        fun fromJson(json: JSONObject): ManualTimerDraft = with(json) {
            fun optional(key: String) = if (isNull(key)) null else getString(key)
            fun anchor(key: String) = ManualTimerAnchor(optional(key + "Cfi"), optDouble(key).takeIf { it.isFinite() })
            ManualTimerDraft(
                getString("key"), optional("user"), optional("scope"),
                ManualReadingTimerState(
                    startedAtMs = getLong("start"), startUptimeMs = null,
                    accumulatedMs = getLong("elapsed"), isPaused = true,
                    fragments = decodeFragmentsJson(getJSONArray("fragments").toString()),
                    timeZone = ZoneId.of(getString("zone")), startAnchor = anchor("from"),
                    revisionId = getString("revision"), bookId = getString("book"), id = getString("id"),
                ),
                anchor("to"), if (isNull("expires")) null else getLong("expires"),
            )
        }
    }
}
