import Combine
import OSLog
import SwiftUI
import WebKit

final class ReaderControls: ObservableObject {
    struct Chapter {
        let title: String
        let href: String
        var depth: Int = 0
    }

    struct SearchMatch: Decodable, Identifiable {
        let cfi: String
        let title: String?
        let text: String
        var id: String { cfi }
    }

    struct Layout {
        let fontSize: Int
        let lineHeight: Double
        let scrolling: Bool
        let background: Color?
        let values: [String: Any]

        private static func color(_ raw: Any?) -> Color? {
            guard let raw = raw as? String, raw.count == 7, raw.first == "#",
                  let value = UInt32(raw.dropFirst(), radix: 16) else { return nil }
            return Color(red: Double((value >> 16) & 255) / 255, green: Double((value >> 8) & 255) / 255,
                         blue: Double(value & 255) / 255)
        }

        init?(_ raw: Any?) {
            guard let fields = raw as? [String: Any], let size = fields["fontSize"] as? Double,
                  (12...64).contains(size), let lineHeight = fields["lineHeight"] as? Double,
                  (1...3).contains(lineHeight), let scrolling = fields["scrolling"] as? Bool else { return nil }
            fontSize = Int(size.rounded())
            self.lineHeight = lineHeight
            self.scrolling = scrolling
            background = Self.color(fields["background"])
            values = fields
        }
    }

    @Published var layout: Layout?
    @Published var ready = false
    @Published var chapters: [Chapter] = []
    @Published var position: ReaderAnchor?
    @Published var selection: ReaderAnchor?
    @Published var selectionRect: CGRect?
    @Published var matches: [SearchMatch] = []
    @Published var searching = false
    @Published var searchFailed = false
    private(set) var searchGeneration = 0
    weak var view: WKWebView?

    func navigate(_ action: String, chapter: Chapter? = nil) {
        command(action, chapter?.href ?? "")
    }

    func seek(to fraction: Double) {
        command("fraction", min(1, max(0, fraction)))
    }

    func clearSelection() {
        selection = nil
        selectionRect = nil
        command("clearSelection", "")
    }

    func command(_ action: String, _ value: any Encodable) {
        struct Arguments: Encodable {
            let action: String
            let value: any Encodable

            func encode(to encoder: Encoder) throws {
                var box = encoder.unkeyedContainer()
                try box.encode(action)
                try value.encode(to: box.superEncoder())
            }
        }
        guard ready, let arguments = try? JSONEncoder().encode(Arguments(action: action, value: value)),
              let json = String(data: arguments, encoding: .utf8) else { return }
        view?.evaluateJavaScript("(([action, value]) => { void window.bookdockReader[action](value) })(\(json))")
    }

    func applyAppearance(_ appearance: ReaderAppearance, theme: ReaderTheme?) {
        struct Update: Encodable {
            let appearance: ReaderAppearance
            let source: ReaderTheme?
        }
        command("appearance", Update(appearance: appearance, source: theme))
    }

    func resolveTheme(_ id: String, source: ReaderTheme, systemDark: Bool, forBook: Bool, apply: @escaping ([String: Any]) -> Void) {
        resolveAppearancePatch(kind: "theme", id: id, mode: nil, source: source, systemDark: systemDark, forBook: forBook, apply: apply)
    }

    func resolveAppearancePatch(
        kind: String,
        id: String?,
        mode: String?,
        source: ReaderTheme,
        systemDark: Bool,
        forBook: Bool,
        apply: @escaping ([String: Any]) -> Void
    ) {
        struct Action: Encodable {
            let kind: String
            let id: String?
            let mode: String?
        }
        struct Request: Encodable {
            let source: ReaderTheme
            let systemDark: Bool
            let action: Action
            let forBook: Bool
        }
        let request = Request(
            source: source,
            systemDark: systemDark,
            action: Action(kind: kind, id: id, mode: mode),
            forBook: forBook
        )
        guard ready, let data = try? JSONEncoder().encode(request),
              let json = String(data: data, encoding: .utf8) else { return }
        view?.evaluateJavaScript("window.bookdockReader.appearancePatch(\(json))") { value, _ in
            if let fields = value as? [String: Any] { apply(fields) }
        }
    }

