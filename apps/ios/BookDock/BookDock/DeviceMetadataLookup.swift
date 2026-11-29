import Foundation

final class DeviceMetadataLookup {
    enum Provider: String, CaseIterable, Identifiable {
        case openlibrary, bangumi

        var id: String { rawValue }
    }

    struct Candidate: Identifiable {
        let id: String
        let provider: Provider
        var metadata: DeviceBookMetadata
        let sourceURL: URL
        var coverURL: URL?
        var tags: [String] = []
    }

    private struct OpenLibrarySearch: Decodable {
        struct Book: Decodable {
            let key: String?
            let title: String?
            let author_name: [String]?
            let first_publish_year: Int?
            let cover_i: Int?
        }
        let docs: [Book]
    }

    private struct OpenLibraryWork: Decodable {
        enum Text: Decodable {
            case plain(String), boxed(String)

            init(from decoder: Decoder) throws {
                struct Box: Decodable { let value: String }
                let value = try decoder.singleValueContainer()
                if let text = try? value.decode(String.self) { self = .plain(text) }
                else { self = .boxed(try value.decode(Box.self).value) }
            }

            var value: String {
                switch self {
                case let .plain(text), let .boxed(text): return text
                }
            }
        }

        let title: String?
        let description: Text?
        let covers: [Int]?
        let subjects: [String]?
    }

    private struct BangumiSearch: Decodable { let data: [BangumiBook] }
    private struct BangumiBook: Decodable {
        struct Images: Decodable { let medium: URL? }
        struct Tag: Decodable { let name: String }
        struct Field: Decodable { let key: String; let value: ServiceJSON }
        let id: Int
        let name: String
        let name_cn: String?
        let summary: String?
        let date: String?
        let images: Images?
        let tags: [Tag]?
        let infobox: [Field]?
    }

    static let shared = DeviceMetadataLookup()
    private static let sources = Set(["openlibrary.org", "api.bgm.tv"])
    private static let covers = Set(["covers.openlibrary.org", "lain.bgm.tv"])
    private let session: URLSession

    init(configuration: URLSessionConfiguration = .ephemeral) {
        configuration.timeoutIntervalForRequest = 20
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.urlCache = URLCache(memoryCapacity: 4 * 1024 * 1024, diskCapacity: 0, directory: nil)
        session = URLSession(configuration: configuration, delegate: Redirects(), delegateQueue: nil)
    }

    deinit { session.invalidateAndCancel() }

    func search(_ rawQuery: String, in provider: Provider) async throws -> [Candidate] {
        let query = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty, query.utf16.count <= 200 else { throw ReaderServiceError.invalidInput }
        switch provider {
        case .openlibrary:
            var endpoint = URLComponents(string: "https://openlibrary.org/search.json")!
            endpoint.queryItems = [.init(name: "title", value: query), .init(name: "limit", value: "20"),
                                   .init(name: "fields", value: "key,title,author_name,first_publish_year,cover_i")]
            guard let url = endpoint.url else { throw ReaderServiceError.invalidInput }
            let result: OpenLibrarySearch = try await json(URLRequest(url: url))
            return result.docs.prefix(20).compactMap { item in
                guard let id = item.key, Self.isWorkID(id), let title = item.title, !title.isEmpty,
                      let source = URL(string: "https://openlibrary.org\(id)") else { return nil }
                let metadata = DeviceBookMetadata(title: title, authors: item.author_name.map { Array($0.prefix(10)) },
                                                  published: item.first_publish_year.map(String.init))
                return Candidate(id: id, provider: provider, metadata: metadata, sourceURL: source,
                                 coverURL: Self.openLibraryCover(item.cover_i))
            }
        case .bangumi:
            var request = URLRequest(url: URL(string: "https://api.bgm.tv/v0/search/subjects?limit=20")!)
            request.httpMethod = "POST"
            request.httpBody = try JSONSerialization.data(withJSONObject: ["keyword": query, "filter": ["type": [1]]])
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            let result: BangumiSearch = try await json(request)
            return result.data.prefix(20).map { Self.bangumi($0) }
        }
    }

    func detail(for candidate: Candidate) async throws -> Candidate {
        switch candidate.provider {
        case .openlibrary:
            guard Self.isWorkID(candidate.id), let url = URL(string: "https://openlibrary.org\(candidate.id).json") else {
                throw ReaderServiceError.invalidInput
            }
            let work: OpenLibraryWork = try await json(URLRequest(url: url))
            var result = candidate
            result.metadata.title = work.title ?? result.metadata.title
            result.metadata.description = work.description?.value
            result.metadata.subjects = work.subjects.map { Array($0.prefix(30)) }
            result.coverURL = Self.openLibraryCover(work.covers?.first(where: { $0 > 0 })) ?? candidate.coverURL
            return result
        case .bangumi:
            guard let id = Int(candidate.id), id > 0,
                  let url = URL(string: "https://api.bgm.tv/v0/subjects/\(id)") else { throw ReaderServiceError.invalidInput }
            return Self.bangumi(try await json(URLRequest(url: url)))
        }
    }

    func cover(for candidate: Candidate) async throws -> Data {
        guard let url = candidate.coverURL, Self.allowed(url, hosts: Self.covers) else {
            throw ReaderServiceError.unavailable
        }
        let (data, response) = try await load(URLRequest(url: url), hosts: Self.covers, limit: 10 * 1024 * 1024,
                                              archiveCover: url.host == "covers.openlibrary.org")
        guard response.mimeType?.hasPrefix("image/") == true, !data.isEmpty else { throw PublicationError.invalid }
        return data
    }

