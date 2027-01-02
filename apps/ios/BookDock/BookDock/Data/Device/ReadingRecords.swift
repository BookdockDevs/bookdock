import Foundation

struct ReaderAnchor: Codable, Equatable {
    let cfi: String
    var text: String? = nil
    var chapter: String? = nil
    var fraction: Double? = nil
    var spineHref: String? = nil
    var textOffset: Int? = nil
}

nonisolated struct ReaderProgress: Codable, Sendable {
    struct PositionAnchor: Codable {
        let revisionId: String
        let cfi: String?
    }

    struct PositionFallback: Codable {
        let revisionId: String
        let cfi: String
    }

    let locationAvailable: Bool?
    let progressRevisionId: String?
    let cfi: String?
    let contentCfi: String?
    let positionAnchor: PositionAnchor?
    let positionFallback: PositionFallback?
    let percent: Double?
    let fraction: Double?
    let updatedAt: Int?
    let contentUpdateUnseen: Bool?

    func fallbackCFI(for revisionID: String) -> String? {
        guard locationAvailable == false, let positionFallback, positionFallback.revisionId == revisionID else { return nil }
        return positionFallback.cfi
    }
}

enum ReaderMarkType: String, Codable {
    case bookmark, highlight, note

    var label: String {
        switch self {
        case .bookmark: return bookDockText("书签")
        case .highlight: return bookDockText("划线")
        case .note: return bookDockText("想法")
        }
    }
}

struct BookmarkText {
    let title: String?
    let excerpt: String?

    init(text: String, contextText: String?, chapter: String?) {
        let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let context = contextText?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        excerpt = context.isEmpty ? nil : context
        let normalizedTitle = text.filter { !$0.isWhitespace }
        let generatedTitle = !context.isEmpty && (
            ["书签", "bookmark", bookDockText("书签").lowercased()].contains(text.lowercased()) ||
            text == chapter?.trimmingCharacters(in: .whitespacesAndNewlines) ||
            context.filter { !$0.isWhitespace }.hasPrefix(normalizedTitle)
        )
        title = text.isEmpty || generatedTitle ? nil : text
    }

    var copyText: String? {
        let parts = [title, excerpt].compactMap { $0 }
        return parts.isEmpty ? nil : parts.joined(separator: "\n\n")
    }
}

struct ReaderMark: Codable, Identifiable, Equatable {
    var id: String
    let type: ReaderMarkType
    let cfiRange: String?
    let cfiAnchor: String?
    var text: String
    var note: String?
    let chapter: String?
    var style: String
    var color: String
    let revisionId: String?
    let locationAvailable: Bool?
    var createdAt: Int? = nil
    var updatedAt: Int? = nil
    var visibility: ReaderVisibility? = nil
    var images: [ReaderContentImage]? = nil
    var contextText: String? = nil
    var chapterHref: String? = nil
    var importChapterIndex: Int? = nil
    var bookId: String? = nil

    var bookmarkText: BookmarkText { BookmarkText(text: text, contextText: contextText, chapter: chapter) }

    var navigableCFI: String? {
        [cfiRange, cfiAnchor].compactMap { $0 }.first { $0.hasPrefix("epubcfi(") }
    }

    func navigation(in revision: String) -> String? {
        guard locationAvailable != false, revisionId == nil || revisionId == revision else { return nil }
        return navigableCFI
    }
}

enum ReaderReadStatus: String, Codable, CaseIterable {
    case wishlist, idle, reading, finished, abandoned

    var label: String {
        switch self {
        case .wishlist: return bookDockText("想读")
        case .idle: return bookDockText("闲置")
        case .reading: return bookDockText("在读")
        case .finished: return bookDockText("读完")
        case .abandoned: return bookDockText("弃读")
        }
    }
}

struct ReaderTime: Codable, Equatable, Identifiable {
    let id: String
    let startedAt: Int?
    var endedAt: Int?
    var durationSeconds: Int
    let date: String
    var timezone: String? = nil
    var source: String? = nil
    var revisionId: String? = nil
    var fragments: [ReadingTimeFragment]? = nil
    var coverage: [[Double]]? = nil
    var startCfi: String? = nil
    var endCfi: String? = nil
    var startFraction: Double? = nil
    var endFraction: Double? = nil

    struct Bucket: Encodable {
        let date: String
        let hour: Int?
        let seconds: Int
    }

