import Foundation
import JavaScriptCore
import OSLog
import Security

enum DeviceMetadataError: LocalizedError {
    case missingKey(DeviceMetadataLookup.Provider)
    case invalidKey
    case invalidInput
    case unavailable
    case invalidResponse
    case responseTooLarge
    case httpStatus(Int)
    case network
    case timeout
    case source(String)

    var errorDescription: String? {
        switch self {
        case .missingKey(let provider):
            switch provider {
            case .googlebooks: return bookDockText("请先在「设置 → 三方服务」中配置 Google Books API 密钥。")
            case .weread: return bookDockText("请先在「设置 → 三方服务」中配置微信读书 API 密钥。")
            default: return bookDockText("请先配置 API 密钥。")
            }
        case .invalidKey: return bookDockText("API 密钥格式无效，请检查后重试。")
        case .invalidInput: return bookDockText("输入内容无效或超出长度限制。")
        case .unavailable: return bookDockText("元数据服务当前不可用，请稍后重试。")
        case .invalidResponse: return bookDockText("元数据源返回了无效响应。")
        case .responseTooLarge: return bookDockText("元数据响应过大。")
        case .httpStatus(let status): return String(format: bookDockText("元数据源返回错误（HTTP %lld）。"), status)
        case .network: return bookDockText("网络连接异常，请检查网络后重试。")
        case .timeout: return bookDockText("请求超时，请稍后重试。")
        case .source(let message):
            return message.isEmpty ? bookDockText("元数据源请求失败，请稍后重试。") : message
        }
    }
}

enum DeviceMetadataCredentials {
    private static let service = "BookDock.device-metadata"

