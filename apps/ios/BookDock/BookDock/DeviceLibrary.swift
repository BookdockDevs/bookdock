import Foundation

enum DeviceLibrary {
    static func book(_ id: UUID) throws -> DeviceBook {
        let file = DeviceBook.directory(for: id).appendingPathComponent("book.json")
        return try JSONDecoder().decode(DeviceBook.self, from: Data(contentsOf: file))
    }

    static func editMetadata(_ id: UUID, title: String, authors: [String]) throws {
        var current = try book(id)
        guard current.deletedAt == nil, current.catalogRemoved != true else { throw CocoaError(.fileNoSuchFile) }
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else { throw PublicationError.invalid }
        current.title = name
        current.authors = authors.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        try save(current)
    }

    static func trash(_ id: UUID, now: Date = .now) throws {
        var current = try book(id)
        guard current.catalogRemoved != true, current.deletedAt == nil else { throw CocoaError(.fileNoSuchFile) }
        current.deletedAt = Int(now.timeIntervalSince1970 * 1_000)
        try save(current)
    }

    static func restore(_ id: UUID) throws {
        var current = try book(id)
        guard current.catalogRemoved != true, current.deletedAt != nil else { throw CocoaError(.fileNoSuchFile) }
        current.deletedAt = nil
        try save(current)
    }

    static func purge(_ id: UUID, deleteReadingData: Bool = false) throws {
        var current = try book(id)
        guard current.deletedAt != nil || current.catalogRemoved == true else { throw CocoaError(.fileWriteNoPermission) }
        current.catalogRemoved = true
        current.deletedAt = nil
        current.removeReadingData = current.removeReadingData == true || deleteReadingData
        current.purgePending = true
        try save(current)
        try finishPurge(current)
    }

    static func maintainTrash(now: Date = .now) throws -> [DeviceBook] {
        let cutoff = Int(now.timeIntervalSince1970 * 1_000) - 30 * 86_400_000
        for entry in try DeviceBook.list(deleted: true, includeRemoved: true) {
            if entry.purgePending == true { try finishPurge(entry) }
            else if let deletedAt = entry.deletedAt, deletedAt <= cutoff { try purge(entry.id) }
        }
        return try DeviceBook.list(deleted: true)
    }

    private static func finishPurge(_ book: DeviceBook) throws {
        let fm = FileManager.default
        for name in ["book.epub", "original.txt", "normalized.txt", "txt.json"] {
            let file = book.directory.appendingPathComponent(name)
            if fm.fileExists(atPath: file.path) { try fm.removeItem(at: file) }
        }
        try DeviceCatalogStore().removeMembership(book.id)
        UserDefaults.standard.removeObject(forKey: book.content.positionKey)
        UserDefaults.standard.removeObject(forKey: book.content.bookKey + ".appearance")
        UserDefaults.standard.removeObject(forKey: book.content.bookKey + ".deviceSettings")
        if book.removeReadingData == true {
            try DeviceReadingRecords(content: book.content).remove()
            try fm.removeItem(at: book.directory)
        } else {
            var archived = book
            archived.purgePending = nil
            try save(archived)
        }
    }

    static func storageBytes(in directory: URL) throws -> Int64 {
        guard FileManager.default.fileExists(atPath: directory.path) else { return 0 }
        var scanError: (any Error)?
        let files = FileManager.default.enumerator(at: directory, includingPropertiesForKeys: [.isRegularFileKey, .fileSizeKey],
            options: [.skipsHiddenFiles], errorHandler: { _, error in scanError = error; return false })
        var size: Int64 = 0
        while let file = files?.nextObject() as? URL {
            let values = try file.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey])
            if values.isRegularFile == true { size += Int64(values.fileSize ?? 0) }
        }
        if let scanError { throw scanError }
        return size
    }

    private static func save(_ book: DeviceBook) throws {
        try JSONEncoder().encode(book).write(to: book.directory.appendingPathComponent("book.json"), options: .atomic)
    }
}
