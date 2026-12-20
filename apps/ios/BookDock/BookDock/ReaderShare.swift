import CoreText
import SwiftUI
import UIKit

enum ShareCardTemplate: String, CaseIterable, Identifiable, Codable {
    case classic, calendar, ink, letter, brocade
    var id: String { rawValue }

    var label: String {
        switch self {
        case .classic: return bookDockText("经典")
        case .calendar: return bookDockText("日历")
        case .ink: return bookDockText("水墨")
        case .letter: return bookDockText("信笺")
        case .brocade: return bookDockText("锦缎")
        }
    }
}

enum ShareCardBackground: String, CaseIterable, Identifiable, Codable {
    case white, cream, pink, green, blue, black, navy, slate
    var id: String { rawValue }

    var label: String {
        switch self {
        case .white: return bookDockText("纯白")
        case .cream: return bookDockText("米白")
        case .pink: return bookDockText("浅粉")
        case .green: return bookDockText("淡绿")
        case .blue: return bookDockText("浅蓝")
        case .black: return bookDockText("墨黑")
        case .navy: return bookDockText("深蓝")
        case .slate: return bookDockText("石青")
        }
    }

    var isDark: Bool {
        switch self {
        case .black, .navy, .slate:
            return true
        case .white, .cream, .pink, .green, .blue:
            return false
        }
    }

    var palette: ShareCardPalette {
        switch self {
        case .white:
            return ShareCardPalette(
                bg: Color(hex: 0xFFFFFF),
                text: Color(hex: 0x1C1917),
                sub: Color(hex: 0x57534E),
                accent: Color(hex: 0x44403C),
                watermark: Color(hex: 0x8C857E)
            )
        case .cream:
            return ShareCardPalette(
                bg: Color(hex: 0xF9F6F0),
                text: Color(hex: 0x1C1917),
                sub: Color(hex: 0x57534E),
                accent: Color(hex: 0x44403C),
                watermark: Color(hex: 0x8C857E)
            )
        case .pink:
            return ShareCardPalette(
                bg: Color(hex: 0xFBF3EF),
                text: Color(hex: 0x1C1917),
                sub: Color(hex: 0x57534E),
                accent: Color(hex: 0x44403C),
                watermark: Color(hex: 0x8C857E)
            )
        case .green:
            return ShareCardPalette(
                bg: Color(hex: 0xF1F6EF),
                text: Color(hex: 0x1C1917),
                sub: Color(hex: 0x57534E),
                accent: Color(hex: 0x44403C),
                watermark: Color(hex: 0x8C857E)
            )
        case .blue:
            return ShareCardPalette(
                bg: Color(hex: 0xEEF4FA),
                text: Color(hex: 0x1C1917),
                sub: Color(hex: 0x57534E),
                accent: Color(hex: 0x44403C),
                watermark: Color(hex: 0x8C857E)
            )
        case .black:
            return ShareCardPalette(
                bg: Color(hex: 0x1C1917),
                text: Color(hex: 0xF5F5F4),
                sub: Color(hex: 0xD6D3D1),
                accent: Color(hex: 0xE7E5E4),
                watermark: Color(hex: 0x8C857E)
            )
        case .navy:
            return ShareCardPalette(
                bg: Color(hex: 0x1F2A52),
                text: Color(hex: 0xF5F5F4),
                sub: Color(hex: 0xD6D3D1),
                accent: Color(hex: 0xE7E5E4),
                watermark: Color(hex: 0x8C857E)
            )
        case .slate:
            return ShareCardPalette(
                bg: Color(hex: 0x586C8A),
                text: Color(hex: 0xF8FAFC),
                sub: Color(hex: 0xE2E8F0),
                accent: Color(hex: 0xE2E8F0),
                watermark: Color(hex: 0xAEBDD4)
            )
        }
    }
}

struct ShareCardFontOption: Identifiable, Equatable {
    let id: String
    let name: String
}

enum ShareCardFontResolver {
    @MainActor private static var registeredNames: [String: String] = [:]

    static let defaultOptions: [ShareCardFontOption] = ReaderFontOption.systemFonts.map {
        ShareCardFontOption(id: $0.id, name: $0.name)
    }

