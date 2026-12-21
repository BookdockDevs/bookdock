import CryptoKit
import Foundation
import Security
import WebKit

struct MetadataDeviceGrant: Codable {
    let expiresAt: Double
    let variables: [String: String]
    let entry: String?
    let repository: String?

    var valid: Bool { expiresAt > Date().timeIntervalSince1970 * 1000 }
}

struct PersonalSourceConfiguration: Decodable {
    let sourceId: String
    let variables: [PersonalSourceVariable]
    let values: [String: String]
    let secrets: [String: Bool]
}

enum MetadataSecrets {
    private static let service = "BookDock.metadata-source"

    private struct CachedGrant: Codable {
        let expiresAt: Double
        let variables: [String: String]
        let repository: String?
        let entryFile: UUID?
    }

    private static func query(_ scope: String, _ id: String? = nil) -> [String: Any] {
        var query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrGeneric as String: Data(scope.utf8)
        ]
        if let id { query[kSecAttrAccount as String] = scope + "|" + id }
        return query
    }

    static func read<Value: Decodable>(_ type: Value.Type, scope: String, id: String) -> Value? {
        var query = query(scope, id)
        query[kSecReturnData as String] = true
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess, let data = item as? Data else { return nil }
        return try? JSONDecoder().decode(type, from: data)
    }

    static func save<Value: Encodable>(_ value: Value, scope: String, id: String) throws {
        let query = query(scope, id)
        let attributes = [kSecValueData as String: try JSONEncoder().encode(value)]
        var status = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if status == errSecItemNotFound {
            var item = query.merging(attributes) { _, value in value }
            item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            status = SecItemAdd(item as CFDictionary, nil)
        }
        guard status == errSecSuccess else { throw NSError(domain: NSOSStatusErrorDomain, code: Int(status)) }
    }

    static func clear(scope: String, id: String? = nil) {
        if scope.hasPrefix("account|") {
            let folder = grantFolder(scope)
            if let id {
                if let file = read(CachedGrant.self, scope: scope, id: id)?.entryFile {
                    try? FileManager.default.removeItem(at: folder.appending(component: file.uuidString))
                }
            } else {
                try? FileManager.default.removeItem(at: folder)
            }
        }
        SecItemDelete(query(scope, id) as CFDictionary)
    }

    private static func grantFolder(_ scope: String) -> URL {
        let id = SHA256.hash(data: Data(scope.utf8)).map { String(format: "%02x", $0) }.joined()
        return URL.applicationSupportDirectory.appending(component: "MetadataGrants/" + id, directoryHint: .isDirectory)
    }

    private static func cache(_ grant: MetadataDeviceGrant, scope: String, id: String) throws {
        let folder = grantFolder(scope)
        let previous = read(CachedGrant.self, scope: scope, id: id)
        let entryFile = grant.entry.map { _ in UUID() }
        let entryURL = entryFile.map { folder.appending(component: $0.uuidString) }
        if let entryURL, let entry = grant.entry {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try Data(entry.utf8).write(to: entryURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        }
        do {
            try save(CachedGrant(expiresAt: grant.expiresAt, variables: grant.variables,
                                 repository: grant.repository, entryFile: entryFile), scope: scope, id: id)
        } catch {
            if let entryURL { try? FileManager.default.removeItem(at: entryURL) }
            throw error
        }
        if let stale = previous?.entryFile { try? FileManager.default.removeItem(at: folder.appending(component: stale.uuidString)) }
    }

    private static func cachedGrant(scope: String, id: String) -> MetadataDeviceGrant? {
        guard let cached = read(CachedGrant.self, scope: scope, id: id),
              cached.expiresAt > Date().timeIntervalSince1970 * 1000 else {
            clear(scope: scope, id: id)
            return nil
        }
        var entry: String?
        if let file = cached.entryFile {
            guard let script = try? String(contentsOf: grantFolder(scope).appending(component: file.uuidString), encoding: .utf8) else {
                clear(scope: scope, id: id)
                return nil
            }
            entry = script
        }
        return MetadataDeviceGrant(expiresAt: cached.expiresAt, variables: cached.variables, entry: entry, repository: cached.repository)
    }

    static func accountScope(_ account: ServerAccount) -> String {
        "account|" + account.instance.absoluteString + "|" + account.id
    }

    static func grant(provider: String, server: BookDockServer) async throws -> MetadataDeviceGrant? {
        guard let account = server.account else { throw CancellationError() }
        let scope = accountScope(account)
        do {
            let grant = try await server.metadataDeviceGrant(provider: provider)
            guard !Task.isCancelled, server.account == account else { throw CancellationError() }
            guard grant.valid else { throw DeviceMetadataError.invalidResponse }
            try? cache(grant, scope: scope, id: provider)
            return grant
        } catch {
            guard !Task.isCancelled, server.account == account else { throw CancellationError() }
            if BookDockServer.isTransportFailure(error) {
                return cachedGrant(scope: scope, id: provider)
            }
            clear(scope: scope, id: provider)
            if let status = (error as? ServerError)?.httpStatus, status == 401 || status == 403 { throw error }
            return nil
        }
    }
}

