import Compression
import Foundation
import JavaScriptCore
import zlib

nonisolated enum BookExportError: LocalizedError {
    case unavailable
    case formatUnsupported
    case rulesUnavailable
    case exportTooLarge
    case engineUnavailable
    case cancelled

    var errorDescription: String? {
        switch self {
        case .unavailable: return bookDockText("书籍文件当前不可用。")
        case .formatUnsupported: return bookDockText("暂不支持导出此格式。")
        case .rulesUnavailable: return bookDockText("无法加载替换规则，请稍后重试。")
        case .exportTooLarge: return bookDockText("导出的文本内容过大。")
        case .engineUnavailable: return bookDockText("本地导出服务当前不可用。")
        case .cancelled: return bookDockText("已取消导出。")
        }
    }
}

enum BookExportFormatChoice: String, Codable, CaseIterable, Identifiable, Sendable {
    case keep
    case epub
    case txt

    var id: String { rawValue }

    var label: String {
        switch self {
        case .keep: return bookDockText("保持原格式")
        case .epub: return "EPUB"
        case .txt: return "TXT"
        }
    }
}

struct BookExportChoice: Codable, Equatable, Sendable {
    var format: BookExportFormatChoice
    var edited: Bool

    static func load(owner: String, batch: Bool) -> BookExportChoice {
        let key = storageKey(owner: owner, batch: batch)
        if let data = UserDefaults.standard.data(forKey: key),
           let saved = try? JSONDecoder().decode(BookExportChoice.self, from: data) {
            if batch && saved.format == .keep {
                return saved
            }
            if saved.format == .epub || saved.format == .txt {
                return saved
            }
        }
        return BookExportChoice(format: batch ? .keep : .epub, edited: false)
    }

    func save(owner: String, batch: Bool) {
        let key = Self.storageKey(owner: owner, batch: batch)
        if let data = try? JSONEncoder().encode(self) {
            UserDefaults.standard.set(data, forKey: key)
        }
    }

    private static func storageKey(owner: String, batch: Bool) -> String {
        batch ? "bd-download-choice:batch:\(owner)" : "bd-download-choice:\(owner)"
    }
}

struct BookExportTarget: Identifiable, Sendable {
    let id: String
    let title: String
    let sourceFormat: String
    let versionLabel: String?
    let deviceBook: DeviceBook?
    let serverBook: ServerBook?

    var isDevice: Bool { deviceBook != nil }

    func readingContent(server: BookDockServer?) -> ReadingContent? {
        if let deviceBook { return deviceBook.content }
        if let serverBook, let server, let account = server.account {
            return .server(instance: server.baseURL, accountID: account.id, bookVersionID: serverBook.id, revisionID: serverBook.revisionId ?? "")
        }
        return nil
    }

    func effectiveFormat(for choice: BookExportFormatChoice) -> String {
        switch choice {
        case .keep: return sourceFormat.lowercased() == "txt" ? "txt" : "epub"
        case .epub: return "epub"
        case .txt: return "txt"
        }
    }

    init(item: LibraryBookItem, version: BookDockServer.CatalogPage.Version? = nil, versionLabel: String? = nil) {
        if let version, item.serverBook != nil {
            let resolvedServerBook = ServerBook(
                id: version.bookVersionId,
                title: version.effective?.title ?? item.title,
                format: version.format,
                revisionId: nil,
                size: version.size,
                author: version.effective?.author ?? item.author
            )
            self.id = "server:\(version.bookVersionId)"
            self.title = resolvedServerBook.title
            self.sourceFormat = version.format.lowercased()
            self.versionLabel = versionLabel
            self.deviceBook = nil
            self.serverBook = resolvedServerBook
        } else {
            self.id = item.id
            self.title = item.title
            self.sourceFormat = item.format.lowercased()
            self.versionLabel = versionLabel
            self.deviceBook = item.deviceBook
            self.serverBook = item.serverBook
        }
    }
}

enum BookExportProgress: Equatable, Sendable {
    case waiting
    case downloading(loaded: Int64, total: Int64?)
    case archiving(completed: Int, total: Int)
}

