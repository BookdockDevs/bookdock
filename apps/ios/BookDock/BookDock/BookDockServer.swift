import AVFoundation
import Foundation
import OSLog


final class BookDockServer {
    struct Account: Codable {
        let id: String
        let username: String?
        let role: String?
        let avatarKey: String?
        let bio: String?
    }

    struct Instance: Codable {
        let uploadMaxBytes: Int?
        let allowUserUpload: Bool?
        let allowUserResourceUpload: Bool?
    }

    struct CatalogHome: Decodable {
        struct Books: Decodable { let data: [ServerBook] }
        let instance: Instance
        let session: Account
        let settings: Preferences
        let libraries: [ServerLibrary]
        let shelves: [ServerShelf]
        let categories: [ServerCategory]
        let tags: [ServerTag]
        let visibleCategories: [ServerCategory]
        let visibleTags: [ServerTag]
        let books: Books
        let recent: [ServerBook]
    }

    func catalogHome(
        showHidden: Bool, sortBy: BookSortField = .lastReadAt, sortOrder: BookSortOrder = .desc,
        settingsRevision: UInt64 = 0
    ) async throws -> CatalogHome {
        guard let account else { throw ServerError.status(401) }
        if let until = catalogHomeUnavailableUntil, until > .now { throw ServerError.status(404) }
        do {
            let home: CatalogHome = try await get(["catalog", "home"], query: [
                URLQueryItem(name: "client", value: "ios"),
                URLQueryItem(name: "showHidden", value: showHidden ? "1" : "0"),
                URLQueryItem(name: "sortBy", value: sortBy.rawValue),
                URLQueryItem(name: "sortOrder", value: sortOrder.rawValue),
                URLQueryItem(name: "pageSize", value: "50"),
                URLQueryItem(name: "expectedUserId", value: account.id),
            ], priority: .foreground, readRevision: settingsRevision)
            guard self.account == account, home.session.id == account.id else { throw CancellationError() }
            catalogHomeUnavailableUntil = nil
            return home
        } catch let error as ServerError where error.httpStatus == 404 && error.code == nil {
            catalogHomeUnavailableUntil = .now.advanced(by: .seconds(60))
            throw error
        }
    }

    struct LibraryPreferences: Codable {
        var normalizeTitle: Bool?
    }

    struct ProfilePreferences: Codable, Equatable {
        var isPublic: Bool?
        var showStats: Bool?
        var showShowcase: Bool?
        var showPublicStats: Bool?
        var showPublicShowcase: Bool?
        var showPublicActivity: Bool?
    }

    struct Preferences: Codable {
        let library: LibraryPreferences?
        let trash: TrashPreferences?
        let profile: ProfilePreferences?
        var readingGoals: ReadingGoalsConfig? = nil
        let uploadMaxBytes: Int?
        var ttsEngine: InstanceSpeechConfiguration.Engine? = nil
        var ttsServiceId: String? = nil
        var ttsVoiceId: String? = nil
        var ttsRate: Double? = nil
        var ttsAutoNext: Bool? = nil
        var ttsFollow: Bool? = nil

        var ttsConfig: InstanceSpeechConfiguration {
            InstanceSpeechConfiguration(engine: ttsEngine ?? .system, serviceID: ttsServiceId,
                                        voiceID: ttsVoiceId, rate: ttsRate ?? 1, autoNext: ttsAutoNext ?? true)
        }
    }

    struct TrashPreferences: Codable {
        let enabled: Bool?
        var autoCleanDays: Int? = nil
        var maxTrashBytes: Int? = nil
    }
    struct Information: Decodable { let version: String }

    struct Envelope<Value: Decodable>: Decodable { let data: Value }
    struct Page: Decodable { let data: [ServerBook]; let total: Int; let pageSize: Int }
    private struct Login: Decodable { let user: Account }
    private struct LoginRequest: Encodable { let username: String; let password: String }
    struct Health: Decodable { let ok: Bool; let readingSyncVersion: Int? }
    struct CatalogPage: Decodable {
        let items: [Work]
        let total: Int
        let pageSize: Int

