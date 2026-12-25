import SwiftUI
import UniformTypeIdentifiers

extension ReadingScreen {
    @ViewBuilder
    func trialEditor(_ request: ReaderTrial) -> some View {
        let scope = ReaderTheme.scope(for: server?.account)
        let fonts = appearanceSnapshot.fontOptions.filter { !$0.hidden(scope, 0) }
        switch request.draft {
        case .palette(let value):
            ReaderPaletteEditorSheet(initial: value, imageData: loadThemeImage) { draft in
                try await savePalette(draft)
                recordTrialComponent(.palette(draft), editorID: request.id)
            }
        case .css(let value):
            ReaderCssEditorSheet(initial: value, cursor: request.cursor, fonts: fonts, imageData: loadThemeImage) { draft in
                try await saveCssCard(draft)
                recordTrialComponent(.css(draft), editorID: request.id)
            }
        case .definition(let value):
            let instance = server?.accountInfo?.role == "owner" ? try? ReadingResources.instanceThemeLibrary(theme?.instanceThemes) : nil
            ReaderDefinitionEditor(
                draft: value, snapshot: appearanceSnapshot,
                library: ReaderComponentLibrary(
                    device: theme?.deviceThemes, account: theme?.customThemes, instance: instance,
                    connected: server?.account != nil, fonts: fonts, imageData: loadThemeImage,
                    savePalette: savePalette, saveCss: saveCssCard, themeCopy: themeCopy
                ),
                savedComponents: request.parent == nil ? request.saved : []
            ) { draft in
                try await saveThemeDefinition(draft)
                recordTrialComponent(.definition(draft), editorID: request.id)
            }
        }
    }

    func recordTrialComponent(_ component: ReaderComponentDraft, editorID: UUID) {
        guard var editor = resumeTrial, editor.id == editorID, var parent = editor.parent else { return }
        parent.recordSavedComponent(component, in: &editor.saved)
        editor.parent = parent
        resumeTrial = editor
    }

    func startTrial(_ request: ReaderTrial) throws {
        var library = try ReadingResources.themeLibraryObject(nil)
        var images: [ReaderImageRef] = []
        switch request.previewDraft {
        case .palette(var value):
            value.id = nil
            try ReaderThemeLibraryHelper.upsertPalette(value, in: &library)
            images = [value.wallpaper].compactMap { $0 }
        case .css(var value):
            value.id = nil
            try ReaderThemeLibraryHelper.upsertCssCard(value, in: &library)
            images = value.assets
        case .definition(var value):
            value.rule.enabled = true
            try ReaderThemeLibraryHelper.upsert(value.kind, id: nil, newID: request.draft.id, fields: value.fields(), in: &library)
        }
        var preview = theme ?? ReaderTheme()
        preview.trial = try ReaderTheme.serialize(library)
        var assets: [String: ReaderThemeResource] = [:]
        for image in images {
            guard let data = image.data else { continue }
            guard let source = CGImageSourceCreateWithData(data as CFData, nil),
                  let type = CGImageSourceGetType(source), let mime = UTType(type as String)?.preferredMIMEType else {
                throw PublicationError.invalid
            }
            assets[image.id] = ReaderThemeResource(mime: mime, data: data)
        }
        controls.trialImages = assets
        trialAccount = server?.account
        trialTheme = preview
        trial = request
        resumeTrial = nil
        awaitingTrialPanelDismissal = panel != nil
        panel = nil
        chromeVisible = false
        controls.applyAppearance(appearance, theme: preview)
    }

    func finishTrial() {
        guard let trial else { return }
        controls.trialImages = [:]
        self.trial = nil
        trialTheme = nil
        controls.applyAppearance(appearance, theme: theme)
        if trialAccount == server?.account {
            resumeTrial = trial
            if !awaitingTrialPanelDismissal { panel = .trialEditor }
        }
    }

