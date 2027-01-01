import SwiftUI
import UIKit

struct ReaderAIChatPreviewSeed {
    var options: [ReaderAIOption]
    var selectedOption: ReaderAIOption?
    var commands: [ReaderAICommand]
    var conversations: [ReaderAIConversation]
    var activeConversation: ReaderAIConversation?
    var attachedSelection: ReaderAnchor?
    var selectedChapterIndices: [Int] = []
    var inputText = ""
    var chapters: [ReaderControls.Chapter] = []
    var currentChapterIndex: Int? = nil
    var assistantModes: [InstanceAIMode] = []
    var readingScope = "to_here"
    var enabledTools = ReaderAI.serverToolNames
}

struct ReaderAIChatSheet: View {
    private typealias CommandChoiceItem = ReaderAICommandChoiceItem

    private static let toolCatalog: [ReaderAIToolMeta] = [
        ReaderAIToolMeta(id: "get_chapter_content", title: bookDockText("读取章节正文"), detail: bookDockText("按需查阅当前范围的章节内容")),
        ReaderAIToolMeta(id: "search_book", title: bookDockText("检索书内内容"), detail: bookDockText("在书籍正文中搜索相关片段")),
        ReaderAIToolMeta(id: "get_book_toc", title: bookDockText("查看目录结构"), detail: bookDockText("了解全书卷章结构与标题")),
        ReaderAIToolMeta(id: "list_annotations", title: bookDockText("查看划线与笔记"), detail: bookDockText("参考你保存的划线和想法")),
        ReaderAIToolMeta(id: "search_annotations", title: bookDockText("检索划线与笔记"), detail: bookDockText("按关键词查找相关笔记")),
    ]

    @Bindable var store: ReaderAIChatStore
    let content: ReadingContent
    let server: BookDockServer?
    let initialSelection: ReaderAnchor?
    var chapters: [ReaderControls.Chapter] = []
    var currentChapterIndex: Int? = nil
    var onJumpToCitation: ((InstanceAICitation) -> Bool)? = nil
    var onSaveAsIdea: ((String, ReaderAIContext?) throws -> Void)? = nil
    let onSend: @MainActor (String, String, ReaderAnchor?, Bool, [Int], ReaderAICommandChoice?, String, [String], String?, String?, (InstanceAIJob) -> Void) async throws -> ReaderAIConversation
    private let previewSeed: ReaderAIChatPreviewSeed?

    private struct ExportPayload: Identifiable {
        let id = UUID()
        let text: String
    }

    private enum HistoryFollowUp {
        case rename(ReaderAIConversation)
        case delete(ReaderAIConversation)
    }

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss
    @FocusState private var composerFocused: Bool
    @FocusState private var editFieldFocused: Bool
    @State private var pendingDeleteConversation: ReaderAIConversation?
    @State private var pendingRenameConversation: ReaderAIConversation?
    @State private var queuedHistoryFollowUp: HistoryFollowUp?
    @State private var renameDraft = ""
    @State private var toastMessage: String?
    @State private var toastTask: Task<Void, Never>?
    @State private var showSettings = false
    @State private var showHistory = false
    @State private var showChapterPicker = false
    @State private var showToolsSheet = false
    @State private var showModeManager = false
    @State private var showModelPicker = false
    @State private var editingMessageID: String?
    @State private var editDraft = ""
    @State private var pendingModelSwitch: ReaderAIOption?
    @State private var exportPayload: ExportPayload?
    @State private var isAtLatest = true
    @State private var hasPendingLatest = false

    private var isLocalBook: Bool {
        if case .device = content { return true }
        return false
    }

    private var options: [ReaderAIOption] {
        get { store.options }
        nonmutating set { store.options = newValue }
    }
    private var selectedOption: ReaderAIOption? {
        get { store.selectedOption }
        nonmutating set { store.selectedOption = newValue }
    }
    private var explicitlySelected: Bool {
        get { store.explicitlySelected }
        nonmutating set { store.explicitlySelected = newValue }
    }
    private var loadingCapabilities: Bool {
        get { store.loadingCapabilities }
        nonmutating set { store.loadingCapabilities = newValue }
    }
    private var instanceStatusFailed: Bool {
        get { store.instanceStatusFailed }
        nonmutating set { store.instanceStatusFailed = newValue }
    }
    private var accessDenied: Bool {
        get { store.accessDenied }
        nonmutating set { store.accessDenied = newValue }
    }
    private var commands: [CommandChoiceItem] {
        get { store.commands }
        nonmutating set { store.commands = newValue }
    }
    private var conversations: [ReaderAIConversation] {
        get { store.conversations }
        nonmutating set { store.conversations = newValue }
    }
    private var activeConversation: ReaderAIConversation? {
        get { store.activeConversation }
        nonmutating set { store.activeConversation = newValue }
    }
    private var attachedSelection: ReaderAnchor? {
        get { store.attachedSelection }
        nonmutating set { store.attachedSelection = newValue }
    }
    private var selectedChapterIndices: [Int] {
        get { store.selectedChapterIndices }
        nonmutating set { store.selectedChapterIndices = newValue }
    }
    private var readingScope: String {
        get { store.readingScope }
        nonmutating set { store.readingScope = newValue }
    }
    private var enabledTools: [String] {
        get { store.enabledTools }
        nonmutating set { store.enabledTools = newValue }
    }
    private var assistantModes: [InstanceAIMode] {
        get { store.assistantModes }
        nonmutating set { store.assistantModes = newValue }
    }
    private var assistantModeID: String {
        get { store.assistantModeID }
        nonmutating set { store.assistantModeID = newValue }
    }
    private var inputText: String {
        get { store.inputText }
        nonmutating set { store.inputText = newValue }
    }
    private var draftedCommand: CommandChoiceItem? {
        get { store.draftedCommand }
        nonmutating set { store.draftedCommand = newValue }
    }
    private var sending: Bool { store.isSending }
    private var streamingText: String { store.streamingText }
    private var errorMessage: String? {
        get { store.errorMessage }
        nonmutating set { store.errorMessage = newValue }
    }
    private var loadingConversationID: String? {
        get { store.loadingConversationID }
        nonmutating set { store.loadingConversationID = newValue }
    }
    private var loadingInitialThreads: Bool {
        get { store.loadingInitialThreads }
        nonmutating set { store.loadingInitialThreads = newValue }
    }
    private var expandedBasisIDs: Set<String> {
        get { store.expandedBasisIDs }
        nonmutating set { store.expandedBasisIDs = newValue }
    }
    private var expandedQuoteIDs: Set<String> {
        get { store.expandedQuoteIDs }
        nonmutating set { store.expandedQuoteIDs = newValue }
    }
    private var savedIdeaIDs: Set<String> {
        get { store.savedIdeaIDs }
        nonmutating set { store.savedIdeaIDs = newValue }
    }
    private var latestRevisions: [InstanceAIMessageRevision] {
        get { store.latestRevisions }
        nonmutating set { store.latestRevisions = newValue }
    }
    private var selectingRevision: Bool {
        get { store.selectingRevision }
        nonmutating set { store.selectingRevision = newValue }
    }
    private var suppressSettingsPersist: Bool {
        get { store.suppressSettingsPersist }
        nonmutating set { store.suppressSettingsPersist = newValue }
    }
    private var panelMemorySaveTask: Task<Void, Never>? {
        get { store.panelMemorySaveTask }
        nonmutating set { store.panelMemorySaveTask = newValue }
    }

    init(
        store: ReaderAIChatStore,
        initialSelection: ReaderAnchor? = nil,
        chapters: [ReaderControls.Chapter] = [],
        currentChapterIndex: Int? = nil,
        onJumpToCitation: ((InstanceAICitation) -> Bool)? = nil,
        onSaveAsIdea: ((String, ReaderAIContext?) throws -> Void)? = nil,
        onSend: @escaping @MainActor (String, String, ReaderAnchor?, Bool, [Int], ReaderAICommandChoice?, String, [String], String?, String?, (InstanceAIJob) -> Void) async throws -> ReaderAIConversation
    ) {
        self._store = Bindable(wrappedValue: store)
        self.content = store.content
        self.server = store.server
        self.initialSelection = initialSelection
        self.chapters = chapters
        self.currentChapterIndex = currentChapterIndex
        self.onJumpToCitation = onJumpToCitation
        self.onSaveAsIdea = onSaveAsIdea
        self.previewSeed = nil
        self.onSend = onSend
    }

    init(
        content: ReadingContent,
        server: BookDockServer?,
        initialSelection: ReaderAnchor?,
        chapters: [ReaderControls.Chapter] = [],
        currentChapterIndex: Int? = nil,
        onJumpToCitation: ((InstanceAICitation) -> Bool)? = nil,
        onSaveAsIdea: ((String, ReaderAIContext?) throws -> Void)? = nil,
        previewSeed: ReaderAIChatPreviewSeed? = nil,
        onSend: @escaping @MainActor (String, String, ReaderAnchor?, Bool, [Int], ReaderAICommandChoice?, String, [String], String?, String?, (InstanceAIJob) -> Void) async throws -> ReaderAIConversation
    ) {
        let created = ReaderAIChatStore(
            content: content,
            server: server,
            initialSelection: initialSelection,
            previewSeed: previewSeed
        )
        self._store = Bindable(wrappedValue: created)
        self.content = content
        self.server = server
        self.initialSelection = initialSelection
        self.chapters = previewSeed?.chapters.isEmpty == false ? previewSeed!.chapters : chapters
        self.currentChapterIndex = previewSeed?.currentChapterIndex ?? currentChapterIndex
        self.onJumpToCitation = onJumpToCitation
        self.onSaveAsIdea = onSaveAsIdea
        self.previewSeed = previewSeed
        self.onSend = onSend
    }

