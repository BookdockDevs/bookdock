import Foundation

nonisolated struct WidgetColorRGBA: Codable, Equatable, Sendable {
    let r: Double
    let g: Double
    let b: Double
    let a: Double
}

nonisolated struct WidgetBookSnapshot: Codable, Equatable, Sendable {
    let source: String
    let bookID: String
    let title: String
    let author: String?
    let progress: Double?
    let coverFileName: String?
    let ambientColor: WidgetColorRGBA?

    var deepLinkURL: URL {
        BookDockDeepLink.book(source: source, id: bookID).url
    }
}

nonisolated struct WidgetStatsBucket: Codable, Equatable, Sendable {
    var durationSeconds: Int
    var finishedBooks: Int?
    var readingDays: Int?
    var totalBooks: Int?
    var totalWordsRead: Int?
    var longestStreak: Int?

    static let zero = WidgetStatsBucket(
        durationSeconds: 0,
        finishedBooks: 0,
        readingDays: 0,
        totalBooks: 0,
        totalWordsRead: 0,
        longestStreak: 0
    )
}

nonisolated struct WidgetDailyBar: Codable, Equatable, Sendable, Identifiable {
    let date: String
    let durationSeconds: Int

    var id: String { date }
}

nonisolated struct WidgetGoalsConfig: Codable, Equatable, Sendable {
    var dailyMinutes: Int?
    var weeklyMinutes: Int?
    var yearlyBooks: Int?

    var dailySeconds: Int? {
        guard let dailyMinutes, dailyMinutes > 0 else { return nil }
        return dailyMinutes * 60
    }

    var weeklySeconds: Int? {
        guard let weeklyMinutes, weeklyMinutes > 0 else { return nil }
        return weeklyMinutes * 60
    }

    var activeYearlyBooks: Int? {
        guard let yearlyBooks, yearlyBooks > 0 else { return nil }
        return yearlyBooks
    }

    var hasAny: Bool {
        dailySeconds != nil || weeklySeconds != nil || activeYearlyBooks != nil
    }
}

nonisolated struct WidgetGoalSnapshot: Codable, Equatable, Sendable {
    var todaySeconds: Int
    var weekSeconds: Int
    var yearlyFinishedBooks: Int?
    var currentStreak: Int
    var goals: WidgetGoalsConfig
}

