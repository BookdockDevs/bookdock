import SwiftUI

struct ReaderBookReplacementsContext {
    let bookID: String
    let rules: [ReaderReplacementRule]
    let chapters: [ReaderControls.Chapter]
    let matchCounts: [String: Int]
    var readerReady = true
    let canEditBookRules: Bool
    let canPublishToInstance: Bool
    let onToggleOverride: (ReaderReplacementRule, Bool?) async throws -> Void
    let onToggleBookRule: (ReaderReplacementRule, Bool) async throws -> Void
    let onSaveRule: (ReplacementRuleDraft) async throws -> Void
    let onDeleteRule: (ReaderReplacementRule) async throws -> Void
    let onJumpToPoint: (String, Int?, String?) -> Void
    let onAppearLoadCounts: () async -> Void

    var effectiveCount: Int {
        rules.filter { rule in
            rule.isEffectivelyEnabled && (rule.matchType != "point" || rule.locationAvailable != false)
        }.count
    }
}

struct ReaderBookReplacementsView: View {
    let bookID: String
    let rules: [ReaderReplacementRule]
    let chapters: [ReaderControls.Chapter]
    let matchCounts: [String: Int]
    var readerReady = true
    let canEditBookRules: Bool
    let canPublishToInstance: Bool
    let onToggleOverride: (ReaderReplacementRule, Bool?) async throws -> Void
    let onToggleBookRule: (ReaderReplacementRule, Bool) async throws -> Void
    let onSaveRule: (ReplacementRuleDraft) async throws -> Void
    let onDeleteRule: (ReaderReplacementRule) async throws -> Void
    let onJumpToPoint: (String, Int?, String?) -> Void
    let onAppearLoadCounts: () async -> Void

    @State private var busy = false
    @State private var creatingNew = false
    @State private var editingRule: ReaderReplacementRule?
    @State private var pendingDelete: ReaderReplacementRule?
    @State private var errorMessage: String?

    private var chapterIndexByHref: [String: Int] {
        var map: [String: Int] = [:]
        for (index, chapter) in chapters.enumerated() where map[chapter.href] == nil {
            map[chapter.href] = index
        }
        return map
    }

    private func chapterTitle(for href: String?) -> String? {
        guard let href, !href.isEmpty else { return nil }
        return chapters.first(where: { $0.href == href })?.title
    }

    private var bookRules: [ReaderReplacementRule] {
        rules.filter { $0.matchType == "pattern" && $0.bookId != nil }
            .sorted { ($0.createdAt ?? 0) > ($1.createdAt ?? 0) }
    }

    private var pointRules: [ReaderReplacementRule] {
        let indexMap = chapterIndexByHref
        return rules
            .filter { $0.matchType == "point" }
            .sorted { lhs, rhs in
                let leftIdx = lhs.spineHref.flatMap { indexMap[$0] } ?? Int.max
                let rightIdx = rhs.spineHref.flatMap { indexMap[$0] } ?? Int.max
                if leftIdx != rightIdx { return leftIdx < rightIdx }
                return (lhs.createdAt ?? 0) < (rhs.createdAt ?? 0)
            }
    }

    private var globalRules: [ReaderReplacementRule] {
        rules.filter { $0.matchType == "pattern" && $0.bookId == nil }
            .sorted { ($0.createdAt ?? 0) > ($1.createdAt ?? 0) }
    }

    private var existingGroups: [String] {
        Array(Set(globalRules.compactMap { $0.group?.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }))
            .sorted { $0.localizedCompare($1) == .orderedAscending }
    }

    private var effectiveCount: Int {
        rules.filter { rule in
            rule.isEffectivelyEnabled && (rule.matchType != "point" || rule.locationAvailable != false)
        }.count
    }

    private var countSignature: String {
        rules
            .filter { $0.matchType == "pattern" && !($0.pattern?.isEmpty ?? true) }
            .map { "\($0.id)|\($0.pattern ?? "")|\($0.isRegex)|\($0.applyTo)" }
            .sorted()
            .joined(separator: "\n")
    }