struct DevicePersonalMetadataPackage {
    let source: PersonalMetadataSource
    let generation: UUID

    private struct Record: Codable {
        let source: PersonalMetadataSource
        let generation: UUID
    }

    private struct Overrides: Codable {
        let revision: UUID
        let values: [String: String]
    }

    var entry: String {
        get throws { try String(contentsOf: directory.appending(component: "entry.js"), encoding: .utf8) }
    }
    var icon: Data? { try? Data(contentsOf: directory.appending(component: "icon")) }
    var archive: URL { directory.appending(component: "source.zip") }

    private var directory: URL { Self.directory.appending(component: generation.uuidString, directoryHint: .isDirectory) }

    private struct Manifest: Decodable {
        let id: String
        let name: String
        let version: String
        let entry: String
        let icon: String?
        let author: String?
        let description: String?
        let repository: String?
        let variables: [PersonalSourceVariable]?
    }

    private struct Inspection: Decodable {
        let manifest: Manifest
        let hasDetail: Bool
    }

    private struct ArchiveContents: Sendable {
        let manifest: String
        let entry: String
        let icon: Data?
        let archive: Data
    }

    private static var directory: URL {
        URL.applicationSupportDirectory.appending(component: "MetadataSources", directoryHint: .isDirectory)
    }

    static func list() -> [PersonalMetadataSource] {
        let urls = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
        return urls.compactMap { url in
            guard url.pathExtension == "json",
                  let data = try? Data(contentsOf: url),
                  let record = try? JSONDecoder().decode(Record.self, from: data) else { return nil }
            return record.source
        }.sorted { ($0.createdAt, $0.id) < ($1.createdAt, $1.id) }
    }

    static func load(_ id: String) throws -> Self {
        guard id.range(of: "^[a-z0-9]+(?:-[a-z0-9]+)*$", options: .regularExpression) != nil else {
            throw DeviceMetadataError.invalidInput
        }
        let data = try Data(contentsOf: directory.appending(component: id + ".json"))
        let record = try JSONDecoder().decode(Record.self, from: data)
        return Self(source: record.source, generation: record.generation)
    }

    static func remove(_ id: String) throws {
        let package = try load(id)
        try FileManager.default.removeItem(at: directory.appending(component: id + ".json"))
        try? FileManager.default.removeItem(at: package.directory)
        MetadataSecrets.clear(scope: "device", id: package.generation.uuidString)
    }

    static func install(_ file: URL, origin: PersonalMetadataSource.Origin = .zip, ref: String? = nil, commit: String? = nil) async throws -> PersonalMetadataSource {
        let contents = try await Task.detached { try readArchive(file) }.value
        let inspection: Inspection = try await PersonalMetadataEngine().evaluate(
            "return JSON.stringify(await BookDockPersonalSource.inspect(input.manifest, input.entry))",
            input: ["manifest": contents.manifest, "entry": contents.entry]
        )
        let manifest = inspection.manifest
        let source = PersonalMetadataSource(
            sourceId: manifest.id, name: manifest.name, version: manifest.version, description: manifest.description,
            author: manifest.author, repository: manifest.repository, originType: origin,
            originRef: ref ?? file.lastPathComponent, gitRef: nil, gitCommit: commit,
            hasIcon: contents.icon != nil, hasDetail: inspection.hasDetail, createdAt: Int(Date().timeIntervalSince1970 * 1000),
            variables: manifest.variables
        )
        let package = Self(source: source, generation: UUID())
        let old = try? load(source.id)
        try FileManager.default.createDirectory(at: package.directory, withIntermediateDirectories: true)
        do {
            try Data(contents.entry.utf8).write(to: package.directory.appending(component: "entry.js"))
            if let icon = contents.icon { try icon.write(to: package.directory.appending(component: "icon")) }
            try contents.archive.write(to: package.archive)
            try Task.checkCancellation()
            let record = Record(source: source, generation: package.generation)
            try JSONEncoder().encode(record).write(to: directory.appending(component: source.id + ".json"), options: .atomic)
        } catch {
            try? FileManager.default.removeItem(at: package.directory)
            throw error
        }
        if let old {
            try? FileManager.default.removeItem(at: old.directory)
            MetadataSecrets.clear(scope: "device", id: old.generation.uuidString)
        }
        return source
    }

