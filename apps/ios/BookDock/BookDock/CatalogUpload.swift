import Foundation

nonisolated struct CatalogUploadPart: Sendable {
    let name: String
    let file: URL
    let mime: String
    var filename: String? = nil
}

extension BookDockServer {
    func uploadCatalogForm<Value: Decodable>(_ path: [String], jsonField: String? = nil,
        values: [String: Any] = [:], textFields: [String: String] = [:], query: [URLQueryItem] = [], files: [CatalogUploadPart]) async throws -> Value {
        let receipt: CatalogReceipt<Value> = try await uploadCatalogFormReceipt(
            path, jsonField: jsonField, values: values, textFields: textFields, query: query, files: files
        )
        return receipt.data
    }

    func uploadCatalogFormReceipt<Value: Decodable>(_ path: [String], jsonField: String? = nil,
        values: [String: Any] = [:], textFields: [String: String] = [:], query: [URLQueryItem] = [],
        files: [CatalogUploadPart]) async throws -> CatalogReceipt<Value> {
        guard let account else { throw ServerError.status(401) }
        let json = try jsonField.map { _ in try JSONSerialization.data(withJSONObject: values) }
        let boundary = UUID().uuidString
        let temporary = try await Task.detached(priority: .userInitiated) {
            if let json {
                let isTransfer = path == ["books", "import-from-local"]
                let limit = isTransfer ? NativeDomain.limits.transferPayloadBytes : 32 * 1024 * 1024
                guard json.count <= limit else { throw PublicationError.size }
                if isTransfer {
                    let valid: Bool = try NativeDomain.shared.call("validateTransfer", [String(decoding: json, as: UTF8.self)])
                    guard valid else { throw ReaderServiceError.invalidInput }
                }
            }
            return try Self.multipartFile(boundary: boundary, field: jsonField, json: json, textFields: textFields, files: files)
        }.value
        defer { try? FileManager.default.removeItem(at: temporary) }
        try Task.checkCancellation()
        guard self.account == account else { throw ServerError.status(403) }
        var request = try request(path, query: query)
        request.httpMethod = "POST"
        request.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        let (data, response) = try await session.upload(for: request, fromFile: temporary)
        try check(response, data: data)
        guard self.account == account else { throw ServerError.status(403) }
        return try JSONDecoder().decode(CatalogReceipt<Value>.self, from: data)
    }

    private nonisolated static func multipartFile(boundary: String, field: String?, json: Data?,
                                                  textFields: [String: String], files: [CatalogUploadPart]) throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try Data().write(to: url, options: .withoutOverwriting)
        do {
            let output = try FileHandle(forWritingTo: url)
            defer { try? output.close() }
            if let field, let json {
                try output.write(contentsOf: Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(field)\"\r\n\r\n".utf8))
                try output.write(contentsOf: json)
                try output.write(contentsOf: Data("\r\n".utf8))
            }
            for (name, value) in textFields.sorted(by: { $0.key < $1.key }) {
                try output.write(contentsOf: Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(name)\"\r\n\r\n\(value)\r\n".utf8))
            }
            for part in files {
                let access = part.file.startAccessingSecurityScopedResource()
                defer { if access { part.file.stopAccessingSecurityScopedResource() } }
                let name = (part.filename ?? part.file.lastPathComponent).map {
                    $0 == "\"" || $0 == "\\" || $0.isNewline ? "_" : String($0)
                }.joined()
                let header = "--\(boundary)\r\nContent-Disposition: form-data; name=\"\(part.name)\"; filename=\"\(name)\"\r\nContent-Type: \(part.mime)\r\n\r\n"
                try output.write(contentsOf: Data(header.utf8))
                let input = try FileHandle(forReadingFrom: part.file)
                defer { try? input.close() }
                var total = 0
                while let chunk = try input.read(upToCount: 512 * 1024), !chunk.isEmpty {
                    total += chunk.count
                    guard total <= ReadingPublication.maxFileSize else { throw PublicationError.size }
                    try output.write(contentsOf: chunk)
                }
                try output.write(contentsOf: Data("\r\n".utf8))
            }
            try output.write(contentsOf: Data("--\(boundary)--\r\n".utf8))
            return url
        } catch {
            try? FileManager.default.removeItem(at: url)
            throw error
        }
    }
}
