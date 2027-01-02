import Combine
import Foundation

final class RemoteReadingStore: ObservableObject {
    struct SyncStatus: Equatable {
        var pending = 0
        var rejected = 0
    }

    struct Snapshot: Codable {
        var progress: ReaderProgress?
        var records: ReaderDeviceRecords
    }

    struct CatalogProgress: Equatable {
        struct PendingPosition: Equatable {
            let readAt: Int
            let percent: Double
            let expectedUpdatedAt: Int?
        }

        let revisionID: String
        var lastReadAt: Int?
        var percent: Double?
        var status: ReaderReadStatus?
        var pendingPosition: PendingPosition?
        var hasPendingStatus = false

        func applying(to book: ServerBook) -> ServerBook {
            guard book.revisionId == revisionID else { return book }
            var result = book
            if let lastReadAt, lastReadAt > (book.lastReadAt ?? 0) {
                result.lastReadAt = lastReadAt
                result.progress = percent ?? book.progress
                result.readStatus = book.readStatus ?? status ?? .reading
            }
            if let pending = pendingPosition, pending.expectedUpdatedAt == result.lastReadAt {
                result.lastReadAt = max(pending.readAt, result.lastReadAt ?? 0)
                result.progress = pending.percent
                result.readStatus = result.readStatus ?? status ?? .reading
            }
            if hasPendingStatus { result.readStatus = status }
            return result
        }
    }

    enum Change: Codable {
        case progress(ReaderAnchor, expectedUpdatedAt: Int?)
        case create(ReaderMark)
        case edit(ReaderMark)
        case delete(String)
        case restore(AnnotationDeletion)
        case time(ReaderTime, String)
        case automaticTime(ReaderTime, deviceID: String)
        case status(ReaderReadStatus)

        var isAutomaticTime: Bool {
            if case .automaticTime = self { return true }
            return false
        }

        var isUserAuthoredNote: Bool {
            switch self {
            case .create(let mark), .edit(let mark):
                return mark.type == .note || !(mark.note?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
            default:
                return false
            }
        }
    }

    struct Operation: Codable, Identifiable {
        var id = UUID().uuidString
        let revision: String
        var change: Change
        var submitted = false
        var rejection: Rejection?
        var imageSelection: [ReaderContentImage]?
        var imageAssociation: IdeaImageAssociation?
        var deletedMark: ReaderMark?
        var deletionUndoExpiresAt: Int?
        var undoRequested: Bool?
        var recordedAt: Int?
    }

    struct AnnotationDeletion: Codable {
        let mark: ReaderMark
        let receipt: CatalogUndo
        let revision: String
    }

    enum Rejection: String, Codable, Equatable {
        case progressConflict, revisionChanged, permission, rejected
    }

    private struct FailurePolicy: Decodable {
        let codes: [String: Rejection]
        let status: [String: Rejection]
        let deleteAlreadyApplied: String

        static func load() throws -> Self {
            guard let file = Bundle.main.url(forResource: "reading-sync-failures", withExtension: "json") else {
                throw ServerError.invalidResponse
            }
            return try JSONDecoder().decode(Self.self, from: Data(contentsOf: file))
        }

        func rejection(_ error: ServerError) -> Rejection? {
            codes[error.code ?? ""] ?? error.httpStatus.flatMap { status[String($0)] }
        }
    }

    private nonisolated struct BookState: Codable {
        let bookID: String
        var snapshot: Snapshot?
        var download: Download?
        var operations: [Operation] = []
        var lastReadAt: Int?
        var automaticDraft: AutomaticReadingDraft?
        var manualDraft: ManualReadingDraft?
        @MainActor var nextTimerExpiry: Int? { [automaticDraft?.expiresAt, manualDraft?.expiresAt].compactMap { $0 }.min() }

        @MainActor mutating func settleManualDraft() {
            guard let draft = manualDraft else { return }
            let time = draft.time
            if time.durationSeconds > 0, let revision = time.revisionId, !operations.contains(where: { $0.id == time.id }) {
                operations.append(Operation(id: time.id, revision: revision, change: .time(time, time.timezone ?? TimeZone.current.identifier)))
            }
            manualDraft = nil
        }
        var annotationDeletions: [String: AnnotationDeletion]?
        var observedRevision: String?

        @MainActor mutating func settleAutomaticDraft(deviceID: String) {
            if let draft = automaticDraft, let time = draft.settled, !operations.contains(where: { $0.id == time.id }) {
                operations.append(Operation(id: time.id, revision: draft.revisionId, change: .automaticTime(time, deviceID: deviceID)))
            }
            automaticDraft = nil
        }
    }

    private struct Download: Codable {
        let book: ServerBook
        let file: String
    }

    let account: ServerAccount
    @Published private(set) var changeCount = 0
    private(set) var automaticReceiptCount = 0
    var onUserNotesRejected: ((Int) -> Void)?
    var onCatalogProgressChanged: ((String, CatalogProgress?) -> Void)?
    private var flushing = false
    private var progressFlush: Task<Void, Never>?
    private var ownProgressVersions: [String: Int] = [:]
    private var progressReads: [String: (version: Int, requestedAt: Double)] = [:]
    private var active = true
    private var writeVersion: UInt64 = 0
    private var dirtyBookIDs: Set<String>?
    private var nextDraftExpiry: Int?
    var isActive: Bool { active }

    init(account: ServerAccount) { self.account = account }

    static var timerDeviceID: String {
        let key = "bookdock.reading.timer.device"
        if let id = UserDefaults.standard.string(forKey: key) { return id }
        let id = UUID().uuidString
        UserDefaults.standard.set(id, forKey: key)
        return id
    }

    private var cacheScope: String { ReadingContent.hash([account.instance.absoluteString, account.id]) }

    private var directory: URL {
        let library = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return library.appendingPathComponent("ServerReading", isDirectory: true)
            .appendingPathComponent(cacheScope, isDirectory: true)
    }

    func stop() {
        active = false
        progressFlush?.cancel()
    }