    @MainActor
    static func loadOptions(server: BookDockServer?) -> [ShareCardFontOption] {
        var fonts = ReaderFontOption.systemFonts
        var existingIDs = Set(fonts.map(\.id))

        let deviceFonts = (try? ReadingResources.deviceFonts()) ?? []
        for font in deviceFonts where !existingIDs.contains(font.id) {
            if let resource = try? ReadingResources.resource(kind: "font", id: font.id),
               resource.mime.lowercased().contains("woff") {
                continue
            }
            fonts.append(ReaderFontOption(id: font.id, name: font.name, isServer: true))
            existingIDs.insert(font.id)
        }

        for builtin in BuiltinReadingFont.catalog where builtin.isDownloaded && !existingIDs.contains(builtin.id) {
            fonts.append(ReaderFontOption(id: builtin.id, name: builtin.name, isServer: false))
            existingIDs.insert(builtin.id)
        }

        let scope = ReaderTheme.scope(for: server?.account)
        var fontOrder = ReadingOrderSync.shared.pending[ReadingOrderSync.key(scope, "fonts")]
        if let account = server?.account, let cached = server?.cachedReaderTheme(account: account) {
            fontOrder = fontOrder ?? cached.accountFontOrder
            let names = cached.availableFontNames ?? [:]
            for id in cached.availableFonts where !existingIDs.contains(id) && cached.fontAliases?[id] == nil {
                fonts.append(ReaderFontOption(id: id, name: names[id] ?? id, isServer: true))
                existingIDs.insert(id)
            }
            if let preferences = cached.fontPreferences {
                for index in fonts.indices where !fonts[index].isDevice {
                    fonts[index].preference = preferences[fonts[index].id] ?? .init()
                }
            }
        }

        let byID = Dictionary(fonts.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let ordered = ReaderTheme.orderedFontIDs(fonts.map(\.id), local: ReaderTheme.deviceFontOrder,
                                                synced: fontOrder ?? []).compactMap { byID[$0] }
        return ordered.filter { !$0.hidden(scope, 0) }.map { ShareCardFontOption(id: $0.id, name: $0.displayName(scope, 0)) }
    }

    @MainActor
    static func resolveCustomFontName(for fontID: String, server: BookDockServer?) async -> String? {
        if ReaderFontOption.systemFonts.contains(where: { $0.id == fontID }) {
            return nil
        }
        let account = server?.account
        let scopeKey = account.map { ReadingContent.hash([$0.instance.absoluteString, $0.id, fontID]) } ?? "device:" + fontID
        if let cached = registeredNames[scopeKey] {
            return cached
        }
        let resource: ReaderThemeResource?
        if let builtin = BuiltinReadingFont.catalog.first(where: { $0.id == fontID }), builtin.isDownloaded {
            resource = try? await builtin.resource(cacheOnly: true)
        } else if let local = try? ReadingResources.resource(kind: "font", id: fontID) {
            resource = local
        } else if let server {
            resource = try? await server.readerThemeResource(kind: "font", id: fontID)
        } else {
            resource = nil
        }
        guard let resource, !Task.isCancelled, server?.account == account else { return nil }
        let mime = resource.mime.lowercased()
        guard !mime.contains("woff"),
              let provider = CGDataProvider(data: resource.data as CFData),
              let cgFont = CGFont(provider),
              let postScriptName = cgFont.postScriptName as String? else {
            return nil
        }
        if UIFont(name: postScriptName, size: 14) == nil {
            CTFontManagerRegisterGraphicsFont(cgFont, nil)
        }
        registeredNames[scopeKey] = postScriptName
        return postScriptName
    }
}

enum ShareCardBrand: String, CaseIterable, Identifiable, Codable {
    case en, zh, off
    var id: String { rawValue }

    var label: String {
        switch self {
        case .en: return "Bookdock"
        case .zh: return "书坞"
        case .off: return bookDockText("隐藏水印")
        }
    }

    var shortLabel: String {
        switch self {
        case .en: return "Bookdock"
        case .zh: return "书坞"
        case .off: return bookDockText("无水印")
        }
    }
}

struct ShareCardPalette {
    let bg: Color
    let text: Color
    let sub: Color
    let accent: Color
    let watermark: Color
}

struct ShareAuthorIdentity {
    let name: String
    let avatarKey: String?
    let localAvatarImage: UIImage?

    static var fallback: ShareAuthorIdentity {
        ShareAuthorIdentity(name: bookDockText("读者"), avatarKey: nil, localAvatarImage: nil)
    }

    static func current(displayName: String, avatarKey: String?, localAvatarImage: UIImage?) -> ShareAuthorIdentity {
        let trimmed = displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        return ShareAuthorIdentity(
            name: trimmed.isEmpty ? bookDockText("读者") : trimmed,
            avatarKey: avatarKey,
            localAvatarImage: localAvatarImage
        )
    }
}

struct ShareCardPrefs: Codable, Equatable {
    var template: ShareCardTemplate = .classic
    var background: ShareCardBackground = .cream
    var fontId: String = "sans-serif"
    var brand: ShareCardBrand = .en

    private enum CodingKeys: String, CodingKey {
        case template, background, fontId, brand
    }