    func panelDidDismiss() {
        if awaitingTrialPanelDismissal {
            awaitingTrialPanelDismissal = false
            if resumeTrial != nil {
                panel = .trialEditor
                return
            }
        } else if let editor = resumeTrial {
            if let parent = editor.parent {
                resumeTrial = ReaderTrial(draft: .definition(parent), saved: editor.saved)
                panel = .trialEditor
            } else {
                resumeTrial = nil
                panel = .appearance
            }
            return
        }
        if let queuedDraft {
            draft = queuedDraft
            self.queuedDraft = nil
        } else if let queuedShareDraft {
            shareDraft = queuedShareDraft
            self.queuedShareDraft = nil
        }
    }

    func handleTapZone(_ zone: PublicationReader.TapZone) {
        if controls.footnoteOpen { return }
        if controls.selection != nil {
            controls.clearSelection()
            return
        }
        if resolvedScrolling || chromeVisible {
            chromeVisible.toggle()
            return
        }
        switch zone {
        case .left:
            controls.navigate(chromePrefs.singleHandMode ? "next" : "previous")
        case .right:
            controls.navigate("next")
        case .center:
            chromeVisible.toggle()
        }
    }

    func setReadingThemeMode(_ mode: String) {
        guard ["system", "light", "dark"].contains(mode) else { return }
        editReaderDefaults(["readingThemeMode": mode])
    }

    var bookOverrideGroups: Set<ReaderSettingGroup> {
        let book = ReaderTheme.bookObject(theme?.bookSettings)
        var groups = Set<ReaderSettingGroup>()
        for group in ReaderSettingGroup.allCases where book[group.rawValue] != nil {
            groups.insert(group)
        }
        return groups
    }

    func selectReadingTheme(_ id: String) {
        applyThemePatch(kind: "theme", id: id)
    }

    func applyThemePatch(kind: String, id: String?, mode: String? = nil) {
        guard let source = theme else { return }
        let forBook = bookOverrideGroups.contains(.theme)
        controls.resolveAppearancePatch(
            kind: kind,
            id: id,
            mode: mode,
            source: source,
            systemDark: effectiveSystemDark,
            forBook: forBook
        ) { fields in
            if forBook {
                do {
                    var book = ReaderTheme.bookObject(theme?.bookSettings)
                    book.removeValue(forKey: "editingBook")
                    book["theme"] = fields
                    try saveLocalBookSettings(book)
                } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
            } else {
                editReaderDefaults(fields)
            }
        }
    }

    func editReaderDefaults(_ fields: [String: Any]) {
        do {
            try editDeviceReaderConfig { ReaderTheme.editDefaults(fields, in: &$0) }
        } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
    }

    func editDeviceReaderConfig(_ edit: (inout [String: Any]) throws -> Void) throws {
        let updated = try ReaderTheme.updateDeviceConfig(edit)
        theme?.deviceConfig = updated
    }

    func updateReaderFields(_ changes: [String: Any], group: String) {
        var fields = changes
        if group == "layout" {
            let mode = resolvedScrolling ? "scroll" : "page"
            for key in ["pageWidth", "horizontalPadding", "verticalPadding"] {
                guard let value = changes[key] else { continue }
                fields[mode + key.prefix(1).uppercased() + key.dropFirst()] = value
            }
        }
        do {
            let isGroupOverride = ReaderSettingGroup(rawValue: group).map { bookOverrideGroups.contains($0) } ?? false
            if isGroupOverride {
                var book = ReaderTheme.bookObject(theme?.bookSettings)
                book.removeValue(forKey: "editingBook")
                let existing = book[group] as? [String: Any] ?? [:]
                book[group] = existing.merging(fields) { _, edited in edited }
                try saveLocalBookSettings(book)
            } else if let theme, let preset = theme.availablePresets.first(where: { $0.id == theme.activePresetId }) {
                let fromAccount = preset.fromAccount == true
                if fromAccount, let lineHeight = fields["lineHeight"] as? Double {
                    fields["lineHeight"] = min(2.5, max(1.2, lineHeight))
                }
                let patch = fields
                editPresetLibrary(fromAccount: fromAccount) {
                    try ReaderTheme.editPreset(preset.id, fields: patch, in: &$0)
                }
            } else {
                editReaderDefaults(fields)
            }
        } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
    }