    func scheduleProgressFlush(using server: BookDockServer, immediately: Bool = false) {
        progressFlush?.cancel()
        progressFlush = Task { [weak self] in
            if !immediately { try? await Task.sleep(for: .milliseconds(700)) }
            guard !Task.isCancelled, let self else { return }
            self.progressFlush = nil
            try? await self.flush(using: server)
        }
    }

    func isOwnProgress(_ progress: ReaderProgress, for content: ReadingContent) throws -> Bool {
        let bookID = try bookID(for: content)
        if let version = progress.updatedAt, ownProgressVersions[bookID] == version { return true }
        return try state(bookID).operations.contains { operation in
            guard operation.revision == content.revisionID, operation.submitted, operation.rejection == nil,
                  case let .progress(anchor, _) = operation.change else { return false }
            return anchor.cfi == progress.cfi
        }
    }

    func progressRequestTime(_ progress: ReaderProgress, for content: ReadingContent) -> Double {
        guard let bookID = try? bookID(for: content), let read = progressReads[bookID],
              read.version == progress.updatedAt else { return 0 }
        return read.requestedAt
    }

    func catalogState() throws -> (downloads: [ServerBook], progress: [String: CatalogProgress]) {
        let books = try states()
        var progress: [String: CatalogProgress] = [:]
        for book in books { progress[book.bookID] = catalogProgress(for: book) }
        return (downloads(in: books), progress)
    }

    private func downloads(in books: [BookState]) -> [ServerBook] {
        books.compactMap { state in
            guard let download = state.download, FileManager.default.fileExists(atPath: fileURL(download.file).path) else { return nil }
            return download.book
        }.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
    }

    struct CachedBook: Identifiable {
        var id: String { book.id }
        let book: ServerBook
        let bytes: Int64
        let isComplete: Bool
    }

    func cachedBooks() async throws -> [CachedBook] {
        let partial = await ReaderContentCache.shared.listings(scope: cacheScope)
        let complete = try downloads(in: states()).compactMap { book -> CachedBook? in
            guard let download = try state(book.id).download,
                  let bytes = try? fileURL(download.file).resourceValues(forKeys: [.fileSizeKey]).fileSize else { return nil }
            return CachedBook(book: book, bytes: Int64(bytes), isComplete: true)
        }
        let completeIDs = Set(complete.map(\.id))
        let partialBooks = partial.compactMap { listing -> CachedBook? in
            guard let book = try? JSONDecoder().decode(ServerBook.self, from: listing.book),
                  !completeIDs.contains(book.id), book.revisionId != nil else { return nil }
            return CachedBook(book: book, bytes: listing.bytes, isComplete: false)
        }
        return (complete + partialBooks).sorted { $0.book.title.localizedStandardCompare($1.book.title) == .orderedAscending }
    }

    private func catalogProgress(for state: BookState) -> CatalogProgress? {
        let progress = state.snapshot?.progress
        let pendingReading = state.operations.filter {
            guard $0.rejection == nil else { return false }
            switch $0.change {
            case .progress, .status: return true
            default: return false
            }
        }
        guard let revision = state.observedRevision ?? pendingReading.last?.revision ?? progress?.progressRevisionId else {
            return nil
        }
        var result = CatalogProgress(revisionID: revision)
        let confirmedProgress = progress?.progressRevisionId == revision ? progress : nil
        if let confirmedProgress {
            result.lastReadAt = confirmedProgress.updatedAt
            result.percent = confirmedProgress.percent
            if state.observedRevision == revision { result.status = state.snapshot?.records.status }
        }
        for operation in pendingReading where operation.revision == revision {
            switch operation.change {
            case .progress(let anchor, let expectedUpdatedAt):
                guard let fraction = anchor.fraction, let readAt = operation.recordedAt ?? state.lastReadAt else { continue }
                // Only project pending progress when its server baseline matches the confirmed snapshot.
                if let confirmedUpdatedAt = confirmedProgress?.updatedAt, expectedUpdatedAt != confirmedUpdatedAt {
                    result.pendingPosition = nil
                    continue
                }
                result.pendingPosition = CatalogProgress.PendingPosition(
                    readAt: readAt,
                    percent: fraction * 100,
                    expectedUpdatedAt: expectedUpdatedAt
                )
            case .status(let status):
                result.status = status
                result.hasPendingStatus = true
            default:
                break
            }
        }
        return result.lastReadAt != nil || result.pendingPosition != nil || result.hasPendingStatus ? result : nil
    }

    func syncStatus() throws -> SyncStatus {
        try states().flatMap(\.operations).reduce(into: SyncStatus()) { status, operation in
            if operation.rejection == nil { status.pending += 1 }
            else if operation.rejection != .progressConflict { status.rejected += 1 }
        }
    }

    func removeDownload(_ bookID: String) async throws {
        try await ReaderContentCache.shared.remove(scope: cacheScope, book: ReadingContent.hash([bookID]))
        var book = try state(bookID)
        guard let download = book.download else { return }
        let file = fileURL(download.file)
        if FileManager.default.fileExists(atPath: file.path) {
            try FileManager.default.removeItem(at: file)
        }
        book.download = nil
        try save(book)
    }

    func download(_ book: ServerBook, from server: BookDockServer) async throws {
        try await BackgroundTaskGuard.run(name: "BookDock.OfflineDownload") {
            try await performDownload(book, from: server)
        }
    }

    private func performDownload(_ book: ServerBook, from server: BookDockServer) async throws {
        try require(server)
        let detail = try await server.detail(for: book.id)
        let content = try server.readingContent(for: detail, accountID: account.id)
        let publication = try await server.downloadPublication(for: detail, content: content)
        guard let input = publication.input else { throw PublicationError.invalid }
        defer {
            if let staging = publication.temporaryDirectory { try? FileManager.default.removeItem(at: staging) }
        }
        let remote = try await server.readingData(publication.content)
        let current = try await server.detail(for: book.id)
        guard current.revisionId == detail.revisionId else { throw PublicationError.revision }
        try require(server)

        var record = try state(book.id)
        let previous = record.download
        let filename = UUID().uuidString + ".epub"
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var destination = fileURL(filename)
        try FileManager.default.moveItem(at: input, to: destination)
        var flags = URLResourceValues()
        flags.isExcludedFromBackup = true
        try? destination.setResourceValues(flags)
        record.download = Download(book: current, file: filename)
        record.snapshot = Snapshot(progress: remote.0, records: ReaderDeviceRecords(
            marks: remote.1, sessions: remote.2, status: current.readStatus ?? .reading))
        do {
            try save(record)
        } catch {
            try? FileManager.default.removeItem(at: fileURL(filename))
            throw error
        }
        if let previous { try? FileManager.default.removeItem(at: fileURL(previous.file)) }
        try? await ReaderContentCache.shared.remove(scope: cacheScope, book: ReadingContent.hash([book.id]), fullDownload: true)
        server.discardPublicationEntries()
    }

