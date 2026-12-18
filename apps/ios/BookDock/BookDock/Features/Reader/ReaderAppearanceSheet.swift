import SwiftUI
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
        case .system: return bookDockText("跟随系统")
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
// and `pageAnimation` (翻页动画) controls into a single 3-option mobile picker.
enum ReaderPageTurnStyle: String, CaseIterable, Identifiable {
    case slide, fast, scroll

    var id: String { rawValue }

    var label: String {
        switch self {
        case .slide: return bookDockText("滑动")
        case .fast: return bookDockText("快速")
        case .scroll: return bookDockText("滚动")
        }
    }

    var systemImage: String {
        switch self {
        case .slide: return "rectangle.portrait.on.rectangle.portrait"
        case .fast: return "bolt.square"
        case .scroll: return "list.bullet.rectangle.portrait"
        }
    }
}

private enum ReaderAppearanceRoute: Hashable {
    case font, layout, display, theme, presets, replacements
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
    var isInstance = false
    var canDelete = false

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
    let effectivePaletteId: String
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
        horizontalPadding = Self.double(values["horizontalPadding"]) ?? 8
        verticalPadding = Self.double(values["verticalPadding"]) ?? 0
        pageWidth = Self.double(values["pageWidth"]) ?? 0
        chapterTitleAlign = (values["chapterTitleAlign"] as? String).flatMap(ReaderChapterTitleAlign.init(rawValue:)) ?? .start
        chapterTitleSize = Self.double(values["chapterTitleSize"]) ?? 1.4
        chapterTitleTopSpacing = Self.double(values["chapterTitleTopSpacing"]) ?? 1.5
        chapterTitleBottomSpacing = Self.double(values["chapterTitleBottomSpacing"]) ?? 1.0
        overrideBookLayout = values["overrideBookLayout"] as? Bool ?? false

        scrolling = values["scrolling"] as? Bool ?? fallbackAppearance.scrolling
        pageAnimation = values["pageAnimation"] as? Bool ?? true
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
        effectivePaletteId = values["effectivePaletteId"] as? String ?? (values["slot"] as? String == "dark" ? "night" : "paper")
        effectiveCssId = values["effectiveCssId"] as? String
        cssMode = (values["cssMode"] as? String).flatMap(ReaderCssMode.init(rawValue:)) ?? .follow
        effectiveHighlightIds = values["effectiveHighlightIds"] as? [String] ?? []
        themeMode = (values["mode"] as? String).flatMap(ReaderThemeMode.init(rawValue:)) ?? .system
        themeSlot = values["slot"] as? String ?? "light"

        let parsedThemes = Self.parseThemeOptions(values["themes"])
        themes = parsedThemes.isEmpty ? ReaderThemeOption.builtInDefaults : parsedThemes

        let parsedPalettes = Self.parseThemeOptions(values["palettes"])
        palettes = parsedPalettes.isEmpty ? ReaderThemeOption.builtInDefaults : parsedPalettes

        cssCards = Self.parseCardItems(values["cssCards"])
        highlightCards = Self.parseCardItems(values["highlightCards"])

