import Foundation

enum ReadingImportSource: String, Decodable { case weread, legado }
enum WeReadImportChannel: String { case skill, web }
enum ArchiveExportFormat: String, Encodable { case json, markdown, text, csv }

struct ArchiveExportText: Decodable {
    let text: String
    let suffix: String
}

struct ArchiveImportBook: Decodable, Identifiable {
    let bookKey: String
    let title: String
    let author: String?
    let coverUrl: String?
    let status: String
    let notes: Int
    let reviews: Int
    let durationFacts: Int
    let lastReadAt: Int?
    let lastNoteAt: Int?
    let selectable: Bool

    var id: String { bookKey }
}

struct WeReadLoginStart: Decodable {
    let id: String
    let confirmUrl: URL
    let expiresAt: Int
}

struct WeReadLoginStatus: Decodable {
    enum Status: String, Decodable { case pending, complete, expired, failed }
    struct Failure: Decodable {
        let stage: String
        let kind: String
        let httpStatus: Int?
        let upstreamCode: Int?
        let observedFields: [String]?
    }
    let status: Status
    let session: WeReadSessionStatus?
    let failure: Failure?
}

struct WeReadSessionStatus: Decodable {
    let configured: Bool
    let vid: String?
    let updatedAt: Int?
    let valid: Bool?
}

struct ReadingImportResult: Decodable {
    struct BookCounts: Decodable { let new: Int; let updated: Int }
    struct RecordCounts: Decodable { let new: Int; let updated: Int; let unchanged: Int }
    struct Unprocessable: Decodable { let reason: String; let count: Int }
    struct Conflict: Decodable {
        enum Kind: String, Decodable { case highlight, idea, review }
        let key: String
        let kind: Kind
        let incomingText: String
        let localText: String
        let chapter: String?
        let bookKey: String
    }
    let source: ReadingImportSource
    let scope: ArchiveScope
    let books: BookCounts
    let notes: RecordCounts
    let reviews: RecordCounts
    let durationFacts: RecordCounts
    let skipped: Int
    let unprocessable: [Unprocessable]
    let conflicts: [Conflict]
}

struct ArchiveImportPreview: Decodable {
    let previewId: String?
    let source: ReadingImportSource
    let scope: ArchiveScope
    let items: [ArchiveImportBook]
    let skipped: Int
    let unprocessable: [ReadingImportResult.Unprocessable]
}

extension BookDockServer {
    func weReadImportBooks(channel: WeReadImportChannel, scope: ArchiveScope) async throws -> ArchiveImportPreview {
        try await readingMutation("POST", ["reading-imports", "weread", "books"], ["channel": channel.rawValue, "scope": scope.rawValue])
    }

    func previewWeReadImport(channel: WeReadImportChannel, scope: ArchiveScope, bookKeys: [String]? = nil) async throws -> ArchiveImportPreview {
        var body: [String: Any] = ["channel": channel.rawValue, "scope": scope.rawValue]
        body["bookKeys"] = bookKeys
        return try await readingMutation("POST", ["reading-imports", "weread", "preview"], body)
    }

    func previewLegadoImport(_ zip: URL, scope: ArchiveScope) async throws -> ArchiveImportPreview {
        try await uploadCatalogForm(["reading-imports", "legado", "preview"],
            query: [URLQueryItem(name: "scope", value: scope.rawValue)],
            files: [CatalogUploadPart(name: "file", file: zip, mime: "application/zip")])
    }

    func importReadingHistory(source: ReadingImportSource, previewID: String, bookKeys: [String]? = nil,
                              overwrite: [String] = []) async throws -> ReadingImportResult {
        var body: [String: Any] = ["previewId": previewID, "overwrite": overwrite]
        body["bookKeys"] = bookKeys
        return try await readingMutation("POST", ["reading-imports", source.rawValue, "import"], body)
    }

    func archiveExport(scope: ArchiveScope, bookID: String? = nil) async throws -> ServiceJSON {
        var query = [URLQueryItem(name: "scope", value: scope.rawValue)]
        if let bookID { query.append(URLQueryItem(name: "bookId", value: bookID)) }
        return try await get(["archive", "data-export"], query: query)
    }

    func startWeReadLogin() async throws -> WeReadLoginStart {
        try await readingMutation("POST", ["reading-imports", "weread", "web-login"], [:])
    }

