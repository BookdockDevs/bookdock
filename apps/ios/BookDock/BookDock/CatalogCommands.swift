import Foundation
import ImageIO
import UniformTypeIdentifiers

enum ServiceJSON: Codable {
    case string(String), number(Double), boolean(Bool), object([String: ServiceJSON]), array([ServiceJSON]), null

    init(from decoder: Decoder) throws {
        let value = try decoder.singleValueContainer()
        if value.decodeNil() { self = .null }
        else if let result = try? value.decode(Bool.self) { self = .boolean(result) }
        else if let result = try? value.decode(Double.self) { self = .number(result) }
        else if let result = try? value.decode(String.self) { self = .string(result) }
        else if let result = try? value.decode([String: Self].self) { self = .object(result) }
        else { self = .array(try value.decode([Self].self)) }
    }

    func encode(to encoder: Encoder) throws {
        var value = encoder.singleValueContainer()
        switch self {
        case .string(let text): try value.encode(text)
        case .number(let number): try value.encode(number)
        case .boolean(let flag): try value.encode(flag)
        case .object(let object): try value.encode(object)
        case .array(let values): try value.encode(values)
        case .null: try value.encodeNil()
        }
    }

    var json: Any {
        switch self {
        case .string(let value): value
        case .number(let value): value
        case .boolean(let value): value
        case .object(let value): value.mapValues(\.json)
        case .array(let value): value.map(\.json)
        case .null: NSNull()
        }
    }
}

struct CatalogUndo: Codable {
    let token: String
    let expiresAt: Int?
}

struct CatalogReceipt<Value: Decodable>: Decodable {
    let data: Value
    let undo: CatalogUndo?
}

struct CatalogBatchResult: Decodable {
    let succeeded: Int
    let failed: Int
    let failedIds: [String]?
}

struct CatalogFile {
    let url: URL
    let filename: String
}

enum BookCoverChange {
    case unchanged, set(URL), remove
}

struct MetadataLookupConfiguration: Decodable {
    struct Keys: Decodable {
        let googlebooks: String?
        let weread: String?
    }
    let googlebooks: Bool
    let weread: Bool
    let keys: Keys?
}

struct MetadataSearchCandidate: Decodable, Identifiable {
    let id: String
    let provider: String
    let title: String
    let authors: [String]
    let description: String?
    let publisher: String?
    let published: String?
    let isbn: String?
    let language: String?
    let coverUrl: String?
    let sourceUrl: String
    let series: String?
    let seriesIndex: String?
    let category: String?
    let tags: [String]?
}

struct PersonalMetadataSource: Decodable, Identifiable {
    enum Origin: String, Decodable { case github, zip }
    let sourceId: String
    let name: String
    let version: String
    let description: String?
    let author: String?
    let repository: String?
    let originType: Origin
    let originRef: String?
    let gitRef: String?
    let gitCommit: String?
    let hasIcon: Bool
    let hasDetail: Bool
    let createdAt: Int
    var id: String { sourceId }
}

extension BookDockServer {
    func catalogMutation<Value: Decodable>(_ method: String, _ path: [String],
                                            _ body: [String: Any]) async throws -> CatalogReceipt<Value> {
        guard let account else { throw ServerError.status(401) }
        var request = try request(path)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        let result = try await decode(CatalogReceipt<Value>.self, request)
        guard self.account == account else { throw ServerError.status(403) }
        return result
    }

    func updateBookVisibility(_ id: String, pinned: Bool? = nil, hidden: Bool? = nil) async throws -> ServerBook {
        var data: [String: Any] = [:]
        data["pinned"] = pinned
        data["hidden"] = hidden
        return try await readingMutation("PATCH", ["books", id], data)
    }

    func updateShelfVisibility(_ id: String, pinned: Bool? = nil, hidden: Bool? = nil) async throws -> ServerShelf {
        var data: [String: Any] = [:]
        data["pinned"] = pinned
        data["hidden"] = hidden
        return try await readingMutation("PUT", ["shelves", id], data)
    }