enum BookExportService {
    nonisolated private static let maxPlainTextCharacters = 24_000_000

    nonisolated static func safeDownloadFileName(_ value: String) -> String {
        let forbidden: Set<Character> = ["\\", "/", ":", "*", "?", "\"", "<", ">", "|"]
        var result = ""
        result.reserveCapacity(value.count)
        for char in value {
            let isControl = char.unicodeScalars.contains { $0.value < 0x20 }
            if isControl || forbidden.contains(char) {
                result.append("_")
            } else {
                result.append(char)
            }
        }
        while result.last == "." || result.last == " " {
            result.removeLast()
        }
        return result.isEmpty ? "book" : result
    }

    nonisolated static func uniqueArchiveName(_ filename: String, used: inout Set<String>) -> String {
        let safeName = safeDownloadFileName(filename)
        let ns = safeName as NSString
        let ext = ns.pathExtension
        let stem = ext.isEmpty ? safeName : ns.deletingPathExtension
        let suffix = ext.isEmpty ? "" : ".\(ext)"
        var candidate = safeName
        var index = 2
        while used.contains(candidate.lowercased()) {
            candidate = "\(stem) (\(index))\(suffix)"
            index += 1
        }
        used.insert(candidate.lowercased())
        return candidate
    }

    static func loadRules(for target: BookExportTarget, server: BookDockServer?) async throws -> [ReaderReplacementRule] {
        guard let content = target.readingContent(server: server) else { return [] }
        if target.isDevice {
            return try await ReadingRules.deviceReplacementsForExport(for: content, server: server)
        }
        guard let server else { throw ServerError.status(401) }
        return try await server.replacementRules(for: content)
    }

    static func hasActiveRules(_ rules: [ReaderReplacementRule]) -> Bool {
        rules.contains { $0.locationAvailable != false && $0.isEffectivelyEnabled }
    }

    static func prepareBookFile(
        target: BookExportTarget,
        targetFormat: String,
        edited: Bool,
        rules: [ReaderReplacementRule],
        server: BookDockServer?,
        onProgress: @escaping @Sendable (BookExportProgress) -> Void
    ) async throws -> CatalogFile {
        if let deviceBook = target.deviceBook {
            onProgress(.waiting)
            let rulesData = edited ? try JSONEncoder().encode(rules) : nil
            let worker = Task.detached(priority: .userInitiated) {
                try prepareLocalBookFile(
                    bookID: deviceBook.id,
                    title: target.title,
                    targetFormat: targetFormat,
                    edited: edited,
                    rulesData: rulesData
                )
            }
            let file = try await withTaskCancellationHandler {
                try await worker.value
            } onCancel: { worker.cancel() }
            if Task.isCancelled {
                cleanup(file)
                throw CancellationError()
            }
            let size = (try? file.url.resourceValues(forKeys: [.fileSizeKey]).fileSize).map(Int64.init) ?? 0
            onProgress(.downloading(loaded: size, total: size > 0 ? size : nil))
            return file
        }
        guard let serverBook = target.serverBook, let server else {
            throw ServerError.status(401)
        }
        return try await server.exportBookFile(
            book: serverBook,
            targetFormat: targetFormat,
            edited: edited,
            onProgress: onProgress
        )
    }