    init(
        template: ShareCardTemplate = .classic,
        background: ShareCardBackground = .cream,
        fontId: String = "sans-serif",
        brand: ShareCardBrand = .en
    ) {
        self.template = template
        self.background = background
        self.fontId = fontId
        self.brand = brand
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        template = try container.decodeIfPresent(ShareCardTemplate.self, forKey: .template) ?? .classic
        background = try container.decodeIfPresent(ShareCardBackground.self, forKey: .background) ?? .cream
        brand = try container.decodeIfPresent(ShareCardBrand.self, forKey: .brand) ?? .en
        if let decodedFontId = try container.decodeIfPresent(String.self, forKey: .fontId), !decodedFontId.isEmpty {
            fontId = ReaderFontOption.resolvedID(decodedFontId)
        } else {
            fontId = "sans-serif"
        }
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(template, forKey: .template)
        try container.encode(background, forKey: .background)
        try container.encode(fontId, forKey: .fontId)
        try container.encode(brand, forKey: .brand)
    }

    private static let storageKey = "bd-share-card-prefs"

    static func load() -> ShareCardPrefs {
        guard let data = UserDefaults.standard.data(forKey: storageKey),
              let decoded = try? JSONDecoder().decode(ShareCardPrefs.self, from: data) else {
            return ShareCardPrefs()
        }
        return decoded
    }

    func save() {
        if let data = try? JSONEncoder().encode(self) {
            UserDefaults.standard.set(data, forKey: Self.storageKey)
        }
    }
}

struct ReaderShareSource {
    let title: String
    let author: String?
    let chapter: String?
    let excerpt: String
    let note: String?
    let authorName: String?
    let avatarKey: String?
    let avatarImage: UIImage?
    let createdAt: Int?

    init(
        title: String,
        author: String? = nil,
        chapter: String? = nil,
        excerpt: String,
        note: String? = nil,
        authorName: String? = nil,
        avatarKey: String? = nil,
        avatarImage: UIImage? = nil,
        createdAt: Int? = nil
    ) {
        self.title = title
        self.author = author
        self.chapter = chapter
        self.excerpt = excerpt
        self.note = note
        self.authorName = authorName
        self.avatarKey = avatarKey
        self.avatarImage = avatarImage
        self.createdAt = createdAt
    }

    init(
        title: String,
        author: String? = nil,
        chapter: String? = nil,
        excerpt: String,
        note: String? = nil,
        identity: ShareAuthorIdentity,
        createdAt: Int? = nil
    ) {
        self.init(
            title: title,
            author: author,
            chapter: chapter,
            excerpt: excerpt,
            note: note,
            authorName: identity.name,
            avatarKey: identity.avatarKey,
            avatarImage: identity.localAvatarImage,
            createdAt: createdAt
        )
    }

    init(title: String, author: String? = nil, mark: ReaderMark, identity: ShareAuthorIdentity = .fallback) {
        self.init(
            title: title,
            author: author,
            chapter: mark.chapter,
            excerpt: mark.text,
            note: mark.type == .note ? mark.note : nil,
            identity: identity,
            createdAt: mark.createdAt
        )
    }

    var text: String {
        let attribution = [title, chapter].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
        return [note, excerpt, attribution].compactMap { $0 }.filter {
            !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }.joined(separator: "\n\n")
    }

    func exportFileName(date: Date = Date()) -> String {
        let forbidden = CharacterSet(charactersIn: "\\/:*?\"<>|")
        let safe = title.components(separatedBy: forbidden).joined().trimmingCharacters(in: .whitespacesAndNewlines)
        let base = safe.isEmpty ? "book" : safe
        let comps = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: date)
        let y = comps.year ?? 2026
        let m = String(format: "%02d", comps.month ?? 1)
        let d = String(format: "%02d", comps.day ?? 1)
        return "书摘-\(base)-\(y)\(m)\(d).png"
    }
}

struct ReaderShareCard {
    let png: Data
    let fileName: String

    func writeTemporaryFile() throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let url = directory.appending(component: fileName)
        try png.write(to: url, options: .atomic)
        return url
    }
}

private extension Color {
    init(hex: UInt32) {
        self.init(
            red: Double((hex >> 16) & 0xFF) / 255.0,
            green: Double((hex >> 8) & 0xFF) / 255.0,
            blue: Double(hex & 0xFF) / 255.0
        )
    }
}

/// Canonical logical width shared between preview (scaled to fit) and PNG export so line wraps match 1:1.
let ShareCardCanonicalWidth: CGFloat = 440

struct ShareCardCanvas: View {
    let source: ReaderShareSource
    let prefs: ShareCardPrefs
    var resolvedFontName: String? = nil
    var resolvedAvatarImage: UIImage? = nil

    private var palette: ShareCardPalette {
        prefs.background.palette
    }

    private var model: ShareCardRenderModel {
        ShareCardRenderModel(
            source: source,
            prefs: prefs,
            resolvedFontName: resolvedFontName,
            resolvedAvatarImage: resolvedAvatarImage ?? source.avatarImage
        )
    }

