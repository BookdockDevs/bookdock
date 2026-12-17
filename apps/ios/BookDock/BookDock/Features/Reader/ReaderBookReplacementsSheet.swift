import SwiftUI

struct ReaderBookReplacementsContext {
    let bookID: String
    let rules: [ReaderReplacementRule]
    let canEditBookRules: Bool
    let onToggleOverride: (ReaderReplacementRule, Bool) async throws -> Void
    let onToggleBookRule: (ReaderReplacementRule, Bool) async throws -> Void
    let onSaveBookRule: (ReaderReplacementRule, Bool) async throws -> Void
    let onDeleteBookRule: (ReaderReplacementRule) async throws -> Void
    let onJumpToPoint: (String) -> Void

    var effectiveCount: Int {
        rules.filter { rule in
            (rule.effectiveEnabled ?? rule.enabled) && (rule.matchType != "point" || rule.locationAvailable != false)
        }.count
    }
}

struct ReaderBookReplacementsView: View {
    let bookID: String
    let rules: [ReaderReplacementRule]
    let canEditBookRules: Bool
    let onToggleOverride: (ReaderReplacementRule, Bool) async throws -> Void
    let onToggleBookRule: (ReaderReplacementRule, Bool) async throws -> Void
    let onSaveBookRule: (ReaderReplacementRule, Bool) async throws -> Void
    let onDeleteBookRule: (ReaderReplacementRule) async throws -> Void
    let onJumpToPoint: (String) -> Void

    @State private var busy = false
    @State private var creatingNew = false
    @State private var editingRule: ReaderReplacementRule?
    @State private var pendingDelete: ReaderReplacementRule?
    @State private var errorMessage: String?

    private var bookRules: [ReaderReplacementRule] {
        rules.filter { $0.matchType == "pattern" && $0.bookId != nil }
    }

    private var pointRules: [ReaderReplacementRule] {
        rules.filter { $0.matchType == "point" }
    }

    private var globalRules: [ReaderReplacementRule] {
        rules.filter { $0.matchType == "pattern" && $0.bookId == nil }
    }

    var body: some View {
        List {
            if rules.isEmpty {
                ContentUnavailableView(
                    bookDockText("暂无替换规则"),
                    systemImage: "arrow.left.arrow.right"
                )
            } else {
                if !bookRules.isEmpty {
                    Section(bookDockText("本书规则")) {
                        ForEach(bookRules) { rule in
                            bookRuleRow(rule)
                        }
                    }
                }

                if !pointRules.isEmpty {
                    Section(bookDockText("定点替换")) {
                        ForEach(pointRules) { rule in
                            pointRuleRow(rule)
                        }
                    }
                }

                if !globalRules.isEmpty {
                    Section(bookDockText("全局规则")) {
                        ForEach(globalRules) { rule in
                            globalRuleRow(rule)
                        }
                    }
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
                if canEditBookRules {
                    Button {
                        creatingNew = true
                    } label: {
                        Image(systemName: "plus")
                    }
                    .tint(.primary)
                    .disabled(busy)
                    .accessibilityLabel(bookDockText("新建规则"))
                }
            }
        }
        .sheet(isPresented: $creatingNew) {
            ReplacementRuleEditorSheet(
                initial: nil,
                bookID: bookID,
                onDismiss: { creatingNew = false },
                onSave: { draft in
                    try await onSaveBookRule(draft, true)
                }
            )
        }
        .sheet(item: $editingRule) { rule in
            ReplacementRuleEditorSheet(
                initial: rule,
                bookID: bookID,
                onDismiss: { editingRule = nil },
                onSave: { draft in
                    try await onSaveBookRule(draft, false)
                }
            )
        }
        .confirmationDialog(
            bookDockText("删除替换规则？"),
            isPresented: Binding(get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }),
            titleVisibility: .visible
        ) {
            if let target = pendingDelete {
                Button(bookDockText("删除"), role: .destructive) {
                    pendingDelete = nil
                    runBusy { try await onDeleteBookRule(target) }
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                pendingDelete = nil
            }
        } message: {
            if let target = pendingDelete {
                Text(displayTitle(for: target))
            }
        }
        .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button(bookDockText("好"), role: .cancel) {
                errorMessage = nil
            }
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private func bookRuleRow(_ rule: ReaderReplacementRule) -> some View {
        HStack(spacing: 12) {
            Button {
                guard canEditBookRules else { return }
                editingRule = rule
            } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(displayTitle(for: rule))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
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
                get: { rule.effectiveEnabled ?? rule.enabled },
                set: { next in runBusy { try await onToggleBookRule(rule, next) } }
            ))
            .labelsHidden()
            .tint(nil as Color?)
            .disabled(!canEditBookRules || busy)
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if canEditBookRules {
                Button(bookDockText("删除"), role: .destructive) {
                    pendingDelete = rule
                }
            }
        }
    }

