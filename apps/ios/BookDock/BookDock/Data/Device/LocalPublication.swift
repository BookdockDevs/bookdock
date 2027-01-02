import Compression
import Foundation

nonisolated enum LocalPublicationError: LocalizedError {
    case unavailable
    case invalidArchive
    case invalidPackage
    case tooLarge

    var errorDescription: String? {
        switch self {
        case .unavailable: return bookDockText("本机书籍文件当前不可用。")
        case .invalidArchive: return bookDockText("无法读取本书的文件结构。")
        case .invalidPackage: return bookDockText("无法读取本书的章节结构。")
        case .tooLarge: return bookDockText("本书文件结构过大，无法读取。")
        }
    }
}

nonisolated struct LocalPublicationChapter: Sendable {
    let index: Int
    let title: String
    let href: String
    let markup: String?
    let level: Int
    let startOffset: Int?
    let endOffset: Int?
    let wordCount: Int?

    init(
        index: Int,
        title: String,
        href: String,
        markup: String?,
        level: Int = 1,
        startOffset: Int? = nil,
        endOffset: Int? = nil,
        wordCount: Int? = nil
    ) {
        self.index = index
        self.title = title
        self.href = href
        self.markup = markup
        self.level = level
        self.startOffset = startOffset
        self.endOffset = endOffset
        self.wordCount = wordCount
    }
}

