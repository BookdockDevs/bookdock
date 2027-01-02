import SwiftUI
import UIKit
import UniformTypeIdentifiers

enum ReaderSettingGroup: String, CaseIterable, Identifiable, Hashable {
    case font, layout, display, theme

    var id: String { rawValue }

    var label: String {
        switch self {
        case .font: return bookDockText("字体")
        case .layout: return bookDockText("布局")
        case .display: return bookDockText("显示")
        case .theme: return bookDockText("主题")
        }
    }
}

enum ReaderThemeMode: String, CaseIterable, Identifiable {
    case system, light, dark

    var id: String { rawValue }

    var label: String {
        switch self {
        case .system: return bookDockText("自动")
        case .light: return bookDockText("日间")
        case .dark: return bookDockText("夜间")
        }
    }

    var systemImage: String {
        switch self {
        case .system: return "circle.lefthalf.filled"
        case .light: return "sun.max"
        case .dark: return "moon"
        }
    }
}

enum ReaderChapterTitleAlign: String, CaseIterable, Identifiable {
    case start, center, end

    var id: String { rawValue }

    var label: String {
        switch self {
        case .start: return bookDockText("靠左")
        case .center: return bookDockText("居中")
        case .end: return bookDockText("靠右")
        }
    }
}

enum ReaderMarginalField: String, CaseIterable, Identifiable {
    case none, bookTitle, chapter, chapterProgress, bookProgress, chapterWordCount, chapterRemainingTime, time

    var id: String { rawValue }

    var label: String {
        switch self {
        case .none: return bookDockText("无")
        case .bookTitle: return bookDockText("书名")
        case .chapter: return bookDockText("章标题")
        case .chapterProgress: return bookDockText("章进度")
        case .bookProgress: return bookDockText("书进度")
        case .chapterWordCount: return bookDockText("章字数")
        case .chapterRemainingTime: return bookDockText("本章剩余时间")
        case .time: return bookDockText("时间")
        }
    }
}

// Intentional iOS adaptation: collapses Web's separate `readingMode` (翻页/滚动)
// and `pageAnimation` (翻页动画) controls plus iOS-native realistic curl into a
// single 4-option mobile picker.
enum ReaderPageTurnStyle: String, CaseIterable, Identifiable {
    case slide, curl, fast, scroll

    var id: String { rawValue }

    var label: String {
        switch self {
        case .slide: return bookDockText("滑动")
        case .curl: return bookDockText("仿真")
        case .fast: return bookDockText("快速")
        case .scroll: return bookDockText("滚动")
        }
    }

    var systemImage: String {
        switch self {
        case .slide: return "rectangle.portrait.on.rectangle.portrait"
        case .curl: return "book.pages"
        case .fast: return "bolt.square"
        case .scroll: return "list.bullet.rectangle.portrait"
        }
    }

    var displayFields: [String: Any] {
        var fields: [String: Any] = [
            "readingMode": self == .scroll ? "scroll" : "page",
            "pageCurlEnabled": self == .curl,
        ]
        if self != .scroll { fields["pageAnimation"] = self != .fast }
        return fields
    }
}

private enum ReaderAppearanceRoute: Hashable {
    case font, layout, display, theme, presets, replacements, toolbar, moreSettings
}

enum ReaderCssMode: String, Equatable {
    case follow, off, card
}

struct ReaderThemeCardItem: Identifiable, Equatable {
    let id: String
    let name: String
}

struct ReaderThemeOption: Identifiable, Equatable {
    let id: String
    let name: String
    let background: Color
    let foreground: Color
    let accent: Color
    var wallpaperID: String? = nil
    var opacity: Double = 1
    var blur: Double = 0

    @ViewBuilder func paper(_ load: @escaping (String) async throws -> Data) -> some View {
        background.overlay {
            if let wallpaperID {
                ReaderWallpaper(id: wallpaperID, load: load).opacity(opacity).blur(radius: blur)
            }
        }.clipped()
    }

    static let builtInDefaults: [ReaderThemeOption] = [
        ReaderThemeOption(
            id: "paper",
            name: bookDockText("白纸"),
            background: ReaderAppearance.Palette.paper.swatchColor,
            foreground: ReaderAppearance.Palette.paper.inkColor,
            accent: Color(red: 0x57 / 255.0, green: 0x53 / 255.0, blue: 0x4E / 255.0)
        ),
        ReaderThemeOption(
            id: "cream",
            name: bookDockText("米黄"),
            background: ReaderAppearance.Palette.cream.swatchColor,
            foreground: ReaderAppearance.Palette.cream.inkColor,
            accent: Color(red: 0x8A / 255.0, green: 0x7A / 255.0, blue: 0x5F / 255.0)
        ),
        ReaderThemeOption(
            id: "sepia",
            name: bookDockText("护眼"),
            background: ReaderAppearance.Palette.sepia.swatchColor,
            foreground: ReaderAppearance.Palette.sepia.inkColor,
            accent: Color(red: 0x5F / 255.0, green: 0x7D / 255.0, blue: 0x5F / 255.0)
        ),
        ReaderThemeOption(
            id: "night",
            name: bookDockText("夜间"),
            background: ReaderAppearance.Palette.night.swatchColor,
            foreground: ReaderAppearance.Palette.night.inkColor,
            accent: Color(red: 0x8A / 255.0, green: 0x8A / 255.0, blue: 0x8A / 255.0)
        ),
    ]
}

struct ReaderFontOption: Identifiable, Equatable {
    let id: String
    let name: String
    let isServer: Bool
    var preference: ReaderTheme.FontPreference?
    var isInstance = false
    var canDelete = false

    private func preferenceKey(_ scope: String) -> String {
        isServer && !isDevice ? "reader.font.\(scope).\(id)" : ReaderTheme.deviceFontPreferenceKey(id)
    }

    func displayName(_ scope: String, _ revision: Int) -> String {
        if let preference { return preference.displayName ?? name }
        return UserDefaults.standard.string(forKey: preferenceKey(scope) + ".name") ?? name
    }

    func rename(_ name: String, scope: String) {
        UserDefaults.standard.set(name == self.name ? nil : name, forKey: preferenceKey(scope) + ".name")
    }

    func hidden(_ scope: String, _ revision: Int) -> Bool {
        if id == "sans-serif" { return false }
        if let preference { return preference.enabled == false }
        return UserDefaults.standard.bool(forKey: preferenceKey(scope) + ".hidden")
    }

    func setEnabled(_ enabled: Bool, scope: String) {
        UserDefaults.standard.set(!enabled, forKey: preferenceKey(scope) + ".hidden")
    }

    var isDevice: Bool { isServer && id.hasPrefix("device-") }
    var builtin: BuiltinReadingFont? { BuiltinReadingFont.catalog.first { $0.id == id } }

    static func resolvedID(_ id: String) -> String {
        switch id {
        case "serif-en", "sans-en", "literata": return "sans-serif"
        default: return id
        }
    }

    static let systemFonts: [ReaderFontOption] = [
        ReaderFontOption(id: "sans-serif", name: bookDockText("系统字体"), isServer: false),
    ]
}

struct ReaderAppearanceSnapshot {
    let fontFamily: String
    let unavailableFontIDs: Set<String>
    let fontSize: Int
    let fontWeight: Int
    let overrideBookFont: Bool

    let lineHeight: Double
    let paragraphSpacing: Double
    let letterSpacing: Double
    let indent: Double
    let textAlignJustify: Bool
    let horizontalPadding: Double
    let verticalPadding: Double
    let pageWidth: Double
    let chapterTitleAlign: ReaderChapterTitleAlign
    let chapterTitleSize: Double
    let chapterTitleTopSpacing: Double
    let chapterTitleBottomSpacing: Double
    let overrideBookLayout: Bool

    let scrolling: Bool
    let pageAnimation: Bool
    let pageCurlEnabled: Bool
    let showHeader: Bool
    let headerLeft: ReaderMarginalField
    let headerCenter: ReaderMarginalField
    let headerRight: ReaderMarginalField
    let showFooter: Bool
    let footerLeft: ReaderMarginalField
    let footerCenter: ReaderMarginalField
    let footerRight: ReaderMarginalField
    let marginalFontSize: Int
    let chineseConversion: ReaderControls.ChineseConversion
    let cleanReading: Bool
    let showFriendIdeas: Bool

    let themes: [ReaderThemeOption]
    let palettes: [ReaderThemeOption]
    let cssCards: [ReaderThemeCardItem]
    let highlightCards: [ReaderThemeCardItem]
    let selectedThemeId: String?
    let lightThemeId: String?
    let darkThemeId: String?
    let effectivePaletteId: String
    let effectivePalette: ReaderThemeOption?
    let effectiveCssId: String?
    let cssMode: ReaderCssMode
    let effectiveHighlightIds: [String]
    let themeMode: ReaderThemeMode
    let themeSlot: String
    let fontOptions: [ReaderFontOption]
    let isReflowableEPUB: Bool
    let isFixedLayout: Bool

    var isBoldText: Bool { fontWeight >= 550 }

    var pageTurnStyle: ReaderPageTurnStyle {
        if scrolling { return .scroll }
        if pageCurlEnabled { return .curl }
        return pageAnimation ? .slide : .fast
    }

    var selectedPrimaryFont: ReaderFontOption? {
        fontOptions.first { $0.id == fontFamily }
    }

    var primaryFontLabel: String {
        selectedPrimaryFont?.name ?? bookDockText("默认字体")
    }

    init(
        values: [String: Any],
        fallbackAppearance: ReaderAppearance,
        fallbackShowHeaderFooter: Bool,
        availableFonts: [String],
        availableFontNames: [String: String],
        fontAliases: [String: String] = [:],
        fontOrder: [String] = [],
        accountFontOrder: [String] = [],
        preferences: [String: ReaderTheme.FontPreference]? = nil,
        instanceFontIDs: Set<String> = [],
        deletableAccountFontIDs: Set<String> = [],
        isTXT: Bool,
        chineseConversion: ReaderControls.ChineseConversion = .off
    ) {
        let fixed = values["fixed"] as? Bool ?? false
        isFixedLayout = fixed
        isReflowableEPUB = !isTXT && !fixed

        let primary = values["fontFamily"] as? String ?? "sans-serif"
        fontFamily = ReaderFontOption.resolvedID(fontAliases[primary] ?? primary)
        unavailableFontIDs = Set((values["unavailableFontIds"] as? [String] ?? []).map { fontAliases[$0] ?? $0 })
        fontSize = Self.int(values["fontSize"]) ?? fallbackAppearance.fontSize
        fontWeight = Self.int(values["fontWeight"]) ?? 400
        overrideBookFont = values["overrideBookFont"] as? Bool ?? false

        lineHeight = Self.double(values["lineHeight"]) ?? fallbackAppearance.lineHeight
        paragraphSpacing = Self.double(values["paragraphSpacing"]) ?? 0.5
        letterSpacing = Self.double(values["letterSpacing"]) ?? 0
        indent = Self.double(values["indent"]) ?? 2
        textAlignJustify = values["textAlignJustify"] as? Bool ?? true
        horizontalPadding = Self.double(values["horizontalPadding"]) ?? 24
        verticalPadding = Self.double(values["verticalPadding"]) ?? 0
        pageWidth = Self.double(values["pageWidth"]) ?? 0
        chapterTitleAlign = (values["chapterTitleAlign"] as? String).flatMap(ReaderChapterTitleAlign.init(rawValue:)) ?? .start
        chapterTitleSize = Self.double(values["chapterTitleSize"]) ?? 1.4
        chapterTitleTopSpacing = Self.double(values["chapterTitleTopSpacing"]) ?? 1.5
        chapterTitleBottomSpacing = Self.double(values["chapterTitleBottomSpacing"]) ?? 1.0
        overrideBookLayout = values["overrideBookLayout"] as? Bool ?? false

        scrolling = values["scrolling"] as? Bool ?? fallbackAppearance.scrolling
        pageAnimation = values["pageAnimation"] as? Bool ?? true
        pageCurlEnabled = values["pageCurlEnabled"] as? Bool ?? false
        showHeader = values["showHeader"] as? Bool ?? false
        headerLeft = (values["headerLeft"] as? String).flatMap(ReaderMarginalField.init(rawValue:)) ?? .none
        headerCenter = (values["headerCenter"] as? String).flatMap(ReaderMarginalField.init(rawValue:)) ?? .none
        headerRight = (values["headerRight"] as? String).flatMap(ReaderMarginalField.init(rawValue:)) ?? .none
        showFooter = values["showFooter"] as? Bool ?? fallbackShowHeaderFooter
        footerLeft = (values["footerLeft"] as? String).flatMap(ReaderMarginalField.init(rawValue:)) ?? .none
        footerCenter = (values["footerCenter"] as? String).flatMap(ReaderMarginalField.init(rawValue:)) ?? .chapter
        footerRight = (values["footerRight"] as? String).flatMap(ReaderMarginalField.init(rawValue:)) ?? .none
        marginalFontSize = Self.int(values["marginalFontSize"]) ?? 0
        self.chineseConversion = (values["chineseConversion"] as? String)
            .flatMap(ReaderControls.ChineseConversion.init(rawValue:)) ?? chineseConversion
        cleanReading = values["cleanReading"] as? Bool ?? false
        showFriendIdeas = values["showFriendIdeas"] as? Bool ?? true

        selectedThemeId = values["selectedThemeId"] as? String
        lightThemeId = values["lightThemeId"] as? String
        darkThemeId = values["darkThemeId"] as? String
        effectivePaletteId = values["effectivePaletteId"] as? String ?? (values["slot"] as? String == "dark" ? "night" : "paper")
        effectiveCssId = values["effectiveCssId"] as? String
        cssMode = (values["cssMode"] as? String).flatMap(ReaderCssMode.init(rawValue:)) ?? .follow
        effectiveHighlightIds = values["effectiveHighlightIds"] as? [String] ?? []
        themeMode = (values["mode"] as? String).flatMap(ReaderThemeMode.init(rawValue:)) ?? .system
        themeSlot = values["slot"] as? String ?? "light"

        let parsedThemes = Self.parseThemeOptions(values["themes"])
        themes = parsedThemes.isEmpty ? ReaderThemeOption.builtInDefaults : parsedThemes

        let parsedPalettes = Self.parseThemeOptions(values["palettes"])
        let availablePalettes = parsedPalettes.isEmpty ? ReaderThemeOption.builtInDefaults : parsedPalettes
        palettes = availablePalettes
        effectivePalette = (values["effectivePaletteId"] as? String).flatMap { id in
            availablePalettes.first { $0.id == id } ?? availablePalettes.first
        }

        cssCards = Self.parseCardItems(values["cssCards"])
        highlightCards = Self.parseCardItems(values["highlightCards"])

        var fonts = ReaderFontOption.systemFonts
        let existingIDs = Set(fonts.map(\.id))
        for id in availableFonts where !existingIDs.contains(id) && fontAliases[id] == nil {
            let name = availableFontNames[id] ?? BuiltinReadingFont.catalog.first { $0.id == id }?.name ?? id
            fonts.append(ReaderFontOption(id: id, name: name, isServer: !BuiltinReadingFont.catalog.contains { $0.id == id },
                                         isInstance: instanceFontIDs.contains(id), canDelete: deletableAccountFontIDs.contains(id)))
        }
        if let preferences {
            for index in fonts.indices where !fonts[index].isDevice {
                fonts[index].preference = preferences[fonts[index].id] ?? .init()
            }
        }
        let byID = Dictionary(fonts.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        fontOptions = ReaderTheme.orderedFontIDs(fonts.map(\.id), local: fontOrder, synced: accountFontOrder).compactMap { byID[$0] }
    }

    private static func double(_ raw: Any?) -> Double? {
        if let value = raw as? Double { return value }
        if let value = raw as? Int { return Double(value) }
        if let value = raw as? NSNumber { return value.doubleValue }
        return nil
    }

    private static func int(_ raw: Any?) -> Int? {
        if let value = raw as? Int { return value }
        if let value = raw as? Double { return Int(value.rounded()) }
        if let value = raw as? NSNumber { return value.intValue }
        return nil
    }

    private static func parseThemeOptions(_ raw: Any?) -> [ReaderThemeOption] {
        (raw as? [[String: Any]] ?? []).compactMap { item in
            guard let id = item["id"] as? String, let name = item["name"] as? String else { return nil }
            let colors = item["colors"] as? [String: Any]
            let bg = Self.hexColor(colors?["pageBg"]) ?? Self.hexColor(colors?["bg"]) ?? ReaderAppearance.Palette.paper.swatchColor
            let fg = Self.hexColor(colors?["fg"]) ?? ReaderAppearance.Palette.paper.inkColor
            let accent = Self.hexColor(colors?["primary"]) ?? Self.hexColor(colors?["accent"]) ?? Color.accentColor
            let wallpaper = item["wallpaper"] as? [String: Any]
            return ReaderThemeOption(id: id, name: name, background: bg, foreground: fg, accent: accent,
                                     wallpaperID: wallpaper?["wallpaperAssetId"] as? String,
                                     opacity: wallpaper?["wallpaperOpacity"] as? Double ?? 1,
                                     blur: wallpaper?["wallpaperBlur"] as? Double ?? 0)
        }
    }

    private static func parseCardItems(_ raw: Any?) -> [ReaderThemeCardItem] {
        (raw as? [[String: Any]] ?? []).compactMap { item in
            guard let id = item["id"] as? String, let name = item["name"] as? String else { return nil }
            return ReaderThemeCardItem(id: id, name: name)
        }
    }

    private static func hexColor(_ raw: Any?) -> Color? {
        guard let raw = raw as? String, raw.count == 7, raw.first == "#",
              let value = UInt32(raw.dropFirst(), radix: 16) else { return nil }
        return Color(
            red: Double((value >> 16) & 255) / 255,
            green: Double((value >> 8) & 255) / 255,
            blue: Double(value & 255) / 255
        )
    }
}

private struct SharedExportFile: Identifiable {
    let id = UUID()
    let url: URL
}

struct ReaderAppearanceSheet: View {
    private enum ThemeGallerySlot {
        case theme(ReaderThemeOption)
        case custom(palette: ReaderThemeOption)
    }

