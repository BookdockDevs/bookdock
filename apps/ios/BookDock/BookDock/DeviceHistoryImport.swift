import CoreFoundation
import Foundation

enum DeviceHistoryImport {
    struct UndatedTime: Codable, Equatable {
        let seconds: Int
        let lastReadAt: Int?
    }

    struct Entry: Codable, Identifiable, Equatable {
        let id: String
        let title: String
        var author: String? = nil
        var marks: [ReaderMark] = []
        var time: [String: UndatedTime] = [:]

        var durationSeconds: Int { time.values.reduce(0) { $0 + $1.seconds } }
        var lastActivityAt: Int? {
            (marks.compactMap(\.createdAt) + time.values.compactMap(\.lastReadAt)).max()
        }

        var records: ReaderDeviceRecords { ReaderDeviceRecords(marks: marks) }
    }

    struct Preview {
        let entries: [Entry]
        let skipped: Int
    }

    static func previewLegado(_ file: URL) async throws -> Preview {
        try await ThemePackageBridge.readLegado(file)
    }

    static func preview(directory: URL) throws -> Preview {
        var skipped = 0
        func rows(_ name: String) throws -> [[String: Any]] {
            let file = directory.appending(component: name)
            let data: Data
            do { data = try Data(contentsOf: file, options: .mappedIfSafe) }
            catch let error as CocoaError where error.code == .fileReadNoSuchFile { return [] }
            guard let values = (try? JSONSerialization.jsonObject(with: data)) as? [Any],
                  values.count <= 200_000 else { throw PublicationError.invalid }
            let result = values.compactMap { $0 as? [String: Any] }
            skipped += values.count - result.count
            return result
        }

        func string(_ value: Any?, limit: Int = 2_000) -> String? {
            guard let value = value as? String, !value.isEmpty else { return nil }
            return String(value.prefix(limit))
        }

        func integer(_ value: Any?) -> Int? {
            guard let value = value as? NSNumber, CFGetTypeID(value) != CFBooleanGetTypeID(),
                  let exact = Int(exactly: value.doubleValue), (0...9_007_199_254_740_991).contains(exact) else { return nil }
            return exact
        }

        func id(_ parts: [String]) -> String { "legado:" + ReadingContent.hash(parts) }

        var entries: [String: Entry] = [:]
        var byTitle: [String: Set<String>] = [:]
        func register(_ title: String, author: String, ambiguous: Bool = false) -> String {
            let key = ambiguous ? id(["unattributed", title]) : id(["book", title, author])
            if entries[key] == nil {
                entries[key] = Entry(id: key, title: title, author: author.isEmpty ? nil : author)
                if !ambiguous { byTitle[title, default: []].insert(key) }
            }
            return key
        }

        for row in try rows("bookshelf.json") {
            guard let title = string(row["name"]) else { skipped += 1; continue }
            _ = register(title, author: string(row["author"]) ?? "")
        }

        var noteIDs: Set<String> = []
        for row in try rows("bookmark.json") {
            guard let timestamp = integer(row["time"]), let title = string(row["bookName"]) else { skipped += 1; continue }
            let key = register(title, author: string(row["bookAuthor"]) ?? "")
            let markID = id(["annotation", key, String(timestamp)])
            guard noteIDs.insert(markID).inserted else { continue }
            let note = string(row["content"], limit: 20_000)
            let text = string(row["bookText"], limit: 20_000) ?? ""
            guard !text.isEmpty || note != nil else { skipped += 1; continue }
            entries[key]?.marks.append(ReaderMark(id: markID, type: note == nil ? .highlight : .note,
                cfiRange: nil, cfiAnchor: nil, text: text, note: note, chapter: string(row["chapterName"], limit: 500),
                style: note == nil ? "highlight" : "underline", color: "yellow",
                revisionId: nil, locationAvailable: false, createdAt: timestamp, updatedAt: timestamp,
                importChapterIndex: integer(row["chapterIndex"])))
        }

        for row in try rows("readRecord.json") {
            guard let title = string(row["bookName"]), let device = string(row["deviceId"]),
                  let milliseconds = integer(row["readTime"]), milliseconds <= 7_200_000_499 else {
                skipped += 1
                continue
            }
            let seconds = (milliseconds + 500) / 1_000
            guard seconds > 0 else { continue }
            let matches = byTitle[title] ?? []
            let attributed = matches.count == 1 ? matches.first : nil
            let key = attributed ?? register(title, author: "", ambiguous: true)
            if matches.count > 1 { skipped += 1 }
            let timeID = id(["duration", device, title])
            let previous = entries[key]?.time[timeID]
            entries[key]?.time[timeID] = UndatedTime(seconds: max(previous?.seconds ?? 0, seconds),
                lastReadAt: [previous?.lastReadAt, integer(row["lastRead"])].compactMap { $0 }.filter { $0 > 0 }.max())
        }
        return Preview(entries: sorted(entries.values.filter { !$0.marks.isEmpty || !$0.time.isEmpty }), skipped: skipped)
    }

