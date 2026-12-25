import Foundation

/// Disk-backed local snapshot of the Archive home's server-side data, strictly
/// isolated by instance URL and account ID so cold start can render the last
/// known archive immediately and revalidate silently in the background.
struct ArchiveHomeSnapshot: Codable {
    static let currentSchemaVersion = 1

    let schemaVersion: Int
    let savedAt: Date
    var recentBooks: [ServerBook]
    var readingSummary: BookDockServer.ReadingSummary?
    var archiveBooks: [BookDockServer.ServerArchiveBook]
    var remoteDaily: [BookDockServer.ReadingDailyItem]
    var dailyWeek: String?
    var yearFinishedBooks: Int?
    var yearFinishedBooksYear: String?

    init(
        savedAt: Date = .now,
        recentBooks: [ServerBook],
        readingSummary: BookDockServer.ReadingSummary?,
        archiveBooks: [BookDockServer.ServerArchiveBook],
        remoteDaily: [BookDockServer.ReadingDailyItem],
        dailyWeek: String?,
        yearFinishedBooks: Int? = nil,
        yearFinishedBooksYear: String? = nil
    ) {
        self.schemaVersion = Self.currentSchemaVersion
        self.savedAt = savedAt
        self.recentBooks = recentBooks
        self.readingSummary = readingSummary
        self.archiveBooks = archiveBooks
        self.remoteDaily = remoteDaily
        self.dailyWeek = dailyWeek
        self.yearFinishedBooks = yearFinishedBooks
        self.yearFinishedBooksYear = yearFinishedBooksYear
    }
}

final class ArchiveSnapshotCache: @unchecked Sendable {
    static let shared = ArchiveSnapshotCache(
        directory: .applicationSupportDirectory.appending(component: "BookDock/Archive")
    )

    private let directory: URL
    private let lock = NSLock()
    private var memory: [String: ArchiveHomeSnapshot] = [:]

    init(directory: URL) {
        self.directory = directory
    }

    private func key(for account: ServerAccount) -> String {
        ReadingContent.hash([account.instance.absoluteString, account.id])
    }

    private func fileURL(for key: String) -> URL {
        directory.appending(component: key + ".json")
    }

    func load(for account: ServerAccount) -> ArchiveHomeSnapshot? {
        let k = key(for: account)
        lock.lock()
        if let cached = memory[k] {
            lock.unlock()
            return cached
        }
        lock.unlock()

        let url = fileURL(for: k)
        guard FileManager.default.fileExists(atPath: url.path),
              let data = try? Data(contentsOf: url),
              let snapshot = try? JSONDecoder().decode(ArchiveHomeSnapshot.self, from: data),
              snapshot.schemaVersion == ArchiveHomeSnapshot.currentSchemaVersion else {
            return nil
        }

        lock.lock()
        memory[k] = snapshot
        lock.unlock()
        return snapshot
    }

    func save(_ snapshot: ArchiveHomeSnapshot, for account: ServerAccount) {
        let k = key(for: account)
        lock.lock()
        memory[k] = snapshot
        lock.unlock()

        let url = fileURL(for: k)
        guard let data = try? JSONEncoder().encode(snapshot) else { return }
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try data.write(to: url, options: .atomic)
        } catch {
            // Disk snapshot write is best-effort; in-memory state remains authoritative.
        }
    }

    func clear(for account: ServerAccount) {
        let k = key(for: account)
        lock.lock()
        memory.removeValue(forKey: k)
        lock.unlock()
        try? FileManager.default.removeItem(at: fileURL(for: k))
    }
}
