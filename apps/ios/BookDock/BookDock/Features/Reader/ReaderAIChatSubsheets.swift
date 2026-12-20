import SwiftUI

struct ReaderAIToolMeta: Identifiable {
    let id: String
    let title: String
    let detail: String
}

struct ReaderAIHistorySheet: View {
    let conversations: [ReaderAIConversation]
    let activeID: String?
    let onSelect: (ReaderAIConversation) -> Void
    let onRename: (ReaderAIConversation) -> Void
    let onDelete: (ReaderAIConversation) -> Void
    let onNew: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                if conversations.isEmpty {
                    ContentUnavailableView(bookDockText("暂无历史对话"), systemImage: "bubble.left.and.bubble.right")
                } else {
                    List {
                        ForEach(conversations) { item in
                            Button {
                                onSelect(item)
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(title(for: item))
                                            .font(.body)
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                        if let subtitle = subtitle(for: item) {
                                            Text(subtitle)
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                        }
                                    }
                                    Spacer()
                                    if item.id == activeID {
                                        Image(systemName: "checkmark")
                                            .foregroundStyle(Color.primary)
                                    }
                                }
                            }
                            .swipeActions(edge: .trailing) {
                                Button(bookDockText("删除"), role: .destructive) {
                                    onDelete(item)
                                }
                                .tint(.red)
                                Button(bookDockText("重命名")) {
                                    onRename(item)
                                }
                                .tint(.secondary)
                            }
                            .contextMenu {
                                Button {
                                    onRename(item)
                                } label: {
                                    Label(bookDockText("重命名"), systemImage: "pencil")
                                }
                                Button(role: .destructive) {
                                    onDelete(item)
                                } label: {
                                    Label(bookDockText("删除"), systemImage: "trash")
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle(bookDockText("历史对话"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(bookDockText("关闭")) { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(action: onNew) {
                        Image(systemName: "square.and.pencil")
                    }
                    .accessibilityLabel(bookDockText("新建对话"))
                }
            }
        }
        .presentationDetents([.medium, .large])
        .tint(.primary)
    }

    private func title(for item: ReaderAIConversation) -> String {
        if let title = item.title?.trimmingCharacters(in: .whitespacesAndNewlines), !title.isEmpty {
            return title
        }
        if let first = item.messages.first(where: { $0.role == .user })?.content.trimmingCharacters(in: .whitespacesAndNewlines),
           !first.isEmpty {
            return String(first.prefix(32))
        }
        return bookDockText("新对话")
    }

    private func subtitle(for item: ReaderAIConversation) -> String? {
        var parts: [String] = []
        if let model = item.modelName, !model.isEmpty { parts.append(model) }
        if let updatedAt = item.updatedAt {
            let date = Date(timeIntervalSince1970: TimeInterval(updatedAt) / 1000)
            parts.append(date.formatted(date: .abbreviated, time: .shortened))
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }
}

struct ReaderAIChapterPickerSheet: View {
    let chapters: [ReaderControls.Chapter]
    @Binding var selectedIndices: [Int]
    let currentChapterIndex: Int?
    let showsFutureWarning: Bool
    @Environment(\.dismiss) private var dismiss
    @State private var collapsedParents: Set<Int> = []

    private var hasFutureSelection: Bool {
        guard showsFutureWarning, let currentChapterIndex else { return false }
        return selectedIndices.contains { $0 > currentChapterIndex }
    }

    private func hasChildren(at index: Int) -> Bool {
        guard index + 1 < chapters.count else { return false }
        return chapters[index + 1].depth > chapters[index].depth
    }

    private func isHidden(at index: Int) -> Bool {
        guard chapters[index].depth > 0 else { return false }
        var depth = chapters[index].depth
        for candidate in stride(from: index - 1, through: 0, by: -1) {
            if chapters[candidate].depth < depth {
                if collapsedParents.contains(candidate) { return true }
                depth = chapters[candidate].depth
                if depth == 0 { break }
            }
        }
        return false
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                List {
                    ForEach(Array(chapters.enumerated()), id: \.offset) { index, chapter in
                        if !isHidden(at: index) {
                            let selected = selectedIndices.contains(index)
                            HStack(spacing: 8) {
                                if hasChildren(at: index) {
                                    Button {
                                        if collapsedParents.contains(index) { collapsedParents.remove(index) }
                                        else { collapsedParents.insert(index) }
                                    } label: {
                                        Image(systemName: collapsedParents.contains(index) ? "chevron.right" : "chevron.down")
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(.secondary)
                                            .frame(width: 24, height: 24)
                                            .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)
                                } else {
                                    Spacer().frame(width: 24)
                                }

                                Button {
                                    if selected {
                                        selectedIndices.removeAll { $0 == index }
                                    } else {
                                        selectedIndices.append(index)
                                        selectedIndices.sort()
                                    }
                                } label: {
                                    HStack {
                                        Text(chapter.title)
                                            .font(.subheadline)
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                        Spacer()
                                        if selected {
                                            Image(systemName: "checkmark")
                                                .foregroundStyle(Color.primary)
                                        }
                                    }
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.leading, CGFloat(min(chapter.depth, 4)) * 14)
                        }
                    }
                }
                .listStyle(.plain)

                if hasFutureSelection {
                    Text(bookDockText("已选择当前阅读位置之后的章节"))
                        .font(.caption)
                        .foregroundStyle(.orange)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(Color.orange.opacity(0.08))
                }
            }
            .navigationTitle(bookDockText("引用章节"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    if !selectedIndices.isEmpty {
                        Button(bookDockText("清空")) { selectedIndices.removeAll() }
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .tint(.primary)
    }
}

struct ReaderAIToolsSheet: View {
    let tools: [ReaderAIToolMeta]
    @Binding var enabledTools: [String]
    var onChanged: (() -> Void)? = nil
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                ForEach(tools) { tool in
                    Toggle(isOn: Binding(
                        get: { enabledTools.contains(tool.id) },
                        set: { enabled in
                            if enabled {
                                if !enabledTools.contains(tool.id) { enabledTools.append(tool.id) }
                            } else {
                                enabledTools.removeAll { $0 == tool.id }
                            }
                            onChanged?()
                        }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(tool.title)
                                .font(.body)
                            Text(tool.detail)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tint(nil as Color?)
                }
            }
            .navigationTitle(bookDockText("阅读工具"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) { dismiss() }
                }
            }
        }
        .presentationDetents([.medium])
        .tint(.primary)
    }
}

struct ReaderAIExportSheet: View {
    let text: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                Text(text)
                    .font(.footnote.monospaced())
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding()
            }
            .navigationTitle(bookDockText("导出对话"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(bookDockText("关闭")) { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    ShareLink(item: text) {
                        Image(systemName: "square.and.arrow.up")
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .tint(.primary)
    }
}

struct ReaderAIModeManagerSheet: View {
    @State var modes: [InstanceAIMode]
    let selectedModeID: String
    let onSave: ([InstanceAIMode], InstanceAIMode?, Bool) async throws -> [InstanceAIMode]
    @Environment(\.dismiss) private var dismiss
    @State private var editing: Draft?
    @State private var saving = false
    @State private var errorMessage: String?

    private struct Draft: Identifiable {
        let id: String
        var name: String
        var prompt: String
        let builtIn: Bool
        let isNew: Bool
    }

    var body: some View {
        NavigationStack {
            List {
                if let errorMessage {
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
                }

                ForEach(modes) { mode in
                    Button {
                        editing = Draft(
                            id: mode.id,
                            name: mode.name,
                            prompt: mode.prompt,
                            builtIn: mode.builtIn,
                            isNew: false
                        )
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                HStack(spacing: 6) {
                                    Text(mode.name)
                                        .foregroundStyle(.primary)
                                    if mode.builtIn {
                                        Text(bookDockText("内置"))
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                                Text(mode.prompt)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                            }
                            Spacer()
                            if mode.id == selectedModeID {
                                Image(systemName: "checkmark")
                                    .foregroundStyle(Color.primary)
                            }
                        }
                    }
                    .swipeActions(edge: .trailing) {
                        if !mode.builtIn {
                            Button(bookDockText("删除"), role: .destructive) {
                                deleteMode(mode)
                            }
                        }
                    }
                }
            }
            .navigationTitle(bookDockText("管理模式"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(bookDockText("完成")) { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        editing = Draft(id: "mode-\(UUID().uuidString.prefix(8))", name: "", prompt: "", builtIn: false, isNew: true)
                    } label: {
                        Image(systemName: "plus")
                    }
                    .accessibilityLabel(bookDockText("新建模式"))
                    .disabled(saving)
                }
            }
            .sheet(item: $editing) { draft in
                modeEditor(draft)
            }
        }
        .presentationDetents([.medium, .large])
        .tint(.primary)
    }

    private func modeEditor(_ initial: Draft) -> some View {
        ReaderAIModeEditorSheet(
            initialID: initial.id,
            initialName: initial.name,
            initialPrompt: initial.prompt,
            builtIn: initial.builtIn,
            isNew: initial.isNew,
            onSave: { name, prompt in
                saveMode(id: initial.id, name: name, prompt: prompt, builtIn: initial.builtIn, isNew: initial.isNew)
            },
            onResetDefault: initial.builtIn ? {
                resetDefaultMode()
            } : nil
        )
    }

    private func saveMode(id: String, name: String, prompt: String, builtIn: Bool, isNew: Bool) {
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedPrompt = prompt.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedName.isEmpty, !trimmedPrompt.isEmpty else { return }
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            var nextCustom = modes.filter { !$0.builtIn }
            var nextDefault: InstanceAIMode?
            if builtIn {
                nextDefault = InstanceAIMode(id: "assistant", name: trimmedName, prompt: trimmedPrompt, builtIn: true)
            } else if isNew {
                nextCustom.append(InstanceAIMode(id: id, name: trimmedName, prompt: trimmedPrompt, builtIn: false))
            } else if let idx = nextCustom.firstIndex(where: { $0.id == id }) {
                nextCustom[idx] = InstanceAIMode(id: id, name: trimmedName, prompt: trimmedPrompt, builtIn: false)
            }
            do {
                modes = try await onSave(nextCustom, nextDefault, false)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    private func resetDefaultMode() {
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                modes = try await onSave(modes.filter { !$0.builtIn }, nil, true)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    private func deleteMode(_ mode: InstanceAIMode) {
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            let remaining = modes.filter { !$0.builtIn && $0.id != mode.id }
            do {
                modes = try await onSave(remaining, nil, false)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }
}

struct ReaderAIModeEditorSheet: View {
    let initialID: String
    @State var name: String
    @State var prompt: String
    let builtIn: Bool
    let isNew: Bool
    let onSave: (String, String) -> Void
    let onResetDefault: (() -> Void)?
    @Environment(\.dismiss) private var dismiss

    init(initialID: String, initialName: String, initialPrompt: String, builtIn: Bool, isNew: Bool,
         onSave: @escaping (String, String) -> Void, onResetDefault: (() -> Void)? = nil) {
        self.initialID = initialID
        _name = State(initialValue: initialName)
        _prompt = State(initialValue: initialPrompt)
        self.builtIn = builtIn
        self.isNew = isNew
        self.onSave = onSave
        self.onResetDefault = onResetDefault
    }

    private var canSave: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
        !prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(bookDockText("名称")) {
                    TextField(bookDockText("输入模式名称"), text: $name)
                }
                Section(bookDockText("模式提示词")) {
                    TextEditor(text: $prompt)
                        .frame(minHeight: 160)
                }
                if let onResetDefault {
                    Section {
                        Button(bookDockText("恢复默认"), role: .destructive) {
                            onResetDefault()
                            dismiss()
                        }
                    }
                }
            }
            .navigationTitle(isNew ? bookDockText("新建模式") : bookDockText("编辑模式"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) {
                        onSave(name, prompt)
                        dismiss()
                    }
                    .disabled(!canSave)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .tint(.primary)
    }
}

struct ReaderAIModelPickerSheet: View {
    let options: [ReaderAIOption]
    let selectedDestination: ReaderAIDestination?
    let onSelect: (ReaderAIOption) -> Void
    @Environment(\.dismiss) private var dismiss

    private var groupedOptions: [(connection: String, items: [ReaderAIOption])] {
        var order: [String] = []
        var map: [String: [ReaderAIOption]] = [:]
        for option in options {
            let key = option.connectionName.isEmpty ? bookDockText("AI 模型") : option.connectionName
            if map[key] == nil {
                order.append(key)
                map[key] = []
            }
            map[key]?.append(option)
        }
        return order.map { ($0, map[$0] ?? []) }
    }

    var body: some View {
        NavigationStack {
            List {
                ForEach(groupedOptions, id: \.connection) { group in
                    Section(group.connection) {
                        ForEach(group.items) { option in
                            Button {
                                onSelect(option)
                            } label: {
                                HStack(spacing: 12) {
                                    AIBrandIcon(
                                        name: option.name,
                                        modelID: option.modelID,
                                        provider: option.connectionName,
                                        size: 28
                                    )
                                    Text(option.name)
                                        .font(.body)
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    Spacer()
                                    if option.destination == selectedDestination {
                                        Image(systemName: "checkmark")
                                            .foregroundStyle(Color.primary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle(bookDockText("选择模型"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(bookDockText("关闭")) { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .tint(.primary)
    }
}
