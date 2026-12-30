package app.bookdock.android.model

import app.bookdock.android.data.server.ServerException
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToLong

data class ReadingRecordConflictDetails(
    val conflictingSessionIds: List<String>,
    val hasUnreplaceableConflicts: Boolean,
)

class ArchiveTimeConflictException(
    val details: ReadingRecordConflictDetails,
) : IllegalStateException("Reading session overlaps an existing record")

/**
 * Shared input model for retroactive session creation, editing, and manual timer confirmation.
 * Mirrors iOS `ArchiveTimeInput`.
 */
data class ArchiveTimeInput(
    val date: String,
    val durationSeconds: Int,
    val startedAt: Long? = null,
    val timezone: String = ZoneId.systemDefault().id,
    val replaceSessionIds: List<String> = emptyList(),
    val startFraction: Double? = null,
    val endFraction: Double? = null,
    val finished: Boolean = false,
) {
    fun validate(): Boolean {
        if (durationSeconds !in 1..86_400) return false
        val zone = runCatching { ZoneId.of(timezone) }.getOrNull() ?: return false
        val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: return false
        if (day.toString() != date) return false
        if (startedAt != null) {
            if (startedAt <= 0L || startedAt >= Long.MAX_VALUE - 86_400_001L) return false
            val startDate = Instant.ofEpochMilli(startedAt).atZone(zone).toLocalDate().toString()
            if (startDate != date) return false
        }
        if ((startFraction == null) != (endFraction == null)) return false
        if (startFraction != null && (!startFraction.isFinite() || startFraction !in 0.0..1.0)) return false
        if (endFraction != null && (!endFraction.isFinite() || endFraction !in 0.0..1.0)) return false
        if (startFraction != null && endFraction != null && endFraction < startFraction) return false
        return true
    }

    fun toJsonPayload(includeFinished: Boolean = true): JSONObject {
        require(validate()) { "Invalid archive time input" }
        return JSONObject().apply {
            put("date", date)
            put("durationSeconds", durationSeconds)
            put("timezone", timezone)
            if (startedAt != null) {
                put("startedAt", startedAt)
                put("endedAt", startedAt + durationSeconds * 1000L)
                put("continuous", true)
            } else {
                put("startedAt", JSONObject.NULL)
            }
            put("startFraction", startFraction ?: JSONObject.NULL)
            put("endFraction", endFraction ?: JSONObject.NULL)
            if (includeFinished && finished) {
                put("finished", true)
            }
            if (includeFinished && replaceSessionIds.isNotEmpty()) {
                put("replaceSessionIds", JSONArray(replaceSessionIds))
            }
        }
    }

    fun toSession(
        id: String,
        bookId: String,
        revisionId: String?,
        source: String = "retroactive",
        startCfi: String? = null,
        endCfi: String? = null,
        createdAtMs: Long = System.currentTimeMillis(),
    ): ReadingSession {
        val endedAt = startedAt?.plus(durationSeconds * 1000L)
        val fragments = if (startedAt != null && endedAt != null && endedAt > startedAt) {
            listOf(ReadingTimeFragment(startedAt, endedAt))
        } else {
            emptyList()
        }
        val coverage = if (startFraction != null && endFraction != null) {
            listOf(startFraction to endFraction)
        } else {
            emptyList()
        }
        return ReadingSession(
            id = id,
            bookId = bookId,
            source = source,
            date = date,
            startedAt = startedAt,
            endedAt = endedAt,
            durationSeconds = durationSeconds,
            timezone = timezone,
            revisionId = revisionId,
            startCfi = startCfi,
            endCfi = endCfi,
            startFraction = startFraction,
            endFraction = endFraction,
            fragments = fragments,
            coverage = coverage,
            createdAtMs = createdAtMs,
        )
    }

    fun submissionFingerprint(): String {
        val startKey = startFraction?.let { String.format(Locale.US, "%.6f", it) } ?: "nil"
        val endKey = endFraction?.let { String.format(Locale.US, "%.6f", it) } ?: "nil"
        val startAtKey = startedAt?.toString() ?: "nil"
        return "$date|$durationSeconds|$startAtKey|$startKey|$endKey|$finished|${replaceSessionIds.joinToString(",")}"
    }
}

sealed interface ProgressRangeParseResult {
    data class Valid(val startFraction: Double?, val endFraction: Double?) : ProgressRangeParseResult
    data object MissingBound : ProgressRangeParseResult
    data object OutOfRange : ProgressRangeParseResult
    data object EndBeforeStart : ProgressRangeParseResult
}

fun parseFractionPercentRange(startRaw: String, endRaw: String): ProgressRangeParseResult {
    val s = startRaw.trim()
    val e = endRaw.trim()
    if (s.isEmpty() && e.isEmpty()) return ProgressRangeParseResult.Valid(null, null)
    if (s.isEmpty() || e.isEmpty()) return ProgressRangeParseResult.MissingBound
    val startPct = s.toDoubleOrNull()
    val endPct = e.toDoubleOrNull()
    if (startPct == null || endPct == null || !startPct.isFinite() || !endPct.isFinite()) {
        return ProgressRangeParseResult.OutOfRange
    }
    if (startPct !in 0.0..100.0 || endPct !in 0.0..100.0) {
        return ProgressRangeParseResult.OutOfRange
    }
    if (endPct < startPct) {
        return ProgressRangeParseResult.EndBeforeStart
    }
    return ProgressRangeParseResult.Valid(startPct / 100.0, endPct / 100.0)
}

fun formatFractionPercent(fraction: Double?): String {
    if (fraction == null || !fraction.isFinite()) return ""
    val pct = (fraction * 100.0).coerceIn(0.0, 100.0)
    val rounded = (pct * 100.0).roundToLong() / 100.0
    if (rounded == Math.rint(rounded)) {
        return rounded.toLong().toString()
    }
    return String.format(Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')
}

fun sessionIntervalFragments(session: ReadingSession): List<ReadingTimeFragment> {
    if (session.fragments.isNotEmpty()) {
        return session.fragments.filter { it.endedAt > it.startedAt }
    }
    val start = session.startedAt
    val end = session.endedAt
    if (start != null && end != null && end > start) {
        return listOf(ReadingTimeFragment(start, end))
    }
    return emptyList()
}

fun intervalsOverlap(
    first: List<ReadingTimeFragment>,
    second: List<ReadingTimeFragment>,
): Boolean = first.any { a ->
    second.any { b -> a.startedAt < b.endedAt && a.endedAt > b.startedAt }
}

fun extractReadingConflictDetails(error: Throwable?): ReadingRecordConflictDetails? {
    if (error is ArchiveTimeConflictException) return error.details
    if (error is ServerException.Api && error.details != null) {
        val details = error.details
        val hasKey = details.has("conflictingSessionIds") || details.has("hasUnreplaceableConflicts")
        if (!hasKey) return null
        val ids = mutableListOf<String>()
        val arr = details.optJSONArray("conflictingSessionIds")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val id = arr.optString(i)
                if (id.isNotBlank()) ids.add(id)
            }
        }
        return ReadingRecordConflictDetails(
            conflictingSessionIds = ids,
            hasUnreplaceableConflicts = details.optBoolean("hasUnreplaceableConflicts", false),
        )
    }
    return null
}
