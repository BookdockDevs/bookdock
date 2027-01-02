import AVFoundation
import Foundation

extension BookDockServer {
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
        let (data, response) = try await requestScheduler.data(for: request, priority: .foreground, using: session)
        try Task.checkCancellation()
        do {
            try check(response, data: data)
        } catch let error as ServerError where (error.httpStatus == 404 && error.code == nil)
            || (error.httpStatus == 415 && error.code == "READER_ENTRY_UNSUPPORTED") {
            return try await downloadPublication(for: book, content: content)
        }
        let manifest = try JSONDecoder().decode(Envelope<ServerPublicationManifest.Metadata>.self, from: data).data
        guard manifest.bookId == scope.book, manifest.revisionId == scope.revision else { throw PublicationError.revision }
        if manifest.formatVersion != 1 {
            return try await downloadPublication(for: book, content: content)
        }
        return ReadingPublication(title: book.title, author: book.displayAuthor, content: content, readStatus: book.readStatus, format: book.format, coverKey: book.coverKey,
                                  manifest: ServerPublicationManifest(data: data, entries: manifest.entries, size: manifest.size),
                                  ideaLibraryID: book.ideaLibraryID, ideaListingID: book.ideaListingID)
    }

    func cachedPublicationManifest(_ record: ReaderContentCache.Record, content: ReadingContent) -> ServerPublicationManifest? {
        let metadata = record.manifestMetadata
        guard let scope = try? readingScope(content),
              metadata.bookId == scope.book, metadata.revisionId == scope.revision, metadata.formatVersion == 1 else { return nil }
        return ServerPublicationManifest(data: record.manifest, entries: metadata.entries, size: metadata.size)
    }

    struct ReaderOpening: Sendable {
        let book: ServerBook
        let progress: ReaderProgress?
        let replacements: [ReaderReplacementRule]?
        let manifest: ServerPublicationManifest?
        let firstEntry: (path: String, data: Data)?
        let useFile: Bool
    }

    func prefetchReaderOpening(for book: ServerBook, cachedRevision: String?) async {
        let warmed = SessionReadCache<ReaderOpening?>(maxAge: .seconds(45))
        warmedReaderOpening?.cache.invalidate(discard: true)
        warmedReaderOpening = (book.id, cachedRevision, warmed)
        do {
            if let opening = try await sessionRead(warmed, force: false, fetch: {
                try await self.fetchReaderOpening(book.id, cachedRevision: cachedRevision, metadataOnly: false, priority: .background)
            }) {
                if let rev = opening.book.revisionId {
                    recordSharedOpeningGrant(bookID: opening.book.id, revision: rev)
                }
            } else {
                await prefetchReaderProgress(for: book)
            }
        } catch {}
    }

    func readerOpening(_ bookID: String, cachedRevision: String? = nil, metadataOnly: Bool = false) async throws -> ReaderOpening? {
        if !metadataOnly, let warmed = warmedReaderOpening, warmed.book == bookID, warmed.revision == cachedRevision {
            warmedReaderOpening = nil
            return try await sessionRead(warmed.cache, force: false) {
                try await self.fetchReaderOpening(bookID, cachedRevision: cachedRevision, metadataOnly: false, priority: .foreground)
            }
        }
        return try await fetchReaderOpening(bookID, cachedRevision: cachedRevision, metadataOnly: metadataOnly, priority: .foreground)
    }

    private func fetchReaderOpening(_ bookID: String, cachedRevision: String?, metadataOnly: Bool, priority: RequestPriority = .foreground) async throws -> ReaderOpening? {
        guard let account else { throw ServerError.status(401) }
        if let until = readerOpeningUnavailableUntil, until > .now { return nil }
        struct Payload: Decodable {
            struct Publication: Decodable {
                let mode: String
                let manifest: ServerPublicationManifest.Metadata?
            }
            let book: ServerBook
            let progress: ReaderProgress?
            let replacements: [ReaderReplacementRule]?
            let publication: Publication
        }
        let query = [
            URLQueryItem(name: "expectedUserId", value: account.id),
            cachedRevision.map { URLQueryItem(name: "cachedRevisionId", value: $0) },
            metadataOnly ? URLQueryItem(name: "metadataOnly", value: "1") : nil,
        ].compactMap { $0 }
        let (data, response) = try await requestScheduler.data(for: request(["books", bookID, "reader", "open"], query: query), priority: priority, using: session)
        try Task.checkCancellation()
        guard self.account == account else { throw CancellationError() }
        do {
            try check(response, data: data)
        } catch let error as ServerError where error.httpStatus == 404 && error.code == nil {
            readerOpeningUnavailableUntil = .now.advanced(by: .seconds(60))
            return nil
        }
        readerOpeningUnavailableUntil = nil
        let payload = try JSONDecoder().decode(Envelope<Payload>.self, from: data).data
        guard payload.book.id == bookID else { throw PublicationError.revision }
        let publication = payload.publication
        var manifest: ServerPublicationManifest?
        var firstEntry: (path: String, data: Data)?
        var useFile = publication.mode == "file"
        switch publication.mode {
        case "manifest":
            guard let metadata = publication.manifest, metadata.bookId == bookID,
                  metadata.revisionId == payload.book.revisionId else { throw PublicationError.revision }
            if metadata.formatVersion != 1 {
                useFile = true
                break
            }
            guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let body = root["data"] as? [String: Any],
                  let delivery = body["publication"] as? [String: Any],
                  let contents = delivery["manifest"] else { throw ServerError.invalidResponse }
            let manifestData = try JSONSerialization.data(withJSONObject: ["data": contents])
            manifest = ServerPublicationManifest(data: manifestData, entries: metadata.entries, size: metadata.size)
            if let initial = delivery["initialEntry"] as? [String: Any], let path = initial["path"] as? String,
               let markup = initial["data"], metadata.entries.contains(where: { $0.path == path }) {
                firstEntry = (path, try JSONSerialization.data(withJSONObject: ["data": markup]))
            }
        case "cached":
            guard cachedRevision != nil, cachedRevision == payload.book.revisionId else { throw PublicationError.revision }
        case "metadata":
            guard metadataOnly else { throw ServerError.invalidResponse }
        case "file": break
        default: throw ServerError.invalidResponse
        }
        return ReaderOpening(book: payload.book, progress: payload.progress, replacements: payload.replacements,
                             manifest: manifest, firstEntry: firstEntry, useFile: useFile)
    }

    func seedPublicationEntry(_ entry: (path: String, data: Data), content: ReadingContent) {
        let key = "\(content.positionKey):\(entry.path)" as NSString
        publicationEntries.setObject(CachedPublicationEntry(data: entry.data, mime: "application/json"), forKey: key,
                                     cost: entry.data.count)
    }

    func discardPublicationEntries() {
        publicationEntries.removeAllObjects()
    }

    func publicationRange(content: ReadingContent, offset: Int, length: Int, size: Int) async throws -> Data {
        let scope = try readingScope(content)
        var request = try request(["books", scope.book, "file"], query: [
            URLQueryItem(name: "reader", value: "1"), URLQueryItem(name: "revisionId", value: scope.revision)
        ])
        let end = offset + length - 1
        request.setValue("bytes=\(offset)-\(end)", forHTTPHeaderField: "Range")
        let (bytes, response) = try await session.bytes(for: request)
        defer { bytes.task.cancel() }
        try check(response)
        if (response as? HTTPURLResponse)?.statusCode == 200 { throw ServerError.status(501) }
        guard let http = response as? HTTPURLResponse, http.statusCode == 206,
              http.value(forHTTPHeaderField: "Content-Range") == "bytes \(offset)-\(end)/\(size)" else {
            throw ServerError.invalidResponse
        }
        var data = Data()
        data.reserveCapacity(length)
        for try await byte in bytes {
            guard data.count < length else { throw ServerError.invalidResponse }
            data.append(byte)
        }
        try Task.checkCancellation()
        _ = try readingScope(content)
        guard data.count == length else { throw ServerError.invalidResponse }
        return data
    }

    func searchPublication(content: ReadingContent, parameters: [String: Any],
                           receive: (String) async throws -> Void) async throws -> Bool {
        let scope = try readingScope(content)
        var parameters = parameters
        parameters["revisionId"] = scope.revision
        var request = try request(["books", scope.book, "reader", "search"])
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: parameters)
        let (bytes, response) = try await session.bytes(for: request)
        defer { bytes.task.cancel() }
        if let http = response as? HTTPURLResponse, http.statusCode == 404,
           http.mimeType != "application/json" { return false }
        try check(response)
        for try await line in bytes.lines {
            try Task.checkCancellation()
            let event = try JSONDecoder().decode(PublicationSearchEvent.self, from: Data(line.utf8))
            guard event.revisionId == scope.revision else { throw PublicationError.revision }
            try await receive(line)
            if event.type == "terminal" { break }
        }
        _ = try readingScope(content)
        return true
    }

    private struct PublicationSearchEvent: Decodable {
        let type: String
        let revisionId: String
    }

    struct PublicationReplacementCountResult: Sendable {
        let counts: [String: Int]
        let complete: Bool
    }

    private struct PublicationReplacementCountEvent: Decodable {
        let type: String
        let revisionId: String
        let status: String?
        let counts: [String: Int]?
    }

    /// Streams per-rule replacement match counts from the server.
    /// Returns `nil` only when the endpoint is absent (older server), signaling local fallback.
    func countReplacementMatches(
        content: ReadingContent,
        rules: [[String: Any]]
    ) async throws -> PublicationReplacementCountResult? {
        let scope = try readingScope(content)
        let parameters: [String: Any] = [
            "revisionId": scope.revision,
            "rules": rules,
        ]
        var request = try request(["books", scope.book, "reader", "replacement-counts"])
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: parameters)
        let (bytes, response) = try await session.bytes(for: request)
        defer { bytes.task.cancel() }
        if let http = response as? HTTPURLResponse, http.statusCode == 404,
           http.mimeType != "application/json" { return nil }
        try check(response)
        var result: PublicationReplacementCountResult?
        for try await line in bytes.lines {
            try Task.checkCancellation()
            guard !line.isEmpty else { continue }
            let event = try JSONDecoder().decode(PublicationReplacementCountEvent.self, from: Data(line.utf8))
            guard event.revisionId == scope.revision else { throw PublicationError.revision }
            if event.type == "progress" { continue }
            guard event.type == "terminal", result == nil else { throw ServerError.invalidResponse }
            if event.status == "canceled" { throw CancellationError() }
            let complete = event.status == "complete"
            result = PublicationReplacementCountResult(counts: complete ? (event.counts ?? [:]) : [:], complete: complete)
            break
        }
        _ = try readingScope(content)
        guard let result else { throw ServerError.invalidResponse }
        return result
    }

    final class CachedPublicationEntry {
        let data: Data
        let mime: String

        init(data: Data, mime: String) {
            self.data = data
            self.mime = mime
        }
    }

    func publicationPlayerItem(_ entry: ServerPublicationManifest.Entry, content: ReadingContent) throws -> AVPlayerItem {
        try publicationPlayerItem(path: entry.path, content: content, mimeType: entry.mediaType)
    }

    func publicationPlayerItem(path: String, content: ReadingContent, mimeType: String? = nil) throws -> AVPlayerItem {
        let scope = try readingScope(content)
        let normalized = path.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard !normalized.isEmpty else { throw ServerError.address }
        let request = try request(["books", scope.book, "reader", "media"], query: [
            URLQueryItem(name: "revisionId", value: scope.revision),
            URLQueryItem(name: "path", value: normalized)
        ])
        guard let url = request.url else { throw ServerError.address }
        let sessionCookies = cookies?.cookies(for: url)?.filter { $0.name == "bd_token" } ?? []
        var options: [String: Any] = [AVURLAssetHTTPCookiesKey: sessionCookies]
        if let mimeType, !mimeType.isEmpty {
            options[AVURLAssetOverrideMIMETypeKey] = mimeType
        }
        let asset = AVURLAsset(url: url, options: options)
        return AVPlayerItem(asset: asset)
    }

    func publicationEntry(_ entry: ServerPublicationManifest.Entry, content: ReadingContent,
                          cacheGeneration: UUID?, prefetch: Bool) async throws -> (Data, String) {
        let scope = try readingScope(content)
        let key = "\(content.positionKey):\(entry.path)" as NSString
        let cache = ReaderContentCache.shared
        let accountKey = ReadingContent.hash([baseURL.absoluteString, accountID ?? ""])
        let bookKey = ReadingContent.hash([scope.book])
        let entryKey = ReadingContent.hash([entry.path])
        if let cacheGeneration,
           let cached = await cache.entry(scope: accountKey, book: bookKey, revision: scope.revision,
                                          key: entryKey, generation: cacheGeneration) {
            try Task.checkCancellation()
            _ = try readingScope(content)
            return cached
        }
        if let cached = publicationEntries.object(forKey: key) { return (cached.data, cached.mime) }
        if prefetch, (await cache.hasSpace(for: entry.size)) == false { throw CancellationError() }
        let useMedia = entry.isMedia && entry.size > ServerPublicationManifest.Entry.entryLimit
        let request = try request(["books", scope.book, "reader", useMedia ? "media" : "entry"], query: [
            URLQueryItem(name: "revisionId", value: scope.revision),
            URLQueryItem(name: "path", value: entry.path)
        ])
        if useMedia {
            guard entry.size <= ReadingPublication.maxFileSize else { throw PublicationError.size }
            let (file, response) = try await session.download(for: request)
            defer { try? FileManager.default.removeItem(at: file) }
            try Task.checkCancellation()
            _ = try readingScope(content)
            let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            try check(response, data: size <= 64 * 1024 ? try Data(contentsOf: file) : nil)
            guard size == entry.size else { throw ServerError.invalidResponse }
            return (try Data(contentsOf: file, options: .alwaysMapped), response.mimeType ?? entry.mediaType)
        }
        let (data, response) = try await requestScheduler.data(for: request, priority: .foreground, using: session)
        try Task.checkCancellation()
        _ = try readingScope(content)
        try check(response, data: data)
        let mime = response.mimeType ?? entry.mediaType
        if !entry.isMedia, data.count <= 4 * 1024 * 1024 {
            publicationEntries.setObject(CachedPublicationEntry(data: data, mime: mime), forKey: key, cost: data.count)
        }
        if let cacheGeneration, data.count <= ServerPublicationManifest.Entry.entryLimit {
            Task {
                await cache.storeEntry(scope: accountKey, book: bookKey, revision: scope.revision,
                                       key: entryKey, data: data, mime: mime, generation: cacheGeneration)
            }
        }
        return (data, mime)
    }

    func downloadPublication(for book: ServerBook, content: ReadingContent) async throws -> ReadingPublication {
        guard (book.size ?? 0) <= ReadingPublication.maxFileSize else { throw PublicationError.size }
        let file = try await downloadPublicationFile(content: content)
        defer { try? FileManager.default.removeItem(at: file) }
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
        let input = directory.appendingPathComponent("book.epub")
        do {
            try FileManager.default.moveItem(at: file, to: input)
        } catch {
            try? FileManager.default.removeItem(at: directory)
            throw error
        }
        return ReadingPublication(title: book.title, author: book.displayAuthor, input: input, content: content,
            temporaryDirectory: directory, readStatus: book.readStatus, format: book.format, coverKey: book.coverKey,
            ideaLibraryID: book.ideaLibraryID, ideaListingID: book.ideaListingID)
    }

    func downloadPublicationFile(content: ReadingContent) async throws -> URL {
        let scope = try readingScope(content)
        let (file, response) = try await session.download(for: request(["books", scope.book, "file"], query: [
            URLQueryItem(name: "reader", value: "1"), URLQueryItem(name: "revisionId", value: scope.revision)
        ]))
        do {
            try Task.checkCancellation()
            _ = try readingScope(content)
            try check(response)
            guard response.mimeType == "application/epub+zip" else { throw ServerError.invalidResponse }
            let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard size > 0, size <= ReadingPublication.maxFileSize else { throw PublicationError.size }
            return file
        } catch {
            try? FileManager.default.removeItem(at: file)
            throw error
        }
    }

    private nonisolated struct ReaderAccountSettings: Decodable {
        let readingConfig: String?
        let customThemes: String?
        let fontOrder: [String]?
        let fontPreferences: [String: ReaderTheme.FontPreference]?
    }

    func updateReaderFontOrder(_ ids: [String], account: ServerAccount) async throws {
        guard self.account == account else { throw CancellationError() }
        let updated: ReaderAccountSettings = try await readingMutation("PUT", ["settings"], ["fontOrder": ids])
        guard self.account == account else { throw CancellationError() }
        guard let order = updated.fontOrder else { throw ServerError.invalidResponse }
        var cached = cachedReaderTheme(account: account) ?? ReaderTheme()
        cached.accountFontOrder = order
        try saveCachedReaderTheme(cached, account: account)
    }

    func updateFontPreference(_ id: String, name: String?, enabled: Bool?, availability: String?, account: ServerAccount) async throws {
        guard name != nil || enabled != nil || availability != nil else { return }
        let previous = fontPreferenceWrite
        let write = Task {
            _ = await previous?.result
            guard self.account == account else { throw CancellationError() }
            if let availability {
                struct FontScope: Decodable { let scope: String }
                guard accountInfo?.role == "owner" else { throw ServerError.status(403) }
                let saved: FontScope = try await readingMutation("PATCH", ["fonts", id, "scope"], ["scope": availability])
                guard self.account == account else { throw CancellationError() }
                var cached = cachedReaderTheme(account: account) ?? ReaderTheme()
                if saved.scope == "instance" {
                    cached.instanceFontIDs = (cached.instanceFontIDs ?? []).union([id])
                } else {
                    cached.instanceFontIDs?.remove(id)
                }
                try saveCachedReaderTheme(cached, account: account)
            }
            guard name != nil || enabled != nil else { return }
            let current: ReaderAccountSettings = try await get(["settings"])
            guard self.account == account else { throw CancellationError() }
            var values = current.fontPreferences ?? [:]
            if let enabled { values[id, default: .init()].enabled = enabled }
            if let name { values[id, default: .init()].displayName = name }
            let payload = try JSONSerialization.jsonObject(with: JSONEncoder().encode(values))
            let updated: ReaderAccountSettings = try await readingMutation("PUT", ["settings"], ["fontPreferences": payload])
            guard self.account == account else { throw CancellationError() }
            var cached = cachedReaderTheme(account: account) ?? ReaderTheme()
            cached.fontPreferences = updated.fontPreferences ?? [:]
            if cached.fontPreferences?[id]?.enabled == false {
                cached.availableFonts.removeAll { $0 == id }
            } else if cached.availableFontNames?[id] != nil, !cached.availableFonts.contains(id) {
                cached.availableFonts.append(id)
            }
            try saveCachedReaderTheme(cached, account: account)
        }
        fontPreferenceWrite = write
        try await write.value
    }

    func cachedReaderTheme(for content: ReadingContent) -> ReaderTheme? {
        guard let account else { return nil }
        if case .server = content, (try? readingScope(content)) == nil { return nil }
        let cached = cachedReaderTheme(account: account)
        return (cached ?? ReaderTheme()).withDeviceSettings(for: content, account: account)
    }

    func readerTheme(for content: ReadingContent, offline: Bool = false) async -> ReaderTheme? {
        if offline { return cachedReaderTheme(for: content) }
        guard let account else { return nil }
        if case .server = content, (try? readingScope(content)) == nil { return nil }
        let cached = cachedReaderTheme(account: account)
        var theme = cached ?? ReaderTheme()
        var connected = true
        var fontOrder: [String] = []
        var disabledFonts: Set<String> = []
        struct Font: Decodable {
            let id: String
            let family: String?
            let name: String?
            let scope: String?
            let mine: Bool?
        }

        async let settingsResult: Result<ReaderAccountSettings, Error> = {
            do { return .success(try await self.get(["settings"])) }
            catch { return .failure(error) }
        }()
        async let instanceThemesResult: Result<String?, Error> = {
            do { return .success(try await self.routeJSON(["reading-themes", "instance"])) }
            catch { return .failure(error) }
        }()
        async let fontsResult: Result<[Font], Error> = {
            do { return .success(try await self.get(["fonts"])) }
            catch { return .failure(error) }
        }()

        let (fetchedSettings, fetchedInstanceThemes, fetchedFonts) = await (settingsResult, instanceThemesResult, fontsResult)
        guard self.account == account else { return nil }
        let current = cachedReaderTheme(account: account)

        switch fetchedSettings {
        case .success(let settings):
            theme.readingConfig = settings.readingConfig
            theme.customThemes = settings.customThemes
            theme.fontPreferences = current?.fontPreferences == cached?.fontPreferences
                ? (settings.fontPreferences ?? [:]) : current?.fontPreferences
            theme.accountFontOrder = settings.fontOrder
            fontOrder = settings.fontOrder ?? []
            disabledFonts = Set((theme.fontPreferences ?? [:]).filter { $0.value.enabled == false }.keys)
        case .failure(let error) where Self.isTransportFailure(error):
            connected = false
        case .failure:
            return nil
        }

        if connected {
            switch fetchedInstanceThemes {
            case .success(let value):
                theme.instanceThemes = value
            case .failure(let error) where Self.isTransportFailure(error):
                break
            case .failure:
                theme.instanceThemes = nil
            }

            switch fetchedFonts {
            case .success(let fonts):
                guard self.account == account else { return nil }
                ReadingResources.discardUnavailableFonts(for: account, available: Set(fonts.map(\.id)))
                let enabledFontIDs = fonts.map(\.id).filter { !disabledFonts.contains($0) }
                theme.availableFonts = ReaderTheme.orderedFontIDs(enabledFontIDs, using: fontOrder)
                theme.availableFontNames = Dictionary(uniqueKeysWithValues: fonts.map { ($0.id, $0.family ?? $0.name ?? $0.id) })
                theme.ownedAccountFontIDs = Set(fonts.filter { $0.mine == true }.map(\.id))
                let latestShared = current?.instanceFontIDs ?? []
                let changedScope = latestShared.symmetricDifference(cached?.instanceFontIDs ?? [])
                theme.instanceFontIDs = Set(fonts.filter {
                    changedScope.contains($0.id) ? latestShared.contains($0.id) : $0.scope == "instance"
                }.map(\.id))
            case .failure(let error) where Self.isTransportFailure(error):
                theme.availableFonts.removeAll { disabledFonts.contains($0) }
            case .failure:
                theme.availableFonts = []
                theme.availableFontNames = nil
                theme.ownedAccountFontIDs = nil
                theme.instanceFontIDs = nil
            }

            guard self.account == account else { return nil }
            if current?.customThemes != cached?.customThemes { theme.customThemes = current?.customThemes }
            if current?.readingConfig != cached?.readingConfig { theme.readingConfig = current?.readingConfig }
            if current?.accountFontOrder != cached?.accountFontOrder { theme.accountFontOrder = current?.accountFontOrder }
            try? saveCachedReaderTheme(theme, account: account)
        } else if let current {
            theme = current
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
            let previousTheme = cachedReaderTheme(account: account)
            let payload: [String: Any] = [
                "readingConfig": try ReaderTheme.serialize(config),
                "expectedReadingConfig": settings.readingConfig.map { $0 as Any } ?? NSNull(),
            ]
            do {
                let settings: ReaderAccountSettings = try await readingMutation("PUT", ["settings"], payload)
                guard self.account == account, let updated = settings.readingConfig else { throw ServerError.invalidResponse }
                let cached = cachedReaderTheme(account: account)
                var theme = cached ?? ReaderTheme()
                theme.readingConfig = updated
                if cached?.customThemes == previousTheme?.customThemes { theme.customThemes = settings.customThemes }
                try? saveCachedReaderTheme(theme, account: account)
                return updated
            } catch let error as ServerError where error.httpStatus == 409 && attempt < 2 {
                continue
            }
        }
        throw ServerError.status(409)
    }

    func readerThemeCacheKey(_ account: ServerAccount) -> String {
        "bookdock.reader.account." + ReadingContent.hash([account.instance.absoluteString, account.id])
    }

    private func readerThemeCacheURL(for account: ServerAccount) -> URL {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let scope = ReadingContent.hash([account.instance.absoluteString, account.id])
        return caches.appendingPathComponent("ReaderThemes", isDirectory: true)
            .appendingPathComponent(scope + ".json")
    }

    func cachedReaderTheme(account: ServerAccount) -> ReaderTheme? {
        let url = readerThemeCacheURL(for: account)
        if let data = try? Data(contentsOf: url),
           let theme = try? JSONDecoder().decode(ReaderTheme.self, from: data) {
            return theme
        }
        let legacyKey = readerThemeCacheKey(account)
        if let legacy = UserDefaults.standard.data(forKey: legacyKey),
           let theme = try? JSONDecoder().decode(ReaderTheme.self, from: legacy) {
            try? saveCachedReaderTheme(theme, account: account)
            return theme
        }
        return nil
    }

    func saveCachedReaderTheme(_ theme: ReaderTheme, account: ServerAccount) throws {
        let url = readerThemeCacheURL(for: account)
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(theme).write(to: url, options: .atomic)
        UserDefaults.standard.removeObject(forKey: readerThemeCacheKey(account))
    }

    func readerThemeResource(kind: String, id: String, offline: Bool = false) async throws -> ReaderThemeResource {
        guard let account, id.range(of: "^[A-Za-z0-9_-]{1,100}$", options: .regularExpression) != nil else {
            throw ServerError.invalidResponse
        }
        let route: [String]
        let mimeTypes: Set<String>
        let destination: URL
        let isFont = kind == "font"
        switch kind {
        case "image":
            route = ["reading-themes", "assets", id]
            mimeTypes = ["image/png", "image/jpeg", "image/webp"]
            destination = URL.cachesDirectory.appendingPathComponent("ReaderAppearance", isDirectory: true)
                .appendingPathComponent(ReadingContent.hash([account.instance.absoluteString, account.id, kind, id]))
        case "font":
            try requireAvailableFont(id, account: account)
            route = ["fonts", id, "file"]
            mimeTypes = ["font/ttf", "font/otf", "font/woff", "font/woff2"]
            destination = ReadingResources.downloadedFontsDirectory(for: account).appending(component: id + ".plist")
        default: throw ServerError.invalidResponse
        }

        if isFont, let cached = try? readThemeResource(at: destination) { return cached }
        if isFont, let uploaded = try? ReadingResources.uploadedFont(id, account: account) { return uploaded }
        if !offline {
            do {
                let (file, response) = try await session.download(for: request(route))
                defer { try? FileManager.default.removeItem(at: file) }
                try check(response)
                guard self.account == account, let mime = response.mimeType, mimeTypes.contains(mime) else {
                    throw ServerError.invalidResponse
                }
                if isFont { try requireAvailableFont(id, account: account) }
                let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
                guard size > 0, size <= (kind == "image" ? 20 * 1024 * 1024 : 100 * 1024 * 1024) else {
                    throw PublicationError.size
                }
                let asset = ReaderThemeResource(mime: mime, data: try Data(contentsOf: file, options: .mappedIfSafe))
                do {
                    var folder = destination.deletingLastPathComponent()
                    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                    if isFont {
                        var flags = URLResourceValues()
                        flags.isExcludedFromBackup = true
                        try folder.setResourceValues(flags)
                    }
                    let encoder = PropertyListEncoder()
                    encoder.outputFormat = .binary
                    try encoder.encode(asset).write(to: destination, options: .atomic)
                } catch {
                    if isFont { throw error }
                }
                return asset
            } catch where Self.isTransportFailure(error) {
                // Previously authorized resources stay available with the offline theme.
            } catch {
                try? FileManager.default.removeItem(at: destination)
                throw error
            }
        }
        guard self.account == account else { throw ServerError.status(403) }
        return try readThemeResource(at: destination)
    }

    private func requireAvailableFont(_ id: String, account: ServerAccount) throws {
        let catalog = cachedReaderTheme(account: account)
        guard self.account == account, catalog?.availableFonts.contains(id) == true else {
            throw ServerError.status(403)
        }
    }

    private func readThemeResource(at url: URL) throws -> ReaderThemeResource {
        try PropertyListDecoder().decode(ReaderThemeResource.self, from: Data(contentsOf: url, options: .mappedIfSafe))
    }

    func currentInstanceThemes() async throws -> [String: Any] {
        let raw = try await routeJSON(["reading-themes", "instance"])
        guard let library = try ReadingResources.instanceThemeLibrary(raw) else { throw ServerError.invalidResponse }
        return try ReadingResources.themeLibraryObject(library)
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

    @discardableResult
    func requireReadingSync() async throws -> Int {
        let health: Health = try await get(["health"])
        guard health.ok, let version = health.readingSyncVersion, version >= 1 else { throw ServerError.syncUnsupported }
        return version
    }

    func readingData(_ content: ReadingContent) async throws -> (ReaderProgress?, [ReaderMark], [ReaderTime]) {
        async let progress = readingProgress(content)
        let (marks, sessions) = try await readingRecords(content)
        return try await (progress, marks, sessions)
    }

    func readingRecords(_ content: ReadingContent) async throws -> ([ReaderMark], [ReaderTime]) {
        let scope = try readingScope(content)
        async let marks = readingMarks(content)
        async let sessions = readingTimes(book: scope.book)
        return try await (marks, sessions)
    }

    func readingMarks(_ content: ReadingContent) async throws -> [ReaderMark] {
        let scope = try readingScope(content)
        return try await get(["annotations", "book", scope.book])
    }

    func readingProgress(_ content: ReadingContent) async throws -> ReaderProgress? {
        let scope = try readingScope(content)
        return try await get(["progress", scope.book], query: [URLQueryItem(name: "expectedUserId", value: accountID)])
    }

    func prefetchReaderProgress(for book: ServerBook) async {
        guard let account, let content = try? readingContent(for: book, accountID: account.id) else { return }
        let key = content.positionKey
        if readerEntryProgress?.key != key {
            readerEntryProgress = (key, SessionReadCache(maxAge: .seconds(10)))
        }
        _ = try? await readerOpeningProgress(content)
    }

    func readerOpeningProgress(_ content: ReadingContent) async throws -> ReaderProgress? {
        if let entry = readerEntryProgress, entry.key == content.positionKey {
            return try await sessionRead(entry.cache, force: false) { try await self.readingProgress(content) }
        }
        return try await readingProgress(content)
    }

    func createMark(_ mark: ReaderMark, content: ReadingContent, requestID: String? = nil,
                    images: IdeaImageAssociation? = nil) async throws -> ReaderMark {
        let scope = try readingScope(content)
        var body: [String: Any] = [
            "type": mark.type.rawValue, "revisionId": scope.revision, "cfiRange": mark.cfiRange ?? "",
            "text": mark.text, "style": mark.style, "color": mark.color
        ]
        body["cfiAnchor"] = mark.cfiAnchor
        body["chapter"] = mark.chapter
        body["chapterHref"] = mark.chapterHref
        body["contextText"] = mark.contextText
        body["note"] = mark.note
        if mark.type == .note {
            body["requestId"] = requestID
            body["visibility"] = mark.visibility?.rawValue ?? "private"
        }
        body["imageIds"] = images?.files.map(\.id)
        body["draftId"] = images?.draftID
        body["expectedUserId"] = accountID
        return try await readingMutation("POST", ["annotations", "book", scope.book], body)
    }

    func editMark(_ mark: ReaderMark, content: ReadingContent, images: IdeaImageAssociation? = nil) async throws -> ReaderMark {
        _ = try readingScope(content)
        var fields: [String: Any] = mark.type == .note ? ["note": mark.note ?? ""] : ["text": mark.text]
        if mark.type == .highlight {
            fields["style"] = mark.style
            fields["color"] = mark.color
        }
        if mark.type == .note { fields["visibility"] = mark.visibility?.rawValue }
        fields["imageIds"] = images?.files.map(\.id)
        fields["draftId"] = images?.draftID
        return try await readingMutation("PUT", ["annotations", mark.id], fields)
    }

    @discardableResult
    func deleteMark(_ markID: String, content: ReadingContent) async throws -> CatalogUndo? {
        _ = try readingScope(content)
        let receipt: CatalogReceipt<ServiceJSON> = try await catalogMutation("DELETE", ["annotations", markID], [:])
        return receipt.undo
    }

    @discardableResult
    func deleteRemoteAnnotation(_ markID: String) async throws -> CatalogUndo? {
        guard account != nil else { throw ServerError.status(401) }
        let receipt: CatalogReceipt<ServiceJSON> = try await catalogMutation("DELETE", ["annotations", markID], [:])
        return receipt.undo
    }

    func batchDeleteAnnotations(_ ids: [String]) async throws -> CatalogReceipt<CatalogBatchResult> {
        try await catalogMutation("POST", ["annotations", "batch-delete"], ["ids": ids])
    }

    func saveProgress(_ anchor: ReaderAnchor, content: ReadingContent, expectedUpdatedAt: Int?, requestID: String) async throws -> ReaderProgress {
        let scope = try readingScope(content)
        guard let accountID, let fraction = anchor.fraction else { throw ServerError.invalidResponse }
        let progress: ReaderProgress = try await readingMutation("PUT", ["progress", scope.book], [
            "expectedUserId": accountID, "revisionId": scope.revision, "cfi": anchor.cfi,
            "expectedUpdatedAt": expectedUpdatedAt.map { $0 as Any } ?? NSNull(), "requestId": requestID,
            "contentCfi": anchor.cfi, "fraction": fraction, "percent": fraction * 100,
            "chapter": anchor.chapter ?? ""
        ])
        if readerEntryProgress?.key == content.positionKey { readerEntryProgress = nil }
        if warmedReaderOpening?.book == scope.book {
            warmedReaderOpening?.cache.invalidate(discard: true)
            warmedReaderOpening = nil
        }
        return progress
    }

    func setReadStatus(_ status: ReaderReadStatus, content: ReadingContent) async throws {
        let scope = try readingScope(content)
        let _: ServerBook = try await readingMutation("PATCH", ["books", scope.book], ["readStatus": status.rawValue])
    }

    func addReadingTime(_ time: ReaderTime, timezone: String, content: ReadingContent,
                        replaceSessionIds: [String] = []) async throws {
        let scope = try readingScope(content)
        guard let accountID, let started = time.startedAt, let ended = time.endedAt else {
            throw ServerError.invalidResponse
        }
        struct Receipt: Decodable {}
        var body: [String: Any] = [
            "expectedUserId": accountID, "revisionId": scope.revision, "bookId": scope.book,
            "requestId": time.id, "source": replaceSessionIds.isEmpty ? "manual" : "retroactive", "date": time.date, "timezone": timezone,
            "durationSeconds": time.durationSeconds, "startedAt": started, "endedAt": ended,
            "continuous": time.fragments == nil, "replaceSessionIds": replaceSessionIds
        ]
        body["fragments"] = try time.fragments.map { try JSONSerialization.jsonObject(with: JSONEncoder().encode($0)) }
        body["coverage"] = time.coverage
        body["startFraction"] = time.startFraction
        body["endFraction"] = time.endFraction
        body["startCfi"] = time.startCfi
        body["endCfi"] = time.endCfi
        let _: Receipt = try await readingMutation("POST", ["reading-records"], body)
        invalidateReadingBookOverview(for: content)
    }

    func addAutomaticReadingTime(_ time: ReaderTime, deviceID: String, content: ReadingContent) async throws -> ReaderTime? {
        let scope = try readingScope(content)
        guard let accountID, let zone = time.timezone, let start = time.startedAt, let end = time.endedAt,
              let from = time.startFraction, let to = time.endFraction, let fragments = time.fragments else {
            throw ServerError.invalidResponse
        }
        enum Receipt: Decodable {
            case skipped, accepted(ReaderTime)
            init(from decoder: Decoder) throws {
                struct Skip: Decodable { let skipped: Bool? }
                if try Skip(from: decoder).skipped == true { self = .skipped }
                else { self = .accepted(try ReaderTime(from: decoder)) }
            }
        }
        var body: [String: Any] = [
            "expectedUserId": accountID, "revisionId": scope.revision, "bookId": scope.book,
            "requestId": time.id, "deviceId": deviceID, "source": "auto", "date": time.date, "timezone": zone,
            "durationSeconds": time.durationSeconds, "startedAt": start, "endedAt": end,
            "startFraction": from, "endFraction": to, "coverage": time.coverage ?? [],
            "fragments": fragments.map { ["startedAt": $0.startedAt, "endedAt": $0.endedAt] }
        ]
        body["startCfi"] = time.startCfi
        body["endCfi"] = time.endCfi
        let receipt: Receipt = try await readingMutation("POST", ["reading-records"], body,
            query: [URLQueryItem(name: "receipt", value: "session")])
        switch receipt {
        case .skipped: return nil
        case .accepted(let accepted):
            invalidateReadingBookOverview(for: content)
            guard accepted.source == "auto", accepted.fragments != nil else { throw ServerError.syncUnsupported }
            return accepted
        }
    }

    func claimReadingTimer(deviceID: String, activityAt: Int, manual: Bool, explicit: Bool = false) async throws -> Bool {
        guard let accountID else { throw ServerError.status(401) }
        struct Claim: Decodable { let granted: Bool }
        let claim: Claim = try await readingMutation("POST", ["reading-records", "claim"], [
            "expectedUserId": accountID, "deviceId": deviceID, "activityAt": activityAt,
            "mode": manual ? "manual" : "auto", "explicit": explicit
        ])
        return claim.granted
    }

    func releaseReadingTimer(deviceID: String, activityAt: Int) async throws {
        guard let accountID else { throw ServerError.status(401) }
        struct Release: Decodable { let ok: Bool }
        let _: Release = try await readingMutation("POST", ["reading-records", "release"], [
            "expectedUserId": accountID, "deviceId": deviceID, "activityAt": activityAt
        ])
    }

    func readingTimes(book: String) async throws -> [ReaderTime] {
        struct Page: Decodable { let items: [ReaderTime] }
        let page: Page = try await get(["reading-records", "book", book, "sessions"])
        return page.items
    }

    func archiveBooks(matching filter: ArchiveBookQuery = .init(), showHidden: Bool = false) async throws -> [ServerArchiveBook] {
        struct ArchiveBooksPage: Decodable {
            let entries: [ServerArchiveBook]
            let hasMore: Bool
        }
        let originalAccount = account
        var result: [ServerArchiveBook] = []
        var page = 1
        let visibility = showHidden ? [URLQueryItem(name: "showHidden", value: "1")] : []
        while true {
            try Task.checkCancellation()
            guard account == originalAccount else { throw CancellationError() }
            let response: ArchiveBooksPage = try await get(
                ["archive", "books"], query: filter.queryItems + visibility + pagination(page)
            )
            guard account == originalAccount else { throw CancellationError() }
            result.append(contentsOf: response.entries)
            if !response.hasMore || response.entries.isEmpty { return result }
            page += 1
        }
    }

    struct ServerArchiveRecords: Decodable {
        let annotations: [ServerArchiveAnnotation]
        let reviews: [InstanceReview]?
    }

    func bookShare(versionID: String, libraryID: String? = nil) async throws -> BookShareLink? {
        let query = libraryID.map { [URLQueryItem(name: "libraryId", value: $0)] } ?? []
        let link: BookShareLink? = try await get(["book-shares", "books", versionID], query: query)
        return link
    }

    func createBookShare(versionID: String, libraryID: String? = nil, duration: BookShareDuration, replace: Bool = false) async throws -> BookShareLink {
        var body: [String: Any] = ["duration": duration.rawValue, "replace": replace]
        if let libraryID { body["libraryId"] = libraryID }
        let link: BookShareLink = try await readingMutation("POST", ["book-shares", "books", versionID], body)
        return link
    }

    func revokeBookShare(versionID: String, libraryID: String? = nil) async throws {
        let query = libraryID.map { [URLQueryItem(name: "libraryId", value: $0)] } ?? []
        let _: BookShareLink? = try await readingMutation("DELETE", ["book-shares", "books", versionID], [:], query: query)
    }

    func archiveChapters(bookID: String) async throws -> [ArchiveChapter] {
        try await interactionRead(["books", bookID, "chapters"])
    }

    func archiveBookRecords(bookVersionID: String, scope: ArchiveDateScope = .init()) async throws -> ServerArchiveRecords {
        try await interactionRead(["archive", "books", bookVersionID], query: scope.queryItems)
    }

}
