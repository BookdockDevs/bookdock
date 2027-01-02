import Foundation

nonisolated struct ArchiveDateScope: Hashable {
    var from: String? = nil
    var to: String? = nil
    var timezone: TimeZone = .current

    var isBounded: Bool { from != nil || to != nil }

    var queryItems: [URLQueryItem] {
        var items = [URLQueryItem(name: "timezone", value: timezone.identifier)]
        if let from { items.append(URLQueryItem(name: "from", value: from)) }
        if let to { items.append(URLQueryItem(name: "to", value: to)) }
        return items
    }

    func contains(day: String) -> Bool {
        (from.map { day >= $0 } ?? true) && (to.map { day <= $0 } ?? true)
    }

    func contains(timestamp: Int?) -> Bool {
        guard isBounded else { return true }
        guard let timestamp else { return false }
        return contains(day: ReaderTime.dateString(timestamp, in: timezone))
    }

    @MainActor
    func dailyTotals(_ sessions: [ReaderTime]) -> [String: Int] {
        ReaderTime.dailyTotals(sessions).filter { contains(day: $0.key) }
    }
}

nonisolated enum ArchiveRecordKind: String, CaseIterable, Identifiable {
    case highlight, idea, bookmark, review

    var id: String { rawValue }

    var label: String {
        switch self {
        case .highlight: return bookDockText("划线")
        case .idea: return bookDockText("想法")
        case .bookmark: return bookDockText("书签")
        case .review: return bookDockText("书评")
        }
    }

    init(_ type: ReaderMarkType) {
        switch type {
        case .highlight: self = .highlight
        case .note: self = .idea
        case .bookmark: self = .bookmark
        }
    }

    @MainActor
    func count(in entry: ArchiveBookEntry) -> Int {
        switch self {
        case .highlight: return entry.highlights
        case .idea: return entry.ideas
        case .bookmark: return entry.bookmarks
        case .review: return entry.reviews
        }
    }
}

nonisolated enum ArchiveBookSort: String, CaseIterable, Identifiable {
    case recent, earliest, most, fewest
    case duration = "reading-time"
    case durationAscending = "reading-time-asc"
    case title = "title-asc"
    case titleDescending = "title-desc"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .recent: return bookDockText("记录时间（新到旧）")
        case .earliest: return bookDockText("记录时间（旧到新）")
        case .most: return bookDockText("笔记数（多到少）")
        case .fewest: return bookDockText("笔记数（少到多）")
        case .duration: return bookDockText("阅读时长（长到短）")
        case .durationAscending: return bookDockText("阅读时长（短到长）")
        case .title: return bookDockText("书名（升序）")
        case .titleDescending: return bookDockText("书名（降序）")
        }
    }
}

nonisolated struct ArchiveBookQuery: Hashable {
    var scope = ArchiveDateScope()
    var search = ""
    var kinds: Set<ArchiveRecordKind> = []
    var statuses: Set<ReaderReadStatus> = []
    var tag: String? = nil
    var sort: ArchiveBookSort = .recent

    var trimmedSearch: String { String(search.trimmingCharacters(in: .whitespacesAndNewlines).prefix(200)) }

    var queryItems: [URLQueryItem] {
        var items = scope.queryItems + [URLQueryItem(name: "sort", value: sort.rawValue)]
        if !trimmedSearch.isEmpty { items.append(URLQueryItem(name: "search", value: trimmedSearch)) }
        if !kinds.isEmpty { items.append(URLQueryItem(name: "type", value: kinds.map(\.rawValue).sorted().joined(separator: ","))) }
        if !statuses.isEmpty { items.append(URLQueryItem(name: "readStatus", value: statuses.map(\.rawValue).sorted().joined(separator: ","))) }
        if let tag { items.append(URLQueryItem(name: "tag", value: tag)) }
        return items
    }

    @MainActor
    func count(_ entry: ArchiveBookEntry) -> Int {
        let included = kinds.isEmpty ? ArchiveRecordKind.allCases : Array(kinds)
        return included.reduce(0) { $0 + $1.count(in: entry) }
    }

    @MainActor
    func precedes(_ lhs: ArchiveBookEntry, _ rhs: ArchiveBookEntry) -> Bool {
        let title = lhs.title.compare(rhs.title, locale: Locale(identifier: "zh"))
        switch sort {
        case .recent:
            if lhs.lastRecordAt != rhs.lastRecordAt {
                return (lhs.lastRecordAt ?? Int.min) > (rhs.lastRecordAt ?? Int.min)
            }
        case .earliest:
            if lhs.firstRecordAt != rhs.firstRecordAt {
                return (lhs.firstRecordAt ?? Int.max) < (rhs.firstRecordAt ?? Int.max)
            }
        case .most, .fewest:
            if count(lhs) != count(rhs) {
                return sort == .most ? count(lhs) > count(rhs) : count(lhs) < count(rhs)
            }
        case .duration, .durationAscending:
            if lhs.rankedDuration != rhs.rankedDuration {
                return sort == .duration ? lhs.rankedDuration > rhs.rankedDuration : lhs.rankedDuration < rhs.rankedDuration
            }
            if count(lhs) != count(rhs) {
                return sort == .duration ? count(lhs) > count(rhs) : count(lhs) < count(rhs)
            }
        case .title, .titleDescending:
            break
        }
        if lhs.missingTitle != rhs.missingTitle { return !lhs.missingTitle }
        if title != .orderedSame {
            return sort == .titleDescending ? title == .orderedDescending : title == .orderedAscending
        }
        return lhs.id < rhs.id
    }
}

