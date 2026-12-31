package app.bookdock.android.data.device

import app.bookdock.android.model.ArchiveStatsRange
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.ReadingCompletion
import app.bookdock.android.model.ReadingSession
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DeviceReadingStatisticsTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 29)

    private fun book(id: String, title: String) = DeviceBook(
        id = id,
        title = title,
        fileName = "$id.epub",
        format = "epub",
        authors = listOf("Author"),
    )

    @Test
    fun notesCountAsIdeasAndSortBySelectedRecordDates() {
        val marks = DeviceReadingStatistics.MarkCounts().apply {
            add(app.bookdock.android.model.ReaderMarkType.NOTE, 200)
            add(app.bookdock.android.model.ReaderMarkType.NOTE, 100)
            add(app.bookdock.android.model.ReaderMarkType.BOOKMARK, 300)
        }
        val stats = DeviceReadingStatistics.compute(
            listOf(book("b", "Title")), emptyMap(), emptyList(), emptyList(),
            ArchiveStatsRange.ALL, markCountsByBook = mapOf("b" to marks),
        )
        assertEquals(2, stats.summary.totalNotes)
        val query = app.bookdock.android.model.ArchiveBookQuery(kinds = setOf(app.bookdock.android.model.ArchiveRecordKind.IDEA))
        val row = app.bookdock.android.model.filterLocalArchiveBooks(stats.byBook, query).single()
        assertEquals(100L, row.firstRecordAt)
        assertEquals(200L, row.lastActivityAt)
    }

    @Test
    fun compute_distinguishesReadingDaysThresholdFromTotalDuration() {
        val books = listOf(book("b1", "Three Body"))
        val memberships = mapOf(
            "b1" to DeviceCatalogMembership(
                categoryPath = listOf("Fiction", "Sci-Fi"),
                tags = listOf("Classic", "Hugo"),
            ),
        )
        val sessions = listOf(
            // 30s on 2026-12-27 -> counts toward totalSeconds, NOT reading days
            ReadingSession(id = "s1", bookId = "b1", date = "2026-12-27", durationSeconds = 30, timezone = "UTC"),
            // 120s on 2026-12-28 -> qualifies as reading day
            ReadingSession(id = "s2", bookId = "b1", date = "2026-12-28", durationSeconds = 120, timezone = "UTC"),
            // 600s on 2026-12-29 -> qualifies as reading day
            ReadingSession(id = "s3", bookId = "b1", date = "2026-12-29", durationSeconds = 600, timezone = "UTC"),
        )
        val completions = listOf(
            ReadingCompletion(
                id = "c1",
                bookId = "b1",
                completedAt = today.atStartOfDay(zone).plusHours(10).toInstant().toEpochMilli(),
            ),
        )

        val snap = DeviceReadingStatistics.compute(
            books = books,
            memberships = memberships,
            sessions = sessions,
            completions = completions,
            range = ArchiveStatsRange.WEEK,
            today = today,
            zone = zone,
        )

        assertEquals(750, snap.summary.totalSeconds)
        assertEquals(600, snap.summary.todaySeconds)
        assertEquals(2, snap.summary.totalReadingDays)
        assertEquals(2, snap.summary.currentStreak)
        assertEquals(2, snap.summary.longestStreak)
        assertEquals(1, snap.summary.booksRead)
        assertEquals(1, snap.summary.yearlyFinishedBooks)
        assertEquals(setOf("device:b1"), snap.daily.single { it.date == today.toString() }.finishedBookIds)
        assertEquals(listOf("Fiction / Sci-Fi"), snap.byCategory.map { it.label })
        assertEquals(setOf("Classic", "Hugo"), snap.byTag.map { it.name }.toSet())
        assertEquals(1, snap.byCategory.single().bookCount)
        assertEquals(listOf(1, 1), snap.byTag.map { it.bookCount })
    }

    @Test
    fun compute_totalReadingDaysIsScopedToSelectedRange() {
        val books = listOf(book("b1", "Book"))
        val sessions = listOf(
            // Previous week: 180s (qualified day, outside selected week)
            ReadingSession(id = "s0", bookId = "b1", date = "2026-12-20", durationSeconds = 180, timezone = "UTC"),
            // Selected week (Mon 2026-12-28 .. Tue 2026-12-29): two short sessions merging to 110s on Mon
            ReadingSession(id = "s1", bookId = "b1", date = "2026-12-28", durationSeconds = 60, timezone = "UTC", startedAt = null),
            ReadingSession(id = "s2", bookId = "b1", date = "2026-12-28", durationSeconds = 50, timezone = "UTC", startedAt = null),
        )
        val snap = DeviceReadingStatistics.compute(
            books = books,
            memberships = emptyMap(),
            sessions = sessions,
            completions = emptyList(),
            range = ArchiveStatsRange.WEEK,
            today = today,
            zone = zone,
        )
        assertEquals(1, snap.summary.totalReadingDays)
        assertEquals(1, snap.byBook.single().days)
        assertEquals(110, snap.summary.weekSeconds)
        assertEquals(290, snap.summary.totalSeconds)
    }
}
