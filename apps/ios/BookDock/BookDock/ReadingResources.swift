import Foundation
import ImageIO
import UniformTypeIdentifiers

struct DeviceReadingFont: Codable, Identifiable {
    let id: String
    let name: String
    let filename: String
    let mime: String
}

enum ReadingResources {
    static var directory: URL { .applicationSupportDirectory.appending(component: "BookDock/ReadingResources") }
    private static var fontsFile: URL { directory.appending(component: "fonts.json") }
    private static var themesFile: URL { directory.appending(component: "themes.json") }

    static func deviceFonts() throws -> [DeviceReadingFont] {
        do { return try JSONDecoder().decode([DeviceReadingFont].self, from: Data(contentsOf: fontsFile)) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile { return [] }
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
        let entry = DeviceReadingFont(id: id, name: url.deletingPathExtension().lastPathComponent,
                                      filename: url.lastPathComponent, mime: mime)
        var fonts = try deviceFonts()
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let destination = directory.appending(component: id)
        try FileManager.default.copyItem(at: url, to: destination)
        fonts.append(entry)
        do { try JSONEncoder().encode(fonts).write(to: fontsFile, options: .atomic) }
        catch { try? FileManager.default.removeItem(at: destination); throw error }
        return entry
    }

    static func removeDeviceFont(_ id: String) throws {
        var fonts = try deviceFonts()
        guard fonts.contains(where: { $0.id == id }) else { return }
        fonts.removeAll { $0.id == id }
        try JSONEncoder().encode(fonts).write(to: fontsFile, options: .atomic)
        try? FileManager.default.removeItem(at: directory.appending(component: id))
    }

    static func reorderDeviceFonts(_ ids: [String]) throws {
        let fonts = try deviceFonts()
        guard ids.count == fonts.count, Set(ids) == Set(fonts.map(\.id)) else { throw ReaderServiceError.invalidInput }
        let index = Dictionary(uniqueKeysWithValues: fonts.map { ($0.id, $0) })
        try JSONEncoder().encode(ids.compactMap { index[$0] }).write(to: fontsFile, options: .atomic)
    }

    static func exportDeviceFont(_ id: String) throws -> CatalogFile {
        guard let entry = try deviceFonts().first(where: { $0.id == id }) else { throw ReaderServiceError.unavailable }
        let url = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
        try FileManager.default.copyItem(at: directory.appending(component: id), to: url)
        return CatalogFile(url: url, filename: entry.filename)
    }

    static func resource(kind: String, id: String) throws -> ReaderThemeResource {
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

    func uploadFont(_ url: URL) async throws -> ServiceJSON {
        try await uploadCatalogForm(["fonts"], files: [CatalogUploadPart(name: "file", file: url, mime: "application/octet-stream")])
    }

    func deleteFont(_ id: String) async throws { try await bookLifecycle("DELETE", ["fonts", id]) }

    func reorderAccountFonts(_ ids: [String]) async throws {
        struct FontSettings: Decodable { let fontOrder: [String]? }
        guard let account else { throw ServerError.status(401) }
        let settings: FontSettings = try await get(["settings"])
        guard self.account == account else { throw ServerError.status(403) }
        let order = ReaderTheme.replacingAccountFontOrder(settings.fontOrder ?? [], with: ids)
        let _: ServiceJSON = try await readingMutation("PUT", ["settings"], ["fontOrder": order])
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
                let key = readerThemeCacheKey(account)
                var cached = UserDefaults.standard.data(forKey: key)
                    .flatMap { try? JSONDecoder().decode(ReaderTheme.self, from: $0) } ?? ReaderTheme()
                cached.customThemes = updated
                UserDefaults.standard.set(try JSONEncoder().encode(cached), forKey: key)
                return updated
            } catch let error as ServerError where error.httpStatus == 409 && attempt < 2 {
                continue
            }
        }
        throw ServerError.status(409)
    }
}