nonisolated struct ArchiveChapter: Decodable, Sendable {
    let title: String
    let href: String?
    let level: Int?
    let startOffset: Int?
    let endOffset: Int?
    let wordCount: Int?

    init(
        title: String,
        href: String?,
        level: Int? = nil,
        startOffset: Int? = nil,
        endOffset: Int? = nil,
        wordCount: Int? = nil
    ) {
        self.title = title
        self.href = href
        self.level = level
        self.startOffset = startOffset
        self.endOffset = endOffset
        self.wordCount = wordCount
    }
}

nonisolated struct ChapterProgressRange: Identifiable, Sendable {
    let index: Int
    let title: String
    let depth: Int
    let startPct: Double
    let endPct: Double

    var id: Int { index }

    static func build(from chapters: [ArchiveChapter]) -> [ChapterProgressRange]? {
        guard !chapters.isEmpty else { return nil }
        let depths = computeDepths(chapters)

        let hasOffsets = chapters.allSatisfy { $0.startOffset != nil && $0.endOffset != nil }
        if hasOffsets {
            let totalOffset = chapters.compactMap(\.endOffset).max() ?? 0
            let hasSpan = chapters.contains { ($0.endOffset ?? 0) > ($0.startOffset ?? 0) }
            if totalOffset > 0 && hasSpan {
                return chapters.enumerated().map { index, ch in
                    let start = min(max(ch.startOffset ?? 0, 0), totalOffset)
                    let end = min(max(ch.endOffset ?? start, start), totalOffset)
                    return ChapterProgressRange(
                        index: index,
                        title: ch.title,
                        depth: depths[index],
                        startPct: Double(start) / Double(totalOffset) * 100.0,
                        endPct: Double(end) / Double(totalOffset) * 100.0
                    )
                }
            }
        }

        let counts = chapters.map { max($0.wordCount ?? 0, 0) }
        let totalWords = counts.reduce(0, +)
        guard totalWords > 0 else { return nil }
        var acc = 0
        return chapters.enumerated().map { index, ch in
            let startPct = Double(acc) / Double(totalWords) * 100.0
            acc += counts[index]
            let endPct = Double(acc) / Double(totalWords) * 100.0
            return ChapterProgressRange(
                index: index,
                title: ch.title,
                depth: depths[index],
                startPct: startPct,
                endPct: endPct
            )
        }
    }

    static func chapterIndex(at percent: Double, in ranges: [ChapterProgressRange]?) -> Int? {
        guard let ranges, !ranges.isEmpty, percent.isFinite else { return nil }
        let pct = min(max(percent, 0.0), 100.0)
        for range in ranges where pct >= range.startPct && pct < range.endPct {
            return range.index
        }
        return ranges.last?.index
    }

    private static func computeDepths(_ chapters: [ArchiveChapter]) -> [Int] {
        var depths = Array(repeating: 0, count: chapters.count)
        var stack: [Int] = []
        for index in chapters.indices {
            let level = chapters[index].level ?? 1
            while let last = stack.last, (chapters[last].level ?? 1) >= level {
                stack.removeLast()
            }
            depths[index] = stack.last.map { depths[$0] + 1 } ?? 0
            stack.append(index)
        }
        return depths
    }
}

struct ArchiveNoteChapter: Identifiable {
    let id: String
    let title: String
    let items: [ArchiveMarkItem]
    private let tocIndex: Int?
    private let sourceIndex: Int?