    nonisolated static func dateString(_ milliseconds: Int, in zone: TimeZone) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = zone
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: Date(timeIntervalSince1970: Double(milliseconds) / 1000))
    }

    var buckets: [Bucket] {
        guard let timezone, let zone = TimeZone(identifier: timezone) else {
            return [Bucket(date: date, hour: nil, seconds: durationSeconds)]
        }
        let timed: [ReadingTimeFragment]
        if let fragments, !fragments.isEmpty { timed = fragments }
        else if let startedAt, let endedAt, endedAt - startedAt == durationSeconds * 1000 {
            timed = [ReadingTimeFragment(startedAt: startedAt, endedAt: endedAt)]
        } else { return [Bucket(date: date, hour: nil, seconds: durationSeconds)] }

        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        var buckets: [Bucket] = []
        var elapsed = 0
        for fragment in timed {
            var start = fragment.startedAt
            while start < fragment.endedAt {
                let instant = Date(timeIntervalSince1970: Double(start) / 1000)
                guard let hour = calendar.dateInterval(of: .hour, for: instant) else { break }
                let end = min(fragment.endedAt, Int((hour.end.timeIntervalSince1970 * 1000).rounded()))
                guard end > start else { break }
                let seconds = (elapsed + end - start) / 1000 - elapsed / 1000
                if seconds > 0 {
                    buckets.append(Bucket(date: Self.dateString(start, in: zone), hour: calendar.component(.hour, from: instant), seconds: seconds))
                }
                elapsed += end - start
                start = end
            }
        }
        return buckets
    }

    static func dailyTotals(_ sessions: [Self]) -> [String: Int] {
        var totals: [String: Int] = [:]
        for bucket in sessions.flatMap(\.buckets) { totals[bucket.date, default: 0] += bucket.seconds }
        return totals
    }
}

extension ReaderTime {
    init(from decoder: Decoder) throws {
        let fields = try decoder.container(keyedBy: CodingKeys.self)
        id = try fields.decode(String.self, forKey: .id)
        startedAt = try fields.decodeIfPresent(Int.self, forKey: .startedAt)
        endedAt = try fields.decodeIfPresent(Int.self, forKey: .endedAt)
        let rawDuration = try fields.decode(Double.self, forKey: .durationSeconds)
        guard let seconds = Int(exactly: rawDuration.rounded(.down)), seconds >= 0 else {
            throw DecodingError.dataCorruptedError(forKey: .durationSeconds, in: fields, debugDescription: "Invalid reading duration")
        }
        durationSeconds = seconds
        date = try fields.decode(String.self, forKey: .date)
        timezone = try fields.decodeIfPresent(String.self, forKey: .timezone)
        source = try fields.decodeIfPresent(String.self, forKey: .source)
        revisionId = try fields.decodeIfPresent(String.self, forKey: .revisionId)
        fragments = try fields.decodeIfPresent([ReadingTimeFragment].self, forKey: .fragments)
        coverage = try fields.decodeIfPresent([[Double]].self, forKey: .coverage)
        startCfi = try fields.decodeIfPresent(String.self, forKey: .startCfi)
        endCfi = try fields.decodeIfPresent(String.self, forKey: .endCfi)
        startFraction = try fields.decodeIfPresent(Double.self, forKey: .startFraction)
        endFraction = try fields.decodeIfPresent(Double.self, forKey: .endFraction)
    }
}

struct ReaderAppearance: Codable, Equatable {
    enum Palette: String, CaseIterable, Identifiable, Codable {
        case system, paper, cream, sepia, night
        var id: String { rawValue }
        var label: String {
            switch self {
            case .system: return bookDockText("跟随系统")
            case .paper: return bookDockText("白纸")
            case .cream: return bookDockText("米黄")
            case .sepia: return bookDockText("护眼")
            case .night: return bookDockText("夜间")
            }
        }

        init(from decoder: Decoder) throws {
            let raw = try decoder.singleValueContainer().decode(String.self)
            if raw == "dark" {
                self = .night
            } else {
                self = Palette(rawValue: raw) ?? .system
            }
        }
    }

    var fontSize = 20
    var lineHeight = 1.6
    var scrolling = false
    var palette: Palette = .system
    var systemDark = false
    var reduceMotion: Bool? = nil
    var marginalsVisible: Bool? = nil
    var overrides: Set<String>? = nil
}

