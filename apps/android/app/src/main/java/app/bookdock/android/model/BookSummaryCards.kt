package app.bookdock.android.model

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/** Per-book data-tab cards matching iOS `BookSummaryCard`. */
enum class BookSummaryCard(val wire: String) {
    DURATION("duration"),
    DAYS("days"),
    AVERAGE("average"),
    PEAK("peak"),
    WORDS("words"),
    STREAK("streak"),
    REMAINING("remaining"),
    STARTED("started"),
    PACE("pace"),
    ;

    companion object {
        val DEFAULT_ORDER: List<BookSummaryCard> = listOf(
            DURATION, DAYS, AVERAGE, WORDS, PEAK, STREAK, REMAINING, STARTED, PACE,
        )
        val DEFAULTS: Set<BookSummaryCard> = setOf(DURATION, DAYS, AVERAGE, WORDS)

        fun fromWire(raw: String): BookSummaryCard? = entries.firstOrNull { it.wire == raw }
    }
}

fun bookLongestStreak(daily: List<ArchiveDailyPoint>): Int {
    val dates = daily.filter { it.durationSeconds >= 60 }
        .mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }
        .distinct()
        .sorted()
    if (dates.isEmpty()) return 0
    var best = 1
    var current = 1
    for (i in 1 until dates.size) {
        val diff = ChronoUnit.DAYS.between(dates[i - 1], dates[i])
        if (diff == 1L) {
            current += 1
            if (current > best) best = current
        } else if (diff > 1L) {
            current = 1
        }
    }
    return best
}

private fun bookWordsCard(words: Int?, english: Boolean): ArchiveCardContent {
    if (words == null || words <= 0) return ArchiveCardContent("—")
    return when {
        !english && words >= 10_000 -> ArchiveCardContent(formatWordCountInTenThousands(words), "万字")
        !english -> ArchiveCardContent(words.toString(), "字")
        else -> ArchiveCardContent(formatArchiveWordsLong(words, true))
    }
}

fun bookSummaryCardContent(
    card: BookSummaryCard,
    detail: BookArchiveDetail,
    english: Boolean,
): ArchiveCardContent {
    val totalSeconds = detail.totalSeconds
    val days = detail.readingDays
    return when (card) {
        BookSummaryCard.DURATION -> ArchiveCardContent(formatArchiveDuration(totalSeconds, english))
        BookSummaryCard.DAYS -> ArchiveCardContent(days.toString(), if (english) "d" else "天")
        BookSummaryCard.AVERAGE -> if (days > 0) {
            ArchiveCardContent(formatArchiveDuration(totalSeconds / days, english))
        } else {
            ArchiveCardContent("—")
        }
        BookSummaryCard.PEAK -> {
            val best = detail.daily.filter { it.durationSeconds > 0 }.maxOfOrNull { it.durationSeconds }
            if (best != null) ArchiveCardContent(formatArchiveDuration(best, english)) else ArchiveCardContent("—")
        }
        BookSummaryCard.WORDS -> bookWordsCard(detail.totalWordsRead, english)
        BookSummaryCard.STREAK -> ArchiveCardContent(
            bookLongestStreak(detail.daily).toString(),
            if (english) "d" else "天",
        )
        BookSummaryCard.REMAINING -> {
            val rem = detail.remainingSeconds?.takeIf { it > 0 }
            if (rem != null) ArchiveCardContent(formatArchiveDuration(rem, english)) else ArchiveCardContent("—")
        }
        BookSummaryCard.STARTED -> ArchiveCardContent(detail.earliestDate?.takeIf { it.isNotBlank() } ?: "—")
        BookSummaryCard.PACE -> {
            val words = detail.totalWordsRead
            if (words != null && words > 0 && totalSeconds > 0) {
                val secondsPerThousand = (totalSeconds.toDouble() / words.toDouble() * 1000.0).roundToInt()
                when {
                    secondsPerThousand in 1..59 -> ArchiveCardContent(secondsPerThousand.toString(), if (english) "s" else "秒")
                    secondsPerThousand in 60..3599 -> ArchiveCardContent(
                        String.format(Locale.US, "%.1f", secondsPerThousand / 60.0),
                        if (english) "Minutes" else "分钟",
                    )
                    secondsPerThousand >= 3600 -> ArchiveCardContent(formatArchiveDuration(secondsPerThousand, english))
                    else -> ArchiveCardContent("—")
                }
            } else {
                ArchiveCardContent("—")
            }
        }
    }
}