nonisolated enum LocalPublicationReader {
    static func chapters(for book: DeviceBook, includeMarkup: Bool = false) throws -> [LocalPublicationChapter] {
        guard book.deletedAt == nil, book.catalogRemoved != true else { throw LocalPublicationError.unavailable }
        if book.format == "txt" {
            return try txtChapters(for: book, includeMarkup: includeMarkup)
        }
        guard book.format == "epub" else { throw LocalPublicationError.unavailable }
        return try epubChapters(for: book, includeMarkup: includeMarkup)
    }

    /// Archive chapters mirror the reader's spine sections: manifest href
    /// resolved to the archive root, with the first matching TOC label.
    static func archiveChapters(for book: DeviceBook) throws -> [ArchiveChapter] {
        try chapters(for: book).map {
            ArchiveChapter(
                title: $0.title,
                href: $0.href,
                level: $0.level,
                startOffset: $0.startOffset,
                endOffset: $0.endOffset,
                wordCount: $0.wordCount
            )
        }
    }

    private static func txtChapters(for book: DeviceBook, includeMarkup: Bool) throws -> [LocalPublicationChapter] {
        struct Facts: Decodable { let chapters: [DeviceTxtChapter]? }
        let directory = book.activePublicationDirectory
        guard let factsData = try? Data(contentsOf: directory.appending(component: "txt.json")),
              let facts = try? JSONDecoder().decode(Facts.self, from: factsData) else {
            throw LocalPublicationError.invalidPackage
        }
        let rawChapters = facts.chapters ?? []
        guard !rawChapters.isEmpty else { return [] }
        let archive: LocalEpubArchive?
        if includeMarkup {
            archive = try LocalEpubArchive(url: directory.appending(component: "book.epub"))
        } else {
            archive = nil
        }
        let normalizedText: String? = includeMarkup
            ? (try? String(contentsOf: directory.appending(component: "normalized.txt"), encoding: .utf8))
            : nil
        return rawChapters.enumerated().map { index, chapter in
            let title = chapter.title.trimmingCharacters(in: .whitespacesAndNewlines)
            let resolvedTitle = title.isEmpty ? bookDockText("第 \(index + 1) 章") : title
            let href = "OEBPS/chapter-\(String(format: "%04d", index + 1)).xhtml"
            var markup: String?
            if includeMarkup, let archive {
                if let text = try? archive.text(for: href) {
                    markup = text
                } else if let normalizedText {
                    let start = max(0, min(chapter.contentStartOffset, normalizedText.utf16.count))
                    let end = max(start, min(chapter.endOffset, normalizedText.utf16.count))
                    let utf16 = normalizedText.utf16
                    let slice = utf16[utf16.index(utf16.startIndex, offsetBy: start)..<utf16.index(utf16.startIndex, offsetBy: end)]
                    let body = String(decoding: Array(slice), as: UTF16.self)
                    markup = "<html><body><h1>\(escapeXML(resolvedTitle))</h1><p>\(escapeXML(body))</p></body></html>"
                }
            }
            return LocalPublicationChapter(
                index: index,
                title: resolvedTitle,
                href: href,
                markup: markup,
                level: chapter.level,
                startOffset: chapter.startOffset,
                endOffset: chapter.endOffset,
                wordCount: chapter.wordCount
            )
        }
    }

    private static func epubChapters(for book: DeviceBook, includeMarkup: Bool) throws -> [LocalPublicationChapter] {
        let archive = try LocalEpubArchive(url: book.activePublicationDirectory.appending(component: "book.epub"))
        guard let container = try archive.text(for: "META-INF/container.xml"),
              let opfPath = ContainerParser.firstRootfile(in: container),
              let opf = try archive.text(for: opfPath),
              let package = PackageParser.parse(opf, opfPath: opfPath),
              !package.spine.isEmpty else {
            throw LocalPublicationError.invalidPackage
        }

        var labels: [String: String] = [:]
        if let navPath = package.navPath, let navMarkup = try? archive.text(for: navPath) {
            let entries = NavParser.parse(navMarkup)
            for entry in entries {
                guard let path = resolvePublicationPath(entry.href, relativeTo: navPath) else { continue }
                if labels[path] == nil { labels[path] = entry.label }
            }
        }
        if labels.isEmpty, let ncxPath = package.ncxPath, let ncxMarkup = try? archive.text(for: ncxPath) {
            let entries = NCXParser.parse(ncxMarkup)
            for entry in entries {
                guard let path = resolvePublicationPath(entry.href, relativeTo: ncxPath) else { continue }
                if labels[path] == nil { labels[path] = entry.label }
            }
        }

        var result: [LocalPublicationChapter] = []
        result.reserveCapacity(package.spine.count)
        for (index, item) in package.spine.enumerated() {
            let href = item.href
            let title = labels[href]?.trimmingCharacters(in: .whitespacesAndNewlines)
            let resolvedTitle = (title?.isEmpty == false) ? title! : bookDockText("第 \(index + 1) 章")
            var markup: String? = nil
            if includeMarkup {
                markup = try? archive.text(for: href)
            }
            result.append(LocalPublicationChapter(index: item.spineIndex, title: resolvedTitle, href: href, markup: markup))
        }
        return result
    }

    private static func escapeXML(_ text: String) -> String {
        text.replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
            .replacingOccurrences(of: "\"", with: "&quot;")
            .replacingOccurrences(of: "'", with: "&apos;")
    }

    /// Resolves an EPUB href relative to a package/nav document to the archive
    /// root path used by the reader (matching foliate's `resolveURL`).
    static func resolvePublicationPath(_ href: String, relativeTo baseFilePath: String) -> String? {
        let trimmed = href.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !trimmed.hasPrefix("/"), !trimmed.contains("://") else { return nil }
        if trimmed.range(of: #"^[a-zA-Z][a-zA-Z\d+.-]*:"#, options: .regularExpression) != nil { return nil }
        let withoutFragment = trimmed.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? trimmed
        let withoutQuery = withoutFragment.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? withoutFragment
        guard !withoutQuery.isEmpty else { return nil }
        let baseDirectory = baseFilePath.split(separator: "/").dropLast().joined(separator: "/")
        let combined = withoutQuery.hasPrefix("/")
            ? String(withoutQuery.dropFirst())
            : (baseDirectory.isEmpty ? withoutQuery : baseDirectory + "/" + withoutQuery)
        var segments: [String] = []
        for part in combined.split(separator: "/", omittingEmptySubsequences: true) {
            let raw = String(part)
            if raw == "." { continue }
            if raw == ".." {
                guard !segments.isEmpty else { return nil }
                segments.removeLast()
                continue
            }
            segments.append(raw.removingPercentEncoding ?? raw)
        }
        guard !segments.isEmpty else { return nil }
        return segments.joined(separator: "/")
    }
}

private nonisolated final class ContainerParser: NSObject, XMLParserDelegate {
    private var rootfilePath: String?

    static func firstRootfile(in markup: String) -> String? {
        guard let data = markup.data(using: .utf8) else { return nil }
        let parser = XMLParser(data: data)
        let delegate = ContainerParser()
        parser.delegate = delegate
        guard parser.parse() else { return nil }
        return delegate.rootfilePath
    }

    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?,
                qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        guard rootfilePath == nil, elementName.lowercased() == "rootfile" else { return }
        if let path = attributeDict["full-path"], !path.isEmpty {
            rootfilePath = path
        }
    }
}