    func activatePreset(_ id: String?) {
        ReaderTheme.activatePreset(id, for: server?.account)
        theme?.activePresetId = id
    }

    func savePreset(_ name: String) {
        guard let snapshot = controls.layout?.values["presetSnapshot"] as? [String: Any] else { return }
        let entry: [String: Any] = ["id": UUID().uuidString, "name": name, "snapshot": snapshot]
        editPresetLibrary(fromAccount: server?.account != nil) { config in
            config["presets"] = (config["presets"] as? [[String: Any]] ?? []) + [entry]
        }
    }

    func deletePreset(_ preset: ReaderPresetItem) {
        editPresetLibrary(fromAccount: preset.fromAccount == true) { config in
            config["presets"] = (config["presets"] as? [[String: Any]] ?? []).filter { $0["id"] as? String != preset.id }
        }
    }

    func editPresetLibrary(fromAccount: Bool, edit: @escaping (inout [String: Any]) throws -> Void) {
        do {
            guard fromAccount else {
                try editDeviceReaderConfig(edit)
                return
            }
            guard let server, let account = server.account else { throw ServerError.status(401) }
            var config = try ReaderTheme.configObject(theme?.readingConfig)
            try edit(&config)
            theme?.readingConfig = try ReaderTheme.serialize(config)
            let previous = presetWrite
            presetWriteVersion += 1
            let version = presetWriteVersion
            presetWrite = Task { @MainActor in
                await previous?.value
                guard server.account == account else { return }
                do {
                    let saved = try await server.updateReaderConfig(edit)
                    if version == presetWriteVersion, server.account == account { theme?.readingConfig = saved }
                } catch {
                    if version == presetWriteVersion, server.account == account {
                        theme?.readingConfig = server.cachedReaderTheme(for: publication.content)?.readingConfig
                        showToast(BookDockServer.userFacingMessage(for: error), style: .error)
                    }
                }
            }
        } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
    }

    func saveLocalBookSettings(_ fields: [String: Any]) throws {
        try ReaderTheme.saveDeviceBookSettings(fields, for: publication.content)
        theme?.bookSettings = fields.isEmpty ? nil : try ReaderTheme.serialize(fields)
    }

    func setBookOverrideGroup(_ group: ReaderSettingGroup, enabled: Bool) {
        do {
            var book = ReaderTheme.bookObject(theme?.bookSettings)
            book.removeValue(forKey: "editingBook")
            if enabled {
                if book[group.rawValue] == nil {
                    book[group.rawValue] = [String: Any]()
                }
            } else {
                book.removeValue(forKey: group.rawValue)
            }
            try saveLocalBookSettings(book)
        } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
    }

    func resetAllBookOverrides() {
        do {
            try saveLocalBookSettings([:])
        } catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
    }

    func refreshReaderTheme(remote: Bool) async {
        if remote, let server {
            let account = server.account
            if let refreshed = await server.readerTheme(for: publication.content), !Task.isCancelled, server.account == account {
                theme = refreshed
            }
            return
        }
        theme = (theme ?? ReaderTheme()).withDeviceSettings(for: publication.content, account: server?.account)
    }

    func applyCachedFontPreferences(from server: BookDockServer, account: ServerAccount) {
        guard server.account == account, let accountTheme = server.cachedReaderTheme(account: account) else { return }
        let cached = accountTheme.withDeviceSettings(for: publication.content, account: account)
        var current = theme ?? cached
        current.fontPreferences = cached.fontPreferences
        current.availableFonts = cached.availableFonts
        current.availableFontNames = cached.availableFontNames
        current.hiddenFontIDs = cached.hiddenFontIDs
        current.fontAliases = cached.fontAliases
        current.instanceFontIDs = cached.instanceFontIDs
        current.ownedAccountFontIDs = cached.ownedAccountFontIDs
        theme = current
    }

    func importDeviceFont(_ url: URL) async throws {
        _ = try ReadingResources.addDeviceFont(url)
        await refreshReaderTheme(remote: false)
    }

