import Foundation

struct DeviceTocPattern: Codable, Equatable {
    let level: Int
    let regex: String
    let replacement: String?
    var enabled = true
}

struct DeviceTocSelection: Codable, Equatable {
    let patterns: [DeviceTocPattern]?
    let label: String?
    var auto = false
}

struct DeviceTocRule: Codable, Identifiable {
    var id = UUID().uuidString
    var name: String
    var enabled = true
    var patterns: [DeviceTocPattern]
    var seedKey: String? = nil
}

struct InstanceTocRule: Codable, Identifiable {
    let id: String
    let name: String
    let enabled: Bool
    let sortOrder: Int
    let patterns: [DeviceTocPattern]
    let builtIn: Bool
    let mine: Bool
    let availability: String
    let createdAt: Int
    let updatedAt: Int
}

struct ReaderReplacementRule: Codable, Equatable, Identifiable, Sendable {
    var id: String
    var matchType: String
    var pattern: String?
    var replacement: String?
    var isRegex: Bool
    var applyTo: String
    var enabled: Bool
    var effectiveEnabled: Bool?
    var spineHref: String?
    var textOffset: Int?
    var originalText: String?
    var revisionId: String?
    var bookId: String?
    var locationAvailable: Bool?
    var name: String? = nil
    var group: String? = nil
    var mine: Bool? = nil
    var hasOverride: Bool? = nil
    var availability: String? = nil
    var createdAt: Int? = nil

    // Only the device reader merges account globals with rules stored on this device.
    var deviceBookAccount: ServerAccount? = nil

    private enum CodingKeys: String, CodingKey {
        case id, matchType, pattern, replacement, isRegex, applyTo, enabled, effectiveEnabled
        case spineHref, textOffset, originalText, revisionId, bookId, locationAvailable
        case name, group, mine, hasOverride, availability, createdAt
    }

    var isEffectivelyEnabled: Bool {
        effectiveEnabled ?? enabled
    }

    func nextOverrideValue(for desired: Bool) -> Bool? {
        if hasOverride == true && desired == enabled { return nil }
        return desired
    }
}

struct DeviceTxtChapter: Decodable {
    let title: String
    let level: Int
    let startOffset: Int
    let endOffset: Int
    let contentStartOffset: Int
    let wordCount: Int
}

enum ReadingRules {
    struct DeviceRules: Codable {
        var toc: [DeviceTocRule] = []
        var tocSeeded: Bool? = nil
        var replacements: [ReaderReplacementRule] = []
        var overrides: [String: [String: Bool]] = [:]
        var uploadedToc: [String: AccountReadingResource]? = nil
        var uploadedReplacements: [String: AccountReadingResource]? = nil

        var localToc: [DeviceTocRule] { toc.filter { uploadedToc?[$0.id] == nil } }
        var localReplacements: [ReaderReplacementRule] { replacements.filter { uploadedReplacements?[$0.id] == nil } }
    }

    static var file: URL { URL.applicationSupportDirectory.appending(component: "BookDock/reading-rules.json") }

