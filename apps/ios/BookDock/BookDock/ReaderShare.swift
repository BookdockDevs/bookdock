import SwiftUI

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
    case cream, white, pink, green, blue, black, navy, slate
    var id: String { rawValue }

    var label: String {
        switch self {
        case .cream: return bookDockText("米白")
        case .white: return bookDockText("纯白")
        case .pink: return bookDockText("浅粉")
        case .green: return bookDockText("淡绿")
        case .blue: return bookDockText("浅蓝")
        case .black: return bookDockText("墨黑")
        case .navy: return bookDockText("深蓝")
        case .slate: return bookDockText("石青")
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

enum ShareCardFontStyle: String, CaseIterable, Identifiable, Codable {
    case serif, sans, rounded
    var id: String { rawValue }

    var label: String {
        switch self {
        case .serif: return bookDockText("衬线")
        case .sans: return bookDockText("黑体")
        case .rounded: return bookDockText("圆体")
        }
    }

    var design: Font.Design {
        switch self {
        case .serif: return .serif
        case .sans: return .default
        case .rounded: return .rounded
        }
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

struct ShareCardPrefs: Codable, Equatable {
    var template: ShareCardTemplate = .classic
    var background: ShareCardBackground = .cream
    var fontStyle: ShareCardFontStyle = .serif
    var brand: ShareCardBrand = .en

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
    let createdAt: Int?

    init(
        title: String,
        author: String? = nil,
        chapter: String? = nil,
        excerpt: String,
        note: String? = nil,
        authorName: String? = nil,
        createdAt: Int? = nil
    ) {
        self.title = title
        self.author = author
        self.chapter = chapter
        self.excerpt = excerpt
        self.note = note
        self.authorName = authorName
        self.createdAt = createdAt
    }

    init(title: String, author: String? = nil, mark: ReaderMark) {
        self.init(
            title: title,
            author: author,
            chapter: mark.chapter,
            excerpt: mark.type == .bookmark ? mark.contextText ?? mark.text : mark.text,
            note: mark.type == .note ? mark.note : nil,
            createdAt: mark.createdAt
        )
    }

    var text: String {
        let attribution = [title, chapter].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
        return [note, excerpt, attribution].compactMap { $0 }.filter {
            !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }.joined(separator: "\n\n")
    }
}

struct ReaderShareCard {
    let png: Data

    func writeTemporaryFile() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString + ".png")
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

struct ShareCardCanvas: View {
    let source: ReaderShareSource
    let prefs: ShareCardPrefs

    private var palette: ShareCardPalette {
        prefs.background.palette
    }

    private var model: ShareCardRenderModel {
        ShareCardRenderModel(source: source, prefs: prefs)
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
    let source: ReaderShareSource
    let prefs: ShareCardPrefs
    let palette: ShareCardPalette
    let isIdea: Bool
    let bodyText: String
    let quoteText: String?
    let bodyFontSize: CGFloat
    let writtenAtText: String?
    let writtenAtCnText: String?

    init(source: ReaderShareSource, prefs: ShareCardPrefs) {
        self.source = source
        self.prefs = prefs
        self.palette = prefs.background.palette

        let trimmedNote = source.note?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let trimmedExcerpt = source.excerpt.trimmingCharacters(in: .whitespacesAndNewlines)
        let idea = !trimmedNote.isEmpty
        self.isIdea = idea

        let body = idea ? trimmedNote : trimmedExcerpt
        self.bodyText = body
        self.quoteText = (idea && !trimmedExcerpt.isEmpty) ? trimmedExcerpt : nil

        let count = body.count
        if count <= 36 {
            self.bodyFontSize = 21
        } else if count <= 90 {
            self.bodyFontSize = 18
        } else if count <= 180 {
            self.bodyFontSize = 16
        } else {
            self.bodyFontSize = 14.5
        }

        if let createdAt = source.createdAt, createdAt > 0 {
            let date = Date(timeIntervalSince1970: TimeInterval(createdAt) / 1000)
            let formatter = DateFormatter()
            formatter.dateFormat = "yyyy-MM-dd"
            self.writtenAtText = String(format: bookDockText("写于 %@"), formatter.string(from: date))
            self.writtenAtCnText = Self.formatChineseDate(date)
        } else {
            self.writtenAtText = nil
            self.writtenAtCnText = nil
        }
    }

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
}

private struct ClassicShareCard: View {
    let model: ShareCardRenderModel

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if model.isIdea {
                ShareIdentityHeader(model: model, stacked: true, showAvatar: true, customDateText: nil)
                    .padding(.bottom, 22)
            }

            ShareBodyText(model: model, centered: false)

            if let quoteText = model.quoteText {
                ShareQuoteBlock(quote: quoteText, model: model, centered: false)
                    .padding(.top, 22)
            }

            ShareAttributionBlock(model: model, centered: false)
                .padding(.top, 22)

            if model.isIdea || model.prefs.brand != .off {
                VStack(spacing: 12) {
                    if model.isIdea {
                        Divider().overlay(model.palette.watermark.opacity(0.4))
                    }
                    ShareBrandMark(model: model, alignment: .trailing)
                }
                .padding(.top, 20)
            }
        }
        .padding(.horizontal, 28)
        .padding(.top, 32)
        .padding(.bottom, 24)
        .frame(maxWidth: .infinity, minHeight: 280, alignment: .leading)
    }
}

private struct CalendarShareCard: View {
    let model: ShareCardRenderModel

    var body: some View {
        let now = Date()
        let day = now.formatted(.dateTime.day(.twoDigits))
        let monthYear = now.formatted(.dateTime.month(.abbreviated).year()).uppercased()
        let weekday = now.formatted(.dateTime.weekday(.wide)).uppercased()

        VStack(spacing: 0) {
            Rectangle()
                .fill(Color.clear)
                .frame(height: 1)
                .overlay(
                    Rectangle()
                        .stroke(style: StrokeStyle(lineWidth: 1, dash: [5, 5]))
                        .foregroundStyle(model.palette.accent.opacity(0.35))
                )
                .padding(.bottom, 22)

            Text(day)
                .font(.system(size: 86, weight: .semibold, design: model.prefs.fontStyle.design))
                .monospacedDigit()
                .lineLimit(1)

            Text(monthYear)
                .font(.system(size: 18, weight: .bold, design: model.prefs.fontStyle.design))
                .tracking(4.5)
                .padding(.top, 8)

            Text(weekday)
                .font(.system(size: 11, weight: .medium, design: model.prefs.fontStyle.design))
                .tracking(2.5)
                .foregroundStyle(model.palette.sub.opacity(0.8))
                .padding(.top, 6)

            Capsule()
                .fill(model.palette.accent.opacity(0.45))
                .frame(width: 36, height: 2)
                .padding(.vertical, 22)

            ShareBodyText(model: model, centered: true)

            if let quoteText = model.quoteText {
                ShareQuoteBlock(quote: quoteText, model: model, centered: true)
                    .padding(.top, 20)
            }

            ShareAttributionBlock(model: model, centered: true)
                .padding(.top, 22)

            if model.prefs.brand != .off {
                ShareBrandMark(model: model, alignment: .center)
                    .padding(.top, 20)
            }
        }
        .padding(.horizontal, 28)
        .padding(.vertical, 32)
        .frame(maxWidth: .infinity, minHeight: 320)
    }
}

private struct InkShareCard: View {
    let model: ShareCardRenderModel

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ShareInkBarView(accent: model.palette.accent)
                .padding(.bottom, 22)

            if model.isIdea {
                ShareIdentityHeader(model: model, stacked: false, showAvatar: true, customDateText: model.writtenAtCnText)
                    .padding(.bottom, 18)
                Divider().overlay(model.palette.watermark.opacity(0.4))
                    .padding(.bottom, 18)
            } else {
                ShareVerticalHeader(model: model, showSeal: true)
                    .padding(.bottom, 24)
            }

            ShareBodyText(model: model, centered: false)

            if let quoteText = model.quoteText {
                ShareQuoteBlock(quote: quoteText, model: model, centered: false)
                    .padding(.top, 20)
            }

            if model.isIdea {
                ShareAttributionBlock(model: model, centered: false)
                    .padding(.top, 20)
            } else if let chapter = model.source.chapter, !chapter.isEmpty {
                Text(chapter)
                    .font(.system(size: 12, design: model.prefs.fontStyle.design))
                    .foregroundStyle(model.palette.sub.opacity(0.8))
                    .padding(.top, 18)
            }

            footer
        }
        .padding(.horizontal, 26)
        .padding(.vertical, 30)
        .frame(maxWidth: .infinity, minHeight: 300, alignment: .leading)
    }

    private var footer: some View {
        VStack(spacing: 10) {
            if model.isIdea {
                Divider().overlay(model.palette.watermark.opacity(0.4))
                ShareBrandMark(model: model, alignment: .leading)
                ShareInkBarView(accent: model.palette.accent)
            } else {
                ShareInkBarView(accent: model.palette.accent)
                ShareBrandMark(model: model, alignment: .trailing)
            }
        }
        .padding(.top, 20)
    }
}

private struct LetterShareCard: View {
    let model: ShareCardRenderModel

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            innerContent
                .padding(.horizontal, 20)
                .padding(.vertical, 26)
                .frame(maxWidth: .infinity, alignment: .leading)
                .overlay(
                    Rectangle()
                        .strokeBorder(model.palette.accent.opacity(0.45), lineWidth: 0.75)
                )
                .padding(5)
                .overlay(
                    Rectangle()
                        .strokeBorder(model.palette.accent.opacity(0.85), lineWidth: 1.5)
                )
        }
        .padding(16)
        .frame(maxWidth: .infinity, minHeight: 300, alignment: .leading)
    }

    private var innerContent: some View {
        VStack(alignment: .leading, spacing: 0) {
            if model.isIdea {
                ShareIdentityHeader(model: model, stacked: false, showAvatar: true, customDateText: nil)
                    .padding(.bottom, 18)
                Divider().overlay(model.palette.watermark.opacity(0.4))
                    .padding(.bottom, 18)
            }

            ShareBodyText(model: model, centered: false)

            if let quoteText = model.quoteText {
                ShareQuoteBlock(quote: quoteText, model: model, centered: false)
                    .padding(.top, 20)
            }

            ShareAttributionBlock(model: model, centered: false)
                .padding(.top, 22)

            if model.isIdea || model.prefs.brand != .off {
                VStack(spacing: 12) {
                    if model.isIdea {
                        Divider().overlay(model.palette.watermark.opacity(0.4))
                    }
                    ShareBrandMark(model: model, alignment: .leading)
                }
                .padding(.top, 20)
            }
        }
    }
}