    var body: some View {
        Group {
            switch prefs.template {
            case .classic:
                ClassicShareCard(model: model)
            case .calendar:
                CalendarShareCard(model: model)
            case .ink:
                InkShareCard(model: model)
            case .letter:
                LetterShareCard(model: model)
            case .brocade:
                BrocadeShareCard(model: model)
            }
        }
        .foregroundStyle(palette.text)
        .background(palette.bg)
    }
}

private struct ShareCardRenderModel {
    static let excerptMaxChars = 600
    static let noteMaxChars = 600
    static let quoteMaxChars = 200

    let source: ReaderShareSource
    let prefs: ShareCardPrefs
    let resolvedFontName: String?
    let resolvedAvatarImage: UIImage?
    let palette: ShareCardPalette
    let isIdea: Bool
    let bodyParagraphs: [String]
    let quoteText: String?
    let bodyFontSize: CGFloat
    let bodyLineSpacing: CGFloat
    let bodyLetterSpacing: CGFloat
    let writtenAtText: String?
    let writtenAtCnText: String?

    init(
        source: ReaderShareSource,
        prefs: ShareCardPrefs,
        resolvedFontName: String? = nil,
        resolvedAvatarImage: UIImage? = nil
    ) {
        self.source = source
        self.prefs = prefs
        self.resolvedFontName = resolvedFontName
        self.resolvedAvatarImage = resolvedAvatarImage
        self.palette = prefs.background.palette

        let trimmedNote = source.note?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let trimmedExcerpt = source.excerpt.trimmingCharacters(in: .whitespacesAndNewlines)
        let idea = !trimmedNote.isEmpty
        self.isIdea = idea

        let rawBody = idea ? trimmedNote : trimmedExcerpt
        let truncatedBody = Self.truncate(rawBody, max: idea ? Self.noteMaxChars : Self.excerptMaxChars)
        let paragraphs = Self.splitParagraphs(truncatedBody)
        self.bodyParagraphs = paragraphs.isEmpty ? [truncatedBody] : paragraphs
        self.quoteText = (idea && !trimmedExcerpt.isEmpty) ? Self.truncate(trimmedExcerpt, max: Self.quoteMaxChars) : nil

        // Align typography tiers with Web (500px → 440pt scale factor ~0.88)
        let count = rawBody.count
        let baseSize: CGFloat
        let lineHeightFactor: CGFloat
        let trackingRatio: CGFloat
        if count <= 60 {
            baseSize = 23
            lineHeightFactor = 0.68
            trackingRatio = 0.02
        } else if count <= 160 {
            baseSize = 18.5
            lineHeightFactor = 0.76
            trackingRatio = 0.005
        } else if count <= 320 {
            baseSize = 16
            lineHeightFactor = 0.80
            trackingRatio = 0
        } else {
            baseSize = 14
            lineHeightFactor = 0.82
            trackingRatio = 0
        }
        let ideaBoost: CGFloat
        switch prefs.template {
        case .ink, .brocade:
            ideaBoost = 1.8
        case .classic:
            ideaBoost = 0
        case .calendar, .letter:
            ideaBoost = 0.9
        }
        let finalSize = baseSize + (idea ? ideaBoost : 0)
        self.bodyFontSize = finalSize
        self.bodyLineSpacing = finalSize * lineHeightFactor
        self.bodyLetterSpacing = finalSize * trackingRatio

        if let createdAt = source.createdAt, createdAt > 0 {
            let date = Date(timeIntervalSince1970: TimeInterval(createdAt) / 1000)
            self.writtenAtText = Self.formatShareDate(date)
            self.writtenAtCnText = Self.formatChineseDate(date)
        } else {
            self.writtenAtText = nil
            self.writtenAtCnText = nil
        }
    }

    func font(size: CGFloat, weight: Font.Weight = .regular) -> Font {
        if let resolvedFontName {
            return .custom(resolvedFontName, size: size).weight(weight)
        }
        return .system(size: size, weight: weight)
    }

    private static func truncate(_ text: String, max: Int) -> String {
        let chars = Array(text)
        guard chars.count > max else { return text }
        return String(chars.prefix(max)) + "……"
    }

    private static func splitParagraphs(_ text: String) -> [String] {
        text
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    /// `写于 2026/5/30` — unpadded, aligned with Web `formatShareDate`.
    private static func formatShareDate(_ date: Date) -> String {
        let comps = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: date)
        guard let y = comps.year, let m = comps.month, let d = comps.day else { return "" }
        return String(format: bookDockText("写于 %@"), "\(y)/\(m)/\(d)")
    }