    static func createBooksArchive(
        files: [CatalogFile],
        onProgress: @escaping @Sendable (Int, Int) -> Void
    ) async throws -> CatalogFile {
        let worker = Task.detached(priority: .userInitiated) {
            var writer = ZipArchiveWriter()
            var used = Set<String>()
            for (index, file) in files.enumerated() {
                try Task.checkCancellation()
                let data = try Data(contentsOf: file.url, options: .mappedIfSafe)
                let name = uniqueArchiveName(file.filename, used: &used)
                let compress = !name.lowercased().hasSuffix(".epub")
                try writer.addEntry(name: name, data: data, compress: compress)
                onProgress(index + 1, files.count)
            }
            try Task.checkCancellation()
            let archiveData = try writer.finalize()
            let now = Date()
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "en_US_POSIX")
            formatter.dateFormat = "yyyyMMdd-HHmmss"
            let filename = "bookdock-books-\(formatter.string(from: now))-\(files.count)-books.zip"
            let dir = FileManager.default.temporaryDirectory.appendingPathComponent("bookdock-export-\(UUID().uuidString)", isDirectory: true)
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            let url = dir.appendingPathComponent(filename)
            do {
                try archiveData.write(to: url, options: .atomic)
                try Task.checkCancellation()
                return CatalogFile(url: url, filename: filename)
            } catch {
                try? FileManager.default.removeItem(at: dir)
                throw error
            }
        }
        return try await withTaskCancellationHandler {
            try await worker.value
        } onCancel: { worker.cancel() }
    }

    static func cleanup(_ file: CatalogFile) {
        let dir = file.url.deletingLastPathComponent()
        if dir.lastPathComponent.hasPrefix("bookdock-export-") {
            try? FileManager.default.removeItem(at: dir)
        } else {
            try? FileManager.default.removeItem(at: file.url)
        }
    }

    nonisolated private static func prepareLocalBookFile(
        bookID: UUID,
        title: String,
        targetFormat: String,
        edited: Bool,
        rulesData: Data?
    ) throws -> CatalogFile {
        let book = try DeviceLibrary.book(bookID)
        guard book.deletedAt == nil, book.catalogRemoved != true else {
            throw BookExportError.unavailable
        }
        let format = targetFormat.lowercased()
        guard format == "epub" || format == "txt" else {
            throw BookExportError.formatUnsupported
        }
        let filename = "\(safeDownloadFileName(title)).\(format)"
        let stageDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bookdock-export-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: stageDir, withIntermediateDirectories: true)
        let destination = stageDir.appendingPathComponent(filename)

        do {
            let sourceFormat = book.format.lowercased()
            let rulesJSON = rulesData.map { String(decoding: $0, as: UTF8.self) } ?? "[]"

            if sourceFormat == "txt" && format == "txt" && !edited {
                let normalized = book.activePublicationDirectory.appending(component: "normalized.txt")
                let fallback = book.directory.appending(component: "original.txt")
                let source = FileManager.default.fileExists(atPath: normalized.path) ? normalized : fallback
                guard FileManager.default.fileExists(atPath: source.path) else { throw BookExportError.unavailable }
                try FileManager.default.copyItem(at: source, to: destination)
                return CatalogFile(url: destination, filename: filename)
            }

            if sourceFormat == "epub" && format == "epub" {
                let source = book.activePublicationDirectory.appending(component: "book.epub")
                guard FileManager.default.fileExists(atPath: source.path) else { throw BookExportError.unavailable }
                try FileManager.default.copyItem(at: source, to: destination)
                return CatalogFile(url: destination, filename: filename)
            }

            let engine = try BookExportJSEngine()

            if sourceFormat == "txt" && format == "epub" {
                let epubData = try buildLocalTxtEpub(book: book, edited: edited, rulesJSON: rulesJSON, engine: engine)
                try epubData.write(to: destination, options: .atomic)
                return CatalogFile(url: destination, filename: filename)
            }

            // TXT (edited) or EPUB -> TXT (plain or edited)
            let chapters = try LocalPublicationReader.chapters(for: book, includeMarkup: true)
            var texts: [String] = []
            texts.reserveCapacity(chapters.count)
            var totalLength = 0
            for chapter in chapters {
                try Task.checkCancellation()
                guard var markup = chapter.markup else { throw LocalPublicationError.invalidPackage }
                if markup.isEmpty { continue }
                if edited {
                    markup = try engine.applyReplacements(markup: markup, rulesJSON: rulesJSON, spineHref: chapter.href)
                }
                let text = try engine.extractPlainText(markup: markup)
                if text.isEmpty { continue }
                totalLength += text.count
                guard totalLength <= maxPlainTextCharacters else { throw BookExportError.exportTooLarge }
                texts.append(text)
            }
            let joined = texts.joined(separator: "\n\n")
            try Data(joined.utf8).write(to: destination, options: .atomic)
            return CatalogFile(url: destination, filename: filename)
        } catch {
            try? FileManager.default.removeItem(at: stageDir)
            throw error
        }
    }

    nonisolated private static func buildLocalTxtEpub(
        book: DeviceBook,
        edited: Bool,
        rulesJSON: String,
        engine: BookExportJSEngine
    ) throws -> Data {
        let epubURL = book.activePublicationDirectory.appending(component: "book.epub")
        let archive = try LocalEpubArchive(url: epubURL)
        guard var opf = try archive.text(for: "OEBPS/content.opf") else {
            throw BookExportError.unavailable
        }

        // Cover image if present
        let coverInfo: (data: Data, ext: String, mediaType: String)? = {
            let candidates: [(String, String, String)] = [
                ("cover.jpg", "jpg", "image/jpeg"),
                ("cover.jpeg", "jpg", "image/jpeg"),
                ("cover.png", "png", "image/png"),
                ("cover.webp", "webp", "image/webp"),
            ]
            for (name, ext, media) in candidates {
                let url = book.directory.appending(component: name)
                if let data = try? Data(contentsOf: url), !data.isEmpty {
                    return (data, ext, media)
                }
            }
            return nil
        }()

        // Build metadata XML using shared buildTxtEpubMetadata
        var metaPayload: [String: Any] = [
            "title": book.title,
            "authors": book.authors ?? [],
            "id": book.content.revisionID
        ]
        let meta = book.editedMetadata ?? book.fileMetadata
        var bookmeta: [String: Any] = [:]
        if let desc = meta?.description, !desc.isEmpty { bookmeta["description"] = desc }
        if let publisher = meta?.publisher, !publisher.isEmpty { bookmeta["publisher"] = publisher }
        if let published = meta?.published, !published.isEmpty { bookmeta["published"] = published }
        if let language = meta?.language, !language.isEmpty { bookmeta["language"] = language }
        if let isbn = meta?.isbn, !isbn.isEmpty { bookmeta["isbn"] = isbn }
        if let series = meta?.series, !series.isEmpty { bookmeta["series"] = series }
        if let seriesIndex = meta?.seriesIndex { bookmeta["seriesIndex"] = seriesIndex }
        if let subjects = meta?.subjects, !subjects.isEmpty { bookmeta["subjects"] = subjects }
        if !bookmeta.isEmpty { metaPayload["bookmeta"] = bookmeta }

        let metadataXML = try engine.buildEpubMetadata(metadata: metaPayload, hasCover: coverInfo != nil)
        guard let range = opf.range(of: #"<metadata\b[^>]*>[\s\S]*?</metadata>"#, options: .regularExpression) else {
            throw LocalPublicationError.invalidPackage
        }
        opf.replaceSubrange(range, with: metadataXML.trimmingCharacters(in: .whitespacesAndNewlines))

        var coverEntryName: String? = nil
        if let coverInfo {
            let entryName = "OEBPS/cover.\(coverInfo.ext)"
            coverEntryName = entryName
            let itemTag = #"<item id="cover-image" href="cover.\#(coverInfo.ext)" media-type="\#(coverInfo.mediaType)" properties="cover-image"/>"#
            if let existingRange = opf.range(of: #"<item\b[^>]*id="cover-image"[^>]*/>"#, options: .regularExpression) {
                opf.replaceSubrange(existingRange, with: itemTag)
            } else if let manifestEnd = opf.range(of: "</manifest>") {
                opf.insert(contentsOf: "    \(itemTag)\n  ", at: manifestEnd.lowerBound)
            }
        }

        var writer = ZipArchiveWriter()
        // EPUB spec requires `mimetype` as the first entry, stored uncompressed.
        if let mimeData = try archive.data(for: "mimetype") {
            try writer.addEntry(name: "mimetype", data: mimeData, compress: false)
        } else {
            try writer.addEntry(name: "mimetype", data: Data("application/epub+zip".utf8), compress: false)
        }

        for name in archive.entryNames {
            try Task.checkCancellation()
            if name == "mimetype" { continue }
            if let coverEntryName, name == coverEntryName { continue }
            if name == "OEBPS/content.opf" {
                try writer.addEntry(name: name, data: Data(opf.utf8), compress: true)
                continue
            }
            guard var entryData = try archive.data(for: name) else { continue }
            if name == "OEBPS/toc.ncx", var toc = String(data: entryData, encoding: .utf8),
               let titleStart = toc.range(of: #"<docTitle>\s*<text>"#, options: .regularExpression),
               let titleEnd = toc.range(of: "</text>", range: titleStart.upperBound..<toc.endIndex) {
                let title = book.title.replacingOccurrences(of: "&", with: "&amp;")
                    .replacingOccurrences(of: "<", with: "&lt;")
                    .replacingOccurrences(of: ">", with: "&gt;")
                toc.replaceSubrange(titleStart.upperBound..<titleEnd.lowerBound, with: title)
                entryData = Data(toc.utf8)
            }
            if edited, name.hasPrefix("OEBPS/chapter-"), name.hasSuffix(".xhtml"),
               let markup = String(data: entryData, encoding: .utf8) {
                let updated = try engine.applyReplacements(markup: markup, rulesJSON: rulesJSON, spineHref: name)
                entryData = Data(updated.utf8)
            }
            let lower = name.lowercased()
            let shouldCompress = !(lower.hasSuffix(".jpg") || lower.hasSuffix(".jpeg") || lower.hasSuffix(".png") || lower.hasSuffix(".webp"))
            try writer.addEntry(name: name, data: entryData, compress: shouldCompress)
        }

        if let coverInfo, let coverEntryName {
            try writer.addEntry(name: coverEntryName, data: coverInfo.data, compress: false)
        }
        return try writer.finalize()
    }
}