    static func deviceRules() throws -> DeviceRules {
        do { return try JSONDecoder().decode(DeviceRules.self, from: Data(contentsOf: file)) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile { return DeviceRules() }
    }

    static func seededDeviceRules() throws -> DeviceRules {
        var rules = try deviceRules()
        guard rules.tocSeeded != true else { return rules }
        let presets = try DeviceCatalogStore().tocRulePresets()
        for preset in presets where !rules.toc.contains(where: {
            $0.seedKey == preset.seedKey || ($0.name == preset.name && $0.patterns == preset.patterns)
        }) {
            rules.toc.append(DeviceTocRule(name: preset.name, enabled: true, patterns: preset.patterns, seedKey: preset.seedKey))
        }
        rules.tocSeeded = true
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(rules).write(to: file, options: .atomic)
        return rules
    }

    @discardableResult
    static func restoreBuiltInDeviceTocRules() throws -> Int {
        let presets = try DeviceCatalogStore().tocRulePresets()
        var added = 0
        try editDeviceRules { rules in
            for preset in presets where !rules.toc.contains(where: { $0.seedKey == preset.seedKey }) {
                rules.toc.append(DeviceTocRule(name: preset.name, enabled: true, patterns: preset.patterns, seedKey: preset.seedKey))
                added += 1
            }
            rules.tocSeeded = true
        }
        return added
    }

    static func deduplicatedLocalToc(_ local: [DeviceTocRule], remote: [InstanceTocRule]) -> [DeviceTocRule] {
        guard !remote.isEmpty else { return local }
        // Unedited device built-in presets serve as the offline fallback; once an account catalog
        // is loaded, the server's own built-in rules (even if customized or from an older release)
        // take over without duplicating them.
        return local.filter { $0.seedKey == nil }
    }

    static func editDeviceRules(_ change: (inout DeviceRules) throws -> Void) throws {
        var rules = try deviceRules()
        try change(&rules)
        guard Set(rules.toc.map(\.id)).count == rules.toc.count,
              Set(rules.replacements.map(\.id)).count == rules.replacements.count,
              rules.toc.allSatisfy({ rule in
                  !rule.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !rule.patterns.isEmpty &&
                  rule.patterns.enumerated().allSatisfy { $0.offset + 1 == $0.element.level && !$0.element.regex.isEmpty }
              }),
              rules.replacements.allSatisfy({ rule in
                  if rule.matchType == "pattern" { return rule.pattern?.isEmpty == false }
                  return rule.matchType == "point" && rule.bookId != nil && rule.revisionId != nil &&
                      rule.spineHref?.isEmpty == false && (rule.textOffset ?? -1) >= 0 && rule.originalText?.isEmpty == false
              }) else { throw ReaderServiceError.invalidInput }
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(rules).write(to: file, options: .atomic)
    }

    static func importDeviceRules(_ resource: BookDockServer.RuleResource, file: URL) throws {
        let value = try ruleFile(file)
        let normalized = try DeviceCatalogStore().normalizeRuleTransfer(resource, value)
        guard case .object(let envelope) = normalized, case .array(let items)? = envelope["rules"] else {
            throw ReaderServiceError.invalidInput
        }
        try editDeviceRules { destination in
            for item in items {
                guard case .object(var fields) = item else { throw ReaderServiceError.invalidInput }
                fields["id"] = .string(UUID().uuidString)
                switch resource {
                case .toc:
                    destination.toc.append(try JSONDecoder().decode(DeviceTocRule.self, from: JSONEncoder().encode(ServiceJSON.object(fields))))
                case .replacements:
                    fields["matchType"] = .string("pattern")
                    destination.replacements.append(try JSONDecoder().decode(ReaderReplacementRule.self, from: JSONEncoder().encode(ServiceJSON.object(fields))))
                }
            }
        }
    }

    static func exportDeviceRules(_ resource: BookDockServer.RuleResource, ids: Set<String>? = nil) throws -> CatalogFile {
        let rules = try deviceRules()
        let payload: [String: Any]
        switch resource {
        case .toc:
            let entries = try rules.localToc.filter { ids?.contains($0.id) ?? true }.map { rule -> [String: Any] in
                ["name": rule.name, "enabled": rule.enabled,
                 "patterns": try JSONSerialization.jsonObject(with: JSONEncoder().encode(rule.patterns))]
            }
            payload = ["kind": "bookdock.toc-rules", "formatVersion": 1, "rules": entries]
        case .replacements:
            let entries = rules.localReplacements.filter { ids?.contains($0.id) ?? true }.compactMap { rule -> [String: Any]? in
                guard rule.matchType == "pattern", rule.bookId == nil, let pattern = rule.pattern else { return nil }
                return ["pattern": pattern, "replacement": rule.replacement.map { $0 as Any } ?? NSNull(),
                        "isRegex": rule.isRegex, "applyTo": rule.applyTo, "enabled": rule.enabled,
                        "name": rule.name.map { $0 as Any } ?? NSNull(), "group": rule.group.map { $0 as Any } ?? NSNull()]
            }
            payload = ["kind": "bookdock.text-replacements", "formatVersion": 1, "rules": entries]
        }
        let raw = try JSONSerialization.data(withJSONObject: payload)
        let value = try JSONDecoder().decode(ServiceJSON.self, from: raw)
        let output = try DeviceCatalogStore().normalizeRuleTransfer(resource, value)
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        let bytes = try encoder.encode(output)
        guard bytes.count <= 2 * 1024 * 1024 else { throw PublicationError.size }
        let url = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString).appendingPathExtension("json")
        try bytes.write(to: url)
        return CatalogFile(url: url, filename: "\(resource.rawValue).json")
    }

