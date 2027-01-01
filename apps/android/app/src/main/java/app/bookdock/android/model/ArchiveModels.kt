package app.bookdock.android.model

import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Editorial accent palette aligned with iOS ArchiveTheme.
 */
object ArchiveTheme {
    fun actionBlue(isDark: Boolean): Color = if (isDark) Color(0xFF0A84FF) else Color(0xFF007AFF)
    fun startTeal(isDark: Boolean): Color = if (isDark) Color(0xFF40C8E0) else Color(0xFF30B0C7)
    fun endOrange(isDark: Boolean): Color = if (isDark) Color(0xFFFF9F0A) else Color(0xFFFF9500)
    fun chartAccent(isDark: Boolean): Color = if (isDark) Color(0xFF61B39C) else Color(0xFF307A69)
    fun amberAccent(isDark: Boolean): Color = if (isDark) Color(0xFFE3AB5C) else Color(0xFFC27D29)
    fun indigoAccent(isDark: Boolean): Color = if (isDark) Color(0xFF85A1E0) else Color(0xFF4F6BA8)
    fun plumAccent(isDark: Boolean): Color = if (isDark) Color(0xFFBA8FD1) else Color(0xFF855C9C)
}


enum class ArchiveStatsRange(val value: String) {
    WEEK("week"),
    MONTH("month"),
    YEAR("year"),
    ALL("all");

    companion object {
        fun fromValue(raw: String?): ArchiveStatsRange =
            entries.firstOrNull { it.value == raw } ?: WEEK
    }
}

enum class ArchiveModule(val value: String) {
    GOALS("goals"),
    READING_NOW("readingNow"),
    SUMMARY("summary"),
    BOOKS("books");

    companion object {
        val defaultOrder: List<ArchiveModule> = listOf(GOALS, READING_NOW, SUMMARY, BOOKS)
        fun fromValue(raw: String): ArchiveModule? = entries.firstOrNull { it.value == raw }
    }
}

data class ReadingTimeFragment(
    val startedAt: Long,
    val endedAt: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("startedAt", startedAt)
        .put("endedAt", endedAt)

    companion object {
        fun fromJson(obj: JSONObject): ReadingTimeFragment? {
            val start = obj.optLong("startedAt", -1L)
            val end = obj.optLong("endedAt", -1L)
            if (start <= 0L || end <= start) return null
            return ReadingTimeFragment(start, end)
        }
    }
}

