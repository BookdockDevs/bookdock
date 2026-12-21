import Foundation

struct ReaderThemeCopy {
    let copy: (String, String, ReaderThemeResourceScope?) async throws -> Void
}

/// Resolve dependencies in their original library before flattening a selection.
struct ReaderThemeTransfer {
    typealias Record = [String: Any]
    static let kinds = ["themes": "theme", "palettes": "palette", "css": "css", "highlights": "highlight"]
    private let libraries: [ReaderThemeResourceScope: Record]
    private let defaults: Record
    private var mapped: [ReaderResourceKey: String] = [:]
    private(set) var result: Record
    private(set) var selection = Set<ReaderResourceKey>()

    init(theme: ReaderTheme?) throws {
        libraries = [
            .device: try ReadingResources.themeLibraryObject(theme?.deviceThemes),
            .account: try ReadingResources.personalThemeLibrary(theme?.customThemes),
            .instance: try ReadingResources.themeLibraryObject(ReadingResources.instanceThemeLibrary(theme?.instanceThemes)),
        ]
        defaults = try ReadingResources.themeLibraryObject(DeviceCatalogStore().initialThemeLibrary())
        result = try ReadingResources.themeLibraryObject(nil)
    }

    static func find(_ kind: String, _ id: String, in library: Record?) -> Record? {
        (library?[kind] as? [Record])?.first { $0["id"] as? String == id }
    }

    func contains(_ kind: String, _ id: String, in scope: ReaderThemeResourceScope) -> Bool {
        Self.find(kind, id, in: libraries[scope]) != nil
    }

    func source(_ kind: String, _ id: String, preferred: ReaderThemeResourceScope? = nil) -> ReaderThemeResourceScope? {
        if let preferred, contains(kind, id, in: preferred) { return preferred }
        return ReaderThemeResourceScope.allCases.first { contains(kind, id, in: $0) }
    }

    mutating func add(_ key: ReaderResourceKey, edited: Record? = nil) throws {
        let id = try append(key, edited: edited)
        selection.insert(ReaderResourceKey(kind: key.kind, id: id, scope: key.scope))
    }

    mutating func addPersonalCopy(_ key: ReaderResourceKey) throws {
        _ = try append(key, edited: nil, copying: true)
    }

    private mutating func append(_ key: ReaderResourceKey, edited: Record?, copying: Bool = false) throws -> String {
        if let existing = mapped[key] { return existing }
        guard var record = edited ?? Self.find(key.kind, key.id, in: libraries[key.scope])
                ?? Self.find(key.kind, key.id, in: defaults) else { throw ReaderServiceError.unavailable }
        if key.kind == "themes", var cards = record["cards"] as? Record {
            func dependency(_ kind: String, _ id: String) throws -> String {
                let builtin = kind == "palettes" && ReaderThemeLibraryHelper.builtInPaletteIDs.contains(id)
                let origin = source(kind, id, preferred: edited == nil ? key.scope : nil)
                if builtin && (edited != nil || origin == nil) { return id }
                guard let origin else { throw ReaderServiceError.unavailable }
                let dependency = ReaderResourceKey(kind: kind, id: id, scope: origin)
                if copying, origin != .instance,
                   let card = Self.find(kind, id, in: libraries[origin]),
                   Self.imageIDs(card).isDisjoint(with: sharedImageIDs) { return id }
                if edited != nil, origin == .device, mapped[dependency] == nil,
                   contains(kind, id, in: .account) || contains(kind, id, in: .instance) {
                    let replacement = UUID().uuidString.lowercased()
                    guard var copy = Self.find(kind, id, in: libraries[origin]) else { throw ReaderServiceError.unavailable }
                    copy["id"] = replacement
                    mapped[dependency] = replacement
                    result[kind] = (result[kind] as? [Record] ?? []) + [copy]
                    return replacement
                }
                return try append(dependency, edited: nil, copying: copying)
            }
            if let id = cards["paletteId"] as? String { cards["paletteId"] = try dependency("palettes", id) }
            if let id = cards["cssId"] as? String { cards["cssId"] = try dependency("css", id) }
            cards["highlightIds"] = try (cards["highlightIds"] as? [String] ?? []).map { try dependency("highlights", $0) }
            record["cards"] = cards
        }
        let conflict = Self.find(key.kind, key.id, in: result) != nil
        let id = copying || conflict ? UUID().uuidString.lowercased() : key.id
        mapped[key] = id
        record["id"] = id
        result[key.kind] = (result[key.kind] as? [Record] ?? []) + [record]
        return id
    }

    func deviceFontIDs() throws -> Set<String> {
        let catalog = DeviceCatalogStore()
        let ids = try (result["css"] as? [Record] ?? []).flatMap { try catalog.themeFontIDs($0["contentCss"] as? String ?? "") }
        return Set(ids.filter { $0.hasPrefix("device-") })
    }

    private static func imageIDs(_ card: Record) -> Set<String> {
        Set([card["wallpaperAssetId"] as? String].compactMap { $0 }
            + (card["assets"] as? [Record] ?? []).compactMap { $0["id"] as? String })
    }

    private var sharedImageIDs: Set<String> {
        let shared = libraries[.instance]
        let palettes = shared?["palettes"] as? [Record] ?? []
        let css = shared?["css"] as? [Record] ?? []
        return Set((palettes + css).flatMap(Self.imageIDs))
    }