    static func ruleFile(_ file: URL) throws -> ServiceJSON {
        let access = file.startAccessingSecurityScopedResource()
        defer { if access { file.stopAccessingSecurityScopedResource() } }
        guard (try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0) <= 2 * 1024 * 1024 else {
            throw PublicationError.size
        }
        let data = try Data(contentsOf: file)
        guard data.count <= 2 * 1024 * 1024 else { throw PublicationError.size }
        return try JSONDecoder().decode(ServiceJSON.self, from: data)
    }

    private static func replacementCache(for content: ReadingContent, account: ServerAccount) -> URL {
        let key = ReadingContent.hash([account.instance.absoluteString, account.id, content.positionKey, "replacements"])
        return URL.applicationSupportDirectory.appending(component: "BookDock/RuleCache").appending(component: key + ".json")
    }

    static func cachedReplacements(for content: ReadingContent, server: BookDockServer) -> [ReaderReplacementRule] {
        guard let account = server.account, (try? server.readingScope(content)) != nil else { return [] }
        let cache = replacementCache(for: content, account: account)
        if let data = try? Data(contentsOf: cache),
           let rules = try? JSONDecoder().decode([ReaderReplacementRule].self, from: data) {
            return rules
        }
        return server.cachedGlobalReplacementRules().filter {
            $0.matchType == "pattern" && ($0.bookId == nil || $0.bookId?.isEmpty == true)
        }
    }

