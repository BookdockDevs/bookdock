import CryptoKit
import Foundation

nonisolated struct DeviceBook: Codable, Identifiable {
    let id: UUID
    var title: String
    let fileName: String
    let format: String
    var createdAt: Int? = nil
    var deletedAt: Int? = nil
    var trashExpiresAt: Int? = nil
    var authors: [String]? = nil
    var fileMetadata: DeviceBookMetadata? = nil
    var editedMetadata: DeviceBookMetadata? = nil
    var catalogRemoved: Bool? = nil
    var removeReadingData: Bool? = nil
    var purgePending: Bool? = nil
    var lastReadAt: Int? = nil
    var readFraction: Double? = nil
    var size: Int? = nil
    var pinned: Bool? = nil
    var hidden: Bool? = nil
    var coverPaletteId: String? = nil
    var contentRevision: String? = nil

    var directory: URL { Self.directory(for: id) }
    var displayAuthor: String? {
        let list = (authors ?? editedMetadata?.authors ?? fileMetadata?.authors ?? [])
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        return list.isEmpty ? nil : list.joined(separator: " / ")
    }
    static func directory(for id: UUID) -> URL { DeviceVaultDatabase.shared.bookDirectory(for: id) }
    var content: ReadingContent { .device(bookID: id, revisionID: contentRevision ?? "initial") }
    var activePublicationDirectory: URL {
        guard let revision = contentRevision else { return directory }
        return directory.appending(component: "editions", directoryHint: .isDirectory).appending(component: revision, directoryHint: .isDirectory)
    }

    static var library: URL { DeviceVaultDatabase.shared.library }

    static func list(deleted: Bool = false, includeRemoved: Bool = false, database: DeviceVaultDatabase = .shared) throws -> [Self] {
        try database.books(deleted: deleted, includeRemoved: includeRemoved)
            .map { book in
                var book = book
                if book.catalogRemoved != true, book.size == nil {
                    let original = book.format == "txt" ? "original.txt" : "book.epub"
                    book.size = try? database.bookDirectory(for: book.id).appending(component: original)
                        .resourceValues(forKeys: [.fileSizeKey]).fileSize
                }
                return book
            }
            .sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
    }
    var effectiveMetadata: DeviceBookMetadata {
        editedMetadata ?? fileMetadata ?? DeviceBookMetadata()
    }
}

nonisolated struct DeviceBookMetadata: Codable, Equatable, Hashable {
    var wordCount: Int? = nil
    var title: String? = nil
    var authors: [String]? = nil
    var description: String? = nil
    var publisher: String? = nil
    var published: String? = nil
    var language: String? = nil
    var isbn: String? = nil
    var subjects: [String]? = nil
    var series: String? = nil
    var seriesIndex: Double? = nil
}

nonisolated enum ReadingContent {
    case device(bookID: UUID, revisionID: String)
    case server(instance: URL, accountID: String, bookVersionID: String, revisionID: String)

    var revisionID: String {
        switch self {
        case let .device(_, revision), let .server(_, _, _, revision): return revision
        }
    }

    var bookKey: String {
        switch self {
        case let .device(bookID, _):
            return "reader.device.\(bookID.uuidString)"
        case let .server(instance, accountID, bookVersionID, _):
            return Self.serverBookKey(instance: instance, accountID: accountID, bookVersionID: bookVersionID)
        }
    }

    static func serverBookKey(instance: URL, accountID: String, bookVersionID: String) -> String {
        "reader.server.\(Self.hash([instance.absoluteString, accountID, bookVersionID]))"
    }

    var positionKey: String {
        switch self {
        case let .device(bookID, revisionID):
            return "reader.device.\(bookID.uuidString).\(revisionID)"
        case let .server(instance, accountID, bookVersionID, revisionID):
            let parts = [instance.absoluteString, accountID, bookVersionID, revisionID]
            return "reader.server.\(Self.hash(parts))"
        }
    }

    static func hash(_ parts: [String]) -> String {
        let identity = (try? JSONEncoder().encode(parts)) ?? Data()
        return SHA256.hash(data: identity).map { String(format: "%02x", $0) }.joined()
    }
}

nonisolated struct ReadingPublication: Identifiable {
    static let maxFileSize = BookDockShareInbox.maxBytes
    let id = UUID()
    let title: String
    var author: String? = nil
    var input: URL? = nil
    let content: ReadingContent
    var positionKey: String { content.positionKey }
    var searchHistoryKey: String { "\(content.bookKey).searchHistory" }
    var conversion: DeviceBook? = nil
    var temporaryDirectory: URL? = nil
    var readStatus: ReaderReadStatus? = nil
    var usingDownload = false
    var normalizeTitle = true
    var format = "epub"
    var coverKey: String? = nil
    var manifest: ServerPublicationManifest? = nil
    var cacheGeneration: UUID? = nil
    var refreshOpeningProgress = false
    var revalidateOpeningAccess = false
    var tocRule: DeviceTocSelection? = nil
    var replacements: [ReaderReplacementRule] = []
    var startAnchor: String? = nil
    var ideaLibraryID: String? = nil
    var ideaListingID: String? = nil
    var conversionOnly = false
    var wordCountOnly = false

}