    func uploadDeviceFont(_ id: String) async throws {
        guard let server else { throw ServerError.status(401) }
        guard allowsServerResourceUpload else { throw ServerError.status(403) }
        try await server.uploadDeviceFont(id)
        localFontOrder = ReaderTheme.deviceFontOrder
        await refreshReaderTheme(remote: true)
    }

    func deleteFonts(_ fonts: [ReaderFontOption]) async throws {
        let account = server?.account
        let remote = fonts.filter { !$0.isDevice }
        do {
            for font in remote {
                guard font.canDelete, let account, let server, server.account == account else { throw ServerError.status(403) }
                try await server.deleteFont(font.id)
                guard server.account == account else { throw ServerError.status(403) }
            }
            try ReadingResources.removeDeviceFonts(Set(fonts.filter(\.isDevice).map(\.id)))
        } catch {
            if server?.account == account { await refreshReaderTheme(remote: !remote.isEmpty) }
            throw error
        }
        await refreshReaderTheme(remote: !remote.isEmpty)
    }

    func exportFonts(_ fonts: [ReaderFontOption]) async throws -> URL {
        guard !fonts.isEmpty, fonts.allSatisfy(\.isServer) else { throw ReaderServiceError.invalidInput }
        let account = server?.account
        if fonts.count > 1, !fonts.contains(where: \.isDevice), let server, account != nil {
            return try await server.exportAccountFonts(ids: fonts.map(\.id)).url
        }
        var files: [CatalogFile] = []
        defer { for file in files { try? FileManager.default.removeItem(at: file.url) } }
        for font in fonts {
            if font.isDevice {
                let id = font.id
                files.append(try await Task.detached { try ReadingResources.exportDeviceFont(id) }.value)
            } else {
                guard let account, let server, server.account == account else { throw ServerError.status(403) }
                files.append(try await server.exportAccountFont(font.id))
                guard server.account == account else { throw ServerError.status(403) }
            }
        }
        let result = try await Task.detached { [files] in try ReadingResources.packageFonts(files) }.value
        guard server?.account == account else { throw ServerError.status(403) }
        return result
    }

    func importThemePackage(_ url: URL) async throws {
        try await ThemePackageBridge.importPackage(url)
        await refreshReaderTheme(remote: false)
    }

    func exportThemePackage(_ keys: Set<ReaderResourceKey>?) async throws -> CatalogFile {
        guard let keys else { return try await ThemePackageBridge.exportPackage(keys: nil) }
        guard !keys.contains(where: { $0.scope == .instance }) || server?.accountInfo?.role == "owner" else {
            throw ServerError.status(403)
        }
        var transfer = try ReaderThemeTransfer(theme: theme)
        for key in keys { try transfer.add(key) }
        return try await ThemePackageBridge.exportPackage(keys: transfer.selection, raw: ReaderTheme.serialize(transfer.result), server: server)
    }

    func resetBuiltin(_ kind: String, _ id: String, _ scope: ReaderThemeResourceScope) async throws {
        let defaults = try ReadingResources.themeLibraryObject(DeviceCatalogStore().initialThemeLibrary())
        guard let original = ReaderThemeTransfer.find(kind, id, in: defaults) else { throw PublicationError.invalid }
        try await saveCard(kind, id: id, scope: scope, images: []) { library in
            try ReaderThemeLibraryHelper.upsert(kind, id: id, newID: id, fields: original, in: &library)
        }
    }

    var themeCopy: ReaderThemeCopy {
        let account = server?.account
        return ReaderThemeCopy { kind, id, preferred in
            try await copyThemeResource(kind, id, preferred: preferred, account: account)
        }
    }

