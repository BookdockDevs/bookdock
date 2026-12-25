import SwiftUI

struct AIProviderPreset: Identifiable, Hashable {
    let id: String
    let name: String
    let dialect: DeviceAIConnection.Dialect
    let defaultBaseURL: String
    let requiresAPIKey: Bool

    static let catalog: [AIProviderPreset] = [
        AIProviderPreset(id: "openai", name: "OpenAI", dialect: .openAI, defaultBaseURL: "https://api.openai.com/v1", requiresAPIKey: true),
        AIProviderPreset(id: "anthropic", name: "Claude", dialect: .anthropic, defaultBaseURL: "https://api.anthropic.com", requiresAPIKey: true),
        AIProviderPreset(id: "gemini", name: "Gemini", dialect: .gemini, defaultBaseURL: "https://generativelanguage.googleapis.com", requiresAPIKey: true),
        AIProviderPreset(id: "deepseek", name: "DeepSeek", dialect: .openAI, defaultBaseURL: "https://api.deepseek.com", requiresAPIKey: true),
        AIProviderPreset(id: "qwen", name: "通义千问", dialect: .openAI, defaultBaseURL: "https://dashscope.aliyuncs.com/compatible-mode/v1", requiresAPIKey: true),
        AIProviderPreset(id: "glm", name: "智谱 GLM", dialect: .openAI, defaultBaseURL: "https://open.bigmodel.cn/api/paas/v4", requiresAPIKey: true),
        AIProviderPreset(id: "moonshot", name: "Kimi", dialect: .openAI, defaultBaseURL: "https://api.moonshot.cn/v1", requiresAPIKey: true),
        AIProviderPreset(id: "openrouter", name: "OpenRouter", dialect: .openAI, defaultBaseURL: "https://openrouter.ai/api/v1", requiresAPIKey: true),
        AIProviderPreset(id: "siliconflow", name: "SiliconFlow", dialect: .openAI, defaultBaseURL: "https://api.siliconflow.cn/v1", requiresAPIKey: true),
        AIProviderPreset(id: "minimax", name: "MiniMax", dialect: .openAI, defaultBaseURL: "https://api.minimaxi.com/v1", requiresAPIKey: true),
        AIProviderPreset(id: "mimo", name: "MiMo", dialect: .openAI, defaultBaseURL: "https://api.xiaomimimo.com/v1", requiresAPIKey: true),
        AIProviderPreset(id: "ollama", name: "Ollama", dialect: .ollama, defaultBaseURL: "http://localhost:11434", requiresAPIKey: false),
        AIProviderPreset(id: "lmstudio", name: "LM Studio", dialect: .openAI, defaultBaseURL: "http://localhost:1234/v1", requiresAPIKey: false),
    ]

    static func preset(for id: String) -> AIProviderPreset? {
        catalog.first { $0.id == id }
    }
}

struct AISettingsPreviewState {
    var deviceConnections: [DeviceAIConnection] = []
    var deviceModels: [DeviceAIModel] = []
    var deviceCommands: [ReaderAICommand] = []
    var serverConnections: [InstanceAIConnection] = []
    var serverModels: [InstanceAIModel] = []
    var serverCommands: [ReaderAICommand] = []
    var usingServerCommands = false
    var awaitingConfiguration = false
}

struct AISettingsView: View {
    let server: BookDockServer?
    private let previewState: AISettingsPreviewState?
    private let account: ServerAccount?

    @State private var deviceConnections: [DeviceAIConnection] = []
    @State private var deviceModels: [DeviceAIModel] = []
    @State private var deviceCommands: [ReaderAICommand] = []
    @State private var cloudConfiguration: InstanceAIConfiguration?
    @State private var providerPresets: [AIProviderPreset] = AIProviderPreset.catalog
    @State private var localLoaded = false
    @State private var localLoadError: String?
    @State private var cloudLoadError: String?
    @State private var missingLocalBuiltIns = false
    @State private var loading = false
    @State private var loadID = UUID()
    @State private var busy = false

    private enum PendingDeleteConnection: Identifiable {
        case server(InstanceAIConnection)
        case device(DeviceAIConnection)

        var id: String {
            switch self {
            case .server(let connection): return "server:\(connection.id)"
            case .device(let connection): return "device:\(connection.id.uuidString)"
            }
        }

        var name: String {
            switch self {
            case .server(let connection): return connection.name.isEmpty ? connection.provider : connection.name
            case .device(let connection): return connection.name
            }
        }
    }

    @State private var creatingPreset: AIProviderPreset?
    @State private var showProviderPicker = false
    @State private var pendingDeleteConnection: PendingDeleteConnection?
    @State private var editingCommand: (command: ReaderAICommand, isServer: Bool)?
    @State private var creatingCommand = false
    @State private var statusMessage: String?
    @State private var errorMessage: String?
    @Environment(\.showBookDockToast) private var showToast

    init(server: BookDockServer?, previewState: AISettingsPreviewState? = nil) {
        self.server = server
        self.previewState = previewState
        account = server?.account
        _cloudConfiguration = State(initialValue: server?.cachedAIConfiguration)
        if let previewState {
            _deviceConnections = State(initialValue: previewState.deviceConnections)
            _deviceModels = State(initialValue: previewState.deviceModels)
            _deviceCommands = State(initialValue: previewState.deviceCommands)
            _localLoaded = State(initialValue: !previewState.awaitingConfiguration)
            if !previewState.awaitingConfiguration {
                _cloudConfiguration = State(initialValue: .init(
                    connections: previewState.serverConnections, models: previewState.serverModels, prompts: previewState.serverCommands,
                    modes: [], lastUsedConversationSettings: .init(readingScope: "to_here", enabledTools: ReaderAI.serverToolNames, assistantModeId: "assistant")
                ))
            }
        }
    }

    private var isLoggedIn: Bool {
        account != nil && server?.account == account
    }

    private var resolvedCloudConfiguration: InstanceAIConfiguration? {
        cloudConfiguration ?? (previewState == nil && isLoggedIn ? server?.cachedAIConfiguration : nil)
    }

