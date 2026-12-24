import Foundation
import ImageIO
import UniformTypeIdentifiers

enum DeviceLibrary {
    static let coverDidChange = Notification.Name("DeviceLibrary.coverDidChange")
    nonisolated static let maxCoverBytes = 20 * 1024 * 1024

    nonisolated static func book(_ id: UUID, database: DeviceVaultDatabase = .shared) throws -> DeviceBook {
        try database.book(id)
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

    static func editFullMetadata(_ id: UUID, title: String, authors: [String], metadata: DeviceBookMetadata,
                                 cover: BookCoverChange = .unchanged, coverPaletteId: String?? = nil,
                                 updateMembership: () throws -> Void) throws {
        var current = try book(id)
        guard current.deletedAt == nil, current.catalogRemoved != true else { throw CocoaError(.fileNoSuchFile) }
        let original = current
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else { throw PublicationError.invalid }
        let normalizedAuthors = authors.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        func clean(_ value: String?) -> String? {
            let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return trimmed.isEmpty ? nil : trimmed
        }
        let normalizedSubjects = metadata.subjects?
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        current.title = name
        current.authors = normalizedAuthors
        if let coverPaletteId {
            current.coverPaletteId = coverPaletteId
        }
        current.editedMetadata = DeviceBookMetadata(
            title: name,
            authors: normalizedAuthors.isEmpty ? nil : normalizedAuthors,
            description: clean(metadata.description),
            publisher: clean(metadata.publisher),
            published: clean(metadata.published),
            language: clean(metadata.language),
            isbn: clean(metadata.isbn),
            subjects: (normalizedSubjects?.isEmpty == false) ? normalizedSubjects : nil,
            series: clean(metadata.series),
            seriesIndex: clean(metadata.series) != nil ? metadata.seriesIndex : nil
        )
        let coverFile = current.directory.appending(component: "cover.jpg")
        let previousCover: Data?
        switch cover {
        case .unchanged: previousCover = nil
        case .set, .remove: previousCover = try coverData(id)
        }
        try save(current)
        do {
            switch cover {
            case .unchanged: break
            case .set(let url): try setCover(id, image: url)
            case .remove: try setCover(id, image: nil)
            }
            try updateMembership()
        } catch {
            try save(original)
            switch cover {
            case .unchanged: break
            case .set, .remove:
                if let previousCover { try previousCover.write(to: coverFile, options: .atomic) }
                else if FileManager.default.fileExists(atPath: coverFile.path) {
                    try FileManager.default.removeItem(at: coverFile)
                }
            }
            throw error
        }
    }

    @discardableResult
    static func trash(_ id: UUID, retentionDays: Int = 30, deleteReadingData: Bool = false, now: Date = .now) throws -> Int {
        var current = try book(id)
        guard current.catalogRemoved != true, current.deletedAt == nil else { throw CocoaError(.fileNoSuchFile) }
        let timestamp = Int(now.timeIntervalSince1970 * 1_000)
        current.deletedAt = timestamp
        current.trashExpiresAt = retentionDays > 0 ? timestamp + retentionDays * 86_400_000 : nil
        current.removeReadingData = deleteReadingData
        try save(current)
        return timestamp
    }

    static func restore(_ id: UUID, expectedDeletedAt: Int? = nil) throws {
        var current = try book(id)
        guard current.catalogRemoved != true, current.deletedAt != nil else { throw CocoaError(.fileNoSuchFile) }
        if let expectedDeletedAt, current.deletedAt != expectedDeletedAt { throw ReaderServiceError.unavailable }
        current.deletedAt = nil
        current.trashExpiresAt = nil
        current.removeReadingData = false
        try save(current)
    }

    static func purge(_ id: UUID, deleteReadingData: Bool = false, expectedDeletedAt: Int? = nil) throws {
        var current = try book(id)
        guard current.deletedAt != nil || current.catalogRemoved == true else { throw CocoaError(.fileWriteNoPermission) }
        if let expectedDeletedAt, current.deletedAt != expectedDeletedAt { throw ReaderServiceError.unavailable }
        current.catalogRemoved = true
        current.deletedAt = nil
        current.trashExpiresAt = nil
        current.removeReadingData = current.removeReadingData == true || deleteReadingData
        current.purgePending = true
        try save(current)
        try finishPurge(current)
    }

    static func maintainTrash(now: Date = .now) throws -> [DeviceBook] {
        let timestamp = Int(now.timeIntervalSince1970 * 1_000)
        for entry in try DeviceBook.list(deleted: true, includeRemoved: true) {
            if entry.purgePending == true { try finishPurge(entry) }
            else if let expiresAt = entry.trashExpiresAt, expiresAt <= timestamp { try purge(entry.id) }
        }
        return try DeviceBook.list(deleted: true)
    }

    static func updateVisibility(_ id: UUID, pinned: Bool?, hidden: Bool?) throws {
        var current = try book(id)
        guard current.deletedAt == nil, current.catalogRemoved != true else { throw CocoaError(.fileNoSuchFile) }
        if let pinned { current.pinned = pinned }
        if let hidden { current.hidden = hidden }
        try save(current)
    }

    static func restoreOriginalMetadata(_ id: UUID) throws {
        var current = try book(id)
        guard current.deletedAt == nil, current.catalogRemoved != true else { throw CocoaError(.fileNoSuchFile) }
        current.title = current.fileMetadata?.title ?? (current.fileName as NSString).deletingPathExtension
        current.authors = current.fileMetadata?.authors
        current.editedMetadata = nil
        try save(current)
    }

    nonisolated static func coverData(_ id: UUID, archive: Bool = false) throws -> Data? {
        let current = try book(id)
        guard archive ? current.removeReadingData != true : current.catalogRemoved != true else { return nil }
        let file = current.directory.appending(component: "cover.jpg")
        do { return try Data(contentsOf: file) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile { return nil }
    }

    static func setCover(_ id: UUID, image: URL?) throws {
        let current = try book(id)
        guard current.deletedAt == nil, current.catalogRemoved != true else { throw CocoaError(.fileNoSuchFile) }
        let target = current.directory.appending(component: "cover.jpg")
        guard let image else {
            if FileManager.default.fileExists(atPath: target.path) {
                try FileManager.default.removeItem(at: target)
                NotificationCenter.default.post(name: coverDidChange, object: id)
            }
            return
        }
        let access = image.startAccessingSecurityScopedResource()
        defer { if access { image.stopAccessingSecurityScopedResource() } }
        guard let bytes = try coverJPEG(from: image) else { throw PublicationError.invalid }
        try bytes.write(to: target, options: .atomic)
        NotificationCenter.default.post(name: coverDidChange, object: id)
    }

    nonisolated static func coverJPEG(from image: URL) throws -> Data? {
        let size = try image.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size > 0 && size <= maxCoverBytes,
              let source = CGImageSourceCreateWithURL(image as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary),
              let raster = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: 1600
              ] as CFDictionary) else { return nil }
        let bytes = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(bytes, UTType.jpeg.identifier as CFString, 1, nil) else {
            throw PublicationError.invalid
        }
        CGImageDestinationAddImage(destination, raster, [kCGImageDestinationLossyCompressionQuality: 0.86] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { throw PublicationError.invalid }
        return bytes as Data
    }

    private static func finishPurge(_ book: DeviceBook) throws {
        let fm = FileManager.default
        for name in ["book.epub", "original.txt", "normalized.txt", "txt.json"] {
            let file = book.directory.appendingPathComponent(name)
            if fm.fileExists(atPath: file.path) { try fm.removeItem(at: file) }
        }
        let editions = book.directory.appendingPathComponent("editions")
        if fm.fileExists(atPath: editions.path) { try fm.removeItem(at: editions) }
        try DeviceCatalogStore().removeMembership(book.id)
        UserDefaults.standard.removeObject(forKey: book.content.positionKey)
        UserDefaults.standard.removeObject(forKey: book.content.bookKey + ".appearance")
        UserDefaults.standard.removeObject(forKey: book.content.bookKey + ".deviceSettings")
        if book.removeReadingData == true {
            try DeviceReadingRecords(content: book.content).remove()
            if fm.fileExists(atPath: book.directory.path) { try fm.removeItem(at: book.directory) }
            try DeviceVaultDatabase.shared.removeBook(book.id)
        } else {
            var archived = book
            archived.purgePending = nil
            try save(archived)
        }
    }

    nonisolated static func storageBytes(in directory: URL) throws -> Int64 {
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

    static func save(_ book: DeviceBook, database: DeviceVaultDatabase = .shared) throws {
        try database.updateBook(book)
    }
}