    let snapshot: ReaderAppearanceSnapshot
    let bookOverrideGroups: Set<ReaderSettingGroup>
    var horizontalPaddingLimit: Double = 44
    var presets: [ReaderPresetItem] = []
    var activePresetID: String? = nil
    let onUpdateFields: ([String: Any], ReaderSettingGroup) -> Void
    let onSelectTheme: (String) -> Void
    var onSelectPalette: (String) -> Void = { _ in }
    var onSetCss: (ReaderCssMode, String?) -> Void = { _, _ in }
    var onToggleHighlight: (String) -> Void = { _ in }
    let onSetThemeMode: (ReaderThemeMode) -> Void
    let onSelectPreset: (String?) -> Void
    var onSavePreset: (String) -> Void = { _ in }
    var onDeletePreset: (ReaderPresetItem) -> Void = { _ in }
    let onToggleBookOverrideGroup: (ReaderSettingGroup, Bool) -> Void
    let onResetAllBookOverrides: () -> Void
    var canManageServerResources: Bool = false
    var canUploadServerResources: Bool = false
    var deviceThemesRaw: String? = nil
    var accountThemesRaw: String? = nil
    var ownedInstanceThemes: String? = nil
    var themeCopy: ReaderThemeCopy? = nil
    var onImportDeviceFont: (URL) async throws -> Void = { _ in }
    var onUploadDeviceFont: (String) async throws -> Void = { _ in }
    var onRetryFont: () -> Void = {}
    var onDeleteFont: ([ReaderFontOption]) async throws -> Void = { _ in }
    var onFontPreference: (String, String?, Bool?, String?) async throws -> Void = { _, _, _, _ in }
    var onDeviceFontVisibilityChange: () -> Void = {}
    var onReorderThemes: (String, [String]) async throws -> Void = { _, _ in }
    var onReorderFonts: ([String]) async throws -> Void = { _ in }
    var onSaveDeviceFontOrder: ([String]) -> Void = { _ in }
    var onExportFont: ([ReaderFontOption]) async throws -> URL = { _ in throw ReaderServiceError.unavailable }
    var onImportThemePackage: (URL) async throws -> Void = { _ in }
    var onExportThemePackage: (Set<ReaderResourceKey>?) async throws -> CatalogFile = { _ in throw ReaderServiceError.unavailable }
    var orderScope = "device"
    var saveDefinition: (ReaderDefinition) async throws -> Void = { _ in }
    var imageData: (String) async throws -> Data = { _ in throw PublicationError.invalid }
    var onSavePalette: (ReaderPaletteDraft) async throws -> Void = { _ in }
    var onSaveCssCard: (ReaderCssCardDraft) async throws -> Void = { _ in }
    var undoDeletion: (() async throws -> Void)?
    var onResetBuiltin: (String, String, ReaderThemeResourceScope) async throws -> Void = { _, _, _ in }
    var onDeleteThemeCards: (Set<ReaderResourceKey>) async throws -> Void = { _ in }
    var replacements: ReaderBookReplacementsContext? = nil
    var onChromePreferencesChanged: (ReaderChromePreferences) -> Void = { _ in }
    var automaticTimingEnabled = true
    var onAutomaticTimingChanged: (Bool) -> Void = { _ in }

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var themeAction: ReaderThemeAction?
    @State private var directDefinition: ReaderDefinition?
    @State private var directDelete: (id: String, name: String, scope: ReaderThemeResourceScope)?
    @State private var directSharedFile: SharedExportFile?
    @State private var directError: String?
    @State private var directBusy = false
    @State private var fontRevision = 0
    @State private var orderRevision = 0
    @State private var path: [ReaderAppearanceRoute] = []
    @State private var selectedDetent = Self.halfHeight
    @State private var showingNewPresetAlert = false
    @State private var newPresetName = ""
    @State private var brightness: Double = Self.currentScreenBrightness()

    private static let halfHeight: PresentationDetent = .fraction(0.50)

    private static func currentScreenBrightness() -> Double {
        let scene = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }
            ?? UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        guard let value = scene?.screen.brightness, value >= 0 else { return 0.7 }
        return Double(value)
    }