    static func cacheReplacements(_ rules: [ReaderReplacementRule], for content: ReadingContent, account: ServerAccount) {
        let cache = replacementCache(for: content, account: account)
        try? FileManager.default.createDirectory(at: cache.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? JSONEncoder().encode(rules).write(to: cache, options: .atomic)
    }

    static func replacements(for content: ReadingContent, server: BookDockServer?) async -> [ReaderReplacementRule] {
        let account = server?.account
        let accountRules: [ReaderReplacementRule]
        if case .device = content, let server {
            accountRules = (try? await server.globalReplacementRules()) ?? []
        } else if let server, let account {
            do {
                let fetched = try await server.replacementRules(for: content)
                guard server.account == account else { return [] }
                cacheReplacements(fetched, for: content, account: account)
                accountRules = fetched
            } catch where BookDockServer.isTransportFailure(error) {
                return cachedReplacements(for: content, server: server)
            } catch { accountRules = [] }
        } else { accountRules = [] }
        guard case .device = content else { return accountRules }
        return deviceReplacements(for: content, accountRules: accountRules, account: account,
                                  device: (try? deviceRules()) ?? DeviceRules())
    }

    static func cachedDeviceReplacements(for content: ReadingContent, server: BookDockServer?) -> [ReaderReplacementRule] {
        deviceReplacements(for: content, accountRules: server?.cachedGlobalReplacementRules() ?? [], account: server?.account,
                           device: (try? deviceRules()) ?? DeviceRules())
    }

    static func deviceReplacementsForExport(for content: ReadingContent, server: BookDockServer?) async throws -> [ReaderReplacementRule] {
        let account = server?.account
        let globals = if let server, account != nil {
            try await server.globalReplacementRules()
        } else {
            [ReaderReplacementRule]()
        }
        guard server?.account == account else { throw CancellationError() }
        return try deviceReplacements(for: content, accountRules: globals, account: account, device: deviceRules())
    }

    private static func deviceReplacements(for content: ReadingContent, accountRules: [ReaderReplacementRule],
                                           account: ServerAccount?, device: DeviceRules) -> [ReaderReplacementRule] {
        guard case .device(let id, _) = content else { return [] }
        let overrides = device.overrides[content.bookKey] ?? [:]
        let local = device.replacements.filter { rule in
            if rule.matchType == "pattern" && rule.bookId == nil {
                return true
            }
            return rule.bookId?.lowercased() == id.uuidString.lowercased()
        }
        let globals = accountRules.filter { $0.matchType == "pattern" && $0.bookId == nil }.map { rule in
            var result = rule
            result.deviceBookAccount = account
            return result
        }
        let merged = mergedRules(device: local, accountRules: globals,
                                 uploads: device.uploadedReplacements, account: account, id: \.id)
        return orderedRules(merged, resource: .replacements, account: account, id: \.id).map { rule in
            var result = rule
            // Older device rules may contain a snapshot of enabled from creation.
            let isGlobal = rule.matchType == "pattern" && rule.bookId == nil
            result.effectiveEnabled = isGlobal ? overrides[rule.id] : nil
            result.hasOverride = isGlobal && result.effectiveEnabled != nil
            if rule.matchType == "point" && rule.revisionId != content.revisionID {
                result.locationAvailable = false
            }
            return result
        }
    }

    static func mergedRules<Rule>(device: [Rule], accountRules: [Rule], uploads: [String: AccountReadingResource]?,
                                  account: ServerAccount?, id: KeyPath<Rule, String>) -> [Rule] {
        let localIDs = Set(device.map { $0[keyPath: id] })
        let mounted = (uploads ?? [:]).filter { $0.value.account == account && localIDs.contains($0.key) }.mapValues(\.id)
        let mountedIDs = Set(mounted.values)
        var remote = Dictionary(accountRules.map { ($0[keyPath: id], $0) }, uniquingKeysWith: { first, _ in first })
        let remaining = accountRules.filter { !mountedIDs.contains($0[keyPath: id]) }
        return remaining + device.compactMap { rule in
            let localID = rule[keyPath: id]
            if let accountID = mounted[localID] { return remote.removeValue(forKey: accountID) }
            return uploads?[localID] == nil ? rule : nil
        }
    }

    private static func orderKey(_ resource: BookDockServer.RuleResource, account: ServerAccount) -> String {
        "bookdock.reader.ruleOrder." + ReadingContent.hash([account.instance.absoluteString, account.id, resource.rawValue])
    }

    static func orderedRules<Rule>(_ rules: [Rule], resource: BookDockServer.RuleResource,
                                   account: ServerAccount?, id: KeyPath<Rule, String>) -> [Rule] {
        guard let account else { return rules }
        let pendingKey = ReadingOrderSync.key(ReaderTheme.scope(for: account), resource.rawValue)
        guard let order = UserDefaults.standard.stringArray(forKey: orderKey(resource, account: account))
                ?? ReadingOrderSync.shared.pending[pendingKey] else {
            return rules
        }
        let indexed = Dictionary(rules.map { ($0[keyPath: id], $0) }, uniquingKeysWith: { first, _ in first })
        return ResourceOrderDraft.reordered(rules.map { $0[keyPath: id] }, using: order).compactMap { indexed[$0] }
    }

    static func saveOrder(_ ids: [String]?, resource: BookDockServer.RuleResource, account: ServerAccount) {
        UserDefaults.standard.set(ids, forKey: orderKey(resource, account: account))
    }

    fileprivate static func rememberUpload(_ localID: String, reference: AccountReadingResource,
                                          resource: BookDockServer.RuleResource) throws {
        try editDeviceRules { rules in
            switch resource {
            case .toc:
                rules.uploadedToc = (rules.uploadedToc ?? [:]).merging([localID: reference]) { _, new in new }
            case .replacements:
                rules.uploadedReplacements = (rules.uploadedReplacements ?? [:]).merging([localID: reference]) { _, new in new }
                for key in Array(rules.overrides.keys) {
                    guard var overrides = rules.overrides[key], let enabled = overrides.removeValue(forKey: localID) else { continue }
                    overrides[reference.id] = enabled
                    rules.overrides[key] = overrides
                }
            }
        }
        let key = orderKey(resource, account: reference.account)
        if let order = UserDefaults.standard.stringArray(forKey: key), order.contains(localID) {
            let updated = order.filter { $0 != reference.id }.map { $0 == localID ? reference.id : $0 }
            UserDefaults.standard.set(updated, forKey: key)
        }
    }

    static func deviceToc(bookID: UUID, selection: DeviceTocSelection?, apply: Bool) async throws -> [DeviceTxtChapter] {
        struct Facts: Decodable { let chapters: [DeviceTxtChapter] }
        var book = try DeviceLibrary.book(bookID)
        guard book.format == "txt", book.deletedAt == nil, book.catalogRemoved != true else { throw PublicationError.invalid }
        let base = book.content.revisionID
        let revision = UUID().uuidString
        let input = book.directory.appending(component: "original.txt")
        let staging = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
        try FileManager.default.createDirectory(at: staging, withIntermediateDirectories: false)
        defer { try? FileManager.default.removeItem(at: staging) }
        book.contentRevision = revision
        let staged = DevicePublicationImport(book: book, directory: staging, input: input, tocRule: selection, conversionOnly: true)
        _ = try await PublicationReader.validateImport(staged, normalizeTitle: false)
        let facts = try JSONDecoder().decode(Facts.self, from: Data(contentsOf: staging.appending(component: "txt.json")))
        guard apply else { return facts.chapters }
        try Task.checkCancellation()
        var latest = try DeviceLibrary.book(bookID)
        guard latest.content.revisionID == base, latest.deletedAt == nil, latest.catalogRemoved != true else {
            throw ReaderServiceError.unavailable
        }
        let destination = book.activePublicationDirectory
        try FileManager.default.createDirectory(at: destination.deletingLastPathComponent(), withIntermediateDirectories: true)
        try FileManager.default.moveItem(at: staging, to: destination)
        latest.contentRevision = revision
        do {
            try DeviceLibrary.save(latest)
        } catch {
            try? FileManager.default.removeItem(at: destination)
            throw error
        }
        return facts.chapters
    }
}

extension BookDockServer {
    enum RuleResource: String { case toc = "toc-rules", replacements }