struct ReaderDeviceRecords: Codable {
    var marks: [ReaderMark] = []
    var sessions: [ReaderTime] = []
    var status: ReaderReadStatus = .idle
    var lastReadAt: Int? = nil
    var fraction: Double? = nil
    var manualDraft: ManualReadingDraft? = nil
    var automaticDraft: AutomaticReadingDraft? = nil
    var nextTimerExpiry: Int? { [automaticDraft?.expiresAt, manualDraft?.expiresAt].compactMap { $0 }.min() }
    var completions: [DeviceReadingCompletion]? = nil
    var review: DeviceBookReview? = nil
    var deletedMarks: [String: DeletedReaderMark]? = nil
    /// Undated durations moved from imported archives, keyed by archive entry
    /// id. Keeping the per-entry contribution makes retrying a mount idempotent
    /// while totals still add into the book's reading duration.
    var mountedArchiveDurations: [String: Int]? = nil

    var undatedSeconds: Int {
        (mountedArchiveDurations ?? [:]).values.reduce(0, +)
    }

    mutating func recordCompletion(at timestamp: Int) {
        var list = completions ?? []
        let day = ReaderTime.dateString(timestamp, in: .current)
        if !list.contains(where: { ReaderTime.dateString($0.completedAt, in: .current) == day }) {
            list.append(DeviceReadingCompletion(id: UUID().uuidString, completedAt: timestamp, createdAt: AutomaticReadingTimer.now))
            list.sort { $0.completedAt < $1.completedAt }
            completions = list
        }
    }

    mutating func putMark(_ mark: ReaderMark) {
        var mark = mark
        mark.createdAt = mark.createdAt ?? AutomaticReadingTimer.now
        mark.updatedAt = mark.updatedAt ?? mark.createdAt
        marks.removeAll {
            $0.id == mark.id || (mark.type != .note && $0.type == mark.type && $0.cfiRange == mark.cfiRange &&
                                  $0.revisionId == mark.revisionId)
        }
        marks.insert(mark, at: 0)
    }
}

extension ReaderDeviceRecords {
    private struct LegacyRound: Decodable {
        let status: String
        let endedAt: Int?
    }

    private enum LegacyCodingKeys: String, CodingKey {
        case rounds
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        marks = try c.decodeIfPresent([ReaderMark].self, forKey: .marks) ?? []
        sessions = try c.decodeIfPresent([ReaderTime].self, forKey: .sessions) ?? []
        status = try c.decodeIfPresent(ReaderReadStatus.self, forKey: .status) ?? .idle
        lastReadAt = try c.decodeIfPresent(Int.self, forKey: .lastReadAt)
        fraction = try c.decodeIfPresent(Double.self, forKey: .fraction)
        manualDraft = try c.decodeIfPresent(ManualReadingDraft.self, forKey: .manualDraft)
        automaticDraft = try c.decodeIfPresent(AutomaticReadingDraft.self, forKey: .automaticDraft)
        review = try c.decodeIfPresent(DeviceBookReview.self, forKey: .review)
        deletedMarks = try c.decodeIfPresent([String: DeletedReaderMark].self, forKey: .deletedMarks)
        mountedArchiveDurations = try c.decodeIfPresent([String: Int].self, forKey: .mountedArchiveDurations)
        if let decoded = try c.decodeIfPresent([DeviceReadingCompletion].self, forKey: .completions) {
            completions = decoded
        } else {
            let legacy = try decoder.container(keyedBy: LegacyCodingKeys.self)
            let legacyRounds = try legacy.decodeIfPresent([LegacyRound].self, forKey: .rounds) ?? []
            let migrated = legacyRounds.compactMap { round -> DeviceReadingCompletion? in
                guard round.status == "finished", let endedAt = round.endedAt else { return nil }
                return DeviceReadingCompletion(id: UUID().uuidString, completedAt: endedAt, createdAt: endedAt)
            }.sorted { $0.completedAt < $1.completedAt }
            completions = migrated.isEmpty ? nil : migrated
        }
    }
}

struct DeletedReaderMark: Codable {
    let mark: ReaderMark
    let expiresAt: Int
    var batchReceiptID: String? = nil
}

