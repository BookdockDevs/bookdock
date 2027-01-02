import SwiftUI
import UniformTypeIdentifiers

private struct RulesSharedExportFile: Identifiable {
    let id = UUID()
    let url: URL
}

private struct TocPatternDraft: Identifiable {
    let id = UUID()
    var regex: String
    var replacement: String
    var enabled: Bool
}

private func ruleConnection(_ server: BookDockServer?, for account: ServerAccount?) throws -> BookDockServer? {
    guard let account else { return nil }
    guard let server, server.account == account else { throw ServerError.status(403) }
    return server
}

private func ruleOrderWriter(
    _ server: BookDockServer?, resource: BookDockServer.RuleResource
) -> ([String]) async throws -> Void {
    let account = server?.account
    return { ids in
        guard let account, let server, server.account == account else { throw CancellationError() }
        try await server.updateRuleOrder(resource, ids: ids, account: account)
    }
}

struct TocRulesSettingsView: View {
    private struct DisplayRule: Identifiable {
        let id: String
        let name: String
        var enabled: Bool
        let patterns: [DeviceTocPattern]
        let isMine: Bool
        var availability: String? = nil
        let account: ServerAccount?
    }

    @Bindable var model: AppModel
    @State private var loadID = UUID()
    @State private var loaded: (account: ServerAccount?, rows: [DisplayRule])?
    private var rules: [DisplayRule] {
        get {
            let account = model.server?.account
            if let loaded, loaded.account == account {
                return ReadingRules.orderedRules(loaded.rows, resource: .toc, account: account, id: \.id)
            }
            guard let device = try? ReadingRules.deviceRules() else { return [] }
            return rows(device, model.server?.cachedTocRules() ?? [], account: account)
        }
        nonmutating set { loaded = (model.server?.account, newValue) }
    }
    @State private var loading = true
    @State private var readError: String?
    @State private var busy = false
    @State private var editingRule: DisplayRule?
    @State private var creatingNew = false
    @State private var importing = false
    @State private var sharedFile: RulesSharedExportFile?
    @State private var pendingDelete: DisplayRule?
    @State private var errorMessage: String?

    @State private var editMode: EditMode = .inactive
    @State private var orderDraft = ResourceOrderDraft()

    private var orderKey: String {
        ReadingOrderSync.key(ReaderTheme.scope(for: model.server?.account), BookDockServer.RuleResource.toc.rawValue)
    }

    private var orderWriter: ([String]) async throws -> Void {
        ruleOrderWriter(model.server, resource: .toc)
    }
    @State private var selection: Set<String> = []

    private var selectable: Set<String> {
        Set(rules.filter { $0.isMine }.map(\.id))
    }

