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
    var inputText = ""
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
    @State private var explicitlySelected = false
    @State private var loadingCapabilities = true
    @State private var instanceStatusFailed = false
    @State private var commands: [CommandChoiceItem] = []
    @State private var conversations: [ReaderAIConversation] = []
    @State private var activeConversation: ReaderAIConversation?
    @State private var attachedSelection: ReaderAnchor?
    @State private var includeChapter = false
    @State private var inputText = ""
    @State private var draftedCommand: CommandChoiceItem?
    @FocusState private var composerFocused: Bool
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
            _loadingCapabilities = State(initialValue: false)
            _options = State(initialValue: previewSeed.options)
            _selectedOption = State(initialValue: previewSeed.selectedOption ?? previewSeed.options.first)
            _commands = State(initialValue: previewSeed.commands.map {
                CommandChoiceItem(id: "preview:\($0.id)", command: $0, choice: .device($0.id))
            })
            _conversations = State(initialValue: previewSeed.conversations)
            _activeConversation = State(initialValue: previewSeed.activeConversation)
            _attachedSelection = State(initialValue: previewSeed.attachedSelection ?? initialSelection)
            _includeChapter = State(initialValue: previewSeed.includeChapter)
            _inputText = State(initialValue: previewSeed.inputText)
        } else {
            _attachedSelection = State(initialValue: initialSelection)
        }
    }

    private var activeOption: ReaderAIOption? {
        if let activeConversation {
            return options.first { $0.destination == activeConversation.destination }
        }
        return options.first { $0.destination == selectedOption?.destination }
    }

    private var canSend: Bool {
        activeOption != nil && activeConversation?.pending == nil && !loadingCapabilities && !sending
    }

    private var currentModelLabel: String {
        activeOption?.name ?? activeConversation.map { $0.modelName ?? bookDockText("原模型") } ?? bookDockText("选择模型")
    }

    private var trimmedDraft: String {
        inputText.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var filteredCommands: [CommandChoiceItem] {
        commands
            .filter { $0.command.enabled }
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
                if loadingCapabilities && activeConversation == nil && options.isEmpty {
                    ProgressView(bookDockText("正在加载 AI 模型…"))
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if options.isEmpty && activeConversation == nil {
                    ContentUnavailableView {
                        Label(
                            instanceStatusFailed ? bookDockText("无法读取实例 AI 模型") : bookDockText("暂无可用 AI 模型"),
                            systemImage: "sparkles"
                        )
                    } description: {
                        EmptyView()
                    } actions: {
                        if instanceStatusFailed {
                            Button(bookDockText("重试"), action: retryConnection)
                        } else {
                            Button(bookDockText("配置 AI 模型"), action: openSettings)
                                .buttonStyle(.borderedProminent)
                                .tint(.blue)
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    messagesArea
                }
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if activeConversation != nil || !options.isEmpty {
                    VStack(spacing: 0) {
                        if !loadingCapabilities && !sending && (activeConversation?.pending != nil || (activeConversation != nil && activeOption == nil)) {
                            recoveryBar
                        } else if instanceStatusFailed && activeConversation == nil {
                            HStack {
                                Text(bookDockText("无法读取实例 AI 模型"))
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Button(bookDockText("重试"), action: retryConnection)
                            }
                            .font(.footnote)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 8)
                            .disabled(loadingCapabilities)
                            .background(.regularMaterial)
                        }
                        composerBar
                    }
                }
            }
            .navigationTitle(bookDockText("AI 助手"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    conversationMenu
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button(action: openSettings) {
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
            Task { await reloadCapabilities(force: true) }
        }) {
            NavigationStack {
                AISettingsView(server: server)
                    .id(server.map(ObjectIdentifier.init))
                    .navigationTitle(bookDockText("AI 设置"))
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
        .disabled(sending || loadingCapabilities)
    }

    private var recoveryBar: some View {
        HStack {
            Text(activeOption == nil ? bookDockText("原对话的模型暂不可用") : bookDockText("这条消息尚未完成"))
                .font(.footnote)
                .foregroundStyle(.secondary)
            Spacer()
            Button(bookDockText("重试"), action: retryConnection)
            Button(bookDockText("新建对话"), action: startNewConversation)
        }
        .font(.footnote)
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
        .disabled(loadingCapabilities)
        .background(.regularMaterial)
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

    @ViewBuilder
    private var modelControl: some View {
        if activeConversation == nil && options.count > 1 {
            Menu {
                ForEach(options) { option in
                    Button {
                        selectedOption = option
                        explicitlySelected = true
                    } label: {
                        if option.id == selectedOption?.id {
                            Label(option.name, systemImage: "checkmark")
                        } else {
                            Text(option.name)
                        }
                    }
                }
            } label: {
                HStack(spacing: 5) {
                    modelLabel
                    Image(systemName: "chevron.down")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .accessibilityLabel(bookDockText("选择模型"))
            .accessibilityValue(currentModelLabel)
            .disabled(sending || loadingCapabilities)
        } else {
            modelLabel
                .frame(minHeight: 44)
        }
    }

    private var modelLabel: some View {
        Text(currentModelLabel)
            .font(.caption.weight(.medium))
            .foregroundStyle(.primary)
            .lineLimit(1)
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

                .contextMenu {
                    if !message.content.isEmpty {
                        Button {
                            UIPasteboard.general.string = message.content
                        } label: {
                            Label(bookDockText("复制"), systemImage: "doc.on.doc")
                        }
                    }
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
        VStack(alignment: .leading, spacing: 0) {
            if !sending && slashQuery != nil {
                slashMenu
            }

            Divider()

            HStack {
                modelControl
                Spacer()
                composerActionsMenu
            }
            .padding(.horizontal, 16)

            if attachedSelection?.text?.isEmpty == false || includeChapter {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        if let text = attachedSelection?.text, !text.isEmpty {
                            attachmentChip(text, systemImage: "text.quote") {
                                attachedSelection = nil
                            }
                        }
                        if includeChapter {
                            attachmentChip(bookDockText("当前章节"), systemImage: "doc.text") {
                                includeChapter = false
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                }
                .disabled(sending)
            }

            HStack(alignment: .bottom, spacing: 4) {
                TextField(bookDockText("向 AI 提问…"), text: $inputText, axis: .vertical)
                    .lineLimit(1...4)
                    .focused($composerFocused)
                    .padding(.leading, 12)
                    .padding(.vertical, 12)
                    .disabled(sending)

                if sending {
                    Button(action: cancelCurrentGeneration) {
                        Image(systemName: "stop.circle.fill")
                            .font(.title2)
                            .foregroundStyle(.primary)
                            .frame(width: 44, height: 44)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(bookDockText("停止"))
                } else {
                    Button(action: submitDraft) {
                        Image(systemName: "arrow.up.circle.fill")
                            .font(.title2)
                            .foregroundStyle(canSend && !trimmedDraft.isEmpty ? Color.accentColor : Color.secondary.opacity(0.45))
                            .frame(width: 44, height: 44)
                            .contentShape(Rectangle())
                    }
                    .disabled(!canSend || trimmedDraft.isEmpty)
                    .accessibilityLabel(bookDockText("发送"))
                }
            }
            .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 20))
            .padding(.horizontal, 16)
            .padding(.bottom, 10)
        }
        .background(.regularMaterial)
    }

    private var composerActionsMenu: some View {
        Menu {
            Toggle(bookDockText("附带当前章"), isOn: $includeChapter)
            if !filteredCommands.isEmpty {
                Section(bookDockText("快捷指令")) {
                    ForEach(filteredCommands) { item in
                        Button(item.command.name) { prepareDraft(item) }
                    }
                }
            }
        } label: {
            Image(systemName: "plus.circle")
                .font(.title3)
                .foregroundStyle(.primary)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .accessibilityLabel(bookDockText("附件与快捷指令"))
        .disabled(sending)
    }

    private func attachmentChip(_ title: String, systemImage: String, remove: @escaping () -> Void) -> some View {
        Button(action: remove) {
            HStack(spacing: 4) {
                Image(systemName: systemImage)
                Text(title)
                    .lineLimit(1)
                    .frame(maxWidth: 160)
                Image(systemName: "xmark")
                    .font(.caption2)
            }
            .font(.caption)
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(Color(.tertiarySystemFill), in: Capsule())
            .frame(minHeight: 44)
        }
        .buttonStyle(.plain)
        .accessibilityHint(bookDockText("移除附件"))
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
                                prepareDraft(item)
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

    private func conversationTitle(_ item: ReaderAIConversation) -> String {
        if let first = item.messages.first(where: { $0.role == .user })?.content.trimmingCharacters(in: .whitespacesAndNewlines),
           !first.isEmpty {
            return String(first.prefix(24))
        }
        return bookDockText("新对话")
    }

    private func loadInitialState() async {
        reloadConversations()
        if initialSelection == nil { activeConversation = conversations.first }
        await reloadCapabilities()
        if !Task.isCancelled, let activeConversation, activeConversation.pending != nil,
           activeOption != nil || (activeConversation.pending?.jobID != nil && !instanceStatusFailed) {
            await resumePending(activeConversation)
        }
    }

    private func reloadCapabilities(force: Bool = false) async {
        loadingCapabilities = true
        defer { loadingCapabilities = false }
        let deviceOpts = (try? ReaderAI.shared.deviceOptions()) ?? []
        let account = server?.account
        let cached = server?.cachedAIStatus
        applyCapabilities(deviceOpts: deviceOpts, status: cached, account: account)
        guard let server, let account else { return }

        do {
            let status = try await server.readerAIStatus(force: force)
            guard !Task.isCancelled, server.account == account else { return }
            instanceStatusFailed = false
            applyCapabilities(deviceOpts: deviceOpts, status: status, account: account)
        } catch {
            guard !Task.isCancelled, server.account == account, !(error is CancellationError) else { return }
            instanceStatusFailed = true
            if (error as? ServerError)?.deniesAccess == true {
                applyCapabilities(deviceOpts: deviceOpts, status: nil, account: account)
            }
        }
    }

    private func applyCapabilities(deviceOpts: [ReaderAIOption], status: InstanceAIStatus?, account: ServerAccount?) {
        var instanceOpts: [ReaderAIOption] = []
        var loadedCommands: [CommandChoiceItem] = []

        var lastInstanceModel: String?
        if let account, let status {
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

        if !explicitlySelected {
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
        if item.pending != nil && (activeOption != nil || (item.pending?.jobID != nil && !instanceStatusFailed)) {
            Task { await resumePending(item) }
        }
    }

    private func deleteConversation(_ item: ReaderAIConversation) {
        do {
            if previewSeed == nil {
                try ReaderAI.shared.deleteConversation(item.id)
            }
        } catch {
            errorMessage = error.localizedDescription
            return
        }
        conversations.removeAll { $0.id == item.id }
        if activeConversation?.id == item.id {
            activeConversation = conversations.first
        }
    }

    private func prepareDraft(_ item: CommandChoiceItem) {
        inputText = item.command.prompt
        draftedCommand = item
        composerFocused = true
        if item.command.scope == .reading || item.command.prompt.contains("{CHAPTER}") {
            includeChapter = true
        }
    }

    private func submitDraft() {
        let prompt = trimmedDraft
        guard canSend, let option = activeOption, !prompt.isEmpty else { return }
        let command: ReaderAICommandChoice? = draftedCommand.flatMap { item in
            item.command.prompt.trimmingCharacters(in: .whitespacesAndNewlines) == prompt ? item.choice : nil
        }

        if previewSeed != nil {
            var conversation = activeConversation ?? ReaderAIConversation(
                id: UUID().uuidString, scopeKey: "preview", destination: option.destination, modelName: option.name
            )
            conversation.messages.append(ReaderAIMessage(
                role: .user, content: prompt, context: try? ReaderAIContext(selection: attachedSelection)
            ))
            activeConversation = conversation
            if let index = conversations.firstIndex(where: { $0.id == conversation.id }) {
                conversations[index] = conversation
            } else {
                conversations.insert(conversation, at: 0)
            }
            clearSubmittedDraft(prompt)
            return
        }
        send(prompt: prompt, commandChoice: command, option: option)
    }

    private func clearSubmittedDraft(_ prompt: String) {
        if trimmedDraft == prompt {
            inputText = ""
            draftedCommand = nil
        }
        attachedSelection = nil
        includeChapter = false
    }

    private func send(prompt: String, commandChoice: ReaderAICommandChoice?, option: ReaderAIOption) {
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
                        explicitlySelected: explicitlySelected
                    )
                    activeConversation = created
                    if !conversations.contains(where: { $0.id == created.id }) {
                        conversations.insert(created, at: 0)
                    }
                    targetConversation = created
                }

                let selectionSnapshot = attachedSelection
                let chapterSnapshot = includeChapter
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
                clearSubmittedDraft(prompt)
            } catch where error is CancellationError {
                reloadConversations()
            } catch {
                reloadConversations()
                if activeConversation?.pending?.message.content.trimmingCharacters(in: .whitespacesAndNewlines) == prompt {
                    clearSubmittedDraft(prompt)
                }
                errorMessage = error.localizedDescription
            }
        }
    }

    private func resumePending(_ conversation: ReaderAIConversation) async {
        guard previewSeed == nil, !sending else { return }
        sending = true
        errorMessage = nil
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
            reloadConversations()
        } catch {
            reloadConversations()
            errorMessage = error.localizedDescription
        }
    }

    private func reloadConversations() {
        guard let stored = try? ReaderAI.shared.conversations(content: content, account: server?.account) else { return }
        let id = activeConversation?.id
        conversations = stored
        activeConversation = stored.first { $0.id == id }
    }

    private func retryConnection() {
        guard previewSeed == nil else { return }
        Task {
            await reloadCapabilities(force: true)
            if let activeConversation, activeConversation.pending != nil {
                await resumePending(activeConversation)
            }
        }
    }

    private func openSettings() {
        if previewSeed == nil { showSettings = true }
    }

    private func cancelCurrentGeneration() {
        guard let conversation = activeConversation else { return }
        Task {
            do {
                try await ReaderAI.shared.cancel(
                conversationID: conversation.id,
                content: content,
                server: server
                )
            } catch {
                errorMessage = error.localizedDescription
            }
            reloadConversations()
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
            onSend: { _, _, _, _, _, _ in conversation }
        )
    }
}

#Preview("AI Drawer - New Chat") {
    let device = ReaderAIDestination.device(
        connectionID: UUID(),
        destinationID: "preview",
        modelID: UUID(),
        upstreamID: "gpt-4o"
    )
    let destination = ReaderAIDestination.instance(
        account: ServerAccount(instance: URL(string: "https://bookdock.example")!, id: "preview"),
        modelID: "instance-model",
        destinationID: "preview"
    )
    let option = ReaderAIOption(destination: destination, name: "Qwen", connectionName: "Instance")
    let seed = ReaderAIChatPreviewSeed(
        options: [ReaderAIOption(destination: device, name: "GPT-4o", connectionName: "OpenAI"), option],
        selectedOption: option,
        commands: ReaderAI.builtInCommands,
        conversations: [],
        activeConversation: nil,
        attachedSelection: ReaderAnchor(
            cfi: "epubcfi(/6/2!/4/2/1:0)",
            text: "河水在清晨泛起一层薄雾。"
        ),
        includeChapter: true,
        inputText: "这一段如何引出本章主题？"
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

#Preview("AI Drawer - Instance Disconnected") {
    let destination = ReaderAIDestination.instance(
        account: ServerAccount(instance: URL(string: "https://bookdock.example")!, id: "preview"),
        modelID: "instance-model",
        destinationID: "preview"
    )
    let conversation = ReaderAIConversation(
        id: "preview-disconnected", scopeKey: "preview", destination: destination, modelName: "Qwen",
        messages: [
            ReaderAIMessage(role: .user, content: "这个章节的主题是什么？"),
            ReaderAIMessage(role: .assistant, content: "这一章围绕家庭、记忆与时间展开。"),
        ]
    )
    return ZStack {
        ReaderAppearance.Palette.paper.swatchColor.ignoresSafeArea()
    }
    .sheet(isPresented: .constant(true)) {
        ReaderAIChatSheet(
            content: .device(bookID: UUID(), revisionID: "preview"),
            server: nil,
            initialSelection: nil,
            previewSeed: ReaderAIChatPreviewSeed(
                options: [], selectedOption: nil, commands: [], conversations: [conversation],
                activeConversation: conversation, attachedSelection: nil
            ),
            onSend: { _, _, _, _, _, _ in conversation }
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
