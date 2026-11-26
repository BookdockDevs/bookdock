import Foundation

struct ServerBook: Codable, Identifiable, Hashable {
    let id: String
    let title: String
    let format: String
    let revisionId: String?
    let size: Int?
    var readStatus: ReaderReadStatus? = nil
    var author: String? = nil
    var coverKey: String? = nil
    var coverPaletteId: String? = nil
    var coverPaletteKey: String? = nil
    var progress: Double? = nil
    var lastReadAt: Int? = nil
    var createdAt: Int? = nil
    var shelfId: String? = nil
    var categoryPath: [String]? = nil
    var categoryName: String? = nil
    var tags: [String]? = nil
    var deletedAt: Int? = nil
    var sharedLibraryId: String? = nil
    var sharedVersionLinkId: String? = nil
    var collected: Bool? = nil
    var ownsSource: Bool? = nil
    var sharedMetadata: DeviceBookMetadata? = nil
    var sharedWordCount: Int? = nil

    var readable: Bool { ["epub", "txt"].contains(format) }
}

struct ServerBookDetail {
    let book: ServerBook
    let authors: [String]
    let metadata: DeviceBookMetadata
    let rawBookmeta: [String: Any]
    let wordCount: Int?
    let isCollectedShared: Bool
    let descriptionOverride: String?
}

struct ServerLibrary: Decodable, Identifiable, Hashable {
    let id: String
    let name: String
    let type: String
    var workCount: Int? = nil
    var ownerUsername: String? = nil
    var relation: String? = nil
}

struct ServerShelf: Decodable, Identifiable, Hashable {
    let id: String
    let name: String
    var pinned: Bool = false
    var hidden: Bool = false
    var bookCount: Int = 0
    var createdAt: Int? = nil
    var updatedAt: Int? = nil

    private enum CodingKeys: String, CodingKey {
        case id, name, pinned, hidden, bookCount, createdAt, updatedAt
    }
}

extension ServerShelf {
    init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        id = try values.decode(String.self, forKey: .id)
        name = try values.decode(String.self, forKey: .name)
        pinned = try values.decode(Bool.self, forKey: .pinned)
        hidden = try values.decode(Bool.self, forKey: .hidden)
        bookCount = try values.decodeIfPresent(Int.self, forKey: .bookCount) ?? 0
        createdAt = try values.decodeIfPresent(Int.self, forKey: .createdAt)
        updatedAt = try values.decodeIfPresent(Int.self, forKey: .updatedAt)
    }
}

struct ServerCategory: Decodable, Identifiable, Hashable {
    let id: String
    let path: [String]
    let name: String
    let parentId: String?
    var pinned: Bool = false
    var hidden: Bool = false
    var bookCount: Int = 0
    var subtreeBookCount: Int = 0
    var createdAt: Int? = nil
    var updatedAt: Int? = nil
}

struct ServerTag: Decodable, Identifiable, Hashable {
    let id: String
    let name: String
    var pinned: Bool = false
    var hidden: Bool = false
    var bookCount: Int = 0
    var createdAt: Int? = nil
    var updatedAt: Int? = nil
}

enum BookSortField: String, CaseIterable, Identifiable {
    case lastReadAt
    case createdAt
    case progress
    case title
    case author
    case size

    var id: String { rawValue }

    var label: String {
        switch self {
        case .lastReadAt: return bookDockText("最近阅读")
        case .createdAt: return bookDockText("添加时间")
        case .progress: return bookDockText("阅读进度")
        case .title: return bookDockText("书名")
        case .author: return bookDockText("作者")
        case .size: return bookDockText("文件大小")
        }
    }

    var defaultOrder: BookSortOrder {
        switch self {
        case .title, .author: return .asc
        case .lastReadAt, .createdAt, .progress, .size: return .desc
        }
    }

    static let personalFields: [BookSortField] = [.lastReadAt, .createdAt, .progress, .title, .author, .size]
    static let catalogFields: [BookSortField] = [.createdAt, .title, .author, .size]
}

enum BookSortOrder: String, CaseIterable {
    case asc
    case desc
}

nonisolated struct BookQueryFilter: Equatable {
    var search: String = ""
    var sortBy: BookSortField = .lastReadAt
    var sortOrder: BookSortOrder = .desc
    var shelfId: String? = nil
    var categoryPath: [String]? = nil
    var tag: String? = nil
    var format: String? = nil
    var readStatus: ReaderReadStatus? = nil
}

final class BookDockServer {
    struct Account: Decodable {
        let id: String
        let username: String?
        let role: String?
    }

    struct Instance: Decodable {
        let uploadMaxBytes: Int?
        let allowUserUpload: Bool?
    }

    struct LibraryPreferences: Codable {
        var normalizeTitle: Bool?
        var shelfSort: DirectorySortPreference?
        var categorySort: DirectorySortPreference?
        var tagSort: DirectorySortPreference?

        subscript(kind: DirectoryKind) -> DirectorySortPreference? {
            switch kind {
            case .shelf: shelfSort
            case .category: categorySort
            case .tag: tagSort
            }
        }
    }

    struct Preferences: Codable {
        let library: LibraryPreferences?
        let trash: TrashPreferences?
        let uploadMaxBytes: Int?
    }

