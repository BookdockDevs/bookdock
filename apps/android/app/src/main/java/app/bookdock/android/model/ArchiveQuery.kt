package app.bookdock.android.model

import java.text.Collator
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Archive note record filter kinds, mirroring iOS `ArchiveRecordKind` and server `type` param. */
enum class ArchiveRecordKind(val wire: String) {
    HIGHLIGHT("highlight"),
    IDEA("idea"),
    BOOKMARK("bookmark"),
    REVIEW("review"),
}

/** Server-supported `/archive/books` sort values, identical to iOS `ArchiveBookSort`. */
enum class ArchiveBookSort(val wire: String) {
    RECENT("recent"),
    EARLIEST("earliest"),
    MOST("most"),
    FEWEST("fewest"),
    DURATION("reading-time"),
    DURATION_ASC("reading-time-asc"),
    TITLE_ASC("title-asc"),
    TITLE_DESC("title-desc"),
    ;

    companion object {
        fun fromWire(raw: String?): ArchiveBookSort = entries.firstOrNull { it.wire == raw } ?: RECENT
    }
}

data class ArchiveBookQuery(
    val search: String = "",
    val kinds: Set<ArchiveRecordKind> = emptySet(),
    val statuses: Set<ReaderReadStatus> = emptySet(),
    val tag: String? = null,
    val sort: ArchiveBookSort = ArchiveBookSort.RECENT,
) {
    val trimmedSearch: String get() = search.trim().take(200)
    val typeParam: String? get() = kinds.map { it.wire }.sorted().joinToString(",").takeIf { it.isNotEmpty() }
    val readStatusParam: String? get() = statuses.map { it.rawValue }.sorted().joinToString(",").takeIf { it.isNotEmpty() }
    val hasActiveFilters: Boolean get() = kinds.isNotEmpty() || statuses.isNotEmpty() || !tag.isNullOrEmpty()

    fun countOf(entry: ArchiveBookStat): Int {
        val included = if (kinds.isEmpty()) ArchiveRecordKind.entries else ArchiveRecordKind.entries.filter { it in kinds }
        return included.sumOf { kind ->
            when (kind) {
                ArchiveRecordKind.HIGHLIGHT -> entry.highlights
                ArchiveRecordKind.IDEA -> entry.ideas
                ArchiveRecordKind.BOOKMARK -> entry.bookmarks
                ArchiveRecordKind.REVIEW -> entry.reviews
            }
        }
    }

    fun sortComparator(): Comparator<ArchiveBookStat> = Comparator { lhs, rhs ->
        val primary = when (sort) {
            ArchiveBookSort.RECENT -> rhs.lastActivityAt.compareTo(lhs.lastActivityAt)
            ArchiveBookSort.EARLIEST -> {
                val l = if (lhs.firstRecordAt > 0L) lhs.firstRecordAt else Long.MAX_VALUE
                val r = if (rhs.firstRecordAt > 0L) rhs.firstRecordAt else Long.MAX_VALUE
                l.compareTo(r)
            }
            ArchiveBookSort.MOST -> countOf(rhs).compareTo(countOf(lhs))
            ArchiveBookSort.FEWEST -> countOf(lhs).compareTo(countOf(rhs))
            ArchiveBookSort.DURATION -> {
                rhs.durationSeconds.compareTo(lhs.durationSeconds)
                    .takeIf { it != 0 } ?: countOf(rhs).compareTo(countOf(lhs))
            }
            ArchiveBookSort.DURATION_ASC -> {
                lhs.durationSeconds.compareTo(rhs.durationSeconds)
                    .takeIf { it != 0 } ?: countOf(lhs).compareTo(countOf(rhs))
            }
            ArchiveBookSort.TITLE_ASC, ArchiveBookSort.TITLE_DESC -> 0
        }
        if (primary != 0) return@Comparator primary
        // Match iOS tie-break: missing titles last, zh collation, then id.
        val lhsMissing = lhs.title.isBlank()
        val rhsMissing = rhs.title.isBlank()
        if (lhsMissing != rhsMissing) return@Comparator if (lhsMissing) 1 else -1
        val titleCmp = zhCollator.compare(lhs.title, rhs.title)
        val ordered = if (sort == ArchiveBookSort.TITLE_DESC) -titleCmp else titleCmp
        if (ordered != 0) ordered else lhs.bookId.compareTo(rhs.bookId)
    }

    companion object {
        private val zhCollator: Collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
    }
}

