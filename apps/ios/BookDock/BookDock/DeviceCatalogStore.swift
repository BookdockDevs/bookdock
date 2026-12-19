import Foundation
import JavaScriptCore

struct DeviceCatalogMembership: Codable {
    var shelfId: String?
    var categoryPath: [String]?
    var tags: [String] = []
}

struct DeviceCatalogOrganization: Codable {
    struct Shelf: Codable, Identifiable {
        let id: String
        var name: String
        var pinned: Bool
        var hidden: Bool
        var sortOrder: Int
        let createdAt: Int
        var updatedAt: Int
    }

    struct ValueState: Codable {
        let kind: Kind
        let value: String
        var pinned: Bool
        var hidden: Bool
        var sortOrder: Int
        let createdAt: Int
        var updatedAt: Int

        enum Kind: String, Codable { case category, tag }
    }

    var version = 0
    var shelves: [Shelf] = []
    var valueState: [ValueState] = []
}

struct DeviceCatalogStore {
    struct Snapshot: Codable {
        var organization = DeviceCatalogOrganization()
        var membership: [String: DeviceCatalogMembership] = [:]
    }

    struct Projection: Decodable {
        var shelves: [ServerShelf] = []
        var categories: [ServerCategory] = []
        var tags: [ServerTag] = []
        var visibleIDs: Set<String> = []
    }

    struct Sortable: Encodable {
        let id: String
        let name: String
        let bookCount: Int
        let createdAt: Int
        let updatedAt: Int
        let pinned: Bool
    }

    struct Filter: Encodable {
        var shelfId: String?
        var categoryPath: [String]?
        var tag: String?
        var directCategory = false
    }

    struct BookOrderValue: Encodable {
        let id: String
        var text: String? = nil
        var number: Double? = nil
    }

    private struct Row: Encodable {
        let id: String
        let membership: DeviceCatalogMembership
    }

    private let file: URL
    private static let engine: JSValue? = {
        guard let url = Bundle.main.url(forResource: "native-catalog", withExtension: "js"),
              let script = try? String(contentsOf: url, encoding: .utf8), let context = JSContext() else { return nil }
        context.evaluateScript(script)
        return context.objectForKeyedSubscript("BookDockCatalog")
    }()

    init(file: URL = DeviceBook.library.appendingPathComponent(".catalog.json")) {
        self.file = file
    }

    func load() throws -> Snapshot {
        do { return try JSONDecoder().decode(Snapshot.self, from: Data(contentsOf: file)) }
        catch let error as CocoaError where error.code == .fileReadNoSuchFile { return Snapshot() }
    }

    func project(_ snapshot: Snapshot, books: [DeviceBook], accountShelves: [DeviceCatalogOrganization.Shelf] = [],
                 showHidden: Bool = false) throws -> Projection {
        var organization = snapshot.organization
        organization.shelves.append(contentsOf: accountShelves)
        return try call("project", organization, rows(snapshot, books: books.filter { showHidden || $0.hidden != true }), showHidden)
    }

    func matchingIDs(_ snapshot: Snapshot, books: [DeviceBook], filter: Filter) throws -> Set<String> {
        try call("matchingIDs", rows(snapshot, books: books), filter)
    }

    func matchingServerBooks(_ books: [ServerBook], filter: Filter) throws -> [ServerBook] {
        guard filter.shelfId != nil || filter.categoryPath != nil || filter.tag != nil else { return books }
        let wantedCategory = filter.categoryPath.map { $0.map { Data($0.utf8) } }
        let wantedTag = filter.tag.map { Data($0.utf8) }
        return books.filter { book in
            if let shelfId = filter.shelfId {
                if shelfId == "none" {
                    if book.shelfId != nil { return false }
                } else if book.shelfId != shelfId {
                    return false
                }
            }
            if let wantedCategory {
                let bookPath = (book.categoryPath ?? []).map { Data($0.utf8) }
                if wantedCategory.isEmpty {
                    if !bookPath.isEmpty { return false }
                } else if filter.directCategory {
                    if bookPath != wantedCategory { return false }
                } else {
                    if bookPath.count < wantedCategory.count || !bookPath.starts(with: wantedCategory) { return false }
                }
            }
            if let wantedTag {
                let tags = book.tags ?? []
                if !tags.contains(where: { Data($0.utf8) == wantedTag }) { return false }
            }
            return true
        }
    }

