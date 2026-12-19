import SwiftUI

struct BookTocRebuildSheet: View {
    private enum Mode: Hashable {
        case auto
        case rule(String)
        case custom
    }

    struct RuleOption: Identifiable, Equatable {
        let id: String
        let name: String
        let patterns: [DeviceTocPattern]
    }

    @Bindable var model: AppModel
    let book: LibraryBookItem
    let onApplied: () -> Void
    private let previewSeedRules: [RuleOption]?
    private let previewSeedChapters: [TocRulePreviewChapter]?

    @Environment(\.dismiss) private var dismiss
    @State private var rules: [RuleOption] = []
    @State private var mode: Mode = .auto
    @State private var customPatterns: [DeviceTocPattern] = [
        DeviceTocPattern(level: 1, regex: "", replacement: nil, enabled: true)
    ]
    @State private var showingCustomEditor = false
    @State private var previewChapters: [TocRulePreviewChapter] = []
    @State private var totalChapters = 0
    @State private var currentTotalChapters = 0
    @State private var isFallback = false
    @State private var loadingRules = false
    @State private var ruleListRevision = 0
    @State private var previewRequestID: UUID?
    @State private var previewing = true
    @State private var previewReady = false
    @State private var previewedDeviceSelection: DeviceTocSelection?
    @State private var applying = false
    @State private var errorMessage: String?

    init(
        model: AppModel,
        book: LibraryBookItem,
        previewRules: [RuleOption]? = nil,
        previewChapters: [TocRulePreviewChapter]? = nil,
        previewCurrentTotalChapters: Int? = nil,
        previewFallback: Bool = false,
        onApplied: @escaping () -> Void
    ) {
        self.model = model
        self.book = book
        self.previewSeedRules = previewRules
        self.previewSeedChapters = previewChapters
        self.onApplied = onApplied
        if let previewRules {
            _rules = State(initialValue: previewRules)
        }
        if let previewChapters {
            _previewChapters = State(initialValue: previewChapters)
            _totalChapters = State(initialValue: previewChapters.count)
        }
        if previewRules != nil || previewChapters != nil {
            _previewing = State(initialValue: false)
            _previewReady = State(initialValue: previewChapters != nil)
        }
        if let previewCurrentTotalChapters {
            _currentTotalChapters = State(initialValue: previewCurrentTotalChapters)
        }
        _isFallback = State(initialValue: previewFallback)
    }

