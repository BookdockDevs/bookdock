package app.bookdock.android.model

import org.junit.Assert.assertEquals
import org.junit.Test

class BookSummaryCardsTest {
    private fun detail(
        seconds: Int = 9000,
        days: Int = 3,
        daily: List<ArchiveDailyPoint> = listOf(ArchiveDailyPoint("2026-12-28", 6000)),
        words: Int? = null,
        remaining: Int? = null,
        earliest: String? = "2026-12-01",
    ) = BookArchiveDetail(
        bookId = "b1",
        title = "Book",
        author = "Author",
        totalSeconds = seconds,
        readingDays = days,
        daily = daily,
        totalWordsRead = words,
        remainingSeconds = remaining,
        earliestDate = earliest,
    )

    @Test
    fun defaultsMatchIOS() {
        assertEquals(
            listOf(
                BookSummaryCard.DURATION, BookSummaryCard.DAYS, BookSummaryCard.AVERAGE,
                BookSummaryCard.WORDS, BookSummaryCard.PEAK, BookSummaryCard.STREAK,
                BookSummaryCard.REMAINING, BookSummaryCard.STARTED, BookSummaryCard.PACE,
            ),
            BookSummaryCard.DEFAULT_ORDER,
        )
        assertEquals(setOf(BookSummaryCard.DURATION, BookSummaryCard.DAYS, BookSummaryCard.AVERAGE, BookSummaryCard.WORDS), BookSummaryCard.DEFAULTS)
    }

    @Test
    fun streakCountsOnlyQualifiedDaysAndBreaksGaps() {
        val daily = listOf(
            ArchiveDailyPoint("2026-12-25", 30), // <60s ignored
            ArchiveDailyPoint("2026-12-26", 120),
            ArchiveDailyPoint("2026-12-27", 120),
            ArchiveDailyPoint("2026-12-28", 0), // gap
            ArchiveDailyPoint("2026-12-29", 300),
            ArchiveDailyPoint("2026-12-30", 300),
        )
        assertEquals(2, bookLongestStreak(daily))
        assertEquals(0, bookLongestStreak(emptyList()))
    }

    @Test
    fun summaryCardsMatchIOSFormulasAndPlaceholders() {
        val d = detail()
        assertEquals(ArchiveDurationContent(9000), bookSummaryCardContent(BookSummaryCard.DURATION, d, false))
        assertEquals(ArchiveCardContent("3", "天"), bookSummaryCardContent(BookSummaryCard.DAYS, d, false))
        assertEquals(ArchiveDurationContent(3000), bookSummaryCardContent(BookSummaryCard.AVERAGE, d, false))
        assertEquals(ArchiveDurationContent(6000), bookSummaryCardContent(BookSummaryCard.PEAK, d, false))
        assertEquals(ArchiveCardContent("—"), bookSummaryCardContent(BookSummaryCard.AVERAGE, detail(days = 0), false))
        assertEquals(ArchiveCardContent("—"), bookSummaryCardContent(BookSummaryCard.PEAK, detail(daily = listOf(ArchiveDailyPoint("2026-12-28", 0))), false))
        assertEquals(ArchiveCardContent("2026-12-01"), bookSummaryCardContent(BookSummaryCard.STARTED, d, false))
        assertEquals(ArchiveCardContent("—"), bookSummaryCardContent(BookSummaryCard.STARTED, detail(earliest = null), false))
        assertEquals(ArchiveDurationContent(1800), bookSummaryCardContent(BookSummaryCard.REMAINING, detail(remaining = 1800), false))
        assertEquals(ArchiveCardContent("—"), bookSummaryCardContent(BookSummaryCard.REMAINING, detail(remaining = 0), false))
        assertEquals(ArchiveCardContent("1.2", "万字"), bookSummaryCardContent(BookSummaryCard.WORDS, detail(words = 12_300), false))
    }

    @Test
    fun paceCardFormatsThreeTiersLikeIOS() {
        // 50s per 1k words
        assertEquals(ArchiveCardContent("50", "秒"), bookSummaryCardContent(BookSummaryCard.PACE, detail(seconds = 5000, words = 100_000), false))
        // 600s per 1k words -> 10.0 Minutes
        assertEquals(ArchiveCardContent("10.0", "分钟"), bookSummaryCardContent(BookSummaryCard.PACE, detail(seconds = 6000, words = 10_000), false))
        assertEquals(ArchiveCardContent("10.0", "Minutes"), bookSummaryCardContent(BookSummaryCard.PACE, detail(seconds = 6000, words = 10_000), true))
        // 7200s per 1k words -> duration format
        assertEquals(ArchiveDurationContent(7200), bookSummaryCardContent(BookSummaryCard.PACE, detail(seconds = 7200, words = 1000), false))
        assertEquals(ArchiveCardContent("—"), bookSummaryCardContent(BookSummaryCard.PACE, detail(seconds = 5000, words = null), false))
    }
}