    private nonisolated static func readArchive(_ file: URL) throws -> ArchiveContents {
        let access = file.startAccessingSecurityScopedResource()
        defer { if access { file.stopAccessingSecurityScopedResource() } }
        let handle = try FileHandle(forReadingFrom: file)
        defer { try? handle.close() }
        guard let bytes = try handle.read(upToCount: 20_000_001), bytes.count <= 20_000_000 else {
            throw DeviceMetadataError.responseTooLarge
        }
        let temporary = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
        try bytes.write(to: temporary, options: .withoutOverwriting)
        defer { try? FileManager.default.removeItem(at: temporary) }
        let zip = try LocalEpubArchive(url: temporary, entryLimit: 4096)
        let manifests = zip.entryNames.filter { $0 == "manifest.json" || ($0.hasSuffix("/manifest.json") && $0.split(separator: "/").count == 2) }
        guard let path = manifests.first(where: { $0 == "manifest.json" }) ?? (manifests.count == 1 ? manifests.first : nil),
              let data = try zip.packageData(for: path, limit: 64_000),
              let manifest = String(data: data, encoding: .utf8) else { throw DeviceMetadataError.invalidInput }
        struct Paths: Decodable { let entry: String; let icon: String? }
        let paths = try JSONDecoder().decode(Paths.self, from: data)
        let prefix = String(path.dropLast("manifest.json".count))
        func read(_ path: String, limit: Int) throws -> Data? {
            guard path.utf8.count <= 512, !path.contains("\\"), !path.contains(":"),
                  path.components(separatedBy: "/").allSatisfy({ !$0.isEmpty && $0 != "." && $0 != ".." }) else {
                throw DeviceMetadataError.invalidInput
            }
            return try zip.packageData(for: prefix + path, limit: limit)
        }
        guard let entryData = try read(paths.entry, limit: 2_000_000), !entryData.isEmpty,
              let entry = String(data: entryData, encoding: .utf8) else { throw DeviceMetadataError.invalidInput }
        let icon = try paths.icon.flatMap { try read($0, limit: 512_000) }
        return ArchiveContents(manifest: manifest, entry: entry, icon: icon, archive: bytes)
    }

    var overrides: [String: String] {
        MetadataSecrets.read(Overrides.self, scope: "device", id: generation.uuidString)?.values ?? [:]
    }

    var values: [String: String] {
        let overrides = overrides
        return (source.variables ?? []).reduce(into: [:]) { values, variable in
            values[variable.key] = overrides[variable.key] ?? variable.default
        }
    }

    func saveOverrides(_ values: [String: String]) throws {
        guard try Self.load(source.id).generation == generation else { throw DeviceMetadataError.unavailable }
        try MetadataSecrets.save(Overrides(revision: UUID(), values: values), scope: "device", id: generation.uuidString)
    }

    func transferID(account: ServerAccount) throws -> UUID {
        struct Transfer: Codable {
            let id: UUID
            let generation: UUID
            let revision: UUID?
        }
        let scope = "transfer|" + MetadataSecrets.accountScope(account)
        let revision = MetadataSecrets.read(Overrides.self, scope: "device", id: generation.uuidString)?.revision
        if let prior = MetadataSecrets.read(Transfer.self, scope: scope, id: source.id),
           prior.generation == generation, prior.revision == revision { return prior.id }
        let transfer = Transfer(id: UUID(), generation: generation, revision: revision)
        try MetadataSecrets.save(transfer, scope: scope, id: source.id)
        return transfer.id
    }

    func clearTransfer(account: ServerAccount) {
        MetadataSecrets.clear(scope: "transfer|" + MetadataSecrets.accountScope(account), id: source.id)
    }
}

