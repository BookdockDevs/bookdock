import CryptoKit
import Foundation

final class BookTransfer {
    private struct Pending: Codable {
        let requestID: String
        let digest: String
        var preserveDeviceCopy: Bool? = nil
        var serverBook: ServerBook? = nil
    }

    struct Result {
        let serverBook: ServerBook
        let removedDeviceCopy: Bool
    }

    enum TransferError: LocalizedError {
        case automaticReadingPending
        case tooManyIdeaImages

        var errorDescription: String? {
            switch self {
            case .automaticReadingPending:
                bookDockText("此书还有待结算的自动阅读记录，请稍后再迁移。")
            case .tooManyIdeaImages:
                bookDockText("想法图片数量超过迁移上限。")
            }
        }
    }

    static let shared = BookTransfer(directory: .applicationSupportDirectory.appending(component: "BookDock/Transfers"))
    private let directory: URL
    private var active = Set<UUID>()

    init(directory: URL) { self.directory = directory }

    func migrate(_ id: UUID, server: BookDockServer, removeDeviceCopy: Bool = true,
                 onProgress: (@Sendable (UploadTransferProgress) -> Void)? = nil) async throws -> Result {
        try await BackgroundTaskGuard.run(name: "BookDock.BookTransfer") {
            try await performMigrate(id, server: server, removeDeviceCopy: removeDeviceCopy, onProgress: onProgress)
        }
    }

