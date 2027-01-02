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
    val startChapterIndex: Int? = null,
    val endChapterIndex: Int? = null,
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
            if (startChapterIndex != null && startChapterIndex >= 0) {
                put("startChapterIndex", startChapterIndex)
            }
            if (endChapterIndex != null && endChapterIndex >= 0) {
                put("endChapterIndex", endChapterIndex)
            }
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
        val startChKey = startChapterIndex?.toString() ?: "nil"
        val endChKey = endChapterIndex?.toString() ?: "nil"
        return "$date|$durationSeconds|$startAtKey|$startKey|$endKey|$startChKey|$endChKey|$finished|${replaceSessionIds.joinToString(",")}"
    }
}

data class ChapterProgressSource(
    val id: String,
    val title: String,
    val level: Int = 1,
    val startOffset: Long? = null,
    val endOffset: Long? = null,
    val wordCount: Int? = null,
)

data class ChapterProgressRange(
    val index: Int,
    val id: String,
    val title: String,
    val depth: Int,
    val startPct: Double,
    val endPct: Double,
)

/**
 * Flat chapter-to-percent ranges for manual reading record entry.
 * Prefers valid offsets (TXT) and falls back to cumulative word counts (EPUB),
 * allowing zero-word title/volume entries as zero-width points.
 */
fun buildChapterProgressRanges(chapters: List<ChapterProgressSource>): List<ChapterProgressRange>? {
    if (chapters.isEmpty()) return null
    val depths = computeChapterDepths(chapters)

    val hasOffsets = chapters.all { it.startOffset != null && it.endOffset != null }
    if (hasOffsets) {
        val totalOffset = chapters.maxOfOrNull { it.endOffset ?: 0L } ?: 0L
        val hasSpan = chapters.any { (it.endOffset ?: 0L) > (it.startOffset ?: 0L) }
        if (totalOffset > 0L && hasSpan) {
            return chapters.mapIndexed { index, ch ->
                val start = (ch.startOffset ?: 0L).coerceIn(0L, totalOffset)
                val end = (ch.endOffset ?: start).coerceIn(start, totalOffset)
                ChapterProgressRange(
                    index = index,
                    id = ch.id,
                    title = ch.title,
                    depth = depths[index],
                    startPct = start.toDouble() / totalOffset.toDouble() * 100.0,
                    endPct = end.toDouble() / totalOffset.toDouble() * 100.0,
                )
            }
        }
    }

    val counts = chapters.map { (it.wordCount ?: 0).coerceAtLeast(0) }
    val totalWords = counts.sumOf { it.toLong() }
    if (totalWords <= 0L) return null
    var acc = 0L
    return chapters.mapIndexed { index, ch ->
        val startPct = acc.toDouble() / totalWords.toDouble() * 100.0
        acc += counts[index].toLong()
        val endPct = acc.toDouble() / totalWords.toDouble() * 100.0
        ChapterProgressRange(
            index = index,
            id = ch.id,
            title = ch.title,
            depth = depths[index],
            startPct = startPct,
            endPct = endPct,
        )
    }
}

private fun computeChapterDepths(chapters: List<ChapterProgressSource>): IntArray {
    val depths = IntArray(chapters.size)
    val stack = ArrayDeque<Int>()
    for (index in chapters.indices) {
        val level = chapters[index].level
        while (stack.isNotEmpty() && chapters[stack.last()].level >= level) {
            stack.removeLast()
        }
        depths[index] = if (stack.isEmpty()) 0 else depths[stack.last()] + 1
        stack.addLast(index)
    }
    return depths
}

fun chapterIndexAtPercent(ranges: List<ChapterProgressRange>?, percent: Double): Int? {
    if (ranges.isNullOrEmpty() || !percent.isFinite()) return null
    val pct = percent.coerceIn(0.0, 100.0)
    for (r in ranges) {
        if (pct >= r.startPct && pct < r.endPct) return r.index
    }
    return ranges.last().index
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
