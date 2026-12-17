import CoreText
import Foundation
import ImageIO
import UniformTypeIdentifiers

import SwiftUI

enum FontPreviewRegistry {
    @MainActor private static var fullNames: [String: String] = [:]
    @MainActor private static var previewNames: [String: String] = [:]

    @MainActor
    static func customFontName(for option: ReaderFontOption) -> String? {
        if option.id == "sans-serif" { return nil }
        if let cached = fullNames[option.id] { return cached }

        if let builtin = option.builtin, builtin.isDownloaded,
           let psName = registerFont(from: builtin.cachedFileURL) {
            fullNames[option.id] = psName
            return psName
        }

        if let resource = try? ReadingResources.resource(kind: "font", id: option.id),
           let psName = registerFont(data: resource.data, mime: resource.mime) {
            fullNames[option.id] = psName
            return psName
        }

        if option.builtin != nil {
            if let cachedPreview = previewNames[option.id] { return cachedPreview }
            for ext in ["otf", "ttf"] {
                let url = Bundle.main.url(forResource: option.id, withExtension: ext)
                    ?? Bundle.main.url(forResource: option.id, withExtension: ext, subdirectory: "FontPreviews")
                    ?? Bundle.main.url(forResource: option.id, withExtension: ext, subdirectory: "Resources/FontPreviews")
                if let url, let psName = registerFont(from: url) {
                    previewNames[option.id] = psName
                    return psName
                }
            }
        }
        return nil
    }

    private static func registerFont(from url: URL) -> String? {
        guard let provider = CGDataProvider(url: url as CFURL),
              let cgFont = CGFont(provider),
              let psName = cgFont.postScriptName as String? else {
            return nil
        }
        if UIFont(name: psName, size: 15) == nil {
            CTFontManagerRegisterGraphicsFont(cgFont, nil)
        }
        return psName
    }

    private static func registerFont(data: Data, mime: String) -> String? {
        guard !mime.lowercased().contains("woff"),
              let provider = CGDataProvider(data: data as CFData),
              let cgFont = CGFont(provider),
              let psName = cgFont.postScriptName as String? else {
            return nil
        }
        if UIFont(name: psName, size: 15) == nil {
            CTFontManagerRegisterGraphicsFont(cgFont, nil)
        }
        return psName
    }
}

nonisolated struct AccountReadingResource: Codable, Equatable {
    let account: ServerAccount
    let id: String
}

nonisolated struct DeviceReadingFont: Codable, Identifiable {
    let id: String
    let name: String
    let filename: String
    let mime: String
    var accountResource: AccountReadingResource? = nil
}

struct BuiltinReadingFont: Decodable, Identifiable {
    let id: String
    let name: String
    let url: URL
    let mime: String
    let approximatelyMB: Int

    static let catalog: [Self] = {
        guard let file = Bundle.main.url(forResource: "builtin-font-downloads", withExtension: "json"),
              let data = try? Data(contentsOf: file) else { return [] }
        return (try? JSONDecoder().decode([Self].self, from: data)) ?? []
    }()

    var cachedFileURL: URL { file }

    private var file: URL {
        ReadingResources.directory.appending(component: "BuiltinFonts")
            .appending(component: id)
            .appending(component: ReadingContent.hash([url.absoluteString]))
    }

    var isDownloaded: Bool { FileManager.default.fileExists(atPath: file.path) }

    func download(onProgress: (@MainActor @Sendable (Double) -> Void)? = nil) async throws {
        if isDownloaded {
            onProgress?(1)
            return
        }
        let fallbackExpectedBytes = Double(max(1, approximatelyMB) * 1024 * 1024)
        let temporary = try await BuiltinFontDownloader.download(
            from: url,
            fallbackExpectedBytes: fallbackExpectedBytes,
            onProgress: onProgress
        )
        defer { try? FileManager.default.removeItem(at: temporary) }
        let size = try temporary.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size > 4, size <= 100 * 1024 * 1024,
              let provider = CGDataProvider(url: temporary as CFURL),
              CGFont(provider) != nil else {
            throw ReaderServiceError.unavailable
        }
        let data = try Data(contentsOf: temporary, options: .mappedIfSafe)
        var folder = file.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try folder.setResourceValues(values)
        try data.write(to: file, options: .atomic)
        onProgress?(1)
    }