    var body: some View {
        List {
            if rules.isEmpty {
                ContentUnavailableView {
                    Label(bookDockText("暂无替换规则"), systemImage: "arrow.left.arrow.right")
                } description: {
                    Text(bookDockText("阅读时选中正文，用工具栏的「替换」即可创建"))
                }
            } else {
                if !bookRules.isEmpty {
                    Section(bookDockText("本书规则")) {
                        ForEach(bookRules) { rule in
                            bookRuleRow(rule)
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

                if !pointRules.isEmpty {
                    Section(bookDockText("定点替换")) {
                        ForEach(pointRules) { rule in
                            pointRuleRow(rule)
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                HStack(spacing: 6) {
                    Text(bookDockText("文本替换"))
                        .font(.headline)
                    if effectiveCount > 0 {
                        Text("\(effectiveCount)")
                            .font(.caption2.weight(.medium).monospacedDigit())
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color(.tertiarySystemFill), in: Capsule())
                    }
                }
            }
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
        .task(id: readerReady ? countSignature : nil) {
            guard readerReady else { return }
            await onAppearLoadCounts()
        }
        .sheet(isPresented: $creatingNew) {
            ReplacementRuleEditorSheet(
                initial: nil,
                bookID: bookID,
                existingGroups: existingGroups,
                canPublishToInstance: canPublishToInstance,
                onDismiss: { creatingNew = false },
                onSave: { draft in
                    try await onSaveRule(draft)
                }
            )
        }
        .sheet(item: $editingRule) { rule in
            ReplacementRuleEditorSheet(
                initial: rule,
                bookID: rule.deviceBookAccount == nil ? bookID : nil,
                existingGroups: existingGroups,
                canPublishToInstance: canPublishToInstance && (rule.deviceBookAccount != nil || rule.mine != nil),
                onDismiss: { editingRule = nil },
                onSave: { draft in
                    try await onSaveRule(draft)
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
                    runBusy { try await onDeleteRule(target) }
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
        let effective = rule.isEffectivelyEnabled
        let count = effective ? matchCounts[rule.id] : nil
        let title = trimmedName(for: rule)
        return HStack(spacing: 12) {
            Button {
                guard canEditBookRules else { return }
                editingRule = rule
            } label: {
                VStack(alignment: .leading, spacing: 5) {
                    if let title {
                        HStack(spacing: 6) {
                            Text(title)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            if let count {
                                matchCountBadge(count)
                                    .fixedSize()
                            }
                        }
                        ReplacementRuleMatchPreview(
                            original: rule.pattern ?? "",
                            replacement: rule.replacement,
                            effective: effective,
                            monospaced: true,
                            prominent: false
                        )
                    } else {
                        ReplacementRuleMatchPreview(
                            original: rule.pattern ?? "",
                            replacement: rule.replacement,
                            effective: effective,
                            monospaced: true,
                            prominent: true
                        )
                        if let count {
                            matchCountBadge(count)
                        }
                    }
                }
                .opacity(effective ? 1 : 0.55)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Toggle("", isOn: Binding(
                get: { effective },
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
        let unresolved = rule.locationAvailable == false
        let effective = rule.enabled && !unresolved
        let chapter = chapterTitle(for: rule.spineHref)
        return HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 6) {
                Button {
                    guard canEditBookRules else { return }
                    editingRule = rule
                } label: {
                    ReplacementRuleMatchPreview(
                        original: rule.originalText ?? "",
                        replacement: rule.replacement,
                        effective: effective,
                        monospaced: false,
                        prominent: true
                    )
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                if chapter != nil || unresolved {
                    HStack(spacing: 6) {
                        if let chapter, let href = rule.spineHref, !href.isEmpty, !unresolved {
                            Button {
                                onJumpToPoint(href, rule.textOffset, rule.replacement)
                            } label: {
                                HStack(spacing: 3) {
                                    Text(chapter)
                                        .lineLimit(1)
                                    Image(systemName: "arrow.up.right")
                                        .font(.system(size: 9, weight: .semibold))
                                }
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 3)
                                .background(Color(.tertiarySystemFill), in: Capsule())
                            }
                            .buttonStyle(.plain)
                        } else if let chapter {
                            ReplacementRuleBadge(chapter)
                        }

                        if unresolved {
                            ReplacementRuleBadge(bookDockText("失效"), tone: .danger)
                        }
                    }
                }
            }
            .opacity(effective ? 1 : 0.55)
            .frame(maxWidth: .infinity, alignment: .leading)

            Toggle("", isOn: Binding(
                get: { effective },
                set: { next in runBusy { try await onToggleBookRule(rule, next) } }
            ))
            .labelsHidden()
            .tint(nil as Color?)
            .disabled(!canEditBookRules || unresolved || busy)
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
        let effective = rule.isEffectivelyEnabled
        let isMine = rule.mine != false
        let isShared = rule.availability == "instance" || !isMine
        let count = effective ? matchCounts[rule.id] : nil
        let title = trimmedName(for: rule)
        return HStack(spacing: 12) {
            Button {
                guard canEditBookRules && isMine else { return }
                editingRule = rule
            } label: {
                VStack(alignment: .leading, spacing: 5) {
                    if let title {
                        HStack(spacing: 6) {
                            Text(title)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            globalRuleBadges(rule: rule, count: count, isShared: isShared)
                                .fixedSize()
                        }
                        ReplacementRuleMatchPreview(
                            original: rule.pattern ?? "",
                            replacement: rule.replacement,
                            effective: effective,
                            monospaced: true,
                            prominent: false
                        )
                    } else {
                        ReplacementRuleMatchPreview(
                            original: rule.pattern ?? "",
                            replacement: rule.replacement,
                            effective: effective,
                            monospaced: true,
                            prominent: true
                        )
                        globalRuleBadges(rule: rule, count: count, isShared: isShared)
                    }
                }
                .opacity(effective ? 1 : 0.55)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Toggle("", isOn: Binding(
                get: { effective },
                set: { next in
                    runBusy {
                        try await onToggleOverride(rule, rule.nextOverrideValue(for: next))
                    }
                }
            ))
            .labelsHidden()
            .tint(nil as Color?)
            .disabled(busy)
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if canEditBookRules && isMine {
                Button(bookDockText("删除"), role: .destructive) {
                    pendingDelete = rule
                }
            }
        }
    }

    private func globalRuleBadges(rule: ReaderReplacementRule, count: Int?, isShared: Bool) -> some View {
        HStack(spacing: 5) {
            overrideStatusBadge(for: rule)
            if let count {
                matchCountBadge(count)
            }
            if isShared {
                ReplacementRuleBadge(bookDockText("实例共享"))
            }
        }
    }

    private func overrideStatusBadge(for rule: ReaderReplacementRule) -> some View {
        let effective = rule.isEffectivelyEnabled
        let hasOverride = rule.hasOverride == true
        let label: String
        if hasOverride {
            label = effective ? bookDockText("本书开") : bookDockText("本书关")
        } else {
            label = effective ? bookDockText("全局开") : bookDockText("全局关")
        }
        return ReplacementRuleBadge(label, tone: (hasOverride && effective) ? .emphasis : .neutral)
    }

    private func matchCountBadge(_ count: Int) -> some View {
        Text(String(format: bookDockText("%lld 处"), count))
            .font(.caption2.weight(count > 0 ? .medium : .regular).monospacedDigit())
            .foregroundStyle(count > 0 ? .secondary : .tertiary)
            .padding(.horizontal, count > 0 ? 6 : 2)
            .padding(.vertical, 2)
            .background(
                count > 0 ? Color(.tertiarySystemFill) : Color.clear,
                in: Capsule()
            )
    }

    private func trimmedName(for rule: ReaderReplacementRule) -> String? {
        guard let name = rule.name?.trimmingCharacters(in: .whitespacesAndNewlines), !name.isEmpty else {
            return nil
        }
        return name
    }

    private func displayTitle(for rule: ReaderReplacementRule) -> String {
        trimmedName(for: rule) ?? rule.pattern ?? rule.originalText ?? ""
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
                    id: "b2",
                    matchType: "pattern",
                    pattern: "广告水印",
                    replacement: nil,
                    isRegex: false,
                    applyTo: "content",
                    enabled: true,
                    effectiveEnabled: true,
                    bookId: "book-1"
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
                    id: "p2",
                    matchType: "point",
                    replacement: nil,
                    isRegex: false,
                    applyTo: "content",
                    enabled: true,
                    effectiveEnabled: true,
                    spineHref: "chapter2.xhtml",
                    textOffset: 80,
                    originalText: "多余插句",
                    bookId: "book-1",
                    locationAvailable: false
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
                    name: "直角引号",
                    hasOverride: true
                ),
            ],
            chapters: [
                ReaderControls.Chapter(title: "第一章 科学边界", href: "chapter1.xhtml", depth: 0),
                ReaderControls.Chapter(title: "第二章 台球", href: "chapter2.xhtml", depth: 0),
            ],
            matchCounts: ["b1": 12, "b2": 0],
            canEditBookRules: true,
            canPublishToInstance: true,
            onToggleOverride: { _, _ in },
            onToggleBookRule: { _, _ in },
            onSaveRule: { _ in },
            onDeleteRule: { _ in },
            onJumpToPoint: { _, _, _ in },
            onAppearLoadCounts: {}
        )
    }
}