    private func pointRuleRow(_ rule: ReaderReplacementRule) -> some View {
        HStack(spacing: 12) {
            Button {
                if let href = rule.spineHref, !href.isEmpty {
                    onJumpToPoint(href)
                }
            } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(rule.originalText ?? "")
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    let target = rule.replacement ?? ""
                    Text(target.isEmpty ? bookDockText("删除匹配") : "→ \(target)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if rule.locationAvailable == false {
                Text(bookDockText("位置失效"))
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if canEditBookRules {
                Button(bookDockText("删除"), role: .destructive) {
                    pendingDelete = rule
                }
            }
        }
    }

    private func globalRuleRow(_ rule: ReaderReplacementRule) -> some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text(displayTitle(for: rule))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                Text(summaryText(for: rule))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Toggle("", isOn: Binding(
                get: { rule.effectiveEnabled ?? rule.enabled },
                set: { next in runBusy { try await onToggleOverride(rule, next) } }
            ))
            .labelsHidden()
            .tint(nil as Color?)
            .disabled(busy)
        }
    }

    private func displayTitle(for rule: ReaderReplacementRule) -> String {
        if let name = rule.name?.trimmingCharacters(in: .whitespacesAndNewlines), !name.isEmpty {
            return name
        }
        return rule.pattern ?? rule.originalText ?? ""
    }

    private func summaryText(for rule: ReaderReplacementRule) -> String {
        let from = rule.pattern ?? ""
        let to = rule.replacement ?? ""
        let arrow = to.isEmpty ? bookDockText("删除匹配") : "→ \(to)"
        return "\(from) \(arrow)"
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

#Preview("Book Replacements") {
    NavigationStack {
        ReaderBookReplacementsView(
        bookID: "book-1",
        rules: [
            ReaderReplacementRule(
                id: "b1",
                matchType: "pattern",
                pattern: "错别字",
                replacement: "正字",
                isRegex: false,
                applyTo: "content",
                enabled: true,
                effectiveEnabled: true,
                bookId: "book-1",
                name: "修正错字"
            ),
            ReaderReplacementRule(
                id: "p1",
                matchType: "point",
                replacement: "科学边界",
                isRegex: false,
                applyTo: "content",
                enabled: true,
                effectiveEnabled: true,
                spineHref: "chapter1.xhtml",
                textOffset: 120,
                originalText: "科学边介",
                bookId: "book-1",
                locationAvailable: true
            ),
            ReaderReplacementRule(
                id: "g1",
                matchType: "pattern",
                pattern: "“([^”]+)”",
                replacement: "「$1」",
                isRegex: true,
                applyTo: "content",
                enabled: true,
                effectiveEnabled: false,
                bookId: nil,
                name: "直角引号"
            ),
        ],
        canEditBookRules: true,
        onToggleOverride: { _, _ in },
        onToggleBookRule: { _, _ in },
        onSaveBookRule: { _, _ in },
        onDeleteBookRule: { _ in },
        onJumpToPoint: { _ in }
    )
    }
}

enum ReaderSelectionReplacementMode: String, CaseIterable, Identifiable {
    case point, book, global

    var id: String { rawValue }

    var label: String {
        switch self {
        case .point: return bookDockText("仅替换此处")
        case .book: return bookDockText("替换本书")
        case .global: return bookDockText("替换全局")
        }
    }
}

struct ReaderSelectionReplacementSheet: View {
    let selection: ReaderAnchor
    let canCreatePoint: Bool
    let onSave: (ReaderSelectionReplacementMode, String, String, Bool, String) async throws -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var mode: ReaderSelectionReplacementMode
    @State private var pattern: String
    @State private var replacement = ""
    @State private var isRegex = false
    @State private var applyTo = "content"
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        selection: ReaderAnchor,
        canCreatePoint: Bool,
        onSave: @escaping (ReaderSelectionReplacementMode, String, String, Bool, String) async throws -> Void
    ) {
        self.selection = selection
        self.canCreatePoint = canCreatePoint
        self.onSave = onSave
        _mode = State(initialValue: canCreatePoint ? .point : .book)
        _pattern = State(initialValue: selection.text ?? "")
    }

    private var availableModes: [ReaderSelectionReplacementMode] {
        canCreatePoint ? ReaderSelectionReplacementMode.allCases : [.book, .global]
    }

    private var canSave: Bool {
        if mode == .point {
            return !(selection.text ?? "").isEmpty && !saving
        }
        return !pattern.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !saving
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker(bookDockText("替换范围"), selection: $mode) {
                        ForEach(availableModes) { item in
                            Text(item.label).tag(item)
                        }
                    }
                }

                Section(bookDockText("匹配与替换")) {
                    if mode == .point {
                        LabeledContent(bookDockText("原文内容")) {
                            Text(selection.text ?? "")
                                .foregroundStyle(.secondary)
                                .lineLimit(3)
                        }
                    } else {
                        TextField(bookDockText("查找内容"), text: $pattern)
                            .font(.system(.subheadline, design: isRegex ? .monospaced : .default))
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }

                    TextField(bookDockText("替换为（留空表示删除）"), text: $replacement)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()

                    if mode != .point {
                        Toggle(bookDockText("使用正则表达式"), isOn: $isRegex)
                            .tint(nil as Color?)
                        Picker(bookDockText("作用范围"), selection: $applyTo) {
                            Text(bookDockText("正文")).tag("content")
                            Text(bookDockText("标题")).tag("title")
                            Text(bookDockText("正文和标题")).tag("both")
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
            .navigationTitle(bookDockText("新建替换规则"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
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
        let matchText = mode == .point ? (selection.text ?? "") : pattern.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !matchText.isEmpty else {
            errorMessage = bookDockText("请输入查找内容")
            return
        }
        if mode != .point && isRegex {
            do {
                _ = try NSRegularExpression(pattern: matchText)
            } catch {
                errorMessage = bookDockText("正则表达式无效")
                return
            }
        }
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                try await onSave(mode, matchText, replacement, isRegex, applyTo)
                dismiss()
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }
}

#Preview("Selection Replacement") {
    ReaderSelectionReplacementSheet(
        selection: ReaderAnchor(
            cfi: "epubcfi(/6/2!/4/2/1:0)",
            text: "科学边介",
            chapter: "第一章",
            spineHref: "chapter1.xhtml",
            textOffset: 42
        ),
        canCreatePoint: true,
        onSave: { _, _, _, _, _ in }
    )
}
