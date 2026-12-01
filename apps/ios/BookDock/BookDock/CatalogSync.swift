import Foundation

struct CatalogSyncEntry: Codable, Identifiable {
    let libraryBookId: String
    let libraryVersionLinkId: String
    let bookVersionId: String
    let defaultVersionLinkId: String?
    let revisionId: String
    let coverVersion: String?
    let coverPaletteId: String?
    let coverPaletteKey: String?
    let title: String
    let author: String
    let authors: [String]
    let sourceFormat: String
    let size: Int
    let wordCount: Int?
    let categoryPath: [String]?
    let shelfId: String?
    let pinnedAt: Int?
    let kind: String?
    let readStatus: ReaderReadStatus?
    let progress: Double?
    let lastReadAt: Int?
    let collected: Bool?
    let ownsSource: Bool?
    let series: String?
    let seriesIndex: Double?
    let tags: [String]
    let hidden: Bool
    let createdAt: Int?
    let updatedAt: Int

    var id: String { libraryVersionLinkId }

    func serverBook(libraryID: String, isPersonal: Bool, previous: ServerBook?) -> ServerBook {
        let resolvedMeta: ServerBook.CatalogMetadata? = {
            if let series {
                var meta = previous?.meta?.bookmeta ?? DeviceBookMetadata()
                meta.series = series
                meta.seriesIndex = seriesIndex
                return ServerBook.CatalogMetadata(bookmeta: meta)
            }
            return previous?.meta
        }()
        let resolvedSharedMeta: DeviceBookMetadata? = {
            guard !isPersonal else { return nil }
            var meta = previous?.sharedMetadata ?? DeviceBookMetadata()
            if let series {
                meta.series = series
                meta.seriesIndex = seriesIndex
            }
            meta.authors = authors
            return meta
        }()
        return ServerBook(
            id: bookVersionId,
            title: title,
            format: sourceFormat,
            revisionId: revisionId,
            size: size,
            readStatus: isPersonal ? (readStatus ?? previous?.readStatus) : nil,
            author: author,
            coverKey: coverVersion,
            coverPaletteId: coverPaletteId ?? previous?.coverPaletteId,
            coverPaletteKey: coverPaletteKey ?? previous?.coverPaletteKey,
            progress: isPersonal ? (progress ?? previous?.progress) : nil,
            lastReadAt: isPersonal ? (lastReadAt ?? previous?.lastReadAt) : nil,
            createdAt: createdAt ?? previous?.createdAt,
            shelfId: shelfId,
            categoryPath: categoryPath,
            tags: tags,
            sharedLibraryId: isPersonal ? nil : libraryID,
            sharedLibraryBookId: isPersonal ? nil : libraryBookId,
            sharedVersionLinkId: isPersonal ? nil : libraryVersionLinkId,
            collected: isPersonal ? nil : (collected ?? previous?.collected),
            ownsSource: isPersonal ? nil : (ownsSource ?? previous?.ownsSource),
            sharedMetadata: resolvedSharedMeta,
            sharedWordCount: isPersonal ? nil : (wordCount ?? previous?.sharedWordCount),
            kind: kind ?? previous?.kind,
            pinnedAt: pinnedAt,
            hidden: hidden,
            authors: authors,
            meta: resolvedMeta
        )
    }
}

struct CatalogSyncPage: Decodable {
    enum Mode: String, Decodable { case snapshot, delta, reset }
    struct Change: Decodable {
        enum Kind: String, Decodable { case upsert, remove }
        let type: Kind
        let book: CatalogSyncEntry?
        let libraryVersionLinkId: String?
    }
    let mode: Mode
    let changes: [Change]?
    let cursor: String?
    let hasMore: Bool?
}

final class CatalogSync {
    private struct Snapshot: Codable {
        let cursor: String
        let entries: [String: CatalogSyncEntry]
    }

    static let shared = CatalogSync(directory: .applicationSupportDirectory.appending(component: "BookDock/Catalog"))
    private let directory: URL
    private var active = Set<String>()

    init(directory: URL) { self.directory = directory }

    private func key(_ account: ServerAccount, _ libraryID: String) -> String {
        ReadingContent.hash([account.instance.absoluteString, account.id, libraryID])
    }

    func entries(for libraryID: String, account: ServerAccount) throws -> [CatalogSyncEntry]? {
        try snapshot(key(account, libraryID))?.entries.values.sorted { $0.id < $1.id }
    }

    func refresh(libraryID: String, server: BookDockServer) async throws -> [CatalogSyncEntry] {
        guard let account = server.account else { throw ServerError.status(401) }
        let key = key(account, libraryID)
        guard active.insert(key).inserted else { throw ReaderServiceError.busy }
        defer { active.remove(key) }
        let previous = try snapshot(key)
        var cursor = previous?.cursor
        var entries = previous?.entries ?? [:]
        var mode: CatalogSyncPage.Mode?
        var visited = Set<String>()
        var resetCount = 0
        while true {
            try Task.checkCancellation()
            guard server.account == account else { throw ServerError.status(403) }
            let result: CatalogSyncPage
            do {
                result = try await server.catalogChanges(libraryID: libraryID, cursor: cursor)
            } catch let error as ServerError where error.code == "LIBRARY_NOT_FOUND" {
                guard server.account == account else { throw ServerError.status(403) }
                if previous != nil { try FileManager.default.removeItem(at: file(key)) }
                throw error
            }
            guard server.account == account else { throw ServerError.status(403) }
            if result.mode == .reset {
                guard cursor != nil, resetCount == 0 else { throw ServerError.invalidResponse }
                resetCount += 1
                cursor = nil
                mode = nil
                entries = [:]
                visited = []
                continue
            }
            if let mode, result.mode != mode { throw ServerError.invalidResponse }
            if mode == nil && result.mode == .snapshot { entries = [:] }
            mode = result.mode
            guard let changes = result.changes, let next = result.cursor, let more = result.hasMore else {
                throw ServerError.invalidResponse
            }
            for change in changes {
                switch change.type {
                case .upsert:
                    guard let entry = change.book else { throw ServerError.invalidResponse }
                    entries[entry.id] = entry
                case .remove:
                    guard let id = change.libraryVersionLinkId else { throw ServerError.invalidResponse }
                    entries.removeValue(forKey: id)
                }
            }
            if !more {
                try Task.checkCancellation()
                try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
                try JSONEncoder().encode(Snapshot(cursor: next, entries: entries)).write(to: file(key), options: .atomic)
                return entries.values.sorted { $0.id < $1.id }
            }
            guard visited.insert(next).inserted, visited.count <= 2_000 else { throw ServerError.invalidResponse }
            cursor = next
        }
    }

    private func file(_ key: String) -> URL { directory.appending(component: key + ".json") }

    private func snapshot(_ key: String) throws -> Snapshot? {
        do { return try JSONDecoder().decode(Snapshot.self, from: Data(contentsOf: file(key))) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile { return nil }
    }
}

extension BookDockServer {
    func catalogChanges(libraryID: String, cursor: String?) async throws -> CatalogSyncPage {
        var query = [URLQueryItem(name: "libraryId", value: libraryID), URLQueryItem(name: "pageSize", value: "100")]
        if let cursor { query.append(URLQueryItem(name: "cursor", value: cursor)) }
        return try await get(["ext", "books", "changes"], query: query)
    }
}
