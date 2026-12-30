package app.bookdock.android.data.device

import app.bookdock.android.model.ArchiveBookStat
import app.bookdock.android.model.ArchiveCategoryStat
import app.bookdock.android.model.ArchiveDailyPoint
import app.bookdock.android.model.ArchiveHourlyPoint
import app.bookdock.android.model.ArchiveRecordKind
import app.bookdock.android.model.ArchiveStatsRange
import app.bookdock.android.model.ArchiveStatsSnapshot
import app.bookdock.android.model.ArchiveSummary
import app.bookdock.android.model.ArchiveTagStat
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReadingCompletion
import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.epochMillisToIsoDate
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/**
 * Pure Kotlin aggregator computing device-local reading statistics aligned with iOS
 * `DeviceReadingStatistics.swift` and `docs/architecture/reading-data.md`:
 * - Reading days require >= 60 seconds of cumulative reading on that date.
 * - Shorter valid records still contribute total duration.
 * - Untimed retroactive entries attribute to their declared date without inventing hours.
 */
object DeviceReadingStatistics {
    class MarkCounts {
        var highlights = 0
            private set
        var ideas = 0
            private set
        var bookmarks = 0
            private set
        val times = mutableMapOf<ArchiveRecordKind, LongRange>()

        fun add(type: ReaderMarkType, createdAt: Long) {
            val kind = when (type) {
                ReaderMarkType.NOTE -> { ideas++; ArchiveRecordKind.IDEA }
                ReaderMarkType.HIGHLIGHT -> { highlights++; ArchiveRecordKind.HIGHLIGHT }
                ReaderMarkType.BOOKMARK -> { bookmarks++; ArchiveRecordKind.BOOKMARK }
            }
            if (createdAt > 0) {
                val previous = times[kind]
                times[kind] = minOf(previous?.first ?: createdAt, createdAt)..maxOf(previous?.last ?: createdAt, createdAt)
            }
        }
    }

    const val MIN_READING_DAY_SECONDS = 60

    fun dateBounds(
        range: ArchiveStatsRange,
        today: LocalDate = LocalDate.now(),
        offset: Int = 0,
    ): Pair<String?, String?> {
        val fmt = DateTimeFormatter.ISO_LOCAL_DATE
        return when (range) {
            ArchiveStatsRange.WEEK -> {
                val start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(offset.toLong())
                val end = if (offset == 0) today else start.plusDays(6)
                start.format(fmt) to end.format(fmt)
            }
            ArchiveStatsRange.MONTH -> {
                val start = today.withDayOfMonth(1).plusMonths(offset.toLong())
                val end = if (offset == 0) today else start.withDayOfMonth(start.lengthOfMonth())
                start.format(fmt) to end.format(fmt)
            }
            ArchiveStatsRange.YEAR -> {
                val start = today.withDayOfYear(1).plusYears(offset.toLong())
                val end = if (offset == 0) today else start.withDayOfYear(start.lengthOfYear())
                start.format(fmt) to end.format(fmt)
            }
            ArchiveStatsRange.ALL -> null to null
        }
    }

    fun compute(
        books: List<DeviceBook>,
        memberships: Map<String, DeviceCatalogMembership>,
        sessions: List<ReadingSession>,
        completions: List<ReadingCompletion>,
        range: ArchiveStatsRange,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
        offset: Int = 0,
        markCountsByBook: Map<String, MarkCounts> = emptyMap(),
        customBounds: Pair<String?, String?>? = null,
    ): ArchiveStatsSnapshot {
        val bookById = books.associateBy { it.id }
        val (from, to) = customBounds ?: dateBounds(range, today, offset)
        val todayStr = today.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).format(DateTimeFormatter.ISO_LOCAL_DATE)
        val monthStart = today.withDayOfMonth(1).format(DateTimeFormatter.ISO_LOCAL_DATE)
        val yearStart = today.withDayOfYear(1).format(DateTimeFormatter.ISO_LOCAL_DATE)
        val heatmapStart = today.minusWeeks(52).format(DateTimeFormatter.ISO_LOCAL_DATE)