    func resource(cacheOnly: Bool) async throws -> ReaderThemeResource {
        if !cacheOnly { try await download() }
        return ReaderThemeResource(mime: mime, data: try Data(contentsOf: file, options: .mappedIfSafe))
    }

    func removeDownload() throws {
        if isDownloaded { try FileManager.default.removeItem(at: file) }
    }
}

private final class BuiltinFontDownloader: NSObject, URLSessionDownloadDelegate, @unchecked Sendable {
    private let fallbackExpectedBytes: Double
    private let onProgress: (@MainActor @Sendable (Double) -> Void)?
    private var continuation: CheckedContinuation<URL, Error>?
    private var session: URLSession?
    private var task: URLSessionDownloadTask?
    private var downloadedFile: URL?
    private var lastReported = -1.0
    private let lock = NSLock()

    private init(fallbackExpectedBytes: Double, onProgress: (@MainActor @Sendable (Double) -> Void)?) {
        self.fallbackExpectedBytes = fallbackExpectedBytes
        self.onProgress = onProgress
    }

    static func download(
        from url: URL,
        fallbackExpectedBytes: Double,
        onProgress: (@MainActor @Sendable (Double) -> Void)?
    ) async throws -> URL {
        let delegate = BuiltinFontDownloader(fallbackExpectedBytes: fallbackExpectedBytes, onProgress: onProgress)
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 30
        config.timeoutIntervalForResource = 300
        let session = URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
        let task = session.downloadTask(with: url)
        delegate.configure(session: session, task: task)

        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                delegate.start(continuation: continuation, task: task)
            }
        } onCancel: {
            delegate.cancel()
        }
    }

    private func configure(session: URLSession, task: URLSessionDownloadTask) {
        lock.withLock {
            self.session = session
            self.task = task
        }
    }

    private func start(continuation: CheckedContinuation<URL, Error>, task: URLSessionDownloadTask) {
        lock.withLock {
            self.continuation = continuation
        }
        task.resume()
    }

    private func cancel() {
        lock.lock()
        let task = self.task
        let session = self.session
        lock.unlock()
        task?.cancel()
        session?.invalidateAndCancel()
    }

    private func finish(with result: Result<URL, Error>) {
        lock.lock()
        let continuation = self.continuation
        self.continuation = nil
        let session = self.session
        self.session = nil
        self.task = nil
        lock.unlock()
        session?.finishTasksAndInvalidate()
        switch result {
        case .success(let url):
            continuation?.resume(returning: url)
        case .failure(let error):
            continuation?.resume(throwing: error)
        }
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didWriteData bytesWritten: Int64,
        totalBytesWritten: Int64,
        totalBytesExpectedToWrite: Int64
    ) {
        guard let onProgress else { return }
        let expected = totalBytesExpectedToWrite > 0 ? Double(totalBytesExpectedToWrite) : fallbackExpectedBytes
        let progress = min(0.99, Double(totalBytesWritten) / max(1, expected))
        lock.lock()
        let shouldReport = progress - lastReported >= 0.02
        if shouldReport { lastReported = progress }
        lock.unlock()
        if shouldReport {
            Task { @MainActor in onProgress(progress) }
        }
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        guard let http = downloadTask.response as? HTTPURLResponse, http.statusCode == 200 else {
            finish(with: .failure(ReaderServiceError.unavailable))
            return
        }
        let copy = FileManager.default.temporaryDirectory.appending(component: "bdfont-" + UUID().uuidString)
        do {
            try FileManager.default.moveItem(at: location, to: copy)
            downloadedFile = copy
            finish(with: .success(copy))
        } catch {
            finish(with: .failure(error))
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error else { return }
        if let urlError = error as? URLError, urlError.code == .cancelled {
            finish(with: .failure(CancellationError()))
        } else {
            finish(with: .failure(error))
        }
    }
}

enum ReadingResources {
    nonisolated static var directory: URL { .applicationSupportDirectory.appending(component: "BookDock/ReadingResources") }
    private nonisolated static var fontsFile: URL { directory.appending(component: "fonts.json") }
    private static var themesFile: URL { directory.appending(component: "themes.json") }

    static func downloadedFontsDirectory(for account: ServerAccount) -> URL {
        directory.appending(component: "DownloadedFonts")
            .appending(component: ReadingContent.hash([account.instance.absoluteString, account.id]))
    }

