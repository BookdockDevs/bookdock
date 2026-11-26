import Combine
import SwiftUI

struct ReadingScreen: View {
    let publication: ReadingPublication
    let server: BookDockServer?
    let remoteStore: RemoteReadingStore?
    var systemColorScheme: ColorScheme? = nil
    let onClose: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var controls = ReaderControls()
    @State private var initialized = false
    @State private var failure: String?
    @State private var notice: String?
    @State private var panel: Panel?
    @State private var chromeVisible = false
    @State private var records = ReaderDeviceRecords()
    @State private var progress: ReaderProgress?
    @State private var pendingPosition: String?
    @State private var lastRecordedAnchor: ReaderAnchor?
    @State private var appearance = ReaderAppearance()
    @State private var showHeaderFooter = ReaderPreferencesStore.loadShowHeaderFooter()
    @State private var theme: ReaderTheme?
    @State private var presetWrite: Task<Void, Never>?
    @State private var presetWriteVersion = 0
    @State private var query = ""
    @State private var busy = false
    @State private var draft: MarkDraft?
    @State private var queuedDraft: MarkDraft?
    @State private var timerStart: Date?
    @State private var timerUptime: TimeInterval?
    @State private var pendingTime: ReaderTime?
    @State private var timeZone = TimeZone.current

    private enum Panel: String, Identifiable {
        case contents, appearance, records
        var id: String { rawValue }
    }

    private struct MarkDraft: Identifiable {
        let id = UUID()
        let anchor: ReaderAnchor?
        let existing: ReaderMark?
        var text: String
    }

    private var isRemote: Bool {
        if case .server = publication.content { return true }
        return false
    }

    private var deviceRecords: DeviceReadingRecords { DeviceReadingRecords(content: publication.content) }

    private var resolvedFontSize: Int {
        return controls.layout?.fontSize ?? appearance.fontSize
    }

    private var resolvedLineHeight: Double {
        return controls.layout?.lineHeight ?? appearance.lineHeight
    }

    private var resolvedScrolling: Bool {
        return controls.layout?.scrolling ?? appearance.scrolling
    }

    private var effectiveSystemDark: Bool {
        (systemColorScheme ?? colorScheme) == .dark
    }

    private var isNightMode: Bool {
        (controls.layout?.values["slot"] as? String ?? (effectiveSystemDark ? "dark" : "light")) == "dark"
    }

    private var readingContent: some View {
        ZStack {
            (controls.layout?.background ?? appearance.palette.swatchColor)
                .ignoresSafeArea()

            if initialized {
                PublicationReader(
                    publication: publication,
                    controls: controls,
                    appearance: appearance,
                    progress: progress,
                    pendingPosition: pendingPosition,
                    theme: theme,
                    server: server,
                    onFailure: { failure = $0 },
                    onTapZone: handleTapZone,
                    onNavigationFailure: { notice = String(localized: "无法读取此章节，请重试。") }
                )
                .ignoresSafeArea(edges: .horizontal)
            }

            if let failure {
                ContentUnavailableView {
                    Label(String(localized: "无法打开书籍"), systemImage: "exclamationmark.triangle")
                } description: {
                    Text(failure)
                } actions: {
                    Button(String(localized: "关闭"), action: onClose)
                }
                .padding()
                .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .padding()
            } else if !controls.ready {
                ProgressView(String(localized: "正在打开…"))
                    .padding(20)
                    .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }

            if let selection = controls.selection {
                ReaderSelectionBubble(
                    rect: controls.selectionRect,
                    busy: busy,
                    onHighlight: { style, color in
                        addMark(.highlight, at: selection, style: style.rawValue, color: color.rawValue)
                        controls.clearSelection()
                    },
                    onNote: {
                        draft = MarkDraft(anchor: selection, existing: nil, text: "")
                    },
                    onCopy: {
                        UIPasteboard.general.string = selection.text
                        controls.clearSelection()
                    }
                )
                .transition(.scale(scale: 0.92).combined(with: .opacity))
            }

            if chromeVisible {
                chromeOverlay
            }
        }
    }

