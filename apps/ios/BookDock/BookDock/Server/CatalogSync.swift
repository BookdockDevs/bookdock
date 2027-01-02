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

    nonisolated var id: String { libraryVersionLinkId }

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
            coverVersion: coverVersion,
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

nonisolated struct CatalogDirectorySnapshot: Codable, Equatable {
    let shelves: [ServerShelf]?
    let categories: [ServerCategory]
    let visibleCategories: [ServerCategory]
    let tags: [ServerTag]
    let visibleTags: [ServerTag]
}

nonisolated struct CatalogVisibility: Codable, Equatable {
    let shelfIDs: Set<String>
    let categoryPaths: [[Data]]
    let tagNames: Set<Data>
    var directory: CatalogDirectorySnapshot? = nil
}

actor CatalogSync {
    private struct Snapshot: Codable {
        let cursor: String
        let entries: [String: CatalogSyncEntry]
    }

    private struct Refresh {
        let id: UUID
        let task: Task<Void, Never>
        var waiters: [UUID: CheckedContinuation<[CatalogSyncEntry], Error>] = [:]
    }

    static let shared = CatalogSync(directory: .applicationSupportDirectory.appending(component: "BookDock/Catalog"))
    private let directory: URL
    private var inFlight: [String: Refresh] = [:]
    private static let cacheLock = NSLock()
    nonisolated(unsafe) private static var memoryEntries: [String: [CatalogSyncEntry]] = [:]

    init(directory: URL) { self.directory = directory }

    private nonisolated func key(_ account: ServerAccount, _ libraryID: String) -> String {
        ReadingContent.hash([account.instance.absoluteString, account.id, libraryID])
    }

    private nonisolated func file(_ key: String) -> URL { directory.appending(component: key + ".json") }

    private nonisolated func visibilityDirectory(for account: ServerAccount) -> URL {
        directory.appending(component: ReadingContent.hash([account.instance.absoluteString, account.id]))
    }

    private nonisolated func visibilityFile(for libraryID: String, account: ServerAccount) -> URL {
        visibilityDirectory(for: account).appending(component: key(account, libraryID) + ".visibility.json")
    }

    nonisolated func visibility(for libraryID: String, account: ServerAccount) -> CatalogVisibility? {
        guard let data = try? Data(contentsOf: visibilityFile(for: libraryID, account: account)) else { return nil }
        return try? JSONDecoder().decode(CatalogVisibility.self, from: data)
    }

    nonisolated func saveVisibility(_ visibility: CatalogVisibility, for libraryID: String, account: ServerAccount) throws {
        try FileManager.default.createDirectory(at: visibilityDirectory(for: account), withIntermediateDirectories: true)
        try JSONEncoder().encode(visibility).write(to: visibilityFile(for: libraryID, account: account), options: .atomic)
    }

    nonisolated func discardVisibility(for account: ServerAccount) {
        try? FileManager.default.removeItem(at: visibilityDirectory(for: account))
    }

    nonisolated func discardVisibility(for account: ServerAccount, libraryID: String) {
        try? FileManager.default.removeItem(at: visibilityFile(for: libraryID, account: account))
    }

    private nonisolated func withMemoryCache<T>(_ body: (inout [String: [CatalogSyncEntry]]) -> T) -> T {
        Self.cacheLock.lock()
        defer { Self.cacheLock.unlock() }
        return body(&Self.memoryEntries)
    }

    nonisolated func entries(for libraryID: String, account: ServerAccount) throws -> [CatalogSyncEntry]? {
        let k = key(account, libraryID)
        if let cached = withMemoryCache({ $0[k] }) {
            return cached
        }
        guard let snap = try loadSnapshotFromDisk(k) else { return nil }
        let sorted = snap.entries.values.sorted { $0.id < $1.id }
        withMemoryCache { $0[k] = sorted }
        return sorted
    }

    nonisolated func discard(libraryID: String, account: ServerAccount) {
        let cacheKey = key(account, libraryID)
        withMemoryCache { $0[cacheKey] = nil }
        try? FileManager.default.removeItem(at: file(cacheKey))
        discardVisibility(for: account, libraryID: libraryID)
    }

    func refresh(libraryID: String, server: BookDockServer) async throws -> [CatalogSyncEntry] {
        guard let account = await server.account else { throw ServerError.status(401) }
        let k = key(account, libraryID)
        let waiterID = UUID()
        let entries = try await withTaskCancellationHandler {
            try Task.checkCancellation()
            return try await withCheckedThrowingContinuation { (waiter: CheckedContinuation<[CatalogSyncEntry], Error>) in
                if inFlight[k] == nil {
                    let id = UUID()
                    let task = Task {
                        let result: Result<[CatalogSyncEntry], Error>
                        do {
                            result = .success(try await performRefresh(key: k, libraryID: libraryID, account: account, server: server))
                        } catch {
                            result = .failure(error)
                        }
                        guard inFlight[k]?.id == id, let refresh = inFlight.removeValue(forKey: k) else { return }
                        for waiter in refresh.waiters.values { waiter.resume(with: result) }
                    }
                    inFlight[k] = Refresh(id: id, task: task)
                }
                inFlight[k]?.waiters[waiterID] = waiter
            }
        } onCancel: {
            Task { await self.cancelRefreshWaiter(waiterID, key: k) }
        }
        try Task.checkCancellation()
        return entries
    }

    private func cancelRefreshWaiter(_ id: UUID, key: String) {
        guard let waiter = inFlight[key]?.waiters.removeValue(forKey: id) else { return }
        if inFlight[key]?.waiters.isEmpty == true {
            inFlight.removeValue(forKey: key)?.task.cancel()
        }
        waiter.resume(throwing: CancellationError())
    }

    private func performRefresh(key: String, libraryID: String, account: ServerAccount, server: BookDockServer) async throws -> [CatalogSyncEntry] {
        let previous = try loadSnapshotFromDisk(key)
        var cursor = previous?.cursor
        var entries = previous?.entries ?? [:]
        var mode: CatalogSyncPage.Mode?
        var visited = Set<String>()
        var resetCount = 0
        while true {
            try Task.checkCancellation()
            guard await server.account == account else { throw ServerError.status(403) }
            let result: CatalogSyncPage
            do {
                result = try await server.catalogChanges(libraryID: libraryID, cursor: cursor)
            } catch let error as ServerError where error.code == "LIBRARY_NOT_FOUND" {
                guard await server.account == account else { throw ServerError.status(403) }
                try Task.checkCancellation()
                if previous != nil { try FileManager.default.removeItem(at: file(key)) }
                withMemoryCache { $0[key] = nil }
                throw error
            }
            guard await server.account == account else { throw ServerError.status(403) }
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
                let sorted = entries.values.sorted { $0.id < $1.id }
                withMemoryCache { $0[key] = sorted }
                return sorted
            }
            guard visited.insert(next).inserted, visited.count <= 2_000 else { throw ServerError.invalidResponse }
            cursor = next
        }
    }

    private nonisolated func loadSnapshotFromDisk(_ key: String) throws -> Snapshot? {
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
