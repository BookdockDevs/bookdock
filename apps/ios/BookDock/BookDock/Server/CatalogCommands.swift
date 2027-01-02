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

enum DirectoryRow: Identifiable {
    case shelf(ServerShelf)
    case category(ServerCategory)
    case tag(ServerTag)

    var kind: DirectoryKind {
        switch self {
        case .shelf: .shelf
        case .category: .category
        case .tag: .tag
        }
    }

    var key: String {
        switch self {
        case .shelf(let shelf): shelf.id
        case .category(let category): category.id
        case .tag(let tag): tag.name
        }
    }

    var id: Data { Data(key.utf8) }

    var name: String {
        switch self {
        case .shelf(let shelf): shelf.name
        case .category(let category): category.name
        case .tag(let tag): tag.name
        }
    }

    var title: String {
        if case .category(let category) = self { return category.path.joined(separator: " / ") }
        return name
    }

    var pinned: Bool {
        switch self {
        case .shelf(let shelf): shelf.pinned
        case .category(let category): category.pinned
        case .tag(let tag): tag.pinned
        }
    }

    var hidden: Bool {
        switch self {
        case .shelf(let shelf): shelf.hidden
        case .category(let category): category.hidden
        case .tag(let tag): tag.hidden
        }
    }

    var parent: String? {
        if case .category(let category) = self { return category.parentId }
        return nil
    }
}

enum DirectoryValueChange {
    case edit(name: String, parentPath: AppModel.FieldUpdate<[String]?> = .unchanged)
    case pin(Bool)
    case hide(Bool)
    case clear

    var deviceFields: [String: ServiceJSON] {
        switch self {
        case .edit(let name, let parentPath):
            var fields: [String: ServiceJSON] = ["name": .string(name)]
            if case .set(let path) = parentPath {
                fields["parentPath"] = path.map { .array($0.map(ServiceJSON.string)) } ?? .null
            }
            return fields
        case .pin(let value): return ["pinned": .boolean(value)]
        case .hide(let value): return ["hidden": .boolean(value)]
        case .clear: return ["clear": .boolean(true)]
        }
    }
}

struct DirectoryManagementScope {
    let connection: BookDockServer?
    let account: ServerAccount?
    let libraryID: String?
    let source: LibrarySourceFilter
}

struct DirectoryOrderGroup: Identifiable {
    let id = UUID()
    let title: String?
    let onDevice: Bool
    var rows: [DirectoryRow]
}

struct DirectoryManagementError: LocalizedError {
    let message: String
    var errorDescription: String? { message }
}

extension BookDockServer {
    func changeDirectoryValue(_ row: DirectoryRow, change: DirectoryValueChange, libraryID: String) async throws {
        var fields = change.deviceFields
        let route: [String]
        switch row {
        case .category(let category):
            route = ["libraries", libraryID, "categories"]
            fields["path"] = .array(category.path.map(ServiceJSON.string))
        case .tag(let tag):
            route = ["libraries", libraryID, "tags"]
            fields["renamedTo"] = fields["name"]
            fields["name"] = .string(tag.name)
        case .shelf:
            throw ServerError.invalidResponse
        }
        let clear = fields.removeValue(forKey: "clear") != nil
        let _: ServiceJSON = try await readingMutation(clear ? "POST" : "PATCH", clear ? route + ["clear"] : route, fields.mapValues(\.json))
    }

    func reorderDirectory(_ kind: DirectoryKind, keys: [String], libraryID: String?) async throws {
        let route: [String]
        let field: String
        switch kind {
        case .shelf:
            route = ["shelves", "order"]
            field = "shelfIds"
        case .category, .tag:
            guard let libraryID else { throw ServerError.invalidResponse }
            route = ["libraries", libraryID, kind == .category ? "categories" : "tags", "order"]
            field = kind == .category ? "keys" : "names"
        }
        let _: ServiceJSON = try await readingMutation("PUT", route, [field: keys])
    }
}

struct CatalogUndo: Codable {
    let token: String
    let expiresAt: Int?
}

struct SharedBookEditContext {
    let connection: BookDockServer
    let account: ServerAccount
    let libraryID: String
    let work: BookDockServer.CatalogPage.Work
    let version: BookDockServer.CatalogPage.Version
    let categories: [ServerCategory]
    let tags: [ServerTag]
}

