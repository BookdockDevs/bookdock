package app.bookdock.android.widget

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

data class WidgetColorRGBA(
    val r: Double,
    val g: Double,
    val b: Double,
    val a: Double = 1.0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("r", r)
        .put("g", g)
        .put("b", b)
        .put("a", a)

    companion object {
        fun fromJson(obj: JSONObject?): WidgetColorRGBA? {
            if (obj == null) return null
            val r = obj.optDouble("r")
            val g = obj.optDouble("g")
            val b = obj.optDouble("b")
            val a = obj.optDouble("a", 1.0)
            if (!r.isFinite() || !g.isFinite() || !b.isFinite() || !a.isFinite()) return null
            return WidgetColorRGBA(r.coerceIn(0.0, 1.0), g.coerceIn(0.0, 1.0), b.coerceIn(0.0, 1.0), a.coerceIn(0.0, 1.0))
        }
    }
}

data class WidgetBookSnapshot(
    val source: String,
    val bookId: String,
    val title: String,
    val author: String? = null,
    val progress: Double? = null,
    val coverFileName: String? = null,
    val ambientColor: WidgetColorRGBA? = null,
    val ownerKey: String? = null,
) {
    val deepLink: BookDockDeepLink
        get() = BookDockDeepLink.Book(source = source, id = bookId)

    fun toJson(): JSONObject = JSONObject().apply {
        put("source", source)
        put("bookID", bookId)
        put("title", title)
        put("author", author ?: JSONObject.NULL)
        put("progress", progress ?: JSONObject.NULL)
        put("coverFileName", coverFileName ?: JSONObject.NULL)
        put("ambientColor", ambientColor?.toJson() ?: JSONObject.NULL)
        put("ownerKey", ownerKey ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(obj: JSONObject?): WidgetBookSnapshot? {
            if (obj == null) return null
            val source = obj.optString("source").takeIf { it == "device" || it == "server" } ?: return null
            val bookId = obj.optString("bookID").takeIf { it.isNotBlank() } ?: return null
            val title = obj.optString("title").takeIf { it.isNotBlank() } ?: return null
            val author = if (obj.has("author") && !obj.isNull("author")) obj.optString("author").takeIf { it.isNotBlank() } else null
            val progress = if (obj.has("progress") && !obj.isNull("progress")) obj.optDouble("progress").takeIf { it.isFinite() } else null
            val coverFileName = if (obj.has("coverFileName") && !obj.isNull("coverFileName")) obj.optString("coverFileName").takeIf { it.isNotBlank() } else null
            val ownerKey = if (obj.has("ownerKey") && !obj.isNull("ownerKey")) obj.optString("ownerKey").takeIf { it.isNotBlank() } else null
            return WidgetBookSnapshot(
                source = source,
                bookId = bookId,
                title = title,
                author = author,
                progress = progress?.coerceIn(0.0, 1.0),
                coverFileName = coverFileName,
                ambientColor = WidgetColorRGBA.fromJson(obj.optJSONObject("ambientColor")),
                ownerKey = ownerKey,
            )
        }
    }
}

data class WidgetStatsBucket(
    val durationSeconds: Int,
    val finishedBooks: Int? = null,
    val readingDays: Int? = null,
    val totalBooks: Int? = null,
    val totalWordsRead: Int? = null,
    val longestStreak: Int? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("durationSeconds", durationSeconds)
        put("finishedBooks", finishedBooks ?: JSONObject.NULL)
        put("readingDays", readingDays ?: JSONObject.NULL)
        put("totalBooks", totalBooks ?: JSONObject.NULL)
        put("totalWordsRead", totalWordsRead ?: JSONObject.NULL)
        put("longestStreak", longestStreak ?: JSONObject.NULL)
    }

    companion object {
        val ZERO = WidgetStatsBucket(
            durationSeconds = 0,
            finishedBooks = 0,
            readingDays = 0,
            totalBooks = 0,
            totalWordsRead = 0,
            longestStreak = 0,
        )

        fun fromJson(obj: JSONObject?): WidgetStatsBucket? {
            if (obj == null) return null
            return WidgetStatsBucket(
                durationSeconds = obj.optInt("durationSeconds", 0).coerceAtLeast(0),
                finishedBooks = obj.optNullableInt("finishedBooks"),
                readingDays = obj.optNullableInt("readingDays"),
                totalBooks = obj.optNullableInt("totalBooks"),
                totalWordsRead = obj.optNullableInt("totalWordsRead"),
                longestStreak = obj.optNullableInt("longestStreak"),
            )
        }
    }
}