    /// `写于 二〇二六年五月三十日` — aligned with Web `formatChineseDate`.
    private static func formatChineseDate(_ date: Date) -> String {
        let comps = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: date)
        guard let y = comps.year, let m = comps.month, let d = comps.day else { return "" }
        let digits = ["〇", "一", "二", "三", "四", "五", "六", "七", "八", "九"]
        let yearCn = String(y).compactMap { ch -> String? in
            guard let n = Int(String(ch)), n >= 0, n <= 9 else { return nil }
            return digits[n]
        }.joined()
        return String(format: bookDockText("写于 %@年%@月%@日"), yearCn, chineseNumber(m), chineseNumber(d))
    }

    private static func chineseNumber(_ n: Int) -> String {
        let units = ["", "一", "二", "三", "四", "五", "六", "七", "八", "九"]
        if n <= 10 { return n == 10 ? "十" : units[max(0, n)] }
        if n < 20 { return "十" + units[n % 10] }
        let tens = n / 10
        let ones = n % 10
        return units[tens] + "十" + (ones > 0 ? units[ones] : "")
    }

    private static let englishMonths = [
        "JANUARY", "FEBRUARY", "MARCH", "APRIL", "MAY", "JUNE",
        "JULY", "AUGUST", "SEPTEMBER", "OCTOBER", "NOVEMBER", "DECEMBER",
    ]
    private static let chineseWeekdays = ["星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"]

    static func calendarDateParts(date: Date = Date()) -> (day: String, monthYear: String, weekday: String) {
        let comps = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day, .weekday], from: date)
        let day = String(comps.day ?? 1)
        let monthIndex = max(0, min(11, (comps.month ?? 1) - 1))
        let year = comps.year ?? 2026
        let weekdayIndex = max(0, min(6, (comps.weekday ?? 1) - 1))
        return (day, "\(englishMonths[monthIndex]) \(year)", chineseWeekdays[weekdayIndex])
    }
}

private struct ClassicShareCard: View {
    let model: ShareCardRenderModel

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Spacer(minLength: 0)

            VStack(alignment: .leading, spacing: 0) {
                if model.isIdea {
                    ShareIdentityHeader(model: model, stacked: true, showAvatar: true, customDateText: nil)
                        .padding(.bottom, 32)
                }

                ShareBodyText(model: model, centered: false)

                if let quoteText = model.quoteText {
                    ShareQuoteBlock(quote: quoteText, model: model, centered: false)
                        .padding(.top, 32)
                }

                ShareAttributionBlock(model: model, centered: false)
                    .padding(.top, 28)
            }

            Spacer(minLength: 0)

            if model.prefs.brand != .off {
                VStack(spacing: 14) {
                    if model.isIdea {
                        Divider().overlay(model.palette.watermark.opacity(0.4))
                    }
                    ShareBrandMark(model: model, alignment: .trailing)
                }
                .padding(.top, 24)
            }
        }
        .padding(.horizontal, 38)
        .padding(.top, 42)
        .padding(.bottom, 28)
        .frame(maxWidth: .infinity, minHeight: 340, alignment: .leading)
    }
}

private struct CalendarShareCard: View {
    let model: ShareCardRenderModel

    var body: some View {
        let parts = ShareCardRenderModel.calendarDateParts()

        VStack(spacing: 0) {
            Spacer(minLength: 0)

            VStack(spacing: 0) {
                Rectangle()
                    .fill(Color.clear)
                    .frame(height: 1)
                    .overlay(
                        Rectangle()
                            .stroke(style: StrokeStyle(lineWidth: 1, dash: [5, 5]))
                            .foregroundStyle(model.palette.accent.opacity(0.35))
                    )
                    .padding(.bottom, 28)

                Text(parts.day)
                    .font(model.font(size: 104, weight: .semibold))
                    .monospacedDigit()
                    .lineLimit(1)

                Text(parts.monthYear)
                    .font(model.font(size: 22, weight: .bold))
                    .tracking(4.5)
                    .padding(.top, 10)

                Text(parts.weekday)
                    .font(model.font(size: 12, weight: .medium))
                    .tracking(2.4)
                    .foregroundStyle(model.palette.sub.opacity(0.75))
                    .padding(.top, 8)

                Capsule()
                    .fill(model.palette.accent.opacity(0.45))
                    .frame(width: 42, height: 2)
                    .padding(.top, 26)
                    .padding(.bottom, 32)

                ShareBodyText(model: model, centered: true)

                if let quoteText = model.quoteText {
                    ShareQuoteBlock(quote: quoteText, model: model, centered: true)
                        .padding(.top, 28)
                }

                ShareAttributionBlock(model: model, centered: true)
                    .padding(.top, 28)
            }

            Spacer(minLength: 0)

            if model.prefs.brand != .off {
                ShareBrandMark(model: model, alignment: .center)
                    .padding(.top, 24)
            }
        }
        .padding(.horizontal, 40)
        .padding(.vertical, 44)
        .frame(maxWidth: .infinity, minHeight: 360)
    }
}