    func copyThemeResource(_ kind: String, _ id: String, preferred: ReaderThemeResourceScope?, account: ServerAccount?) async throws {
        guard server?.account == account else { throw ServerError.status(403) }
        var transfer = try ReaderThemeTransfer(theme: theme)
        let builtin = ["themes", "palettes"].contains(kind) && ReaderThemeLibraryHelper.builtInPaletteIDs.contains(id)
        let defaultScope: ReaderThemeResourceScope = account == nil ? .device : .account
        let source = transfer.source(kind, id, preferred: preferred ?? (builtin ? defaultScope : nil)) ?? defaultScope
        let destination: ReaderThemeResourceScope = source == .device ? .device : defaultScope
        try transfer.addPersonalCopy(ReaderResourceKey(kind: kind, id: id, scope: source))
        var fonts: [String: String] = [:]
        if destination == .account, let server, let account {
            fonts = try await remoteThemeFonts(transfer.deviceFontIDs(), server: server, account: account)
        }
        let uploads = ThemeUploads(account: account)
        do {
            for (original, copy) in try transfer.prepareImages(for: destination, fonts: fonts, copying: true) {
                guard server?.account == account else { throw ServerError.status(403) }
                let bytes = try await loadThemeImage(original)
                guard server?.account == account else { throw ServerError.status(403) }
                try await persistImages([ReaderImageRef(id: copy, name: copy, data: bytes)], scope: destination, uploads: uploads)
            }
            guard server?.account == account else { throw ServerError.status(403) }
            if destination == .device {
                try ReadingResources.editDeviceThemes { try transfer.writePersonalCopy(to: &$0) }
            } else {
                guard let server else { throw ServerError.status(401) }
                _ = try await server.editAccountThemes(uploads: uploads) { try transfer.writePersonalCopy(to: &$0) }
            }
        } catch {
            await uploads.rollback(on: server)
            throw error
        }
        if server?.account == account { await refreshReaderTheme(remote: destination == .account) }
    }

    func saveThemeDefinition(_ draft: ReaderDefinition) async throws {
        let fields = try draft.fields()
        let id = draft.originalID ?? draft.id.uuidString.lowercased()
        try await saveCard(draft.kind, id: id, scope: draft.scope, images: []) { library in
            try ReaderThemeLibraryHelper.upsert(draft.kind, id: draft.originalID, newID: id, fields: fields, in: &library)
        }
    }

    func loadThemeImage(_ id: String) async throws -> Data {
        if id.hasPrefix("device-") {
            return try await Task.detached { try ReadingResources.resource(kind: "image", id: id).data }.value
        }
        guard let server else { throw ReaderServiceError.unavailable }
        return try await server.readerThemeResource(kind: "image", id: id).data
    }

    func persistImages(_ images: [ReaderImageRef], scope: ReaderThemeResourceScope, uploads: ThemeUploads? = nil) async throws {
        let account = server?.account
        for image in images {
            guard let data = image.data else { continue }
            let directory = scope == .device ? ReadingResources.directory : FileManager.default.temporaryDirectory.appending(component: UUID().uuidString)
            let file = directory.appending(component: scope == .device ? image.id : (image.name as NSString).lastPathComponent)
            try await Task.detached {
                try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
                try data.write(to: file, options: .atomic)
            }.value
            if scope == .account {
                defer { try? FileManager.default.removeItem(at: directory) }
                try Task.checkCancellation()
                guard let server, let uploads, let account, server.account == account, uploads.account == account else {
                    throw ServerError.status(401)
                }
                let uploaded = try await server.uploadThemeAsset(file, assetID: image.id)
                guard uploaded.id == image.id else { throw ServerError.invalidResponse }
                uploads.ids.append(uploaded.id)
            }
        }
    }

    func savePalette(_ draft: ReaderPaletteDraft) async throws {
        try await saveCard("palettes", id: draft.resourceID, scope: draft.scope, images: [draft.wallpaper].compactMap { $0 }) {
            try ReaderThemeLibraryHelper.upsertPalette(draft, in: &$0)
        }
    }

    func saveCssCard(_ draft: ReaderCssCardDraft) async throws {
        try await saveCard("css", id: draft.resourceID, scope: draft.scope, images: draft.assets) {
            try ReaderThemeLibraryHelper.upsertCssCard(draft, in: &$0)
        }
    }