    func catalogSelection(ids: [String]) async throws -> ServiceJSON {
        try await readingMutation("POST", ["books", "batch", "selection"], ["ids": ids])
    }

    func organizeBooks(ids: [String], fields: [String: ServiceJSON]) async throws -> CatalogReceipt<CatalogBatchResult> {
        var body = fields.mapValues(\.json)
        body["ids"] = ids
        return try await catalogMutation("PATCH", ["books", "batch", "organize"], body)
    }

    func trashBooks(ids: [String], deleteReadingData: Bool = false) async throws -> CatalogReceipt<CatalogBatchResult> {
        try await catalogMutation("POST", ["books", "batch", "trash"], ["ids": ids, "deleteUserData": deleteReadingData])
    }

    func undoCatalogMutation(_ receipt: CatalogUndo) async throws {
        try await bookLifecycle("POST", ["undo", receipt.token])
    }

    func originalBookFile(_ book: ServerBook) async throws -> CatalogFile {
        guard book.readable, let account else { throw ServerError.status(401) }
        let path = book.format == "txt" ? "export.txt" : "file"
        var query = [URLQueryItem(name: "showHidden", value: "1")]
        if book.format == "txt" { query.append(URLQueryItem(name: "plain", value: "1")) }
        else if let revision = book.revisionId { query.append(URLQueryItem(name: "revisionId", value: revision)) }
        let (temporary, response) = try await session.download(for: request(["books", book.id, path], query: query))
        try check(response)
        guard self.account == account else { throw ServerError.status(403) }
        let filename = response.suggestedFilename.flatMap { name in
            name.lowercased().hasSuffix("." + book.format) ? (name as NSString).lastPathComponent : nil
        } ?? "\(book.title).\(book.format)"
        let destination = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString).appendingPathExtension(book.format)
        try FileManager.default.moveItem(at: temporary, to: destination)
        return CatalogFile(url: destination, filename: filename)
    }

    func bookMetadataSource(_ id: String) async throws -> ServiceJSON {
        try await get(["books", id, "metadata-source"])
    }

    func resetBookMetadata(_ id: String) async throws -> ServerBook {
        try await readingMutation("POST", ["books", id, "reset-metadata"], [:])
    }

    func saveBookWithCover(_ id: String, fields: [String: Any], cover: URL) async throws -> ServerBook {
        let access = cover.startAccessingSecurityScopedResource()
        defer { if access { cover.stopAccessingSecurityScopedResource() } }
        guard let source = CGImageSourceCreateWithURL(cover as CFURL, nil),
              let identifier = CGImageSourceGetType(source), let type = UTType(identifier as String),
              [.jpeg, .png, .webP].contains(type), let mime = type.preferredMIMEType else {
            throw ReaderServiceError.invalidInput
        }
        var payload = fields
        payload["cover"] = "replace"
        return try await uploadCatalogForm(["books", id, "save"], jsonField: "payload", values: payload,
                                          files: [CatalogUploadPart(name: "cover", file: cover, mime: mime)])
    }

    func metadataConfiguration() async throws -> MetadataLookupConfiguration {
        try await get(["integrations", "metadata-lookup", "config"])
    }

    func updateMetadataConfiguration(provider: String, key: String?) async throws -> MetadataLookupConfiguration {
        try await readingMutation("PUT", ["integrations", "metadata-lookup", "config"],
                                  ["provider": provider, "key": key as Any? ?? NSNull()])
    }

    func searchMetadata(provider: String, query: String, weReadScope: String? = nil) async throws -> [MetadataSearchCandidate] {
        var fields: [String: Any] = ["provider": provider, "query": query]
        fields["weReadScope"] = weReadScope
        return try await readingMutation("POST", ["integrations", "metadata-lookup", "search"], fields)
    }

    func metadataDetail(provider: String, id: String) async throws -> MetadataSearchCandidate {
        try await readingMutation("POST", ["integrations", "metadata-lookup", "detail"], ["provider": provider, "id": id])
    }

    func testMetadataConnection(provider: String, key: String? = nil) async throws -> Bool {
        struct Result: Decodable { let success: Bool }
        var fields: [String: Any] = ["provider": provider]
        fields["key"] = key
        let result: Result = try await readingMutation("POST", ["integrations", "metadata-lookup", "test"], fields)
        return result.success
    }

    func metadataCover(provider: String, url: URL) async throws -> Data {
        let (data, response) = try await session.data(for: request(["integrations", "metadata-lookup", "cover"],
            query: [URLQueryItem(name: "provider", value: provider), URLQueryItem(name: "url", value: url.absoluteString)]))
        try check(response, data: data)
        guard response.mimeType?.hasPrefix("image/") == true else { throw ServerError.invalidResponse }
        return data
    }

    func metadataSources() async throws -> [PersonalMetadataSource] {
        try await get(["integrations", "personal-sources"])
    }

    func installMetadataSource(githubURL: URL) async throws -> PersonalMetadataSource {
        try await readingMutation("POST", ["integrations", "personal-sources", "install", "github"],
                                  ["url": githubURL.absoluteString])
    }

    func installMetadataSource(zip: URL) async throws -> PersonalMetadataSource {
        try await uploadCatalogForm(["integrations", "personal-sources", "install", "zip"],
                                    files: [CatalogUploadPart(name: "file", file: zip, mime: "application/zip")])
    }

    func metadataSourceIcon(_ id: String) async throws -> Data {
        guard let account else { throw ServerError.status(401) }
        let (data, response) = try await session.data(for: request(["integrations", "personal-sources", id, "icon"]))
        try check(response, data: data)
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        guard response.mimeType?.hasPrefix("image/") == true else { throw ServerError.invalidResponse }
        return data
    }

    func removeMetadataSource(_ id: String) async throws {
        try await bookLifecycle("DELETE", ["integrations", "personal-sources", id])
    }
}

