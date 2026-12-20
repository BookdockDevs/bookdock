import CryptoKit
import Foundation
import Observation

struct DictionaryRuleFile: Codable {
    var version = 1
    var name: String
    var rule: ServiceJSON
    var revision: String?

    var object: [String: Any] { ["name": name, "version": version, "rule": rule.json] }
    var fields: [String: Any] { rule.json as? [String: Any] ?? [:] }
    var json: String {
        guard let data = try? JSONSerialization.data(withJSONObject: fields, options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]) else { return "" }
        return String(decoding: data, as: UTF8.self)
    }
}

struct DictionaryItem: Codable, Identifiable {
    var id: String
    var name: String
    var kind: String?
    var enabled: Bool
    var mine = true
    var scope = "user"
    var fileNames: [String] = []
    var revision: String?
    var domain: String?
    var presetId: String?
    var linkTemplate: String?

    var mdx: Bool { kind == nil || kind == "mdx" }
    var local: Bool { id.hasPrefix("device-") }
    var bundle: Bool { local && mdx }
    var folder: URL { DictionaryLibrary.root.appending(component: id) }
    var files: [URL] { fileNames.map { folder.appending(component: $0) } }

    mutating func apply(_ file: DictionaryRuleFile) throws {
        let fields = file.fields
        guard let type = fields["kind"] as? String,
              let template = (fields["url"] ?? (fields["request"] as? [String: Any])?["url"]) as? String,
              let host = URL(string: template.replacingOccurrences(of: "{{word}}", with: "word"))?.host else {
            throw DictionaryFailure.invalid
        }
        name = file.name
        kind = type
        domain = host
        revision = file.revision
    }
}

private struct DictionaryPreset: Decodable {
    let id: String
    let file: DictionaryRuleFile
}

struct DictionaryLibrary: Codable {
    static let root = URL.applicationSupportDirectory.appending(component: "Dictionaries")
    var items: [DictionaryItem] = []
    var rules: [String: DictionaryRuleFile] = [:]
    var lastUsedId: String?
    var restoreAvailable: Bool?

    mutating func append(_ raw: DictionaryRuleFile, preset: String? = nil) throws {
        var file = raw
        file.revision = UUID().uuidString
        var item = DictionaryItem(id: "device-" + UUID().uuidString, name: file.name, enabled: false, presetId: preset)
        try item.apply(file)
        items.append(item)
        rules[item.id] = file
    }

    mutating func restore() async throws {
        let presets: [DictionaryPreset] = try await DictionaryEngine().run("presets")
        for preset in presets where !items.contains(where: { $0.presetId == preset.id }) {
            try append(preset.file, preset: preset.id)
        }
        restoreAvailable = false
    }

    static func read(_ key: String) throws -> Self? {
        let url = root.appending(component: key)
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        return try JSONDecoder().decode(Self.self, from: Data(contentsOf: url))
    }

    func write(_ key: String) throws {
        try FileManager.default.createDirectory(at: Self.root, withIntermediateDirectories: true)
        try JSONEncoder().encode(self).write(to: Self.root.appending(component: key), options: [.atomic, .completeFileProtection])
    }
}

@Observable final class DictionaryStore {
    let server: BookDockServer?
    let account: ServerAccount?
    let key: String
    var library = DictionaryLibrary()
    var bundles = DictionaryLibrary()
    var offline = false
    var canUpload = false
    var loadError: String?
    var ready = false
    var isPreview = false
    var customOrder: [String] = []
    var owner: Bool { server?.accountInfo?.role == "owner" }
    var allItems: [DictionaryItem] {
        let combined = library.items + bundles.items
        guard !customOrder.isEmpty else { return combined }
        let positions = Dictionary(uniqueKeysWithValues: customOrder.enumerated().map { ($1, $0) })
        return combined.enumerated().sorted { lhs, rhs in
            let lRank = positions[lhs.element.id] ?? (customOrder.count + lhs.offset)
            let rRank = positions[rhs.element.id] ?? (customOrder.count + rhs.offset)
            return lRank < rRank
        }.map(\.element)
    }
    var enabled: [DictionaryItem] { allItems.filter(\.enabled) }
    var lastKey: String { "dictionary.last." + key }
    var orderKey: String { "dictionary.order." + key }
    var last: String? { UserDefaults.standard.string(forKey: lastKey) ?? library.lastUsedId }