    func open(_ book: ServerBook, from server: BookDockServer) async throws -> ReadingPublication {
        try require(server)
        let cache = ReaderContentCache.shared
        let key = ReadingContent.hash([book.id])
        let generation = await cache.generation(scope: cacheScope, book: key)
        let cached = await cache.open(scope: cacheScope, book: key)
        try Task.checkCancellation()
        try require(server)
        let local = try state(book.id)
        let download = local.download
        if let download,
           (isOwned(download.book) || server.hasFreshSharedOpeningGrant(bookID: download.book.id, revision: download.book.revisionId)),
           download.book.revisionId == book.revisionId,
           local.observedRevision == nil || local.observedRevision == download.book.revisionId,
           var publication = downloadedPublication(download, offline: false) {
            publication.replacements = ReadingRules.cachedReplacements(for: publication.content, server: server)
            return publication
        }
        if download == nil, let cached, let saved = try? JSONDecoder().decode(ServerBook.self, from: cached.book),
           (isOwned(saved) || server.hasFreshSharedOpeningGrant(bookID: saved.id, revision: cached.revision)),
           book.revisionId == nil || book.revisionId == cached.revision,
           local.observedRevision == nil || local.observedRevision == cached.revision,
           let content = try? server.readingContent(for: saved, accountID: account.id),
           let manifest = server.cachedPublicationManifest(cached, content: content) {
            return ReadingPublication(title: saved.title, author: saved.displayAuthor, content: content, readStatus: saved.readStatus, format: saved.format,
                coverKey: saved.coverKey, manifest: manifest, cacheGeneration: generation,
                replacements: ReadingRules.cachedReplacements(for: content, server: server),
                ideaLibraryID: saved.ideaLibraryID ?? book.ideaLibraryID, ideaListingID: saved.ideaListingID ?? book.ideaListingID)
        }
        do {
            let cachedRevision = usableCachedRevision(download: download, partial: cached, server: server)
            let opening = try await server.readerOpening(book.id, cachedRevision: cachedRevision)
            try require(server)
            let detail: ServerBook
            if let opening { detail = opening.book }
            else { detail = try await server.detail(for: book.id) }
            let content = try server.readingContent(for: detail, accountID: account.id)
            if !isOwned(detail) {
                server.recordSharedOpeningGrant(bookID: detail.id, revision: content.revisionID)
            }
            if let opening {
                try recordOpeningProgress(opening.progress, content: content, status: detail.readStatus ?? .reading,
                                          previousVersion: local.snapshot?.progress?.updatedAt)
                if let openingReplacements = opening.replacements {
                    ReadingRules.cacheReplacements(openingReplacements, for: content, account: account)
                }
            }
            let initialReplacements = opening?.replacements ?? ReadingRules.cachedReplacements(for: content, server: server)
            if let download, download.book.revisionId == detail.revisionId,
               var publication = downloadedPublication(download, offline: false) {
                publication.replacements = initialReplacements
                return publication
            }
            if download == nil, cached?.revision == content.revisionID, let cached,
               let manifest = server.cachedPublicationManifest(cached, content: content) {
                return ReadingPublication(title: detail.title, author: detail.displayAuthor, content: content, readStatus: detail.readStatus, format: detail.format,
                    coverKey: detail.coverKey, manifest: manifest, cacheGeneration: generation,
                    replacements: initialReplacements,
                    ideaLibraryID: detail.ideaLibraryID ?? book.ideaLibraryID, ideaListingID: detail.ideaListingID ?? book.ideaListingID)
            }
            async let progress: Void = refreshLegacyProgressIfNeeded(opening, content: content, server: server, status: detail.readStatus ?? .reading)
            var publication: ReadingPublication
            if let manifest = opening?.manifest {
                publication = ReadingPublication(title: detail.title, author: detail.displayAuthor, content: content, readStatus: detail.readStatus,
                    format: detail.format, coverKey: detail.coverKey, manifest: manifest,
                    ideaLibraryID: detail.ideaLibraryID ?? book.ideaLibraryID, ideaListingID: detail.ideaListingID ?? book.ideaListingID)
            } else if opening?.useFile == true {
                publication = try await server.downloadPublication(for: detail, content: content)
            } else {
                publication = try await server.onlinePublication(for: detail, content: content)
            }
            do {
                do { try await progress }
                catch where BookDockServer.isTransportFailure(error) {}
                try require(server)
                publication.replacements = initialReplacements
                var cachedBook = detail
                if cachedBook.sharedLibraryId == nil { cachedBook.sharedLibraryId = book.sharedLibraryId }
                if cachedBook.sharedVersionLinkId == nil { cachedBook.sharedVersionLinkId = book.sharedVersionLinkId }
                if cachedBook.source == nil { cachedBook.source = book.source }
                if download == nil, let manifest = publication.manifest, let metadata = try? JSONEncoder().encode(cachedBook) {
                    await cache.prepare(scope: cacheScope, book: key, revision: content.revisionID, metadata: metadata,
                                        manifest: manifest.data, generation: generation)
                    publication.cacheGeneration = generation
                }
                try Task.checkCancellation()
                try require(server)
                if let entry = opening?.firstEntry {
                    server.seedPublicationEntry(entry, content: content)
                    if publication.cacheGeneration != nil {
                        await cache.storeEntry(scope: cacheScope, book: key, revision: content.revisionID,
                            key: ReadingContent.hash([entry.path]), data: entry.data, mime: "application/json", generation: generation)
                    }
                }
            } catch {
                if let directory = publication.temporaryDirectory { try? FileManager.default.removeItem(at: directory) }
                throw error
            }
            return publication
        } catch let error as ServerError where [401, 403, 404].contains(error.httpStatus ?? 0) {
            server.clearSharedOpeningGrant(bookID: book.id)
            try? await removeDownload(book.id)
            server.discardPublicationEntries()
            throw error
        } catch {
            guard BookDockServer.isTransportFailure(error),
                  let download = try state(book.id).download,
                  var publication = downloadedPublication(download, offline: true) else { throw error }
            publication.replacements = ReadingRules.cachedReplacements(for: publication.content, server: server)
            return publication
        }
    }