data class ReadingSession(
    val id: String,
    val bookId: String,
    val source: String = "retroactive",
    val date: String,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val durationSeconds: Int,
    val timezone: String = ZoneId.systemDefault().id,
    val revisionId: String? = null,
    val startCfi: String? = null,
    val endCfi: String? = null,
    val startFraction: Double? = null,
    val endFraction: Double? = null,
    val fragments: List<ReadingTimeFragment> = emptyList(),
    val coverage: List<Pair<Double, Double>> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    /** Matches iOS `ArchiveCommands.editTime`: auto sessions and untimed legacy sessions are read-only. */
    val isEditable: Boolean
        get() = source != "auto" && (source != "legacy" || endedAt != null)

    /**
     * Splits this session into (date, hourOrNull, durationSeconds) buckets using its recorded timezone.
     * Untimed retroactive entries keep their declared date with a null hour.
     */
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("bookId", bookId)
        put("source", source)
        put("date", date)
        put("startedAt", startedAt ?: JSONObject.NULL)
        put("endedAt", endedAt ?: JSONObject.NULL)
        put("durationSeconds", durationSeconds)
        put("timezone", timezone)
        put("revisionId", revisionId ?: JSONObject.NULL)
        put("startCfi", startCfi ?: JSONObject.NULL)
        put("endCfi", endCfi ?: JSONObject.NULL)
        put("startFraction", startFraction ?: JSONObject.NULL)
        put("endFraction", endFraction ?: JSONObject.NULL)
        put("fragments", JSONArray(encodeFragmentsJson(fragments)))
        put("coverage", JSONArray(encodeCoverageJson(coverage)))
        put("createdAtMs", createdAtMs)
    }

    fun buckets(): List<ReadingTimeBucket> {
        if (durationSeconds <= 0) return emptyList()
        val zone = runCatching { ZoneId.of(timezone) }.getOrElse { ZoneId.systemDefault() }
        val activeFragments = when {
            fragments.isNotEmpty() -> fragments
            startedAt != null && endedAt != null && endedAt > startedAt -> listOf(ReadingTimeFragment(startedAt, endedAt))
            startedAt != null -> listOf(ReadingTimeFragment(startedAt, startedAt + durationSeconds * 1000L))
            else -> return listOf(ReadingTimeBucket(date = date, hour = null, durationSeconds = durationSeconds))
        }
        val map = linkedMapOf<Pair<String, Int>, Long>()
        for (fragment in activeFragments) {
            var cursor = fragment.startedAt
            val end = fragment.endedAt
            while (cursor < end) {
                val zdt = Instant.ofEpochMilli(cursor).atZone(zone)
                val nextHourStart = zdt
                    .withMinute(0)
                    .withSecond(0)
                    .withNano(0)
                    .plusHours(1)
                    .toInstant()
                    .toEpochMilli()
                val sliceEnd = min(end, nextHourStart)
                if (sliceEnd <= cursor) break
                val day = zdt.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
                val hour = zdt.hour
                val key = day to hour
                map[key] = (map[key] ?: 0L) + (sliceEnd - cursor)
                cursor = sliceEnd
            }
        }
        if (map.isEmpty()) {
            return listOf(ReadingTimeBucket(date = date, hour = null, durationSeconds = durationSeconds))
        }
        val totalMs = map.values.sum().coerceAtLeast(1L)
        val raw = map.entries.map { (key, ms) ->
            val secs = ((ms.toDouble() / totalMs.toDouble()) * durationSeconds).toInt()
            Triple(key.first, key.second, secs)
        }.toMutableList()
        var remainder = durationSeconds - raw.sumOf { it.third }
        var idx = 0
        while (remainder > 0 && raw.isNotEmpty()) {
            val item = raw[idx % raw.size]
            raw[idx % raw.size] = item.copy(third = item.third + 1)
            remainder--
            idx++
        }
        return raw.filter { it.third > 0 }.map { ReadingTimeBucket(it.first, it.second, it.third) }
    }
}

data class ReadingTimeBucket(
    val date: String,
    val hour: Int?,
    val durationSeconds: Int,
)

private fun optNullableLong(obj: JSONObject, key: String): Long? =
    if (obj.has(key) && !obj.isNull(key)) obj.optLong(key) else null

private fun optNullableDouble(obj: JSONObject, key: String): Double? =
    if (obj.has(key) && !obj.isNull(key)) obj.optDouble(key).takeIf { it.isFinite() } else null

fun decodeReadingSessionJson(obj: JSONObject): ReadingSession? {
    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
    val bookId = obj.optString("bookId").takeIf { it.isNotBlank() } ?: return null
    val date = obj.optString("date").takeIf { it.isNotBlank() } ?: return null
    return ReadingSession(
        id = id,
        bookId = bookId,
        source = obj.optString("source", "auto"),
        date = date,
        startedAt = optNullableLong(obj, "startedAt"),
        endedAt = optNullableLong(obj, "endedAt"),
        durationSeconds = obj.optInt("durationSeconds", 0),
        timezone = obj.optString("timezone").takeIf { it.isNotBlank() } ?: ZoneId.systemDefault().id,
        revisionId = obj.optString("revisionId").takeIf { !obj.isNull("revisionId") && it.isNotBlank() },
        startCfi = obj.optString("startCfi").takeIf { !obj.isNull("startCfi") && it.isNotBlank() },
        endCfi = obj.optString("endCfi").takeIf { !obj.isNull("endCfi") && it.isNotBlank() },
        startFraction = optNullableDouble(obj, "startFraction"),
        endFraction = optNullableDouble(obj, "endFraction"),
        fragments = decodeFragmentsJson(obj.optJSONArray("fragments")?.toString()),
        coverage = decodeCoverageJson(obj.optJSONArray("coverage")?.toString()),
        createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
    )
}

