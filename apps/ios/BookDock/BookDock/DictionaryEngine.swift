import Foundation
import UIKit
import WebKit

enum DictionaryFailure: LocalizedError {
    case invalid, changed, offline, tooLarge, unavailable, validation(String)

    var errorDescription: String? {
        switch self {
        case .invalid: bookDockText("词典格式无效或不支持此文件。")
        case .changed: bookDockText("词典已更新，请检查域名并重新启用。")
        case .offline: bookDockText("离线时账号词典只读。")
        case .tooLarge: bookDockText("词典数据超过大小限制。")
        case .unavailable: bookDockText("词典暂不可用。")
        case .validation(let message): message
        }
    }
}

struct DictionarySource {
    var files: [URL] = []
    var server: BookDockServer?
    var id: String?

    func resource(_ key: String) async throws -> Data {
        guard !key.isEmpty, key.utf8.count <= 2048 else { throw DictionaryFailure.invalid }
        if let server, let id {
            let request = try server.request(["dictionaries", id, "resource"], query: [.init(name: "key", value: key)])
            let (data, response) = try await server.session.data(for: request)
            try server.check(response, data: data)
            guard data.count <= 32 * 1024 * 1024 else { throw DictionaryFailure.tooLarge }
            return data
        }
        if let css = files.first(where: { $0.lastPathComponent == key && $0.pathExtension.lowercased() == "css" }) {
            return try await Self.read(css, offset: 0, length: 2_000_001, exact: false)
        }
        throw DictionaryFailure.unavailable
    }

    nonisolated static func read(_ file: URL, offset: UInt64, length: Int, exact: Bool = true) async throws -> Data {
        let handle = try FileHandle(forReadingFrom: file)
        defer { try? handle.close() }
        try handle.seek(toOffset: offset)
        let data = try handle.read(upToCount: length) ?? Data()
        guard exact ? data.count == length : data.count < length else { throw DictionaryFailure.invalid }
        return data
    }
}

private final class DictionaryRanges: NSObject, WKScriptMessageHandlerWithReply {
    let source: DictionarySource
    init(_ source: DictionarySource) { self.source = source }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage,
                               replyHandler: @escaping (Any?, String?) -> Void) {
        guard message.frameInfo.isMainFrame, let body = message.body as? [String: Any] else {
            replyHandler(nil, "Invalid request")
            return
        }
        Task {
            do {
                if let key = body["css"] as? String {
                    let data = try await source.resource(key)
                    guard data.count <= 2_000_000 else { throw DictionaryFailure.tooLarge }
                    replyHandler(String(decoding: data, as: UTF8.self), nil)
                    return
                }
                guard let name = body["file"] as? String,
                      let file = source.files.first(where: { $0.lastPathComponent == name }),
                      let offset = body["offset"] as? UInt64, let length = body["length"] as? Int,
                      (1...524288).contains(length) else { throw DictionaryFailure.invalid }
                let data = try await DictionarySource.read(file, offset: offset, length: length)
                replyHandler(data.base64EncodedString(), nil)
            } catch { replyHandler(nil, "Unavailable dictionary resource") }
        }
    }
}

// A rule can contain an expensive selector. Release the caller even when WebKit is busy.
private final class DictionaryInvocation {
    private var completion: CheckedContinuation<String, Error>?

    func execute(_ web: WKWebView, code: String, input: [String: Any], timeout: Int) async throws -> String {
        let deadline = Task {
            try await Task.sleep(for: .seconds(timeout))
            finish(.failure(URLError(.timedOut)))
        }
        defer { deadline.cancel() }
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<String, Error>) in
                completion = continuation
                web.callAsyncJavaScript(code, arguments: ["input": input], in: nil, in: .page) { [weak self] result in
                    do {
                        let value = try result.get()
                        if let failure = (value as? [String: String])?["failure"] {
                            throw DictionaryFailure.validation(failure)
                        }
                        guard let json = value as? String else { throw DictionaryFailure.invalid }
                        self?.finish(.success(json))
                    } catch { self?.finish(.failure(error)) }
                }
            }
        } onCancel: {
            Task { @MainActor in self.finish(.failure(CancellationError())) }
        }
    }

    private func finish(_ result: Result<String, Error>) {
        completion?.resume(with: result)
        completion = nil
    }
}

// The parser never loads a publication or renders the returned definition.
final class DictionaryEngine {
    let source: DictionarySource
    private var web: WKWebView?
    private var activeRuns = 0
    private var idleTask: Task<Void, Never>?
    private nonisolated(unsafe) var memoryWarningObserver: NSObjectProtocol?
    private static let idleTimeoutSeconds: Int = 60
    private static let script = Bundle.main.url(forResource: "native-dictionary", withExtension: "js")
        .flatMap { try? String(contentsOf: $0, encoding: .utf8) }