    private func isOwned(_ book: ServerBook) -> Bool {
        book.kind == "personal" || book.kind == "local"
    }

    private func usableCachedRevision(download: Download?, partial: ReaderContentCache.Record?, server: BookDockServer) -> String? {
        if let download, downloadedPublication(download, offline: false) != nil { return download.book.revisionId }
        guard let partial, let book = try? JSONDecoder().decode(ServerBook.self, from: partial.book),
              let content = try? server.readingContent(for: book, accountID: account.id),
              server.cachedPublicationManifest(partial, content: content) != nil else { return nil }
        return partial.revision
    }

    func prefetchOpening(_ book: ServerBook, from server: BookDockServer) async {
        guard book.readable, active, server.account == account else { return }
        let cached = await ReaderContentCache.shared.open(scope: cacheScope, book: ReadingContent.hash([book.id]))
        guard active, !Task.isCancelled, server.account == account else { return }
        let download = try? state(book.id).download
        let revision = usableCachedRevision(download: download, partial: cached, server: server)
        if revision != nil && isOwned(book) { return }
        await server.prefetchReaderOpening(for: book, cachedRevision: revision)
    }

    func revalidateOpening(_ publication: ReadingPublication, from server: BookDockServer) async throws {
        try require(server)
        let bookID = try bookID(for: publication.content)
        var status = publication.readStatus ?? .reading
        do {
            let previousVersion = try state(bookID).snapshot?.progress?.updatedAt
            let requestedAt = Date().timeIntervalSince1970 * 1000
            let opening = try await server.readerOpening(bookID, metadataOnly: true)
            let latest: ServerBook
            if let opening { latest = opening.book }
            else { latest = try await server.detail(for: bookID) }
            try require(server)
            try Task.checkCancellation()
            guard latest.revisionId == publication.content.revisionID else {
                var local = try state(bookID)
                local.observedRevision = latest.revisionId
                try save(local)
                throw PublicationError.revision
            }
            status = latest.readStatus ?? status
            let progress: ReaderProgress?
            if let opening { progress = opening.progress }
            else { progress = try await server.readingProgress(publication.content) }
            try require(server)
            try Task.checkCancellation()
            try recordOpeningProgress(progress, content: publication.content, status: status,
                                      previousVersion: previousVersion, requestedAt: requestedAt)
        } catch let error as ServerError where [401, 403, 404].contains(error.httpStatus ?? 0) {
            server.clearSharedOpeningGrant(bookID: bookID)
            try? await removeDownload(bookID)
            server.discardPublicationEntries()
            throw error
        }
    }

    private func refreshLegacyProgressIfNeeded(_ opening: BookDockServer.ReaderOpening?, content: ReadingContent,
                                                server: BookDockServer, status: ReaderReadStatus) async throws {
        if opening == nil { try await refreshProgress(content, from: server, status: status) }
    }

    private func refreshProgress(_ content: ReadingContent, from server: BookDockServer, status: ReaderReadStatus) async throws {
        try require(server)
        let bookID = try bookID(for: content)
        let previousVersion = try state(bookID).snapshot?.progress?.updatedAt
        let requestedAt = Date().timeIntervalSince1970 * 1000
        let progress = try await server.readerOpeningProgress(content)
        try require(server)
        try recordOpeningProgress(progress, content: content, status: status,
                                  previousVersion: previousVersion, requestedAt: requestedAt)
    }

    private func recordOpeningProgress(_ progress: ReaderProgress?, content: ReadingContent, status: ReaderReadStatus,
                                       previousVersion: Int?, requestedAt: Double = 0) throws {
        let bookID = try bookID(for: content)
        var book = try state(bookID)
        let observed = book.snapshot?.progress
        let preferObserved = if let progress {
            (observed?.updatedAt ?? 0) > (progress.updatedAt ?? 0)
        } else {
            observed?.updatedAt != previousVersion
        }
        var records = book.snapshot?.records ?? ReaderDeviceRecords()
        records.status = status
        book.snapshot = Snapshot(progress: preferObserved ? observed : progress, records: records)
        book.observedRevision = content.revisionID
        if !preferObserved, let version = progress?.updatedAt, progressReads[bookID]?.version != version {
            progressReads[bookID] = (version, requestedAt)
        }
        try save(book)
    }

    func refreshRecords(_ content: ReadingContent, from server: BookDockServer) async throws {
        try require(server)
        let bookID = try bookID(for: content)
        let previous = try state(bookID).snapshot?.records ?? ReaderDeviceRecords()
        let (marks, times) = try await server.readingRecords(content)
        try require(server)
        var book = try state(bookID)
        var snapshot = book.snapshot ?? Snapshot(progress: nil, records: ReaderDeviceRecords())
        if snapshot.records.marks == previous.marks { snapshot.records.marks = marks }
        if snapshot.records.sessions.map(\.id) == previous.sessions.map(\.id) { snapshot.records.sessions = times }
        book.snapshot = snapshot
        try save(book)
    }

