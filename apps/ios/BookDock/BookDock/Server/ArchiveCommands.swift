import Foundation

enum ArchiveScope: String, Codable {
    case all, time, notes
}

struct DeviceReadingCompletion: Codable, Equatable, Identifiable {
    let id: String
    var completedAt: Int
    let createdAt: Int
}

struct ReadingRecordConflictDetails: Decodable, Equatable {
    let conflictingSessionIds: [String]
    let hasUnreplaceableConflicts: Bool
}

struct ArchiveTimeInput {
    let date: String
    let durationSeconds: Int
    let startedAt: Int?
    let timezone: String
    var replaceSessionIDs: [String] = []
    var startFraction: Double? = nil
    var endFraction: Double? = nil
    var startChapterIndex: Int? = nil
    var endChapterIndex: Int? = nil
    var finished = false

    func payload() throws -> [String: Any] {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        formatter.dateFormat = "yyyy-MM-dd"
        guard (1...86_400).contains(durationSeconds), let zone = TimeZone(identifier: timezone),
              let day = formatter.date(from: date), formatter.string(from: day) == date,
              startedAt.map({ $0 > 0 && $0 < Int.max - 86_400_001 && ReaderTime.dateString($0, in: zone) == date }) ?? true else {
            throw ReaderServiceError.invalidInput
        }
        var result: [String: Any] = [
            "date": date, "durationSeconds": durationSeconds, "timezone": timezone,
            "startedAt": startedAt.map { $0 as Any } ?? NSNull()
        ]
        guard (startFraction == nil) == (endFraction == nil),
              [startFraction, endFraction].compactMap({ $0 }).allSatisfy({ (0...1).contains($0) }),
              (startFraction ?? 0) <= (endFraction ?? 1) else {
            throw ReaderServiceError.invalidInput
        }
        result["startFraction"] = startFraction
        result["endFraction"] = endFraction
        if let startChapterIndex, startChapterIndex >= 0 {
            result["startChapterIndex"] = startChapterIndex
        }
        if let endChapterIndex, endChapterIndex >= 0 {
            result["endChapterIndex"] = endChapterIndex
        }
        if finished { result["finished"] = true }
        if let startedAt {
            result["endedAt"] = startedAt + durationSeconds * 1000
            result["continuous"] = true
        }
        return result
    }

    func localSession(id: String, revision: String, source: String = "retroactive") -> ReaderTime {
        ReaderTime(id: id, startedAt: startedAt, endedAt: startedAt.map { $0 + durationSeconds * 1000 },
                   durationSeconds: durationSeconds, date: date, timezone: timezone, source: source, revisionId: revision,
                   startFraction: startFraction, endFraction: endFraction)
    }
}

extension BookDockServer {
    func archiveSessions(for content: ReadingContent, cursor: String? = nil, limit: Int = 50, dateScope: ArchiveDateScope = .init()) async throws -> ReadingBookOverview.SessionsPage {
        let scope = try readingScope(content)
        var query = dateScope.queryItems + [URLQueryItem(name: "limit", value: String(limit))]
        if let cursor { query.append(URLQueryItem(name: "cursor", value: cursor)) }
        return try await get(["reading-records", "book", scope.book, "sessions"], query: query)
    }

    func addArchiveTime(_ entry: ArchiveTimeInput, requestID: String, for content: ReadingContent) async throws -> ReaderTime? {
        struct Receipt: Decodable {
            let skipped: Bool?
            let id: String?
            let source: String?
        }
        let scope = try readingScope(content)
        var body = try entry.payload()
        body["bookId"] = scope.book
        if !scope.revision.isEmpty {
            body["revisionId"] = scope.revision
        }
        body["requestId"] = requestID
        body["expectedUserId"] = accountID
        body["source"] = "retroactive"
        body["replaceSessionIds"] = entry.replaceSessionIDs
        let receipt: Receipt = try await readingMutation("POST", ["reading-records"], body,
            query: [URLQueryItem(name: "receipt", value: "session")])
        if receipt.skipped == true { return nil }
        invalidateReadingBookOverview(for: content)
        guard let id = receipt.id else { throw ServerError.invalidResponse }
        return entry.localSession(id: id, revision: scope.revision, source: receipt.source ?? "retroactive")
    }

