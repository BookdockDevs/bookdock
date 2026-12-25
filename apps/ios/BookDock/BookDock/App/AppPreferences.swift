import Foundation
import SwiftUI

enum BookImportDestination: String, Codable, CaseIterable { case device, server }

enum CoverDisplayMode: String, Codable, CaseIterable, Identifiable {
    case fullBottom, crop2x3, crop3x4

    var id: String { rawValue }

    var label: String {
        switch self {
        case .fullBottom: return bookDockText("完整显示")
        case .crop2x3: return bookDockText("2:3 裁剪")
        case .crop3x4: return bookDockText("3:4 裁剪")
        }
    }

    var aspectRatio: CGFloat {
        switch self {
        case .fullBottom, .crop3x4: return 3.0 / 4.0
        case .crop2x3: return 2.0 / 3.0
        }
    }

    var cropsToFill: Bool {
        self != .fullBottom
    }
}

enum LibraryListDensity: String, Codable, CaseIterable, Identifiable {
    case compact, comfortable, editorial

    var id: String { rawValue }

    var label: String {
        switch self {
        case .compact: return bookDockText("紧凑")
        case .comfortable: return bookDockText("舒适")
        case .editorial: return bookDockText("大图")
        }
    }

    var coverWidth: CGFloat {
        switch self {
        case .compact: return 54
        case .comfortable: return 68
        case .editorial: return 84
        }
    }

    var verticalPadding: CGFloat {
        switch self {
        case .compact: return 10
        case .comfortable: return 12
        case .editorial: return 12
        }
    }

    var showsAmbientBackground: Bool { self == .editorial }
    var showsProgressBar: Bool { self != .compact }
    var showsTaxonomy: Bool { self != .compact }
    var showsMetadata: Bool { self != .compact }
    var showsActionButton: Bool { self != .compact }
}

struct DirectorySortPreference: Codable, Equatable {
    enum Mode: String, Codable, CaseIterable { case manual, name, bookCount, recentlyAdded, recentlyUpdated }
    enum Direction: String, Codable, CaseIterable { case asc, desc }
    var mode: Mode
    var dir: Direction?
}

enum DirectoryKind: String, Codable, CaseIterable {
    case shelf, category, tag
}

enum ArchiveModule: String, Codable, CaseIterable, Identifiable {
    case goals
    case readingNow
    case summary
    case books

    var id: String { rawValue }

    var label: String {
        switch self {
        case .readingNow: return bookDockText("正在读")
        case .goals: return bookDockText("阅读目标")
        case .summary: return bookDockText("阅读统计")
        case .books: return bookDockText("书籍档案")
        }
    }

    var systemImage: String {
        switch self {
        case .readingNow: return "book"
        case .goals: return "target"
        case .summary: return "chart.bar"
        case .books: return "books.vertical"
        }
    }

    static let defaultOrder: [Self] = [.goals, .readingNow, .summary, .books]
}

struct ReadingGoalsConfig: Codable, Equatable, Sendable {
    var dailyMinutes: Int?
    var weeklyMinutes: Int?
    var yearlyBooks: Int?

    var hasAny: Bool {
        dailySeconds != nil || weeklySeconds != nil || activeYearlyBooks != nil
    }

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
}

/// Lightweight read-only snapshot shared by the Archive goals card and future WidgetKit extensions.
struct ReadingGoalSnapshot: Codable, Equatable, Sendable {
    let todaySeconds: Int
    let weekSeconds: Int
    let yearlyFinishedBooks: Int?
    let currentStreak: Int
    let goals: ReadingGoalsConfig
    let updatedAt: Date
}

enum ArchiveSummaryCard: String, Codable, CaseIterable, Identifiable {
    case duration, days, words, books, average, peak, streak, finished

    var id: String { rawValue }

    var label: String {
        switch self {
        case .duration: return bookDockText("阅读时长")
        case .days: return bookDockText("阅读天数")
        case .words: return bookDockText("已读字数")
        case .books: return bookDockText("阅读书籍")
        case .average: return bookDockText("日均时长")
        case .peak: return bookDockText("单日最久")
        case .streak: return bookDockText("连续阅读")
        case .finished: return bookDockText("读完书籍")
        }
    }