    func snapshot(_ content: ReadingContent) throws -> (Snapshot, ReaderAnchor?) {
        let book = try state(bookID(for: content))
        var base = book.snapshot ?? Snapshot(progress: nil, records: ReaderDeviceRecords())
        var pending: ReaderAnchor?
        for op in book.operations where op.revision == content.revisionID && op.rejection == nil {
            switch op.change {
            case let .progress(anchor, version):
                if version == base.progress?.updatedAt { pending = anchor }
            case let .create(mark): base.records.putMark(mark)
            case .edit(var mark):
                mark.images = op.imageSelection ?? base.records.marks.first(where: { $0.id == mark.id })?.images
                base.records.putMark(mark)
            case let .delete(id): base.records.marks.removeAll { $0.id == id }
            case .restore: break
            case let .time(time, _): if !base.records.sessions.contains(where: { $0.id == time.id }) { base.records.sessions.insert(time, at: 0) }
            case .automaticTime: break
            case let .status(status): base.records.status = status
            }
        }
        return (base, pending)
    }

    func manualDraft(for content: ReadingContent) throws -> ManualReadingDraft? {
        var book = try state(bookID(for: content))
        if let draft = book.manualDraft, draft.shouldSettle(revision: content.revisionID, now: AutomaticReadingTimer.now) {
            book.settleManualDraft()
            try save(book)
        }
        return book.manualDraft
    }

    func saveManualDraft(_ draft: ManualReadingDraft?, for content: ReadingContent) throws {
        var book = try state(bookID(for: content))
        book.manualDraft = draft
        try save(book, notify: false)
    }

    func automaticDraft(for content: ReadingContent) throws -> AutomaticReadingDraft? {
        var book = try state(bookID(for: content))
        if let draft = book.automaticDraft,
           draft.expiresAt <= AutomaticReadingTimer.now || draft.revisionId != content.revisionID {
            book.settleAutomaticDraft(deviceID: Self.timerDeviceID)
            try save(book)
        }
        return book.automaticDraft
    }

    func saveAutomaticDraft(_ draft: AutomaticReadingDraft?, settling: AutomaticReadingDraft? = nil, for content: ReadingContent) throws {
        var book = try state(bookID(for: content))
        if let settling {
            book.automaticDraft = settling
            book.settleAutomaticDraft(deviceID: Self.timerDeviceID)
        }
        book.automaticDraft = draft
        try save(book, notify: false)
    }

    func enqueue(_ change: Change, for content: ReadingContent) throws {
        var book = try state(bookID(for: content))
        if case let .progress(anchor, base) = change {
            let recordedAt = Int(Date().timeIntervalSince1970 * 1_000)
            book.lastReadAt = recordedAt
            if let index = book.operations.lastIndex(where: {
                guard case let .progress(_, version) = $0.change else { return false }
                return version == base && $0.revision == content.revisionID && !$0.submitted && $0.rejection == nil
            }) {
                book.operations[index].change = .progress(anchor, expectedUpdatedAt: base)
                book.operations[index].recordedAt = recordedAt
                try save(book)
                return
            }
            book.operations.append(Operation(revision: content.revisionID,
                change: .progress(anchor, expectedUpdatedAt: base), recordedAt: recordedAt))
        } else {
            book.operations.append(Operation(revision: content.revisionID, change: change))
        }
        try save(book)
    }

    func saveIdea(_ mark: ReaderMark, creating: Bool, images: [ReaderContentImage]?, for content: ReadingContent) throws {
        let bookID = try bookID(for: content)
        guard mark.type == .note, !creating || mark.revisionId == content.revisionID else { throw ReaderServiceError.invalidInput }
        let (visible, _) = try snapshot(content)
        let current = visible.records.marks.first(where: { $0.id == mark.id })
        guard creating == (current == nil) else { throw ReaderServiceError.unavailable }
        var book = try state(bookID)
        if let images {
            guard images.count <= ReaderContentImage.maxIdeaCount, Set(images.map(\.id)).count == images.count else {
                throw ReaderServiceError.invalidInput
            }
            let previous = current?.images ?? []
            let store = ReadingImageStore(content: content)
            for image in images where !previous.contains(image) { _ = try store.read(image) }
            let otherImages = Set(visible.records.marks.filter { $0.id != mark.id }.flatMap { ($0.images ?? []).map(\.id) })
            guard images.allSatisfy({ !otherImages.contains($0.id) }) else { throw ReaderServiceError.invalidInput }
            let selected = Set(images.map(\.id))
            for operation in book.operations {
                switch operation.change {
                case let .create(other), let .edit(other):
                    guard other.id == mark.id || operation.imageSelection?.contains(where: { selected.contains($0.id) }) != true else {
                        throw ReaderServiceError.invalidInput
                    }
                default: break
                }
            }
        }
        var value = mark
        value.images = images ?? current?.images
        guard value.note?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ||
                value.images?.isEmpty == false else { throw ReaderServiceError.invalidInput }
        book.operations.append(Operation(revision: content.revisionID, change: creating ? .create(value) : .edit(value),
                                        imageSelection: images))
        try save(book)
    }

    func discardStagedImage(_ image: ReaderContentImage, for content: ReadingContent) throws {
        let book = try state(bookID(for: content))
        guard !book.operations.contains(where: { $0.imageSelection?.contains(where: { $0.id == image.id }) == true }) else {
            throw ReaderServiceError.unavailable
        }
        ReadingImageStore(content: content).remove(image)
    }

    func deleteAnnotation(_ markID: String, for content: ReadingContent) throws -> String {
        let bookID = try bookID(for: content)
        let (visible, _) = try snapshot(content)
        guard let mark = visible.records.marks.first(where: { $0.id == markID }),
              mark.revisionId == nil || mark.revisionId == content.revisionID else { throw ReaderServiceError.unavailable }
        var book = try state(bookID)
        let operation = Operation(revision: content.revisionID, change: .delete(markID), deletedMark: mark,
                                  deletionUndoExpiresAt: AutomaticReadingTimer.now + 60_000)
        book.operations.append(operation)
        try save(book)
        return operation.id
    }