struct DeviceReadingRecords {
    enum Change {
        case create(ReaderMark), edit(ReaderMark), delete(String), time(ReaderTime), status(ReaderReadStatus)
        case deleteWithUndo(markID: String, receiptID: String), undoMark(String)
        case batchDeleteWithUndo(markIDs: [String], receiptID: String)
        case review(DeviceBookReview?, expected: DeviceBookReview?)
        case position(Double?)
        case manualDraft(ManualReadingDraft?)
        case automaticDraft(AutomaticReadingDraft?, settling: ReaderTime?)
        case archiveTime(ReaderTime, replacing: Set<String>, finished: Bool = false), editTime(ReaderTime), deleteTime(String)
        case addCompletion(Int), updateCompletion(id: String, completedAt: Int), deleteCompletion(String)
        case clear(ArchiveScope)
    }

    let content: ReadingContent
    private let database: DeviceVaultDatabase

    init(content: ReadingContent, database: DeviceVaultDatabase = .shared) {
        self.content = content
        self.database = database
    }

    private var bookID: UUID {
        get throws {
            guard case .device(let id, _) = content else { throw CocoaError(.fileWriteNoPermission) }
            return id
        }
    }

    func load() throws -> ReaderDeviceRecords {
        try load(bookID).records
    }

    private struct StoredRecords {
        var records: ReaderDeviceRecords
        let split: Bool
    }

    private func load(_ id: UUID) throws -> StoredRecords {
        guard let stored = try database.readReading(id) else {
            return StoredRecords(records: ReaderDeviceRecords(), split: false)
        }
        let decoder = JSONDecoder()
        var records = try decoder.decode(ReaderDeviceRecords.self, from: stored.state)
        if stored.split {
            records.marks = try stored.marks.map { try decoder.decode(ReaderMark.self, from: $0) }
            records.sessions = try stored.sessions.map { try decoder.decode(ReaderTime.self, from: $0) }
        }
        if let draft = records.manualDraft,
           draft.shouldSettle(revision: content.revisionID, now: AutomaticReadingTimer.now) {
            let previous = StoredRecords(records: records, split: stored.split)
            records.manualDraft = nil
            if draft.time.durationSeconds > 0, !records.sessions.contains(where: { $0.id == draft.time.id }) {
                records.sessions.insert(draft.time, at: 0)
            }
            try write(records, replacing: previous, for: id)
            return try load(id)
        }
        if let draft = records.automaticDraft,
           draft.expiresAt <= AutomaticReadingTimer.now || draft.revisionId != content.revisionID {
            let previous = StoredRecords(records: records, split: stored.split)
            records.automaticDraft = nil
            if let time = draft.settled, !records.sessions.contains(where: { $0.id == time.id }) {
                records.sessions.insert(time, at: 0)
            }
            try write(records, replacing: previous, for: id)
            return StoredRecords(records: records, split: true)
        }
        return StoredRecords(records: records, split: stored.split)
    }

    func remove() throws {
        try database.removeReading(bookID)
        let images = ReadingImageStore(content: content).directory
        if FileManager.default.fileExists(atPath: images.path) { try FileManager.default.removeItem(at: images) }
    }

