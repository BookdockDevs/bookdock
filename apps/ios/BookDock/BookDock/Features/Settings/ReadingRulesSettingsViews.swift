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

struct TocRulesSettingsView: View {
    private struct DisplayRule: Identifiable {
        let id: String
        let name: String
        var enabled: Bool
        let patterns: [DeviceTocPattern]
        let isMine: Bool
        let account: ServerAccount?
    }

    @Bindable var model: AppModel
    @State private var rules: [DisplayRule] = []
    @State private var loading = false
    @State private var busy = false
    @State private var editingRule: DisplayRule?
    @State private var creatingNew = false
    @State private var importing = false
    @State private var sharedFile: RulesSharedExportFile?
    @State private var pendingDelete: DisplayRule?
    @State private var errorMessage: String?

    var body: some View {
        List {
            if loading && rules.isEmpty {
                ProgressView()
                    .frame(maxWidth: .infinity, alignment: .center)
            } else if rules.isEmpty {
                ContentUnavailableView(
                    bookDockText("暂无目录规则"),
                    systemImage: "list.bullet.indent"
                )
            } else {
                ForEach(rules) { rule in
                    HStack(spacing: 12) {
                        Button {
                            guard rule.isMine else { return }
                            editingRule = rule
                        } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                HStack(spacing: 6) {
                                    Text(rule.name)
                                        .foregroundStyle(.primary)
                                    if !rule.isMine {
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

                        Toggle("", isOn: Binding(
                            get: { rule.enabled },
                            set: { next in toggleRule(rule, enabled: next) }
                        ))
                        .labelsHidden()
                        .tint(nil as Color?)
                    }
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
                .onMove(perform: moveRules)
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("TXT 目录规则"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if busy {
                    ProgressView()
                }
                if rules.count > 1 {
                    EditButton()
                }
                Button {
                    creatingNew = true
                } label: {
                    Image(systemName: "plus")
                }
                .disabled(busy)
                .accessibilityLabel(bookDockText("新建规则"))

                Menu {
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
        .task(id: model.server?.account) {
            rules = []
            editingRule = nil
            pendingDelete = nil
            await loadRules()
        }
        .sheet(isPresented: $creatingNew) {
            TocRuleEditorSheet(
                initialName: "",
                initialPatterns: [DeviceTocPattern(level: 1, regex: "", replacement: nil, enabled: true)],
                onDismiss: { creatingNew = false },
                onSave: { name, patterns in
                    try await saveRule(id: nil, name: name, patterns: patterns, account: model.server?.account)
                }
            )
        }
        .sheet(item: $editingRule) { rule in
            TocRuleEditorSheet(
                initialName: rule.name,
                initialPatterns: rule.patterns,
                onDismiss: { editingRule = nil },
                onSave: { name, patterns in
                    try await saveRule(id: rule.id, name: name, patterns: patterns, account: rule.account)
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
                    runBusy {
                        if let server = try ruleConnection(model.server, for: target.account) {
                            try await server.batchDeleteReadingRules(.toc, ids: [target.id])
                        } else {
                            try ReadingRules.editDeviceRules { $0.toc.removeAll { $0.id == target.id } }
                        }
                        await loadRules()
                    }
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
        .tint(.primary)
    }

    private func loadRules() async {
        loading = true
        defer { loading = false }
        do {
            let server = model.server
            let account = server?.account
            let device = try ReadingRules.seededDeviceRules()
            var remoteRules: [InstanceTocRule] = []
            do {
                if let server {
                    remoteRules = try await server.tocRules()
                }
            } catch {
                guard !Task.isCancelled, model.server === server, server?.account == account else { return }
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
            guard !Task.isCancelled, model.server === server, server?.account == account else { return }
            let local = ReadingRules.deduplicatedLocalToc(device.toc, remote: remoteRules).map {
                DisplayRule(id: $0.id, name: $0.name, enabled: $0.enabled, patterns: $0.patterns, isMine: true, account: nil)
            }
            let remote = remoteRules.map {
                DisplayRule(id: $0.id, name: $0.name, enabled: $0.enabled, patterns: $0.patterns, isMine: $0.mine, account: account)
            }
            let merged = ReadingRules.mergedRules(device: local, accountRules: remote, uploads: device.uploadedToc,
                                                  account: account, id: \.id)
            rules = ReadingRules.orderedRules(merged, resource: .toc, account: account, id: \.id)
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func toggleRule(_ rule: DisplayRule, enabled: Bool) {
        runBusy {
            if let server = try ruleConnection(model.server, for: rule.account) {
                _ = try await server.editReadingRule(.toc, method: "PUT", path: [rule.id], fields: ["enabled": .boolean(enabled)])
            } else {
                try ReadingRules.editDeviceRules { device in
                    if let idx = device.toc.firstIndex(where: { $0.id == rule.id }) {
                        device.toc[idx].enabled = enabled
                    }
                }
            }
            await loadRules()
        }
    }

    private func saveRule(id: String?, name: String, patterns: [DeviceTocPattern], account: ServerAccount?) async throws {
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
            let body: [String: ServiceJSON] = [
                "name": .string(name),
                "patterns": .array(patternValues),
            ]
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
        }
        await loadRules()
    }

    private func moveRules(from source: IndexSet, to destination: Int) {
        var reordered = rules
        reordered.move(fromOffsets: source, toOffset: destination)
        let ids = reordered.map(\.id)
        let account = model.server?.account
        runBusy {
            if let account, reordered.contains(where: { $0.account == nil }) {
                ReadingRules.saveOrder(ids, resource: .toc, account: account)
            } else if let server = try ruleConnection(model.server, for: account), let account {
                _ = try await server.editReadingRule(
                    .toc,
                    method: "PUT",
                    path: ["reorder"],
                    fields: ["tocRuleIds": .array(ids.map(ServiceJSON.string))]
                )
                ReadingRules.saveOrder(nil, resource: .toc, account: account)
            } else {
                try ReadingRules.editDeviceRules { device in
                    let byID = Dictionary(uniqueKeysWithValues: device.localToc.map { ($0.id, $0) })
                    var reordered = ids.compactMap { byID[$0] }.makeIterator()
                    device.toc = device.toc.map { rule in
                        device.uploadedToc?[rule.id] == nil ? reordered.next() ?? rule : rule
                    }
                }
            }
            await loadRules()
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

    private func exportRules() {
        runBusy {
            if model.server == nil {
                let file = try ReadingRules.exportDeviceRules(.toc)
                sharedFile = RulesSharedExportFile(url: file.url)
                return
            }
            let entries: [[String: Any]] = rules.map { rule in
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
    let onDismiss: (() -> Void)?
    let onTestPatterns: (([DeviceTocPattern]) async throws -> [TocRulePreviewChapter])?
    let onSaveRule: (String?, [DeviceTocPattern], Bool) async throws -> Void

    @State private var name: String
    @State private var drafts: [TocPatternDraft]
    @State private var saveAsGlobal: Bool
    @State private var testing = false
    @State private var previewChapters: [TocRulePreviewChapter]?
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        initialName: String,
        initialPatterns: [DeviceTocPattern],
        onDismiss: (() -> Void)? = nil,
        onSave: @escaping (String, [DeviceTocPattern]) async throws -> Void
    ) {
        self.init(
            initialName: initialName,
            initialPatterns: initialPatterns,
            allowBookCustomOnly: false,
            onDismiss: onDismiss,
            onTestPatterns: nil,
            onSaveRule: { name, patterns, _ in
                try await onSave(name ?? "", patterns)
            }
        )
    }

    init(
        initialName: String = "",
        initialPatterns: [DeviceTocPattern],
        allowBookCustomOnly: Bool,
        onDismiss: (() -> Void)? = nil,
        onTestPatterns: (([DeviceTocPattern]) async throws -> [TocRulePreviewChapter])?,
        onSaveRule: @escaping (String?, [DeviceTocPattern], Bool) async throws -> Void
    ) {
        self.initialName = initialName
        self.initialPatterns = initialPatterns
        self.allowBookCustomOnly = allowBookCustomOnly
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
                            Text(bookDockText("存为全局规则")).tag(true)
                        }
                    }
                }

                if needsName {
                    Section {
                        TextField(bookDockText("规则名称"), text: $name)
                    }
                }

                ForEach(drafts.indices, id: \.self) { index in
                    Section {
                        TextField(bookDockText("正则表达式"), text: $drafts[index].regex)
                            .font(.system(.subheadline, design: .monospaced))
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        TextField(bookDockText("标题替换模板（可选）"), text: $drafts[index].replacement)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Toggle(bookDockText("启用此层级"), isOn: $drafts[index].enabled)
                            .tint(nil as Color?)
                    } header: {
                        HStack {
                            Text(String(format: bookDockText("第 %lld 级标题"), index + 1))
                            Spacer()
                            if drafts.count > 1 {
                                Button(bookDockText("删除"), role: .destructive) {
                                    drafts.remove(at: index)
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
                try await onSaveRule(needsName ? trimmedName : nil, patterns, saveAsGlobal)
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
    @State private var rules: [DisplayRule] = []
    @State private var loading = false
    @State private var busy = false
    @State private var creatingNew = false
    @State private var editingRule: DisplayRule?
    @State private var importing = false
    @State private var sharedFile: RulesSharedExportFile?
    @State private var pendingDelete: DisplayRule?
    @State private var errorMessage: String?

    var body: some View {
        List {
            if loading && rules.isEmpty {
                ProgressView()
                    .frame(maxWidth: .infinity, alignment: .center)
            } else if rules.isEmpty {
                ContentUnavailableView(
                    bookDockText("暂无替换规则"),
                    systemImage: "arrow.left.arrow.right"
                )
            } else {
                ForEach(rules) { row in
                    let rule = row.rule
                    let isMine = rule.mine != false
                    HStack(spacing: 12) {
                        Button {
                            guard isMine else { return }
                            editingRule = row
                        } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                HStack(spacing: 6) {
                                    Text(displayTitle(for: rule))
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    if !isMine {
                                        Text(bookDockText("实例共享"))
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 2)
                                            .background(Color(.tertiarySystemFill), in: Capsule())
                                    }
                                }
                                Text(summaryText(for: rule))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)

                        Toggle("", isOn: Binding(
                            get: { rule.enabled },
                            set: { next in toggleRule(row, enabled: next) }
                        ))
                        .labelsHidden()
                        .tint(nil as Color?)
                    }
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
                .onMove(perform: moveRules)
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
                if rules.count > 1 {
                    EditButton()
                }
                Button {
                    creatingNew = true
                } label: {
                    Image(systemName: "plus")
                }
                .disabled(busy)
                .accessibilityLabel(bookDockText("新建规则"))

                Menu {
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
        .task(id: model.server?.account) {
            rules = []
            editingRule = nil
            pendingDelete = nil
            await loadRules()
        }
        .sheet(isPresented: $creatingNew) {
            ReplacementRuleEditorSheet(
                initial: nil,
                bookID: nil,
                onDismiss: { creatingNew = false },
                onSave: { draft in try await saveRule(draft, isNew: true, account: model.server?.account) }
            )
        }
        .sheet(item: $editingRule) { rule in
            ReplacementRuleEditorSheet(
                initial: rule.rule,
                bookID: nil,
                onDismiss: { editingRule = nil },
                onSave: { draft in try await saveRule(draft, isNew: false, account: rule.account) }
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
                    runBusy {
                        if let server = try ruleConnection(model.server, for: target.account) {
                            try await server.batchDeleteReadingRules(.replacements, ids: [target.id])
                        } else {
                            try ReadingRules.editDeviceRules { $0.replacements.removeAll { $0.id == target.id } }
                        }
                        await loadRules()
                    }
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
        .tint(.primary)
    }

    private func displayTitle(for rule: ReaderReplacementRule) -> String {
        if let name = rule.name?.trimmingCharacters(in: .whitespacesAndNewlines), !name.isEmpty {
            return name
        }
        return rule.pattern ?? ""
    }

    private func summaryText(for rule: ReaderReplacementRule) -> String {
        let from = rule.pattern ?? ""
        let to = rule.replacement ?? ""
        let arrow = to.isEmpty ? bookDockText("删除匹配") : "→ \(to)"
        return "\(from) \(arrow)"
    }

    private func loadRules() async {
        loading = true
        defer { loading = false }
        do {
            let server = model.server
            let account = server?.account
            let device = try ReadingRules.deviceRules()
            let local = device.replacements.filter { $0.matchType == "pattern" && $0.bookId == nil }
                .map { DisplayRule(rule: $0, account: nil) }
            var remote: [DisplayRule] = []
            do {
                if let server {
                    remote = try await server.globalReplacementRules()
                        .filter { $0.matchType == "pattern" && $0.bookId == nil }
                        .map { DisplayRule(rule: $0, account: account) }
                }
            } catch {
                guard !Task.isCancelled, model.server === server, server?.account == account else { return }
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
            guard !Task.isCancelled, model.server === server, server?.account == account else { return }
            let merged = ReadingRules.mergedRules(device: local, accountRules: remote, uploads: device.uploadedReplacements,
                                                  account: account, id: \.id)
            rules = ReadingRules.orderedRules(merged, resource: .replacements, account: account, id: \.id)
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func toggleRule(_ rule: DisplayRule, enabled: Bool) {
        runBusy {
            if let server = try ruleConnection(model.server, for: rule.account) {
                _ = try await server.editReadingRule(.replacements, method: "PUT", path: [rule.id], fields: ["enabled": .boolean(enabled)])
            } else {
                try ReadingRules.editDeviceRules { device in
                    if let idx = device.replacements.firstIndex(where: { $0.id == rule.id }) {
                        device.replacements[idx].enabled = enabled
                    }
                }
            }
            await loadRules()
        }
    }

    private func saveRule(_ draft: ReaderReplacementRule, isNew: Bool, account: ServerAccount?) async throws {
        if let server = try ruleConnection(model.server, for: account) {
            var fields: [String: ServiceJSON] = [
                "pattern": .string(draft.pattern ?? ""),
                "replacement": draft.replacement.map(ServiceJSON.string) ?? .null,
                "isRegex": .boolean(draft.isRegex),
                "applyTo": .string(draft.applyTo),
                "enabled": .boolean(draft.enabled),
                "name": draft.name.map(ServiceJSON.string) ?? .null,
                "group": draft.group.map(ServiceJSON.string) ?? .null,
            ]
            if isNew {
                fields["matchType"] = .string("pattern")
                _ = try await server.editReadingRule(.replacements, method: "POST", fields: fields)
            } else {
                _ = try await server.editReadingRule(.replacements, method: "PUT", path: [draft.id], fields: fields)
            }
        } else {
            try ReadingRules.editDeviceRules { device in
                if isNew {
                    device.replacements.append(draft)
                } else if let idx = device.replacements.firstIndex(where: { $0.id == draft.id }) {
                    device.replacements[idx] = draft
                }
            }
        }
        await loadRules()
    }

    private func moveRules(from source: IndexSet, to destination: Int) {
        var reordered = rules
        reordered.move(fromOffsets: source, toOffset: destination)
        let ids = reordered.map(\.id)
        let account = model.server?.account
        runBusy {
            if let account, reordered.contains(where: { $0.account == nil }) {
                ReadingRules.saveOrder(ids, resource: .replacements, account: account)
            } else if let server = try ruleConnection(model.server, for: account), let account {
                _ = try await server.editReadingRule(
                    .replacements,
                    method: "PUT",
                    path: ["reorder"],
                    fields: ["replacementIds": .array(ids.map(ServiceJSON.string))]
                )
                ReadingRules.saveOrder(nil, resource: .replacements, account: account)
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
            await loadRules()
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

    private func exportRules() {
        runBusy {
            if model.server == nil {
                let file = try ReadingRules.exportDeviceRules(.replacements)
                sharedFile = RulesSharedExportFile(url: file.url)
                return
            }
            let entries: [[String: Any]] = rules.map(\.rule).compactMap { rule in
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

struct ReplacementRuleEditorSheet: View {
    let initial: ReaderReplacementRule?
    let bookID: String?
    let onDismiss: (() -> Void)?
    let onSave: (ReaderReplacementRule) async throws -> Void

    @State private var name: String
    @State private var group: String
    @State private var pattern: String
    @State private var replacement: String
    @State private var isRegex: Bool
    @State private var applyTo: String
    @State private var enabled: Bool
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        initial: ReaderReplacementRule?,
        bookID: String?,
        onDismiss: (() -> Void)? = nil,
        onSave: @escaping (ReaderReplacementRule) async throws -> Void
    ) {
        self.initial = initial
        self.bookID = bookID
        self.onDismiss = onDismiss
        self.onSave = onSave
        _name = State(initialValue: initial?.name ?? "")
        _group = State(initialValue: initial?.group ?? "")
        _pattern = State(initialValue: initial?.pattern ?? initial?.originalText ?? "")
        _replacement = State(initialValue: initial?.replacement ?? "")
        _isRegex = State(initialValue: initial?.isRegex ?? false)
        _applyTo = State(initialValue: initial?.applyTo ?? "content")
        _enabled = State(initialValue: initial?.enabled ?? true)
    }

    private var canSave: Bool {
        !pattern.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(bookDockText("规则名称（可选）"), text: $name)
                    if bookID == nil {
                        TextField(bookDockText("分组（可选）"), text: $group)
                    }
                }

                Section(bookDockText("匹配与替换")) {
                    TextField(bookDockText("查找内容"), text: $pattern)
                        .font(.system(.subheadline, design: isRegex ? .monospaced : .default))
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    TextField(bookDockText("替换为（留空表示删除）"), text: $replacement)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    Toggle(bookDockText("使用正则表达式"), isOn: $isRegex)
                        .tint(nil as Color?)
                    Picker(bookDockText("作用范围"), selection: $applyTo) {
                        Text(bookDockText("正文")).tag("content")
                        Text(bookDockText("标题")).tag("title")
                        Text(bookDockText("正文和标题")).tag("both")
                    }
                }

                Section {
                    Toggle(bookDockText("启用规则"), isOn: $enabled)
                        .tint(nil as Color?)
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

    private func save() {
        let trimmedPattern = pattern.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedPattern.isEmpty else {
            errorMessage = bookDockText("请输入查找内容")
            return
        }
        if isRegex {
            do {
                _ = try NSRegularExpression(pattern: trimmedPattern)
            } catch {
                errorMessage = bookDockText("正则表达式无效")
                return
            }
        }
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedGroup = group.trimmingCharacters(in: .whitespacesAndNewlines)
        let rule = ReaderReplacementRule(
            id: initial?.id ?? UUID().uuidString,
            matchType: initial?.matchType ?? "pattern",
            pattern: trimmedPattern,
            replacement: replacement.isEmpty ? nil : replacement,
            isRegex: isRegex,
            applyTo: applyTo,
            enabled: enabled,
            effectiveEnabled: initial?.effectiveEnabled,
            spineHref: initial?.spineHref,
            textOffset: initial?.textOffset,
            originalText: initial?.originalText,
            revisionId: initial?.revisionId,
            bookId: initial?.bookId ?? bookID,
            locationAvailable: initial?.locationAvailable,
            name: trimmedName.isEmpty ? nil : trimmedName,
            group: trimmedGroup.isEmpty ? nil : trimmedGroup
        )
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                try await onSave(rule)
                onDismiss?()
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
        onSave: { _, _ in }
    )
}

#Preview("Replacement Rule Editor") {
    ReplacementRuleEditorSheet(
        initial: nil,
        bookID: nil,
        onSave: { _ in }
    )
}