    func undoAnnotationDeletion(_ id: String, for content: ReadingContent) throws {
        var book = try state(bookID(for: content))
        if let index = book.operations.firstIndex(where: {
            $0.id == id && $0.revision == content.revisionID && $0.deletedMark != nil && $0.rejection == nil
        }) {
            guard (book.operations[index].deletionUndoExpiresAt ?? .max) > AutomaticReadingTimer.now else {
                throw ReaderServiceError.unavailable
            }
            if book.operations[index].submitted {
                guard book.operations[index].deletedMark?.type != .note else { throw ReaderServiceError.unavailable }
                book.operations[index].undoRequested = true
            } else { book.operations.remove(at: index) }
        } else {
            guard let deletion = book.annotationDeletions?.removeValue(forKey: id),
                  deletion.revision == content.revisionID,
                  (deletion.receipt.expiresAt ?? .max) > AutomaticReadingTimer.now else { throw ReaderServiceError.unavailable }
            book.operations.append(Operation(revision: content.revisionID, change: .restore(deletion)))
        }
        try save(book)
    }

    func finishReading(_ content: ReadingContent, using server: BookDockServer) async throws {
        try require(server)
        let id = try bookID(for: content)
        try await flush(using: server)
        try require(server)
        let pending = try state(id).operations.contains { operation in
            guard operation.rejection == nil else { return false }
            switch operation.change {
            case .time, .automaticTime, .status: return true
            default: return false
            }
        }
        guard !pending else {
            throw ServerError.api(409, code: "READING_SYNC_PENDING",
                                  message: bookDockText("请等待阅读记录同步后再标记读完。"))
        }
        try Task.checkCancellation()
        try await server.setReadStatus(.finished, content: content)
        try require(server)
        var book = try state(id)
        var snapshot = book.snapshot ?? Snapshot(progress: nil, records: ReaderDeviceRecords())
        snapshot.records.status = .finished
        snapshot.records.recordCompletion(at: AutomaticReadingTimer.now)
        book.snapshot = snapshot
        try save(book)
    }

    func flush(using server: BookDockServer) async throws {
        guard active, !flushing else { return }
        try require(server)
        let now = AutomaticReadingTimer.now
        if let dirty = dirtyBookIDs, dirty.isEmpty, (nextDraftExpiry ?? .max) > now {
            return
        }
        flushing = true
        defer { flushing = false }

        let scanVersion = writeVersion
        let dir = directory
        let loadedStates: [BookState] = try await Task.detached(priority: .utility) {
            guard FileManager.default.fileExists(atPath: dir.path) else { return [] }
            return try FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)
                .filter { $0.pathExtension == "json" }
                .map { try JSONDecoder().decode(BookState.self, from: Data(contentsOf: $0)) }
        }.value
        try require(server)

        var earliestExpiry: Int?
        var pendingIDs = Set<String>()
        for loaded in loadedStates {
            if let expiry = loaded.nextTimerExpiry {
                if expiry <= AutomaticReadingTimer.now {
                    // Re-read the latest on-disk state on MainActor before settling so we never clobber concurrent writes.
                    var fresh = try state(loaded.bookID)
                    let now = AutomaticReadingTimer.now
                    if let freshExpiry = fresh.nextTimerExpiry, freshExpiry <= now {
                        if let deadline = fresh.automaticDraft?.expiresAt, deadline <= now {
                            fresh.settleAutomaticDraft(deviceID: Self.timerDeviceID)
                        }
                        if let deadline = fresh.manualDraft?.expiresAt, deadline <= now {
                            fresh.settleManualDraft()
                        }
                        try save(fresh)
                    }
                    if let expiry = fresh.nextTimerExpiry {
                        earliestExpiry = min(earliestExpiry ?? .max, expiry)
                    }
                    if fresh.operations.contains(where: { $0.rejection == nil }) {
                        pendingIDs.insert(fresh.bookID)
                    }
                    continue
                } else {
                    earliestExpiry = min(earliestExpiry ?? .max, expiry)
                }
            }
            if loaded.operations.contains(where: { $0.rejection == nil }) {
                pendingIDs.insert(loaded.bookID)
            }
        }
        if writeVersion == scanVersion {
            nextDraftExpiry = earliestExpiry
            dirtyBookIDs = pendingIDs
        } else {
            // Concurrent writes occurred during the background scan; union pending IDs and re-scan next cycle.
            if let earliestExpiry {
                nextDraftExpiry = min(nextDraftExpiry ?? .max, earliestExpiry)
            }
            dirtyBookIDs = nil
        }
        var pendingBooks: [BookState] = []
        for bookID in pendingIDs.sorted() {
            let fresh = try state(bookID)
            if fresh.operations.contains(where: { $0.rejection == nil }) {
                pendingBooks.append(fresh)
            }
        }
        guard !pendingBooks.isEmpty else { return }
        let policy = try FailurePolicy.load()
        let syncVersion = try await server.requireReadingSync()
        var newlyRejectedUserNotes = 0
        defer {
            if newlyRejectedUserNotes > 0 && active {
                onUserNotesRejected?(newlyRejectedUserNotes)
            }
        }
        for stored in pendingBooks {
            try require(server)
            let bookID = stored.bookID
            let detail: ServerBook
            do {
                detail = try await server.detail(for: bookID)
            } catch let error as ServerError where policy.rejection(error) == .permission {
                try await removeDownload(bookID)
                server.discardPublicationEntries()
                var book = try state(bookID)
                for i in book.operations.indices where book.operations[i].rejection == nil {
                    if book.operations[i].change.isUserAuthoredNote { newlyRejectedUserNotes += 1 }
                    book.operations[i].rejection = .permission
                }
                try save(book)
                continue
            }
            var book = try state(bookID)
            guard let revision = detail.revisionId else { continue }
            book.observedRevision = revision
            for i in book.operations.indices where book.operations[i].rejection == nil &&
                book.operations[i].revision != revision && !book.operations[i].change.isAutomaticTime {
                if book.operations[i].change.isUserAuthoredNote { newlyRejectedUserNotes += 1 }
                book.operations[i].rejection = .revisionChanged
            }
            try save(book)

            let content = ReadingContent.server(instance: account.instance, accountID: account.id,
                                                bookVersionID: bookID, revisionID: revision)
            while let operation = try state(bookID).operations.first(where: { operation in
                operation.rejection == nil && (operation.change.isAutomaticTime ? syncVersion >= 2 : operation.revision == revision)
            }) {
                try require(server)
                var submitted = try state(bookID)
                guard let index = submitted.operations.firstIndex(where: { $0.id == operation.id }) else { break }
                submitted.operations[index].submitted = true
                try save(submitted)
                do {
                    let original = ReadingContent.server(instance: account.instance, accountID: account.id,
                        bookVersionID: bookID, revisionID: operation.revision)
                    try await replay(operation, for: original, using: server, policy: policy)
                } catch let error as ServerError {
                    guard let reason = policy.rejection(error) else { throw error }
                    var rejected = try state(bookID)
                    guard let index = rejected.operations.firstIndex(where: { $0.id == operation.id }) else { continue }
                    if rejected.operations[index].rejection == nil && rejected.operations[index].change.isUserAuthoredNote {
                        newlyRejectedUserNotes += 1
                    }
                    rejected.operations[index].rejection = reason
                    for other in rejected.operations.indices where rejected.operations[other].revision == revision &&
                        rejected.operations[other].rejection == nil {
                        if reason == .revisionChanged {
                            if rejected.operations[other].change.isUserAuthoredNote { newlyRejectedUserNotes += 1 }
                            rejected.operations[other].rejection = reason
                        } else if reason == .progressConflict,
                                  case let .progress(_, rejectedBase) = operation.change,
                                  case let .progress(_, pendingBase) = rejected.operations[other].change, pendingBase == rejectedBase {
                            rejected.operations[other].rejection = reason
                        } else if case let .create(mark) = operation.change {
                            switch rejected.operations[other].change {
                            case .edit(let value) where value.id == mark.id:
                                if rejected.operations[other].change.isUserAuthoredNote { newlyRejectedUserNotes += 1 }
                                rejected.operations[other].rejection = reason
                            case .delete(let id) where id == mark.id: rejected.operations[other].rejection = reason
                            default: break
                            }
                        }
                    }
                    try save(rejected)
                    if reason == .progressConflict {
                        let requestedAt = Date().timeIntervalSince1970 * 1000
                        let latest = try await server.readingProgress(content)
                        try require(server)
                        var current = try state(bookID)
                        var snapshot = current.snapshot ?? Snapshot(progress: nil, records: ReaderDeviceRecords())
                        if let latest, (latest.updatedAt ?? 0) >= (snapshot.progress?.updatedAt ?? 0) {
                            snapshot.progress = latest
                            if let version = latest.updatedAt, progressReads[bookID]?.version != version {
                                progressReads[bookID] = (version, requestedAt)
                            }
                        }
                        current.snapshot = snapshot
                        try save(current)
                    }
                }
            }
        }
    }