data class WidgetDailyBar(
    val date: String,
    val durationSeconds: Int,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("date", date)
        .put("durationSeconds", durationSeconds.coerceAtLeast(0))

    companion object {
        fun fromJson(obj: JSONObject?): WidgetDailyBar? {
            if (obj == null) return null
            val date = obj.optString("date").takeIf { it.isNotBlank() } ?: return null
            return WidgetDailyBar(date = date, durationSeconds = obj.optInt("durationSeconds", 0).coerceAtLeast(0))
        }
    }
}

data class WidgetGoalsConfig(
    val dailyMinutes: Int? = null,
    val weeklyMinutes: Int? = null,
    val yearlyBooks: Int? = null,
) {
    val dailySeconds: Int? get() = dailyMinutes?.takeIf { it > 0 }?.times(60)
    val weeklySeconds: Int? get() = weeklyMinutes?.takeIf { it > 0 }?.times(60)
    val activeYearlyBooks: Int? get() = yearlyBooks?.takeIf { it > 0 }
    val hasAny: Boolean get() = dailySeconds != null || weeklySeconds != null || activeYearlyBooks != null

    fun toJson(): JSONObject = JSONObject().apply {
        put("dailyMinutes", dailyMinutes?.takeIf { it > 0 } ?: JSONObject.NULL)
        put("weeklyMinutes", weeklyMinutes?.takeIf { it > 0 } ?: JSONObject.NULL)
        put("yearlyBooks", yearlyBooks?.takeIf { it > 0 } ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(obj: JSONObject?): WidgetGoalsConfig {
            if (obj == null) return WidgetGoalsConfig()
            return WidgetGoalsConfig(
                dailyMinutes = obj.optNullableInt("dailyMinutes")?.takeIf { it > 0 },
                weeklyMinutes = obj.optNullableInt("weeklyMinutes")?.takeIf { it > 0 },
                yearlyBooks = obj.optNullableInt("yearlyBooks")?.takeIf { it > 0 },
            )
        }
    }
}

data class WidgetGoalSnapshot(
    val todaySeconds: Int = 0,
    val weekSeconds: Int = 0,
    val yearlyFinishedBooks: Int? = null,
    val currentStreak: Int = 0,
    val goals: WidgetGoalsConfig = WidgetGoalsConfig(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("todaySeconds", todaySeconds.coerceAtLeast(0))
        put("weekSeconds", weekSeconds.coerceAtLeast(0))
        put("yearlyFinishedBooks", yearlyFinishedBooks ?: JSONObject.NULL)
        put("currentStreak", currentStreak.coerceAtLeast(0))
        put("goals", goals.toJson())
    }

    companion object {
        fun fromJson(obj: JSONObject?): WidgetGoalSnapshot {
            if (obj == null) return WidgetGoalSnapshot()
            return WidgetGoalSnapshot(
                todaySeconds = obj.optInt("todaySeconds", 0).coerceAtLeast(0),
                weekSeconds = obj.optInt("weekSeconds", 0).coerceAtLeast(0),
                yearlyFinishedBooks = obj.optNullableInt("yearlyFinishedBooks"),
                currentStreak = obj.optInt("currentStreak", 0).coerceAtLeast(0),
                goals = WidgetGoalsConfig.fromJson(obj.optJSONObject("goals")),
            )
        }
    }
}

data class WidgetSnapshot(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val dayKey: String,
    val weekKey: String,
    val monthKey: String,
    val yearKey: String,
    val goals: WidgetGoalSnapshot,
    val recentBook: WidgetBookSnapshot?,
    val weekStats: WidgetStatsBucket,
    val monthStats: WidgetStatsBucket? = null,
    val yearStats: WidgetStatsBucket? = null,
    val allTimeStats: WidgetStatsBucket,
    val recentDaily: List<WidgetDailyBar> = emptyList(),
) {
    /** Compares semantic content ignoring `updatedAtMs` so identical refreshes skip widget updates. */
    fun isContentEqual(other: WidgetSnapshot): Boolean =
        schemaVersion == other.schemaVersion &&
            dayKey == other.dayKey &&
            weekKey == other.weekKey &&
            monthKey == other.monthKey &&
            yearKey == other.yearKey &&
            goals == other.goals &&
            recentBook == other.recentBook &&
            weekStats == other.weekStats &&
            monthStats == other.monthStats &&
            yearStats == other.yearStats &&
            allTimeStats == other.allTimeStats &&
            recentDaily == other.recentDaily

    /**
     * Projects this snapshot forward to `date`, zeroing out expired day/week/month/year counters
     * without waking the main app. Preserves `currentStreak` across a single midnight when today
     * had reading at snapshot time, and clears it after two unread midnights.
     */
    fun projected(at: LocalDate = LocalDate.now()): WidgetSnapshot {
        val targetDay = dayKeyFor(at)
        val targetWeek = weekKeyFor(at)
        val targetMonth = monthKeyFor(at)
        val targetYear = yearKeyFor(at)

        var nextGoals = goals
        var nextWeekStats = weekStats
        var nextMonthStats = monthStats
        var nextYearStats = yearStats
        var nextDaily = recentDaily

        if (targetDay != dayKey) {
            val sourceDate = runCatching { LocalDate.parse(dayKey, DAY_FORMATTER) }.getOrNull()
            val daysElapsed = if (sourceDate != null) ChronoUnit.DAYS.between(sourceDate, at) else 0L
            val nextStreak = when {
                daysElapsed >= 2L -> 0
                daysElapsed == 1L && goals.todaySeconds == 0 -> 0
                else -> goals.currentStreak
            }
            nextGoals = nextGoals.copy(todaySeconds = 0, currentStreak = nextStreak)
        }

        if (targetWeek != weekKey) {
            nextGoals = nextGoals.copy(weekSeconds = 0)
            nextWeekStats = WidgetStatsBucket.ZERO
            nextDaily = emptyList()
        }

        if (targetMonth != monthKey && nextMonthStats != null) {
            nextMonthStats = WidgetStatsBucket.ZERO
        }

        if (targetYear != yearKey) {
            if (nextGoals.yearlyFinishedBooks != null) {
                nextGoals = nextGoals.copy(yearlyFinishedBooks = 0)
            }
            if (nextYearStats != null) {
                nextYearStats = WidgetStatsBucket.ZERO
            }
        }

        return copy(
            goals = nextGoals,
            weekStats = nextWeekStats,
            monthStats = nextMonthStats,
            yearStats = nextYearStats,
            recentDaily = nextDaily,
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("updatedAtMs", updatedAtMs)
        put("dayKey", dayKey)
        put("weekKey", weekKey)
        put("monthKey", monthKey)
        put("yearKey", yearKey)
        put("goals", goals.toJson())
        put("recentBook", recentBook?.toJson() ?: JSONObject.NULL)
        put("weekStats", weekStats.toJson())
        put("monthStats", monthStats?.toJson() ?: JSONObject.NULL)
        put("yearStats", yearStats?.toJson() ?: JSONObject.NULL)
        put("allTimeStats", allTimeStats.toJson())
        put("recentDaily", JSONArray().apply { recentDaily.forEach { put(it.toJson()) } })
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        private val DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

        fun create(
            date: LocalDate = LocalDate.now(),
            updatedAtMs: Long = System.currentTimeMillis(),
            goals: WidgetGoalSnapshot,
            recentBook: WidgetBookSnapshot?,
            weekStats: WidgetStatsBucket,
            monthStats: WidgetStatsBucket? = null,
            yearStats: WidgetStatsBucket? = null,
            allTimeStats: WidgetStatsBucket,
            recentDaily: List<WidgetDailyBar> = emptyList(),
        ): WidgetSnapshot = WidgetSnapshot(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            updatedAtMs = updatedAtMs,
            dayKey = dayKeyFor(date),
            weekKey = weekKeyFor(date),
            monthKey = monthKeyFor(date),
            yearKey = yearKeyFor(date),
            goals = goals,
            recentBook = recentBook,
            weekStats = weekStats,
            monthStats = monthStats,
            yearStats = yearStats,
            allTimeStats = allTimeStats,
            recentDaily = recentDaily,
        )

        fun fromJson(obj: JSONObject?): WidgetSnapshot? {
            if (obj == null) return null
            if (obj.optInt("schemaVersion", -1) != CURRENT_SCHEMA_VERSION) return null
            val dayKey = obj.optString("dayKey").takeIf { it.isNotBlank() } ?: return null
            val weekKey = obj.optString("weekKey").takeIf { it.isNotBlank() } ?: return null
            val monthKey = obj.optString("monthKey").takeIf { it.isNotBlank() } ?: return null
            val yearKey = obj.optString("yearKey").takeIf { it.isNotBlank() } ?: return null
            val weekStats = WidgetStatsBucket.fromJson(obj.optJSONObject("weekStats")) ?: WidgetStatsBucket.ZERO
            val allTimeStats = WidgetStatsBucket.fromJson(obj.optJSONObject("allTimeStats")) ?: WidgetStatsBucket.ZERO
            val dailyArr = obj.optJSONArray("recentDaily")
            val recentDaily = buildList {
                if (dailyArr != null) {
                    for (i in 0 until dailyArr.length()) {
                        WidgetDailyBar.fromJson(dailyArr.optJSONObject(i))?.let(::add)
                    }
                }
            }
            return WidgetSnapshot(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                updatedAtMs = obj.optLong("updatedAtMs", 0L),
                dayKey = dayKey,
                weekKey = weekKey,
                monthKey = monthKey,
                yearKey = yearKey,
                goals = WidgetGoalSnapshot.fromJson(obj.optJSONObject("goals")),
                recentBook = WidgetBookSnapshot.fromJson(obj.optJSONObject("recentBook")),
                weekStats = weekStats,
                monthStats = WidgetStatsBucket.fromJson(obj.optJSONObject("monthStats")),
                yearStats = WidgetStatsBucket.fromJson(obj.optJSONObject("yearStats")),
                allTimeStats = allTimeStats,
                recentDaily = recentDaily,
            )
        }

        fun dayKeyFor(date: LocalDate): String = date.format(DAY_FORMATTER)

        fun weekKeyFor(date: LocalDate): String =
            date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).format(DAY_FORMATTER)

        fun monthKeyFor(date: LocalDate): String =
            String.format(Locale.ROOT, "%04d-%02d", date.year, date.monthValue)

        fun yearKeyFor(date: LocalDate): String =
            String.format(Locale.ROOT, "%04d", date.year)

        /** Maps daily bars into Monday(0)..Sunday(6) buckets for the given `weekKey` (YYYY-MM-DD Monday). */
        fun alignWeekBars(bars: List<WidgetDailyBar>, weekKey: String?): List<Int> {
            val buckets = MutableList(7) { 0 }
            val weekStart = weekKey?.let { runCatching { LocalDate.parse(it, DAY_FORMATTER) }.getOrNull() }
            if (weekStart == null) {
                bars.forEach { bar ->
                    val date = runCatching { LocalDate.parse(bar.date, DAY_FORMATTER) }.getOrNull() ?: return@forEach
                    val idx = date.dayOfWeek.value - 1
                    if (idx in 0..6) buckets[idx] += bar.durationSeconds.coerceAtLeast(0)
                }
                return buckets
            }
            val weekEnd = weekStart.plusDays(6)
            bars.forEach { bar ->
                val date = runCatching { LocalDate.parse(bar.date, DAY_FORMATTER) }.getOrNull() ?: return@forEach
                if (!date.isBefore(weekStart) && !date.isAfter(weekEnd)) {
                    val idx = ChronoUnit.DAYS.between(weekStart, date).toInt()
                    if (idx in 0..6) buckets[idx] += bar.durationSeconds.coerceAtLeast(0)
                }
            }
            return buckets
        }
    }
}

sealed class BookDockDeepLink {
    data object Archive : BookDockDeepLink()
    data object ArchiveGoals : BookDockDeepLink()
    data class ArchiveStats(val scope: String? = null) : BookDockDeepLink()
    data class Book(val source: String, val id: String) : BookDockDeepLink()

    fun toUriString(): String = when (this) {
        Archive -> "$SCHEME://archive"
        ArchiveGoals -> "$SCHEME://archive/goals"
        is ArchiveStats -> if (scope.isNullOrBlank()) {
            "$SCHEME://archive/stats"
        } else {
            val encoded = URLEncoder.encode(scope, StandardCharsets.UTF_8.name())
            "$SCHEME://archive/stats?scope=$encoded"
        }
        is Book -> {
            val encodedId = id.split("/").joinToString("/") {
                URLEncoder.encode(it, StandardCharsets.UTF_8.name()).replace("+", "%20")
            }
            "$SCHEME://book/$source/$encodedId"
        }
    }

    fun toUri(): Uri = Uri.parse(toUriString())

    companion object {
        const val SCHEME = "bookdock"

        fun parse(uri: Uri?): BookDockDeepLink? = parse(uri?.toString())

        fun parse(raw: String?): BookDockDeepLink? {
            if (raw.isNullOrBlank()) return null
            val uri = runCatching { URI(raw) }.getOrNull() ?: return null
            if (!uri.scheme.equals(SCHEME, ignoreCase = true)) return null
            val host = uri.host?.lowercase() ?: return null
            val segments = (uri.path ?: "")
                .split("/")
                .filter { it.isNotBlank() }

            return when (host) {
                "archive" -> when (segments.firstOrNull()?.lowercase()) {
                    "goals" -> ArchiveGoals
                    "stats" -> ArchiveStats(scope = queryParam(uri.query, "scope"))
                    else -> Archive
                }
                "book" -> {
                    if (segments.size < 2) return null
                    val source = segments[0].lowercase()
                    if (source != "device" && source != "server") return null
                    val id = segments.drop(1).joinToString("/")
                    if (id.isBlank()) return null
                    Book(source = source, id = id)
                }
                else -> null
            }
        }

        private fun queryParam(query: String?, key: String): String? {
            if (query.isNullOrBlank()) return null
            return query.split("&")
                .mapNotNull { pair ->
                    val idx = pair.indexOf('=')
                    if (idx <= 0) return@mapNotNull null
                    val k = pair.substring(0, idx)
                    if (k != key) return@mapNotNull null
                    pair.substring(idx + 1).takeIf { it.isNotBlank() }
                }
                .firstOrNull()
        }
    }
}

object WidgetSnapshotStore {
    private const val DIR_NAME = "widgets"
    private const val SNAPSHOT_FILE = "snapshot.json"
    private const val COVERS_DIR = "covers"

    fun rootDir(context: Context): File = File(context.filesDir, DIR_NAME)

    fun snapshotFile(context: Context): File = File(rootDir(context), SNAPSHOT_FILE)

    fun coversDir(context: Context): File = File(rootDir(context), COVERS_DIR)

    fun coverFile(context: Context, fileName: String?): File? {
        if (fileName.isNullOrBlank() || fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) {
            return null
        }
        return File(coversDir(context), fileName)
    }

    fun load(context: Context): WidgetSnapshot? {
        val file = snapshotFile(context)
        if (!file.exists()) return null
        return runCatching {
            val text = file.readText(StandardCharsets.UTF_8)
            WidgetSnapshot.fromJson(JSONObject(text))
        }.getOrNull()
    }

    /** Atomically writes the snapshot and returns `true` when content changed compared to disk. */
    fun save(context: Context, snapshot: WidgetSnapshot): Boolean {
        val existing = load(context)
        if (existing != null && existing.isContentEqual(snapshot)) {
            return false
        }
        val dir = rootDir(context)
        if (!dir.exists()) dir.mkdirs()
        val target = snapshotFile(context)
        val tmp = File(dir, "$SNAPSHOT_FILE.tmp")
        return runCatching {
            tmp.writeText(snapshot.toJson().toString(), StandardCharsets.UTF_8)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            true
        }.getOrElse {
            tmp.delete()
            false
        }
    }

    fun saveCoverBytes(context: Context, fileName: String, bytes: ByteArray): Boolean {
        val target = coverFile(context, fileName) ?: return false
        val dir = coversDir(context)
        if (!dir.exists()) dir.mkdirs()
        val tmp = File(dir, "$fileName.tmp")
        return runCatching {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            true
        }.getOrElse {
            tmp.delete()
            false
        }
    }

    fun pruneUnusedCovers(context: Context, keeping: Set<String>) {
        val dir = coversDir(context)
        if (!dir.exists()) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name !in keeping) {
                runCatching { file.delete() }
            }
        }
    }

    fun clear(context: Context) {
        runCatching {
            val dir = rootDir(context)
            if (dir.exists()) dir.deleteRecursively()
        }
    }
}

private fun JSONObject.optNullableInt(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null