        struct Work: Decodable {
            let id: String
            let title: String
            let author: String?
            let coverKey: String?
            let defaultVersionLinkId: String?
            let categoryPath: [String]?
            let tags: [String]?
            let pinnedAt: Int?
            let hidden: Bool?
            let effectiveHidden: Bool?
            let hiddenReason: String?
            let versions: [Version]

            var readableVersions: [Version] { versions.filter(\.isSupported) }

            func serverBook(for version: Version, libraryID: String, revisionID: String? = nil) -> ServerBook {
                let effective = version.effective
                return ServerBook(id: version.bookVersionId, title: effective?.title ?? title, format: version.format,
                                  revisionId: revisionID, size: version.size, author: effective?.author ?? author,
                                  coverKey: effective == nil ? coverKey : effective?.coverKey,
                                  coverPaletteKey: effective?.coverPaletteKey, categoryPath: categoryPath, tags: tags,
                                  sharedLibraryId: libraryID, sharedLibraryBookId: id, sharedVersionLinkId: version.id,
                                  collected: version.collected, ownsSource: version.ownsSource,
                                  sharedMetadata: version.metadata, sharedWordCount: version.wordCount,
                                  pinnedAt: pinnedAt, hidden: hidden,
                                  effectiveHidden: effectiveHidden == true || version.status == "unlisted",
                                  authors: effective?.authors)
            }
        }

        struct Version: Decodable, Identifiable {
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
            let name: String?
            let status: String?
            let maintainable: Bool?
            let createdAt: Int?
            let meta: [String: ServiceJSON]?
            let format: String
            let size: Int?
            let collected: Bool?
            let ownsSource: Bool?
            let wordCount: Int?
            let effective: Effective?

            var isSupported: Bool { ["epub", "txt"].contains(format) }

            var metadata: DeviceBookMetadata {
                var metadata = effective?.bookmeta ?? DeviceBookMetadata()
                metadata.authors = effective?.authors
                metadata.description = effective?.description ?? metadata.description
                return metadata
            }
        }
    }

    enum RequestPriority: Int, Sendable {
        case foreground = 0
        case interactive = 1
        case background = 2
    }