    private func performMigrate(_ id: UUID, server: BookDockServer, removeDeviceCopy: Bool,
                                onProgress: (@Sendable (UploadTransferProgress) -> Void)?) async throws -> Result {
        guard let account = server.account else { throw ServerError.status(401) }
        guard active.insert(id).inserted else { throw ReaderServiceError.busy }
        defer { active.remove(id) }
        onProgress?(UploadTransferProgress(phase: .preparing))
        let journal = directory.appending(component: ReadingContent.hash([account.instance.absoluteString, account.id, id.uuidString]) + ".json")
        let previous: Pending?
        do { previous = try JSONDecoder().decode(Pending.self, from: Data(contentsOf: journal)) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile { previous = nil }
        if let confirmed = previous?.serverBook, previous?.preserveDeviceCopy == true {
            try FileManager.default.removeItem(at: journal)
            return Result(serverBook: confirmed, removedDeviceCopy: false)
        }
        let book: DeviceBook
        do { book = try DeviceLibrary.book(id) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile && previous?.serverBook != nil {
            guard let confirmed = previous?.serverBook else { throw error }
            try FileManager.default.removeItem(at: journal)
            return Result(serverBook: confirmed, removedDeviceCopy: true)
        }
        if let confirmed = previous?.serverBook, book.catalogRemoved == true {
            if book.purgePending == true {
                try DeviceLibrary.purge(id)
            }
            try FileManager.default.removeItem(at: journal)
            return Result(serverBook: confirmed, removedDeviceCopy: true)
        }
        guard (book.deletedAt == nil || previous?.serverBook != nil), book.catalogRemoved != true else {
            throw CocoaError(.fileNoSuchFile)
        }
        let source = book.directory.appending(component: book.format == "txt" ? "original.txt" : "book.epub")
        let cover = book.directory.appending(component: "cover.jpg")
        let hasCover = FileManager.default.fileExists(atPath: cover.path)
        let requestID = previous?.requestID ?? UUID().uuidString
        // Loading device records settles expired drafts before capturing the transfer digest.
        let records = try DeviceReadingRecords(content: book.content).load()
        if previous == nil && (records.automaticDraft != nil || records.manualDraft != nil) { throw TransferError.automaticReadingPending }
        let payload = try transferPayload(book, records: records, requestID: requestID, account: account)
        let ideaImages = records.marks.filter { $0.type == .note }.map { $0.images ?? [] }
        guard ideaImages.allSatisfy({ $0.count <= NativeDomain.limits.transferImagesPerNote }), ideaImages.reduce(0, { $0 + $1.count }) <= NativeDomain.limits.transferImages else {
            throw TransferError.tooManyIdeaImages
        }
        let fileHash = try await Task.detached { try Self.fileHash(source) }.value
        let digest = try Self.digest(payload, source: fileHash, cover: hasCover ? Self.fileHash(cover) : nil)
        var entry = previous ?? Pending(requestID: requestID, digest: digest)
        if entry.digest != digest || records.automaticDraft != nil || records.manualDraft != nil || !removeDeviceCopy {
            // Either submission may win a retry with edited data, so never purge its local copy.
            entry.preserveDeviceCopy = true
        }
        if previous == nil {
            try await server.checkTransferDuplicate(digest: fileHash, format: book.format)
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        }
        try Task.checkCancellation()
        guard server.account == account else { throw ServerError.status(403) }
        try JSONEncoder().encode(entry).write(to: journal, options: .atomic)
        let receipt: ServerBook
        if let confirmed = entry.serverBook { receipt = confirmed }
        else {
            var files = [CatalogUploadPart(name: "file", file: source, mime: book.format == "txt" ? "text/plain" : "application/epub+zip",
                                           filename: book.fileName)]
            if hasCover { files.append(CatalogUploadPart(name: "cover", file: cover, mime: "image/jpeg")) }
            let imageStore = ReadingImageStore(content: book.content)
            files += try ideaImages.flatMap { $0 }.map { image in
                CatalogUploadPart(name: "image_\(image.id)", file: try imageStore.file(image), mime: image.mimeType, filename: image.name)
            }
            receipt = try await server.importDeviceBook(payload, files: files, requestID: requestID, onProgress: onProgress)
            entry.serverBook = receipt
            try JSONEncoder().encode(entry).write(to: journal, options: .atomic)
        }
        if entry.preserveDeviceCopy == true {
            try FileManager.default.removeItem(at: journal)
            return Result(serverBook: receipt, removedDeviceCopy: false)
        }
        let latest = try DeviceLibrary.book(id)
        let latestCover = FileManager.default.fileExists(atPath: cover.path) ? try Self.fileHash(cover) : nil
        let latestRecords = try DeviceReadingRecords(content: latest.content).load()
        let unchanged = try latestRecords.automaticDraft == nil && latestRecords.manualDraft == nil &&
            (Self.digest(transferPayload(latest, records: latestRecords, requestID: requestID, account: account),
                             source: Self.fileHash(source), cover: latestCover) == digest)
        var removed = false
        if unchanged && latest.catalogRemoved != true && server.account == account && !Task.isCancelled {
            if latest.deletedAt == nil { try DeviceLibrary.trash(id) }
            try DeviceLibrary.purge(id, deleteReadingData: true)
            removed = true
        }
        try FileManager.default.removeItem(at: journal)
        return Result(serverBook: receipt, removedDeviceCopy: removed)
    }

    private func transferPayload(_ book: DeviceBook, records: ReaderDeviceRecords, requestID: String,
                                 account: ServerAccount) throws -> [String: Any] {
        let membership = try DeviceCatalogStore().load().membership[book.id.uuidString]
        let revision = book.content.revisionID
        let created = book.createdAt ?? 0
        let updated = max(created, records.lastReadAt ?? 0)
        let metadata = try JSONSerialization.jsonObject(with: JSONEncoder().encode(book.effectiveMetadata))
        var catalog: [String: Any] = ["metadata": metadata, "tags": membership?.tags ?? [], "hidden": book.hidden == true]
        catalog["categoryPath"] = membership?.categoryPath
        if book.pinned == true { catalog["pinnedAt"] = created }
        var fields: [String: Any] = [
            "title": book.title, "authors": book.authors ?? [], "format": book.format, "fileName": book.fileName,
            "contentId": revision, "createdAt": created, "updatedAt": updated, "catalog": catalog
        ]
        if book.format == "txt",
           let data = try? Data(contentsOf: book.activePublicationDirectory.appending(component: "txt.json")),
           let facts = try JSONSerialization.jsonObject(with: data) as? [String: Any] {
            fields["txtChapters"] = facts["chapters"]
            fields["txtRulePatterns"] = (facts["ruleSelection"] as? [String: Any])?["patterns"]
        }
        var state: [String: Any] = ["readStatus": records.status.rawValue, "coverageIntervals": []]
        if let cfi = UserDefaults.standard.string(forKey: book.content.positionKey) {
            guard cfi.utf16.count <= 2_000 else { throw ReaderServiceError.invalidInput }
            state["cfi"] = cfi
            state["positionContentId"] = revision
        }
        state["fraction"] = records.fraction
        state["lastReadAt"] = records.lastReadAt
        let ruleState = try ReadingRules.deviceRules()
        let pointRules: [[String: Any]] = ruleState.replacements.compactMap { rule in
            guard rule.matchType == "point", rule.bookId?.lowercased() == book.id.uuidString.lowercased(),
                  let href = rule.spineHref, let offset = rule.textOffset, let original = rule.originalText else { return nil }
            return ["name": rule.name.map { $0 as Any } ?? NSNull(), "group": rule.group.map { $0 as Any } ?? NSNull(),
                    "replacement": rule.replacement ?? "", "spineHref": href, "textOffset": offset, "originalText": original,
                    "contentId": rule.revisionId.map { $0 as Any } ?? NSNull(), "enabled": rule.enabled,
                    "relocation": rule.revisionId == revision ? "ok" : "unresolved", "createdAt": created, "updatedAt": created]
        }
        let deviceRuleIDs = Set(ruleState.replacements.map(\.id))
        let otherAccountRuleIDs = Set((ruleState.uploadedReplacements ?? [:]).values.filter { $0.account != account }.map(\.id))
        let serverOverrides = (ruleState.overrides[book.content.bookKey] ?? [:]).filter {
            !deviceRuleIDs.contains($0.key) && !otherAccountRuleIDs.contains($0.key)
        }
        var payload: [String: Any] = [
            "requestId": requestID, "book": fields, "state": state,
            "notes": records.marks.map { mark -> [String: Any] in
                var note: [String: Any] = ["id": mark.id, "kind": mark.type == .note ? "idea" : mark.type.rawValue,
                    "createdAt": mark.createdAt ?? created, "updatedAt": mark.updatedAt ?? created]
                note["chapter"] = mark.chapter
                note["href"] = mark.chapterHref
                note["cfi"] = mark.cfiRange ?? mark.cfiAnchor
                note["contentId"] = mark.revisionId ?? revision
                if mark.type == .bookmark {
                    note["title"] = String(decoding: mark.text.utf16.prefix(500), as: UTF16.self)
                    note["context"] = mark.contextText
                } else { note["text"] = mark.text }
                if mark.type == .highlight { note["style"] = mark.style; note["color"] = mark.color }
                if mark.type == .note {
                    note["body"] = mark.note
                    note["imageIds"] = mark.images.map { $0.map(\.id) }
                }
                return note
            },
            "sessions": try records.sessions.map { try Self.session($0) },
            "pointRules": pointRules, "replacementOverrides": serverOverrides,
            "completions": (records.completions ?? []).map {
                ["completedAt": $0.completedAt, "createdAt": $0.createdAt]
            }
        ]
        if let review = records.review {
            payload["review"] = ["ratingHalves": review.ratingHalves.map { $0 as Any } ?? NSNull(),
                                 "title": review.title, "body": review.body, "bodyFormat": review.bodyFormat.rawValue,
                                 "createdAt": review.createdAt, "updatedAt": review.updatedAt]
        }
        return payload
    }

    static func session(_ time: ReaderTime) throws -> [String: Any] {
        var body: [String: Any] = [
            "requestId": time.id,
            "source": time.source ?? "manual", "date": time.date, "durationSeconds": time.durationSeconds,
            "startedAt": time.startedAt.map { $0 as Any } ?? NSNull(),
            "fragments": try JSONSerialization.jsonObject(with: JSONEncoder().encode(time.fragments ?? [])),
            "coverage": time.coverage ?? []
        ]
        body["endedAt"] = time.endedAt
        body["timezone"] = time.timezone
        body["contentId"] = time.revisionId
        body["startCfi"] = time.startCfi
        body["endCfi"] = time.endCfi
        body["startFraction"] = time.startFraction
        body["endFraction"] = time.endFraction
        return body
    }

    private static func digest(_ payload: [String: Any], source: String, cover: String?) throws -> String {
        let bytes = try JSONSerialization.data(withJSONObject: payload, options: .sortedKeys)
        return ReadingContent.hash([bytes.base64EncodedString(), source, cover ?? ""])
    }

    private nonisolated static func fileHash(_ url: URL) throws -> String {
        let file = try FileHandle(forReadingFrom: url)
        defer { try? file.close() }
        var hash = SHA256()
        while let bytes = try file.read(upToCount: 512 * 1024), !bytes.isEmpty {
            try Task.checkCancellation()
            hash.update(data: bytes)
        }
        return hash.finalize().map { String(format: "%02x", $0) }.joined()
    }
}

extension BookDockServer {
    func checkTransferDuplicate(digest: String, format: String) async throws {
        struct Duplicate: Decodable { let duplicated: Bool }
        let duplicate: Duplicate = try await readingMutation("POST", ["books", "duplicate-check"],
            ["sha256": digest, "format": format])
        if duplicate.duplicated { throw ServerError.api(409, code: "BOOK_DUPLICATE", message: "This book already exists.") }
    }

    func importDeviceBook(_ payload: [String: Any], files: [CatalogUploadPart], requestID: String,
                          onProgress: (@Sendable (UploadTransferProgress) -> Void)? = nil) async throws -> ServerBook {
        struct Receipt: Decodable { let book: ServerBook; let requestId: String }
        let receipt: Receipt = try await uploadCatalogForm(["books", "import-from-local"], jsonField: "payload",
                                                          values: payload, files: files, onProgress: onProgress)
        guard receipt.requestId == requestID else { throw ServerError.invalidResponse }
        return receipt.book
    }
}
