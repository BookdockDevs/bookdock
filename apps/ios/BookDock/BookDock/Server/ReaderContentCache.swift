import Foundation

actor ReaderContentCache {
    static let shared = ReaderContentCache()

    struct Record: Sendable {
        let book: Data
        let manifest: Data
        let manifestMetadata: ServerPublicationManifest.Metadata
        let revision: String
    }

    private nonisolated struct ManifestEnvelope: Decodable {
        let data: ServerPublicationManifest.Metadata
    }

    struct Listing: Sendable {
        let book: Data
        let bytes: Int64
    }

    private struct Metadata: Codable, Sendable {
        let book: Data
        let revision: String
    }

    private let root = URL.applicationSupportDirectory.appending(component: "BookDock/ReaderContent-v1")
    private var generations: [URL: UUID] = [:]
    private var pinned: Set<URL> = []

    func open(scope: String, book: String) -> Record? {
        let directory = directory(scope: scope, book: book)
        guard let metadata = metadata(in: directory),
              let manifest = try? Data(contentsOf: directory.appending(component: "manifest.json")),
              let files = try? FileManager.default.contentsOfDirectory(atPath: directory.path),
              files.contains(where: { $0.hasSuffix(".entry") || $0.contains(".media.") }),
              !Task.isCancelled,
              let decoded = try? JSONDecoder().decode(ManifestEnvelope.self, from: manifest) else { return nil }
        return Record(book: metadata.book, manifest: manifest, manifestMetadata: decoded.data, revision: metadata.revision)
    }

    func generation(scope: String, book: String) -> UUID {
        let directory = directory(scope: scope, book: book)
        if let generation = generations[directory] { return generation }
        let generation = UUID()
        generations[directory] = generation
        return generation
    }

    func prepare(scope: String, book: String, revision: String, metadata bookData: Data, manifest: Data,
                 generation: UUID) {
        let directory = directory(scope: scope, book: book)
        guard !Task.isCancelled, !pinned.contains(directory), generations[directory] == generation else { return }
        do {
            if let previous = metadata(in: directory), previous.revision != revision {
                try FileManager.default.removeItem(at: directory)
            }
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            var root = root
            var flags = URLResourceValues()
            flags.isExcludedFromBackup = true
            try? root.setResourceValues(flags)
            let manifestURL = directory.appending(component: "manifest.json")
            if !FileManager.default.fileExists(atPath: manifestURL.path) {
                try manifest.write(to: manifestURL, options: .atomic)
            }
            let metadata = try JSONEncoder().encode(Metadata(book: bookData, revision: revision))
            try metadata.write(to: directory.appending(component: "book.json"), options: .atomic)
        } catch {
            // A cache write cannot prevent reading a validated network response.
        }
    }

    func entry(scope: String, book: String, revision: String, key: String, generation: UUID) -> (Data, String)? {
        let directory = directory(scope: scope, book: book)
        guard generations[directory] == generation, metadata(in: directory)?.revision == revision,
              let data = try? Data(contentsOf: directory.appending(component: key + ".entry")),
              let separator = data.firstIndex(of: 10), separator < 256,
              let mime = String(data: data[..<separator], encoding: .utf8) else { return nil }
        try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: directory.path)
        return (Data(data[(separator + 1)...]), mime)
    }

    func hasSpace(for bytes: Int) -> Bool {
        let available = try? URL.applicationSupportDirectory.resourceValues(forKeys: [.volumeAvailableCapacityKey]).volumeAvailableCapacity
        return available.map { $0 >= bytes + 64 * 1024 * 1024 } ?? true
    }

    func storeEntry(scope: String, book: String, revision: String, key: String, data: Data, mime: String,
                    generation: UUID) {
        let directory = directory(scope: scope, book: book)
        guard !Task.isCancelled, !pinned.contains(directory), generations[directory] == generation,
              metadata(in: directory)?.revision == revision else { return }
        if !hasSpace(for: data.count) {
            let siblings = (try? FileManager.default.contentsOfDirectory(
                at: directory.deletingLastPathComponent(), includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
            let oldest = siblings.filter { $0 != directory }.min {
                let first = try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate
                let second = try? $1.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate
                return (first ?? .distantPast) < (second ?? .distantPast)
            }
            if let oldest {
                generations[oldest] = UUID()
                try? FileManager.default.removeItem(at: oldest)
            }
            return
        }
        var payload = Data((mime + "\n").utf8)
        payload.append(data)
        try? payload.write(to: directory.appending(component: key + ".entry"), options: .atomic)
    }

    func mediaURL(scope: String, book: String, revision: String, key: String, ext: String) -> URL? {
        let directory = directory(scope: scope, book: book)
        guard metadata(in: directory)?.revision == revision else { return nil }
        let safeExt = ext.filter { $0.isLetter || $0.isNumber }.lowercased()
        let file = directory.appending(component: "\(key).media.\(safeExt.isEmpty ? "mp3" : safeExt)")
        guard FileManager.default.fileExists(atPath: file.path),
              let size = try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize, size > 0 else {
            return nil
        }
        try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: directory.path)
        return file
    }

    func storeMedia(scope: String, book: String, revision: String, key: String, ext: String, from tempURL: URL) {
        let directory = directory(scope: scope, book: book)
        guard !Task.isCancelled, !pinned.contains(directory),
              metadata(in: directory)?.revision == revision,
              let size = try? tempURL.resourceValues(forKeys: [.fileSizeKey]).fileSize, size > 0 else {
            try? FileManager.default.removeItem(at: tempURL)
            return
        }
        if !hasSpace(for: size) {
            try? FileManager.default.removeItem(at: tempURL)
            return
        }
        let safeExt = ext.filter { $0.isLetter || $0.isNumber }.lowercased()
        let target = directory.appending(component: "\(key).media.\(safeExt.isEmpty ? "mp3" : safeExt)")
        do {
            if FileManager.default.fileExists(atPath: target.path) {
                try FileManager.default.removeItem(at: target)
            }
            try FileManager.default.moveItem(at: tempURL, to: target)
            try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: directory.path)
        } catch {
            try? FileManager.default.removeItem(at: tempURL)
        }
    }

    func remove(scope: String, book: String, fullDownload: Bool = false) throws {
        let directory = directory(scope: scope, book: book)
        generations[directory] = UUID()
        if fullDownload { pinned.insert(directory) } else { pinned.remove(directory) }
        if FileManager.default.fileExists(atPath: directory.path) {
            try FileManager.default.removeItem(at: directory)
        }
    }

    func listings(scope: String) -> [Listing] {
        let directories = (try? FileManager.default.contentsOfDirectory(
            at: root.appending(component: scope), includingPropertiesForKeys: nil)) ?? []
        return directories.compactMap { directory in
            guard let metadata = metadata(in: directory),
                  let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.fileSizeKey]),
                  files.contains(where: { $0.pathExtension == "entry" || $0.lastPathComponent.contains(".media.") }) else { return nil }
            let bytes = files.reduce(into: Int64(0)) { total, file in
                total += Int64((try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
            }
            return Listing(book: metadata.book, bytes: bytes)
        }
    }

    private func directory(scope: String, book: String) -> URL {
        root.appending(component: scope).appending(component: book)
    }

    private func metadata(in directory: URL) -> Metadata? {
        guard let data = try? Data(contentsOf: directory.appending(component: "book.json")) else { return nil }
        return try? JSONDecoder().decode(Metadata.self, from: data)
    }
}
