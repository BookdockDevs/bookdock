import CryptoKit
import Foundation
import WebKit

final class ThemePackageBridge: NSObject, WKURLSchemeHandler, WKScriptMessageHandlerWithReply {
    private static let address = URL(string: "bookdock-themes://package/index.html")!
    private let directory: URL
    private let input: URL?
    private var library: String?
    private var selection: [String: [String]]?
    private var selectedAssets: [String: ReaderThemeResource] = [:]
    private let legado: Bool
    private var result: CheckedContinuation<String?, Error>?
    private var view: WKWebView?
    private var timeout: Task<Void, Never>?
    private var bytes: [String: Int] = [:]

    private init(directory: URL, input: URL?, legado: Bool = false) {
        self.directory = directory
        self.input = input
        self.legado = legado
        library = legado ? nil : ReadingResources.deviceThemes()
    }

    static func readLegado(_ file: URL) async throws -> DeviceHistoryImport.Preview {
        let accessing = file.startAccessingSecurityScopedResource()
        defer { if accessing { file.stopAccessingSecurityScopedResource() } }
        guard let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize,
              (1...64 * 1024 * 1024).contains(size) else { throw PublicationError.size }
        let stage = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: stage) }
        _ = try await ThemePackageBridge(directory: stage, input: file, legado: true).run()
        return try await DeviceHistoryImport.preview(directory: stage)
    }

    static func importPackage(_ file: URL) async throws {
        let accessing = file.startAccessingSecurityScopedResource()
        defer { if accessing { file.stopAccessingSecurityScopedResource() } }
        guard (try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0) <= 256 * 1024 * 1024 else {
            throw PublicationError.size
        }
        let stage = try temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: stage) }
        let bridge = ThemePackageBridge(directory: stage, input: file)
        guard let library = try await bridge.run() else { throw PublicationError.invalid }
        guard ReadingResources.deviceThemes() == bridge.library else { throw ReaderServiceError.busy }
        try FileManager.default.createDirectory(at: ReadingResources.directory, withIntermediateDirectories: true)
        var added: [URL] = []
        do {
            for id in bridge.bytes.keys {
                let destination = ReadingResources.directory.appending(component: id)
                if !FileManager.default.fileExists(atPath: destination.path) {
                    try FileManager.default.moveItem(at: stage.appending(component: id), to: destination)
                    added.append(destination)
                }
            }
            try ReadingResources.editDeviceThemes { $0 = try ReadingResources.themeLibraryObject(library) }
        } catch {
            for file in added { try? FileManager.default.removeItem(at: file) }
            throw error
        }
    }

    static func exportPackage(keys: Set<ReaderResourceKey>?, raw: String? = nil, server: BookDockServer? = nil) async throws -> CatalogFile {
        let stage = try temporaryDirectory()
        do {
            let bridge = ThemePackageBridge(directory: stage, input: nil)
            let account = server?.account
            if let keys {
                guard !keys.isEmpty else { throw PublicationError.invalid }
                bridge.library = raw
                let selected = Dictionary(grouping: keys, by: \.kind).mapValues { $0.map(\.id) }
                bridge.selection = selected
                let library = try ReadingResources.themeLibraryObject(raw)
                var palettes = Set(selected["palettes"] ?? [])
                var styles = Set(selected["css"] ?? [])
                let themes = Set(selected["themes"] ?? [])
                for theme in library["themes"] as? [[String: Any]] ?? [] {
                    guard let id = theme["id"] as? String, themes.contains(id),
                          let cards = theme["cards"] as? [String: Any] else { continue }
                    if let id = cards["paletteId"] as? String { palettes.insert(id) }
                    if let id = cards["cssId"] as? String { styles.insert(id) }
                }
                var ids = Set<String>()
                for palette in library["palettes"] as? [[String: Any]] ?? [] {
                    if let id = palette["id"] as? String, palettes.contains(id),
                       let wallpaper = palette["wallpaperAssetId"] as? String { ids.insert(wallpaper) }
                }
                for style in library["css"] as? [[String: Any]] ?? [] {
                    guard let id = style["id"] as? String, styles.contains(id) else { continue }
                    for asset in style["assets"] as? [[String: Any]] ?? [] {
                        if let id = asset["id"] as? String { ids.insert(id) }
                    }
                }
                var remaining = 256 * 1024 * 1024
                for id in ids {
                    let resource: ReaderThemeResource
                    if let server, !id.hasPrefix("device-") {
                        guard let account, server.account == account else { throw ServerError.status(403) }
                        resource = try await server.readerThemeResource(kind: "image", id: id)
                    } else {
                        resource = try await Task.detached { try ReadingResources.resource(kind: "image", id: id) }.value
                    }
                    remaining -= resource.data.count
                    guard remaining >= 0 else { throw PublicationError.size }
                    bridge.selectedAssets[id] = resource
                }
            }
            _ = try await bridge.run()
            let url = stage.appending(component: "package.zip")
            guard FileManager.default.fileExists(atPath: url.path) else { throw PublicationError.invalid }
            guard server?.account == account else { throw ServerError.status(403) }
            let source = Set(keys?.map(\.scope) ?? []).count > 1 ? "mixed" : keys?.first?.scope.rawValue ?? "device"
            let name = "bookdock-\(source)-themes.zip"
            let destination = stage.appending(component: name)
            try FileManager.default.moveItem(at: url, to: destination)
            return CatalogFile(url: destination, filename: name)
        } catch {
            try? FileManager.default.removeItem(at: stage)
            throw error
        }
    }

    private static func temporaryDirectory() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: false)
        return url
    }

    private func run() async throws -> String? {
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                if Task.isCancelled { continuation.resume(throwing: CancellationError()); return }
                result = continuation
                let config = WKWebViewConfiguration()
                config.websiteDataStore = .nonPersistent()
                config.setURLSchemeHandler(self, forURLScheme: Self.address.scheme!)
                config.userContentController.addScriptMessageHandler(self, contentWorld: .page, name: "themePackage")
                let view = WKWebView(frame: .zero, configuration: config)
                self.view = view
                view.load(URLRequest(url: Self.address))
                timeout = Task { [weak self] in
                    do { try await Task.sleep(for: .seconds(120)) } catch { return }
                    self?.finish(.failure(URLError(.timedOut)))
                }
            }
        } onCancel: {
            Task { @MainActor [weak self] in self?.finish(.failure(CancellationError())) }
        }
    }

    private func finish(_ value: Result<String?, Error>) {
        guard let result else { return }
        self.result = nil
        timeout?.cancel()
        timeout = nil
        view?.configuration.userContentController.removeScriptMessageHandler(forName: "themePackage", contentWorld: .page)
        view?.stopLoading()
        view = nil
        result.resume(with: value)
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage,
                               replyHandler: @escaping (Any?, String?) -> Void) {
        guard message.webView === view, message.frameInfo.isMainFrame, message.frameInfo.request.url == Self.address,
              let body = message.body as? [String: Any], let action = body["type"] as? String else {
            replyHandler(nil, "Invalid package message")
            return
        }
        do {
            switch action {
            case "chunk":
                guard let name = body["name"] as? String, let start = body["offset"] as? Int,
                      let text = body["bytes"] as? String, text.count <= 350_000,
                      let chunk = Data(base64Encoded: text), !chunk.isEmpty, start == bytes[name, default: 0] else {
                    throw PublicationError.invalid
                }
                let limit: Int
                if legado && ["bookshelf.json", "bookmark.json", "readRecord.json"].contains(name) { limit = NativeDomain.limits.legadoEntryBytes }
                else if !legado && name.range(of: #"^hash-[0-9]{1,6}$"#, options: .regularExpression) != nil { limit = 20 * 1024 * 1024 }
                else if input == nil && name == "package.zip" { limit = 256 * 1024 * 1024 }
                else if !legado && input != nil && name.range(of: #"^device-[a-f0-9]{64}$"#, options: .regularExpression) != nil {
                    limit = 20 * 1024 * 1024
                } else { throw PublicationError.invalid }
                guard start + chunk.count <= limit else { throw PublicationError.size }
                let file = directory.appending(component: name)
                if start == 0 { try chunk.write(to: file, options: .withoutOverwriting) }
                else {
                    let handle = try FileHandle(forWritingTo: file)
                    defer { try? handle.close() }
                    try handle.seekToEnd()
                    try handle.write(contentsOf: chunk)
                }
                bytes[name] = start + chunk.count
                guard bytes.values.reduce(0, +) <= 512 * 1024 * 1024 else { throw PublicationError.size }
                replyHandler(true, nil)
            case "hash":
                guard let name = body["name"] as? String, name.hasPrefix("hash-"), bytes[name] != nil else {
                    throw PublicationError.invalid
                }
                let file = directory.appending(component: name)
                let data = try Data(contentsOf: file, options: .mappedIfSafe)
                let checksum = SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
                try FileManager.default.removeItem(at: file)
                bytes.removeValue(forKey: name)
                replyHandler(checksum, nil)
            case "done":
                replyHandler(true, nil)
                finish(.success(body["library"] as? String))
            case "error":
                replyHandler(true, nil)
                finish(.failure(ReaderServiceError.instance(code: "THEME_PACKAGE", message: body["message"] as? String ?? "")))
            default:
                throw PublicationError.invalid
            }
        } catch {
            replyHandler(nil, "Cannot process resource package")
            finish(.failure(error))
        }
    }

    func webView(_ webView: WKWebView, start task: any WKURLSchemeTask) {
        guard let url = task.request.url, url.host == "package", task.request.httpMethod == "GET" else {
            task.didFailWithError(URLError(.badURL))
            return
        }
        do {
            let data: Data
            let mime: String
            switch url.path {
            case "/index.html":
                let assets = input == nil ? (try? FileManager.default.contentsOfDirectory(atPath: ReadingResources.directory.path)) ?? [] : []
                let files = assets.filter { $0.range(of: #"^device-[a-f0-9]{64}$"#, options: .regularExpression) != nil }
                let request: [String: Any] = ["operation": legado ? "legado" : (input == nil ? "export" : "import"), "assets": selection == nil ? files : Array(selectedAssets.keys),
                                              "selection": selection.map { $0 as Any } ?? NSNull(),
                                              "library": library.map { $0 as Any } ?? NSNull()]
                let value = try JSONSerialization.data(withJSONObject: request)
                let safe = String(decoding: value, as: UTF8.self).replacingOccurrences(of: "<", with: "\\u003c")
                data = Data("""
                    <!doctype html><meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'self' 'unsafe-inline'; img-src blob:">
                    <script src="native-theme-package.js"></script><script>BookDockThemePackage.run(\(safe))</script>
                    """.utf8)
                mime = "text/html"
            case "/native-theme-package.js":
                guard let bundle = Bundle.main.url(forResource: "native-theme-package", withExtension: "js") else {
                    throw PublicationError.invalid
                }
                data = try Data(contentsOf: bundle)
                mime = "text/javascript"
            case "/input":
                guard let input else { throw PublicationError.invalid }
                data = try Data(contentsOf: input, options: .mappedIfSafe)
                mime = "application/zip"
            case let path where path.hasPrefix("/asset/") && input == nil:
                let id = String(path.dropFirst(7))
                let resource: ReaderThemeResource
                if selection != nil {
                    guard let selected = selectedAssets[id] else { throw PublicationError.invalid }
                    resource = selected
                } else {
                    resource = try ReadingResources.resource(kind: "image", id: id)
                }
                data = resource.data
                mime = resource.mime
            default:
                throw PublicationError.invalid
            }
            let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil,
                headerFields: ["Content-Type": mime, "Content-Length": String(data.count), "Access-Control-Allow-Origin": "*"])!
            task.didReceive(response)
            task.didReceive(data)
            task.didFinish()
        } catch {
            task.didFailWithError(error)
            finish(.failure(error))
        }
    }

    func webView(_ webView: WKWebView, stop task: any WKURLSchemeTask) {}
}