private struct InkShareCard: View {
    let model: ShareCardRenderModel

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Spacer(minLength: 0)

            VStack(alignment: .leading, spacing: 0) {
                ShareInkBarView(accent: model.palette.accent)
                    .padding(.bottom, 28)

                if model.isIdea {
                    ShareIdentityHeader(model: model, stacked: false, showAvatar: false, customDateText: model.writtenAtCnText)
                    Divider().overlay(model.palette.watermark.opacity(0.4))
                        .padding(.vertical, 26)
                } else {
                    ShareVerticalHeader(model: model, showSeal: true)
                        .padding(.bottom, 36)
                }

                ShareBodyText(model: model, centered: false)

                if let quoteText = model.quoteText {
                    ShareQuoteBlock(quote: quoteText, model: model, centered: false)
                        .padding(.top, 28)
                }

                if model.isIdea {
                    ShareAttributionBlock(model: model, centered: false)
                        .padding(.top, 26)
                } else if let chapter = model.source.chapter, !chapter.isEmpty {
                    Text(chapter)
                        .font(model.font(size: 13))
                        .foregroundStyle(model.palette.sub.opacity(0.78))
                        .padding(.top, 20)
                }
            }

            Spacer(minLength: 0)

            footer
        }
        .padding(.horizontal, 36)
        .padding(.vertical, 44)
        .frame(maxWidth: .infinity, minHeight: 360, alignment: .leading)
    }

    private var footer: some View {
        VStack(spacing: 12) {
            if model.isIdea {
                if model.prefs.brand != .off {
                    Divider().overlay(model.palette.watermark.opacity(0.4))
                    ShareBrandMark(model: model, alignment: .leading)
                }
                ShareInkBarView(accent: model.palette.accent)
            } else {
                ShareInkBarView(accent: model.palette.accent)
                ShareBrandMark(model: model, alignment: .trailing)
            }
        }
        .padding(.top, 24)
    }
}

private struct LetterShareCard: View {
    let model: ShareCardRenderModel

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            innerContent
                .padding(.horizontal, 24)
                .padding(.vertical, 32)
                .frame(maxWidth: .infinity, minHeight: 310, alignment: .leading)
                .overlay(
                    Rectangle()
                        .strokeBorder(model.palette.accent.opacity(0.5), lineWidth: 0.75)
                )
                .padding(6)
                .overlay(
                    Rectangle()
                        .strokeBorder(model.palette.accent.opacity(0.88), lineWidth: 1.5)
                )
        }
        .padding(20)
        .frame(maxWidth: .infinity, minHeight: 350, alignment: .leading)
    }

    private var innerContent: some View {
        VStack(alignment: .leading, spacing: 0) {
            Spacer(minLength: 0)

            VStack(alignment: .leading, spacing: 0) {
                if model.isIdea {
                    ShareIdentityHeader(model: model, stacked: false, showAvatar: true, customDateText: nil)
                    Divider().overlay(model.palette.watermark.opacity(0.4))
                        .padding(.vertical, 24)
                }

                ShareBodyText(model: model, centered: false)

                if let quoteText = model.quoteText {
                    ShareQuoteBlock(quote: quoteText, model: model, centered: false)
                        .padding(.top, 26)
                }

                ShareAttributionBlock(model: model, centered: false)
                    .padding(.top, 26)
            }

            Spacer(minLength: 0)

            if model.prefs.brand != .off {
                VStack(spacing: 12) {
                    if model.isIdea {
                        Divider().overlay(model.palette.watermark.opacity(0.4))
                    }
                    ShareBrandMark(model: model, alignment: .leading)
                }
                .padding(.top, 22)
            }
        }
    }
}

private struct BrocadeShareCard: View {
    let model: ShareCardRenderModel

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Spacer(minLength: 0)

            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .top, spacing: 16) {
                    Rectangle()
                        .fill(model.palette.accent.opacity(0.3))
                        .frame(width: 2)
                    ShareVerticalHeader(model: model, showSeal: false)
                }
                .fixedSize(horizontal: false, vertical: true)
                .padding(.bottom, model.isIdea ? 28 : 40)

                if model.isIdea {
                    ShareIdentityHeader(model: model, stacked: false, showAvatar: false, customDateText: nil)
                        .padding(.bottom, 24)
                }

                ShareBodyText(model: model, centered: false)

                if let quoteText = model.quoteText {
                    ShareQuoteBlock(quote: quoteText, model: model, centered: false)
                        .padding(.top, 26)
                }

                if let chapter = model.source.chapter, !chapter.isEmpty {
                    Text(chapter)
                        .font(model.font(size: 13))
                        .foregroundStyle(model.palette.sub.opacity(0.78))
                        .padding(.top, model.isIdea ? 16 : 20)
                }
            }

            Spacer(minLength: 0)

            if model.prefs.brand != .off {
                VStack(spacing: 14) {
                    if model.isIdea {
                        Divider().overlay(model.palette.watermark.opacity(0.4))
                    }
                    ShareBrandMark(model: model, alignment: model.isIdea ? .leading : .trailing)
                }
                .padding(.top, 24)
            }
        }
        .padding(.horizontal, 42)
        .padding(.vertical, 44)
        .frame(maxWidth: .infinity, minHeight: 360, alignment: .leading)
    }
}