struct SharedBookRemoval: Decodable {
    let trashed: Bool?
    let workDeleted: Bool?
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

nonisolated struct CatalogFile: Sendable {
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

extension MetadataSearchCandidate {
    init(from decoder: Decoder) throws {
        let fields = try decoder.container(keyedBy: CodingKeys.self)
        id = try fields.decodeIfPresent(String.self, forKey: .id) ?? ""
        provider = try fields.decodeIfPresent(String.self, forKey: .provider) ?? ""
        title = try fields.decodeIfPresent(String.self, forKey: .title) ?? ""
        authors = try fields.decodeIfPresent([String].self, forKey: .authors) ?? []
        description = try fields.decodeIfPresent(String.self, forKey: .description)
        publisher = try fields.decodeIfPresent(String.self, forKey: .publisher)
        published = try fields.decodeIfPresent(String.self, forKey: .published)
        isbn = try fields.decodeIfPresent(String.self, forKey: .isbn)
        language = try fields.decodeIfPresent(String.self, forKey: .language)
        coverUrl = try fields.decodeIfPresent(String.self, forKey: .coverUrl)
        sourceUrl = try fields.decodeIfPresent(String.self, forKey: .sourceUrl) ?? ""
        series = try fields.decodeIfPresent(String.self, forKey: .series)
        seriesIndex = try fields.decodeIfPresent(String.self, forKey: .seriesIndex)
        category = try fields.decodeIfPresent(String.self, forKey: .category)
        tags = try fields.decodeIfPresent([String].self, forKey: .tags)
    }

    private enum CodingKeys: String, CodingKey {
        case id, provider, title, authors, description, publisher, published, isbn, language, coverUrl
        case sourceUrl, series, seriesIndex, category, tags
    }
}

enum BookMetadataSourceField: String, CaseIterable, Hashable {
    case title, authors, description, publisher, published, language, isbn, subjects, series, seriesIndex

    static let privateAll: [BookMetadataSourceField] = [
        .title, .authors, .description, .publisher, .published, .language, .isbn, .subjects, .series, .seriesIndex
    ]
    static let collectedShared: [BookMetadataSourceField] = [.title, .authors]
}

struct BookMetadataSource: Decodable, Equatable {
    struct Values: Decodable, Equatable {
        var title: String?
        var authors: [String]?
        var description: String?
        var publisher: String?
        var published: String?
        var language: String?
        var isbn: String?
        var subjects: [String]?
        var series: String?
        var seriesIndex: Double?
    }

    let kind: String
    let format: String?
    let values: Values
    let provenance: [String: String]

    var isShared: Bool { kind == "shared" }

    func isRestorableProvenance(for field: BookMetadataSourceField) -> Bool {
        if isShared {
            return field == .title || field == .authors
        }
        return provenance[field.rawValue] == "file"
    }

    func textValue(for field: BookMetadataSourceField) -> String {
        switch field {
        case .title: values.title ?? ""
        case .authors: (values.authors ?? []).joined(separator: "、")
        case .description: values.description ?? ""
        case .publisher: values.publisher ?? ""
        case .published: values.published ?? ""
        case .language: values.language ?? ""
        case .isbn: values.isbn ?? ""
        case .subjects: (values.subjects ?? []).joined(separator: ", ")
        case .series: values.series ?? ""
        case .seriesIndex:
            values.seriesIndex.flatMap { value in
                guard value.isFinite else { return nil }
                return Int(exactly: value).map(String.init) ?? String(value)
            } ?? ""
        }
    }

    func hasValue(for field: BookMetadataSourceField) -> Bool {
        switch field {
        case .title: !(values.title?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        case .authors: (values.authors ?? []).contains { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        case .description: !(values.description?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        case .publisher: !(values.publisher?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        case .published: !(values.published?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        case .language: !(values.language?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        case .isbn: !(values.isbn?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        case .subjects: (values.subjects ?? []).contains { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        case .series: !(values.series?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        case .seriesIndex: values.seriesIndex.map(\.isFinite) ?? false
        }
    }

    func differs(field: BookMetadataSourceField, current: String) -> Bool {
        let sourceText = textValue(for: field)
        let listSeparators = CharacterSet(charactersIn: ",，、;；\n")
        switch field {
        case .authors, .subjects:
            let a = current.components(separatedBy: listSeparators)
                .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty }
            let b = sourceText.components(separatedBy: listSeparators)
                .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty }
            return a != b
        case .seriesIndex:
            let a = current.trimmingCharacters(in: .whitespacesAndNewlines)
            if a.isEmpty && sourceText.isEmpty { return false }
            if let an = Double(a), let bn = Double(sourceText) { return an != bn }
            return a != sourceText
        case .description:
            return current != sourceText
        default:
            return current.trimmingCharacters(in: .whitespacesAndNewlines)
                != sourceText.trimmingCharacters(in: .whitespacesAndNewlines)
        }
    }

    func canRestore(_ field: BookMetadataSourceField, current: String) -> Bool {
        hasValue(for: field) && isRestorableProvenance(for: field) && differs(field: field, current: current)
    }

    func hasAnyRestorableField(in fields: [BookMetadataSourceField], currentValue: (BookMetadataSourceField) -> String) -> Bool {
        fields.contains { canRestore($0, current: currentValue($0)) }
    }

    static func fromDeviceBook(_ book: DeviceBook) -> BookMetadataSource? {
        guard book.format.lowercased() == "epub", let meta = book.fileMetadata else { return nil }
        let values = Values(
            title: meta.title,
            authors: meta.authors,
            description: meta.description,
            publisher: meta.publisher,
            published: meta.published,
            language: meta.language,
            isbn: meta.isbn,
            subjects: meta.subjects,
            series: meta.series,
            seriesIndex: meta.seriesIndex
        )
        var provenance: [String: String] = [:]
        for field in BookMetadataSourceField.privateAll {
            let temp = BookMetadataSource(kind: "file", format: "epub", values: values, provenance: [:])
            provenance[field.rawValue] = temp.hasValue(for: field) ? "file" : "missing"
        }
        return BookMetadataSource(kind: "file", format: "epub", values: values, provenance: provenance)
    }
}

struct PersonalSourceVariable: Codable, Identifiable {
    let key: String
    let label: String
    let description: String?
    let required: Bool?
    let secret: Bool?
    let `default`: String?
    var id: String { key }
}

struct PersonalMetadataSource: Codable, Identifiable {
    enum Origin: String, Codable { case github, zip }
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
    var variables: [PersonalSourceVariable]? = nil
    var variablesReady: Bool? = nil
    var id: String { sourceId }
}

extension BookDockServer {
    func metadataDeviceGrant(provider: String) async throws -> MetadataDeviceGrant {
        try await get(["integrations", "metadata-lookup", "device-grant", provider])
    }

    func metadataSourceVariables(_ sourceID: String) async throws -> PersonalSourceConfiguration {
        try await get(["integrations", "personal-sources", sourceID, "variables"])
    }

    func saveMetadataSourceVariables(_ sourceID: String, values: [String: String], clearing: Set<String>) async throws {
        var changes: [String: Any] = values
        for key in clearing { changes[key] = NSNull() }
        let _: PersonalSourceConfiguration = try await readingMutation(
            "PUT", ["integrations", "personal-sources", sourceID, "variables"], ["values": changes]
        )
        await MainActor.run { invalidateMetadataLookupCaches(discard: true) }
    }

    func saveSharedWork(libraryID: String, workID: String, work: [String: Any] = [:],
                        versionID: String? = nil, version: [String: Any] = [:],
                        cover: BookCoverChange = .unchanged) async throws -> CatalogReceipt<CatalogPage.Work> {
        let path = ["libraries", libraryID, "books", workID, "save"]
        var payload: [String: Any] = [:]
        if !work.isEmpty { payload["work"] = work }
        var files: [CatalogUploadPart] = []
        if let versionID {
            var item: [String: Any] = ["id": versionID]
            if !version.isEmpty { item["patch"] = version }
            switch cover {
            case .unchanged: break
            case .remove: item["cover"] = "remove"
            case .set(let file):
                let access = file.startAccessingSecurityScopedResource()
                defer { if access { file.stopAccessingSecurityScopedResource() } }
                guard let source = CGImageSourceCreateWithURL(file as CFURL, nil),
                      let identifier = CGImageSourceGetType(source), let type = UTType(identifier as String),
                      [.jpeg, .png, .webP].contains(type), let mime = type.preferredMIMEType else {
                    throw ReaderServiceError.invalidInput
                }
                item["cover"] = "replace"
                files.append(CatalogUploadPart(name: "cover:\(versionID)", file: file, mime: mime))
            }
            if item.count > 1 { payload["versions"] = [item] }
        }
        if !files.isEmpty {
            return try await uploadCatalogFormReceipt(path, jsonField: "payload", values: payload, files: files)
        }
        return try await catalogMutation("POST", path, payload)
    }

    func deleteSharedBook(libraryID: String, workID: String, versionID: String?) async throws -> CatalogReceipt<SharedBookRemoval> {
        var path = ["libraries", libraryID, "books", workID]
        if let versionID { path += ["versions", versionID] }
        return try await catalogMutation("DELETE", path, [:])
    }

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

    func updateBookSelection(ids: [String], fields: [String: Bool]) async throws -> CatalogReceipt<CatalogBatchResult> {
        var body: [String: Any] = fields
        body["ids"] = ids
        return try await catalogMutation("PATCH", ["books", "batch", "update"], body)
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

    func bookMetadataSource(_ id: String) async throws -> BookMetadataSource {
        try await get(["books", id, "metadata-source"])
    }

    func catalogVersionMetadataSource(libraryID: String, workID: String, versionID: String) async throws -> BookMetadataSource {
        try await get(["libraries", libraryID, "books", workID, "versions", versionID, "metadata-source"])
    }

    func resetBookMetadata(_ id: String) async throws -> ServerBook {
        try await readingMutation("POST", ["books", id, "reset-metadata"], [:])
    }

    func saveBookWithCover(_ id: String, fields: [String: Any], cover: URL) async throws -> ServerBook {
        try await saveBookWithCoverReceipt(id, fields: fields, cover: cover).data
    }

    func saveBookWithCoverReceipt(_ id: String, fields: [String: Any], cover: URL) async throws -> CatalogReceipt<ServerBook> {
        let access = cover.startAccessingSecurityScopedResource()
        defer { if access { cover.stopAccessingSecurityScopedResource() } }
        guard let source = CGImageSourceCreateWithURL(cover as CFURL, nil),
              let identifier = CGImageSourceGetType(source), let type = UTType(identifier as String),
              [.jpeg, .png, .webP].contains(type), let mime = type.preferredMIMEType else {
            throw ReaderServiceError.invalidInput
        }
        var payload = fields
        payload["cover"] = "replace"
        return try await uploadCatalogFormReceipt(["books", id, "save"], jsonField: "payload", values: payload,
                                                  files: [CatalogUploadPart(name: "cover", file: cover, mime: mime)])
    }

    func metadataConfiguration() async throws -> MetadataLookupConfiguration {
        try await get(["integrations", "metadata-lookup", "config"])
    }

    func updateMetadataConfiguration(provider: String, key: String?) async throws -> MetadataLookupConfiguration {
        let updated: MetadataLookupConfiguration = try await readingMutation(
            "PUT", ["integrations", "metadata-lookup", "config"],
            ["provider": provider, "key": key as Any? ?? NSNull()]
        )
        await MainActor.run { invalidateMetadataLookupCaches(discard: true) }
        return updated
    }

    func searchMetadata(provider: String, query: String, weReadScope: String? = nil) async throws -> [MetadataSearchCandidate] {
        var fields: [String: Any] = ["provider": provider, "query": query]
        fields["weReadScope"] = weReadScope
        return try await readingMutation("POST", ["integrations", "metadata-lookup", "search"], fields)
    }

    func metadataDetail(provider: String, id: String) async throws -> MetadataSearchCandidate? {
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
        let installed: PersonalMetadataSource = try await readingMutation(
            "POST", ["integrations", "personal-sources", "install", "github"],
            ["url": githubURL.absoluteString]
        )
        await MainActor.run { invalidateMetadataLookupCaches(discard: true) }
        return installed
    }

    func installMetadataSource(zip: URL) async throws -> PersonalMetadataSource {
        let installed: PersonalMetadataSource = try await uploadCatalogForm(
            ["integrations", "personal-sources", "install", "zip"],
            files: [CatalogUploadPart(name: "file", file: zip, mime: "application/zip")]
        )
        await MainActor.run { invalidateMetadataLookupCaches(discard: true) }
        return installed
    }

    func transferMetadataSource(zip: URL, id: UUID, values: [String: String]) async throws -> PersonalMetadataSource {
        let installed: PersonalMetadataSource = try await uploadCatalogForm(
            ["integrations", "personal-sources", "transfer"], jsonField: "settings",
            values: ["values": values], textFields: ["id": id.uuidString],
            files: [CatalogUploadPart(name: "file", file: zip, mime: "application/zip")]
        )
        await MainActor.run { invalidateMetadataLookupCaches(discard: true) }
        return installed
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
        await MainActor.run { invalidateMetadataLookupCaches(discard: true) }
    }
}

enum CatalogCommands {
    enum SelectionAction {
        case pin(Bool), hide(Bool), readStatus(ReaderReadStatus), trash(deleteReadingData: Bool), restore, purge

        var visibility: [String: Bool] {
            switch self {
            case .pin(let value): ["pinned": value]
            case .hide(let value): ["hidden": value]
            default: [:]
            }
        }

        var isTrashAction: Bool {
            switch self {
            case .restore, .purge: true
            default: false
            }
        }
    }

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