    private func json<T: Decodable>(_ request: URLRequest) async throws -> T {
        let (data, _) = try await load(request, hosts: Self.sources, limit: 2 * 1024 * 1024)
        return try JSONDecoder().decode(T.self, from: data)
    }

    private func load(_ input: URLRequest, hosts: Set<String>, limit: Int, archiveCover: Bool = false) async throws
        -> (Data, HTTPURLResponse) {
        guard let url = input.url, Self.allowed(url, hosts: hosts) else { throw ReaderServiceError.invalidInput }
        var request = input
        request.setValue("BookDock/iOS (https://github.com/BookdockDevs/bookdock)", forHTTPHeaderField: "User-Agent")
        let (bytes, rawResponse) = try await session.bytes(for: request)
        guard let response = rawResponse as? HTTPURLResponse, let responseURL = response.url,
              Self.allowed(responseURL, hosts: hosts) || (archiveCover && Self.isArchiveCover(responseURL)) else {
            throw ReaderServiceError.invalidResponse
        }
        guard (200..<300).contains(response.statusCode) else { throw ServerError.status(response.statusCode) }
        guard response.expectedContentLength <= limit else { throw PublicationError.size }
        var data = Data()
        for try await byte in bytes {
            guard data.count < limit else { throw PublicationError.size }
            data.append(byte)
        }
        return (data, response)
    }

    private static func isWorkID(_ value: String) -> Bool {
        value.range(of: #"^/works/OL[0-9]+W$"#, options: .regularExpression) != nil
    }

    private static func openLibraryCover(_ id: Int?) -> URL? {
        guard let id, id > 0 else { return nil }
        return URL(string: "https://covers.openlibrary.org/b/id/\(id)-M.jpg?default=false")
    }

    private static func bangumi(_ item: BangumiBook) -> Candidate {
        func field(_ key: String) -> String? {
            guard case .string(let value)? = item.infobox?.first(where: { $0.key == key })?.value else { return nil }
            return value
        }
        let title = item.name_cn.flatMap { $0.isEmpty ? nil : $0 } ?? item.name
        let metadata = DeviceBookMetadata(title: title, authors: field("作者").map { [$0] },
            description: item.summary, publisher: field("出版社"), published: field("发售日") ?? item.date,
            isbn: field("ISBN"), series: field("系列"))
        return Candidate(id: String(item.id), provider: .bangumi, metadata: metadata,
                         sourceURL: URL(string: "https://bgm.tv/subject/\(item.id)")!,
                         coverURL: item.images?.medium.flatMap { allowed($0, hosts: covers) ? $0 : nil },
                         tags: Array((item.tags ?? []).prefix(30)).map(\.name))
    }

    private nonisolated static func allowed(_ url: URL, hosts: Set<String>) -> Bool {
        url.scheme == "https" && url.host.map(hosts.contains) == true && url.user == nil && url.password == nil &&
            (url.port == nil || url.port == 443)
    }

    private nonisolated static func isArchiveCover(_ url: URL) -> Bool {
        guard let host = url.host, allowed(url, hosts: [host]) else { return false }
        if host == "archive.org" {
            return url.path.range(of: #"^/download/[a-z]_covers_[0-9]+/[a-z]_covers_[0-9]+_[0-9]+\.zip/[0-9]+-[SML]\.jpg$"#,
                                  options: .regularExpression) != nil
        }
        guard host.range(of: #"^ia[0-9]+\.us\.archive\.org$"#, options: .regularExpression) != nil,
              url.path == "/view_archive.php",
              let fields = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems, fields.count == 2,
              let archive = fields.first(where: { $0.name == "archive" })?.value,
              let file = fields.first(where: { $0.name == "file" })?.value else { return false }
        return archive.range(of: #"^/[0-9]+/items/[a-z]_covers_[0-9]+/[a-z]_covers_[0-9]+_[0-9]+\.zip$"#,
                             options: .regularExpression) != nil &&
            file.range(of: #"^[0-9]+-[SML]\.jpg$"#, options: .regularExpression) != nil
    }

    private final class Redirects: NSObject, URLSessionTaskDelegate {
        nonisolated func urlSession(_ session: URLSession, task: URLSessionTask,
            willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
            completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
            guard let origin = response.url?.host, let target = request.url else { completionHandler(nil); return }
            let originalHost = task.originalRequest?.url?.host
            let archiveCover = originalHost == "covers.openlibrary.org"
            let permitted = (origin == originalHost && DeviceMetadataLookup.allowed(target, hosts: [origin])) ||
                (archiveCover && DeviceMetadataLookup.isArchiveCover(target))
            completionHandler(permitted ? request : nil)
        }
    }
}

extension DeviceLibrary {
    static func applyLookupMetadata(_ id: UUID, metadata: DeviceBookMetadata, cover: Data? = nil) throws {
        let original = try book(id)
        let title = metadata.title ?? original.title
        let authors = metadata.authors ?? original.authors ?? []
        let coverFile = cover.map { _ in FileManager.default.temporaryDirectory.appending(component: UUID().uuidString) }
        defer { if let coverFile { try? FileManager.default.removeItem(at: coverFile) } }
        if let cover, let coverFile { try cover.write(to: coverFile, options: .withoutOverwriting) }
        try editFullMetadata(id, title: title, authors: authors, metadata: metadata, updateMembership: {})
        if let coverFile {
            do { try setCover(id, image: coverFile) }
            catch {
                try save(original)
                throw error
            }
        }
    }
}