    func discardRuleCatalogs() {
        guard let account else { return }
        for resource in [RuleResource.toc, .replacements] {
            try? FileManager.default.removeItem(at: ruleCatalogCacheURL(resource, account: account))
            UserDefaults.standard.removeObject(forKey: accountRuleCatalogKey(resource, account: account))
        }
    }

    func cachedTocRules() -> [InstanceTocRule]? {
        guard let account else { return nil }
        return cachedRuleCatalog(.toc, account: account)
    }

    func cachedReplacements() -> [ReaderReplacementRule]? {
        guard let account else { return nil }
        let rules: [ReaderReplacementRule]? = cachedRuleCatalog(.replacements, account: account)
        return rules?.filter { $0.matchType == "pattern" && $0.bookId == nil }
    }

    func tocRules() async throws -> [InstanceTocRule] {
        try await accountRuleCatalog(.toc)
    }

    private func accountRuleCatalog<Rule: Codable>(_ resource: RuleResource) async throws -> [Rule] {
        guard let account else { throw ServerError.status(401) }
        let key = ReadingOrderSync.key(ReaderTheme.scope(for: account), resource.rawValue)
        let receipt = ReadingOrderSync.shared.receipts[key]
        do {
            let fetched: [Rule] = try await get([resource.rawValue])
            guard self.account == account else { throw ServerError.status(403) }
            if ReadingOrderSync.shared.receipts[key] != receipt,
               let current: [Rule] = cachedRuleCatalog(resource, account: account) {
                return current
            }
            try? saveRuleCatalog(fetched, resource: resource, account: account)
            return fetched
        } catch let error as ServerError where [403, 404].contains(error.httpStatus ?? 0) {
            try? FileManager.default.removeItem(at: ruleCatalogCacheURL(resource, account: account))
            UserDefaults.standard.removeObject(forKey: accountRuleCatalogKey(resource, account: account))
            throw error
        } catch where Self.isTransportFailure(error) {
            guard self.account == account, let cached: [Rule] = cachedRuleCatalog(resource, account: account) else { throw error }
            return cached
        }
    }