nonisolated struct WidgetSnapshot: Codable, Equatable, Sendable {
    static let currentSchemaVersion = 1

    let schemaVersion: Int
    let updatedAt: Date
    let dayKey: String
    let weekKey: String
    let monthKey: String
    let yearKey: String
    var goals: WidgetGoalSnapshot
    var recentBook: WidgetBookSnapshot?
    var weekStats: WidgetStatsBucket
    var monthStats: WidgetStatsBucket?
    var yearStats: WidgetStatsBucket?
    var allTimeStats: WidgetStatsBucket
    var recentDaily: [WidgetDailyBar]

    init(
        updatedAt: Date = .now,
        calendar: Calendar = .current,
        goals: WidgetGoalSnapshot,
        recentBook: WidgetBookSnapshot?,
        weekStats: WidgetStatsBucket,
        monthStats: WidgetStatsBucket?,
        yearStats: WidgetStatsBucket?,
        allTimeStats: WidgetStatsBucket,
        recentDaily: [WidgetDailyBar]
    ) {
        self.schemaVersion = Self.currentSchemaVersion
        self.updatedAt = updatedAt
        self.dayKey = Self.dayKey(for: updatedAt, calendar: calendar)
        self.weekKey = Self.weekKey(for: updatedAt, calendar: calendar)
        self.monthKey = Self.monthKey(for: updatedAt, calendar: calendar)
        self.yearKey = Self.yearKey(for: updatedAt, calendar: calendar)
        self.goals = goals
        self.recentBook = recentBook
        self.weekStats = weekStats
        self.monthStats = monthStats
        self.yearStats = yearStats
        self.allTimeStats = allTimeStats
        self.recentDaily = recentDaily
    }

    /// Compares semantic content ignoring `updatedAt` so identical refreshes can skip timeline reloads.
    func isContentEqual(to other: WidgetSnapshot) -> Bool {
        schemaVersion == other.schemaVersion
            && dayKey == other.dayKey
            && weekKey == other.weekKey
            && monthKey == other.monthKey
            && yearKey == other.yearKey
            && goals == other.goals
            && recentBook == other.recentBook
            && weekStats == other.weekStats
            && monthStats == other.monthStats
            && yearStats == other.yearStats
            && allTimeStats == other.allTimeStats
            && recentDaily == other.recentDaily
    }

    /// Projects this snapshot forward to `date`, zeroing out expired day/week/month/year
    /// counters without waking the main app. Preserves `currentStreak` across a single midnight
    /// (yesterday's streak is still alive today) and clears it after two midnights unread.
    func projected(at date: Date, calendar: Calendar = .current) -> WidgetSnapshot {
        let targetDay = Self.dayKey(for: date, calendar: calendar)
        let targetWeek = Self.weekKey(for: date, calendar: calendar)
        let targetMonth = Self.monthKey(for: date, calendar: calendar)
        let targetYear = Self.yearKey(for: date, calendar: calendar)

        var copy = self
        if targetDay != dayKey {
            copy.goals.todaySeconds = 0
            let daysElapsed = Self.calendarDaysBetween(dayKey: dayKey, and: date, calendar: calendar)
            if daysElapsed >= 2 {
                copy.goals.currentStreak = 0
            } else if daysElapsed == 1, goals.todaySeconds == 0 {
                // Yesterday had no recorded reading at snapshot time, so streak cannot survive into today.
                copy.goals.currentStreak = 0
            }
        }

        if targetWeek != weekKey {
            copy.goals.weekSeconds = 0
            copy.weekStats = .zero
            copy.recentDaily = []
        }

        if targetMonth != monthKey, copy.monthStats != nil {
            copy.monthStats = .zero
        }

        if targetYear != yearKey {
            if copy.goals.yearlyFinishedBooks != nil {
                copy.goals.yearlyFinishedBooks = 0
            }
            if copy.yearStats != nil {
                copy.yearStats = .zero
            }
        }

        return copy
    }

    /// Computes upcoming calendar rollover boundaries (next midnight, day-after-tomorrow midnight,
    /// next Monday 00:00, next month 1st 00:00, next year Jan 1 00:00) strictly after `base`.
    static func nextBoundaryDates(after base: Date, calendar: Calendar = .current) -> [Date] {
        let startOfToday = calendar.startOfDay(for: base)
        var candidates: [Date] = []

        if let tomorrow = calendar.date(byAdding: .day, value: 1, to: startOfToday) {
            candidates.append(tomorrow)
        }
        if let dayAfterTomorrow = calendar.date(byAdding: .day, value: 2, to: startOfToday) {
            candidates.append(dayAfterTomorrow)
        }

        let currentMonday = mondayStart(for: base, calendar: calendar)
        if let nextMonday = calendar.date(byAdding: .day, value: 7, to: currentMonday) {
            candidates.append(nextMonday)
        }

        if let monthInterval = calendar.dateInterval(of: .month, for: base) {
            candidates.append(monthInterval.end)
        }

        if let yearInterval = calendar.dateInterval(of: .year, for: base) {
            candidates.append(yearInterval.end)
        }

        let unique = Set(candidates.filter { $0 > base })
        return unique.sorted()
    }

    static func dayKey(for date: Date, calendar: Calendar = .current) -> String {
        let comps = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", comps.year ?? 0, comps.month ?? 0, comps.day ?? 0)
    }

    static func weekKey(for date: Date, calendar: Calendar = .current) -> String {
        dayKey(for: mondayStart(for: date, calendar: calendar), calendar: calendar)
    }

    static func monthKey(for date: Date, calendar: Calendar = .current) -> String {
        let comps = calendar.dateComponents([.year, .month], from: date)
        return String(format: "%04d-%02d", comps.year ?? 0, comps.month ?? 0)
    }

    static func yearKey(for date: Date, calendar: Calendar = .current) -> String {
        let year = calendar.component(.year, from: date)
        return String(format: "%04d", year)
    }

    static func mondayStart(for date: Date, calendar: Calendar = .current) -> Date {
        let start = calendar.startOfDay(for: date)
        let weekday = calendar.component(.weekday, from: start)
        let daysFromMonday = (weekday + 5) % 7
        return calendar.date(byAdding: .day, value: -daysFromMonday, to: start) ?? start
    }

    private static func calendarDaysBetween(dayKey: String, and target: Date, calendar: Calendar) -> Int {
        let parts = dayKey.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return 0 }
        var comps = DateComponents()
        comps.year = parts[0]
        comps.month = parts[1]
        comps.day = parts[2]
        guard let sourceDate = calendar.date(from: comps) else { return 0 }
        let startSource = calendar.startOfDay(for: sourceDate)
        let startTarget = calendar.startOfDay(for: target)
        return calendar.dateComponents([.day], from: startSource, to: startTarget).day ?? 0
    }
}

