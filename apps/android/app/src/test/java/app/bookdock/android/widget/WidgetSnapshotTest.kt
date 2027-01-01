package app.bookdock.android.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WidgetSnapshotTest {
    @Test
    fun jsonRoundTripPreservesSnapshotAndIgnoresTimestampForEquality() {
        val base = WidgetSnapshot.create(
            date = LocalDate.of(2027, 1, 6),
            updatedAtMs = 1_000L,
            goals = WidgetGoalSnapshot(
                todaySeconds = 1800,
                weekSeconds = 5400,
                yearlyFinishedBooks = 3,
                currentStreak = 4,
                goals = WidgetGoalsConfig(dailyMinutes = 30, weeklyMinutes = 240, yearlyBooks = 12),
            ),
            recentBook = WidgetBookSnapshot(
                source = "server",
                bookId = "book-1",
                title = "未来简史",
                author = "尤瓦尔·赫拉利",
                progress = 0.42,
                coverFileName = "server-book-1.jpg",
                ambientColor = WidgetColorRGBA(0.2, 0.4, 0.5, 1.0),
                ownerKey = "https://example.com#u1",
            ),
            weekStats = WidgetStatsBucket(durationSeconds = 5400, readingDays = 3),
            monthStats = WidgetStatsBucket(durationSeconds = 7200, readingDays = 5),
            yearStats = WidgetStatsBucket(durationSeconds = 14400, finishedBooks = 3),
            allTimeStats = WidgetStatsBucket(
                durationSeconds = 36000,
                finishedBooks = 10,
                readingDays = 25,
                totalBooks = 15,
                totalWordsRead = 250000,
                longestStreak = 7,
            ),
            recentDaily = listOf(WidgetDailyBar("2027-01-06", 1800)),
        )

        val decoded = WidgetSnapshot.fromJson(base.toJson())
        assertNotNull(decoded)
        assertEquals(base, decoded)

        val laterTimestamp = base.copy(updatedAtMs = 99_999L)
        assertTrue(base.isContentEqual(laterTimestamp))
        assertFalse(base.isContentEqual(base.copy(goals = base.goals.copy(todaySeconds = 2000))))
    }

    @Test
    fun projectedZeroesExpiredCountersAndAppliesStreakGrace() {
        val snapshot = WidgetSnapshot.create(
            date = LocalDate.of(2026, 12, 31),
            goals = WidgetGoalSnapshot(
                todaySeconds = 1200,
                weekSeconds = 3600,
                yearlyFinishedBooks = 5,
                currentStreak = 6,
                goals = WidgetGoalsConfig(dailyMinutes = 30),
            ),
            recentBook = null,
            weekStats = WidgetStatsBucket(durationSeconds = 3600, readingDays = 2),
            monthStats = WidgetStatsBucket(durationSeconds = 12000),
            yearStats = WidgetStatsBucket(durationSeconds = 40000, finishedBooks = 5),
            allTimeStats = WidgetStatsBucket(durationSeconds = 90000, finishedBooks = 12),
            recentDaily = listOf(WidgetDailyBar("2026-12-31", 1200)),
        )

        // Next day (still same week? 2026-12-31 is Thursday, 2027-01-01 is Friday):
        // today resets, streak survives because yesterday had reading, month/year roll over.
        val nextDay = snapshot.projected(LocalDate.of(2027, 1, 1))
        assertEquals(0, nextDay.goals.todaySeconds)
        assertEquals(6, nextDay.goals.currentStreak)
        assertEquals(3600, nextDay.goals.weekSeconds)
        assertEquals(0, nextDay.monthStats?.durationSeconds)
        assertEquals(0, nextDay.yearStats?.durationSeconds)
        assertEquals(0, nextDay.goals.yearlyFinishedBooks)
        assertEquals(90000, nextDay.allTimeStats.durationSeconds)

        // Two days later and next Monday: streak clears, week clears.
        val nextWeek = snapshot.projected(LocalDate.of(2027, 1, 4))
        assertEquals(0, nextWeek.goals.currentStreak)
        assertEquals(0, nextWeek.goals.weekSeconds)
        assertEquals(0, nextWeek.weekStats.durationSeconds)
        assertTrue(nextWeek.recentDaily.isEmpty())

        // Single midnight with zero reading yesterday clears streak immediately.
        val unreadYesterday = snapshot.copy(goals = snapshot.goals.copy(todaySeconds = 0))
        assertEquals(0, unreadYesterday.projected(LocalDate.of(2027, 1, 1)).goals.currentStreak)
    }

    @Test
    fun deepLinkRoundTripAndValidation() {
        assertEquals(BookDockDeepLink.Archive, BookDockDeepLink.parse(BookDockDeepLink.Archive.toUriString()))
        assertEquals(BookDockDeepLink.ArchiveGoals, BookDockDeepLink.parse(BookDockDeepLink.ArchiveGoals.toUriString()))
        assertEquals(
            BookDockDeepLink.ArchiveStats("month"),
            BookDockDeepLink.parse(BookDockDeepLink.ArchiveStats("month").toUriString()),
        )
        assertEquals(
            BookDockDeepLink.Book("device", "abc-123"),
            BookDockDeepLink.parse(BookDockDeepLink.Book("device", "abc-123").toUriString()),
        )
        assertEquals(
            BookDockDeepLink.Book("server", "book_9"),
            BookDockDeepLink.parse(BookDockDeepLink.Book("server", "book_9").toUriString()),
        )
        assertNull(BookDockDeepLink.parse("https://bookdock.app/archive"))
        assertNull(BookDockDeepLink.parse("bookdock://book/unknown/123"))
        assertNull(BookDockDeepLink.parse("bookdock://book/device"))
    }

    @Test
    fun alignWeekBarsMapsDatesToMondayThroughSundayAndExcludesOtherWeeks() {
        val weekKey = "2026-12-28" // Monday
        val bars = listOf(
            WidgetDailyBar("2026-12-27", 999), // previous Sunday -> ignored
            WidgetDailyBar("2026-12-29", 600), // Tuesday -> index 1
            WidgetDailyBar("2027-01-01", 2700), // Friday -> index 4
            WidgetDailyBar("2027-01-04", 1200), // next Monday -> ignored
        )
        assertEquals(
            listOf(0, 600, 0, 0, 2700, 0, 0),
            WidgetSnapshot.alignWeekBars(bars, weekKey),
        )
    }
}