    private func replay(_ op: Operation, for content: ReadingContent, using server: BookDockServer, policy: FailurePolicy) async throws {
        let id = try bookID(for: content)
        var progress: ReaderProgress?
        var mark: ReaderMark?
        var deletion: String?
        var deleteReceipt: CatalogUndo?
        var time: ReaderTime?
        var status: ReaderReadStatus?
        switch op.change {
        case let .progress(anchor, base):
            progress = try await server.saveProgress(anchor, content: content, expectedUpdatedAt: base, requestID: op.id)
        case let .create(value):
            let images = try await prepareImages(op, content: content, targetID: nil, using: server)
            mark = try await server.createMark(value, content: content, requestID: op.id, images: images)
        case let .edit(value):
            let images = try await prepareImages(op, content: content, targetID: value.id, using: server)
            mark = try await server.editMark(value, content: content, images: images)
        case let .delete(value):
            do { deleteReceipt = try await server.deleteMark(value, content: content) }
            catch let error as ServerError where error.httpStatus == 404 && error.code == policy.deleteAlreadyApplied {}
            deletion = value
        case let .restore(entry):
            do {
                try await server.undoCatalogMutation(entry.receipt)
                let marks = try await server.readingMarks(content)
                // Same-location recreation can make undo a no-op on the instance.
                mark = marks.first(where: { $0.id == entry.mark.id }) ?? marks.first {
                    entry.mark.type != .note && $0.type == entry.mark.type && $0.cfiRange == entry.mark.cfiRange &&
                        $0.revisionId == entry.mark.revisionId
                }
            }
            catch let error as ServerError where error.code == "UNDO_UNAVAILABLE" || error.code == "UNDO_CONFLICT" {
                let marks = try await server.readingMarks(content)
                guard let restored = marks.first(where: { $0.id == entry.mark.id }) else { throw error }
                mark = restored
            }
        case let .time(value, timezone):
            try await server.addReadingTime(value, timezone: timezone, content: content)
            time = value
        case let .automaticTime(value, deviceID):
            time = try await server.addAutomaticReadingTime(value, deviceID: deviceID, content: content)
        case let .status(value):
            try await server.setReadStatus(value, content: content)
            status = value
        }
        try require(server)
        var book = try state(id)
        guard let submitted = book.operations.first(where: { $0.id == op.id }) else { return }
        var confirmed = book.snapshot ?? Snapshot(progress: nil, records: ReaderDeviceRecords())
        if let progress {
            if (progress.updatedAt ?? 0) >= (confirmed.progress?.updatedAt ?? 0) {
                confirmed.progress = progress
            }
            ownProgressVersions[id] = progress.updatedAt
            if case let .progress(_, base) = op.change {
                for i in book.operations.indices where book.operations[i].id != op.id && book.operations[i].revision == op.revision &&
                    !book.operations[i].submitted && book.operations[i].rejection == nil {
                    if case let .progress(anchor, expected) = book.operations[i].change, expected == base {
                        book.operations[i].change = .progress(anchor, expectedUpdatedAt: progress.updatedAt)
                    }
                }
            }
        }
        if let mark {
            confirmed.records.putMark(mark)
            let imageMapping = Dictionary(uniqueKeysWithValues: zip(submitted.imageSelection ?? [], submitted.imageAssociation?.files ?? [])
                .filter { $0.id != $1.id }.map { ($0.id, $1) })
            if case let .create(temporary) = op.change {
                for i in book.operations.indices {
                    switch book.operations[i].change {
                    case .edit(var value) where value.id == temporary.id:
                        value.id = mark.id
                        book.operations[i].change = .edit(value)
                    case let .delete(id) where id == temporary.id:
                        book.operations[i].change = .delete(mark.id)
                        book.operations[i].deletedMark?.id = mark.id
                    default: break
                    }
                }
            }
            if !imageMapping.isEmpty {
                for i in book.operations.indices where book.operations[i].id != op.id && !book.operations[i].submitted {
                    book.operations[i].imageSelection = book.operations[i].imageSelection?.map { imageMapping[$0.id] ?? $0 }
                }
            }
        }
        if let deletion {
            let original = confirmed.records.marks.first(where: { $0.id == deletion }) ?? submitted.deletedMark
            if let original, let deleteReceipt, submitted.deletedMark != nil {
                let entry = AnnotationDeletion(mark: original, receipt: deleteReceipt, revision: op.revision)
                if submitted.undoRequested == true {
                    book.operations.insert(Operation(revision: op.revision, change: .restore(entry)), at: 0)
                } else {
                    var receipts = book.annotationDeletions ?? [:]
                    receipts = receipts.filter { ($0.value.receipt.expiresAt ?? .max) > AutomaticReadingTimer.now }
                    receipts[op.id] = entry
                    book.annotationDeletions = receipts
                }
            } else if submitted.undoRequested == true {
                // There is no receipt when an earlier request committed but its response was lost.
                if let index = book.operations.firstIndex(where: { $0.id == op.id }) {
                    book.operations[index].rejection = .rejected
                }
            }
            confirmed.records.marks.removeAll { $0.id == deletion }
        }
        if let time, !confirmed.records.sessions.contains(where: { $0.id == time.id }) { confirmed.records.sessions.insert(time, at: 0) }
        if let status { confirmed.records.status = status }
        book.snapshot = confirmed
        book.operations.removeAll { $0.id == op.id && $0.rejection == nil }
        try save(book)
        if let images = submitted.imageSelection {
            let retained = Set(book.operations.flatMap { ($0.imageSelection ?? []).map(\.id) })
            let store = ReadingImageStore(content: content)
            for image in images where image.url == nil && !retained.contains(image.id) { store.remove(image) }
        }
        if op.change.isAutomaticTime { automaticReceiptCount += 1 }
    }

