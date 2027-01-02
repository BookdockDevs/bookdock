import Foundation

struct ReaderTheme: Codable, Equatable {
    var readingConfig: String? = nil
    var deviceConfig: String? = nil
    var trial: String?
    var customThemes: String? = nil
    var deviceThemes: String? = nil
    var instanceThemes: String? = nil
    var bookSettings: String? = nil
    var availableFonts: [String] = []
    var hiddenFontIDs: Set<String>?
    var availableFontNames: [String: String]? = nil
    var ownedAccountFontIDs: Set<String>? = nil
    var instanceFontIDs: Set<String>? = nil
    var activePresetId: String? = nil
    var fontAliases: [String: String]? = nil
    struct FontPreference: Codable, Equatable {
        var enabled: Bool?
        var displayName: String?
    }
    var fontPreferences: [String: FontPreference]?
    var accountFontOrder: [String]?

    private static let deviceConfigKey = "bookdock.reader.deviceConfig"
    private static let fontOrderKey = "bookdock.reader.deviceFontOrder"

    static func deviceFontPreferenceKey(_ id: String) -> String {
        "reader.font.device.\(id)"
    }

    static func orderedFontIDs(_ available: [String], using preference: [String]) -> [String] {
        var remaining = Set(available)
        let ordered = preference.filter { remaining.remove($0) != nil }
        return ordered + available.filter { remaining.contains($0) }
    }

    static var deviceFontOrder: [String] {
        UserDefaults.standard.stringArray(forKey: fontOrderKey) ?? []
    }

    static func orderedFontIDs(_ available: [String], local: [String], synced: [String]) -> [String] {
        let visible = Set(available)
        let synced = synced.filter(visible.contains)
        let remoteIDs = Set(synced)
        var remaining = synced.makeIterator()
        let merged = local.map { remoteIDs.contains($0) ? remaining.next() ?? $0 : $0 }
        return orderedFontIDs(available, using: merged + Array(remaining))
    }

    static func saveFontOrder(_ ids: [String]) {
        let visible = Set(ids)
        var reordered = ids.makeIterator()
        let previous = deviceFontOrder.map { visible.contains($0) ? reordered.next() ?? $0 : $0 }
        UserDefaults.standard.set(previous + Array(reordered), forKey: fontOrderKey)
    }

    static func replaceFontInOrder(_ localID: String, with accountID: String) {
        var order = deviceFontOrder
        guard order.contains(localID) else { return }
        order.removeAll { $0 == accountID }
        if let index = order.firstIndex(of: localID) { order[index] = accountID }
        UserDefaults.standard.set(order, forKey: fontOrderKey)
    }

    static func device(for content: ReadingContent) -> Self {
        Self().withDeviceSettings(for: content, account: nil)
    }

    func withDeviceAppearance(bookKey: String) -> Self {
        var theme = self
        theme.deviceConfig = Self.deviceSettings()
        theme.bookSettings = Self.deviceBookSettings(bookKey: bookKey)
        theme.deviceThemes = ReadingResources.deviceThemes()
        return theme
    }

    func withDeviceSettings(for content: ReadingContent, account: ServerAccount?) -> Self {
        var theme = withDeviceAppearance(bookKey: content.bookKey)
        theme.activePresetId = Self.activePreset(for: account)
        let fonts = (try? ReadingResources.fontEntries()) ?? []
        let accountFonts = theme.availableFonts.filter { !$0.hasPrefix("device-") }
        let authorized = Set(accountFonts)
        var aliases: [String: String] = [:]
        let slots = fonts.compactMap { font -> String? in
            guard let reference = font.accountResource else { return font.id }
            guard reference.account == account, authorized.contains(reference.id) else { return nil }
            aliases[font.id] = reference.id
            return reference.id
        }
        theme.fontAliases = aliases
        let builtinFonts = BuiltinReadingFont.catalog
        let all = slots + builtinFonts.map(\.id) + accountFonts + aliases.keys.sorted()
        theme.availableFonts = Self.orderedFontIDs(all, using: slots)
        theme.hiddenFontIDs = Set(theme.availableFonts.filter { id in
            let fontID = aliases[id] ?? id
            if !fontID.hasPrefix("device-"), let preferences = theme.fontPreferences {
                return preferences[fontID]?.enabled == false
            }
            return UserDefaults.standard.bool(forKey: Self.deviceFontPreferenceKey(fontID) + ".hidden")
        })
        var names = (theme.availableFontNames ?? [:]).filter { !$0.key.hasPrefix("device-") }
        for font in fonts where font.accountResource == nil { names[font.id] = font.name }
        for font in builtinFonts { names[font.id] = font.name }
        theme.availableFontNames = names
        return theme
    }