private struct BrocadeShareCard: View {
    let model: ShareCardRenderModel

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: .top, spacing: 14) {
                Rectangle()
                    .fill(model.palette.accent.opacity(0.3))
                    .frame(width: 2)
                ShareVerticalHeader(model: model, showSeal: false)
            }
            .fixedSize(horizontal: false, vertical: true)
            .padding(.bottom, model.isIdea ? 22 : 28)

            if model.isIdea {
                ShareIdentityHeader(model: model, stacked: false, showAvatar: false, customDateText: nil)
                    .padding(.bottom, 18)
            }

            ShareBodyText(model: model, centered: false)

            if let quoteText = model.quoteText {
                ShareQuoteBlock(quote: quoteText, model: model, centered: false)
                    .padding(.top, 20)
            }

            if let chapter = model.source.chapter, !chapter.isEmpty {
                Text(chapter)
                    .font(.system(size: 12, design: model.prefs.fontStyle.design))
                    .foregroundStyle(model.palette.sub.opacity(0.8))
                    .padding(.top, 18)
            }

            if model.isIdea || model.prefs.brand != .off {
                VStack(spacing: 12) {
                    if model.isIdea {
                        Divider().overlay(model.palette.watermark.opacity(0.4))
                    }
                    ShareBrandMark(model: model, alignment: model.isIdea ? .leading : .trailing)
                }
                .padding(.top, 20)
            }
        }
        .padding(.horizontal, 30)
        .padding(.vertical, 32)
        .frame(maxWidth: .infinity, minHeight: 300, alignment: .leading)
    }
}

