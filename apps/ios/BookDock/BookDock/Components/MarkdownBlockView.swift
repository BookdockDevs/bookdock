import SwiftUI
import UIKit

@MainActor
final class ContentFileImageCache {
    static let shared = ContentFileImageCache()
    private let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        cache.countLimit = 40
        cache.totalCostLimit = 32 * 1024 * 1024
        return cache
    }()

    func key(id: String, account: ServerAccount) -> String {
        "cfile:" + ReadingContent.hash([account.instance.absoluteString, account.id, id])
    }

    func image(for key: String) -> UIImage? {
        cache.object(forKey: key as NSString)
    }

    func store(_ image: UIImage, for key: String) {
        let cost = Int(image.size.width * image.size.height * image.scale * image.scale * 4)
        cache.setObject(image, forKey: key as NSString, cost: max(cost, 1))
    }
}

/// Renders block-level Markdown (H1–H6, lists, quotes, code fences, tables, rules,
/// and managed `/api/v1/content-files/cfile_...` image blocks) with inline formatting
/// and optional AI `【n】` citation badges.
struct MarkdownBlockView: View {
    private enum Block: Identifiable {
        case heading(id: Int, level: Int, text: String)
        case paragraph(id: Int, lines: [String])
        case list(id: Int, ordered: Bool, start: Int, items: [String])
        case blockquote(id: Int, lines: [String])
        case code(id: Int, language: String, text: String)
        case table(id: Int, header: [String], rows: [[String]])
        case image(id: Int, fileID: String, alt: String)
        case rule(id: Int)

        var id: Int {
            switch self {
            case .heading(let id, _, _),
                 .paragraph(let id, _),
                 .list(let id, _, _, _),
                 .blockquote(let id, _),
                 .code(let id, _, _),
                 .table(let id, _, _),
                 .image(let id, _, _),
                 .rule(let id):
                return id
            }
        }
    }

    let content: String
    var bodyFont: Font = .subheadline
    var server: BookDockServer? = nil
    var citations: [InstanceAICitation] = []
    var onCitationTap: ((InstanceAICitation) -> Void)? = nil

    private struct MarkdownLightboxImage: Identifiable {
        let id: String
        let image: UIImage
    }

    @State private var lightboxImage: MarkdownLightboxImage?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(parseBlocks(content)) { block in
                switch block {
                case .heading(_, let level, let text):
                    inlineText(text)
                        .font(headingFont(for: level))
                        .foregroundStyle(.primary)
                        .padding(.top, level <= 2 ? 4 : 2)

                case .paragraph(_, let lines):
                    inlineText(lines.joined(separator: "\n"))
                        .font(bodyFont)
                        .foregroundStyle(.primary)
                        .lineSpacing(4)

                case .list(_, let ordered, let start, let items):
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(Array(items.enumerated()), id: \.offset) { offset, item in
                            HStack(alignment: .firstTextBaseline, spacing: 6) {
                                Text(ordered ? "\(start + offset)." : "•")
                                    .font(bodyFont.monospacedDigit())
                                    .foregroundStyle(.secondary)
                                    .frame(minWidth: ordered ? 18 : 10, alignment: .trailing)
                                inlineText(item)
                                    .font(bodyFont)
                                    .foregroundStyle(.primary)
                                    .lineSpacing(3)
                            }
                        }
                    }

                case .blockquote(_, let lines):
                    HStack(alignment: .top, spacing: 8) {
                        RoundedRectangle(cornerRadius: 1.5)
                            .fill(Color.secondary.opacity(0.45))
                            .frame(width: 3)
                        inlineText(lines.joined(separator: "\n"))
                            .font(bodyFont)
                            .foregroundStyle(.secondary)
                            .lineSpacing(3)
                    }
                    .padding(.vertical, 2)

                case .code(_, let language, let code):
                    VStack(alignment: .leading, spacing: 0) {
                        HStack {
                            Text(language.isEmpty ? "code" : language)
                                .font(.caption2.monospaced())
                                .foregroundStyle(.secondary)
                            Spacer()
                            Button {
                                UIPasteboard.general.string = code
                            } label: {
                                Image(systemName: "doc.on.doc")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(bookDockText("复制代码"))
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(Color(.tertiarySystemFill))

                        ScrollView(.horizontal, showsIndicators: false) {
                            Text(code)
                                .font(.caption.monospaced())
                                .foregroundStyle(.primary)
                                .textSelection(.enabled)
                                .padding(10)
                        }
                    }
                    .background(Color(.secondarySystemFill), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                    )

                case .table(_, let header, let rows):
                    ScrollView(.horizontal, showsIndicators: false) {
                        Grid(alignment: .leading, horizontalSpacing: 0, verticalSpacing: 0) {
                            GridRow {
                                ForEach(Array(header.enumerated()), id: \.offset) { _, cell in
                                    inlineText(cell)
                                        .font(.caption.weight(.semibold))
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 7)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                        .background(Color(.tertiarySystemFill))
                                }
                            }
                            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                                Divider()
                                GridRow {
                                    ForEach(Array(header.indices), id: \.self) { col in
                                        inlineText(col < row.count ? row[col] : "")
                                            .font(.caption)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 6)
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                    }
                                }
                            }
                        }
                        .overlay(
                            RoundedRectangle(cornerRadius: 8, style: .continuous)
                                .strokeBorder(Color.primary.opacity(0.12), lineWidth: 0.5)
                        )
                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    }