    private func setScreenBrightness(_ value: Double) {
        let clamped = min(1, max(0, value))
        brightness = clamped
        let scene = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }
            ?? UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        scene?.screen.brightness = CGFloat(clamped)
    }

    private var maxFontSize: Int {
        horizontalSizeClass == .regular ? 48 : 40
    }

    private var activePreset: ReaderPresetItem? {
        guard let activePresetID else { return nil }
        return presets.first { $0.id == activePresetID }
    }

    private var fontSummary: String {
        let name = snapshot.selectedPrimaryFont?.displayName(orderScope, fontRevision) ?? snapshot.primaryFontLabel
        return snapshot.isBoldText ? name + " · " + bookDockText("加粗") : name
    }

    private var layoutSummary: String {
        let line = String(format: "%.1f", snapshot.lineHeight)
        let indent = snapshot.indent == 0
            ? bookDockText("无缩进")
            : "\(formatStep(snapshot.indent))em"
        return "\(bookDockText("行间距")) \(line) · \(indent)"
    }

    private var appearanceMixSummary: String? {
        snapshot.themes.first { $0.id == snapshot.selectedThemeId }?.name
    }

    private var bookOverrideSummary: String {
        if bookOverrideGroups.isEmpty {
            return bookDockText("无")
        }
        return ReaderSettingGroup.allCases
            .filter { bookOverrideGroups.contains($0) }
            .map(\.label)
            .joined(separator: "、")
    }

    var body: some View {
        let background = readerPanelBackground(for: colorScheme)
        NavigationStack(path: $path) {
            ScrollView {
                VStack(spacing: 14) {
                    controlDeck
                    themeGallery
                    detailGrid
                    bookOverrideCard
                    if let replacements {
                        replacementsEntryCard(effectiveCount: replacements.effectiveCount)
                    }
                    toolbarEntryCard
                    moreSettingsEntryCard
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 20)
            }
            .background(background)
            // Intentional iOS adaptation: uses "排版与主题" (and "排版" in bottom bar)
            // instead of Web's "阅读设置" to avoid colliding with the app-level "设置" tab.
            .navigationTitle(bookDockText("排版与主题"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    presetsMenu
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    themeModeMenu
                    Button {
                        dismiss()
                    } label: {
                        Label(bookDockText("关闭"), systemImage: "xmark")
                            .foregroundStyle(.primary)
                    }
                }
            }
            .alert(bookDockText("新建预设"), isPresented: $showingNewPresetAlert) {
                TextField(bookDockText("预设名称"), text: $newPresetName)
                Button(bookDockText("保存")) {
                    saveCurrentAsPreset()
                }
                Button(bookDockText("取消"), role: .cancel) {
                    newPresetName = ""
                }
            }
            .sheet(item: $directDefinition) { draft in
                ReaderDefinitionEditor(
                    draft: draft,
                    snapshot: snapshot,
                    library: ReaderComponentLibrary(
                        device: deviceThemesRaw,
                        account: accountThemesRaw,
                        instance: ownedInstanceThemes,
                        connected: canManageServerResources,
                        fonts: snapshot.fontOptions.filter { !$0.hidden(orderScope, fontRevision) },
                        imageData: imageData,
                        savePalette: onSavePalette,
                        saveCss: onSaveCssCard,
                        themeCopy: themeCopy
                    ),
                    onSave: saveDefinition
                )
            }
            .sheet(item: $directSharedFile) { item in
                ReaderShareFileSheet(urls: [item.url])
            }
            .confirmationDialog(
                bookDockText("确认删除？"),
                isPresented: Binding(
                    get: { directDelete != nil },
                    set: { if !$0 { directDelete = nil } }
                ),
                titleVisibility: .visible
            ) {
                if let target = directDelete {
                    Button(bookDockText("删除"), role: .destructive) {
                        directDelete = nil
                        runDirectAction {
                            try await onDeleteThemeCards([ReaderResourceKey(kind: "themes", id: target.id, scope: target.scope)])
                        }
                    }
                }
                Button(bookDockText("取消"), role: .cancel) {
                    directDelete = nil
                }
            } message: {
                if let target = directDelete {
                    Text(target.name)
                }
            }
            .alert(bookDockText("书坞"), isPresented: Binding(
                get: { directError != nil },
                set: { if !$0 { directError = nil } }
            )) {
                Button(bookDockText("好"), role: .cancel) { directError = nil }
            } message: {
                Text(directError ?? "")
            }
            .navigationDestination(for: ReaderAppearanceRoute.self) { route in
                switch route {
                case .font:
                    ReaderFontSettingsView(
                        snapshot: snapshot,
                        isBookOverride: bookOverrideGroups.contains(.font),
                        canManageServerResources: canManageServerResources,
                        canUploadServerResources: canUploadServerResources,
                        onUpdateFields: { onUpdateFields($0, .font) },
                        onToggleBookOverride: { onToggleBookOverrideGroup(.font, $0) },
                        onImportDeviceFont: onImportDeviceFont,
                        onUploadDeviceFont: onUploadDeviceFont,
                        onRetryFont: onRetryFont,
                        onDeleteFont: onDeleteFont,
                        onFontPreference: onFontPreference,
                        onDeviceFontVisibilityChange: onDeviceFontVisibilityChange,
                        onReorderFonts: onReorderFonts,
                        onSaveDeviceFontOrder: onSaveDeviceFontOrder,
                        onExportFont: onExportFont,
                        orderScope: orderScope,
                        revision: $fontRevision
                    )
                case .layout:
                    ReaderLayoutSettingsView(
                        snapshot: snapshot,
                        isBookOverride: bookOverrideGroups.contains(.layout),
                        horizontalPaddingLimit: horizontalPaddingLimit,
                        onUpdateFields: { onUpdateFields($0, .layout) },
                        onToggleBookOverride: { onToggleBookOverrideGroup(.layout, $0) }
                    )
                case .display:
                    ReaderDisplaySettingsView(
                        snapshot: snapshot,
                        isBookOverride: bookOverrideGroups.contains(.display),
                        onUpdateFields: { onUpdateFields($0, .display) },
                        onToggleBookOverride: { onToggleBookOverrideGroup(.display, $0) }
                    )
                case .theme:
                    ReaderThemeSettingsView(
                        snapshot: snapshot,
                        fonts: snapshot.fontOptions.filter { !$0.hidden(orderScope, fontRevision) },
                        isBookOverride: bookOverrideGroups.contains(.theme),
                        canManageAccountThemes: canManageServerResources,
                        deviceThemesRaw: deviceThemesRaw,
                        accountThemesRaw: accountThemesRaw,
                        instanceRaw: ownedInstanceThemes,
                        themeCopy: themeCopy,
                        resources: ReaderThemeSelectionIndex(device: deviceThemesRaw,
                                                             account: canManageServerResources ? accountThemesRaw : nil,
                                                             ownedInstance: ownedInstanceThemes),
                        onSelectPalette: onSelectPalette,
                        onSetCss: onSetCss,
                        onToggleHighlight: onToggleHighlight,
                        onToggleBookOverride: { onToggleBookOverrideGroup(.theme, $0) },
                        onImportThemePackage: onImportThemePackage,
                        onExportThemePackage: onExportThemePackage,
                        orderScope: orderScope,
                        orderRevision: $orderRevision,
                        themeAction: $themeAction,
                        onSelectTheme: onSelectTheme,
                        saveDefinition: saveDefinition,
                        imageData: imageData,
                        onSavePalette: onSavePalette,
                        onSaveCssCard: onSaveCssCard,
                        onReorderThemes: onReorderThemes,
                        undoDeletion: undoDeletion,
                        onResetBuiltin: onResetBuiltin,
                        onDeleteThemeCards: onDeleteThemeCards
                    )
                case .presets:
                    ReaderPresetManagerView(
                        presets: presets,
                        activePresetID: activePresetID,
                        onSelectPreset: selectPreset,
                        onDeletePreset: onDeletePreset
                    )
                case .replacements:
                    if let replacements {
                        ReaderBookReplacementsView(
                            bookID: replacements.bookID,
                            rules: replacements.rules,
                            chapters: replacements.chapters,
                            matchCounts: replacements.matchCounts,
                            readerReady: replacements.readerReady,
                            canEditBookRules: replacements.canEditBookRules,
                            canPublishToInstance: replacements.canPublishToInstance,
                            onToggleOverride: replacements.onToggleOverride,
                            onToggleBookRule: replacements.onToggleBookRule,
                            onSaveRule: replacements.onSaveRule,
                            onDeleteRule: replacements.onDeleteRule,
                            onJumpToPoint: { href, textOffset, replacement in
                                dismiss()
                                replacements.onJumpToPoint(href, textOffset, replacement)
                            },
                            onAppearLoadCounts: replacements.onAppearLoadCounts
                        )
                    }
                case .toolbar:
                    ReaderToolbarSettingsView(
                        onChromePreferencesChanged: onChromePreferencesChanged
                    )
                case .moreSettings:
                    ReaderMoreSettingsView(
                        automaticTimingEnabled: automaticTimingEnabled,
                        onAutomaticTimingChanged: onAutomaticTimingChanged,
                        onChromePreferencesChanged: onChromePreferencesChanged
                    )
                }
            }
        }
        .tint(.primary)
        .presentationBackground(background)
        .presentationDetents([Self.halfHeight, .fraction(0.82), .large], selection: $selectedDetent)
        .presentationDragIndicator(.visible)
        .presentationBackgroundInteraction(.enabled(upThrough: Self.halfHeight))
        .presentationContentInteraction(.scrolls)
        .onAppear {
            brightness = Self.currentScreenBrightness()
        }
        .onReceive(NotificationCenter.default.publisher(for: UIScreen.brightnessDidChangeNotification)) { _ in
            brightness = Self.currentScreenBrightness()
        }
    }

    private var presetsMenu: some View {
        Menu {
            if !presets.isEmpty {
                ForEach(presets) { preset in
                    Button {
                        selectPreset(preset)
                    } label: {
                        if activePresetID == preset.id {
                            Label(preset.name, systemImage: "checkmark")
                        } else {
                            Text(preset.name)
                        }
                    }
                }
                Divider()
            }

            Button {
                newPresetName = ""
                showingNewPresetAlert = true
            } label: {
                Label(bookDockText("新建预设"), systemImage: "plus")
            }

            if presets.contains(where: { !$0.isBuiltIn }) {
                Button {
                    path.append(.presets)
                } label: {
                    Label(bookDockText("管理预设"), systemImage: "slider.horizontal.3")
                }
            }
        } label: {
            HStack(spacing: 4) {
                Text(activePreset?.name ?? bookDockText("预设"))
                    .font(.subheadline)
                    .lineLimit(1)
                Image(systemName: "chevron.down")
                    .font(.caption2.weight(.semibold))
            }
            .foregroundStyle(.primary)
        }
    }

    private func selectPreset(_ preset: ReaderPresetItem) {
        onSelectPreset(activePresetID == preset.id ? nil : preset.id)
    }

    private var themeModeMenu: some View {
        Menu {
            ForEach(ReaderThemeMode.allCases) { mode in
                Button {
                    onSetThemeMode(mode)
                } label: {
                    if snapshot.themeMode == mode {
                        Label(mode.label, systemImage: "checkmark")
                    } else {
                        Label(mode.label, systemImage: mode.systemImage)
                    }
                }
            }
        } label: {
            Image(systemName: snapshot.themeMode.systemImage)
                .foregroundStyle(.primary)
                .accessibilityLabel(bookDockText("日夜模式"))
        }
    }

    private var controlDeck: some View {
        VStack(spacing: 10) {
            HStack(spacing: 10) {
                fontSizeCapsule
                pageTurnMenuCapsule
            }

            HStack(spacing: 10) {
                lineHeightCapsule
                horizontalMarginCapsule
            }

            brightnessCapsule
        }
    }

    private var fontSizeCapsule: some View {
        HStack(spacing: 0) {
            Button {
                onUpdateFields(["fontSize": max(12, snapshot.fontSize - 1)], .font)
            } label: {
                Text("A-")
                    .font(.subheadline.weight(.semibold))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(snapshot.fontSize <= 12)
            .opacity(snapshot.fontSize <= 12 ? 0.35 : 1)

            Divider()
                .frame(height: 18)

            Text("\(snapshot.fontSize)")
                .font(.caption.monospacedDigit().weight(.medium))
                .foregroundStyle(.secondary)
                .frame(width: 34)

            Divider()
                .frame(height: 18)

            Button {
                onUpdateFields(["fontSize": min(maxFontSize, snapshot.fontSize + 1)], .font)
            } label: {
                Text("A+")
                    .font(.body.weight(.semibold))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(snapshot.fontSize >= maxFontSize)
            .opacity(snapshot.fontSize >= maxFontSize ? 0.35 : 1)
        }
        .frame(height: 46)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
    }

    private var pageTurnMenuCapsule: some View {
        Menu {
            ForEach(ReaderPageTurnStyle.allCases) { style in
                Button {
                    onUpdateFields(style.displayFields, .display)
                } label: {
                    if snapshot.pageTurnStyle == style {
                        Label(style.label, systemImage: "checkmark")
                    } else {
                        Label(style.label, systemImage: style.systemImage)
                    }
                }
            }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: snapshot.pageTurnStyle.systemImage)
                    .font(.subheadline.weight(.medium))
                Text(snapshot.pageTurnStyle.label)
                    .font(.subheadline.weight(.medium))
                Image(systemName: "chevron.up.chevron.down")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
            .foregroundStyle(.primary)
            .frame(width: 118, height: 46)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(bookDockText("阅读模式"))
        .accessibilityValue(snapshot.pageTurnStyle.label)
    }

    private var brightnessCapsule: some View {
        let isDark = colorScheme == .dark
        return HStack(spacing: 10) {
            Image(systemName: isDark ? "sun.min.fill" : "sun.min")
                .font(.caption.weight(.medium))
                .foregroundStyle(isDark ? Color.white : Color.primary.opacity(0.65))

            Slider(
                value: Binding(
                    get: { brightness },
                    set: { setScreenBrightness($0) }
                ),
                in: 0.05...1.0
            )
            .tint(.primary)

            Image(systemName: isDark ? "sun.max.fill" : "sun.max")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(isDark ? Color.white : Color.primary)
        }
        .padding(.horizontal, 14)
        .frame(height: 46)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
        .accessibilityElement(children: .combine)
        .accessibilityLabel(bookDockText("屏幕亮度"))
    }

    private var lineHeightCapsule: some View {
        compactStepperCapsule(
            systemImage: "arrow.up.and.down.text.horizontal",
            accessibilityLabel: bookDockText("行间距"),
            valueText: String(format: "%.1f", snapshot.lineHeight),
            canDecrement: snapshot.lineHeight > 1.1,
            canIncrement: snapshot.lineHeight < 2.5,
            onDecrement: {
                let next = max(1.1, ((snapshot.lineHeight - 0.1) * 10).rounded() / 10)
                onUpdateFields(["lineHeight": next], .layout)
            },
            onIncrement: {
                let next = min(2.5, ((snapshot.lineHeight + 0.1) * 10).rounded() / 10)
                onUpdateFields(["lineHeight": next], .layout)
            }
        )
    }

    private var horizontalMarginCapsule: some View {
        let value = min(horizontalPaddingLimit, max(0, snapshot.horizontalPadding))
        return compactStepperCapsule(
            systemImage: "arrow.left.and.right",
            accessibilityLabel: bookDockText("左右边距"),
            valueText: "\(Int(value.rounded()))",
            canDecrement: value > 0,
            canIncrement: value < horizontalPaddingLimit,
            onDecrement: {
                let next = max(0, value.rounded() - 4)
                onUpdateFields(["horizontalPadding": next], .layout)
            },
            onIncrement: {
                let next = min(horizontalPaddingLimit, value.rounded() + 4)
                onUpdateFields(["horizontalPadding": next], .layout)
            }
        )
    }

    private func compactStepperCapsule(
        systemImage: String,
        accessibilityLabel: String,
        valueText: String,
        canDecrement: Bool,
        canIncrement: Bool,
        onDecrement: @escaping () -> Void,
        onIncrement: @escaping () -> Void
    ) -> some View {
        HStack(spacing: 0) {
            Image(systemName: systemImage)
                .font(.caption.weight(.medium))
                .foregroundStyle(.secondary)
                .frame(width: 28)
                .padding(.leading, 8)

            Divider()
                .frame(height: 16)

            Button(action: onDecrement) {
                Image(systemName: "minus")
                    .font(.caption.weight(.semibold))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!canDecrement)
            .opacity(canDecrement ? 1 : 0.35)

            Text(valueText)
                .font(.caption.monospacedDigit().weight(.medium))
                .foregroundStyle(.primary)
                .frame(minWidth: 28)

            Button(action: onIncrement) {
                Image(systemName: "plus")
                    .font(.caption.weight(.semibold))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!canIncrement)
            .opacity(canIncrement ? 1 : 0.35)
        }
        .frame(maxWidth: .infinity)
        .frame(height: 46)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
        .accessibilityElement(children: .combine)
        .accessibilityLabel(accessibilityLabel)
        .accessibilityValue(valueText)
    }

    private func handleDirectThemeAction(item: ReaderThemeOption, operation: ReaderThemeAction.Operation) {
        let resources = ReaderThemeSelectionIndex(
            device: deviceThemesRaw,
            account: canManageServerResources ? accountThemesRaw : nil,
            ownedInstance: ownedInstanceThemes
        )
        let defaultScope: ReaderThemeResourceScope = canManageServerResources ? .account : .device
        let source = resources.editableScope("themes", item.id)
        switch operation {
        case .reset:
            runDirectAction { try await onResetBuiltin("themes", item.id, defaultScope) }
        case .export:
            runDirectAction {
                let exported = try await onExportThemePackage([ReaderResourceKey(kind: "themes", id: item.id, scope: source ?? defaultScope)])
                directSharedFile = SharedExportFile(url: exported.url)
            }
        case .delete:
            if let source { directDelete = (id: item.id, name: item.name, scope: source) }
        case .copy:
            if let themeCopy { runDirectAction { try await themeCopy.copy("themes", item.id, source) } }
        case .edit:
            let origin = source ?? defaultScope
            let raw = origin == .device ? deviceThemesRaw : origin == .instance ? ownedInstanceThemes : accountThemesRaw
            var draft = ReaderDefinition(kind: "themes", originalID: item.id, scope: origin)
            do {
                if let library = try? ReadingResources.themeLibraryObject(raw),
                   let record = (library["themes"] as? [[String: Any]])?.first(where: { $0["id"] as? String == item.id }),
                   let cards = record["cards"] {
                    draft.cards = try JSONDecoder().decode(ReaderCombination.self, from: JSONSerialization.data(withJSONObject: cards))
                } else if ReaderThemeLibraryHelper.builtInPaletteIDs.contains(item.id) {
                    draft.cards.paletteId = item.id
                }
                draft.rule.name = item.name
                directDefinition = draft
            } catch {
                directError = error.localizedDescription
            }
        }
    }

    private func runDirectAction(_ operation: @escaping () async throws -> Void) {
        guard !directBusy else { return }
        directBusy = true
        Task { @MainActor in
            defer { directBusy = false }
            do {
                try await operation()
            } catch {
                directError = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private static func resolvedThemeGallerySlots(
        ordered: [ReaderThemeOption],
        lightThemeId: String?,
        darkThemeId: String?,
        currentSlot: String,
        selectedThemeId: String?,
        effectivePalette: ReaderThemeOption?
    ) -> [ThemeGallerySlot] {
        var themes = Array(ordered.prefix(4))
        guard !themes.isEmpty else { return [] }

        let lightTheme = lightThemeId.flatMap { id in ordered.first { $0.id == id } }
        let darkTheme = darkThemeId.flatMap { id in ordered.first { $0.id == id } }

        // Keep existing visible slots in place; only replace slot 0 (light) or
        // the last slot (dark) when an active slot's theme lies outside the top 4.
        if let lightTheme, !themes.contains(where: { $0.id == lightTheme.id }) {
            if themes.count < 4 {
                themes.insert(lightTheme, at: 0)
            } else if themes[0].id == darkTheme?.id {
                let preservedDark = themes[0]
                themes[0] = lightTheme
                themes[themes.count - 1] = preservedDark
            } else {
                themes[0] = lightTheme
            }
        }

        if let darkTheme, !themes.contains(where: { $0.id == darkTheme.id }) {
            if themes.count < 4 {
                themes.append(darkTheme)
            } else if themes[themes.count - 1].id == lightTheme?.id {
                let preservedLight = themes[themes.count - 1]
                themes[themes.count - 1] = darkTheme
                themes[0] = preservedLight
            } else {
                themes[themes.count - 1] = darkTheme
            }
        }

        var slots = themes.map(ThemeGallerySlot.theme)

        if selectedThemeId == nil, let customPalette = effectivePalette {
            let activeBaseId = currentSlot == "dark" ? darkTheme?.id : lightTheme?.id
            let fallbackIndex = currentSlot == "dark" ? slots.count - 1 : 0
            let targetIndex = activeBaseId.flatMap { id in
                themes.firstIndex { $0.id == id }
            } ?? fallbackIndex
            slots[targetIndex] = .custom(palette: customPalette)
        }

        return slots
    }

    private var themeGallery: some View {
        let ordered = ReaderResourceOrder.sorted(snapshot.themes, "themes", orderScope, orderRevision, accountThemesRaw)
        let slots = Self.resolvedThemeGallerySlots(
            ordered: ordered,
            lightThemeId: snapshot.lightThemeId,
            darkThemeId: snapshot.darkThemeId,
            currentSlot: snapshot.themeSlot,
            selectedThemeId: snapshot.selectedThemeId,
            effectivePalette: snapshot.effectivePalette
        )
        let animation: Animation? = reduceMotion ? nil : .easeInOut(duration: 0.2)
        return HStack(spacing: 8) {
            ForEach(Array(slots.enumerated()), id: \.offset) { _, slot in
                switch slot {
                case .theme(let item):
                    themeCard(item)
                case .custom(let customPalette):
                    ReaderThemeTileSample(item: customPalette, name: bookDockText("自定义"),
                                          selected: true, imageData: imageData)
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel(bookDockText("自定义"))
                        .accessibilityValue(customPalette.name)
                        .accessibilityAddTraits(.isSelected)
                }
            }
        }
        .animation(animation, value: snapshot.selectedThemeId)
    }

    private func themeCard(_ item: ReaderThemeOption) -> some View {
        ReaderThemeTile(item: item, selected: snapshot.selectedThemeId == item.id,
                        flexible: true,
                        imageData: imageData, onSelectTheme: onSelectTheme)
            .contextMenu {
                let builtIn = ReaderThemeLibraryHelper.builtInPaletteIDs.contains(item.id)
                let scope = ReaderThemeLibraryHelper.cardScope(kind: "themes", id: item.id, deviceRaw: deviceThemesRaw, accountRaw: accountThemesRaw)
                let shared = ReaderThemeLibraryHelper.cardScope(kind: "themes", id: item.id, deviceRaw: nil, accountRaw: ownedInstanceThemes)
                let editable = builtIn || scope != nil || shared != nil
                let copyable = themeCopy != nil
                if editable || copyable {
                    ReaderThemeMenu(editable: editable, copyable: copyable, exportable: editable, builtin: builtIn) { operation in
                        handleDirectThemeAction(item: item, operation: operation)
                    }
                }
            }
    }

    private var detailGrid: some View {
        let columns = [
            GridItem(.flexible(), spacing: 10),
            GridItem(.flexible(), spacing: 10),
        ]
        return LazyVGrid(columns: columns, spacing: 10) {
            detailTile(
                route: .font,
                title: bookDockText("字体"),
                systemImage: "character",
                summary: fontSummary
            )
            detailTile(
                route: .layout,
                title: bookDockText("布局"),
                systemImage: "text.alignleft",
                summary: layoutSummary
            )
            detailTile(
                route: .display,
                title: bookDockText("显示"),
                systemImage: "eye"
            )
            detailTile(
                route: .theme,
                title: bookDockText("主题"),
                systemImage: "paintpalette",
                summary: appearanceMixSummary
            )
        }
    }

    private func detailTile(
        route: ReaderAppearanceRoute,
        title: String,
        systemImage: String,
        summary: String? = nil
    ) -> some View {
        Button {
            path.append(route)
        } label: {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Image(systemName: systemImage)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.tertiary)
                }

                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Text(summary ?? "")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1, reservesSpace: true)
                        .accessibilityHidden(summary == nil)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    private var bookOverrideCard: some View {
        Menu {
            ForEach(ReaderSettingGroup.allCases) { group in
                let enabled = bookOverrideGroups.contains(group)
                Button {
                    onToggleBookOverrideGroup(group, !enabled)
                } label: {
                    if enabled {
                        Label(group.label, systemImage: "checkmark")
                    } else {
                        Text(group.label)
                    }
                }
            }

            if !bookOverrideGroups.isEmpty {
                Divider()
                // Intentional iOS adaptation: clears all 4 per-book override groups at once
                // (Web clears each group individually via "恢复跟随").
                Button(bookDockText("恢复全部跟随"), role: .destructive) {
                    onResetAllBookOverrides()
                }
            }
        } label: {
            HStack(spacing: 10) {
                Image(systemName: bookOverrideGroups.isEmpty ? "pin" : "pin.fill")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(bookOverrideGroups.isEmpty ? AnyShapeStyle(.primary) : AnyShapeStyle(Color.accentColor))
                Text(bookDockText("本书独立设置"))
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                Spacer(minLength: 8)
                Text(bookOverrideSummary)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Image(systemName: "chevron.up.chevron.down")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
            .padding(.horizontal, 14)
            .frame(height: 46)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .menuActionDismissBehavior(.disabled)
    }

    private func replacementsEntryCard(effectiveCount: Int) -> some View {
        NavigationLink(value: ReaderAppearanceRoute.replacements) {
            HStack(spacing: 10) {
                Image(systemName: "arrow.left.arrow.right")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                Text(bookDockText("文本替换"))
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                Spacer(minLength: 8)
                Text(effectiveCount > 0
                     ? String(format: bookDockText("生效 %lld 条"), effectiveCount)
                     : bookDockText("管理"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Image(systemName: "chevron.right")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
            .padding(.horizontal, 14)
            .frame(height: 46)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var toolbarEntryCard: some View {
        NavigationLink(value: ReaderAppearanceRoute.toolbar) {
            HStack(spacing: 10) {
                Image(systemName: "slider.horizontal.3")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                Text(bookDockText("工具栏与操作"))
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                Spacer(minLength: 8)
                Image(systemName: "chevron.right")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
            .padding(.horizontal, 14)
            .frame(height: 46)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var moreSettingsEntryCard: some View {
        NavigationLink(value: ReaderAppearanceRoute.moreSettings) {
            HStack(spacing: 10) {
                Image(systemName: "gearshape")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                Text(bookDockText("更多设置"))
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                Spacer(minLength: 8)
                Image(systemName: "chevron.right")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
            .padding(.horizontal, 14)
            .frame(height: 46)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 15, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func saveCurrentAsPreset() {
        let trimmed = newPresetName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        onSavePreset(trimmed)
        newPresetName = ""
    }
}

private struct ReaderFontSettingsView: View {
    let snapshot: ReaderAppearanceSnapshot
    let isBookOverride: Bool
    let canManageServerResources: Bool
    var canUploadServerResources: Bool = false
    let onUpdateFields: ([String: Any]) -> Void
    let onToggleBookOverride: (Bool) -> Void
    let onImportDeviceFont: (URL) async throws -> Void
    let onUploadDeviceFont: (String) async throws -> Void
    let onRetryFont: () -> Void
    let onDeleteFont: ([ReaderFontOption]) async throws -> Void
    @Environment(\.canPublishReaderResources) private var owner
    var onFontPreference: (String, String?, Bool?, String?) async throws -> Void = { _, _, _, _ in }
    var onDeviceFontVisibilityChange: () -> Void = {}
    let onReorderFonts: ([String]) async throws -> Void
    var onSaveDeviceFontOrder: ([String]) -> Void = { _ in }
    let onExportFont: ([ReaderFontOption]) async throws -> URL

    var orderScope = "device"
    @Binding var revision: Int
    @State private var renaming: ReaderFontOption?
    @State private var proposedName = ""
    @State private var availability = "user"

    @State private var downloadTasks: [String: Task<Void, Never>] = [:]
    @State private var downloadProgress: [String: Double] = [:]
    @State private var importing = false
    @State private var editMode: EditMode = .inactive
    @State private var orderDraft = ResourceOrderDraft()
    @State private var busy = false
    @State private var savingFontPreferences: Set<String> = []
    @State private var selection: Set<String> = []
    @State private var pendingDelete: ReaderFontOption?
    @State private var sharedFile: SharedExportFile?
    @State private var errorMessage: String?

    private var orderKey: String { ReadingOrderSync.key(orderScope, "fonts") }

    private static let gridColumns = [
        GridItem(.flexible(), spacing: 10),
        GridItem(.flexible(), spacing: 10),
    ]

    private static var fontContentTypes: [UTType] {
        var types: [UTType] = [.font, .data]
        if let woff = UTType(filenameExtension: "woff") { types.append(woff) }
        if let woff2 = UTType(filenameExtension: "woff2") { types.append(woff2) }
        return types
    }

    var body: some View {
        List(selection: editMode.isEditing ? $selection : nil) {
            if canManageServerResources {
                ResourceOrderRetry(orderKey: orderKey, write: onReorderFonts)
            }
            if editMode == .active {
                let fonts = orderDraft.arranged(snapshot.fontOptions, scope: orderScope)
                Section {
                    ForEach(fonts) { option in
                        primaryFontRow(option)
                            .tag(option.id)
                            .selectionDisabled(!option.isServer || busy)
                            .contextMenu { fontMenu(option) }
                    }
                    .onMove { source, destination in
                        orderDraft.move(fonts.map(\.id), from: source, to: destination, scope: orderScope)
                    }
                }
            } else {
                Section {
                    LazyVGrid(columns: Self.gridColumns, spacing: 10) {
                        ForEach(snapshot.fontOptions.filter { !$0.hidden(orderScope, revision) }) { option in
                            fontGridCard(option)
                        }
                    }
                    .listRowInsets(EdgeInsets(top: 6, leading: 0, bottom: 6, trailing: 0))
                    .listRowBackground(Color.clear)
                }
            }

            Section {
                // Intentional iOS adaptation: maps Web's multi-step `fontWeight` ("字体粗细")
                // to a Bold toggle (400 vs 600) because built-in iOS CJK fonts only expose regular/bold.
                Toggle(bookDockText("加粗文字"), isOn: Binding(
                    get: { snapshot.isBoldText },
                    set: { onUpdateFields(["fontWeight": $0 ? 600 : 400]) }
                ))
                .tint(nil as Color?)

                if snapshot.isReflowableEPUB {
                    Toggle(bookDockText("覆盖书籍字体"), isOn: Binding(
                        get: { snapshot.overrideBookFont },
                        set: { onUpdateFields(["overrideBookFont": $0]) }
                    ))
                    .tint(nil as Color?)
                }
            }

            Section {
                Toggle(bookDockText("本书独立字体"), isOn: Binding(
                    get: { isBookOverride },
                    set: { onToggleBookOverride($0) }
                ))
                .tint(nil as Color?)
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("字体"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if busy {
                    ProgressView()
                }
                if snapshot.fontOptions.count > 1 || editMode.isEditing {
                    ResourceOrderEditButton(editMode: $editMode, finish: finishOrdering)
                }
                if editMode != .active {
                    Button {
                        importing = true
                    } label: {
                        Image(systemName: "plus")
                    }
                    .disabled(busy)
                    .accessibilityLabel(bookDockText("导入字体"))
                }
            }
        }
        .environment(\.editMode, $editMode)
        .safeAreaInset(edge: .bottom) {
            if editMode.isEditing {
                let fonts = snapshot.fontOptions.filter(\.isServer)
                ResourceSelectionBar(
                    selection: $selection, selectable: Set(fonts.map(\.id)),
                    deletable: Set(fonts.filter { $0.isDevice || $0.canDelete }.map(\.id)),
                    deleteMessage: { ids in
                        let shared = fonts.filter { ids.contains($0.id) && $0.isInstance }.count
                        return shared == 0 ? "" : String(format: bookDockText("其中 %lld 款为实例共享字体，删除会影响所有用户。"), shared)
                    },
                    export: { ids in exportFonts(fonts.filter { ids.contains($0.id) }) },
                    delete: { ids in deleteFonts(fonts.filter { ids.contains($0.id) }) }
                ).disabled(busy)
            }
        }
        .onChange(of: orderScope) {
            orderDraft = ResourceOrderDraft()
            selection.removeAll()
            renaming = nil
            pendingDelete = nil
            sharedFile = nil
            editMode = .inactive
        }
        .onDisappear {
            editMode = .inactive
            orderDraft = ResourceOrderDraft()
            selection.removeAll()
        }
        .task(id: orderScope) {
            if canManageServerResources { ReadingOrderSync.shared.retry(orderKey, write: onReorderFonts) }
        }
        .fileImporter(isPresented: $importing, allowedContentTypes: Self.fontContentTypes, allowsMultipleSelection: false) { result in
            guard case .success(let urls) = result, let url = urls.first else {
                if case .failure(let error) = result { errorMessage = error.localizedDescription }
                return
            }
            runAction { try await onImportDeviceFont(url) }
        }
        .sheet(item: $renaming) { font in
            NavigationStack {
                Form {
                    TextField(bookDockText("名称"), text: $proposedName)
                    if owner && font.isServer && !font.isDevice {
                        ResourceSharingSection(availability: $availability)
                    }
                }
                .navigationTitle(bookDockText("编辑字体"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button(bookDockText("取消")) { renaming = nil } }
                    ToolbarItem(placement: .confirmationAction) {
                        let name = proposedName.trimmingCharacters(in: .whitespacesAndNewlines)
                        Button(bookDockText("保存")) {
                            let scope = availability == (font.isInstance ? "instance" : "user") ? nil : availability
                            let changedName = name == font.displayName(orderScope, revision) ? nil : name
                            renaming = nil
                            guard changedName != nil || scope != nil else { return }
                            if canManageServerResources && !font.isDevice {
                                saveFontPreference(font.id, name: changedName, availability: scope)
                            } else {
                                font.rename(name, scope: orderScope)
                                revision += 1
                            }
                        }.disabled(name.isEmpty || name.count > 100)
                    }
                }
            }.presentationDetents([.medium, .large])
        }
        .confirmationDialog(
            bookDockText("删除字体？"),
            isPresented: Binding(
                get: { pendingDelete != nil },
                set: { if !$0 { pendingDelete = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let target = pendingDelete {
                Button(bookDockText("删除"), role: .destructive) {
                    pendingDelete = nil
                    deleteFonts([target])
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                pendingDelete = nil
            }
        } message: {
            if let target = pendingDelete {
                Text(target.displayName(orderScope, revision))
                if target.isInstance { Text(bookDockText("删除共享字体会影响所有用户。")) }
            }
        }
        .sheet(item: $sharedFile) { item in
            ReaderShareFileSheet(url: item.url)
        }
        .alert(bookDockText("书坞"), isPresented: Binding(
            get: { errorMessage != nil },
            set: { if !$0 { errorMessage = nil } }
        )) {
            Button(bookDockText("好"), role: .cancel) {
                errorMessage = nil
            }
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private func finishOrdering() {
        selection.removeAll()
        let current = snapshot.fontOptions.map(\.id)
        guard let ids = orderDraft.finish(current, scope: orderScope) else { return }
        let remote = ids.filter { !$0.hasPrefix("device-") }
        onSaveDeviceFontOrder(ids)
        if canManageServerResources, remote != current.filter({ !$0.hasPrefix("device-") }) {
            ReadingOrderSync.shared.enqueue(remote, key: orderKey, write: onReorderFonts)
        }
    }

    private func runAction(_ operation: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task { @MainActor in
            defer { busy = false }
            do {
                try await operation()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func fontPreferenceKey(_ id: String) -> String {
        "\(orderScope).\(id)"
    }

    private func saveFontPreference(_ id: String, name: String? = nil, enabled: Bool? = nil, availability: String? = nil) {
        let key = fontPreferenceKey(id)
        guard savingFontPreferences.insert(key).inserted else { return }
        Task { @MainActor in
            defer { savingFontPreferences.remove(key) }
            do {
                try await onFontPreference(id, name, enabled, availability)
            } catch is CancellationError {
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func exportFonts(_ fonts: [ReaderFontOption]) {
        runAction {
            let url = try await onExportFont(fonts)
            sharedFile = SharedExportFile(url: url)
        }
    }

    private func deleteFonts(_ fonts: [ReaderFontOption]) {
        runAction {
            try await onDeleteFont(fonts)
            selection.subtract(fonts.map(\.id))
        }
    }

    private func fontGridCard(_ option: ReaderFontOption) -> some View {
        let selected = snapshot.fontFamily == option.id
        let usingFallback = selected && snapshot.unavailableFontIDs.contains(option.id)
        let isDownloading = downloadTasks[option.id] != nil
        let progress = downloadProgress[option.id] ?? 0
        let customFontName = FontPreviewRegistry.customFontName(for: option)

        let button = Button {
            selectFont(option)
        } label: {
            HStack(spacing: 6) {
                Text(option.displayName(orderScope, revision))
                    .font(customFontName.map { .custom($0, size: 15) } ?? .subheadline.weight(selected ? .medium : .regular))
                    .foregroundStyle(selected ? Color.accentColor : .primary)
                    .lineLimit(1)
                Spacer(minLength: 4)
                if let builtin = option.builtin, !builtin.isDownloaded {
                    if isDownloading {
                        ZStack {
                            Circle()
                                .stroke(Color.secondary.opacity(0.25), lineWidth: 2)
                            Circle()
                                .trim(from: 0, to: max(0.06, progress))
                                .stroke(Color.accentColor, style: StrokeStyle(lineWidth: 2, lineCap: .round))
                                .rotationEffect(.degrees(-90))
                            Image(systemName: "xmark")
                                .font(.system(size: 8, weight: .bold))
                                .foregroundStyle(.secondary)
                        }
                        .frame(width: 18, height: 18)
                        .accessibilityLabel(bookDockText("取消下载"))
                    } else {
                        HStack(spacing: 4) {
                            Text("\(builtin.approximatelyMB)M")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                            Image(systemName: "arrow.down.circle")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                        .accessibilityLabel(bookDockText("下载到本机"))
                    }
                } else if usingFallback {
                    Image(systemName: "arrow.clockwise")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else if selected {
                    Image(systemName: "checkmark")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                        .accessibilityHidden(true)
                }
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .padding(.horizontal, 12)
            .background(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(selected ? Color.accentColor.opacity(0.06) : Color(.secondarySystemGroupedBackground))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .strokeBorder(selected ? Color.accentColor.opacity(0.65) : Color.clear, lineWidth: 1.5)
            )
            .contentShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])

        return ReaderContextMenuCard(
            items: fontMenuItems(option),
            cornerRadius: 10,
            content: button
                .accessibilityActions { fontMenu(option) }
                .tint(.primary)
        )
    }

    private func fontMenuItems(_ option: ReaderFontOption) -> [ReaderContextMenuItem] {
        var items: [ReaderContextMenuItem] = [
            ReaderContextMenuItem(
                title: bookDockText("编辑"),
                systemImage: "pencil",
                isDisabled: savingFontPreferences.contains(fontPreferenceKey(option.id))
            ) {
                proposedName = option.displayName(orderScope, revision)
                availability = option.isInstance ? "instance" : "user"
                renaming = option
            }
        ]
        if snapshot.fontFamily == option.id && snapshot.unavailableFontIDs.contains(option.id) {
            items.append(ReaderContextMenuItem(title: bookDockText("重试"), systemImage: "arrow.clockwise") {
                onRetryFont()
            })
        }
        if let builtin = option.builtin, builtin.isDownloaded {
            items.append(ReaderContextMenuItem(title: bookDockText("移除下载"), systemImage: "trash", isDestructive: true) {
                runAction {
                    try builtin.removeDownload()
                    if snapshot.fontFamily == option.id { onUpdateFields(["fontFamily": "sans-serif"]) }
                }
            })
        }
        if option.isDevice && canManageServerResources && canUploadServerResources {
            items.append(ReaderContextMenuItem(title: bookDockText("上传到服务器"), systemImage: "icloud.and.arrow.up") {
                runAction { try await onUploadDeviceFont(option.id) }
            })
        }
        if option.isServer {
            items.append(ReaderContextMenuItem(title: bookDockText("导出"), systemImage: "square.and.arrow.up") {
                exportFonts([option])
            })
        }
        if option.isDevice || option.canDelete {
            items.append(ReaderContextMenuItem(title: bookDockText("删除"), systemImage: "trash", isDestructive: true) {
                pendingDelete = option
            })
        }
        return items
    }

    @ViewBuilder private func fontMenu(_ option: ReaderFontOption) -> some View {
        Button {
            proposedName = option.displayName(orderScope, revision)
            availability = option.isInstance ? "instance" : "user"
            renaming = option
        } label: { Label(bookDockText("编辑"), systemImage: "pencil") }
        .disabled(savingFontPreferences.contains(fontPreferenceKey(option.id)))
        if snapshot.fontFamily == option.id && snapshot.unavailableFontIDs.contains(option.id) {
            Button {
                onRetryFont()
            } label: {
                Label(bookDockText("重试"), systemImage: "arrow.clockwise")
            }
        }
        if let builtin = option.builtin, builtin.isDownloaded {
            Button(role: .destructive) {
                runAction {
                    try builtin.removeDownload()
                    if snapshot.fontFamily == option.id { onUpdateFields(["fontFamily": "sans-serif"]) }
                }
            } label: {
                Label(bookDockText("移除下载"), systemImage: "trash")
            }
        }
        if option.isDevice && canManageServerResources && canUploadServerResources {
            Button {
                runAction { try await onUploadDeviceFont(option.id) }
            } label: {
                Label(bookDockText("上传到服务器"), systemImage: "icloud.and.arrow.up")
            }
        }
        if option.isServer {
            Button {
                exportFonts([option])
            } label: {
                Label(bookDockText("导出"), systemImage: "square.and.arrow.up")
            }
        }
        if option.isDevice || option.canDelete {
            Button(role: .destructive) {
                pendingDelete = option
            } label: {
                Label(bookDockText("删除"), systemImage: "trash")
            }
        }
    }

    private func primaryFontRow(_ option: ReaderFontOption) -> some View {
        let hidden = option.hidden(orderScope, revision)
        let saving = savingFontPreferences.contains(fontPreferenceKey(option.id))
        let customFontName = FontPreviewRegistry.customFontName(for: option)
        return HStack {
            Text(option.displayName(orderScope, revision))
                .font(customFontName.map { .custom($0, size: 16) } ?? .body)
                .foregroundStyle(.primary)
                .lineLimit(1)
            if option.isInstance { Text(bookDockText("实例共享")).font(.caption).foregroundStyle(.secondary) }
            Spacer()
            if saving { ProgressView().controlSize(.small) }
            if option.id != "sans-serif" {
                Toggle(option.displayName(orderScope, revision), isOn: Binding(
                    get: { !hidden },
                    set: { enabled in
                        if canManageServerResources && !option.isDevice {
                            saveFontPreference(option.id, enabled: enabled)
                        } else {
                            option.setEnabled(enabled, scope: orderScope)
                            revision += 1
                            onDeviceFontVisibilityChange()
                        }
                    }
                ))
                .labelsHidden()
                .tint(nil as Color?)
                .disabled(saving)
            }
        }
    }

    private func selectFont(_ option: ReaderFontOption) {
        if let activeTask = downloadTasks[option.id] {
            activeTask.cancel()
            downloadTasks.removeValue(forKey: option.id)
            downloadProgress.removeValue(forKey: option.id)
            return
        }
        guard let builtin = option.builtin, !builtin.isDownloaded else {
            onUpdateFields(["fontFamily": option.id])
            return
        }
        downloadProgress[option.id] = 0
        downloadTasks[option.id] = Task { @MainActor in
            defer {
                downloadTasks.removeValue(forKey: option.id)
                downloadProgress.removeValue(forKey: option.id)
            }
            do {
                try await builtin.download { progress in
                    downloadProgress[option.id] = progress
                }
                onUpdateFields(["fontFamily": option.id])
            } catch is CancellationError {
                // User tapped again to cancel download.
            } catch {
                errorMessage = bookDockText("字体下载失败，请重试。")
            }
        }
    }

}

private struct ReaderLayoutSettingsView: View {
    let snapshot: ReaderAppearanceSnapshot
    let isBookOverride: Bool
    let horizontalPaddingLimit: Double
    let onUpdateFields: ([String: Any]) -> Void
    let onToggleBookOverride: (Bool) -> Void

    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    private var horizontalPadding: Double {
        min(horizontalPaddingLimit, max(0, snapshot.horizontalPadding))
    }

    private var maxVerticalPadding: Double {
        horizontalSizeClass == .regular ? 120 : 80
    }

    private var chapterTitleSummary: String {
        let size = String(format: "%.1f×", snapshot.chapterTitleSize)
        return "\(snapshot.chapterTitleAlign.label) · \(size)"
    }

    var body: some View {
        List {
            // Intentional iOS adaptation: uses concise section titles ("段落"/"页面")
            // instead of Web's "文字排版"/"版面尺寸" for compact insetGrouped list headers.
            Section(bookDockText("段落")) {
                sliderRow(
                    title: bookDockText("行间距"),
                    valueText: String(format: "%.1f", snapshot.lineHeight),
                    value: Binding(
                        get: { min(2.5, max(1.1, snapshot.lineHeight)) },
                        set: { onUpdateFields(["lineHeight": ($0 * 10).rounded() / 10]) }
                    ),
                    range: 1.1...2.5,
                    step: 0.1
                )

                stepperRow(
                    title: bookDockText("段间距"),
                    valueText: "\(formatStep(snapshot.paragraphSpacing)) em",
                    value: Binding(
                        get: { min(2.5, max(0, snapshot.paragraphSpacing)) },
                        set: { onUpdateFields(["paragraphSpacing": ($0 * 10).rounded() / 10]) }
                    ),
                    range: 0...2.5,
                    step: 0.1
                )

                stepperRow(
                    title: bookDockText("字间距"),
                    valueText: "\(formatStep(snapshot.letterSpacing)) px",
                    value: Binding(
                        get: { min(3, max(-1, snapshot.letterSpacing)) },
                        set: { onUpdateFields(["letterSpacing": ($0 * 2).rounded() / 2]) }
                    ),
                    range: -1...3,
                    step: 0.5
                )

                stepperRow(
                    title: bookDockText("首行缩进"),
                    valueText: "\(formatStep(snapshot.indent)) em",
                    value: Binding(
                        get: { min(4, max(0, snapshot.indent)) },
                        set: { onUpdateFields(["indent": ($0 * 2).rounded() / 2]) }
                    ),
                    range: 0...4,
                    step: 0.5
                )

                Toggle(bookDockText("两端对齐"), isOn: Binding(
                    get: { snapshot.textAlignJustify },
                    set: { onUpdateFields(["textAlignJustify": $0]) }
                ))
                .tint(nil as Color?)
            }

            Section(bookDockText("页面")) {
                sliderRow(
                    title: bookDockText("左右边距"),
                    valueText: "\(Int(horizontalPadding.rounded()))",
                    value: Binding(
                        get: { horizontalPadding },
                        set: { onUpdateFields(["horizontalPadding": $0.rounded()]) }
                    ),
                    range: 0...max(4, horizontalPaddingLimit),
                    step: 4
                )
                .disabled(horizontalPaddingLimit == 0)

                sliderRow(
                    title: bookDockText("上下边距"),
                    valueText: "\(Int(snapshot.verticalPadding.rounded()))",
                    value: Binding(
                        get: { min(maxVerticalPadding, max(0, snapshot.verticalPadding)) },
                        set: { onUpdateFields(["verticalPadding": $0.rounded()]) }
                    ),
                    range: 0...maxVerticalPadding,
                    step: 4
                )

                if horizontalSizeClass == .regular {
                    HStack {
                        Text(bookDockText("页面宽度"))
                        Spacer()
                        Text(snapshot.pageWidth <= 0 ? bookDockText("自适应") : "\(Int(snapshot.pageWidth.rounded())) px")
                            .font(.subheadline.monospacedDigit())
                            .foregroundStyle(.secondary)
                        Stepper("", onIncrement: {
                            let next = snapshot.pageWidth <= 0 ? 650 : min(1400, snapshot.pageWidth + 50)
                            onUpdateFields(["pageWidth": next])
                        }, onDecrement: {
                            let next = snapshot.pageWidth <= 400 ? 0 : snapshot.pageWidth - 50
                            onUpdateFields(["pageWidth": next])
                        })
                        .labelsHidden()
                    }
                }
            }

            Section {
                NavigationLink {
                    ReaderChapterTitleSettingsView(
                        snapshot: snapshot,
                        onUpdateFields: onUpdateFields
                    )
                } label: {
                    HStack {
                        Text(bookDockText("章节标题"))
                        Spacer()
                        Text(chapterTitleSummary)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                }

                if snapshot.isReflowableEPUB {
                    Toggle(bookDockText("覆盖书籍布局"), isOn: Binding(
                        get: { snapshot.overrideBookLayout },
                        set: { onUpdateFields(["overrideBookLayout": $0]) }
                    ))
                    .tint(nil as Color?)
                }
            }

            Section {
                Toggle(bookDockText("本书独立布局"), isOn: Binding(
                    get: { isBookOverride },
                    set: { onToggleBookOverride($0) }
                ))
                .tint(nil as Color?)
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("布局"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func sliderRow(
        title: String,
        valueText: String,
        value: Binding<Double>,
        range: ClosedRange<Double>,
        step: Double
    ) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(title)
                Spacer()
                Text(valueText)
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            Slider(value: value, in: range, step: step)
        }
        .padding(.vertical, 2)
    }

    private func stepperRow(
        title: String,
        valueText: String,
        value: Binding<Double>,
        range: ClosedRange<Double>,
        step: Double
    ) -> some View {
        HStack {
            Text(title)
            Spacer()
            Text(valueText)
                .font(.subheadline.monospacedDigit())
                .foregroundStyle(.secondary)
            Stepper("", value: value, in: range, step: step)
                .labelsHidden()
        }
    }
}

private struct ReaderChapterTitleSettingsView: View {
    let snapshot: ReaderAppearanceSnapshot
    let onUpdateFields: ([String: Any]) -> Void

    var body: some View {
        List {
            Section {
                Picker(bookDockText("对齐方式"), selection: Binding(
                    get: { snapshot.chapterTitleAlign },
                    set: { onUpdateFields(["chapterTitleAlign": $0.rawValue]) }
                )) {
                    ForEach(ReaderChapterTitleAlign.allCases) { align in
                        Text(align.label).tag(align)
                    }
                }
                .pickerStyle(.segmented)
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 0, trailing: 0))
            }

            Section {
                HStack {
                    Text(bookDockText("字号"))
                    Spacer()
                    Text(String(format: "%.1f×", snapshot.chapterTitleSize))
                        .font(.subheadline.monospacedDigit())
                        .foregroundStyle(.secondary)
                    Stepper(
                        "",
                        value: Binding(
                            get: { min(2.0, max(1.0, snapshot.chapterTitleSize)) },
                            set: { onUpdateFields(["chapterTitleSize": ($0 * 10).rounded() / 10]) }
                        ),
                        in: 1.0...2.0,
                        step: 0.1
                    )
                    .labelsHidden()
                }

                HStack {
                    Text(bookDockText("上边距"))
                    Spacer()
                    Text("\(formatStep(snapshot.chapterTitleTopSpacing)) em")
                        .font(.subheadline.monospacedDigit())
                        .foregroundStyle(.secondary)
                    Stepper(
                        "",
                        value: Binding(
                            get: { min(6.0, max(0.0, snapshot.chapterTitleTopSpacing)) },
                            set: { onUpdateFields(["chapterTitleTopSpacing": ($0 * 4).rounded() / 4]) }
                        ),
                        in: 0.0...6.0,
                        step: 0.25
                    )
                    .labelsHidden()
                }

                HStack {
                    Text(bookDockText("下边距"))
                    Spacer()
                    Text("\(formatStep(snapshot.chapterTitleBottomSpacing)) em")
                        .font(.subheadline.monospacedDigit())
                        .foregroundStyle(.secondary)
                    Stepper(
                        "",
                        value: Binding(
                            get: { min(6.0, max(0.0, snapshot.chapterTitleBottomSpacing)) },
                            set: { onUpdateFields(["chapterTitleBottomSpacing": ($0 * 4).rounded() / 4]) }
                        ),
                        in: 0.0...6.0,
                        step: 0.25
                    )
                    .labelsHidden()
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("章节标题"))
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct ReaderDisplaySettingsView: View {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    let snapshot: ReaderAppearanceSnapshot
    let isBookOverride: Bool
    let onUpdateFields: ([String: Any]) -> Void
    let onToggleBookOverride: (Bool) -> Void

    var body: some View {
        List {
            Section {
                if dynamicTypeSize.isAccessibilitySize {
                    pageTurnPicker.pickerStyle(.menu)
                } else {
                    pageTurnPicker.pickerStyle(.segmented)
                }
            }

            Section {
                Toggle(bookDockText("页眉"), isOn: Binding(
                    get: { snapshot.showHeader },
                    set: { onUpdateFields(["showHeader": $0]) }
                ))
                .tint(nil as Color?)

                if snapshot.showHeader {
                    // Intentional iOS adaptation: uses two-char row labels ("左侧/居中/右侧")
                    // instead of Web's single-char table headers ("左/中/右") for SwiftUI List pickers.
                    marginalPicker(bookDockText("左侧"), selection: snapshot.headerLeft) {
                        onUpdateFields(["headerLeft": $0.rawValue])
                    }
                    marginalPicker(bookDockText("居中"), selection: snapshot.headerCenter) {
                        onUpdateFields(["headerCenter": $0.rawValue])
                    }
                    marginalPicker(bookDockText("右侧"), selection: snapshot.headerRight) {
                        onUpdateFields(["headerRight": $0.rawValue])
                    }
                }
            }

            Section {
                Toggle(bookDockText("页脚"), isOn: Binding(
                    get: { snapshot.showFooter },
                    set: { onUpdateFields(["showFooter": $0]) }
                ))
                .tint(nil as Color?)

                if snapshot.showFooter {
                    marginalPicker(bookDockText("左侧"), selection: snapshot.footerLeft) {
                        onUpdateFields(["footerLeft": $0.rawValue])
                    }
                    marginalPicker(bookDockText("居中"), selection: snapshot.footerCenter) {
                        onUpdateFields(["footerCenter": $0.rawValue])
                    }
                    marginalPicker(bookDockText("右侧"), selection: snapshot.footerRight) {
                        onUpdateFields(["footerRight": $0.rawValue])
                    }
                }
            }

            Section {
                Picker(bookDockText("简繁转换"), selection: Binding(
                    get: { snapshot.chineseConversion },
                    set: { onUpdateFields(["chineseConversion": $0.rawValue]) }
                )) {
                    ForEach(ReaderControls.ChineseConversion.allCases) { mode in
                        Text(mode.label).tag(mode)
                    }
                }

                if snapshot.isReflowableEPUB {
                    Toggle(bookDockText("纯净阅读"), isOn: Binding(
                        get: { snapshot.cleanReading },
                        set: { onUpdateFields(["cleanReading": $0]) }
                    ))
                    .tint(nil as Color?)
                }

                Toggle(bookDockText("显示他人想法"), isOn: Binding(
                    get: { snapshot.showFriendIdeas },
                    set: { onUpdateFields(["showFriendIdeas": $0]) }
                ))
                .tint(nil as Color?)
            }

            Section {
                Toggle(bookDockText("本书独立显示"), isOn: Binding(
                    get: { isBookOverride },
                    set: { onToggleBookOverride($0) }
                ))
                .tint(nil as Color?)
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("显示"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private var pageTurnPicker: some View {
        Picker(bookDockText("阅读模式"), selection: Binding(
            get: { snapshot.pageTurnStyle },
            set: { onUpdateFields($0.displayFields) }
        )) {
            ForEach(ReaderPageTurnStyle.allCases) { style in
                Text(style.label).tag(style)
            }
        }
    }

    private func marginalPicker(
        _ title: String,
        selection: ReaderMarginalField,
        onChange: @escaping (ReaderMarginalField) -> Void
    ) -> some View {
        Picker(title, selection: Binding(get: { selection }, set: onChange)) {
            ForEach(ReaderMarginalField.allCases) { field in
                Text(field.label).tag(field)
            }
        }
    }
}

private enum ReaderResourceOrder {
    static func ids(_ current: [String], _ kind: String, _ scope: String, _ account: String?) -> [String] {
        let local = UserDefaults.standard.stringArray(forKey: "reader.order.\(scope).\(kind)") ?? []
        guard !local.isEmpty else { return current }
        let library = try? ReadingResources.themeLibraryObject(account)
        let pending = ReadingOrderSync.shared.pending[ReadingOrderSync.key(scope, kind)]
        let synced = pending ?? (library?[kind] as? [[String: Any]] ?? []).compactMap { $0["id"] as? String }
        return ReaderTheme.orderedFontIDs(current, local: local, synced: synced)
    }

    static func sorted<T: Identifiable>(_ items: [T], _ kind: String, _ scope: String, _ revision: Int, _ account: String?) -> [T] where T.ID == String {
        let byID = Dictionary(items.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        return ids(items.map(\.id), kind, scope, account).compactMap { byID[$0] }
    }
}

private struct ReaderThemeAction {
    enum Operation: Hashable {
        case edit, copy, delete, export, reset

        var label: (title: String, icon: String) {
            switch self {
            case .edit: (bookDockText("编辑"), "pencil")
            case .copy: (bookDockText("复制"), "doc.on.doc")
            case .delete: (bookDockText("删除"), "trash")
            case .export: (bookDockText("导出"), "square.and.arrow.up")
            case .reset: (bookDockText("恢复默认"), "arrow.counterclockwise")
            }
        }
    }

    let item: ReaderThemeOption
    let operation: Operation
}

private struct ReaderThemeMenu: View {
    let editable: Bool
    let copyable: Bool
    var exportable = false
    var builtin = false
    let action: (ReaderThemeAction.Operation) -> Void

    var operations: [ReaderThemeAction.Operation] {
        var operations: [ReaderThemeAction.Operation] = []
        if editable { operations.append(.edit) }
        if exportable { operations.append(.export) }
        if copyable { operations.append(.copy) }
        if builtin { operations.append(.reset) }
        else if editable { operations.append(.delete) }
        return operations
    }

    var body: some View {
        ForEach(operations, id: \.self) { operation in
            Button(role: operation == .delete ? .destructive : nil) {
                action(operation)
            } label: {
                Label(operation.label.title, systemImage: operation.label.icon)
            }
        }
    }
}

enum ReaderThemeGalleryLayout {
    static let paletteWidth: CGFloat = 56
    private static let spacing: CGFloat = 8

    static func row<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: spacing, content: content)
        }
    }

    static func themeWidth(in viewport: CGFloat, count: Int) -> CGFloat {
        let count = CGFloat(max(1, count))
        let width = (viewport - spacing * (count - 1)) / count
        return min(104, max(70, width))
    }
}

// Attach the interaction to the card so UIKit lifts its view instead of the List cell.
private struct ReaderContextMenuItem {
    let title: String
    let systemImage: String
    var isDestructive = false
    var isDisabled = false
    let action: () -> Void
}

/// Hosts a card inside a `List` row with a per-card `UIContextMenuInteraction` so long-pressing
/// lifts only the card instead of the enclosing `UICollectionViewCell`.
private struct ReaderContextMenuCard<Content: View>: UIViewControllerRepresentable {
    let items: [ReaderContextMenuItem]
    let cornerRadius: CGFloat
    let content: Content

    func makeCoordinator() -> Coordinator {
        Coordinator(items: items, cornerRadius: cornerRadius)
    }

    func makeUIViewController(context: Context) -> UIHostingController<Content> {
        let controller = UIHostingController(rootView: content)
        controller.safeAreaRegions = []
        controller.view.backgroundColor = .clear
        controller.view.addInteraction(UIContextMenuInteraction(delegate: context.coordinator))
        return controller
    }

    func updateUIViewController(_ controller: UIHostingController<Content>, context: Context) {
        controller.rootView = content
        context.coordinator.items = items
    }

    func sizeThatFits(
        _ proposal: ProposedViewSize,
        uiViewController controller: UIHostingController<Content>,
        context: Context
    ) -> CGSize? {
        guard let width = proposal.width, width.isFinite else { return nil }
        let size = controller.sizeThatFits(in: CGSize(width: width, height: .greatestFiniteMagnitude))
        return CGSize(width: width, height: size.height)
    }

    final class Coordinator: NSObject, UIContextMenuInteractionDelegate {
        var items: [ReaderContextMenuItem]
        let cornerRadius: CGFloat

        init(items: [ReaderContextMenuItem], cornerRadius: CGFloat) {
            self.items = items
            self.cornerRadius = cornerRadius
        }

        // Work around the Swift optimizer crash in swiftlang/swift#90385.
        @inline(never)
        deinit {}

        func contextMenuInteraction(
            _ interaction: UIContextMenuInteraction,
            configurationForMenuAtLocation location: CGPoint
        ) -> UIContextMenuConfiguration? {
            let items = items
            guard !items.isEmpty else { return nil }
            return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { _ in
                UIMenu(children: items.map { item in
                    var attributes: UIMenuElement.Attributes = []
                    if item.isDestructive { attributes.insert(.destructive) }
                    if item.isDisabled { attributes.insert(.disabled) }
                    return UIAction(
                        title: item.title,
                        image: UIImage(systemName: item.systemImage),
                        attributes: attributes
                    ) { _ in item.action() }
                })
            }
        }

        func contextMenuInteraction(
            _ interaction: UIContextMenuInteraction,
            configuration: UIContextMenuConfiguration,
            highlightPreviewForItemWithIdentifier identifier: any NSCopying
        ) -> UITargetedPreview? {
            preview(for: interaction)
        }

        func contextMenuInteraction(
            _ interaction: UIContextMenuInteraction,
            configuration: UIContextMenuConfiguration,
            dismissalPreviewForItemWithIdentifier identifier: any NSCopying
        ) -> UITargetedPreview? {
            preview(for: interaction)
        }

        private func preview(for interaction: UIContextMenuInteraction) -> UITargetedPreview? {
            guard let view = interaction.view, view.window != nil else { return nil }
            let parameters = UIPreviewParameters()
            parameters.backgroundColor = .clear
            parameters.visiblePath = UIBezierPath(roundedRect: view.bounds, cornerRadius: cornerRadius)
            return UITargetedPreview(view: view, parameters: parameters)
        }
    }
}

private struct ReaderThemeGalleryCard<Content: View>: View {
    let menu: ReaderThemeMenu
    let cornerRadius: CGFloat
    let content: Content

    var body: some View {
        ReaderContextMenuCard(
            items: menu.operations.map { operation in
                let label = operation.label
                return ReaderContextMenuItem(
                    title: label.title,
                    systemImage: label.icon,
                    isDestructive: operation == .delete
                ) { menu.action(operation) }
            },
            cornerRadius: cornerRadius,
            content: content
        )
    }
}

private struct ReaderThemeTile: View {
    let item: ReaderThemeOption
    let selected: Bool
    var count: Int? = nil
    var flexible = false
    let imageData: (String) async throws -> Data
    let onSelectTheme: (String) -> Void

    var body: some View {
        if flexible {
            button.frame(maxWidth: .infinity)
        } else if let count {
            button.containerRelativeFrame(.horizontal) { viewport, _ in
                ReaderThemeGalleryLayout.themeWidth(in: viewport, count: count)
            }
        } else {
            button.frame(width: 76)
        }
    }

    var button: some View {
        Button {
            onSelectTheme(item.id)
        } label: {
            ReaderThemeTileSample(item: item, name: item.name, selected: selected, imageData: imageData)
        }
        .buttonStyle(.borderless)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct ReaderThemeTileSample: View {
    static let height: CGFloat = 78

    let item: ReaderThemeOption
    let name: String
    let selected: Bool
    let imageData: (String) async throws -> Data

    var body: some View {
        VStack(spacing: 5) {
            Text("Aa")
                .font(.title3.weight(.semibold))
                .foregroundStyle(item.foreground)

            VStack(spacing: 3) {
                Capsule()
                    .fill(item.foreground.opacity(0.22))
                    .frame(width: 28, height: 2)
                Capsule()
                    .fill(item.accent.opacity(0.55))
                    .frame(width: 18, height: 2)
            }

            Text(name)
                .font(.caption2.weight(selected ? .semibold : .medium))
                .foregroundStyle(item.foreground.opacity(selected ? 0.95 : 0.72))
                .lineLimit(1)
                .padding(.top, 2)
        }
        .frame(maxWidth: .infinity)
        .frame(height: Self.height)
        .background { item.paper(imageData) }
        .clipShape(RoundedRectangle(cornerRadius: 15, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .strokeBorder(
                    selected ? Color.accentColor : Color.primary.opacity(0.12),
                    lineWidth: selected ? 2.2 : 0.8
                )
        )
        .overlay(alignment: .topTrailing) {
            if selected {
                Image(systemName: "checkmark")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(Color.accentColor)
                    .padding(4)
                    .background(Color(.systemBackground), in: Circle())
                    .padding(4)
                    .accessibilityHidden(true)
            }
        }
    }
}

struct ReaderThemeChoiceRow<Content: View>: View {
    let selected: Bool
    let action: () -> Void
    @ViewBuilder let label: () -> Content

    var body: some View {
        Button(action: action) {
            HStack {
                label()
                Spacer()
                Image(systemName: "checkmark")
                    .foregroundStyle(.primary)
                    .opacity(selected ? 1 : 0)
                    .accessibilityHidden(true)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.borderless)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct ReaderThemeSettingsView: View {
    private struct PendingCardDelete {
        let kind: String
        let id: String
        let name: String
        let scope: ReaderThemeResourceScope
    }

    let snapshot: ReaderAppearanceSnapshot
    let fonts: [ReaderFontOption]
    let isBookOverride: Bool
    let canManageAccountThemes: Bool
    let deviceThemesRaw: String?
    let accountThemesRaw: String?
    var instanceRaw: String? = nil
    var themeCopy: ReaderThemeCopy? = nil
    let resources: ReaderThemeSelectionIndex
    let onSelectPalette: (String) -> Void
    let onSetCss: (ReaderCssMode, String?) -> Void
    let onToggleHighlight: (String) -> Void
    let onToggleBookOverride: (Bool) -> Void
    let onImportThemePackage: (URL) async throws -> Void
    let onExportThemePackage: (Set<ReaderResourceKey>?) async throws -> CatalogFile
    let orderScope: String
    @Binding var orderRevision: Int
    @Binding var themeAction: ReaderThemeAction?
    let onSelectTheme: (String) -> Void
    let saveDefinition: (ReaderDefinition) async throws -> Void
    let imageData: (String) async throws -> Data
    let onSavePalette: (ReaderPaletteDraft) async throws -> Void
    let onSaveCssCard: (ReaderCssCardDraft) async throws -> Void
    var onReorderThemes: (String, [String]) async throws -> Void = { _, _ in }
    var undoDeletion: (() async throws -> Void)?
    var onResetBuiltin: (String, String, ReaderThemeResourceScope) async throws -> Void = { _, _, _ in }
    let onDeleteThemeCards: (Set<ReaderResourceKey>) async throws -> Void

    @State private var busy = false
    @State private var importingPackage = false
    @State private var sharedFile: SharedExportFile?
    @State private var editingPalette: ReaderPaletteDraft?
    @State private var editingCss: ReaderCssCardDraft?
    @State private var pendingDelete: PendingCardDelete?
    @State private var errorMessage: String?

    @State private var selection: Set<ReaderResourceKey> = []
    @State private var editMode: EditMode = .inactive
    @State private var orderDrafts: [String: ResourceOrderDraft] = [:]
    @State private var definition: ReaderDefinition?

    private var defaultScope: ReaderThemeResourceScope { canManageAccountThemes ? .account : .device }

    private func sorted<T: Identifiable>(_ items: [T], _ kind: String) -> [T] where T.ID == String {
        let saved = ReaderResourceOrder.sorted(items, kind, orderScope, orderRevision, accountThemesRaw)
        return orderDrafts[kind]?.arranged(saved, scope: orderScope) ?? saved
    }

    private var orderGroups: [(kind: String, ids: [String])] {
        [
            ("themes", snapshot.themes.map(\.id)),
            ("palettes", snapshot.palettes.map(\.id)),
            ("css", snapshot.cssCards.map(\.id)),
            ("highlights", snapshot.highlightCards.map(\.id)),
        ]
    }

    private func isAccountOrderItem(_ kind: String, _ id: String) -> Bool {
        resources.key(kind, id)?.scope == .account ||
        (["themes", "palettes"].contains(kind) && ReaderThemeLibraryHelper.builtInPaletteIDs.contains(id))
    }

    private func finishOrdering() {
        selection.removeAll()
        for (kind, ids) in orderGroups {
            guard var draft = orderDrafts[kind] else { continue }
            let current = ReaderResourceOrder.ids(ids, kind, orderScope, accountThemesRaw)
            guard let next = draft.finish(current, scope: orderScope) else { continue }
            UserDefaults.standard.set(next, forKey: "reader.order.\(orderScope).\(kind)")
            let personal = next.filter { isAccountOrderItem(kind, $0) }
            if canManageAccountThemes, personal != current.filter({ isAccountOrderItem(kind, $0) }) {
                let key = ReadingOrderSync.key(orderScope, kind)
                ReadingOrderSync.shared.enqueue(personal, key: key) { try await onReorderThemes(kind, $0) }
            }
        }
        orderDrafts.removeAll()
        orderRevision += 1
    }

    private func header(_ title: String, kind: String) -> some View {
        HStack {
            Text(title)
            Spacer()
            if !editMode.isEditing {
                Button { open(kind) } label: {
                    Image(systemName: "plus")
                        .font(.subheadline.weight(.medium))
                }
                .buttonStyle(.borderless)
                .accessibilityLabel(bookDockText("新建") + title)
            }
        }
    }

    private func menu(_ kind: String, _ id: String, _ name: String, swipe: Bool = false) -> ReaderThemeMenu {
        let editable = editableScope(kind: kind, id: id) != nil
        let builtin = ["themes", "palettes"].contains(kind) && ReaderThemeLibraryHelper.builtInPaletteIDs.contains(id)
        let copyable = themeCopy != nil
        return ReaderThemeMenu(editable: editable || builtin, copyable: !swipe && copyable, exportable: !swipe && (editable || builtin), builtin: builtin) { operation in
            open(kind, id, name, operation)
        }
    }

    private var selectable: Set<ReaderResourceKey> {
        let groups = ["themes": snapshot.themes.map(\.id), "palettes": snapshot.palettes.map(\.id),
                      "css": snapshot.cssCards.map(\.id), "highlights": snapshot.highlightCards.map(\.id)]
        var keys = Set<ReaderResourceKey>()
        for (kind, ids) in groups {
            for id in ids {
                if let key = resources.key(kind, id) { keys.insert(key) }
            }
        }
        return keys
    }

    private func rows(_ kind: String, _ items: [ReaderThemeCardItem]) -> some View {
        ForEach(items) { item in
            Group {
                if editMode.isEditing {
                    batchRow(kind, item)
                } else {
                    let highlight = kind == "highlights"
                    let selected = highlight ? snapshot.effectiveHighlightIds.contains(item.id) : snapshot.effectiveCssId == item.id
                    ReaderThemeChoiceRow(selected: selected, action: {
                        if highlight { onToggleHighlight(item.id) }
                        else { onSetCss(selected ? .off : .card, item.id) }
                    }) {
                        if highlight { ReaderRuleSample(style: ruleStyle(item.id)) }
                        Text(item.name)
                    }
                }
            }
            .contextMenu { menu(kind, item.id, item.name) }
            .swipeActions(allowsFullSwipe: false) { menu(kind, item.id, item.name, swipe: true) }
        }
        .onMove { source, destination in
            guard !busy, editMode.isEditing else { return }
            orderDrafts[kind, default: ResourceOrderDraft()].move(
                items.map(\.id), from: source, to: destination, scope: orderScope
            )
        }
        .moveDisabled(!editMode.isEditing || busy)
    }

    private func batchRow(_ kind: String, _ item: ReaderThemeCardItem) -> some View {
        let key = resources.key(kind, item.id)
        let selected = key.map { selection.contains($0) } ?? false
        let canSelect = key != nil && !busy
        return Button {
            guard let key, canSelect else { return }
            if selected { selection.remove(key) }
            else { selection.insert(key) }
        } label: {
            HStack {
                Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(canSelect ? (selected ? Color.accentColor : Color(.secondaryLabel)) : Color(.quaternaryLabel))
                    .frame(width: 24)
                    .accessibilityHidden(true)
                if kind == "themes" || kind == "palettes",
                   let sample = (kind == "themes" ? snapshot.themes : snapshot.palettes).first(where: { $0.id == item.id }) {
                    Text(kind == "themes" ? "Aa" : "A")
                        .foregroundStyle(sample.foreground)
                        .frame(width: 36, height: 36)
                        .background { sample.paper(imageData) }
                        .clipShape(RoundedRectangle(cornerRadius: kind == "themes" ? 8 : 18, style: .continuous))
                        .accessibilityHidden(true)
                }
                if kind == "highlights" { ReaderRuleSample(style: ruleStyle(item.id)) }
                Text(item.name)
                if key?.scope == .instance {
                    Text(bookDockText("实例共享")).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!canSelect)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func gallery(_ kind: String, _ items: [ReaderThemeOption]) -> some View {
        Group {
            if editMode.isEditing {
                rows(kind, items.map { ReaderThemeCardItem(id: $0.id, name: $0.name) })
            } else {
                ReaderThemeGalleryLayout.row {
                    ForEach(items) { item in
                        galleryItem(kind, item, count: items.count)
                    }
                }
                .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
                .listRowBackground(Color.clear)
            }
        }
    }

    @ViewBuilder private func galleryItem(_ kind: String, _ item: ReaderThemeOption, count: Int) -> some View {
        let menu = menu(kind, item.id, item.name)
        if kind == "themes" {
            let tile = ReaderThemeTile(item: item, selected: snapshot.selectedThemeId == item.id,
                                       imageData: imageData, onSelectTheme: onSelectTheme)
            ReaderThemeGalleryCard(
                menu: menu,
                cornerRadius: 15,
                content: tile.button.accessibilityActions { menu }.tint(.primary)
            )
            .frame(height: ReaderThemeTileSample.height)
            .containerRelativeFrame(.horizontal) { viewport, _ in
                ReaderThemeGalleryLayout.themeWidth(in: viewport, count: count)
            }
        } else {
            ReaderThemeGalleryCard(
                menu: menu,
                cornerRadius: 12,
                content: swatch(item)
                    .accessibilityActions { menu }
                    .tint(.primary)
                    .fixedSize(horizontal: false, vertical: true)
            )
            .frame(width: ReaderThemeGalleryLayout.paletteWidth)
        }
    }

    private func swatch(_ item: ReaderThemeOption) -> some View {
        let selected = snapshot.effectivePaletteId == item.id
        return Button {
            if !selected { onSelectPalette(item.id) }
        } label: {
            VStack(spacing: 5) {
                Text("A").font(.title3).foregroundStyle(item.foreground).frame(width: 46, height: 46)
                    .background { item.paper(imageData) }.clipShape(Circle())
                    .overlay(Circle().strokeBorder(selected ? Color.accentColor : .primary.opacity(0.12), lineWidth: selected ? 2 : 1))
                    .overlay(alignment: .bottomTrailing) {
                        if selected {
                            Image(systemName: "checkmark.circle.fill").foregroundStyle(Color.accentColor)
                                .background(Color(.systemBackground), in: Circle())
                        }
                    }
                Text(item.name).font(.caption).lineLimit(1)
            }
            .frame(width: ReaderThemeGalleryLayout.paletteWidth)
        }.buttonStyle(.borderless).accessibilityAddTraits(selected ? .isSelected : [])
    }

    @ViewBuilder private func orderRetry(_ kind: String) -> some View {
        if canManageAccountThemes {
            ResourceOrderRetry(orderKey: ReadingOrderSync.key(orderScope, kind)) {
                try await onReorderThemes(kind, $0)
            }
        }
    }

    var body: some View {
        List {
            Section {
                gallery("themes", sorted(snapshot.themes, "themes"))
                orderRetry("themes")
            } header: { header(bookDockText("主题"), kind: "themes") }
            Section {
                gallery("palettes", sorted(snapshot.palettes, "palettes"))
                orderRetry("palettes")
            } header: { header(bookDockText("配色"), kind: "palettes") }
            Section {
                if snapshot.cssCards.isEmpty { Text(bookDockText("暂无自定义 CSS")).foregroundStyle(.secondary) }
                rows("css", sorted(snapshot.cssCards, "css"))
                orderRetry("css")
            } header: { header(bookDockText("自定义 CSS"), kind: "css") }
            Section {
                if snapshot.highlightCards.isEmpty { Text(bookDockText("暂无规则")).foregroundStyle(.secondary) }
                rows("highlights", sorted(snapshot.highlightCards, "highlights"))
                orderRetry("highlights")
            } header: { header(bookDockText("高亮规则"), kind: "highlights") }
            Section {
                Toggle(bookDockText("本书独立主题"), isOn: Binding(
                    get: { isBookOverride },
                    set: { onToggleBookOverride($0) }
                ))
                .tint(nil as Color?)
            }
        }
        .listStyle(.insetGrouped)
        .listSectionSpacing(.compact)
        .navigationTitle(bookDockText("主题"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if busy {
                    ProgressView()
                }
                if let undoDeletion {
                    Button { runAction(undoDeletion) } label: {
                        Label(bookDockText("撤销删除"), systemImage: "arrow.uturn.backward")
                    }.disabled(busy)
                }
                ResourceOrderEditButton(editMode: $editMode, finish: finishOrdering).disabled(busy)
                Menu {
                    Button {
                        importingPackage = true
                    } label: {
                        Label(bookDockText("导入主题包"), systemImage: "square.and.arrow.down")
                    }
                    Button {
                        exportPackage()
                    } label: {
                        Label(bookDockText("导出本机主题包"), systemImage: "square.and.arrow.up")
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                }
                .disabled(busy)
                .accessibilityLabel(bookDockText("更多操作"))
            }
        }
        .fileImporter(
            isPresented: $importingPackage,
            allowedContentTypes: [.zip],
            allowsMultipleSelection: false
        ) { result in
            guard case .success(let urls) = result, let url = urls.first else {
                if case .failure(let error) = result {
                    errorMessage = error.localizedDescription
                }
                return
            }
            runAction { try await onImportThemePackage(url) }
        }
        .environment(\.editMode, $editMode)
        .safeAreaInset(edge: .bottom) {
            if editMode.isEditing {
                ResourceSelectionBar(selection: $selection, selectable: selectable, deleteMessage: deletionMessage,
                                     export: { exportPackage($0) }, delete: deleteCards)
                    .disabled(busy)
            }
        }
        .onChange(of: orderScope) {
            orderDrafts.removeAll()
            selection.removeAll()
            pendingDelete = nil
            sharedFile = nil
            editMode = .inactive
        }
        .onAppear {
            if let action = themeAction {
                themeAction = nil
                open("themes", action.item.id, action.item.name, action.operation)
            }
        }
        .task(id: orderScope) {
            guard canManageAccountThemes else { return }
            for (kind, _) in orderGroups {
                ReadingOrderSync.shared.retry(ReadingOrderSync.key(orderScope, kind)) {
                    try await onReorderThemes(kind, $0)
                }
            }
        }
        .sheet(item: $definition) { draft in
            ReaderDefinitionEditor(draft: draft, snapshot: snapshot, library: ReaderComponentLibrary(
                device: deviceThemesRaw, account: accountThemesRaw, instance: instanceRaw, connected: canManageAccountThemes, fonts: fonts,
                imageData: imageData, savePalette: onSavePalette, saveCss: onSaveCssCard, themeCopy: themeCopy
            ), onSave: saveDefinition)
        }
        .sheet(item: $editingPalette) { draft in
            ReaderPaletteEditorSheet(
                initial: draft,
                imageData: imageData,
                onSave: onSavePalette
            )
        }
        .sheet(item: $editingCss) { draft in
            ReaderCssEditorSheet(
                initial: draft,
                fonts: fonts,
                imageData: imageData,
                onSave: onSaveCssCard
            )
        }
        .sheet(item: $sharedFile) { item in
            ReaderShareFileSheet(urls: [item.url])
        }
        .confirmationDialog(
            bookDockText("确认删除？"),
            isPresented: Binding(
                get: { pendingDelete != nil },
                set: { if !$0 { pendingDelete = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let target = pendingDelete {
                Button(bookDockText("删除"), role: .destructive) {
                    pendingDelete = nil
                    deleteCards([ReaderResourceKey(kind: target.kind, id: target.id, scope: target.scope)])
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                pendingDelete = nil
            }
        } message: {
            if let target = pendingDelete {
                Text(target.name)
                Text(deletionMessage([ReaderResourceKey(kind: target.kind, id: target.id, scope: target.scope)]))
            }
        }
        .alert(bookDockText("书坞"), isPresented: Binding(
            get: { errorMessage != nil },
            set: { if !$0 { errorMessage = nil } }
        )) {
            Button(bookDockText("好"), role: .cancel) {
                errorMessage = nil
            }
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private func editableScope(kind: String, id: String) -> ReaderThemeResourceScope? {
        resources.editableScope(kind, id)
    }

    private func deletionMessage(_ keys: Set<ReaderResourceKey>) -> String {
        var messages: [String] = []
        var affected = 0
        var removed = 0
        for (scope, items) in Dictionary(grouping: keys, by: \.scope) {
            if scope == .instance {
                messages.append(String(format: bookDockText("将从实例移除 %lld 项共享资源，影响所有用户及引用这些资源的主题。"), items.count))
                continue
            }
            let raw = scope == .device ? deviceThemesRaw : scope == .instance ? instanceRaw : accountThemesRaw
            guard var library = try? ReadingResources.themeLibraryObject(raw) else { continue }
            let impact = ReaderThemeLibraryHelper.removeCards(Set(items), from: &library)
            affected += impact.affected
            removed += impact.removed
        }
        if affected > 0 {
            messages.append(String(format: bookDockText("影响 %lld 个主题，其中 %lld 个将因没有剩余组件而删除。"), affected, removed))
        }
        return messages.joined(separator: "\n")
    }

    private func deleteCards(_ keys: Set<ReaderResourceKey>) {
        runAction {
            try await onDeleteThemeCards(keys)
            selection.subtract(keys)
        }
    }

    private func record(_ kind: String, _ id: String, _ scope: ReaderThemeResourceScope) -> [String: Any]? {
        let raw = scope == .device ? deviceThemesRaw : scope == .instance ? instanceRaw : accountThemesRaw
        let library = try? ReadingResources.themeLibraryObject(raw)
        return (library?[kind] as? [[String: Any]])?.first { $0["id"] as? String == id }
    }

    private func ruleStyle(_ id: String) -> ReaderRuleStyle? {
        guard let scope = editableScope(kind: "highlights", id: id),
              let item = record("highlights", id, scope),
              let data = try? JSONSerialization.data(withJSONObject: item) else { return nil }
        return try? JSONDecoder().decode(ReaderHighlightRule.self, from: data).style
    }

    private func open(_ kind: String, _ id: String? = nil, _ name: String = "", _ operation: ReaderThemeAction.Operation = .edit) {
        let source = id.flatMap { editableScope(kind: kind, id: $0) }
        if operation == .reset, let id {
            runAction { try await onResetBuiltin(kind, id, defaultScope) }
            return
        }
        if operation == .export {
            if let id { exportPackage([ReaderResourceKey(kind: kind, id: id, scope: source ?? defaultScope)]) }
            return
        }
        if operation == .delete {
            if let id, let source { pendingDelete = PendingCardDelete(kind: kind, id: id, name: name, scope: source) }
            return
        }
        if operation == .copy {
            if let id, let themeCopy { runAction { try await themeCopy.copy(kind, id, source) } }
            return
        }
        let origin = source ?? defaultScope
        let raw = origin == .device ? deviceThemesRaw : origin == .instance ? instanceRaw : accountThemesRaw
        switch kind {
        case "palettes":
            var draft = ReaderPaletteDraft(id: nil, name: name, backgroundHex: "#F4ECE4", foregroundHex: "#2C2622", accentHex: "#8A7A5F", scope: origin)
            if let id {
                if let original = ReaderThemeLibraryHelper.findPalette(id: id, in: raw) ?? ReaderThemeLibraryHelper.findPalette(id: id, in: try? DeviceCatalogStore().initialThemeLibrary()) {
                    draft = original
                } else { return }
            }
            draft.name = name
            draft.scope = origin
            editingPalette = draft
        case "css":
            var draft = ReaderCssCardDraft(id: nil, name: name, contentCss: "", scope: origin)
            if let id {
                guard let original = ReaderThemeLibraryHelper.findCssCard(id: id, in: raw) else { return }
                draft = original
            }
            draft.name = name
            draft.scope = origin
            editingCss = draft
        default:
            var draft = ReaderDefinition(kind: kind, originalID: id, scope: origin)
            do {
                if let id, let item = record(kind, id, origin) {
                    if kind == "themes", let cards = item["cards"] {
                        draft.cards = try JSONDecoder().decode(ReaderCombination.self, from: JSONSerialization.data(withJSONObject: cards))
                    } else {
                        draft.rule = try JSONDecoder().decode(ReaderHighlightRule.self, from: JSONSerialization.data(withJSONObject: item))
                    }
                } else if let id, ReaderThemeLibraryHelper.builtInPaletteIDs.contains(id) {
                    draft.cards.paletteId = id
                } else if kind == "themes" {
                    let cards = ReaderCombination(paletteId: snapshot.effectivePaletteId, cssId: snapshot.effectiveCssId,
                                                  highlightIds: snapshot.effectiveHighlightIds)
                    draft.cards = cards
                }
                draft.rule.name = name
                definition = draft
            } catch { errorMessage = error.localizedDescription }
        }
    }

    private func exportPackage(_ keys: Set<ReaderResourceKey>? = nil) {
        runAction {
            let exported = try await onExportThemePackage(keys)
            sharedFile = SharedExportFile(url: exported.url)
        }
    }

    private func runAction(_ operation: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task { @MainActor in
            defer { busy = false }
            do {
                try await operation()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

private struct ReaderPresetManagerView: View {
    let presets: [ReaderPresetItem]
    let activePresetID: String?
    let onSelectPreset: (ReaderPresetItem) -> Void
    let onDeletePreset: (ReaderPresetItem) -> Void

    private var customPresets: [ReaderPresetItem] {
        presets.filter { !$0.isBuiltIn }
    }

    var body: some View {
        List {
            if customPresets.isEmpty {
                ContentUnavailableView(
                    bookDockText("暂无预设"),
                    systemImage: "slider.horizontal.3"
                )
            } else {
                ForEach(customPresets) { preset in
                    Button {
                        onSelectPreset(preset)
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(preset.name)
                                    .foregroundStyle(.primary)
                                Text("\(preset.fontSize)pt · \(bookDockText("行间距")) \(String(format: "%.1f", preset.lineHeight))")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if activePresetID == preset.id {
                                Image(systemName: "checkmark")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(Color.accentColor)
                                    .accessibilityHidden(true)
                            }
                        }
                    }
                    .accessibilityAddTraits(activePresetID == preset.id ? .isSelected : [])
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        Button(bookDockText("删除"), role: .destructive) {
                            onDeletePreset(preset)
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("管理预设"))
        .navigationBarTitleDisplayMode(.inline)
    }
}

private func formatStep(_ value: Double) -> String {
    let rounded = (value * 100).rounded() / 100
    if rounded.truncatingRemainder(dividingBy: 1) == 0 {
        return String(format: "%.0f", rounded)
    }
    if (rounded * 10).truncatingRemainder(dividingBy: 1) == 0 {
        return String(format: "%.1f", rounded)
    }
    return String(format: "%.2f", rounded)
}

#if DEBUG
private struct ReaderAppearancePreviewHost: View {
    private let presets = [
        ReaderPresetItem(id: "p1", name: "夜间长文", fontSize: 19, lineHeight: 1.7, scrolling: true, palette: .night, isBuiltIn: false),
        ReaderPresetItem(id: "p2", name: "大字分页", fontSize: 24, lineHeight: 1.8, scrolling: false, palette: .paper, isBuiltIn: false),
    ]

    @Environment(\.colorScheme) private var colorScheme
    @State private var themeMode: ReaderThemeMode = .system
    @State private var lightThemeId = "paper"
    @State private var darkThemeId = "night"
    @State private var lightPaletteId: String? = nil
    @State private var darkPaletteId: String? = nil
    @State private var cssMode: ReaderCssMode = .follow
    @State private var cssId: String? = nil
    @State private var highlightIds: [String] = ["hl-quote"]
    @State private var fontSize = 18
    @State private var lineHeight = 1.6
    @State private var horizontalPadding = 16.0
    @State private var scrolling = false
    @State private var pageAnimation = true
    @State private var showHeader = true
    @State private var showFooter = true
    @State private var bookOverrideGroups: Set<ReaderSettingGroup> = []
    @State private var activePresetID: String?

    init(showBookOverride: Bool = false, showCustomTheme: Bool = false) {
        if showBookOverride {
            _activePresetID = State(initialValue: "p1")
            _bookOverrideGroups = State(initialValue: [.layout])
            _fontSize = State(initialValue: 19)
            _lineHeight = State(initialValue: 2.1)
            _scrolling = State(initialValue: true)
        }
        if showCustomTheme {
            _themeMode = State(initialValue: .light)
            _lightPaletteId = State(initialValue: "sepia")
        }
    }

    private var isDarkSlot: Bool {
        themeMode == .dark || (themeMode == .system && colorScheme == .dark)
    }

    private var activeThemeId: String {
        isDarkSlot ? darkThemeId : lightThemeId
    }

    private var activePaletteId: String {
        (isDarkSlot ? darkPaletteId : lightPaletteId) ?? activeThemeId
    }

    private var activePalette: ReaderThemeOption {
        ReaderThemeOption.builtInDefaults.first { $0.id == activePaletteId }
            ?? ReaderThemeOption.builtInDefaults[0]
    }

    var body: some View {
        ZStack(alignment: .topLeading) {
            activePalette.background
                .ignoresSafeArea()
            VStack(alignment: .leading, spacing: 14) {
                Text("第一章 科学边界")
                    .font(.title3.bold())
                Text("汪淼觉得，科学边界的聚会比他预想的还要安静。窗外的暮色顺着百叶窗缝隙落进房间，茶杯里的热气缓缓升起。")
                    .font(.system(size: CGFloat(fontSize)))
                    .lineSpacing(CGFloat((lineHeight - 1) * Double(fontSize) * 0.5))
            }
            .foregroundStyle(activePalette.foreground)
            .padding(.horizontal, CGFloat(horizontalPadding))
            .padding(.top, 64)
        }
        .sheet(isPresented: .constant(true)) {
            ReaderAppearanceSheet(
                snapshot: ReaderAppearanceSnapshot(
                    values: [
                        "fontSize": Double(fontSize),
                        "lineHeight": lineHeight,
                        "horizontalPadding": horizontalPadding,
                        "scrolling": scrolling,
                        "pageAnimation": pageAnimation,
                        "showHeader": showHeader,
                        "showFooter": showFooter,
                        "mode": themeMode.rawValue,
                        "slot": isDarkSlot ? "dark" : "light",
                        "selectedThemeId": activePaletteId == activeThemeId ? activeThemeId : NSNull(),
                        "lightThemeId": lightThemeId,
                        "darkThemeId": darkThemeId,
                        "effectivePaletteId": activePaletteId,
                        "cssMode": cssMode.rawValue,
                        "effectiveCssId": cssMode == .card ? (cssId as Any) : NSNull(),
                        "effectiveHighlightIds": highlightIds,
                        "cssCards": [["id": "css-classic", "name": "古籍排版"]],
                        "highlightCards": [
                            ["id": "hl-quote", "name": "书名号高亮"],
                            ["id": "hl-dialog", "name": "对白高亮"],
                        ],
                    ],
                    fallbackAppearance: ReaderAppearance(),
                    fallbackShowHeaderFooter: true,
                    availableFonts: [],
                    availableFontNames: [:],
                    isTXT: false
                ),
                bookOverrideGroups: bookOverrideGroups,
                presets: presets,
                activePresetID: activePresetID,
                onUpdateFields: { fields, _ in
                    if let size = fields["fontSize"] as? Int { fontSize = size }
                    if let lh = fields["lineHeight"] as? Double { lineHeight = lh }
                    if let hp = fields["horizontalPadding"] as? Double { horizontalPadding = hp }
                    if let mode = fields["readingMode"] as? String { scrolling = mode == "scroll" }
                    if let anim = fields["pageAnimation"] as? Bool { pageAnimation = anim }
                    if let enabled = fields["showHeader"] as? Bool { showHeader = enabled }
                    if let enabled = fields["showFooter"] as? Bool { showFooter = enabled }
                },
                onSelectTheme: { id in
                    if isDarkSlot {
                        darkThemeId = id
                        darkPaletteId = nil
                    } else {
                        lightThemeId = id
                        lightPaletteId = nil
                    }
                },
                onSelectPalette: { id in
                    if isDarkSlot { darkPaletteId = id } else { lightPaletteId = id }
                },
                onSetCss: { mode, id in
                    cssMode = mode
                    cssId = id
                },
                onToggleHighlight: { id in
                    if let index = highlightIds.firstIndex(of: id) {
                        highlightIds.remove(at: index)
                    } else {
                        highlightIds.append(id)
                    }
                },
                onSetThemeMode: { themeMode = $0 },
                onSelectPreset: { id in
                    activePresetID = id
                    let preset = presets.first { $0.id == id }
                    fontSize = preset?.fontSize ?? 18
                    scrolling = preset?.scrolling ?? false
                    if !bookOverrideGroups.contains(.layout) { lineHeight = preset?.lineHeight ?? 1.6 }
                },
                onToggleBookOverrideGroup: { group, enabled in
                    if enabled { bookOverrideGroups.insert(group) } else { bookOverrideGroups.remove(group) }
                },
                onResetAllBookOverrides: { bookOverrideGroups.removeAll() },
                replacements: ReaderBookReplacementsContext(
                    bookID: "preview",
                    rules: [],
                    chapters: [],
                    matchCounts: [:],
                    canEditBookRules: true,
                    canPublishToInstance: false,
                    onToggleOverride: { _, _ in },
                    onToggleBookRule: { _, _ in },
                    onSaveRule: { _ in },
                    onDeleteRule: { _ in },
                    onJumpToPoint: { _, _, _ in },
                    onAppearLoadCounts: {}
                )
            )
        }
    }
}

struct ReaderThemePreviewHost: View {
    private let previewLibrary = ##"{"version":3,"palettes":[],"css":[{"id":"indent","name":"小说排版","contentCss":"p { text-indent: 2em; }","assets":[]}],"themes":[],"highlights":[{"id":"quote","name":"对话高亮","pattern":"“.*?”","isRegex":true,"enabled":true,"style":{"backgroundColor":"#f2cd88","textColor":"#443322"}}]}"##
    @State private var revision = 0
    @State private var selected: String?
    @State private var palette = "cream"
    @State private var css: String? = "indent"
    @State private var enabled = true
    @State private var independent = false

    var body: some View {
        NavigationStack {
            ReaderThemeSettingsView(
                snapshot: ReaderAppearanceSnapshot(
                    values: [
                        "selectedThemeId": selected as Any,
                        "effectivePaletteId": palette, "effectiveCssId": css as Any,
                        "effectiveHighlightIds": enabled ? ["quote"] : [],
                        "cssCards": [
                            ["id": "indent", "name": "小说排版"],
                            ["id": "shared-css", "name": "共享排版"],
                        ],
                        "highlightCards": [["id": "quote", "name": "对话高亮"]],
                    ],
                    fallbackAppearance: ReaderAppearance(), fallbackShowHeaderFooter: true,
                    availableFonts: [], availableFontNames: [:], isTXT: false
                ),
                fonts: [], isBookOverride: independent, canManageAccountThemes: false,
                deviceThemesRaw: previewLibrary,
                accountThemesRaw: nil,
                resources: ReaderThemeSelectionIndex(device: previewLibrary, account: nil, ownedInstance: nil),
                onSelectPalette: { palette = $0; selected = nil },
                onSetCss: { mode, id in css = mode == .card ? id : nil },
                onToggleHighlight: { _ in enabled.toggle() },
                onToggleBookOverride: { independent = $0 },
                onImportThemePackage: { _ in }, onExportThemePackage: { _ in throw PublicationError.invalid },
                orderScope: "preview", orderRevision: $revision, themeAction: .constant(nil),
                onSelectTheme: { selected = $0; palette = $0 },
                saveDefinition: { _ in }, imageData: { _ in throw PublicationError.invalid },
                onSavePalette: { _ in }, onSaveCssCard: { _ in }, onDeleteThemeCards: { _ in }
            )
        }
    }
}

#Preview("主题 · 组件选择与批量编辑") { ReaderThemePreviewHost() }

#Preview("排版与主题") {
    ReaderAppearancePreviewHost()
}

#Preview("排版与主题 · 自定义切换") {
    ReaderAppearancePreviewHost(showCustomTheme: true)
}

#Preview("排版 · 命名预设与单书覆盖") {
    ReaderAppearancePreviewHost(showBookOverride: true)
}

#Preview("排版 · iPhone 左右边距上限") {
    @Previewable @State var values: [String: Any] = ["horizontalPadding": 64.0]
    NavigationStack {
        ReaderLayoutSettingsView(
            snapshot: ReaderAppearanceSnapshot(
                values: values,
                fallbackAppearance: ReaderAppearance(),
                fallbackShowHeaderFooter: true,
                availableFonts: [], availableFontNames: [:], isTXT: false
            ),
            isBookOverride: false,
            horizontalPaddingLimit: 44,
            onUpdateFields: { values.merge($0) { _, updated in updated } },
            onToggleBookOverride: { _ in }
        )
    }
}

#Preview("字体 · 离线拖动和保存") {
    @Previewable @State var values: [String: Any] = [
        "fontFamily": "sans-serif",
        "unavailableFontIds": ["instance-preview"],
    ]
    @Previewable @State var fontOrder: [String] = []

    NavigationStack {
        NavigationLink(bookDockText("字体")) {
            ReaderFontSettingsView(
                snapshot: ReaderAppearanceSnapshot(
                    values: values,
                    fallbackAppearance: ReaderAppearance(),
                    fallbackShowHeaderFooter: true,
                    availableFonts: ["device-preview", "personal-preview", "instance-preview"] + BuiltinReadingFont.catalog.map(\.id),
                    availableFontNames: [
                        "device-preview": "本机样例字体",
                        "personal-preview": "账号样例字体",
                        "instance-preview": "实例样例字体",
                    ],
                    fontOrder: fontOrder,
                    instanceFontIDs: ["instance-preview"], deletableAccountFontIDs: ["personal-preview"], isTXT: false
                ),
                isBookOverride: true, canManageServerResources: false,
                onUpdateFields: { values.merge($0) { _, updated in updated } }, onToggleBookOverride: { _ in },
                onImportDeviceFont: { _ in }, onUploadDeviceFont: { _ in },
                onRetryFont: { values["unavailableFontIds"] = [String]() }, onDeleteFont: { _ in },
                onReorderFonts: { _ in },
                onSaveDeviceFontOrder: { fontOrder = $0 },
                onExportFont: { _ in throw ReaderServiceError.unavailable }, orderScope: "preview", revision: .constant(0)
            )
        }
    }
}
#endif