    func editArchiveTime(_ entry: ArchiveTimeInput, sessionID: String, for content: ReadingContent) async throws -> ReaderTime {
        _ = try readingScope(content)
        var body = try entry.payload()
        body.removeValue(forKey: "finished")
        let updated: ReaderTime = try await readingMutation("PUT", ["reading-records", "sessions", sessionID], body)
        invalidateReadingBookOverview(for: content)
        return updated
    }

    func deleteArchiveTime(_ sessionID: String, for content: ReadingContent) async throws {
        _ = try readingScope(content)
        try await bookLifecycle("DELETE", ["reading-records", "sessions", sessionID])
        invalidateReadingBookOverview(for: content)
    }

    func addArchiveCompletion(completedAt: Int, for content: ReadingContent) async throws -> ReadingBookOverview.Completion {
        let scope = try readingScope(content)
        let completion: ReadingBookOverview.Completion = try await readingMutation("POST", ["reading-records", "book", scope.book, "completions"], ["completedAt": completedAt])
        invalidateReadingBookOverview(for: content)
        return completion
    }

    func updateArchiveCompletion(id: String, completedAt: Int, for content: ReadingContent) async throws -> ReadingBookOverview.Completion {
        _ = try readingScope(content)
        let completion: ReadingBookOverview.Completion = try await readingMutation("PUT", ["reading-records", "completions", id], ["completedAt": completedAt])
        invalidateReadingBookOverview(for: content)
        return completion
    }

    func deleteArchiveCompletion(id: String, for content: ReadingContent) async throws {
        _ = try readingScope(content)
        try await bookLifecycle("DELETE", ["reading-records", "completions", id])
        invalidateReadingBookOverview(for: content)
    }

    func clearArchive(_ scope: ArchiveScope, for content: ReadingContent) async throws -> Bool {
        struct Receipt: Decodable { let remaining: Bool }
        let book = try readingScope(content).book
        let receipt: Receipt = try await readingMutation("DELETE", ["archive", "books", book], [:],
            query: [URLQueryItem(name: "scope", value: scope.rawValue)])
        _ = try readingScope(content)
        invalidateReadingBookOverview(for: content)
        return receipt.remaining
    }
}

enum ArchiveCommands {
    static func addTime(_ input: ArchiveTimeInput, requestID: String, content: ReadingContent,
                        server: BookDockServer?) async throws -> ReaderTime? {
        if case .server = content {
            guard let server else { throw ServerError.status(401) }
            return try await server.addArchiveTime(input, requestID: requestID, for: content)
        }
        _ = try input.payload()
        let time = input.localSession(id: requestID, revision: content.revisionID)
        let records = try DeviceReadingRecords(content: content).apply(.archiveTime(time, replacing: Set(input.replaceSessionIDs), finished: input.finished))
        return records.sessions.first { $0.id == requestID }
    }

    static func editTime(_ input: ArchiveTimeInput, original: ReaderTime, content: ReadingContent,
                         server: BookDockServer?) async throws {
        guard original.source != "auto", original.source != "legacy" || original.endedAt != nil else { throw ReaderServiceError.invalidInput }
        if case .server = content {
            guard let server else { throw ServerError.status(401) }
            _ = try await server.editArchiveTime(input, sessionID: original.id, for: content)
        } else {
            _ = try input.payload()
            _ = try DeviceReadingRecords(content: content).apply(.editTime(
                input.localSession(id: original.id, revision: original.revisionId ?? content.revisionID, source: original.source ?? "manual")))
        }
    }

    static func deleteTime(_ id: String, content: ReadingContent, server: BookDockServer?) async throws {
        if case .server = content {
            guard let server else { throw ServerError.status(401) }
            try await server.deleteArchiveTime(id, for: content)
        } else {
            _ = try DeviceReadingRecords(content: content).apply(.deleteTime(id))
        }
    }

