import Foundation
import SwiftUI

enum BookImportDestination: String, Codable, CaseIterable { case device, server }

struct DirectorySortPreference: Codable, Equatable {
    enum Mode: String, Codable, CaseIterable { case manual, name, bookCount, recentlyAdded, recentlyUpdated }
    enum Direction: String, Codable, CaseIterable { case asc, desc }
    var mode: Mode
    var dir: Direction?
}

enum DirectoryKind: String, Codable, CaseIterable {
    case shelf, category, tag

    var sidebarModuleKey: String {
        switch self {
        case .shelf: return "shelves"
        case .category: return "categories"
        case .tag: return "tags"
        }
    }
}

enum ArchiveModule: String, Codable, CaseIterable, Identifiable {
    case readingNow
    case summary
    case books

    var id: String { rawValue }

    var label: String {
        switch self {
        case .readingNow: return bookDockText("正在读")
        case .summary: return bookDockText("阅读统计")
        case .books: return bookDockText("书籍档案")
        }
    }

    var systemImage: String {
        switch self {
        case .readingNow: return "book"
        case .summary: return "chart.bar"
        case .books: return "books.vertical"
        }
    }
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
    var directorySort: [DirectoryKind: DirectorySortPreference] = [:]
    var directoryModules: Set<DirectoryKind> = Set(DirectoryKind.allCases)
    var hiddenArchiveModules: Set<ArchiveModule> = []
    var automaticReadingTimer = true

    init() {}

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        language = try container.decodeIfPresent(Language.self, forKey: .language) ?? .automatic
        appearance = try container.decodeIfPresent(Appearance.self, forKey: .appearance) ?? .automatic
        defaultImportDestination = try container.decodeIfPresent(BookImportDestination.self, forKey: .defaultImportDestination) ?? .device
        normalizeTitle = try container.decodeIfPresent(Bool.self, forKey: .normalizeTitle) ?? true
        directorySort = try container.decodeIfPresent([DirectoryKind: DirectorySortPreference].self, forKey: .directorySort) ?? [:]
        directoryModules = try container.decodeIfPresent(Set<DirectoryKind>.self, forKey: .directoryModules) ?? Set(DirectoryKind.allCases)
        hiddenArchiveModules = try container.decodeIfPresent(Set<ArchiveModule>.self, forKey: .hiddenArchiveModules) ?? []
        automaticReadingTimer = try container.decodeIfPresent(Bool.self, forKey: .automaticReadingTimer) ?? true
    }

    var visibleArchiveModules: [ArchiveModule] {
        ArchiveModule.allCases.filter { !hiddenArchiveModules.contains($0) }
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
