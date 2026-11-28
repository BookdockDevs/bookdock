import SwiftUI
import UIKit

struct ReaderAIChatPreviewSeed {
    var options: [ReaderAIOption]
    var selectedOption: ReaderAIOption?
    var commands: [ReaderAICommand]
    var conversations: [ReaderAIConversation]
    var activeConversation: ReaderAIConversation?
    var attachedSelection: ReaderAnchor?
    var includeChapter = false
}

struct ReaderAIChatSheet: View {
    private struct CommandChoiceItem: Identifiable {
        let id: String
        let command: ReaderAICommand
        let choice: ReaderAICommandChoice
    }

    let content: ReadingContent
    let server: BookDockServer?
    let initialSelection: ReaderAnchor?
    let onSend: @MainActor (String, String, ReaderAnchor?, Bool, ReaderAICommandChoice?, (InstanceAIJob) -> Void) async throws -> ReaderAIConversation
    private let previewSeed: ReaderAIChatPreviewSeed?

    @Environment(\.dismiss) private var dismiss
    @State private var options: [ReaderAIOption] = []
    @State private var selectedOption: ReaderAIOption?
    @State private var commands: [CommandChoiceItem] = []
    @State private var conversations: [ReaderAIConversation] = []
    @State private var activeConversation: ReaderAIConversation?
    @State private var attachedSelection: ReaderAnchor?
    @State private var includeChapter = false
    @State private var inputText = ""
    @State private var sending = false
    @State private var streamingText = ""
    @State private var errorMessage: String?
    @State private var showSettings = false

    init(
        content: ReadingContent,
        server: BookDockServer?,
        initialSelection: ReaderAnchor?,
        previewSeed: ReaderAIChatPreviewSeed? = nil,
        onSend: @escaping @MainActor (String, String, ReaderAnchor?, Bool, ReaderAICommandChoice?, (InstanceAIJob) -> Void) async throws -> ReaderAIConversation
    ) {
        self.content = content
        self.server = server
        self.initialSelection = initialSelection
        self.previewSeed = previewSeed
        self.onSend = onSend
        if let previewSeed {
            _options = State(initialValue: previewSeed.options)
            _selectedOption = State(initialValue: previewSeed.selectedOption ?? previewSeed.options.first)
            _commands = State(initialValue: previewSeed.commands.map {
                CommandChoiceItem(id: "preview:\($0.id)", command: $0, choice: .device($0.id))
            })
            _conversations = State(initialValue: previewSeed.conversations)
            _activeConversation = State(initialValue: previewSeed.activeConversation)
            _attachedSelection = State(initialValue: previewSeed.attachedSelection ?? initialSelection)
            _includeChapter = State(initialValue: previewSeed.includeChapter)
        } else {
            _attachedSelection = State(initialValue: initialSelection)
        }
    }

    private var isModelLocked: Bool {
        guard let activeConversation else { return false }
        return !activeConversation.messages.isEmpty || activeConversation.pending != nil
    }

    private var filteredCommands: [CommandChoiceItem] {
        let hasSelection = attachedSelection != nil
        return commands
            .filter { item in
                guard item.command.enabled else { return false }
                if hasSelection {
                    return item.command.scope == .selection || item.command.scope == .both
                }
                return item.command.scope == .reading || item.command.scope == .both
            }
            .sorted { ($0.command.order ?? 0) < ($1.command.order ?? 0) }
    }

    private var slashQuery: String? {
        guard inputText.hasPrefix("/") else { return nil }
        return String(inputText.dropFirst()).trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    private var slashCommands: [CommandChoiceItem] {
        guard let query = slashQuery else { return [] }
        let base = filteredCommands
        guard !query.isEmpty else { return base }
        return base.filter {
            $0.command.name.lowercased().contains(query) || $0.command.prompt.lowercased().contains(query)
        }
    }

    private var messages: [ReaderAIMessage] {
        activeConversation?.messages ?? []
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if options.isEmpty {
                    ContentUnavailableView {
                        Label(bookDockText("暂无可用 AI 模型"), systemImage: "sparkles")
                    } description: {
                        Text(bookDockText("请先添加本机直连供应商，或登录已配置 AI 的 BookDock 实例。"))
                    } actions: {
                        Button(bookDockText("配置 AI 模型")) {
                            showSettings = true
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(.primary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    messagesArea
                }
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if !options.isEmpty {
                    composerBar
                }
            }
            .navigationTitle(bookDockText("AI 助手"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    conversationMenu
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button {
                        showSettings = true
                    } label: {
                        Image(systemName: "gearshape")
                    }
                    .accessibilityLabel(bookDockText("AI 设置"))

                    Button(bookDockText("完成")) {
                        dismiss()
                    }
                }
            }
        }
        .tint(.primary)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .sheet(isPresented: $showSettings, onDismiss: {
            guard previewSeed == nil else { return }
            Task { await reloadCapabilities() }
        }) {
            NavigationStack {
                AISettingsView(server: server)
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) {
                            Button(bookDockText("完成")) {
                                showSettings = false
                            }
                        }
                    }
            }
            .tint(.primary)
        }
        .task {
            guard previewSeed == nil else { return }
            await loadInitialState()
        }
    }