    func saveCard(_ kind: String, id: String, scope: ReaderThemeResourceScope, images: [ReaderImageRef],
                          edit: (inout [String: Any]) throws -> Void) async throws {
        if scope == .device {
            try await persistImages(images, scope: .device)
            try ReadingResources.editDeviceThemes(edit)
            await refreshReaderTheme(remote: false)
            return
        }
        guard let server, let account = server.account, let apiKind = ReaderThemeTransfer.kinds[kind] else {
            throw ServerError.status(401)
        }
        var transfer = try ReaderThemeTransfer(theme: theme)
        let builtin = ["themes", "palettes"].contains(kind) && ReaderThemeLibraryHelper.builtInPaletteIDs.contains(id)
        let source: ReaderThemeResourceScope = builtin ? .account : transfer.source(kind, id) ?? .account
        let publish = scope == .instance
        if publish || source == .instance {
            guard !builtin, server.accountInfo?.role == "owner" else { throw ServerError.status(403) }
        }
        if source == .device, transfer.contains(kind, id, in: .account) || transfer.contains(kind, id, in: .instance) {
            throw ServerError.status(409)
        }
        let raw: String?
        switch source {
        case .device: raw = theme?.deviceThemes
        case .account: raw = theme?.customThemes
        case .instance: raw = try ReadingResources.instanceThemeLibrary(theme?.instanceThemes)
        }
        var library = try ReadingResources.themeLibraryObject(raw)
        let original = ReaderThemeTransfer.find(kind, id, in: library)
        func checkDeviceSource(in current: [String: Any]) throws {
            guard let prior = ReaderThemeTransfer.find(kind, id, in: current), let original,
                  NSDictionary(dictionary: prior).isEqual(to: original) else { throw ServerError.status(409) }
        }
        try edit(&library)
        guard let edited = ReaderThemeTransfer.find(kind, id, in: library) else { throw PublicationError.invalid }
        let root = ReaderResourceKey(kind: kind, id: id, scope: source)
        try transfer.add(root, edited: edited)
        let uploads = ThemeUploads(account: account)
        do {
            let fresh = Set(images.filter { $0.data != nil }.map(\.id))
            let fonts = try await remoteThemeFonts(transfer.deviceFontIDs(), server: server, account: account)
            for (local, remote) in try transfer.prepareImages(for: .account, fonts: fonts, fresh: fresh) {
                let bytes: Data
                if let draft = images.first(where: { $0.id == local })?.data { bytes = draft }
                else { bytes = try await loadThemeImage(local) }
                guard server.account == account else { throw ServerError.status(403) }
                try await persistImages([ReaderImageRef(id: remote, name: remote, data: bytes)], scope: .account, uploads: uploads)
            }
            guard server.account == account else { throw ServerError.status(403) }
            _ = try await server.editAccountThemes(publishing: publish ? transfer.publication : nil, uploads: uploads) { current in
                if source == .device {
                    try checkDeviceSource(in: ReadingResources.themeLibraryObject(ReadingResources.deviceThemes()))
                }
                try transfer.writePersonal(to: &current, root: root, publishing: publish)
            }
            guard server.account == account else { throw ServerError.status(403) }
            if source == .instance && !publish {
                let _: ServiceJSON = try await server.readingMutation("DELETE", ["reading-themes", "instance", apiKind, id], [:])
            }
            if source == .device {
                do {
                    try ReadingResources.editDeviceThemes { current in
                        try checkDeviceSource(in: current)
                        current[kind] = (current[kind] as? [[String: Any]] ?? []).filter { $0["id"] as? String != id }
                    }
                } catch where publish {
                    showToast(bookDockText("主题已发布，本机副本已保留。"), style: .warning)
                }
            }
        } catch {
            await uploads.rollback(on: server)
            if server.account == account { await refreshReaderTheme(remote: true) }
            throw error
        }
        if server.account == account { await refreshReaderTheme(remote: true) }
    }