    private var readerLifecycle: some View {
        readingContent
        .animation(.easeInOut(duration: 0.2), value: chromeVisible)
        .animation(.snappy(duration: 0.2), value: controls.selection != nil)
        .statusBarHidden(!chromeVisible && controls.ready)
        .task { await load() }
        .onChange(of: controls.ready) { _, ready in
            guard ready else { return }
            controls.command("setPrefetchActive", scenePhase == .active)
            controls.applyAppearance(appearance, theme: theme)
            showMarks()
            if isRemote && !publication.usingDownload {
                Task { @MainActor in
                    do { try await connection().acknowledgeReadRevision(publication.content) }
                    catch where BookDockServer.isTransportFailure(error) {}
                    catch { notice = error.localizedDescription }
                }
            }
        }
        .onChange(of: controls.position) { _, value in
            guard isRemote, let value, value.fraction != nil else { return }
            defer { lastRecordedAnchor = value }
            guard let previous = lastRecordedAnchor, previous.cfi != value.cfi, controls.ready else { return }
            do {
                try remoteStore?.enqueue(.progress(value, expectedUpdatedAt: nil), for: publication.content)
            } catch { notice = error.localizedDescription }
        }
        .onReceive(remoteStore?.$changeCount.dropFirst().eraseToAnyPublisher() ?? Empty().eraseToAnyPublisher()) { _ in
            if initialized && isRemote { try? loadRemoteSnapshot() }
        }
        .onChange(of: appearance) { _, value in
            controls.applyAppearance(value, theme: theme)
        }
        .onChange(of: theme) { _, value in
            controls.applyAppearance(appearance, theme: value)
        }
        .onChange(of: reduceMotion) { _, value in
            appearance.reduceMotion = value
        }
        .onChange(of: colorScheme) { _, newScheme in
            appearance.systemDark = (systemColorScheme ?? newScheme) == .dark
        }
        .onChange(of: scenePhase) { _, phase in
            controls.command("setPrefetchActive", phase == .active)
            if phase != .active, timerStart != nil { stopTimer() }
        }
    }

    var body: some View {
        readerLifecycle
        .sheet(item: $panel, onDismiss: {
            if let queuedDraft {
                draft = queuedDraft
                self.queuedDraft = nil
            }
        }) { presented in
            panelView(presented)
        }
        .sheet(item: $draft) { draft in
            NavigationStack {
                MarkEditor(title: draft.existing?.type.label ?? String(localized: "想法"), text: draft.text) { text in
                    self.draft = nil
                    if let mark = draft.existing {
                        editMark(mark, text: text)
                    } else if let anchor = draft.anchor {
                        addMark(.note, at: anchor, note: text)
                    }
                } onCancel: {
                    self.draft = nil
                }
            }
        }
        .confirmationDialog(
            String(localized: "保存本次阅读"),
            isPresented: Binding(
                get: { pendingTime != nil && panel != .records },
                set: { if !$0 { pendingTime = nil } }
            ),
            titleVisibility: .visible,
            presenting: pendingTime
        ) { time in
            Button(String(localized: "保存 \(time.durationSeconds) 秒")) { saveTime(time) }
            Button(String(localized: "放弃"), role: .destructive) { pendingTime = nil }
        }
        .alert("BookDock", isPresented: Binding(get: { notice != nil }, set: { if !$0 { notice = nil } })) {
            Button(String(localized: "好"), role: .cancel) { notice = nil }
        } message: { Text(notice ?? "") }
    }

    @ViewBuilder
    private var chromeOverlay: some View {
        VStack(spacing: 10) {
            ReaderTopBar(
                busy: busy,
                timerRunning: timerStart != nil,
                timerLocked: timerStart != nil || pendingTime != nil,
                canBookmark: controls.position != nil,
                onClose: onClose,
                onBookmark: {
                    if let position = controls.position {
                        addMark(.bookmark, at: position)
                    }
                },
                onToggleTimer: {
                    if timerStart != nil {
                        stopTimer()
                    } else {
                        startTimer()
                    }
                }
            )
            .transition(.move(edge: .top).combined(with: .opacity))

            Spacer()

            HStack {
                Spacer()
                ReaderTimerPill(
                    timerRunning: timerStart != nil,
                    timerStart: timerStart,
                    busy: busy,
                    onToggleTimer: {
                        if timerStart != nil {
                            stopTimer()
                        } else {
                            startTimer()
                        }
                    }
                )
                .padding(.trailing, 16)
            }

            ReaderBottomBar(
                hasChapters: !controls.chapters.isEmpty,
                onContents: { panel = .contents },
                onRecords: { panel = .records },
                onAppearance: { panel = .appearance }
            )
            .transition(.move(edge: .bottom).combined(with: .opacity))
        }
    }