    init(_ source: DictionarySource = .init()) {
        self.source = source
        memoryWarningObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self, self.activeRuns == 0 else { return }
                self.evictWebView()
            }
        }
    }

    deinit {
        if let observer = memoryWarningObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        idleTask?.cancel()
        if let web {
            Task { @MainActor in
                web.configuration.userContentController.removeScriptMessageHandler(forName: "dictionary", contentWorld: .page)
                web.stopLoading()
            }
        }
    }

    private func ensureWebView() -> WKWebView {
        idleTask?.cancel()
        idleTask = nil
        if let web { return web }
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.userContentController.addScriptMessageHandler(DictionaryRanges(source), contentWorld: .page, name: "dictionary")
        let created = WKWebView(frame: .zero, configuration: config)
        web = created
        return created
    }

    func invalidate() {
        idleTask?.cancel()
        idleTask = nil
        evictWebView()
    }

    private func evictWebView() {
        guard let web else { return }
        web.configuration.userContentController.removeScriptMessageHandler(forName: "dictionary", contentWorld: .page)
        web.stopLoading()
        self.web = nil
    }

    private func scheduleIdleEviction() {
        idleTask?.cancel()
        idleTask = Task { [weak self] in
            do { try await Task.sleep(for: .seconds(Self.idleTimeoutSeconds)) } catch { return }
            guard let self, self.activeRuns == 0 else { return }
            self.evictWebView()
        }
    }

    func run<T: Decodable>(_ type: String, _ arguments: [String: Any] = [:]) async throws -> T {
        try Task.checkCancellation()
        guard let script = Self.script else { throw DictionaryFailure.unavailable }
        let web = ensureWebView()
        activeRuns += 1
        defer {
            activeRuns -= 1
            if activeRuns == 0 { scheduleIdleEviction() }
        }
        var input = arguments
        input["type"] = type
        input["files"] = source.files.map(\.lastPathComponent)
        let code = """
        if (!globalThis.engine) {
          const policy = document.createElement('meta')
          policy.httpEquiv = 'Content-Security-Policy'
          policy.content = "default-src 'none'; base-uri 'none'; form-action 'none'"
          document.head.append(policy)
          \(script)
          globalThis.engine = BookDockDictionary
        }
        try { return JSON.stringify(await globalThis.engine.run(input)) }
        catch (error) {
          const issue = error.issues?.[0]
          return { failure: issue ? issue.path.join('.') + ' — ' + issue.message : String(error.message) }
        }
        """
        let invocation = DictionaryInvocation()
        let json = try await invocation.execute(web, code: code, input: input, timeout: type == "extract" ? 3 : 20)
        try Task.checkCancellation()
        return try JSONDecoder().decode(T.self, from: Data(json.utf8))
    }

    func resource(_ key: String) async throws -> Data {
        if source.server != nil || key.lowercased().hasSuffix(".css") { return try await source.resource(key) }
        let base64: String = try await run("resource", ["key": key])
        guard !base64.isEmpty, let data = Data(base64Encoded: base64) else { throw DictionaryFailure.unavailable }
        return data
    }
}

struct DictionaryResult: Decodable {
    var html: String?
    var headword: String?
    var status: String?
    var externalUrl: String?
    var elapsedMs: Int?

    var link: URL? {
        guard let externalUrl, let url = URL(string: externalUrl), url.scheme == "https",
              url.host != nil, url.user == nil, url.password == nil else { return nil }
        return url
    }
}

private nonisolated final class DictionaryRedirectGuard: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

extension DictionaryEngine {
    private struct Plan: Decodable {
        struct Request: Decodable {
            let method: String
            let headers: [String: String]?
        }
        let request: Request?
        let url: URL?
        let body: String?
        let externalUrl: String?
        let extract: ServiceJSON?
    }

    func direct(_ rule: ServiceJSON, word: String, instance: URL?, fallback: (String?) -> Void) async throws -> DictionaryResult {
        let plan: Plan = try await run("plan", ["rule": rule.json, "word": word])
        fallback(plan.externalUrl)
        guard let url = plan.url, let spec = plan.request, let extract = plan.extract else {
            return DictionaryResult(externalUrl: plan.externalUrl)
        }
        guard instance?.host?.lowercased() != url.host?.lowercased() else { throw DictionaryFailure.invalid }
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.urlCache = nil
        config.timeoutIntervalForResource = 10
        let session = URLSession(configuration: config, delegate: DictionaryRedirectGuard(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        var request = URLRequest(url: url)
        request.httpMethod = spec.method
        request.allHTTPHeaderFields = spec.headers
        if let body = plan.body {
            request.httpBody = Data(body.utf8)
            request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        }
        let (bytes, response) = try await session.bytes(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw DictionaryFailure.unavailable
        }
        let data = try await Self.download(bytes)
        var result: DictionaryResult = try await run("extract", [
            "body": data.base64EncodedString(), "key": response.textEncodingName ?? "", "extract": extract.json
        ])
        result.externalUrl = plan.externalUrl
        return result
    }

    nonisolated private static func download(_ bytes: URLSession.AsyncBytes) async throws -> Data {
        var data = Data()
        for try await byte in bytes {
            guard data.count < 2_000_000 else { throw DictionaryFailure.tooLarge }
            data.append(byte)
        }
        return data
    }
}