    actor RequestScheduler {
        private final class SharedWaiter: @unchecked Sendable {
            private let lock = NSLock()
            private var result: Result<(Data, URLResponse), Error>?
            private var continuation: CheckedContinuation<(Data, URLResponse), Error>?

            func attach(_ continuation: CheckedContinuation<(Data, URLResponse), Error>) {
                lock.lock()
                let result = self.result
                if result == nil { self.continuation = continuation }
                lock.unlock()
                if let result { continuation.resume(with: result) }
            }

            @discardableResult
            func finish(with result: Result<(Data, URLResponse), Error>) -> Bool {
                lock.lock()
                guard self.result == nil else {
                    lock.unlock()
                    return false
                }
                self.result = result
                let continuation = self.continuation
                self.continuation = nil
                lock.unlock()
                continuation?.resume(with: result)
                return true
            }
        }

        private struct SlotWaiter {
            let id: UUID
            var priority: RequestPriority
            let sequence: UInt64
            let continuation: CheckedContinuation<Void, Error>
        }

        private struct InflightRead {
            let id = UUID()
            let task: Task<(Data, URLResponse), Error>
            var waiters: Int
        }

        private struct ReadKey: Hashable {
            let url: URL
            let revision: UInt64
        }

        private let maxConcurrent = 6
        private let maxBackground = 2
        private var sequence: UInt64 = 0
        private var activeTotal = 0
        private var activeForeground = 0
        private var activeBackground = 0
        private var slotQueue: [SlotWaiter] = []
        private var inflightReads: [ReadKey: InflightRead] = [:]

        func cancelAll() {
            let pending = slotQueue
            slotQueue.removeAll()
            for waiter in pending {
                waiter.continuation.resume(throwing: CancellationError())
            }
            let inflight = inflightReads.values
            inflightReads.removeAll()
            for entry in inflight {
                entry.task.cancel()
            }
        }

        func data(
            for request: URLRequest, priority: RequestPriority, using session: URLSession, readRevision: UInt64 = 0
        ) async throws -> (Data, URLResponse) {
            let isGet = (request.httpMethod ?? "GET").uppercased() == "GET"
            let dedupeKey = isGet ? request.url.map { ReadKey(url: $0, revision: readRevision) } : nil
            while true {
                try Task.checkCancellation()
                if let dedupeKey, var existing = inflightReads[dedupeKey] {
                    existing.waiters += 1
                    inflightReads[dedupeKey] = existing
                    return try await awaitShared(dedupeKey: dedupeKey, entryID: existing.id, task: existing.task)
                }
                if canStart(priority: priority) { break }
                try await waitForSlot(priority: priority)
            }

            activeTotal += 1
            if priority == .foreground { activeForeground += 1 }
            if priority == .background { activeBackground += 1 }

            let task = Task<(Data, URLResponse), Error> {
                try await session.data(for: request)
            }
            if let dedupeKey {
                let entry = InflightRead(task: task, waiters: 1)
                let entryID = entry.id
                inflightReads[dedupeKey] = entry
                Task {
                    _ = try? await task.value
                    self.completeTask(dedupeKey: dedupeKey, entryID: entryID, priority: priority)
                }
                return try await awaitShared(dedupeKey: dedupeKey, entryID: entryID, task: task)
            }
            defer {
                completeDirectTask(priority: priority)
            }
            return try await withTaskCancellationHandler {
                try await task.value
            } onCancel: {
                task.cancel()
            }
        }

        private func waitForSlot(priority: RequestPriority) async throws {
            let waiterID = UUID()
            sequence &+= 1
            let seq = sequence
            try await withTaskCancellationHandler {
                try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                    if Task.isCancelled {
                        continuation.resume(throwing: CancellationError())
                        return
                    }
                    slotQueue.append(SlotWaiter(id: waiterID, priority: priority, sequence: seq, continuation: continuation))
                    drain()
                }
            } onCancel: {
                Task { await self.cancelSlotWaiter(id: waiterID) }
            }
        }

        private func cancelSlotWaiter(id: UUID) {
            if let idx = slotQueue.firstIndex(where: { $0.id == id }) {
                let waiter = slotQueue.remove(at: idx)
                waiter.continuation.resume(throwing: CancellationError())
            }
        }

        private func drain() {
            guard !slotQueue.isEmpty else { return }
            slotQueue.sort {
                if $0.priority.rawValue != $1.priority.rawValue {
                    return $0.priority.rawValue < $1.priority.rawValue
                }
                return $0.sequence < $1.sequence
            }
            var index = 0
            while index < slotQueue.count {
                if canStart(priority: slotQueue[index].priority) {
                    let waiter = slotQueue.remove(at: index)
                    waiter.continuation.resume()
                    return
                }
                index += 1
            }
        }

        private func completeTask(dedupeKey: ReadKey, entryID: UUID, priority: RequestPriority) {
            if inflightReads[dedupeKey]?.id == entryID {
                inflightReads[dedupeKey] = nil
            }
            completeDirectTask(priority: priority)
        }

        private func completeDirectTask(priority: RequestPriority) {
            activeTotal -= 1
            if priority == .foreground { activeForeground -= 1 }
            if priority == .background { activeBackground -= 1 }
            drain()
        }

        private func awaitShared(dedupeKey: ReadKey, entryID: UUID, task: Task<(Data, URLResponse), Error>) async throws -> (Data, URLResponse) {
            let waiter = SharedWaiter()
            return try await withTaskCancellationHandler {
                try await withCheckedThrowingContinuation { continuation in
                    waiter.attach(continuation)
                    Task {
                        do {
                            let value = try await task.value
                            waiter.finish(with: .success(value))
                        } catch {
                            waiter.finish(with: .failure(error))
                        }
                    }
                }
            } onCancel: {
                if waiter.finish(with: .failure(CancellationError())) {
                    Task { await self.releaseWaiter(for: dedupeKey, id: entryID) }
                }
            }
        }