    private func accountRuleCatalogKey(_ resource: RuleResource, account: ServerAccount) -> String {
        "bookdock.reader.rules." + ReadingContent.hash([account.instance.absoluteString, account.id, resource.rawValue])
    }

    private func ruleCatalogCacheURL(_ resource: RuleResource, account: ServerAccount) -> URL {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        let scope = ReadingContent.hash([account.instance.absoluteString, account.id, resource.rawValue])
        return caches.appendingPathComponent("RuleCatalogs", isDirectory: true)
            .appendingPathComponent(scope + ".json")
    }

    private func cachedRuleCatalog<Rule: Codable>(_ resource: RuleResource, account: ServerAccount) -> [Rule]? {
        let url = ruleCatalogCacheURL(resource, account: account)
        if let data = try? Data(contentsOf: url),
           let rules = try? JSONDecoder().decode([Rule].self, from: data) {
            return rules
        }
        let legacyKey = accountRuleCatalogKey(resource, account: account)
        if let legacy = UserDefaults.standard.data(forKey: legacyKey),
           let rules = try? JSONDecoder().decode([Rule].self, from: legacy) {
            try? saveRuleCatalog(rules, resource: resource, account: account)
            return rules
        }
        return nil
    }

    private func saveRuleCatalog<Rule: Codable>(_ rules: [Rule], resource: RuleResource, account: ServerAccount) throws {
        let url = ruleCatalogCacheURL(resource, account: account)
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(rules).write(to: url, options: .atomic)
        UserDefaults.standard.removeObject(forKey: accountRuleCatalogKey(resource, account: account))
    }

    func uploadDeviceRule<Rule: Codable & Identifiable>(_ resource: RuleResource, id: String, fields: [String: Any],
                                                       as _: Rule.Type) async throws where Rule.ID == String {
        guard let account else { throw ServerError.status(401) }
        var payload = fields
        payload["deviceRuleId"] = id
        let receipt: Rule = try await readingMutation("POST", [resource.rawValue], payload)
        guard self.account == account else { throw ServerError.status(403) }
        var cached: [Rule] = cachedRuleCatalog(resource, account: account) ?? []
        if let existing = cached.firstIndex(where: { $0.id == receipt.id }) { cached[existing] = receipt }
        else { cached.append(receipt) }
        try saveRuleCatalog(cached, resource: resource, account: account)
        try ReadingRules.rememberUpload(id, reference: AccountReadingResource(account: account, id: receipt.id), resource: resource)
    }

    func seedTocRules() async throws -> [InstanceTocRule] {
        try await readingMutation("POST", ["toc-rules", "seed"], [:])
    }

    func batchDeleteReadingRules(_ resource: RuleResource, ids: [String]) async throws {
        let _: ServiceJSON? = try await readingMutation("POST", [resource.rawValue, "batch-delete"], ["ruleIds": ids])
    }

