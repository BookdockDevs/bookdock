import SwiftUI
import UIKit

/// Renders block-level Markdown (headings, lists, quotes, code fences, tables, rules)
/// with inline formatting and tappable `【n】` citation badges, matching Web's `AiPanel`.
struct AIMarkdownView: View {
    private enum Block: Identifiable {
        case heading(id: Int, level: Int, text: String)
        case paragraph(id: Int, lines: [String])
        case list(id: Int, ordered: Bool, start: Int, items: [String])
        case blockquote(id: Int, lines: [String])
        case code(id: Int, language: String, text: String)
        case table(id: Int, header: [String], rows: [[String]])
        case rule(id: Int)

        var id: Int {
            switch self {
            case .heading(let id, _, _),
                 .paragraph(let id, _),
                 .list(let id, _, _, _),
                 .blockquote(let id, _),
                 .code(let id, _, _),
                 .table(let id, _, _),
                 .rule(let id):
                return id
            }
        }
    }

    let content: String
    var citations: [InstanceAICitation] = []
    var onCitationTap: ((InstanceAICitation) -> Void)? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(parseBlocks(content)) { block in
                switch block {
                case .heading(_, let level, let text):
                    inlineText(text)
                        .font(level == 1 ? .headline : (level == 2 ? .subheadline.weight(.semibold) : .subheadline.weight(.medium)))
                        .foregroundStyle(.primary)
                        .padding(.top, level == 1 ? 4 : 2)

                case .paragraph(_, let lines):
                    inlineText(lines.joined(separator: "\n"))
                        .font(.subheadline)
                        .foregroundStyle(.primary)
                        .lineSpacing(3)

                case .list(_, let ordered, let start, let items):
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(Array(items.enumerated()), id: \.offset) { offset, item in
                            HStack(alignment: .firstTextBaseline, spacing: 6) {
                                Text(ordered ? "\(start + offset)." : "•")
                                    .font(.subheadline.monospacedDigit())
                                    .foregroundStyle(.secondary)
                                    .frame(minWidth: ordered ? 18 : 10, alignment: .trailing)
                                inlineText(item)
                                    .font(.subheadline)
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
                            .font(.subheadline)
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

                case .rule:
                    Divider()
                        .padding(.vertical, 2)
                }
            }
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

            if trimmed.hasPrefix("#") {
                let level = trimmed.prefix(while: { $0 == "#" }).count
                if level >= 1 && level <= 3 {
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
                    || parseListMarker(candidateTrimmed) != nil {
                    break
                }
                if candidateTrimmed.hasPrefix("#") {
                    let level = candidateTrimmed.prefix(while: { $0 == "#" }).count
                    let rest = candidateTrimmed.dropFirst(level)
                    if (1...3).contains(level), rest.first == " " || rest.first == "\t" {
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
        if (trimmed.hasPrefix("- ") || trimmed.hasPrefix("* ") || trimmed.hasPrefix("+ ")) {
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
}
