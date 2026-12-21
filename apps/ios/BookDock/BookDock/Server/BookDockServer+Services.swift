import Foundation

extension BookDockServer {
    @MainActor
    func translationPreferences(force: Bool = false) async throws -> InstanceTranslationPreferences {
        try await sessionRead(translationPrefsCache, force: force) {
            try await self.get(["translation", "config"])
        }
    }

    func saveTranslationPreferences(_ preferences: InstanceTranslationPreferences, for account: ServerAccount) async throws -> InstanceTranslationPreferences {
        let payload = try JSONSerialization.jsonObject(with: JSONEncoder().encode(preferences)) as? [String: Any]
        guard let payload else { throw ServerError.invalidResponse }
        let previous = translationPreferenceWrite
        let write = Task {
            _ = await previous?.result
            guard self.account == account else { throw CancellationError() }
            let saved: InstanceTranslationPreferences = try await readingMutation("PUT", ["translation", "config"], payload)
            guard self.account == account else { throw CancellationError() }
            self.translationPrefsCache.store(saved)
            return saved
        }
        translationPreferenceWrite = write
        return try await write.value
    }

    func translate(_ selection: ReaderAnchor, content: ReadingContent, preferences: InstanceTranslationPreferences,
                   account: ServerAccount, destinationID: String?,
                   onUpdate: (InstanceTranslationUpdate) -> Void) async throws -> String {
        struct Event: Decodable { let type: String; let text: String?; let code: String?; let message: String? }
        try Task.checkCancellation()
        guard self.account == account else { throw CancellationError() }
        let text = try ReaderTranslation.text(for: selection)
        var body: [String: Any] = [
            "text": text, "targetLang": preferences.targetLang,
            "channel": ["kind": "ai", "modelId": preferences.channel.modelId.map { $0 as Any } ?? NSNull()]
        ]
        if preferences.channel.modelId != nil {
            guard let destinationID else { throw ReaderServiceError.unavailable }
            body["destinationId"] = destinationID
        }
        var route = "selected-text"
        if case .server = content {
            body["bookId"] = try readingScope(content).book
            route = "translate"
        }
        let request = try readerServiceRequest(["translation", route], body: body)
        guard (request.httpBody?.count ?? 0) <= 64 * 1024 else { throw ReaderServiceError.invalidInput }
        let (bytes, response) = try await session.bytes(for: request)
        if let response = response as? HTTPURLResponse, !(200..<300).contains(response.statusCode) {
            var errorBody = Data()
            for try await byte in bytes {
                guard errorBody.count < 64 * 1024 else { break }
                errorBody.append(byte)
            }
            try check(response, data: errorBody)
        }
        try check(response)
        guard response.mimeType == "application/x-ndjson" else { throw ServerError.invalidResponse }
        let decoder = JSONDecoder()
        var result = ""
        for try await line in bytes.lines {
            try Task.checkCancellation()
            guard self.account == account else { throw CancellationError() }
            if line.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { continue }
            let event = try decoder.decode(Event.self, from: Data(line.utf8))
            switch event.type {
            case "delta":
                guard let text = event.text, result.utf8.count + text.utf8.count <= 1_000_000 else {
                    throw ServerError.invalidResponse
                }
                result += text
                onUpdate(InstanceTranslationUpdate(selection: selection, text: result))
            case "done":
                guard !result.isEmpty else { throw ServerError.invalidResponse }
                return result
            case "error":
                throw ReaderServiceError.instance(code: event.code ?? "AI_PROVIDER_ERROR", message: event.message ?? "")
            default:
                throw ServerError.invalidResponse
            }
        }
        throw ServerError.invalidResponse
    }

    @MainActor
    var cachedSpeechServices: [InstanceSpeechService]? {
        account != nil ? speechServicesCache.value : nil
    }

    @MainActor
    func cachedSpeechVoices(serviceID: String) -> [InstanceSpeechVoice]? {
        account != nil ? speechVoicesCache.cachedValue(for: serviceID) : nil
    }

    @MainActor
    func speechServices(force: Bool = false) async throws -> [InstanceSpeechService] {
        try await sessionRead(speechServicesCache, force: force) {
            try await self.get(["tts", "services"])
        }
    }