private struct ShareBodyText: View {
    let model: ShareCardRenderModel
    let centered: Bool

    var body: some View {
        VStack(alignment: centered ? .center : .leading, spacing: model.bodyFontSize * 0.82) {
            ForEach(Array(model.bodyParagraphs.enumerated()), id: \.offset) { _, paragraph in
                Text(paragraph)
                    .font(model.font(size: model.bodyFontSize))
                    .tracking(model.bodyLetterSpacing)
                    .lineSpacing(model.bodyLineSpacing)
                    .multilineTextAlignment(centered ? .center : .leading)
                    .frame(maxWidth: .infinity, alignment: centered ? .center : .leading)
            }
        }
    }
}

private struct ShareQuoteBlock: View {
    let quote: String
    let model: ShareCardRenderModel
    let centered: Bool

    var body: some View {
        VStack(alignment: centered ? .center : .leading, spacing: 10) {
            Image(systemName: "quote.opening")
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(model.palette.watermark)

            Text(quote)
                .font(model.font(size: 15.5))
                .lineSpacing(7.5)
                .foregroundStyle(model.palette.sub)
                .multilineTextAlignment(centered ? .center : .leading)
                .frame(maxWidth: .infinity, alignment: centered ? .center : .leading)
        }
    }
}

private struct ShareAttributionBlock: View {
    let model: ShareCardRenderModel
    let centered: Bool

    var body: some View {
        VStack(alignment: centered ? .center : .leading, spacing: 5) {
            if let chapter = model.source.chapter, !chapter.isEmpty {
                (Text(model.source.title)
                    .font(model.font(size: 14.5, weight: .semibold))
                    .foregroundStyle(model.palette.text)
                + Text(" · \(chapter)")
                    .font(model.font(size: 12))
                    .foregroundStyle(model.palette.sub.opacity(0.68)))
                    .multilineTextAlignment(centered ? .center : .leading)
            } else {
                Text(model.source.title)
                    .font(model.font(size: 14.5, weight: .semibold))
                    .foregroundStyle(model.palette.text)
                    .multilineTextAlignment(centered ? .center : .leading)
            }
            if let author = model.source.author, !author.isEmpty {
                Text(author)
                    .font(model.font(size: 12))
                    .tracking(0.6)
                    .foregroundStyle(model.palette.sub.opacity(0.82))
                    .multilineTextAlignment(centered ? .center : .leading)
            }
        }
        .frame(maxWidth: .infinity, alignment: centered ? .center : .leading)
    }
}

private struct ShareIdentityHeader: View {
    let model: ShareCardRenderModel
    let stacked: Bool
    let showAvatar: Bool
    let customDateText: String?

    private var name: String {
        if let authorName = model.source.authorName?.trimmingCharacters(in: .whitespacesAndNewlines),
           !authorName.isEmpty {
            return authorName
        }
        return bookDockText("读者")
    }

    private var dateLabel: String? {
        customDateText ?? model.writtenAtText
    }

