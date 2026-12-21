import Foundation
import Security

enum DeviceWeReadError: LocalizedError, Equatable {
    case missingKey
    case invalidKey
    case authExpired
    case invalidResponse
    case network
    case timeout
    case apiError(Int)
    case loginFailed
    case identityChanged

    var errorDescription: String? {
        switch self {
        case .missingKey: return bookDockText("请先在「设置 → 三方服务」中配置微信读书 API 密钥。")
        case .invalidKey: return bookDockText("微信读书请求失败，请检查 API 密钥或稍后重试。")
        case .authExpired: return bookDockText("微信读书登录态已失效，请重新扫码登录。")
        case .invalidResponse: return bookDockText("微信读书返回了无效响应。")
        case .network: return bookDockText("无法连接微信读书，请检查网络后重试。")
        case .timeout: return bookDockText("微信读书请求超时，请稍后重试。")
        case .apiError(let code): return String(format: bookDockText("微信读书接口返回错误（%lld）。"), code)
        case .loginFailed: return bookDockText("微信读书扫码登录失败，请重试。")
        case .identityChanged: return bookDockText("微信读书登录或密钥已更改，请返回并重新获取书单。")
        }
    }
}

struct DeviceWeReadCredential: Codable, Equatable, Sendable {
    var vid: String
    var skey: String
    var updatedAt: Int
}

enum DeviceWeReadCredentials {
    private static let service = "BookDock.device-weread-web"
    private static let account = "session"

