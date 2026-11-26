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

    enum Change: Codable {
        case progress(ReaderAnchor, expectedUpdatedAt: Int?)
        case create(ReaderMark)
        case edit(ReaderMark)
        case delete(String)
        case time(ReaderTime, String)
        case status(ReaderReadStatus)
    }

    struct Operation: Codable, Identifiable {
        var id = UUID().uuidString
        let revision: String
        var change: Change
        var submitted = false
        var rejection: Rejection?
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

    private struct BookState: Codable {
        let bookID: String
        var snapshot: Snapshot?
        var download: Download?
        var operations: [Operation] = []
        var lastReadAt: Int?
    }

    private struct Download: Codable {
        let book: ServerBook
        let file: String
    }

    let account: ServerAccount
    @Published private(set) var changeCount = 0
    private var flushing = false
    private var active = true

    init(account: ServerAccount) { self.account = account }

    private var directory: URL {
        let library = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let scope = ReadingContent.hash([account.instance.absoluteString, account.id])
        return library.appendingPathComponent("ServerReading", isDirectory: true)
            .appendingPathComponent(scope, isDirectory: true)
    }

    func stop() { active = false }

    func downloads() throws -> [ServerBook] {
        try states().compactMap { state in
            guard let download = state.download, FileManager.default.fileExists(atPath: fileURL(download.file).path) else { return nil }
            var book = download.book
            if let readAt = state.lastReadAt { book.lastReadAt = max(book.lastReadAt ?? 0, readAt) }
            if let revision = book.revisionId {
                let content = ReadingContent.server(instance: account.instance, accountID: account.id, bookVersionID: book.id, revisionID: revision)
                let (snapshot, pending) = try self.snapshot(content)
                book.readStatus = snapshot.records.status
                book.progress = pending?.fraction.map { $0 * 100 } ?? snapshot.progress?.percent ?? book.progress
            }
            return book
        }.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
    }

    func storageBytes() throws -> Int64 {
        try states().compactMap(\.download).reduce(0) { total, download in
            let url = fileURL(download.file)
            guard FileManager.default.fileExists(atPath: url.path) else { return total }
            return total + Int64(try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0)
        }
    }

    func syncStatus() throws -> SyncStatus {
        try states().flatMap(\.operations).reduce(into: SyncStatus()) { status, operation in
            if operation.rejection == nil { status.pending += 1 }
            else if operation.rejection != .progressConflict { status.rejected += 1 }
        }
    }

    func removeDownload(_ bookID: String) throws {
        var book = try state(bookID)
        guard let download = book.download else { return }
        book.download = nil
        try save(book)
        try? FileManager.default.removeItem(at: fileURL(download.file))
    }

    func download(_ book: ServerBook, from server: BookDockServer) async throws {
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
        try FileManager.default.moveItem(at: input, to: fileURL(filename))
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
    }

    func open(_ book: ServerBook, from server: BookDockServer) async throws -> ReadingPublication {
        try require(server)
        do {
            let detail = try await server.detail(for: book.id)
            let content = try server.readingContent(for: detail, accountID: account.id)
            if let download = try state(book.id).download, download.book.revisionId == detail.revisionId,
               let publication = downloadedPublication(download, offline: false) {
                try await refreshProgress(content, from: server, status: detail.readStatus ?? .reading)
                return publication
            }
            async let progress: Void = refreshProgress(content, from: server, status: detail.readStatus ?? .reading)
            let publication = try await server.onlinePublication(for: detail, content: content)
            do {
                do { try await progress }
                catch where BookDockServer.isTransportFailure(error) {}
                try require(server)
            } catch {
                if let directory = publication.temporaryDirectory { try? FileManager.default.removeItem(at: directory) }
                throw error
            }
            return publication
        } catch let error as ServerError where error.httpStatus == 403 || error.httpStatus == 404 {
            try removeDownload(book.id)
            throw error
        } catch {
            guard BookDockServer.isTransportFailure(error),
                  let download = try state(book.id).download,
                  let publication = downloadedPublication(download, offline: true) else { throw error }
            return publication
        }
    }

    private func refreshProgress(_ content: ReadingContent, from server: BookDockServer, status: ReaderReadStatus) async throws {
        try require(server)
        let bookID = try bookID(for: content)
        let previousVersion = try state(bookID).snapshot?.progress?.updatedAt
        let progress = try await server.readingProgress(content)
        try require(server)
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
        if let revision = base.progress?.progressRevisionId, revision != content.revisionID { base.progress = nil }
        var pending: ReaderAnchor?
        for op in book.operations where op.revision == content.revisionID && op.rejection == nil {
            switch op.change {
            case let .progress(anchor, _): pending = anchor
            case let .create(mark), let .edit(mark): base.records.putMark(mark)
            case let .delete(id): base.records.marks.removeAll { $0.id == id }
            case let .time(time, _): if !base.records.sessions.contains(where: { $0.id == time.id }) { base.records.sessions.insert(time, at: 0) }
            case let .status(status): base.records.status = status
            }
        }
        return (base, pending)
    }

    func enqueue(_ change: Change, for content: ReadingContent) throws {
        var book = try state(bookID(for: content))
        if case let .progress(anchor, _) = change {
            book.lastReadAt = Int(Date().timeIntervalSince1970 * 1_000)
            if let index = book.operations.lastIndex(where: {
                guard case .progress = $0.change else { return false }
                return $0.revision == content.revisionID && !$0.submitted && $0.rejection == nil
            }) {
                guard case let .progress(_, base) = book.operations[index].change else { return }
                book.operations[index].change = .progress(anchor, expectedUpdatedAt: base)
                try save(book)
                return
            }
            let base = book.snapshot?.progress?.updatedAt
            book.operations.append(Operation(revision: content.revisionID,
                change: .progress(anchor, expectedUpdatedAt: base)))
        } else {
            book.operations.append(Operation(revision: content.revisionID, change: change))
        }
        try save(book)
    }

    func flush(using server: BookDockServer) async throws {
        guard active, !flushing else { return }
        try require(server)
        flushing = true
        defer { flushing = false }

        let pendingBooks = try states().filter { $0.operations.contains(where: { $0.rejection == nil }) }
        guard !pendingBooks.isEmpty else { return }
        let policy = try FailurePolicy.load()
        try await server.requireReadingSync()
        for stored in pendingBooks {
            try require(server)
            let bookID = stored.bookID
            let detail: ServerBook
            do {
                detail = try await server.detail(for: bookID)
            } catch let error as ServerError where policy.rejection(error) == .permission {
                try removeDownload(bookID)
                var book = try state(bookID)
                for i in book.operations.indices where book.operations[i].rejection == nil { book.operations[i].rejection = .permission }
                try save(book)
                continue
            }
            var book = try state(bookID)
            guard let revision = detail.revisionId else { continue }
            for i in book.operations.indices where book.operations[i].rejection == nil && book.operations[i].revision != revision {
                book.operations[i].rejection = .revisionChanged
            }
            try save(book)

            let content = ReadingContent.server(instance: account.instance, accountID: account.id,
                                                bookVersionID: bookID, revisionID: revision)
            while let operation = try state(bookID).operations.first(where: { $0.rejection == nil && $0.revision == revision }) {
                try require(server)
                var submitted = try state(bookID)
                guard let index = submitted.operations.firstIndex(where: { $0.id == operation.id }) else { break }
                submitted.operations[index].submitted = true
                try save(submitted)
                do {
                    try await replay(operation, for: content, using: server, policy: policy)
                } catch let error as ServerError {
                    guard let reason = policy.rejection(error) else { throw error }
                    var rejected = try state(bookID)
                    guard let index = rejected.operations.firstIndex(where: { $0.id == operation.id }) else { continue }
                    rejected.operations[index].rejection = reason
                    for other in rejected.operations.indices where rejected.operations[other].revision == revision &&
                        rejected.operations[other].rejection == nil {
                        if reason == .revisionChanged {
                            rejected.operations[other].rejection = reason
                        } else if reason == .progressConflict, case .progress = rejected.operations[other].change {
                            rejected.operations[other].rejection = reason
                        } else if case let .create(mark) = operation.change {
                            switch rejected.operations[other].change {
                            case .edit(let value) where value.id == mark.id: rejected.operations[other].rejection = reason
                            case .delete(let id) where id == mark.id: rejected.operations[other].rejection = reason
                            default: break
                            }
                        }
                    }
                    try save(rejected)
                    if reason == .progressConflict {
                        let latest = try await server.readingProgress(content)
                        try require(server)
                        var current = try state(bookID)
                        var snapshot = current.snapshot ?? Snapshot(progress: nil, records: ReaderDeviceRecords())
                        snapshot.progress = latest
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
        var time: ReaderTime?
        var status: ReaderReadStatus?
        switch op.change {
        case let .progress(anchor, base):
            progress = try await server.saveProgress(anchor, content: content, expectedUpdatedAt: base, requestID: op.id)
        case let .create(value): mark = try await server.createMark(value, content: content, requestID: op.id)
        case let .edit(value): mark = try await server.editMark(value, content: content)
        case let .delete(value):
            do { try await server.deleteMark(value, content: content) }
            catch let error as ServerError where error.httpStatus == 404 && error.code == policy.deleteAlreadyApplied {}
            deletion = value
        case let .time(value, timezone):
            try await server.addReadingTime(value, timezone: timezone, content: content)
            time = value
        case let .status(value):
            try await server.setReadStatus(value, content: content)
            status = value
        }
        try require(server)
        var book = try state(id)
        guard book.operations.contains(where: { $0.id == op.id }) else { return }
        var confirmed = book.snapshot ?? Snapshot(progress: nil, records: ReaderDeviceRecords())
        if let progress {
            if (progress.updatedAt ?? 0) >= (confirmed.progress?.updatedAt ?? 0) {
                confirmed.progress = progress
            }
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
            if case let .create(temporary) = op.change {
                for i in book.operations.indices {
                    switch book.operations[i].change {
                    case .edit(var value) where value.id == temporary.id:
                        value.id = mark.id
                        book.operations[i].change = .edit(value)
                    case let .delete(id) where id == temporary.id:
                        book.operations[i].change = .delete(mark.id)
                    default: break
                    }
                }
            }
        }
        if let deletion { confirmed.records.marks.removeAll { $0.id == deletion } }
        if let time, !confirmed.records.sessions.contains(where: { $0.id == time.id }) { confirmed.records.sessions.insert(time, at: 0) }
        if let status { confirmed.records.status = status }
        book.snapshot = confirmed
        book.operations.removeAll { $0.id == op.id }
        try save(book)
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
        return ReadingPublication(title: download.book.title, input: url,
            content: .server(instance: account.instance, accountID: account.id, bookVersionID: download.book.id, revisionID: revision),
            readStatus: download.book.readStatus, usingDownload: offline, format: download.book.format)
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

    private func save(_ state: BookState) throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try JSONEncoder().encode(state).write(to: stateURL(state.bookID), options: .atomic)
        changeCount += 1
    }
}