    static func groups(_ marks: [ArchiveMarkItem], chapters: [ArchiveChapter], reversed: Bool) -> [Self] {
        var order: [String: Int] = [:]
        var baseHrefCounts: [String: Int] = [:]
        var baseHrefFirstIndex: [String: Int] = [:]
        var canonicalTitleByIndex: [Int: String] = [:]
        for (index, chapter) in chapters.enumerated() {
            let trimmedTitle = chapter.title.trimmingCharacters(in: .whitespacesAndNewlines)
            canonicalTitleByIndex[index] = trimmedTitle
            if let href = chapter.href?.trimmingCharacters(in: .whitespacesAndNewlines), !href.isEmpty {
                let baseHref = href.split(separator: "#", maxSplits: 1).first.map(String.init) ?? href
                if order["href:" + href] == nil { order["href:" + href] = index }
                baseHrefCounts[baseHref, default: 0] += 1
                if baseHrefFirstIndex[baseHref] == nil { baseHrefFirstIndex[baseHref] = index }
            }
            if !trimmedTitle.isEmpty, order["title:" + trimmedTitle] == nil {
                order["title:" + trimmedTitle] = index
            }
        }
        let grouped = Dictionary(grouping: marks) { mark -> String in
            let trimmedTitle = mark.chapter?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let rawHref = mark.chapterHref?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !rawHref.isEmpty, let tocIndex = order["href:" + rawHref] {
                return "toc:\(tocIndex)"
            }
            if !trimmedTitle.isEmpty, let tocIndex = order["title:" + trimmedTitle] {
                return "toc:\(tocIndex)"
            }
            if !rawHref.isEmpty {
                let baseHref = rawHref.split(separator: "#", maxSplits: 1).first.map(String.init) ?? rawHref
                if baseHrefCounts[baseHref] == 1, let tocIndex = baseHrefFirstIndex[baseHref] {
                    return "toc:\(tocIndex)"
                }
            }
            if !trimmedTitle.isEmpty {
                return "title:" + trimmedTitle
            }
            if !rawHref.isEmpty {
                return "href:" + rawHref
            }
            return "title:"
        }
        let result: [Self] = grouped.map { id, items in
            let resolvedTocIndex: Int? = {
                if id.hasPrefix("toc:"), let idx = Int(id.dropFirst(4)) { return idx }
                return order[id]
            }()
            let fallbackTitle = items.compactMap { $0.chapter?.trimmingCharacters(in: .whitespacesAndNewlines) }
                .first { !$0.isEmpty } ?? bookDockText("未分章节")
            let title = resolvedTocIndex.flatMap { canonicalTitleByIndex[$0] }.flatMap { $0.isEmpty ? nil : $0 } ?? fallbackTitle
            let positioned = items.map { mark in (mark, Position(mark.cfiRange ?? mark.cfiAnchor)) }
            let ordered = positioned.sorted { lhs, rhs in
                let comparison = compare(lhs.0, lhs.1, rhs.0, rhs.1)
                return reversed ? comparison == .orderedDescending : comparison == .orderedAscending
            }
            return Self(
                id: id, title: title, items: ordered.map { $0.0 },
                tocIndex: resolvedTocIndex,
                sourceIndex: items.compactMap(\.importChapterIndex).min() ?? positioned.compactMap { $0.1.spine }.min()
            )
        }
        return result.sorted { lhs, rhs in
            for (left, right) in [(lhs.tocIndex, rhs.tocIndex), (lhs.sourceIndex, rhs.sourceIndex)] {
                switch (left, right) {
                case let (a?, b?) where a != b: return reversed ? a > b : a < b
                case (nil, .some): return false
                case (.some, nil): return true
                default: break
                }
            }
            let comparison = lhs.id.localizedStandardCompare(rhs.id)
            return reversed ? comparison == .orderedDescending : comparison == .orderedAscending
        }
    }

    private static func compare(_ lhs: ArchiveMarkItem, _ a: Position, _ rhs: ArchiveMarkItem, _ b: Position) -> ComparisonResult {
        if a.start != b.start { return a.start.lexicographicallyPrecedes(b.start) ? .orderedAscending : .orderedDescending }
        if a.end != b.end { return a.end.lexicographicallyPrecedes(b.end) ? .orderedAscending : .orderedDescending }
        if let left = lhs.importLocator.flatMap(Double.init), let right = rhs.importLocator.flatMap(Double.init), left != right {
            return left < right ? .orderedAscending : .orderedDescending
        }
        let left = (lhs.createdAt ?? 0, lhs.id)
        let right = (rhs.createdAt ?? 0, rhs.id)
        if left == right { return .orderedSame }
        return left < right ? .orderedAscending : .orderedDescending
    }

    private struct Position {
        let start: [Double]
        let end: [Double]
        var spine: Int? {
            guard start.count >= 2, start[0] == 6, let index = Int(exactly: start[1]), index > 0 else { return nil }
            return index / 2
        }

        init(_ value: String?) {
            guard let value, value.hasPrefix("epubcfi("), value.hasSuffix(")") else {
                start = []
                end = []
                return
            }
            let parts = value.dropFirst(8).dropLast()
                .replacingOccurrences(of: #"\[(?:\^.|[^\]])*\]"#, with: "", options: .regularExpression)
                .split(separator: ",", omittingEmptySubsequences: false)
            let first = parts.first.map(String.init) ?? ""
            let last = parts.last.map(String.init) ?? ""
            let startPoint = parts.count >= 3 ? first + parts[1] : first
            let endPoint = parts.count >= 3 ? first + last : last
            start = Self.steps(startPoint)
            end = Self.steps(endPoint)
        }

        private static func steps(_ value: String) -> [Double] {
            value.split { !$0.isNumber && $0 != "." }.compactMap { Double($0) }
        }
    }
}