    func showMarks(_ marks: [ReaderMark], revision: String) {
        let visible = marks.compactMap { mark -> [String: String]? in
            guard mark.type != .bookmark, let cfi = mark.navigation(in: revision) else { return nil }
            return ["value": cfi + "|" + mark.id, "color": mark.color, "style": mark.style]
        }
        command("marks", visible)
    }

    func search(_ query: String) {
        guard ready, !searching, !query.isEmpty else { return }
        struct Query: Encodable { let query: String; let generation: Int }
        searchGeneration += 1
        matches = []
        searchFailed = false
        searching = true
        command("search", Query(query: query, generation: searchGeneration))
    }

}

struct PublicationReader: UIViewRepresentable {
    enum TapZone: String {
        case left, center, right
    }

    let publication: ReadingPublication
    let controls: ReaderControls
    let appearance: ReaderAppearance
    let progress: ReaderProgress?
    let pendingPosition: String?
    let theme: ReaderTheme?
    let server: BookDockServer?
    let onFailure: (String) -> Void
    var onTapZone: ((TapZone) -> Void)? = nil
    var onNavigationFailure: (() -> Void)? = nil

    func makeCoordinator() -> Coordinator { Coordinator(reader: self) }

    func makeUIView(context: Context) -> WKWebView {
        makeWebView(coordinator: context.coordinator)
    }

    private func makeWebView(coordinator: Coordinator) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.setURLSchemeHandler(coordinator, forURLScheme: "bookdock-reader")
        configuration.userContentController.addScriptMessageHandler(coordinator, contentWorld: .page, name: "reader")

        struct Input: Encodable {
            let conversion: DeviceBook?
            let title: String
            let format: String
            let position: String
            let appearance: ReaderAppearance
            let progress: ReaderProgress?
            let theme: ReaderTheme?
            let validatingImport: Bool
            let fileName: String?
            let normalizeTitle: Bool
            let online: Bool
        }
        let input = Input(conversion: publication.conversion, title: publication.title, format: publication.format,
                          position: pendingPosition ?? UserDefaults.standard.string(forKey: publication.positionKey) ?? "",
                          appearance: appearance, progress: pendingPosition == nil ? progress : nil, theme: theme,
                          validatingImport: coordinator.importDirectory != nil, fileName: coordinator.importFileName,
                          normalizeTitle: publication.normalizeTitle, online: publication.manifest != nil)
        if let data = try? JSONEncoder().encode(input), let json = String(data: data, encoding: .utf8) {
            configuration.userContentController.addUserScript(WKUserScript(
                source: "window.publicationInput = \(json)",
                injectionTime: .atDocumentStart, forMainFrameOnly: true
            ))
        }