    func weReadLoginStatus(_ id: String) async throws -> WeReadLoginStatus {
        try await get(["reading-imports", "weread", "web-login", id])
    }

    func cancelWeReadLogin(_ id: String) async throws {
        try await bookLifecycle("DELETE", ["reading-imports", "weread", "web-login", id])
    }

    func weReadSessionStatus() async throws -> WeReadSessionStatus {
        try await get(["reading-imports", "weread", "web-session"])
    }

    func disconnectWeReadSession() async throws {
        try await bookLifecycle("DELETE", ["reading-imports", "weread", "web-session"])
    }
}

enum ArchiveTransfer {
    static func exportDeviceArchive(scope: ArchiveScope, bookID: UUID? = nil, importedID: String? = nil,
                                    format: ArchiveExportFormat = .json,
                                    language: String = Locale.preferredLanguages.first ?? "zh-CN") throws -> CatalogFile {
        guard bookID == nil || importedID == nil else { throw ReaderServiceError.invalidInput }
        let candidates = importedID == nil ? try DeviceBook.list(includeRemoved: true) + DeviceBook.list(deleted: true) : []
        var seen = Set<UUID>()
        let books = candidates.filter { (bookID == nil || $0.id == bookID) && seen.insert($0.id).inserted }
        var notes: [[String: Any]] = []
        var reviews: [[String: Any]] = []
        var sessions: [[String: Any]] = []
        var facts: [[String: Any]] = []
        for book in books {
            let records = try DeviceReadingRecords(content: book.content).load()
            let title = book.title
            let author = book.authors?.first.map { $0 as Any } ?? NSNull()
            if scope != .time, let review = records.review {
                reviews.append([
                    "id": book.id.uuidString, "rating": review.rating.map { $0 as Any } ?? NSNull(),
                    "title": review.title, "body": review.body, "bodyFormat": review.bodyFormat.rawValue,
                    "visibility": "private", "privateLibraryBookId": book.id.uuidString,
                    "sourceLibraryId": NSNull(), "sourceLibraryBookId": NSNull(), "bookVersionId": book.id.uuidString,
                    "workTitle": title, "workAuthor": author, "createdAt": review.createdAt, "updatedAt": review.updatedAt,
                    "editedAt": review.updatedAt > review.createdAt ? review.updatedAt as Any : NSNull()
                ])
            }
            if scope != .time && !records.marks.isEmpty {
                notes.append(exportNotes(records.marks, bookID: book.id.uuidString, title: title,
                                         author: author, fallbackDate: book.createdAt ?? 0))
            }
            if scope != .notes {
                for (entryID, seconds) in (records.mountedArchiveDurations ?? [:]).sorted(by: { $0.key < $1.key }) where seconds > 0 {
                    facts.append([
                        "archiveId": book.id.uuidString, "title": title, "author": author,
                        "granularity": "book_total", "date": NSNull(), "durationSeconds": seconds,
                        "aggregationRole": "reference", "overlapGroup": NSNull(),
                        "source": entryID.hasPrefix("weread:") ? "weread" : "legado"
                    ])
                }
                for time in records.sessions {
                    var row = try BookTransfer.session(time)
                    row.removeValue(forKey: "requestId")
                    row.removeValue(forKey: "contentId")
                    row["id"] = time.id
                    row["bookId"] = book.id.uuidString
                    row["title"] = title
                    row["author"] = author
                    row["revisionId"] = time.revisionId.map { $0 as Any } ?? NSNull()
                    row["timezone"] = time.timezone ?? ""
                    for key in ["endedAt", "startFraction", "endFraction", "startCfi", "endCfi", "startChapterIndex", "endChapterIndex", "wordCount"] where row[key] == nil {
                        row[key] = NSNull()
                    }
                    sessions.append(row)
                    for bucket in time.buckets {
                        facts.append([
                            "archiveId": book.id.uuidString, "title": title, "author": author,
                            "granularity": "book_day", "date": bucket.date, "durationSeconds": bucket.seconds,
                            "aggregationRole": "additive", "overlapGroup": NSNull(), "source": "native"
                        ])
                    }
                }
            }
        }
        if bookID == nil {
            let imported = try DeviceHistoryImport.entries().filter { importedID == nil || $0.id == importedID }
            if importedID != nil && imported.isEmpty { throw ReaderServiceError.unavailable }
            for entry in imported {
                let author = entry.author.map { $0 as Any } ?? NSNull()
                if scope != .time && !entry.marks.isEmpty {
                    notes.append(exportNotes(entry.marks, bookID: entry.id, title: entry.title,
                                             author: author, fallbackDate: 0))
                }
                if scope != .notes {
                    for fact in entry.time.values.sorted(by: { $0.seconds < $1.seconds }) {
                        facts.append(["archiveId": entry.id, "title": entry.title, "author": author,
                            "granularity": "book_total", "date": NSNull(), "durationSeconds": fact.seconds,
                            "aggregationRole": "additive", "overlapGroup": NSNull(), "source": entry.id.hasPrefix("weread:") ? "weread" : "legado"])
                    }
                }
            }
        }
        var result: [String: Any] = ["version": 1, "kind": "bookdock-data-export", "scope": scope.rawValue,
                                     "exportedAt": AutomaticReadingTimer.now]
        if scope != .time { result["books"] = notes; result["reviews"] = reviews }
        if scope != .notes { result["sessions"] = sessions; result["durationFacts"] = facts }
        return try write(result, scope: scope, format: format, language: language)
    }