    mutating func prepareImages(for scope: ReaderThemeResourceScope, fonts: [String: String], copying: Bool = false, fresh: Set<String> = []) throws -> [String: String] {
        var uploads: [String: String] = [:]
        func remote(_ id: String) -> String {
            let isDevice = id.hasPrefix("device-")
            guard scope == .device ? !isDevice : isDevice || copying || fresh.contains(id) else { return id }
            let prefix = scope == .device ? "device-" : ""
            let target = uploads[id] ?? (prefix + UUID().uuidString.lowercased())
            uploads[id] = target
            return target
        }
        result["palettes"] = (result["palettes"] as? [Record] ?? []).map { value in
            var card = value
            if let id = card["wallpaperAssetId"] as? String { card["wallpaperAssetId"] = remote(id) }
            return card
        }
        result["css"] = try (result["css"] as? [Record] ?? []).map { value in
            var card = value
            card["assets"] = (value["assets"] as? [Record] ?? []).map { item in
                var asset = item
                if let id = item["id"] as? String {
                    asset["id"] = remote(id)
                }
                return asset
            }
            for field in ["contentCss", "uiCss"] where !uploads.isEmpty || !fonts.isEmpty {
                if let css = card[field] as? String {
                    card[field] = try DeviceCatalogStore().remapThemeCss(css, images: uploads, fonts: fonts)
                }
            }
            return card
        }
        return uploads
    }

    func writePersonalCopy(to library: inout Record) throws {
        for kind in Self.kinds.keys {
            let copies = result[kind] as? [Record] ?? []
            guard !copies.isEmpty else { continue }
            let existing = library[kind] as? [Record] ?? []
            let ids = Set(existing.compactMap { $0["id"] as? String })
            guard ids.isDisjoint(with: copies.compactMap({ $0["id"] as? String })) else { throw ServerError.status(409) }
            let visible = libraries.values.flatMap { $0[kind] as? [Record] ?? [] } + (defaults[kind] as? [Record] ?? [])
            var names = Set((visible + existing).compactMap { $0["name"] as? String })
            let limit = kind == "highlights" ? 50 : 100
            let namedCopies = try copies.map { record -> Record in
                guard let name = record["name"] as? String else { throw PublicationError.invalid }
                var copy = record
                let unique = Self.uniqueName(name, taken: names, limit: limit)
                names.insert(unique)
                copy["name"] = unique
                return copy
            }
            library[kind] = existing + namedCopies
        }
    }

    private static func uniqueName(_ base: String, taken: Set<String>, limit: Int) -> String {
        let root = String(decoding: base.trimmingCharacters(in: .whitespacesAndNewlines).utf16.prefix(limit), as: UTF16.self)
        if !taken.contains(root) { return root }
        var index = 1
        while true {
            let suffix = "_\(index)"
            let candidate = String(decoding: root.utf16.prefix(max(0, limit - suffix.utf16.count)), as: UTF16.self) + suffix
            if !taken.contains(candidate) { return candidate }
            index += 1
        }
    }

    var publication: Record {
        var assets = Set<String>()
        var items: [Record] = []
        for (kind, apiKind) in Self.kinds {
            for card in result[kind] as? [Record] ?? [] {
                guard let id = card["id"] as? String else { continue }
                if let image = card["wallpaperAssetId"] as? String { assets.insert(image) }
                for image in card["assets"] as? [Record] ?? [] {
                    if let asset = image["id"] as? String { assets.insert(asset) }
                }
                items.append(["kind": apiKind, "itemId": id, "payload": card])
            }
        }
        return ["items": items, "assetIds": Array(assets)]
    }

    func writePersonal(to library: inout Record, root: ReaderResourceKey, publishing: Bool) throws {
        for (key, id) in mapped {
            guard let card = Self.find(key.kind, id, in: result) else { throw PublicationError.invalid }
            var list = library[key.kind] as? [Record] ?? []
            let index = list.firstIndex { $0["id"] as? String == id }
            if key.scope == .account {
                let previous = Self.find(key.kind, id, in: libraries[.account])
                let current = Self.find(key.kind, id, in: library)
                guard NSDictionary(dictionary: previous ?? [:]).isEqual(to: current ?? [:]) else { throw ServerError.status(409) }
            }
            if publishing {
                if key.scope == .account, let index { list.remove(at: index) }
            } else if key == root {
                if let index { list[index] = card }
                else { list.append(card) }
            } else if key.scope == .device {
                guard index == nil else { throw ServerError.status(409) }
                list.append(card)
            }
            library[key.kind] = list
        }
    }
}

struct ReaderThemeDeletion {
    typealias Record = ReaderThemeTransfer.Record
    let account: ServerAccount?
    var shared: [Record] = []
    var personal: Change?
    var device: Change?

    var isEmpty: Bool { shared.isEmpty && personal == nil && device == nil }

    struct Change {
        let before: Record
        let after: Record

        // Optimistic comparison prevents undo from overwriting edits made since deletion.
        func restore(_ library: inout Record) throws {
            guard NSDictionary(dictionary: library).isEqual(to: after) else { throw ServerError.status(409) }
            library = before
        }
    }
}
