import Foundation

extension BookDockServer {
    func books(filter: BookQueryFilter = BookQueryFilter(), trash: Bool = false, limit: Int? = nil) async throws -> [ServerBook] {
        var result: [ServerBook] = []
        var page = 1
        while true {
            var query = pagination(page)
            query.append(URLQueryItem(name: "sortBy", value: filter.sortBy.rawValue))
            query.append(URLQueryItem(name: "sortOrder", value: filter.sortOrder.rawValue))
            if trash { query.append(URLQueryItem(name: "trash", value: "1")) }
            let trimmed = filter.search.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                query.append(URLQueryItem(name: "search", value: trimmed))
                if filter.searchScope == .full {
                    query.append(URLQueryItem(name: "searchScope", value: filter.searchScope.rawValue))
                }
            }
            if let shelfId = filter.shelfId { query.append(URLQueryItem(name: "shelfId", value: shelfId)) }
            if filter.categoryPath == [] {
                query.append(URLQueryItem(name: "category", value: "none"))
            } else if let categoryPath = filter.categoryPath,
               let data = try? JSONEncoder().encode(categoryPath),
               let encoded = String(data: data, encoding: .utf8) {
                query.append(URLQueryItem(name: "category", value: encoded))
            }
            if let tag = filter.tag { query.append(URLQueryItem(name: "tag", value: tag)) }
            if let format = filter.format { query.append(URLQueryItem(name: "format", value: format)) }
            if let readStatus = filter.readStatus { query.append(URLQueryItem(name: "readStatus", value: readStatus.rawValue)) }
            if let author = filter.author { query.append(URLQueryItem(name: "author", value: author)) }
            if let series = filter.series { query.append(URLQueryItem(name: "series", value: series)) }
            if filter.showHidden { query.append(URLQueryItem(name: "showHidden", value: "1")) }
            let response = try await decode(Page.self, request(["books"], query: query))
            result.append(contentsOf: response.data.filter(\.readable))
            if let limit, result.count >= limit { return Array(result.prefix(limit)) }
            if response.data.isEmpty || page * response.pageSize >= response.total { return result }
            page += 1
        }
    }

    @discardableResult
    func moveToTrash(_ id: String, deleteReadingData: Bool = false) async throws -> CatalogUndo? {
        let receipt = try await trashBooks(ids: [id], deleteReadingData: deleteReadingData)
        guard receipt.data.succeeded == 1 else { throw ServerError.api(409, code: "BOOK_NOT_FOUND", message: "This book could not be moved to the trash.") }
        return receipt.undo
    }

    func removeCollectedBook(_ id: String, deleteReadingData: Bool) async throws {
        let query = deleteReadingData ? [URLQueryItem(name: "deleteUserData", value: "true")] : []
        try await bookLifecycle("DELETE", ["books", id], query: query)
    }

    func restoreBook(_ id: String) async throws { try await bookLifecycle("POST", ["books", id, "restore"]) }
    func permanentlyDeleteBook(_ id: String, deletedAt: Int) async throws {
        guard try await books(trash: true).contains(where: { $0.id == id && $0.deletedAt == deletedAt }) else {
            throw ServerError.status(409)
        }
        try await purgeBook(id, expectedDeletedAt: deletedAt)
    }

    func purgeBook(_ id: String, expectedDeletedAt deletedAt: Int) async throws {
        try await bookLifecycle("DELETE", ["books", id, "permanent"], query: [URLQueryItem(name: "expectedDeletedAt", value: String(deletedAt))])
    }

    func bookLifecycle(_ method: String, _ path: [String], query: [URLQueryItem] = []) async throws {
        var request = try request(path, query: query)
        request.httpMethod = method
        let (data, response) = try await requestScheduler.data(for: request, priority: .foreground, using: session)
        try check(response, data: data)
    }

    func upload(_ file: URL, allowCorresponding: Bool = false,
                onProgress: (@Sendable (UploadTransferProgress) -> Void)? = nil) async throws -> UploadResult {
        guard accountID != nil else { throw ServerError.status(401) }
        onProgress?(UploadTransferProgress(phase: .preparing))
        let account = try await currentAccount()
        let instance = try await instanceInfo()
        guard account.role == "owner" || instance.allowUserUpload != false else { throw ServerError.status(403) }
        let maxBytes = min(ReadingPublication.maxFileSize, instance.uploadMaxBytes ?? ReadingPublication.maxFileSize)
        let boundary = UUID().uuidString
        let payload = try await Task.detached(priority: .userInitiated) {
            try Self.uploadPayload(file, boundary: boundary, allowCorresponding: allowCorresponding, maxBytes: maxBytes)
        }.value
        defer { try? FileManager.default.removeItem(at: payload) }
        try Task.checkCancellation()
        var request = try request(["books"])
        request.httpMethod = "POST"
        request.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        let delegate = onProgress.map(UploadProgressDelegate.init(onProgress:))
        let (data, response) = try await session.upload(for: request, fromFile: payload, delegate: delegate)
        try check(response, data: data)
        return try JSONDecoder().decode(UploadResult.self, from: data)
    }

    nonisolated static func uploadPayload(_ file: URL, boundary: String, allowCorresponding: Bool, maxBytes: Int) throws -> URL {
        let accessing = file.startAccessingSecurityScopedResource()
        defer { if accessing { file.stopAccessingSecurityScopedResource() } }
        let format = file.pathExtension.lowercased()
        guard ["epub", "txt"].contains(format) else { throw PublicationError.unsupported }
        let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size > 0, size <= maxBytes else { throw PublicationError.size }
        let filename = file.lastPathComponent.map { character in
            character == "\"" || character == "\\" || character.isNewline ? "_" : String(character)
        }.joined()
        let mime = format == "epub" ? "application/epub+zip" : "text/plain"
        let payload = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try Data().write(to: payload, options: .withoutOverwriting)
        do {
            let output = try FileHandle(forWritingTo: payload)
            defer { try? output.close() }
            let input = try FileHandle(forReadingFrom: file)
            defer { try? input.close() }
            if allowCorresponding {
                try output.write(contentsOf: Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"allowCorresponding\"\r\n\r\ntrue\r\n".utf8))
            }
            try output.write(contentsOf: Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"\(filename)\"\r\nContent-Type: \(mime)\r\n\r\n".utf8))
            var copied = 0
            while let chunk = try input.read(upToCount: 512 * 1024), !chunk.isEmpty {
                copied += chunk.count
                guard copied <= size else { throw PublicationError.size }
                try output.write(contentsOf: chunk)
            }
            guard copied == size else { throw PublicationError.size }
            try output.write(contentsOf: Data("\r\n--\(boundary)--\r\n".utf8))
            return payload
        } catch {
            try? FileManager.default.removeItem(at: payload)
            throw error
        }
    }

    func allLibraries() async throws -> (privateLibrary: ServerLibrary?, shared: [ServerLibrary]) {
        let libraries: [ServerLibrary] = try await get(["libraries"])
        return (libraries.first { $0.type == "private" }, libraries.filter { $0.type == "shared" })
    }

    func libraries() async throws -> [ServerLibrary] {
        try await allLibraries().shared
    }

    func renamePrivateLibrary(_ libraryID: String, name: String) async throws -> ServerLibrary {
        try await readingMutation("PATCH", ["libraries", libraryID], ["name": name])
    }

    func joinLibrary(_ libraryID: String, accessPassword: String? = nil) async throws -> LibraryJoinReceipt {
        var body: [String: Any] = [:]
        if let accessPassword, !accessPassword.isEmpty {
            body["accessPassword"] = accessPassword
        }
        return try await readingMutation("POST", ["libraries", libraryID, "join"], body)
    }

    func previewLibraryInvite(token: String) async throws -> LibraryInvitePreview {
        try await readingMutation("POST", ["libraries", "invites", "preview"], ["token": token])
    }

    func joinLibraryByInvite(token: String) async throws -> LibraryInviteJoinReceipt {
        try await readingMutation("POST", ["libraries", "invites", "join"], ["token": token])
    }

    func shelves(showHidden: Bool = false) async throws -> [ServerShelf] {
        try await get(["shelves"], query: showHidden ? [URLQueryItem(name: "showHidden", value: "1")] : [])
    }

    func createShelf(name: String) async throws -> ServerShelf {
        try await readingMutation("POST", ["shelves"], ["name": name])
    }

    func renameShelf(_ shelfID: String, name: String) async throws -> ServerShelf {
        try await readingMutation("PUT", ["shelves", shelfID], ["name": name])
    }

    func deleteShelf(_ shelfID: String) async throws {
        var request = try request(["shelves", shelfID])
        request.httpMethod = "DELETE"
        let (data, response) = try await requestScheduler.data(for: request, priority: .foreground, using: session)
        try check(response, data: data)
    }

    func categories(in libraryID: String, showHidden: Bool = false) async throws -> [ServerCategory] {
        try await get(["libraries", libraryID, "categories"], query: showHidden ? [URLQueryItem(name: "showHidden", value: "1")] : [])
    }

    func tags(in libraryID: String? = nil, showHidden: Bool = false) async throws -> [ServerTag] {
        let path = libraryID.map { ["libraries", $0, "tags"] } ?? ["tags"]
        return try await get(path, query: showHidden ? [URLQueryItem(name: "showHidden", value: "1")] : [])
    }

    func privateCatalogCategories(in libraryID: String) async throws -> (all: [ServerCategory], visible: [ServerCategory]) {
        async let all = categories(in: libraryID, showHidden: true)
        async let visible = categories(in: libraryID)
        return try await (all, visible)
    }

    func privateCatalogTags() async throws -> (all: [ServerTag], visible: [ServerTag]) {
        async let all = tags(showHidden: true)
        async let visible = tags()
        return try await (all, visible)
    }

    func books(in library: ServerLibrary, filter: BookQueryFilter = BookQueryFilter()) async throws -> [ServerBook] {
        var result: [ServerBook] = []
        var page = 1
        while true {
            var query = pagination(page)
            query.append(URLQueryItem(name: "sortBy", value: filter.sortBy.rawValue))
            query.append(URLQueryItem(name: "sortOrder", value: filter.sortOrder.rawValue))
            let trimmed = filter.search.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                query.append(URLQueryItem(name: "q", value: trimmed))
                if filter.searchScope == .full {
                    query.append(URLQueryItem(name: "searchScope", value: filter.searchScope.rawValue))
                }
            }
            if filter.categoryPath == [] {
                query.append(URLQueryItem(name: "category", value: "none"))
            } else if let categoryPath = filter.categoryPath,
               let data = try? JSONEncoder().encode(categoryPath),
               let encoded = String(data: data, encoding: .utf8) {
                query.append(URLQueryItem(name: "category", value: encoded))
            }
            if filter.categoryPath?.isEmpty == false {
                query.append(URLQueryItem(name: "categoryScope", value: filter.categoryDirectOnly ? "direct" : "subtree"))
            }
            if let tag = filter.tag { query.append(URLQueryItem(name: "tag", value: tag)) }
            if let format = filter.format { query.append(URLQueryItem(name: "format", value: format)) }
            if let author = filter.author { query.append(URLQueryItem(name: "author", value: author)) }
            if let series = filter.series { query.append(URLQueryItem(name: "series", value: series)) }
            let response: CatalogPage = try await get(["libraries", library.id, "books"], query: query)
            for work in response.items {
                let versions = work.readableVersions
                if let version = versions.first(where: { $0.id == work.defaultVersionLinkId }) ?? versions.first {
                    result.append(work.serverBook(for: version, libraryID: library.id))
                }
            }
            if response.items.isEmpty || page * response.pageSize >= response.total { return result }
            page += 1
        }
    }

    func sharedWork(libraryID: String, workID: String) async throws -> CatalogPage.Work {
        try await get(["libraries", libraryID, "books", workID])
    }

    func coverData(for bookID: String, archive: Bool = false, tier: CoverTier = .medium) async -> Data? {
        try? await fetchCoverData(for: bookID, archive: archive, tier: tier)
    }

    func fetchCoverData(
        for bookID: String,
        archive: Bool,
        tier: CoverTier = .medium,
        priority: RequestPriority = .background
    ) async throws -> Data? {
        guard accountID != nil else { return nil }
        let route = archive ? ["archive", "books", bookID, "cover"] : ["books", bookID, "cover"]
        let query = [URLQueryItem(name: "size", value: tier.rawValue)]
        let request = try request(route, query: query)
        let (data, response) = try await requestScheduler.data(for: request, priority: priority, using: session)
        guard let http = response as? HTTPURLResponse else { throw ServerError.invalidResponse }
        if [401, 403, 404].contains(http.statusCode) { return nil }
        guard (200..<300).contains(http.statusCode) else { throw ServerError.status(http.statusCode) }
        guard !data.isEmpty else { throw ServerError.invalidResponse }
        return data
    }

    func detail(for bookID: String) async throws -> ServerBook {
        try await get(["books", bookID])
    }

    func bookDetail(for bookID: String) async throws -> ServerBookDetail {
        let req = try request(["books", bookID])
        let (data, response) = try await session.data(for: req)
        try check(response, data: data)

        struct BookMetaPayload: Decodable {
            let bookmeta: DeviceBookMetadata?
            let wordCount: Int?
        }
        struct SourceMarker: Decodable {}
        struct DetailPayload: Decodable {
            let kind: String?
            let authors: [String]?
            let meta: BookMetaPayload?
            let source: SourceMarker?
            let descriptionOverride: String?
            let descriptionOverridden: Bool?
        }

        let book = try JSONDecoder().decode(Envelope<ServerBook>.self, from: data).data
        let extra = try JSONDecoder().decode(Envelope<DetailPayload>.self, from: data).data

        var rawBookmeta: [String: Any] = [:]
        if let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let dataObj = root["data"] as? [String: Any],
           let metaObj = dataObj["meta"] as? [String: Any],
           let bmObj = metaObj["bookmeta"] as? [String: Any] {
            rawBookmeta = bmObj
        }

        let fallbackAuthors: [String] = {
            if let list = extra.authors, !list.isEmpty { return list }
            let trimmed = book.author?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return trimmed.isEmpty ? [] : [trimmed]
        }()

        var metadata = extra.meta?.bookmeta ?? DeviceBookMetadata()
        if metadata.title == nil { metadata.title = book.title }
        if metadata.authors == nil, !fallbackAuthors.isEmpty { metadata.authors = fallbackAuthors }

        return ServerBookDetail(
            book: book,
            authors: fallbackAuthors,
            metadata: metadata,
            rawBookmeta: rawBookmeta,
            wordCount: extra.meta?.wordCount,
            isCollectedShared: extra.kind.map { $0 == "shared" } ?? (extra.source != nil),
            descriptionOverride: extra.descriptionOverride,
            descriptionOverridden: extra.descriptionOverridden ?? (extra.descriptionOverride != nil)
        )
    }

    func savePrivateBook(_ bookID: String, book: [String: Any]? = nil, organization: [String: Any]? = nil,
                         cover: BookCoverChange = .unchanged) async throws -> ServerBook {
        try await savePrivateBookReceipt(bookID, book: book, organization: organization, cover: cover).data
    }

    func savePrivateBookReceipt(_ bookID: String, book: [String: Any]? = nil, organization: [String: Any]? = nil,
                                cover: BookCoverChange = .unchanged) async throws -> CatalogReceipt<ServerBook> {
        var payload: [String: Any] = [:]
        if let book { payload["book"] = book }
        if let organization { payload["organization"] = organization }
        switch cover {
        case .unchanged: break
        case .remove: payload["cover"] = "remove"
        case .set(let file):
            return try await saveBookWithCoverReceipt(bookID, fields: payload, cover: file)
        }
        return try await catalogMutation("POST", ["books", bookID, "save"], payload)
    }

    func updateReadStatus(_ status: ReaderReadStatus, for bookID: String) async throws -> ServerBook {
        try await readingMutation("PATCH", ["books", bookID], ["readStatus": status.rawValue])
    }

    func collectVersion(libraryID: String, versionLinkID: String) async throws -> Bool {
        struct CollectResult: Decodable {
            let alreadyExists: Bool?
        }
        let result: CollectResult = try await readingMutation("POST", ["libraries", libraryID, "versions", versionLinkID, "collect"], [:])
        return result.alreadyExists ?? false
    }

}