    static func editNote(_ mark: ReaderMark, content: ReadingContent, server: BookDockServer?) async throws {
        if case .server = content {
            guard let server else { throw ServerError.status(401) }
            _ = try await server.editMark(mark, content: content)
        } else {
            _ = try DeviceReadingRecords(content: content).apply(.edit(mark))
        }
    }

    static func deleteNote(_ id: String, content: ReadingContent, server: BookDockServer?) async throws {
        if case .server = content {
            guard let server else { throw ServerError.status(401) }
            try await server.deleteMark(id, content: content)
        } else {
            _ = try DeviceReadingRecords(content: content).apply(.delete(id))
        }
    }

    static func batchDeleteNotes(_ ids: [String], content: ReadingContent,
                                 server: BookDockServer?) async throws -> CatalogCommands.BatchReceipt {
        let ids = Array(Set(ids)).sorted()
        guard !ids.isEmpty else { throw ReaderServiceError.invalidInput }
        if case .server = content {
            guard let server else { throw ServerError.status(401) }
            _ = try server.readingScope(content)
            let receipt = try await server.batchDeleteAnnotations(ids)
            return .init(succeeded: receipt.data.failed == 0 ? ids : [], instance: receipt.data, undo: receipt.undo)
        }
        let id = UUID().uuidString
        _ = try DeviceReadingRecords(content: content).apply(.batchDeleteWithUndo(markIDs: ids, receiptID: id))
        return .init(succeeded: ids, deviceAnnotationUndo: .device(bookKey: content.bookKey, revision: content.revisionID, id: id))
    }

    static func exportNotes(_ marks: [ReaderMark], bookTitle: String, format: ArchiveExportFormat) throws -> CatalogFile {
        let now = AutomaticReadingTimer.now
        let group = ArchiveTransfer.exportNotes(marks, bookID: "", title: bookTitle, author: NSNull(), fallbackDate: now)
        return try ArchiveTransfer.write(
            ["version": 1, "kind": "bookdock-data-export", "scope": "notes", "exportedAt": now, "books": [group], "reviews": []],
            scope: .notes, format: format, language: Locale.preferredLanguages.first ?? "zh-CN")
    }

    static func addCompletion(completedAt: Int, content: ReadingContent, server: BookDockServer?) async throws {
        if case .server = content {
            guard let server else { throw ServerError.status(401) }
            _ = try await server.addArchiveCompletion(completedAt: completedAt, for: content)
        } else {
            _ = try DeviceReadingRecords(content: content).apply(.addCompletion(completedAt))
        }
    }

    static func updateCompletion(id: String, completedAt: Int, content: ReadingContent, server: BookDockServer?) async throws {
        if case .server = content {
            guard let server else { throw ServerError.status(401) }
            _ = try await server.updateArchiveCompletion(id: id, completedAt: completedAt, for: content)
        } else {
            _ = try DeviceReadingRecords(content: content).apply(.updateCompletion(id: id, completedAt: completedAt))
        }
    }

    static func deleteCompletion(id: String, content: ReadingContent, server: BookDockServer?) async throws {
        if case .server = content {
            guard let server else { throw ServerError.status(401) }
            try await server.deleteArchiveCompletion(id: id, for: content)
        } else {
            _ = try DeviceReadingRecords(content: content).apply(.deleteCompletion(id))
        }
    }

    static func clear(_ scope: ArchiveScope, content: ReadingContent, server: BookDockServer?) async throws -> Bool {
        if case .server = content {
            guard let server else { throw ServerError.status(401) }
            return try await server.clearArchive(scope, for: content)
        }
        let records = try DeviceReadingRecords(content: content).apply(.clear(scope))
        return !records.sessions.isEmpty || !(records.completions ?? []).isEmpty || !records.marks.isEmpty || records.review != nil
    }

    static func conflictDetails(from error: Error) -> ReadingRecordConflictDetails? {
        if let overlap = error as? DeviceReadingRecords.ArchiveOverlap {
            return ReadingRecordConflictDetails(
                conflictingSessionIds: overlap.sessions.map(\.id),
                hasUnreplaceableConflicts: false
            )
        }
        if let serverError = error as? ServerError {
            return serverError.decodeDetails(ReadingRecordConflictDetails.self)
        }
        return nil
    }
}