private nonisolated final class BookExportJSEngine {
    private let context: JSContext
    private let module: JSValue

    init() throws {
        guard let url = Bundle.main.url(forResource: "native-book-export", withExtension: "js"),
              let script = try? String(contentsOf: url, encoding: .utf8),
              let context = JSContext() else {
            throw BookExportError.engineUnavailable
        }
        context.exception = nil
        context.evaluateScript(script)
        if context.exception != nil {
            context.exception = nil
            throw BookExportError.engineUnavailable
        }
        guard let module = context.objectForKeyedSubscript("BookDockBookExport"), module.isObject else {
            throw BookExportError.engineUnavailable
        }
        self.context = context
        self.module = module
    }

    func applyReplacements(markup: String, rulesJSON: String, spineHref: String) throws -> String {
        context.exception = nil
        let value = module.invokeMethod("applyReplacements", withArguments: [markup, rulesJSON, spineHref])
        if context.exception != nil {
            context.exception = nil
            throw BookExportError.engineUnavailable
        }
        guard let value, value.isString, let text = value.toString() else {
            throw BookExportError.engineUnavailable
        }
        return text
    }

    func extractPlainText(markup: String) throws -> String {
        context.exception = nil
        let value = module.invokeMethod("extractPlainText", withArguments: [markup])
        if context.exception != nil {
            context.exception = nil
            throw BookExportError.engineUnavailable
        }
        guard let value, value.isString, let text = value.toString() else {
            throw BookExportError.engineUnavailable
        }
        return text
    }

    func buildEpubMetadata(metadata: [String: Any], hasCover: Bool) throws -> String {
        let payload: [String: Any] = ["metadata": metadata, "hasCover": hasCover]
        let data = try JSONSerialization.data(withJSONObject: payload)
        let inputJSON = String(decoding: data, as: UTF8.self)
        context.exception = nil
        let value = module.invokeMethod("buildEpubMetadata", withArguments: [inputJSON])
        if context.exception != nil {
            context.exception = nil
            throw BookExportError.engineUnavailable
        }
        guard let value, value.isString, let text = value.toString() else {
            throw BookExportError.engineUnavailable
        }
        return text
    }
}