    private var hasValidCustomPatterns: Bool {
        customPatterns.contains { !$0.regex.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    }

    private var canApply: Bool {
        previewReady && !applying
    }

    private var levelCounts: [(level: Int, count: Int)] {
        let grouped = Dictionary(grouping: previewChapters, by: \.level)
        return grouped.keys.sorted().map { ($0, grouped[$0]?.count ?? 0) }
    }

    var body: some View {
        let requestID = previewRequestID
        NavigationStack {
            List {
                Section(bookDockText("分章方式")) {
                    ruleButton(
                        title: bookDockText("自动分章"),
                        subtitle: bookDockText("按所有已启用规则自动匹配"),
                        selected: mode == .auto
                    ) {
                        requestPreview(for: .auto)
                    }

                    if loadingRules && rules.isEmpty {
                        ProgressView()
                    } else {
                        ForEach(rules) { option in
                            ruleButton(
                                title: option.name,
                                selected: mode == .rule(option.id)
                            ) {
                                requestPreview(for: .rule(option.id))
                            }
                        }
                    }

                    Button {
                        showingCustomEditor = true
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(bookDockText("本书专属规则"))
                                    .foregroundStyle(.primary)
                                if hasValidCustomPatterns {
                                    Text(String(format: bookDockText("已配置 %lld 级正则"), customPatterns.count))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            Spacer()
                            if mode == .custom {
                                Image(systemName: "checkmark")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(Color.accentColor)
                            } else {
                                Image(systemName: "chevron.right")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
                .disabled(applying)

                Section {
                    if previewing {
                        HStack {
                            Spacer()
                            ProgressView()
                            Spacer()
                        }
                    } else if previewChapters.isEmpty {
                        Text(bookDockText("暂无章节预览"))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    } else {
                        if isFallback {
                            Label(bookDockText("未命中任何正则，将按 10KB 兜底分块"), systemImage: "exclamationmark.triangle.fill")
                                .font(.footnote)
                                .foregroundStyle(.orange)
                        }

                        ForEach(previewChapters) { chapter in
                            HStack(spacing: 8) {
                                Text(chapter.title)
                                    .font(.subheadline)
                                    .padding(.leading, CGFloat(max(0, chapter.level - 1)) * 14)
                                    .lineLimit(2)
                                Spacer(minLength: 8)
                                if let wc = chapter.wordCount {
                                    Text(String(format: bookDockText("%lld 字"), wc))
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                } header: {
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text(bookDockText("目录预览"))
                            Spacer()
                            if totalChapters > 0 {
                                if currentTotalChapters > 0 {
                                    Text(String(format: bookDockText("当前 %lld 章 → 预览 %lld 章"), currentTotalChapters, totalChapters))
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                } else {
                                    Text(String(format: bookDockText("共 %lld 章"), totalChapters))
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                        if !levelCounts.isEmpty {
                            HStack(spacing: 6) {
                                ForEach(levelCounts, id: \.level) { item in
                                    Text("L\(item.level): \(item.count)")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Color(.secondarySystemFill), in: Capsule())
                                }
                            }
                            .textCase(nil)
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
            .listStyle(.insetGrouped)
            .navigationTitle(bookDockText("目录规则"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                        .disabled(applying)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(applying ? bookDockText("应用中…") : bookDockText("应用")) {
                        Task { await applyRebuild() }
                    }
                    .fontWeight(.semibold)
                    .tint(.blue)
                    .disabled(!canApply)
                }
            }
        }
        .tint(.primary)
        .sheet(isPresented: $showingCustomEditor) {
            TocRuleEditorSheet(
                initialPatterns: customPatterns,
                allowBookCustomOnly: true,
                reusableRuleTitle: bookDockText(book.isDevice ? "存为本机规则" : "存为全局规则"),
                initialAvailability: !book.isDevice && model.server?.accountInfo?.role == "owner" ? "user" : nil,
                onDismiss: { showingCustomEditor = false },
                onTestPatterns: { patterns in
                    try await previewPatterns(patterns)
                },
                onSaveRule: { name, patterns, saveAsGlobal, availability in
                    try await handleCustomSave(name: name, patterns: patterns, saveAsGlobal: saveAsGlobal, availability: availability)
                }
            )
        }
        .task(id: model.server?.account) {
            guard previewSeedRules == nil && previewSeedChapters == nil else { return }
            let server = model.server
            let account = server?.account
            showRules(server?.cachedTocRules() ?? [], account: account)
            if previewRequestID == nil, !Task.isCancelled { requestPreview(for: mode) }
            loadingRules = false
            guard let server, account != nil else { return }
            loadingRules = rules.isEmpty
            let revision = ruleListRevision
            defer {
                if model.server === server, server.account == account { loadingRules = false }
            }
            do {
                let remote = try await server.tocRules()
                guard !Task.isCancelled, model.server === server, server.account == account else { return }
                guard revision == ruleListRevision else { return }
                showRules(remote, account: account)
            } catch let error as ServerError where [403, 404].contains(error.httpStatus ?? 0) {
                guard !Task.isCancelled, model.server === server, server.account == account else { return }
                guard revision == ruleListRevision else { return }
                showRules([], account: account)
            } catch {
                // Cached and device rules remain usable while the instance is unavailable.
            }
        }
        .task(id: requestID) {
            if let requestID { await runPreview(requestID) }
        }
    }

    private func ruleButton(title: String, subtitle: String? = nil, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .foregroundStyle(.primary)
                    if let subtitle {
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if selected {
                    Image(systemName: "checkmark")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func showRules(_ remote: [InstanceTocRule], account: ServerAccount?) {
        let selectedID: String? = if case .rule(let id) = mode { id } else { nil }
        let previous = rules.first { $0.id == selectedID }
        if book.isDevice {
            let device = (try? ReadingRules.seededDeviceRules()) ?? ReadingRules.DeviceRules()
            let local = ReadingRules.deduplicatedLocalToc(device.toc, remote: remote)
            let merged = ReadingRules.mergedRules(
                device: local.filter { $0.enabled || device.uploadedToc?[$0.id] != nil }
                    .map { RuleOption(id: $0.id, name: $0.name, patterns: $0.patterns) },
                accountRules: remote.filter(\.enabled).map { RuleOption(id: $0.id, name: $0.name, patterns: $0.patterns) },
                uploads: device.uploadedToc, account: account, id: \.id
            )
            rules = ReadingRules.orderedRules(merged, resource: .toc, account: account, id: \.id)
        } else {
            rules = remote.filter(\.enabled).map { RuleOption(id: $0.id, name: $0.name, patterns: $0.patterns) }
        }
        if let selectedID {
            let current = rules.first { $0.id == selectedID }
            if current != previous || current == nil {
                requestPreview(for: current == nil ? .auto : .rule(selectedID))
            }
        }
    }

    private func previewPatterns(_ patterns: [DeviceTocPattern]) async throws -> [TocRulePreviewChapter] {
        if let deviceBook = book.deviceBook {
            let selection = DeviceTocSelection(patterns: patterns, label: bookDockText("自定义规则"), auto: false)
            let chapters = try await ReadingRules.deviceToc(bookID: deviceBook.id, selection: selection, apply: false)
            return chapters.enumerated().map { idx, ch in
                TocRulePreviewChapter(id: idx, title: ch.title, level: ch.level, wordCount: ch.wordCount)
            }
        } else if let serverBook = book.serverBook, let server = model.server {
            let fields: [String: ServiceJSON] = [
                "customPatterns": encodeServerPatterns(patterns),
                "limit": .number(1000),
                "offset": .number(0),
            ]
            let response = try await server.rebuildServerToc(
                bookID: serverBook.id,
                libraryID: serverBook.sharedLibraryId,
                workID: serverBook.sharedLibraryId != nil ? serverBook.id : nil,
                linkID: serverBook.sharedVersionLinkId,
                preview: true,
                fields: fields
            )
            return parseServerPreview(response).chapters
        }
        return []
    }

    private func handleCustomSave(name: String?, patterns: [DeviceTocPattern], saveAsGlobal: Bool, availability: String?) async throws {
        guard saveAsGlobal, let name, !name.isEmpty else {
            customPatterns = patterns
            requestPreview(for: .custom)
            return
        }
        let option: RuleOption
        if book.isDevice {
            let rule = DeviceTocRule(name: name, enabled: true, patterns: patterns)
            try ReadingRules.editDeviceRules { $0.toc.append(rule) }
            option = RuleOption(id: rule.id, name: rule.name, patterns: rule.patterns)
        } else {
            guard let server = model.server, let account = server.account else { throw ServerError.status(401) }
            var body: [String: ServiceJSON] = [
                "name": .string(name),
                "patterns": encodeServerPatterns(patterns),
            ]
            if let availability { body["availability"] = .string(availability) }
            let rule: InstanceTocRule = try await server.readingMutation("POST", ["toc-rules"], body.mapValues(\.json))
            guard model.server === server, server.account == account else { throw ServerError.status(403) }
            ruleListRevision += 1
            option = RuleOption(id: rule.id, name: rule.name, patterns: rule.patterns)
        }
        if !rules.contains(where: { $0.id == option.id }) { rules.append(option) }
        requestPreview(for: .rule(option.id))
    }

    private func requestPreview(for mode: Mode) {
        self.mode = mode
        errorMessage = nil
        previewReady = false
        previewedDeviceSelection = nil
        previewChapters = []
        totalChapters = 0
        currentTotalChapters = 0
        isFallback = false
        previewing = mode != .custom || hasValidCustomPatterns
        previewRequestID = previewing ? UUID() : nil
    }

    private func runPreview(_ requestID: UUID) async {
        guard previewRequestID == requestID, !Task.isCancelled else { return }
        defer {
            if previewRequestID == requestID { previewing = false }
        }
        do {
            if let deviceBook = book.deviceBook {
                let selection = buildDeviceSelection()
                let chapters = try await ReadingRules.deviceToc(bookID: deviceBook.id, selection: selection, apply: false)
                guard previewRequestID == requestID, !Task.isCancelled else { return }
                previewedDeviceSelection = selection
                totalChapters = chapters.count
                previewChapters = chapters.enumerated().map { idx, ch in
                    TocRulePreviewChapter(id: idx, title: ch.title, level: ch.level, wordCount: ch.wordCount)
                }
            } else if let serverBook = book.serverBook, let server = model.server {
                let account = server.account
                var fields = buildServerFields()
                fields["limit"] = .number(1000)
                fields["offset"] = .number(0)
                let response = try await server.rebuildServerToc(
                    bookID: serverBook.id,
                    libraryID: serverBook.sharedLibraryId,
                    workID: serverBook.sharedLibraryId != nil ? serverBook.id : nil,
                    linkID: serverBook.sharedVersionLinkId,
                    preview: true,
                    fields: fields
                )
                guard previewRequestID == requestID, !Task.isCancelled,
                      model.server === server, server.account == account else { return }
                let parsed = parseServerPreview(response)
                previewChapters = parsed.chapters
                totalChapters = parsed.total
                currentTotalChapters = parsed.currentTotal
                isFallback = parsed.fallback
            } else {
                throw ReaderServiceError.unavailable
            }
            previewReady = true
        } catch {
            if previewRequestID == requestID, !Task.isCancelled { errorMessage = BookDockServer.userFacingMessage(for: error) }
        }
    }

    private func applyRebuild() async {
        guard canApply else { return }
        errorMessage = nil
        applying = true
        defer { applying = false }
        do {
            if let deviceBook = book.deviceBook {
                guard let selection = previewedDeviceSelection else { throw ReaderServiceError.invalidInput }
                _ = try await ReadingRules.deviceToc(bookID: deviceBook.id, selection: selection, apply: true)
                model.reloadDeviceBooks()
            } else if let serverBook = book.serverBook, let server = model.server {
                let fields = buildServerFields()
                _ = try await server.rebuildServerToc(
                    bookID: serverBook.id,
                    libraryID: serverBook.sharedLibraryId,
                    workID: serverBook.sharedLibraryId != nil ? serverBook.id : nil,
                    linkID: serverBook.sharedVersionLinkId,
                    preview: false,
                    fields: fields
                )
                try? await model.reloadActiveContext(includeDirectory: false)
            } else {
                throw ReaderServiceError.unavailable
            }
            onApplied()
            dismiss()
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func buildDeviceSelection() -> DeviceTocSelection {
        switch mode {
        case .auto:
            return DeviceTocSelection(patterns: nil, label: nil, auto: true)
        case .rule(let id):
            let option = rules.first { $0.id == id }
            return DeviceTocSelection(patterns: option?.patterns, label: option?.name, auto: false)
        case .custom:
            return DeviceTocSelection(patterns: customPatterns, label: bookDockText("自定义规则"), auto: false)
        }
    }

    private func encodeServerPatterns(_ patterns: [DeviceTocPattern]) -> ServiceJSON {
        let items: [ServiceJSON] = patterns.map { pattern in
            var item: [String: ServiceJSON] = [
                "level": .number(Double(pattern.level)),
                "regex": .string(pattern.regex),
                "enabled": .boolean(pattern.enabled),
            ]
            if let rep = pattern.replacement, !rep.isEmpty {
                item["replacement"] = .string(rep)
            } else {
                item["replacement"] = .null
            }
            return .object(item)
        }
        return .array(items)
    }

    private func buildServerFields() -> [String: ServiceJSON] {
        switch mode {
        case .auto:
            return ["tocRuleId": .null]
        case .rule(let id):
            return ["tocRuleId": .string(id)]
        case .custom:
            return ["customPatterns": encodeServerPatterns(customPatterns)]
        }
    }

    private func parseServerPreview(_ json: ServiceJSON) -> (chapters: [TocRulePreviewChapter], total: Int, currentTotal: Int, fallback: Bool) {
        guard case .object(let obj) = json else { return ([], 0, 0, false) }
        var total = 0
        if case .number(let count)? = obj["totalChapters"] {
            total = Int(count)
        }
        var currentTotal = 0
        if case .number(let current)? = obj["currentTotalChapters"] {
            currentTotal = Int(current)
        }
        var fallback = false
        if case .boolean(let flag)? = obj["fallback"] {
            fallback = flag
        }
        guard case .array(let items)? = obj["chapters"] else {
            return ([], total, currentTotal, fallback)
        }
        let chapters: [TocRulePreviewChapter] = items.enumerated().compactMap { idx, entry in
            guard case .object(let fields) = entry,
                  case .string(let title)? = fields["title"] else { return nil }
            let level: Int
            if case .number(let rawLevel)? = fields["level"] {
                level = Int(rawLevel)
            } else {
                level = 1
            }
            let wordCount: Int?
            if case .number(let rawWords)? = fields["wordCount"] {
                wordCount = Int(rawWords)
            } else {
                wordCount = nil
            }
            return TocRulePreviewChapter(id: idx, title: title, level: level, wordCount: wordCount)
        }
        return (chapters, total > 0 ? total : chapters.count, currentTotal, fallback)
    }
}

#Preview("TXT Re-TOC") {
    let model = AppModel()
    BookTocRebuildSheet(
        model: model,
        book: .server(
            ServerBook(
                id: "preview-txt",
                title: "凡人修仙传",
                format: "txt",
                revisionId: "rev-1",
                size: 1_234_567
            ),
            downloaded: false
        ),
        previewRules: [
            BookTocRebuildSheet.RuleOption(id: "r1", name: "第X章（常见网文）", patterns: []),
            BookTocRebuildSheet.RuleOption(id: "r2", name: "卷 + 章双层目录", patterns: []),
        ],
        previewChapters: [
            TocRulePreviewChapter(id: 0, title: "第一卷 七玄风云", level: 1, wordCount: 48200),
            TocRulePreviewChapter(id: 1, title: "第一章 山边小村", level: 2, wordCount: 3120),
            TocRulePreviewChapter(id: 2, title: "第二章 青牛镇", level: 2, wordCount: 2890),
            TocRulePreviewChapter(id: 3, title: "第二卷 初入修仙界", level: 1, wordCount: 62400),
        ],
        previewCurrentTotalChapters: 12,
        onApplied: {}
    )
}