        var fonts = ReaderFontOption.systemFonts
        let existingIDs = Set(fonts.map(\.id))
        for id in availableFonts where !existingIDs.contains(id) && fontAliases[id] == nil {
            let name = availableFontNames[id] ?? BuiltinReadingFont.catalog.first { $0.id == id }?.name ?? id
            fonts.append(ReaderFontOption(id: id, name: name, isServer: !BuiltinReadingFont.catalog.contains { $0.id == id },
                                         isInstance: instanceFontIDs.contains(id), canDelete: deletableAccountFontIDs.contains(id)))
        }
        let byID = Dictionary(fonts.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        fontOptions = ReaderTheme.orderedFontIDs(fonts.map(\.id), using: fontOrder).compactMap { byID[$0] }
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
            return ReaderThemeOption(id: id, name: name, background: bg, foreground: fg, accent: accent)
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

struct ReaderAppearanceSheet: View {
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
    var deviceThemesRaw: String? = nil
    var accountThemesRaw: String? = nil
    var onImportDeviceFont: (URL) async throws -> Void = { _ in }
    var onUploadDeviceFont: (String) async throws -> Void = { _ in }
    var onRetryFont: () -> Void = {}
    var onDeleteFont: (String, Bool) async throws -> Void = { _, _ in }
    var onReorderFonts: ([String]) async throws -> Void = { _ in }
    var onExportFont: (String, Bool) async throws -> CatalogFile = { _, _ in throw ReaderServiceError.unavailable }
    var onImportThemePackage: (URL) async throws -> Void = { _ in }
    var onExportThemePackage: () async throws -> CatalogFile = { throw ReaderServiceError.unavailable }
    var onSavePalette: (ReaderPaletteDraft) async throws -> Void = { _ in }
    var onSaveCssCard: (ReaderCssCardDraft) async throws -> Void = { _ in }
    var onDeleteThemeCard: (String, String, ReaderThemeResourceScope) async throws -> Void = { _, _, _ in }
    var replacements: ReaderBookReplacementsContext? = nil

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var path: [ReaderAppearanceRoute] = []
    @State private var showingNewPresetAlert = false
    @State private var newPresetName = ""
    @State private var brightness: Double = Self.currentScreenBrightness()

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

    private func applyPageTurnStyle(_ style: ReaderPageTurnStyle) {
        switch style {
        case .slide:
            onUpdateFields(["readingMode": "page", "pageAnimation": true], .display)
        case .fast:
            onUpdateFields(["readingMode": "page", "pageAnimation": false], .display)
        case .scroll:
            onUpdateFields(["readingMode": "scroll"], .display)
        }
    }

    private var maxFontSize: Int {
        horizontalSizeClass == .regular ? 48 : 40
    }

    private var activePreset: ReaderPresetItem? {
        guard let activePresetID else { return nil }
        return presets.first { $0.id == activePresetID }
    }

    private var fontSummary: String {
        if snapshot.isBoldText {
            return "\(snapshot.primaryFontLabel) · \(bookDockText("加粗"))"
        }
        return snapshot.primaryFontLabel
    }

    private var layoutSummary: String {
        let line = String(format: "%.1f", snapshot.lineHeight)
        let indent = snapshot.indent == 0
            ? bookDockText("无缩进")
            : "\(formatStep(snapshot.indent))em"
        return "\(bookDockText("行间距")) \(line) · \(indent)"
    }

    private var appearanceMixSummary: String {
        var parts: [String] = []
        if let palette = snapshot.palettes.first(where: { $0.id == snapshot.effectivePaletteId }) {
            parts.append(palette.name)
        }
        if let cssId = snapshot.effectiveCssId,
           let css = snapshot.cssCards.first(where: { $0.id == cssId }) {
            parts.append(css.name)
        }
        if !snapshot.effectiveHighlightIds.isEmpty {
            parts.append(String(format: bookDockText("%lld 条规则"), snapshot.effectiveHighlightIds.count))
        }
        return parts.joined(separator: " · ")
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

    private var activeDetents: Set<PresentationDetent> {
        path.isEmpty
            ? [.fraction(0.50), .fraction(0.82)]
            : [.fraction(0.50), .fraction(0.82), .large]
    }

    var body: some View {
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
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 20)
            }
            .background(Color(.systemGroupedBackground))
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
            .navigationDestination(for: ReaderAppearanceRoute.self) { route in
                switch route {
                case .font:
                    ReaderFontSettingsView(
                        snapshot: snapshot,
                        isBookOverride: bookOverrideGroups.contains(.font),
                        canManageServerResources: canManageServerResources,
                        onUpdateFields: { onUpdateFields($0, .font) },
                        onToggleBookOverride: { onToggleBookOverrideGroup(.font, $0) },
                        onImportDeviceFont: onImportDeviceFont,
                        onUploadDeviceFont: onUploadDeviceFont,
                        onRetryFont: onRetryFont,
                        onDeleteFont: onDeleteFont,
                        onReorderFonts: onReorderFonts,
                        onExportFont: onExportFont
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
                        isBookOverride: bookOverrideGroups.contains(.theme),
                        canManageAccountThemes: canManageServerResources,
                        deviceThemesRaw: deviceThemesRaw,
                        accountThemesRaw: accountThemesRaw,
                        onSelectPalette: onSelectPalette,
                        onSetCss: onSetCss,
                        onToggleHighlight: onToggleHighlight,
                        onToggleBookOverride: { onToggleBookOverrideGroup(.theme, $0) },
                        onImportThemePackage: onImportThemePackage,
                        onExportThemePackage: onExportThemePackage,
                        onSavePalette: onSavePalette,
                        onSaveCssCard: onSaveCssCard,
                        onDeleteThemeCard: onDeleteThemeCard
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
                }
            }
        }
        .tint(.primary)
        .presentationDetents(activeDetents)
        .presentationDragIndicator(.visible)
        .presentationBackgroundInteraction(.enabled(upThrough: .fraction(0.50)))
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
                    applyPageTurnStyle(style)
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

    private var themeGallery: some View {
        Group {
            if snapshot.themes.count <= 4 {
                HStack(spacing: 10) {
                    ForEach(snapshot.themes) { item in
                        themeCard(item, flexible: true)
                    }
                }
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(snapshot.themes) { item in
                            themeCard(item, flexible: false)
                        }
                    }
                }
                .scrollClipDisabled()
            }
        }
    }