        private func releaseWaiter(for dedupeKey: ReadKey, id: UUID) {
            guard var entry = inflightReads[dedupeKey], entry.id == id else { return }
            entry.waiters -= 1
            if entry.waiters <= 0 {
                inflightReads[dedupeKey] = nil
                entry.task.cancel()
            } else {
                inflightReads[dedupeKey] = entry
            }
        }

        private func canStart(priority: RequestPriority) -> Bool {
            if activeTotal >= maxConcurrent { return false }
            if priority == .background {
                if activeForeground > 0 || slotQueue.contains(where: { $0.priority == .foreground }) { return false }
                if activeBackground >= maxBackground { return false }
            }
            return true
        }
    }

    let baseURL: URL
    let requestScheduler = RequestScheduler()
    private(set) var accountID: String?
    private(set) var accountInfo: Account?
    var translationPreferenceWrite: Task<InstanceTranslationPreferences, Error>?
    var fontPreferenceWrite: Task<Void, Error>?
    let session: URLSession
    private let redirectGuard: RedirectGuard
    let cookies: HTTPCookieStorage?
    private var persistedToken: String?
    private var persistedTokenExpires: Date?
    let aiConfigCache = SessionReadCache<InstanceAIConfiguration>(maxAge: .seconds(60))
    let aiStatusCache = SessionReadCache<InstanceAIStatus>(maxAge: .seconds(30))
    let aiThreadsCache = KeyedSessionCache<String, [InstanceAIThread]>(maxAge: .seconds(30), limit: 32)
    let aiThreadDetailCache = KeyedSessionCache<String, InstanceAIThreadDetail>(maxAge: .seconds(30), limit: 32)
    let aiProvidersCache = SessionReadCache<[InstanceReaderServiceProvider]>(maxAge: .seconds(300))
    let speechServicesCache = SessionReadCache<[InstanceSpeechService]>(maxAge: .seconds(120))
    let speechVoicesCache = KeyedSessionCache<String, [InstanceSpeechVoice]>(maxAge: .seconds(300), limit: 16)
    let translationPrefsCache = SessionReadCache<InstanceTranslationPreferences>(maxAge: .seconds(120))
    let ideaComposerCache = KeyedSessionCache<String, IdeaComposer>(maxAge: .seconds(120), limit: 16)
    let bookOverviewCache = KeyedSessionCache<String, ReadingBookOverview>(maxAge: .seconds(60), limit: 16)
    var bookOverviewTimezone = TimeZone.current
    let notificationsCache = KeyedSessionCache<Bool, InteractionPage<ReaderNotification>>(maxAge: .seconds(30), limit: 2)
    let readerProfileCache = KeyedSessionCache<String, ReaderProfile>(maxAge: .seconds(60), limit: 16)
    let personalActivityCache = KeyedSessionCache<String, ActivityPage>(maxAge: .seconds(45), limit: 16)
    let libraryActivityCache = KeyedSessionCache<String, ActivityPage>(maxAge: .seconds(45), limit: 24)
    let bookDetailCache = KeyedSessionCache<String, ServerBookDetail>(maxAge: .seconds(60), limit: 32)
    let sharedWorkCache = KeyedSessionCache<String, CatalogPage.Work>(maxAge: .seconds(30), limit: 32)
    let reviewContextCache = KeyedSessionCache<String, InstanceReviewContext>(maxAge: .seconds(60), limit: 32)
    let metadataConfigCache = SessionReadCache<MetadataLookupConfiguration>(maxAge: .seconds(60))
    let personalMetadataSourcesCache = SessionReadCache<[PersonalMetadataSource]>(maxAge: .seconds(30))
    let personalMetadataSourceIconsCache = KeyedSessionCache<String, Data>(maxAge: .seconds(300), limit: 32)
    let metadataSearchCache = KeyedSessionCache<String, [MetadataSearchCandidate]>(maxAge: .seconds(180), limit: 24)
    let metadataDetailCache = KeyedSessionCache<String, MetadataSearchCandidate>(maxAge: .seconds(300), limit: 32)
    var sharedOpeningGrants: [String: (revision: String, expiresAt: ContinuousClock.Instant)] = [:]
    var readerEntryProgress: (key: String, cache: SessionReadCache<ReaderProgress?>)?
    var warmedReaderOpening: (book: String, revision: String?, cache: SessionReadCache<ReaderOpening?>)?
    var readerOpeningUnavailableUntil: ContinuousClock.Instant?
    var catalogHomeUnavailableUntil: ContinuousClock.Instant?
    let publicationEntries: NSCache<NSString, CachedPublicationEntry> = {
        let cache = NSCache<NSString, CachedPublicationEntry>()
        cache.totalCostLimit = 32 * 1024 * 1024
        cache.countLimit = 256
        return cache
    }()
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
        persistedTokenExpires = saved.expires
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
        if ifActive, cookie.value == persistedToken, cookie.expiresDate == persistedTokenExpires { return }
        let previous = try ServerSession.load()
        if ifActive, previous?.account != account || previous?.token != persistedToken { return }
        let saved = ServerSession(account: account, token: cookie.value, expires: cookie.expiresDate)
        if previous?.account != account || previous?.token != saved.token || previous?.expires != saved.expires {
            try saved.save()
        }
        persistedToken = saved.token
        persistedTokenExpires = saved.expires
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
        publicationEntries.removeAllObjects()
        discardRuleCatalogs()
        accountID = nil
        accountInfo = nil
        clearSessionReads()
        defer { session.invalidateAndCancel() }
        var request = try request(["auth", "logout"])
        request.httpMethod = "POST"
        let (_, response) = try await session.data(for: request)
        try check(response)
    }

    func currentAccount() async throws -> Account {
        let me: Account = try await get(["auth", "me"])
        try acceptAccount(me)
        return me
    }

    func acceptAccount(_ result: Account) throws {
        guard result.id == accountID else { throw ServerError.status(403) }
        accountInfo = result
    }

    func changePassword(old: String, new: String) async throws {
        guard let account else { throw ServerError.status(401) }
        let token = persistedToken
        let _: ServiceJSON = try await interactionWrite("POST", ["auth", "password"], ["oldPassword": old, "newPassword": new])
        publicationEntries.removeAllObjects()
        discardRuleCatalogs()
        accountID = nil
        accountInfo = nil
        clearSessionReads()
        session.invalidateAndCancel()
        if let saved = try ServerSession.load(), saved.account == account, saved.token == token {
            try ServerSession.clear()
        }
    }

    func instanceInfo() async throws -> Instance { try await get(["auth", "instance"]) }
    func versionInfo() async throws -> Information { try await get(["system", "info"]) }
    func preferences(settingsRevision: UInt64 = 0) async throws -> Preferences {
        try await get(["settings"], readRevision: settingsRevision)
    }

    func saveSpeechPreferences(_ config: InstanceSpeechConfiguration, follow: Bool) async throws -> Preferences {
        try await readingMutation("PUT", ["settings"], [
            "ttsEngine": config.engine.rawValue, "ttsServiceId": config.serviceID as Any? ?? NSNull(),
            "ttsVoiceId": config.voiceID ?? "", "ttsRate": config.rate, "ttsAutoNext": config.autoNext, "ttsFollow": follow
        ])
    }

    func setNormalizeTitle(_ enabled: Bool) async throws -> Preferences {
        try await readingMutation("PUT", ["settings"], ["library": ["normalizeTitle": enabled]])
    }

    func setTrashAutoCleanDays(_ days: Int) async throws -> Preferences {
        try await readingMutation("PUT", ["settings"], ["trash": ["autoCleanDays": days]])
    }

    static func readingGoalsPayload(_ goals: ReadingGoalsConfig) -> [String: Any] {
        [
            "dailyMinutes": goals.dailyMinutes as Any? ?? NSNull(),
            "weeklyMinutes": goals.weeklyMinutes as Any? ?? NSNull(),
            "yearlyBooks": goals.yearlyBooks as Any? ?? NSNull(),
        ]
    }

    func updateReadingGoals(_ goals: ReadingGoalsConfig) async throws -> Preferences {
        try await readingMutation("PUT", ["settings"], ["readingGoals": Self.readingGoalsPayload(goals)])
    }

    func updateProfilePreferences(
        isPublic: Bool? = nil,
        showPublicStats: Bool? = nil,
        showPublicShowcase: Bool? = nil,
        showPublicActivity: Bool? = nil
    ) async throws -> Preferences {
        var patch: [String: Any] = [:]
        if let isPublic { patch["isPublic"] = isPublic }
        if let showPublicStats { patch["showPublicStats"] = showPublicStats }
        if let showPublicShowcase { patch["showPublicShowcase"] = showPublicShowcase }
        if let showPublicActivity { patch["showPublicActivity"] = showPublicActivity }
        guard !patch.isEmpty else { throw ReaderServiceError.invalidInput }
        let result: Preferences = try await readingMutation("PUT", ["settings"], ["profile": patch])
        await MainActor.run { self.invalidateProfileCaches() }
        return result
    }

    func readingSummary(today: String, from: String? = nil, to: String? = nil, showHidden: Bool = false) async throws -> ReadingSummary {
        var query = [URLQueryItem(name: "today", value: today), URLQueryItem(name: "timezone", value: TimeZone.current.identifier)]
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        if showHidden { query.append(URLQueryItem(name: "showHidden", value: "1")) }
        return try await get(["reading-records", "summary"], query: query)
    }

    func readingDaily(from: String? = nil, to: String? = nil, includeMetrics: Bool = false, showHidden: Bool = false) async throws -> [ReadingDailyItem] {
        var query: [URLQueryItem] = []
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        if includeMetrics {
            query.append(URLQueryItem(name: "includeMetrics", value: "1"))
            query.append(URLQueryItem(name: "timezone", value: TimeZone.current.identifier))
        }
        if showHidden { query.append(URLQueryItem(name: "showHidden", value: "1")) }
        return try await get(["reading-records", "daily"], query: query)
    }

    func readingHourly(from: String? = nil, to: String? = nil, timezone: String = TimeZone.current.identifier, showHidden: Bool = false) async throws -> [ReadingHourlyItem] {
        var query = [URLQueryItem(name: "timezone", value: timezone)]
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        if showHidden { query.append(URLQueryItem(name: "showHidden", value: "1")) }
        return try await get(["reading-records", "hourly"], query: query)
    }

    func readingByBook(from: String? = nil, to: String? = nil, showHidden: Bool = false) async throws -> [ReadingBookStatItem] {
        var query = [URLQueryItem(name: "includeMetrics", value: "1")]
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        if showHidden { query.append(URLQueryItem(name: "showHidden", value: "1")) }
        return try await get(["reading-records", "by-book"], query: query)
    }

    func readingByCategory(from: String? = nil, to: String? = nil, showHidden: Bool = false) async throws -> [ReadingCategoryStatItem] {
        var query: [URLQueryItem] = []
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        if showHidden { query.append(URLQueryItem(name: "showHidden", value: "1")) }
        return try await get(["reading-records", "by-category"], query: query)
    }

    func readingByTag(from: String? = nil, to: String? = nil, showHidden: Bool = false) async throws -> [ReadingTagStatItem] {
        var query: [URLQueryItem] = []
        if let from { query.append(URLQueryItem(name: "from", value: from)) }
        if let to { query.append(URLQueryItem(name: "to", value: to)) }
        if showHidden { query.append(URLQueryItem(name: "showHidden", value: "1")) }
        return try await get(["reading-records", "by-tag"], query: query)
    }

    @MainActor
    func cachedReadingBookOverview(bookID: String) -> ReadingBookOverview? {
        guard account != nil, bookOverviewTimezone == .current else { return nil }
        return bookOverviewCache.cachedValue(for: bookID)
    }

    @MainActor
    func invalidateReadingBookOverview(for content: ReadingContent) {
        guard let scope = try? readingScope(content) else { return }
        bookOverviewCache.invalidate(for: scope.book, discard: true)
    }

    @MainActor
    func readingBookOverview(bookID: String, limit: Int = 50, scope: ArchiveDateScope = .init(), force: Bool = false) async throws -> ReadingBookOverview {
        let route = ["reading-records", "book", bookID, "overview"]
        let query = scope.queryItems + [URLQueryItem(name: "limit", value: String(limit))]
        guard limit == 50, !scope.isBounded, scope.timezone == .current else {
            return try await get(route, query: query)
        }
        if bookOverviewTimezone != scope.timezone {
            bookOverviewCache.invalidateAll(discard: true)
            bookOverviewTimezone = scope.timezone
        }
        return try await keyedSessionRead(bookOverviewCache, key: bookID, force: force) {
            try await self.get(route, query: query)
        }
    }

    func readingCompletionLedger(for content: ReadingContent) async throws -> ReadingBookOverview.Ledger {
        let scope = try readingScope(content)
        let overview = try await readingBookOverview(bookID: scope.book, limit: 1)
        _ = try readingScope(content)
        return overview.ledger
    }


    func readingScope(_ content: ReadingContent) throws -> (book: String, revision: String) {
        guard case let .server(instance, user, book, revision) = content, instance == baseURL, user == accountID else {
            throw ServerError.status(403)
        }
        return (book, revision)
    }

    func readingMutation<Value: Decodable>(_ method: String, _ route: [String], _ body: [String: Any], query: [URLQueryItem] = []) async throws -> Value {
        var request = try request(route, query: query)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        return try await decode(Envelope<Value>.self, request).data
    }

    func pagination(_ page: Int) -> [URLQueryItem] {
        [URLQueryItem(name: "page", value: String(page)), URLQueryItem(name: "pageSize", value: "50")]
    }

    func request(_ route: [String], query: [URLQueryItem] = []) throws -> URLRequest {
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

    func get<Value: Decodable>(
        _ route: [String], query: [URLQueryItem] = [], priority: RequestPriority = .interactive,
        readRevision: UInt64 = 0
    ) async throws -> Value {
        try await decode(Envelope<Value>.self, request(route, query: query), priority: priority, readRevision: readRevision).data
    }

    func decode<Value: Decodable>(
        _ type: Value.Type, _ request: URLRequest, priority: RequestPriority = .interactive, readRevision: UInt64 = 0
    ) async throws -> Value {
        let (data, response) = try await requestScheduler.data(for: request, priority: priority, using: session, readRevision: readRevision)
        try check(response, data: data)
        return try JSONDecoder().decode(type, from: data)
    }

    func check(_ response: URLResponse, data: Data? = nil) throws {
        guard let response = response as? HTTPURLResponse else { throw ServerError.invalidResponse }
        guard (200..<300).contains(response.statusCode) else {
            struct Failure: Decodable {
                struct Payload: Decodable { let code: String; let message: String }
                let error: Payload
            }
            if let data, let failure = try? JSONDecoder().decode(Failure.self, from: data) {
                var detailsData: Data?
                if let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let errObj = root["error"] as? [String: Any],
                   let detailsObj = errObj["details"],
                   JSONSerialization.isValidJSONObject(detailsObj),
                   let raw = try? JSONSerialization.data(withJSONObject: detailsObj) {
                    detailsData = raw
                }
                throw ServerError.api(response.statusCode, code: failure.error.code, message: failure.error.message, details: detailsData)
            }
            throw ServerError.status(response.statusCode)
        }
        try? saveSession(ifActive: true)
    }

    static func isTransportFailure(_ error: Error) -> Bool {
        guard let error = error as? URLError else { return false }
        return [.notConnectedToInternet, .networkConnectionLost, .cannotConnectToHost,
                .cannotFindHost, .dnsLookupFailed, .timedOut, .internationalRoamingOff,
                .dataNotAllowed, .cannotLoadFromNetwork, .secureConnectionFailed,
                .serverCertificateHasBadDate, .serverCertificateUntrusted,
                .serverCertificateHasUnknownRoot, .serverCertificateNotYetValid,
                .clientCertificateRejected, .clientCertificateRequired].contains(error.code)
    }

    static func isCancellation(_ error: Error) -> Bool {
        if error is CancellationError { return true }
        if let urlError = error as? URLError, urlError.code == .cancelled { return true }
        let nsError = error as NSError
        return nsError.domain == NSURLErrorDomain && nsError.code == NSURLErrorCancelled
    }

    static func userFacingMessage(for error: Error) -> String {
        if isTransportFailure(error) {
            return bookDockText("网络连接异常，请检查网络或服务器设置后重试。")
        }
        if error is DecodingError {
            BookDockLog.network.error("Unable to decode the server response")
            #if DEBUG
            return "\(bookDockText("数据格式不匹配，无法读取响应。")) (\(error))"
            #else
            return bookDockText("数据格式不匹配，无法读取响应。")
            #endif
        }
        return error.localizedDescription
    }

    private final class RedirectGuard: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }
}