                case .image(_, let fileID, let alt):
                    ManagedMarkdownImageView(fileID: fileID, alt: alt, server: server) { image in
                        lightboxImage = MarkdownLightboxImage(id: fileID, image: image)
                    }

                case .rule:
                    Divider()
                        .padding(.vertical, 2)
                }
            }
        }
        .fullScreenCover(item: $lightboxImage) { item in
            ContentImageLightboxView(image: item.image)
        }
        .environment(\.openURL, OpenURLAction { url in
            if url.scheme == "bookdock-cite",
               let indexStr = url.host,
               let number = Int(indexStr),
               citations.indices.contains(number - 1),
               let onCitationTap {
                onCitationTap(citations[number - 1])
                return .handled
            }
            return .systemAction
        })
    }

    private func headingFont(for level: Int) -> Font {
        switch level {
        case 1: return .title3.weight(.bold)
        case 2: return .headline.weight(.semibold)
        case 3: return .subheadline.weight(.semibold)
        default: return .subheadline.weight(.medium)
        }
    }

    private func inlineText(_ text: String) -> Text {
        if citations.isEmpty || !text.contains("【") {
            if let attributed = try? AttributedString(
                markdown: text,
                options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)
            ) {
                return Text(attributed)
            }
            return Text(text)
        }
        return Text(buildCitationAttributedString(text))
    }

    private func buildCitationAttributedString(_ text: String) -> AttributedString {
        var result = AttributedString()
        let pattern = try? NSRegularExpression(pattern: "【(\\d+)】")
        let nsText = text as NSString
        let matches = pattern?.matches(in: text, range: NSRange(location: 0, length: nsText.length)) ?? []
        var cursor = 0
        for match in matches {
            if match.range.location > cursor {
                let chunk = nsText.substring(with: NSRange(location: cursor, length: match.range.location - cursor))
                if let parsed = try? AttributedString(markdown: chunk, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)) {
                    result.append(parsed)
                } else {
                    result.append(AttributedString(chunk))
                }
            }
            let numStr = nsText.substring(with: match.range(at: 1))
            if let num = Int(numStr), citations.indices.contains(num - 1),
               let url = URL(string: "bookdock-cite://\(num)") {
                var badge = AttributedString("[\(num)]")
                badge.link = url
                badge.font = .caption2.weight(.medium)
                result.append(badge)
            }
            cursor = match.range.location + match.range.length
        }
        if cursor < nsText.length {
            let tail = nsText.substring(from: cursor)
            if let parsed = try? AttributedString(markdown: tail, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)) {
                result.append(parsed)
            } else {
                result.append(AttributedString(tail))
            }
        }
        return result
    }

    // MARK: - Block Parsing

    private static let managedImageRegex = try? NSRegularExpression(
        pattern: #"^!\[([^\]]*)\]\(<?/api/v1/content-files/(cfile_[A-Za-z0-9_-]{21})>?(?:[ \t]+["'][^\n]*?["'])?\)$"#
    )

    private func parseManagedImage(_ trimmed: String) -> (fileID: String, alt: String)? {
        guard let regex = Self.managedImageRegex else { return nil }
        let ns = trimmed as NSString
        guard let match = regex.firstMatch(in: trimmed, range: NSRange(location: 0, length: ns.length)) else {
            return nil
        }
        let alt = ns.substring(with: match.range(at: 1))
        let fileID = ns.substring(with: match.range(at: 2))
        return (fileID, alt)
    }

    private func parseBlocks(_ raw: String) -> [Block] {
        let lines = raw.replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .components(separatedBy: "\n")
        var blocks: [Block] = []
        var index = 0
        var nextID = 0

        func makeID() -> Int {
            defer { nextID += 1 }
            return nextID
        }

        while index < lines.count {
            let line = lines[index]
            let trimmed = line.trimmingCharacters(in: .whitespaces)
            if trimmed.isEmpty {
                index += 1
                continue
            }

            if trimmed.hasPrefix("```") || trimmed.hasPrefix("~~~") {
                let fenceChar = trimmed.first!
                let fenceCount = trimmed.prefix(while: { $0 == fenceChar }).count
                if fenceCount >= 3 {
                    let language = String(trimmed.dropFirst(fenceCount)).trimmingCharacters(in: .whitespaces)
                    let closingPrefix = String(repeating: fenceChar, count: fenceCount)
                    var codeLines: [String] = []
                    index += 1
                    while index < lines.count {
                        let candidate = lines[index].trimmingCharacters(in: .whitespaces)
                        if candidate.hasPrefix(closingPrefix) {
                            index += 1
                            break
                        }
                        codeLines.append(lines[index])
                        index += 1
                    }
                    blocks.append(.code(id: makeID(), language: language, text: codeLines.joined(separator: "\n")))
                    continue
                }
            }

            if let image = parseManagedImage(trimmed) {
                blocks.append(.image(id: makeID(), fileID: image.fileID, alt: image.alt))
                index += 1
                continue
            }

            if trimmed.hasPrefix("#") {
                let level = trimmed.prefix(while: { $0 == "#" }).count
                if (1...6).contains(level) {
                    let rest = trimmed.dropFirst(level)
                    if rest.first == " " || rest.first == "\t" {
                        let heading = rest.trimmingCharacters(in: .whitespaces)
                        blocks.append(.heading(id: makeID(), level: level, text: heading))
                        index += 1
                        continue
                    }
                }
            }

            if isHorizontalRule(trimmed) {
                blocks.append(.rule(id: makeID()))
                index += 1
                continue
            }

            if trimmed.hasPrefix(">") {
                var quoteLines: [String] = []
                while index < lines.count {
                    let candidate = lines[index].trimmingCharacters(in: .whitespaces)
                    guard candidate.hasPrefix(">") else { break }
                    var stripped = String(candidate.dropFirst())
                    if stripped.hasPrefix(" ") { stripped.removeFirst() }
                    quoteLines.append(stripped)
                    index += 1
                }
                blocks.append(.blockquote(id: makeID(), lines: quoteLines))
                continue
            }

            if trimmed.contains("|"), index + 1 < lines.count, isTableSeparator(lines[index + 1]) {
                let header = splitTableRow(trimmed)
                index += 2
                var rows: [[String]] = []
                while index < lines.count {
                    let candidate = lines[index].trimmingCharacters(in: .whitespaces)
                    guard !candidate.isEmpty, candidate.contains("|") else { break }
                    rows.append(splitTableRow(candidate))
                    index += 1
                }
                blocks.append(.table(id: makeID(), header: header, rows: rows))
                continue
            }

            if let listStart = parseListMarker(trimmed) {
                let ordered = listStart.ordered
                let startNumber = listStart.number
                var items: [String] = []
                while index < lines.count {
                    let candidate = lines[index].trimmingCharacters(in: .whitespaces)
                    guard let marker = parseListMarker(candidate), marker.ordered == ordered else { break }
                    items.append(marker.text)
                    index += 1
                }
                blocks.append(.list(id: makeID(), ordered: ordered, start: startNumber, items: items))
                continue
            }

            var paragraphLines: [String] = []
            while index < lines.count {
                let candidate = lines[index]
                let candidateTrimmed = candidate.trimmingCharacters(in: .whitespaces)
                if candidateTrimmed.isEmpty
                    || candidateTrimmed.hasPrefix("```")
                    || candidateTrimmed.hasPrefix("~~~")
                    || candidateTrimmed.hasPrefix(">")
                    || isHorizontalRule(candidateTrimmed)
                    || parseManagedImage(candidateTrimmed) != nil
                    || parseListMarker(candidateTrimmed) != nil {
                    break
                }
                if candidateTrimmed.hasPrefix("#") {
                    let level = candidateTrimmed.prefix(while: { $0 == "#" }).count
                    let rest = candidateTrimmed.dropFirst(level)
                    if (1...6).contains(level), rest.first == " " || rest.first == "\t" {
                        break
                    }
                }
                paragraphLines.append(candidate)
                index += 1
            }
            if !paragraphLines.isEmpty {
                blocks.append(.paragraph(id: makeID(), lines: paragraphLines))
            } else {
                index += 1
            }
        }

        return blocks
    }

    private func isHorizontalRule(_ trimmed: String) -> Bool {
        let stripped = trimmed.filter { !$0.isWhitespace }
        guard stripped.count >= 3 else { return false }
        return stripped.allSatisfy { $0 == "-" } || stripped.allSatisfy { $0 == "*" } || stripped.allSatisfy { $0 == "_" }
    }

    private func isTableSeparator(_ line: String) -> Bool {
        let trimmed = line.trimmingCharacters(in: .whitespaces)
        guard trimmed.contains("-") else { return false }
        return trimmed.allSatisfy { $0 == "|" || $0 == "-" || $0 == ":" || $0.isWhitespace }
    }

    private func splitTableRow(_ line: String) -> [String] {
        var trimmed = line.trimmingCharacters(in: .whitespaces)
        if trimmed.hasPrefix("|") { trimmed.removeFirst() }
        if trimmed.hasSuffix("|") { trimmed.removeLast() }
        return trimmed.components(separatedBy: "|").map { $0.trimmingCharacters(in: .whitespaces) }
    }

    private func parseListMarker(_ trimmed: String) -> (ordered: Bool, number: Int, text: String)? {
        if trimmed.hasPrefix("- ") || trimmed.hasPrefix("* ") || trimmed.hasPrefix("+ ") {
            return (false, 1, String(trimmed.dropFirst(2)))
        }
        let digits = trimmed.prefix(while: { $0.isNumber })
        if !digits.isEmpty, let number = Int(digits) {
            let rest = trimmed.dropFirst(digits.count)
            if rest.hasPrefix(". ") || rest.hasPrefix(") ") {
                return (true, number, String(rest.dropFirst(2)))
            }
        }
        return nil
    }

    /// Extracts clean plain text for review card excerpts, stripping Markdown markers and image tags.
    static func plainTextExcerpt(_ raw: String, format: ReviewBodyFormat, maxLength: Int = 220) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        let plain: String
        if format == .plain {
            plain = trimmed
        } else {
            var text = trimmed
            text = text.replacingOccurrences(of: #"!\[[^\]]*\]\([^)]+\)"#, with: bookDockText("[图片]"), options: .regularExpression)
            text = text.replacingOccurrences(of: #"\[([^\]]+)\]\([^)]+\)"#, with: "$1", options: .regularExpression)
            text = text.replacingOccurrences(of: #"^#{1,6}\s+"#, with: "", options: .regularExpression)
            text = text.replacingOccurrences(of: #"\n#{1,6}\s+"#, with: "\n", options: .regularExpression)
            text = text.replacingOccurrences(of: #"^>\s?"#, with: "", options: .regularExpression)
            text = text.replacingOccurrences(of: #"\n>\s?"#, with: "\n", options: .regularExpression)
            text = text.replacingOccurrences(of: #"[*_~`]"#, with: "", options: .regularExpression)
            text = text.replacingOccurrences(of: #"\n{3,}"#, with: "\n\n", options: .regularExpression)
            plain = text.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        guard plain.count > maxLength else { return plain }
        return String(plain.prefix(maxLength)) + "…"
    }
}

private struct ManagedMarkdownImageView: View {
    let fileID: String
    let alt: String
    let server: BookDockServer?
    let onTap: (UIImage) -> Void

    @State private var image: UIImage?
    @State private var failed = false
    @State private var loading = false
    @State private var retryToken = 0

    private var cacheKey: String? {
        guard let account = server?.account else { return nil }
        return ContentFileImageCache.shared.key(id: fileID, account: account)
    }

    private var displayedImage: UIImage? {
        if let image { return image }
        guard let cacheKey else { return nil }
        return ContentFileImageCache.shared.image(for: cacheKey)
    }

    var body: some View {
        Group {
            if let displayedImage {
                Button {
                    onTap(displayedImage)
                } label: {
                    Image(uiImage: displayedImage)
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: .infinity, maxHeight: 320, alignment: .leading)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .buttonStyle(.plain)
            } else if failed {
                HStack(spacing: 8) {
                    Image(systemName: "photo.badge.exclamationmark")
                        .foregroundStyle(.secondary)
                    Text(alt.isEmpty ? bookDockText("图片加载失败") : alt)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Spacer()
                    Button(bookDockText("重试")) {
                        failed = false
                        retryToken += 1
                    }
                    .font(.caption.weight(.medium))
                }
                .padding(12)
                .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            } else {
                ZStack {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(Color(.tertiarySystemFill))
                        .frame(height: 140)
                    ProgressView()
                }
            }
        }
        .task(id: "\(fileID)-\(retryToken)") {
            guard displayedImage == nil, let server, !loading else { return }
            loading = true
            defer { loading = false }
            do {
                let data = try await server.contentImageData(id: fileID)
                guard !Task.isCancelled, let decoded = UIImage(data: data) else {
                    failed = true
                    return
                }
                if let cacheKey {
                    ContentFileImageCache.shared.store(decoded, for: cacheKey)
                }
                image = decoded
                failed = false
            } catch {
                guard !Task.isCancelled else { return }
                failed = true
            }
        }
    }
}
