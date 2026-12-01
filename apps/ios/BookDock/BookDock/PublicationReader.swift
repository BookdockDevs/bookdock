import Combine
import OSLog
import SwiftUI
import WebKit

final class ReaderControls: ObservableObject {
    enum ChineseConversion: String, Codable, CaseIterable, Identifiable {
        case off, simplified, traditional

        var id: String { rawValue }

        var label: String {
            switch self {
            case .off: return bookDockText("原文")
            case .simplified: return bookDockText("简体")
            case .traditional: return bookDockText("繁体")
            }
        }
    }

    enum AutoReadingMode: String, Codable {
        case timed, smooth
    }

    struct AutoReadingState: Decodable {
        enum Status: String, Decodable { case idle, running, paused }
        let status: Status
        let mode: AutoReadingMode
        let speed: Int
        let error: String?
        let stepStartedAt: Double?
        let stepDuration: Double?
        let stepRemaining: Double?

        var errorMessage: String? {
            guard let error, !error.isEmpty else { return nil }
            return error == "reader.autoReadingFailed" ? bookDockText("自动阅读失败") : error
        }
    }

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
        let backgroundHex: String?
        let background: Color?
        let values: [String: Any]

        static func color(_ raw: Any?) -> Color? {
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
            backgroundHex = fields["background"] as? String
            background = Self.color(backgroundHex)
            values = fields
        }
    }

    @Published var layout: Layout?
    @Published var ready = false
    @Published var chapters: [Chapter] = []
    @Published var position: ReaderAnchor?
    let readingActivity = PassthroughSubject<(ReaderAnchor, AutomaticReadingTimer.Activity), Never>()
    @Published var selection: ReaderAnchor?
    @Published var selectionRect: CGRect?
    @Published var selectedMarkID: String?
    lazy var speech = ReaderSpeech(controls: self)
    @Published var matches: [SearchMatch] = []
    @Published var searching = false
    @Published var searchFailed = false
    @Published fileprivate(set) var atBookEnd = false
    @Published fileprivate(set) var canGoBack = false
    @Published fileprivate(set) var canGoForward = false
    @Published fileprivate(set) var footnoteOpen = false
    @Published fileprivate(set) var autoReadingState: AutoReadingState?
    @Published private(set) var chineseConversion = ChineseConversion(rawValue:
        UserDefaults.standard.string(forKey: "bookdock.reader.chineseConversion") ?? "") ?? .off
    fileprivate(set) var conversionPosition: String?
    private(set) var searchGeneration = 0
    weak var view: WKWebView?

    func navigate(_ action: String, chapter: Chapter? = nil) {
        command(action, chapter?.href ?? "")
    }

    func seek(to fraction: Double) {
        command("fraction", min(1, max(0, fraction)))
    }

    func goBack() {
        command("goBack", "")
    }

    func goForward() {
        command("goForward", "")
    }

    func preparePublicationReload() {
        if let position { conversionPosition = position.cfi }
        ready = false
        atBookEnd = false
        canGoBack = false
        canGoForward = false
        footnoteOpen = false
        autoReadingState = nil
        selection = nil
        selectionRect = nil
        searchGeneration += 1
        matches = []
        searching = false
        searchFailed = false
    }

    func setChineseConversion(_ mode: ChineseConversion) {
        guard mode != chineseConversion else { return }
        speech.stop()
        preparePublicationReload()
        chineseConversion = mode
    }

    func startAutoReading(mode: AutoReadingMode? = nil, speed: Int? = nil) {
        speech.stop()
        sendAutoReading("start", mode: mode, speed: speed)
    }

    func configureAutoReading(mode: AutoReadingMode, speed: Int) {
        sendAutoReading("configure", mode: mode, speed: speed)
    }

    func pauseAutoReading() { sendAutoReading("pause") }

    func stopAutoReading() { sendAutoReading("stop") }

    private func sendAutoReading(_ action: String, mode: AutoReadingMode? = nil, speed: Int? = nil) {
        struct Request: Encodable {
            let action: String
            let mode: AutoReadingMode?
            let speed: Int?
        }
        command("autoReading", Request(action: action, mode: mode, speed: speed))
    }

    func clearSelection() {
        selection = nil
        selectionRect = nil
        selectedMarkID = nil
        deselectNativeSelection()
    }

    func deselectNativeSelection() {
        command("clearSelection", "")
    }

    func speechCommand(_ action: String, segment: ReaderSpeech.Segment? = nil,
                       range: NSRange? = nil) async throws -> ReaderSpeech.Segment? {
        guard ready, let view else { throw ReaderServiceError.unavailable }
        var arguments: [String: Any] = ["action": action]
        if let segment { arguments["segment"] = ["text": segment.text, "cfi": segment.cfi] }
        if let range { arguments["start"] = range.location; arguments["length"] = range.length }
        let result: Any = try await withCheckedThrowingContinuation { continuation in
            view.callAsyncJavaScript("return await window.bookdockReader.speech(request)", arguments: ["request": arguments],
                                     in: nil, in: .page, completionHandler: { result in
                continuation.resume(with: result)
            })
        }
        guard self.view === view else { throw CancellationError() }
        guard let payload = result as? [String: String] else { return nil }
        guard let text = payload["text"], let cfi = payload["cfi"], cfi.hasPrefix("epubcfi("),
              !text.isEmpty, text.utf16.count <= 20_000 else { throw ReaderServiceError.invalidResponse }
        return ReaderSpeech.Segment(text: text, cfi: cfi, language: payload["language"])
    }

    func aiContext(selection: ReaderAnchor?, includeChapter: Bool) async throws -> ReaderAIContext {
        struct Context: Decodable {
            let index: Int
            let title: String?
            let href: String?
            let paragraph: String?
            let text: String?
        }
        guard ready, let view, selection == nil || self.selection == selection else {
            throw ReaderServiceError.unavailable
        }
        let originalPosition = position
        let raw: Any = try await withCheckedThrowingContinuation { continuation in
            view.callAsyncJavaScript("return window.bookdockReader.aiContext(cfi, includeChapter)",
                arguments: ["cfi": selection?.cfi as Any? ?? NSNull(), "includeChapter": includeChapter],
                in: nil, in: .page, completionHandler: { continuation.resume(with: $0) })
        }
        guard self.view === view, !Task.isCancelled,
              selection.map({ self.selection == $0 }) ?? (position == originalPosition) else { throw CancellationError() }
        let context = try JSONDecoder().decode(Context.self, from: JSONSerialization.data(withJSONObject: raw))
        let chapter = context.text.flatMap { text in
            text.isEmpty ? nil : ReaderAIContext.ChapterReference(chapterIndex: context.index, chapterTitle: context.title, text: text)
        }
        return try ReaderAIContext(selection: selection, paragraph: context.paragraph, chapter: chapter,
                                   chapterIndex: context.index, chapterHref: context.href)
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

private final class ReaderWKWebView: WKWebView {
    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool {
        false
    }

    override func buildMenu(with builder: any UIMenuBuilder) {
        super.buildMenu(with: builder)
        guard builder.system == .context else { return }
        builder.remove(menu: .standardEdit)
        builder.remove(menu: .lookup)
        builder.remove(menu: .share)
        builder.remove(menu: .replace)
        builder.remove(menu: .textStyle)
        builder.remove(menu: .spelling)
        builder.remove(menu: .speech)
        builder.remove(menu: .format)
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
    var onInlineMediaFailure: (() -> Void)? = nil
    var active = true
    var replacementRules: [ReaderReplacementRule]? = nil

    func makeCoordinator() -> Coordinator { Coordinator(reader: self) }

    func makeUIView(context: Context) -> WKWebView {
        makeWebView(coordinator: context.coordinator)
    }

    private func makeWebView(coordinator: Coordinator) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = .all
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
            let chineseConversion: ReaderControls.ChineseConversion
            let active: Bool
            let tocRule: DeviceTocSelection?
            let replacements: [ReaderReplacementRule]
            let conversionOnly: Bool
        }
        let input = Input(conversion: publication.conversion, title: publication.title, format: publication.format,
                          position: pendingPosition ?? UserDefaults.standard.string(forKey: publication.positionKey) ?? "",
                          appearance: appearance, progress: pendingPosition == nil ? progress : nil, theme: theme,
                          validatingImport: coordinator.importDirectory != nil, fileName: coordinator.importFileName,
                          normalizeTitle: publication.normalizeTitle, online: publication.manifest != nil,
                          chineseConversion: coordinator.importDirectory == nil ? controls.chineseConversion : .off, active: active,
                          tocRule: publication.tocRule, replacements: replacementRules ?? publication.replacements,
                          conversionOnly: publication.conversionOnly)
        configuration.userContentController.addUserScript(WKUserScript(
            source: """
            if (typeof Object.groupBy !== 'function') {
              Object.groupBy = function (items, callbackFn) {
                const obj = Object.create(null);
                let i = 0;
                for (const item of items) {
                  const key = callbackFn(item, i++);
                  if (!(key in obj)) obj[key] = [];
                  obj[key].push(item);
                }
                return obj;
              };
            }
            if (typeof Map.groupBy !== 'function') {
              Map.groupBy = function (items, callbackFn) {
                const map = new Map();
                let i = 0;
                for (const item of items) {
                  const key = callbackFn(item, i++);
                  const list = map.get(key);
                  if (list) list.push(item);
                  else map.set(key, [item]);
                }
                return map;
              };
            }
            if (typeof Promise.withResolvers !== 'function') {
              Promise.withResolvers = function () {
                let resolve, reject;
                const promise = new Promise((res, rej) => { resolve = res; reject = rej; });
                return { promise, resolve, reject };
              };
            }
            """,
            injectionTime: .atDocumentStart, forMainFrameOnly: true
        ))
        if let data = try? JSONEncoder().encode(input), let json = String(data: data, encoding: .utf8) {
            configuration.userContentController.addUserScript(WKUserScript(
                source: "window.publicationInput = \(json)",
                injectionTime: .atDocumentStart, forMainFrameOnly: true
            ))
        }

        let frame = coordinator.importDirectory == nil ? .zero : CGRect(x: 0, y: 0, width: 390, height: 844)
        let view = ReaderWKWebView(frame: frame, configuration: configuration)
        view.isOpaque = false
        view.backgroundColor = .clear
        view.scrollView.backgroundColor = .clear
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
        if coordinator.reader.controls.view === view {
            coordinator.reader.controls.speech.stop()
            coordinator.reader.controls.view = nil
        }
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
        private let chineseConversion: ReaderControls.ChineseConversion
        private let appearanceAccount: ServerAccount?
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
            chineseConversion = reader.controls.chineseConversion
            appearanceAccount = reader.server?.account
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
                let detail = message?.trimmingCharacters(in: .whitespacesAndNewlines)
                reader.onFailure(detail?.isEmpty == false ? detail! : PublicationError.invalid.localizedDescription)
            }
        }

        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
            fail("WebContent process terminated")
        }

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
            case "reader.js", "reader-core.js", "reader-appearance.js", "reader-highlight-worker.js", "reader-replacement-worker.js":
                asset = file; mime = "text/javascript"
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
            guard !closed, message.webView === reader.controls.view, message.frameInfo.isMainFrame,
                  chineseConversion == reader.controls.chineseConversion,
                  message.frameInfo.request.url?.absoluteString == "bookdock-reader://reader/reader.html",
                  let body = message.body as? [String: Any], let type = body["type"] as? String else {
                replyHandler(nil, "Invalid reader message")
                return
            }
            if type == "theme-resource", let kind = body["kind"] as? String, let id = body["id"] as? String {
                Task { @MainActor in
                    do {
                        let cacheOnly = body["cacheOnly"] as? Bool == true
                        let asset: ReaderThemeResource
                        var accountResourceID = id
                        if kind == "font", id.hasPrefix("device-"),
                           let reference = try ReadingResources.fontEntries().first(where: { $0.id == id })?.accountResource {
                            guard reference.account == appearanceAccount else { throw ReaderServiceError.unavailable }
                            accountResourceID = reference.id
                        }
                        if accountResourceID.hasPrefix("device-") {
                            asset = try ReadingResources.resource(kind: kind, id: id)
                        } else if let server = reader.server, let appearanceAccount, server.account == appearanceAccount {
                            asset = try await server.readerThemeResource(
                                kind: kind, id: accountResourceID, offline: cacheOnly)
                            guard !closed, reader.server === server, server.account == appearanceAccount else {
                                throw ReaderServiceError.unavailable
                            }
                        } else { throw ReaderServiceError.unavailable }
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
                    reader.controls.atBookEnd = body["atBookEnd"] as? Bool == true
                    reader.controls.conversionPosition = nil
                    reader.controls.ready = true
                    log.info("Publication ready")
                case "position":
                    guard ready, reader.controls.ready, let position = body["position"] as? String, position.count <= 16_384,
                          position.hasPrefix("epubcfi(") else { throw PublicationError.invalid }
                    let fraction = body["fraction"] as? Double
                    let validFraction = fraction.flatMap { (0...1).contains($0) ? $0 : nil }
                    let anchor = ReaderAnchor(cfi: position, chapter: body["chapter"] as? String, fraction: validFraction)
                    reader.controls.position = anchor
                    reader.controls.atBookEnd = body["atBookEnd"] as? Bool == true
                    let activity = (body["activity"] as? String).flatMap(AutomaticReadingTimer.Activity.init(rawValue:)) ?? .passive
                    reader.controls.readingActivity.send((anchor, activity))
                    UserDefaults.standard.set(position, forKey: reader.publication.positionKey)
                case "selection":
                    if let cfi = body["cfi"] as? String, cfi.hasPrefix("epubcfi("), cfi.count <= 10_000,
                       let text = body["text"] as? String, !text.isEmpty, text.utf16.count <= 100_000 {
                        let spineHref = (body["spineHref"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                        let rawOffset = (body["textOffset"] as? Int) ?? (body["textOffset"] as? NSNumber)?.intValue
                        let textOffset = rawOffset.flatMap { $0 >= 0 ? $0 : nil }
                        let annotationId = (body["annotationId"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                        reader.controls.selectedMarkID = annotationId
                        reader.controls.selection = ReaderAnchor(
                            cfi: cfi,
                            text: text,
                            chapter: body["chapter"] as? String,
                            spineHref: spineHref,
                            textOffset: textOffset
                        )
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
                        reader.controls.selectedMarkID = nil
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
                case "auto-reading-state":
                    let data = try JSONSerialization.data(withJSONObject: body)
                    reader.controls.autoReadingState = try JSONDecoder().decode(ReaderControls.AutoReadingState.self, from: data)
                case "inline-media-failed":
                    if ready { reader.onInlineMediaFailure?() }
                case "speech-interrupted":
                    if ready { reader.controls.speech.stop(clearReader: false) }
                case "footnote-state":
                    reader.controls.footnoteOpen = body["open"] as? Bool == true
                case "copy-text":
                    if let text = body["text"] as? String, !text.isEmpty {
                        UIPasteboard.general.string = text
                    }
                case "navigation-history":
                    reader.controls.canGoBack = body["canGoBack"] as? Bool == true
                    reader.controls.canGoForward = body["canGoForward"] as? Bool == true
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