    private static func query(_ provider: DeviceMetadataLookup.Provider) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: provider.rawValue
        ]
    }

    static func key(for provider: DeviceMetadataLookup.Provider) -> String? {
        var lookup = query(provider)
        lookup[kSecReturnData as String] = true
        lookup[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(lookup as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data,
              let value = String(data: data, encoding: .utf8) else { return nil }
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    static func hasKey(for provider: DeviceMetadataLookup.Provider) -> Bool {
        key(for: provider) != nil
    }

    static func setKey(_ key: String?, for provider: DeviceMetadataLookup.Provider) throws {
        let trimmed = key?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !trimmed.isEmpty else {
            let status = SecItemDelete(query(provider) as CFDictionary)
            guard status == errSecSuccess || status == errSecItemNotFound else {
                throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
            }
            return
        }
        guard trimmed.utf8.count <= 1024,
              trimmed.unicodeScalars.allSatisfy({ $0.value >= 0x20 && $0.value != 0x7f }) else {
            throw DeviceMetadataError.invalidKey
        }
        let value = Data(trimmed.utf8)
        let update = [kSecValueData as String: value]
        var status = SecItemUpdate(query(provider) as CFDictionary, update as CFDictionary)
        if status == errSecItemNotFound {
            var insert = query(provider).merging(update) { _, new in new }
            insert[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            status = SecItemAdd(insert as CFDictionary, nil)
        }
        guard status == errSecSuccess else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
    }

    static func maskedKey(for provider: DeviceMetadataLookup.Provider) -> String? {
        guard let key = key(for: provider) else { return nil }
        return mask(key)
    }

    static func configuration() -> MetadataLookupConfiguration {
        let googlebooks = key(for: .googlebooks)
        let weread = key(for: .weread)
        return MetadataLookupConfiguration(
            googlebooks: googlebooks != nil,
            weread: weread != nil,
            keys: .init(googlebooks: googlebooks.map(mask), weread: weread.map(mask))
        )
    }

    private static func mask(_ key: String) -> String {
        guard key.count > 10 else { return String(repeating: "•", count: max(4, key.count)) }
        return "\(key.prefix(4))••••••••\(key.suffix(4))"
    }
}

final class DeviceMetadataLookup {
    enum Provider: String, CaseIterable, Identifiable {
        case openlibrary, googlebooks, qidian, bangumi, douban, weread

        var id: String { rawValue }
    }

    struct Candidate: Identifiable {
        let id: String
        let provider: Provider
        var metadata: DeviceBookMetadata
        let sourceURL: URL
        var coverURL: URL?
        var tags: [String] = []
        var category: String? = nil
        var accountGrant: MetadataDeviceGrant? = nil
    }

    private struct RawCandidate: Decodable {
        let id: String
        let title: String
        let authors: [String]?
        let description: String?
        let publisher: String?
        let published: String?
        let isbn: String?
        let language: String?
        let coverUrl: String?
        let sourceUrl: String
        let series: String?
        let seriesIndex: String?
        let category: String?
        let tags: [String]?
    }

    private struct SourceFetchInit: Decodable {
        let method: String?
        let headers: [String: String]?
        let body: String?
    }

    private static let defaultUserAgent = "BookDock/iOS (https://github.com/BookdockDevs/bookdock)"
    private static let doubanUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36"
    private static let metadataLimit = 2_000_000
    private static let coverLimit = 8_000_000
    private static let requestTimeout: TimeInterval = 12

    static let shared = DeviceMetadataLookup()

    private let session: URLSession
    private var context: JSContext?
    private var pendingRuns: [Int: CheckedContinuation<String, Error>] = [:]
    private var nextRunID = 1

    init(configuration: URLSessionConfiguration = .ephemeral) {
        configuration.timeoutIntervalForRequest = Self.requestTimeout
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.urlCache = URLCache(memoryCapacity: 4 * 1024 * 1024, diskCapacity: 0, directory: nil)
        session = URLSession(configuration: configuration, delegate: DeviceMetadataRedirectGuard(), delegateQueue: nil)
    }

    deinit { session.invalidateAndCancel() }

    @MainActor
    func search(
        _ rawQuery: String, in provider: Provider, weReadScope: String? = nil,
        key: String? = nil, grant: MetadataDeviceGrant? = nil
    ) async throws -> [Candidate] {
        let query = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty, query.utf16.count <= 200 else { throw DeviceMetadataError.invalidInput }
        let resolvedKey = try providerKey(for: provider, override: grantKey(grant) ?? key)
        let variables = sourceVariables(provider: provider, scope: weReadScope, key: resolvedKey)
        let value = try await runSource(method: "search", provider: provider, argument: query, variables: variables)
        let candidates = try JSONDecoder().decode([RawCandidate].self, from: Data(value.utf8))
        return candidates.compactMap {
            var candidate = mapCandidate($0, provider: provider)
            candidate?.accountGrant = grant
            return candidate
        }
    }

    @MainActor
    func detail(for candidate: Candidate) async throws -> Candidate {
        switch candidate.provider {
        case .douban, .qidian, .weread:
            let resolvedKey = try providerKey(for: candidate.provider, override: grantKey(candidate.accountGrant))
            let variables = sourceVariables(provider: candidate.provider, scope: nil, key: resolvedKey)
            let value = try await runSource(method: "detail", provider: candidate.provider, argument: candidate.id, variables: variables)
            guard let raw = try JSONDecoder().decode(RawCandidate?.self, from: Data(value.utf8)),
                  let mapped = mapCandidate(raw, provider: candidate.provider) else {
                throw DeviceMetadataError.invalidResponse
            }
            return mapped
        case .openlibrary, .googlebooks, .bangumi:
            return candidate
        }
    }

    @MainActor
    func testConnection(provider: Provider, key: String? = nil) async throws -> Bool {
        _ = try await search("The Hobbit", in: provider, weReadScope: "all", key: key)
        return true
    }

    func cover(for candidate: Candidate) async throws -> Data {
        guard let url = candidate.coverURL, Self.allowedCoverURL(url, provider: candidate.provider) else {
            throw DeviceMetadataError.invalidInput
        }
        var request = URLRequest(url: url)
        request.timeoutInterval = Self.requestTimeout
        if candidate.provider == .douban {
            request.setValue(Self.doubanUserAgent, forHTTPHeaderField: "User-Agent")
            request.setValue("https://book.douban.com/", forHTTPHeaderField: "Referer")
        } else {
            request.setValue(Self.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        }
        let (data, response) = try await loadData(request, limit: Self.coverLimit) { responseURL in
            Self.allowedCoverURL(responseURL, provider: candidate.provider)
        }
        let headerType = response.value(forHTTPHeaderField: "Content-Type")?.split(separator: ";").first
            .map { String($0).trimmingCharacters(in: .whitespaces).lowercased() }
        let contentType = response.mimeType?.lowercased() ?? headerType ?? ""
        guard ["image/jpeg", "image/png", "image/webp"].contains(contentType), !data.isEmpty else {
            throw DeviceMetadataError.invalidResponse
        }
        return data
    }

    private func providerKey(for provider: Provider, override: String? = nil) throws -> String? {
        guard provider == .googlebooks || provider == .weread else { return nil }
        let candidate = (override ?? DeviceMetadataCredentials.key(for: provider))?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !candidate.isEmpty else { throw DeviceMetadataError.missingKey(provider) }
        return candidate
    }

    private func grantKey(_ grant: MetadataDeviceGrant?) throws -> String? {
        guard let grant else { return nil }
        guard grant.valid, let key = grant.variables["key"], !key.isEmpty else { throw DeviceMetadataError.unavailable }
        return key
    }

    private func sourceVariables(provider: Provider, scope: String?, key: String?) -> [String: String] {
        switch provider {
        case .googlebooks:
            return ["key": key ?? ""]
        case .weread:
            return ["key": key ?? "", "scope": scope == "ebooks" ? "ebooks" : "all"]
        case .openlibrary, .qidian, .bangumi, .douban:
            return [:]
        }
    }

    private func mapCandidate(_ raw: RawCandidate, provider: Provider) -> Candidate? {
        guard let sourceURL = URL(string: raw.sourceUrl), sourceURL.scheme == "https", sourceURL.host != nil else {
            return nil
        }
        let authors = raw.authors.map { Array($0.prefix(10)) }
        let metadata = DeviceBookMetadata(
            title: raw.title,
            authors: authors,
            description: raw.description,
            publisher: raw.publisher,
            published: raw.published,
            language: raw.language,
            isbn: raw.isbn,
            subjects: nil,
            series: raw.series,
            seriesIndex: raw.seriesIndex.flatMap(Double.init)
        )
        let category = raw.category.flatMap { $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : $0 }
        return Candidate(
            id: raw.id,
            provider: provider,
            metadata: metadata,
            sourceURL: sourceURL,
            coverURL: raw.coverUrl.flatMap { URL(string: $0) },
            tags: Array((raw.tags ?? []).prefix(50)),
            category: category
        )
    }

    @MainActor
    private func runSource(method: String, provider: Provider, argument: String, variables: [String: String]) async throws -> String {
        guard !Task.isCancelled else { throw CancellationError() }
        let context = try ensureContext()
        let variablesData = try JSONSerialization.data(withJSONObject: variables)
        let variablesJSON = String(decoding: variablesData, as: UTF8.self)
        let requestID = nextRunID
        nextRunID += 1
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                pendingRuns[requestID] = continuation
                guard let run = context.objectForKeyedSubscript("__bdMetadataRun") else {
                    pendingRuns.removeValue(forKey: requestID)
                    continuation.resume(throwing: DeviceMetadataError.unavailable)
                    return
                }
                _ = run.call(withArguments: [requestID, method, provider.rawValue, argument, variablesJSON])
                if let exception = context.exception {
                    context.exception = nil
                    if let pending = pendingRuns.removeValue(forKey: requestID) {
                        pending.resume(throwing: mapSourceError(exception.toString() ?? ""))
                    }
                }
            }
        } onCancel: {
            Task { @MainActor [weak self] in
                self?.cancelRun(requestID)
            }
        }
    }

    @MainActor
    private func cancelRun(_ requestID: Int) {
        guard let pending = pendingRuns.removeValue(forKey: requestID) else { return }
        pending.resume(throwing: CancellationError())
    }

    @MainActor
    private func finishRun(id: Int, ok: Bool, payload: String) {
        guard let pending = pendingRuns.removeValue(forKey: id) else { return }
        if ok {
            pending.resume(returning: payload)
        } else {
            pending.resume(throwing: mapSourceError(payload))
        }
    }

    private func mapSourceError(_ message: String) -> DeviceMetadataError {
        if message.hasPrefix("__bd:") {
            let code = String(message.dropFirst(5))
            if code == "network" { return .network }
            if code == "timeout" { return .timeout }
            if code == "tooLarge" { return .responseTooLarge }
            if code == "invalidInput" { return .invalidInput }
            if code == "invalidResponse" { return .invalidResponse }
            if code == "unavailable" { return .unavailable }
            if code.hasPrefix("http:"), let status = Int(code.dropFirst(5)) { return .httpStatus(status) }
        }
        if message == "Google Books API key is not configured" { return .missingKey(.googlebooks) }
        if message == "WeRead API key is not configured" { return .missingKey(.weread) }
        if message == "WeRead source returned an error or requires an upgrade" {
            return .source(bookDockText("微信读书请求失败，请检查 API 密钥或稍后重试。"))
        }
        let httpPrefix = "Metadata source returned HTTP "
        if message.hasPrefix(httpPrefix), let status = Int(message.dropFirst(httpPrefix.count)) {
            return .httpStatus(status)
        }
        if message.hasPrefix("Invalid ") || message.contains("could not be read") || message.hasPrefix("Metadata source returned") {
            return .invalidResponse
        }
        BookDockLog.metadata.error("Metadata lookup failed with an unrecognized source error")
        return .source(bookDockText("元数据源请求失败，请稍后重试。"))
    }

    @MainActor
    private func ensureContext() throws -> JSContext {
        if let context { return context }
        guard let url = Bundle.main.url(forResource: "native-metadata", withExtension: "js"),
              let script = try? String(contentsOf: url, encoding: .utf8),
              let context = JSContext() else { throw DeviceMetadataError.unavailable }
        context.exception = nil
        context.evaluateScript(script)
        if context.exception != nil {
            context.exception = nil
            throw DeviceMetadataError.unavailable
        }
        let fetchBlock: @convention(block) (Double, String, String, String) -> Void = { [weak self] id, provider, url, initJSON in
            Task { @MainActor [weak self] in
                await self?.startFetch(id: Int(id), providerName: provider, url: url, initJSON: initJSON)
            }
        }
        let doneBlock: @convention(block) (Double, Double, String) -> Void = { [weak self] id, ok, payload in
            Task { @MainActor [weak self] in
                self?.finishRun(id: Int(id), ok: ok != 0, payload: payload)
            }
        }
        context.setObject(unsafeBitCast(fetchBlock, to: AnyObject.self), forKeyedSubscript: "__bdMetadataFetchStart" as NSString)
        context.setObject(unsafeBitCast(doneBlock, to: AnyObject.self), forKeyedSubscript: "__bdDone" as NSString)
        context.evaluateScript(Self.bridgeScript)
        if context.exception != nil {
            context.exception = nil
            throw DeviceMetadataError.unavailable
        }
        self.context = context
        return context
    }

    @MainActor
    private func startFetch(id: Int, providerName: String, url: String, initJSON: String) async {
        guard let provider = Provider(rawValue: providerName) else {
            completeFetch(id: id, ok: false, payload: ["message": "__bd:invalidInput"])
            return
        }
        do {
            let result = try await performSourceFetch(provider: provider, urlString: url, initJSON: initJSON)
            completeFetch(id: id, ok: true, payload: ["status": result.status, "body": result.body])
        } catch {
            completeFetch(id: id, ok: false, payload: ["message": fetchErrorCode(error)])
        }
    }

    @MainActor
    private func completeFetch(id: Int, ok: Bool, payload: [String: Any]) {
        guard let context, let complete = context.objectForKeyedSubscript("__bdMetadataFetchComplete") else { return }
        let data = (try? JSONSerialization.data(withJSONObject: payload)) ?? Data("{}".utf8)
        let json = String(decoding: data, as: UTF8.self)
        _ = complete.call(withArguments: [NSNumber(value: id), NSNumber(value: ok ? 1 : 0), json])
        if context.exception != nil { context.exception = nil }
        // Fetching resolves promise continuations; run a no-op script so the
        // context drains the microtask queue before the next Swift round-trip.
        context.evaluateScript("void 0")
    }

    private func fetchErrorCode(_ error: Error) -> String {
        if let error = error as? DeviceMetadataError {
            switch error {
            case .network: return "__bd:network"
            case .timeout: return "__bd:timeout"
            case .responseTooLarge: return "__bd:tooLarge"
            case .invalidInput: return "__bd:invalidInput"
            case .invalidResponse: return "__bd:invalidResponse"
            case .httpStatus(let status): return "__bd:http:\(status)"
            case .unavailable, .missingKey, .invalidKey, .source: return "__bd:unavailable"
            }
        }
        if let urlError = error as? URLError {
            return urlError.code == .timedOut ? "__bd:timeout" : "__bd:network"
        }
        if error is CancellationError { return "__bd:unavailable" }
        return "__bd:invalidResponse"
    }

    private func performSourceFetch(provider: Provider, urlString: String, initJSON: String) async throws -> (status: Int, body: String) {
        guard let url = URL(string: urlString), Self.allowedSourceURL(url, provider: provider) else {
            throw DeviceMetadataError.invalidInput
        }
        let initData = Data(initJSON.utf8)
        let initSpec: SourceFetchInit
        if initJSON.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            initSpec = SourceFetchInit(method: nil, headers: nil, body: nil)
        } else {
            initSpec = try JSONDecoder().decode(SourceFetchInit.self, from: initData)
        }
        let method = (initSpec.method ?? "GET").uppercased()
        guard method == "GET" || method == "POST" else { throw DeviceMetadataError.invalidInput }
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.timeoutInterval = Self.requestTimeout
        request.setValue(Self.defaultUserAgent, forHTTPHeaderField: "User-Agent")
        for (name, value) in initSpec.headers ?? [:] {
            let lower = name.lowercased()
            guard !name.isEmpty, !name.contains(":"), !name.contains(where: { $0 == "\r" || $0 == "\n" }),
                  lower != "host", lower != "content-length",
                  !value.contains(where: { $0 == "\r" || $0 == "\n" }) else {
                throw DeviceMetadataError.invalidInput
            }
            request.setValue(value, forHTTPHeaderField: name)
        }
        if method == "POST", let body = initSpec.body {
            request.httpBody = Data(body.utf8)
        }
        let (data, response) = try await loadData(request, limit: Self.metadataLimit) { responseURL in
            Self.allowedSourceURL(responseURL, provider: provider)
        }
        guard (200..<300).contains(response.statusCode) else {
            throw DeviceMetadataError.httpStatus(response.statusCode)
        }
        return (200, String(decoding: data, as: UTF8.self))
    }

    private func loadData(_ request: URLRequest, limit: Int, allowed: (URL) -> Bool) async throws -> (Data, HTTPURLResponse) {
        guard let url = request.url, allowed(url) else { throw DeviceMetadataError.invalidInput }
        let (bytes, rawResponse) = try await session.bytes(for: request)
        guard let response = rawResponse as? HTTPURLResponse, let responseURL = response.url,
              allowed(responseURL) else {
            throw DeviceMetadataError.invalidResponse
        }
        guard (200..<300).contains(response.statusCode) else {
            throw DeviceMetadataError.httpStatus(response.statusCode)
        }
        if response.expectedContentLength > 0, response.expectedContentLength > Int64(limit) {
            throw DeviceMetadataError.responseTooLarge
        }
        var data = Data()
        if response.expectedContentLength > 0 {
            data.reserveCapacity(Int(response.expectedContentLength))
        }
        for try await byte in bytes {
            guard data.count < limit else { throw DeviceMetadataError.responseTooLarge }
            data.append(byte)
        }
        return (data, response)
    }

    private static func allowedSourceURL(_ url: URL, provider: Provider) -> Bool {
        guard url.scheme == "https", url.user == nil, url.password == nil,
              url.port == nil || url.port == 443,
              let host = url.host?.lowercased() else { return false }
        switch provider {
        case .openlibrary: return host == "openlibrary.org"
        case .googlebooks: return host == "www.googleapis.com"
        case .qidian: return host == "m.qidian.com"
        case .bangumi: return host == "api.bgm.tv"
        case .douban: return host == "www.douban.com" || host == "book.douban.com"
        case .weread: return host == "i.weread.qq.com"
        }
    }

    private static func allowedCoverURL(_ url: URL, provider: Provider) -> Bool {
        guard url.scheme == "https", url.user == nil, url.password == nil,
              url.port == nil || url.port == 443,
              let host = url.host?.lowercased() else { return false }
        let path = url.path
        switch provider {
        case .openlibrary:
            return host == "covers.openlibrary.org"
                && path.range(of: #"^/b/id/\d+-[SML]\.jpg$"#, options: .regularExpression) != nil
        case .googlebooks:
            return host == "books.google.com" && path == "/books/content"
        case .weread:
            return isWeReadCover(url)
        case .douban:
            return host.range(of: #"^img\d+\.doubanio\.com$"#, options: .regularExpression) != nil
                && path.range(of: #"^/view/subject/[a-z]+/public/[\w-]+\.(jpg|jpeg|png|webp)$"#, options: .regularExpression) != nil
                && url.query == nil && url.fragment == nil
        case .qidian:
            return host == "bookcover.yuewen.com"
                && path.range(of: #"^/qdbimg/349573/\d+/(300|600)$"#, options: .regularExpression) != nil
        case .bangumi:
            return host == "lain.bgm.tv"
                && path.range(of: #"^/r/800/pic/cover/[a-zA-Z0-9_./-]+\.(jpg|jpeg|png|webp)$"#, options: .regularExpression) != nil
        }
    }

    private static func isWeReadCover(_ url: URL) -> Bool {
        guard url.scheme == "https", url.user == nil, url.password == nil,
              url.port == nil || url.port == 443,
              url.query == nil, url.fragment == nil,
              let host = url.host?.lowercased() else { return false }
        let path = url.path
        if host == "cdn.weread.qq.com" {
            return path.range(of: #"^/weread/cover/[\w/-]+\.(jpg|jpeg|png|webp)$"#, options: .regularExpression) != nil
                || path.range(of: #"^/outpic/[\w/-]+\.(jpg|jpeg|png|webp)$"#, options: .regularExpression) != nil
        }
        if host == "wfqqreader-1252317822.image.myqcloud.com" {
            return path.range(of: #"^/cover/[\w/-]+\.(jpg|jpeg|png|webp)$"#, options: .regularExpression) != nil
        }
        return false
    }

    private static let bridgeScript = #"""
    (function (global) {
      var pending = new Map();
      var sequence = 0;

      global.__bdFetchPromise = function (provider, url, initJson) {
        return new Promise(function (resolve, reject) {
          var id = ++sequence;
          pending.set(id, { resolve: resolve, reject: reject });
          try {
            global.__bdMetadataFetchStart(id, provider, url, initJson);
          } catch (error) {
            pending.delete(id);
            reject(error);
          }
        });
      };

      global.__bdMetadataFetchComplete = function (id, ok, payloadJson) {
        var entry = pending.get(id);
        if (!entry) return;
        pending.delete(id);
        try {
          var payload = JSON.parse(payloadJson);
          if (ok) entry.resolve({ status: payload.status, body: payload.body });
          else entry.reject(new Error(payload.message || 'Metadata request failed'));
        } catch (error) {
          entry.reject(error);
        }
      };

      global.__bdMetadataRun = function (requestId, method, provider, argument, variablesJson) {
        var variables = {};
        try { variables = JSON.parse(variablesJson || '{}'); } catch (_) { variables = {}; }
        var done = function (ok, payload) {
          global.__bdDone(requestId, ok ? 1 : 0, String(payload));
        };
        var context = {
          variables: variables,
          fetch: function (url, init) {
            var initJson = '{}';
            try { initJson = JSON.stringify(init || {}); } catch (_) { initJson = '{}'; }
            return global.__bdFetchPromise(provider, String(url), initJson);
          }
        };
        var root = global.BookDockMetadataSources;
        var source = root && root.builtInMetadataSources ? root.builtInMetadataSources[provider] : null;
        if (!source) {
          done(false, 'Metadata source is unavailable');
          return;
        }
        var fn = method === 'detail' ? source.getDetail : source.search;
        if (typeof fn !== 'function') {
          done(false, 'Metadata source detail is unavailable');
          return;
        }
        var result;
        try {
          result = fn.call(source, String(argument), context);
        } catch (error) {
          done(false, error && error.message ? error.message : String(error));
          return;
        }
        Promise.resolve(result).then(function (value) {
          var payload;
          try {
            payload = JSON.stringify(value === undefined ? null : value);
          } catch (error) {
            done(false, error && error.message ? error.message : String(error));
            return;
          }
          done(true, payload);
        }, function (error) {
          done(false, error && error.message ? error.message : String(error));
        });
      };
    })(this);
    """#

}

private final class DeviceMetadataRedirectGuard: NSObject, URLSessionTaskDelegate {
    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
        completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

extension DeviceLibrary {
    static func applyLookupMetadata(_ id: UUID, metadata: DeviceBookMetadata, cover: Data? = nil) throws {
        let original = try book(id)
        let title = metadata.title ?? original.title
        let authors = metadata.authors ?? original.authors ?? []
        let coverFile = cover.map { _ in FileManager.default.temporaryDirectory.appending(component: UUID().uuidString) }
        defer { if let coverFile { try? FileManager.default.removeItem(at: coverFile) } }
        if let cover, let coverFile { try cover.write(to: coverFile, options: .withoutOverwriting) }
        try editFullMetadata(id, title: title, authors: authors, metadata: metadata, updateMembership: {})
        if let coverFile {
            do { try setCover(id, image: coverFile) }
            catch {
                try save(original)
                throw error
            }
        }
    }
}