    private static let file = URL.applicationSupportDirectory.appending(path: "ReadingImports/legado.json")

    static func entries() throws -> [Entry] {
        do { return try JSONDecoder().decode([Entry].self, from: Data(contentsOf: file)) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile { return [] }
    }

    @discardableResult
    static func apply(_ preview: Preview, selectedIDs: Set<String>, scope: ArchiveScope) throws -> Int {
        try Task.checkCancellation()
        guard selectedIDs.isSubset(of: Set(preview.entries.map(\.id))) else { throw ReaderServiceError.invalidInput }
        var saved = Dictionary(uniqueKeysWithValues: try entries().map { ($0.id, $0) })
        var timeOwners = Dictionary(saved.values.flatMap { entry in entry.time.keys.map { ($0, entry.id) } },
                                    uniquingKeysWith: { first, _ in first })
        var changes = 0
        for proposed in preview.entries where selectedIDs.contains(proposed.id) {
            let original = saved[proposed.id]
            var current = original ?? Entry(id: proposed.id, title: proposed.title, author: proposed.author)
            if scope != .time {
                var marks = Dictionary(uniqueKeysWithValues: current.marks.map { ($0.id, $0) })
                for mark in proposed.marks where marks[mark.id] == nil { marks[mark.id] = mark }
                current.marks = marks.values.sorted { ($0.createdAt ?? 0, $0.id) > ($1.createdAt ?? 0, $1.id) }
            }
            if scope != .notes {
                for (id, time) in proposed.time {
                    // A backup is a cumulative snapshot per source device, never an additional session.
                    let priorOwner = timeOwners.updateValue(proposed.id, forKey: id)
                    let previous = priorOwner.flatMap { saved[$0]?.time[id] }
                    if let key = priorOwner, key != proposed.id, let old = saved[key] {
                        var remaining = old
                        remaining.time.removeValue(forKey: id)
                        saved[key] = remaining.marks.isEmpty && remaining.time.isEmpty ? nil : remaining
                    }
                    current.time[id] = UndatedTime(seconds: max(previous?.seconds ?? 0, time.seconds),
                        lastReadAt: [previous?.lastReadAt, time.lastReadAt].compactMap { $0 }.max())
                }
            }
            if current != original, !current.marks.isEmpty || !current.time.isEmpty {
                saved[proposed.id] = current
                changes += 1
            }
        }
        if changes > 0 { try write(Array(saved.values)) }
        return changes
    }

    @discardableResult
    static func removeEntry(_ id: String) throws -> Bool {
        var records = try entries()
        guard let index = records.firstIndex(where: { $0.id == id }) else { return false }
        records.remove(at: index)
        try write(records)
        return true
    }

    static func clear(_ id: String, scope: ArchiveScope) throws -> Bool {
        var records = try entries()
        guard let index = records.firstIndex(where: { $0.id == id }) else { return false }
        if scope != .time { records[index].marks = [] }
        if scope != .notes { records[index].time = [:] }
        let remaining = !records[index].marks.isEmpty || !records[index].time.isEmpty
        if !remaining { records.remove(at: index) }
        try write(records)
        return remaining
    }

    private static func sorted(_ entries: [Entry]) -> [Entry] {
        entries.sorted { ($0.lastActivityAt ?? 0, $0.id) > ($1.lastActivityAt ?? 0, $1.id) }
    }

    private static func write(_ entries: [Entry]) throws {
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(sorted(entries)).write(to: file, options: .atomic)
    }
}