    private func prepareImages(_ operation: Operation, content: ReadingContent, targetID: String?,
                               using server: BookDockServer) async throws -> IdeaImageAssociation? {
        if let association = operation.imageAssociation { return association }
        guard let selection = operation.imageSelection else { return nil }
        let store = ReadingImageStore(content: content)
        let draftID = selection.contains { $0.url == nil } ? UUID().uuidString : nil
        var files: [ReaderContentImage] = []
        do {
            for image in selection {
                try require(server)
                if let draftID, image.url == nil {
                    let uploaded = try await server.uploadContentImage(store.file(image), name: image.name, mime: image.mimeType,
                        draftID: draftID, domain: .idea, bookVersionID: bookID(for: content), targetID: targetID)
                    files.append(uploaded)
                } else { files.append(image) }
            }
            try require(server)
            var book = try state(bookID(for: content))
            guard let index = book.operations.firstIndex(where: { $0.id == operation.id }) else { throw CancellationError() }
            let association = IdeaImageAssociation(files: files, draftID: draftID)
            // The create receipt hashes the draft and IDs, so replay must reuse this exact association.
            book.operations[index].imageAssociation = association
            try save(book, notify: false)
            return association
        } catch {
            if let draftID, !Task.isCancelled, server.account == account { try? await server.cancelContentDraft(draftID) }
            throw error
        }
    }

    private func require(_ server: BookDockServer) throws {
        guard active, !Task.isCancelled, server.account == account else { throw CancellationError() }
    }

    private func bookID(for content: ReadingContent) throws -> String {
        guard active, case let .server(instance, user, bookID, _) = content, instance == account.instance,
              user == account.id else { throw ServerError.status(403) }
        return bookID
    }

    private func downloadedPublication(_ download: Download, offline: Bool) -> ReadingPublication? {
        guard let revision = download.book.revisionId else { return nil }
        let url = fileURL(download.file)
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        return ReadingPublication(title: download.book.title, author: download.book.displayAuthor, input: url,
            content: .server(instance: account.instance, accountID: account.id, bookVersionID: download.book.id, revisionID: revision),
            readStatus: download.book.readStatus, usingDownload: offline, format: download.book.format, coverKey: download.book.coverKey,
            ideaLibraryID: download.book.ideaLibraryID, ideaListingID: download.book.ideaListingID)
    }

    private func fileURL(_ name: String) -> URL { directory.appendingPathComponent(name) }

    private func stateURL(_ bookID: String) -> URL {
        fileURL(ReadingContent.hash([bookID]) + ".json")
    }

    private func state(_ id: String) throws -> BookState {
        let url = stateURL(id)
        guard FileManager.default.fileExists(atPath: url.path) else { return BookState(bookID: id) }
        return try JSONDecoder().decode(BookState.self, from: Data(contentsOf: url))
    }

    private func states() throws -> [BookState] {
        guard FileManager.default.fileExists(atPath: directory.path) else { return [] }
        return try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
            .filter { $0.pathExtension == "json" }
            .map { try JSONDecoder().decode(BookState.self, from: Data(contentsOf: $0)) }
    }

    private func save(_ state: BookState, notify: Bool = true) throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try JSONEncoder().encode(state).write(to: stateURL(state.bookID), options: .atomic)
        writeVersion &+= 1
        if state.operations.contains(where: { $0.rejection == nil }) {
            if dirtyBookIDs != nil { dirtyBookIDs?.insert(state.bookID) }
        } else {
            dirtyBookIDs?.remove(state.bookID)
        }
        if let expiry = state.nextTimerExpiry {
            nextDraftExpiry = min(nextDraftExpiry ?? .max, expiry)
        }
        if notify {
            changeCount += 1
            onCatalogProgressChanged?(state.bookID, catalogProgress(for: state))
        }
    }
}
