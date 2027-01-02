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

    private nonisolated struct LegadoPreview: Decodable, Sendable {
        struct Book: Decodable, Sendable {
            let key: String
            let title: String
            let author: String
            let sourceTitle: String
            let sourceAuthor: String
            let unattributed: String?
        }

        struct Bookmark: Decodable, Sendable {
            let book: String
            let time: Int
            let text: String
            let note: String?
            let chapter: String?
            let chapterIndex: Int?
        }

        struct Duration: Decodable, Sendable {
            let book: String
            let device: String
            let sourceTitle: String
            let lastReadAt: Int?
            let seconds: Int
        }

        struct Issue: Decodable, Sendable { let count: Int }

        let books: [Book]
        let notes: [Bookmark]
        let durations: [Duration]
        let issues: [Issue]
    }

    static func preview(directory: URL) async throws -> Preview {
        let preview: LegadoPreview = try await Task.detached {
            let arguments = try ["bookshelf.json", "bookmark.json", "readRecord.json"].map { name in
                let data: Data
                do { data = try Data(contentsOf: directory.appending(component: name), options: .mappedIfSafe) }
                catch let error as CocoaError where error.code == .fileReadNoSuchFile { return "[]" }
                guard data.count <= NativeDomain.limits.legadoEntryBytes,
                      let json = String(data: data, encoding: .utf8) else { throw PublicationError.invalid }
                return json
            }
            return try NativeDomain.shared.call("legadoPreview", arguments)
        }.value
        try Task.checkCancellation()
        func id(_ parts: [String]) -> String { "legado:" + ReadingContent.hash(parts) }

        var entries = Dictionary(uniqueKeysWithValues: preview.books.map { book in
            let key = id(book.unattributed.map { ["unattributed", String($0.prefix(2_000))] }
                ?? ["book", String(book.sourceTitle.prefix(2_000)), String(book.sourceAuthor.prefix(2_000))])
            return (book.key, Entry(id: key, title: book.title, author: book.author.isEmpty ? nil : book.author))
        })
        for bookmark in preview.notes {
            guard let entry = entries[bookmark.book] else { continue }
            let markID = id(["annotation", entry.id, String(bookmark.time)])
            entries[bookmark.book]?.marks.append(ReaderMark(id: markID, type: bookmark.note == nil ? .highlight : .note,
                cfiRange: nil, cfiAnchor: nil, text: bookmark.text, note: bookmark.note, chapter: bookmark.chapter,
                style: bookmark.note == nil ? "highlight" : "underline", color: "yellow",
                revisionId: nil, locationAvailable: false, createdAt: bookmark.time, updatedAt: bookmark.time,
                importChapterIndex: bookmark.chapterIndex))
        }
        for duration in preview.durations {
            let timeID = id(["duration", String(duration.device.prefix(2_000)), String(duration.sourceTitle.prefix(2_000))])
            entries[duration.book]?.time[timeID] = UndatedTime(seconds: duration.seconds, lastReadAt: duration.lastReadAt)
        }
        return Preview(entries: sorted(entries.values.filter { !$0.marks.isEmpty || !$0.time.isEmpty }),
                       skipped: preview.issues.reduce(0) { $0 + $1.count })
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