/// Minimal ZIP archive writer supporting stored (method 0) and raw deflate
/// (method 8 via Apple Compression) entries with standard CRC-32.
nonisolated struct ZipArchiveWriter {
    private struct CentralEntry {
        let nameData: Data
        let method: UInt16
        let crc: UInt32
        let compressedSize: UInt32
        let uncompressedSize: UInt32
        let localOffset: UInt32
    }

    private var body = Data()
    private var entries: [CentralEntry] = []

    mutating func addEntry(name: String, data: Data, compress: Bool) throws {
        let nameData = Data(name.utf8)
        guard data.count < Int(UInt32.max), nameData.count <= Int(UInt16.max),
              entries.count < Int(UInt16.max) - 1 else { throw BookExportError.exportTooLarge }
        let crc = Self.crc32(data)
        var method: UInt16 = 0
        var payload = data
        if compress, !data.isEmpty, let deflated = Self.deflate(data), deflated.count < data.count {
            method = 8
            payload = deflated
        }
        guard body.count + 30 + nameData.count + payload.count < Int(UInt32.max) else {
            throw BookExportError.exportTooLarge
        }

        let localOffset = UInt32(body.count)
        let flags: UInt16 = 0x0800 // UTF-8 filename flag
        appendUInt32(&body, 0x04034b50)
        appendUInt16(&body, 20)
        appendUInt16(&body, flags)
        appendUInt16(&body, method)
        appendUInt16(&body, 0) // mod time
        appendUInt16(&body, 0) // mod date
        appendUInt32(&body, crc)
        appendUInt32(&body, UInt32(payload.count))
        appendUInt32(&body, UInt32(data.count))
        appendUInt16(&body, UInt16(nameData.count))
        appendUInt16(&body, 0) // extra length
        body.append(nameData)
        body.append(payload)

        entries.append(CentralEntry(
            nameData: nameData,
            method: method,
            crc: crc,
            compressedSize: UInt32(payload.count),
            uncompressedSize: UInt32(data.count),
            localOffset: localOffset
        ))
    }

    mutating func finalize() throws -> Data {
        let directorySize = entries.reduce(0) { $0 + 46 + $1.nameData.count }
        guard body.count + directorySize + 22 < Int(UInt32.max) else { throw BookExportError.exportTooLarge }
        let centralOffset = UInt32(body.count)
        let flags: UInt16 = 0x0800
        for entry in entries {
            appendUInt32(&body, 0x02014b50)
            appendUInt16(&body, 20) // version made by
            appendUInt16(&body, 20) // version needed
            appendUInt16(&body, flags)
            appendUInt16(&body, entry.method)
            appendUInt16(&body, 0)
            appendUInt16(&body, 0)
            appendUInt32(&body, entry.crc)
            appendUInt32(&body, entry.compressedSize)
            appendUInt32(&body, entry.uncompressedSize)
            appendUInt16(&body, UInt16(entry.nameData.count))
            appendUInt16(&body, 0) // extra
            appendUInt16(&body, 0) // comment
            appendUInt16(&body, 0) // disk start
            appendUInt16(&body, 0) // internal attrs
            appendUInt32(&body, 0) // external attrs
            appendUInt32(&body, entry.localOffset)
            body.append(entry.nameData)
        }
        let centralSize = UInt32(body.count) - centralOffset
        appendUInt32(&body, 0x06054b50)
        appendUInt16(&body, 0) // disk number
        appendUInt16(&body, 0) // start disk
        appendUInt16(&body, UInt16(entries.count))
        appendUInt16(&body, UInt16(entries.count))
        appendUInt32(&body, centralSize)
        appendUInt32(&body, centralOffset)
        appendUInt16(&body, 0) // comment length
        return body
    }

    private static func crc32(_ data: Data) -> UInt32 {
        data.withUnsafeBytes { raw in
            guard let base = raw.bindMemory(to: Bytef.self).baseAddress else { return 0 }
            return UInt32(zlib.crc32(0, base, uInt(data.count)))
        }
    }

    private static func deflate(_ input: Data) -> Data? {
        guard !input.isEmpty else { return Data() }
        let capacity = max(64, input.count + 64)
        var output = Data(count: capacity)
        let encoded: Int = input.withUnsafeBytes { src in
            output.withUnsafeMutableBytes { dst in
                guard let srcBase = src.bindMemory(to: UInt8.self).baseAddress,
                      let dstBase = dst.bindMemory(to: UInt8.self).baseAddress else { return 0 }
                return compression_encode_buffer(dstBase, capacity, srcBase, input.count, nil, COMPRESSION_ZLIB)
            }
        }
        guard encoded > 0 else { return nil }
        output.removeSubrange(encoded..<output.count)
        return output
    }

    private func appendUInt16(_ data: inout Data, _ value: UInt16) {
        var le = value.littleEndian
        withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
    }

    private func appendUInt32(_ data: inout Data, _ value: UInt32) {
        var le = value.littleEndian
        withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
    }
}