    static func discardUnavailableFonts(for account: ServerAccount, available: Set<String>) {
        let folder = downloadedFontsDirectory(for: account)
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        for file in files where file.pathExtension == "plist" && !available.contains(file.deletingPathExtension().lastPathComponent) {
            try? FileManager.default.removeItem(at: file)
        }
        for font in (try? fontEntries()) ?? [] {
            guard let reference = font.accountResource, reference.account == account,
                  !available.contains(reference.id) else { continue }
            try? FileManager.default.removeItem(at: directory.appending(component: font.id))
        }
    }

    nonisolated static func fontEntries() throws -> [DeviceReadingFont] {
        do { return try JSONDecoder().decode([DeviceReadingFont].self, from: Data(contentsOf: fontsFile)) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile { return [] }
    }

    nonisolated static func deviceFonts() throws -> [DeviceReadingFont] {
        try fontEntries().filter { $0.accountResource == nil }
    }

    static func addDeviceFont(_ url: URL) throws -> DeviceReadingFont {
        let access = url.startAccessingSecurityScopedResource()
        defer { if access { url.stopAccessingSecurityScopedResource() } }
        let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size > 4, size <= 100 * 1024 * 1024 else { throw PublicationError.size }
        let prefix = try FileHandle(forReadingFrom: url)
        defer { try? prefix.close() }
        let header = try prefix.read(upToCount: 4) ?? Data()
        let mime: String
        switch Array(header) {
        case [0, 1, 0, 0], [116, 114, 117, 101]: mime = "font/ttf"
        case [79, 84, 84, 79]: mime = "font/otf"
        case [119, 79, 70, 70]: mime = "font/woff"
        case [119, 79, 70, 50]: mime = "font/woff2"
        default: throw PublicationError.unsupported
        }
        let id = "device-" + UUID().uuidString.lowercased()
        let fallbackName = url.deletingPathExtension().lastPathComponent
        let resolvedName = Self.extractLocalizedFontName(from: url) ?? fallbackName
        let entry = DeviceReadingFont(id: id, name: resolvedName,
                                      filename: url.lastPathComponent, mime: mime)
        var fonts = try fontEntries()
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let destination = directory.appending(component: id)
        try FileManager.default.copyItem(at: url, to: destination)
        fonts.append(entry)
        do { try JSONEncoder().encode(fonts).write(to: fontsFile, options: .atomic) }
        catch { try? FileManager.default.removeItem(at: destination); throw error }
        return entry
    }

    private static func extractLocalizedFontName(from url: URL) -> String? {
        guard let descriptors = CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as? [CTFontDescriptor],
              let descriptor = descriptors.first else {
            return nil
        }
        let ctFont = CTFontCreateWithFontDescriptor(descriptor, 16, nil)
        if let localized = CTFontCopyLocalizedName(ctFont, kCTFontFamilyNameKey, nil) as String?,
           !localized.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return localized
        }
        if let family = CTFontCopyFamilyName(ctFont) as String?,
           !family.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return family
        }
        return nil
    }

    static func removeDeviceFont(_ id: String) throws {
        var fonts = try fontEntries()
        guard fonts.contains(where: { $0.id == id && $0.accountResource == nil }) else { return }
        fonts.removeAll { $0.id == id }
        try JSONEncoder().encode(fonts).write(to: fontsFile, options: .atomic)
        try? FileManager.default.removeItem(at: directory.appending(component: id))
    }

    static func rememberFontUpload(_ id: String, reference: AccountReadingResource) throws {
        var fonts = try fontEntries()
        guard let index = fonts.firstIndex(where: { $0.id == id && $0.accountResource == nil }) else {
            throw ReaderServiceError.unavailable
        }
        fonts[index].accountResource = reference
        try JSONEncoder().encode(fonts).write(to: fontsFile, options: .atomic)
    }

    static func uploadedFont(_ id: String, account: ServerAccount) throws -> ReaderThemeResource? {
        let reference = AccountReadingResource(account: account, id: id)
        guard let font = try fontEntries().first(where: { $0.accountResource == reference }),
              let data = try? Data(contentsOf: directory.appending(component: font.id), options: .mappedIfSafe) else {
            return nil
        }
        return ReaderThemeResource(mime: font.mime, data: data)
    }

    static func exportDeviceFont(_ id: String) throws -> CatalogFile {
        guard let entry = try deviceFonts().first(where: { $0.id == id }) else { throw ReaderServiceError.unavailable }
        let url = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
        try FileManager.default.copyItem(at: directory.appending(component: id), to: url)
        return CatalogFile(url: url, filename: entry.filename)
    }

    nonisolated static func resource(kind: String, id: String) throws -> ReaderThemeResource {
        guard id.range(of: "^[A-Za-z0-9_-]{1,100}$", options: .regularExpression) != nil else { throw ReaderServiceError.invalidInput }
        if kind == "font" {
            guard let font = try deviceFonts().first(where: { $0.id == id }) else { throw ReaderServiceError.unavailable }
            return ReaderThemeResource(mime: font.mime, data: try Data(contentsOf: directory.appending(component: id)))
        }
        guard kind == "image", id.hasPrefix("device-") else { throw ReaderServiceError.unavailable }
        let data = try Data(contentsOf: directory.appending(component: id))
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let type = CGImageSourceGetType(source), let mime = UTType(type as String)?.preferredMIMEType else {
            throw PublicationError.invalid
        }
        return ReaderThemeResource(mime: mime, data: data)
    }

    static func deviceThemes() -> String? { try? String(contentsOf: themesFile, encoding: .utf8) }

    static func themeLibraryObject(_ source: String?) throws -> [String: Any] {
        guard let source else {
            return ["version": 3, "palettes": [[String: Any]](), "css": [[String: Any]](),
                    "highlights": [[String: Any]](), "themes": [[String: Any]]()]
        }
        let json = try JSONSerialization.jsonObject(with: Data(source.utf8))
        if json is [[String: Any]] {
            return try themeLibraryObject(DeviceCatalogStore().normalizeThemeLibrary(source))
        }
        guard let object = json as? [String: Any], let version = object["version"] as? Int, [2, 3].contains(version),
              ["palettes", "css", "highlights", "themes"].allSatisfy({ object[$0] is [[String: Any]] }) else {
            throw ServerError.invalidResponse
        }
        return object
    }

    static func editDeviceThemes(_ edit: (inout [String: Any]) throws -> Void) throws {
        var library = try themeLibraryObject(deviceThemes())
        try edit(&library)
        let data = try JSONSerialization.data(withJSONObject: library)
        guard data.count <= 32 * 1024 * 1024 else { throw PublicationError.size }
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try data.write(to: themesFile, options: .atomic)
    }
}