    func setReplacementOverride(id: String, bookID: String, enabled: Bool?) async throws {
        let _: ReaderReplacementRule = try await readingMutation("PUT", ["replacements", id, "override"],
            ["bookId": bookID, "enabled": enabled as Any? ?? NSNull()])
    }

    func editReadingRule(_ resource: RuleResource, method: String, path: [String] = [],
                         fields: [String: ServiceJSON]) async throws -> ServiceJSON {
        try await readingMutation(method, [resource.rawValue] + path, fields.mapValues(\.json))
    }

    func updateRuleOrder(_ resource: RuleResource, ids: [String], account: ServerAccount) async throws {
        switch resource {
        case .toc:
            try await updateRuleOrder(resource, ids: ids, account: account, as: InstanceTocRule.self)
        case .replacements:
            try await updateRuleOrder(resource, ids: ids, account: account, as: ReaderReplacementRule.self) {
                $0.matchType == "pattern" && $0.bookId == nil
            }
        }
    }

    private func updateRuleOrder<Rule: Codable & Identifiable>(
        _ resource: RuleResource, ids: [String], account: ServerAccount, as _: Rule.Type,
        isOrderable: (Rule) -> Bool = { _ in true }
    ) async throws where Rule.ID == String {
        let field = resource == .toc ? "tocRuleIds" : "replacementIds"
        func write(_ order: [String]) async throws -> [Rule] {
            guard self.account == account else { throw CancellationError() }
            return try await readingMutation("PUT", [resource.rawValue, "reorder"], [field: order])
        }

        let updated: [Rule]
        do {
            updated = try await write(ids)
        } catch let error as ServerError where error.httpStatus == 404 {
            guard self.account == account else { throw CancellationError() }
            let current: [Rule] = try await get([resource.rawValue])
            let currentIDs = current.filter(isOrderable).map(\.id)
            let reordered = ResourceOrderDraft.reordered(currentIDs, using: ids)
            updated = reordered == currentIDs ? current : try await write(reordered)
        }
        guard self.account == account else { throw CancellationError() }
        try saveRuleCatalog(updated, resource: resource, account: account)
    }

    func importReadingRules(_ resource: RuleResource, file: URL) async throws -> ServiceJSON {
        let value = try ReadingRules.ruleFile(file)
        guard case .object(let body) = value else { throw ReaderServiceError.invalidInput }
        return try await readingMutation("POST", [resource.rawValue, "import"], body.mapValues(\.json))
    }

    func replacementRules(for content: ReadingContent) async throws -> [ReaderReplacementRule] {
        guard let account else { throw ServerError.status(401) }
        var query: [URLQueryItem] = []
        if case .server = content { query.append(URLQueryItem(name: "bookId", value: try readingScope(content).book)) }
        let rules: [ReaderReplacementRule] = try await get(["replacements"], query: query)
        guard self.account == account else { throw ServerError.status(403) }
        return rules
    }

    func globalReplacementRules() async throws -> [ReaderReplacementRule] {
        try await accountRuleCatalog(.replacements).filter { $0.matchType == "pattern" && $0.bookId == nil }
    }

    func cachedGlobalReplacementRules() -> [ReaderReplacementRule] {
        cachedReplacements() ?? []
    }

    func deleteReplacement(_ id: String) async throws {
        try await bookLifecycle("DELETE", ["replacements", id])
    }

    func rebuildServerToc(bookID: String, libraryID: String? = nil, workID: String? = nil, linkID: String? = nil,
                          preview: Bool, fields: [String: ServiceJSON]) async throws -> ServiceJSON {
        let action = preview ? "toc-preview" : "re-toc"
        let root: [String]
        if let libraryID, let workID, let linkID { root = ["libraries", libraryID, "books", workID, "versions", linkID] }
        else { root = ["books", bookID] }
        return try await readingMutation("POST", root + [action], fields.mapValues(\.json))
    }
}