    init(_ connection: BookDockServer?) {
        account = connection?.account
        server = account == nil ? nil : connection
        if let account {
            key = SHA256.hash(data: Data((account.instance.absoluteString + "|" + account.id).utf8))
                .map { String(format: "%02x", $0) }.joined()
        } else { key = "device" }
        customOrder = UserDefaults.standard.stringArray(forKey: "dictionary.order." + key) ?? []
        bundles = (try? DictionaryLibrary.read("bundles")) ?? .init()
        if let saved = try? DictionaryLibrary.read(key) {
            library = saved
            ready = true
        }
    }

    func check() throws {
        try Task.checkCancellation()
        guard server?.account == account else { throw CancellationError() }
    }

    func load() async throws {
        try check()
        loadError = nil
        bundles = try DictionaryLibrary.read("bundles") ?? .init()
        if let server {
            do {
                let fresh: DictionaryLibrary = try await server.get(["dictionaries", "library"])
                try check()
                library = fresh
                offline = false
                var snapshot = fresh
                snapshot.items.removeAll { !$0.mine || $0.mdx || $0.scope != "user" }
                let allowed = Set(snapshot.items.map(\.id))
                snapshot.rules = snapshot.rules.filter { allowed.contains($0.key) }
                try snapshot.write(key)
                if owner { canUpload = true }
            } catch {
                try check()
                offline = true
                if let snapshot = try DictionaryLibrary.read(key) {
                    library = snapshot
                } else {
                    library = .init()
                }
                if !BookDockServer.isTransportFailure(error) {
                    loadError = BookDockServer.userFacingMessage(for: error)
                }
            }
        } else if let saved = try DictionaryLibrary.read(key) {
            library = saved
        } else {
            var first = DictionaryLibrary()
            try await first.restore()
            try check()
            if let existing = try DictionaryLibrary.read(key) { library = existing }
            else { try first.write(key); library = first }
        }
        try check()
        ready = true
    }

    func proxy(_ item: DictionaryItem) -> Bool {
        guard server != nil, item.mine, item.kind == "online", let revision = item.revision else { return false }
        return UserDefaults.standard.string(forKey: "dictionary.proxy." + key + "." + item.id) == revision
    }

