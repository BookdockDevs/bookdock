import SwiftUI

extension ReaderTheme {
    func openingBackground(systemDark: Bool) -> Color {
        let hex = try? DeviceCatalogStore().readerBackground(self, systemDark: systemDark)
        return hex.flatMap(ReaderControls.Layout.color)
            ?? (systemDark ? ReaderAppearance.Palette.night : .paper).swatchColor
    }
}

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

struct ReaderSpeechPreferences: Codable, Equatable {
    var engine: InstanceSpeechConfiguration.Engine = .system
    var serviceID: String? = nil
    var voiceID: String? = nil
    var rate: Double = 1.0
}

enum ReaderSelectionAction: String, CaseIterable, Identifiable, Codable {
    case highlight
    case note
    case copy
    case dictionary
    case translate
    case search
    case ai
    case speak
    case share
    case replace

    var id: String { rawValue }

    static let defaultOrder: [Self] = [
        .highlight, .note, .copy, .dictionary, .translate,
        .search, .ai, .speak, .share, .replace
    ]

    var label: String {
        switch self {
        case .highlight: return bookDockText("划线")
        case .note: return bookDockText("想法")
        case .copy: return bookDockText("复制")
        case .dictionary: return bookDockText("词典")
        case .translate: return bookDockText("翻译")
        case .search: return bookDockText("搜索")
        case .ai: return bookDockText("AI")
        case .speak: return bookDockText("朗读")
        case .share: return bookDockText("分享")
        case .replace: return bookDockText("替换")
        }
    }

    var systemImage: String {
        switch self {
        case .highlight: return "highlighter"
        case .note: return "lightbulb"
        case .copy: return "doc.on.doc"
        case .dictionary: return "book.closed"
        case .translate: return "character.bubble"
        case .search: return "magnifyingglass"
        case .ai: return "sparkles"
        case .speak: return "speaker.wave.2"
        case .share: return "square.and.arrow.up"
        case .replace: return "arrow.left.arrow.right"
        }
    }
}

struct ReaderSelectionToolbarPreferences: Codable, Equatable {
    var order: [ReaderSelectionAction] = ReaderSelectionAction.defaultOrder
    var hidden: Set<ReaderSelectionAction> = []

    var isDefault: Bool {
        let normalized = normalized()
        return normalized.order == ReaderSelectionAction.defaultOrder && normalized.hidden.isEmpty
    }

    func normalized() -> Self {
        var seen = Set<ReaderSelectionAction>()
        let resolvedOrder = (order + ReaderSelectionAction.defaultOrder).filter { seen.insert($0).inserted }
        let resolvedHidden = hidden.count >= resolvedOrder.count ? [] : hidden
        return Self(order: resolvedOrder, hidden: resolvedHidden)
    }
}

enum ReaderTopRightAction: String, Codable, CaseIterable, Identifiable {
    case bookmark
    case speech
    case autoReading
    case timer

    var id: String { rawValue }

    static let defaultOrder: [Self] = [.bookmark, .speech, .autoReading, .timer]

    var label: String {
        switch self {
        case .bookmark: return bookDockText("书签")
        case .speech: return bookDockText("朗读")
        case .autoReading: return bookDockText("自动阅读")
        case .timer: return bookDockText("计时")
        }
    }

    var systemImage: String {
        switch self {
        case .bookmark: return "bookmark"
        case .speech: return "speaker.wave.2"
        case .autoReading: return "play.circle"
        case .timer: return "timer"
        }
    }
}

enum ReaderOptionalBottomTab: String, Codable, CaseIterable, Identifiable {
    case notes
    case data
    case ai

    var id: String { rawValue }

    static let displayOrder: [Self] = [.notes, .data, .ai]

    var label: String {
        switch self {
        case .notes: return bookDockText("笔记")
        case .data: return bookDockText("数据")
        case .ai: return bookDockText("AI")
        }
    }

    var systemImage: String {
        switch self {
        case .notes: return "highlighter"
        case .data: return "chart.bar"
        case .ai: return "sparkles"
        }
    }
}

struct ReaderChromePreferences: Codable, Equatable {
    var topRightOrder: [ReaderTopRightAction] = ReaderTopRightAction.defaultOrder
    var hiddenBottomTabs: Set<ReaderOptionalBottomTab> = []
    var showTimerPill: Bool = true
    var singleHandMode: Bool = false
    var portraitLock: Bool = false