    struct TrashPreferences: Codable { let enabled: Bool? }
    struct Information: Decodable { let version: String }
    struct ReadingSummaryScope: Codable {
        let totalSeconds: Int
        let totalBooks: Int
        let totalDays: Int
        let longestStreak: Int
        var finishedBooks: Int? = nil
        var finishedRounds: Int? = nil
        var totalWordsRead: Int? = nil
    }
    struct ReadingSummary: Codable {
        let totalSeconds: Int
        let todaySeconds: Int
        let totalBooks: Int
        var totalDays: Int? = nil
        var currentStreak: Int? = nil
        var longestStreak: Int? = nil
        var weekSeconds: Int? = nil
        var prevWeekSeconds: Int? = nil
        var totalWordsRead: Int? = nil
        var firstRecordedDate: String? = nil
        var scope: ReadingSummaryScope? = nil
    }
    struct ReadingDailyItem: Decodable, Identifiable, Hashable {
        let date: String
        let durationSeconds: Int
        var id: String { date }
    }
    struct ReadingHourlyItem: Decodable, Identifiable, Hashable {
        let hour: Int
        let durationSeconds: Int
        let days: Int?
        var id: Int { hour }
    }
    struct ReadingBookStatItem: Decodable, Identifiable, Hashable {
        let bookId: String
        let title: String
        let author: String?
        let coverKey: String?
        let coverPaletteId: String?
        let coverPaletteKey: String?
        let progress: Double?
        let durationSeconds: Int
        let days: Int?
        let readStatus: ReaderReadStatus?
        var id: String { bookId }
    }
    struct ReadingCategoryStatItem: Decodable, Identifiable, Hashable {
        let categoryPath: [String]?
        let name: String?
        let parentName: String?
        let durationSeconds: Int
        let bookCount: Int
        var id: String { categoryPath?.joined(separator: "/") ?? "__uncategorized__" }
    }
    struct ReadingTagStatItem: Decodable, Identifiable, Hashable {
        let name: String
        let durationSeconds: Int
        let bookCount: Int?
        var id: String { name }
    }
    struct ReadingBookOverview: Decodable {
        struct Round: Decodable, Identifiable {
            let id: String
            let ordinal: Int
            let status: String
            let totalSeconds: Int
        }
        struct Ledger: Decodable {
            let rounds: [Round]
            let coverage: Double
            let totalSeconds: Int
            let readingDays: Int
            let totalWordsRead: Int?
            let earliestDate: String?
        }
        struct Stats: Decodable {
            let totalSeconds: Int
            let readingDays: Int
            let daily: [ReadingDailyItem]
            let remainingSeconds: Double?
        }
        struct SessionsPage: Decodable {
            let items: [ReaderTime]
        }
        let ledger: Ledger
        let stats: Stats
        let sessions: SessionsPage
    }
    struct ServerArchiveBook: Decodable, Identifiable, Hashable {
        let bookVersionId: String
        let title: String?
        let author: String?
        let coverKey: String?
        let coverPaletteId: String?
        let coverPaletteKey: String?
        let imported: Bool?
        let format: String?
        let readStatus: ReaderReadStatus?
        let highlights: Int
        let bookmarks: Int
        let ideas: Int
        let reviews: Int
        let total: Int
        let durationSeconds: Int?
        let readingDays: Int?
        let progress: Double?
        let lastRecordAt: Int?

        var id: String { bookVersionId }
    }
    struct ServerArchiveAnnotation: Decodable, Identifiable, Hashable {
        let id: String
        let type: ReaderMarkType
        let cfiRange: String?
        let cfiAnchor: String?
        let text: String?
        let note: String?
        let chapter: String?
        let style: String?
        let color: String?
        let revisionId: String?
        let locationAvailable: Bool?
        let createdAt: Int?
    }
    struct UploadResult: Decodable {
        struct Corresponding: Decodable { let id: String; let title: String }
        let data: ServerBook
        let duplicated: Bool
        let corresponding: Corresponding?
    }

    private struct Envelope<Value: Decodable>: Decodable { let data: Value }
    private struct Page: Decodable { let data: [ServerBook]; let total: Int; let pageSize: Int }
    private struct Login: Decodable { let user: Account }
    private struct LoginRequest: Encodable { let username: String; let password: String }
    private struct Health: Decodable { let ok: Bool; let readingSyncVersion: Int? }
    private struct CatalogPage: Decodable {
        let items: [Work]
        let total: Int
        let pageSize: Int

        struct Work: Decodable {
            let title: String
            let author: String?
            let coverKey: String?
            let defaultVersionLinkId: String?
            let categoryPath: [String]?
            let tags: [String]?
            let versions: [Version]
        }

        struct Version: Decodable {
            struct Effective: Decodable {
                let title: String
                let author: String?
                let authors: [String]?
                let description: String?
                let coverKey: String?
                let coverPaletteKey: String?
                let bookmeta: DeviceBookMetadata?
            }

            let id: String
            let bookVersionId: String
            let format: String
            let size: Int?
            let collected: Bool?
            let ownsSource: Bool?
            let wordCount: Int?
            let effective: Effective?
        }
    }

    let baseURL: URL
    private(set) var accountID: String?
    private(set) var accountInfo: Account?
    private let session: URLSession
    private let redirectGuard: RedirectGuard
    private let cookies: HTTPCookieStorage?
    private var persistedToken: String?
    var account: ServerAccount? { accountID.map { ServerAccount(instance: baseURL, id: $0) } }