    func change(_ route: [String], method: String, data: Any? = nil) async throws -> Data {
        try check()
        guard let server, !offline else { throw DictionaryFailure.offline }
        var request = try server.request(["dictionaries"] + route)
        request.httpMethod = method
        if let data {
            request.httpBody = try JSONSerialization.data(withJSONObject: data)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        let (body, response) = try await server.session.data(for: request)
        try check()
        try server.check(response, data: body)
        return body
    }

    func install(_ files: [DictionaryRuleFile]) async throws {
        if server != nil {
            _ = try await change(["rules", "import"], method: "POST", data: files.map(\.object))
            try await load()
        } else {
            var updated = library
            for file in files { try updated.append(file) }
            try persist(updated)
        }
    }

    func persist(_ updated: DictionaryLibrary, bundle: Bool = false) throws {
        try check()
        guard bundle || server == nil else { throw DictionaryFailure.offline }
        if !isPreview { try updated.write(bundle ? "bundles" : key) }
        if bundle { bundles = updated } else { library = updated }
    }

    func restore() async throws {
        if server != nil {
            _ = try await change(["rules", "restore"], method: "POST")
            try await load()
        } else {
            var updated = library
            try await updated.restore()
            try persist(updated)
        }
    }

    func reorderAll(_ items: [DictionaryItem]) async throws {
        let ids = items.map(\.id)
        customOrder = ids
        UserDefaults.standard.set(ids, forKey: orderKey)
        let bundleItems = items.filter(\.bundle)
        if bundleItems.map(\.id) != bundles.items.map(\.id) {
            var updated = bundles
            updated.items = bundleItems
            try persist(updated, bundle: true)
        }
        let libraryItems = items.filter { !$0.bundle }
        if !offline && libraryItems.map(\.id) != library.items.map(\.id) {
            if server != nil {
                _ = try await change(["order"], method: "PUT", data: ["ids": libraryItems.map(\.id)])
                try await load()
            } else {
                var updated = library
                updated.items = libraryItems
                try persist(updated, bundle: false)
            }
        }
    }

    func remove(_ item: DictionaryItem) async throws {
        if item.local {
            var updated = item.bundle ? bundles : library
            updated.items.removeAll { $0.id == item.id }
            updated.rules[item.id] = nil
            if item.presetId != nil { updated.restoreAvailable = true }
            try persist(updated, bundle: item.bundle)
            if item.bundle { try FileManager.default.removeItem(at: item.folder) }
        } else {
            _ = try await change([item.id], method: "DELETE")
            UserDefaults.standard.removeObject(forKey: "dictionary.proxy." + key + "." + item.id)
            try await load()
        }
    }

    func save(_ item: DictionaryItem?, name: String, file: DictionaryRuleFile?, shared: Bool, relay: Bool) async throws {
        let changed = file != nil && file?.json != item.flatMap { library.rules[$0.id]?.json }
        if item?.local == true || server == nil {
            guard let item else {
                guard let file else { throw DictionaryFailure.invalid }
                return try await install([file])
            }
            var updated = item.bundle ? bundles : library
            guard let index = updated.items.firstIndex(where: { $0.id == item.id && $0.revision == item.revision }) else {
                throw DictionaryFailure.changed
            }
            if changed, var file {
                file.revision = UUID().uuidString
                try updated.items[index].apply(file)
                updated.rules[item.id] = file
            }
            updated.items[index].name = name
            updated.rules[item.id]?.name = name
            try persist(updated, bundle: item.bundle)
            return
        }
        let target: DictionaryItem
        if let item { target = item }
        else {
            guard let file else { throw DictionaryFailure.invalid }
            struct Created: Decodable { let data: DictionaryItem }
            let response = try await change(["rules"], method: "POST", data: file.object)
            target = try JSONDecoder().decode(Created.self, from: response).data
        }
        var patch: [String: Any] = [:]
        if target.name != name { patch["name"] = name }
        if owner && shared != (target.scope == "instance") { patch["scope"] = shared ? "instance" : "user" }
        if item != nil, changed, let file {
            patch["rule"] = file.rule.json
            patch["revision"] = target.revision
        }
        if !patch.isEmpty { _ = try await change([target.id], method: "PATCH", data: patch) }
        try await load()
        guard let saved = library.items.first(where: { $0.id == target.id }) else { throw DictionaryFailure.unavailable }
        if saved.mine && saved.kind == "online" {
            guard library.rules[saved.id]?.json == file?.json else { throw DictionaryFailure.changed }
            UserDefaults.standard.set(relay ? saved.revision : nil, forKey: "dictionary.proxy." + key + "." + saved.id)
        }
    }

    func toggle(_ item: DictionaryItem) async throws {
        if item.local {
            var updated = item.bundle ? bundles : library
            guard let index = updated.items.firstIndex(where: { $0.id == item.id && $0.revision == item.revision }) else {
                throw DictionaryFailure.changed
            }
            updated.items[index].enabled.toggle()
            try persist(updated, bundle: item.bundle)
        } else {
            var patch: [String: Any] = ["enabled": !item.enabled]
            patch["revision"] = item.revision
            _ = try await change([item.id], method: "PATCH", data: patch)
            try await load()
        }
    }

    func engine(_ item: DictionaryItem) -> DictionaryEngine {
        if item.bundle { return DictionaryEngine(.init(files: item.files)) }
        if item.mdx { return DictionaryEngine(.init(server: server, id: item.id)) }
        return DictionaryEngine()
    }

    func lookup(_ item: DictionaryItem, word: String, engine: DictionaryEngine, fallback: (String?) -> Void) async throws -> DictionaryResult {
        try check()
        guard enabled.contains(where: { $0.id == item.id && $0.revision == item.revision }) else { throw DictionaryFailure.changed }
        if item.bundle { return try await engine.run("lookup", ["word": word]) }
        if !item.mine, item.kind == "external", let url = item.linkTemplate {
            return try await engine.direct(.object(["kind": .string("external"), "url": .string(url)]), word: word,
                                           instance: server?.baseURL, fallback: fallback)
        }
        if item.mine && !item.mdx {
            guard let file = library.rules[item.id], item.revision == file.revision, file.fields["kind"] as? String == item.kind else {
                throw DictionaryFailure.changed
            }
            if offline || !proxy(item) {
                return try await engine.direct(file.rule, word: word, instance: server?.baseURL, fallback: fallback)
            }
        }
        guard let server, !offline else { throw DictionaryFailure.offline }
        let route = ["dictionaries", item.id, "lookup"]
        if item.mdx { return try await server.get(route, query: [.init(name: "word", value: word)]) }
        guard item.kind == "online", let revision = item.revision else { throw DictionaryFailure.changed }
        return try await server.readingMutation("POST", route, ["word": word, "revision": revision])
    }
}