final class PersonalMetadataEngine: NSObject, WKScriptMessageHandlerWithReply {
    private var web: WKWebView?
    private var requests: [UUID: Task<Void, Never>] = [:]
    private var continuation: CheckedContinuation<String, Error>?
    func evaluate<T: Decodable>(_ operation: String, input: [String: Any]) async throws -> T {
        guard let file = Bundle.main.url(forResource: "native-personal-source", withExtension: "js"),
              let script = try? String(contentsOf: file, encoding: .utf8) else { throw DeviceMetadataError.unavailable }
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.userContentController.addScriptMessageHandler(self, contentWorld: .page, name: "personalSourceFetch")
        let view = WKWebView(frame: .zero, configuration: config)
        web = view
        let deadline = Task {
            try await Task.sleep(for: .seconds(17))
            finish(.failure(DeviceMetadataError.timeout))
        }
        defer {
            deadline.cancel()
            for request in requests.values { request.cancel() }
            config.userContentController.removeScriptMessageHandler(forName: "personalSourceFetch")
            web = nil
        }
        let code = """
        const policy = document.createElement('meta');
        policy.httpEquiv = 'Content-Security-Policy';
        policy.content = "default-src 'none'; script-src 'wasm-unsafe-eval'; base-uri 'none'; form-action 'none'";
        document.head.append(policy);
        \(script)
        \(operation)
        """
        let json = try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<String, Error>) in
                self.continuation = continuation
                view.callAsyncJavaScript(code, arguments: ["input": input], in: nil, in: .page) { [weak self] result in
                    self?.finish(result.flatMap { value in
                        guard let value = value as? String else { return .failure(DeviceMetadataError.invalidResponse) }
                        return .success(value)
                    })
                }
            }
        } onCancel: {
            Task { @MainActor in self.finish(.failure(CancellationError())) }
        }
        return try JSONDecoder().decode(T.self, from: Data(json.utf8))
    }

    private func finish(_ result: Result<String, Error>) {
        continuation?.resume(with: result)
        continuation = nil
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage,
                               replyHandler: @escaping (Any?, String?) -> Void) {
        guard message.frameInfo.isMainFrame, continuation != nil, let payload = message.body as? [String: Any],
              let address = payload["url"] as? String, let url = URL(string: address) else {
            replyHandler(nil, "Invalid metadata request")
            return
        }
        let input = payload["init"] as? [String: Any] ?? [:]
        let headers = input["headers"] as? [String: String] ?? [:]
        let id = UUID()
        requests[id] = Task {
            defer { requests.removeValue(forKey: id) }
            do {
                let (data, response) = try await Self.fetch(url, method: input["method"] as? String ?? "GET",
                                                       headers: headers, body: input["body"] as? String, limit: 2_000_000)
                let body = Self.decode(data, encoding: response.textEncodingName)
                replyHandler(["status": response.statusCode, "body": body], nil)
            } catch {
                replyHandler(nil, "Metadata request failed")
            }
        }
    }

    private static func decode(_ data: Data, encoding: String?) -> String {
        let head = String(decoding: data.prefix(2048), as: UTF8.self)
        let detected = head.range(of: #"<meta[^>]+charset\s*=\s*["']?[\w-]+"#, options: [.regularExpression, .caseInsensitive])
            .flatMap { head[$0].split(separator: "=").last }
            .map { $0.trimmingCharacters(in: CharacterSet.whitespaces.union(CharacterSet(charactersIn: "\"'"))) }
        let encoding = (encoding ?? detected).flatMap { name -> String.Encoding? in
            let value = CFStringConvertIANACharSetNameToEncoding(name as CFString)
            guard value != kCFStringEncodingInvalidId else { return nil }
            return String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(value))
        }
        let text = encoding.flatMap { String(data: data, encoding: $0) } ?? String(decoding: data, as: UTF8.self)
        return text.first == "\u{FEFF}" ? String(text.dropFirst()) : text
    }

    nonisolated static func fetch(_ url: URL, method rawMethod: String = "GET", headers: [String: String] = [:],
                                  body: String? = nil, limit: Int) async throws -> (Data, HTTPURLResponse) {
        try await PersonalSourceHTTP.fetch(url, method: rawMethod.uppercased(), headers: headers, body: body, limit: limit)
    }
}

