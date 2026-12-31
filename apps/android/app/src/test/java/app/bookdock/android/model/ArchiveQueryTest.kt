package app.bookdock.android.model

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveQueryTest {
    private fun stat(
        id: String,
        title: String = id,
        duration: Int = 120,
        highlights: Int = 0,
        ideas: Int = 0,
        bookmarks: Int = 0,
        reviews: Int = 0,
        lastActivityAt: Long = 0L,
        firstRecordAt: Long = 0L,
        readStatus: String? = null,
    ) = ArchiveBookStat(
        bookId = id,
        title = title,
        durationSeconds = duration,
        highlights = highlights,
        ideas = ideas,
        bookmarks = bookmarks,
        reviews = reviews,
        lastActivityAt = lastActivityAt,
        firstRecordAt = firstRecordAt,
        readStatus = readStatus,
    )

    @Test
    fun queryParamsMatchServerSchemaAndIOS() {
        val q = ArchiveBookQuery(
            search = "  三体  ",
            kinds = setOf(ArchiveRecordKind.BOOKMARK, ArchiveRecordKind.HIGHLIGHT),
            statuses = setOf(ReaderReadStatus.READING, ReaderReadStatus.FINISHED),
            tag = "科幻",
            sort = ArchiveBookSort.DURATION,
        )
        assertEquals("三体", q.trimmedSearch)
        assertEquals("bookmark,highlight", q.typeParam)
        assertEquals("finished,reading", q.readStatusParam)
        assertEquals("reading-time", q.sort.wire)
        assertTrue(q.hasActiveFilters)
        assertEquals(null, ArchiveBookQuery().typeParam)
        assertFalse(ArchiveBookQuery().hasActiveFilters)
        assertEquals(200, ArchiveBookQuery(search = "a".repeat(300)).trimmedSearch.length)
    }

    @Test
    fun filterLocalArchiveBooksRespectsKindsStatusTagAndSearch() {
        val items = listOf(
            stat("a", title = "三体", highlights = 3, bookmarks = 1, readStatus = "reading"),
            stat("b", title = "三体II", highlights = 5, readStatus = "finished"),
            stat("c", title = "活着", bookmarks = 2, readStatus = "reading"),
            stat("d", title = "零记录", duration = 0, readStatus = "reading"),
        )
        val tags = mapOf("a" to listOf("科幻"), "b" to listOf("文学"))
        val result = filterLocalArchiveBooks(
            items,
            ArchiveBookQuery(
                search = "三体",
                kinds = setOf(ArchiveRecordKind.BOOKMARK),
                statuses = setOf(ReaderReadStatus.READING),
                tag = "科幻",
            ),
            tags,
        )
        assertEquals(listOf("a"), result.map { it.bookId })
    }

    @Test
    fun sortUsesSelectedKindCountsAndDefaultDirections() {
        val items = listOf(
            stat("highlightsOnly", highlights = 10, bookmarks = 1),
            stat("bookmarkHeavy", highlights = 1, bookmarks = 6),
        )
        val mostBookmarks = filterLocalArchiveBooks(
            items,
            ArchiveBookQuery(kinds = setOf(ArchiveRecordKind.BOOKMARK), sort = ArchiveBookSort.MOST),
        )
        assertEquals(listOf("bookmarkHeavy", "highlightsOnly"), mostBookmarks.map { it.bookId })

        val durationThenCount = listOf(
            stat("d1", duration = 300, highlights = 1),
            stat("d2", duration = 300, highlights = 5),
        )
        val sorted = filterLocalArchiveBooks(durationThenCount, ArchiveBookQuery(sort = ArchiveBookSort.DURATION))
        assertEquals(listOf("d2", "d1"), sorted.map { it.bookId })
    }

    @Test
    fun earliestSortPushesMissingFirstRecordToEnd() {
        val items = listOf(
            stat("unknown", firstRecordAt = 0L),
            stat("late", firstRecordAt = 200L),
            stat("early", firstRecordAt = 100L),
        )
        val sorted = items.sortedWith(ArchiveBookQuery(sort = ArchiveBookSort.EARLIEST).sortComparator())
        assertEquals(listOf("early", "late", "unknown"), sorted.map { it.bookId })
    }

    @Test
    fun summaryCardDefaultsAndContents() {
        assertEquals(8, ArchiveSummaryCard.DEFAULT_ORDER.size)
        assertEquals(setOf(ArchiveSummaryCard.DAYS, ArchiveSummaryCard.AVERAGE, ArchiveSummaryCard.WORDS, ArchiveSummaryCard.BOOKS), ArchiveSummaryCard.DEFAULTS)

        val snap = ArchiveStatsSnapshot(
            summary = ArchiveSummary(
                scopeSeconds = 9000,
                totalReadingDays = 3,
                booksRead = 2,
                scopeLongestStreak = 2,
                scopeFinishedBooks = 1,
                scopeWordsRead = 12_300,
                totalWordsRead = 500_000,
            ),
            daily = listOf(ArchiveDailyPoint("2026-12-28", 6000), ArchiveDailyPoint("2026-12-29", 3000)),
        )
        assertEquals(ArchiveDurationContent(9000), summaryCardContent(ArchiveSummaryCard.DURATION, snap, ArchiveStatsRange.WEEK, null, false))
        assertEquals(ArchiveDurationContent(3000), summaryCardContent(ArchiveSummaryCard.AVERAGE, snap, ArchiveStatsRange.WEEK, null, false))
        assertEquals(ArchiveDurationContent(6000), summaryCardContent(ArchiveSummaryCard.PEAK, snap, ArchiveStatsRange.WEEK, null, false))
        assertEquals(ArchiveCardContent("1.2", "万字"), summaryCardContent(ArchiveSummaryCard.WORDS, snap, ArchiveStatsRange.WEEK, null, false))
        assertEquals(ArchiveCardContent("1", "本"), summaryCardContent(ArchiveSummaryCard.FINISHED, snap, ArchiveStatsRange.WEEK, null, false))

        // Words fall back to all-time words only on ALL without selectedDay
        val noScopeWords = snap.copy(summary = snap.summary.copy(scopeWordsRead = 0))
        assertEquals(ArchiveCardContent("—"), summaryCardContent(ArchiveSummaryCard.WORDS, noScopeWords, ArchiveStatsRange.WEEK, null, false))
        assertEquals(ArchiveCardContent("50", "万字"), summaryCardContent(ArchiveSummaryCard.WORDS, noScopeWords, ArchiveStatsRange.ALL, null, false))
        assertEquals(ArchiveCardContent("—"), summaryCardContent(ArchiveSummaryCard.WORDS, noScopeWords, ArchiveStatsRange.ALL, "2026-12-28", false))

        val empty = ArchiveStatsSnapshot(summary = ArchiveSummary(totalReadingDays = 0))
        assertEquals(ArchiveCardContent("—"), summaryCardContent(ArchiveSummaryCard.AVERAGE, empty, ArchiveStatsRange.WEEK, null, false))
        assertEquals(ArchiveCardContent("—"), summaryCardContent(ArchiveSummaryCard.PEAK, empty, ArchiveStatsRange.WEEK, null, false))
    }

    @Test
    fun comparisonDeltaMatchesIOSRules() {
        val current = ArchiveStatsSnapshot(
            summary = ArchiveSummary(
                scopeSeconds = 9000, totalReadingDays = 4, booksRead = 3,
                scopeLongestStreak = 4, scopeFinishedBooks = 1, scopeWordsRead = 200,
            ),
            daily = listOf(ArchiveDailyPoint("2026-12-28", 9000)),
        )
        val previous = ArchiveStatsSnapshot(
            summary = ArchiveSummary(
                scopeSeconds = 6000, totalReadingDays = 2, booksRead = 1,
                scopeLongestStreak = 2, scopeFinishedBooks = 0, scopeWordsRead = 500,
            ),
            daily = listOf(ArchiveDailyPoint("2026-12-21", 6000)),
        )
        assertEquals("较上期 +50分钟", summaryCardComparison(ArchiveSummaryCard.DURATION, current, previous, null, false))
        assertEquals("+50m vs. previous period", summaryCardComparison(ArchiveSummaryCard.DURATION, current, previous, null, true))
        // Average: cur 2250s, prev 3000s => delta -750s (-12.5m -> -12m display)
        assertEquals("较上期 −12分钟", summaryCardComparison(ArchiveSummaryCard.AVERAGE, current, previous, null, false))
        assertEquals("较上期 +2天", summaryCardComparison(ArchiveSummaryCard.DAYS, current, previous, null, false))
        assertEquals("较上期 −300字", summaryCardComparison(ArchiveSummaryCard.WORDS, current, previous, null, false))
        assertEquals("较上期 +1本", summaryCardComparison(ArchiveSummaryCard.FINISHED, current, previous, null, false))
        assertNull(summaryCardComparison(ArchiveSummaryCard.PEAK, current, previous, null, false))
        assertNull(summaryCardComparison(ArchiveSummaryCard.DURATION, current, previous, "2026-12-28", false))
        assertNull(summaryCardComparison(ArchiveSummaryCard.DURATION, current, null, null, false))

        // Unknown previous words on a non-empty period -> suppress comparison
        val unknownWords = previous.copy(summary = previous.summary.copy(scopeWordsRead = null))
        assertNull(summaryCardComparison(ArchiveSummaryCard.WORDS, current, unknownWords, null, false))
    }

    @Test
    fun comparisonDateBoundsMatchIOSLoadComparison() {
        val today = LocalDate.parse("2026-12-30") // Wednesday
        // Week to date: Mon Dec 28 .. Wed Dec 30 -> prev week Mon Dec 21 .. Wed Dec 23
        assertEquals(
            "2026-12-21" to "2026-12-23",
            comparisonDateBounds("2026-12-28", "2026-12-30", ArchiveStatsRange.WEEK, 0, today),
        )
        // Past full week: Mon Dec 21 .. Sun Dec 27 -> Mon Dec 14 .. Sun Dec 20
        assertEquals(
            "2026-12-14" to "2026-12-20",
            comparisonDateBounds("2026-12-21", "2026-12-27", ArchiveStatsRange.WEEK, -1, today),
        )
        // Month length clamp: Mar 1..Mar 30 offset 0 vs Feb (28 days) -> Feb 1..Feb 28
        assertEquals(
            "2026-02-01" to "2026-02-28",
            comparisonDateBounds("2026-03-01", "2026-03-30", ArchiveStatsRange.MONTH, 0, LocalDate.parse("2026-03-30")),
        )
        assertNull(comparisonDateBounds(null, null, ArchiveStatsRange.ALL, 0, today))
    }
}