    @ViewBuilder
    private func panelView(_ presented: Panel) -> some View {
        switch presented {
        case .contents:
            ReaderContentsSheet(
                bookTitle: publication.title,
                bookFormat: publication.format,
                progressFraction: controls.position?.fraction,
                chapters: controls.chapters,
                currentChapter: controls.position?.chapter,
                query: $query,
                matches: controls.matches,
                searching: controls.searching,
                searchFailed: controls.searchFailed,
                searchGeneration: controls.searchGeneration,
                onSearch: { _ in search() },
                onSelectChapter: { chapter in
                    controls.navigate("chapter", chapter: chapter)
                },
                onSelectMatch: { match in
                    controls.command("chapter", match.cfi)
                }
            )
        case .appearance:
            ReaderAppearanceSheet(
                snapshot: ReaderAppearanceSnapshot(
                    values: controls.layout?.values ?? [:],
                    fallbackAppearance: appearance,
                    fallbackShowHeaderFooter: showHeaderFooter,
                    availableFonts: theme?.availableFonts ?? [],
                    availableFontNames: theme?.availableFontNames ?? [:],
                    isTXT: publication.format == "txt"
                ),
                bookOverrideGroups: bookOverrideGroups,
                presets: theme?.availablePresets ?? [],
                activePresetID: theme?.activePresetId,
                onUpdateFields: { fields, group in
                    updateReaderFields(fields, group: group.rawValue)
                },
                onSelectTheme: { id in
                    selectReadingTheme(id)
                },
                onSelectPalette: { id in
                    applyThemePatch(kind: "palette", id: id)
                },
                onSetCss: { mode, id in
                    applyThemePatch(kind: "css", id: id, mode: mode.rawValue)
                },
                onToggleHighlight: { id in
                    applyThemePatch(kind: "highlight", id: id)
                },
                onSetThemeMode: { mode in
                    setReadingThemeMode(mode.rawValue)
                },
                onApplyPreset: { preset in
                    activatePreset(preset.id)
                },
                onClearPreset: {
                    if let active = theme?.activePresetId {
                        activatePreset(active)
                    }
                },
                onSavePreset: savePreset,
                onDeletePreset: deletePreset,
                onToggleBookOverrideGroup: setBookOverrideGroup,
                onResetAllBookOverrides: resetAllBookOverrides
            )
        case .records:
            ReaderRecordsSheet(
                records: records,
                revisionID: publication.content.revisionID,
                fraction: controls.position?.fraction,
                busy: busy,
                onJump: { cfi in controls.command("chapter", cfi) },
                onEditMark: { mark in
                    queuedDraft = MarkDraft(
                        anchor: nil,
                        existing: mark,
                        text: mark.type == .note ? mark.note ?? "" : mark.text
                    )
                    panel = nil
                },
                onDeleteMark: delete
            )
        }
    }

    private func handleTapZone(_ zone: PublicationReader.TapZone) {
        if resolvedScrolling || chromeVisible {
            chromeVisible.toggle()
            return
        }
        switch zone {
        case .left:
            controls.navigate("previous")
        case .right:
            controls.navigate("next")
        case .center:
            chromeVisible.toggle()
        }
    }

    private func toggleQuickNight() {
        let mode = controls.layout?.values["mode"] as? String ?? "system"
        setReadingThemeMode(mode == "system" ? "light" : mode == "light" ? "dark" : "system")
    }

    func setReadingThemeMode(_ mode: String) {
        guard ["system", "light", "dark"].contains(mode) else { return }
        editReaderDefaults(["readingThemeMode": mode])
    }