extension BookDockServer {
    func exportBookFile(
        book: ServerBook,
        targetFormat: String,
        edited: Bool,
        onProgress: @escaping @Sendable (BookExportProgress) -> Void
    ) async throws -> CatalogFile {
        guard book.readable, let account else { throw ServerError.status(401) }
        let format = targetFormat.lowercased()
        let rawEpub = format == "epub" && book.format.lowercased() == "epub"
        let endpoint = rawEpub ? "file" : "export.\(format)"
        var query = [URLQueryItem(name: "showHidden", value: "1")]
        if !rawEpub && !edited {
            query.append(URLQueryItem(name: "plain", value: "1"))
        } else if rawEpub, let revision = book.revisionId {
            query.append(URLQueryItem(name: "revisionId", value: revision))
        }
        let req = try request(["books", book.id, endpoint], query: query)
        onProgress(.waiting)
        let (bytes, rawResponse) = try await session.bytes(for: req)
        try check(rawResponse)
        guard self.account == account else { throw ServerError.status(403) }

        let httpResponse = rawResponse as? HTTPURLResponse
        let expected = httpResponse?.expectedContentLength ?? -1
        let total: Int64? = expected > 0 ? expected : nil
        onProgress(.downloading(loaded: 0, total: total))

        var filename = "\(BookExportService.safeDownloadFileName(book.title)).\(format)"
        if !rawEpub, let disposition = httpResponse?.value(forHTTPHeaderField: "Content-Disposition"),
           let range = disposition.range(of: #"filename\*=UTF-8''([^;]+)"#, options: [.regularExpression, .caseInsensitive]) {
            let token = String(disposition[range])
            if let eq = token.range(of: "''") {
                let encoded = String(token[eq.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
                if let decoded = encoded.removingPercentEncoding, !decoded.isEmpty {
                    filename = BookExportService.safeDownloadFileName(decoded)
                }
            }
        }

        let stageDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bookdock-export-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: stageDir, withIntermediateDirectories: true)
        let destination = stageDir.appendingPathComponent(filename)

        do {
            FileManager.default.createFile(atPath: destination.path, contents: nil)
            let handle = try FileHandle(forWritingTo: destination)
            defer { try? handle.close() }
            var buffer = Data()
            buffer.reserveCapacity(65_536)
            var loaded: Int64 = 0
            var lastReported: Int64 = 0
            for try await byte in bytes {
                try Task.checkCancellation()
                buffer.append(byte)
                loaded += 1
                if buffer.count >= 65_536 {
                    try handle.write(contentsOf: buffer)
                    buffer.removeAll(keepingCapacity: true)
                    if loaded - lastReported >= 65_536 {
                        lastReported = loaded
                        onProgress(.downloading(loaded: loaded, total: total))
                    }
                }
            }
            if !buffer.isEmpty {
                try handle.write(contentsOf: buffer)
            }
            guard self.account == account else { throw ServerError.status(403) }
            onProgress(.downloading(loaded: loaded, total: total ?? (loaded > 0 ? loaded : nil)))
            return CatalogFile(url: destination, filename: filename)
        } catch {
            try? FileManager.default.removeItem(at: stageDir)
            throw error
        }
    }
}
