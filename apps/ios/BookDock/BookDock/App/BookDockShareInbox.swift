import Foundation

nonisolated enum BookDockShareInbox {
    static var sharedDirectory: URL? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "BookDockAppGroup") as? String,
              !group.isEmpty else { return nil }
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?
            .appendingPathComponent("IncomingBooks", isDirectory: true)
    }

    static let maxBytes = 512 * 1024 * 1024

    @discardableResult
    static func stage(_ file: URL, named originalName: String? = nil, in directory: URL) throws -> URL {
        let name = originalName.map { URL(fileURLWithPath: $0).lastPathComponent } ?? file.lastPathComponent
        let ext = URL(fileURLWithPath: name).pathExtension.lowercased()
        guard file.isFileURL, ["epub", "txt"].contains(ext) else { throw CocoaError(.fileReadUnsupportedScheme) }
        let accessing = file.startAccessingSecurityScopedResource()
        defer { if accessing { file.stopAccessingSecurityScopedResource() } }
        let id = UUID()
        let pending = directory.appendingPathComponent(".incoming-\(id.uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: pending, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: pending) }
        var accessError: NSError?
        var copyError: (any Error)?
        NSFileCoordinator().coordinate(readingItemAt: file, options: .withoutChanges, error: &accessError) { readable in
            do {
                let attributes = try readable.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey])
                guard attributes.isRegularFile == true, let size = attributes.fileSize, (1...maxBytes).contains(size) else {
                    throw CocoaError(.fileReadTooLarge)
                }
                try FileManager.default.copyItem(at: readable, to: pending.appendingPathComponent(name))
            } catch { copyError = error }
        }
        if let accessError { throw accessError }
        if let copyError { throw copyError }
        let destination = directory.appendingPathComponent(id.uuidString, isDirectory: true)
        try FileManager.default.moveItem(at: pending, to: destination)
        return destination.appendingPathComponent(name)
    }
}