private nonisolated struct ParsedPackage {
    struct SpineItem {
        let spineIndex: Int
        let href: String
    }

    let manifest: [String: String]
    let spine: [SpineItem]
    let navPath: String?
    let ncxPath: String?
}

private nonisolated final class PackageParser: NSObject, XMLParserDelegate {
    private struct ManifestItem {
        let href: String
        let mediaType: String
        let properties: String
    }

    private var manifest: [String: ManifestItem] = [:]
    private var spineIDs: [(id: String, linear: Bool)] = []
    private var tocID: String?
    private var opfPath = ""

    static func parse(_ markup: String, opfPath: String) -> ParsedPackage? {
        guard let data = markup.data(using: .utf8) else { return nil }
        let parser = XMLParser(data: data)
        let delegate = PackageParser()
        delegate.opfPath = opfPath
        parser.delegate = delegate
        guard parser.parse() else { return nil }
        var resolved: [String: String] = [:]
        var navPath: String?
        var ncxPath: String?
        for (id, item) in delegate.manifest {
            guard let href = LocalPublicationReader.resolvePublicationPath(item.href, relativeTo: opfPath) else { continue }
            resolved[id] = href
            if item.properties.split(whereSeparator: { $0 == " " || $0 == "\t" || $0 == "\n" || $0 == "\r" }).contains("nav") {
                navPath = href
            }
            if item.mediaType.lowercased() == "application/x-dtbncx+xml" {
                ncxPath = href
            }
        }
        if let tocID = delegate.tocID, let href = resolved[tocID] {
            ncxPath = href
        }
        let spine = delegate.spineIDs.enumerated().compactMap { index, entry -> ParsedPackage.SpineItem? in
            guard entry.linear, let item = delegate.manifest[entry.id] else { return nil }
            let type = item.mediaType.lowercased()
            guard type == "application/xhtml+xml" || type == "text/html" || type == "application/xml" || type == "text/xml" else {
                return nil
            }
            guard let href = resolved[entry.id] else { return nil }
            return ParsedPackage.SpineItem(spineIndex: index, href: href)
        }
        guard !delegate.spineIDs.isEmpty || !delegate.manifest.isEmpty else { return nil }
        return ParsedPackage(manifest: resolved, spine: spine, navPath: navPath, ncxPath: ncxPath)
    }

    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?,
                qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        switch elementName.lowercased() {
        case "item":
            guard let id = attributeDict["id"], let href = attributeDict["href"] else { return }
            manifest[id] = ManifestItem(
                href: href,
                mediaType: attributeDict["media-type"] ?? "",
                properties: attributeDict["properties"] ?? ""
            )
        case "itemref":
            if let idref = attributeDict["idref"], !idref.isEmpty {
                spineIDs.append((id: idref, linear: attributeDict["linear"]?.lowercased() != "no"))
            }
        case "spine":
            if let toc = attributeDict["toc"], !toc.isEmpty {
                tocID = toc
            }
        default:
            break
        }
    }
}