    private static func legacyFields(_ appearance: ReaderAppearance) -> [String: Any] {
        [
            "fontSize": appearance.fontSize, "lineHeight": appearance.lineHeight,
            "readingMode": appearance.scrolling ? "scroll" : "page",
        ]
    }

    private static func deviceSettings() -> String? {
        let defaults = UserDefaults.standard
        let legacyConversion = defaults.string(forKey: "bookdock.reader.chineseConversion")
            .flatMap(ReaderControls.ChineseConversion.init(rawValue:))?.rawValue
        if let saved = defaults.string(forKey: deviceConfigKey) {
            guard let legacyConversion, var config = try? configObject(saved),
                  (config["global"] as? [String: Any])?["chineseConversion"] == nil else { return saved }
            editDefaults(["chineseConversion": legacyConversion], in: &config)
            guard let updated = try? serialize(config) else { return saved }
            defaults.set(updated, forKey: deviceConfigKey)
            return updated
        }
        let legacy = ReaderPreferencesStore.loadGlobalAppearance()
        var global = legacyFields(legacy)
        let showMarginals = legacy.marginalsVisible ?? ReaderPreferencesStore.loadShowHeaderFooter()
        global["showHeader"] = showMarginals
        global["showFooter"] = showMarginals
        global["chineseConversion"] = legacyConversion
        if legacy.palette != .system {
            let isNight = legacy.palette == .night
            global["readingThemeMode"] = isNight ? "dark" : "light"
            global[isNight ? "darkReadingThemeId" : "lightReadingThemeId"] = legacy.palette.rawValue
        }
        let presets = ReaderPreferencesStore.loadCustomPresets().map { preset in
            [
                "id": preset.id, "name": preset.name, "snapshot": [
                    "fontSize": preset.fontSize, "lineHeight": preset.lineHeight,
                    "readingMode": preset.scrolling ? "scroll" : "page",
                ],
            ] as [String: Any]
        }
        let value = try? serialize(["global": global, "presets": presets])
        defaults.set(value, forKey: deviceConfigKey)
        return value
    }