    func order(_ rows: [Sortable], preference: DirectorySortPreference?) throws -> [String] {
        guard rows.count > 1 else { return rows.map(\.id) }
        let mode = preference?.mode ?? .manual
        let sorted: [Sortable]
        if mode == .manual {
            sorted = rows
        } else {
            let defaultDir: DirectorySortPreference.Direction = (mode == .name) ? .asc : .desc
            let dir = preference?.dir ?? defaultDir
            let ascending = dir == .asc
            sorted = rows.enumerated().sorted { lhs, rhs in
                let a = lhs.element
                let b = rhs.element
                let order: ComparisonResult
                switch mode {
                case .name:
                    order = a.name.localizedCompare(b.name)
                case .bookCount:
                    order = a.bookCount == b.bookCount ? .orderedSame : (a.bookCount < b.bookCount ? .orderedAscending : .orderedDescending)
                case .recentlyAdded:
                    order = a.createdAt == b.createdAt ? .orderedSame : (a.createdAt < b.createdAt ? .orderedAscending : .orderedDescending)
                case .recentlyUpdated:
                    order = a.updatedAt == b.updatedAt ? .orderedSame : (a.updatedAt < b.updatedAt ? .orderedAscending : .orderedDescending)
                case .manual:
                    order = .orderedSame
                }
                if order != .orderedSame {
                    return ascending ? (order == .orderedAscending) : (order == .orderedDescending)
                }
                return lhs.offset < rhs.offset
            }.map(\.element)
        }
        guard sorted.contains(where: \.pinned) else { return sorted.map(\.id) }
        return (sorted.filter(\.pinned) + sorted.filter { !$0.pinned }).map(\.id)
    }

    func orderBooks(_ rows: [BookOrderValue], direction: BookSortOrder) throws -> [String] {
        guard rows.count > 1 else { return rows.map(\.id) }
        let ascending = direction == .asc
        return rows.sorted { lhs, rhs in
            if let lNum = lhs.number, let rNum = rhs.number {
                if lNum != rNum { return ascending ? lNum < rNum : lNum > rNum }
                return lhs.id.localizedCompare(rhs.id) == .orderedAscending
            }
            if lhs.number != nil || rhs.number != nil {
                return lhs.number != nil
            }
            if let lText = lhs.text, let rText = rhs.text {
                let cmp = lText.localizedCompare(rText)
                if cmp != .orderedSame { return ascending ? cmp == .orderedAscending : cmp == .orderedDescending }
                return lhs.id.localizedCompare(rhs.id) == .orderedAscending
            }
            if lhs.text != nil || rhs.text != nil {
                return lhs.text != nil
            }
            return lhs.id.localizedCompare(rhs.id) == .orderedAscending
        }.map(\.id)
    }

    struct SeedTocRule: Decodable {
        let seedKey: String
        let name: String
        let patterns: [DeviceTocPattern]
    }

    func tocRulePresets() throws -> [SeedTocRule] {
        try call("tocRulePresets")
    }

    func normalizeRuleTransfer(_ resource: BookDockServer.RuleResource, _ value: ServiceJSON) throws -> ServiceJSON {
        try call("normalizeRuleTransfer", resource.rawValue, value)
    }

    func formatArchive(_ data: ServiceJSON, format: ArchiveExportFormat, language: String) throws -> ArchiveExportText {
        try call("formatArchive", data, format, language)
    }

    func mergeReadingSummary(remote: BookDockServer.ReadingSummary?, device: BookDockServer.ReadingSummary?) throws
        -> BookDockServer.ReadingSummary? {
        guard let remote, let device else { return remote ?? device }
        return try call("mergeNativeReadingSummary", remote, device)
    }

    func mergeReadingStats(remote: ArchiveStatsSnapshot, device: ArchiveStatsSnapshot) throws -> ArchiveStatsSnapshot {
        try call("mergeNativeArchiveStats", remote, device)
    }