    static let defaults: Set<Self> = [.days, .average, .words, .books]
    static let defaultOrder: [Self] = [.days, .average, .words, .books, .duration, .peak, .streak, .finished]
}

enum BookSummaryCard: String, Codable, CaseIterable, Identifiable {
    case duration, days, average, peak, words, streak, remaining, started, pace

    var id: String { rawValue }

    var label: String {
        switch self {
        case .duration: return bookDockText("阅读时长")
        case .days: return bookDockText("阅读天数")
        case .average: return bookDockText("日均时长")
        case .peak: return bookDockText("单日最久")
        case .words: return bookDockText("已读字数")
        case .streak: return bookDockText("连续阅读")
        case .remaining: return bookDockText("预计剩余")
        case .started: return bookDockText("开始日期")
        case .pace: return bookDockText("每千字耗时")
        }
    }

    static let defaults: Set<Self> = [.duration, .days, .average, .words]
    static let defaultOrder: [Self] = [.duration, .days, .average, .words, .peak, .streak, .remaining, .started, .pace]
}

struct AppPreferences: Codable {
    enum Language: String, Codable, CaseIterable {
        case automatic, chinese = "zh-Hans", english = "en"
        var locale: Locale { self == .automatic ? .autoupdatingCurrent : Locale(identifier: rawValue) }
        var languageCode: String? { self == .automatic ? nil : rawValue }
    }

    enum Appearance: String, Codable, CaseIterable {
        case automatic, light, dark
        var colorScheme: ColorScheme? {
            switch self {
            case .automatic: nil
            case .light: .light
            case .dark: .dark
            }
        }
    }

    var language: Language = .automatic
    var appearance: Appearance = .automatic
    var defaultImportDestination: BookImportDestination = .device
    var normalizeTitle = true
    var trashAutoCleanDays = 30
    var personalLibraryName: String?
    var directorySort: [DirectoryKind: DirectorySortPreference] = [:]
    var directoryModules: Set<DirectoryKind> = Set(DirectoryKind.allCases)
    var archiveModuleOrder = ArchiveModule.defaultOrder
    var hiddenArchiveModules: Set<ArchiveModule> = []
    var readingGoals = ReadingGoalsConfig()
    var archiveSummaryCardOrder = ArchiveSummaryCard.defaultOrder
    var enabledArchiveSummaryCards = ArchiveSummaryCard.defaults
    var archiveSummaryComparison = false
    var bookSummaryCardOrder = BookSummaryCard.defaultOrder
    var enabledBookSummaryCards = BookSummaryCard.defaults
    var automaticReadingTimer = true
    var coverDisplayMode: CoverDisplayMode = .fullBottom
    var libraryListDensity: LibraryListDensity = .compact
    var galleryMotionEnabled = true