extension BookDockServer {
    func accountFonts() async throws -> [ServiceJSON] { try await get(["fonts"]) }

    func uploadDeviceFont(_ id: String) async throws {
        struct UploadedFont: Decodable {
            let id: String
            let family: String
            let scope: String
        }
        guard let account else { throw ServerError.status(401) }
        guard let font = try ReadingResources.deviceFonts().first(where: { $0.id == id }) else {
            throw ReaderServiceError.unavailable
        }
        let part = CatalogUploadPart(name: "file", file: ReadingResources.directory.appending(component: font.id),
                                     mime: font.mime, filename: font.filename)
        let uploaded: UploadedFont = try await uploadCatalogForm(["fonts"], files: [part])
        guard self.account == account else { throw ServerError.status(403) }
        var catalog = cachedReaderTheme(account: account) ?? ReaderTheme()
        if catalog.availableFontNames?[uploaded.id] == nil, !catalog.availableFonts.contains(uploaded.id) {
            catalog.availableFonts.append(uploaded.id)
        }
        catalog.availableFontNames = (catalog.availableFontNames ?? [:]).merging([uploaded.id: uploaded.family]) { _, new in new }
        catalog.ownedAccountFontIDs = (catalog.ownedAccountFontIDs ?? []).union([uploaded.id])
        if uploaded.scope == "instance" {
            catalog.instanceFontIDs = (catalog.instanceFontIDs ?? []).union([uploaded.id])
        }
        try saveCachedReaderTheme(catalog, account: account)
        try ReadingResources.rememberFontUpload(id, reference: AccountReadingResource(account: account, id: uploaded.id))
        ReaderTheme.replaceFontInOrder(id, with: uploaded.id)
    }

