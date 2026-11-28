import SwiftUI

extension ReaderAppearance.Palette {
    var swatchColor: Color {
        switch self {
        case .system: return Color(.systemBackground)
        case .paper: return Color(red: 0xF4 / 255.0, green: 0xF4 / 255.0, blue: 0xF4 / 255.0)
        case .cream: return Color(red: 0xF4 / 255.0, green: 0xEC / 255.0, blue: 0xE4 / 255.0)
        case .sepia: return Color(red: 0xDF / 255.0, green: 0xEC / 255.0, blue: 0xE4 / 255.0)
        case .night: return Color(red: 0x11 / 255.0, green: 0x11 / 255.0, blue: 0x11 / 255.0)
        }
    }

    var inkColor: Color {
        switch self {
        case .system: return .primary
        case .paper: return Color(red: 0x1C / 255.0, green: 0x19 / 255.0, blue: 0x17 / 255.0)
        case .cream: return Color(red: 0x2C / 255.0, green: 0x26 / 255.0, blue: 0x22 / 255.0)
        case .sepia: return Color(red: 0x3C / 255.0, green: 0x34 / 255.0, blue: 0x2F / 255.0)
        case .night: return Color(red: 0xD6 / 255.0, green: 0xD6 / 255.0, blue: 0xD6 / 255.0)
        }
    }
}

struct ReaderPresetItem: Codable, Identifiable, Equatable {
    let id: String
    var name: String
    var fontSize: Int
    var lineHeight: Double
    var scrolling: Bool
    var palette: ReaderAppearance.Palette
    var isBuiltIn: Bool
    var fromAccount: Bool? = nil

}

enum ReaderHighlightStyle: String, CaseIterable, Identifiable, Codable {
    case highlight, underline, squiggly

    var id: String { rawValue }

    var label: String {
        switch self {
        case .highlight: return bookDockText("高亮")
        case .underline: return bookDockText("下划线")
        case .squiggly: return bookDockText("波浪线")
        }
    }
}

enum ReaderHighlightColor: String, CaseIterable, Identifiable, Codable {
    case red, purple, blue, green, yellow

    var id: String { rawValue }

    var label: String {
        switch self {
        case .red: return bookDockText("红色")
        case .purple: return bookDockText("紫色")
        case .blue: return bookDockText("蓝色")
        case .green: return bookDockText("绿色")
        case .yellow: return bookDockText("黄色")
        }
    }

    var color: Color {
        switch self {
        case .red: return Color(red: 0xEF / 255.0, green: 0x44 / 255.0, blue: 0x44 / 255.0)
        case .purple: return Color(red: 0xA8 / 255.0, green: 0x55 / 255.0, blue: 0xF7 / 255.0)
        case .blue: return Color(red: 0x3B / 255.0, green: 0x82 / 255.0, blue: 0xF6 / 255.0)
        case .green: return Color(red: 0x22 / 255.0, green: 0xC5 / 255.0, blue: 0x5E / 255.0)
        case .yellow: return Color(red: 0xEA / 255.0, green: 0xB3 / 255.0, blue: 0x08 / 255.0)
        }
    }
}

struct ReaderHighlightMemory: Codable {
    var style: ReaderHighlightStyle = .underline
    var colors: [String: ReaderHighlightColor] = [:]

    func color(for style: ReaderHighlightStyle) -> ReaderHighlightColor {
        colors[style.rawValue] ?? .yellow
    }

    mutating func remember(style: ReaderHighlightStyle, color: ReaderHighlightColor) {
        self.style = style
        colors[style.rawValue] = color
    }
}

struct ReaderAutoReadingPreferences: Codable, Equatable {
    var mode: ReaderControls.AutoReadingMode = .timed
    var speed: Int = 50
    var showProgressBar: Bool = true
}

enum ReaderTranslationSourcePreference: String, Codable, CaseIterable, Identifiable {
    case system
    case instance

    var id: String { rawValue }

    var label: String {
        switch self {
        case .system: return bookDockText("系统翻译")
        case .instance: return bookDockText("实例翻译")
        }
    }
}

struct ReaderSpeechPreferences: Codable, Equatable {
    var engine: InstanceSpeechConfiguration.Engine = .system
    var serviceID: String? = nil
    var voiceID: String? = nil
    var rate: Double = 1.0
}

enum ReaderPreferencesStore {
    private static let globalAppearanceKey = "bookdock.reader.defaultAppearance"
    private static let showHeaderFooterKey = "bookdock.reader.showHeaderFooter"
    private static let customPresetsKey = "bookdock.reader.customPresets"
    private static let highlightMemoryKey = "bookdock.reader.highlightMemory"
    private static let autoReadingKey = "bookdock.reader.autoReadingPreferences"
    private static let translationSourceKey = "bookdock.reader.translationSource"
    private static let translationEngineIDKey = "bookdock.reader.translationEngineID"
    private static let translationTargetLangKey = "bookdock.reader.translationTargetLang"
    private static let speechPreferencesKey = "bookdock.reader.speechPreferences"