    private static var baseQuery: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }

    static func load() -> DeviceWeReadCredential? {
        var query = baseQuery
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else { return nil }
        return try? JSONDecoder().decode(DeviceWeReadCredential.self, from: data)
    }

    static func save(_ credential: DeviceWeReadCredential) throws {
        let data = try JSONEncoder().encode(credential)
        let update = [kSecValueData as String: data]
        var status = SecItemUpdate(baseQuery as CFDictionary, update as CFDictionary)
        if status == errSecItemNotFound {
            var insert = baseQuery.merging(update) { _, new in new }
            insert[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            status = SecItemAdd(insert as CFDictionary, nil)
        }
        guard status == errSecSuccess else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
    }

    static func clear() throws {
        let status = SecItemDelete(baseQuery as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
    }
}

final class DeviceWeReadImport {
    static let shared = DeviceWeReadImport()

    private static let wereadOrigin = "https://weread.qq.com"
    private static let gatewayEndpoint = URL(string: "https://i.weread.qq.com/api/agent/gateway")!
    private static let webUserAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
    private static let colorMap: [Int: String] = [1: "red", 2: "purple", 3: "blue", 4: "green", 5: "yellow"]
    private static let maxDaySeconds = 86_400
    private static let maxPages = 400

    private let session: URLSession

    struct QRChallenge: Sendable {
        let uid: String
        let confirmURL: URL
        let cookies: [String: String]
    }

    struct ImportIdentity: Equatable {
        let channel: WeReadImportChannel
        let dataset: String

        func entryID(_ bookID: String) -> String {
            "weread:\(channel.rawValue):\(dataset):\(bookID)"
        }
    }

    struct ImportResult {
        var imported: Set<String> = []
        var failures: [String: String] = [:]
        var emptyCount = 0
    }

    struct Catalog {
        let preview: ArchiveImportPreview
        let identity: ImportIdentity
        let notebookIDs: Set<String>
    }

    private init() {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.httpShouldSetCookies = false
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        session = URLSession(configuration: config, delegate: RedirectBlocker(), delegateQueue: nil)
    }

    deinit { session.invalidateAndCancel() }

    // MARK: - Web QR Login & Session

    func verifySession() async -> WeReadSessionStatus {
        guard var credential = DeviceWeReadCredentials.load() else {
            return WeReadSessionStatus(configured: false, vid: nil, updatedAt: nil, valid: false)
        }
        do {
            var req = URLRequest(url: URL(string: "https://weread.qq.com/api/user/notebook")!)
            applyWebHeaders(&req, credential: credential)
            let (data, raw) = try await session.data(for: req)
            guard let http = raw as? HTTPURLResponse else {
                return WeReadSessionStatus(configured: true, vid: credential.vid, updatedAt: credential.updatedAt, valid: nil)
            }
            absorbRotation(http, credential: &credential)
            if http.statusCode == 401 {
                return WeReadSessionStatus(configured: true, vid: credential.vid, updatedAt: credential.updatedAt, valid: false)
            }
            guard (200..<300).contains(http.statusCode),
                  let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                return WeReadSessionStatus(configured: true, vid: credential.vid, updatedAt: credential.updatedAt, valid: nil)
            }
            let code = errCode(in: json)
            if code == -2012 || code == -2010 {
                return WeReadSessionStatus(configured: true, vid: credential.vid, updatedAt: credential.updatedAt, valid: false)
            }
            return WeReadSessionStatus(configured: true, vid: credential.vid, updatedAt: credential.updatedAt, valid: code == 0 ? true : nil)
        } catch {
            return WeReadSessionStatus(configured: true, vid: credential.vid, updatedAt: credential.updatedAt, valid: nil)
        }
    }

    func startQRLogin() async throws -> QRChallenge {
        var jar: [String: String] = [:]
        let response = try await loginPost(path: "/web/login/getuid", body: [:], jar: &jar)
        guard let uid = response["uid"] as? String, !uid.isEmpty, uid.count <= 256 else {
            throw DeviceWeReadError.invalidResponse
        }
        var components = URLComponents(string: "\(Self.wereadOrigin)/web/confirm")!
        components.queryItems = [
            URLQueryItem(name: "pf", value: "2"),
            URLQueryItem(name: "uid", value: uid),
        ]
        guard let confirmURL = components.url else { throw DeviceWeReadError.invalidResponse }
        return QRChallenge(uid: uid, confirmURL: confirmURL, cookies: jar)
    }

    func finishQRLogin(challenge: QRChallenge) async throws -> WeReadSessionStatus {
        var jar = challenge.cookies
        let deadline = Date().addingTimeInterval(115)
        var info: [String: Any] = [:]
        while true {
            try Task.checkCancellation()
            if Date() >= deadline { throw DeviceWeReadError.timeout }
            let response = try await loginPost(path: "/web/login/getinfo", body: ["uid": challenge.uid], jar: &jar)
            let candidate = (response["info"] as? [String: Any]) ?? response
            if candidate["vid"] != nil {
                info = candidate
                break
            }
            if candidate["scan"] == nil {
                throw DeviceWeReadError.loginFailed
            }
            try await Task.sleep(for: .milliseconds(700))
        }

        let vidString: String
        if let num = info["vid"] as? NSNumber {
            vidString = num.stringValue
        } else if let str = info["vid"] as? String, !str.isEmpty {
            vidString = str
        } else {
            throw DeviceWeReadError.loginFailed
        }
        guard let skey = info["skey"] as? String, !skey.isEmpty,
              let code = info["code"] as? String, !code.isEmpty else {
            throw DeviceWeReadError.loginFailed
        }

        var webLoginBody = info
        webLoginBody.removeValue(forKey: "redirect_uri")
        webLoginBody.removeValue(forKey: "expireMode")
        webLoginBody.removeValue(forKey: "pf")
        webLoginBody["fp"] = ""
        _ = try await loginPost(path: "/web/login/weblogin", body: webLoginBody, jar: &jar)

        _ = try await loginPost(
            path: "/web/login/session/init",
            body: ["vid": vidString, "pf": 0, "skey": skey, "rt": code],
            jar: &jar
        )

        try Task.checkCancellation()
        guard let finalVid = jar["wr_vid"], !finalVid.isEmpty,
              let finalSkey = jar["wr_skey"], !finalSkey.isEmpty else {
            throw DeviceWeReadError.loginFailed
        }
        let now = Int(Date().timeIntervalSince1970 * 1000)
        try DeviceWeReadCredentials.save(DeviceWeReadCredential(vid: finalVid, skey: finalSkey, updatedAt: now))
        return WeReadSessionStatus(configured: true, vid: finalVid, updatedAt: now, valid: true)
    }

    func disconnectSession() throws {
        try DeviceWeReadCredentials.clear()
    }

    // MARK: - Book List & Import

    func fetchBookList(channel: WeReadImportChannel) async throws -> Catalog {
        let identity = try currentIdentity(channel)
        let requester = try makeRequester(identity)
        let existingIDs = Set(try DeviceHistoryImport.entries().map(\.id))
        let mountedIDs = try mountedEntryIDs()

        var booksByID: [String: (title: String, author: String?, coverURL: String?, notes: Int, reviews: Int, lastReadAt: Int?, lastNoteAt: Int?)] = [:]
        var orderedIDs: [String] = []

        var cursor: Int?
        var seenCursors = Set<Int>()
        for _ in 0..<Self.maxPages {
            var params: [String: Any] = ["api_name": "/user/notebooks", "count": 100]
            params["lastSort"] = cursor
            let page = try await requester(params)
            guard let notebooks = page["books"] as? [[String: Any]] else { throw DeviceWeReadError.invalidResponse }
            for row in notebooks {
                guard let bookObj = row["book"] as? [String: Any],
                      let bookID = Self.stringValue(bookObj["bookId"]), !bookID.isEmpty else { continue }
                guard let title = Self.stringValue(bookObj["title"]), !title.isEmpty else { continue }
                let author = Self.stringValue(bookObj["author"])
                let cover = Self.stringValue(bookObj["cover"])
                let noteCount = Self.intValue(row["noteCount"]) ?? 0
                let reviewCount = Self.intValue(row["reviewCount"]) ?? 0
                let sortTime = Self.intValue(row["sort"]).map { $0 * 1000 }
                if booksByID[bookID] == nil { orderedIDs.append(bookID) }
                booksByID[bookID] = (title, author, cover, noteCount, reviewCount, nil, sortTime)
            }
            if Self.intValue(page["hasMore"]) != 1 {
                cursor = nil
                break
            }
            guard let next = Self.intValue(notebooks.last?["sort"]), seenCursors.insert(next).inserted else {
                throw DeviceWeReadError.invalidResponse
            }
            cursor = next
        }
        guard cursor == nil else { throw DeviceWeReadError.invalidResponse }
        let notebookIDs = Set(orderedIDs)

        if channel == .web {
            let shelfPayload = try await requester(["api_name": "/shelf/sync"])
            guard let shelfBooks = shelfPayload["books"] as? [[String: Any]] else { throw DeviceWeReadError.invalidResponse }
            var readTimes: [String: Int] = [:]
            if let progresses = shelfPayload["bookProgress"] as? [[String: Any]] {
                for prog in progresses {
                    if let bid = Self.stringValue(prog["bookId"]), let u = Self.intValue(prog["updateTime"]), u > 0 {
                        readTimes[bid] = u * 1000
                    }
                }
            }
            for row in shelfBooks {
                guard let bookID = Self.stringValue(row["bookId"]), !bookID.isEmpty,
                      let title = Self.stringValue(row["title"]), !title.isEmpty else { continue }
                if let type = Self.intValue(row["type"]), type == 3 { continue }
                let readAt = readTimes[bookID] ?? Self.intValue(row["readUpdateTime"]).map { $0 * 1000 }
                if var existing = booksByID[bookID] {
                    if existing.lastReadAt == nil { existing.lastReadAt = readAt }
                    booksByID[bookID] = existing
                } else {
                    orderedIDs.append(bookID)
                    booksByID[bookID] = (title, Self.stringValue(row["author"]), Self.stringValue(row["cover"]), 0, 0, readAt, nil)
                }
            }
        }

        try ensureCurrent(identity)
        let items: [ArchiveImportBook] = orderedIDs.compactMap { bookID in
            guard let info = booksByID[bookID] else { return nil }
            let entryID = identity.entryID(bookID)
            let mounted = mountedIDs.contains(entryID)
            let status = mounted ? "mounted" : existingIDs.contains(entryID) ? "imported" : "new"
            let hasAny = info.notes > 0 || info.reviews > 0 || channel == .web
            return ArchiveImportBook(
                bookKey: bookID,
                title: info.title,
                author: info.author,
                coverUrl: info.coverURL,
                status: status,
                notes: info.notes,
                reviews: 0,
                durationFacts: 0,
                lastReadAt: info.lastReadAt,
                lastNoteAt: info.lastNoteAt,
                selectable: hasAny && !mounted
            )
        }

        let preview = ArchiveImportPreview(
            previewId: nil,
            source: .weread,
            scope: .all,
            items: items,
            skipped: 0,
            unprocessable: []
        )
        return Catalog(preview: preview, identity: identity, notebookIDs: notebookIDs)
    }

    @discardableResult
    func importBooks(
        catalog: Catalog,
        scope: ArchiveScope,
        bookKeys: [String]
    ) async throws -> ImportResult {
        let identity = catalog.identity
        let requester = try makeRequester(identity)
        let itemsByKey = Dictionary(uniqueKeysWithValues: catalog.preview.items.map { ($0.bookKey, $0) })

        var result = ImportResult()
        var entries: [DeviceHistoryImport.Entry] = []
        for bookID in Set(bookKeys).sorted() {
            guard let item = itemsByKey[bookID], item.selectable else { throw DeviceWeReadError.invalidResponse }
            do {
                if let entry = try await fetchEntry(item, identity: identity, scope: scope,
                                                    hasNotebook: catalog.notebookIDs.contains(bookID), requester: requester) {
                    entries.append(entry)
                    result.imported.insert(bookID)
                } else {
                    result.emptyCount += 1
                }
            } catch {
                try ensureCurrent(identity)
                if let failure = error as? DeviceWeReadError, failure == .authExpired || failure == .invalidKey { throw failure }
                result.failures[bookID] = BookDockServer.userFacingMessage(for: error)
            }
        }

        try ensureCurrent(identity)
        if !entries.isEmpty {
            let mounted = try mountedEntryIDs()
            entries.removeAll { mounted.contains($0.id) }
            for bookID in bookKeys where mounted.contains(identity.entryID(bookID)) {
                result.imported.remove(bookID)
                result.failures[bookID] = bookDockText("此记录已关联到本机书籍。")
            }
        }
        let preview = DeviceHistoryImport.Preview(entries: entries, skipped: 0)
        try DeviceHistoryImport.apply(preview, selectedIDs: Set(entries.map(\.id)), scope: scope)
        return result
    }

    private func mountedEntryIDs() throws -> Set<String> {
        let books = try DeviceBook.list(includeRemoved: true) + DeviceBook.list(deleted: true)
        var mounted = Set<String>()
        for book in books where book.removeReadingData != true {
            let records = try DeviceReadingRecords(content: book.content).load()
            if let durations = records.mountedArchiveDurations {
                mounted.formUnion(durations.keys.filter { $0.hasPrefix("weread:") })
            }
        }
        return mounted
    }

    private func fetchEntry(
        _ item: ArchiveImportBook, identity: ImportIdentity, scope: ArchiveScope, hasNotebook: Bool, requester: Requester
    ) async throws -> DeviceHistoryImport.Entry? {
        let bookID = item.bookKey
        let entryID = identity.entryID(bookID)
        var marks: [ReaderMark] = []
        var timeMap: [String: DeviceHistoryImport.UndatedTime] = [:]

        if scope != .time && hasNotebook {
            var chapterTitles: [Int: String] = [:]
            let bmPayload = try await requester(["api_name": "/book/bookmarklist", "bookId": bookID])
            if let chapters = bmPayload["chapters"] as? [[String: Any]] {
                for ch in chapters {
                    if let uid = Self.intValue(ch["chapterUid"]), let chTitle = Self.stringValue(ch["title"]) {
                        chapterTitles[uid] = chTitle
                    }
                }
            }
            let updated = bmPayload["updated"] as? [[String: Any]]
            if updated == nil && (item.notes > 0 || bmPayload["updated"] != nil) { throw DeviceWeReadError.invalidResponse }
            if let updated {
                for row in updated {
                    guard let text = Self.stringValue(row["markText"]), !text.isEmpty else { continue }
                    let bmID = Self.stringValue(row["bookmarkId"]) ?? ReadingContent.hash([bookID, text])
                    let chUid = Self.intValue(row["chapterUid"])
                    let chapter = chUid.flatMap { chapterTitles[$0] } ?? Self.stringValue(row["chapterName"])
                    let createdAt = Self.intValue(row["createTime"]).map { $0 * 1000 }
                    let colorCode = Self.intValue(row["colorStyle"]) ?? 0
                    let color = Self.colorMap[colorCode] ?? "yellow"
                    let chIdx = Self.intValue(row["chapterIdx"])
                    marks.append(ReaderMark(
                        id: "\(entryID):hl:\(bmID)",
                        type: .highlight,
                        cfiRange: nil,
                        cfiAnchor: nil,
                        text: text,
                        note: nil,
                        chapter: chapter,
                        style: "highlight",
                        color: color,
                        revisionId: nil,
                        locationAvailable: false,
                        createdAt: createdAt,
                        updatedAt: createdAt,
                        visibility: nil,
                        images: nil,
                        contextText: nil,
                        chapterHref: nil,
                        importChapterIndex: chIdx
                    ))
                }
            }
            var cursor: Int?
            var seenCursors = Set<Int>()
            for _ in 0..<Self.maxPages {
                var params: [String: Any] = ["api_name": "/review/list/mine", "bookid": bookID, "count": 50]
                params["synckey"] = cursor
                let page = try await requester(params)
                guard let reviews = page["reviews"] as? [[String: Any]] else { throw DeviceWeReadError.invalidResponse }
                for wrapper in reviews {
                    let row = (wrapper["review"] as? [String: Any]) ?? wrapper
                    let content = Self.stringValue(row["content"]) ?? ""
                    let abstract = Self.stringValue(row["abstract"]) ?? ""
                    let chapterUID = Self.intValue(row["chapterUid"])
                    let chapterIndex = Self.intValue(row["chapterIdx"])
                    let chapterName = Self.stringValue(row["chapterName"]) ?? Self.stringValue(row["chapterTitle"])
                    guard !abstract.isEmpty || Self.stringValue(row["range"]) != nil
                          || chapterUID != nil || chapterIndex != nil || chapterName != nil else { continue }
                    let displayText = abstract.isEmpty ? content : abstract
                    guard !displayText.isEmpty else { continue }
                    let revID = Self.stringValue(row["reviewId"]) ?? ReadingContent.hash([bookID, displayText, content])
                    let chapter = chapterName ?? chapterUID.flatMap { chapterTitles[$0] }
                    let createdAt = Self.intValue(row["createTime"]).map { $0 * 1000 }
                    marks.append(ReaderMark(
                        id: "\(entryID):thought:\(revID)",
                        type: .note,
                        cfiRange: nil,
                        cfiAnchor: nil,
                        text: displayText,
                        note: content.isEmpty ? nil : content,
                        chapter: chapter,
                        style: "highlight",
                        color: "yellow",
                        revisionId: nil,
                        locationAvailable: false,
                        createdAt: createdAt,
                        updatedAt: createdAt,
                        visibility: nil,
                        images: nil,
                        contextText: nil,
                        chapterHref: nil,
                        importChapterIndex: chapterIndex
                    ))
                }
                if Self.intValue(page["hasMore"]) != 1 {
                    cursor = nil
                    break
                }
                guard let next = Self.intValue(page["synckey"]), seenCursors.insert(next).inserted else {
                    throw DeviceWeReadError.invalidResponse
                }
                cursor = next
            }
            guard cursor == nil else { throw DeviceWeReadError.invalidResponse }
        }

        if scope != .notes && identity.channel == .web {
            let seconds = try await fetchWebReadInfo(bookID: bookID, identity: identity)
            if seconds > 0 {
                timeMap[entryID] = DeviceHistoryImport.UndatedTime(seconds: seconds, lastReadAt: item.lastReadAt)
            }
        }

        guard !marks.isEmpty || !timeMap.isEmpty else { return nil }
        return DeviceHistoryImport.Entry(id: entryID, title: item.title, author: item.author, marks: marks, time: timeMap)
    }

    // MARK: - HTTP Helpers

    private typealias Requester = ([String: Any]) async throws -> [String: Any]

    private func currentIdentity(_ channel: WeReadImportChannel) throws -> ImportIdentity {
        switch channel {
        case .skill:
            guard let key = DeviceMetadataCredentials.key(for: .weread), !key.isEmpty else {
                throw DeviceWeReadError.missingKey
            }
            return ImportIdentity(channel: channel, dataset: ReadingContent.hash([key]))
        case .web:
            guard let credential = DeviceWeReadCredentials.load() else {
                throw DeviceWeReadError.authExpired
            }
            return ImportIdentity(channel: channel, dataset: ReadingContent.hash([credential.vid]))
        }
    }

    private func ensureCurrent(_ identity: ImportIdentity) throws {
        try Task.checkCancellation()
        guard try currentIdentity(identity.channel) == identity else { throw DeviceWeReadError.identityChanged }
    }

    private func makeRequester(_ identity: ImportIdentity) throws -> Requester {
        try ensureCurrent(identity)
        return { params in
            try self.ensureCurrent(identity)
            let payload: [String: Any]
            switch identity.channel {
            case .skill:
                guard let key = DeviceMetadataCredentials.key(for: .weread) else { throw DeviceWeReadError.missingKey }
                payload = try await self.callGateway(key: key, params: params)
            case .web:
                payload = try await self.callWebAPI(params: params)
            }
            try self.ensureCurrent(identity)
            return payload
        }
    }

    private func callGateway(key: String, params: [String: Any]) async throws -> [String: Any] {
        var req = URLRequest(url: Self.gatewayEndpoint)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        req.httpBody = try JSONSerialization.data(withJSONObject: params)
        let (data, raw) = try await perform(req)
        guard let http = raw as? HTTPURLResponse else { throw DeviceWeReadError.invalidResponse }
        if http.statusCode == 401 || http.statusCode == 403 { throw DeviceWeReadError.invalidKey }
        guard (200..<300).contains(http.statusCode),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw DeviceWeReadError.invalidResponse
        }
        let code = errCode(in: json)
        if code != 0 { throw DeviceWeReadError.apiError(code) }
        return json
    }

    private func callWebAPI(params: [String: Any]) async throws -> [String: Any] {
        guard var credential = DeviceWeReadCredentials.load() else { throw DeviceWeReadError.authExpired }
        let apiName = params["api_name"] as? String ?? ""
        var components: URLComponents
        var method = "GET"
        var bodyData: Data? = nil

        switch apiName {
        case "/user/notebooks":
            components = URLComponents(string: "https://weread.qq.com/api/user/notebook")!
            components.queryItems = ["count", "lastSort"].compactMap { name in
                (params[name] as? Int).map { URLQueryItem(name: name, value: String($0)) }
            }
        case "/book/bookmarklist":
            components = URLComponents(string: "https://i.weread.qq.com/book/bookmarklist")!
            components.queryItems = [
                URLQueryItem(name: "bookId", value: String(describing: params["bookId"] ?? "")),
                URLQueryItem(name: "type", value: "1"),
            ]
        case "/review/list/mine":
            components = URLComponents(string: "https://weread.qq.com/web/review/list")!
            components.queryItems = [
                URLQueryItem(name: "bookId", value: String(describing: params["bookid"] ?? "")),
                URLQueryItem(name: "listType", value: "11"),
                URLQueryItem(name: "mine", value: "1"),
                URLQueryItem(name: "syncKey", value: String(describing: params["synckey"] ?? 0)),
                URLQueryItem(name: "count", value: String(describing: params["count"] ?? 50)),
            ]
        case "/shelf/sync":
            components = URLComponents(string: "https://i.weread.qq.com/shelf/sync")!
            method = "POST"
            bodyData = try JSONSerialization.data(withJSONObject: ["userVid": credential.vid, "synckey": 0])
        default:
            throw DeviceWeReadError.invalidResponse
        }

        guard let url = components.url else { throw DeviceWeReadError.invalidResponse }
        var req = URLRequest(url: url)
        req.httpMethod = method
        applyWebHeaders(&req, credential: credential)
        if let bodyData {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = bodyData
        }
        let (data, raw) = try await perform(req)
        guard let http = raw as? HTTPURLResponse else { throw DeviceWeReadError.invalidResponse }
        absorbRotation(http, credential: &credential)
        if http.statusCode == 401 { throw DeviceWeReadError.authExpired }
        guard (200..<300).contains(http.statusCode),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw DeviceWeReadError.invalidResponse
        }
        let code = errCode(in: json)
        if code == -2012 || code == -2010 { throw DeviceWeReadError.authExpired }
        if code != 0 { throw DeviceWeReadError.apiError(code) }
        return json
    }

    private func fetchWebReadInfo(bookID: String, identity: ImportIdentity) async throws -> Int {
        try ensureCurrent(identity)
        guard var credential = DeviceWeReadCredentials.load() else { throw DeviceWeReadError.authExpired }
        var components = URLComponents(string: "https://weread.qq.com/web/book/readinfo")!
        components.queryItems = [
            URLQueryItem(name: "bookId", value: bookID),
            URLQueryItem(name: "readingDetail", value: "1"),
            URLQueryItem(name: "readingBookIndex", value: "1"),
        ]
        guard let url = components.url else { throw DeviceWeReadError.invalidResponse }
        var req = URLRequest(url: url)
        applyWebHeaders(&req, credential: credential)
        let (data, raw) = try await perform(req)
        guard let http = raw as? HTTPURLResponse else { throw DeviceWeReadError.invalidResponse }
        absorbRotation(http, credential: &credential)
        try ensureCurrent(identity)
        if http.statusCode == 401 { throw DeviceWeReadError.authExpired }
        guard (200..<300).contains(http.statusCode),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw DeviceWeReadError.invalidResponse
        }
        let code = errCode(in: json)
        if code == -2012 || code == -2010 { throw DeviceWeReadError.authExpired }
        if code != 0 { throw DeviceWeReadError.apiError(code) }

        var totalSeconds = Self.intValue(json["readingTime"]) ?? 0
        if totalSeconds <= 0, let detail = json["readDetail"] as? [String: Any],
           let rawDays = detail["data"] as? [[String: Any]] {
            var sum = 0
            for day in rawDays {
                if let sec = Self.intValue(day["readTime"]), sec > 0, sec <= Self.maxDaySeconds {
                    sum += sec
                }
            }
            totalSeconds = sum
        }
        return max(0, totalSeconds)
    }

    private func loginPost(path: String, body: [String: Any], jar: inout [String: String]) async throws -> [String: Any] {
        guard let url = URL(string: Self.wereadOrigin + path) else { throw DeviceWeReadError.invalidResponse }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json, text/plain, */*", forHTTPHeaderField: "Accept")
        req.setValue("application/json;charset=UTF-8", forHTTPHeaderField: "Content-Type")
        req.setValue(Self.wereadOrigin, forHTTPHeaderField: "Origin")
        req.setValue("\(Self.wereadOrigin)/", forHTTPHeaderField: "Referer")
        req.setValue(Self.webUserAgent, forHTTPHeaderField: "User-Agent")
        if !jar.isEmpty {
            req.setValue(jar.map { "\($0.key)=\($0.value)" }.joined(separator: "; "), forHTTPHeaderField: "Cookie")
        }
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let (data, raw) = try await perform(req)
        guard let http = raw as? HTTPURLResponse else { throw DeviceWeReadError.invalidResponse }
        mergeSetCookies(http, into: &jar)
        guard (200..<300).contains(http.statusCode),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw DeviceWeReadError.loginFailed
        }
        let code = errCode(in: json)
        if code != 0 { throw DeviceWeReadError.apiError(code) }
        return json
    }

    private func perform(_ req: URLRequest) async throws -> (Data, URLResponse) {
        do {
            return try await session.data(for: req)
        } catch let urlError as URLError where urlError.code == .cancelled {
            throw CancellationError()
        } catch let urlError as URLError where urlError.code == .timedOut {
            throw DeviceWeReadError.timeout
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw DeviceWeReadError.network
        }
    }

    private func applyWebHeaders(_ req: inout URLRequest, credential: DeviceWeReadCredential) {
        req.setValue("wr_vid=\(credential.vid); wr_skey=\(credential.skey)", forHTTPHeaderField: "Cookie")
        req.setValue("\(Self.wereadOrigin)/", forHTTPHeaderField: "Referer")
        req.setValue(Self.wereadOrigin, forHTTPHeaderField: "Origin")
        req.setValue(Self.webUserAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("application/json, text/plain, */*", forHTTPHeaderField: "Accept")
    }

    private func absorbRotation(_ response: HTTPURLResponse, credential: inout DeviceWeReadCredential) {
        guard !Task.isCancelled, DeviceWeReadCredentials.load() == credential else { return }
        var jar: [String: String] = [:]
        mergeSetCookies(response, into: &jar)
        guard jar["wr_vid"] == nil || jar["wr_vid"] == credential.vid else { return }
        if let skey = jar["wr_skey"], !skey.isEmpty, skey != credential.skey {
            credential.skey = skey
            credential.updatedAt = Int(Date().timeIntervalSince1970 * 1000)
            try? DeviceWeReadCredentials.save(credential)
        }
    }

    private func mergeSetCookies(_ response: HTTPURLResponse, into jar: inout [String: String]) {
        guard let url = response.url else { return }
        let headers = response.allHeaderFields.reduce(into: [String: String]()) { acc, pair in
            if let k = pair.key as? String, let v = pair.value as? String { acc[k] = v }
        }
        let cookies = HTTPCookie.cookies(withResponseHeaderFields: headers, for: url)
        for cookie in cookies where !cookie.name.isEmpty && !cookie.value.isEmpty {
            jar[cookie.name] = cookie.value
        }
    }

    private func errCode(in json: [String: Any]) -> Int {
        Self.intValue(json["errCode"]) ?? Self.intValue(json["errcode"]) ?? 0
    }

    private static func stringValue(_ value: Any?) -> String? {
        guard let text = value as? String else { return nil }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    private static func intValue(_ value: Any?) -> Int? {
        if let i = value as? Int { return i }
        if let n = value as? NSNumber { return n.intValue }
        if let s = value as? String, let i = Int(s) { return i }
        return nil
    }
}

private final class RedirectBlocker: NSObject, URLSessionTaskDelegate {
    nonisolated func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping @Sendable (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}