/** Filters device-local archive entries by the same rules as iOS `localArchiveBooks(matching:)`. */
fun filterLocalArchiveBooks(
    source: List<ArchiveBookStat>,
    query: ArchiveBookQuery,
    deviceTagsByBookId: Map<String, List<String>> = emptyMap(),
): List<ArchiveBookStat> {
    val q = query.trimmedSearch.lowercase()
    return source.filter { entry ->
        if (q.isNotEmpty() && !entry.title.lowercase().contains(q)) return@filter false
        if (query.statuses.isNotEmpty() && query.statuses.none { it.rawValue == entry.readStatus }) return@filter false
        if (!query.tag.isNullOrEmpty()) {
            val tags = deviceTagsByBookId[entry.bookId].orEmpty()
            if (query.tag !in tags) return@filter false
        }
        if (entry.durationSeconds <= 0 && query.countOf(entry) <= 0) return@filter false
        if (query.kinds.isNotEmpty() && query.countOf(entry) <= 0) return@filter false
        true
    }.map { entry ->
        if (query.kinds.isEmpty() || entry.markTimes.isEmpty()) return@map entry
        val times = query.kinds.mapNotNull(entry.markTimes::get)
        entry.copy(
            firstRecordAt = times.minOfOrNull { it.first } ?: 0L,
            lastActivityAt = times.maxOfOrNull { it.last } ?: 0L,
        )
    }.sortedWith(query.sortComparator())
}

/** Metric summary cards matching iOS `ArchiveSummaryCard`. */
enum class ArchiveSummaryCard(val wire: String) {
    DURATION("duration"),
    DAYS("days"),
    WORDS("words"),
    BOOKS("books"),
    AVERAGE("average"),
    PEAK("peak"),
    STREAK("streak"),
    FINISHED("finished"),
    ;

    companion object {
        val DEFAULT_ORDER: List<ArchiveSummaryCard> = listOf(
            DAYS, AVERAGE, WORDS, BOOKS, DURATION, PEAK, STREAK, FINISHED,
        )
        val DEFAULTS: Set<ArchiveSummaryCard> = setOf(DAYS, AVERAGE, WORDS, BOOKS)

        fun fromWire(raw: String): ArchiveSummaryCard? = entries.firstOrNull { it.wire == raw }
    }
}

sealed interface ArchiveMetricContent
data class ArchiveCardContent(val value: String, val unit: String? = null) : ArchiveMetricContent
data class ArchiveDurationContent(val seconds: Int) : ArchiveMetricContent

fun formatWordCountInTenThousands(count: Int): String =
    String.format(Locale.US, "%.1f", count / 10_000.0).removeSuffix(".0")

internal fun archiveWordMetric(words: Int, english: Boolean): ArchiveCardContent = when {
    words < 10_000 -> ArchiveCardContent(String.format(Locale.US, "%,d", words), if (english) "words" else "字")
    english -> ArchiveCardContent(String.format(Locale.US, "%.1f", words / 1_000.0).removeSuffix(".0"), "k words")
    else -> ArchiveCardContent(formatWordCountInTenThousands(words), "万字")
}

fun formatArchiveWordsLong(words: Int, english: Boolean): String {
    val metric = archiveWordMetric(words, english)
    val separator = if (english && words < 10_000) " " else ""
    return metric.value + separator + metric.unit
}

private fun cardWordsValue(summary: ArchiveSummary, range: ArchiveStatsRange, selectedDay: String?): Int? {
    val scopeWords = summary.scopeWordsRead
    if (scopeWords != null && scopeWords > 0) return scopeWords
    if (range == ArchiveStatsRange.ALL && selectedDay == null && summary.totalWordsRead > 0) {
        return summary.totalWordsRead
    }
    return null
}

fun summaryCardContent(
    card: ArchiveSummaryCard,
    snapshot: ArchiveStatsSnapshot,
    range: ArchiveStatsRange,
    selectedDay: String?,
    english: Boolean,
): ArchiveMetricContent {
    val summary = snapshot.summary
    val seconds = summary.scopeSeconds
    val days = summary.totalReadingDays
    return when (card) {
        ArchiveSummaryCard.DURATION -> ArchiveDurationContent(seconds)
        ArchiveSummaryCard.DAYS -> ArchiveCardContent(
            days.toString(),
            if (english) "d" else "天",
        )
        ArchiveSummaryCard.WORDS -> {
            val words = cardWordsValue(summary, range, selectedDay)
            if (words == null) ArchiveCardContent("—") else archiveWordMetric(words, english)
        }
        ArchiveSummaryCard.BOOKS -> ArchiveCardContent(
            summary.booksRead.toString(),
            if (english) "books" else "本",
        )
        ArchiveSummaryCard.AVERAGE -> if (days > 0) {
            ArchiveDurationContent(seconds / days)
        } else {
            ArchiveCardContent("—")
        }
        ArchiveSummaryCard.PEAK -> {
            val peak = snapshot.daily.maxOfOrNull { it.durationSeconds }?.takeIf { it > 0 }
            if (peak != null) ArchiveDurationContent(peak) else ArchiveCardContent("—")
        }
        ArchiveSummaryCard.STREAK -> ArchiveCardContent(
            summary.scopeLongestStreak.toString(),
            if (english) "d" else "天",
        )
        ArchiveSummaryCard.FINISHED -> ArchiveCardContent(
            summary.scopeFinishedBooks.toString(),
            if (english) "books" else "本",
        )
    }
}