nonisolated enum BookDockWidgetStore {
    static var sharedDirectory: URL? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "BookDockAppGroup") as? String,
              !group.isEmpty else { return nil }
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?
            .appendingPathComponent("WidgetSnapshots", isDirectory: true)
    }

    static var snapshotURL: URL? {
        sharedDirectory?.appendingPathComponent("snapshot.json")
    }

    static var coversDirectory: URL? {
        sharedDirectory?.appendingPathComponent("covers", isDirectory: true)
    }

    static func coverURL(for fileName: String) -> URL? {
        guard !fileName.isEmpty, !fileName.contains("/"), !fileName.contains("..") else { return nil }
        return coversDirectory?.appendingPathComponent(fileName)
    }

    static func load() -> WidgetSnapshot? {
        guard let url = snapshotURL,
              FileManager.default.fileExists(atPath: url.path),
              let data = try? Data(contentsOf: url) else {
            return nil
        }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        guard let snapshot = try? decoder.decode(WidgetSnapshot.self, from: data),
              snapshot.schemaVersion == WidgetSnapshot.currentSchemaVersion else {
            return nil
        }
        return snapshot
    }

    /// Writes `snapshot` atomically to the App Group container.
    /// Returns `true` when the persisted snapshot changed compared to disk.
    @discardableResult
    static func save(_ snapshot: WidgetSnapshot) -> Bool {
        guard let directory = sharedDirectory, let url = snapshotURL else { return false }
        if let existing = load(), existing.isContentEqual(to: snapshot) {
            return false
        }
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        guard let data = try? encoder.encode(snapshot) else { return false }
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try data.write(to: url, options: .atomic)
            return true
        } catch {
            return false
        }
    }

    static func pruneUnusedCovers(keeping activeFileNames: Set<String>) {
        guard let dir = coversDirectory,
              let urls = try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) else {
            return
        }
        for url in urls where !activeFileNames.contains(url.lastPathComponent) {
            try? FileManager.default.removeItem(at: url)
        }
    }
}