extension PersonalMetadataEngine {
    func lookup<T: Decodable>(_ grant: MetadataDeviceGrant, provider: String, query: String, detail: Bool = false) async throws -> T {
        guard grant.valid, let entry = grant.entry, !query.isEmpty, query.utf16.count <= (detail ? 256 : 200) else {
            throw DeviceMetadataError.invalidInput
        }
        let input: [String: Any] = ["entry": entry, "operation": detail ? "getDetail" : "search",
                                    "query": query, "variables": grant.variables, "provider": provider,
                                    "repository": grant.repository ?? ""]
        return try await evaluate(
            "return JSON.stringify(await BookDockPersonalSource.run(input.entry, input.operation, input.query, input.variables, input.provider, input.repository))",
            input: input
        )
    }

    static func cover(_ url: URL) async throws -> Data {
        let (data, response) = try await fetch(url, limit: 8_000_000)
        guard (200..<300).contains(response.statusCode), let type = response.mimeType,
              ["image/jpeg", "image/png", "image/webp"].contains(type) else { throw DeviceMetadataError.invalidResponse }
        return data
    }
}

extension DevicePersonalMetadataPackage {
    static func install(github url: URL) async throws -> PersonalMetadataSource {
        let components = url.pathComponents.filter { $0 != "/" }
        guard url.scheme == "https", url.host == "github.com", url.user == nil, url.password == nil, url.port == nil,
              components.count == 2 || (components.count >= 4 && components[2] == "tree") else {
            throw DeviceMetadataError.invalidInput
        }
        let owner = components[0]
        let repository = components[1].hasSuffix(".git") ? String(components[1].dropLast(4)) : components[1]
        guard [owner, repository].allSatisfy({ $0.range(of: "^[a-zA-Z0-9._-]+$", options: .regularExpression) != nil && $0 != "." && $0 != ".." }) else {
            throw DeviceMetadataError.invalidInput
        }
        let reference = components.count > 2 ? components.dropFirst(3).joined(separator: "/") : "HEAD"
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))
        guard let encoded = reference.addingPercentEncoding(withAllowedCharacters: allowed),
              let api = URL(string: "https://api.github.com/repos/\(owner)/\(repository)/commits/\(encoded)") else {
            throw DeviceMetadataError.invalidInput
        }
        let (response, info) = try await PersonalMetadataEngine.fetch(api, limit: 1_000_000)
        struct Commit: Decodable { let sha: String }
        guard info.statusCode == 200, let commit = try? JSONDecoder().decode(Commit.self, from: response),
              commit.sha.range(of: "^[a-f0-9]{40}$", options: .regularExpression) != nil,
              let download = URL(string: "https://codeload.github.com/\(owner)/\(repository)/zip/\(commit.sha)") else {
            throw DeviceMetadataError.invalidResponse
        }
        let (data, status) = try await PersonalMetadataEngine.fetch(download, limit: 20_000_000)
        guard status.statusCode == 200 else { throw DeviceMetadataError.httpStatus(status.statusCode) }
        let temporary = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString).appendingPathExtension("zip")
        try data.write(to: temporary, options: .withoutOverwriting)
        defer { try? FileManager.default.removeItem(at: temporary) }
        return try await install(temporary, origin: .github, ref: url.absoluteString, commit: commit.sha)
    }
}

enum MetadataSourceOwner {
    private static func preference(_ provider: String, _ account: ServerAccount) -> String {
        "metadata.authority." + MetadataSecrets.accountScope(account) + "|" + provider
    }

    static func usesDeviceKey(_ provider: DeviceMetadataLookup.Provider, account: ServerAccount?) -> Bool {
        guard DeviceMetadataCredentials.hasKey(for: provider) else { return false }
        return !prefersAccount(provider: provider.rawValue, account: account)
    }

    static func prefersAccount(provider: String, account: ServerAccount?) -> Bool {
        guard let account else { return false }
        return UserDefaults.standard.bool(forKey: preference(provider, account))
    }

    static func usesDeviceSource(_ id: String, account: ServerAccount?, accountSources: [PersonalMetadataSource]) -> Bool {
        !prefersAccount(provider: "personal:" + id, account: account) || !accountSources.contains(where: { $0.id == id })
    }

    static func preferDeviceSource(_ id: String, account: ServerAccount) {
        UserDefaults.standard.removeObject(forKey: preference("personal:" + id, account))
    }

    static func preferAccount(provider: String, account: ServerAccount) {
        UserDefaults.standard.set(true, forKey: preference(provider, account))
    }
}