    static func exportNotes(_ marks: [ReaderMark], bookID: String, title: String, author: Any,
                                    fallbackDate: Int) -> [String: Any] {
        var group: [String: Any] = ["bookId": bookID, "title": title, "author": author]
        for (kind, key) in [(ReaderMarkType.bookmark, "bookmarks"), (.highlight, "highlights"), (.note, "ideas")] {
            group[key] = marks.filter { $0.type == kind }.map { mark -> [String: Any] in
                var entry: [String: Any] = [
                    "id": mark.id, "chapter": mark.chapter.map { $0 as Any } ?? NSNull(),
                    "chapterHref": mark.chapterHref.map { $0 as Any } ?? NSNull(), "createdAt": mark.createdAt ?? fallbackDate,
                    "updatedAt": mark.updatedAt ?? fallbackDate
                ]
                if kind == .bookmark {
                    entry["cfi"] = (mark.cfiAnchor ?? mark.cfiRange).map { $0 as Any } ?? NSNull()
                    entry["contextText"] = mark.contextText.map { $0 as Any } ?? NSNull()
                    entry["title"] = mark.text
                } else {
                    entry["cfiRange"] = mark.cfiRange.map { $0 as Any } ?? NSNull()
                    entry["cfiAnchor"] = mark.cfiAnchor.map { $0 as Any } ?? NSNull()
                    entry["color"] = mark.color
                    entry["style"] = mark.style
                    entry["text"] = mark.text
                    if kind == .note {
                        entry["visibility"] = mark.visibility?.rawValue ?? "private"
                        entry["note"] = mark.note.map { $0 as Any } ?? NSNull()
                        entry["editedAt"] = mark.updatedAt.map { $0 as Any } ?? NSNull()
                    }
                }
                return entry
            }
        }
        return group
    }

    static func exportInstanceArchive(scope: ArchiveScope, bookID: String? = nil, server: BookDockServer,
                                      format: ArchiveExportFormat = .json,
                                      language: String = Locale.preferredLanguages.first ?? "zh-CN") async throws -> CatalogFile {
        try await write(server.archiveExport(scope: scope, bookID: bookID).json, scope: scope, format: format, language: language)
    }

    static func write(_ result: Any, scope: ArchiveScope, format: ArchiveExportFormat, language: String) throws -> CatalogFile {
        let json = try JSONSerialization.data(withJSONObject: result, options: [.prettyPrinted, .sortedKeys])
        let data: Data
        let suffix: String
        if format == .json {
            data = json
            suffix = "json"
        } else {
            let value = try JSONDecoder().decode(ServiceJSON.self, from: json)
            let rendered = try DeviceCatalogStore().formatArchive(value, format: format, language: language)
            data = Data(rendered.text.utf8)
            suffix = rendered.suffix
        }
        let directory = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let name = "bookdock-\(scope.rawValue).\(suffix)"
        let url = directory.appending(component: name)
        try data.write(to: url, options: .atomic)
        return CatalogFile(url: url, filename: name)
    }
}