    var body: some View {
        if !showAvatar {
            VStack(alignment: .leading, spacing: 8) {
                Text(name)
                    .font(model.font(size: 20, weight: .semibold))
                if let dateLabel {
                    Text(dateLabel)
                        .font(model.font(size: 13.5))
                        .foregroundStyle(model.palette.sub.opacity(0.78))
                }
            }
        } else if stacked {
            VStack(alignment: .leading, spacing: 12) {
                avatarBadge
                VStack(alignment: .leading, spacing: 5) {
                    Text(name)
                        .font(model.font(size: 20, weight: .semibold))
                    if let dateLabel {
                        Text(dateLabel)
                            .font(model.font(size: 13.5))
                            .foregroundStyle(model.palette.sub.opacity(0.78))
                    }
                }
            }
        } else {
            HStack(spacing: 12) {
                avatarBadge
                VStack(alignment: .leading, spacing: 3) {
                    Text(name)
                        .font(model.font(size: 17.5, weight: .semibold))
                    if let dateLabel {
                        Text(dateLabel)
                            .font(model.font(size: 12.5))
                            .foregroundStyle(model.palette.sub.opacity(0.78))
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var avatarBadge: some View {
        if let image = model.resolvedAvatarImage {
            Image(uiImage: image)
                .resizable()
                .scaledToFill()
                .frame(width: 42, height: 42)
                .clipShape(Circle())
        } else {
            let initial = name.first.map { String($0).uppercased() } ?? "书"
            Text(initial)
                .font(model.font(size: 16, weight: .medium))
                .foregroundStyle(model.palette.text)
                .frame(width: 42, height: 42)
                .background(model.palette.watermark.opacity(0.24), in: Circle())
        }
    }
}

private struct ShareVerticalHeader: View {
    let model: ShareCardRenderModel
    let showSeal: Bool

    var body: some View {
        HStack(alignment: .top, spacing: 16) {
            VerticalTextColumn(
                text: model.source.title,
                font: model.font(size: 28, weight: .semibold),
                color: model.palette.text
            )

            if (model.source.author?.isEmpty == false) || showSeal {
                VStack(spacing: 10) {
                    if let author = model.source.author, !author.isEmpty {
                        VerticalTextColumn(
                            text: author,
                            font: model.font(size: 14, weight: .regular),
                            color: model.palette.sub.opacity(0.82)
                        )
                    }
                    if showSeal {
                        sealBadge
                    }
                }
            }
        }
    }

    private var sealBadge: some View {
        let raw = (model.source.author?.isEmpty == false) ? model.source.author! : "书坞"
        let sealText = String(raw.prefix(2))
        return VerticalTextColumn(
            text: sealText,
            font: .system(size: 10.5, weight: .medium, design: .serif),
            color: Color(red: 1.0, green: 0.98, blue: 0.94)
        )
        .padding(.horizontal, 4)
        .padding(.vertical, 5)
        .background(Color(red: 0.74, green: 0.22, blue: 0.19), in: RoundedRectangle(cornerRadius: 2, style: .continuous))
    }
}

private struct ShareInkBarView: View {
    let accent: Color

    private static let nicks: [(x: CGFloat, y: CGFloat, r: CGFloat)] = [
        (0.04, 0.20, 1.5), (0.09, 0.80, 1.0), (0.15, 0.45, 2.0), (0.21, 0.10, 1.0),
        (0.27, 0.60, 1.5), (0.33, 0.90, 1.0), (0.39, 0.30, 2.0), (0.46, 0.70, 1.0),
        (0.52, 0.15, 1.5), (0.58, 0.50, 1.0), (0.64, 0.85, 2.0), (0.70, 0.35, 1.5),
        (0.76, 0.65, 1.0), (0.82, 0.20, 2.0), (0.88, 0.55, 1.5), (0.94, 0.80, 1.0),
    ]

    var body: some View {
        Canvas { context, size in
            let barRect = CGRect(origin: .zero, size: size)
            let barPath = Path(roundedRect: barRect, cornerRadius: size.height / 2)
            let gradient = Gradient(colors: [
                accent.opacity(0.0),
                accent.opacity(0.9),
                accent.opacity(0.9),
                accent.opacity(0.0),
            ])
            context.fill(
                barPath,
                with: .linearGradient(
                    gradient,
                    startPoint: CGPoint(x: 0, y: size.height / 2),
                    endPoint: CGPoint(x: size.width, y: size.height / 2)
                )
            )
            context.blendMode = .destinationOut
            for nick in Self.nicks {
                let cx = size.width * nick.x
                let cy = size.height * nick.y
                let circle = Path(ellipseIn: CGRect(x: cx - nick.r, y: cy - nick.r, width: nick.r * 2, height: nick.r * 2))
                context.fill(circle, with: .color(.black))
            }
        }
        .frame(height: 6.5)
        .compositingGroup()
    }
}

private struct ShareBrandMark: View {
    let model: ShareCardRenderModel
    let alignment: Alignment

    var body: some View {
        if model.prefs.brand != .off {
            Text(model.prefs.brand == .zh ? "书坞" : "BOOKDOCK")
                .font(.system(size: 10.5, weight: .medium, design: .monospaced))
                .tracking(2.4)
                .foregroundStyle(model.palette.watermark.opacity(0.7))
                .frame(maxWidth: .infinity, alignment: alignment)
        }
    }
}

private struct VerticalTextColumn: View {
    let text: String
    let font: Font
    let color: Color

    private var columns: [[Character]] {
        let chars = Array(text)
        let maxPerColumn = 10
        guard chars.count > maxPerColumn else { return [chars] }
        return stride(from: 0, to: chars.count, by: maxPerColumn).map {
            Array(chars[$0..<min($0 + maxPerColumn, chars.count)])
        }
    }

    var body: some View {
        HStack(alignment: .top, spacing: 6) {
            ForEach(Array(columns.reversed().enumerated()), id: \.offset) { _, col in
                VStack(spacing: 2) {
                    ForEach(Array(col.enumerated()), id: \.offset) { _, ch in
                        Text(String(ch))
                            .font(font)
                            .foregroundStyle(color)
                    }
                }
            }
        }
    }
}