enum CatalogCommands {
    static func exportOriginal(_ item: LibraryBookItem, server: BookDockServer?) async throws -> CatalogFile {
        if let book = item.deviceBook {
            let current = try DeviceLibrary.book(book.id)
            guard current.catalogRemoved != true, current.deletedAt == nil else { throw CocoaError(.fileNoSuchFile) }
            let source = current.directory.appendingPathComponent(current.format == "txt" ? "original.txt" : "book.epub")
            let copy = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString).appendingPathExtension(current.format)
            try FileManager.default.copyItem(at: source, to: copy)
            return CatalogFile(url: copy, filename: (current.fileName as NSString).lastPathComponent)
        }
        guard let book = item.serverBook, let server else { throw ServerError.status(401) }
        return try await server.originalBookFile(book)
    }

    struct Issue {
        let id: String
        let error: Error
    }

    struct BatchReceipt {
        var succeeded: [String] = []
        var issues: [Issue] = []
        var instance: CatalogBatchResult?
        var undo: CatalogUndo?
        var deviceAnnotationUndo: AnnotationCommands.Deletion?
        var expectedDeletedAt: [UUID: Int] = [:]
    }

    static func organize(_ items: [LibraryBookItem], server: BookDockServer?, fields: [String: ServiceJSON],
                         updateDevice: (DeviceBook) throws -> Void) async -> BatchReceipt {
        var result = BatchReceipt()
        for item in items {
            guard let book = item.deviceBook else { continue }
            do {
                try updateDevice(book)
                result.succeeded.append(item.id)
            } catch { result.issues.append(Issue(id: item.id, error: error)) }
        }
        let online = items.compactMap(\.serverBook)
        if !online.isEmpty {
            do {
                guard let server, online.allSatisfy({ $0.sharedLibraryId == nil }) else { throw ServerError.status(403) }
                let receipt = try await server.organizeBooks(ids: online.map(\.id), fields: fields)
                result.instance = receipt.data
                result.undo = receipt.undo
            } catch {
                result.issues += online.map { Issue(id: "server:" + $0.id, error: error) }
            }
        }
        return result
    }
}