nonisolated enum BookDockDeepLink: Equatable, Sendable {
    case archive
    case archiveGoals
    case archiveStats(scope: String?)
    case book(source: String, id: String)
    case readerStopTimer

    static let scheme = "bookdock"

    var url: URL {
        var components = URLComponents()
        components.scheme = Self.scheme
        switch self {
        case .archive:
            components.host = "archive"
        case .archiveGoals:
            components.host = "archive"
            components.path = "/goals"
        case .archiveStats(let scope):
            components.host = "archive"
            components.path = "/stats"
            if let scope, !scope.isEmpty {
                components.queryItems = [URLQueryItem(name: "scope", value: scope)]
            }
        case .book(let source, let id):
            components.host = "book"
            components.path = "/\(source)/\(id)"
        case .readerStopTimer:
            components.host = "reader"
            components.path = "/stop-timer"
        }
        return components.url ?? URL(string: "bookdock://archive")!
    }

    static func parse(_ url: URL) -> BookDockDeepLink? {
        guard url.scheme?.lowercased() == Self.scheme,
              let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              let host = components.host?.lowercased() else {
            return nil
        }
        let pathParts = components.path
            .split(separator: "/")
            .map(String.init)
            .filter { !$0.isEmpty }

        switch host {
        case "archive":
            switch pathParts.first?.lowercased() {
            case "goals":
                return .archiveGoals
            case "stats":
                let scope = components.queryItems?.first(where: { $0.name == "scope" })?.value
                return .archiveStats(scope: scope)
            default:
                return .archive
            }
        case "book":
            guard pathParts.count >= 2 else { return nil }
            let source = pathParts[0].lowercased()
            guard source == "device" || source == "server" else { return nil }
            let id = pathParts[1...].joined(separator: "/")
            guard !id.isEmpty else { return nil }
            return .book(source: source, id: id)
        case "reader":
            if pathParts.first?.lowercased() == "stop-timer" {
                return .readerStopTimer
            }
            return nil
        default:
            return nil
        }
    }
}

/// Shared goal progress calculation aligned with `@bookdock/shared/reading-goal-metrics`.
/// Keeps arc ratio, completion percentage, and overflow state consistent with whole-minute display.
nonisolated struct ReadingGoalProgress: Equatable, Sendable {
    let ratio: Double
    let clampedRatio: Double
    let percent: Int
    let hasProgress: Bool
    let isCompleted: Bool
    let isOverflow: Bool
    let remainingDisplaySeconds: Int
    let remainingCount: Int

    private static func goalPercent(ratio: Double, isCompleted: Bool) -> Int {
        let rounded = Int((ratio * 100).rounded())
        if !isCompleted {
            return min(99, max(0, rounded))
        }
        return min(999, max(100, rounded))
    }

    static func duration(currentSeconds: Int, targetSeconds: Int) -> ReadingGoalProgress {
        let safeSeconds = max(0, currentSeconds)
        let safeTargetSeconds = max(0, targetSeconds)
        let targetMinutes = safeTargetSeconds / 60
        let displayMinutes = safeSeconds / 60
        let remainingSeconds = max(0, safeTargetSeconds - safeSeconds)
        let remainingDisplaySeconds = remainingSeconds > 0
            ? Int(ceil(Double(remainingSeconds) / 60.0)) * 60
            : 0
        let hasProgress = safeSeconds > 0
        let isCompleted = safeTargetSeconds > 0 && safeSeconds >= safeTargetSeconds
        let ratio = targetMinutes > 0 ? Double(displayMinutes) / Double(targetMinutes) : 0
        let percent = goalPercent(ratio: ratio, isCompleted: isCompleted)

        return ReadingGoalProgress(
            ratio: ratio,
            clampedRatio: min(1, max(0, ratio)),
            percent: percent,
            hasProgress: hasProgress,
            isCompleted: isCompleted,
            isOverflow: percent > 100,
            remainingDisplaySeconds: remainingDisplaySeconds,
            remainingCount: 0
        )
    }

    static func books(currentBooks: Int, targetBooks: Int) -> ReadingGoalProgress {
        let safeBooks = max(0, currentBooks)
        let safeTargetBooks = max(0, targetBooks)
        let remainingCount = max(0, safeTargetBooks - safeBooks)
        let hasProgress = safeBooks > 0
        let isCompleted = safeTargetBooks > 0 && safeBooks >= safeTargetBooks
        let ratio = safeTargetBooks > 0 ? Double(safeBooks) / Double(safeTargetBooks) : 0
        let percent = goalPercent(ratio: ratio, isCompleted: isCompleted)

        return ReadingGoalProgress(
            ratio: ratio,
            clampedRatio: min(1, max(0, ratio)),
            percent: percent,
            hasProgress: hasProgress,
            isCompleted: isCompleted,
            isOverflow: percent > 100,
            remainingDisplaySeconds: 0,
            remainingCount: remainingCount
        )
    }
}