    func remoteThemeFonts(_ ids: Set<String>, server: BookDockServer, account: ServerAccount) async throws -> [String: String] {
        guard !ids.isEmpty else { return [:] }
        guard server.account == account else { throw ServerError.status(403) }
        let entries = try ReadingResources.fontEntries()
        var fonts: [String: String] = [:]
        var fontsToUpload: [String] = []
        for id in ids {
            if let existing = entries.first(where: { $0.id == id })?.accountResource {
                guard existing.account == account else { throw ReaderServiceError.unavailable }
                fonts[id] = existing.id
            } else {
                fontsToUpload.append(id)
            }
        }
        guard fontsToUpload.isEmpty || allowsServerResourceUpload else { throw ServerError.status(403) }
        for id in fontsToUpload {
            fonts[id] = try await server.copyDeviceFontToAccount(id, account: account)
        }
        return fonts
    }

    func deleteThemeCards(_ keys: Set<ReaderResourceKey>) async throws {
        let shared = keys.filter { $0.scope == .instance }
        let remote = keys.filter { $0.scope == .account }
        let local = keys.filter { $0.scope == .device }
        let needsServer = !shared.isEmpty || !remote.isEmpty
        let account = server?.account
        var undo = ReaderThemeDeletion(account: account)
        defer { if !undo.isEmpty && server?.account == account { deletion = undo } }
        do {
            if needsServer {
                guard let server, let account else { throw ServerError.status(401) }
                let instance = shared.isEmpty ? [:] : try await server.currentInstanceThemes()
                for key in shared {
                    guard server.account == account, server.accountInfo?.role == "owner",
                          let kind = ReaderThemeTransfer.kinds[key.kind],
                          let card = ReaderThemeTransfer.find(key.kind, key.id, in: instance) else { throw ServerError.status(403) }
                    let _: ServiceJSON = try await server.readingMutation("DELETE", ["reading-themes", "instance", kind, key.id], [:])
                    undo.shared.append(["kind": kind, "itemId": key.id, "payload": card])
                    guard server.account == account else { throw ServerError.status(403) }
                }
                if !remote.isEmpty {
                    var change: ReaderThemeDeletion.Change?
                    _ = try await server.editAccountThemes { library in
                        let before = library
                        ReaderThemeLibraryHelper.removeCards(remote, from: &library)
                        change = .init(before: before, after: library)
                    }
                    undo.personal = change
                }
            }
            if !local.isEmpty {
                var change: ReaderThemeDeletion.Change?
                try ReadingResources.editDeviceThemes { library in
                    let before = library
                    ReaderThemeLibraryHelper.removeCards(local, from: &library)
                    change = .init(before: before, after: library)
                }
                undo.device = change
            }
        } catch {
            if needsServer, server?.account == account { await refreshReaderTheme(remote: true) }
            throw error
        }
        await refreshReaderTheme(remote: needsServer)
    }

    func undoThemeDeletion() async throws {
        guard var undo = deletion, undo.account == server?.account else { throw ServerError.status(403) }
        defer {
            if undo.account == server?.account { deletion = undo.isEmpty ? nil : undo }
        }
        let remote = !undo.shared.isEmpty || undo.personal != nil
        do {
            if remote {
                guard let server, let account = undo.account else { throw ServerError.status(401) }
                if !undo.shared.isEmpty {
                    guard server.accountInfo?.role == "owner" else { throw ServerError.status(403) }
                    let current = try await server.currentInstanceThemes()
                    guard server.account == account else { throw ServerError.status(403) }
                    for item in undo.shared {
                        guard let kind = ReaderThemeTransfer.kinds.first(where: { $0.value == item["kind"] as? String })?.key,
                              let id = item["itemId"] as? String,
                              ReaderThemeTransfer.find(kind, id, in: current) == nil else { throw ServerError.status(409) }
                    }
                    let _: ServiceJSON = try await server.readingMutation("POST", ["reading-themes", "instance"], ["items": undo.shared])
                    undo.shared = []
                }
                guard server.account == account else { throw ServerError.status(403) }
                if let change = undo.personal {
                    _ = try await server.editAccountThemes(change.restore)
                    undo.personal = nil
                }
            }
            if let change = undo.device {
                try ReadingResources.editDeviceThemes(change.restore)
                undo.device = nil
            }
        } catch {
            if server?.account == undo.account { await refreshReaderTheme(remote: remote) }
            throw error
        }
        if server?.account == undo.account { await refreshReaderTheme(remote: remote) }
    }

}