    init(
        topRightOrder: [ReaderTopRightAction] = ReaderTopRightAction.defaultOrder,
        hiddenBottomTabs: Set<ReaderOptionalBottomTab> = [],
        showTimerPill: Bool = true,
        singleHandMode: Bool = false,
        portraitLock: Bool = false
    ) {
        self.topRightOrder = topRightOrder
        self.hiddenBottomTabs = hiddenBottomTabs
        self.showTimerPill = showTimerPill
        self.singleHandMode = singleHandMode
        self.portraitLock = portraitLock
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        topRightOrder = try container.decodeIfPresent([ReaderTopRightAction].self, forKey: .topRightOrder) ?? ReaderTopRightAction.defaultOrder
        hiddenBottomTabs = try container.decodeIfPresent(Set<ReaderOptionalBottomTab>.self, forKey: .hiddenBottomTabs) ?? []
        showTimerPill = try container.decodeIfPresent(Bool.self, forKey: .showTimerPill) ?? true
        singleHandMode = try container.decodeIfPresent(Bool.self, forKey: .singleHandMode) ?? false
        portraitLock = try container.decodeIfPresent(Bool.self, forKey: .portraitLock) ?? false
    }

    var isDefault: Bool {
        let normalized = normalized()
        return normalized.topRightOrder == ReaderTopRightAction.defaultOrder
            && normalized.hiddenBottomTabs.isEmpty
            && normalized.showTimerPill
            && !normalized.singleHandMode
            && !normalized.portraitLock
    }

    func normalized() -> Self {
        var seen = Set<ReaderTopRightAction>()
        let resolvedOrder = (topRightOrder + ReaderTopRightAction.defaultOrder).filter { seen.insert($0).inserted }
        return Self(
            topRightOrder: resolvedOrder,
            hiddenBottomTabs: hiddenBottomTabs,
            showTimerPill: showTimerPill,
            singleHandMode: singleHandMode,
            portraitLock: portraitLock
        )
    }
}

enum ReaderPreferencesStore {
    private static let globalAppearanceKey = "bookdock.reader.defaultAppearance"
    private static let showHeaderFooterKey = "bookdock.reader.showHeaderFooter"
    private static let customPresetsKey = "bookdock.reader.customPresets"
    private static let highlightMemoryKey = "bookdock.reader.highlightMemory"
    private static let autoReadingKey = "bookdock.reader.autoReadingPreferences"
    private static let translationEngineIDKey = "bookdock.reader.translationEngineID"
    private static let translationTargetLangKey = "bookdock.reader.translationTargetLang"
    private static let speechPreferencesKey = "bookdock.reader.speechPreferences"
    private static let selectionToolbarPreferencesKey = "bookdock.reader.selectionToolbarPreferences"
    private static let chromePreferencesKey = "bookdock.reader.chromePreferences"

    static func loadChromePreferences() -> ReaderChromePreferences {
        guard let data = UserDefaults.standard.data(forKey: chromePreferencesKey),
              let decoded = try? JSONDecoder().decode(ReaderChromePreferences.self, from: data) else {
            return ReaderChromePreferences()
        }
        return decoded.normalized()
    }

    static func saveChromePreferences(_ prefs: ReaderChromePreferences) {
        let normalized = prefs.normalized()
        if let data = try? JSONEncoder().encode(normalized) {
            UserDefaults.standard.set(data, forKey: chromePreferencesKey)
        }
    }

    static func loadSelectionToolbarPreferences() -> ReaderSelectionToolbarPreferences {
        guard let data = UserDefaults.standard.data(forKey: selectionToolbarPreferencesKey),
              let decoded = try? JSONDecoder().decode(ReaderSelectionToolbarPreferences.self, from: data) else {
            return ReaderSelectionToolbarPreferences()
        }
        return decoded.normalized()
    }

    static func saveSelectionToolbarPreferences(_ prefs: ReaderSelectionToolbarPreferences) {
        let normalized = prefs.normalized()
        if let data = try? JSONEncoder().encode(normalized) {
            UserDefaults.standard.set(data, forKey: selectionToolbarPreferencesKey)
        }
    }

    static func loadTranslationEngineID() -> String {
        UserDefaults.standard.string(forKey: translationEngineIDKey) ?? "system"
    }

    static func saveTranslationEngineID(_ id: String) {
        UserDefaults.standard.set(id, forKey: translationEngineIDKey)
    }

    static func loadTranslationTargetLang() -> String {
        UserDefaults.standard.string(forKey: translationTargetLangKey) ?? "zh-Hans"
    }

    static func saveTranslationTargetLang(_ lang: String) {
        UserDefaults.standard.set(lang, forKey: translationTargetLangKey)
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