private fun formatDeltaDays(n: Int, english: Boolean): String = if (english) "$n days" else "${n}天"
private fun formatDeltaBooks(n: Int, english: Boolean): String = if (english) "$n books" else "${n}本"

fun summaryCardComparison(
    card: ArchiveSummaryCard,
    current: ArchiveStatsSnapshot,
    previous: ArchiveStatsSnapshot?,
    selectedDay: String?,
    english: Boolean,
): String? {
    if (selectedDay != null || previous == null) return null
    val cur = current.summary
    val prev = previous.summary
    val pair = when (card) {
        ArchiveSummaryCard.DURATION -> {
            val d = cur.scopeSeconds - prev.scopeSeconds
            d to formatArchiveDuration(kotlin.math.abs(d), english)
        }
        ArchiveSummaryCard.DAYS -> {
            val d = cur.totalReadingDays - prev.totalReadingDays
            d to formatDeltaDays(kotlin.math.abs(d), english)
        }
        ArchiveSummaryCard.BOOKS -> {
            val d = cur.booksRead - prev.booksRead
            d to formatDeltaBooks(kotlin.math.abs(d), english)
        }
        ArchiveSummaryCard.AVERAGE -> {
            val curAvg = if (cur.totalReadingDays > 0) cur.scopeSeconds / cur.totalReadingDays else 0
            val prevAvg = if (prev.totalReadingDays > 0) prev.scopeSeconds / prev.totalReadingDays else 0
            val d = curAvg - prevAvg
            d to formatArchiveDuration(kotlin.math.abs(d), english)
        }
        ArchiveSummaryCard.STREAK -> {
            val d = cur.scopeLongestStreak - prev.scopeLongestStreak
            d to formatDeltaDays(kotlin.math.abs(d), english)
        }
        ArchiveSummaryCard.WORDS -> {
            val curWords: Int? = if (cur.scopeSeconds == 0 && cur.totalReadingDays == 0) 0 else cur.scopeWordsRead
            val prevWords: Int? = if (prev.scopeSeconds == 0 && prev.totalReadingDays == 0) 0 else prev.scopeWordsRead
            if (curWords == null || prevWords == null) {
                null
            } else {
                val d = curWords - prevWords
                d to formatArchiveWordsLong(kotlin.math.abs(d), english)
            }
        }
        ArchiveSummaryCard.FINISHED -> {
            val d = cur.scopeFinishedBooks - prev.scopeFinishedBooks
            d to formatDeltaBooks(kotlin.math.abs(d), english)
        }
        ArchiveSummaryCard.PEAK -> null
    } ?: return null

    val (delta, formattedAbs) = pair
    val sign = if (delta > 0) "+" else if (delta < 0) "−" else ""
    val change = "$sign$formattedAbs"
    return if (english) "$change vs. previous period" else "较上期 $change"
}

/** Previous equal-elapsed period bounds matching iOS `loadComparison`. */
fun comparisonDateBounds(
    fromIso: String?,
    toIso: String?,
    range: ArchiveStatsRange,
    offset: Int,
    today: LocalDate = LocalDate.now(),
): Pair<String, String>? {
    if (range == ArchiveStatsRange.ALL || fromIso == null || toIso == null) return null
    val from = runCatching { LocalDate.parse(fromIso) }.getOrNull() ?: return null
    val to = runCatching { LocalDate.parse(toIso) }.getOrNull() ?: return null
    val start = when (range) {
        ArchiveStatsRange.WEEK -> from.minusWeeks(1)
        ArchiveStatsRange.MONTH -> from.minusMonths(1)
        ArchiveStatsRange.YEAR -> from.minusYears(1)
        ArchiveStatsRange.ALL -> return null
    }
    val lastPreviousDay = from.minusDays(1)
    val effectiveTo = minOf(to, today)
    val elapsed = ChronoUnit.DAYS.between(from, effectiveTo).coerceAtLeast(0L)
    val matched = start.plusDays(elapsed)
    val end = if (offset == 0) minOf(matched, lastPreviousDay) else lastPreviousDay
    return start.toString() to end.toString()
}
