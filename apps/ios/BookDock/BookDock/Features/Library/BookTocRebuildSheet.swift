import SwiftUI

struct BookTocRebuildSheet: View {
    private enum Mode: Hashable {
        case auto
        case rule(String)
        case custom
    }

    private struct RuleOption: Identifiable {
        let id: String
        let name: String
        let patterns: [DeviceTocPattern]
    }

    @Bindable var model: AppModel
    let book: LibraryBookItem
    let onApplied: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var rules: [RuleOption] = []
    @State private var mode: Mode = .auto
    @State private var customPatterns: [DeviceTocPattern] = [
        DeviceTocPattern(level: 1, regex: "", replacement: nil, enabled: true)
    ]
    @State private var showingCustomEditor = false
    @State private var previewChapters: [TocRulePreviewChapter] = []
    @State private var totalChapters = 0
    @State private var loadingRules = false
    @State private var previewing = false
    @State private var applying = false
    @State private var errorMessage: String?

    private var hasValidCustomPatterns: Bool {
        customPatterns.contains { !$0.regex.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    }

    private var canApply: Bool {
        if mode == .custom {
            return hasValidCustomPatterns && !previewing && !applying
        }
        return !previewing && !applying
    }

    var body: some View {
        NavigationStack {
            List {
                Section(bookDockText("分章方式")) {
                    ruleButton(
                        title: bookDockText("自动识别"),
                        selected: mode == .auto
                    ) {
                        mode = .auto
                        Task { await runPreview() }
                    }

                    if loadingRules && rules.isEmpty {
                        ProgressView()
                    } else {
                        ForEach(rules) { option in
                            ruleButton(
                                title: option.name,
                                selected: mode == .rule(option.id)
                            ) {
                                mode = .rule(option.id)
                                Task { await runPreview() }
                            }
                        }
                    }

                    Button {
                        showingCustomEditor = true
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(bookDockText("自定义规则"))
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
                                    .foregroundStyle(.primary)
                            } else {
                                Image(systemName: "chevron.right")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                        }
                    }
                }

                Section {
                    if previewing {
                        HStack {
                            Spacer()
                            ProgressView()
                            Spacer()
                        }
                    } else if previewChapters.isEmpty {
                        Text(bookDockText("点击规则或预览查看分章结果"))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    } else {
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
                    HStack {
                        Text(bookDockText("目录预览"))
                        Spacer()
                        if totalChapters > 0 {
                            Text(String(format: bookDockText("共 %lld 章"), totalChapters))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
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
            .navigationTitle(bookDockText("目录分章"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                        .disabled(applying)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(applying ? bookDockText("正在应用…") : bookDockText("应用")) {
                        Task { await applyRebuild() }
                    }
                    .disabled(!canApply)
                }
            }
        }
        .tint(.primary)
        .sheet(isPresented: $showingCustomEditor) {
            TocRuleEditorSheet(
                initialPatterns: customPatterns,
                allowBookCustomOnly: true,
                onTestPatterns: { patterns in
                    try await previewPatterns(patterns)
                },
                onSaveRule: { name, patterns, saveAsGlobal in
                    try await handleCustomSave(name: name, patterns: patterns, saveAsGlobal: saveAsGlobal)
                }
            )
        }
        .task {
            await loadRules()
            await runPreview()
        }
    }

    private func ruleButton(title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                Text(title)
                    .foregroundStyle(.primary)
                Spacer()
                if selected {
                    Image(systemName: "checkmark")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                }
            }
        }
    }

    private func loadRules() async {
        loadingRules = true
        defer { loadingRules = false }
        if book.isDevice {
            let local = (try? ReadingRules.deviceRules().toc) ?? []
            rules = local.filter(\.enabled).map { RuleOption(id: $0.id, name: $0.name, patterns: $0.patterns) }
        } else if let server = model.server {
            let remote = (try? await server.tocRules()) ?? []
            rules = remote.filter(\.enabled).map { RuleOption(id: $0.id, name: $0.name, patterns: $0.patterns) }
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

    private func handleCustomSave(name: String?, patterns: [DeviceTocPattern], saveAsGlobal: Bool) async throws {
        if saveAsGlobal, let name, !name.isEmpty {
            var createdID: String?
            if book.isDevice {
                let newRule = DeviceTocRule(name: name, enabled: true, patterns: patterns)
                try ReadingRules.editDeviceRules { $0.toc.append(newRule) }
                createdID = newRule.id
            } else if let server = model.server {
                let body: [String: ServiceJSON] = [
                    "name": .string(name),
                    "patterns": encodeServerPatterns(patterns),
                ]
                let created = try await server.editReadingRule(.toc, method: "POST", fields: body)
                if case .object(let obj) = created, case .string(let id)? = obj["id"] {
                    createdID = id
                }
            }
            await loadRules()
            if let createdID, rules.contains(where: { $0.id == createdID }) {
                mode = .rule(createdID)
            } else {
                customPatterns = patterns
                mode = .custom
            }
        } else {
            customPatterns = patterns
            mode = .custom
        }
        await runPreview()
    }

    private func runPreview() async {
        errorMessage = nil
        if mode == .custom && !hasValidCustomPatterns {
            return
        }
        previewing = true
        defer { previewing = false }
        do {
            if let deviceBook = book.deviceBook {
                let selection = buildDeviceSelection()
                let chapters = try await ReadingRules.deviceToc(bookID: deviceBook.id, selection: selection, apply: false)
                totalChapters = chapters.count
                previewChapters = chapters.enumerated().map { idx, ch in
                    TocRulePreviewChapter(id: idx, title: ch.title, level: ch.level, wordCount: ch.wordCount)
                }
            } else if let serverBook = book.serverBook, let server = model.server {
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
                let parsed = parseServerPreview(response)
                previewChapters = parsed.chapters
                totalChapters = parsed.total
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func applyRebuild() async {
        errorMessage = nil
        if mode == .custom && !hasValidCustomPatterns {
            return
        }
        applying = true
        defer { applying = false }
        do {
            if let deviceBook = book.deviceBook {
                let selection = buildDeviceSelection()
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
            }
            onApplied()
            dismiss()
        } catch {
            errorMessage = error.localizedDescription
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

    private func parseServerPreview(_ json: ServiceJSON) -> (chapters: [TocRulePreviewChapter], total: Int) {
        guard case .object(let obj) = json else { return ([], 0) }
        var total = 0
        if case .number(let count)? = obj["totalChapters"] {
            total = Int(count)
        }
        guard case .array(let items)? = obj["chapters"] else {
            return ([], total)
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
        return (chapters, total > 0 ? total : chapters.count)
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
        onApplied: {}
    )
}
