import Foundation
import SwiftUI

enum BookImportDestination: String, Codable, CaseIterable { case device, server }

struct DirectorySortPreference: Codable, Equatable {
    enum Mode: String, Codable, CaseIterable { case manual, name, bookCount, recentlyAdded, recentlyUpdated }
    enum Direction: String, Codable, CaseIterable { case asc, desc }
    var mode: Mode
    var dir: Direction?
}

enum DirectoryKind: String, Codable, CaseIterable { case shelf, category, tag }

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