    func apply(_ change: Change) throws -> ReaderDeviceRecords {
        let id = try bookID
        let book = try DeviceLibrary.book(id, database: database)
        guard book.deletedAt == nil, book.catalogRemoved != true else { throw CocoaError(.fileNoSuchFile) }
        let previous = try load(id)
        var records = previous.records
        let oldImages = records.marks.flatMap { $0.images ?? [] }
            + (records.deletedMarks ?? [:]).values.flatMap { $0.mark.images ?? [] }
        var deleted = records.deletedMarks ?? [:]
        deleted = deleted.filter { $0.value.expiresAt > AutomaticReadingTimer.now }
        switch change {
        case .create(let mark):
            try validateImages(of: mark, in: records, deleted: deleted)
            records.putMark(mark)
        case .edit(var mark):
            if let index = records.marks.firstIndex(where: { $0.id == mark.id }) {
                mark.images = mark.images ?? records.marks[index].images
                try validateImages(of: mark, in: records, deleted: deleted)
                mark.createdAt = records.marks[index].createdAt
                mark.updatedAt = AutomaticReadingTimer.now
                records.marks[index] = mark
            }
        case .delete(let id): records.marks.removeAll { $0.id == id }
        case let .deleteWithUndo(markID, receiptID):
            guard let mark = records.marks.first(where: { $0.id == markID }) else { throw ReaderServiceError.unavailable }
            records.marks.removeAll { $0.id == markID }
            deleted[receiptID] = DeletedReaderMark(mark: mark, expiresAt: AutomaticReadingTimer.now + 60_000)
        case let .batchDeleteWithUndo(markIDs, receiptID):
            let ids = Set(markIDs)
            let marks = records.marks.filter { ids.contains($0.id) }
            guard !marks.isEmpty, marks.count == ids.count else { throw ReaderServiceError.unavailable }
            let expiresAt = AutomaticReadingTimer.now + 60_000
            for mark in marks {
                deleted[UUID().uuidString] = DeletedReaderMark(mark: mark, expiresAt: expiresAt, batchReceiptID: receiptID)
            }
            records.marks.removeAll { ids.contains($0.id) }
        case .undoMark(let receiptID):
            let entries = deleted.filter { $0.key == receiptID || $0.value.batchReceiptID == receiptID }
            guard !entries.isEmpty else { throw ReaderServiceError.unavailable }
            for (key, entry) in entries {
                guard !records.marks.contains(where: {
                    $0.id == entry.mark.id || (entry.mark.type != .note && $0.type == entry.mark.type &&
                        $0.cfiRange == entry.mark.cfiRange && $0.revisionId == entry.mark.revisionId)
                }) else { throw ReaderServiceError.unavailable }
                records.putMark(entry.mark)
                deleted.removeValue(forKey: key)
            }
        case let .review(review, expected):
            guard records.review == expected else { throw ReaderServiceError.unavailable }
            records.review = review
        case .time(let time):
            if !records.sessions.contains(where: { $0.id == time.id }) { records.sessions.insert(time, at: 0) }
        case .manualDraft(let draft):
            records.manualDraft = draft
        case let .automaticDraft(draft, time):
            records.automaticDraft = draft
            if let time, !records.sessions.contains(where: { $0.id == time.id }) {
                records.sessions.insert(time, at: 0)
            }
        case let .archiveTime(input, replacing, finished):
            guard !records.sessions.contains(where: { $0.id == input.id }) else { return records }
            let overlaps = records.sessions.filter { Self.overlaps($0, input) }
            guard Set(overlaps.map(\.id)) == replacing else { throw ArchiveOverlap(sessions: overlaps) }
            records.sessions.removeAll { replacing.contains($0.id) }
            records.sessions.insert(input, at: 0)
            if finished {
                let completedAt = input.endedAt
                    ?? Self.dayTimestamp(for: input.date, timezone: input.timezone)
                    ?? AutomaticReadingTimer.now
                records.recordCompletion(at: completedAt)
                records.status = .finished
            }
        case .editTime(let time):
            guard let index = records.sessions.firstIndex(where: { $0.id == time.id }),
                  records.sessions[index].source != "auto",
                  records.sessions[index].source != "legacy" || records.sessions[index].endedAt != nil else { throw ReaderServiceError.unavailable }
            let overlaps = records.sessions.filter { $0.id != time.id && Self.overlaps($0, time) }
            guard overlaps.isEmpty else { throw ArchiveOverlap(sessions: overlaps) }
            records.sessions[index] = time
        case .deleteTime(let id):
            records.sessions.removeAll { $0.id == id }
        case .addCompletion(let completedAt):
            records.recordCompletion(at: completedAt)
            records.status = .finished
        case let .updateCompletion(id, completedAt):
            var list = records.completions ?? []
            guard let index = list.firstIndex(where: { $0.id == id }) else { throw ReaderServiceError.unavailable }
            list[index].completedAt = completedAt
            list.sort { $0.completedAt < $1.completedAt }
            records.completions = list
        case .deleteCompletion(let id):
            if var list = records.completions {
                list.removeAll { $0.id == id }
                records.completions = list.isEmpty ? nil : list
            }
        case .clear(let scope):
            if scope != .notes {
                records.sessions = []
                records.completions = nil
                records.automaticDraft = nil
                records.manualDraft = nil
                records.mountedArchiveDurations = nil
            }
            if scope != .time {
                records.marks = []
                records.review = nil
                deleted = [:]
            }
        case .status(let status):
            let previous = records.status
            records.status = status
            if status == .finished && previous != .finished {
                records.recordCompletion(at: AutomaticReadingTimer.now)
            }
        case .position(let fraction):
            if records.status == .idle || records.status == .wishlist { records.status = .reading }
            records.lastReadAt = Int(Date().timeIntervalSince1970 * 1000)
            if let fraction { records.fraction = fraction }
        }
        records.deletedMarks = deleted.isEmpty ? nil : deleted
        try write(records, replacing: previous, for: id)
        if !oldImages.isEmpty {
            let retained = Set((records.marks.flatMap { $0.images ?? [] } + deleted.values.flatMap { $0.mark.images ?? [] }).map(\.id))
            let store = ReadingImageStore(content: content)
            for image in oldImages where !retained.contains(image.id) { store.remove(image) }
        }
        return records
    }