    private func themeCard(_ item: ReaderThemeOption, flexible: Bool) -> some View {
        let selected = snapshot.selectedThemeId == item.id
        return Button {
            onSelectTheme(item.id)
        } label: {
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

                Text(item.name)
                    .font(.caption2.weight(selected ? .semibold : .medium))
                    .foregroundStyle(item.foreground.opacity(selected ? 0.95 : 0.72))
                    .lineLimit(1)
                    .padding(.top, 2)
            }
            .frame(maxWidth: flexible ? .infinity : 82)
            .frame(width: flexible ? nil : 82, height: 78)
            .background(item.background, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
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
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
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

    private func saveCurrentAsPreset() {
        let trimmed = newPresetName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        onSavePreset(trimmed)
        newPresetName = ""
    }
}

private struct ReaderFontSettingsView: View {
    private struct SharedExportFile: Identifiable {
        let id = UUID()
        let url: URL
    }

    let snapshot: ReaderAppearanceSnapshot
    let isBookOverride: Bool
    let canManageServerResources: Bool
    let onUpdateFields: ([String: Any]) -> Void
    let onToggleBookOverride: (Bool) -> Void
    let onImportDeviceFont: (URL) async throws -> Void
    let onUploadDeviceFont: (String) async throws -> Void
    let onRetryFont: () -> Void
    let onDeleteFont: (String, Bool) async throws -> Void
    let onReorderFonts: ([String]) async throws -> Void
    let onExportFont: (String, Bool) async throws -> CatalogFile

    @State private var downloadTasks: [String: Task<Void, Never>] = [:]
    @State private var downloadProgress: [String: Double] = [:]
    @State private var importing = false
    @State private var editMode: EditMode = .inactive
    @State private var busy = false
    @State private var pendingDelete: (font: ReaderFontOption, isDevice: Bool)?
    @State private var sharedFile: SharedExportFile?
    @State private var errorMessage: String?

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
        List {
            if editMode == .active {
                Section {
                    ForEach(snapshot.fontOptions) { option in
                        let canRemove = (option.builtin?.isDownloaded == true) || option.isDevice || option.canDelete
                        primaryFontRow(option)
                            .moveDisabled(busy)
                            .deleteDisabled(!canRemove || busy)
                    }
                    .onMove { source, destination in
                        var ids = snapshot.fontOptions.map(\.id)
                        ids.move(fromOffsets: source, toOffset: destination)
                        runAction { try await onReorderFonts(ids) }
                    }
                    .onDelete { offsets in
                        guard let index = offsets.first, snapshot.fontOptions.indices.contains(index) else { return }
                        let option = snapshot.fontOptions[index]
                        if let builtin = option.builtin, builtin.isDownloaded {
                            runAction {
                                try builtin.removeDownload()
                                if snapshot.fontFamily == option.id { onUpdateFields(["fontFamily": "sans-serif"]) }
                            }
                        } else if option.isDevice || option.canDelete {
                            pendingDelete = (option, option.isDevice)
                        }
                    }
                }
            } else {
                Section {
                } header: {
                    LazyVGrid(columns: Self.gridColumns, spacing: 10) {
                        ForEach(snapshot.fontOptions) { option in
                            fontGridCard(option)
                        }
                    }
                    .textCase(nil)
                    .listRowInsets(EdgeInsets(top: 6, leading: 0, bottom: 6, trailing: 0))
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
                if snapshot.fontOptions.count > 1 {
                    EditButton()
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
        .fileImporter(isPresented: $importing, allowedContentTypes: Self.fontContentTypes, allowsMultipleSelection: false) { result in
            guard case .success(let urls) = result, let url = urls.first else {
                if case .failure(let error) = result { errorMessage = error.localizedDescription }
                return
            }
            runAction { try await onImportDeviceFont(url) }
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
                    runAction { try await onDeleteFont(target.font.id, target.isDevice) }
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                pendingDelete = nil
            }
        } message: {
            if let target = pendingDelete {
                Text(target.font.name)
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

    private func exportFont(_ id: String, isDevice: Bool) {
        runAction {
            let exported = try await onExportFont(id, isDevice)
            sharedFile = SharedExportFile(url: exported.url)
        }
    }

    private func fontGridCard(_ option: ReaderFontOption) -> some View {
        let selected = snapshot.fontFamily == option.id
        let usingFallback = selected && snapshot.unavailableFontIDs.contains(option.id)
        let isDownloading = downloadTasks[option.id] != nil
        let progress = downloadProgress[option.id] ?? 0
        let customFontName = FontPreviewRegistry.customFontName(for: option)

        return Button {
            selectFont(option)
        } label: {
            HStack(spacing: 6) {
                Text(option.name)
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
        .contextMenu {
            if usingFallback {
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
            if option.isDevice && canManageServerResources {
                Button {
                    runAction { try await onUploadDeviceFont(option.id) }
                } label: {
                    Label(bookDockText("上传到服务器"), systemImage: "icloud.and.arrow.up")
                }
            }
            if option.isServer {
                Button {
                    exportFont(option.id, isDevice: option.isDevice)
                } label: {
                    Label(bookDockText("导出"), systemImage: "square.and.arrow.up")
                }
            }
            if option.isDevice || option.canDelete {
                Button(role: .destructive) {
                    pendingDelete = (option, option.isDevice)
                } label: {
                    Label(bookDockText("删除"), systemImage: "trash")
                }
            }
        }
    }

    private func primaryFontRow(_ option: ReaderFontOption) -> some View {
        let customFontName = FontPreviewRegistry.customFontName(for: option)
        return Text(option.name)
            .font(customFontName.map { .custom($0, size: 16) } ?? .body)
            .foregroundStyle(.primary)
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
    let snapshot: ReaderAppearanceSnapshot
    let isBookOverride: Bool
    let onUpdateFields: ([String: Any]) -> Void
    let onToggleBookOverride: (Bool) -> Void

    var body: some View {
        List {
            Section {
                Picker(bookDockText("阅读模式"), selection: Binding(
                    get: { snapshot.pageTurnStyle },
                    set: { style in
                        switch style {
                        case .slide:
                            onUpdateFields(["readingMode": "page", "pageAnimation": true])
                        case .fast:
                            onUpdateFields(["readingMode": "page", "pageAnimation": false])
                        case .scroll:
                            onUpdateFields(["readingMode": "scroll"])
                        }
                    }
                )) {
                    ForEach(ReaderPageTurnStyle.allCases) { style in
                        Text(style.label).tag(style)
                    }
                }
                .pickerStyle(.segmented)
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

private struct ReaderThemeSettingsView: View {
    private struct SharedExportFile: Identifiable {
        let id = UUID()
        let url: URL
    }

    private struct PendingCardDelete {
        let kind: String
        let id: String
        let name: String
        let scope: ReaderThemeResourceScope
    }

    let snapshot: ReaderAppearanceSnapshot
    let isBookOverride: Bool
    let canManageAccountThemes: Bool
    let deviceThemesRaw: String?
    let accountThemesRaw: String?
    let onSelectPalette: (String) -> Void
    let onSetCss: (ReaderCssMode, String?) -> Void
    let onToggleHighlight: (String) -> Void
    let onToggleBookOverride: (Bool) -> Void
    let onImportThemePackage: (URL) async throws -> Void
    let onExportThemePackage: () async throws -> CatalogFile
    let onSavePalette: (ReaderPaletteDraft) async throws -> Void
    let onSaveCssCard: (ReaderCssCardDraft) async throws -> Void
    let onDeleteThemeCard: (String, String, ReaderThemeResourceScope) async throws -> Void

    @State private var busy = false
    @State private var importingPackage = false
    @State private var sharedFile: SharedExportFile?
    @State private var editingPalette: ReaderPaletteDraft?
    @State private var editingCss: ReaderCssCardDraft?
    @State private var pendingDelete: PendingCardDelete?
    @State private var errorMessage: String?

    var body: some View {
        List {
            Section(bookDockText("配色")) {
                ForEach(snapshot.palettes) { palette in
                    let selected = snapshot.effectivePaletteId == palette.id
                    let scope = editableScope(kind: "palettes", id: palette.id)
                    Button {
                        onSelectPalette(palette.id)
                    } label: {
                        HStack(spacing: 12) {
                            Circle()
                                .fill(palette.background)
                                .frame(width: 24, height: 24)
                                .overlay(
                                    Text("A")
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(palette.foreground)
                                )
                                .overlay(
                                    Circle()
                                        .strokeBorder(Color.primary.opacity(0.15), lineWidth: 0.8)
                                )
                                .accessibilityHidden(true)
                            Text(palette.name)
                                .foregroundStyle(.primary)
                            Spacer()
                            if selected {
                                Image(systemName: "checkmark")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(Color.accentColor)
                                    .accessibilityHidden(true)
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        if let scope {
                            Button(bookDockText("删除"), role: .destructive) {
                                pendingDelete = PendingCardDelete(kind: "palettes", id: palette.id, name: palette.name, scope: scope)
                            }
                            Button(bookDockText("编辑")) {
                                beginEditPalette(id: palette.id, scope: scope)
                            }
                            .tint(.secondary)
                        }
                    }
                }
            }

            Section(bookDockText("自定义 CSS")) {
                if snapshot.cssCards.isEmpty {
                    Text(bookDockText("暂无自定义 CSS"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(snapshot.cssCards) { card in
                        let selected = snapshot.effectiveCssId == card.id
                        let scope = editableScope(kind: "css", id: card.id)
                        Button {
                            onSetCss(selected ? .off : .card, card.id)
                        } label: {
                            HStack {
                                Text(card.name)
                                    .foregroundStyle(.primary)
                                Spacer()
                                if selected {
                                    Image(systemName: "checkmark")
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(Color.accentColor)
                                        .accessibilityHidden(true)
                                }
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(selected ? .isSelected : [])
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            if let scope {
                                Button(bookDockText("删除"), role: .destructive) {
                                    pendingDelete = PendingCardDelete(kind: "css", id: card.id, name: card.name, scope: scope)
                                }
                                Button(bookDockText("编辑")) {
                                    beginEditCss(id: card.id, scope: scope)
                                }
                                .tint(.secondary)
                            }
                        }
                    }
                }
            }

            Section(bookDockText("高亮规则")) {
                if snapshot.highlightCards.isEmpty {
                    Text(bookDockText("暂无规则"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(snapshot.highlightCards) { rule in
                        let scope = editableScope(kind: "highlights", id: rule.id)
                        Toggle(rule.name, isOn: Binding(
                            get: { snapshot.effectiveHighlightIds.contains(rule.id) },
                            set: { _ in onToggleHighlight(rule.id) }
                        ))
                        .tint(nil as Color?)
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            if let scope {
                                Button(bookDockText("删除"), role: .destructive) {
                                    pendingDelete = PendingCardDelete(kind: "highlights", id: rule.id, name: rule.name, scope: scope)
                                }
                            }
                        }
                    }
                }
            }

            Section {
                Toggle(bookDockText("本书独立主题"), isOn: Binding(
                    get: { isBookOverride },
                    set: { onToggleBookOverride($0) }
                ))
                .tint(nil as Color?)
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("主题"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if busy {
                    ProgressView()
                }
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
                    Divider()
                    Button {
                        editingPalette = ReaderPaletteDraft(
                            id: nil,
                            name: "",
                            backgroundHex: "#F4ECE4",
                            foregroundHex: "#2C2622",
                            accentHex: "#8A7A5F",
                            scope: canManageAccountThemes ? .account : .device
                        )
                    } label: {
                        Label(bookDockText("新建配色"), systemImage: "paintpalette")
                    }
                    Button {
                        editingCss = ReaderCssCardDraft(
                            id: nil,
                            name: "",
                            contentCss: "",
                            scope: canManageAccountThemes ? .account : .device
                        )
                    } label: {
                        Label(bookDockText("新建自定义 CSS"), systemImage: "chevron.left.forwardslash.chevron.right")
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
        .sheet(item: $editingPalette) { draft in
            ReaderPaletteEditorSheet(
                initial: draft,
                onSave: onSavePalette
            )
        }
        .sheet(item: $editingCss) { draft in
            ReaderCssEditorSheet(
                initial: draft,
                onSave: onSaveCssCard
            )
        }
        .sheet(item: $sharedFile) { item in
            ReaderShareFileSheet(url: item.url)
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
                    runAction { try await onDeleteThemeCard(target.kind, target.id, target.scope) }
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                pendingDelete = nil
            }
        } message: {
            if let target = pendingDelete {
                Text(target.name)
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
        guard let scope = ReaderThemeLibraryHelper.cardScope(
            kind: kind,
            id: id,
            deviceRaw: deviceThemesRaw,
            accountRaw: accountThemesRaw
        ) else {
            return nil
        }
        if scope == .account && !canManageAccountThemes {
            return nil
        }
        return scope
    }

    private func beginEditPalette(id: String, scope: ReaderThemeResourceScope) {
        let raw = scope == .account ? accountThemesRaw : deviceThemesRaw
        guard var draft = ReaderThemeLibraryHelper.findPalette(id: id, in: raw) else { return }
        draft.scope = scope
        editingPalette = draft
    }

    private func beginEditCss(id: String, scope: ReaderThemeResourceScope) {
        let raw = scope == .account ? accountThemesRaw : deviceThemesRaw
        guard var draft = ReaderThemeLibraryHelper.findCssCard(id: id, in: raw) else { return }
        draft.scope = scope
        editingCss = draft
    }

    private func exportPackage() {
        runAction {
            let exported = try await onExportThemePackage()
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

    init(showBookOverride: Bool = false) {
        if showBookOverride {
            _activePresetID = State(initialValue: "p1")
            _bookOverrideGroups = State(initialValue: [.layout])
            _fontSize = State(initialValue: 19)
            _lineHeight = State(initialValue: 2.1)
            _scrolling = State(initialValue: true)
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

#Preview("排版与主题") {
    ReaderAppearancePreviewHost()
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

#Preview("字体 · 内置下载和资源") {
    @Previewable @State var values: [String: Any] = [
        "fontFamily": "sans-serif",
        "unavailableFontIds": ["instance-preview"],
    ]

    NavigationStack {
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
                instanceFontIDs: ["instance-preview"], deletableAccountFontIDs: ["personal-preview"], isTXT: false
            ),
            isBookOverride: true, canManageServerResources: true,
            onUpdateFields: { values.merge($0) { _, updated in updated } }, onToggleBookOverride: { _ in },
            onImportDeviceFont: { _ in }, onUploadDeviceFont: { _ in },
            onRetryFont: { values["unavailableFontIds"] = [String]() }, onDeleteFont: { _, _ in },
            onReorderFonts: { _ in },
            onExportFont: { _, _ in throw ReaderServiceError.unavailable }
        )
    }
}
#endif