        val allDaily = mutableMapOf<String, Int>()
        val rangeDaily = mutableMapOf<String, Int>()
        val yearlyDaily = mutableMapOf<String, Int>()
        val rangeHourly = mutableMapOf<Int, Int>()
        val datesByBook = mutableMapOf<String, MutableMap<String, Int>>()
        val byBookMap = mutableMapOf<String, Int>()
        val latestSessionByBook = mutableMapOf<String, Long>()
        val byCategoryMap = mutableMapOf<String, Int>()
        val byTagMap = mutableMapOf<String, Int>()
        val rangeBookIds = mutableSetOf<String>()

        var totalSeconds = 0
        var todaySeconds = 0
        var weekSeconds = 0
        var monthSeconds = 0
        var yearSeconds = 0

        for (session in sessions) {
            if (session.durationSeconds <= 0) continue
            // Only attribute to visible/known books when caller passes filtered books.
            if (session.bookId !in bookById) continue
            val sessionClock = session.endedAt ?: session.startedAt ?: session.createdAtMs
            latestSessionByBook[session.bookId] = maxOf(latestSessionByBook[session.bookId] ?: 0L, sessionClock)
            val membership = memberships[session.bookId]
            val categoryLabel = membership?.categoryPath?.takeIf { it.isNotEmpty() }?.joinToString(" / ")
            val tags = membership?.tags.orEmpty()

            for (bucket in session.buckets()) {
                val secs = bucket.durationSeconds
                if (secs <= 0) continue
                allDaily[bucket.date] = (allDaily[bucket.date] ?: 0) + secs
                totalSeconds += secs
                if (bucket.date == todayStr) todaySeconds += secs
                if (bucket.date in weekStart..todayStr) weekSeconds += secs
                if (bucket.date in monthStart..todayStr) monthSeconds += secs
                if (bucket.date in yearStart..todayStr) yearSeconds += secs
                if (bucket.date in heatmapStart..todayStr) {
                    yearlyDaily[bucket.date] = (yearlyDaily[bucket.date] ?: 0) + secs
                }

                val inRange = (from == null || bucket.date >= from) && (to == null || bucket.date <= to)
                if (inRange) {
                    rangeDaily[bucket.date] = (rangeDaily[bucket.date] ?: 0) + secs
                    if (bucket.hour != null && bucket.hour in 0..23) {
                        rangeHourly[bucket.hour] = (rangeHourly[bucket.hour] ?: 0) + secs
                    }
                    val dates = datesByBook.getOrPut(session.bookId) { mutableMapOf() }
                    dates[bucket.date] = (dates[bucket.date] ?: 0) + secs
                    byBookMap[session.bookId] = (byBookMap[session.bookId] ?: 0) + secs
                    rangeBookIds.add(session.bookId)
                    if (categoryLabel != null) {
                        byCategoryMap[categoryLabel] = (byCategoryMap[categoryLabel] ?: 0) + secs
                    }
                    for (tag in tags.distinct()) {
                        byTagMap[tag] = (byTagMap[tag] ?: 0) + secs
                    }
                }
            }
        }

        val qualifiedDays = allDaily.filterValues { it >= MIN_READING_DAY_SECONDS }.keys.sorted()
        val (currentStreak, longestStreak) = computeStreaks(qualifiedDays, today)
        val scopedReadingDays = rangeDaily.values.count { it >= MIN_READING_DAY_SECONDS }

        val visibleCompletions = completions.filter { it.bookId in bookById }
        val rangeCompletedDates = visibleCompletions.filter { completion ->
            val date = epochMillisToIsoDate(completion.completedAt, zone)
            (from == null || date >= from) && (to == null || date <= to)
        }
        val finishedBookIds = rangeCompletedDates.map { it.bookId }.toMutableSet()
        if (from == null && to == null) {
            books.filter { it.readStatus == "finished" }.forEach { finishedBookIds.add(it.id) }
        }
        val yearlyFinishedBookIds = visibleCompletions
            .filter { epochMillisToIsoDate(it.completedAt, zone) in yearStart..todayStr }
            .map { it.bookId }
            .toSet()
        val rangeQualifiedDays = rangeDaily.filterValues { it >= MIN_READING_DAY_SECONDS }.keys.sorted()
        val scopedLongestStreak = computeStreaks(rangeQualifiedDays, today).second

        val visibleNotesTotal = markCountsByBook
            .filterKeys { it in bookById }
            .values
            .sumOf { it.highlights + it.ideas }