private nonisolated struct NavigationEntry {
    let label: String
    let href: String
}

private nonisolated final class NavParser: NSObject, XMLParserDelegate {
    private struct NavFrame {
        let isToc: Bool
        var anchors: [NavigationEntry] = []
    }

    private var frames: [NavFrame] = []
    private var firstNavAnchors: [NavigationEntry]?
    private var tocAnchors: [NavigationEntry] = []
    private var sawToc = false
    private var inAnchor = false
    private var anchorHref = ""
    private var anchorText = ""

    static func parse(_ markup: String) -> [NavigationEntry] {
        guard let data = markup.data(using: .utf8) else { return [] }
        let parser = XMLParser(data: data)
        let delegate = NavParser()
        parser.delegate = delegate
        guard parser.parse() else { return [] }
        return delegate.sawToc ? delegate.tocAnchors : (delegate.firstNavAnchors ?? [])
    }

    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?,
                qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        switch elementName.lowercased() {
        case "nav":
            let rawType = attributeDict["epub:type"] ?? attributeDict["type"] ?? ""
            let tokens = rawType.split(whereSeparator: { $0 == " " || $0 == "\t" || $0 == "\n" || $0 == "\r" })
            frames.append(NavFrame(isToc: tokens.contains("toc")))
        case "a":
            guard !frames.isEmpty, let href = attributeDict["href"], !href.isEmpty else { return }
            inAnchor = true
            anchorHref = href
            anchorText = ""
        default:
            break
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        if inAnchor { anchorText += string }
    }

    func parser(_ parser: XMLParser, foundCDATA CDATABlock: Data) {
        if inAnchor, let text = String(data: CDATABlock, encoding: .utf8) { anchorText += text }
    }

    func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?,
                qualifiedName qName: String?) {
        let name = elementName.lowercased()
        if name == "a", inAnchor {
            inAnchor = false
            let label = anchorText
                .components(separatedBy: .whitespacesAndNewlines)
                .filter { !$0.isEmpty }
                .joined(separator: " ")
            if !label.isEmpty, !frames.isEmpty {
                frames[frames.count - 1].anchors.append(NavigationEntry(label: label, href: anchorHref))
            }
            anchorHref = ""
            anchorText = ""
        } else if name == "nav", let frame = frames.popLast() {
            if frame.isToc {
                if !sawToc {
                    sawToc = true
                    tocAnchors = frame.anchors
                }
            } else if firstNavAnchors == nil {
                firstNavAnchors = frame.anchors
            }
        }
    }
}

private nonisolated final class NCXParser: NSObject, XMLParserDelegate {
    private var labelStack: [String?] = []
    private var inLabelText = false
    private var textBuffer = ""
    private var entries: [NavigationEntry] = []

    static func parse(_ markup: String) -> [NavigationEntry] {
        guard let data = markup.data(using: .utf8) else { return [] }
        let parser = XMLParser(data: data)
        let delegate = NCXParser()
        parser.delegate = delegate
        guard parser.parse() else { return [] }
        return delegate.entries
    }

    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?,
                qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        switch elementName.lowercased() {
        case "navpoint":
            labelStack.append(nil)
        case "text":
            if !labelStack.isEmpty {
                inLabelText = true
                textBuffer = ""
            }
        case "content":
            guard !labelStack.isEmpty, let src = attributeDict["src"], !src.isEmpty else { return }
            let raw = labelStack[labelStack.count - 1] ?? ""
            let label = raw.components(separatedBy: .whitespacesAndNewlines)
                .filter { !$0.isEmpty }
                .joined(separator: " ")
            if !label.isEmpty {
                entries.append(NavigationEntry(label: label, href: src))
            }
        default:
            break
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        if inLabelText { textBuffer += string }
    }

    func parser(_ parser: XMLParser, foundCDATA CDATABlock: Data) {
        if inLabelText, let text = String(data: CDATABlock, encoding: .utf8) { textBuffer += text }
    }

    func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?,
                qualifiedName qName: String?) {
        let name = elementName.lowercased()
        if name == "text", inLabelText {
            inLabelText = false
            if !labelStack.isEmpty { labelStack[labelStack.count - 1] = textBuffer }
            textBuffer = ""
        } else if name == "navpoint", !labelStack.isEmpty {
            labelStack.removeLast()
        }
    }
}