private struct ShareBodyText: View {
    let model: ShareCardRenderModel
    let centered: Bool

    var body: some View {
        Text(model.bodyText)
            .font(.system(size: model.bodyFontSize, design: model.prefs.fontStyle.design))
            .lineSpacing(model.bodyFontSize * 0.52)
            .multilineTextAlignment(centered ? .center : .leading)
            .frame(maxWidth: .infinity, alignment: centered ? .center : .leading)
    }
}

private struct ShareQuoteBlock: View {
    let quote: String
    let model: ShareCardRenderModel
    let centered: Bool

    var body: some View {
        VStack(alignment: centered ? .center : .leading, spacing: 8) {
            Image(systemName: "quote.opening")
                .font(.caption.weight(.semibold))
                .foregroundStyle(model.palette.watermark)

            Text(quote)
                .font(.system(size: 14.5, design: model.prefs.fontStyle.design))
                .lineSpacing(6)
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
        VStack(alignment: centered ? .center : .leading, spacing: 4) {
            HStack(spacing: 4) {
                Text(model.source.title)
                    .font(.system(size: 13.5, weight: .semibold, design: model.prefs.fontStyle.design))
                if let chapter = model.source.chapter, !chapter.isEmpty {
                    Text("· \(chapter)")
                        .font(.system(size: 12, design: model.prefs.fontStyle.design))
                        .foregroundStyle(model.palette.sub.opacity(0.75))
                }
            }
            if let author = model.source.author, !author.isEmpty {
                Text(author)
                    .font(.system(size: 12, design: model.prefs.fontStyle.design))
                    .foregroundStyle(model.palette.sub.opacity(0.85))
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
        if let authorName = model.source.authorName, !authorName.isEmpty {
            return authorName
        }
        return bookDockText("我的想法")
    }

    private var dateLabel: String? {
        customDateText ?? model.writtenAtText
    }

    var body: some View {
        if stacked {
            VStack(alignment: .leading, spacing: 10) {
                if showAvatar { avatarBadge }
                Text(name)
                    .font(.system(size: 17, weight: .semibold, design: model.prefs.fontStyle.design))
                if let dateLabel {
                    Text(dateLabel)
                        .font(.system(size: 12.5, design: model.prefs.fontStyle.design))
                        .foregroundStyle(model.palette.sub.opacity(0.8))
                }
            }
        } else {
            HStack(spacing: 12) {
                if showAvatar { avatarBadge }
                VStack(alignment: .leading, spacing: 3) {
                    Text(name)
                        .font(.system(size: 16, weight: .semibold, design: model.prefs.fontStyle.design))
                    if let dateLabel {
                        Text(dateLabel)
                            .font(.system(size: 12, design: model.prefs.fontStyle.design))
                            .foregroundStyle(model.palette.sub.opacity(0.8))
                    }
                }
            }
        }
    }

    private var avatarBadge: some View {
        let initial = name.first.map(String.init) ?? "书"
        return Text(initial)
            .font(.system(size: 16, weight: .medium, design: model.prefs.fontStyle.design))
            .foregroundStyle(model.palette.text)
            .frame(width: 38, height: 38)
            .background(model.palette.watermark.opacity(0.24), in: Circle())
    }
}

private struct ShareVerticalHeader: View {
    let model: ShareCardRenderModel
    let showSeal: Bool

    var body: some View {
        HStack(alignment: .top, spacing: 14) {
            VerticalTextColumn(
                text: model.source.title,
                fontSize: 22,
                weight: .semibold,
                design: model.prefs.fontStyle.design,
                color: model.palette.text
            )

            if (model.source.author?.isEmpty == false) || showSeal {
                VStack(spacing: 8) {
                    if let author = model.source.author, !author.isEmpty {
                        VerticalTextColumn(
                            text: author,
                            fontSize: 13,
                            weight: .regular,
                            design: model.prefs.fontStyle.design,
                            color: model.palette.sub.opacity(0.85)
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
            fontSize: 10,
            weight: .medium,
            design: .serif,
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
        .frame(height: 6)
        .compositingGroup()
    }
}

private struct ShareBrandMark: View {
    let model: ShareCardRenderModel
    let alignment: Alignment

    var body: some View {
        if model.prefs.brand != .off {
            Text(model.prefs.brand == .zh ? "书坞" : "BOOKDOCK")
                .font(.system(size: 10, weight: .medium, design: .monospaced))
                .tracking(2.4)
                .foregroundStyle(model.palette.watermark.opacity(0.75))
                .frame(maxWidth: .infinity, alignment: alignment)
        }
    }
}

private struct VerticalTextColumn: View {
    let text: String
    let fontSize: CGFloat
    let weight: Font.Weight
    let design: Font.Design
    let color: Color

    private var columns: [[Character]] {
        let chars = Array(text)
        let maxPerColumn = 11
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
                            .font(.system(size: fontSize, weight: weight, design: design))
                            .foregroundStyle(color)
                    }
                }
            }
        }
    }
}