        val summary = ArchiveSummary(
            todaySeconds = todaySeconds,
            weekSeconds = weekSeconds,
            monthSeconds = monthSeconds,
            yearSeconds = yearSeconds,
            totalSeconds = totalSeconds,
            totalReadingDays = scopedReadingDays,
            currentStreak = currentStreak,
            longestStreak = longestStreak,
            booksRead = rangeBookIds.size,
            finishedBooks = finishedBookIds.size,
            yearlyFinishedBooks = yearlyFinishedBookIds.size,
            totalNotes = visibleNotesTotal,
            scopeSeconds = rangeDaily.values.sum(),
            scopeLongestStreak = scopedLongestStreak,
            scopeFinishedBooks = finishedBookIds.size,
        )

        val finishedByDate = rangeCompletedDates.groupBy { epochMillisToIsoDate(it.completedAt, zone) }
        val dailyPoints = (rangeDaily.keys + finishedByDate.keys).sorted().map { date ->
            ArchiveDailyPoint(date, rangeDaily[date] ?: 0,
                finishedBookIds = finishedByDate[date].orEmpty().map { "device:" + it.bookId }.toSet())
        }
        val yearlyDailyPoints = yearlyDaily.entries
            .sortedBy { it.key }
            .map { ArchiveDailyPoint(it.key, it.value) }
        val hourlyPoints = (0..23).map { hour ->
            ArchiveHourlyPoint(hour, rangeHourly[hour] ?: 0)
        }.filter { it.durationSeconds > 0 }
        val bookIdsWithActivity = (byBookMap.keys + markCountsByBook.filterKeys { it in bookById }.keys).distinct()
        val byBook = bookIdsWithActivity
            .mapNotNull { id ->
                val book = bookById[id] ?: return@mapNotNull null
                val secs = byBookMap[id] ?: 0
                val counts = markCountsByBook[id] ?: MarkCounts()
                val h = counts.highlights
                val i = counts.ideas
                val b = counts.bookmarks
                if (secs <= 0 && h + i + b == 0) return@mapNotNull null
                ArchiveBookStat(
                    bookId = id,
                    title = book.title,
                    author = book.authors.joinToString("、"),
                    durationSeconds = secs,
                    isDevice = true,
                    highlights = h,
                    ideas = i,
                    bookmarks = b,
                    days = datesByBook[id]?.values?.count { it >= 60 } ?: 0,
                    markTimes = counts.times,
                    firstRecordAt = counts.times.values.minOfOrNull { it.first } ?: 0L,
                    lastActivityAt = counts.times.values.maxOfOrNull { it.last }
                        ?: maxOf(book.lastReadAtMs ?: 0L, latestSessionByBook[id] ?: 0L),
                    readStatus = book.readStatus,
                )
            }
            .sortedWith(compareByDescending<ArchiveBookStat> { it.durationSeconds }.thenByDescending { it.totalNotes }.thenBy { it.bookId })
        val byCategory = byCategoryMap.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { ArchiveCategoryStat(it.key, it.value) }
        val byTag = byTagMap.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { ArchiveTagStat(it.key, it.value) }

        return ArchiveStatsSnapshot(
            range = range,
            periodOffset = offset,
            summary = summary,
            daily = dailyPoints,
            yearlyDaily = yearlyDailyPoints,
            hourly = hourlyPoints,
            byBook = byBook,
            byCategory = byCategory,
            byTag = byTag,
        )
    }

    internal fun computeStreaks(sortedIsoDays: List<String>, today: LocalDate): Pair<Int, Int> {
        if (sortedIsoDays.isEmpty()) return 0 to 0
        val dates = sortedIsoDays.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.distinct().sorted()
        if (dates.isEmpty()) return 0 to 0

        var longest = 1
        var run = 1
        for (i in 1 until dates.size) {
            if (dates[i] == dates[i - 1].plusDays(1)) {
                run++
                if (run > longest) longest = run
            } else {
                run = 1
            }
        }

        val last = dates.last()
        val current = if (last == today || last == today.minusDays(1)) {
            var streak = 1
            for (i in dates.size - 1 downTo 1) {
                if (dates[i] == dates[i - 1].plusDays(1)) {
                    streak++
                } else {
                    break
                }
            }
            streak
        } else {
            0
        }
        return current to longest
    }
}