        let frame = coordinator.importDirectory == nil ? .zero : CGRect(x: 0, y: 0, width: 390, height: 844)
        let view = WKWebView(frame: frame, configuration: configuration)
        view.navigationDelegate = coordinator
        controls.view = view
        WKContentRuleListStore.default().compileContentRuleList(
            forIdentifier: "BookDockPublicationNetwork-v1",
            encodedContentRuleList: #"""
            [
              {"trigger":{"url-filter":"^https?:"},"action":{"type":"block"}},
              {"trigger":{"url-filter":"^wss?:"},"action":{"type":"block"}},
              {"trigger":{"url-filter":"^ftp:"},"action":{"type":"block"}}
            ]
            """#
        ) { [weak view, weak coordinator] rules, error in
            guard let view, let coordinator, !coordinator.closed else { return }
            guard let rules else {
                coordinator.fail(error?.localizedDescription)
                return
            }
            view.configuration.userContentController.add(rules)
            view.load(URLRequest(url: URL(string: "bookdock-reader://reader/reader.html")!))
        }
        return view
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    static func dismantleUIView(_ view: WKWebView, coordinator: Coordinator) {
        coordinator.closed = true
        coordinator.cancelEntryRequests()
        coordinator.reader.controls.view = nil
        view.stopLoading()
        view.configuration.userContentController.removeScriptMessageHandler(forName: "reader", contentWorld: .page)
    }

    static func validateImport(_ staged: DevicePublicationImport, normalizeTitle: Bool) async throws -> DeviceBookMetadata {
        let reader = PublicationReader(publication: staged.validationPublication(normalizeTitle: normalizeTitle), controls: ReaderControls(),
            appearance: ReaderAppearance(), progress: nil, pendingPosition: nil, theme: nil, server: nil, onFailure: { _ in })
        let coordinator = Coordinator(reader: reader, importDirectory: staged.directory, importFileName: staged.book.fileName)
        let view = reader.makeWebView(coordinator: coordinator)
        defer { dismantleUIView(view, coordinator: coordinator) }
        let timeout = Task { @MainActor in
            do {
                try await Task.sleep(nanoseconds: 180_000_000_000)
                coordinator.finishValidation(.failure(URLError(.timedOut)))
            } catch {}
        }
        defer { timeout.cancel() }
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                coordinator.validation = continuation
                if Task.isCancelled { coordinator.finishValidation(.failure(CancellationError())) }
            }
        } onCancel: {
            Task { @MainActor in coordinator.finishValidation(.failure(CancellationError())) }
        }
    }

    final class Coordinator: NSObject, WKURLSchemeHandler, WKScriptMessageHandlerWithReply, WKNavigationDelegate {
        let reader: PublicationReader
        let importDirectory: URL?
        let importFileName: String?
        var validation: CheckedContinuation<DeviceBookMetadata, any Error>?
        var closed = false
        private var ready = false
        private var written: [String: Int] = [:]
        private var entryRequests: [ObjectIdentifier: Task<Void, Never>] = [:]
        private let log = Logger(subsystem: "local.bookdock.BookDock", category: "Reader")

        init(reader: PublicationReader, importDirectory: URL? = nil, importFileName: String? = nil) {
            self.reader = reader
            self.importDirectory = importDirectory
            self.importFileName = importFileName
        }

        func finishValidation(_ result: Result<DeviceBookMetadata, any Error>) {
            let continuation = validation
            validation = nil
            continuation?.resume(with: result)
        }

        func fail(_ message: String? = nil) {
            if let message { log.error("Publication failed: \(message, privacy: .private)") }
            if importDirectory != nil {
                finishValidation(.failure(PublicationError.invalid))
            } else if !closed {
                reader.controls.ready = false
                reader.onFailure(PublicationError.invalid.localizedDescription)
            }
        }

        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { fail() }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            fail(error.localizedDescription)
        }

        func webView(_ webView: WKWebView, decidePolicyFor navigation: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            let url = navigation.request.url
            let main = navigation.targetFrame?.isMainFrame
            if main == true, url?.absoluteString == "bookdock-reader://reader/reader.html" {
                decisionHandler(.allow)
            } else if main == false, ["blob", "about"].contains(url?.scheme ?? "") {
                decisionHandler(.allow)
            } else {
                decisionHandler(.cancel)
            }
        }

        func webView(_ webView: WKWebView, start task: any WKURLSchemeTask) {
            guard !closed, let url = task.request.url, url.host == "reader",
                  let root = Bundle.main.resourceURL?.resolvingSymlinksInPath().standardizedFileURL else {
                task.didFailWithError(URLError(.badURL))
                return
            }
            let path = String(url.path.dropFirst())
            if let manifest = reader.publication.manifest, task.request.httpMethod == "GET" {
                if path == "publication-manifest" {
                    send(data: manifest.data, mime: "application/json", to: task, url: url)
                    return
                }
                if path == "publication-entry",
                   let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
                   let index = query.first(where: { $0.name == "index" })?.value.flatMap(Int.init),
                   manifest.entries.indices.contains(index) {
                    let entry = manifest.entries[index]
                    let prefetch = query.contains { $0.name == "prefetch" && $0.value == "1" }
                    if !prefetch || entry.size <= 256 * 1024 {
                        requestEntry(entry, prefetch: prefetch, task: task, url: url)
                        return
                    }
                }
            }
            let file = root.appendingPathComponent(path).resolvingSymlinksInPath().standardizedFileURL
            let asset: URL
            let mime: String
            switch path {
            case "reader.html": asset = file; mime = "text/html"
            case "reader.js", "reader-core.js", "reader-appearance.js", "reader-highlight-worker.js": asset = file; mime = "text/javascript"
            case "publication":
                guard let input = reader.publication.input else {
                    task.didFailWithError(URLError(.fileDoesNotExist))
                    return
                }
                asset = input
                mime = reader.publication.conversion == nil ? "application/epub+zip" : "text/plain"
            case _ where file.path.hasPrefix(root.path + "/foliate-js/") && file.pathExtension == "js":
                asset = file; mime = "text/javascript"
            default:
                task.didFailWithError(URLError(.fileDoesNotExist))
                return
            }

            do {
                let size = try asset.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
                guard size > 0, size <= ReadingPublication.maxFileSize else { throw PublicationError.size }
                let handle = try FileHandle(forReadingFrom: asset)
                defer { try? handle.close() }
                task.didReceive(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: [
                    "Content-Type": mime, "Content-Length": String(size), "Access-Control-Allow-Origin": "*"
                ])!)
                while let chunk = try handle.read(upToCount: 512 * 1024), !chunk.isEmpty {
                    task.didReceive(chunk)
                }
                task.didFinish()
            } catch {
                task.didFailWithError(error)
            }
        }

        private func send(data: Data, mime: String, to task: any WKURLSchemeTask, url: URL, status: Int = 200) {
            task.didReceive(HTTPURLResponse(url: url, statusCode: status, httpVersion: nil, headerFields: [
                "Content-Type": mime, "Content-Length": String(data.count), "Access-Control-Allow-Origin": "*",
                "Cache-Control": "no-store"
            ])!)
            if !data.isEmpty { task.didReceive(data) }
            task.didFinish()
        }

        private func requestEntry(_ entry: ServerPublicationManifest.Entry, prefetch: Bool,
                                  task: any WKURLSchemeTask, url: URL) {
            guard let server = reader.server else {
                task.didFailWithError(URLError(.userAuthenticationRequired))
                return
            }
            let id = ObjectIdentifier(task)
            entryRequests[id] = Task { @MainActor [weak self] in
                guard let self else { return }
                defer { entryRequests.removeValue(forKey: id) }
                do {
                    let (data, mime) = try await server.publicationEntry(entry, content: reader.publication.content, prefetch: prefetch)
                    guard !closed, !Task.isCancelled else { return }
                    send(data: data, mime: mime, to: task, url: url)
                } catch let error as ServerError {
                    guard !closed, !Task.isCancelled else { return }
                    if let status = error.httpStatus {
                        let payload = (try? JSONEncoder().encode(["code": error.code ?? ""])) ?? Data()
                        send(data: payload, mime: "application/json", to: task, url: url, status: status)
                        if status == 401 || status == 403 || error.code == "BOOK_NOT_FOUND"
                            || error.code == "READER_REVISION_CHANGED" {
                            reader.controls.ready = false
                            reader.onFailure(error.localizedDescription)
                            cancelEntryRequests()
                        }
                    } else {
                        task.didFailWithError(error)
                    }
                } catch {
                    if !closed, !Task.isCancelled { task.didFailWithError(error) }
                }
            }
        }

        func cancelEntryRequests() {
            for request in entryRequests.values { request.cancel() }
        }

        func webView(_ webView: WKWebView, stop task: any WKURLSchemeTask) {
            entryRequests.removeValue(forKey: ObjectIdentifier(task))?.cancel()
        }

        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage,
                                   replyHandler: @escaping (Any?, String?) -> Void) {
            guard !closed, message.frameInfo.isMainFrame,
                  message.frameInfo.request.url?.absoluteString == "bookdock-reader://reader/reader.html",
                  let body = message.body as? [String: Any], let type = body["type"] as? String else {
                replyHandler(nil, "Invalid reader message")
                return
            }
            if type == "theme-resource", let server = reader.server,
               let kind = body["kind"] as? String, let id = body["id"] as? String {
                Task { @MainActor in
                    do {
                        let cacheOnly = body["cacheOnly"] as? Bool == true
                        let asset = try await server.readerThemeResource(
                            kind: kind, id: id, offline: cacheOnly || reader.publication.usingDownload)
                        replyHandler(["mime": asset.mime, "base64": asset.data.base64EncodedString()], nil)
                    } catch {
                        replyHandler(nil, "Theme resource unavailable")
                    }
                }
                return
            }
            do {
                switch type {
                case "chunk": try receiveChunk(body)
                case "validated":
                    guard importDirectory != nil, let values = body["metadata"],
                          JSONSerialization.isValidJSONObject(values) else { throw PublicationError.invalid }
                    let data = try JSONSerialization.data(withJSONObject: values)
                    guard data.count <= 256 * 1024 else { throw PublicationError.size }
                    let metadata = try JSONDecoder().decode(DeviceBookMetadata.self, from: data)
                    ready = true
                    finishValidation(.success(metadata))
                case "ready":
                    guard !ready, importDirectory == nil else { throw PublicationError.invalid }
                    ready = true
                    reader.controls.chapters = (body["chapters"] as? [[String: Any]] ?? []).compactMap { entry in
                        guard let title = entry["title"] as? String, let href = entry["href"] as? String else { return nil }
                        let depth = (entry["depth"] as? Int) ?? (entry["depth"] as? NSNumber)?.intValue ?? 0
                        return ReaderControls.Chapter(title: title, href: href, depth: max(0, depth))
                    }
                    reader.controls.layout = ReaderControls.Layout(body["layout"])
                    reader.controls.ready = true
                    log.info("Publication ready")
                case "position":
                    guard ready, let position = body["position"] as? String, position.count <= 16_384,
                          position.hasPrefix("epubcfi(") else { throw PublicationError.invalid }
                    let fraction = body["fraction"] as? Double
                    let validFraction = fraction.flatMap { (0...1).contains($0) ? $0 : nil }
                    reader.controls.position = ReaderAnchor(cfi: position, chapter: body["chapter"] as? String,
                                                            fraction: validFraction)
                    UserDefaults.standard.set(position, forKey: reader.publication.positionKey)
                case "selection":
                    if let cfi = body["cfi"] as? String, cfi.hasPrefix("epubcfi("), cfi.count <= 10_000,
                       let text = body["text"] as? String, !text.isEmpty, text.utf16.count <= 100_000 {
                        reader.controls.selection = ReaderAnchor(cfi: cfi, text: text, chapter: body["chapter"] as? String)
                        if let rect = body["rect"] as? [String: Double],
                           let x = rect["x"], let y = rect["y"],
                           let width = rect["width"], let height = rect["height"] {
                            reader.controls.selectionRect = CGRect(x: x, y: y, width: width, height: height)
                        } else {
                            reader.controls.selectionRect = nil
                        }
                    } else {
                        reader.controls.selection = nil
                        reader.controls.selectionRect = nil
                    }
                case "search":
                    guard body["generation"] as? Int == reader.controls.searchGeneration else { break }
                    let results = try JSONSerialization.data(withJSONObject: body["matches"] ?? [])
                    let matches = try JSONDecoder().decode([ReaderControls.SearchMatch].self, from: results)
                    var unique = Set<String>()
                    reader.controls.matches = matches.filter { unique.insert($0.cfi).inserted }
                    reader.controls.searchFailed = body["failed"] as? Bool ?? false
                    reader.controls.searching = false
                case "appearance-layout":
                    reader.controls.layout = ReaderControls.Layout(body["layout"])
                case "tap":
                    if let raw = body["zone"] as? String, let zone = TapZone(rawValue: raw) {
                        reader.onTapZone?(zone)
                    }
                case "failed": fail(body["reason"] as? String)
                case "navigation-failed":
                    if ready && reader.controls.ready { reader.onNavigationFailure?() }
                default: throw PublicationError.invalid
                }
                replyHandler(true, nil)
            } catch {
                replyHandler(nil, error.localizedDescription)
            }
        }

        private func receiveChunk(_ body: [String: Any]) throws {
            let names = ["epub": "book.epub", "text": "normalized.txt", "facts": "txt.json"]
            guard !ready, reader.publication.conversion != nil,
                  let directory = importDirectory,
                  let kind = body["kind"] as? String, let name = names[kind],
                  let offset = body["offset"] as? Int, offset == written[kind, default: 0],
                  let base64 = body["base64"] as? String, base64.count <= 350_000,
                  let bytes = Data(base64Encoded: base64), !bytes.isEmpty,
                  offset + bytes.count <= ReadingPublication.maxFileSize else { throw PublicationError.size }
            let destination = directory.appendingPathComponent(name)
            if offset == 0 {
                try bytes.write(to: destination, options: .withoutOverwriting)
            } else {
                let file = try FileHandle(forWritingTo: destination)
                defer { try? file.close() }
                try file.seek(toOffset: UInt64(offset))
                try file.write(contentsOf: bytes)
            }
            written[kind] = offset + bytes.count
        }
    }
}