    private static func deviceBookSettings(bookKey: String) -> String? {
        let defaults = UserDefaults.standard
        if let data = defaults.data(forKey: bookKey + ".deviceSettings"),
           var settings = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
            settings.removeValue(forKey: "presetBindings")
            settings.removeValue(forKey: "boundPresetId")
            return settings.isEmpty ? nil : try? serialize(settings)
        }
        let legacy = ReaderPreferencesStore.loadEffectiveAppearance(bookKey: bookKey)
        guard legacy.isBookOverride else { return nil }
        var groups: [String: Any] = [
            "font": ["fontSize": legacy.appearance.fontSize],
            "layout": ["lineHeight": legacy.appearance.lineHeight],
            "display": ["readingMode": legacy.appearance.scrolling ? "scroll" : "page"],
        ]
        if legacy.appearance.palette != .system {
            groups["theme"] = ["selections": ["light": ["themeId": legacy.appearance.palette.rawValue, "paletteId": NSNull()]]]
        }
        return try? serialize(groups)
    }

    static func saveDeviceBookSettings(_ settings: [String: Any], for content: ReadingContent) throws {
        let data = try JSONSerialization.data(withJSONObject: settings)
        UserDefaults.standard.set(data, forKey: content.bookKey + ".deviceSettings")
        ReaderPreferencesStore.clearBookOverride(bookKey: content.bookKey)
    }

    static func updateDeviceConfig(_ edit: (inout [String: Any]) throws -> Void) throws -> String {
        var config = try configObject(deviceSettings())
        try edit(&config)
        let encoded = try serialize(config)
        UserDefaults.standard.set(encoded, forKey: deviceConfigKey)
        return encoded
    }

    var availablePresets: [ReaderPresetItem] {
        var items = [ReaderPresetItem]()
        for (raw, fromAccount) in [(deviceConfig, false), (readingConfig, true)] {
            guard let presets = ((try? Self.configObject(raw))?["presets"] as? [[String: Any]]) else { continue }
            for preset in presets {
                guard let id = preset["id"] as? String, let name = preset["name"] as? String,
                      let fields = preset["snapshot"] as? [String: Any] else { continue }
                items.removeAll { $0.id == id }
                items.append(ReaderPresetItem(id: id, name: name, fontSize: fields["fontSize"] as? Int ?? 20,
                    lineHeight: fields["lineHeight"] as? Double ?? 1.6, scrolling: fields["readingMode"] as? String == "scroll",
                    palette: .system, isBuiltIn: false, fromAccount: fromAccount))
            }
        }
        return items
    }

    private func resolvedDisplayValue<T>(_ key: String, parse: (Any?) -> T?) -> T? {
        let book = Self.bookObject(bookSettings)
        if let bookValue = parse((book["display"] as? [String: Any])?[key]) { return bookValue }

        if let active = availablePresets.first(where: { $0.id == activePresetId }),
           let config = try? Self.configObject(active.fromAccount == true ? readingConfig : deviceConfig),
           let presets = config["presets"] as? [[String: Any]],
           let preset = presets.first(where: { $0["id"] as? String == active.id }),
           let presetValue = parse((preset["snapshot"] as? [String: Any])?[key]) {
            return presetValue
        }
        let device = try? Self.configObject(deviceConfig)
        return parse((device?["global"] as? [String: Any])?[key])
    }

    var chineseConversion: ReaderControls.ChineseConversion {
        resolvedDisplayValue("chineseConversion") {
            ($0 as? String).flatMap(ReaderControls.ChineseConversion.init(rawValue:))
        } ?? .off
    }

    var cleanReading: Bool {
        resolvedDisplayValue("cleanReading") { $0 as? Bool } ?? false
    }

    var showFriendIdeas: Bool {
        resolvedDisplayValue("showFriendIdeas") { $0 as? Bool } ?? true
    }

    static func activePreset(for account: ServerAccount?) -> String? {
        UserDefaults.standard.string(forKey: presetKey(for: account))
    }

    static func activatePreset(_ id: String?, for account: ServerAccount?) {
        UserDefaults.standard.set(id, forKey: presetKey(for: account))
    }

    private static func presetKey(for account: ServerAccount?) -> String {
        "bookdock.reader.activePreset." + scope(for: account)
    }

    static func scope(for account: ServerAccount?) -> String {
        account.map { ReadingContent.hash([$0.instance.absoluteString, $0.id]) } ?? "device"
    }

    static func configObject(_ source: String?) throws -> [String: Any] {
        guard let source else { return ["global": [String: Any](), "presets": [[String: Any]]()] }
        guard let object = try JSONSerialization.jsonObject(with: Data(source.utf8)) as? [String: Any],
              object["global"] is [String: Any] else { throw ServerError.invalidResponse }
        return object
    }

    static func serialize(_ object: [String: Any]) throws -> String {
        guard JSONSerialization.isValidJSONObject(object),
              let value = String(data: try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]),
                                 encoding: .utf8) else { throw ServerError.invalidResponse }
        return value
    }

    static func editPreset(_ id: String, fields: [String: Any], in config: inout [String: Any]) throws {
        guard var presets = config["presets"] as? [[String: Any]],
              let index = presets.firstIndex(where: { $0["id"] as? String == id }),
              let snapshot = presets[index]["snapshot"] as? [String: Any] else {
            throw ServerError.invalidResponse
        }
        presets[index]["snapshot"] = snapshot.merging(fields) { _, edited in edited }
        config["presets"] = presets
    }

    static func bookObject(_ source: String?) -> [String: Any] {
        guard let source else { return [:] }
        return (try? JSONSerialization.jsonObject(with: Data(source.utf8))) as? [String: Any] ?? [:]
    }

    static func editDefaults(_ fields: [String: Any], in config: inout [String: Any]) {
        config["global"] = (config["global"] as? [String: Any] ?? [:]).merging(fields) { _, edited in edited }
    }
}

struct ReaderThemeResource: Codable {
    let mime: String
    let data: Data
}