    init() {}

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        language = try container.decodeIfPresent(Language.self, forKey: .language) ?? .automatic
        appearance = try container.decodeIfPresent(Appearance.self, forKey: .appearance) ?? .automatic
        defaultImportDestination = try container.decodeIfPresent(BookImportDestination.self, forKey: .defaultImportDestination) ?? .device
        normalizeTitle = try container.decodeIfPresent(Bool.self, forKey: .normalizeTitle) ?? true
        trashAutoCleanDays = try container.decodeIfPresent(Int.self, forKey: .trashAutoCleanDays) ?? 30
        personalLibraryName = try container.decodeIfPresent(String.self, forKey: .personalLibraryName)
        directorySort = try container.decodeIfPresent([DirectoryKind: DirectorySortPreference].self, forKey: .directorySort) ?? [:]
        directoryModules = try container.decodeIfPresent(Set<DirectoryKind>.self, forKey: .directoryModules) ?? Set(DirectoryKind.allCases)
        let storedModules = try container.decodeIfPresent([ArchiveModule].self, forKey: .archiveModuleOrder) ?? []
        var seenModules = Set<ArchiveModule>()
        archiveModuleOrder = (storedModules + ArchiveModule.defaultOrder).filter { seenModules.insert($0).inserted }
        hiddenArchiveModules = try container.decodeIfPresent(Set<ArchiveModule>.self, forKey: .hiddenArchiveModules) ?? []
        readingGoals = try container.decodeIfPresent(ReadingGoalsConfig.self, forKey: .readingGoals) ?? ReadingGoalsConfig()
        let storedOrder = try container.decodeIfPresent([ArchiveSummaryCard].self, forKey: .archiveSummaryCardOrder) ?? []
        var seenCards = Set<ArchiveSummaryCard>()
        archiveSummaryCardOrder = (storedOrder + ArchiveSummaryCard.defaultOrder).filter { seenCards.insert($0).inserted }
        enabledArchiveSummaryCards = try container.decodeIfPresent(Set<ArchiveSummaryCard>.self, forKey: .enabledArchiveSummaryCards)
            ?? ArchiveSummaryCard.defaults
        archiveSummaryComparison = try container.decodeIfPresent(Bool.self, forKey: .archiveSummaryComparison) ?? false
        let storedBookOrder = try container.decodeIfPresent([BookSummaryCard].self, forKey: .bookSummaryCardOrder) ?? []
        var seenBookCards = Set<BookSummaryCard>()
        bookSummaryCardOrder = (storedBookOrder + BookSummaryCard.defaultOrder).filter { seenBookCards.insert($0).inserted }
        enabledBookSummaryCards = try container.decodeIfPresent(Set<BookSummaryCard>.self, forKey: .enabledBookSummaryCards)
            ?? BookSummaryCard.defaults
        automaticReadingTimer = try container.decodeIfPresent(Bool.self, forKey: .automaticReadingTimer) ?? true
        coverDisplayMode = try container.decodeIfPresent(CoverDisplayMode.self, forKey: .coverDisplayMode) ?? .fullBottom
        libraryListDensity = try container.decodeIfPresent(LibraryListDensity.self, forKey: .libraryListDensity) ?? .compact
        galleryMotionEnabled = try container.decodeIfPresent(Bool.self, forKey: .galleryMotionEnabled) ?? true
    }

    var visibleArchiveModules: [ArchiveModule] {
        archiveModuleOrder.filter { !hiddenArchiveModules.contains($0) }
    }

    private static let key = "bookdock.app.preferences"

    static func load() -> Self {
        guard let data = UserDefaults.standard.data(forKey: key) else { return Self() }
        return (try? JSONDecoder().decode(Self.self, from: data)) ?? Self()
    }

    func save() {
        if let data = try? JSONEncoder().encode(self) { UserDefaults.standard.set(data, forKey: Self.key) }
        UserDefaults.standard.set(language.languageCode, forKey: "bookdock.app.language")
    }
}

nonisolated func bookDockText(_ value: String.LocalizationValue) -> String {
    let language = UserDefaults.standard.string(forKey: "bookdock.app.language")
    if let language, let path = Bundle.main.path(forResource: language, ofType: "lproj"), let bundle = Bundle(path: path) {
        return String(localized: value, bundle: bundle, locale: Locale(identifier: language))
    }
    return String(localized: value)
}

struct AppBuildInformation {
    let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? ""
    let repositoryURL = URL(string: "https://github.com/BookdockDevs/bookdock")
    let feedbackURL = URL(string: "https://github.com/BookdockDevs/bookdock/issues")
    var licenses: [(name: String, url: URL)] {
        [
            ("BookDock", Bundle.main.url(forResource: "BookDock-LICENSE", withExtension: "txt")),
            ("Foliate", Bundle.main.resourceURL?.appendingPathComponent("foliate-js/LICENSE")),
        ].compactMap { name, url in
            guard let url, FileManager.default.fileExists(atPath: url.path) else { return nil }
            return (name, url)
        }
    }
    var diagnostics: String {
        var info = ["BookDock for iOS: \(version) (\(build))", ProcessInfo.processInfo.operatingSystemVersionString]
        if let instanceVersion { info.append("BookDock server: \(instanceVersion)") }
        return info.joined(separator: "\n")
    }

    let instanceVersion: String?
}
