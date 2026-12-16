import Foundation

struct DictionaryExport: Identifiable {
    let id = UUID()
    let urls: [URL]
    var temporary: URL?
}

extension DictionaryStore {
    func parse(_ data: Data) async throws -> [DictionaryRuleFile] {
        guard data.count <= 512 * 1024, let body = String(data: data, encoding: .utf8) else { throw DictionaryFailure.invalid }
        return try await DictionaryEngine().run("import", ["body": body])
    }

    func importFiles(_ files: [URL], rules: Bool, upload: Bool) async throws {
        let scoped = files.filter { $0.startAccessingSecurityScopedResource() }
        defer { for url in scoped { url.stopAccessingSecurityScopedResource() } }
        if rules {
            var values: [DictionaryRuleFile] = []
            for file in files {
                let data = try await DictionarySource.read(file, offset: 0, length: 524289, exact: false)
                values += try await parse(data)
                guard values.count <= 50 else { throw DictionaryFailure.tooLarge }
            }
            try check()
            try await install(values)
            return
        }
        let names = files.map(\.lastPathComponent)
        let main = files.filter { $0.pathExtension.lowercased() == "mdx" }
        guard files.count <= 64, main.count == 1, let mdx = main.first,
              Set(names.map { $0.lowercased() }).count == files.count,
              files.allSatisfy({ ["mdx", "mdd", "css"].contains($0.pathExtension.lowercased()) }),
              names.allSatisfy({ $0.rangeOfCharacter(from: CharacterSet(charactersIn: "\"\\/\r\n")) == nil }) else {
            throw DictionaryFailure.invalid
        }
        if upload {
            guard let server, canUpload, !offline else { throw DictionaryFailure.unavailable }
            let boundary = UUID().uuidString
            let payload = try await Self.multipart(files, boundary: boundary)
            defer { try? FileManager.default.removeItem(at: payload) }
            try check()
            var request = try server.request(["dictionaries"])
            request.httpMethod = "POST"
            request.setValue("multipart/form-data; boundary=" + boundary, forHTTPHeaderField: "Content-Type")
            let (body, response) = try await server.session.upload(for: request, fromFile: payload)
            try server.check(response, data: body)
            try await load()
            return
        }
        let item = DictionaryItem(id: "device-" + UUID().uuidString, name: mdx.deletingPathExtension().lastPathComponent,
                                  kind: "mdx", enabled: true, fileNames: names)
        try FileManager.default.createDirectory(at: item.folder, withIntermediateDirectories: true)
        do {
            try await Self.copy(files, into: item.folder)
            let _: Bool = try await engine(item).run("validate")
            var updated = bundles
            updated.items.append(item)
            try persist(updated, bundle: true)
        } catch {
            try? FileManager.default.removeItem(at: item.folder)
            throw error
        }
    }

    nonisolated private static func copy(_ files: [URL], into directory: URL) async throws {
        for file in files {
            try Task.checkCancellation()
            let info = try file.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey])
            guard info.isRegularFile == true, info.isSymbolicLink != true else { throw DictionaryFailure.invalid }
            try FileManager.default.copyItem(at: file, to: directory.appending(component: file.lastPathComponent))
        }
    }

    nonisolated private static func multipart(_ files: [URL], boundary: String) async throws -> URL {
        let url = URL.temporaryDirectory.appending(component: UUID().uuidString)
        try Data().write(to: url)
        do {
            let output = try FileHandle(forWritingTo: url)
            defer { try? output.close() }
            var size = 0
            for file in files {
                let header = "--\(boundary)\r\nContent-Disposition: form-data; name=\"files\"; filename=\"\(file.lastPathComponent)\"\r\nContent-Type: application/octet-stream\r\n\r\n"
                try output.write(contentsOf: Data(header.utf8))
                let input = try FileHandle(forReadingFrom: file)
                defer { try? input.close() }
                while let data = try input.read(upToCount: 512 * 1024), !data.isEmpty {
                    try Task.checkCancellation()
                    size += data.count
                    guard size <= 256 * 1024 * 1024 else { throw DictionaryFailure.tooLarge }
                    try output.write(contentsOf: data)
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

    func export(_ items: [DictionaryItem]) async throws -> DictionaryExport {
        try check()
        guard !items.isEmpty, items.allSatisfy(\.mine) else { throw DictionaryFailure.invalid }
        if items.allSatisfy(\.bundle) { return DictionaryExport(urls: items.flatMap(\.files)) }
        let directory = URL.temporaryDirectory.appending(component: UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: false)
        do {
            if items.contains(where: \.mdx) {
                guard let server, !offline else { throw DictionaryFailure.offline }
                var request = try server.request(["dictionaries", "export"])
                request.httpMethod = "POST"
                request.httpBody = try JSONSerialization.data(withJSONObject: ["ids": items.map(\.id)])
                request.setValue("application/json", forHTTPHeaderField: "Content-Type")
                let (download, response) = try await server.session.download(for: request)
                try check()
                try server.check(response)
                let file = directory.appending(component: "bookdock-dictionaries.zip")
                try FileManager.default.moveItem(at: download, to: file)
                return DictionaryExport(urls: [file], temporary: directory)
            }
            let rules = items.compactMap { library.rules[$0.id]?.object }
            guard rules.count == items.count else { throw DictionaryFailure.changed }
            var urls: [URL] = []
            for offset in stride(from: 0, to: rules.count, by: 50) {
                let group = Array(rules[offset..<min(offset + 50, rules.count)])
                let data = try JSONSerialization.data(withJSONObject: group.count == 1 ? group[0] as Any : group, options: [.prettyPrinted, .withoutEscapingSlashes])
                let file = directory.appending(component: "bookdock-rules-\(urls.count + 1).json")
                try data.write(to: file)
                urls.append(file)
            }
            return DictionaryExport(urls: urls, temporary: directory)
        } catch {
            try? FileManager.default.removeItem(at: directory)
            throw error
        }
    }
}