data class ReadingCompletion(
    val id: String,
    val bookId: String,
    val completedAt: Long,
    val createdAt: Long = System.currentTimeMillis(),
) {
    fun isSameDay(timestamp: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean =
        epochMillisToIsoDate(completedAt, zone) == epochMillisToIsoDate(timestamp, zone)
}

/**
 * Canonical ReadingGoalsConfig shared with the server `readingGoals` settings object and iOS.
 * Duration targets are stored in minutes; `yearlyBooks` is not year-bound and stays active until changed.
 */
data class ReadingGoals(
    val dailyMinutes: Int? = null,
    val weeklyMinutes: Int? = null,
    val yearlyBooks: Int? = null,
) {
    val dailySeconds: Int?
        get() = dailyMinutes?.takeIf { it > 0 }?.times(60)

    val weeklySeconds: Int?
        get() = weeklyMinutes?.takeIf { it > 0 }?.times(60)

    val activeYearlyBooks: Int?
        get() = yearlyBooks?.takeIf { it > 0 }

    val hasAnyGoal: Boolean
        get() = dailySeconds != null || weeklySeconds != null || activeYearlyBooks != null

    fun toJson(): JSONObject = JSONObject().apply {
        put("dailyMinutes", dailyMinutes?.takeIf { it > 0 } ?: JSONObject.NULL)
        put("weeklyMinutes", weeklyMinutes?.takeIf { it > 0 } ?: JSONObject.NULL)
        put("yearlyBooks", yearlyBooks?.takeIf { it > 0 } ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ReadingGoals {
            if (obj == null) return ReadingGoals()
            return ReadingGoals(
                dailyMinutes = obj.positiveIntOrNull("dailyMinutes"),
                weeklyMinutes = obj.positiveIntOrNull("weeklyMinutes"),
                yearlyBooks = obj.positiveIntOrNull("yearlyBooks"),
            )
        }

        private fun JSONObject.positiveIntOrNull(key: String): Int? =
            if (has(key) && !isNull(key)) optInt(key, 0).takeIf { it > 0 } else null
    }
}

/**
 * Exact Kotlin port of `packages/shared/src/reading-goal-metrics.ts`.
 */
data class ReadingGoalProgress(
    val ratio: Double,
    val clampedRatio: Double,
    val percent: Int,
    val hasProgress: Boolean,
    val isCompleted: Boolean,
    val isOverflow: Boolean,
    val remainingDisplaySeconds: Int,
    val remainingCount: Int,
) {
    companion object {
        private fun goalPercent(ratio: Double, isCompleted: Boolean): Int {
            val rounded = (ratio * 100.0).roundToInt()
            return if (!isCompleted) {
                min(99, max(0, rounded))
            } else {
                min(999, max(100, rounded))
            }
        }

        fun duration(currentSeconds: Int, targetMinutes: Int): ReadingGoalProgress {
            val safeSeconds = max(0, currentSeconds)
            val safeTargetMinutes = max(0, targetMinutes)
            val targetSeconds = safeTargetMinutes * 60
            val displayMinutes = safeSeconds / 60
            val remainingSeconds = max(0, targetSeconds - safeSeconds)
            val remainingDisplaySeconds = if (remainingSeconds > 0) {
                (ceil(remainingSeconds / 60.0).toInt()) * 60
            } else {
                0
            }
            val hasProgress = safeSeconds > 0
            val isCompleted = targetSeconds > 0 && safeSeconds >= targetSeconds
            val ratio = if (safeTargetMinutes > 0) displayMinutes.toDouble() / safeTargetMinutes.toDouble() else 0.0
            val percent = goalPercent(ratio, isCompleted)
            return ReadingGoalProgress(
                ratio = ratio,
                clampedRatio = ratio.coerceIn(0.0, 1.0),
                percent = percent,
                hasProgress = hasProgress,
                isCompleted = isCompleted,
                isOverflow = percent > 100,
                remainingDisplaySeconds = remainingDisplaySeconds,
                remainingCount = 0,
            )
        }

        fun books(currentBooks: Int, targetBooks: Int): ReadingGoalProgress {
            val safeBooks = max(0, currentBooks)
            val safeTargetBooks = max(0, targetBooks)
            val remainingCount = max(0, safeTargetBooks - safeBooks)
            val hasProgress = safeBooks > 0
            val isCompleted = safeTargetBooks > 0 && safeBooks >= safeTargetBooks
            val ratio = if (safeTargetBooks > 0) safeBooks.toDouble() / safeTargetBooks.toDouble() else 0.0
            val percent = goalPercent(ratio, isCompleted)
            return ReadingGoalProgress(
                ratio = ratio,
                clampedRatio = ratio.coerceIn(0.0, 1.0),
                percent = percent,
                hasProgress = hasProgress,
                isCompleted = isCompleted,
                isOverflow = percent > 100,
                remainingDisplaySeconds = 0,
                remainingCount = remainingCount,
            )
        }
    }
}

data class ArchiveSummary(
    val todaySeconds: Int = 0,
    val weekSeconds: Int = 0,
    val monthSeconds: Int = 0,
    val yearSeconds: Int = 0,
    val totalSeconds: Int = 0,
    val totalReadingDays: Int = 0,
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
    val booksRead: Int = 0,
    val finishedBooks: Int = 0,
    val yearlyFinishedBooks: Int = 0,
    val scopeFinishedBooks: Int = 0,
    val totalNotes: Int = 0,
    /** Selected-range duration (server scope.totalSeconds / device rangeDaily sum). */
    val scopeSeconds: Int = 0,
    /** Longest streak inside the selected range. */
    val scopeLongestStreak: Int = 0,
    /** Scoped words read reported by the server; null when unknown/unavailable. */
    val scopeWordsRead: Int? = null,
    val scopeWordsPartial: Boolean = false,
    /** All-time words read reported by the server. */
    val totalWordsRead: Int = 0,
)

data class ArchiveBooksPage(
    val items: List<ArchiveBookStat>,
    val hasMore: Boolean,
)

data class ArchiveSessionsPage(
    val items: List<ReadingSession>,
    val dataVersion: Long,
    val nextCursor: String?,
    val hasMore: Boolean,
)

data class ArchiveDailyPoint(
    val date: String,
    val durationSeconds: Int,
    val totalWordsRead: Int? = null,
    val progressDelta: Double? = null,
    val finishedBookIds: Set<String> = emptySet(),
)

data class ArchiveHourlyPoint(
    val hour: Int,
    val durationSeconds: Int,
)

data class ArchiveBookStat(
    val bookId: String,
    val title: String,
    val author: String = "",
    val durationSeconds: Int,
    val isDevice: Boolean = false,
    val highlights: Int = 0,
    val ideas: Int = 0,
    val bookmarks: Int = 0,
    val lastActivityAt: Long = 0L,
    val reviews: Int = 0,
    val firstRecordAt: Long = 0L,
    val coverUrl: String? = null,
    val coverKey: String? = null,
    val coverPaletteId: String? = null,
    val format: String? = null,
    val days: Int = 0,
    val imported: Boolean = false,
    val referenceDurationSeconds: Int = 0,
    val markTimes: Map<ArchiveRecordKind, LongRange> = emptyMap(),
    val readStatus: String? = null,
) {
    val totalNotes: Int get() = highlights + ideas + bookmarks
    val displayDurationSeconds: Int get() = durationSeconds + referenceDurationSeconds
}

data class ArchiveCategoryStat(
    val label: String,
    val durationSeconds: Int,
    val bookCount: Int? = null,
)

data class ArchiveTagStat(
    val name: String,
    val durationSeconds: Int,
    val bookCount: Int? = null,
)

data class ArchiveStatsSnapshot(
    val range: ArchiveStatsRange = ArchiveStatsRange.WEEK,
    val periodOffset: Int = 0,
    val summary: ArchiveSummary = ArchiveSummary(),
    val daily: List<ArchiveDailyPoint> = emptyList(),
    val yearlyDaily: List<ArchiveDailyPoint> = emptyList(),
    val hourly: List<ArchiveHourlyPoint> = emptyList(),
    val byBook: List<ArchiveBookStat> = emptyList(),
    val byCategory: List<ArchiveCategoryStat> = emptyList(),
    val byTag: List<ArchiveTagStat> = emptyList(),
)

data class BookArchiveDetail(
    val bookId: String,
    val title: String,
    val author: String,
    val totalSeconds: Int = 0,
    val readingDays: Int = 0,
    val coveragePercent: Double? = null,
    val coverageIntervals: List<Pair<Double, Double>> = emptyList(),
    val readStatus: String? = null,
    val sessions: List<ReadingSession> = emptyList(),
    val completions: List<ReadingCompletion> = emptyList(),
    val daily: List<ArchiveDailyPoint> = emptyList(),
    val hourly: List<ArchiveHourlyPoint> = emptyList(),
    val totalWordsRead: Int? = null,
    val wordState: String = "unknown",
    val referenceDurationSeconds: Int = 0,
    val remainingSeconds: Int? = null,
    val wordsPerMinute: Double? = null,
    val earliestDate: String? = null,
    val dataVersion: Long? = null,
    val nextSessionCursor: String? = null,
    val sessionsHasMore: Boolean = false,
)

/** Matches iOS `formatArchiveDuration` formatting rules and en.lproj strings. */
fun formatArchiveDuration(seconds: Int, english: Boolean = false): String {
    val safe = max(0, seconds)
    val totalMinutes = safe / 60
    if (totalMinutes < 1) {
        return if (safe <= 0) (if (english) "0m" else "0分钟") else (if (english) "< 1m" else "< 1分钟")
    }
    val hours = totalMinutes / 60
    val remMinutes = totalMinutes % 60
    return when {
        hours == 0 -> if (english) "${remMinutes}m" else "${remMinutes}分钟"
        remMinutes == 0 || hours >= 100 -> if (english) "${hours}h" else "${hours}小时"
        else -> if (english) "${hours}h ${remMinutes}m" else "${hours}小时${remMinutes}分"
    }
}

fun epochMillisToIsoDate(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)

fun encodeFragmentsJson(fragments: List<ReadingTimeFragment>): String {
    val arr = JSONArray()
    fragments.forEach { arr.put(it.toJson()) }
    return arr.toString()
}

fun decodeFragmentsJson(raw: String?): List<ReadingTimeFragment> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                ReadingTimeFragment.fromJson(obj)?.let { add(it) }
            }
        }
    }.getOrDefault(emptyList())
}

fun encodeCoverageJson(coverage: List<Pair<Double, Double>>): String {
    val arr = JSONArray()
    coverage.forEach { (start, end) ->
        arr.put(JSONArray().put(start).put(end))
    }
    return arr.toString()
}

fun decodeCoverageJson(raw: String?): List<Pair<Double, Double>> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val pair = arr.optJSONArray(i) ?: continue
                if (pair.length() != 2) continue
                val start = pair.optDouble(0, Double.NaN)
                val end = pair.optDouble(1, Double.NaN)
                if (start.isFinite() && end.isFinite() && start in 0.0..1.0 && end in 0.0..1.0 && start < end) {
                    add(start to end)
                }
            }
        }
    }.getOrDefault(emptyList())
}