    private var activeOption: ReaderAIOption? {
        let destination = activeConversation?.destination ?? selectedOption?.destination
        return options.first { $0.destination == destination }
    }

    private var availableTools: [ReaderAIToolMeta] {
        if content.isDeviceAIContent || activeOption?.destination.source == .device {
            return Self.toolCatalog.filter { ReaderAI.localToolNames.contains($0.id) }
        }
        return Self.toolCatalog
    }

    private var enabledToolCount: Int {
        availableTools.filter { enabledTools.contains($0.id) }.count
    }

    private var canSend: Bool {
        !accessDenied && activeOption != nil && activeConversation?.pending == nil && !loadingCapabilities && !sending
    }

    private var currentModelLabel: String {
        activeOption?.name ?? activeConversation.map { $0.modelName ?? bookDockText("原模型") } ?? bookDockText("选择模型")
    }

    private var currentModeLabel: String {
        assistantModes.first { $0.id == assistantModeID }?.name ?? bookDockText("助理")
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
        store.committedMessages
    }

    var body: some View {
        let background = readerPanelBackground(for: colorScheme)
        NavigationStack {
            VStack(spacing: 0) {
                if !loadingCapabilities && options.isEmpty && activeConversation == nil {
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
            .background(background)
            .overlay(alignment: .top) {
                if let toastMessage {
                    Text(toastMessage)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(.regularMaterial, in: Capsule())
                        .overlay(Capsule().strokeBorder(Color.primary.opacity(0.1), lineWidth: 0.5))
                        .shadow(color: Color.black.opacity(0.08), radius: 8, y: 2)
                        .padding(.top, 10)
                        .transition(.move(edge: .top).combined(with: .opacity))
                        .allowsHitTesting(false)
                }
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if loadingCapabilities || activeConversation != nil || !options.isEmpty {
                    VStack(spacing: 0) {
                        if let bar = recoveryBarContent {
                            bar
                        }
                        composerBar
                    }
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.visible, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    assistantModeMenu
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button(action: startNewConversation) {
                        Image(systemName: "square.and.pencil")
                    }
                    .accessibilityLabel(bookDockText("新建对话"))

                    moreMenu
                }
            }
        }
        .tint(.primary)
        .presentationBackground(background)
        .presentationDetents([.medium, .large], selection: $store.selectedDetent)
        .presentationDragIndicator(.visible)
        .onChange(of: composerFocused) { _, focused in
            if focused && store.selectedDetent != .large {
                store.selectedDetent = .large
            }
        }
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
                            Button(bookDockText("完成")) { showSettings = false }
                        }
                    }
            }
            .tint(.primary)
        }
        .sheet(isPresented: $showHistory, onDismiss: {
            guard let followUp = queuedHistoryFollowUp else { return }
            queuedHistoryFollowUp = nil
            switch followUp {
            case .rename(let item):
                renameDraft = item.title ?? ""
                pendingRenameConversation = item
            case .delete(let item):
                pendingDeleteConversation = item
            }
        }) {
            ReaderAIHistorySheet(
                conversations: conversations,
                activeID: activeConversation?.id,
                onSelect: { item in
                    showHistory = false
                    selectConversation(item)
                },
                onRename: { item in
                    queuedHistoryFollowUp = .rename(item)
                    showHistory = false
                },
                onDelete: { item in
                    queuedHistoryFollowUp = .delete(item)
                    showHistory = false
                },
                onNew: {
                    showHistory = false
                    startNewConversation()
                }
            )
        }
        .sheet(isPresented: $showChapterPicker) {
            ReaderAIChapterPickerSheet(
                chapters: chapters,
                selectedIndices: $store.selectedChapterIndices,
                currentChapterIndex: currentChapterIndex,
                showsFutureWarning: readingScope != "full_book"
            )
        }
        .sheet(isPresented: $showToolsSheet) {
            ReaderAIToolsSheet(
                tools: availableTools,
                enabledTools: $store.enabledTools,
                onChanged: {
                    store.persistSettings()
                }
            )
        }
        .sheet(isPresented: $showModeManager) {
            ReaderAIModeManagerSheet(
                modes: assistantModes,
                selectedModeID: assistantModeID,
                onSave: { customModes, defaultMode, resetDefault in
                    let updated: [InstanceAIMode]
                    if let server, server.account != nil {
                        updated = try await server.updateAIAssistantModes(
                            customModes: customModes,
                            defaultMode: defaultMode,
                            resetDefault: resetDefault
                        )
                    } else {
                        updated = try ReaderAI.shared.saveDeviceAssistantModes(
                            customModes: customModes,
                            defaultMode: defaultMode,
                            resetDefault: resetDefault
                        )
                    }
                    assistantModes = updated
                    if !updated.contains(where: { $0.id == assistantModeID }) {
                        assistantModeID = updated.first?.id ?? "assistant"
                    }
                    return updated
                }
            )
        }
        .sheet(item: $exportPayload) { payload in
            ReaderAIExportSheet(text: payload.text)
        }
        .sheet(isPresented: $showModelPicker) {
            ReaderAIModelPickerSheet(
                options: options,
                selectedDestination: activeOption?.destination,
                onSelect: { option in
                    showModelPicker = false
                    requestModelSwitch(option)
                }
            )
        }
        .confirmationDialog(
            bookDockText("切换模型目的地"),
            isPresented: Binding(
                get: { pendingModelSwitch != nil },
                set: { if !$0 { pendingModelSwitch = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let target = pendingModelSwitch {
                Button(bookDockText("切换到「\(target.name)」")) {
                    applyModelSwitch(target)
                    pendingModelSwitch = nil
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                pendingModelSwitch = nil
            }
        } message: {
            if let target = pendingModelSwitch {
                Text(bookDockText("后续消息与当前对话历史将发送至「\(target.connectionName) · \(target.name)」。"))
            }
        }
        .task {
            guard previewSeed == nil else { return }
            await loadInitialState()
        }
        .onChange(of: readingScope) { _, _ in
            persistConversationSettingsIfNeeded()
        }
        .onChange(of: enabledTools) { _, _ in
            persistConversationSettingsIfNeeded()
        }
        .onChange(of: assistantModeID) { _, _ in
            persistConversationSettingsIfNeeded()
        }
        .onChange(of: inputText) { _, _ in
            schedulePanelMemorySave()
        }
        .onChange(of: selectedChapterIndices) { _, _ in
            schedulePanelMemorySave()
        }
        .onChange(of: attachedSelection) { _, _ in
            schedulePanelMemorySave()
        }
        .confirmationDialog(
            bookDockText("删除这段对话？"),
            isPresented: Binding(
                get: { pendingDeleteConversation != nil },
                set: { if !$0 { pendingDeleteConversation = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let target = pendingDeleteConversation {
                Button(bookDockText("删除对话"), role: .destructive) {
                    deleteConversation(target)
                    pendingDeleteConversation = nil
                }
            }
            Button(bookDockText("取消"), role: .cancel) {
                pendingDeleteConversation = nil
            }
        } message: {
            Text(bookDockText("删除后无法恢复。"))
        }
        .alert(
            bookDockText("重命名对话"),
            isPresented: Binding(
                get: { pendingRenameConversation != nil },
                set: { if !$0 { pendingRenameConversation = nil } }
            )
        ) {
            TextField(bookDockText("对话标题"), text: $renameDraft)
            Button(bookDockText("保存")) {
                if let target = pendingRenameConversation {
                    renameConversation(target, to: renameDraft)
                }
                pendingRenameConversation = nil
            }
            .disabled(renameDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            Button(bookDockText("取消"), role: .cancel) {
                pendingRenameConversation = nil
            }
        }
    }

    // MARK: - Toolbar Controls

    private var assistantModeMenu: some View {
        Menu {
            if assistantModes.isEmpty {
                Label(bookDockText("助理"), systemImage: "checkmark")
            } else {
                ForEach(assistantModes) { mode in
                    Button {
                        assistantModeID = mode.id
                    } label: {
                        if mode.id == assistantModeID {
                            Label(mode.name, systemImage: "checkmark")
                        } else {
                            Text(mode.name)
                        }
                    }
                }
            }
            Divider()
            Button {
                showModeManager = true
            } label: {
                Label(bookDockText("管理模式"), systemImage: "slider.horizontal.3")
            }
        } label: {
            HStack(spacing: 4) {
                Text(currentModeLabel)
                    .font(.headline)
                    .lineLimit(1)
                Image(systemName: "chevron.down")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
            .contentShape(Rectangle())
        }
        .accessibilityLabel(bookDockText("助手模式"))
        .accessibilityValue(currentModeLabel)
    }

    private var moreMenu: some View {
        Menu {
            Section {
                Button {
                    showHistory = true
                } label: {
                    Label(bookDockText("历史对话"), systemImage: "clock.arrow.circlepath")
                }

                if let activeConversation {
                    Button {
                        renameDraft = activeConversation.title ?? ""
                        pendingRenameConversation = activeConversation
                    } label: {
                        Label(bookDockText("重命名对话"), systemImage: "pencil")
                    }
                }

                Button {
                    exportCurrentConversation()
                } label: {
                    Label(bookDockText("导出对话"), systemImage: "square.and.arrow.up")
                }
                .disabled(messages.isEmpty)
            }

            Section {
                if !isLocalBook {
                    Menu {
                        Picker(bookDockText("阅读范围"), selection: $store.readingScope) {
                            Label(bookDockText("已读内容"), systemImage: "bookmark").tag("to_here")
                            Label(bookDockText("全书内容"), systemImage: "book").tag("full_book")
                        }
                    } label: {
                        Text(bookDockText("阅读范围"))
                        Text(readingScope == "full_book" ? bookDockText("全书内容") : bookDockText("已读内容"))
                        Image(systemName: readingScope == "full_book" ? "book" : "bookmark")
                    }
                }

                Button(action: openSettings) {
                    Label(bookDockText("AI 设置"), systemImage: "gearshape")
                }
            }

            if let activeConversation {
                Section {
                    Button(role: .destructive) {
                        pendingDeleteConversation = activeConversation
                    } label: {
                        Label(bookDockText("删除当前对话"), systemImage: "trash")
                    }
                }
            }
        } label: {
            Image(systemName: "ellipsis.circle")
        }
        .accessibilityLabel(bookDockText("更多"))
    }

    // MARK: - Recovery Bar

    private var recoveryBarContent: AnyView? {
        guard !loadingCapabilities && !sending else { return nil }
        if accessDenied {
            return AnyView(
                HStack {
                    Text(bookDockText("当前无权访问本书的 AI 对话"))
                        .foregroundStyle(.secondary)
                    Spacer()
                }
                .font(.footnote)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .background(.regularMaterial)
            )
        }
        if !loadingCapabilities && activeConversation != nil && activeOption == nil {
            return AnyView(
                HStack(spacing: 12) {
                    Text(bookDockText("原对话的模型暂不可用"))
                        .foregroundStyle(.secondary)
                    Spacer()
                    Button(bookDockText("AI 设置"), action: openSettings)
                    Button(bookDockText("新建对话"), action: startNewConversation)
                }
                .font(.footnote)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .background(.regularMaterial)
            )
        }
        if activeConversation?.pending != nil {
            return AnyView(
                HStack(spacing: 12) {
                    Text(bookDockText("这条消息尚未完成"))
                        .foregroundStyle(.secondary)
                    Spacer()
                    Button(bookDockText("重试"), action: retryConnection)
                    Button(bookDockText("新建对话"), action: startNewConversation)
                }
                .font(.footnote)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .background(.regularMaterial)
            )
        }
        if instanceStatusFailed && activeConversation == nil {
            return AnyView(
                HStack(spacing: 12) {
                    Text(bookDockText("无法读取实例 AI 模型"))
                        .foregroundStyle(.secondary)
                    Spacer()
                    Button(bookDockText("重试"), action: retryConnection)
                }
                .font(.footnote)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .background(.regularMaterial)
            )
        }
        return nil
    }

    // MARK: - Messages

    @ViewBuilder
    private var messagesArea: some View {
        let timeline = store.timeline
        if timeline.isEmpty && errorMessage == nil {
            if loadingInitialThreads || (loadingConversationID == activeConversation?.id && activeConversation?.id != nil) {
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                VStack(spacing: 10) {
                    Image(systemName: "sparkles")
                        .font(.title2)
                        .foregroundStyle(.secondary)
                    Text(bookDockText("基于当前阅读内容向 AI 提问"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        } else {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 14) {
                        ForEach(timeline) { item in
                            switch item {
                            case let .message(key, message, isLatestAssistant, isLatestEditableUser, precedingUserContext):
                                messageRow(
                                    message,
                                    messageKey: key,
                                    isLatestAssistant: isLatestAssistant,
                                    isLatestEditableUser: isLatestEditableUser,
                                    precedingUserContext: precedingUserContext
                                )
                                .id(item.id)
                            case let .streaming(text, toolStatus, completing):
                                assistantPendingBubble(text: text, toolStatus: toolStatus, completing: completing)
                                    .id(item.id)
                            }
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

                        Color.clear
                            .frame(height: 1)
                            .id("bottom-anchor")
                            .onAppear {
                                isAtLatest = true
                                hasPendingLatest = false
                            }
                            .onDisappear {
                                isAtLatest = false
                            }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                }
                .defaultScrollAnchor(.bottom)
                .scrollDismissesKeyboard(.interactively)
                .overlay(alignment: .bottom) {
                    if !timeline.isEmpty && (!isAtLatest || hasPendingLatest) {
                        Button {
                            withAnimation {
                                proxy.scrollTo("bottom-anchor", anchor: .bottom)
                            }
                            isAtLatest = true
                            hasPendingLatest = false
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "arrow.down")
                                    .font(.caption2.weight(.semibold))
                                Text(hasPendingLatest ? bookDockText("有新回答") : bookDockText("回到最新"))
                                    .font(.caption.weight(.medium))
                            }
                            .foregroundStyle(.primary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(.regularMaterial, in: Capsule())
                            .overlay(Capsule().strokeBorder(Color.primary.opacity(0.12), lineWidth: 0.5))
                            .shadow(color: Color.black.opacity(0.08), radius: 6, y: 2)
                        }
                        .buttonStyle(.plain)
                        .padding(.bottom, 10)
                        .accessibilityLabel(hasPendingLatest ? bookDockText("查看新回答") : bookDockText("回到最新"))
                    }
                }
                .onAppear {
                    if !timeline.isEmpty {
                        proxy.scrollTo("bottom-anchor", anchor: .bottom)
                    }
                }
                .onChange(of: store.selectedDetent) { _, _ in
                    if isAtLatest && !timeline.isEmpty {
                        proxy.scrollTo("bottom-anchor", anchor: .bottom)
                    }
                }
                .onChange(of: timeline.count) { _, _ in
                    if isAtLatest || sending {
                        withAnimation {
                            proxy.scrollTo("bottom-anchor", anchor: .bottom)
                        }
                    } else {
                        hasPendingLatest = true
                    }
                }
                .onChange(of: streamingText) { _, _ in
                    if sending {
                        if isAtLatest {
                            proxy.scrollTo("bottom-anchor", anchor: .bottom)
                        } else {
                            hasPendingLatest = true
                        }
                    }
                }
                .onChange(of: errorMessage) { _, message in
                    if message != nil && isAtLatest {
                        withAnimation {
                            proxy.scrollTo("bottom-anchor", anchor: .bottom)
                        }
                    }
                }
            }
        }
    }

    private func messageRow(
        _ message: ReaderAIMessage,
        messageKey: String,
        isLatestAssistant: Bool,
        isLatestEditableUser: Bool,
        precedingUserContext: ReaderAIContext?
    ) -> some View {
        let isUser = message.role == .user
        let isEditing = editingMessageID == messageKey
        let canSaveIdea = !isUser && !message.content.isEmpty && !message.aborted
            && precedingUserContext?.cfiRange.isEmpty == false && precedingUserContext?.cfiRange != "none"
        let canRegenerate = isLatestAssistant && !sending
            && (activeConversation?.serverBacked == true || activeConversation?.destination.source == .device || content.isDeviceAIContent)
            && messages.last(where: { $0.role == .user })?.retry != nil

        return HStack {
            if isUser { Spacer(minLength: 48) }
            VStack(alignment: isUser ? .trailing : .leading, spacing: 8) {
                if isUser {
                    userQuoteSection(message, messageKey: messageKey)
                }

                if isEditing {
                    VStack(alignment: .trailing, spacing: 8) {
                        TextField(bookDockText("编辑问题"), text: $editDraft, axis: .vertical)
                            .lineLimit(1...6)
                            .focused($editFieldFocused)
                            .textFieldStyle(.plain)
                            .padding(10)
                            .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        HStack(spacing: 10) {
                            Button(bookDockText("取消")) {
                                editingMessageID = nil
                                editDraft = ""
                            }
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            Button(bookDockText("重新生成")) {
                                submitEditedMessage(message)
                            }
                            .font(.caption.weight(.medium))
                            .disabled(editDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                        }
                    }
                    .padding(10)
                    .background(Color(.secondarySystemFill), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                } else if isUser {
                    userPromptText(message.content)
                        .font(.subheadline)
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .background(Color(.secondarySystemFill), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                        .contextMenu {
                            if !message.content.isEmpty {
                                Button {
                                    UIPasteboard.general.string = message.content
                                    showToast(bookDockText("已复制"))
                                } label: {
                                    Label(bookDockText("复制"), systemImage: "doc.on.doc")
                                }
                            }
                            if isLatestEditableUser {
                                Button {
                                    editingMessageID = messageKey
                                    editDraft = message.content
                                    editFieldFocused = true
                                } label: {
                                    Label(bookDockText("编辑并重新提问"), systemImage: "pencil")
                                }
                            }
                        }
                } else {
                    VStack(alignment: .leading, spacing: 6) {
                        AIMarkdownView(
                            content: message.content,
                            citations: message.citations,
                            onCitationTap: jumpToCitation
                        )

                        if message.aborted {
                            Text(bookDockText("已停止"))
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .contextMenu {
                        if !message.content.isEmpty {
                            Button {
                                UIPasteboard.general.string = message.content
                                showToast(bookDockText("已复制"))
                            } label: {
                                Label(bookDockText("复制"), systemImage: "doc.on.doc")
                            }
                        }
                        if canSaveIdea {
                            let saved = savedIdeaIDs.contains(messageKey)
                            Button {
                                saveAsIdea(message, key: messageKey, sourceContext: precedingUserContext)
                            } label: {
                                Label(
                                    saved ? bookDockText("已存为想法") : bookDockText("存为想法"),
                                    systemImage: saved ? "lightbulb.fill" : "lightbulb"
                                )
                            }
                            .disabled(saved)
                        }
                        if canRegenerate {
                            Button {
                                regenerateLatest()
                            } label: {
                                Label(bookDockText("重新生成"), systemImage: "arrow.clockwise")
                            }
                        }
                    }
                }

                if !isUser {
                    assistantFooter(message, messageKey: messageKey, isLatest: isLatestAssistant)
                }
            }
            if !isUser { Spacer(minLength: 32) }
        }
    }

    @ViewBuilder
    private func userQuoteSection(_ message: ReaderAIMessage, messageKey: String) -> some View {
        let selection = message.context?.selection.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let refs = message.context?.chapterReferences ?? []
        let total = (selection.isEmpty ? 0 : 1) + refs.count
        if total == 1 {
            if !selection.isEmpty {
                quoteChip(title: "「\(selection)」", systemImage: "text.quote") {
                    jumpToUserContext(message.context, chapterRef: nil)
                }
            } else if let ref = refs.first {
                quoteChip(title: ref.chapterTitle ?? bookDockText("第 \(ref.chapterIndex + 1) 章"), systemImage: "doc.text") {
                    jumpToUserContext(message.context, chapterRef: ref)
                }
            }
        } else if total > 1 {
            let expanded = expandedQuoteIDs.contains(messageKey)
            VStack(alignment: .trailing, spacing: 4) {
                Button {
                    if expanded { expandedQuoteIDs.remove(messageKey) }
                    else { expandedQuoteIDs.insert(messageKey) }
                } label: {
                    HStack(spacing: 4) {
                        Text(bookDockText("引用了 \(total) 处"))
                        Image(systemName: expanded ? "chevron.up" : "chevron.down")
                            .font(.caption2)
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Color(.tertiarySystemFill), in: Capsule())
                }
                .buttonStyle(.plain)

                if expanded {
                    VStack(alignment: .leading, spacing: 4) {
                        if !selection.isEmpty {
                            quoteChip(title: "「\(selection)」", systemImage: "text.quote") {
                                jumpToUserContext(message.context, chapterRef: nil)
                            }
                        }
                        ForEach(Array(refs.enumerated()), id: \.offset) { _, ref in
                            quoteChip(title: ref.chapterTitle ?? bookDockText("第 \(ref.chapterIndex + 1) 章"), systemImage: "doc.text") {
                                jumpToUserContext(message.context, chapterRef: ref)
                            }
                        }
                    }
                }
            }
        }
    }

    private func quoteChip(title: String, systemImage: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 4) {
                Image(systemName: systemImage)
                    .font(.caption2)
                Text(title)
                    .lineLimit(1)
            }
            .font(.caption)
            .foregroundStyle(.secondary)
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private func assistantFooter(_ message: ReaderAIMessage, messageKey: String, isLatest: Bool) -> some View {
        let hasBasis = !message.citations.isEmpty
        let basisExpanded = expandedBasisIDs.contains(messageKey)
        let showRevisions = isLatest && latestRevisions.count > 1
        let selectedRevIndex = max(0, latestRevisions.firstIndex { $0.selected || $0.id == message.id } ?? 0)

        if hasBasis || showRevisions {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 8) {
                    if hasBasis {
                        Button {
                            if basisExpanded { expandedBasisIDs.remove(messageKey) }
                            else { expandedBasisIDs.insert(messageKey) }
                        } label: {
                            HStack(spacing: 4) {
                                Text(bookDockText("依据 · \(message.citations.count) 条"))
                                Image(systemName: basisExpanded ? "chevron.up" : "chevron.down")
                                    .font(.caption2)
                            }
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Color(.tertiarySystemFill), in: Capsule())
                        }
                        .buttonStyle(.plain)
                    }

                    if showRevisions {
                        HStack(spacing: 2) {
                            Button {
                                selectRevision(latestRevisions[selectedRevIndex - 1])
                            } label: {
                                Image(systemName: "chevron.left")
                                    .font(.caption2.weight(.semibold))
                                    .frame(width: 22, height: 22)
                                    .contentShape(Rectangle())
                            }
                            .disabled(selectedRevIndex <= 0 || selectingRevision)
                            .accessibilityLabel(bookDockText("上一版本"))

                            Text("\(selectedRevIndex + 1)/\(latestRevisions.count)")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)

                            Button {
                                selectRevision(latestRevisions[selectedRevIndex + 1])
                            } label: {
                                Image(systemName: "chevron.right")
                                    .font(.caption2.weight(.semibold))
                                    .frame(width: 22, height: 22)
                                    .contentShape(Rectangle())
                            }
                            .disabled(selectedRevIndex >= latestRevisions.count - 1 || selectingRevision)
                            .accessibilityLabel(bookDockText("下一版本"))
                        }
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 3)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                    }
                }

                if hasBasis && basisExpanded {
                    VStack(alignment: .leading, spacing: 8) {
                        ForEach(Array(message.citations.enumerated()), id: \.offset) { idx, citation in
                            Button {
                                jumpToCitation(citation)
                            } label: {
                                HStack(alignment: .top, spacing: 8) {
                                    Text("\(idx + 1)")
                                        .font(.caption2.monospacedDigit().weight(.medium))
                                        .foregroundStyle(.secondary)
                                        .padding(.top, 2)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(citationLabel(citation))
                                            .font(.caption.weight(.medium))
                                            .foregroundStyle(.primary)
                                            .lineLimit(1)
                                        Text(citation.excerpt)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                            .lineLimit(2)
                                    }
                                    Spacer(minLength: 0)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                }
            }
        }
    }

    private func assistantPendingBubble(text: String, toolStatus: String?, completing: Bool) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 6) {
                if text.isEmpty {
                    HStack(spacing: 8) {
                        ProgressView()
                            .controlSize(.small)
                        Text(toolStatus ?? bookDockText("正在思考…"))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                } else {
                    AIMarkdownView(content: text)
                        .textSelection(.enabled)
                    if !completing {
                        HStack(spacing: 6) {
                            ProgressView()
                                .controlSize(.mini)
                            if let toolStatus {
                                Text(toolStatus)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            Spacer(minLength: 32)
        }
    }

    private func userPromptText(_ text: String) -> Text {
        let pattern = #"(\{SELTEXT\}|\{SELPARA\}|\{CHAPTER\})"#
        guard text.contains("{") else { return Text(text) }
        var attributed = AttributedString()
        let regex = try? NSRegularExpression(pattern: pattern)
        let ns = text as NSString
        let matches = regex?.matches(in: text, range: NSRange(location: 0, length: ns.length)) ?? []
        var cursor = 0
        for match in matches {
            if match.range.location > cursor {
                attributed.append(AttributedString(ns.substring(with: NSRange(location: cursor, length: match.range.location - cursor))))
            }
            let token = ns.substring(with: match.range)
            var badge = AttributedString(" \(token) ")
            badge.font = .caption.monospaced().weight(.medium)
            badge.backgroundColor = Color.primary.opacity(0.08)
            attributed.append(badge)
            cursor = match.range.location + match.range.length
        }
        if cursor < ns.length {
            attributed.append(AttributedString(ns.substring(from: cursor)))
        }
        return Text(attributed)
    }

    // MARK: - Composer

    private var composerBar: some View {
        VStack(alignment: .leading, spacing: 0) {
            if !sending && slashQuery != nil {
                slashMenu
            }

            Divider()

            if attachedSelection?.text?.isEmpty == false || !selectedChapterIndices.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        if let text = attachedSelection?.text, !text.isEmpty {
                            attachmentChip(text, systemImage: "text.quote", isSelection: true) {
                                attachedSelection = nil
                            }
                        }
                        ForEach(selectedChapterIndices, id: \.self) { idx in
                            let title = chapters.indices.contains(idx) ? chapters[idx].title : bookDockText("第 \(idx + 1) 章")
                            attachmentChip(title, systemImage: "doc.text") {
                                selectedChapterIndices.removeAll { $0 == idx }
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                }
            }

            VStack(spacing: 4) {
                TextField(bookDockText("向 AI 提问…"), text: $store.inputText, axis: .vertical)
                    .lineLimit(1...4)
                    .focused($composerFocused)
                    .padding(.horizontal, 12)
                    .padding(.top, 10)
                    .padding(.bottom, 4)
                    .disabled(accessDenied)

                HStack(spacing: 6) {
                    Button {
                        showChapterPicker = true
                    } label: {
                        Image(systemName: "paperclip")
                            .font(.body)
                            .foregroundStyle(selectedChapterIndices.isEmpty ? Color.secondary : Color.primary)
                            .frame(width: 36, height: 36)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(bookDockText("引用章节"))
                    .disabled(chapters.isEmpty)

                    Button {
                        showToolsSheet = true
                    } label: {
                        Image(systemName: "wrench.and.screwdriver")
                            .font(.subheadline)
                            .foregroundStyle(enabledToolCount == 0 ? Color.secondary : Color.primary)
                            .frame(width: 36, height: 36)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel(bookDockText("阅读工具"))
                    .accessibilityValue(
                        enabledToolCount == 0
                            ? bookDockText("已关闭")
                            : String(format: bookDockText("已开启 %lld 项"), enabledToolCount)
                    )

                    modelControl

                    Spacer(minLength: 4)

                    if sending && store.streamState?.completing != true {
                        Button(action: cancelCurrentGeneration) {
                            Image(systemName: "stop.circle.fill")
                                .font(.title2)
                                .foregroundStyle(.primary)
                                .frame(width: 40, height: 40)
                                .contentShape(Rectangle())
                        }
                        .accessibilityLabel(bookDockText("停止"))
                    } else {
                        Button(action: submitDraft) {
                            Image(systemName: "arrow.up.circle.fill")
                                .font(.title2)
                                .foregroundStyle(canSend && !trimmedDraft.isEmpty ? Color.primary : Color.secondary.opacity(0.45))
                                .frame(width: 40, height: 40)
                                .contentShape(Rectangle())
                        }
                        .disabled(!canSend || trimmedDraft.isEmpty)
                        .accessibilityLabel(bookDockText("发送"))
                    }
                }
                .padding(.horizontal, 6)
                .padding(.bottom, 4)
            }
            .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
        }
        .background(.regularMaterial)
    }

    @ViewBuilder
    private var modelControl: some View {
        if loadingCapabilities && activeOption == nil {
            HStack(spacing: 6) {
                ProgressView()
                    .controlSize(.mini)
                Text(bookDockText("模型加载中…"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .padding(.horizontal, 6)
        } else if options.count > 1 {
            Button {
                showModelPicker = true
            } label: {
                HStack(spacing: 5) {
                    AIBrandIcon(
                        name: activeOption?.name ?? currentModelLabel,
                        modelID: activeOption?.modelID,
                        provider: activeOption?.connectionName,
                        size: 18
                    )
                    Text(currentModelLabel)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    Image(systemName: "chevron.down")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 6)
                .frame(minHeight: 36)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(bookDockText("选择模型"))
            .accessibilityValue(currentModelLabel)
            .disabled(loadingCapabilities)
        } else {
            HStack(spacing: 5) {
                AIBrandIcon(
                    name: activeOption?.name ?? currentModelLabel,
                    provider: activeOption?.connectionName,
                    size: 18
                )
                Text(currentModelLabel)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .padding(.horizontal, 6)
        }
    }

    private func attachmentChip(_ title: String, systemImage: String, isSelection: Bool = false, remove: @escaping () -> Void) -> some View {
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
            .foregroundStyle(isSelection ? Color.primary : Color.primary)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(isSelection ? Color.primary.opacity(0.12) : Color(.tertiarySystemFill), in: Capsule())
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

    // MARK: - Actions & Data Flow

    private func citationLabel(_ citation: InstanceAICitation) -> String {
        if citation.sourceType == "annotation" {
            return citation.chapterTitle.isEmpty ? bookDockText("笔记") : citation.chapterTitle
        }
        if !citation.chapterTitle.isEmpty { return citation.chapterTitle }
        return bookDockText("第 \(citation.chapterIndex + 1) 章")
    }

    private func toolStatusLabel(_ tool: InstanceAIToolEvent?) -> String? {
        guard let tool, tool.phase == "start" else { return nil }
        switch tool.name {
        case "get_book_toc": return bookDockText("正在查看目录…")
        case "get_chapter_content":
            if let idx = tool.chapterIndex, idx >= 0 {
                return bookDockText("正在读取第 \(idx + 1) 章…")
            }
            return bookDockText("正在读取章节…")
        case "search_book": return bookDockText("正在检索书内内容…")
        case "list_annotations": return bookDockText("正在查看笔记…")
        case "search_annotations": return bookDockText("正在搜索笔记…")
        default: return bookDockText("正在调用工具…")
        }
    }

    private func jumpToCitation(_ citation: InstanceAICitation) {
        if let onJumpToCitation {
            let jumped = onJumpToCitation(citation)
            if !jumped {
                errorMessage = bookDockText("该处原文定位已失效，无法跳转")
            }
        }
    }

    private func jumpToUserContext(_ context: ReaderAIContext?, chapterRef: ReaderAIContext.ChapterReference?) {
        guard let onJumpToCitation else { return }
        let citation: InstanceAICitation
        if let chapterRef {
            citation = InstanceAICitation(
                id: "ctx-chapter-\(chapterRef.chapterIndex)",
                chapterIndex: chapterRef.chapterIndex,
                chapterId: "",
                chapterTitle: chapterRef.chapterTitle ?? "",
                startOffset: 0,
                endOffset: 0,
                excerpt: "",
                sourceType: "book",
                sourceCfi: nil,
                quote: nil,
                textBasis: nil,
                chapterHref: chapterRef.chapterHref,
                visibleTextVersion: nil,
                revisionId: nil
            )
        } else if let context {
            citation = InstanceAICitation(
                id: "ctx-selection",
                chapterIndex: context.chapterIndex,
                chapterId: "",
                chapterTitle: context.chapterTitle ?? "",
                startOffset: 0,
                endOffset: 0,
                excerpt: context.selection,
                sourceType: "book",
                sourceCfi: context.cfiRange,
                quote: context.selection,
                textBasis: nil,
                chapterHref: context.chapterHref,
                visibleTextVersion: nil,
                revisionId: nil
            )
        } else {
            return
        }
        if !onJumpToCitation(citation) {
            errorMessage = bookDockText("该处原文定位已失效，无法跳转")
        }
    }

    private func showToast(_ message: String) {
        toastTask?.cancel()
        withAnimation(.easeOut(duration: 0.18)) {
            toastMessage = message
        }
        toastTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(1.6))
            guard !Task.isCancelled else { return }
            withAnimation(.easeIn(duration: 0.18)) {
                toastMessage = nil
            }
        }
    }

    private func saveAsIdea(_ message: ReaderAIMessage, key: String, sourceContext: ReaderAIContext?) {
        guard let onSaveAsIdea else { return }
        do {
            try onSaveAsIdea(message.content, sourceContext)
            savedIdeaIDs.insert(key)
            showToast(bookDockText("已存为想法"))
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func requestModelSwitch(_ option: ReaderAIOption) {
        if let active = activeConversation,
           !active.messages.isEmpty,
           active.destination != option.destination {
            pendingModelSwitch = option
        } else {
            applyModelSwitch(option)
        }
    }

    private func applyModelSwitch(_ option: ReaderAIOption) {
        selectedOption = option
        explicitlySelected = true
        guard let active = activeConversation else { return }
        do {
            let switched = try ReaderAI.shared.switchModel(conversation: active, to: option)
            activeConversation = switched
            if let idx = conversations.firstIndex(where: { $0.id == switched.id }) {
                conversations[idx] = switched
            }
        } catch {
            errorMessage = error.localizedDescription
            return
        }
        if previewSeed == nil,
           active.serverBacked,
           let threadID = active.serverThreadID,
           let server,
           case let .instance(_, modelID, _) = option.destination {
            Task {
                _ = try? await server.updateAIThread(
                    threadID,
                    settings: .init(readingScope: readingScope, enabledTools: enabledTools, assistantModeId: assistantModeID),
                    modelID: modelID,
                    destinationID: option.destination.destinationID
                )
            }
        }
    }

    private func exportCurrentConversation() {
        let lines = messages.map { message -> String in
            let role = message.role == .user ? bookDockText("我") : bookDockText("AI 助手")
            return "## \(role)\n\n\(message.content)"
        }
        exportPayload = ExportPayload(text: lines.joined(separator: "\n\n---\n\n"))
    }

    private func loadInitialState() async {
        let alreadyLoaded = store.hasLoadedOnce
        reloadConversations()
        let rememberedID = ReaderAI.shared.lastActiveConversationID(content: content, account: server?.account)
        let needsColdThreadLoad = !alreadyLoaded && rememberedID != nil && activeConversation == nil && server != nil && !isLocalBook
        if needsColdThreadLoad {
            loadingInitialThreads = true
        }
        defer {
            loadingInitialThreads = false
            store.hasLoadedOnce = true
        }

        if !alreadyLoaded, let rememberedID, activeConversation == nil,
           let candidate = conversations.first(where: { $0.id == rememberedID }) {
            await loadConversationIfNeeded(candidate)
        }
        async let capsTask: Void = reloadCapabilities()
        async let threadsTask: Void = reloadServerThreadsIfNeeded()
        _ = await (capsTask, threadsTask)
        if !alreadyLoaded && activeConversation == nil,
           let rememberedID,
           let candidate = conversations.first(where: { $0.id == rememberedID }) {
            await loadConversationIfNeeded(candidate)
        } else if let current = activeConversation, current.serverBacked {
            // Silently revalidate cached thread or fetch if cold.
            await loadConversationIfNeeded(current, showLoading: current.messages.isEmpty)
        }
        if !Task.isCancelled, let activeConversation, activeConversation.pending != nil,
           activeOption != nil || (activeConversation.pending?.jobID != nil && !instanceStatusFailed) {
            await resumePending(activeConversation)
        }
    }

    private func reloadCapabilities(force: Bool = false) async {
        let account = server?.account
        let initialDeviceOpts = (try? ReaderAI.shared.deviceOptions(account: account)) ?? []
        let cached = server?.cachedAIStatus
        let awaitingInstance = account != nil && cached == nil && !instanceStatusFailed
        applyCapabilities(deviceOpts: initialDeviceOpts, status: cached, account: account, awaitingInstance: awaitingInstance)
        loadingCapabilities = awaitingInstance && activeOption == nil && !explicitlySelected
        defer { loadingCapabilities = false }
        guard let server, let account else { return }

        async let configTask: InstanceAIConfiguration? = try? server.aiConfiguration(force: force)
        async let statusTask = server.readerAIStatus(force: force)

        do {
            let status = try await statusTask
            guard !Task.isCancelled, server.account == account else { return }
            instanceStatusFailed = false
            accessDenied = false
            let currentDeviceOpts = (try? ReaderAI.shared.deviceOptions(account: account)) ?? initialDeviceOpts
            applyCapabilities(deviceOpts: currentDeviceOpts, status: status, account: account)
        } catch {
            guard !Task.isCancelled, server.account == account, !BookDockServer.isCancellation(error) else { return }
            instanceStatusFailed = true
            accessDenied = (error as? ServerError)?.deniesAccess == true
            if accessDenied || cached == nil {
                applyCapabilities(deviceOpts: initialDeviceOpts, status: nil, account: account)
            }
        }

        loadingCapabilities = false
        if let configuration = await configTask {
            await ReaderAI.shared.syncPersonalConnections(configuration: configuration, account: account, server: server)
            guard !Task.isCancelled, server.account == account else { return }
            let syncedDeviceOpts = (try? ReaderAI.shared.deviceOptions(account: account)) ?? initialDeviceOpts
            applyCapabilities(deviceOpts: syncedDeviceOpts, status: server.cachedAIStatus, account: account)
        }
    }

    private func applyCapabilities(deviceOpts: [ReaderAIOption], status: InstanceAIStatus?, account: ServerAccount?, awaitingInstance: Bool = false) {
        var instanceOpts: [ReaderAIOption] = []
        var loadedCommands: [CommandChoiceItem] = []

        var lastInstanceModel: String?
        if let account, let status {
            instanceOpts = ReaderAI.shared.instanceOptions(status: status, account: account)
            lastInstanceModel = status.lastUsedModelId
            assistantModes = status.modes
            if activeConversation == nil && !store.hasHydratedDefaultSettings {
                suppressSettingsPersist = true
                readingScope = status.lastUsedConversationSettings.readingScope
                enabledTools = status.lastUsedConversationSettings.enabledTools
                assistantModeID = status.lastUsedConversationSettings.assistantModeId
                store.hasHydratedDefaultSettings = true
                suppressSettingsPersist = false
            }
            loadedCommands = status.prompts.map {
                CommandChoiceItem(id: "instance:\($0.id)", command: $0, choice: .instance(account, $0.id))
            }
        } else if let localCommands = try? ReaderAI.shared.effectiveDeviceCommands() {
            loadedCommands = localCommands.map {
                CommandChoiceItem(id: "device:\($0.id)", command: $0, choice: .device($0.id))
            }
        }
        if status == nil {
            assistantModes = (try? ReaderAI.shared.effectiveDeviceAssistantModes()) ?? ReaderAI.builtInAssistantModes
            if !assistantModes.contains(where: { $0.id == assistantModeID }) {
                assistantModeID = assistantModes.first?.id ?? "assistant"
            }
        }

        // Deduplicate mirrored personal connections so the reader sees one entry per model.
        // Device books prefer the direct device credential; server books prefer the account gateway.
        let merged: [ReaderAIOption]
        if case .device = content {
            let deviceNames = Set(deviceOpts.map { "\($0.connectionName)|\($0.name)" })
            merged = deviceOpts + instanceOpts.filter { !deviceNames.contains("\($0.connectionName)|\($0.name)") }
        } else {
            let instanceNames = Set(instanceOpts.map { "\($0.connectionName)|\($0.name)" })
            merged = instanceOpts + deviceOpts.filter { !instanceNames.contains("\($0.connectionName)|\($0.name)") }
        }
        options = merged
        commands = loadedCommands

        if !explicitlySelected {
            selectedOption = try? ReaderAI.shared.defaultOption(
                content: content,
                device: deviceOpts,
                instance: instanceOpts,
                lastInstanceModel: lastInstanceModel,
                awaitingInstance: awaitingInstance
            )
        }
    }

    private func startNewConversation() {
        store.endStream()
        activeConversation = nil
        ReaderAI.shared.setLastActiveConversationID(nil, content: content, account: server?.account)
        latestRevisions = []
        errorMessage = nil
        editingMessageID = nil
    }

    private func applyConversationSettings(_ item: ReaderAIConversation) {
        suppressSettingsPersist = true
        defer { suppressSettingsPersist = false }
        if let settings = item.settings {
            readingScope = settings.readingScope
            enabledTools = settings.enabledTools
            if assistantModes.isEmpty || assistantModes.contains(where: { $0.id == settings.assistantModeId }) {
                assistantModeID = settings.assistantModeId
            }
            store.hydratedSettingsThreadID = item.id
        }
    }

    private func schedulePanelMemorySave() {
        guard previewSeed == nil else { return }
        panelMemorySaveTask?.cancel()
        let snapshot = ReaderAI.PanelMemory(
            inputText: inputText,
            selectedChapterIndices: selectedChapterIndices,
            attachedSelection: attachedSelection
        )
        let scopeContent = content
        let scopeAccount = server?.account
        panelMemorySaveTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(250))
            guard !Task.isCancelled else { return }
            ReaderAI.shared.savePanelMemory(snapshot, content: scopeContent, account: scopeAccount)
        }
    }

    private func persistConversationSettingsIfNeeded() {
        store.persistSettings()
    }

    private func renameConversation(_ item: ReaderAIConversation, to rawTitle: String) {
        let trimmed = rawTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        let previousTitle = item.title
        func applyTitle(_ title: String?) {
            if let idx = conversations.firstIndex(where: { $0.id == item.id }) {
                conversations[idx].title = title
            }
            if activeConversation?.id == item.id {
                activeConversation?.title = title
            }
        }
        applyTitle(trimmed)
        if previewSeed == nil && item.serverBacked, let threadID = item.serverThreadID, let server {
            Task { @MainActor in
                do {
                    _ = try await server.updateAIThread(threadID, title: trimmed)
                    server.invalidateAIThreadCaches(threadID: threadID)
                } catch {
                    applyTitle(previousTitle)
                    if !BookDockServer.isCancellation(error) {
                        errorMessage = BookDockServer.userFacingMessage(for: error)
                    }
                }
            }
            return
        }
        do {
            if previewSeed == nil {
                try ReaderAI.shared.renameLocalConversation(conversationID: item.id, title: trimmed)
            }
        } catch {
            applyTitle(previousTitle)
            if !BookDockServer.isCancellation(error) {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func selectConversation(_ item: ReaderAIConversation) {
        store.endStream()
        store.hydratedSettingsThreadID = nil
        activeConversation = item
        ReaderAI.shared.setLastActiveConversationID(item.id, content: content, account: server?.account)
        applyConversationSettings(item)
        latestRevisions = []
        errorMessage = nil
        editingMessageID = nil
        if item.serverBacked, item.messages.isEmpty {
            if let server, let threadID = item.serverThreadID,
               let cached = ReaderAI.shared.cachedServerThread(threadID: threadID, content: content, server: server, options: options) {
                activeConversation = cached
                applyConversationSettings(cached)
            }
            Task { await loadConversationIfNeeded(item) }
        } else {
            Task { await loadLatestRevisionsIfNeeded(item) }
            if item.pending != nil && (activeOption != nil || (item.pending?.jobID != nil && !instanceStatusFailed)) {
                Task { await resumePending(item) }
            }
        }
    }

    private func deleteConversation(_ item: ReaderAIConversation) {
        if previewSeed == nil && item.serverBacked, let threadID = item.serverThreadID, let server {
            Task {
                do {
                    try await ReaderAI.shared.deleteServerThread(threadID: threadID, server: server)
                    conversations.removeAll { $0.id == item.id }
                    if activeConversation?.id == item.id {
                        activeConversation = nil
                        ReaderAI.shared.setLastActiveConversationID(nil, content: content, account: server.account)
                        latestRevisions = []
                    }
                } catch {
                    if !BookDockServer.isCancellation(error) {
                        errorMessage = BookDockServer.userFacingMessage(for: error)
                    }
                }
            }
            return
        }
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
            activeConversation = nil
            ReaderAI.shared.setLastActiveConversationID(nil, content: content, account: server?.account)
            latestRevisions = []
        }
    }

    private func prepareDraft(_ item: CommandChoiceItem) {
        inputText = item.command.prompt
        draftedCommand = item
        composerFocused = true
        if (item.command.scope == .reading || item.command.prompt.contains("{CHAPTER}")),
           let currentChapterIndex,
           !selectedChapterIndices.contains(currentChapterIndex) {
            selectedChapterIndices.append(currentChapterIndex)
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
        selectedChapterIndices = []
    }

    private func send(prompt: String, commandChoice: ReaderAICommandChoice?, option: ReaderAIOption) {
        let selectionSnapshot = attachedSelection
        let chaptersSnapshot = selectedChapterIndices
        let includeCurrentChapter = currentChapterIndex.map { chaptersSnapshot.contains($0) } ?? false
        let previousInput = inputText
        let previousCommand = draftedCommand
        let previousSelection = attachedSelection
        let previousChapters = selectedChapterIndices

        let streamKey = activeConversation?.id ?? "new-\(UUID().uuidString)"
        let optimisticUser = ReaderAIMessage(
            id: "optimistic-\(UUID().uuidString)",
            role: .user,
            content: prompt,
            context: selectionSnapshot.flatMap { try? ReaderAIContext(selection: $0) }
        )
        store.beginStream(.send(userMessage: optimisticUser), conversationID: streamKey)
        clearSubmittedDraft(prompt)

        if let server, assistantModes.contains(where: { $0.id == assistantModeID }) {
            let scope = readingScope
            let tools = enabledTools
            let modeID = assistantModeID
            Task {
                try? await server.updateAIConversationSettings(.init(
                    readingScope: scope,
                    enabledTools: tools,
                    assistantModeId: modeID
                ))
            }
        }

        store.activeGenerationTask = Task { @MainActor in
            defer { store.endStream(for: streamKey) }
            do {
                let targetConversation: ReaderAIConversation
                if let current = activeConversation {
                    targetConversation = try ReaderAI.shared.ensureConversation(current, option: option)
                } else {
                    let created = try ReaderAI.shared.createConversation(
                        content: content,
                        option: option,
                        explicitlySelected: explicitlySelected
                    )
                    if store.activeStreamConversationID == streamKey {
                        activeConversation = created
                    }
                    if !conversations.contains(where: { $0.id == created.id }) {
                        conversations.insert(created, at: 0)
                    }
                    targetConversation = created
                }

                let updated = try await onSend(
                    targetConversation.id,
                    prompt,
                    selectionSnapshot,
                    includeCurrentChapter,
                    chaptersSnapshot,
                    commandChoice,
                    readingScope,
                    enabledTools,
                    assistantModeID,
                    assistantModes.first { $0.id == assistantModeID }?.prompt
                ) { job in
                    store.updateStream(job: job, toolStatus: toolStatusLabel(job.tool), conversationID: streamKey)
                }
                store.finishStream(with: updated, expectedConversationID: streamKey)
                ReaderAI.shared.setLastActiveConversationID(updated.id, content: content, account: server?.account)
                await loadLatestRevisionsIfNeeded(updated)
            } catch where BookDockServer.isCancellation(error) {
                store.endStream(for: streamKey)
                reloadConversations()
            } catch {
                store.endStream(for: streamKey)
                reloadConversations()
                if activeConversation?.pending?.message.content.trimmingCharacters(in: .whitespacesAndNewlines) != prompt,
                   inputText.isEmpty {
                    inputText = previousInput
                    draftedCommand = previousCommand
                    attachedSelection = previousSelection
                    selectedChapterIndices = previousChapters
                }
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func regenerateLatest() {
        guard previewSeed == nil, let conversation = activeConversation, !sending else { return }
        let streamKey = conversation.id
        store.beginStream(.regenerate, conversationID: streamKey)
        store.activeGenerationTask = Task { @MainActor in
            defer { store.endStream(for: streamKey) }
            do {
                let updated: ReaderAIConversation
                if conversation.destination.source == .device || content.isDeviceAIContent {
                    updated = try await ReaderAI.shared.regenerateLocal(
                        conversation: conversation, content: content, server: server,
                        assistantModeID: assistantModeID,
                        assistantModePrompt: assistantModes.first { $0.id == assistantModeID }?.prompt
                    ) { job in
                        store.updateStream(job: job, toolStatus: toolStatusLabel(job.tool), conversationID: streamKey)
                    }
                } else if let server {
                    updated = try await ReaderAI.shared.regenerate(conversation: conversation, content: content, server: server) { job in
                        store.updateStream(job: job, toolStatus: toolStatusLabel(job.tool), conversationID: streamKey)
                    }
                } else { throw ReaderServiceError.unavailable }
                store.finishStream(with: updated, expectedConversationID: streamKey)
                await loadLatestRevisionsIfNeeded(updated)
            } catch {
                store.endStream(for: streamKey)
                if !BookDockServer.isCancellation(error) { errorMessage = BookDockServer.userFacingMessage(for: error) }
            }
        }
    }

    private func submitEditedMessage(_ message: ReaderAIMessage) {
        let prompt = editDraft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !prompt.isEmpty else { return }
        guard previewSeed == nil, let conversation = activeConversation, let messageID = message.id else {
            editingMessageID = nil
            editDraft = ""
            return
        }
        editingMessageID = nil
        editDraft = ""
        let streamKey = conversation.id
        let editedUser = ReaderAIMessage(
            id: message.id,
            role: message.role,
            revisionGroupId: message.revisionGroupId,
            revision: message.revision,
            content: prompt,
            context: message.context,
            citations: message.citations,
            receipt: message.receipt,
            events: message.events,
            retry: message.retry,
            aborted: message.aborted,
            selected: message.selected
        )
        store.beginStream(.edit(messageID: messageID, editedUserMessage: editedUser), conversationID: streamKey)
        store.activeGenerationTask = Task { @MainActor in
            defer { store.endStream(for: streamKey) }
            do {
                let updated: ReaderAIConversation
                if conversation.destination.source == .device || content.isDeviceAIContent {
                    updated = try await ReaderAI.shared.editLocalAndRegenerate(
                        conversation: conversation, messageID: messageID, newPrompt: prompt,
                        content: content, server: server, assistantModeID: assistantModeID,
                        assistantModePrompt: assistantModes.first { $0.id == assistantModeID }?.prompt
                    ) { job in
                        store.updateStream(job: job, toolStatus: toolStatusLabel(job.tool), conversationID: streamKey)
                    }
                } else if let server {
                    updated = try await ReaderAI.shared.editAndRegenerate(
                        conversation: conversation, messageID: messageID, newPrompt: prompt,
                        content: content, server: server
                    ) { job in
                        store.updateStream(job: job, toolStatus: toolStatusLabel(job.tool), conversationID: streamKey)
                    }
                } else { throw ReaderServiceError.unavailable }
                store.finishStream(with: updated, expectedConversationID: streamKey)
                await loadLatestRevisionsIfNeeded(updated)
            } catch {
                store.endStream(for: streamKey)
                if !BookDockServer.isCancellation(error) { errorMessage = BookDockServer.userFacingMessage(for: error) }
            }
        }
    }

    private func selectRevision(_ revision: InstanceAIMessageRevision) {
        guard previewSeed == nil,
              let conversation = activeConversation else { return }
        if !conversation.serverBacked {
            do {
                let updated = try ReaderAI.shared.selectLocalRevision(conversationID: conversation.id, revisionID: revision.id, content: content)
                activeConversation = updated
                if let idx = conversations.firstIndex(where: { $0.id == updated.id }) { conversations[idx] = updated }
                latestRevisions = []
                Task { await loadLatestRevisionsIfNeeded(updated) }
            } catch { errorMessage = error.localizedDescription }
            return
        }
        guard let threadID = conversation.serverThreadID, let server else { return }

        // Optimistically switch the visible reply and revision indicator immediately.
        let previousConversation = conversation
        let previousRevisions = latestRevisions
        var optimistic = conversation
        if let lastAssistantIdx = optimistic.messages.lastIndex(where: { $0.role == .assistant }) {
            let old = optimistic.messages[lastAssistantIdx]
            optimistic.messages[lastAssistantIdx] = ReaderAIMessage(
                id: revision.id,
                role: .assistant,
                revisionGroupId: revision.revisionGroupId,
                revision: revision.revision,
                content: revision.content,
                context: old.context,
                citations: revision.citations,
                receipt: old.receipt,
                events: revision.events,
                retry: old.retry,
                aborted: revision.aborted,
                selected: true
            )
        }
        activeConversation = optimistic
        if let idx = conversations.firstIndex(where: { $0.id == optimistic.id }) {
            conversations[idx] = optimistic
        }
        latestRevisions = latestRevisions.map { item in
            InstanceAIMessageRevision(
                id: item.id,
                revisionGroupId: item.revisionGroupId,
                revision: item.revision,
                content: item.content,
                citations: item.citations,
                events: item.events,
                createdAt: item.createdAt,
                aborted: item.aborted,
                selected: item.id == revision.id
            )
        }

        store.revisionSyncTask?.cancel()
        store.revisionSyncTask = Task { @MainActor in
            do {
                _ = try await ReaderAI.shared.selectRevision(threadID: threadID, messageID: revision.id, server: server)
                guard !Task.isCancelled else { return }
                server.invalidateAIThreadCaches(threadID: threadID)
            } catch {
                guard !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
                activeConversation = previousConversation
                if let idx = conversations.firstIndex(where: { $0.id == previousConversation.id }) {
                    conversations[idx] = previousConversation
                }
                latestRevisions = previousRevisions
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func loadLatestRevisionsIfNeeded(_ conversation: ReaderAIConversation) async {
        guard previewSeed == nil,
              let last = conversation.messages.last(where: { $0.role == .assistant }),
              let groupID = last.revisionGroupId else {
            latestRevisions = []
            return
        }
        if !conversation.serverBacked {
            let groupMessages = conversation.messages.filter { $0.role == .assistant && $0.revisionGroupId == groupID }
            let hasExplicitSelected = groupMessages.contains { $0.selected == true }
            latestRevisions = groupMessages.compactMap { message in
                guard let id = message.id, let revision = message.revision else { return nil }
                let isSelected = hasExplicitSelected ? (message.selected == true) : (id == groupMessages.last?.id)
                return InstanceAIMessageRevision(id: id, revisionGroupId: groupID, revision: revision,
                                                 content: message.content, citations: message.citations,
                                                 events: message.events, createdAt: Int(Date().timeIntervalSince1970 * 1000),
                                                 aborted: message.aborted, selected: isSelected)
            }
            return
        }
        guard let threadID = conversation.serverThreadID, let server, let messageID = last.id else {
            latestRevisions = []
            return
        }
        guard let revisions = try? await ReaderAI.shared.revisions(threadID: threadID, messageID: messageID, server: server) else {
            return
        }
        guard !Task.isCancelled, activeConversation?.id == conversation.id else { return }
        latestRevisions = revisions
    }

    private func resumePending(_ conversation: ReaderAIConversation) async {
        guard previewSeed == nil, !sending else { return }
        let streamKey = conversation.id
        store.beginStream(.resume, conversationID: streamKey)
        defer { store.endStream(for: streamKey) }
        do {
            let updated = try await ReaderAI.shared.resume(
                conversationID: conversation.id,
                content: content,
                server: server
            ) { job in
                store.updateStream(job: job, toolStatus: toolStatusLabel(job.tool), conversationID: streamKey)
            }
            store.finishStream(with: updated, expectedConversationID: streamKey)
            await loadLatestRevisionsIfNeeded(updated)
        } catch where BookDockServer.isCancellation(error) {
            store.endStream(for: streamKey)
            reloadConversations()
        } catch {
            store.endStream(for: streamKey)
            reloadConversations()
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func reloadConversations() {
        let local = (try? ReaderAI.shared.conversations(content: content, account: server?.account)) ?? []
        var remote = conversations.filter(\.serverBacked)
        if let active = activeConversation, active.serverBacked {
            if let idx = remote.firstIndex(where: { $0.id == active.id }) {
                if remote[idx].messages.isEmpty && !active.messages.isEmpty {
                    remote[idx] = active
                }
            } else {
                remote.append(active)
            }
        }
        let remoteIDs = Set(remote.compactMap(\.serverThreadID))
        let localFiltered = local.filter { conv in
            guard let threadID = conv.serverThreadID else { return true }
            return !remoteIDs.contains(threadID) || conv.pending != nil
        }
        let id = activeConversation?.id
        let merged = (localFiltered + remote).sorted { ($0.updatedAt ?? 0) > ($1.updatedAt ?? 0) }
        conversations = merged
        if let id, let updated = merged.first(where: { $0.id == id }) {
            if !updated.messages.isEmpty || activeConversation?.messages.isEmpty != false {
                activeConversation = updated
            }
        } else if id == nil {
            activeConversation = nil
        }
    }

    private func reloadServerThreadsIfNeeded() async {
        guard previewSeed == nil, case .server = content, let server else { return }
        guard let threads = try? await ReaderAI.shared.serverThreads(content: content, server: server, options: options) else { return }
        guard !Task.isCancelled else { return }
        let local = (try? ReaderAI.shared.conversations(content: content, account: server.account)) ?? []
        let existingByID = Dictionary(conversations.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let hydratedThreads = threads.map { summary -> ReaderAIConversation in
            let existing = (activeConversation?.id == summary.id ? activeConversation : nil) ?? existingByID[summary.id]
            guard let existing, !existing.messages.isEmpty || existing.pending != nil else { return summary }
            var merged = summary
            merged.messages = existing.messages
            merged.pending = existing.pending
            merged.acknowledgement = existing.acknowledgement
            if let existingSettings = existing.settings {
                merged.settings = existingSettings
            }
            return merged
        }
        let remoteIDs = Set(hydratedThreads.compactMap(\.serverThreadID))
        let localOnly = local.filter { conv in
            guard let threadID = conv.serverThreadID else { return true }
            return !remoteIDs.contains(threadID) || conv.pending != nil
        }
        let merged = (localOnly + hydratedThreads).sorted { ($0.updatedAt ?? 0) > ($1.updatedAt ?? 0) }
        let currentID = activeConversation?.id
        conversations = merged
        if let currentID, let existing = merged.first(where: { $0.id == currentID }) {
            activeConversation = existing
        }
    }

    private func loadConversationIfNeeded(_ item: ReaderAIConversation, showLoading: Bool = true) async {
        guard previewSeed == nil, item.serverBacked, let threadID = item.serverThreadID, let server else {
            activeConversation = item
            return
        }
        if showLoading && item.messages.isEmpty {
            loadingConversationID = item.id
        }
        defer {
            if loadingConversationID == item.id {
                loadingConversationID = nil
            }
        }
        do {
            let restored = try await ReaderAI.shared.restoreServerThread(
                threadID: threadID, content: content, server: server, options: options
            )
            guard !Task.isCancelled else { return }
            if let index = conversations.firstIndex(where: { $0.id == item.id }) {
                conversations[index] = restored
            }
            if activeConversation?.id == item.id || activeConversation == nil {
                activeConversation = restored
                ReaderAI.shared.setLastActiveConversationID(restored.id, content: content, account: server.account)
                if store.hydratedSettingsThreadID != restored.id {
                    applyConversationSettings(restored)
                }
            }
            await loadLatestRevisionsIfNeeded(restored)
        } catch {
            guard !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func retryConnection() {
        guard previewSeed == nil else { return }
        Task {
            await reloadCapabilities(force: true)
            await reloadServerThreadsIfNeeded()
            if let activeConversation, activeConversation.pending != nil {
                await resumePending(activeConversation)
            }
        }
    }

    private func openSettings() {
        if previewSeed == nil { showSettings = true }
    }

    private func cancelCurrentGeneration() {
        store.activeGenerationTask?.cancel()
        store.activeGenerationTask = nil
        let targetConversation = activeConversation
        store.endStream()
        guard let conversation = targetConversation else { return }
        Task {
            do {
                try await ReaderAI.shared.cancel(conversationID: conversation.id, content: content, server: server)
                reloadConversations()
            } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }
}

// MARK: - Previews

#Preview("AI 助手 - 对话与依据") {
    let connID = UUID()
    let modelID = UUID()
    let option = ReaderAIOption(
        destination: .device(connectionID: connID, destinationID: "dest-1", modelID: modelID, upstreamID: "gpt-4o-mini"),
        name: "GPT-4o mini",
        connectionName: "OpenAI"
    )
    let citation = InstanceAICitation(
        id: "c1",
        chapterIndex: 0,
        chapterId: "ch-1",
        chapterTitle: "第一章 · 启程",
        startOffset: 0,
        endOffset: 24,
        excerpt: "真正的理解往往发生在反复对照原文的时刻。"
    )
    let conversation = ReaderAIConversation(
        id: "conv-1",
        scopeKey: "preview",
        destination: option.destination,
        title: "总结第一章核心观点",
        modelName: option.name,
        messages: [
            ReaderAIMessage(id: "u1", role: .user, content: "帮我总结这一章的核心观点", context: try? ReaderAIContext(selection: ReaderAnchor(cfi: "epubcfi(/6/2)", text: "真正的理解往往发生在反复对照原文的时刻。", chapter: "第一章"))),
            ReaderAIMessage(id: "a1", role: .assistant, content: "本章强调了精读与对照原文的重要性【1】。", citations: [citation]),
        ]
    )
    ReaderAIChatSheet(
        content: .device(bookID: UUID(), revisionID: "preview"),
        server: nil,
        initialSelection: nil,
        previewSeed: ReaderAIChatPreviewSeed(
            options: [option],
            selectedOption: option,
            commands: [],
            conversations: [conversation],
            activeConversation: conversation,
            attachedSelection: nil,
            chapters: [
                .init(title: "第一章 · 启程", href: "ch1.xhtml", depth: 0),
                .init(title: "1.1 缘起", href: "ch1.xhtml#s1", depth: 1),
                .init(title: "第二章 · 深入", href: "ch2.xhtml", depth: 0),
            ],
            currentChapterIndex: 0,
            assistantModes: [
                .init(id: "assistant", name: "助理", prompt: "", builtIn: true),
                .init(id: "tutor", name: "导读", prompt: "", builtIn: false),
            ]
        ),
        onSend: { _, _, _, _, _, _, _, _, _, _, _ in conversation }
    )
}

#Preview("AI 助手 - 空态") {
    let option = ReaderAIOption(
        destination: .device(connectionID: UUID(), destinationID: "dest-1", modelID: UUID(), upstreamID: "gpt-4o-mini"),
        name: "GPT-4o mini",
        connectionName: "OpenAI"
    )
    ReaderAIChatSheet(
        content: .device(bookID: UUID(), revisionID: "preview"),
        server: nil,
        initialSelection: nil,
        previewSeed: ReaderAIChatPreviewSeed(
            options: [option],
            selectedOption: option,
            commands: [],
            conversations: [],
            activeConversation: nil
        ),
        onSend: { _, _, _, _, _, _, _, _, _, _, _ in
            ReaderAIConversation(id: "c1", scopeKey: "preview", destination: option.destination)
        }
    )
}

#Preview("AI 助手 - 恢复与失败态") {
    let destination = ReaderAIDestination.device(
        connectionID: UUID(), destinationID: "missing-dest", modelID: UUID(), upstreamID: "gpt-4o-mini"
    )
    let conversation = ReaderAIConversation(
        id: "conv-recovery",
        scopeKey: "preview",
        destination: destination,
        title: "中断的对话",
        modelName: "已删除模型",
        messages: [
            ReaderAIMessage(id: "u1", role: .user, content: "帮我梳理第二章的人物关系"),
        ]
    )
    ReaderAIChatSheet(
        content: .device(bookID: UUID(), revisionID: "preview"),
        server: nil,
        initialSelection: nil,
        previewSeed: ReaderAIChatPreviewSeed(
            options: [],
            selectedOption: nil,
            commands: [],
            conversations: [conversation],
            activeConversation: conversation
        ),
        onSend: { _, _, _, _, _, _, _, _, _, _, _ in conversation }
    )
}

#Preview("AI 助手 - 多版本与整书范围") {
    let option = ReaderAIOption(
        destination: .device(connectionID: UUID(), destinationID: "dest-1", modelID: UUID(), upstreamID: "gpt-4o-mini"),
        name: "GPT-4o mini",
        connectionName: "OpenAI"
    )
    let citation = InstanceAICitation(
        id: "c1", chapterIndex: 1, chapterId: "ch-2", chapterTitle: "第二章 · 深入",
        startOffset: 0, endOffset: 30, excerpt: "线索在第二章末段首次收束。"
    )
    let conversation = ReaderAIConversation(
        id: "conv-revisions",
        scopeKey: "preview",
        destination: option.destination,
        title: "多版本回答",
        modelName: option.name,
        messages: [
            ReaderAIMessage(id: "u1", role: .user, content: "这一段伏笔呼应了哪里？"),
            ReaderAIMessage(id: "a1", role: .assistant, revisionGroupId: "grp-1", revision: 1, content: "第一版回答：呼应了第一章开头。", selected: false),
            ReaderAIMessage(id: "a2", role: .assistant, revisionGroupId: "grp-1", revision: 2, content: "第二版回答：线索在第二章末段首次收束【1】。", citations: [citation], selected: true),
        ]
    )
    ReaderAIChatSheet(
        content: .device(bookID: UUID(), revisionID: "preview"),
        server: nil,
        initialSelection: nil,
        previewSeed: ReaderAIChatPreviewSeed(
            options: [option],
            selectedOption: option,
            commands: [],
            conversations: [conversation],
            activeConversation: conversation,
            chapters: [
                .init(title: "第一章 · 启程", href: "ch1.xhtml", depth: 0),
                .init(title: "第二章 · 深入", href: "ch2.xhtml", depth: 0),
            ],
            currentChapterIndex: 0,
            readingScope: "full_book"
        ),
        onSend: { _, _, _, _, _, _, _, _, _, _, _ in conversation }
    )
}