    func deleteFont(_ id: String) async throws {
        guard let account else { throw ServerError.status(401) }
        guard id.range(of: "^[A-Za-z0-9_-]{1,100}$", options: .regularExpression) != nil else {
            throw ServerError.invalidResponse
        }
        try await bookLifecycle("DELETE", ["fonts", id])
        guard self.account == account else { return }
        let file = ReadingResources.downloadedFontsDirectory(for: account).appending(component: id + ".plist")
        try? FileManager.default.removeItem(at: file)
        let reference = AccountReadingResource(account: account, id: id)
        for font in (try? ReadingResources.fontEntries()) ?? [] where font.accountResource == reference {
            try? FileManager.default.removeItem(at: ReadingResources.directory.appending(component: font.id))
        }
        if var catalog = cachedReaderTheme(account: account) {
            catalog.availableFonts.removeAll { $0 == id }
            catalog.availableFontNames?.removeValue(forKey: id)
            catalog.ownedAccountFontIDs?.remove(id)
            catalog.instanceFontIDs?.remove(id)
            try? saveCachedReaderTheme(catalog, account: account)
        }
    }

    func exportAccountFont(_ id: String) async throws -> CatalogFile {
        let request = try request(["fonts", id, "file"], query: [URLQueryItem(name: "download", value: "1")])
        let (file, response) = try await session.download(for: request)
        try check(response)
        let copy = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
        try FileManager.default.moveItem(at: file, to: copy)
        return CatalogFile(url: copy, filename: response.suggestedFilename ?? id)
    }

    func uploadThemeAsset(_ file: URL, assetID: String = UUID().uuidString) async throws -> ReaderContentImage {
        struct Asset: Decodable {
            let assetId: String
            let fileName: String
            let mime: String
            let size: Int
        }
        let access = file.startAccessingSecurityScopedResource()
        defer { if access { file.stopAccessingSecurityScopedResource() } }
        guard let source = CGImageSourceCreateWithURL(file as CFURL, nil),
              let identifier = CGImageSourceGetType(source), let type = UTType(identifier as String),
              [.jpeg, .png, .webP].contains(type), let mime = type.preferredMIMEType else {
            throw ReaderServiceError.invalidInput
        }
        let asset: Asset = try await uploadCatalogForm(["reading-themes", "assets"], textFields: ["assetId": assetID],
            files: [CatalogUploadPart(name: "file", file: file, mime: mime)])
        return ReaderContentImage(id: asset.assetId, kind: "image", name: asset.fileName, mimeType: asset.mime,
                                  size: asset.size, url: "/api/v1/reading-themes/assets/\(asset.assetId)")
    }

    func exportAccountFonts(ids: [String]) async throws -> CatalogFile {
        guard let account else { throw ServerError.status(401) }
        var request = try request(["fonts", "export"])
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONEncoder().encode(["ids": ids])
        let (file, response) = try await session.download(for: request)
        try check(response, data: (response as? HTTPURLResponse)?.statusCode == 200 ? nil : try? Data(contentsOf: file))
        guard self.account == account, !Task.isCancelled else { throw CancellationError() }
        let copy = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString + ".zip")
        try FileManager.default.moveItem(at: file, to: copy)
        let name = (response.suggestedFilename ?? "bookdock-fonts.zip") as NSString
        return CatalogFile(url: copy, filename: name.lastPathComponent)
    }

    func editAccountThemes(_ edit: (inout [String: Any]) throws -> Void) async throws -> String {
        struct Settings: Decodable { let customThemes: String? }
        guard let account else { throw ServerError.status(401) }
        for attempt in 0..<3 {
            let previous: Settings = try await get(["settings"])
            var library = try ReadingResources.themeLibraryObject(previous.customThemes)
            try edit(&library)
            let next = try ReaderTheme.serialize(library)
            guard self.account == account else { throw ServerError.status(403) }
            do {
                let result: Settings = try await readingMutation("PUT", ["settings"], [
                    "customThemes": next, "expectedCustomThemes": previous.customThemes.map { $0 as Any } ?? NSNull()
                ])
                guard self.account == account else { throw ServerError.status(403) }
                let updated = result.customThemes ?? next
                var cached = cachedReaderTheme(account: account) ?? ReaderTheme()
                cached.customThemes = updated
                try saveCachedReaderTheme(cached, account: account)
                return updated
            } catch let error as ServerError where error.httpStatus == 409 && attempt < 2 {
                continue
            }
        }
        throw ServerError.status(409)
    }
}