nonisolated struct ServerPublicationManifest: Sendable {
    struct Metadata: Decodable {
        let formatVersion: Int
        let bookId: String
        let revisionId: String
        let size: Int
        let entries: [Entry]
    }

    struct Entry: Decodable, Sendable {
        let path: String
        let size: Int
        let mediaType: String

        static let entryLimit = 32 * 1024 * 1024

        var isMedia: Bool {
            let type = mediaType.lowercased()
            return type.hasPrefix("audio/") || type.hasPrefix("video/")
        }
    }

    let data: Data
    let entries: [Entry]
    let size: Int
}

nonisolated struct DevicePublicationImport {
    static let coverStagingName = "embedded-cover"

    let book: DeviceBook
    let directory: URL
    let input: URL
    var tocRule: DeviceTocSelection? = nil
    var conversionOnly = false
    var wordCountOnly = false

    func validationPublication(normalizeTitle: Bool) -> ReadingPublication {
        ReadingPublication(title: book.title, author: book.displayAuthor, input: input, content: book.content,
                           conversion: book.format == "txt" ? book : nil, normalizeTitle: normalizeTitle, format: book.format,
                           tocRule: tocRule, conversionOnly: conversionOnly, wordCountOnly: wordCountOnly)
    }

    @MainActor static func importFile(_ file: URL, normalizeTitle: Bool = true, tocRule: DeviceTocSelection? = nil) async throws -> ReadingPublication {
        var staged = try await Task.detached(priority: .userInitiated) { try stage(file) }.value
        staged.tocRule = tocRule
        defer { try? FileManager.default.removeItem(at: staged.directory) }
        let metadata = try await PublicationReader.validateImport(staged, normalizeTitle: normalizeTitle)
        try Task.checkCancellation()
        if staged.book.format == "epub" {
            let directory = staged.directory
            try await Task.detached(priority: .userInitiated) {
                let source = directory.appending(component: coverStagingName)
                guard FileManager.default.fileExists(atPath: source.path) else { return }
                if let jpeg = try DeviceLibrary.coverJPEG(from: source) {
                    try jpeg.write(to: directory.appending(component: "cover.jpg"), options: .atomic)
                }
                try FileManager.default.removeItem(at: source)
            }.value
            try Task.checkCancellation()
        }
        let publication = try staged.commit(metadata: metadata)
        if staged.book.format == "epub", let book = try? DeviceLibrary.book(staged.book.id) {
            Task(priority: .utility) { _ = await DeviceReadingStatistics.cacheEpubWordCount(book) }
        }
        return publication
    }

    static func stage(_ file: URL) throws -> Self {
        let accessing = file.startAccessingSecurityScopedResource()
        defer { if accessing { file.stopAccessingSecurityScopedResource() } }
        let format = file.pathExtension.lowercased()
        guard ["epub", "txt"].contains(format) else { throw PublicationError.unsupported }
        let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size > 0, size <= (format == "txt" ? 64 * 1024 * 1024 : ReadingPublication.maxFileSize) else {
            throw PublicationError.size
        }
        let book = DeviceBook(id: UUID(), title: file.deletingPathExtension().lastPathComponent,
                              fileName: file.lastPathComponent, format: format,
                              createdAt: Int(Date().timeIntervalSince1970 * 1000), size: size)
        try FileManager.default.createDirectory(at: DeviceBook.library, withIntermediateDirectories: true)
        let stage = DeviceVaultDatabase.shared.stagingDirectory(for: book.id)
        try FileManager.default.createDirectory(at: stage, withIntermediateDirectories: false)
        let input = stage.appendingPathComponent(format == "txt" ? "original.txt" : "book.epub")
        do {
            try FileManager.default.copyItem(at: file, to: input)
        } catch {
            try? FileManager.default.removeItem(at: stage)
            throw error
        }
        return Self(book: book, directory: stage, input: input)
    }

    func commit(metadata: DeviceBookMetadata) throws -> ReadingPublication {
        let names = book.format == "txt" ? ["book.epub", "normalized.txt", "txt.json"] : ["book.epub"]
        for name in names {
            let file = directory.appendingPathComponent(name)
            guard (try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0) > 0 else { throw PublicationError.invalid }
        }
        var prepared = book
        prepared.title = metadata.title ?? book.title
        prepared.authors = metadata.authors
        prepared.fileMetadata = metadata
        try DeviceVaultDatabase.shared.publish(prepared, stagedAt: directory)
        return ReadingPublication(title: prepared.title, author: prepared.displayAuthor, input: prepared.directory.appendingPathComponent("book.epub"), content: prepared.content, format: prepared.format)
    }
}

nonisolated enum PublicationError: LocalizedError {
    case unsupported, size, invalid, revision

    var errorDescription: String? {
        switch self {
        case .unsupported: return bookDockText("请选择 EPUB 或 TXT 文件。")
        case .size: return bookDockText("文件为空或超出大小限制。")
        case .invalid: return bookDockText("无法打开此出版物。")
        case .revision: return bookDockText("服务器未提供正文修订版。")
        }
    }
}