    init(address: String) throws {
        guard let url = URLComponents(string: address.trimmingCharacters(in: .whitespacesAndNewlines)),
              let host = url.host?.lowercased(), !host.isEmpty,
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil,
              url.scheme == "https" || url.scheme == "http",
              let base = url.url else { throw ServerError.address }
        baseURL = base
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.timeoutIntervalForRequest = 30
        config.timeoutIntervalForResource = 180
        cookies = config.httpCookieStorage
        redirectGuard = RedirectGuard()
        session = URLSession(configuration: config, delegate: redirectGuard, delegateQueue: nil)
    }

    convenience init(saved: ServerSession) throws {
        try self.init(address: saved.account.instance.absoluteString)
        accountID = saved.account.id
        persistedToken = saved.token
        guard let host = baseURL.host else { throw ServerError.address }
        var fields: [HTTPCookiePropertyKey: Any] = [
            .name: "bd_token", .value: saved.token, .domain: host, .path: "/"
        ]
        if let expires = saved.expires { fields[.expires] = expires }
        if baseURL.scheme == "https" { fields[.secure] = "TRUE" }
        if let cookie = HTTPCookie(properties: fields) { cookies?.setCookie(cookie) }
    }

    deinit { session.invalidateAndCancel() }

    private func saveSession(ifActive: Bool) throws {
        guard let account, let cookie = cookies?.cookies(for: baseURL)?.first(where: { $0.name == "bd_token" }) else { return }
        let previous = try ServerSession.load()
        if ifActive, previous?.account != account || previous?.token != persistedToken { return }
        let saved = ServerSession(account: account, token: cookie.value, expires: cookie.expiresDate)
        if previous?.account != account || previous?.token != saved.token || previous?.expires != saved.expires {
            try saved.save()
        }
        persistedToken = saved.token
    }

    func login(username: String, password: String) async throws {
        let health: Health = try await get(["health"])
        guard health.ok else { throw ServerError.invalidResponse }
        var request = try request(["auth", "login"])
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONEncoder().encode(LoginRequest(username: username, password: password))
        let result: Login = try await decode(Envelope<Login>.self, request).data
        let account: Account = try await get(["auth", "me"])
        guard account.id == result.user.id else { throw ServerError.invalidResponse }
        accountID = account.id
        accountInfo = account
        try saveSession(ifActive: false)
    }

    func logout() async throws {
        var request = try request(["auth", "logout"])
        request.httpMethod = "POST"
        let (_, response) = try await session.data(for: request)
        try check(response)
    }

    func currentAccount() async throws -> Account {
        let me: Account = try await get(["auth", "me"])
        guard me.id == accountID else { throw ServerError.status(403) }
        accountInfo = me
        return me
    }

    func instanceInfo() async throws -> Instance { try await get(["auth", "instance"]) }
    func versionInfo() async throws -> Information { try await get(["system", "info"]) }
    func preferences() async throws -> Preferences { try await get(["settings"]) }

    func setNormalizeTitle(_ enabled: Bool) async throws -> Preferences {
        try await readingMutation("PUT", ["settings"], ["library": ["normalizeTitle": enabled]])
    }

    func setDirectorySort(_ choice: DirectorySortPreference, kind: DirectoryKind) async throws -> Preferences {
        var value = ["mode": choice.mode.rawValue]
        if let direction = choice.dir { value["dir"] = direction.rawValue }
        return try await readingMutation("PUT", ["settings"], ["library": [kind.rawValue + "Sort": value]])
    }