    func mergeDailyReading(remote: [BookDockServer.ReadingDailyItem], device: [BookDockServer.ReadingDailyItem]) throws
        -> [BookDockServer.ReadingDailyItem] {
        try call("mergeDaily", remote, device)
    }

    struct ThemeIssue: Decodable {
        let line: Int
        let message: String
    }

    func themeFontIDs(_ css: String) throws -> [String] {
        try call("collectThemeFontRefs", css)
    }

    func remapThemeCss(_ css: String, images: [String: String], fonts: [String: String]) throws -> String {
        try call("remapThemeCss", css, images, fonts)
    }

    func cssIssues(_ css: String, ids: [String]) throws -> [ThemeIssue] {
        try call("themeCssIssues", css, ids)
    }

    func captureCount(_ rule: ReaderHighlightRule) throws -> Int {
        try call("ruleGroupCount", rule)
    }

    func initialThemeLibrary() throws -> String {
        try call("initialThemeLibrary")
    }

    func highlightIssue(_ rule: some Encodable) throws -> String {
        try call("themeHighlightIssue", rule)
    }

    func smartColors(_ page: String) throws -> [String: String] {
        try call("generateSmartPalette", page)
    }

    func normalizeThemeLibrary(_ library: String) throws -> String {
        try call("normalizeThemeLibrary", library)
    }

    func removeMembership(_ bookID: UUID) throws {
        var snapshot = try load()
        guard snapshot.membership.removeValue(forKey: bookID.uuidString) != nil else { return }
        try save(snapshot)
    }

    func clearShelfMembership(_ shelfID: String) throws {
        var snapshot = try load()
        let affected = snapshot.membership.filter { $0.value.shelfId == shelfID }
        guard !affected.isEmpty else { return }
        for (bookID, var membership) in affected {
            membership.shelfId = nil
            snapshot.membership[bookID] = membership
        }
        try save(snapshot)
    }

    func setMembership(_ membership: DeviceCatalogMembership, for book: DeviceBook, accountShelfIDs: Set<String> = []) throws {
        let currentBook = try DeviceLibrary.book(book.id)
        guard currentBook.deletedAt == nil, currentBook.catalogRemoved != true else { throw CocoaError(.fileNoSuchFile) }
        var snapshot = try load()
        let validated: DeviceCatalogMembership = try call("validateMembership", membership)
        let bookID = book.id.uuidString
        if let id = validated.shelfId, snapshot.membership[bookID]?.shelfId != id, !accountShelfIDs.contains(id),
           !snapshot.organization.shelves.contains(where: { $0.id == id }) {
            throw CatalogError.unknownShelf
        }
        snapshot.membership[bookID] = validated
        try save(snapshot)
    }

    @discardableResult
    func createShelf(_ name: String) throws -> DeviceCatalogOrganization.Shelf {
        var snapshot = try load()
        let id = "device:" + UUID().uuidString
        let now = Int(Date().timeIntervalSince1970 * 1_000)
        let shelf: DeviceCatalogOrganization.Shelf = try call("createDeviceShelf", snapshot.organization, id, name, now)
        snapshot.organization.shelves.append(shelf)
        try saveOrganization(snapshot.organization, expectedVersion: snapshot.organization.version)
        return shelf
    }

    func renameShelf(_ shelfID: String, name: String) throws {
        var snapshot = try load()
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { throw CatalogError.invalidInput }
        guard let index = snapshot.organization.shelves.firstIndex(where: { $0.id == shelfID }) else {
            throw CatalogError.unknownShelf
        }
        snapshot.organization.shelves[index].name = trimmed
        snapshot.organization.shelves[index].updatedAt = Int(Date().timeIntervalSince1970 * 1_000)
        try saveOrganization(snapshot.organization, expectedVersion: snapshot.organization.version)
    }

