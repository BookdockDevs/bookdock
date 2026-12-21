import Foundation
import Security

struct DeviceAIConnection: Codable, Identifiable {
    enum Dialect: String, Codable { case openAI, anthropic, gemini, ollama }

    var id = UUID()
    var name: String
    var dialect: Dialect
    var endpoint: URL
    var remoteID: String? = nil
    var accountScope: String? = nil

    var destination: String {
        ReadingContent.hash([remoteID ?? id.uuidString, dialect.rawValue, endpoint.absoluteString])
    }

    func validate() throws {
        guard !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let address = URLComponents(url: endpoint, resolvingAgainstBaseURL: false),
              let host = address.host, !host.isEmpty,
              address.user == nil, address.password == nil, address.query == nil, address.fragment == nil,
              address.scheme == "https" || address.scheme == "http" else { throw ReaderServiceError.invalidInput }
    }
}

struct DeviceAIModel: Codable, Identifiable {
    var id = UUID()
    let connectionID: UUID
    var name: String
    var upstreamID: String
    var enabled = true
    /// Mirrored availability for models provisioned from a server connection.
    /// A missing value keeps models created before server-model mirroring available.
    var remoteEnabled: Bool? = nil
}

final class DeviceAIProvider {
    private struct Credential: Codable {
        let destination: String
        let key: String
    }

    private final class RedirectGuard: NSObject, URLSessionTaskDelegate {
        nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                                    newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }

    private let session: URLSession

    init() {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpShouldSetCookies = false
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.timeoutIntervalForRequest = 120
        configuration.timeoutIntervalForResource = 180
        session = URLSession(configuration: configuration, delegate: RedirectGuard(), delegateQueue: nil)
    }

