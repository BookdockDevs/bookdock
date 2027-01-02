import Darwin
import Foundation
import Network
import Security

// TLS verifies the requested hostname while TCP connects to a validated public address.
nonisolated enum PersonalSourceHTTP {
    private static let queue = DispatchQueue(label: "BookDock.personal-metadata-network", qos: .utility)
    private static let separator = Data([13, 10, 13, 10])
    private static let newline = Data([13, 10])

    static func fetch(_ url: URL, method: String, headers: [String: String], body: String?, limit: Int) async throws -> (Data, HTTPURLResponse) {
        guard url.absoluteString.utf8.count <= 4096,
              let parts = URLComponents(url: url, resolvingAgainstBaseURL: false), parts.scheme == "https",
              parts.user == nil, parts.password == nil, parts.port == nil || parts.port == 443,
              let host = parts.encodedHost, host.range(of: "^[a-zA-Z0-9.-]+$", options: .regularExpression) != nil,
              ["GET", "HEAD", "POST"].contains(method), (body?.utf8.count ?? 0) <= 1_048_576,
              body == nil || method == "POST", headers.count <= 32 else { throw DeviceMetadataError.invalidInput }
        let endpoints = try await Task.detached { try resolve(host) }.value
        try Task.checkCancellation()
        var path = parts.percentEncodedPath.isEmpty ? "/" : parts.percentEncodedPath
        if let query = parts.percentEncodedQuery { path += "?" + query }

        var fields = ["user-agent": "BookDock/iOS"]
        let reserved = ["host", "content-length", "connection", "transfer-encoding", "proxy-authorization", "cookie", "accept-encoding"]
        for (name, value) in headers {
            let lower = name.lowercased()
            guard lower.range(of: "^[a-z0-9-]{1,100}$", options: .regularExpression) != nil,
                  !reserved.contains(lower), value.utf8.count <= 2048,
                  value.utf8.allSatisfy({ $0 >= 32 && $0 != 127 }) else { throw DeviceMetadataError.invalidInput }
            fields[lower] = value
        }
        fields["host"] = host
        fields["connection"] = "close"
        fields["accept-encoding"] = "identity"
        if method == "POST" { fields["content-length"] = String(body?.utf8.count ?? 0) }
        let head = fields.map { "\($0.key): \($0.value)\r\n" }.joined()
        let request = Data("\(method) \(path) HTTP/1.1\r\n\(head)\r\n\(body ?? "")".utf8)

        let tls = NWProtocolTLS.Options()
        let options = tls.securityProtocolOptions
        sec_protocol_options_set_tls_server_name(options, host)
        sec_protocol_options_add_tls_application_protocol(options, "http/1.1")
        sec_protocol_options_set_verify_block(options, { _, trust, completion in
            let trust = sec_trust_copy_ref(trust).takeRetainedValue()
            let policy = SecPolicyCreateSSL(true, host as CFString)
            let configured = SecTrustSetPolicies(trust, policy) == errSecSuccess
            completion(configured && SecTrustEvaluateWithError(trust, nil))
        }, queue)
        // Connections try validated endpoints only. Retry is limited to connection setup.
        let parameters = NWParameters(tls: tls, tcp: NWProtocolTCP.Options())
        for endpoint in endpoints.prefix(4) {
            let connection = NWConnection(host: endpoint, port: .https, using: parameters)
            do {
                try await start(connection)
            } catch {
                connection.cancel()
                try Task.checkCancellation()
                continue
            }
            return try await withTaskCancellationHandler {
                defer { connection.cancel() }
                let deadline = Task {
                    try await Task.sleep(for: .seconds(10))
                    connection.cancel()
                }
                defer { deadline.cancel() }
                try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                    connection.send(content: request, completion: .contentProcessed { error in
                        if let error { continuation.resume(throwing: error) }
                        else { continuation.resume() }
                    })
                }
                return try await response(connection, url: url, headOnly: method == "HEAD", limit: limit)
            } onCancel: { connection.cancel() }
        }
        throw DeviceMetadataError.network
    }

    private static func resolve(_ host: String) throws -> [NWEndpoint.Host] {
        var hints = addrinfo()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        var result: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(host, nil, &hints, &result) == 0, let result else { throw DeviceMetadataError.network }
        defer { freeaddrinfo(result) }
        var endpoints: [NWEndpoint.Host] = []
        var cursor: UnsafeMutablePointer<addrinfo>? = result
        while let current = cursor {
            let address = current.pointee
            switch address.ai_family {
            case AF_INET:
                var ip = address.ai_addr.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee.sin_addr }
                let octets = withUnsafeBytes(of: &ip) { Array($0) }
                let first = octets[0]
                let second = octets[1]
                guard first != 0, first != 10, first != 127, first < 224,
                      !(first == 100 && (64...127).contains(second)),
                      !(first == 169 && second == 254), !(first == 172 && (16...31).contains(second)),
                      !(first == 192 && [0, 168].contains(second)), !(first == 198 && [18, 19, 51].contains(second)),
                      !(first == 203 && second == 0), let validated = IPv4Address(Data(octets)) else {
                    throw DeviceMetadataError.invalidInput
                }
                endpoints.append(.ipv4(validated))
            case AF_INET6:
                var ip = address.ai_addr.withMemoryRebound(to: sockaddr_in6.self, capacity: 1) { $0.pointee.sin6_addr }
                let octets = withUnsafeBytes(of: &ip) { Array($0) }
                let isDocumentation = octets.prefix(4).elementsEqual([0x20, 0x01, 0x0d, 0xb8])
                let isSpecial = octets[0] == 0x20 && (octets[1] == 0x02 || octets[1] == 0x01 && octets[2] == 0)
                guard (octets[0] & 0xE0) == 0x20, !isDocumentation, !isSpecial,
                      let validated = IPv6Address(Data(octets)) else { throw DeviceMetadataError.invalidInput }
                endpoints.append(.ipv6(validated))
            default: throw DeviceMetadataError.invalidInput
            }
            cursor = address.ai_next
        }
        return endpoints
    }

    private static func start(_ connection: NWConnection) async throws {
        let deadline = Task {
            try await Task.sleep(for: .seconds(3))
            connection.cancel()
        }
        defer { deadline.cancel() }
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                connection.stateUpdateHandler = { state in
                    switch state {
                    case .ready:
                        connection.stateUpdateHandler = nil
                        continuation.resume()
                    case .failed(let error):
                        connection.stateUpdateHandler = nil
                        continuation.resume(throwing: error)
                    case .cancelled:
                        connection.stateUpdateHandler = nil
                        continuation.resume(throwing: DeviceMetadataError.network)
                    default: break
                    }
                }
                connection.start(queue: queue)
            }
        } onCancel: { connection.cancel() }
    }

    private static func response(_ connection: NWConnection, url: URL, headOnly: Bool, limit: Int) async throws -> (Data, HTTPURLResponse) {
        var buffer = Data()
        var response: HTTPURLResponse?
        var chunked = false
        var length: Int?
        while true {
            try Task.checkCancellation()
            let (bytes, complete): (Data, Bool) = try await withCheckedThrowingContinuation { continuation in
                connection.receive(minimumIncompleteLength: 1, maximumLength: 64_000) { bytes, _, complete, error in
                    if let error { continuation.resume(throwing: error) }
                    else { continuation.resume(returning: (bytes ?? Data(), complete)) }
                }
            }
            buffer.append(bytes)
            guard buffer.count <= limit + 256_000 else { throw DeviceMetadataError.responseTooLarge }
            while response == nil {
                guard let end = buffer.range(of: separator) else {
                    guard buffer.count <= 32_000, !complete else { throw DeviceMetadataError.invalidResponse }
                    break
                }
                let lines = String(decoding: buffer[..<end.lowerBound], as: UTF8.self).components(separatedBy: "\r\n")
                let statusLine = lines.first?.split(separator: " ") ?? []
                guard statusLine.count >= 2, ["HTTP/1.1", "HTTP/1.0"].contains(statusLine[0]),
                      let status = Int(statusLine[1]), (100...599).contains(status) else { throw DeviceMetadataError.invalidResponse }
                var headers: [String: String] = [:]
                for line in lines.dropFirst() {
                    guard let divider = line.firstIndex(of: ":") else { throw DeviceMetadataError.invalidResponse }
                    let name = line[..<divider].lowercased()
                    let value = line[line.index(after: divider)...].trimmingCharacters(in: .whitespaces)
                    if let existing = headers[name] { headers[name] = existing + ", " + value }
                    else { headers[name] = value }
                }
                buffer.removeFirst(end.upperBound - buffer.startIndex)
                if (100..<200).contains(status) { continue }
                guard let parsed = HTTPURLResponse(url: url, statusCode: status,
                                                  httpVersion: String(statusLine[0]), headerFields: headers) else {
                    throw DeviceMetadataError.invalidResponse
                }
                if headOnly || status == 204 || status == 304 { return (Data(), parsed) }
                if let encoding = headers["content-encoding"], encoding.lowercased() != "identity" {
                    throw DeviceMetadataError.invalidResponse
                }
                if let transfer = headers["transfer-encoding"] {
                    guard transfer.lowercased() == "chunked" else { throw DeviceMetadataError.invalidResponse }
                    chunked = true
                } else if let size = headers["content-length"] {
                    guard let declared = Int(size), declared >= 0 else { throw DeviceMetadataError.invalidResponse }
                    guard declared <= limit else { throw DeviceMetadataError.responseTooLarge }
                    length = declared
                }
                response = parsed
            }
            guard let response else { continue }
            if !chunked {
                if let length, buffer.count >= length { return (Data(buffer.prefix(length)), response) }
                guard buffer.count <= limit else { throw DeviceMetadataError.responseTooLarge }
                if complete, length == nil { return (buffer, response) }
            } else if complete {
                return (try decodeChunks(buffer, limit: limit), response)
            }
            if complete { throw DeviceMetadataError.invalidResponse }
        }
    }

    private static func decodeChunks(_ buffer: Data, limit: Int) throws -> Data {
        var offset = buffer.startIndex
        var output = Data()
        while offset < buffer.endIndex {
            guard let end = buffer.range(of: newline, in: offset..<buffer.endIndex), end.lowerBound - offset <= 512,
                  let text = String(data: buffer[offset..<end.lowerBound], encoding: .ascii),
                  let size = text.split(separator: ";", maxSplits: 1).first.flatMap({ Int($0, radix: 16) }),
                  size >= 0 else { throw DeviceMetadataError.invalidResponse }
            if size == 0 { return output }
            guard size <= limit - output.count else { throw DeviceMetadataError.responseTooLarge }
            offset = end.upperBound
            guard buffer.endIndex - offset >= size + 2,
                  buffer[offset + size] == 13, buffer[offset + size + 1] == 10 else { throw DeviceMetadataError.invalidResponse }
            output.append(buffer[offset..<(offset + size)])
            offset += size + 2
        }
        throw DeviceMetadataError.invalidResponse
    }
}