    private var bookOverrideGroups: Set<ReaderSettingGroup> {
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

    private func applyThemePatch(kind: String, id: String?, mode: String? = nil) {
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
                } catch { notice = error.localizedDescription }
            } else {
                editReaderDefaults(fields)
            }
        }
    }

    private func editReaderDefaults(_ fields: [String: Any]) {
        do {
            try editDeviceReaderConfig { ReaderTheme.editDefaults(fields, in: &$0) }
        } catch { notice = error.localizedDescription }
    }

    private func editDeviceReaderConfig(_ edit: (inout [String: Any]) throws -> Void) throws {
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
        } catch { notice = error.localizedDescription }
    }

    func activatePreset(_ id: String) {
        let selected = theme?.activePresetId == id ? nil : id
        ReaderTheme.activatePreset(selected, for: server?.account)
        theme?.activePresetId = selected
    }

    private func savePreset(_ name: String) {
        guard let snapshot = controls.layout?.values["presetSnapshot"] as? [String: Any] else { return }
        let entry: [String: Any] = ["id": UUID().uuidString, "name": name, "snapshot": snapshot]
        editPresetLibrary(fromAccount: server?.account != nil) { config in
            config["presets"] = (config["presets"] as? [[String: Any]] ?? []) + [entry]
        }
    }

    private func deletePreset(_ preset: ReaderPresetItem) {
        editPresetLibrary(fromAccount: preset.fromAccount == true) { config in
            config["presets"] = (config["presets"] as? [[String: Any]] ?? []).filter { $0["id"] as? String != preset.id }
        }
    }

    private func editPresetLibrary(fromAccount: Bool, edit: @escaping (inout [String: Any]) throws -> Void) {
        do {
            guard fromAccount, let server else {
                try editDeviceReaderConfig(edit)
                return
            }
            var config = try ReaderTheme.configObject(theme?.readingConfig)
            try edit(&config)
            theme?.readingConfig = try ReaderTheme.serialize(config)
            let previous = presetWrite
            presetWriteVersion += 1
            let version = presetWriteVersion
            presetWrite = Task { @MainActor in
                await previous?.value
                do {
                    let saved = try await server.updateReaderConfig(edit)
                    if version == presetWriteVersion { theme?.readingConfig = saved }
                } catch {
                    if version == presetWriteVersion {
                        theme?.readingConfig = await server.readerTheme(for: publication.content, offline: true)?.readingConfig
                    }
                    notice = error.localizedDescription
                }
            }
        } catch { notice = error.localizedDescription }
    }

    private func saveLocalBookSettings(_ fields: [String: Any]) throws {
        try ReaderTheme.saveDeviceBookSettings(fields, for: publication.content)
        theme?.bookSettings = fields.isEmpty ? nil : try ReaderTheme.serialize(fields)
    }

    private func setBookOverrideGroup(_ group: ReaderSettingGroup, enabled: Bool) {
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
        } catch { notice = error.localizedDescription }
    }

    private func resetAllBookOverrides() {
        do {
            try saveLocalBookSettings([:])
        } catch { notice = error.localizedDescription }
    }

    private func load() async {
        guard !initialized else { return }
        appearance.systemDark = effectiveSystemDark
        appearance.reduceMotion = reduceMotion
        do {
            if isRemote {
                try loadRemoteSnapshot()
            } else {
                records = try deviceRecords.load()
            }
        } catch {
            notice = error.localizedDescription
        }
        theme = server?.cachedReaderTheme(for: publication.content) ?? ReaderTheme.device(for: publication.content)
        initialized = true
        if let server, !publication.usingDownload {
            async let refreshTheme = server.readerTheme(for: publication.content)
            do {
                try await remoteStore?.refreshRecords(publication.content, from: server)
            } catch where BookDockServer.isTransportFailure(error) || error is CancellationError {
            } catch {
                notice = error.localizedDescription
            }
            if let refreshed = await refreshTheme, !Task.isCancelled { theme = refreshed }
        }
    }

    private func loadRemoteSnapshot() throws {
        guard let remoteStore else { return }
        let (snapshot, pending) = try remoteStore.snapshot(publication.content)
        if !initialized {
            progress = snapshot.progress
            pendingPosition = pending?.cfi
        }
        if records.marks != snapshot.records.marks {
            records = snapshot.records
            showMarks()
        } else {
            records = snapshot.records
        }
    }

    private func queue(_ operation: RemoteReadingStore.Change) throws {
        guard let remoteStore else { throw ServerError.status(401) }
        try remoteStore.enqueue(operation, for: publication.content)
        try loadRemoteSnapshot()
    }

    private func connection() throws -> BookDockServer {
        guard isRemote, let server else { throw ServerError.status(401) }
        return server
    }

    private func search() {
        controls.search(String(query.trimmingCharacters(in: .whitespacesAndNewlines).prefix(250)))
    }

    private func showMarks() {
        controls.showMarks(records.marks, revision: publication.content.revisionID)
    }

    private func addMark(_ type: ReaderMarkType, at anchor: ReaderAnchor, note: String? = nil, style: String? = nil, color: String? = nil) {
        run {
            let resolvedStyle = style ?? (type == .highlight ? "highlight" : "underline")
            let resolvedColor = color ?? "yellow"
            let initial = ReaderMark(id: UUID().uuidString, type: type, cfiRange: anchor.cfi,
                cfiAnchor: type == .bookmark ? anchor.cfi : nil, text: anchor.text ?? "", note: note,
                chapter: anchor.chapter, style: resolvedStyle,
                color: resolvedColor, revisionId: publication.content.revisionID, locationAvailable: true)
            if isRemote {
                try queue(.create(initial))
                return
            }
            records = try deviceRecords.apply(.create(initial))
            showMarks()
        }
    }

    private func editMark(_ mark: ReaderMark, text: String) {
        run {
            var edited = mark
            if mark.type == .note { edited.note = text } else { edited.text = text }
            if isRemote {
                try queue(.edit(edited))
                return
            }
            records = try deviceRecords.apply(.edit(edited))
            showMarks()
        }
    }

    private func delete(_ mark: ReaderMark) {
        run {
            if isRemote {
                try queue(.delete(mark.id))
                return
            }
            records = try deviceRecords.apply(.delete(mark.id))
            showMarks()
        }
    }

    private func setReadStatus(_ status: ReaderReadStatus) {
        run {
            if isRemote {
                try queue(.status(status))
                return
            }
            records = try deviceRecords.apply(.status(status))
        }
    }

    private func startTimer() {
        timerStart = Date()
        timerUptime = ProcessInfo.processInfo.systemUptime
        timeZone = .current
    }

    private func stopTimer() {
        guard let started = timerStart, let uptime = timerUptime else { return }
        timerStart = nil
        timerUptime = nil
        let seconds = Int(min(86_400, max(0, ProcessInfo.processInfo.systemUptime - uptime)))
        guard seconds > 0 else { return }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = timeZone
        formatter.dateFormat = "yyyy-MM-dd"
        let start = Int(started.timeIntervalSince1970 * 1_000)
        pendingTime = ReaderTime(id: UUID().uuidString, startedAt: start, endedAt: start + seconds * 1_000,
                                 durationSeconds: seconds, date: formatter.string(from: started), timezone: timeZone.identifier)
    }

    private func saveTime(_ time: ReaderTime) {
        run {
            if isRemote {
                try queue(.time(time, timeZone.identifier))
            } else {
                records = try deviceRecords.apply(.time(time))
            }
            pendingTime = nil
        }
    }

    private func run(_ operation: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task { @MainActor in
            defer { busy = false }
            do { try await operation() }
            catch { notice = error.localizedDescription }
        }
    }
}

private struct MarkEditor: View {
    let title: String
    @State var text: String
    let onSave: (String) -> Void
    let onCancel: () -> Void

    var body: some View {
        TextEditor(text: $text)
            .padding()
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(String(localized: "取消"), action: onCancel) }
                ToolbarItem(placement: .confirmationAction) { Button(String(localized: "保存")) { onSave(text) } }
            }
    }
}