    /// Merges an imported archive's marks and undated duration into this book
    /// in one atomic records write. Marks are deduplicated by id and duration
    /// contributions by archive entry id, so replaying a partially completed
    /// mount cannot duplicate either.
    func applyImportedArchive(entryID: String, marks: [ReaderMark], durationSeconds: Int) throws -> (inserted: Int, positioned: Int) {
        let id = try bookID
        let book = try DeviceLibrary.book(id, database: database)
        guard book.deletedAt == nil, book.catalogRemoved != true else { throw CocoaError(.fileNoSuchFile) }
        let previous = try load(id)
        var records = previous.records
        let existingIDs = Set(records.marks.map(\.id))
        let incoming = marks.filter { !existingIDs.contains($0.id) }
        if !incoming.isEmpty {
            records.marks.insert(contentsOf: incoming, at: 0)
        }
        var durations = records.mountedArchiveDurations ?? [:]
        durations[entryID] = max(0, durationSeconds)
        records.mountedArchiveDurations = durations
        try write(records, replacing: previous, for: id)
        let positioned = incoming.filter { marker in
            if let cfi = marker.cfiRange { return cfi.hasPrefix("epubcfi(") }
            return false
        }.count
        return (inserted: incoming.count, positioned: positioned)
    }

    private func validateImages(of mark: ReaderMark, in records: ReaderDeviceRecords,
                                deleted: [String: DeletedReaderMark]) throws {
        guard let images = mark.images, !images.isEmpty else { return }
        let ids = Set(images.map(\.id))
        guard mark.type == .note, images.count <= ReaderContentImage.maxIdeaCount, ids.count == images.count,
              !(records.marks + deleted.values.map(\.mark)).contains(where: {
                  $0.id != mark.id && ($0.images ?? []).contains { ids.contains($0.id) }
              }) else { throw ReaderServiceError.invalidInput }
        let store = ReadingImageStore(content: content)
        for image in images {
            let file = try store.file(image)
            let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize
            guard size == image.size, (1...ReaderContentImage.maxBytes).contains(image.size) else {
                throw ReaderServiceError.invalidInput
            }
        }
    }

    struct ArchiveOverlap: Error {
        let sessions: [ReaderTime]
    }

    private static func dayTimestamp(for date: String, timezone: String?) -> Int? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = timezone.flatMap(TimeZone.init(identifier:)) ?? .current
        formatter.dateFormat = "yyyy-MM-dd"
        guard let day = formatter.date(from: date) else { return nil }
        return Int((day.timeIntervalSince1970 * 1000).rounded()) + 12 * 3600 * 1000
    }

    private static func overlaps(_ existing: ReaderTime, _ input: ReaderTime) -> Bool {
        func intervals(_ time: ReaderTime) -> [ReadingTimeFragment] {
            if let fragments = time.fragments, !fragments.isEmpty { return fragments }
            guard let start = time.startedAt, let end = time.endedAt, end > start else { return [] }
            return [ReadingTimeFragment(startedAt: start, endedAt: end)]
        }
        let stored = intervals(existing)
        return intervals(input).contains { segment in
            stored.contains { $0.startedAt < segment.endedAt && segment.startedAt < $0.endedAt }
        }
    }

    private func write(_ records: ReaderDeviceRecords, replacing previous: StoredRecords, for id: UUID) throws {
        let encoder = JSONEncoder()
        let marks = !previous.split || records.marks != previous.records.marks
            ? try records.marks.map { try encoder.encode($0) } : nil
        let sessions = !previous.split || records.sessions != previous.records.sessions
            ? try records.sessions.map { try encoder.encode($0) } : nil
        var state = records
        state.marks = []
        state.sessions = []
        try database.writeReading(id, state: encoder.encode(state), marks: marks, sessions: sessions)
    }
}