private struct ZipEntry {
    let method: UInt16
    let compressedSize: Int
    let uncompressedSize: Int
    let localHeaderOffset: Int
}

/// Minimal read-only ZIP container for local EPUB packages (stored/deflated
/// entries, standard and ZIP64 directories), backed by a mapped file.
nonisolated final class LocalEpubArchive {
    private static let maxEntryBytes = 64 * 1024 * 1024
    private let data: Data
    private let entries: [String: ZipEntry]
    private let lowerEntries: [String: ZipEntry]
    let entryNames: [String]

    init(url: URL, entryLimit: Int = 999_999) throws {
        let mapped: Data
        do {
            mapped = try Data(contentsOf: url, options: .mappedIfSafe)
        } catch {
            throw LocalPublicationError.unavailable
        }
        data = mapped
        let parsed = try Self.readDirectory(mapped, entryLimit: entryLimit)
        entries = parsed
        entryNames = parsed.keys.sorted()
        var lower: [String: ZipEntry] = [:]
        for (name, entry) in parsed where lower[name.lowercased()] == nil {
            lower[name.lowercased()] = entry
        }
        lowerEntries = lower
    }

    func data(for path: String) throws -> Data? {
        guard let entry = entries[path] ?? lowerEntries[path.lowercased()] else { return nil }
        return try read(entry)
    }

    func packageData(for path: String, limit: Int) throws -> Data? {
        guard let entry = entries[path] else { return nil }
        guard entry.uncompressedSize <= limit else { throw LocalPublicationError.tooLarge }
        let data = try read(entry)
        guard data.count == entry.uncompressedSize else { throw LocalPublicationError.invalidArchive }
        return data
    }

    func text(for path: String) throws -> String? {
        guard let bytes = try data(for: path) else { return nil }
        return decodeText(bytes)
    }

    private func decodeText(_ bytes: Data) -> String {
        if bytes.count >= 3, bytes[bytes.startIndex] == 0xEF,
           bytes[bytes.startIndex + 1] == 0xBB, bytes[bytes.startIndex + 2] == 0xBF {
            return String(data: bytes.dropFirst(3), encoding: .utf8) ?? String(decoding: bytes, as: UTF8.self)
        }
        return String(data: bytes, encoding: .utf8) ?? String(decoding: bytes, as: UTF8.self)
    }

    private func read(_ entry: ZipEntry) throws -> Data {
        guard entry.method == 0 || entry.method == 8 else { throw LocalPublicationError.invalidArchive }
        guard entry.uncompressedSize >= 0, entry.uncompressedSize <= Self.maxEntryBytes else {
            throw LocalPublicationError.tooLarge
        }
        let local = entry.localHeaderOffset
        guard local >= 0, local <= data.count - 30, readUInt32(local) == 0x04034b50 else {
            throw LocalPublicationError.invalidArchive
        }
        let nameLength = Int(readUInt16(local + 26))
        let extraLength = Int(readUInt16(local + 28))
        let start = local + 30 + nameLength + extraLength
        guard start <= data.count, entry.compressedSize >= 0, entry.compressedSize <= data.count - start else {
            throw LocalPublicationError.invalidArchive
        }
        let compressed = slice(start, entry.compressedSize)
        if entry.method == 0 {
            guard compressed.count == entry.uncompressedSize else { throw LocalPublicationError.invalidArchive }
            return compressed
        }
        return try inflate(compressed, expectedSize: entry.uncompressedSize)
    }

    private func inflate(_ input: Data, expectedSize: Int) throws -> Data {
        guard expectedSize > 0 else { return Data() }
        var output = Data(count: expectedSize)
        let decoded: Int = input.withUnsafeBytes { source in
            output.withUnsafeMutableBytes { destination in
                guard let sourceBase = source.bindMemory(to: UInt8.self).baseAddress,
                      let destinationBase = destination.bindMemory(to: UInt8.self).baseAddress else { return 0 }
                return compression_decode_buffer(
                    destinationBase, expectedSize, sourceBase, input.count, nil, COMPRESSION_ZLIB
                )
            }
        }
        guard decoded > 0 else { throw LocalPublicationError.invalidArchive }
        if decoded < expectedSize {
            output.removeSubrange((output.startIndex + decoded)..<output.endIndex)
        }
        return output
    }

    private func slice(_ offset: Int, _ length: Int) -> Data {
        let start = data.startIndex + offset
        return data.subdata(in: start..<(start + length))
    }

    private func readUInt16(_ offset: Int) -> UInt16 {
        let index = data.startIndex + offset
        return UInt16(data[index]) | (UInt16(data[index + 1]) << 8)
    }

    private func readUInt32(_ offset: Int) -> UInt32 {
        let index = data.startIndex + offset
        return UInt32(data[index])
            | (UInt32(data[index + 1]) << 8)
            | (UInt32(data[index + 2]) << 16)
            | (UInt32(data[index + 3]) << 24)
    }

    private func readUInt64(_ offset: Int) -> UInt64 {
        let low = UInt64(readUInt32(offset))
        let high = UInt64(readUInt32(offset + 4))
        return low | (high << 32)
    }

    private static func readDirectory(_ data: Data, entryLimit: Int) throws -> [String: ZipEntry] {
        guard data.count >= 22 else { throw LocalPublicationError.invalidArchive }
        func byte(_ offset: Int) -> UInt8 { data[data.startIndex + offset] }
        func u16(_ offset: Int) -> UInt16 { UInt16(byte(offset)) | (UInt16(byte(offset + 1)) << 8) }
        func u32(_ offset: Int) -> UInt32 {
            UInt32(byte(offset)) | (UInt32(byte(offset + 1)) << 8)
                | (UInt32(byte(offset + 2)) << 16) | (UInt32(byte(offset + 3)) << 24)
        }
        func u64(_ offset: Int) -> UInt64 { UInt64(u32(offset)) | (UInt64(u32(offset + 4)) << 32) }
        func safeInt(_ value: UInt64) throws -> Int {
            guard value <= UInt64(Int.max) else { throw LocalPublicationError.tooLarge }
            return Int(value)
        }

        let minimum = max(0, data.count - 22 - 65535)
        var eocd: Int?
        var cursor = data.count - 22
        while cursor >= minimum {
            if byte(cursor) == 0x50, byte(cursor + 1) == 0x4b, byte(cursor + 2) == 0x05, byte(cursor + 3) == 0x06 {
                eocd = cursor
                break
            }
            cursor -= 1
        }
        guard let eocd else { throw LocalPublicationError.invalidArchive }
        guard u16(eocd + 4) == 0, u16(eocd + 6) == 0 else { throw LocalPublicationError.invalidArchive }
        var totalEntries = Int(u16(eocd + 10))
        var directorySize = Int(u32(eocd + 12))
        var directoryOffset = Int(u32(eocd + 16))
        if totalEntries == 0xFFFF || directorySize == 0xFFFFFFFF || directoryOffset == 0xFFFFFFFF {
            let locator = eocd - 20
            guard locator >= 0, u32(locator) == 0x07064b50, u32(locator + 4) == 0, u32(locator + 16) <= 1 else {
                throw LocalPublicationError.invalidArchive
            }
            let zip64Offset = try safeInt(u64(locator + 8))
            guard zip64Offset >= 0, zip64Offset <= data.count - 56, u32(zip64Offset) == 0x06064b50 else {
                throw LocalPublicationError.invalidArchive
            }
            totalEntries = try safeInt(u64(zip64Offset + 32))
            directorySize = try safeInt(u64(zip64Offset + 40))
            directoryOffset = try safeInt(u64(zip64Offset + 48))
        }
        guard totalEntries >= 0, totalEntries <= entryLimit,
              directoryOffset >= 0, directoryOffset <= data.count,
              directorySize >= 0, directorySize <= data.count - directoryOffset else {
            throw LocalPublicationError.invalidArchive
        }

        var result: [String: ZipEntry] = [:]
        var position = directoryOffset
        for _ in 0..<totalEntries {
            guard position + 46 <= data.count, u32(position) == 0x02014b50 else {
                throw LocalPublicationError.invalidArchive
            }
            let flags = u16(position + 8)
            let method = u16(position + 10)
            let compressed32 = u32(position + 20)
            let uncompressed32 = u32(position + 24)
            let nameLength = Int(u16(position + 28))
            let extraLength = Int(u16(position + 30))
            let commentLength = Int(u16(position + 32))
            let localOffset32 = u32(position + 42)
            let nameStart = position + 46
            let extraStart = nameStart + nameLength
            let commentStart = extraStart + extraLength
            let next = commentStart + commentLength
            guard next <= data.count else { throw LocalPublicationError.invalidArchive }
            let nameData = data.subdata(in: (data.startIndex + nameStart)..<(data.startIndex + extraStart))
            let name = String(decoding: nameData, as: UTF8.self)
            var compressed = Int(compressed32)
            var uncompressed = Int(uncompressed32)
            var localOffset = Int(localOffset32)
            if compressed32 == 0xFFFFFFFF || uncompressed32 == 0xFFFFFFFF || localOffset32 == 0xFFFFFFFF {
                var extraCursor = extraStart
                var found = false
                while extraCursor + 4 <= commentStart {
                    let fieldID = u16(extraCursor)
                    let fieldSize = Int(u16(extraCursor + 2))
                    let fieldStart = extraCursor + 4
                    guard fieldStart + fieldSize <= commentStart else { break }
                    if fieldID == 0x0001 {
                        var offset = fieldStart
                        if uncompressed32 == 0xFFFFFFFF, offset + 8 <= fieldStart + fieldSize {
                            uncompressed = try safeInt(u64(offset)); offset += 8
                        }
                        if compressed32 == 0xFFFFFFFF, offset + 8 <= fieldStart + fieldSize {
                            compressed = try safeInt(u64(offset)); offset += 8
                        }
                        if localOffset32 == 0xFFFFFFFF, offset + 8 <= fieldStart + fieldSize {
                            localOffset = try safeInt(u64(offset)); offset += 8
                        }
                        found = true
                        break
                    }
                    extraCursor = fieldStart + fieldSize
                }
                guard found else { throw LocalPublicationError.invalidArchive }
            }
            position = next
            guard flags & 0x0001 == 0, !name.isEmpty, !name.hasSuffix("/") else { continue }
            if name.hasPrefix("/") || name.contains("\\") {
                throw LocalPublicationError.invalidArchive
            }
            let parts = name.split(separator: "/", omittingEmptySubsequences: false)
            if parts.contains(where: { $0.isEmpty || $0 == "." || $0 == ".." }) {
                throw LocalPublicationError.invalidArchive
            }
            guard localOffset >= 0, compressed >= 0, uncompressed >= 0, uncompressed <= Self.maxEntryBytes else {
                throw LocalPublicationError.tooLarge
            }
            result[name] = ZipEntry(
                method: method,
                compressedSize: compressed,
                uncompressedSize: uncompressed,
                localHeaderOffset: localOffset
            )
        }
        return result
    }
}