    func speechProviders() async throws -> [InstanceReaderServiceProvider] { try await get(["tts", "providers"]) }

    func ttsDeviceCredential(_ serviceID: String) async throws -> InstanceTTSDeviceCredential {
        try await get(["tts", "services", serviceID, "device-credential"])
    }

    @MainActor
    func speechVoices(serviceID: String, force: Bool = false) async throws -> [InstanceSpeechVoice] {
        guard let account else { throw ServerError.status(401) }
        let result = try await speechVoicesCache.read(for: serviceID, force: force) {
            let result: [InstanceSpeechVoice] = try await self.get(["tts", "services", serviceID, "voices"])
            guard self.account == account else { throw CancellationError() }
            return result
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    func speech(text: String, serviceID: String?, voice: String?, rate: Double, for account: ServerAccount) async throws -> InstanceSpeechAudio {
        struct EdgeResponse: Decodable { let audioBase64: String; let boundaries: [InstanceSpeechAudio.Boundary] }
        try Task.checkCancellation()
        guard self.account == account else { throw CancellationError() }
        var body: [String: Any] = ["text": text, "rate": rate]
        body["voice"] = voice
        if let serviceID {
            body["serviceId"] = serviceID
            let (data, response) = try await session.data(for: readerServiceRequest(["tts", "speech"], body: body))
            try check(response, data: data)
            guard self.account == account, !data.isEmpty else { throw ServerError.invalidResponse }
            return InstanceSpeechAudio(data: data, boundaries: [])
        }
        let edge: EdgeResponse = try await readingMutation("POST", ["tts", "edge", "speech"], body)
        guard self.account == account, let data = Data(base64Encoded: edge.audioBase64), !data.isEmpty else {
            throw ServerError.invalidResponse
        }
        return InstanceSpeechAudio(data: data, boundaries: edge.boundaries)
    }

    func aiStatus() async throws -> InstanceAIStatus { try await get(["ai", "status"]) }

    func aiDeviceCredential(_ connectionID: String) async throws -> InstanceAIDeviceCredential {
        try await get(["ai", "connections", connectionID, "device-credential"])
    }

    func updateAIConversationSettings(_ settings: InstanceAIConversationSettings) async throws {
        let body: [String: Any] = [
            "lastUsedConversationSettings": try JSONSerialization.jsonObject(with: JSONEncoder().encode(settings)),
        ]
        let _: InstanceAIConfiguration = try await readingMutation("PATCH", ["ai", "config"], body)
        await MainActor.run {
            aiConfigCache.invalidate(discard: true)
            aiStatusCache.invalidate(discard: true)
        }
    }

    func updateAIAssistantModes(customModes: [InstanceAIMode], defaultMode: InstanceAIMode? = nil, resetDefault: Bool = false) async throws -> [InstanceAIMode] {
        var body: [String: Any] = [
            "modes": customModes.filter { !$0.builtIn }.map { ["id": $0.id, "name": $0.name, "prompt": $0.prompt] },
        ]
        if resetDefault {
            body["defaultAssistantMode"] = NSNull()
        } else if let defaultMode {
            body["defaultAssistantMode"] = ["id": "assistant", "name": defaultMode.name, "prompt": defaultMode.prompt]
        }
        let updated: InstanceAIConfiguration = try await readingMutation("PATCH", ["ai", "config"], body)
        return updated.modes
    }

    @MainActor var cachedAIConfiguration: InstanceAIConfiguration? { account == nil ? nil : aiConfigCache.value }
    @MainActor var cachedAIStatus: InstanceAIStatus? { account == nil ? nil : aiStatusCache.value }
    @MainActor var cachedTranslationPreferences: InstanceTranslationPreferences? { account == nil ? nil : translationPrefsCache.value }
    @MainActor var cachedNotifications: InteractionPage<ReaderNotification>? {
        cachedNotifications(unreadOnly: false)
    }

    @MainActor func cachedNotifications(unreadOnly: Bool) -> InteractionPage<ReaderNotification>? {
        account == nil ? nil : notificationsCache.cachedValue(for: unreadOnly)
    }

    @MainActor func cachedReaderProfileValue(userID: String) -> ReaderProfile? {
        account == nil ? nil : readerProfileCache.cachedValue(for: userID)
    }

    @MainActor func cachedReaderProfile(userID: String, force: Bool = false) async throws -> ReaderProfile {
        try await keyedSessionRead(readerProfileCache, key: userID, force: force) {
            try await self.readerProfile(userID: userID)
        }
    }

    @MainActor func cachedPersonalActivityValue(userID: String, type: PersonalActivityFilter) -> ActivityPage? {
        account == nil ? nil : personalActivityCache.cachedValue(for: "\(userID):\(type.rawValue)")
    }

    @MainActor func cachedPersonalActivity(userID: String, type: PersonalActivityFilter, force: Bool = false) async throws -> ActivityPage {
        try await keyedSessionRead(personalActivityCache, key: "\(userID):\(type.rawValue)", force: force) {
            try await self.personalActivity(userID: userID, type: type)
        }
    }

    @MainActor func invalidateProfileCaches(discard: Bool = false) {
        readerProfileCache.invalidateAll(discard: discard)
        personalActivityCache.invalidateAll(discard: discard)
        libraryActivityCache.invalidateAll(discard: discard)
    }

    @MainActor func cachedLibraryActivityValue(libraryID: String, type: LibraryActivityFilter) -> ActivityPage? {
        account == nil ? nil : libraryActivityCache.cachedValue(for: "\(libraryID):\(type.rawValue)")
    }

    @MainActor func cachedLibraryActivity(libraryID: String, type: LibraryActivityFilter, force: Bool = false) async throws -> ActivityPage {
        try await keyedSessionRead(libraryActivityCache, key: "\(libraryID):\(type.rawValue)", force: force) {
            try await self.libraryActivity(libraryID: libraryID, type: type)
        }
    }

    @MainActor func invalidateLibraryActivityCache(discard: Bool = false) {
        libraryActivityCache.invalidateAll(discard: discard)
    }

    @MainActor func cachedBookDetail(for bookID: String) -> ServerBookDetail? {
        account == nil ? nil : bookDetailCache.cachedValue(for: bookID)
    }

    @MainActor func cachedBookDetail(for bookID: String, force: Bool = false) async throws -> ServerBookDetail {
        try await keyedSessionRead(bookDetailCache, key: bookID, force: force) {
            try await self.bookDetail(for: bookID)
        }
    }

    @MainActor func invalidateBookDetailCache(for bookID: String? = nil, discard: Bool = false) {
        if let bookID {
            bookDetailCache.invalidate(for: bookID, discard: discard)
        } else {
            bookDetailCache.invalidateAll(discard: discard)
        }
    }

    @MainActor func cachedSharedWork(libraryID: String, workID: String) -> CatalogPage.Work? {
        account == nil ? nil : sharedWorkCache.cachedValue(for: "\(libraryID):\(workID)")
    }

    @MainActor func cachedSharedWork(libraryID: String, workID: String, force: Bool = false) async throws -> CatalogPage.Work {
        try await keyedSessionRead(sharedWorkCache, key: "\(libraryID):\(workID)", force: force) {
            try await self.sharedWork(libraryID: libraryID, workID: workID)
        }
    }

    @MainActor func storeSharedWorkCache(_ work: CatalogPage.Work, libraryID: String) {
        guard account != nil else { return }
        sharedWorkCache.store(work, for: "\(libraryID):\(work.id)")
    }

    @MainActor func invalidateSharedWorkCache(libraryID: String, workID: String, discard: Bool = false) {
        sharedWorkCache.invalidate(for: "\(libraryID):\(workID)", discard: discard)
        libraryActivityCache.invalidateAll(discard: discard)
    }

    @MainActor func cachedReviewContext(bookVersionID: String) -> InstanceReviewContext? {
        account == nil ? nil : reviewContextCache.cachedValue(for: "book:\(bookVersionID)")
    }

    @MainActor func cachedReviewContext(libraryID: String, libraryBookID: String) -> InstanceReviewContext? {
        account == nil ? nil : reviewContextCache.cachedValue(for: "work:\(libraryID):\(libraryBookID)")
    }

    @MainActor func cachedReviewContext(bookVersionID: String, force: Bool = false) async throws -> InstanceReviewContext {
        try await keyedSessionRead(reviewContextCache, key: "book:\(bookVersionID)", force: force) {
            try await self.reviewContext(bookVersionID: bookVersionID)
        }
    }

    @MainActor func cachedReviewContext(libraryID: String, libraryBookID: String, force: Bool = false) async throws -> InstanceReviewContext {
        try await keyedSessionRead(reviewContextCache, key: "work:\(libraryID):\(libraryBookID)", force: force) {
            try await self.reviewContext(libraryID: libraryID, libraryBookID: libraryBookID)
        }
    }

    @MainActor func invalidateReviewContextCache(discard: Bool = false) {
        reviewContextCache.invalidateAll(discard: discard)
    }

    @MainActor func recordSharedOpeningGrant(bookID: String, revision: String, ttl: Duration = .seconds(300)) {
        guard account != nil, !revision.isEmpty else { return }
        sharedOpeningGrants[bookID] = (revision, ContinuousClock.now + ttl)
    }

    @MainActor func hasFreshSharedOpeningGrant(bookID: String, revision: String?) -> Bool {
        guard account != nil, let revision, !revision.isEmpty,
              let grant = sharedOpeningGrants[bookID] else { return false }
        if grant.expiresAt <= .now {
            sharedOpeningGrants.removeValue(forKey: bookID)
            return false
        }
        return grant.revision == revision
    }

    @MainActor func clearSharedOpeningGrant(bookID: String) {
        sharedOpeningGrants.removeValue(forKey: bookID)
    }

    @MainActor
    func keyedSessionRead<Key: Hashable, Value>(
        _ cache: KeyedSessionCache<Key, Value>,
        key: Key,
        force: Bool,
        fetch: @escaping @MainActor () async throws -> Value
    ) async throws -> Value {
        guard let account else { throw ServerError.status(401) }
        let result = try await cache.read(for: key, force: force) {
            let result = try await fetch()
            guard self.account == account else { throw CancellationError() }
            return result
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    @MainActor
    func aiConfiguration(force: Bool = false) async throws -> InstanceAIConfiguration {
        try await sessionRead(aiConfigCache, force: force) { try await self.get(["ai", "config"]) }
    }

    @MainActor
    func readerAIStatus(force: Bool = false) async throws -> InstanceAIStatus {
        try await sessionRead(aiStatusCache, force: force) { try await self.aiStatus() }
    }

    @MainActor
    func aiProviders(force: Bool = false) async throws -> [InstanceReaderServiceProvider] {
        try await sessionRead(aiProvidersCache, force: force) { try await self.get(["ai", "providers"]) }
    }

    @MainActor
    func notificationInbox(unreadOnly: Bool = false, force: Bool = false) async throws -> InteractionPage<ReaderNotification> {
        try await keyedSessionRead(notificationsCache, key: unreadOnly, force: force) {
            try await self.notifications(page: 1, unreadOnly: unreadOnly)
        }
    }

    @MainActor
    func sessionRead<Value>(_ cache: SessionReadCache<Value>, force: Bool,
                                    fetch: @escaping @MainActor () async throws -> Value) async throws -> Value {
        guard let account else { throw ServerError.status(401) }
        let result = try await cache.read(force: force) {
            let result = try await fetch()
            guard self.account == account else { throw CancellationError() }
            return result
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    @MainActor
    func clearSessionReads() {
        Task { await requestScheduler.cancelAll() }
        invalidateAIReads(discard: true)
        aiProvidersCache.invalidate(discard: true)
        invalidateSpeechReads(discard: true)
        translationPrefsCache.invalidate(discard: true)
        ideaComposerCache.invalidateAll(discard: true)
        bookOverviewCache.invalidateAll(discard: true)
        invalidateNotificationInbox()
        invalidateProfileCaches(discard: true)
        bookDetailCache.invalidateAll(discard: true)
        sharedWorkCache.invalidateAll(discard: true)
        reviewContextCache.invalidateAll(discard: true)
        invalidateMetadataLookupCaches(discard: true)
        sharedOpeningGrants.removeAll()
        readerEntryProgress?.cache.invalidate(discard: true)
        readerEntryProgress = nil
        warmedReaderOpening?.cache.invalidate(discard: true)
        warmedReaderOpening = nil
    }

    @MainActor
    private func invalidateAIReads(discard: Bool = false) {
        aiConfigCache.invalidate(discard: discard)
        aiStatusCache.invalidate(discard: discard)
        aiThreadsCache.invalidateAll(discard: discard)
        aiThreadDetailCache.invalidateAll(discard: discard)
    }

    @MainActor
    private func invalidateSpeechReads(discard: Bool = false) {
        speechServicesCache.invalidate(discard: discard)
        speechVoicesCache.invalidateAll(discard: discard)
    }

    @MainActor
    func invalidateNotificationInbox() {
        notificationsCache.invalidateAll(discard: true)
    }

    @MainActor
    var cachedMetadataConfigurationValue: MetadataLookupConfiguration? {
        account != nil ? metadataConfigCache.value : nil
    }

    @MainActor
    func cachedMetadataConfiguration(force: Bool = false) async throws -> MetadataLookupConfiguration {
        try await sessionRead(metadataConfigCache, force: force) {
            try await self.metadataConfiguration()
        }
    }

    func readingImportCoverProxy(url rawURL: String) async throws -> Data {
        guard let account else { throw ServerError.status(401) }
        var req = try request(["reading-imports", "cover-proxy"], query: [URLQueryItem(name: "url", value: rawURL)])
        req.cachePolicy = .returnCacheDataElseLoad
        let (data, response) = try await session.data(for: req)
        try check(response, data: data)
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        guard response.mimeType?.hasPrefix("image/") == true else { throw ServerError.invalidResponse }
        return data
    }

    @MainActor
    var cachedMetadataSourcesValue: [PersonalMetadataSource]? {
        account != nil ? personalMetadataSourcesCache.value : nil
    }

    @MainActor
    func cachedMetadataSources(force: Bool = false) async throws -> [PersonalMetadataSource] {
        try await sessionRead(personalMetadataSourcesCache, force: force) {
            try await self.metadataSources()
        }
    }

    @MainActor
    func cachedMetadataSourceIconValue(_ id: String) -> Data? {
        account == nil ? nil : personalMetadataSourceIconsCache.cachedValue(for: id)
    }

    @MainActor
    func cachedMetadataSourceIcon(_ id: String, force: Bool = false) async throws -> Data {
        try await keyedSessionRead(personalMetadataSourceIconsCache, key: id, force: force) {
            try await self.metadataSourceIcon(id)
        }
    }

    @MainActor
    func cachedMetadataSearch(provider: String, query: String, weReadScope: String? = nil) -> [MetadataSearchCandidate]? {
        guard account != nil else { return nil }
        let key = Self.metadataSearchCacheKey(provider: provider, query: query, weReadScope: weReadScope)
        return metadataSearchCache.cachedValue(for: key)
    }

    @MainActor
    func storeMetadataSearch(_ results: [MetadataSearchCandidate], provider: String, query: String, weReadScope: String? = nil) {
        guard account != nil else { return }
        let key = Self.metadataSearchCacheKey(provider: provider, query: query, weReadScope: weReadScope)
        metadataSearchCache.store(results, for: key)
    }

    @MainActor
    func cachedMetadataDetail(provider: String, id: String) -> MetadataSearchCandidate? {
        guard account != nil else { return nil }
        return metadataDetailCache.cachedValue(for: "\(provider):\(id)")
    }

    @MainActor
    func storeMetadataDetail(_ candidate: MetadataSearchCandidate, provider: String, id: String) {
        guard account != nil else { return }
        metadataDetailCache.store(candidate, for: "\(provider):\(id)")
    }

    private nonisolated static func metadataSearchCacheKey(provider: String, query: String, weReadScope: String?) -> String {
        "\(provider)|\(weReadScope ?? "")|\(query.trimmingCharacters(in: .whitespacesAndNewlines))"
    }

    @MainActor
    func invalidateMetadataLookupCaches(discard: Bool = false) {
        metadataConfigCache.invalidate(discard: discard)
        personalMetadataSourcesCache.invalidate(discard: discard)
        personalMetadataSourceIconsCache.invalidateAll(discard: discard)
        metadataSearchCache.invalidateAll(discard: discard)
        metadataDetailCache.invalidateAll(discard: discard)
    }

    func localAITurn(_ body: [String: Any], account: ServerAccount, delta: (String) -> Void) async throws -> String {
        guard self.account == account else { throw CancellationError() }
        var request = try readerServiceRequest(["ai", "local-turn"], body: body)
        request.setValue("text/event-stream", forHTTPHeaderField: "Accept")
        let (bytes, response) = try await session.bytes(for: request)
        defer { bytes.task.cancel() }
        guard self.account == account else { throw CancellationError() }
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            var data = Data()
            for try await byte in bytes {
                if data.count >= 65536 { break }
                data.append(byte)
            }
            guard self.account == account else { throw CancellationError() }
            try check(response, data: data)
        }
        try check(response)
        guard response.mimeType == "text/event-stream" else { throw ReaderServiceError.invalidResponse }
        var event = ""
        for try await line in bytes.lines {
            try Task.checkCancellation()
            guard self.account == account else { throw CancellationError() }
            if line.hasPrefix("event:") { event = String(line.dropFirst(6)).trimmingCharacters(in: .whitespaces) }
            guard line.hasPrefix("data:") else { continue }
            let raw = String(line.dropFirst(5))
            switch event {
            case "delta":
                guard let payload = try JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String: String],
                      let text = payload["text"] else { throw ReaderServiceError.invalidResponse }
                delta(text)
            case "done": return raw
            case "error":
                let payload = try JSONSerialization.jsonObject(with: Data(raw.utf8)) as? [String: Any]
                throw ReaderServiceError.instance(code: payload?["code"] as? String ?? "AI_PROVIDER_ERROR",
                                                  message: payload?["message"] as? String ?? "")
            default: throw ReaderServiceError.invalidResponse
            }
        }
        throw ReaderServiceError.invalidResponse
    }

    func createAIJob(conversation: ReaderAIConversation, pending: ReaderAIPending, content: ReadingContent) async throws -> InstanceAIJob {
        guard let account, case let .instance(boundAccount, modelID, destinationID) = conversation.destination,
              boundAccount == account, conversation.scopeKey == content.readerAIKey else { throw ServerError.status(403) }
        let isBook: Bool
        var body: [String: Any] = ["clientRequestId": pending.id]
        var input: [String: Any] = ["modelId": modelID, "destinationId": destinationID, "prompt": pending.message.content]
        input["context"] = try JSONSerialization.jsonObject(with: JSONEncoder().encode(pending.message.context))
        switch content {
        case .server:
            isBook = true
            input["bookId"] = try readingScope(content).book
            input["threadId"] = conversation.serverThreadID
            input["enabledTools"] = pending.enabledTools
            input["readingScope"] = pending.readingScope
            if let modeID = pending.assistantModeID { input["assistantModeId"] = modeID }
            if let modePrompt = pending.assistantModePrompt { input["assistantModePrompt"] = modePrompt }
            if pending.regenerate == true { input["regenerate"] = true }
            if let editMessageID = pending.editMessageID { input["editMessageId"] = editMessageID }
        case .device:
            isBook = false
            body["scopeKey"] = conversation.scopeKey
            body["threadId"] = conversation.id
            let history = conversation.messages.suffix(12).compactMap { message -> ReaderAIMessage? in
                guard !message.content.isEmpty else { return nil }
                let text = String(decoding: message.content.utf16.prefix(8_000), as: UTF16.self)
                return ReaderAIMessage(role: message.role, content: text, context: message.context)
            }
            input["history"] = try JSONSerialization.jsonObject(with: JSONEncoder().encode(history))
        }
        if let promptID = pending.instancePromptID { input["promptId"] = promptID }
        if case .device = content {
            if let modeID = pending.assistantModeID { input["assistantModeId"] = modeID }
            if let modePrompt = pending.assistantModePrompt { input["assistantModePrompt"] = modePrompt }
        }
        body["kind"] = isBook ? "book" : "local"
        body["request"] = input
        let job: InstanceAIJob = try await readingMutation("POST", ["ai", "jobs"], body)
        guard self.account == account, job.clientRequestId == pending.id,
              job.kind == (isBook ? "book" : "local"),
              job.scopeKey == (isBook ? input["bookId"] as? String : conversation.scopeKey) else {
            throw ServerError.invalidResponse
        }
        return job
    }

    @MainActor
    func cachedAIThreads(content: ReadingContent) -> [InstanceAIThread]? {
        guard account != nil, let bookID = try? readingScope(content).book else { return nil }
        return aiThreadsCache.cachedValue(for: bookID)
    }

    @MainActor
    func cachedAIThread(_ id: String) -> InstanceAIThreadDetail? {
        account == nil ? nil : aiThreadDetailCache.cachedValue(for: id)
    }

    @MainActor
    func invalidateAIThreadCaches(for bookID: String? = nil, threadID: String? = nil, discard: Bool = false) {
        if let bookID { aiThreadsCache.invalidate(for: bookID, discard: discard) }
        else { aiThreadsCache.invalidateAll(discard: discard) }
        if let threadID { aiThreadDetailCache.invalidate(for: threadID, discard: discard) }
    }

    func aiThreads(content: ReadingContent, limit: Int = 50, force: Bool = false) async throws -> [InstanceAIThread] {
        let bookID = try readingScope(content).book
        guard let account else { throw ServerError.status(401) }
        let result = try await aiThreadsCache.read(for: bookID, force: force) {
            let fetched: [InstanceAIThread] = try await self.get(["ai", "threads"], query: [
                URLQueryItem(name: "bookId", value: bookID),
                URLQueryItem(name: "limit", value: String(min(max(limit, 1), 100))),
            ])
            guard self.account == account else { throw CancellationError() }
            return fetched
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    func aiThread(_ id: String, force: Bool = false) async throws -> InstanceAIThreadDetail {
        guard let account else { throw ServerError.status(401) }
        let result = try await aiThreadDetailCache.read(for: id, force: force) {
            let fetched: InstanceAIThreadDetail = try await self.get(["ai", "threads", id])
            guard self.account == account else { throw CancellationError() }
            return fetched
        }
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        return result
    }

    func updateAIThread(_ id: String, settings: InstanceAIConversationSettings, modelID: String? = nil, destinationID: String? = nil) async throws -> InstanceAIThread {
        var settingsPayload: [String: Any] = [
            "readingScope": settings.readingScope,
            "enabledTools": settings.enabledTools,
            "assistantModeId": settings.assistantModeId,
        ]
        if let modelID, !modelID.isEmpty { settingsPayload["modelId"] = modelID }
        if let destinationID, !destinationID.isEmpty { settingsPayload["destinationId"] = destinationID }
        let updated: InstanceAIThread = try await readingMutation("PATCH", ["ai", "threads", id], ["settings": settingsPayload])
        await MainActor.run {
            invalidateAIThreadCaches(threadID: id, discard: true)
        }
        return updated
    }

    func aiMessageRevisions(threadID: String, messageID: String) async throws -> [InstanceAIMessageRevision] {
        try await get(["ai", "threads", threadID, "messages", messageID, "revisions"])
    }

    func selectAIMessageRevision(threadID: String, messageID: String) async throws -> InstanceAIMessageRevision {
        try await readingMutation("POST", ["ai", "threads", threadID, "messages", messageID, "revisions", "select"], [:])
    }

    func aiJob(_ id: String) async throws -> InstanceAIJob { try await get(["ai", "jobs", id]) }

    func aiJobs(content: ReadingContent) async throws -> [InstanceAIJob] {
        let kind: String, scope: String
        switch content {
        case .server:
            kind = "book"
            scope = try readingScope(content).book
        case .device:
            kind = "local"
            scope = content.readerAIKey
        }
        return try await get(["ai", "jobs"], query: [URLQueryItem(name: "kind", value: kind), URLQueryItem(name: "scopeKey", value: scope)])
    }

    func cancelAIJob(_ id: String) async throws -> InstanceAIJob {
        try await readingMutation("POST", ["ai", "jobs", id, "cancel"], [:])
    }

    func acknowledgeAIJob(_ id: String) async throws {
        let _: String? = try await readingMutation("POST", ["ai", "jobs", id, "acknowledge"], [:])
    }

    enum ReaderServiceManagement {
        case aiConnections, aiModels, aiConnectionModels(String), aiPrompts, speechServices

        var route: [String] {
            switch self {
            case .aiConnections: ["ai", "connections"]
            case .aiModels: ["ai", "models"]
            case let .aiConnectionModels(id): ["ai", "connections", id, "models"]
            case .aiPrompts: ["ai", "prompts"]
            case .speechServices: ["tts", "services"]
            }
        }
    }

    func manageReaderService<Value: Decodable>(_ resource: ReaderServiceManagement, method: String,
                                                path: [String] = [], body: [String: Any] = [:]) async throws -> Value {
        guard let account else { throw ServerError.status(401) }
        let value: Value = try await readingMutation(method, resource.route + path, body)
        guard self.account == account else { throw ServerError.status(403) }
        switch resource {
        case .aiConnections, .aiModels, .aiConnectionModels, .aiPrompts:
            if method != "GET" { invalidateAIReads() }
        case .speechServices:
            if method != "GET" { invalidateSpeechReads() }
        }
        return value
    }

    private func readerServiceRequest(_ route: [String], body: [String: Any]) throws -> URLRequest {
        var request = try request(route)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        return request
    }
}

extension BookDockServer {
    enum AIModelKind: String { case chat, embedding }

    func aiThreads(bookID: String) async throws -> [InstanceAIThread] {
        try await interactionRead(["ai", "threads"], query: [URLQueryItem(name: "bookId", value: bookID)])
    }

    func updateAIThread(_ id: String, title: String) async throws -> InstanceAIThread {
        try await readingMutation("PATCH", ["ai", "threads", id], ["title": title])
    }

    func deleteAIThread(_ id: String) async throws {
        try await bookLifecycle("DELETE", ["ai", "threads", id])
        invalidateAIThreadCaches(threadID: id, discard: true)
    }

    func discoverAIConnectionModels(_ id: String, kind: AIModelKind? = nil) async throws -> [InstanceAIModel] {
        var fields: [String: Any] = [:]
        fields["kind"] = kind?.rawValue
        let models: [InstanceAIModel] = try await readingMutation("POST", ["ai", "connections", id, "models", "discover"], fields)
        invalidateAIReads()
        return models
    }

    func testAIModel(_ id: String) async throws -> InstanceAIModelTest {
        try await readingMutation("POST", ["ai", "models", id, "test"], [:])
    }

    func reorderAIPrompts(_ ids: [String]) async throws -> [ReaderAICommand] {
        try await readingMutation("PUT", ["ai", "prompts", "reorder"], ["ids": ids])
    }

    func testSpeechService(_ id: String) async throws -> Bool {
        let result: SpeechTest = try await readingMutation("POST", ["tts", "services", id, "test"], [:])
        return result.ok
    }

    func testSpeechServiceDraft(_ draft: InstanceSpeechServiceDraft) async throws -> Bool {
        let encoded = try JSONEncoder().encode(draft)
        guard let fields = try JSONSerialization.jsonObject(with: encoded) as? [String: Any] else {
            throw ReaderServiceError.invalidInput
        }
        let result: SpeechTest = try await readingMutation("POST", ["tts", "services", "test"], fields)
        return result.ok
    }

    func reorderSpeechServices(_ ids: [String]) async throws -> [InstanceSpeechService] {
        let updated: [InstanceSpeechService] = try await readingMutation("PUT", ["tts", "services", "order"], ["ids": ids])
        await MainActor.run { invalidateSpeechReads() }
        return updated
    }

    private struct SpeechTest: Decodable { let ok: Bool }
}