enum ServerError: LocalizedError {
    case address, invalidResponse, syncUnsupported, themePublicationUnsupported, status(Int)
    case api(Int, code: String, message: String, details: Data? = nil)

    var httpStatus: Int? {
        switch self {
        case .status(let status), .api(let status, _, _, _): return status
        default: return nil
        }
    }

    var code: String? {
        if case .api(_, let code, _, _) = self { return code }
        return nil
    }

    var deniesAccess: Bool { httpStatus == 401 || httpStatus == 403 }

    var detailsData: Data? {
        if case .api(_, _, _, let details) = self { return details }
        return nil
    }

    func decodeDetails<T: Decodable>(_ type: T.Type) -> T? {
        guard let detailsData else { return nil }
        return try? JSONDecoder().decode(type, from: detailsData)
    }

    var errorDescription: String? {
        switch self {
        case .address: return bookDockText("请输入有效的 HTTP 或 HTTPS 实例地址。")
        case .invalidResponse: return bookDockText("实例返回的数据不符合 BookDock 契约。")
        case .syncUnsupported: return bookDockText("此实例尚不支持安全的离线回传。待同步记录已保留。")
        case .themePublicationUnsupported: return bookDockText("请升级服务器后再发布主题。")
        case .status(let status): return bookDockText("服务器请求失败（HTTP \(status)）。")
        case .api(_, let code, let message, _):
            let key: String? = try? NativeDomain.shared.call("getErrorKeyByCode", [code])
            guard let key else { return message }
            let localized = bookDockText(String.LocalizationValue(key))
            return localized == key ? message : localized
        }
    }
}


extension KeyedDecodingContainer {
    func decodeRoundedInt(forKey key: Key) throws -> Int {
        if let value = try? decode(Int.self, forKey: key) {
            return value
        }
        let value = try decode(Double.self, forKey: key)
        guard let rounded = Int(exactly: value.rounded()) else {
            throw DecodingError.dataCorruptedError(forKey: key, in: self, debugDescription: "Number exceeds the integer range.")
        }
        return rounded
    }

    func decodeRoundedIntIfPresent(forKey key: Key) throws -> Int? {
        guard contains(key) else { return nil }
        if try decodeNil(forKey: key) { return nil }
        return try decodeRoundedInt(forKey: key)
    }
}