    static func loadTranslationEngineID() -> String {
        UserDefaults.standard.string(forKey: translationEngineIDKey) ?? "system"
    }

    static func saveTranslationEngineID(_ id: String) {
        UserDefaults.standard.set(id, forKey: translationEngineIDKey)
    }

    static func loadTranslationTargetLang() -> String {
        UserDefaults.standard.string(forKey: translationTargetLangKey) ?? "zh-CN"
    }

    static func saveTranslationTargetLang(_ lang: String) {
        UserDefaults.standard.set(lang, forKey: translationTargetLangKey)
    }

    static func loadTranslationSource() -> ReaderTranslationSourcePreference {
        guard let raw = UserDefaults.standard.string(forKey: translationSourceKey),
              let value = ReaderTranslationSourcePreference(rawValue: raw) else {
            return .system
        }
        return value
    }

    static func saveTranslationSource(_ source: ReaderTranslationSourcePreference) {
        UserDefaults.standard.set(source.rawValue, forKey: translationSourceKey)
    }

    static func loadSpeechPreferences() -> ReaderSpeechPreferences {
        guard let data = UserDefaults.standard.data(forKey: speechPreferencesKey),
              let decoded = try? JSONDecoder().decode(ReaderSpeechPreferences.self, from: data) else {
            return ReaderSpeechPreferences()
        }
        return ReaderSpeechPreferences(
            engine: decoded.engine,
            serviceID: decoded.serviceID,
            voiceID: decoded.voiceID,
            rate: min(2.0, max(0.5, decoded.rate))
        )
    }

    static func saveSpeechPreferences(_ prefs: ReaderSpeechPreferences) {
        let clamped = ReaderSpeechPreferences(
            engine: prefs.engine,
            serviceID: prefs.serviceID,
            voiceID: prefs.voiceID,
            rate: min(2.0, max(0.5, prefs.rate))
        )
        if let data = try? JSONEncoder().encode(clamped) {
            UserDefaults.standard.set(data, forKey: speechPreferencesKey)
        }
    }

    static func loadAutoReadingPreferences() -> ReaderAutoReadingPreferences {
        guard let data = UserDefaults.standard.data(forKey: autoReadingKey),
              let decoded = try? JSONDecoder().decode(ReaderAutoReadingPreferences.self, from: data) else {
            return ReaderAutoReadingPreferences()
        }
        return ReaderAutoReadingPreferences(
            mode: decoded.mode,
            speed: min(100, max(1, decoded.speed)),
            showProgressBar: decoded.showProgressBar
        )
    }

    static func saveAutoReadingPreferences(_ prefs: ReaderAutoReadingPreferences) {
        let clamped = ReaderAutoReadingPreferences(
            mode: prefs.mode,
            speed: min(100, max(1, prefs.speed)),
            showProgressBar: prefs.showProgressBar
        )
        if let data = try? JSONEncoder().encode(clamped) {
            UserDefaults.standard.set(data, forKey: autoReadingKey)
        }
    }

    static func loadHighlightMemory() -> ReaderHighlightMemory {
        guard let data = UserDefaults.standard.data(forKey: highlightMemoryKey),
              let decoded = try? JSONDecoder().decode(ReaderHighlightMemory.self, from: data) else {
            return ReaderHighlightMemory()
        }
        return decoded
    }

    static func saveHighlightMemory(_ memory: ReaderHighlightMemory) {
        if let data = try? JSONEncoder().encode(memory) {
            UserDefaults.standard.set(data, forKey: highlightMemoryKey)
        }
    }

    static func bookAppearanceKey(for bookKey: String) -> String {
        bookKey + ".appearance"
    }

    static func loadGlobalAppearance() -> ReaderAppearance {
        guard let data = UserDefaults.standard.data(forKey: globalAppearanceKey),
              let decoded = try? JSONDecoder().decode(ReaderAppearance.self, from: data) else {
            return ReaderAppearance()
        }
        return decoded
    }

    static func loadEffectiveAppearance(bookKey: String) -> (appearance: ReaderAppearance, isBookOverride: Bool) {
        if let data = UserDefaults.standard.data(forKey: bookAppearanceKey(for: bookKey)),
           let decoded = try? JSONDecoder().decode(ReaderAppearance.self, from: data) {
            return (decoded, true)
        }
        return (loadGlobalAppearance(), false)
    }

    static func clearBookOverride(bookKey: String) {
        UserDefaults.standard.removeObject(forKey: bookAppearanceKey(for: bookKey))
    }

    static func loadShowHeaderFooter() -> Bool {
        if UserDefaults.standard.object(forKey: showHeaderFooterKey) == nil {
            return true
        }
        return UserDefaults.standard.bool(forKey: showHeaderFooterKey)
    }

    static func loadCustomPresets() -> [ReaderPresetItem] {
        guard let data = UserDefaults.standard.data(forKey: customPresetsKey),
              let decoded = try? JSONDecoder().decode([ReaderPresetItem].self, from: data) else {
            return []
        }
        return decoded
    }

}