    private var conversationMenu: some View {
        Menu {
            Button {
                startNewConversation()
            } label: {
                Label(bookDockText("新建对话"), systemImage: "square.and.pencil")
            }

            if !conversations.isEmpty {
                Divider()
                ForEach(conversations) { item in
                    Button {
                        selectConversation(item)
                    } label: {
                        let title = conversationTitle(item)
                        if item.id == activeConversation?.id {
                            Label(title, systemImage: "checkmark")
                        } else {
                            Text(title)
                        }
                    }
                }
            }

            if let activeConversation {
                Divider()
                Button(bookDockText("删除当前对话"), role: .destructive) {
                    deleteConversation(activeConversation)
                }
            }
        } label: {
            Image(systemName: "bubble.left.and.bubble.right")
        }
        .accessibilityLabel(bookDockText("对话列表"))
    }

    private var messagesArea: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 14) {
                    if messages.isEmpty && !sending {
                        VStack(spacing: 10) {
                            Image(systemName: "sparkles")
                                .font(.title2)
                                .foregroundStyle(.secondary)
                            Text(bookDockText("基于当前阅读内容向 AI 提问"))
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.top, 36)
                    }

                    ForEach(Array(messages.enumerated()), id: \.offset) { index, message in
                        messageBubble(message)
                            .id(index)
                    }

                    if sending {
                        assistantPendingBubble
                            .id("pending")
                    }

                    if let errorMessage {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(Color.red.opacity(0.08), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
            }
            .scrollDismissesKeyboard(.interactively)
            .onChange(of: messages.count) { _, _ in
                withAnimation {
                    proxy.scrollTo(sending ? AnyHashable("pending") : AnyHashable(max(0, messages.count - 1)), anchor: .bottom)
                }
            }
            .onChange(of: streamingText) { _, _ in
                if sending {
                    proxy.scrollTo("pending", anchor: .bottom)
                }
            }
        }
    }

    private var modelMenuPill: some View {
        Menu {
            ForEach(options) { option in
                Button {
                    selectedOption = option
                } label: {
                    let label = optionDisplayName(option)
                    if option.id == selectedOption?.id {
                        Label(label, systemImage: "checkmark")
                    } else {
                        Text(label)
                    }
                }
            }
        } label: {
            HStack(spacing: 5) {
                Image(systemName: "sparkles")
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
                Text(selectedOption.map(optionDisplayName) ?? bookDockText("选择模型"))
                    .font(.caption.weight(.medium))
                    .lineLimit(1)
                if !isModelLocked {
                    Image(systemName: "chevron.up.chevron.down")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.tertiary)
                }
            }
            .foregroundStyle(.primary)
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(Color(.tertiarySystemFill), in: Capsule())
        }
        .disabled(isModelLocked || sending)
    }

    @ViewBuilder
    private func markdownText(_ text: String) -> some View {
        if let attributed = try? AttributedString(
            markdown: text,
            options: AttributedString.MarkdownParsingOptions(interpretedSyntax: .inlineOnlyPreservingWhitespace)
        ) {
            Text(attributed)
        } else {
            Text(text)
        }
    }

    private func messageBubble(_ message: ReaderAIMessage) -> some View {
        let isUser = message.role == .user
        return HStack {
            if isUser { Spacer(minLength: 48) }
            VStack(alignment: isUser ? .trailing : .leading, spacing: 6) {
                if let sel = message.context?.selection, !sel.isEmpty {
                    Text("「\(sel)」")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                }

                Group {
                    if isUser {
                        Text(message.content)
                    } else {
                        markdownText(message.content)
                    }
                }
                .font(.subheadline)
                .foregroundStyle(isUser ? Color(.systemBackground) : .primary)
                .textSelection(.enabled)
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(
                    isUser ? Color.primary : Color(.secondarySystemGroupedBackground),
                    in: RoundedRectangle(cornerRadius: 14, style: .continuous)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .strokeBorder(Color.primary.opacity(isUser ? 0 : 0.08), lineWidth: 0.5)
                )

                if !isUser && !message.content.isEmpty {
                    Button {
                        UIPasteboard.general.string = message.content
                    } label: {
                        Label(bookDockText("复制"), systemImage: "doc.on.doc")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                }
            }
            if !isUser { Spacer(minLength: 36) }
        }
    }

    private var assistantPendingBubble: some View {
        HStack {
            HStack(spacing: 8) {
                ProgressView()
                    .controlSize(.small)
                if streamingText.isEmpty {
                    Text(bookDockText("正在思考…"))
                        .font(.subheadline)
                        .foregroundStyle(.primary)
                } else {
                    markdownText(streamingText)
                        .font(.subheadline)
                        .foregroundStyle(.primary)
                        .textSelection(.enabled)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
            )
            Spacer(minLength: 36)
        }
    }

    private var composerBar: some View {
        VStack(alignment: .leading, spacing: 8) {
            if slashQuery != nil {
                slashMenu
            }

            Divider()

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    if let sel = attachedSelection, let text = sel.text, !text.isEmpty {
                        HStack(spacing: 4) {
                            Image(systemName: "text.quote")
                                .font(.caption2)
                            Text(text)
                                .font(.caption)
                                .lineLimit(1)
                                .frame(maxWidth: 160)
                            Button {
                                attachedSelection = nil
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                    }

                    Button {
                        includeChapter.toggle()
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: includeChapter ? "checkmark.circle.fill" : "doc.text")
                                .font(.caption2)
                            Text(bookDockText("附带当前章"))
                                .font(.caption)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .foregroundStyle(includeChapter ? Color(.systemBackground) : .primary)
                        .background(
                            includeChapter ? Color.primary : Color(.tertiarySystemFill),
                            in: Capsule()
                        )
                    }
                    .buttonStyle(.plain)

                    ForEach(filteredCommands) { item in
                        Button {
                            let needsChapter = item.command.scope == .reading || item.command.prompt.contains("{CHAPTER}")
                            send(prompt: item.command.prompt, commandChoice: item.choice, forceIncludeChapter: needsChapter)
                        } label: {
                            Text(item.command.name)
                                .font(.caption.weight(.medium))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(Color(.secondarySystemFill), in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .disabled(sending)
                    }
                }
                .padding(.horizontal, 16)
            }

            TextField(bookDockText("向 AI 提问…"), text: $inputText, axis: .vertical)
                .lineLimit(1...4)
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                .padding(.horizontal, 16)

            HStack(spacing: 8) {
                modelMenuPill

                Spacer()

                if sending {
                    Button {
                        cancelCurrentGeneration()
                    } label: {
                        Image(systemName: "stop.circle.fill")
                            .font(.title2)
                            .foregroundStyle(.primary)
                            .frame(width: 34, height: 34)
                    }
                    .accessibilityLabel(bookDockText("停止"))
                } else {
                    Button {
                        let prompt = inputText.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !prompt.isEmpty else { return }
                        inputText = ""
                        send(prompt: prompt, commandChoice: nil)
                    } label: {
                        Image(systemName: "arrow.up.circle.fill")
                            .font(.title2)
                            .foregroundStyle(inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? Color.secondary.opacity(0.4) : Color.primary)
                            .frame(width: 34, height: 34)
                    }
                    .disabled(inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityLabel(bookDockText("发送"))
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 10)
        }
        .background(.regularMaterial)
    }

    private var slashMenu: some View {
        VStack(alignment: .leading, spacing: 4) {
            if slashCommands.isEmpty {
                Text(bookDockText("没有匹配的快捷指令"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 2) {
                        ForEach(slashCommands) { item in
                            Button {
                                inputText = item.command.prompt
                                if item.command.scope == .reading || item.command.prompt.contains("{CHAPTER}") {
                                    includeChapter = true
                                }
                            } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(item.command.name)
                                        .font(.subheadline.weight(.medium))
                                        .foregroundStyle(.primary)
                                    Text(item.command.prompt)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .frame(maxHeight: 180)
            }
        }
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
        )
        .padding(.horizontal, 16)
    }

    private func optionDisplayName(_ option: ReaderAIOption) -> String {
        switch option.destination {
        case .device:
            return "\(option.name) · \(bookDockText("本机"))"
        case .instance:
            return "\(option.name) · \(bookDockText("云端"))"
        }
    }

    private func conversationTitle(_ item: ReaderAIConversation) -> String {
        if let first = item.messages.first(where: { $0.role == .user })?.content.trimmingCharacters(in: .whitespacesAndNewlines),
           !first.isEmpty {
            return String(first.prefix(24))
        }
        return bookDockText("新对话")
    }

    private func loadInitialState() async {
        await reloadCapabilities()
        if let existing = try? ReaderAI.shared.conversations(content: content, account: server?.account) {
            conversations = existing
            if initialSelection == nil, let latest = existing.first {
                activeConversation = latest
                if let match = options.first(where: { $0.destination == latest.destination }) {
                    selectedOption = match
                }
                if latest.pending != nil {
                    await resumePending(latest)
                }
            }
        }
    }

    private func reloadCapabilities() async {
        let deviceOpts = (try? ReaderAI.shared.deviceOptions()) ?? []
        var instanceOpts: [ReaderAIOption] = []
        var loadedCommands: [CommandChoiceItem] = []

        var lastInstanceModel: String?
        if let server, let account = server.account, let status = try? await server.aiStatus() {
            instanceOpts = ReaderAI.shared.instanceOptions(status: status, account: account)
            lastInstanceModel = status.lastUsedModelId
            loadedCommands = status.prompts.map {
                CommandChoiceItem(id: "instance:\($0.id)", command: $0, choice: .instance(account, $0.id))
            }
        } else if let localCommands = try? ReaderAI.shared.effectiveDeviceCommands() {
            loadedCommands = localCommands.map {
                CommandChoiceItem(id: "device:\($0.id)", command: $0, choice: .device($0.id))
            }
        }

        options = deviceOpts + instanceOpts
        commands = loadedCommands

        if selectedOption == nil || !options.contains(where: { $0.id == selectedOption?.id }) {
            selectedOption = try? ReaderAI.shared.defaultOption(
                device: deviceOpts,
                instance: instanceOpts,
                lastInstanceModel: lastInstanceModel
            )
        }
    }

    private func startNewConversation() {
        activeConversation = nil
        errorMessage = nil
    }

    private func selectConversation(_ item: ReaderAIConversation) {
        activeConversation = item
        errorMessage = nil
        if let match = options.first(where: { $0.destination == item.destination }) {
            selectedOption = match
        }
        if item.pending != nil {
            Task { await resumePending(item) }
        }
    }

    private func deleteConversation(_ item: ReaderAIConversation) {
        try? ReaderAI.shared.deleteConversation(item.id)
        conversations.removeAll { $0.id == item.id }
        if activeConversation?.id == item.id {
            activeConversation = conversations.first
        }
    }

    private func send(prompt: String, commandChoice: ReaderAICommandChoice?, forceIncludeChapter: Bool = false) {
        guard !sending else { return }
        guard let option = selectedOption ?? options.first else {
            showSettings = true
            return
        }
        errorMessage = nil
        streamingText = ""
        sending = true

        Task { @MainActor in
            defer { sending = false }
            do {
                let targetConversation: ReaderAIConversation
                if let current = activeConversation {
                    targetConversation = current
                } else {
                    let created = try ReaderAI.shared.createConversation(
                        content: content,
                        option: option,
                        explicitlySelected: true
                    )
                    activeConversation = created
                    if !conversations.contains(where: { $0.id == created.id }) {
                        conversations.insert(created, at: 0)
                    }
                    targetConversation = created
                }

                let selectionSnapshot = attachedSelection
                let chapterSnapshot = includeChapter || forceIncludeChapter
                let updated = try await onSend(
                    targetConversation.id,
                    prompt,
                    selectionSnapshot,
                    chapterSnapshot,
                    commandChoice
                ) { job in
                    streamingText = job.content
                }
                activeConversation = updated
                if let idx = conversations.firstIndex(where: { $0.id == updated.id }) {
                    conversations[idx] = updated
                }
                attachedSelection = nil
            } catch where error is CancellationError {
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    private func resumePending(_ conversation: ReaderAIConversation) async {
        guard !sending else { return }
        sending = true
        streamingText = ""
        defer { sending = false }
        do {
            let updated = try await ReaderAI.shared.resume(
                conversationID: conversation.id,
                content: content,
                server: server
            ) { job in
                streamingText = job.content
            }
            activeConversation = updated
            if let idx = conversations.firstIndex(where: { $0.id == updated.id }) {
                conversations[idx] = updated
            }
        } catch where error is CancellationError {
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func cancelCurrentGeneration() {
        guard let conversation = activeConversation else { return }
        Task {
            try? await ReaderAI.shared.cancel(
                conversationID: conversation.id,
                content: content,
                server: server
            )
            sending = false
        }
    }
}

#Preview("AI Drawer - Active Chat") {
    let destination = ReaderAIDestination.device(
        connectionID: UUID(),
        destinationID: "preview",
        modelID: UUID(),
        upstreamID: "deepseek-chat"
    )
    let option = ReaderAIOption(destination: destination, name: "deepseek-chat", connectionName: "DeepSeek")
    let selection = ReaderAnchor(
        cfi: "epubcfi(/6/2!/4/2/1:0)",
        text: "给岁月以文明，而不是给文明以岁月。"
    )
    let context = try? ReaderAIContext(selection: selection)
    let conversation = ReaderAIConversation(
        id: "preview-conv-1",
        scopeKey: "preview",
        destination: destination,
        messages: [
            ReaderAIMessage(
                role: .user,
                content: "请解释这句话在书中的含义。",
                context: context
            ),
            ReaderAIMessage(
                role: .assistant,
                content: "这句话强调**文明的价值在于其存在的意义，而非单纯的时间跨度**：\n- **核心观点**：与其追求漫长却停滞或野蛮的存续，不如在有限的时间里创造有尊严的文明。\n- **语境**：`大低谷纪念碑`铭文，折射出人类在经历危机后的价值观反思。"
            ),
        ]
    )
    let seed = ReaderAIChatPreviewSeed(
        options: [option],
        selectedOption: option,
        commands: ReaderAI.builtInCommands,
        conversations: [conversation],
        activeConversation: conversation,
        attachedSelection: selection
    )
    return ZStack {
        ReaderAppearance.Palette.paper.swatchColor.ignoresSafeArea()
    }
    .sheet(isPresented: .constant(true)) {
        ReaderAIChatSheet(
            content: .device(bookID: UUID(), revisionID: "preview"),
            server: nil,
            initialSelection: selection,
            previewSeed: seed,
            onSend: { _, _, _, _, _, _ in conversation }
        )
    }
}

#Preview("AI Drawer - New Chat") {
    let destination = ReaderAIDestination.device(
        connectionID: UUID(),
        destinationID: "preview",
        modelID: UUID(),
        upstreamID: "gpt-4o"
    )
    let option = ReaderAIOption(destination: destination, name: "GPT-4o", connectionName: "OpenAI")
    let seed = ReaderAIChatPreviewSeed(
        options: [option],
        selectedOption: option,
        commands: ReaderAI.builtInCommands,
        conversations: [],
        activeConversation: nil,
        attachedSelection: nil
    )
    return ZStack {
        ReaderAppearance.Palette.paper.swatchColor.ignoresSafeArea()
    }
    .sheet(isPresented: .constant(true)) {
        ReaderAIChatSheet(
            content: .device(bookID: UUID(), revisionID: "preview"),
            server: nil,
            initialSelection: nil,
            previewSeed: seed,
            onSend: { _, _, _, _, _, _ in
                ReaderAIConversation(id: "c1", scopeKey: "preview", destination: destination)
            }
        )
    }
}

#Preview("AI Drawer - Empty") {
    ZStack {
        ReaderAppearance.Palette.paper.swatchColor.ignoresSafeArea()
    }
    .sheet(isPresented: .constant(true)) {
        ReaderAIChatSheet(
            content: .device(bookID: UUID(), revisionID: "preview"),
            server: nil,
            initialSelection: ReaderAnchor(
                cfi: "epubcfi(/6/2!/4/2/1:0)",
                text: "给岁月以文明，而不是给文明以岁月。"
            ),
            previewSeed: ReaderAIChatPreviewSeed(
                options: [],
                selectedOption: nil,
                commands: ReaderAI.builtInCommands,
                conversations: [],
                activeConversation: nil,
                attachedSelection: nil
            ),
            onSend: { _, _, _, _, _, _ in
                ReaderAIConversation(
                    id: "c1",
                    scopeKey: "preview",
                    destination: .device(connectionID: UUID(), destinationID: "d", modelID: UUID(), upstreamID: "gpt-4o")
                )
            }
        )
    }
}
