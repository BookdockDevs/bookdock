import Foundation

enum DeviceReadingStatistics {
    struct Book {
        let id: String
        let title: String
        let author: String?
        var membership: DeviceCatalogMembership? = nil
        let records: ReaderDeviceRecords
        var undatedSeconds = 0
        var revision: String? = nil
        var wordCount: Int? = nil
    }

    private struct BookFacts: Encodable {
        struct Session: Encodable {
            let durationSeconds: Int
            let words: Double?
            let buckets: [ReaderTime.Bucket]
        }

        let bookId: String
        let title: String
        let author: String?
        let coverPaletteKey: String
        let categoryPath: [String]?
        let tags: [String]?
        let progress: Double?
        let readStatus: ReaderReadStatus?
        let undatedSeconds: Int
        let legacyFinished: Bool
        let completionDates: [String]
        let sessions: [Session]
    }

    static func summary(_ books: [Book], today: String) throws -> BookDockServer.ReadingSummary? {
        let json = try Self.facts(books)
        return try NativeDomain.shared.call("deviceReadingSummary", [json, today])
    }

    static func make(_ books: [Book], from: String?, to: String?, yearFrom: String?, today: String) async throws -> ArchiveStatsSnapshot {
        let json = try Self.facts(books)
        let range = ["today": today, "from": from, "to": to, "yearFrom": yearFrom].compactMapValues { $0 }
        let data = try await Task.detached {
            try NativeDomain.shared.callData("deviceReadingProjection", [json, range])
        }.value
        try Task.checkCancellation()
        let result = try JSONDecoder().decode(ArchiveStatsSnapshot.self, from: data)
        return ArchiveStatsSnapshot(summary: result.summary, daily: result.daily, yearlyDaily: result.yearlyDaily,
            hourly: result.hourly.filter { $0.durationSeconds > 0 },
            byBook: result.byBook.sorted { ($0.durationSeconds, $0.bookId) > ($1.durationSeconds, $1.bookId) },
            byCategory: result.byCategory.sorted { ($0.durationSeconds, $0.id) > ($1.durationSeconds, $1.id) },
            byTag: result.byTag.sorted { ($0.durationSeconds, $0.id) > ($1.durationSeconds, $1.id) })
    }

    private static func facts(_ books: [Book]) throws -> String {
        let facts = books.map { book in
            BookFacts(bookId: book.id, title: book.title, author: book.author, coverPaletteKey: book.id,
                      categoryPath: book.membership?.categoryPath, tags: book.membership?.tags,
                      progress: book.records.fraction.map { $0 * 100 }, readStatus: book.records.status,
                      undatedSeconds: book.undatedSeconds, legacyFinished: book.records.status == .finished,
                      completionDates: (book.records.completions ?? []).map { ReaderTime.dateString($0.completedAt, in: .current) },
                      sessions: book.records.sessions.map { .init(durationSeconds: $0.durationSeconds,
                          words: knownWords(in: $0, book: book), buckets: $0.buckets) })
        }
        return String(decoding: try JSONEncoder().encode(facts), as: UTF8.self)
    }

    private static var pendingEpubCounts: [String: Task<Int?, Never>] = [:]

    nonisolated private static func epubWordCountURL(_ book: DeviceBook) -> URL {
        book.activePublicationDirectory.appending(component: "epub-word-count-v1.json")
    }

    static func cacheEpubWordCount(_ book: DeviceBook) async -> Int? {
        guard book.format == "epub" else { return contentWordCount(book) }
        if let cached = contentWordCount(book) { return cached }
        let key = book.content.positionKey
        if let pending = pendingEpubCounts[key] { return await pending.value }
        let pending = Task(priority: .utility) { () -> Int? in
            let directory = book.activePublicationDirectory
            let staged = DevicePublicationImport(book: book, directory: directory,
                                                 input: directory.appending(component: "book.epub"),
                                                 wordCountOnly: true)
            guard let metadata = try? await PublicationReader.validateImport(staged, normalizeTitle: false),
                  let count = metadata.wordCount, count >= 0,
                  let current = try? DeviceLibrary.book(book.id), current.content.positionKey == key,
                  let data = try? JSONEncoder().encode(count) else { return nil }
            do {
                try data.write(to: epubWordCountURL(current), options: .atomic)
                return count
            } catch {
                return nil
            }
        }
        pendingEpubCounts[key] = pending
        defer { pendingEpubCounts.removeValue(forKey: key) }
        return await pending.value
    }

    nonisolated static func contentWordCount(_ book: DeviceBook) -> Int? {
        if book.format == "epub" {
            guard let data = try? Data(contentsOf: epubWordCountURL(book)) else { return nil }
            return try? JSONDecoder().decode(Int.self, from: data)
        }
        nonisolated struct Facts: Decodable {
            struct Chapter: Decodable { let wordCount: Int }
            let chapters: [Chapter]
        }
        guard book.format == "txt",
              let data = try? Data(contentsOf: book.activePublicationDirectory.appending(component: "txt.json")),
              let facts = try? JSONDecoder().decode(Facts.self, from: data) else { return nil }
        return facts.chapters.reduce(0) { $0 + $1.wordCount }
    }

    static func knownWords(in time: ReaderTime, book: Book) -> Double? {
        knownWords(in: time, revision: book.revision, wordCount: book.wordCount)
    }

    static func knownWords(in time: ReaderTime, revision: String?, wordCount: Int?) -> Double? {
        guard time.revisionId == revision, let count = wordCount, count > 0 else { return nil }
        guard let length = progressDelta(in: time, revision: revision) else { return nil }
        return Double(count) * length
    }

    static func wordsPerMinute(for sessions: [ReaderTime], revision: String?, wordCount: Int?) -> Double? {
        var totalWords = 0.0
        var totalSeconds = 0
        for session in sessions {
            guard session.durationSeconds > 0,
                  let words = knownWords(in: session, revision: revision, wordCount: wordCount),
                  words > 0 else { continue }
            totalWords += words
            totalSeconds += session.durationSeconds
        }
        guard totalWords > 0, totalSeconds > 0 else { return nil }
        return totalWords / Double(totalSeconds) * 60
    }

    static func progressDelta(in time: ReaderTime, revision: String?) -> Double? {
        guard time.revisionId == revision else { return nil }
        let coverage: [[Double]]
        if let captured = time.coverage {
            coverage = captured
        } else if let start = time.startFraction, let end = time.endFraction {
            coverage = [[start, end]]
        } else {
            return nil
        }
        let length = coverage.reduce(0.0) { total, range in
            guard range.count == 2, range[0] >= 0, range[1] <= 1, range[0] < range[1] else { return total }
            return total + range[1] - range[0]
        }
        return length > 0 ? min(length, 1) : nil
    }
}