    private func credentialQuery(_ id: UUID) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "BookDock.device-ai",
            kSecAttrAccount as String: id.uuidString
        ]
    }

    func hasCredential(for connection: DeviceAIConnection) throws -> Bool {
        try key(for: connection) != nil
    }

    private func key(for connection: DeviceAIConnection) throws -> String? {
        var query = credentialQuery(connection.id)
        query[kSecReturnData as String] = true
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
        let credential = try JSONDecoder().decode(Credential.self, from: data)
        guard credential.destination == connection.destination else { throw ReaderServiceError.unavailable }
        return credential.key
    }

    func setCredential(_ secret: String?, for connection: DeviceAIConnection) throws {
        let query = credentialQuery(connection.id)
        guard let secret, !secret.isEmpty else {
            let status = SecItemDelete(query as CFDictionary)
            guard status == errSecSuccess || status == errSecItemNotFound else {
                throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
            }
            return
        }
        guard connection.endpoint.scheme == "https", secret.utf8.count <= 4096,
              secret.utf8.allSatisfy({ (33...126).contains($0) }) else { throw ReaderServiceError.invalidInput }
        let value = try JSONEncoder().encode(Credential(destination: connection.destination, key: secret))
        let update = [kSecValueData as String: value]
        var status = SecItemUpdate(query as CFDictionary, update as CFDictionary)
        if status == errSecItemNotFound {
            var insert = query.merging(update) { _, new in new }
            insert[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            status = SecItemAdd(insert as CFDictionary, nil)
        }
        guard status == errSecSuccess else { throw NSError(domain: NSOSStatusErrorDomain, code: Int(status)) }
    }

    func discover(_ connection: DeviceAIConnection) async throws -> [String] {
        let path: String
        switch connection.dialect {
        case .openAI: path = "/models"
        case .anthropic: path = "/v1/models"
        case .gemini: path = "/v1beta/models"
        case .ollama: path = "/api/tags"
        }
        let result = try await request(connection, path: path)
        let models: [[String: Any]]?
        let field: String
        switch connection.dialect {
        case .openAI, .anthropic: models = result["data"] as? [[String: Any]]; field = "id"
        case .gemini: models = result["models"] as? [[String: Any]]; field = "name"
        case .ollama: models = result["models"] as? [[String: Any]]; field = "name"
        }
        guard let models else { throw ReaderServiceError.invalidResponse }
        var seen = Set<String>()
        return models.prefix(500).compactMap { model in
            guard var id = model[field] as? String, !id.isEmpty else { return nil }
            if connection.dialect == .gemini {
                guard (model["supportedGenerationMethods"] as? [String])?.contains("generateContent") == true else { return nil }
                if id.hasPrefix("models/") { id.removeFirst(7) }
            }
            return seen.insert(id).inserted ? id : nil
        }
    }

    func chat(_ messages: [ReaderAIMessage], model: String, connection: DeviceAIConnection) async throws -> String {
        let history = messages.map { message in
            var content = message.content
            if let context = message.context {
                let values = [("{SELTEXT}", context.selection), ("{SELPARA}", context.paragraph ?? ""),
                              ("{CHAPTER}", context.chapterReferences?.first?.text ?? "")]
                let pattern = #/\{SELTEXT\}|\{SELPARA\}|\{CHAPTER\}/#
                var index = content.startIndex
                var expanded = ""
                var consumed = Set<String>()
                for match in content.matches(of: pattern) {
                    let token = String(match.output)
                    guard let value = values.first(where: { $0.0 == token })?.1, !value.isEmpty else { continue }
                    expanded += content[index..<match.range.lowerBound] + value
                    index = match.range.upperBound
                    consumed.insert(token)
                }
                expanded += content[index...]
                content = expanded
                let extra = values.filter { !consumed.contains($0.0) && !$0.1.isEmpty }.map(\.1)
                if !extra.isEmpty { content += "\n\nAttached book text:\n" + extra.joined(separator: "\n\n") }
            }
            return ["role": message.role.rawValue, "content": content]
        }
        let result: [String: Any]
        let output: String?
        switch connection.dialect {
        case .openAI:
            result = try await request(connection, path: "/chat/completions", body: ["model": model, "messages": history, "stream": false])
            let message = (result["choices"] as? [[String: Any]])?.first?["message"] as? [String: Any]
            output = message?["content"] as? String
        case .anthropic:
            result = try await request(connection, path: "/v1/messages", body: ["model": model, "messages": history, "max_tokens": 4096])
            output = (result["content"] as? [[String: Any]])?.compactMap { $0["text"] as? String }.joined()
        case .gemini:
            let id = model.hasPrefix("models/") ? String(model.dropFirst(7)) : model
            guard !id.isEmpty, id.utf8.allSatisfy({ byte in
                (48...57).contains(byte) || (65...90).contains(byte) || (97...122).contains(byte) || [45, 46, 95].contains(byte)
            }) else { throw ReaderServiceError.invalidInput }
            let contents: [[String: Any]] = history.map {
                ["role": $0["role"] == "assistant" ? "model" : "user", "parts": [["text": $0["content"] ?? ""]]]
            }
            result = try await request(connection, path: "/v1beta/models/\(id):generateContent", body: ["contents": contents])
            let content = (result["candidates"] as? [[String: Any]])?.first?["content"] as? [String: Any]
            output = (content?["parts"] as? [[String: Any]])?.compactMap { $0["text"] as? String }.joined()
        case .ollama:
            result = try await request(connection, path: "/api/chat", body: ["model": model, "messages": history, "stream": false])
            output = (result["message"] as? [String: Any])?["content"] as? String
        }
        guard let output, !output.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw ReaderServiceError.invalidResponse
        }
        return String(output.prefix(100_000))
    }

    func stream(_ connection: DeviceAIConnection, model: String, body: [String: Any],
                event: (String) throws -> Void) async throws {
        let path: String
        switch connection.dialect {
        case .openAI: path = "/chat/completions"
        case .anthropic: path = "/v1/messages"
        case .ollama: path = "/api/chat"
        case .gemini:
            let id = model.hasPrefix("models/") ? String(model.dropFirst(7)) : model
            guard !id.isEmpty, id.utf8.allSatisfy({ byte in
                (48...57).contains(byte) || (65...90).contains(byte) || (97...122).contains(byte) || [45, 46, 95].contains(byte)
            }) else { throw ReaderServiceError.invalidInput }
            path = "/v1beta/models/\(id):streamGenerateContent"
        }
        var request = try makeRequest(connection, path: path, body: body)
        if connection.dialect == .gemini {
            guard let url = request.url else { throw ReaderServiceError.invalidInput }
            request.url = url.appending(queryItems: [URLQueryItem(name: "alt", value: "sse")])
        }
        let ndjson = connection.dialect == .ollama
        request.setValue(ndjson ? "application/x-ndjson" : "text/event-stream", forHTTPHeaderField: "Accept")
        let (bytes, rawResponse) = try await session.bytes(for: request)
        defer { bytes.task.cancel() }
        guard let response = rawResponse as? HTTPURLResponse else { throw ReaderServiceError.invalidResponse }
        guard (200..<300).contains(response.statusCode) else { throw ReaderServiceError.provider(response.statusCode) }
        for try await line in bytes.lines {
            try Task.checkCancellation()
            guard ndjson || line.hasPrefix("data:") else { continue }
            let raw = (ndjson ? line : String(line.dropFirst(5))).trimmingCharacters(in: .whitespaces)
            if raw == "[DONE]" { break }
            if !raw.isEmpty { try event(raw) }
        }
    }

    private func makeRequest(_ connection: DeviceAIConnection, path: String, body: [String: Any]?) throws -> URLRequest {
        try connection.validate()
        guard var endpoint = URLComponents(url: connection.endpoint, resolvingAgainstBaseURL: false) else {
            throw ReaderServiceError.invalidInput
        }
        var base = endpoint.percentEncodedPath
        while base.hasSuffix("/") { base.removeLast() }
        var suffix = path
        switch connection.dialect {
        case .openAI:
            if base.hasSuffix("/chat/completions") { base.removeLast("/chat/completions".count) }
            if base.isEmpty { base = "/v1" }
        case .anthropic, .gemini, .ollama:
            let version = path.split(separator: "/").first.map { "/" + $0 } ?? ""
            let versions = connection.dialect == .gemini ? ["/v1beta", "/v1"] : [version]
            if versions.contains(where: { base.hasSuffix($0) }) {
                suffix = String(path.dropFirst(version.count))
            }
        }
        endpoint.percentEncodedPath = base + suffix
        guard let url = endpoint.url else { throw ReaderServiceError.invalidInput }
        var request = URLRequest(url: url)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        let secret = try key(for: connection)
        switch connection.dialect {
        case .anthropic:
            guard let secret else { throw ReaderServiceError.unavailable }
            request.setValue(secret, forHTTPHeaderField: "x-api-key")
            request.setValue("2023-06-01", forHTTPHeaderField: "anthropic-version")
        case .gemini:
            guard let secret else { throw ReaderServiceError.unavailable }
            request.setValue(secret, forHTTPHeaderField: "x-goog-api-key")
        case .openAI, .ollama:
            if let secret { request.setValue("Bearer \(secret)", forHTTPHeaderField: "Authorization") }
        }
        return request
    }

    private func request(_ connection: DeviceAIConnection, path: String, body: [String: Any]? = nil) async throws -> [String: Any] {
        let request = try makeRequest(connection, path: path, body: body)
        let (data, rawResponse) = try await session.data(for: request)
        guard let response = rawResponse as? HTTPURLResponse else { throw ReaderServiceError.invalidResponse }
        guard (200..<300).contains(response.statusCode) else { throw ReaderServiceError.provider(response.statusCode) }
        guard let result = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw ReaderServiceError.invalidResponse
        }
        return result
    }
}
