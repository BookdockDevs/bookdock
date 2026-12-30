package app.bookdock.android.reader

import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.ReadingTimeFragment
import app.bookdock.android.model.epochMillisToIsoDate
import java.time.ZoneId
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin port of iOS `AutomaticReadingTimer.swift`.
 * Tracks foreground reading activity with a 120s idle timeout and 300s suspension grace.
 * Automatic sessions require at least 60s of effective time to settle.
 */
data class AutomaticReadingDraft(
    val revisionId: String,
    val expiresAt: Long,
    val session: ReadingSession,
) {
    val settled: ReadingSession?
        get() = session.takeIf { it.durationSeconds >= MIN_SETTLED_SECONDS }

    companion object {
        const val GRACE_MS = 300_000L
        const val MIN_SETTLED_SECONDS = 60
    }
}

class AutomaticReadingTimer(
    var draft: AutomaticReadingDraft? = null,
) {
    enum class Activity {
        INITIAL,
        CONTINUOUS,
        JUMP,
        PASSIVE,
        SYNC,
    }

    private var startedAtMs: Long? = null
    private var startedUptimeSec: Double = 0.0
    private var activityUptimeSec: Double = 0.0
    private var coverageAnchor: Double? = null

    val isRunning: Boolean
        get() = startedAtMs != null

    fun observe(
        bookId: String,
        cfi: String?,
        fraction: Double?,
        activity: Activity,
        revisionId: String,
        nowMs: Long,
        uptimeSec: Double,
        zone: ZoneId = ZoneId.systemDefault(),
    ) {
        if (fraction == null || !fraction.isFinite()) return
        val clampedFraction = fraction.coerceIn(0.0, 1.0)
        if (activity == Activity.PASSIVE || activity == Activity.SYNC) {
            if (coverageAnchor != clampedFraction) coverageAnchor = null
            return
        }
        val currentDraft = draft
        if (startedAtMs == null) {
            // Never overwrite an existing draft here: expired drafts are settled by the timer coordinator,
            // and idle-paused drafts within the grace window must resume with their accumulated time.
            val activeDraft = if (currentDraft == null || currentDraft.revisionId != revisionId) {
                val date = epochMillisToIsoDate(nowMs, zone)
                AutomaticReadingDraft(
                    revisionId = revisionId,
                    expiresAt = nowMs + AutomaticReadingDraft.GRACE_MS,
                    session = ReadingSession(
                        id = UUID.randomUUID().toString(),
                        bookId = bookId,
                        source = "auto",
                        date = date,
                        startedAt = nowMs,
                        endedAt = nowMs,
                        durationSeconds = 0,
                        timezone = zone.id,
                        revisionId = revisionId,
                        startCfi = cfi,
                        endCfi = cfi,
                        startFraction = clampedFraction,
                        endFraction = clampedFraction,
                        fragments = emptyList(),
                        coverage = emptyList(),
                        createdAtMs = nowMs,
                    ),
                )
            } else {
                currentDraft
            }
            draft = activeDraft
            startedAtMs = max(nowMs, activeDraft.session.endedAt ?: nowMs)
            startedUptimeSec = uptimeSec
        } else if (activity == Activity.CONTINUOUS) {
            val previous = coverageAnchor
            if (previous != null && previous != clampedFraction && currentDraft != null) {
                val newRange = min(previous, clampedFraction) to max(previous, clampedFraction)
                val merged = mergeIntervals(currentDraft.session.coverage + newRange)
                draft = currentDraft.copy(session = currentDraft.session.copy(coverage = merged))
            }
        }
        coverageAnchor = clampedFraction
        activityUptimeSec = uptimeSec
        draft = draft?.let { d ->
            d.copy(
                session = d.session.copy(
                    endCfi = cfi ?: d.session.endCfi,
                    endFraction = clampedFraction,
                ),
            )
        }
    }

    fun snapshot(uptimeSec: Double): AutomaticReadingDraft? {
        val current = draft ?: return null
        val activeStart = startedAtMs ?: return current
        val cappedUptime = min(uptimeSec, activityUptimeSec + IDLE_SECONDS)
        val elapsedMs = max(0.0, cappedUptime - startedUptimeSec) * 1000.0
        val previousMs = current.session.fragments.sumOf { (it.endedAt - it.startedAt).coerceAtLeast(0L) }
        val deltaMs = max(0L, min(MAX_SESSION_MS - previousMs, elapsedMs.toLong()))
        val endMs = activeStart + deltaMs
        val nextFragments = if (endMs > activeStart) {
            current.session.fragments + ReadingTimeFragment(activeStart, endMs)
        } else {
            current.session.fragments
        }
        val totalMs = previousMs + deltaMs
        val durationSeconds = (totalMs / 1000L).toInt()
        return current.copy(
            expiresAt = endMs + AutomaticReadingDraft.GRACE_MS,
            session = current.session.copy(
                endedAt = max(endMs, current.session.endedAt ?: endMs),
                durationSeconds = durationSeconds,
                fragments = nextFragments,
            ),
        )
    }

    fun pause(uptimeSec: Double): AutomaticReadingDraft? {
        draft = snapshot(uptimeSec)
        startedAtMs = null
        coverageAnchor = null
        return draft
    }

    fun pauseIfIdle(uptimeSec: Double): Boolean {
        if (isRunning && uptimeSec - activityUptimeSec >= IDLE_SECONDS) {
            pause(uptimeSec)
            return true
        }
        return false
    }

    fun reset(): ReadingSession? {
        val settled = draft?.settled
        draft = null
        startedAtMs = null
        coverageAnchor = null
        return settled
    }

    /** Swaps in a parked draft for the same or a different book without emitting a settled session. */
    fun loadDraft(next: AutomaticReadingDraft?) {
        draft = next
        startedAtMs = null
        startedUptimeSec = 0.0
        activityUptimeSec = 0.0
        coverageAnchor = null
    }

    companion object {
        const val IDLE_SECONDS = 120.0
        private const val MAX_SESSION_MS = 86_400_000L

        internal fun mergeIntervals(intervals: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
            val valid = intervals
                .filter { it.first.isFinite() && it.second.isFinite() && it.second > it.first }
                .sortedBy { it.first }
            if (valid.isEmpty()) return emptyList()
            val merged = mutableListOf<Pair<Double, Double>>()
            for (interval in valid) {
                val last = merged.lastOrNull()
                if (last != null && last.second >= interval.first) {
                    merged[merged.lastIndex] = last.first to max(last.second, interval.second)
                } else {
                    merged.add(interval)
                }
            }
            return merged
        }
    }
}
