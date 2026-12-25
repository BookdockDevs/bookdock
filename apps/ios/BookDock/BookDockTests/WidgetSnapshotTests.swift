import Foundation
import XCTest

@testable import BookDock

final class WidgetSnapshotTests: XCTestCase {
    private var utcCalendar: Calendar {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        return cal
    }

    private func makeDate(_ year: Int, _ month: Int, _ day: Int, _ hour: Int = 12) -> Date {
        utcCalendar.date(from: DateComponents(year: year, month: month, day: day, hour: hour))!
    }

    private func makeSnapshot(at date: Date, todaySeconds: Int = 1800, streak: Int = 5) -> WidgetSnapshot {
        WidgetSnapshot(
            updatedAt: date,
            calendar: utcCalendar,
            goals: WidgetGoalSnapshot(
                todaySeconds: todaySeconds,
                weekSeconds: 7200,
                yearlyFinishedBooks: 8,
                currentStreak: streak,
                goals: WidgetGoalsConfig(dailyMinutes: 30, weeklyMinutes: 240, yearlyBooks: 20)
            ),
            recentBook: WidgetBookSnapshot(
                source: "device",
                bookID: "book-1",
                title: "Test Book",
                author: "Author",
                progress: 0.5,
                coverFileName: nil,
                ambientColor: nil
            ),
            weekStats: WidgetStatsBucket(durationSeconds: 7200, finishedBooks: 1, readingDays: 4, totalBooks: 2, totalWordsRead: 40_000, longestStreak: 5),
            monthStats: WidgetStatsBucket(durationSeconds: 20_000, finishedBooks: 2, readingDays: 12, totalBooks: 3, totalWordsRead: 120_000, longestStreak: 5),
            yearStats: WidgetStatsBucket(durationSeconds: 100_000, finishedBooks: 8, readingDays: 60, totalBooks: 10, totalWordsRead: 600_000, longestStreak: 14),
            allTimeStats: WidgetStatsBucket(durationSeconds: 250_000, finishedBooks: 20, readingDays: 150, totalBooks: 25, totalWordsRead: 1_500_000, longestStreak: 20),
            recentDaily: [WidgetDailyBar(date: "2026-12-25", durationSeconds: 1800)]
        )
    }

    func testNextDayProjectionClearsTodayButPreservesActiveStreak() {
        let friday = makeDate(2026, 12, 25, 19)
        let saturday = makeDate(2026, 12, 26, 8)
        let projected = makeSnapshot(at: friday, todaySeconds: 1800, streak: 5).projected(at: saturday, calendar: utcCalendar)

        XCTAssertEqual(projected.goals.todaySeconds, 0)
        XCTAssertEqual(projected.goals.currentStreak, 5)
        XCTAssertEqual(projected.goals.weekSeconds, 7200)
        XCTAssertEqual(projected.allTimeStats.durationSeconds, 250_000)
    }

    func testTwoDaysUnreadProjectionClearsStreak() {
        let friday = makeDate(2026, 12, 25, 19)
        let sunday = makeDate(2026, 12, 27, 8)
        let projected = makeSnapshot(at: friday, todaySeconds: 1800, streak: 5).projected(at: sunday, calendar: utcCalendar)

        XCTAssertEqual(projected.goals.todaySeconds, 0)
        XCTAssertEqual(projected.goals.currentStreak, 0)
    }

    func testMondayProjectionClearsWeekStats() {
        let sunday = makeDate(2026, 12, 27, 20)
        let monday = makeDate(2026, 12, 28, 7)
        let projected = makeSnapshot(at: sunday).projected(at: monday, calendar: utcCalendar)

        XCTAssertEqual(projected.goals.weekSeconds, 0)
        XCTAssertEqual(projected.weekStats, .zero)
        XCTAssertTrue(projected.recentDaily.isEmpty)
        XCTAssertEqual(projected.monthStats?.durationSeconds, 20_000)
        XCTAssertEqual(projected.allTimeStats.durationSeconds, 250_000)
    }

    func testNewYearProjectionClearsMonthAndYearWhilePreservingAllTime() {
        let dec31 = makeDate(2026, 12, 31, 22)
        let jan1 = makeDate(2027, 1, 1, 1)
        let projected = makeSnapshot(at: dec31).projected(at: jan1, calendar: utcCalendar)

        XCTAssertEqual(projected.monthStats, .zero)
        XCTAssertEqual(projected.yearStats, .zero)
        XCTAssertEqual(projected.goals.yearlyFinishedBooks, 0)
        XCTAssertEqual(projected.allTimeStats.durationSeconds, 250_000)
        XCTAssertEqual(projected.allTimeStats.finishedBooks, 20)
    }

    func testBoundaryDatesAreSortedAndStrictlyFuture() {
        let base = makeDate(2026, 12, 25, 18)
        let boundaries = WidgetSnapshot.nextBoundaryDates(after: base, calendar: utcCalendar)
        XCTAssertFalse(boundaries.isEmpty)
        XCTAssertTrue(boundaries.allSatisfy { $0 > base })
        XCTAssertEqual(boundaries, boundaries.sorted())
        XCTAssertEqual(Set(boundaries).count, boundaries.count)
    }

    func testDeepLinkRoundTripAndValidation() {
        XCTAssertEqual(BookDockDeepLink.parse(BookDockDeepLink.archive.url), .archive)
        XCTAssertEqual(BookDockDeepLink.parse(BookDockDeepLink.archiveGoals.url), .archiveGoals)
        XCTAssertEqual(BookDockDeepLink.parse(BookDockDeepLink.archiveStats(scope: "month").url), .archiveStats(scope: "month"))
        XCTAssertEqual(BookDockDeepLink.parse(BookDockDeepLink.book(source: "device", id: "abc-123").url), .book(source: "device", id: "abc-123"))
        XCTAssertEqual(BookDockDeepLink.parse(BookDockDeepLink.book(source: "server", id: "ver_42").url), .book(source: "server", id: "ver_42"))
        XCTAssertEqual(BookDockDeepLink.parse(BookDockDeepLink.readerStopTimer.url), .readerStopTimer)

        XCTAssertNil(BookDockDeepLink.parse(URL(string: "https://example.com/archive")!))
        XCTAssertNil(BookDockDeepLink.parse(URL(string: "bookdock://book/unknown/123")!))
        XCTAssertNil(BookDockDeepLink.parse(URL(string: "bookdock://book/device")!))
    }
}
