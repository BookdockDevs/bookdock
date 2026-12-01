import Foundation

nonisolated struct IncomingBookImport: Identifiable {
    let id: UUID
    let file: URL

    static var directory: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("IncomingBooks", isDirectory: true)
    }

    @discardableResult
    static func receive(_ file: URL) throws -> URL {
        try BookDockShareInbox.stage(file, in: directory)
    }

    static func list() throws -> [Self] {
        let roots = [directory, BookDockShareInbox.sharedDirectory].compactMap { $0 }
        let folders = try roots.flatMap { root in
            guard FileManager.default.fileExists(atPath: root.path) else { return [URL]() }
            return try FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: [.creationDateKey], options: [.skipsHiddenFiles])
        }
        return try folders.sorted { lhs, rhs in
            let l = (try? lhs.resourceValues(forKeys: [.creationDateKey]).creationDate) ?? .distantPast
            let r = (try? rhs.resourceValues(forKeys: [.creationDateKey]).creationDate) ?? .distantPast
            return l == r ? lhs.lastPathComponent < rhs.lastPathComponent : l < r
        }.compactMap { folder in
            guard let id = UUID(uuidString: folder.lastPathComponent) else { return nil }
            let files = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil, options: [.skipsHiddenFiles])
            guard let file = files.first, files.count == 1 else { return nil }
            return Self(id: id, file: file)
        }
    }

    func remove() throws { try FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
}