    private var usingServerCommands: Bool { previewState?.usingServerCommands ?? isLoggedIn }
    private var serverConnections: [InstanceAIConnection] { resolvedCloudConfiguration?.connections ?? [] }
    private var serverModels: [InstanceAIModel] { resolvedCloudConfiguration?.models ?? [] }
    private var serverCommands: [ReaderAICommand] { resolvedCloudConfiguration?.prompts ?? [] }
    private var commandsLoaded: Bool { usingServerCommands ? resolvedCloudConfiguration != nil : localLoaded }

    private var activeCommands: [ReaderAICommand] {
        usingServerCommands ? serverCommands : deviceCommands
    }

    private var showRestoreCommandsButton: Bool {
        guard commandsLoaded else { return false }
        if usingServerCommands {
            return serverCommands.filter { $0.builtIn == true }.count < ReaderAI.builtInCommands.count
        }
        return missingLocalBuiltIns
    }

    var body: some View {
        List {
            connectionsSection
            commandsSection
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("AI 助手"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if busy || loading {
                    ProgressView()
                }
                Button {
                    showProviderPicker = true
                } label: {
                    Image(systemName: "plus")
                }
                .disabled(busy)
                .accessibilityLabel(bookDockText("添加供应商"))
            }
        }
        .task {
            guard previewState == nil else { return }
            await reload()
        }
        .task {
            guard previewState == nil, isLoggedIn, let server,
                  let providers = try? await server.aiProviders(), !providers.isEmpty else { return }
            providerPresets = providers.map { remote in
                let fallback = AIProviderPreset.preset(for: remote.id)
                return AIProviderPreset(
                    id: remote.id,
                    name: remote.name ?? fallback?.name ?? remote.id,
                    dialect: fallback?.dialect ?? DeviceAIConnection.Dialect.fromServerKind(remote.kind),
                    defaultBaseURL: remote.defaultBaseUrl ?? fallback?.defaultBaseURL ?? "https://api.openai.com/v1",
                    requiresAPIKey: remote.requiresApiKey ?? fallback?.requiresAPIKey ?? true
                )
            }
        }
        .refreshable {
            guard previewState == nil else { return }
            await reload(force: true, userInitiated: true)
        }
        .sheet(isPresented: $showProviderPicker) {
            AIProviderPickerSheet(presets: providerPresets) { preset in
                showProviderPicker = false
                creatingPreset = preset
            }
        }
        .sheet(item: $creatingPreset) { preset in
            AIConnectionCreateSheet(
                preset: preset,
                presets: providerPresets,
                canSaveToServer: isLoggedIn,
                server: server,
                onDismiss: { creatingPreset = nil }
            ) {
                await reload()
            }
        }
        .sheet(isPresented: $creatingCommand) {
            AICommandEditorSheet(
                initial: nil,
                saveToServer: usingServerCommands,
                server: server,
                onDismiss: { creatingCommand = false }
            ) {
                await reload()
            }
        }
        .sheet(item: Binding(
            get: { editingCommand.map { CommandEditItem(command: $0.command, isServer: $0.isServer) } },
            set: { if $0 == nil { editingCommand = nil } }
        )) { item in
            AICommandEditorSheet(
                initial: item.command,
                saveToServer: item.isServer,
                server: server,
                onDismiss: { editingCommand = nil }
            ) {
                await reload()
            }
        }
        .confirmationDialog(
            bookDockText("删除 AI 供应商？"),
            isPresented: Binding(get: { pendingDeleteConnection != nil }, set: { if !$0 { pendingDeleteConnection = nil } }),
            titleVisibility: .visible,
            presenting: pendingDeleteConnection
        ) { target in
            Button(bookDockText("删除"), role: .destructive) {
                deleteConnection(target)
            }
            Button(bookDockText("取消"), role: .cancel) {}
        } message: { target in
            Text(target.name)
        }
        .alert(bookDockText("书坞"), isPresented: Binding(get: { statusMessage != nil }, set: { if !$0 { statusMessage = nil } })) {
            Button(bookDockText("好"), role: .cancel) { statusMessage = nil }
        } message: {
            Text(statusMessage ?? "")
        }
        .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button(bookDockText("好"), role: .cancel) { errorMessage = nil }
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private var visibleDeviceConnections: [DeviceAIConnection] {
        let serverIDs = Set(serverConnections.map(\.id))
        return deviceConnections.filter { connection in
            guard let remoteID = connection.remoteID else { return true }
            return !serverIDs.contains(remoteID)
        }
    }

    private var connectionsSection: some View {
        Section {
            if serverConnections.isEmpty && visibleDeviceConnections.isEmpty && localLoaded
                && (!isLoggedIn || resolvedCloudConfiguration != nil) && localLoadError == nil && cloudLoadError == nil {
                ContentUnavailableView {
                    Label(bookDockText("暂无 AI 供应商"), systemImage: "sparkles")
                } description: {
                    Text(bookDockText("添加 AI 供应商后，可在阅读器中使用 AI 问答与划词解析。"))
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
            } else {
                ForEach(serverConnections) { connection in
                    let models = serverModels.filter { $0.connectionId == connection.id }
                    NavigationLink {
                        AIConnectionDetailView(
                            target: .server(connection),
                            deviceModels: [],
                            serverModels: models,
                            presets: providerPresets,
                            server: server,
                            onChanged: { await reload(force: true) }
                        )
                    } label: {
                        connectionRowLabel(
                            title: connection.name.isEmpty ? providerDisplayName(connection.provider) : connection.name,
                            provider: connection.provider,
                            badge: connection.mine ? nil : bookDockText("共享"),
                            subtitle: connectionSubtitle(
                                provider: providerDisplayName(connection.provider),
                                endpoint: connection.baseUrl,
                                modelCount: models.count
                            )
                        )
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        if connection.mine {
                            Button(bookDockText("删除"), role: .destructive) {
                                pendingDeleteConnection = .server(connection)
                            }
                        }
                    }
                }

                ForEach(visibleDeviceConnections) { connection in
                    let models = deviceModels.filter { $0.connectionID == connection.id }
                    NavigationLink {
                        AIConnectionDetailView(
                            target: .device(connection),
                            deviceModels: models,
                            serverModels: [],
                            presets: providerPresets,
                            server: server,
                            onChanged: { await reload(force: true) }
                        )
                    } label: {
                        connectionRowLabel(
                            title: connection.name,
                            provider: connection.dialect.displayName,
                            badge: isLoggedIn ? bookDockText("仅本机") : nil,
                            subtitle: connectionSubtitle(
                                provider: connection.dialect.displayName,
                                endpoint: connection.endpoint.host ?? connection.endpoint.absoluteString,
                                modelCount: models.count
                            )
                        )
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                        Button(bookDockText("删除"), role: .destructive) {
                            pendingDeleteConnection = .device(connection)
                        }
                    }
                }
            }

            if let error = cloudLoadError ?? localLoadError,
               serverConnections.isEmpty && visibleDeviceConnections.isEmpty {
                loadFailure(error)
            } else if !localLoaded || (isLoggedIn && resolvedCloudConfiguration == nil && cloudLoadError == nil) {
                DelayedLoadingView(active: true) {
                    ProgressView()
                        .frame(maxWidth: .infinity, alignment: .center)
                }
            }

            Button {
                showProviderPicker = true
            } label: {
                Label(bookDockText("添加供应商"), systemImage: "plus")
            }
        } header: {
            Text(bookDockText("AI 供应商"))
        }
    }

    private func deleteConnection(_ target: PendingDeleteConnection) {
        pendingDeleteConnection = nil
        runBusy {
            switch target {
            case .server(let connection):
                guard let server else { return }
                let _: ServiceJSON? = try await server.manageReaderService(
                    .aiConnections,
                    method: "DELETE",
                    path: [connection.id]
                )
            case .device(let connection):
                try ReaderAI.shared.deleteConnection(connection.id)
            }
            await reload()
        }
    }

    private func connectionRowLabel(title: String, provider: String, badge: String?, subtitle: String) -> some View {
        HStack(spacing: 12) {
            AIBrandIcon(name: title, provider: provider, size: 32)
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(title)
                        .foregroundStyle(.primary)
                    if let badge {
                        scopeBadge(badge)
                    }
                }
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .padding(.vertical, 2)
    }

    private func connectionSubtitle(provider: String, endpoint: String?, modelCount: Int) -> String {
        let countText = String(format: bookDockText("%lld 个模型"), modelCount)
        if let endpoint, !endpoint.isEmpty {
            return "\(provider) · \(endpoint) · \(countText)"
        }
        return "\(provider) · \(countText)"
    }

    private var commandsSection: some View {
        Section {
            if !commandsLoaded {
                if (usingServerCommands ? cloudLoadError : localLoadError) == nil {
                    ProgressView()
                }
            } else if activeCommands.isEmpty {
                Text(bookDockText("暂无快捷指令"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(activeCommands) { command in
                    commandRow(
                        command,
                        isServer: usingServerCommands,
                        editable: usingServerCommands ? (command.mine != false) : true
                    )
                }
                .onMove(perform: moveCommands)
            }

            Button {
                creatingCommand = true
            } label: {
                Label(bookDockText("新建快捷指令"), systemImage: "plus")
            }
            .disabled(!commandsLoaded || busy)

            if showRestoreCommandsButton {
                Button {
                    restoreDefaultCommands()
                } label: {
                    Label(bookDockText("恢复默认指令"), systemImage: "arrow.counterclockwise")
                }
            }
        } header: {
            Text(bookDockText("快捷指令"))
        }
    }

    private func commandRow(_ command: ReaderAICommand, isServer: Bool, editable: Bool) -> some View {
        HStack(spacing: 12) {
            Button {
                guard editable else { return }
                editingCommand = (command, isServer)
            } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(command.name)
                        .foregroundStyle(.primary)
                    Text(command.prompt)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Toggle("", isOn: Binding(
                get: { command.enabled },
                set: { next in
                    runBusy {
                        if isServer {
                            guard let server else { throw ServerError.status(401) }
                            let _: ServiceJSON? = try await server.manageReaderService(
                                .aiPrompts,
                                method: "PATCH",
                                path: [command.id],
                                body: ["enabled": next]
                            )
                        } else {
                            var updated = command
                            updated.enabled = next
                            try ReaderAI.shared.saveCommand(updated)
                        }
                        await reload()
                    }
                }
            ))
            .labelsHidden()
            .tint(nil as Color?)
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if editable {
                Button(bookDockText("删除"), role: .destructive) {
                    runBusy {
                        if isServer {
                            guard let server else { throw ServerError.status(401) }
                            let _: ServiceJSON? = try await server.manageReaderService(
                                .aiPrompts,
                                method: "DELETE",
                                path: [command.id]
                            )
                        } else {
                            try ReaderAI.shared.deleteCommand(command.id)
                        }
                        await reload()
                    }
                }
            } else if isServer {
                Button {
                    copySharedCommand(command)
                } label: {
                    Label(bookDockText("复制"), systemImage: "doc.on.doc")
                }
                .tint(.blue)
            }
        }
    }

    private func moveCommands(from source: IndexSet, to destination: Int) {
        var ordered = activeCommands
        ordered.move(fromOffsets: source, toOffset: destination)
        let isServer = usingServerCommands
        runBusy {
            if isServer {
                guard let server else { throw ServerError.status(401) }
                let ids = ordered.map(\.id)
                let _: ServiceJSON? = try await server.manageReaderService(
                    .aiPrompts,
                    method: "PUT",
                    path: ["reorder"],
                    body: ["ids": ids]
                )
            } else {
                for (index, var item) in ordered.enumerated() {
                    item.order = index
                    try ReaderAI.shared.saveCommand(item)
                }
            }
            await reload()
        }
    }

    private func copySharedCommand(_ command: ReaderAICommand) {
        runBusy {
            guard let server else { throw ServerError.status(401) }
            let _: ServiceJSON? = try await server.manageReaderService(
                .aiPrompts,
                method: "POST",
                body: [
                    "name": command.name,
                    "prompt": command.prompt,
                    "scope": command.scope.rawValue,
                ]
            )
            statusMessage = bookDockText("已复制为我的快捷指令")
            await reload()
        }
    }

    private func scopeBadge(_ text: String) -> some View {
        Text(text)
            .font(.caption2)
            .foregroundStyle(.secondary)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(Color(.tertiarySystemFill), in: Capsule())
    }

    private func providerDisplayName(_ id: String) -> String {
        providerPresets.first(where: { $0.id == id })?.name ?? id
    }

    private func restoreDefaultCommands() {
        runBusy {
            if usingServerCommands {
                guard let server else { throw ServerError.status(401) }
                let existingIDs = Set(serverCommands.map(\.id))
                let restored: [ReaderAICommand] = try await server.manageReaderService(
                    .aiPrompts,
                    method: "POST",
                    path: ["restore"]
                )
                let added = restored.filter { $0.builtIn == true && !existingIDs.contains($0.id) }.count
                await reload()
                statusMessage = String(format: bookDockText("已恢复 %lld 条默认指令"), added)
            } else {
                let added = try ReaderAI.shared.restoreBuiltInCommands()
                await reload()
                statusMessage = String(format: bookDockText("已恢复 %lld 条默认指令"), added)
            }
        }
    }

    private func loadFailure(_ message: String) -> some View {
        HStack {
            Text(message).font(.footnote).foregroundStyle(.secondary)
            Spacer()
            Button(bookDockText("重试")) { Task { await reload(force: true) } }
                .buttonStyle(.borderless)
                .disabled(loading)
        }
    }

    private func reload(force: Bool = false, userInitiated: Bool = false) async {
        let requestID = UUID()
        loadID = requestID
        loading = true
        defer { if loadID == requestID { loading = false } }

        do {
            let local = try ReaderAI.shared.deviceConfiguration()
            deviceConnections = local.connections
            deviceModels = local.models
            deviceCommands = local.commands
            missingLocalBuiltIns = try ReaderAI.shared.hasMissingBuiltInCommands()
            localLoaded = true
            localLoadError = nil
        } catch {
            localLoadError = BookDockServer.userFacingMessage(for: error)
        }

        guard let server, isLoggedIn else { return }
        do {
            let remote = try await server.aiConfiguration(force: force)
            guard loadID == requestID, isLoggedIn, !Task.isCancelled else { return }
            cloudConfiguration = remote
            if let account {
                await ReaderAI.shared.syncPersonalConnections(configuration: remote, account: account, server: server)
                if let local = try? ReaderAI.shared.deviceConfiguration() {
                    deviceConnections = local.connections
                    deviceModels = local.models
                }
            }
            cloudLoadError = nil
        } catch {
            guard loadID == requestID, isLoggedIn, !Task.isCancelled, !(error is CancellationError) else { return }
            if (error as? ServerError)?.deniesAccess == true { cloudConfiguration = nil }
            cloudLoadError = BookDockServer.userFacingMessage(for: error)
            if userInitiated, !(serverConnections.isEmpty && visibleDeviceConnections.isEmpty) {
                showToast.error(error)
            }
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

    private struct CommandEditItem: Identifiable {
        let command: ReaderAICommand
        let isServer: Bool
        var id: String { command.id }
    }
}

private extension DeviceAIConnection.Dialect {
    static func fromServerKind(_ kind: String?) -> DeviceAIConnection.Dialect {
        switch kind {
        case "anthropic": return .anthropic
        case "gemini": return .gemini
        case "ollama": return .ollama
        default: return .openAI
        }
    }

    var displayName: String {
        switch self {
        case .openAI: return "OpenAI"
        case .anthropic: return "Anthropic"
        case .gemini: return "Gemini"
        case .ollama: return "Ollama"
        }
    }
}

private struct AIProviderPickerSheet: View {
    let presets: [AIProviderPreset]
    let onSelect: (AIProviderPreset) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                ForEach(presets) { preset in
                    Button {
                        onSelect(preset)
                    } label: {
                        HStack(spacing: 12) {
                            AIBrandIcon(name: preset.name, provider: preset.id, size: 30)
                            Text(preset.name)
                                .foregroundStyle(.primary)
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                    }
                }
            }
            .navigationTitle(bookDockText("选择供应商"))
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

struct AIConnectionCreateSheet: View {
    let preset: AIProviderPreset
    let presets: [AIProviderPreset]
    let canSaveToServer: Bool
    let server: BookDockServer?
    let onDismiss: (() -> Void)?
    let onSaved: () async -> Void

    @State private var selectedPresetID: String
    @State private var saveToServer: Bool
    @State private var name: String
    @State private var endpointText: String
    @State private var apiKey = ""
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        preset: AIProviderPreset,
        presets: [AIProviderPreset],
        canSaveToServer: Bool,
        server: BookDockServer?,
        onDismiss: (() -> Void)? = nil,
        onSaved: @escaping () async -> Void
    ) {
        self.preset = preset
        self.presets = presets
        self.canSaveToServer = canSaveToServer
        self.server = server
        self.onDismiss = onDismiss
        self.onSaved = onSaved
        _selectedPresetID = State(initialValue: preset.id)
        _saveToServer = State(initialValue: canSaveToServer)
        _name = State(initialValue: preset.name)
        _endpointText = State(initialValue: preset.defaultBaseURL)
    }

    private var selectedPreset: AIProviderPreset {
        presets.first { $0.id == selectedPresetID } ?? preset
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack {
                        Text(bookDockText("供应商"))
                        Spacer()
                        Menu {
                            ForEach(presets) { item in
                                Button {
                                    selectedPresetID = item.id
                                    name = item.name
                                    endpointText = item.defaultBaseURL
                                    apiKey = ""
                                } label: {
                                    if item.id == selectedPresetID {
                                        Label(item.name, systemImage: "checkmark")
                                    } else {
                                        Text(item.name)
                                    }
                                }
                            }
                        } label: {
                            HStack(spacing: 6) {
                                AIBrandIcon(name: selectedPreset.name, provider: selectedPreset.id, size: 20)
                                Text(selectedPreset.name)
                                    .foregroundStyle(.primary)
                                Image(systemName: "chevron.up.chevron.down")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }

                    LabeledContent(bookDockText("名称")) {
                        TextField(selectedPreset.name, text: $name)
                            .multilineTextAlignment(.trailing)
                    }

                    LabeledContent(bookDockText("API 地址")) {
                        TextField(selectedPreset.defaultBaseURL, text: $endpointText)
                            .multilineTextAlignment(.trailing)
                            .keyboardType(.URL)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }

                    LabeledContent("API Key") {
                        SecureField(
                            selectedPreset.requiresAPIKey ? bookDockText("必填") : bookDockText("可选"),
                            text: $apiKey
                        )
                        .multilineTextAlignment(.trailing)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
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
            .navigationTitle(bookDockText("添加供应商"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { onDismiss?() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { save() }
                        .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || saving)
                }
            }
        }
        .tint(.primary)
    }

    private func save() {
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedEndpoint = endpointText.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedKey = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)

        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                if saveToServer {
                    guard let server else { throw ServerError.status(401) }
                    var body: [String: Any] = [
                        "name": trimmedName,
                        "provider": selectedPreset.id,
                        "baseUrl": trimmedEndpoint.isEmpty ? NSNull() : trimmedEndpoint,
                    ]
                    if !trimmedKey.isEmpty {
                        body["apiKey"] = trimmedKey
                    }
                    let _: InstanceAIConnection = try await server.manageReaderService(
                        .aiConnections,
                        method: "POST",
                        body: body
                    )
                } else {
                    guard let url = URL(string: trimmedEndpoint) else {
                        errorMessage = bookDockText("请输入有效的 API 地址")
                        return
                    }
                    let connection = DeviceAIConnection(
                        name: trimmedName,
                        dialect: selectedPreset.dialect,
                        endpoint: url
                    )
                    try ReaderAI.shared.saveConnection(connection)
                    if !trimmedKey.isEmpty {
                        try ReaderAI.shared.setCredential(trimmedKey, connectionID: connection.id)
                    }
                }
                await onSaved()
                onDismiss?()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

struct AIConnectionDetailView: View {
    enum Target {
        case device(DeviceAIConnection)
        case server(InstanceAIConnection)
    }

    let target: Target
    let initialDeviceModels: [DeviceAIModel]
    let initialServerModels: [InstanceAIModel]
    let presets: [AIProviderPreset]
    let server: BookDockServer?
    let onChanged: () async -> Void

    @State private var deviceModels: [DeviceAIModel]
    @State private var serverModels: [InstanceAIModel]
    @State private var name: String
    @State private var providerID: String
    @State private var dialect: DeviceAIConnection.Dialect
    @State private var endpointText: String
    @State private var apiKey = ""
    @State private var hasStoredKey: Bool
    @State private var busy = false
    @State private var addingManualModel = false
    @State private var statusMessage: String?
    @State private var errorMessage: String?
    @Environment(\.showBookDockToast) private var showToast

    init(
        target: Target,
        deviceModels: [DeviceAIModel],
        serverModels: [InstanceAIModel],
        presets: [AIProviderPreset],
        server: BookDockServer?,
        onChanged: @escaping () async -> Void
    ) {
        self.target = target
        self.initialDeviceModels = deviceModels
        self.initialServerModels = serverModels
        self.presets = presets
        self.server = server
        self.onChanged = onChanged
        _deviceModels = State(initialValue: deviceModels)
        _serverModels = State(initialValue: serverModels)
        switch target {
        case let .device(conn):
            _name = State(initialValue: conn.name)
            _providerID = State(initialValue: conn.dialect.rawValue)
            _dialect = State(initialValue: conn.dialect)
            _endpointText = State(initialValue: conn.endpoint.absoluteString)
            _hasStoredKey = State(initialValue: (try? ReaderAI.shared.hasCredential(connectionID: conn.id)) ?? false)
        case let .server(conn):
            _name = State(initialValue: conn.name)
            _providerID = State(initialValue: conn.provider)
            _dialect = State(initialValue: .openAI)
            _endpointText = State(initialValue: conn.baseUrl ?? "")
            _hasStoredKey = State(initialValue: conn.apiKeyConfigured)
        }
    }

    private var canEditConnection: Bool {
        switch target {
        case .device: return true
        case let .server(conn): return conn.mine
        }
    }

    private var totalModelCount: Int {
        switch target {
        case .device: return deviceModels.count
        case .server: return serverModels.count
        }
    }

    var body: some View {
        List {
            connectionSection
            modelsSection
        }
        .listStyle(.insetGrouped)
        .navigationTitle(name.isEmpty ? bookDockText("AI 供应商") : name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                if busy {
                    ProgressView()
                } else if canEditConnection {
                    Button(bookDockText("保存")) {
                        saveConnection()
                    }
                    .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        .sheet(isPresented: $addingManualModel) {
            AIManualModelSheet(target: target, server: server, onDismiss: { addingManualModel = false }) {
                await refreshLocalState()
                await onChanged()
            }
        }
        .alert(bookDockText("书坞"), isPresented: Binding(get: { statusMessage != nil }, set: { if !$0 { statusMessage = nil } })) {
            Button(bookDockText("好"), role: .cancel) { statusMessage = nil }
        } message: {
            Text(statusMessage ?? "")
        }
        .alert(bookDockText("书坞"), isPresented: Binding(get: { errorMessage != nil }, set: { if !$0 { errorMessage = nil } })) {
            Button(bookDockText("好"), role: .cancel) { errorMessage = nil }
        } message: {
            Text(errorMessage ?? "")
        }
    }

    private var connectionSection: some View {
        Section {
            if canEditConnection {
                LabeledContent(bookDockText("名称")) {
                    TextField(bookDockText("供应商名称"), text: $name)
                        .multilineTextAlignment(.trailing)
                }

                switch target {
                case .device:
                    Picker(bookDockText("接口协议"), selection: $dialect) {
                        Text("OpenAI").tag(DeviceAIConnection.Dialect.openAI)
                        Text("Anthropic").tag(DeviceAIConnection.Dialect.anthropic)
                        Text("Gemini").tag(DeviceAIConnection.Dialect.gemini)
                        Text("Ollama").tag(DeviceAIConnection.Dialect.ollama)
                    }
                case .server:
                    HStack {
                        Text(bookDockText("供应商"))
                        Spacer()
                        Menu {
                            ForEach(presets) { item in
                                Button {
                                    providerID = item.id
                                    endpointText = item.defaultBaseURL
                                } label: {
                                    if item.id == providerID {
                                        Label(item.name, systemImage: "checkmark")
                                    } else {
                                        Text(item.name)
                                    }
                                }
                            }
                        } label: {
                            let currentName = presets.first(where: { $0.id == providerID })?.name ?? providerID
                            HStack(spacing: 6) {
                                AIBrandIcon(name: currentName, provider: providerID, size: 20)
                                Text(currentName)
                                    .foregroundStyle(.primary)
                                Image(systemName: "chevron.up.chevron.down")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }

                LabeledContent(bookDockText("API 地址")) {
                    TextField(bookDockText("https://..."), text: $endpointText)
                        .multilineTextAlignment(.trailing)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }

                LabeledContent("API Key") {
                    SecureField(
                        hasStoredKey ? bookDockText("已配置（留空不变）") : bookDockText("可选"),
                        text: $apiKey
                    )
                    .multilineTextAlignment(.trailing)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                }

                if hasStoredKey {
                    Button(bookDockText("清除 API Key"), role: .destructive) {
                        clearAPIKey()
                    }
                }
            } else if case let .server(conn) = target {
                LabeledContent(bookDockText("供应商")) {
                    let currentName = presets.first(where: { $0.id == conn.provider })?.name ?? conn.provider
                    HStack(spacing: 6) {
                        AIBrandIcon(name: currentName, provider: conn.provider, size: 20)
                        Text(currentName)
                    }
                }
                if let url = conn.baseUrl, !url.isEmpty {
                    LabeledContent(bookDockText("API 地址"), value: url)
                }
                Text(bookDockText("仅所有者可编辑连接配置"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        } header: {
            Text(bookDockText("连接配置"))
        }
    }

    private var modelsSection: some View {
        Section {
            if totalModelCount == 0 {
                Text(bookDockText("暂无可用模型"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            } else {
                switch target {
                case .device:
                    ForEach(deviceModels) { model in
                        deviceModelRow(model)
                    }
                case .server:
                    ForEach(serverModels) { model in
                        serverModelRow(model)
                    }
                }
            }
        } header: {
            HStack {
                Text("\(bookDockText("模型")) · \(totalModelCount)")
                Spacer()
                if canEditConnection {
                    HStack(spacing: 14) {
                        Button {
                            discoverModels()
                        } label: {
                            Image(systemName: "arrow.triangle.2.circlepath")
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.secondary)
                        }
                        .accessibilityLabel(bookDockText("拉取模型"))
                        .disabled(busy)

                        Button {
                            addingManualModel = true
                        } label: {
                            Image(systemName: "plus")
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.secondary)
                        }
                        .accessibilityLabel(bookDockText("手动添加"))
                        .disabled(busy)
                    }
                    .textCase(nil)
                }
            }
        }
    }

    private func deviceModelRow(_ model: DeviceAIModel) -> some View {
        let serverDisabled = model.remoteEnabled == false
        return HStack(spacing: 10) {
            AIBrandIcon(name: model.name, modelID: model.upstreamID, size: 28)
            VStack(alignment: .leading, spacing: 3) {
                Text(model.name)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                if model.name != model.upstreamID {
                    Text(model.upstreamID)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                if serverDisabled {
                    Text(bookDockText("服务器已停用"))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 4)
            Button {
                runBusy {
                    try await ReaderAI.shared.testModel(model.id)
                    statusMessage = String(format: bookDockText("模型 %@ 连接正常"), model.name)
                }
            } label: {
                Image(systemName: "waveform.path.ecg")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .frame(width: 30, height: 30)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(bookDockText("测试"))

            Toggle("", isOn: Binding(
                get: { model.enabled },
                set: { next in
                    var updated = model
                    updated.enabled = next
                    runBusy {
                        try ReaderAI.shared.saveModel(updated)
                        await refreshLocalState()
                        await onChanged()
                    }
                }
            ))
            .labelsHidden()
            .tint(nil as Color?)
            .disabled(serverDisabled)
        }
        .padding(.vertical, 2)
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(bookDockText("删除"), role: .destructive) {
                runBusy {
                    try ReaderAI.shared.deleteModel(model.id)
                    await refreshLocalState()
                    await onChanged()
                }
            }
        }
    }

    private func serverModelRow(_ model: InstanceAIModel) -> some View {
        let isEmbedding = model.capabilities?.embedding == true
        return HStack(spacing: 10) {
            AIBrandIcon(name: model.name, modelID: model.upstreamModelId, provider: model.provider, size: 28)
            VStack(alignment: .leading, spacing: 3) {
                Text(model.name)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                if model.name != model.upstreamModelId {
                    Text(model.upstreamModelId)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                if let caps = model.capabilities {
                    capabilityTags(caps)
                }
            }
            Spacer(minLength: 4)
            if !isEmbedding {
                Button {
                    runBusy {
                        guard let server else { return }
                        let result = try await server.testAIModel(model.id)
                        statusMessage = String(format: bookDockText("模型 %@ 连接正常（%lld ms）"), model.name, result.latencyMs)
                    }
                } label: {
                    Image(systemName: "waveform.path.ecg")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .frame(width: 30, height: 30)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(bookDockText("测试"))
            }
            if model.mine {
                Toggle("", isOn: Binding(
                    get: { model.enabled },
                    set: { next in
                        runBusy {
                            guard let server else { return }
                            let _: ServiceJSON? = try await server.manageReaderService(
                                .aiModels,
                                method: "PATCH",
                                path: [model.id],
                                body: ["enabled": next]
                            )
                            await refreshLocalState()
                            await onChanged()
                        }
                    }
                ))
                .labelsHidden()
                .tint(nil as Color?)
            }
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if model.mine {
                Button(bookDockText("删除"), role: .destructive) {
                    runBusy {
                        guard let server else { return }
                        let _: ServiceJSON? = try await server.manageReaderService(
                            .aiModels,
                            method: "DELETE",
                            path: [model.id]
                        )
                        await refreshLocalState()
                        await onChanged()
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func capabilityTags(_ caps: InstanceAIModel.Capabilities) -> some View {
        let tags: [String] = [
            caps.embedding == true ? bookDockText("向量") : nil,
            caps.vision == true ? bookDockText("视觉") : nil,
            caps.tools == true ? bookDockText("工具") : nil,
            caps.reasoning == true ? bookDockText("推理") : nil,
        ].compactMap { $0 }

        if !tags.isEmpty {
            HStack(spacing: 4) {
                ForEach(tags, id: \.self) { tag in
                    Text(tag)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 1)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                }
            }
        }
    }

    private func saveConnection() {
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedEndpoint = endpointText.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedKey = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)

        runBusy {
            switch target {
            case let .device(conn):
                guard let url = URL(string: trimmedEndpoint) else {
                    errorMessage = bookDockText("请输入有效的 API 地址")
                    return
                }
                let updated = DeviceAIConnection(id: conn.id, name: trimmedName, dialect: dialect, endpoint: url)
                try ReaderAI.shared.saveConnection(updated)
                if !trimmedKey.isEmpty {
                    try ReaderAI.shared.setCredential(trimmedKey, connectionID: updated.id)
                    hasStoredKey = true
                    apiKey = ""
                }
            case let .server(conn):
                guard let server else { return }
                var body: [String: Any] = [
                    "name": trimmedName,
                    "provider": providerID,
                    "baseUrl": trimmedEndpoint.isEmpty ? NSNull() : trimmedEndpoint,
                ]
                if !trimmedKey.isEmpty {
                    body["apiKey"] = trimmedKey
                }
                let _: InstanceAIConnection = try await server.manageReaderService(
                    .aiConnections,
                    method: "PATCH",
                    path: [conn.id],
                    body: body
                )
                if !trimmedKey.isEmpty {
                    hasStoredKey = true
                    apiKey = ""
                }
            }
            await onChanged()
            statusMessage = bookDockText("已保存")
        }
    }

    private func clearAPIKey() {
        runBusy {
            switch target {
            case let .device(conn):
                try ReaderAI.shared.setCredential(nil, connectionID: conn.id)
            case let .server(conn):
                guard let server else { return }
                let _: InstanceAIConnection = try await server.manageReaderService(
                    .aiConnections,
                    method: "PATCH",
                    path: [conn.id],
                    body: ["apiKey": NSNull()]
                )
            }
            hasStoredKey = false
            apiKey = ""
            await onChanged()
            statusMessage = bookDockText("已清除 API Key")
        }
    }

    private func discoverModels() {
        runBusy {
            switch target {
            case let .device(conn):
                let discovered = try await ReaderAI.shared.discoverModels(connectionID: conn.id)
                let existing = Set(deviceModels.map(\.upstreamID))
                var added = 0
                for upstream in discovered where !existing.contains(upstream) {
                    try ReaderAI.shared.saveModel(DeviceAIModel(
                        connectionID: conn.id,
                        name: upstream,
                        upstreamID: upstream,
                        enabled: true
                    ))
                    added += 1
                }
                await refreshLocalState()
                await onChanged()
                statusMessage = String(format: bookDockText("已添加 %lld 个新模型"), added)
            case let .server(conn):
                guard let server else { return }
                let discovered = try await server.discoverAIConnectionModels(conn.id, kind: .chat)
                await refreshLocalState()
                await onChanged()
                statusMessage = String(format: bookDockText("已拉取 %lld 个模型"), discovered.count)
            }
        }
    }

    private func refreshLocalState() async {
        switch target {
        case let .device(conn):
            if let local = try? ReaderAI.shared.deviceConfiguration() {
                deviceModels = local.models.filter { $0.connectionID == conn.id }
            }
        case let .server(conn):
            if let server, let remote = try? await server.aiConfiguration(force: true) {
                serverModels = remote.models.filter { $0.connectionId == conn.id }
            }
        }
    }

    private func runBusy(_ work: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task { @MainActor in
            defer { busy = false }
            do { try await work() } catch {
                if !BookDockServer.isCancellation(error) {
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
            }
        }
    }
}

struct AIManualModelSheet: View {
    let target: AIConnectionDetailView.Target
    let server: BookDockServer?
    var onDismiss: (() -> Void)? = nil
    let onSaved: () async -> Void

    @State private var upstreamID = ""
    @State private var displayName = ""
    @State private var saving = false
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(bookDockText("模型 ID"), text: $upstreamID)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    TextField(bookDockText("显示名称（可选）"), text: $displayName)
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(bookDockText("手动添加"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { onDismiss?() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { save() }
                        .disabled(upstreamID.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || saving)
                }
            }
        }
        .tint(.primary)
    }

    private func save() {
        let trimmedUpstream = upstreamID.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedName = displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        let effectiveName = trimmedName.isEmpty ? trimmedUpstream : trimmedName

        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                switch target {
                case let .device(conn):
                    try ReaderAI.shared.saveModel(DeviceAIModel(
                        connectionID: conn.id,
                        name: effectiveName,
                        upstreamID: trimmedUpstream,
                        enabled: true
                    ))
                case let .server(conn):
                    guard let server else { return }
                    var body: [String: Any] = ["upstreamModelId": trimmedUpstream]
                    if !trimmedName.isEmpty {
                        body["name"] = trimmedName
                    }
                    let _: InstanceAIModel = try await server.manageReaderService(
                        .aiConnectionModels(conn.id),
                        method: "POST",
                        body: body
                    )
                }
                await onSaved()
                onDismiss?()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

struct AICommandEditorSheet: View {
    let initial: ReaderAICommand?
    let saveToServer: Bool
    let server: BookDockServer?
    let onDismiss: (() -> Void)?
    let onSaved: () async -> Void

    private let variables = ["{SELTEXT}", "{SELPARA}", "{CHAPTER}"]

    @State private var name: String
    @State private var prompt: String
    @State private var enabled: Bool
    @State private var saving = false
    @State private var errorMessage: String?

    init(
        initial: ReaderAICommand?,
        saveToServer: Bool,
        server: BookDockServer?,
        onDismiss: (() -> Void)? = nil,
        onSaved: @escaping () async -> Void
    ) {
        self.initial = initial
        self.saveToServer = saveToServer
        self.server = server
        self.onDismiss = onDismiss
        self.onSaved = onSaved
        _name = State(initialValue: initial?.name ?? "")
        _prompt = State(initialValue: initial?.prompt ?? "")
        _enabled = State(initialValue: initial?.enabled ?? true)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(bookDockText("指令名称"), text: $name)
                }

                Section {
                    TextEditor(text: $prompt)
                        .frame(minHeight: 130)

                    VStack(alignment: .leading, spacing: 6) {
                        Text(bookDockText("插入变量"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        HStack(spacing: 8) {
                            ForEach(variables, id: \.self) { token in
                                Button {
                                    prompt += token
                                } label: {
                                    Text(token)
                                        .font(.caption.monospaced())
                                        .padding(.horizontal, 8)
                                        .padding(.vertical, 4)
                                        .background(Color(.tertiarySystemFill), in: Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                    .padding(.vertical, 4)
                } header: {
                    Text(bookDockText("提示词"))
                }

                Section {
                    Toggle(bookDockText("启用指令"), isOn: $enabled)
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
            .navigationTitle(initial == nil ? bookDockText("新建快捷指令") : bookDockText("编辑快捷指令"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { onDismiss?() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { save() }
                        .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || saving)
                }
            }
        }
        .tint(.primary)
    }

    private func save() {
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedPrompt = prompt.trimmingCharacters(in: .whitespacesAndNewlines)
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                if saveToServer {
                    guard let server else { throw ServerError.status(401) }
                    let resolvedScope = initial?.scope ?? .both
                    let body: [String: Any] = [
                        "name": trimmedName,
                        "prompt": trimmedPrompt,
                        "scope": resolvedScope.rawValue,
                        "enabled": enabled,
                    ]
                    if let initial {
                        let _: ReaderAICommand = try await server.manageReaderService(
                            .aiPrompts,
                            method: "PATCH",
                            path: [initial.id],
                            body: body
                        )
                    } else {
                        let _: ReaderAICommand = try await server.manageReaderService(
                            .aiPrompts,
                            method: "POST",
                            body: body
                        )
                    }
                } else {
                    let command = ReaderAICommand(
                        id: initial?.id ?? UUID().uuidString,
                        name: trimmedName,
                        prompt: trimmedPrompt,
                        scope: initial?.scope ?? .both,
                        enabled: enabled,
                        builtIn: initial?.builtIn
                    )
                    try ReaderAI.shared.saveCommand(command)
                }
                await onSaved()
                onDismiss?()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

#Preview("AI Settings - Loading") {
    NavigationStack {
        AISettingsView(server: nil, previewState: .init(usingServerCommands: true, awaitingConfiguration: true))
    }
}

#Preview("AI Settings - Configured") {
    let serverConn = InstanceAIConnection(
        id: "conn-1",
        name: "DeepSeek",
        provider: "deepseek",
        baseUrl: "https://api.deepseek.com",
        apiKeyConfigured: true,
        availability: "user",
        mine: true
    )
    let localConn = DeviceAIConnection(
        id: UUID(),
        name: "Ollama (本机)",
        dialect: .ollama,
        endpoint: URL(string: "http://localhost:11434")!
    )
    let state = AISettingsPreviewState(
        deviceConnections: [localConn],
        deviceModels: [
            DeviceAIModel(connectionID: localConn.id, name: "qwen2.5:14b", upstreamID: "qwen2.5:14b", enabled: true),
        ],
        deviceCommands: ReaderAI.builtInCommands,
        serverConnections: [serverConn],
        serverModels: [
            InstanceAIModel(
                id: "m1",
                name: "deepseek-chat",
                connectionId: "conn-1",
                connectionName: "DeepSeek",
                upstreamModelId: "deepseek-chat",
                provider: "deepseek",
                destinationId: String(repeating: "a", count: 64),
                enabled: true,
                mine: true,
                capabilities: .init(vision: false, tools: true, reasoning: false, embedding: false)
            ),
            InstanceAIModel(
                id: "m2",
                name: "deepseek-reasoner",
                connectionId: "conn-1",
                connectionName: "DeepSeek",
                upstreamModelId: "deepseek-reasoner",
                provider: "deepseek",
                destinationId: String(repeating: "b", count: 64),
                enabled: true,
                mine: true,
                capabilities: .init(vision: false, tools: false, reasoning: true, embedding: false)
            ),
        ],
        serverCommands: ReaderAI.builtInCommands,
        usingServerCommands: true
    )
    return NavigationStack {
        AISettingsView(server: nil, previewState: state)
    }
}

#Preview("Connection Detail") {
    let conn = InstanceAIConnection(
        id: "conn-1",
        name: "OpenAI",
        provider: "openai",
        baseUrl: "https://api.openai.com/v1",
        apiKeyConfigured: true,
        availability: "user",
        mine: true
    )
    let models = [
        InstanceAIModel(
            id: "m1",
            name: "GPT-4o",
            connectionId: "conn-1",
            connectionName: "OpenAI",
            upstreamModelId: "gpt-4o",
            provider: "openai",
            destinationId: String(repeating: "a", count: 64),
            enabled: true,
            mine: true,
            capabilities: .init(vision: true, tools: true, reasoning: false, embedding: false)
        ),
        InstanceAIModel(
            id: "m2",
            name: "o3-mini",
            connectionId: "conn-1",
            connectionName: "OpenAI",
            upstreamModelId: "o3-mini",
            provider: "openai",
            destinationId: String(repeating: "b", count: 64),
            enabled: false,
            mine: true,
            capabilities: .init(vision: false, tools: true, reasoning: true, embedding: false)
        ),
    ]
    return NavigationStack {
        AIConnectionDetailView(
            target: .server(conn),
            deviceModels: [],
            serverModels: models,
            presets: AIProviderPreset.catalog,
            server: nil,
            onChanged: {}
        )
    }
}