    var body: some View {
        let displayed = orderDraft.arranged(rules, scope: orderKey)
        List(selection: editMode.isEditing ? $selection : nil) {
            if model.server?.account != nil {
                ResourceOrderRetry(orderKey: orderKey, write: orderWriter)
            }
            if let readError {
                VStack(spacing: 8) {
                    Text(readError)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    Button(bookDockText("重试")) { Task { await loadRules() } }
                        .buttonStyle(.bordered)
                }
                .frame(maxWidth: .infinity)
            }
            if loading && rules.isEmpty {
                DelayedLoadingView(active: true) {
                    ProgressView()
                        .frame(maxWidth: .infinity, alignment: .center)
                }
            } else if rules.isEmpty && readError == nil {
                ContentUnavailableView(
                    bookDockText("暂无目录规则"),
                    systemImage: "list.bullet.indent"
                )
            } else {
                ForEach(displayed) { rule in
                    HStack(spacing: 12) {
                        Button {
                            guard rule.isMine else { return }
                            editingRule = rule
                        } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                HStack(spacing: 6) {
                                    Text(rule.name)
                                        .foregroundStyle(.primary)
                                    if !rule.isMine || rule.availability == "instance" {
                                        Text(bookDockText("实例共享"))
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 2)
                                            .background(Color(.tertiarySystemFill), in: Capsule())
                                    }
                                }
                                Text(String(format: bookDockText("%lld 级正则"), rule.patterns.count))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .allowsHitTesting(!editMode.isEditing)

                        if !editMode.isEditing {
                            Toggle("", isOn: Binding(
                                get: { rule.enabled },
                                set: { next in toggleRule(rule, enabled: next) }
                            ))
                            .labelsHidden()
                            .tint(nil as Color?)
                        }
                    }
                    .tag(rule.id)
                    .selectionDisabled(!rule.isMine || busy)
                    .moveDisabled(busy)
                    .swipeActions(edge: .leading, allowsFullSwipe: false) {
                        if rule.account == nil, let server = model.server {
                            Button {
                                runBusy {
                                    try await uploadDeviceRule(rule, to: server)
                                }
                            } label: {
                                Label(bookDockText("上传到服务器"), systemImage: "icloud.and.arrow.up")
                            }
                        }
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        if rule.isMine {
                            Button(bookDockText("删除"), role: .destructive) {
                                pendingDelete = rule
                            }
                        }
                    }
                }
                .onMove { source, destination in
                    guard !busy, editMode.isEditing else { return }
                    orderDraft.move(displayed.map(\.id), from: source, to: destination, scope: orderKey)
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("目录规则"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if busy {
                    ProgressView()
                }
                if editMode.isEditing {
                    ResourceOrderEditButton(editMode: $editMode, finish: finishOrdering).disabled(busy)
                } else {
                    Button {
                        creatingNew = true
                    } label: {
                        Image(systemName: "plus")
                    }
                    .disabled(busy)
                    .accessibilityLabel(bookDockText("新建规则"))

                    Menu {
                        if !rules.isEmpty {
                            Button {
                                editMode = .active
                            } label: {
                                Label(bookDockText("编辑"), systemImage: "pencil")
                            }
                            Divider()
                        }
                        Button {
                            importing = true
                        } label: {
                            Label(bookDockText("导入规则"), systemImage: "square.and.arrow.down")
                        }
                        Button {
                            exportRules()
                        } label: {
                            Label(bookDockText("导出规则"), systemImage: "square.and.arrow.up")
                        }
                        .disabled(rules.isEmpty)
                        Divider()
                        Button {
                            seedBuiltInRules()
                        } label: {
                            Label(bookDockText("恢复内置规则"), systemImage: "arrow.counterclockwise")
                        }
                    } label: {
                        Image(systemName: "ellipsis.circle")
                    }
                    .disabled(busy)
                    .accessibilityLabel(bookDockText("更多操作"))
                }
            }
        }
        .environment(\.editMode, $editMode)
        .safeAreaInset(edge: .bottom) {
            if editMode.isEditing {
                ResourceSelectionBar(selection: $selection, selectable: selectable,
                                     export: { exportRules(ids: $0) }, delete: deleteRules)
                    .disabled(busy)
            }
        }
        .onChange(of: ReadingOrderSync.shared.receipts[orderKey]) {
            if let device = try? ReadingRules.deviceRules(),
               let cached = model.server?.cachedTocRules() {
                rules = rows(device, cached, account: model.server?.account)
            }
        }
        .task(id: model.server?.account) {
            editMode = .inactive
            orderDraft = ResourceOrderDraft()
            if model.server?.account != nil { ReadingOrderSync.shared.retry(orderKey, write: orderWriter) }
            sharedFile = nil
            selection.removeAll()
            editingRule = nil
            pendingDelete = nil
            await loadRules()
        }
        .sheet(isPresented: $creatingNew) {
            TocRuleEditorSheet(
                initialName: "",
                initialPatterns: [DeviceTocPattern(level: 1, regex: "", replacement: nil, enabled: true)],
                initialAvailability: model.server?.accountInfo?.role == "owner" ? "user" : nil,
                onDismiss: { creatingNew = false },
                onSave: { name, patterns, scope in
                    try await saveRule(id: nil, name: name, patterns: patterns, availability: scope, account: model.server?.account)
                }
            )
        }
        .sheet(item: $editingRule) { rule in
            TocRuleEditorSheet(
                initialName: rule.name,
                initialPatterns: rule.patterns,
                initialAvailability: model.server?.accountInfo?.role == "owner" ? rule.availability : nil,
                onDismiss: { editingRule = nil },
                onSave: { name, patterns, scope in
                    try await saveRule(id: rule.id, name: name, patterns: patterns, availability: scope, account: rule.account)
                }
            )
        }
        .fileImporter(
            isPresented: $importing,
            allowedContentTypes: [.json],
            allowsMultipleSelection: false
        ) { result in
            guard case .success(let urls) = result, let url = urls.first else {
                if case .failure(let error) = result { errorMessage = BookDockServer.userFacingMessage(for: error) }
                return
            }
            runBusy {
                if let server = model.server {
                    _ = try await server.importReadingRules(.toc, file: url)
                } else {
                    try ReadingRules.importDeviceRules(.toc, file: url)
                }
                await loadRules()
            }
        }
        .sheet(item: $sharedFile) { item in
            ReaderShareFileSheet(url: item.url)
        }
        .confirmationDialog(
            bookDockText("删除目录规则？"),
            isPresented: Binding(get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }),
            titleVisibility: .visible
        ) {
            if let target = pendingDelete {
                Button(bookDockText("删除"), role: .destructive) {
                    pendingDelete = nil
                    deleteRules([target.id])
                }
            }
            Button(bookDockText("取消"), role: .cancel) { pendingDelete = nil }
        } message: {
            if let target = pendingDelete { Text(target.name) }
        }
        .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button(bookDockText("好"), role: .cancel) { errorMessage = nil }
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private func rows(_ device: ReadingRules.DeviceRules, _ remoteRules: [InstanceTocRule], account: ServerAccount?) -> [DisplayRule] {
        let local = ReadingRules.deduplicatedLocalToc(device.toc, remote: remoteRules).map {
            DisplayRule(id: $0.id, name: $0.name, enabled: $0.enabled, patterns: $0.patterns, isMine: true, account: nil)
        }
        let remote = remoteRules.map {
            DisplayRule(id: $0.id, name: $0.name, enabled: $0.enabled, patterns: $0.patterns, isMine: $0.mine, availability: $0.builtIn ? nil : $0.availability, account: account)
        }
        let merged = ReadingRules.mergedRules(device: local, accountRules: remote, uploads: device.uploadedToc,
                                              account: account, id: \.id)
        return ReadingRules.orderedRules(merged, resource: .toc, account: account, id: \.id)
    }

    private func loadRules() async {
        let server = model.server
        let account = server?.account
        let request = UUID()
        loadID = request
        readError = nil
        var hasCachedRules = false
        defer { if request == loadID { loading = false } }
        do {
            let device = try ReadingRules.seededDeviceRules()
            let cached = server?.cachedTocRules()
            hasCachedRules = cached != nil
            if !busy || account == nil { rules = rows(device, cached ?? [], account: account) }
            guard let server, account != nil else { return }
            loading = cached == nil && rules.isEmpty
            let remote = try await server.tocRules()
            guard request == loadID, !Task.isCancelled, model.server === server, server.account == account else { return }
            rules = rows(try ReadingRules.deviceRules(), remote, account: account)
        } catch {
            guard request == loadID, !Task.isCancelled, model.server === server, server?.account == account else { return }
            guard !BookDockServer.isCancellation(error) else { return }
            if let failure = error as? ServerError, failure.deniesAccess || failure.httpStatus == 404 {
                rules.removeAll { $0.account != nil }
                hasCachedRules = false
            }
            if !hasCachedRules { readError = BookDockServer.userFacingMessage(for: error) }
        }
    }

    private func reloadDeviceRules() throws {
        rules = rows(try ReadingRules.deviceRules(), model.server?.cachedTocRules() ?? [], account: model.server?.account)
    }

    private func toggleRule(_ rule: DisplayRule, enabled: Bool) {
        runBusy {
            if let server = try ruleConnection(model.server, for: rule.account) {
                _ = try await server.editReadingRule(.toc, method: "PUT", path: [rule.id], fields: ["enabled": .boolean(enabled)])
                await loadRules()
            } else {
                try ReadingRules.editDeviceRules { device in
                    if let idx = device.toc.firstIndex(where: { $0.id == rule.id }) {
                        device.toc[idx].enabled = enabled
                    }
                }
                try reloadDeviceRules()
            }
        }
    }

    private func saveRule(id: String?, name: String, patterns: [DeviceTocPattern], availability: String?, account: ServerAccount?) async throws {
        if let server = try ruleConnection(model.server, for: account) {
            let patternValues: [ServiceJSON] = patterns.map { item in
                var fields: [String: ServiceJSON] = [
                    "level": .number(Double(item.level)),
                    "regex": .string(item.regex),
                    "enabled": .boolean(item.enabled),
                ]
                if let replacement = item.replacement, !replacement.isEmpty {
                    fields["replacement"] = .string(replacement)
                } else {
                    fields["replacement"] = .null
                }
                return .object(fields)
            }
            var body: [String: ServiceJSON] = [
                "name": .string(name),
                "patterns": .array(patternValues),
            ]
            if let availability { body["availability"] = .string(availability) }
            if let id {
                _ = try await server.editReadingRule(.toc, method: "PUT", path: [id], fields: body)
            } else {
                _ = try await server.editReadingRule(.toc, method: "POST", fields: body)
            }
        } else {
            try ReadingRules.editDeviceRules { device in
                if let id, let idx = device.toc.firstIndex(where: { $0.id == id }) {
                    device.toc[idx].name = name
                    device.toc[idx].patterns = patterns
                    device.toc[idx].seedKey = nil
                } else {
                    device.toc.append(DeviceTocRule(name: name, enabled: true, patterns: patterns))
                }
            }
            try reloadDeviceRules()
            return
        }
        await loadRules()
    }

    private func finishOrdering() {
        selection.removeAll()
        let current = rules
        guard let ids = orderDraft.finish(current.map(\.id), scope: orderKey) else { return }
        let byID = Dictionary(current.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let reordered = ids.compactMap { byID[$0] }

        do {
            if let account = model.server?.account {
                if current.contains(where: { $0.account == nil }) {
                    ReadingRules.saveOrder(ids, resource: .toc, account: account)
                } else {
                    ReadingRules.saveOrder(nil, resource: .toc, account: account)
                    ReadingOrderSync.shared.enqueue(ids, key: orderKey, write: orderWriter)
                }
            } else {
                try ReadingRules.editDeviceRules { device in
                    let byID = Dictionary(uniqueKeysWithValues: device.localToc.map { ($0.id, $0) })
                    var reordered = ids.compactMap { byID[$0] }.makeIterator()
                    device.toc = device.toc.map { rule in
                        device.uploadedToc?[rule.id] == nil ? reordered.next() ?? rule : rule
                    }
                }
            }
            rules = reordered
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func seedBuiltInRules() {
        runBusy {
            if let server = model.server {
                _ = try await server.seedTocRules()
            } else {
                _ = try ReadingRules.restoreBuiltInDeviceTocRules()
            }
            await loadRules()
        }
    }

    private func uploadDeviceRule(_ rule: DisplayRule, to server: BookDockServer) async throws {
        guard model.server === server, server.account != nil else { throw ServerError.status(403) }
        let entry: [String: Any] = [
            "name": rule.name, "enabled": rule.enabled,
            "patterns": try JSONSerialization.jsonObject(with: JSONEncoder().encode(rule.patterns)),
        ]
        try await server.uploadDeviceRule(.toc, id: rule.id, fields: entry, as: InstanceTocRule.self)
        await loadRules()
        model.showToast(.success, bookDockText("已上传到服务器"))
    }

    private func deleteRules(_ ids: Set<String>) {
        let targets = rules.filter { ids.contains($0.id) && $0.isMine }
        let local = Set(targets.filter { $0.account == nil }.map(\.id))
        let remote = targets.filter { $0.account != nil }
        runBusy {
            if let account = remote.first?.account {
                guard remote.allSatisfy({ $0.account == account }),
                      let server = try ruleConnection(model.server, for: account) else { throw ServerError.status(403) }
                try await server.batchDeleteReadingRules(.toc, ids: remote.map(\.id))
                guard server === model.server, server.account == account else { return }
                rules.removeAll { ids.contains($0.id) && $0.account == account }
            }
            if !local.isEmpty {
                try ReadingRules.editDeviceRules { device in
                    let uploaded = device.uploadedToc
                    device.toc.removeAll { local.contains($0.id) && uploaded?[$0.id] == nil }
                }
            }
            selection.subtract(ids)
            if remote.isEmpty { try reloadDeviceRules() }
            else { await loadRules() }
        }
    }

    private func exportRules(ids: Set<String>? = nil) {
        let targets = rules.filter { row in ids?.contains(row.id) ?? true }
        runBusy {
            if model.server == nil {
                let file = try ReadingRules.exportDeviceRules(.toc, ids: ids)
                sharedFile = RulesSharedExportFile(url: file.url)
                return
            }
            let entries: [[String: Any]] = targets.map { rule in
                [
                    "name": rule.name,
                    "enabled": rule.enabled,
                    "patterns": rule.patterns.map { pattern in
                        [
                            "level": pattern.level,
                            "regex": pattern.regex,
                            "replacement": pattern.replacement as Any? ?? NSNull(),
                            "enabled": pattern.enabled,
                        ] as [String: Any]
                    },
                ]
            }
            let payload: [String: Any] = ["kind": "bookdock.toc-rules", "formatVersion": 1, "rules": entries]
            let data = try JSONSerialization.data(withJSONObject: payload, options: [.prettyPrinted, .sortedKeys])
            let url = FileManager.default.temporaryDirectory.appending(component: "bookdock-toc-rules.json")
            try data.write(to: url, options: .atomic)
            sharedFile = RulesSharedExportFile(url: url)
        }
    }

    private func runBusy(_ work: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task { @MainActor in
            defer { busy = false }
            do { try await work() } catch { errorMessage = BookDockServer.userFacingMessage(for: error) }
        }
    }
}

struct TocRulePreviewChapter: Identifiable {
    let id: Int
    let title: String
    let level: Int
    let wordCount: Int?
}

struct TocRuleEditorSheet: View {
    let initialName: String
    let initialPatterns: [DeviceTocPattern]
    let allowBookCustomOnly: Bool
    let reusableRuleTitle: String
    let onDismiss: (() -> Void)?
    let onTestPatterns: (([DeviceTocPattern]) async throws -> [TocRulePreviewChapter])?
    let onSaveRule: (String?, [DeviceTocPattern], Bool, String?) async throws -> Void

    @State private var name: String
    @State private var drafts: [TocPatternDraft]
    @State private var saveAsGlobal: Bool
    @State private var availability: String
    let initialAvailability: String?
    @State private var testing = false
    @State private var previewChapters: [TocRulePreviewChapter]?
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        initialName: String,
        initialPatterns: [DeviceTocPattern],
        initialAvailability: String? = nil,
        onDismiss: (() -> Void)? = nil,
        onSave: @escaping (String, [DeviceTocPattern], String?) async throws -> Void
    ) {
        self.init(
            initialName: initialName,
            initialPatterns: initialPatterns,
            allowBookCustomOnly: false,
            initialAvailability: initialAvailability,
            onDismiss: onDismiss,
            onTestPatterns: nil,
            onSaveRule: { name, patterns, _, scope in
                try await onSave(name ?? "", patterns, scope)
            }
        )
    }

    init(
        initialName: String = "",
        initialPatterns: [DeviceTocPattern],
        allowBookCustomOnly: Bool,
        reusableRuleTitle: String = bookDockText("存为全局规则"),
        initialAvailability: String? = nil,
        onDismiss: (() -> Void)? = nil,
        onTestPatterns: (([DeviceTocPattern]) async throws -> [TocRulePreviewChapter])?,
        onSaveRule: @escaping (String?, [DeviceTocPattern], Bool, String?) async throws -> Void
    ) {
        self.initialName = initialName
        self.initialPatterns = initialPatterns
        self.allowBookCustomOnly = allowBookCustomOnly
        self.reusableRuleTitle = reusableRuleTitle
        self.initialAvailability = initialAvailability
        _availability = State(initialValue: initialAvailability ?? "user")
        self.onDismiss = onDismiss
        self.onTestPatterns = onTestPatterns
        self.onSaveRule = onSaveRule
        _name = State(initialValue: initialName)
        _saveAsGlobal = State(initialValue: !allowBookCustomOnly)
        let seeded = initialPatterns.isEmpty
            ? [DeviceTocPattern(level: 1, regex: "", replacement: nil, enabled: true)]
            : initialPatterns
        _drafts = State(initialValue: seeded.map {
            TocPatternDraft(regex: $0.regex, replacement: $0.replacement ?? "", enabled: $0.enabled)
        })
    }

    private var needsName: Bool {
        !allowBookCustomOnly || saveAsGlobal
    }

    private var canSave: Bool {
        (!needsName || !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            && !drafts.isEmpty
            && !saving
    }

    var body: some View {
        NavigationStack {
            Form {
                if allowBookCustomOnly {
                    Section {
                        Picker(bookDockText("保存方式"), selection: $saveAsGlobal) {
                            Text(bookDockText("仅用于本书")).tag(false)
                            Text(reusableRuleTitle).tag(true)
                        }
                    }
                }

                if needsName {
                    Section {
                        TextField(bookDockText("规则名称"), text: $name)
                    }
                }

                ForEach($drafts) { $draft in
                    let levelIndex = drafts.firstIndex(where: { $0.id == draft.id }) ?? 0
                    Section {
                        TextField(bookDockText("正则表达式"), text: $draft.regex)
                            .font(.system(.subheadline, design: .monospaced))
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        TextField(bookDockText("标题替换模板（可选）"), text: $draft.replacement)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Toggle(bookDockText("启用此层级"), isOn: $draft.enabled)
                            .tint(nil as Color?)
                    } header: {
                        HStack {
                            Text(String(format: bookDockText("第 %lld 级标题"), levelIndex + 1))
                            Spacer()
                            if drafts.count > 1 {
                                Button(bookDockText("删除"), role: .destructive) {
                                    let idToRemove = draft.id
                                    drafts.removeAll { $0.id == idToRemove }
                                }
                                .font(.caption)
                            }
                        }
                    }
                }

                Section {
                    Button {
                        drafts.append(TocPatternDraft(regex: "", replacement: "", enabled: true))
                    } label: {
                        Label(bookDockText("添加子级正则"), systemImage: "plus")
                    }
                }

                if onTestPatterns != nil {
                    Section {
                        Button {
                            testMatch()
                        } label: {
                            HStack {
                                Text(bookDockText("测试匹配"))
                                Spacer()
                                if testing {
                                    ProgressView()
                                }
                            }
                        }
                        .disabled(testing || saving)

                        if let previewChapters {
                            if previewChapters.isEmpty {
                                Text(bookDockText("暂无目录"))
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            } else {
                                ForEach(previewChapters.prefix(50)) { chapter in
                                    HStack(spacing: 8) {
                                        Text(chapter.title)
                                            .font(.subheadline)
                                            .padding(.leading, CGFloat(max(0, chapter.level - 1)) * 14)
                                            .lineLimit(1)
                                        Spacer(minLength: 8)
                                        if let wc = chapter.wordCount {
                                            Text(String(format: bookDockText("%lld 字"), wc))
                                                .font(.caption.monospacedDigit())
                                                .foregroundStyle(.secondary)
                                        }
                                    }
                                }
                            }
                        }
                    } header: {
                        HStack {
                            Text(bookDockText("目录预览"))
                            Spacer()
                            if let previewChapters {
                                Text(String(format: bookDockText("共 %lld 章"), previewChapters.count))
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }

                if needsName && initialAvailability != nil {
                    ResourceSharingSection(availability: $availability)
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(
                allowBookCustomOnly
                    ? bookDockText("自定义规则")
                    : (initialName.isEmpty ? bookDockText("新建目录规则") : bookDockText("编辑目录规则"))
            )
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { onDismiss?() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { save() }
                        .disabled(!canSave)
                }
            }
        }
        .tint(.primary)
    }

    private func validatePatterns() -> [DeviceTocPattern]? {
        var patterns: [DeviceTocPattern] = []
        for (index, draft) in drafts.enumerated() {
            let regex = draft.regex.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !regex.isEmpty else {
                errorMessage = String(format: bookDockText("第 %lld 级正则表达式不能为空"), index + 1)
                return nil
            }
            do {
                _ = try NSRegularExpression(pattern: regex)
            } catch {
                errorMessage = String(format: bookDockText("第 %lld 级正则表达式无效"), index + 1)
                return nil
            }
            let rep = draft.replacement.trimmingCharacters(in: .whitespacesAndNewlines)
            patterns.append(DeviceTocPattern(level: index + 1, regex: regex, replacement: rep.isEmpty ? nil : rep, enabled: draft.enabled))
        }
        return patterns
    }

    private func testMatch() {
        guard let onTestPatterns else { return }
        errorMessage = nil
        guard let patterns = validatePatterns() else { return }
        testing = true
        Task { @MainActor in
            defer { testing = false }
            do {
                previewChapters = try await onTestPatterns(patterns)
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func save() {
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if needsName && trimmedName.isEmpty {
            errorMessage = bookDockText("请输入规则名称")
            return
        }
        guard let patterns = validatePatterns() else { return }
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                try await onSaveRule(needsName ? trimmedName : nil, patterns, saveAsGlobal, needsName && initialAvailability != nil ? availability : nil)
                onDismiss?()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

struct ReplacementsSettingsView: View {
    private struct DisplayRule: Identifiable {
        let rule: ReaderReplacementRule
        let account: ServerAccount?

        var id: String { rule.id }
    }

    @Bindable var model: AppModel
    @State private var loadID = UUID()
    @State private var loaded: (account: ServerAccount?, rows: [DisplayRule])?
    private var rules: [DisplayRule] {
        get {
            let account = model.server?.account
            if let loaded, loaded.account == account {
                return ReadingRules.orderedRules(loaded.rows, resource: .replacements, account: account, id: \.id)
            }
            guard let device = try? ReadingRules.deviceRules() else { return [] }
            return rows(device, model.server?.cachedReplacements() ?? [], account: account)
        }
        nonmutating set { loaded = (model.server?.account, newValue) }
    }
    @State private var loading = true
    @State private var readError: String?
    @State private var busy = false
    @State private var creatingNew = false
    @State private var editingRule: DisplayRule?
    @State private var importing = false
    @State private var sharedFile: RulesSharedExportFile?
    @State private var pendingDelete: DisplayRule?
    @State private var errorMessage: String?

    private var existingGroups: [String] {
        Array(Set(rules.compactMap { $0.rule.group?.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }))
            .sorted { $0.localizedCompare($1) == .orderedAscending }
    }

    private var canPublishToInstance: Bool {
        model.server?.accountInfo?.role == "owner"
    }

    @State private var editMode: EditMode = .inactive
    @State private var orderDraft = ResourceOrderDraft()

    private var orderKey: String {
        ReadingOrderSync.key(ReaderTheme.scope(for: model.server?.account), BookDockServer.RuleResource.replacements.rawValue)
    }

    private var orderWriter: ([String]) async throws -> Void {
        ruleOrderWriter(model.server, resource: .replacements)
    }
    @State private var selection: Set<String> = []

    private var selectable: Set<String> {
        Set(rules.filter { $0.rule.mine != false }.map(\.id))
    }

    var body: some View {
        let displayed = orderDraft.arranged(rules, scope: orderKey)
        List(selection: editMode.isEditing ? $selection : nil) {
            if model.server?.account != nil {
                ResourceOrderRetry(orderKey: orderKey, write: orderWriter)
            }
            if let readError {
                VStack(spacing: 8) {
                    Text(readError)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    Button(bookDockText("重试")) { Task { await loadRules() } }
                        .buttonStyle(.bordered)
                }
                .frame(maxWidth: .infinity)
            }
            if loading && rules.isEmpty {
                DelayedLoadingView(active: true) {
                    ProgressView()
                        .frame(maxWidth: .infinity, alignment: .center)
                }
            } else if rules.isEmpty && readError == nil {
                ContentUnavailableView(
                    bookDockText("暂无替换规则"),
                    systemImage: "arrow.left.arrow.right"
                )
            } else {
                ForEach(displayed) { row in
                    let rule = row.rule
                    let isMine = rule.mine != false
                    let isShared = rule.availability == "instance" || !isMine
                    let title = trimmedName(for: rule)
                    let groupName = rule.group?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                    HStack(spacing: 12) {
                        Button {
                            guard isMine else { return }
                            editingRule = row
                        } label: {
                            VStack(alignment: .leading, spacing: 5) {
                                if let title {
                                    HStack(spacing: 6) {
                                        Text(title)
                                            .font(.subheadline.weight(.medium))
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                        if isShared || !groupName.isEmpty {
                                            HStack(spacing: 5) {
                                                if isShared {
                                                    ReplacementRuleBadge(bookDockText("实例共享"))
                                                }
                                                if !groupName.isEmpty {
                                                    ReplacementRuleBadge(groupName)
                                                }
                                            }
                                            .fixedSize()
                                        }
                                    }
                                    ReplacementRuleMatchPreview(
                                        original: rule.pattern ?? "",
                                        replacement: rule.replacement,
                                        effective: rule.enabled,
                                        monospaced: true,
                                        prominent: false
                                    )
                                } else {
                                    ReplacementRuleMatchPreview(
                                        original: rule.pattern ?? "",
                                        replacement: rule.replacement,
                                        effective: rule.enabled,
                                        monospaced: true,
                                        prominent: true
                                    )
                                    if isShared || !groupName.isEmpty {
                                        HStack(spacing: 5) {
                                            if isShared {
                                                ReplacementRuleBadge(bookDockText("实例共享"))
                                            }
                                            if !groupName.isEmpty {
                                                ReplacementRuleBadge(groupName)
                                            }
                                        }
                                    }
                                }
                            }
                            .opacity(rule.enabled ? 1 : 0.55)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .allowsHitTesting(!editMode.isEditing)

                        if !editMode.isEditing {
                            Toggle("", isOn: Binding(
                                get: { rule.enabled },
                                set: { next in toggleRule(row, enabled: next) }
                            ))
                            .labelsHidden()
                            .tint(nil as Color?)
                        }
                    }
                    .tag(row.id)
                    .selectionDisabled(!isMine || busy)
                    .moveDisabled(busy)
                    .swipeActions(edge: .leading, allowsFullSwipe: false) {
                        if row.account == nil, let server = model.server {
                            Button {
                                runBusy {
                                    try await uploadDeviceRule(rule, to: server)
                                }
                            } label: {
                                Label(bookDockText("上传到服务器"), systemImage: "icloud.and.arrow.up")
                            }
                        }
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        if isMine {
                            Button(bookDockText("删除"), role: .destructive) {
                                pendingDelete = row
                            }
                        }
                    }
                }
                .onMove { source, destination in
                    guard !busy, editMode.isEditing else { return }
                    orderDraft.move(displayed.map(\.id), from: source, to: destination, scope: orderKey)
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("文本替换"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if busy {
                    ProgressView()
                }
                if editMode.isEditing {
                    ResourceOrderEditButton(editMode: $editMode, finish: finishOrdering).disabled(busy)
                } else {
                    Button {
                        creatingNew = true
                    } label: {
                        Image(systemName: "plus")
                    }
                    .disabled(busy)
                    .accessibilityLabel(bookDockText("新建规则"))

                    Menu {
                        if !rules.isEmpty {
                            Button {
                                editMode = .active
                            } label: {
                                Label(bookDockText("编辑"), systemImage: "pencil")
                            }
                            Divider()
                        }
                        Button {
                            importing = true
                        } label: {
                            Label(bookDockText("导入规则"), systemImage: "square.and.arrow.down")
                        }
                        Button {
                            exportRules()
                        } label: {
                            Label(bookDockText("导出规则"), systemImage: "square.and.arrow.up")
                        }
                        .disabled(rules.isEmpty)
                    } label: {
                        Image(systemName: "ellipsis.circle")
                    }
                    .disabled(busy)
                    .accessibilityLabel(bookDockText("更多操作"))
                }
            }
        }
        .environment(\.editMode, $editMode)
        .safeAreaInset(edge: .bottom) {
            if editMode.isEditing {
                ResourceSelectionBar(selection: $selection, selectable: selectable,
                                     export: { exportRules(ids: $0) }, delete: deleteRules)
                    .disabled(busy)
            }
        }
        .onChange(of: ReadingOrderSync.shared.receipts[orderKey]) {
            if let device = try? ReadingRules.deviceRules(),
               let cached = model.server?.cachedReplacements() {
                rules = rows(device, cached, account: model.server?.account)
            }
        }
        .task(id: model.server?.account) {
            editMode = .inactive
            orderDraft = ResourceOrderDraft()
            if model.server?.account != nil { ReadingOrderSync.shared.retry(orderKey, write: orderWriter) }
            sharedFile = nil
            selection.removeAll()
            editingRule = nil
            pendingDelete = nil
            await loadRules()
        }
        .sheet(isPresented: $creatingNew) {
            ReplacementRuleEditorSheet(
                initial: nil,
                bookID: nil,
                existingGroups: existingGroups,
                canPublishToInstance: canPublishToInstance,
                onDismiss: { creatingNew = false },
                onSave: { draft in try await saveRule(draft, account: model.server?.account) }
            )
        }
        .sheet(item: $editingRule) { rule in
            ReplacementRuleEditorSheet(
                initial: rule.rule,
                bookID: nil,
                existingGroups: existingGroups,
                canPublishToInstance: canPublishToInstance && rule.account != nil,
                onDismiss: { editingRule = nil },
                onSave: { draft in try await saveRule(draft, account: rule.account) }
            )
        }
        .fileImporter(
            isPresented: $importing,
            allowedContentTypes: [.json],
            allowsMultipleSelection: false
        ) { result in
            guard case .success(let urls) = result, let url = urls.first else {
                if case .failure(let error) = result { errorMessage = BookDockServer.userFacingMessage(for: error) }
                return
            }
            runBusy {
                if let server = model.server {
                    _ = try await server.importReadingRules(.replacements, file: url)
                } else {
                    try ReadingRules.importDeviceRules(.replacements, file: url)
                }
                await loadRules()
            }
        }
        .sheet(item: $sharedFile) { item in
            ReaderShareFileSheet(url: item.url)
        }
        .confirmationDialog(
            bookDockText("删除替换规则？"),
            isPresented: Binding(get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }),
            titleVisibility: .visible
        ) {
            if let target = pendingDelete {
                Button(bookDockText("删除"), role: .destructive) {
                    pendingDelete = nil
                    deleteRules([target.id])
                }
            }
            Button(bookDockText("取消"), role: .cancel) { pendingDelete = nil }
        } message: {
            if let target = pendingDelete { Text(displayTitle(for: target.rule)) }
        }
        .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button(bookDockText("好"), role: .cancel) { errorMessage = nil }
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private func trimmedName(for rule: ReaderReplacementRule) -> String? {
        guard let name = rule.name?.trimmingCharacters(in: .whitespacesAndNewlines), !name.isEmpty else {
            return nil
        }
        return name
    }

    private func displayTitle(for rule: ReaderReplacementRule) -> String {
        trimmedName(for: rule) ?? rule.pattern ?? ""
    }

    private func rows(_ device: ReadingRules.DeviceRules, _ remoteRules: [ReaderReplacementRule], account: ServerAccount?) -> [DisplayRule] {
        let local = device.replacements.filter { $0.matchType == "pattern" && $0.bookId == nil }
            .map { DisplayRule(rule: $0, account: nil) }
        let remote = remoteRules.map { DisplayRule(rule: $0, account: account) }
        let merged = ReadingRules.mergedRules(device: local, accountRules: remote, uploads: device.uploadedReplacements,
                                              account: account, id: \.id)
        return ReadingRules.orderedRules(merged, resource: .replacements, account: account, id: \.id)
    }

    private func loadRules() async {
        let server = model.server
        let account = server?.account
        let request = UUID()
        loadID = request
        readError = nil
        var hasCachedRules = false
        defer { if request == loadID { loading = false } }
        do {
            let device = try ReadingRules.deviceRules()
            let cached = server?.cachedReplacements()
            hasCachedRules = cached != nil
            if !busy || account == nil { rules = rows(device, cached ?? [], account: account) }
            guard let server, account != nil else { return }
            loading = cached == nil && rules.isEmpty
            let remote = try await server.globalReplacementRules()
            guard request == loadID, !Task.isCancelled, model.server === server, server.account == account else { return }
            rules = rows(try ReadingRules.deviceRules(), remote, account: account)
        } catch {
            guard request == loadID, !Task.isCancelled, model.server === server, server?.account == account else { return }
            guard !BookDockServer.isCancellation(error) else { return }
            if let failure = error as? ServerError, failure.deniesAccess || failure.httpStatus == 404 {
                rules.removeAll { $0.account != nil }
                hasCachedRules = false
            }
            if !hasCachedRules { readError = BookDockServer.userFacingMessage(for: error) }
        }
    }

    private func reloadDeviceRules() throws {
        rules = rows(try ReadingRules.deviceRules(), model.server?.cachedReplacements() ?? [], account: model.server?.account)
    }

    private func toggleRule(_ rule: DisplayRule, enabled: Bool) {
        runBusy {
            if let server = try ruleConnection(model.server, for: rule.account) {
                _ = try await server.editReadingRule(.replacements, method: "PUT", path: [rule.id], fields: ["enabled": .boolean(enabled)])
                await loadRules()
            } else {
                try ReadingRules.editDeviceRules { device in
                    if let idx = device.replacements.firstIndex(where: { $0.id == rule.id }) {
                        device.replacements[idx].enabled = enabled
                    }
                }
                try reloadDeviceRules()
            }
        }
    }

    private func saveRule(_ draft: ReplacementRuleDraft, account: ServerAccount?) async throws {
        let isNew = draft.initial == nil
        if let server = try ruleConnection(model.server, for: account) {
            var fields: [String: ServiceJSON] = [
                "pattern": .string(draft.pattern),
                "replacement": draft.replacement.map(ServiceJSON.string) ?? .null,
                "isRegex": .boolean(draft.isRegex),
                "applyTo": .string(draft.applyTo),
                "enabled": .boolean(draft.enabled),
                "name": draft.name.map(ServiceJSON.string) ?? .null,
                "group": draft.group.map(ServiceJSON.string) ?? .null,
            ]
            if let availability = draft.availability {
                fields["availability"] = .string(availability)
            }
            if isNew {
                fields["matchType"] = .string("pattern")
                _ = try await server.editReadingRule(.replacements, method: "POST", fields: fields)
            } else if let id = draft.initial?.id {
                _ = try await server.editReadingRule(.replacements, method: "PUT", path: [id], fields: fields)
            }
        } else {
            let saved = ReaderReplacementRule(
                id: draft.initial?.id ?? UUID().uuidString,
                matchType: "pattern",
                pattern: draft.pattern,
                replacement: draft.replacement,
                isRegex: draft.isRegex,
                applyTo: draft.applyTo,
                enabled: draft.enabled,
                effectiveEnabled: draft.initial?.effectiveEnabled,
                spineHref: nil,
                textOffset: nil,
                originalText: nil,
                revisionId: nil,
                bookId: nil,
                locationAvailable: nil,
                name: draft.name,
                group: draft.group,
                mine: draft.initial?.mine,
                hasOverride: draft.initial?.hasOverride,
                availability: draft.availability ?? draft.initial?.availability,
                createdAt: draft.initial?.createdAt
            )
            try ReadingRules.editDeviceRules { device in
                if isNew {
                    device.replacements.append(saved)
                } else if let idx = device.replacements.firstIndex(where: { $0.id == saved.id }) {
                    device.replacements[idx] = saved
                }
            }
            try reloadDeviceRules()
            return
        }
        await loadRules()
    }

    private func finishOrdering() {
        selection.removeAll()
        let current = rules
        guard let ids = orderDraft.finish(current.map(\.id), scope: orderKey) else { return }
        let byID = Dictionary(current.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let reordered = ids.compactMap { byID[$0] }

        do {
            if let account = model.server?.account {
                if current.contains(where: { $0.account == nil }) {
                    ReadingRules.saveOrder(ids, resource: .replacements, account: account)
                } else {
                    ReadingRules.saveOrder(nil, resource: .replacements, account: account)
                    ReadingOrderSync.shared.enqueue(ids, key: orderKey, write: orderWriter)
                }
            } else {
                try ReadingRules.editDeviceRules { device in
                    let globalByID = Dictionary(uniqueKeysWithValues: device.localReplacements
                        .filter { $0.matchType == "pattern" && $0.bookId == nil }.map { ($0.id, $0) })
                    var reordered = ids.compactMap { globalByID[$0] }.makeIterator()
                    device.replacements = device.replacements.map { rule in
                        globalByID[rule.id] != nil ? reordered.next() ?? rule : rule
                    }
                }
            }
            rules = reordered
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func uploadDeviceRule(_ rule: ReaderReplacementRule, to server: BookDockServer) async throws {
        guard model.server === server, server.account != nil else { throw ServerError.status(403) }
        guard let pattern = rule.pattern else { throw ReaderServiceError.invalidInput }
        var fields: [String: Any] = [
            "pattern": pattern, "replacement": rule.replacement as Any? ?? NSNull(),
            "isRegex": rule.isRegex, "applyTo": rule.applyTo, "enabled": rule.enabled,
        ]
        if let name = rule.name { fields["name"] = name }
        if let group = rule.group { fields["group"] = group }
        try await server.uploadDeviceRule(.replacements, id: rule.id, fields: fields, as: ReaderReplacementRule.self)
        await loadRules()
        model.showToast(.success, bookDockText("已上传到服务器"))
    }

    private func deleteRules(_ ids: Set<String>) {
        let targets = rules.filter { ids.contains($0.id) && $0.rule.mine != false }
        let local = Set(targets.filter { $0.account == nil }.map(\.id))
        let remote = targets.filter { $0.account != nil }
        runBusy {
            if let account = remote.first?.account {
                guard remote.allSatisfy({ $0.account == account }),
                      let server = try ruleConnection(model.server, for: account) else { throw ServerError.status(403) }
                try await server.batchDeleteReadingRules(.replacements, ids: remote.map(\.id))
                guard server === model.server, server.account == account else { return }
                rules.removeAll { ids.contains($0.id) && $0.account == account }
            }
            if !local.isEmpty {
                try ReadingRules.editDeviceRules { device in
                    let uploaded = device.uploadedReplacements
                    device.replacements.removeAll { local.contains($0.id) && uploaded?[$0.id] == nil && $0.bookId == nil && $0.matchType == "pattern" }
                }
            }
            selection.subtract(ids)
            if remote.isEmpty { try reloadDeviceRules() }
            else { await loadRules() }
        }
    }

    private func exportRules(ids: Set<String>? = nil) {
        let targets = rules.filter { row in ids?.contains(row.id) ?? true }
        runBusy {
            if model.server == nil {
                let file = try ReadingRules.exportDeviceRules(.replacements, ids: ids)
                sharedFile = RulesSharedExportFile(url: file.url)
                return
            }
            let entries: [[String: Any]] = targets.map(\.rule).compactMap { rule in
                guard let pattern = rule.pattern else { return nil }
                return [
                    "name": rule.name as Any? ?? NSNull(),
                    "group": rule.group as Any? ?? NSNull(),
                    "pattern": pattern,
                    "replacement": rule.replacement as Any? ?? NSNull(),
                    "isRegex": rule.isRegex,
                    "applyTo": rule.applyTo,
                    "enabled": rule.enabled,
                ]
            }
            let payload: [String: Any] = ["kind": "bookdock.text-replacements", "formatVersion": 1, "rules": entries]
            let data = try JSONSerialization.data(withJSONObject: payload, options: [.prettyPrinted, .sortedKeys])
            let url = FileManager.default.temporaryDirectory.appending(component: "bookdock-replacements.json")
            try data.write(to: url, options: .atomic)
            sharedFile = RulesSharedExportFile(url: url)
        }
    }

    private func runBusy(_ work: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task { @MainActor in
            defer { busy = false }
            do { try await work() } catch { errorMessage = BookDockServer.userFacingMessage(for: error) }
        }
    }
}

enum ReplacementRuleScope: String, CaseIterable, Identifiable {
    case point, book, global

    var id: String { rawValue }

    var label: String {
        switch self {
        case .point: return bookDockText("仅此一处")
        case .book: return bookDockText("本书所有匹配处")
        case .global: return bookDockText("所有匹配处")
        }
    }
}

struct ReplacementRuleDraft {
    let initial: ReaderReplacementRule?
    let scope: ReplacementRuleScope
    let name: String?
    let group: String?
    /// For `.point`: edited `originalText`; for `.book`/`.global`: `pattern`.
    let pattern: String
    /// `nil` when empty (means delete matched text).
    let replacement: String?
    let isRegex: Bool
    let applyTo: String
    let enabled: Bool
    let availability: String?
}

struct ReplacementRuleBadge: View {
    enum Tone {
        case neutral
        case emphasis
        case danger
    }

    let title: String
    var tone: Tone = .neutral

    init(_ title: String, tone: Tone = .neutral) {
        self.title = title
        self.tone = tone
    }

    var body: some View {
        Text(title)
            .font(.caption2.weight(.medium))
            .foregroundStyle(foregroundColor)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(backgroundColor, in: Capsule())
    }

    private var foregroundColor: Color {
        switch tone {
        case .neutral: return .secondary
        case .emphasis: return .primary
        case .danger: return .red
        }
    }

    private var backgroundColor: Color {
        switch tone {
        case .neutral: return Color(.tertiarySystemFill)
        case .emphasis: return Color(.secondarySystemFill)
        case .danger: return Color.red.opacity(0.14)
        }
    }
}

/// Shared visual representation of a replacement rule's match → replacement pair:
/// empty replacement renders the original with strikethrough (purification/deletion)
/// instead of a literal "delete" label; non-empty replacement highlights the target pill.
struct ReplacementRuleMatchPreview: View {
    let original: String
    let replacement: String?
    let effective: Bool
    var monospaced: Bool = false
    var prominent: Bool = false

    private var trimmedReplacement: String {
        replacement?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    private var textFont: Font {
        let base: Font = prominent ? .subheadline.weight(.medium) : .caption
        return monospaced ? base.monospaced() : base
    }

    var body: some View {
        HStack(spacing: 4) {
            Text(original)
                .font(textFont)
                .strikethrough(trimmedReplacement.isEmpty, color: .secondary)
                .foregroundStyle(trimmedReplacement.isEmpty ? .secondary : .primary)
                .lineLimit(1)
                .padding(.horizontal, 5)
                .padding(.vertical, 1.5)
                .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 5, style: .continuous))

            if !trimmedReplacement.isEmpty {
                Text("→")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .fixedSize()
                Text(trimmedReplacement)
                    .font(textFont.weight(.medium))
                    .foregroundStyle(effective ? Color.green : Color.secondary)
                    .lineLimit(1)
                    .padding(.horizontal, 5)
                    .padding(.vertical, 1.5)
                    .background(
                        effective ? Color.green.opacity(0.14) : Color(.tertiarySystemFill),
                        in: RoundedRectangle(cornerRadius: 5, style: .continuous)
                    )
            }
        }
    }
}

struct ReplacementRuleEditorSheet: View {
    let initial: ReaderReplacementRule?
    let bookID: String?
    let selection: ReaderAnchor?
    let existingGroups: [String]
    let canPublishToInstance: Bool
    let onDismiss: (() -> Void)?
    let onSave: (ReplacementRuleDraft) async throws -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var scope: ReplacementRuleScope
    @State private var name: String
    @State private var group: String
    @State private var pattern: String
    @State private var replacement: String
    @State private var isRegex: Bool
    @State private var applyTo: String
    @State private var availability: String
    @State private var saving = false
    @State private var errorMessage: String?

    private let pointAvailable: Bool

    init(
        initial: ReaderReplacementRule?,
        bookID: String?,
        selection: ReaderAnchor? = nil,
        existingGroups: [String] = [],
        canPublishToInstance: Bool = false,
        onDismiss: (() -> Void)? = nil,
        onSave: @escaping (ReplacementRuleDraft) async throws -> Void
    ) {
        self.initial = initial
        self.bookID = bookID
        self.selection = selection
        self.existingGroups = existingGroups
        self.canPublishToInstance = canPublishToInstance
        self.onDismiss = onDismiss
        self.onSave = onSave

        let selectionText = selection?.text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let canPoint: Bool
        if let selection {
            canPoint = selection.spineHref?.isEmpty == false
                && (selection.textOffset ?? -1) >= 0
                && !selectionText.isEmpty
        } else {
            canPoint = initial?.matchType == "point"
        }
        self.pointAvailable = canPoint

        let defaultScope: ReplacementRuleScope
        if selection != nil {
            defaultScope = canPoint ? .point : .book
        } else if let initial {
            if initial.matchType == "point" {
                defaultScope = .point
            } else {
                defaultScope = initial.bookId != nil ? .book : .global
            }
        } else {
            defaultScope = bookID != nil ? .book : .global
        }

        _scope = State(initialValue: defaultScope)
        _name = State(initialValue: initial?.name ?? "")
        _group = State(initialValue: initial?.group ?? "")
        _pattern = State(initialValue: !selectionText.isEmpty ? selectionText : (initial?.pattern ?? initial?.originalText ?? ""))
        _replacement = State(initialValue: initial?.replacement ?? "")
        _isRegex = State(initialValue: initial?.isRegex ?? false)
        _applyTo = State(initialValue: initial?.applyTo ?? "content")
        _availability = State(initialValue: initial?.availability ?? "user")
    }

    private var showScope: Bool {
        bookID != nil || selection != nil || initial?.matchType == "point"
    }

    private var availableScopes: [ReplacementRuleScope] {
        var scopes: [ReplacementRuleScope] = []
        if pointAvailable { scopes.append(.point) }
        if bookID != nil || initial?.bookId != nil { scopes.append(.book) }
        scopes.append(.global)
        return scopes
    }

    private var isPoint: Bool {
        scope == .point
    }

    private var canSave: Bool {
        !pattern.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving
    }

    var body: some View {
        NavigationStack {
            Form {
                if showScope && availableScopes.count > 1 {
                    Section {
                        Picker(bookDockText("应用于"), selection: $scope) {
                            ForEach(availableScopes) { item in
                                Text(item.label).tag(item)
                            }
                        }
                        .pickerStyle(.segmented)
                        .disabled(saving)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 0, trailing: 0))
                    } footer: {
                        if selection != nil && !pointAvailable {
                            Text(bookDockText("当前选区无法精确定位，已切换为本书匹配"))
                        }
                    }
                }

                if !isPoint {
                    Section {
                        TextField(bookDockText("规则名称（可选）"), text: $name)
                        if scope == .global {
                            HStack(spacing: 8) {
                                TextField(bookDockText("分组（可选）"), text: $group)
                                if !existingGroups.isEmpty {
                                    Menu {
                                        ForEach(existingGroups, id: \.self) { existing in
                                            Button(existing) {
                                                group = existing
                                            }
                                        }
                                    } label: {
                                        Image(systemName: "chevron.up.chevron.down")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                    .accessibilityLabel(bookDockText("选择已有分组"))
                                }
                            }
                        }
                    }
                }

                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(bookDockText("匹配内容"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        TextField(
                            isPoint
                                ? bookDockText("匹配内容")
                                : (isRegex ? bookDockText("输入正则表达式") : bookDockText("匹配内容")),
                            text: $pattern,
                            axis: .vertical
                        )
                        .lineLimit(2...5)
                        .font(.system(.subheadline, design: (!isPoint && isRegex) ? .monospaced : .default))
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .disabled(saving)
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        Text(bookDockText("替换为"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        TextField(bookDockText("留空即删除匹配内容"), text: $replacement, axis: .vertical)
                            .lineLimit(2...5)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .disabled(saving)
                    }

                    if !isPoint {
                        Toggle(bookDockText("正则表达式"), isOn: $isRegex)
                            .tint(nil as Color?)
                            .disabled(saving)
                        Picker(bookDockText("匹配位置"), selection: $applyTo) {
                            Text(bookDockText("正文")).tag("content")
                            Text(bookDockText("标题")).tag("title")
                            Text(bookDockText("正文和标题")).tag("both")
                        }
                        .disabled(saving)
                    }
                }

                if scope == .global && canPublishToInstance {
                    ResourceSharingSection(availability: $availability)
                        .disabled(saving)
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(initial == nil ? bookDockText("新建替换规则") : bookDockText("编辑替换规则"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { closeSheet() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { save() }
                        .disabled(!canSave)
                }
            }
        }
        .tint(.primary)
    }

    private func closeSheet() {
        if let onDismiss {
            onDismiss()
        } else {
            dismiss()
        }
    }

    private func save() {
        let trimmedPattern = pattern.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedPattern.isEmpty else {
            errorMessage = bookDockText("匹配内容不能为空")
            return
        }
        if !isPoint && isRegex {
            do {
                _ = try NSRegularExpression(pattern: trimmedPattern)
            } catch {
                errorMessage = bookDockText("正则表达式无效")
                return
            }
        }
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedGroup = group.trimmingCharacters(in: .whitespacesAndNewlines)
        let draft = ReplacementRuleDraft(
            initial: initial,
            scope: scope,
            name: isPoint ? nil : (trimmedName.isEmpty ? nil : trimmedName),
            group: scope == .global ? (trimmedGroup.isEmpty ? nil : trimmedGroup) : nil,
            pattern: trimmedPattern,
            replacement: replacement.isEmpty ? nil : replacement,
            isRegex: isPoint ? false : isRegex,
            applyTo: isPoint ? "content" : applyTo,
            enabled: initial?.enabled ?? true,
            availability: (scope == .global && canPublishToInstance) ? availability : nil
        )
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                try await onSave(draft)
                closeSheet()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

#Preview("TOC Rule Editor") {
    TocRuleEditorSheet(
        initialName: "标准章回",
        initialPatterns: [
            DeviceTocPattern(level: 1, regex: "^第[一二三四五六七八九十百千万0-9]+章.*$", replacement: nil, enabled: true)
        ],
        onSave: { _, _, _ in }
    )
}

#Preview("Replacement Rule Editor · Global") {
    ReplacementRuleEditorSheet(
        initial: nil,
        bookID: nil,
        existingGroups: ["标点修复", "人名统一"],
        canPublishToInstance: true,
        onSave: { _ in }
    )
}

#Preview("Replacement Rule Editor · Point Selection") {
    ReplacementRuleEditorSheet(
        initial: nil,
        bookID: "book-1",
        selection: ReaderAnchor(
            cfi: "epubcfi(/6/2!/4/2/1:0)",
            text: "科学边介",
            chapter: "第一章",
            spineHref: "chapter1.xhtml",
            textOffset: 42
        ),
        onSave: { _ in }
    )
}