    func updateShelfVisibility(_ shelfID: String, pinned: Bool?, hidden: Bool?) throws {
        var snapshot = try load()
        guard let index = snapshot.organization.shelves.firstIndex(where: { $0.id == shelfID }) else {
            throw CatalogError.unknownShelf
        }
        if let pinned { snapshot.organization.shelves[index].pinned = pinned }
        if let hidden { snapshot.organization.shelves[index].hidden = hidden }
        snapshot.organization.shelves[index].updatedAt = Int(Date().timeIntervalSince1970 * 1_000)
        try saveOrganization(snapshot.organization, expectedVersion: snapshot.organization.version)
    }

    func deleteShelf(_ shelfID: String) throws {
        var snapshot = try load()
        guard snapshot.organization.shelves.contains(where: { $0.id == shelfID }) else {
            throw CatalogError.unknownShelf
        }
        snapshot.organization.shelves.removeAll { $0.id == shelfID }
        try saveOrganization(snapshot.organization, expectedVersion: snapshot.organization.version)
    }

    func updateValue(kind: DirectoryKind, value: ServiceJSON, change: DirectoryValueChange) throws {
        struct Result: Decodable {
            let snapshot: Snapshot?
            let conflict: Bool?
        }
        let current = try load()
        let now = Int(Date().timeIntervalSince1970 * 1_000)
        let result: Result = try call("updateDeviceValue", current, kind.rawValue, value, change.deviceFields, now)
        if result.conflict == true { throw CatalogError.nameConflict }
        guard let updated = result.snapshot else { throw CatalogError.invalidInput }
        try save(updated)
    }

    func reorderDirectory(_ kind: DirectoryKind, ids: [String]) throws {
        let current = try load()
        let now = Int(Date().timeIntervalSince1970 * 1_000)
        let updated: DeviceCatalogOrganization = try call("reorderDeviceDirectory", current.organization, kind.rawValue, ids, now)
        try saveOrganization(updated, expectedVersion: current.organization.version)
    }

    func saveOrganization(_ organization: DeviceCatalogOrganization, expectedVersion: Int) throws {
        var snapshot = try load()
        guard snapshot.organization.version == expectedVersion else { throw CatalogError.conflict }
        var validated: DeviceCatalogOrganization = try call("validateDeviceOrganization", organization)
        let removedShelves = Set(snapshot.organization.shelves.map(\.id)).subtracting(validated.shelves.map(\.id))
        for (book, var membership) in snapshot.membership {
            if let shelf = membership.shelfId, removedShelves.contains(shelf) {
                membership.shelfId = nil
                snapshot.membership[book] = membership
            }
        }
        validated.version = expectedVersion + 1
        snapshot.organization = validated
        try save(snapshot)
    }

    private func rows(_ snapshot: Snapshot, books: [DeviceBook]) -> [Row] {
        books.map { Row(id: $0.id.uuidString, membership: snapshot.membership[$0.id.uuidString] ?? DeviceCatalogMembership()) }
    }

    private func save(_ snapshot: Snapshot) throws {
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try JSONEncoder().encode(snapshot).write(to: file, options: .atomic)
    }

    private func call<Result: Decodable>(_ name: String, _ arguments: any Encodable...) throws -> Result {
        guard let engine = Self.engine, let context = engine.context else { throw CatalogError.unavailable }
        let encoder = JSONEncoder()
        let values = try arguments.map { try JSONSerialization.jsonObject(with: encoder.encode($0), options: [.fragmentsAllowed]) }
        context.exception = nil
        guard let result = engine.invokeMethod(name, withArguments: values), context.exception == nil,
              let object = result.toObject() else { throw CatalogError.invalidInput }
        return try JSONDecoder().decode(Result.self, from: JSONSerialization.data(withJSONObject: object, options: [.fragmentsAllowed]))
    }

    private enum CatalogError: LocalizedError {
        case unavailable, invalidInput, unknownShelf, conflict, nameConflict

        var errorDescription: String? {
            switch self {
            case .unavailable: return bookDockText("本机目录组件不可用。")
            case .invalidInput: return bookDockText("目录内容不符合 BookDock 的格式要求。")
            case .unknownShelf: return bookDockText("所选书架已不存在。")
            case .conflict: return bookDockText("目录已更改，请刷新后再试。")
            case .nameConflict: return bookDockText("目标名称已存在。")
            }
        }
    }
}