    func readingSummary(today: String, from: String? = nil, to: String? = nil) async throws -> ReadingSummary {
        var query = [URLQueryItem(name: "today", value: today)]
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "summary"], query: query)
    }

    func readingDaily(from: String? = nil, to: String? = nil) async throws -> [ReadingDailyItem] {
        var query: [URLQueryItem] = []
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "daily"], query: query)
    }

    func readingHourly(from: String? = nil, to: String? = nil, timezone: String = TimeZone.current.identifier) async throws -> [ReadingHourlyItem] {
        var query = [URLQueryItem(name: "timezone", value: timezone)]
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "hourly"], query: query)
    }

    func readingByBook(from: String? = nil, to: String? = nil) async throws -> [ReadingBookStatItem] {
        var query: [URLQueryItem] = []
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "by-book"], query: query)
    }

    func readingByCategory(from: String? = nil, to: String? = nil) async throws -> [ReadingCategoryStatItem] {
        var query: [URLQueryItem] = []
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "by-category"], query: query)
    }

    func readingByTag(from: String? = nil, to: String? = nil) async throws -> [ReadingTagStatItem] {
        var query: [URLQueryItem] = []
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        return try await get(["reading-records", "by-tag"], query: query)
    }

    func readingBookOverview(bookID: String, limit: Int = 50) async throws -> ReadingBookOverview {
        try await get(["reading-records", "book", bookID, "overview"], query: [URLQueryItem(name: "limit", value: String(limit))])
    }

    func books(filter: BookQueryFilter = BookQueryFilter(), trash: Bool = false, limit: Int? = nil) async throws -> [ServerBook] {
        var result: [ServerBook] = []
        var page = 1
        while true {
            var query = pagination(page)
            query.append(URLQueryItem(name: "sortBy", value: filter.sortBy.rawValue))
            query.append(URLQueryItem(name: "sortOrder", value: filter.sortOrder.rawValue))
            if trash { query.append(URLQueryItem(name: "trash", value: "1")) }
            let trimmed = filter.search.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { query.append(URLQueryItem(name: "search", value: trimmed)) }
            if let shelfId = filter.shelfId { query.append(URLQueryItem(name: "shelfId", value: shelfId)) }
            if let categoryPath = filter.categoryPath,
               let data = try? JSONEncoder().encode(categoryPath),
               let encoded = String(data: data, encoding: .utf8) {
                query.append(URLQueryItem(name: "category", value: encoded))
            }
            if let tag = filter.tag { query.append(URLQueryItem(name: "tag", value: tag)) }
            if let format = filter.format { query.append(URLQueryItem(name: "format", value: format)) }
            if let readStatus = filter.readStatus { query.append(URLQueryItem(name: "readStatus", value: readStatus.rawValue)) }
            let response = try await decode(Page.self, request(["books"], query: query))
            result.append(contentsOf: response.data.filter(\.readable))
            if let limit, result.count >= limit { return Array(result.prefix(limit)) }
            if response.data.isEmpty || page * response.pageSize >= response.total { return result }
            page += 1
        }
    }

    func moveToTrash(_ id: String) async throws {
        struct Receipt: Decodable { let succeeded: Int }
        let receipt: Receipt = try await readingMutation("POST", ["books", "batch", "trash"], ["ids": [id]])
        guard receipt.succeeded == 1 else { throw ServerError.api(409, code: "BOOK_NOT_FOUND", message: "This book could not be moved to the trash.") }
    }

    func restoreBook(_ id: String) async throws { try await bookLifecycle("POST", ["books", id, "restore"]) }
    func permanentlyDeleteBook(_ id: String, deletedAt: Int) async throws {
        guard try await books(trash: true).contains(where: { $0.id == id && $0.deletedAt == deletedAt }) else {
            throw ServerError.status(409)
        }
        try await bookLifecycle("DELETE", ["books", id, "permanent"], query: [URLQueryItem(name: "expectedDeletedAt", value: String(deletedAt))])
    }

    private func bookLifecycle(_ method: String, _ path: [String], query: [URLQueryItem] = []) async throws {
        var request = try request(path, query: query)
        request.httpMethod = method
        let (data, response) = try await session.data(for: request)
        try check(response, data: data)
    }

    func upload(_ file: URL, allowCorresponding: Bool = false) async throws -> UploadResult {
        guard accountID != nil else { throw ServerError.status(401) }
        let account = try await currentAccount()
        let instance = try await instanceInfo()
        guard account.role == "owner" || instance.allowUserUpload != false else { throw ServerError.status(403) }
        let maxBytes = min(ReadingPublication.maxFileSize, instance.uploadMaxBytes ?? ReadingPublication.maxFileSize)
        let boundary = UUID().uuidString
        let payload = try await Task.detached(priority: .userInitiated) {
            try Self.uploadPayload(file, boundary: boundary, allowCorresponding: allowCorresponding, maxBytes: maxBytes)
        }.value
        defer { try? FileManager.default.removeItem(at: payload) }
        var request = try request(["books"])
        request.httpMethod = "POST"
        request.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        let (data, response) = try await session.upload(for: request, fromFile: payload)
        try check(response, data: data)
        return try JSONDecoder().decode(UploadResult.self, from: data)
    }

    private nonisolated static func uploadPayload(_ file: URL, boundary: String, allowCorresponding: Bool, maxBytes: Int) throws -> URL {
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

    func shelves() async throws -> [ServerShelf] {
        try await get(["shelves"])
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
        let (data, response) = try await session.data(for: request)
        try check(response, data: data)
    }

    func categories(in libraryID: String) async throws -> [ServerCategory] {
        try await get(["libraries", libraryID, "categories"])
    }

    func tags(in libraryID: String? = nil) async throws -> [ServerTag] {
        if let libraryID {
            return try await get(["libraries", libraryID, "tags"])
        }
        return try await get(["tags"])
    }

    func books(in library: ServerLibrary, filter: BookQueryFilter = BookQueryFilter()) async throws -> [ServerBook] {
        var result: [ServerBook] = []
        var page = 1
        while true {
            var query = pagination(page)
            query.append(URLQueryItem(name: "sortBy", value: filter.sortBy.rawValue))
            query.append(URLQueryItem(name: "sortOrder", value: filter.sortOrder.rawValue))
            let trimmed = filter.search.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty { query.append(URLQueryItem(name: "q", value: trimmed)) }
            if let categoryPath = filter.categoryPath,
               let data = try? JSONEncoder().encode(categoryPath),
               let encoded = String(data: data, encoding: .utf8) {
                query.append(URLQueryItem(name: "category", value: encoded))
            }
            if let tag = filter.tag { query.append(URLQueryItem(name: "tag", value: tag)) }
            if let format = filter.format { query.append(URLQueryItem(name: "format", value: format)) }
            let response: CatalogPage = try await get(["libraries", library.id, "books"], query: query)
            for work in response.items {
                let versions = work.versions.filter { ["epub", "txt"].contains($0.format) }
                if let version = versions.first(where: { $0.id == work.defaultVersionLinkId }) ?? versions.first {
                    let effective = version.effective
                    var metadata = effective?.bookmeta ?? DeviceBookMetadata()
                    metadata.authors = effective?.authors
                    metadata.description = effective?.description ?? metadata.description
                    result.append(ServerBook(id: version.bookVersionId, title: effective?.title ?? work.title, format: version.format,
                                             revisionId: nil, size: version.size, author: effective?.author ?? work.author,
                                             coverKey: effective == nil ? work.coverKey : effective?.coverKey,
                                             coverPaletteKey: effective?.coverPaletteKey,
                                             categoryPath: work.categoryPath, tags: work.tags,
                                             sharedLibraryId: library.id, sharedVersionLinkId: version.id,
                                             collected: version.collected, ownsSource: version.ownsSource,
                                             sharedMetadata: metadata, sharedWordCount: version.wordCount))
                }
            }
            if response.items.isEmpty || page * response.pageSize >= response.total { return result }
            page += 1
        }
    }

    func coverData(for bookID: String) async -> Data? {
        guard accountID != nil else { return nil }
        guard let request = try? request(["books", bookID, "cover"], query: [URLQueryItem(name: "size", value: "thumb")]),
              let (data, response) = try? await session.data(for: request),
              let http = response as? HTTPURLResponse,
              (200..<300).contains(http.statusCode),
              !data.isEmpty else {
            return nil
        }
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
            descriptionOverride: extra.descriptionOverride
        )
    }

    func savePrivateBook(_ bookID: String, book: [String: Any]? = nil, organization: [String: Any]? = nil) async throws -> ServerBook {
        var payload: [String: Any] = [:]
        if let book { payload["book"] = book }
        if let organization { payload["organization"] = organization }
        return try await readingMutation("POST", ["books", bookID, "save"], payload)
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

    func readingContent(for book: ServerBook, accountID: String) throws -> ReadingContent {
        guard self.accountID == accountID else { throw ServerError.status(403) }
        guard book.readable else { throw PublicationError.unsupported }
        guard let revision = book.revisionId, !revision.isEmpty else { throw PublicationError.revision }
        return .server(instance: baseURL, accountID: accountID, bookVersionID: book.id, revisionID: revision)
    }

    func onlinePublication(for book: ServerBook, content: ReadingContent) async throws -> ReadingPublication {
        let scope = try readingScope(content)
        let request = try request(["books", scope.book, "reader", "manifest"], query: [
            URLQueryItem(name: "revisionId", value: scope.revision)
        ])
        let (data, response) = try await session.data(for: request)
        try Task.checkCancellation()
        do {
            try check(response, data: data)
        } catch let error as ServerError where (error.httpStatus == 404 && error.code == nil)
            || (error.httpStatus == 415 && error.code == "READER_ENTRY_UNSUPPORTED") {
            return try await downloadPublication(for: book, content: content)
        }
        let manifest = try JSONDecoder().decode(Envelope<ServerPublicationManifest.Metadata>.self, from: data).data
        guard manifest.bookId == scope.book, manifest.revisionId == scope.revision else { throw PublicationError.revision }
        if manifest.formatVersion != 1 || manifest.entries.contains(where: { $0.size > ServerPublicationManifest.Entry.entryLimit && !$0.isMedia }) {
            return try await downloadPublication(for: book, content: content)
        }
        return ReadingPublication(title: book.title, content: content, readStatus: book.readStatus, format: book.format,
                                  manifest: ServerPublicationManifest(data: data, entries: manifest.entries))
    }

    func publicationEntry(_ entry: ServerPublicationManifest.Entry, content: ReadingContent,
                          prefetch: Bool) async throws -> (Data, String) {
        let scope = try readingScope(content)
        let useMedia = entry.isMedia && entry.size > ServerPublicationManifest.Entry.entryLimit
        var request = try request(["books", scope.book, "reader", useMedia ? "media" : "entry"], query: [
            URLQueryItem(name: "revisionId", value: scope.revision),
            URLQueryItem(name: "path", value: entry.path)
        ])
        if prefetch {
            request.allowsConstrainedNetworkAccess = false
            request.allowsExpensiveNetworkAccess = false
        }
        if useMedia {
            guard entry.size <= ReadingPublication.maxFileSize else { throw PublicationError.size }
            let (file, response) = try await session.download(for: request)
            defer { try? FileManager.default.removeItem(at: file) }
            try Task.checkCancellation()
            let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            try check(response, data: size <= 64 * 1024 ? try Data(contentsOf: file) : nil)
            guard size == entry.size else { throw ServerError.invalidResponse }
            return (try Data(contentsOf: file, options: .alwaysMapped), response.mimeType ?? entry.mediaType)
        }
        let (data, response) = try await session.data(for: request)
        try Task.checkCancellation()
        try check(response, data: data)
        return (data, response.mimeType ?? entry.mediaType)
    }

    func downloadPublication(for book: ServerBook, content: ReadingContent) async throws -> ReadingPublication {
        let scope = try readingScope(content)
        guard (book.size ?? 0) <= ReadingPublication.maxFileSize else { throw PublicationError.size }
        let (file, response) = try await session.download(for: request(["books", scope.book, "file"], query: [
            URLQueryItem(name: "reader", value: "1"), URLQueryItem(name: "revisionId", value: scope.revision)
        ]))
        defer { try? FileManager.default.removeItem(at: file) }
        try Task.checkCancellation()
        try check(response)
        guard response.mimeType == "application/epub+zip" else { throw ServerError.invalidResponse }
        let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size > 0, size <= ReadingPublication.maxFileSize else { throw PublicationError.size }
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
        let input = directory.appendingPathComponent("book.epub")
        do {
            try FileManager.default.moveItem(at: file, to: input)
        } catch {
            try? FileManager.default.removeItem(at: directory)
            throw error
        }
        return ReadingPublication(title: book.title, input: input, content: content,
            temporaryDirectory: directory, readStatus: book.readStatus, format: book.format)
    }

    private struct ReaderAccountSettings: Decodable {
        let readingConfig: String?
        let customThemes: String?
    }

    func cachedReaderTheme(for content: ReadingContent) -> ReaderTheme? {
        guard let account else { return nil }
        if case .server = content, (try? readingScope(content)) == nil { return nil }
        let cached = UserDefaults.standard.data(forKey: readerThemeCacheKey(account))
            .flatMap { try? JSONDecoder().decode(ReaderTheme.self, from: $0) }
        return (cached ?? ReaderTheme()).withDeviceSettings(for: content, account: account)
    }

    func readerTheme(for content: ReadingContent, offline: Bool = false) async -> ReaderTheme? {
        if offline { return cachedReaderTheme(for: content) }
        guard let account else { return nil }
        if case .server = content, (try? readingScope(content)) == nil { return nil }
        let key = readerThemeCacheKey(account)
        let cached = UserDefaults.standard.data(forKey: key).flatMap { try? JSONDecoder().decode(ReaderTheme.self, from: $0) }
        var theme = cached ?? ReaderTheme()
        var connected = true
        if connected {
            do {
                let settings: ReaderAccountSettings = try await get(["settings"])
                theme.readingConfig = settings.readingConfig
                theme.customThemes = settings.customThemes
            } catch where Self.isTransportFailure(error) {
                connected = false
            } catch { return nil }
        }

        if connected {
            do {
                theme.instanceThemes = try await routeJSON(["reading-themes", "instance"])
            } catch where Self.isTransportFailure(error) {
            } catch { theme.instanceThemes = nil }

            struct Font: Decodable {
                let id: String
                let name: String?
            }
            do {
                let fonts: [Font] = try await get(["fonts"])
                theme.availableFonts = fonts.map(\.id)
                theme.availableFontNames = Dictionary(uniqueKeysWithValues: fonts.compactMap { font in
                    guard let name = font.name, !name.isEmpty else { return nil }
                    return (font.id, name)
                })
            } catch where Self.isTransportFailure(error) {
            } catch {
                theme.availableFonts = []
                theme.availableFontNames = nil
            }

            guard self.account == account else { return nil }
            if let data = try? JSONEncoder().encode(theme) { UserDefaults.standard.set(data, forKey: key) }
        }
        guard self.account == account else { return nil }
        return theme.withDeviceSettings(for: content, account: account)
    }

    @discardableResult
    func updateReaderConfig(_ edit: (inout [String: Any]) throws -> Void) async throws -> String {
        guard let account else { throw ServerError.status(401) }
        for attempt in 0..<3 {
            let settings: ReaderAccountSettings = try await get(["settings"])
            var config = try ReaderTheme.configObject(settings.readingConfig)
            try edit(&config)
            guard self.account == account else { throw ServerError.status(403) }
            let payload: [String: Any] = [
                "readingConfig": try ReaderTheme.serialize(config),
                "expectedReadingConfig": settings.readingConfig.map { $0 as Any } ?? NSNull(),
            ]
            do {
                let settings: ReaderAccountSettings = try await readingMutation("PUT", ["settings"], payload)
                guard self.account == account, let updated = settings.readingConfig else { throw ServerError.invalidResponse }
                let key = readerThemeCacheKey(account)
                let cached = UserDefaults.standard.data(forKey: key).flatMap { try? JSONDecoder().decode(ReaderTheme.self, from: $0) }
                var theme = cached ?? ReaderTheme()
                theme.readingConfig = updated
                theme.customThemes = settings.customThemes
                if let data = try? JSONEncoder().encode(theme) { UserDefaults.standard.set(data, forKey: key) }
                return updated
            } catch let error as ServerError where error.httpStatus == 409 && attempt < 2 {
                continue
            }
        }
        throw ServerError.status(409)
    }

    private func readerThemeCacheKey(_ account: ServerAccount) -> String {
        "bookdock.reader.account." + ReadingContent.hash([account.instance.absoluteString, account.id])
    }

    func readerThemeResource(kind: String, id: String, offline: Bool = false) async throws -> ReaderThemeResource {
        guard let account, id.range(of: "^[A-Za-z0-9_-]{1,100}$", options: .regularExpression) != nil else {
            throw ServerError.invalidResponse
        }
        let route: [String]
        let mimeTypes: Set<String>
        switch kind {
        case "image":
            route = ["reading-themes", "assets", id]
            mimeTypes = ["image/png", "image/jpeg", "image/webp"]
        case "font":
            route = ["fonts", id, "file"]
            mimeTypes = ["font/ttf", "font/otf", "font/woff", "font/woff2"]
        default: throw ServerError.invalidResponse
        }

        let destination = URL.cachesDirectory.appendingPathComponent("ReaderAppearance", isDirectory: true)
            .appendingPathComponent(ReadingContent.hash([account.instance.absoluteString, account.id, kind, id]))
        if !offline {
            do {
                let (file, response) = try await session.download(for: request(route))
                defer { try? FileManager.default.removeItem(at: file) }
                try check(response)
                guard self.account == account, let mime = response.mimeType, mimeTypes.contains(mime) else {
                    throw ServerError.invalidResponse
                }
                let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
                guard size > 0, size <= (kind == "image" ? 20 * 1024 * 1024 : 100 * 1024 * 1024) else {
                    throw PublicationError.size
                }
                let asset = ReaderThemeResource(mime: mime, data: try Data(contentsOf: file, options: .mappedIfSafe))
                try? FileManager.default.createDirectory(at: destination.deletingLastPathComponent(), withIntermediateDirectories: true)
                let encoder = PropertyListEncoder()
                encoder.outputFormat = .binary
                if let cached = try? encoder.encode(asset) { try? cached.write(to: destination, options: .atomic) }
                return asset
            } catch where Self.isTransportFailure(error) {
                // Previously authorized resources stay available with the offline theme.
            } catch {
                try? FileManager.default.removeItem(at: destination)
                throw error
            }
        }
        guard self.account == account else { throw ServerError.status(403) }
        return try PropertyListDecoder().decode(ReaderThemeResource.self, from: Data(contentsOf: destination))
    }

    private func routeJSON(_ route: [String], field: String? = nil) async throws -> String? {
        let (data, response) = try await session.data(for: request(route))
        try check(response)
        guard let responseBody = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let envelope = responseBody["data"] as? [String: Any] else { throw ServerError.invalidResponse }
        let value = field.flatMap { envelope[$0] as? [String: Any] } ?? (field == nil ? envelope : nil)
        guard let value, JSONSerialization.isValidJSONObject(value) else { return nil }
        return String(data: try JSONSerialization.data(withJSONObject: value), encoding: .utf8)
    }

    func acknowledgeReadRevision(_ content: ReadingContent) async throws {
        let scope = try readingScope(content)
        struct Receipt: Decodable { let revisionId: String }
        let receipt: Receipt = try await readingMutation("PUT", ["books", scope.book, "read-revision"],
                                                         ["revisionId": scope.revision])
        guard receipt.revisionId == scope.revision else { throw ServerError.invalidResponse }
    }

    func requireReadingSync() async throws {
        let health: Health = try await get(["health"])
        guard health.ok, (health.readingSyncVersion ?? 0) >= 1 else { throw ServerError.syncUnsupported }
    }

    func readingData(_ content: ReadingContent) async throws -> (ReaderProgress?, [ReaderMark], [ReaderTime]) {
        async let progress = readingProgress(content)
        let (marks, sessions) = try await readingRecords(content)
        return try await (progress, marks, sessions)
    }

    func readingRecords(_ content: ReadingContent) async throws -> ([ReaderMark], [ReaderTime]) {
        let scope = try readingScope(content)
        async let marks: [ReaderMark] = get(["annotations", "book", scope.book])
        async let sessions = readingTimes(book: scope.book)
        return try await (marks, sessions)
    }

    func readingProgress(_ content: ReadingContent) async throws -> ReaderProgress? {
        let scope = try readingScope(content)
        return try await get(["progress", scope.book], query: [URLQueryItem(name: "expectedUserId", value: accountID)])
    }

    func createMark(_ mark: ReaderMark, content: ReadingContent, requestID: String? = nil) async throws -> ReaderMark {
        let scope = try readingScope(content)
        var body: [String: Any] = [
            "type": mark.type.rawValue, "revisionId": scope.revision, "cfiRange": mark.cfiRange ?? "",
            "text": mark.text, "style": mark.style, "color": mark.color
        ]
        body["cfiAnchor"] = mark.cfiAnchor
        body["chapter"] = mark.chapter
        body["note"] = mark.note
        if mark.type == .note {
            body["requestId"] = requestID
            body["visibility"] = "private"
        }
        body["expectedUserId"] = accountID
        return try await readingMutation("POST", ["annotations", "book", scope.book], body)
    }

    func editMark(_ mark: ReaderMark, content: ReadingContent) async throws -> ReaderMark {
        _ = try readingScope(content)
        let fields = mark.type == .note ? ["note": mark.note ?? ""] : ["text": mark.text]
        return try await readingMutation("PUT", ["annotations", mark.id], fields)
    }

    func deleteMark(_ markID: String, content: ReadingContent) async throws {
        _ = try readingScope(content)
        var request = try request(["annotations", markID])
        request.httpMethod = "DELETE"
        let (data, response) = try await session.data(for: request)
        try check(response, data: data)
    }

    func saveProgress(_ anchor: ReaderAnchor, content: ReadingContent, expectedUpdatedAt: Int?, requestID: String) async throws -> ReaderProgress {
        let scope = try readingScope(content)
        guard let accountID, let fraction = anchor.fraction else { throw ServerError.invalidResponse }
        return try await readingMutation("PUT", ["progress", scope.book], [
            "expectedUserId": accountID, "revisionId": scope.revision, "cfi": anchor.cfi,
            "expectedUpdatedAt": expectedUpdatedAt.map { $0 as Any } ?? NSNull(), "requestId": requestID,
            "contentCfi": anchor.cfi, "fraction": fraction, "percent": fraction * 100,
            "chapter": anchor.chapter ?? ""
        ])
    }

    func setReadStatus(_ status: ReaderReadStatus, content: ReadingContent) async throws {
        let scope = try readingScope(content)
        let _: ServerBook = try await readingMutation("PATCH", ["books", scope.book], ["readStatus": status.rawValue])
    }

    func addReadingTime(_ time: ReaderTime, timezone: String, content: ReadingContent) async throws {
        let scope = try readingScope(content)
        guard let accountID, let started = time.startedAt, let ended = time.endedAt else {
            throw ServerError.invalidResponse
        }
        struct Receipt: Decodable {}
        let _: Receipt = try await readingMutation("POST", ["reading-records"], [
            "expectedUserId": accountID, "revisionId": scope.revision, "bookId": scope.book,
            "requestId": time.id, "source": "manual", "date": time.date, "timezone": timezone,
            "durationSeconds": time.durationSeconds, "startedAt": started, "endedAt": ended, "continuous": true
        ])
    }

    func readingTimes(book: String) async throws -> [ReaderTime] {
        struct Page: Decodable { let items: [ReaderTime] }
        let page: Page = try await get(["reading-records", "book", book, "sessions"])
        return page.items
    }

    func archiveBooks() async throws -> [ServerArchiveBook] {
        struct ArchiveBooksPage: Decodable {
            let entries: [ServerArchiveBook]
            let page: Int
            let hasMore: Bool
        }
        var result: [ServerArchiveBook] = []
        var page = 1
        while true {
            let response: ArchiveBooksPage = try await get(
                ["archive", "books"],
                query: [
                    URLQueryItem(name: "page", value: String(page)),
                    URLQueryItem(name: "pageSize", value: "50"),
                    URLQueryItem(name: "sort", value: "recent")
                ]
            )
            result.append(contentsOf: response.entries)
            if !response.hasMore || response.entries.isEmpty || page >= 10 { return result }
            page += 1
        }
    }

    func archiveBookAnnotations(bookVersionID: String) async throws -> [ServerArchiveAnnotation] {
        struct DetailEnvelope: Decodable {
            let annotations: [ServerArchiveAnnotation]
        }
        let detail: DetailEnvelope = try await get(["archive", "books", bookVersionID])
        return detail.annotations
    }

    private func readingScope(_ content: ReadingContent) throws -> (book: String, revision: String) {
        guard case let .server(instance, user, book, revision) = content, instance == baseURL, user == accountID else {
            throw ServerError.status(403)
        }
        return (book, revision)
    }

    private func readingMutation<Value: Decodable>(_ method: String, _ route: [String], _ body: [String: Any]) async throws -> Value {
        var request = try request(route)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        return try await decode(Envelope<Value>.self, request).data
    }

    private func pagination(_ page: Int) -> [URLQueryItem] {
        [URLQueryItem(name: "page", value: String(page)), URLQueryItem(name: "pageSize", value: "50")]
    }

    private func request(_ route: [String], query: [URLQueryItem] = []) throws -> URLRequest {
        var url = baseURL.appendingPathComponent("api").appendingPathComponent("v1")
        for segment in route {
            guard !segment.contains("/"), !segment.contains("\\"), segment != ".", segment != ".." else {
                throw ServerError.invalidResponse
            }
            url.appendPathComponent(segment)
        }
        guard var components = URLComponents(url: url, resolvingAgainstBaseURL: false) else { throw ServerError.address }
        components.queryItems = query.isEmpty ? nil : query
        guard let endpoint = components.url else { throw ServerError.address }
        return URLRequest(url: endpoint)
    }

    private func get<Value: Decodable>(_ route: [String], query: [URLQueryItem] = []) async throws -> Value {
        try await decode(Envelope<Value>.self, request(route, query: query)).data
    }

    private func decode<Value: Decodable>(_ type: Value.Type, _ request: URLRequest) async throws -> Value {
        let (data, response) = try await session.data(for: request)
        try check(response, data: data)
        return try JSONDecoder().decode(type, from: data)
    }

    private func check(_ response: URLResponse, data: Data? = nil) throws {
        guard let response = response as? HTTPURLResponse else { throw ServerError.invalidResponse }
        guard (200..<300).contains(response.statusCode) else {
            struct Failure: Decodable {
                struct Payload: Decodable { let code: String; let message: String }
                let error: Payload
            }
            if let data, let failure = try? JSONDecoder().decode(Failure.self, from: data) {
                throw ServerError.api(response.statusCode, code: failure.error.code, message: failure.error.message)
            }
            throw ServerError.status(response.statusCode)
        }
        try? saveSession(ifActive: true)
    }

    static func isTransportFailure(_ error: Error) -> Bool {
        guard let error = error as? URLError else { return false }
        return [.notConnectedToInternet, .networkConnectionLost, .cannotConnectToHost,
                .cannotFindHost, .dnsLookupFailed, .timedOut, .internationalRoamingOff,
                .dataNotAllowed].contains(error.code)
    }

    private final class RedirectGuard: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }
}

enum ServerError: LocalizedError {
    case address, invalidResponse, syncUnsupported, status(Int)
    case api(Int, code: String, message: String)

    var httpStatus: Int? {
        switch self {
        case .status(let status), .api(let status, _, _): return status
        default: return nil
        }
    }

    var code: String? {
        if case .api(_, let code, _) = self { return code }
        return nil
    }

    var errorDescription: String? {
        switch self {
        case .address: return bookDockText("请输入有效的 HTTP 或 HTTPS 实例地址。")
        case .invalidResponse: return bookDockText("实例返回的数据不符合 BookDock 契约。")
        case .syncUnsupported: return bookDockText("此实例尚不支持安全的离线回传。待同步记录已保留。")
        case .status(let status): return bookDockText("服务器请求失败（HTTP \(status)）。")
        case .api(_, _, let message): return message
        }
    }
}
